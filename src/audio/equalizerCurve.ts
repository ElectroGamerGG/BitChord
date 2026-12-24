export type FilterKind = 'BELL' | 'LOW_SHELF' | 'HIGH_SHELF';

export interface FilterSlot {
  kind: FilterKind;
  frequencyHz: number;
}

export const MANUAL_BANDS_HZ = [60, 150, 400, 1000, 2500, 6000, 14000] as const;
export const MANUAL_Q = 1.0;
export const MANUAL_FIRST = 0;
export const MANUAL_COUNT = 7;
export const TONE_LOW = 7;
export const TONE_MID = 8;
export const TONE_HIGH = 9;
export const SLOTS = 10;
export const MANUAL_RANGE_DB = 12;
export const TONE_STEPS = 5;
export const TONE_DB_PER_STEP = 1.2;

export const EQ_SLOTS: FilterSlot[] = [
  ...MANUAL_BANDS_HZ.map((frequencyHz, index): FilterSlot => ({
    kind:
      index === 0
        ? 'LOW_SHELF'
        : index === MANUAL_BANDS_HZ.length - 1
          ? 'HIGH_SHELF'
          : 'BELL',
    frequencyHz,
  })),
  { kind: 'LOW_SHELF', frequencyHz: 250 },
  { kind: 'BELL', frequencyHz: 1000 },
  { kind: 'HIGH_SHELF', frequencyHz: 4000 },
];

export interface EqualizerPresetDef {
  id: string;
  label: string;
  bandsDb: number[];
}

export const EQUALIZER_PRESETS: EqualizerPresetDef[] = [
  { id: 'FLAT', label: 'Flat', bandsDb: [0, 0, 0, 0, 0, 0, 0] },
  { id: 'ACOUSTIC', label: 'Acoustic', bandsDb: [3, 1.5, 0, 1.5, 2.5, 2, 1] },
  { id: 'BASS_BOOST', label: 'Bass Boost', bandsDb: [6, 4, 1.5, 0, 0, 0, 0] },
  { id: 'BASS_CUT', label: 'Bass Cut', bandsDb: [-6, -4, -1.5, 0, 0, 0, 0] },
  { id: 'VOCAL', label: 'Vocal', bandsDb: [-3, -1.5, 1, 3.5, 3, 1, -1] },
  { id: 'TREBLE_BOOST', label: 'Treble Boost', bandsDb: [0, 0, 0, 0, 1.5, 3.5, 5] },
  { id: 'TREBLE_CUT', label: 'Treble Cut', bandsDb: [0, 0, 0, 0, -1.5, -3.5, -5] },
  { id: 'LOUDNESS', label: 'Loudness', bandsDb: [6, 3.5, 0, -1.5, -1, 2, 5] },
  { id: 'SPOKEN_WORD', label: 'Spoken Word', bandsDb: [-5, -2.5, 1.5, 4, 3.5, 1.5, -2] },
  { id: 'ELECTRONIC', label: 'Electronic', bandsDb: [5, 3, -1, 0, 1, 3, 4] },
  { id: 'ROCK', label: 'Rock', bandsDb: [4, 2.5, -1, -1.5, 1, 3, 3.5] },
  { id: 'HIP_HOP', label: 'Hip-Hop', bandsDb: [6, 4, 0.5, -1, 0.5, 2, 2.5] },
  { id: 'JAZZ', label: 'Jazz', bandsDb: [3, 1.5, 0, 1, 1.5, 2, 2.5] },
  { id: 'CLASSICAL', label: 'Classical', bandsDb: [3, 2, 0, 0, 1, 2.5, 3] },
  { id: 'SMALL_SPEAKERS', label: 'Small Speakers', bandsDb: [5, 4, 2, 0.5, 0, -1, -2] },
  { id: 'LATE_NIGHT', label: 'Late Night', bandsDb: [3, 1, 0, 1.5, 1, -1, -3] },
];

export interface EqCurve {
  gainsDb: number[];
  qs: number[];
  preampDb: number;
}

const MAKEUP_FRACTION = 0.5;
const RESPONSE_POINTS = 96;

export function matchingPresetId(bandsDb: number[]): string {
  const match = EQUALIZER_PRESETS.find(
    (preset) =>
      preset.bandsDb.length === bandsDb.length &&
      preset.bandsDb.every((val, i) => Math.abs(val - bandsDb[i]) < 0.05),
  );
  return match?.id ?? 'CUSTOM';
}

