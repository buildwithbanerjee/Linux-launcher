package com.pocketlinux

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.pocketlinux.databinding.ActivityMainBinding
import com.pocketlinux.linux.LinuxBootstrapper
import com.pocketlinux.linux.LinuxCommandRunner
import com.pocketlinux.linux.LinuxEnvironment
import com.pocketlinux.storage.DocumentPickerContract
import com.pocketlinux.storage.PackageImporter
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var linuxEnvironment: LinuxEnvironment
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
                        Toast.makeText(
                            this,
                            "Imported ${imported.displayName} (%.1f MB). It is stored in PocketLinux.".format(sizeMb),
                            Toast.LENGTH_LONG
                        ).show()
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
        renderEngineState()

        binding.keyboardButton.setOnClickListener {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
        }
        binding.leftClickButton.setOnClickListener {
            binding.touchpad.emitButtonClick(MouseButton.LEFT)
        }
        binding.rightClickButton.setOnClickListener {
            binding.touchpad.emitButtonClick(MouseButton.RIGHT)
        }
        binding.escapeButton.setOnClickListener {
            Toast.makeText(
                this,
                "Escape key will be connected to the Linux desktop input bridge.",
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.filesButton.setOnClickListener {
            packagePicker.launch(DocumentPickerContract.createOpenPackageIntent())
        }
        binding.storageButton.setOnClickListener { requestSharedStorageAccess() }
        binding.installLinuxButton.setOnClickListener { installLinuxEnvironment() }
        binding.testLinuxButton.setOnClickListener { runLinuxShellTest() }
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

    private fun runLinuxShellTest() {
        binding.testLinuxButton.isEnabled = false
        binding.desktopStatus.text = "Starting the Linux shell…"
        backgroundExecutor.execute {
            try {
                val sharedStorage = if (hasSharedStorageAccess()) Environment.getExternalStorageDirectory() else null
                val result = LinuxCommandRunner(linuxEnvironment, sharedStorage).execute(
                    "printf 'PocketLinux shell online\\n'; uname -m; cat /etc/alpine-release; id"
                )
                runOnUiThread {
                    binding.testLinuxButton.isEnabled = true
                    binding.desktopStatus.text =
                        if (result.output.isBlank()) "Linux exited with code ${result.exitCode}"
                        else result.output + "\\nExit code: ${result.exitCode}"
                }
            } catch (error: Exception) {
                runOnUiThread {
                    binding.testLinuxButton.isEnabled = true
                    binding.desktopStatus.text = error.message ?: "Could not start Linux shell."
                }
            }
        }
    }


    private fun hasSharedStorageAccess(): Boolean {
        val readGranted = checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        val writeGranted = Build.VERSION.SDK_INT > Build.VERSION_CODES.Q ||
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        return readGranted && writeGranted
    }

    private fun requestSharedStorageAccess() {
        if (hasSharedStorageAccess()) {
            Toast.makeText(this, "Linux can access Android storage at /mnt/shared.", Toast.LENGTH_LONG).show()
            return
        }
        val permissions = if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        storagePermissionLauncher.launch(permissions)
    }

    private fun renderEngineState() {
        val installed = linuxEnvironment.isInstalled()
        binding.engineStatus.text =
            if (installed) "ALPINE ARMHF • READY" else "ENGINE • NOT INSTALLED"
        binding.installLinuxButton.visibility = if (installed) View.GONE else View.VISIBLE
        binding.testLinuxButton.visibility = if (installed) View.VISIBLE else View.GONE
        binding.installLinuxButton.isEnabled = true
        binding.testLinuxButton.isEnabled = true
        if (installed) {
            binding.desktopStatus.text =
                "Lightweight Linux environment installed.\\nRun the shell test to verify PRoot."
        } else {
            binding.desktopStatus.text =
                "PocketLinux is ready to install its ARMv7 Linux environment."
        }
    }

    override fun onDestroy() {
        backgroundExecutor.shutdownNow()
        super.onDestroy()
    }
}
