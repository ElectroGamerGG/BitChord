import { SONG_MAP } from './catalog';
import type { ListeningEntry, ReplayPeriod, Song } from '../types/models';

export interface ReplaySongStat {
  song: Song;
  plays: number;
  minutes: number;
}

export interface ReplayArtistStat {
  name: string;
  browseId?: string;
  plays: number;
  minutes: number;
  thumbnailUrl?: string;
  accentColor: string;
}

export interface ReplayAlbumStat {
  albumId: string;
  title: string;
  artist: string;
  plays: number;
  minutes: number;
  thumbnailUrl?: string;
  accentColor: string;
}

export interface ReplayGenreStat {
  genre: string;
  plays: number;
  sharePct: number;
}

export interface ReplaySummary {
  period: ReplayPeriod;
  totalPlays: number;
  totalMinutes: number;
  uniqueArtists: number;
  uniqueSongs: number;
  topSongs: ReplaySongStat[];
  topArtists: ReplayArtistStat[];
  topAlbums: ReplayAlbumStat[];
  topGenres: ReplayGenreStat[];
}

export function buildReplaySummary(
  history: ListeningEntry[],
  period: ReplayPeriod,
  allSongs: Record<string, Song> = SONG_MAP,
): ReplaySummary {
  const now = Date.now();
  const cutoff =
    period === 'THIS_WEEK'
      ? now - 7 * 86400000
      : period === 'THIS_MONTH'
        ? now - 30 * 86400000
        : 0;

  const filtered = history.filter((e) => e.playedAt >= cutoff);

  const songCounts = new Map<string, { plays: number; ms: number }>();
  const artistCounts = new Map<
    string,
    { browseId?: string; plays: number; ms: number; thumbnailUrl?: string; accentColor: string }
  >();
  const albumCounts = new Map<
    string,
    { title: string; artist: string; plays: number; ms: number; thumbnailUrl?: string; accentColor: string }
  >();
  const genreCounts = new Map<string, number>();

  let totalMs = 0;

  for (const entry of filtered) {
    const song = allSongs[entry.songId];
    if (!song) continue;
    totalMs += entry.durationMs;

    const prevSong = songCounts.get(song.videoId) ?? { plays: 0, ms: 0 };
    songCounts.set(song.videoId, { plays: prevSong.plays + 1, ms: prevSong.ms + entry.durationMs });

    const prevArtist = artistCounts.get(song.artist) ?? {
      browseId: song.artistId,
      plays: 0,
      ms: 0,
      thumbnailUrl: song.thumbnailUrl,
      accentColor: song.accentColor,
    };
    artistCounts.set(song.artist, {
      ...prevArtist,
      plays: prevArtist.plays + 1,
      ms: prevArtist.ms + entry.durationMs,
    });

    if (song.albumId && song.albumName) {
      const prevAlbum = albumCounts.get(song.albumId) ?? {
        title: song.albumName,
        artist: song.artist,
        plays: 0,
        ms: 0,
        thumbnailUrl: song.thumbnailUrl,
        accentColor: song.accentColor,
      };
      albumCounts.set(song.albumId, {
        ...prevAlbum,
        plays: prevAlbum.plays + 1,
        ms: prevAlbum.ms + entry.durationMs,
      });
    }

    genreCounts.set(song.genre, (genreCounts.get(song.genre) ?? 0) + 1);
  }

  const topSongs: ReplaySongStat[] = Array.from(songCounts.entries())
    .map(([id, data]) => ({
      song: allSongs[id],
      plays: data.plays,
      minutes: Math.max(1, Math.round(data.ms / 60000)),
    }))
    .sort((a, b) => b.plays - a.plays || b.minutes - a.minutes)
    .slice(0, 6);

  const topArtists: ReplayArtistStat[] = Array.from(artistCounts.entries())
    .map(([name, data]) => ({
      name,
      browseId: data.browseId,
      plays: data.plays,
      minutes: Math.max(1, Math.round(data.ms / 60000)),
      thumbnailUrl: data.thumbnailUrl,
      accentColor: data.accentColor,
    }))
    .sort((a, b) => b.plays - a.plays || b.minutes - a.minutes)
    .slice(0, 6);

  const topAlbums: ReplayAlbumStat[] = Array.from(albumCounts.entries())
    .map(([albumId, data]) => ({
      albumId,
      title: data.title,
      artist: data.artist,
      plays: data.plays,
      minutes: Math.max(1, Math.round(data.ms / 60000)),
      thumbnailUrl: data.thumbnailUrl,
      accentColor: data.accentColor,
    }))
    .sort((a, b) => b.plays - a.plays || b.minutes - a.minutes)
    .slice(0, 6);

  const totalPlays = filtered.length;
  const topGenres: ReplayGenreStat[] = Array.from(genreCounts.entries())
    .map(([genre, plays]) => ({
      genre,
      plays,
      sharePct: totalPlays > 0 ? Math.round((plays / totalPlays) * 100) : 0,
    }))
    .sort((a, b) => b.plays - a.plays)
    .slice(0, 5);

  return {
    period,
    totalPlays,
    totalMinutes: Math.round(totalMs / 60000),
    uniqueArtists: artistCounts.size,
    uniqueSongs: songCounts.size,
    topSongs,
    topArtists,
    topAlbums,
    topGenres,
  };
}
