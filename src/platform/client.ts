import { Capacitor, registerPlugin, type PluginListenerHandle } from '@capacitor/core'
import { list, record, text } from '../domain/media'
import { importLibrary, type LegacyLibrary } from './upgrade'

export interface Account { id: string; email: string }
interface Session extends Account { access: string; refresh: string }

export interface PlaybackState {
  items: PlayingItem[]
  index: number
  playing: boolean
  buffering: boolean
  position: number
  duration: number
  repeat: boolean
  shuffle: boolean
  ended?: boolean
  error?: string
}

export interface PickedFile { key: string; name: string; size: number; type: string }
export interface TransferProgress { key: string; bytes: number; total: number }
export interface PlayingItem { youtubeVideoId?: string; externalArtworkUrl?: string; id: string; title: string; artist: string; kind: 'audio' | 'video'; duration: number }

interface FlixisxNative {
  ping(): Promise<{ apiOrigin: string }>
  account(): Promise<{ account: Account | null }>
  legacyLibrary(options: { owner: string }): Promise<LegacyLibrary>
  signIn(options: { email: string; password: string }): Promise<{ account: Account }>
  signOut(): Promise<void>
  request(options: { method: string; path: string; body?: string }): Promise<{ status: number; body: string }>
  cover(options: { id: string; version: number }): Promise<{ url: string }>
  linkGoogle(options: { provider: 'drive' | 'youtube' }): Promise<void>
  searchYoutube(options: { query: string; videos: boolean }): Promise<{ tracks: unknown[] }>
  pickFiles(options: { video: boolean }): Promise<{ files: PickedFile[] }>
  upload(options: { key: string; destination: Record<string, string> }): Promise<void>
  download(options: { key: string; id: string; size: number }): Promise<void>
  offlineFiles(): Promise<{ ids: string[]; wifiOnly: boolean }>
  setWifiOnly(options: { enabled: boolean }): Promise<void>
  removeDownload(options: { id: string }): Promise<void>
  cancelTransfer(options: { key: string }): Promise<void>
  enqueue(options: { items: PlayingItem[]; next: boolean }): Promise<void>
  addListener(event: 'transferProgress', listener: (progress: TransferProgress) => void): Promise<PluginListenerHandle>
  playbackState(): Promise<PlaybackState>
  loadPlayback(options: { items: PlayingItem[]; index: number; position: number }): Promise<void>
  controlPlayback(options: { action: string; value?: number }): Promise<void>
  addListener(event: 'sessionExpired', listener: () => void): Promise<PluginListenerHandle>
  addListener(event: 'positionChanged', listener: (event: { position: number; index: number }) => void): Promise<PluginListenerHandle>
  addListener(event: 'playbackChanged', listener: (state: PlaybackState) => void): Promise<PluginListenerHandle>
}

export const native = registerPlugin<FlixisxNative>('FlixisxNative')
export const isAndroid = Capacitor.getPlatform() === 'android'
const defaultOrigin = 'https://server.achinta.me'
function parseOrigin(value: string) {
  const candidate = new URL(value)
  const isLocal = ['localhost', '127.0.0.1', '[::1]'].includes(candidate.hostname)
  if (candidate.username || candidate.password || (candidate.protocol !== 'https:' && !(isLocal && import.meta.env.DEV && candidate.protocol === 'http:'))) {
    throw new Error('Use an HTTPS Ficxus origin.')
  }
  return candidate.origin
}

export const apiOrigin = parseOrigin(import.meta.env.VITE_API_ORIGIN || defaultOrigin)
export const apiBase = `${apiOrigin}/api/flixisx/`
const sessionKey = `flixisx.web.session${apiBase}`

export class ApiError extends Error {
  constructor(message: string, readonly status?: number) { super(message) }
}

export function checked(status: number, raw: string) {
  let parsed: unknown
  try { parsed = raw ? JSON.parse(raw) : undefined } catch { parsed = undefined }
  if (status >= 200 && status < 300) return parsed
  const message = record(parsed).message
  throw new ApiError(list(message).map(value => text(value)).join('. ') || text(message) || `Ficxus returned HTTP ${status}.`, status)
}

function loadSession(): Session | undefined {
  try {
    const stored = record(JSON.parse(sessionStorage.getItem(sessionKey) ?? 'null'))
    if (typeof stored.id === 'string' && typeof stored.access === 'string' && typeof stored.refresh === 'string') {
      return { id: stored.id, email: text(stored.email), access: stored.access, refresh: stored.refresh }
    }
  } catch { /* Storage may be unavailable. */ }
}

let session = isAndroid ? undefined : loadSession()
let generation = 0
let refreshJob: Promise<string | undefined> | undefined
const expirationListeners = new Set<() => void>()

function saveSession(value?: Session) {
  session = value
  try {
    if (value) sessionStorage.setItem(sessionKey, JSON.stringify(value))
    else sessionStorage.removeItem(sessionKey)
  } catch { /* Memory session still works. */ }
}

function resetSession() {
  generation++
  refreshJob = undefined
  saveSession()
}

