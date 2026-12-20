# Flixisx migration to React, Vite, and Capacitor

> Historical planning document. The former `Transformation/` directory is now the repository root. See the [README](../README.md) for the current build commands, package IDs and implemented features. Links to the legacy source refer to the 2.22.0 tag.

## 1. Goal and release order

Build the replacement client in `Transformation/`. React and TypeScript own the shared UI, Vite builds the client, and Capacitor bundles it for Android. Keep Ficxus as the backend and preserve the existing Flixisx account and library. The plan treats the current Android and browser apps as references and release fallbacks while the replacement is built.

| Priority | Target | First working milestone | Release threshold |
| --- | --- | --- | --- |
| 1 | Android | A side-by-side APK installs on a physical phone, signs in to Ficxus, lists the library, plays and seeks a cloud track, continues under screen lock, and plays a cloud movie. | A signed in-place upgrade preserves supported local data. Music, Movies, account linking, offline access, uploads, and the update path pass the Android acceptance checks. |
| 2 | Web | The same React app runs on an HTTPS staging origin and streams a track and a movie with authenticated seeking. | The React app matches the existing browser workflows. Existing links, watchlists, and resume positions survive cutover on the same origin. |
| Optional | Desktop | Evaluate an installable web app after Android and web are stable. | Consider a desktop wrapper only if a concrete requirement needs it. |

The Android preview can ship privately before full parity for feedback. The existing GitHub Releases update feed is the production cutover. Advance that feed only when the signed upgrade and data migration have passed. Use desktop browser previews during Android development for fast UI feedback. Android remains the first release target.

**Working assumptions.** Use TypeScript and npm, preserve Android API 26 as the device floor, and use the current sideloaded APK channel and Vercel deployment as the starting points. Public Android parity is the default. Record any agreed deferral with its affected workflow before cutover. Treat iOS, cross-device watchlist synchronization, web offline downloads, and a Play Store launch as separate product decisions.

## 2. Current code and migration inputs

