# People constellation · pre-build design evidence

**Unit:** [#1773](https://github.com/LPStruiksma/atlas-gallery/issues/1773) · **Stage:** pre-build only · **Viewport:** 1080 × 2340 SVG frames (portrait S24+ target) · **Latitude:** open.

**Source:** [signature-idea target](https://github.com/LPStruiksma/atlas-gallery/pull/1778), `02-people-constellation.jpg`. The embedded image comes entirely from its Lorem Picsum/Unsplash stock-photo design target; the names and counts are fictional. The first frame set used crops of that board, which contain baked-in rings and backgrounds; replacement frames must use independent clean stock images and not reuse board crops. No private images, face embeddings or real records. SVGs must be self-contained with appropriately clipped independent images; pair photos must depict both named people, not a collage of other portrait nodes.

## Review evidence

| State | Frame |
| --- | --- |
| Grid switch | [01 grid](01-grid.svg) |
| Constellation, populated | [02 constellation](02-constellation.svg) |
| One reviewed person selected | [03 one selected](03-one-selected.svg) |
| Two-person sheet and photo strip | [04 pair sheet](04-pair-sheet.svg) |
| Open pair photo grid | [05 pair results](05-pair-results.svg) |
| Only three reviewed people | [06 three people](06-three-people.svg) |
| No reviewed people | [07 empty](07-no-reviewed.svg) |
| Light theme | [08 light](08-light-constellation.svg) |
| Dark theme | [09 dark](09-dark-constellation.svg) |
| 200% text | [10 large font](10-font-200-percent.svg) |
| More than 12 people | [11 overflow](11-more-than-twelve.svg) |
| Index loading | [12 indexing](12-indexing.svg) |
| Index unavailable | [13 retry](13-unavailable.svg) |

These are **drawn visual specifications, not Android screenshots**. Real device/inset rendering, exact Funnel font loading, TalkBack and 200%-font layout are unverified until implementation. Independent Review must score the [design rubric](https://github.com/LPStruiksma/autodev/blob/main/docs/design/rubric.md) before Dev writes app code. Critique should specifically challenge visible hierarchy, overflow, clipped labels, actual source-photo quality and whether a top product designer would ship each screen.

## Interaction and data contract

1. **Entry and switch.** People lives inside Collections, without replacing the existing People grid. Grid/constellation switch is one accessible button pair; persist last choice across restart. Each control has a 48 dp minimum touch target. No extra tab or new primary navigation destination.
2. **Data.** Reuse the reviewed, locally authorized [`CoOccurrenceQuery.kt`](https://github.com/LPStruiksma/atlas-gallery/issues/1773#issuecomment-7566541124). Count unique photo IDs shared by two reviewed identities. Deduplicate faces within one photo. Never imply relationships or contact links. Pets participate as reviewed people.
3. **Positions.** Centre highest-photo-count identity (stable tie-break by identity ID). Order outer nodes by co-occurrence count descending, then ID. Map shared-photo count monotonically to radius (more photos together = nearer). Use deterministic angular placement keyed to reviewed IDs and counts; do not reshuffle unless the underlying library changes. Connections use monotonic weight/opacity for common-photo count, not affinity predictions. With up to 12 identities show all, then a **More** node opens the ordinary grid.
4. **Selection.** Tap one portrait: held-sphere/white-halo selection, accessible announcement “Mila selected. Choose another person.” Tap a second: sheet “Mila and Daan”, “214 photos together, since 2019”, recent-photo strip and Open. The count and earliest year are **illustrative only**, computed at runtime from matching photo IDs/creation dates. If there are no shared photos, display “No photos together” and disable Open, with a way to dismiss and choose another. Back clears selection; no inferred group relationship.
5. **Result.** Open takes user to a normal photo grid restricted to the intersection of the two reviewed identities. Reuse existing person grid, viewer and selection behavior (SELECT-P1 [#1747](https://github.com/LPStruiksma/atlas-gallery/issues/1747)). Returning to constellation restores the current focus and choice.
6. **Access.** TalkBack must expose an ordered list: centre first, then nearest/shared-most to farthest, with name and count; sheet actions and person pairs accessible without spatial gestures. Preserve focus and reading order across orientation. Motion cuts immediately under Remove animations. Screen reader descriptions do not claim a personal relationship.
7. **Edge states.** No reviewed identities: guide to Review faces, no blank constellation. Loading: existing held-sphere progress with truthful counts. Failed index: preserve photo data, offer Try again and Back; retain the raw failure in diagnostics. Large text: keep core action reachable without overlap, allowing the constellation to scroll or switch to list. Light and dark: use [Quiet Frame v3](https://github.com/LPStruiksma/atlas-gallery/blob/main/docs/design/QUIET_FRAME.md) tokens and the held-sphere selected marker.
8. **Scope.** The PEOPLE-GROUPS [#1756](https://github.com/LPStruiksma/atlas-gallery/issues/1756) filter is an optional follow-on when that unit lands; it must not block initial constellation. No off-device inference or photo upload.

## Design choices requiring independent Review

- Constellation is exploratory, not a substitute for the ordinary grid or an unexplained relationship ranking.
- Do not use the explanatory tagline: Quiet Frame excludes new explanatory banners. Let the pair count and accessible order communicate proximity.
- Selection must use an **ordered lapis held sphere with a 2 dp white halo**, without lapis outlines around unselected portraits.
- The 200% frame must enlarge all textual content, keep all seven identities available via an ordered scrollable-list fallback, and demonstrate the pair sheet with reachable actions.
- The dark source board assumes a black canvas; light frame is a proposed adaptation to approved light tokens and needs explicit contrast scrutiny.

**Review correction contract:** Each frame keeps the Collections white active pill, search sphere and grid/constellation switch; the pair result grid uses actual photo-shaped tiles; index loading uses sphere-on-arc. Independent Review must visually render and compare all frames, not infer compliance from this written contract. Six design findings remain recorded in [the review receipt](https://github.com/LPStruiksma/atlas-gallery/pull/1780#issuecomment-7567566804) until new frames are independently accepted.

**Verification:** no Android implementation, local tests or emulator job were run in this design-only turn. The later implementation must supply synthetic JVM co-occurrence/stability tests and exact-head `emulator:run` evidence with the full state matrix. 
