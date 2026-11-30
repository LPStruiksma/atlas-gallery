# DNA-B1 preflight: synthetic bulk exact-duplicate review state frames (#1259, parent #1198)

**Status:** docs-only synthetic design preflight for [atlas-gallery #1259](https://github.com/LPStruiksma/atlas-gallery/issues/1259) (parent [#1198](https://github.com/LPStruiksma/atlas-gallery/issues/1198)).  
**Not this:** app implementation, actual `MediaStore.createTrashRequest` calls, changing app files, real/private media, or a claim that Samsung Gallery's exact layout was observed.  
**Brand & UX baseline:** [Quiet Frame v3 · Lapis Atlas](../QUIET_FRAME.md) and [One Atlas](../ONE_ATLAS.md) on `main`.

---

## 1. Rendered S24+ (1080 × 2340 px) synthetic state frames

All 7 PNG frames below are rendered at **1080 × 2340 px** (`384 × 832 dp` at `2.8125 px/dp`, `deviceScaleFactor = 1`) from [`generate_frames.py`](generate_frames.py) using Google Chrome + Playwright with synthetic geometric vector scenes (no real photos or faces).

| # | State & theme / scale | File | Key elements verified |
| --- | --- | --- | --- |
| 1 | Header action & groups (Light, 100%) | [01-header-light-100.png](01-header-light-100.png) | `Clear all duplicates (248 files, 612 MB)`, Keep/Protected/Selection sphere cues, >200 group split note, 48dp targets, 36dp top / 24dp nav & side insets |
| 2 | Header action & groups (Dark, 100%) | [02-header-dark-100.png](02-header-dark-100.png) | Quiet Frame v3 Dark tokens (`#000000` ground, `#14152A` surface, `#3448E0` fill, `#8C9BFF` title), similar-pairs exclusion note |
| 3 | All-protected / zero eligible (Light, 100%) | [03-all-protected-empty.png](03-all-protected-empty.png) | Disabled bulk CTA, plain explanation why 0 copies are eligible and why >1 copy remains |
| 4 | Review before OS consent (Light, 100%) | [04-review-before-consent-light.png](04-review-before-consent-light.png) | Bottom-anchored shared confirmation pattern in one-hand thumb reach zone, review total (248) vs per-request cap (200), protected-stay note, 48dp+ Cancel / Move to Trash |
| 5 | IO verification & OS consent boundary (Light, 100%) | [05-loading-and-os-boundary.png](05-loading-and-os-boundary.png) | Held sphere climbing arc (`Checking the selected files again…`), disabled controls, explicit **System-Owned Boundary** (not a fake Android dialog) |
| 6 | Round progress, cancels & unknown outcomes (Dark, 100%) | [06-round-progress-and-outcomes.png](06-round-progress-and-outcomes.png) | `Moving 200 of 248 to Trash`, first cancel (0 changed), later cancel/error (`Stopped. 200 moved, 48 remaining`), unknown (`Stopped. 200 moved, 48 unknown`) |
| 7 | Completion & 200% font scale (Light, 200%) | [07-completion-and-200pct-font.png](07-completion-and-200pct-font.png) | `Moved 248 files to Trash`, 200% font scale with zero clipping/overlap and ≥48dp targets preserved |

---

## 2. Reference decision record

```text
Task / device / state:
  Bulk-clear eligible unprotected exact-duplicate copies from Photo DNA on Samsung Galaxy S24+
  (1080 × 2340 px, 384 × 832 dp @ 2.8125 px/dp, 36dp status inset, 24dp gesture nav & side back zones),
  across header/groups, all-protected, review-before-consent, IO verification, system consent boundary,
  multi-round progress, first/later cancel, unknown outcome, completion, light/dark, and 100%/200% font.

Reference A (Atlas main codebase, 2026-11-29, Android Compose):
  app/src/main/java/nl/atlas/gallery/featurecuration/PhotoDnaReviewScreen.kt,
  PhotoDnaHost.kt, CleanupCopy.kt, CurationReviewPlan.kt, docs/design/ONE_ATLAS.md.
  Observed pattern: Photo-first group cards with Keep badge, Protected exclusion
  (favorite, userKept, peopleProtected, protectedFolder), SelectionCheckCircle,
  and IO re-verification before MediaStore.createTrashRequest.
  Unknowns: Exact runtime compose wrapping at 200% font on S24+ (verified in parent emulator proof).

Reference B (Android MediaStore & Material 3 conventions, 2026-11-29, Android 11+ / API 30+):
  MediaStore.createTrashRequest (https://developer.android.com/reference/android/provider/MediaStore)
  and Material 3 bottom-anchored confirmation pattern.
  Observed pattern: OS owns the system Trash consent dialog, wording, and Back/Deny result;
  Atlas must not draw or simulate the OS dialog. Atlas enforces a conservative 200-URI per-request cap
  (per docs/DECLUTTER_STUDIO.md and #1196/#1198).
  Unknowns: Exact OS dialog height/wording varies by One UI / Android version.

Private Samsung reference inspected?
  No in this cloud docs-only seat. Samsung Gallery's exact visual layout is NOT asserted (UNKNOWN).
  Feature parity goal ("clean out duplicates" in one go, keeping one of each + protected items)
  follows #1198 and OWNER_INTENT.md, rendered in Atlas's own Quiet Frame v3 / ONE_ATLAS layout.

Proposed ATLAS pattern (not a source claim):
  1. Single header/top CTA: "Clear all duplicates (N files, X MB)" counting only eligible unprotected
     non-keeper copies across visible, byte-verified exact groups (excluding similar pairs & hidden media).
  2. When N == 0 (all-protected or no eligible copies): show disabled/absent bulk CTA and plain
     explanation ("All duplicates are protected or kept. Nothing eligible to move to Trash.").
  3. Tapping CTA freezes an in-memory manifest and opens a bottom-anchored shared confirmation sheet
     in the S24+ one-hand thumb reach zone:
       - "Clear all duplicates"
       - "Keeps one of each. N files go to Trash (~X MB estimated)."
       - Note if protected copies remain.
       - Explicit distinction: review total (N) vs Android per-request cap (200) and round count.
       - Actions: "Cancel" (or Back) and "Move to Trash" (≥48dp targets).
  4. On "Move to Trash": IO verification runs with held-sphere arc ("Checking the selected files again…")
     and disabled controls, then hands ≤200 verified URIs per round to the System-Owned Boundary
     (MediaStore.createTrashRequest).
  5. Multi-round outcomes:
       - Between rounds: "Moving M of N to Trash" after MediaStore verification.
       - First cancel (before Round 1 consent): "Stopped. Nothing was moved to Trash." (0 changes).
       - Later cancel / verification failure: "Stopped. M moved, R remaining" (verified in MediaStore;
         no silent rollback; earlier moves stay in Trash).
       - Unobservable / partial MediaStore state: "Stopped. M moved, R unknown" (explicitly named,
         not counted as success, no automatic next round).
       - Completion: "Moved N files to Trash".

Deviation and reason:
  Bottom-anchored confirmation sheet instead of a centered alert dialog so primary actions
  ("Cancel" / "Move to Trash") sit inside the S24+ one-hand reach zone while preserving ONE_ATLAS
  shared confirmation semantics.

Primary object + action in one S24+ viewport?
  Yes: Frame 01 shows header CTA + first two duplicate groups with photo thumbnails, Keep/Protected/Sphere
  cues in one 1080 × 2340 viewport; Frame 04 shows confirmation copy + Cancel / Move to Trash together.

Review total vs per-request cap (200):
  Explicitly separated in Frame 01 (burst group note), Frame 04 ("Review total: 248 files · Android
  consent cap: 200 per request (2 rounds)"), and Frame 05 (Round 1 of 2: 200 of 248 URIs).

Empty / loading / error / huge library / one-handed / light-dark:
  All covered in Frames 01–07.

Copy, tap count, scroll count:
  See Tap & Scroll Matrix (Section 4) below; 2 Atlas taps + 1 OS consent tap per ≤200-URI round;
  0 scrolls required to start bulk clear.
```

---

## 3. State matrix

| State | Trigger / condition | Visible copy & signature cues | Actions & Back/Cancel | Verified in frame |
| --- | --- | --- | --- | --- |
| **Populated (Light & Dark)** | `eligibleCount > 0` across byte-verified exact groups | `Clear all duplicates (N files, X MB)`; Keep badge, Protected pill, selection sphere (`2dp` white halo); `estimated bytes, not freed storage` | Tap CTA → freeze manifest & open review; tap caption → change keeper (never unprotects other protected copies); Back → Albums | [01](01-header-light-100.png), [02](02-header-dark-100.png) |
| **All-protected / zero eligible** | `exactGroups.isNotEmpty()` but `eligibleCount == 0` | Disabled CTA (`No eligible duplicates to clear`); `All duplicates are protected or kept…`; `More than one copy remains…` | No bulk Trash launch; Back → Albums; individual inspection still works | [03](03-all-protected-empty.png) |
| **Atlas review before OS consent** | User taps `Clear all duplicates` | `Clear all duplicates`; `Keeps one of each. N files go to Trash (~X MB estimated).`; protected-stay note; `Review total: N · Android consent cap: 200 per request (K rounds)` | `Cancel` or system Back → closes sheet, 0 changes; `Move to Trash` → IO verification | [04](04-review-before-consent-light.png) |
| **Loading / IO verification** | User confirms `Move to Trash` or between rounds | Held sphere climbing arc + `Checking the selected files again…`; selection/review controls disabled | Exit/Back aborts active round binding; never launches stale OS dialog | [05](05-loading-and-os-boundary.png) |
| **System-owned consent boundary** | IO verification passes for ≤200 URIs | **Not drawn by Atlas** — OS owns `MediaStore.createTrashRequest` dialog | OS Back / Deny → bound to active manifest + round ID | [05](05-loading-and-os-boundary.png) |
| **Between rounds** | Round `r` approved & MediaStore verified, `remaining > 0` | `Moving M of N to Trash` | Re-verifies remaining manifest URIs & keeper before Round `r+1` | [06](06-round-progress-and-outcomes.png) |
| **First cancellation** | Back / Cancel in Atlas review or Deny in Round 1 OS consent | `Stopped. Nothing was moved to Trash.` | 0 files changed; safe return to Photo DNA | [06](06-round-progress-and-outcomes.png) |
| **Later cancel / verification failure** | Deny in Round `r > 1` or IO check fails between rounds | `Stopped. M moved, R remaining` (MediaStore-verified only) | Stops immediately; no Round `r+1`; earlier moves stay in Trash (no rollback) | [06](06-round-progress-and-outcomes.png) |
| **Unknown / unobservable result** | MediaStore post-round query fails or is partial | `Stopped. M moved, R unknown — check Trash before trying again.` | Not counted as success; no automatic next round | [06](06-round-progress-and-outcomes.png) |
| **Completion** | All manifest URIs verified moved to Trash | `Moved N files to Trash`; `Verified in MediaStore across K rounds` | `Done` / Back → Photo DNA / Albums | [07](07-completion-and-200pct-font.png) |
| **200% font scale** | Android `fontScale = 2.0` | Wrapped headings/body with zero truncation or overlap; ≥48dp targets preserved | All actions reachable & tappable | [07](07-completion-and-200pct-font.png) |

---

## 4. Tap & scroll matrix

| Step | User goal | Taps | Scrolls | Target size (min) | One-hand reach (S24+) | Back / Cancel outcome |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | Inspect & start bulk clear from Photo DNA | 1 (`Clear all duplicates`) | 0 (CTA pinned at top below header; optional scroll to inspect groups) | `1080×146 px` (>48dp height) | Upper-mid; reachable or after brief scroll | Back arrow (`135×135 px` / 48dp) or side-edge back exits to Albums |
| 2 | Optional: change keeper in a group before review | 1 per group (tap copy caption) | 0–N (depending on group position) | `≥135 px` (48dp) height | Thumb-reachable in list | Keep badge moves; protected copies remain protected |
| 3 | Confirm bulk review in Atlas | 1 (`Move to Trash`) | 0 (bottom-anchored sheet fits all copy + 2 buttons) | `≥135 px` (48dp) height for both `Cancel` and `Move to Trash` | Bottom half of S24+ (full thumb reach) | `Cancel` or system Back dismisses sheet with **0 changes** |
| 4 | Approve OS Trash consent (per ≤200-URI round) | 1 per round (OS dialog) | 0 | OS-controlled | OS-controlled | OS Deny/Back in Round 1 = **0 changes**; in Round `r > 1` = **stops, reports verified moved/remaining** |
| 5 | Dismiss completion / outcome state | 1 (`Done` or Back) | 0 | `≥135 px` (48dp) | Thumb-reachable | Returns to Photo DNA (updated) or Albums |

**Total happy-path effort for ≤200 files:** 2 Atlas taps + 1 OS tap, 0 required scrolls.  
**Total happy-path effort for 248 files (2 rounds):** 2 Atlas taps + 2 OS taps, 0 required scrolls.
