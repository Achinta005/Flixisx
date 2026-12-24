'use client';

import React, { useEffect, useRef, useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import {
  ChevronDown,
  CloudUpload,
  Disc3,
  Film,
  FolderOpen,
  Heart,
  Home,
  Library,
  ListMusic,
  Loader2,
  Maximize2,
  Music2,
  Pause,
  Play,
  Repeat,
  RotateCcw,
  RotateCw,
  Search,
  Settings,
  Shuffle,
  SkipBack,
  SkipForward,
  Upload,
  Volume2,
  X,
} from 'lucide-react';
import { ENABLE_MOVIES_SECTION, useFlixisx } from '@/context/FlixisxContext';
import type { Track } from '@/lib/types';
import { AuthScreen } from './AuthScreen';
import { AddToPlaylistModal, CoverArt, EqualizerBars, fmtSize, fmtTime } from './MediaCards';
import { SplashLoader } from './SplashLoader';
import {
  FavouritesView,
  HomeView,
  LibraryView,
  type PageRoute,
  PlaylistDetailView,
  PlaylistsView,
  SearchView,
  SettingsView,
  UploadView,
  YouTubeCollectionView,
} from './Views';

function ScrubBar({
  position,
  duration,
  onSeek,
  thick = false,
  gradient = false,
  ariaLabel = 'Playback progress',
}: {
  position: number;
  duration: number;
  onSeek: (seconds: number) => void;
  thick?: boolean;
  gradient?: boolean;
  ariaLabel?: string;
}) {
  const trackRef = useRef<HTMLDivElement | null>(null);
  const [dragging, setDragging] = useState(false);
  const [previewRatio, setPreviewRatio] = useState<number | null>(null);

  const calcRatio = (clientX: number) => {
    const rect = trackRef.current?.getBoundingClientRect();
    if (!rect || rect.width <= 0) return 0;
    return Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (duration <= 0) return;
    e.stopPropagation();
    e.currentTarget.setPointerCapture(e.pointerId);
    const ratio = calcRatio(e.clientX);
    setDragging(true);
    setPreviewRatio(ratio);
    onSeek(ratio * duration);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!dragging || duration <= 0) return;
    e.stopPropagation();
    const ratio = calcRatio(e.clientX);
    setPreviewRatio(ratio);
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!dragging) return;
    e.stopPropagation();
    const ratio = calcRatio(e.clientX);
    setDragging(false);
    setPreviewRatio(null);
    if (duration > 0) onSeek(ratio * duration);
  };

  const displayRatio =
    previewRatio !== null ? previewRatio : duration > 0 ? Math.max(0, Math.min(1, position / duration)) : 0;

  return (
    <div
      ref={trackRef}
      role="slider"
      tabIndex={0}
      aria-label={ariaLabel}
      aria-valuemin={0}
      aria-valuemax={Math.round(duration || 0)}
      aria-valuenow={Math.round(displayRatio * (duration || 0))}
      onClick={(e) => e.stopPropagation()}
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={handlePointerUp}
      onPointerCancel={() => {
        setDragging(false);
        setPreviewRatio(null);
      }}
      onKeyDown={(e) => {
        if (duration <= 0) return;
        if (e.key === 'ArrowRight') onSeek(Math.min(duration, position + 5));
        if (e.key === 'ArrowLeft') onSeek(Math.max(0, position - 5));
      }}
      className="relative flex-1 flex items-center h-5 cursor-pointer select-none touch-none group"
    >
      <div
        className={`absolute inset-x-0 rounded-full bg-white/[0.14] overflow-hidden pointer-events-none ${
          thick ? 'h-[4px] group-hover:h-[5px]' : 'h-[3px] group-hover:h-[5px]'
        } transition-[height] duration-150`}
      >
        <div
          className={`h-full rounded-full ${
            gradient ? 'bg-gradient-to-r from-[#2dd4bf] to-[#aef0ff]' : 'bg-[#2dd4bf]'
          }`}
          style={{ width: `${displayRatio * 100}%` }}
        />
      </div>
      <div
        className={`pointer-events-none absolute top-1/2 -translate-y-1/2 -translate-x-1/2 rounded-full bg-[#2dd4bf] shadow-[0_0_10px_rgba(45,212,191,0.65)] transition-transform duration-100 ${
          thick ? 'w-3.5 h-3.5' : 'w-3 h-3'
        } ${dragging ? 'scale-125' : 'scale-100 group-hover:scale-115'}`}
        style={{ left: `${displayRatio * 100}%` }}
      />
    </div>
  );
}

