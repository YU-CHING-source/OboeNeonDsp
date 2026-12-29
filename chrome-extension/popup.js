import {
  FILTER_TYPES,
  buildPreset,
  computeChannelResponseDb,
  createDefaultDspConfig
} from './dsp-math.js';

const GRAPH_POINTS = 160;
const GRAPH_FREQS = Array.from({ length: GRAPH_POINTS }, (_, i) => {
  const t = i / (GRAPH_POINTS - 1);
  return 20 * Math.pow(20000 / 20, t);
});

const MIN_LOG_F = Math.log(20);
const MAX_LOG_F = Math.log(20000);
const MIN_LOG_Q = Math.log(0.1);
const MAX_LOG_Q = Math.log(16.0);

let config = createDefaultDspConfig();
let isConnected = false;
let currentSampleRate = 48000;
let isDraggingGraph = false;

// DOM elements
const connectBtn = document.getElementById('connectBtn');
const tabStatusText = document.getElementById('tabStatusText');
const engineBadge = document.getElementById('engineBadge');
const sampleRateText = document.getElementById('sampleRateText');
const latencyText = document.getElementById('latencyText');
const meterL = document.getElementById('meterL');
const meterR = document.getElementById('meterR');
const meterLText = document.getElementById('meterLText');
const meterRText = document.getElementById('meterRText');
const canvas = document.getElementById('eqCanvas');
const ctx = canvas.getContext('2d');
const channelRow = document.getElementById('channelRow');
const bypassBtn = document.getElementById('bypassBtn');
const limiterBtn = document.getElementById('limiterBtn');
const preampSlider = document.getElementById('preampSlider');
const preampVal = document.getElementById('preampVal');
const presetRow = document.getElementById('presetRow');
const bandGrid = document.getElementById('bandGrid');
const editorTitle = document.getElementById('editorTitle');
const bandEnabledChk = document.getElementById('bandEnabledChk');
const bandEnabledText = document.getElementById('bandEnabledText');
const filterTypeRow = document.getElementById('filterTypeRow');
const freqSlider = document.getElementById('freqSlider');
const freqVal = document.getElementById('freqVal');
const qSlider = document.getElementById('qSlider');
const qVal = document.getElementById('qVal');
const gainSlider = document.getElementById('gainSlider');
const gainVal = document.getElementById('gainVal');
const gainLabel = document.getElementById('gainLabel');

