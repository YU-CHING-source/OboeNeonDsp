package com.dsp.oboeneon.youtube

import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.dsp.oboeneon.dsp.CompressorConfig
import com.dsp.oboeneon.dsp.NativeDspBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.pow
import kotlin.math.sqrt

data class YouTubeSessionState(
    val enabled: Boolean = false,
    val useGlobalMix: Boolean = true,
    val activeSessionId: Int = 0,
    val activeAppName: String = "尚未連線",
    val activePackageName: String = "",
    val statusMessage: String = "未啟用系統級 YouTube DSP"
)

/**
 * 系統級串流平台 DSP 管理器（Android 9+ DynamicsProcessing）
 *
 * 解決官方 YouTube / YouTube Music App 預設封鎖 AudioPlaybackCapture 的限制：
 * - 自動掛載官方 YouTube / YouTube Music / Spotify 廣播的 audioSessionId，或掛載 Global Mix (sessionId = 0)
 * - 利用我們 C++ 雙精度 StereoNeonDsp::computeFrequencyResponseDb() 計算完整 16-Band IIR
 *   (Peaking / Lo-Shelf / Hi-Shelf / LPF / HPF / Notch) 的左右聲道合成頻響曲線，
 *   並即時高精度映射至每聲道 32-Band 獨立 DynamicsProcessing PostEq + Preamp + Limiter。
 * - 零重疊回音、免 Root、背景常駐即可直接調整官方 YouTube App 音效。
 */
object SystemSessionDspManager {

    private const val TAG = "SystemSessionDsp"
    private const val SYSTEM_BAND_COUNT = 32

    // 32 個對數分佈截止頻率 (25Hz ~ 20,000Hz) 與各頻帶幾何中心頻率
    private val cutoffFreqs: FloatArray = FloatArray(SYSTEM_BAND_COUNT) { i ->
        val t = i.toDouble() / (SYSTEM_BAND_COUNT - 1).toDouble()
        (25.0 * (20000.0 / 25.0).pow(t)).toFloat()
    }

    private val centerFreqs: FloatArray = FloatArray(SYSTEM_BAND_COUNT) { i ->
        val low = if (i == 0) 20.0 else cutoffFreqs[i - 1].toDouble()
        val high = cutoffFreqs[i].toDouble()
        sqrt(low * high).toFloat()
    }

    private val _state = MutableStateFlow(YouTubeSessionState())
    val state: StateFlow<YouTubeSessionState> = _state.asStateFlow()

    private val lock = Any()
    private var dynamicsProcessing: DynamicsProcessing? = null
    private var attachedSessionId: Int = -1
    private var lastDetectedSessionId: Int = 0
    private var lastDetectedPackage: String = ""

    // 快取目前全域設定供重新掛載 Session 時即時恢復
    private var cachedPreampDb: Float = 0f
    private var cachedBypass: Boolean = false
    private var cachedLimiter: Boolean = true
    private var cachedComp: CompressorConfig = CompressorConfig()

    fun setEnabled(enabled: Boolean, useGlobalMix: Boolean = _state.value.useGlobalMix) {
        synchronized(lock) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                _state.update {
                    it.copy(
                        enabled = false,
                        statusMessage = "系統級 YouTube DSP 需要 Android 9 (API 28) 以上"
                    )
                }
                return
            }

            if (!enabled) {
                releaseEffectLocked()
                _state.update {
                    it.copy(
                        enabled = false,
                        useGlobalMix = useGlobalMix,
                        statusMessage = "已關閉系統級 YouTube DSP"
                    )
                }
                return
            }

            val targetSession = if (useGlobalMix || lastDetectedSessionId <= 0) 0 else lastDetectedSessionId
            val ok = attachToSessionLocked(targetSession)
            val appLabel = when {
                targetSession == 0 -> "全域混音 (含 YouTube / YT Music)"
                lastDetectedPackage.isNotEmpty() -> friendlyAppName(lastDetectedPackage)
                else -> "Session #$targetSession"
            }

