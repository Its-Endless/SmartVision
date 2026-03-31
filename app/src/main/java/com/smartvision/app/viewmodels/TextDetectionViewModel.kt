package com.smartvision.app.viewmodels

import android.app.Application
import androidx.camera.core.ImageProxy
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class TextDetectionViewModel(application: Application) : AndroidViewModel(application) {

    // ML Kit text recognizer — fully on-device, no model download needed
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private val _detectedText = MutableLiveData<String?>()
    val detectedText: LiveData<String?> = _detectedText

    private val _ttsAlert = MutableLiveData<String?>()
    val ttsAlert: LiveData<String?> = _ttsAlert

    private val _isProcessing = MutableLiveData<Boolean>(false)
    val isProcessing: LiveData<Boolean> = _isProcessing

    private var latestText: String = ""
    private var lastFrameText: String = ""
    private var frameSkip = 0

    fun processFrame(imageProxy: ImageProxy) {
        // Process every 10th frame to save battery
        frameSkip++
        if (frameSkip % 10 != 0) { imageProxy.close(); return }

        viewModelScope.launch(Dispatchers.Default) {
            try {
                val image = InputImage.fromMediaImage(
                    imageProxy.image ?: run { imageProxy.close(); return@launch },
                    imageProxy.imageInfo.rotationDegrees
                )
                recognizer.process(image)
                    .addOnSuccessListener { result ->
                        val text = result.text.trim()
                        latestText = text
                        // Only update UI if text changed meaningfully
                        if (text != lastFrameText && text.isNotBlank()) {
                            lastFrameText = text
                            _detectedText.postValue(text)
                        } else if (text.isBlank()) {
                            _detectedText.postValue(null)
                        }
                        imageProxy.close()
                    }
                    .addOnFailureListener { imageProxy.close() }
            } catch (e: Exception) {
                imageProxy.close()
            }
        }
    }

    /** Called when user taps "Read Text" button — speaks the current detected text */
    fun readCurrentText() {
        val text = latestText.trim()
        if (text.isBlank()) {
            _ttsAlert.postValue("No text detected. Point the camera at text and try again.")
            return
        }
        _isProcessing.postValue(true)
        // Clean up the text a bit before speaking
        val cleaned = text
            .replace(Regex("\\s+"), " ")
            .replace(Regex("[^a-zA-Z0-9 .,!?;:'\"\\-]"), " ")
            .trim()
        _ttsAlert.postValue(cleaned)
        _isProcessing.postValue(false)
    }

    override fun onCleared() {
        recognizer.close()
        super.onCleared()
    }
}
