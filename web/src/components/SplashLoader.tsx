'use client';

import React, { useEffect, useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';

const LAUNCH_KEY = 'flixisx.session.launched';

function AnimatedFlixisxIcon({ size = 56 }: { size?: number }) {
  const bars = [
    { x: 4, baseY: 14, baseH: 10, minScale: 0.45, maxScale: 1.25, delay: 0 },
    { x: 9, baseY: 10, baseH: 14, minScale: 0.35, maxScale: 1.05, delay: 0.12 },
    { x: 14, baseY: 8, baseH: 16, minScale: 0.5, maxScale: 1.0, delay: 0.24 },
    { x: 19, baseY: 12, baseH: 12, minScale: 0.4, maxScale: 1.3, delay: 0.16 },
  ];

  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 32 32"
      width={size}
      height={size}
      className="drop-shadow-[0_14px_34px_rgba(116,51,233,0.35)]"
      aria-hidden="true"
    >
      <defs>
        <linearGradient id="flix-splash-brand" x1="0" y1="32%" x2="100%" y2="68%">
          <stop stopColor="#7433e9" />
          <stop offset="1" stopColor="#a21caf" />
        </linearGradient>
      </defs>
      <rect width="32" height="32" rx="9" fill="url(#flix-splash-brand)" />
      <g fill="white">
        {bars.map((b, i) => (
          <motion.rect
            key={i}
            x={b.x}
            y={b.baseY}
            width="3"
            height={b.baseH}
            rx="1"
            style={{ transformOrigin: `${b.x + 1.5}px 24px` }}
            animate={{ scaleY: [b.minScale, b.maxScale, b.minScale] }}
            transition={{
              duration: 0.9,
              repeat: Infinity,
              delay: b.delay,
              ease: 'easeInOut',
            }}
          />
        ))}
        <path d="M24 16v8l5-4z" />
      </g>
    </svg>
  );
}

export function SplashLoader({ ready }: { ready: boolean }) {
  const [visible, setVisible] = useState(true);
  const [isFirstLaunch, setIsFirstLaunch] = useState<boolean | null>(null);

  useEffect(() => {
    try {
      const seen = window.sessionStorage.getItem(LAUNCH_KEY) === '1';
      setIsFirstLaunch(!seen);
      if (!seen) window.sessionStorage.setItem(LAUNCH_KEY, '1');
    } catch {
      setIsFirstLaunch(true);
    }
  }, []);

  useEffect(() => {
    if (!ready || isFirstLaunch === null) return;
    const minDuration = isFirstLaunch ? 1450 : 420;
    const timer = window.setTimeout(() => setVisible(false), minDuration);
    return () => window.clearTimeout(timer);
  }, [ready, isFirstLaunch]);

  const first = isFirstLaunch !== false;

  return (
    <AnimatePresence>
      {visible && (
        <motion.div
          key="flixisx-splash"
          initial={{ opacity: 1 }}
          exit={{ opacity: 0, scale: 1.02 }}
          transition={{ duration: first ? 0.45 : 0.25, ease: [0.22, 1, 0.36, 1] }}
          className="fixed inset-0 z-[100] bg-[#09080e] flex flex-col items-center justify-center select-none"
          aria-live="polite"
          aria-label="Loading Flixisx"
        >
          <motion.div
            initial={{ opacity: 0, scale: 0.88 }}
            animate={{ opacity: 1, scale: 1 }}
            transition={{ duration: first ? 0.5 : 0.2, ease: [0.22, 1, 0.36, 1] }}
            className="flex flex-col items-center"
          >
            <AnimatedFlixisxIcon size={first ? 68 : 48} />

            {first && (
              <motion.div
                initial={{ opacity: 0, y: 8 }}
                animate={{ opacity: 1, y: 0 }}
                transition={{ delay: 0.16, duration: 0.45, ease: [0.22, 1, 0.36, 1] }}
                className="mt-5 text-center"
              >
                <p className="font-display text-2xl font-bold tracking-[-0.03em] text-[#f4f1fa]">
                  Flixisx
                </p>
                <p className="mt-1 text-[11px] font-medium uppercase tracking-[0.2em] text-[#8e879e]">
                  Personal Cloud
                </p>
              </motion.div>
            )}

            {/* Ultra-thin hairline teal progress rail */}
            <div className={`${first ? 'w-40 mt-7' : 'w-20 mt-5'} h-[2px] rounded-full bg-[#242130] overflow-hidden`}>
              <motion.div
                initial={{ x: '-100%' }}
                animate={{ x: '0%' }}
                transition={{ duration: first ? 1.35 : 0.4, ease: [0.22, 1, 0.36, 1] }}
                className="h-full w-full rounded-full bg-[#2dd4bf]"
              />
            </div>
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>
  );
}