            _state.update {
                it.copy(
                    enabled = ok,
                    useGlobalMix = useGlobalMix,
                    activeSessionId = if (ok) targetSession else 0,
                    activeAppName = if (ok) appLabel else "掛載失敗",
                    activePackageName = lastDetectedPackage,
                    statusMessage = if (ok) {
                        "已掛載至 $appLabel (32-Band L/R 曲線同步中)"
                    } else {
                        "無法建立系統音效掛載（請確認未與其他 EQ App 衝突）"
                    }
                )
            }

            if (ok) {
                syncFromNativeDspLocked()
            }
        }
    }

    fun onExternalSessionOpened(sessionId: Int, packageName: String) {
        if (sessionId <= 0) return
        synchronized(lock) {
            lastDetectedSessionId = sessionId
            lastDetectedPackage = packageName
            val appLabel = friendlyAppName(packageName)

            val current = _state.value
            if (!current.enabled) {
                _state.update {
                    it.copy(
                        activeAppName = "偵測到 $appLabel (Session #$sessionId)",
                        activePackageName = packageName
                    )
                }
                return
            }

            // 若使用者選擇「專屬 Session 追蹤」模式，或偵測到 YouTube / YT Music，立刻切換掛載至該 Session
            if (!current.useGlobalMix || isYouTubePackage(packageName)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val ok = attachToSessionLocked(sessionId)
                    if (ok) {
                        syncFromNativeDspLocked()
                        _state.update {
                            it.copy(
                                activeSessionId = sessionId,
                                activeAppName = "$appLabel (Session #$sessionId)",
                                activePackageName = packageName,
                                statusMessage = "已鎖定 $appLabel 音訊管線，即時套用 16-Band DSP"
                            )
                        }
                    }
                }
            }
        }
    }

    fun onExternalSessionClosed(sessionId: Int, packageName: String) {
        synchronized(lock) {
            if (sessionId == lastDetectedSessionId) {
                lastDetectedSessionId = 0
                lastDetectedPackage = ""
            }
            val current = _state.value
            if (current.enabled && attachedSessionId == sessionId) {
                if (current.useGlobalMix && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val ok = attachToSessionLocked(0)
                    if (ok) syncFromNativeDspLocked()
                    _state.update {
                        it.copy(
                            activeSessionId = 0,
                            activeAppName = "全域混音 (含 YouTube / YT Music)",
                            statusMessage = "${friendlyAppName(packageName)} 已關閉，切回全域混音待命"
                        )
                    }
                } else {
                    releaseEffectLocked()
                    _state.update {
                        it.copy(
                            activeSessionId = 0,
                            activeAppName = "等待串流 App 播放...",
                            statusMessage = "${friendlyAppName(packageName)} 已停止播放"
                        )
                    }
                }
            }
        }
    }

    /**
     * 從 C++ StereoNeonDsp 取得最新的左右聲道 16-Band IIR 合成頻響與 Compressor 參數，同步更新至 YouTube 系統音效
     */
    fun syncFromNativeDsp(
        preampDb: Float,
        bypass: Boolean,
        limiterEnabled: Boolean,
        compressor: CompressorConfig = cachedComp
    ) {
        synchronized(lock) {
            cachedPreampDb = preampDb
            cachedBypass = bypass
            cachedLimiter = limiterEnabled
            cachedComp = compressor
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                syncFromNativeDspLocked()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun attachToSessionLocked(sessionId: Int): Boolean {
        if (dynamicsProcessing != null && attachedSessionId == sessionId) {
            return true
        }
        releaseEffectLocked()

        return try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                false, 0,
                true, 1, // 啟用單全頻段 Stereo Compressor (MBC)
                true, SYSTEM_BAND_COUNT,
                true
            ).build()

            val dp = DynamicsProcessing(0, sessionId, config)
            dp.enabled = !cachedBypass
            dynamicsProcessing = dp
            attachedSessionId = sessionId
            Log.i(TAG, "Attached DynamicsProcessing (32-band L/R) to audioSession=$sessionId")
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to attach DynamicsProcessing to session=$sessionId", t)
            releaseEffectLocked()
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun syncFromNativeDspLocked() {
        val dp = dynamicsProcessing ?: return
        try {
            dp.enabled = !cachedBypass
            if (cachedBypass) return

            // C++ computeResponseDb 已包含 preampDb，因此先將系統 InputGain 歸零避免雙重放大
            dp.setInputGainAllChannelsTo(0f)

            for (ch in 0..1) {
                val responseDb = NativeDspBridge.computeResponseDb(ch, centerFreqs)
                val eq = DynamicsProcessing.Eq(true, true, SYSTEM_BAND_COUNT)
                for (i in 0 until SYSTEM_BAND_COUNT) {
                    val band = eq.getBand(i)
                    band.isEnabled = true
                    band.cutoffFrequency = cutoffFreqs[i]
                    band.gain = responseDb[i].coerceIn(-30f, 30f)
                }
                dp.setPostEqByChannelIndex(ch, eq)

                // 同步套用系統級全頻段立體聲壓縮器 (MBC Band 0)
                val mbc = DynamicsProcessing.Mbc(true, cachedComp.enabled, 1)
                val mbcBand = mbc.getBand(0)
                mbcBand.isEnabled = cachedComp.enabled
                mbcBand.cutoffFrequency = 20000f
                mbcBand.threshold = cachedComp.thresholdDb.coerceIn(-48f, 0f)
                mbcBand.ratio = cachedComp.ratio.coerceIn(1f, 20f)
                mbcBand.attackTime = cachedComp.attackMs.coerceIn(0.1f, 100f)
                mbcBand.releaseTime = cachedComp.releaseMs.coerceIn(10f, 1000f)
                mbcBand.kneeWidth = cachedComp.kneeDb.coerceIn(0f, 18f)
                mbcBand.noiseGateThreshold = -90f
                mbcBand.expanderRatio = 1f
                mbcBand.preGain = 0f
                mbcBand.postGain = if (cachedComp.enabled) cachedComp.makeupDb.coerceIn(-6f, 24f) else 0f
                dp.setMbcByChannelIndex(ch, mbc)

                val limiter = DynamicsProcessing.Limiter(
                    true,
                    cachedLimiter,
                    0,
                    1.0f,   // attack 1ms
                    60.0f,  // release 60ms
                    10.0f,  // ratio 10:1
                    -0.5f,  // threshold -0.5 dBFS
                    0.0f    // postGain 0 dB
                )
                dp.setLimiterByChannelIndex(ch, limiter)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to sync DynamicsProcessing parameters", t)
        }
    }

    private fun releaseEffectLocked() {
        dynamicsProcessing?.run {
            try {
                enabled = false
                release()
            } catch (_: Throwable) {
            }
        }
        dynamicsProcessing = null
        attachedSessionId = -1
    }

    fun isYouTubePackage(pkg: String): Boolean =
        pkg == "com.google.android.youtube" ||
            pkg == "com.google.android.apps.youtube.music" ||
            pkg == "app.revanced.android.youtube"

    fun friendlyAppName(pkg: String): String = when (pkg) {
        "com.google.android.youtube" -> "YouTube"
        "com.google.android.apps.youtube.music" -> "YouTube Music"
        "com.spotify.music" -> "Spotify"
        "com.apple.android.music" -> "Apple Music"
        "com.aspiro.tidal" -> "TIDAL"
        "com.soundcloud.android" -> "SoundCloud"
        "com.android.chrome" -> "Chrome"
        else -> pkg.substringAfterLast('.').ifBlank { "外部音訊" }
    }
}
