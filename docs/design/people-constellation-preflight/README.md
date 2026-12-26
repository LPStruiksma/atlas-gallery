# People constellation · pre-build design evidence

**Unit:** [#1773](https://github.com/LPStruiksma/atlas-gallery/issues/1773) · **Stage:** pre-build only · **Viewport:** 1080 × 2340 SVG frames (portrait S24+ target) · **Latitude:** open.

**Source:** [signature-idea target](https://github.com/LPStruiksma/atlas-gallery/pull/1778), `02-people-constellation.jpg`. Current redrawn frames reference separate example Unsplash photo URLs rather than cutting portraits from the flattened board. These are remote references, not embedded bytes: the rendered images depend on network availability and their exact subject/crop has not been independently visually checked or mapped to the fictional people. The result grid uses distinct example group-scene photo URLs, but whether every image depicts both fictional identities cannot be evidenced from stock imagery. Before `Design: PASS`, replace these with locally embedded, licence-accounted, verified pair and portrait samples. No private images, face embeddings or real records are used.

## Reproducible offline SVG render check

Run from the repository root after replacing every linked sample image with a **locally embedded, licence-accounted, visually inspected** image. A missing photo must be a failure rather than a silently empty screenshot.

```bash
python -m pip install cairosvg Pillow
python -m unittest discover -s docs/design/people-constellation-preflight -p test_render_frames.py -v
python docs/design/people-constellation-preflight/render_frames.py --output /tmp/people-preflight
```

The tool checks all 13 named files for the exact 1080 × 2340 viewport, rejects every non-embedded `<image>` reference (including network and local-file URIs), validates embedded base64 and records image, source SVG and output PNG SHA-256 values. Only after every input passes does it write 13 full-resolution PNGs, a `contact-sheet.png` and `render-report.json`. Attach the output to the PR for independent visual inspection, including the 200%-font state, name/text overflow, crop/contrast, and reachable sheet actions. Embedded bytes and renders **do not** establish image licensing, fictional-pair identity mapping, real device behavior or a design verdict. Keep a verifiable source/rights ledger alongside images and make the reviewer inspect the resulting pictures.

**Current status:** the existing frames still use remote Unsplash URLs in ten files (01–06, 08–11). The new renderer intentionally exits with code 2 on these inputs until the images are replaced. Its six pure-Python regression checks passed on synthetic positive/negative fixtures; a 13-frame synthetic fixture also rendered successfully locally. No current-branch 13-frame offline render or licence/identity approval is claimed.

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

**Redraw checkpoint at `815e1f3`:** All 13 SVGs were replaced with simplified 1080 × 2340 vector compositions. The old board-derived image blobs have been removed, grid/constellation controls and the Collections pill/search sphere now appear in every frame, selected states show numbered held-sphere markers, explanatory tagline is absent, pair results use photo-shaped tiles, indexing uses sphere-on-arc, and the 200%-text state shows a complete ordered fallback list and pair sheet. This is **not a Design: PASS**: no browser/phone screenshot review was run, linked photo URLs remain external (not self-contained), source-image suitability is not yet verified, the 200% state requires measured overflow/focus checks, and `11` still needs explicit 12-person + More cap evidence. The six [independent review findings](https://github.com/LPStruiksma/atlas-gallery/pull/1780#issuecomment-7567566804) are only candidates for re-review, not declared resolved. Independent Review must visually render all frames and compare them against the brief.

**Verification:** Changes are SVG/README-only. No Node, Chromium, Android or emulator test was run locally in the ChatGPT seat. Exact-head CI must be checked before approval; linked remote photos prevent asserting self-contained offline rendering. The later implementation must supply synthetic JVM co-occurrence/stability tests and exact-head `emulator:run` evidence with the full state matrix. 
