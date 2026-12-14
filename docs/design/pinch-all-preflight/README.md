# PINCH-ALL #1643: pre-build frames

Pinch to resize the People, Albums and picker grids, like the photo grid. These frames answer the BLOCKING design preflight r3a (issue #1643, comment 7574647473): real annotated S24+ 1080 × 2340 frames of every pinch step on People, Albums and the pickers, in light, dark and 200% font, each step with its View-sheet twin (the accessible route that needs no gesture), drawn in the Editorial look ([`../EDITORIAL.md`](../EDITORIAL.md)).

**Docs only. No app code changes here.** Building starts only after an independent design preflight passes.

Each frame is 2040 × 2340 px. The phone screen is the left 1080 px (360 × 780 dp at 3×); notes are on the right. Magenta is annotation only (finger points, direction and focal mark on the two pinch frames, and the numbered notes).

## Step ladders

| Screen | Steps (portrait) | Default | Gesture | View sheet | Remembered |
|---|---|---|---|---|---|
| People home | 2 · 3 · 4 · 5 across (Large, Medium, Small, Smallest) | 3 (today's layout) | yes | Tile size section | own key, per screen, across restarts |
| Albums home | 2 · 3 · 4 across (Large, Medium, Small) | 3 (closest to today's 96 dp adaptive grid on S24+) | yes | Tile size section | own key |
| Merge with picker | follows People step | n/a | no | no | reads the People key |
| Hidden people | follows People step | n/a | no | no | reads the People key |
| External picker, People tab | follows People step | n/a | no | no | reads the People key |

Per step, People and Albums:

| Across | Gap | Name | Count line |
|---|---|---|---|
| 2 | 16 dp | Funnel Sans 600, 16 sp, up to 2 lines | "1,066 photos" / "642 items" |
| 3 | 12 dp | 600, 14 sp, up to 2 lines | "1,066 photos" / "642 items" |
| 4 | 10 dp | 600, 13 sp, 1 line | number only, "1,066" |
| 5 (People only) | 8 dp | 600, 12 sp, 1 line | dropped |

Portraits and album covers are squares with 4 dp corners. Editorial (§ Page grammar 6) says portraits are rounded squares, not circles, so the "circles" in the issue body are drawn as rounded squares.

## Behaviour shown and annotated

1. **Gesture.** During a pinch, only the grid scales live around the midpoint between the fingers; the title, top bar and slab stay still. Past 1.25× the grid snaps one step bigger, and below 0.8× one step smaller. Each snap gives one light haptic tick, the same as the photo grid. Releasing before a threshold springs back with no tick. At the ends of the ladder a further pinch does nothing and gives no tick.
2. **Anchor.** The tile under the fingers keeps its screen position after the snap: Noor in `people-pinch-3to2-*`, Yosemite in `albums-pinch-3to4-*`.
3. **No accidental opens.** A pinch never opens a tile: a tap counts only when one finger went down and up with no second pointer. One-finger scrolling is unchanged; a second finger landing mid-fling stops the fling and starts the pinch.
4. **Albums reorder.** Long-press needs one still finger for the long-press timeout. A second finger cancels it and starts a pinch instead, and while a drag-reorder is running, pinch is ignored.
5. **Persistence.** One stored step per screen (People and Albums), separate from the photo grid's density. It is restored across restarts.
6. **Accessible twin.** The View action in each top bar opens the shared ONE-2 View sheet with a single **Tile size** section, using the same steps as the pinch. A choice applies at once; there is no Apply button. Back, close, scrim tap or a downward drag closes the sheet, and focus returns to View. TalkBack reads each row as "Medium, 3 across, selected, 2 of 4". The grid also exposes **Bigger** and **Smaller** custom accessibility actions.
7. **200% font.** Above 150% font, 3 across is the densest step offered on every screen. At 4 and 5 across a 24 sp name no longer fits a column ("Ruben" becomes "Ru…"). A saved 4 or 5 *shows* as 3 but stays stored, and comes back when the font size drops. In the View sheet, Small and Smallest are left out (TalkBack: "of 2"). Names hyphenate (Compose `Hyphens.Auto`) instead of ellipsizing a single long word. When "642 items" does not fit, the count falls back to the number.
8. **Landscape and unfolded.** Each step keeps its tile width: 2 → 4, 3 → 6, 4 → 8 across on a 780 dp window, so a step means the same size everywhere. This is noted, not drawn.
9. **Pickers.** Merge with (today `GridCells.Fixed(3)` in `PersonPageScreen.kt`), Hidden people and the external picker People tab read the People step and have no gesture of their own. They are short single-choice tasks, and a pinch there would compete with the choice. Frames show People set to Small (4 across).

Not in scope and not drawn: Stories (`GridCells.Fixed(2)`) and the face-search results (`GridCells.Adaptive(104.dp)`). The issue lists them under the finding, but item 4 of Done names only Merge with, Hidden and the picker People tab. Strategy should confirm whether they stay fixed.

## Frames (`frames/`)

| Scene | Light | Dark | 200% light | 200% dark |
|---|---|---|---|---|
| People 2 across | `people-2-light` | `people-2-dark` | n/a | n/a |
| People 3 across | `people-3-light` | `people-3-dark` | `people-3-light-font200` | `people-3-dark-font200` |
| People 4 across (200%: saved 4 shown at 3) | `people-4-light` | `people-4-dark` | `people-4-light-font200` | `people-4-dark-font200` |
| People 5 across | `people-5-light` | `people-5-dark` | n/a (not offered) | n/a |
| People View twin, per step | `people-{2,3,4,5}-view-light` | `people-{2,3,4,5}-view-dark` | `people-{3,4}-view-light-font200` | `people-{3,4}-view-dark-font200` |
| People pinching out 3 → 2 | `people-pinch-3to2-light` | `people-pinch-3to2-dark` | n/a | n/a |
| Albums 2 / 3 / 4 across | `albums-{2,3,4}-light` | `albums-{2,3,4}-dark` | `albums-{2,3}-light-font200` | `albums-{2,3}-dark-font200` |
| Albums View twin, per step | `albums-{2,3,4}-view-light` | `albums-{2,3,4}-view-dark` | `albums-3-view-light-font200` | `albums-3-view-dark-font200` |
| Albums pinching in 3 → 4 | `albums-pinch-3to4-light` | `albums-pinch-3to4-dark` | n/a | n/a |
| Merge with (People at 4) | `merge-with-4-light` | `merge-with-4-dark` | `merge-with-4-light-font200` | `merge-with-4-dark-font200` |
| Hidden people (People at 4) | `hidden-4-light` | `hidden-4-dark` | `hidden-4-light-font200` | n/a |
| Picker People tab (People at 4) | `picker-people-4-light` | `picker-people-4-dark` | `picker-people-4-light-font200` | n/a |

There are 56 frames. Each has a `.png` and its `.svg` source.

## Proof the build will owe (from the issue)

- A JVM test for the step ladder: thresholds, clamping at the ends, the clamp above 150% font that keeps the stored step, and persistence per screen.
- An emulator journey that pinches People and Albums and reads the column count, plus a run through the View sheet.
- Viewed renders of each step.

## Rebuild

```
python3 make_frames.py frames && sh render.sh frames
```

This needs Pillow and headless Chromium. Fonts are the app's own Funnel TTFs (`app/src/main/res/font`). PNGs are quantized to 256 colours with Floyd–Steinberg dithering, as in the TRASH-1 and ORG-LIVE frames.

**Photos.** All are Lorem Picsum stock (Unsplash licence). Portraits `f<id><x>.jpg` are square crops of Picsum id `<id>`. Album covers are copies from `../org-live/photos`. All names and counts are synthetic, and each person uses the same portrait on every frame.
