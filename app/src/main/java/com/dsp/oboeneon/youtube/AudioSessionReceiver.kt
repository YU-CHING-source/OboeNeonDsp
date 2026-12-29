package com.dsp.oboeneon.youtube

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.util.Log

/**
 * 監聽官方 YouTube、YouTube Music、Spotify、Apple Music 等串流 App 開啟的系統 Audio Session
 */
class AudioSessionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR)
        val packageName = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME).orEmpty()

        if (sessionId == AudioEffect.ERROR || sessionId <= 0) return

        when (action) {
            AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                Log.i("AudioSessionReceiver", "OPEN session=$sessionId pkg=$packageName")
                SystemSessionDspManager.onExternalSessionOpened(sessionId, packageName)
            }
            AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                Log.i("AudioSessionReceiver", "CLOSE session=$sessionId pkg=$packageName")
                SystemSessionDspManager.onExternalSessionClosed(sessionId, packageName)
            }
        }
    }
}
