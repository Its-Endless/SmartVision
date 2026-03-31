package com.smartvision.app.activities

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GestureDetectorCompat
import com.smartvision.app.databinding.ActivityMainBinding
import com.smartvision.app.utils.AppMode
import com.smartvision.app.utils.SpeechManager
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var gestureDetector: GestureDetectorCompat
    private var speechRecognizer: SpeechRecognizer? = null

    private val modes = AppMode.entries.toList()
    private var currentIndex = 0

    private var tapCount = 0
    private val tapResetHandler = Handler(Looper.getMainLooper())
    private val tapResetRunnable = Runnable { tapCount = 0 }
    private val SOS_TAP_COUNT = 4
    private val TAP_WINDOW_MS = 2000L

    private val voiceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val modeName = intent.getStringExtra("extra_mode") ?: return
            val mode = AppMode.entries.firstOrNull { it.name == modeName } ?: return
            currentIndex = modes.indexOf(mode)
            updateModeDisplay()
            openCurrentMode()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupGestureDetector()
        updateModeDisplay()

        binding.btnVoice.setOnClickListener { startPushToTalkListening() }

        registerReceiver(voiceReceiver,
            IntentFilter("com.smartvision.ACTION_OPEN_MODE"),
            RECEIVER_NOT_EXPORTED)

        SpeechManager.speak(
            "Smart Vision ready. Swipe up or down to change mode. " +
            "Single tap to hear mode name. Double tap to open. " +
            "Tap four times quickly for SOS. " +
            "Or press the microphone button and say Open followed by the mode name."
        )
    }

    private fun setupGestureDetector() {
        gestureDetector = GestureDetectorCompat(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                handleSingleTap(); return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                openCurrentMode(); return true
            }
            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float
            ): Boolean {
                val dy = (e1?.y ?: 0f) - e2.y
                val dx = (e1?.x ?: 0f) - e2.x
                if (abs(dy) > abs(dx) && abs(dy) > 100 && abs(velocityY) > 100) {
                    if (dy > 0) cycleMode(1) else cycleMode(-1)
                    return true
                }
                return false
            }
        })

        binding.rootLayout.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            true
        }
    }

    private fun handleSingleTap() {
        tapCount++
        tapResetHandler.removeCallbacks(tapResetRunnable)
        tapResetHandler.postDelayed(tapResetRunnable, TAP_WINDOW_MS)
        if (tapCount >= SOS_TAP_COUNT) {
            tapCount = 0; triggerSOS(); return
        }
        SpeechManager.speak(modes[currentIndex].displayName)
    }

    private fun cycleMode(direction: Int) {
        currentIndex = (currentIndex + direction + modes.size) % modes.size
        updateModeDisplay()
        SpeechManager.speak(modes[currentIndex].displayName)
    }

    private fun updateModeDisplay() {
        val mode = modes[currentIndex]
        binding.ivModeIcon.setImageResource(mode.iconRes)
        binding.tvModeName.text = mode.displayName
        binding.tvModeDescription.text = mode.description
        binding.ivModeIcon.contentDescription = mode.displayName
        binding.wheelContainer.animate()
            .scaleX(0.9f).scaleY(0.9f).setDuration(100).withEndAction {
                binding.wheelContainer.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
            }.start()
    }

    private fun openCurrentMode() {
        val mode = modes[currentIndex]
        SpeechManager.speak("Opening ${mode.displayName}")
        val intent = when (mode) {
            AppMode.OBJECT_DETECTION    -> Intent(this, ObjectDetectionActivity::class.java)
            AppMode.FACE_RECOGNITION    -> Intent(this, FaceRecognitionActivity::class.java)
            AppMode.GPS_NAVIGATION      -> Intent(this, NavigationActivity::class.java)
            AppMode.TEXT_DETECTION      -> Intent(this, TextDetectionActivity::class.java)
            AppMode.SCENE_SUMMARIZATION -> Intent(this, SceneSummarizationActivity::class.java)
            AppMode.CURRENCY_DETECTION  -> Intent(this, CurrencyDetectionActivity::class.java)
            AppMode.BARCODE_SCANNER     -> Intent(this, BarcodeScannerActivity::class.java)
            AppMode.COLOR_IDENTIFIER    -> Intent(this, ColorIdentifierActivity::class.java)
            AppMode.SOS                 -> Intent(this, SosActivity::class.java)
            AppMode.SETTINGS            -> Intent(this, SettingsActivity::class.java)
        }
        startActivity(intent)
    }

    private fun triggerSOS() {
        SpeechManager.speak("SOS activated! Sending emergency alert.")
        startActivity(Intent(this, SosActivity::class.java).apply {
            putExtra(SosActivity.EXTRA_AUTO_TRIGGER, true)
        })
    }

    private fun startPushToTalkListening() {
        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Say: Open [mode name]")
        }
        binding.btnVoice.text = "🎙 Listening…"
        binding.btnVoice.isEnabled = false

        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                resetVoiceButton()
                val matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
                for (match in matches) {
                    val lower = match.lowercase()
                    if (lower.contains("open")) {
                        val mode = AppMode.fromVoiceCommand(lower.removePrefix("open ").trim())
                        if (mode != null) {
                            currentIndex = modes.indexOf(mode)
                            updateModeDisplay()
                            openCurrentMode()
                            return
                        }
                    }
                }
                SpeechManager.speak("Sorry, didn't catch that. Say Open followed by a mode name.")
            }
            override fun onError(error: Int) {
                resetVoiceButton()
                SpeechManager.speak("Voice input failed. Please try again.")
            }
            override fun onReadyForSpeech(p: Bundle) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(p: Bundle) {}
            override fun onEvent(t: Int, p: Bundle) {}
        })
        speechRecognizer?.startListening(intent)
    }

    private fun resetVoiceButton() {
        runOnUiThread {
            binding.btnVoice.text = "🎙 Voice Command"
            binding.btnVoice.isEnabled = true
        }
    }

    override fun onResume() { super.onResume(); updateModeDisplay() }

    override fun onDestroy() {
        tapResetHandler.removeCallbacks(tapResetRunnable)
        speechRecognizer?.destroy()
        try { unregisterReceiver(voiceReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }
}
