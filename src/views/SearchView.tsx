import React, { useMemo, useState } from 'react';
import { Search as SearchIcon, X } from 'lucide-react';
import { Artwork } from '../components/Artwork';
import { SongRow } from '../components/SongRow';
import { COLLECTIONS } from '../data/catalog';
import { usePlayer } from '../state/PlayerContext';
import type { SearchFilter } from '../types/models';

const FILTERS: { id: SearchFilter; label: string }[] = [
  { id: 'ALL', label: 'All' },
  { id: 'SONGS', label: 'Songs' },
  { id: 'ALBUMS', label: 'Albums' },
  { id: 'ARTISTS', label: 'Artists' },
  { id: 'PLAYLISTS', label: 'Playlists' },
];

export const SearchView: React.FC = () => {
  const { allSongs, playSong, navigate, recentSearches, addRecentSearch, clearRecentSearches } =
    usePlayer();
  const [query, setQuery] = useState('');
  const [filter, setFilter] = useState<SearchFilter>('ALL');

  const q = query.trim().toLowerCase();

  const matchedSongs = useMemo(() => {
    if (!q) return allSongs.slice(0, 6);
    return allSongs.filter(
      (s) =>
        s.title.toLowerCase().includes(q) ||
        s.artist.toLowerCase().includes(q) ||
        (s.albumName?.toLowerCase().includes(q) ?? false) ||
        s.genre.toLowerCase().includes(q) ||
        s.codecLabel.toLowerCase().includes(q),
    );
  }, [allSongs, q]);

  const matchedCollections = useMemo(() => {
    if (!q) return COLLECTIONS.slice(0, 6);
    return COLLECTIONS.filter(
      (c) =>
        c.title.toLowerCase().includes(q) ||
        c.subtitle.toLowerCase().includes(q) ||
        c.description.toLowerCase().includes(q),
    );
  }, [q]);

  const albums = matchedCollections.filter((c) => c.type === 'ALBUM');
  const artists = matchedCollections.filter((c) => c.type === 'ARTIST');
  const playlists = matchedCollections.filter((c) => c.type === 'PLAYLIST');

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (query.trim()) addRecentSearch(query);
  };

  return (
    <div className="space-y-8 pb-8">
      <div className="space-y-4 border-b border-black/[0.06] pb-6 dark:border-white/[0.08]">
        <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white sm:text-4xl">
          Search
        </h1>
        <form onSubmit={handleSubmit} className="relative max-w-2xl">
          <SearchIcon
            size={18}
            className="pointer-events-none absolute left-4 top-1/2 -translate-y-1/2 text-[#6E6E73] dark:text-[#8E8E93]"
          />
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Artists, Songs, Albums, Genres, or Codecs"
            className="w-full rounded-2xl border border-black/[0.08] bg-[#F7F7F9] py-3 pl-11 pr-10 text-sm text-black outline-none transition-colors focus:border-[#FA233B] dark:border-white/[0.1] dark:bg-[#1C1C1E] dark:text-white"
          />
          {query && (
            <button
              type="button"
              onClick={() => setQuery('')}
              aria-label="Clear search"
              className="absolute right-3 top-1/2 -translate-y-1/2 rounded-full p-1 text-[#6E6E73] hover:bg-black/5 dark:text-[#8E8E93] dark:hover:bg-white/10"
            >
              <X size={16} />
            </button>
          )}
        </form>

        <div className="flex flex-wrap items-center gap-1 rounded-xl bg-black/[0.04] p-1 w-fit dark:bg-white/[0.06]">
          {FILTERS.map((f) => (
            <button
              key={f.id}
              type="button"
              onClick={() => setFilter(f.id)}
              className={`whitespace-nowrap shrink-0 rounded-lg px-3.5 py-1.5 text-xs font-semibold transition-colors ${
                filter === f.id
                  ? 'bg-white text-black shadow-sm dark:bg-[#2C2C2E] dark:text-white'
                  : 'text-[#6E6E73] hover:text-black dark:text-[#8E8E93] dark:hover:text-white'
              }`}
            >
              {f.label}
            </button>
          ))}
        </div>
      </div>

      {!q && recentSearches.length > 0 && (
        <section className="space-y-2.5">
          <div className="flex items-center justify-between">
            <h2 className="text-sm font-semibold text-[#6E6E73] dark:text-[#8E8E93]">
              Recent searches
            </h2>
            <button
              type="button"
              onClick={clearRecentSearches}
              className="text-xs font-medium text-[#FA233B] hover:opacity-80"
            >
              Clear
            </button>
          </div>
          <div className="flex flex-wrap gap-2">
            {recentSearches.map((term) => (
              <button
                key={term}
                type="button"
                onClick={() => setQuery(term)}
                className="rounded-lg border border-black/[0.08] bg-[#F7F7F9] px-3 py-1.5 text-xs font-medium text-black hover:bg-black/5 dark:border-white/[0.08] dark:bg-[#1C1C1E] dark:text-white dark:hover:bg-white/10"
              >
                {term}
              </button>
            ))}
          </div>
        </section>
      )}

      {(filter === 'ALL' || filter === 'SONGS') && matchedSongs.length > 0 && (
        <section className="space-y-3">
          <h2 className="text-lg font-bold text-black dark:text-white">Songs</h2>
          <div className="divide-y divide-black/[0.05] dark:divide-white/[0.06]">
            {matchedSongs.map((song) => (
              <SongRow
                key={song.videoId}
                song={song}
                onPlay={() => {
                  if (query.trim()) addRecentSearch(query);
                  playSong(song, matchedSongs, 'Search');
                }}
              />
            ))}
          </div>
        </section>
      )}

      {(filter === 'ALL' || filter === 'ALBUMS') && albums.length > 0 && (
        <section className="space-y-3">
          <h2 className="text-lg font-bold text-black dark:text-white">Albums</h2>
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-6">
            {albums.map((c) => (
              <button
                key={c.browseId}
                type="button"
                onClick={() => navigate({ kind: 'detail', browseId: c.browseId })}
                className="group text-left"
              >
                <Artwork
                  src={c.thumbnailUrl}
                  alt={c.title}
                  accentColor={c.accentColor}
                  accentSecondary={c.accentSecondary}
                  className="mb-2 aspect-square w-full"
                  roundedClass="rounded-2xl"
                />
                <p className="truncate text-sm font-semibold text-black dark:text-white">
                  {c.title}
                </p>
                <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">{c.subtitle}</p>
              </button>
            ))}
          </div>
        </section>
      )}

      {(filter === 'ALL' || filter === 'ARTISTS') && artists.length > 0 && (
        <section className="space-y-3">
          <h2 className="text-lg font-bold text-black dark:text-white">Artists</h2>
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-6">
            {artists.map((c) => (
              <button
                key={c.browseId}
                type="button"
                onClick={() => navigate({ kind: 'detail', browseId: c.browseId })}
                className="group flex flex-col items-center text-center"
              >
                <Artwork
                  src={c.thumbnailUrl}
                  alt={c.title}
                  accentColor={c.accentColor}
                  accentSecondary={c.accentSecondary}
                  className="mb-2 aspect-square w-full max-w-[130px]"
                  roundedClass="rounded-full"
                />
                <p className="truncate text-sm font-semibold text-black dark:text-white">
                  {c.title}
                </p>
                <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">{c.subtitle}</p>
              </button>
            ))}
          </div>
        </section>
      )}

      {(filter === 'ALL' || filter === 'PLAYLISTS') && playlists.length > 0 && (
        <section className="space-y-3">
          <h2 className="text-lg font-bold text-black dark:text-white">Playlists</h2>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {playlists.map((c) => (
              <button
                key={c.browseId}
                type="button"
                onClick={() => navigate({ kind: 'detail', browseId: c.browseId })}
                className="flex items-center gap-3.5 rounded-2xl border border-black/[0.06] bg-[#F7F7F9] p-3 text-left hover:bg-black/[0.04] dark:border-white/[0.08] dark:bg-[#1C1C1E]/80 dark:hover:bg-white/[0.08]"
              >
                <Artwork
                  src={c.thumbnailUrl}
                  alt={c.title}
                  accentColor={c.accentColor}
                  accentSecondary={c.accentSecondary}
                  className="h-14 w-14"
                  roundedClass="rounded-xl"
                />
                <div className="min-w-0">
                  <p className="truncate text-sm font-semibold text-black dark:text-white">
                    {c.title}
                  </p>
                  <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                    {c.subtitle}
                  </p>
                </div>
              </button>
            ))}
          </div>
        </section>
      )}

      {q && matchedSongs.length === 0 && matchedCollections.length === 0 && (
        <p className="py-16 text-center text-sm text-[#6E6E73] dark:text-[#8E8E93]">
          No results found for “{query}”.
        </p>
      )}
    </div>
  );
};
