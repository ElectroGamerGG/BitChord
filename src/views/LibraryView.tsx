import React, { useState } from 'react';
import {
  ChevronRight,
  Download,
  Folder,
  Heart,
  History,
  ListMusic,
  Pin,
  Plus,
  Server,
  SlidersHorizontal,
  Sparkles,
  Trash2,
} from 'lucide-react';
import { Artwork } from '../components/Artwork';
import { SongRow } from '../components/SongRow';
import { buildReplaySummary } from '../data/replayStats';
import { usePlayer } from '../state/PlayerContext';

export const LibraryView: React.FC = () => {
  const {
    allSongs,
    songMap,
    likedIds,
    downloadedIds,
    localSongs,
    playlists,
    history,
    createPlaylist,
    deletePlaylist,
    togglePinPlaylist,
    navigate,
    playSong,
  } = usePlayer();

  const [creating, setCreating] = useState(false);
  const [newTitle, setNewTitle] = useState('');

  const replaySummary = React.useMemo(
    () => buildReplaySummary(history, 'ALL_TIME', songMap),
    [history, songMap],
  );

  const likedSongs = allSongs.filter((s) => likedIds.has(s.videoId));

  const folders = [
    {
      label: 'Downloads',
      sub: `${downloadedIds.size} offline songs`,
      icon: Download,
      action: () => navigate({ kind: 'downloads' }),
    },
    {
      label: 'On Device',
      sub: `${localSongs.length} imported files`,
      icon: Folder,
      action: () => navigate({ kind: 'local_music' }),
    },
    {
      label: 'History',
      sub: `${history.length} recent plays`,
      icon: History,
      action: () => navigate({ kind: 'history' }),
    },
    {
      label: 'Equalizer',
      sub: 'Dynamic pad & 7-band curve',
      icon: SlidersHorizontal,
      action: () => navigate({ kind: 'equalizer' }),
    },
    {
      label: 'Sources',
      sub: 'YouTube Music, Addons, WebDAV, SMB',
      icon: Server,
      action: () => navigate({ kind: 'sources' }),
    },
  ];

  const handleCreate = (e: React.FormEvent) => {
    e.preventDefault();
    if (!newTitle.trim()) return;
    createPlaylist(newTitle);
    setNewTitle('');
    setCreating(false);
  };

  return (
    <div className="space-y-10 pb-8">
      <div className="flex flex-col justify-between gap-4 border-b border-black/[0.06] pb-6 dark:border-white/[0.08] sm:flex-row sm:items-end">
        <div>
          <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white sm:text-4xl">
            Library
          </h1>
          <p className="mt-1 text-sm text-[#6E6E73] dark:text-[#8E8E93]">
            Your playlists, liked tracks, Replay summary, and local files
          </p>
        </div>
        <button
          type="button"
          onClick={() => setCreating((v) => !v)}
          className="flex items-center gap-2 self-start whitespace-nowrap shrink-0 rounded-full bg-[#FA233B] px-4 py-2 text-xs font-semibold text-white hover:opacity-90 sm:self-auto"
        >
          <Plus size={15} />
          New Playlist
        </button>
      </div>

      {creating && (
        <form
          onSubmit={handleCreate}
          className="flex flex-col gap-3 rounded-2xl border border-black/10 bg-[#F7F7F9] p-4 dark:border-white/10 dark:bg-[#1C1C1E] sm:flex-row sm:items-center"
        >
          <input
            type="text"
            autoFocus
            value={newTitle}
            onChange={(e) => setNewTitle(e.target.value)}
            placeholder="Playlist name"
            className="flex-1 rounded-xl border border-black/10 bg-white px-3.5 py-2 text-sm text-black outline-none focus:border-[#FA233B] dark:border-white/10 dark:bg-black dark:text-white"
          />
          <div className="flex items-center gap-2">
            <button
              type="submit"
              className="rounded-xl bg-[#FA233B] px-4 py-2 text-xs font-semibold text-white"
            >
              Create
            </button>
            <button
              type="button"
              onClick={() => setCreating(false)}
              className="rounded-xl border border-black/10 px-4 py-2 text-xs font-medium text-black dark:border-white/10 dark:text-white"
            >
              Cancel
            </button>
          </div>
        </form>
      )}

      {/* Replay Entry Cards (mirrors LibraryPhoneParts.kt) */}
      <section className="space-y-3">
        <div className="flex items-center justify-between">
          <h2 className="text-xl font-bold tracking-tight text-black dark:text-white">Replay</h2>
          <button
            type="button"
            onClick={() => navigate({ kind: 'replay' })}
            className="flex items-center gap-1 text-sm font-medium text-[#FA233B] hover:opacity-80"
          >
            Open Replay
            <ChevronRight size={15} />
          </button>
        </div>
        <button
          type="button"
          onClick={() => navigate({ kind: 'replay' })}
          className="grid w-full grid-cols-1 gap-4 rounded-3xl border border-black/[0.06] bg-gradient-to-br from-[#FA233B] via-[#C81E38] to-[#1C1C1E] p-6 text-left text-white transition-transform hover:scale-[1.005] sm:grid-cols-3"
        >
          <div>
            <p className="flex items-center gap-1.5 text-xs font-medium text-white/75">
              <Sparkles size={13} />
              All Time
            </p>
            <p className="mt-2 font-display text-3xl font-extrabold tabular-nums">
              {replaySummary.totalMinutes} min
            </p>
            <p className="mt-0.5 text-xs text-white/75 tabular-nums">
              {replaySummary.totalPlays} plays across {replaySummary.uniqueArtists} artists
            </p>
          </div>
          <div className="flex flex-col justify-center">
            <p className="text-xs text-white/70">Top Artist</p>
            <p className="mt-1 truncate text-lg font-bold">
              {replaySummary.topArtists[0]?.name ?? 'Start listening'}
            </p>
          </div>
          <div className="flex flex-col justify-center">
            <p className="text-xs text-white/70">Top Song</p>
            <p className="mt-1 truncate text-lg font-bold">
              {replaySummary.topSongs[0]?.song.title ?? '—'}
            </p>
          </div>
        </button>
      </section>

      {/* Library Folders & Quick Links */}
      <section className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-3">
        {folders.map((folder) => {
          const Icon = folder.icon;
          return (
            <button
              key={folder.label}
              type="button"
              onClick={folder.action}
              className="flex items-center gap-3.5 rounded-2xl border border-black/[0.06] bg-[#F7F7F9] px-4 py-3.5 text-left transition-colors hover:bg-black/[0.05] dark:border-white/[0.08] dark:bg-[#1C1C1E]/80 dark:hover:bg-white/[0.08]"
            >
              <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-black/[0.06] text-[#FA233B] dark:bg-white/10">
                <Icon size={18} />
              </span>
              <div className="min-w-0 flex-1">
                <p className="truncate text-sm font-semibold text-black dark:text-white">
                  {folder.label}
                </p>
                <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">{folder.sub}</p>
              </div>
              <ChevronRight size={16} className="shrink-0 text-[#6E6E73] dark:text-[#8E8E93]" />
            </button>
          );
        })}
      </section>

      {/* Playlists */}
      <section className="space-y-4">
        <h2 className="text-xl font-bold tracking-tight text-black dark:text-white">
          Playlists
        </h2>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
          {playlists
            .slice()
            .sort((a, b) => Number(Boolean(b.pinned)) - Number(Boolean(a.pinned)))
            .map((pl) => {
              const cover = pl.songIds.map((id) => songMap[id]?.thumbnailUrl).find(Boolean);
              return (
                <div
                  key={pl.playlistId}
                  className="flex items-center gap-3.5 rounded-2xl border border-black/[0.06] bg-[#F7F7F9] p-3 dark:border-white/[0.08] dark:bg-[#1C1C1E]/80"
                >
                  <button
                    type="button"
                    onClick={() => navigate({ kind: 'detail', browseId: `pl:${pl.playlistId}` })}
                    className="flex min-w-0 flex-1 items-center gap-3.5 text-left"
                  >
                    <Artwork
                      src={cover}
                      alt={pl.title}
                      accentColor={pl.accentColor}
                      accentSecondary={pl.accentSecondary}
                      className="h-14 w-14"
                      roundedClass="rounded-xl"
                    />
                    <div className="min-w-0 flex-1">
                      <p className="truncate text-sm font-semibold text-black dark:text-white">
                        {pl.title}
                      </p>
                      <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                        {pl.songIds.length} songs{pl.pinned ? ' · Pinned' : ''}
                      </p>
                    </div>
                  </button>
                  <div className="flex items-center gap-1">
                    <button
                      type="button"
                      onClick={() => togglePinPlaylist(pl.playlistId)}
                      aria-label={pl.pinned ? 'Unpin playlist' : 'Pin playlist'}
                      className={`flex h-8 w-8 items-center justify-center rounded-full ${
                        pl.pinned
                          ? 'text-[#FA233B]'
                          : 'text-[#6E6E73] hover:bg-black/5 dark:text-[#8E8E93] dark:hover:bg-white/10'
                      }`}
                    >
                      <Pin size={14} />
                    </button>
                    <button
                      type="button"
                      onClick={() => deletePlaylist(pl.playlistId)}
                      aria-label="Delete playlist"
                      className="flex h-8 w-8 items-center justify-center rounded-full text-[#6E6E73] hover:bg-black/5 hover:text-[#FA233B] dark:text-[#8E8E93] dark:hover:bg-white/10"
                    >
                      <Trash2 size={14} />
                    </button>
                  </div>
                </div>
              );
            })}
          {playlists.length === 0 && (
            <div className="flex items-center gap-3 rounded-2xl border border-dashed border-black/15 p-5 text-sm text-[#6E6E73] dark:border-white/15 dark:text-[#8E8E93]">
              <ListMusic size={18} />
              No playlists yet. Create one above.
            </div>
          )}
        </div>
      </section>

      {/* Liked Songs */}
      <section className="space-y-3">
        <div className="flex items-center gap-2">
          <Heart size={18} className="fill-[#FA233B] text-[#FA233B]" />
          <h2 className="text-xl font-bold tracking-tight text-black dark:text-white">
            Liked Songs
          </h2>
          <span className="text-xs text-[#6E6E73] dark:text-[#8E8E93] tabular-nums">
            · {likedSongs.length}
          </span>
        </div>
        {likedSongs.length === 0 ? (
          <p className="rounded-2xl border border-black/[0.06] bg-[#F7F7F9] p-6 text-sm text-[#6E6E73] dark:border-white/[0.08] dark:bg-[#1C1C1E]/60 dark:text-[#8E8E93]">
            Songs you like will appear here.
          </p>
        ) : (
          <div className="divide-y divide-black/[0.05] dark:divide-white/[0.06]">
            {likedSongs.map((song, idx) => (
              <SongRow
                key={song.videoId}
                song={song}
                index={idx}
                showIndex
                onPlay={() => playSong(song, likedSongs, 'Liked Songs')}
              />
            ))}
          </div>
        )}
      </section>
    </div>
  );
};
