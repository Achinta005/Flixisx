declare global {
  interface Window {
    YT?: any;
    onYouTubeIframeAPIReady?: () => void;
  }
}

let apiPromise: Promise<any> | null = null;

function loadYoutubeApi(): Promise<any> {
  if (typeof window === 'undefined') return Promise.reject(new Error('Browser only'));
  if (window.YT?.Player) return Promise.resolve(window.YT);
  if (apiPromise) return apiPromise;

  apiPromise = new Promise((resolve, reject) => {
    const existing = document.querySelector('script[src="https://www.youtube.com/iframe_api"]');
    const prevReady = window.onYouTubeIframeAPIReady;
    window.onYouTubeIframeAPIReady = () => {
      prevReady?.();
      if (window.YT?.Player) resolve(window.YT);
      else reject(new Error('YouTube IFrame API failed to load'));
    };
    if (!existing) {
      const s = document.createElement('script');
      s.src = 'https://www.youtube.com/iframe_api';
      s.async = true;
      s.onerror = () => reject(new Error('Could not load YouTube player script'));
      document.head.appendChild(s);
    }
    window.setTimeout(() => {
      if (window.YT?.Player) resolve(window.YT);
    }, 500);
  });
  return apiPromise;
}

export interface YtController {
  play(): void;
  pause(): void;
  seek(seconds: number): void;
  setVolume(v: number): void;
  position(): number;
  duration(): number;
  dispose(): void;
}

export async function createYoutubePlayer(
  host: HTMLElement,
  videoId: string,
  callbacks: {
    onState: (playing: boolean, buffering: boolean, ended: boolean) => void;
    onError: (msg: string) => void;
  },
): Promise<YtController> {
  const YT = await loadYoutubeApi();
  host.innerHTML = '';
  const el = document.createElement('div');
  host.appendChild(el);

  let disposed = false;
  let player: any = null;

  await new Promise<void>((resolve) => {
    player = new YT.Player(el, {
      videoId,
      width: '100%',
      height: '100%',
      playerVars: {
        autoplay: 1,
        controls: 0,
        playsinline: 1,
        rel: 0,
        modestbranding: 1,
        origin: window.location.origin,
      },
      events: {
        onReady: () => {
          if (!disposed) {
            try { player.playVideo(); } catch { /* ignore */ }
          }
          resolve();
        },
        onStateChange: (e: any) => {
          if (disposed) return;
          const st = e?.data;
          // 1 = PLAYING, 2 = PAUSED, 3 = BUFFERING, 0 = ENDED
          callbacks.onState(st === 1, st === 3, st === 0);
        },
        onError: () => {
          if (!disposed) callbacks.onError('YouTube could not play this track (embed restricted or unavailable).');
        },
      },
    });
  });

  return {
    play: () => { try { player?.playVideo(); } catch { /* ignore */ } },
    pause: () => { try { player?.pauseVideo(); } catch { /* ignore */ } },
    seek: (s: number) => { try { player?.seekTo(s, true); } catch { /* ignore */ } },
    setVolume: (v: number) => { try { player?.setVolume(Math.round(v * 100)); } catch { /* ignore */ } },
    position: () => { try { return Number(player?.getCurrentTime?.() || 0); } catch { return 0; } },
    duration: () => { try { return Number(player?.getDuration?.() || 0); } catch { return 0; } },
    dispose: () => {
      disposed = true;
      try { player?.destroy(); } catch { /* ignore */ }
      host.innerHTML = '';
    },
  };
}
