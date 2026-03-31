package com.smartvision.app.face

import android.graphics.PointF
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceLandmark
import kotlin.math.abs
import kotlin.math.sqrt

object LandmarkEmbeddingHelper {

    fun computeSignature(face: Face): FloatArray? {

        val nose = face.getLandmark(FaceLandmark.NOSE_BASE)?.position ?: return null
        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position ?: return null
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position ?: return null
        val leftMouth = face.getLandmark(FaceLandmark.MOUTH_LEFT)?.position ?: return null
        val rightMouth = face.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position ?: return null
        val leftCheek = face.getLandmark(FaceLandmark.LEFT_CHEEK)?.position ?: return null
        val rightCheek = face.getLandmark(FaceLandmark.RIGHT_CHEEK)?.position ?: return null

        val leftEar = face.getLandmark(FaceLandmark.LEFT_EAR)?.position
        val rightEar = face.getLandmark(FaceLandmark.RIGHT_EAR)?.position

        val eyeDist = dist(leftEye, rightEye)
        if (eyeDist < 5f) return null

        fun nd(a: PointF, b: PointF): Float {
            return dist(a, b) / eyeDist
        }

        val eyeMid = PointF(
            (leftEye.x + rightEye.x) / 2f,
            (leftEye.y + rightEye.y) / 2f
        )

        val mouthMid = PointF(
            (leftMouth.x + rightMouth.x) / 2f,
            (leftMouth.y + rightMouth.y) / 2f
        )

        val features = mutableListOf<Float>()

        features.add(nd(leftEye, rightEye))
        features.add(nd(leftEye, nose))
        features.add(nd(rightEye, nose))
        features.add(nd(nose, leftMouth))
        features.add(nd(nose, rightMouth))
        features.add(nd(leftMouth, rightMouth))
        features.add(nd(eyeMid, nose))
        features.add(nd(eyeMid, mouthMid))
        features.add(nd(nose, mouthMid))

        features.add(nd(leftCheek, rightCheek))
        features.add(nd(leftCheek, nose))
        features.add(nd(rightCheek, nose))
        features.add(nd(leftCheek, leftEye))
        features.add(nd(rightCheek, rightEye))
        features.add(nd(leftCheek, leftMouth))
        features.add(nd(rightCheek, rightMouth))

        features.add(abs(nd(leftEye, nose) - nd(rightEye, nose)))
        features.add(abs(nd(leftCheek, nose) - nd(rightCheek, nose)))

        features.add(nd(leftCheek, rightCheek) / maxOf(nd(eyeMid, mouthMid), 0.01f))
        features.add(nd(eyeMid, nose) / maxOf(nd(nose, mouthMid), 0.01f))

        leftEar?.let { features.add(nd(it, leftEye)) }
        rightEar?.let { features.add(nd(it, rightEye)) }

        return normalize(features.toFloatArray())
    }

    fun averageSignatures(samples: List<FloatArray>): FloatArray {

        if (samples.isEmpty()) return FloatArray(0)
        if (samples.size == 1) return samples[0]

        val size = samples[0].size
        val result = FloatArray(size)

        for (sample in samples) {

            val limit = minOf(size, sample.size)

            for (i in 0 until limit) {
                result[i] = result[i] + sample[i]
            }
        }

        for (i in result.indices) {
            result[i] = result[i] / samples.size
        }

        return normalize(result)
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {

        val minLen = minOf(a.size, b.size)
        if (minLen == 0) return 0f

        var dot = 0f
        var na = 0f
        var nb = 0f

        for (i in 0 until minLen) {
            dot = dot + (a[i] * b[i])
            na = na + (a[i] * a[i])
            nb = nb + (b[i] * b[i])
        }

        if (na == 0f || nb == 0f) return 0f

        return dot / (sqrt(na) * sqrt(nb))
    }

    private fun dist(a: PointF, b: PointF): Float {

        val dx = a.x - b.x
        val dy = a.y - b.y

        return sqrt(dx * dx + dy * dy)
    }

    private fun normalize(v: FloatArray): FloatArray {

        var sum = 0f

        for (value in v) {
            sum = sum + value * value
        }

        val norm = sqrt(sum)

        if (norm < 0.000001f) return v

        val result = FloatArray(v.size)

        for (i in v.indices) {
            result[i] = v[i] / norm
        }

        return result
    }
}