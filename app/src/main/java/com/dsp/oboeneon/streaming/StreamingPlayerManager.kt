package com.dsp.oboeneon.streaming

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.dsp.oboeneon.dsp.NativeDspBridge

data class StreamPreset(
    val title: String,
    val subtitle: String,
    val url: String
)

/**
 * 多協議串流播放管理器 (Media3 ExoPlayer -> Oboe NEON DSP)
 * 支援：HLS (.m3u8)、MPEG-DASH (.mpd)、Icecast/Shoutcast 無損網路電台、FLAC/AAC/MP3/Opus、NAS/WebDAV 串流。
 */
@OptIn(UnstableApi::class)
class StreamingPlayerManager(private val context: Context) {

    companion object {
        val BUILTIN_STREAMS = listOf(
            StreamPreset(
                title = "Radio Paradise (FLAC / AAC Hi-Res)",
                subtitle = "無損網路串流電台",
                url = "https://stream.radioparadise.com/aac-320"
            ),
            StreamPreset(
                title = "SomaFM Groove Salad (256k AAC)",
                subtitle = "電子 / 環境音樂串流",
                url = "https://ice2.somafm.com/groovesalad-256-mp3"
            ),
            StreamPreset(
                title = "Jazz24 (Hi-Fi Stream)",
                subtitle = "爵士樂動態測試串流",
                url = "https://live.amperwave.net/direct/ppm-jazz24aac-ibc1"
            )
        )
    }

    private var player: ExoPlayer? = null
    private val oboeAudioProcessor = OboeAudioProcessor()

    fun initialize(onPlaybackStateChanged: (isPlaying: Boolean, statusText: String) -> Unit) {
        if (player != null) return

        val oboeSampleRate = NativeDspBridge.getSampleRate().coerceAtLeast(44100)

        // 使用 SonicAudioProcessor 將任意串流取樣率無縫對齊 Oboe 硬體取樣率 (如 48kHz / 96kHz)
        val resampler = SonicAudioProcessor().apply {
            setOutputSampleRateHz(oboeSampleRate)
        }

        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(resampler, oboeAudioProcessor))
                    .build()
            }
        }

        player = ExoPlayer.Builder(context, renderersFactory)
            .build()
            .apply {
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        val label = if (isPlaying) "串流播放中 (Oboe NEON)" else "已暫停"
                        onPlaybackStateChanged(isPlaying, label)
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        val text = when (playbackState) {
                            Player.STATE_BUFFERING -> "串流緩衝中..."
                            Player.STATE_READY -> if (isPlaying) "串流播放中 (Oboe NEON)" else "就緒"
                            Player.STATE_ENDED -> "播放結束"
                            else -> "待命"
                        }
                        onPlaybackStateChanged(isPlaying, text)
                    }
                })
            }
    }

    fun playUrl(url: String) {
        val exo = player ?: return
        NativeDspBridge.flushAudio()
        exo.setMediaItem(MediaItem.fromUri(url.trim()))
        exo.prepare()
        exo.play()
    }

    fun togglePlayPause() {
        val exo = player ?: return
        if (exo.isPlaying) {
            exo.pause()
            NativeDspBridge.flushAudio()
        } else {
            exo.play()
        }
    }

    fun stop() {
        player?.stop()
        NativeDspBridge.flushAudio()
    }

    fun release() {
        player?.release()
        player = null
    }
}
