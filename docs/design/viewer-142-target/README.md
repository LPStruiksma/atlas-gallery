# DESIGN-8T #627 — proposed Lapis Atlas viewer target (pre-build evidence)

**What this is:** the dimensioned **proposed target** for the viewer
([#142](https://github.com/LPStruiksma/atlas-gallery/issues/142)) in the
**Lapis Atlas** look (Quiet Frame v3, [BRAND-L1 #654](https://github.com/LPStruiksma/atlas-gallery/issues/654),
authority PR [#665](https://github.com/LPStruiksma/atlas-gallery/pull/665)), anchored to the
**measured current implementation** from DESIGN-8M
([#609](https://github.com/LPStruiksma/atlas-gallery/issues/609), merged
[#616](https://github.com/LPStruiksma/atlas-gallery/pull/616)). Gesture
navigation is now modelled from the isolated #833 measurements, with target gesture behaviour and the physical S24+ still **UNVERIFIED** ([GESTURE_NAV.md](GESTURE_NAV.md)).
It exists so the independent issue design preflight on #142 can judge geometry and
states before anyone builds.

## Built: what the app does with this target (#142)

The viewer follows the DESIGN-8R5 boards: the sheet under the photo (beside it in landscape), full screen by dragging the photo up, ring-only selection and one landscape band. Runtime proof is [`ViewerSheetJvmTest`](../../../app/src/test/java/nl/atlas/gallery/ViewerSheetJvmTest.kt) and [`ViewerVideoTransportJvmTest`](../../../app/src/test/java/nl/atlas/gallery/ViewerVideoTransportJvmTest.kt) (JVM) and [`ViewerSheet142EvidenceTest`](../../../app/src/androidTest/java/nl/atlas/gallery/ViewerSheet142EvidenceTest.kt) (emulator renders, `scripts/ui-evidence.d/142-viewer-sheet.txt`). Where it differs from the boards:

* **Place headline.** Atlas has no place-name source yet, so the date is the headline and the time stands above it (the board's no-place fallback).
* **Seek bar at 200% text.** The boards leave about 110 dp between the two time labels. Under 180 dp the labels move above the bar, inside the same band, so the bar keeps at least 180 dp.
* **Video strip in landscape.** As on the boards it stands 12 dp above the transport where that leaves the middle fifth of the picture free: at 832×384 with the three-button bar, not with the gesture bar and not at 640×360. The strip and the seek bar move together.
* **Messages.** The boards show none. "Moved to Trash" with Undo and album results stand over the photo, above the sheet (left of it in landscape), and above the strip and slab in full screen.
* **Very narrow landscape.** The slab first drops its names, then gives up icons one by one; More always stays in the band and holds what left it.

Still unverified: the physical S24+ (gestures, one-handed reach) and spoken TalkBack.

## DESIGN-8R5 · sheet, ring-only selection and landscape control band (#142, December 22 findings)

Evidence only: the generator is repaired and every output regenerated together (`python3 docs/design/viewer-142-target/generate_target.py`, then `node docs/design/viewer-142-target/render_boards.mjs --librsvg`). The measured baseline, gesture input, seek repair (6.42:1 unplayed line, 8.25:1 played, 17.94:1 thumb, unchanged) and negative controls are kept. [ONE-8 #1224](https://github.com/LPStruiksma/atlas-gallery/issues/1224) still owns production placement.

**1. Landscape control band.** At 832×384 and 640×360 dp (3-button and gesture insets, 200% text included) the action slab sits in one bottom band beside the transport (video) or filmstrip (photo). Transport is bottom-aligned with the slab hits and stays outside the image-centre zone (middle 20% × 20% of the window). The strip is **hidden** when it would reach that zone, fit fewer than 3 tiles, or leave no clear band under the top chrome; stacked above the transport it appears only at 832×384 with 3-button insets, with its 12 dp gap checked. The unconditional gap assertion is replaced by checks for what is visible ([T3b](tables.md#t3b-visible-layout-checks-replaces-the-unconditional-stacked-strip-gap-rule)), with four mutation negative controls. Actual lighthouse (subject) occlusion is 0% on every long-video board except the computed 640×360 gesture one (1%). The lowest other feature visibilities on those boards are the west boat and sun at 64% (640×360 gesture) and the sun at 19% on the portrait gesture board (5/6 features, subject whole; T6 lists all six). I inspected the composed PNGs as well as the numbers: the lighthouse stays whole with the slab and transport in one row.

**2. Ring-only selection.** The sphere is removed from constants, geometry, occlusion, contrast, legends, states, interaction panels and boards. The 2 dp white ring and 1 dp black keyline remain; the filmstrip band is now 64 dp (4 + 56 + 4) and the level-2 peek band stays 48 dp (tiles 40 dp). [`boards/selection-ring--bright`](boards/selection-ring--bright.png) and [`--dark`](boards/selection-ring--dark.png) show the selection at 1 dp = 1 px with a 4× crop (21.00:1 for the stronger of ring or keyline on both extremes).

**3. Editorial sheet boards** (S24+ portrait 384×832 and rotated landscape 832×384, both themes, `boards/*--sheet--*`, `*--sheet-font200-long--*`, `*--fallbacks--*`, `*--drag-to-full-screen--*`). The sheet is the Editorial `ground` (`#FBFBF8` / `#000000`) with 12.5 sp brand-text date and time, a 32 sp place headline (scaling capped at 130%, broken at spaces and hyphens, 3 lines then an ellipsis), people, named actions in `MediaActionSet` order (Share, Edit or Save frame, Add to album, Delete, More), and More from this evening. The photo sits below the top row, so chrome covers 0% of it. Landscape proposes a right-hand sheet (300–360 dp) because the 384 dp height cannot hold a sheet under the photo. At 200% the named actions become a vertical list of ≥ 56 dp rows and the sheet scrolls (scroll extent in [T7](tables.md)). Missing data: no place → the date becomes the headline; no people → no row; no date → no date line; nothing → file name headline.

Proposed behaviour (never measured; open for the fresh #142 preflight): Back closes the viewer from either state (the sheet is a state, not a layer); return to details by swipe up on the photo, the 48 dp Details button or the TalkBack action "Show details"; a single tap on the photo toggles the top row only while the sheet is visible and all chrome when full screen; reduced motion snaps in 0 ms with the finger-follow drag kept. The owner words "dragging the photo up hides the sheet" and the existing "swipe up = Details" point opposite ways depending on state; the boards say so rather than hide it.

**Tags used on every board.** PROPOSED = metric from this generator; ESTIMATED = text width at 0.58 em (the drawn face is a fallback squeezed to that width, so re-measure on the build PR); MEASURED = inset or cutout from a runtime frame of the *current* viewer; COMPUTED = derived here. No board is a runtime observation of the target.

**Contrast.** Sheet date/time, headline and secondary ink are asserted ≥ 4.5:1 in both themes ([T7](tables.md)); the metadata scrim (5.18:1 worst) and seek treatment (6.42:1 minimum) are unchanged ([T4](tables.md)).

## DESIGN-8R4 · seek contrast

The [composed boards and calculations](tables.md#seek-on-bright-and-dark-media) cover 0%, 40% and 100% of a long video at 200% font on bright and dark scenes. The original filenames show 40%. The endpoint boards omit the empty segment and update elapsed time. The 4 dp lapis played line and 2 dp unplayed line sit on an opaque 8 dp black backing. A 2 dp black rim inside the 16 dp thumb separates its light centre from both lines. The unplayed fill at 60% over black gives `#8E8E90` and 6.42:1, the lowest of the three contrasts.

T6 counts the entire backing and outer thumb bounds. At 40% on the 640×360 gesture board the lighthouse retains 71% visibility, down from 74%. Both ridges and the sun remain above 60%. The boats remain mostly covered and the 23.82 dp clear band is marginal. These results apply to this synthetic composition only.

The icon silhouettes and conditional top group are transport geometry fixtures. [OWNER_INTENT](../../OWNER_INTENT.md) and [ONE_ATLAS §2.5 and §3](../ONE_ATLAS.md) govern production actions. `MediaActionSet.kt` orders the viewer actions Share, Edit (Save frame for video), Add to album, Delete, with Favourite and the rest in More; the slab here shows that order plus an always-present More. [ONE-8 #1224](https://github.com/LPStruiksma/atlas-gallery/issues/1224), dependent on [#1210](https://github.com/LPStruiksma/atlas-gallery/issues/1210), owns placement. Before #142 production dispatch, Strategy must reconcile the shared brief, action geometry, current action policy and exclusive source ownership with #1224 while retaining the accepted transport findings.

Independent PR review should inspect the composed SVGs and PNGs and hosted checks on the exact head. Roll back by plain revert. After merge and closure, Strategy resumes #142 for independent preflight of [check 6](https://github.com/LPStruiksma/atlas-gallery/issues/142#issuecomment-7441443827), retaining C1–C3 and gesture findings unless new harm appears. Production requires matching Design: PASS and exact-head runtime proof. The limitations below remain open without a new owner test.

**Product rule it follows (#654, Lukas 2026-11-20 02:13Z/02:22Z):** Samsung Gallery
**feature** parity stays (every viewer feature of parity §1/§6 has a home here), but
structure and look are Atlas's own: "the way that the various UI items look should
not be limited by it." So no Samsung layout value below is mandatory; each value is
either a v3 token or a named Atlas choice. If #665 changes a v3 value, change the
constant in `generate_target.py` and regenerate.

**What this is not:** a viewer implementation, a runtime capture of the target, a
physical Galaxy S24+ measurement, or acceptance of baseline defects. Every diagram is
a **target concept**: insets and cutout are copied from a named measured frame,
every other rectangle is **proposed**. No `app/src/main/**` change.

## Independent preflight repair evidence (#832)

The independent [DESIGN-8 review on #142](https://github.com/LPStruiksma/atlas-gallery/issues/142#issuecomment-7056330457) found three **BLOCKING** defects in the former proposed target. [Unit #832](https://github.com/LPStruiksma/atlas-gallery/issues/832) repairs the generator, rather than hand-editing its outputs:

* **C2:** every shown state draws the actual metadata over a local 60% black field. Explicit sRGB linearization in T4 gives a **5.18:1** white-media worst case (≥ 4.5:1) in light and dark theme; black media is 18.95:1.
* **C3:** the 2 dp white ring has a real 1 dp external black keyline in full-size, mini/state, photo and video render paths. The selected mark is at least **21:1** across white/black thumbnails (the sphere this round once also covered was removed by DESIGN-8R5; the ring is the only selection mark).
* **C1:** shown-chrome 200%-text long-video boards are composed at true 832×384 and 640×360 dp viewport scale from a deterministic synthetic scene (sun, ridges, lighthouse and sailboats), with playback, seek, strip and actions. T3 reports unobstructed media as 739.56×79.82 dp and 547.56×55.82 dp, respectively, five discernible features (a constant, superseded by the geometry-based proof below), 48 dp targets and a 12 dp video-to-strip gap. Hidden chrome remains context only.

* **Review round 1 repairs (#862):** metadata and video elapsed/duration text are drawn at the scenario's font scale (30/28 dp at 200%) and fitted with an ellipsis to the estimated slot width; 40% long-video boards show `0:33:30` / `1:23:45`; filmstrip thumbnails alternate synthetic white and black, and the selected thumbnail follows the white or black photo state, so the keylined ring is drawn over both extremes. Widths remain a 0.58 em estimate.

## Target-model repair evidence (#905, DESIGN-8R3)

The [second independent pre-build verdict on #142](https://github.com/LPStruiksma/atlas-gallery/issues/142#issuecomment-7062887326) asked for three repairs; [#905](https://github.com/LPStruiksma/atlas-gallery/issues/905) makes them in the generator only (no generated file is edited by hand):

* **Measured gesture input.** [`gesture-833-input.json`](gesture-833-input.json) holds five isolated #833 frames (portrait shown/hidden, rotation-1 landscape shown, photo and video) with run, head, report blob, px insets, cutout and current-viewer regions, tagged MEASURED / COMPUTED / PROPOSED. The generator adds `portrait-gesture` and `landscape-gesture` viewports from it; the three-button #616 baseline and its viewports are unchanged. Not-captured stays not-captured: rotation 270, hidden rotation-1 and every physical-device fact. See [GESTURE_NAV.md](GESTURE_NAV.md).
* **Four-edge gesture safety.** Every semantic hit is checked against both side back-gesture zones, all four `mandatorySystemGestures` edges and the cutout. The target never relies on an exclusion request (the system may cap or ignore one): back, top actions, play, seek (including both thumb endpoints), the filmstrip band and the slab or rail all sit inside an **interactive-safe envelope** `max(safeDrawing, side back zone, mandatory edge)` per edge. In portrait that moves the top row below the measured 55.8 dp mandatory-top edge (safeDrawing alone gives 44.4 dp) and the bottom pill above 32 dp (not 24.2). Result: 0 hits in any system zone in every gesture frame.
* **Non-fictional media proof.** The former unconditional `discernible_features = 5` is gone. Each scene feature (sun, two ridges, lighthouse as subject, two sailboats) has a box derived from the numbers that draw the scene; the generator samples how much of it lies under chrome that covers (pills, slab/rail, filmstrip tiles, the 60% metadata and label fields, play, seek) and calls it discernible at ≥ 60% visible. A board passes when the **subject plus at least 3 of the other 5 features** (4 of 6 in total, subject included) are discernible; negative controls (subject covered, band covered, everything covered) fail as they must ([tables.md T6](tables.md)). If a board fails, the generator reflows chrome: **level 1** moves the four actions to a right-edge rail, **level 2** also collapses the filmstrip to a 48 dp peek band. The first passing rung is used; none is forced to pass. Actual-scale composed boards (1 dp = 1 px, bright and dark media; the viewer ground and slab are identical in light and dark theme, so one render per tone covers both) are in [`boards/`](boards/), rendered by [`render_boards.mjs`](render_boards.mjs).

C2 (60% local metadata field, ≥ 5.18:1) and C3 (1 dp black keyline on the ring) are untouched and still computed by the same code.

**Judgement calls for Review.** (1) The rule (subject + 3 of the other 5, so 4 of 6 in total) is a design choice: the two sailboats sit in the lower water band by scene construction, so any bottom transport legitimately covers them in landscape; the subject plus sun/ridge context is what must stay recognisable. Narrow 640×360 long video at 200% font passes at exactly 4/6 with a 23.8 dp free band in the gesture case, so it is **marginal**, not comfortable. (2) Level 1/2 reflow is proposed and only drawn where the proof needs it (only `landscape-gesture` video-long-font200 reaches level 1).

These are static proposed-target checks, not runtime or device evidence. The explicit UNKNOWNs below remain gates for an implementation review.

## Sources

| Kind | Where | Used for |
|---|---|---|
| MEASURED, three-button | [run 44627923073](https://github.com/LPStruiksma/atlas-gallery/actions/runs/44627923073), artifact `ATLAS-android-UI-evidence-shard-0`, `ui-evidence/viewer-609-photo.json` (13 frames) and `viewer-609-video.json` (16 frames); PNGs in `ATLAS-android-UI-evidence` | Window, density, insets, cutout and current semantic bounds |
| MEASURED, gesture navigation (current viewer) | [run 44869342120](https://github.com/LPStruiksma/atlas-gallery/actions/runs/44869342120), evidence head `9600527142706cf8cc6d252d73a52a4af1fe8232`, copied to [`gesture-833-input.json`](gesture-833-input.json) | `*-gesture` viewports: side back zones, mandatory edges, safeDrawing and cutout. Emulator, not a physical S24+ |
| COPIED extract | [`measured-baseline.json`](measured-baseline.json), written by [`extract_baseline.py`](extract_baseline.py) | Measured three-button input of the generator (the other measured input is `gesture-833-input.json`, above) |
| PROPOSED | [`generate_target.py`](generate_target.py) → [`target-geometry.json`](target-geometry.json), [`tables.md`](tables.md), [`GESTURE_NAV.md`](GESTURE_NAV.md), [`svg/`](svg/), [`boards/*.svg`](boards/) | Every target rectangle, check and diagram. `boards/*.png` are rendered from the board SVGs by [`render_boards.mjs`](render_boards.mjs), not by the generator |
| Rules | #654 / #665 Quiet Frame v3 (look, structure), [Samsung parity §1/§6](../../product/SAMSUNG_PARITY_SPEC.md) (**features and behaviour only**), [OWNER_INTENT](../../OWNER_INTENT.md) | Constants below |

Host for all measurements: GitHub API 35 x86_64 `pixel_6` emulator with
`S24DisplayRule` (1080×2340 px, 450 dpi → **2.8125 px/dp**, observed per frame). Not Lukas's phone.

Regenerate from the checked-in measurements with Python 3 and Node. Only run the extract step when refreshing the baseline. This pack uses the system librsvg and Cairo libraries on Linux with DejaVu Sans. Omit `--librsvg` for the existing Playwright Chromium path. Font rasterization and antialiasing can vary by renderer.

```bash
python3 docs/design/viewer-142-target/extract_baseline.py <dir with viewer-609-*.json> [gesture report.json <run id> <head sha>]
python3 docs/design/viewer-142-target/generate_target.py
node docs/design/viewer-142-target/render_boards.mjs --librsvg   # boards/*.svg -> boards/*.png
```

Determinism check: run `generate_target.py` twice and `git diff --exit-code docs/design/viewer-142-target` (the Python outputs are byte-identical).

## Measured current implementation (summary)

Full numbers: [`measured-baseline.json`](measured-baseline.json); per viewport: [tables.md T1/T2](tables.md).

| | Portrait 1080×2340 px = 384×832 dp | Rotated landscape 2340×1080 px = 832×384 dp |
|---|---|---|
| Frame key | `photo/bright/dark/portrait/shown` | `photo/bright/dark/landscape/shown` (rotation 1, width > height) |
| Navigation | three-button (`navigation_mode=0`) | three-button |
| safeDrawing L/T/R/B | 0 / 125 / 0 / 135 px = 0 / 44.4 / 0 / 48 dp | 125 / 68 / 135 / 0 px = 44.4 / 24.2 / 48 / 0 dp |
| Status / navigation bars | top 44.4 dp / bottom 48 dp | top 24.2 dp / right 48 dp |
| Cutout | 480,0 → 595,125 px (top centre) | 0,485 → 125,600 px (left edge) |
| Current back, details, favourite…delete, play/pause | 40.2×40.2 dp semantic, `at_least_44dp=false` | same |
| Current thumbnails | centre 37.3×50.2 dp, neighbour 29.9×40.2 dp | same |
| Current video controls → filmstrip | 87.8 dp (one 4 s clip, 100% font, portrait) | not measured as a gap |
| Hidden chrome | safeDrawing 0 / 44.4 / 0 / 0 dp (cutout only; bars hidden) | not captured |

## Proposed target model

dp, origin top-left, `S = safeDrawing`. **v3** = value from #654; **Atlas choice** = proposed here (v3 silent).

| Rule | Value | Source |
|---|---|---|
| Touch target for every control | **48 × 48** semantic hit (visible shape + 4 each side) | v3 "touch targets ≥ 48 dp" |
| Viewer ground | `#000000` both themes | v3 |
| Action slab | Share · Edit (photo) or Save frame (video) · Add to album · Delete · **More** (`MediaActionSet` viewer order); five 48 hits, 8 gaps, 4 padding → **280 × 56**, radius **24**, solid lapis **`#3448E0`**, white icons; centred on safe width, bottom `H−S.b−12` | v3 viewer slab; layout Atlas choice. Edit opens the one central editor (AI edit and Face Swap inside it) |
| Filmstrip | tiles **44 × 56**, radius **8**, **4** gaps (48 pitch), current item **not** enlarged; **2 dp white ring** + **1 dp black keyline** only; no sphere (Lukas 2026-12-10) | v3 ring + tile radius; sizes Atlas choice (replaces Samsung 30×40 / 2 dp) |
| Filmstrip touch band | 64 tall (4 + tile 56 + 4), full safe width, bottom 8 above the slab (portrait) or beside the slab in the landscape band; one **48 × 64** cell per tile, contiguous, non-overlapping | Atlas choice |
| Back | 40 circle at `S.l+12, S.t+8`, hit 48; fill mist `#14152A` at 80% | Atlas choice |
| Top-right group | one pill, N = 1–3 contiguous 48 hits (Find this person only with indexed faces, Find similar, Details), right edge `W−S.r−12` | parity features; Atlas placement |
| Date, time, place | "20 November 2026 at 14:32 in Utrecht" (no middle dots); Funnel Sans body 15/22, place secondary 14/20 | v3 type + "no middle-dot meta strings" |
| Metadata reflow F1 (portrait) | 1 line in the row → 2 lines in the row → below the row (`S.t+56`), full safe width − 24, ≤ 2 lines, ellipsized | Atlas choice |
| Metadata reflow F2 (landscape) | never a second row; one centred line, place ellipsized first; full text in Details | Atlas choice |
| Missing date/place | omit; no placeholder, no empty row | v2/v3 removal list |
| Top scrim | 35% black, 0 → lowest top element + 16; metadata additionally has a local **60%** black field padded 8×4 | v2 carried plus #832 C2 repair |
| Video row | 48 tall; portrait: bottom **12** above the strip band (rule ≥ 8); landscape: bottom-aligned with the slab hits, strip (if shown) **12** above it; play 48 hit left; elapsed/duration secondary 14/20 sized for the longest value; seek hit between; track 4 played / 2 unplayed on 8 black, thumb 16 including rim, inset 8 so the thumb stays inside the hit at 0% and 100% | parity §6 features; Atlas layout |
| Video reflow F3 | seek hit < 120, or labels taller than 48 → labels above the bar | Atlas choice |
| Motion | **200 ms Lift**; chrome and system bars together; "remove animations" cuts | v3 |
| Icon artwork | 22 dp (v2 value carried until L2 sets icons) | v3 silent |

## Geometry results

Every viewport × 10 scenarios: [tables.md T3 and T3b](tables.md). Across all **54** chrome-shown scenarios (6 viewports × 9): 0 hit collisions,
0 hits outside safeDrawing or the interactive-safe envelope, 0 hits over the cutout or in any
system gesture zone, 0 controls in the image-centre zone, **0 hits under 44 dp** (all ≥ 48, including filmstrip cells), and seek thumbs inside their hit at 0% and 100% everywhere. The 12 dp video ↔ strip gap is asserted only where a strip is visible above or below the transport; where the strip is hidden the check reads `n/a (strip hidden)`. Scene features:
every chrome-shown scenario passes the proof of [T6](tables.md) at the rung named in T3.

| Viewport | Top chrome bottom | Bottom chrome top (photo) | Free media band (photo) | Worst free media band |
|---|---|---|---|---|
| portrait-3button (measured insets) | 122.4 (metadata below row) | 644.0 | 505.6 | 339.6 (long video, 200% font) |
| landscape-3button (measured insets, rotation 1) | 76.2 (metadata inline) | 308.0 | 215.8 | 151.8 (long video, strip above transport) |
| landscape-narrow-computed (640×360, same insets) | 76.2 | 284.0 | 191.8 | 159.8 (long video 200%, strip hidden) |
| portrait-gesture (**MEASURED #833**, envelope 29.9 / 55.8 / 29.9 / 32) | 153.8 (metadata below row) | 660.0 | 490.2 | 344.2 (long video, 200% font) |
| landscape-gesture (**MEASURED #833**, rotation 1) | 76.2 | 276.0 | 183.8 | 183.8 (photo; video strip hidden) |
| landscape-narrow-gesture-computed (640×360, **COMPUTED**) | 76.2 | 252.0 | 159.8 | 127.8 (long video 200%, strip hidden) |

Visible chrome keeps 12 dp from the side and bottom safe edges (back left, group
right, slab bottom) and 8 dp below the safe top.

## Diagrams (target concepts, inspectable SVG)

| File | Shows |
|---|---|
| [`svg/portrait-3button--photo.svg`](svg/portrait-3button--photo.svg) | Portrait, photo, measured insets/cutout, every target box with numbers |
| [`svg/portrait-3button--video-long-font200.svg`](svg/portrait-3button--video-long-font200.svg) | Portrait, long video at 200% font (F1 + F3), gap annotation |
| [`svg/portrait-3button--photo-font200-longplace.svg`](svg/portrait-3button--photo-font200-longplace.svg) | Metadata below the row, 2 lines, ellipsized |
| [`svg/landscape-3button--*.svg`](svg/) | Physically rotated landscape (rotation 1, cutout left, nav right) |
| [`svg/landscape-narrow-computed--*.svg`](svg/) | Narrow 640×360 landscape stress case (computed) |
| [`svg/*--states.svg`](svg/) | 21-state target matrix per viewport |
| [`svg/*--interaction.svg`](svg/) | Gesture priority bands, system zones, seek endpoints, hidden-chrome panel and TalkBack order |
| [`boards/*.png`](boards/) | Actual-scale composed long-video 200% font boards, chrome shown, bright and dark media |
| [`svg/*-gesture*--*.svg`](svg/) | The same set on the measured #833 gesture insets and the computed 640×360 gesture case |

Legend: teal dashed = measured safeDrawing; blue = measured bars; red = measured
cutout; pink dashed = proposed semantic hit; orange dashed = proposed strip band;
yellow = proposed text box (width is an estimate).

## Target states

| State | Target treatment | Evidence here | Status |
|---|---|---|---|
| Light / dark theme | Viewer is black in both; slab `#3448E0` and white ring in both | states.svg white/black photo/video matrix, T4 | proposed static check |
| Bright / dark synthetic photo/video | Actual metadata uses the 60% local scrim; the selected ring keeps its white fill plus an external black keyline | states.svg first eight states, T4 | proposed static check; **C2/C3 repaired** |
| Photo only / video | Video adds the 48 row above the strip | layout SVGs, T3 | proposed |
| Chrome + system bars shown / hidden | One media tap; 200 ms Lift; hidden = media only | states.svg shown matrix + hidden context, measured hidden frames | proposed |
| Short (0:04) / long (1:23:45) video | Labels sized for the longest value; seek width in T3 | states.svg video states, T3 | proposed |
| Seek start / end | Thumb fully inside the 48 hit (8 inset) | states.svg seek-start/end states | proposed |
| Long filmstrip (30+) | Virtualized; band ends fade 24 dp; centre item = pager item | states.svg long-filmstrip state | proposed |
| 200% font | F1 / F2 / F3 | T3, font200 SVGs | proposed; text widths estimated |
| Missing date / place | Omit | states.svg missing-metadata states, T3 | proposed |
| Pending (decode not ready) | Cached strip thumbnail as placeholder, chrome shown, no text | states.svg pending state | proposed |
| Unavailable / error | 22 dp neutral glyph, no text; back, Details, delete live; favourite/edit/share disabled | states.svg error state | proposed; error vs loading **NOT_CAPTURED** in baseline |
| Empty catalogue | Immediate safe exit, viewer never shown | measured assertion (`emptyCatalogueUsesSafeExitWithoutShowingViewer`) | measured (current) |
| One-handed reach | Slab, play, seek and strip in the bottom third; back/top group in the top third | states.svg reach-zone state, T5 | proposed; **C4** |
| TalkBack / action order | interaction.svg 1–13 | interaction.svg | proposed; spoken output **NOT_CAPTURED** |
| Gesture navigation | Layout follows the interactive-safe envelope; no hit in any system zone; no exclusion request relied on | [GESTURE_NAV.md](GESTURE_NAV.md), `*-gesture` SVGs, T3 | geometry **computed on MEASURED #833 insets**; target behaviour **UNVERIFIED** |
| Rotation 270 (cutout right) | Inset-driven model mirrors | not drawn | **UNKNOWN** |

## Gesture priority and TalkBack order

See [`svg/portrait-3button--interaction.svg`](svg/portrait-3button--interaction.svg) (its red side bands are a 24 dp placeholder, not a measurement).

1. **System-owned zones** (`systemGestures` sides and `mandatorySystemGestures` edges, MEASURED in
   the `*-gesture` viewports) always win. No control or drag enters them, so the target asks
   for **no** `setSystemGestureExclusionRects` (such a request is best-effort and is never relied on).
   In three-button mode no edge zone exists; the `*-3button` diagrams draw a 24 dp placeholder only.
2. **Seek drag** consumes its gesture; no chrome toggle or pager swipe. A frame-thumbnail
   seek strip while held (parity VIEW:V16–V18 feature, **UNVERIFIED**) would reuse the strip band.
3. **Strip drag / tap**: horizontal slop scrubs with platform fling; tap selects that
   tile (48 cells, no ambiguity). Never toggles chrome.
4. **Buttons**: 48 hits; sliding off cancels.
5. **Media**: single tap toggles chrome after the double-tap timeout; double-tap zoom;
   pinch; horizontal pager; swipe up = Details, swipe down = close (unzoomed).

TalkBack: back → date, time and place (one node) → shown top actions → media
("Photo N of M: title") → play/pause → seek (adjustable) → filmstrip (collection,
current selected, previous/next actions) → Share → Edit (Save frame for video) → Add to album → Delete → More.

## Conflicts and choices for the preflight

| # | Item | Fact | Proposed resolution |
|---|---|---|---|
| C1 | Primary media on narrow 200% long-video boards | Former proof printed a constant "five features" | **Repaired (#905):** geometry-based per-feature visibility with an explicit threshold, negative controls and adaptive reflow ([T6](tables.md), [`boards/`](boards/)); the 640×360 gesture case is marginal (4/6) |
| C1a | Filmstrip touch size | Resolved by #654: leaving Samsung's 30×40 / 2 dp lets cells be 48 × 64 (was 48 × 76 with the sphere) | 44×56 tiles at 4 dp gaps (fewer tiles visible: 7 portrait, 15 landscape) |
| C2 | 35% top scrim vs 4.5:1 text | Ink `#F2F3F8` on 35% black over white was **2.20:1** | **Repaired:** actual text has a 60% local black field; explicit linear-light sRGB calculation gives **5.18:1** worst case |
| C3 | White ring on bright content | Ring alone is 1.0:1 on white | **Repaired:** real 1 dp external black keyline in every generator render path; the selected-state worst case is 21:1. The sphere is gone (DESIGN-8R5) |
| C4 | Back in the top third | Centre y 72.4 of 832 | Keep; swipe-down close and system back are reachable exits. v3 frees a move to the slab if the preflight prefers |
| C5 | Icon size | v3 silent | 22 dp until BRAND-L2 sets icons |

## Unknown or unverified (do not read as passing)

- Physical S24+ panel and real S24+ visual inspection, One UI gesture settings: **UNKNOWN**.
- Gesture navigation: insets and side zones are **MEASURED on the emulator for the current viewer** (#833); **target** gesture safety, home/back/drag behaviour, rotation 270 and hidden rotation-1 remain **UNVERIFIED / NOT CAPTURED**; physical One UI gesture settings **UNKNOWN**.
- VIEW:V16–V18 seek frame strip behaviour: **UNVERIFIED**.
- Text widths use a 0.58 em estimate for Funnel Sans; the implementation must measure real text.
- Rotation 270, split-screen, foldables: **UNKNOWN / NOT CAPTURED**.
- Spoken TalkBack, codec-error video and loading state: **UNKNOWN / NOT CAPTURED** (as in #609); the long-duration board here is synthetic static evidence, not decoded playback.

## Capture manifest required at implementation review

The production viewer PR (only after a preflight PASS) must attach exact-head
emulator captures and a measurement report under the same schema for: portrait and
rotated landscape × light/dark × bright/dark photo × shown/hidden; video short and
long × playing/paused × seek start/end; 200% font portrait and landscape; missing
place and date; unavailable media; gesture navigation portrait and landscape (with taps and drags exercised at the envelope edges); and verify actual semantic bounds of at least 48 dp per axis for every control including
filmstrip cells and `video_controls_to_filmstrip_gap_dp ≥ 8` in each video frame.
