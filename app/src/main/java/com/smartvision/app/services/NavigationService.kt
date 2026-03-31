package com.smartvision.app.services

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.smartvision.app.R
import com.smartvision.app.SmartVisionApp
import com.smartvision.app.activities.NavigationActivity

class NavigationService : Service() {

    companion object {
        private const val NOTIFICATION_ID = 102
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, NavigationActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, SmartVisionApp.CHANNEL_NAVIGATION)
            .setContentTitle("Smart Vision Navigation")
            .setContentText("Walking navigation active")
            .setSmallIcon(R.drawable.ic_mode_gps)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
