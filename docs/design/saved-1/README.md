# SAVED-1 synthetic storyboard · design evidence only

This is the design contract and evidence for [unit #779](https://github.com/LPStruiksma/atlas-gallery/issues/779), parent [SAVED-1 #578](https://github.com/LPStruiksma/atlas-gallery/issues/578), goal [#175](https://github.com/LPStruiksma/atlas-gallery/issues/175). It is **not** a production screen, implementation, emulator capture or approved design preflight. The board, manifest and generator are listed in the ledger below.

## Canonical design and reference constraints

- [Quiet Frame v3](../QUIET_FRAME.md) and [Owner intent](../../OWNER_INTENT.md) govern identity, navigation and feature parity. The one search sphere expands immediately above the bottom Pictures/Collections lapis slab; a saved search adds no tab. Preserve full AtlasSearch rather than replacing it.
- Compare the **merged, synthetic** [L5 Collections](../lapis/preflight/brand-l5-collections.png) and [L7 Search](../lapis/preflight/brand-l7-search.png) boards. Follow their real-shape photo strips, held-sphere state, two-place slab and approved lapis light/dark palette. No private Samsung or Continuum screens were inspected for this evidence.
- Source [#578 design-brief rev 1](https://github.com/LPStruiksma/atlas-gallery/issues/578#issuecomment-7055692729) for the saved-search behavior and panel specifics; [#779](https://github.com/LPStruiksma/atlas-gallery/issues/779) is the acceptance contract.
- Synthetic media only: draw fictional photographic **shapes/silhouettes with distinct real aspect ratios**, no personal photos, stock photos, externally retrieved media, copied reference graphics or map tiles.

## Geometry and styling (proposals, not device measurements)

The S24+ portrait design canvas is **1080 × 2340 px**, modelled at **384 × 832 dp**, scale **2.8125 px/dp**. Status bar **29 dp**, gesture region **16 dp**, and IME **324 dp** are explicit **assumptions to verify on device**. Every tap/overflow/chip has a >=48 dp effective target. Use 2 dp grid gap, 8 dp photo-strip corner radii, 24 dp slab radius, a white active-place pill and a sphere for loading or selection.

| Token | Light | Dark |
|---|---|---|
| Ground | #FFFFFF | #000000 |
| Mist/surface | #F2F3F8 | #14152A |
| Ink | #0E1030 | #F2F3F8 |
| Secondary ink | #5A5F7A | #9AA0B8 |
| Lapis fill | #2639C9 | #3448E0 |
| Lapis text | #2639C9 | #8C9BFF |
| On-brand | #FFFFFF | #FFFFFF |

Funnel Display for titles, Funnel Sans for controls; document source font paths, licensing and actual font SHA-256 in the manifest. Use on-brand contrast and no second accent. Out-of-palette markup may only be annotation ink, distinct from proposed UI.

## Required panels and behaviors

Render labelled **light/dark pairs** for all A–G, with at least **two 1080 × 2340 px frames at 100% light and 200% dark**, and smaller labelled comparisons with declared scale and annotation rectangles. Keep media next to visible actions, not just isolated text.

| Panel | Contract |
|---|---|
| A | Existing photo grid, bottom slab/sphere, expanded search with typed positive chips, **Not: Screenshots**, scope This screen/Whole library and reachable Save as album in keyboard-open overflow. Back once dismisses IME but keeps query. |
| B | Save sheet shows readable current query summary, editable name, Cancel/Save and duplicate-name plus failed-save states. No lost query; Back not trapped. |
| C | Collections → Albums latest-photo real-shape strips, **Saved searches** named row/count and persistent **Unsorted** row. Illustrate 0 and 1–2 assets without made-up photos or empty placeholders. Counts use plain words (“38 photos in this album”, “Saved search with 184 photos”, “1,204 photos not in any album you manage”), never dot-separated metadata. Unsorted stays listed at zero (C3). |
| D | Saved-album row opens the standard photo view at **day zoom** (justified real-aspect-ratio rows grouped by day, Sort and Zoom chips, shared Search); edit query, rename and remove-saved-album confirmation **without deleting media**. Square tiles appear only in the explicitly labelled optional month zoom (D3). A saved search with no matches stays named and says “No photos match yet.” (D4). |
| E | Facet menu Include/Exclude; selecting Exclude makes a visible **Not:** chip. Contradictory filters show zero matches with **Clear exclusion**. Semantics: OR within positive family, AND across positive families, subtract union of excluded sets. |
| F | Unsorted = media in **no user-managed album**, regardless of camera folder. Its detail uses the same day-zoom rows. Adding to a manual album removes the result from virtual Unsorted without moving the file. At zero it reads “All your available photos are in albums.” with Back and Browse Pictures at ≥48 dp (F3); this is distinct from an empty saved search (D4). |
| G | Concrete state strips: indexing with held sphere/count, permission or index unavailable with Retry, 10k+ count, 200% text/long name, TalkBack reading order, RTL, reduced-motion. |

## Observed references versus Atlas proposals (decision record, 2026-11-21)

| Source | Source evidence (not a rendering claim) | Atlas-specific proposal / deliberate deviation |
|---|---|---|
| [Aves dynamic album request](https://github.com/deckerst/aves/issues/1370) | Community issue discusses dynamic albums from filters. | Persist structured live-query facets; no assertion about Aves visual placement. |
| [Aves filtered album discussion](https://github.com/deckerst/aves/discussions/1864) | Discussion about creating a filtered collection as an album. | Save from the existing search overflow over the bottom slab, not a copied Aves toolbar. |
| [Immich no-album search](https://github.com/immich-app/immich/issues/21001) | Community issue requests “Not in any album.” | Persistent virtual Unsorted photo-led row; precise user-managed membership rule instead of a copied search filter. |
| [Material 3 SearchBar](https://developer.android.com/develop/ui/compose/components/search-bar) | Documented expandable search/suggestion pattern; version-dependent APIs. | Keep Quiet Frame search immediately above slab, not Material's conventional top position. |
| [Merged L5/L7 preflight](../lapis/preflight/README.md) | Synthetic layout grammar for photo-led Collections and expandable AtlasSearch; not runtime screenshots. | Preserve single-sphere search, white active pill, and lapis light/dark identity. |

## Deliverable and validation ledger

- [`saved-1-search-albums.png`](saved-1-search-albums.png): the board, 3480 × 13817 px, 256-colour PNG. Two full-scale 1080 × 2340 frames (A light at 100%, B1 dark at 200%) and 40 half-size frames: every panel A–G in light and dark (A, B1 duplicate name, B2 failed save, C1 Albums then Saved searches, C2 scrolled to Unsorted, C3 Unsorted at zero, D1 saved album at day zoom, D5 overflow menu, D2 remove confirmation, D3 optional month zoom, D4 saved search with no matches, E1 Include/Exclude/Remove, E2 zero matches, F1 add to album, F2 after add, F3 Unsorted empty, G1 indexing, G2 Retry, G3 200% long name with 10k+, G4 RTL with TalkBack order and reduced motion). The board is 3480 × 13817 px.
- [`manifest.json`](manifest.json): dimensions, SHA-256, per-frame theme, type scale and every touch target with its dp size, Funnel font hashes, Pillow version, reference decisions.
- `tools/design/saved1_board.py` (generator, reuses the Lapis kit read-only), `tools/design/saved1_check.py`, `tools/design/tests/test_saved1_board.py`.

```bash
python3 tools/design/saved1_board.py --font-dir DIR --finalize   # DIR holds funnel_display.ttf and funnel_sans.ttf
python3 tools/design/saved1_check.py                              # PNG vs manifest: size, SHA-256, panels, 48 dp, no fallback font
python3 -m unittest discover -s tools/design/tests               # semantics, coverage, 48 dp, determinism (fallback font)
```

Fonts are the BRAND-L2 files (`app/src/main/res/font/`, PR 720), looked up like the L5/L7 boards. The check does not regenerate the PNG: palette quantisation can differ between Pillow versions, so reproducibility is asserted by the unit tests (same frames twice give identical pixels) and the committed bytes by the manifest digest.

What the board is not: it is synthetic design evidence, not an emulator or device capture. Geometry (status 29 dp, gesture 16 dp, IME 324 dp) is assumed and must be measured on the S24+. G4 mirrors the layout for RTL but keeps Latin labels, because Funnel carries no RTL script; real RTL glyph rendering is not shown. At 200% the Save sheet drops its photo strip below the fold so Save and Cancel stay above the keyboard.
