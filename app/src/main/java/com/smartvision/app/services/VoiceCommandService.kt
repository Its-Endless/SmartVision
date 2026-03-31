package com.smartvision.app.services

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import com.smartvision.app.R
import com.smartvision.app.SmartVisionApp
import com.smartvision.app.activities.MainActivity
import com.smartvision.app.utils.AppMode
import com.smartvision.app.utils.PreferencesManager
import com.smartvision.app.utils.SpeechManager

class VoiceCommandService : Service() {

    companion object {
        const val ACTION_OPEN_MODE = "com.smartvision.ACTION_OPEN_MODE"
        const val EXTRA_MODE = "extra_mode"
        private const val NOTIFICATION_ID = 101
    }

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, buildNotification())
        if (PreferencesManager.isVoiceCommandsEnabled()) {
            initSpeechRecognizer()
        }
    }

    private fun initSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                val matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
                for (match in matches) {
                    handleVoiceCommand(match.lowercase())
                }
                // Restart listening
                startListening()
            }

            override fun onError(error: Int) {
                // Restart on error (e.g. silence timeout)
                startListening()
            }

            override fun onEndOfSpeech() { /* wait for onResults */ }
            override fun onReadyForSpeech(params: Bundle) { isListening = true }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray) {}
            override fun onPartialResults(partial: Bundle) {}
            override fun onEvent(eventType: Int, params: Bundle) {}
        })

        startListening()
    }

    private fun startListening() {
        if (!PreferencesManager.isVoiceCommandsEnabled()) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            // Service might be restarting; ignore
        }
    }

    private fun handleVoiceCommand(command: String) {
        // Hotword: "open [mode name]"
        if (!command.startsWith("open ")) return

        val modeName = command.removePrefix("open ").trim()
        val mode = AppMode.fromVoiceCommand(modeName) ?: return

        SpeechManager.speak("Opening ${mode.displayName}")

        val broadcast = Intent(ACTION_OPEN_MODE).apply {
            putExtra(EXTRA_MODE, mode.name)
            setPackage(packageName)
        }
        sendBroadcast(broadcast)
    }

    private fun buildNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, SmartVisionApp.CHANNEL_VOICE)
            .setContentTitle("Smart Vision")
            .setContentText("Listening for voice commands…")
            .setSmallIcon(R.drawable.ic_mode_objects)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
