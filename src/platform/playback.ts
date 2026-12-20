import { apiBase, isAndroid, mediaGrant, native, type PlaybackState, type PlayingItem } from './client'

const listeners = new Set<() => void>()
const empty: PlaybackState = {
  items: [], index: -1, duration: 0, position: 0, playing: false, buffering: false, repeat: false, shuffle: false,
}
let state = empty
let libraryState = empty
let element: HTMLMediaElement | undefined
let videoHost: HTMLElement | null = null
let volume = 1
let sourceGeneration = 0
let workerReady: Promise<void> | undefined

function publish(updated: PlaybackState) {
  // The library only needs the audio item and transport changes. Keep seek ticks in the player.
  const changed = updated.items !== state.items || updated.index !== state.index ||
    updated.playing !== state.playing || updated.error !== state.error || updated.items[updated.index]?.kind === 'video'
  if (changed) libraryState = updated
  state = updated
  listeners.forEach(listener => listener())
}

export function mediaUrl(path: string) {
  return new URL(`media/${path}`, document.baseURI).href
}

export function connectMediaWorker() {
  if (workerReady) return workerReady
  workerReady = (async () => {
    if (!window.isSecureContext || !navigator.serviceWorker) throw new Error('Playback needs HTTPS or localhost.')
    const service = navigator.serviceWorker
    service.addEventListener('message', event => {
      if (event.source !== service.controller || event.data?.type !== 'flixisx-media-session' || event.ports.length !== 1) return
      const port = event.ports[0]
      const rejected = typeof event.data.rejectedToken === 'string' ? event.data.rejectedToken : undefined
      void mediaGrant(rejected).then(token => port.postMessage({ base: apiBase, token }), () => port.postMessage(null))
        .finally(() => port.close())
    })
    await service.register(new URL('media-worker.js', document.baseURI))
    if (service.controller) return
    await new Promise<void>((resolve, reject) => {
      const timer = window.setTimeout(() => {
        service.removeEventListener('controllerchange', onController)
        reject(new Error('The media worker is unavailable. Reload and try again.'))
      }, 8000)
      function onController() {
        window.clearTimeout(timer)
        resolve()
      }
      service.addEventListener('controllerchange', onController, { once: true })
    })
  })()
  return workerReady
}

function dispose() {
  sourceGeneration++
  const previous = element
  element = undefined
  if (previous) {
    previous.pause()
    previous.removeAttribute('src')
    previous.load()
    previous.remove()
  }
}

function reflectElement(media: HTMLMediaElement) {
  if (element !== media) return
  publish({ ...state, playing: !media.paused && !media.ended,
    duration: Number.isFinite(media.duration) ? media.duration : state.duration,
    position: media.currentTime, ended: media.ended, buffering: !media.paused && media.readyState < 3 })
}

async function openBrowser(items: PlayingItem[], index: number, position = 0) {
  dispose()
  const generation = sourceGeneration
  const item = items[index]
  if (!item) return
  publish({ ...state, items, index, playing: false, buffering: true, position, duration: item.duration, error: undefined, ended: false })
  try {
    await connectMediaWorker()
    if (generation !== sourceGeneration) return
    const media = document.createElement(item.kind === 'video' ? 'video' : 'audio')
    element = media
    media.preload = 'metadata'
    media.volume = volume
    media.loop = state.repeat
    if (media instanceof HTMLVideoElement) {
      media.controls = true
      media.playsInline = true
      videoHost?.append(media)
    }
    for (const name of ['timeupdate', 'play', 'pause', 'waiting', 'canplay', 'durationchange', 'seeked']) {
      media.addEventListener(name, () => reflectElement(media))
    }
    media.addEventListener('loadedmetadata', () => {
      if (element !== media) return
      if (position > 0 && Number.isFinite(media.duration) && position < media.duration - 2) media.currentTime = position
      reflectElement(media)
    }, { once: true })
    media.addEventListener('ended', () => {
      reflectElement(media)
      if (element === media && item.kind === 'audio' && state.index < state.items.length - 1) void openBrowser(state.items, state.index + 1)
    })
    media.addEventListener('error', () => {
      if (element === media) publish({ ...state, error: 'Couldn’t play this stream.', buffering: false, playing: false })
    })
    media.src = mediaUrl(`stream/${encodeURIComponent(item.id)}`)
    await media.play()
  } catch (error) {
    if (generation !== sourceGeneration) return
    if (error instanceof DOMException && error.name === 'NotAllowedError') {
      publish({ ...state, buffering: false, playing: false })
    } else {
      publish({ ...state, buffering: false, playing: false, error: error instanceof Error ? error.message : 'Couldn’t play this stream.' })
    }
  }
}

