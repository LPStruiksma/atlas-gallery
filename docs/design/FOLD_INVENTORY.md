# ONE-14 · loose overlay inventory

**Source snapshot:** `878a1765302ce2754836e6498576a4223b7edecf` (2026-12-10). This is a design census only: it changes no runtime behaviour. Verdicts preserve every trigger, result and current entry point until the named follow-up lands and verifies its replacement.

## Reproduction and coverage

Run from the repository root:

```sh
git grep -nE 'AlertDialog[[:space:]]*\(|ModalBottomSheet[[:space:]]*\(|DropdownMenu[[:space:]]*\(|Popup[[:space:]]*\(|Toast\.makeText|SnackbarHost[[:space:]]*\(|(^|[^[:alpha:]])Dialog[[:space:]]*\(' 878a1765302ce2754836e6498576a4223b7edecf -- app/src/main
```

The author then opened every matching Kotlin file, read the enclosing composable/callback and its state setter, excluded imports/comments, and separately searched the wrapper names listed below to find their invocations. `Popup(` has no live invocation. The result is **82 primitive occurrences**: 24 `AlertDialog`, 7 `Dialog`, 9 `ModalBottomSheet`, 9 `DropdownMenu`, 30 `Toast.makeText`, and 3 `SnackbarHost`. The qualified snackbar calls are included. Definitions and wrapper invocations are deliberately separated; counts are occurrences, not files.

Verdicts use **keep** for an overlay whose modality matches the job, **fold** for content that belongs in its owning page or shared message host, and **merge** for a sound overlay that should use an existing shared component. “Fold” never authorises removal before the replacement entry is present.

## Primitive occurrences: dialogs

| Source | Screen and trigger | Purpose | Verdict and rationale |
|---|---|---|---|
| `MainActivity.kt:361` | People CSV import; choosing link/replace | Warn that saved assignments will be replaced | **Keep**, destructive and not Android-covered; **merge** into `AtlasConfirm` in ONE-2. |
| `MainActivity.kt:2296` | Settings → People names → Export | Explain export/privacy before file picker | **Fold** into the export page/row supporting copy; the system picker remains the action. **ONE-4:** both rows are on the page "Back up names". |
| `MainActivity.kt:2312` | Settings → People names; after choosing import file | Show counts/checksum and confirm replacement | **Keep/merge** into shared confirm; irreversible local replacement needs consent. |
| `PeopleNumbersDialog.kt:53` | Settings → People numbers | Display diagnostic counters | **Fold** into Help and diagnostics (ONE-4), as a page section rather than an alert. **Done in ONE-4:** `PeopleNumbersPage.kt`, all counters and Copy. |
| `PhotoDetailsDialog.kt:22` | Settings visual-index diagnostics → photo detail | Display URI/index metadata | **Fold** into the Help and diagnostics detail page (ONE-4). **Done in ONE-4:** `PhotoDetailsPage.kt`, "Missing photo details". |
| `PersonPageScreen.kt:420` | Person More → Remove person | Confirm removal while photos stay | **Keep/merge** into shared confirm; irreversible identity metadata change. |
| `PersonPageScreen.kt:518` | Person More → Change name, after entering a conflicting name | Choose merge versus rename | **Keep** as an explicit conflict decision; restyle through ONE-2 without losing either result. Done by ONE-14A #1898: a page over the person page with both people side by side, and Merge, Rename and keep both, and Cancel. Same person? keeps its dialog for this question. |
| `PhotoPeopleRow.kt:239` | Viewer details → person chip → remove | Confirm removing this face assignment | **Keep/merge** into shared confirm because the local identity edit is not system-covered. |
| `DeclutterScreen.kt:211` | Keep/delete review → Start again | Confirm clearing kept decisions | **Keep/merge** into shared confirm; it discards review state. **Done ONE-14C #1900:** `DeclutterResetDialog` now renders `AtlasConfirm`. |
| `DeclutterScreen.kt:371` | Leave review/search while choices are pending | Confirm discarding pending choices | **Keep/merge** into shared confirm; it prevents accidental state loss. **Done ONE-14C #1900:** the leave/search question now renders `AtlasConfirm`, still only with pending choices. |
| `featurealbums/AlbumPickerScreen.kt:145` | Add-to-album picker; tap existing membership conflict | Explain/confirm replacement outcome | **Keep** until ORG-2; integrate the conflict inline in the picker if both choices stay visible. The name of a new folder moved to the shared name sheet with #793. |
| `featureaiedit/ui/AiEditScreen.kt:268` | AI Edit back/close with changes | Confirm discarding edit | **Keep/merge** into shared confirm; canonical irreversible-edit exception. Done by #795 (`AtlasConfirm`). |
| `featureaiedit/ui/AiEditScreen.kt:569` | AI Edit → History | Show prompt history | **Fold** into an AI Edit secondary page; history is browseable content, not a question. Done by #1910. |
| `featureaiedit/ui/AiEditScreen.kt:593` | AI Edit → Suggestions | Show prompt suggestions | **Fold** into the editing page as a suggestion rail/sheet. Done by #1910. |
| `featureaiedit/ui/AiEditScreen.kt:612` | AI Edit → Recent | Show recent prompts | **Fold** with History into the same secondary page. Done by #1910. |
| `featureaiedit/ui/AiEditScreen.kt:638` | History → Clear | Confirm clearing prompt history | **Keep/merge** into shared confirm because clearing is irreversible. Done by #1910. |
| `featureaiedit/ui/AiEditScreen.kt:877` | AI Edit result/error notice | Explain provider/result state | **Fold** into the result canvas or shared message host, preserving retry/close. Done by #795: words on the canvas, the actions in the bar. |
| `featureaiedit/settings/AiEditSettingsPanel.kt:300` | AI Edit settings → explanation/info row | Explain a setting | **Fold** into the setting page supporting text or Help and diagnostics. Done by #795: the page "What is sent". |
| `featureaiedit/settings/AiEditSettingsPanel.kt:928` | AI Edit service row → delete/reset | Confirm service-data removal | **Keep/merge** into shared confirm; destructive configuration change. Done by #795 (`AtlasConfirm`). |
| `featureidentity/ui/ReferencePhotosSheet.kt:135` | Swap person → photos used → Forget | Confirm forgetting references | **Keep/merge** into shared confirm; saved photos remain but learned references change. Done by #796. |
| `featureidentity/ui/SwapPersonFlow.kt:330` | Close swap flow with generated versions | Confirm discarding versions | **Keep/merge** into shared confirm. Done by #796. |
| `featureidentity/ui/TargetPickerScreen.kt:142` | Pick a face that is too small | Warn that output may be soft; Try anyway | **Keep** as a risk choice, but use the shared decision shape. Done by #796: a message on the photo, as the other messages of the flow. |
| `featurepeopleui/UnknownFacesReviewScreen.kt:384` | Unknown group → See all faces | Browse all members | **Fold** into an expanded group/page; this is content, not confirmation. Done by #1960. |
| `featurepeopleui/UnknownFacesReviewScreen.kt:651` | Unknown group → named destination | Confirm adding group to person | **Keep/merge** until identity assignment has undo; preserve preview comparison. |

