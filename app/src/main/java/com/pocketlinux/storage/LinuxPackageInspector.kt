package com.pocketlinux.storage

import java.io.File
import java.io.RandomAccessFile
import java.io.IOException

data class PackageCompatibility(
    val architecture: String?,
    val supported: Boolean,
    val explanation: String
)

/** Identifies ELF architecture before PocketLinux offers to launch an AppImage. */
object LinuxPackageInspector {
    fun inspect(file: File): PackageCompatibility {
        if (!file.isFile || file.length() < 20) {
            throw IOException("Package file is too small to inspect.")
        }
        RandomAccessFile(file, "r").use { input ->
            val magic = ByteArray(4)
            input.readFully(magic)
            if (!magic.contentEquals(byteArrayOf(0x7f, 0x45, 0x4c, 0x46))) {
                return PackageCompatibility(
                    architecture = null,
                    supported = false,
                    explanation = "This file is not an ELF AppImage. It has been stored but not executed."
                )
            }

            val elfClass = input.readUnsignedByte()
            val dataEncoding = input.readUnsignedByte()
            if (dataEncoding !in 1..2) {
                throw IOException("AppImage has an invalid ELF byte order.")
            }
            input.seek(18)
            val first = input.readUnsignedByte()
            val second = input.readUnsignedByte()
            val machine = if (dataEncoding == 1) first or (second shl 8)
                else (first shl 8) or second

            val architecture = when {
                elfClass == 1 && machine == 40 -> "ARM 32-bit"
                elfClass == 2 && machine == 183 -> "AArch64"
                elfClass == 2 && machine == 62 -> "x86_64"
                elfClass == 1 && machine == 3 -> "x86"
                else -> "Unknown ELF (class=$elfClass, machine=$machine)"
            }
            val supported = elfClass == 1 && machine == 40
            return PackageCompatibility(
                architecture = architecture,
                supported = supported,
                explanation = if (supported) {
                    "ARM 32-bit ELF detected. It may run if its Linux libraries and AppImage runtime are compatible."
                } else {
                    "$architecture is incompatible with this ARMHF Linux environment."
                }
            )
        }
    }
}
