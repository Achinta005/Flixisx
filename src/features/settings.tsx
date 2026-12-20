import { useQuery } from '@tanstack/react-query'
import { ArrowLeft, ChevronRight, Cloud, Download, Folder, FolderOpen, LogOut, Plus, RefreshCw, Unlink, Youtube } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import type { Transfers } from './transfers'
import { Heading, Modal } from '../components/primitives'
import { RetryButton } from '../components/library'
import { bytes, list, parseRoot, text, type Drive, type Mode } from '../domain/media'
import { client, isAndroid, native, type Account } from '../platform/client'

export function SettingsScreen({ account, drives, mode, youtube, refresh, signOut, transfers, loading, error }: {
  account: Account; drives: Drive[]; mode: Mode; youtube?: Record<string, unknown>
  refresh: () => Promise<void>; signOut: () => void; transfers: Transfers; loading: boolean; error: boolean
}) {
  const [manage, setManage] = useState<Drive>()
  const [unlink, setUnlink] = useState<{path: string; name: string}>()
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [wifi, setWifi] = useState<boolean>()
  async function toggleWifi(enabled: boolean) {
    setWifi(enabled)
    try { await transfers.setWifiOnly(enabled) }
    catch (error) { setMessage(error instanceof Error ? error.message : 'Could not change download settings.') }
    finally { setWifi(undefined) }
  }
  const yt = youtube?.connected
  async function run(work: () => Promise<unknown>, success: string) {
    setBusy(true); setMessage('')
    try { await work(); await refresh(); setMessage(success) }
    catch (error) { setMessage(error instanceof Error ? error.message : 'Connection failed.') }
    finally { setBusy(false) }
  }
  const link = (provider: 'drive' | 'youtube') => run(() => native.linkGoogle({provider}), 'Account linked.')
  return <><Heading title="Settings" />
    <div className="split"><div className="stack">
      <section className="panel"><h2>Account</h2><div className="setting">
        <span className="avatar">{account.email[0]}</span><span className="grow"><strong>{account.email.split('@')[0]}</strong><small>{account.email}</small></span>
        <button className="link" onClick={signOut} disabled={busy}><LogOut/>Sign out</button></div>
      </section>
      <section className="panel"><div className="setting"><Youtube/><div className="grow"><strong>YouTube Music</strong>
        <small>{yt ? text(youtube?.email) || text(youtube?.name, 'Connected') : youtube ? 'Not linked' : 'Status unavailable'}</small></div>
        {yt ? <button className="link" disabled={busy} onClick={() => setUnlink({path:'youtube/link', name:'YouTube Music'})}>Disconnect</button>
          : isAndroid && <button className="link" disabled={busy} onClick={() => link('youtube')}>Connect</button>}</div>
        <Link className="setting" to="/music/favourites">Favourites<ChevronRight/></Link>
        <Link className="setting" to="/movies/watchlist">Watchlist<ChevronRight/></Link>
        {isAndroid && <Link className="setting" to={`/${mode}/downloads`}><Download/>Downloads · {transfers.ids.size}<ChevronRight/></Link>}
      </section>
      {isAndroid && <section className="panel"><h2>Offline storage</h2>
        <label className="setting"><span className="grow"><strong>Wi-Fi only</strong>
          <small>Pause downloads when Wi-Fi disconnects. Retry when connected.</small></span>
          <input type="checkbox" disabled={wifi !== undefined} checked={wifi ?? transfers.wifiOnly} onChange={e => void toggleWifi(e.target.checked)}/>
        </label></section>}
    </div>
    <section className="panel"><div className="section-heading"><h2>Google Drive</h2><small>{drives.length} linked</small></div>
      {loading ? <p>Loading connections…</p> : error ? <RetryButton retry={() => void refresh()}/> : !drives.length && <p>No drives connected.</p>}
      {drives.map(d => {
        const path = 'drive/connections/' + encodeURIComponent(d.id)
        return <div className="drive" key={d.id}><div className="setting"><Cloud/><div className="grow"><strong>{d.name}</strong>
          <small>{d.videos} videos · {d.reconnect ? 'Reconnect required' : d.upload ? 'Read and upload' : 'Read only'}</small></div></div>
          {d.limit > 0 && <><progress value={d.usage} max={d.limit}/><small>{bytes(d.usage)} of {bytes(d.limit)} used</small></>}
          {!!d.roots.length && <p>{d.roots.map(r => r.name).join(' · ')}</p>}
          {d.error && <p className="inline-error">{d.error}</p>}
          <div className="actions">
            <button className="button secondary" disabled={busy || d.reconnect} onClick={() => setManage(d)}><FolderOpen/>Choose folders</button>
            <button className="button secondary" disabled={busy || d.syncing || d.reconnect}
              onClick={() => run(() => client.mutate('POST', path + '/sync'), 'Drive synced.')}><RefreshCw/>{d.syncing ? 'Syncing…' : 'Sync now'}</button>
            <button className="icon-button danger" aria-label="Disconnect Drive" disabled={busy} onClick={() => setUnlink({path, name: d.name})}><Unlink/></button>
            {isAndroid && !d.upload && <button className="link" onClick={() => link('drive')} disabled={busy}>{d.reconnect ? 'Reconnect' : 'Allow uploads'}</button>}
          </div></div>
      })}
      {isAndroid ? <button className="link" disabled={busy} onClick={() => link('drive')}><Plus/>Add Google Drive</button>
        : <small>Link new Google accounts from Flixisx on Android.</small>}
    </section></div>
    {(busy || message) && <p role="status">{busy ? 'Updating connections…' : message}</p>}
    {unlink && <Modal title="Disconnect account?" close={() => setUnlink(undefined)}>
      <p>Flixisx will lose access to {unlink.name}. Your original files will stay with Google.</p>
      <button className="button destructive" onClick={() => { setUnlink(undefined); void run(() => client.mutate('DELETE', unlink.path), 'Disconnected.') }}>Disconnect</button>
    </Modal>}
    {manage && <FolderPicker accountId={account.id} drive={manage} close={() => setManage(undefined)} refresh={refresh} />}
  </>
}

