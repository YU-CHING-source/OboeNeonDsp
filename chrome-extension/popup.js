import {
  DEFAULT_FREQS,
  FILTER_TYPES,
  buildCompressorPreset,
  buildPreset,
  computeChannelResponseDb,
  computeSingleBandResponseDb,
  createDefaultCompressor,
  createDefaultDspConfig
} from './dsp-math.js';

const GRAPH_POINTS = 160;
const GRAPH_FREQS = Array.from({ length: GRAPH_POINTS }, (_, i) => {
  const t = i / (GRAPH_POINTS - 1);
  return 20 * Math.pow(20000 / 20, t);
});

const BAND_PALETTE = [
  '#4ade80', '#38bdf8', '#f5b82e', '#a78bfa',
  '#fb7185', '#2dd4bf', '#f97316', '#60a5fa'
];
const bandColor = (idx) => BAND_PALETTE[idx % BAND_PALETTE.length];

const MIN_LOG_F = Math.log(20);
const MAX_LOG_F = Math.log(20000);
const MIN_LOG_Q = Math.log(0.1);
const MAX_LOG_Q = Math.log(16.0);

let config = createDefaultDspConfig();
let slotA = structuredClone(config);
let slotB = structuredClone(config);
let activeAbSlot = 'A';
let isConnected = false;
let currentSampleRate = 48000;
let leftPeak = 0;
let rightPeak = 0;
let compReductionDb = 0;
let spectrumDb = new Array(64).fill(-95);
let isDraggingGraph = false;

// DOM refs
const connectBtn = document.getElementById('connectBtn');
const openYtBtn = document.getElementById('openYtBtn');
const eqPage = document.getElementById('eqPage');
const compPage = document.getElementById('compPage');
const dspPage = document.getElementById('dspPage');
const canvas = document.getElementById('eqCanvas');
const ctx = canvas.getContext('2d');
const compCanvas = document.getElementById('compCanvas');
const compCtx = compCanvas.getContext('2d');
const compReadout = document.getElementById('compReadout');
const compEnableBtn = document.getElementById('compEnableBtn');
const knobThresh = document.getElementById('knobThresh');
const knobRatio = document.getElementById('knobRatio');
const knobAttack = document.getElementById('knobAttack');
const knobRelease = document.getElementById('knobRelease');
const knobKnee = document.getElementById('knobKnee');
const knobMakeup = document.getElementById('knobMakeup');
const knobMix = document.getElementById('knobMix');
const threshVal = document.getElementById('threshVal');
const ratioVal = document.getElementById('ratioVal');
const attackVal = document.getElementById('attackVal');
const releaseVal = document.getElementById('releaseVal');
const kneeVal = document.getElementById('kneeVal');
const makeupVal = document.getElementById('makeupVal');
const mixVal = document.getElementById('mixVal');
const grBigVal = document.getElementById('grBigVal');
const readoutPill = document.getElementById('readoutPill');
const bandStrip = document.getElementById('bandStrip');
const filterTypeRow = document.getElementById('filterTypeRow');
const bandTitle = document.getElementById('bandTitle');
const prevBandBtn = document.getElementById('prevBandBtn');
const nextBandBtn = document.getElementById('nextBandBtn');
const bandEnableBtn = document.getElementById('bandEnableBtn');
const channelBtn = document.getElementById('channelBtn');
const abBtn = document.getElementById('abBtn');
const bypassBtn = document.getElementById('bypassBtn');
const limiterBtn = document.getElementById('limiterBtn');
const freqVal = document.getElementById('freqVal');
const gainVal = document.getElementById('gainVal');
const qVal = document.getElementById('qVal');
const outVal = document.getElementById('outVal');
const tabStatusText = document.getElementById('tabStatusText');
const sampleRateText = document.getElementById('sampleRateText');
const latencyText = document.getElementById('latencyText');

const knobFreq = document.getElementById('knobFreq');
const knobGain = document.getElementById('knobGain');
const knobQ = document.getElementById('knobQ');
const knobOut = document.getElementById('knobOut');

function getActiveBands() {
  return config.channelMode === 'right' ? config.rightBands : config.leftBands;
}

function getActiveBand() {
  return getActiveBands()[config.selectedBandIndex];
}

function updateActiveBand(mutator) {
  const idx = config.selectedBandIndex;
  const updated = mutator({ ...getActiveBand() });
  if (config.channelMode === 'linked') {
    config.leftBands[idx] = { ...updated };
    config.rightBands[idx] = { ...updated };
  } else if (config.channelMode === 'left') {
    config.leftBands[idx] = { ...updated };
  } else {
    config.rightBands[idx] = { ...updated };
  }
  pushConfig();
  renderAll();
}

function pushConfig() {
  chrome.runtime.sendMessage({
    target: 'background',
    type: 'UPDATE_DSP_CONFIG',
    config
  });
}

function fmtFreq(hz) {
  return hz >= 1000 ? `${(hz / 1000).toFixed(2)}k` : `${Math.round(hz)}Hz`;
}

