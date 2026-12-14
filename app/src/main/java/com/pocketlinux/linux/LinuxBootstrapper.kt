package com.pocketlinux.linux

import android.os.StatFs
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Installs a CI-built, checksum-verified ARMHF desktop userspace and Android PRoot.
 * Package installation is performed in CI, not on the Android device.
 */
class LinuxBootstrapper(private val environment: LinuxEnvironment) {
    companion object {
        private const val PROOT_URL =
            "https://raw.githubusercontent.com/green-green-avk/build-proot-android/01f83b8841358450c78333d1b33ab30d4943bec4/packages/proot-android-armv7a.tar.gz"
        private const val PROOT_GIT_BLOB_SHA1 =
            "d2fbd7fb494d937f35242c822573ac3db1318850"
        private const val ROOTFS_URL =
            "https://github.com/buildwithbanerjee/Linux-launcher/releases/download/pocketlinux-runtime/pocketlinux-rootfs-armhf.tar.gz"
        private const val ROOTFS_CHECKSUM_URL =
            "https://github.com/buildwithbanerjee/Linux-launcher/releases/download/pocketlinux-runtime/pocketlinux-rootfs-armhf.tar.gz.sha256"
        private const val MIN_FREE_BYTES = 640L * 1024L * 1024L
        private const val ROOTFS_MAX_BYTES = 256L * 1024L * 1024L
    }

    fun install(onProgress: (String) -> Unit = {}) {
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        if (abi != "armeabi-v7a") {
            throw IOException("This PocketLinux build currently targets 32-bit ARMv7 devices.")
        }

        val freeBytes = StatFs(environment.baseDirectory.absolutePath).availableBytes
        if (freeBytes < MIN_FREE_BYTES) {
            throw IOException("PocketLinux needs at least 640 MB of free internal storage for the desktop image.")
        }

        installProot(onProgress)
        installRootfs(onProgress)
        File(environment.baseDirectory, "INSTALL_COMPLETE").writeText(
            "PocketLinux runtime\nAlpine ARMHF with prebuilt Openbox desktop\n"
        )
        onProgress("Linux environment installed.")
    }

    private fun installProot(onProgress: (String) -> Unit) {
        if (environment.isRuntimeInstalled()) {
            onProgress("Android PRoot runtime already installed.")
            return
        }

        val archive = File(environment.downloadsDirectory, "proot-armv7a.tar.gz")
        val staging = File(environment.baseDirectory, "runtime.installing")
        onProgress("Downloading verified ARMv7 PRoot runtime…")
        download(PROOT_URL, archive, 8L * 1024L * 1024L)
        val actual = gitBlobSha1(archive)
        if (!actual.equals(PROOT_GIT_BLOB_SHA1, ignoreCase = true)) {
            archive.delete()
            throw IOException("PRoot runtime checksum verification failed.")
        }

        staging.deleteRecursively()
        onProgress("Extracting PRoot runtime…")
        TarGzExtractor.extract(archive, staging, onProgress)
        val executable = File(staging, "root/bin/proot")
        if (!executable.isFile) {
            staging.deleteRecursively()
            throw IOException("The verified PRoot archive did not contain its executable.")
        }
        if (!executable.setExecutable(true, false) && !executable.canExecute()) {
            staging.deleteRecursively()
            throw IOException("Android could not mark PRoot as executable.")
        }

        environment.runtimeDirectory.deleteRecursively()
        if (!staging.renameTo(environment.runtimeDirectory)) {
            staging.deleteRecursively()
            throw IOException("Could not activate the PRoot runtime.")
        }
        archive.delete()
    }

    private fun installRootfs(onProgress: (String) -> Unit) {
        if (environment.isRootfsInstalled() && environment.isDesktopRootfs()) {
            onProgress("Prepared Alpine ARMHF desktop filesystem already installed.")
            return
        }

        val checksumFile = File(environment.downloadsDirectory, "pocketlinux-rootfs.sha256")
        val archive = File(environment.downloadsDirectory, "pocketlinux-rootfs-armhf.tar.gz")
        val staging = File(environment.baseDirectory, "rootfs.installing")
        onProgress("Downloading desktop image checksum…")
        download(ROOTFS_CHECKSUM_URL, checksumFile, 4096L)
        val expected = checksumFile.readText().trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        if (!expected.matches(Regex("[0-9a-fA-F]{64}"))) {
            checksumFile.delete()
            throw IOException("The desktop image checksum manifest is invalid.")
        }

        onProgress("Downloading prepared Alpine ARMHF desktop image…")
        download(ROOTFS_URL, archive, ROOTFS_MAX_BYTES)
        val actual = sha256(archive)
        if (!actual.equals(expected, ignoreCase = true)) {
            archive.delete()
            throw IOException("Desktop image checksum verification failed.")
        }

        staging.deleteRecursively()
        onProgress("Extracting prepared Linux desktop…")
        TarGzExtractor.extract(archive, staging, onProgress)
        val required = listOf(
            "bin/sh",
            "bin/busybox",
            "usr/bin/openbox",
            "usr/bin/Xvfb",
            "usr/bin/x11vnc",
            "usr/bin/xterm",
            "etc/pocketlinux-desktop"
        )
        val missing = required.filterNot { File(staging, it).exists() }
        if (missing.isNotEmpty()) {
            staging.deleteRecursively()
            throw IOException("Prepared desktop image is incomplete: ${missing.joinToString()}")
        }

        File(staging, "etc/resolv.conf").writeText(
            "nameserver 1.1.1.1\nnameserver 8.8.8.8\n"
        )
        val previous = File(environment.baseDirectory, "rootfs.previous")
        previous.deleteRecursively()
        if (environment.rootfsDirectory.exists() &&
            !environment.rootfsDirectory.renameTo(previous)
        ) {
            staging.deleteRecursively()
            throw IOException("Could not replace the previous Linux filesystem.")
        }
        if (!staging.renameTo(environment.rootfsDirectory)) {
            if (previous.exists()) previous.renameTo(environment.rootfsDirectory)
            staging.deleteRecursively()
            throw IOException("Could not activate the Linux filesystem.")
        }
        previous.deleteRecursively()
        archive.delete()
        checksumFile.delete()
    }

    private fun download(url: String, destination: File, maxBytes: Long) {
        val temporary = File(destination.parentFile, destination.name + ".part")
        temporary.delete()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "PocketLinux/0.2.0")
        }
        try {
            connection.connect()
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("Download failed with HTTP $status")
            val declaredLength = connection.contentLengthLong
            if (declaredLength > maxBytes) throw IOException("Download is larger than expected.")
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) throw IOException("Download exceeded its size limit.")
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            if (temporary.length() == 0L) throw IOException("The downloaded file is empty.")
            if (!temporary.renameTo(destination)) throw IOException("Could not save downloaded file.")
        } catch (error: Exception) {
            temporary.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String = digestFile(file, "SHA-256", null)

    private fun gitBlobSha1(file: File): String {
        val header = "blob ${file.length()}\u0000".toByteArray(Charsets.UTF_8)
        return digestFile(file, "SHA-1", header)
    }

    private fun digestFile(file: File, algorithm: String, prefix: ByteArray?): String {
        val digest = MessageDigest.getInstance(algorithm)
        if (prefix != null) digest.update(prefix)
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
