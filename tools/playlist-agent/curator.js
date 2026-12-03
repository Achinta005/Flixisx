#!/usr/bin/env node
/**
 * Playlist curator: feeds an AI agent what it needs to file NEW songs into playlists, then applies its plan.
 *
 *   node curator.js export [--since <days>] [--all]   → brief + new songs + existing playlists (give this to the agent)
 *   node curator.js apply plan.json [--write]         → validates the agent's plan; dry run unless --write
 *
 * DB URL: put it in tools/playlist-agent/.env as  MONGO_MUSIC_DB_URL=mongodb+srv://...   (git-ignored)
 *         or paste it into DB_URL below (then never commit this file).
 *
 * "New songs" = audio tracks that are in NO playlist yet (or added in the last --since days; --all = every track).
 * Plan format (the agent writes this):
 *   { "add":    [ { "playlist": "Romantic Hindi", "trackIds": ["<id>", ...] } ],
 *     "create": [ { "name": "New Name", "description": "…", "trackIds": ["<id>", ...] } ] }
 */
const fs = require('fs');
const path = require('path');

const DB_URL = ''; // ← optional: paste your Mongo URL here instead of using .env
const OWNER = 'shared';

function loadUrl() {
  if (process.env.MONGO_MUSIC_DB_URL) return process.env.MONGO_MUSIC_DB_URL;
  try {
    const m = fs.readFileSync(path.join(__dirname, '.env'), 'utf8').match(/^\s*MONGO_MUSIC_DB_URL\s*=\s*(.+?)\s*$/m);
    if (m) return m[1].replace(/^["']|["']$/g, '');
  } catch {}
  return DB_URL;
}

const { MongoClient, ObjectId } = require('mongodb');

async function connect() {
  const url = loadUrl();
  if (!url) { console.error('No DB url: set MONGO_MUSIC_DB_URL in tools/playlist-agent/.env or DB_URL in curator.js'); process.exit(1); }
  log('Connecting to MongoDB...');
  const c = new MongoClient(url, { serverSelectionTimeoutMS: 20000 });
  await c.connect();
  log('Connected to database ' + c.db().databaseName);
  return { c, db: c.db() };
}

// Progress goes to stderr so `export > brief.txt` stays clean (only the brief lands in the file).
const t0 = Date.now();
const log = (m) => console.error(`[${((Date.now() - t0) / 1000).toFixed(1)}s] ${m}`);

const clean = (s) => String(s ?? '').replace(/\s+/g, ' ').trim();

async function exportData(args) {
  const { c, db } = await connect();
  const all = args.includes('--all');
  const si = args.indexOf('--since'); const days = si >= 0 ? Number(args[si + 1]) : 0;
  log('Reading playlists...');
  const playlists = await db.collection('muxicsplaylists').find({ ownerId: OWNER }).toArray();
  log('  ' + playlists.length + ' playlists');
  const placed = new Set(playlists.flatMap((p) => (p.trackIds || []).map(String)));
  log('Reading folders and tracks...');
  const folders = Object.fromEntries((await db.collection('muxicsfolders').find({}).toArray()).map((f) => [String(f._id), f.name]));
  // Project only what is needed: full docs include big base64 cover images and make this very slow.
  const tracks = await db.collection('muxicstracks').find({ kind: { $ne: 'video' } }).project({ title: 1, artist: 1, album: 1, folderId: 1, createdAt: 1 }).toArray();
  log('  ' + tracks.length + ' audio tracks, ' + placed.size + ' already in a playlist');
  const byId = new Map(tracks.map((t) => [String(t._id), t]));
  const cutoff = days > 0 ? new Date(Date.now() - days * 86400000) : null;
  const fresh = tracks.filter((t) => all || (cutoff ? t.createdAt >= cutoff : false) || (!cutoff && !placed.has(String(t._id))));

  log('Selecting new songs (' + (all ? 'all tracks' : cutoff ? 'added in last ' + days + ' days' : 'not in any playlist') + '): ' + fresh.length + ' found');
  const out = [];
  out.push('# TASK FOR THE AGENT');
  out.push('File each NEW SONG below into the best existing playlist(s) and/or create new playlists.');
  out.push('Rules: a song may go in several playlists; prefer existing playlists; create a new playlist only if >=4 songs fit a clear theme');
  out.push('(language, mood, era, genre, movie, artist) and no existing playlist covers it. Use only song ids listed below and exact existing playlist names.');
  out.push('Judge mood/language from title, artist, album and folder; if unsure, leave the song out rather than guess.');
  out.push('Reply with ONLY a JSON plan saved to plan.json:');
  out.push('{"add":[{"playlist":"<existing name>","trackIds":["<id>"]}],"create":[{"name":"<new name>","description":"<one line>","trackIds":["<id>"]}]}');
  out.push('Then run:  node curator.js apply plan.json        (check the dry run)  →  node curator.js apply plan.json --write');
  out.push('');
  out.push(`# EXISTING PLAYLISTS (${playlists.length})  name | tracks | description | sample songs`);
  for (const p of playlists.sort((a, b) => a.name.localeCompare(b.name))) {
    const sample = (p.trackIds || []).slice(0, 4).map((id) => clean(byId.get(String(id))?.title).slice(0, 28)).filter(Boolean).join('; ');
    out.push(`${p.name} | ${(p.trackIds || []).length} | ${clean(p.description)} | ${sample}`);
  }
  out.push('');
  out.push(`# NEW SONGS (${fresh.length})  id | title | artist | album | folder`);
  for (const t of fresh) out.push([String(t._id), clean(t.title), clean(t.artist), clean(t.album), clean(folders[String(t.folderId)])].join(' | '));
  console.log(out.join('\n'));
  log('Brief written: ' + fresh.length + ' songs, ' + playlists.length + ' playlists. Give it to your agent, then run: node curator.js apply plan.json');
  await c.close();
}

async function applyPlan(file, write) {
  if (!file) { console.error('Usage: node curator.js apply plan.json [--write]'); process.exit(1); }
  log('Reading plan ' + file + '...');
  const plan = JSON.parse(fs.readFileSync(file, 'utf8'));
  log('  plan has ' + (plan.add || []).length + ' add(s) and ' + (plan.create || []).length + ' create(s)');
  const { c, db } = await connect();
  const pl = db.collection('muxicsplaylists'); const tr = db.collection('muxicstracks');
  const existing = new Map((await pl.find({ ownerId: OWNER }).toArray()).map((p) => [p.name, p]));
  const validIds = new Set((await tr.find({ kind: { $ne: 'video' } }).project({ _id: 1 }).toArray()).map((t) => String(t._id)));
  log('Loaded ' + existing.size + ' playlists and ' + validIds.size + ' valid track ids; validating plan...');
  const good = (ids) => [...new Set((ids || []).map(String))].filter((i) => validIds.has(i));
  const ops = []; const warn = [];

  for (const a of plan.add || []) {
    const p = existing.get(a.playlist);
    if (!p) { warn.push(`skip add: no playlist named "${a.playlist}"`); continue; }
    const have = new Set((p.trackIds || []).map(String));
    const ids = good(a.trackIds); const fresh = ids.filter((i) => !have.has(i));
    if (ids.length !== (a.trackIds || []).length) warn.push(`"${a.playlist}": ${(a.trackIds || []).length - ids.length} unknown/duplicate id(s) ignored`);
    if (fresh.length) ops.push({ kind: 'add', name: a.playlist, ids: fresh });
  }
  for (const n of plan.create || []) {
    const name = clean(n.name); const ids = good(n.trackIds);
    if (!name) { warn.push('skip create: empty name'); continue; }
    if (existing.has(name)) { warn.push(`skip create "${name}": already exists (use "add")`); continue; }
    if (ids.length < 1) { warn.push(`skip create "${name}": no valid ids`); continue; }
    ops.push({ kind: 'create', name, description: clean(n.description), ids });
  }

  log('Validated: ' + ops.length + ' change(s), ' + warn.length + ' warning(s)');
  for (const o of ops) console.log(`${o.kind === 'add' ? 'ADD   ' : 'CREATE'} ${String(o.ids.length).padStart(3)} → ${o.name}`);
  warn.forEach((w) => console.log('WARN  ' + w));
  if (!write) { console.log(`\nDry run: ${ops.length} change(s). Re-run with --write to apply.`); await c.close(); return; }

  log('Writing changes...');
  const now = new Date();
  for (const o of ops) {
    const ids = o.ids.map((i) => new ObjectId(i));
    if (o.kind === 'add') await pl.updateOne({ ownerId: OWNER, name: o.name }, { $addToSet: { trackIds: { $each: ids } }, $set: { updatedAt: now } });
    else await pl.insertOne({ ownerId: OWNER, name: o.name, description: o.description, trackIds: ids, createdAt: now, updatedAt: now, __v: 0 });
    log('  ' + (o.kind === 'add' ? 'added ' + o.ids.length + ' to' : 'created with ' + o.ids.length + ' songs:') + ' ' + o.name);
  }
  console.log(`\nApplied ${ops.length} change(s).`);
  await c.close();
}

(async () => {
  const [cmd, ...rest] = process.argv.slice(2);
  if (cmd === 'export') await exportData(rest);
  else if (cmd === 'apply') await applyPlan(rest.find((a) => !a.startsWith('--')), rest.includes('--write'));
  else { console.log('Usage:\n  node curator.js export [--since <days>] [--all]\n  node curator.js apply plan.json [--write]'); process.exit(cmd ? 1 : 0); }
})().catch((e) => {
  console.error('ERROR: ' + e.message);
  if (/ssl|tls|ECONN|ENOTFOUND|timed out|selection/i.test(e.message)) console.error('Hint: connection problem. Check the DB url, that this machine\'s IP is allowed in Atlas > Network Access, and that the cluster is not paused. Then retry.');
  process.exit(1);
});
