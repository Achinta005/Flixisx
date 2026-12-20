interface LegacyTrack { _id: string; duration?: number; kind?: string }
export interface LegacyLibrary {
  owner?: string
  tracks?: LegacyTrack[]
  folders?: unknown[]
  playlists?: unknown[]
  favourites?: Record<string, unknown>
  watchlist?: string
  vprogress?: string
  recent_mix?: string
  played?: string
  retry?: boolean
}

export function libraryKey(base: string, owner: string, key: string) {
  return `flixisx.web.${key}.${base}.${owner}`
}

// The Android bridge already matched the signed-in account to the v2 cache.
// Only fill absent keys, so retrying a partial import cannot undo new changes.
export async function importLibrary(storage: Pick<Storage, 'getItem' | 'setItem'>, base: string,
  owner: string, read: () => Promise<LegacyLibrary>) {
  const key = (name: string) => libraryKey(base, owner, name)
  const marker = key('imported.v2')
  if (storage.getItem(marker)) return
  const data = await read()
  if (!owner || data.owner !== owner) return
  function save(name: string, value: unknown) {
    if (value !== undefined && storage.getItem(key(name)) === null) {
      storage.setItem(key(name), JSON.stringify(value))
    }
  }
  const tracks = new Map(data.tracks?.map(track => [track._id, track]))
  const movie = (id: string) => tracks.get(id)?.kind === 'video'
  const watchlist = (data.watchlist || '').split(',').filter(movie)
  const progress = new Map<string, number>()
  for (const entry of (data.vprogress || '').split(',')) {
    const [id, fraction, extra] = entry.split(':')
    const duration = Number(tracks.get(id)?.duration)
    const value = Number(fraction)
    if (extra === undefined && movie(id) && value > 0 && value <= 1 && Number.isFinite(duration) && duration > 0) {
      progress.set(id, duration * value)
    }
  }
  const recent = (data.recent_mix || data.played || '').split(',').map(id => tracks.get(id)).filter(Boolean)
  save('watchlist', [...new Set(watchlist)])
  save('progress', Object.fromEntries(progress))
  save('recent', recent.slice(0, 50))
  for (const name of ['tracks', 'folders', 'playlists', 'favourites'] as const) save('cache.' + name, data[name])
  if (!data.retry) storage.setItem(marker, '1')
}
