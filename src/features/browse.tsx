import { ArrowLeft, ArrowUpDown, Bookmark, Check, ChevronLeft, ChevronRight, CloudUpload, Download, Ellipsis, ExternalLink, FolderPlus, Heart, ListPlus, ListChecks, Pencil, Play, Plus, Search, Shuffle, Trash2, X } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import type { Library } from '../app'
import { Artwork, MediaCards, RetryButton, StatePanel, TrackRows } from '../components/library'
import { Heading, Shelf, Tabs } from '../components/primitives'
import { formatDuration, formatTime, groupBy, inFolder, list, matches, movieInfo, parsePlaylist, parseTrack, type Playlist, type Track } from '../domain/media'
import { client, isAndroid } from '../platform/client'
import { playback } from '../platform/playback'

const enc = encodeURIComponent
function count(n: number, noun = 'track') { return n.toLocaleString() + ' ' + noun + (n === 1 ? '' : 's') }
function details(p: Playlist) { return [count(p.trackCount), formatDuration(p.totalDuration)].filter(Boolean).join(' · ') }

function Playlists({lib, items, compact=false}: { lib: Library; items: Playlist[]; compact?: boolean }) {
  return <div className={'playlist-grid' + (compact ? ' compact' : '')}>{items.map(p => <Link className="playlist-card" key={p.id} to={'/music/playlists/' + enc(p.id)}>
    <Artwork accountId={lib.account.id} track={lib.tracks.find(track => track.id === p.coverTrackIds[0])} url={p.coverUrls[0]} seed={p.name}/>
    <span className="grow"><strong>{p.name}</strong><small>{details(p)}</small></span><ChevronRight/>
  </Link>)}</div>
}

function MusicHome({lib}: {lib: Library}) {
  const { tracks, playlists, playMix, prefix, play, account, recent } = lib
  const played = recent.map(item => tracks.find(t => t.id === item.id)).filter((item): item is Track => !!item)
  const cloud = tracks.filter(t => !t.youtubeVideoId)
  const liked = tracks.filter(t => t.youtubeVideoId)
  const artists = new Set([...played,...lib.favouriteTracks].map(t => t.artist).filter(artist => artist !== 'Unknown Artist'))
  const suggestions = tracks.filter(t => artists.has(t.artist) && !lib.favouriteIds.has(t.id) && !played.includes(t))
  const create = <button className="link" onClick={() => lib.setAction({op:'createPlaylist'})}><Plus/>New playlist</button>
  return <>
    <section className="hero music-hero">
      <div className="hero-content">
        <h1>Music Home</h1>
        <p>{tracks.length ? [count(tracks.length), count(playlists.length, 'playlist')].join('  ·  ') : 'Start your collection with a song.'}</p>
        <div className="actions">{!!tracks.length && <button className="button primary" onClick={playMix}><Shuffle/>Play mix</button>}
          <Link className="button glass" to={prefix+'/upload'}><CloudUpload/>Upload</Link></div>
      </div>
    </section>
    {cloud.length > 0 && <Shelf title="Recently added" to="/music/library">
      <MediaCards accountId={account.id} items={cloud.slice(0,12)} onPlay={play} layout="rail"/></Shelf>}
    <Shelf title="Your playlists" to={playlists.length > 4 ? '/music/playlists' : undefined} action={create}>
      {playlists.length ? <Playlists lib={lib} compact items={playlists.slice(0,4)}/> :
        <StatePanel title="No playlists yet" description="Create a playlist to group songs from your library."/>}
    </Shelf>
    {!!played.length && <Shelf title="Recently played" to="/music/history">
      <MediaCards accountId={account.id} items={played.slice(0,12)} onPlay={play} layout="rail"/></Shelf>}
    {!!suggestions.length && <Shelf title="More from artists you play" to="/music/library?tab=Artists">
      <MediaCards accountId={account.id} items={suggestions.slice(0,12)} onPlay={play} layout="rail"/></Shelf>}
    {!!liked.length && <Shelf title="YouTube Music" to="/music/youtube">
      <MediaCards accountId={account.id} items={liked.slice(0,12)} onPlay={play} layout="rail"/></Shelf>}
    {lib.favouriteTracks.length > 0 && <Shelf title="Favourites" to="/music/favourites">
      <MediaCards accountId={account.id} items={lib.favouriteTracks.slice(0,12)} onPlay={play} layout="rail"/></Shelf>}
  </>
}

