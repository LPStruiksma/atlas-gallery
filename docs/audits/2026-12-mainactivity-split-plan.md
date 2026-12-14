# AUDIT-API-1: MainActivity.kt split plan (report only)

Issue #2040 · Date 2026-12-14 · Base commit `ee9203a` (APP-SIZE #2035)
Scope: `app/src/main/java/nl/atlas/gallery/MainActivity.kt` and the `AtlasApp`
composable inside it. No code, test or config is changed by this unit.

Anything marked **unverified** was not confirmed by reading a file or running a
command. Everything else cites the file and line, or the command and its output.

---

## The 5 findings that matter most

### F1. `AtlasApp` is 73% of the file, and almost every feature edits it

Evidence:

```
$ wc -l app/src/main/java/nl/atlas/gallery/MainActivity.kt
7681
$ grep -n 'fun AtlasApp' MainActivity.kt        -> 1629   (ends at 7224; AlbumStrip starts 7225)
```

`AtlasApp` covers lines 1629–7224, which is **5,596 lines**. Counted over that range only
(`awk 'NR>=1629 && NR<=7224'` then `grep -c`):

| Pattern | Count |
|---|---|
| `remember` | 242 |
| `mutableStateOf` | 93 |
| `LaunchedEffect` | 92 |
| `rememberSaveable` | 30 |
| `collectAsState` / `collectAsIdentityState` | 13 |
| `BackHandler` | 12 |
| `rememberLauncherForActivityResult` | 11 |
| `DisposableEffect` | 3 |

Harm: every route, tab, sheet and batch action is a hunk in the same function, so
unrelated PRs conflict and must be rebased one at a time.
Fix: move the code that does not own state (render branches, top-level helpers)
out first. See units U1–U10.

### F2. The 30-day commit history cannot be measured in this checkout

Evidence:

```
$ git rev-parse --is-shallow-repository
true
$ git log --since=30.days --oneline -- app/src/main/java/nl/atlas/gallery/MainActivity.kt | wc -l
1
$ git log -1 --format='%h %s'
ee9203a APP-SIZE (#2025): shrink AtlasApp() from 65,290 to 49,708 bytes, add size guard (#2035)
```

This seat has only one commit, so step 2 of the unit (commits per responsibility)
**cannot be answered from history here**. As a stand-in, I counted the issue tags
(`#NNN`/`#NNNN`) written in comments in each region. Tags of #1500 and above are recent
work. Each tag marks a change someone made there. This is a proxy, not a commit count.

| Region (lines) | Lines | All tags | Tags ≥ #1500 |
|---|---:|---:|---:|
| Imports 1–324 | 324 | 1 | 0 |
| Top-level helpers and dialogs 325–523 | 199 | 10 | 1 |
| `PerfA1FrameProbe` 524–754 | 231 | 0 | 0 |
| `class MainActivity` 755–910 | 156 | 2 | 1 |
| Grants and async projections 911–1582 | 672 | 11 | 4 |
| Nav hosts 1583–1628 | 46 | 0 | 0 |
| AtlasApp: state declarations 1629–2479 | 851 | **44** | **11** |
| AtlasApp: Declutter, People CSV/names, lifecycle 2480–2879 | 400 | 3 | 1 |
| AtlasApp: Insights, search history, scroll/anchors 2880–3495 | 616 | 10 | 2 |
| AtlasApp: viewer open, batch actions, transfer, folders 3496–4329 | 834 | 8 | 2 |
| AtlasApp: back, first scan, cover, Create, AI edit, swap 4330–4729 | 400 | 1 | 0 |
| AtlasApp: viewer return and Details layer 4730–5012 | 283 | 7 | 5 |
| AtlasApp: `renderViewer` lambda 5013–5356 | 344 | 10 | 4 |
| AtlasApp: album sheets, Collections section 5357–5488 | 132 | 2 | 2 |
| AtlasApp: Scaffold bars and header 5489–5944 | 456 | 19 | **7** |
| AtlasApp: Diagnostics/Insights/Settings/person branch 5945–6152 | 208 | 0 | 0 |
| AtlasApp: Photos tab 6153–6449 | 297 | 4 | 2 |
| AtlasApp: Albums tab sub-routes 6450–6785 | 336 | 5 | 4 |
| AtlasApp: Search tab 6786–6936 | 151 | 4 | 0 |
| AtlasApp: People tab and overlay 6937–7224 | 288 | 13 | 3 |
| Trailing composables 7225–7681 | 457 | 13 | 0 |

