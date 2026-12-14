package com.pocketlinux

import android.content.Context
import android.os.Bundle
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.pocketlinux.databinding.ActivityMainBinding
import com.pocketlinux.linux.LinuxEnvironment
import com.pocketlinux.storage.DocumentPickerContract

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var linuxEnvironment: LinuxEnvironment

    private val packagePicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = result.data?.data ?: return@registerForActivityResult
            Toast.makeText(this, "Selected package: $uri", Toast.LENGTH_LONG).show()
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
        binding.leftClickButton.setOnClickListener { binding.touchpad.emitButtonClick(MouseButton.LEFT) }
        binding.rightClickButton.setOnClickListener { binding.touchpad.emitButtonClick(MouseButton.RIGHT) }
        binding.escapeButton.setOnClickListener {
            Toast.makeText(this, "Linux input bridge is planned for the desktop milestone.", Toast.LENGTH_SHORT).show()
        }
        binding.filesButton.setOnClickListener {
            packagePicker.launch(DocumentPickerContract.createOpenPackageIntent())
        }
    }

    private fun renderEngineState() {
        val installed = linuxEnvironment.isInstalled()
        binding.engineStatus.text = if (installed) "ENGINE • ROOTFS FOUND" else "ENGINE • NOT INSTALLED"
        binding.desktopStatus.text = if (installed)
            "Linux root filesystem detected.&#10;Desktop integration is next."
        else "Desktop surface ready&#10;Linux engine is not installed yet."
    }
}
