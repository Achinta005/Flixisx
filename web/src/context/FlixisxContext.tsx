'use client';

import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { api, API_BASE, getStoredAccount, mediaGrant, mediaUrl } from '@/lib/api';
import type {
  DriveConn,
  FavouritesData,
  Folder,
  Playlist,
  Track,
  UnifiedTaste,
  UserAccount,
  YouTubeCollection,
  YoutubeTaste,
} from '@/lib/types';
import { createYoutubePlayer, type YtController } from '@/lib/youtubePlayer';
import { ConfirmModal, type ConfirmOptions } from '@/components/ConfirmModal';

export interface ToastItem {
  id: number;
  message: string;
  kind: 'info' | 'success' | 'error';
}

interface FlixisxContextValue {
  ready: boolean;
  account: UserAccount | null;
  signIn: (email: string, password: string) => Promise<void>;
  register: (fullName: string, email: string, password: string) => Promise<void>;
  signOut: () => Promise<void>;

  mode: 'music' | 'movies';
  setMode: (m: 'music' | 'movies') => void;

  loading: boolean;
  offline: boolean;
  tracks: Track[];
  audioTracks: Track[];
  videoTracks: Track[];
  folders: Folder[];
  playlists: Playlist[];
  favourites: FavouritesData;
  ytConnected: boolean;
  ytEmail: string | null;
  ytTaste: YoutubeTaste | null;
  unifiedTaste: UnifiedTaste | null;
  refreshTaste: (refreshYt?: boolean) => Promise<void>;
  updateTasteControls: (payload: { pinnedArtists?: string[]; mutedArtists?: string[]; clearHistory?: boolean }) => Promise<void>;
  drives: DriveConn[];
  recentPlayed: Track[];
  refresh: (silent?: boolean) => Promise<void>;

  isFavSong: (t: Track) => boolean;
  isFavPlaylist: (id: string) => boolean;
  isFavChannel: (urlOrId: string) => boolean;
  toggleFavSong: (t: Track) => Promise<void>;
  toggleFavPlaylist: (p: Playlist) => Promise<void>;
  toggleFavChannel: (c: YouTubeCollection) => Promise<void>;

  createPlaylist: (name: string, description?: string, thenAdd?: Track[]) => Promise<Playlist | null>;
  renamePlaylist: (id: string, name: string) => Promise<void>;
  deletePlaylist: (id: string) => Promise<void>;
  addToPlaylist: (playlistId: string, items: Track[]) => Promise<void>;
  removeFromPlaylist: (playlistId: string, trackId: string) => Promise<void>;
  createFolder: (name: string, parentId?: string) => Promise<void>;
  deleteFolder: (id: string) => Promise<void>;
  deleteTrack: (id: string) => Promise<void>;
  syncDrive: (id: string) => Promise<void>;
  unlinkDrive: (id: string) => Promise<void>;
  unlinkYoutube: () => Promise<void>;

  // Playback
  queue: Track[];
  queueIndex: number;
  queueLoading: boolean;
  current: Track | null;
  playing: boolean;
  buffering: boolean;
  position: number;
  duration: number;
  volume: number;
  shuffle: boolean;
  repeat: boolean;
  nowPlayingOpen: boolean;
  setNowPlayingOpen: (open: boolean) => void;
  playList: (list: Track[], startIndex?: number) => void;
  playNext: (t: Track) => void;
  enqueue: (t: Track) => void;
  removeFromQueue: (index: number) => void;
  togglePlay: () => void;
  nextTrack: () => void;
  prevTrack: () => void;
  seek: (seconds: number) => void;
  skipSeconds: 5 | 10 | 15;
  setSkipSeconds: (s: 5 | 10 | 15) => void;
  skipBy: (delta: number) => void;
  setVolume: (v: number) => void;
  toggleShuffle: () => void;
  toggleRepeat: () => void;
  setVideoHost: (el: HTMLDivElement | null) => void;

  toasts: ToastItem[];
  toast: (message: string, kind?: 'info' | 'success' | 'error') => void;
  confirm: (options: ConfirmOptions) => Promise<boolean>;
  coverSrc: (t: Track) => string | null;
}

const FlixisxContext = createContext<FlixisxContextValue | null>(null);

const RECENT_KEY = 'flixisx.next.recent';
const PLAYER_STATE_KEY = 'flixisx.next.player';
const MODE_KEY = 'flixisx.next.mode';
const SKIP_KEY = 'flixisx.next.skipSeconds';
export const ENABLE_MOVIES_SECTION = false;

interface PersistedPlayerState {
  queue: Track[];
  queueIndex: number;
  position: number;
  duration: number;
  playing: boolean;
  volume: number;
  shuffle: boolean;
  repeat: boolean;
  nowPlayingOpen: boolean;
}

