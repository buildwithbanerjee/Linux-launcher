package com.pocketlinux.linux

import android.os.StatFs
import java.io.File
import java.io.IOException

/** Starts the CI-prepared Openbox desktop inside the ARMHF rootfs. */
class LinuxDesktopManager(private val environment: LinuxEnvironment) {
    companion object {
        private const val MIN_DESKTOP_FREE_BYTES = 80L * 1024L * 1024L
        const val DISPLAY_WIDTH = 800
        const val DISPLAY_HEIGHT = 600
        const val VNC_PORT = 5900
    }

    fun install(onProgress: (String) -> Unit = {}): LinuxCommandResult {
        if (!environment.isInstalled()) throw IOException("Install the Linux environment first.")
        val free = StatFs(environment.baseDirectory.absolutePath).availableBytes
        if (free < MIN_DESKTOP_FREE_BYTES) {
            throw IOException("The desktop needs at least 80 MB of free internal storage.")
        }
        if (!environment.isDesktopRootfs()) {
            throw IOException("The prepared desktop image is missing. Reinstall the Linux environment.")
        }

        onProgress("Checking preinstalled Openbox desktop components…")
        val marker = File(environment.baseDirectory, "DESKTOP_INSTALLED")
        marker.writeText("openbox+xvfb+x11vnc+xterm\n")
        onProgress("Desktop components are ready. No on-device package installation required.")
        return LinuxCommandResult(
            "PocketLinux desktop image verified.\nOpenbox, Xvfb, x11vnc and xterm are preinstalled.\n",
            0
        )
    }

    fun isInstalled(): Boolean =
        environment.isDesktopRootfs() &&
        File(environment.baseDirectory, "DESKTOP_INSTALLED").isFile

    /** Keeps the PRoot parent alive while Xvfb, Openbox and x11vnc run. */
    fun start(): Process {
        if (!isInstalled()) throw IOException("Install desktop components first.")
        val args = listOf(
            environment.prootExecutable.absolutePath,
            "-0", "--link2symlink",
            "-r", environment.rootfsDirectory.absolutePath,
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-b", environment.sharedDirectory.absolutePath + ":/mnt/pocketlinux",
            "-b", environment.temporaryDirectory.absolutePath + ":/tmp",
            "-w", "/root",
            "/bin/sh", "-c",
            "/bin/busybox --install -s /bin >/dev/null 2>&1 || true; " +
                "export HOME=/root TMPDIR=/tmp DISPLAY=:1; " +
                "Xvfb :1 -screen 0 800x600x24 -ac >/tmp/pocketlinux-xvfb.log 2>&1 & " +
                "sleep 2; openbox >/tmp/pocketlinux-openbox.log 2>&1 & " +
                "sleep 1; xterm -geometry 90x28+20+20 >/tmp/pocketlinux-xterm.log 2>&1 & " +
                "exec x11vnc -display :1 -rfbport 5900 -localhost -nopw -forever -shared -quiet"
        )
        val log = File(environment.baseDirectory, "desktop-session.log")
        return ProcessBuilder(args)
            .directory(environment.baseDirectory)
            .redirectErrorStream(true)
            .redirectOutput(log)
            .apply {
                environment()["PROOT_TMP_DIR"] = environment.temporaryDirectory.absolutePath
                environment()["TMPDIR"] = "/tmp"
                environment()["HOME"] = "/root"
                environment()["USER"] = "root"
            }
            .start()
    }
}
