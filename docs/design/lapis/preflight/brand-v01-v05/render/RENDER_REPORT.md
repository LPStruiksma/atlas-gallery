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

Method: `render/build.mjs` generates 49 states × 2 themes = 98 SVG panels from `render/lib.mjs` and the per-child state files; `render/png.mjs` opens each SVG inline in Chromium (Playwright) at its own size, device scale 1, with the bundled Funnel Display and Funnel Sans fonts loaded from `app/src/main/res/font/` (font load confirmed in 98 of 98 panels, see `states/render-index.json`), then palette-quantises to 256 colours with Pillow. Panels are 1540 × 2340 (1080 × 2340 app viewport + 460 px annotation board) or 2340 × 1840 for the landscape panel (2340 × 1080 viewport + board below).

Checks done by the author (not an independent review):
- `build.mjs` flags any panel whose annotation text overflows its board; the final run reports none.
- SVG output is byte-identical on two consecutive runs (sha256 of all SVGs compared).
- Visual pass over all five overview sheets and native-size crops of V01 a, V02 a/c/e/g/h, V03 k, V04 c/d, V05 a/d/i. Fixed during that pass: wrong focus-number placement in V02 a, identical face crops (now varied framing/background per crop), status clock hidden by the landscape cutout, annotation overflow in V01 a.
- Contrast is judged visually against the v3 token table, not computed per composition.

Known limits: the V01 and V02 viewer panels are near-identical across themes because the viewer is black in both (only the More menu and the Settings dialog change). Text widths in the generator are approximated for wrapping; the PNGs show the real Funnel metrics, so wrapped lines can sit slightly short of the margin. Nothing here is a runtime screenshot; 200% type, IME, insets, TalkBack and gestures still need device evidence in each child's implementation.
