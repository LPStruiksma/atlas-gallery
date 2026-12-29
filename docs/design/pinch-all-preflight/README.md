# PINCH-ALL (#1643): pre-build design frames, brief r3b

Pinch to resize the People and Albums pages, with the shared View sheet as the non-gesture twin.

- Brief: [PINCH-ALL-r3b](https://github.com/LPStruiksma/atlas-gallery/issues/1643#issuecomment-7852801368), extends [r3a](https://github.com/LPStruiksma/atlas-gallery/issues/1643#issuecomment-7572792480).
- Answers preflight [r3a BLOCKING](https://github.com/LPStruiksma/atlas-gallery/issues/1643#issuecomment-7574647473) items 1 (primary task shown), 5 (View entry), 6 (states) and 8 (identity).
- Replaces PR #2057, whose frames drew the superseded 2-5 circle ladder.

Frames are synthetic design drawings (not app captures): S24+ phone at 1080 x 2340 px (360 x 780 dp at 3x) on the left, notes on the right. Magenta is annotation only: numbered callouts, dashed 48 dp targets drawn at real size, hatched system insets, and a dashed line for the same-ID anchor. Each frame exists in light and dark; the ones marked 200 % also at 200 % text.

| Frame | What it shows | 200 % |
|---|---|---|
| 01-people-expanded | Today's People rows, unchanged default; one View icon beside Search, More last | yes |
| 02-people-pinch-in | Pinch in over Ravi; anchor line = Ravi's row top | |
| 03-people-crossfade | Mid-gesture: Expanded fades over Compact, both on the anchor; reduced motion swaps in one frame | |
| 04-people-compact | Compact two-across roster; Ravi's tile top on the same line; "Add name" target | yes |
| 05-people-view-sheet | Shared AtlasViewSheet: Tile size Expanded / Compact | yes |
| 06-people-long-unnamed | Long names wrap, unnamed groups | yes |
| 07-people-scan | Find people running, status line with held-sphere arc | |
| 08-people-loading | Placeholders in the current stop's shape | |
| 09-people-none | No people yet | |
| 10-people-one | One person | |
| 11-people-search-keyboard | Search "mi" with keyboard; pinch off while typing | |
| 12-people-landscape | Compact in landscape (four across), label stays "Compact" | |
| 13-albums-large | A2, anchor Family through the change from Medium | |
| 14-albums-medium | A3, default (what main's 96 dp adaptive grid gives) | yes |
| 15-albums-small | A4 | |
| 16-albums-view-sheet | View sheet: Large / Medium / Small | yes |
| 17-albums-hold-reorder | Hold-to-reorder unchanged; pinch and reorder exclude each other | |
| 18-talkback-order | Focus order, custom action mirroring the pinch | |

Overviews: `00-overview-light.jpg`, `00-overview-dark.jpg` (phone areas only).

Picker People tab and the Merge with picker are sequenced after this PASS (brief r3b item 4).

## Rebuild

```
python3 make_frames.py frames
cd frames && NODE_PATH=$(npm root -g) node ../render.js . ../../../../app/src/main/res/font
```

`render.js` prints any failure in full and exits non-zero. PNGs are then quantized to 256 colours with Floyd-Steinberg dither (PIL) to keep the PR small. Photos: Lorem Picsum stock (Unsplash licence) in `photos/`; names and counts are synthetic. Helpers come from `docs/design/trash-1-preflight/make_frames.py`.
