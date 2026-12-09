# BRAND-VE1 V01–V05 native-size render report

Rendered head: `5aefa748f02ee9218724f4b9275b8319d69cce62` (PR #815, unit #806).
Method: Chromium (Playwright), each SVG opened directly at its native 1080×2340 viewport, device scale 1. Contact sheets `sheet-v0N.png` place light (left) and dark (right) side by side. This is a **source-drawing render, not a runtime screenshot**: fonts are the renderer's fallback and device 200% font, IME, gesture and TalkBack behaviour are not verified here.

All ten SVGs rendered without parse errors, nothing clipped at the canvas edge, all required states visible.

| Frame | Result | Notes |
|---|---|---|
| V01 viewer | PASS | Filmstrip current tile, ordered badges 1–3, action bar, annotations legible in both themes. Both "light" and "dark" use a black viewer surface; only artwork/chrome tokens differ. Intended for the viewer, but the light frame therefore shows no light surface. |
| V02 details | PASS with nit | Sheet, rows and the 200% alternative card legible. Nit: the Close button's lower edge sits on/just past the sheet's bottom edge in light (sheet corner radius meets the button), inset it. |
| V03 People | PASS with nits | List, empty, scan progress (`7.140 of 12.305`) and the new interruption card with Retry scan/search and Back to People all visible and reachable. Nits: "186 photos · 16 Nov" and the sibling meta lines run to the card's right edge; Retry/Back buttons nearly touch the interruption card's bottom edge and the sort caption sits directly below it. |
| V04 Person | PASS | Cover picker with held sphere, rename field and Save above the keyboard block; light and dark both legible. Keyboard is drawn as letters only (approximation). |
| V05 Review | PASS with nit | Same-person pair, unknown-face assign/search state (face in context beside the search field, Assign Avery, Keep unknown) and split confirmation all visible. Nit: in light, the unknown-face illustration's white torso disappears into the white panel, so only the head shows. |

Review item 1 (rendered inspection): done at the exact head, nits above are non-blocking. Review items 2 and 3 are visible in V03 and V05. Contrast was judged visually, not computed.


## State panels (#1488)

Method: `render/build.mjs` generates 50 states × 2 themes = 100 SVG panels from `render/lib.mjs` and the per-child state files; `render/png.mjs` opens each SVG inline in Chromium (Playwright) at its own size, device scale 1, with the bundled Funnel Display and Funnel Sans fonts loaded from `app/src/main/res/font/` (font load confirmed in 100 of 100 panels), then palette-quantises to 256 colours with Pillow. Panels are 1540 × 2340 (1080 × 2340 app viewport + 460 px annotation board) or 2340 × 1840 for the landscape panel (2340 × 1080 viewport + board below).

Automated checks:
- `build.mjs` flags annotation text that runs past the bottom of its board.
- `png.mjs` measures every text element with the real Funnel metrics (`getBBox`) and reports board text past the panel edge or app text past the viewport; result per panel in `states/render-index.json` (`clippedText`), non-zero exit if any. Final run: 0 panels with clipped text. The check reproduces the clipped board subtitle Review found at 8e25faa.
- SVG output is byte-identical on two consecutive runs.

Visual pass by the author (not an independent review): all five overview sheets plus native crops of V01 a, V02 a/c/e/g/h, V03 k, V04 c/d/h, V05 a/d/i/i2. Fixed in that pass: focus-number placement (V02 a), identical face crops, landscape clock under the cutout, board overflow (V01 a). Fixed after Review 8e25faa: wrapped board header, IME/reach/cutout explanations moved from the viewport to the board, split preview redrawn as the real scrolling list with counts and Move selected face to Unsure. Contrast is judged visually against the v3 table, not computed.

Known limits: V01 and V02 viewer panels look alike across themes because the viewer is black in both. Nothing here is a runtime screenshot; 200% type, IME, insets, TalkBack and gestures still need device evidence in each child's implementation.

## V01R hit geometry correction (#1530)

Trigger: [V01 design preflight](https://github.com/LPStruiksma/atlas-gallery/issues/785#issuecomment-7465601080) (`Design: BLOCKING`, item 6). Cause: `lib.mjs` `hit()` draws its dashed rect inset by 2 px on each side, so a 144 px (48 dp) target was written as a 140 px rect (46.67 dp) in every V01 panel; the intended 144 px bounds sat on a 144 px pitch, so neighbours shared an edge.

Change (V01 panels only; `lib.mjs` and V02–V05 output are byte-identical):
- V01 targets use `target()` in `states-v01-v02.mjs`: the dashed rect's `x`, `y`, `width`, `height` are the target itself, each named with `data-target`.
- Neighbouring targets keep a 4 dp (12 px) gutter: top chrome on a 156 px pitch from the right edge (rightmost 924–1068), Back 12–156; slab actions 18 px inside the 648 px slab on a 156 px pitch; filmstrip slots on a 156 px pitch with 48 × 64 dp targets; More menu rows (56 dp, 80 dp at 200%) 4 dp apart.
- Filmstrip tiles drawn with the v3 8 dp (24 px) radius, current tile ring included. Code still has the legacy 4 dp; changing `GalleryViewer.kt` is the later reviewed implementation step, not this PR.
- Unchanged: states and their semantic names, focus order, 2 dp white current ring, #8C9BFF sphere, black viewer ground, #3448E0 slab.

Automated check: `render/check-v01-geometry.mjs` reads every `states/v01/*.svg`, takes each hit rect at its exact attributes, and fails on any bound under 144 px, outside the viewport between the assumed status (76 px) and nav (84 px) insets, or overlapping/touching another bound. Result in `states/v01-geometry.json`. Run on the main-branch V01 SVGs it reports `200 hit bounds, smallest 140 x 140 px, failures: 192` (every bound with a 140 px side); on this branch: `18 V01 panels, 200 hit bounds, smallest 144 x 144 px, failures: 0`. Chrome-hidden panels (b) have no drawn controls, so no bounds.

PNG re-render: `png.mjs v01`, fonts loaded 18 of 18, 0 panels with clipped text. Still a synthetic drawing at an assumed 3 px/dp, not a device measurement; insets, TalkBack, 200% runtime type and motion stay with the #785 implementation.