function getActiveBand() {
  const bands = config.channelMode === 'right' ? config.rightBands : config.leftBands;
  return bands[config.selectedBandIndex];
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

function formatFreqShort(hz) {
  return hz >= 1000 ? `${(hz / 1000).toFixed(1)}k` : `${Math.round(hz)}`;
}

function formatFreqDetailed(hz) {
  return hz >= 1000 ? `${(hz / 1000).toFixed(2)} kHz` : `${hz.toFixed(1)} Hz`;
}

function renderConnectionState(title = '') {
  if (isConnected) {
    connectBtn.textContent = '斷開連線';
    connectBtn.className = 'btn btn-connected';
    engineBadge.textContent = '16-BAND DSP LIVE';
    engineBadge.className = 'badge badge-live';
    if (title) tabStatusText.textContent = `已接管分頁音效：${title}`;
  } else {
    connectBtn.textContent = '連線此分頁';
    connectBtn.className = 'btn btn-primary';
    engineBadge.textContent = 'STANDBY';
    engineBadge.className = 'badge badge-idle';
    tabStatusText.textContent = '點擊右側按鈕連線目前分頁（支援 YouTube / YT Music / Spotify）';
    latencyText.textContent = '延遲: -- ms';
  }
}

function renderGlobalControls() {
  channelRow.querySelectorAll('[data-channel]').forEach((btn) => {
    const mode = btn.dataset.channel;
    btn.classList.remove('active', 'active-right');
    if (mode === config.channelMode) {
      btn.classList.add(mode === 'right' ? 'active-right' : 'active');
    }
  });

  bypassBtn.textContent = config.masterBypass ? 'DSP 已旁通' : 'DSP 啟用';
  bypassBtn.className = `chip ${config.masterBypass ? 'chip-off' : 'chip-on'}`;

  limiterBtn.textContent = config.limiterEnabled ? '軟限幅 ON' : '軟限幅 OFF';
  limiterBtn.className = `chip ${config.limiterEnabled ? 'chip-on' : ''}`;

  preampSlider.value = config.preampDb;
  const sign = config.preampDb >= 0 ? '+' : '';
  preampVal.textContent = `${sign}${config.preampDb.toFixed(1)} dB`;
}

function renderBandGrid() {
  const bands = config.channelMode === 'right' ? config.rightBands : config.leftBands;
  bandGrid.innerHTML = '';
  bands.forEach((b) => {
    const btn = document.createElement('button');
    const isSel = b.index === config.selectedBandIndex;
    const selClass = isSel ? (config.channelMode === 'right' ? 'selected-right' : 'selected') : '';
    const disClass = b.enabled ? '' : 'disabled';
    const typeMeta = FILTER_TYPES.find((t) => t.id === b.type) || FILTER_TYPES[0];
    btn.className = `band-btn ${selClass} ${disClass}`.trim();
    btn.innerHTML = `
      <span class="b-num">B${b.index + 1}</span>
      <span class="b-freq">${formatFreqShort(b.frequencyHz)}</span>
      <span class="b-type">${typeMeta.label}</span>
    `;
    btn.addEventListener('click', () => {
      config.selectedBandIndex = b.index;
      renderAll();
    });
    bandGrid.appendChild(btn);
  });
}

function renderEditor() {
  const band = getActiveBand();
  const chText = config.channelMode === 'linked' ? 'L+R' : config.channelMode === 'left' ? 'L' : 'R';
  editorTitle.textContent = `Band ${band.index + 1} (${chText}) 參數設定`;
  bandEnabledChk.checked = band.enabled;
  bandEnabledText.textContent = band.enabled ? '啟用' : '旁通';

  filterTypeRow.innerHTML = '';
  FILTER_TYPES.forEach((ft) => {
    const btn = document.createElement('button');
    const isSel = band.type === ft.id;
    btn.className = `chip ${isSel ? (config.channelMode === 'right' ? 'active-right' : 'active') : ''}`;
    btn.textContent = ft.label;
    btn.addEventListener('click', () => {
      updateActiveBand((b) => ({ ...b, type: ft.id }));
    });
    filterTypeRow.appendChild(btn);
  });

  const clampedF = Math.min(20000, Math.max(20, band.frequencyHz));
  freqSlider.value = (Math.log(clampedF) - MIN_LOG_F) / (MAX_LOG_F - MIN_LOG_F);
  freqVal.textContent = formatFreqDetailed(clampedF);

  const clampedQ = Math.min(16, Math.max(0.1, band.q));
  qSlider.value = (Math.log(clampedQ) - MIN_LOG_Q) / (MAX_LOG_Q - MIN_LOG_Q);
  qVal.textContent = clampedQ.toFixed(2);

  const typeMeta = FILTER_TYPES.find((t) => t.id === band.type) || FILTER_TYPES[0];
  gainSlider.disabled = !typeMeta.usesGain;
  gainSlider.value = band.gainDb;
  if (typeMeta.usesGain) {
    gainLabel.textContent = '增益 Gain';
    gainVal.textContent = `${band.gainDb >= 0 ? '+' : ''}${band.gainDb.toFixed(1)} dB`;
  } else {
    gainLabel.textContent = `增益 Gain (不適用於 ${typeMeta.label})`;
    gainVal.textContent = '--';
  }
}

function drawGraph() {
  const w = canvas.width;
  const h = canvas.height;
  ctx.clearRect(0, 0, w, h);

  const minDb = -24;
  const maxDb = 24;

  const freqToX = (f) => ((Math.log(Math.min(20000, Math.max(20, f))) - MIN_LOG_F) / (MAX_LOG_F - MIN_LOG_F)) * w;
  const dbToY = (db) => h * (1 - (Math.min(maxDb, Math.max(minDb, db)) - minDb) / (maxDb - minDb));

  // Grid lines
  const gridFreqs = [50, 100, 200, 500, 1000, 2000, 5000, 10000];
  ctx.lineWidth = 1;
  ctx.strokeStyle = '#1e293b';
  gridFreqs.forEach((f) => {
    const x = freqToX(f);
    ctx.beginPath();
    ctx.moveTo(x, 0);
    ctx.lineTo(x, h);
    ctx.stroke();
  });

  const gridDbs = [-18, -12, -6, 0, 6, 12, 18];
  gridDbs.forEach((db) => {
    const y = dbToY(db);
    ctx.strokeStyle = db === 0 ? '#475569' : '#1e293b';
    ctx.lineWidth = db === 0 ? 1.5 : 1;
    ctx.beginPath();
    ctx.moveTo(0, y);
    ctx.lineTo(w, y);
    ctx.stroke();
  });

  // Compute exact 16-band response curves
  const leftResp = computeChannelResponseDb(config.leftBands, GRAPH_FREQS, config.preampDb, config.masterBypass, currentSampleRate);
  const rightResp = computeChannelResponseDb(config.rightBands, GRAPH_FREQS, config.preampDb, config.masterBypass, currentSampleRate);

  const strokeCurve = (resp, color, width) => {
    ctx.strokeStyle = color;
    ctx.lineWidth = width;
    ctx.lineJoin = 'round';
    ctx.lineCap = 'round';
    ctx.beginPath();
    resp.forEach((db, i) => {
      const x = (i / (resp.length - 1)) * w;
      const y = dbToY(db);
      if (i === 0) ctx.moveTo(x, y);
      else ctx.lineTo(x, y);
    });
    ctx.stroke();
  };

  if (config.channelMode !== 'linked') {
    strokeCurve(rightResp, '#f59e0b', config.channelMode === 'right' ? 2.5 : 1.3);
  }
  strokeCurve(leftResp, '#38bdf8', config.channelMode === 'right' ? 1.3 : 2.5);

  // Active band node
  const active = getActiveBand();
  const typeMeta = FILTER_TYPES.find((t) => t.id === active.type) || FILTER_TYPES[0];
  const nodeX = freqToX(active.frequencyHz);
  const nodeY = dbToY(typeMeta.usesGain ? active.gainDb : 0);
  const color = config.channelMode === 'right' ? '#f59e0b' : '#38bdf8';

  ctx.strokeStyle = `${color}55`;
  ctx.lineWidth = 1;
  ctx.beginPath();
  ctx.moveTo(nodeX, 0);
  ctx.lineTo(nodeX, h);
  ctx.stroke();

  ctx.fillStyle = `${color}33`;
  ctx.beginPath();
  ctx.arc(nodeX, nodeY, 11, 0, Math.PI * 2);
  ctx.fill();

  ctx.fillStyle = active.enabled ? color : '#64748b';
  ctx.beginPath();
  ctx.arc(nodeX, nodeY, 5, 0, Math.PI * 2);
  ctx.fill();
}

function renderAll() {
  renderGlobalControls();
  renderBandGrid();
  renderEditor();
  drawGraph();
}

function updateMeterBar(barEl, textEl, peakLinear) {
  const db = peakLinear > 1e-5 ? Math.max(-60, Math.min(0, 20 * Math.log10(peakLinear))) : -60;
  const pct = ((db + 60) / 60) * 100;
  barEl.style.width = `${pct.toFixed(1)}%`;
  barEl.classList.toggle('clip-bg', db > -1.5);
  textEl.textContent = `${db.toFixed(1)} dB`;
}

// Interactive graph dragging (Frequency + Gain)
function applyGraphPointer(evt) {
  const rect = canvas.getBoundingClientRect();
  const xNorm = Math.max(0, Math.min(1, (evt.clientX - rect.left) / rect.width));
  const yNorm = Math.max(0, Math.min(1, (evt.clientY - rect.top) / rect.height));
  const freq = Math.exp(MIN_LOG_F + xNorm * (MAX_LOG_F - MIN_LOG_F));
  const gain = Math.max(-18, Math.min(18, 24 - yNorm * 48));
  const active = getActiveBand();
  const typeMeta = FILTER_TYPES.find((t) => t.id === active.type) || FILTER_TYPES[0];
  updateActiveBand((b) => ({
    ...b,
    frequencyHz: freq,
    gainDb: typeMeta.usesGain ? Math.round(gain * 10) / 10 : b.gainDb
  }));
}

canvas.addEventListener('mousedown', (e) => {
  isDraggingGraph = true;
  applyGraphPointer(e);
});
window.addEventListener('mousemove', (e) => {
  if (isDraggingGraph) applyGraphPointer(e);
});
window.addEventListener('mouseup', () => {
  isDraggingGraph = false;
});

// Event listeners
connectBtn.addEventListener('click', async () => {
  if (isConnected) {
    await chrome.runtime.sendMessage({ target: 'background', type: 'STOP_TAB_CAPTURE' });
    isConnected = false;
    renderConnectionState();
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
    renderConnectionState(res.activeTabTitle);
    drawGraph();
  } else {
    tabStatusText.textContent = `連線失敗：${res?.error || '請先在一般網頁分頁（如 YouTube）再點擊連線'}`;
    renderConnectionState();
  }
});

channelRow.querySelectorAll('[data-channel]').forEach((btn) => {
  btn.addEventListener('click', () => {
    config.channelMode = btn.dataset.channel;
    pushConfig();
    renderAll();
  });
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

preampSlider.addEventListener('input', () => {
  config.preampDb = parseFloat(preampSlider.value);
  pushConfig();
  renderGlobalControls();
  drawGraph();
});

presetRow.querySelectorAll('[data-preset]').forEach((btn) => {
  btn.addEventListener('click', () => {
    config = buildPreset(btn.dataset.preset);
    pushConfig();
    renderAll();
  });
});

bandEnabledChk.addEventListener('change', () => {
  updateActiveBand((b) => ({ ...b, enabled: bandEnabledChk.checked }));
});

freqSlider.addEventListener('input', () => {
  const pos = parseFloat(freqSlider.value);
  const hz = Math.exp(MIN_LOG_F + pos * (MAX_LOG_F - MIN_LOG_F));
  updateActiveBand((b) => ({ ...b, frequencyHz: hz }));
});

qSlider.addEventListener('input', () => {
  const pos = parseFloat(qSlider.value);
  const q = Math.exp(MIN_LOG_Q + pos * (MAX_LOG_Q - MIN_LOG_Q));
  updateActiveBand((b) => ({ ...b, q }));
});

gainSlider.addEventListener('input', () => {
  const g = parseFloat(gainSlider.value);
  updateActiveBand((b) => ({ ...b, gainDb: g }));
});

// Init: restore saved config & active connection status
async function init() {
  const stored = await chrome.storage.local.get('dspConfig');
  if (stored?.dspConfig?.leftBands?.length === 16) {
    config = { ...createDefaultDspConfig(), ...stored.dspConfig };
  }

  const status = await chrome.runtime.sendMessage({ target: 'background', type: 'GET_STATUS' });
  if (status?.ok && status.connected) {
    isConnected = true;
    renderConnectionState(status.activeTabTitle);
  } else {
    renderConnectionState();
  }

  renderAll();

  // Poll L/R peak meters while popup is open
  setInterval(async () => {
    if (!isConnected) {
      updateMeterBar(meterL, meterLText, 0);
      updateMeterBar(meterR, meterRText, 0);
      return;
    }
    try {
      const m = await chrome.runtime.sendMessage({ target: 'background', type: 'GET_METERS' });
      if (m?.ok && m.connected) {
        currentSampleRate = m.sampleRate || 48000;
        sampleRateText.textContent = `${(currentSampleRate / 1000).toFixed(1)} kHz`;
        if (typeof m.baseLatencyMs === 'number') {
          latencyText.textContent = `延遲: ${m.baseLatencyMs.toFixed(1)} ms`;
        }
        updateMeterBar(meterL, meterLText, m.leftPeak || 0);
        updateMeterBar(meterR, meterRText, m.rightPeak || 0);
      }
    } catch (_) {}
  }, 66);
}

init();
