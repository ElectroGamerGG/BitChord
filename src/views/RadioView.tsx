import React from 'react';
import { Play, Radio, Users } from 'lucide-react';
import { Artwork } from '../components/Artwork';
import { RADIO_STATIONS } from '../data/catalog';
import { usePlayer } from '../state/PlayerContext';

export const RadioView: React.FC = () => {
  const { songMap, playSong, navigate } = usePlayer();

  return (
    <div className="space-y-10 pb-8">
      <div className="flex flex-col justify-between gap-4 border-b border-black/[0.06] pb-6 dark:border-white/[0.08] sm:flex-row sm:items-end">
        <div>
          <h1 className="text-3xl font-extrabold tracking-tight text-black dark:text-white sm:text-4xl">
            Radio
          </h1>
          <p className="mt-1 text-sm text-[#6E6E73] dark:text-[#8E8E93]">
            Continuous stations and synced Listen Together rooms
          </p>
        </div>
        <button
          type="button"
          onClick={() => navigate({ kind: 'listen_together' })}
          className="flex items-center gap-2 self-start whitespace-nowrap shrink-0 rounded-full bg-[#FA233B] px-4 py-2 text-xs font-semibold text-white transition-opacity hover:opacity-90 sm:self-auto"
        >
          <Users size={14} />
          Listen Together
        </button>
      </div>

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
        {RADIO_STATIONS.map((station) => {
          const stationSongs = station.songIds.map((id) => songMap[id]).filter(Boolean);
          return (
            <div
              key={station.id}
              className="group flex flex-col justify-between overflow-hidden rounded-3xl border border-black/[0.06] bg-[#F7F7F9] dark:border-white/[0.08] dark:bg-[#1C1C1E]/75"
            >
              <div className="relative aspect-[4/3] w-full overflow-hidden">
                <Artwork
                  src={station.thumbnailUrl}
                  alt={station.title}
                  accentColor={station.accentColor}
                  accentSecondary="#111113"
                  className="h-full w-full transition-transform duration-300 group-hover:scale-[1.03]"
                  roundedClass="rounded-none"
                  iconSize={40}
                />
                <div className="absolute inset-0 bg-gradient-to-t from-black/80 via-black/25 to-transparent" />
                <div className="absolute bottom-4 left-5 right-5 text-white">
                  <p className="flex items-center gap-1.5 text-xs font-medium text-white/75">
                    <Radio size={13} />
                    {station.host}
                  </p>
                  <h2 className="mt-1 text-xl font-bold tracking-tight">{station.title}</h2>
                </div>
              </div>

              <div className="flex flex-1 flex-col justify-between p-5">
                <p className="text-sm leading-relaxed text-[#6E6E73] dark:text-[#8E8E93]">
                  {station.subtitle}
                </p>
                <div className="mt-5 flex items-center justify-between">
                  <span className="text-xs text-[#6E6E73] dark:text-[#8E8E93] tabular-nums">
                    {stationSongs.length} tracks in rotation
                  </span>
                  <button
                    type="button"
                    onClick={() => {
                      if (stationSongs[0]) playSong(stationSongs[0], stationSongs, station.title);
                    }}
                    className="flex items-center gap-2 rounded-full bg-black px-4 py-2 text-xs font-semibold text-white transition-transform hover:scale-[1.02] dark:bg-white dark:text-black"
                  >
                    <Play size={13} className="fill-current" />
                    Tune In
                  </button>
                </div>
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
};
