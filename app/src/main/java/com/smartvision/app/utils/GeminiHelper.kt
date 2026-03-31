package com.smartvision.app.utils

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import com.smartvision.app.BuildConfig

/**
 * Shared Gemini Vision API helper.
 *
 * KEY FIX: Uses OkHttp instead of HttpURLConnection.
 * HttpURLConnection.outputStream.write() does NOT guarantee the connection is
 * properly established before writing on all Android OEM builds. OkHttp handles
 * this correctly with proper connection pooling and retry logic.
 *
 * lastError is set on every call — activities show it when result is null
 * so the user sees the real reason (bad API key / quota / no internet / etc.)
 */
object GeminiHelper {

    private const val TAG      = "GeminiHelper"
    const val API_KEY          = BuildConfig.GEMINI_API_KEY
    private const val MODEL    = "gemini-2.5-flash"
    private const val ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent"

    // lastError is exposed so activities can display the real failure reason
    var lastError: String = "Unknown error"
        private set

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // ── Public API ────────────────────────────────────────────────────────────

    suspend fun describeImage(
        bitmap: Bitmap,
        prompt: String,
        maxTokens: Int = 500,
        maxWidthPx: Int = 640
    ): String? = withContext(Dispatchers.IO) {
        lastError = "Unknown error"
        try {
            val b64 = bitmapToBase64(scaleBitmap(bitmap, maxWidthPx))
            val bodyJson = buildJson(b64, prompt, maxTokens)
            Log.d(TAG, "POST to Gemini, body ${bodyJson.length} bytes")

            val request = Request.Builder()
                .url("$ENDPOINT?key=$API_KEY")
                .post(bodyJson.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                .header("Accept", "application/json")
                .build()

            http.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string() ?: ""
                Log.d(TAG, "HTTP ${response.code}  body[:200]: ${bodyStr.take(200)}")
                if (response.isSuccessful) {
                    parseResponse(bodyStr)
                } else {
                    lastError = "HTTP ${response.code}: ${bodyStr.take(300)}"
                    Log.e(TAG, "Gemini error: $lastError")
                    null
                }
            }
        } catch (e: java.net.UnknownHostException) {
            lastError = "No internet — DNS failure. Check WiFi/mobile data."
            Log.e(TAG, lastError)
            null
        } catch (e: java.net.SocketTimeoutException) {
            lastError = "Request timed out. Check internet speed."
            Log.e(TAG, lastError)
            null
        } catch (e: javax.net.ssl.SSLHandshakeException) {
            lastError = "SSL error: ${e.message}"
            Log.e(TAG, lastError)
            null
        } catch (e: Exception) {
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            Log.e(TAG, "describeImage exception: $lastError", e)
            null
        }
    }

    // ── JSON builder ──────────────────────────────────────────────────────────

    private fun buildJson(imageB64: String, prompt: String, maxTokens: Int): String =
        JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply {
                            put("inline_data", JSONObject().apply {
                                put("mime_type", "image/jpeg")
                                put("data", imageB64)
                            })
                        })
                        put(JSONObject().apply { put("text", prompt) })
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("maxOutputTokens", maxTokens)
                put("temperature", 0.5)
            })
        }.toString()

    private fun parseResponse(json: String): String? = try {
        JSONObject(json)
            .getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
            .trim()
    } catch (e: Exception) {
        lastError = "Response parse error: ${e.message}"
        Log.e(TAG, "$lastError  json=${json.take(200)}")
        null
    }

    // ── Bitmap helpers ────────────────────────────────────────────────────────

    fun scaleBitmap(src: Bitmap, maxW: Int): Bitmap {
        if (src.width <= maxW) return src
        val r = maxW.toFloat() / src.width
        return Bitmap.createScaledBitmap(src, maxW, (src.height * r).toInt(), true)
    }

    fun bitmapToBase64(bmp: Bitmap, quality: Int = 82): String {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
