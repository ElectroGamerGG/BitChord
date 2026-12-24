import React from 'react';
import {
  Heart,
  ListMusic,
  Pause,
  Play,
  Quote,
  SkipBack,
  SkipForward,
  SlidersHorizontal,
  Volume2,
} from 'lucide-react';
import { Artwork } from './Artwork';
import { usePlayer } from '../state/PlayerContext';
import { formatDuration } from '../types/models';

export const MiniPlayer: React.FC = () => {
  const {
    currentSong,
    isPlaying,
    positionSec,
    durationSec,
    volume,
    likedIds,
    togglePlay,
    nextTrack,
    prevTrack,
    seek,
    setVolume,
    toggleLike,
    setPlayerOpen,
    navigate,
  } = usePlayer();

  if (!currentSong) return null;

  const pct = durationSec > 0 ? Math.min(100, (positionSec / durationSec) * 100) : 0;
  const liked = likedIds.has(currentSong.videoId);

  return (
    <div className="glass-panel relative overflow-hidden rounded-full px-3 py-2 sm:rounded-2xl sm:px-4 sm:py-2.5">
      {/* Subtle hairline progress bar at top on desktop, bottom on mobile */}
      <div className="pointer-events-none absolute inset-x-0 bottom-0 h-[2px] bg-black/[0.06] dark:bg-white/[0.08]">
        <div
          className="h-full bg-[#FA233B] transition-[width] duration-200 ease-linear"
          style={{ width: `${pct}%` }}
        />
      </div>

      <div className="flex items-center gap-3 sm:gap-4">
        {/* Track Info - opens Now Playing */}
        <button
          type="button"
          onClick={() => setPlayerOpen(true, 'artwork')}
          className="flex min-w-0 flex-1 items-center gap-3 text-left lg:w-[280px] lg:flex-none"
        >
          <Artwork
            src={currentSong.thumbnailUrl}
            alt={currentSong.title}
            accentColor={currentSong.accentColor}
            accentSecondary={currentSong.accentSecondary}
            className="h-10 w-10 sm:h-11 sm:w-11"
            roundedClass="rounded-lg"
            iconSize={18}
          />
          <div className="min-w-0 flex-1">
            <p className="truncate text-sm font-semibold text-black dark:text-white">
              {currentSong.title}
            </p>
            <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
              {currentSong.artist}
              <span className="hidden sm:inline"> · {currentSong.codecLabel}</span>
            </p>
          </div>
        </button>

        {/* Mobile quick controls */}
        <div className="flex items-center gap-1 lg:hidden">
          <button
            type="button"
            onClick={togglePlay}
            aria-label={isPlaying ? 'Pause' : 'Play'}
            className="flex h-10 w-10 items-center justify-center rounded-full text-black transition-transform active:scale-95 dark:text-white"
          >
            {isPlaying ? <Pause size={21} className="fill-current" /> : <Play size={21} className="translate-x-[1px] fill-current" />}
          </button>
          <button
            type="button"
            onClick={nextTrack}
            aria-label="Next track"
            className="flex h-10 w-10 items-center justify-center rounded-full text-black transition-transform active:scale-95 dark:text-white"
          >
            <SkipForward size={19} className="fill-current" />
          </button>
        </div>

        {/* Desktop center transport + scrub bar */}
        <div className="hidden min-w-0 flex-1 flex-col items-center gap-1 lg:flex">
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={prevTrack}
              aria-label="Previous track"
              className="flex h-8 w-8 items-center justify-center rounded-full text-[#6E6E73] transition-colors hover:text-black dark:text-[#8E8E93] dark:hover:text-white"
            >
              <SkipBack size={17} className="fill-current" />
            </button>
            <button
              type="button"
              onClick={togglePlay}
              aria-label={isPlaying ? 'Pause' : 'Play'}
              className="flex h-9 w-9 items-center justify-center rounded-full bg-black text-white transition-transform hover:scale-105 active:scale-95 dark:bg-white dark:text-black"
            >
              {isPlaying ? <Pause size={16} className="fill-current" /> : <Play size={16} className="translate-x-[1px] fill-current" />}
            </button>
            <button
              type="button"
              onClick={nextTrack}
              aria-label="Next track"
              className="flex h-8 w-8 items-center justify-center rounded-full text-[#6E6E73] transition-colors hover:text-black dark:text-[#8E8E93] dark:hover:text-white"
            >
              <SkipForward size={17} className="fill-current" />
            </button>
          </div>
          <div className="flex w-full max-w-md items-center gap-2.5 text-[11px] font-mono tabular-nums text-[#6E6E73] dark:text-[#8E8E93]">
            <span className="w-9 text-right">{formatDuration(positionSec)}</span>
            <input
              type="range"
              min={0}
              max={durationSec}
              step={0.5}
              value={positionSec}
              onChange={(e) => seek(Number(e.target.value))}
              aria-label="Playback progress"
              className="bc-slider h-4 flex-1"
            />
            <span className="w-9">{formatDuration(durationSec)}</span>
          </div>
        </div>

        {/* Desktop right utility controls */}
        <div className="hidden items-center gap-1.5 lg:flex">
          <button
            type="button"
            onClick={() => toggleLike(currentSong.videoId)}
            aria-label={liked ? 'Unlike' : 'Like'}
            className={`flex h-9 w-9 items-center justify-center rounded-full transition-colors ${
              liked
                ? 'text-[#FA233B]'
                : 'text-[#6E6E73] hover:bg-black/5 hover:text-black dark:text-[#8E8E93] dark:hover:bg-white/10 dark:hover:text-white'
            }`}
          >
            <Heart size={16} className={liked ? 'fill-current' : ''} />
          </button>
          <button
            type="button"
            onClick={() => setPlayerOpen(true, 'lyrics')}
            aria-label="Lyrics"
            className="flex h-9 w-9 items-center justify-center rounded-full text-[#6E6E73] hover:bg-black/5 hover:text-black dark:text-[#8E8E93] dark:hover:bg-white/10 dark:hover:text-white"
          >
            <Quote size={16} />
          </button>
          <button
            type="button"
            onClick={() => setPlayerOpen(true, 'queue')}
            aria-label="Queue"
            className="flex h-9 w-9 items-center justify-center rounded-full text-[#6E6E73] hover:bg-black/5 hover:text-black dark:text-[#8E8E93] dark:hover:bg-white/10 dark:hover:text-white"
          >
            <ListMusic size={16} />
          </button>
          <button
            type="button"
            onClick={() => navigate({ kind: 'equalizer' })}
            aria-label="Equalizer"
            className="flex h-9 w-9 items-center justify-center rounded-full text-[#6E6E73] hover:bg-black/5 hover:text-black dark:text-[#8E8E93] dark:hover:bg-white/10 dark:hover:text-white"
          >
            <SlidersHorizontal size={16} />
          </button>
          <div className="ml-1 flex items-center gap-2">
            <Volume2 size={15} className="text-[#6E6E73] dark:text-[#8E8E93]" />
            <input
              type="range"
              min={0}
              max={1}
              step={0.01}
              value={volume}
              onChange={(e) => setVolume(Number(e.target.value))}
              aria-label="Volume"
              className="bc-slider w-20"
            />
          </div>
        </div>
      </div>
    </div>
  );
};
