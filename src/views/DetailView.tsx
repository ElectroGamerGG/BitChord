import React, { useRef } from 'react';
import { ArrowLeft, Download, Play, Shuffle, Trash2, Upload } from 'lucide-react';
import { Artwork } from '../components/Artwork';
import { SongRow } from '../components/SongRow';
import { COLLECTION_MAP } from '../data/catalog';
import { usePlayer } from '../state/PlayerContext';

interface DetailViewProps {
  browseId?: string;
  mode?: 'collection' | 'downloads' | 'local_music' | 'history';
}

export const DetailView: React.FC<DetailViewProps> = ({ browseId = '', mode = 'collection' }) => {
  const {
    allSongs,
    songMap,
    downloadedIds,
    localSongs,
    history,
    clearHistory,
    playlists,
    removeSongFromPlaylist,
    addLocalFiles,
    playSong,
    toggleShuffle,
    goBack,
    toggleDownload,
  } = usePlayer();

  const fileInputRef = useRef<HTMLInputElement | null>(null);

  let title = '';
  let subtitle = '';
  let description = '';
  let thumbnailUrl: string | undefined;
  let accentColor = '#FA233B';
  let accentSecondary = '#1C1C1E';
  let songs = allSongs;
  let isUserPlaylistId: string | null = null;
  let isArtist = false;

  if (mode === 'downloads') {
    title = 'Downloads';
    subtitle = 'Available offline on this device';
    songs = allSongs.filter((s) => downloadedIds.has(s.videoId));
    description = 'Toggle any track’s offline copy from the song menu or this list.';
    thumbnailUrl = songs[0]?.thumbnailUrl;
  } else if (mode === 'local_music') {
    title = 'On Device';
    subtitle = 'Imported audio files';
    songs = localSongs;
    description =
      'Load your own MP3, FLAC, WAV, M4A, or OGG tracks. Files play directly in the browser through BitChord’s 10-band equalizer and peak limiter.';
    thumbnailUrl = localSongs[0]?.thumbnailUrl;
  } else if (mode === 'history') {
    title = 'History';
    subtitle = 'Recently played songs';
    songs = history.map((h) => songMap[h.songId]).filter(Boolean);
    description = 'Most recent first. Plays automatically feed into your Replay summary.';
    thumbnailUrl = songs[0]?.thumbnailUrl;
  } else if (browseId.startsWith('pl:')) {
    const plId = browseId.slice(3);
    const pl = playlists.find((p) => p.playlistId === plId);
    if (pl) {
      title = pl.title;
      subtitle = `${pl.songIds.length} songs · Playlist`;
      description = 'Created locally on this device.';
      accentColor = pl.accentColor;
      accentSecondary = pl.accentSecondary;
      songs = pl.songIds.map((id) => songMap[id]).filter(Boolean);
      thumbnailUrl = songs[0]?.thumbnailUrl;
      isUserPlaylistId = pl.playlistId;
    }
  } else {
    const col = COLLECTION_MAP[browseId];
    if (col) {
      title = col.title;
      subtitle = col.monthlyListeners ? `${col.subtitle} · ${col.monthlyListeners}` : col.subtitle;
      description = col.description;
      thumbnailUrl = col.thumbnailUrl;
      accentColor = col.accentColor;
      accentSecondary = col.accentSecondary;
      songs = col.songIds.map((id) => songMap[id]).filter(Boolean);
      isArtist = col.type === 'ARTIST';
    }
  }

  const handlePlayAll = (shuffleFirst = false) => {
    if (songs.length === 0) return;
    if (shuffleFirst) {
      toggleShuffle();
      const randomSong = songs[Math.floor(Math.random() * songs.length)];
      playSong(randomSong, songs, title);
    } else {
      playSong(songs[0], songs, title);
    }
  };

  return (
    <div className="space-y-8 pb-8">
      <button
        type="button"
        onClick={goBack}
        className="flex items-center gap-1.5 text-sm font-medium text-[#6E6E73] transition-colors hover:text-black dark:text-[#8E8E93] dark:hover:text-white"
      >
        <ArrowLeft size={16} />
        Back
      </button>

      {/* Header */}
      <div className="flex flex-col gap-6 sm:flex-row sm:items-end">
        <Artwork
          src={thumbnailUrl}
          alt={title}
          accentColor={accentColor}
          accentSecondary={accentSecondary}
          className="h-44 w-44 sm:h-52 sm:w-52"
          roundedClass={isArtist ? 'rounded-full' : 'rounded-3xl'}
          iconSize={52}
        />

        <div className="min-w-0 flex-1 space-y-2.5">
          <p className="text-xs font-medium text-[#6E6E73] dark:text-[#8E8E93]">
            {subtitle}
            {songs.length > 0 ? ` · ${songs.length} tracks` : ''}
          </p>
          <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white sm:text-5xl">
            {title}
          </h1>
          {description && (
            <p className="max-w-2xl text-sm leading-relaxed text-[#6E6E73] dark:text-[#8E8E93]">
              {description}
            </p>
          )}
          <div className="flex flex-wrap items-center gap-3 pt-2">
            {songs.length > 0 && (
              <>
                <button
                  type="button"
                  onClick={() => handlePlayAll(false)}
                  className="flex items-center gap-2 rounded-full bg-[#FA233B] px-5 py-2.5 text-sm font-semibold text-white transition-transform hover:scale-[1.02] active:scale-[0.98]"
                >
                  <Play size={15} className="fill-current" />
                  Play
                </button>
                <button
                  type="button"
                  onClick={() => handlePlayAll(true)}
                  className="flex items-center gap-2 rounded-full border border-black/10 bg-[#F7F7F9] px-5 py-2.5 text-sm font-semibold text-black hover:bg-black/5 dark:border-white/10 dark:bg-[#1C1C1E] dark:text-white dark:hover:bg-white/10"
                >
                  <Shuffle size={15} />
                  Shuffle
                </button>
              </>
            )}

            {mode === 'local_music' && (
              <>
                <input
                  ref={fileInputRef}
                  type="file"
                  accept="audio/*,.mp3,.flac,.wav,.m4a,.ogg"
                  multiple
                  className="hidden"
                  onChange={(e) => {
                    if (e.target.files) addLocalFiles(e.target.files);
                    e.target.value = '';
                  }}
                />
                <button
                  type="button"
                  onClick={() => fileInputRef.current?.click()}
                  className="flex items-center gap-2 rounded-full bg-black px-5 py-2.5 text-sm font-semibold text-white dark:bg-white dark:text-black"
                >
                  <Upload size={15} />
                  Import Audio Files
                </button>
              </>
            )}

            {mode === 'history' && songs.length > 0 && (
              <button
                type="button"
                onClick={clearHistory}
                className="flex items-center gap-2 rounded-full border border-black/10 px-4 py-2.5 text-sm font-medium text-[#FA233B] hover:bg-[#FA233B]/10 dark:border-white/10"
              >
                <Trash2 size={15} />
                Clear History
              </button>
            )}

            {mode === 'collection' && songs.length > 0 && (
              <button
                type="button"
                onClick={() => songs.forEach((s) => !downloadedIds.has(s.videoId) && toggleDownload(s.videoId))}
                className="flex items-center gap-2 rounded-full border border-black/10 px-4 py-2.5 text-sm font-medium text-black hover:bg-black/5 dark:border-white/10 dark:text-white dark:hover:bg-white/10"
              >
                <Download size={15} />
                Save All
              </button>
            )}
          </div>
        </div>
      </div>

      {/* Tracklist */}
      {songs.length === 0 ? (
        <div className="rounded-3xl border border-dashed border-black/15 p-10 text-center dark:border-white/15">
          <p className="text-sm font-medium text-black dark:text-white">
            {mode === 'local_music'
              ? 'No local audio files imported yet'
              : mode === 'downloads'
                ? 'No songs saved offline yet'
                : 'No tracks here yet'}
          </p>
          <p className="mt-1 text-xs text-[#6E6E73] dark:text-[#8E8E93]">
            {mode === 'local_music'
              ? 'Click “Import Audio Files” above to load MP3, FLAC, WAV, or M4A tracks.'
              : 'Add tracks from Home, Explore, or Search.'}
          </p>
        </div>
      ) : (
        <div className="divide-y divide-black/[0.05] dark:divide-white/[0.06]">
          {songs.map((song, idx) => (
            <SongRow
              key={`${song.videoId}-${idx}`}
              song={song}
              index={idx}
              showIndex
              onPlay={() => playSong(song, songs, title)}
              trailingExtra={
                isUserPlaylistId ? (
                  <button
                    type="button"
                    onClick={() => removeSongFromPlaylist(isUserPlaylistId!, song.videoId)}
                    aria-label="Remove from playlist"
                    className="flex h-8 w-8 items-center justify-center rounded-full text-[#6E6E73] hover:bg-black/5 hover:text-[#FA233B] dark:text-[#8E8E93] dark:hover:bg-white/10"
                  >
                    <Trash2 size={14} />
                  </button>
                ) : undefined
              }
            />
          ))}
        </div>
      )}
    </div>
  );
};
