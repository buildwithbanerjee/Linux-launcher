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
 * Installs a minimal ARMHF Linux userspace and an Android-compatible PRoot.
 * The source URLs are pinned and both archives are verified before extraction.
 */
class LinuxBootstrapper(private val environment: LinuxEnvironment) {
    companion object {
        private const val PROOT_URL =
            "https://raw.githubusercontent.com/green-green-avk/build-proot-android/01f83b8841358450c78333d1b33ab30d4943bec4/packages/proot-android-armv7a.tar.gz"
        private const val PROOT_GIT_BLOB_SHA1 =
            "d2fbd7fb494d937f35242c822573ac3db1318850"
        private const val ALPINE_VERSION = "3.25.0"
        private const val ROOTFS_URL =
            "https://dl-cdn.alpinelinux.org/alpine/v3.25/releases/armhf/alpine-minirootfs-3.25.0-armhf.tar.gz"
        private const val ROOTFS_SHA256 =
            "9660d96882b489d5bb748baed1375acc57a24802f73c90315c87cce20470fca3"
        private const val MIN_FREE_BYTES = 160L * 1024L * 1024L
    }

    fun install(onProgress: (String) -> Unit = {}) {
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        if (abi != "armeabi-v7a") {
            throw IOException("This PocketLinux build currently targets 32-bit ARMv7 devices.")
        }

        val freeBytes = StatFs(environment.baseDirectory.absolutePath).availableBytes
        if (freeBytes < MIN_FREE_BYTES) {
            throw IOException("PocketLinux needs at least 160 MB of free internal storage.")
        }

        installProot(onProgress)
        installRootfs(onProgress)
        File(environment.baseDirectory, "INSTALL_COMPLETE").writeText(
            "PocketLinux runtime\nAlpine $ALPINE_VERSION ARMHF\n"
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
        if (environment.isRootfsInstalled()) {
            onProgress("Alpine ARMHF root filesystem already installed.")
            return
        }

        val archive = File(environment.downloadsDirectory, "alpine-armhf.tar.gz")
        val staging = File(environment.baseDirectory, "rootfs.installing")
        onProgress("Downloading Alpine $ALPINE_VERSION ARMHF base system…")
        download(ROOTFS_URL, archive, 32L * 1024L * 1024L)
        val actual = sha256(archive)
        if (!actual.equals(ROOTFS_SHA256, ignoreCase = true)) {
            archive.delete()
            throw IOException("Alpine root filesystem checksum verification failed.")
        }

        staging.deleteRecursively()
        onProgress("Unpacking the lightweight Linux filesystem…")
        TarGzExtractor.extract(archive, staging, onProgress)
        if (!File(staging, "bin/sh").exists() || !File(staging, "bin/busybox").exists()) {
            staging.deleteRecursively()
            throw IOException("The Alpine archive is missing its shell or BusyBox.")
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
    }

    private fun download(url: String, destination: File, maxBytes: Long) {
        val temporary = File(destination.parentFile, destination.name + ".part")
        temporary.delete()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "PocketLinux/0.1.0")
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
            if (temporary.length() == 0L) throw IOException("The downloaded archive is empty.")
            if (!temporary.renameTo(destination)) throw IOException("Could not save downloaded archive.")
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