let initialize: Promise<void> | undefined

export const playback = {
  subscribe(callback: () => void) {
    listeners.add(callback)
    return () => { listeners.delete(callback) }
  },
  snapshot() { return state },
  librarySnapshot() { return libraryState },
  connect() {
    if (!isAndroid) return Promise.resolve()
    initialize ??= (async () => {
      let observed = false
      await native.addListener('playbackChanged', state => { observed = true; publish(state) })
      await native.addListener('positionChanged', event => {
        if (event.index === state.index) publish({ ...state, position: event.position })
      })
      const initial = await native.playbackState()
      if (!observed) publish(initial)
    })()
    return initialize
  },
  mountVideo(host: HTMLElement | null) {
    videoHost = host
    if (host && element instanceof HTMLVideoElement) host.append(element)
  },
  async load(items: PlayingItem[], index: number, position = 0) {
    if (isAndroid) await native.loadPlayback({ items, index, position })
    else {
      browserOrder = []
      publish({ ...state, shuffle: false })
      await openBrowser(items, index, position)
    }
  },
  volume(value: number) {
    volume = value
    if (element) element.volume = value
  },
  async enqueue(items: PlayingItem[], next: boolean) {
    if (!state.items.length || state.items[state.index]?.kind === 'video') return playback.load(items, 0)
    if (isAndroid) return native.enqueue({ items, next })
    const queue = [...state.items]
    queue.splice(next ? state.index + 1 : queue.length, 0, ...items.map(item => ({...item})))
    publish({ ...state, items: queue, shuffle: false })
  },
  async control(action: 'toggle' | 'previous' | 'next' | 'seek' | 'repeat' | 'shuffle' | 'stop' | 'showVideo' | 'jump' | 'up' | 'down' | 'remove' | 'output', value?: number) {
    if (isAndroid) return native.controlPlayback({ action, value })
    switch (action) {
      case 'up': case 'down': case 'remove': {
        if (value === undefined || !state.items[value]) break
        const items = [...state.items]
        const current = items[state.index]
        if (action === 'remove' && value === state.index) break
        const [entry] = items.splice(value, 1)
        if (action !== 'remove') items.splice(Math.max(0, value + (action === 'up' ? -1 : 1)), 0, entry)
        publish({ ...state, items, index: items.indexOf(current), shuffle: false })
        break
      }
      case 'stop': dispose(); publish(empty); break
      case 'toggle':
        if (state.error) await openBrowser(state.items, state.index, state.position)
        else if (element?.paused) await element.play()
        else element?.pause()
        break
      case 'seek': if (element && value !== undefined && Number.isFinite(element.duration)) element.currentTime = value; break
      case 'previous': if (state.index > 0) await openBrowser(state.items, state.index - 1); break
      case 'next': if (state.index < state.items.length - 1) await openBrowser(state.items, state.index + 1); break
      case 'jump': if (value !== undefined && state.items[value]) await openBrowser(state.items, value); break
      case 'repeat':
        if (element) element.loop = !state.repeat
        publish({ ...state, repeat: !state.repeat })
        break
      case 'shuffle': {
        const current = state.items[state.index]
        if (!current || state.items.length < 2) break
        if (state.shuffle) {
          const original = browserOrder
          publish({ ...state, items: original, index: original.indexOf(current), shuffle: false })
        } else {
          browserOrder = state.items
          const others = state.items.filter((_, index) => index !== state.index)
          for (let index = others.length - 1; index > 0; index--) {
            const swap = Math.floor(Math.random() * (index + 1))
            ;[others[index], others[swap]] = [others[swap], others[index]]
          }
          publish({ ...state, items: [current, ...others], index: 0, shuffle: true })
        }
        break
      }
    }
  },
}

let browserOrder: PlayingItem[] = []
