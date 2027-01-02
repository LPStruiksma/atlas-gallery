# AUDIT-API-1: MainActivity.kt split plan (report only)

Issue #2040 · Date 2026-12-14 · Base commit `ee9203a` (APP-SIZE #2035)
Scope: `app/src/main/java/nl/atlas/gallery/MainActivity.kt` and the `AtlasApp`
composable inside it. No code, test or config is changed by this unit.

Anything marked **unverified** was not confirmed by reading a file or running a
command. Everything else cites the file and line, or the command and its output.

---

## The 5 findings that matter most

### F1. `AtlasApp` is 73% of the file, and 92 of 99 non-merge commits touch it (F2)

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

Harm: unrelated route, tab and batch changes can overlap in one function.
The frequency of actual conflicts is **unverified**.
Fix: move the code that does not own state (render branches, top-level helpers)
out first. See units U1–U10.

### F2. 116 commits touched the file in 30 days, including 17 merges

Full history matches Strategy's 116. The original shallow checkout saw only the tip.
The fixed start and audit commit keep later work out of the count.

```sh
git rev-parse --is-shallow-repository
# false
git log --since='2026-11-14T00:29:50Z' --format=%H ee9203aed54e91314396424045f7f75748effd91 -- app/src/main/java/nl/atlas/gallery/MainActivity.kt | sort -u | wc -l
# 116
base=ee9203aed54e91314396424045f7f75748effd91
path=app/src/main/java/nl/atlas/gallery/MainActivity.kt
window() { git log --since='2026-11-14T00:29:50Z' --format=%H "$@" "$base" -- "$path"; }
window --merges | wc -l                 # 17
window --no-merges | wc -l              # 99
window --no-merges -p -U0 | grep -c '^@@ '  # 771
window --no-merges -p -U0
```

I kept the 17 merges in a separate group. A parent diff can repeat branch edits.
Any changes made only during merge resolution are **unverified** and excluded from
the regional counts. For each of the 99 ordinary commits I matched additions and
deletions to the enclosing declaration, callback or tab in that revision and its
parent (`git show "$sha:$path"` and `git show "$sha^:$path"`). The ranges below
locate their counterparts at the audit base. For example, `51ee58bf` edits the
general Back handler at 2221 in its parent, now around 4379 (R).

Count each SHA once per affected row, including imports and both sides of moves.
72 commits touch multiple rows, giving 335 assignments across 99 distinct SHAs.
For grouped regions count the union, e.g. V and W together have 21 commits.

| Key | Responsibility at base | Commits |
|---|---|---:|
| I | Imports 1–324 | 45 |
| H | Top-level helpers and dialogs 325–523 | 3 |
| F | `PerfA1FrameProbe` 524–754 | 2 |
| A | `class MainActivity` 755–910 | 8 |
| G | Grants and permissions 911–952 | 2 |
| J | Async projections 953–1582 | 8 |
| N | Nav hosts 1583–1628 | 1 |
| S | AtlasApp state declarations 1629–2479 | **41** |
| D | Declutter, People CSV/names, lifecycle and nearby state 2480–2879 | 14 |
| E | Insights, search history, scroll/anchors 2880–3495 | 21 |
| O | Viewer and edit openers, close, reconcile 3496–3612 | 9 |
| B | Batch actions, transfer, folders 3613–4329 | 13 |
| R | Back, first scan, cover, Create, AI edit, swap, viewer eligibility 4330–4729 | 21 |
| V | Viewer return and Details layer 4730–5012 | 7 |
| W | `renderViewer` and predecessor viewer body 5013–5356 | 21 |
| L | Album sheets, Collections switch and render root 5357–5488 | 9 |
| C | Scaffold bars, header and access prompt 5489–5944 | **32** |
| T | Diagnostics/Insights/Settings 5945–6138 | 11 |
| X | Person filter 6139–6152 | 1 |
| P | Photos 6153–6449 | 14 |
| M | Albums 6450–6785 | 18 |
| Q | Search 6786–6936 | 11 |
| Y | People 6937–7200 | 17 |
| Z | Snackbar, viewer invocation and freeze overlay 7201–7224 | 2 |
| K | Trailing composables 7225–7681 | 4 |

Patch assignments in log order (SHA prefix and row keys). To recount a row,
count pairs containing its key in the second field. Attribution is uncertain
where code moved or disappeared. I assigned the old inline viewer in `cca8a154`
to W and the removed notification strip in `16d98daa` to C. That commit also
moves `selectionResults` from the batch block (B) to shared state near SAF (D).

