'use client';

import React, { useEffect, useMemo, useState } from 'react';
import { motion } from 'framer-motion';
import {
  Check,
  Film,
  Heart,
  ListPlus,
  Loader2,
  Music2,
  Play,
  Plus,
  Search,
  Trash2,
  X,
  Youtube,
} from 'lucide-react';
import { useFlixisx } from '@/context/FlixisxContext';
import { api } from '@/lib/api';
import type { Playlist, Track, YouTubeCollection } from '@/lib/types';

export function fmtTime(sec: number): string {
  const s = Math.max(0, Math.floor(sec || 0));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const rem = s % 60;
  if (h > 0) return `${h}:${String(m).padStart(2, '0')}:${String(rem).padStart(2, '0')}`;
  return `${m}:${String(rem).padStart(2, '0')}`;
}

export function fmtSize(bytes: number): string {
  if (!bytes) return '0 B';
  if (bytes >= 1024 ** 3) return `${(bytes / 1024 ** 3).toFixed(1)} GB`;
  if (bytes >= 1024 ** 2) return `${(bytes / 1024 ** 2).toFixed(1)} MB`;
  return `${Math.round(bytes / 1024)} KB`;
}

function getMonogram(title: string): string {
  const words = (title || 'FX').trim().split(/\s+/).filter(Boolean);
  if (words.length >= 2) return (words[0][0] + words[1][0]).toUpperCase();
  return (words[0] || 'FX').slice(0, 2).toUpperCase();
}

export function CoverArt({ track, className = 'w-12 h-12 rounded-lg' }: { track: Track; className?: string }) {
  const { coverSrc } = useFlixisx();
  const src = coverSrc(track);
  const [broken, setBroken] = useState(false);

  return (
    <div className={`relative overflow-hidden bg-[#171422] flex items-center justify-center shrink-0 ${className}`}>
      {src && !broken ? (
        <img
          src={src}
          alt={track.title}
          loading="lazy"
          onError={() => setBroken(true)}
          className="w-full h-full object-cover"
        />
      ) : track.kind === 'video' ? (
        <Film className="w-5 h-5 text-[#5b556b]" />
      ) : (
        <Music2 className="w-5 h-5 text-[#5b556b]" />
      )}
    </div>
  );
}

export function EqualizerBars() {
  return (
    <span className="inline-flex items-end gap-[2px] h-3.5 w-3.5" aria-hidden="true">
      <span className="eq-bar-1 w-[3px] h-full rounded-full bg-teal-400 origin-bottom" />
      <span className="eq-bar-2 w-[3px] h-full rounded-full bg-teal-400 origin-bottom" />
      <span className="eq-bar-3 w-[3px] h-full rounded-full bg-teal-400 origin-bottom" />
    </span>
  );
}

export function TrackCard({
  track,
  onPlay,
  onAddToPlaylist,
}: {
  track: Track;
  onPlay: () => void;
  onAddToPlaylist?: (t: Track) => void;
}) {
  const { current, playing, isFavSong, toggleFavSong } = useFlixisx();
  const active = current?._id === track._id;
  const fav = isFavSong(track);

  return (
    <motion.div
      whileHover={{ y: -2 }}
      whileTap={{ scale: 0.985 }}
      transition={{ duration: 0.16, ease: 'easeOut' }}
      onClick={onPlay}
      className="group w-[172px] shrink-0 cursor-pointer"
    >
      <div className="relative mb-2.5 overflow-hidden rounded-lg bg-[#171422] shadow-md shadow-black/30">
        <CoverArt
          track={track}
          className={`w-full aspect-square rounded-lg transition-transform duration-500 ease-out group-hover:scale-[1.04] ${
            active ? 'ring-1 ring-[#2dd4bf]/60' : ''
          }`}
        />
        {/* Subtle hover vignette */}
        <div className="absolute inset-0 bg-gradient-to-t from-black/55 via-transparent to-transparent opacity-0 group-hover:opacity-100 transition-opacity duration-200" />
        <div
          className={`absolute bottom-2.5 right-2.5 w-9 h-9 rounded-full bg-[#f4f1fa] text-[#09080e] flex items-center justify-center shadow-lg transition-all duration-200 ${
            active && playing ? 'opacity-100 scale-100' : 'opacity-0 translate-y-1.5 group-hover:opacity-100 group-hover:translate-y-0'
          }`}
        >
          {active && playing ? <EqualizerBars /> : <Play className="w-3.5 h-3.5 fill-current ml-0.5" />}
        </div>
        <div className="absolute top-2 right-2 flex items-center gap-1 opacity-0 group-hover:opacity-100 transition-opacity duration-200">
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              void toggleFavSong(track);
            }}
            className="w-7 h-7 rounded-full bg-[#09080e]/75 backdrop-blur flex items-center justify-center text-[#f4f1fa] hover:scale-105 transition"
            title={fav ? 'Remove from Favourites' : 'Add to Favourites'}
          >
            <Heart className={`w-3.5 h-3.5 ${fav ? 'fill-[#2dd4bf] text-[#2dd4bf]' : ''}`} />
          </button>
          {onAddToPlaylist && (
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                onAddToPlaylist(track);
              }}
              className="w-7 h-7 rounded-full bg-[#09080e]/75 backdrop-blur flex items-center justify-center text-[#f4f1fa] hover:scale-105 transition"
              title="Add to playlist"
            >
              <ListPlus className="w-3.5 h-3.5" />
            </button>
          )}
        </div>
      </div>
      <p className={`text-[13px] font-medium leading-snug truncate ${active ? 'text-[#2dd4bf]' : 'text-[#f4f1fa]'}`}>
        {track.title}
      </p>
      <p className="text-[12px] text-[#8e879e] truncate mt-0.5">
        {track.artist || 'Unknown artist'}
      </p>
    </motion.div>
  );
}

