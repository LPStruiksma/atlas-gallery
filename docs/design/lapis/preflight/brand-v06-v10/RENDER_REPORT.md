# BRAND-VE2 V06–V10 render evidence and V07–V09 corrections

Goal #628 (BRAND-0); evidence for #807. Replaces the temporary captures cited on PR #818 (render report 7069906162), which were not reviewer-accessible.

**The ten PNGs below are committed in this PR under `render/` and are reviewer-accessible from GitHub. None is a temporary `/tmp` path.**

These are renders of synthetic design SVGs, not runtime screenshots. No device, TalkBack, real dp hit-box, font-scaling, IME or Android runtime validation is claimed.

## Original port in [#2355](https://github.com/LPStruiksma/atlas-gallery/pull/2355)

- Source pack: PR #818 head `47790da7d55e3596dcf5dfbc089014d56f6c6568`, commit tree `56b9b8d28a7732cf82277fa79fd789029784476d`, pack subtree `docs/design/lapis/preflight/brand-v06-v10` = `d8949690385534ab2f4c817ac7e599381fad8884`.
- Port base: live `main` `19e4accbcef6c70adda1dbff5ef1a308a9b62818`. The pack was copied byte-for-byte from the source commit (`git checkout 47790da7 -- <dir>`), then one edit was made.
- Only change: `v08-stories.svg`, dark panel (`translate(1080 0)`) progress bar, one line.
  - track `#5A5F7A` → `#9AA0B8` (approved dark muted token): 3.35:1 → 8.09:1 against the `#000000` player surface.
  - played portion `#8C9BFF` → `#FFFFFF`: keeps it distinct from the lighter track (white vs `#9AA0B8` 2.59:1; the old pair was 2.46:1).
  - Light panel, geometry, text, states and all other SVGs are unchanged. Dark text on the player already measured: `#FFFFFF`/`#DCE1FF` on black 21:1/16.3:1 and white on `#3448E0` 6.67:1, so no text colour was edited. Ratios computed with the WCAG 2.x formula.
- V08 SVG SHA-256: `ead445c8…ceada08` (source) → `d49bc95e015b4091afdb189c515a083ac12cb9e212c2d8e415381ad9b88d050e` (repaired).

## Corrections for [#807](https://github.com/LPStruiksma/atlas-gallery/issues/807)

