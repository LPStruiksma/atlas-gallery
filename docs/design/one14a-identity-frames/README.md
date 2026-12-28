# ONE-14A (#1898) identity task-page frames

Annotated 1080 x 2340 px S24+ sheets (360 x 780 dp at 3x; hatched bands = status/nav insets, magenta boxes = 48 dp targets, notes column right). **Design only, no Kotlin.** Answers the 12:03Z preflight BLOCKING items #1, #2, #6, #8 ([preflight](https://github.com/LPStruiksma/atlas-gallery/issues/1898#issuecomment-7619806836)).

Surfaces: 01 See all faces, 02 Cover photo, 03 Same person?, 04 Rename (inline on the headline, plus the merge conflict), 05 Photos used / Choose photos (Swap person). Each has a redrawn BEFORE sheet and AFTER proposals in light, dark, 200% font (every text size scaled, content reflows and scrolls, no caps), plus keyboard-open (01, 04) and long names (inline rename at 100% and 200% with the IME open, Same person? at 200%), naming at 200% with the IME open, and named states (large 68-face group, failed images, loading, no cover, group changed, no open questions, name conflict, 12-of-12 cap).

## Honesty notes
- BEFORE frames are redrawn from source strings (file:line in each sheet), not emulator captures. AFTER frames are proposals, not app captures; exact-head emulator renders come with the build PR.
- Face-consistent set: one stock portrait (Lorem Picsum 1027, Unsplash licence) re-cropped at different zoom/offset stands in for ONE person's face group; the pair comparison uses two different crops of it; "other people" use picsum 64 / 823. No real people, no embeddings.
- Rev 2 (review 7667176347): 12-of-12 cap frame now shows 12 chosen and the rest dimmed; face crops re-centred on the face; text-action target boxes centred on their text. At 200% the inline-rename field uses the 22 sp input style (44 sp rendered) so long tokens fit.
- Keyboard-open frames collapse the 32 sp headline to a 22 sp top-bar title so face strip, name field, shortlist and primary stay above the IME.
- Shortlist = the existing "Looks like someone you know?" match list; with no matches the page shows the existing person search, never an invented ranking.
- `build-renders/` are JVM renders of the built pages with drawn stand-in faces, given to the page as the app gives them (56 dp previews). The large face there is a 228 dp square, not the frame's full-width box: a face crop is square, so a wide box would cut off forehead and chin, and its 640 px crop is sharp at that size.
- New copy (not existing strings): "Cover photo" (decided name, ONE_ATLAS 3A), "Use as cover photo", "Rename and keep both", "Merge with <name>", "People with this name", "2 can't load right now", "Question N of M", "Retry" on failed faces.

## Reproduce
```sh
python3 make_frames.py frames
NODE_PATH=$(npm root -g) node render.js frames ../../../app/src/main/res/font   # from this folder
```
PNGs are quantized to 256 colours (Floyd-Steinberg) afterwards.

## Frames
| File |
|---|
| [01-see-all-faces-before](frames/01-see-all-faces-before.png) |
| [01-see-all-faces-dark-loading](frames/01-see-all-faces-dark-loading.png) |
| [01-see-all-faces-dark](frames/01-see-all-faces-dark.png) |
| [01-see-all-faces-light-200-keyboard](frames/01-see-all-faces-light-200-keyboard.png) |
| [01-see-all-faces-light-200](frames/01-see-all-faces-light-200.png) |
| [01-see-all-faces-light-68](frames/01-see-all-faces-light-68.png) |
| [01-see-all-faces-light-keyboard](frames/01-see-all-faces-light-keyboard.png) |
| [01-see-all-faces-light-states](frames/01-see-all-faces-light-states.png) |
| [01-see-all-faces-light](frames/01-see-all-faces-light.png) |
| [02-cover-photo-before](frames/02-cover-photo-before.png) |
| [02-cover-photo-dark](frames/02-cover-photo-dark.png) |
| [02-cover-photo-light-200](frames/02-cover-photo-light-200.png) |
| [02-cover-photo-light-auto](frames/02-cover-photo-light-auto.png) |
| [02-cover-photo-light](frames/02-cover-photo-light.png) |
| [03-same-person-before](frames/03-same-person-before.png) |
| [03-same-person-dark-empty](frames/03-same-person-dark-empty.png) |
| [03-same-person-dark](frames/03-same-person-dark.png) |
| [03-same-person-light-200-longnames](frames/03-same-person-light-200-longnames.png) |
| [03-same-person-light-200](frames/03-same-person-light-200.png) |
| [03-same-person-light-changed](frames/03-same-person-light-changed.png) |
| [03-same-person-light](frames/03-same-person-light.png) |
| [04-rename-before](frames/04-rename-before.png) |
| [04-rename-dark-keyboard](frames/04-rename-dark-keyboard.png) |
| [04-rename-light-200-keyboard](frames/04-rename-light-200-keyboard.png) |
| [04-rename-light-200-longname-keyboard](frames/04-rename-light-200-longname-keyboard.png) |
| [04-rename-light-conflict](frames/04-rename-light-conflict.png) |
| [04-rename-light-keyboard](frames/04-rename-light-keyboard.png) |
| [04-rename-light-longname-keyboard](frames/04-rename-light-longname-keyboard.png) |
| [05-reference-photos-before](frames/05-reference-photos-before.png) |
| [05-reference-photos-dark](frames/05-reference-photos-dark.png) |
| [05-reference-photos-light-200](frames/05-reference-photos-light-200.png) |
| [05-reference-photos-light-choose-cap](frames/05-reference-photos-light-choose-cap.png) |
| [05-reference-photos-light](frames/05-reference-photos-light.png) |
