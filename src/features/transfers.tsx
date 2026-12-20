import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Check, CloudUpload, Download, FileMusic, FolderPlus, RotateCw, X } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { bytes, list, parseRoot, record, text, type Drive, type Folder, type Mode, type Track } from '../domain/media'
import { apiBase, checked, client, isAndroid, mediaGrant, native, type PickedFile } from '../platform/client'
import { Heading } from '../components/primitives'
import { StatePanel } from '../components/library'

type Pick = PickedFile & { file?: File }
type Transfer = Pick & {
  track?: Track; destination?: Record<string, string>; bytes: number
  status: 'Queued' | 'Uploading' | 'Downloading' | 'Saved' | 'Failed'
  message?: string; complete?: Record<string, string>
}

async function browserUpload(job: Transfer, signal: AbortSignal, progress: (value: number) => void) {
  const file = job.file!
  const destination = job.destination!
  const video = !!destination.connectionId
  if (!file.size) throw new Error('This file is empty.')
  if (!job.complete) {
    let url = apiBase + 'upload'
    const form = new FormData()
    let token: string | undefined
    let completion: Transfer['complete']
    if (video) {
      const session = record(await client.mutate('POST', 'drive/upload/session', {
        ...destination, size: file.size, name: file.name, mimeType: file.type || 'video/mp4',
      }))
      const address = new URL(text(session.url))
      if (address.protocol !== 'https:' || !['www.googleapis.com', 'content.googleapis.com'].includes(address.host)
        || address.username || address.password || address.pathname !== '/upload/drive/v3/files' || !address.searchParams.has('upload_id')
        || !session.fileId || !session.trackId) throw new Error('Invalid Google Drive upload session.')
      url = address.href
      completion = { fileId: text(session.fileId), trackId: text(session.trackId), connectionId: destination.connectionId }
    } else {
      form.append('folderId', destination.folderId)
      form.append('file', file)
      token = await mediaGrant()
      if (!token) throw new Error('Please sign in again.')
    }
    const send = () => new Promise<number>((resolve, reject) => {
      signal.throwIfAborted()
      const request = new XMLHttpRequest()
      request.open(video ? 'PUT' : 'POST', url)
      if (token) request.setRequestHeader('Authorization', 'Bearer ' + token)
      if (video) request.setRequestHeader('Content-Type', file.type || 'video/mp4')
      signal.addEventListener('abort', () => request.abort(), { once: true })
      request.upload.onprogress = e => { if (e.lengthComputable) progress(Math.round(file.size * e.loaded / e.total)) }
      request.onerror = request.onabort = () => reject(new Error('Upload interrupted.'))
      request.onload = () => {
        if (request.status === 401 && !video) return resolve(401)
        try {
          if (video && request.status >= 300) throw new Error(`Drive rejected this upload (HTTP ${request.status}).`)
          checked(request.status, request.responseText)
          resolve(request.status)
        } catch (error) { reject(error) }
      }
      request.send(video ? file : form)
    })
    if (await send() === 401) {
      signal.throwIfAborted()
      token = await mediaGrant(token)
      if (!token || await send() === 401) throw new Error('Please sign in again.')
    }
    job.complete = completion
  }
  signal.throwIfAborted()
  if (job.complete) await client.mutate('POST', 'drive/upload/complete', job.complete)
}

