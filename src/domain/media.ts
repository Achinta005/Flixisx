export type Mode = 'music' | 'movies'

export interface Track {
  id: string
  title: string
  artist: string
  album: string
  duration: number
  folderId: string
  mimeType: string
  size: number
  kind: 'audio' | 'video'
  createdAt: string
  hasCover: boolean
  width: number
  height: number
  thumbV: number
  youtubeVideoId?: string
  externalArtworkUrl?: string
}

export interface Folder {
  id: string
  name: string
  kind: Track['kind']
  imageUrl: string
  titleFont: string
  parentId?: string
  description: string
  trackCount: number
}

export interface Playlist {
  id: string
  name: string
  description: string
  trackCount: number
  totalDuration: number
  coverTrackIds: string[]
  coverUrls: string[]
}

export function record(value: unknown): Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
    ? value as Record<string, unknown>
    : {}
}

export function list(value: unknown): unknown[] {
  return Array.isArray(value) ? value : []
}

export function text(value: unknown, fallback = ''): string {
  return typeof value === 'string' ? value
    : typeof value === 'boolean' || typeof value === 'number' ? String(value)
      : fallback
}

function integer(value: unknown): number {
  const number = Number(text(value))
  return Number.isFinite(number) ? Math.max(0, Math.trunc(number)) : 0
}

export function parseTrack(value: unknown): Track {
  const row = record(value)
  return {
    id: text(row._id),
    title: text(row.title, 'Untitled'),
    artist: text(row.artist, 'Unknown Artist'),
    album: text(row.album, 'Unknown Album'),
    duration: integer(row.duration),
    folderId: text(row.folderId),
    mimeType: text(row.mimeType, 'audio/mpeg'),
    size: integer(row.size),
    kind: row.kind === 'video' ? 'video' : 'audio',
    createdAt: text(row.createdAt),
    hasCover: text(row.hasCover).toLowerCase() === 'true',
    width: integer(row.width), height: integer(row.height),
    thumbV: integer(row.thumbV),
    youtubeVideoId: text(row.youtubeVideoId) || undefined,
    externalArtworkUrl: text(row.externalArtworkUrl) || undefined,
  }
}

export function parseFolder(value: unknown): Folder {
  const row = record(value)
  const parent = text(row.parentId)
  return {
    id: text(row._id), name: text(row.name), description: text(row.description),
    kind: row.kind === 'video' ? 'video' : 'audio', trackCount: integer(row.trackCount),
    imageUrl: text(row.imageUrl), titleFont: text(row.titleFont, 'default'),
    parentId: parent && parent !== 'null' ? parent : undefined,
  }
}

export function parsePlaylist(value: unknown): Playlist {
  const row = record(value)
  return {
    id: text(row._id), name: text(row.name), description: text(row.description),
    trackCount: integer(row.trackCount), totalDuration: integer(row.totalDuration),
    coverTrackIds: list(row.coverTrackIds).map(value => text(value)).filter(Boolean),
    coverUrls: list(row.coverUrls).map(value => text(value)).filter(Boolean),
  }
}

export function matches(track: Track, query: string) {
  const needle = query.trim().toLowerCase()
  return [track.title, track.artist, track.album].some(value => value.toLowerCase().includes(needle))
}

export function newest(tracks: Track[]) {
  return [...tracks].sort((left, right) => right.createdAt.localeCompare(left.createdAt))
}

export function mediaKind(mode: Mode) { return mode === 'movies' ? 'video' : 'audio' }

export function formatTime(seconds: number) {
  const whole = Math.max(0, Math.floor(Number.isFinite(seconds) ? seconds : 0))
  const minutes = Math.floor(whole / 60)
  const remainder = String(whole % 60).padStart(2, '0')
  return minutes < 60 ? `${minutes}:${remainder}`
    : `${Math.floor(minutes / 60)}:${String(minutes % 60).padStart(2, '0')}:${remainder}`
}

export function formatDuration(seconds: number) {
  if (!seconds) return ''
  if (seconds < 60) return `${seconds}s`
  const minutes = Math.floor(seconds / 60)
  return minutes < 60 ? `${minutes}m` : `${Math.floor(minutes / 60)}h ${minutes % 60}m`
}

export function bytes(size: number) {
  if (size < 1024) return `${size} B`
  const units = ['KB', 'MB', 'GB', 'TB']
  let i = 0
  size /= 1024
  while (size >= 1024 && i < units.length - 1) { size /= 1024; i++ }
  return `${size.toFixed(1)} ${units[i]}`
}

export function movieInfo(track: Track) {
  return [formatDuration(track.duration), track.mimeType.startsWith('video/') && track.mimeType.slice(6).toUpperCase(),
    track.height >= 2160 ? '4K' : track.height >= 1080 ? 'Full HD' : track.height >= 720 ? 'HD' : '',
    track.size > 0 && bytes(track.size)].filter(Boolean).join('  ·  ')
}

export function groupBy(tracks: Track[], field: 'artist' | 'album') {
  const groups = new Map<string, Track[]>()
  for (const track of tracks) {
    const name = track[field] || (field === 'artist' ? 'Unknown Artist' : 'Unknown Album')
    const group = groups.get(name) ?? []
    group.push(track)
    groups.set(name, group)
  }
  return [...groups].sort(([a], [b]) => a.localeCompare(b))
}

export function inFolder(folder: Folder, folders: Folder[], tracks: Track[]) {
  const ids = new Set([folder.id])
  if (folder.kind === 'video') {
    for (const id of ids) for (const child of folders) if (child.parentId === id) ids.add(child.id)
  }
  return tracks.filter(track => ids.has(track.folderId))
}

export function parseDrive(value: unknown) {
  const row = record(value)
  const quota = record(row.quota)
  return {
    id: text(row.id), name: text(row.email) || text(row.name, 'Google Drive'),
    upload: !!row.canUpload && !row.needsReconnect, reconnect: !!row.needsReconnect, videos: integer(row.videos),
    syncing: !!row.syncing, usage: integer(quota.usage), limit: integer(quota.limit),
    roots: list(row.roots).map(parseRoot), error: text(record(row.lastSync).error),
  }
}

export function parseRoot(value: unknown) {
  const row = record(value)
  return { id: text(row.id), name: text(row.name) }
}
export type Drive = ReturnType<typeof parseDrive>

export function parseTaste(value: unknown) {
  return list(record(value).liked).map(record).map(row => parseTrack({
    ...row, _id: 'youtube:' + text(row.id), youtubeVideoId: row.id, externalArtworkUrl: row.thumbnail, album: 'YouTube Music',
  })).filter(track => track.youtubeVideoId)
}
