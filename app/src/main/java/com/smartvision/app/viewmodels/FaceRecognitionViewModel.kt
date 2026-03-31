package com.smartvision.app.viewmodels

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.camera.core.ImageProxy
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.smartvision.app.db.FaceDatabase
import com.smartvision.app.db.FaceEntity
import com.smartvision.app.utils.SpeechManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.sqrt

// ── Data class ────────────────────────────────────────────────────────────────

data class FaceResult(
    val name: String?,
    val confidence: Float,
    val boxLeft: Float,
    val boxTop: Float,
    val boxRight: Float,
    val boxBottom: Float
)

// ── ViewModel ─────────────────────────────────────────────────────────────────

class FaceRecognitionViewModel(application: Application) : AndroidViewModel(application) {

    private val TAG = "FaceRecogVM"
    private val db  = FaceDatabase.getDatabase(application)

    // ── State machine ─────────────────────────────────────────────────────────
    private enum class Mode { DETECTING, COLLECTING, TRAINING, LISTENING }
    @Volatile private var mode = Mode.DETECTING

    // ── LiveData ──────────────────────────────────────────────────────────────
    val faceResults     = MutableLiveData<List<FaceResult>>()
    val ttsAlert        = MutableLiveData<String?>()
    val statusText      = MutableLiveData("Point camera at a face")
    val faceCount       = MutableLiveData(0)
    val promptForName   = MutableLiveData(false)
    val captureProgress = MutableLiveData(0)