export function useTransfers(accountId: string) {
  const cache = useQueryClient()
  const [jobs, setJobs] = useState<Transfer[]>([])
  const running = useRef<{ key: string; controller: AbortController } | null>(null)
  const offline = useQuery({ queryKey: [accountId, 'offline'], enabled: isAndroid, networkMode: 'always',
    queryFn: () => native.offlineFiles() })
  const ids = new Set(offline.data?.ids ?? [])
  function update(key: string, changes: Partial<Transfer>) {
    setJobs(prev => prev.map(job => job.key === key ? { ...job, ...changes } : job))
  }
  function cancel(key: string) {
    if (running.current?.key === key) running.current.controller.abort()
    if (isAndroid) void native.cancelTransfer({ key }).catch(() => {})
    setJobs(prev => prev.filter(job => job.key !== key))
  }
  useEffect(() => {
    if (!isAndroid) return () => running.current?.controller.abort()
    const listener = native.addListener('transferProgress', ({key, bytes, total}) => update(key, { bytes, size: total }))
    return () => {
      const active = running.current
      if (active) { active.controller.abort(); void native.cancelTransfer({key: active.key}) }
      void listener.then(value => value.remove())
    }
  }, [])
  useEffect(() => {
    const job = jobs.find(item => item.status === 'Queued')
    if (running.current || !job) return
    const { key, track } = job
    const controller = new AbortController()
    running.current = { key, controller }
    update(key, { status: track ? 'Downloading' : 'Uploading', message: '' })
    const transfer = track ? native.download({ key, id: track.id, size: track.size })
      : isAndroid ? native.upload({key, destination: job.destination!})
        : browserUpload(job, controller.signal, bytes => update(key, { bytes }))
    void transfer.then(() => {
      update(key, { status: 'Saved', bytes: job.size, file: undefined })
      for (const area of track ? ['offline'] : ['tracks', 'folders']) void cache.invalidateQueries({queryKey: [accountId, area]})
    }, error => update(key, { status: 'Failed', message: error.message, complete: job.complete }))
      .finally(() => { running.current = null; setJobs(prev => [...prev]) })
  }, [jobs, accountId, cache])

  return {
    ids, jobs, cancel, wifiOnly: offline.data?.wifiOnly ?? false,
    setWifiOnly: async (enabled: boolean) => {
      await native.setWifiOnly({ enabled })
      cache.setQueryData<typeof offline.data>([accountId, 'offline'], previous =>
        ({ ids: previous?.ids ?? [], wifiOnly: enabled }))
    },
    retry: (key: string) => update(key, {status: 'Queued'}),
    upload: (picks: Pick[], destination: Record<string, string>) => setJobs(prev => [...prev,
      ...picks.map(item => ({ ...item, bytes: 0, status: 'Queued' as const, destination }))]),
    save: (tracks: Track[]) => setJobs(prev => [...prev, ...tracks.filter(track =>
      !ids.has(track.id) && !track.youtubeVideoId && !prev.some(job => job.track?.id === track.id))
      .map(track => ({ key: crypto.randomUUID(), name: track.title, size: track.size, type: track.mimeType,
        track, bytes: 0, status: 'Queued' as const }))]),
    remove: async (id: string) => {
      await native.removeDownload({ id })
      setJobs(prev => prev.filter(item => item.track?.id !== id))
      await offline.refetch()
    },
  }
}
export type Transfers = ReturnType<typeof useTransfers>

export function TransferList({ transfers }: { transfers: Transfers }) {
  if (!transfers.jobs.length) return null
  return <section className="panel"><div className="section-heading"><h2>Transfers</h2>
    <button onClick={() => transfers.jobs.filter(job => job.status === 'Saved').forEach(job => transfers.cancel(job.key))}>Clear finished</button></div>
    {transfers.jobs.map(job => <div className="setting" key={job.key}>
      {job.status === 'Saved' ? <Check /> : job.track ? <Download /> : <CloudUpload />}
      <div className="grow"><strong>{job.name}</strong><small>{job.message || job.status} · {bytes(job.bytes)} / {bytes(job.size)}</small>
        {job.status !== 'Saved' && <progress max={job.size || 1} value={job.bytes} />}</div>
      {job.status === 'Failed' && <button className="icon-button" aria-label="Retry" onClick={() => transfers.retry(job.key)}><RotateCw /></button>}
      <button className="icon-button" aria-label="Dismiss transfer" onClick={() => transfers.cancel(job.key)}><X /></button>
    </div>)}</section>
}

