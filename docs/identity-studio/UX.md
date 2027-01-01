# Swap person studio: screens and states (IDS-8, #477)

Built from [design brief rev 2](https://github.com/LPStruiksma/atlas-gallery/issues/477#issuecomment-6985033497)
(Design: [PASS](https://github.com/LPStruiksma/atlas-gallery/issues/477#issuecomment-6985083237)).
Code: `app/src/main/java/nl/atlas/gallery/featureidentity/ui/`. Entry from the viewer ⋮ and selection
More is IDS-11 (#478), described under [Entry points](#entry-points-ids-11-478) below.

## Flow

⋮ → Swap person → tap a person → [tap a face, only when several] → version 1 is preselected → Save.
4 taps at minimum, 5 counting ⋮.

| Screen | File | Shown when |
| --- | --- | --- |
| S1 Person sheet | `PersonPickerSheet.kt` | Start, and "Change person" |
| S6 One-time setup | `SwapPersonFlow.kt` (`SetupSheet`) | The engine needs an install |
| S2 Target | `TargetPickerScreen.kt` | IDS-7 returns `Ask`, too small, no face; "Change face" |
| S3/S4 Studio | `CandidateStudioScreen.kt` | Versions exist or are being made |
| Compare all | `CompareAllScreen.kt` | Grid icon in the top bar |
| Split | `CandidateStudioScreen.kt` (`SplitCompareScreen`) | Long press on a strip tile |
| S7 Photos used | `ReferencePhotosSheet.kt` | Long press in S1, S4 ⋮, "too few photos" |
| S8 Choose photos | `ReferencePhotosSheet.kt` | "Choose photos" in S1, "+ Add photos" in S7 |

## S4 layout budget (annotated wireframe)

S24+ default: 411 × 891 dp. The canvas is always black; sheets and dialogs follow the system theme.

```
┌──────────────────────────────── 411 dp ───────────────────────────────┐
│ status bar inset                                              32 dp   │
├───────────────────────────────────────────────────────────────────────┤
│ ✕                                    ⊞ Compare   ⋮   Save     56 dp*  │
├───────────────────────────────────────────────────────────────────────┤
│                                                                       │
│        canvas: selected version, full-bleed, swipe ←→ versions        │
│        (position 0 = Original), pinch ≤ 8×, double tap = face,        │
│        long press = Original while held                   ≈ 635 dp*   │
│                                                                       │
│ (Original)  ← 36 dp pill, 48 dp hit area, 12 dp in                    │
├───────────────────────────────────────────────────────────────────────┤
│ [Orig][ v1 ][ v2 ][ v3 ][ v4 ]  ␣  [ v5 ]…[ + ]   72 dp tiles  88 dp  │
├───────────────────────────────────────────────────────────────────────┤
│ (More natural) (Stronger likeness) (Keep expression) (With their hair)│
│ (Glasses) …   — or "Making 4 versions…" while the first batch runs    │
│                                                               56 dp*  │
├───────────────────────────────────────────────────────────────────────┤
│ gesture inset                                                 24 dp   │
└───────────────────────────────────────────────────────────────────────┘
```

| Band | 100% font | 200% font |
| --- | --- | --- |
| Status bar inset | 32 | 32 |
| Top bar | 56 | 64 |
| Canvas (flex) | ≈ 635 | ≈ 603 |
| Strip | 88 | 88 |
| Refine chip row | 56 | 80 |
| Gesture inset | 24 | 24 |

\* grows with font; the canvas absorbs it. Strip tiles are square crops around the target face
(face box × 1.6), the Original tile uses the same crop with an 11 sp caption. Selection: 2 dp accent
border and scale 1.08 (150 ms). A new batch from Change face/person starts after a 12 dp gap
(8 dp spacing + 4 dp start padding).

## How versions are made

- One version at a time on a warm `IdentityCandidateSession` (`more(1)`), so tiles fill in one by one,
  one failure only marks its own tile (↻ retries it), and face and hair versions can alternate.
- **Mixed first batch** (fix 6f): with a head-capable engine (`HEAD` in `supportedModes`) the first
  batch is face, hair, face, hair. Tiles carry no labels; TalkBack says "Version 2 of 4, with their
  hair". With a face-only engine nothing hair-related is shown. The IDS-6 contract has no batch
  concept, so this rule lives in the studio (`SwapPersonMachine.startBatch`); the contract doc can
  point here when IDS-6 is next touched.
- **More**: 2 new versions of the selected person, look and target (face + hair when available).
- **Refine chips** make 2 versions from the selected version and record it as the refine parent for
  save lineage. The contract offers `IdentityPreferences(hair, keepExpression, moreNatural)` only, so:
  "More natural" → `moreNatural = true`; "Stronger likeness" → `keepExpression = false,
  moreNatural = false`; "Keep expression" → `keepExpression = true`; the hair chip switches mode
  ("With their hair" on a face version, "Keep original hair" on a hair version). There is no separate
  likeness weight in the contract; the session's variation policy still varies blend per attempt.
- **Look chips** (fix 6a): one chip per other saved look; each makes 2 versions from that look.
  The first batch uses "Current" (or the only look). S1 shows a stacked-circle badge on people with
  more than one look.

## Rules decided in the build

- **✕** (fix 6d): no version ready → leave at once and cancel. One or more ready and none saved →
  "Discard these versions?" (Discard · Keep editing); making continues while it is open. This dialog
  **deliberately departs from parity rule 3** because versions take real time on the phone. After a
  successful save, ✕ leaves without asking (the person got their copy).
- **Change face / Change person** (fix 6e): existing versions are kept; the new batch is appended and
  the selection jumps to its first version when it is ready. Compare all shows every version.
- **Zoomed swipe**: zoom carries across versions. When zoomed, a horizontal drag pans; dragging on
  72 dp past the picture's edge moves to the next or previous version on release, keeping the zoom
  (viewer `VIEW:V21` hand-off). The strip also changes version. Never a jump mid-pan.
- **Split**: the selected version and the long-pressed tile, stacked in portrait, linked zoom and pan,
  draggable divider, with a small strip of every ready version under it (the two shown have the held sphere).
  Tap a side to pick it; Back or ✕ exits. A long press (or tap) on a third version in that strip
  replaces the side shown longest.
- **S8**: pick 3–12 photos. The first picked photo has nothing to match against, so a multi-face photo
  always asks "Which one is <name>?" ("this person" for a new profile) with "Skip this photo". Later
  photos are matched locally by the host (`SwapPersonHost.matchFace`) and ask only when the margin is
  not clear. The photo source is supplied by the host (IDS-11: recent gallery stills with a detected face).
- **S6**: no percentages; a progress bar and "Downloading…". A failed download says "The download
  stopped. It will pick up where it left off." with Try again. OD-1 (private use, weights downloaded
  after install from their original hosts) is the host's concern; the sheet only states the size.
- **Save** goes through `SwapPersonSaver`; IDS-10's `IdentityEditSave` is the production saver (file
  name `<source-stem>_AI_<n>`, never a person's name). IDS-11 constructs it with the source URI.
- **Look chips after Change person** are the current person's looks, and their versions are always
  that person's, even while an earlier person's version is selected.
- **Rotation and process death**: `SwapPersonViewModel` keeps the machine across rotation. Every
  finished version is copied out of the session folder on the worker thread (`cacheDir/atlas-identity-kept/<flow>`), and a
  small text snapshot (ids, face geometry, kept-file paths, variation) goes into `SavedStateHandle`.
  After process death the versions and the chosen version come back without running the engine;
  More and refine reopen a session on demand.

## States

| State | What the person sees | Next action | Render |
| --- | --- | --- | --- |
| People loading | Sheet with grey circles | — | `s1-loading` |
| People | Recents, then named People by photo count; badge for several looks | Tap · long press | `s1-people` |
| Search with keyboard | Full-height sheet, grid above the keyboard | Type · tap | `s1-search-keyboard` |
| Nobody found | "No people match “zz”", Clear in the field, Choose photos | Clear · Choose photos | `s1-search-nobody` |
| No named People | "No named people yet…" and Choose photos | Choose photos | `s1-no-people` |
| Too few photos | "Add a few more photos of <name>" | Add photos → S7 | `s1-too-few` |
| Setup needed / running / failed | "Get Swap person ready" sheet | Download · Not now · Try again | `s6-setup-*` |
| Several faces | Outlined faces, "Tap the face to change" | Tap a face | `s2-target` |
| No face | "We couldn't find a face in this photo" | Close | `s2-no-face` |
| Face too small | The face outlined, not to be tapped; "This face is small, results may look soft" at the bottom | Try anyway · Cancel | `s2-face-small` |
| Making k/4 | Photo visible, dimmed tiles, the loading arc beside "Making 4 versions…" | Wait · ✕ | `s3-generating-0`, `-2` |
| Studio | Version 1 selected, mixed batch | Swipe · tap · Save | `s4-studio` |
| Look chips | Row scrolled to "Glasses" | Tap a look chip | `s4-look-chip` |
| Hold Original | The original while the pill is held | Release | `s4-hold-original` |
| ⋮ menu | Change face · Change person · Photos used for <name> | Pick | `s4-menu` |
| More/refine running | Loading arc beside the chips, dimmed tiles | Wait | `s4-refine-running` |
| Compare all | Face-crop grid, Original first, linked zoom | Tap to pick · Back | `s4-compare-all` |
| Split | Two versions, divider | Tap a side · Back | `s4-split` |
| ✕ with versions | Discard dialog | Discard · Keep editing | `s4-discard` |
| One version failed | ↻ on its tile | Tap ↻ | `s4-tile-failed` |
| All failed | "Couldn't make versions of this photo" | Try again · Change face | `s4-all-failed` |
| Out of memory | "Your phone needed more memory. Close some apps and try again." | Try again | `s4-out-of-memory` |
| Change person with versions | New batch after a gap | Pick | `s4-appended-batch` |
| Face-only engine | No hair chip, no hair versions | — | `s4-face-only` |
| Saving / saved / failed | Loading arc in Save · "Saved as a copy" (View) · "Couldn't save this copy." | View · Try again | `s5-*` |
| Photos used | Faces with remove ✕, + Add photos, Forget photos for <name> | Remove · add · forget | `s7-photos-used` |
| Forget | "Forget? Your saved photos stay." | Forget · Cancel | `s7-forget` |
| Choose photos | 3-column grid, numbers in the order of choosing, "Choose 3 to 12 photos…" | Next | `s8-choose`, `s8-choose-twelve` |
| Photo search that finds nothing | "No photos match “zz”"; what is chosen stays | Clear · Albums | `s8-search-nothing` |
| Several faces in a reference | "Which one is this person?" | Tap face · Skip this photo · Back to the same search and place | `s8-which-face`, `-from-search` |
| Name with keyboard | Field above the keyboard, chosen faces above it | Done | `s8-name-keyboard` |

Every render exists in light and dark at 100% and 200% font
(`scripts/ui-evidence.d/467-swap-person.txt`, 168 images), all synthetic: drawn cartoon faces,
invented names and `FakeIdentityEditEngine`.

## Motion and access

Sheets 300 ms emphasized decelerate, crossfades 200 ms, a chosen version lifts in 200 ms; all instant under reduced
motion (animator scale 0), where the loading arc rests. Nothing else moves by itself. Touch targets ≥ 48 dp,
including small faces in S2 and S8. TalkBack: "Version 2 of 4, selected", "Original", "Hold to see
original", "Compare all versions", and "Version 3 ready" announced politely.

## Entry points (IDS-11, #478)

Built from [design brief rev 2](https://github.com/LPStruiksma/atlas-gallery/issues/478#issuecomment-7027593393)
(Design: [PASS](https://github.com/LPStruiksma/atlas-gallery/issues/478#issuecomment-7027918111)).

- **Viewer ⋮** (`atlas-viewer-more`, unchanged conditions): "Swap person" (`atlas-viewer-swap-person`) sits
  directly under "AI Edit" in the same menu. No new chrome icon; nothing else moves.
- **Selection More**: with exactly one selected still photo the menu reads Favourite/Unfavourite, AI Edit,
  Swap person (`atlas-selection-swap-person`), Copy to album, Move to album. Choosing it clears the
  selection, as AI Edit does.
- **Eligibility** (`SwapPersonEligibility`, shared by both): AI Edit's MediaStore conditions plus a supported
  static image (JPEG, PNG, WebP, HEIC/HEIF) decided from the provider MIME type and the leading bytes,
  never the file name. GIF, APNG, animated WebP, HEIF sequences, AVIF, video and non-MediaStore items
  never show the row. The row is hidden, not greyed out, until the off-main check says yes. AI Edit's
  own guard is unchanged.
- **Open and return**: `SwapPersonEntry` copies the photo into the app cache (deleted on close), then shows
  the flow full-screen. ✕, Discard, Not now and system Back return to the same viewer photo (or the grid
  for a selection entry). After Save, View opens the copy through the existing pending-focus path
  (`pendingAiSavedUri`), the same one AI Edit uses.
- **Production host** (`AtlasSwapPersonHost`):
  - S1 lists named People persons (People home summary; People stays the authority for names) plus
    manual profiles. A People person gets an identity profile only when chosen.
  - References: a look with fewer than 8 usable references is topped up from that person's People faces
    (confirmed first, one face per photo, skipping existing ones). They show in "Photos used" (S7),
    where the person can remove them. Fewer than 3 usable references shows "Add a few more photos".
  - Target faces come from IDS-7 (`TargetFaceDetection` and `TargetFaceSelector`, 48 px floor).
  - S8 offers recent gallery stills with a detected face. "Which one is ..." is skipped only when People's
    face model gives a clear match (`SwapFaceMatch`: cosine ≥ 0.363 and 0.08 margin).
  - S6 setup reads `IdentityModelStore` state. The download itself is IDS-19 (#619); until it lands, the
    host reports the download as not done instead of faking an install.
  - Save goes through IDS-10 `IdentityEditSave` with the original's MediaStore revision.
- **Evidence**: `SwapPersonEntry*EvidenceTest` renders the declared states in
  `scripts/ui-evidence.d/467-swap-person-entry.txt`.
