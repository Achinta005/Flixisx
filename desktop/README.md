# Flixisx Desktop

## Native client

Run the Rust and egui client from this directory with `cargo run`. Music playback uses `mpv` on the system path. Embedded video uses libmpv ABI 2. On Ubuntu, install both with `sudo apt install mpv libmpv2`. A debug build can also load the matching library from `desktop/.native/` in this checkout. That directory is local and ignored by Git. The native build embeds assets from `desktop/assets` and the Inter font from `android/app/src/main/res/font`.

### Linux installation

From `desktop/`, run `./scripts/setup-bash` once to register the developer launcher and Bash shortcuts. Run it as your normal user. Open a new Bash terminal or run `source ~/.bashrc`. The shortcuts then work from any directory while this checkout stays in place.

| Command | Effect |
| --- | --- |
| `install flix` | Build the release package and install it with APT. Launch **Flixisx** from the applications menu or run `flixisx-desktop`. |
| `update flix` | Build and install the current checkout with a new Debian revision. Restart the production app to use the update. |
| `unstall flix` or `uninstall flix` | Remove the installed package. Your checkout, developer launcher and user data remain. |

The scripts require Cargo, `dpkg-dev` and `binutils`. Only the APT step uses sudo. For a standalone package run `./scripts/build-deb` and install the file it prints with `sudo apt install ./target/debian/flixisx-desktop_amd64.deb` on amd64. Build on the target distribution to match its system libraries.

**Flixisx** uses the existing `~/.config/flixisx` profile on Linux. **Flixisx Dev** uses `~/.config/flixisx-dev` and its own window ID. Run `cargo run` for development. Sign in once for the new development profile. `cargo run --release` shares the production identity. Both profiles can still access the same server account.

Drag the header to move the window, double-click it to maximize or restore, or drag an edge to resize. Video fullscreen hides the header.

![Native desktop home screen rendered with sample library data](preview.png)

Use **Ctrl+K** (**Cmd+K** on macOS) to search. **Escape** clears the active search. **Space** plays or pauses when focus is outside an input.

The default server is `https://server.achinta.me`. Existing profiles keep their saved server URL. Older desktop sessions may require a fresh sign-in after an HTTP 401. **Keep me signed in** saves the access and refresh tokens in the desktop configuration file. Clear the checkbox to keep them in memory for the current run only. Changing the server in Settings signs you out.

### Startup and settings

The animated waveform stays on screen until sign-in or the initial library result is ready. The client checks for library changes in the background every five minutes and after edits. If the server is unavailable, it retries after one minute. Saved songs can open offline.

Open **Settings** and press **Ctrl+K** to search the settings groups.

- **Accounts** shows your Flixisx and YouTube accounts. To link Google services, complete the Google permission prompt in Flixisx on Android with the same account, then choose **Check connection** on desktop.
- **Drive** shows storage and sync status. Select the video locations, sync a Drive, or disconnect it. Adding or reconnecting a Drive and granting upload permission use the same Android authorization step.
- **Library** shows media totals, uploads, thumbnail cache usage, automatic sync status, and playback options. Choose a 5, 10, or 15 second seek interval.
- **Offline** can keep selected playlists and folders or all uploaded songs on the device. YouTube references and videos are excluded. Linux Wi-Fi detection uses the default network route. Each account and server has a separate cache. **Off** suspends offline playback and downloads. **Clear offline cache** asks before removing local copies and switching offline mode off.
- **About** shows the server, response time and app version. Check for a newer desktop release and download its package from GitHub.

### Music

**Home** combines recent plays with **You may like**. **Daily Mix** selects up to 25 tracks from uploads, linked YouTube likes and catalog results. The ranking uses favourite songs, the server’s top artists and albums, library highlights, pinned artists and recent listening. It varies selections by day, gives other artists a turn, and leaves out muted artists and recently skipped recordings. The automatic queue extension uses the current song and a separate taste-based search, preserving the order of manually queued tracks.

The client reads the server taste profile during library sync and reports typed catalog searches after a 320 ms pause. When playback ends or changes, the desktop reports one play or early skip for the selected song, including YouTube Music. Switching before both 30 seconds and half the track counts as an early skip. Pausing, seeking, buffering and automatic advancement do not count as skips.

Reports include the full track length in `duration` and measured listening time in `listenedSeconds` and `completionRatio`. A server that rejects the extra fields with HTTP 400 or 422 gets a retry with the original Android fields. While offline, the client queues up to 100 reports in memory until the library reconnects during the same session. Desktop ranking uses up to 100 recent listening summaries even when the server does not support the extra fields. Signing out clears these summaries. Disabling **Keep me signed in** keeps them in memory for the current session.

The sidebar mixes artists from your uploads and YouTube Music. A small YouTube badge identifies online artists. Refreshing the library reshuffles the mix. If you have playlists, select **Artists** or **Playlists** above the shortcuts to switch lists.

**Library** has four tabs.

- **Songs** starts with uploaded songs, followed by linked likes and recommendations. Scrolling near the end loads the next group. Search checks uploads and YouTube together.
- **Albums** and **Artists** show your own groups first, then personalized collections. Online artist results come from YouTube Music artist pages. Search follows the selected tab. Select a collection to see its songs and related collections.
- **Folders** opens uploaded music folders, their songs and nested folders. Use **New folder** or **Upload songs**, or drop files into the Music window. Review the destination before uploading. Retry sends just the failed files. Deletion requires confirmation.

**Upload & Manage** shows uploaded music by folder. Drop audio files onto the window or choose files, review their destination, and confirm the upload. Use the row actions to rename, move or delete a song. Select a folder to create a subfolder or review folder deletion. Song, video and folder deletions require confirmation.

