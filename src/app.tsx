import { App as CapacitorApp } from '@capacitor/app'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Bookmark, ChevronRight, Clapperboard, CloudUpload, Download, Heart, House, LibraryBig, ListMusic, Menu, Music2, Search, Settings, Shapes, X, Youtube } from 'lucide-react'
import { useEffect, useRef, useState, useSyncExternalStore } from 'react'
import { Link, NavLink, Navigate, useLocation, useNavigate, useParams } from 'react-router-dom'
import { RetryButton, StatePanel, type PlaySelection } from './components/library'
import { Modal } from './components/primitives'
import { list, mediaKind, newest, parseDrive, parseFolder, parsePlaylist, parseTaste, parseTrack, record, text, type Mode, type Track } from './domain/media'
import { Brand, SignIn } from './features/auth'
import { PlayerBar } from './features/players'
import { LibraryAction, type Action } from './features/actions'
import { SettingsScreen } from './features/settings'
import { TransferList, Upload, useTransfers } from './features/transfers'
import { Browse } from './features/browse'
import { apiBase, client, isAndroid, native, type Account } from './platform/client'
import { playback } from './platform/playback'
import { libraryKey } from './platform/upgrade'

function readLocal(key: string): unknown {
  try { return JSON.parse(localStorage.getItem(key) ?? 'null') } catch { return null }
}

function writeLocal(key: string, value: unknown) {
  try { localStorage.setItem(key, JSON.stringify(value)) } catch { /* Playback still works without storage. */ }
}

const navIcons = { home: House, upload: CloudUpload, downloads: Download, youtube: Youtube, search: Search, library: LibraryBig, watchlist: Bookmark, categories: Shapes, playlists: ListMusic, favourites: Heart, settings: Settings }
type Page = keyof typeof navIcons
const navNames: Record<Page, string> = { home: 'Home', upload: 'Upload', downloads: 'Downloads', youtube: 'YouTube', search: 'Search', library: 'Library', watchlist: 'Watchlist', categories: 'Categories', playlists: 'Playlists', favourites: 'Favourites', settings: 'Settings' }

export function App() {
  const [account, setAccount] = useState<Account | null>()
  const [notice, setNotice] = useState('')
  const cache = useQueryClient()

  useEffect(() => {
    let active = true
    const unsubscribe = client.onExpired(() => {
      if (active) { cache.clear(); setAccount(null); setNotice('Your session expired. Sign in to continue.'); void playback.control('stop').catch(() => {}) }
    })
    void client.account().then(value => { if (active) setAccount(value) }, () => {
      if (active) { setNotice('Could not restore your session. Sign in to continue.'); setAccount(null) }
    })
    return () => { active = false; unsubscribe() }
  }, [cache])

  async function signOut() {
    try { await playback.control('stop') } catch { /* Clear the session even if playback already closed. */ }
    const request = client.signOut().catch(() => {})
    cache.clear()
    setAccount(null)
    setNotice('')
    await request
  }

  if (account === undefined) return <main className="auth-page"><StatePanel title="Opening Flixisx" busy /></main>
  return account ? <LibraryApp key={account.id} account={account} signOut={() => void signOut()} />
    : <SignIn notice={notice} onSignIn={value => { setNotice(''); setAccount(value) }} />
}

