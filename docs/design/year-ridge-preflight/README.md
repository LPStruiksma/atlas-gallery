# YEAR-RIDGE (#1772) · pre-build design frames & measured evidence

Annotated S24+ pre-build design sheets for [#1772](https://github.com/LPStruiksma/atlas-gallery/issues/1772) (signature idea 1, "Year-Ridge"). They resolve the three remaining gates from independent preflight review [7569410822](https://github.com/LPStruiksma/atlas-gallery/issues/1772#issuecomment-7569410822) and Strategy recovery route [7569825480](https://github.com/LPStruiksma/atlas-gallery/issues/1772#issuecomment-7569825480) / [7975309437](https://github.com/LPStruiksma/atlas-gallery/pull/1783#issuecomment-7975309437):

1. **Realistic licence-clean photographic scenes & busy-image contrast** across all states (light and dark), replacing the prior geometric placeholder SVGs.
2. **Real bundled Funnel Display & Funnel Sans typography measurements** at 100% and 200% Android 14+ non-linear font scaling (`app/src/main/res/font/funnel_display.ttf` and `funnel_sans.ttf`), proving multi-line wrapping, zero overlaps, safe-area insets and reachable `≥ 48 dp` controls.
3. **Single-row TalkBack / D-pad accessible entries** combining month, peak name, verified date range and photo count into one unified focus stop at both 100% and 200% font scale.

This folder is **pre-build design evidence only**; it holds no Android runtime code and claims no emulator or device run (runtime implementation, JVM 150k/frame-budget checks and exact-head `emulator-ui-shard` / `atlas-emulator-evidence` remain gated on `Design: PASS`).

## Overview & 13 annotated S24+ sheets

Start from [`00-overview.jpg`](00-overview.jpg) for all 13 states side by side. Each sheet in [`frames/`](frames/) is `2020 × 2340 px`: the `1080 × 2340 px` Galaxy S24+ portrait screen (`360 × 780 dp` at `3×`) on the left plus a `60 px` gutter and `880 px` annotation column on the right. Magenta marks are annotation only (hatched `36 dp` status bar and `24 dp` gesture nav inset, dashed `≥ 48 dp` touch targets, numbered margin pins); green dashed boxes on TalkBack frames mark exact DOM-measured single semantic focus stops.

| # | State | Sheet | What it proves |
|---|---|---|---|
| 01 | Thumb idle | [`frames/01-idle.png`](frames/01-idle.png) | Editorial Pictures day page (`July 2025`, Santorini), 46 dp lapis held-sphere thumb (`Jul`, `≥ 48 dp` target), bottom lapis slab; tap opens Atlas, grab/drag opens Year-Ridge. |
| 02 | Ridge open (light) | [`frames/02-open-light.png`](frames/02-open-light.png) | Week 29 (`14 to 20 July · Santorini, 682 photos`) over live busy Santorini tiles + translucent paper scrim; active-only lapis discipline; dynamic callout exclusion keeps W35 Lake Garda clear. |
| 03 | Crowded peaks | [`frames/03-crowded-peaks.png`](frames/03-crowded-peaks.png) | Five peaks in 11 weeks (W25/W27/W29/W32/W35); deterministic count→date→ID ranking, `≥ 48 dp` spacing (`59.5 dp` measured W29→W35), unlabelled contour peaks preserved, honest month-only active Week 43 (`October`). |
| 04 | Live drag aligned | [`frames/04-drag-week28.png`](frames/04-drag-week28.png) | Dragging to Week 16 (`14 to 20 April · Lisbon, 418 photos`) locks held sphere, callout thumbnail and underlying Pictures grid (`April 2025 · 17 Thursday, Lisbon`) together; Lake Garda reappears cleanly at `≥ 59 dp` below Santorini. |
| 05 | Released / settled | [`frames/05-release.png`](frames/05-release.png) | Pointer up removes scrim and ridge completely (no leftover banner); Pictures settles on `April 2025 · 17 Thursday, Lisbon` with held sphere at `Apr` and focus restored. |
| 06 | Year switch (`2025 → 2024`) | [`frames/06-switch-2024.png`](frames/06-switch-2024.png) | Preserves drag fraction `f = 0.54`, recomputes 2024's 53 bins & distinct contour (`Alps / February`, `Bavaria / October`), remaps to Week 29 (`15 to 21 July · Fjords, 514 photos`) and updates the underlying grid to July 2024 fjord photos. |
| 07 | Empty year (`2023`) | [`frames/07-empty.png`](frames/07-empty.png) | Zero-count year collapses to a flat neutral rail (`0 photos`), calm copy (`No photos in 2023 / Choose another year below.`), functional `≥ 48 dp` year switcher. |
| 08 | Ridge open (dark) | [`frames/08-open-dark.png`](frames/08-open-dark.png) | True `#000000` ground, dark scrim (`74–98%` black) over sunlit Oia tiles, `#14152A` callout surface, active-only `#3448E0` / `#8C9BFF` lapis. |
| 09 | 200% font (light) | [`frames/09-large-type.png`](frames/09-large-type.png) | Bundled Funnel Display (`58.24 sp`) & Funnel Sans (`28–30.67 sp`) wrapping `Wedding of Sanne and Bram` cleanly across 3 lines with zero overlap against header, ridge, sphere, clear peak or `48 dp` year pills. |
| 09b | 200% font (dark) | [`frames/09b-large-type-dark.png`](frames/09b-large-type-dark.png) | Both-theme 200% proof on `#000000` ground and `#14152A` callout surface (`≥ 16:1` measured contrast). |
| 10 | TalkBack / D-pad (100%) | [`frames/10-talkback.png`](frames/10-talkback.png) | Chronological accessible list (`Explore 2025`); each peak (including ridge-suppressed `July — Alps`) is ONE unified green semantic focus stop combining thumbnail, title, date range and count. |
| 11 | TalkBack / D-pad (200%) | [`frames/11-talkback-large.png`](frames/11-talkback-large.png) | 200% Funnel render: `Close` (`101 × 48 dp`) and year switcher (`94 × 48 dp`) stay pinned below `36 dp` status bar; each row wraps inside one `360 × 135–173 dp` unified focus stop above the `24 dp` gesture inset. |
| 12 | Remove animations | [`frames/12-motion-off.png`](frames/12-motion-off.png) | Clean phone frame (zero fake UI annotation) documenting 0 ms instant snap when `AtlasMotion.animationsDisabled(context)` is true. |

## Measured Funnel typography & pixel WCAG contrast (`metrics.json`)

Every sheet was rendered in Chromium (HarfBuzz + Skia) with `@font-face` bound directly to the app's bundled variable TTFs (`app/src/main/res/font/funnel_display.ttf` and `app/src/main/res/font/funnel_sans.ttf`; `document.fonts` verified `status: "loaded"` for both on every frame — zero fallback to sans-serif). Live DOM `getBoundingClientRect()` and clean pre-annotation PNG pixel contrast ratios are recorded in [`metrics.json`](metrics.json):

### 200% Funnel layout measurements (`09-large-type`, `09b-large-type-dark`, `11-talkback-large`)

| Frame | Element | Bundled font | Measured size | DOM box (dp) | Lines | Clearance / inset check |
|---|---|---|---|---|---|---|
| `09-large-type` | Year headline (`2025`) | Funnel Display 700 | `58.24 sp` | `268 × 60.56` @ `(20, 50)` | 1 | `y = 50 ≥ 36 dp` status bar (PASS) |
| `09-large-type` | Count subtitle | Funnel Sans 400 | `28.00 sp` | `268 × 73.91` @ `(20, 114.56)` | 2 | `bottom = 188.47 dp` |
| `09-large-type` | Active callout (`Wedding of Sanne and Bram`) | Funnel Sans 600 | `30.67 sp` | `225 × 256.00` @ `(20, 315.50)` | 3 | `+127.03 dp` below header, `+10.00 dp` left of sphere, `+122.50 dp` above year pills (PASS) |
| `09-large-type` | Non-colliding peak (`March`) | Funnel Sans 600 | `28.00 sp` | `98 × 42.16` @ `(215.81, 264.61)` | 1 | `+8.73 dp` above callout top; colliding peaks dynamically excluded (PASS) |
| `09-large-type` | Year pills (`2024`, `2025`) | Funnel Sans 600 | `28.00 sp` | `98 × 48.00` @ `y = 694` | 1 | `height = 48 dp ≥ 48 dp`, `bottom = 742 ≤ 756 dp` (`24 dp` gesture inset) (PASS) |
| `11-talkback-large` | Header (`Explore 2025`) & `Close` | Funnel Display 700 / Sans 600 | `44.06 / 28 sp` | `Close: 101 × 48` @ `(239, 48)` | 2 / 1 | `y = 48 ≥ 36 dp` status bar, `≥ 48 dp` target (PASS) |
| `11-talkback-large` | Pinned year pills (`2024`, `2025`) | Funnel Sans 600 | `28.00 sp` | `94 × 48.00` @ `y = 250.47` | 1 | `≥ 48 dp` target, horizontal scroll for older years (PASS) |
| `11-talkback-large` | Unified row (`July — Santorini`) | Funnel Sans 600 / 400 | `30.67 / 27 sp` | `360 × 135.13` @ `(0, 449.59)` | wrapped | Single unified green focus stop (PASS) |
| `11-talkback-large` | Unified row (`August — Lake Garda`) | Funnel Sans 600 / 400 | `30.67 / 27 sp` | `360 × 173.16` @ `(0, 584.72)` | 2 + 2 | Single unified scrollable focus stop above `24 dp` gesture inset (PASS) |

### Measured pixel WCAG 2.1 contrast over busy photo tiles + scrim

| Surface / element | Light min ratio | Dark min ratio | WCAG AA bar | Result |
|---|---|---|---|---|
| Year headline (`ink` on header scrim) | `17.84:1` | `18.95:1` | `≥ 3.0:1` | PASS |
| Count subtitle (`ink-secondary` on header scrim) | `6.04:1` | `8.09:1` | `≥ 4.5:1` | PASS |
| Passive peak labels over busy tiles (`ink` on feathered scrim) | `17.24–17.85:1` | `17.86–18.95:1` | `≥ 4.5:1` | PASS |
| Active-week callout card (`ink` on `#FFFFFF` / `#14152A`) | `18.49:1` | `16.19:1` | `≥ 4.5:1` | PASS |
| Held sphere label (`#FFFFFF` on `#2639C9`) | `8.36:1` | — | `≥ 4.5:1` | PASS |
| Active / idle year switcher pills | `17.84:1` | `16.19–16.69:1` | `≥ 4.5:1` | PASS |
| Empty year copy (`2023`) | `14.32:1` | — | `≥ 4.5:1` | PASS |
| TalkBack rows & `Close` button | `16.69–17.84:1` | — | `≥ 4.5:1` | PASS |

## Editorial craft & identity (`EDITORIAL.md`, `QUIET_FRAME.md`, `ONE_ATLAS.md`)

- **The one thing:** While scrubbing Pictures, see the photo-density relief of a whole year, recognise standout trips at a glance, jump straight to any week, and switch years without leaving the grid.
- **Three-level hierarchy:** (1) Year headline (`52 sp` Funnel Display 700 `ink`) and active-week callout + held sphere; (2) the vertical 53-week relief curve and real busy Pictures grid beneath the transient scrim; (3) quiet counts (`4,820 photos, 18 places`), single-letter month ticks (`J`–`D`), passive peak labels and bottom year pills.
- **What was removed:** Dropped the prior explanatory tagline (`"Shape of your year · Slide to a week"`), dropped the post-release floating `"Week 28 · 2025"` badge, dropped the in-screen `"Instant change · no animation"` annotation, and dropped internal jargon (`"(unlabelled on ridge)"`) from TalkBack row titles.
- **Lapis discipline (C10 / K5):** Passive full-year contour and active year pill use neutral `ink` (`#0E1030` light / `#F2F3F8` dark). Lapis (`#2639C9` / `#3448E0` / `#8C9BFF`) appears solely on the active held sphere, active week band and alignment trace.
- **Tokens:** Light ground `#FBFBF8`, surface `#F2F3F8`, rule `#E3E4EC`, ink `#0E1030`, ink-secondary `#5A5F7A`, brand `#2639C9`; Dark ground `#000000`, surface `#14152A`, rule `#24263A`, ink `#F2F3F8`, ink-secondary `#9AA0B8`, brand-fill `#3448E0`, brand-text `#8C9BFF`. Zero invented colours or second accent.

## Gesture statechart

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Atlas: short sphere tap / pointer up
    Atlas --> Idle: close existing atlas
    Idle --> Ridge: thumb grab + drag threshold or hold
    Ridge --> Scrub: sample initial calendar bin
    Scrub --> Scrub: pointer move / update grid and callout together
    Scrub --> Settled: pointer up / commit chosen bin
    Settled --> Idle: remove scrim and ridge
    Ridge --> Idle: cancel / back without commit
    Scrub --> YearPicker: select year control
    YearPicker --> Scrub: choose year and remap bin
    YearPicker --> Scrub: back / no change
```

Short tap on the 46 dp held sphere (`≥ 48 × 48 dp` target) continues to open the existing pull-down Atlas (`BRAND-L6 #659`). Starting a qualified drag or hold on the thumb opens the transient Year-Ridge. Idle grid scroll and pinch are never intercepted; fling clamps cleanly to the first or last week of the selected year without jumping years. Back/cancel reverts to the pre-grab grid anchor; release commits the chosen week and restores focus to the held sphere.

## Calendar, naming & collision contract

- **Verified Monday–Sunday calendar-intersection weekly bins** for the selected calendar year, January at top (`2023`, `2024`, `2025` each have 53 bins; years starting on Sunday/leap boundaries can produce 53 or 54 bins — never assume ISO week 1 lies wholly inside January).
- Active normalized drag fraction `f = clamp((y - top) / (bottom - top), 0, 1)` maps to bin `min(n - 1, floor(f * n))` using the selected year's own bin count. Switching years preserves `f`, recomputes from cached inventory (zero new scan, zero network) and updates callout + underlying Pictures grid in lockstep. Incomplete current years show zero/empty future weeks without inventing data.
- **Deterministic peak ranking:** local count maxima strictly greater than immediate populated neighbours (plateaus take earliest date), ranked by descending count, ascending date, then stable source ID.
- **Naming:** uses existing Story/event/place evidence only; unknown, conflicting or unavailable names fall back honestly to **month only** (e.g. `October` in `03-crowded-peaks`). Never exposes file paths or internal metadata.
- **Collision & dynamic callout exclusion:** passive peak labels require `≥ 48 dp` vertical centre-to-centre clearance from higher-ranked labels AND are dynamically suppressed while their bounding box would come within `6 dp` of the active-week callout card (`02-open-light` vs `04-drag-week28`; `09-large-type`). Suppressed peaks stay visible on the relief curve and remain listed chronologically in TalkBack `Explore year`.

## Accessibility & reduced motion

- The held sphere exposes two explicit semantic actions: **Open Atlas** (default tap) and **Explore year** (opens the chronological semantic list, frames `10-talkback` and `11-talkback-large`). Keyboard/D-pad reaches the same controls.
- Every month/peak list row is **one single semantic focus stop** combining thumbnail, month + optional peak name, verified date range and cached photo count (e.g. `"July, Santorini, 14 to 20 July, 682 photos, current week, double tap to open"`). Activating a row jumps Pictures to that week and returns focus to the thumb; `Close` or Back cancels without changing the grid anchor.
- When system **Remove animations** (`AtlasMotion.animationsDisabled(context)`) is enabled (`12-motion-off`), scrim, contour, callout and year switches snap in 0 ms with identical data and focus behaviour.

## Provenance & reproduce

- **Fonts:** bundled app fonts `app/src/main/res/font/funnel_display.ttf` and `app/src/main/res/font/funnel_sans.ttf`.
- **Photos:** licence-clean Lorem Picsum stock (Unsplash licence) already checked into this repository under `docs/design/same-spot-1774/photos/` (ids 49/Oia, 1015/fjord, 1040/castle), `docs/design/world-start-1777/photos/` (ids 10, 28, 29, 49, 57, 103, 116, 122, 164, 188, 216, 235, 244, 287, 308), and `docs/design/trip-route-1786/photos/` (ids 509, 612, 938, 1018, 1035, 1052). No private photos, no real-person faces.
- **Regenerate all 13 sheets, `00-overview.jpg` and `metrics.json`:**

```bash
python3 docs/design/year-ridge-preflight/make_frames.py
```

## Build contract (gated on independent `Design: PASS`)

After independent `Type: design-preflight` Review posts `Design: PASS` on `#1772`, runtime implementation delivers:
- Pure Kotlin weekly Monday–Sunday calendar-intersection counter and deterministic peak ranker over cached inventory (`featuregrid`), JVM-tested including a synthetic 150k-item library and open/scrub frame-budget assertion.
- Compose transient Year-Ridge overlay on Pictures' existing `AtlasHeldSphere` fast-scroll thumb using `AtlasTokens` and `AtlasMotion` (Rigid / Elastic / Quick + `animationsDisabled`), plus `Explore year` TalkBack/D-pad list.
- Exact-head `build-apk.yml#emulator-ui-shard` journey and `atlas-emulator-evidence` light/dark/200% renders. Plain-revert rollback.