```text
ee9203ae SBRL          301a5217 SVW           440360d0 VW
930a92a5 VW            44ab85f1 W             22791176 A
b53d4d30 IASR          c5649662 IK            8158d818 VWY
dedc11c7 ISBLCM        a4d794b3 SDEORWCQ      958fc974 SRWCY
65510f4a ICQ           9baf33ad ISPK          20a25da7 C
b0c8f490 HD            9e9041ea IHDC          476e20fb INSDBRWLCMQY
5b0cd9f4 IBC           c8db1700 VW            3896aea4 ISOBRWCMQY
dd4188f8 IASEWM        62052155 ISBC          d33c9882 ISECPY
970fad65 ST            53be8d4c ISDOVW        bdcbca85 IJSMY
c407c658 IY            9b067b15 T             5c11469f DR
1c6df89f ISRC          094c86a3 IJEQ          e50f475a ISDOW
e17ae3cb DRCPMQ        9824aa36 P             5157fefb SY
d2bde20a IDEORVWLZ     7d08d3f7 SM            17157d39 FAP
2d847c60 IJDELCM       c3cca781 ISM           b2dfe8e9 T
164fce0d T             079b970c M             d6106932 R
0a5bbbe4 B             16d98daa DBC           e085bb10 E
cf2a7f54 S             afc68e74 SM            22f99230 IM
80417ceb IRLM          9bfcb2d6 IJSRLCMY      b3b99b26 S
2283434c JSEBM         81e67dd4 W             2573c35a ISP
84aaecc4 IRLCMY        6200440f K             3b2fdfd4 ISWCY
67fdcdea ECP           53d48022 FASP          60d48b2e ECP
676043b5 E             ad2b0a5f SECT          66c94570 R
5025e8b4 IJEB          e2f87f80 IJSERCT       747cfea3 IAG
d485d356 IAG           76afac2b R             684e0fb1 S
15db23da S             086d68d9 EM            6be72552 ISORWC
65129a41 IASEOWCPQY    fb038d2b IST           7ec3a9c6 K
b3b9fed8 Y             6a20bcd2 SE            0a1c4cef ISEBRCPY
cd6ec37a ISELCTQZ      9b13687a IC            b22c6ee7 JSECP
16b0d64c B             4b2f8d89 IQ            8f6418d2 IH
affe77d7 IBC           2d49f6af IQ            80e02bb5 C
5555f0e8 IDEWCXPMQY    7081fae3 ISORWC        61fca190 P
9691b880 ISY           88b9f22d TY            cca8a154 DOW
51ee58bf R             c641c4e5 IDT           46c74c26 T
```

State and Scaffold chrome lead inside `AtlasApp`. The viewer pair ties E and R.
These counts measure churn. Actual merge conflicts and their cost are **unverified**.
Moving state would risk restoration (step 4), so use churn to order the separable
render branches after the top-level moves.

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

- 524–754 `internal class PerfA1FrameProbe`: 231 lines, 2 commits (F2), 0 `.mjs` mentions of the name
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
Leaving these helpers in place keeps about 21% of the file outside the main state
owner. Their regions saw 2–8 commits each (F2).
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
   write about a dozen state vars and the return fence. Keep them together. F2 counts
   9 commits in O and 7 in V. E includes unrelated effects, so its 21 commits
   cannot be attributed to anchors alone.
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

Keep U1–U5 first because they own no `AtlasApp` state and their regions saw fewer
edits than any proposed tab. They remove 0 bytes of method risk.
For the Scaffold lambda, keep U6 Search and U7 Settings first (11 each, excluding
the person filter). Move U9 People (17) just ahead of U8 Albums (18) on churn.
The one-commit difference is a weak tie-breaker. Keep U10 Photos (14) last despite
lower churn because its PerfA1 draw witness warrants a separate final check.
Serialize the moves to avoid overlapping edits to `MainActivity.kt`.

| # | Title | Lines moved (now) | New file(s) | Tests covering it today | JVM 64 KB risk removed |
|---|---|---|---|---|---|
| U1 | Move `PerfA1FrameProbe` | 524–754 | `PerfA1FrameProbe.kt` | perf workflow `perf-a1-scale.yml` (**unverified** which symbols it exercises); 0 `.mjs` name mentions | none (separate class already) |
| U2 | Move dialog chrome + People CSV dialog + system bars | 367–523 | `LapisDialog.kt`, `PeopleCsvApprovalDialog.kt`, `AtlasSystemBars.kt` | 3 Kotlin tests (CSV dialog), 6 (system bars), 1 `.mjs` (`applyAtlasSystemBars`) | none |
| U3 | Move grant/permission helpers | 911–952 | `GalleryGrants.kt` | 7 Kotlin tests, 1 `.mjs` each for `necessaryPermissions`, `readGalleryMediaGrant` | none |
| U4 | Move async projections | 953–1582 | `AtlasAsyncProjections.kt` | Kotlin tests for `rememberAsyncSortedCatalog`, `rememberAsyncGallerySearch`, `matchesAlbumRoute`, `SelectionRepublicationSeam`, `HiddenAlbumFilterSnapshot`, `rememberAsyncPersonAlbum` (1–2 each); 3 `.mjs` (`rememberAsync`) | none |
| U5 | Move trailing grid/People/Diagnostics composables | 7225–7681 | `GalleryGridTiles.kt` (`GalleryGrid`, `MediaPreview`, `GridTilePreview`, probe, `mediaPreviewRequest`, `gridTileMicroMemoryKey`, `FastScrollSharpWaiter`), `LibraryScreens.kt` (`AlbumStrip`, `PeopleAlbumContent`, `PeopleScreen`, `ActivityScreen`) | `MediaPreview` 4 Kotlin tests; 1 `.mjs` each for `MediaPreview`, `GridTilePreview`, `mediaPreviewRequest`, `gridTileMicroMemoryKey`, `PeopleScreen` | none |
| U6 | Search tab body to a named composable | 6786–6936 | `AtlasAppSearchTab.kt` | 3 `.mjs` (`AtlasSearch`); search Kotlin tests (**unverified** which) | about 150 lines out of the unguarded Scaffold lambda (F4) |
| U7 | Diagnostics/Insights/Settings branch to a composable | 5945–6138 | `AtlasAppSettingsRoutes.kt` | settings-back-navigation-79.mjs and others (**unverified** exact set; run suite) | about 190 lines out of the Scaffold lambda |
| U9 | People tab to a composable | 6937–7200 | `AtlasAppPeopleTab.kt` | people-pending-75.mjs, person-page-feedback-1649.mjs (**unverified** range) | about 265 lines out of the Scaffold lambda |
| U8 | Albums tab sub-routes to a composable | 6450–6785 | `AtlasAppAlbumsTab.kt` | hide-1-hidden-items-585.mjs, design-9-album-polish-143.mjs, brand-l5-recent-members-658.mjs (**unverified** which assertions hit this range) | about 335 lines out of the Scaffold lambda |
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
  `AtlasApp`, so moving them gains readability only and risks launcher wiring. F2 counts 13 commits in B.
