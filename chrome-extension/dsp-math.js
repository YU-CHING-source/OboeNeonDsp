// Shared RBJ Audio EQ Cookbook math & default 16-band state (matches Android C++ BiquadTypes.h)

export const DEFAULT_FREQS = [
  25, 40, 63, 100,
  160, 250, 400, 630,
  1000, 1600, 2500, 4000,
  6300, 10000, 14000, 18000
];

export const FILTER_TYPES = [
  { id: 'peaking', label: 'Peak', usesGain: true },
  { id: 'lowshelf', label: 'Lo-Shf', usesGain: true },
  { id: 'highshelf', label: 'Hi-Shf', usesGain: true },
  { id: 'lowpass', label: 'LPF', usesGain: false },
  { id: 'highpass', label: 'HPF', usesGain: false },
  { id: 'notch', label: 'Notch', usesGain: false }
];

export function createDefaultBands() {
  return DEFAULT_FREQS.map((freq, idx) => ({
    index: idx,
    enabled: true,
    type: idx === 0 ? 'lowshelf' : idx === 15 ? 'highshelf' : 'peaking',
    frequencyHz: freq,
    q: idx === 0 || idx === 15 ? 0.707 : 1.414,
    gainDb: 0
  }));
}

export function createDefaultCompressor() {
  return {
    enabled: false,
    thresholdDb: -18,
    ratio: 4.0,
    attackMs: 10,
    releaseMs: 120,
    kneeDb: 6,
    makeupDb: 0,
    mix: 1.0
  };
}

export function buildCompressorPreset(name) {
  if (name === 'Vocal') {
    return { enabled: true, thresholdDb: -20, ratio: 3.5, attackMs: 8, releaseMs: 90, kneeDb: 8, makeupDb: 3.0, mix: 1.0 };
  }
  if (name === 'BusGlue') {
    return { enabled: true, thresholdDb: -16, ratio: 2.0, attackMs: 25, releaseMs: 180, kneeDb: 10, makeupDb: 1.5, mix: 1.0 };
  }
  if (name === 'Punchy') {
    return { enabled: true, thresholdDb: -24, ratio: 6.0, attackMs: 18, releaseMs: 70, kneeDb: 4, makeupDb: 4.5, mix: 0.65 };
  }
  if (name === 'Broadcast') {
    return { enabled: true, thresholdDb: -22, ratio: 8.0, attackMs: 2, releaseMs: 140, kneeDb: 6, makeupDb: 5.0, mix: 1.0 };
  }
  return createDefaultCompressor();
}

export function createDefaultDspConfig() {
  return {
    channelMode: 'linked', // 'linked' | 'left' | 'right'
    selectedBandIndex: 0,
    preampDb: 0,
    masterBypass: false,
    limiterEnabled: true,
    compressor: createDefaultCompressor(),
    leftBands: createDefaultBands(),
    rightBands: createDefaultBands()
  };
}