function Watchlist({lib, items}: {lib: Library; items: Track[]}) {
  if (!items.length) return <StatePanel title="No saved movies yet" action={<Link className="button secondary" to="/movies/library">Browse movies</Link>}/>
  return <div className="watchlist">{items.map(movie => {
    const position = lib.progress[movie.id] || 0
    const remaining = Math.max(0,movie.duration - position)
    const start = () => lib.play(items,movie)
    return <article key={movie.id}>
      <button className="watch-poster" aria-label={'Play ' + movie.title} onClick={start}>
        <Artwork accountId={lib.account.id} track={movie}/>
        {position > 0 && movie.duration > 0 && <span className="card-progress"><i style={{width:Math.min(100,position/movie.duration*100)+'%'}}/></span>}
      </button>
      <div className="watch-info"><h2>{movie.title}</h2>
        <small>{[lib.folders.find(f => f.id === movie.folderId)?.name, movieInfo(movie)].filter(Boolean).join(' · ')}</small>
        {position > 0 && <p>{formatTime(position)} played {remaining > 0 && ' · ' + formatDuration(remaining) + ' left'}</p>}
        <div className="actions"><button className="button primary" onClick={start}><Play fill="currentColor"/>{position ? 'Resume' : 'Play'}</button>
        <button className="icon-button" aria-label={'Remove from watchlist · ' + movie.title} title="Remove from watchlist"
          onClick={() => lib.toggleWatchlist(movie.id)}><Bookmark fill="currentColor"/></button></div>
      </div>
    </article>
  })}</div>
}

function MoviesHome({lib}: {lib: Library}) {
  const {tracks, progress, account, play, toggleWatchlist, watchlist, folders} = lib
  const [featured, setFeatured] = useState(0)
  const films = tracks.slice(0,5)
  const movie = films[featured] || tracks[0]
  const started = tracks.filter(t => progress[t.id] > 0)
  const marked = movie && watchlist.includes(movie.id)
  const common = {accountId:account.id, onPlay:play, progress, watchlist, toggle:toggleWatchlist}
  return <>
    {movie ? <section className="hero movie-hero">
      <Artwork track={movie} accountId={account.id} />
      <div className="hero-content">
        <small className="eyebrow">Featured movie</small><h1>{movie.title}</h1>
        <p>{[folders.find(f => f.id === movie.folderId)?.name, movieInfo(movie)].filter(Boolean).join('  ·  ')}</p>
        <div className="actions">
          <button className="button primary" onClick={() => play(tracks, movie)}><Play fill="currentColor"/>{progress[movie.id] ? 'Resume' : 'Play'}</button>
          <button className="button glass" aria-pressed={marked} onClick={() => toggleWatchlist(movie.id)}>{marked ? <Check/> : <Plus/>}{marked ? 'Saved' : 'Watchlist'}</button>
        </div>
      </div>
      {films.length > 1 && <div className="hero-nav">
        <button className="icon-button glass" aria-label="Previous movie" onClick={() => setFeatured((featured+films.length-1)%films.length)}><ChevronLeft/></button>
        <button className="icon-button glass" aria-label="Next movie" onClick={() => setFeatured((featured+1)%films.length)}><ChevronRight/></button>
      </div>}
    </section> : <StatePanel title="Your movie library is empty" action={<Link className="button primary" to="/movies/settings">Manage Google Drive</Link>}/>}
    {!!started.length && <Shelf title="Continue watching" to="/movies/library?tab=Continue"><MediaCards {...common} items={started} layout="resume"/></Shelf>}
    {!!folders.length && <Shelf title="Categories" to="/movies/categories"><div className="chips">{folders.filter(f => !f.parentId).slice(0,10).map(f =>
      <Link className="button secondary" key={f.id} to={'/movies/library/'+enc(f.id)}>{f.name}</Link>)}</div></Shelf>}
    {!!tracks.length && <Shelf title="New arrivals" to="/movies/library"><MediaCards {...common} items={tracks.slice(0,12)} layout="rail"/></Shelf>}
  </>
}

