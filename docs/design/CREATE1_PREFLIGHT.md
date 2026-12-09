# CREATE-1 · Collage and GIF from selected photos: design preflight frames

**Status:** design evidence for independent preflight of [#1596](https://github.com/LPStruiksma/atlas-gallery/issues/1596). Proposal, not a render of app code. Synthetic placeholder photos only. No product code here.

- 31 annotated sheets (rev 2, after design preflight issuecomment-7560108060: F1–F5 redrawn, richer synthetic photos, Android 14 non-linear font scaling at 200 %). Left: the S24+ portrait viewport, 1080 × 2340 px = 360 × 780 dp at 3×. Right: tap path and numbered notes.
- Magenta dashed boxes are the real 48 dp hit areas. Hatched bands are the system insets as drawn (status 36 dp, gesture navigation 24 dp); the build reads `WindowInsets`, these numbers are not hard-coded.
- Tokens from `QUIET_FRAME.md` and `ONE_ATLAS.md` on main fbeb4d4; the selection pill and More menu are drawn from `featureorganization/SamsungSelectionChrome.kt` as it is on main.
- Samsung Gallery Create was not inspected for this package. Every Samsung-specific behaviour stays **unverified**; the sheet follows the Android modal bottom sheet convention.
- Regenerate: `python3 make_frames.py OUT` (needs `scenes.py` beside it) then `node render.js OUT <path to app/src/main/res/font> 1` (Playwright, bundled Funnel fonts).

Overview: [00-overview.png](create1-preflight/00-overview.png)

| Frame | State |
|---|---|
| [01-more-menu](create1-preflight/01-more-menu.png) | Selection, More menu with Create (4 photos) |
| [02-create-sheet-2to6](create1-preflight/02-create-sheet-2to6.png) | Create sheet, 2 to 6 photos (4 selected) |
| [01-more-menu-dark](create1-preflight/01-more-menu-dark.png) | Selection, More menu with Create (4 photos) |
| [02-create-sheet-2to6-dark](create1-preflight/02-create-sheet-2to6-dark.png) | Create sheet, 2 to 6 photos (4 selected) |
| [01-more-menu-font200](create1-preflight/01-more-menu-font200.png) | Selection, More menu with Create (4 photos) |
| [02-create-sheet-2to6-font200](create1-preflight/02-create-sheet-2to6-font200.png) | Create sheet, 2 to 6 photos (4 selected) |
| [03-create-sheet-7to50](create1-preflight/03-create-sheet-7to50.png) | Create sheet, 7 to 50 photos (12 selected) |
| [04-collage-2](create1-preflight/04-collage-2.png) | Collage page, 2 photos, default layout |
| [04-collage-3](create1-preflight/04-collage-3.png) | Collage page, 3 photos, default layout |
| [04-collage-4](create1-preflight/04-collage-4.png) | Collage page, 4 photos, default layout |
| [04-collage-4-dark](create1-preflight/04-collage-4-dark.png) | Collage page, 4 photos, default layout |
| [04-collage-4-font200](create1-preflight/04-collage-4-font200.png) | Collage page, 4 photos, default layout |
| [04-collage-5](create1-preflight/04-collage-5.png) | Collage page, 5 photos, default layout |
| [04-collage-6](create1-preflight/04-collage-6.png) | Collage page, 6 photos, default layout |
| [05-swap-before](create1-preflight/05-swap-before.png) | Swap: long-press a cell (4 photos) |
| [06-swap-drag-over](create1-preflight/06-swap-drag-over.png) | Swap: dragging over the destination |
| [07-swap-after](create1-preflight/07-swap-after.png) | Swap: after release |
| [08-gif-preview](create1-preflight/08-gif-preview.png) | GIF page, 12 photos, preview with Speed |
| [08-gif-preview-dark](create1-preflight/08-gif-preview-dark.png) | GIF page, 12 photos, preview with Speed |
| [08-gif-preview-font200](create1-preflight/08-gif-preview-font200.png) | GIF page, 12 photos, preview with Speed |
| [08-gif-preview-landscape](create1-preflight/08-gif-preview-landscape.png) | GIF page, photo 1 is landscape |
| [09-saving-collage](create1-preflight/09-saving-collage.png) | Saving collage, progress and Cancel |
| [09-saving-collage-dark](create1-preflight/09-saving-collage-dark.png) | Saving collage, progress and Cancel |
| [09-saving-collage-font200](create1-preflight/09-saving-collage-font200.png) | Saving collage, progress and Cancel |
| [10-saving-gif](create1-preflight/10-saving-gif.png) | Saving GIF, progress and Cancel |
| [11-saved-collage](create1-preflight/11-saved-collage.png) | Saved: viewer opens the new collage |
| [11-saved-gif](create1-preflight/11-saved-gif.png) | Saved: viewer opens the new gif |
| [12-error-low-storage](create1-preflight/12-error-low-storage.png) | Error: not enough space |
| [12-error-low-storage-dark](create1-preflight/12-error-low-storage-dark.png) | Error: not enough space |
| [12-error-low-storage-font200](create1-preflight/12-error-low-storage-font200.png) | Error: not enough space |
| [13-cancelled](create1-preflight/13-cancelled.png) | Cancelled |