| Source | What it provides | How to carry it forward |
| --- | --- | --- |
| [`LibraryApi.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/shared/src/commonMain/kotlin/com/muxics/app/LibraryApi.kt) and [`Media.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/shared/src/commonMain/kotlin/com/muxics/app/Media.kt) | Ficxus paths, request bodies, path encoding, `Track`, `Folder`, `Playlist`, defaults, and search behavior. | Port the wire contract and compatible parsers to TypeScript. Use sanitized fixtures from actual responses to verify field names, optional fields, defaults, and response shapes. |
| [`Data.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/Data.kt), [`Auth.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/Auth.kt), and [`Vm.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/Vm.kt) | Android transport, session refresh, library cache, local preferences, upload logic, and app actions. | Split UI state from services. Retain native session and transfer behavior on Android. Put server data and UI actions behind typed interfaces. |
| [`MainActivity.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/MainActivity.kt), [`Screens.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/Screens.kt), [`Detail.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/Detail.kt), [`SettingsScreen.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/SettingsScreen.kt), and [`FlixScreens.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/FlixScreens.kt) | Music and Movies navigation, routes, settings, and interactions. | Rebuild the screens and navigation in React. Use existing behavior as the checklist for list actions, error handling, and navigation. |
| [`Player.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/Player.kt), [`FlixPlayer.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/FlixPlayer.kt), and [`AudioOutput.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/AudioOutput.kt) | Android Media3 player, media session, queue, codec fallback, native video surface, picture-in-picture, and audio routing. | Preserve native ownership of playback. Replace Compose presentation and observables where they couple Android services to the UI. |
| [`Offline.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/Offline.kt), [`OfflineDownloadService.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/OfflineDownloadService.kt), and [`OfflineTransfer.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/OfflineTransfer.kt) | SQLite index, offline pin ownership, persistent media files, partial-file transfer, and foreground download lifecycle. | Reuse compatible Kotlin code and the on-device data layout. Bridge job state, controls, and downloaded-item status to React. |
| [`DriveAccounts.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/DriveAccounts.kt), [`DriveUpload.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/DriveUpload.kt), [`YouTubeAccount.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/YouTubeAccount.kt), and [`YouTubeMusicAdapter.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/YouTubeMusicAdapter.kt) | Google consent, Drive management and resumable uploads, YouTube account linking, browse/search, and stream resolution. | Preserve the native permission and authorization flows. Keep provider-specific logic behind capability-based interfaces. |
| [`Updater.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/Updater.kt) and [`AndroidManifest.xml`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/AndroidManifest.xml) | GitHub self-update, APK installer handoff, service and app permissions, and separate provider authority for updates. | Carry forward supported distribution behavior through the native shell. Review the merged manifest before release. |
| [`App.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/web/src/jsMain/kotlin/com/flixisx/web/App.kt), [`BrowserApi.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/web/src/jsMain/kotlin/com/flixisx/web/BrowserApi.kt), [`BrowserMedia.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/web/src/jsMain/kotlin/com/flixisx/web/BrowserMedia.kt), [`BrowserUpload.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/web/src/jsMain/kotlin/com/flixisx/web/BrowserUpload.kt), and [`media-worker.js`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/web/src/jsMain/resources/media-worker.js) | Browser routes, account-scoped browser storage, bearer-authenticated media, and browser upload flows. | Preserve route and storage compatibility, carry forward service-worker streaming, and use the browser upload behavior as the web baseline. |
| [`Theme.kt`](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/app/src/main/java/com/muxics/app/Theme.kt), [Music design system](../design/flixisx/stitch_flixisx_music_ui_design/flixisx_design_system.md), [Movies design system](../design/flixisx/stitch_flixisx_video_ui_design/stitch_flixisx_video_ui_design/flixisx_design_system.md), and [reference screenshot](../docs/images/reference-screenshot.jpeg) | Existing branding, typography, layout, and interaction references. | Derive CSS tokens from the shipped UI. Compare the core screens to device screenshots and use Stitch as a component reference. |

**Verified baseline.** The archived `releases/flixisx/Flixisx-2.22.0.apk` declares application ID `com.soundcloud.android`, version code `54`, minimum API `26`, and target API `35`. `apksigner` verified the archived APK signature. The Kotlin namespace is `com.muxics.app`, and Gradle supports an `appId` override. The archived package ID is associated with the current vivo OriginOS integration in the build configuration, so use the actual released APK and device behavior when deciding release identity. The archive check establishes the baseline artifact. A candidate signed with the approved key still needs an in-place upgrade test.

## 3. Target architecture

```text
React routes and shared components
    ├── Library, playlists, favourites, settings → typed Ficxus API client
    ├── Playback UI → playback adapter → Android Media3 or browser media elements
    ├── Upload and download UI → platform transfer adapter
    └── Session and preferences → native or browser storage adapter

Android Vite build → dist/ → Capacitor sync → bundled Android WebView assets
Web Vite build → dist/ → Vercel static hosting → HTTPS and media service worker
```

- **React and TypeScript.** Enable strict typing. Use feature folders for Music, Movies, library, player, uploads, and settings. Put cross-platform behavior behind adapter interfaces. Make loading, empty, stale, offline, expired-session, and failed states explicit in routes that fetch data.
- **State ownership.** Use TanStack Query for server state, cache invalidation, and cancellation. Key private queries by API origin and account ID. Keep component state local and use reducer/context for shared UI state such as mode, overlays, and fine-grained player subscriptions. Let the player backend own the active queue, position, and play/pause state. Refreshing a library query must leave the active player running.
- **Routing.** Start with hash routing on Android and web. Translate legacy links such as `#music/library/<id>` and `#movies/watchlist` to the new router's canonical form if it expects `#/…`. Preserve the destination through sign-in and refresh. Back closes an overlay or fullscreen player first, then navigates within the active mode. Handle external URLs and cold-start intents through the Android shell.
- **Native boundary.** Expose narrowly scoped plugin methods for Android session/transport, playback, Google authorization, offline work, uploads, and system actions. Keep Android tokens and signed URLs in native code when the caller only needs an operation result. Pass IDs, snapshots, progress counters, and typed errors across the bridge. Stream media and transfer files on their owning side of the bridge. [Capacitor Android plugin guide](https://capacitorjs.com/docs/v8/plugins/android)
- **Browser boundary.** Use normal `fetch` for Ficxus JSON, HTML media elements for playback, and the media worker for authenticated stream and cover requests. Render controls according to the capabilities of the platform and current source.
- **Backend compatibility.** Keep existing `/api/flixisx` endpoints operational for the legacy clients during rollout. Any required server or CORS adjustment must be backward compatible, tested against both clients, and tracked as a Ficxus dependency. That server's implementation lives outside this repository.

### One responsive React UI for Android and web

Implement each shared screen once in React and TypeScript under `Transformation/src/`. Vite builds the UI assets from that source for both targets. Vercel serves the browser build over HTTPS, and Capacitor packages the Android build's assets for its WebView. Share the routes, components, CSS tokens, screen state, and common interactions.

Use the Android and wide-web Stitch frames as responsive references for the same screen. For example, one Playlist Detail component can render compact track rows on a phone and a table on a wide browser. Both layouts use the same playlist data, playing-track status, and actions such as Play all, Add songs, and Favourite. Choose the layout based on available width so a narrow browser can use the compact layout too.

Use platform adapters for behavior that depends on the runtime. The shared React playback button calls Media3 on Android and browser media elements on web. Playlist Detail offers **Keep offline** when the native download capability is available. This lets the screen share its presentation and state while the platform owns playback and downloads.

### Proposed project layout

```text
Transformation/
├── plan.md
├── package.json, package-lock.json
├── index.html, vite.config.ts, tsconfig.json
├── capacitor.config.ts
├── .env.example, .gitignore
├── public/
│   └── media-worker.js              # registered by the web adapter
├── src/
│   ├── app/                         # bootstrap, routes, providers, shell
│   ├── components/                  # reusable rows, cards, dialogs, dock
│   ├── features/                    # music, movies, library, player, uploads, settings
│   ├── domain/                      # models, parsers, selectors, pure behavior
│   ├── services/                    # typed Ficxus endpoints and session coordination
│   ├── platform/                    # interfaces, Android and browser implementations
│   └── styles/                      # tokens, global styles, component styles
├── android/                         # generated Capacitor project plus maintained Kotlin code
│   └── app/src/main/                # bridge, native playback, services, resources
├── tests/                           # sanitized fixtures and migration regressions
└── vercel.json                      # if the web preview needs project-local configuration
```

Generate the Android project once and commit its wrapper, configuration, and maintained native source. Ignore `node_modules/`, `dist/`, generated asset copies, build output, and local secrets. Use `npm ci` with the committed lockfile. During the port, map dependencies on the legacy app or `shared/` explicitly. Native code may temporarily reuse the existing shared model source through a deliberate Gradle module dependency. The final build must work from a clean checkout with a documented dependency path and no dependency on the legacy Android app module or Kotlin/JS web build.

## 4. Toolchain and build setup

| Item | Proposed setup and verification |
| --- | --- |
| Node and npm | The workstation has Node `24.22.3` and npm `11.19.1`. Start with Node 24 LTS and pin the verified Node/npm versions locally and in CI. [Node.js release schedule](https://nodejs.org/en/about/previous-releases) · [Vite setup](https://vite.dev/guide/) |
| React and Vite | Start from the React + TypeScript Vite template. Pin the compatible package versions in the lockfile and verify the built bundle in the oldest supported Android WebView. Vite's default browser targets are tied to its major version. [Vite production build targets](https://vite.dev/guide/build) |
| Capacitor | Start with an aligned Capacitor 8 release for `core`, `cli`, and `android`, with compatible official plugins. The v8 guide specifies Android API 36 compile/target settings and Android Studio Otter or newer. Preserve `minSdk 26`, install/use the SDK and JDK supported by the generated Gradle toolchain, and separately verify physical-device WebView compatibility. The workstation shell currently reports JDK 17 and has Android SDK platform 36 installed. [Capacitor environment setup](https://capacitorjs.com/docs/v8/getting-started/environment-setup) · [Capacitor 8 Android setup](https://capacitorjs.com/docs/v8/updating/8-0) · [Target SDK matrix](https://capacitorjs.com/docs/v8/android/setting-target-sdk) |
| Browser artifact | Set Capacitor `webDir` to `dist`. Build the web assets before every sync and use packaged assets for APK testing. Live reload stays a development option. [Capacitor install and sync](https://capacitorjs.com/docs/v8/getting-started) · [Capacitor configuration](https://capacitorjs.com/docs/v8/config) |
| Configuration | Use a public `VITE_API_ORIGIN` for the browser. Configure the equivalent Android native API origin at build time and validate the effective origin at startup. Document emulator, physical debug, staging, and production values. `https://server.achinta.me` is the current production default. Use a test account on a staging Ficxus instance or the local server for mutations. Vite bundles `VITE_` values into the client. Keep provider client secrets, tokens, API keys, and signing material out of those variables. [Vite environment variables](https://vite.dev/guide/env-and-mode) |

### Build the preview

The React project and Capacitor Android shell are in place. Use Node `24.22.3`, JDK 21 for Gradle, and Android SDK platform 36. Set `JAVA_HOME` to the installed JDK 21 and make `adb` available on `PATH`.

```bash
# Run from the repository root
npm ci
npm run android:debug
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

`android:debug` builds the shared UI, syncs `dist` into the Android project, and assembles the APK. The debug build is `com.soundcloud.android.debug` and uses `https://server.achinta.me`. It can install alongside the shipped package. The production identity and signer are part of the in-place upgrade trial.

```bash
npm run dev          # Vite browser development server
npm run build        # type check and build the static browser bundle
npm run preview      # serve the built bundle locally
npx cap open android # open the Android shell in Android Studio
```

Add CI, lint, and reproducible contract tests as parity work continues. For local Ficxus on a USB device, validate the existing `adb reverse tcp:3001 tcp:3001` workflow once the debug native transport supports a local origin. Keep cleartext configuration scoped to debug builds.

## 5. Ficxus API and session behavior

### Contract to port

Paths below are relative to `/api/flixisx/`. Confirm optional fields, status codes, authorization, and existing fallback behavior against Ficxus on a test account before depending on them.

| Area | Existing routes and request details |
| --- | --- |
| Accounts | `POST auth/login`, `auth/register`, `auth/refresh`, `auth/logout`. Registration uses `fullName`, `email`, and `password`. Login reads `data.user.id` and tokens under `data.session`. Preserve refresh-token rotation and handle registration responses that require a subsequent sign-in. |
| Library and media | `GET tracks`, `folders`, `stream/{id}`, and `tracks/{id}/cover?v={thumbV}`. Cover versioning controls refresh after edits. Folder CRUD, folder image upload/removal, item edit/delete/copy/move, `POST video/sync`, and `POST stream/tickets` are part of current Android behavior. Copy/move uses `targetFolderId`. |
| Playlists | List, detail, create, rename, delete, add/remove, and reorder under `playlists`. Preserve ordered `trackIds`, `sync?playlistOrdersOnly=1` for cached ordering, and `playlists/{id}/next` where the current auto-queue uses it. Mixed playlists use the separate `youtube` add/remove routes. |
| Favourites and YouTube | `GET favourites`, `POST favourites/toggle`, `GET youtube/status`, `POST`/`DELETE youtube/link`, `GET youtube/taste` and its `refresh=1` variant. Preserve the `kind` and `itemId` identity for favourite types and the `youtube:<videoId>` convention for mixed playback. |
| Drive | Connection listing, folder browser, root selection, category creation, sync, and unlink under `drive`. Existing native linking posts a one-time `serverAuthCode` to `drive/link`. Preserve connection, root, and category identifiers for upload destinations. |
| Uploads | Browser music uses multipart `POST upload`. Android tries `upload/session` and `upload/complete` for audio with its existing multipart fallback. Video uses `drive/upload/session` and `drive/upload/complete`. Completion is a separate Ficxus call after the provider accepts the file. |

- Validate unknown data at the API boundary. Preserve `_id` mapping, older missing `kind` defaulting to audio, missing artwork and timestamps, nullable parent IDs, numeric fields, and empty playlist/cover arrays. Keep seconds, milliseconds, and watched fractions explicit in names and conversions. Encode each path segment and query value independently.
- On Android, keep a single native session authority for JSON, artwork, playback, and transfers. Make account identity and session status available to React. Store tokens in app-private storage protected by Android Keystore-backed encryption. Migrate the legacy native session where the upgrade can safely associate it with the expected account and origin.
- On web, retain same-tab restoration with the existing origin-scoped `sessionStorage` session key during cutover. Use in-memory state for the active session and keep long-lived token storage out of `localStorage`. Serve the web app over HTTPS and keep it on the existing production origin for storage compatibility.
- Serialize refresh and retry an authenticated request at most once after refresh when the response establishes it was rejected for authorization. Distinguish authorization expiry from a network outage or a temporary server error. Scope each asynchronous operation to a session generation, ignore late replies after a switch, and cancel old queries and transfers. On sign-out, clear active playback and private UI state immediately even if the server call fails.
- Attach bearer tokens only to the configured Ficxus API origin. Use separate clients for Google, YouTube, GitHub, and signed ticket/CDN URLs. Establish timeouts and cancellation. Retry safe reads with bounded backoff and `Retry-After` support. Reconcile ambiguous write or upload completion results before resubmitting them.
- Capture sanitized API fixtures and use the installed Postman CLI for repeatable staging contract checks if needed. Cover auth, resource paths and response shapes, range requests, and upload completion. Use disposable data for mutations and keep active credentials out of collections, logs, fixtures, and Git.

## 6. Android playback and Capacitor bridge

1. **Keep one native player and media session.** Extract the reusable parts of `PlayerHolder`, `PlaybackService`, and `Playback` from Compose state. The service owns ExoPlayer and the media session. The WebView can reload, rotate, or detach while audio plays. Test notification artwork, transport actions, headset controls, audio focus, and pause on route disconnect. Reattach React to a full state snapshot when the activity returns. [Android Media3 background playback](https://developer.android.com/media/media3/session/background-playback)
2. **Define the smallest useful bridge.** Start with load/play a queue, play/pause, seek, next/previous, and `getState`. Include media ID, queue index, playing/buffering state, duration and position in milliseconds, and a structured error. Add shuffle, repeat, queue edits, sleep timer, selected audio/subtitle tracks, and audio route selection as the screens need them. Scope callbacks to the current media request and account, remove listeners when the UI detaches, and throttle progress events. Commands from Android system media controls must flow back into the same snapshot.
3. **Stream natively.** Build sources from stable media IDs. Use the existing authenticated Ficxus data source, the local file where offline metadata confirms availability, and the approved YouTube resolver for supported items. Test seeking and playback during refresh, native cover loading, default artwork fallback, and isolation of media cache entries across users and API origins. Give private React thumbnails a scoped native fetch path or size-bounded fallback. Keep full-size media and access tokens out of the bridge.
4. **Give video a native surface early.** Start with a dedicated native Activity and Media3 `PlayerView` connected to the shared player. React owns movie discovery and details. Android owns the video surface, playback controls in that Activity, fullscreen, rotation, track selection, and picture-in-picture. Carry the chosen media ID and resume state into the Activity and send progress back on close. Consider an inline native surface only if the first device trial establishes a need for inline layout and the view lifecycle can support it. [Android picture-in-picture](https://developer.android.com/develop/ui/views/picture-in-picture)
5. **Check the actual codec and lifecycle cases.** Test a representative H.264/AAC MP4 and the formats already relied on in Flixisx, including external or embedded subtitles and alternate audio where available. Validate the compatible Media3/FFmpeg artifacts and required device ABIs before freezing versions. Match existing music continuity on task removal and movie resource release when no video is visible. Define recovery after Android kills the entire process separately from reconnection to a still-running service.
6. **Persist progress at useful times.** Store position on a controlled interval while playing, on seek/pause, and on surface exit. Restore once duration is known. Keep completion rules consistent with the existing client fixtures so a finished movie and a partially watched movie land in the intended resume state.

## 7. Android uploads, offline media, and integrations

### Transfers and offline

- Use Android's system file picker and native `ContentResolver` streams. Validate file metadata and accept URI-based selections from local and cloud document providers. Persist URI access only where available and needed. If a provider cannot reopen a stream after recreation, use a size-checked staged file or ask for reselection through the UI. Surface permission denial and low space clearly.
- Preserve the Android resumable upload flow in `DriveUpload.kt` and `Data.kt`. Track job ID, owning account, source, destination, known size, acknowledged offset, and state. Report `queued`, `uploading`, `paused`, `finalizing`, `succeeded`, `failed`, and `cancelled` as applicable. Complete the Ficxus registration after transfer. If the provider finished while its response was lost, reconcile before creating another session. Use multipart fallback only for the cases already supported by Android. Expect large file tests to include a real provider URI and network interruption.
- Retain the offline database and file layout where compatible. Preserve `off`, `full`, and `selective` music offline modes, playlist/folder/song pin ownership, Wi-Fi-only preferences, and the movie download action. Prefer local playback when a complete file and its authenticated owner are known. Preserve lossy download and fallback behavior already implemented by the offline manager. Resume safe partial files with range validation and mark files available only after both the file and metadata are consistent.
- Use the existing foreground download service as the starting point. Check API 35+ data-sync time budgets and launch restrictions, and verify notification denial, Wi-Fi transitions, cancellation, out-of-space recovery, and foreground-service timeout. After a stop or process restart, reconcile the durable queue with the filesystem. [Android foreground-service changes](https://developer.android.com/develop/background-work/services/fgs/changes)
- Validate clear-cache and account-switch behavior separately. An item pinned by both a folder and a playlist stays available until its final owner is removed. Logout and switching accounts must stop private jobs, hide old metadata, and enforce the chosen retained-file or cleanup rules before loading the next user's library.

### Google Drive, YouTube, and device features

- **Google Drive.** Port the native Google Play services authorization and one-time server-code exchange. React renders connection status, reconnect, root selection, category creation, sync, and unlink. Validate the Android package/signing registration, configured public client ID, granted scopes, cancellation, account mismatch, revoked credentials, and accounts with several roots. Requery Ficxus after the native exchange. [Google OAuth user-agent policy](https://developers.google.com/identity/protocols/oauth2/policies)
- **YouTube Music.** Preserve the existing native adapter boundary, and test browse, search, pagination, collections, temporary audio source refresh, mixed playlists, and locally saved entries. Track the pinned NewPipe extractor and follow the dependency's distribution requirements before shipping. Preserve Ficxus-backed liked content and account authorization separately from public search. Test what happens when search, playback, or an embed becomes unavailable while the cloud library is usable. [Existing YouTube Music integration](https://github.com/Achinta005/Flixisx/blob/v2.22.0/android/README.md#youtube-music)
- **System actions.** Bridge Bluetooth and wired-output handling, sharing, ringtone/notification/alarm assignment, and update installation only where supported. Request Android permissions at the point of use and handle refusal or revocation. Review the `APP_MUSIC` intent, provider authorities, service exports, PiP and orientation flags, and notification channels from the legacy manifest. Verify the vivo media controls on hardware when that device behavior is part of the release.

## 8. Screen and interaction migration order

| Pass | Screens and interactions | Verification |
| --- | --- | --- |
| Shell | Sign-in, registration, mode switch, app header, home placeholders, bottom dock, notifications, screen-level loading and errors. | Both modes open from a fresh install. Android Back and browser Back work. The keyboard clears forms and the dock stays above Android system insets. |
| Music and shared library | Music home, recently played, search and recents, library tabs, filters/sorting, folder and artist/album detail, playlists, favourites, and batch selection. Port the existing edit, copy, move, reorder, and undo-delete behavior. | Search and sort agree with representative legacy data. Playlist reorder survives refetch and multi-select reflects partial failures. One failed endpoint leaves the rest of the library usable. |
| Music player | Persistent mini-player, Now Playing, queue, progress, skip, shuffle, repeat, sleep timer, output and current-song actions. | Navigation and mode switches leave playback running. Notification and React controls stay in sync. Queue edits and session refresh leave the selected track coherent. |
| Movies | Movies home, categories, detail, search, local watchlist, Continue Watching, native player launch, audio/text tracks, fullscreen and PiP. | A movie opens from both its card and saved position. Back restores the prior category and scroll. Music-to-video switching maintains one active player. |
| Uploads and sources | Unified upload screen with separate music and video destinations, queue status, Drive setup, root/category management, sync and connection errors. | Both upload branches target the selected destination. The player remains responsive during transfer, and successful finalization appears in the correct library. |
| Settings and integration | Account and sign-out, storage and offline controls, Drive, YouTube, device features, version and updater. | Each visible control has an operating platform implementation, a disabled state with a reason, or the existing supported fallback. |

Use the current Plus Jakarta Sans and Inter typography as the shared starting point, violet/obsidian surfaces, and cyan for active playback. Package fonts with their licenses and reuse repo-owned artwork and launcher assets. Translate dp-based layout references into responsive CSS tokens. Implement safe-area insets, keyboard behavior, finger-sized targets, session-aware navigation, and bottom padding for the mini-player and dock. Test compact portrait, landscape video, large text, and wide browser layouts. Keep focus visible, label icon-only controls, return focus after closing sheets, and provide keyboard-friendly queue reordering and search. Use the existing screens to choose copy and actions for loading, unavailable media, and disconnected providers.

For the Playlist Detail design, add an explicit **Back to Playlists** action on Android and use the Playlists index as the parent screen on both targets. Verify that opening a playlist and returning to the index preserves the active track and list position.

## 9. Data preservation and migration

Inventory the local state on a prepared `2.22.0` install before testing an upgrade. Seed known values and record the owning account. For a same-package upgrade, run a native, versioned importer before enabling account-specific React routes. Keep local-only data local and preserve server records through the existing account/API.

| Data | Legacy source | Migration and validation |
| --- | --- | --- |
| Ficxus library, playlists, favourites, Google links | Ficxus under the existing account | Reload via the typed API after native/browser sign-in. Preserve IDs and playlist order. Cached state may render while revalidating if ownership matches. |
| Android session | `SharedPreferences` `muxics_auth` | Read and validate the saved owner and intended origin, then import into the protected native session store. Confirm network expiry and refresh behavior. If the session is invalid, require sign-in and retain other importable data until its owner is verified. Remove plaintext secrets once the new session is durable and the fallback release strategy accounts for reauthentication. |
| Android preferences and cache | `SharedPreferences` `muxics` | Map `c_*`, `recent`, `played`, `recent_mix`, offline mode, Wi-Fi preferences, and any supported mode/settings data. Import the cached library only with a trusted owner. Keep a migration marker per schema and account. |
| Android watchlist and resume | `watchlist` and fractional `vprogress` in `muxics` | Import into an account-and-origin-scoped store after access to the original account and library is established. Convert watched fractions after duration is known. Defer unresolved entries and ignore malformed values. Legacy Android keys are stored without an account suffix, so ambiguity requires owner confirmation or quarantining the entries until they can be matched. |
| Android offline and YouTube local media | `offline.db` v3, `filesDir/offline/`, `filesDir/yt_saved/`, and `yt_history.json` | Check schema and media ownership. Reuse compatible files and verify valid rows, partials, pin references, and artwork access. Rebuild recoverable cache entries and handle missing files gracefully. Review user-visible copies exported to device storage separately from app-private downloads. |
| Browser session and local data | `flixisx.web.session` + API base in `sessionStorage`, and `flixisx.web.watchlist.<base>.<userId>` / `flixisx.web.progress.<base>.<userId>` in `localStorage` | Preserve the exact legacy API base formatting, including the trailing slash, for reads. Store browser resume values as elapsed seconds. Import on the same scheme, hostname, and port. Stage previews on a different origin with their own data. |

Use an idempotent migration. Record start and completion so an interruption after copying one store can be retried. Validate records before replacing new values, keep existing records when they are newer, and mark each unit complete only after durable writes succeed. Log counts and failure classes without identifiers or tokens. Use the migration fixture to check that account B cannot see account A's history, covers, downloads, watchlist, or cached movie progress. A side-by-side preview has a separate Android app sandbox and is suitable for fresh-install testing. Data retention must be verified with the signed in-place candidate on a dedicated test device.

## 10. Android package identity, signing, and updates

1. **Confirm the lineage before selecting a public package ID.** Compare the archived and deployed APK identities, verify signing certificates with `apksigner verify --print-certs`, and confirm which distributed APKs used `-PappId`. Retain the verified `applicationId` and release signer for the branch that updates current installs. Keep the internal source namespace separate from the install identity. A new application ID creates a separate install and private-data sandbox, so a brand-owned package would require an explicit release and data-transfer decision. [Android app signing](https://developer.android.com/studio/publish/app-signing)
2. **Check identity before publishing updates.** Require a release `versionCode` greater than the highest released APK in the same lineage and a `versionName` greater than the legacy updater's current comparison baseline. `55` clears the verified `54` baseline only if the release inventory confirms there is no higher distributed code. Reuse the intended signing key through local protected configuration or CI secrets. Make production release builds fail if signing material is absent. [Android app versioning](https://developer.android.com/studio/publish/versioning)
3. **Exercise the upgrade on seeded data.** Install the old signed APK on a spare device or emulator, sign in with a test account, prepare a watchlist, resume point, saved offline file, and playlist pins, then install the signed candidate with `adb install -r`. Test initial startup, migration, replay offline, signed-in cold launch, token expiry, and second launch. Repeat with a clean install and with a malformed legacy fixture. Compare IDs, certificates, version, and state before and after.
4. **Maintain the legacy updater's publishing contract.** It reads `releases/latest`, compares the version tag, and selects the first APK asset. Use a private or separately configured test channel for previews and publish one intended compatible APK to the stable release. Port download progress, cancellation/resume, installer permission handoff, and provider URI access. Verify the candidate accepts a subsequent staged signed update. Validate package ID, expected signer, and version before presenting a downloaded APK as an update.
5. **Prepare recovery before exposing the stable release.** Keep the last known-good source tag, signing process, and artifact. A compatible forward-fix build of the old client needs a higher `versionCode` and a newer release tag to be delivered through the current updater. Test that fallback build against migrated data and document any required reauthentication. Keep storage changes readable by that recovery build or provide a tested forward data adapter before cutover.

## 11. Web release after Android

1. **Reuse the shared shell and deploy on a separate HTTPS preview.** Configure Vercel with `Transformation` as the project root, `npm ci` for installation, `npm run build`, and `dist` as output. Preserve the current root `vercel.json` and legacy deployment during evaluation. Use a stable preview origin with the exact Ficxus CORS entry needed for auth, library, and media headers. Verify the preview receives the intended configuration and direct URL loads. With hash routing, URLs keep the fragment on the client. If path routing is adopted later, add SPA rewrites and test that assets and the media worker still resolve. [Vite on Vercel](https://vercel.com/docs/frameworks/frontend/vite)
2. **Preserve authenticated media and seeking.** Register the browser worker under the app's scope on HTTPS or loopback. Reuse the restricted `/media/` proxy pattern from `media-worker.js`. Forward `Range`, preserve `206` and `Content-Range`/`Accept-Ranges` with the response stream, and verify `416` handling. Bind auth requests to the originating browser client, avoid sharing grants across tabs, and ensure private responses are never cached by the worker or CDN. Confirm worker install/control on first load and recovery after an update. Route unsupported/insecure environments to a clear media error with a retry path. [MDN service-worker registration](https://developer.mozilla.org/en-US/docs/Web/API/ServiceWorkerContainer/register)
3. **Validate web parity against the Kotlin/JS app.** Include account login/registration, navigation, search, playlists, favourites, local watchlist/resume, playback, music multipart upload, movie upload through the existing Drive session flow, and use of already connected accounts. Preserve the existing YouTube search link and supported embed behavior. Retain browser codec limits and surface unsupported playback clearly. Android system settings, offline downloads, and APK updates are native capabilities.
4. **Verify browser transfers.** Match current `File`/`FormData` handling for music and validate the HTTPS provider session URL for movies. Upload directly to the authorized Google endpoint and finalize through Ficxus. Test credentials, redirect handling, provider CORS, cancellation, loss of the completion response, and final item reconciliation. Keep the selected `File` available while a job is active and explain when retry after a reload requires selecting the file again.
5. **Rehearse the same-origin cutover.** Validate old hash routes and exact storage keys before moving the existing production domain. Test a tab running the old page while the new worker is active and the reverse during rollback. Retain compatibility during the overlap, or use an explicit reload/update path with an understandable message. Verify the expected JavaScript, asset, or media response for `media-worker.js`, hashed assets, and synthetic `/media/` requests. Verify that sign-out and account switch invalidate in-flight media grants.
6. **Promote and verify.** Run the browser acceptance suite on the production origin with a test account, compare media behavior to preview, and keep the previous Vercel deployment available. If auth, library operations, or authenticated seeking fail at cutover, restore the known-good deployment and verify the worker transition and account-local data again.

## 12. Optional desktop decision

Evaluate desktop after the browser is stable. First test the existing wide browser UI and installability as a PWA where supported. Verify keyboard controls, resizing, media keys, uploads, and OS media controls. If a desktop build needs file associations, offline media, tray/background behavior, native codec support, or distribution independent of the browser, write down the target OS, required integrations, signing, packaging, and update plan. Compare Tauri or Electron against those requirements, and reuse React through another platform adapter only if a wrapper is justified. Capacitor's supported targets cover Android and web for this plan. [Capacitor supported targets](https://capacitorjs.com/docs/v8/getting-started/environment-setup)

## 13. Implementation milestones

### M0 — Legacy baseline and fixtures

- [ ] Capture a baseline on the archived Android APK and the current browser app. Record test device, Android/API level, System WebView version, browser, file type, expected UI behavior, and known platform differences.
- [ ] Set up two test accounts, a populated library and an empty library, representative audio/movie files, a mixed playlist, Google Drive roots/categories, and an interrupted upload fixture. Use data and accounts the project controls.
- [ ] Record observed wire responses and existing fallbacks from the source inventory. Seed local state for the future signed-upgrade test and record the approved signer and deployed version codes from release artifacts.
- [ ] Establish repeatable baseline measurements for launch, cached library load, tap-to-play, seek, and large file memory use on the test devices.

**Exit criterion.** The baseline media flow is reproducible, with a known release artifact, repeatable device setup, and fixtures for contract and data migration tests.

### M1 — Installable Android shell and signed-upgrade trial

- [x] Scaffold Vite and React in `Transformation/`, establish the package lock and scripts, generate `Transformation/android/`, and install a side-by-side debug APK on a physical device.
- [ ] Wire a minimal native plugin call, lifecycle events, Android Back, keyboard insets, and a full launch with networking disabled to prove the bundle is local.
- [ ] Build a private signed identity trial over a disposable legacy install. Verify that it installs over the old APK and can read a legacy preference and offline database metadata without editing them. Keep the trial artifact out of the stable update feed.
- [ ] Run the generated toolchain on a clean checkout and verify the oldest test Android/WebView combination renders the app and calls the native plugin.

**Exit criterion.** Fresh preview and private in-place upgrade both work on test installs. Record any unresolved package or signing dependency early, since it blocks the stable Android cutover.

### M2 — Android end-to-end media flow

The first implementation uses the Stitch export in `design/` as its responsive reference. It includes sign-in and registration, Music and Movies homes, search, library and category browsing, watchlist, playlists, favourites, basic Drive settings, and playback. The connected phone loaded the production library and played and sought a music stream. Browser smoke testing loaded a fixture library at 390 and 1440 pixels and exercised an authenticated range request. Uploads, offline storage, and native provider integration are part of M3.

- [ ] Port the session and minimal library transport. Add login, track and movie listing, cover loading, and one authenticated playback path per mode.
- [ ] Exercise real Media3 background audio, notification and lock-screen actions, seeking, reattachment, native video surface, and portrait/landscape/PiP transition.
- [ ] Confirm the player survives WebView reload and refreshes an expired access token while playback or seeking is active. Verify route and media state after signing out mid-request.
- [ ] Validate the formats the application currently relies on, and compare native video behavior to the existing Compose player before adding more UI around it.

**Exit criterion.** A physical-device demo covers sign-in → library → music under screen lock → movie → seek and PiP with test media. Record and resolve any decoder, surface, or native session issues before expanding screen work.

### M3 — Android feature parity and data migration

- [ ] Implement the screen passes, remaining cloud actions, Android offline library and download status, transfers, native authorization, and settings.
- [ ] Migrate legacy session, preferences, watchlist/resume, offline ownership and files, and supported YouTube state. Test reruns, missing data, and account switch during background work.
- [ ] Port the sideload updater, validate a staged update chain, run mobile and accessibility checks, and compare performance against the baseline.

**Exit criterion.** The Android feature acceptance matrix passes, including real-device upgrade, and any deliberate feature deferrals are documented before the stable release.

### M4 — Android rollout

- [ ] Build from a clean checkout with pinned toolchains, sign the release, verify its metadata/identity, and install it on both a clean and seeded test device.
- [ ] Test the updater's GitHub release selection and verify the forward-fix procedure using a controlled release channel.
- [ ] Publish the stable-compatible APK only after release checks pass. Confirm the path from the legacy updater through install, first boot, and retained playback/download state using the released asset.

**Exit criterion.** The Android package is the supported primary release and the documented recovery path has been tested.

### M5 — Web parity, preview, and cutover

- [ ] Complete browser adapters and responsive UI. Verify range media, legacy routes/storage, Drive uploads, existing provider links, and browser-specific empty/error states.
- [ ] Run acceptance tests on mobile and desktop browsers on the Vercel preview, then rehearse service-worker and storage behavior on the production origin before domain promotion.
- [ ] Promote the Vite output after the Android release and verify login, playback, seeking, uploads, and watchlist/resume against the existing web baseline.

**Exit criterion.** The existing web entry point serves the React build successfully, and the previous deployment has a tested restoration path.

### M6 — Cleanup and possible desktop work

- [ ] Update build/release documentation and repository entry points after release ownership has moved. Remove legacy application code only after deciding how long the rollback path stays supported, tagging the final legacy sources, and checking native build dependencies.
- [ ] Evaluate desktop against the criteria in §12 if a desktop requirement remains.

## 14. Verification matrix

Automate the critical regressions with focused unit tests, browser integration tests, and native tests where the Android behavior can be reproduced. Use the old app for side-by-side manual comparison and use real hardware for behaviors that depend on the OS or device. Capture which artifact and account fixture were used for each acceptance run.

| Area | Test conditions | Pass criteria |
| --- | --- | --- |
| Build and initial launch | Clean checkout, Android debug and release builds, Vite production build, minimum supported and current Android, cold start offline. | APK uses the bundled Vite assets. The supported minimum WebView renders the app. Upgrades and fresh installs start without requiring dev tooling or an asset host. |
| Authentication and privacy | Register, sign in, restart, expired access, revoked refresh, transient refresh outage, sign out during concurrent media/API/transfer requests, and switch from account A to B. | One refresh coordinates concurrent requests. Revocation returns to sign-in. Transient errors allow retry. Account B sees its own data, playback, and jobs only. |
| Library operations | Empty and large libraries, legacy payload fields, search title/artist/album, folders/nested categories, batch partial failures, playlist reorder and reload, favourite toggle and undo-delete. | Legacy data parses. The saved server order survives refetch. UI shows partial failures and recovers from failed mutations. |
| Android audio | Stream and local file, seek, queue edit, shuffle/repeat, Bluetooth and wired controls, lock screen, task swipe, focus interruption, service reconnection. | One player obeys the system and React controls. Audio continues through supported background cases and recovers or stops according to the existing behavior. |
| Android video | Cloud and offline movie, seek, resume, embedded tracks, multiple audio tracks, native decoder fallback, portrait/landscape, fullscreen and PiP. | The same movie and position survive transitions. Selected tracks work on the reference media set. Navigation out of playback releases the video resources appropriately. |
| Offline and upload | Airplane mode, Wi-Fi-only transition, large URI input, partial file, low storage, cancel, process restart, ticket/session expiry, final upload response missing, overlapping offline pins. | No truncated file is marked complete. Retry resumes where possible, reconciles completed uploads without duplicate library records, and exposes terminal failure clearly. Shared pins preserve their file. |
| Google integrations | Success, cancel, revoked consent, debug and release signing/configuration, multiple Drive roots, YouTube temporary source expiry and unavailable content. | Connections update only after Ficxus confirms them. Retry and cancellation restore the relevant screen. The Ficxus library is usable during provider errors. |
| In-place update | Seeded signed `2.22.0` → signed candidate → staged next release. Also test a clean install, a partial migration, and two successive launches. | Compatible package and signer are accepted. Offline files/bookkeeping, scoped watchlist/resume and preferences validate. The migration is idempotent and the updater's later install path succeeds. |
| Web platform | Chromium, Firefox, Safari/WebKit and Android Chrome on the supported set. Include first worker install, hard refresh, old hash links, CORS, range seeks, affected formats, alternate origins, two tabs and rollback. | Auth, seeking, uploads, and local data work in supported environments. The worker stays within scope and private responses remain uncached. Unsupported media has a clear fallback message. |
| Accessibility | TalkBack, browser keyboard and screen reader, large text, rotation, touch targets, reduced motion, contrast and modal focus. | Core library, settings, upload, navigation, and player actions are reachable with readable labels and visible focus. Controls remain reachable above system and keyboard insets. |

For performance comparisons, track signed-in launch time, first library render, library scroll on the large fixture, tap-to-audible and tap-to-first-frame, seek delay, idle player memory, and peak transfer memory. Compare medians under matched device/network conditions and record device and WebView versions. Use the legacy measurements to set tolerances before M3 signoff. Treat a transfer whose memory use grows with total file size, duplicate active player instances, and a media/thumbnail event flood during scrolling as defects to resolve before rollout.

## 15. Risk register and decisions

| Risk or decision | Resolve by | Evidence required |
| --- | --- | --- |
| Archived APK uses a third-party-looking package ID. Current installations, signing, Google authorization, and OriginOS integration may depend on the chosen identity. | M1 | Verify the intended lineage, signer, side-by-side test identity, and approved release identity. Decide separately whether a future distribution needs a dedicated package. |
| Capacitor, Gradle, WebView, Media3, and codec versions might differ from the legacy toolchain. | M2 | Clean build, minimum-API/WebView launch, signed release build, and successful playback of the media fixture set on physical devices. |
| Native playback could stop when the WebView is backed out, rotated, or killed. | M2 | MediaSession lifecycle tests, lock-screen controls, route interruption, reconnection and real PiP tests on hardware. |
| Unscoped legacy data could leak across accounts or be lost during an upgrade. | M3 | Known-owner migration fixture, account-switch and failure recovery tests, legacy-data inventory, and forward-fix verification. |
| Upload/installation/release actions may be hard to reverse after completion. | M4 | Staging-only transfer and update trials. Verify uploaded records, candidate identity, and fallback release procedure before publication. |
| Existing Ficxus deployment may need CORS or contract changes for the web app. | M5 | Test exact preview and production origins, `Authorization`/`Range` handling, response header exposure, and legacy client compatibility. |
| Legacy workers or old browser routes could break during web cutover. | M5 | Same-origin migration and rollback rehearsals with existing storage, both worker versions, and legacy links. |

## 16. First implementation slice

Start with M0 and M1. Use the archived 2.22.0 APK and a test Ficxus account to document one Music flow and one Movies flow. Scaffold the React shell, install its bundled Android preview alongside the legacy app, and make one native plugin call from React. Then build the smallest media path with a real library item and native playback, including screen lock for audio and seek/PiP for video. Use that result and the private signed-upgrade trial to finalize the native adapter, package identity, and release checks before porting secondary screens.
