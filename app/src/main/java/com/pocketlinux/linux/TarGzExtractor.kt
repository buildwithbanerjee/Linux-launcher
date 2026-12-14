package com.pocketlinux.linux

import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.zip.GZIPInputStream

/**
 * Extracts a verified Linux rootfs into app-private storage.
 *
 * Absolute symlink targets in a root filesystem must be translated to
 * root-relative links on Android. Otherwise /bin/sh -> /bin/busybox resolves
 * against Android's real /bin instead of the extracted Linux root.
 */
object TarGzExtractor {
    private const val MAX_ENTRIES = 100_000
    private const val MAX_EXPANDED_BYTES = 1024L * 1024L * 1024L

    fun extract(
        archive: File,
        destination: File,
        onProgress: (String) -> Unit = {}
    ) {
        if (!destination.exists() && !destination.mkdirs()) {
            throw IOException("Could not create extraction directory")
        }
        val root = destination.canonicalFile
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
                val output = File(root, relative)
                ensureInsideRoot(root, output)
                ensureParent(output.parentFile)

                when {
                    entry.isDirectory -> {
                        if (!output.exists() && !output.mkdirs()) {
                            throw IOException("Could not create directory: $relative")
                        }
                        applyMode(output, entry.mode)
                    }
                    entry.isSymbolicLink -> {
                        removeExistingPath(output)
                        val target = normalizeSymlinkTarget(root, output, entry.linkName)
                        Os.symlink(target, output.absolutePath)
                    }
                    entry.isLink -> {
                        val linkRelative = safeRelativePath(entry.linkName)
                        val linkTarget = File(root, linkRelative)
                        ensureInsideRoot(root, linkTarget)
                        if (!linkTarget.exists()) {
                            throw IOException("Missing hard-link target: ${entry.linkName}")
                        }
                        removeExistingPath(output)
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
                        // Device nodes, sockets and FIFOs are intentionally omitted:
                        // Android does not allow an unprivileged app to create them.
                    }
                }
                if (entries % 200 == 0) onProgress("Extracted $entries files…")
            }
        }
    }

    private fun safeRelativePath(raw: String): String {
        val normalized = raw.replace('\\', '/')
        if (normalized.startsWith("/") || normalized.split('/').any { it == ".." }) {
            throw IOException("Unsafe archive path: $raw")
        }
        return normalized.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
    }

    private fun normalizeSymlinkTarget(root: File, link: File, rawTarget: String): String {
        if (rawTarget.isBlank()) throw IOException("Empty symbolic link target")
        val target = rawTarget.replace('\\', '/')
        if (!target.startsWith("/")) return target

        // Interpret an absolute target as absolute inside the Linux root, then
        // rewrite it relative to the link's parent for the Android host FS.
        val targetRelative = safeRelativePath(target.removePrefix("/"))
        val resolvedTarget = File(root, targetRelative).canonicalFile
        ensureInsideRoot(root, resolvedTarget)
        val parentParts = link.parentFile!!.canonicalFile.toRelativeString(root)
            .split(File.separatorChar).filter { it.isNotEmpty() && it != "." }
        val targetParts = resolvedTarget.toRelativeString(root)
            .split(File.separatorChar).filter { it.isNotEmpty() && it != "." }

        var common = 0
        while (common < parentParts.size && common < targetParts.size &&
            parentParts[common] == targetParts[common]
        ) common++

        return (List(parentParts.size - common) { ".." } +
            targetParts.drop(common)).joinToString("/").ifEmpty { "." }
    }

    private fun ensureInsideRoot(root: File, candidate: File) {
        val rootPath = root.canonicalPath + File.separator
        val candidatePath = candidate.canonicalPath
        if (candidatePath != root.canonicalPath && !candidatePath.startsWith(rootPath)) {
            throw IOException("Archive path escapes the Linux root: ${candidate.path}")
        }
    }

    private fun removeExistingPath(file: File) {
        try {
            Os.remove(file.absolutePath)
        } catch (_: Exception) {
            if (file.exists() && !file.delete()) {
                throw IOException("Could not replace existing path: ${file.path}")
            }
        }
    }

    private fun ensureParent(parent: File?) {
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create extraction parent: ${parent.path}")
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
