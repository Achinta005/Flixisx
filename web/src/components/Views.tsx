'use client';

import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import {
  ArrowLeft,
  Check,
  ChevronDown,
  ChevronRight,
  Cloud,
  CloudOff,
  CloudUpload,
  Disc3,
  Film,
  Folder as FolderIcon,
  FolderPlus,
  Heart,
  LayoutGrid,
  Library,
  List,
  ListMusic,
  Loader2,
  Music2,
  Play,
  Plus,
  RefreshCw,
  Search,
  Shuffle,
  Trash2,
  Upload,
  User,
  X,
  Youtube,
} from 'lucide-react';
import { ENABLE_MOVIES_SECTION, useFlixisx } from '@/context/FlixisxContext';
import { api } from '@/lib/api';
import type { Playlist, PlaylistDetail, Track, YouTubeCollection } from '@/lib/types';
import { AddSongsModal, CollectionCard, CoverArt, fmtSize, fmtTime, TrackCard, TrackRow } from './MediaCards';

export type PageRoute =
  | { name: 'home' }
  | { name: 'search'; query?: string }
  | { name: 'library'; tab?: string }
  | { name: 'playlists' }
  | { name: 'playlist'; id: string }
  | { name: 'favourites' }
  | { name: 'upload' }
  | { name: 'settings' }
  | { name: 'yt_collection'; collection: YouTubeCollection };

function EditorialSearchBar({
  value,
  onChange,
  placeholder,
  loading = false,
}: {
  value: string;
  onChange: (v: string) => void;
  placeholder: string;
  loading?: boolean;
}) {
  const [focused, setFocused] = useState(false);
  const inputRef = useRef<HTMLInputElement | null>(null);

  // Press "/" anywhere outside an input to quickly focus search; Escape clears
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName;
      if (e.key === '/' && tag !== 'INPUT' && tag !== 'TEXTAREA') {
        e.preventDefault();
        inputRef.current?.focus();
      } else if (e.key === 'Escape' && document.activeElement === inputRef.current) {
        if (value) onChange('');
        inputRef.current?.blur();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [value, onChange]);

  const active = focused || value.length > 0;

  return (
    <motion.div
      animate={{ width: active ? undefined : undefined }}
      className={`relative w-full transition-[width,background-color,border-color,box-shadow] duration-300 ease-[cubic-bezier(0.22,1,0.36,1)] ${
        active ? 'sm:w-[360px]' : 'sm:w-[270px]'
      }`}
    >
      <div
        className={`relative flex items-center rounded-xl border backdrop-blur-md transition-all duration-300 overflow-hidden ${
          focused
            ? 'bg-[#171422] border-[#2dd4bf]/45 shadow-[0_0_0_3px_rgba(45,212,191,0.08),0_10px_30px_-10px_rgba(0,0,0,0.6)]'
            : 'bg-[#13101d]/90 border-[#242130] hover:border-[#373245]'
        }`}
      >
        <Search
          className={`w-4 h-4 ml-3.5 shrink-0 transition-colors duration-200 ${
            focused ? 'text-[#2dd4bf]' : 'text-[#8e879e]'
          }`}
        />
        <input
          ref={inputRef}
          type="text"
          value={value}
          onChange={(e) => onChange(e.target.value)}
          onFocus={() => setFocused(true)}
          onBlur={() => setFocused(false)}
          placeholder={placeholder}
          className="w-full bg-transparent px-3 py-2.5 text-[13px] text-[#f4f1fa] placeholder:text-[#5b556b] outline-none focus:outline-none focus-visible:outline-none"
        />

        <div className="pr-3 flex items-center shrink-0 min-w-[28px] justify-end">
          <AnimatePresence mode="wait" initial={false}>
            {loading ? (
              <motion.span
                key="loader"
                initial={{ opacity: 0, scale: 0.7 }}
                animate={{ opacity: 1, scale: 1 }}
                exit={{ opacity: 0, scale: 0.7 }}
                transition={{ duration: 0.15 }}
                className="flex items-center"
              >
                <Loader2 className="w-3.5 h-3.5 animate-spin text-[#2dd4bf]" />
              </motion.span>
            ) : value ? (
              <motion.button
                key="clear"
                type="button"
                initial={{ opacity: 0, scale: 0.7, rotate: -45 }}
                animate={{ opacity: 1, scale: 1, rotate: 0 }}
                exit={{ opacity: 0, scale: 0.7, rotate: 45 }}
                whileTap={{ scale: 0.85 }}
                transition={{ duration: 0.16 }}
                onClick={() => {
                  onChange('');
                  inputRef.current?.focus();
                }}
                className="p-1 rounded-full text-[#8e879e] hover:text-[#f4f1fa] hover:bg-[#242130] transition-colors cursor-pointer"
                aria-label="Clear search"
              >
                <X className="w-3.5 h-3.5" />
              </motion.button>
            ) : !focused ? (
              <motion.kbd
                key="hint"
                initial={{ opacity: 0, y: 2 }}
                animate={{ opacity: 1, y: 0 }}
                exit={{ opacity: 0, y: -2 }}
                transition={{ duration: 0.15 }}
                className="hidden sm:inline-flex h-5 w-5 items-center justify-center rounded-[5px] border border-[#242130] bg-[#0d0b14] text-[10px] font-mono-num text-[#5b556b] select-none"
              >
                /
              </motion.kbd>
            ) : null}
          </AnimatePresence>
        </div>

        {/* Smooth teal focus underline sweep */}
        <motion.span
          aria-hidden="true"
          initial={false}
          animate={{ scaleX: focused ? 1 : 0, opacity: focused ? 1 : 0 }}
          transition={{ duration: 0.28, ease: [0.22, 1, 0.36, 1] }}
          className="absolute inset-x-0 bottom-0 h-[1.5px] bg-gradient-to-r from-transparent via-[#2dd4bf] to-transparent origin-center pointer-events-none"
        />
      </div>
    </motion.div>
  );
}

function CreateFolderBar({
  onCreate,
  placeholder = 'New folder name…',
  className = 'max-w-md',
}: {
  onCreate: (name: string) => Promise<void> | void;
  placeholder?: string;
  className?: string;
}) {
  const [name, setName] = useState('');
  const [busy, setBusy] = useState(false);
  const [focused, setFocused] = useState(false);

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    const clean = name.trim();
    if (!clean || busy) return;
    setBusy(true);
    try {
      await onCreate(clean);
      setName('');
    } finally {
      setBusy(false);
    }
  }

  return (
    <form
      onSubmit={handleSubmit}
      className={`flex items-center gap-2 rounded-xl border p-1.5 pl-3 transition-all duration-200 ${className} ${
        focused
          ? 'bg-[#171422] border-[#2dd4bf]/50 shadow-[0_0_0_3px_rgba(45,212,191,0.08)]'
          : 'bg-[#13101d] border-[#242130] hover:border-[#373245]'
      }`}
    >
      <FolderPlus className={`w-4 h-4 shrink-0 transition-colors ${focused ? 'text-[#2dd4bf]' : 'text-[#8e879e]'}`} />
      <input
        type="text"
        value={name}
        onChange={(e) => setName(e.target.value)}
        onFocus={() => setFocused(true)}
        onBlur={() => setFocused(false)}
        placeholder={placeholder}
        className="flex-1 min-w-0 bg-transparent py-1.5 text-[13px] text-[#f4f1fa] placeholder:text-[#5b556b] outline-none focus-visible:outline-none"
      />
      <motion.button
        whileTap={{ scale: 0.94 }}
        type="submit"
        disabled={!name.trim() || busy}
        className="px-3.5 py-1.5 rounded-lg bg-[#f4f1fa] hover:opacity-90 text-[12px] font-semibold text-[#09080e] flex items-center gap-1.5 disabled:opacity-35 transition cursor-pointer shrink-0"
      >
        {busy ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Plus className="w-3.5 h-3.5" />}
        Create
      </motion.button>
    </form>
  );
}

function SectionHeader({
  title,
  action,
  onAction,
}: {
  title: string;
  action?: string;
  onAction?: () => void;
}) {
  return (
    <div className="flex items-baseline justify-between mb-4">
      <h2 className="font-display text-[20px] font-semibold tracking-[-0.015em] text-[#f4f1fa]">{title}</h2>
      {action && onAction && (
        <button
          onClick={onAction}
          className="text-[12px] font-medium text-[#8e879e] hover:text-[#2dd4bf] transition-colors cursor-pointer"
        >
          {action}
        </button>
      )}
    </div>
  );
}

export function HomeView({
  navigate,
  onAddToPlaylist,
}: {
  navigate: (r: PageRoute) => void;
  onAddToPlaylist: (t: Track) => void;
}) {
  const {
    mode,
    audioTracks,
    videoTracks,
    playlists,
    favourites,
    ytConnected,
    ytTaste,
    recentPlayed,
    playList,
    isFavPlaylist,
  } = useFlixisx();

  const h = new Date().getHours();
  const greeting = h < 5 ? 'Late night' : h < 12 ? 'Good morning' : h < 17 ? 'Good afternoon' : 'Good evening';

  const recentUploads = useMemo(
    () => [...audioTracks].sort((a, b) => (b.createdAt || '').localeCompare(a.createdAt || '')).slice(0, 12),
    [audioTracks],
  );

  const mix = useMemo(() => {
    const pool = [...audioTracks, ...(ytTaste?.liked || [])];
    return [...pool].sort(() => Math.random() - 0.5).slice(0, 30);
  }, [audioTracks, ytTaste?.liked]);

  if (mode === 'movies') {
    const favVideos = favourites.songs.filter((t) => t.kind === 'video');
    return (
      <div className="space-y-10">
        {/* Editorial atmospheric spotlight header */}
        <div className="relative overflow-hidden rounded-xl min-h-[200px] sm:min-h-[220px] flex flex-col justify-end p-6 sm:p-8 bg-[#09080e]">
          <img
            src="/auth/slide-1.jpg"
            alt=""
            aria-hidden="true"
            className="absolute inset-0 w-full h-full object-cover object-center opacity-50 brightness-[0.72] select-none pointer-events-none"
          />
          <div className="absolute inset-0 bg-gradient-to-t from-[#0d0b14] via-[#0d0b14]/55 to-transparent" />
          <div className="absolute inset-0 bg-gradient-to-r from-[#0d0b14]/85 via-[#0d0b14]/30 to-transparent" />

          <div className="relative z-10 flex flex-col sm:flex-row sm:items-end justify-between gap-5">
            <div>
              <p className="text-[11px] font-medium uppercase tracking-[0.14em] text-[#2dd4bf] mb-2">
                Movies &amp; Drive
              </p>
              <h1 className="font-display text-3xl sm:text-[40px] font-bold tracking-[-0.03em] leading-[1.08] text-[#f4f1fa]">
                {greeting}
              </h1>
              <p className="text-[13px] text-[#b8b1c6] mt-2 font-mono-num">
                {videoTracks.length} {videoTracks.length === 1 ? 'video' : 'videos'} synced from Google Drive
              </p>
            </div>
            <div className="flex flex-wrap gap-2.5">
              {videoTracks.length > 0 && (
                <button
                  onClick={() => playList(videoTracks, 0)}
                  className="px-5 py-2.5 rounded-lg bg-[#f4f1fa] hover:opacity-90 text-[13px] font-semibold text-[#09080e] flex items-center gap-2 transition cursor-pointer"
                >
                  <Play className="w-3.5 h-3.5 fill-current" /> Watch latest
                </button>
              )}
              <button
                onClick={() => navigate({ name: 'settings' })}
                className="px-5 py-2.5 rounded-lg border border-[#f4f1fa]/20 bg-[#09080e]/50 backdrop-blur hover:bg-[#171422] text-[13px] font-medium text-[#f4f1fa] transition cursor-pointer"
              >
                Manage Drive
              </button>
            </div>
          </div>
        </div>

        {favVideos.length > 0 && (
          <section>
            <SectionHeader title="Favourite videos" action="See all" onAction={() => navigate({ name: 'favourites' })} />
            <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
              {favVideos.slice(0, 12).map((v, i) => (
                <TrackCard key={`favv-${v._id}`} track={v} onPlay={() => playList(favVideos, i)} />
              ))}
            </div>
          </section>
        )}

        {videoTracks.length === 0 ? (
          <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-12 text-center">
            <Film className="w-8 h-8 text-[#5b556b] mx-auto mb-3" />
            <p className="text-[15px] font-medium text-[#f4f1fa]">No videos synced yet</p>
            <p className="text-[13px] text-[#8e879e] mt-1">Connect your Google Drive in Settings to stream your movies.</p>
          </div>
        ) : (
          <section>
            <SectionHeader title="All videos" action="See all" onAction={() => navigate({ name: 'library' })} />
            <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
              {videoTracks.slice(0, 16).map((v, i) => (
                <TrackCard key={v._id} track={v} onPlay={() => playList(videoTracks, i)} />
              ))}
            </div>
          </section>
        )}
      </div>
    );
  }

  return (
    <div className="space-y-10">
      {/* Editorial Atmospheric Spotlight — matches AuthScreen craft */}
      <div className="relative overflow-hidden rounded-xl min-h-[200px] sm:min-h-[224px] flex flex-col justify-end p-6 sm:p-8 bg-[#09080e]">
        <img
          src="/auth/slide-2.jpg"
          alt=""
          aria-hidden="true"
          className="absolute inset-0 w-full h-full object-cover object-center opacity-55 brightness-[0.68] contrast-[1.06] select-none pointer-events-none"
        />
        <div className="absolute inset-0 bg-gradient-to-t from-[#0d0b14] via-[#0d0b14]/50 to-transparent" />
        <div className="absolute inset-0 bg-gradient-to-r from-[#0d0b14]/90 via-[#0d0b14]/35 to-transparent" />

        <div className="relative z-10 flex flex-col sm:flex-row sm:items-end justify-between gap-5">
          <div>
            <p className="text-[11px] font-medium uppercase tracking-[0.14em] text-[#2dd4bf] mb-2">
              Personal Library
            </p>
            <h1 className="font-display text-3xl sm:text-[40px] font-bold tracking-[-0.03em] leading-[1.08] text-[#f4f1fa]">
              {greeting}
            </h1>
            <p className="mt-2 text-[13px] text-[#b8b1c6] font-mono-num">
              {audioTracks.length} uploaded · {ytConnected ? 'YouTube connected' : 'YouTube Music ready'}
            </p>
          </div>
          <div className="flex flex-wrap gap-2.5">
            <button
              disabled={mix.length === 0}
              onClick={() => playList(mix, 0)}
              className="px-5 py-2.5 rounded-lg bg-[#f4f1fa] hover:opacity-90 text-[13px] font-semibold text-[#09080e] flex items-center gap-2 disabled:opacity-40 transition cursor-pointer"
            >
              <Shuffle className="w-3.5 h-3.5" /> Play mix
            </button>
            <button
              onClick={() => navigate({ name: 'upload' })}
              className="px-5 py-2.5 rounded-lg border border-[#f4f1fa]/20 bg-[#09080e]/50 backdrop-blur hover:bg-[#171422] text-[13px] font-medium text-[#f4f1fa] flex items-center gap-2 transition cursor-pointer"
            >
              <Upload className="w-3.5 h-3.5 text-[#b8b1c6]" /> Upload
            </button>
          </div>
        </div>
      </div>

      {/* Recently Played */}
      {recentPlayed.length > 0 && (
        <section>
          <SectionHeader title="Recently played" />
          <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
            {recentPlayed.slice(0, 12).map((t, i) => (
              <TrackCard key={t._id} track={t} onPlay={() => playList(recentPlayed, i)} onAddToPlaylist={onAddToPlaylist} />
            ))}
          </div>
        </section>
      )}

      {/* Favourites (songs & playlists only; YouTube channels are app-only) */}
      {(favourites.songs.length > 0 || favourites.playlistIds.length > 0) && (
        <section>
          <SectionHeader title="Favourites" action="See all" onAction={() => navigate({ name: 'favourites' })} />
          <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
            {favourites.songs.slice(0, 8).map((t, i) => (
              <TrackCard
                key={`fav-${t._id}`}
                track={t}
                onPlay={() => playList(favourites.songs, i)}
                onAddToPlaylist={onAddToPlaylist}
              />
            ))}
            {playlists
              .filter((p) => isFavPlaylist(p._id))
              .slice(0, 4)
              .map((p) => (
                <div
                  key={`favp-${p._id}`}
                  onClick={() => navigate({ name: 'playlist', id: p._id })}
                  className="group w-[156px] shrink-0 cursor-pointer"
                >
                  <div className="w-full aspect-square rounded-lg bg-[#171422] border border-[#242130]/70 flex items-center justify-center mb-2.5 transition-colors group-hover:bg-[#1f1b2d]">
                    <ListMusic className="w-8 h-8 text-[#8e879e] group-hover:text-[#2dd4bf] transition-colors" />
                  </div>
                  <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{p.name}</p>
                  <p className="text-[12px] text-[#8e879e] mt-0.5">{p.trackCount} songs · Playlist</p>
                </div>
              ))}
          </div>
        </section>
      )}

      {/* Your Liked Songs from YouTube */}
      {ytTaste && ytTaste.liked.length > 0 && (
        <section>
          <SectionHeader title="Your liked songs on YouTube" />
          <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
            {ytTaste.liked.slice(0, 15).map((t, i) => (
              <TrackCard key={t._id} track={t} onPlay={() => playList(ytTaste.liked, i)} onAddToPlaylist={onAddToPlaylist} />
            ))}
          </div>
        </section>
      )}

      {/* Subscribed YouTube Channels */}
      {ytTaste && ytTaste.channels.length > 0 && (
        <section>
          <SectionHeader title="Your YouTube channels" />
          <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
            {ytTaste.channels.slice(0, 12).map((c) => (
              <CollectionCard
                key={c.id}
                collection={c}
                onOpen={() => navigate({ name: 'yt_collection', collection: c })}
              />
            ))}
          </div>
        </section>
      )}

      {/* Recently Added */}
      {recentUploads.length > 0 && (
        <section>
          <SectionHeader title="Recently added" action="See all" onAction={() => navigate({ name: 'library' })} />
          <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
            {recentUploads.map((t, i) => (
              <TrackCard key={t._id} track={t} onPlay={() => playList(recentUploads, i)} onAddToPlaylist={onAddToPlaylist} />
            ))}
          </div>
        </section>
      )}

      {/* Playlists */}
      {playlists.length > 0 && (
        <section>
          <SectionHeader title="Your playlists" action="See all" onAction={() => navigate({ name: 'playlists' })} />
          <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-5">
            {playlists.slice(0, 10).map((p) => (
              <div
                key={p._id}
                onClick={() => navigate({ name: 'playlist', id: p._id })}
                className="group cursor-pointer"
              >
                <div className="w-full aspect-square rounded-lg bg-[#171422] border border-[#242130]/70 flex items-center justify-center mb-2.5 transition-colors group-hover:bg-[#1f1b2d]">
                  <ListMusic className="w-8 h-8 text-[#8e879e] group-hover:text-[#f4f1fa] transition-colors" />
                </div>
                <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{p.name}</p>
                <p className="text-[12px] text-[#8e879e] mt-0.5">{p.trackCount} songs</p>
              </div>
            ))}
          </div>
        </section>
      )}
    </div>
  );
}

