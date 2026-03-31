package com.smartvision.app.utils

import android.content.Context
import android.content.SharedPreferences

object PreferencesManager {

    private const val PREFS_NAME = "smart_vision_prefs"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    // ── Permissions ──────────────────────────────────────────────────────────
    fun arePermissionsGranted(): Boolean = prefs.getBoolean("permissions_granted", false)
    fun setPermissionsGranted(value: Boolean) = prefs.edit().putBoolean("permissions_granted", value).apply()

    // ── SOS Contacts ─────────────────────────────────────────────────────────
    fun getSosContacts(): List<String> {
        val raw = prefs.getString("sos_contacts", "") ?: ""
        return raw.split("|").filter { it.isNotBlank() }
    }
    fun setSosContacts(contacts: List<String>) =
        prefs.edit().putString("sos_contacts", contacts.joinToString("|")).apply()

    fun getPrimaryContact(): String? = prefs.getString("primary_contact", null)
    fun setPrimaryContact(contact: String) = prefs.edit().putString("primary_contact", contact).apply()

    // ── Model ────────────────────────────────────────────────────────────────
    fun getModelPreference(): String = prefs.getString("model_pref", "float32") ?: "float32"
    fun setModelPreference(value: String) = prefs.edit().putString("model_pref", value).apply()

    // ── GPU ──────────────────────────────────────────────────────────────────
    fun isGpuEnabled(): Boolean = prefs.getBoolean("gpu_enabled", true)
    fun setGpuEnabled(value: Boolean) = prefs.edit().putBoolean("gpu_enabled", value).apply()

    // ── TTS ──────────────────────────────────────────────────────────────────
    fun isTtsEnabled(): Boolean = prefs.getBoolean("tts_enabled", true)
    fun setTtsEnabled(value: Boolean) = prefs.edit().putBoolean("tts_enabled", value).apply()

    // ── Voice Commands ───────────────────────────────────────────────────────
    fun isVoiceCommandsEnabled(): Boolean = prefs.getBoolean("voice_commands_enabled", true)
    fun setVoiceCommandsEnabled(value: Boolean) = prefs.edit().putBoolean("voice_commands_enabled", value).apply()

    // ── Language ─────────────────────────────────────────────────────────────
    // "en" = English, "hi" = Hindi
    fun getLanguage(): String = prefs.getString("language", "en") ?: "en"
    fun setLanguage(value: String) = prefs.edit().putString("language", value).apply()
    fun isHindi(): Boolean = getLanguage() == "hi"
}
