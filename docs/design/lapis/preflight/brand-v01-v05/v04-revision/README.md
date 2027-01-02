# V04 revision (#1496): person page and profile picture, corrected evidence

Synthetic pre-build proposals, not Android screenshots. Answers the BLOCKING [V04 design preflight](https://github.com/LPStruiksma/atlas-gallery/issues/788#issuecomment-7432594454) (items 1, 6, 8) for parent #788. This folder is additive and isolated: the shared pack in `../states/v04/` and `../render/` is unchanged; the panels below supersede its V04 panels for preflight.

Each panel is the 1080 x 2340 app viewport at native size plus a grey annotation board (1540 x 2340 total). Orange dashed boxes are proposed 48 dp hit bounds drawn at their exact size (the #1530 fix: no 2 px inset); orange numbers are the proposed TalkBack focus order. 3 px/dp, the 76 px status and 84 px nav insets, 200% nonlinear type and the 280 dp keyboard are assumptions, not measurements.

Parity sources, all on main `af654a0b`: [PersonPageScreen.kt](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageScreen.kt), [PersonPageRoute.kt](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt), [PersonFaceCoverChooser.kt](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonFaceCoverChooser.kt), [PeopleDiscoveryHost.kt `choosePersonCover`](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PeopleDiscoveryHost.kt#L2363-L2379), [AtlasTimelineGallery.kt](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/featuregrid/AtlasTimelineGallery.kt#L612-L618). Line numbers in the panels refer to that commit.

## Finding map

| Preflight finding | Where it is answered |
|---|---|
| 1. Person page drops the visible portrait; no before/after feedback | 01 page before (automatic cover) → 02 chooser tap → 03 page after (chosen face 3 visible); 04 → 05 reset to automatic. Portrait kept as a 120 dp real face crop with the 22 dp secondary radius (v3: people are not arbitrary circles), source [Screen L308-L315](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageScreen.kt#L308-L315), [Route L385-L386](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt#L385-L386). |
| 1. Keep the timeline's square and real-ratio stops and selection | 01/03/05 show the LARGE square stop and keep it across the chooser (a dialog over the page); the board lists the 3/4/7/12/28 stops and the #527 real-ratio rows ([Screen L186-L208](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageScreen.kt#L186-L208)). Selection: 12. |
| 2 / 3. Async save, failed save, reset, Back | 02 (one tap, save off the main thread, closes only on true: [Route L473-L481](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt#L473-L481)), 05 (reset, [L482-L489](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt#L482-L489)), 06 (false: chooser stays, stored selection stays, no message today and none added), 03 (Back/Close: [L490](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt#L490)). |
| 6. Permission or grant change | 06 board: `choosePersonCover` returns false when the display epoch is stale, the chooser is removed when epoch or facts vanish ([Route L469](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt#L469)), the page closes when the person is gone ([L173-L174](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt#L173-L174)). Existing outcomes only. |
| 6. Unavailable/decoding crop made non-focusable (parity change) | 07: neutral person glyph on mist, still focusable and clickable with the same label ([Chooser L83-L92](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonFaceCoverChooser.kt#L83-L92), fallback [Route L502-L515](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt#L502-L515)). Old panel f is superseded. |
| 6. Zero-photo result not drawn | 09: `PersonPageMedia(emptyList(), emptyMap())` ([Route L176-L186](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt#L176-L186)) → "0 photos" + existing "No photos yet". |
| 6 / 8. Loading (items == null) separate, held sphere, no invented progress | 08: no count line (unknown), the v3 held sphere on its arc replaces the 28 dp spinner ([Screen L179-L186](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageScreen.kt#L179-L186)); no number. |
| 6. 200% long-name page and chooser | 10 (name wraps in full; proposal over today's 1-line ellipsis), 11 (chooser has no name; title and Use automatic wrap). Dialog at 200%: 17. |
| 6. Compact removal selection with 48 dp confirm/cancel | 12: Cancel + "2 selected", sphere-marked picks, Remove from this person on the 64 dp bar with a 48 dp target. No confirm dialog exists ([Route L451-L466](https://github.com/LPStruiksma/atlas-gallery/blob/af654a0b7d4b893d963259f47433b89ab105d508/app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt#L451-L466)) and none is added. |
| 8. Redundant 3 dp lapis tile outline | 04 (and 11): removed; selection is the lapis sphere + 2 dp white halo, announced "Selected profile picture". Keyboard focus is a separate 3 dp ink ring (04, face 4). |
| 8. Lift 200 ms and reduced motion in this flow | 02: tapped tile rises 2 dp, sphere arrives from below over 200 ms (orange ghost); remove-animations cuts at once. |
| 8. v3 typography and solid fields | All panels: 38/44 sp Funnel Display titles, plain counts. 16/17: the name field is solid (no thin lapis outline); focus shows as the lapis caret. |
| 5 (brief). Exact hit bounds, focus order, insets | Every panel; `render/check-geometry.mjs` result in [geometry.json](geometry.json). |

Superseded old panels: a → 01/03/05, b → 13, c → 14 (zero photos now 09), d → 04, e → 15, f → 07, g → 16, h → 17. All eight old panels used the inset `hit()` rects (140 px); every bound here is exact.

## Panels

| State | Light | Dark |
|---|---|---|
| 01-page-before-automatic-cover | [PNG](panels/01-page-before-automatic-cover-light.png) / [SVG](panels/01-page-before-automatic-cover-light.svg) | [PNG](panels/01-page-before-automatic-cover-dark.png) / [SVG](panels/01-page-before-automatic-cover-dark.svg) |
| 02-chooser-pick-lift | [PNG](panels/02-chooser-pick-lift-light.png) / [SVG](panels/02-chooser-pick-lift-light.svg) | [PNG](panels/02-chooser-pick-lift-dark.png) / [SVG](panels/02-chooser-pick-lift-dark.svg) |
| 03-page-after-choose | [PNG](panels/03-page-after-choose-light.png) / [SVG](panels/03-page-after-choose-light.svg) | [PNG](panels/03-page-after-choose-dark.png) / [SVG](panels/03-page-after-choose-dark.svg) |
| 04-chooser-custom-selected | [PNG](panels/04-chooser-custom-selected-light.png) / [SVG](panels/04-chooser-custom-selected-light.svg) | [PNG](panels/04-chooser-custom-selected-dark.png) / [SVG](panels/04-chooser-custom-selected-dark.svg) |
| 05-page-after-reset | [PNG](panels/05-page-after-reset-light.png) / [SVG](panels/05-page-after-reset-light.svg) | [PNG](panels/05-page-after-reset-dark.png) / [SVG](panels/05-page-after-reset-dark.svg) |
| 06-chooser-save-failed | [PNG](panels/06-chooser-save-failed-light.png) / [SVG](panels/06-chooser-save-failed-light.svg) | [PNG](panels/06-chooser-save-failed-dark.png) / [SVG](panels/06-chooser-save-failed-dark.svg) |
| 07-chooser-crop-fallback | [PNG](panels/07-chooser-crop-fallback-light.png) / [SVG](panels/07-chooser-crop-fallback-light.svg) | [PNG](panels/07-chooser-crop-fallback-dark.png) / [SVG](panels/07-chooser-crop-fallback-dark.svg) |
| 08-page-loading | [PNG](panels/08-page-loading-light.png) / [SVG](panels/08-page-loading-light.svg) | [PNG](panels/08-page-loading-dark.png) / [SVG](panels/08-page-loading-dark.svg) |
| 09-page-zero-photos | [PNG](panels/09-page-zero-photos-light.png) / [SVG](panels/09-page-zero-photos-light.svg) | [PNG](panels/09-page-zero-photos-dark.png) / [SVG](panels/09-page-zero-photos-dark.svg) |
| 10-page-200-long-name | [PNG](panels/10-page-200-long-name-light.png) / [SVG](panels/10-page-200-long-name-light.svg) | [PNG](panels/10-page-200-long-name-dark.png) / [SVG](panels/10-page-200-long-name-dark.svg) |
| 11-chooser-200 | [PNG](panels/11-chooser-200-light.png) / [SVG](panels/11-chooser-200-light.svg) | [PNG](panels/11-chooser-200-dark.png) / [SVG](panels/11-chooser-200-dark.svg) |
| 12-remove-selection | [PNG](panels/12-remove-selection-light.png) / [SVG](panels/12-remove-selection-light.svg) | [PNG](panels/12-remove-selection-dark.png) / [SVG](panels/12-remove-selection-dark.svg) |
| 13-menu | [PNG](panels/13-menu-light.png) / [SVG](panels/13-menu-light.svg) | [PNG](panels/13-menu-dark.png) / [SVG](panels/13-menu-dark.svg) |
| 14-no-name-same-person | [PNG](panels/14-no-name-same-person-light.png) / [SVG](panels/14-no-name-same-person-light.svg) | [PNG](panels/14-no-name-same-person-dark.png) / [SVG](panels/14-no-name-same-person-dark.svg) |
| 15-chooser-one-automatic | [PNG](panels/15-chooser-one-automatic-light.png) / [SVG](panels/15-chooser-one-automatic-light.svg) | [PNG](panels/15-chooser-one-automatic-dark.png) / [SVG](panels/15-chooser-one-automatic-dark.svg) |
| 16-name-dialog-ime | [PNG](panels/16-name-dialog-ime-light.png) / [SVG](panels/16-name-dialog-ime-light.svg) | [PNG](panels/16-name-dialog-ime-dark.png) / [SVG](panels/16-name-dialog-ime-dark.svg) |
| 17-name-dialog-200-long | [PNG](panels/17-name-dialog-200-long-light.png) / [SVG](panels/17-name-dialog-200-long-light.svg) | [PNG](panels/17-name-dialog-200-long-dark.png) / [SVG](panels/17-name-dialog-200-long-dark.svg) |

Overview (25% scale, not native): [panels/overview.png](panels/overview.png). Render facts per panel: [panels/render-index.json](panels/render-index.json).

## Reproduce

From the repository root (Node 22, Playwright Chromium, optional Pillow for 256-colour PNGs):

```
node docs/design/lapis/preflight/brand-v01-v05/v04-revision/render/build.mjs
node docs/design/lapis/preflight/brand-v01-v05/v04-revision/render/check-geometry.mjs
node docs/design/lapis/preflight/brand-v01-v05/v04-revision/render/png.mjs
```

Results on this branch: `wrote 34 panels`; `34 panels, 146 hit bounds, smallest 144 x 144 px, failures: 0`; `rendered 34 PNGs; fonts loaded in 34; panels with clipped text: 0`. SVG output is byte-identical on a second build. Negative control: the same check on the old `../states/v04/*.svg` reports `16 panels, 74 hit bounds, smallest 140 x 140 px, failures: 142` (inset 140 px bounds, unnamed rects, neighbours 4 px apart).

No generator errors occurred. Inputs are synthetic shapes from `../render/lib.mjs` and the bundled Funnel fonts; no private photos or real faces.

## Not claimed

No Android runtime result, no design PASS. Insets, IME, 200% type, TalkBack and motion timing stay with the #788 implementation after an independent preflight PASS and the L2 #720 / V03 #787 dependencies.
