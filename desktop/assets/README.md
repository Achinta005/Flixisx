# Desktop artwork

The built-in imagegen tool created `daily-mix.png` with the following prompt.

Create only the photograph for a record sleeve, ultra-wide horizontal panorama 3:1. Gritty 35mm film photograph for an independent music label. A candid side profile of a single young adult woman with messy dark hair wearing chunky matte black over-ear studio headphones, eyes closed, head tipped back slightly, facing LEFT, in silhouette in a vivid burnt vermilion red and tangerine light. Her loose hair streams and blurs to the right edge with beautifully imperfect long exposure horizontal motion trails. Hard backlight, deep rich inky blacks, fine analog film grain, striking graphic black silhouette with a bright sliver of orange tracing her face in profile. Sparse abstract setting, luminously backlit orange behind her head with subtle streaks and a deep oxblood red falling into near black at the far left.
Composition matters: her head is small enough to fit entirely in the right third of this very wide frame, headphone center at x=74%, y=48%, face, nose, chin and headphones all within the middle 55 percent of the image height for an even wider banner crop. Left half completely empty, dark warm negative space. Atmospheric, tactile, raw, effortlessly cool, minimal. No text at all, no logo, no graphics, no lettering, no interface or mockup, no borders, no watermark, no visible brands, no illustration, no visible hands.

## Fonts and controls

`inter-semibold.ttf` and `jakarta-extrabold.ttf` are static instances of the [shared variable fonts](../../web/public/fonts/), at weights 600 and 800 respectively. Both use the SIL Open Font License. See [Inter](../../web/public/fonts/OFL-inter.txt) and [Plus Jakarta Sans](../../web/public/fonts/OFL-plus-jakarta-sans.txt).

`icons.png` is a sprite sheet made with [Lucide](LICENSE-lucide.txt). To rebuild it with the web dependencies installed, run `node desktop/assets/icons.cjs` from the repository root. The desktop client embeds the PNG at compile time.