export function TrackRow({
  track,
  onPlay,
  onAddToPlaylist,
  onRemove,
  removeLabel = 'Remove',
}: {
  track: Track;
  onPlay: () => void;
  onAddToPlaylist?: (t: Track) => void;
  onRemove?: (t: Track) => void;
  removeLabel?: string;
}) {
  const { current, playing, isFavSong, toggleFavSong } = useFlixisx();
  const active = current?._id === track._id;
  const fav = isFavSong(track);

  return (
    <div
      onClick={onPlay}
      className={`group flex items-center gap-3.5 rounded-lg px-2.5 py-2 cursor-pointer transition-colors ${
        active ? 'bg-[#171422]' : 'hover:bg-[#13101d]'
      }`}
    >
      <CoverArt track={track} className="w-11 h-11 rounded-md" />
      <div className="min-w-0 flex-1">
        <p className={`text-[13px] font-medium truncate ${active ? 'text-[#2dd4bf]' : 'text-[#f4f1fa]'}`}>{track.title}</p>
        <p className="text-[12px] text-[#8e879e] truncate">
          {track.artist || 'Unknown artist'}
          {track.album ? ` · ${track.album}` : ''}
        </p>
      </div>
      <span className="hidden sm:inline-flex items-center font-mono-num text-xs text-[#958da1] mr-2">
        {active && playing ? <EqualizerBars /> : track.duration > 0 ? fmtTime(track.duration) : ''}
      </span>
      <div className="flex items-center gap-1">
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            void toggleFavSong(track);
          }}
          className="p-2 rounded-full hover:bg-white/10 transition"
          title={fav ? 'Remove from Favourites' : 'Add to Favourites'}
        >
          <Heart className={`w-4 h-4 ${fav ? 'fill-pink-500 text-pink-500' : 'text-[#b7afc8]'}`} />
        </button>
        {onAddToPlaylist && (
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              onAddToPlaylist(track);
            }}
            className="p-2 rounded-full hover:bg-white/10 text-[#b7afc8] hover:text-white transition"
            title="Add to playlist"
          >
            <ListPlus className="w-4 h-4" />
          </button>
        )}
        {onRemove && (
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              onRemove(track);
            }}
            className="p-2 rounded-full hover:bg-red-500/20 text-[#b7afc8] hover:text-red-400 transition"
            title={removeLabel}
          >
            <Trash2 className="w-4 h-4" />
          </button>
        )}
      </div>
    </div>
  );
}