export function Upload({ accountId, mode, drives, folders, transfers, create }: {
  accountId: string; mode: Mode; drives: Drive[]; folders: Folder[]; transfers: Transfers; create: () => void
}) {
  const video = mode === 'movies'
  const [files, setFiles] = useState<Pick[]>([])
  const [driveId, setDrive] = useState('')
  const [folder, setFolder] = useState('')
  const [category, setCategory] = useState('')
  const [error, setError] = useState('')
  const input = useRef<HTMLInputElement>(null)
  const selectedFiles = useRef(files)
  selectedFiles.current = files
  useEffect(() => () => {
    if (isAndroid) selectedFiles.current.forEach(f => void native.cancelTransfer({key:f.key}).catch(() => {}))
  }, [])
  const available = drives.filter(d => d.upload && d.roots.length)
  const drive = available.find(d => d.id === driveId) ?? available[0]
  const roots = video ? drive?.roots ?? [] : folders
  const root = roots.find(f => f.id === folder) ?? roots[0]
  const categories = useQuery({queryKey: [accountId, 'categories', drive?.id, root?.id], enabled: video && !!root,
    queryFn: async () => list(await client.get(`drive/connections/${encodeURIComponent(drive.id)}/folders?parent=${encodeURIComponent(root.id)}`)).map(parseRoot) })
  function pick() {
    setError('')
    if (!isAndroid) return input.current?.click()
    void native.pickFiles({video}).then(data => setFiles(prev => [...prev, ...data.files]), error => setError(error.message))
  }
  function upload() {
    transfers.upload(files, video ? { connectionId: drive.id, rootId: root.id, category: category.trim() } : { folderId: root.id })
    selectedFiles.current = []
    setFiles([])
  }
  return <><Heading title="Upload to cloud" meta={video ? 'Save movies to your Google Drive' : 'Add music to your library'} />
    <div className="split"><section className="panel form"><div className="section-heading"><h2>Destination</h2>
      {!video && <button className="link" onClick={create}><FolderPlus />New folder</button>}</div>
      {video && drive && <label>Google Drive account<select value={drive.id} onChange={e => { setDrive(e.target.value); setFolder(''); setCategory('') }}>
        {available.map(d => <option key={d.id} value={d.id}>{d.name}</option>)}</select></label>}
      {root ? <label>Destination folder<select value={root.id} onChange={e => { setFolder(e.target.value); setCategory('') }}>
        {roots.map(f => <option key={f.id} value={f.id}>{f.name}</option>)}</select></label>
        : <StatePanel title={video ? 'Choose a writable Drive folder first' : 'Create a folder for your music'}
          action={video ? <Link to="/movies/settings">Manage Google Drive</Link> : <button className="button secondary" onClick={create}>New folder</button>} />}
      {video && root && <><label>Category (optional)<input list="categories" placeholder="Choose or create a category" value={category} onChange={e => setCategory(e.target.value)} /></label>
        <datalist id="categories">{categories.data?.map(c => <option key={c.id} value={c.name}/>)}</datalist><small>{root.name} / {category}</small></>}
      <input type="file" ref={input} multiple hidden accept={video ? 'video/*,.mkv' : 'audio/*,.flac'} onChange={e => {
        const picked = [...e.target.files ?? []].map(file => ({ file, name: file.name, type: file.type, size: file.size, key: crypto.randomUUID() }))
        setFiles(prev => [...prev, ...picked]); e.target.value = ''
      }} />
      <button className="picker" onClick={pick} disabled={!root}><CloudUpload/>Choose files</button>
      {files.map(file => <div key={file.key} className="setting"><FileMusic/><div className="grow"><strong>{file.name}</strong><small>{bytes(file.size)}</small></div>
        <button className="icon-button" aria-label="Remove file" onClick={() => { transfers.cancel(file.key); setFiles(files.filter(f => f !== file)) }}><X /></button></div>)}
      {error && <p className="inline-error">{error}</p>}
      <button className="button primary" disabled={!root || !files.length} onClick={upload}><CloudUpload /> Upload{files.length ? ' · ' + files.length : ''}</button>
    </section><TransferList transfers={transfers}/></div></>
}
