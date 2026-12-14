package com.pocketlinux.storage

import android.content.ContentResolver
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class ImportedLinuxPackage(
    val file: File,
    val displayName: String,
    val sizeBytes: Long,
    val compatibility: PackageCompatibility?
)

/**
 * Copies a user-selected Linux package into PocketLinux-owned storage.
 * Importing is deliberately separate from installation/execution: untrusted
 * package files are never executed merely because the user selected them.
 */
class PackageImporter(
    private val resolver: ContentResolver,
    private val destinationDirectory: File
) {
    fun import(uri: Uri): ImportedLinuxPackage {
        if (!destinationDirectory.exists() && !destinationDirectory.mkdirs()) {
            throw IOException("Cannot create PocketLinux downloads directory")
        }

        val displayName = queryDisplayName(uri) ?: "linux-package"
        val safeName = sanitizeFileName(displayName)
        val extension = safeName.substringAfterLast('.', "").lowercase()
        if (extension !in setOf("deb", "appimage")) {
            throw IOException("Choose a .deb or .AppImage file")
        }

        val expectedSize = querySize(uri)
        val available = StatFs(destinationDirectory.absolutePath).availableBytes
        if (expectedSize > 0 && expectedSize + 16L * 1024 * 1024 > available) {
            throw IOException("Not enough free storage to import this package")
        }

        val destination = uniqueDestination(safeName)
        val temporary = File(destinationDirectory, destination.name + ".part")
        var copied = 0L

        try {
            val input = resolver.openInputStream(uri)
                ?: throw IOException("Android could not open the selected file")
            input.use { source ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        copied += count
                        if (copied + 16L * 1024 * 1024 > available) {
                            throw IOException("Storage is full while importing the package")
                        }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            if (copied == 0L) throw IOException("The selected file is empty")
            if (expectedSize > 0 && copied != expectedSize) {
                throw IOException("The imported file size did not match the source")
            }
            val compatibility = if (extension == "appimage") {
                LinuxPackageInspector.inspect(temporary)
            } else null
            if (!temporary.renameTo(destination)) {
                throw IOException("Could not finalize imported package")
            }
            return ImportedLinuxPackage(destination, displayName, copied, compatibility)
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    private fun queryDisplayName(uri: Uri): String? =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private fun querySize(uri: Uri): Long =
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
        } ?: -1L

    private fun sanitizeFileName(value: String): String {
        val cleaned = value.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.', '_')
            .take(120)
        return cleaned.ifBlank { "linux-package.deb" }
    }

    private fun uniqueDestination(name: String): File {
        val first = File(destinationDirectory, name)
        if (!first.exists()) return first
        val stem = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "")
        var index = 1
        while (true) {
            val candidateName = if (extension.isBlank()) "$stem-$index" else "$stem-$index.$extension"
            val candidate = File(destinationDirectory, candidateName)
            if (!candidate.exists()) return candidate
            index++
        }
    }
}
