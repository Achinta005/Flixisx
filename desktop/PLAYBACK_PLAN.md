# One-click music playback in Flixisx Desktop

**Status** — Implementation plan for the Rust client launched with `cargo run`.

Clicking an available song should start the recording inside Flixisx and preserve the album, artist list, search results or playlist it came from. Rust manages selection, access, queue order and history. mpv decodes the audio and handles transport controls.

YouTube supplies catalog information in this design. Playback requires an authorized audio file in the signed-in user's Flixisx or connected Drive library. A catalog ID alone cannot supply that file. Direct streaming of protected music from YouTube is outside this plan.

## What changes for the listener

| Selection                               | Expected result                                                                                                                 |
| --------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------- |
| A song with one reliable library match  | Show Play. Start the file with one click and keep the original artwork and queue position.                                      |
| A song with several possible recordings | Show **Choose recording**. Ask once, remember the choice for this account and resume at the selected row.                 |
| A song with no accessible recording     | Show **Unavailable in library**. Offer **Add audio file** in the menu. Keep the current song playing.               |
| An album, artist or playlist            | Show the available count. Play in order, skipping unavailable rows without opening dialogs. Disable Play if none are available. |

For example, with an eight-song album, suppose tracks 1, 3 and 7 are in the library. Selecting track 3 starts it, Next goes to 7 and Previous from 3 goes to 1. All eight rows remain visible. If the listener adds track 4 before track 3 ends, it becomes the next song.

## How SimpMusic plays a song on desktop

