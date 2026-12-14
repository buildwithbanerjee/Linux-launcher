package com.pocketlinux.packages

enum class PackageArchitecture(val aliases: Set<String>) {
    ARMHF(setOf("armhf", "arm", "armv7l", "armeabi-v7a")),
    AARCH64(setOf("arm64", "aarch64", "arm64-v8a")),
    X86_64(setOf("x86_64", "amd64")),
    UNKNOWN(emptySet());

    companion object {
        fun from(value: String): PackageArchitecture {
            val normalized = value.lowercase().trim()
            return entries.firstOrNull { normalized in it.aliases } ?: UNKNOWN
        }
    }
}
