package com.dsp.oboeneon.streaming

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.dsp.oboeneon.dsp.NativeDspBridge
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Media3 ExoPlayer -> Google Oboe 零拷貝 (DirectByteBuffer) 串流橋接處理器
 *
 * 工作管線：
 * [HLS / DASH / FLAC / Icecast 串流]
 *   -> Media3 Decoder
 *   -> SonicAudioProcessor (自動重新採樣對齊 Oboe 硬體取樣率)
 *   -> OboeAudioProcessor (轉為立體聲 Float32 並零拷貝送入 C++ Oboe RingBuffer)
 *   -> Oboe AAudio LowLatency Callback + ARM NEON 16-Band IIR DSP -> 硬體 DAC
 *
 * 下游輸出至 ExoPlayer DefaultAudioSink 填零靜音，由 ExoPlayer 負責串流緩衝與播放時鐘控制，
 * 所有實際發聲皆由 Oboe 超低延遲管線接管。
 */
@OptIn(UnstableApi::class)
class OboeAudioProcessor : BaseAudioProcessor() {

    private var directFloatBuf: ByteBuffer = ByteBuffer
        .allocateDirect(4096 * 2 * 4)
        .order(ByteOrder.nativeOrder())

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val supported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_32BIT

        return if (supported && inputAudioFormat.channelCount >= 1) {
            inputAudioFormat
        } else {
            AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val channels = inputAudioFormat.channelCount
        val bytesPerSample = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> {
                inputBuffer.position(inputBuffer.limit())
                return
            }
        }

        val frameStride = bytesPerSample * channels
        val numFrames = remaining / frameStride
        if (numFrames <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }

        ensureDirectCapacity(numFrames)
        directFloatBuf.clear()

        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        for (frame in 0 until numFrames) {
            val left = readNormalizedSample(inputBuffer, inputAudioFormat.encoding)
            val right = if (channels >= 2) {
                readNormalizedSample(inputBuffer, inputAudioFormat.encoding)
            } else {
                left
            }
            // 若為多聲道 (5.1/7.1)，跳過額外聲道
            if (channels > 2) {
                inputBuffer.position(inputBuffer.position() + (channels - 2) * bytesPerSample)
            }
            directFloatBuf.putFloat(left)
            directFloatBuf.putFloat(right)
        }
        directFloatBuf.flip()

        // 零拷貝送入 C++ Oboe Lock-Free RingBuffer
        NativeDspBridge.writePcmDirect(directFloatBuf, numFrames)

        // 給 ExoPlayer DefaultAudioSink 填零（保持進度條與串流緩衝同步，但避免雙重發聲）
        val silentOut = replaceOutputBuffer(remaining)
        for (i in 0 until remaining) {
            silentOut.put(0)
        }
        silentOut.flip()
    }

    override fun onFlush() {
        NativeDspBridge.flushAudio()
    }

    override fun onReset() {
        NativeDspBridge.flushAudio()
    }

    private fun ensureDirectCapacity(numFrames: Int) {
        val neededBytes = numFrames * 2 * 4
        if (directFloatBuf.capacity() < neededBytes) {
            directFloatBuf = ByteBuffer
                .allocateDirect(neededBytes)
                .order(ByteOrder.nativeOrder())
        }
    }

    private fun readNormalizedSample(buf: ByteBuffer, encoding: Int): Float {
        return when (encoding) {
            C.ENCODING_PCM_16BIT -> buf.short.toFloat() / 32768.0f
            C.ENCODING_PCM_FLOAT -> buf.float
            C.ENCODING_PCM_24BIT -> {
                val b0 = buf.get().toInt() and 0xFF
                val b1 = buf.get().toInt() and 0xFF
                val b2 = buf.get().toInt() // 保留符號位
                val sample24 = (b2 shl 16) or (b1 shl 8) or b0
                sample24.toFloat() / 8388608.0f
            }
            C.ENCODING_PCM_32BIT -> buf.int.toFloat() / 2147483648.0f
            else -> 0f
        }
    }
}
