# ATLAS Declutter Studio — first native implementation

Where `docs/design/TIDY1_PREFLIGHT_REV2.md` differs on the Delete step (an ATLAS
confirmation, a halt on changed rows, a choice of group above 200), this page wins
([TIDY-1D, #945](https://github.com/LPStruiksma/atlas-gallery/issues/945)).

## Goal

Review the biggest space consumers inside **one exact physical folder**
without sacrificing the gallery's read-only browsing model.

1. In Native Photos, select a physical folder using the album chips.
2. Choose **Declutter**. ATLAS makes a frozen, size-descending snapshot
   of only that exact `MediaRecord.relativePath` folder; subdirectories
   are not implicitly included. Videos and images are mixed by bytes.
3. Swipe **left** or tap **Set aside** to put the selected file into a
   temporary in-memory review queue. Swipe **right** or tap **Keep** to
   move past it without modifying anything. Undo reverses the last
   choice. The counter shows reviewed count, staged count and approximate
   recoverable space using recorded MediaStore sizes. **Rapid video
   swipes display an existing poster thumbnail; Media3 ExoPlayer starts
   only after the video has remained selected for 180 ms.** A skipped
   video does not need a new player. The settled video remains playable
   with the normal media controls.
4. Open the review list. Remove returns that item to undecided without
   recording a Keep. Back or whole-library navigation with any set-aside
   choices asks “Discard your choices?”; Cancel retains the review.
5. The counted **Delete** submits the first 200 (or fewer) staged rows in
   deterministic review order. ATLAS re-queries the exact submitted MediaStore
   rows on a background thread to check ID, name, physical folder, size,
   nonzero DATE_MODIFIED and not-already-trashed status. A changed grant,
   stale deck, missing/changed row, duplicate or Android 10 cannot launch
   consent. Nothing is deleted during this check. After a changed or missing
   row the choices stay and the page reads *Selected files changed or became
   inaccessible. Start this review again; nothing was trashed.*, whichever
   page the review came from.
6. Android owns the only Trash confirmation (MediaStore.createTrashRequest).
   The counted action is locked from verification through the matching
   terminal result, bound to the original deck identity and grant at submission.
   Cancellation keeps all choices and bytes.
7. On success, consume only that submitted batch, refresh the catalogue and
   retain the rest of the frozen review. Undo skips the already trashed cards,
   not unrelated Keep decisions. The next batch requires another deliberate
   Delete and OS approval. Final success exits and refreshes the catalogue.

## Guards

- No filesystem deletion, permanent `ContentResolver.delete`, raw file
  access, root/Shizuku, new all-files permission or background cleanup.
- No filename/size-based matching for destructive actions: only the exact
  content URI returned by MediaStore can be approved.
- An OS trash request uses 1..200 staged distinct URIs in this MVP. Larger queues remain reviewable in deliberate successive rounds. This is
  a conservative prompt/batch cap, **not** a claim about the Android API.
- Android 10 cannot use `createTrashRequest`; review/keep still work, but
  the counted Delete is disabled and the line above it reads *Moving to Trash
  needs Android 11 or newer. Keep and Skip still work.*
- Reviewer state is **in-memory only**. An Android process restart or
  a confirmed user-directed exit discards pending choices, not photo originals. Forced permission/source invalidation also ends the session.
- The OS may refuse some images due to scoped/partial permissions, or
  items may have been removed since the snapshot. Fail without deleting
  anything directly; the OS remains the authority.
- Preflight is **metadata-based**, not a cryptographic proof that pixels
  are unchanged: Android DATE_MODIFIED has one-second granularity, and
  external applications could conceivably preserve size and timestamp
  while replacing contents. The conservative OS confirmation remains
  necessary, and stronger content-integrity checks require an explicit
  throughput/CPU/privacy budget before ever shipping.
- While verifying a pending batch, the review screen disables swipes,
  changes to the staged queue and confirmation controls. If the user
  exits or switches sessions before a background check finishes, ATLAS
  refuses to launch a stale system Trash prompt.
- "Space potentially recovered" is a *metadata estimate*, not a verified
  post-trash free-space increase; Android may retain Trash items until
  its retention policy clears them.

## Performance and acceptance

Pure JVM synthetic cases cover mixed images/video, duplicate URI rejection,
strict folder scope, safe undo/unmark, and a 150,000-item catalogue. Compose
Android tests cover staging, undo, review, zero immediate actions, cancel, neutral removal and the counted callback without a redundant Atlas modal. The full B1-r3 acceptance also requires real Android consent/cancellation with disposable media and viewed exact-head renders. The B1-r3 instrumentation includes an isolated SystemUI edge-Back test (restores navigation mode), the changed-metadata host error path, empty review, and light/dark normal/200% control geometry. JVM ownership tests exercise loss/narrowing and equal-valued replacement decks; real OS grant revocation kills the app process, so these predicate checks are not a physical revoke journey.

Future physical S24+ acceptance: cold/warm 100-file swiping, video player
lifecycle and thermal/heap checks, temporary grant expiry, non-MediaStore
items, 200-item boundary, native Back behavior, and actual OS Trash
confirmation **only on disposable test media after the owner approves a
signing-safe APK upgrade and backup**.

## Future enhancements

- Review-queue save/restore as a carefully scoped encrypted private draft
  with explicit expiry (not automatic deletion).
- Smart shortlist by estimated recoverable MB vs media quality, burst
  similarity and trustworthy duplicate-family evidence; never auto-delete.
- Non-destructive image comparison and best-of-burst suggestions.
- "Revisit later" queue and batch-aware content prefetch, including
  video decoding and S24+ input-frame trace benchmarks.

## Durable Keep and resume (TIDY-1A, #577)

- **Only Keep persists.** A Keep is saved on the device, per review source,
  keyed by URI, size and modified time. Album review freezes the album's current
  selected order; it no longer forces Largest. Month, Search and Photo DNA use
  the exact source order presented by their existing host.
  Staged Trash choices, Skip, Android requests and confirmations are never
  saved: a staged item returns on the next review.
- **Resume.** Reopening a source with saved Keeps asks *Resume review* /
  *Start again* / *Not now*. Resume reviews only items not kept yet; the line
  *Reviewed n of m* counts Keeps that still match a file in the source. Keeps
  for files that were edited or left the album do not count and trigger nothing.
- **Completed source.** When every item is kept the screen says *All n items
  reviewed* with *Back to album* and *Start this review again*; it never resets
  by itself and never offers a resume with nothing left. Keeping the last photo of an active
  review ends on the same state.
- **Start again** clears that source's Keeps only after a confirmation.
- Undo removes the saved Keep of the item it returns to review. The counted Delete and Android-owned consent retain the MediaStore re-query.
## Source-ordered entry points (TIDY-1B, #942)

- **Pictures month:** the month header in the existing chronological month
  overview opens exactly the media range behind that header, in its displayed
  order. It does not rebuild the month by scanning the whole library.
- **Search:** a Review action appears with active results. The source is the
  current result list; Back returns to the same Search query, scope and facets.
- **Photo DNA:** exact-byte families and near-match pairs offer a Review action.
  Their members are mapped through the current grant-scoped Photo DNA result
  before a deck is opened; no stale or missing record is silently substituted.
- All entry points use the same URI-deduplicating source deck and the existing
  Keep/resume flow. The source key contains a SHA-256 fingerprint of the frozen
  deck's order, membership and each item's size/modified-time revision. A changed
  source snapshot therefore starts a new source progress key; unchanged sources
  resume their own Keeps. Album keys also include the active media filter and sort.
- The resume choices are a bottom sheet (Resume / Start again / Not now); Start
  again still opens the separate confirmation. Skip and staged Trash remain
  transient, and the counted Delete with Android-owned consent is unchanged.

Compare mode and recent-album filing remain outside #942.

## Clear all duplicates (DNA-B1, #1198)

Drawings: `docs/design/DNA_B1_PREFLIGHT`. Only byte-identical groups; similar photos are never offered.

- **Exact copies** leads with what all groups together have to spare and one button. It opens a review
  with one row per group: the kept copy in front, and how many go, stay protected or are left out. An open
  row has every copy: the sphere leaves one out, the name keeps that one. A keeper chosen here counts for
  this review only and never unprotects another copy.
- **Move to Trash** freezes the review (`PhotoDnaBulkPlan`, `PhotoDnaClearManifest`). Nothing joins it later.
- **Before each of Android's questions** (at most 200 files) `checkPhotoDnaClear` compares access and
  library, reads every file of the review that is still there again in full, the kept and left-out ones too,
  reads their MediaStore rows again and runs `DeclutterTrashPreflight`. The first difference ends it. After a
  round the app publishes its library anew, so then the library may only miss what Atlas saw in Trash.
- **After each question** Trash is read back; Android's answer is never taken for the result. A No, a file
  still in Pictures or one whose place is unknown ends it. Nothing is asked again, restored or deleted.
- Leaving the page, a turned phone or a restart ends it. Android's late answer then changes nothing in Atlas.
- Each stop is in logcat under `ATLAS_DNA_CLEAR` with what was compared. Android 10 has no button.

## Compare similar photos and file to folders (TIDY-1C, #944)

- **Compare similar** appears under the deck's Undo / Review staged row when
  the review comes from a Photo DNA group and at least two cards remain. It
  shows the current card and the next one side by side (Add next photo, up to
  four, two columns) or one at a time (**Flip**, Next · n of m). One zoom is
  shared by every pane: pinch, pan and double tap move all of them together,
  Flip keeps it, and **Reset zoom** returns to the whole photos.
- A tap selects a photo (TalkBack: one Select action per pane). Nothing is
  selected until the user taps, even when a suggestion is shown.
- **Keep selected** keeps exactly the selected photos and sets the others
  aside for the user's review (the same reversible stage as a left swipe; the
  counted Delete and Android's own prompt are still required). **Keep both** /
  **Keep all n** keeps every compared photo. Both are applied through the
  deck's normal decisions in deck order, so the source never reshuffles,
  progress counts them and Undo walks back one card at a time. **Back to one
  by one** (or Back) decides nothing.
- **Best-shot suggestion:** shown only from a verified, calibrated quality
  score. ATLAS ships none yet (the conservative keeper's thresholds are
  provisional), so the screen says *No suggestion (quality score not calibrated) · tap the photos you want to
  keep*, with the reason in brackets ("quality score not calibrated"). A calibrated advisor's abstention keeps its exact reason.
- **File to folder** opens a panel under the card: up to four folders (the
  ones most recently filed to, by any Copy or Move, then the folders with the
  newest photos; never the card's own folder), **Move**, **Copy** and **More
  folders** (the existing folder chooser, which can also make a new folder).
  Picking a folder files nothing; Move or Copy does, using the existing folder
  operations. Move asks Android's own write permission. Filing never keeps or
  sets aside the card.
- These are physical folders, so Move and Copy are file actions; adding to an
  Atlas album (which never copies or moves a file) stays a separate action.
- After a Move the deck stays frozen, and the counted Delete's MediaStore
  check looks for that card in its new folder and name; id, size and
  modification time are still compared exactly.
