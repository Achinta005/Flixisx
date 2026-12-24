'use client';

import React, { useEffect } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import { AlertTriangle, Trash2, X } from 'lucide-react';

export interface ConfirmOptions {
  title: string;
  description?: string;
  confirmLabel?: string;
  cancelLabel?: string;
  danger?: boolean;
}

export function ConfirmModal({
  open,
  options,
  onConfirm,
  onCancel,
}: {
  open: boolean;
  options: ConfirmOptions | null;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onCancel();
      else if (e.key === 'Enter') onConfirm();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onConfirm, onCancel]);

  const danger = options?.danger !== false;

  return (
    <AnimatePresence>
      {open && options && (
        <motion.div
          key="confirm-backdrop"
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={{ duration: 0.16 }}
          onClick={onCancel}
          className="fixed inset-0 z-[120] bg-black/65 backdrop-blur-sm flex items-center justify-center p-4"
        >
          <motion.div
            key="confirm-card"
            role="alertdialog"
            aria-modal="true"
            aria-labelledby="confirm-title"
            initial={{ opacity: 0, scale: 0.94, y: 10 }}
            animate={{ opacity: 1, scale: 1, y: 0 }}
            exit={{ opacity: 0, scale: 0.94, y: 8 }}
            transition={{ type: 'spring', stiffness: 420, damping: 32 }}
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-2xl bg-[#13101d] border border-[#242130] p-6 shadow-[0_28px_80px_-20px_rgba(0,0,0,0.85)]"
          >
            <div className="flex items-start justify-between gap-3 mb-4">
              <div
                className={`w-10 h-10 rounded-xl border flex items-center justify-center shrink-0 ${
                  danger
                    ? 'bg-red-500/12 border-red-500/25 text-red-400'
                    : 'bg-[#2dd4bf]/12 border-[#2dd4bf]/30 text-[#2dd4bf]'
                }`}
              >
                {danger ? <Trash2 className="w-5 h-5" /> : <AlertTriangle className="w-5 h-5" />}
              </div>
              <button
                type="button"
                onClick={onCancel}
                className="p-1.5 rounded-lg text-[#8e879e] hover:text-[#f4f1fa] hover:bg-[#1f1b2d] transition cursor-pointer"
                aria-label="Close"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <h3 id="confirm-title" className="font-display text-[17px] font-semibold tracking-[-0.015em] text-[#f4f1fa]">
              {options.title}
            </h3>
            {options.description && (
              <p className="mt-1.5 text-[13px] leading-relaxed text-[#8e879e]">
                {options.description}
              </p>
            )}

            <div className="mt-6 flex items-center justify-end gap-2.5">
              <motion.button
                whileTap={{ scale: 0.96 }}
                type="button"
                onClick={onCancel}
                className="px-4 py-2 rounded-lg border border-[#242130] bg-[#171422] hover:bg-[#1f1b2d] text-[13px] font-medium text-[#f4f1fa] transition cursor-pointer"
              >
                {options.cancelLabel || 'Cancel'}
              </motion.button>
              <motion.button
                whileTap={{ scale: 0.96 }}
                type="button"
                onClick={onConfirm}
                className={`px-4 py-2 rounded-lg text-[13px] font-semibold transition cursor-pointer ${
                  danger
                    ? 'bg-red-500 hover:bg-red-400 text-white shadow-lg shadow-red-950/50'
                    : 'bg-[#f4f1fa] hover:opacity-90 text-[#09080e]'
                }`}
              >
                {options.confirmLabel || 'Delete'}
              </motion.button>
            </div>
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>
  );
}
