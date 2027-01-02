# One Atlas · holistic UX audit and direction

**Status: approved by Lukas on 2026-11-29 20:59Z** (decision card "Approve the One Atlas direction so I can file the build units?", answer "Yes, file the units", [project thread](https://claude.ai/code/project/chan_019fpwdUqfs3YPXgjhfPFHRe?thread=cmsg_019fpwdUqfs3YPXgjhfPFHReVfDTMhvyni6WJmPLiFpski)). This page sits beside [`QUIET_FRAME.md`](QUIET_FRAME.md) and does not replace it. Quiet Frame keeps the visual system, the slab, the search sphere and bar, the Atlas overlay and the feature homes. This page adds what Quiet Frame leaves open: the order inside Collections and Settings, what a menu may hold, the shared patterns and the words. `QUIET_FRAME.md`, [`OWNER_INTENT.md`](../OWNER_INTENT.md) and the design checklist are amended in the same PR so the pages agree; where they still differ, `OWNER_INTENT.md` wins, then Quiet Frame. The three choices in section 5 were decided by Lukas at 21:05Z in the same thread.

- Board with mockups: [One Atlas: design direction](https://claude.ai/artifact/DwphdNmE1oJejQEzUJdg1X)
- Owner words (2026-11-29 20:46Z): "a lot of app components currently read as a sort of stack of individual components that have grown over time. For example, the settings screen is very unordered and a little bit chaotic. And I want to move towards something where it looks like it's been intentionally designed and intentionally made that way. And that is something I want to do across the entire app."
- Not this: a re-skin per screen (BRAND-V01–V17 already cover the look), a new visual identity, or removing any feature.
- Latitude: room. Samsung feature parity stays; layout is Atlas's own (`OWNER_INTENT.md` rule 1).
- Method: read of `main` at `f42533d`. No emulator run and no phone behaviour is claimed. Counts are matching lines under `app/src/main/java` at that commit, reproducible with `git grep -E '<pattern>' f42533d -- app/src/main/java | wc -l`: `Toast\.makeText` 26 (3 files), `SnackbarHost\(` 7 lines in 5 files (counted as 5 hosts), `AlertDialog\(` 22 (13 files), `[^a-zA-Z]Dialog\(` 6, `DropdownMenu\(` 8. They count definitions and usages alike and were not checked one by one against live screens; each unit lists its own call sites before it changes them.

## 1. What makes it read as grown, not designed

### 1.1 Three generations of navigation live side by side
- The slab (Pictures, Collections, search) from BRAND-L4.
- A chip row under Collections (Albums, People, Stories), a stopgap until BRAND-L5 (`AtlasCollectionsSections`). **Gone:** from People with #1221 and from Albums with #1227.
- Overflow menus that hold **places**: Albums ⋮ has Stories, Photo DNA and Hide albums (`AtlasAlbumsScreen.kt:340-348`); People ⋮ has Hidden, Same person?, Needs splitting (N), Show skipped, Scan now, Discover faces, Review unknown faces (`MainActivity.kt:4805-4830`, `PeopleHomeScreen.kt:211-224`); Stories is reachable from a chip and from a menu. **Gone:** People has no ⋮ since #1221, and Albums ⋮ holds only New album, New folder and Reorder folders since #1227.
- **Settings is an item in four menus** (Pictures, Albums, People, Search), appended by `AtlasGalleryHeader` and `LocalSearchControls.kt:177`. It has no fixed home. **Since #1227** it is out of the menus of Albums and People, with the gear in Collections (#1219). **Since #1212** it is in no menu at all.
- Cleanup has three unrelated homes and names: Declutter (Pictures ⋮, only inside an album folder), Photo DNA (Albums ⋮), Library insights (Settings → Library).

### 1.2 Settings is ordered by merge date
`AtlasSettingsScreen.kt` groups: People, Display, Editing, Advanced, Library, Search, About. Two code comments say Library and Search were put "below Advanced, so existing rows keep their place".
- People holds six rows, including Visual search index (not a People feature) and People numbers (a diagnostic).
- Display holds one row, Theme, which is a status, not a setting.
- Advanced holds nine rows behind a "Show/Hide" row, mixing diagnostics, crash text and usage logging.
- Rows give no cue for what a tap does: "Face scanning" pauses the scan when tapped, "Performance" expands inline, "AI Edit" opens a full-screen dialog, "People numbers" opens an alert, "Library insights" changes route, "Version" does nothing.
- "Photo details" in Settings means missing-metadata statistics; "Details" in the viewer means a photo's facts.

### 1.3 One job, several builds
| Job | Builds on main |
|---|---|
| Sort sheet | Three separate builds in three files: `MediaSortSheet` in `PhotosHeader.kt` (two overloads; the older `SortOrder` one is kept for tests and older callers), `AtlasAlbumSortMenu` in `AtlasAlbumsScreen.kt`, `PeopleSortSheet` in `PeopleHomeScreen.kt`, with different containers, titles ("Sort by", "Sort people") and direction models (separate Direction section, none, or baked into the label "Media count · most first") **Done by SORT-UI #1797:** all three replaced by the shared `AtlasOrderLine`; `test/additive-regressions/sort-order-line-1797.mjs` fails if a screen builds its own sort sheet or menu again. |
| View controls | "Timeline & dates" checkbox in ⋮, "View as" chips on some grids, pinch-only on others, "Original proportions" only by pinching past the largest size |
| Selection bar | Two (`SamsungSelectionChrome.kt`, `AtlasBatchSelectionBar.kt`): "Delete" vs "Trash", "Favourite" vs "Favorite" **Done by ONE-9 #1226:** the second one, which no screen used any more, is gone; `test/additive-regressions/quick-1-action-set-1799.mjs` fails if it returns. |
| Feedback | 26 `Toast` call sites, 5 snackbar hosts, and one mint text line at the top of the screen (the #1183 bug) |
| Confirm | 22 `AlertDialog`s plus 6 custom `Dialog`s; buttons include "Stay", "Start again", "Replace once", "Cancel · keep People", "Continue to Android confirmation" |
| Empty or error | `AtlasEmptyState` in about ten files; raw `Text` elsewhere ("Album access changed", "The selected photo is not currently accessible." + "Back to gallery") |
| Back | Arrow, chevron pill, cross, and text buttons "Back to Albums", "Back to People", "Back to gallery", "Back to Gallery", "Close" |

### QUICK-1: the shared context-aware action order

| Context | Quick actions, ordered (only when a real callback exists) | More |
|---|---|---|
| Viewer, photo | Share, Edit, Add to album, Delete | Favourite, file operations, details and other supported actions |
| Viewer, video | Share, Save frame, Add to album, Delete | Favourite, file operations and other supported actions |
| Pictures, Search | Share, Add to album, Delete, Favourite | Copy to folder, Move to folder and other supported actions |
| Hidden | Share, Unhide, Delete, Favourite | Add to album first, then other supported actions; not Create, AI Edit or Swap person, which would show a hidden picture again |
| Album selection | Share, Remove from album, Delete, Favourite | Copy to folder, Move to folder and other supported actions |
| Person selection | Share, Add to album, Delete, Favourite | Remove from this person first, then other supported actions |
| Trash | Restore, Delete forever | None |

**QUICK-1 (#1799):** `MediaActionSet` is the pure Kotlin ordering policy, not a file-operation engine. UI hosts offer only actions with real callbacks and independently revalidate access and Android consent. The selection chrome and viewer use the same policy; the latter retains existing standalone video-frame controls and Add-to-album requires its host callback from ORG-2 (#1568); until ONE-8 places it in the slab, the viewer shows it first in More. The shared order is a target, never a placeholder control that cannot run. At 200% font and in either theme, labels and More must retain accessible targets. ONE-8 (#1224) owns the viewer placement.

**ONE-9 (#1226), the selection bar:** it has room for these actions and More at normal text. Where the words of their names do not fit, the last ones go to More; Delete never does. "Remove from this person" is there for some selections only, so it stays in More: a button may not move under the finger when one more photo is chosen. On Hidden, Unhide is what a visit is for, so it has the place of Add to album.

### 1.4 One thing, several names
See the vocabulary table in section 3. Worst cases: five names for the face scan; "Pictures / Photos / Gallery / library / media / items" for the same things; "ATLAS" and "Atlas" both in user text; middle-dot status strings throughout although Quiet Frame bans them; "No photo was changed." and "Nothing was trashed." repeated in more than twenty messages, against `OWNER_INTENT.md` rule 4.

### 1.5 Things you can only find by accident
- Select: long-press only. No menu item.
- Album cover: long-press an album card. Reorder albums: long-press and drag. **Both visible since #1227:** the pencil on the large cover, Cover photo in ⋮ and in the sheet of a held card, and Reorder folders in the ⋮ of Albums.
- Real-shape rows: pinch out past the largest tile size.
- Details: swipe up is the quick way, and the only named entry is an unlabelled icon.
- Viewer actions are icons without names; the ⋮ there appears only for some photos and holds only AI Edit and Swap person.
- Pause the face scan: tap its status row in Settings.

## 2. Direction: two places and search, one way into each thing

1. **Pictures** is everything by time. **Collections** is everything by group. **Search** finds. This is Quiet Frame's "two places and search", unchanged: the slab holds Pictures and Collections, the search sphere grows the bar above the slab, and the Atlas overlay stays on Pictures. Search is not a third tab. Nothing else is a top-level place.
2. **Collections is the home screen for the rest** (builds on approved BRAND-L5/COLLECT-1 rows). Every Quiet Frame feature home stays: Favourites, Albums, Shared albums, People and pets, Places, Stories; a "By type" band (Videos, Recent, Screenshots and the other categories); a "Look after your library" band with **Clean up** (Quiet Frame's cleanup suggestions), **Trash** and **Hidden** (hidden albums and people, and the way into the Secure folder). A **gear in the Collections header** opens Settings; this replaces Quiet Frame's "Settings at the end" by Lukas's choice in section 5. The chip row goes.
3. **Clean up** is one page for Exact copies and Similar photos (today Photo DNA), Largest files, Keep or delete one by one (today Declutter) and Storage (today Library insights).
4. **People and pets** shows one "Help Atlas get people right" card with the three queues and their counts: Same person?, New faces to name, Mixed-up groups. Hidden people moves to Hidden. Scan state is one line under the title.
5. **Viewer**: the slab carries Favourite, Edit, Share, Delete with their names. One More menu, always present, lists every other action with icon and name.
6. **Settings**: six groups in the order a person thinks of them (Library, People and search, Viewing, Editing, Search, About). Everything diagnostic or legacy moves to one sub-page, About → Help and diagnostics. Every sub-screen is a page with a back arrow.

## 3. House rules (for every Dev brief and Review receipt)

### Patterns
- **Top of a screen:** title, at most two icons, then More. Back arrow on pages; a cross only on tasks you can abandon (select, edit, review).
- **View:** sort lives on the page itself, as one quiet order line under the headline (`featuredesign/AtlasOrderLine`, SORT-UI #1797, Lukas 2026-12-10): "Date taken, newest first" (a comma, never a middle dot). The key opens a compact anchored dropdown (current key by weight and the lapis dot; a choice applies at once); the direction flips in one tap; Random reads "Shuffled" and reshuffles. Direction labels follow the sort ("Newest first", "Largest first", "A to Z", "Most first"); a key with one fixed order shows no direction. Tile size and filters stay in the shared View sheet, opened by one icon, on every grid and list.
- **Who else:** a page of photos can offer one row of faces under its order line (`featuresearch/PeopleStrip`, PEOPLE-FILTER-1 #2528, Lukas 2026-12-31). Every tapped face narrows the page to the photos with all of them; the row then offers only people who are still on those photos, so a tap never leads to an empty page. Named people only, most photos first, no title and no Clear button: a second tap takes a face off. Without anyone to offer there is no row. Photos, videos or both is a "Show" section in the View sheet, left out where the page holds only one kind; the View icon is lapis while it narrows. A person's page and every open album, folder, type and Favourites have both (PEOPLE-FILTER-2 #2529); Pictures has neither: there the search does this. A tap on a face leaves the page where it is; another kind starts at the top. Each visit starts with everything.
- **Album by album:** a page with photos of several albums has the order Album in its order line, A to Z or Z to A (PERSON-ALBUMS-1 #2530, Lukas 2026-12-31): the photos stand under the album's name and the number of them here, newest first inside each, and the scroll handle names the album. It is an order, not a tab or a second page. Only a person's page has it so far.
- **Shared parts in code (ONE-2 #1210):** `featuredesign/AtlasViewSheet` (with `AtlasViewSheetContent` for renders), `AtlasMessage`, `AtlasConfirm`, `AtlasPageHeader`. Pictures is the first adopter (`PicturesViewSheet.kt`): one View icon in the header; Tile size offers all six pinch stops on the timeline (Original proportions, Large, Medium, Small, Months, Years) and four on the plain grid (no month or year overview there). On the timeline, Original, Large and Medium are the real-shape day rows; Small, Months and Years stay square. Each choice reuses the pinch transition, so nothing new is stored. "Show dates" (for a size or name sort, "Timeline layout") is the former "Timeline & dates" entry and shows only on the square grids; in the real-shape rows the size choice says where you go. A Large or Medium timeline restored as square tiles offers "Real shapes, no cropping". Messages: the selection result line and the Hide/Unhide line share one lane and one look (`OneMessageLane`); a new message replaces the other.
- **More:** only things you do to what is on screen. On a grid, Select is first. Never a place, never Settings.
- **Sheet, page, dialog:** a sheet to choose; a page to go somewhere; a dialog is the exception. **This rule adds no confirmation anywhere** (`SAMSUNG_PARITY_SPEC.md` rule 3, `OWNER_INTENT.md` rule 4). Delete moves to Trash with Undo and no Atlas dialog. Where Android asks itself (the system trash or delete confirmation), Atlas asks nothing on top; where the user turned Android's question off (#1648), Atlas asks once itself before it deletes for good. The shared confirm dialog only gives one shape to the questions Atlas already asks today before something it cannot undo and Android does not cover (for example "Discard changes"); its button names the action and the other button is "Cancel". A dialog that guards something undoable is removed, not restyled.
- **Messages:** one snackbar above the slab, with Undo when one exists. No toasts, no top-of-screen lines.
- **Empty, error, loading:** `AtlasEmptyState` and the held-sphere line only.
- **Gestures:** every hold, pinch or swipe has a visible button or menu twin.
- **Back:** one back stack for the whole app (NAV-1 #1808, Samsung's one location stack; `NavPageState.kt`). Opening a page pushes; Back returns to the page under it exactly as it was, with what it had open (a person from face results, Whole library from an album, a person page or Declutter). A Details layer nests over its photo (#1813). Back on a top-level place goes to Pictures; Back on Pictures closes Atlas. A slab tap starts that place over at its root, and the slab lights the place the page belongs to (an album opened from Collections lights Collections). Rotation and process death keep the stack; a person, results or a deck live in memory only.
- **Settings rows:** four kinds only. Go somewhere (chevron). Switch. Choose (shows the choice, opens a sheet). Do it now (lapis label). Status goes in the second line, never as a tappable value.

### Vocabulary
| Today | From now on |
|---|---|
| Pictures, Photos, Gallery, library, media, items | **Pictures** is the place; **photos and videos** are the things |
| ATLAS, Atlas | **Atlas** |
| Face scanning, Scan now, Discover faces, Face discovery, Finding people | **Group faces into people**; while running, **Finding faces** |
| Unknown faces, Unnamed group, Unnamed person, Detected face | **New faces to name** |
| Needs splitting | **Mixed-up groups** |
| Visual search index | **Search by what is in a photo** |
| Photo DNA | **Exact copies**, **Similar photos** |
| Declutter, Stage Trash, staged | **Keep or delete, one by one**; **set aside** |
| Library insights, Library status | **Storage** |
| Trash, Delete, Android Trash | **Delete** is the button; **Trash** is the place |
| Copy to album, Move to album | **Add to album** (a list: never copies or moves a file); **Move to folder**, **Copy to folder** for the file itself (ORG-2 #1568) |
| Profile picture, cover, portrait | **Cover photo** |
| AI Edit, provider | **Edit with AI**, **service** |
| Favorite, canceled | British spelling |
| "Foreground · works on battery" | Full sentences, no middle dots |
| "No photo was changed." | Say what happened and the next step, once |

## 4. Units

Each UI unit goes through Atlas Strategy's design preflight with a brief and state screenshots. Existing issues are amended, not duplicated.

| Unit | What | Amends or builds on |
|---|---|---|
| ONE-0 | Adopt this page; amend and link `QUIET_FRAME.md`, `OWNER_INTENT.md` and the design checklist so they agree | this PR |
| ONE-1 | Vocabulary pass, strings only | #1201 |
| ONE-2 | Shared parts: View sheet, message host, confirm dialog, page header variants | #1183, SORT-1 #177 |
| ONE-3 | Menus: remove places and Settings from every ⋮, add Select | #1187 |
| ONE-4 | Settings rebuild and Help and diagnostics page | BRAND-V07 #791, #1005 |
| ONE-5 | Collections bands, gear, Trash, Favourites, Hidden | BRAND-L5 #658, COLLECT-1 #576, #1188, #1189, #585 |
| ONE-6 | People questions card | BRAND-V03 #787, V05 #789, #168 |
| ONE-7 | Clean up page | BRAND-V06 #790, TIDY-1 #577, #942, #1198 |
| ONE-8 | Viewer named actions and More | BRAND-V01 #785, #1190, EDIT-4 #634 |
| ONE-9 | One selection bar, on every grid | BRAND-V10 #794, #1187, #1196 |
| ONE-10 | Album actions in a visible menu (cover, rename, hide, reorder) | #1190, BRAND-V09 #793 |
| ONE-11 | Search: visible filters, plain wording | BRAND-L7 #660, #1201 |
| ONE-12 | Sweep raw empty, error and loading text into the shared states | BRAND-V15 #801 |
| ONE-13 | House-rules check in the review checklist, so seats of any model enforce it | `DESIGN_POLISH_CHECKLIST.md` |

Order: ONE-0, then ONE-1 and ONE-2 in parallel (strings and shared parts touch different lines), then ONE-3 and ONE-4, then the screens. ONE-5 waits for BRAND-L5.

**No destination may lose its only entry.** An entry leaves a menu only in the PR that builds its new home, or after that home has merged and been checked. So ONE-3 on its own adds Select and removes only entries that already have a second way in; Settings leaves the menus with the gear (ONE-5), Stories, Photo DNA and Hide albums with ONE-5 and ONE-7, the People items with ONE-6. Each such PR lists every moved destination with its new path.

Briefs to reconcile before building: BRAND-L5 #658 still says "Settings at the end"; amend it to the header gear and send it through preflight again. #1187 covers Select in Search results and on a person page only; ONE-3 and ONE-9 build on it and do not widen it.

## 5. Choices decided by Lukas (2026-11-29 21:05Z)
- Theme is a real choice in Settings: Same as phone, Light, Dark. Same as phone is the default, so Quiet Frame's "follow the system theme" still holds until someone chooses.
- "Cover photo" is the one name, for a person and for an album. "Profile picture" goes.
- Settings is reached by the gear in the Collections header only. Pictures has no gear.

## 6. Updates decided by Lukas (2026-12-10)
Sources: Claude project thread `cmsg_019fpwdUqfs3YPXgjhfPFHReSGBoFas6HA1f1hGnbQCJWy` (00:25Z, 00:49Z, 00:53Z). The People menu "reads like a bunch of stacked together features that are not part of a whole", and every component should be tuned to the others. This page stays the structure for all Atlas work; [EDITORIAL.md](EDITORIAL.md) (base look C, 2026-12-09) sets the look; autodev R-SCOPE-02 ("one whole, not parts") makes every Atlas unit name the section of this page it follows in `Context:`.

- **Sort:** sort leaves the View sheet and becomes one quiet order line under the page headline ("Date taken, newest first") with an anchored dropdown, on every grid (SORT-UI #1797). The View sheet keeps filters and tile size.
- **Loose popups:** a popup, dialog or one-off control folds into the screen or a larger element when that looks better and works the same. ONE-14 #1800 lists them all and plans each fold.
- **Overlay census:** [`FOLD_INVENTORY.md`](FOLD_INVENTORY.md) records ONE-14's source-wide callsite inventory, function-preserving verdicts and follow-up briefs.
- **Actions:** what shows in the selection bar and in the viewer comes from one context-aware action set (QUICK-1 #1799), never from a per-screen list.
- **Filmstrip:** the white outline alone marks the current item; the sphere above it goes (#961 rev 5). Quiet Frame items 6, the signature list and Editorial §5 now say the same.
- **People and pets page** (ONE-6, first slice ONE-6A #1806): Editorial §6 rows (name, plain count, three real photos). While photos load, a row keeps the photos it last showed, or shows quiet placeholder tiles; the words "No photo previews" never appear for a person who has photos. The scan state is one short line: "Finding faces, 7.140 of 12.305", "Paused until charging", "Up to date", "Grouping is off" with a separate Turn on button. There is no More (#1221): who is hidden or ignored is a row of Collections, Hidden, and Scan now is in Settings.
- **No explainer paragraphs on consumer screens.** How detection, grouping and privacy work lives in About → Help and diagnostics, not at the top of a screen. This removes the Unknown faces note restored by #357 (Lukas: "a weirdly verbose warning ... Like in a consumer app, you wouldn't include this").
- **Loading and returning:** a screen shown once in a session reappears at once when you come back, with what it showed before, and refreshes in place (People, Collections, Unknown faces; incident autodev#2281).
