package com.pocketlinux.linux

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.IOException

data class LinuxCommandResult(
    val output: String,
    val exitCode: Int
)

/** Executes commands inside the installed ARMHF userspace through PRoot. */
class LinuxCommandRunner(
    private val environment: LinuxEnvironment,
    private val externalStorageDirectory: File? = null
) {
    fun execute(command: String): LinuxCommandResult {
        if (!environment.isInstalled()) {
            throw IOException("Install the Linux environment before running commands.")
        }
        val args = mutableListOf(
            environment.prootExecutable.absolutePath,
            "-0",
            "--link2symlink",
            "-r", environment.rootfsDirectory.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", environment.sharedDirectory.absolutePath + ":/mnt/pocketlinux",
            "-w", "/root",
            "/bin/sh", "-c", command
        )
        externalStorageDirectory?.takeIf { it.isDirectory }?.let {
            args.addAll(listOf("-b", it.absolutePath + ":/mnt/shared"))
        }
        val process = ProcessBuilder(args)
            .directory(environment.baseDirectory)
            .redirectErrorStream(true)
            .apply {
                environment()["PROOT_TMP_DIR"] = environment.temporaryDirectory.absolutePath
                environment()["TMPDIR"] = environment.temporaryDirectory.absolutePath
                environment()["HOME"] = "/root"
                environment()["USER"] = "root"
                environment()["TERM"] = "xterm-256color"
            }
            .start()

        val output = StringBuilder()
        BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (output.length < 64 * 1024) {
                    output.append(line).append('\n')
                }
            }
        }
        val exitCode = process.waitFor()
        return LinuxCommandResult(output.toString(), exitCode)
    }
}
