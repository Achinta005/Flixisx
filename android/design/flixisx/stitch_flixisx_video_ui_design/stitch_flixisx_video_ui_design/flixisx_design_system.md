---
name: "Flixisx — Unified Dark Design System"
description: "Dark-only Android Jetpack Compose design system shared by Muxics (music) and Flixisx (video/movies), pairing deep obsidian surfaces with violet-to-magenta gradients and cyan playback accents."
---

## Overview

Flixisx is the video and movies sibling of the Muxics music experience—two modes living inside one cohesive Android application. The visual language is cinematic, nocturnal, and tactile: deep obsidian-violet surfaces frame rich movie posters and video streams without visual glare, while electric violet-to-magenta gradients mark primary actions and the active mode switcher, and crisp cyan signals playback progress.

## Colors

The palette is strictly **dark-only**. No light mode is defined. Surfaces step outward in subtle tonal layers from `#13131a` to `#34343c`, avoiding pure `#000000` so light typography never halates.

- **Surfaces:** `surface` (`#13131a`) forms the app canvas; `surface-container` (`#1f1f26`), `surface-container-high` (`#2a2931`), and `surface-container-highest` (`#34343c`) build card, sheet, and control hierarchy.
- **Primary & Gradient:** `primary` (`#d3bbff`) handles active text and icons; `primary-container` (`#6d28d9`) and `magenta` (`#db2777`) form the 135-degree brand gradient (`#6d28d9 → #db2777`) for primary CTAs and the active mode pill.
- **Secondary (Cyan):** `secondary` (`#5de6ff`) is reserved for playback progress indicators—scrubber bars, card progress strips, and active stream states.
- **Text & Outlines:** `on-surface` (`#e4e1ec`) for primary copy, `on-surface-variant` (`#ccc3d7`) for secondary metadata, and `outline` (`#958da1`) for muted labels and duration badges.

```yaml
colors:
  surface: "#13131a"
  surface-container: "#1f1f26"
  surface-container-high: "#2a2931"
  surface-container-highest: "#34343c"
  on-surface: "#e4e1ec"
  on-surface-variant: "#ccc3d7"
  outline: "#958da1"
  primary: "#d3bbff"
  on-primary: "#2a1252"
  primary-container: "#6d28d9"
  on-primary-container: "#ffffff"
  secondary: "#5de6ff"
  on-secondary: "#003542"
  magenta: "#db2777"
  error: "#ffb4ab"
  on-error: "#5c0a06"
  glass: "#15151f"
```

## Typography

**Plus Jakarta Sans** anchors headlines and card titles with tight tracking (`-0.015em` to `-0.02em`) for an editorial cinema feel. **Inter** carries body copy, metadata, genre chips, and numeric timestamps (`tabular-nums`).

```yaml
typography:
  headline-lg:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 28px
    fontWeight: 700
    lineHeight: 34px
    letterSpacing: -0.56px
  headline-md:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 24px
    fontWeight: 700
    lineHeight: 30px
    letterSpacing: -0.36px
  title-lg:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 18px
    fontWeight: 700
    lineHeight: 24px
    letterSpacing: -0.27px
  title-md:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 16px
    fontWeight: 700
    lineHeight: 22px
    letterSpacing: -0.24px
  title-sm:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 14px
    fontWeight: 700
    lineHeight: 20px
    letterSpacing: -0.2px
  body-lg:
    fontFamily: "Inter"
    fontSize: 16px
    fontWeight: 400
    lineHeight: 24px
  body-md:
    fontFamily: "Inter"
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
  label-lg:
    fontFamily: "Inter"
    fontSize: 13px
    fontWeight: 600
    lineHeight: 18px
  label-sm:
    fontFamily: "Inter"
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
```

## Layout & Spacing

Mobile-first Android layout targeting `390px` portrait viewports (with `16:9` landscape video viewport support). Page content uses `16px` horizontal margins, `16px` card gutters, and `24px` section spacing on a `4px` / `8px` grid. Every interactive target meets a `44×44 dp` (`min-w-[44px] min-h-[44px]`) minimum touch target.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 16px
  gutter-lg: 24px
  gutter-xl: 32px
  section: 24px
  page-margin: 16px
```

## Elevation & Depth

Hierarchy relies on tonal surface stepping (`surface` → `surface-container` → `surface-container-high`), paired with two signature depth treatments:
- **Glassmorphic overlays:** Floating mini-player, mode toggle pill, and bottom sheets use `rgba(21, 21, 31, 0.82)` with `backdrop-filter: blur(20px)` and subtle `1px` translucent borders (`rgba(228, 225, 236, 0.08)`).
- **Ambient card shadow:** Elevated hero banners and floating pills cast `0 12px 32px rgba(0, 0, 0, 0.45)`.

## Shapes

Corner radii establish clear affordance tiers across the app: `16px` (`lg`) for movie cards, category tiles, and settings groups; `24px` (`xl`) top radius for bottom sheets and modals; `8px` (`DEFAULT`) for compact list thumbnails; and `9999px` (`full`) for mode pills, genre chips, and primary play buttons.

```yaml
rounded:
  sm: 4px
  DEFAULT: 8px
  md: 12px
  lg: 16px
  xl: 24px
  full: 9999px
```

## Motion & Micro-interaction

Interactions feel immediate and fluid. Mode switches and tab transitions use crisp `180ms` ease-out curves; bottom sheets and overlay controls decelerate smoothly over `250ms`. Playback scrubbers respond instantaneously with zero artificial lag.

```yaml
motion:
  state-change:
    duration: 150ms
    delay: 0ms
    timingFunction: ease-out
  surface-enter:
    duration: 250ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  surface-exit:
    duration: 180ms
    delay: 0ms
    timingFunction: cubic-bezier(0.3, 0, 1, 1)
```

## Voice & Content Strategy

Copy is direct, film-literate, and concise. Use sentence case for actions and labels, title case for movie titles and category folder names, and `tabular-nums` for all runtimes (`2h 14m`), timestamps (`01:14:22`), and file counts (`12 Movies · 26.4 hours`). Empty states pair a calm illustration with a clear action verb (`Browse movies`).

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Card** → `@components/card.html` — `card-elevated`, `card-action`, `card-interactive`, `card-interactive-2`
- **Chip** → `@components/chip.html` — `chip-action`, `chip-input`, `chip-with-icon`
- **Tabs** → `@components/tabs.html` — `tabs-horizontal`, `tabs-with-icon`
