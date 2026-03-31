package com.smartvision.app.face

import android.graphics.*
import android.graphics.ImageFormat
import android.graphics.YuvImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.*
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Wraps ML Kit Face Detection.
 * Returns detected Face objects + a cropped Bitmap per face.
 * No TFLite model file required.
 */
class FaceDetectorHelper {

    data class FaceResult(
        val face: Face,
        val croppedBitmap: Bitmap
    )

    private val detector: FaceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.12f)
            .enableTracking()           // gives each face a stable trackingId
            .build()
    )

    suspend fun detectFaces(imageProxy: ImageProxy): List<FaceResult> {
        val bitmap = imageProxyToBitmap(imageProxy) ?: return emptyList()
        val inputImage = InputImage.fromBitmap(bitmap, imageProxy.imageInfo.rotationDegrees)

        return suspendCancellableCoroutine { cont ->
            detector.process(inputImage)
                .addOnSuccessListener { faces ->
                    val results = faces.mapNotNull { face ->
                        val crop = cropFace(bitmap, face) ?: return@mapNotNull null
                        FaceResult(face, crop)
                    }
                    cont.resume(results)
                }
                .addOnFailureListener { cont.resume(emptyList()) }
        }
    }

    private fun cropFace(bitmap: Bitmap, face: Face): Bitmap? = try {
        val box    = face.boundingBox
        val left   = maxOf(box.left, 0)
        val top    = maxOf(box.top, 0)
        val right  = minOf(box.right, bitmap.width)
        val bottom = minOf(box.bottom, bitmap.height)
        if (right <= left || bottom <= top) null
        else Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
    } catch (e: Exception) { null }

    private fun imageProxyToBitmap(imageProxy: ImageProxy): Bitmap? = try {
        val yBuf  = imageProxy.planes[0].buffer
        val uBuf  = imageProxy.planes[1].buffer
        val vBuf  = imageProxy.planes[2].buffer
        val ySize = yBuf.remaining(); val uSize = uBuf.remaining(); val vSize = vBuf.remaining()
        val nv21  = ByteArray(ySize + uSize + vSize)
        yBuf.get(nv21, 0, ySize)
        vBuf.get(nv21, ySize, vSize)
        uBuf.get(nv21, ySize + vSize, uSize)
        val yuv = YuvImage(nv21, ImageFormat.NV21, imageProxy.width, imageProxy.height, null)
        val out = ByteArrayOutputStream()
        yuv.compressToJpeg(Rect(0, 0, imageProxy.width, imageProxy.height), 85, out)
        val bytes = out.toByteArray()
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (e: Exception) { null }

    fun close() { detector.close() }
}