The [independent findings](https://github.com/LPStruiksma/atlas-gallery/pull/2355#issuecomment-8053747929) refer to the [merged baseline](https://github.com/LPStruiksma/atlas-gallery/tree/d6642eead59a2bddea9fb89fde562c3be8a96ed4/docs/design/lapis/preflight/brand-v06-v10/render). The same renderer reproduced all ten baseline PNGs byte for byte. Only V07–V09 changed.

V08 State A previously placed the circles at y=1040–1120 across the track at y=1049–1059. Both players now end at y=1177 instead of 1129. Moving the controls down 40 px leaves 21 px clear above Pause and 28 px above Previous and Next. The white played segment remains 257 of 883 px (00:18 / 01:02).

WCAG 2.x contrast for solid colours on the black player (`#000000`), excluding antialiased edges:

| Theme | Track on black | Played on black | Played vs track | Elapsed on black | Control icon on lapis |
|---|---|---|---|---|---|
| Light | `#5A5F7A` 3.35:1 → `#9AA0B8` 8.09:1 | `#8C9BFF` 8.25:1 → `#FFFFFF` 21:1 | 2.46:1 → 2.59:1 | `#DCE1FF` 16.26:1 | `#FFFFFF` on `#3448E0` 6.67:1 |
| Dark | `#9AA0B8` 8.09:1 | `#FFFFFF` 21:1 | 2.59:1 | `#DCE1FF` 16.26:1 | `#FFFFFF` on `#3448E0` 6.67:1 |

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
| v07-settings-whats-new.svg `75adf3b7…84f60d` | [render/v07-light.png](render/v07-light.png) | `61cfe179723f04763a4a7ec8859c20abe26b786132ec3c61fd20755f533f18d9` |
| | [render/v07-dark.png](render/v07-dark.png) | `078e575fc12f84f05906a9b983f63356b040729bb30503fdc64cb0938f505e6f` |
| v08-stories.svg `f056aaf5…d9b632` | [render/v08-light.png](render/v08-light.png) | `f339bbb62c9889fe01b50b1b4732765039c77f6f5a719daa5e3cd60430805293` |
| | [render/v08-dark.png](render/v08-dark.png) | `9ded63f81d572dd45d621d21eba040d6627a37ad90dc829ce9ffeb7c7361c83e` |
| v09-albums.svg `4fc3d942…685e4b` | [render/v09-light.png](render/v09-light.png) | `cc3617ff53288c7880df6a1cd0a8fd6dbf63889d372738c2861f50f1d25123ac` |
| | [render/v09-dark.png](render/v09-dark.png) | `c67991c588119f586640af8de04cf4368a1cc1cff6ad849bf1bd9451468a43b5` |
| v10-selection.svg `e95645f8…cb00b6` | render/v10-light.png | `78aefc5b4828ce865c802bd6487dfab13b6f7d4975ec47c1d8baec44ab4b8a9d` |
| | render/v10-dark.png | `e3ee64fcd499c3b0bd3ecedf97526c7673d64c370176044d088edc3e3e6e8bc2` |

Full SVG hashes: V06 `63a04e47552d948c383c15705617dcf6f433cedca62c0464faf27906759a226c`, V07 `75adf3b7ba56781cf2e0805a6d28040e82b7a1d76a0b13e3a75244d57284f60d`, V08 `f056aaf5fde382730a3cc93a0e06bf8e39f71afbe894591ad8b0ef17f1d9b632`, V09 `4fc3d942f838821b53d902b0e984959bf520c043d2342e926d15bd96a7685e4b`, V10 `e95645f86d378c110da20c967e5c9f0408ee1fac3a2394a7552ae3eccccb00b6`.

## Inspection (each PNG opened at its original 1080 × 2340 size by the seat)

Inspected all six changed captures at native size. No clipped text, missing-glyph boxes or obscured controls. V06 and V10 retain the original inspection below.

| Frame | Result |
|---|---|
| V06 light/dark | Pass. Compare tiles with ordered sphere badge, confirm dialog with focus dot on Cancel, Undo bar, 100 %/200 % cards all legible. Dark badge `1` ring and Cancel outline visible. |
| V07 light/dark | A drawn arrow replaces the empty box beside Scroll. It clears the first row. Switch labels, scrollbar, sample What's new sheet and 200% example remain visible. |
| V08 light/dark | Both segments run uninterrupted above all three controls. Elapsed time, paused frame, Play, unavailable message and named slab alternatives remain legible. |
| V09 light/dark | Vector checks replace both empty boxes. The name check clears the text and the white check fits inside Cover B’s haloed sphere. Hidden, large type and Undo remain visible. Cancel/Create end 192 px above the assumed IME. |
| V10 light/dark | Pass. 12 numbered tiles (1–8, 97–100), confirm, success and partial-failure states legible; dark badges ring clear. |

The V09 and V10 badges still sit over circles in the abstract artwork. The V08 dark player edge blends into the black ground (1:1). The played/remaining boundary is below 3:1, so retain the numeric time cue and check progress perception in child review. See [remaining state gaps](STATE_MATRIX.md#preflight-gaps).

## Limitations

- Source-drawing renders by resvg, not Chromium, a browser, or an Android device; text metrics may differ slightly from other renderers.
- Additional light/dark contrast ratios are 6.26:1 / 8.09:1 for the Scroll arrow on ground, 7.55:1 / 7.05:1 for the field check on mist and 8.36:1 / 6.67:1 for the white check on lapis. Other elements were inspected visually.
- Visual inspection was by the authoring seat, not an independent review; independent Review of both the repair and the committed captures is requested on the PR.
- Hosted check results are on the PR, not recorded here.
