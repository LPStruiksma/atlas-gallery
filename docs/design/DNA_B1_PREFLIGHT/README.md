# DNA-B1 editorial pre-build redraw

Docs-only design evidence for [#1198](https://github.com/LPStruiksma/atlas-gallery/issues/1198), responding to the [blocking preflight](https://github.com/LPStruiksma/atlas-gallery/issues/1198#issuecomment-7569416903) and [Strategy direction](https://github.com/LPStruiksma/atlas-gallery/issues/1198#issuecomment-7569810113). **Not actual app behaviour or Android verification.** The app's bulk action remains unimplemented pending a new independent Design: PASS.

## State matrix

The generator proposes each of 11 states in **light, dark, and 100%/200% font**: `header`, `review`, `expanded`, `empty`, `checking`, `progress`, `first-stop`, `later-stop`, `verify-stop`, `unknown`, `done`. Output naming: `<state>-<light|dark>-<100|200>.svg` (44 frames). Each SVG has a 1080 × 2340 phone region plus an 880 px right-hand notes column. Notes are not screen UI.

Source: `python3 make_editorial_frames.py [output directory]`. Rendering is intended through the existing WORLD-START `render.js` with the app's Funnel Sans / Funnel Display. The old 16 legacy frames and `generate.js`/manifest remain historical, not approved evidence. **This seat could not run Node/Playwright or render/view screenshots.** The generated SVGs are review candidates rather than a preflight PASS. They use the existing committed Lorem Picsum / Unsplash-licensed imagery in `../world-start-1777/photos/`, and Android 14-inspired nonlinear font scaling, not linear doubling.

## Design contract

- Atlas Editorial: paper ground, ink headline in Funnel Display, lapis for the one primary action and selection sphere; no fake mountain thumbnails or on-screen fixture IDs.
- The frozen manifest stays a safety/data model, not a 248-row default review. One photographic group tile summarizes all 248 selected copies and its keeper/protected members; tap to expand. Protected and kept copies are distinct and never selected.
- Header action and the single Atlas review precede any Android Trash consent. At most 200 distinct selected URIs are passed in each Android-owned round; the interface says only that Android may ask again.
- Before consent cancellation means zero changes. Later cancellation or changed media stops requests but retains earlier verified Trash changes. An ambiguous MediaStore result is named unknown and never counted as success.
- `Done` explicitly returns to refreshed Exact copies; outcome screens retain a photo anchor. Bottom action remains above gesture inset; verify 48 dp targets and 100%/200% wrapping against actual Compose runtime before implementation acceptance.

## Caveats for independent design review

These are **source-only compositions**: the generator and resulting frames must be rendered with bundled fonts, visually examined at full size, and checked for overflow at 200% in both themes. Real device/hosted-emulator frames and verified MediaStore outcomes remain required by #1198. No runtime permission, Trash or destructive media operation is performed by these files. The photo fixture group is synthetic; it does not depict owner media.
