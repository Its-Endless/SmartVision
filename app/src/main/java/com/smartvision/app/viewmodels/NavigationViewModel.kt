package com.smartvision.app.viewmodels

import android.annotation.SuppressLint
import android.app.Application
import android.location.Location
import android.os.Looper
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.google.android.gms.location.*
import com.smartvision.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume

data class RouteStep(
    val instruction: String,
    val distanceMeters: Int,
    val endLat: Double,
    val endLng: Double
)

class NavigationViewModel(application: Application) : AndroidViewModel(application) {

    private val TAG = "NavigationVM"
    private val fusedClient = LocationServices.getFusedLocationProviderClient(application)

    private val _instruction  = MutableLiveData<String?>()
    val navigationInstruction: LiveData<String?> = _instruction

    private val _distance     = MutableLiveData<String>()
    val distanceToNext: LiveData<String> = _distance

    private val _isNavigating = MutableLiveData(false)
    val isNavigating: LiveData<Boolean> = _isNavigating

    private val _error        = MutableLiveData<String?>()
    val navigationError: LiveData<String?> = _error

    private val _arrived      = MutableLiveData(false)
    val arrivedAtDestination: LiveData<Boolean> = _arrived

    private var routeSteps = emptyList<RouteStep>()
    private var stepIndex  = 0

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { onLocationUpdate(it) }
        }
    }

    // ========================= START NAVIGATION =========================

    @SuppressLint("MissingPermission")
    fun startNavigation(destination: String) {
        viewModelScope.launch(Dispatchers.IO) {

            _error.postValue(null)
            _instruction.postValue("Getting your GPS location…")

            val origin: Location? = suspendCancellableCoroutine { cont ->
                try {

                    fusedClient.lastLocation.addOnSuccessListener { loc ->
                        if (loc != null && !cont.isCompleted) {
                            cont.resume(loc)
                        }
                    }

                    val req = LocationRequest.Builder(
                        Priority.PRIORITY_HIGH_ACCURACY,
                        1000L
                    ).setMaxUpdates(1).build()

                    val singleCallback = object : LocationCallback() {
                        override fun onLocationResult(r: LocationResult) {
                            fusedClient.removeLocationUpdates(this)
                            if (!cont.isCompleted) cont.resume(r.lastLocation)
                        }
                    }

                    fusedClient.requestLocationUpdates(
                        req,
                        singleCallback,
                        Looper.getMainLooper()
                    )

                    cont.invokeOnCancellation {
                        fusedClient.removeLocationUpdates(singleCallback)
                    }

                } catch (e: Exception) {

                    Log.e(TAG, "Location error: ${e.message}", e)

                    if (!cont.isCompleted) {
                        cont.resume(null)
                    }
                }
            }

            if (origin == null) {
                postError("Could not get your location. Make sure GPS is enabled.")
                return@launch
            }

            Log.d(TAG, "Origin: ${origin.latitude}, ${origin.longitude}")

            val apiKey = BuildConfig.GOOGLE_DIRECTIONS_API_KEY

            if (apiKey.isBlank() || apiKey == "YOUR_GOOGLE_DIRECTIONS_API_KEY") {
                postError("Google Directions API key not set. Add it in app/build.gradle.")
                return@launch
            }

            _instruction.postValue("Finding route to $destination…")

            val steps = callDirectionsApi(origin, destination, apiKey)
                ?: return@launch

            if (steps.isEmpty()) {
                postError("No walking route to \"$destination\". Try adding your city name.")
                return@launch
            }

            routeSteps = steps
            stepIndex  = 0

            _isNavigating.postValue(true)

            announceStep()

            withContext(Dispatchers.Main) {
                startLocationUpdates()
            }
        }
    }

    fun stopNavigation() {
        _isNavigating.postValue(false)
        stopLocationUpdates()
        routeSteps = emptyList()
        stepIndex  = 0
        _distance.postValue("")
        _instruction.postValue(null)
    }

    // ========================= DIRECTIONS API =========================

    private fun callDirectionsApi(
        origin: Location,
        destination: String,
        apiKey: String
    ): List<RouteStep>? {

        return try {

            val enc = URLEncoder.encode(destination, "UTF-8")

            val urlStr =
                "https://maps.googleapis.com/maps/api/directions/json" +
                        "?origin=${origin.latitude},${origin.longitude}" +
                        "&destination=$enc&mode=walking&key=$apiKey"

            Log.d(TAG, "Calling: $urlStr")

            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
            }

            val code = conn.responseCode

            Log.d(TAG, "HTTP $code")

            if (code != 200) {
                postError("Server error ($code). Check API key.")
                return null
            }

            val body = conn.inputStream.bufferedReader().readText()

            val json = JSONObject(body)

            val status = json.getString("status")

            Log.d(TAG, "Status: $status")

            when (status) {

                "OK" -> parseSteps(json)

                "NOT_FOUND" -> {
                    postError("Location \"$destination\" not found.")
                    null
                }

                "ZERO_RESULTS" -> {
                    postError("No walking route to \"$destination\".")
                    null
                }

                "REQUEST_DENIED" -> {
                    postError("API key denied. Enable Directions API.")
                    null
                }

                "OVER_DAILY_LIMIT" -> {
                    postError("API quota exceeded.")
                    null
                }

                else -> {
                    postError("Route error: ${json.optString("error_message", status)}")
                    null
                }
            }

        } catch (e: Exception) {

            Log.e(TAG, "Network error", e)

            postError("Network error: ${e.message}")

            null
        }
    }

    private fun parseSteps(json: JSONObject): List<RouteStep> {

        val steps = mutableListOf<RouteStep>()

        val routes = json.getJSONArray("routes")

        if (routes.length() == 0) return steps

        val stepsArr = routes
            .getJSONObject(0)
            .getJSONArray("legs")
            .getJSONObject(0)
            .getJSONArray("steps")

        for (i in 0 until stepsArr.length()) {

            val s = stepsArr.getJSONObject(i)

            val e = s.getJSONObject("end_location")

            steps.add(
                RouteStep(
                    instruction = stripHtml(
                        s.getString("html_instructions")
                    ),
                    distanceMeters = s
                        .getJSONObject("distance")
                        .getInt("value"),
                    endLat = e.getDouble("lat"),
                    endLng = e.getDouble("lng")
                )
            )
        }

        return steps
    }

    // ========================= LOCATION UPDATES =========================

    private fun onLocationUpdate(loc: Location) {

        if (routeSteps.isEmpty() || stepIndex >= routeSteps.size) return

        val step = routeSteps[stepIndex]

        val target = Location("").apply {
            latitude = step.endLat
            longitude = step.endLng
        }

        val dist = loc.distanceTo(target)

        _distance.postValue("${dist.toInt()}m to next turn")

        if (dist < 20f) {

            stepIndex++

            if (stepIndex >= routeSteps.size) {

                _arrived.postValue(true)

                _isNavigating.postValue(false)

                stopLocationUpdates()

            } else {

                announceStep()
            }
        }
    }

    private fun announceStep() {

        routeSteps.getOrNull(stepIndex)?.let {

            _instruction.postValue(
                "${it.instruction}. In ${it.distanceMeters} metres."
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {

        val req = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            3000L
        )
            .setMinUpdateDistanceMeters(5f)
            .build()

        fusedClient.requestLocationUpdates(
            req,
            locationCallback,
            Looper.getMainLooper()
        )
    }

    private fun stopLocationUpdates() {
        fusedClient.removeLocationUpdates(locationCallback)
    }

    private fun postError(msg: String) {

        Log.e(TAG, msg)

        _error.postValue(msg)

        _instruction.postValue(null)

        _isNavigating.postValue(false)
    }
    private fun stripHtml(html: String): String {
        return html
            .replace(Regex("<[^>]*>"), "")
            .replace("&nbsp;", " ")
            .trim()
    }

    override fun onCleared() {

        stopLocationUpdates()

        super.onCleared()
    }
}