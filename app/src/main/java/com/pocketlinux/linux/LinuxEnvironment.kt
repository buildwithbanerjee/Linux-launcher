package com.pocketlinux.linux

import android.content.Context
import java.io.File

/** App-private directories for the standalone rootless Linux userspace. */
class LinuxEnvironment(context: Context) {
    val baseDirectory = File(context.filesDir, "linux").apply { mkdirs() }
    val rootfsDirectory = File(baseDirectory, "rootfs")
    val downloadsDirectory = File(baseDirectory, "downloads").apply { mkdirs() }
    val cacheDirectory = File(baseDirectory, "cache").apply { mkdirs() }

    fun isInstalled(): Boolean =
        File(rootfsDirectory, "bin/sh").exists() || File(rootfsDirectory, "usr/bin/sh").exists()
}
