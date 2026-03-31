package com.smartvision.app.viewmodels

import android.app.Application
import androidx.camera.core.ImageProxy
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.smartvision.app.ml.DetectionResult
import com.smartvision.app.ml.YoloDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ObjectDetectionViewModel(application: Application) : AndroidViewModel(application) {

    private val detector = YoloDetector(application)

    private val _detections       = MutableLiveData<List<DetectionResult>>()
    val detections: LiveData<List<DetectionResult>> = _detections

    private val _ttsAlert         = MutableLiveData<String?>()
    val ttsAlert: LiveData<String?> = _ttsAlert

    private val _detectionSummary = MutableLiveData<String>()
    val detectionSummary: LiveData<String> = _detectionSummary

    private val _modelError       = MutableLiveData<String?>()
    val modelError: LiveData<String?> = _modelError

    // --- TTS cooldown per label ---
    private val ttsCooldowns = mutableMapOf<String, Long>()
    private val COOLDOWN_MS  = 4000L   // 4 seconds between same object spoken

    // Only speak these classes — everything else is shown on screen but not spoken
    private val speakableClasses = setOf(
        "person", "car", "truck", "bus", "motorcycle", "bicycle",
        "dog", "cat", "horse", "cow",
        "chair", "couch", "bed", "dining table",
        "bottle", "cup", "fork", "knife", "bowl",
        "backpack", "handbag", "umbrella", "suitcase",
        "cell phone", "laptop", "keyboard", "mouse", "tv",
        "door", "stairs", "toilet", "sink"
    )

    // Confidence threshold for speaking (higher = only speak when we're really sure)
    private val SPEAK_CONF_THRESHOLD = 0.55f
    // Confidence threshold for showing bounding box on screen
    private val DISPLAY_CONF_THRESHOLD = 0.35f

    // Track the last spoken sentence to avoid repeating exact same sentence back to back
    private var lastSpokenSentence = ""
    private var lastSpokenTime = 0L

    init {
        if (!detector.isLoaded()) {
            _modelError.postValue(
                "Model file not found. Place 'yolov5su_float32.tflite' in app/src/main/assets/ and rebuild."
            )
        }
    }

    fun processFrame(imageProxy: ImageProxy) {
        if (!detector.isLoaded()) { imageProxy.close(); return }

        viewModelScope.launch(Dispatchers.Default) {
            val results = detector.detect(imageProxy)
            imageProxy.close()

            // All detections above display threshold — shown as bounding boxes
            val displayResults = results
                .filter { it.confidence >= DISPLAY_CONF_THRESHOLD }
                .sortedByDescending { it.confidence }

            _detections.postValue(displayResults)

            // Summary line: top 5 objects with confidence %
            val summary = displayResults.take(5)
                .joinToString("  •  ") { "${it.label} ${(it.confidence * 100).toInt()}%" }
            _detectionSummary.postValue(if (summary.isNotEmpty()) summary else "Scanning…")

            // --- Smart TTS logic ---
            // 1. Only consider speakable classes above speak threshold
            val speakCandidates = displayResults
                .filter { it.label in speakableClasses && it.confidence >= SPEAK_CONF_THRESHOLD }

            if (speakCandidates.isEmpty()) return@launch

            val now = System.currentTimeMillis()

            // 2. Build a spoken sentence from the most confident unique objects
            // Group by label, take highest confidence per label
            val topByLabel = speakCandidates
                .groupBy { it.label }
                .mapValues { (_, v) -> v.maxByOrNull { it.confidence }!! }

            // 3. For each unique label that has cooled down, queue an alert
            topByLabel.values
                .sortedByDescending { it.confidence }  // highest confidence speaks first
                .take(2)  // max 2 objects per cycle to avoid speaking forever
                .forEach { det ->
                    val last = ttsCooldowns[det.label] ?: 0L
                    if (now - last >= COOLDOWN_MS) {
                        ttsCooldowns[det.label] = now
                        val sentence = buildSentence(det)
                        // Don't repeat the exact same sentence twice in a row quickly
                        if (sentence != lastSpokenSentence || now - lastSpokenTime > 6000L) {
                            lastSpokenSentence = sentence
                            lastSpokenTime = now
                            _ttsAlert.postValue(sentence)
                        }
                    }
                }
        }
    }

    private fun distanceLabel(det: DetectionResult): String {
        val area = det.boundingBox.width() * det.boundingBox.height()
        return when {
            area > 0.30f -> "very close"
            area > 0.12f -> "nearby"
            area > 0.04f -> "ahead"
            else         -> "in the distance"
        }
    }

    private fun buildSentence(det: DetectionResult): String {
        val dist = distanceLabel(det)
        val conf = (det.confidence * 100).toInt()
        return when (det.label) {
            "person"              -> "Person $dist."
            "car"                 -> "Car $dist, be careful."
            "truck"               -> "Truck $dist, be careful."
            "bus"                 -> "Bus $dist."
            "motorcycle","bicycle"-> "${det.label} $dist."
            "dog"                 -> "Dog $dist."
            "cat"                 -> "Cat $dist."
            "chair"               -> "Chair $dist."
            "stairs"              -> "Stairs $dist, be cautious."
            "door"                -> "Door $dist."
            "cell phone"          -> "Phone $dist."
            "bottle"              -> "Bottle $dist."
            else                  -> "${det.label} $dist."
        }
        // conf is available if you want to add "I'm 82% sure" etc.
    }

    override fun onCleared() { detector.close(); super.onCleared() }
}