export function sectionGainDb(
  slot: FilterSlot,
  gainDb: number,
  q: number,
  hz: number,
): number {
  if (Math.abs(gainDb) < 0.01) return 0;
  const a = Math.pow(10, gainDb / 40);
  const a2 = a * a;
  const x = hz / slot.frequencyHz;
  const x2 = x * x;
  const qq = q * q;
  let magnitude = 1;
  if (slot.kind === 'BELL') {
    const flat = (1 - x2) * (1 - x2);
    magnitude = Math.sqrt((flat + (x2 * a2) / qq) / (flat + x2 / (a2 * qq)));
  } else if (slot.kind === 'LOW_SHELF') {
    const common = (x2 * a) / qq;
    magnitude =
      a * Math.sqrt(((a - x2) * (a - x2) + common) / ((1 - a * x2) * (1 - a * x2) + common));
  } else {
    const common = (x2 * a) / qq;
    magnitude =
      a * Math.sqrt(((1 - a * x2) * (1 - a * x2) + common) / ((a - x2) * (a - x2) + common));
  }
  return 20 * Math.log10(magnitude);
}

function responseFrequency(point: number): number {
  const fraction = point / (RESPONSE_POINTS - 1);
  return 20 * Math.pow(1000, fraction);
}

function preampFor(gainsDb: number[], qs: number[]): number {
  let peak = 0;
  for (let point = 0; point < RESPONSE_POINTS; point++) {
    const hz = responseFrequency(point);
    let sum = 0;
    for (let slot = 0; slot < SLOTS; slot++) {
      sum += sectionGainDb(EQ_SLOTS[slot], gainsDb[slot], qs[slot], hz);
    }
    if (sum > peak) peak = sum;
  }
  return -peak * MAKEUP_FRACTION;
}

export function manualCurve(bandsDb: number[]): EqCurve {
  const gainsDb = new Array<number>(SLOTS).fill(0);
  const qs = new Array<number>(SLOTS).fill(0.707);
  for (let i = 0; i < MANUAL_COUNT; i++) {
    const clamped = Math.max(-MANUAL_RANGE_DB, Math.min(MANUAL_RANGE_DB, bandsDb[i] ?? 0));
    gainsDb[MANUAL_FIRST + i] = clamped;
    qs[MANUAL_FIRST + i] = MANUAL_Q;
  }
  return { gainsDb, qs, preampDb: preampFor(gainsDb, qs) };
}

export function toneCurve(x: number, y: number, focused: boolean): EqCurve {
  const gainsDb = new Array<number>(SLOTS).fill(0);
  const qs = new Array<number>(SLOTS).fill(0.707);
  const tilt = Math.max(-TONE_STEPS, Math.min(TONE_STEPS, x)) * TONE_DB_PER_STEP;
  const contour = Math.max(-TONE_STEPS, Math.min(TONE_STEPS, y)) * TONE_DB_PER_STEP;

  gainsDb[TONE_LOW] = -tilt;
  gainsDb[TONE_HIGH] = tilt;
  gainsDb[TONE_MID] = contour;

  const shelfQ = focused ? 0.9 : 0.5;
  const bellQ = focused ? 2.2 : 0.7;
  qs[TONE_LOW] = shelfQ;
  qs[TONE_HIGH] = shelfQ;
  qs[TONE_MID] = bellQ;
  return { gainsDb, qs, preampDb: preampFor(gainsDb, qs) };
}

export function computeFrequencyResponse(curve: EqCurve, points = 64): { hz: number; db: number }[] {
  const result: { hz: number; db: number }[] = [];
  for (let i = 0; i < points; i++) {
    const hz = 20 * Math.pow(1000, i / (points - 1));
    let db = curve.preampDb;
    for (let slot = 0; slot < SLOTS; slot++) {
      db += sectionGainDb(EQ_SLOTS[slot], curve.gainsDb[slot], curve.qs[slot], hz);
    }
    result.push({ hz, db });
  }
  return result;
}

export function formatFrequency(hz: number): string {
  if (hz < 1000) return `${Math.round(hz)}`;
  if (hz % 1000 === 0) return `${hz / 1000}k`;
  return `${(hz / 1000).toFixed(1)}k`;
}

export function formatGain(db: number): string {
  if (Math.abs(db) < 0.05) return '0';
  const rounded = Math.abs(db - Math.round(db)) < 0.05 ? Math.round(db).toString() : db.toFixed(1);
  return db > 0 ? `+${rounded}` : rounded;
}
