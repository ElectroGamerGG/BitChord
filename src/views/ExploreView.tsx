import React from 'react';
import { Play } from 'lucide-react';
import { Artwork } from '../components/Artwork';
import { COLLECTIONS, MOOD_GENRES } from '../data/catalog';
import { usePlayer } from '../state/PlayerContext';

export const ExploreView: React.FC = () => {
  const { navigate, songMap, playSong } = usePlayer();
  const showcase = COLLECTIONS.find((c) => c.browseId === 'mix-lossless-demo') ?? COLLECTIONS[0];
  const albums = COLLECTIONS.filter((c) => c.type === 'ALBUM');
  const artists = COLLECTIONS.filter((c) => c.type === 'ARTIST');

  return (
    <div className="space-y-10 pb-8">
      <div className="border-b border-black/[0.06] pb-6 dark:border-white/[0.08]">
        <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white sm:text-4xl">
          Explore
        </h1>
        <p className="mt-1 text-sm text-[#6E6E73] dark:text-[#8E8E93]">
          Reference masters, moods, and studio artists
        </p>
      </div>

      {/* Featured Lossless Banner */}
      <section className="relative overflow-hidden rounded-3xl border border-black/[0.08] bg-[#0D0D0F] text-white dark:border-white/[0.12]">
        <div className="grid items-stretch gap-6 md:grid-cols-12">
          <div className="flex flex-col justify-between p-7 md:col-span-7 md:p-9">
            <div className="space-y-3">
              <p className="text-xs font-medium text-white/65">
                BitChord Reference · 24-bit Hi-Res
              </p>
              <h2 className="text-3xl font-extrabold tracking-tight text-white">
                {showcase.title}
              </h2>
              <p className="max-w-lg text-sm leading-relaxed text-white/75">
                {showcase.description}
              </p>
            </div>
            <div className="mt-6 flex flex-wrap items-center gap-3">
              <button
                type="button"
                onClick={() => {
                  const songs = showcase.songIds.map((id) => songMap[id]).filter(Boolean);
                  if (songs[0]) playSong(songs[0], songs, showcase.title);
                }}
                className="flex items-center gap-2 whitespace-nowrap rounded-full bg-[#FA233B] px-5 py-2.5 text-sm font-semibold text-white transition-transform hover:scale-[1.02] active:scale-[0.98]"
              >
                <Play size={15} className="fill-current" />
                Play Showcase
              </button>
              <button
                type="button"
                onClick={() => navigate({ kind: 'detail', browseId: showcase.browseId })}
                className="whitespace-nowrap rounded-full border border-white/20 bg-white/10 px-5 py-2.5 text-sm font-medium text-white backdrop-blur-md transition-colors hover:bg-white/20"
              >
                View Tracklist
              </button>
            </div>
          </div>
          <div className="relative min-h-[220px] md:col-span-5">
            <Artwork
              src={showcase.thumbnailUrl}
              alt={showcase.title}
              accentColor={showcase.accentColor}
              accentSecondary={showcase.accentSecondary}
              className="h-full w-full"
              roundedClass="rounded-none"
              iconSize={48}
            />
            <div className="pointer-events-none absolute inset-0 bg-gradient-to-r from-[#0D0D0F] via-[#0D0D0F]/30 to-transparent" />
          </div>
        </div>
      </section>

      {/* Moods & Genres */}
      <section className="space-y-4">
        <h2 className="text-xl font-bold tracking-tight text-black dark:text-white">
          Moods & Genres
        </h2>
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
          {MOOD_GENRES.map((m) => (
            <button
              key={m.id}
              type="button"
              onClick={() => navigate({ kind: 'detail', browseId: m.browseId })}
              className="flex items-center gap-4 rounded-2xl border border-black/[0.06] bg-[#F7F7F9] p-4 text-left transition-colors hover:bg-black/[0.05] dark:border-white/[0.08] dark:bg-[#1C1C1E]/85 dark:hover:bg-white/[0.08]"
            >
              <span
                className="h-10 w-1.5 shrink-0 rounded-full"
                style={{ backgroundColor: m.stripeColor }}
              />
              <div className="min-w-0">
                <p className="truncate font-display text-sm font-semibold text-black dark:text-white">
                  {m.title}
                </p>
                <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">{m.subtitle}</p>
              </div>
            </button>
          ))}
        </div>
      </section>

      {/* Studio Albums */}
      <section className="space-y-4">
        <h2 className="text-xl font-bold tracking-tight text-black dark:text-white">
          Featured Albums
        </h2>
        <div className="grid grid-cols-2 gap-5 sm:grid-cols-3 lg:grid-cols-6">
          {albums.map((album) => (
            <button
              key={album.browseId}
              type="button"
              onClick={() => navigate({ kind: 'detail', browseId: album.browseId })}
              className="group text-left"
            >
              <div className="mb-2.5 aspect-square w-full overflow-hidden rounded-2xl">
                <Artwork
                  src={album.thumbnailUrl}
                  alt={album.title}
                  accentColor={album.accentColor}
                  accentSecondary={album.accentSecondary}
                  className="h-full w-full transition-transform duration-300 group-hover:scale-[1.03]"
                  roundedClass="rounded-2xl"
                />
              </div>
              <p className="truncate text-sm font-semibold text-black dark:text-white">
                {album.title}
              </p>
              <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                {album.subtitle}
              </p>
            </button>
          ))}
        </div>
      </section>

      {/* Artists */}
      <section className="space-y-4">
        <h2 className="text-xl font-bold tracking-tight text-black dark:text-white">
          Artists
        </h2>
        <div className="grid grid-cols-2 gap-5 sm:grid-cols-3 lg:grid-cols-6">
          {artists.map((artist) => (
            <button
              key={artist.browseId}
              type="button"
              onClick={() => navigate({ kind: 'detail', browseId: artist.browseId })}
              className="group flex flex-col items-center text-center"
            >
              <div className="mb-2.5 aspect-square w-full max-w-[140px] overflow-hidden rounded-full">
                <Artwork
                  src={artist.thumbnailUrl}
                  alt={artist.title}
                  accentColor={artist.accentColor}
                  accentSecondary={artist.accentSecondary}
                  className="h-full w-full transition-transform duration-300 group-hover:scale-[1.04]"
                  roundedClass="rounded-full"
                />
              </div>
              <p className="truncate text-sm font-semibold text-black dark:text-white">
                {artist.title}
              </p>
              <p className="truncate text-xs text-[#6E6E73] dark:text-[#8E8E93]">
                {artist.subtitle}
              </p>
            </button>
          ))}
        </div>
      </section>
    </div>
  );
};