// ============================================================================
// Pro-Q 4 Rotary Knob Renderer & Drag Binder
// ============================================================================
function drawKnob(el, norm, accent, { centerZero = false, enabled = true } = {}) {
  const c = el.getContext('2d');
  const w = el.width;
  const h = el.height;
  const cx = w / 2;
  const cy = h / 2;
  const strokeW = w * 0.085;
  const rArc = w * 0.5 - strokeW * 1.1;
  const startRad = (135 * Math.PI) / 180;
  const totalRad = (270 * Math.PI) / 180;
  const v = Math.max(0, Math.min(1, norm));

  c.clearRect(0, 0, w, h);

  // Track arc
  c.beginPath();
  c.arc(cx, cy, rArc, startRad, startRad + totalRad);
  c.strokeStyle = '#282b36';
  c.lineWidth = strokeW;
  c.lineCap = 'round';
  c.stroke();

  // Value glow arc
  const col = enabled ? accent : '#475569';
  c.beginPath();
  if (centerZero) {
    const mid = startRad + totalRad * 0.5;
    const end = startRad + v * totalRad;
    c.arc(cx, cy, rArc, Math.min(mid, end), Math.max(mid, end));
  } else {
    c.arc(cx, cy, rArc, startRad, startRad + v * totalRad);
  }
  c.strokeStyle = col;
  c.lineWidth = strokeW;
  c.lineCap = 'round';
  c.stroke();

  // Metallic dial body
  const rBody = w * 0.5 - strokeW * 1.95;
  const grad = c.createRadialGradient(cx - rBody * 0.25, cy - rBody * 0.25, 2, cx, cy, rBody * 1.4);
  grad.addColorStop(0, '#363b4a');
  grad.addColorStop(0.65, '#1b1d26');
  grad.addColorStop(1, '#111218');
  c.beginPath();
  c.arc(cx, cy, rBody, 0, Math.PI * 2);
  c.fillStyle = grad;
  c.fill();
  c.strokeStyle = '#3e4354';
  c.lineWidth = 1.2;
  c.stroke();

  // Pointer tick
  const ang = startRad + v * totalRad;
  c.beginPath();
  c.moveTo(cx + Math.cos(ang) * rBody * 0.35, cy + Math.sin(ang) * rBody * 0.35);
  c.lineTo(cx + Math.cos(ang) * rBody * 0.85, cy + Math.sin(ang) * rBody * 0.85);
  c.strokeStyle = enabled ? col : '#64748b';
  c.lineWidth = 2.6;
  c.lineCap = 'round';
  c.stroke();
}

function bindKnob(el, getNorm, setNorm, onReset, { wheelStep = 0.02, fineStep = 0.004 } = {}) {
  let dragging = false;
  let lastY = 0;
  let lastX = 0;

  el.addEventListener('mousedown', (e) => {
    dragging = true;
    lastY = e.clientY;
    lastX = e.clientX;
    e.preventDefault();
  });
  window.addEventListener('mousemove', (e) => {
    if (!dragging) return;
    const dy = lastY - e.clientY;
    const dx = e.clientX - lastX;
    lastY = e.clientY;
    lastX = e.clientX;
    const sens = e.shiftKey ? 540 : 180;
    const next = Math.max(0, Math.min(1, getNorm() + (dy + dx * 0.4) / sens));
    setNorm(next);
  });
  window.addEventListener('mouseup', () => {
    dragging = false;
  });
  el.addEventListener('dblclick', () => onReset());
  const wheelTarget = el.parentElement || el;
  wheelTarget.addEventListener(
    'wheel',
    (e) => {
      e.preventDefault();
      const dir = e.deltaY < 0 ? 1 : -1;
      const step = e.shiftKey ? fineStep : wheelStep;
      const next = Math.max(0, Math.min(1, getNorm() + dir * step));
      setNorm(next);
    },
    { passive: false }
  );
}

