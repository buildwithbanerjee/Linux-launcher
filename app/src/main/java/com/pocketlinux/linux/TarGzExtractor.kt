package com.pocketlinux.linux

import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.zip.GZIPInputStream

/**
 * Extracts trusted, checksum-verified tar.gz root filesystems without invoking
 * a shell or depending on Termux. Rejects absolute paths and parent traversal.
 */
object TarGzExtractor {
    private const val MAX_ENTRIES = 100_000
    private const val MAX_EXPANDED_BYTES = 512L * 1024L * 1024L

    fun extract(
        archive: File,
        destination: File,
        onProgress: (String) -> Unit = {}
    ) {
        if (!destination.exists() && !destination.mkdirs()) {
            throw IOException("Could not create extraction directory")
        }
        var entries = 0
        var expandedBytes = 0L
        TarArchiveInputStream(
            GZIPInputStream(BufferedInputStream(FileInputStream(archive)))
        ).use { tar ->
            while (true) {
                val entry = tar.nextTarEntry ?: break
                entries++
                if (entries > MAX_ENTRIES) throw IOException("Archive contains too many files")

                val relative = safeRelativePath(entry.name)
                if (relative.isEmpty()) continue
                val output = File(destination, relative)
                ensureParent(output.parentFile)

                when {
                    entry.isDirectory -> {
                        if (!output.exists() && !output.mkdirs()) {
                            throw IOException("Could not create directory: $relative")
                        }
                        applyMode(output, entry.mode)
                    }
                    entry.isSymbolicLink -> {
                        if (output.exists() || output.isSymbolicLink()) output.delete()
                        Os.symlink(entry.linkName, output.absolutePath)
                    }
                    entry.isLink -> {
                        val linkTarget = File(destination, safeRelativePath(entry.linkName))
                        if (!linkTarget.exists()) throw IOException("Missing hard-link target: ${entry.linkName}")
                        if (output.exists()) output.delete()
                        Os.link(linkTarget.absolutePath, output.absolutePath)
                    }
                    entry.isFile -> {
                        FileOutputStreamCompat.write(tar, output) { count ->
                            expandedBytes += count
                            if (expandedBytes > MAX_EXPANDED_BYTES) {
                                throw IOException("Archive expands beyond the safety limit")
                            }
                        }
                        applyMode(output, entry.mode)
                    }
                    else -> {
                        // Device nodes, sockets and FIFOs are not needed in an
                        // unprivileged Android userspace and are intentionally skipped.
                    }
                }
                if (entries % 200 == 0) onProgress("Extracted $entries files…")
            }
        }
    }

    private fun safeRelativePath(raw: String): String {
        val normalized = raw.replace('\\', '/').removePrefix("./")
        if (normalized.startsWith("/") || normalized.split('/').any { it == ".." }) {
            throw IOException("Unsafe archive path: $raw")
        }
        return normalized.trimEnd('/')
    }

    private fun ensureParent(parent: File?) {
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create extraction parent")
        }
    }

    private fun applyMode(file: File, mode: Int) {
        val permissions = mode and 0x1FF
        try {
            Os.chmod(file.absolutePath, permissions)
        } catch (_: Exception) {
            file.setReadable(permissions and 0x124 != 0, false)
            file.setWritable(permissions and 0x92 != 0, false)
            file.setExecutable(permissions and 0x49 != 0, false)
        }
    }
}

/** Streams one tar entry while enforcing the total expanded-size ceiling. */
private object FileOutputStreamCompat {
    fun write(
        input: TarArchiveInputStream,
        output: File,
        onBytes: (Long) -> Unit
    ) {
        output.outputStream().buffered().use { target ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                onBytes(count.toLong())
                target.write(buffer, 0, count)
            }
        }
    }
}
