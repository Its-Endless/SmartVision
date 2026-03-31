package com.smartvision.app.activities

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.smartvision.app.databinding.ActivityTextDetectionBinding
import com.smartvision.app.utils.SpeechManager
import java.util.concurrent.Executors

class TextDetectionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTextDetectionBinding
    private val cameraExecutor  = Executors.newSingleThreadExecutor()
    private val textRecognizer  = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val handler         = Handler(Looper.getMainLooper())

    // Latest frame held for capture
    @Volatile private var latestBitmap: android.graphics.Bitmap? = null

    // Whether a capture is requested
    @Volatile private var captureRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTextDetectionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding.tvDetectedText.text = "Point camera at text, then tap Capture."
        binding.tvStatus.text = "Live preview — tap Capture to read text"

        SpeechManager.speak(
            "Text detection ready. Point the camera at any text and tap the Capture button to read it."
        )

        setupCamera()

        // Capture button — grab current frame and run OCR
        binding.btnCapture.setOnClickListener {
            val bmp = latestBitmap
            if (bmp == null) {
                SpeechManager.speak("No frame available yet. Please wait a moment.")
                return@setOnClickListener
            }
            binding.btnCapture.isEnabled = false
            binding.tvStatus.text = "Reading text…"
            SpeechManager.speak("Reading.")
            recognizeFromBitmap(bmp)
        }

        binding.btnBack.setOnClickListener { finish() }
    }

    private fun setupCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()

            val preview = Preview.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .build()
                .also { it.setSurfaceProvider(binding.cameraPreview.surfaceProvider) }

            // Analysis just stores the latest bitmap — no heavy processing every frame
            val analysis = ImageAnalysis.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { ia ->
                    ia.setAnalyzer(cameraExecutor) { imageProxy ->
                        latestBitmap = imageProxyToBitmap(imageProxy)
                        imageProxy.close()
                    }
                }

            try {
                provider.unbindAll()
                provider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
                )
            } catch (e: Exception) {
                SpeechManager.speak("Camera error.")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun recognizeFromBitmap(bitmap: android.graphics.Bitmap) {
        val input = InputImage.fromBitmap(bitmap, 0)
        textRecognizer.process(input)
            .addOnSuccessListener { result ->
                val text  = result.text.trim()
                val clean = text.replace(Regex("\\s+"), " ").take(800)

                handler.post {
                    binding.btnCapture.isEnabled = true
                    if (clean.isBlank()) {
                        binding.tvDetectedText.text = "No text found in this frame.\nTry holding the camera steady and closer to the text."
                        binding.tvStatus.text = "No text detected"
                        SpeechManager.speak("No text found. Try holding the camera closer and steadier.")
                    } else {
                        binding.tvDetectedText.text = clean
                        binding.tvStatus.text = "Text captured — tap Capture for new scan"
                        SpeechManager.speak(clean)
                    }
                }
            }
            .addOnFailureListener { e ->
                handler.post {
                    binding.btnCapture.isEnabled = true
                    binding.tvStatus.text = "Recognition failed"
                    binding.tvDetectedText.text = "Error: ${e.message}"
                    SpeechManager.speak("Text recognition failed. Please try again.")
                }
            }
    }

    private fun imageProxyToBitmap(proxy: ImageProxy): android.graphics.Bitmap? = try {
        val yBuf = proxy.planes[0].buffer
        val uBuf = proxy.planes[1].buffer
        val vBuf = proxy.planes[2].buffer
        val ySize = yBuf.remaining(); val uSize = uBuf.remaining(); val vSize = vBuf.remaining()
        val nv21 = ByteArray(ySize + uSize + vSize)
        yBuf.get(nv21, 0, ySize)
        vBuf.get(nv21, ySize, vSize)
        uBuf.get(nv21, ySize + vSize, uSize)
        val yuv = android.graphics.YuvImage(
            nv21, android.graphics.ImageFormat.NV21, proxy.width, proxy.height, null
        )
        val out = java.io.ByteArrayOutputStream()
        yuv.compressToJpeg(android.graphics.Rect(0, 0, proxy.width, proxy.height), 90, out)
        val bytes = out.toByteArray()
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (e: Exception) { null }

    override fun onDestroy() {
        cameraExecutor.shutdown()
        textRecognizer.close()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
