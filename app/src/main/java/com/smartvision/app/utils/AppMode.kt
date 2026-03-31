package com.smartvision.app.utils

import com.smartvision.app.R

enum class AppMode(
    val displayName: String,
    val iconRes: Int,
    val description: String
) {
    OBJECT_DETECTION(
        displayName = "Object Detection",
        iconRes     = R.drawable.ic_mode_objects,
        description = "Detect and announce nearby objects, people, and obstacles in real time."
    ),
    FACE_RECOGNITION(
        displayName = "Face Recognition",
        iconRes     = R.drawable.ic_mode_face,
        description = "Identify saved people using Gemini AI — just 1-2 photos needed per person."
    ),
    GPS_NAVIGATION(
        displayName = "GPS Navigation",
        iconRes     = R.drawable.ic_mode_gps,
        description = "Get turn-by-turn walking directions spoken aloud."
    ),
    TEXT_DETECTION(
        displayName = "Text Detection",
        iconRes     = R.drawable.ic_mode_text,
        description = "Read text from signs, documents, and labels out loud."
    ),
    SCENE_SUMMARIZATION(
        displayName = "Scene Summary",
        iconRes     = R.drawable.ic_mode_scene,
        description = "Gemini AI describes your surroundings every 3 seconds."
    ),
    CURRENCY_DETECTION(
        displayName = "Currency",
        iconRes     = R.drawable.ic_mode_currency,
        description = "Identify banknotes and coins — country, denomination, and value."
    ),
    BARCODE_SCANNER(
        displayName = "Barcode Scanner",
        iconRes     = R.drawable.ic_mode_barcode,
        description = "Scan barcodes and QR codes. Reads product name and details aloud."
    ),
    COLOR_IDENTIFIER(
        displayName = "Color Identifier",
        iconRes     = R.drawable.ic_mode_color,
        description = "Point at any object and hear its color described in detail."
    ),
    SOS(
        displayName = "SOS",
        iconRes     = R.drawable.ic_mode_sos,
        description = "Send emergency alert with your location to your SOS contacts."
    ),
    SETTINGS(
        displayName = "Settings",
        iconRes     = R.drawable.ic_mode_settings,
        description = "Configure app preferences, SOS contacts, and model options."
    );

    companion object {
        fun fromVoiceCommand(input: String): AppMode? {
            val lower = input.lowercase()
            return entries.firstOrNull { mode ->
                mode.displayName.lowercase().split(" ").any { word -> lower.contains(word) }
            }
        }
    }
}