Read by proxy only: most edits go to the **state declarations** (1629–2479), the
**Scaffold bars/header** (5489–5944) and the **viewer return/Details/renderViewer**
block (4730–5356). These are probably the merge-queue hot spots (**unverified** until
the history is counted).
Harm: without the real numbers, the order below is a best estimate.
Fix: the first follow-up unit runs
`git log --since=30.days --name-only -p -- app/src/main/java/nl/atlas/gallery/MainActivity.kt`
on a full clone and re-ranks U6–U10 if the hunks disagree with the proxy.

### F3. 40 source-text tests read `MainActivity.kt`, so moving code breaks them

Evidence:

```
$ grep -rl "MainActivity.kt" test | wc -l
40
$ ls test/additive-regressions | wc -l
164
$ grep -n 'node --test' .github/workflows/autodev-ci.yml
48:          node --test "${tests[@]}"
```

For example, `test/additive-regressions/perf-grid-3-1216.mjs:11` does
`read("app/src/main/java/nl/atlas/gallery/MainActivity.kt")` and matches text inside it.
No test reads `AtlasAppRoutes.kt` (`grep -rl AtlasAppRoutes.kt test` → 0).
Some symbols in the text-matching tests: `AtlasSearch` 3 files, `rememberAsync` 3,
`applyAtlasSystemBars`, `necessaryPermissions`, `readGalleryMediaGrant`, `shareBatch`,
`trashBatch`, `transferBatch`, `openDeclutter`, `PeopleScreen`, `MediaPreview`,
`GridTilePreview`, `mediaPreviewRequest`, `gridTileMicroMemoryKey`, `fun AtlasApp`: 1 each.
Harm: an extraction with no behaviour change still turns CI red if a test keeps
matching text in the old file. If someone then deletes the test, the guard it gave is lost.
Fix: each extraction PR lists the `.mjs` files it breaks in its Touches. It changes
only their `read(...)` path, or reads both files, and keeps every assertion.
`tools/design/fav1_preflight.py:543` and `tools/design/l5_delta_1274.py:94,97` cite
`MainActivity.kt:<line>` only inside prose strings. Those line numbers are already
stale, but nothing breaks, so they can stay.

### F4. The size guard measures only the `AtlasApp` method, not the lambdas that hold the render tree

Evidence: `app/src/test/java/nl/atlas/gallery/AtlasAppSizeGuardTest.kt:18` reads
`codeLength("nl/atlas/gallery/MainActivityKt.class", "AtlasApp")` and fails above
`GUARD_BYTES = 58_000` (line 71). `MainActivity.kt:5482–5489` opens
`Box { if (...) { CompositionLocalProvider(...) { Box { CompositionLocalProvider(...) { Box { Scaffold(`.
The whole tab tree, 5489–7204 (about 1,700 lines), sits inside the
`CompositionLocalProvider` and `Scaffold` content lambdas.
`renderViewer` (5013) is also a `val ...: @Composable () -> Unit` lambda.
Kotlin compiles non-inline lambda bodies into their own methods. `Box` is inline;
`CompositionLocalProvider` and `Scaffold` take non-inline composable lambdas. So that
code is not counted in the 49,708 bytes. Each of those lambda methods has its own
65,535-byte limit, and no test watches it (**unverified**: from how Kotlin and Compose
compile, not measured with `javap`).
Harm: a large addition to a tab could hit "Method too large" in a lambda with no early
warning, the same build break #2035 fixed for `AtlasApp`.
Fix: moving tab bodies into named composables (U6–U10) removes the risk structurally.
If that is deferred, a small change to the existing guard, to also report the largest
`Code` attribute in `MainActivityKt*.class`, would catch it early. Cost: about 20 lines in
one test, no new gate. Not proposed as a unit unless U6–U10 stall.

### F5. About 1,600 lines outside `AtlasApp` can move with no risk to behaviour

