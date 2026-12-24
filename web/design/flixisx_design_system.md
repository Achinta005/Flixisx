---
name: "Flixisx"
description: "A deep-violet personal cloud music and movie library system with violet-to-magenta primary actions, cyan playback telemetry, Plus Jakarta Sans headings, and Inter body text."
---

## Overview

Flixisx is a personal cloud media sanctuary built for listeners and film collectors who curate their own high-bitrate libraries. The interface pairs deep, nocturnal violet surfaces with crisp editorial typography and luminous violet-to-magenta primary actions. Cyan is reserved strictly for active playback progress and live transport states, creating immediate visual clarity between browsing and listening.

## Colors

The palette is anchored in deep violet-tinted dark surfaces (`surface` at `#151122` and `surface-container` tiers up to `#373245`) so album and poster artwork stays vivid without pure-black halation. Primary actions use a violet-to-magenta gradient (`brand-violet` `#6D28D9` to `brand-magenta` `#A21CAF` with crisp white `on-action` `#FFFFFF`), while `tertiary` (`#2FD9F4`) marks active playback progress and currently playing states.

```yaml
colors:
  brand-violet: "#6D28D9"
  brand-magenta: "#A21CAF"
  brand-cyan: "#22D3EE"
  on-action: "#FFFFFF"
  primary: "#D2BBFF"
  on-primary: "#3F008E"
  primary-container: "#7C3AED"
  on-primary-container: "#EDE0FF"
  secondary: "#FBABFF"
  on-secondary: "#580065"
  secondary-container: "#AE05C6"
  on-secondary-container: "#FFD8FD"
  tertiary: "#2FD9F4"
  on-tertiary: "#00363E"
  tertiary-container: "#007181"
  on-tertiary-container: "#AEF0FF"
  error: "#FFB4AB"
  on-error: "#690005"
  error-container: "#93000A"
  on-error-container: "#FFDAD6"
  background: "#151122"
  on-background: "#E8DEF8"
  surface: "#151122"
  surface-dim: "#151122"
  surface-bright: "#3C364A"
  surface-container-lowest: "#100B1D"
  surface-container-low: "#1E192B"
  surface-container: "#221D2F"
  surface-container-high: "#2C273A"
  surface-container-highest: "#373245"
  on-surface: "#E8DEF8"
  surface-variant: "#4A4455"
  on-surface-variant: "#CCC3D8"
  outline: "#958DA1"
  outline-variant: "#4A4455"
  inverse-surface: "#E8DEF8"
  inverse-on-surface: "#332D41"
  inverse-primary: "#732EE4"
```

## Typography

**Plus Jakarta Sans** drives all display, headline, and card title levels with geometric poise and tight tracking. **Inter** handles metadata, tracklists, navigation labels, and timestamps with `tabular-nums` for aligned durations.

```yaml
typography:
  display-lg:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 36px
    fontWeight: 700
    lineHeight: 42px
    letterSpacing: -0.75px
  display-lg-mobile:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 28px
    fontWeight: 700
    lineHeight: 34px
    letterSpacing: -0.5px
  headline-lg:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 24px
    fontWeight: 700
    lineHeight: 30px
    letterSpacing: -0.25px
  headline-md:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 20px
    fontWeight: 700
    lineHeight: 26px
    letterSpacing: -0.2px
  title-md:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 22px
    letterSpacing: 0px
  title-sm:
    fontFamily: "Plus Jakarta Sans"
    fontSize: 14px
    fontWeight: 600
    lineHeight: 20px
    letterSpacing: 0px
  body-md:
    fontFamily: "Inter"
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
    letterSpacing: 0px
  body-sm:
    fontFamily: "Inter"
    fontSize: 12px
    fontWeight: 400
    lineHeight: 16px
    letterSpacing: 0.1px
  label-lg:
    fontFamily: "Inter"
    fontSize: 14px
    fontWeight: 600
    lineHeight: 20px
    letterSpacing: 0.1px
  label-md:
    fontFamily: "Inter"
    fontSize: 12px
    fontWeight: 600
    lineHeight: 16px
    letterSpacing: 0.2px
  label-sm:
    fontFamily: "Inter"
    fontSize: 11px
    fontWeight: 500
    lineHeight: 14px
    letterSpacing: 0.3px
```

## Layout & Spacing

Mobile screens (`412×915`) use a single-column scrolling canvas with `16px` horizontal padding and a fixed bottom mini-player stacked above a 5-item navigation dock. Desktop web (`1440×900`) uses a fixed `240px` left sidebar, a fluid main artwork grid with `24px` gutters, and a `80px` fixed bottom playback bar.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 12px
  gutter-lg: 16px
  gutter-xl: 24px
  section: 28px
  page-margin: 24px
```

## Elevation & Depth

Hierarchy relies on tonal surface stepping rather than heavy drop shadows. The base canvas sits on `surface` (`#151122`), cards and playlist rows step up to `surface-container-low` (`#1E192B`) and `surface-container` (`#221D2F`), and persistent chrome (sidebar, bottom dock, and playback bar) uses `surface-container-lowest` (`#100B1D`) or `surface-container-high` (`#2C273A`) with subtle `outline-variant` hairlines.

## Shapes

Album and playlist artwork uses crisp `12px` (`md`) corners on cards and `8px` (`DEFAULT`) corners on compact thumbnails. Primary action buttons, media-type switches, and search inputs use pill (`full`) radii to feel tactile and approachable.

```yaml
rounded:
  sm: 6px
  DEFAULT: 8px
  md: 12px
  lg: 16px
  xl: 20px
  full: 9999px
```

## Motion & Micro-interaction

Playback controls and hover states respond within `120ms` using `ease-out`. View switches between Music and Movies settle in `220ms` with a decelerating cubic curve. Only `transform`, `opacity`, and color properties animate.

```yaml
motion:
  state-change:
    duration: 120ms
    delay: 0ms
    timingFunction: ease-out
  surface-enter:
    duration: 220ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
```

## Voice & Content Strategy

Copy is concise, direct, and library-focused: sentence case for section headings ("Recently added", "Your playlists") and verb-first labels for actions ("Play mix", "Upload"). Metadata stays compact—artist name, track count, or total duration—without marketing filler.

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Card** → `@components/card.html` — `card-elevated`, `card-action`, `card-interactive`, `card-interactive-2`
- **Tabs** → `@components/tabs.html` — `tabs-horizontal`, `tabs-with-icon`
- **Typography** → `@components/typography.html` — `typography-display`, `typography-body`, `typography-label`
