import React, { useMemo, useState } from 'react';
import { ArrowLeft, Share2, Play } from 'lucide-react';
import { Artwork } from '../components/Artwork';
import { buildReplaySummary } from '../data/replayStats';
import { usePlayer } from '../state/PlayerContext';
import type { ReplayPeriod } from '../types/models';

const PERIODS: { id: ReplayPeriod; label: string }[] = [
  { id: 'THIS_WEEK', label: 'This Week' },
  { id: 'THIS_MONTH', label: 'This Month' },
  { id: 'ALL_TIME', label: 'All Time' },
];

export const ReplayView: React.FC = () => {
  const { history, songMap, allSongs, playSong, navigate, goBack, showNotice } = usePlayer();
  const [period, setPeriod] = useState<ReplayPeriod>('ALL_TIME');
  const [showPoster, setShowPoster] = useState(false);

  const summary = useMemo(
    () => buildReplaySummary(history, period, songMap),
    [history, period, songMap],
  );

  return (
    <div className="space-y-8 pb-10">
      <button
        type="button"
        onClick={goBack}
        className="flex items-center gap-1.5 text-sm font-medium text-[#6E6E73] hover:text-black dark:text-[#8E8E93] dark:hover:text-white"
      >
        <ArrowLeft size={16} />
        Back
      </button>

      <div className="flex flex-col justify-between gap-4 sm:flex-row sm:items-end">
        <div>
          <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white sm:text-4xl">
            Replay
          </h1>
          <p className="mt-1 text-sm text-[#6E6E73] dark:text-[#8E8E93]">
            Your top songs, artists, albums, and genres
          </p>
        </div>
        <button
          type="button"
          onClick={() => setShowPoster(true)}
          className="flex items-center gap-2 self-start rounded-full bg-[#FA233B] px-4 py-2 text-xs font-semibold text-white hover:opacity-90 sm:self-auto"
        >
          <Share2 size={14} />
          Share Poster
        </button>
      </div>

      {/* Period segmented selector */}
      <div className="flex w-fit items-center gap-1 rounded-xl bg-black/[0.05] p-1 dark:bg-white/[0.08]">
        {PERIODS.map((p) => (
          <button
            key={p.id}
            type="button"
            onClick={() => setPeriod(p.id)}
            className={`whitespace-nowrap rounded-lg px-4 py-1.5 text-xs font-semibold transition-colors ${
              period === p.id
                ? 'bg-white text-black shadow-sm dark:bg-[#2C2C2E] dark:text-white'
                : 'text-[#6E6E73] hover:text-black dark:text-[#8E8E93] dark:hover:text-white'
            }`}
          >
            {p.label}
          </button>
        ))}
      </div>

      {/* Summary metrics */}
      <div className="grid grid-cols-2 gap-4 lg:grid-cols-4">
        <div className="rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-5 dark:border-white/[0.08] dark:bg-[#1C1C1E]/80">
          <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Minutes listened</p>
          <p className="mt-2 font-display text-3xl font-extrabold tabular-nums text-black dark:text-white">
            {summary.totalMinutes}
          </p>
        </div>
        <div className="rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-5 dark:border-white/[0.08] dark:bg-[#1C1C1E]/80">
          <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Total plays</p>
          <p className="mt-2 font-display text-3xl font-extrabold tabular-nums text-black dark:text-white">
            {summary.totalPlays}
          </p>
        </div>
        <div className="rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-5 dark:border-white/[0.08] dark:bg-[#1C1C1E]/80">
          <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Artists heard</p>
          <p className="mt-2 font-display text-3xl font-extrabold tabular-nums text-black dark:text-white">
            {summary.uniqueArtists}
          </p>
        </div>
        <div className="rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-5 dark:border-white/[0.08] dark:bg-[#1C1C1E]/80">
          <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93]">Unique tracks</p>
          <p className="mt-2 font-display text-3xl font-extrabold tabular-nums text-black dark:text-white">
            {summary.uniqueSongs}
          </p>
        </div>
      </div>

      {/* Top Songs & Artists */}
      <div className="grid grid-cols-1 gap-8 lg:grid-cols-2">
        <section className="space-y-3">
          <h2 className="text-xl font-bold text-black dark:text-white">Top Songs</h2>
          <div className="space-y-2">
            {summary.topSongs.map((item, idx) => (
              <button
                key={item.song.videoId}
                type="button"
                onClick={() => playSong(item.song, allSongs, 'Replay')}
                className="group flex w-full items-center gap-3 rounded-2xl border border-black/[0.05] bg-[#F7F7F9] p-2.5 text-left hover:bg-black/[0.04] dark:border-white/[0.07] dark:bg-[#1C1C1E]/75 dark:hover:bg-white/[0.08]"
              >
                <span className="w-6 text-center font-mono text-xs font-semibold tabular-nums text-[#FA233B]">
                  {idx + 1}
                </span>
                <Artwork
                  src={item.song.thumbnailUrl}
                  alt={item.song.title}
                  accentColor={item.song.accentColor}
                  accentSecondary={item.song.accentSecondary}
                  className="h-12 w-12"
                  roundedClass="rounded-xl"
                />
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-semibold text-black dark:text-white">
                    {item.song.title}
                  </p>
                  <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                    {item.song.artist}
                  </p>
                </div>
                <span className="pr-2 font-mono text-xs tabular-nums text-[#6E6E73] dark:text-[#8E8E93]">
                  {item.plays} plays
                </span>
                <Play size={14} className="mr-1 hidden fill-current text-black dark:text-white group-hover:block" />
              </button>
            ))}
          </div>
        </section>

        <section className="space-y-3">
          <h2 className="text-xl font-bold text-black dark:text-white">Top Artists</h2>
          <div className="space-y-2">
            {summary.topArtists.map((artist, idx) => (
              <button
                key={artist.name}
                type="button"
                onClick={() =>
                  artist.browseId && navigate({ kind: 'detail', browseId: artist.browseId })
                }
                className="flex w-full items-center gap-3 rounded-2xl border border-black/[0.05] bg-[#F7F7F9] p-2.5 text-left hover:bg-black/[0.04] dark:border-white/[0.07] dark:bg-[#1C1C1E]/75 dark:hover:bg-white/[0.08]"
              >
                <span className="w-6 text-center font-mono text-xs font-semibold tabular-nums text-[#FA233B]">
                  {idx + 1}
                </span>
                <Artwork
                  src={artist.thumbnailUrl}
                  alt={artist.name}
                  accentColor={artist.accentColor}
                  className="h-12 w-12"
                  roundedClass="rounded-full"
                />
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-semibold text-black dark:text-white">
                    {artist.name}
                  </p>
                  <p className="text-xs text-[#6E6E73] dark:text-[#8E8E93] tabular-nums">
                    {artist.minutes} min
                  </p>
                </div>
                <span className="pr-2 font-mono text-xs tabular-nums text-[#6E6E73] dark:text-[#8E8E93]">
                  {artist.plays} plays
                </span>
              </button>
            ))}
          </div>
        </section>
      </div>

      {/* Genres */}
      {summary.topGenres.length > 0 && (
        <section className="space-y-3">
          <h2 className="text-xl font-bold text-black dark:text-white">Top Genres</h2>
          <div className="space-y-3 rounded-3xl border border-black/[0.06] bg-[#F7F7F9] p-6 dark:border-white/[0.08] dark:bg-[#1C1C1E]/80">
            {summary.topGenres.map((g) => (
              <div key={g.genre} className="space-y-1.5">
                <div className="flex justify-between text-xs">
                  <span className="font-semibold text-black dark:text-white">{g.genre}</span>
                  <span className="font-mono tabular-nums text-[#6E6E73] dark:text-[#8E8E93]">
                    {g.sharePct}% · {g.plays} plays
                  </span>
                </div>
                <div className="h-2 overflow-hidden rounded-full bg-black/[0.08] dark:bg-white/10">
                  <div
                    className="h-full rounded-full bg-[#FA233B]"
                    style={{ width: `${Math.max(4, g.sharePct)}%` }}
                  />
                </div>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Share Poster Modal */}
      {showPoster && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-6 backdrop-blur-sm">
          <div className="w-full max-w-sm rounded-3xl bg-gradient-to-br from-[#FA233B] via-[#A91732] to-[#111113] p-7 text-white shadow-2xl">
            <p className="text-xs font-medium text-white/75">
              BitChord Replay · {PERIODS.find((p) => p.id === period)?.label}
            </p>
            <h3 className="mt-2 font-display text-4xl font-extrabold tabular-nums">
              {summary.totalMinutes} min
            </h3>
            <p className="mt-1 text-sm text-white/80">
              Top Artist: <span className="font-semibold text-white">{summary.topArtists[0]?.name ?? '—'}</span>
            </p>
            <div className="mt-5 space-y-2 border-t border-white/15 pt-4 text-xs">
              {summary.topSongs.slice(0, 3).map((s, idx) => (
                <div key={s.song.videoId} className="flex justify-between gap-2">
                  <span className="truncate">
                    {idx + 1}. {s.song.title}
                  </span>
                  <span className="font-mono tabular-nums text-white/75">{s.plays}×</span>
                </div>
              ))}
            </div>
            <div className="mt-6 flex gap-2">
              <button
                type="button"
                onClick={() => {
                  void navigator.clipboard?.writeText(
                    `My BitChord Replay: ${summary.totalMinutes} min · Top Artist: ${summary.topArtists[0]?.name ?? '—'}`,
                  );
                  showNotice('Replay summary copied');
                }}
                className="flex-1 rounded-xl bg-white py-2.5 text-xs font-semibold text-black"
              >
                Copy Summary
              </button>
              <button
                type="button"
                onClick={() => setShowPoster(false)}
                className="rounded-xl bg-black/35 px-4 py-2.5 text-xs font-semibold text-white"
              >
                Close
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
