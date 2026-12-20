import { ArrowDown, ArrowUp, Check, Copy, Download, FolderInput, Heart, ListEnd, ListMinus, ListPlus, ListStart, Pencil, Plus, Trash2 } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { Artwork } from '../components/library'
import { Modal } from '../components/primitives'
import { matches, parsePlaylist, parseTrack, type Track, type Folder, type Playlist } from '../domain/media'
import { client, isAndroid, native } from '../platform/client'
import { playback } from '../platform/playback'
import type { Transfers } from './transfers'

type Operation = 'options' | 'edit' | 'delete' | 'playlist' | 'add' | 'move' | 'copy' | 'createFolder' | 'createPlaylist' | 'remove'
export type Action = { op: Operation; items?: Track[]; playlist?: Playlist; songs?: Track[]; folder?: Folder; parentId?: string }
const enc = encodeURIComponent

async function addSongs(id: string, tracks: Track[]) {
  const trackIds = tracks.filter(t => !t.youtubeVideoId).map(t => t.id)
  const items = tracks.filter(t => t.youtubeVideoId).map(t => ({
    videoId: t.youtubeVideoId, title: t.title, artist: t.artist, thumbnail: t.externalArtworkUrl ?? '', duration: t.duration,
  }))
  if (trackIds.length) await client.mutate('POST', `playlists/${enc(id)}/tracks`, { trackIds })
  if (items.length) await client.mutate('POST', `playlists/${enc(id)}/youtube`, { items })
}

