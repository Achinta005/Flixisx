---
name: "Flixisx — Violet Glass Dark"
description: "A deep violet-black glassmorphic design system for Flixisx, a personal music and video player on Android."
---

## Overview

Flixisx is a calm, high-contrast personal music and video player built for late-night listening and effortless media discovery. Its visual language pairs deep violet-black tonal surfaces with soft translucent glass layers, generous rounded geometry, and crisp cyan active indicators. Nothing feels harsh or cluttered: hierarchy comes from subtle surface-tier shifts, clean geometric typography, and disciplined 8px spacing rather than heavy borders.

## Colors

The palette is anchored in deep obsidian-violet neutrals (`#13131A` base, `#0E0E15` lowest, `#1B1B22`–`#34343C` elevated cards) paired with luminous violet (`#D3BBFF`) for primary actions, electric cyan (`#5DE6FF`) for active playback and navigation states, and magenta (`#AE0059`) for rich media accents.

- **Primary (`#D3BBFF` / `#6D28D9`):** Brand actions, selected filter pills, and interactive highlights.
- **Secondary (`#5DE6FF` / `#00CBE6`):** Active playback indicators, equalizer bars, progress lines, and selected navigation dock states.
- **Tertiary (`#AE0059`):** Expressive media highlights and YouTube Music gradient badge accents.
- **Surfaces (`#0E0E15` to `#34343C`):** Tonal elevation tiers without heavy borders.

```yaml
colors:
  surface: "#13131A"
  surface-container-lowest: "#0E0E15"
  surface-container-low: "#1B1B22"
  surface-container: "#1F1F26"
  surface-container-high: "#2A2931"
  surface-container-highest: "#34343C"
  on-surface: "#E4E1EC"
  on-surface-variant: "#CCC3D7"
  outline: "#958DA1"
  outline-variant: "#34343C"
  primary: "#D3BBFF"
  on-primary: "#3F008D"
  primary-container: "#6D28D9"
  on-primary-container: "#F7EDFF"
  secondary: "#5DE6FF"
  on-secondary: "#001F25"
  secondary-container: "#00CBE6"
  on-secondary-container: "#001F25"
  tertiary: "#AE0059"
  on-tertiary: "#FFFFFF"
  error: "#DC2626"
  on-error: "#FFFFFF"
  success: "#22C55E"
  on-success: "#052E16"
```

## Typography

**Manrope** serves as the single geometric sans-serif family across all headlines, track titles, and UI labels. Titles use bold (`700`) or semibold (`600`) weights for crisp scannability on dark surfaces, while UI labels and metadata use `12px` medium (`500`). Numeric durations and counters use `tabular-nums`.

```yaml
typography:
  headline-lg:
    fontFamily: "Manrope"
    fontSize: 24px
    fontWeight: 700
    lineHeight: 32px
    letterSpacing: -0.3px
  headline-md:
    fontFamily: "Manrope"
    fontSize: 20px
    fontWeight: 700
    lineHeight: 28px
    letterSpacing: -0.2px
  title-lg:
    fontFamily: "Manrope"
    fontSize: 18px
    fontWeight: 700
    lineHeight: 24px
    letterSpacing: -0.1px
  title-md:
    fontFamily: "Manrope"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 22px
    letterSpacing: 0px
  body-md:
    fontFamily: "Manrope"
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
    letterSpacing: 0px
  body-sm:
    fontFamily: "Manrope"
    fontSize: 13px
    fontWeight: 400
    lineHeight: 18px
    letterSpacing: 0px
  label-md:
    fontFamily: "Manrope"
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
    letterSpacing: 0.2px
  label-sm:
    fontFamily: "Manrope"
    fontSize: 11px
    fontWeight: 600
    lineHeight: 14px
    letterSpacing: 0.3px
```

## Layout & Spacing

Mobile layouts target **412×915** Android viewports using a fluid single-column grid with `16px–20px` side margins and a strict **8px spacing grid** (with a `4px` micro-step for tight badge or icon-label gaps). Bottom-docked elements—the floating glass navigation dock (`12px` side inset, `8px` above system gesture bar) and the mini-player above it—require matching bottom scroll padding so content never hides behind them.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 16px
  gutter-lg: 24px
  gutter-xl: 32px
  page-margin: 16px
  section: 24px
```

## Elevation & Depth

Hierarchy is expressed through **tonal surface tiers** (`#0E0E15` → `#13131A` → `#1B1B22` → `#1F1F26` → `#2A2931` → `#34343C`) and **frosted glassmorphism** (`#1B1B22` at 85% opacity with `backdrop-blur-xl`, a `1px` top highlight in `rgba(255,255,255,0.08)`, and a soft ambient shadow). Avoid heavy borders; use subtle hairline outlines (`rgba(211, 187, 255, 0.35)` or `outline-variant`) only where interactive pills or outlined chips need clear separation.

## Shapes

Surfaces use soft, generous rounding: **16px–24px** (`rounded-lg` to `rounded-xl`) for cards, hero media containers, and the mini-player, **12px** (`rounded-md`) for list thumbnails, and **9999px** (`rounded-full`) for search bars, filter chips, action buttons, and the floating glass navigation dock.

```yaml
rounded:
  sm: 8px
  DEFAULT: 12px
  md: 12px
  lg: 16px
  xl: 24px
  full: 9999px
```

## Motion & Micro-interaction

Interactions feel fluid and calm. State transitions on chips, buttons, and the sliding navigation pill animate `transform`, `opacity`, and color smoothly without layout jumps or icon scaling.

```yaml
motion:
  state-change:
    duration: 180ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  dock-slide:
    duration: 260ms
    delay: 0ms
    timingFunction: cubic-bezier(0.22, 1, 0.36, 1)
  shimmer:
    duration: 1400ms
    delay: 0ms
    timingFunction: ease-in-out
```

## Voice & Content Strategy

Copy is concise, direct, and media-native. Use sentence case for headings, buttons, and empty states (e.g., `"Search YouTube Music"`, `"Add to library"`, `"No results found"`). Keep track metadata compact (`Artist • 3:42`) with tabular numerals for durations.

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Card** → `@components/card.html` — `card-elevated`, `card-action`, `card-interactive`, `card-interactive-2`
- **Chip** → `@components/chip.html` — `chip-action`, `chip-input`, `chip-with-icon`
- **Searchbar** → `@components/searchbar.html` — `searchbar-standard`, `searchbar-with-suggestions`
