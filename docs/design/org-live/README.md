# ORG-LIVE #1788 · living albums · pre-build design frames (Editorial C)

Drawn frames for [#1788](https://github.com/LPStruiksma/atlas-gallery/issues/1788) (signature idea 12, living albums). They answer the BLOCKING design preflight [7595530166](https://github.com/LPStruiksma/atlas-gallery/issues/1788#issuecomment-7595530166) and the corrective brief [7608139191](https://github.com/LPStruiksma/atlas-gallery/issues/1788#issuecomment-7608139191). This folder is design only and holds no app code. The Codex source (`editorial-c-evidence.html`, `CODEX_TASK.md`) and `EVIDENCE_STATUS.md` stay as history; these PNGs supersede the HTML mock phones.

Start from the overviews: [`00-overview-light.jpg`](00-overview-light.jpg), [`00-overview-dark.jpg`](00-overview-dark.jpg), [`00-overview-font200.jpg`](00-overview-font200.jpg). Each sheet in [`frames/`](frames/) is 2020 × 2340 px: the phone at 1080 × 2340 px (360 × 780 dp at 3×, Galaxy S24+) on the left and a notes column on the right. Magenta is annotation only: numbered callouts, dashed touch targets drawn at their real dp size, and hatched system insets. [`MANIFEST.json`](MANIFEST.json) lists every frame with its state, route, theme, font scale, measured pixel size, the photos it uses (Picsum ids), every touch target in dp (all ≥ 48 dp; the smallest per frame is in `min_target_dp`) and a sha256.

## State matrix

19 states × light and dark at 100 %, plus 12 states × light and dark at 200 %: 62 sheets.

| # | State | Route | 200 % |
|---|---|---|---|
| 01 | Albums, More open, New album | Collections → Albums → More | yes |
| 02 | New album sheet: name + kind (Album / Living album), keyboard open | tap New album | yes |
| 03 | Draft, zero rules: Choose a rule (Save disabled) | Choose rules | yes |
| 04 | Rule search with keyboard open, Back stack | tap the search field, type "da" | yes |
| 05 | Preview, one rule (Daan, 862) | tap Daan | yes |
| 06 | Saved living album "Daan by the water" (Daan AND Water), 38 photos, "3 added this week", one pin (Bo) | Save → Albums → the album | yes |
| 07 | Edit rules, three kinds, Either / Together, live count | tap Edit rules | yes |
| 08 | One rule, zero matches ("No matching photos yet") | trip album made in advance | yes |
| 09 | 10.248 matches | rule "June to August, any year" | |
| 10 | Pinned non-matching photo, "Added to album" | viewer or selection → Add to album | |
| 11 | Select a matching photo to remove (shared selection bar) | long-press | |
| 12 | Removed, snackbar with Undo, 38 → 37 | tap Remove | yes |
| 13 | A rule is unavailable ("This rule is unavailable", Retry, Edit rules) | category index missing | yes |
| 14 | Limited photo access ("Choose more photos") | Android partial grant | |
| 15 | No photo access ("Allow access") | denied or revoked | |
| 16 | Updating ("Updating album", held-sphere arc, last result stays) | rescan or rule change | |
| 17 | Update failed ("Couldn't update this album", real reason, Retry) | resolver or index error | |
| 18 | Long name, three rules, wrapped headline | long name | yes |
| 19 | Albums after Save: living card with "Living, 3 new" | Back | yes |

File names are `<state>-<light|dark>[-font200].png`.

## Design decisions

- **One whole, no new surface (R-SCOPE-02).** The entry is the live Albums More → New album, and the live New album sheet gains a kind choice next to the name. Rules live in one shared sheet ("Choose a rule" / "Edit rules") that uses the Search chip vocabulary of FIND-COMBO #1757. A living album is a normal album card and a normal album page. There is no second hub, banner, dialog or wizard.
- **Editorial C page grammar.** Funnel Display 700 52/54 sp headline, count on its baseline in Funnel Display 500 22 sp, 1 dp rule under the head, one hero (≥ 3 photos) up to 228 dp, then justified real-shape rows with 2 dp gaps and 4 dp radius. Sheets use 32/36 sp titles.
- **Accent discipline.** One lapis action per screen: Save (draft), Edit rules (saved album), Choose rules or Save rules (sheets), Retry or Allow access (states). "Living album" and the living mark are ink-secondary, because a kind is not an active state. The slab and the selection sphere are the live lapis ones.
- **Rule logic you can see.** Chips of one kind are OR, different kinds are AND. Two or more people need an explicit choice: Either (default) or Together. The chip text says which ("Mila or Daan" / "Mila and Daan").
- **Truthful counts.** Counts are real totals from the index (Dutch thousands dot as elsewhere in Atlas). "N added this week" shows only when computed from durable first-seen times. Limited access counts only what Atlas can see and keeps the rest of the membership. A missing rule never matches everything: frame 13 shows only the pinned photo.
- **Pins and removals.** Adding a photo by hand pins it (white pin mark on the tile; it stays when rules change). Removing a matching photo records an exclusion, with Undo in the one shared snackbar. No file is ever copied, moved or deleted, so no Android dialog appears.
- **Suggestions without invented confidence.** The first People row is labelled "recently used" and ordered by last use. Search finds every person, group, place, thing and date in one list. "38 More" opens the full A to Z list in the same sheet.
- **Copy.** Living album, Fills itself from rules, Choose rules, Choose a rule, Edit rules, Save rules, Either, Together, No matching photos yet, This rule is unavailable, Updating album, Couldn't update this album, Added to album, Removed from album, Undo, Choose more photos, Allow access, Living, 3 new. No taglines on pages; the only explanatory line is in the New album chooser, where a choice needs it.

## Token and type map

| Role | Light | Dark | Where |
|---|---|---|---|
| ground (paper) | `#FBFBF8` | `#000000` | page, sheet (dark sheet `#0B0C16` to separate from the scrimmed page) |
| ink | `#0E1030` | `#F2F3F8` | headline, chip text, rows |
| ink-secondary | `#5A5F7A` | `#9AA0B8` | count, eyebrow, sub lines, living mark |
| rule | `#E3E4EC` | `#24263A` | 1 dp line under the head and above results |
| brand-text | `#2639C9` | `#8C9BFF` | the one text action (Save, Edit rules) |
| brand-fill | `#2639C9` | `#3448E0` | primary buttons, slab, selection sphere, Either segment |
| Headline | Funnel Display 700, 52/54 sp, −0.045 em | | album and Albums titles |
| Count | Funnel Display 500, 22 sp | | on the headline baseline, or under it when it doesn't fit |
| Sheet title | Funnel Display 700, 32/36 sp | | Choose a rule, Edit rules, New album |
| Body and chips | Funnel Sans 400/600, 12–16 sp | | chips 14 sp 600, 36 dp visible, 48 dp target |
| Geometry | 20 dp sides, 4 dp photo radius, 2 dp gaps, 22 dp sheet corners, 24 dp slab | | |

Fonts are the app's own `funnel_display.ttf` and `funnel_sans.ttf` (variable weight), used both to render and to measure text in the generator.

## Observed references (read 2026-12-11)

| Source | What the page establishes | Atlas adaptation | Deliberate difference |
|---|---|---|---|
| [Compose bottom sheets](https://developer.android.com/develop/ui/compose/components/bottom-sheets) | `ModalBottomSheet` with `onDismissRequest`; state via `rememberModalBottomSheetState()`, `show`/`hide`. The page says nothing about swipe, Back, scrim or IME. | The rule sheet and New album sheet are `ModalBottomSheet`s; dismissal goes through `onDismissRequest`. | Back and IME behaviour in frame 04 is Atlas's own contract, not claimed from this page. |
| [Compose search bar](https://developer.android.com/develop/ui/compose/components/search-bar) | `SearchBar` with `inputField`, `expanded`, results in `content`; picking a result sets `expanded = false`. | The search field inside the rule sheet expands to results; picking one adds the chip and collapses. | Search lives inside the sheet, not as a page-level bar, so the album name stays visible. |
| [Google Photos: create and edit albums](https://support.google.com/photos/answer/6128849) | Albums can "automatically add photos" of chosen face groups; with several people, "any photo containing either person" is added; stopping keeps existing photos; removed items stay in the library. | Same mental model for people (Either is the default) and for Remove (album only, never the file). | Atlas adds Together, dates and categories, combines kinds with AND, keeps removals as exclusions across rescans, and runs on the phone with no cloud. |
| [Apple Photos (Mac): Smart Albums](https://support.apple.com/guide/photos/create-smart-albums-pht6d60ca71/mac) | Conditions (category, is / is not, criteria); match "any" or "all"; membership is rule-only (the page gives no way to add or remove one photo by hand). | Rule chips per kind, like conditions. | Atlas fixes the logic (OR within a kind, AND across kinds) instead of one global any/all, and supports hand pins and removals. |

## Deviations from the design target

The Editorial target is [`signature-ideas/editorial/12-living-albums.jpg`](../signature-ideas/editorial/12-living-albums.jpg); the older [`signature-ideas/12-living-albums.jpg`](../signature-ideas/12-living-albums.jpg) is pre-C and not used.

- The target puts a full-bleed photo with a rounded paper sheet over it. These frames use the Editorial page grammar (§1, §3): headline first, then one hero inside the 20 dp margins, as on every other Editorial page.
- The target's eyebrow "Living album" is lapis. Here it is ink-secondary with a living mark, so lapis stays on the one active action (craft bar 5).
- The target's first chip is filled ink. Here all rule chips share one quiet fill, so no chip looks selected when none is.
- The target's album is "Daan at the sea" with "Beach or sea". These frames use "Daan by the water" and "Water", so every caption matches what the photos show (lakes and sea; craft bar 2).
- The target used a different stock man in each tile. Here Daan is one recognisable person on every frame (see Photos below).
- The headline wraps to two lines at 52 sp on a 360 dp phone (measured with the real font). The target fit it on one line by drawing it smaller.

## Build contract (for after Design: PASS)

- Ledger: a collection kind plus a versioned typed rule (AST) stored as data in `atlas_collections.db`, v1-additive; the `atlas-collections` manifest still decodes (#1587 goldens). Members = (rule matches ∪ pins) − exclusions, by MediaRef identity.
- Evaluation reuses the shared scoped facet resolver of FIND-COMBO #1757 (slice 2 for categories). JVM tests at 150k (search budget) and 250k rows, timing logged.
- Pins survive rule edits; exclusions survive rescans and restarts; export and restore with ORG-7. MediaStore rows and bytes unchanged.
- "N added this week" only from durable first-seen times. Unavailable rule: show the error state, never match all, keep pins.
- Rollback: revert the feature PR; manual albums are unaffected.

## Reproduce

```
cd docs/design/org-live
python3 make_frames.py frames
NODE_PATH=$(npm root -g) node render.js frames ../../../app/src/main/res/font
```

Then quantize to 256 colours with Floyd–Steinberg dither (PIL) to keep the repository small; the SVG sources are regenerated by the first command and are not committed.

Photos: licence-clean Lorem Picsum stock (Unsplash licence), copied into [`photos/`](photos/) at 700–1000 px; ids are in `PHOTOS` in `make_frames.py` and per frame in `MANIFEST.json`.

**Cast, one look per person on every frame (craft bar K 2, fixed after Review [7631657163](https://github.com/LPStruiksma/atlas-gallery/pull/1917#issuecomment-7631657163)):**
- **Daan** is the dark-haired man in a dark jacket, always seen from behind by the water: Picsum 883 (hero, cover and portrait), 447, 473 and 661. Every Daan tile, chip and suggestion uses only these four shots; the `-close` and `-face` entries are tighter crops of the same files (a second frame of the same moment), never another person.
- **Mila** is the long-haired blonde woman: Picsum 777 (portrait and coast photos), 778, 646.
- **Bo** the black dog (237) is the hand-added, non-matching photo (pinned): no Daan, no water.
- Mum and Dad (129) and Sanne (65) appear only as suggestion portraits. Places and summer landscapes have no people.

All counts and dates are synthetic. The keyboard is a synthetic Gboard-like drawing, 296 dp including the gesture inset, not measured on a device.

## Slices 2 and 3 (shipped, #1788)

- **Slice 2: folder, category and type rules.** The rule sheet gains Folders (most photos first, the place a photo's file lives), Categories (the ones Search start offers for this library: Favourites, Screenshots, This month in earlier years, Largest files) and Type (Photos, Videos). Each chip lands in the same field a Search chip uses and is evaluated by the one search engine (`searchWithFacets`), so a rule and a search with the same chips show the same photos: folders OR, kinds AND, one category and one type as in Search. Typed words in the sheet's field also find folders, categories and types. Rule JSON stays `v: 1`: new conditions `folders`, `category`, `media`; an older Atlas keeps them as unsupported (rule unavailable, never everything); slice-1 rules decode unchanged.
- **Slice 3: Save as living album from a search.** Search with chips (and a named person's page search) offers "Save as living album" next to Clear filters. It opens New album with only the living kind and a name from the chips, then the same rule sheet already holding the search's chips. It is offered only when a rule can mean exactly the search: not with typed words, people from the older reviewed catalogue, a face count, or "this person and (A or B)".
- **Proof of persistence.** `LivingAlbumsProcessRelaunchTest` runs in the emulator upgrade job as three instrumentation runs with `adb shell am force-stop` between seed and verify: a category album, a saved search (category + Photos) with one removal and one pin, and a folder album each show exactly their photos in a new OS process. At 200% text the Search actions "Save as living album" and "Clear filters" wrap onto their own lines (`SearchSaveLivingLargeTextJvmTest`).
- **Not in these slices.** GPS places and scene (Find similar) categories: the shared search engine has no place or scene facet yet, so a rule cannot match them the way Search does. They come with that engine work.
