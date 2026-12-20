import { ChevronDown, ChevronUp, Heart, ListMusic, Pause, Play, Repeat1, Shuffle, SkipBack, SkipForward, Speaker, Volume2, VolumeX, X } from 'lucide-react'
import { useState, useSyncExternalStore } from 'react'
import { useNavigate } from 'react-router-dom'
import { Artwork, RetryButton } from '../components/library'
import { Modal } from '../components/primitives'
import { formatTime, type Track } from '../domain/media'
import { isAndroid } from '../platform/client'
import { playback } from '../platform/playback'

type PlayerProps = { accountId: string; track?: Track; onError: (message: string) => void; liked: boolean; toggleLike: () => void }

let browserVolume = 1
export function PlayerBar({ accountId, track, onError, liked, toggleLike }: PlayerProps) {
  const state = useSyncExternalStore(playback.subscribe, playback.snapshot)
  const [expanded, setExpanded] = useState(false)
  const [queue, showQueue] = useState(false)
  const [volume, setVolume] = useState(browserVolume)
  const navigate = useNavigate()
  const item = state.items[state.index]
  if (!item) return null
  const video = item.kind === 'video'
  const control = (action: Parameters<typeof playback.control>[0], value?: number) => {
    void playback.control(action, value).catch(error => onError(error instanceof Error ? error.message : 'Playback action failed.'))
  }
  const adjust = (v: number) => { playback.volume(v); setVolume(v); browserVolume = v }
  const toggle = () => control('toggle')
  const like = !video && <button className="icon-button favourite" aria-label="Favourite current song" aria-pressed={liked} onClick={toggleLike}><Heart/></button>
  const transport = <>
    {!video && <button className="icon-button player-wide" aria-label="Shuffle" aria-pressed={state.shuffle} onClick={() => control('shuffle')}><Shuffle/></button>}
    {!video && <button className="icon-button player-wide" aria-label="Previous track" disabled={state.index <= 0 && !state.shuffle} onClick={() => control('previous')}><SkipBack fill="currentColor"/></button>}
    <button className="icon-button play-toggle" aria-label={state.playing ? 'Pause' : 'Play'} onClick={toggle}>
      {state.buffering ? <span className="spinner"/> : state.playing ? <Pause fill="currentColor"/> : <Play fill="currentColor"/>}</button>
    {!video && <button className="icon-button" aria-label="Next track" disabled={state.index >= state.items.length - 1 && !state.shuffle} onClick={() => control('next')}><SkipForward fill="currentColor"/></button>}
    {!video && <button className="icon-button player-wide" aria-label="Repeat" aria-pressed={state.repeat} onClick={() => control('repeat')}><Repeat1/></button>}
    {video && <button aria-label="Close video" className="icon-button" onClick={() => control('stop')}><X/></button>}
  </>
  const percent = (state.duration ? Math.min(100, 100 * state.position / state.duration) : 0) + '%'
  const seek = <label className="seek"><span>{formatTime(state.position)}</span>
    <input type="range" min="0" max={state.duration || 1} step="0.1" value={Math.min(state.position, state.duration || 1)}
      style={{backgroundSize: percent + ' 100%'}} aria-label="Playback position" disabled={state.duration <= 0} onChange={event => control('seek', Number(event.currentTarget.value))} />
    <span>{formatTime(state.duration)}</span></label>
  const output = isAndroid ? <button className="link" onClick={() => control('output')}><Speaker/>Audio output</button>
    : <div className="volume"><button className="icon-button" onClick={() => adjust(volume ? 0 : 1)} aria-label={volume ? 'Mute' : 'Unmute'}>{volume ? <Volume2/> : <VolumeX/>}</button>
      <input aria-label="Volume" type="range" value={volume} min="0" max="1" step="0.01" style={{backgroundSize: volume * 100 + '% 100%'}} onChange={e => adjust(Number(e.target.value))}/></div>
  function open() {
    if (video) return isAndroid ? control('showVideo') : navigate('/movies/watching')
    setExpanded(true); showQueue(false)
  }
  return <>
    <section className="player-bar" aria-label="Playback">
      <div className="player-start"><button className="player-item" onClick={open} aria-label={`Now playing: ${item.title}`}>
        <Artwork track={track} accountId={accountId} /><span className="grow"><strong>{item.title}</strong><small>{item.artist}</small></span>
      </button>{like}</div>
      <div className="player-centre"><div className="transport">{transport}</div>{seek}</div>
      <div className="player-wide actions">{!video && <button className="icon-button" aria-label="Queue" onClick={() => {setExpanded(true); showQueue(true)}}><ListMusic/></button>}{output}</div>
      <span className="mini-progress" style={{ width: percent }} />
    </section>
    {expanded && <Modal full title="Now playing and queue" close={() => queue && matchMedia('(max-width: 820px)').matches ? showQueue(false) : setExpanded(false)}>
      <header className="section-heading"><button className="icon-button" onClick={() => setExpanded(false)} aria-label="Minimize player"><ChevronDown/></button>
        <h2>Now playing</h2><button className="icon-button" aria-label="Close playback" onClick={() => { setExpanded(false); control('stop') }}><X/></button></header>
      <div className={'now-body' + (queue ? ' show-queue' : '')}>
        <div className="now-track"><Artwork track={track} accountId={accountId}/>
          <div className="setting"><div className="grow"><h2>{item.title}</h2><p>{[item.artist,track?.album].filter(Boolean).join(' · ')}</p></div>{like}</div>
          {state.error && <p className="inline-error" role="alert">{state.error} <RetryButton retry={toggle} /></p>}
          {seek}<div className="transport">{transport}</div>
          <div className="setting">{output}<button className="link open-queue" onClick={() => showQueue(true)}><ListMusic/>Queue</button></div>
        </div>
        <div className="queue">
          <div className="section-heading"><h2>Up next</h2><small>{state.index+1} / {state.items.length}</small>
            <button className="icon-button open-queue" aria-label="Close queue" onClick={() => showQueue(false)}><X/></button></div>
          {state.items.map((entry, index) => <div className={'setting' + (index === state.index ? ' current' : '')} key={index}>
            <button className="grow" onClick={() => control('jump', index)}>
              <strong>{entry.title}</strong><small>{entry.artist} · {formatTime(entry.duration)}</small></button>
            <button className="icon-button" aria-label="Move up" disabled={!index} onClick={() => control('up', index)}><ChevronUp/></button>
            <button className="icon-button" aria-label="Move down" disabled={index === state.items.length-1} onClick={() => control('down', index)}><ChevronDown/></button>
            <button className="icon-button" aria-label="Remove from queue" disabled={index === state.index} onClick={() => control('remove', index)}><X/></button>
          </div>)}
        </div>
      </div>
    </Modal>}
  </>
}
