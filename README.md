# BitChord (Web)

A React + Vite + TypeScript rewrite of the **BitChord** Android music player, preserving its Liquid Glass visual identity, pure black dark mode / light mode, 10-slot parametric equalizer, synced lyrics, listening replay statistics, local audio playback, sources management, and Listen Together party rooms.

## Features Ported

- **Navigation & Shell**: 5 primary tabs (**Home**, **Explore**, **Radio**, **Library**, **Search**) with a responsive desktop sidebar and floating Liquid Glass mobile bottom tab bar + mini player pill.
- **Web Audio Playback Engine**: Real-time harmonic synthesis for the built-in catalog plus full local file playback (`MP3`, `FLAC`, `WAV`, `M4A`, `OGG`) routed through a live Web Audio API 10-slot `BiquadFilterNode` cascade, preamp make-up gain, spatial widening, karaoke vocal cut filter, stereo panner balance, and peak limiter.
- **Now Playing**: Full-screen ambient artwork mesh player with live frequency visualizer bars, synced clickable lyrics (with optional translations and timing offset), shareable lyric quote card, tiered queue management (reorder, remove, clear upcoming), sleep timer, and audio pipeline readout.
- **Equalizer**: Faithful port of BitChord's **Dynamic** 11×11 Tone Pad (Broad/Focused Q tilt & contour) and **Manual** 7-band equalizer (60 Hz–14 kHz, 16 presets, live SVG frequency response curve, stereo balance).
- **Replay**: Listening stats aggregated from playback history across `This Week`, `This Month`, and `All Time` with Top Songs, Top Artists, Top Genres, and a shareable summary poster.
- **Listen Together**: Local simulation of party room creation, 6-character invite codes, host-only control toggle, member list, and synced playback readout.
- **Library, Sources & Settings**: Playlist CRUD with pinning, liked songs, offline downloads list, local file importer, history, configurable sources (YouTube Music, JioSaavn, WebDAV, SMB, custom addons), Dark/Light theme switcher, Home Layout reorder/visibility editor, and JSON backup export/import.

## Stubbed / Web Limitations

- **Native Android / Hardware Audio**: Exclusive USB DAC bit-perfect output, DSD decoding, Bluetooth codec control, Wear OS installer, Android Auto, and home screen widgets are omitted in the browser runtime.
- **External Backends**: YouTube Music/Spotify/Discord/Last.fm OAuth sign-in, WebDAV/SMB LAN connections, and live Listen Together WebSocket sync are represented locally in browser state / `localStorage`.

## Development

```bash
npm install
npm run dev
```

Runs on `http://0.0.0.0:3000`.