    // ── ML Kit ────────────────────────────────────────────────────────────────
    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setMinFaceSize(0.08f)
            .enableTracking()
            .build()
    )

    // ── Recognition ───────────────────────────────────────────────────────────
    private var lastRecogMs    = 0L
    private val RECOG_INTERVAL = 2_000L
    private var lastOverlay    = emptyList<FaceResult>()
    private val THRESHOLD      = 0.72f

    // ── TTS cooldown ──────────────────────────────────────────────────────────
    private val spokenTimes    = mutableMapOf<String, Long>()
    private val SPEAK_COOLDOWN = 8_000L

    // ── Sample collection ─────────────────────────────────────────────────────
    private val samples        = mutableListOf<FloatArray>()
    private val SAMPLES_NEEDED = 30
    private var lastSampleMs   = 0L
    private val SAMPLE_INTERVAL= 150L

    // ── Pending embedding (after training, before name saved) ─────────────────
    @Volatile private var pendingEmbedding: FloatArray? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    // ── Frame processing ──────────────────────────────────────────────────────

    fun processFrame(imageProxy: ImageProxy) {
        val rawW     = imageProxy.width
        val rawH     = imageProxy.height
        val rotation = imageProxy.imageInfo.rotationDegrees

        viewModelScope.launch(Dispatchers.Default) {
            // Convert to Bitmap BEFORE closing proxy
            val rawBmp = imageProxyToBitmap(imageProxy)
            imageProxy.close()
            if (rawBmp == null) return@launch

            // ML Kit on bitmap (proxy is now closed — this is the correct order)
            val faces = detectFaces(rawBmp, rotation)
            faceCount.postValue(faces.size)

            if (faces.isEmpty()) {
                faceResults.postValue(emptyList())
                if (mode == Mode.DETECTING) statusText.postValue("No face detected")
                return@launch
            }

            // Display dimensions after rotation
            val dispW = if (rotation == 90 || rotation == 270) rawH.toFloat() else rawW.toFloat()
            val dispH = if (rotation == 90 || rotation == 270) rawW.toFloat() else rawH.toFloat()

            val placeholders = faces.map { face ->
                val b = face.boundingBox
                FaceResult(
                    name       = null, confidence = 0f,
                    boxLeft    = (b.left.toFloat()   / dispW).coerceIn(0f, 1f),
                    boxTop     = (b.top.toFloat()    / dispH).coerceIn(0f, 1f),
                    boxRight   = (b.right.toFloat()  / dispW).coerceIn(0f, 1f),
                    boxBottom  = (b.bottom.toFloat() / dispH).coerceIn(0f, 1f)
                )
            }

            when (mode) {
                Mode.DETECTING -> {
                    faceResults.postValue(applyLastNames(placeholders))
                    val now = System.currentTimeMillis()
                    if (now - lastRecogMs >= RECOG_INTERVAL) {
                        lastRecogMs = now
                        recognizeAll(rawBmp, rotation, faces, placeholders)
                    }
                }
                Mode.COLLECTING -> {
                    faceResults.postValue(placeholders)
                    collectSample(rawBmp, rotation, faces)
                }
                else -> faceResults.postValue(placeholders)
            }
        }
    }

    // ── ML Kit ───────────────────────────────────────────────────────────────

    private suspend fun detectFaces(bitmap: Bitmap, rotation: Int): List<Face> =
        suspendCancellableCoroutine { cont ->
            detector.process(InputImage.fromBitmap(bitmap, rotation))
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resume(emptyList()) }
        }

    // ── Recognition ──────────────────────────────────────────────────────────

    private suspend fun recognizeAll(
        rawBmp: Bitmap, rotation: Int,
        faces: List<Face>, placeholders: List<FaceResult>
    ) = withContext(Dispatchers.IO) {
        val stored = db.faceDao().getAllFaces()
        if (stored.isEmpty()) {
            statusText.postValue("${faces.size} face(s) — tap Save to add a person")
            return@withContext
        }

        val upright = rotateBitmap(rawBmp, rotation)
        val results = placeholders.toMutableList()
        val nowMs   = System.currentTimeMillis()

        for (i in faces.indices) {
            val b    = faces[i].boundingBox
            val crop = safeCrop(upright, b.left, b.top, b.right, b.bottom) ?: continue
            val emb  = computeEmbedding(crop)
            if (emb.isEmpty()) continue

            var bestName  = ""
            var bestScore = 0f
            for (entity in stored) {
                val storedEmb = entity.embeddingFloatArray()
                if (storedEmb.size != emb.size) continue
                val score = cosine(emb, storedEmb)
                if (score > bestScore) { bestScore = score; bestName = entity.name }
            }

            if (bestScore >= THRESHOLD && bestName.isNotBlank()) {
                results[i] = results[i].copy(name = bestName, confidence = bestScore)
                val last = spokenTimes[bestName] ?: 0L
                if (nowMs - last >= SPEAK_COOLDOWN) {
                    spokenTimes[bestName] = nowMs
                    ttsAlert.postValue(bestName)
                }
            }
        }

        lastOverlay = results
        faceResults.postValue(results)

        val known   = results.count { it.name != null }
        val unknown = results.count { it.name == null }
        statusText.postValue("${faces.size} face(s): " + buildList {
            if (known   > 0) add("$known known")
            if (unknown > 0) add("$unknown unknown")
        }.joinToString(", "))
    }

    // ── Sample collection ─────────────────────────────────────────────────────

    private fun collectSample(rawBmp: Bitmap, rotation: Int, faces: List<Face>) {
        val now = System.currentTimeMillis()
        if (now - lastSampleMs < SAMPLE_INTERVAL) return
        if (faces.isEmpty()) return

        val face    = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() } ?: return
        val upright = rotateBitmap(rawBmp, rotation)
        val b       = face.boundingBox
        val crop    = safeCrop(upright, b.left, b.top, b.right, b.bottom) ?: return
        val emb     = computeEmbedding(crop)
        if (emb.isEmpty()) return

        synchronized(samples) {
            samples.add(emb)
            lastSampleMs = now
            val count = samples.size
            captureProgress.postValue(count)
            statusText.postValue("📸 Capturing: $count / $SAMPLES_NEEDED — hold still")

            if (count >= SAMPLES_NEEDED) {
                mode = Mode.TRAINING
                trainAndAskName()
            }
        }
    }

    // ── Training ─────────────────────────────────────────────────────────────

    private fun trainAndAskName() {
        viewModelScope.launch(Dispatchers.Default) {
            statusText.postValue("Computing face signature…")
            val meanEmb = meanEmbedding(samples)
            synchronized(samples) { samples.clear() }
            pendingEmbedding = meanEmb
            captureProgress.postValue(0)

            // KEY FIX: Switch to LISTENING mode but do NOT trigger promptForName yet.
            // Instead use speakThenDo — the microphone will only open AFTER the TTS
            // finishes saying "Say this person's name". This prevents ERROR_NO_MATCH
            // caused by the mic recording our own TTS audio.
            mode = Mode.LISTENING
            statusText.postValue("🎙 Say the person's name…")

            // speakThenDo fires promptForName only after audio finishes
            SpeechManager.speakThenDo("Capture complete. Say this person's name.") {
                promptForName.postValue(true)
            }
        }
    }

    // ── Save flow ─────────────────────────────────────────────────────────────

    fun initiateSaveFace() {
        if (mode != Mode.DETECTING) {
            ttsAlert.postValue("Already capturing. Please wait.")
            return
        }
        synchronized(samples) { samples.clear() }
        captureProgress.postValue(0)
        mode = Mode.COLLECTING
        statusText.postValue("📸 Starting capture — hold still")
        ttsAlert.postValue("Starting capture. Hold the camera steady and face the person.")
    }

    /**
     * Open the microphone for name input.
     * Called from Activity ONLY after TTS finishes (via speakThenDo).
     * Uses the current app language for speech recognition.
     */
    fun listenForName(activity: Activity) {
        val audio = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        mainHandler.post {
            // Mute ALL audio streams to prevent echo
            SpeechManager.stop()
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,        AudioManager.ADJUST_MUTE, 0)
            audio.adjustStreamVolume(AudioManager.STREAM_ACCESSIBILITY, AudioManager.ADJUST_MUTE, 0)

            val sr = SpeechRecognizer.createSpeechRecognizer(activity)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle) {
                    unmute(audio); sr.destroy()
                    val name = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim()
                    if (!name.isNullOrBlank()) {
                        saveFace(name)
                    } else {
                        // Retry once before giving up
                        retryListenOnce(activity, audio)
                    }
                }
                override fun onError(errorCode: Int) {
                    unmute(audio); sr.destroy()
                    Log.w(TAG, "Voice error $errorCode")
                    if (errorCode == SpeechRecognizer.ERROR_NO_MATCH ||
                        errorCode == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        // Retry once — common on first attempt
                        retryListenOnce(activity, audio)
                    } else {
                        cancelSave("Voice error. Tap Save Face and try again.")
                    }
                }
                override fun onReadyForSpeech(p: Bundle) {
                    statusText.postValue("🎙 Listening — say the name now…")
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle) {}
                override fun onEvent(t: Int, p: Bundle) {}
            })

            sr.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,  RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,     1)
                // Use app language (en-US or hi-IN)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE,        SpeechManager.recognizerLocale())
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, SpeechManager.recognizerLocale())
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
                // Give extra time for the user to start speaking
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            })
        }
    }

    /** One automatic retry without TTS so there's no echo risk */
    private fun retryListenOnce(activity: Activity, audio: AudioManager) {
        statusText.postValue("🎙 Didn't catch that — say the name again…")
        mainHandler.postDelayed({
            val sr2 = SpeechRecognizer.createSpeechRecognizer(activity)
            sr2.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle) {
                    unmute(audio); sr2.destroy()
                    val name = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim()
                    if (!name.isNullOrBlank()) saveFace(name)
                    else cancelSave("Still couldn't hear. Tap Save Face and try again.")
                }
                override fun onError(e: Int) {
                    unmute(audio); sr2.destroy()
                    cancelSave("Voice error ($e). Tap Save Face and try again.")
                }
                override fun onReadyForSpeech(p: Bundle) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle) {}
                override fun onEvent(t: Int, p: Bundle) {}
            })
            sr2.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, SpeechManager.recognizerLocale())
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1000L)
            })
        }, 500L)
    }

    private fun unmute(audio: AudioManager) {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,        AudioManager.ADJUST_UNMUTE, 0)
        audio.adjustStreamVolume(AudioManager.STREAM_ACCESSIBILITY, AudioManager.ADJUST_UNMUTE, 0)
    }

    // ── Persist face ──────────────────────────────────────────────────────────

    private fun saveFace(name: String) {
        val emb = pendingEmbedding ?: run { cancelSave("No embedding. Tap Save Face and try again."); return }
        pendingEmbedding = null
        viewModelScope.launch(Dispatchers.IO) {
            val embStr   = FaceEntity.floatArrayToEmbedding(emb)
            val existing = db.faceDao().getAllFaces().filter { it.name == name }
            if (existing.size >= 3) db.faceDao().deleteFace(existing.first())
            db.faceDao().insertFace(FaceEntity(name = name, embedding = embStr))
            val total = db.faceDao().getAllFaces().count { it.name == name }

            mode = Mode.DETECTING
            promptForName.postValue(false)
            captureProgress.postValue(0)
            statusText.postValue("✅ Saved: $name ($total sample${if (total > 1) "s" else ""})")
            ttsAlert.postValue(
                "Saved $name. " +
                if (total < 2) "Tap Save again in different lighting for better accuracy."
                else "Recognition ready."
            )
        }
    }

    private fun cancelSave(msg: String) {
        mode = Mode.DETECTING
        pendingEmbedding = null
        synchronized(samples) { samples.clear() }
        promptForName.postValue(false)
        captureProgress.postValue(0)
        statusText.postValue("Point camera at a face")
        ttsAlert.postValue(msg)
    }

    // ── Embedding math ────────────────────────────────────────────────────────

    private val EMBED_SIZE = 48

    private fun computeEmbedding(crop: Bitmap): FloatArray {
        val resized = Bitmap.createScaledBitmap(crop, EMBED_SIZE, EMBED_SIZE, true)
        val pixels  = FloatArray(EMBED_SIZE * EMBED_SIZE)
        for (y in 0 until EMBED_SIZE) {
            for (x in 0 until EMBED_SIZE) {
                val p = resized.getPixel(x, y)
                val r = (p shr 16 and 0xFF).toFloat()
                val g = (p shr 8  and 0xFF).toFloat()
                val b = (p        and 0xFF).toFloat()
                pixels[y * EMBED_SIZE + x] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            }
        }
        val mean     = pixels.average().toFloat()
        val variance = pixels.map { (it - mean) * (it - mean) }.average().toFloat()
        val std      = sqrt(variance.toDouble()).toFloat().coerceAtLeast(0.001f)
        return FloatArray(pixels.size) { (pixels[it] - mean) / std }
    }

    private fun meanEmbedding(list: List<FloatArray>): FloatArray {
        if (list.isEmpty()) return FloatArray(0)
        val size   = list[0].size
        val result = FloatArray(size)
        for (emb in list) for (i in 0 until size) result[i] += emb[i]
        for (i in result.indices) result[i] = result[i] / list.size.toFloat()
        return result
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0f; var normA = 0f; var normB = 0f
        for (i in a.indices) { dot += a[i] * b[i]; normA += a[i] * a[i]; normB += b[i] * b[i] }
        val denom = sqrt(normA.toDouble()) * sqrt(normB.toDouble())
        return if (denom < 1e-8) 0f else (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    // ── Bitmap helpers ────────────────────────────────────────────────────────

    private fun rotateBitmap(src: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return src
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private fun safeCrop(bmp: Bitmap, left: Int, top: Int, right: Int, bottom: Int): Bitmap? {
        val l = left.coerceIn(0, bmp.width  - 1)
        val t = top.coerceIn(0,  bmp.height - 1)
        val r = right.coerceIn(l + 1, bmp.width)
        val b = bottom.coerceIn(t + 1, bmp.height)
        return if (r <= l || b <= t) null
        else Bitmap.createBitmap(bmp, l, t, r - l, b - t)
    }

    private fun applyLastNames(list: List<FaceResult>): List<FaceResult> =
        list.mapIndexed { i, fr -> fr.copy(name = lastOverlay.getOrNull(i)?.name) }

    private fun imageProxyToBitmap(proxy: ImageProxy): Bitmap? = try {
        val y = proxy.planes[0].buffer; val u = proxy.planes[1].buffer; val v = proxy.planes[2].buffer
        val nv21 = ByteArray(y.remaining() + u.remaining() + v.remaining())
        y.get(nv21, 0, y.remaining()); v.get(nv21, y.capacity(), v.remaining())
        u.get(nv21, y.capacity() + v.capacity(), u.remaining())
        val yuv = YuvImage(nv21, ImageFormat.NV21, proxy.width, proxy.height, null)
        val out = ByteArrayOutputStream()
        yuv.compressToJpeg(Rect(0, 0, proxy.width, proxy.height), 85, out)
        BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
    } catch (e: Exception) { null }

    override fun onCleared() { detector.close(); super.onCleared() }
}