export function SearchView({
  initialQuery = '',
  navigate,
  onAddToPlaylist,
}: {
  initialQuery?: string;
  navigate: (r: PageRoute) => void;
  onAddToPlaylist: (t: Track) => void;
}) {
  const { tracks, playList } = useFlixisx();
  const [q, setQ] = useState(initialQuery);
  const [submitted, setSubmitted] = useState(initialQuery);
  const [scope, setScope] = useState<'all' | 'library' | 'youtube'>('all');
  const [suggestions, setSuggestions] = useState<string[]>([]);
  const [ytTracks, setYtTracks] = useState<Track[]>([]);
  const [ytCollections, setYtCollections] = useState<YouTubeCollection[]>([]);
  const [searching, setSearching] = useState(false);

  const libHits = useMemo(() => {
    const needle = q.trim().toLowerCase();
    if (!needle) return [];
    return tracks.filter(
      (t) =>
        t.title.toLowerCase().includes(needle) ||
        t.artist.toLowerCase().includes(needle) ||
        t.album.toLowerCase().includes(needle),
    );
  }, [tracks, q]);

  useEffect(() => {
    const clean = q.trim();
    if (!clean || clean === submitted || scope === 'library') {
      setSuggestions([]);
      return;
    }
    const t = window.setTimeout(() => {
      void api.suggestYoutube(clean).then(setSuggestions).catch(() => setSuggestions([]));
    }, 220);
    return () => window.clearTimeout(t);
  }, [q, submitted, scope]);

  async function runSearch(query: string) {
    const clean = query.trim();
    if (!clean) return;
    setQ(clean);
    setSubmitted(clean);
    setSuggestions([]);
    if (scope === 'library') return;
    setSearching(true);
    try {
      const [songs, channels, playlists] = await Promise.all([
        api.searchYoutube(clean, 'song'),
        api.searchYoutube(clean, 'channel').catch(() => ({ tracks: [], collections: [] })),
        api.searchYoutube(clean, 'playlist').catch(() => ({ tracks: [], collections: [] })),
      ]);
      setYtTracks(songs.tracks);
      setYtCollections([...channels.collections, ...playlists.collections]);
    } finally {
      setSearching(false);
    }
  }

  useEffect(() => {
    if (initialQuery.trim()) void runSearch(initialQuery);
  }, [initialQuery]); // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <div className="space-y-6">
      <div className="flex flex-col gap-3">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void runSearch(q);
          }}
          className="flex items-center gap-3 rounded-2xl bg-[#181426] border border-white/10 px-4 py-3 focus-within:border-violet-400"
        >
          <Search className="w-5 h-5 text-[#958da1]" />
          <input
            type="text"
            autoFocus
            value={q}
            onChange={(e) => setQ(e.target.value)}
            placeholder="Search songs, artists, albums, YouTube…"
            className="w-full bg-transparent text-sm text-white outline-none placeholder:text-[#7e7691]"
          />
          {q && (
            <button
              type="button"
              onClick={() => {
                setQ('');
                setSubmitted('');
                setYtTracks([]);
                setYtCollections([]);
              }}
              className="text-[#958da1] hover:text-white"
            >
              <X className="w-4 h-4" />
            </button>
          )}
        </form>

        <div className="flex gap-2">
          {(['all', 'library', 'youtube'] as const).map((s) => (
            <button
              key={s}
              onClick={() => setScope(s)}
              className={`px-4 py-1.5 rounded-full text-xs font-semibold capitalize transition ${
                scope === s ? 'bg-violet-600 text-white' : 'bg-[#181426] text-[#b7afc8] hover:text-white border border-white/10'
              }`}
            >
              {s === 'library' ? `Library (${libHits.length})` : s}
            </button>
          ))}
        </div>
      </div>

      {/* Live YouTube Suggestions */}
      {suggestions.length > 0 && q.trim() !== submitted && (
        <div className="rounded-2xl bg-[#181426] border border-white/10 p-2 space-y-1">
          {suggestions.map((s) => (
            <button
              key={s}
              onClick={() => void runSearch(s)}
              className="w-full flex items-center gap-3 rounded-xl px-3 py-2 text-left hover:bg-[#221d2f] transition"
            >
              <Search className="w-4 h-4 text-[#958da1]" />
              <span className="text-sm text-white">{s}</span>
            </button>
          ))}
        </div>
      )}

      {scope !== 'youtube' && libHits.length > 0 && (
        <section>
          <SectionHeader title={`In your library (${libHits.length})`} />
          <div className="space-y-2">
            {libHits.slice(0, 25).map((t, i) => (
              <TrackRow key={t._id} track={t} onPlay={() => playList(libHits, i)} onAddToPlaylist={onAddToPlaylist} />
            ))}
          </div>
        </section>
      )}

      {scope !== 'library' && searching && (
        <div className="flex items-center justify-center py-10">
          <Loader2 className="w-6 h-6 animate-spin text-teal-400" />
        </div>
      )}

      {scope !== 'library' && !searching && ytCollections.length > 0 && (
        <section>
          <SectionHeader title="Channels & Playlists on YouTube" />
          <div className="flex gap-4 overflow-x-auto pb-2">
            {ytCollections.map((c) => (
              <CollectionCard
                key={`${c.kind}-${c.id}`}
                collection={c}
                onOpen={() => navigate({ name: 'yt_collection', collection: c })}
              />
            ))}
          </div>
        </section>
      )}

      {scope !== 'library' && !searching && ytTracks.length > 0 && (
        <section>
          <SectionHeader title="YouTube Songs" />
          <div className="space-y-2">
            {ytTracks.map((t, i) => (
              <TrackRow key={t._id} track={t} onPlay={() => playList(ytTracks, i)} onAddToPlaylist={onAddToPlaylist} />
            ))}
          </div>
        </section>
      )}
    </div>
  );
}

export function YouTubeCollectionView({
  collection,
  onBack,
  navigate,
  onAddToPlaylist,
}: {
  collection: YouTubeCollection;
  onBack?: () => void;
  navigate: (r: PageRoute) => void;
  onAddToPlaylist: (t: Track) => void;
}) {
  const { playList, isFavChannel, toggleFavChannel } = useFlixisx();
  const [tracks, setTracks] = useState<Track[]>([]);
  const [loading, setLoading] = useState(true);
  const [err, setErr] = useState<string | null>(null);

  useEffect(() => {
    setLoading(true);
    setErr(null);
    const rawId = collection.id || collection.url?.split('/').pop() || '';
    void api
      .browseYoutube(collection.kind, rawId)
      .then((res) => setTracks(res.tracks))
      .catch((e: any) => setErr(e?.message || 'Could not load YouTube collection'))
      .finally(() => setLoading(false));
  }, [collection]);

  const isChannel = collection.kind === 'channel';
  const fav = isChannel && isFavChannel(collection.url || collection.id);

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between gap-4">
        <button
          onClick={() => (onBack ? onBack() : navigate({ name: 'home' }))}
          className="inline-flex items-center gap-2 text-sm font-medium text-[#8e879e] hover:text-[#f4f1fa] transition-colors cursor-pointer"
        >
          <ArrowLeft className="w-4 h-4" /> Back
        </button>
        {isChannel && (
          <button
            onClick={() => void toggleFavChannel(collection)}
            className={`px-4 py-2 rounded-full text-xs font-semibold flex items-center gap-2 border transition ${
              fav ? 'bg-pink-500/20 border-pink-500/40 text-pink-300' : 'bg-[#181426] border-white/10 text-white hover:bg-[#221d2f]'
            }`}
          >
            <Heart className={`w-4 h-4 ${fav ? 'fill-pink-500 text-pink-500' : ''}`} />
            {fav ? 'Favourited Channel' : 'Favourite Channel'}
          </button>
        )}
      </div>

      <div className="flex items-center gap-4 rounded-3xl bg-[#181426] border border-white/10 p-6">
        <div className="w-20 h-20 rounded-2xl overflow-hidden bg-[#26203a] flex items-center justify-center shrink-0">
          {collection.art ? (
            <img src={collection.art} alt={collection.title} className="w-full h-full object-cover" />
          ) : (
            <Youtube className="w-8 h-8 text-red-500" />
          )}
        </div>
        <div className="min-w-0 flex-1">
          <p className="text-xs font-semibold uppercase tracking-wider text-red-400">{collection.kind}</p>
          <h1 className="text-2xl font-bold text-white truncate">{collection.title}</h1>
          <p className="text-sm text-[#b7afc8]">{tracks.length} tracks</p>
        </div>
        {tracks.length > 0 && (
          <button
            onClick={() => playList(tracks, 0)}
            className="px-5 py-2.5 rounded-full bg-violet-600 hover:bg-violet-500 text-sm font-semibold text-white flex items-center gap-2"
          >
            <Play className="w-4 h-4 fill-current" /> Play all
          </button>
        )}
      </div>

      {loading ? (
        <div className="flex justify-center py-12">
          <Loader2 className="w-6 h-6 animate-spin text-teal-400" />
        </div>
      ) : err ? (
        <div className="rounded-2xl bg-red-500/10 border border-red-500/30 p-6 text-sm text-red-300">{err}</div>
      ) : (
        <div className="space-y-2">
          {tracks.map((t, i) => (
            <TrackRow key={t._id} track={t} onPlay={() => playList(tracks, i)} onAddToPlaylist={onAddToPlaylist} />
          ))}
        </div>
      )}
    </div>
  );
}

// Module-level cache so returning from an album/artist never resets or refetches Library rows
const libraryFeedCache = {
  seedKey: '',
  ytRecSongs: [] as Track[],
  ytRecAlbums: [] as YouTubeCollection[],
  ytRecArtists: [] as YouTubeCollection[],
  feedYtSongs: [] as Track[],
  feedCursor: 0,
  hasMoreFeed: true,
};

