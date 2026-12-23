# SWAP-P1E (#1298): Choose photos baseline and proposed chooser states

Prerequisite for [#1202](https://github.com/LPStruiksma/atlas-gallery/issues/1202) (Swap person picker). Evidence only: no shipping code changes. Two parts, kept apart on purpose:

1. **Baseline (observed):** what the current Swap person "Choose photos" chooser (S8) actually shows on a synthetic library, from a real emulator run. See [Baseline](#baseline-observed-on-the-emulator).
2. **Target (proposed):** annotated wireframes for the chooser #1202 should build. These are HTML wireframes at S24+ size, **not Compose renders**. See [Proposed states](#proposed-states-wireframes).

All imagery is synthetic: the emulator fixtures are `SyntheticFace` drawings and plain colours; the wireframe faces and scenes are SVG drawn in `render/frames.html`.

## Baseline (observed on the emulator)

**Code read (live `main` at `068bf05`):** `AtlasSwapPersonHost.photosToPick()` in `app/src/main/java/nl/atlas/gallery/featureidentity/ui/SwapPersonEntry.kt` takes the gallery's stills, sorts them newest first, keeps the newest `MAX_PICK_SCAN = 120`, runs face detection (YuNet) and embedding on each in turn, and stops once `MAX_PICK = 36` photos with a face are collected. `ChoosePhotosSheet` in `ReferencePhotosSheet.kt` shows that list in a 3-column grid with a title, a "Choose 3 to 12 photos of one person. N chosen." line, Close and Next. The code has no search, sort, album or date navigation in this sheet, and no loading, empty or error state of its own (the grid is simply empty until the list arrives).

**Probe:** `app/src/androidTest/java/nl/atlas/gallery/featureidentity/ui/SwapChoosePhotosBaselineEvidenceTest.kt` opens the real `MainActivity` at 1080 x 2340, density 450, light, 100 % font, then viewer ⋮ > Swap person > Choose photos, with the production host behind it (no fake). It asserts only fixture facts (row count, date order, the older reference passes the Swap person still-photo guard and has one detectable face) and that the chooser sheet opens. Everything the chooser shows is recorded, not asserted (logcat tag `ATLAS_SWAP_P1E`, one JSON record per scenario, plus screenshots), so the test stays valid after #1202 changes the chooser.

**Since #1700** the chooser shows the whole library, so the two limits measured below are gone and the same test now asserts the opposite: in both layouts the old reference photo is in the chooser and can be chosen. The numbers and screenshots on this page are of the first chooser.

| Scenario | Fixture (newest first) | What it separates |
|---|---|---|
| display cap | 125 face photos, 1 min apart; then the reference (green band), 730 days older | The 36-photo display cap, with all 120 scanned photos having a face |
| scan cap | 100 plain photos; 21 face photos, the 21st (121st newest overall) with a magenta band; then the reference | The 120-photo scan cap: only 20 faces are inside the window |

**Exact-head runs.** Two runs, same probe journey; the screenshots below come from the second.

- [Run 47060144264](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47060144264) on `e5c5aec013048f824caded5940c523e204fbc9bb` (API 35 emulator, `pixel_6` profile overridden to 1080 x 2340 / 450 dpi by `S24DisplayRule`). Build green, shard 0 green, [shard 1](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47060144264/job/144094651678) red, aggregate red. Both probe tests passed (display cap in shard 1, scan cap in shard 0). Shard 1's red came from four tests outside this PR: `Design6QuietStatesEvidenceTest` (two blank-capture failures, see #1371) and `ViewerLightSystemBarsTest` (two zero landscape-cutout assertions, see #1339). No re-run. All six screenshots were pulled from the shard artifacts ([shard 0](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47060144264/artifacts/15699329552), [shard 1](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47060144264/artifacts/15698422856), both expire 2026-12-10) and committed byte for byte.
- [Run 46385182187](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46385182187) on `b12c12096b74664143ab067c6a76c9f6c8bc7a08`: same results (36 and 20 photos); its display-cap chooser-top capture was blank and shard 0 kept no screenshots, which the probe and #1075 have since fixed. Its JSON lines stay in the logcat file.

The raw records are copied verbatim in [baseline/atlas-swap-p1e-logcat.txt](baseline/atlas-swap-p1e-logcat.txt) from the per-test logcat files (`app/build/outputs/androidTest-results/connected/debug/emulator-5554 - 15/logcat-nl.atlas.gallery.featureidentity.ui.SwapChoosePhotos*BaselineEvidenceTest-chooserBaseline.txt` in the shard artifacts). **Size-bound copy:** logcat cuts each entry at about 4 KB, so in run 47060144264 each record ends partway through the `scrollPastLastError` stack trace and the trailing `fixtureOrderAtChooser` field is missing; the full record existed only in the test process. Every field in the table below is present in the kept part. The probe now logs the record in numbered 3,000-character parts (`part i/n`), so the next run keeps it whole.

| Observed | display cap | scan cap |
|---|---|---|
| Fixture rows verified newest first by `DATE_TAKEN` (and still in that order when the chooser had loaded, run 46385182187) | 126 (yes) | 122 (yes) |
| Whole emulator gallery (images) / newer than the reference | 126 / 125 | 122 / 121 |
| Faces detected per newer face photo (YuNet, same filter as the host) | 1 on each of 125 | 1 on each of 21 |
| Older reference: guard says eligible, faces detected | yes, 1 | yes, 1 |
| Photos the chooser shows (files `photosToPick()` wrote; grid scrolls to index N-1, and index N fails with `IllegalArgumentException: Can't scroll to index N, it is out of bounds [0, N)`) | **36** | **20** |
| Older reference shown | **no** | **no** |
| 121st newest photo (magenta, a face) shown | no | **no** |
| Search, sort, album or date/year control in the sheet | none | none |
| Sheet contents (semantics) | Close, "Choose photos", Next, "Choose 3 to 12 photos of one person. 0 chosen.", grid | same |
| Time from tapping Choose photos to the first tile (run 47060144264; run 46385182187) | 6.9 s; 7.0 s | 8.6 s; 10.4 s and 9.5 s |

**What this shows.** Both limits are real and separate. With faces everywhere, the display cap stops the list at 36 photos, all from the newest few minutes of the library. With 100 newer photos that have no face, the scan cap leaves only the 20 faces inside the newest 120 stills; the 21st face, one place further back, never appears. In both layouts a perfectly usable, older photo of the person cannot be reached, and the sheet offers no search, sort, album or date route to it. This matches the owner's words in #1202. No result contradicted the code reading.

**Screenshots** (1080 x 2340, light, 100 %):

| File | What it shows |
|---|---|
| [baseline/p1e-display-cap-person-sheet.png](baseline/p1e-display-cap-person-sheet.png) | The Swap person sheet over the viewer: "No named people yet" and the Choose photos tile. |
| [baseline/p1e-display-cap-chooser-top.png](baseline/p1e-display-cap-chooser-top.png) | The chooser once its first tiles drew: Close, "Choose photos", disabled Next, the count line, then a plain 3-column grid of face photos. No search, sort, albums or dates. |
| [baseline/p1e-display-cap-chooser-end.png](baseline/p1e-display-cap-chooser-end.png) | The same chooser scrolled to its last tile (index 35): the grid ends on a full row; nothing older follows. |
| [baseline/p1e-scan-cap-person-sheet.png](baseline/p1e-scan-cap-person-sheet.png) | The same Swap person sheet in the scan-cap library. |
| [baseline/p1e-scan-cap-chooser-top.png](baseline/p1e-scan-cap-chooser-top.png) | The scan-cap chooser: same sheet and grid, only face photos (the 100 newer plain photos are skipped). |
| [baseline/p1e-scan-cap-chooser-end.png](baseline/p1e-scan-cap-chooser-end.png) | Scrolled to its last tile (index 19): the grid ends on a partial row of 2, so 20 photos in total; neither the magenta 121st photo nor the green reference appears. |

All six are the original 1080 x 2340 captures from run 47060144264, inspected by eye. SHA-256: display person-sheet `a2438608…`, chooser-top `4419d290…`, chooser-end `b2e629c5…`; scan person-sheet `92d18a09…`, chooser-top `52ce56e9…`, chooser-end `4e64fc93…`.

Earlier diagnostic run [46377745026](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46377745026) on `9f84e43` failed in this probe before the chooser (it waited for a fixture tile that the date-created timeline had placed off screen); the fix is in `b12c120`. Raw failure: [PR comment](https://github.com/LPStruiksma/atlas-gallery/pull/1304#issuecomment-7273029313).

## Proposed states (wireframes)

Rendered by `node docs/design/swap-p1-preflight/render/render.mjs` (Playwright Chromium, 384 x 832 dp viewport at device scale 2.8125 = **1080 x 2340 px**, the S24+ default). `--clean` renders the same frames without annotations. Magenta numbered badges and dashed outlines are annotations (dashed outline = a 48 dp touch target); hatched bands are the status (36 dp) and gesture-navigation (24 dp) insets. Light theme, 100 % font unless named. [Contact sheet](contact-sheet.png).

### What the proposal changes, in one place

- **The whole library is reachable.** The chooser lists every authorized still photo in true date-taken order (newest first by default), grouped by month, with a held-sphere scrubber for years. No scan window and no display cap.
- **No face detection over the library.** Tiles are plain photos. Detection runs on one photo, when it is tapped. A photo with no usable face gets a short message and is not added; a photo with several faces asks "Which one is Ana?" (the existing `WhichFaceSheet` question).
- **No invented ranking.** The named-person section shows the person's own People photos (already indexed by People, no new detection); "All photos" is plain date order. No "best match" or confidence order anywhere.
- **Search, sort and albums.** One search field (places, dates, text the existing search understands), a sort menu (date newest/oldest, size, name) and an Albums tab.
- **Selection is kept everywhere.** The bottom tray holds the chosen photos across search, sort, tabs and album open/close. Selection is keyed by stable photo identity (MediaStore id plus revision), so the same photo shown in "Photos of Ana" and in "All photos" carries the same pick number and is counted once.
- **The 3 to 12 rule stays.** Next is enabled only from 3 to 12; a 13th tap explains the limit instead of silently failing.
- **Confirm, back and cancel always reachable.** ✕ (top left, closes; asks before discarding a choice), system Back (steps out of an open album, then closes), Next (bottom right, above the navigation inset and above the keyboard).

### State-to-file matrix

| # | State | File | Annotations |
|---|---|---|---|
| 01 | Loading | [frames/01-loading.png](frames/01-loading.png) | 1 ✕ closes at any time. 2 Held sphere climbing an arc (Quiet Frame loading signature). 3 Plain "Loading your photos", no banner. 4 Next disabled with "Choose 3 more". |
| 02 | Empty / no matches | [frames/02-no-matches.png](frames/02-no-matches.png) | 1 Query stays in the field with a clear button. 2 Says what did not match. 3 One action, Clear search. 4 Chosen photos survive a search with no results. An empty library uses the same layout: "No photos to choose from." |
| 03 | Error / retry | [frames/03-error-retry.png](frames/03-error-retry.png) | 1 Plain cause. 2 Try again (48 dp). 3 ✕ still closes; the choice so far is kept. |
| 04 | Named person and All photos (default) | [frames/04-person-and-all-photos.png](frames/04-person-and-all-photos.png) | 1 ✕ close. 2 Search field. 3 Photos / Albums tabs. 4 Sort. 5 "Photos of Ana" from People (only when the person is named in People; otherwise this section is absent). 6 "All photos", labelled with its true order. 7 Month header. 8 The same photo (same id, same pixels) as pick 1 in the person strip: same number, counted once (stable identity); picks 2 and 3 likewise appear in both the strip and the tray. 9 Held-sphere scrubber showing the month. 10 Tray of chosen photos, each with ✕. 11 Next. |
| 05 | Deep timeline with scrubber | [frames/05-deep-timeline-scrubber.png](frames/05-deep-timeline-scrubber.png) | 1 Sticky month header (March 2019). 2 Older photo chosen as pick 4. 3 Year rail shown while dragging. 4 Scrubber sphere being dragged (48 dp target). 5 Tray keeps picks made in 2026. |
| 06 | Search with keyboard and insets | [frames/06-search-keyboard.png](frames/06-search-keyboard.png) | 1 Typed query. 2 Result count. 3 Pick made inside results. 4 Tray and Next ride above the keyboard (IME inset), never under it. 5 Keyboard. |
| 07 | Album browse | [frames/07-albums.png](frames/07-albums.png) | 1 Albums tab. 2 Album card (whole card is the target). 3 Tray unchanged. |
| 08 | Album open | [frames/08-album-open.png](frames/08-album-open.png) | 1 ← returns to the album list (Back does the same). 2 Picks inside the album continue the numbering. 3 Tray holds picks from the timeline and the album. |
| 09 | Sort menu | [frames/09-sort-menu.png](frames/09-sort-menu.png) | 1 Menu with four 48 dp rows: date newest, date oldest, size largest, name A to Z; current one checked. 2 Changing sort keeps the selection and the scroll anchor. |
| 10 | No usable face | [frames/10-no-usable-face.png](frames/10-no-usable-face.png) | 1 The tapped photo is marked, not added. 2 One-line message: "No clear face in this photo. Try another one." |
| 11 | Multiple faces | [frames/11-multiple-faces.png](frames/11-multiple-faces.png) | 1 "Which one is Ana?" (existing question). 2 Each face is a large target. 3 Skip this photo. |
| 12 | 12 selected (limit) | [frames/12-twelve-selected-limit.png](frames/12-twelve-selected-limit.png) | 1 Unchosen photos dim. 2 A 13th tap explains the limit. 3 Tray scrolls with all 12. 4 Next stays enabled. |
| 13 | Dark | [frames/13-dark.png](frames/13-dark.png) | Same as 04 with dark tokens (ground `#000000`, brand-fill `#3448E0`, brand-text `#8C9BFF`). |
| 14 | 200 % font | [frames/14-font-200.png](frames/14-font-200.png) | Same as 04 at 200 % text. Title and labels wrap instead of truncating; ✕, Sort, Next and the tray stay on screen and at least 48 dp; the content area scrolls. |
| 15 | Close with choices | [frames/15-close-with-choices.png](frames/15-close-with-choices.png) | 1 ✕ or Back with picks asks once. 2 Keep choosing. 3 Discard. With no picks, ✕ closes at once. |

Every frame carries the "WIREFRAME · proposed for #1202" tag in its annotated version. Pixels were inspected in the rendered PNGs (sizes checked to be 1080 x 2340), not only by filename.

### Viewport, insets, theme, font, targets

- Viewport 384 x 832 dp = 1080 x 2340 px at 450 dpi (2.8125 px/dp). Status inset drawn as 36 dp, gesture navigation as 24 dp; the build must read real `WindowInsets` (system bars, display cutout, IME), as `SwapPersonEntryEvidenceTest.assertRows` already does for the entry rows.
- Light and dark use the Quiet Frame v3 tokens ([QUIET_FRAME.md](../QUIET_FRAME.md)): lapis brand-fill for the primary button and selection sphere, brand-text for the title, mist for the search field and tab track. Selection = lapis sphere with a 2 dp white halo and the pick number (the "held sphere" signature); scrubber = 46 dp lapis sphere with the month.
- Type: Funnel Display for the title, Funnel Sans elsewhere, sentence case. At 200 % the layout wraps; nothing is ellipsized away.
- Touch targets (proposed interactive bounds, not just drawn sizes): ✕, ←, Sort, the search clear button and Next are 48 dp or larger; Photos/Albums tabs are 48 dp tall; each tray thumbnail is a 48 dp square and tapping it removes that pick (the small ✕ on it is only a cue); the scrubber sphere is drawn at Quiet Frame's 46 dp but its hit area is a 48 dp square around it; sort menu rows are 48 dp; photo tiles are about 127 dp. Dashed outlines in the annotated frames mark the interactive elements.

### What can be reused (to check during #1202 Dev, not verified here)

- `ExternalPickerHost.kt` (#573): already shows the library's Pictures timeline grid and an Albums list for another app's pick, with a choice kept across rotation and keyed by item URI (`PickSelection`), and loading/empty states (`AtlasGalleryLoading`, `PickerEmpty`). It is the closest existing piece to the proposed Photos and Albums tabs. Whether `PickerGrid` / `PickerAlbums` can be hosted inside the Swap flow without the external-pick Activity's assumptions is **unverified**.
- `FaceSearchResultsScreen.kt` `FaceReferenceChooser`: a full-library still-photo grid (all non-video items, no cap) with "Loading your photos…" and "No photos to choose from." It proves a full-library list is affordable on this catalogue; it has no search, sort or albums.
- The current `ChoosePhotosSheet` keeps its pick rules (3 to 12, multi-face question via `WhichFaceSheet`, `matchFace`), which the proposal keeps; only where the candidate photos come from, and when detection runs, changes.
- The existing search (AtlasSearch, #175) and the Quiet Frame scrubber are the intended sources for search and the year scrubber; their API fit inside this sheet is unverified.

### References (observed versus proposed)

- Material 3 search: [m3.material.io/components/search/guidelines](https://m3.material.io/components/search/guidelines) (search bar that keeps the query and offers clear). Material 3 bottom sheets: [m3.material.io/components/bottom-sheets/guidelines](https://m3.material.io/components/bottom-sheets/guidelines) (used here for the "Which one is" question only; the chooser itself becomes a full-height surface because it has to hold search, tabs and a deep timeline).
- Photo-library reference: the Android photo picker, [developer.android.com/training/data-storage/shared/photopicker](https://developer.android.com/training/data-storage/shared/photopicker), which offers Photos and Albums views over the whole library with a selection limit. Its layout is cited from its documentation, not observed on a device in this unit.
- Observed: the ATLAS baseline above (emulator). Proposed: every file in `frames/`.

## Files

- `render/frames.html`, `render/render.mjs`: wireframe source and renderer.
- `frames/*.png`: the 15 annotated proposed frames; `contact-sheet.png`: all of them small.
- `baseline/`: screenshots and the logcat JSON from the emulator run, copied from the run's artifacts.