// ============================================================================
// Pro-Q 4 Interactive Graph (FFT Spectrum + Colored Band Fill + Gold Curve + Meter)
// ============================================================================
function drawGraph() {
  const fullW = canvas.width;
  const fullH = canvas.height;
  const padL = 6;
  const padT = 6;
  const padB = 16;
  const padR = 16;
  const w = fullW - padL - padR;
  const h = fullH - padT - padB;

  ctx.clearRect(0, 0, fullW, fullH);

  const minDb = -24;
  const maxDb = 24;
  const freqToX = (f) => padL + ((Math.log(Math.min(20000, Math.max(20, f))) - MIN_LOG_F) / (MAX_LOG_F - MIN_LOG_F)) * w;
  const dbToY = (db) => padT + h * (1 - (Math.min(maxDb, Math.max(minDb, db)) - minDb) / (maxDb - minDb));
  const zeroY = dbToY(0);

  // 1. Grid
  const gridFreqs = [50, 100, 200, 500, 1000, 2000, 5000, 10000];
  ctx.lineWidth = 1;
  ctx.strokeStyle = '#1e212c';
  gridFreqs.forEach((f) => {
    const x = freqToX(f);
    ctx.beginPath();
    ctx.moveTo(x, padT);
    ctx.lineTo(x, padT + h);
    ctx.stroke();
  });

  [-18, -12, -6, 0, 6, 12, 18].forEach((db) => {
    const y = dbToY(db);
    ctx.strokeStyle = db === 0 ? '#2e4d5c' : '#1e212c';
    ctx.lineWidth = db === 0 ? 1.5 : 1;
    ctx.beginPath();
    ctx.moveTo(padL, y);
    ctx.lineTo(padL + w, y);
    ctx.stroke();
  });

  // 2. Live Translucent FFT Spectrum Trace
  if (spectrumDb && spectrumDb.length > 2) {
    const nyquist = Math.max(20000, currentSampleRate / 2);
    ctx.beginPath();
    let started = false;
    let firstX = padL;
    let lastX = padL + w;
    for (let bin = 1; bin < spectrumDb.length; bin++) {
      const bf = (bin / spectrumDb.length) * nyquist;
      if (bf < 20 || bf > 20000) continue;
      const x = freqToX(bf);
      const norm = Math.max(0, Math.min(1, (spectrumDb[bin] + 90) / 90));
      const y = padT + h * (1 - norm * 0.92);
      if (!started) {
        ctx.moveTo(x, y);
        firstX = x;
        started = true;
      } else {
        ctx.lineTo(x, y);
      }
      lastX = x;
    }
    if (started) {
      ctx.strokeStyle = 'rgba(226, 232, 240, 0.35)';
      ctx.lineWidth = 1.2;
      ctx.stroke();
      ctx.lineTo(lastX, padT + h);
      ctx.lineTo(firstX, padT + h);
      ctx.closePath();
      ctx.fillStyle = 'rgba(203, 213, 225, 0.08)';
      ctx.fill();
    }
  }

  // 3. Active Band Colored Shaded Fill (Pro-Q 4 Signature)
  const active = getActiveBand();
  const activeAccent = bandColor(active.index);
  if (active.enabled && !config.masterBypass) {
    const singleResp = computeSingleBandResponseDb(active, GRAPH_FREQS, false, currentSampleRate);
    ctx.beginPath();
    ctx.moveTo(padL, zeroY);
    singleResp.forEach((db, i) => {
      const x = padL + (i / (singleResp.length - 1)) * w;
      ctx.lineTo(x, dbToY(db));
    });
    ctx.lineTo(padL + w, zeroY);
    ctx.closePath();
    ctx.fillStyle = `${activeAccent}38`;
    ctx.fill();
  }

  // 4. Composite Master Curve (Gold Left/Stereo, Cyan Right)
  const leftResp = computeChannelResponseDb(config.leftBands, GRAPH_FREQS, config.preampDb, config.masterBypass, currentSampleRate);
  const rightResp = computeChannelResponseDb(config.rightBands, GRAPH_FREQS, config.preampDb, config.masterBypass, currentSampleRate);

  const drawCurve = (resp, color, width) => {
    ctx.beginPath();
    resp.forEach((db, i) => {
      const x = padL + (i / (resp.length - 1)) * w;
      const y = dbToY(db);
      if (i === 0) ctx.moveTo(x, y);
      else ctx.lineTo(x, y);
    });
    ctx.strokeStyle = `${color}44`;
    ctx.lineWidth = width * 2.4;
    ctx.stroke();

    ctx.strokeStyle = color;
    ctx.lineWidth = width;
    ctx.lineCap = 'round';
    ctx.stroke();
  };

  if (config.channelMode !== 'linked') {
    drawCurve(rightResp, '#38bdf8', config.channelMode === 'right' ? 2.6 : 1.4);
  }
  drawCurve(leftResp, '#f5b82e', config.channelMode === 'right' ? 1.4 : 2.6);

  // 5. All 16 Band Nodes
  getActiveBands().forEach((b) => {
    const typeMeta = FILTER_TYPES.find((t) => t.id === b.type) || FILTER_TYPES[0];
    const bx = freqToX(b.frequencyHz);
    const by = typeMeta.usesGain ? dbToY(b.gainDb) : zeroY;
    const c = bandColor(b.index);
    const isSel = b.index === active.index;

    if (isSel) {
      ctx.strokeStyle = `${c}55`;
      ctx.lineWidth = 1;
      ctx.beginPath();
      ctx.moveTo(bx, padT);
      ctx.lineTo(bx, padT + h);
      ctx.stroke();

      ctx.fillStyle = `${c}38`;
      ctx.beginPath();
      ctx.arc(bx, by, 12, 0, Math.PI * 2);
      ctx.fill();

      ctx.fillStyle = b.enabled ? c : '#64748b';
      ctx.beginPath();
      ctx.arc(bx, by, 5.5, 0, Math.PI * 2);
      ctx.fill();

      ctx.fillStyle = '#fff';
      ctx.beginPath();
      ctx.arc(bx, by, 2, 0, Math.PI * 2);
      ctx.fill();
    } else {
      const mod = !b.enabled || Math.abs(b.gainDb) > 0.15 || !typeMeta.usesGain;
      ctx.fillStyle = b.enabled ? (mod ? c : `${c}66`) : '#475569';
      ctx.beginPath();
      ctx.arc(bx, by, mod ? 4 : 2.8, 0, Math.PI * 2);
      ctx.fill();
    }
  });

  // 6. Right-Edge Vertical Stereo Output Meter
  const meterX = fullW - 11;
  const barW = 3.5;
  const drawVertMeter = (x, peak) => {
    const db = peak > 1e-5 ? Math.max(-60, Math.min(0, 20 * Math.log10(peak))) : -60;
    const norm = (db + 60) / 60;
    ctx.fillStyle = '#1d202a';
    ctx.fillRect(x, padT, barW, h);
    const fh = h * norm;
    if (fh > 1) {
      const grad = ctx.createLinearGradient(0, padT, 0, padT + h);
      grad.addColorStop(0, '#ef4444');
      grad.addColorStop(0.25, '#f5b82e');
      grad.addColorStop(1, '#4ade80');
      ctx.fillStyle = grad;
      ctx.fillRect(x, padT + h - fh, barW, fh);
    }
  };
  drawVertMeter(meterX, leftPeak);
  drawVertMeter(meterX + barW + 1.5, rightPeak);

  // 7. Bottom Frequency Axis Labels
  ctx.fillStyle = '#64748b';
  ctx.font = '8.5px ui-monospace, monospace';
  ctx.textAlign = 'center';
  [20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000].forEach((f) => {
    const lbl = f >= 1000 ? `${f / 1000}k` : `${f}`;
    ctx.fillText(lbl, Math.max(padL + 8, Math.min(padL + w - 8, freqToX(f))), fullH - 3);
  });
}

