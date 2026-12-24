import type {
  DriveConn,
  FavouritesData,
  Folder,
  Playlist,
  PlaylistDetail,
  Track,
  UnifiedTaste,
  UserAccount,
  YouTubeCollection,
  YoutubeTaste,
} from './types';

const DEFAULT_ORIGIN = 'https://server.achinta.me';

function resolveOrigin(): string {
  const raw = process.env.NEXT_PUBLIC_API_ORIGIN || DEFAULT_ORIGIN;
  try {
    const u = new URL(raw);
    return u.origin;
  } catch {
    return DEFAULT_ORIGIN;
  }
}

export const API_ORIGIN = resolveOrigin();
export const API_BASE = `${API_ORIGIN}/api/flixisx/`;
const SESSION_KEY = `flixisx.next.session.${API_ORIGIN}`;

interface StoredSession extends UserAccount {
  access: string;
  refresh: string;
}

export class ApiError extends Error {
  constructor(message: string, readonly status?: number) {
    super(message);
  }
}

function loadSession(): StoredSession | null {
  if (typeof window === 'undefined') return null;
  try {
    const raw = window.localStorage.getItem(SESSION_KEY);
    if (!raw) return null;
    const p = JSON.parse(raw);
    if (p && typeof p.id === 'string' && typeof p.access === 'string' && typeof p.refresh === 'string') {
      return p as StoredSession;
    }
  } catch {
    // ignore storage errors
  }
  return null;
}

function saveSession(s: StoredSession | null) {
  if (typeof window === 'undefined') return;
  try {
    if (s) window.localStorage.setItem(SESSION_KEY, JSON.stringify(s));
    else window.localStorage.removeItem(SESSION_KEY);
  } catch {
    // ignore storage errors
  }
}

let refreshPromise: Promise<string | null> | null = null;

async function refreshAccessToken(current: StoredSession): Promise<string | null> {
  if (refreshPromise) return refreshPromise;
  refreshPromise = (async () => {
    const res = await fetch(new URL('auth/refresh', API_BASE), {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
      body: JSON.stringify({ refresh_token: current.refresh }),
      cache: 'no-store',
    });
    if (res.status === 401 || res.status === 403) {
      saveSession(null);
      return null;
    }
    const json = await res.json().catch(() => ({}));
    const sess = json?.data?.session;
    if (!res.ok || !sess?.access_token) return null;
    const next: StoredSession = {
      ...current,
      access: sess.access_token,
      refresh: sess.refresh_token || current.refresh,
    };
    saveSession(next);
    return next.access;
  })();
  try {
    return await refreshPromise;
  } finally {
    refreshPromise = null;
  }
}

async function request<T = any>(
  method: 'GET' | 'POST' | 'PATCH' | 'PUT' | 'DELETE',
  path: string,
  body?: unknown,
  opts?: { public?: boolean; signal?: AbortSignal },
): Promise<T> {
  const url = new URL(path, API_BASE);
  const current = loadSession();
  if (!opts?.public && !current?.access) throw new ApiError('Please sign in.', 401);

  const send = async (token?: string) => {
    const isForm = typeof FormData !== 'undefined' && body instanceof FormData;
    const headers: Record<string, string> = { Accept: 'application/json' };
    if (token) headers.Authorization = `Bearer ${token}`;
    if (body !== undefined && !isForm) headers['Content-Type'] = 'application/json';
    return fetch(url, {
      method,
      headers,
      body: isForm ? (body as FormData) : body === undefined ? undefined : JSON.stringify(body),
      signal: opts?.signal,
      cache: 'no-store',
    });
  };

  let res = await send(opts?.public ? undefined : current?.access);
  if (!opts?.public && res.status === 401 && current) {
    const renewed = await refreshAccessToken(current);
    if (!renewed) throw new ApiError('Session expired. Please sign in again.', 401);
    res = await send(renewed);
  }

  const text = await res.text();
  let parsed: any = undefined;
  try {
    parsed = text ? JSON.parse(text) : undefined;
  } catch {
    parsed = undefined;
  }
  if (!res.ok) {
    const msg = Array.isArray(parsed?.message) ? parsed.message.join('. ') : parsed?.message;
    throw new ApiError(msg || `Server error (${res.status})`, res.status);
  }
  return parsed as T;
}