- `renderViewer` (5013–5356): it is already a lambda, outside the guarded method. Its 21 commits
  (F2) make it a frequent edit, but it remains coupled to viewer-return state.
- A new guard for lambda size: only if U6–U10 stall (F4 gives the harm and cost).

---

## Proposed units

All paths are under `app/src/main/java/nl/atlas/gallery/` unless shown in full.
U0 is complete. U1–U10 all touch `MainActivity.kt` and follow the serial dependencies below.

| Unit | Title | Exact Touches | Size | Proof it is done | Depends on |
|---|---|---|---|---|---|
| U0 | Count 30-day commits per region (completed) | `docs/audits/2026-12-mainactivity-split-plan.md` | S | F2 records 116 commits, patch assignments and revised order | none |
| U1 | Extract `PerfA1FrameProbe` | `MainActivity.kt`, `PerfA1FrameProbe.kt` | S | `.mjs` suite + Gradle unit tests green; `grep -c 'class PerfA1FrameProbe' MainActivity.kt` = 0 | none |
| U2 | Extract dialogs and system bars | `MainActivity.kt`, `LapisDialog.kt`, `PeopleCsvApprovalDialog.kt`, `AtlasSystemBars.kt`, `test/additive-regressions/*.mjs` (only those reading these symbols) | S | same suites green; moved symbols are absent from `MainActivity.kt` | U1 |
| U3 | Extract grant/permission helpers | `MainActivity.kt`, `GalleryGrants.kt`, `test/additive-regressions/*.mjs` (only those matching `necessaryPermissions`/`readGalleryMediaGrant`) | S | same | U2 |
| U4 | Extract async projections | `MainActivity.kt`, `AtlasAsyncProjections.kt`, `test/additive-regressions/*.mjs` (only those matching `rememberAsync`) | M | same; `MainActivity.kt` shrinks by about 630 lines | U3 |
| U5 | Extract trailing composables | `MainActivity.kt`, `GalleryGridTiles.kt`, `LibraryScreens.kt`, `test/additive-regressions/*.mjs` (only those matching moved symbols) | M | same; about 457 lines removed | U4 |
| U6 | Search tab composable | `MainActivity.kt`, `AtlasAppSearchTab.kt`, `test/additive-regressions/*.mjs` (only `AtlasSearch` readers) | M | suites + `AtlasAppSizeGuardTest` green; emulator screenshot of the Search tab unchanged (**unverified** that the emulator workflow covers Search) | U5 |
| U7 | Settings/Insights/Diagnostics composable | `MainActivity.kt`, `AtlasAppSettingsRoutes.kt`, `test/additive-regressions/*.mjs` (affected only) | M | same; Back from Insights to Settings to Photos unchanged | U6 |
| U9 | People tab composable | `MainActivity.kt`, `AtlasAppPeopleTab.kt`, `test/additive-regressions/*.mjs` (affected only) | L | same; People review and person album open unchanged | U7 |
| U8 | Albums tab composable | `MainActivity.kt`, `AtlasAppAlbumsTab.kt`, `test/additive-regressions/*.mjs` (affected only) | L | same; Hidden, Stories, Photo DNA and Collections open and Back unchanged | U9 |
| U10 | Photos tab composable | `MainActivity.kt`, `AtlasAppPhotosTab.kt`, `test/additive-regressions/*.mjs` (affected only) | L | same, plus `perf-a1-scale.yml` result within its existing bounds | U8 |

Expected end state after U1–U10 (arithmetic from the line ranges above, not measured):
`MainActivity.kt` drops from 7,681 to about 4,300 lines. `AtlasApp` keeps its state,
effects, back handlers and viewer flow, and its render tree becomes about 15 calls to
named composables.