function renderAll() {
  const active = getActiveBand();
  const c = bandColor(active.index);
  const typeMeta = FILTER_TYPES.find((t) => t.id === active.type) || FILTER_TYPES[0];

  // Readout pill
  const gTxt = typeMeta.usesGain ? `${active.gainDb >= 0 ? '+' : ''}${active.gainDb.toFixed(1)}dB` : typeMeta.label;
  readoutPill.textContent = `B${active.index + 1} · ${typeMeta.label} · ${fmtFreq(active.frequencyHz)} · ${gTxt} · Q ${active.q.toFixed(2)}`;
  readoutPill.style.borderColor = `${c}99`;

  // 16-Band dot strip
  bandStrip.innerHTML = '';
  getActiveBands().forEach((b) => {
    const btn = document.createElement('button');
    const isSel = b.index === active.index;
    const bc = bandColor(b.index);
    const tm = FILTER_TYPES.find((t) => t.id === b.type) || FILTER_TYPES[0];
    const mod = Math.abs(b.gainDb) > 0.2 || !tm.usesGain;
    btn.className = `band-dot-btn ${isSel ? 'selected' : ''}`;
    if (isSel) {
      btn.style.background = `${bc}35`;
      btn.style.borderColor = bc;
    }
    btn.innerHTML = `<span>${b.index + 1}</span><span class="dot" style="background:${b.enabled ? (mod ? bc : `${bc}55`) : '#334155'}"></span>`;
    btn.addEventListener('click', () => {
      config.selectedBandIndex = b.index;
      renderAll();
    });
    bandStrip.appendChild(btn);
  });

  // 6 Filter Types
  filterTypeRow.innerHTML = '';
  FILTER_TYPES.forEach((ft) => {
    const btn = document.createElement('button');
    const sel = active.type === ft.id;
    btn.className = `filter-btn ${sel ? 'selected' : ''}`;
    if (sel) {
      btn.style.background = `${c}30`;
      btn.style.borderColor = c;
    }
    btn.textContent = ft.label;
    btn.addEventListener('click', () => updateActiveBand((b) => ({ ...b, type: ft.id })));
    filterTypeRow.appendChild(btn);
  });

  // Dock header & pills
  bandTitle.textContent = `Band ${active.index + 1}/16`;
  bandTitle.style.color = c;

  bandEnableBtn.textContent = active.enabled ? 'ON' : 'OFF';
  bandEnableBtn.className = `mini-pill ${active.enabled ? 'on' : 'red-on'}`;

  const chMap = { linked: ['Stereo', ''], left: ['Left', 'gold-on'], right: ['Right', 'cyan-on'] };
  const [chLbl, chCls] = chMap[config.channelMode];
  channelBtn.textContent = chLbl;
  channelBtn.className = `mini-pill ${chCls}`;

  abBtn.textContent = `A/B:${activeAbSlot}`;
  abBtn.className = `mini-pill ${activeAbSlot === 'B' ? 'gold-on' : ''}`;

  bypassBtn.textContent = config.masterBypass ? 'BYPASS' : 'ACTIVE';
  bypassBtn.className = `mini-pill ${config.masterBypass ? 'red-on' : 'on'}`;

  limiterBtn.textContent = config.limiterEnabled ? 'LIMIT ON' : 'LIMIT OFF';
  limiterBtn.className = `mini-pill ${config.limiterEnabled ? 'gold-on' : ''}`;

  document.querySelectorAll('#channelModeGroup [data-channel]').forEach((b) => {
    b.className = `mini-pill ${b.dataset.channel === config.channelMode ? 'gold-on' : ''}`;
  });

  // 4 Rotary Knobs
  const fNorm = (Math.log(Math.min(20000, Math.max(20, active.frequencyHz))) - MIN_LOG_F) / (MAX_LOG_F - MIN_LOG_F);
  const gNorm = (Math.min(18, Math.max(-18, active.gainDb)) + 18) / 36;
  const qNorm = (Math.log(Math.min(16, Math.max(0.1, active.q))) - MIN_LOG_Q) / (MAX_LOG_Q - MIN_LOG_Q);
  const oNorm = (Math.min(12, Math.max(-18, config.preampDb)) + 18) / 30;

  drawKnob(knobFreq, fNorm, c);
  drawKnob(knobGain, gNorm, '#f5b82e', { centerZero: true, enabled: typeMeta.usesGain });
  drawKnob(knobQ, qNorm, '#38bdf8');
  drawKnob(knobOut, oNorm, '#4ade80');

  freqVal.textContent = fmtFreq(active.frequencyHz);
  gainVal.textContent = typeMeta.usesGain ? `${active.gainDb >= 0 ? '+' : ''}${active.gainDb.toFixed(1)}dB` : '--';
  qVal.textContent = active.q.toFixed(2);
  outVal.textContent = `${config.preampDb >= 0 ? '+' : ''}${config.preampDb.toFixed(1)}dB`;

  drawGraph();
  renderCompressor();
}

function getComp() {
  if (!config.compressor) config.compressor = createDefaultCompressor();
  return config.compressor;
}

function updateComp(mutator) {
  config.compressor = mutator({ ...getComp() });
  pushConfig();
  renderCompressor();
}

function computeCompOutDb(inDb, c) {
  if (!c.enabled) return inDb;
  const over = inDb - c.thresholdDb;
  const slope = 1 / Math.max(1, c.ratio) - 1;
  const w = Math.max(0, c.kneeDb);
  let gr = 0;
  if (w > 1e-4 && over > -w * 0.5 && over < w * 0.5) {
    const x = over + w * 0.5;
    gr = (slope * x * x) / (2 * w);
  } else if (over >= w * 0.5) {
    gr = slope * over;
  }
  const wet = inDb + gr + c.makeupDb;
  return inDb * (1 - c.mix) + wet * c.mix;
}