async function send(method: string, path: string, body?: unknown, token?: string, signal?: AbortSignal) {
  const multipart = body instanceof FormData
  const headers = new Headers({ Accept: 'application/json' })
  if (token) headers.set('Authorization', `Bearer ${token}`)
  if (body !== undefined && !multipart) headers.set('Content-Type', 'application/json')
  const abort = new AbortController()
  const cancel = () => abort.abort(signal?.reason)
  if (signal?.aborted) cancel()
  else signal?.addEventListener('abort', cancel, { once: true })
  const timeout = window.setTimeout(() => abort.abort(), multipart ? 1_800_000 : 25_000)
  try {
    return await fetch(new URL(path, apiBase), {
      method, headers, body: multipart ? body : body === undefined ? undefined : JSON.stringify(body),
      signal: abort.signal,
      cache: 'no-store', credentials: 'omit', redirect: 'error',
    })
  } catch (error) {
    if (signal?.aborted) throw error
    throw new ApiError('Could not reach Ficxus. Check your connection and try again.')
  } finally {
    window.clearTimeout(timeout)
    signal?.removeEventListener('abort', cancel)
  }
}

export async function mediaGrant(rejected?: string): Promise<string | undefined> {
  const current = session
  if (!current || !rejected || rejected !== current.access) return current?.access
  if (refreshJob) return refreshJob
  const started = generation
  const job = (async () => {
    const response = await send('POST', 'auth/refresh', { refresh_token: current.refresh })
    const raw = await response.text()
    if (started !== generation) return
    if (response.status === 401 || response.status === 403) {
      resetSession()
      expirationListeners.forEach(listener => listener())
      return
    }
    const tokens = record(record(record(checked(response.status, raw)).data).session)
    const access = text(tokens.access_token)
    if (!access) throw new ApiError('Ficxus did not renew the session.')
    saveSession({ ...current, access, refresh: text(tokens.refresh_token) || current.refresh })
    return access
  })()
  refreshJob = job
  try { return await job } finally { if (refreshJob === job) refreshJob = undefined }
}

const publicPaths = new Set(['auth/login', 'auth/register'])

async function request(method: string, path: string, body?: unknown, signal?: AbortSignal) {
  const url = new URL(path, apiBase)
  if (url.origin !== apiOrigin || !url.pathname.startsWith('/api/flixisx/') || url.hash) {
    throw new ApiError('Invalid Ficxus request.')
  }
  if (isAndroid) {
    signal?.throwIfAborted()
    const result = await native.request({ method, path, body: body === undefined ? undefined : JSON.stringify(body) })
    signal?.throwIfAborted()
    return checked(result.status, result.body)
  }
  const started = generation
  const token = publicPaths.has(path) ? undefined : session?.access
  if (!token && !publicPaths.has(path)) throw new ApiError('Please sign in.', 401)
  let response = await send(method, path, body, token, signal)
  if (token && response.status === 401 && started === generation) {
    const renewed = await mediaGrant(token)
    if (!renewed || started !== generation) throw new ApiError('Please sign in again.', 401)
    response = await send(method, path, body, renewed, signal)
  }
  const raw = await response.text()
  if (started !== generation) throw new DOMException('The Flixisx account changed.', 'AbortError')
  return checked(response.status, raw)
}

async function restoreAndroid<T extends Account | null>(account: T): Promise<T> {
  if (account && apiOrigin === defaultOrigin) {
    const owner = account.id
    try {
      await importLibrary(localStorage, apiBase, owner, () => native.legacyLibrary({ owner }))
    } catch { /* Storage may be full. Leave the import pending without blocking sign-in. */ }
  }
  return account
}

export const client = {
  async account(): Promise<Account | null> {
    if (isAndroid) return restoreAndroid((await native.account()).account)
    return session ? { id: session.id, email: session.email } : null
  },
  async signIn(email: string, password: string): Promise<Account> {
    if (isAndroid) return restoreAndroid((await native.signIn({ email, password })).account)
    const data = record(record(await request('POST', 'auth/login', { email, password })).data)
    const id = text(record(data.user).id)
    const access = text(record(data.session).access_token)
    const refresh = text(record(data.session).refresh_token)
    if (!id || !access || !refresh) throw new ApiError('Sign-in did not return a session.')
    resetSession()
    saveSession({ id, email, access, refresh })
    return { id, email }
  },
  register(fullName: string, email: string, password: string) {
    return request('POST', 'auth/register', { fullName, email, password })
  },
  async signOut() {
    if (isAndroid) return native.signOut()
    const access = session?.access
    resetSession()
    if (access) await send('POST', 'auth/logout', undefined, access)
  },
  onExpired(callback: () => void) {
    if (isAndroid) {
      const subscription = native.addListener('sessionExpired', callback)
      return () => { void subscription.then(handle => handle.remove()) }
    }
    expirationListeners.add(callback)
    return () => { expirationListeners.delete(callback) }
  },
  get(path: string, signal?: AbortSignal) { return request('GET', path, undefined, signal) },
  mutate(method: 'POST' | 'PATCH' | 'PUT' | 'DELETE', path: string, body?: unknown) { return request(method, path, body) },
}