export function computeBiquadCoeffs(band, sampleRate = 48000) {
  if (!band || !band.enabled || sampleRate <= 0) {
    return { b0: 1, b1: 0, b2: 0, a1: 0, a2: 0 };
  }

  const freq = Math.min(Math.max(band.frequencyHz, 10), sampleRate * 0.48);
  const q = Math.min(Math.max(band.q, 0.05), 24);
  const gainDb = Math.min(Math.max(band.gainDb, -24), 24);

  const omega = (2 * Math.PI * freq) / sampleRate;
  const sn = Math.sin(omega);
  const cs = Math.cos(omega);
  const alpha = sn / (2 * q);
  const A = Math.pow(10, gainDb / 40);

  let b0 = 1, b1 = 0, b2 = 0;
  let a0 = 1, a1 = 0, a2 = 0;

  switch (band.type) {
    case 'peaking':
      if (Math.abs(gainDb) < 1e-4) return { b0: 1, b1: 0, b2: 0, a1: 0, a2: 0 };
      b0 = 1 + alpha * A;
      b1 = -2 * cs;
      b2 = 1 - alpha * A;
      a0 = 1 + alpha / A;
      a1 = -2 * cs;
      a2 = 1 - alpha / A;
      break;
    case 'lowshelf': {
      if (Math.abs(gainDb) < 1e-4) return { b0: 1, b1: 0, b2: 0, a1: 0, a2: 0 };
      const twoSqrtAAlpha = 2 * Math.sqrt(A) * alpha;
      b0 = A * ((A + 1) - (A - 1) * cs + twoSqrtAAlpha);
      b1 = 2 * A * ((A - 1) - (A + 1) * cs);
      b2 = A * ((A + 1) - (A - 1) * cs - twoSqrtAAlpha);
      a0 = (A + 1) + (A - 1) * cs + twoSqrtAAlpha;
      a1 = -2 * ((A - 1) + (A + 1) * cs);
      a2 = (A + 1) + (A - 1) * cs - twoSqrtAAlpha;
      break;
    }
    case 'highshelf': {
      if (Math.abs(gainDb) < 1e-4) return { b0: 1, b1: 0, b2: 0, a1: 0, a2: 0 };
      const twoSqrtAAlpha = 2 * Math.sqrt(A) * alpha;
      b0 = A * ((A + 1) + (A - 1) * cs + twoSqrtAAlpha);
      b1 = -2 * A * ((A - 1) + (A + 1) * cs);
      b2 = A * ((A + 1) + (A - 1) * cs - twoSqrtAAlpha);
      a0 = (A + 1) - (A - 1) * cs + twoSqrtAAlpha;
      a1 = 2 * ((A - 1) - (A + 1) * cs);
      a2 = (A + 1) - (A - 1) * cs - twoSqrtAAlpha;
      break;
    }
    case 'lowpass':
      b0 = (1 - cs) * 0.5;
      b1 = 1 - cs;
      b2 = (1 - cs) * 0.5;
      a0 = 1 + alpha;
      a1 = -2 * cs;
      a2 = 1 - alpha;
      break;
    case 'highpass':
      b0 = (1 + cs) * 0.5;
      b1 = -(1 + cs);
      b2 = (1 + cs) * 0.5;
      a0 = 1 + alpha;
      a1 = -2 * cs;
      a2 = 1 - alpha;
      break;
    case 'notch':
      b0 = 1;
      b1 = -2 * cs;
      b2 = 1;
      a0 = 1 + alpha;
      a1 = -2 * cs;
      a2 = 1 - alpha;
      break;
    default:
      return { b0: 1, b1: 0, b2: 0, a1: 0, a2: 0 };
  }

  return {
    b0: b0 / a0,
    b1: b1 / a0,
    b2: b2 / a0,
    a1: a1 / a0,
    a2: a2 / a0
  };
}

export function computeChannelResponseDb(bands, freqsHz, preampDb = 0, bypass = false, sampleRate = 48000) {
  if (bypass) {
    return freqsHz.map(() => 0);
  }
  const coeffsList = bands.map((b) => computeBiquadCoeffs(b, sampleRate));
  return freqsHz.map((f) => {
    const w = (2 * Math.PI * f) / sampleRate;
    const sinHalf = Math.sin(0.5 * w);
    const phi = sinHalf * sinHalf;
    let totalMagSq = 1.0;

    for (let i = 0; i < coeffsList.length; i++) {
      const { b0, b1, b2, a1, a2 } = coeffsList[i];
      const numSum = b0 + b1 + b2;
      const denSum = 1 + a1 + a2;
      const num = numSum * numSum - 4 * (b0 * b1 + 4 * b0 * b2 + b1 * b2) * phi + 16 * b0 * b2 * phi * phi;
      const den = denSum * denSum - 4 * (a1 + 4 * a2 + a1 * a2) * phi + 16 * a2 * phi * phi;
      if (den > 1e-30) {
        totalMagSq *= Math.max(num / den, 1e-12);
      }
    }
    const db = 10 * Math.log10(Math.max(totalMagSq, 1e-12)) + preampDb;
    return Math.max(-48, Math.min(36, db));
  });
}

