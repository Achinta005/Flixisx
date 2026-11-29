---
name: Muxics
colors:
  surface: '#13131a'
  surface-dim: '#13131a'
  surface-bright: '#393841'
  surface-container-lowest: '#0e0e15'
  surface-container-low: '#1b1b22'
  surface-container: '#1f1f26'
  surface-container-high: '#2a2931'
  surface-container-highest: '#34343c'
  on-surface: '#e4e1ec'
  on-surface-variant: '#ccc3d7'
  inverse-surface: '#e4e1ec'
  inverse-on-surface: '#303038'
  outline: '#958da1'
  outline-variant: '#4a4455'
  surface-tint: '#d3bbff'
  primary: '#d3bbff'
  on-primary: '#3f008d'
  primary-container: '#6d28d9'
  on-primary-container: '#dac5ff'
  inverse-primary: '#7331df'
  secondary: '#5de6ff'
  on-secondary: '#00363e'
  secondary-container: '#00cbe6'
  on-secondary-container: '#00515d'
  tertiary: '#ffb1c7'
  on-tertiary: '#650031'
  tertiary-container: '#ae0059'
  on-tertiary-container: '#ffbdce'
  error: '#ffb4ab'
  on-error: '#690005'
  error-container: '#93000a'
  on-error-container: '#ffdad6'
  primary-fixed: '#ebddff'
  primary-fixed-dim: '#d3bbff'
  on-primary-fixed: '#250059'
  on-primary-fixed-variant: '#5b00c5'
  secondary-fixed: '#a2eeff'
  secondary-fixed-dim: '#2fd9f4'
  on-secondary-fixed: '#001f25'
  on-secondary-fixed-variant: '#004e5a'
  tertiary-fixed: '#ffd9e2'
  tertiary-fixed-dim: '#ffb1c7'
  on-tertiary-fixed: '#3f001c'
  on-tertiary-fixed-variant: '#8e0048'
  background: '#13131a'
  on-background: '#e4e1ec'
  surface-variant: '#34343c'
typography:
  display-lg:
    fontFamily: Plus Jakarta Sans
    fontSize: 40px
    fontWeight: '700'
    lineHeight: 48px
    letterSpacing: -0.02em
  display-lg-mobile:
    fontFamily: Plus Jakarta Sans
    fontSize: 28px
    fontWeight: '700'
    lineHeight: 36px
    letterSpacing: -0.02em
  headline-lg:
    fontFamily: Plus Jakarta Sans
    fontSize: 32px
    fontWeight: '700'
    lineHeight: 40px
    letterSpacing: -0.015em
  headline-lg-mobile:
    fontFamily: Plus Jakarta Sans
    fontSize: 24px
    fontWeight: '700'
    lineHeight: 32px
    letterSpacing: -0.015em
  headline-md:
    fontFamily: Plus Jakarta Sans
    fontSize: 24px
    fontWeight: '700'
    lineHeight: 32px
    letterSpacing: -0.01em
  headline-sm:
    fontFamily: Plus Jakarta Sans
    fontSize: 20px
    fontWeight: '600'
    lineHeight: 28px
    letterSpacing: -0.01em
  body-lg:
    fontFamily: Inter
    fontSize: 16px
    fontWeight: '400'
    lineHeight: 24px
  body-md:
    fontFamily: Inter
    fontSize: 14px
    fontWeight: '400'
    lineHeight: 20px
  label-lg:
    fontFamily: Inter
    fontSize: 14px
    fontWeight: '600'
    lineHeight: 20px
    letterSpacing: 0.01em
  label-md:
    fontFamily: Inter
    fontSize: 12px
    fontWeight: '500'
    lineHeight: 16px
    letterSpacing: 0.02em
  label-sm:
    fontFamily: Inter
    fontSize: 11px
    fontWeight: '500'
    lineHeight: 16px
    letterSpacing: 0.03em
rounded:
  sm: 0.25rem
  DEFAULT: 0.5rem
  md: 0.75rem
  lg: 1rem
  xl: 1.5rem
  full: 9999px
spacing:
  gutter: 1rem
  margin: 1.5rem
  space-xs: 0.25rem
  space-sm: 0.5rem
  space-md: 1rem
  space-lg: 1.5rem
  space-xl: 2rem
---

## Brand & Style

Muxics is a modern, premium dark-mode music client built around the promise *"Your music, your cloud."* The brand personality is atmospheric, tactile, and focused—designed for audiophiles and everyday listeners who want their personal cloud library to feel as effortless and immersive as a flagship streaming service.

The target audience values both visual polish and functional clarity: listeners who curate large libraries, scrub through lossless tracks, and switch seamlessly between mobile and desktop playback. The UI should evoke a sense of late-night studio immersion—calm, deep, and distraction-free, with moments of electric energy when interacting with active playback controls.

This design system blends **Dark Minimalism** with **Glassmorphism** and **High-Contrast Accents**:
- **Dark Minimalism:** Near-black canvases and restrained, high-legibility typography keep album artwork and waveforms as the visual focal point.
- **Glassmorphism:** Translucent, backdrop-blurred surfaces for persistent mini-players, bottom sheets, and floating navigation bars create spatial continuity over scrolling tracklists.
- **High-Contrast Accents:** A deep violet-to-magenta gradient and electric cyan highlights provide unmistakable interactive feedback without overwhelming the dark canvas.

## Colors

The color system is anchored in a deep, near-black dark mode (`#0B0B12`) that minimizes eye strain and lets album art and playback indicators stand out with clarity.

