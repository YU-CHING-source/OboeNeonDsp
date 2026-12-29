package com.dsp.oboeneon.youtube

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * 讓 YouTube / YouTube Music 背景調音時不被 Android 系統休眠或回收的前景服務
 */
class YouTubeDspService : Service() {

    companion object {
        const val ACTION_START = "com.dsp.oboeneon.ACTION_START_YT_DSP"
        const val ACTION_STOP = "com.dsp.oboeneon.ACTION_STOP_YT_DSP"
        const val EXTRA_USE_GLOBAL_MIX = "extra_use_global_mix"

        private const val CHANNEL_ID = "oboe_neon_yt_dsp"
        private const val NOTIFICATION_ID = 1002
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val useGlobalMix = intent.getBooleanExtra(EXTRA_USE_GLOBAL_MIX, true)
                startForeground(NOTIFICATION_ID, createNotification())
                SystemSessionDspManager.setEnabled(enabled = true, useGlobalMix = useGlobalMix)
            }
            ACTION_STOP -> {
                SystemSessionDspManager.setEnabled(enabled = false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        SystemSessionDspManager.setEnabled(enabled = false)
        super.onDestroy()
    }

    private fun createNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "YouTube / 串流平台 16-Band DSP",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("YouTube 16-Band DSP 背景調音中")
            .setContentText("已連線系統音訊管線，支援 YouTube / YT Music 即時調整")
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setOngoing(true)
            .build()
    }
}
