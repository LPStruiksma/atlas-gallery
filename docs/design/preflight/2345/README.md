# YEARS-VIDEO U1 · Through the years export preflight board (rev 1, 2026-12-29)

Issue: https://github.com/LPStruiksma/atlas-gallery/issues/2345 · Unit: https://github.com/LPStruiksma/atlas-gallery/issues/2484 · Goal: https://github.com/LPStruiksma/atlas-gallery/issues/95

**Stage:** annotated *synthetic design boards*, not screenshots of a running app and not exact-head implementation proof. They are pre-build evidence for Strategy and independent Review. Actual application render evidence is still required on #2345. No application, Kotlin, workflow, permission or MediaStore change is part of this unit.

**Read this first.** The seat that drew these boards could not read the revised parent brief in #2345 (the seat may not call the GitHub API). Placement, copy and eligibility come from the code on `main` at `451abb6a`: `YearsPlayer.kt`, `AtlasStoriesScreen.kt`, `YearsFaceAlignment.kt`, `YearsStoryPlanner.kt`, `CreateSaver.kt`. The states the brief asks for (omission notice, changed Story, background, call, lock, cancellation) are drawn and written as a **proposed contract**; Review must check each against the revised brief text. The film overlay uses the player card's own geometry; if the revised parent numbers differ, only the constants in the film boards change.

**Canvas.** Every portrait screen is exactly **1080 × 2340 px** (360 × 780 dp at 3 px per dp); landscape is **2340 × 1080 px**; the film frame is **1080 × 1920 px**. Each file's own size is declared on its `<svg>` (boards are larger than the screens so notes can sit outside them; the screens themselves are clean). The 36 dp status and 24 dp gesture insets are proposed budgets, as in the [1845 board](../1845/README.md), not measurements. Dev must use measured insets.

**Fonts and photo.** The SVGs embed the app's bundled `funnel_display.ttf` and `funnel_sans.ttf` (as data URIs) and the portrait as an embedded WebP, so each file is self-contained when opened on its own. `portrait.webp` is the same image as a loose file. Colour tokens are the [Editorial C](../../EDITORIAL.md) tokens; dark ground is `#000000`.

**Person.** One fictional adult, "Anneliese Marguerite Vanderbilt-Oyelaran", drawn as a synthetic vector render (not a photograph, no real person). The same portrait appears on every board; the year strip varies it only by colour grade. Born 1991-05-14 in this example, so the 2019 frame reads "Age 28" and the 2021 frame "Age 30".

## Boards

| # | Board | Inspectable SVG | What it shows |
| --- | --- | --- | --- |
| 1 | Player | [player.svg](player.svg) | Light and dark. Existing Story player with the long name wrapped to two lines and both header actions: new Save as video and existing Open photo, each a 48 dp target. |
| 2 | Choice | [choice.svg](choice.svg) | Light and dark. Sheet with film still, Show age switch, omission notice, Save video, Cancel. The notes panel shows the still with the switch off and on. |
| 3 | Saving | [saving.svg](saving.svg) | Light and dark. Determinate bar, "Photo 7 of 11", 64%, Stop. |
| 4 | Saved | [saved.svg](saved.svg) | Light and dark. Share and Done. |
| 5 | Low space | [low-space.svg](low-space.svg) | Light and dark. The exact `notEnoughSpaceMessage` text. |
| A | Choice, 200% text | [choice-large.svg](choice-large.svg) | Light. Headline 64/72 sp, pinned footer, scrolling body. |
| B | Choice, landscape | [choice-landscape.svg](choice-landscape.svg) | Dark. 2340 × 1080 px. |
| C | Film, year only | [film-year.svg](film-year.svg) | 1080 × 1920 px frame, Show age off. |
| D | Film, year and age | [film-age.svg](film-age.svg) | The identical frame with "Age 28". |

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

| Topic | Decision | Source in code |
| --- | --- | --- |
| Host | The existing `YearsPlayer` (story.years set). A second header action, left of Open photo. `YearsRow` on the person page is unchanged. | `YearsPlayer.kt` header `actions`; `AtlasStoriesScreen.kt` ~l.723 |
| Eligibility | Action exists only when `YearsStoryPlanner.plan` returns a Story: 2 years with at least 4 photos each, not left out, no videos, nothing hidden or trashed. The film is exactly the Story frames. | `YearsStoryPlanner.kt` |
| Age | The switch is offered only with a birth date; default off; a frame before the birth date shows the year only; "Under 1" for the first year. The year never moves when age toggles. | `YearsFrame.ageLabel`, `ageOn` |
| Faces | Same `YearsFaceAlignment` placement (face at 50% / 42%) in player and film. | `YearsFaceAlignment.kt` |
| Omission notice | "2 photos can't be opened and are left out" on choice, saving and saved; absent when none are left out. | player's "This photo can't be opened" |
| Changed Story | Choice updates in place; a write in progress stops, deletes its pending file and returns to the choice with "Your photos changed, so nothing was saved." | `CreateSaver` cancel path |
| Background, call, lock | Write continues while the process lives; state and progress survive rotation, lock and calls; a killed process leaves no file (`recoverInterrupted`). | `CreateSaver.recoverInterrupted` |
| Cancellation | Stop (and system Back while saving) ends the write, deletes the pending row, returns to the choice. Nothing is announced as an error. | `CreateSaver.save` catch block |
| Low space | Exact text `Not saved: 38 MB free, 61 MB needed.` | `notEnoughSpaceMessage` |
| Dismissal | Choice and result: Cancel, Close, Done, scrim, drag down and Back close it with the player still paused. Saving: only Stop. | boards 2 to 5 |

## Dated source comparisons (read 2026-12-29)

| Source | What it does | Adaptation | Not claimed |
| --- | --- | --- | --- |
| [Google Photos Help, "Make creations with Google Photos"](https://support.google.com/photos/answer/6128862?hl=en&co=GENIE.Platform%3DAndroid), read 2026-12-29 | Video maker lives in the Create tab: pick photos, tap Create then Video maker, and the finished video appears on a results page with Save and Share. | Same ending: a result with Share as the one primary action. Atlas starts from the person's Story, so there is no picking step. | Exact Google layout, timing, or whether it shows progress. |
| [Apple Support, "Export photos, videos, slideshows, and memories on Mac"](https://support.apple.com/guide/photos/export-photos-videos-slideshows-and-memories-pht6e157c5f/mac), read 2026-12-29 | A Memory is exported as a video file from the Memory itself (File > Export > Export Memory Video). | Same idea: export is an action on the thing being watched, not a separate tool. | Apple's iPhone screens, which this seat did not verify. |

No Google or Apple screen was copied or imported; both are behavioural references only.

## Proof and status

- Every SVG was rendered in Chromium at its declared size; document fonts reported `loaded` for both Funnel families and the embedded portrait resolved on all nine files.
- Film check: rendering both film boards and diffing the 1080 × 1920 frame region gives a difference only inside x 859 to 1023, y 1803 to 1852, which is the "Age 28" text. The two films are otherwise pixel-identical.
- A pixel scan of every portrait screen found no annotation colour inside any screen.
- Large text: at 200% the choice scrolls by about 40 dp to reach the second line of the omission notice; the footer is pinned and does not overlap content.
- **Not run by this seat:** `gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon` (the seat has no JDK or Gradle). No Kotlin changed; exact-head CI must run and record it. Head SHA and CI results belong in the PR.
- Remaining before build: Strategy and independent design Review against the revised #2345 brief; then real S24+ renders from the app at the exact PR head.
