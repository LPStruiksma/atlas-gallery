# L5 Collections route and reference audit — #819, revised for #1274

Status: **pre-build proposal; not Android proof.** Revised by [#1274](https://github.com/LPStruiksma/atlas-gallery/issues/1274) for the [revised #658 brief](https://github.com/LPStruiksma/atlas-gallery/issues/658#issuecomment-7268130619) after [design preflight BLOCKING](https://github.com/LPStruiksma/atlas-gallery/issues/658#issuecomment-7268364117). The original sheet `brand-l5-collections.png` is **unchanged** (blob `a6a46676adf0130eda85f3b4da046703b07e936c`, sha256 in `manifest.json` key `l5`). A separately versioned delta sheet, [`brand-l5-delta-1274.png`](brand-l5-delta-1274.png) (generator `tools/design/l5_delta_1274.py`, manifest key `l5_delta_1274`), supersedes its D3 and E1 panels and its destination-parity table and qualifies C6/C7. Everything below the line "Original #819 audit" is kept for the retained panels; where it conflicts with this section, this section wins.

## 1. Panel mapping

| Old panel (`brand-l5-collections.png`) | Status | Replacement / reason |
|---|---|---|
| A1, A2, B1, B2, C1-C5, D1, D2, E2, E3 | **retained** | Unaffected by the revision; prior independent pixel inspection stands ([#658 comment 7071150879](https://github.com/LPStruiksma/atlas-gallery/issues/658#issuecomment-7071150879)). |
| D3 "Further down the list" | **superseded** | Drew Videos, Recent, Categories and Shared albums as working rows; none has a Collections destination on main. Replaced by T4/T5b (end of list) and the route table. |
| E1 "End of list" | **superseded** | Drew a populated Trash (14 items), a locked Hidden and a Settings row. Replaced by T3 (Settings stays in the existing More menu) and T4 (end of list, deferred owners named, nothing drawn). |
| C6, C7 "Dunes trip" | **qualified** | Main has no place or trip detail screen and no manual stories are wired, so a named trip/place row has no runtime destination. Kept as design reference only; named detail and route proof #1293 after #579 and #658; atlas overlay #659, band #1219. |
| Destination-parity table | **superseded** | Listed Favourites, Places, Shared albums, Trash, Hidden / Secure folder and Settings as rows. Replaced by section 2. |
| Category data row "Favourites" in `lapis_preflight.py` L5 | **superseded** | Not drawn in any retained frame (below the fold at 100 %, beyond the row limit at 200 %); not part of the transitional landing. |

New panels in `brand-l5-delta-1274.png`: **T1** landing light 100 % with TalkBack order, **T3** More menu open (Stories, Photo DNA, Hide albums, Settings), **T2** landing dark, **T4** end of list light with the deferred-owner card, **T5/T6** long labels at 200 % light/dark, **T7** partial grant, **T8** access off (dark), **T9** Back restoration, **T10** TalkBack and targets, **T5b** end of list dark 200 %.

## 2. Route inventory on main `c3ba7dc` (read before editing, 2026-11-30)

The Collections place today is `AtlasCollectionsSections` (chips Albums · People · Stories). Its default section is Albums, whose header More menu holds Stories, Photo DNA and Hide albums, and `AtlasGalleryHeader` appends Settings to every header menu that passes `onOpenLibraryStatus`. "Working" = a screen exists on main; "absent" = no screen, so L5 draws no row, count or locked state for it.

| Destination | Status on main | Entry path today | Source (main `c3ba7dc`) | L5 transitional | Owner / integration proof |
|---|---|---|---|---|---|
| Collections entry | working | Slab Collections opens the Albums section (tab 1) with chips Albums · People · Stories | MainActivity.kt:3877-3912; AtlasGalleryDesign.kt:404-449 | Becomes the L5 landing (T1) | #658 |
| Named person | working | People section > person grid tile > person page (personFilter) | MainActivity.kt:4923-4927, 3239 | Direct row when recent (T1); Back > Collections | #658 |
| Named album | working | Albums section > album card > album grid (album, tab 0, albumReturnToAlbums) | MainActivity.kt:4640-4646, 3178-3188, 3241-3245 | Direct row when recent (T1); Back > Collections | #658 |
| Albums | working | Collections chip Albums (default section) | MainActivity.kt:4613-4667; AtlasAlbumsScreen.kt:309-347 | Category row (T1, T4) | #658 |
| People and pets | working | Collections chip People (screen titled People) | MainActivity.kt:3797-3800, 4879-4965 | Category row (T1, T4); title wording per ONE-1 #1208 | #658 |
| Stories | working | Collections chip Stories; Albums More menu: Stories | MainActivity.kt:3801, 4565-4589, 4636; AtlasAlbumsScreen.kt:342-343 | Category row (T4) and More menu (T3) | #658 |
| Settings | working | More menu > Settings in Pictures, Albums and People headers; Search More menu: > Settings | AtlasGalleryDesign.kt:622-624; MainActivity.kt:4039, 4655, 4951; LocalSearchControls.kt:178 | Kept in the landing More menu (T3). No row, no gear | Gear and menu removal: #1219 / ONE-3 #1212 |
| Clean up: Photo DNA | working | Albums More menu: Photo DNA | MainActivity.kt:4590-4612, 4637; AtlasAlbumsScreen.kt:344-345 | Kept in the More menu (T3); no row in L5 | Clean up row: ONE-7 #1222 / #1219 |
| Clean up: Declutter | working | Pictures More menu: Declutter, only inside an album folder | MainActivity.kt:4040-4055 | Unchanged (not in Collections) | ONE-7 #1222 |
| Clean up: Library insights | working | Settings > Library > Library insights > row opens a scoped grid | AtlasSettingsScreen.kt:306-307; MainActivity.kt:3190-3208, 4161 | Unchanged, via Settings | ONE-4 #1213 |
| Hidden albums | working | Albums More menu: Hide albums (HideAlbumsScreen) | MainActivity.kt:4553-4565, 4638; AtlasAlbumsScreen.kt:346-347 | Kept in the More menu (T3); no Hidden row | Hidden row: HIDE-1 #585 / #1219 |
| Hidden people | working | People More menu: Hidden | MainActivity.kt:4881-4883, 4849-4858 | Unchanged inside People and pets | HIDE-1 #585 / ONE-6 #1221 |
| Videos | working, no landing | Search tab type filter Videos; Settings > Library insights > Videos. Albums media filter has no visible chooser on main | LocalSearchControls.kt:416; LibraryInsights.kt:85; MainActivity.kt:4647-4648 | No row (absent landing) | COLLECT-1 #576 |
| Screenshots / categories | working, no landing | Settings > Library insights > Screenshots; a Screenshots folder appears as an album | LibraryInsights.kt:23, 103-110 | No row (absent landing) | COLLECT-1 #576 |
| Recently added | absent | No screen; Albums sort Recent is an order, not a destination | AtlasAlbumsScreen.kt:292 | No row | COLLECT-1 #576 |
| Trash | absent | No screen. Delete goes to Android's own Trash consent dialog only | MainActivity.kt:2990-3030 | No row, no count | TRASH-1 #1188; integration #1219 |
| Favourites | absent | No view. Favourite is a batch action; Stories has a Favorite moments story | MainActivity.kt:3034-3066; StoryPlanner.kt:159 | No row | FAV-1 #1189; integration #1219 |
| Places / trips | absent | No place or trip detail screen; no manual stories wired | (no route; StoryPlanner.kt:79 manualStories default empty) | No row; C6/C7 not a working path | Named detail and direct/scoped route #1293 after feasibility #579 and L5; atlas overlay #659; band #1219 |
| Shared albums | absent | No screen | (no route) | No row | #1294: parity discovery and implementation packaging |
| Secure folder | absent | No screen (ACTION_REVIEW_SECURE is lock-screen viewing, not a folder) | MainActivity.kt:694 | No row | HIDE-1 #585 / #1219 |

### Transitional L5 landing (what L5 may ship before ONE-5 #1219)

- **Rows:** visible named recent members that have an existing detail (person page, album grid), then category rows Albums, People and pets, Stories. Nothing else.
- **Header:** title "Collections" and the existing More (⋮) button, fitted so the 200 % title never runs under it. **No gear** and **no Settings row**.
- **More menu:** carries the items the Albums section header offers today (Stories, Photo DNA, Hide albums, Settings), so no destination loses its only entry. See the tap origins below. Removing them is ONE-3 #1212 / ONE-5 #1219 / ONE-7 #1222 work.
- **Kept unchanged:** People More menu (Hidden, Same person?, Needs splitting, Show skipped, Settings), Pictures More menu (Declutter inside an album folder, Settings), Search Settings, Settings > Library insights rows (Photos, Videos, Screenshots, RAW grids).
- **Named trip/place:** none on main. Do not substitute a named Story for a trip/place detail. #1293 owns the real destination and route acceptance; not drawn in L5.
- **Shared albums:** absent; #1294 owns parity discovery and concrete implementation packaging. Neither #1293 nor #1294 blocks L5 or ONE-5.

## 3. Tap counts (supersedes the table in the original audit where they differ)

Counts describe the transitional design, not observed Android runtime; named direct paths and scoped search still require exact-head hosted proof. The first four entries count from outside Collections.

| Goal | Taps | Path |
|---|---:|---|
| Named person, recent (Noor) | 2 | Collections > Noor row > existing person page (T1; C1-C3) |
| Named album, recent (Coastal weekend) | 2 | Collections > album row > existing album grid (T1; C4-C5) |
| Named trip or place | none on main | No detail screen (see C6/C7 above) |
| Off-screen person (Lotte of 500) | 3 + typing | Unchanged (D2); scoped result remains a proposal |
| Settings | 3 from outside Collections; 2 from landing | Collections > More > Settings (T3) |
| Photo DNA, Hide albums | 3 from outside Collections; 2 from landing | Collections > More > item (T3) |

## 4. States added for the revised brief

- **Partial grant (T7):** under Android 14 "selected photos" access a strip draws only references inside the grant, genuinely short (1, 2, 3 photos); a row with none shows one plain sentence and no filler or placeholder tile. Counts describe the selected photos.
- **Access off (T8):** no thumbnail of any kind; named member rows drop out; category rows keep their names and open their existing screens, which already show their own access messages (for example "Albums need photo access").
- **Long labels at 200 % (T5, T6, T5b):** names wrap to two lines then end with an ellipsis; TalkBack reads the full text. Only complete rows sit above the slab; the rest is reachable by scrolling. Viewport 1080 × 2340 with assumed insets (status 29 dp, gesture 16 dp).
- **Targets and semantics (T10):** each row is one node of at least 48 dp, read as name, kind, count, latest date; More is read as "More options". Every target on the sheet is checked to be at least 48 dp and inside the frame.
- **Back (T9):** opening Stories from the scrolled list and pressing Back returns to the same offset with the Stories row in view.

## 5. Proof obligations not met by this sheet

- Hosted Android captures on the #658 exact head for T1-T10 with synthetic MediaStore fixtures, light/dark, 100 %/200 %, measured S24+ insets.
- Grant revocation while Collections is open: no stale or hidden thumbnail, named rows drop out, every tap re-checks the live grant (as Stories and Photo DNA do on main).
- Back restoration and TalkBack row names asserted in instrumented tests.
- Trash with items (#1188), Favourites (#1189), utility rows (#576), Hidden row and Secure folder (#585), Places/trips (#1293 after #579 and L5), Shared albums (#1294 discovery and subsequent implementation), and the Settings gear and bands (#1219) are proven in their own PRs, not by L5.

## 6. Verification of this revision

- `python3 tools/design/l5_delta_1274.py` (bundled Funnel fonts from `app/src/main/res/font/`, Pillow 13.0.0) writes the sheet and its manifest entry; two renders are byte-identical.
- `python3 tools/design/l5_delta_1274.py --check` renders in memory and fails on: a forbidden row (Settings, Trash, Favourites, Places, Shared albums, Hidden, Secure folder, utility rows, Dunes trip), any header icon other than More, a title running under More, a row reaching under the slab, an end-of-list frame without room for the deferred card, a target under 48 dp or outside the frame, a missing deferred owner, or a category row without a working route.
- `python3 tools/design/lapis_preflight.py --check` verifies every committed sheet, this one included, against `manifest.json`.
- `python3 -m unittest discover -s tools/design/tests` covers the same invariants plus partial-grant thumbnail counts, no thumbnails with access off, this audit naming every route and owner, and no glyphs the Funnel fonts lack.
- Full-size pixel inspection of the committed PNG: see the PR for what was checked.

---

## Original #819 audit (retained panels)

Status: **pre-build proposal; not Android proof**. The L5 PNG and manifest were regenerated (17 frames, pinned Funnel fonts, `--check` PASS) and inspected at full size. The dark/200% shared slab remains governed by [L4 correction #816](https://github.com/LPStruiksma/atlas-gallery/issues/816), not by this L5 proposal. The L4 slab correction is already on main (#859), so #658 can be re-reviewed once this PR merges.

## Scope and counted tap paths

Count **button taps**, not typing or scrolling, from any screen where the Pictures/Collections slab is present. A visible recent *member* row is distinct from a *category* row. The member opens the existing detail view directly; category rows open the relevant category landing.

| Named goal and state | Exact path | Taps | Return by system Back |
|---|---|---:|---|
| Person Noor, recent and visible | Collections → **Noor** direct row → existing Noor person detail | 2 | Noor detail → Collections → origin |
| Album Coastal weekend, recent and visible | Collections → **Coastal weekend** direct row → named album detail | 2 | Album detail → Collections → origin |
| Place/trip Dunes trip, recent and visible | Collections → **Dunes trip** direct row → named place/trip detail | 2 | Place detail → Collections → origin |
| Person Lotte, not recent in a 500-person library | Collections → **scoped search** → enter “lotte” → select **Lotte** person result | **3 + typing** | Hide IME → close scoped search → origin |
| Person Noor through the People and pets *category* | Collections → People and pets landing → Noor | 3 | Person → category → Collections → origin |
| Nonrecent album or place through a category | Collections → Albums or Places landing → desired member (if visible) | 3 | Member → category → Collections → origin |

The scoped **Collections** result above is a **design proposal**: only if the collection index offers a direct typed entity destination can it be a result tap. It must preserve the existing entity detail screens and #175 search/sort behavior. If an implementation lacks a direct scoped result, label the extra navigation rather than silently subtracting a tap. Existing **global** AtlasSearch direct-entity results are **unverified**; no two-tap global shortcut is claimed.

The source frames are C1–C3 (person), C4–C5 (album), C6–C7 (place/trip), D1 (500-person category and sort) and D2 (dark/200% scoped search with synthetic IME). Their lettering must match the regenerated PNG and manifest before Review.

## Two inspected alternatives and design choice

Sources accessed **2026-11-21**. A support page's access date is not the date of a specific app build or a guarantee that every device presents identical UI.

| Source and specific observed evidence | Atlas adaptation / explicit deviation | Unknown, not inferred |
|---|---|---|
| [Apple Support — Find and name people and pets in Photos on iPhone](https://support.apple.com/guide/iphone/find-and-name-people-and-pets-iph9c7ee918c/ios): official illustrated People & Pets screen shows individually pictured named person/pet thumbnails and a Sort control. [Apple Collections guide](https://support.apple.com/en-asia/guide/iphone/iph4f36c4148/27/ios/27) describes curated collections including Trips and People & Pets with collection navigation. | Keep a full People and pets category, but inline **only genuinely recent named members**; show a **four-photo, real-aspect strip with 8 dp radii** instead of an individual portrait/face crop. Retain sort and dedicated person detail. | Apple’s exact high-font/IME layout and counts to reach arbitrary members; source does not prove any universal two-tap shortcut. |
| [Immich — Facial Recognition](https://docs.immich.app/features/facial-recognition/): documentation describes grouped/named people and clicking a person to view associated assets; documents person feature thumbnails. [Immich v2.4.0 release, 18 December 2025](https://immich.app/blog/v2.4.0-release) notes mobile album sorting/layout persistence. | Keep named person and album detail destinations, with category entry and sort; inline direct named/recent albums and places only where shown. Replace the sole person/album cover as entry affordance with a four-photo mixed-aspect strip; do not crop it into circles or 1:1 tiles. | Current Immich mobile thumbnail geometry, its navigation tap counts, and whether its search results open the same type of detail destination. |

This deliberately does not credit the private Round 3 board with observed behavior. The older ATLAS People screen and Android Compose controls are useful local/technical references but **not** the two independent alternative gallery navigations requested in #658.

## Safe 200% composition — acceptance contract

- 384×832 dp / 1080×2340 px synthetic S24+ proposal; assumed status 29 dp, gesture 16 dp and test IME 324 dp, **not** device measurements.
- A2 dark/200% draws only complete recent rows before navigation, leaving the rest scrollable instead of clipping a photo strip under controls. The shared L4 fix #816 places **Pictures, Collections and search in one centred slab** at the same scale; the current floating sphere is **not** a safe accepted fallback.
- D2 dark/200% shows one direct scoped Lotte result and a keyboard. Verify each named/result target ≥48×48 dp and verify panel, row, slab, IME and insets are disjoint. The added Python geometry tests check row-to-slab clearance and result/IME bounds; the regenerated sheet was inspected at full size (see Verification).
- Synthetic gradients and fictional labels only; no real faces, personal photos or geodata. No Android navigation, TalkBack, keyboard or font behavior is claimed from this evidence.

## Verification and remaining limits

- Sheet regenerated at this branch with the BRAND-L2 Funnel fonts (sha256 as in `manifest.json`), 17 frames. `python3 tools/design/lapis_preflight.py --check --font-dir <funnel dir>` passes for L4-L8; `python3 -m unittest discover -s tools/design/tests` passes (10 tests, DejaVu fallback font).
- Full-size inspection found the arrow glyph missing from the Funnel fonts (tofu boxes in the tap tables) and clipped A1/A2 captions; both are fixed with regression tests. The destination-parity table now lists the named rows before the categories.
- Not drawn: Places, Stories and Favourites rows appear only by scrolling. *(#1274: Places and Favourites have no destination on main and are not L5 rows; see section 2.)* D2 omits the search button because the field is the active control, as on the L7 sheet.
- No repository workflow runs the design generator; the only Python workflow on this tree covers `tools/editor_models`, so its skipped job is not evidence. Head-specific command output is posted on the PR.
- Synthetic evidence only: no Android, TalkBack, keyboard or device claim.
