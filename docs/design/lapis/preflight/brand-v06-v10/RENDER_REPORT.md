# BRAND-VE2R V06–V10 render evidence and V08 dark contrast repair

Goal #628 (BRAND-0); evidence for #807. Replaces the temporary captures cited on PR #818 (render report 7069906162), which were not reviewer-accessible.

**The ten PNGs below are committed in this PR under `render/` and are reviewer-accessible from GitHub. None is a temporary `/tmp` path.**

These are renders of synthetic design SVGs, not runtime screenshots. No device, TalkBack, real dp hit-box, font-scaling, IME or Android runtime validation is claimed.

## Source

- Source pack: PR #818 head `47790da7d55e3596dcf5dfbc089014d56f6c6568`, commit tree `56b9b8d28a7732cf82277fa79fd789029784476d`, pack subtree `docs/design/lapis/preflight/brand-v06-v10` = `d8949690385534ab2f4c817ac7e599381fad8884`.
- Port base: live `main` `19e4accbcef6c70adda1dbff5ef1a308a9b62818`. The pack was copied byte-for-byte from the source commit (`git checkout 47790da7 -- <dir>`), then one edit was made.
- Only change: `v08-stories.svg`, dark panel (`translate(1080 0)`) progress bar, one line.
  - track `#5A5F7A` → `#9AA0B8` (approved dark muted token): 3.35:1 → 8.09:1 against the `#000000` player surface.
  - played portion `#8C9BFF` → `#FFFFFF`: keeps it distinct from the lighter track (white vs `#9AA0B8` 2.59:1; the old pair was 2.46:1).
  - Light panel, geometry, text, states and all other SVGs are unchanged. Dark text on the player already measured: `#FFFFFF`/`#DCE1FF` on black 21:1/16.3:1 and white on `#3448E0` 6.67:1, so no text colour was edited. Ratios computed with the WCAG 2.x formula.
- V08 SVG SHA-256: `ead445c8…ceada08` (source) → `d49bc95e015b4091afdb189c515a083ac12cb9e212c2d8e415381ad9b88d050e` (repaired).

## Method

- Renderer: `@resvg/resvg-js` 2.6.2 (resvg, Rust), Node v22.22.1, Linux. Fonts: repo `app/src/main/res/font/funnel_display.ttf` and `funnel_sans.ttf` only (system fonts disabled). Scale 1.
- `render/render.mjs` (committed) does it: each sheet is 2160×2340 (light left, dark right). The script changes only the root `width/height/viewBox` to a 1080×2340 window at x=0 (light) or x=1080 (dark); every drawing element is the exact committed content. Output: `render/vNN-light.png`, `render/vNN-dark.png`.
- Reproduce: `npm i @resvg/resvg-js@2.6.2`, then `REPO=<root> RESVG_DIR=<dir with node_modules> node render.mjs <pack dir> <pack dir>/render`.
- The window crop means the 2 px divider line at x=1080 (drawn on the sheet) shows as a faint edge on the right of each light PNG and left of each dark PNG.

## Captures (all 1080 × 2340, RGBA PNG)

