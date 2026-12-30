package com.dsp.oboeneon.youtube

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.dsp.oboeneon.dsp.BandConfig
import com.dsp.oboeneon.dsp.CompressorConfig
import com.dsp.oboeneon.dsp.FilterType
import org.json.JSONArray
import org.json.JSONObject

/**
 * 內建 YouTube / YouTube Music 專屬播放器 (WebView + 獨立 L/R 16-Band IIR 即時同步)
 *
 * - 可直接登入 YouTube 搜尋與播放影片/音樂
 * - 自動偵測 YouTube MSE (blob:) <video> 元素並掛載獨立左/右聲道 16-Band BiquadFilterNode 鏈
 * - 與上方 16-Band EQ 滑桿即時連動（Peaking / Lo-Shelf / Hi-Shelf / LPF / HPF / Notch）
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeWebPlayer(
    leftBands: List<BandConfig>,
    rightBands: List<BandConfig>,
    compressor: CompressorConfig,
    preampDb: Float,
    masterBypass: Boolean,
    limiterEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    var currentUrl by remember { mutableStateOf("https://m.youtube.com") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val dspPayloadJson = remember(leftBands, rightBands, compressor, preampDb, masterBypass, limiterEnabled) {
        buildDspJson(leftBands, rightBands, compressor, preampDb, masterBypass, limiterEnabled)
    }

    // 只要 16-Band 參數變動，立即同步至 YouTube WebAudio 雙聲道濾波器鏈
    LaunchedEffect(dspPayloadJson, webViewRef) {
        webViewRef?.evaluateJavascript(
            "if (window.__oboeApplyDsp) { window.__oboeApplyDsp($dspPayloadJson); }",
            null
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF0B1120), RoundedCornerShape(12.dp))
            .border(1.dp, Color(0xFF334155), RoundedCornerShape(12.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = currentUrl.contains("m.youtube.com"),
                onClick = {
                    currentUrl = "https://m.youtube.com"
                    webViewRef?.loadUrl(currentUrl)
                },
                label = { Text("YouTube", fontSize = 11.sp) }
            )
            FilterChip(
                selected = currentUrl.contains("music.youtube.com"),
                onClick = {
                    currentUrl = "https://music.youtube.com"
                    webViewRef?.loadUrl(currentUrl)
                },
                label = { Text("YT Music", fontSize = 11.sp) }
            )
            OutlinedButton(
                onClick = { webViewRef?.goBack() },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("返回", fontSize = 11.sp)
            }
            OutlinedButton(
                onClick = {
                    webViewRef?.evaluateJavascript(INJECTED_DSP_SCRIPT, null)
                    webViewRef?.evaluateJavascript(
                        "if (window.__oboeApplyDsp) { window.__oboeApplyDsp($dspPayloadJson); }",
                        null
                    )
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("重新同步DSP", fontSize = 11.sp)
            }
        }

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.userAgentString =
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean = false

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            view?.evaluateJavascript(INJECTED_DSP_SCRIPT, null)
                            view?.evaluateJavascript(
                                "if (window.__oboeApplyDsp) { window.__oboeApplyDsp($dspPayloadJson); }",
                                null
                            )
                        }
                    }

                    loadUrl(currentUrl)
                    webViewRef = this
                }
            }
        )
    }
}

private fun buildDspJson(
    leftBands: List<BandConfig>,
    rightBands: List<BandConfig>,
    comp: CompressorConfig,
    preampDb: Float,
    bypass: Boolean,
    limiter: Boolean
): String {
    fun FilterType.toWebType(): String = when (this) {
        FilterType.PEAKING -> "peaking"
        FilterType.LOW_SHELF -> "lowshelf"
        FilterType.HIGH_SHELF -> "highshelf"
        FilterType.LOW_PASS -> "lowpass"
        FilterType.HIGH_PASS -> "highpass"
        FilterType.NOTCH -> "notch"
    }

    fun bandsToArray(list: List<BandConfig>): JSONArray = JSONArray().apply {
        list.forEach { b ->
            put(
                JSONObject().apply {
                    put("enabled", b.enabled)
                    put("type", b.type.toWebType())
                    put("freq", b.frequencyHz.toDouble())
                    put("q", b.q.toDouble())
                    put("gain", b.gainDb.toDouble())
                }
            )
        }
    }

    return JSONObject().apply {
        put("preampDb", preampDb.toDouble())
        put("bypass", bypass)
        put("limiter", limiter)
        put("comp", JSONObject().apply {
            put("enabled", comp.enabled)
            put("thresholdDb", comp.thresholdDb.toDouble())
            put("ratio", comp.ratio.toDouble())
            put("attackMs", comp.attackMs.toDouble())
            put("releaseMs", comp.releaseMs.toDouble())
            put("kneeDb", comp.kneeDb.toDouble())
            put("makeupDb", comp.makeupDb.toDouble())
            put("mix", comp.mix.toDouble())
        })
        put("left", bandsToArray(leftBands))
        put("right", bandsToArray(rightBands))
    }.toString()
}

private const val INJECTED_DSP_SCRIPT = """
(function() {
  if (window.__oboeDspInstalled) return;
  window.__oboeDspInstalled = true;

  let ctx = null;
  let hookedVideo = null;
  let leftFilters = [];
  let rightFilters = [];
  let preampGain = null;
  let compNode = null;
  let compMakeup = null;
  let compDry = null;
  let compWet = null;
  let limiterNode = null;
  let lastConfig = null;

  function ensureGraph(video) {
    if (!video || video === hookedVideo) return;
    // 僅對同源 MSE blob: 串流掛載 WebAudio，避免非同源直連造成 CORS 靜音
    const src = video.currentSrc || video.src || '';
    if (!src.startsWith('blob:')) return;

    try {
      if (!ctx) {
        const AC = window.AudioContext || window.webkitAudioContext;
        ctx = new AC({ latencyHint: 'interactive' });
      }
      const source = ctx.createMediaElementSource(video);
      const splitter = ctx.createChannelSplitter(2);
      const merger = ctx.createChannelMerger(2);

      leftFilters = [];
      rightFilters = [];
      let prevL = splitter;
      let prevR = splitter;

      for (let i = 0; i < 16; i++) {
        const fL = ctx.createBiquadFilter();
        const fR = ctx.createBiquadFilter();
        fL.type = 'peaking'; fL.gain.value = 0;
        fR.type = 'peaking'; fR.gain.value = 0;

        if (i === 0) {
          prevL.connect(fL, 0);
          prevR.connect(fR, 1);
        } else {
          prevL.connect(fL);
          prevR.connect(fR);
        }
        prevL = fL;
        prevR = fR;
        leftFilters.push(fL);
        rightFilters.push(fR);
      }

      prevL.connect(merger, 0, 0);
      prevR.connect(merger, 0, 1);

      preampGain = ctx.createGain();

      // Stereo Soft-Knee Compressor + Makeup + Dry/Wet Parallel Mix
      compNode = ctx.createDynamicsCompressor();
      compMakeup = ctx.createGain();
      compDry = ctx.createGain();
      compWet = ctx.createGain();
      compDry.gain.value = 1.0;
      compWet.gain.value = 0.0;

      limiterNode = ctx.createDynamicsCompressor();
      limiterNode.threshold.value = -1.0;
      limiterNode.knee.value = 3.0;
      limiterNode.ratio.value = 16.0;
      limiterNode.attack.value = 0.002;
      limiterNode.release.value = 0.06;

      merger.connect(preampGain);
      preampGain.connect(compDry);
      preampGain.connect(compNode);
      compNode.connect(compMakeup);
      compMakeup.connect(compWet);
      compDry.connect(limiterNode);
      compWet.connect(limiterNode);
      limiterNode.connect(ctx.destination);

      hookedVideo = video;
      video.addEventListener('play', () => {
        if (ctx && ctx.state === 'suspended') ctx.resume();
      });

      if (lastConfig) applyConfig(lastConfig);
    } catch (e) {
      console.warn('OboeWebDsp hook skipped:', e);
    }
  }

  function applyChannel(filters, bands, bypass) {
    if (!ctx || filters.length !== 16 || !bands) return;
    const now = ctx.currentTime;
    const maxFreq = Math.min(20000, ctx.sampleRate * 0.48);
    for (let i = 0; i < 16; i++) {
      const f = filters[i];
      const b = bands[i];
      if (bypass || !b || !b.enabled) {
        f.type = 'peaking';
        f.gain.setTargetAtTime(0, now, 0.015);
      } else {
        f.type = b.type || 'peaking';
        f.frequency.setTargetAtTime(Math.max(20, Math.min(maxFreq, b.freq)), now, 0.015);
        f.Q.setTargetAtTime(Math.max(0.05, Math.min(24, b.q)), now, 0.015);
        f.gain.setTargetAtTime(Math.max(-24, Math.min(24, b.gain)), now, 0.015);
      }
    }
  }

  function applyConfig(cfg) {
    lastConfig = cfg;
    if (!ctx || !preampGain) return;
    if (ctx.state === 'suspended') ctx.resume();
    const now = ctx.currentTime;
    const linear = cfg.bypass ? 1.0 : Math.pow(10, (cfg.preampDb || 0) / 20);
    preampGain.gain.setTargetAtTime(linear, now, 0.015);
    if (compNode && compMakeup && compDry && compWet && cfg.comp) {
      const c = cfg.comp;
      const active = !cfg.bypass && !!c.enabled;
      const mix = active ? Math.max(0, Math.min(1, c.mix ?? 1)) : 0;
      compNode.threshold.setTargetAtTime(Math.max(-60, Math.min(0, c.thresholdDb ?? -18)), now, 0.015);
      compNode.ratio.setTargetAtTime(Math.max(1, Math.min(20, c.ratio ?? 4)), now, 0.015);
      compNode.knee.setTargetAtTime(Math.max(0, Math.min(40, c.kneeDb ?? 6)), now, 0.015);
      compNode.attack.setTargetAtTime(Math.max(0.0001, Math.min(1, (c.attackMs ?? 10) / 1000)), now, 0.015);
      compNode.release.setTargetAtTime(Math.max(0.01, Math.min(1, (c.releaseMs ?? 120) / 1000)), now, 0.015);
      compMakeup.gain.setTargetAtTime(Math.pow(10, (c.makeupDb ?? 0) / 20), now, 0.015);
      compDry.gain.setTargetAtTime(1 - mix, now, 0.015);
      compWet.gain.setTargetAtTime(mix, now, 0.015);
    }
    if (limiterNode) {
      limiterNode.threshold.setTargetAtTime(cfg.limiter ? -1.0 : 0.0, now, 0.02);
      limiterNode.ratio.setTargetAtTime(cfg.limiter ? 16.0 : 1.0, now, 0.02);
    }
    applyChannel(leftFilters, cfg.left, cfg.bypass);
    applyChannel(rightFilters, cfg.right, cfg.bypass);
  }

  window.__oboeApplyDsp = applyConfig;

  setInterval(() => {
    const v = document.querySelector('video');
    if (v) ensureGraph(v);
  }, 800);
})();
"""
