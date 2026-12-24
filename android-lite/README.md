# BitChord Lite (Native Android)

Ultra-lightweight, bare-bones offline Android music player built with Kotlin, classic XML Views, and Android's native `android.media.MediaPlayer` — tuned for low-end devices (512 MB–1 GB RAM, Android 5.0+ / `minSdk = 21`).

## Targets & Footprint

| Setting | Value |
| --- | --- |
| `minSdk` | `21` (Android 5.0 Lollipop) |
| `targetSdk` | `34` (Android 14) |
| `compileSdk` | `35` (required by `androidx.core:core-ktx:1.16.0`) |
| AGP / Gradle / Kotlin | `8.7.3` / `8.9` / `2.0.21` |
| UI Stack | Classic XML Views (`LinearLayout`, `RelativeLayout`, `RecyclerView`) |
| Audio Engine | Built-in `android.media.MediaPlayer` inside a foreground `Service` |
| Playlists | Atomic JSON file (`filesDir/playlists.json`) via `org.json` |
| Album Art | **Off by default**; opt-in toggle in Settings (`RGB_565`, max 4 MB `LruCache`) |
| Release Shrinking | `isMinifyEnabled = true`, `isShrinkResources = true` (R8/ProGuard) |
| Network Permission | None (fully offline) |

### Pinned Dependencies (all `minSdk = 21`-compatible)
- `androidx.appcompat:appcompat:1.7.1`
- `androidx.core:core-ktx:1.16.0`
- `androidx.recyclerview:recyclerview:1.3.2`
- `androidx.media:media:1.7.0`

## Features Included
- Async `MediaStore` scanner for `MP3`, `M4A/AAC`, `FLAC`, `OGG`, and `WAV`.
- 3 flat tabs: **Songs**, **Folders** (with inline drill-down), and **Playlists** (create, rename, delete, add/remove songs).
- Instant in-memory search filtering by song title, artist, or folder name.
- Flat `#121212` dark theme with `#FA233B` accent, persistent bottom mini-player, and full-screen Now Playing screen (`SeekBar`, Previous / Play-Pause / Next, Shuffle, Repeat Off/All/One, **Up Next** queue dialog).
- Foreground `MusicService` with `MediaSessionCompat`, `NotificationCompat.MediaStyle` controls (Previous, Play/Pause, Next, Close), `AudioManager` focus handling (pause/duck/regain), `ACTION_AUDIO_BECOMING_NOISY` auto-pause, and `PARTIAL_WAKE_LOCK`.
- SeekBar polling stops automatically when paused or backgrounded.
- Runtime storage permission handling for Android 6.0+ (`READ_EXTERNAL_STORAGE` on API 23–32, `READ_MEDIA_AUDIO` on API 33+, optional `POST_NOTIFICATIONS` on API 33+) with install-time grant on Android 5.x.

## Project Structure
```text
android-lite/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradle/wrapper/gradle-wrapper.properties
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/bitchord/lite/
        │   ├── model/Models.kt
        │   ├── data/AppPrefs.kt
        │   ├── data/MusicRepository.kt
        │   ├── data/PlaylistStore.kt
        │   ├── data/ArtworkLoader.kt
        │   ├── service/MusicService.kt
        │   └── ui/
        │       ├── MainActivity.kt
        │       ├── PlayerActivity.kt
        │       ├── TrackAdapter.kt
        │       ├── FolderAdapter.kt
        │       └── PlaylistAdapter.kt
        └── res/
            ├── drawable/   (flat vector icons & selectors)
            ├── layout/     (activity_main, activity_player, item_*, dialog_settings)
            └── values/     (colors, strings, styles)
```

## How to Build the APK

> **Note**: This workspace runs a Node.js web environment without the Android SDK installed, so run the Gradle build locally in Android Studio or with the Android SDK CLI.

### Option A: Android Studio (Recommended)
1. Install **Android Studio** (Ladybug / 2024.2 or newer, bundled with JDK 17).
2. Open **SDK Manager** and install:
   - **Android SDK Platform 35** (`compileSdk = 35`)
   - **Android SDK Build-Tools 35.x**
3. Choose **File → Open…** and select the `android-lite/` folder.
4. Wait for **Gradle Sync** to finish (Android Studio automatically uses Gradle `8.9`).
5. Build APK:
   - **Debug APK**: **Build → Build Bundle(s) / APK(s) → Build APK(s)**
     Output: `app/build/outputs/apk/debug/app-debug.apk`
   - **Release APK (R8 shrunk, < 5 MB)**: **Build → Generate Signed Bundle / APK… → APK**, create or select your keystore, pick `release`, and click **Create**.
     Output: `app/build/outputs/apk/release/app-release.apk`

### Option B: Command Line (`./gradlew`)
Because binary wrapper files (`gradlew` / `gradle-wrapper.jar`) are omitted from source generation, generate them once with Gradle `8.9` (or run from Android Studio's terminal after syncing):

```bash
cd android-lite
gradle wrapper --gradle-version 8.9
./gradlew assembleDebug
./gradlew assembleRelease
```

On Windows PowerShell:
```powershell
cd android-lite
gradle wrapper --gradle-version 8.9
.\gradlew.bat assembleDebug
.\gradlew.bat assembleRelease
```

To install an unsigned release APK for quick local testing, add a signing config in `app/build.gradle.kts` or sign `app-release-unsigned.apk` with `apksigner`:
```bash
apksigner sign --ks my-release-key.jks app/build/outputs/apk/release/app-release-unsigned.apk
```
