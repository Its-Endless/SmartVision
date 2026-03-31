package com.smartvision.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.smartvision.app.utils.SpeechManager
import com.smartvision.app.utils.PreferencesManager

class SmartVisionApp : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannels()
        SpeechManager.init(this)
        PreferencesManager.init(this)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)

            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_VOICE, "Voice Commands",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Background voice command listener" })

            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_DETECTION, "Object Detection",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Live object detection service" })

            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_NAVIGATION, "Navigation",
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Walking navigation directions" })

            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_SOS, "SOS Alerts",
                NotificationManager.IMPORTANCE_MAX
            ).apply {
                description = "Emergency SOS notifications"
                enableVibration(true)
                enableLights(true)
            })
        }
    }

    companion object {
        lateinit var instance: SmartVisionApp
            private set

        const val CHANNEL_VOICE      = "channel_voice"
        const val CHANNEL_DETECTION  = "channel_detection"
        const val CHANNEL_NAVIGATION = "channel_navigation"
        const val CHANNEL_SOS        = "channel_sos"
    }
}
