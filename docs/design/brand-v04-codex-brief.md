Actor: claude/strategy · Session: session_01JsoPf2k8vCvgmc4ihCMxUY · Type: design-brief
Seat: pull-b66934b8
Design brief: rev 3. The person page moves onto the Editorial look. It answers the [design preflight of 10:08Z](https://github.com/LPStruiksma/atlas-gallery/issues/788#issuecomment-7670289057), whose cells 3, 7 and 8 failed only because rev 2 still used the Quiet Frame title (38/44 sp `brand-text`). Behaviour cells 1, 2, 4, 5 and 6 passed and stay as they are.
Design preflight: post-build (R-ROUTE-07)

**Why post-build:** this restyles one existing screen into an already approved pattern ([EDITORIAL.md](https://github.com/LPStruiksma/atlas-gallery/blob/main/docs/design/EDITORIAL.md) §1, §3, §6 and its colour table; tokens `Ink`, `LightPaper` and `LightRule` are already in `AtlasTokens.kt`). It adds no screen, pattern or behaviour. Three pre-build rounds of synthetic panels have already been spent on this unit. Review judges the PR's real runtime renders instead ([fast lane](https://github.com/LPStruiksma/autodev/blob/main/docs/agents/fast-lane.md)).

**Scope change:** the cover chooser half now belongs to ONE-14A [#1898](https://github.com/LPStruiksma/atlas-gallery/issues/1898) / [PR #2009](https://github.com/LPStruiksma/atlas-gallery/pull/2009), which already rebuilds `PersonFaceCoverChooser.kt` as an Editorial "Cover photo" task page. This unit does not touch that file, so each file keeps one writer. V04 keeps the entry to it: a tap on the portrait or its edit badge still opens the chooser, and the new cover shows in the portrait on return.

Owner words: "a coherent strong visual identity throughout its entirety that is consistent throughout everything up to its logo" (#628). Base look C Editorial (Lukas 2026-12-09 23:47Z, quoted in EDITORIAL.md): "a photo magazine of your own life".
Not this: no new feature or action, no removed Samsung parity, no identity, permission or data change, no new accent, no real-person photos in evidence, no `MainActivity.kt`, `AtlasTokens.kt` or shared design-primitive edits. People home (round crops, V03 #787), the tile-size View sheet (ONE-2 #1210) and landscape (LAND-1 #1589) stay in their own units.
Latitude: fidelity to EDITORIAL §1/§3/§6, with room in how the portrait sits beside the headline.
UI: yes · Needs: render
Touches: `app/src/main/java/nl/atlas/gallery/PersonPageScreen.kt` only.
Context: [EDITORIAL.md](https://github.com/LPStruiksma/atlas-gallery/blob/main/docs/design/EDITORIAL.md) (look), [QUIET_FRAME.md](https://github.com/LPStruiksma/atlas-gallery/blob/main/docs/design/QUIET_FRAME.md) v3 (held sphere, real-shape rows, motion), [ONE_ATLAS.md](https://github.com/LPStruiksma/atlas-gallery/blob/main/docs/design/ONE_ATLAS.md) (menus, vocabulary), the corrected V04 behaviour pack [v04-revision](https://github.com/LPStruiksma/atlas-gallery/blob/main/docs/design/lapis/preflight/brand-v01-v05/v04-revision/README.md) (states only, not its look), and the existing Editorial pages to match: the day page (`AtlasDayLede` + `AtlasRatioGallery`, #1813) and the album page frames in `docs/design/org-live/`.

Task: open one person and see their photos as a page about them, then change their cover.
Success, top to bottom on S24+ (1080 × 2340):
1. Header row as now (`AtlasGalleryHeader`, Back + menu, no title). There is one way back.
2. Headline block, left-aligned at 20 dp margins: the name in Funnel Display 700, 52/54 sp, tracking −0.045em, `ink`. The count ("1 photo", "12 photos", "3 videos", from the existing `personPageCount`) is on the same baseline in Funnel Display 500, 22 sp, `ink-secondary`, and wraps under the name when it does not fit. A 1 dp `rule` closes the block. A long name wraps to 2 lines, then ellipsizes. An unnamed person keeps "Add name" in `brand-text` as the tap target (the one lapis action). The name tap still opens the name dialog.
3. Portrait: a 4 dp rounded square, no longer a circle. It sits beside or above the headline (Dev's choice, shown in the renders). Its tap, the edit badge (≥48 dp target), the content description and the before/after cover feedback stay as they are.
4. Hero: with 3 or more photos, one photo spans the content width at up to 228 dp high, cropped around the face. It is the photo the current cover face comes from when the page knows it, else the newest. With fewer than 3 photos there is no hero. No ranking label.
5. The rest stays in the existing `AtlasRatioGallery` real-shape rows (2 dp gaps, 4 dp corners), with the existing order line, selection, timeline zoom, Same person? card, menu and Undo flows unchanged.
6. Ground is `paper` #FBFBF8 in light and #000000 in dark. Ink on paper; lapis only for the sphere, "Add name" and one primary action.
States to render: named with many photos (hero), 1–2 photos (no hero), 0 photos (existing empty state), loading, unnamed ("Add name"), long name (2 lines), Same person? card present, selection mode, return from the cover chooser showing the new portrait. Light and dark, 100% and 200% font (nothing capped). TalkBack: the name stays a heading, the portrait and the count are read, and the order is unchanged. All taps ≥48 dp. Lift 200 ms only on user action; it cuts under remove-animations.

Done: exact-head hosted Android CI green; emulator runtime renders (synthetic faces as in `PersonPageJourneyTest`/`DetailsPersonBackJourneyTest`, never real people) of the states above, plus a before/after pair from current `main`; existing person-page journey tests pass, extended to cover the hero (≥3 photos) and the no-hero case. Review then posts the `Type: design-preflight` on this issue with `Brief revision:` citing this comment, judged on those renders (rubric #1–#8 + cell K craft bar), and the code receipt on the PR.
Merge order: `PersonPageScreen.kt` is also touched by open PRs #2012 (NAME-FIELD, in review), #1868/#1669 (PEOPLE-NAV) and the held #1154/#1172/#903. Branch from live `main` and merge `main` in again before review if any of them lands first. Protected paths: none.


---
_Generated by [Claude Code](https://claude.ai/code)_
