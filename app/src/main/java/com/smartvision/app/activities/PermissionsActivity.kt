package com.smartvision.app.activities

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.smartvision.app.databinding.ActivityPermissionsBinding
import com.smartvision.app.utils.PreferencesManager
import com.smartvision.app.utils.SpeechManager
import java.util.Locale

class PermissionsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPermissionsBinding

    private val requiredPermissions = buildList {
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.SEND_SMS)
        add(Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = requiredPermissions.all {
            results[it] == true || ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
            onAllPermissionsGranted()
        } else {
            SpeechManager.speak("Some permissions were denied. Smart Vision needs all permissions to work properly. Please grant them in Settings.")
            binding.tvStatus.text = "Some permissions denied.\nPlease grant all permissions in Settings, then reopen the app."
            binding.btnGrant.text = "Retry"
            binding.btnGrant.setOnClickListener { requestAllPermissions() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPermissionsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvTitle.text = "Welcome to Smart Vision"
        binding.tvDescription.text = "This app needs the following permissions to assist you:\n\n" +
                "• Camera — Object detection & face recognition\n" +
                "• Microphone — Voice commands\n" +
                "• Location — Walking navigation\n" +
                "• Contacts — SOS emergency contacts\n" +
                "• SMS & Phone — Send SOS alerts\n" +
                "• Notifications — Background service alerts"

        binding.btnGrant.text = "Grant All Permissions"
        binding.btnGrant.setOnClickListener { requestAllPermissions() }

        SpeechManager.speak(
            "Welcome to Smart Vision. This app will help you navigate your world. " +
            "We need your permission to use the camera, microphone, location, contacts, and messaging. " +
            "Double tap the Grant All Permissions button to continue."
        )
    }

    private fun requestAllPermissions() {
        permissionLauncher.launch(requiredPermissions)
    }

    private fun onAllPermissionsGranted() {
        PreferencesManager.setPermissionsGranted(true)
        SpeechManager.speak("All permissions granted. Welcome to Smart Vision!")
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
