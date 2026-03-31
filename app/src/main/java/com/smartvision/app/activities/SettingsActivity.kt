package com.smartvision.app.activities

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.smartvision.app.databinding.ActivitySettingsBinding
import com.smartvision.app.utils.PreferencesManager
import com.smartvision.app.utils.SpeechManager

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        loadSettings()

        binding.btnSave.setOnClickListener { saveSettings() }
        binding.btnBack.setOnClickListener { finish() }

        SpeechManager.speak("Settings. Configure your preferences here.")
    }

    private fun loadSettings() {
        val contacts = PreferencesManager.getSosContacts()
        binding.etSosContact1.setText(contacts.getOrElse(0) { "" })
        binding.etSosContact2.setText(contacts.getOrElse(1) { "" })
        binding.etSosContact3.setText(contacts.getOrElse(2) { "" })

        val modelPref = PreferencesManager.getModelPreference()
        binding.rgModel.check(when (modelPref) {
            "float16" -> binding.rbFloat16.id
            "int8"    -> binding.rbInt8.id
            else      -> binding.rbFloat32.id
        })

        binding.switchGpu.isChecked           = PreferencesManager.isGpuEnabled()
        binding.switchTts.isChecked           = PreferencesManager.isTtsEnabled()
        binding.switchVoiceCommands.isChecked = PreferencesManager.isVoiceCommandsEnabled()

        // Language toggle — on = Hindi, off = English
        binding.switchLanguage.isChecked = PreferencesManager.isHindi()
    }

    private fun saveSettings() {
        val contacts = listOf(
            binding.etSosContact1.text.toString().trim(),
            binding.etSosContact2.text.toString().trim(),
            binding.etSosContact3.text.toString().trim()
        ).filter { it.isNotBlank() }

        PreferencesManager.setSosContacts(contacts)
        PreferencesManager.setPrimaryContact(contacts.firstOrNull() ?: "")

        val modelPref = when (binding.rgModel.checkedRadioButtonId) {
            binding.rbFloat16.id -> "float16"
            binding.rbInt8.id    -> "int8"
            else                 -> "float32"
        }
        PreferencesManager.setModelPreference(modelPref)
        PreferencesManager.setGpuEnabled(binding.switchGpu.isChecked)
        PreferencesManager.setTtsEnabled(binding.switchTts.isChecked)
        PreferencesManager.setVoiceCommandsEnabled(binding.switchVoiceCommands.isChecked)

        // Save language and apply immediately to TTS engine
        val newLang = if (binding.switchLanguage.isChecked) "hi" else "en"
        PreferencesManager.setLanguage(newLang)
        SpeechManager.applyLanguage()

        val savedMsg = if (newLang == "hi") "सेटिंग्स सहेजी गई।" else "Settings saved."
        SpeechManager.speak(savedMsg)
        finish()
    }
}
