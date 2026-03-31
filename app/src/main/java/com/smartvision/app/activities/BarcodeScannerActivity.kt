package com.smartvision.app.activities

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.smartvision.app.databinding.ActivityBarcodeScannerBinding
import com.smartvision.app.utils.SpeechManager
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class BarcodeScannerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBarcodeScannerBinding
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler    = Handler(Looper.getMainLooper())
    private val scope          = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val scanner        = BarcodeScanning.getClient()

    @Volatile private var lastScannedValue = ""
    @Volatile private var isLookingUp      = false
    private var lastAnnounceMs = 0L
    private val COOLDOWN_MS    = 5_000L

    // Tracks whether the current result is a URL (to enable browser button)
    private var currentUrl: String? = null
    private var currentRawValue: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBarcodeScannerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding.tvResult.text    = "Point camera at a barcode or QR code."
        binding.tvStatus.text    = "Scanning — on-device, instant"
        binding.actionBar.visibility = View.GONE  // hide Copy/Browser until a result exists

        SpeechManager.speak(
            "Barcode scanner ready. Point camera at a barcode or QR code. " +
            "I will read the result automatically."
        )

        setupCamera()

        binding.btnCopy.setOnClickListener { copyToClipboard() }
        binding.btnBrowser.setOnClickListener { openInBrowser() }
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
                .also { ia -> ia.setAnalyzer(cameraExecutor) { proxy -> analyzeFrame(proxy) } }
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                binding.tvStatus.text = "Camera error: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // ── Scan frame ────────────────────────────────────────────────────────────

    private fun analyzeFrame(imageProxy: ImageProxy) {
        val bmp = imageProxyToBitmap(imageProxy)
        imageProxy.close()
        if (bmp == null || isLookingUp) return

        val input = InputImage.fromBitmap(bmp, 0)
        scanner.process(input)
            .addOnSuccessListener { barcodes ->
                if (barcodes.isEmpty()) {
                    mainHandler.post { binding.tvStatus.text = "No barcode in frame — hold steady" }
                    return@addOnSuccessListener
                }

                val barcode = barcodes.first()
                val value   = barcode.rawValue ?: return@addOnSuccessListener
                val now     = System.currentTimeMillis()

                if (value == lastScannedValue && now - lastAnnounceMs < COOLDOWN_MS) return@addOnSuccessListener
                lastScannedValue = value
                lastAnnounceMs   = now
                currentRawValue  = value

                val format = barcodeFormatName(barcode.format)
                mainHandler.post {
                    binding.tvStatus.text = "✅ $format detected"
                    binding.tvResult.text = value
                }

                when (barcode.valueType) {
                    Barcode.TYPE_URL -> {
                        val url = barcode.url?.url ?: value
                        currentUrl = url
                        showResult("QR Code — URL:\n$url", "URL: $url", showBrowser = true)
                    }
                    Barcode.TYPE_TEXT -> showResult("Text:\n$value", "Text: $value")
                    Barcode.TYPE_CONTACT_INFO -> {
                        val name = barcode.contactInfo?.name?.formattedName ?: "Contact"
                        showResult("Contact card:\n$name", "Contact: $name")
                    }
                    Barcode.TYPE_WIFI -> {
                        val ssid = barcode.wifi?.ssid ?: "Unknown"
                        showResult("WiFi network:\n$ssid", "WiFi: $ssid")
                    }
                    Barcode.TYPE_PHONE -> {
                        val phone = barcode.phone?.number ?: value
                        showResult("Phone number:\n$phone", "Phone: $phone")
                    }
                    Barcode.TYPE_EMAIL -> {
                        val email = barcode.email?.address ?: value
                        currentUrl = "mailto:$email"
                        showResult("Email:\n$email", "Email: $email", showBrowser = true)
                    }
                    else -> {
                        if (isProductBarcode(barcode.format)) lookupProduct(value)
                        else showResult("$format:\n$value", "$format: $value")
                    }
                }
            }
            .addOnFailureListener { Log.e("BarcodeActivity", it.message ?: "Scan error") }
    }

    // ── Product lookup via Open Food Facts ───────────────────────────────────

    private fun lookupProduct(barcode: String) {
        isLookingUp = true
        mainHandler.post { binding.tvStatus.text = "Looking up product…" }
        scope.launch {
            try {
                val url  = "https://world.openfoodfacts.org/api/v2/product/$barcode.json?fields=product_name,brands,quantity,categories"
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000; readTimeout = 8_000
                    setRequestProperty("User-Agent", "SmartVisionApp/1.0 (Android)")
                }
                val code = conn.responseCode
                if (code == 200) {
                    val json    = JSONObject(conn.inputStream.bufferedReader().readText())
                    val status  = json.optInt("status", 0)
                    if (status == 1) {
                        val p    = json.getJSONObject("product")
                        val name = p.optString("product_name", "").trim()
                        val brand= p.optString("brands", "").trim()
                        val qty  = p.optString("quantity", "").trim()
                        val text = buildString {
                            if (name.isNotBlank())  append(name)
                            if (brand.isNotBlank()) append(if (isNotEmpty()) "\nby $brand" else brand)
                            if (qty.isNotBlank())   append(", $qty")
                        }.ifBlank { "Product found — barcode: $barcode" }
                        showResult(text, text.replace("\n", ". "))
                    } else {
                        showResult("Product not found.\nBarcode: $barcode",
                            "Product not in database. Barcode is $barcode.")
                    }
                } else {
                    showResult("Lookup failed (HTTP $code).\nBarcode: $barcode",
                        "Could not look up product.")
                }
            } catch (e: Exception) {
                Log.e("BarcodeActivity", "Lookup: ${e.message}")
                showResult("No internet — barcode:\n$barcode", "Barcode is $barcode.")
            } finally {
                isLookingUp = false
            }
        }
    }

    // ── UI helpers ────────────────────────────────────────────────────────────

    private fun showResult(display: String, speech: String, showBrowser: Boolean = false) {
        mainHandler.post {
            binding.tvResult.text = display
            binding.tvStatus.text = "✅ Scanned"
            // Show action bar with Copy always; Browser only for URLs/emails
            binding.actionBar.visibility  = View.VISIBLE
            binding.btnBrowser.visibility = if (showBrowser) View.VISIBLE else View.GONE
        }
        SpeechManager.speak(speech)
    }

    private fun copyToClipboard() {
        val text = currentRawValue ?: binding.tvResult.text.toString()
        if (text.isBlank()) return
        val clip = ClipData.newPlainText("Barcode result", text)
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
        SpeechManager.speak("Copied.")
    }

    private fun openInBrowser() {
        val url = currentUrl ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "No browser found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isProductBarcode(fmt: Int) = fmt in listOf(
        Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8,
        Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E,
        Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39
    )

    private fun barcodeFormatName(fmt: Int) = when (fmt) {
        Barcode.FORMAT_QR_CODE    -> "QR Code"
        Barcode.FORMAT_EAN_13     -> "EAN-13"
        Barcode.FORMAT_EAN_8      -> "EAN-8"
        Barcode.FORMAT_UPC_A      -> "UPC-A"
        Barcode.FORMAT_UPC_E      -> "UPC-E"
        Barcode.FORMAT_CODE_128   -> "Code 128"
        Barcode.FORMAT_CODE_39    -> "Code 39"
        Barcode.FORMAT_DATA_MATRIX -> "Data Matrix"
        else -> "Barcode"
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

    override fun onDestroy() {
        cameraExecutor.shutdown(); scanner.close()
        scope.cancel(); mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
