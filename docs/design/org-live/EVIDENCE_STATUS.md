# ORG-LIVE — pre-build evidence status

> **Update 2026-12-11 (claude/dev):** the rendered frame package now exists: 62 sheets in [`frames/`](frames/), overviews, [`MANIFEST.json`](MANIFEST.json) (sizes, photos, targets, sha256) and [`README.md`](README.md) (state matrix, decisions, token map, references). The table below records the state before that package and is kept as history.

Refs: [unit #1788](https://github.com/LPStruiksma/atlas-gallery/issues/1788), [PR #1882](https://github.com/LPStruiksma/atlas-gallery/pull/1882), [corrective brief](https://github.com/LPStruiksma/atlas-gallery/issues/1788#issuecomment-7608139191), [existing design finding](https://github.com/LPStruiksma/atlas-gallery/issues/1788#issuecomment-7595530166).

**Status: source approximation only; no preflight approval.** `editorial-c-evidence.html` contains fourteen 324×702 CSS mock phones with annotations. Their proportions represent 360×780 dp, but they are **not** actual rendered 1080×2340 PNGs, font-scale screenshots, Android captures or realistic photographic assets. CSS radial/linear gradients depict fictional scenes; these do not meet Editorial C's photographic craft bar K. Do not equate opening or printing the HTML with having met the visual evidence gate.

## What exists / what does not

| Evidence requirement | Existing HTML anchor | Current status |
| --- | --- | --- |
| New album choice, empty rules, first suggestions, keyboard/Back | `#f01`–`#f04` | Source only; no committed PNG |
| One facet/no matches; three facets/preview | `#f05`–`#f06` | Source only; count is fictional |
| 10k detail; pinned nonmatch; excluded match/Undo | `#f07`–`#f09` | Source only; no executed membership test |
| Unavailable facet; limited permission; updating/failure | `#f10`–`#f12` | Source only; empty-permission and updating variants not separately framed |
| Dark 100%; light 200% long title | `#f13`–`#f14` | Source only; not a true 200% Android font-scale run |
| Albums-home after save, together/either sheet, dark 200%, light 100%, export conflict | `#tokens` | Indexed narrative only; no frame |
| Realistic, licence-clean recurring photos and independent observed-reference comparison | `#tokens` | References written; realistic-photo evidence absent |
| Full-resolution S24+ 1080×2340 captures with a verifiable manifest | None | Missing |
| Independent design rubric #1–#8 and Editorial craft bar K verdict | Review issue #1788 | `Design: BLOCKING` remains |

## Exact delivery contract for the next design-evidence renderer

1. Produce actual **1080×2340 px** synthetic/licence-clean photorealistic frame images for all named states, retaining consistent fictional people and captions across light/dark and accessibility variants. Do not place descriptive annotations over the phone image; keep notes alongside the frame in a separate index.
2. Add a committed per-frame manifest containing the file path, dimensions, theme, font scale, rule state, visible photo IDs/captions, expected count and route/Back action. Every link must resolve. Do not claim typography/48 dp targets without measuring rendered pixel geometry against the 3 px/dp viewport density and inset areas.
3. Preserve the current Editorial C grammar and a distinct annotated side-by-side token/type map: 52/54 sp Funnel Display headline, shared sheet 32/36 sp, one meaningful hero only where enough photos, 1 dp rule, real-shape photo rows, one active lapis action, and no explanatory screen banners. Existing portable Georgia/Arial approximations do not prove Funnel font rendering.
4. Provide a deterministic local rendering command and record real command results, a file-integrity checksum manifest and dimension checks. An executable renderer plus committed or independently accessible outputs is necessary to inspect the design; descriptions and invented pass logs are insufficient.
5. Keep the scope of the eventual implementation intact: versioned typed rule AST, the shared #1757 resolver, MediaRef identity, `(matches ∪ pinned) − excluded`, export/restore, 150k/250k tests, and unchanged MediaStore rows/bytes. **Do not implement app behavior in this evidence PR.**
6. Request a fresh independent `Type: design-preflight` and `Design: PASS` only after a reviewer can actually inspect those artifacts and score rubric #1–#8 and craft bar K. This document is a delivery/verification manifest for gaps, not that verdict.

## Evidence claimed by this commit

Only the documentation ledger above. The existing HTML was read at the preceding PR head; no Node, Android/emulator, screenshot renderer or browser pixel inspection was performed in this seat. The three `pull_request` workflow runs on head `2df0fb739bcbc14c8982874360f5108ac5c02eae` completed `action_required`, not green. The new head requires its own CI verification. Do not cite this commit as a completed visual preflight.
