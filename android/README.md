# Flixisx for Android

Stream personal music and movies from Google Drive or Backblaze, organize your library, and build playlists. Kotlin Multiplatform shares the library models and Ficxus API contract with Flixisx for the web.

## Stack
Kotlin · Jetpack Compose (Material 3) · OkHttp · org.json · Gradle Kotlin DSL, `minSdk 26`.
Extra for a music app: **Media3 ExoPlayer + MediaSession** (background playback, lock-screen / notification controls) and **Coil** (cover art).

## Architecture
Compose UI → `Vm` (library state, uploads, toasts, undo-able delete, last-synced cache in SharedPreferences) → `Api` (shared `LibraryApi` and Android OkHttp transport) → Ficxus server `/api/flixisx`.
`Playback` wraps one process-wide ExoPlayer (`PlayerHolder`) shared with `PlaybackService`.

| File | What |
|---|---|
| `Theme.kt` | Design tokens from the exported `DESIGN.md`, Plus Jakarta Sans + Inter |
| `Data.kt` | Android HTTP transport, upload with progress, and `Prefs` |
| `Player.kt` | `PlaybackService`, `Playback` (queue, shuffle, repeat, seek, reorder) |
| `Vm.kt` | App state & actions |
| `Components.kt` / `Sheets.kt` | Cover art, rows, mini-player, toast, bottom sheets & dialogs |
| `Screens.kt` | Home, Library (tabs, sort, filter, multi-select), Playlists, Search, Settings |
| `Detail.kt` | Playlist / Folder / Artist / Album detail, drag-to-reorder |
| `Upload.kt`, `NowPlaying.kt` | Upload queue, full-screen player + queue |

## YouTube Music

The YouTube tab browses genres and searches for songs, music videos, albums, playlists, and artists. It plays public on-demand tracks directly in the shared Media3 audio player.

Start with [YouTubeMusicAdapter.kt](app/src/main/java/com/muxics/app/YouTubeMusicAdapter.kt) when YouTube changes. The adapter owns search filters, result mapping, pagination, and temporary stream URLs. Set or replace the implementation in [Auth.kt](app/src/main/java/com/muxics/app/Auth.kt). Update the pinned [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) version in [app/build.gradle.kts](app/build.gradle.kts), then check that searches, album and playlist pages, and playback still work.

NewPipe Extractor is licensed under GPL-3.0-or-later.

## Server endpoints

Ficxus serves the Flixisx library, OAuth links, uploads, and playback under `/api/flixisx`. The Android and web clients share the library requests in [LibraryApi.kt](../shared/src/commonMain/kotlin/com/muxics/app/LibraryApi.kt).

## Configure
Release builds use `https://server.achinta.me` and require a Flixisx account. Debug builds default to the local Ficxus server through `adb reverse tcp:3001 tcp:3001`; set `-PserverUrl=...` to select a different server for a debug build.

## Build & install
```bash
export ANDROID_HOME=~/Android/Sdk
./gradlew assembleDebug            # debug APK
./gradlew assembleRelease          # minified; signed if keystore.properties exists, else debug-signed
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
