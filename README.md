# BitChord (Lite Music Player)

A stripped-down, offline-only Android music player built with Kotlin and Jetpack Compose, supporting **Android 5.0 (API 21) through Android 6.0.1 (API 23) and newer**. All streaming, equalizer, lyrics, social, stats, and synthesizer extras have been removed so the app focuses purely on fast, reliable local music playback.

## Highlights

- **Wide Legacy Support**: `minSdk = 21` (Android 5.0, 5.1, 6.0, 6.0.1+).
- **Offline Only**: Zero `INTERNET` permission and zero broad storage permissions — import `MP3`, `M4A/AAC`, `FLAC`, `OGG`, or `WAV` files via Android's document picker (or open any audio file directly from a file manager).
- **Lean Music Library**: 3 clean tabs — **Songs**, **Folders** (inline drill-down), and **Playlists** (create, rename, delete, add/remove tracks) — with instant search filtering.
- **Reliable Background Playback**: Foreground `MusicService` powered by Android's built-in `MediaPlayer`, `MediaSessionCompat`, media notification controls (Previous, Play/Pause, Next, Close), audio focus handling, headphone-unplug auto-pause, and `PARTIAL_WAKE_LOCK`.
- **Full-Screen Now Playing**: Embedded album art (`RGB_565` with a strict 4 MB LRU cache), seek bar, Shuffle, Previous / Play-Pause / Next, Repeat (Off / All / One), and reorderable **Up Next** queue.
- **Lightweight Footprint**: Removed unused bundled artwork (~4.6 MB), `kotlinx.serialization`, and `material-icons-extended` in favor of built-in `org.json` and tiny vector drawables.

## Build

Requires JDK 21 and Android SDK 36:

```bash
./gradlew :app:assembleDebug
```
