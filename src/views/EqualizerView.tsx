import React, { useMemo, useRef } from 'react';
import { ArrowLeft, RotateCcw } from 'lucide-react';
import {
  EQUALIZER_PRESETS,
  MANUAL_BANDS_HZ,
  MANUAL_RANGE_DB,
  TONE_STEPS,
  computeFrequencyResponse,
  formatFrequency,
  formatGain,
  manualCurve,
  toneCurve,
} from '../audio/equalizerCurve';
import { usePlayer } from '../state/PlayerContext';

export const EqualizerView: React.FC = () => {
  const { equalizer, updateEqualizer, setEqualizerPreset, setEqualizerBands, goBack } = usePlayer();
  const padRef = useRef<HTMLDivElement | null>(null);
  const draggingRef = useRef(false);

  const curve = useMemo(
    () =>
      equalizer.mode === 'MANUAL'
        ? manualCurve(equalizer.bandsDb)
        : toneCurve(equalizer.toneX, equalizer.toneY, equalizer.focused),
    [equalizer],
  );

  const responsePoints = useMemo(() => computeFrequencyResponse(curve, 64), [curve]);

  const svgPath = useMemo(() => {
    const w = 520;
    const h = 110;
    return responsePoints
      .map((pt, i) => {
        const x = (i / (responsePoints.length - 1)) * w;
        const clampedDb = Math.max(-14, Math.min(14, pt.db));
        const y = h / 2 - (clampedDb / 14) * (h / 2 - 10);
        return `${i === 0 ? 'M' : 'L'} ${x.toFixed(1)} ${y.toFixed(1)}`;
      })
      .join(' ');
  }, [responsePoints]);

  const updatePadFromPointer = (clientX: number, clientY: number) => {
    if (!equalizer.enabled || !padRef.current) return;
    const rect = padRef.current.getBoundingClientRect();
    const fracX = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
    const fracY = Math.max(0, Math.min(1, (clientY - rect.top) / rect.height));
    const nextX = Math.round(fracX * TONE_STEPS * 2) - TONE_STEPS;
    const nextY = TONE_STEPS - Math.round(fracY * TONE_STEPS * 2);
    if (nextX !== equalizer.toneX || nextY !== equalizer.toneY) {
      updateEqualizer({ toneX: nextX, toneY: nextY });
    }
  };

  const signed = (v: number) => (v > 0 ? `+${v}` : `${v}`);

  return (
    <div className="mx-auto max-w-3xl space-y-6 pb-10">
      <button
        type="button"
        onClick={goBack}
        className="flex items-center gap-1.5 text-sm font-medium text-[#6E6E73] hover:text-black dark:text-[#8E8E93] dark:hover:text-white"
      >
        <ArrowLeft size={16} />
        Back
      </button>

      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white">
            Equalizer
          </h1>
          <p className="mt-1 text-sm text-[#6E6E73] dark:text-[#8E8E93]">
            10-slot biquad cascade driving live Web Audio playback
          </p>
        </div>
        <button
          type="button"
          role="switch"
          aria-checked={equalizer.enabled}
          onClick={() => updateEqualizer({ enabled: !equalizer.enabled })}
          className={`relative h-8 w-14 rounded-full transition-colors ${
            equalizer.enabled ? 'bg-[#FA233B]' : 'bg-black/15 dark:bg-white/20'
          }`}
        >
          <span
            className={`absolute top-1 h-6 w-6 rounded-full bg-white shadow transition-transform ${
              equalizer.enabled ? 'left-7' : 'left-1'
            }`}
          />
        </button>
      </div>

      {/* Live Curve Preview */}
      <div className="rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-5 dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
        <div className="mb-2 flex items-center justify-between text-xs text-[#6E6E73] dark:text-[#8E8E93]">
          <span>Combined frequency response</span>
          <span className="font-mono tabular-nums">
            Preamp {formatGain(curve.preampDb)} dB
          </span>
        </div>
        <svg viewBox="0 0 520 110" className="h-28 w-full overflow-visible">
          <line
            x1="0"
            y1="55"
            x2="520"
            y2="55"
            stroke="currentColor"
            strokeOpacity="0.14"
            strokeDasharray="4 4"
          />
          <path
            d={svgPath}
            fill="none"
            stroke={equalizer.enabled ? '#FA233B' : 'currentColor'}
            strokeOpacity={equalizer.enabled ? 1 : 0.35}
            strokeWidth="2.5"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
        </svg>
        <div className="mt-1 flex justify-between font-mono text-[10px] text-[#6E6E73] dark:text-[#8E8E93]">
          <span>20 Hz</span>
          <span>200 Hz</span>
          <span>1 kHz</span>
          <span>5 kHz</span>
          <span>20 kHz</span>
        </div>
      </div>

      <div className={`space-y-6 transition-opacity ${equalizer.enabled ? 'opacity-100' : 'opacity-45'}`}>
        {/* Mode Switch */}
        <div className="grid grid-cols-2 rounded-2xl bg-black/[0.05] p-1 dark:bg-white/[0.08]">
          {(['DYNAMIC', 'MANUAL'] as const).map((m) => (
            <button
              key={m}
              type="button"
              disabled={!equalizer.enabled}
              onClick={() => updateEqualizer({ mode: m })}
              className={`rounded-xl py-2 text-sm font-semibold transition-colors ${
                equalizer.mode === m
                  ? 'bg-white text-black shadow-sm dark:bg-[#2C2C2E] dark:text-white'
                  : 'text-[#6E6E73] hover:text-black dark:text-[#8E8E93] dark:hover:text-white'
              }`}
            >
              {m === 'DYNAMIC' ? 'Dynamic Tone Pad' : 'Manual 7-Band'}
            </button>
          ))}
        </div>

        {equalizer.mode === 'DYNAMIC' ? (
          <div className="space-y-4 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-6 dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
            <div className="flex items-center justify-between text-xs text-[#6E6E73] dark:text-[#8E8E93]">
              <span>Warm</span>
              <span className="font-mono tabular-nums text-black dark:text-white">
                Tilt {signed(equalizer.toneX)} · Contour {signed(equalizer.toneY)}
              </span>
              <span>Bright</span>
            </div>

            <div
              ref={padRef}
              onPointerDown={(e) => {
                draggingRef.current = true;
                (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId);
                updatePadFromPointer(e.clientX, e.clientY);
              }}
              onPointerMove={(e) => {
                if (draggingRef.current) updatePadFromPointer(e.clientX, e.clientY);
              }}
              onPointerUp={() => {
                draggingRef.current = false;
              }}
              className="relative mx-auto aspect-[16/10] w-full max-w-lg touch-none select-none rounded-2xl bg-black/[0.03] dark:bg-black/40"
            >
              {/* 11x11 dot grid matching EqualizerScreen.kt */}
              <div className="absolute inset-5 grid grid-cols-11 grid-rows-11">
                {Array.from({ length: 121 }).map((_, idx) => {
                  const col = idx % 11;
                  const row = Math.floor(idx / 11);
                  const onAxis = col === 5 || row === 5;
                  return (
                    <div key={idx} className="flex items-center justify-center">
                      <span
                        className={`h-1.5 w-1.5 rounded-full ${
                          onAxis
                            ? 'bg-black/45 dark:bg-white/45'
                            : 'bg-black/15 dark:bg-white/15'
                        }`}
                      />
                    </div>
                  );
                })}
              </div>

              {/* Puck */}
              <div
                className="pointer-events-none absolute h-9 w-9 -translate-x-1/2 -translate-y-1/2 rounded-full border-2 border-[#FA233B] bg-white shadow-lg transition-all duration-100 dark:bg-black"
                style={{
                  left: `calc(20px + (100% - 40px) * ${(equalizer.toneX + TONE_STEPS) / (TONE_STEPS * 2)})`,
                  top: `calc(20px + (100% - 40px) * ${(TONE_STEPS - equalizer.toneY) / (TONE_STEPS * 2)})`,
                }}
              />
            </div>

            <div className="grid grid-cols-2 gap-3 pt-2">
              <button
                type="button"
                disabled={!equalizer.enabled}
                onClick={() => updateEqualizer({ focused: false })}
                className={`rounded-2xl border p-3.5 text-left transition-colors ${
                  !equalizer.focused
                    ? 'border-[#FA233B] bg-[#FA233B]/10'
                    : 'border-black/[0.08] hover:bg-black/[0.03] dark:border-white/[0.08] dark:hover:bg-white/[0.05]'
                }`}
              >
                <p className="text-sm font-semibold text-black dark:text-white">Broad</p>
                <p className="mt-0.5 text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                  Wider ranges for a richer balance
                </p>
              </button>
              <button
                type="button"
                disabled={!equalizer.enabled}
                onClick={() => updateEqualizer({ focused: true })}
                className={`rounded-2xl border p-3.5 text-left transition-colors ${
                  equalizer.focused
                    ? 'border-[#FA233B] bg-[#FA233B]/10'
                    : 'border-black/[0.08] hover:bg-black/[0.03] dark:border-white/[0.08] dark:hover:bg-white/[0.05]'
                }`}
              >
                <p className="text-sm font-semibold text-black dark:text-white">Focused</p>
                <p className="mt-0.5 text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                  Narrower Q with tighter mids
                </p>
              </button>
            </div>
          </div>
        ) : (
          <div className="space-y-5 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-6 dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-2">
                <label
                  htmlFor="eq-preset"
                  className="text-xs font-medium text-[#6E6E73] dark:text-[#8E8E93]"
                >
                  Preset
                </label>
                <select
                  id="eq-preset"
                  disabled={!equalizer.enabled}
                  value={equalizer.preset}
                  onChange={(e) => setEqualizerPreset(e.target.value)}
                  className="rounded-xl border border-black/10 bg-white px-3 py-1.5 text-xs font-semibold text-black outline-none dark:border-white/10 dark:bg-[#2C2C2E] dark:text-white"
                >
                  {EQUALIZER_PRESETS.map((p) => (
                    <option key={p.id} value={p.id}>
                      {p.label}
                    </option>
                  ))}
                  {equalizer.preset === 'CUSTOM' && <option value="CUSTOM">Custom</option>}
                </select>
              </div>
              <button
                type="button"
                disabled={!equalizer.enabled}
                onClick={() => setEqualizerPreset('FLAT')}
                className="flex items-center gap-1.5 text-xs font-semibold text-[#FA233B] hover:opacity-80"
              >
                <RotateCcw size={13} />
                Reset flat
              </button>
            </div>

            <div className="grid grid-cols-7 gap-2 pt-2">
              {MANUAL_BANDS_HZ.map((hz, i) => {
                const val = equalizer.bandsDb[i] ?? 0;
                return (
                  <div key={hz} className="flex flex-col items-center gap-2">
                    <span
                      className={`font-mono text-[11px] tabular-nums ${
                        Math.abs(val) < 0.05
                          ? 'text-[#6E6E73] dark:text-[#8E8E93]'
                          : 'font-semibold text-[#FA233B]'
                      }`}
                    >
                      {formatGain(val)}
                    </span>
                    <div className="flex h-44 items-center justify-center">
                      <input
                        type="range"
                        disabled={!equalizer.enabled}
                        min={-MANUAL_RANGE_DB}
                        max={MANUAL_RANGE_DB}
                        step={0.5}
                        value={val}
                        onChange={(e) => {
                          const raw = Number(e.target.value);
                          const snapped = Math.abs(raw) < 0.6 ? 0 : raw;
                          const next = [...equalizer.bandsDb];
                          next[i] = snapped;
                          setEqualizerBands(next);
                        }}
                        aria-label={`${formatFrequency(hz)} Hz band`}
                        className="bc-slider w-36 -rotate-90"
                      />
                    </div>
                    <span className="font-mono text-[11px] text-[#6E6E73] dark:text-[#8E8E93]">
                      {formatFrequency(hz)}
                    </span>
                  </div>
                );
              })}
            </div>
          </div>
        )}

        {/* Stereo Balance */}
        <div className="space-y-3 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-6 dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
          <div className="flex items-center justify-between text-xs font-medium">
            <span className="text-black dark:text-white">L</span>
            <span className="font-mono tabular-nums text-[#6E6E73] dark:text-[#8E8E93]">
              Balance {equalizer.balance.toFixed(2)}
            </span>
            <span className="text-black dark:text-white">R</span>
          </div>
          <input
            type="range"
            disabled={!equalizer.enabled}
            min={-1}
            max={1}
            step={0.02}
            value={equalizer.balance}
            onChange={(e) => {
              const raw = Number(e.target.value);
              updateEqualizer({ balance: Math.abs(raw) < 0.04 ? 0 : raw });
            }}
            aria-label="Stereo balance"
            className="bc-slider w-full"
          />
        </div>
      </div>
    </div>
  );
};
