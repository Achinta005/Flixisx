import { useQuery } from '@tanstack/react-query'
import { Bookmark, Check, Disc3, Download, Heart, Play, AudioLines, RotateCw } from 'lucide-react'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { formatDuration, formatTime, type Track } from '../domain/media'
import { isAndroid, native } from '../platform/client'
import { connectMediaWorker, mediaUrl } from '../platform/playback'

function trustedArtwork(url?: string) {
  try {
    const parsed = new URL(url ?? '')
    return parsed.protocol === 'https:' && !parsed.username && !parsed.password ? parsed.href : undefined
  } catch { return undefined }
}

export function Artwork({ track, accountId, url, className = '', seed = '', video = false }: {
  track?: Track; accountId: string; url?: string; className?: string; seed?: string; video?: boolean
}) {
  const explicit = trustedArtwork(url || track?.externalArtworkUrl)
  const element = useRef<HTMLSpanElement>(null)
  const [visible, setVisible] = useState(!isAndroid)
  useEffect(() => {
    if (visible || !track?.hasCover || explicit || !element.current) return
    const observer = new IntersectionObserver(entries => {
      if (entries.some(entry => entry.isIntersecting)) { setVisible(true); observer.disconnect() }
    }, {rootMargin: '180px'})
    observer.observe(element.current)
    return () => observer.disconnect()
  }, [visible, track?.hasCover, explicit])
  const cover = useQuery({
    queryKey: [accountId, 'cover', track?.id, track?.thumbV],
    enabled: visible && !!track?.hasCover && !explicit && !track.youtubeVideoId,
    staleTime: Infinity, retry: false,
    queryFn: async () => {
      if (!track) return ''
      if (isAndroid) return (await native.cover({ id: track.id, version: track.thumbV })).url
      await connectMediaWorker()
      return mediaUrl(`tracks/${encodeURIComponent(track.id)}/cover${track.thumbV ? `?v=${track.thumbV}` : ''}`)
    },
  })
  const source = explicit || cover.data
  const [failed, setFailed] = useState<string>()
  const hash = [...(seed || track?.id || 'art')].reduce((n, c) => (n * 31 + c.charCodeAt(0)) >>> 0, 0)
  const fallback = `./art/${video || track?.kind === 'video' ? 'movies' : 'music'}-${hash % 8 + 1}.webp`
  return <span ref={element} className={`artwork ${className}`}>
    {source && source !== failed
      ? <img src={source} alt="" loading="lazy" decoding="async" onError={() => setFailed(source)} />
      : <img src={fallback} alt="" loading="lazy" decoding="async" />}
  </span>
}

export function StatePanel({ title, description, action, busy = false }: {
  title: string; description?: string; action?: ReactNode; busy?: boolean
}) {
  return <section className="state-panel" aria-busy={busy} role={busy ? 'status' : undefined}>
    {busy ? <span className="spinner" aria-hidden="true" /> : <Disc3 aria-hidden="true" />}
    <h2>{title}</h2>{description && <p>{description}</p>}{action}
  </section>
}

export function RetryButton({ retry }: { retry: () => void }) {
  return <button className="button secondary" onClick={retry}><RotateCw size={16} /> Retry</button>
}

export type PlaySelection = (items: Track[], selected: Track) => void

export function TrackRows({ tracks, accountId, currentId, onPlay, favourites, onFavourite, action, selected, onSelect, offline }: {
  tracks: Track[]; accountId: string; currentId?: string; onPlay: PlaySelection
  favourites?: ReadonlySet<string>; onFavourite?: (track: Track) => void
  selected?: Set<string>; onSelect?: (track: Track) => void; offline?: Set<string>
  action?: (track: Track) => ReactNode
}) {
  return <div className="track-list">
    <div className="track-head" aria-hidden="true"><span>Title</span><span>Artist</span><span>Album</span><span>Duration</span><span /></div>
    {tracks.map(track => <div key={track.id} className={`track-row${track.id === currentId ? ' current' : ''}`}>
      <button className="track-title" onClick={() => onSelect ? onSelect(track) : onPlay(tracks, track)}
        aria-pressed={selected?.has(track.id)} aria-label={`${onSelect ? 'Select' : 'Play'} ${track.title}`}>
        {selected && <span className="check">{selected.has(track.id) && <Check size={16}/>}</span>}
        <Artwork track={track} accountId={accountId} />
        <span><strong>{track.id === currentId && <AudioLines size={15} aria-label="Current track" />} {track.title}{offline?.has(track.id) && <Download size={13} aria-label="Downloaded" />}</strong>
          <small>{track.artist}{track.youtubeVideoId ? ' · YouTube' : ''}{track.duration > 0 && ' · ' + formatTime(track.duration)}</small></span>
      </button>
      <span className="track-artist">{track.artist}</span><span className="track-album">{track.album}</span>
      <span className="track-time">{track.duration > 0 ? formatTime(track.duration) : '—'}</span>
      <div className="row-actions">
        {onFavourite && <button className="icon-button favourite" aria-label={favourites?.has(track.id) ? 'Remove from favourites' : 'Add to favourites'}
          aria-pressed={favourites?.has(track.id) ?? false} onClick={() => onFavourite(track)}><Heart size={17} /></button>}
        {action?.(track)}
      </div>
    </div>)}
  </div>
}

export function MediaCards({ items, accountId, onPlay, progress, layout = 'grid', watchlist, toggle, more }: {
  watchlist?: string[]; toggle?: (id: string) => void; more?: (track: Track) => ReactNode
  items: Track[]; accountId: string; onPlay: PlaySelection; progress?: Record<string, number>; layout?: 'grid' | 'rail' | 'resume'
}) {
  return <div className={`media-grid ${layout}`}>
    {items.map(track => {
      const saved = progress?.[track.id] ?? 0
      const marked = watchlist?.includes(track.id)
      return <div className="tile" key={track.id}><button className={`media-card ${track.kind}`} onClick={() => onPlay(items, track)}>
        <span className="cover-area">
          <Artwork accountId={accountId} track={track} />
          <span className="play-hover"><Play size={18} fill="currentColor" /></span>
          {track.duration > 0 && saved > 0 && <span className="card-progress"><i style={{ width: `${Math.min(100, 100 * saved / track.duration)}%` }} /></span>}
        </span>
        <strong>{track.title}</strong>
        <small>{track.kind === 'audio' ? track.artist : saved && track.duration > saved ? formatDuration(track.duration - saved) + ' left' : formatDuration(track.duration) || 'Movie'}</small>
        {saved > 0 && <span className="resume-badge"><Play size={12} fill="currentColor" /> Resume</span>}
      </button>
      {toggle && <button className="icon-button bookmark" onClick={() => toggle(track.id)} aria-pressed={marked}
        aria-label={`${marked ? 'Remove from watchlist' : 'Add to watchlist'} · ${track.title}`}><Bookmark size={18}/></button>}
      {more?.(track)}</div>
    })}
  </div>
}