export function CollectionCard({
  collection,
  onOpen,
}: {
  collection: YouTubeCollection;
  onOpen: () => void;
}) {
  const { isFavChannel, toggleFavChannel } = useFlixisx();
  const isChannel = collection.kind === 'channel';
  const fav = isChannel && isFavChannel(collection.url || collection.id);

  const [broken, setBroken] = useState(false);

  return (
    <motion.div
      whileHover={{ y: -2 }}
      whileTap={{ scale: 0.985 }}
      transition={{ duration: 0.16, ease: 'easeOut' }}
      onClick={onOpen}
      className="group w-[156px] shrink-0 cursor-pointer"
    >
      <div className="relative mb-2.5">
        <div
          className={`w-full aspect-square overflow-hidden bg-[#171422] flex items-center justify-center border border-[#242130]/70 ${
            isChannel || collection.kind === 'artist' ? 'rounded-full' : 'rounded-lg'
          }`}
        >
          {collection.art && !broken ? (
            <img
              src={collection.art}
              alt={collection.title}
              onError={() => setBroken(true)}
              className="w-full h-full object-cover transition-transform duration-500 ease-out group-hover:scale-[1.05]"
              loading="lazy"
            />
          ) : (
            <span className="font-display text-2xl font-semibold tracking-[-0.03em] text-[#8e879e] select-none">
              {getMonogram(collection.title)}
            </span>
          )}
        </div>
        {isChannel && (
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              void toggleFavChannel(collection);
            }}
            className="absolute top-1.5 right-1.5 w-7 h-7 rounded-full bg-[#09080e]/80 backdrop-blur flex items-center justify-center text-[#f4f1fa] opacity-0 group-hover:opacity-100 hover:scale-105 transition"
            title={fav ? 'Unfavourite channel' : 'Favourite channel'}
          >
            <Heart className={`w-3.5 h-3.5 ${fav ? 'fill-[#2dd4bf] text-[#2dd4bf]' : ''}`} />
          </button>
        )}
      </div>
      <p className={`text-[13px] font-medium text-[#f4f1fa] truncate ${isChannel || collection.kind === 'artist' ? 'text-center' : ''}`}>
        {collection.title}
      </p>
      <p className={`text-[12px] text-[#8e879e] capitalize truncate mt-0.5 ${isChannel || collection.kind === 'artist' ? 'text-center' : ''}`}>
        {collection.subtitle || collection.kind}
      </p>
    </motion.div>
  );
}

export function AddToPlaylistModal({
  tracks,
  onClose,
}: {
  tracks: Track[];
  onClose: () => void;
}) {
  const { playlists, addToPlaylist, createPlaylist } = useFlixisx();
  const [creating, setCreating] = useState(false);
  const [name, setName] = useState('');
  const [busy, setBusy] = useState(false);

  async function handleCreate(e: React.FormEvent) {
    e.preventDefault();
    if (!name.trim()) return;
    setBusy(true);
    try {
      await createPlaylist(name.trim(), '', tracks);
      onClose();
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="fixed inset-0 z-50 bg-black/70 backdrop-blur-sm flex items-center justify-center p-4" onClick={onClose}>
      <div
        className="w-full max-w-md rounded-3xl bg-[#181426] border border-white/10 p-6 shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between mb-4">
          <h3 className="text-lg font-bold text-white">Add to playlist</h3>
          <button onClick={onClose} className="p-1.5 rounded-full hover:bg-white/10 text-[#b7afc8]">
            <X className="w-5 h-5" />
          </button>
        </div>

        <p className="text-xs text-[#b7afc8] mb-4 truncate">
          {tracks.length === 1 ? tracks[0].title : `${tracks.length} songs selected`}
        </p>

        {!creating ? (
          <>
            <button
              onClick={() => setCreating(true)}
              className="w-full flex items-center gap-3 rounded-2xl bg-violet-500/15 hover:bg-violet-500/25 border border-violet-500/30 px-4 py-3 text-sm font-semibold text-violet-200 mb-3 transition"
            >
              <Plus className="w-4 h-4" />
              New playlist
            </button>
            <div className="max-h-64 overflow-y-auto space-y-2">
              {playlists.map((p) => (
                <button
                  key={p._id}
                  onClick={() => {
                    void addToPlaylist(p._id, tracks);
                    onClose();
                  }}
                  className="w-full flex items-center justify-between rounded-xl bg-[#221d2f] hover:bg-[#2c273a] px-4 py-3 text-left transition"
                >
                  <div>
                    <p className="text-sm font-semibold text-white">{p.name}</p>
                    <p className="text-xs text-[#b7afc8]">{p.trackCount} songs</p>
                  </div>
                  <Plus className="w-4 h-4 text-teal-400" />
                </button>
              ))}
              {playlists.length === 0 && (
                <p className="text-sm text-[#958da1] text-center py-6">No playlists yet. Create one above.</p>
              )}
            </div>
          </>
        ) : (
          <form onSubmit={handleCreate} className="space-y-4">
            <input
              type="text"
              autoFocus
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="Playlist name"
              className="w-full rounded-xl bg-[#26203a] border border-white/10 px-4 py-2.5 text-sm text-white outline-none focus:border-violet-400"
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setCreating(false)}
                className="px-4 py-2 rounded-xl text-sm text-[#b7afc8] hover:bg-white/10"
              >
                Back
              </button>
              <button
                type="submit"
                disabled={busy || !name.trim()}
                className="px-5 py-2 rounded-xl bg-violet-600 hover:bg-violet-500 text-sm font-semibold text-white disabled:opacity-50"
              >
                {busy ? 'Creating…' : 'Create & Add'}
              </button>
            </div>
          </form>
        )}
      </div>
    </div>
  );
}