[SimpMusic](https://github.com/maxrave-dev/SimpMusic#readme) supports in-app YouTube Music playback. Its Kotlin desktop client calls libmpv through Java Native Access (JNA). This walkthrough follows [core revision `1d3c115`](https://github.com/maxrave-dev/core/tree/1d3c115bf969f4ef6e17689d93f3c76ee9abb473), the version referenced by the app at review time.

1. **Select a row.** The [desktop player module](https://github.com/maxrave-dev/core/blob/1d3c115bf969f4ef6e17689d93f3c76ee9abb473/media/media-jvm/src/main/java/com/simpmusic/media_jvm/di/DesktopPlayerModule.kt#L40-L64) connects the shared player interface to `MpvPlayerAdapter`. The adapter keeps the [playlist, current index and shuffle order](https://github.com/maxrave-dev/core/blob/1d3c115bf969f4ef6e17689d93f3c76ee9abb473/media/media-jvm/src/main/java/com/simpmusic/media_jvm/mpv/MpvPlayerAdapter.kt#L365-L381) separately. Two appearances of the same song can occupy different positions.
2. **Prepare the recording.** The adapter [starts from the selected index](https://github.com/maxrave-dev/core/blob/1d3c115bf969f4ef6e17689d93f3c76ee9abb473/media/media-jvm/src/main/java/com/simpmusic/media_jvm/mpv/MpvPlayerAdapter.kt#L696-L702). A media item describes what the listener chose. A separate [playback source](https://github.com/maxrave-dev/core/blob/1d3c115bf969f4ef6e17689d93f3c76ee9abb473/media/media-jvm/src/main/java/com/simpmusic/media_jvm/mpv/MpvPlayerAdapter.kt#L392-L402) represents the recording available to the player. SimpMusic's [streaming layer](https://github.com/maxrave-dev/core/blob/1d3c115bf969f4ef6e17689d93f3c76ee9abb473/media/media-jvm/src/main/java/com/simpmusic/media_jvm/mpv/MpvPlayerAdapter.kt#L92-L122) supplies that source for supported online tracks. This is why the listener can select a YouTube song without matching it to an upload.
3. **Play inside the app.** The [native player](https://github.com/maxrave-dev/core/blob/1d3c115bf969f4ef6e17689d93f3c76ee9abb473/media/media-jvm/src/main/java/com/simpmusic/media_jvm/mpv/MpvPlayerAdapter.kt#L92-L106) owns a libmpv instance and receives events on a dedicated thread. The adapter decides [which song comes next](https://github.com/maxrave-dev/core/blob/1d3c115bf969f4ef6e17689d93f3c76ee9abb473/media/media-jvm/src/main/java/com/simpmusic/media_jvm/mpv/MpvPlayerAdapter.kt#L1072-L1115), prepares upcoming tracks and coordinates optional crossfades.
4. **Keep the controls in sync.** A seek can cause mpv to report that playback restarted. SimpMusic [checks the pause state and suppresses duplicate changes](https://github.com/maxrave-dev/core/blob/1d3c115bf969f4ef6e17689d93f3c76ee9abb473/media/media-jvm/src/main/java/com/simpmusic/media_jvm/mpv/MpvPlayer.kt#L615-L628). It also [distinguishes a natural ending from a stop or error](https://github.com/maxrave-dev/core/blob/1d3c115bf969f4ef6e17689d93f3c76ee9abb473/media/media-jvm/src/main/java/com/simpmusic/media_jvm/mpv/MpvPlayer.kt#L56-L78).

### What carries over to Flixisx

The key difference is where the recording comes from. Flixisx [looks for an uploaded copy](src/app/copies.rs) before it builds the queue. If that lookup fails, [the click handler](src/app.rs#L342-L350) opens the matching dialog before mpv receives anything. Changing the audio engine alone would leave that dialog in place.

Keep the original album row and its position while Rust prepares an authorized file through the existing Drive or Flixisx relay. For example, if the same recording appears at positions 2 and 6, selecting position 6 must highlight that occurrence and continue to position 7. Choosing a recording or seeking within it must preserve that position.

The first implementation can keep Flixisx's [windowless mpv audio process](src/player.rs#L92) and [embedded libmpv video player](src/embedded.rs). Evaluate preloading or crossfade after queue order, cancellation and playback history pass the checks below.

## Implementation order

### 1. Preserve the original queue

Today [play_list](src/app.rs#L342) replaces catalog rows with library files, removes duplicates and drops unavailable songs. After a manual choice, [finish_write](src/app/manage.rs#L639) starts a one-song queue. Fix this first. Swapping audio engines would leave both behaviours intact.

- Add a music queue in `src/app/queue.rs`. Give each occurrence a stable ID and keep its original `Item`. Keep intentional repeats. Store the active occurrence separately from any pending selection.
- Use the same queue for Home, Library, collections, playlists, the drawer and transport buttons. Preserve the displayed order at selection time. Changing the search must not rewrite an active queue.
- Keep the selected list and index while picking a recording. Cancel leaves playback untouched. Confirm resumes the original list at that occurrence. Ignore a late confirmation if the user has since started another queue.
- Keep movie playback on its existing path.

### 2. Determine which recordings are available

Extend [LibraryCopies](src/app/copies.rs) to return one of three results instead of a single optional file.

| Result    | Rust decision                                                                                                                 |
| --------- | ----------------------------------------------------------------------------------------------------------------------------- |
| Ready     | Use an accessible library track, a valid saved choice, or a unique match by normalized title, artist and compatible duration. |
| Ambiguous | Return candidate library IDs for a one-time choice. Preserve distinctions such as live, acoustic and studio versions.         |
| Missing   | Keep the catalog row and explain what is missing. Never silently substitute another recording.                                |

Rebuild the index after sync, upload or deletion. Recheck the selected file at playback time. Invalidate saved choices when access is lost. Scope choices to the current account and server. Reuse the existing upload flow in [manage.rs](src/app/manage.rs) for **Add audio file** and associate the new file only after the upload succeeds.

### 3. Hand the authorized file to mpv

1. Select an occurrence and resolve its library recording. Keep the catalog item for display and the library item for playback.
2. In [start_track](src/app.rs#L368), start a pending request with the existing `stream_request` counter. Keep the current music playing until the new session is ready. During that interval, disable automatic advancement of the old queue.
3. Pass only the library item to [Relay::start](src/relay.rs#L65). Reuse the existing Drive session renewal and byte-range support. Keep the catalog-ID guard in [resolve_stream](src/api.rs#L300).
4. When the session arrives, check the request ID, account and queue occurrence. Drop obsolete results. On failure, retain the previous queue and offer Retry.
5. Hand the private loopback address to [MpvPlayer::play](src/player.rs#L92). Keep the existing windowless audio process and IPC controls. Commit the new occurrence when the player starts. If startup fails after the old player stops, show the failure and allow replay of the previous item.
6. On natural completion, advance once to the next available occurrence. Stop at the end. A failed session, manual stop or explicit pause must never trigger automatic advancement.

### 4. Keep controls and history consistent

- In [collection.rs](src/app/collection.rs), [music.rs](src/app/music.rs) and [discover.rs](src/app/discover.rs), derive the row action, tooltip and collection count from the same availability result. Move manual reassignment into the song menu.
- In [playback.rs](src/app/playback.rs), use occurrence IDs for the playing indicator and drawer selection. Previous, Next and automatic advancement must share the same availability rules.
- In [taste.rs](src/app/taste.rs), wait for positive playback progress. Record the actual library file once per successful playback. Track the active playback ID separately from an outstanding request so the old song cannot be logged twice. Keep the catalog artwork on screen.
- On sign-out or server change, clear pending selections, saved choices, queue and relay handles. Ignore responses from the preceding account.

## Verification

Use synthetic silent audio, mock library responses and a loopback server. No live music account is needed for automated tests.

| Test                                              | Pass condition                                                                            |
| ------------------------------------------------- | ----------------------------------------------------------------------------------------- |
| A mixed album with repeated tracks                | Next and Previous preserve order and repetitions. Missing songs never interrupt playback. |
| Play the second occurrence, seek twice and resume | The selected row stays active. History records one play. Next follows that occurrence.     |
| Select a recording, cancel, then confirm          | Cancel preserves the old queue. Confirm keeps the whole album and the selected index.     |
| Add or remove a file during playback              | Availability and the next playable row update without restarting the current song.        |
| Select A, B and C rapidly while A responds last   | Only C starts. No stale relay survives and history records only actual playback.          |
| Expired session, failed sign-in or account change | No credentials reach mpv or logs. No stale playback starts. The UI explains recovery.     |
| Pause, seek, natural end and failed startup       | Controls work, natural end advances once, and a failure does not register a listen.       |
| Embedded movie regression                         | Video, subtitles, audio switching and fullscreen continue to work inside Flixisx.         |

Run `cargo test --offline --locked` and `cargo clippy --offline --locked --all-targets -- -D warnings` from `desktop/`. With libmpv and FFmpeg available, also run `cargo test --offline --locked embedded_video_controls -- --ignored`. Finish with a desktop walkthrough using an authorized test library.