Evidence (top-level declarations, from `grep -nE '^(private |internal )?(fun|class|object|...)'`):

- 524–754 `internal class PerfA1FrameProbe`: 231 lines, no tag, 0 `.mjs` mentions of the name
- 953–1582 `rememberAsync*` projections and their snapshot classes: about 630 lines
- 7225–7681 `AlbumStrip`, `PeopleAlbumContent`, `GalleryGrid`, `MediaPreview`,
  `GridTilePreview`, `mediaPreviewRequest`, `PeopleScreen`, `ActivityScreen`: 457 lines
- 367–523 People CSV dialog, Lapis dialog chrome, system bars: about 155 lines
- 911–952 grant/permission helpers: 42 lines

None of these read `AtlasApp` state. They are top-level declarations in the same
package, so callers in the other 135 files in the package keep compiling unchanged.
`MediaPreview` is used by 21 other main files and `readGalleryMediaGrant` by 10; same
package, so no import changes there (**unverified** for files in sub-packages that
might import `nl.atlas.gallery.MediaPreview` explicitly; an import stays valid after a
same-package move anyway).
Harm of leaving them: about 21% of the file's lines raise the chance of a conflict but
carry no hot state.
Honest limit: these moves shrink the **file**, not the `AtlasApp` **method**, because
they are already separate JVM methods. They remove 0 bytes of 64 KB risk.

---

## What lives in MainActivity.kt (step 1)

| Lines | Size | Responsibility | Main dependencies (read in imports/usages) |
|---|---:|---|---|
| 1–324 | 324 | package + 316 imports | — |
| 325–366 | 42 | Colours `DeepBg`/`Surface`/`Mint`, `visualSearchSource`, `LocalGalleryPublicationEpoch`, `collectAsIdentityState` | `LocalGalleryPublicationEpoch` used by 8 main files; `DeepBg` by 1 |
| 367–454 | 88 | People CSV import/link approval dialog | People CSV store (3 unit tests use `PeopleCsvApprovalDialog`) |
| 455–499 | 45 | `LapisDialogShape/Body/Action` dialog chrome | used only in this file |
| 500–523 | 24 | `applyAtlasSystemBars`, `isNightMode` | 6 unit tests |
| 524–754 | 231 | `PerfA1FrameProbe`: frame metrics for the perf workflow | `MainActivity` (`onDestroy` closes it, line 783–786) |
| 755–910 | 156 | `class MainActivity`: `onCreate`, `onStart/Stop/Destroy`, `onNewIntent` (844), `onSaveInstanceState` (860), external entry/pick session | Manifest `android:name=".MainActivity"` (AndroidManifest.xml:29) |
| 911–952 | 42 | `opensExternalViewer`, `necessaryPermissions`, `readGalleryMediaGrant` | `readGalleryMediaGrant` in 10 main files |
| 953–1582 | 630 | Off-main async projections: sorted catalogue, selection rebase, hidden filter, album catalogue/selection, person album, People covers, search, faceted search, insights, search choices, album cards/cover page | `featurealbums`, search, People host |
| 1583–1628 | 46 | `NavStackHost`, `NavRosterReset`, `NavSessionRelease` | `NavPageState.kt` |
| 1629–7224 | 5,596 | `AtlasApp` (below) | almost every feature package |
| 7225–7681 | 457 | Grid/preview/People/Diagnostics composables | `MediaPreview` in 21 main files |

Inside `AtlasApp`:

| Lines | Responsibility |
|---|---|
| 1629–1749 | Grant/publication collection, Hidden set, the one filtered catalogue, micro-thumbnail fill |
| 1750–2479 | All route/state declarations: nav stack (`NavStackHost` 1757), Settings/Insights/status back handlers (1772–1781), album sort/order/hidden albums, cover session, scroll states, selection mirror, search, Stories, Photo DNA, People/discovery host, face search and find similar (2275–2340), viewer route, AIE/Swap routes, Create, usage dwell (2411–2479) |
| 2480–2879 | Declutter open/close (2542–2620), People names backup / CSV via SAF (2683–2860), lifecycle observers (2822, 2861) |
| 2880–3495 | Insights pass, search history (2947), search scope, grid scroll observer (3069), selection reset (3122), shortcuts (3222–3283), viewer-return anchors (3285–3460), per-order scroll reset |
| 3496–3612 | `openViewer`/`closeViewer`/`reconcileHiddenViewer`, AI edit and Swap openers |
| 3613–4329 | Batch selection actions: share, Trash, favourite, hide, copy/move with location consent dialogs (3684–3848), Photo DNA trash, folder create/rename routes (4262–4320) |
| 4330–4729 | Insights rows, the general `PageBackHandler` (4379), first-scan route (4419), cover chooser hand-off, Create (4566), AI edit (4618), Swap person (4659) routes |
| 4730–5012 | Viewer return preparation, Details layers (`DetailsLayerPage` 4876) |
| 5013–5356 | `renderViewer` lambda |
| 5357–5488 | Album sheets (add, new, rename, picker), Collections section switch |
| 5489–5944 | `Scaffold`: snackbar host, selection bottom bar, nav pill, top bars/header |
| 5945–6152 | Diagnostics, Insights, Settings, person-filter branches |
| 6153–6449 | Photos tab (with PerfA1 draw witness) |
| 6450–6785 | Albums tab: Hidden, hide albums, Stories, Photo DNA, Collections landing, albums home |
| 6786–6936 | Search tab (`AtlasSearch`) |
| 6937–7200 | People tab |
| 7201–7224 | Search-history snackbar, `renderViewer()`, the input freeze during viewer close |

`AtlasAppRoutes.kt` (128 lines) already holds the cover chooser route that #2035 moved
out. It is the model for U6–U10.

---

## What must stay in MainActivity.kt / AtlasApp, and why (step 4)

1. **`class MainActivity`** (755–910). The manifest names it (AndroidManifest.xml:29), and
   `onSaveInstanceState`/`onNewIntent` define what survives recreation. Moving it changes
   nothing useful.
2. **The state declarations (1629–2479) stay in `AtlasApp`.** #2035 explicitly kept
   "state owners where they were". The comments there are invariants (for example 1634–1636
   collect source list and grant epoch together; 2013 "never written to a Bundle").
   Moving a `rememberSaveable` into another composable changes its position-based saved
   key, so a state restore across that app update would drop it once (**unverified**:
   Compose behaviour, not tested here). Grouping state into holder classes may be worth it
   later, but it is a behaviour-sensitive refactor, not a split.
3. **`BackHandler` registration order.** The comment at 4376 says the later general handler
   takes precedence over the earlier ones. Back handlers stay in `AtlasApp`, in their
   current order. Extracted bodies take `onBack` callbacks and register no new handlers.
4. **`openViewer`/`closeViewer`/viewer-return anchors (3285–3612, 4730–5012)** read and
   write about a dozen state vars and the return fence. Leave them until a full-history
   count (F2) shows they are a real hot spot.
5. **The render root (5482–5488, 7201–7224)**: the input-freeze overlay and the
   `CompositionLocalProvider`s must wrap whatever the extracted tabs become.

## Where the code is fine

- The invariants are written down next to the code (for example 1665–1672, 1697–1700,
  2111–2117). An extraction can carry them along verbatim.
- The size guard exists and works for `AtlasApp` itself (F4 is about its blind spot only).
- Top-level helpers are already `internal`, small, and many have Kotlin unit tests
  (`applyAtlasSystemBars` 6, `readGalleryMediaGrant` 7, `LocalGalleryPublicationEpoch` 11 test files).
- #2035's local-function pattern (`@Composable fun NewFolderRoute()` at 4262, etc.) is
  a sound, low-risk way to keep bytes out of `AtlasApp` without moving state.

---

## Proposed extractions (step 3)

Rules for every unit: no behaviour change. Move the code verbatim and carry the comments.
`private` becomes `internal` only where the new file needs it. Each PR updates the `.mjs`
files it breaks by changing only the path they read (F3). Proof for all: the full
`node --test test/additive-regressions/*.mjs` suite and the Gradle unit tests pass on the
exact head, and `AtlasAppSizeGuardTest` passes.