function useLibrary(account: Account) {
  const { mode: routeMode } = useParams()
  const mode: Mode = routeMode === 'movies' ? 'movies' : 'music'
  const location = useLocation()
  const navigate = useNavigate()
  const [, , page = 'home', rawId = ''] = location.pathname.split('/')
  let detailId = ''
  try { detailId = decodeURIComponent(rawId) } catch { detailId = rawId }
  const prefix = '/' + mode
  const cache = useQueryClient()
  const [action, setAction] = useState<Action>()
  const [notice, setNotice] = useState('')
  const [problem, setProblem] = useState('')
  const [search, setSearch] = useState('')
  const localKey = (key: string) => libraryKey(apiBase, account.id, key)
  const [recent, setRecent] = useState(() => list(readLocal(localKey('recent'))).map(parseTrack))
  const transfers = useTransfers(account.id)
  const [watchlist, setWatchlist] = useState(() => list(readLocal(localKey('watchlist'))).map(value => text(value)).filter(Boolean))
  const [progress, setProgress] = useState<Record<string, number>>(() => Object.fromEntries(
    Object.entries(record(readLocal(localKey('progress')))).filter(([, value]) => typeof value === 'number' && Number.isFinite(value) && value > 0),
  ) as Record<string, number>)
  const player = useSyncExternalStore(playback.subscribe, playback.librarySnapshot)
  const current = player.items[player.index]

  function useCollection<T>(path: string, parse: (value: unknown) => T) {
    const key = localKey('cache.' + path)
    return useQuery({ queryKey: [account.id, path],
      initialData: () => {
        const stored = isAndroid && readLocal(key)
        return Array.isArray(stored) ? stored.map(parse) : undefined
      }, initialDataUpdatedAt: 0,
      queryFn: async ({ signal }) => {
        const data = list(await client.get(path, signal))
        if (isAndroid) writeLocal(key, data)
        return data.map(parse)
      } })
  }
  const tracksQuery = useCollection('tracks', parseTrack)
  const foldersQuery = useCollection('folders', parseFolder)
  const playlistsQuery = useCollection('playlists', parsePlaylist)
  function useCachedRecord(path: string, enabled: boolean, queryKey: string[]) {
    const key = localKey('cache.' + path)
    return useQuery({
      queryKey: [account.id, ...queryKey], enabled, initialDataUpdatedAt: 0,
      initialData: () => {
        const saved = isAndroid && enabled && readLocal(key)
        return saved ? record(saved) : undefined
      },
      queryFn: async ({signal}) => {
        const data = record(await client.get(path, signal))
        if (isAndroid) writeLocal(key, data)
        return data
      },
    })
  }
  const favQuery = useCachedRecord('favourites', true, ['favourites'])
  const playlistQuery = useCachedRecord('playlists/' + encodeURIComponent(detailId), page === 'playlists' && !!detailId, ['playlists', detailId])
  const drivesQuery = useQuery({ queryKey: [account.id, 'drive'], enabled: ['settings','upload'].includes(page),
    queryFn: async ({ signal }) => list(await client.get('drive/connections', signal)).map(parseDrive) })
  const ytStatus = useQuery({ queryKey: [account.id, 'youtube'], enabled: mode === 'music' || page === 'settings', retry: false,
    queryFn: async ({ signal }) => record(await client.get('youtube/status', signal)) })
  const taste = useQuery({ queryKey: [account.id, 'taste'], enabled: !!ytStatus.data?.connected && mode === 'music', retry: false,
    queryFn: async ({signal}) => parseTaste(await client.get('youtube/taste', signal)) })
  const [query, setQuery] = useState('')
  const [videos, setVideos] = useState(false)
  useEffect(() => {
    const timer = window.setTimeout(() => setQuery(search.trim()), 450)
    return () => window.clearTimeout(timer)
  }, [search])
  const youtube = useQuery({queryKey: [account.id, 'ytSearch', query, videos],
    enabled: isAndroid && mode === 'music' && page === 'search' && !location.search.includes('scope=Library') && !!query, retry: false,
    queryFn: async () => (await native.searchYoutube({query, videos})).tracks.map(parseTrack) })
  const fail = (error: unknown) => setProblem(error instanceof Error ? error.message : 'Could not complete this action.')
  useEffect(() => { void playback.connect().catch(fail) }, [])
  useEffect(() => {
    if (page !== 'search') setSearch('')
    setAction(undefined)
  }, [location.pathname, page])
  useEffect(() => {
    if (!notice) return
    const timer = window.setTimeout(() => setNotice(''), 3200)
    return () => window.clearTimeout(timer)
  }, [notice])
  const savedPosition = useRef({ id: '', interval: -1 })
  useEffect(() => {
    if (current?.kind !== 'video' || player.buffering || (!player.ended && player.position <= 0)) return
    const interval = player.ended ? -1 : Math.floor(player.position / (player.playing ? 5 : 1))
    if (current.id === savedPosition.current.id && interval === savedPosition.current.interval) return
    savedPosition.current = { id: current.id, interval }
    setProgress(previous => {
      const updated = { ...previous }
      if (player.ended) delete updated[current.id]
      else updated[current.id] = player.position
      return updated
    })
  }, [current, player.buffering, player.ended, player.playing, player.position])
  const progressStorage = localKey('progress')
  const watchlistStorage = localKey('watchlist')
  useEffect(() => writeLocal(progressStorage, progress), [progressStorage, progress])
  useEffect(() => writeLocal(watchlistStorage, watchlist), [watchlistStorage, watchlist])

  const cloud = (tracksQuery.data ?? []).filter(t => t.id)
  const favouriteTracks = list(favQuery.data?.songs).map(parseTrack).filter(t => t.id)
  const favouriteIds = new Set(favouriteTracks.map(t => t.id))
  const playlistFavourites = new Set(list(favQuery.data?.playlistIds).map(value => text(value)))
  const all = [...new Map([...recent.filter(t => t.youtubeVideoId), ...(ytStatus.data?.connected ? taste.data ?? [] : []), ...favouriteTracks.filter(t => t.youtubeVideoId), ...cloud]
    .map(t => [t.id, t])).values()]
  const tracks = newest(all.filter(t => t.kind === mediaKind(mode)))
  const folders = (foldersQuery.data ?? []).filter(f => f.id && f.kind === mediaKind(mode))
  const playlists = (playlistsQuery.data ?? []).filter(p => p.id)
  const currentTrack = all.find(track => track.id === current?.id) ?? (current ? parseTrack({...current, _id:current.id}) : undefined)
  const heard = useRef('')
  useEffect(() => {
    if (!player.playing || !currentTrack || currentTrack.kind !== 'audio' || heard.current === currentTrack.id) return
    heard.current = currentTrack.id
    const next = [currentTrack, ...recent.filter(t => t.id !== currentTrack.id)].slice(0, 50)
    setRecent(next)
    writeLocal(localKey('recent'), next.map(t => ({ ...t, _id: t.id })))
  }, [player.playing, currentTrack?.id])

  function toggleWatchlist(id: string) {
    setWatchlist(previous => previous.includes(id) ? previous.filter(value => value !== id) : [...previous, id])
  }
  const play: PlaySelection = (items, selected) => {
    setProblem('')
    if (!isAndroid && selected.youtubeVideoId) {
      if (/^[\w-]{11}$/.test(selected.youtubeVideoId)) window.open(`https://www.youtube.com/watch?v=${selected.youtubeVideoId}`, '_blank', 'noopener,noreferrer')
      else setProblem('Invalid YouTube video ID.')
      return
    }
    const localOnly = isAndroid && (!navigator.onLine || page === 'downloads')
    const playable = items.filter(item => (isAndroid || !item.youtubeVideoId) && item.kind === selected.kind &&
      (!localOnly || transfers.ids.has(item.id) || item.id === selected.id))
    const index = playable.findIndex(item => item.id === selected.id)
    if (index < 0) return
    const start = selected.kind === 'video' ? index : Math.max(0, index - 250)
    const queue = selected.kind === 'video' ? [selected] : playable.slice(start, start + 500)
    if (!isAndroid && selected.kind === 'video') navigate('/movies/watching')
    void playback.load(queue, index - start, selected.kind === 'video' ? progress[selected.id] : undefined).catch(fail)
  }
  function playMix() {
    const queue = tracks.filter(item => isAndroid ? navigator.onLine || transfers.ids.has(item.id) : !item.youtubeVideoId)
    for (let i = queue.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1))
      ;[queue[i], queue[j]] = [queue[j], queue[i]]
    }
    if (queue[0]) play(queue, queue[0])
    else if (isAndroid) setProblem('Download music before playing offline.')
    else if (tracks[0]) play(tracks, tracks[0])
  }
  async function favourite(track: Track) {
    await client.mutate('POST', 'favourites/toggle', { kind: track.youtubeVideoId ? 'yt_song' : 'song',
      itemId: track.youtubeVideoId || track.id, title: track.title, subtitle: track.artist, duration: track.duration,
      artwork: track.externalArtworkUrl ?? '', url: '' })
    await cache.invalidateQueries({ queryKey: [account.id, 'favourites'] })
  }
  async function refresh() {
    await cache.invalidateQueries({queryKey: [account.id], predicate: q => q.queryKey[1] !== 'cover'})
  }
  return {account, mode, prefix, page, detailId, action, setAction, search, setSearch, problem, setProblem, notice, setNotice,
    transfers, tracksQuery, foldersQuery, playlistsQuery, favQuery, playlistQuery, drivesQuery, ytStatus, youtube, videos, setVideos,
    favouriteTracks, favouriteIds, playlistFavourites, tracks, folders, playlists, player, current, currentTrack, recent, progress,
    play, playMix, watchlist, toggleWatchlist, fail, favourite, refresh }
}
export type Library = ReturnType<typeof useLibrary>

