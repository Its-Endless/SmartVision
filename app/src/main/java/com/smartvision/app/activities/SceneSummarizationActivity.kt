package com.smartvision.app.activities

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.smartvision.app.databinding.ActivitySceneSummarizationBinding
import com.smartvision.app.utils.GeminiHelper
import com.smartvision.app.utils.SpeechManager
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class SceneSummarizationActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySceneSummarizationBinding
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler    = Handler(Looper.getMainLooper())
    private val scope          = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile private var latestBitmap: Bitmap? = null
    @Volatile private var isAnalyzing = false
    private var countDownTimer: CountDownTimer? = null

    private val PROMPT =
        "You are an AI assistant helping a visually impaired person understand their surroundings. " +
        "Describe this scene in 4 to 6 complete sentences." +
        "Cover: what is directly ahead, any people or obstacles, whether indoor or outdoor, " +
        "and anything important for navigation or safety. " +
        "Always finish your last sentence completely. Do NOT cut off mid-sentence. " +
        "Do NOT say 'In this image'."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySceneSummarizationBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding.tvDescription.text = "Pointing camera… auto-capture in 3 seconds."
        binding.tvCountdown.text   = "3"
        binding.tvStatus.text      = "Powered by Gemini AI"

        SpeechManager.speak("Scene summarization active. Describing surroundings in 3 seconds.")

        setupCamera()
        startCountdown()

        binding.btnDescribeNow.setOnClickListener {
            countDownTimer?.cancel()
            binding.tvCountdown.text = ""
            captureAndDescribe()
        }
        binding.btnBack.setOnClickListener { finish() }
    }

    private fun setupCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview  = Preview.Builder().setTargetAspectRatio(AspectRatio.RATIO_4_3).build()
                .also { it.setSurfaceProvider(binding.cameraPreview.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                .also { ia -> ia.setAnalyzer(cameraExecutor) { proxy ->
                    latestBitmap = imageProxyToBitmap(proxy); proxy.close()
                }}
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                binding.tvDescription.text = "Camera error: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun startCountdown() {
        countDownTimer?.cancel()
        countDownTimer = object : CountDownTimer(3_000, 1_000) {
            override fun onTick(ms: Long) { binding.tvCountdown.text = (ms / 1000 + 1).toString() }
            override fun onFinish() { binding.tvCountdown.text = ""; captureAndDescribe() }
        }.start()
    }

    private fun captureAndDescribe() {
        if (isAnalyzing) return
        val bmp = latestBitmap ?: run {
            binding.tvDescription.text = "Camera warming up… retrying."
            mainHandler.postDelayed({ startCountdown() }, 2_000)
            return
        }
        isAnalyzing = true
        binding.btnDescribeNow.isEnabled = false
        binding.tvDescription.text = "Analyzing scene…"
        binding.tvStatus.text      = "Calling Gemini AI…"
        SpeechManager.speak("Analyzing.")

        scope.launch {
            // maxTokens = 350 — enough for 3 full sentences without cutoff
            val result = GeminiHelper.describeImage(bmp, PROMPT, maxTokens = 600)
            withContext(Dispatchers.Main) {
                isAnalyzing = false
                binding.btnDescribeNow.isEnabled = true
                if (result != null) {
                    binding.tvDescription.text = result
                    binding.tvStatus.text      = "✅ Described — next after speech ends"
                    // Only start the next countdown AFTER TTS finishes speaking the full result
                    SpeechManager.speakThenDo(result) {
                        mainHandler.post { startCountdown() }
                    }
                } else {
                    binding.tvDescription.text = "❌ Error:\n${GeminiHelper.lastError}"
                    binding.tvStatus.text      = "Error — retrying in 5s"
                    SpeechManager.speak("Analysis failed.")
                    // Error case: nothing to wait for, use a short fixed delay
                    mainHandler.postDelayed({ startCountdown() }, 5_000)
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
        countDownTimer?.cancel(); cameraExecutor.shutdown()
        scope.cancel(); mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
