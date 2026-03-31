package com.smartvision.app.activities

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.smartvision.app.databinding.ActivityFaceRecognitionBinding
import com.smartvision.app.R
import com.smartvision.app.utils.SpeechManager
import com.smartvision.app.viewmodels.FaceRecognitionViewModel
import java.util.concurrent.Executors

class FaceRecognitionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFaceRecognitionBinding
    private val viewModel: FaceRecognitionViewModel by viewModels()
    private val cameraExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFaceRecognitionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        SpeechManager.speak(
            "Face recognition active. Point camera at a person. " +
            "Recognition checks every 2 seconds. " +
            "Tap Save Face to add a new person — " +
            "just hold still for 4 seconds while we capture 30 samples."
        )

        setupCamera()
        observeViewModel()

        binding.btnSaveFace.setOnClickListener { viewModel.initiateSaveFace() }
        binding.btnBack.setOnClickListener { finish() }
    }

    private fun setupCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview  = Preview.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3).build()
                .also { it.setSurfaceProvider(binding.cameraPreview.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                .also { it.setAnalyzer(cameraExecutor) { img -> viewModel.processFrame(img) } }
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                SpeechManager.speak("Camera error.")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun observeViewModel() {
        viewModel.faceResults.observe(this)   { binding.faceOverlay.setFaces(it) }
        viewModel.ttsAlert.observe(this)      { it?.let { msg -> SpeechManager.speak(msg) } }
        viewModel.statusText.observe(this)    { binding.tvStatus.text = it }
        viewModel.faceCount.observe(this)     {
            binding.tvFaceCount.text = if (it > 0) "$it face${if (it > 1) "s" else ""}" else ""
        }
        viewModel.promptForName.observe(this) { needsName ->
            if (needsName) {
                SpeechManager.speak("Say the person's name now.")
                viewModel.listenForName(this)
            }
        }
        viewModel.captureProgress.observe(this) { count ->
            val visible = count in 1..29
            // Use findViewById to be safe — avoids binding cache issues with old layouts
            val progressBar = findViewById<android.widget.ProgressBar>(R.id.captureProgressBar)
            val progressTv  = findViewById<android.widget.TextView>(R.id.tvCaptureProgress)
            progressBar?.let {
                it.progress   = count
                it.visibility = if (visible) View.VISIBLE else View.GONE
            }
            progressTv?.let {
                it.text       = if (count > 0) "$count / 30" else ""
                it.visibility = if (visible) View.VISIBLE else View.GONE
            }
        }
    }

    override fun onDestroy() { cameraExecutor.shutdown(); super.onDestroy() }
}