export function LibraryView({
  initialTab,
  onTabChange,
  navigate,
  onAddToPlaylist,
}: {
  initialTab?: string;
  onTabChange?: (tab: string) => void;
  navigate: (r: PageRoute) => void;
  onAddToPlaylist: (t: Track) => void;
}) {
  const {
    mode,
    audioTracks,
    videoTracks,
    folders,
    favourites,
    ytTaste,
    recentPlayed,
    unifiedTaste,
    updateTasteControls,
    playList,
    createFolder,
    deleteFolder,
    deleteTrack,
    confirm,
  } = useFlixisx();

  const validTabs = new Set(['songs', 'albums', 'artists', 'folders', 'videos']);
  const [tab, setTab] = useState<'songs' | 'albums' | 'artists' | 'folders' | 'videos'>(() => {
    if (initialTab && validTabs.has(initialTab)) return initialTab as any;
    return mode === 'movies' ? 'videos' : 'songs';
  });
  const [selectedFolder, setSelectedFolder] = useState<string | null>(null);
  const [newFolderName, setNewFolderName] = useState('');
  const [moviesLayout, setMoviesLayout] = useState<'grid' | 'row'>(() => {
    if (typeof window === 'undefined') return 'row';
    try {
      return window.localStorage.getItem('flixisx.movies.layout') === 'grid' ? 'grid' : 'row';
    } catch {
      return 'row';
    }
  });
  const setLayout = (next: 'grid' | 'row') => {
    setMoviesLayout(next);
    try {
      window.localStorage.setItem('flixisx.movies.layout', next);
    } catch {
      // ignore
    }
  };

  // Inline context-aware search inside Library (Songs / Albums / Artists)
  const [libQuery, setLibQuery] = useState('');
  const [libSearching, setLibSearching] = useState(false);
  const [libYtTracks, setLibYtTracks] = useState<Track[]>([]);
  const [libYtAlbums, setLibYtAlbums] = useState<YouTubeCollection[]>([]);
  const [libYtArtists, setLibYtArtists] = useState<YouTubeCollection[]>([]);

  useEffect(() => {
    if (mode !== 'music' || tab === 'folders' || tab === 'videos') return;
    const q = libQuery.trim();
    if (!q) {
      setLibYtTracks([]);
      setLibYtAlbums([]);
      setLibYtArtists([]);
      setLibSearching(false);
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(() => {
      setLibSearching(true);
      void api.recordSearch(q).catch(() => undefined);
      const kind = tab === 'albums' ? 'album' : tab === 'artists' ? 'artist' : 'song';
      api
        .searchYoutube(q, kind)
        .then((res) => {
          if (cancelled) return;
          if (kind === 'song') setLibYtTracks(res.tracks || []);
          else if (kind === 'album') setLibYtAlbums(res.collections || []);
          else setLibYtArtists(res.collections || []);
        })
        .catch(() => {
          if (!cancelled) {
            if (kind === 'song') setLibYtTracks([]);
            else if (kind === 'album') setLibYtAlbums([]);
            else setLibYtArtists([]);
          }
        })
        .finally(() => {
          if (!cancelled) setLibSearching(false);
        });
    }, 320);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [mode, tab, libQuery]);

  // Taste-powered YouTube data merged directly into Songs / Albums / Artists (hydrated from cache)
  const [ytRecSongs, setYtRecSongs] = useState<Track[]>(() => libraryFeedCache.ytRecSongs);
  const [ytRecAlbums, setYtRecAlbums] = useState<YouTubeCollection[]>(() => libraryFeedCache.ytRecAlbums);
  const [ytRecArtists, setYtRecArtists] = useState<YouTubeCollection[]>(() => libraryFeedCache.ytRecArtists);
  const [loadingYtSongs, setLoadingYtSongs] = useState(false);
  const [loadingYtAlbums, setLoadingYtAlbums] = useState(false);
  const [loadingYtArtists, setLoadingYtArtists] = useState(false);

  // Keep Music and Movies libraries strictly separated when switching mode
  useEffect(() => {
    setSelectedFolder(null);
    if (mode === 'movies') {
      if (tab !== 'videos' && tab !== 'folders') setTab('videos');
    } else if (tab === 'videos') {
      setTab('songs');
    }
  }, [mode]); // eslint-disable-line react-hooks/exhaustive-deps

  // Unified taste artists: prefer server-side taste store, fall back to local signals
  const fallbackArtists = useMemo(() => {
    const scores = new Map<string, number>();
    const bump = (name: string | undefined, w: number) => {
      const clean = (name || '').trim();
      const lower = clean.toLowerCase();
      if (!clean || lower === 'unknown' || lower === 'unknown artist' || lower === 'various artists') return;
      scores.set(clean, (scores.get(clean) || 0) + w);
    };
    recentPlayed.slice(0, 15).forEach((t) => bump(t.artist, 4));
    favourites.songs.forEach((t) => bump(t.artist, 3));
    ytTaste?.liked?.slice(0, 20).forEach((t) => bump(t.artist, 2));
    audioTracks.slice(0, 30).forEach((t) => bump(t.artist, 1));
    return [...scores.entries()]
      .sort((a, b) => b[1] - a[1])
      .slice(0, 8)
      .map(([name, score]) => ({
        key: name.toLowerCase(),
        name,
        score,
        plays: 0,
        sources: ['library'] as ('library' | 'youtube' | 'favourite' | 'pinned')[],
        sampleArt: '',
        pinned: false,
      }));
  }, [recentPlayed, favourites.songs, ytTaste?.liked, audioTracks]);

  const topArtists = unifiedTaste?.topArtists?.length ? unifiedTaste.topArtists : fallbackArtists;
  const mutedSet = useMemo(
    () => new Set((unifiedTaste?.controls.mutedArtists || []).map((m) => m.toLowerCase())),
    [unifiedTaste?.controls.mutedArtists],
  );
  const seedArtists = useMemo(() => topArtists.map((a) => a.name).slice(0, 3), [topArtists]);
  const seedKey = seedArtists.join('|');

  const ytLikedList = useMemo(
    () =>
      (unifiedTaste?.youtubeLiked?.length ? unifiedTaste.youtubeLiked : ytTaste?.liked || []).filter(
        (t) => !mutedSet.has((t.artist || '').toLowerCase()),
      ),
    [unifiedTaste?.youtubeLiked, ytTaste?.liked, mutedSet],
  );
  const ytChannelsList = useMemo(
    () => (unifiedTaste?.youtubeChannels?.length ? unifiedTaste.youtubeChannels : ytTaste?.channels || []),
    [unifiedTaste?.youtubeChannels, ytTaste?.channels],
  );

  const syncedRecentTracks: Track[] = useMemo(() => {
    if (unifiedTaste?.recentPlays?.length) {
      return unifiedTaste.recentPlays.map((r) => ({
        _id: r.id,
        youtubeVideoId: r.youtubeVideoId || undefined,
        title: r.title,
        artist: r.artist,
        album: r.album || (r.source === 'youtube' ? 'YouTube Music' : ''),
        duration: r.duration || 0,
        folderId: '',
        mimeType: '',
        size: 0,
        kind: 'audio',
        hasCover: true,
        externalArtworkUrl:
          r.artwork || (r.youtubeVideoId ? `https://i.ytimg.com/vi/${r.youtubeVideoId}/hqdefault.jpg` : null),
      }));
    }
    return recentPlayed.filter((t) => t.kind === 'audio');
  }, [unifiedTaste?.recentPlays, recentPlayed]);

  // Combined "All songs" feed: uploaded first, then YouTube liked, then infinite taste-matched YouTube songs
  const [feedYtSongs, setFeedYtSongs] = useState<Track[]>(() => libraryFeedCache.feedYtSongs);
  const [feedCursor, setFeedCursor] = useState(() => libraryFeedCache.feedCursor);
  const [loadingFeed, setLoadingFeed] = useState(false);
  const [hasMoreFeed, setHasMoreFeed] = useState(() => libraryFeedCache.hasMoreFeed);
  const feedSentinelRef = useRef<HTMLDivElement | null>(null);
  const loadingFeedRef = useRef(false);

  const allSongsSeedPool = useMemo(() => {
    const set = new Set<string>();
    const add = (q?: string) => {
      const clean = (q || '').trim();
      if (clean.length >= 2) set.add(clean);
    };
    (unifiedTaste?.seedQueries || []).forEach(add);
    seedArtists.forEach((a) => add(`${a} songs`));
    (unifiedTaste?.topAlbums || []).slice(0, 4).forEach((al) => add(`${al.name} songs`));
    (unifiedTaste?.topKeywords || []).slice(0, 6).forEach((kw) => add(`${kw.keyword} music`));
    ['trending songs', 'new music hits', 'late night chill songs', 'acoustic indie music'].forEach(add);
    return [...set];
  }, [unifiedTaste?.seedQueries, seedArtists, unifiedTaste?.topAlbums, unifiedTaste?.topKeywords]);

  const combinedSongs = useMemo(() => {
    const seen = new Set<string>();
    const out: Track[] = [];
    for (const t of [...audioTracks, ...ytLikedList, ...feedYtSongs]) {
      if (mutedSet.has((t.artist || '').toLowerCase())) continue;
      const key = t.youtubeVideoId || t._id;
      if (seen.has(key)) continue;
      seen.add(key);
      out.push(t);
    }
    return out;
  }, [audioTracks, ytLikedList, feedYtSongs, mutedSet]);

  const loadMoreFeed = useCallback(async () => {
    if (loadingFeedRef.current || !hasMoreFeed || allSongsSeedPool.length === 0) return;
    if (feedCursor >= allSongsSeedPool.length) {
      setHasMoreFeed(false);
      return;
    }
    loadingFeedRef.current = true;
    setLoadingFeed(true);
    try {
      const query = allSongsSeedPool[feedCursor];
      const res = await api.searchYoutube(query, 'song').catch(() => ({ tracks: [], collections: [] }));
      const nextCursor = feedCursor + 1;
      setFeedCursor(nextCursor);
      libraryFeedCache.feedCursor = nextCursor;
      if (nextCursor >= allSongsSeedPool.length) {
        setHasMoreFeed(false);
        libraryFeedCache.hasMoreFeed = false;
      }
      if (res.tracks.length > 0) {
        setFeedYtSongs((prev) => {
          const seen = new Set(prev.map((t) => t.youtubeVideoId || t._id));
          const fresh = res.tracks.filter((t) => !seen.has(t.youtubeVideoId || t._id));
          const next = fresh.length > 0 ? [...prev, ...fresh] : prev;
          libraryFeedCache.feedYtSongs = next;
          return next;
        });
      }
    } finally {
      loadingFeedRef.current = false;
      setLoadingFeed(false);
    }
  }, [allSongsSeedPool, feedCursor, hasMoreFeed]);

  // Reset cache & infinite feed ONLY when the taste seed actually changes (not on remount/back nav)
  useEffect(() => {
    if (!seedKey) return;
    if (libraryFeedCache.seedKey === seedKey) return;
    libraryFeedCache.seedKey = seedKey;
    libraryFeedCache.ytRecSongs = [];
    libraryFeedCache.ytRecAlbums = [];
    libraryFeedCache.ytRecArtists = [];
    libraryFeedCache.feedYtSongs = [];
    libraryFeedCache.feedCursor = 0;
    libraryFeedCache.hasMoreFeed = true;
    setYtRecSongs([]);
    setYtRecAlbums([]);
    setYtRecArtists([]);
    setFeedYtSongs([]);
    setFeedCursor(0);
    setHasMoreFeed(true);
  }, [seedKey]);

  // Auto-load initial YouTube batch for All songs + infinite scroll sentinel observer
  useEffect(() => {
    if (mode !== 'music' || tab !== 'songs') return;
    if (feedCursor === 0 && !loadingFeedRef.current && hasMoreFeed) {
      void loadMoreFeed();
    }
  }, [mode, tab, feedCursor, hasMoreFeed, loadMoreFeed]);

  useEffect(() => {
    if (mode !== 'music' || tab !== 'songs' || !hasMoreFeed) return;
    const node = feedSentinelRef.current;
    if (!node) return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries[0]?.isIntersecting) {
          void loadMoreFeed();
        }
      },
      { rootMargin: '450px' },
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, [mode, tab, hasMoreFeed, loadMoreFeed, combinedSongs.length]);

  // Fetch taste-based YouTube songs when Songs tab is active (skip if cached for current seed)
  useEffect(() => {
    if (mode !== 'music' || tab !== 'songs' || seedArtists.length === 0) return;
    if (libraryFeedCache.seedKey === seedKey && libraryFeedCache.ytRecSongs.length > 0) return;
    let cancelled = false;
    setLoadingYtSongs(true);
    Promise.all(
      seedArtists.map((a) => api.searchYoutube(`${a} songs`, 'song').catch(() => ({ tracks: [], collections: [] }))),
    )
      .then((results) => {
        if (cancelled) return;
        const knownIds = new Set([
          ...syncedRecentTracks.map((t) => t.youtubeVideoId || t._id),
          ...ytLikedList.map((t) => t.youtubeVideoId || t._id),
        ]);
        const seen = new Set<string>();
        const merged: Track[] = [];
        for (const res of results) {
          for (const t of res.tracks) {
            const vid = t.youtubeVideoId || t._id;
            if (seen.has(vid) || knownIds.has(vid)) continue;
            if (mutedSet.has((t.artist || '').toLowerCase())) continue;
            seen.add(vid);
            merged.push(t);
          }
        }
        const finalSongs = merged.slice(0, 18);
        libraryFeedCache.ytRecSongs = finalSongs;
        setYtRecSongs(finalSongs);
      })
      .finally(() => {
        if (!cancelled) setLoadingYtSongs(false);
      });
    return () => {
      cancelled = true;
    };
  }, [mode, tab, seedKey]); // eslint-disable-line react-hooks/exhaustive-deps

  // Fetch taste-based YouTube albums when Albums tab is active (skip if cached for current seed)
  useEffect(() => {
    if (mode !== 'music' || tab !== 'albums' || seedArtists.length === 0) return;
    if (libraryFeedCache.seedKey === seedKey && libraryFeedCache.ytRecAlbums.length > 0) return;
    let cancelled = false;
    setLoadingYtAlbums(true);
    Promise.all(
      seedArtists.map((a) => api.searchYoutube(a, 'album').catch(() => ({ tracks: [], collections: [] }))),
    )
      .then((results) => {
        if (cancelled) return;
        const seen = new Set<string>();
        const merged: YouTubeCollection[] = [];
        for (const res of results) {
          for (const c of res.collections) {
            if (seen.has(c.id)) continue;
            seen.add(c.id);
            merged.push(c);
          }
        }
        const finalAlbums = merged.slice(0, 18);
        libraryFeedCache.ytRecAlbums = finalAlbums;
        setYtRecAlbums(finalAlbums);
      })
      .finally(() => {
        if (!cancelled) setLoadingYtAlbums(false);
      });
    return () => {
      cancelled = true;
    };
  }, [mode, tab, seedKey]); // eslint-disable-line react-hooks/exhaustive-deps

  // Fetch taste-based YouTube artists when Artists tab is active (skip if cached for current seed)
  useEffect(() => {
    if (mode !== 'music' || tab !== 'artists' || seedArtists.length === 0) return;
    if (libraryFeedCache.seedKey === seedKey && libraryFeedCache.ytRecArtists.length > 0) return;
    let cancelled = false;
    setLoadingYtArtists(true);
    Promise.all(
      seedArtists.map((a) => api.searchYoutube(a, 'artist').catch(() => ({ tracks: [], collections: [] }))),
    )
      .then((results) => {
        if (cancelled) return;
        const seen = new Set<string>();
        const merged: YouTubeCollection[] = [];
        for (const c of [...ytChannelsList, ...results.flatMap((r) => r.collections)]) {
          if (seen.has(c.id)) continue;
          seen.add(c.id);
          merged.push(c);
        }
        const finalArtists = merged.slice(0, 18);
        libraryFeedCache.ytRecArtists = finalArtists;
        setYtRecArtists(finalArtists);
      })
      .finally(() => {
        if (!cancelled) setLoadingYtArtists(false);
      });
    return () => {
      cancelled = true;
    };
  }, [mode, tab, seedKey]); // eslint-disable-line react-hooks/exhaustive-deps

  // Uploaded artists & albums
  const uploadedArtists = useMemo(() => {
    const map = new Map<string, Track[]>();
    audioTracks.forEach((t) => {
      const k = t.artist || 'Unknown artist';
      map.set(k, [...(map.get(k) || []), t]);
    });
    return [...map.entries()].sort((a, b) => a[0].localeCompare(b[0]));
  }, [audioTracks]);

  const uploadedAlbums = useMemo(() => {
    const map = new Map<string, Track[]>();
    audioTracks.forEach((t) => {
      const k = t.album || 'Single';
      map.set(k, [...(map.get(k) || []), t]);
    });
    return [...map.entries()].sort((a, b) => a[0].localeCompare(b[0]));
  }, [audioTracks]);

  const folderTracks = useMemo(
    () =>
      selectedFolder
        ? (mode === 'movies' ? videoTracks : audioTracks).filter((t) => t.folderId === selectedFolder)
        : [],
    [mode, audioTracks, videoTracks, selectedFolder],
  );

  const togglePinArtist = (name: string) => {
    const curr = unifiedTaste?.controls.pinnedArtists || [];
    const exists = curr.some((a) => a.toLowerCase() === name.toLowerCase());
    const next = exists ? curr.filter((a) => a.toLowerCase() !== name.toLowerCase()) : [...curr, name];
    void updateTasteControls({ pinnedArtists: next });
  };

  const toggleMuteArtist = (name: string) => {
    const curr = unifiedTaste?.controls.mutedArtists || [];
    const exists = curr.some((a) => a.toLowerCase() === name.toLowerCase());
    const next = exists ? curr.filter((a) => a.toLowerCase() !== name.toLowerCase()) : [...curr, name];
    void updateTasteControls({ mutedArtists: next });
  };

  const tabItems: { id: typeof tab; label: string }[] =
    mode === 'movies'
      ? [
          { id: 'videos', label: 'Videos' },
          { id: 'folders', label: 'File Manager' },
        ]
      : [
          { id: 'songs', label: 'Songs' },
          { id: 'albums', label: 'Albums' },
          { id: 'artists', label: 'Artists' },
          { id: 'folders', label: 'Folders' },
        ];

  return (
    <div className="space-y-7">
      <div className="flex flex-col gap-4 border-b border-[#242130]">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <h1 className="font-display text-3xl font-bold tracking-[-0.025em] text-[#f4f1fa]">
            {mode === 'movies' ? 'Explore' : 'Music Library'}
          </h1>
          <div className="flex items-center gap-2.5 flex-wrap">
            {mode === 'movies' && (
              <div
                role="group"
                aria-label="View layout"
                className="relative inline-flex items-center rounded-lg bg-[#13101d] border border-[#242130] p-1"
              >
                {([
                  { id: 'grid' as const, icon: <LayoutGrid className="w-3.5 h-3.5" />, label: 'Grid view' },
                  { id: 'row' as const, icon: <List className="w-3.5 h-3.5" />, label: 'Row view' },
                ]).map((opt) => {
                  const active = moviesLayout === opt.id;
                  return (
                    <button
                      key={opt.id}
                      type="button"
                      onClick={() => setLayout(opt.id)}
                      aria-label={opt.label}
                      title={opt.label}
                      className={`relative z-10 inline-flex items-center justify-center w-7 h-7 rounded-md transition-colors cursor-pointer ${
                        active ? 'text-[#09080e]' : 'text-[#8e879e] hover:text-[#f4f1fa]'
                      }`}
                    >
                      {active && (
                        <motion.span
                          layoutId="moviesLayoutPill"
                          transition={{ type: 'spring', stiffness: 460, damping: 34 }}
                          className="absolute inset-0 rounded-md bg-[#f4f1fa] -z-10"
                        />
                      )}
                      {opt.icon}
                    </button>
                  );
                })}
              </div>
            )}
            {tab !== 'folders' && (
              <EditorialSearchBar
                value={libQuery}
                onChange={setLibQuery}
                loading={mode === 'music' ? libSearching : false}
                placeholder={
                  mode === 'movies'
                    ? 'Search Drive videos…'
                    : tab === 'albums'
                    ? 'Search local & YouTube albums…'
                    : tab === 'artists'
                    ? 'Search local & YouTube artists…'
                    : 'Search local & YouTube songs…'
                }
              />
            )}
          </div>
        </div>
        <div className="flex items-center gap-6 overflow-x-auto no-scrollbar">
          {tabItems.map((item) => {
            const active = tab === item.id;
            return (
              <motion.button
                key={item.id}
                whileTap={{ scale: 0.96 }}
                onClick={() => {
                  setTab(item.id);
                  setSelectedFolder(null);
                  onTabChange?.(item.id);
                }}
                className={`relative pb-3 text-[13px] font-medium whitespace-nowrap transition-colors cursor-pointer ${
                  active ? 'text-[#f4f1fa]' : 'text-[#8e879e] hover:text-[#f4f1fa]'
                }`}
              >
                {item.label}
                {active && (
                  <motion.span
                    layoutId="libraryTabLine"
                    transition={{ type: 'spring', stiffness: 460, damping: 36 }}
                    className="absolute inset-x-0 -bottom-[1px] h-[2px] bg-[#2dd4bf]"
                  />
                )}
              </motion.button>
            );
          })}
        </div>
      </div>

      <AnimatePresence mode="wait" initial={false}>
        <motion.div
          key={`${mode}-${tab}-${selectedFolder || 'root'}`}
          initial={{ opacity: 0, y: 10 }}
          animate={{ opacity: 1, y: 0 }}
          exit={{ opacity: 0, y: -6 }}
          transition={{ duration: 0.2, ease: [0.22, 1, 0.36, 1] }}
        >

      {/* MUSIC TAB 1: SONGS (Search results OR Recently played + You may like + Combined songs) */}
      {mode === 'music' && tab === 'songs' && (
        libQuery.trim() ? (
          <div className="space-y-8">
            {(() => {
              const needle = libQuery.trim().toLowerCase();
              const localHits = audioTracks.filter(
                (t) =>
                  t.title.toLowerCase().includes(needle) ||
                  t.artist.toLowerCase().includes(needle) ||
                  t.album.toLowerCase().includes(needle),
              );
              const combinedHits = [...localHits, ...libYtTracks.filter((t) => !localHits.some((l) => l._id === t._id))];
              if (combinedHits.length === 0 && !libSearching) {
                return (
                  <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-10 text-center text-sm text-[#8e879e]">
                    No songs found for &ldquo;{libQuery.trim()}&rdquo;.
                  </div>
                );
              }
              return (
                <>
                  {localHits.length > 0 && (
                    <section>
                      <SectionHeader title={`In your library (${localHits.length})`} />
                      <div className="space-y-1.5">
                        {localHits.map((t, i) => (
                          <TrackRow
                            key={`ls-${t._id}`}
                            track={t}
                            onPlay={() => playList(localHits, i)}
                            onAddToPlaylist={onAddToPlaylist}
                            onRemove={(tr) => void deleteTrack(tr._id)}
                            removeLabel="Delete track"
                          />
                        ))}
                      </div>
                    </section>
                  )}
                  <section>
                    <SectionHeader title="On YouTube Music" />
                    {libSearching && libYtTracks.length === 0 ? (
                      <div className="flex items-center gap-2 py-6 text-[13px] text-[#8e879e]">
                        <Loader2 className="w-4 h-4 animate-spin text-[#2dd4bf]" />
                        Searching YouTube Music…
                      </div>
                    ) : (
                      <div className="space-y-1.5">
                        {libYtTracks.map((t, i) => (
                          <TrackRow
                            key={`ys-${t._id}`}
                            track={t}
                            onPlay={() => playList(libYtTracks, i)}
                            onAddToPlaylist={onAddToPlaylist}
                          />
                        ))}
                      </div>
                    )}
                  </section>
                </>
              );
            })()}
          </div>
        ) : (
        <div className="space-y-9">
          {/* Recently played (library & YouTube) */}
          {syncedRecentTracks.length > 0 && (
            <section>
              <SectionHeader title="Recently played" />
              <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
                {syncedRecentTracks.slice(0, 12).map((t, i) => (
                  <TrackCard
                    key={`rec-${t._id}-${i}`}
                    track={t}
                    onPlay={() => playList(syncedRecentTracks, i)}
                    onAddToPlaylist={onAddToPlaylist}
                  />
                ))}
              </div>
            </section>
          )}

          {/* You may like (based on unified taste + inline Pin/Mute controls) */}
          <section>
            <div className="flex flex-wrap items-baseline justify-between gap-2 mb-3">
              <h2 className="font-display text-[20px] font-semibold tracking-[-0.015em] text-[#f4f1fa]">
                You may like
              </h2>
              {unifiedTaste && unifiedTaste.controls.mutedArtists.length > 0 && (
                <button
                  onClick={() => void updateTasteControls({ mutedArtists: [] })}
                  className="text-[12px] font-medium text-[#8e879e] hover:text-[#2dd4bf] transition-colors cursor-pointer"
                >
                  Reset {unifiedTaste.controls.mutedArtists.length} muted
                </button>
              )}
            </div>

            {topArtists.length > 0 && (
              <div className="flex gap-2 overflow-x-auto pb-3 no-scrollbar">
                {topArtists.slice(0, 10).map((a) => (
                  <div
                    key={a.key}
                    className={`inline-flex shrink-0 items-center gap-2 rounded-lg border px-2.5 py-1 text-[11px] transition-colors ${
                      a.pinned
                        ? 'border-[#2dd4bf]/50 bg-[#2dd4bf]/10 text-[#f4f1fa]'
                        : 'border-[#242130] bg-[#13101d] text-[#f4f1fa]'
                    }`}
                  >
                    <span className="font-medium truncate max-w-[140px]">{a.name}</span>
                    {unifiedTaste && (
                      <div className="flex items-center gap-1 pl-1 border-l border-[#242130]">
                        <button
                          type="button"
                          onClick={() => togglePinArtist(a.name)}
                          className={`text-[10px] font-medium cursor-pointer ${
                            a.pinned ? 'text-[#2dd4bf]' : 'text-[#8e879e] hover:text-[#f4f1fa]'
                          }`}
                        >
                          {a.pinned ? 'Pinned' : 'Pin'}
                        </button>
                        <button
                          type="button"
                          onClick={() => toggleMuteArtist(a.name)}
                          className="text-[10px] font-medium text-[#8e879e] hover:text-red-400 cursor-pointer ml-0.5"
                        >
                          Mute
                        </button>
                      </div>
                    )}
                  </div>
                ))}
              </div>
            )}

            {loadingYtSongs ? (
              <div className="flex items-center gap-2.5 py-6 text-[13px] text-[#8e879e]">
                <Loader2 className="w-4 h-4 animate-spin text-[#2dd4bf]" />
                Curating songs for your taste…
              </div>
            ) : ytRecSongs.length > 0 ? (
              <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
                {ytRecSongs.map((t, i) => (
                  <TrackCard
                    key={`recyt-${t._id}`}
                    track={t}
                    onPlay={() => playList(ytRecSongs, i)}
                    onAddToPlaylist={onAddToPlaylist}
                  />
                ))}
              </div>
            ) : (
              <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-6 text-sm text-[#8e879e]">
                Play a few songs from your library or YouTube to personalize recommendations.
              </div>
            )}
          </section>

          {/* All songs: uploaded first, then YouTube liked + infinite taste-matched YouTube feed */}
          <section>
            <div className="flex items-baseline justify-between mb-4">
              <h2 className="font-display text-[20px] font-semibold tracking-[-0.015em] text-[#f4f1fa]">
                All songs
              </h2>
              <span className="font-mono-num text-[12px] text-[#8e879e]">
                {combinedSongs.length} tracks
              </span>
            </div>
            {combinedSongs.length === 0 && !loadingFeed ? (
              <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-10 text-center text-sm text-[#8e879e]">
                No songs yet. Upload music or connect YouTube in Settings.
              </div>
            ) : (
              <div className="space-y-1.5">
                {combinedSongs.map((t, i) => (
                  <TrackRow
                    key={`all-${t._id}-${i}`}
                    track={t}
                    onPlay={() => playList(combinedSongs, i)}
                    onAddToPlaylist={onAddToPlaylist}
                    onRemove={!t.youtubeVideoId ? (tr) => {
                      void confirm({
                        title: 'Delete song?',
                        description: `"${tr.title}" will be permanently removed from your library.`,
                        confirmLabel: 'Delete',
                        danger: true,
                      }).then((ok) => { if (ok) void deleteTrack(tr._id); });
                    } : undefined}
                    removeLabel="Delete track"
                  />
                ))}
                {/* Infinite scroll sentinel */}
                <div ref={feedSentinelRef} className="py-5 flex items-center justify-center">
                  {loadingFeed ? (
                    <div className="inline-flex items-center gap-2 text-[12px] text-[#8e879e]">
                      <Loader2 className="w-4 h-4 animate-spin text-[#2dd4bf]" />
                      Loading more songs matching your taste…
                    </div>
                  ) : hasMoreFeed ? (
                    <span className="text-[11px] text-[#5b556b]">Scroll for more</span>
                  ) : (
                    <span className="text-[11px] text-[#5b556b]">End of recommendations</span>
                  )}
                </div>
              </div>
            )}
          </section>
        </div>
        )
      )}

      {/* MUSIC TAB 2: ALBUMS (Search OR Uploaded albums + YouTube albums based on taste) */}
      {mode === 'music' && tab === 'albums' && (
        libQuery.trim() ? (
          <div className="space-y-8">
            {(() => {
              const needle = libQuery.trim().toLowerCase();
              const localAlbumHits = uploadedAlbums.filter(([name]) => name.toLowerCase().includes(needle));
              return (
                <>
                  {localAlbumHits.length > 0 && (
                    <section>
                      <SectionHeader title={`In your library (${localAlbumHits.length})`} />
                      <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-3">
                        {localAlbumHits.map(([name, list]) => (
                          <div
                            key={name}
                            onClick={() => playList(list, 0)}
                            className="flex items-center gap-3 rounded-lg bg-[#13101d] hover:bg-[#171422] border border-[#242130]/70 p-3 cursor-pointer transition-colors"
                          >
                            <CoverArt track={list[0]} className="w-12 h-12 rounded-md" />
                            <div className="min-w-0 flex-1">
                              <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{name}</p>
                              <p className="text-[12px] text-[#8e879e]">{list.length} tracks</p>
                            </div>
                            <Play className="w-4 h-4 text-[#2dd4bf] shrink-0" />
                          </div>
                        ))}
                      </div>
                    </section>
                  )}
                  <section>
                    <SectionHeader title="Albums on YouTube Music" />
                    {libSearching && libYtAlbums.length === 0 ? (
                      <div className="flex items-center gap-2 py-6 text-[13px] text-[#8e879e]">
                        <Loader2 className="w-4 h-4 animate-spin text-[#2dd4bf]" />
                        Searching YouTube albums…
                      </div>
                    ) : libYtAlbums.length === 0 ? (
                      <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-8 text-center text-sm text-[#8e879e]">
                        No albums found for &ldquo;{libQuery.trim()}&rdquo;.
                      </div>
                    ) : (
                      <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
                        {libYtAlbums.map((c) => (
                          <CollectionCard
                            key={`salb-${c.id}`}
                            collection={c}
                            onOpen={() => navigate({ name: 'yt_collection', collection: c })}
                          />
                        ))}
                      </div>
                    )}
                  </section>
                </>
              );
            })()}
          </div>
        ) : (
        <div className="space-y-9">
          {uploadedAlbums.length > 0 && (
            <section>
              <SectionHeader title="Your uploaded albums" />
              <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-3">
                {uploadedAlbums.map(([name, list]) => (
                  <div
                    key={name}
                    onClick={() => playList(list, 0)}
                    className="flex items-center gap-3 rounded-lg bg-[#13101d] hover:bg-[#171422] border border-[#242130]/70 p-3 cursor-pointer transition-colors"
                  >
                    <CoverArt track={list[0]} className="w-12 h-12 rounded-md" />
                    <div className="min-w-0 flex-1">
                      <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{name}</p>
                      <p className="text-[12px] text-[#8e879e]">{list.length} tracks</p>
                    </div>
                    <Play className="w-4 h-4 text-[#2dd4bf] shrink-0" />
                  </div>
                ))}
              </div>
            </section>
          )}

          <section>
            <SectionHeader title="Albums for your taste" />
            {loadingYtAlbums ? (
              <div className="flex items-center gap-2.5 py-6 text-[13px] text-[#8e879e]">
                <Loader2 className="w-4 h-4 animate-spin text-[#2dd4bf]" />
                Loading YouTube albums…
              </div>
            ) : ytRecAlbums.length === 0 ? (
              <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-8 text-center text-sm text-[#8e879e]">
                Play a few songs to discover matching albums.
              </div>
            ) : (
              <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
                {ytRecAlbums.map((c) => (
                  <CollectionCard
                    key={`alb-${c.id}`}
                    collection={c}
                    onOpen={() => navigate({ name: 'yt_collection', collection: c })}
                  />
                ))}
              </div>
            )}
          </section>
        </div>
        )
      )}

      {/* MUSIC TAB 3: ARTISTS (Search OR Uploaded artists + YouTube artists/channels based on taste) */}
      {mode === 'music' && tab === 'artists' && (
        libQuery.trim() ? (
          <div className="space-y-8">
            {(() => {
              const needle = libQuery.trim().toLowerCase();
              const localArtistHits = uploadedArtists.filter(([name]) => name.toLowerCase().includes(needle));
              return (
                <>
                  {localArtistHits.length > 0 && (
                    <section>
                      <SectionHeader title={`In your library (${localArtistHits.length})`} />
                      <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-3">
                        {localArtistHits.map(([name, list]) => (
                          <div
                            key={name}
                            onClick={() => playList(list, 0)}
                            className="flex items-center gap-3 rounded-lg bg-[#13101d] hover:bg-[#171422] border border-[#242130]/70 p-3 cursor-pointer transition-colors"
                          >
                            <CoverArt track={list[0]} className="w-12 h-12 rounded-full" />
                            <div className="min-w-0 flex-1">
                              <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{name}</p>
                              <p className="text-[12px] text-[#8e879e]">{list.length} tracks</p>
                            </div>
                            <Play className="w-4 h-4 text-[#2dd4bf] shrink-0" />
                          </div>
                        ))}
                      </div>
                    </section>
                  )}
                  <section>
                    <SectionHeader title="Artists on YouTube Music" />
                    {libSearching && libYtArtists.length === 0 ? (
                      <div className="flex items-center gap-2 py-6 text-[13px] text-[#8e879e]">
                        <Loader2 className="w-4 h-4 animate-spin text-[#2dd4bf]" />
                        Searching YouTube artists…
                      </div>
                    ) : libYtArtists.length === 0 ? (
                      <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-8 text-center text-sm text-[#8e879e]">
                        No artists found for &ldquo;{libQuery.trim()}&rdquo;.
                      </div>
                    ) : (
                      <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
                        {libYtArtists.map((c) => (
                          <CollectionCard
                            key={`sart-${c.id}`}
                            collection={c}
                            onOpen={() => navigate({ name: 'yt_collection', collection: c })}
                          />
                        ))}
                      </div>
                    )}
                  </section>
                </>
              );
            })()}
          </div>
        ) : (
        <div className="space-y-9">
          {uploadedArtists.length > 0 && (
            <section>
              <SectionHeader title="Your uploaded artists" />
              <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-3">
                {uploadedArtists.map(([name, list]) => (
                  <div
                    key={name}
                    onClick={() => playList(list, 0)}
                    className="flex items-center gap-3 rounded-lg bg-[#13101d] hover:bg-[#171422] border border-[#242130]/70 p-3 cursor-pointer transition-colors"
                  >
                    <CoverArt track={list[0]} className="w-12 h-12 rounded-full" />
                    <div className="min-w-0 flex-1">
                      <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{name}</p>
                      <p className="text-[12px] text-[#8e879e]">{list.length} tracks</p>
                    </div>
                    <Play className="w-4 h-4 text-[#2dd4bf] shrink-0" />
                  </div>
                ))}
              </div>
            </section>
          )}

          <section>
            <SectionHeader title="Artists & channels for you" />
            {loadingYtArtists && ytRecArtists.length === 0 ? (
              <div className="flex items-center gap-2.5 py-6 text-[13px] text-[#8e879e]">
                <Loader2 className="w-4 h-4 animate-spin text-[#2dd4bf]" />
                Loading artists based on your taste…
              </div>
            ) : ytRecArtists.length === 0 ? (
              <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-8 text-center text-sm text-[#8e879e]">
                Play a few songs or link YouTube to discover artists matching your taste.
              </div>
            ) : (
              <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
                {ytRecArtists.map((c) => (
                  <CollectionCard
                    key={`art-${c.id}`}
                    collection={c}
                    onOpen={() => navigate({ name: 'yt_collection', collection: c })}
                  />
                ))}
              </div>
            )}
          </section>
        </div>
        )
      )}

      {/* MOVIES TAB: VIDEOS */}
      {mode === 'movies' && tab === 'videos' && (
        <div>
          {(() => {
            const needle = libQuery.trim().toLowerCase();
            const list = needle
              ? videoTracks.filter(
                  (t) =>
                    t.title.toLowerCase().includes(needle) ||
                    (t.artist || '').toLowerCase().includes(needle) ||
                    (t.album || '').toLowerCase().includes(needle),
                )
              : videoTracks;
            if (list.length === 0) {
              return (
                <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-10 text-center text-sm text-[#8e879e]">
                  {needle ? `No videos found for "${libQuery.trim()}".` : 'No videos yet. Connect Google Drive in Settings.'}
                </div>
              );
            }
            if (moviesLayout === 'grid') {
              return (
                <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-5">
                  {list.map((t, i) => (
                    <TrackCard key={t._id} track={t} onPlay={() => playList(list, i)} />
                  ))}
                </div>
              );
            }
            return (
              <div className="space-y-1.5">
                {list.map((t, i) => (
                  <TrackRow
                    key={t._id}
                    track={t}
                    onPlay={() => playList(list, i)}
                    onRemove={(tr) => {
                      void confirm({
                        title: 'Delete video?',
                        description: `"${tr.title}" will be permanently removed from your library.`,
                        confirmLabel: 'Delete',
                        danger: true,
                      }).then((ok) => { if (ok) void deleteTrack(tr._id); });
                    }}
                    removeLabel="Delete video"
                  />
                ))}
              </div>
            );
          })()}
        </div>
      )}

      {/* FOLDERS / NESTED FILE MANAGER */}
      {tab === 'folders' && (
        <div className="space-y-5">
          {mode === 'movies' ? (
            (() => {
              // Build breadcrumb chain using parentId for nested Movies File Manager
              const folderMap = new Map(folders.map((f) => [f._id, f]));
              const breadcrumbs: { id: string | null; name: string }[] = [{ id: null, name: 'Root' }];
              if (selectedFolder) {
                const chain: { id: string; name: string }[] = [];
                let curr = folderMap.get(selectedFolder);
                const guard = new Set<string>();
                while (curr && !guard.has(curr._id)) {
                  guard.add(curr._id);
                  chain.unshift({ id: curr._id, name: curr.name });
                  curr = curr.parentId ? folderMap.get(curr.parentId) : undefined;
                }
                breadcrumbs.push(...chain);
              }

              // Helper to count videos recursively inside a folder subtree
              const countSubtree = (rootId: string): { videos: number; audio: number } => {
                let videos = 0;
                let audio = 0;
                const stack = [rootId];
                const seen = new Set<string>();
                while (stack.length) {
                  const fid = stack.pop()!;
                  if (seen.has(fid)) continue;
                  seen.add(fid);
                  videos += videoTracks.filter((t) => t.folderId === fid).length;
                  audio += audioTracks.filter((t) => t.folderId === fid).length;
                  for (const child of folders) {
                    if (child.parentId === fid && !seen.has(child._id)) stack.push(child._id);
                  }
                }
                return { videos, audio };
              };

              const childFolders = folders
                .filter((f) => (f.parentId || null) === selectedFolder)
                .map((f) => {
                  const counts = countSubtree(f._id);
                  const subfolders = folders.filter((c) => c.parentId === f._id).length;
                  return { folder: f, ...counts, subfolders };
                })
                .filter(({ videos, audio }) => videos > 0 || (videos === 0 && audio === 0));

              const currentVideos = selectedFolder
                ? videoTracks.filter((t) => t.folderId === selectedFolder)
                : videoTracks.filter((t) => !t.folderId || !folderMap.has(t.folderId));

              return (
                <div className="space-y-5">
                  {/* Breadcrumb bar + inline subfolder creator */}
                  <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                    <nav aria-label="Folder path" className="flex items-center flex-wrap gap-1.5 text-[13px]">
                      {breadcrumbs.map((b, i) => {
                        const isLast = i === breadcrumbs.length - 1;
                        return (
                          <React.Fragment key={b.id ?? 'root'}>
                            {i > 0 && <ChevronRight className="w-3.5 h-3.5 text-[#5b556b]" />}
                            <button
                              type="button"
                              onClick={() => setSelectedFolder(b.id)}
                              className={`px-2 py-1 rounded-md transition-colors cursor-pointer ${
                                isLast
                                  ? 'bg-[#171422] text-[#2dd4bf] font-medium'
                                  : 'text-[#8e879e] hover:text-[#f4f1fa] hover:bg-[#13101d]'
                              }`}
                            >
                              {b.name}
                            </button>
                          </React.Fragment>
                        );
                      })}
                    </nav>
                    <CreateFolderBar
                      onCreate={(name) => createFolder(name, selectedFolder ?? undefined)}
                      placeholder={selectedFolder ? 'New subfolder…' : 'New folder…'}
                      className="w-full sm:w-72"
                    />
                  </div>

                  {/* Unified directory listing (folders + videos together, no category headers) */}
                  {childFolders.length === 0 && currentVideos.length === 0 ? (
                    <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-12 text-center">
                      <FolderIcon className="w-9 h-9 text-[#5b556b] mx-auto mb-2.5" />
                      <p className="text-[14px] font-medium text-[#f4f1fa]">This folder is empty</p>
                      <p className="text-[12px] text-[#8e879e] mt-1">Create a subfolder above or upload videos here.</p>
                    </div>
                  ) : moviesLayout === 'grid' ? (
                    <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-5">
                      {childFolders.map(({ folder: f, videos, subfolders }) => (
                        <motion.div
                          key={f._id}
                          whileHover={{ y: -2 }}
                          whileTap={{ scale: 0.985 }}
                          onClick={() => setSelectedFolder(f._id)}
                          className="group cursor-pointer"
                        >
                          <div className="relative w-full aspect-square rounded-xl bg-[#13101d] group-hover:bg-[#171422] border border-[#242130]/80 group-hover:border-[#2dd4bf]/35 flex flex-col items-center justify-center mb-2.5 transition-colors">
                            <FolderIcon className="w-11 h-11 text-[#8e879e] group-hover:text-[#2dd4bf] transition-colors" />
                            <button
                              type="button"
                              onClick={(e) => {
                                e.stopPropagation();
                                void confirm({
                                  title: 'Delete folder?',
                                  description: `"${f.name}" will be removed from your library.`,
                                  confirmLabel: 'Delete',
                                  danger: true,
                                }).then((ok) => { if (ok) void deleteFolder(f._id); });
                              }}
                              className="absolute top-2 right-2 p-1.5 rounded-lg text-[#5b556b] hover:text-red-400 hover:bg-red-500/15 opacity-0 group-hover:opacity-100 transition cursor-pointer"
                              title="Delete folder"
                              aria-label={`Delete folder ${f.name}`}
                            >
                              <Trash2 className="w-3.5 h-3.5" />
                            </button>
                          </div>
                          <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{f.name}</p>
                          <p className="text-[12px] text-[#8e879e] font-mono-num mt-0.5">
                            {subfolders > 0 ? `${subfolders} folder${subfolders === 1 ? '' : 's'} · ` : ''}
                            {videos} {videos === 1 ? 'video' : 'videos'}
                          </p>
                        </motion.div>
                      ))}
                      {currentVideos.map((v, i) => (
                        <TrackCard key={v._id} track={v} onPlay={() => playList(currentVideos, i)} />
                      ))}
                    </div>
                  ) : (
                    <div className="space-y-1.5">
                      {childFolders.map(({ folder: f, videos, subfolders }) => (
                        <motion.div
                          key={f._id}
                          whileTap={{ scale: 0.995 }}
                          onClick={() => setSelectedFolder(f._id)}
                          className="group flex items-center gap-3.5 rounded-lg bg-[#13101d]/70 hover:bg-[#171422] border border-[#242130]/60 hover:border-[#373245] px-3.5 py-2.5 cursor-pointer transition-colors"
                        >
                          <FolderIcon className="w-4.5 h-4.5 text-[#8e879e] group-hover:text-[#2dd4bf] shrink-0 transition-colors" />
                          <p className="text-[13px] font-medium text-[#f4f1fa] truncate flex-1">{f.name}</p>
                          <span className="text-[12px] text-[#8e879e] font-mono-num shrink-0">
                            {subfolders > 0 ? `${subfolders} folder${subfolders === 1 ? '' : 's'} · ` : ''}
                            {videos} {videos === 1 ? 'video' : 'videos'}
                          </span>
                          <button
                            type="button"
                            onClick={(e) => {
                              e.stopPropagation();
                              void confirm({
                                title: 'Delete folder?',
                                description: `"${f.name}" will be removed from your library.`,
                                confirmLabel: 'Delete',
                                danger: true,
                              }).then((ok) => { if (ok) void deleteFolder(f._id); });
                            }}
                            className="p-1.5 rounded-lg text-[#5b556b] hover:text-red-400 hover:bg-red-500/15 opacity-0 group-hover:opacity-100 transition cursor-pointer shrink-0"
                            title="Delete folder"
                            aria-label={`Delete folder ${f.name}`}
                          >
                            <Trash2 className="w-3.5 h-3.5" />
                          </button>
                          <ChevronRight className="w-4 h-4 text-[#5b556b] group-hover:text-[#f4f1fa] transition-colors shrink-0" />
                        </motion.div>
                      ))}
                      {currentVideos.map((v, i) => (
                        <TrackRow
                          key={v._id}
                          track={v}
                          onPlay={() => playList(currentVideos, i)}
                          onRemove={(tr) => {
                            void confirm({
                              title: 'Delete video?',
                              description: `"${tr.title}" will be permanently removed from your library.`,
                              confirmLabel: 'Delete',
                              danger: true,
                            }).then((ok) => { if (ok) void deleteTrack(tr._id); });
                          }}
                          removeLabel="Delete video"
                        />
                      ))}
                    </div>
                  )}
                </div>
              );
            })()
          ) : !selectedFolder ? (
            <>
              <CreateFolderBar
                onCreate={(name) => createFolder(name)}
                placeholder="New music folder…"
                className="max-w-md"
              />
              <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-3">
                {folders
                  .map((f) => {
                    const audioCount = audioTracks.filter((t) => t.folderId === f._id).length;
                    const videoCount = videoTracks.filter((t) => t.folderId === f._id).length;
                    return { folder: f, audioCount, videoCount };
                  })
                  .filter(({ audioCount, videoCount }) => audioCount > 0 || (audioCount === 0 && videoCount === 0))
                  .map(({ folder: f, audioCount }) => (
                    <motion.div
                      key={f._id}
                      whileHover={{ y: -1 }}
                      whileTap={{ scale: 0.99 }}
                      onClick={() => setSelectedFolder(f._id)}
                      className="group flex items-center gap-3.5 rounded-xl bg-[#13101d] hover:bg-[#171422] border border-[#242130]/80 hover:border-[#373245] p-4 cursor-pointer transition-colors"
                    >
                      <div className="w-10 h-10 rounded-lg bg-[#0d0b14] border border-[#242130] group-hover:border-[#2dd4bf]/35 text-[#8e879e] group-hover:text-[#2dd4bf] flex items-center justify-center transition-colors">
                        <FolderIcon className="w-5 h-5" />
                      </div>
                      <div className="min-w-0 flex-1">
                        <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{f.name}</p>
                        <p className="text-[12px] text-[#8e879e]">{audioCount} {audioCount === 1 ? 'song' : 'songs'}</p>
                      </div>
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          void confirm({
                            title: 'Delete folder?',
                            description: `"${f.name}" will be removed from your library.`,
                            confirmLabel: 'Delete',
                            danger: true,
                          }).then((ok) => { if (ok) void deleteFolder(f._id); });
                        }}
                        className="p-1.5 rounded-lg text-[#5b556b] hover:text-red-400 hover:bg-red-500/15 opacity-0 group-hover:opacity-100 transition cursor-pointer"
                        title="Delete folder"
                        aria-label={`Delete folder ${f.name}`}
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                      <ChevronRight className="w-4 h-4 text-[#5b556b] group-hover:text-[#f4f1fa] group-hover:translate-x-0.5 transition-all" />
                    </motion.div>
                  ))}
              </div>
            </>
          ) : (
            <div className="space-y-2">
              <button
                onClick={() => setSelectedFolder(null)}
                className="inline-flex items-center gap-2 text-[13px] font-medium text-[#8e879e] hover:text-[#f4f1fa] cursor-pointer"
              >
                <ArrowLeft className="w-4 h-4" /> Back to folders
              </button>
              {folderTracks.map((t, i) => (
                <TrackRow key={t._id} track={t} onPlay={() => playList(folderTracks, i)} onAddToPlaylist={onAddToPlaylist} />
              ))}
            </div>
          )}
        </div>
      )}
        </motion.div>
      </AnimatePresence>
    </div>
  );
}

export function PlaylistsView({ navigate }: { navigate: (r: PageRoute) => void }) {
  const { playlists, createPlaylist, isFavPlaylist, toggleFavPlaylist } = useFlixisx();
  const [name, setName] = useState('');
  const [desc, setDesc] = useState('');
  const [creating, setCreating] = useState(false);
  const [query, setQuery] = useState('');
  const [searchingYt, setSearchingYt] = useState(false);
  const [ytPlaylists, setYtPlaylists] = useState<YouTubeCollection[]>([]);

  const filteredLocal = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return playlists;
    return playlists.filter(
      (p) => p.name.toLowerCase().includes(q) || (p.description || '').toLowerCase().includes(q),
    );
  }, [playlists, query]);

  useEffect(() => {
    const q = query.trim();
    if (!q) {
      setYtPlaylists([]);
      setSearchingYt(false);
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(() => {
      setSearchingYt(true);
      void api.recordSearch(q).catch(() => undefined);
      api
        .searchYoutube(q, 'playlist')
        .then((res) => {
          if (!cancelled) setYtPlaylists(res.collections || []);
        })
        .catch(() => {
          if (!cancelled) setYtPlaylists([]);
        })
        .finally(() => {
          if (!cancelled) setSearchingYt(false);
        });
    }, 320);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [query]);

  async function handleCreate(e: React.FormEvent) {
    e.preventDefault();
    if (!name.trim()) return;
    setCreating(true);
    try {
      const created = await createPlaylist(name.trim(), desc.trim());
      setName('');
      setDesc('');
      if (created) navigate({ name: 'playlist', id: created._id });
    } finally {
      setCreating(false);
    }
  }

  return (
    <div className="space-y-7">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div>
          <h1 className="font-display text-3xl font-bold tracking-[-0.025em] text-[#f4f1fa]">Playlists</h1>
          <p className="text-[13px] text-[#8e879e] mt-0.5">Curate from uploaded songs &amp; YouTube Music</p>
        </div>
        <EditorialSearchBar
          value={query}
          onChange={setQuery}
          loading={searchingYt}
          placeholder="Search local & YouTube playlists…"
        />
      </div>

      {!query.trim() && (
        <form
          onSubmit={handleCreate}
          className="rounded-xl bg-[#13101d] border border-[#242130] p-4 flex flex-col sm:flex-row gap-3"
        >
          <input
            type="text"
            required
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="New playlist name…"
            className="flex-1 rounded-lg bg-[#171422] border border-[#2e293e] px-3.5 py-2 text-[13px] text-[#f4f1fa] placeholder:text-[#5b556b] outline-none focus:border-[#2dd4bf]"
          />
          <input
            type="text"
            value={desc}
            onChange={(e) => setDesc(e.target.value)}
            placeholder="Description (optional)"
            className="flex-1 rounded-lg bg-[#171422] border border-[#2e293e] px-3.5 py-2 text-[13px] text-[#f4f1fa] placeholder:text-[#5b556b] outline-none focus:border-[#2dd4bf]"
          />
          <button
            type="submit"
            disabled={creating || !name.trim()}
            className="px-5 py-2 rounded-lg bg-[#f4f1fa] hover:opacity-90 text-[13px] font-semibold text-[#09080e] flex items-center justify-center gap-2 disabled:opacity-40 cursor-pointer"
          >
            <Plus className="w-4 h-4" /> Create playlist
          </button>
        </form>
      )}

      <section>
        {query.trim() && <SectionHeader title={`Your playlists (${filteredLocal.length})`} />}
        {filteredLocal.length === 0 ? (
          <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-10 text-center text-sm text-[#8e879e]">
            {query.trim() ? `No local playlists match "${query.trim()}".` : 'No playlists yet. Create your first one above!'}
          </div>
        ) : (
          <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-5">
            {filteredLocal.map((p) => {
              const fav = isFavPlaylist(p._id);
              return (
                <div
                  key={p._id}
                  onClick={() => navigate({ name: 'playlist', id: p._id })}
                  className="group relative cursor-pointer"
                >
                  <button
                    type="button"
                    onClick={(e) => {
                      e.stopPropagation();
                      void toggleFavPlaylist(p);
                    }}
                    className="absolute top-2 right-2 z-10 p-1.5 rounded-full bg-[#09080e]/75 backdrop-blur opacity-0 group-hover:opacity-100 hover:scale-105 transition"
                  >
                    <Heart className={`w-3.5 h-3.5 ${fav ? 'fill-[#2dd4bf] text-[#2dd4bf]' : 'text-[#f4f1fa]'}`} />
                  </button>
                  <div className="w-full aspect-square rounded-lg bg-[#171422] border border-[#242130]/70 flex items-center justify-center mb-2.5 transition-colors group-hover:bg-[#1f1b2d]">
                    <ListMusic className="w-9 h-9 text-[#8e879e] group-hover:text-[#f4f1fa] transition-colors" />
                  </div>
                  <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{p.name}</p>
                  <p className="text-[12px] text-[#8e879e] mt-0.5">
                    {p.trackCount} songs{p.totalDuration > 0 ? ` · ${fmtTime(p.totalDuration)}` : ''}
                  </p>
                </div>
              );
            })}
          </div>
        )}
      </section>

      {query.trim() && (
        <section>
          <SectionHeader title="Playlists on YouTube Music" />
          {searchingYt && ytPlaylists.length === 0 ? (
            <div className="flex items-center gap-2 py-6 text-[13px] text-[#8e879e]">
              <Loader2 className="w-4 h-4 animate-spin text-[#2dd4bf]" />
              Searching YouTube playlists…
            </div>
          ) : ytPlaylists.length === 0 ? (
            <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-8 text-center text-sm text-[#8e879e]">
              No YouTube playlists found for &ldquo;{query.trim()}&rdquo;.
            </div>
          ) : (
            <div className="flex gap-5 overflow-x-auto pb-2 no-scrollbar">
              {ytPlaylists.map((c) => (
                <CollectionCard
                  key={`ytp-${c.id}`}
                  collection={c}
                  onOpen={() => navigate({ name: 'yt_collection', collection: c })}
                />
              ))}
            </div>
          )}
        </section>
      )}
    </div>
  );
}

export function PlaylistDetailView({
  id,
  navigate,
  onAddToPlaylist,
}: {
  id: string;
  navigate: (r: PageRoute) => void;
  onAddToPlaylist: (t: Track) => void;
}) {
  const { playList, removeFromPlaylist, deletePlaylist, isFavPlaylist, toggleFavPlaylist } = useFlixisx();
  const [detail, setDetail] = useState<PlaylistDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [pickerOpen, setPickerOpen] = useState(false);

  async function load() {
    setLoading(true);
    try {
      setDetail(await api.playlist(id));
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void load();
  }, [id]); // eslint-disable-line react-hooks/exhaustive-deps

  if (loading) {
    return (
      <div className="flex justify-center py-16">
        <Loader2 className="w-7 h-7 animate-spin text-teal-400" />
      </div>
    );
  }
  if (!detail) {
    return <p className="text-sm text-[#b7afc8]">Playlist not found.</p>;
  }

  const fav = isFavPlaylist(detail._id);
  const existingIds = new Set(detail.tracks.map((t) => t._id));

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <button
          onClick={() => navigate({ name: 'playlists' })}
          className="inline-flex items-center gap-2 text-sm font-semibold text-[#b7afc8] hover:text-white"
        >
          <ArrowLeft className="w-4 h-4" /> Playlists
        </button>
        <div className="flex items-center gap-2">
          <button
            onClick={() => void toggleFavPlaylist(detail)}
            className="p-2 rounded-full bg-[#181426] border border-white/10 hover:bg-[#221d2f]"
          >
            <Heart className={`w-4 h-4 ${fav ? 'fill-pink-500 text-pink-500' : 'text-[#b7afc8]'}`} />
          </button>
          <button
            onClick={() => {
              void deletePlaylist(detail._id).then(() => navigate({ name: 'playlists' }));
            }}
            className="p-2 rounded-full bg-[#181426] border border-white/10 hover:bg-red-500/20 text-[#b7afc8] hover:text-red-400"
            title="Delete playlist"
          >
            <Trash2 className="w-4 h-4" />
          </button>
        </div>
      </div>

      <div className="rounded-3xl bg-gradient-to-br from-violet-900/40 to-[#181426] border border-white/10 p-6 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <p className="text-xs font-semibold uppercase tracking-wider text-teal-400 mb-1">Playlist</p>
          <h1 className="text-2xl sm:text-3xl font-bold text-white">{detail.name}</h1>
          {detail.description && <p className="text-sm text-[#b7afc8] mt-1">{detail.description}</p>}
          <p className="text-xs text-[#958da1] mt-2">
            {detail.tracks.length} songs{detail.totalDuration > 0 ? ` · ${fmtTime(detail.totalDuration)}` : ''}
          </p>
        </div>
        <div className="flex flex-wrap gap-3">
          {detail.tracks.length > 0 && (
            <button
              onClick={() => playList(detail.tracks, 0)}
              className="px-5 py-2.5 rounded-full bg-violet-600 hover:bg-violet-500 text-sm font-semibold text-white flex items-center gap-2"
            >
              <Play className="w-4 h-4 fill-current" /> Play
            </button>
          )}
          <button
            onClick={() => setPickerOpen(true)}
            className="px-5 py-2.5 rounded-full bg-teal-500/20 hover:bg-teal-500/30 border border-teal-400/30 text-sm font-semibold text-teal-300 flex items-center gap-2"
          >
            <Plus className="w-4 h-4" /> Add songs (Library / YouTube)
          </button>
        </div>
      </div>

      {detail.tracks.length === 0 ? (
        <div className="rounded-3xl bg-[#181426] border border-white/10 p-10 text-center">
          <Music2 className="w-9 h-9 text-[#958da1] mx-auto mb-2" />
          <p className="text-sm font-semibold text-white">This playlist is empty</p>
          <p className="text-xs text-[#b7afc8] mt-1">Add uploaded songs or search YouTube to build this playlist.</p>
        </div>
      ) : (
        <div className="space-y-2">
          {detail.tracks.map((t, i) => (
            <TrackRow
              key={t._id}
              track={t}
              onPlay={() => playList(detail.tracks, i)}
              onAddToPlaylist={onAddToPlaylist}
              onRemove={async (tr) => {
                await removeFromPlaylist(detail._id, tr._id);
                void load();
              }}
              removeLabel="Remove from playlist"
            />
          ))}
        </div>
      )}

      {pickerOpen && (
        <AddSongsModal
          playlist={detail}
          existingIds={existingIds}
          onClose={() => {
            setPickerOpen(false);
            void load();
          }}
        />
      )}
    </div>
  );
}

export function FavouritesView({
  navigate,
  onAddToPlaylist,
}: {
  navigate: (r: PageRoute) => void;
  onAddToPlaylist: (t: Track) => void;
}) {
  const { mode, favourites, playlists, isFavPlaylist, playList } = useFlixisx();
  const [tab, setTab] = useState<'all' | 'songs' | 'playlists'>('all');
  const isMovies = mode === 'movies';
  const favSongs = useMemo(() => favourites.songs.filter((t) => t.kind !== 'video'), [favourites.songs]);
  const favVideos = useMemo(() => favourites.songs.filter((t) => t.kind === 'video'), [favourites.songs]);
  const favPlaylists = useMemo(() => playlists.filter((p) => isFavPlaylist(p._id)), [playlists, isFavPlaylist]);

  if (isMovies) {
    return (
      <div className="space-y-6">
        <div className="border-b border-[#242130] pb-4">
          <h1 className="font-display text-3xl font-bold tracking-[-0.025em] text-[#f4f1fa]">Favourite Videos</h1>
          <p className="text-[13px] text-[#8e879e] mt-0.5 font-mono-num">
            {favVideos.length} saved {favVideos.length === 1 ? 'video' : 'videos'}
          </p>
        </div>

        {favVideos.length === 0 ? (
          <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-12 text-center">
            <Heart className="w-9 h-9 text-[#5b556b] mx-auto mb-3" />
            <p className="text-[15px] font-medium text-[#f4f1fa]">No favourite videos yet</p>
            <p className="text-[13px] text-[#8e879e] mt-1">Click the heart icon on any movie or video in Explore to save it here.</p>
          </div>
        ) : (
          <div className="space-y-1.5">
            {favVideos.map((v, i) => (
              <TrackRow key={v._id} track={v} onPlay={() => playList(favVideos, i)} />
            ))}
          </div>
        )}
      </div>
    );
  }

  const total = favSongs.length + favPlaylists.length;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[#242130] pb-3">
        <div>
          <h1 className="font-display text-3xl font-bold tracking-[-0.025em] text-[#f4f1fa]">Favourites</h1>
          <p className="text-[13px] text-[#8e879e] mt-0.5">{total} saved items across songs and playlists</p>
        </div>
        <div className="flex gap-5">
          {(['all', 'songs', 'playlists'] as const).map((t) => (
            <button
              key={t}
              onClick={() => setTab(t)}
              className={`relative pb-1 text-[13px] font-medium capitalize transition-colors cursor-pointer ${
                tab === t ? 'text-[#f4f1fa]' : 'text-[#8e879e] hover:text-[#f4f1fa]'
              }`}
            >
              {t}
              {tab === t && (
                <span className="absolute inset-x-0 -bottom-[13px] h-[2px] bg-[#2dd4bf]" />
              )}
            </button>
          ))}
        </div>
      </div>

      {total === 0 ? (
        <div className="rounded-xl border border-[#242130] bg-[#13101d]/50 p-12 text-center">
          <Heart className="w-9 h-9 text-[#5b556b] mx-auto mb-3" />
          <p className="text-[15px] font-medium text-[#f4f1fa]">No favourites yet</p>
          <p className="text-[13px] text-[#8e879e] mt-1">Click the heart icon on any song or playlist to save it here.</p>
        </div>
      ) : (
        <div className="space-y-8">
          {(tab === 'all' || tab === 'songs') && favSongs.length > 0 && (
            <section>
              <SectionHeader title={`Favourite Songs (${favSongs.length})`} />
              <div className="space-y-1.5">
                {favSongs.map((t, i) => (
                  <TrackRow key={t._id} track={t} onPlay={() => playList(favSongs, i)} onAddToPlaylist={onAddToPlaylist} />
                ))}
              </div>
            </section>
          )}

          {(tab === 'all' || tab === 'playlists') && favPlaylists.length > 0 && (
            <section>
              <SectionHeader title={`Favourite Playlists (${favPlaylists.length})`} />
              <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-3">
                {favPlaylists.map((p) => (
                  <div
                    key={p._id}
                    onClick={() => navigate({ name: 'playlist', id: p._id })}
                    className="flex items-center justify-between rounded-lg bg-[#13101d] hover:bg-[#171422] border border-[#242130]/70 p-4 cursor-pointer transition-colors"
                  >
                    <div>
                      <p className="text-[13px] font-medium text-[#f4f1fa]">{p.name}</p>
                      <p className="text-[12px] text-[#8e879e]">{p.trackCount} songs</p>
                    </div>
                    <ChevronRight className="w-4 h-4 text-[#5b556b]" />
                  </div>
                ))}
              </div>
            </section>
          )}
        </div>
      )}
    </div>
  );
}

export function UploadView() {
  const { mode, folders, audioTracks, videoTracks, createFolder, refresh, toast } = useFlixisx();
  const isMovies = mode === 'movies';

  const scopedFolders = useMemo(() => {
    return folders.filter((f) => {
      const audioCount = audioTracks.filter((t) => t.folderId === f._id).length;
      const videoCount = videoTracks.filter((t) => t.folderId === f._id).length;
      return isMovies
        ? videoCount > 0 || (audioCount === 0 && videoCount === 0)
        : audioCount > 0 || (audioCount === 0 && videoCount === 0);
    });
  }, [folders, audioTracks, videoTracks, isMovies]);

  const [folderId, setFolderId] = useState('');
  const [dropdownOpen, setDropdownOpen] = useState(false);
  const [showCreateFolder, setShowCreateFolder] = useState(false);
  const [dragging, setDragging] = useState(false);
  const [files, setFiles] = useState<File[]>([]);
  const [statuses, setStatuses] = useState<Record<number, 'pending' | 'uploading' | 'done' | 'error'>>({});
  const [progress, setProgress] = useState(0);
  const [uploadedBytes, setUploadedBytes] = useState(0);
  const [uploading, setUploading] = useState(false);
  const dropdownRef = useRef<HTMLDivElement | null>(null);

  const totalBytes = useMemo(() => files.reduce((acc, f) => acc + f.size, 0), [files]);
  const completedCount = useMemo(
    () => Object.values(statuses).filter((s) => s === 'done').length,
    [statuses],
  );
  const formats = isMovies ? ['MP4', 'MKV', 'MOV', 'WEBM'] : ['MP3', 'FLAC', 'M4A', 'WAV', 'OGG'];

  useEffect(() => {
    const onOutside = (e: MouseEvent) => {
      if (dropdownRef.current && !dropdownRef.current.contains(e.target as Node)) setDropdownOpen(false);
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setDropdownOpen(false);
    };
    window.addEventListener('mousedown', onOutside);
    window.addEventListener('keydown', onKey);
    return () => {
      window.removeEventListener('mousedown', onOutside);
      window.removeEventListener('keydown', onKey);
    };
  }, []);

  const selectedFolder = scopedFolders.find((f) => f._id === folderId) || null;

  // Reset selected files & pick valid default folder when switching Music/Movies
  useEffect(() => {
    setFiles([]);
    if (scopedFolders.length > 0 && !scopedFolders.some((f) => f._id === folderId)) {
      setFolderId(scopedFolders[0]._id);
    } else if (scopedFolders.length === 0) {
      setFolderId('');
    }
  }, [isMovies, scopedFolders]); // eslint-disable-line react-hooks/exhaustive-deps

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    if (!folderId || files.length === 0 || uploading) return;
    setUploading(true);
    setProgress(0);
    setUploadedBytes(0);
    const initial: Record<number, 'pending' | 'uploading' | 'done' | 'error'> = {};
    files.forEach((_, idx) => {
      initial[idx] = 'pending';
    });
    setStatuses(initial);

    const grandTotal = files.reduce((acc, f) => acc + Math.max(f.size, 1), 0);
    let priorBytes = 0;
    let okCount = 0;
    try {
      for (let i = 0; i < files.length; i++) {
        setStatuses((prev) => ({ ...prev, [i]: 'uploading' }));
        try {
          await api.uploadFile(folderId, files[i], ({ loaded }) => {
            const currentTotal = Math.min(grandTotal, priorBytes + loaded);
            setUploadedBytes(currentTotal);
            setProgress(Math.min(100, Math.round((currentTotal / grandTotal) * 100)));
          });
          priorBytes += Math.max(files[i].size, 1);
          setUploadedBytes(priorBytes);
          setProgress(Math.min(100, Math.round((priorBytes / grandTotal) * 100)));
          okCount += 1;
          setStatuses((prev) => ({ ...prev, [i]: 'done' }));
        } catch {
          priorBytes += Math.max(files[i].size, 1);
          setStatuses((prev) => ({ ...prev, [i]: 'error' }));
        }
      }
      if (okCount > 0) {
        toast(`Uploaded ${okCount} ${isMovies ? 'video' : 'music'} file${okCount === 1 ? '' : 's'}`, 'success');
        await refresh(true);
      } else {
        toast('Upload failed. Please try again.', 'error');
      }
      window.setTimeout(() => {
        if (okCount === files.length) {
          setFiles([]);
          setStatuses({});
          setProgress(0);
          setUploadedBytes(0);
        }
      }, 900);
    } finally {
      setUploading(false);
    }
  }

  return (
    <div className="w-full space-y-6">
      <div className="space-y-2">
        <span className="inline-flex items-center gap-1.5 rounded-full border border-[#7433e9]/35 bg-[#7433e9]/12 px-3 py-1 text-[10px] font-semibold uppercase tracking-[0.16em] text-[#d2bbff]">
          {isMovies ? <Film className="w-3 h-3 text-[#2dd4bf]" /> : <Music2 className="w-3 h-3 text-[#2dd4bf]" />}
          {isMovies ? 'Movies & Drive Library' : 'Music Cloud Library'}
        </span>
        <h1 className="font-display text-3xl sm:text-[38px] font-bold tracking-[-0.03em] leading-tight text-[#f4f1fa]">
          Upload{' '}
          <span className="bg-gradient-to-r from-[#a855f7] via-[#e879f9] to-[#2dd4bf] bg-clip-text text-transparent">
            {isMovies ? 'Videos' : 'Music'}
          </span>
        </h1>
        <p className="text-[13px] text-[#b8b1c6]">
          {isMovies
            ? 'Drop your movies or clips to stream smoothly from your personal cloud.'
            : 'Drop lossless FLAC, MP3, or M4A tracks straight into your private library.'}
        </p>
      </div>

      <form
        onSubmit={submit}
        className="w-full grid lg:grid-cols-[1.25fr_0.95fr] gap-6 items-start"
      >
        <div className="relative overflow-hidden rounded-2xl bg-[#110e1a] border border-[#242130] p-6 sm:p-7 space-y-6 shadow-2xl shadow-black/40">
          <div className="pointer-events-none absolute -top-24 -right-24 w-64 h-64 rounded-full bg-[#7433e9]/12 blur-[90px]" aria-hidden="true" />
          <div className="pointer-events-none absolute -bottom-24 -left-24 w-64 h-64 rounded-full bg-[#2dd4bf]/10 blur-[90px]" aria-hidden="true" />
        <div>
          <div className="flex items-center justify-between mb-2">
            <label className="block text-[12px] font-medium text-[#8e879e]">
              {isMovies ? 'Video folder' : 'Music folder'}
            </label>
            <button
              type="button"
              onClick={() => setShowCreateFolder((v) => !v)}
              className="inline-flex items-center gap-1 text-[12px] font-medium text-[#2dd4bf] hover:text-[#aef0ff] transition-colors cursor-pointer"
            >
              <FolderPlus className="w-3.5 h-3.5" />
              {showCreateFolder ? 'Cancel' : 'New folder'}
            </button>
          </div>
          <AnimatePresence initial={false}>
            {showCreateFolder && (
              <motion.div
                initial={{ opacity: 0, height: 0, marginBottom: 0 }}
                animate={{ opacity: 1, height: 'auto', marginBottom: 12 }}
                exit={{ opacity: 0, height: 0, marginBottom: 0 }}
                transition={{ duration: 0.2, ease: [0.22, 1, 0.36, 1] }}
                className="overflow-hidden"
              >
                <CreateFolderBar
                  className="max-w-none"
                  placeholder={isMovies ? 'New video folder name…' : 'New music folder name…'}
                  onCreate={async (name) => {
                    await createFolder(name);
                    setShowCreateFolder(false);
                  }}
                />
              </motion.div>
            )}
          </AnimatePresence>
          <div ref={dropdownRef} className="relative">
            <button
              type="button"
              onClick={() => setDropdownOpen((v) => !v)}
              className={`w-full flex items-center justify-between gap-3 rounded-xl px-3.5 py-2.5 text-left transition-all duration-200 cursor-pointer border ${
                dropdownOpen
                  ? 'bg-[#171422] border-[#2dd4bf]/50 shadow-[0_0_0_3px_rgba(45,212,191,0.08)]'
                  : 'bg-[#171422] border-[#2e293e] hover:border-[#4a4455]'
              }`}
              aria-haspopup="listbox"
              aria-expanded={dropdownOpen}
            >
              <div className="flex items-center gap-2.5 min-w-0">
                <span className="w-7 h-7 rounded-lg bg-[#0d0b14] border border-[#242130] flex items-center justify-center shrink-0">
                  <FolderIcon className={`w-3.5 h-3.5 transition-colors ${dropdownOpen ? 'text-[#2dd4bf]' : 'text-[#8e879e]'}`} />
                </span>
                <span className="text-[13px] font-medium text-[#f4f1fa] truncate">
                  {selectedFolder ? selectedFolder.name : `No ${isMovies ? 'video' : 'music'} folders yet`}
                </span>
              </div>
              <motion.span
                animate={{ rotate: dropdownOpen ? 180 : 0 }}
                transition={{ duration: 0.2, ease: [0.22, 1, 0.36, 1] }}
                className="text-[#8e879e] shrink-0"
              >
                <ChevronDown className="w-4 h-4" />
              </motion.span>
            </button>

            <AnimatePresence>
              {dropdownOpen && (
                <motion.div
                  role="listbox"
                  initial={{ opacity: 0, y: -6, scale: 0.98 }}
                  animate={{ opacity: 1, y: 0, scale: 1 }}
                  exit={{ opacity: 0, y: -6, scale: 0.98 }}
                  transition={{ duration: 0.16, ease: [0.22, 1, 0.36, 1] }}
                  className="absolute left-0 right-0 mt-2 z-30 rounded-xl bg-[#13101d]/98 backdrop-blur-xl border border-[#242130] shadow-2xl shadow-black/70 p-1.5 max-h-64 overflow-y-auto no-scrollbar"
                >
                  {scopedFolders.length === 0 ? (
                    <div className="px-3 py-4 text-center text-[12px] text-[#8e879e]">
                      Create a {isMovies ? 'video' : 'music'} folder in Library first.
                    </div>
                  ) : (
                    scopedFolders.map((f) => {
                      const active = f._id === folderId;
                      const count = isMovies
                        ? videoTracks.filter((t) => t.folderId === f._id).length
                        : audioTracks.filter((t) => t.folderId === f._id).length;
                      return (
                        <button
                          key={f._id}
                          type="button"
                          role="option"
                          aria-selected={active}
                          onClick={() => {
                            setFolderId(f._id);
                            setDropdownOpen(false);
                          }}
                          className={`w-full flex items-center justify-between gap-3 rounded-lg px-3 py-2 text-left transition-colors cursor-pointer ${
                            active ? 'bg-[#1f1b2d] text-[#f4f1fa]' : 'text-[#ccc3d8] hover:bg-[#171422] hover:text-[#f4f1fa]'
                          }`}
                        >
                          <div className="flex items-center gap-2.5 min-w-0">
                            <FolderIcon className={`w-4 h-4 shrink-0 ${active ? 'text-[#2dd4bf]' : 'text-[#5b556b]'}`} />
                            <span className="text-[13px] font-medium truncate">{f.name}</span>
                          </div>
                          <div className="flex items-center gap-2 shrink-0">
                            <span className="font-mono-num text-[11px] text-[#5b556b]">
                              {count} {isMovies ? (count === 1 ? 'video' : 'videos') : count === 1 ? 'song' : 'songs'}
                            </span>
                            {active && <Check className="w-3.5 h-3.5 text-[#2dd4bf]" />}
                          </div>
                        </button>
                      );
                    })
                  )}
                </motion.div>
              )}
            </AnimatePresence>
          </div>
        </div>

        <label
          onDragOver={(e) => {
            e.preventDefault();
            setDragging(true);
          }}
          onDragLeave={() => setDragging(false)}
          onDrop={(e) => {
            e.preventDefault();
            setDragging(false);
            const dropped = Array.from(e.dataTransfer.files || []).filter((f) =>
              isMovies ? f.type.startsWith('video/') : f.type.startsWith('audio/'),
            );
            if (dropped.length > 0) {
              setFiles((prev) => [...prev, ...dropped]);
              setStatuses({});
            }
          }}
          className={`relative block rounded-2xl border border-dashed p-9 text-center cursor-pointer transition-all duration-200 ${
            dragging
              ? 'border-[#2dd4bf] bg-[#2dd4bf]/[0.08] scale-[1.01]'
              : 'border-[#332c46] hover:border-[#7433e9]/70 bg-[#0b0912]/70 hover:bg-[#151122]/80'
          }`}
        >
          <div className="mx-auto mb-3.5 w-14 h-14 rounded-2xl bg-gradient-to-br from-[#7433e9]/25 via-[#a21caf]/20 to-[#2dd4bf]/20 border border-white/[0.08] flex items-center justify-center shadow-inner">
            <CloudUpload className={`w-7 h-7 transition-transform duration-200 ${dragging ? 'scale-110 text-[#2dd4bf]' : 'text-[#d2bbff]'}`} />
          </div>
          <p className="font-display text-[15px] font-semibold text-[#f4f1fa]">
            {dragging
              ? `Drop ${isMovies ? 'videos' : 'tracks'} to queue`
              : files.length > 0
              ? `${files.length} ${isMovies ? 'video' : 'audio'} file${files.length === 1 ? '' : 's'} ready`
              : `Drag & drop ${isMovies ? 'videos' : 'music'} here`}
          </p>
          <p className="text-[12px] text-[#8e879e] mt-1">
            or click to browse from your device
          </p>
          <div className="flex flex-wrap items-center justify-center gap-1.5 mt-4">
            {formats.map((ext) => (
              <span
                key={ext}
                className="rounded-md border border-[#242130] bg-[#13101d] px-2 py-0.5 font-mono-num text-[10px] font-medium text-[#8e879e]"
              >
                {ext}
              </span>
            ))}
          </div>
          <input
            type="file"
            multiple
            accept={isMovies ? 'video/*' : 'audio/*'}
            onChange={(e) => {
              const picked = Array.from(e.target.files || []);
              if (picked.length > 0) {
                setFiles(picked);
                setStatuses({});
                setProgress(0);
              }
            }}
            className="hidden"
          />
        </label>

        {/* Animated Upload Progress Bar */}
        <AnimatePresence>
          {(uploading || progress > 0) && (
            <motion.div
              initial={{ opacity: 0, height: 0 }}
              animate={{ opacity: 1, height: 'auto' }}
              exit={{ opacity: 0, height: 0 }}
              transition={{ duration: 0.22 }}
              className="overflow-hidden"
            >
              <div className="rounded-xl bg-[#0d0b14] border border-[#242130] p-3.5 space-y-2">
                <div className="flex items-center justify-between text-[12px]">
                  <span className="font-medium text-[#f4f1fa] flex items-center gap-2">
                    {uploading ? (
                      <Loader2 className="w-3.5 h-3.5 animate-spin text-[#2dd4bf]" />
                    ) : (
                      <Check className="w-3.5 h-3.5 text-emerald-400" />
                    )}
                    {uploading
                      ? `Uploading ${completedCount + 1} of ${files.length} · ${fmtSize(uploadedBytes)} / ${fmtSize(totalBytes)}`
                      : `Completed ${completedCount} of ${files.length}`}
                  </span>
                  <span className="font-mono-num font-semibold text-[#2dd4bf]">{progress}%</span>
                </div>
                <div className="h-2 w-full rounded-full bg-[#1f1b2d] overflow-hidden">
                  <motion.div
                    initial={{ width: 0 }}
                    animate={{ width: `${progress}%` }}
                    transition={{ duration: 0.4, ease: [0.22, 1, 0.36, 1] }}
                    className="h-full rounded-full bg-gradient-to-r from-[#7433e9] via-[#a21caf] to-[#2dd4bf]"
                  />
                </div>
              </div>
            </motion.div>
          )}
        </AnimatePresence>

          <motion.button
            whileHover={{ scale: uploading || !folderId || files.length === 0 ? 1 : 1.01 }}
            whileTap={{ scale: uploading || !folderId || files.length === 0 ? 1 : 0.985 }}
            type="submit"
            disabled={uploading || !folderId || files.length === 0}
            className="relative w-full py-3.5 rounded-xl bg-gradient-to-r from-[#7433e9] via-[#a21caf] to-[#2dd4bf] text-[13px] font-semibold text-white shadow-[0_10px_30px_-10px_rgba(116,51,233,0.55)] hover:opacity-95 disabled:opacity-35 disabled:shadow-none flex items-center justify-center gap-2 transition cursor-pointer"
          >
            {uploading ? <Loader2 className="w-4 h-4 animate-spin" /> : <CloudUpload className="w-4 h-4" />}
            {uploading ? `Uploading ${progress}%` : isMovies ? 'Upload videos' : 'Upload music'}
          </motion.button>
        </div>

        {/* Right column: Full-height live Upload Queue panel */}
        <div className="rounded-2xl bg-[#110e1a] border border-[#242130] p-6 flex flex-col min-h-[340px]">
          <div className="flex items-center justify-between mb-4 pb-3 border-b border-[#242130]">
            <h2 className="font-display text-[15px] font-semibold text-[#f4f1fa]">
              Upload queue
            </h2>
            <span className="font-mono-num text-[11px] text-[#8e879e]">
              {files.length > 0 ? `${files.length} file${files.length === 1 ? '' : 's'} · ${fmtSize(totalBytes)}` : 'Empty'}
            </span>
          </div>

          {files.length === 0 ? (
            <div className="flex-1 flex flex-col items-center justify-center text-center py-8">
              <div className="w-12 h-12 rounded-xl bg-[#171422] border border-[#242130] flex items-center justify-center mb-3">
                {isMovies ? (
                  <Film className="w-5 h-5 text-[#8e879e]" />
                ) : (
                  <Music2 className="w-5 h-5 text-[#8e879e]" />
                )}
              </div>
              <p className="text-[13px] font-medium text-[#f4f1fa]">No files queued yet</p>
              <p className="text-[12px] text-[#5b556b] mt-1 max-w-[240px]">
                Select or drop {isMovies ? 'video' : 'audio'} files on the left to review them before uploading.
              </p>
              {selectedFolder && (
                <div className="mt-5 inline-flex items-center gap-2 rounded-lg border border-[#242130] bg-[#0d0b14] px-3 py-1.5 text-[11px] text-[#8e879e]">
                  <FolderIcon className="w-3.5 h-3.5 text-[#2dd4bf]" />
                  Target: <span className="text-[#f4f1fa] font-medium">{selectedFolder.name}</span>
                </div>
              )}
            </div>
          ) : (
            <div className="space-y-2 max-h-[380px] overflow-y-auto no-scrollbar">
              {files.map((f, idx) => {
                const st = statuses[idx] || 'pending';
                return (
                  <motion.div
                    key={`${f.name}-${idx}`}
                    initial={{ opacity: 0, y: 6 }}
                    animate={{ opacity: 1, y: 0 }}
                    className="flex items-center justify-between gap-3 rounded-xl bg-[#0d0b14] border border-[#242130] px-3.5 py-2.5"
                  >
                    <div className="flex items-center gap-2.5 min-w-0 flex-1">
                      <span className="w-8 h-8 rounded-lg bg-[#171422] flex items-center justify-center shrink-0">
                        {st === 'uploading' ? (
                          <Loader2 className="w-4 h-4 animate-spin text-[#2dd4bf]" />
                        ) : st === 'done' ? (
                          <Check className="w-4 h-4 text-emerald-400" />
                        ) : st === 'error' ? (
                          <X className="w-4 h-4 text-red-400" />
                        ) : isMovies ? (
                          <Film className="w-4 h-4 text-[#a855f7]" />
                        ) : (
                          <Music2 className="w-4 h-4 text-[#d2bbff]" />
                        )}
                      </span>
                      <div className="min-w-0 flex-1">
                        <p className="text-[12px] font-medium text-[#f4f1fa] truncate">{f.name}</p>
                        <p className="font-mono-num text-[11px] text-[#5b556b]">{fmtSize(f.size)}</p>
                      </div>
                    </div>
                    {!uploading && (
                      <button
                        type="button"
                        onClick={() => setFiles((prev) => prev.filter((_, i) => i !== idx))}
                        className="p-1.5 rounded-full text-[#8e879e] hover:text-[#f4f1fa] hover:bg-[#171422] transition cursor-pointer"
                        aria-label="Remove file"
                      >
                        <X className="w-3.5 h-3.5" />
                      </button>
                    )}
                  </motion.div>
                );
              })}
            </div>
          )}
        </div>
      </form>
    </div>
  );
}

export function SettingsView({ navigate }: { navigate: (r: PageRoute) => void }) {
  const {
    account,
    signOut,
    offline,
    loading,
    refresh,
    audioTracks,
    videoTracks,
    playlists,
    ytConnected,
    ytEmail,
    unlinkYoutube,
    drives,
    syncDrive,
    unlinkDrive,
    skipSeconds,
    setSkipSeconds,
  } = useFlixisx();
  const [q, setQ] = useState('');
  const [tab, setTab] = useState<'all' | 'accounts' | 'drive' | 'library' | 'about'>('all');

  const totalBytes = useMemo(() => audioTracks.reduce((s, t) => s + (t.size || 0), 0), [audioTracks]);
  const needle = q.trim().toLowerCase();
  const show = (k: typeof tab, ...words: string[]) =>
    (tab === 'all' || tab === k) && (!needle || words.some((w) => w.includes(needle)));

  return (
    <div className="w-full space-y-7">
      <div className="flex flex-col gap-4 border-b border-[#242130]">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <h1 className="font-display text-3xl font-bold tracking-[-0.025em] text-[#f4f1fa]">Settings</h1>
            <span
              className={`inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-[11px] font-medium border ${
                offline
                  ? 'bg-red-500/10 border-red-500/25 text-red-400'
                  : 'bg-emerald-500/10 border-emerald-500/25 text-emerald-400'
              }`}
            >
              <span className={`w-1.5 h-1.5 rounded-full ${offline ? 'bg-red-400' : 'bg-emerald-400'}`} />
              {offline ? 'Offline' : 'Connected'}
            </span>
          </div>
          <EditorialSearchBar
            value={q}
            onChange={setQ}
            placeholder="Search settings, accounts, storage…"
          />
        </div>

        <div className="flex items-center gap-6 overflow-x-auto no-scrollbar">
          {(['all', 'accounts', 'drive', 'library', 'about'] as const).map((t) => {
            const active = tab === t;
            return (
              <motion.button
                key={t}
                whileTap={{ scale: 0.96 }}
                onClick={() => setTab(t)}
                className={`relative pb-3 text-[13px] font-medium capitalize whitespace-nowrap transition-colors cursor-pointer ${
                  active ? 'text-[#f4f1fa]' : 'text-[#8e879e] hover:text-[#f4f1fa]'
                }`}
              >
                {t}
                {active && (
                  <motion.span
                    layoutId="settingsTabLine"
                    transition={{ type: 'spring', stiffness: 460, damping: 36 }}
                    className="absolute inset-x-0 -bottom-[1px] h-[2px] bg-[#2dd4bf]"
                  />
                )}
              </motion.button>
            );
          })}
        </div>
      </div>

      {/* Full-width 2-column desktop Settings grid */}
      <div className="grid lg:grid-cols-2 gap-6 items-start pb-10">
        {/* Account & Connected Services */}
        {show('accounts', 'account', 'sign out', 'youtube', 'email') && (
          <section className="space-y-2.5">
            <h2 className="text-[11px] font-semibold uppercase tracking-[0.12em] text-[#8e879e] px-1">
              Account &amp; Connected Services
            </h2>
            <div className="rounded-xl bg-[#13101d] border border-[#242130] divide-y divide-[#242130]">
              <div className="flex items-center justify-between p-4 gap-3">
                <div className="flex items-center gap-3 min-w-0">
                  <div className="w-10 h-10 rounded-lg bg-[#171422] border border-[#242130] text-[#d2bbff] flex items-center justify-center shrink-0">
                    <User className="w-5 h-5" />
                  </div>
                  <div className="min-w-0">
                    <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{account?.email}</p>
                    <p className="text-[12px] text-[#8e879e]">Private cloud library</p>
                  </div>
                </div>
                <button
                  onClick={() => void signOut()}
                  className="px-3.5 py-1.5 rounded-lg bg-red-500/12 border border-red-500/25 text-red-400 hover:bg-red-500/20 text-[12px] font-medium transition cursor-pointer"
                >
                  Sign out
                </button>
              </div>

              <div className="flex items-center justify-between p-4 gap-3">
                <div className="flex items-center gap-3 min-w-0">
                  <div className="w-10 h-10 rounded-lg bg-red-500/10 border border-red-500/20 text-red-400 flex items-center justify-center shrink-0">
                    <Youtube className="w-5 h-5" />
                  </div>
                  <div className="min-w-0">
                    <p className="text-[13px] font-medium text-[#f4f1fa]">YouTube</p>
                    <p className="text-[12px] text-[#8e879e] truncate">
                      {ytConnected ? `Connected as ${ytEmail || 'YouTube'}` : 'Connect from the Android app to sync liked music & subscriptions'}
                    </p>
                  </div>
                </div>
                {ytConnected && (
                  <button
                    onClick={() => void unlinkYoutube()}
                    className="px-3.5 py-1.5 rounded-lg bg-red-500/12 border border-red-500/25 text-red-400 hover:bg-red-500/20 text-[12px] font-medium transition cursor-pointer"
                  >
                    Disconnect
                  </button>
                )}
              </div>
            </div>
          </section>
        )}

        {/* Google Drive Storage */}
        {show('drive', 'drive', 'google', 'storage', 'video', 'sync', 'upload') && (
          <section className="space-y-2.5">
            <h2 className="text-[11px] font-semibold uppercase tracking-[0.12em] text-[#8e879e] px-1">
              Google Drive Storage
            </h2>
            <div className="rounded-xl bg-[#13101d] border border-[#242130] p-4 space-y-3">
              {drives.length === 0 ? (
                <p className="text-[13px] text-[#8e879e]">No Google Drive accounts linked yet.</p>
              ) : (
                drives.map((d) => {
                  const used = d.quota?.usage ?? 0;
                  const lim = d.quota?.limit ?? 0;
                  const pct = lim > 0 ? Math.min(100, Math.round((used / lim) * 100)) : 0;
                  return (
                    <div key={d.id} className="rounded-lg bg-[#0d0b14] border border-[#242130] p-4 space-y-3">
                      <div className="flex items-center justify-between gap-2">
                        <div className="flex items-center gap-3 min-w-0">
                          <Cloud className="w-5 h-5 text-[#2dd4bf] shrink-0" />
                          <div className="min-w-0">
                            <p className="text-[13px] font-medium text-[#f4f1fa] truncate">{d.email}</p>
                            <p className="text-[12px] text-[#8e879e] truncate">
                              {d.videos} videos · {d.roots.length ? d.roots.map((r) => r.name).join(', ') : 'No folders selected'}
                            </p>
                          </div>
                        </div>
                        <span
                          className={`px-2.5 py-0.5 rounded-full text-[11px] font-medium border shrink-0 ${
                            d.canUpload
                              ? 'bg-emerald-500/10 border-emerald-500/25 text-emerald-400'
                              : 'bg-amber-500/10 border-amber-500/25 text-amber-400'
                          }`}
                        >
                          {d.canUpload ? 'Uploads enabled' : 'Read-only'}
                        </span>
                      </div>

                      {d.quota && (
                        <div className="space-y-1.5">
                          {lim > 0 && (
                            <div className="w-full h-1.5 rounded-full bg-[#1f1b2d] overflow-hidden">
                              <div className="h-full bg-[#2dd4bf] rounded-full" style={{ width: `${pct}%` }} />
                            </div>
                          )}
                          <p className="font-mono-num text-[11px] text-[#8e879e]">
                            {fmtSize(used)} used{lim > 0 ? ` · ${fmtSize(Math.max(0, lim - used))} free of ${fmtSize(lim)}` : ''}
                          </p>
                        </div>
                      )}

                      <div className="flex gap-2">
                        <button
                          onClick={() => void syncDrive(d.id)}
                          className="px-3.5 py-1.5 rounded-lg bg-[#2dd4bf]/12 border border-[#2dd4bf]/30 hover:bg-[#2dd4bf]/20 text-[#2dd4bf] text-[12px] font-medium flex items-center gap-1.5 transition cursor-pointer"
                        >
                          <RefreshCw className="w-3.5 h-3.5" /> Sync
                        </button>
                        <button
                          onClick={() => void unlinkDrive(d.id)}
                          className="px-3.5 py-1.5 rounded-lg bg-red-500/12 border border-red-500/25 hover:bg-red-500/20 text-red-400 text-[12px] font-medium transition cursor-pointer"
                        >
                          Disconnect
                        </button>
                      </div>
                    </div>
                  );
                })
              )}
            </div>
          </section>
        )}

        {/* Library & Media */}
        {show('library', 'library', 'songs', 'playlists', 'videos', 'refresh', 'upload') && (
          <section className="space-y-2.5 flex flex-col">
            <h2 className="text-[11px] font-semibold uppercase tracking-[0.12em] text-[#8e879e] px-1">
              Library &amp; Media
            </h2>
            <div className="rounded-xl bg-[#13101d] border border-[#242130] divide-y divide-[#242130] flex-1 flex flex-col justify-between">
              <div className={`grid ${ENABLE_MOVIES_SECTION ? 'grid-cols-4' : 'grid-cols-3'} py-5 text-center`}>
                <div>
                  <p className="font-mono-num text-base font-semibold text-[#f4f1fa]">{audioTracks.length}</p>
                  <p className="text-[11px] text-[#8e879e]">Songs</p>
                </div>
                <div>
                  <p className="font-mono-num text-base font-semibold text-[#f4f1fa]">{playlists.length}</p>
                  <p className="text-[11px] text-[#8e879e]">Playlists</p>
                </div>
                {ENABLE_MOVIES_SECTION && (
                  <div>
                    <p className="font-mono-num text-base font-semibold text-[#f4f1fa]">{videoTracks.length}</p>
                    <p className="text-[11px] text-[#8e879e]">Videos</p>
                  </div>
                )}
                <div>
                  <p className="font-mono-num text-base font-semibold text-[#f4f1fa]">{fmtSize(totalBytes)}</p>
                  <p className="text-[11px] text-[#8e879e]">Size</p>
                </div>
              </div>
              <button
                onClick={() => navigate({ name: 'upload' })}
                className="w-full flex items-center justify-between p-4 hover:bg-[#171422] transition text-left cursor-pointer"
              >
                <div className="flex items-center gap-3">
                  <Upload className="w-4 h-4 text-[#2dd4bf]" />
                  <div>
                    <p className="text-[13px] font-medium text-[#f4f1fa]">Upload media</p>
                    <p className="text-[12px] text-[#8e879e]">
                      {ENABLE_MOVIES_SECTION ? 'Add music or video files' : 'Add music files'}
                    </p>
                  </div>
                </div>
                <ChevronRight className="w-4 h-4 text-[#5b556b]" />
              </button>
              <button
                onClick={() => void refresh(false)}
                className="w-full flex items-center justify-between p-4 hover:bg-[#171422] transition text-left cursor-pointer"
              >
                <div className="flex items-center gap-3">
                  <RefreshCw className={`w-4 h-4 text-[#2dd4bf] ${loading ? 'animate-spin' : ''}`} />
                  <div>
                    <p className="text-[13px] font-medium text-[#f4f1fa]">Refresh library</p>
                    <p className="text-[12px] text-[#8e879e]">Sync latest songs, playlists, and favourites</p>
                  </div>
                </div>
                <ChevronRight className="w-4 h-4 text-[#5b556b]" />
              </button>
            </div>
          </section>
        )}

        {/* Stacked Right Column: Playback + About */}
        {(show('library', 'playback', 'skip', 'seek', 'seconds', 'interval', 'forward', 'back') ||
          show('about', 'about', 'server', 'version', 'flixisx')) && (
          <div className="space-y-6">
            {show('library', 'playback', 'skip', 'seek', 'seconds', 'interval', 'forward', 'back') && (
              <section className="space-y-2.5">
                <h2 className="text-[11px] font-semibold uppercase tracking-[0.12em] text-[#8e879e] px-1">
                  Playback
                </h2>
                <div className="rounded-xl bg-[#13101d] border border-[#242130] p-4 flex items-center justify-between gap-4">
                  <div>
                    <p className="text-[13px] font-medium text-[#f4f1fa]">Skip interval</p>
                    <p className="text-[12px] text-[#8e879e]">Seconds jumped when tapping back / forward</p>
                  </div>
                  <div className="inline-flex rounded-lg bg-[#09080e] border border-[#242130] p-1 gap-1 shrink-0">
                    {([5, 10, 15] as const).map((sec) => (
                      <button
                        key={sec}
                        onClick={() => setSkipSeconds(sec)}
                        className={`px-3 py-1.5 rounded-md font-mono-num text-[12px] font-medium transition cursor-pointer ${
                          skipSeconds === sec
                            ? 'bg-[#2dd4bf] text-[#09080e]'
                            : 'text-[#8e879e] hover:text-[#f4f1fa]'
                        }`}
                      >
                        {sec}s
                      </button>
                    ))}
                  </div>
                </div>
              </section>
            )}

            {show('about', 'about', 'server', 'version', 'flixisx') && (
              <section className="space-y-2.5">
                <h2 className="text-[11px] font-semibold uppercase tracking-[0.12em] text-[#8e879e] px-1">
                  About
                </h2>
                <div className="rounded-xl bg-[#13101d] border border-[#242130] p-5 space-y-3">
                  <div className="flex items-center gap-3.5">
                    <img src="/favicon.svg" alt="" className="w-10 h-10 rounded-xl shrink-0" />
                    <div>
                      <p className="text-[14px] font-semibold text-[#f4f1fa]">
                        {offline ? 'Server unreachable' : 'Ficxus Server Connected'}
                      </p>
                      <p className="font-mono-num text-[12px] text-[#8e879e]">Flixisx Web 3.0.0 (Next.js)</p>
                    </div>
                  </div>
                  <p className="text-[12px] text-[#5b556b] pt-2 border-t border-[#242130]">
                    Personal cloud music library with unified taste sync across Web and Android.
                  </p>
                </div>
              </section>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