export function getAccessToken(): string | null {
  return loadSession()?.access ?? null;
}

export async function mediaGrant(rejected?: string): Promise<string | undefined> {
  const current = loadSession();
  if (!current) return undefined;
  if (!rejected || rejected !== current.access) return current.access;
  const renewed = await refreshAccessToken(current);
  return renewed ?? undefined;
}

export function mediaUrl(path: string): string {
  if (typeof window === 'undefined') return `/media/${path}`;
  return new URL(`/media/${path}`, window.location.origin).href;
}

export function getStoredAccount(): UserAccount | null {
  const s = loadSession();
  return s ? { id: s.id, email: s.email } : null;
}

export function streamUrl(trackId: string): string {
  return new URL(`stream/${trackId}`, API_BASE).toString();
}

export function coverUrl(trackId: string): string {
  return new URL(`tracks/${trackId}/cover`, API_BASE).toString();
}

export const api = {
  async signIn(email: string, password: string): Promise<UserAccount> {
    const res = await request<any>('POST', 'auth/login', { email, password }, { public: true });
    const data = res?.data;
    const id = data?.user?.id;
    const access = data?.session?.access_token;
    const refresh = data?.session?.refresh_token;
    if (!id || !access || !refresh) throw new ApiError('Sign-in did not return a valid session.');
    saveSession({ id, email, access, refresh });
    return { id, email };
  },
  register(fullName: string, email: string, password: string) {
    return request('POST', 'auth/register', { fullName, email, password }, { public: true });
  },
  async signOut() {
    const s = loadSession();
    saveSession(null);
    if (s?.access) {
      await fetch(new URL('auth/logout', API_BASE), {
        method: 'POST',
        headers: { Authorization: `Bearer ${s.access}` },
      }).catch(() => undefined);
    }
  },
  sync: () => request<{ folders: Folder[]; tracks: Track[]; playlists: Playlist[] }>('GET', 'sync'),
  folders: () => request<Folder[]>('GET', 'folders'),
  createFolder: (name: string, parentId?: string) => request<Folder>('POST', 'folders', { name, parentId }),
  deleteFolder: (id: string) => request('DELETE', `folders/${id}`),
  tracks: () => request<Track[]>('GET', 'tracks'),
  deleteTrack: (id: string) => request('DELETE', `tracks/${id}`),
  playlists: () => request<Playlist[]>('GET', 'playlists'),
  playlist: (id: string) => request<PlaylistDetail>('GET', `playlists/${id}`),
  createPlaylist: (name: string, description = '') => request<Playlist>('POST', 'playlists', { name, description }),
  renamePlaylist: (id: string, name: string) => request<Playlist>('PATCH', `playlists/${id}`, { name }),
  deletePlaylist: (id: string) => request('DELETE', `playlists/${id}`),
  addTracksToPlaylist: (id: string, trackIds: string[]) => request('POST', `playlists/${id}/tracks`, { trackIds }),
  addYoutubeToPlaylist: (id: string, items: Track[]) =>
    request('POST', `playlists/${id}/youtube`, {
      items: items
        .filter((t) => t.youtubeVideoId)
        .map((t) => ({
          videoId: t.youtubeVideoId,
          title: t.title,
          artist: t.artist,
          thumbnail: t.externalArtworkUrl || '',
          duration: t.duration || 0,
        })),
    }),
  removeTrackFromPlaylist: (id: string, trackId: string) =>
    trackId.startsWith('youtube:')
      ? request('DELETE', `playlists/${id}/youtube/${trackId.replace('youtube:', '')}`)
      : request('DELETE', `playlists/${id}/tracks/${trackId}`),
  favourites: () => request<FavouritesData>('GET', 'favourites'),
  toggleFavourite: (payload: {
    kind: 'song' | 'yt_song' | 'playlist' | 'yt_channel';
    itemId: string;
    title?: string;
    subtitle?: string;
    artwork?: string;
    duration?: number;
    url?: string;
  }) => request<{ favourited: boolean }>('POST', 'favourites/toggle', payload),
  ytStatus: () => request<{ connected: boolean; email?: string; name?: string }>('GET', 'youtube/status'),
  ytTaste: async (refresh = false): Promise<YoutubeTaste> => {
    const raw = await request<any>('GET', refresh ? 'youtube/taste?refresh=1' : 'youtube/taste');
    return {
      account: raw.account || {},
      liked: (raw.liked || []).map((v: any) => ({
        _id: `youtube:${v.id}`,
        youtubeVideoId: v.id,
        title: v.title,
        artist: v.artist,
        album: 'YouTube Music',
        duration: v.duration || 0,
        folderId: '',
        mimeType: '',
        size: 0,
        kind: 'audio' as const,
        hasCover: true,
        externalArtworkUrl: v.thumbnail || `https://i.ytimg.com/vi/${v.id}/hqdefault.jpg`,
      })),
      channels: (raw.channels || []).map((c: any) => ({
        kind: 'channel' as const,
        id: c.id,
        url: `https://www.youtube.com/channel/${c.id}`,
        title: c.title,
        subtitle: 'Subscribed',
        art: c.thumbnail,
      })),
    };
  },
  ytUnlink: () => request('DELETE', 'youtube/link'),
  unifiedTaste: async (refresh = false): Promise<UnifiedTaste> => {
    const raw = await request<any>('GET', refresh ? 'taste?refresh=1' : 'taste');
    return {
      ownerId: raw.ownerId || '',
      updatedAt: raw.updatedAt || new Date().toISOString(),
      totalPlays: raw.totalPlays || 0,
      timeBucket: raw.timeBucket,
      recentPlays: raw.recentPlays || [],
      topArtists: raw.topArtists || [],
      topAlbums: raw.topAlbums || [],
      topKeywords: raw.topKeywords || [],
      searchQueries: raw.searchQueries || [],
      seedQueries: raw.seedQueries || [],
      youtubeConnected: Boolean(raw.youtubeConnected),
      youtubeLiked: (raw.youtubeLiked || []).map((v: any) => ({
        _id: `youtube:${v.id}`,
        youtubeVideoId: v.id,
        title: v.title,
        artist: v.artist,
        album: 'YouTube Music',
        duration: v.duration || 0,
        folderId: '',
        mimeType: '',
        size: 0,
        kind: 'audio' as const,
        hasCover: true,
        externalArtworkUrl: v.thumbnail || `https://i.ytimg.com/vi/${v.id}/hqdefault.jpg`,
      })),
      youtubeChannels: (raw.youtubeChannels || []).map((c: any) => ({
        kind: 'channel' as const,
        id: c.id,
        url: `https://www.youtube.com/channel/${c.id}`,
        title: c.title,
        subtitle: 'Subscribed',
        art: c.thumbnail,
      })),
      libraryHighlights: raw.libraryHighlights || [],
      controls: {
        pinnedArtists: raw.controls?.pinnedArtists || [],
        mutedArtists: raw.controls?.mutedArtists || [],
      },
    };
  },
  recordPlay: (t: Track) =>
    request<{ ok: boolean }>('POST', 'taste/play', {
      id: t._id,
      source: t.youtubeVideoId ? 'youtube' : 'library',
      youtubeVideoId: t.youtubeVideoId || '',
      title: t.title,
      artist: t.artist || '',
      album: t.album || '',
      artwork: t.externalArtworkUrl || '',
      duration: t.duration || 0,
    }),
  recordSkip: (artist?: string, title?: string) =>
    request<{ ok: boolean }>('POST', 'taste/skip', { artist: artist || '', title: title || '' }),
  recordSearch: (query: string) =>
    request<{ ok: boolean }>('POST', 'taste/search', { query }),
  updateTasteControls: async (payload: {
    pinnedArtists?: string[];
    mutedArtists?: string[];
    clearHistory?: boolean;
  }): Promise<UnifiedTaste> => {
    const raw = await request<any>('PATCH', 'taste/controls', payload);
    return {
      ownerId: raw.ownerId || '',
      updatedAt: raw.updatedAt || new Date().toISOString(),
      totalPlays: raw.totalPlays || 0,
      timeBucket: raw.timeBucket,
      recentPlays: raw.recentPlays || [],
      topArtists: raw.topArtists || [],
      topAlbums: raw.topAlbums || [],
      topKeywords: raw.topKeywords || [],
      searchQueries: raw.searchQueries || [],
      seedQueries: raw.seedQueries || [],
      youtubeConnected: Boolean(raw.youtubeConnected),
      youtubeLiked: (raw.youtubeLiked || []).map((v: any) => ({
        _id: `youtube:${v.id}`,
        youtubeVideoId: v.id,
        title: v.title,
        artist: v.artist,
        album: 'YouTube Music',
        duration: v.duration || 0,
        folderId: '',
        mimeType: '',
        size: 0,
        kind: 'audio' as const,
        hasCover: true,
        externalArtworkUrl: v.thumbnail || `https://i.ytimg.com/vi/${v.id}/hqdefault.jpg`,
      })),
      youtubeChannels: (raw.youtubeChannels || []).map((c: any) => ({
        kind: 'channel' as const,
        id: c.id,
        url: `https://www.youtube.com/channel/${c.id}`,
        title: c.title,
        subtitle: 'Subscribed',
        art: c.thumbnail,
      })),
      libraryHighlights: raw.libraryHighlights || [],
      controls: {
        pinnedArtists: raw.controls?.pinnedArtists || [],
        mutedArtists: raw.controls?.mutedArtists || [],
      },
    };
  },
  drives: () => request<DriveConn[]>('GET', 'drive/connections'),
  syncDrive: (id: string) => request('POST', `drive/connections/${id}/sync`),
  unlinkDrive: (id: string) => request('DELETE', `drive/connections/${id}`),
  uploadFile: (
    folderId: string,
    file: File,
    onProgress?: (info: { loaded: number; total: number; percent: number }) => void,
  ): Promise<any> => {
    const sendWithToken = (token?: string) =>
      new Promise<{ status: number; body: any }>((resolve, reject) => {
        const xhr = new XMLHttpRequest();
        const form = new FormData();
        form.append('folderId', folderId);
        form.append('file', file);
        xhr.open('POST', new URL('upload', API_BASE).toString(), true);
        xhr.setRequestHeader('Accept', 'application/json');
        if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`);
        xhr.upload.onprogress = (ev) => {
          if (ev.lengthComputable && onProgress) {
            onProgress({
              loaded: ev.loaded,
              total: ev.total,
              percent: Math.min(100, Math.round((ev.loaded / ev.total) * 100)),
            });
          }
        };
        xhr.onload = () => {
          let parsed: any = undefined;
          try {
            parsed = xhr.responseText ? JSON.parse(xhr.responseText) : undefined;
          } catch {
            parsed = undefined;
          }
          resolve({ status: xhr.status, body: parsed });
        };
        xhr.onerror = () => reject(new ApiError('Network error during upload'));
        xhr.send(form);
      });

    return (async () => {
      const current = loadSession();
      if (!current?.access) throw new ApiError('Please sign in.', 401);
      let res = await sendWithToken(current.access);
      if (res.status === 401) {
        const renewed = await refreshAccessToken(current);
        if (!renewed) throw new ApiError('Session expired. Please sign in again.', 401);
        res = await sendWithToken(renewed);
      }
      if (res.status < 200 || res.status >= 300) {
        const msg = Array.isArray(res.body?.message) ? res.body.message.join('. ') : res.body?.message;
        throw new ApiError(msg || `Upload failed (${res.status})`, res.status);
      }
      return res.body;
    })();
  },
  // Public YouTube catalog endpoints (Next.js API route)
  async searchYoutube(q: string, kind: 'song' | 'video' | 'album' | 'artist' | 'playlist' | 'channel' = 'song') {
    const r = await fetch(`/api/youtube?kind=${encodeURIComponent(kind)}&q=${encodeURIComponent(q)}`);
    if (!r.ok) throw new ApiError('YouTube search failed', r.status);
    return r.json() as Promise<{ tracks: Track[]; collections: YouTubeCollection[] }>;
  },
  async suggestYoutube(q: string): Promise<string[]> {
    const r = await fetch(`/api/youtube?kind=suggest&q=${encodeURIComponent(q)}`);
    if (!r.ok) return [];
    const j = await r.json();
    return j.suggestions ?? [];
  },
  async browseYoutube(kind: YouTubeCollection['kind'], id: string) {
    const r = await fetch(`/api/youtube?kind=${encodeURIComponent(kind)}&id=${encodeURIComponent(id)}`);
    if (!r.ok) throw new ApiError('Failed to load YouTube collection', r.status);
    return r.json() as Promise<{ title: string; tracks: Track[]; collections: YouTubeCollection[] }>;
  },
};