export function Browse({lib}: {lib: Library}) {
  const {page, mode, detailId, account, tracks, folders, playlists, playlistQuery, transfers, search, setSearch, prefix, setAction,
    play, progress, watchlist, toggleWatchlist, favouriteIds, fail, current, player, tracksQuery } = lib
  const [params, setParams] = useSearchParams()
  const navigate = useNavigate()
  const [sort, setSort] = useState('Recently added')
  const [source, setSource] = useState('All')
  const [selected, select] = useState<Set<string>>()
  const music = mode === 'music'
  const tab = params.get('tab') || (music ? 'Songs' : 'All')
  const changeTab = (tab: string) => { select(undefined); setSource('All'); setParams({tab}, {replace:true}) }
  const saved = tracks.filter(t => watchlist.includes(t.id))
  const playlist = playlistQuery.data ? parsePlaylist(playlistQuery.data) : playlists.find(p => p.id === detailId)
  const songs = list(playlistQuery.data?.tracks).map(parseTrack).filter(t => t.id)
  const folder = folders.find(f => f.id === detailId)
  const group = params.get('name')
  const offline = transfers.ids
  const create = <button className="button primary" onClick={() => setAction({op:'createPlaylist'})}><Plus/>New playlist</button>
  const upload = <Link className="button secondary" to={prefix+'/upload'}><CloudUpload/>Upload</Link>
  const pick = (t: Track) => { const next = new Set(selected); if (!next.delete(t.id)) next.add(t.id); select(next) }
  const more = (track: Track) => <button className="icon-button more" aria-label={'Options for ' + track.title}
    onClick={() => setAction({op:'options',items:[track], ...(page === 'playlists' && detailId ? {playlist, songs} : {})})}><Ellipsis/></button>
  function rows(items: Track[], empty = 'No media here yet') {
    if (!items.length) return <StatePanel title={empty} action={page === 'search' && search ? <button className="link" onClick={() => setSearch('')}>Clear search</button> : undefined}/>
    return music ? <TrackRows accountId={account.id} tracks={items} currentId={current?.id} onPlay={play} offline={offline} favourites={favouriteIds}
      selected={selected} onSelect={selected ? pick : undefined}
      onFavourite={lib.favQuery.isSuccess && !selected ? t => void lib.favourite(t).catch(fail) : undefined} action={selected ? undefined : more}/>
    : <MediaCards accountId={account.id} items={items} onPlay={play} progress={progress} watchlist={watchlist} toggle={toggleWatchlist} more={isAndroid ? more : undefined}/>
  }
  function folderCards(parent?: string, query?: string) {
    const children = folders.filter(f => query ? f.name.toLowerCase().includes(query.toLowerCase()) : parent
      ? f.parentId === parent : !f.parentId || !folders.some(p => p.id === f.parentId))
    if (!children.length) return null
    return <div className="folder-grid">{children.map(f => <Link className="folder-card" key={f.id} to={prefix + '/library/' + enc(f.id)}>
      <Artwork seed={f.name} video={!music} url={f.imageUrl} accountId={account.id} track={tracks.find(t => t.folderId === f.id && t.hasCover)} />
      <div><strong>{f.name}</strong><small>{count(f.trackCount, music ? 'track' : 'film')}</small></div>
    </Link>)}</div>
  }
  function download(items: Track[]) {
    const available = items.filter(t => !t.youtubeVideoId && !offline.has(t.id))
    return isAndroid && items.some(t => !t.youtubeVideoId) && <button className="button secondary" disabled={!available.length} onClick={() => {
      transfers.save(available); lib.setNotice('Downloads queued')
    }}><Download/>{available.length ? 'Keep offline' : 'Downloaded'}</button>
  }
  function playAll(items: Track[]) {
    const first = items.find(item => isAndroid ? navigator.onLine || offline.has(item.id) : !item.youtubeVideoId)
    return first && <button className="button primary" onClick={() => play(items, first)}><Play fill="currentColor"/>Play all</button>
  }
  if (page === 'watching') return <>
    <button className="link" onClick={() => { void playback.control('stop').catch(fail); navigate(-1) }}><ArrowLeft/>Back</button>
    {current?.kind === 'video' ? <>
      <div ref={playback.mountVideo} className="video-stage" />
      <Heading title={current.title} meta={lib.currentTrack && movieInfo(lib.currentTrack)}>
        <button className="button secondary" aria-pressed={watchlist.includes(current.id)} onClick={() => toggleWatchlist(current.id)}>
          <Bookmark/>{watchlist.includes(current.id) ? 'Remove from watchlist' : 'Add to watchlist'}</button></Heading>
      <p>{formatTime(player.position)} of {formatTime(player.duration)} · {formatDuration(player.duration - player.position) || '0m'} left</p>
    </> : <Link to="/movies/library">Browse movies</Link>}
  </>
  if (tracksQuery.isPending && tracksQuery.fetchStatus === 'paused') return <StatePanel title="You’re offline" description="Connect once to load your library."/>
  if (tracksQuery.isPending) return <StatePanel title="Loading library" busy/>
  if (tracksQuery.isError && !tracksQuery.data) return <StatePanel title="Couldn’t load your library" description={tracksQuery.error.message} action={<RetryButton retry={() => void lib.refresh()}/>}/>
  if (page === 'home') return music ? <MusicHome lib={lib}/> : <MoviesHome lib={lib}/>
  if (page === 'downloads') return <><Heading title="Downloads" meta="Available on this device"/>{rows(tracks.filter(t => offline.has(t.id)), 'No downloads yet')}</>
  if (page === 'history') return <><Heading title="Recently played"/>{rows(lib.recent.filter(t => tracks.some(item => item.id === t.id)))}</>
  if (page === 'watchlist') return <><Heading title="Watchlist" meta={count(saved.length,'saved movie')}/><Watchlist lib={lib} items={saved}/></>
  if (page === 'categories') return <><Heading title="Categories">{upload}</Heading>{folderCards() ?? <StatePanel title="No categories yet" action={<Link to="/movies/settings">Choose Drive folders</Link>}/>}</>
  if (page === 'playlists' && detailId) {
    if (playlistQuery.fetchStatus === 'paused' && !playlistQuery.data) return <StatePanel title="This playlist hasn’t been synced yet" action={<Link to="/music/downloads">View downloads</Link>}/>
    if (playlistQuery.isPending) return <StatePanel title="Loading playlist" busy/>
    if (!playlist || (playlistQuery.isError && !playlistQuery.data)) return <StatePanel title="Couldn’t load playlist" action={<RetryButton retry={() => void playlistQuery.refetch()}/>}/>
    const liked = lib.playlistFavourites.has(detailId)
    return <>
      <Link className="back" to="/music/playlists"><ArrowLeft/>Playlists</Link>
      <section className="collection">
        <Artwork accountId={account.id} track={songs[0]} seed={playlist.name} url={playlist.coverUrls[0]}/>
        <div><small className="eyebrow">Playlist</small><h1>{playlist.name}</h1><p>{details(playlist)}</p>
          {playlist.description && <p>{playlist.description}</p>}
          <div className="actions">{playAll(songs)}
            <button className="button secondary" onClick={() => setAction({op:'add', playlist, songs})}><ListPlus/>Add songs</button>
            {download(songs)}
            <button aria-pressed={liked} className="icon-button favourite" aria-label="Favourite playlist" onClick={() =>
              void client.mutate('POST','favourites/toggle',{kind:'playlist',itemId:detailId,title:playlist.name,subtitle:'',artwork:'',duration:0,url:''}).then(lib.refresh).catch(fail)}><Heart/></button>
            <button className="icon-button" aria-label="Rename playlist" onClick={() => setAction({op:'edit',playlist})}><Pencil/></button>
            <button className="icon-button" aria-label="Delete playlist" onClick={() => setAction({op:'delete',playlist})}><Trash2/></button>
          </div></div>
      </section>{rows(songs,'Add songs to get started')}
    </>
  }
  if (page === 'playlists') return <><Heading title="Playlists" meta={count(playlists.length,'saved playlist')}>{create}</Heading>
    {lib.playlistsQuery.isPending ? <StatePanel title="Loading playlists" busy/> : lib.playlistsQuery.isError && !lib.playlistsQuery.data ? <RetryButton retry={() => void lib.refresh()}/>
      : playlists.length ? <Playlists lib={lib} items={playlists}/> : <StatePanel title="No playlists yet"/>}</>
  if (page === 'favourites') {
    const savedLists = playlists.filter(p => lib.playlistFavourites.has(p.id))
    return <><Heading title="Favourites">{playAll(lib.favouriteTracks)}</Heading>
      {!!savedLists.length && <Shelf title="Saved playlists"><Playlists lib={lib} items={savedLists} compact/></Shelf>}
      {lib.favQuery.isPending ? <StatePanel title="Loading favourites" busy/> : lib.favQuery.isError && !lib.favQuery.data ? <RetryButton retry={() => void lib.refresh()}/>
        : rows(lib.favouriteTracks, 'No favourite songs yet')}</>
  }
  if (page === 'search') {
    const query = search.trim()
    const library = tracks.filter(t => matches(t,query) && !t.youtubeVideoId)
    const playlistsFound = music && query ? playlists.filter(p => p.name.toLowerCase().includes(query.toLowerCase())) : []
    const matchesYt = tracks.filter(t => t.youtubeVideoId && matches(t,query))
    const yt = isAndroid && query && lib.youtube.data?.length ? lib.youtube.data : matchesYt
    const scope = params.get('scope') || 'All'
    return <>
      <label className="search-box mobile-search"><Search/><input type="search" autoFocus={matchMedia('(max-width: 820px)').matches} aria-label="Search library"
        placeholder={music ? 'Search songs, artists and albums' : 'Search movies'} value={search} onChange={e => setSearch(e.target.value)}/></label>
      <Heading title={query ? 'Results for “' + query + '”' : 'Search'} meta={query ? count(library.length,'library result') : undefined}/>
      {music && <Tabs items={['All','Library','YouTube']} active={scope} select={scope => setParams({scope},{replace:true})}/>}
      {scope !== 'YouTube' && <>
        {query && folderCards('',query)}
        {!!playlistsFound.length && <Playlists lib={lib} items={playlistsFound} compact/>}
        <Shelf title={query ? 'In your library' : 'Recently added'}>{rows(query ? library : library.slice(0,6), 'No matching media')}</Shelf></>}
      {music && scope !== 'Library' && <Shelf title="YouTube Music" action={isAndroid && query && <button className="link" onClick={() => lib.setVideos(!lib.videos)}>{lib.videos ? 'Search songs' : 'Search videos'}</button>}>
        {lib.youtube.isFetching ? <StatePanel busy title="Searching YouTube"/> : !!yt.length && rows(yt)}
        {lib.youtube.isError && <p className="inline-error">YouTube search is unavailable right now.</p>}
        <a className="button secondary" href={'https://music.youtube.com/search?q=' + enc(query)} target="_blank" rel="noreferrer">Search on YouTube Music <ExternalLink/></a>
      </Shelf>}
    </>
  }
  const active = page === 'youtube' ? 'YouTube' : tab
  const ytOnly = active === 'YouTube' || source === 'YouTube'
  const subset = folder ? inFolder(folder, folders, tracks) : active === 'Watchlist' ? saved : active === 'Continue' ? tracks.filter(t => progress[t.id]) : tracks
  const filtered = subset.filter(t => active === 'Downloaded' || source === 'Downloaded' ? offline.has(t.id)
    : ytOnly ? t.youtubeVideoId : source === 'Cloud' ? !t.youtubeVideoId : true)
  const sorted = sort === 'A–Z' ? filtered.sort((a,b) => a.title.localeCompare(b.title)) : sort === 'Duration' ? filtered.sort((a,b) => b.duration - a.duration) : filtered
  const field = active === 'Artists' ? 'artist' : 'album'
  const grouping = !folder && ['Artists','Albums'].includes(active)
  const groups = grouping ? groupBy(sorted, field) : []
  const items = grouping && group ? groups.find(([key]) => key === group)?.[1] ?? [] : sorted
  const listing = !grouping || !!group
  const foldersOnly = !folder && active === 'Folders'
  const newFolder = <button className="button secondary" onClick={() => setAction({op:'createFolder',parentId:folder?.id})}><FolderPlus/>New folder</button>
  if (detailId && !folder) return <StatePanel title={lib.foldersQuery.isPending ? 'Loading folder' : 'Folder unavailable'} busy={lib.foldersQuery.isPending} action={<Link to={prefix+'/library'}>Back to library</Link>}/>
  return <>
    <Heading title={folder?.name || group || (page === 'youtube' ? 'YouTube Music' : music ? 'Music Library' : 'Movies Library')}
      meta={folder?.description || count(items.length, music ? 'track' : 'film')}
      back={folder ? [prefix+'/library'+(folder.parentId ? '/'+enc(folder.parentId) : music ? '?tab=Folders' : ''),music ? 'Folders' : 'Categories']
        : group ? ['/music/library?tab='+active,active] : undefined}>
      {music && !foldersOnly && listing && playAll(items)}
      {music && (foldersOnly || folder) && newFolder}
      {music && folder && <><button className="icon-button" aria-label="Edit folder" onClick={() => setAction({op:'edit',folder})}><Pencil/></button>
        <button className="icon-button" aria-label="Delete folder" onClick={() => setAction({op:'delete',folder})}><Trash2/></button></>}
      {!music && upload}
      {(folder || group) && download(items)}
    </Heading>
    {!folder && !group && page !== 'youtube' && <Tabs items={music ? ['Songs','Folders','Artists','Albums','YouTube']
      : ['All','Watchlist','Continue',...(isAndroid ? ['Downloaded'] : [])]} active={tab} select={changeTab}/>}
    {folder && folderCards(detailId)}
    {foldersOnly ? folderCards() ?? <StatePanel title="No folders yet"/> : <>
      <div className="toolbar">
        {music && active !== 'YouTube' && <label>Source<select aria-label="Source" value={source} onChange={e => {setSource(e.target.value); select(undefined)}}>
          {['All','Cloud','YouTube',...(isAndroid ? ['Downloaded'] : [])].map(s => <option key={s}>{s}</option>)}</select></label>}
        {active === 'YouTube' && <Link className="link" to="/music/search?scope=YouTube"><Search/>Search YouTube</Link>}
        {listing && <label><ArrowUpDown/><select value={sort} aria-label="Sort library" onChange={e => setSort(e.target.value)}>
          {['Recently added','A–Z','Duration'].map(s => <option key={s}>{s}</option>)}</select></label>}
        {music && listing && !!items.length && <button className="icon-button" aria-label={selected ? 'Cancel selection' : 'Select songs'} onClick={() => select(selected ? undefined : new Set())}>{selected ? <X/> : <ListChecks/>}</button>}
      </div>
      {selected && <div className="selection"><button className="link" onClick={() => select(selected.size === items.length ? new Set() : new Set(items.map(t => t.id)))}>{selected.size === items.length ? 'Clear' : 'Select all'}</button>
        <button className="button primary" disabled={!selected.size} onClick={() => { setAction({op:'options', items:items.filter(t => selected.has(t.id))}); select(undefined) }}>{selected.size} selected <Ellipsis/></button></div>}
      {active === 'Watchlist' ? <Watchlist lib={lib} items={items}/> : listing ? rows(items,ytOnly ? 'No saved YouTube songs' : 'No media here yet')
        : <div className={'playlist-grid ' + field}>{groups.map(([name, entries]) => <Link className="playlist-card" key={name}
          to={'/music/library?tab='+active+'&name='+enc(name)}><Artwork accountId={account.id} track={entries[0]}/>
          <span className="grow"><strong>{name}</strong><small>{count(entries.length)}</small></span></Link>)}</div>}
    </>}
  </>
}
