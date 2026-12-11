# PINCH-FLOW-1 (#1912) design frames

Two-layer crossfading pinch over all six Pictures/album stops (1-up, ~3 and ~4 real-shape day rows, 7, 12 month, 28 year). Design brief: https://github.com/LPStruiksma/atlas-gallery/issues/1912#issuecomment-7628871121

Synthetic library: stock photos from picsum.photos (Unsplash licence), never private media. S24+ 1080x2340 at 3 px/dp, 2 dp gaps; sheets show pinch progress 0, 40, 60, 100 %. Ring = the pinched photo; circles = fingers, held still (rev 2: the photo keeps the fingers' row and glides sideways to its column).

Rebuild: `python3 make_frames.py` (PIL, DejaVu fonts), output in `out/`; the committed `frames/` are 256-colour copies.

| Sheet | Step |
|---|---|
| frames/a-1up-to-3.png | 1-up ↔ ~3 day rows |
| frames/b-3-to-4.png | ~3 ↔ ~4 day rows |
| frames/c-4-to-7.png | ~4 day rows ↔ 7 squares |
| frames/d-7-to-12.png | 7 ↔ 12 month |
| frames/e-12-to-28.png | 12 month ↔ 28 year |
| frames/f-revert-15.png | release at 15 % settles back |
| frames/g-12-to-28-edge.png | 12 ↔ 28 with the photo starting in the edge column |
