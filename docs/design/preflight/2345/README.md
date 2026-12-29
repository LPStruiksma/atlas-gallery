# YEARS-VIDEO U1 · Through the years export preflight board (rev 3, 2026-12-29)

Issue: https://github.com/LPStruiksma/atlas-gallery/issues/2345 · Unit: https://github.com/LPStruiksma/atlas-gallery/issues/2484 · Goal: https://github.com/LPStruiksma/atlas-gallery/issues/95

**Stage:** annotated *synthetic design boards*, not screenshots of a running app and not exact-head implementation proof. They are pre-build evidence for Strategy and independent Review. Actual application render evidence is still required on #2345. No application, Kotlin, workflow, permission or MediaStore change is part of this unit.

**Contract alignment.** All nine boards, copy strings, film geometry and lifecycle rules match the revised parent brief in [#2345](https://github.com/LPStruiksma/atlas-gallery/issues/2345) (Design brief points 1–7) and the existing host code on `main`: `YearsPlayer.kt`, `AtlasStoriesScreen.kt`, `YearsFaceAlignment.kt`, `YearsStoryPlanner.kt` and `CreateSaver.kt`.

**Canvas.** Every portrait screen is exactly **1080 × 2340 px** (360 × 780 dp at 3 px per dp); landscape is **2340 × 1080 px**; the film frame is **1080 × 1920 px**. Each file's own size is declared on its `<svg>` (boards are larger than the screens so notes can sit outside them; the screens themselves are clean). The 36 dp status and 24 dp gesture insets are proposed budgets, as in the [1845 board](../1845/README.md), not measurements. Dev must use measured insets.

**Fonts and photo.** The SVGs embed the app's bundled `funnel_display.ttf` and `funnel_sans.ttf` (as data URIs) and the portrait as an embedded WebP, so each file is self-contained when opened on its own. `portrait.webp` is the same image as a loose file. Colour tokens are the [Editorial C](../../EDITORIAL.md) tokens; dark ground is `#000000`.

**Person.** One fictional adult, "Anneliese Marguerite Vanderbilt-Oyelaran", rendered as a photo-like synthetic portrait (AI-generated fictional adult, no real person). The same portrait appears on every board; the year strip varies it only by colour grade. Born 1991-05-14 in this example, so the 2019 frame reads "Age 28" and the 2021 frame "Age 30" when age is included.

## Boards

| # | Board | Inspectable SVG | What it shows |
| --- | --- | --- | --- |
| 1 | Player | [player.svg](player.svg) | Light and dark. Existing Story player with the long name wrapped to two lines and both header actions: new Save as video and existing Open photo, each a 48 dp target. |
| 2 | Choice | [choice.svg](choice.svg) | Light and dark. Sheet with "Save as video", "11 photos, 55 s", film still, initially off "Include age" switch (with the off/on preview pair beside it), "Save to Pictures" and "Cancel". |
| 3 | Saving | [saving.svg](saving.svg) | Light and dark. Determinate progress ("Photo 7 of 11", 64%, bar), frame being written (48 px age when opted in) and "Stop". |
| 4 | Saved | [saved.svg](saved.svg) | Light and dark. "Video saved to Pictures", saved film still, "9 photos, 45 s" (9 retained of 11), result-only omission notice ("Saved without 2 photos that can't be opened"), "Share" and "Done". |
| 5 | Low space | [low-space.svg](low-space.svg) | Light and dark. Exact `notEnoughSpaceMessage` text: "Not saved: 120 MB free, 310 MB needed." |
| A | Choice, 200% text | [choice-large.svg](choice-large.svg) | Light. Headline 64/72 sp, "11 photos, 55 s", "Include age" off, pinned "Save to Pictures" / "Cancel" footer, scrollable body. |
| B | Choice, landscape | [choice-landscape.svg](choice-landscape.svg) | Dark. 2340 × 1080 px, 560 dp centred panel, "Include age" off, "Save to Pictures" beside "Cancel". |
| C | Film, year only | [film-year.svg](film-year.svg) | 1080 × 1920 px frame (30 fps, 5 s / 150 frames per photo), Include age off. |
| D | Film, year and age | [film-age.svg](film-age.svg) | The identical 1080 × 1920 px frame with 48 px Funnel Sans regular "Age 28" on the year's baseline. |

![Player](player.svg)
![Choice](choice.svg)
![Saving](saving.svg)
![Saved](saved.svg)
![Low space](low-space.svg)
![Choice 200%](choice-large.svg)
![Choice landscape](choice-landscape.svg)
![Film year](film-year.svg)
![Film age](film-age.svg)

Portrait asset: [portrait.webp](portrait.webp) (1080 × 1920).

## Decisions the boards make

| Topic | Decision (#2345 brief points 1–7) | Source in code / brief |
| --- | --- | --- |
| Host | The existing `YearsPlayer` (`story.years` set). Save as video joins the `AtlasGalleryHeader` actions left of Open photo (48 dp target). `YearsRow` on the person page is unchanged. | `YearsPlayer.kt`; `AtlasStoriesScreen.kt`; brief point 1 |
| Eligibility | Action exists only for a current person Story from `YearsStoryPlanner.plan` (2+ years with ≥4 photos each, not left out, no videos, nothing hidden or trashed). Empty and planning decks retain their existing states. Export starts at the first photo. | `YearsStoryPlanner.kt`; brief points 1–2 |
| Film geometry | Fixed 1080 × 1920 portrait at 30 fps regardless of window, orientation or display scaling; 5 s cadence (150 frames per retained photo) with player crossfade; fixed 3 px/dp overlay independent of device font settings. Bottom 510 px gradient 0 → 62% black; 54 px horizontal and 42 px bottom padding; white year in Funnel Display 300 at 168 px / 174 px line / −4.5 px tracking; optional white age in Funnel Sans 400 at 48 px right-aligned on the same baseline. No player controls or names in the film. | Brief point 7; `YearsFaceAlignment.kt` |
| Faces | Same `YearsFaceAlignment` placement (face at 50% / 42%, centred cover fallback) laid out at 1080 × 1920. | `YearsFaceAlignment.kt`; brief point 7 |
| Choice & age | Title "Save as video", plain count ("11 photos, 55 s"), small portrait still from the film renderer (paused frame, or a frame with an available age when the paused frame has none while another does), initially off "Include age" switch (omitted when no age exists), "Save to Pictures" and "Cancel". Toggling updates the still directly; year never moves; no extra confirmation. Never include a birth date or private People metadata in the output or filename. | `YearsFrame.ageLabel`; brief point 2 |
| Omission & damaged photos | No omission line on Choice or Saving. A confirmed damaged photo discovered during encoding (with continued authorization) is skipped without substituting another photo and its timing gap closed when at least two readable photos spanning two years remain and the Story still qualifies; if too few remain, explain that there are too few readable photos and return to the player. Never treat an authorization failure as a damaged photo. Report skipped photos on the Saved result sheet only: "Saved without 1 photo that can't be opened" / "Saved without 2 photos that can't be opened" (absent when none skipped). | Brief points 4–5 |
| Changed Story | While Choice is open, if the authorized Story changes, invalidate the preview and disable the old "Save to Pictures" action; explain "This story has changed" and offer to review the current Story with "Include age" reset to off, or return. During encoding, abort immediately on withdrawn access, changed eligibility or changed source selection, delete pending data and never publish. | Brief point 4 |
| Background, call, lock & rotation | Backgrounding Atlas, a call that takes Atlas out of the foreground, or screen lock suspends work and publication; revalidate authorization and eligibility on foreground return before continuing. Rotation or recreation retains the same job and position without starting another. If a job cannot survive interruption, recover its pending row and temporary data and report that the video was not saved. Never publish an abandoned job. | Brief point 3; `CreateSaver.recoverInterrupted` |
| Cancellation & dismissal | Choice and Result: Cancel, Close, Done, scrim tap, drag down and Back close the sheet and return to the same paused photo. Saving: Stop, Back, scrim tap and drag-down dismissal all cancel the job, finish cleanup of the pending row and temporary data, return to the paused player and show "Video not saved". Duplicate exports are prevented. | Brief point 3 |
| Saved & Share | Result shows "Video saved to Pictures", "Share" and "Done" (no filename), plus the result-only omission line when photos were skipped. Share opens Android's chooser with a temporary read-only grant for the completed video only; closing the chooser keeps the saved video. If sharing is unavailable, explain that the video is still in Pictures. | Brief point 5 |
| Low space & failures | Exact `notEnoughSpaceMessage` shape with measured values: `Not saved: 120 MB free, 310 MB needed.` Actual access, encoder and write failures are also explained plainly with retry or return. | `CreateSaver.kt`; brief point 5 |

## Dated source comparisons (checked 2026-12-29)

| Source | What it does | What Atlas takes | Where Atlas differs and why |
| --- | --- | --- | --- |
| [Apple Photos memory export](https://support.apple.com/en-gb/guide/photos/pht6e157c5f/12.0/mac/27), checked 2026-12-29 | Saves a playing Memory directly as a video file with orientation and aspect choices. | Direct video export launched from playback on the Story being watched, without leaving to a separate creation tool. | Fixes output at 1080 × 1920 portrait so aligned faces (`YearsFaceAlignment`) and the choice preview stay consistent across every window shape. |
| [Material 3 Compose bottom sheets](https://developer.android.com/develop/ui/compose/components/bottom-sheets), checked 2026-12-29 | Provides modal bottom-sheet presentation, scrim and dismissal state over an underlying screen. | One shared modal sheet over the paused Story player for choice, progress and result. | Wires explicit cancellation and pending-file cleanup to dismissal, Back and Stop during encoding so an interrupted or abandoned write never publishes a partial file. |

No Apple or external screen was copied or imported; both are behavioural references only.

## Proof and status

- Every SVG was rendered in headless Chromium at its declared size and visually inspected; both embedded Funnel font families loaded and the embedded portrait resolved on all nine files.
- Film check: rendering both film boards and diffing the 1080 × 1920 frame region gives a pixel difference only inside `x 876..1025, y 1807..1850`, which is the 48 px `"Age 28"` text box. Every other pixel in the 1080 × 1920 frame is identical.
- Pixel scan of every portrait and landscape screen interior found zero annotation-colour pixels (`#D6168F`, `#0A8F5A`, `#B86200`) inside any screen.
- Large text (200%) and landscape (2340 × 1080) layouts fit with no text overlap or clipping, and every interactive target clears the 48 dp minimum and inset budgets.
- No Kotlin or build files changed; exact-head CI checks run on the PR.
- Remaining before build: independent design preflight on #2345 referencing this board revision, followed by real S24+ renders from the app at the implementation PR's exact head.