export function FlixisxProvider({ children }: { children: React.ReactNode }) {
  const [ready, setReady] = useState(false);
  const [account, setAccount] = useState<UserAccount | null>(null);
  const [mode, setModeState] = useState<'music' | 'movies'>(() => {
    if (!ENABLE_MOVIES_SECTION) return 'music';
    if (typeof window === 'undefined') return 'music';
    try {
      return window.localStorage.getItem(MODE_KEY) === 'movies' ? 'movies' : 'music';
    } catch {
      return 'music';
    }
  });
  const setMode = useCallback((m: 'music' | 'movies') => {
    const next = ENABLE_MOVIES_SECTION ? m : 'music';
    setModeState(next);
    try {
      window.localStorage.setItem(MODE_KEY, next);
    } catch {
      // ignore
    }
  }, []);
  const [loading, setLoading] = useState(false);
  const [offline, setOffline] = useState(false);

  const [tracks, setTracks] = useState<Track[]>([]);
  const [folders, setFolders] = useState<Folder[]>([]);
  const [playlists, setPlaylists] = useState<Playlist[]>([]);
  const [favourites, setFavourites] = useState<FavouritesData>({ songs: [], playlistIds: [], channels: [] });
  const [ytConnected, setYtConnected] = useState(false);
  const [ytEmail, setYtEmail] = useState<string | null>(null);
  const [ytTaste, setYtTaste] = useState<YoutubeTaste | null>(null);
  const [unifiedTaste, setUnifiedTaste] = useState<UnifiedTaste | null>(null);
  const [drives, setDrives] = useState<DriveConn[]>([]);
  const [recentPlayed, setRecentPlayed] = useState<Track[]>([]);
  const [toasts, setToasts] = useState<ToastItem[]>([]);

  // Playback state
  const [queue, setQueue] = useState<Track[]>([]);
  const [queueIndex, setQueueIndex] = useState(-1);
  const [queueLoading, setQueueLoading] = useState(false);
  const [playing, setPlaying] = useState(false);
  const [buffering, setBuffering] = useState(false);
  const [position, setPosition] = useState(0);
  const [duration, setDuration] = useState(0);
  const [volume, setVolumeState] = useState(1);
  const [shuffle, setShuffle] = useState(false);
  const [repeat, setRepeat] = useState(false);
  const [nowPlayingOpen, setNowPlayingOpen] = useState(false);
  const [skipSeconds, setSkipSecondsState] = useState<5 | 10 | 15>(() => {
    if (typeof window === 'undefined') return 10;
    try {
      const v = Number(window.localStorage.getItem(SKIP_KEY));
      return v === 5 || v === 15 ? v : 10;
    } catch {
      return 10;
    }
  });
  const setSkipSeconds = useCallback((s: 5 | 10 | 15) => {
    setSkipSecondsState(s);
    try {
      window.localStorage.setItem(SKIP_KEY, String(s));
    } catch {
      // ignore
    }
  }, []);

  const audioRef = useRef<HTMLAudioElement | null>(null);
  const videoHostRef = useRef<HTMLDivElement | null>(null);
  const ytHostRef = useRef<HTMLDivElement | null>(null);
  const ytCtrlRef = useRef<YtController | null>(null);
  const lastSeekRef = useRef<{ at: number; target: number } | null>(null);
  const workerReadyRef = useRef<Promise<void> | null>(null);
  const [confirmState, setConfirmState] = useState<{ open: boolean; options: ConfirmOptions | null }>({
    open: false,
    options: null,
  });
  const confirmResolverRef = useRef<((val: boolean) => void) | null>(null);

  const confirm = useCallback((options: ConfirmOptions) => {
    return new Promise<boolean>((resolve) => {
      confirmResolverRef.current = resolve;
      setConfirmState({ open: true, options });
    });
  }, []);

  const handleConfirm = useCallback((result: boolean) => {
    setConfirmState((prev) => ({ ...prev, open: false }));
    confirmResolverRef.current?.(result);
    confirmResolverRef.current = null;
  }, []);
  const restoreRef = useRef<{ active: boolean; position: number; shouldPlay: boolean }>({
    active: false,
    position: 0,
    shouldPlay: false,
  });
  const latestPosRef = useRef({ position: 0, duration: 0 });
  const hydratedPlayerRef = useRef(false);
  const queueRefillingRef = useRef(false);
  const lastRefillKeyRef = useRef('');

  const toast = useCallback((message: string, kind: 'info' | 'success' | 'error' = 'info') => {
    const id = Date.now() + Math.random();
    setToasts((prev) => [...prev.slice(-3), { id, message, kind }]);
    window.setTimeout(() => setToasts((prev) => prev.filter((t) => t.id !== id)), 3500);
  }, []);

  const ensureMediaWorker = useCallback(async () => {
    if (typeof window === 'undefined' || !navigator.serviceWorker) return;
    if (workerReadyRef.current) return workerReadyRef.current;

    workerReadyRef.current = (async () => {
      const sw = navigator.serviceWorker;
      sw.addEventListener('message', (event) => {
        if (event.source !== sw.controller || event.data?.type !== 'flixisx-media-session' || event.ports.length !== 1) return;
        const port = event.ports[0];
        const rejected = typeof event.data.rejectedToken === 'string' ? event.data.rejectedToken : undefined;
        void mediaGrant(rejected)
          .then((token) => port.postMessage({ base: API_BASE, token }), () => port.postMessage(null))
          .finally(() => port.close());
      });
      await sw.register('/media-worker.js');
      if (sw.controller) return;
      await new Promise<void>((resolve) => {
        const timer = window.setTimeout(resolve, 4000);
        sw.addEventListener(
          'controllerchange',
          () => {
            window.clearTimeout(timer);
            resolve();
          },
          { once: true },
        );
      });
    })();

    return workerReadyRef.current;
  }, []);

  const refresh = useCallback(async (silent = false) => {
    if (!getStoredAccount()) return;
    if (!silent) setLoading(true);
    try {
      const [syncRes, favRes, ytSt, driveRes] = await Promise.all([
        api.sync(),
        api.favourites().catch(() => ({ songs: [], playlistIds: [], channels: [] })),
        api.ytStatus().catch(() => ({ connected: false })),
        api.drives().catch(() => []),
      ]);
      setTracks(syncRes.tracks || []);
      setFolders(syncRes.folders || []);
      setPlaylists(syncRes.playlists || []);
      setFavourites(favRes);
      setDrives(driveRes);
      setYtConnected(!!ytSt.connected);
      setYtEmail((ytSt as any).email || (ytSt as any).name || null);
      if (ytSt.connected) {
        api.ytTaste().then(setYtTaste).catch(() => undefined);
      } else {
        setYtTaste(null);
      }
      api.unifiedTaste().then(setUnifiedTaste).catch(() => undefined);
      setOffline(false);
    } catch (e: any) {
      setOffline(true);
      if (!silent) toast(e?.message || 'Could not sync library', 'error');
    } finally {
      setLoading(false);
    }
  }, [toast]);

  useEffect(() => {
    const stored = getStoredAccount();
    setAccount(stored);
    try {
      const r = window.localStorage.getItem(RECENT_KEY);
      if (r) setRecentPlayed(JSON.parse(r));
    } catch {
      // ignore
    }
    if (stored) {
      try {
        const raw = window.localStorage.getItem(PLAYER_STATE_KEY);
        if (raw) {
          const p = JSON.parse(raw) as Partial<PersistedPlayerState>;
          if (typeof p.volume === 'number' && Number.isFinite(p.volume)) {
            setVolumeState(Math.max(0, Math.min(1, p.volume)));
          }
          if (typeof p.shuffle === 'boolean') setShuffle(p.shuffle);
          if (typeof p.repeat === 'boolean') setRepeat(p.repeat);
          if (typeof p.nowPlayingOpen === 'boolean') setNowPlayingOpen(p.nowPlayingOpen);
          if (Array.isArray(p.queue) && p.queue.length > 0 && typeof p.queueIndex === 'number') {
            const safeIdx = Math.max(0, Math.min(p.queue.length - 1, p.queueIndex));
            const safePos = typeof p.position === 'number' && Number.isFinite(p.position) ? Math.max(0, p.position) : 0;
            const safeDur = typeof p.duration === 'number' && Number.isFinite(p.duration) ? Math.max(0, p.duration) : 0;
            restoreRef.current = {
              active: true,
              position: safePos,
              shouldPlay: Boolean(p.playing),
            };
            setPosition(safePos);
            setDuration(safeDur);
            setPlaying(Boolean(p.playing));
            setQueue(p.queue.slice(0, 50));
            setQueueIndex(safeIdx);
          }
        }
      } catch {
        // ignore storage errors
      }
    }
    hydratedPlayerRef.current = true;
    setReady(true);
    if (stored) {
      void ensureMediaWorker();
      void refresh(true);
    }
  }, [ensureMediaWorker, refresh]);

  const signIn = useCallback(
    async (email: string, password: string) => {
      const acc = await api.signIn(email, password);
      setAccount(acc);
      await ensureMediaWorker();
      await refresh(false);
    },
    [ensureMediaWorker, refresh],
  );

  const register = useCallback(async (fullName: string, email: string, password: string) => {
    await api.register(fullName, email, password);
  }, []);

  const signOut = useCallback(async () => {
    await api.signOut();
    setAccount(null);
    setTracks([]);
    setFolders([]);
    setPlaylists([]);
    setFavourites({ songs: [], playlistIds: [], channels: [] });
    setYtConnected(false);
    setYtTaste(null);
    setUnifiedTaste(null);
    setDrives([]);
    setQueue([]);
    setQueueIndex(-1);
    setPlaying(false);
    setPosition(0);
    setDuration(0);
    setNowPlayingOpen(false);
    try {
      window.localStorage.removeItem(PLAYER_STATE_KEY);
    } catch {
      // ignore
    }
  }, []);

  const current = queueIndex >= 0 && queueIndex < queue.length ? queue[queueIndex] : null;

  const nextTrack = useCallback(() => {
    if (queue.length === 0) return;
    if (repeat && queueIndex >= 0) {
      setQueueIndex((i) => i);
      if (audioRef.current) {
        audioRef.current.currentTime = 0;
        void audioRef.current.play();
      } else if (ytCtrlRef.current) {
        ytCtrlRef.current.seek(0);
        ytCtrlRef.current.play();
      }
      return;
    }
    if (shuffle && queue.length > 1) {
      const nextIdx = Math.floor(Math.random() * queue.length);
      setQueueIndex(nextIdx);
      return;
    }
    if (queueIndex + 1 < queue.length) setQueueIndex(queueIndex + 1);
    else setPlaying(false);
  }, [queue.length, queueIndex, repeat, shuffle]);

  const prevTrack = useCallback(() => {
    if (position > 3) {
      if (audioRef.current) audioRef.current.currentTime = 0;
      if (ytCtrlRef.current) ytCtrlRef.current.seek(0);
      setPosition(0);
      return;
    }
    if (queueIndex > 0) setQueueIndex(queueIndex - 1);
  }, [position, queueIndex]);

  // Playback effect when current track changes
  useEffect(() => {
    ytCtrlRef.current?.dispose();
    ytCtrlRef.current = null;
    lastSeekRef.current = null;
    if (audioRef.current) {
      audioRef.current.pause();
      audioRef.current.removeAttribute('src');
      audioRef.current.load();
    }

    if (!current) {
      setPlaying(false);
      setPosition(0);
      setDuration(0);
      return;
    }

    const restore = restoreRef.current.active ? { ...restoreRef.current } : null;
    restoreRef.current.active = false;

    if (!restore) {
      setPosition(0);
      setDuration(current.duration || 0);
      // Record recently played locally & sync to server-side taste store
      setRecentPlayed((prev) => {
        const next = [current, ...prev.filter((t) => t._id !== current._id)].slice(0, 20);
        try {
          window.localStorage.setItem(RECENT_KEY, JSON.stringify(next));
        } catch {
          // ignore
        }
        return next;
      });
      if (current.kind === 'audio') {
        void api.recordPlay(current).catch(() => undefined);
      }
    }

    if (current.youtubeVideoId) {
      const host = ytHostRef.current;
      if (!host) return;
      setBuffering(true);
      let cancelled = false;
      void createYoutubePlayer(host, current.youtubeVideoId, {
        onState: (isPlay, isBuf, ended) => {
          if (cancelled) return;
          setPlaying(isPlay);
          setBuffering(isBuf);
          if (ended) nextTrack();
        },
        onError: (msg) => {
          if (!cancelled) toast(msg, 'error');
        },
      }).then((ctrl) => {
        if (cancelled) ctrl.dispose();
        else {
          ytCtrlRef.current = ctrl;
          ctrl.setVolume(volume);
          if (restore) {
            if (restore.position > 0) ctrl.seek(restore.position);
            if (!restore.shouldPlay) {
              ctrl.pause();
              setPlaying(false);
            }
          }
          setBuffering(false);
        }
      });
      return () => {
        cancelled = true;
      };
    }

    // Uploaded/Drive audio or video via Service Worker
    void ensureMediaWorker().then(() => {
      if (current.kind === 'video') {
        const attachVideo = (attempt = 0) => {
          const host = videoHostRef.current;
          if (!host) {
            if (attempt < 15) window.setTimeout(() => attachVideo(attempt + 1), 60);
            return;
          }
          host.innerHTML = '';
          setBuffering(true);
          const v = document.createElement('video');
          v.src = mediaUrl(`stream/${current._id}`);
          v.controls = true;
          v.autoplay = restore ? restore.shouldPlay : true;
          v.preload = 'metadata';
          v.playsInline = true;
          v.className = 'w-full h-full object-contain bg-black rounded-2xl';
          v.volume = volume;
          if (restore && restore.position > 0) {
            v.onloadedmetadata = () => {
              try {
                v.currentTime = restore.position;
              } catch {
                // ignore
              }
            };
          }
          v.onplay = () => setPlaying(true);
          v.onpause = () => setPlaying(false);
          v.onwaiting = () => setBuffering(true);
          v.oncanplay = () => setBuffering(false);
          v.ontimeupdate = () => {
            setPosition(v.currentTime);
            if (Number.isFinite(v.duration)) setDuration(v.duration);
          };
          v.onended = () => nextTrack();
          v.onerror = () => {
            setBuffering(false);
            setPlaying(false);
            const code = v.error?.code;
            const msg =
              code === 4
                ? 'Video format/stream could not be played in browser (check codec or Drive link).'
                : code === 2
                ? 'Network error while streaming video from Drive.'
                : 'Could not load video stream.';
            toast(msg, 'error');
          };
          host.appendChild(v);
          audioRef.current = v as unknown as HTMLAudioElement;
          if (!restore || restore.shouldPlay) {
            void v.play().catch(() => {
              setBuffering(false);
              setPlaying(false);
            });
          } else {
            setBuffering(false);
          }
        };
        attachVideo();
      } else {
        if (!audioRef.current || audioRef.current.tagName !== 'AUDIO') {
          audioRef.current = new Audio();
        }
        const a = audioRef.current;
        a.src = mediaUrl(`stream/${current._id}`);
        a.volume = volume;
        if (restore && restore.position > 0) {
          a.onloadedmetadata = () => {
            try {
              a.currentTime = restore.position;
            } catch {
              // ignore
            }
          };
        }
        a.onplay = () => setPlaying(true);
        a.onpause = () => setPlaying(false);
        a.onwaiting = () => setBuffering(true);
        a.oncanplay = () => setBuffering(false);
        a.ontimeupdate = () => {
          setPosition(a.currentTime);
          if (Number.isFinite(a.duration)) setDuration(a.duration);
        };
        a.onended = () => nextTrack();
        if (!restore || restore.shouldPlay) {
          void a.play().catch(() => setPlaying(false));
        } else {
          setPlaying(false);
        }
      }
    });
  }, [current?._id]); // eslint-disable-line react-hooks/exhaustive-deps

  // Track latest position/duration for throttled persistence
  useEffect(() => {
    latestPosRef.current = { position, duration };
  }, [position, duration]);

  // Persist player state immediately on key state changes
  useEffect(() => {
    if (!hydratedPlayerRef.current || !account) return;
    try {
      const payload: PersistedPlayerState = {
        queue: queue.slice(0, 50),
        queueIndex,
        position: latestPosRef.current.position,
        duration: latestPosRef.current.duration,
        playing,
        volume,
        shuffle,
        repeat,
        nowPlayingOpen,
      };
      window.localStorage.setItem(PLAYER_STATE_KEY, JSON.stringify(payload));
    } catch {
      // ignore storage errors
    }
  }, [account, queue, queueIndex, playing, volume, shuffle, repeat, nowPlayingOpen]);

  // Periodically save playback position while playing + on unload
  useEffect(() => {
    if (!hydratedPlayerRef.current || !account || queue.length === 0) return;
    const saveNow = () => {
      try {
        const payload: PersistedPlayerState = {
          queue: queue.slice(0, 50),
          queueIndex,
          position: latestPosRef.current.position,
          duration: latestPosRef.current.duration,
          playing,
          volume,
          shuffle,
          repeat,
          nowPlayingOpen,
        };
        window.localStorage.setItem(PLAYER_STATE_KEY, JSON.stringify(payload));
      } catch {
        // ignore
      }
    };
    const interval = playing ? window.setInterval(saveNow, 2000) : undefined;
    window.addEventListener('beforeunload', saveNow);
    return () => {
      if (interval !== undefined) window.clearInterval(interval);
      window.removeEventListener('beforeunload', saveNow);
    };
  }, [account, queue, queueIndex, playing, volume, shuffle, repeat, nowPlayingOpen]);

  // Tick timer for YouTube player position
  useEffect(() => {
    if (!current?.youtubeVideoId || !playing) return;
    const t = window.setInterval(() => {
      const c = ytCtrlRef.current;
      if (!c) return;
      const d = c.duration();
      if (d > 0) setDuration(d);
      const polled = c.position();
      const pending = lastSeekRef.current;
      if (pending) {
        const elapsed = Date.now() - pending.at;
        if (Math.abs(polled - pending.target) < 2 || elapsed > 1500) {
          lastSeekRef.current = null;
        } else {
          return;
        }
      }
      setPosition(polled);
    }, 500);
    return () => window.clearInterval(t);
  }, [current?.youtubeVideoId, playing]);

  const refreshTaste = useCallback(async (refreshYt = false) => {
    try {
      const next = await api.unifiedTaste(refreshYt);
      setUnifiedTaste(next);
    } catch {
      // Server may not yet have /taste deployed; keep local fallback silently
    }
  }, []);

  // Silently refresh unified taste in the background on a regular interval
  useEffect(() => {
    if (!account) return;
    const interval = window.setInterval(() => {
      if (typeof document !== 'undefined' && document.visibilityState === 'visible') {
        void refreshTaste(false);
      }
    }, 10 * 60 * 1000);
    return () => window.clearInterval(interval);
  }, [account, refreshTaste]);

  const updateTasteControls = useCallback(
    async (payload: { pinnedArtists?: string[]; mutedArtists?: string[]; clearHistory?: boolean }) => {
      try {
        const next = await api.updateTasteControls(payload);
        setUnifiedTaste(next);
        if (payload.clearHistory) {
          setRecentPlayed([]);
          try {
            window.localStorage.removeItem(RECENT_KEY);
          } catch {
            // ignore
          }
        }
        toast('Taste preferences updated', 'success');
      } catch (e: any) {
        toast(e?.message || 'Could not update taste preferences', 'error');
      }
    },
    [toast],
  );

  const playList = useCallback((list: Track[], startIndex = 0) => {
    if (list.length === 0) return;
    setQueue(list);
    setQueueIndex(Math.max(0, Math.min(startIndex, list.length - 1)));
    if (list[startIndex]?.kind === 'video') setNowPlayingOpen(true);
  }, []);

  const playNext = useCallback(
    (t: Track) => {
      if (queue.length === 0) {
        playList([t], 0);
        return;
      }
      setQueue((prev) => {
        const next = [...prev];
        next.splice(queueIndex + 1, 0, t);
        return next;
      });
      toast('Playing next', 'success');
    },
    [queue.length, queueIndex, playList, toast],
  );

  const enqueue = useCallback(
    (t: Track) => {
      if (queue.length === 0) {
        playList([t], 0);
        return;
      }
      setQueue((prev) => [...prev, t]);
      toast('Added to queue', 'success');
    },
    [queue.length, playList, toast],
  );

  const removeFromQueue = useCallback((index: number) => {
    setQueue((prev) => {
      if (index < 0 || index >= prev.length) return prev;
      const next = prev.filter((_, i) => i !== index);
      setQueueIndex((currIdx) => {
        if (next.length === 0) return -1;
        if (index < currIdx) return currIdx - 1;
        if (index === currIdx) return Math.min(currIdx, next.length - 1);
        return currIdx;
      });
      return next;
    });
  }, []);

  // Smart sliding-window auto-queue:
  // - Standalone song (queue length 1) -> immediately seeds similar songs behind it
  // - Playlist / album / artist -> auto-appends similar songs when reaching the last 2 tracks
  const refillQueueFromSeed = useCallback(
    async (seedTrack: Track) => {
      if (queueRefillingRef.current || seedTrack.kind !== 'audio') return;
      const key = `${seedTrack._id}:${queue.length}`;
      if (lastRefillKeyRef.current === key) return;
      lastRefillKeyRef.current = key;
      queueRefillingRef.current = true;
      setQueueLoading(true);
      try {
        const cleanArtist =
          seedTrack.artist && !/unknown/i.test(seedTrack.artist)
            ? seedTrack.artist.split(',')[0].trim()
            : '';
        const cleanTitle = (seedTrack.title || '').replace(/[\[\(].*?[\]\)]/g, '').trim();
        const query = cleanArtist
          ? `${cleanArtist} similar songs`
          : cleanTitle
          ? `${cleanTitle} songs`
          : 'trending songs';

        const res = await api.searchYoutube(query, 'song').catch(() => ({ tracks: [], collections: [] }));
        const muted = new Set((unifiedTaste?.controls.mutedArtists || []).map((m) => m.toLowerCase()));
        setQueue((prev) => {
          const seen = new Set(prev.map((t) => t.youtubeVideoId || t._id));
          const additions = res.tracks
            .filter((t) => {
              const id = t.youtubeVideoId || t._id;
              if (seen.has(id)) return false;
              if (muted.has((t.artist || '').toLowerCase())) return false;
              seen.add(id);
              return true;
            })
            .slice(0, 10);
          if (additions.length === 0) return prev;
          return [...prev, ...additions].slice(-80);
        });
      } finally {
        queueRefillingRef.current = false;
        setQueueLoading(false);
      }
    },
    [queue.length, unifiedTaste?.controls.mutedArtists],
  );

  useEffect(() => {
    if (!current || current.kind !== 'audio' || queue.length === 0 || !hydratedPlayerRef.current) return;
    const isStandalone = queue.length === 1;
    const nearEnd = queueIndex >= queue.length - 2;
    if (isStandalone || nearEnd) {
      void refillQueueFromSeed(current);
    }
  }, [current?._id, queueIndex, queue.length, refillQueueFromSeed]); // eslint-disable-line react-hooks/exhaustive-deps

  const togglePlay = useCallback(() => {
    if (current?.youtubeVideoId && ytCtrlRef.current) {
      if (playing) ytCtrlRef.current.pause();
      else ytCtrlRef.current.play();
    } else if (audioRef.current) {
      if (playing) audioRef.current.pause();
      else void audioRef.current.play();
    }
  }, [current?.youtubeVideoId, playing]);

  const seek = useCallback(
    (seconds: number) => {
      const clamped = Math.max(0, Number.isFinite(seconds) ? seconds : 0);
      lastSeekRef.current = { at: Date.now(), target: clamped };
      setPosition(clamped);
      if (current?.youtubeVideoId && ytCtrlRef.current) ytCtrlRef.current.seek(clamped);
      else if (audioRef.current) audioRef.current.currentTime = clamped;
    },
    [current?.youtubeVideoId],
  );

  const skipBy = useCallback(
    (delta: number) => {
      const max = duration > 0 ? duration : Number.MAX_SAFE_INTEGER;
      const next = Math.max(0, Math.min(max, position + delta));
      seek(next);
    },
    [duration, position, seek],
  );

  const setVolume = useCallback((v: number) => {
    const clamped = Math.max(0, Math.min(1, v));
    setVolumeState(clamped);
    if (audioRef.current) audioRef.current.volume = clamped;
    if (ytCtrlRef.current) ytCtrlRef.current.setVolume(clamped);
  }, []);

  const isFavSong = useCallback((t: Track) => favourites.songs.some((s) => s._id === t._id), [favourites.songs]);
  const isFavPlaylist = useCallback((id: string) => favourites.playlistIds.includes(id), [favourites.playlistIds]);
  const isFavChannel = useCallback(
    (urlOrId: string) => favourites.channels.some((c) => c.url === urlOrId || c.id === urlOrId || c.url?.endsWith(urlOrId)),
    [favourites.channels],
  );

  const toggleFavSong = useCallback(
    async (t: Track) => {
      const was = isFavSong(t);
      setFavourites((prev) => ({
        ...prev,
        songs: was ? prev.songs.filter((s) => s._id !== t._id) : [t, ...prev.songs],
      }));
      toast(was ? 'Removed from Favourites' : 'Added to Favourites', 'success');
      try {
        await api.toggleFavourite({
          kind: t.youtubeVideoId ? 'yt_song' : 'song',
          itemId: t.youtubeVideoId || t._id,
          title: t.title,
          subtitle: t.artist,
          artwork: t.externalArtworkUrl || '',
          duration: t.duration || 0,
        });
      } catch (e: any) {
        toast(e?.message || 'Failed to update favourite', 'error');
        void refresh(true);
      }
    },
    [isFavSong, refresh, toast],
  );

  const toggleFavPlaylist = useCallback(
    async (p: Playlist) => {
      const was = isFavPlaylist(p._id);
      setFavourites((prev) => ({
        ...prev,
        playlistIds: was ? prev.playlistIds.filter((id) => id !== p._id) : [p._id, ...prev.playlistIds],
      }));
      toast(was ? 'Removed from Favourites' : 'Added to Favourites', 'success');
      try {
        await api.toggleFavourite({ kind: 'playlist', itemId: p._id, title: p.name });
      } catch (e: any) {
        toast(e?.message || 'Failed to update favourite', 'error');
        void refresh(true);
      }
    },
    [isFavPlaylist, refresh, toast],
  );

  const toggleFavChannel = useCallback(
    async (c: YouTubeCollection) => {
      const url = c.url || `https://www.youtube.com/channel/${c.id}`;
      const was = isFavChannel(url);
      setFavourites((prev) => ({
        ...prev,
        channels: was ? prev.channels.filter((x) => x.url !== url && x.id !== c.id) : [{ ...c, url }, ...prev.channels],
      }));
      toast(was ? 'Removed channel from Favourites' : 'Channel added to Favourites', 'success');
      try {
        await api.toggleFavourite({
          kind: 'yt_channel',
          itemId: url,
          title: c.title,
          subtitle: 'YouTube Channel',
          artwork: c.art || '',
          url,
        });
      } catch (e: any) {
        toast(e?.message || 'Failed to update favourite', 'error');
        void refresh(true);
      }
    },
    [isFavChannel, refresh, toast],
  );

  const createPlaylist = useCallback(
    async (name: string, description = '', thenAdd: Track[] = []) => {
      const p = await api.createPlaylist(name, description);
      const lib = thenAdd.filter((t) => !t.youtubeVideoId).map((t) => t._id);
      const yt = thenAdd.filter((t) => t.youtubeVideoId);
      if (lib.length) await api.addTracksToPlaylist(p._id, lib);
      if (yt.length) await api.addYoutubeToPlaylist(p._id, yt);
      toast(`Playlist "${name}" created`, 'success');
      await refresh(true);
      return p;
    },
    [refresh, toast],
  );

  const renamePlaylist = useCallback(
    async (id: string, name: string) => {
      await api.renamePlaylist(id, name);
      toast('Playlist renamed', 'success');
      await refresh(true);
    },
    [refresh, toast],
  );

  const deletePlaylist = useCallback(
    async (id: string) => {
      await api.deletePlaylist(id);
      toast('Playlist deleted', 'success');
      await refresh(true);
    },
    [refresh, toast],
  );

  const addToPlaylist = useCallback(
    async (playlistId: string, items: Track[]) => {
      const lib = items.filter((t) => !t.youtubeVideoId).map((t) => t._id);
      const yt = items.filter((t) => t.youtubeVideoId);
      if (lib.length) await api.addTracksToPlaylist(playlistId, lib);
      if (yt.length) await api.addYoutubeToPlaylist(playlistId, yt);
      toast('Added to playlist', 'success');
      await refresh(true);
    },
    [refresh, toast],
  );

  const removeFromPlaylist = useCallback(
    async (playlistId: string, trackId: string) => {
      await api.removeTrackFromPlaylist(playlistId, trackId);
      toast('Removed from playlist', 'success');
      await refresh(true);
    },
    [refresh, toast],
  );

  const createFolder = useCallback(
    async (name: string, parentId?: string) => {
      await api.createFolder(name, parentId);
      toast(`Folder "${name}" created`, 'success');
      await refresh(true);
    },
    [refresh, toast],
  );

  const deleteFolder = useCallback(
    async (id: string) => {
      // Optimistically remove the folder immediately so UI updates instantaneously
      setFolders((prev) => prev.filter((f) => f._id !== id));
      setTracks((prev) => prev.filter((t) => t.folderId !== id));
      try {
        await api.deleteFolder(id);
        toast('Folder deleted', 'success');
        void refresh(true);
      } catch (e: any) {
        toast(e?.message || 'Could not delete folder', 'error');
        void refresh(true);
      }
    },
    [refresh, toast],
  );

  const deleteTrack = useCallback(
    async (id: string) => {
      // Optimistically remove the track/video immediately so UI updates instantaneously
      setTracks((prev) => prev.filter((t) => t._id !== id));
      setFavourites((prev) => ({ ...prev, songs: prev.songs.filter((s) => s._id !== id) }));
      try {
        await api.deleteTrack(id);
        toast('Deleted successfully', 'success');
        void refresh(true);
      } catch (e: any) {
        toast(e?.message || 'Could not delete item', 'error');
        void refresh(true);
      }
    },
    [refresh, toast],
  );

  const syncDrive = useCallback(
    async (id: string) => {
      await api.syncDrive(id);
      toast('Drive synced', 'success');
      await refresh(true);
    },
    [refresh, toast],
  );

  const unlinkDrive = useCallback(
    async (id: string) => {
      await api.unlinkDrive(id);
      toast('Drive disconnected', 'success');
      await refresh(true);
    },
    [refresh, toast],
  );

  const unlinkYoutube = useCallback(async () => {
    await api.ytUnlink();
    setYtConnected(false);
    setYtEmail(null);
    setYtTaste(null);
    toast('YouTube disconnected', 'success');
  }, [toast]);

  const coverSrc = useCallback((t: Track) => {
    if (t.externalArtworkUrl) return t.externalArtworkUrl;
    if (t.youtubeVideoId) return `https://i.ytimg.com/vi/${t.youtubeVideoId}/hqdefault.jpg`;
    if (t.hasCover) return mediaUrl(`tracks/${t._id}/cover`);
    return null;
  }, []);

  const audioTracks = useMemo(() => tracks.filter((t) => t.kind !== 'video'), [tracks]);
  const videoTracks = useMemo(() => tracks.filter((t) => t.kind === 'video'), [tracks]);

  return (
    <FlixisxContext.Provider
      value={{
        ready,
        account,
        signIn,
        register,
        signOut,
        mode,
        setMode,
        loading,
        offline,
        tracks,
        audioTracks,
        videoTracks,
        folders,
        playlists,
        favourites,
        ytConnected,
        ytEmail,
        ytTaste,
        unifiedTaste,
        refreshTaste,
        updateTasteControls,
        drives,
        recentPlayed,
        refresh,
        isFavSong,
        isFavPlaylist,
        isFavChannel,
        toggleFavSong,
        toggleFavPlaylist,
        toggleFavChannel,
        createPlaylist,
        renamePlaylist,
        deletePlaylist,
        addToPlaylist,
        removeFromPlaylist,
        createFolder,
        deleteFolder,
        deleteTrack,
        syncDrive,
        unlinkDrive,
        unlinkYoutube,
        queue,
        queueIndex,
        queueLoading,
        current,
        playing,
        buffering,
        position,
        duration,
        volume,
        shuffle,
        repeat,
        nowPlayingOpen,
        setNowPlayingOpen,
        playList,
        playNext,
        enqueue,
        removeFromQueue,
        togglePlay,
        nextTrack,
        prevTrack,
        seek,
        skipSeconds,
        setSkipSeconds,
        skipBy,
        setVolume,
        toggleShuffle: () => setShuffle((s) => !s),
        toggleRepeat: () => setRepeat((r) => !r),
        setVideoHost: (el) => {
          videoHostRef.current = el;
        },
        toasts,
        toast,
        confirm,
        coverSrc,
      }}
    >
      {children}
      <ConfirmModal
        open={confirmState.open}
        options={confirmState.options}
        onConfirm={() => handleConfirm(true)}
        onCancel={() => handleConfirm(false)}
      />
      {/* Hidden host for YouTube audio playback */}
      <div ref={ytHostRef} className="fixed -left-[9999px] -top-[9999px] w-1 h-1 pointer-events-none opacity-0" aria-hidden="true" />
    </FlixisxContext.Provider>
  );
}

export function useFlixisx() {
  const ctx = useContext(FlixisxContext);
  if (!ctx) throw new Error('useFlixisx must be used inside FlixisxProvider');
  return ctx;
}