| Source SVG (SHA-256) | PNG | SHA-256 |
|---|---|---|
| v06-declutter-photo-dna.svg `63a04e47…59a226c` | render/v06-light.png | `9be58fced89c7f6743bba80eb8ee1d03b5e3cb44bd9b1ed9839c79fcc89f9fbe` |
| | render/v06-dark.png | `cf9abe9c3d708558506d576bff185da02c3f1b917545433d88e94762657fcd1d` |
| v07-settings-whats-new.svg `b6282a62…01ca61` | render/v07-light.png | `0b086175bbfae7262e155adb9e6802814e994944fb1595eeedc108f014f4ae1b` |
| | render/v07-dark.png | `96ba7d192223105b7d5d31f959da257c6e95f5427caf64d2cbc5d4d3f2f41606` |
| v08-stories.svg `d49bc95e…8d050e` (repaired) | render/v08-light.png | `7af4b06c29478abcc70e513cc11fdcd3ceb74fc92a4b7dc0d49ae0c0a0c87681` |
| | render/v08-dark.png | `2c556ecc931ac2967efdeb0eb17c312f5970b7519b0f446d36d608660a73f29d` |
| v09-albums.svg `aed82f39…49c8e6` | render/v09-light.png | `38bde68ee72a5a23b88a90300d5c328dbecc1bfd1b7aec9532569dc46188a79e` |
| | render/v09-dark.png | `fd4dca4d149e5f0bc422ac083ca2ba11561440e404945a6f99f5e73f1785d74c` |
| v10-selection.svg `e95645f8…cb00b6` | render/v10-light.png | `78aefc5b4828ce865c802bd6487dfab13b6f7d4975ec47c1d8baec44ab4b8a9d` |
| | render/v10-dark.png | `e3ee64fcd499c3b0bd3ecedf97526c7673d64c370176044d088edc3e3e6e8bc2` |

Full SVG hashes: V06 `63a04e47552d948c383c15705617dcf6f433cedca62c0464faf27906759a226c`, V07 `b6282a62c9461db45515cff99e1968eac3d515931175e841265870823f01ca61`, V09 `aed82f39d25022b5796948705b916ce9123fa644b30cbff0f1ca0ba69749c8e6`, V10 `e95645f86d378c110da20c967e5c9f0408ee1fac3a2394a7552ae3eccccb00b6`.

## Inspection (each PNG opened at its original 1080 × 2340 size by the seat)

Checked: clipping, overlap, legibility, state coverage, large-type presentation. All text is inside the canvas; nothing clipped at any edge; all states A/B/C and the 200 % type examples are visible in both themes.

| Frame | Result |
|---|---|
| V06 light/dark | Pass. Compare tiles with ordered sphere badge, confirm dialog with focus dot on Cancel, Undo bar, 100 %/200 % cards all legible. Dark badge `1` ring and Cancel outline visible. |
| V07 light/dark | Pass with nit 1. Toggles On/Off distinguishable, scrollbar, What's new sheet, 200 % reflow card legible. |
| V08 light | Pass with nit 3. |
| V08 dark | Repaired. Before: progress track was a dim grey line on black and the lapis played part blended into it. After: light-grey track with white played portion, clearly legible; title, time, state B card, Play control and nav pill legible. Nit 3 remains. |
| V09 light/dark | Pass with nit 1 and nit 2. Name field, cover picker, toggle, 200 % card, Create/Cancel above the keyboard block, undo strip all legible. |
| V10 light/dark | Pass. 12 numbered tiles (1–8, 97–100), confirm, success and partial-failure states legible; dark badges ring clear. |

Nits (not fixed; the task limits the diff to the V08 contrast repair):
1. Missing glyph (empty box "▯") with the Funnel fonts at the V07 "Scroll" label, the V09 name-field trailing icon and the V09 Cover B selected badge. The glyph is absent from the repo's fonts in this renderer; may differ in another renderer.
2. V09 Cover B badge and V10 tile badges overlap the sphere shape behind them (the ringed badge sits on the sphere). Intentional-looking, but it reads as a double circle.
3. V08 (both themes): the previous/pause/next control circles are drawn over the progress track (circle tops at y≈1040–1047 vs track y 1049–1059), so the track passes behind the buttons. Geometry is part of the source pack, not contrast, so left unchanged; a Design review should decide.
4. V08 dark: the player card is `#000000` on a `#000000` ground, so its edge is invisible (1.0:1); in light it is the black card. Inherent to the v3 viewer-black token; the media tile inside it still reads.

## Limitations

- Source-drawing renders by resvg, not Chromium, a browser, or an Android device; text metrics may differ slightly from other renderers.
- Contrast was computed only for the V08 dark elements named above; other frames were judged by eye against v3 tokens.
- Visual inspection was by the authoring seat, not an independent review; independent Review of both the repair and the committed captures is requested on the PR.
- Hosted check results are on the PR, not recorded here.
