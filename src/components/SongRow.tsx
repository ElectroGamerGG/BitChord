import React, { useState } from 'react';
import { Heart, ListPlus, MoreHorizontal, Play, Download, Check, ArrowRightFromLine } from 'lucide-react';
import { Artwork } from './Artwork';
import { usePlayer } from '../state/PlayerContext';
import type { Song } from '../types/models';

interface SongRowProps {
  song: Song;
  index?: number;
  showIndex?: boolean;
  onPlay: () => void;
  trailingExtra?: React.ReactNode;
}

export const SongRow: React.FC<SongRowProps> = ({
  song,
  index,
  showIndex = false,
  onPlay,
  trailingExtra,
}) => {
  const {
    currentSong,
    isPlaying,
    likedIds,
    downloadedIds,
    toggleLike,
    toggleDownload,
    playNext,
    addToQueue,
    playlists,
    addSongToPlaylist,
  } = usePlayer();

  const [menuOpen, setMenuOpen] = useState(false);
  const isCurrent = currentSong?.videoId === song.videoId;
  const liked = likedIds.has(song.videoId);
  const downloaded = downloadedIds.has(song.videoId);

  return (
    <div
      className={`group relative flex items-center gap-3 rounded-xl px-2.5 py-2 transition-colors ${
        isCurrent
          ? 'bg-[#FA233B]/10 dark:bg-[#FA233B]/15'
          : 'hover:bg-black/[0.04] dark:hover:bg-white/[0.06]'
      }`}
    >
      <button
        type="button"
        onClick={onPlay}
        className="flex min-w-0 flex-1 items-center gap-3 text-left"
      >
        {showIndex && (
          <div className="flex w-6 shrink-0 items-center justify-center text-xs tabular-nums text-[#6E6E73] dark:text-[#8E8E93]">
            {isCurrent && isPlaying ? (
              <div className="flex h-3.5 items-end gap-[2px]">
                <span className="h-3.5 w-[2.5px] rounded-full bg-[#FA233B] animate-eq-1" />
                <span className="h-3.5 w-[2.5px] rounded-full bg-[#FA233B] animate-eq-2" />
                <span className="h-3.5 w-[2.5px] rounded-full bg-[#FA233B] animate-eq-3" />
              </div>
            ) : (
              <>
                <span className="group-hover:hidden">{(index ?? 0) + 1}</span>
                <Play size={13} className="hidden fill-current text-black dark:text-white group-hover:block" />
              </>
            )}
          </div>
        )}

        <div className="relative shrink-0">
          <Artwork
            src={song.thumbnailUrl}
            alt={song.title}
            accentColor={song.accentColor}
            accentSecondary={song.accentSecondary}
            className="h-11 w-11"
            roundedClass="rounded-lg"
            iconSize={18}
          />
          {!showIndex && isCurrent && isPlaying && (
            <div className="absolute inset-0 flex items-center justify-center rounded-lg bg-black/45">
              <div className="flex h-3.5 items-end gap-[2px]">
                <span className="h-3.5 w-[2.5px] rounded-full bg-white animate-eq-1" />
                <span className="h-3.5 w-[2.5px] rounded-full bg-white animate-eq-2" />
                <span className="h-3.5 w-[2.5px] rounded-full bg-white animate-eq-3" />
              </div>
            </div>
          )}
        </div>

        <div className="min-w-0 flex-1">
          <p
            className={`truncate text-sm font-medium ${
              isCurrent ? 'text-[#FA233B]' : 'text-black dark:text-white'
            }`}
          >
            {song.title}
          </p>
          <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
            {song.artist}
            {song.albumName ? ` · ${song.albumName}` : ''}
            {song.sourceQuality === 'LOSSLESS' ? ` · ${song.sourceHiRes ? 'Hi-Res' : 'Lossless'}` : ''}
          </p>
        </div>
      </button>

      <div className="flex shrink-0 items-center gap-1">
        {trailingExtra}
        <button
          type="button"
          onClick={() => toggleLike(song.videoId)}
          aria-label={liked ? 'Unlike song' : 'Like song'}
          className={`flex h-9 w-9 items-center justify-center rounded-full transition-colors ${
            liked
              ? 'text-[#FA233B]'
              : 'text-[#6E6E73] opacity-70 hover:bg-black/5 hover:opacity-100 dark:text-[#8E8E93] dark:hover:bg-white/10'
          }`}
        >
          <Heart size={16} className={liked ? 'fill-current' : ''} />
        </button>

        <span className="hidden w-10 text-right font-mono text-xs tabular-nums text-[#6E6E73] dark:text-[#8E8E93] sm:inline">
          {song.durationText}
        </span>

        <div className="relative">
          <button
            type="button"
            onClick={() => setMenuOpen((prev) => !prev)}
            aria-label="More actions"
            className="flex h-9 w-9 items-center justify-center rounded-full text-[#6E6E73] transition-colors hover:bg-black/5 hover:text-black dark:text-[#8E8E93] dark:hover:bg-white/10 dark:hover:text-white"
          >
            <MoreHorizontal size={16} />
          </button>

          {menuOpen && (
            <>
              <button
                type="button"
                className="fixed inset-0 z-40 cursor-default"
                aria-label="Close menu"
                onClick={() => setMenuOpen(false)}
              />
              <div className="glass-panel absolute right-0 top-10 z-50 w-52 rounded-2xl p-1.5 text-left text-sm animate-sheet-up">
                <button
                  type="button"
                  onClick={() => {
                    playNext(song);
                    setMenuOpen(false);
                  }}
                  className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-black hover:bg-black/5 dark:text-white dark:hover:bg-white/10"
                >
                  <ArrowRightFromLine size={15} />
                  Play next
                </button>
                <button
                  type="button"
                  onClick={() => {
                    addToQueue(song);
                    setMenuOpen(false);
                  }}
                  className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-black hover:bg-black/5 dark:text-white dark:hover:bg-white/10"
                >
                  <ListPlus size={15} />
                  Add to queue
                </button>
                <button
                  type="button"
                  onClick={() => {
                    toggleDownload(song.videoId);
                    setMenuOpen(false);
                  }}
                  className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-black hover:bg-black/5 dark:text-white dark:hover:bg-white/10"
                >
                  {downloaded ? <Check size={15} className="text-[#FA233B]" /> : <Download size={15} />}
                  {downloaded ? 'Remove download' : 'Save offline'}
                </button>
                {playlists.length > 0 && (
                  <div className="my-1 border-t border-black/10 pt-1 dark:border-white/10">
                    <p className="px-3 py-1 text-[11px] font-medium text-[#6E6E73] dark:text-[#8E8E93]">
                      Add to playlist
                    </p>
                    {playlists.slice(0, 4).map((pl) => (
                      <button
                        key={pl.playlistId}
                        type="button"
                        onClick={() => {
                          addSongToPlaylist(pl.playlistId, song.videoId);
                          setMenuOpen(false);
                        }}
                        className="block w-full truncate rounded-xl px-3 py-1.5 text-left text-xs text-black hover:bg-black/5 dark:text-white dark:hover:bg-white/10"
                      >
                        {pl.title}
                      </button>
                    ))}
                  </div>
                )}
              </div>
            </>
          )}
        </div>
      </div>
    </div>
  );
};
