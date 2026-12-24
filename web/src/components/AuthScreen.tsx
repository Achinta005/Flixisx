'use client';

import React, { useEffect, useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import { Check, Loader2 } from 'lucide-react';
import { useFlixisx } from '@/context/FlixisxContext';

interface AuthSlide {
  src: string;
  fallback: string;
  title: string;
  subtitle: string;
  alt: string;
}

const SLIDES: AuthSlide[] = [
  {
    src: '/auth/slide-1.jpg',
    fallback: '/art/movies-1.webp',
    title: 'Late Night Archives',
    subtitle: 'Personal cinema from Drive & lossless audio.',
    alt: 'Moody brutalist concrete gallery at dusk with warm diagonal lightbeam',
  },
  {
    src: '/auth/slide-2.jpg',
    fallback: '/art/music-1.webp',
    title: 'Analog & Lossless',
    subtitle: 'Master-grade FLAC streaming with zero compression.',
    alt: 'Close-up editorial photograph of a matte black analog vinyl turntable',
  },
  {
    src: '/auth/slide-3.jpg',
    fallback: '/art/movies-2.webp',
    title: 'Midnight Screenings',
    subtitle: 'Curated private theater synced from Google Drive.',
    alt: 'Rainy midnight European arthouse cinema lobby with warm brass sconces',
  },
  {
    src: '/auth/slide-4.jpg',
    fallback: '/art/movies-3.webp',
    title: 'Quiet Sanctuary',
    subtitle: 'Unified YouTube Music & personal library across devices.',
    alt: 'Minimalist desert modernist glass house at blue-hour twilight',
  },
];

export function AuthScreen() {
  const { signIn, register, toast } = useFlixisx();
  const [isRegister, setIsRegister] = useState(false);
  const [fullName, setFullName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPass, setShowPass] = useState(false);
  const [keepSignedIn, setKeepSignedIn] = useState(true);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [slideIdx, setSlideIdx] = useState(0);
  const [brokenSlides, setBrokenSlides] = useState<Record<number, boolean>>({});

  useEffect(() => {
    const timer = window.setInterval(() => {
      setSlideIdx((prev) => (prev + 1) % SLIDES.length);
    }, 6500);
    return () => window.clearInterval(timer);
  }, []);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setErr(null);
    setBusy(true);
    try {
      if (isRegister) {
        await register(fullName.trim(), email.trim(), password);
        toast('Account created! Signing you in…', 'success');
        await signIn(email.trim(), password);
      } else {
        await signIn(email.trim(), password);
      }
    } catch (error: any) {
      setErr(error?.message || 'Authentication failed');
    } finally {
      setBusy(false);
    }
  }

  const activeSlide = SLIDES[slideIdx];

  return (
    <main className="min-h-screen lg:h-screen w-full flex flex-col lg:flex-row bg-[#0F0D18] text-[#F4F1FA] antialiased overflow-x-hidden lg:overflow-hidden selection:bg-[#2DD4BF]/20 selection:text-[#F4F1FA]">
      {/* LEFT SIDE (62% width): Borderless, non-selectable auto-sliding cinema showcase */}
      <section
        aria-hidden="true"
        className="relative w-full lg:w-[62%] min-h-[300px] sm:min-h-[380px] lg:h-full bg-[#09080E] overflow-hidden select-none pointer-events-none shrink-0"
      >
        {/* Full-bleed crossfading stills */}
        {SLIDES.map((slide, idx) => {
          const active = idx === slideIdx;
          const imgSrc = brokenSlides[idx] ? slide.fallback : slide.src;
          return (
            <motion.img
              key={slide.title}
              src={imgSrc}
              alt={slide.alt}
              draggable={false}
              onError={() => setBrokenSlides((prev) => ({ ...prev, [idx]: true }))}
              initial={false}
              animate={{
                opacity: active ? 1 : 0,
                scale: active ? 1.03 : 1,
              }}
              transition={{
                opacity: { duration: 1.1, ease: [0.22, 1, 0.36, 1] },
                scale: { duration: 7, ease: 'easeOut' },
              }}
              className="absolute inset-0 w-full h-full object-cover select-none brightness-[0.8] contrast-[1.06]"
            />
          );
        })}

        {/* Cinematic dim wash + soft edge-melting scrims — zero hard border */}
        <div className="absolute inset-0 bg-[#09080E]/32" />
        <div className="absolute inset-x-0 top-0 h-32 bg-gradient-to-b from-[#09080E]/75 to-transparent" />
        <div className="absolute inset-x-0 bottom-0 h-52 bg-gradient-to-t from-[#0F0D18] via-[#0F0D18]/55 to-transparent lg:from-[#09080E]/92 lg:via-[#09080E]/40" />
        <div className="hidden lg:block absolute inset-y-0 right-0 w-48 bg-gradient-to-r from-transparent via-[#0F0D18]/55 to-[#0F0D18]" />

        {/* Quiet top-left wordmark */}
        <div className="relative z-10 flex items-center gap-3 px-6 pt-6 lg:px-10 lg:pt-8">
          <img src="/favicon.svg" alt="" className="h-7 w-7 rounded-lg shrink-0 shadow-md shadow-black/40" />
          <span className="font-display text-[17px] font-bold tracking-[-0.02em] text-[#F4F1FA]">
            Flixisx
          </span>
        </div>

        {/* Quiet bottom-left two-line caption */}
        <div className="absolute inset-x-0 bottom-0 z-10 px-6 pb-8 lg:px-12 lg:pb-12">
          <AnimatePresence mode="wait" initial={false}>
            <motion.div
              key={activeSlide.title}
              initial={{ opacity: 0, y: 8 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, y: -6 }}
              transition={{ duration: 0.45, ease: [0.22, 1, 0.36, 1] }}
            >
              <p className="font-display text-[22px] sm:text-[26px] lg:text-[34px] leading-[1.15] font-bold tracking-[-0.025em] text-[#F4F1FA]">
                {activeSlide.title}
              </p>
              <p className="mt-1.5 text-[13px] lg:text-[14px] text-[#B8B1C6] tracking-[0.005em]">
                {activeSlide.subtitle}
              </p>
            </motion.div>
          </AnimatePresence>
        </div>
      </section>

      {/* RIGHT SIDE (38% width): Seamless matte obsidian auth column */}
      <section className="relative w-full lg:w-[38%] flex-1 lg:h-full bg-[#0F0D18] flex flex-col justify-between px-7 py-10 sm:px-10 lg:px-14 lg:py-12 overflow-y-auto">
        <div className="hidden lg:block" />

        <div className="w-full max-w-[380px] mx-auto my-auto">
          {/* Underlined tab switcher */}
          <div
            role="tablist"
            aria-label="Authentication mode"
            className="flex items-center gap-7 border-b border-[#242130] mb-9"
          >
            <button
              type="button"
              role="tab"
              aria-selected={!isRegister}
              onClick={() => {
                setIsRegister(false);
                setErr(null);
              }}
              className={`relative pb-3 text-[14px] font-medium transition-colors cursor-pointer ${
                !isRegister ? 'text-[#F4F1FA]' : 'text-[#8E879E] hover:text-[#F4F1FA]'
              }`}
            >
              Sign in
              {!isRegister && (
                <motion.span
                  layoutId="authTabLine"
                  transition={{ type: 'spring', stiffness: 450, damping: 36 }}
                  className="absolute inset-x-0 -bottom-[1px] h-[2px] bg-[#2DD4BF]"
                />
              )}
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={isRegister}
              onClick={() => {
                setIsRegister(true);
                setErr(null);
              }}
              className={`relative pb-3 text-[14px] font-medium transition-colors cursor-pointer ${
                isRegister ? 'text-[#F4F1FA]' : 'text-[#8E879E] hover:text-[#F4F1FA]'
              }`}
            >
              Create account
              {isRegister && (
                <motion.span
                  layoutId="authTabLine"
                  transition={{ type: 'spring', stiffness: 450, damping: 36 }}
                  className="absolute inset-x-0 -bottom-[1px] h-[2px] bg-[#2DD4BF]"
                />
              )}
            </button>
          </div>

          {/* Heading */}
          <AnimatePresence mode="wait" initial={false}>
            <motion.div
              key={isRegister ? 'reg-head' : 'login-head'}
              initial={{ opacity: 0, y: 6 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, y: -6 }}
              transition={{ duration: 0.18 }}
              className="mb-7"
            >
              <h1 className="font-display text-[26px] leading-[1.25] font-semibold tracking-[-0.015em] text-[#F4F1FA] mb-2">
                {isRegister ? 'Create your account' : 'Sign in to Flixisx'}
              </h1>
              <p className="text-[14px] leading-[1.5] text-[#8E879E]">
                {isRegister
                  ? 'Start streaming your personal music, movies, and Drive.'
                  : 'Enter your email and password to open your library.'}
              </p>
            </motion.div>
          </AnimatePresence>

          {/* Error Banner */}
          <AnimatePresence initial={false}>
            {err && (
              <motion.div
                initial={{ opacity: 0, height: 0, marginBottom: 0 }}
                animate={{ opacity: 1, height: 'auto', marginBottom: 16 }}
                exit={{ opacity: 0, height: 0, marginBottom: 0 }}
                transition={{ duration: 0.2 }}
                className="overflow-hidden"
              >
                <div className="rounded-lg bg-red-500/10 border border-red-500/30 px-3.5 py-2.5 text-[13px] text-red-300">
                  {err}
                </div>
              </motion.div>
            )}
          </AnimatePresence>

          {/* Form */}
          <motion.form layout onSubmit={submit} className="space-y-4">
            <AnimatePresence initial={false}>
              {isRegister && (
                <motion.div
                  key="fullname"
                  initial={{ opacity: 0, height: 0, y: -6 }}
                  animate={{ opacity: 1, height: 'auto', y: 0 }}
                  exit={{ opacity: 0, height: 0, y: -6 }}
                  transition={{ duration: 0.24, ease: [0.22, 1, 0.36, 1] }}
                  className="overflow-hidden"
                >
                  <div className="pb-1">
                    <label
                      htmlFor="auth-fullname"
                      className="block text-[12px] font-medium text-[#8E879E] mb-1.5"
                    >
                      Full name
                    </label>
                    <input
                      id="auth-fullname"
                      type="text"
                      required={isRegister}
                      value={fullName}
                      onChange={(e) => setFullName(e.target.value)}
                      placeholder="Your name"
                      className="w-full rounded-lg bg-[#171422] border border-[#2E293E] px-3.5 py-2.5 text-[14px] text-[#F4F1FA] placeholder:text-[#5B556B] focus:border-[#2DD4BF] focus:outline-none transition-colors"
                    />
                  </div>
                </motion.div>
              )}
            </AnimatePresence>

            <motion.div layout="position">
              <label
                htmlFor="auth-email"
                className="block text-[12px] font-medium text-[#8E879E] mb-1.5"
              >
                Email address
              </label>
              <input
                id="auth-email"
                type="email"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="name@domain.com"
                className="w-full rounded-lg bg-[#171422] border border-[#2E293E] px-3.5 py-2.5 text-[14px] text-[#F4F1FA] placeholder:text-[#5B556B] focus:border-[#2DD4BF] focus:outline-none transition-colors"
              />
            </motion.div>

            <motion.div layout="position">
              <label
                htmlFor="auth-password"
                className="block text-[12px] font-medium text-[#8E879E] mb-1.5"
              >
                Password
              </label>
              <div className="relative flex items-center">
                <input
                  id="auth-password"
                  type={showPass ? 'text' : 'password'}
                  required
                  minLength={6}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="••••••••••••"
                  className="w-full rounded-lg bg-[#171422] border border-[#2E293E] pl-3.5 pr-14 py-2.5 text-[14px] text-[#F4F1FA] placeholder:text-[#5B556B] focus:border-[#2DD4BF] focus:outline-none transition-colors"
                />
                <button
                  type="button"
                  onClick={() => setShowPass((v) => !v)}
                  className="absolute right-3.5 text-[12px] font-medium text-[#8E879E] hover:text-[#F4F1FA] transition-colors cursor-pointer"
                  aria-label={showPass ? 'Hide password' : 'Show password'}
                >
                  {showPass ? 'Hide' : 'Show'}
                </button>
              </div>
            </motion.div>

            <AnimatePresence initial={false}>
              {!isRegister && (
                <motion.div
                  key="helper-row"
                  initial={{ opacity: 0, height: 0 }}
                  animate={{ opacity: 1, height: 'auto' }}
                  exit={{ opacity: 0, height: 0 }}
                  transition={{ duration: 0.18 }}
                  className="overflow-hidden"
                >
                  <div className="flex items-center justify-between pt-1 pb-2">
                    <button
                      type="button"
                      role="checkbox"
                      aria-checked={keepSignedIn}
                      onClick={() => setKeepSignedIn((v) => !v)}
                      className="inline-flex items-center gap-2.5 cursor-pointer select-none"
                    >
                      <span
                        className={`h-4 w-4 rounded-[4px] border flex items-center justify-center transition-colors ${
                          keepSignedIn
                            ? 'bg-[#2DD4BF] border-[#2DD4BF] text-[#09080E]'
                            : 'bg-[#171422] border-[#2E293E] text-transparent'
                        }`}
                      >
                        <Check className="w-3 h-3 stroke-[3]" />
                      </span>
                      <span className="text-[13px] text-[#8E879E]">Keep me signed in</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => toast('Password reset is managed from your Flixisx server.', 'info')}
                      className="text-[13px] font-medium text-[#D2BBFF] underline underline-offset-4 hover:opacity-80 transition-opacity cursor-pointer"
                    >
                      Forgot password?
                    </button>
                  </div>
                </motion.div>
              )}
            </AnimatePresence>

            <motion.button
              layout="position"
              whileTap={{ scale: 0.99 }}
              type="submit"
              disabled={busy}
              className="w-full rounded-lg bg-[#F4F1FA] py-3 px-5 text-[14px] font-semibold text-[#0B0912] hover:opacity-90 active:opacity-85 transition-opacity disabled:opacity-60 flex items-center justify-center gap-2 cursor-pointer"
            >
              {busy && <Loader2 className="w-4 h-4 animate-spin" />}
              {isRegister ? 'Create account' : 'Sign in'}
            </motion.button>
          </motion.form>

          {/* Quiet divider */}
          <div className="relative flex items-center my-6">
            <div className="flex-grow border-t border-[#242130]" />
            <span className="mx-3 text-[11px] font-medium tracking-[0.1em] uppercase text-[#5B556B]">
              OR
            </span>
            <div className="flex-grow border-t border-[#242130]" />
          </div>

          {/* Secondary switch prompt */}
          <p className="text-center text-[13px] text-[#8E879E]">
            {isRegister ? 'Already have an account?' : 'New here?'}{' '}
            <button
              type="button"
              onClick={() => {
                setIsRegister((v) => !v);
                setErr(null);
              }}
              className="font-medium text-[#2DD4BF] hover:underline underline-offset-4 transition cursor-pointer"
            >
              {isRegister ? 'Sign in' : 'Create an account'}
            </button>
          </p>
        </div>

        <footer className="mt-8 text-center lg:text-left max-w-[380px] mx-auto w-full">
          <p className="text-[11px] tabular-nums tracking-[0.02em] text-[#5B556B]">
            Private cloud sync · Web &amp; Android
          </p>
        </footer>
      </section>
    </main>
  );
}