export function computeSingleBandResponseDb(band, freqsHz, bypass = false, sampleRate = 48000) {
  if (bypass || !band || !band.enabled) {
    return freqsHz.map(() => 0);
  }
  const { b0, b1, b2, a1, a2 } = computeBiquadCoeffs(band, sampleRate);
  const numSum = b0 + b1 + b2;
  const denSum = 1 + a1 + a2;
  return freqsHz.map((f) => {
    const w = (2 * Math.PI * f) / sampleRate;
    const sinHalf = Math.sin(0.5 * w);
    const phi = sinHalf * sinHalf;
    const num = numSum * numSum - 4 * (b0 * b1 + 4 * b0 * b2 + b1 * b2) * phi + 16 * b0 * b2 * phi * phi;
    const den = denSum * denSum - 4 * (a1 + 4 * a2 + a1 * a2) * phi + 16 * a2 * phi * phi;
    const magSq = den > 1e-30 ? Math.max(num / den, 1e-12) : 1.0;
    const db = 10 * Math.log10(magSq);
    return Math.max(-48, Math.min(36, db));
  });
}

export function buildPreset(name) {
  const cfg = createDefaultDspConfig();
  if (name === 'Flat') {
    return cfg;
  }
  if (name === 'Harman') {
    cfg.preampDb = -4.5;
    cfg.leftBands[0] = { ...cfg.leftBands[0], type: 'highpass', frequencyHz: 22, q: 0.707, gainDb: 0 };
    cfg.leftBands[2] = { ...cfg.leftBands[2], type: 'lowshelf', frequencyHz: 85, q: 0.707, gainDb: 4.5 };
    cfg.leftBands[5] = { ...cfg.leftBands[5], type: 'peaking', frequencyHz: 240, q: 1.2, gainDb: -1.8 };
    cfg.leftBands[10] = { ...cfg.leftBands[10], type: 'peaking', frequencyHz: 3000, q: 1.4, gainDb: 2.8 };
    cfg.leftBands[14] = { ...cfg.leftBands[14], type: 'highshelf', frequencyHz: 11000, q: 0.707, gainDb: 1.5 };
    cfg.rightBands = cfg.leftBands.map((b) => ({ ...b }));
    return cfg;
  }
  if (name === 'StudioHPF') {
    cfg.preampDb = -2.0;
    cfg.leftBands[0] = { ...cfg.leftBands[0], type: 'highpass', frequencyHz: 35, q: 0.707, gainDb: 0 };
    cfg.leftBands[7] = { ...cfg.leftBands[7], type: 'notch', frequencyHz: 60, q: 8.0, gainDb: 0 };
    cfg.leftBands[11] = { ...cfg.leftBands[11], type: 'notch', frequencyHz: 4200, q: 6.0, gainDb: 0 };
    cfg.leftBands[15] = { ...cfg.leftBands[15], type: 'lowpass', frequencyHz: 16500, q: 0.707, gainDb: 0 };
    cfg.rightBands = cfg.leftBands.map((b) => ({ ...b }));
    return cfg;
  }
  if (name === 'LR_Room') {
    cfg.preampDb = -3.0;
    cfg.channelMode = 'left';
    cfg.leftBands[2] = { ...cfg.leftBands[2], type: 'peaking', frequencyHz: 68, q: 4.5, gainDb: -7.5 };
    cfg.leftBands[4] = { ...cfg.leftBands[4], type: 'peaking', frequencyHz: 142, q: 3.2, gainDb: 3.5 };
    cfg.rightBands[3] = { ...cfg.rightBands[3], type: 'peaking', frequencyHz: 92, q: 5.0, gainDb: -8.5 };
    cfg.rightBands[6] = { ...cfg.rightBands[6], type: 'peaking', frequencyHz: 360, q: 2.4, gainDb: -3.0 };
    return cfg;
  }
  return cfg;
}
