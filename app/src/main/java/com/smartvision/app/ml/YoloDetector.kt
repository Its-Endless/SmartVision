package com.smartvision.app.ml

import android.content.Context
import android.graphics.*
import androidx.camera.core.ImageProxy
import org.tensorflow.lite.Interpreter
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

data class DetectionResult(
    val label: String,
    val confidence: Float,
    val boundingBox: RectF   // normalized 0..1
)

class YoloDetector(private val context: Context) {

    companion object {
        private const val MODEL_FILE     = "yolov5su_float32.tflite"
        private const val LABELS_FILE    = "coco_labels.txt"
        private const val INPUT_SIZE     = 640
        private const val NUM_THREADS    = 4
        private const val MAX_OUT        = 20
        private const val CONF_THRESH    = 0.30f
        private const val IOU_THRESH     = 0.45f
    }

    private var interpreter: Interpreter? = null
    val labels: List<String> = loadLabels()
    private var filterClasses: Set<String> = emptySet()

    // Output layout detected from model at load time
    private var dim1 = 0   // first output dimension after batch
    private var dim2 = 0   // second output dimension after batch
    // yolov5s  classic:    dim1=25200, dim2=85   → rows=detections, cols=fields
    // yolov5su new style:  dim1=84,    dim2=8400  → rows=fields,    cols=detections  (transposed)
    // yolov5su alt style:  dim1=8400,  dim2=84    → rows=detections, cols=fields
    private var isTransposed = false

    init { loadModel() }

    // ── Setup ────────────────────────────────────────────────────────────────

    private fun loadLabels(): List<String> = try {
        context.assets.open(LABELS_FILE).bufferedReader()
            .readLines().filter { it.isNotBlank() }
    } catch (e: Exception) { emptyList() }

    private fun loadModel() {
        try {
            val afd    = context.assets.openFd(MODEL_FILE)
            val buffer = FileInputStream(afd.fileDescriptor).channel.map(
                FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength
            )
            // CPU only — GPU delegate often fails on mid-range devices with this model
            val options = Interpreter.Options().apply { numThreads = NUM_THREADS }
            interpreter = Interpreter(buffer, options)

            val shape = interpreter!!.getOutputTensor(0).shape()
            // shape = [batch, dim1, dim2]
            dim1 = shape[1]
            dim2 = shape[2]

            // Decide layout:
            // If dim1 is small (<=85) and dim2 is large → transposed [84, 8400]
            isTransposed = (dim1 <= 85 && dim2 > 1000)

            android.util.Log.d("YoloDetector",
                "Model loaded. Output shape: [1,$dim1,$dim2] transposed=$isTransposed labels=${labels.size}")

        } catch (e: Exception) {
            android.util.Log.e("YoloDetector", "Model load FAILED: ${e.message}", e)
            interpreter = null
        }
    }

    // ── Public ───────────────────────────────────────────────────────────────

    fun isLoaded() = interpreter != null

    fun setFilterClasses(classes: Set<String>) { filterClasses = classes }

    fun detect(imageProxy: ImageProxy): List<DetectionResult> {
        val interp = interpreter ?: return emptyList()
        return try {
            val bmp     = imageProxyToBitmap(imageProxy) ?: return emptyList()
            val scaled  = Bitmap.createScaledBitmap(bmp, INPUT_SIZE, INPUT_SIZE, true)
            val input   = bitmapToByteBuffer(scaled)
            val output  = Array(1) { Array(dim1) { FloatArray(dim2) } }
            interp.run(input, output)
            parseOutput(output[0])
        } catch (e: Exception) {
            android.util.Log.e("YoloDetector", "Inference error: ${e.message}", e)
            emptyList()
        }
    }

    // ── Parsing ──────────────────────────────────────────────────────────────

    private fun parseOutput(raw: Array<FloatArray>): List<DetectionResult> {
        return if (isTransposed) parseTransposed(raw) else parseDirect(raw)
    }

    /**
     * Transposed layout [84, 8400]:
     *   row 0 = cx for all 8400 anchors
     *   row 1 = cy, row 2 = w, row 3 = h
     *   rows 4..83 = class scores for all 8400 anchors
     */
    private fun parseTransposed(raw: Array<FloatArray>): List<DetectionResult> {
        val numAnchors = dim2
        val numClasses = dim1 - 4
        val results    = mutableListOf<DetectionResult>()

        for (i in 0 until numAnchors) {
            val cx = raw[0][i] / INPUT_SIZE
            val cy = raw[1][i] / INPUT_SIZE
            val w  = raw[2][i] / INPUT_SIZE
            val h  = raw[3][i] / INPUT_SIZE

            var maxConf = 0f; var maxIdx = 0
            for (c in 0 until numClasses) {
                val v = sigmoid(raw[4 + c][i])
                if (v > maxConf) { maxConf = v; maxIdx = c }
            }
            if (maxConf < CONF_THRESH) continue

            val label = labels.getOrElse(maxIdx) { "unknown" }
            if (filterClasses.isNotEmpty() && label !in filterClasses) continue

            results.add(DetectionResult(
                label, maxConf,
                RectF(
                    (cx - w / 2f).coerceIn(0f, 1f),
                    (cy - h / 2f).coerceIn(0f, 1f),
                    (cx + w / 2f).coerceIn(0f, 1f),
                    (cy + h / 2f).coerceIn(0f, 1f)
                )
            ))
        }
        return nms(results)
    }

