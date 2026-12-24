import React, { useRef } from 'react';
import {
  ArrowDown,
  ArrowLeft,
  ArrowUp,
  ChevronRight,
  Download,
  Eye,
  EyeOff,
  Moon,
  RotateCcw,
  Sun,
  Upload,
} from 'lucide-react';
import { usePlayer } from '../state/PlayerContext';
import type { AudioQuality } from '../types/models';

const QUALITY_OPTIONS: { id: AudioQuality; label: string }[] = [
  { id: 'LOW', label: 'Low (96 kbps)' },
  { id: 'HIGH', label: 'High (256 kbps)' },
  { id: 'LOSSLESS', label: 'Lossless (FLAC)' },
  { id: 'HI_RES', label: 'Hi-Res (24-bit)' },
];

export const SettingsView: React.FC = () => {
  const {
    settings,
    updateSettings,
    resetHomeSections,
    exportBackupJson,
    importBackupJson,
    navigate,
    goBack,
  } = usePlayer();

  const fileRef = useRef<HTMLInputElement | null>(null);

  const moveHomeSection = (idx: number, delta: -1 | 1) => {
    const nextIdx = idx + delta;
    if (nextIdx < 0 || nextIdx >= settings.homeSections.length) return;
    const copy = [...settings.homeSections];
    const [moved] = copy.splice(idx, 1);
    copy.splice(nextIdx, 0, moved);
    updateSettings({ homeSections: copy });
  };

  const toggleHomeSection = (idx: number) => {
    const copy = settings.homeSections.map((s, i) =>
      i === idx ? { ...s, visible: !s.visible } : s,
    );
    updateSettings({ homeSections: copy });
  };

  const Switch = ({ checked, onChange, label }: { checked: boolean; onChange: (v: boolean) => void; label: string }) => (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      onClick={() => onChange(!checked)}
      className={`relative h-7 w-12 shrink-0 rounded-full transition-colors ${
        checked ? 'bg-[#FA233B]' : 'bg-black/15 dark:bg-white/20'
      }`}
    >
      <span
        className={`absolute top-1 h-5 w-5 rounded-full bg-white shadow transition-transform ${
          checked ? 'left-6' : 'left-1'
        }`}
      />
    </button>
  );

  return (
    <div className="mx-auto max-w-3xl space-y-8 pb-10">
      <button
        type="button"
        onClick={goBack}
        className="flex items-center gap-1.5 text-sm font-medium text-[#6E6E73] hover:text-black dark:text-[#8E8E93] dark:hover:text-white"
      >
        <ArrowLeft size={16} />
        Back
      </button>

      <div>
        <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white">
          Settings
        </h1>
        <p className="mt-1 text-sm text-[#6E6E73] dark:text-[#8E8E93]">
          Appearance, audio pipeline, home layout, and data backups
        </p>
      </div>

      {/* Appearance */}
      <section className="space-y-2">
        <h2 className="px-2 text-xs font-semibold text-[#6E6E73] dark:text-[#8E8E93]">
          Appearance
        </h2>
        <div className="rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-4 dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
          <div className="flex items-center justify-between gap-4">
            <div className="flex items-center gap-3">
              {settings.theme === 'DARK' ? <Moon size={18} className="text-[#FA233B]" /> : <Sun size={18} className="text-[#FA233B]" />}
              <div>
                <p className="text-sm font-semibold text-black dark:text-white">Theme</p>
                <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                  Switch between pure black Dark mode and Light mode
                </p>
              </div>
            </div>
            <div className="flex rounded-xl bg-black/[0.06] p-1 dark:bg-black/40">
              {(['DARK', 'LIGHT'] as const).map((t) => (
                <button
                  key={t}
                  type="button"
                  onClick={() => updateSettings({ theme: t })}
                  className={`rounded-lg px-3 py-1 text-xs font-semibold transition-colors ${
                    settings.theme === t
                      ? 'bg-white text-black shadow-sm dark:bg-[#2C2C2E] dark:text-white'
                      : 'text-[#6E6E73] dark:text-[#8E8E93]'
                  }`}
                >
                  {t === 'DARK' ? 'Dark' : 'Light'}
                </button>
              ))}
            </div>
          </div>
        </div>
      </section>

      {/* Audio & Playback */}
      <section className="space-y-2">
        <h2 className="px-2 text-xs font-semibold text-[#6E6E73] dark:text-[#8E8E93]">
          Audio & Playback
        </h2>
        <div className="divide-y divide-black/[0.06] rounded-3xl border border-black/[0.06] bg-[#F7F7F9] px-5 dark:divide-white/[0.08] dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
          <div className="flex items-center justify-between py-4">
            <div>
              <p className="text-sm font-semibold text-black dark:text-white">Wi-Fi Audio Quality</p>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Preferred stream ceiling</p>
            </div>
            <select
              value={settings.audioQualityWifi}
              onChange={(e) => updateSettings({ audioQualityWifi: e.target.value as AudioQuality })}
              className="rounded-xl border border-black/10 bg-white px-3 py-1.5 text-xs font-semibold text-black dark:border-white/10 dark:bg-[#2C2C2E] dark:text-white"
            >
              {QUALITY_OPTIONS.map((q) => (
                <option key={q.id} value={q.id}>
                  {q.label}
                </option>
              ))}
            </select>
          </div>

          <div className="flex items-center justify-between py-4">
            <div>
              <p className="text-sm font-semibold text-black dark:text-white">Spatial Audio</p>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Widens stereo tracks for immersion</p>
            </div>
            <Switch
              checked={settings.spatialAudio}
              onChange={(v) => updateSettings({ spatialAudio: v })}
              label="Spatial audio"
            />
          </div>

          <div className="flex items-center justify-between py-4">
            <div>
              <p className="text-sm font-semibold text-black dark:text-white">Dolby Atmos</p>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Play immersive surround mix when available</p>
            </div>
            <Switch
              checked={settings.dolbyAtmos}
              onChange={(v) => updateSettings({ dolbyAtmos: v })}
              label="Dolby Atmos"
            />
          </div>

          <div className="flex items-center justify-between py-4">
            <div>
              <p className="text-sm font-semibold text-black dark:text-white">Karaoke Vocal Cut</p>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Attenuates central vocal band during playback</p>
            </div>
            <Switch
              checked={settings.karaokeVocalCut}
              onChange={(v) => updateSettings({ karaokeVocalCut: v })}
              label="Karaoke vocal cut"
            />
          </div>

          <div className="flex items-center justify-between py-4">
            <div>
              <p className="text-sm font-semibold text-black dark:text-white">Autoplay</p>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Loop queue continuously when tracks finish</p>
            </div>
            <Switch
              checked={settings.autoplay}
              onChange={(v) => updateSettings({ autoplay: v })}
              label="Autoplay"
            />
          </div>

          <div className="py-4">
            <div className="flex items-center justify-between text-sm">
              <span className="font-semibold text-black dark:text-white">Crossfade</span>
              <span className="font-mono text-xs tabular-nums text-[#6E6E73] dark:text-[#8E8E93]">
                {settings.crossfadeSec}s
              </span>
            </div>
            <input
              type="range"
              min={0}
              max={12}
              value={settings.crossfadeSec}
              onChange={(e) => updateSettings({ crossfadeSec: Number(e.target.value) })}
              className="bc-slider mt-3 w-full"
            />
          </div>

          <button
            type="button"
            onClick={() => navigate({ kind: 'equalizer' })}
            className="flex w-full items-center justify-between py-4 text-left"
          >
            <div>
              <p className="text-sm font-semibold text-black dark:text-white">Equalizer</p>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Dynamic tone pad & 7-band curve</p>
            </div>
            <ChevronRight size={16} className="text-[#6E6E73]" />
          </button>
        </div>
      </section>

      {/* Home Layout Editor (mirrors HomeLayout.kt) */}
      <section className="space-y-2">
        <div className="flex items-center justify-between px-2">
          <h2 className="text-xs font-semibold text-[#6E6E73] dark:text-[#8E8E93]">
            Home Layout
          </h2>
          <button
            type="button"
            onClick={resetHomeSections}
            className="flex items-center gap-1 text-xs font-semibold text-[#FA233B]"
          >
            <RotateCcw size={12} />
            Restore default
          </button>
        </div>
        <div className="divide-y divide-black/[0.06] rounded-3xl border border-black/[0.06] bg-[#F7F7F9] px-5 dark:divide-white/[0.08] dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
          {settings.homeSections.map((section, idx) => (
            <div key={section.key} className="flex items-center justify-between gap-3 py-3">
              <span
                className={`text-sm font-medium ${
                  section.visible
                    ? 'text-black dark:text-white'
                    : 'text-[#6E6E73] line-through dark:text-[#8E8E93]'
                }`}
              >
                {section.title}
              </span>
              <div className="flex items-center gap-1">
                <button
                  type="button"
                  onClick={() => moveHomeSection(idx, -1)}
                  disabled={idx === 0}
                  aria-label="Move up"
                  className="flex h-8 w-8 items-center justify-center rounded-full text-[#6E6E73] hover:bg-black/5 disabled:opacity-30 dark:hover:bg-white/10"
                >
                  <ArrowUp size={14} />
                </button>
                <button
                  type="button"
                  onClick={() => moveHomeSection(idx, 1)}
                  disabled={idx === settings.homeSections.length - 1}
                  aria-label="Move down"
                  className="flex h-8 w-8 items-center justify-center rounded-full text-[#6E6E73] hover:bg-black/5 disabled:opacity-30 dark:hover:bg-white/10"
                >
                  <ArrowDown size={14} />
                </button>
                <button
                  type="button"
                  onClick={() => toggleHomeSection(idx)}
                  aria-label={section.visible ? 'Hide section' : 'Show section'}
                  className={`flex h-8 w-8 items-center justify-center rounded-full ${
                    section.visible ? 'text-[#FA233B]' : 'text-[#6E6E73]'
                  } hover:bg-black/5 dark:hover:bg-white/10`}
                >
                  {section.visible ? <Eye size={15} /> : <EyeOff size={15} />}
                </button>
              </div>
            </div>
          ))}
        </div>
      </section>

      {/* Integrations & Backup */}
      <section className="space-y-2">
        <h2 className="px-2 text-xs font-semibold text-[#6E6E73] dark:text-[#8E8E93]">
          Accounts & Backup
        </h2>
        <div className="divide-y divide-black/[0.06] rounded-3xl border border-black/[0.06] bg-[#F7F7F9] px-5 dark:divide-white/[0.08] dark:border-white/[0.08] dark:bg-[#1C1C1E]/85">
          <div className="flex items-center justify-between py-4">
            <div>
              <p className="text-sm font-semibold text-black dark:text-white">Scrobbling</p>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Last.fm / ListenBrainz local log</p>
            </div>
            <Switch
              checked={settings.scrobblingEnabled}
              onChange={(v) => updateSettings({ scrobblingEnabled: v })}
              label="Scrobbling"
            />
          </div>

          <div className="flex items-center justify-between py-4">
            <div>
              <p className="text-sm font-semibold text-black dark:text-white">Discord Rich Presence</p>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Show listening activity when connected</p>
            </div>
            <Switch
              checked={settings.discordRpcEnabled}
              onChange={(v) => updateSettings({ discordRpcEnabled: v })}
              label="Discord Rich Presence"
            />
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3 py-4">
            <div>
              <p className="text-sm font-semibold text-black dark:text-white">Backup & Restore</p>
              <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                Settings, playlists, EQ, and Replay history as JSON
              </p>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={exportBackupJson}
                className="flex items-center gap-1.5 rounded-xl bg-black px-3.5 py-2 text-xs font-semibold text-white dark:bg-white dark:text-black"
              >
                <Download size={13} />
                Export
              </button>
              <input
                ref={fileRef}
                type="file"
                accept="application/json"
                className="hidden"
                onChange={async (e) => {
                  const file = e.target.files?.[0];
                  if (file) await importBackupJson(file);
                  e.target.value = '';
                }}
              />
              <button
                type="button"
                onClick={() => fileRef.current?.click()}
                className="flex items-center gap-1.5 rounded-xl border border-black/10 px-3.5 py-2 text-xs font-semibold text-black hover:bg-black/5 dark:border-white/10 dark:text-white dark:hover:bg-white/10"
              >
                <Upload size={13} />
                Import
              </button>
            </div>
          </div>
        </div>
      </section>
    </div>
  );
};
