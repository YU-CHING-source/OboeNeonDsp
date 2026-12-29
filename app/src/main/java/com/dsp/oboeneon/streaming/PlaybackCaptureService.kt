package com.dsp.oboeneon.streaming

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.dsp.oboeneon.dsp.NativeDspBridge
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android 10+ (API 29+) 外部串流平台音訊即時擷取服務 (AudioPlaybackCapture -> Oboe NEON DSP)
 *
 * 可擷取允許 AudioPlaybackCapture 的第三方串流 App（如 YouTube、瀏覽器串流、Spotify/Tidal/SoundCloud
 * 等支援平台）輸出的浮點 PCM，並零拷貝送入 C++ Google Oboe + ARM NEON 16-Band IIR 引擎進行處理。
 */
class PlaybackCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.dsp.oboeneon.ACTION_START_CAPTURE"
        const val ACTION_STOP = "com.dsp.oboeneon.ACTION_STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "oboe_neon_dsp_capture"
        private const val NOTIFICATION_ID = 1001

        val isCapturing = AtomicBoolean(false)
    }

    private var mediaProjection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, -1)
                    val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(EXTRA_RESULT_DATA)
                    }
                    if (data != null) {
                        startForeground(NOTIFICATION_ID, createNotification())
                        startCapture(resultCode, data)
                    }
                }
            }
            ACTION_STOP -> {
                stopCapture()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    @SuppressLint("MissingPermission")
    private fun startCapture(resultCode: Int, data: Intent) {
        stopCapture()

        val mgr = getSystemService(MediaProjectionManager::class.java)
        val projection = mgr.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection

        val sampleRate = NativeDspBridge.getSampleRate().coerceAtLeast(48000)

        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()

        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(256 * 2 * 4)

        val record = AudioRecord.Builder()
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(minBufBytes)
            .setAudioPlaybackCaptureConfig(captureConfig)
            .build()

        audioRecord = record
        isCapturing.set(true)
        record.startRecording()

        captureThread = Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            val framesPerRead = 256
            val byteCount = framesPerRead * 2 * 4
            val directBuf = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())

            while (isCapturing.get()) {
                directBuf.clear()
                val bytesRead = record.read(directBuf, byteCount, AudioRecord.READ_BLOCKING)
                if (bytesRead > 0) {
                    val frames = bytesRead / 8 // Stereo float32 = 8 bytes/frame
                    if (frames > 0) {
                        NativeDspBridge.writePcmDirect(directBuf, frames)
                    }
                }
            }
        }, "OboeCaptureThread").apply { start() }
    }

    private fun stopCapture() {
        isCapturing.set(false)
        captureThread?.join(300)
        captureThread = null
        audioRecord?.run {
            try {
                stop()
            } catch (_: Throwable) {
            }
            release()
        }
        audioRecord = null
        mediaProjection?.stop()
        mediaProjection = null
        NativeDspBridge.flushAudio()
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    private fun createNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Oboe NEON DSP 串流音訊處理",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Oboe NEON 16-Band DSP 運作中")
            .setContentText("正在即時處理串流平台雙聲道音訊 (<10ms)")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
    }
}
