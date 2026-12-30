// Offscreen Document: Real-Time Stereo 16-Band IIR DSP Audio Engine (Web Audio API)
// Processes captured Chrome tab audio (YouTube, YT Music, Spotify Web, SoundCloud, etc.)
// continuously in the background even after the extension popup closes.

let audioCtx = null;
let mediaStream = null;
let sourceNode = null;
let leftFilters = [];
let rightFilters = [];
let preampGain = null;
let compNode = null;
let compMakeup = null;
let compDry = null;
let compWet = null;
let limiterNode = null;
let analyserL = null;
let analyserR = null;
let timeDataL = null;
let timeDataR = null;
let freqDataL = null;
let currentConfig = null;

function stopCapture() {
  if (mediaStream) {
    mediaStream.getTracks().forEach((t) => t.stop());
    mediaStream = null;
  }
  if (sourceNode) {
    try { sourceNode.disconnect(); } catch (_) {}
    sourceNode = null;
  }
  if (audioCtx) {
    try { audioCtx.close(); } catch (_) {}
    audioCtx = null;
  }
  leftFilters = [];
  rightFilters = [];
  preampGain = null;
  compNode = null;
  compMakeup = null;
  compDry = null;
  compWet = null;
  limiterNode = null;
  analyserL = null;
  analyserR = null;
}