/** Manual playlist song picker with Library filter + YouTube search with live suggestions. */
export function AddSongsModal({
  playlist,
  existingIds,
  onClose,
}: {
  playlist: Playlist;
  existingIds: Set<string>;
  onClose: () => void;
}) {
  const { audioTracks, addToPlaylist } = useFlixisx();
  const [tab, setTab] = useState<'library' | 'youtube'>('library');
  const [libQuery, setLibQuery] = useState('');
  const [ytQuery, setYtQuery] = useState('');
  const [submittedYt, setSubmittedYt] = useState('');
  const [suggestions, setSuggestions] = useState<string[]>([]);
  const [ytResults, setYtResults] = useState<Track[]>([]);
  const [searching, setSearching] = useState(false);
  const [picked, setPicked] = useState<Map<string, Track>>(new Map());
  const [saving, setSaving] = useState(false);

  const filteredLib = useMemo(() => {
    const q = libQuery.trim().toLowerCase();
    return audioTracks.filter(
      (t) =>
        !existingIds.has(t._id) &&
        (!q || t.title.toLowerCase().includes(q) || t.artist.toLowerCase().includes(q) || t.album.toLowerCase().includes(q)),
    );
  }, [audioTracks, existingIds, libQuery]);

  useEffect(() => {
    if (tab !== 'youtube') return;
    const q = ytQuery.trim();
    if (!q) {
      setSuggestions([]);
      setSubmittedYt('');
      setYtResults([]);
      return;
    }
    if (q === submittedYt) return;
    const timer = window.setTimeout(() => {
      void api.suggestYoutube(q).then(setSuggestions).catch(() => setSuggestions([]));
    }, 220);
    return () => window.clearTimeout(timer);
  }, [tab, ytQuery, submittedYt]);

  async function runYtSearch(q: string) {
    const clean = q.trim();
    if (!clean) return;
    setYtQuery(clean);
    setSubmittedYt(clean);
    setSuggestions([]);
    setSearching(true);
    try {
      const res = await api.searchYoutube(clean, 'song');
      setYtResults(res.tracks.filter((t) => !existingIds.has(t._id)));
    } finally {
      setSearching(false);
    }
  }

  function togglePick(t: Track) {
    setPicked((prev) => {
      const next = new Map(prev);
      if (next.has(t._id)) next.delete(t._id);
      else next.set(t._id, t);
      return next;
    });
  }

  async function save() {
    if (picked.size === 0) return;
    setSaving(true);
    try {
      await addToPlaylist(playlist._id, [...picked.values()]);
      onClose();
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="fixed inset-0 z-50 bg-black/75 backdrop-blur-sm flex items-center justify-center p-4" onClick={onClose}>
      <div
        className="w-full max-w-xl rounded-3xl bg-[#181426] border border-white/10 p-6 shadow-2xl flex flex-col max-h-[85vh]"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between mb-4">
          <h3 className="text-lg font-bold text-white">Add songs to {playlist.name}</h3>
          <button onClick={onClose} className="p-1.5 rounded-full hover:bg-white/10 text-[#b7afc8]">
            <X className="w-5 h-5" />
          </button>
        </div>

        <div className="flex gap-2 mb-3">
          <button
            onClick={() => setTab('library')}
            className={`px-4 py-1.5 rounded-full text-xs font-semibold transition ${
              tab === 'library' ? 'bg-violet-600 text-white' : 'bg-[#26203a] text-[#b7afc8] hover:text-white'
            }`}
          >
            Library ({filteredLib.length})
          </button>
          <button
            onClick={() => setTab('youtube')}
            className={`px-4 py-1.5 rounded-full text-xs font-semibold flex items-center gap-1.5 transition ${
              tab === 'youtube' ? 'bg-red-600 text-white' : 'bg-[#26203a] text-[#b7afc8] hover:text-white'
            }`}
          >
            <Youtube className="w-3.5 h-3.5" />
            YouTube Search
          </button>
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (tab === 'youtube') void runYtSearch(ytQuery);
          }}
          className="flex items-center gap-2 rounded-xl bg-[#26203a] border border-white/10 px-3.5 py-2.5 mb-3"
        >
          <Search className="w-4 h-4 text-[#958da1]" />
          <input
            type="text"
            value={tab === 'library' ? libQuery : ytQuery}
            onChange={(e) => (tab === 'library' ? setLibQuery(e.target.value) : setYtQuery(e.target.value))}
            placeholder={tab === 'library' ? 'Filter uploaded songs…' : 'Search YouTube songs for suggestions…'}
            className="w-full bg-transparent text-sm text-white outline-none placeholder:text-[#7e7691]"
          />
          {((tab === 'library' && libQuery) || (tab === 'youtube' && ytQuery)) && (
            <button
              type="button"
              onClick={() => (tab === 'library' ? setLibQuery('') : setYtQuery(''))}
              className="text-[#958da1] hover:text-white"
            >
              <X className="w-4 h-4" />
            </button>
          )}
        </form>

        <div className="flex-1 min-h-[240px] overflow-y-auto space-y-1.5 pr-1">
          {tab === 'library' ? (
            filteredLib.length === 0 ? (
              <p className="text-sm text-[#958da1] text-center py-10">No matching uploaded songs.</p>
            ) : (
              filteredLib.map((t) => {
                const selected = picked.has(t._id);
                return (
                  <div
                    key={t._id}
                    onClick={() => togglePick(t)}
                    className={`flex items-center gap-3 rounded-xl px-3 py-2 cursor-pointer transition ${
                      selected ? 'bg-violet-500/20 border border-violet-500/40' : 'hover:bg-[#221d2f] border border-transparent'
                    }`}
                  >
                    <CoverArt track={t} className="w-10 h-10 rounded-lg" />
                    <div className="min-w-0 flex-1">
                      <p className="text-sm font-medium text-white truncate">{t.title}</p>
                      <p className="text-xs text-[#b7afc8] truncate">{t.artist}</p>
                    </div>
                    <div
                      className={`w-5 h-5 rounded-md flex items-center justify-center border ${
                        selected ? 'bg-violet-500 border-violet-500 text-white' : 'border-white/20'
                      }`}
                    >
                      {selected && <Check className="w-3.5 h-3.5" />}
                    </div>
                  </div>
                );
              })
            )
          ) : suggestions.length > 0 && ytQuery.trim() !== submittedYt ? (
            <div className="space-y-1">
              {suggestions.map((s) => (
                <button
                  key={s}
                  type="button"
                  onClick={() => void runYtSearch(s)}
                  className="w-full flex items-center gap-3 rounded-xl px-3 py-2.5 text-left hover:bg-[#221d2f] transition"
                >
                  <Search className="w-4 h-4 text-[#958da1]" />
                  <span className="text-sm text-white truncate">{s}</span>
                </button>
              ))}
            </div>
          ) : searching ? (
            <div className="flex items-center justify-center py-12">
              <Loader2 className="w-6 h-6 animate-spin text-teal-400" />
            </div>
          ) : ytResults.length === 0 ? (
            <p className="text-sm text-[#958da1] text-center py-10">
              {submittedYt ? 'No YouTube songs found.' : 'Type a song or artist to see YouTube suggestions.'}
            </p>
          ) : (
            ytResults.map((t) => {
              const selected = picked.has(t._id);
              return (
                <div
                  key={t._id}
                  onClick={() => togglePick(t)}
                  className={`flex items-center gap-3 rounded-xl px-3 py-2 cursor-pointer transition ${
                    selected ? 'bg-violet-500/20 border border-violet-500/40' : 'hover:bg-[#221d2f] border border-transparent'
                  }`}
                >
                  <CoverArt track={t} className="w-10 h-10 rounded-lg" />
                  <div className="min-w-0 flex-1">
                    <p className="text-sm font-medium text-white truncate">{t.title}</p>
                    <p className="text-xs text-[#b7afc8] truncate">{t.artist}</p>
                  </div>
                  <div
                    className={`w-5 h-5 rounded-md flex items-center justify-center border ${
                      selected ? 'bg-violet-500 border-violet-500 text-white' : 'border-white/20'
                    }`}
                  >
                    {selected && <Check className="w-3.5 h-3.5" />}
                  </div>
                </div>
              );
            })
          )}
        </div>

        <div className="pt-4 mt-3 border-t border-white/10 flex items-center justify-between">
          <span className="text-xs text-[#b7afc8]">{picked.size} selected</span>
          <button
            disabled={picked.size === 0 || saving}
            onClick={() => void save()}
            className="px-5 py-2.5 rounded-xl bg-gradient-to-r from-violet-600 to-teal-500 text-sm font-semibold text-white disabled:opacity-40 flex items-center gap-2"
          >
            {saving && <Loader2 className="w-4 h-4 animate-spin" />}
            Add {picked.size || ''} song{picked.size === 1 ? '' : 's'}
          </button>
        </div>
      </div>
    </div>
  );
}
