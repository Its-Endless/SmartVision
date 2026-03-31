package com.smartvision.app.activities

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.telephony.SmsManager
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.getSystemService
import com.google.android.gms.location.LocationServices
import com.smartvision.app.databinding.ActivitySosBinding
import com.smartvision.app.utils.PreferencesManager
import com.smartvision.app.utils.SpeechManager

class SosActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_AUTO_TRIGGER = "auto_trigger"
    }

    private lateinit var binding: ActivitySosBinding
    private val handler = Handler(Looper.getMainLooper())
    private var flashRunnable: Runnable? = null
    private var isFlashOn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySosBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val autoTrigger = intent.getBooleanExtra(EXTRA_AUTO_TRIGGER, false)

        binding.btnSendSos.setOnClickListener { triggerSOS() }
        binding.btnCancel.setOnClickListener {
            stopFlash()
            finish()
        }
        binding.btnBack.setOnClickListener { finish() }

        if (autoTrigger) {
            SpeechManager.speak("SOS! Sending emergency alert in 3 seconds. Tap cancel to stop.")
            handler.postDelayed({ triggerSOS() }, 3000L)
        } else {
            SpeechManager.speak("SOS mode. Double tap Send SOS to send emergency alert.")
        }
    }

    @SuppressLint("MissingPermission")
    private fun triggerSOS() {
        SpeechManager.speak("Sending SOS alert now!")
        vibrateDevice()
        startFlash()

        val fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        fusedLocationClient.lastLocation.addOnSuccessListener { location ->
            val locationText = if (location != null) {
                "My location: https://maps.google.com/?q=${location.latitude},${location.longitude}"
            } else {
                "Location unavailable."
            }

            val message = "EMERGENCY! I need help. $locationText\nSent via Smart Vision app."
            sendSmsToContacts(message)
            binding.tvStatus.text = "SOS sent!\n$locationText"
        }.addOnFailureListener {
            val message = "EMERGENCY! I need help. Location unavailable.\nSent via Smart Vision app."
            sendSmsToContacts(message)
            binding.tvStatus.text = "SOS sent! (Location unavailable)"
        }

        callPrimaryContact()
    }

    private fun sendSmsToContacts(message: String) {
        val contacts = PreferencesManager.getSosContacts()
        if (contacts.isEmpty()) {
            SpeechManager.speak("No SOS contacts set. Please add contacts in Settings.")
            return
        }

        val smsManager = SmsManager.getDefault()
        for (contact in contacts) {
            try {
                smsManager.sendTextMessage(contact, null, message, null, null)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        SpeechManager.speak("Emergency SMS sent to ${contacts.size} contact${if (contacts.size > 1) "s" else ""}.")
    }

    private fun callPrimaryContact() {
        val primary = PreferencesManager.getPrimaryContact()
        if (primary.isNullOrBlank()) return

        val callIntent = Intent(Intent.ACTION_CALL).apply {
            data = Uri.parse("tel:$primary")
        }
        try {
            startActivity(callIntent)
        } catch (e: Exception) {
            SpeechManager.speak("Could not place call. Please call your emergency contact manually.")
        }
    }

    private fun vibrateDevice() {
        val vibrator = getSystemService<Vibrator>() ?: return
        val pattern = longArrayOf(0, 300, 200, 300, 200, 300)
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
    }

    private fun startFlash() {
        var flashCount = 0
        flashRunnable = object : Runnable {
            override fun run() {
                isFlashOn = !isFlashOn
                binding.root.setBackgroundColor(if (isFlashOn) Color.RED else Color.BLACK)
                flashCount++
                if (flashCount < 20) {
                    handler.postDelayed(this, 300)
                } else {
                    binding.root.setBackgroundColor(Color.parseColor("#1A1A2E"))
                    stopFlash()
                }
            }
        }
        handler.post(flashRunnable!!)
    }

    private fun stopFlash() {
        flashRunnable?.let { handler.removeCallbacks(it) }
        val vibrator = getSystemService<Vibrator>()
        vibrator?.cancel()
        binding.root.setBackgroundColor(Color.parseColor("#1A1A2E"))
    }

    override fun onDestroy() {
        stopFlash()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
