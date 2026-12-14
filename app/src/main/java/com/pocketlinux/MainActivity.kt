package com.pocketlinux

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.pocketlinux.databinding.ActivityMainBinding
import com.pocketlinux.linux.LinuxDesktopManager
import com.pocketlinux.linux.LinuxBootstrapper
import com.pocketlinux.linux.LinuxCommandRunner
import com.pocketlinux.linux.LinuxEnvironment
import com.pocketlinux.storage.DocumentPickerContract
import com.pocketlinux.storage.PackageImporter
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var linuxEnvironment: LinuxEnvironment
    private lateinit var desktopManager: LinuxDesktopManager
    @Volatile private var desktopProcess: Process? = null
    @Volatile private var desktopActive = false
    private val backgroundExecutor = Executors.newSingleThreadExecutor()

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasSharedStorageAccess()) {
            Toast.makeText(this, "Shared storage is available inside Linux at /mnt/shared.", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Storage permission was not granted.", Toast.LENGTH_SHORT).show()
        }
    }

    private val packagePicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = result.data?.data ?: return@registerForActivityResult
            binding.filesButton.isEnabled = false
            Toast.makeText(this, "Importing Linux package…", Toast.LENGTH_SHORT).show()
            backgroundExecutor.execute {
                try {
                    val imported = PackageImporter(
                        contentResolver,
                        linuxEnvironment.downloadsDirectory
                    ).import(uri)
                    runOnUiThread {
                        binding.filesButton.isEnabled = true
                        val sizeMb = imported.sizeBytes / (1024f * 1024f)
                        val compatibility = imported.compatibility
                        val message = buildString {
                            append("Imported ${imported.displayName} (%.1f MB).".format(sizeMb))
                            append("\nStored in PocketLinux.")
                            if (compatibility != null) {
                                append("\nArchitecture: ${compatibility.architecture ?: "unknown"}.")
                                append("\n${compatibility.explanation}")
                            }
                        }
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    }
                } catch (error: Exception) {
                    runOnUiThread {
                        binding.filesButton.isEnabled = true
                        Toast.makeText(
                            this,
                            error.message ?: "Could not import package",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        linuxEnvironment = LinuxEnvironment(this)
        desktopManager = LinuxDesktopManager(linuxEnvironment)
        renderEngineState()
        binding.touchpad.onPointerDelta = { dx, dy ->
            if (desktopActive) binding.desktopCanvas.movePointer(dx, dy)
        }
        binding.touchpad.onButton = { button, pressed ->
            if (desktopActive) binding.desktopCanvas.click(
                when (button) { MouseButton.LEFT -> 1; MouseButton.MIDDLE -> 2; MouseButton.RIGHT -> 3 },
                pressed
            )
        }
        binding.desktopCanvas.onConnectionState = { connected, message ->
            binding.desktopStatus.text = message
            if (!connected) {
                desktopActive = false
                binding.desktopCanvas.visibility = View.GONE
                binding.terminalScroll.visibility = View.VISIBLE
            }
        }

        binding.keyboardButton.setOnClickListener {
            if (linuxEnvironment.isInstalled()) {
                binding.commandInput.requestFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(binding.commandInput, InputMethodManager.SHOW_IMPLICIT)
            } else {
                Toast.makeText(this, "Install the Linux environment first.", Toast.LENGTH_SHORT).show()
            }
        }
        binding.leftClickButton.setOnClickListener {
            binding.touchpad.emitButtonClick(MouseButton.LEFT)
        }
        binding.rightClickButton.setOnClickListener {
            binding.touchpad.emitButtonClick(MouseButton.RIGHT)
        }
        binding.escapeButton.setOnClickListener {
            if (desktopActive) {
                binding.desktopCanvas.sendKey(0xff1b, true)
                binding.desktopCanvas.sendKey(0xff1b, false)
            } else {
                Toast.makeText(this, "Start the Linux desktop first.", Toast.LENGTH_SHORT).show()
            }
        }
        binding.filesButton.setOnClickListener {
            packagePicker.launch(DocumentPickerContract.createOpenPackageIntent())
        }
        binding.storageButton.setOnClickListener { requestSharedStorageAccess() }
        binding.installLinuxButton.setOnClickListener { installLinuxEnvironment() }
        binding.installDesktopButton.setOnClickListener { installDesktopComponents() }
        binding.startDesktopButton.setOnClickListener { startLinuxDesktop() }
        binding.runCommandButton.setOnClickListener { runLinuxCommand() }
        binding.commandInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                runLinuxCommand()
                true
            } else false
        }
    }

    private fun installLinuxEnvironment() {
        binding.installLinuxButton.isEnabled = false
        binding.desktopStatus.text = "Preparing the ARMv7 Linux environment…"
        backgroundExecutor.execute {
            try {
                LinuxBootstrapper(linuxEnvironment).install { message ->
                    runOnUiThread { binding.desktopStatus.text = message }
                }
                runOnUiThread {
                    renderEngineState()
                    Toast.makeText(this, "Linux environment installed.", Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    binding.installLinuxButton.isEnabled = true
                    binding.desktopStatus.text = error.message ?: "Linux installation failed."
                    Toast.makeText(this, "Linux installation failed.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun installDesktopComponents() {
        binding.installDesktopButton.isEnabled = false
        binding.desktopStatus.text = "Installing Openbox, Xvfb and VNC desktop…"
        backgroundExecutor.execute {
            try {
                desktopManager.install { message ->
                    runOnUiThread { binding.desktopStatus.text = message }
                }
                runOnUiThread {
                    renderEngineState()
                    Toast.makeText(this, "Lightweight desktop installed.", Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    binding.installDesktopButton.isEnabled = true
                    binding.desktopStatus.text = error.message ?: "Desktop installation failed."
                    Toast.makeText(this, "Desktop setup failed.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun startLinuxDesktop() {
        binding.startDesktopButton.isEnabled = false
        binding.desktopStatus.text = "Starting Linux graphical session…"
        backgroundExecutor.execute {
            try {
                desktopProcess?.let { if (it.isAlive) it.destroy() }
                desktopProcess = desktopManager.start()
                Thread.sleep(2500)
                val process = desktopProcess
                if (process == null || !process.isAlive) {
                    throw IllegalStateException("Linux desktop server stopped during startup.")
                }
                runOnUiThread {
                    desktopActive = true
                    binding.terminalScroll.visibility = View.GONE
                    binding.desktopCanvas.visibility = View.VISIBLE
                    binding.desktopCanvas.connect()
                    binding.startDesktopButton.isEnabled = true
                }
            } catch (error: Exception) {
                runOnUiThread {
                    binding.startDesktopButton.isEnabled = true
                    binding.desktopStatus.text = error.message ?: "Could not start Linux desktop."
                }
            }
        }
    }

    private fun runLinuxCommand() {
        val command = binding.commandInput.text.toString().trim()
        if (command.isBlank()) return
        binding.runCommandButton.isEnabled = false
        binding.commandInput.text.clear()
        binding.terminalScroll.visibility = View.VISIBLE
        binding.terminalOutput.append("\n$ $command\n")
        binding.terminalScroll.post { binding.terminalScroll.fullScroll(View.FOCUS_DOWN) }

        backgroundExecutor.execute {
            try {
                val sharedStorage = if (hasSharedStorageAccess()) {
                    Environment.getExternalStorageDirectory()
                } else null
                val result = LinuxCommandRunner(linuxEnvironment, sharedStorage).execute(command)
                runOnUiThread {
                    binding.runCommandButton.isEnabled = true
                    if (result.output.isNotBlank()) binding.terminalOutput.append(result.output)
                    binding.terminalOutput.append("[exit ${result.exitCode}]\n")
                    binding.terminalScroll.post { binding.terminalScroll.fullScroll(View.FOCUS_DOWN) }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    binding.runCommandButton.isEnabled = true
                    binding.terminalOutput.append("${error.message ?: "Command failed"}\n")
                    binding.terminalScroll.post { binding.terminalScroll.fullScroll(View.FOCUS_DOWN) }
                }
            }
        }
    }

    private fun hasSharedStorageAccess(): Boolean {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) return false
        val readGranted = checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        val writeGranted = checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        return readGranted && writeGranted
    }

    private fun requestSharedStorageAccess() {
        if (hasSharedStorageAccess()) {
            Toast.makeText(this, "Linux can access Android storage at /mnt/shared.", Toast.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) {
            Toast.makeText(this, "Direct shared-storage mounting currently targets Android 10 and older.", Toast.LENGTH_LONG).show()
            return
        }
        storagePermissionLauncher.launch(
            arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
        )
    }

    private fun renderEngineState() {
        val installed = linuxEnvironment.isInstalled()
        binding.engineStatus.text =
            if (installed) "ALPINE ARMHF • READY" else "ENGINE • NOT INSTALLED"
        binding.installLinuxButton.visibility = if (installed) View.GONE else View.VISIBLE
        val desktopInstalled = installed && desktopManager.isInstalled()
        binding.installDesktopButton.visibility = if (installed && !desktopInstalled) View.VISIBLE else View.GONE
        binding.startDesktopButton.visibility = if (desktopInstalled) View.VISIBLE else View.GONE
        binding.terminalControls.visibility = if (installed) View.VISIBLE else View.GONE
        binding.terminalScroll.visibility = if (installed && !desktopActive) View.VISIBLE else View.GONE
        binding.installLinuxButton.isEnabled = true
        binding.runCommandButton.isEnabled = true
        if (installed) {
            binding.desktopStatus.text = "Lightweight Linux environment installed."
            if (binding.terminalOutput.text.isNullOrBlank()) {
                binding.terminalOutput.text = "PocketLinux terminal ready.\nTry: uname -a"
            }
        } else {
            binding.desktopStatus.text =
                "PocketLinux is ready to install its ARMv7 Linux environment."
        }
    }

    override fun onDestroy() {
        binding.desktopCanvas.disconnect()
        desktopProcess?.let { if (it.isAlive) it.destroy() }
        backgroundExecutor.shutdownNow()
        super.onDestroy()
    }
}