**Playlists** includes saved playlists and recommendations. Choose **New playlist** to name it and select uploads and YouTube results in one dialog. Selections persist across searches. Existing playlists have **Add songs**. The **…** menu also lets you add an individual song. Choose **Save to playlist** to save a whole collection.

[Preview the artist view](artists-preview.png) · [Preview mixed playlist creation](playlist-preview.png)

### Catalog playback

Catalog entries retain their original title, artist and source in the queue. An uploaded copy can play when its title, artist and duration match. The **…** menu can change or remove a manual link. Links stay on this device and clear on sign-out. Catalog search uses the desktop adapter, with an optional deployment override via `FLIXISX_CATALOG_URL`. Catalog requests do not include your Flixisx access token.

### Upload and manage videos

In **Movies**, open **Upload & Manage** to search videos and filter them by category. Choose **New category** to add one to a connected Google Drive. Uploads require a Drive account with upload access and a configured video destination.

Choose one or more files or drop them into the Movies window. Review the Drive destination and category before selecting **Upload**. Files go directly to Drive in chunks. If a batch fails partway through, **Retry** sends only the failed files.

Select **Rename** to edit a video title, the folder icon to move it to another category, or the trash icon to review deletion. Deletion requires confirmation and may also remove the file from Drive.

### Watch Drive videos

Select a video in **Movies**. The picture fills the player while preserving its aspect ratio. The controls fade out when idle. Move the pointer to bring them back. Hover over the timeline to preview a time, then click or drag and release to seek.

Flixisx saves your position every five seconds, on pause, when changing videos and on normal exit. Reopening an unfinished video pauses at the saved frame. Select **Continue** (Enter or Space) or **Start over**. Escape leaves the saved position intact. Finishing clears it. Positions in the first or last two seconds are ignored. Progress stays on this device in `video-progress.json` under the current profile, separated by account and server.

[Preview the resume prompt](resume-preview.png)

Right-click the picture or select **…** for playback speed, audio tracks, subtitles and fullscreen. The headphones and captions buttons open their respective menus directly. Use **Subtitles → Load subtitle file…** to add a local SRT, ASS or VTT file. When a list contains multiple videos, the video queue keeps their order separate from the music queue.

| Shortcut | Action |
| --- | --- |
| F or double-click the picture | Enter or leave borderless fullscreen without changing playback |
| Escape | Close the menu, exit fullscreen or return to the library |
| Space or single-click the picture | Play or pause |
| Left or right arrow | Seek by the interval configured in Settings |
| Up or down arrow, or mouse wheel | Adjust volume |
| M | Mute or restore volume |
| B | Cycle audio tracks |
| V | Cycle subtitles, including Off |
| C | Toggle audio and subtitle options |
| `[` or `]` | Decrease or increase playback speed |
| `=` | Restore normal speed |
| P or N | Previous or next video in the list |

[Preview the right-click menu](video-preview.png) · [Preview audio and subtitles](video-tracks-preview.png)

**Google Drive · Direct** means the desktop client requests byte ranges from Drive and forwards them to mpv over a private loopback connection. The Flixisx server handles session setup and renewal. If it cannot issue a direct session for a Drive video, playback stops unless you enable **Settings → Library → Server fallback for Drive videos**. **Flixisx server** means the server carries the media bytes. Files stored on the Flixisx server can use that route directly.

Run `cargo test` for the desktop checks. The API, upload and streaming tests use temporary loopback servers and sample sessions. With FFmpeg and libmpv installed, use `cargo test embedded_video_controls -- --ignored` to test decoding and controls with a synthetic silent video.

## Tauri client

Combines your polished **Flixisx React/Next.js UI** (`../web`) with a native **Rust + `mpv`** playback engine — giving you:
- **Zero Render bandwidth** (direct Google Drive streaming with Bearer token).
- **Full `.mkv`, `HEVC`/`AV1`, `AC3`/`DTS 5.1`, multi-audio, and embedded `.srt`/`.ass`/`.pgs` subtitle support**.
- **One codebase** producing both **Linux `.deb`** and **Windows `.exe` / `.msi`**.

## 1. Install Linux System Dependencies (one time)
```bash
sudo apt install -y \
  mpv \
  libwebkit2gtk-4.1-dev \
  build-essential \
  curl \
  wget \
  file \
  libxdo-dev \
  libssl-dev \
  libayatana-appindicator3-dev \
  librsvg2-dev
```

## 2. Install Tauri CLI (one time)
```bash
cargo install tauri-cli --version "^2" --locked
```

## 3. Run in Dev Mode
```bash
cd desktop
cargo tauri dev
```

## 4. Build Linux `.deb` Installer
```bash
cd desktop
cargo tauri build --bundles deb
# Output: desktop/src-tauri/target/release/bundle/deb/Flixisx_3.0.0_amd64.deb
```

## 5. Build Windows `.exe` Installer (NSIS / MSI)
On Windows (or in a GitHub Actions `windows-latest` runner):
```powershell
cd desktop
cargo tauri build --bundles nsis,msi
# Output: desktop\src-tauri\target\release\bundle\nsis\Flixisx_3.0.0_x64-setup.exe
```
Bundle `mpv.exe` alongside the app or install `mpv` via `winget install mpv`.

## Architecture
- `desktop/src-tauri/src/lib.rs` — Tauri v2 IPC commands (`mpv_play`, `mpv_seek_*`, `mpv_set_audio_track`, `mpv_set_sub_track`, `mpv_status`, etc.)
- `desktop/src-tauri/src/mpv.rs` — Native `mpv` IPC engine (Unix socket on Linux, named pipe on Windows)
- `web/src/lib/desktopMpv.ts` — Typed frontend bridge (`isTauriDesktop()`, `desktopMpv.*`)