Order: U1–U5 first. They touch only top-level code at the edges of the file, conflict
least with open feature work (the proxy tags in those regions are 0–4 recent), and remove 0
bytes of `AtlasApp` method risk. U6–U10 then move render branches out of the unguarded
Scaffold lambda, coldest first (Search and Settings have 0 recent tags), and leave the
Photos tab for last because it carries the PerfA1 draw witness.
All units touch `MainActivity.kt`, so they must merge **one after another**, not in parallel.

| # | Title | Lines moved (now) | New file(s) | Tests covering it today | JVM 64 KB risk removed |
|---|---|---|---|---|---|
| U1 | Move `PerfA1FrameProbe` | 524–754 | `PerfA1FrameProbe.kt` | perf workflow `perf-a1-scale.yml` (**unverified** which symbols it exercises); 0 `.mjs` name mentions | none (separate class already) |
| U2 | Move dialog chrome + People CSV dialog + system bars | 367–523 | `LapisDialog.kt`, `PeopleCsvApprovalDialog.kt`, `AtlasSystemBars.kt` | 3 Kotlin tests (CSV dialog), 6 (system bars), 1 `.mjs` (`applyAtlasSystemBars`) | none |
| U3 | Move grant/permission helpers | 911–952 | `GalleryGrants.kt` | 7 Kotlin tests, 1 `.mjs` each for `necessaryPermissions`, `readGalleryMediaGrant` | none |
| U4 | Move async projections | 953–1582 | `AtlasAsyncProjections.kt` | Kotlin tests for `rememberAsyncSortedCatalog`, `rememberAsyncGallerySearch`, `matchesAlbumRoute`, `SelectionRepublicationSeam`, `HiddenAlbumFilterSnapshot`, `rememberAsyncPersonAlbum` (1–2 each); 3 `.mjs` (`rememberAsync`) | none |
| U5 | Move trailing grid/People/Diagnostics composables | 7225–7681 | `GalleryGridTiles.kt` (`GalleryGrid`, `MediaPreview`, `GridTilePreview`, probe, `mediaPreviewRequest`, `gridTileMicroMemoryKey`, `FastScrollSharpWaiter`), `LibraryScreens.kt` (`AlbumStrip`, `PeopleAlbumContent`, `PeopleScreen`, `ActivityScreen`) | `MediaPreview` 4 Kotlin tests; 1 `.mjs` each for `MediaPreview`, `GridTilePreview`, `mediaPreviewRequest`, `gridTileMicroMemoryKey`, `PeopleScreen` | none |
| U6 | Search tab body to a named composable | 6786–6936 | `AtlasAppSearchTab.kt` | 3 `.mjs` (`AtlasSearch`); search Kotlin tests (**unverified** which) | about 150 lines out of the unguarded Scaffold lambda (F4) |
| U7 | Diagnostics/Insights/Settings branch to a composable | 5945–6138 | `AtlasAppSettingsRoutes.kt` | settings-back-navigation-79.mjs and others (**unverified** exact set; run suite) | about 190 lines out of the Scaffold lambda |
| U8 | Albums tab sub-routes to a composable | 6450–6785 | `AtlasAppAlbumsTab.kt` | hide-1-hidden-items-585.mjs, design-9-album-polish-143.mjs, brand-l5-recent-members-658.mjs (**unverified** which assertions hit this range) | about 335 lines out of the Scaffold lambda |
| U9 | People tab to a composable | 6937–7200 | `AtlasAppPeopleTab.kt` | people-pending-75.mjs, person-page-feedback-1649.mjs (**unverified** range) | about 265 lines out of the Scaffold lambda |
| U10 | Photos tab to a composable | 6153–6449 | `AtlasAppPhotosTab.kt` | perf-grid-3-1216.mjs, brand-l8-day-rows-661.mjs; PerfA1 workflow | about 300 lines out of the Scaffold lambda |

Each of U6–U10 passes the state it reads as parameters and its writes as callbacks,
the same way `AtlasAppRoutes.kt` does for the cover chooser. Each must not add
`remember`/`rememberSaveable` or `BackHandler` calls in the new file (see "must stay" 2–3).
A long parameter list is a design signal, not a stopping rule. Evaluate actual coupling,
state ownership and behavior preservation when choosing explicit parameters or a cohesive
state holder; keep lifecycle and callback semantics unchanged.

