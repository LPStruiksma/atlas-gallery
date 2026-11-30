# FAV-1 synthetic preflight: audit (#1283, for #1189)

**What this is:** pre-build design evidence for [FAV-1 #1189](https://github.com/LPStruiksma/atlas-gallery/issues/1189), produced by [#1283](https://github.com/LPStruiksma/atlas-gallery/issues/1283). It is a mockup, not Android proof, and claims no Design: PASS. #1189 still needs an independent, brief-bound design preflight PASS on this sheet before any implementation, and hosted exact-head Android renders before merge.

| File | Role |
|---|---|
| [fav1-1189.png](fav1-1189.png) | The sheet: 2 full-scale hero frames, 29 half-scale state frames, 7 tables and notes |
| [fav1-1189-manifest.json](fav1-1189-manifest.json) | Size, SHA-256, panel codes, font hashes, Pillow version (dedicated; the shared `manifest.json` is untouched) |
| [`tools/design/fav1_preflight.py`](../../../../tools/design/fav1_preflight.py) | Deterministic generator and `--check` invariants (reuses `lapis_kit`, `lapis_screens`, `lapis_board` without editing them) |
| [`tools/design/tests/test_fav1_preflight.py`](../../../../tools/design/tests/test_fav1_preflight.py) | 11 layout invariants on a fallback-font render |

## Reproduce

```bash
pip install Pillow                                   # rendered with Pillow 13.0.0
python3 tools/design/fav1_preflight.py               # Funnel fonts from app/src/main/res/font/
python3 tools/design/fav1_preflight.py --check       # render in memory, run every invariant
python3 -m unittest tools.design.tests.test_fav1_preflight
sha256sum docs/design/lapis/preflight/fav1-1189.png
```

Result at commit time: `fav1-1189.png` is 3480 × 18369 px, palette PNG, SHA-256 `fbfabb49b56cb3e411cc0a1d55d905013bcea636cee21948ba57e362e5f5f3fc`. Two consecutive renders produced byte-identical files. Every device frame is asserted to be 1080 × 2340 before it is placed (31 frames). The whole `tools/design/tests` suite (121 tests) passes. Review fix (PR #1287 receipt): D1/D2 results now follow the selected kind chip (Photos selected, so no video badge), checked by `--check` and `test_search_results_match_the_selected_kind`; the Search slab highlights no place.

## Two navigation variants, never mixed

- **T, transitional** (BRAND-L5 #658 absent): a pinned virtual Favourites card first in the existing Albums grid (A1, F2). Collections has no Favourites row.
- **F, final** (L5 / ONE-5 #1219 present): Favourites is the first Collections row with an authorized real-shape recent strip (H1, A2). The Albums grid has no Favourites card.

Each frame carries a magenta `variant T` or `variant F` tag in the gesture-inset band. `--check` fails if a frame draws both, if a T frame draws the row, if an F frame draws the card, or if Favourites is not the first row. A1 also shows a physical folder literally named Favourites as an ordinary album, so the typed virtual route stays distinct from any path.

## Brief coverage (from the #1283 Done list)

| Brief item | Panels |
|---|---|
| No favourites (entry absent) | A3 (F), A4 (T) |
| One photo / video-only / many | B1 / A5, A6 (text fallback, no fake thumbnail) / H1, H2, A1, A2, B2 |
| Normal detail with View, More, Select, search | B2 (Back, Search, View, More), B3 (More: Select first), B5 (View sheet) |
| Viewer and selection toggles | C1, C2 (Android consent, schematic), C3 |
| Cancellation and failure without false success | C4 (silent, selection kept), C5 (one message above the bar) |
| Just-unfavourited stable scroll | C6 (nearest surviving item takes the slot, rows above unchanged, count −1) |
| Last-item empty detail and Back | C7, C8 |
| Explicit Favourites filter with other filters, keyboard, no matches | D1 (IME open, Favourites AND Photos AND text), D2, D3 (Clear filters keeps the query) |
| Loading / error / retry | E1, E2 |
| Partial grant / hidden-album change, no stale thumbnail | E3, E4 |
| Dark and 200 % font | H2, A2, B4, E5, F2 |
| 48 dp targets, TalkBack, insets, slab, IME | F1 and every frame (dashed targets, numbered focus dots, inset bands); D1 |

## What the seat inspected

I opened the rendered pixels at full and half scale, section by section, and fixed what I found before committing: an annotation tag colliding with header icons, the 200 % Albums title running under its icons and card names overflowing into the next column (now fitted and ellipsised, with a new `--check` rule), a video badge wider than its strip item, reversed chip-row order in Search, and notes printed over photos (now on white annotation cards). The final render shows no clipped text, no row under the slab, and all targets of at least 48 dp.

## Open questions for the design Review

1. **Viewer heart contrast (C1).** On main, the filled heart uses `AtlasTokens.Colors.Viewer.Favourite` (#8C9BFF) on the #3448E0 action slab (`AtlasTokens.kt:77`, `GalleryViewer.kt:1103-1105`). That is 2.6:1, below the WCAG 1.4.11 3:1 minimum for non-text contrast. White would give 6.7:1. This is an existing runtime fact: Review decides whether #1189 changes it or leaves it to ONE-8 #1224.
2. **Failure message host (C5).** ONE_ATLAS asks for one snackbar above the slab. Main still shows a Toast. #1189 may keep the Toast until ONE-2 #1210 lands; either way no success message is shown.
3. **Selection wording (C3).** "Unfavourite" when every selected item is a favourite. ONE-1 #1208 owns the final wording.

## Not claimed

No emulator, device or Android runtime proof. The insets (status 29 dp, gesture 16 dp, keyboard 324 dp) are assumptions. The consent dialog is schematic, because its wording belongs to Android. Counts and strip contents are illustrative. Only synthetic gradients are used: no photo, MediaStore item, private archive link or Samsung screenshot.
