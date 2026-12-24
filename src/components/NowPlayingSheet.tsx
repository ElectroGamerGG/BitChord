import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowDown,
  ArrowUp,
  ChevronDown,
  Download,
  Heart,
  Info,
  ListMusic,
  MicOff,
  Moon,
  Pause,
  Play,
  Quote,
  Repeat,
  Repeat1,
  Share2,
  Shuffle,
  SkipBack,
  SkipForward,
  SlidersHorizontal,
  Trash2,
  Volume2,
  X,
} from 'lucide-react';
import { audioEngine } from '../audio/audioEngine';
import { Artwork } from './Artwork';
import { usePlayer } from '../state/PlayerContext';
import { formatDuration } from '../types/models';

export const NowPlayingSheet: React.FC = () => {
  const {
    playerOpen,
    playerPanel,
    setPlayerOpen,
    setPlayerPanel,
    currentSong,
    queue,
    queueIndex,
    isPlaying,
    positionSec,
    durationSec,
    shuffle,
    repeat,
    volume,
    sleepTimerSec,
    likedIds,
    downloadedIds,
    equalizer,
    settings,
    togglePlay,
    nextTrack,
    prevTrack,
    seek,
    toggleShuffle,
    cycleRepeat,
    setVolume,
    setSleepTimer,
    toggleLike,
    toggleDownload,
    updateSettings,
    playQueueIndex,
    removeFromQueue,
    moveQueueItem,
    clearUpcomingQueue,
    navigate,
    showNotice,
  } = usePlayer();

  const [bars, setBars] = useState<number[]>(() => new Array<number>(20).fill(0.14));
  const [showPipeline, setShowPipeline] = useState(false);
  const [showSleepMenu, setShowSleepMenu] = useState(false);
  const [shareText, setShareText] = useState<string | null>(null);
  const barsRef = useRef<number[]>(new Array<number>(20).fill(0.14));

  useEffect(() => {
    if (!playerOpen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setPlayerOpen(false);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [playerOpen, setPlayerOpen]);

  // Live Web Audio visualizer bars
  useEffect(() => {
    if (!playerOpen) return;
    let raf = 0;
    const tick = () => {
      audioEngine.getFrequencyBars(barsRef.current);
      setBars([...barsRef.current]);
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  }, [playerOpen]);

  const activeLyricIndex = useMemo(() => {
    if (!currentSong) return 0;
    const posMs = positionSec * 1000 + settings.lyricsOffsetMs;
    let idx = 0;
    for (let i = 0; i < currentSong.lyrics.length; i++) {
      if (currentSong.lyrics[i].timeMs <= posMs) idx = i;
      else break;
    }
    return idx;
  }, [currentSong, positionSec, settings.lyricsOffsetMs]);

  if (!playerOpen || !currentSong) return null;

  const liked = likedIds.has(currentSong.videoId);
  const downloaded = downloadedIds.has(currentSong.videoId);

  const handleShareLyric = (text: string) => {
    setShareText(text);
    void navigator.clipboard?.writeText(`“${text}” — ${currentSong.title}, ${currentSong.artist}`);
    showNotice('Lyric quote copied');
  };

  return (
    <div className="fixed inset-0 z-50 flex flex-col overflow-hidden bg-[#0D0D0F] text-white animate-sheet-up">
      {/* Dynamic Artwork Mesh Background */}
      <div
        className="pointer-events-none absolute inset-0 opacity-75 transition-all duration-700"
        style={{
          background: `radial-gradient(circle at 22% 24%, ${currentSong.accentColor}66 0%, transparent 55%), radial-gradient(circle at 78% 76%, ${currentSong.accentSecondary}BB 0%, transparent 58%), linear-gradient(180deg, #09090B 0%, #050507 100%)`,
        }}
      />
      <div className="pointer-events-none absolute inset-0 backdrop-blur-[72px]" />

      {/* Top Bar */}
      <div className="relative z-10 flex items-center justify-between px-5 py-4 sm:px-8">
        <button
          type="button"
          onClick={() => setPlayerOpen(false)}
          aria-label="Close Now Playing"
          className="flex h-10 w-10 items-center justify-center rounded-full bg-white/10 text-white transition-colors hover:bg-white/20"
        >
          <ChevronDown size={22} />
        </button>

        <div className="text-center">
          <p className="text-[11px] font-medium text-white/60">
            {currentSong.playbackSource ?? 'Playing from Library'}
          </p>
          <p className="text-xs font-semibold text-white/90">
            {currentSong.codecLabel} · {(currentSong.sampleRateHz / 1000).toFixed(currentSong.sampleRateHz % 1000 === 0 ? 0 : 1)} kHz / {currentSong.bitDepth}-bit
          </p>
        </div>

        <button
          type="button"
          onClick={() => setShowPipeline((v) => !v)}
          aria-label="Audio pipeline info"
          className={`flex h-10 w-10 items-center justify-center rounded-full transition-colors ${
            showPipeline ? 'bg-white text-black' : 'bg-white/10 text-white hover:bg-white/20'
          }`}
        >
          <Info size={18} />
        </button>
      </div>

      {/* Main Content */}
      <div className="relative z-10 mx-auto grid w-full max-w-6xl flex-1 grid-cols-1 gap-8 overflow-y-auto px-5 pb-8 pt-2 lg:grid-cols-12 lg:items-center lg:gap-12 lg:overflow-hidden lg:px-10">
        {/* Left: Sleeve + Controls */}
        <div
          className={`flex flex-col items-center lg:col-span-5 ${
            playerPanel !== 'artwork' ? 'hidden lg:flex' : 'flex'
          }`}
        >
          <div className="w-full max-w-[360px]">
            <div
              className={`aspect-square w-full overflow-hidden rounded-3xl shadow-[0_28px_64px_rgba(0,0,0,0.55)] transition-transform duration-500 ${
                isPlaying ? 'scale-100' : 'scale-[0.94]'
              }`}
            >
              <Artwork
                src={currentSong.thumbnailUrl}
                alt={currentSong.title}
                accentColor={currentSong.accentColor}
                accentSecondary={currentSong.accentSecondary}
                className="h-full w-full"
                roundedClass="rounded-3xl"
                iconSize={64}
              />
            </div>

            {/* Subtle real-time frequency bars */}
            <div className="mt-5 flex h-7 items-end justify-center gap-1" aria-hidden="true">
              {bars.map((val, idx) => (
                <span
                  key={idx}
                  className="w-1 rounded-full bg-white/60 transition-[transform] duration-75"
                  style={{
                    height: '100%',
                    transform: `scaleY(${Math.max(0.12, val)})`,
                    transformOrigin: 'bottom',
                  }}
                />
              ))}
            </div>

            {/* Track Meta */}
            <div className="mt-5 flex items-start justify-between gap-4">
              <div className="min-w-0">
                <h2 className="truncate font-display text-2xl font-bold tracking-tight text-white">
                  {currentSong.title}
                </h2>
                <p className="mt-0.5 truncate text-base text-white/70">
                  {currentSong.artist}
                  {currentSong.albumName ? ` — ${currentSong.albumName}` : ''}
                </p>
              </div>
              <div className="flex shrink-0 items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => toggleLike(currentSong.videoId)}
                  aria-label={liked ? 'Unlike' : 'Like'}
                  className={`flex h-10 w-10 items-center justify-center rounded-full bg-white/10 transition-colors hover:bg-white/20 ${
                    liked ? 'text-[#FA233B]' : 'text-white'
                  }`}
                >
                  <Heart size={18} className={liked ? 'fill-current' : ''} />
                </button>
                <button
                  type="button"
                  onClick={() => toggleDownload(currentSong.videoId)}
                  aria-label={downloaded ? 'Remove offline copy' : 'Save offline'}
                  className={`flex h-10 w-10 items-center justify-center rounded-full bg-white/10 transition-colors hover:bg-white/20 ${
                    downloaded ? 'text-[#FA233B]' : 'text-white'
                  }`}
                >
                  <Download size={17} />
                </button>
              </div>
            </div>

            {/* Progress Scrubber */}
            <div className="mt-5 space-y-1.5">
              <input
                type="range"
                min={0}
                max={durationSec}
                step={0.5}
                value={positionSec}
                onChange={(e) => seek(Number(e.target.value))}
                aria-label="Seek position"
                className="bc-slider bc-slider-light w-full"
              />
              <div className="flex items-center justify-between font-mono text-xs tabular-nums text-white/60">
                <span>{formatDuration(positionSec)}</span>
                <span>-{formatDuration(Math.max(0, durationSec - positionSec))}</span>
              </div>
            </div>

            {/* Transport */}
            <div className="mt-5 flex items-center justify-between">
              <button
                type="button"
                onClick={toggleShuffle}
                aria-label="Toggle shuffle"
                className={`flex h-10 w-10 items-center justify-center rounded-full transition-colors ${
                  shuffle ? 'bg-white/20 text-[#FA233B]' : 'text-white/70 hover:text-white'
                }`}
              >
                <Shuffle size={18} />
              </button>
              <button
                type="button"
                onClick={prevTrack}
                aria-label="Previous"
                className="flex h-12 w-12 items-center justify-center rounded-full text-white transition-transform hover:scale-105 active:scale-95"
              >
                <SkipBack size={26} className="fill-current" />
              </button>
              <button
                type="button"
                onClick={togglePlay}
                aria-label={isPlaying ? 'Pause' : 'Play'}
                className="flex h-16 w-16 items-center justify-center rounded-full bg-white text-black shadow-lg transition-transform hover:scale-105 active:scale-95"
              >
                {isPlaying ? (
                  <Pause size={28} className="fill-current" />
                ) : (
                  <Play size={28} className="translate-x-[2px] fill-current" />
                )}
              </button>
              <button
                type="button"
                onClick={nextTrack}
                aria-label="Next"
                className="flex h-12 w-12 items-center justify-center rounded-full text-white transition-transform hover:scale-105 active:scale-95"
              >
                <SkipForward size={26} className="fill-current" />
              </button>
              <button
                type="button"
                onClick={cycleRepeat}
                aria-label="Cycle repeat"
                className={`flex h-10 w-10 items-center justify-center rounded-full transition-colors ${
                  repeat !== 'OFF' ? 'bg-white/20 text-[#FA233B]' : 'text-white/70 hover:text-white'
                }`}
              >
                {repeat === 'ONE' ? <Repeat1 size={18} /> : <Repeat size={18} />}
              </button>
            </div>

            {/* Volume + Quick Audio Flags */}
            <div className="mt-6 flex items-center gap-3">
              <Volume2 size={16} className="shrink-0 text-white/60" />
              <input
                type="range"
                min={0}
                max={1}
                step={0.01}
                value={volume}
                onChange={(e) => setVolume(Number(e.target.value))}
                aria-label="Volume"
                className="bc-slider bc-slider-light flex-1"
              />
            </div>

            <div className="mt-5 flex items-center justify-between gap-2 text-xs">
              <button
                type="button"
                onClick={() => updateSettings({ karaokeVocalCut: !settings.karaokeVocalCut })}
                className={`flex items-center gap-1.5 rounded-full px-3 py-1.5 font-medium transition-colors ${
                  settings.karaokeVocalCut ? 'bg-white text-black' : 'bg-white/10 text-white/80 hover:bg-white/20'
                }`}
              >
                <MicOff size={13} />
                Vocal Cut
              </button>

              <div className="relative">
                <button
                  type="button"
                  onClick={() => setShowSleepMenu((v) => !v)}
                  className={`flex items-center gap-1.5 rounded-full px-3 py-1.5 font-medium transition-colors ${
                    sleepTimerSec !== null ? 'bg-white text-black' : 'bg-white/10 text-white/80 hover:bg-white/20'
                  }`}
                >
                  <Moon size={13} />
                  {sleepTimerSec !== null ? `${Math.ceil(sleepTimerSec / 60)}m` : 'Sleep'}
                </button>
                {showSleepMenu && (
                  <div className="absolute bottom-10 right-0 z-30 w-36 rounded-2xl border border-white/15 bg-[#1C1C1E]/95 p-1.5 backdrop-blur-xl">
                    {[15, 30, 45, 60].map((m) => (
                      <button
                        key={m}
                        type="button"
                        onClick={() => {
                          setSleepTimer(m);
                          setShowSleepMenu(false);
                        }}
                        className="block w-full rounded-xl px-3 py-1.5 text-left text-xs text-white hover:bg-white/10"
                      >
                        {m} minutes
                      </button>
                    ))}
                    {sleepTimerSec !== null && (
                      <button
                        type="button"
                        onClick={() => {
                          setSleepTimer(null);
                          setShowSleepMenu(false);
                        }}
                        className="block w-full rounded-xl px-3 py-1.5 text-left text-xs text-[#FA233B] hover:bg-white/10"
                      >
                        Turn off
                      </button>
                    )}
                  </div>
                )}
              </div>

              <button
                type="button"
                onClick={() => {
                  setPlayerOpen(false);
                  navigate({ kind: 'equalizer' });
                }}
                className="flex items-center gap-1.5 rounded-full bg-white/10 px-3 py-1.5 font-medium text-white/80 hover:bg-white/20"
              >
                <SlidersHorizontal size={13} />
                EQ
              </button>
            </div>
          </div>
        </div>

        {/* Right: Lyrics / Queue */}
        <div
          className={`flex h-full min-h-[340px] flex-col overflow-hidden rounded-3xl border border-white/10 bg-black/25 backdrop-blur-xl lg:col-span-7 lg:max-h-[76vh] ${
            playerPanel === 'artwork' ? 'hidden lg:flex' : 'flex'
          }`}
        >
          <div className="flex items-center justify-between border-b border-white/10 px-5 py-3">
            <div className="flex items-center gap-1 rounded-xl bg-white/10 p-1">
              <button
                type="button"
                onClick={() => setPlayerPanel('lyrics')}
                className={`flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition-colors ${
                  playerPanel === 'lyrics' || playerPanel === 'artwork'
                    ? 'bg-white text-black'
                    : 'text-white/70 hover:text-white'
                }`}
              >
                <Quote size={13} />
                Lyrics
              </button>
              <button
                type="button"
                onClick={() => setPlayerPanel('queue')}
                className={`flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition-colors ${
                  playerPanel === 'queue' ? 'bg-white text-black' : 'text-white/70 hover:text-white'
                }`}
              >
                <ListMusic size={13} />
                Queue
              </button>
            </div>

            {playerPanel !== 'queue' ? (
              <div className="flex items-center gap-2 text-xs">
                <button
                  type="button"
                  onClick={() =>
                    updateSettings({ showLyricsTranslation: !settings.showLyricsTranslation })
                  }
                  className={`rounded-lg px-2.5 py-1 transition-colors ${
                    settings.showLyricsTranslation
                      ? 'bg-white/25 text-white'
                      : 'text-white/60 hover:text-white'
                  }`}
                >
                  Translate
                </button>
                <div className="hidden items-center gap-1 font-mono text-[11px] text-white/60 sm:flex">
                  <button
                    type="button"
                    onClick={() =>
                      updateSettings({ lyricsOffsetMs: settings.lyricsOffsetMs - 500 })
                    }
                    className="rounded px-1.5 py-0.5 hover:bg-white/10"
                  >
                    -0.5s
                  </button>
                  <span className="tabular-nums">
                    {(settings.lyricsOffsetMs / 1000).toFixed(1)}s
                  </span>
                  <button
                    type="button"
                    onClick={() =>
                      updateSettings({ lyricsOffsetMs: settings.lyricsOffsetMs + 500 })
                    }
                    className="rounded px-1.5 py-0.5 hover:bg-white/10"
                  >
                    +0.5s
                  </button>
                </div>
              </div>
            ) : (
              <button
                type="button"
                onClick={clearUpcomingQueue}
                className="text-xs font-medium text-white/60 hover:text-white"
              >
                Clear upcoming
              </button>
            )}
          </div>

          {/* Panel body */}
          {playerPanel === 'queue' ? (
            <div className="flex-1 overflow-y-auto p-3 space-y-1">
              {queue.map((item, idx) => {
                const isCurrent = idx === queueIndex;
                return (
                  <div
                    key={`${item.queueEntryId ?? item.videoId}-${idx}`}
                    className={`flex items-center gap-3 rounded-xl px-3 py-2 ${
                      isCurrent ? 'bg-white/15' : 'hover:bg-white/10'
                    }`}
                  >
                    <button
                      type="button"
                      onClick={() => playQueueIndex(idx)}
                      className="flex min-w-0 flex-1 items-center gap-3 text-left"
                    >
                      <Artwork
                        src={item.thumbnailUrl}
                        alt={item.title}
                        accentColor={item.accentColor}
                        accentSecondary={item.accentSecondary}
                        className="h-10 w-10"
                        roundedClass="rounded-lg"
                      />
                      <div className="min-w-0 flex-1">
                        <p className={`truncate text-sm font-semibold ${isCurrent ? 'text-[#FB5C74]' : 'text-white'}`}>
                          {item.title}
                        </p>
                        <p className="truncate text-xs text-white/60">
                          {item.artist}
                          {item.queueTier === 'USER_QUEUE' ? ' · Next in queue' : ''}
                        </p>
                      </div>
                    </button>
                    <div className="flex items-center gap-0.5">
                      <button
                        type="button"
                        onClick={() => moveQueueItem(idx, idx - 1)}
                        disabled={idx === 0}
                        aria-label="Move up"
                        className="flex h-7 w-7 items-center justify-center rounded-full text-white/60 hover:bg-white/10 hover:text-white disabled:opacity-25"
                      >
                        <ArrowUp size={13} />
                      </button>
                      <button
                        type="button"
                        onClick={() => moveQueueItem(idx, idx + 1)}
                        disabled={idx === queue.length - 1}
                        aria-label="Move down"
                        className="flex h-7 w-7 items-center justify-center rounded-full text-white/60 hover:bg-white/10 hover:text-white disabled:opacity-25"
                      >
                        <ArrowDown size={13} />
                      </button>
                      <button
                        type="button"
                        onClick={() => removeFromQueue(idx)}
                        aria-label="Remove from queue"
                        className="flex h-7 w-7 items-center justify-center rounded-full text-white/60 hover:bg-white/10 hover:text-[#FB5C74]"
                      >
                        <Trash2 size={13} />
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          ) : (
            <div className="flex-1 overflow-y-auto px-6 py-8 space-y-5">
              {currentSong.lyrics.map((line, idx) => {
                const isActive = idx === activeLyricIndex;
                return (
                  <div key={`${line.timeMs}-${idx}`} className="group flex items-start justify-between gap-3">
                    <button
                      type="button"
                      onClick={() => seek(line.timeMs / 1000)}
                      className={`text-left transition-all duration-200 ${
                        isActive
                          ? 'scale-[1.01] text-2xl font-bold text-white sm:text-3xl'
                          : 'text-xl font-semibold text-white/40 hover:text-white/75 sm:text-2xl'
                      }`}
                    >
                      <span>{line.text}</span>
                      {settings.showLyricsTranslation && line.translation && (
                        <span className="mt-1 block text-sm font-normal text-white/65">
                          {line.translation}
                        </span>
                      )}
                    </button>
                    <button
                      type="button"
                      onClick={() => handleShareLyric(line.text)}
                      aria-label="Copy lyric line"
                      className="mt-1 flex h-8 w-8 shrink-0 items-center justify-center rounded-full text-white/50 opacity-0 transition-opacity hover:bg-white/10 hover:text-white group-hover:opacity-100"
                    >
                      <Share2 size={14} />
                    </button>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </div>

      {/* Mobile bottom switcher between Sleeve / Lyrics / Queue */}
      <div className="relative z-10 flex items-center justify-center gap-2 pb-6 lg:hidden">
        {(['artwork', 'lyrics', 'queue'] as const).map((tab) => (
          <button
            key={tab}
            type="button"
            onClick={() => setPlayerPanel(tab)}
            className={`rounded-full px-4 py-1.5 text-xs font-semibold capitalize transition-colors ${
              playerPanel === tab ? 'bg-white text-black' : 'bg-white/10 text-white/75'
            }`}
          >
            {tab}
          </button>
        ))}
      </div>

      {/* Audio Pipeline Overlay */}
      {showPipeline && (
        <div className="absolute right-6 top-16 z-40 w-80 rounded-2xl border border-white/15 bg-[#111114]/95 p-5 text-sm shadow-2xl backdrop-blur-xl animate-sheet-up">
          <div className="mb-3 flex items-center justify-between">
            <h3 className="font-display font-bold text-white">Audio Pipeline</h3>
            <button
              type="button"
              onClick={() => setShowPipeline(false)}
              className="rounded-full p-1 text-white/60 hover:text-white"
            >
              <X size={16} />
            </button>
          </div>
          <dl className="space-y-2.5 text-xs">
            <div className="flex justify-between">
              <dt className="text-white/60">Source codec</dt>
              <dd className="font-mono text-white">{currentSong.codecLabel}</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-white/60">Sample rate</dt>
              <dd className="font-mono tabular-nums text-white">{currentSong.sampleRateHz} Hz</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-white/60">Bit depth</dt>
              <dd className="font-mono tabular-nums text-white">{currentSong.bitDepth}-bit PCM</dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-white/60">10-Slot EQ</dt>
              <dd className="font-mono text-white">
                {equalizer.enabled ? `${equalizer.mode} (${equalizer.preset})` : 'Bypassed'}
              </dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-white/60">Spatial / Atmos</dt>
              <dd className="font-mono text-white">
                {settings.spatialAudio || settings.dolbyAtmos ? 'Active' : 'Stereo'}
              </dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-white/60">Vocal cut</dt>
              <dd className="font-mono text-white">
                {settings.karaokeVocalCut ? 'On (-9.5 dB)' : 'Off'}
              </dd>
            </div>
            <div className="flex justify-between">
              <dt className="text-white/60">Peak limiter</dt>
              <dd className="font-mono text-white">-1.5 dBFS ceiling</dd>
            </div>
          </dl>
        </div>
      )}

      {/* Share lyric card preview */}
      {shareText && (
        <div className="absolute inset-0 z-50 flex items-center justify-center bg-black/70 p-6 backdrop-blur-sm">
          <div
            className="w-full max-w-sm rounded-3xl border border-white/15 p-6 text-white shadow-2xl"
            style={{
              background: `linear-gradient(145deg, ${currentSong.accentColor}, ${currentSong.accentSecondary})`,
            }}
          >
            <p className="font-display text-xl font-bold leading-snug">“{shareText}”</p>
            <div className="mt-6 flex items-center gap-3">
              <Artwork
                src={currentSong.thumbnailUrl}
                alt={currentSong.title}
                className="h-11 w-11"
                roundedClass="rounded-lg"
              />
              <div className="min-w-0 flex-1">
                <p className="truncate text-sm font-semibold">{currentSong.title}</p>
                <p className="truncate text-xs text-white/80">{currentSong.artist}</p>
              </div>
            </div>
            <button
              type="button"
              onClick={() => setShareText(null)}
              className="mt-6 w-full rounded-xl bg-black/35 py-2.5 text-xs font-semibold text-white hover:bg-black/50"
            >
              Done
            </button>
          </div>
        </div>
      )}
    </div>
  );
};