## Primitive occurrences: full-screen/custom dialogs and sheets

| Source | Screen and trigger | Purpose | Verdict and rationale |
|---|---|---|---|
| `AtlasSettingsScreen.kt:413` | Settings → What's new | Full-screen release notes | **Fold** into an ordinary Settings sub-page (ONE-4); it already behaves like one. **Done in ONE-4:** an ordinary page; the installed version is marked in words. |
| `MainActivity.kt:4990` | Settings → Visual search index | Card dialog with the index switch, progress, counts and Delete visual index (`VisualSearchIndexPanel`, `PeopleDiscoveryHost.kt:3096`); the first inventory pass called it full-screen, corrected in the ONE-14 takeover | **Fold** into Help and diagnostics (ONE-4), retaining every control. **Done in ONE-4:** the switch, its counts and Delete are rows of "People and search" (the amended #1213 puts them there, not under Help); the panel is gone. |
| `PersonFaceCoverChooser.kt:56` | Person → change cover photo | Full-screen chooser task | **Keep** as a task surface; migrate to page navigation in ONE-10 so Back works normally. The Cover photo page is done by #2009; it is still a window of its own. |
| `PersonPageScreen.kt:472` | Person → edit name | Focused rename surface | **Fold** into an anchored/inline edit on the person headline, preserving conflict handling. Done by ONE-14A #1898: the headline itself is the name field, with the face and the same suggestions; what is typed stays when the phone turns. Same person? keeps its naming dialog. |
| `SamePersonQueueScreen.kt:203` | People → Same person? → pair | Full-screen comparison | **Keep** as a focused task; present as a navigated page in ONE-6. Done by ONE-14A #1898: a page on the back stack with a back arrow, kept when the phone turns; "Group changed" and "Saving name…" are page content. |
| `featureaiedit/settings/AiEditSettingsPanel.kt:148` | AI Edit → Settings | Full-screen settings | **Fold** into an ordinary Settings page, preserving nested service controls. Done by #1910. |
| `featuredesign/AtlasConfirm.kt:23` | Reusable definition | Shared irreversible-action confirmation | **Keep**; this is the ONE-2 destination for eligible confirmations. |
| `DeclutterScreen.kt:121` | Re-enter Keep/delete review | Resume, start again, or leave | **Fold** choices into the review landing state; preserve all three routes. **Done ONE-14C #1900:** the `ModalBottomSheet` is replaced by the `atlas-declutter-resume-landing` page (Resume, Start again, Not now). |
| `PhotosHeader.kt:90` | Pictures header → sort (legacy overload) | Pick sort and direction | **Fold** into anchored headline order control via #1797; retain old overload for callers/tests until migrated. |
| `PhotosHeader.kt:173` | Pictures header → sort | Pick sort/direction/extras | **Fold** into #1797 order line; non-sort extras move to shared View. |
| `featurepeopleui/PeopleHomeScreen.kt:297` | People headline → sort | Pick people ordering | **Fold** into #1797 anchored order line. |
| `featurealbums/AtlasAlbumsScreen.kt:328` | Albums → sort | Pick album ordering | **Fold** into #1797 anchored order line. |
| `featurecollections/AlbumsUi.kt:195` | Album action → rename | Edit album name | **Fold** into album headline editing (ONE-10), keeping save/cancel. |
| `featurecollections/AlbumsUi.kt:344` | Album action → choose cover | Choose an album cover | **Keep** as a chooser; merge with the visible album-actions work in ONE-10. |
| `featurecreate/CreateScreens.kt:145` | Selection bar → Create | Choose movie/GIF/collage | **Keep**: a sheet is correct for a bounded choice and belongs to QUICK-1's shared actions. |
| `featuredesign/AtlasViewSheet.kt:47` | Reusable definition | Shared view filters/tile size | **Keep**; after #1797, sort is not placed here. |

## Primitive occurrences: menus

| Source | Screen and trigger | Purpose | Verdict and rationale |
|---|---|---|---|
| `GalleryViewer.kt:1166` | Viewer → More | AI Edit and conditional Swap person | **Keep/merge** into ONE-8/QUICK-1 context-aware action set; More stays always present. |
| `featurealbums/AtlasAlbumsScreen.kt:284` | Albums headline order control | Choose album sort key/direction | **Fold** into #1797 anchored order line. |
| `featuredesign/AtlasGalleryDesign.kt:772` | Reusable gallery header More | Render caller-provided actions | **Keep**, but ONE-3 audits callers so it contains actions, never places/Settings. |
| `featureidentity/ui/CandidateStudioScreen.kt:214` | Swap studio → More | Change face/person; open photos used | **Keep**: actions on the current edit, consolidated with QUICK-1 conventions. A sheet with rows since #796. |
| `featureidentity/ui/ReferencePhotosSheet.kt:253` | Choose reference photos → order | Sort candidate photos | **Fold** into #1797 anchored order line inside the chooser. Done by #796. |
| `featureorganization/SamsungSelectionChrome.kt:227` | Selection bar → More | Favourite and transfer overflow actions | **Done by ONE-9 #1226**: a sheet with icon and name, in the order of QUICK-1's single action set. |
| `featuresearch/AtlasSearch.kt:429` | Search icon/field scope affordance | Anchored search-scope/results controls | **Keep**: this is an anchored control, not a destination menu; preserve query on dismiss. |
| `featuresearch/LocalSearchControls.kt:178` | Search → More | Filters and Settings | **Fold** Filters visibly into Search (ONE-11); move Settings only after Collections gear exists (ONE-5). |
| `featureaiedit/ui/AiEditScreen.kt:343` | AI Edit service selector | Choose editing service | **Keep** as an anchored bounded choice; use the common choice styling. #795: the common sheet with one line per service and model. |

## Primitive occurrences: transient messages

Each row is a real callsite, even when adjacent calls share a target.

| Source | Screen/trigger and message purpose | Verdict |
|---|---|---|
| `GalleryViewer.kt:321` | Viewer → save video frame; success/failure text | **Merge** into the one slab snackbar (ONE-2), with retry where available. |
| `GalleryViewer.kt:1337` | Viewer favourite request throws | **Merge** into shared snackbar. |
| `GalleryViewer.kt:1367` | Viewer share handoff unavailable | **Merge** into shared snackbar. |
| `GalleryViewer.kt:1388` | Viewer Android Trash request throws | **Merge** into shared snackbar. |
| `MainActivity.kt:2241` | Declutter system Trash succeeds | **Merge** into shared snackbar. |
| `MainActivity.kt:2244` | Declutter system Trash cancelled | **Merge** into shared snackbar; do not imply a change. |
| `MainActivity.kt:3163` | Photo DNA Trash succeeds | **Merge** into shared snackbar. |
| `MainActivity.kt:3166` | Photo DNA Trash cancelled | **Merge** into shared snackbar. |
| `MainActivity.kt:3177` | Photo DNA catalogue changed before request | **Merge** into shared snackbar with Review again action. |
| `MainActivity.kt:3183` | Photo DNA on pre-Android 11 | **Fold** into disabled-action supporting text; snackbar if invoked through an alternate entry. |
| `MainActivity.kt:3218` | Photo DNA catalogue changes during verification | **Merge** into shared snackbar with Review again. |
| `MainActivity.kt:3224` | Photo DNA verification returns specific failure | **Merge** into shared snackbar; retain exact reason. |
| `MainActivity.kt:3236` | Photo DNA verification throws | **Merge** into shared snackbar. |
| `MainActivity.kt:3712` | Album transfer success | **Merge** into shared snackbar with Undo when the operation supports it. |
| `MainActivity.kt:3718` | Album transfer partial/failure result | **Merge** into shared snackbar, retaining counts/reason. |
| `MainActivity.kt:3747` | Album transfer planning failure | **Merge** into shared snackbar, retaining exact reason. |
| `MainActivity.kt:3764` | Album transfer exception | **Merge** into shared snackbar. |
| `MainActivity.kt:4061` | Edit handoff opens Samsung Gallery without direct edit | **Merge** into shared snackbar. |
| `MainActivity.kt:4064` | Edit handoff opens another editor | **Merge** into shared snackbar. |
| `MainActivity.kt:4067` | No editor can handle photo | **Merge** into shared snackbar with Help if useful. |
| `MainActivity.kt:4922` | Diagnostics copied | **Merge** into Settings snackbar, then the global host in ONE-2. |
| `MainActivity.kt:4944` | Diagnostics share unavailable | **Merge** into same host. |
| `MainActivity.kt:4964` | Speed test copied | **Merge** into same host. |
| `MainActivity.kt:4971` | Crash text copied | **Merge** into same host. |
| `MainActivity.kt:4981` | Crash report share unavailable | **Merge** into same host. |
| `MainActivity.kt:5338` | People data export result/failure fallback | **Merge** into shared snackbar; retain the concrete result. |
| `MainActivity.kt:5360` | People data import result/failure fallback | **Merge** into shared snackbar; retain the concrete result. |
| `MainActivity.kt:5372` | People data operation result/failure fallback | **Merge** into shared snackbar; retain the concrete result. |
| `PhotoDnaHost.kt:1343` | Photo DNA operation outcome reason | **Merge** into shared snackbar without replacing the reason. |
| `ViewerDetailsSheet.kt:158` | Copy detail on Android <33 | **Merge** into viewer/global snackbar; newer Android's system copy UI remains. |
| `AtlasSettingsScreen.kt:403` | Settings usage-log messages | **Keep temporarily; merge** into ONE-2 global host. |
| `featureaiedit/settings/AiEditSettingsPanel.kt:296` | AI Edit settings messages | **Keep temporarily; merge** into ONE-2 global host. |
| `featuresearch/SearchHistoryUi.kt:137` | Recent-search removal/clear messages | **Keep temporarily; merge** into ONE-2 global host while retaining IME clearance. |

## Wrapper definitions and invocations

These do not add primitive counts. They ensure reusable components were not mistaken for a single user entry.

| Wrapper | Invocations and treatment |
|---|---|
| `MediaSortSheet` (`PhotosHeader.kt`) | Legacy adapter at `:244` and active invocation at `:257`; both go to #1797 without deleting compatibility early. |
| `AtlasHeaderOverflow` | Called by `AtlasGalleryHeader` at `featuredesign/AtlasGalleryDesign.kt:747`; ONE-3 must inspect each supplied `overflow` list. |
| `AtlasWhatsNewDialog` | Called at `AtlasSettingsScreen.kt:400`; ONE-4 replaces it with page navigation. **ONE-4:** a page (`AtlasWhatsNewScreen`). |
| `PersonFaceCoverChooser` | Called at `PersonPageRoute.kt:511`; ONE-10 keeps the entry and chooser outcome. |
| `SelectionResultSnackbarHost` | Installed at `MainActivity.kt:4463`; ONE-2 merges its queued selection results into the global host. |
| `CreateSheet` | Called at `MainActivity.kt:4498`; QUICK-1 preserves Create and eligibility rules. |
| `PhotoDetailsDialog` | Called at `MainActivity.kt:4999`; ONE-4 preserves the diagnostic route. **Done.** |
| `SearchHistorySnackbarHost` | Installed at `MainActivity.kt:5944`; ONE-2 preserves keyboard/navigation-bar clearance. |
| `PeopleNumbersDialog` | Routed by its overload at `PeopleNumbersDialog.kt:47`; ONE-4 preserves all counters. **Done.** |
| `PeopleSortSheet` | Called at `PeopleHomeScreen.kt:246`; #1797 preserves all order choices. |

## Cohesive fold proposals and ready-to-file briefs

### A. One message lane — existing ONE-2 / #1183

Replace all 30 Toast calls and the three local hosts with one queued snackbar host above the slab. Preserve exact diagnostic reasons, operation counts, IME clearance and any existing Undo/retry action; deduplicate only identical messages from the same operation. Acceptance: every callsite above has a mapped message, TalkBack announces it once, and no screen-local message line remains.

### B. One confirm language — existing ONE-2

Route irreversible, non-system-covered questions through `AtlasConfirm`; keep conflict/risk dialogs when the user must choose between distinct outcomes. Fold browseable information into pages. Acceptance: no new confirmation, Android consent is never doubled, buttons name the action plus Cancel, and large text scrolls without hiding either action.

### C. Order under the headline — existing SORT-UI #1797

Replace the four sort sheets/menus and the reference chooser sort popup with the quiet anchored order line specified by One Atlas §6. Preserve every key and direction, including compatibility adapters, until all callers migrate. The View sheet continues to own tile size and filters, never sort.

### D. Diagnostics are a place — existing ONE-4 / ready amendment

Move People numbers, visual-index details, AI Edit explanations, What's new, and the existing diagnostics tools into Settings → About → Help and diagnostics. This is ordinary page navigation with a back arrow, editorial headings and rules—not full-screen dialogs. Acceptance: each old Settings row still reaches the same information/control and no diagnostic value is dropped.

### E. Focused identity work is a page — filed as #1898

**Title:** `ONE-14A: turn identity browse dialogs into Editorial task pages`. **Context:** One Atlas §§3,6; Editorial §§1,6; builds on ONE-6/ONE-10. Convert Same person?, cover chooser, See all faces, rename and reference-photo browsing to navigated task pages or inline headline editing. Keep comparison previews, conflict decisions, reference limits, save/cancel and every originating entry. Do not alter identity algorithms. Evidence: light/dark, 100%/200% font, back restoration, and before/after states for See all faces and cover choice.

### F. AI Edit supporting surfaces — filed as #1899

**Title:** `ONE-14B: integrate AI Edit history, suggestions and settings`. **Context:** One Atlas §§3,6; Editorial one-idea-per-screen; QUICK-1. Give History/Recent one secondary page, suggestions a rail or choice sheet, and settings normal navigation. Keep service selection anchored, all history entries, clear confirmation, error reasons and discard protection. Evidence: empty/populated history, provider unavailable, result error, large text, and back restoration.

### G. Review re-entry belongs to the review — filed as #1900

**Title:** `ONE-14C: integrate Keep-or-delete resume and pending-choice states`. **Context:** One Atlas Clean up and §6; Editorial. Put Resume / Start again / Leave in the review landing composition, and use shared confirmation only when abandoning pending choices. Preserve frozen-deck behaviour, counts, search routes and Android Trash consent. Evidence: fresh, resumable, pending-choice and catalogue-changed states.

## Drift since the snapshot (spot-check, ONE-14 takeover)

The reproduction command run on `main` at `e99609703a1a` (2026-12-11) matches 99 lines against 87 at the snapshot (the raw grep also hits wrapper definitions, so 87 is not the 82 occurrences above). Comparing the two result sets line by line, the snapshot rows still stand, except one move and these additions. They are **not yet classified** and belong to the follow-up that touches each owner:

| Source on `main` | What | Provisional verdict |
|---|---|---|
| `ViewerMoreMenu.kt:249` | `Popup(` now replaces `GalleryViewer.kt`'s AI Edit `DropdownMenu` (the `:1166` row): the viewer More menu is a custom popup | **Keep/merge** under ONE-8/QUICK-1, same as the old row |
| `ViewerMoreMenu.kt:362` | `AlertDialog` for a viewer image-action error (OK only, scrolling text) | **Merge** into the shared message host (ONE-2) |
| `featureorganization/MediaLocationDialogs.kt:13, :35, :55` | Three `AlertDialog`s: "Keep photo locations?" (two variants) and "Photo location access" | **Keep/merge** into shared confirm where the question is irreversible; location access is a consent explanation, check against ORG units |
| `featureorganization/HiddenUndoSnackbar.kt` + `MainActivity.kt` | `HiddenUndoSnackbarHost`, a fourth local snackbar host with Undo | **Merge** into the one global host (ONE-2) |
| `MainActivity.kt:1663, 3098, 4876, 6457` | Four more `Toast.makeText` (retry notice, album no longer available, a result message, home-screen shortcut unavailable) | **Merge** into shared snackbar; the last one is gone with #1227: Add to Home screen is only offered where the phone can do it |

Counts for the changed primitives on `main`: 28 `AlertDialog` lines, 10 `DropdownMenu`, 34 `Toast.makeText`, 10 `SnackbarHost` (including wrapper definitions and callers). A rerun of the census on the commit that lands the first fold unit should refresh the tables; none of these additions changes a fold proposal A–G.

## Follow-up units

| Brief | Unit |
|---|---|
| A message lane, B confirm language | ONE-2 [#1210](https://github.com/LPStruiksma/atlas-gallery/issues/1210) |
| C order under the headline | SORT-UI [#1797](https://github.com/LPStruiksma/atlas-gallery/issues/1797) |
| D diagnostics are a place | ONE-4 [#1213](https://github.com/LPStruiksma/atlas-gallery/issues/1213) |
| E focused identity work is a page | ONE-14A [#1898](https://github.com/LPStruiksma/atlas-gallery/issues/1898) |
| F AI Edit supporting surfaces | ONE-14B [#1899](https://github.com/LPStruiksma/atlas-gallery/issues/1899) |
| G review re-entry | ONE-14C [#1900](https://github.com/LPStruiksma/atlas-gallery/issues/1900) |

## Five comparison renders

Ten frames (five before/after pairs), drawn with the #1789 pipeline in [`one14-fold-frames/`](one14-fold-frames/README.md): Atlas Editorial tokens, 1080 × 2340 px sheets, licence-clean stock photos. **Before frames are redrawn from the source strings and shapes in this inventory, not emulator captures; after frames are design proposals, not implemented.** Capturing true emulator frames for each fold stays in the implementing unit (procedure below).

| # | Fold | Before | After | Brief |
|---|---|---|---|---|
| 1 | People → See all faces | [before](one14-fold-frames/frames/01-people-all-faces-before.png) | [after](one14-fold-frames/frames/01-people-all-faces-after.png) | E / #1898 |
| 2 | Settings → Visual search index | [before](one14-fold-frames/frames/02-visual-search-index-before.png) | [after](one14-fold-frames/frames/02-visual-search-index-after.png) | D / #1213 |
| 3 | AI Edit → Recent prompts (with Suggestions) | [before](one14-fold-frames/frames/03-ai-edit-prompts-before.png) | [after](one14-fold-frames/frames/03-ai-edit-prompts-after.png) | F / #1899 |
| 4 | Keep or delete → Resume | [before](one14-fold-frames/frames/04-keep-or-delete-resume-before.png) | [after](one14-fold-frames/frames/04-keep-or-delete-resume-after.png) | G / #1900 |
| 5 | People → sort | [before](one14-fold-frames/frames/05-people-sort-before.png) | [after](one14-fold-frames/frames/05-people-sort-after.png) | C / #1797 |

Real-device capture procedure for each implementing unit: clean emulator with the checked-in synthetic fixture catalogue; `gradle :app:assembleDebug --no-daemon`; install the exact-head APK; light theme, 1080 × 2340, font scale 1.0, animation scale 0; navigate with the trigger named in the table; `adb exec-out screencap -p > <unit>-<before|after>.png`; repeat on the parent and implementation heads with the same fixture, viewport, scroll and selection; record both SHAs beside the images.