    /**
     * Direct layout [8400, 84] or [25200, 85]:
     *   each row = one anchor: [cx, cy, w, h, (obj_conf), cls0..clsN]
     */
    private fun parseDirect(raw: Array<FloatArray>): List<DetectionResult> {
        val hasObjConf  = (dim2 == 85)
        val numClasses  = if (hasObjConf) 80 else dim2 - 4
        val classOffset = if (hasObjConf) 5 else 4
        val results     = mutableListOf<DetectionResult>()

        for (row in raw) {
            val cx      = row[0] / INPUT_SIZE
            val cy      = row[1] / INPUT_SIZE
            val w       = row[2] / INPUT_SIZE
            val h       = row[3] / INPUT_SIZE
            val objConf = if (hasObjConf) sigmoid(row[4]) else 1f

            var maxConf = 0f; var maxIdx = 0
            for (c in 0 until numClasses) {
                val v = sigmoid(row[classOffset + c])
                if (v > maxConf) { maxConf = v; maxIdx = c }
            }

            val conf = objConf * maxConf
            if (conf < CONF_THRESH) continue

            val label = labels.getOrElse(maxIdx) { "unknown" }
            if (filterClasses.isNotEmpty() && label !in filterClasses) continue

            results.add(DetectionResult(
                label, conf,
                RectF(
                    (cx - w / 2f).coerceIn(0f, 1f),
                    (cy - h / 2f).coerceIn(0f, 1f),
                    (cx + w / 2f).coerceIn(0f, 1f),
                    (cy + h / 2f).coerceIn(0f, 1f)
                )
            ))
        }
        return nms(results)
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun sigmoid(x: Float) = (1f / (1f + Math.exp(-x.toDouble()))).toFloat()

    /**
     * Convert ImageProxy → Bitmap safely.
     * Works for both YUV_420_888 and RGBA_8888 formats.
     */
    private fun imageProxyToBitmap(proxy: ImageProxy): Bitmap? = try {
        when (proxy.format) {
            android.graphics.PixelFormat.RGBA_8888 -> {
                val buf = proxy.planes[0].buffer
                val bmp = Bitmap.createBitmap(proxy.width, proxy.height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(buf)
                bmp
            }
            else -> {
                // YUV_420_888 → NV21 → JPEG → Bitmap
                val yBuf  = proxy.planes[0].buffer
                val uBuf  = proxy.planes[1].buffer
                val vBuf  = proxy.planes[2].buffer
                val ySize = yBuf.remaining()
                val uSize = uBuf.remaining()
                val vSize = vBuf.remaining()
                val nv21  = ByteArray(ySize + uSize + vSize)
                yBuf.get(nv21, 0, ySize)
                vBuf.get(nv21, ySize, vSize)
                uBuf.get(nv21, ySize + vSize, uSize)
                val yuv = YuvImage(nv21, ImageFormat.NV21, proxy.width, proxy.height, null)
                val out = ByteArrayOutputStream()
                yuv.compressToJpeg(Rect(0, 0, proxy.width, proxy.height), 85, out)
                val bytes = out.toByteArray()
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }
    } catch (e: Exception) {
        android.util.Log.e("YoloDetector", "Bitmap conversion failed: ${e.message}")
        null
    }

    private fun bitmapToByteBuffer(bmp: Bitmap): ByteBuffer {
        val buf    = ByteBuffer.allocateDirect(4 * INPUT_SIZE * INPUT_SIZE * 3)
        buf.order(ByteOrder.nativeOrder())
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        bmp.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        for (px in pixels) {
            buf.putFloat(((px shr 16) and 0xFF) / 255f)
            buf.putFloat(((px shr 8)  and 0xFF) / 255f)
            buf.putFloat(( px         and 0xFF) / 255f)
        }
        return buf
    }

    private fun nms(list: List<DetectionResult>): List<DetectionResult> {
        val sorted = list.sortedByDescending { it.confidence }.toMutableList()
        val kept   = mutableListOf<DetectionResult>()
        while (sorted.isNotEmpty()) {
            val best = sorted.removeAt(0); kept.add(best)
            sorted.removeAll { iou(it.boundingBox, best.boundingBox) > IOU_THRESH }
        }
        return kept.take(MAX_OUT)
    }

    private fun iou(a: RectF, b: RectF): Float {
        val iL = maxOf(a.left, b.left);  val iT = maxOf(a.top, b.top)
        val iR = minOf(a.right, b.right); val iB = minOf(a.bottom, b.bottom)
        if (iR <= iL || iB <= iT) return 0f
        val inter = (iR - iL) * (iB - iT)
        val union = a.width() * a.height() + b.width() * b.height() - inter
        return if (union <= 0f) 0f else inter / union
    }

    fun close() { interpreter?.close() }
}
