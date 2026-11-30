# FAV-1 preflight correction frames (#1324, for #1189)

The independent design Review of the FAV-1 sheet ([#1189 comment](https://github.com/LPStruiksma/atlas-gallery/issues/1189#issuecomment-7275458661)) opened all 31 frames and found concrete defects in a few of them. This folder redraws only the affected frames, each as its own 1080 × 2340 PNG (largest about 117 KB, so the GitHub contents API serves every file). The pinned sheet [`../fav1-1189.png`](../fav1-1189.png) (SHA-256 `fbfabb49…f5f3fc`), its generator `tools/design/fav1_preflight.py` and the split evidence in [`../fav1-1189-panels/`](../fav1-1189-panels/README.md) are unchanged; their own `--check` commands still pass.

Synthetic gradients only. This is pre-build evidence, not Android proof, and no Design: PASS is claimed. Magenta is annotation, never UI: dashed boxes are effective touch targets with their size, numbered dots are TalkBack order, and the tag at the bottom right names the navigation variant (T transitional, F final).

## What changed, by Review finding

| Review finding | Correction | Frames |
|---|---|---|
| 1, 4: A1 shows two ordinary-looking cards named Favourites; F2 at 200 % cuts the name to "Favou…" and the count to "328 p…" | The virtual entry is a full-width pinned card with the existing heart affordance on its cover and its own TalkBack name **"Favourites collection"**. The folder literally named Favourites stays an ordinary album card, TalkBack "Favourites, album". Names and counts wrap with no ellipsis. At 200 % the Albums grid becomes one full-width row per album (adaptive), so both entries read in full. Albums host header, 48 dp targets and variant rules unchanged | A1r, F2r, A4r (same cards, no pinned entry) |
| 4: B2/H2 use middle-dot counts | "328 photos and 14 videos", wrapping. Every frame that shows the page count is redrawn | B2r, H2r, B3r, B4r, B5r, C6r ("327 photos and 14 videos"), F1r (TalkBack heading) |
| 4: E2 says "Your photos are not changed" | Dropped. The failure line and the 48 dp Try again stay | E2r |
| 6, 8: C1 shows only the pale #8C9BFF filled heart, 2.6:1 on the slab | Four frames: selected white filled heart and unselected white outline heart on the current #3448E0 viewer slab, in light and dark app theme. Each frame measures the contrast from its own rendered pixels: white #FFFFFF on #3448E0 = **6.67:1** (needs 3:1). Selected semantics differ: "Remove from favourites, selected" versus "Add to favourites, not selected". Filmstrip and the other actions are the existing ones. A 3× pixel inset of the heart is drawn as annotation so the shape can be inspected | C1a, C1b, C1c, C1d; C2r keeps the consent dialog over the corrected heart |
| 5: H1/A2/E5 show More instead of the approved gear | The Collections header shows the Settings gear, annotated as inherited from the Collections host (#658/#1219). FAV-1 does not build the header | H1r, A2r, E5r |

The viewer draws from `AtlasTokens.Viewer` in both app themes (black ground, #3448E0 slab), so the light and dark C1 frames look the same apart from their annotation; both are given because the brief asks for both. The actual `GalleryViewer.kt` change is coordinated with ONE-8 #1224; this unit edits no Kotlin.

## State index

Variant T = transitional (pinned Albums card), F = final (first Collections row). SHA-256 and bytes are in [`manifest.json`](manifest.json) in full, with every corrected text line, the TalkBack names of the album entries and each heart's measured colours.

| Frame | Supersedes | Variant · theme · font | What it shows | File | SHA-256 | Bytes |
|---|---|---|---|---|---|---|
| H1r | H1 | F · light · 100 % | Favourites row unchanged; header shows the Settings gear inherited from the Collections host (#658/#1219). | [01-H1r.png](frames/01-H1r.png) | `85b1ff381d433d16…` | 103,688 |
| H2r | H2 | F · dark · 200 % | Count reads '328 photos and 14 videos' and wraps; title on its own line. | [02-H2r.png](frames/02-H2r.png) | `dcf9f53326ceff77…` | 109,329 |
| A1r | A1 | T · light · 100 % | Full-width virtual Favourites card with heart, named 'Favourites collection'; the folder named Favourites is an ordinary album card. Full names and counts, no ellipsis. | [03-A1r.png](frames/03-A1r.png) | `18737aad70aa8f51…` | 80,195 |
| A2r | A2 | F · dark · 100 % | Final: Favourites first row; inherited Settings gear in the header. | [04-A2r.png](frames/04-A2r.png) | `99547fc6cba6aa98…` | 102,340 |
| A4r | A4 | T · light · 100 % | Pinned card absent; same corrected album cards (plain 'and' counts, wrapping). | [05-A4r.png](frames/05-A4r.png) | `56dff8d04b02be7c…` | 78,153 |
| B2r | B2 | F · light · 100 % | Header Back, Search, View, More; count '328 photos and 14 videos'. | [06-B2r.png](frames/06-B2r.png) | `b665df23f25caafb…` | 113,612 |
| B3r | B3 | F · light · 100 % | Select first; count line as B2r. | [07-B3r.png](frames/07-B3r.png) | `9542901af6b3db5c…` | 112,008 |
| B4r | B4 | F · light · 200 % | Title on its own line; count wraps; icons keep 48 dp. | [08-B4r.png](frames/08-B4r.png) | `cde9b537792ea574…` | 106,763 |
| B5r | B5 | F · light · 100 % | Sort and grid size, as in any album; count line as B2r. | [09-B5r.png](frames/09-B5r.png) | `32fae97ad3f04bee…` | 82,636 |
| C1a | C1 | F · light · 100 % | White filled heart on the #3448E0 slab; 'Remove from favourites', selected. | [10-C1a.png](frames/10-C1a.png) | `9a81cd43b88589be…` | 65,227 |
| C1b | C1 | F · light · 100 % | White outline heart on the #3448E0 slab; 'Add to favourites', not selected. | [11-C1b.png](frames/11-C1b.png) | `99f3e559f173a6cf…` | 65,259 |
| C1c | C1 | F · dark · 100 % | White filled heart on the #3448E0 slab; 'Remove from favourites', selected. | [12-C1c.png](frames/12-C1c.png) | `76d170d56dfbb6d3…` | 65,206 |
| C1d | C1 | F · dark · 100 % | White outline heart on the #3448E0 slab; 'Add to favourites', not selected. | [13-C1d.png](frames/13-C1d.png) | `9c6eed11767af71f…` | 65,296 |
| C2r | C2 | F · dark · 100 % | Platform dialog over the corrected selected heart; nothing changes before Allow. | [14-C2r.png](frames/14-C2r.png) | `cac763ebf3da9a83…` | 47,002 |
| C6r | C6 | F · light · 100 % | Item gone after success; offset kept; count '327 photos and 14 videos'. | [15-C6r.png](frames/15-C6r.png) | `f0a6ec9a607f5dab…` | 114,752 |
| E2r | E2 | F · dark · 100 % | One message and one 48 dp Try again; no reassurance line. | [16-E2r.png](frames/16-E2r.png) | `5c6d7c42b8866884…` | 26,231 |
| E5r | E5 | F · dark · 200 % | Row wraps; inherited Settings gear; nothing under the slab. | [17-E5r.png](frames/17-E5r.png) | `ccccf21ab750d328…` | 84,605 |
| F1r | F1 | F · light · 100 % | Back, Search, View, More, heading with '328 photos and 14 videos', then tiles. | [18-F1r.png](frames/18-F1r.png) | `bd913a89074014d0…` | 116,682 |
| F2r | F2 | T · dark · 200 % | One full-width row per album: virtual 'Favourites collection' and the folder named Favourites both read in full; rows stop above the slab. | [19-F2r.png](frames/19-F2r.png) | `9582d4e40f68383e…` | 88,710 |

## Retained unchanged

Fifteen frames show no corrected element and stay as merged: [A3](../fav1-1189-panels/frames/05-A3.png) ([sheet crop](../fav1-1189-panels/board/panel-05-A3.png)) · [A5](../fav1-1189-panels/frames/07-A5.png) ([sheet crop](../fav1-1189-panels/board/panel-07-A5.png)) · [A6](../fav1-1189-panels/frames/08-A6.png) ([sheet crop](../fav1-1189-panels/board/panel-08-A6.png)) · [B1](../fav1-1189-panels/frames/09-B1.png) ([sheet crop](../fav1-1189-panels/board/panel-09-B1.png)) · [C3](../fav1-1189-panels/frames/16-C3.png) ([sheet crop](../fav1-1189-panels/board/panel-16-C3.png)) · [C4](../fav1-1189-panels/frames/17-C4.png) ([sheet crop](../fav1-1189-panels/board/panel-17-C4.png)) · [C5](../fav1-1189-panels/frames/18-C5.png) ([sheet crop](../fav1-1189-panels/board/panel-18-C5.png)) · [C7](../fav1-1189-panels/frames/20-C7.png) ([sheet crop](../fav1-1189-panels/board/panel-20-C7.png)) · [C8](../fav1-1189-panels/frames/21-C8.png) ([sheet crop](../fav1-1189-panels/board/panel-21-C8.png)) · [D1](../fav1-1189-panels/frames/22-D1.png) ([sheet crop](../fav1-1189-panels/board/panel-22-D1.png)) · [D2](../fav1-1189-panels/frames/23-D2.png) ([sheet crop](../fav1-1189-panels/board/panel-23-D2.png)) · [D3](../fav1-1189-panels/frames/24-D3.png) ([sheet crop](../fav1-1189-panels/board/panel-24-D3.png)) · [E1](../fav1-1189-panels/frames/25-E1.png) ([sheet crop](../fav1-1189-panels/board/panel-25-E1.png)) · [E3](../fav1-1189-panels/frames/27-E3.png) ([sheet crop](../fav1-1189-panels/board/panel-27-E3.png)) · [E4](../fav1-1189-panels/frames/28-E4.png) ([sheet crop](../fav1-1189-panels/board/panel-28-E4.png)).

A3, A5, A6, C8, E3 and E4 are Collections frames whose header still shows More; they are kept for the row state each proves (absent, video, fallback, partial grant, hidden change), and their header should be read as the inherited gear shown in H1r, A2r and E5r. Superseded originals stay in `../fav1-1189-panels/` for comparison: H1, H2, A1, A2, A4, B2, B3, B4, B5, C1, C2, C6, E2, E5, F1, F2.

## Reproduce and check

```bash
pip install Pillow==13.0.0
python3 tools/design/fav1_preflight_revision.py --check                 # invariants + byte-compare these files
python3 -m unittest discover -s tools/design/tests -p 'test_fav1*.py'    # fallback-font invariants, both generators
python3 docs/design/lapis/preflight/fav1-1189-panels/extract.py --check  # original sheet and split evidence unchanged
python3 tools/design/fav1_preflight.py --check                           # original generator invariants
python3 tools/design/fav1_preflight_revision.py                          # rewrite frames/ and manifest.json
```

The invariants assert: every frame is 1080 × 2340; every corrected name and count is drawn in full (the drawn words equal the text), with no ellipsis, no line wider than its column and nothing under the slab; no middle-dot count; exactly one virtual entry pinned first in A1r/F2r plus one physical Favourites album, with different TalkBack names; no frame mixes the T and F variants; E2r shows only the failure and Try again; H1r/A2r/E5r show the gear and no More; each C1 frame has the right filled or outline form, a white heart on #3448E0, a measured contrast of at least 3:1, matching selected semantics, the 7-item filmstrip and the existing actions; every target is at least 48 dp and inside the frame. A test also proves the check fails on a truncated count.

## Producer pixel inspection

All 19 PNGs were opened by the producing Dev seat after the last render, at full and half scale, and the C1 heart crops at full resolution. Seen in the pixels: A1r and F2r show "Favourites" and "328 photos and 14 videos" in full on the pinned card, the heart badge on its cover, and the separate "Favourites / 6 photos" album; F2r wraps the count over two lines with no clipping and stops above the slab. Camera's "2.140 photos and 96 videos" wraps to two lines at 100 %. Detail pages read "328 photos and 14 videos" (C6r "327 …"). E2r shows only "Couldn't load your favourites" and Try again. C1a/C1c show a solid white heart, C1b/C1d a white outline, on the lapis slab. H1r, A2r and E5r show the gear at the top right. Annotation placement was adjusted twice so no note covers corrected text. Independent evidence Review still has to open the pixels itself.
