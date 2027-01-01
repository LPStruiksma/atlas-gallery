# One Atlas + Editorial conformance map

Every component of Atlas must follow **both** the One Atlas structure ([`ONE_ATLAS.md`](ONE_ATLAS.md): two places and search, menus hold actions only, one View sheet, one message lane, one confirm, one name per concept, Settings gear in Collections) **and** the Atlas Editorial look ([`EDITORIAL.md`](EDITORIAL.md)).

Owner words (Lukas, 2026-12-13 21:03Z): "we really need to ensure that every component of the app conforms to both of those. So we have a structure that we understand and that is intuitive for the user, and a coherent and consistent, beautiful look."

This map gives each component its owning unit for each part. A component without a unit is a gap: file one, or amend the nearest unit. Overlays (dialogs, sheets, menus, toasts) are listed one by one in [`FOLD_INVENTORY.md`](FOLD_INVENTORY.md); here they appear as families. States are as of 2026-12-13. Live state is on the issues, so update a row whenever its unit changes state.

**Rule for UI PRs** (house rule 10 in the [polish checklist](../product/DESIGN_POLISH_CHECKLIST.md#house-rules-one-atlas)): name the row or rows you touch. Don't move a component away from either column. A new component gets a row in the same PR.

## Shared foundations

| Component | Structure (One Atlas) | Look (Editorial) |
|---|---|---|
| Tokens, type and shapes (paper, rule, 52 sp headline, 4 dp tiles) | n/a | EDITORIAL-0 [#2027](https://github.com/LPStruiksma/atlas-gallery/issues/2027) and EDITORIAL-0B [#2044](https://github.com/LPStruiksma/atlas-gallery/issues/2044), done (paper ground, `Rule` role, `Radii.PhotoTile` 4 dp, 52 / 32 sp ink headlines on every shared-header screen) |
| Shared page header and title | ONE-2 [#1210](https://github.com/LPStruiksma/atlas-gallery/issues/1210) | EDITORIAL-0 #2027 built the component (`AtlasGalleryHeader`: 52 / 32 sp headline block, same-baseline `secondary`, rule; slim bar elsewhere), on the Collections, Albums and People landing pages; EDITORIAL-0B [#2044](https://github.com/LPStruiksma/atlas-gallery/issues/2044) put it on every other shared-header screen: 52 sp on Pictures, Search start, Settings, Stories and album pages, 32 sp on sub-screens (Library status and insights, Hidden, Needs splitting, Unknown faces, pickers, Keep or delete). The day layer stays with EDITORIAL-1 #2028. Done |
| Wording, one name per concept | ONE-1 [#1208](https://github.com/LPStruiksma/atlas-gallery/issues/1208), hold | n/a |
| Message lane (one snackbar) and confirm dialog | ONE-2 #1210 (FOLD A, B); Phase B: selection and Hide results share one lane and look on Pictures | EDITORIAL-0 #2027 (colours, type) |
| View sheet and order line | ONE-2 #1210 (Phase B: Pictures uses the View sheet; Editorial sheet title and rules), SORT-UI [#1797](https://github.com/LPStruiksma/atlas-gallery/issues/1797), done | EDITORIAL-0 #2027 |
| Menus (More) hold actions only | ONE-3 [#1212](https://github.com/LPStruiksma/atlas-gallery/issues/1212), hold | EDITORIAL-0 #2027 |
| Empty, loading and error states | ONE-12 [#1230](https://github.com/LPStruiksma/atlas-gallery/issues/1230), hold | BRAND-V15 [#801](https://github.com/LPStruiksma/atlas-gallery/issues/801) |
| Selection bar | ONE-9 [#1226](https://github.com/LPStruiksma/atlas-gallery/issues/1226), hold | BRAND-V10 [#794](https://github.com/LPStruiksma/atlas-gallery/issues/794) |
| Slab, search sphere, held sphere | BRAND-L4 #657, done | unchanged by Editorial, done |

## Places and pages

| Component | Structure (One Atlas) | Look (Editorial) |
|---|---|---|
| Pictures, day zoom | BRAND-L8 #661, done | EDITORIAL-1 [#2028](https://github.com/LPStruiksma/atlas-gallery/issues/2028), next:dev |
| Pictures, month and year zoom | BRAND-L8 #661, done | EDITORIAL-0 #2027 |
| Atlas overlay (pull down) | BRAND-L6 [#659](https://github.com/LPStruiksma/atlas-gallery/issues/659), next:dev | BRAND-L6 #659 (amended) |
| Collections home, Trash, Hidden, Favourites, Settings gear | ONE-5 [#1219](https://github.com/LPStruiksma/atlas-gallery/issues/1219): gear in the header, no ⋮, every place a row, bands "By type" and "Look after your library"; the chip row and Settings are off People with ONE-6 #1221 and off Albums with ONE-10 #1227, and hidden or ignored people and hidden folders are rows of Hidden | ONE-5 #1219: one large photo of the person or album pictured last, rows with name, count and three photos (page grammar 6) |
| Albums list and album detail | ONE-10 [#1227](https://github.com/LPStruiksma/atlas-gallery/issues/1227), done: arrow back to Collections; ⋮ has New album, New folder and Reorder folders; a card that is held offers in a sheet what its page has in ⋮; folders are put in order on a page with handles as well as by dragging; a chosen cover stays after new photos and a restart. Still to do: renaming in the headline, and Settings out of the menus of Pictures, an album and Search | done on C with #1227: from three photos on, the cover is one large photo under the headline of a folder or album (page grammar 3), and it stays while you select |
| Album picker, hidden and cover utilities | done with BRAND-V09 [#793](https://github.com/LPStruiksma/atlas-gallery/issues/793) and ONE-10 #1227 (Hidden shows up to three hidden folders with Show again; all of them are under Hide albums) | done on C with BRAND-V09 [#793](https://github.com/LPStruiksma/atlas-gallery/issues/793): New folder asks for its name in the one name sheet, Hide albums counts what is hidden in its headline, choosing a cover is a page of photos |
| Living albums | ORG-LIVE [#1788](https://github.com/LPStruiksma/atlas-gallery/issues/1788), PR #1964 | ORG-LIVE, frames passed on C (#1917) |
| People home | ONE-6 [#1221](https://github.com/LPStruiksma/atlas-gallery/issues/1221), done: arrow back to Collections, no ⋮ and no chip row, the three queues in one line under "Help Atlas get people right", Hidden and Ignored people in Collections, Hidden, Scan now in Settings only | done on C with #1221: the first person of the chosen order as one large photo, a row per person with a square face, name, count and three photos (page grammar 6) |
| Person page | ONE-6 #1221; typing the name in the headline and the merge question with ONE-14A #1898 | done on C with BRAND-V04 [#788](https://github.com/LPStruiksma/atlas-gallery/issues/788): the name as the headline with the count on its line, and one large photo, the one their cover photo comes from, cut around the face (page grammar 1 and 3); a square face alone below three photos |
| Identity task pages (Same person?, cover, all faces, rename) | ONE-14A [#1898](https://github.com/LPStruiksma/atlas-gallery/issues/1898), slice 1 (cover, all faces) done by PR #2009; slice 2 makes Same person? a page; slice 3 the name in the headline and the merge question, and New faces kept when the phone turns | ONE-14A (Editorial task pages); BRAND-V05 [#789](https://github.com/LPStruiksma/atlas-gallery/issues/789), hold |
| People groups | PEOPLE-GROUPS [#1756](https://github.com/LPStruiksma/atlas-gallery/issues/1756) | #1756 (amended from "Quiet gallery" to Editorial) |
| Stories and trip route | n/a | BRAND-V08 [#792](https://github.com/LPStruiksma/atlas-gallery/issues/792), hold; TRIP-ROUTE #1786, done on C |
| Clean up (copies, similar, largest, keep or delete, Storage) | ONE-7 [#1222](https://github.com/LPStruiksma/atlas-gallery/issues/1222), done: one page with five rows (`CleanUpPage.kt`), one row for it in Collections, Storage (`LibraryInsightsScreen.kt`) and Largest files reached from it and out of Settings; Photo DNA leaves Albums ⋮ with #1227 | done on C with #1222: the page, Storage, the choice of an album or month, and the review pages of Exact copies and Similar photos (`PhotoDnaReviewScreen.kt`) |
| Search bar | BRAND-L7 [#660](https://github.com/LPStruiksma/atlas-gallery/issues/660), PR #2262: the header's search pill, opened above the slab by the sphere | BRAND-L7 #660 (Editorial, per its 12-13 note) |
| Search filters and results | ONE-11 [#1228](https://github.com/LPStruiksma/atlas-gallery/issues/1228), hold; FIND-COMBO-2 #1919 | ONE-11 #1228 (amended); BRAND-V13 [#799](https://github.com/LPStruiksma/atlas-gallery/issues/799): Search by face and Similar photos look like the matches inside a page (#181): headline with count, the face or photo that was asked with, named groups, photos at their real shape |
| Viewer chrome, four actions, More | DESIGN-8 [#142](https://github.com/LPStruiksma/atlas-gallery/issues/142) with ONE-8 [#1224](https://github.com/LPStruiksma/atlas-gallery/issues/1224): one `MediaActionSet` list feeds the sheet, the full-screen slab and More | #142 (named actions on the Editorial sheet; the lapis slab stays for full screen; ring-only filmstrip mark; one band in landscape) |
| Viewer details sheet | BRAND-V02 #786, done; #1813, done; #142: a state of the viewer, under the photo in portrait and beside it in landscape | #142 (Editorial headline, brand date line, `ground` in both themes). The place headline waits for a place-name source; until then the date is the headline |
| You stood here before | SAME-SPOT #1774, done | done on C |
| Editor and AI Edit (history, suggestions, settings) | ONE-14B [#1899](https://github.com/LPStruiksma/atlas-gallery/issues/1899), next:dev | AI Edit done on C with BRAND-V11 [#795](https://github.com/LPStruiksma/atlas-gallery/issues/795): the canvas stays black with the photo first, messages are words on it, one lapis bar holds the actions, the service is chosen in a sheet, Prompts and the services pages are ordinary pages with rows; the photo editor is not part of it |
| Swap person studio | ONE-14 FOLD inventory rows: its loose dialogs and menus are the shared question, a sheet and pages | done on C with BRAND-V12 [#796](https://github.com/LPStruiksma/atlas-gallery/issues/796): sheets and pages with a headline, portraits as rounded squares, Choose photos with the same bar, albums and order line as the picker for other apps; the studio itself stays black |
| Settings, Help and diagnostics, What's new | ONE-4 [#1213](https://github.com/LPStruiksma/atlas-gallery/issues/1213), done: six groups (Library, People and search, Viewing, Editing, Search, About), four kinds of row (`AtlasSettingsRows.kt`), status on the second line, every sub-screen an ordinary page, everything diagnostic under About, Help and diagnostics | done on C with #1213, the AI edit services pages behind their row with BRAND-V11 #795 |
| External picker, share and edit handoffs | n/a | done on C with BRAND-V14 [#800](https://github.com/LPStruiksma/atlas-gallery/issues/800): one headline, which is the album or person while one is open; Pictures, Albums, People and Done on one line under the thumb. The share and edit windows are Android's own |
| Notifications (swap model download) | n/a | BRAND-V17 [#803](https://github.com/LPStruiksma/atlas-gallery/issues/803) |

## Choke points (2026-12-13)

1. **ONE-2 #1210 shared parts.** ONE-3, 4, 5, 6, 7, 9, 10, 11 and 12 all wait on it. Phase A is on main. Phase B needs `MainActivity.kt`, and 36 open PRs mention that file. ONE-2 now has priority:max. The coordinator assigns the MainActivity slot (12-13 order: #1872, then #2025 APP-SIZE, then ready-first among #2023, #1877, #2024 and ONE-2, with ONE-2 first once its PR is CLEAN).
2. **ONE-1 #1208 wording.** ONE-4, 6, 11 and 12 wait on it. Its first draft, #1394, is held behind #1154.
3. **The MainActivity single-writer rule.** EDITORIAL-1 (if it needs the host) queues behind ONE-2.

EDITORIAL-0 touches only `featuredesign/**`, so it can land now and changes the look of every screen that uses the shared header and tokens.
