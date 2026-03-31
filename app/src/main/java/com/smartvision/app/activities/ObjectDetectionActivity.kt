package com.smartvision.app.activities

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.smartvision.app.databinding.ActivityObjectDetectionBinding
import com.smartvision.app.utils.SpeechManager
import com.smartvision.app.viewmodels.ObjectDetectionViewModel
import java.util.concurrent.Executors

class ObjectDetectionActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MODE  = "detection_mode"
    }

    private lateinit var binding: ActivityObjectDetectionBinding
    private val viewModel: ObjectDetectionViewModel by viewModels()
    private val cameraExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityObjectDetectionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Show error immediately if model didn't load
        viewModel.modelError.observe(this) { err ->
            if (err != null) {
                binding.tvDetectionSummary.text = err
                SpeechManager.speak("Model not found. $err")
            }
        }

        setupCamera()
        observeDetections()
        binding.btnBack.setOnClickListener { finish() }

        if (viewModel.modelError.value == null) {
            SpeechManager.speak("Object detection active. Scanning your surroundings.")
        }
    }

    private fun setupCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()

            val preview = Preview.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .build()
                .also { it.setSurfaceProvider(binding.cameraPreview.surfaceProvider) }

            // *** Do NOT force RGBA_8888 — let CameraX use its native YUV format ***
            // YoloDetector handles both YUV and RGBA internally
            val analysis = ImageAnalysis.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { ia ->
                    ia.setAnalyzer(cameraExecutor) { imageProxy ->
                        viewModel.processFrame(imageProxy)
                    }
                }

            try {
                provider.unbindAll()
                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
            } catch (e: Exception) {
                binding.tvDetectionSummary.text = "Camera failed to start: ${e.message}"
                SpeechManager.speak("Camera error. Please restart the app.")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun observeDetections() {
        viewModel.detections.observe(this) { results ->
            binding.overlayView.setDetections(results)
        }
        viewModel.ttsAlert.observe(this) { alert ->
            alert?.let { SpeechManager.speak(it) }
        }
        viewModel.detectionSummary.observe(this) { summary ->
            binding.tvDetectionSummary.text = summary
        }
    }

    override fun onDestroy() {
        cameraExecutor.shutdown()
        super.onDestroy()
    }
}
