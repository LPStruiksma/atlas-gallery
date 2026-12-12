# ONE-14 (#1800) fold comparison frames

Five before/after pairs for the folds in [`../FOLD_INVENTORY.md`](../FOLD_INVENTORY.md), drawn as annotated S24+ sheets (1080 × 2340 px = 360 × 780 dp at 3x, notes column to the right; magenta marks and hatched insets are annotation only). Design only: no app code.

**Before** frames are redrawn from the current source strings and shapes named in the inventory, not emulator captures. **After** frames are proposals in Atlas Editorial (direction C, [`EDITORIAL.md`](../EDITORIAL.md)): paper ground, Funnel Display headline and rule, ink on paper, lapis only on the active control, 48 dp targets, no tagline copy.

| File | Fold | Brief |
|---|---|---|
| `frames/01-people-all-faces-{before,after}.png` | See all faces dialog to a Faces task page | ONE-14A #1898 |
| `frames/02-visual-search-index-{before,after}.png` | Visual search index dialog to a Help and diagnostics section | ONE-4 #1213 |
| `frames/03-ai-edit-prompts-{before,after}.png` | Recent prompts dialog to a Prompts page with Suggestions | ONE-14B #1899 |
| `frames/04-keep-or-delete-resume-{before,after}.png` | Resume dialog to the review landing | ONE-14C #1900 |
| `frames/05-people-sort-{before,after}.png` | Sort sheet to the anchored order line (dropdown open) | SORT-UI #1797 |

Each sheet also has its `.svg` source.

## Honesty notes

- Photos are Lorem Picsum stock (Unsplash licence): ids 1027, 64, 823, 1005, 1011, 399 (portraits), 177, 235, 164, 49, 287, 10, 244, 28, 116, 308. The three faces in frames 01 stand in for one group; they are different people because stock offers no same-person set. Names and counts in frames 05 are stand-ins; recent prompts in frame 03 are invented, suggestion chips are the real `AiEditSuggestions` list.
- Frame 05 follows the SORT-UI brief (key opens a dropdown, direction part flips). Exact copy and key set belong to #1797.
- Settings rows in frame 02 are real Settings/diagnostic entry names from the inventory; their order here is illustrative.

## Reproduce

```sh
python3 make_frames.py frames
NODE_PATH=$(npm root -g) node render.js frames ../../../app/src/main/res/font   # from this folder
```

PNGs are quantized to 256 colours (PIL, no dither) to keep the folder small.