function drawCompGraph() {
  const fullW = compCanvas.width;
  const fullH = compCanvas.height;
  const padL = 10, padT = 10, padB = 16, padR = 26;
  const w = fullW - padL - padR;
  const h = fullH - padT - padB;
  const c = getComp();
  const accent = c.enabled ? '#f97316' : '#64748b';

  compCtx.clearRect(0, 0, fullW, fullH);

  const dbToX = (d) => padL + ((Math.max(-60, Math.min(0, d)) + 60) / 60) * w;
  const dbToY = (d) => padT + h * (1 - (Math.max(-60, Math.min(0, d)) + 60) / 60);

  // Grid
  compCtx.strokeStyle = '#1e212c';
  compCtx.lineWidth = 1;
  [-48, -36, -24, -12].forEach((d) => {
    compCtx.beginPath(); compCtx.moveTo(dbToX(d), padT); compCtx.lineTo(dbToX(d), padT + h); compCtx.stroke();
    compCtx.beginPath(); compCtx.moveTo(padL, dbToY(d)); compCtx.lineTo(padL + w, dbToY(d)); compCtx.stroke();
  });

  // 1:1 dashed diagonal
  compCtx.save();
  compCtx.setLineDash([5, 5]);
  compCtx.strokeStyle = '#334155';
  compCtx.beginPath();
  compCtx.moveTo(padL, padT + h);
  compCtx.lineTo(padL + w, padT);
  compCtx.stroke();
  compCtx.restore();

  // Threshold vertical line
  const tx = dbToX(c.thresholdDb);
  compCtx.strokeStyle = `${accent}55`;
  compCtx.beginPath(); compCtx.moveTo(tx, padT); compCtx.lineTo(tx, padT + h); compCtx.stroke();

  // Soft-knee transfer curve + shaded region
  compCtx.beginPath();
  for (let i = 0; i <= 80; i++) {
    const d = -60 + (i / 80) * 60;
    const x = dbToX(d);
    const y = dbToY(computeCompOutDb(d, c));
    if (i === 0) compCtx.moveTo(x, y);
    else compCtx.lineTo(x, y);
  }
  compCtx.strokeStyle = `${accent}44`;
  compCtx.lineWidth = 6;
  compCtx.stroke();
  compCtx.strokeStyle = accent;
  compCtx.lineWidth = 2.4;
  compCtx.stroke();

  // Threshold dot
  const ty = dbToY(computeCompOutDb(c.thresholdDb, c));
  compCtx.fillStyle = `${accent}38`;
  compCtx.beginPath(); compCtx.arc(tx, ty, 10, 0, Math.PI * 2); compCtx.fill();
  compCtx.fillStyle = accent;
  compCtx.beginPath(); compCtx.arc(tx, ty, 4.5, 0, Math.PI * 2); compCtx.fill();

  // Live signal dot
  const peak = Math.max(leftPeak, rightPeak);
  const inDb = peak > 1e-5 ? Math.max(-60, Math.min(0, 20 * Math.log10(peak))) : -60;
  if (inDb > -59) {
    const lx = dbToX(inDb);
    const ly = dbToY(computeCompOutDb(inDb, c));
    compCtx.fillStyle = 'rgba(74, 222, 128, 0.35)';
    compCtx.beginPath(); compCtx.arc(lx, ly, 9, 0, Math.PI * 2); compCtx.fill();
    compCtx.fillStyle = '#4ade80';
    compCtx.beginPath(); compCtx.arc(lx, ly, 4, 0, Math.PI * 2); compCtx.fill();
  }

  // Right-side red Gain Reduction meter (drops down from 0 to -24 dB)
  const gx = fullW - 14;
  compCtx.fillStyle = '#1d202a';
  compCtx.fillRect(gx, padT, 8, h);
  const grMag = Math.max(0, Math.min(24, -compReductionDb));
  const grH = (grMag / 24) * h;
  if (grH > 1) {
    const grad = compCtx.createLinearGradient(0, padT, 0, padT + h);
    grad.addColorStop(0, '#f5b82e');
    grad.addColorStop(0.5, '#f97316');
    grad.addColorStop(1, '#ef4444');
    compCtx.fillStyle = grad;
    compCtx.fillRect(gx, padT, 8, grH);
  }

  // X-axis dB labels
  compCtx.fillStyle = '#64748b';
  compCtx.font = '8px ui-monospace, monospace';
  compCtx.textAlign = 'center';
  [-60, -48, -36, -24, -12, 0].forEach((d) => {
    compCtx.fillText(d === 0 ? '0dB' : `${d}`, dbToX(d), fullH - 3);
  });
}

function renderCompressor() {
  const c = getComp();
  const compOrange = '#f97316';

  compEnableBtn.textContent = c.enabled ? 'COMPRESSOR ON' : 'COMPRESSOR OFF';
  compEnableBtn.className = `mini-pill ${c.enabled ? 'gold-on' : 'red-on'}`;
  compReadout.textContent = `${c.enabled ? 'COMP ON' : 'COMP OFF'} · GR ${compReductionDb.toFixed(1)} dB · ${c.ratio.toFixed(1)}:1`;
  compReadout.style.borderColor = c.enabled ? 'rgba(249,115,22,0.75)' : '#475569';

  grBigVal.textContent = `${compReductionDb.toFixed(1)} dB`;
  grBigVal.classList.toggle('active-gr', compReductionDb < -0.2);

  const threshNorm = (c.thresholdDb + 48) / 48;
  const ratioNorm = Math.log(Math.max(1, Math.min(20, c.ratio))) / Math.log(20);
  const atkNorm = (Math.log(Math.max(0.1, Math.min(100, c.attackMs))) - Math.log(0.1)) / (Math.log(100) - Math.log(0.1));
  const relNorm = (Math.log(Math.max(10, Math.min(1000, c.releaseMs))) - Math.log(10)) / (Math.log(1000) - Math.log(10));
  const kneeNorm = c.kneeDb / 18;
  const makeupNorm = (c.makeupDb + 6) / 30;
  const mixNorm = c.mix;

  drawKnob(knobThresh, threshNorm, compOrange);
  drawKnob(knobRatio, ratioNorm, '#f5b82e');
  drawKnob(knobAttack, atkNorm, '#38bdf8');
  drawKnob(knobRelease, relNorm, '#38bdf8');
  drawKnob(knobKnee, kneeNorm, '#a78bfa');
  drawKnob(knobMakeup, makeupNorm, '#4ade80');
  drawKnob(knobMix, mixNorm, '#f5b82e');

  threshVal.textContent = `${c.thresholdDb.toFixed(1)}dB`;
  ratioVal.textContent = `${c.ratio.toFixed(1)}:1`;
  attackVal.textContent = `${c.attackMs.toFixed(1)}ms`;
  releaseVal.textContent = `${Math.round(c.releaseMs)}ms`;
  kneeVal.textContent = `${c.kneeDb.toFixed(1)}dB`;
  makeupVal.textContent = `${c.makeupDb >= 0 ? '+' : ''}${c.makeupDb.toFixed(1)}dB`;
  mixVal.textContent = `${Math.round(c.mix * 100)}%`;

  drawCompGraph();
}

