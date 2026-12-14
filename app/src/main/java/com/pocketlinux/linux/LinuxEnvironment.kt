package com.pocketlinux.linux

import android.content.Context
import java.io.File

/** App-private paths for the standalone rootless Linux userspace. */
class LinuxEnvironment(context: Context) {
    val baseDirectory = File(context.filesDir, "linux").apply { mkdirs() }
    val runtimeDirectory = File(baseDirectory, "runtime")
    val prootExecutable = File(runtimeDirectory, "root/bin/proot")
    val rootfsDirectory = File(baseDirectory, "rootfs")
    val downloadsDirectory = File(baseDirectory, "downloads").apply { mkdirs() }
    val cacheDirectory = File(baseDirectory, "cache").apply { mkdirs() }
    val apkCacheDirectory = File(baseDirectory, "apk-cache").apply { mkdirs() }
    val temporaryDirectory = File(baseDirectory, "tmp").apply { mkdirs() }
    val sharedDirectory = File(baseDirectory, "shared").apply { mkdirs() }

    fun isRuntimeInstalled(): Boolean = prootExecutable.isFile && prootExecutable.canExecute()

    fun isRootfsInstalled(): Boolean =
        File(rootfsDirectory, "bin/sh").exists() &&
        File(rootfsDirectory, "bin/busybox").exists()

    fun isInstalled(): Boolean = isRuntimeInstalled() && isRootfsInstalled()
}