function FolderPicker({ accountId, drive, close, refresh }: { accountId: string; drive: Drive; close: () => void; refresh: () => Promise<void> }) {
  const [stack, setStack] = useState([{ id: 'root', name: 'My Drive' }])
  const [chosen, choose] = useState(drive.roots)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const parent = stack.at(-1)!
  const path = 'drive/connections/' + encodeURIComponent(drive.id)
  const children = useQuery({ queryKey: [accountId, 'categories', drive.id, parent.id],
    queryFn: async () => list(await client.get(path + '/folders?parent=' + encodeURIComponent(parent.id))).map(parseRoot) })
  async function save() {
    setBusy(true)
    try { await client.mutate('PUT', path + '/roots', { roots: chosen }); await refresh(); close() }
    catch (error) { setError(error instanceof Error ? error.message : 'Could not save folders.') }
    finally { setBusy(false) }
  }
  return <Modal title="Choose folders" close={() => { if (!busy) close() }}>
    <p>Select folders that contain your video categories.</p>
    <button className="link" disabled={stack.length < 2} onClick={() => setStack(stack.slice(0,-1))}><ArrowLeft/>{parent.name}</button>
    <div className="menu choices">
      {children.isPending ? 'Loading…' : children.isError ? <RetryButton retry={() => void children.refetch()}/> :
        children.data.length ? children.data.map(folder => <div className="setting" key={folder.id}>
          <input type="checkbox" aria-label={folder.name} checked={chosen.some(r => r.id === folder.id)} onChange={e =>
            choose(e.target.checked ? [...chosen, folder] : chosen.filter(r => r.id !== folder.id))} />
          <button className="grow" onClick={() => setStack([...stack, folder])}><Folder/>{folder.name}<ChevronRight/></button>
        </div>) : <p>No subfolders.</p>}
    </div>
    <small>{chosen.map(r => r.name).join(' · ')}</small>
    {error && <p className="inline-error">{error}</p>}
    <button className="button primary" onClick={save} disabled={busy || !chosen.length}>{busy ? 'Syncing…' : 'Save and sync'}</button>
  </Modal>
}