async function startCapture(streamId, config) {
  stopCapture();

  const stream = await navigator.mediaDevices.getUserMedia({
    audio: {
      mandatory: {
        chromeMediaSource: 'tab',
        chromeMediaSourceId: streamId
      }
    },
    video: false
  });

  mediaStream = stream;
  audioCtx = new AudioContext({ latencyHint: 'interactive' });
  if (audioCtx.state === 'suspended') {
    await audioCtx.resume();
  }

  sourceNode = audioCtx.createMediaStreamSource(stream);
  const splitter = audioCtx.createChannelSplitter(2);
  const merger = audioCtx.createChannelMerger(2);

  leftFilters = [];
  rightFilters = [];
  let prevL = splitter;
  let prevR = splitter;

  for (let i = 0; i < 16; i++) {
    const fL = audioCtx.createBiquadFilter();
    const fR = audioCtx.createBiquadFilter();
    fL.type = 'peaking';
    fL.gain.value = 0;
    fR.type = 'peaking';
    fR.gain.value = 0;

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

  preampGain = audioCtx.createGain();

  // Stereo Soft-Knee Compressor + Makeup + Dry/Wet Parallel Mix
  compNode = audioCtx.createDynamicsCompressor();
  compMakeup = audioCtx.createGain();
  compDry = audioCtx.createGain();
  compWet = audioCtx.createGain();
  compDry.gain.value = 1.0;
  compWet.gain.value = 0.0;

  limiterNode = audioCtx.createDynamicsCompressor();
  limiterNode.threshold.value = -1.0;
  limiterNode.knee.value = 3.0;
  limiterNode.ratio.value = 16.0;
  limiterNode.attack.value = 0.002;
  limiterNode.release.value = 0.06;

  // Post-DSP output peak meters (L / R independent)
  const postSplitter = audioCtx.createChannelSplitter(2);
  analyserL = audioCtx.createAnalyser();
  analyserR = audioCtx.createAnalyser();
  analyserL.fftSize = 256;
  analyserR.fftSize = 256;
  analyserL.smoothingTimeConstant = 0.78;
  timeDataL = new Float32Array(analyserL.fftSize);
  timeDataR = new Float32Array(analyserR.fftSize);
  freqDataL = new Float32Array(analyserL.frequencyBinCount);

  sourceNode.connect(splitter);
  merger.connect(preampGain);
  preampGain.connect(compDry);
  preampGain.connect(compNode);
  compNode.connect(compMakeup);
  compMakeup.connect(compWet);
  compDry.connect(limiterNode);
  compWet.connect(limiterNode);
  limiterNode.connect(audioCtx.destination);

  limiterNode.connect(postSplitter);
  postSplitter.connect(analyserL, 0);
  postSplitter.connect(analyserR, 1);

  if (config) {
    applyConfig(config);
  }

  return audioCtx.sampleRate;
}

function applyChannelFilters(filters, bands, bypass) {
  if (!audioCtx || filters.length !== 16 || !bands) return;
  const now = audioCtx.currentTime;
  const maxFreq = Math.min(20000, audioCtx.sampleRate * 0.48);

  for (let i = 0; i < 16; i++) {
    const f = filters[i];
    const b = bands[i];
    if (bypass || !b || !b.enabled) {
      f.type = 'peaking';
      f.gain.setTargetAtTime(0, now, 0.015);
    } else {
      f.type = b.type || 'peaking';
      f.frequency.setTargetAtTime(Math.max(20, Math.min(maxFreq, b.frequencyHz)), now, 0.015);
      f.Q.setTargetAtTime(Math.max(0.05, Math.min(24, b.q)), now, 0.015);
      f.gain.setTargetAtTime(Math.max(-24, Math.min(24, b.gainDb)), now, 0.015);
    }
  }
}

function applyConfig(cfg) {
  currentConfig = cfg;
  if (!audioCtx || !preampGain) return;
  if (audioCtx.state === 'suspended') {
    audioCtx.resume();
  }

  const now = audioCtx.currentTime;
  const preampLinear = cfg.masterBypass ? 1.0 : Math.pow(10, (cfg.preampDb || 0) / 20);
  preampGain.gain.setTargetAtTime(preampLinear, now, 0.015);

  if (compNode && compMakeup && compDry && compWet && cfg.compressor) {
    const c = cfg.compressor;
    const active = !cfg.masterBypass && !!c.enabled;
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
    limiterNode.threshold.setTargetAtTime(cfg.limiterEnabled ? -1.0 : 0.0, now, 0.02);
    limiterNode.ratio.setTargetAtTime(cfg.limiterEnabled ? 16.0 : 1.0, now, 0.02);
  }

  applyChannelFilters(leftFilters, cfg.leftBands, cfg.masterBypass);
  applyChannelFilters(rightFilters, cfg.rightBands, cfg.masterBypass);
}

function readPeak(analyser, buf) {
  if (!analyser || !buf) return 0;
  analyser.getFloatTimeDomainData(buf);
  let peak = 0;
  for (let i = 0; i < buf.length; i++) {
    const v = Math.abs(buf[i]);
    if (v > peak) peak = v;
  }
  return peak;
}

chrome.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
  if (!msg || msg.target !== 'offscreen') return false;

  (async () => {
    try {
      if (msg.type === 'START_CAPTURE') {
        const sr = await startCapture(msg.streamId, msg.config);
        sendResponse({ ok: true, sampleRate: sr });
        return;
      }
      if (msg.type === 'STOP_CAPTURE') {
        stopCapture();
        sendResponse({ ok: true });
        return;
      }
      if (msg.type === 'APPLY_CONFIG') {
        applyConfig(msg.config);
        sendResponse({ ok: true });
        return;
      }
      if (msg.type === 'GET_METERS') {
        let spectrumDb = null;
        if (analyserL && freqDataL) {
          analyserL.getFloatFrequencyData(freqDataL);
          spectrumDb = Array.from(freqDataL.slice(0, 64), (v) =>
            Number.isFinite(v) ? Math.max(-95, Math.min(0, v)) : -95
          );
        }
        sendResponse({
          leftPeak: readPeak(analyserL, timeDataL),
          rightPeak: readPeak(analyserR, timeDataR),
          sampleRate: audioCtx ? audioCtx.sampleRate : 48000,
          baseLatencyMs: audioCtx ? (audioCtx.baseLatency || 0) * 1000 : 0,
          compReductionDb: compNode && currentConfig?.compressor?.enabled && !currentConfig?.masterBypass ? compNode.reduction : 0,
          spectrumDb
        });
        return;
      }
    } catch (err) {
      sendResponse({ ok: false, error: err?.message || String(err) });
    }
  })();

  return true;
});