export function LibraryAction({ action, accountId, close, refresh, done, playlists, tracks, folders, transfers, liked, favourite }: {
  action: Action; accountId: string; close: () => void; refresh: () => Promise<void>; done: (message: string, back?: string) => void
  playlists: Playlist[]; tracks: Track[]; folders: Folder[]; transfers: Transfers; liked: Set<string>; favourite: (track: Track) => Promise<void>
}) {
  const { playlist, folder, items = [], parentId, songs } = action
  const [op, change] = useState(action.op)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [selected, setSelected] = useState(new Map<string, Track>())
  const [filter, setFilter] = useState('')
  const [online, setOnline] = useState<Track[]>()
  const track = items[0]
  const single = items.length === 1
  const editingTrack = op === 'edit' && !!track
  async function searchYoutube() {
    setBusy(true); setError('')
    try {
      const response = await native.searchYoutube({query:filter.trim(), videos:false})
      setOnline(response.tracks.map(parseTrack))
    } catch { setError('Could not search YouTube. Try again.') }
    finally { setBusy(false) }
  }
  const audio = track?.kind === 'audio'
  const server = items.every(t => !t.youtubeVideoId)
  const inPlaylist = playlist && songs && single
  const index = songs?.findIndex(t => t.id === track?.id) ?? -1
  const name = items.length ? single ? track.title : items.length + ' selected' : playlist?.name ?? folder?.name ?? ''
  const kind = track ? audio ? 'song' : 'movie' : folder ? 'folder' : 'playlist'
  const target = folder ? 'folders' : 'playlists'
  const path = target + '/' + enc((folder ?? playlist)?.id ?? '')
  const title = {
    options: name, edit: 'Edit ' + kind, createFolder: 'New folder', createPlaylist: 'New playlist',
    add: 'Add songs', playlist: 'Add to playlist', delete: 'Delete ' + (items.length > 1 ? 'selection' : kind) + '?',
    move: 'Move to folder', copy: 'Copy to folder', remove: 'Remove from playlist?',
  }[op]

  async function run(work: () => Promise<unknown>, message: string, back?: string, reload = true) {
    if (busy) return
    setBusy(true); setError('')
    try {
      await work()
      if (reload) await refresh()
      done(message, back)
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : 'Action failed. Try again.')
      if (reload) await refresh()
    } finally { setBusy(false) }
  }

  function reorder(step: number) {
    const trackIds = songs!.map(t => t.id)
    trackIds.splice(index + step, 0, ...trackIds.splice(index, 1))
    void run(() => client.mutate('PATCH', path + '/order', { trackIds }), 'Playlist reordered')
  }

  async function batch(destination = '') {
    const errors: string[] = []
    for (const item of items) {
      try {
        const path = 'tracks/' + enc(item.id)
        if (op === 'delete') await client.mutate('DELETE', path)
        else await client.mutate(op === 'move' ? 'PATCH' : 'POST', path + '/' + op, { targetFolderId: destination })
      } catch { errors.push(item.title) }
    }
    if (errors.length) throw new Error(`Failed for ${errors.length} of ${items.length} items. ${errors.slice(0,3).join(', ')}`)
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    const field = (key: string) => String(data.get(key) ?? '').trim()
    const name = field('name')
    const description = field('description')
    if (op === 'add') return run(() => addSongs(playlist!.id, [...selected.values()]), 'Added to playlist')
    if (op === 'delete') return run(() => track ? batch() : client.mutate('DELETE', path), 'Deleted',
      track ? undefined : folder ? '/music/library?tab=Folders' : '/music/playlists')
    if (op === 'remove') return run(() => client.mutate('DELETE', path + (track.youtubeVideoId
      ? '/youtube/' + enc(track.youtubeVideoId) : '/tracks/' + enc(track.id))), 'Removed from playlist')
    if (!name) return setError('Enter a name.')
    if (op === 'createPlaylist') return run(async () => {
      const created = parsePlaylist(await client.mutate('POST', 'playlists', {name, description}))
      if (!items.length) return
      try {
        if (!created.id) throw new Error()
        await addSongs(created.id, items)
      } catch {
        change('playlist')
        throw new Error('Playlist created. Choose it below to retry adding the songs.')
      }
    }, 'Playlist created')
    if (op === 'createFolder') return run(() => client.mutate('POST', 'folders', {name, description, titleFont: 'default', parentId}), 'Folder created')
    return run(() => track ? client.mutate('PATCH', 'tracks/' + enc(track.id), {title: name, artist: field('artist'), album: field('album')})
      : client.mutate('PATCH', path, folder ? { name, description, titleFont: folder.titleFont } : { name }), 'Changes saved')
  }
  const existing = new Set(songs?.map(t => t.id))
  const results = op === 'add' ? (online ?? tracks).filter(t => !existing.has(t.id) && (online || matches(t, filter))) : []
  const choices = op === 'playlist' ? playlists : folders.filter(f => f.id !== (single ? track.folderId : undefined))
  const confirm = op === 'delete' || op === 'remove'
  return <Modal title={title} close={() => { if (!busy) close() }}>
    {error && <p className="inline-error" role="alert">{error}</p>}
    <fieldset disabled={busy}>
    {op === 'options' ? <div className="menu">
      {single && <div className="setting"><Artwork accountId={accountId} track={track}/><p>{audio ? track.artist : track.mimeType}</p></div>}
      {inPlaylist && <>
        <button disabled={index <= 0} onClick={() => reorder(-1)}><ArrowUp/>Move up</button>
        <button disabled={index === songs.length - 1} onClick={() => reorder(1)}><ArrowDown/>Move down</button>
        <button onClick={() => change('remove')}><ListMinus/>Remove from playlist</button></>}
      {audio && single && <button onClick={() => run(() => favourite(track), 'Favourites updated', undefined, false)}><Heart/>{liked.has(track.id) ? 'Remove from favourites' : 'Add to favourites'}</button>}
      {audio && (server || isAndroid) && <>
        <button onClick={() => run(() => playback.enqueue(items, true), 'Playing next', undefined, false)}><ListStart/>Play next</button>
        <button onClick={() => run(() => playback.enqueue(items, false), 'Added to queue', undefined, false)}><ListEnd/>Add to queue</button></>}
      {audio && <button onClick={() => change('playlist')}><ListPlus/>Add to playlist</button>}
      {isAndroid && server && track && (single && transfers.ids.has(track.id)
        ? <button onClick={() => run(() => transfers.remove(track.id), 'Removed from device', undefined, false)}><Trash2/>Remove download</button>
        : <button onClick={() => { transfers.save(items); done('Downloads queued') }}><Download/>Keep offline</button>)}
      {audio && server && <>
        {single && <button onClick={() => change('edit')}><Pencil/>Edit details</button>}
        <button onClick={() => change('move')}><FolderInput/>Move to folder</button>
        <button onClick={() => change('copy')}><Copy/>Copy to folder</button>
        <button className="danger" onClick={() => change('delete')}><Trash2/>Delete from library</button></>}
    </div> : op === 'playlist' || op === 'move' || op === 'copy' ? <div className="menu">
      {op === 'playlist' && <button className="link" onClick={() => change('createPlaylist')}><ListPlus/>New playlist</button>}
      {choices.map(choice => <button key={choice.id} onClick={() => run(() => op === 'playlist' ? addSongs(choice.id, items) : batch(choice.id),
        op === 'playlist' ? 'Added to playlist' : op === 'move' ? 'Moved' : 'Copied')}>
        <Plus/>{choice.name}</button>)}
      {!choices.length && op !== 'playlist' && <p>Create another folder in Library first.</p>}
    </div> : <form onSubmit={submit}>
      {confirm ? <p>{op === 'remove' ? `Remove “${name}” from ${playlist?.name}? Your library will keep the song.` :
        `“${name}” will be permanently deleted${folder ? ' along with its contents' : ''}. This cannot be undone.`}</p>
      : op === 'add' ? <><input type="search" placeholder="Search your music" value={filter} onChange={e => { setFilter(e.target.value); setOnline(undefined) }}/>
        {isAndroid && filter.trim() && <button className="link" type="button" onClick={() => online ? setOnline(undefined) : void searchYoutube()}>
          {online ? 'Show library songs' : 'Search YouTube Music'}</button>}
        <div className="menu choices">{results.map(item => <button type="button" key={item.id} aria-pressed={selected.has(item.id)}
          onClick={() => { const next = new Map(selected); if (!next.delete(item.id)) next.set(item.id,item); setSelected(next) }}>
          <Artwork track={item} accountId={accountId}/><span className="grow"><strong>{item.title}</strong><small>{item.artist}</small></span>{selected.has(item.id) && <Check/>}
        </button>)}{!results.length && <p>No other matching songs.</p>}</div></>
      : <><label>{editingTrack ? 'Title' : 'Name'}<input name="name" defaultValue={op === 'edit' ? name : ''} required maxLength={180}/></label>
        {editingTrack ? <><label>Artist<input name="artist" defaultValue={track.artist}/></label><label>Album<input name="album" defaultValue={track.album}/></label></>
          : (!playlist || op === 'createPlaylist') && <label>Description<input name="description" placeholder="Optional" defaultValue={folder?.description}/></label>}</>}
      <div className="actions"><button type="button" className="button secondary" onClick={close}>Cancel</button>
        <button type="submit" className={confirm ? 'button destructive' : 'button primary'} disabled={op === 'add' && !selected.size}>
          {busy ? 'Saving…' : op === 'delete' ? 'Delete' : op === 'remove' ? 'Remove' : op === 'add' ? 'Add ' + selected.size : op.startsWith('create') ? 'Create' : 'Save'}</button></div>
    </form>}
    </fieldset>
  </Modal>
}
