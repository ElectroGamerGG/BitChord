import React from 'react';
import { Play, ChevronRight } from 'lucide-react';
import { Artwork } from '../components/Artwork';
import { HOME_SHELVES, MOOD_GENRES } from '../data/catalog';
import { usePlayer } from '../state/PlayerContext';

export const HomeView: React.FC = () => {
  const { settings, songMap, allSongs, history, playSong, navigate } = usePlayer();

  const recentSongs = React.useMemo(() => {
    const seen = new Set<string>();
    const out = [];
    for (const entry of history) {
      if (seen.has(entry.songId)) continue;
      const song = songMap[entry.songId];
      if (song) {
        seen.add(entry.songId);
        out.push(song);
      }
      if (out.length >= 6) break;
    }
    return out;
  }, [history, songMap]);

  const orderedSections = settings.homeSections.filter((s) => s.visible);

  const renderSection = (key: string) => {
    if (key === 'find_your_mood') {
      return (
        <section key={key} className="space-y-4">
          <div className="flex items-end justify-between gap-4">
            <div>
              <h2 className="text-xl font-bold tracking-tight text-black dark:text-white">
                Find Your Mood
              </h2>
              <p className="text-sm text-[#6E6E73] dark:text-[#8E8E93]">
                Curated playlists tuned by tone and pacing
              </p>
            </div>
            <button
              type="button"
              onClick={() => navigate({ kind: 'tab', tab: 'explore' })}
              className="flex items-center gap-1 whitespace-nowrap shrink-0 text-sm font-medium text-[#FA233B] hover:opacity-80"
            >
              Show all
              <ChevronRight size={15} />
            </button>
          </div>
          <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-6">
            {MOOD_GENRES.map((mood) => (
              <button
                key={mood.id}
                type="button"
                onClick={() => navigate({ kind: 'detail', browseId: mood.browseId })}
                className="group relative flex flex-col justify-between overflow-hidden rounded-2xl border border-black/[0.06] bg-[#F7F7F9] p-4 text-left transition-transform duration-150 hover:-translate-y-0.5 dark:border-white/[0.08] dark:bg-[#1C1C1E]/85"
              >
                <span
                  className="mb-3 h-1.5 w-8 rounded-full"
                  style={{ backgroundColor: mood.stripeColor }}
                />
                <div>
                  <p className="font-display text-sm font-semibold text-black dark:text-white">
                    {mood.title}
                  </p>
                  <p className="mt-0.5 truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                    {mood.subtitle}
                  </p>
                </div>
              </button>
            ))}
          </div>
        </section>
      );
    }

    if (key === 'recents') {
      if (recentSongs.length === 0) return null;
      return (
        <section key={key} className="space-y-4">
          <div className="flex items-end justify-between gap-4">
            <div>
              <h2 className="text-xl font-bold tracking-tight text-black dark:text-white">
                Recently Played
              </h2>
              <p className="text-sm text-[#6E6E73] dark:text-[#8E8E93]">
                Pick up where you left off
              </p>
            </div>
            <button
              type="button"
              onClick={() => navigate({ kind: 'history' })}
              className="flex items-center gap-1 whitespace-nowrap shrink-0 text-sm font-medium text-[#FA233B] hover:opacity-80"
            >
              History
              <ChevronRight size={15} />
            </button>
          </div>
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-6">
            {recentSongs.map((song) => (
              <button
                key={song.videoId}
                type="button"
                onClick={() => playSong(song, recentSongs, 'Recently Played')}
                className="group text-left"
              >
                <div className="relative mb-2.5 aspect-square w-full overflow-hidden rounded-2xl">
                  <Artwork
                    src={song.thumbnailUrl}
                    alt={song.title}
                    accentColor={song.accentColor}
                    accentSecondary={song.accentSecondary}
                    className="h-full w-full"
                    roundedClass="rounded-2xl"
                    iconSize={28}
                  />
                  <div className="absolute bottom-2.5 right-2.5 flex h-9 w-9 items-center justify-center rounded-full bg-black/70 text-white opacity-0 backdrop-blur-md transition-all duration-150 group-hover:opacity-100">
                    <Play size={15} className="translate-x-[1px] fill-current" />
                  </div>
                </div>
                <p className="truncate text-sm font-semibold text-black dark:text-white">
                  {song.title}
                </p>
                <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                  {song.artist}
                </p>
              </button>
            ))}
          </div>
        </section>
      );
    }

    const shelf = HOME_SHELVES.find((s) => s.key === key);
    if (!shelf) return null;

    if (shelf.layout === 'LIST') {
      return (
        <section key={shelf.key} className="space-y-4">
          <div className="flex items-end justify-between gap-4">
            <div>
              <h2 className="text-xl font-bold tracking-tight text-black dark:text-white">
                {shelf.title}
              </h2>
              <p className="text-sm text-[#6E6E73] dark:text-[#8E8E93]">{shelf.subtitle}</p>
            </div>
            <button
              type="button"
              onClick={() => {
                const first = songMap[shelf.items[0]?.videoId ?? ''];
                if (first) playSong(first, allSongs, 'Quick Picks');
              }}
              className="whitespace-nowrap shrink-0 text-sm font-medium text-[#FA233B] hover:opacity-80"
            >
              Play all
            </button>
          </div>
          <div className="grid grid-cols-1 gap-x-6 gap-y-2 md:grid-cols-2">
            {shelf.items.map((item) => {
              const song = item.videoId ? songMap[item.videoId] : undefined;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => song && playSong(song, allSongs, 'Quick Picks')}
                  className="group flex items-center gap-3.5 rounded-xl p-2 text-left transition-colors hover:bg-black/[0.04] dark:hover:bg-white/[0.06]"
                >
                  <Artwork
                    src={item.thumbnailUrl}
                    alt={item.title}
                    accentColor={item.accentColor}
                    accentSecondary={item.accentSecondary}
                    className="h-13 w-13"
                    roundedClass="rounded-xl"
                  />
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm font-semibold text-black dark:text-white">
                      {item.title}
                    </p>
                    <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                      {item.subtitle}
                    </p>
                  </div>
                  <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full text-[#6E6E73] opacity-0 transition-opacity group-hover:opacity-100 dark:text-white">
                    <Play size={16} className="fill-current" />
                  </span>
                </button>
              );
            })}
          </div>
        </section>
      );
    }

    return (
      <section key={shelf.key} className="space-y-4">
        <div>
          <h2 className="text-xl font-bold tracking-tight text-black dark:text-white">
            {shelf.title}
          </h2>
          <p className="text-sm text-[#6E6E73] dark:text-[#8E8E93]">{shelf.subtitle}</p>
        </div>
        <div className="grid grid-cols-2 gap-5 lg:grid-cols-4">
          {shelf.items.map((item) => (
            <button
              key={item.id}
              type="button"
              onClick={() =>
                item.browseId
                  ? navigate({ kind: 'detail', browseId: item.browseId })
                  : item.videoId && songMap[item.videoId]
                    ? playSong(songMap[item.videoId], allSongs, shelf.title)
                    : undefined
              }
              className="group text-left"
            >
              <div className="relative mb-3 aspect-square w-full overflow-hidden rounded-2xl">
                <Artwork
                  src={item.thumbnailUrl}
                  alt={item.title}
                  accentColor={item.accentColor}
                  accentSecondary={item.accentSecondary}
                  className="h-full w-full transition-transform duration-300 group-hover:scale-[1.03]"
                  roundedClass="rounded-2xl"
                  iconSize={34}
                />
                <div className="absolute inset-0 bg-gradient-to-t from-black/50 via-transparent to-transparent opacity-0 transition-opacity duration-200 group-hover:opacity-100" />
                <div className="absolute bottom-3 right-3 flex h-10 w-10 items-center justify-center rounded-full bg-black/75 text-white opacity-0 backdrop-blur-md transition-all duration-200 group-hover:opacity-100">
                  <Play size={16} className="translate-x-[1px] fill-current" />
                </div>
              </div>
              <p className="truncate font-display text-sm font-semibold text-black dark:text-white">
                {item.title}
              </p>
              <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                {item.subtitle}
              </p>
            </button>
          ))}
        </div>
      </section>
    );
  };

  return (
    <div className="space-y-10 pb-8">
      <div className="flex flex-col justify-between gap-4 border-b border-black/[0.06] pb-6 dark:border-white/[0.08] sm:flex-row sm:items-end">
        <div>
          <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white sm:text-4xl">
            Home
          </h1>
          <p className="mt-1 text-sm text-[#6E6E73] dark:text-[#8E8E93]">
            Lossless catalog, tailored presets, and live Web Audio playback
          </p>
        </div>
        <button
          type="button"
          onClick={() => navigate({ kind: 'equalizer' })}
          className="self-start whitespace-nowrap shrink-0 rounded-xl border border-black/10 bg-[#F7F7F9] px-4 py-2 text-xs font-semibold text-black transition-colors hover:bg-black/5 dark:border-white/10 dark:bg-[#1C1C1E] dark:text-white dark:hover:bg-white/10 sm:self-auto"
        >
          Open Equalizer
        </button>
      </div>

      {orderedSections.map((section) => renderSection(section.key))}
    </div>
  );
};
