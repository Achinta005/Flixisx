# Muxics — Android app

Your personal cloud music player: stream what you've uploaded to Google Drive / Backblaze, build playlists, upload and delete music. Built from the Stitch design in `../stitch_muxics_music_streaming_client`.

## Stack (same as Tickora)
Kotlin · Jetpack Compose (Material 3) · OkHttp · org.json · Gradle Kotlin DSL, `minSdk 26`.
Extra for a music app: **Media3 ExoPlayer + MediaSession** (background playback, lock-screen / notification controls) and **Coil** (cover art).

## Architecture
Compose UI → `Vm` (library state, uploads, toasts, undo-able delete, last-synced cache in SharedPreferences) → `Api` (OkHttp) → Ficxus server `/api/muxics`.
`Playback` wraps one process-wide ExoPlayer (`PlayerHolder`) shared with `PlaybackService`.

| File | What |
|---|---|
| `Theme.kt` | Design tokens from the exported `DESIGN.md`, Plus Jakarta Sans + Inter |
| `Data.kt` | Models, JSON parsing, `Api` (incl. multipart upload with progress), `Prefs` |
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

## Server endpoints it uses
Existing: `GET/POST/DELETE folders`, `POST upload`, `GET stream/:id`, `DELETE tracks/:id`, `PATCH tracks/:id/move`.
**New (added to Ficxus in `src/Servers/muxics`, must be deployed):** `GET tracks`, `PATCH tracks/:id`, `GET tracks/:id/cover`, `GET/POST playlists`, `GET/PATCH/DELETE playlists/:id`, `POST playlists/:id/tracks`, `DELETE playlists/:id/tracks/:trackId`, `PATCH playlists/:id/order`.

## Configure
`Config.BASE_URL` is fixed to the production server (`https://server.achinta.me`); it is not configurable from the UI, and cleartext HTTP is disabled.
The Muxics routes currently have no authentication (same as the web client) — anyone who knows the server URL can list, stream and delete.

## Build & install
```bash
export ANDROID_HOME=~/Android/Sdk
./gradlew assembleDebug            # debug APK
./gradlew assembleRelease          # minified; signed if keystore.properties exists, else debug-signed
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
