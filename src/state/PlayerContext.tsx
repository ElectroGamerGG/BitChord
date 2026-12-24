import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { audioEngine } from '../audio/audioEngine';
import { EQUALIZER_PRESETS, matchingPresetId } from '../audio/equalizerCurve';
import {
  DEFAULT_HOME_SECTIONS,
  DEFAULT_SOURCES,
  DEFAULT_USER_PLAYLISTS,
  INITIAL_LISTENING_HISTORY,
  SONGS,
} from '../data/catalog';
import type {
  AppRoute,
  AppSettingsState,
  EqualizerState,
  ListeningEntry,
  PartySession,
  RepeatMode,
  Song,
  SourceEntry,
  TabId,
  UserPlaylist,
} from '../types/models';
import { formatDuration } from '../types/models';

const STORAGE_KEYS = {
  settings: 'bitchord_settings_v1',
  eq: 'bitchord_eq_v1',
  likes: 'bitchord_likes_v1',
  downloads: 'bitchord_downloads_v1',
  playlists: 'bitchord_playlists_v1',
  history: 'bitchord_history_v1',
  sources: 'bitchord_sources_v1',
  recentSearches: 'bitchord_recent_searches_v1',
};

function readStorage<T>(key: string, fallback: T): T {
  try {
    const raw = window.localStorage.getItem(key);
    if (!raw) return fallback;
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

function writeStorage<T>(key: string, value: T): void {
  try {
    window.localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // Ignore storage quota errors
  }
}

const DEFAULT_SETTINGS: AppSettingsState = {
  theme: 'DARK',
  audioQualityWifi: 'HI_RES',
  audioQualityCellular: 'HIGH',
  losslessPreferred: true,
  spatialAudio: false,
  dolbyAtmos: true,
  karaokeVocalCut: false,
  crossfadeSec: 4,
  animatedCanvas: true,
  showLyricsTranslation: false,
  lyricsOffsetMs: 0,
  autoplay: true,
  lastfmUsername: '',
  discordRpcEnabled: false,
  scrobblingEnabled: false,
  homeSections: DEFAULT_HOME_SECTIONS,
};

const DEFAULT_EQ: EqualizerState = {
  enabled: true,
  mode: 'DYNAMIC',
  preset: 'FLAT',
  bandsDb: [0, 0, 0, 0, 0, 0, 0],
  toneX: 0,
  toneY: 0,
  focused: false,
  balance: 0,
};

function generatePartyCode(): string {
  const chars = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  let out = '';
  for (let i = 0; i < 6; i++) {
    out += chars[Math.floor(Math.random() * chars.length)];
  }
  return out;
}

interface PlayerContextValue {
  // Catalog & local files
  allSongs: Song[];
  songMap: Record<string, Song>;
  localSongs: Song[];
  addLocalFiles: (files: FileList) => void;

  // Navigation
  route: AppRoute;
  activeTab: TabId;
  canGoBack: boolean;
  navigate: (next: AppRoute) => void;
  selectTab: (tab: TabId) => void;
  goBack: () => void;

  // Playback
  queue: Song[];
  queueIndex: number;
  currentSong: Song | null;
  isPlaying: boolean;
  positionSec: number;
  durationSec: number;
  shuffle: boolean;
  repeat: RepeatMode;
  volume: number;
  sleepTimerSec: number | null;
  playerOpen: boolean;
  playerPanel: 'artwork' | 'lyrics' | 'queue';
  setPlayerOpen: (open: boolean, panel?: 'artwork' | 'lyrics' | 'queue') => void;
  setPlayerPanel: (panel: 'artwork' | 'lyrics' | 'queue') => void;
  playSong: (song: Song, contextList?: Song[], sourceLabel?: string) => void;
  playQueueIndex: (idx: number) => void;
  togglePlay: () => void;
  seek: (sec: number) => void;
  nextTrack: () => void;
  prevTrack: () => void;
  toggleShuffle: () => void;
  cycleRepeat: () => void;
  setVolume: (v: number) => void;
  setSleepTimer: (minutes: number | null) => void;
  playNext: (song: Song) => void;
  addToQueue: (song: Song) => void;
  removeFromQueue: (index: number) => void;
  moveQueueItem: (from: number, to: number) => void;
  clearUpcomingQueue: () => void;

  // Library & Playlists
  likedIds: Set<string>;
  toggleLike: (songId: string) => void;
  downloadedIds: Set<string>;
  toggleDownload: (songId: string) => void;
  playlists: UserPlaylist[];
  createPlaylist: (title: string, songIds?: string[]) => UserPlaylist;
  deletePlaylist: (playlistId: string) => void;
  addSongToPlaylist: (playlistId: string, songId: string) => void;
  removeSongFromPlaylist: (playlistId: string, songId: string) => void;
  togglePinPlaylist: (playlistId: string) => void;

  // History & Search
  history: ListeningEntry[];
  clearHistory: () => void;
  recentSearches: string[];
  addRecentSearch: (q: string) => void;
  clearRecentSearches: () => void;

  // Equalizer
  equalizer: EqualizerState;
  updateEqualizer: (patch: Partial<EqualizerState>) => void;
  setEqualizerPreset: (presetId: string) => void;
  setEqualizerBands: (bands: number[]) => void;

  // Settings
  settings: AppSettingsState;
  updateSettings: (patch: Partial<AppSettingsState>) => void;
  resetHomeSections: () => void;
  exportBackupJson: () => void;
  importBackupJson: (file: File) => Promise<boolean>;

  // Sources
  sources: SourceEntry[];
  toggleSource: (id: string) => void;
  updateSource: (id: string, patch: Partial<SourceEntry>) => void;
  addAddonSource: (name: string, url: string) => void;
  removeSource: (id: string) => void;

  // Listen Together
  party: PartySession | null;
  partyServerUrl: string;
  setPartyServerUrl: (url: string) => void;
  createParty: (hostName: string, maxMembers: number) => void;
  joinParty: (code: string, nickname: string) => boolean;
  leaveParty: () => void;
  togglePartyHostOnly: () => void;

  // Toast notice
  notice: string | null;
  showNotice: (msg: string) => void;
}

const PlayerContext = createContext<PlayerContextValue | null>(null);

export const PlayerProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [localSongs, setLocalSongs] = useState<Song[]>([]);
  const [routeStack, setRouteStack] = useState<AppRoute[]>([{ kind: 'tab', tab: 'home' }]);
  const route = routeStack[routeStack.length - 1];
  const activeTab = useMemo<TabId>(() => {
    for (let i = routeStack.length - 1; i >= 0; i--) {
      const r = routeStack[i];
      if (r.kind === 'tab') return r.tab;
    }
    return 'home';
  }, [routeStack]);

  const [queue, setQueue] = useState<Song[]>(() =>
    SONGS.map((s, idx) => ({ ...s, queueTier: 'CONTEXT', queueEntryId: `init-${idx}` })),
  );
  const [queueIndex, setQueueIndex] = useState(0);
  const [isPlaying, setIsPlaying] = useState(false);
  const [positionSec, setPositionSec] = useState(0);
  const [shuffle, setShuffle] = useState(false);
  const [repeat, setRepeat] = useState<RepeatMode>('OFF');
  const [volume, setVolumeState] = useState(0.78);
  const [sleepTimerSec, setSleepTimerSec] = useState<number | null>(null);
  const [playerOpen, setPlayerOpenState] = useState(false);
  const [playerPanel, setPlayerPanel] = useState<'artwork' | 'lyrics' | 'queue'>('artwork');

  const [likedIds, setLikedIds] = useState<Set<string>>(
    () => new Set(readStorage<string[]>(STORAGE_KEYS.likes, ['bc-glass-cathedral', 'bc-ruby-club', 'bc-tide-line'])),
  );
  const [downloadedIds, setDownloadedIds] = useState<Set<string>>(
    () => new Set(readStorage<string[]>(STORAGE_KEYS.downloads, SONGS.filter((s) => s.downloaded).map((s) => s.videoId))),
  );
  const [playlists, setPlaylists] = useState<UserPlaylist[]>(
    () => readStorage<UserPlaylist[]>(STORAGE_KEYS.playlists, DEFAULT_USER_PLAYLISTS),
  );
  const [history, setHistory] = useState<ListeningEntry[]>(
    () => readStorage<ListeningEntry[]>(STORAGE_KEYS.history, INITIAL_LISTENING_HISTORY),
  );
  const [recentSearches, setRecentSearches] = useState<string[]>(
    () => readStorage<string[]>(STORAGE_KEYS.recentSearches, ['Kieran Hale', 'Jazz', 'FLAC']),
  );
  const [equalizer, setEqualizer] = useState<EqualizerState>(
    () => readStorage<EqualizerState>(STORAGE_KEYS.eq, DEFAULT_EQ),
  );
  const [settings, setSettings] = useState<AppSettingsState>(
    () => ({ ...DEFAULT_SETTINGS, ...readStorage<Partial<AppSettingsState>>(STORAGE_KEYS.settings, {}) }),
  );
  const [sources, setSources] = useState<SourceEntry[]>(
    () => readStorage<SourceEntry[]>(STORAGE_KEYS.sources, DEFAULT_SOURCES),
  );
  const [partyServerUrl, setPartyServerUrl] = useState('https://bitchord-listen-together.onrender.com');
  const [party, setParty] = useState<PartySession | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const noticeTimer = useRef<number | null>(null);
  const entryCounter = useRef(100);

  const allSongs = useMemo(() => [...localSongs, ...SONGS], [localSongs]);
  const songMap = useMemo(
    () => Object.fromEntries(allSongs.map((s) => [s.videoId, s])),
    [allSongs],
  );
  const currentSong = queue[queueIndex] ?? null;
  const durationSec = currentSong?.durationSec ?? 200;

  const showNotice = useCallback((msg: string) => {
    setNotice(msg);
    if (noticeTimer.current !== null) window.clearTimeout(noticeTimer.current);
    noticeTimer.current = window.setTimeout(() => setNotice(null), 2600);
  }, []);

  // Theme sync to <html> class
  useEffect(() => {
    const root = document.documentElement;
    if (settings.theme === 'DARK') {
      root.classList.add('dark');
    } else {
      root.classList.remove('dark');
    }
    writeStorage(STORAGE_KEYS.settings, settings);
  }, [settings]);

  // Persist slices
  useEffect(() => writeStorage(STORAGE_KEYS.eq, equalizer), [equalizer]);
  useEffect(() => writeStorage(STORAGE_KEYS.likes, Array.from(likedIds)), [likedIds]);
  useEffect(() => writeStorage(STORAGE_KEYS.downloads, Array.from(downloadedIds)), [downloadedIds]);
  useEffect(() => writeStorage(STORAGE_KEYS.playlists, playlists), [playlists]);
  useEffect(() => writeStorage(STORAGE_KEYS.history, history), [history]);
  useEffect(() => writeStorage(STORAGE_KEYS.sources, sources), [sources]);
  useEffect(() => writeStorage(STORAGE_KEYS.recentSearches, recentSearches), [recentSearches]);

  // Sync audio DSP processors
  useEffect(() => {
    audioEngine.applyEqualizer(equalizer);
  }, [equalizer]);

  useEffect(() => {
    audioEngine.applySpatial(settings.spatialAudio || settings.dolbyAtmos);
  }, [settings.spatialAudio, settings.dolbyAtmos]);

  useEffect(() => {
    audioEngine.applyKaraoke(settings.karaokeVocalCut);
  }, [settings.karaokeVocalCut]);

  useEffect(() => {
    audioEngine.setVolume(volume);
  }, [volume]);

  const recordListen = useCallback((song: Song) => {
    setHistory((prev) => {
      const top = prev[0];
      if (top && top.songId === song.videoId && Date.now() - top.playedAt < 15000) {
        return prev;
      }
      return [{ songId: song.videoId, playedAt: Date.now(), durationMs: song.durationSec * 1000 }, ...prev].slice(0, 200);
    });
  }, []);

  const nextTrack = useCallback(() => {
    if (queue.length === 0) return;
    if (repeat === 'ONE' && currentSong) {
      setPositionSec(0);
      audioEngine.play(currentSong, 0);
      setIsPlaying(true);
      return;
    }
    let nextIdx = queueIndex + 1;
    if (shuffle && queue.length > 1) {
      nextIdx = (queueIndex + 1 + Math.floor(Math.random() * (queue.length - 1))) % queue.length;
    } else if (nextIdx >= queue.length) {
      if (repeat === 'ALL' || settings.autoplay) {
        nextIdx = 0;
      } else {
        setIsPlaying(false);
        audioEngine.pause();
        return;
      }
    }
    const target = queue[nextIdx];
    setQueueIndex(nextIdx);
    setPositionSec(0);
    setIsPlaying(true);
    audioEngine.play(target, 0);
    recordListen(target);
  }, [currentSong, queue, queueIndex, repeat, shuffle, settings.autoplay, recordListen]);

  // Playback progress & sleep timer
  useEffect(() => {
    if (!isPlaying || !currentSong) return;
    const id = window.setInterval(() => {
      setPositionSec((prev) => {
        const next = prev + 0.25;
        if (next >= currentSong.durationSec) {
          window.setTimeout(nextTrack, 0);
          return 0;
        }
        return next;
      });
    }, 250);
    return () => window.clearInterval(id);
  }, [isPlaying, currentSong, nextTrack]);

  useEffect(() => {
    if (sleepTimerSec === null) return;
    const id = window.setInterval(() => {
      setSleepTimerSec((prev) => {
        if (prev === null) return null;
        if (prev <= 1) {
          audioEngine.pause();
          setIsPlaying(false);
          showNotice('Sleep timer ended');
          return null;
        }
        return prev - 1;
      });
    }, 1000);
    return () => window.clearInterval(id);
  }, [sleepTimerSec, showNotice]);

  // Keep party session state mirrored
  useEffect(() => {
    if (!party || !currentSong) return;
    setParty((prev) =>
      prev
        ? {
            ...prev,
            currentSongId: currentSong.videoId,
            isPlaying,
            positionSec,
          }
        : null,
    );
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [currentSong?.videoId, isPlaying]);

  const navigate = useCallback((next: AppRoute) => {
    setRouteStack((prev) => {
      const top = prev[prev.length - 1];
      if (JSON.stringify(top) === JSON.stringify(next)) return prev;
      return [...prev, next];
    });
  }, []);

  const selectTab = useCallback((tab: TabId) => {
    setRouteStack([{ kind: 'tab', tab }]);
  }, []);

  const goBack = useCallback(() => {
    setRouteStack((prev) => (prev.length > 1 ? prev.slice(0, -1) : prev));
  }, []);

  const setPlayerOpen = useCallback((open: boolean, panel?: 'artwork' | 'lyrics' | 'queue') => {
    setPlayerOpenState(open);
    if (panel) setPlayerPanel(panel);
  }, []);

  const playSong = useCallback(
    (song: Song, contextList?: Song[], sourceLabel?: string) => {
      const list = contextList && contextList.length > 0 ? contextList : queue;
      const stamped = list.map((item) => ({
        ...item,
        queueTier: item.queueTier ?? 'CONTEXT',
        queueEntryId: item.queueEntryId ?? `q-${entryCounter.current++}`,
        playbackSource: sourceLabel ?? item.playbackSource,
      }));
      let idx = stamped.findIndex((s) => s.videoId === song.videoId);
      if (idx === -1) {
        stamped.unshift({
          ...song,
          queueTier: 'CONTEXT',
          queueEntryId: `q-${entryCounter.current++}`,
          playbackSource: sourceLabel ?? song.playbackSource,
        });
        idx = 0;
      }
      setQueue(stamped);
      setQueueIndex(idx);
      setPositionSec(0);
      setIsPlaying(true);
      audioEngine.play(stamped[idx], 0);
      recordListen(stamped[idx]);
    },
    [queue, recordListen],
  );

  const playQueueIndex = useCallback(
    (idx: number) => {
      const target = queue[idx];
      if (!target) return;
      setQueueIndex(idx);
      setPositionSec(0);
      setIsPlaying(true);
      audioEngine.play(target, 0);
      recordListen(target);
    },
    [queue, recordListen],
  );

  const togglePlay = useCallback(() => {
    if (!currentSong) return;
    if (isPlaying) {
      audioEngine.pause();
      setIsPlaying(false);
    } else {
      audioEngine.play(currentSong, positionSec);
      setIsPlaying(true);
    }
  }, [currentSong, isPlaying, positionSec]);

  const seek = useCallback((sec: number) => {
    const clamped = Math.max(0, Math.min(durationSec, sec));
    setPositionSec(clamped);
    audioEngine.seek(clamped);
  }, [durationSec]);

  const prevTrack = useCallback(() => {
    if (positionSec > 4 || queue.length === 0) {
      seek(0);
      return;
    }
    const prevIdx = (queueIndex - 1 + queue.length) % queue.length;
    const target = queue[prevIdx];
    setQueueIndex(prevIdx);
    setPositionSec(0);
    setIsPlaying(true);
    audioEngine.play(target, 0);
    recordListen(target);
  }, [positionSec, queue, queueIndex, seek, recordListen]);

  const toggleShuffle = useCallback(() => {
    setShuffle((prev) => {
      showNotice(!prev ? 'Shuffle on' : 'Shuffle off');
      return !prev;
    });
  }, [showNotice]);

  const cycleRepeat = useCallback(() => {
    setRepeat((prev) => {
      const next: RepeatMode = prev === 'OFF' ? 'ALL' : prev === 'ALL' ? 'ONE' : 'OFF';
      showNotice(next === 'OFF' ? 'Repeat off' : next === 'ALL' ? 'Repeat all' : 'Repeat one');
      return next;
    });
  }, [showNotice]);

  const setVolume = useCallback((v: number) => {
    setVolumeState(Math.max(0, Math.min(1, v)));
  }, []);

  const setSleepTimer = useCallback(
    (minutes: number | null) => {
      if (minutes === null) {
        setSleepTimerSec(null);
        showNotice('Sleep timer cleared');
      } else {
        setSleepTimerSec(minutes * 60);
        showNotice(`Sleep timer set for ${minutes} min`);
      }
    },
    [showNotice],
  );

  const playNext = useCallback(
    (song: Song) => {
      setQueue((prev) => {
        const entry: Song = {
          ...song,
          queueTier: 'USER_QUEUE',
          queueEntryId: `u-${entryCounter.current++}`,
        };
        const copy = [...prev];
        copy.splice(queueIndex + 1, 0, entry);
        return copy;
      });
      showNotice(`Playing "${song.title}" next`);
    },
    [queueIndex, showNotice],
  );

  const addToQueue = useCallback(
    (song: Song) => {
      setQueue((prev) => [
        ...prev,
        {
          ...song,
          queueTier: 'USER_QUEUE',
          queueEntryId: `u-${entryCounter.current++}`,
        },
      ]);
      showNotice(`Added "${song.title}" to queue`);
    },
    [showNotice],
  );

  const removeFromQueue = useCallback(
    (index: number) => {
      setQueue((prev) => {
        if (prev.length <= 1) return prev;
        const copy = prev.filter((_, i) => i !== index);
        if (index < queueIndex) {
          setQueueIndex((q) => Math.max(0, q - 1));
        } else if (index === queueIndex) {
          setQueueIndex((q) => Math.min(copy.length - 1, q));
        }
        return copy;
      });
    },
    [queueIndex],
  );

  const moveQueueItem = useCallback(
    (from: number, to: number) => {
      setQueue((prev) => {
        if (from === to || to < 0 || to >= prev.length) return prev;
        const copy = [...prev];
        const [moved] = copy.splice(from, 1);
        copy.splice(to, 0, moved);
        if (from === queueIndex) {
          setQueueIndex(to);
        } else if (from < queueIndex && to >= queueIndex) {
          setQueueIndex((q) => q - 1);
        } else if (from > queueIndex && to <= queueIndex) {
          setQueueIndex((q) => q + 1);
        }
        return copy;
      });
    },
    [queueIndex],
  );

  const clearUpcomingQueue = useCallback(() => {
    setQueue((prev) => prev.slice(0, queueIndex + 1));
    showNotice('Cleared upcoming queue');
  }, [queueIndex, showNotice]);

  const addLocalFiles = useCallback(
    (files: FileList) => {
      const added: Song[] = [];
      Array.from(files).forEach((file, idx) => {
        if (!file.type.startsWith('audio/') && !/\.(mp3|flac|wav|m4a|ogg|aac)$/i.test(file.name)) {
          return;
        }
        const url = URL.createObjectURL(file);
        const cleanName = file.name.replace(/\.[^.]+$/, '');
        const isFlac = /\.flac$/i.test(file.name);
        const song: Song = {
          videoId: `local-${Date.now()}-${idx}`,
          title: cleanName,
          artist: 'Local File',
          albumName: 'On Device',
          genre: 'Local',
          year: new Date().getFullYear(),
          durationSec: 210,
          durationText: formatDuration(210),
          accentColor: '#6E6E73',
          accentSecondary: '#1C1C1E',
          sourceQuality: isFlac ? 'LOSSLESS' : 'HIGH',
          sampleRateHz: isFlac ? 48000 : 44100,
          bitDepth: isFlac ? 24 : 16,
          codecLabel: isFlac ? 'FLAC Local' : file.name.split('.').pop()?.toUpperCase() ?? 'AUDIO',
          localObjectUrl: url,
          isLocalFile: true,
          lyrics: [{ timeMs: 0, text: 'Local audio file loaded from your device' }],
          synth: SONGS[0].synth,
        };
        added.push(song);

        const tempAudio = new Audio(url);
        tempAudio.addEventListener('loadedmetadata', () => {
          if (Number.isFinite(tempAudio.duration) && tempAudio.duration > 0) {
            const dur = Math.floor(tempAudio.duration);
            setLocalSongs((prev) =>
              prev.map((s) =>
                s.videoId === song.videoId ? { ...s, durationSec: dur, durationText: formatDuration(dur) } : s,
              ),
            );
          }
        });
      });

      if (added.length > 0) {
        setLocalSongs((prev) => [...added, ...prev]);
        showNotice(`Imported ${added.length} local track${added.length > 1 ? 's' : ''}`);
      } else {
        showNotice('No supported audio files selected');
      }
    },
    [showNotice],
  );

  const toggleLike = useCallback(
    (songId: string) => {
      setLikedIds((prev) => {
        const next = new Set(prev);
        if (next.has(songId)) {
          next.delete(songId);
          showNotice('Removed from Liked Songs');
        } else {
          next.add(songId);
          showNotice('Added to Liked Songs');
        }
        return next;
      });
    },
    [showNotice],
  );

  const toggleDownload = useCallback(
    (songId: string) => {
      setDownloadedIds((prev) => {
        const next = new Set(prev);
        if (next.has(songId)) {
          next.delete(songId);
          showNotice('Removed offline copy');
        } else {
          next.add(songId);
          showNotice('Saved to Downloads');
        }
        return next;
      });
    },
    [showNotice],
  );

  const createPlaylist = useCallback(
    (title: string, songIds: string[] = []): UserPlaylist => {
      const clean = title.trim() || 'New Playlist';
      const pl: UserPlaylist = {
        playlistId: `pl-${Date.now()}`,
        title: clean,
        subtitle: `${songIds.length} song${songIds.length === 1 ? '' : 's'} · Created on this device`,
        songIds,
        createdAt: Date.now(),
        accentColor: '#FA233B',
        accentSecondary: '#1C1C1E',
      };
      setPlaylists((prev) => [pl, ...prev]);
      showNotice(`Created "${clean}"`);
      return pl;
    },
    [showNotice],
  );

  const deletePlaylist = useCallback(
    (playlistId: string) => {
      setPlaylists((prev) => prev.filter((p) => p.playlistId !== playlistId));
      showNotice('Playlist deleted');
    },
    [showNotice],
  );

  const addSongToPlaylist = useCallback(
    (playlistId: string, songId: string) => {
      setPlaylists((prev) =>
        prev.map((p) => {
          if (p.playlistId !== playlistId) return p;
          if (p.songIds.includes(songId)) return p;
          const nextIds = [...p.songIds, songId];
          return {
            ...p,
            songIds: nextIds,
            subtitle: `${nextIds.length} song${nextIds.length === 1 ? '' : 's'} · Created on this device`,
          };
        }),
      );
      showNotice('Added to playlist');
    },
    [showNotice],
  );

  const removeSongFromPlaylist = useCallback((playlistId: string, songId: string) => {
    setPlaylists((prev) =>
      prev.map((p) => {
        if (p.playlistId !== playlistId) return p;
        const nextIds = p.songIds.filter((id) => id !== songId);
        return {
          ...p,
          songIds: nextIds,
          subtitle: `${nextIds.length} song${nextIds.length === 1 ? '' : 's'} · Created on this device`,
        };
      }),
    );
  }, []);

  const togglePinPlaylist = useCallback((playlistId: string) => {
    setPlaylists((prev) =>
      prev.map((p) => (p.playlistId === playlistId ? { ...p, pinned: !p.pinned } : p)),
    );
  }, []);

  const clearHistory = useCallback(() => {
    setHistory([]);
    showNotice('Listening history cleared');
  }, [showNotice]);

  const addRecentSearch = useCallback((q: string) => {
    const clean = q.trim();
    if (!clean) return;
    setRecentSearches((prev) => [clean, ...prev.filter((item) => item.toLowerCase() !== clean.toLowerCase())].slice(0, 8));
  }, []);

  const clearRecentSearches = useCallback(() => {
    setRecentSearches([]);
  }, []);

  const updateEqualizer = useCallback((patch: Partial<EqualizerState>) => {
    setEqualizer((prev) => ({ ...prev, ...patch }));
  }, []);

  const setEqualizerPreset = useCallback((presetId: string) => {
    const preset = EQUALIZER_PRESETS.find((p) => p.id === presetId);
    if (!preset) return;
    setEqualizer((prev) => ({
      ...prev,
      preset: preset.id,
      bandsDb: [...preset.bandsDb],
    }));
  }, []);

  const setEqualizerBands = useCallback((bands: number[]) => {
    setEqualizer((prev) => ({
      ...prev,
      bandsDb: bands,
      preset: matchingPresetId(bands),
    }));
  }, []);

  const updateSettings = useCallback((patch: Partial<AppSettingsState>) => {
    setSettings((prev) => ({ ...prev, ...patch }));
  }, []);

  const resetHomeSections = useCallback(() => {
    setSettings((prev) => ({ ...prev, homeSections: DEFAULT_HOME_SECTIONS }));
    showNotice('Home layout restored');
  }, [showNotice]);

  const exportBackupJson = useCallback(() => {
    const payload = {
      app: 'BitChord',
      version: '1.11.1',
      exportedAt: new Date().toISOString(),
      settings,
      equalizer,
      likedIds: Array.from(likedIds),
      downloadedIds: Array.from(downloadedIds),
      playlists,
      history,
      sources,
    };
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `bitchord-backup-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
    showNotice('Backup exported as JSON');
  }, [settings, equalizer, likedIds, downloadedIds, playlists, history, sources, showNotice]);

  const importBackupJson = useCallback(
    async (file: File): Promise<boolean> => {
      try {
        const text = await file.text();
        const data = JSON.parse(text) as Partial<{
          settings: AppSettingsState;
          equalizer: EqualizerState;
          likedIds: string[];
          downloadedIds: string[];
          playlists: UserPlaylist[];
          history: ListeningEntry[];
          sources: SourceEntry[];
        }>;
        if (data.settings) setSettings((prev) => ({ ...prev, ...data.settings }));
        if (data.equalizer) setEqualizer((prev) => ({ ...prev, ...data.equalizer }));
        if (Array.isArray(data.likedIds)) setLikedIds(new Set(data.likedIds));
        if (Array.isArray(data.downloadedIds)) setDownloadedIds(new Set(data.downloadedIds));
        if (Array.isArray(data.playlists)) setPlaylists(data.playlists);
        if (Array.isArray(data.history)) setHistory(data.history);
        if (Array.isArray(data.sources)) setSources(data.sources);
        showNotice('Backup imported successfully');
        return true;
      } catch {
        showNotice('Invalid backup file');
        return false;
      }
    },
    [showNotice],
  );

  const toggleSource = useCallback((id: string) => {
    setSources((prev) =>
      prev.map((s) =>
        s.id === id
          ? {
              ...s,
              enabled: !s.enabled,
              status: !s.enabled ? (s.url ? 'CONNECTED' : 'UNCONFIGURED') : 'STANDBY',
            }
          : s,
      ),
    );
  }, []);

  const updateSource = useCallback((id: string, patch: Partial<SourceEntry>) => {
    setSources((prev) =>
      prev.map((s) => {
        if (s.id !== id) return s;
        const merged = { ...s, ...patch };
        if (patch.url !== undefined) {
          merged.status = merged.url.trim() ? (merged.enabled ? 'CONNECTED' : 'STANDBY') : 'UNCONFIGURED';
        }
        return merged;
      }),
    );
  }, []);

  const addAddonSource = useCallback(
    (name: string, url: string) => {
      const cleanName = name.trim();
      const cleanUrl = url.trim();
      if (!cleanName || !cleanUrl) return;
      const entry: SourceEntry = {
        id: `addon-${Date.now()}`,
        name: cleanName,
        kind: 'ADDON',
        url: cleanUrl,
        enabled: true,
        quality: 'LOSSLESS',
        status: 'CONNECTED',
        note: 'Custom JSON addon source',
      };
      setSources((prev) => [entry, ...prev]);
      showNotice(`Added source "${cleanName}"`);
    },
    [showNotice],
  );

  const removeSource = useCallback(
    (id: string) => {
      setSources((prev) => prev.filter((s) => s.id !== id));
      showNotice('Removed source');
    },
    [showNotice],
  );

  const createParty = useCallback(
    (hostName: string, maxMembers: number) => {
      const name = hostName.trim() || 'Listener';
      const code = generatePartyCode();
      const initials = name
        .split(/\s+/)
        .map((w) => w[0])
        .join('')
        .slice(0, 2)
        .toUpperCase();
      setParty({
        code,
        serverUrl: partyServerUrl,
        hostName: name,
        maxMembers,
        members: [
          {
            id: 'host-1',
            name,
            role: 'HOST',
            initials: initials || 'BC',
            color: '#FA233B',
          },
        ],
        currentSongId: currentSong?.videoId ?? SONGS[0].videoId,
        isPlaying,
        positionSec,
        createdAt: Date.now(),
        hostOnlyControl: false,
        activity: [
          { id: `act-${Date.now()}`, text: `${name} created party ${code}`, time: Date.now() },
        ],
      });
      showNotice(`Party ${code} created`);
    },
    [partyServerUrl, currentSong, isPlaying, positionSec, showNotice],
  );

  const joinParty = useCallback(
    (code: string, nickname: string): boolean => {
      const cleanCode = code.trim().toUpperCase().replace(/[^A-Z0-9]/g, '');
      if (cleanCode.length < 4) {
        showNotice('Enter a valid party code');
        return false;
      }
      const name = nickname.trim() || 'Guest';
      const initials = name
        .split(/\s+/)
        .map((w) => w[0])
        .join('')
        .slice(0, 2)
        .toUpperCase();
      setParty({
        code: cleanCode,
        serverUrl: partyServerUrl,
        hostName: 'Alex Mercer',
        maxMembers: 5,
        members: [
          { id: 'host-remote', name: 'Alex Mercer', role: 'HOST', initials: 'AM', color: '#3C6E9C' },
          { id: 'guest-me', name, role: 'GUEST', initials: initials || 'GU', color: '#FA233B' },
        ],
        currentSongId: currentSong?.videoId ?? SONGS[0].videoId,
        isPlaying,
        positionSec,
        createdAt: Date.now(),
        hostOnlyControl: false,
        activity: [
          { id: `act-${Date.now()}`, text: `${name} joined party ${cleanCode}`, time: Date.now() },
        ],
      });
      showNotice(`Joined party ${cleanCode}`);
      return true;
    },
    [partyServerUrl, currentSong, isPlaying, positionSec, showNotice],
  );

  const leaveParty = useCallback(() => {
    setParty(null);
    showNotice('Left party');
  }, [showNotice]);

  const togglePartyHostOnly = useCallback(() => {
    setParty((prev) => (prev ? { ...prev, hostOnlyControl: !prev.hostOnlyControl } : null));
  }, []);

  const value: PlayerContextValue = {
    allSongs,
    songMap,
    localSongs,
    addLocalFiles,
    route,
    activeTab,
    canGoBack: routeStack.length > 1,
    navigate,
    selectTab,
    goBack,
    queue,
    queueIndex,
    currentSong,
    isPlaying,
    positionSec,
    durationSec,
    shuffle,
    repeat,
    volume,
    sleepTimerSec,
    playerOpen,
    playerPanel,
    setPlayerOpen,
    setPlayerPanel,
    playSong,
    playQueueIndex,
    togglePlay,
    seek,
    nextTrack,
    prevTrack,
    toggleShuffle,
    cycleRepeat,
    setVolume,
    setSleepTimer,
    playNext,
    addToQueue,
    removeFromQueue,
    moveQueueItem,
    clearUpcomingQueue,
    likedIds,
    toggleLike,
    downloadedIds,
    toggleDownload,
    playlists,
    createPlaylist,
    deletePlaylist,
    addSongToPlaylist,
    removeSongFromPlaylist,
    togglePinPlaylist,
    history,
    clearHistory,
    recentSearches,
    addRecentSearch,
    clearRecentSearches,
    equalizer,
    updateEqualizer,
    setEqualizerPreset,
    setEqualizerBands,
    settings,
    updateSettings,
    resetHomeSections,
    exportBackupJson,
    importBackupJson,
    sources,
    toggleSource,
    updateSource,
    addAddonSource,
    removeSource,
    party,
    partyServerUrl,
    setPartyServerUrl,
    createParty,
    joinParty,
    leaveParty,
    togglePartyHostOnly,
    notice,
    showNotice,
  };

  return <PlayerContext.Provider value={value}>{children}</PlayerContext.Provider>;
};

// eslint-disable-next-line react-refresh/only-export-components
export function usePlayer(): PlayerContextValue {
  const ctx = useContext(PlayerContext);
  if (!ctx) throw new Error('usePlayer must be used inside PlayerProvider');
  return ctx;
}
