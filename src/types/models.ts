export type TabId = 'home' | 'explore' | 'radio' | 'library' | 'search';

export type QueueTier = 'USER_QUEUE' | 'CONTEXT' | 'AUTOPLAY';

export type BrowseType = 'ALBUM' | 'ARTIST' | 'PLAYLIST' | 'OTHER';

export type ShelfLayout = 'CARDS' | 'LIST' | 'VIDEO';

export type RepeatMode = 'OFF' | 'ALL' | 'ONE';

export type ThemeMode = 'DARK' | 'LIGHT';

export type EqualizerMode = 'DYNAMIC' | 'MANUAL';

export type AudioQuality = 'LOW' | 'HIGH' | 'LOSSLESS' | 'HI_RES';

export type SearchFilter = 'ALL' | 'SONGS' | 'ALBUMS' | 'ARTISTS' | 'PLAYLISTS';

export type ReplayPeriod = 'THIS_WEEK' | 'THIS_MONTH' | 'ALL_TIME';

export type AppRoute =
  | { kind: 'tab'; tab: TabId }
  | { kind: 'detail'; browseId: string }
  | { kind: 'equalizer' }
  | { kind: 'replay' }
  | { kind: 'listen_together' }
  | { kind: 'history' }
  | { kind: 'downloads' }
  | { kind: 'local_music' }
  | { kind: 'sources' }
  | { kind: 'settings' };

export interface ArtistRef {
  name: string;
  browseId?: string;
}

export interface LyricLine {
  timeMs: number;
  text: string;
  translation?: string;
}

export interface SynthRecipe {
  rootMidi: number;
  scaleIntervals: number[];
  progression: number[];
  bpm: number;
  style: 'ambient' | 'electronic' | 'dream' | 'piano' | 'jazz' | 'rhythm';
  brightness: number;
}

export interface Song {
  videoId: string;
  title: string;
  artist: string;
  artistId?: string;
  artists?: ArtistRef[];
  albumId?: string;
  albumName?: string;
  genre: string;
  year: number;
  durationSec: number;
  durationText: string;
  thumbnailUrl?: string;
  accentColor: string;
  accentSecondary: string;
  isExplicit?: boolean;
  sourceQuality: 'LOSSLESS' | 'HIGH' | 'LOW';
  sourceHiRes?: boolean;
  sampleRateHz: number;
  bitDepth: number;
  codecLabel: string;
  queueTier?: QueueTier;
  queueEntryId?: string;
  localObjectUrl?: string;
  isLocalFile?: boolean;
  downloaded?: boolean;
  lyrics: LyricLine[];
  synth: SynthRecipe;
  playbackSource?: string;
}

export interface ShelfItem {
  id: string;
  title: string;
  subtitle: string;
  thumbnailUrl?: string;
  accentColor: string;
  accentSecondary: string;
  videoId?: string;
  browseId?: string;
  isVideo?: boolean;
}

export interface HomeShelf {
  key: string;
  title: string;
  subtitle: string;
  layout: ShelfLayout;
  items: ShelfItem[];
}

export interface DetailCollection {
  browseId: string;
  type: BrowseType;
  title: string;
  subtitle: string;
  description: string;
  year?: number;
  thumbnailUrl?: string;
  accentColor: string;
  accentSecondary: string;
  songIds: string[];
  monthlyListeners?: string;
}

export interface MoodGenreItem {
  id: string;
  title: string;
  subtitle: string;
  stripeColor: string;
  browseId: string;
}

export interface UserPlaylist {
  playlistId: string;
  title: string;
  subtitle: string;
  songIds: string[];
  createdAt: number;
  accentColor: string;
  accentSecondary: string;
  pinned?: boolean;
}

export interface ListeningEntry {
  songId: string;
  playedAt: number;
  durationMs: number;
}

export interface HomeSectionPref {
  key: string;
  title: string;
  visible: boolean;
}

export interface SourceEntry {
  id: string;
  name: string;
  kind: 'YOUTUBE' | 'JIOSAAVN' | 'ADDON' | 'WEBDAV' | 'SMB';
  url: string;
  enabled: boolean;
  quality: AudioQuality;
  status: 'CONNECTED' | 'STANDBY' | 'UNCONFIGURED';
  note: string;
}

export interface PartyMember {
  id: string;
  name: string;
  role: 'HOST' | 'GUEST';
  initials: string;
  color: string;
}

export interface PartySession {
  code: string;
  serverUrl: string;
  hostName: string;
  maxMembers: number;
  members: PartyMember[];
  currentSongId: string;
  isPlaying: boolean;
  positionSec: number;
  createdAt: number;
  hostOnlyControl: boolean;
  activity: { id: string; text: string; time: number }[];
}

export interface EqualizerState {
  enabled: boolean;
  mode: EqualizerMode;
  preset: string;
  bandsDb: number[];
  toneX: number;
  toneY: number;
  focused: boolean;
  balance: number;
}

export interface AppSettingsState {
  theme: ThemeMode;
  audioQualityWifi: AudioQuality;
  audioQualityCellular: AudioQuality;
  losslessPreferred: boolean;
  spatialAudio: boolean;
  dolbyAtmos: boolean;
  karaokeVocalCut: boolean;
  crossfadeSec: number;
  animatedCanvas: boolean;
  showLyricsTranslation: boolean;
  lyricsOffsetMs: number;
  autoplay: boolean;
  lastfmUsername: string;
  discordRpcEnabled: boolean;
  scrobblingEnabled: boolean;
  homeSections: HomeSectionPref[];
}

export function formatDuration(seconds: number): string {
  const safe = Math.max(0, Math.floor(seconds));
  const m = Math.floor(safe / 60);
  const s = safe % 60;
  return `${m}:${s.toString().padStart(2, '0')}`;
}
