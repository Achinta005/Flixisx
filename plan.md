# Flixisx sharing plan

Owners can share a music folder or an individual library video on Android and Desktop. The owner picks people from a searchable list and assigns each person **Viewer** or **Editor**. No email entry is required.

The implementation spans this checkout and the separate Ficxus backend. Deploy Ficxus first. The apps check `GET /api/flixisx/shared-with-me` and hide sharing when the server returns 404.

- **Android** — Open a folder menu or a video in the player and choose **Share**. Find **Shared with me** under **Music → Library → Folders** or on the **Movies** home screen.
- **Desktop** — Choose **Share** from the music folder or video menu. Open **Shared with me** from the Music or Movies sidebar.

## Share a folder or video

1. Choose **Share** from a music folder or video menu. Show the item name at the top of the Android bottom sheet or Desktop dialog.
2. Show a search bar and the first page of users immediately. With an empty search, allow scrolling through all discoverable accounts except the signed-in user. Show a display name, unique public handle and avatar or initials.
3. Filter by name or handle as the owner types. Search the full directory on the server, ignore stale responses and restore the full list when the search is cleared.
4. Select one or more people. Default each selection to **Viewer** and provide a separate role selector for each person. Keep selections and roles across searches and pages.
5. Show the selected count and enable **Share** when at least one person is selected. On failure, keep the selections available for retry.
6. Show **People with access** in the same dialog. Let the owner change roles or remove access. Identify inherited access and link to the folder where the owner can change it.

Recipients open **Shared with me** in Music or Movies. Show the owner, item name and effective role. Keep playback history and resume positions separate for each account. Show an empty state when nothing is shared and offer a retry when the list fails to load.

## Permissions

| Action | Viewer | Editor | Owner |
| --- | :---: | :---: | :---: |
| Browse a shared music folder and play its songs | Yes | Yes | Yes |
| Play a shared video | Yes | Yes | Yes |
| Rename a shared video | No | Yes | Yes |
| Add songs, create subfolders and edit song metadata within a shared folder | No | Yes | Yes |
| Move songs within the same shared folder tree | No | Yes | Yes |
| Delete originals, move content outside the share or manage access | No | No | Yes |

- A music folder grant covers current and future songs and nested folders. Recalculate access when items move. A video grant covers only that video, including its artwork, and gives no access to sibling videos or its parent folder.
- When grants overlap, use the highest applicable role. Removing one grant leaves any other applicable grants in effect. Show the remaining access to the owner before confirming removal.
- Editor uploads belong to the folder owner and count against the owner's storage quota. Check permission and quota at upload start and completion.
- Keep shared items online-only for recipients in the first release. Leave public links, offline downloads and resharing out of scope.

## Implementation

### 1. Ficxus backend

The directory lists active, discoverable Flixisx accounts in pages of 30. It uses the profile name and a stable `fx-` handle derived from the account ID to distinguish duplicate names. Email addresses and linked account details stay private.

Authenticated routes under `/api/flixisx`

| Method and path | Purpose |
| --- | --- |
| `GET /users?search=&cursor=` | Page through discoverable users in stable order. Return only public profile fields and a recipient ID. |
| `GET /shares/{kind}/{itemId}` | Show the owner direct grants and inherited access. |
| `PUT /shares/{kind}/{itemId}/recipients` | Create or update the submitted recipient IDs and roles in one atomic request. Preserve unlisted grants. |
| `DELETE /shares/{kind}/{itemId}/recipients/{userId}` | Revoke a direct grant. |
| `GET /shared-with-me?kind=&cursor=` | List accessible music folders or videos with owner, effective role and allowed actions. |
| `GET /shared/stream/{id}` and `GET /shared/tracks/{id}/cover` | Stream media or load artwork with a fresh access check. |
| `PATCH /shared/tracks/{id}` | Edit song metadata or rename a video. |
| `PATCH /shared/tracks/{id}/move` | Move a song between folders within a common Editor grant. |
| `POST /shared/folders` | Create a subfolder under an editable music folder. |
| `POST /upload/session` and `POST /upload/complete` | Upload audio into an editable folder on behalf of its owner. |

- Store one grant per item kind, item ID and recipient ID. Record the owner and timestamps. Index incoming shares by recipient. Reference original media without copying files.
- Derive ownership from the signed-in account and stored item. Reject self-sharing, invalid roles, ineligible recipients and unsupported item types. Rate-limit directory searches.
- Enforce permissions on every listing, metadata, artwork, playback, upload and edit request. Check both source and destination for moves. Keep private library listings separate from shared results.
- Stream shared media through Ficxus with authenticated range requests for seeking. Never issue the owner's Drive token to recipients. On revocation, deny subsequent requests and end active streams where possible. Already buffered bytes cannot be recalled.

### 2. Android and Desktop

- **Android** — Add directory and sharing models and requests in `android/shared` (`Media.kt`, `LibraryApi.kt`). Connect `Vm.kt`, folder actions and both title-only Share actions in `FlixPlayer.kt` to the picker. Update `Data.kt` and `Player.kt` to route shared playback through Ficxus and bypass persistent media caching.
- **Desktop** — Extend `desktop/src/models.rs` and `desktop/src/api.rs`. Add the picker to folder and movie menus, and add **Shared with me** to both libraries. Use the authenticated server stream for shared videos even when optional Drive fallback is off. Preserve existing playback behavior for owned media.
- **Both clients** — Refresh access on opening a shared item, after edits and on library refresh. On access loss, stop playback, remove inaccessible queue entries and clear stale shared data. Clear account-specific state on sign-out.

### 3. Verification and rollout

Local checks use a disposable MongoDB database with test accounts and simulated Drive responses. The Kotlin and Rust API clients exchanged shares in both directions. Tests cover role enforcement, inherited access, range requests, revocation, editor uploads, moves and retained picker selections.

Before release, run the following checks with signed-in Android and Desktop apps on a staging server. Set `FLIXISX_MUSIC_QUOTA_BYTES` on each Ficxus instance if editor uploads should also respect a per-owner music storage limit. The Drive pool still checks available capacity.

- [ ] Share from Android to Desktop and back using two recipients with different roles. Check duplicate names, empty searches, pagination, retained selections and failed-request retries.
- [ ] Verify a viewer can play and seek but cannot edit through either client or the API. Verify an editor can rename a video without seeing its siblings.
- [ ] Verify folder inheritance, uploads, moves, overlapping grants and role downgrades. Confirm unrelated users cannot access media or artwork by ID.
- [ ] Revoke access during playback. Check the next range request, cached playback, queue, account switching and the remaining access shown in both clients.
- [ ] Confirm private library playback and downloads still work. Deploy backend support first and enable sharing only on compatible servers.
