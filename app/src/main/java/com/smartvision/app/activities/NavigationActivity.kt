package com.smartvision.app.activities

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.WindowManager
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import com.smartvision.app.databinding.ActivityNavigationBinding
import com.smartvision.app.services.NavigationService
import com.smartvision.app.utils.SpeechManager
import com.smartvision.app.viewmodels.NavigationViewModel

class NavigationActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNavigationBinding
    private val viewModel: NavigationViewModel by viewModels()

    // SpeechRecognizer MUST be created, used and destroyed on the MAIN thread.
    // Keep it as a field and never touch it from a coroutine / background thread.
    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNavigationBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        observeViewModel()

        binding.btnSpeak.setOnClickListener { listenForDestination() }
        binding.btnStopNav.setOnClickListener { stopNavigation() }
        binding.btnBack.setOnClickListener { finish() }

        SpeechManager.speak(
            "GPS Navigation ready. Tap the Speak Destination button and say where you want to go."
        )
    }

    // ── Voice input ───────────────────────────────────────────────────────────

    private fun listenForDestination() {
        // Everything here runs on the main thread — no coroutines involved
        binding.btnSpeak.isEnabled = false
        binding.btnSpeak.text      = "🎙 Listening…"
        SpeechManager.speak("Where would you like to go?")

        // Destroy any previous instance cleanly
        destroyRecognizer()

        // createSpeechRecognizer requires a Looper on the calling thread (main thread ✓)
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).also { sr ->
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Say your destination")
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 500L)
            }

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle) {
                    val destination = results
                        .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim()
                    resetSpeakButton()
                    if (!destination.isNullOrBlank()) {
                        binding.tvDestination.text = "Destination: $destination"
                        binding.tvInstruction.text = "Finding route…"
                        viewModel.startNavigation(destination)
                    } else {
                        SpeechManager.speak("Could not understand. Please try again.")
                    }
                }
                override fun onError(error: Int) {
                    resetSpeakButton()
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH        -> "No speech detected. Please try again."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT  -> "Listening timed out. Please try again."
                        SpeechRecognizer.ERROR_NETWORK         -> "Network error for voice. Check internet."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Voice busy. Please wait a moment."
                        else -> "Voice input failed (code $error). Please try again."
                    }
                    SpeechManager.speak(msg)
                }
                override fun onReadyForSpeech(p: Bundle) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle) {}
                override fun onEvent(t: Int, p: Bundle) {}
            })

            sr.startListening(intent)
        }
    }

    private fun resetSpeakButton() {
        // Called from RecognitionListener callbacks which are already on main thread
        binding.btnSpeak.isEnabled = true
        binding.btnSpeak.text      = "🎙 Speak Destination"
    }

    // ── ViewModel observers ───────────────────────────────────────────────────

    private fun observeViewModel() {
        viewModel.navigationInstruction.observe(this) { instruction ->
            instruction?.let {
                binding.tvInstruction.text = it
                SpeechManager.speak(it)
            }
        }

        viewModel.distanceToNext.observe(this) { dist ->
            binding.tvDistance.text = dist
        }

        viewModel.isNavigating.observe(this) { navigating ->
            binding.btnStopNav.isEnabled = navigating
            binding.btnSpeak.isEnabled   = !navigating
            if (navigating) {
                startForegroundService(Intent(this, NavigationService::class.java))
            }
        }

        viewModel.navigationError.observe(this) { error ->
            error?.let {
                binding.tvInstruction.text = it
                SpeechManager.speak(it)
                resetSpeakButton()
            }
        }

        viewModel.arrivedAtDestination.observe(this) { arrived ->
            if (arrived) {
                binding.tvInstruction.text = "✅ You have arrived!"
                SpeechManager.speak("You have arrived at your destination.")
            }
        }
    }

    // ── Navigation control ────────────────────────────────────────────────────

    private fun stopNavigation() {
        viewModel.stopNavigation()
        stopService(Intent(this, NavigationService::class.java))
        SpeechManager.speak("Navigation stopped.")
        binding.tvInstruction.text = "Navigation stopped. Tap Speak Destination to start again."
        binding.tvDestination.text = "No destination"
        binding.tvDistance.text    = ""
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    private fun destroyRecognizer() {
        speechRecognizer?.destroy()
        speechRecognizer = null
    }

    override fun onPause() {
        // Stop listening if activity goes to background
        destroyRecognizer()
        super.onPause()
    }

    override fun onDestroy() {
        destroyRecognizer()
        super.onDestroy()
    }
}
