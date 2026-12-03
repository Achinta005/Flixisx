# Playlist agent helper

After uploading new songs, let an AI agent file them into playlists.

1. Put your DB url in `tools/playlist-agent/.env` (git-ignored): `MONGO_MUSIC_DB_URL=mongodb+srv://...`
2. `cd tools/playlist-agent && npm install` (once)
3. `node curator.js export > brief.txt` — new songs (not in any playlist) + existing playlists + instructions.
   Options: `--since 7` (songs added in last 7 days), `--all` (every song).
4. Give `brief.txt` to your agent (e.g. in Claude Code: "read brief.txt and write plan.json"). It writes `plan.json`.
5. `node curator.js apply plan.json` shows a dry run; add `--write` to apply.

Existing playlists are only ever added to (never emptied); unknown ids and names are skipped with a warning.

Progress logs (`[1.8s] Connected…`, `Reading playlists…`, counts, what is being written) go to stderr, so
`node curator.js export > brief.txt` keeps the file clean while you still see what is happening.
If you see a TLS/connection error, allow your IP in Atlas > Network Access and retry.
