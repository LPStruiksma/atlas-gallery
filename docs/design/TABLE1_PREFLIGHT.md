# The same table, every year

[Brief rev 2](https://github.com/LPStruiksma/atlas-gallery/issues/2413#issuecomment-8112207407) · [Questions from review](https://github.com/LPStruiksma/atlas-gallery/issues/2413#issuecomment-8108990198) · [Frame request](https://github.com/LPStruiksma/atlas-gallery/issues/2421)

“I want to follow one person down the years, open a photo and come back to the same place.”

These are drawings for independent review. The date leads, the portraits form one continuous table and the smaller line gives the span. There is no separate cover above the table, occasion label or attendance summary.

## Table reference

| Inspected on 27 December 2026 | What carries over | What changes and why |
| --- | --- | --- |
| [DataTables, FixedHeader with FixedColumns](https://datatables.net/examples/fixedcolumns/integration/fixedHeader.html), web demo. I inspected the nine-column table from First name through E-mail and its initialisation. It enables a fixed header and fixed columns, horizontal scrolling and a 300 px vertical viewport with paging off. I did not test touch behaviour on Android. | Keep the top and leading labels in view together so the reader can identify a cell after moving on both axes. See frame 3. | Years identify rows and names identify columns. A tap opens a photo. Sorting controls and cell borders would compete with the faces and invite a change of order. |

## Reading the frames

Each image opens at 1080 × 2340. The simulated S24+ viewport is 384 × 832 dp at 2.8125 px/dp, with 29 dp for status, 16 dp for gestures and no keyboard. The back arrow has a 48 dp target. The Collections slab is 56 dp high at normal scale. See [Editorial](EDITORIAL.md) and [One Atlas](ONE_ATLAS.md#3-house-rules-for-every-dev-brief-and-review-receipt).

### 1 · Eight years in light

[<img src="table1-preflight/01-light.png" width="384" alt="Four columns from Ada to Piet, eight rows from 2016 to 2025 on paper">](table1-preflight/01-light.png)

The 344 dp between 20 dp margins holds an 82 dp year gutter, four 64 dp squares and three 2 dp gaps. Rows start at 192 dp and repeat every 66 dp. Corners are 4 dp. The subpage title uses Funnel Display 700 at 32/36 sp with −0.045 em tracking. Four-digit years use the light weight 300 at 32 sp to fit the gutter. A 1 dp rule separates the date block from the 14 sp Funnel Sans 600 names. A long name takes one line with an ellipsis.

The four people each appear in all eight years, starting together in 2016, so name breaks the tie. A tap on Mei in 2019 opens the original. Each photo button speaks the full name and year.

### 2 · Eight years in dark

[<img src="table1-preflight/02-dark.png" width="384" alt="The same eight rows on black with light lapis years">](table1-preflight/02-dark.png)

The 64 dp crops and 82 dp gutter stay put. Black ground shows through the 2 dp gaps. Years use `#8C9BFF`, the rule uses `#24263A` and the slab uses `#3448E0`.

### 3 · Six people, scrolled both ways

[<img src="table1-preflight/03-scroll.png" width="384" alt="A sliver of Mei, then Piet, Rosa and Sam under pinned names, with 2017 partly scrolled away">](table1-preflight/03-scroll.png)

This wider example uses 80 dp squares on an 82 dp pitch. The 262 × 548 dp window is 228 dp across and 104 dp down from the start. Names travel sideways with photos and stay above the clipped 2017 row. Years travel vertically with photos and stay in the left gutter. Open Sam in 2022 and press Back to return to both offsets.

Ada, Ben, Mei and Piet precede Rosa (five years) and Sam (one). Everyone named gets a column. Order is set once on opening by most years, then earliest appearance, then name.

### 4 · Text at 200%

[<img src="table1-preflight/04-large.png" width="384" alt="Two-line date and span with Ada Meer… on two lines next to Ben">](table1-preflight/04-large.png)

The 32 sp title and years render at 64 dp and the 14 sp names at 28 dp. The year gutter grows to 154 dp. Two 94 dp cells fit with a 2 dp gap. The other columns scroll into view. The heading allows two lines before an ellipsis. TalkBack gets “Ada Meerenberg, 2016” for the first photo. The slab wraps to 110 dp.

### 5 · Three neighbouring states

[<img src="table1-preflight/05-cells.png" width="384" alt="In 2018 Ben is bare paper, Mei is loading and Piet has a broken image mark">](table1-preflight/05-cells.png)

Read across 2018 after Ben’s photo is hidden. His 64 dp space clears immediately. Mei keeps the grid’s 4 dp rounded [surface colour](../../app/src/main/java/nl/atlas/gallery/featuregrid/AtlasFeatureGrid.kt) (`#F2F3F8`). Piet has a 20 dp broken-image mark on that surface. I used the [Years player](../../app/src/main/java/nl/atlas/gallery/featurestories/YearsPlayer.kt) mark because I found no distinct error glyph in the [grid preview](../../app/src/main/java/nl/atlas/gallery/MainActivity.kt). This detail needs comparison with the intended grid mark.

### 6 · Three years

[<img src="table1-preflight/06-three.png" width="384" alt="Three consecutive years from 2016 through 2018 with paper below the last row">](table1-preflight/06-three.png)

The same 66 dp pitch ends the third row at 388 dp. No extra rows fill the space. If hiding a photo leaves fewer than three years or three people, the open page stays until exit and the Stories card goes away. With nothing left the page closes.

### 7 · Entry from Stories

[<img src="table1-preflight/07-stories.png" width="384" alt="Stories grid with Piet’s 2025 portrait on the Around 25 December card at top left">](table1-preflight/07-stories.png)

One tap on the upper-left card opens frame 1. The [Stories grid](../../app/src/main/java/nl/atlas/gallery/featurestories/AtlasStoriesScreen.kt) has 16 dp outer margins, a 12 dp column gap and 170 × 220 dp covers with 18 dp corners. The title sits 8 dp below the cover. The page headline is 52/54 sp. The example uses one distinct original for each of the 32 portraits, so the existing strip counts 32 moments.

## Reproduce

Run from the repository root on Linux with Python 3, Fontconfig, librsvg 2 and Cairo. The [renderer](../../tools/design/table1_preflight.py) uses the bundled Funnel fonts and a [generated sheet of fictional portraits](table1-preflight/source/portraits.png). It reads no gallery or network data.

```sh
python3 tools/design/table1_preflight.py
```