function renderConnection(title = '') {
  if (isConnected) {
    connectBtn.textContent = '斷開連線';
    connectBtn.className = 'btn btn-connected';
    if (title) tabStatusText.textContent = `已接管音效：${title}`;
  } else {
    connectBtn.textContent = '連線分頁';
    connectBtn.className = 'btn btn-primary';
    tabStatusText.textContent = '尚未連線分頁（請在 YouTube / YT Music / Spotify 網頁點右上角「連線分頁」）';
    latencyText.textContent = '延遲: -- ms';
  }
}

// ============================================================================
// Graph Direct Touch/Mouse Selection & Drag
// ============================================================================
function pickNearestBand(evt) {
  const rect = canvas.getBoundingClientRect();
  const x = (evt.clientX - rect.left) * (canvas.width / rect.width);
  const y = (evt.clientY - rect.top) * (canvas.height / rect.height);
  const w = canvas.width - 22;
  const h = canvas.height - 22;
  let best = config.selectedBandIndex;
  let bestDist = Infinity;
  getActiveBands().forEach((b) => {
    const tm = FILTER_TYPES.find((t) => t.id === b.type) || FILTER_TYPES[0];
    const bx = 6 + ((Math.log(Math.min(20000, Math.max(20, b.frequencyHz))) - MIN_LOG_F) / (MAX_LOG_F - MIN_LOG_F)) * w;
    const by = 6 + h * (1 - ((tm.usesGain ? b.gainDb : 0) + 24) / 48);
    const d = Math.hypot(x - bx, y - by);
    if (d < bestDist) {
      bestDist = d;
      best = b.index;
    }
  });
  if (bestDist < 26) config.selectedBandIndex = best;
}

function dragGraph(evt) {
  const rect = canvas.getBoundingClientRect();
  const xNorm = Math.max(0, Math.min(1, ((evt.clientX - rect.left) * (canvas.width / rect.width) - 6) / (canvas.width - 22)));
  const yNorm = Math.max(0, Math.min(1, ((evt.clientY - rect.top) * (canvas.height / rect.height) - 6) / (canvas.height - 22)));
  const freq = Math.exp(MIN_LOG_F + xNorm * (MAX_LOG_F - MIN_LOG_F));
  const gain = Math.max(-18, Math.min(18, 24 - yNorm * 48));
  const tm = FILTER_TYPES.find((t) => t.id === getActiveBand().type) || FILTER_TYPES[0];
  updateActiveBand((b) => ({
    ...b,
    frequencyHz: freq,
    gainDb: tm.usesGain ? Math.round(gain * 10) / 10 : b.gainDb
  }));
}

canvas.addEventListener('mousedown', (e) => {
  pickNearestBand(e);
  isDraggingGraph = true;
  dragGraph(e);
});
window.addEventListener('mousemove', (e) => {
  if (isDraggingGraph) dragGraph(e);
});
window.addEventListener('mouseup', () => {
  isDraggingGraph = false;
});
canvas.addEventListener('dblclick', () => {
  updateActiveBand((b) => ({ ...b, gainDb: 0 }));
});

// 頻響圖滑鼠滾輪支援：
// - 直接滾輪：增減選中頻段的 Gain (若為 LPF/HPF/Notch 則自動改調 Q)
// - Ctrl/Alt + 滾輪：調整 Q 值 (帶寬)
// - Shift + 滾輪：精細微調模式
canvas.addEventListener(
  'wheel',
  (e) => {
    e.preventDefault();
    const dir = e.deltaY < 0 ? 1 : -1;
    const active = getActiveBand();
    const tm = FILTER_TYPES.find((t) => t.id === active.type) || FILTER_TYPES[0];

    if (e.ctrlKey || e.altKey || !tm.usesGain) {
      const curNorm = (Math.log(Math.min(16, Math.max(0.1, active.q))) - MIN_LOG_Q) / (MAX_LOG_Q - MIN_LOG_Q);
      const step = e.shiftKey ? 0.008 : 0.03;
      const nextNorm = Math.max(0, Math.min(1, curNorm + dir * step));
      updateActiveBand((b) => ({ ...b, q: Math.exp(MIN_LOG_Q + nextNorm * (MAX_LOG_Q - MIN_LOG_Q)) }));
    } else {
      const stepDb = e.shiftKey ? 0.1 : 0.5;
      updateActiveBand((b) => ({
        ...b,
        gainDb: Math.max(-18, Math.min(18, Math.round((b.gainDb + dir * stepDb) * 10) / 10))
      }));
    }
  },
  { passive: false }
);

// 16 頻段列與濾波器列支援滾輪快速切換
bandStrip.addEventListener(
  'wheel',
  (e) => {
    e.preventDefault();
    const dir = e.deltaY < 0 ? -1 : 1;
    config.selectedBandIndex = (config.selectedBandIndex + dir + 16) % 16;
    renderAll();
  },
  { passive: false }
);

