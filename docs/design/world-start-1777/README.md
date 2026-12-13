# WORLD-START #1777 · pre-build design frames

Drawn frames for [#1777](https://github.com/LPStruiksma/atlas-gallery/issues/1777) (signature idea 10, "Your world appears"), answering the BLOCKING preflight [7567999042](https://github.com/LPStruiksma/atlas-gallery/issues/1777#issuecomment-7567999042) and the Strategy route [7568497385](https://github.com/LPStruiksma/atlas-gallery/issues/1777#issuecomment-7568497385). Design only: no app code.

Start from `00-overview.jpg` (all 21 frames). Each sheet in `frames/` is the 1080 × 2340 px phone (360 × 780 dp at 3×, S24+) plus a notes column; magenta marks are annotation only (numbered callouts, dashed touch targets, hatched system insets).

| # | State | Light | Dark | 200 % font |
|---|---|---|---|---|
| 01 | Start, total not known, People pending | `01-start.png` | `01-start-dark.png` | `01-start-font200.png` |
| 02 | Mid-scan, places and people counted, one place lighting up | `02-mid-scan.png` | `02-mid-scan-dark.png` | `02-mid-scan-font200.png`, `02-mid-scan-dark-font200.png` |
| 03 | Done, no photo has GPS (also: location access not granted) | `03-no-gps.png` | `03-no-gps-dark.png` | `03-no-gps-font200.png` |
| 04 | Done | `04-done.png` | `04-done-dark.png` | `04-done-font200.png` |
| 05 | Start browsing early (or Back): Pictures, scan continues | `05-start-browsing-early.png` | `…-dark.png` | `…-font200.png` |
| 06 | Interrupted scan, safe exit, Try again | `06-interrupted.png` | `06-interrupted-dark.png` | `06-interrupted-font200.png` |
| 07 | Remove animations: settled frame | `07-remove-animations.png` | `…-dark.png` | `…-font200.png` |

## Design decisions

- **Hero:** the held sphere of Quiet Frame v3 as a globe: bundled land points (Fibonacci lattice inside Natural Earth 110 m land, `land-points.json`, 4.009 points, public domain), orthographic view, no tiles, no network. The globe never rotates on its own (QF v3 Motion: nothing moves on its own).
- **Places:** each GPS cluster is a lapis held sphere with a white halo, sized by photo count. Only clusters that exist are drawn; photos without GPS add nothing (03 shows an unlit globe, never invented pins).
- **Photos first:** the four largest clusters carry a chip with their latest photo and name. Smaller clusters stay as spheres; TalkBack gets a list.
- **Progress:** QF v3 Loading, "the sphere climbs an arc": a track under the globe, filled lapis to photos read / total, with the 14 dp held sphere at the tip. Unknown total: sphere waits at the start, no fill, no percentage. Counts never go backwards.
- **Blue only where active:** while reading, the arc and new places are lapis and Start browsing is a neutral mist button. When reading is done, the arc stops being active and Start browsing becomes the lapis primary. When reading is paused, the arc goes idle grey.
- **Copy:** plain counts, no tagline. "all on this phone" carries the offline promise once instead of a banner. People not started is said in words ("People come after the photos are read."), never "0 people".
- **Exit:** Start browsing is 328 × 56 dp, 16 dp above the gesture inset, pinned (never scrolls). Back = Start browsing. Both open Pictures in one step; the existing indexer keeps the scan, so leaving, rotating or relaunching never restarts or duplicates it. Shown once per install.
- **200 %:** Android 14 non-linear scaling. The wordmark gives its room to the globe, the globe shrinks, text wraps, Start browsing grows and stays pinned. Place chips and the Pictures/Collections slab labels cap at 150 % so they fit 360 dp (Material navigation does the same); everything else scales fully.

## Deviations from the design target (#1778 `10-your-world-appears.jpg`)

- Real land points instead of a uniform dot grid, so the sphere reads as your world.
- Photo chips instead of bare text labels (craft rule: photos carry the screen).
- Arc progress with the held sphere instead of a flat bar (live QF v3 Loading).
- Headline in ink, Funnel Display 700 30 sp, because the wordmark already carries brand-text and lapis stays for active elements. QF v3 "Screen title" (38 sp lapis) is kept for real screens such as Pictures in 05.

## Build contract (for the Dev build after Design: PASS)

- Clusters: on-device grid clustering of photo GPS (JVM-tested); needs `ACCESS_MEDIA_LOCATION` from MEDIA-LOCATION-1 #1460 / PR #1722. Until then the screen shows state 03. The globe never asks for a permission.
- Progress numbers come from the existing scan counters; places and people only update upwards.
- TalkBack: one polite live region, at most every 5 s, e.g. "Finding your places. 41 places and 23 people so far. 7.140 of 12.305 photos."; places list as "Amsterdam, 2.140 photos".
- Remove animations: no bloom, arc jumps, identical text.

## Sources

Photos in `photos/` are Lorem Picsum images (Unsplash licence), ids in the file names; no people's faces are the subject. Places, counts and names are synthetic. Regenerate: `python3 make_frames.py frames && node render.js frames ../../../app/src/main/res/font` (Playwright), then quantize PNGs to 256 colours.
