---
name: atlas-craft
description: Use before building or reviewing an ATLAS Jetpack Compose screen, to run the craft and motion steps that `atlas-ui` lacks; tests the screen against Atlas's own tokens and exact-head renders.
---
# ATLAS craft

Run after `atlas-ui` (approval, feature coverage, evidence). This skill adds the craft step. It never overrides a unit's `Design brief:`, the approved docs or an owner decision: if a rule here disagrees with them, they win and the finding goes to Strategy. Motion lives in [motion.md](motion.md).

## 1. Made, not generated

Sources: `docs/design/ONE_ATLAS.md`, `QUIET_FRAME.md`, `EDITORIAL.md` (craft bar, Review cell K) and the 2026-12-09 design diagnosis behind it.

- One typographic idea (the headline) and one hero per screen. The screen reads as one whole, not stacked parts (ONE_ATLAS opening, R-SCOPE-02).
- Lapis only on the brand and active things: wordmark, day number, slab, selected sphere, one primary action. Everything else is `ink` on `ground`. No second accent.
- No cards inside cards. No stock Material menu where a sheet, row or the shared part (`AtlasViewSheet`, `AtlasOrderLine`, `AtlasMessage`, `AtlasConfirm`, `AtlasPageHeader`) fits.
- Subtitles are counts, dates or places. No storage or file metadata as copy, no explainer paragraph, no middle-dot string, no invented caption.
- The chrome is type and white space; photos carry the content, the held sphere carries state.
- Sentence case, ONE_ATLAS vocabulary, British spelling.

## 2. Before you build

Write three answers in the PR notes. If one cannot be written, the screen is not ready.
1. **The one thing** this screen is for, in one sentence a user would say.
2. **Hierarchy in three levels**: headline, the content (hero, rows), the quiet rest (counts, order line). Name what sits at each level; a fourth level is a merge or a removal.
3. **What is removed**: list at least one element, label or container you did not add because it explained, repeated or decorated. Gestures keep a visible twin; do not remove that.

## 3. Before you finish

Each line is checkable in the Compose source or the render. Review cites it by number. Values come from `EDITORIAL.md` unless noted; where `EDITORIAL.md` amends `QUIET_FRAME.md`, EDITORIAL wins.

- **C1** Screen title Funnel Display 700, 52 / 54 sp, tracking −0.045em, `ink`. Sub-screens and sheets may use 32 / 36 sp.
- **C2** Section title 18 / 24 sp Funnel Sans 600; date header 16 / 22 sp 600; body 15 / 22 sp 400; secondary 14 / 20 sp 400 (QUIET_FRAME type table). No other sizes without a brief.
- **C3** Side margin 20 dp; hero full content width, at most 228 dp high; none for fewer than 3 photos.
- **C4** Photo gap 2 dp; day-zoom tile radius 4 dp; secondary surface 22 dp; slab 24 dp; strip tile 8 dp.
- **C5** Touch target at least 48 dp, including icons, rows and slab actions. At 200% font, labels still fit or wrap.
- **C6** Light `ground` `#FBFBF8`, dark `#000000`; `ink-secondary` for secondary text; text at least 4.5:1 on its real background. Colours come from the theme tokens, never a literal in the screen.
- **C7** Top of screen: title, at most two icons, then More. More holds only actions on what is on screen, Select first on a grid; never a place, never Settings.
- **C8** Empty, error and loading use `AtlasEmptyState` and the held-sphere line; messages use the one snackbar above the slab. No `Toast`, no new `AlertDialog`.
- **C9** Every motion is Rigid, Elastic or Quick from `AtlasMotion`; no `spring(` or `tween(` elsewhere (see motion.md).
- **C10** Lapis appears in no more than one primary action plus active state per screen; never as a thin outline.

## 4. Self-critique against the renders

1. Open the exact-head light **and** dark renders, not a wireframe or an older head. If a state has no render, that is a finding.
2. Squint: is the headline the first thing seen, the hero the second? If not, name the element that competes and cut or quiet it.
3. Walk C1 to C10 and mark each pass, fail or not applicable, with the dp, sp or token you measured.
4. Apply EDITORIAL's premium test: beside Apple Photos, Google Photos and a good print magazine, does it look like a template, a student project or a settings page? A "yes" names the failing element (type, spacing, photo, colour, chrome) and the fix.
5. Fix the fails, re-render, and say so. Do not argue a fail away; if the brief forces it, cite the brief line.
6. Reviewers: report each failed line as a finding by number (for example "C4: 8 dp radius at day zoom, EDITORIAL says 4 dp").