Not proposed (and why):

- Batch selection actions (3613–4329) to a class: they are local functions, so they are
  already separate JVM methods. They use 11 activity-result launchers registered in
  `AtlasApp`, so moving them gains readability only and risks launcher wiring. Revisit after F2.
- `renderViewer` (5013–5356): it is already a lambda, outside the guarded method. It sits in
  a proxy hot spot (4 recent tags) and is coupled to viewer-return state. Revisit after F2.
- A new guard for lambda size: only if U6–U10 stall (F4 gives the harm and cost).

---

## Proposed units

All paths are under `app/src/main/java/nl/atlas/gallery/` unless shown in full.
`MainActivity.kt` is in every Touches, so each unit depends on the one before it
(serial merge).

| Unit | Title | Exact Touches | Size | Proof it is done | Depends on |
|---|---|---|---|---|---|
| U0 | Count 30-day commits per region on a full clone (report) | `docs/audits/2026-12-mainactivity-churn.md` | S | report shows `git log --since=30.days` hunks mapped to the regions above; confirms or re-ranks U6–U10 | none |
| U1 | Extract `PerfA1FrameProbe` | `MainActivity.kt`, `PerfA1FrameProbe.kt` | S | `.mjs` suite + Gradle unit tests green; `grep -c 'class PerfA1FrameProbe' MainActivity.kt` = 0 | none |
| U2 | Extract dialogs and system bars | `MainActivity.kt`, `LapisDialog.kt`, `PeopleCsvApprovalDialog.kt`, `AtlasSystemBars.kt`, `test/additive-regressions/*.mjs` (only those reading these symbols) | S | same suites green; moved symbols are absent from `MainActivity.kt` | U1 |
| U3 | Extract grant/permission helpers | `MainActivity.kt`, `GalleryGrants.kt`, `test/additive-regressions/*.mjs` (only those matching `necessaryPermissions`/`readGalleryMediaGrant`) | S | same | U2 |
| U4 | Extract async projections | `MainActivity.kt`, `AtlasAsyncProjections.kt`, `test/additive-regressions/*.mjs` (only those matching `rememberAsync`) | M | same; `MainActivity.kt` shrinks by about 630 lines | U3 |
| U5 | Extract trailing composables | `MainActivity.kt`, `GalleryGridTiles.kt`, `LibraryScreens.kt`, `test/additive-regressions/*.mjs` (only those matching moved symbols) | M | same; about 457 lines removed | U4 |
| U6 | Search tab composable | `MainActivity.kt`, `AtlasAppSearchTab.kt`, `test/additive-regressions/*.mjs` (only `AtlasSearch` readers) | M | suites + `AtlasAppSizeGuardTest` green; emulator screenshot of the Search tab unchanged (**unverified** that the emulator workflow covers Search) | U5, U0 |
| U7 | Settings/Insights/Diagnostics composable | `MainActivity.kt`, `AtlasAppSettingsRoutes.kt`, `test/additive-regressions/*.mjs` (affected only) | M | same; Back from Insights to Settings to Photos unchanged | U6 |
| U8 | Albums tab composable | `MainActivity.kt`, `AtlasAppAlbumsTab.kt`, `test/additive-regressions/*.mjs` (affected only) | L | same; Hidden, Stories, Photo DNA and Collections open and Back unchanged | U7 |
| U9 | People tab composable | `MainActivity.kt`, `AtlasAppPeopleTab.kt`, `test/additive-regressions/*.mjs` (affected only) | L | same; People review and person album open unchanged | U8 |
| U10 | Photos tab composable | `MainActivity.kt`, `AtlasAppPhotosTab.kt`, `test/additive-regressions/*.mjs` (affected only) | L | same, plus `perf-a1-scale.yml` result within its existing bounds | U9 |

Expected end state after U1–U10 (arithmetic from the line ranges above, not measured):
`MainActivity.kt` drops from 7,681 to about 4,300 lines. `AtlasApp` keeps its state,
effects, back handlers and viewer flow, and its render tree becomes about 15 calls to
named composables.