- **Primary (`#6D28D9` to `#DB2777`):** A deep violet-to-magenta gradient used for primary CTAs, active play/pause buttons, and featured hero highlights. When a solid fill is required (such as small icons or focus rings), use `#6D28D9`.
- **Secondary (`#22D3EE`):** Electric cyan reserved for real-time playback feedback—progress bars, audio waveforms, active queue indicators, and selected tab states.
- **Neutral Surfaces:**
  - Base Canvas: `#0B0B12`
  - Elevated Surface 1 (Cards, Tracklist Containers): `#15151F`
  - Elevated Surface 2 (Modals, Hover States, Input Fields): `#1E1E2B`
- **Text & Contrast:** Primary text uses crisp off-white (`#F8FAFC`) and secondary metadata uses muted slate (`#94A3B8`), ensuring all text and interactive controls meet or exceed **WCAG AA** contrast ratios against dark surfaces.

## Typography

The typographic hierarchy pairs **Plus Jakarta Sans** for expressive, bold titles with **Inter** for clean, legible body copy and metadata.

- **Headlines (`Plus Jakarta Sans`):** Used for album titles, playlist headers, and section titles. Tight negative letter-spacing (`-0.01em` to `-0.02em`) gives large titles a compact, editorial presence.
- **Body & UI (`Inter`):** Used for track names (`16px` / `body-lg`), artist names and descriptions (`14px` / `body-md`), and compact metadata (`12px` / `label-md`).
- **Tabular Numerals:** All track durations, timestamps, bitrate indicators, and queue counts must apply `font-variant-numeric: tabular-nums` so numbers align cleanly in vertical tracklists and never jitter during real-time playback.

## Layout & Spacing

This design system uses a **12-column fluid grid** anchored on an **8px (`0.5rem`) spacing rhythm**, ensuring consistent alignment across album grids, tracklists, and player controls.

- **Mobile (< 768px):** Single-column or 2-column album grid with `16px` (`1rem`) gutters and `16px`–`24px` outer margins. Persistent mini-player docks above the bottom navigation bar.
- **Tablet (768px – 1024px):** 8-column fluid grid with `24px` (`1.5rem`) outer margins. Side-by-side album art and tracklist layouts become available.
- **Desktop (> 1024px):** 12-column fluid grid with a persistent left navigation sidebar (`240px`–`280px`), `24px` (`1.5rem`) gutters, and a full-width bottom playback bar.

**Touch Targets:** All interactive elements—including play/pause buttons, tracklist rows, scrubber handles, and icon buttons—must maintain a minimum **44px × 44px** hit area, even when the visible icon is smaller (`20px`–`24px`).

## Elevation & Depth

Depth is communicated through **tonal surface layering**, **glassmorphism**, and **soft ambient shadows** rather than harsh borders.

- **Tonal Layers:**
  - Level 0 (`#0B0B12`): Primary app background.
  - Level 1 (`#15151F`): Album cards, playlist containers, and sidebar panels.
  - Level 2 (`#1E1E2B`): Hover states, active track rows, and dropdown menus.
- **Glassmorphism:** Persistent mini-players, bottom sheets, and floating modals use a semi-transparent `#15151F` fill (at `75%`–`85%` opacity) paired with `backdrop-filter: blur(20px)` and a subtle `1px` inner top highlight (`rgba(255, 255, 255, 0.08)`) to separate them cleanly from scrolling content underneath.
- **Ambient Shadows:** Floating cards and active player controls use diffused, low-opacity shadows tinted with deep violet or near-black (`0 12px 32px rgba(0, 0, 0, 0.45)`) to reinforce elevation without muddying the dark canvas.

## Shapes

The shape language is **rounded and approachable**, balancing sleek hardware-inspired curves with modern software softness.

- **Standard Cards & Containers (`16px` / `1rem`):** Album art containers, playlist cards, and input fields use `16px` (`rounded-lg`) corners.
- **Large Surfaces & Sheets (`24px` / `1.5rem`):** Bottom sheets, modal dialogs, and featured hero banners use `24px` (`rounded-xl`) corners.
- **Interactive Controls:** Primary action buttons and filter chips use pill-shaped (`9999px`) or `12px`–`16px` corners, while tracklist thumbnails use a softer `8px` (`0.5rem`) radius to keep dense lists tidy.

## Components

- **Buttons:**
  - *Primary:* Filled with the `#6D28D9` to `#DB2777` gradient, crisp white `#F8FAFC` label, `44px` minimum height, and pill (`9999px`) or `16px` corners.
  - *Secondary / Ghost:* `#1E1E2B` surface or transparent with a subtle `rgba(255, 255, 255, 0.12)` border, shifting to `#2A2A3C` on hover.
- **Chips:** Compact pill-shaped filters (e.g., *Lossless*, *Downloaded*, *Albums*) using `#15151F` at rest and `#22D3EE` (with dark `#0B0B12` text) or `#1E1E2B` with a `#22D3EE` border when active.
- **Tracklist Rows:** Minimum `56px` height (`44px+` touch target) with `8px` rounded album thumbnail on the left, `16px` track title, `14px` artist metadata, and right-aligned `tabular-nums` duration. Active playing rows highlight the title in `#22D3EE` and display a subtle animated waveform icon.
- **Mini-Player & Bottom Sheets:** Glassmorphic `#15151F` (`80%` opacity, `20px` backdrop blur) with `24px` top corners on sheets, a `2px`–`4px` `#22D3EE` progress bar along the top or bottom edge, and `44px` playback controls.
- **Input Fields:** `#1E1E2B` background, `16px` corner radius, `44px` minimum height, and a `#22D3EE` focus ring.
- **Checkboxes & Radio Buttons:** `20px` visual control inside a `44px` hit target, using `#22D3EE` for checked states.
- **Cards:** `#15151F` background, `16px`–`24px` rounded corners, `16px` internal padding, and soft ambient shadow on hover.