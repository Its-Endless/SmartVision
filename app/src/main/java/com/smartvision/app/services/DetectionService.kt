package com.smartvision.app.services

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.smartvision.app.R
import com.smartvision.app.SmartVisionApp
import com.smartvision.app.activities.ObjectDetectionActivity

class DetectionService : Service() {

    companion object {
        private const val NOTIFICATION_ID = 103
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, ObjectDetectionActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, SmartVisionApp.CHANNEL_DETECTION)
            .setContentTitle("Smart Vision")
            .setContentText("Object detection running")
            .setSmallIcon(R.drawable.ic_mode_objects)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