filterTypeRow.addEventListener(
  'wheel',
  (e) => {
    e.preventDefault();
    const dir = e.deltaY < 0 ? -1 : 1;
    const curIdx = FILTER_TYPES.findIndex((t) => t.id === getActiveBand().type);
    const nextType = FILTER_TYPES[(curIdx + dir + FILTER_TYPES.length) % FILTER_TYPES.length].id;
    updateActiveBand((b) => ({ ...b, type: nextType }));
  },
  { passive: false }
);

// Bind 4 Rotary Knobs (含滑鼠拖曳 + 滑鼠滾輪增減 + Shift 精調 + 雙擊歸零)
bindKnob(
  knobFreq,
  () => (Math.log(Math.min(20000, Math.max(20, getActiveBand().frequencyHz))) - MIN_LOG_F) / (MAX_LOG_F - MIN_LOG_F),
  (v) => updateActiveBand((b) => ({ ...b, frequencyHz: Math.exp(MIN_LOG_F + v * (MAX_LOG_F - MIN_LOG_F)) })),
  () => updateActiveBand((b) => ({ ...b, frequencyHz: DEFAULT_FREQS[b.index] })),
  { wheelStep: 0.015, fineStep: 0.003 }
);

bindKnob(
  knobGain,
  () => (Math.min(18, Math.max(-18, getActiveBand().gainDb)) + 18) / 36,
  (v) => {
    const tm = FILTER_TYPES.find((t) => t.id === getActiveBand().type) || FILTER_TYPES[0];
    if (!tm.usesGain) return;
    updateActiveBand((b) => ({ ...b, gainDb: Math.round((v * 36 - 18) * 10) / 10 }));
  },
  () => updateActiveBand((b) => ({ ...b, gainDb: 0 })),
  { wheelStep: 0.5 / 36, fineStep: 0.1 / 36 }
);

bindKnob(
  knobQ,
  () => (Math.log(Math.min(16, Math.max(0.1, getActiveBand().q))) - MIN_LOG_Q) / (MAX_LOG_Q - MIN_LOG_Q),
  (v) => updateActiveBand((b) => ({ ...b, q: Math.exp(MIN_LOG_Q + v * (MAX_LOG_Q - MIN_LOG_Q)) })),
  () => updateActiveBand((b) => ({ ...b, q: 1.414 })),
  { wheelStep: 0.025, fineStep: 0.005 }
);

bindKnob(
  knobOut,
  () => (Math.min(12, Math.max(-18, config.preampDb)) + 18) / 30,
  (v) => {
    config.preampDb = Math.round((v * 30 - 18) * 10) / 10;
    pushConfig();
    renderAll();
  },
  () => {
    config.preampDb = 0;
    pushConfig();
    renderAll();
  },
  { wheelStep: 0.5 / 30, fineStep: 0.1 / 30 }
);

// Bind 7 Compressor Rotary Knobs (滑鼠拖曳 + 滾輪增減 + Shift 精調 + 雙擊歸零)
bindKnob(
  knobThresh,
  () => (getComp().thresholdDb + 48) / 48,
  (v) => updateComp((c) => ({ ...c, thresholdDb: Math.round((v * 48 - 48) * 10) / 10 })),
  () => updateComp((c) => ({ ...c, thresholdDb: -18 })),
  { wheelStep: 0.5 / 48, fineStep: 0.1 / 48 }
);
bindKnob(
  knobRatio,
  () => Math.log(Math.max(1, Math.min(20, getComp().ratio))) / Math.log(20),
  (v) => updateComp((c) => ({ ...c, ratio: Math.round(Math.exp(v * Math.log(20)) * 10) / 10 })),
  () => updateComp((c) => ({ ...c, ratio: 4.0 })),
  { wheelStep: 0.025, fineStep: 0.006 }
);
bindKnob(
  knobAttack,
  () => (Math.log(Math.max(0.1, Math.min(100, getComp().attackMs))) - Math.log(0.1)) / (Math.log(100) - Math.log(0.1)),
  (v) => updateComp((c) => ({ ...c, attackMs: Math.round(Math.exp(Math.log(0.1) + v * (Math.log(100) - Math.log(0.1))) * 10) / 10 })),
  () => updateComp((c) => ({ ...c, attackMs: 10 })),
  { wheelStep: 0.025, fineStep: 0.005 }
);
bindKnob(
  knobRelease,
  () => (Math.log(Math.max(10, Math.min(1000, getComp().releaseMs))) - Math.log(10)) / (Math.log(1000) - Math.log(10)),
  (v) => updateComp((c) => ({ ...c, releaseMs: Math.round(Math.exp(Math.log(10) + v * (Math.log(1000) - Math.log(10)))) })),
  () => updateComp((c) => ({ ...c, releaseMs: 120 })),
  { wheelStep: 0.025, fineStep: 0.005 }
);
bindKnob(
  knobKnee,
  () => getComp().kneeDb / 18,
  (v) => updateComp((c) => ({ ...c, kneeDb: Math.round(v * 18 * 10) / 10 })),
  () => updateComp((c) => ({ ...c, kneeDb: 6 })),
  { wheelStep: 0.5 / 18, fineStep: 0.1 / 18 }
);
bindKnob(
  knobMakeup,
  () => (getComp().makeupDb + 6) / 30,
  (v) => updateComp((c) => ({ ...c, makeupDb: Math.round((v * 30 - 6) * 10) / 10 })),
  () => updateComp((c) => ({ ...c, makeupDb: 0 })),
  { wheelStep: 0.5 / 30, fineStep: 0.1 / 30 }
);
bindKnob(
  knobMix,
  () => getComp().mix,
  (v) => updateComp((c) => ({ ...c, mix: Math.round(v * 100) / 100 })),
  () => updateComp((c) => ({ ...c, mix: 1.0 })),
  { wheelStep: 0.05, fineStep: 0.01 }
);

