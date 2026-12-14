package com.pocketlinux

import android.content.Context
import android.os.Bundle
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.pocketlinux.databinding.ActivityMainBinding
import com.pocketlinux.linux.LinuxEnvironment
import com.pocketlinux.storage.DocumentPickerContract
import com.pocketlinux.storage.PackageImporter
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var linuxEnvironment: LinuxEnvironment
    private val importExecutor = Executors.newSingleThreadExecutor()

    private val packagePicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = result.data?.data ?: return@registerForActivityResult
            binding.filesButton.isEnabled = false
            Toast.makeText(this, "Importing Linux package…", Toast.LENGTH_SHORT).show()
            importExecutor.execute {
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
                            "Imported ${imported.displayName} (%.1f MB). Package execution is not enabled yet.".format(sizeMb),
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
                "Escape key will be connected to the Linux input bridge.",
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.filesButton.setOnClickListener {
            packagePicker.launch(DocumentPickerContract.createOpenPackageIntent())
        }
    }

    private fun renderEngineState() {
        val installed = linuxEnvironment.isInstalled()
        binding.engineStatus.text =
            if (installed) "ENGINE • ROOTFS FOUND" else "ENGINE • NOT INSTALLED"
        binding.desktopStatus.text = if (installed) {
            "Linux root filesystem detected.\\nDesktop integration is next."
        } else {
            "Desktop surface ready\\nLinux engine is not installed yet."
        }
    }

    override fun onDestroy() {
        importExecutor.shutdownNow()
        super.onDestroy()
    }
}
