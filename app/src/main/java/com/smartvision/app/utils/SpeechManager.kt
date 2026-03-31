package com.smartvision.app.utils

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID

object SpeechManager {

    private const val TAG = "SpeechManager"

    private var tts: TextToSpeech? = null
    private var isReady = false
    private val pendingQueue = mutableListOf<String>()

    // Callback invoked when the current utterance finishes — used by face save flow
    private var onDoneCallback: (() -> Unit)? = null

    fun init(context: Context) {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                applyLanguage()
                tts?.setSpeechRate(0.9f)
                tts?.setPitch(1.0f)
                isReady = true

                // Set up the utterance listener once — fires for every speak() call
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        // If a callback is registered, fire it and clear
                        val cb = onDoneCallback
                        if (cb != null) {
                            onDoneCallback = null
                            cb()
                        }
                    }
                    @Deprecated("Deprecated in API 21", ReplaceWith(""))
                    override fun onError(utteranceId: String?) {
                        // Still fire callback on error so mic isn't left waiting forever
                        val cb = onDoneCallback
                        if (cb != null) {
                            onDoneCallback = null
                            cb()
                        }
                    }
                })

                // Drain pending queue
                pendingQueue.forEach { speakNow(it) }
                pendingQueue.clear()
            } else {
                Log.e(TAG, "TTS init failed: $status")
            }
        }
    }

    /** Apply current language preference to TTS engine */
    fun applyLanguage() {
        val locale = if (PreferencesManager.isHindi()) Locale("hi", "IN") else Locale.US
        val result = tts?.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w(TAG, "Language $locale not supported — falling back to English")
            tts?.setLanguage(Locale.US)
        }
        Log.d(TAG, "TTS language set to $locale")
    }

    /** Speak text immediately, interrupting any current speech. */
    fun speak(text: String) {
        if (!PreferencesManager.isTtsEnabled()) return
        if (isReady) speakNow(text)
        else pendingQueue.add(text)
    }

    /**
     * Speak text, then call [onDone] when the utterance finishes.
     * Used by face save flow: speaks "Say the name now" then opens mic ONLY after audio ends.
     * This prevents ERROR_NO_MATCH caused by mic picking up TTS voice.
     */
    fun speakThenDo(text: String, onDone: () -> Unit) {
        if (!PreferencesManager.isTtsEnabled()) {
            // TTS disabled — run callback immediately
            onDone()
            return
        }
        onDoneCallback = onDone
        if (isReady) speakNow(text)
        else {
            pendingQueue.add(text)
            // If not ready yet, callback will fire after the utterance plays
        }
    }

    fun stop() {
        onDoneCallback = null   // cancel any pending callback too
        tts?.stop()
    }

    fun shutdown() {
        onDoneCallback = null
        tts?.shutdown()
        tts = null
        isReady = false
    }

    /** Current locale string for SpeechRecognizer (e.g. "en-US" or "hi-IN") */
    fun recognizerLocale(): String =
        if (PreferencesManager.isHindi()) "hi-IN" else "en-US"

    private fun speakNow(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }
}
