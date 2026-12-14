package com.pocketlinux.storage

import android.content.Intent

object DocumentPickerContract {
    fun createOpenPackageIntent() = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
            "application/octet-stream", "application/vnd.debian.binary-package",
            "application/x-iso9660-appimage"
        ))
    }
}