export function AppShell() {
  const {
    ready,
    account,
    mode,
    setMode,
    current,
    playing,
    buffering,
    position,
    duration,
    volume,
    shuffle,
    repeat,
    queue,
    queueIndex,
    queueLoading,
    videoTracks,
    folders,
    nowPlayingOpen,
    setNowPlayingOpen,
    togglePlay,
    nextTrack,
    prevTrack,
    seek,
    skipSeconds,
    skipBy,
    setVolume,
    toggleShuffle,
    toggleRepeat,
    isFavSong,
    toggleFavSong,
    removeFromQueue,
    setVideoHost,
    playList,
    coverSrc,
    toasts,
  } = useFlixisx();

  const [route, setRouteState] = useState<PageRoute>({ name: 'home' });
  const historyStackRef = useRef<PageRoute[]>([]);
  const [playlistModalTracks, setPlaylistModalTracks] = useState<Track[] | null>(null);
  const videoHostRef = useRef<HTMLDivElement | null>(null);

  const routeToHash = (r: PageRoute): string => {
    switch (r.name) {
      case 'home':
        return '#home';
      case 'search':
        return r.query ? `#search?q=${encodeURIComponent(r.query)}` : '#search';
      case 'library':
        return r.tab ? `#library?tab=${encodeURIComponent(r.tab)}` : '#library';
      case 'playlists':
        return '#playlists';
      case 'playlist':
        return `#playlist/${encodeURIComponent(r.id)}`;
      case 'favourites':
        return '#favourites';
      case 'upload':
        return '#upload';
      case 'settings':
        return '#settings';
      case 'yt_collection':
        return `#yt/${encodeURIComponent(r.collection.kind)}/${encodeURIComponent(r.collection.id)}`;
      default:
        return '#home';
    }
  };

  const navigate = React.useCallback((next: PageRoute) => {
    setRouteState((prev) => {
      historyStackRef.current = [...historyStackRef.current.slice(-24), prev];
      return next;
    });
    if (typeof window !== 'undefined') {
      try {
        window.history.pushState({ flixRoute: next }, '', routeToHash(next));
      } catch {
        // ignore history errors
      }
    }
  }, []);

  const goBack = React.useCallback(() => {
    if (typeof window !== 'undefined' && historyStackRef.current.length > 0) {
      const prev = historyStackRef.current[historyStackRef.current.length - 1];
      historyStackRef.current = historyStackRef.current.slice(0, -1);
      setRouteState(prev);
      try {
        window.history.replaceState({ flixRoute: prev }, '', routeToHash(prev));
      } catch {
        // ignore
      }
      return;
    }
    setRouteState({ name: 'home' });
  }, []);

  // Sync browser Back/Forward buttons with in-app route without restarting audio
  useEffect(() => {
    if (typeof window === 'undefined') return;
    const onPop = (e: PopStateEvent) => {
      const st = e.state?.flixRoute as PageRoute | undefined;
      if (st && typeof st.name === 'string') {
        setRouteState(st);
        return;
      }
      const hash = window.location.hash.replace(/^#/, '');
      if (!hash || hash === 'home') setRouteState({ name: 'home' });
      else if (hash.startsWith('library')) {
        const sp = new URLSearchParams(hash.split('?')[1] || '');
        setRouteState({ name: 'library', tab: sp.get('tab') || undefined });
      } else if (hash.startsWith('search')) {
        const sp = new URLSearchParams(hash.split('?')[1] || '');
        setRouteState({ name: 'search', query: sp.get('q') || undefined });
      } else if (hash === 'playlists') setRouteState({ name: 'playlists' });
      else if (hash.startsWith('playlist/')) setRouteState({ name: 'playlist', id: decodeURIComponent(hash.slice(9)) });
      else if (hash === 'favourites') setRouteState({ name: 'favourites' });
      else if (hash === 'upload') setRouteState({ name: 'upload' });
      else if (hash === 'settings') setRouteState({ name: 'settings' });
    };
    window.addEventListener('popstate', onPop);
    return () => window.removeEventListener('popstate', onPop);
  }, []);

  // Restore initial route from hash on reload
  useEffect(() => {
    if (typeof window === 'undefined') return;
    const hash = window.location.hash.replace(/^#/, '');
    if (!hash || hash === 'home') return;
    if (hash.startsWith('library')) {
      const sp = new URLSearchParams(hash.split('?')[1] || '');
      setRouteState({ name: 'library', tab: sp.get('tab') || undefined });
    } else if (hash.startsWith('search')) {
      const sp = new URLSearchParams(hash.split('?')[1] || '');
      setRouteState({ name: 'search', query: sp.get('q') || undefined });
    } else if (hash === 'playlists') setRouteState({ name: 'playlists' });
    else if (hash.startsWith('playlist/')) setRouteState({ name: 'playlist', id: decodeURIComponent(hash.slice(9)) });
    else if (hash === 'favourites') setRouteState({ name: 'favourites' });
    else if (hash === 'upload') setRouteState({ name: 'upload' });
    else if (hash === 'settings') setRouteState({ name: 'settings' });
  }, []);

  const setRoute = navigate;

  useEffect(() => {
    setVideoHost(videoHostRef.current);
  }, [setVideoHost, nowPlayingOpen]);

  if (!ready) {
    return <SplashLoader ready={false} />;
  }

  if (!account) {
    return (
      <>
        <SplashLoader ready={ready} />
        <AuthScreen />
      </>
    );
  }

  const navItems: { id: PageRoute['name']; label: string; icon: React.ReactNode }[] =
    mode === 'movies'
      ? [
          { id: 'home', label: 'Home', icon: <Home className="w-4 h-4" /> },
          { id: 'library', label: 'Explore', icon: <FolderOpen className="w-4 h-4" /> },
          { id: 'favourites', label: 'Favourites', icon: <Heart className="w-4 h-4" /> },
          { id: 'upload', label: 'Upload', icon: <Upload className="w-4 h-4" /> },
          { id: 'settings', label: 'Settings', icon: <Settings className="w-4 h-4" /> },
        ]
      : [
          { id: 'home', label: 'Home', icon: <Home className="w-4 h-4" /> },
          { id: 'library', label: 'Library', icon: <Library className="w-4 h-4" /> },
          { id: 'playlists', label: 'Playlists', icon: <ListMusic className="w-4 h-4" /> },
          { id: 'favourites', label: 'Favourites', icon: <Heart className="w-4 h-4" /> },
          { id: 'upload', label: 'Upload', icon: <Upload className="w-4 h-4" /> },
          { id: 'settings', label: 'Settings', icon: <Settings className="w-4 h-4" /> },
        ];

  const onAddToPlaylist = (t: Track) => setPlaylistModalTracks([t]);

  return (
    <div className="min-h-screen flex bg-[#0d0b14] text-[#f4f1fa]">
      <SplashLoader ready={ready} />
      {/* Desktop Sidebar */}
      <aside className="hidden md:flex w-[228px] shrink-0 flex-col border-r border-[#242130]/70 bg-[#09080e] px-4 py-6 sticky top-0 h-screen">
        {/* Minimal Geometric Brand Mark — matches AuthScreen */}
        <div
          onClick={() => setRoute({ name: 'home' })}
          className="flex items-center gap-3 px-2.5 mb-8 cursor-pointer select-none"
        >
          <img
            src="/favicon.svg"
            alt=""
            className="h-7 w-7 rounded-lg shrink-0 shadow-md shadow-violet-950/40"
          />
          <span className="font-display text-[17px] font-bold tracking-[-0.02em] text-[#f4f1fa]">
            Flixisx
          </span>
        </div>

        {/* Minimal Underlined Mode Switcher */}
        {ENABLE_MOVIES_SECTION && (
          <div className="flex items-center gap-5 px-2.5 border-b border-[#242130]/80 mb-6">
            {(['music', 'movies'] as const).map((m) => (
              <button
                key={m}
                onClick={() => {
                  setMode(m);
                  setRoute({ name: 'home' });
                }}
                className={`relative pb-2.5 text-[13px] font-medium flex items-center gap-1.5 transition-colors cursor-pointer ${
                  mode === m ? 'text-[#f4f1fa]' : 'text-[#8e879e] hover:text-[#f4f1fa]'
                }`}
              >
                {mode === m && (
                  <motion.span
                    layoutId="modePill"
                    transition={{ type: 'spring', stiffness: 450, damping: 36 }}
                    className="absolute inset-x-0 -bottom-[1px] h-[2px] bg-[#2dd4bf]"
                  />
                )}
                {m === 'music' ? <Music2 className="w-3.5 h-3.5" /> : <Film className="w-3.5 h-3.5" />}
                {m === 'music' ? 'Music' : 'Movies'}
              </button>
            ))}
          </div>
        )}

        <nav className="space-y-0.5 flex-1">
          {navItems.map((item) => {
            const active =
              route.name === item.id ||
              (item.id === 'playlists' && route.name === 'playlist');
            return (
              <button
                key={item.id}
                onClick={() => setRoute({ name: item.id } as PageRoute)}
                className={`relative w-full flex items-center gap-3 rounded-lg px-2.5 py-2 text-[13px] font-medium transition-colors cursor-pointer ${
                  active ? 'text-[#f4f1fa] bg-[#171422]/90' : 'text-[#8e879e] hover:text-[#f4f1fa] hover:bg-[#171422]/45'
                }`}
              >
                {active && (
                  <motion.span
                    layoutId="activeNav"
                    transition={{ type: 'spring', stiffness: 420, damping: 34 }}
                    className="absolute left-0 top-1.5 bottom-1.5 w-[2px] rounded-full bg-[#2dd4bf]"
                  />
                )}
                <span className={active ? 'text-[#2dd4bf]' : ''}>{item.icon}</span>
                {item.label}
              </button>
            );
          })}
        </nav>

        {/* Quiet Upload Action */}
        <button
          onClick={() => setRoute({ name: 'upload' })}
          className="mt-4 w-full inline-flex items-center justify-center gap-2 rounded-lg border border-[#242130] bg-[#13101d] hover:bg-[#171422] hover:border-[#3c364a] py-2.5 text-[13px] font-medium text-[#f4f1fa] transition-colors cursor-pointer"
        >
          <CloudUpload className="w-4 h-4 text-[#8e879e]" />
          Upload media
        </button>
      </aside>

      {/* Main Content */}
      <div className="flex-1 min-w-0 flex flex-col">
        {/* Mobile Header */}
        <header className="md:hidden flex items-center justify-between px-4 py-3 border-b border-[#242130]/70 bg-[#09080e]/95 backdrop-blur-xl sticky top-0 z-30">
          <div className="flex items-center gap-2.5">
            <img src="/favicon.svg" alt="" className="h-6 w-6 rounded-md shrink-0" />
            <span className="font-display font-bold text-[#f4f1fa] tracking-[-0.02em]">Flixisx</span>
          </div>
          <div className="flex items-center gap-2">
            {ENABLE_MOVIES_SECTION && (
              <button
                onClick={() => setMode(mode === 'music' ? 'movies' : 'music')}
                className="px-3 py-1 rounded-md bg-[#171422] border border-[#242130] text-xs font-medium text-[#f4f1fa] flex items-center gap-1.5"
              >
                {mode === 'music' ? <Music2 className="w-3.5 h-3.5 text-[#2dd4bf]" /> : <Film className="w-3.5 h-3.5 text-[#d2bbff]" />}
                {mode === 'music' ? 'Music' : 'Movies'}
              </button>
            )}
            <button
              onClick={() => setRoute({ name: 'settings' })}
              className="p-2 rounded-md bg-[#171422] border border-[#242130] text-[#8e879e]"
              aria-label="Settings"
            >
              <Settings className="w-4 h-4" />
            </button>
          </div>
        </header>

        <main className="flex-1 w-full px-4 sm:px-6 lg:px-8 py-6 pb-36 md:pb-28">
          <AnimatePresence mode="wait" initial={false}>
            <motion.div
              key={`${mode}-${route.name}-${route.name === 'playlist' ? route.id : route.name === 'yt_collection' ? route.collection.id : ''}`}
              initial={{ opacity: 0, y: 12 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, y: -8 }}
              transition={{ duration: 0.22, ease: [0.22, 1, 0.36, 1] }}
            >
              {route.name === 'home' && <HomeView navigate={setRoute} onAddToPlaylist={onAddToPlaylist} />}
              {route.name === 'search' && (
                <SearchView initialQuery={route.query} navigate={setRoute} onAddToPlaylist={onAddToPlaylist} />
              )}
              {route.name === 'library' && (
                <LibraryView
                  initialTab={route.tab}
                  onTabChange={(t) => {
                    const next: PageRoute = { name: 'library', tab: t };
                    setRouteState(next);
                    if (typeof window !== 'undefined') {
                      try {
                        window.history.replaceState({ flixRoute: next }, '', routeToHash(next));
                      } catch {
                        // ignore
                      }
                    }
                  }}
                  navigate={setRoute}
                  onAddToPlaylist={onAddToPlaylist}
                />
              )}
              {route.name === 'playlists' && <PlaylistsView navigate={setRoute} />}
              {route.name === 'playlist' && (
                <PlaylistDetailView id={route.id} navigate={setRoute} onAddToPlaylist={onAddToPlaylist} />
              )}
              {route.name === 'favourites' && <FavouritesView navigate={setRoute} onAddToPlaylist={onAddToPlaylist} />}
              {route.name === 'upload' && <UploadView />}
              {route.name === 'settings' && <SettingsView navigate={setRoute} />}
              {route.name === 'yt_collection' && (
                <YouTubeCollectionView
                  collection={route.collection}
                  onBack={goBack}
                  navigate={setRoute}
                  onAddToPlaylist={onAddToPlaylist}
                />
              )}
            </motion.div>
          </AnimatePresence>
        </main>
      </div>

      {/* Persistent Bottom Player Bar */}
      <AnimatePresence>
      {current && (
        <motion.div
          initial={{ y: 80, opacity: 0 }}
          animate={{ y: 0, opacity: 1 }}
          exit={{ y: 80, opacity: 0 }}
          transition={{ type: 'spring', stiffness: 360, damping: 32 }}
          onClick={() => setNowPlayingOpen(true)}
          className="fixed bottom-14 md:bottom-0 left-0 md:left-[228px] right-0 z-40 border-t border-[#242130]/90 bg-[#09080e]/95 backdrop-blur-2xl px-4 py-2.5 cursor-pointer"
        >
          {/* Thin top progress edge on mobile */}
          {duration > 0 && (
            <div className="md:hidden absolute top-0 left-0 right-0 h-[2px] bg-[#242130]">
              <div
                className="h-full bg-[#2dd4bf] transition-[width] duration-300"
                style={{ width: `${Math.min(100, (position / duration) * 100)}%` }}
              />
            </div>
          )}

          <div className="w-full grid grid-cols-[1fr_auto] md:grid-cols-[1fr_minmax(340px,500px)_1fr] items-center gap-3 md:gap-6">
            {/* Left: Animated artwork + crossfading track metadata */}
            <div className="flex items-center gap-3.5 min-w-0">
              <div className="relative shrink-0">
                <AnimatePresence mode="wait" initial={false}>
                  <motion.div
                    key={current._id}
                    initial={{ opacity: 0, scale: 0.9 }}
                    animate={{ opacity: 1, scale: 1 }}
                    exit={{ opacity: 0, scale: 0.9 }}
                    transition={{ duration: 0.22, ease: [0.22, 1, 0.36, 1] }}
                  >
                    <CoverArt track={current} className="w-12 h-12 rounded-lg shadow-lg shadow-black/50" />
                  </motion.div>
                </AnimatePresence>
                {playing && (
                  <span className="absolute inset-0 rounded-lg bg-black/35 flex items-center justify-center pointer-events-none">
                    <EqualizerBars />
                  </span>
                )}
              </div>
              <AnimatePresence mode="wait" initial={false}>
                <motion.div
                  key={current._id}
                  initial={{ opacity: 0, y: 4 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={{ opacity: 0, y: -4 }}
                  transition={{ duration: 0.18 }}
                  className="min-w-0 flex-1"
                >
                  <p className="text-[13px] font-semibold text-[#f4f1fa] truncate leading-snug">{current.title}</p>
                  <p className="text-[12px] text-[#8e879e] truncate mt-0.5">{current.artist}</p>
                </motion.div>
              </AnimatePresence>
              <motion.button
                whileTap={{ scale: 0.82 }}
                onClick={(e) => {
                  e.stopPropagation();
                  void toggleFavSong(current);
                }}
                className="hidden sm:inline-flex p-2 rounded-lg hover:bg-[#171422] transition cursor-pointer"
                aria-label="Toggle favourite"
              >
                <Heart className={`w-4 h-4 transition-colors ${isFavSong(current) ? 'fill-[#2dd4bf] text-[#2dd4bf]' : 'text-[#8e879e]'}`} />
              </motion.button>
            </div>

            {/* Center: Transport & Scrub Bar */}
            <div className="flex flex-col items-center gap-1.5" onClick={(e) => e.stopPropagation()}>
              <div className="flex items-center gap-1.5 sm:gap-3.5">
                <motion.button
                  whileTap={{ scale: 0.88 }}
                  onClick={toggleShuffle}
                  className={`hidden md:inline-flex relative w-8 h-8 items-center justify-center rounded-full border transition cursor-pointer ${
                    shuffle
                      ? 'bg-[#2dd4bf]/15 border-[#2dd4bf]/35 text-[#2dd4bf]'
                      : 'border-transparent text-[#8e879e] hover:text-[#f4f1fa] hover:bg-white/[0.06]'
                  }`}
                  aria-label="Shuffle"
                >
                  <Shuffle className="w-3.5 h-3.5" />
                </motion.button>
                <motion.button
                  whileHover={{ scale: 1.06 }}
                  whileTap={{ scale: 0.88 }}
                  onClick={prevTrack}
                  className="hidden sm:inline-flex w-8 h-8 items-center justify-center rounded-full bg-white/[0.05] hover:bg-white/[0.12] border border-white/[0.08] text-[#f4f1fa] transition cursor-pointer"
                  aria-label="Previous"
                >
                  <SkipBack className="w-3.5 h-3.5 fill-current/20" />
                </motion.button>
                <motion.button
                  whileHover={{ scale: 1.07 }}
                  whileTap={{ scale: 0.9 }}
                  onClick={togglePlay}
                  className="w-10 h-10 rounded-full bg-[#f4f1fa] text-[#09080e] flex items-center justify-center shadow-[0_6px_22px_rgba(244,241,250,0.2),inset_0_1px_0_rgba(255,255,255,0.9)] cursor-pointer"
                  aria-label={playing ? 'Pause' : 'Play'}
                >
                  <AnimatePresence mode="wait" initial={false}>
                    {buffering ? (
                      <motion.span key="buf" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }}>
                        <Loader2 className="w-4 h-4 animate-spin" />
                      </motion.span>
                    ) : playing ? (
                      <motion.span key="pause" initial={{ opacity: 0, scale: 0.7 }} animate={{ opacity: 1, scale: 1 }} exit={{ opacity: 0, scale: 0.7 }} transition={{ duration: 0.12 }}>
                        <Pause className="w-4 h-4 fill-current" />
                      </motion.span>
                    ) : (
                      <motion.span key="play" initial={{ opacity: 0, scale: 0.7 }} animate={{ opacity: 1, scale: 1 }} exit={{ opacity: 0, scale: 0.7 }} transition={{ duration: 0.12 }}>
                        <Play className="w-4 h-4 fill-current ml-0.5" />
                      </motion.span>
                    )}
                  </AnimatePresence>
                </motion.button>
                <motion.button
                  whileHover={{ scale: 1.06 }}
                  whileTap={{ scale: 0.88 }}
                  onClick={nextTrack}
                  className="w-8 h-8 inline-flex items-center justify-center rounded-full bg-white/[0.05] hover:bg-white/[0.12] border border-white/[0.08] text-[#f4f1fa] transition cursor-pointer"
                  aria-label="Next"
                >
                  <SkipForward className="w-3.5 h-3.5 fill-current/20" />
                </motion.button>
                <motion.button
                  whileTap={{ scale: 0.88 }}
                  onClick={toggleRepeat}
                  className={`hidden md:inline-flex relative w-8 h-8 items-center justify-center rounded-full border transition cursor-pointer ${
                    repeat
                      ? 'bg-[#2dd4bf]/15 border-[#2dd4bf]/35 text-[#2dd4bf]'
                      : 'border-transparent text-[#8e879e] hover:text-[#f4f1fa] hover:bg-white/[0.06]'
                  }`}
                  aria-label="Repeat"
                >
                  <Repeat className="w-3.5 h-3.5" />
                </motion.button>
              </div>
              <div className="hidden md:flex items-center gap-2.5 w-full">
                <span className="font-mono-num text-[11px] text-[#8e879e] w-9 text-right">{fmtTime(position)}</span>
                <ScrubBar position={position} duration={duration} onSeek={seek} ariaLabel="Playback progress" />
                <span className="font-mono-num text-[11px] text-[#8e879e] w-9">{fmtTime(duration)}</span>
              </div>
            </div>

            {/* Right: Queue badge, Volume & Expand */}
            <div className="hidden md:flex items-center justify-end gap-2.5" onClick={(e) => e.stopPropagation()}>
              <button
                onClick={() => setNowPlayingOpen(true)}
                className="inline-flex items-center gap-1.5 rounded-lg border border-[#242130] bg-[#13101d] hover:bg-[#171422] px-2.5 py-1 text-[11px] font-mono-num text-[#8e879e] hover:text-[#f4f1fa] transition cursor-pointer"
                title="Open queue"
              >
                <ListMusic className="w-3.5 h-3.5 text-[#2dd4bf]" />
                {queue.length}
              </button>
              <Volume2 className="w-4 h-4 text-[#8e879e] shrink-0 ml-1" />
              <input
                type="range"
                min={0}
                max={1}
                step={0.05}
                value={volume}
                onChange={(e) => setVolume(Number(e.target.value))}
                className="flix-range flix-range-violet w-24"
                aria-label="Volume"
              />
              <button
                onClick={() => setNowPlayingOpen(true)}
                className="p-2 rounded-lg hover:bg-[#171422] text-[#8e879e] hover:text-[#f4f1fa] transition cursor-pointer"
                title="Open Now Playing"
                aria-label="Open Now Playing"
              >
                <Maximize2 className="w-4 h-4" />
              </button>
            </div>
          </div>
        </motion.div>
      )}
      </AnimatePresence>

      {/* Mobile Bottom Nav */}
      <nav className="md:hidden fixed bottom-0 left-0 right-0 z-40 h-14 border-t border-[#242130]/90 bg-[#09080e]/95 backdrop-blur-xl flex items-center justify-around">
        {navItems.slice(0, 5).map((item) => {
          const active = route.name === item.id;
          return (
            <button
              key={item.id}
              onClick={() => setRoute({ name: item.id } as PageRoute)}
              className={`flex flex-col items-center gap-0.5 text-[10px] font-medium transition-colors ${
                active ? 'text-[#2dd4bf]' : 'text-[#8e879e]'
              }`}
            >
              {item.icon}
              <span>{item.label}</span>
            </button>
          );
        })}
      </nav>

      {/* Full-Screen Now Playing / Up Next / Video Modal */}
      <AnimatePresence>
      {nowPlayingOpen && current && (
        <motion.div
          initial={{ opacity: 0, y: '100%' }}
          animate={{ opacity: 1, y: 0 }}
          exit={{ opacity: 0, y: '100%' }}
          transition={{ type: 'spring', stiffness: 280, damping: 30 }}
          className="fixed inset-0 z-50 bg-[#09080e]/58 backdrop-blur-2xl backdrop-saturate-125 flex flex-col p-6 overflow-y-auto"
        >
          {/* Dynamic blurred artwork backdrop (tinted glass over the open page) */}
          {coverSrc(current) && (
            <div className="pointer-events-none fixed inset-0 overflow-hidden" aria-hidden="true">
              <motion.img
                key={`bg-${current._id}`}
                src={coverSrc(current)!}
                alt=""
                initial={{ opacity: 0 }}
                animate={{ opacity: 0.16 }}
                transition={{ duration: 0.8 }}
                className="w-full h-full object-cover blur-[100px] scale-125 saturate-150"
              />
              <div className="absolute inset-0 bg-gradient-to-b from-[#09080e]/40 via-[#09080e]/50 to-[#09080e]/72" />
            </div>
          )}

          <div className={`relative z-10 w-full mx-auto flex items-center justify-between mb-5 ${current.kind === 'video' ? 'max-w-[1600px]' : 'max-w-6xl'}`}>
            <motion.button
              whileTap={{ scale: 0.92 }}
              onClick={() => setNowPlayingOpen(false)}
              className="inline-flex items-center gap-2 px-3 py-2 rounded-xl bg-[#171422]/80 backdrop-blur hover:bg-[#1f1b2d] border border-white/10 text-[#f4f1fa] text-[13px] font-medium transition cursor-pointer"
              aria-label="Close Now Playing"
            >
              <ChevronDown className="w-4 h-4" />
              {current.kind === 'video' && <span className="hidden sm:inline">Back</span>}
            </motion.button>
            <div className="text-center min-w-0 px-3">
              <span className="text-[11px] font-medium uppercase tracking-[0.16em] text-[#2dd4bf] block">
                {current.kind === 'video' ? 'Theater Player' : playing ? 'Now Playing' : 'Paused'}
              </span>
              {current.album && (
                <span className="text-xs text-[#b8b1c6] truncate max-w-[300px] block mt-0.5">{current.album}</span>
              )}
            </div>
            <motion.button
              whileTap={{ scale: 0.85 }}
              onClick={() => void toggleFavSong(current)}
              className="p-2.5 rounded-xl bg-[#171422]/80 backdrop-blur hover:bg-[#1f1b2d] border border-white/10 transition cursor-pointer"
              aria-label="Toggle favourite"
            >
              <Heart className={`w-5 h-5 ${isFavSong(current) ? 'fill-[#2dd4bf] text-[#2dd4bf]' : 'text-[#f4f1fa]'}`} />
            </motion.button>
          </div>

          {current.kind === 'video' ? (
            (() => {
              const sameFolderVideos = videoTracks.filter((v) => v.folderId && v.folderId === current.folderId);
              const otherVideos = videoTracks.filter((v) => !v.folderId || v.folderId !== current.folderId);
              const orderedVideos = [...sameFolderVideos, ...otherVideos];
              const folderName = folders.find((f) => f._id === current.folderId)?.name || current.album || 'This folder';

              return (
                <div className="relative z-10 w-full max-w-[1600px] mx-auto flex-1 grid lg:grid-cols-[1fr_360px] xl:grid-cols-[1fr_400px] gap-6 items-start">
                  {/* Main Widescreen Drive Video Player */}
                  <div className="flex flex-col min-w-0">
                    <div className="relative w-full aspect-video rounded-2xl bg-black overflow-hidden border border-white/10 shadow-[0_32px_90px_-20px_rgba(0,0,0,0.9)]">
                      <div ref={videoHostRef} className="w-full h-full" />
                      {buffering && (
                        <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center bg-black/45">
                          <Loader2 className="w-8 h-8 animate-spin text-[#2dd4bf]" />
                          <span className="mt-2.5 text-[12px] font-medium text-[#b8b1c6]">Loading Drive video…</span>
                        </div>
                      )}
                    </div>
                    <div className="mt-5 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
                      <div className="min-w-0">
                        <h2 className="font-display text-xl sm:text-2xl font-bold tracking-[-0.02em] text-[#f4f1fa] leading-snug">
                          {current.title}
                        </h2>
                        <p className="text-[13px] text-[#8e879e] mt-1 flex flex-wrap items-center gap-2 font-mono-num">
                          <span className="text-[#2dd4bf] font-sans font-medium">{folderName}</span>
                          {current.duration > 0 && <span>· {fmtTime(current.duration)}</span>}
                          {current.size > 0 && <span>· {fmtSize(current.size)}</span>}
                        </p>
                      </div>
                      <div className="flex items-center gap-2 shrink-0 flex-wrap">
                        <button
                          onClick={() => skipBy(-skipSeconds)}
                          className="inline-flex items-center gap-1 px-2.5 py-2 rounded-lg bg-white/[0.06] hover:bg-white/[0.12] border border-white/10 text-[12px] font-mono-num text-[#f4f1fa] transition cursor-pointer"
                          title={`Back ${skipSeconds}s`}
                        >
                          <RotateCcw className="w-3.5 h-3.5" /> {skipSeconds}s
                        </button>
                        <button
                          onClick={() => skipBy(skipSeconds)}
                          className="inline-flex items-center gap-1 px-2.5 py-2 rounded-lg bg-white/[0.06] hover:bg-white/[0.12] border border-white/10 text-[12px] font-mono-num text-[#f4f1fa] transition cursor-pointer"
                          title={`Forward ${skipSeconds}s`}
                        >
                          {skipSeconds}s <RotateCw className="w-3.5 h-3.5" />
                        </button>
                        <label
                          className="inline-flex items-center gap-1.5 px-3 py-2 rounded-lg bg-white/[0.06] hover:bg-white/[0.12] border border-white/10 text-[12px] font-medium text-[#f4f1fa] transition cursor-pointer"
                          title="Load local .srt or .vtt subtitle file"
                        >
                          CC
                          <input
                            type="file"
                            accept=".srt,.vtt"
                            className="hidden"
                            onChange={async (e) => {
                              const file = e.target.files?.[0];
                              e.target.value = '';
                              if (!file) return;
                              const videoEl = videoHostRef.current?.querySelector('video');
                              if (!videoEl) return;
                              const raw = await file.text();
                              const isSrt = file.name.toLowerCase().endsWith('.srt');
                              const vtt = isSrt
                                ? 'WEBVTT\n\n' + raw.replace(/\r/g, '').replace(/(\d{2}:\d{2}:\d{2}),(\d{3})/g, '$1.$2')
                                : raw;
                              const url = URL.createObjectURL(new Blob([vtt], { type: 'text/vtt' }));
                              videoEl.querySelectorAll('track').forEach((t) => t.remove());
                              const tr = document.createElement('track');
                              tr.kind = 'subtitles';
                              tr.label = file.name.replace(/\.(srt|vtt)$/i, '');
                              tr.srclang = 'en';
                              tr.src = url;
                              tr.default = true;
                              videoEl.appendChild(tr);
                              if (videoEl.textTracks[0]) videoEl.textTracks[0].mode = 'showing';
                            }}
                          />
                        </label>
                        <motion.button
                          whileTap={{ scale: 0.9 }}
                          onClick={prevTrack}
                          className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-white/[0.06] hover:bg-white/[0.12] border border-white/10 text-[12px] font-medium text-[#f4f1fa] transition cursor-pointer"
                        >
                          <SkipBack className="w-3.5 h-3.5" /> Prev
                        </motion.button>
                        <motion.button
                          whileTap={{ scale: 0.9 }}
                          onClick={nextTrack}
                          className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-[#f4f1fa] hover:opacity-90 text-[12px] font-semibold text-[#09080e] transition cursor-pointer"
                        >
                          Next <SkipForward className="w-3.5 h-3.5" />
                        </motion.button>
                      </div>
                    </div>
                  </div>

                  {/* Video Sidebar: Current folder's videos first, then all other videos */}
                  <aside className="rounded-2xl bg-[#0d0b14]/75 backdrop-blur-xl border border-white/[0.08] p-4 flex flex-col max-h-[calc(100vh-140px)]">
                    <div className="flex items-center justify-between pb-3 mb-3 border-b border-white/[0.07]">
                      <h3 className="font-display text-[14px] font-semibold text-[#f4f1fa] truncate">
                        {folderName}
                      </h3>
                      <span className="font-mono-num text-[11px] text-[#8e879e] shrink-0">
                        {orderedVideos.length} videos
                      </span>
                    </div>

                    <div className="overflow-y-auto space-y-1.5 pr-1 no-scrollbar">
                      {sameFolderVideos.map((v, idx) => {
                        const active = v._id === current._id;
                        return (
                          <div
                            key={v._id}
                            onClick={() => playList(orderedVideos, idx)}
                            className={`group flex items-center gap-3 rounded-xl p-2 cursor-pointer transition-colors ${
                              active ? 'bg-[#2dd4bf]/12 border border-[#2dd4bf]/30' : 'border border-transparent hover:bg-white/[0.05]'
                            }`}
                          >
                            <div className="relative w-24 aspect-video rounded-md overflow-hidden bg-[#171422] shrink-0">
                              <CoverArt track={v} className="w-full h-full rounded-md" />
                              {active && playing && (
                                <span className="absolute inset-0 bg-black/45 flex items-center justify-center">
                                  <EqualizerBars />
                                </span>
                              )}
                            </div>
                            <div className="min-w-0 flex-1">
                              <p className={`text-[12px] font-medium line-clamp-2 leading-snug ${active ? 'text-[#2dd4bf]' : 'text-[#f4f1fa]'}`}>
                                {v.title}
                              </p>
                              <p className="font-mono-num text-[10px] text-[#8e879e] mt-1">
                                {v.duration > 0 ? fmtTime(v.duration) : folderName}
                              </p>
                            </div>
                          </div>
                        );
                      })}

                      {otherVideos.length > 0 && (
                        <>
                          <div className="pt-3 pb-1 px-1">
                            <p className="text-[10px] font-semibold uppercase tracking-[0.14em] text-[#5b556b]">
                              More videos ({otherVideos.length})
                            </p>
                          </div>
                          {otherVideos.map((v, idx) => {
                            const active = v._id === current._id;
                            const realIdx = sameFolderVideos.length + idx;
                            const vFolder = folders.find((f) => f._id === v.folderId)?.name || v.album || 'Drive';
                            return (
                              <div
                                key={v._id}
                                onClick={() => playList(orderedVideos, realIdx)}
                                className={`group flex items-center gap-3 rounded-xl p-2 cursor-pointer transition-colors ${
                                  active ? 'bg-[#2dd4bf]/12 border border-[#2dd4bf]/30' : 'border border-transparent hover:bg-white/[0.05]'
                                }`}
                              >
                                <div className="relative w-24 aspect-video rounded-md overflow-hidden bg-[#171422] shrink-0">
                                  <CoverArt track={v} className="w-full h-full rounded-md" />
                                  {active && playing && (
                                    <span className="absolute inset-0 bg-black/45 flex items-center justify-center">
                                      <EqualizerBars />
                                    </span>
                                  )}
                                </div>
                                <div className="min-w-0 flex-1">
                                  <p className={`text-[12px] font-medium line-clamp-2 leading-snug ${active ? 'text-[#2dd4bf]' : 'text-[#f4f1fa]'}`}>
                                    {v.title}
                                  </p>
                                  <p className="text-[10px] text-[#8e879e] truncate mt-1">
                                    {vFolder}{v.duration > 0 ? ` · ${fmtTime(v.duration)}` : ''}
                                  </p>
                                </div>
                              </div>
                            );
                          })}
                        </>
                      )}
                    </div>
                  </aside>
                </div>
              );
            })()
          ) : (
          <div className="relative z-10 max-w-6xl w-full mx-auto grid lg:grid-cols-[1.05fr_0.95fr] gap-10 lg:gap-14 items-center flex-1">
            <div className="flex flex-col items-center">
                <AnimatePresence mode="wait" initial={false}>
                  <motion.div
                    key={current._id}
                    initial={{ opacity: 0, scale: 0.92 }}
                    animate={{ opacity: 1, scale: playing ? 1 : 0.94 }}
                    exit={{ opacity: 0, scale: 0.92 }}
                    transition={{ type: 'spring', stiffness: 260, damping: 26 }}
                    className="mb-7"
                  >
                    <CoverArt track={current} className="w-64 h-64 sm:w-[340px] sm:h-[340px] rounded-2xl shadow-[0_32px_80px_-20px_rgba(0,0,0,0.85)] ring-1 ring-white/10" />
                  </motion.div>
                </AnimatePresence>

              <AnimatePresence mode="wait" initial={false}>
                <motion.div
                  key={`meta-${current._id}`}
                  initial={{ opacity: 0, y: 8 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={{ opacity: 0, y: -6 }}
                  transition={{ duration: 0.22 }}
                  className="text-center max-w-md"
                >
                  <h2 className="font-display text-2xl sm:text-[28px] font-bold tracking-[-0.025em] text-[#f4f1fa] leading-tight">
                    {current.title}
                  </h2>
                  <p className="text-[14px] text-[#b8b1c6] mt-1.5">{current.artist}</p>
                </motion.div>
              </AnimatePresence>

              <div className="w-full max-w-md mt-7 space-y-2">
                <div className="flex items-center">
                  <ScrubBar
                    position={position}
                    duration={duration}
                    onSeek={seek}
                    thick
                    gradient
                    ariaLabel="Seek position"
                  />
                </div>
                <div className="flex justify-between font-mono-num text-[11px] text-[#b8b1c6]">
                  <span>{fmtTime(position)}</span>
                  <span>{fmtTime(duration)}</span>
                </div>
              </div>

              <div className="flex items-center gap-4 sm:gap-5 mt-5">
                <motion.button
                  whileTap={{ scale: 0.88 }}
                  onClick={toggleShuffle}
                  className={`relative w-10 h-10 inline-flex items-center justify-center rounded-full border transition cursor-pointer ${
                    shuffle
                      ? 'bg-[#2dd4bf]/15 border-[#2dd4bf]/40 text-[#2dd4bf]'
                      : 'bg-white/[0.04] border-white/[0.08] text-[#b8b1c6] hover:text-[#f4f1fa] hover:bg-white/[0.1]'
                  }`}
                  aria-label="Shuffle"
                >
                  <Shuffle className="w-4 h-4" />
                </motion.button>
                <motion.button
                  whileHover={{ scale: 1.06 }}
                  whileTap={{ scale: 0.88 }}
                  onClick={prevTrack}
                  className="w-11 h-11 inline-flex items-center justify-center rounded-full bg-white/[0.08] hover:bg-white/[0.15] border border-white/[0.12] text-[#f4f1fa] backdrop-blur transition cursor-pointer"
                  aria-label="Previous"
                >
                  <SkipBack className="w-5 h-5 fill-current/25" />
                </motion.button>
                <motion.button
                  whileHover={{ scale: 1.06 }}
                  whileTap={{ scale: 0.88 }}
                  onClick={() => skipBy(-skipSeconds)}
                  className="relative w-10 h-10 inline-flex items-center justify-center rounded-full bg-white/[0.06] hover:bg-white/[0.14] border border-white/[0.1] text-[#f4f1fa] backdrop-blur transition cursor-pointer"
                  aria-label={`Back ${skipSeconds} seconds`}
                  title={`Back ${skipSeconds}s`}
                >
                  <RotateCcw className="w-4 h-4" />
                  <span className="absolute -bottom-1 text-[9px] font-mono-num font-bold text-[#2dd4bf] bg-[#09080e]/90 px-1 rounded">
                    {skipSeconds}
                  </span>
                </motion.button>
                <motion.button
                  whileHover={{ scale: 1.06 }}
                  whileTap={{ scale: 0.9 }}
                  onClick={togglePlay}
                  className="w-[72px] h-[72px] rounded-full bg-[#f4f1fa] text-[#09080e] flex items-center justify-center shadow-[0_14px_38px_rgba(244,241,250,0.24),inset_0_1px_0_rgba(255,255,255,0.95)] cursor-pointer"
                  aria-label={playing ? 'Pause' : 'Play'}
                >
                  <AnimatePresence mode="wait" initial={false}>
                    {playing ? (
                      <motion.span key="mp" initial={{ opacity: 0, scale: 0.7 }} animate={{ opacity: 1, scale: 1 }} exit={{ opacity: 0, scale: 0.7 }} transition={{ duration: 0.14 }}>
                        <Pause className="w-7 h-7 fill-current" />
                      </motion.span>
                    ) : (
                      <motion.span key="mplay" initial={{ opacity: 0, scale: 0.7 }} animate={{ opacity: 1, scale: 1 }} exit={{ opacity: 0, scale: 0.7 }} transition={{ duration: 0.14 }}>
                        <Play className="w-7 h-7 fill-current ml-0.5" />
                      </motion.span>
                    )}
                  </AnimatePresence>
                </motion.button>
                <motion.button
                  whileHover={{ scale: 1.06 }}
                  whileTap={{ scale: 0.88 }}
                  onClick={() => skipBy(skipSeconds)}
                  className="relative w-10 h-10 inline-flex items-center justify-center rounded-full bg-white/[0.06] hover:bg-white/[0.14] border border-white/[0.1] text-[#f4f1fa] backdrop-blur transition cursor-pointer"
                  aria-label={`Forward ${skipSeconds} seconds`}
                  title={`Forward ${skipSeconds}s`}
                >
                  <RotateCw className="w-4 h-4" />
                  <span className="absolute -bottom-1 text-[9px] font-mono-num font-bold text-[#2dd4bf] bg-[#09080e]/90 px-1 rounded">
                    {skipSeconds}
                  </span>
                </motion.button>
                <motion.button
                  whileHover={{ scale: 1.06 }}
                  whileTap={{ scale: 0.88 }}
                  onClick={nextTrack}
                  className="w-11 h-11 inline-flex items-center justify-center rounded-full bg-white/[0.08] hover:bg-white/[0.15] border border-white/[0.12] text-[#f4f1fa] backdrop-blur transition cursor-pointer"
                  aria-label="Next"
                >
                  <SkipForward className="w-5 h-5 fill-current/25" />
                </motion.button>
                <motion.button
                  whileTap={{ scale: 0.88 }}
                  onClick={toggleRepeat}
                  className={`relative w-10 h-10 inline-flex items-center justify-center rounded-full border transition cursor-pointer ${
                    repeat
                      ? 'bg-[#2dd4bf]/15 border-[#2dd4bf]/40 text-[#2dd4bf]'
                      : 'bg-white/[0.04] border-white/[0.08] text-[#b8b1c6] hover:text-[#f4f1fa] hover:bg-white/[0.1]'
                  }`}
                  aria-label="Repeat"
                >
                  <Repeat className="w-4 h-4" />
                </motion.button>
              </div>

              <div className="flex items-center gap-3 mt-6 w-56 rounded-full bg-white/[0.05] border border-white/[0.08] px-3.5 py-2 backdrop-blur">
                <Volume2 className="w-4 h-4 text-[#b8b1c6] shrink-0" />
                <div className="relative flex-1 flex items-center h-4">
                  <div className="absolute inset-x-0 h-[3px] rounded-full bg-white/[0.14] overflow-hidden pointer-events-none">
                    <div
                      className="h-full rounded-full bg-[#f4f1fa] transition-[width] duration-100"
                      style={{ width: `${Math.round(volume * 100)}%` }}
                    />
                  </div>
                  <input
                    type="range"
                    min={0}
                    max={1}
                    step={0.05}
                    value={volume}
                    onChange={(e) => setVolume(Number(e.target.value))}
                    className="flix-range flix-range-violet relative z-10 w-full"
                    aria-label="Volume"
                  />
                </div>
              </div>
            </div>

            {/* Up Next Queue (Sliding-window Auto-queue) */}
            <div className="rounded-2xl bg-[#0d0b14]/55 backdrop-blur-xl border border-white/[0.08] p-5 max-h-[520px] flex flex-col">
              <div className="flex items-center justify-between mb-4 pb-3 border-b border-white/[0.07]">
                <div className="flex items-center gap-2.5">
                  <h3 className="font-display text-[15px] font-semibold text-[#f4f1fa] tracking-[-0.01em]">
                    Up next
                  </h3>
                  <span className="rounded-full bg-[#2dd4bf]/12 border border-[#2dd4bf]/25 px-2 py-0.5 text-[10px] font-medium text-[#2dd4bf]">
                    Auto-queue
                  </span>
                </div>
                <span className="font-mono-num text-[11px] text-[#8e879e]">
                  {queue.length} tracks
                </span>
              </div>
              <div className="overflow-y-auto space-y-1 pr-1 no-scrollbar">
                {queue.map((t, i) => {
                  const isCurrent = i === queueIndex;
                  return (
                    <div
                      key={`${t._id}-${i}`}
                      onClick={() => playList(queue, i)}
                      className={`group flex items-center gap-3 rounded-xl px-2.5 py-2 cursor-pointer transition-colors ${
                        isCurrent ? 'bg-white/[0.08]' : 'hover:bg-white/[0.04]'
                      }`}
                    >
                      <span className="w-5 text-center font-mono-num text-[11px] text-[#5b556b] shrink-0">
                        {isCurrent && playing ? <EqualizerBars /> : i + 1}
                      </span>
                      <CoverArt track={t} className="w-10 h-10 rounded-md" />
                      <div className="min-w-0 flex-1">
                        <p className={`text-[13px] font-medium truncate ${isCurrent ? 'text-[#2dd4bf]' : 'text-[#f4f1fa]'}`}>
                          {t.title}
                        </p>
                        <p className="text-[12px] text-[#8e879e] truncate">{t.artist}</p>
                      </div>
                      <span className="hidden sm:inline font-mono-num text-[11px] text-[#5b556b] mr-1">
                        {t.duration > 0 ? fmtTime(t.duration) : ''}
                      </span>
                      {!isCurrent && (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            removeFromQueue(i);
                          }}
                          className="p-1 rounded-full text-[#5b556b] hover:text-[#f4f1fa] hover:bg-white/10 opacity-0 group-hover:opacity-100 transition cursor-pointer"
                          title="Remove from queue"
                          aria-label="Remove from queue"
                        >
                          <X className="w-3.5 h-3.5" />
                        </button>
                      )}
                    </div>
                  );
                })}
                {queueLoading && (
                  <div className="flex items-center justify-center gap-2 py-4 text-[12px] text-[#8e879e]">
                    <Loader2 className="w-3.5 h-3.5 animate-spin text-[#2dd4bf]" />
                    Adding similar songs to queue…
                  </div>
                )}
              </div>
            </div>
          </div>
          )}
        </motion.div>
      )}
      </AnimatePresence>

      {playlistModalTracks && (
        <AddToPlaylistModal tracks={playlistModalTracks} onClose={() => setPlaylistModalTracks(null)} />
      )}

      {/* Toasts */}
      <div className="fixed top-4 right-4 z-50 space-y-2 pointer-events-none">
        <AnimatePresence>
          {toasts.map((t) => (
            <motion.div
              key={t.id}
              initial={{ opacity: 0, x: 40, scale: 0.94 }}
              animate={{ opacity: 1, x: 0, scale: 1 }}
              exit={{ opacity: 0, x: 40, scale: 0.94 }}
              transition={{ duration: 0.22, ease: [0.22, 1, 0.36, 1] }}
              className={`px-4 py-2.5 rounded-xl text-xs font-semibold shadow-xl border backdrop-blur-md ${
                t.kind === 'error'
                  ? 'bg-red-500/20 border-red-500/40 text-red-200'
                  : t.kind === 'success'
                  ? 'bg-emerald-500/20 border-emerald-500/40 text-emerald-200'
                  : 'bg-[#181426]/90 border-white/15 text-white'
              }`}
            >
              {t.message}
            </motion.div>
          ))}
        </AnimatePresence>
      </div>
    </div>
  );
}
