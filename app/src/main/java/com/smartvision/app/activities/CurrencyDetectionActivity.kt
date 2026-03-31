package com.smartvision.app.activities

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.smartvision.app.databinding.ActivityCurrencyDetectionBinding
import com.smartvision.app.utils.GeminiHelper
import com.smartvision.app.utils.SpeechManager
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class CurrencyDetectionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCurrencyDetectionBinding
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val scope          = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile private var latestBitmap: Bitmap? = null
    @Volatile private var isAnalyzing = false

    private val PROMPT =
        "You are helping a visually impaired person identify currency. " +
        "Examine this image. Identify every banknote or coin visible. " +
        "State: country, denomination (number), currency name. " +
        "If multiple notes are visible, list each. " +
        "If no currency is visible, say so. Reply in 1-3 sentences. " +
        "Do NOT say 'In this image'. Speak directly."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCurrencyDetectionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding.tvResult.text = "Point camera at a banknote or coin, then tap Identify."
        binding.tvStatus.text = "Powered by Gemini AI"

        SpeechManager.speak("Currency detection ready. Point camera at a banknote and tap Identify.")

        setupCamera()
        binding.btnIdentify.setOnClickListener { identifyCurrency() }
        binding.btnBack.setOnClickListener { finish() }
    }

    private fun setupCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview  = Preview.Builder().build()
                .also { it.setSurfaceProvider(binding.cameraPreview.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                .also { ia -> ia.setAnalyzer(cameraExecutor) { proxy ->
                    latestBitmap = imageProxyToBitmap(proxy); proxy.close()
                }}
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                binding.tvStatus.text = "Camera error: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun identifyCurrency() {
        if (isAnalyzing) return
        val bmp = latestBitmap ?: run {
            SpeechManager.speak("Camera not ready. Please wait.")
            return
        }
        isAnalyzing = true
        binding.btnIdentify.isEnabled = false
        binding.tvResult.text         = "Identifying…"
        binding.tvStatus.text         = "Calling Gemini AI…"
        SpeechManager.speak("Identifying.")

        scope.launch {
            val result = GeminiHelper.describeImage(bmp, PROMPT, maxTokens = 150, maxWidthPx = 800)
            withContext(Dispatchers.Main) {
                isAnalyzing = false
                binding.btnIdentify.isEnabled = true
                if (result != null) {
                    binding.tvResult.text  = result
                    binding.tvStatus.text  = "✅ Identified"
                    SpeechManager.speak(result)
                } else {
                    // Show the REAL error so you know if it's API key, quota, or network
                    val err = GeminiHelper.lastError
                    binding.tvResult.text  = "❌ API Error:\n$err"
                    binding.tvStatus.text  = "Failed — see error above"
                    SpeechManager.speak("Could not identify. Check error on screen.")
                }
            }
        }
    }

    private fun imageProxyToBitmap(proxy: ImageProxy): Bitmap? = try {
        val y = proxy.planes[0].buffer; val u = proxy.planes[1].buffer; val v = proxy.planes[2].buffer
        val nv21 = ByteArray(y.remaining() + u.remaining() + v.remaining())
        y.get(nv21, 0, y.remaining()); v.get(nv21, y.capacity(), v.remaining())
        u.get(nv21, y.capacity() + v.capacity(), u.remaining())
        val yuv = YuvImage(nv21, ImageFormat.NV21, proxy.width, proxy.height, null)
        val out = ByteArrayOutputStream()
        yuv.compressToJpeg(Rect(0, 0, proxy.width, proxy.height), 90, out)
        BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
    } catch (e: Exception) { null }

    override fun onDestroy() { cameraExecutor.shutdown(); scope.cancel(); super.onDestroy() }
}
