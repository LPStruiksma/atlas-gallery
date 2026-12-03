# FAV-1 preflight panels, one file each (#1315, for #1189)

The merged FAV-1 sheet [`../fav1-1189.png`](../fav1-1189.png) (3480 × 18369, 1.8 MB, SHA-256 `fbfabb49…f5f3fc`, from #1287 at `edab7a05`) came back as an empty body from a connector base64 fetch ([#1189 comment](https://github.com/LPStruiksma/atlas-gallery/issues/1189#issuecomment-7273070787)). The GitHub contents API returns base64 only for files up to 1 MB, so a 1.8 MB sheet arrives with no content. This folder carries the same evidence in files of at most about 120 KB. Nothing is redrawn or redesigned, and the original sheet is unchanged.

| Folder | What it is |
|---|---|
| `frames/NN-CODE.png` | Each annotated device frame at full 1080 × 2340, from a re-render that is byte-identical to the pinned sheet, saved with the generator's own `save()` (256-colour palette, no dither) |
| `board/panel-NN-CODE.png` | Lossless crop of the pinned sheet (same palette, no resample): panel title, caption and frame exactly as placed. Grid panels are the sheet's half scale |
| `board/section-*.png` | Lossless crops of every part of the sheet that is not a frame: header, legend, six tables, two notes, footer |
| `manifest.json` | Per file SHA-256, bytes, pixel size and mode; per panel the source rectangles on the sheet, scale, variant, title and caption |
| `extract.py` | The helper that makes all of the above and the `--check` that proves it |

## Reproduce

```bash
pip install Pillow==13.0.0
python3 docs/design/lapis/preflight/fav1-1189-panels/extract.py --check   # rebuild in memory, compare every byte
python3 docs/design/lapis/preflight/fav1-1189-panels/extract.py           # rewrite the files
```

`extract.py` stops unless the pinned sheet has SHA-256 `fbfabb49b56cb3e411cc0a1d55d905013bcea636cee21948ba57e362e5f5f3fc` **and** the unchanged generator `tools/design/fav1_preflight.py` with the bundled Funnel fonts re-renders it byte for byte. It then proves each frame is the one on the sheet: scaled exactly as the sheet scales it, every pixel inside the 1 px outline the sheet strokes over the frame edge equals the unquantized re-render at the recorded rectangle. The remaining difference against the pinned sheet (mean at most 4.1 of 255 per channel, `frame_vs_pinned_sheet` in the manifest) is only the sheet-wide 256-colour palette and that outline.

Rectangles are `[x0, y0, x1, y1]` in sheet pixels, x1/y1 exclusive.

## State index

Variant is the frame's navigation variant from the generator: T transitional (pinned Albums card), F final (first Collections row).

| Panel | Variant | Title | Caption on the sheet | Files |
|---|---|---|---|---|
| H1 | F | Collections · Favourites first · light · 100 % | Variant F. Favourites row: name, count, latest date, four latest favourites at real shape (one video with duration). Two taps from the slab. | [frame](frames/01-H1.png) · [sheet crop](board/panel-01-H1.png) |
| H2 | F | Favourites page · dark · 200 % | Normal album page: Back, Search, View, More; title on its own line so it fits at 200 %; square grid with month header; slab unchanged. | [frame](frames/02-H2.png) · [sheet crop](board/panel-02-H2.png) |
| A1 | T | Albums with pinned card (T) | Transitional: virtual Favourites card first, existing card layout; the folder named Favourites is a separate normal album. | [frame](frames/03-A1.png) · [sheet crop](board/panel-03-A1.png) |
| A2 | F | Collections (F) · dark | Final: Favourites first row; other rows as L5. | [frame](frames/04-A2.png) · [sheet crop](board/panel-04-A2.png) |
| A3 | F | No favourites (F) | Row absent; nothing else moves in. | [frame](frames/05-A3.png) · [sheet crop](board/panel-05-A3.png) |
| A4 | T | No favourites (T) | Pinned card absent; Albums unchanged. | [frame](frames/06-A4.png) · [sheet crop](board/panel-06-A4.png) |
| A5 | F | Video only (F) | Two video frames at real shape with durations. | [frame](frames/07-A5.png) · [sheet crop](board/panel-07-A5.png) |
| A6 | F | Video only, no frame (F) | Text fallback in the strip slot; no fake thumbnail. | [frame](frames/08-A6.png) · [sheet crop](board/panel-08-A6.png) |
| B1 | F | One photo | Single tile, count '1 photo'. | [frame](frames/09-B1.png) · [sheet crop](board/panel-09-B1.png) |
| B2 | F | Many · light | Header Back, Search, View, More; 4-column grid. | [frame](frames/10-B2.png) · [sheet crop](board/panel-10-B2.png) |
| B3 | F | More menu | Select first; nothing else that is a place or Settings. | [frame](frames/11-B3.png) · [sheet crop](board/panel-11-B3.png) |
| B4 | F | Many · light · 200 % | Title on its own line; icons keep 48 dp. | [frame](frames/12-B4.png) · [sheet crop](board/panel-12-B4.png) |
| B5 | F | View sheet | Sort and grid size, as in any album. | [frame](frames/13-B5.png) · [sheet crop](board/panel-13-B5.png) |
| C1 | F | Viewer heart | Filled heart = favourite, read as selected. | [frame](frames/14-C1.png) · [sheet crop](board/panel-14-C1.png) |
| C2 | F | Android consent | Platform dialog; nothing changes before Allow. | [frame](frames/15-C2.png) · [sheet crop](board/panel-15-C2.png) |
| C3 | F | Selection | All 3 are favourites, so the action is Unfavourite. | [frame](frames/16-C3.png) · [sheet crop](board/panel-16-C3.png) |
| C4 | F | Cancelled | Deny/Back: unchanged, still selected, no message. | [frame](frames/17-C4.png) · [sheet crop](board/panel-17-C4.png) |
| C5 | F | Failure | One message above the bar; state unchanged; no success claim. | [frame](frames/18-C5.png) · [sheet crop](board/panel-18-C5.png) |
| C6 | F | Just unfavourited | Item gone after success; offset kept; count 327. | [frame](frames/19-C6.png) · [sheet crop](board/panel-19-C6.png) |
| C7 | F | Last item removed | Page stays with No favourites and Back. | [frame](frames/20-C7.png) · [sheet crop](board/panel-20-C7.png) |
| C8 | F | Back from empty page | Collections without the row, same offset. | [frame](frames/21-C8.png) · [sheet crop](board/panel-21-C8.png) |
| D1 | F | Search · keyboard | Favourites chip AND Photos AND 'beach'; IME open. | [frame](frames/22-D1.png) · [sheet crop](board/panel-22-D1.png) |
| D2 | F | Search · results | IME closed; 7 matches; slab back. | [frame](frames/23-D2.png) · [sheet crop](board/panel-23-D2.png) |
| D3 | F | No matches · dark | Clear filters keeps the query. | [frame](frames/24-D3.png) · [sheet crop](board/panel-24-D3.png) |
| E1 | F | Loading | Held sphere and plain text. | [frame](frames/25-E1.png) · [sheet crop](board/panel-25-E1.png) |
| E2 | F | Error · dark | One 48 dp Try again. | [frame](frames/26-E2.png) · [sheet crop](board/panel-26-E2.png) |
| E3 | F | Partial grant | Only selected-photos favourites. | [frame](frames/27-E3.png) · [sheet crop](board/panel-27-E3.png) |
| E4 | F | Hidden album change · dark | Count and strip drop hidden items. | [frame](frames/28-E4.png) · [sheet crop](board/panel-28-E4.png) |
| E5 | F | Collections · dark · 200 % | Row wraps; nothing under the slab. | [frame](frames/29-E5.png) · [sheet crop](board/panel-29-E5.png) |
| F1 | F | TalkBack and targets | Back, Search, View, More, heading with counts, then tiles. | [frame](frames/30-F1.png) · [sheet crop](board/panel-30-F1.png) |
| F2 | T | Albums (T) · dark · 200 % | Pinned card wraps its two lines; rows stop above the slab. | [frame](frames/31-F2.png) · [sheet crop](board/panel-31-F2.png) |

## Tables, notes and legend

| Part | File | Sheet rectangle |
|---|---|---|
| header | [board/section-00-header.png](board/section-00-header.png) | [0, 0, 3480, 426] |
| heroes-legend | [board/section-01-heroes-legend.png](board/section-01-heroes-legend.png) | [2300, 426, 3420, 917] |
| table-1-navigation | [board/section-08-table-1-navigation.png](board/section-08-table-1-navigation.png) | [0, 12837, 3480, 13523] |
| table-2-state-matrix | [board/section-09-table-2-state-matrix.png](board/section-09-table-2-state-matrix.png) | [0, 13523, 3480, 14829] |
| table-3-source-pointers | [board/section-10-table-3-source-pointers.png](board/section-10-table-3-source-pointers.png) | [0, 14829, 3480, 15693] |
| table-4-reference | [board/section-11-table-4-reference.png](board/section-11-table-4-reference.png) | [0, 15693, 3480, 16349] |
| table-5-tokens | [board/section-12-table-5-tokens.png](board/section-12-table-5-tokens.png) | [0, 16349, 3480, 17035] |
| table-6-mock-vs-runtime | [board/section-13-table-6-mock-vs-runtime.png](board/section-13-table-6-mock-vs-runtime.png) | [0, 17035, 3480, 17597] |
| notes-1-open-questions | [board/section-14-notes-1-open-questions.png](board/section-14-notes-1-open-questions.png) | [0, 17597, 3480, 17921] |
| notes-2-obligations | [board/section-15-notes-2-obligations.png](board/section-15-notes-2-obligations.png) | [0, 17921, 3480, 18259] |
| footer | [board/section-16-footer.png](board/section-16-footer.png) | [0, 18259, 3480, 18369] |

The six grid section titles (A Entry, B Favourites page, C Mark and unmark, D Search filter, E Loading/error/access, F Accessibility and 200 %) are text only; their rectangles are in `grid_title_rects`.

## Not claimed

This is transport of existing pre-build evidence. It is not a design PASS and not Android proof. #1189 still needs an independent brief-bound design preflight PASS and hosted exact-head emulator evidence. All imagery is the generator's synthetic gradients.