compEnableBtn.addEventListener('click', () => {
  updateComp((c) => ({ ...c, enabled: !c.enabled }));
});

document.querySelectorAll('.comp-preset-btn').forEach((btn) => {
  btn.addEventListener('click', () => {
    config.compressor = buildCompressorPreset(btn.dataset.compPreset);
    pushConfig();
    renderCompressor();
  });
});

// Top tabs & buttons
document.querySelectorAll('.tab-btn[data-tab]').forEach((btn) => {
  btn.addEventListener('click', () => {
    document.querySelectorAll('.tab-btn[data-tab]').forEach((b) => b.classList.remove('active'));
    btn.classList.add('active');
    const t = btn.dataset.tab;
    eqPage.classList.toggle('hidden', t !== 'eq');
    compPage.classList.toggle('hidden', t !== 'comp');
    dspPage.classList.toggle('hidden', t !== 'dsp');
    if (t === 'comp') renderCompressor();
  });
});

openYtBtn.addEventListener('click', () => {
  chrome.tabs.create({ url: 'https://www.youtube.com' });
});

prevBandBtn.addEventListener('click', () => {
  config.selectedBandIndex = (config.selectedBandIndex + 15) % 16;
  renderAll();
});
nextBandBtn.addEventListener('click', () => {
  config.selectedBandIndex = (config.selectedBandIndex + 1) % 16;
  renderAll();
});
bandEnableBtn.addEventListener('click', () => updateActiveBand((b) => ({ ...b, enabled: !b.enabled })));

channelBtn.addEventListener('click', () => {
  const order = ['linked', 'left', 'right'];
  config.channelMode = order[(order.indexOf(config.channelMode) + 1) % 3];
  pushConfig();
  renderAll();
});

document.querySelectorAll('#channelModeGroup [data-channel]').forEach((btn) => {
  btn.addEventListener('click', () => {
    config.channelMode = btn.dataset.channel;
    pushConfig();
    renderAll();
  });
});

abBtn.addEventListener('click', () => {
  if (activeAbSlot === 'A') {
    slotA = structuredClone(config);
    config = structuredClone(slotB);
    activeAbSlot = 'B';
  } else {
    slotB = structuredClone(config);
    config = structuredClone(slotA);
    activeAbSlot = 'A';
  }
  pushConfig();
  renderAll();
});

bypassBtn.addEventListener('click', () => {
  config.masterBypass = !config.masterBypass;
  pushConfig();
  renderAll();
});

limiterBtn.addEventListener('click', () => {
  config.limiterEnabled = !config.limiterEnabled;
  pushConfig();
  renderAll();
});

document.querySelectorAll('.preset-btn').forEach((btn) => {
  btn.addEventListener('click', () => {
    const prevComp = getComp();
    config = buildPreset(btn.dataset.preset);
    config.compressor = prevComp;
    pushConfig();
    renderAll();
  });
});

connectBtn.addEventListener('click', async () => {
  if (isConnected) {
    await chrome.runtime.sendMessage({ target: 'background', type: 'STOP_TAB_CAPTURE' });
    isConnected = false;
    leftPeak = 0;
    rightPeak = 0;
    spectrumDb.fill(-95);
    renderConnection();
    drawGraph();
    return;
  }

  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  if (!tab || !tab.id) return;

  connectBtn.disabled = true;
  connectBtn.textContent = '連線中...';
  const res = await chrome.runtime.sendMessage({
    target: 'background',
    type: 'START_TAB_CAPTURE',
    tabId: tab.id,
    tabTitle: tab.title || tab.url,
    config
  });
  connectBtn.disabled = false;

  if (res && res.ok) {
    isConnected = true;
    currentSampleRate = res.sampleRate || 48000;
    sampleRateText.textContent = `${(currentSampleRate / 1000).toFixed(1)} kHz`;
    renderConnection(res.activeTabTitle);
    drawGraph();
  } else {
    tabStatusText.textContent = `連線失敗：${res?.error || '請先切換至一般網頁分頁（如 YouTube）再按連線'}`;
    renderConnection();
  }
});

// Init
async function init() {
  const stored = await chrome.storage.local.get('dspConfig');
  if (stored?.dspConfig?.leftBands?.length === 16) {
    config = { ...createDefaultDspConfig(), ...stored.dspConfig };
    slotA = structuredClone(config);
  }

  const status = await chrome.runtime.sendMessage({ target: 'background', type: 'GET_STATUS' });
  if (status?.ok && status.connected) {
    isConnected = true;
    renderConnection(status.activeTabTitle);
  } else {
    renderConnection();
  }

  renderAll();

  // 20Hz Live Spectrum + Vertical Stereo Meter refresh
  setInterval(async () => {
    if (!isConnected) return;
    try {
      const m = await chrome.runtime.sendMessage({ target: 'background', type: 'GET_METERS' });
      if (m?.ok && m.connected) {
        currentSampleRate = m.sampleRate || 48000;
        leftPeak = m.leftPeak || 0;
        rightPeak = m.rightPeak || 0;
        compReductionDb = typeof m.compReductionDb === 'number' ? m.compReductionDb : 0;
        if (Array.isArray(m.spectrumDb)) spectrumDb = m.spectrumDb;
        sampleRateText.textContent = `${(currentSampleRate / 1000).toFixed(1)} kHz`;
        if (typeof m.baseLatencyMs === 'number') {
          latencyText.textContent = `延遲: ${m.baseLatencyMs.toFixed(1)} ms`;
        }
        drawGraph();
        if (!compPage.classList.contains('hidden')) {
          renderCompressor();
        }
      }
    } catch (_) {}
  }, 50);
}

init();