function LibraryApp({account, signOut}: {account: Account; signOut: () => void}) {
  const lib = useLibrary(account)
  const { mode, page, prefix, player, current, currentTrack, search, setSearch, transfers, drivesQuery, problem, notice, setNotice,
    setProblem, action, setAction, refresh } = lib
  const navigate = useNavigate()
  const location = useLocation()
  const main = useRef<HTMLElement>(null)
  const [menu, setMenu] = useState(false)
  const desktopSearch = useRef<HTMLInputElement>(null)
  useEffect(() => {
    if (page === 'search' && matchMedia('(min-width: 821px)').matches) desktopSearch.current?.focus()
  }, [page])
  useEffect(() => {
    main.current?.scrollTo(0,0)
    setMenu(false)
  }, [location.pathname, location.search])
  useEffect(() => {
    if (!isAndroid) return
    const listener = CapacitorApp.addListener('backButton', ({ canGoBack }) => {
      const dialog = document.querySelector('dialog[open]')
      if (dialog) dialog.dispatchEvent(new Event('cancel',{cancelable:true}))
      else if (canGoBack) navigate(-1)
      else if (page !== 'home') navigate(prefix + '/home', {replace: true})
      else void CapacitorApp.minimizeApp()
    })
    return () => { void listener.then(handle => handle.remove()) }
  }, [navigate, page, prefix])
  function links(pages: Page[]) {
    return pages.map(name => {
      const Icon = navIcons[name]
      return <NavLink key={name} to={prefix + '/' + name} onClick={() => setMenu(false)}><Icon aria-hidden="true"/><span>{navNames[name]}</span></NavLink>
    })
  }
  const music = mode === 'music'
  const extras: Page[] = music ? ['playlists','favourites','youtube'] : ['categories','watchlist']
  if (isAndroid) extras.push('downloads')
  const bar = !!current && page !== 'watching'
  const upload = <Link className="button secondary" to={prefix + '/upload'}><CloudUpload/>Upload</Link>
  const create = () => setAction({ op: 'createFolder' })
  return <div className={`app-shell${bar ? ' has-player' : ''}`}>
    <aside className="sidebar">
      <Link to={prefix+'/home'}><Brand /></Link>
      <nav aria-label="Main navigation"><small>Browse</small>{links(['home','search','library'])}
        <small>Your collection</small>{links(extras)}</nav>
      <div className="side-footer">{upload}{links(['settings'])}</div>
    </aside>
    <header className="app-topbar">
      <Link className="mobile-brand" to={prefix+'/home'}><Brand /></Link>
      <div className="segmented mode-switch" aria-label="Media mode">
        <Link to="/music/home" aria-current={music || undefined}><Music2/> Music</Link>
        <Link to="/movies/home" aria-current={!music || undefined}><Clapperboard/> Movies</Link>
      </div>
      <label className="search-box desktop-search"><Search/><input ref={desktopSearch} type="search" value={search}
        placeholder={music ? 'Search songs, artists and albums' : 'Search movies and categories'} aria-label="Search library"
        onFocus={() => { if (page !== 'search') navigate(prefix+'/search') }} onChange={e => setSearch(e.target.value)} /></label>
      <Link className="avatar" aria-label="Account settings" to={prefix+'/settings'}>{account.email[0]}</Link>
      <button className="icon-button mobile-menu" aria-label="More destinations" onClick={() => setMenu(true)}><Menu/></button>
    </header>
    <main ref={main} className="workspace"><div className="canvas" key={location.pathname}>
      {(lib.tracksQuery.isError || lib.tracksQuery.fetchStatus === 'paused') && lib.tracksQuery.data && <div className="inline-error">Showing your last synced library. <RetryButton retry={() => void refresh()}/></div>}
      {page === 'settings' ? <SettingsScreen account={account} mode={mode} signOut={signOut} refresh={refresh} transfers={transfers}
        youtube={lib.ytStatus.data} loading={drivesQuery.isPending} error={drivesQuery.isError} drives={drivesQuery.data ?? []}/>
      : page === 'upload' ? <Upload key={mode} mode={mode} accountId={account.id} transfers={transfers} folders={lib.folders} drives={drivesQuery.data ?? []} create={create}/>
      : <>{page === 'downloads' && <TransferList transfers={transfers}/>}<Browse lib={lib}/></>}
    </div></main>
    <nav className="bottom-dock" aria-label="Main navigation">{links(['home','search','library',music ? 'playlists' : 'categories','settings'])}</nav>
    {bar && <PlayerBar key={current.kind} accountId={account.id} track={currentTrack} onError={setProblem}
      liked={lib.favouriteIds.has(current.id)} toggleLike={() => { if (currentTrack) void lib.favourite(currentTrack).catch(lib.fail) }}/>}
    {(problem || player.error || notice) && <div className="toast" role="status">{problem || player.error || notice}
      {notice === 'Downloads queued' && <Link to={prefix+'/downloads'} onClick={() => setNotice('')}>View</Link>}
      {player.error && <RetryButton retry={() => void playback.control('toggle').catch(lib.fail)}/>}
      <button className="icon-button" aria-label="Dismiss" onClick={() => { setProblem(''); setNotice(''); if (player.error) void playback.control('stop') }}><X/></button></div>}
    {menu && <Modal title="Your collection" close={() => setMenu(false)}><nav className="menu">
      {links([...extras, 'upload','settings'])}<Link to={prefix+'/settings'}>{account.email}<ChevronRight/></Link></nav></Modal>}
    {action && <LibraryAction action={action} accountId={account.id} close={() => setAction(undefined)} refresh={refresh}
      done={(message, back) => { setAction(undefined); setNotice(message); if (back) navigate(back, {replace:true}) }}
      folders={lib.folders} playlists={lib.playlists} tracks={lib.tracks} transfers={transfers} liked={lib.favouriteIds} favourite={lib.favourite}/>}
  </div>
}

export function DefaultRoute() { return <Navigate to="/music/home" replace /> }
