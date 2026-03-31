package com.smartvision.app.navigation

import retrofit2.http.GET
import retrofit2.http.Query

interface DirectionsApiService {
    @GET("maps/api/directions/json")
    suspend fun getDirections(
        @Query("origin")      origin: String,
        @Query("destination") destination: String,
        @Query("mode")        mode: String = "walking",
        @Query("key")         apiKey: String
    ): DirectionsResponse
}

data class DirectionsResponse(
    val status: String,
    val routes: List<DirectionsRoute> = emptyList(),
    val error_message: String? = null
) {
    val errorMessage: String? get() = error_message
}

data class DirectionsRoute(
    val legs: List<DirectionsLeg>,
    val summary: String = ""
)

data class DirectionsLeg(
    val steps: List<DirectionsStep>,
    val distance: ValueText,
    val duration: ValueText,
    val start_address: String = "",
    val end_address: String = ""
)

data class DirectionsStep(
    val html_instructions: String,
    val distance: ValueText,
    val duration: ValueText,
    val start_location: LatLng,
    val end_location: LatLng,
    val travel_mode: String = "WALKING"
)

data class ValueText(val value: Int = 0, val text: String = "")

data class LatLng(val lat: Double = 0.0, val lng: Double = 0.0)

data class RouteStep(
    val instruction: String,
    val distanceMeters: Int,
    val durationSeconds: Int,
    val endLat: Double,
    val endLng: Double
)
