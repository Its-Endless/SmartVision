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
import com.smartvision.app.databinding.ActivityColorIdentifierBinding
import com.smartvision.app.utils.GeminiHelper
import com.smartvision.app.utils.SpeechManager
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class ColorIdentifierActivity : AppCompatActivity() {

    private lateinit var binding: ActivityColorIdentifierBinding
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler    = Handler(Looper.getMainLooper())
    private val scope          = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile private var latestBitmap: Bitmap? = null
    @Volatile private var isAnalyzing = false

    private var autoRunnable: Runnable? = null
    private val AUTO_INTERVAL = 5_000L

    private val PROMPT_CENTER =
        "You are helping a visually impaired person identify colors. " +
        "Look at the CENTER of this image — that is what the person is pointing at. " +
        "Identify the exact shade and color of the object or surface at the center. " +
        "Always complete your sentence fully. " +
        "Reply in 1 complete sentence. Example: 'The object in the center is a deep royal blue.' " +
        "Do NOT say 'In this image'."

    private val PROMPT_SCENE =
        "Briefly describe the dominant colors of objects in this scene. " +
        "Always complete every sentence. " +
        "Example: 'The shirt is white, the table is dark brown, and the floor is light grey.' " +
        "Reply in 1 to 2 complete sentences. Do NOT say 'In this image'."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityColorIdentifierBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding.tvResult.text = "Point at an object. Auto-identifies every 5 seconds."
        binding.tvStatus.text = "Powered by Gemini AI"

        SpeechManager.speak("Color identifier. Point camera at any object. Identifying every 5 seconds.")

        setupCamera()
        scheduleAuto()

        binding.btnIdentifyNow.setOnClickListener { cancelAuto(); identify(PROMPT_CENTER, schedule = true) }
        binding.btnSceneColors.setOnClickListener { cancelAuto(); identify(PROMPT_SCENE, schedule = true) }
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
            } catch (e: Exception) { binding.tvStatus.text = "Camera error: ${e.message}" }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun scheduleAuto() {
        autoRunnable = Runnable { identify(PROMPT_CENTER, schedule = true) }
        mainHandler.postDelayed(autoRunnable!!, AUTO_INTERVAL)
    }

    private fun cancelAuto() { autoRunnable?.let { mainHandler.removeCallbacks(it) } }

    private fun identify(prompt: String, schedule: Boolean) {
        if (isAnalyzing) { if (schedule) scheduleAuto(); return }
        val bmp = latestBitmap ?: run { if (schedule) scheduleAuto(); return }
        isAnalyzing = true
        binding.btnIdentifyNow.isEnabled = false
        binding.btnSceneColors.isEnabled = false
        binding.tvStatus.text = "Calling Gemini AI…"

        scope.launch {
            // maxTokens = 250 — enough for 2 complete sentences
            val result = GeminiHelper.describeImage(bmp, prompt, maxTokens = 250, maxWidthPx = 480)
            withContext(Dispatchers.Main) {
                isAnalyzing = false
                binding.btnIdentifyNow.isEnabled = true
                binding.btnSceneColors.isEnabled = true
                if (result != null) {
                    binding.tvResult.text = result
                    binding.tvStatus.text = "✅ Color identified — next after speech ends"
                    // Only schedule the next identification AFTER TTS finishes speaking
                    SpeechManager.speakThenDo(result) {
                        if (schedule) mainHandler.post { scheduleAuto() }
                    }
                } else {
                    binding.tvResult.text = "❌ Error:\n${GeminiHelper.lastError}"
                    binding.tvStatus.text = "API error"
                    // Error case: nothing to wait for
                    if (schedule) scheduleAuto()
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
        yuv.compressToJpeg(Rect(0, 0, proxy.width, proxy.height), 85, out)
        BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
    } catch (e: Exception) { null }

    override fun onDestroy() {
        cancelAuto(); cameraExecutor.shutdown()
        scope.cancel(); super.onDestroy()
    }
}
