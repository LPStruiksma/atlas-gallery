# ONE-3E · More and selection

[Open the board](evidence/one3/frames.html#pictures-menu-light) · [Parent brief](https://github.com/LPStruiksma/atlas-gallery/issues/1212#issuecomment-8092053106) · [Five review findings](https://github.com/LPStruiksma/atlas-gallery/issues/1212#issuecomment-8092303213) · [Settings decision](https://github.com/LPStruiksma/atlas-gallery/issues/1212#issuecomment-7262604334) · [Editorial amendment](https://github.com/LPStruiksma/atlas-gallery/issues/1212#issuecomment-7680368652)

“I want to choose things here and act on them without losing my place.” The title becomes the count, the objects stay in the page and the slab becomes their actions. This proposal for [#2406](https://github.com/LPStruiksma/atlas-gallery/issues/2406) leaves [Menus on hold](CONFORMANCE.md). It grants no build approval. Observations below are from [main at c93158fd](https://github.com/LPStruiksma/atlas-gallery/tree/c93158fd7fe5097abe1a485de88e4847020b9bb9/app/src/main/java/nl/atlas/gallery) and [journey source](https://github.com/LPStruiksma/atlas-gallery/tree/c93158fd7fe5097abe1a485de88e4847020b9bb9/app/src/androidTest/java/nl/atlas/gallery). The frames are original design renders. No phone behaviour was observed.

## Finding 1 · State-to-frame index

Download the single HTML file from the same revision as this matrix and open it locally with JavaScript enabled. GitHub displays source. Each link below identifies a fragment in that file. Screen, state and theme links update the URL. **All frame links** lists every combination. Use **Toggle 1080 × 2340** for native size. The menu scrolls by wheel, drag or arrow keys, with Home and End for the extremes. The state links simulate the journey. The phone drawings themselves are illustrations.

Read left to right. At either selection count, system Back cancels to **Return**. From selection More, dismiss that layer first. Each state has light, dark, light 200% and dark 200% versions, including zero and return. The four suffixes are `light`, `dark`, `light200`, `dark200`. Switching variants preserves screen and state.

| Scope | More | Select → zero | Two picked with actions | Context | Return |
|---|---|---|---|---|---|
| Pictures | [Open](evidence/one3/frames.html#pictures-menu-light) | [Zero](evidence/one3/frames.html#pictures-zero-light) | [Two](evidence/one3/frames.html#pictures-picked-light) / [dark](evidence/one3/frames.html#pictures-picked-dark) | [More](evidence/one3/frames.html#pictures-actions-light) / [end](evidence/one3/frames.html#pictures-tail-dark200) | [Return](evidence/one3/frames.html#pictures-return-light) |
| Folder contents | [Open](evidence/one3/frames.html#folder-menu-light) | [Zero](evidence/one3/frames.html#folder-zero-light) | [Two](evidence/one3/frames.html#folder-picked-light) / [dark](evidence/one3/frames.html#folder-picked-dark) | [More](evidence/one3/frames.html#folder-actions-light) / [end](evidence/one3/frames.html#folder-tail-dark200) | [Return](evidence/one3/frames.html#folder-return-light) |
| List album | [Open](evidence/one3/frames.html#list-menu-light) | [Zero](evidence/one3/frames.html#list-zero-light) | [Two](evidence/one3/frames.html#list-picked-light) / [dark](evidence/one3/frames.html#list-picked-dark) | [More](evidence/one3/frames.html#list-actions-light) / [end](evidence/one3/frames.html#list-tail-dark200) | [Return](evidence/one3/frames.html#list-return-light) |
| Living album | [Open](evidence/one3/frames.html#living-menu-light) | [Zero](evidence/one3/frames.html#living-zero-light) | [Two](evidence/one3/frames.html#living-picked-light) / [dark](evidence/one3/frames.html#living-picked-dark) | [More](evidence/one3/frames.html#living-actions-light) / [end](evidence/one3/frames.html#living-tail-dark200) | [Return](evidence/one3/frames.html#living-return-light) |
| Type / Recent | [Open](evidence/one3/frames.html#type-menu-light) | [Zero](evidence/one3/frames.html#type-zero-light) | [Two](evidence/one3/frames.html#type-picked-light) / [dark](evidence/one3/frames.html#type-picked-dark) | [More](evidence/one3/frames.html#type-actions-light) / [end](evidence/one3/frames.html#type-tail-dark200) | [Return](evidence/one3/frames.html#type-return-light) |
| Albums list | [Open](evidence/one3/frames.html#albums-menu-light) | [Zero](evidence/one3/frames.html#albums-zero-light) | [Two](evidence/one3/frames.html#albums-picked-light) / [dark](evidence/one3/frames.html#albums-picked-dark) | [Mixed](evidence/one3/frames.html#albums-mixed-light) | [Return](evidence/one3/frames.html#albums-return-light) |
| People | [Open](evidence/one3/frames.html#people-menu-light) | [Zero](evidence/one3/frames.html#people-zero-light) | [Two](evidence/one3/frames.html#people-picked-light) / [dark](evidence/one3/frames.html#people-picked-dark) | [Mixed](evidence/one3/frames.html#people-mixed-light) | [Return](evidence/one3/frames.html#people-return-light) |
| Person photos | [Open](evidence/one3/frames.html#person-menu-light) | [Zero](evidence/one3/frames.html#person-zero-light) | [Two](evidence/one3/frames.html#person-picked-light) / [dark](evidence/one3/frames.html#person-picked-dark) | [More](evidence/one3/frames.html#person-actions-light) / [end](evidence/one3/frames.html#person-tail-dark200) | [Return](evidence/one3/frames.html#person-return-light) |
| Search landing | [Open](evidence/one3/frames.html#landing-menu-light) | — | — | — | [Return](evidence/one3/frames.html#landing-return-light) |
| Search results | [Open](evidence/one3/frames.html#results-menu-light) | [Zero](evidence/one3/frames.html#results-zero-light) | [Two](evidence/one3/frames.html#results-picked-light) / [dark](evidence/one3/frames.html#results-picked-dark) | [More](evidence/one3/frames.html#results-actions-light) / [end](evidence/one3/frames.html#results-tail-dark200) | [Return](evidence/one3/frames.html#results-return-light) |
| Collections | [Open](evidence/one3/frames.html#collections-menu-light) | — | — | — | [Return](evidence/one3/frames.html#collections-return-light) |
| Settings | — | — | — | [Open](evidence/one3/frames.html#settings-open-light) | [Pictures](evidence/one3/frames.html#pictures-return-light) |

### What the controls own

**Photos.** Reuse the list album entry in MainActivity (7037–55). Bind `selectionHome` to the current source, initialise `GalleryBatchSelection.empty` with that exact visible list and publication epoch, then use the existing SamsungSelectionTopBar and SamsungSelectionBottomBar. The zero heading is “Select items”, with spoken count zero. Hide inactive operations until the first tap. Keep All, tap toggles, hold to start with one, range drag, edge scroll and group checks where supported. All and drag operate only on loaded, authorised members of this result, including scoped, face, similar and imported-person results. Keep pick order. A query, route, grant or generation change must revalidate keys before display and again before dispatch. Never widen to the library. Keep the existing bounded rotation restore, including the 500-key search limit.

**Person photos.** Feed the same empty set to PersonPageHostedSelection.onSelectionChange, null to leave. PersonPageRoute binds the shown list, person opening, permission and People generation. Keep the independent **Remove from this person** entry. It starts the existing empty task on a page with at least two eligible photos. In selection More it calls PersonPageRemover only when canRemove accepts a non-empty proper subset. Completion clears the matching selection and updates membership. Never send that operation to file deletion, album removal or Hide person. Retain the standalone removal path if the page has no shared host. Do not promise general Select there until hosted.

**Entities.** Albums and People need new typed selection state in their hosts. Reuse the count, All, Back, slab layout, SelectionCheckCircle and message lane. Supply entity actions in place of media callbacks. Never convert a cover, strip, list UID or person key into a batch of media. Freeze displayed order during selection, suspend row navigation and secondary controls, and keep scrolling. All skips ineligible objects. Explain their unavailability in semantics and omit their rings. Clearing the last pick returns to zero. Back discards the set, restores the prior order, scroll anchor and focus, and writes nothing.

| Entity and evidence | Eligibility and operation | Binding and reversal |
|---|---|---|
| Albums · [one](evidence/one3/frames.html#albums-single-dark200) · [mixed](evidence/one3/frames.html#albums-mixed-light) | Only current visible, nonempty MediaStore folders in the Hide albums catalogue with a valid AlbumBucketKey(volumeName, relativePath). Exclude list/living UIDs, virtual empty folders, utility rows and inaccessible buckets. Mixed list and folder pages select folders only. **Hide albums** for one or more. **Add to Home screen** second for exactly one shortcut-capable folder. | Wire AtlasAlbumsScreen to a set update based on MainActivity.toggleHiddenAlbum and HiddenAlbums.read/write. Union eligible keys once. Hidden folders leave Albums and Pictures, files stay intact. Undo subtracts only new hides. Later, Albums → More → Hide albums → clear the checked folder in HideAlbumsScreen. |
| People · [mixed](evidence/one3/frames.html#people-mixed-dark200) · [result](evidence/one3/frames.html#people-undo-light) | Only current named native PersonKeys with the same authority as PersonPageTarget.Named, visible, neither hidden nor ignored. Exclude imported rows, unnamed groups, help rows and stale identities. **Hide** applies to the selected people. No mixed hide/show toggle. | Wire PeopleHomeScreen through MainActivity to the same authorised commit used by PersonPageRoute (824–31), PeopleReviewAction.SetPersonHidden(key, true). Serialize and re-read after each commit. Undo uses false. Durable Unhide is People → More → Hidden → person → Show this person. Ignored people has its own recovery. |

Album Pin on main is a launcher request, with no companion Unpin callback. Use onPinAlbum → AlbumShortcuts.requestPin for **Add to Home screen**. A request accepted for handling is no proof of placement. Leave the folder selected on return, report “Home screen shortcut unavailable” on refusal and allow retry. The launcher owns shortcut removal. AlbumCatalog’s fixed rank also limits reorder and supplies no editable pin flag. Preserve hold and release for cover and shortcut, drag to reorder movable folders, TalkBack moves, pinch and View. In browse mode a People row still opens its page and Add name still names a group. Do not commandeer these gestures for multi-select.

On entity submit, lock repeat taps, announce progress, recheck scope and target state, and skip objects already at the target. For a changed eligibility set, update the count and require a fresh action on survivors. Never blindly toggle on retry. Count confirmed changes only. On full success return to the same list with [2 hidden → Undo](evidence/one3/frames.html#albums-undo-dark). On partial success remove confirmed picks and keep failed eligible IDs checked, with [1 failed → Retry](evidence/one3/frames.html#people-retry-dark) or [album retry](evidence/one3/frames.html#albums-retry-light200). Retry only those IDs. A revoked grant clears invalid content immediately and routes to access recovery. The bulk coordinator, confirmation of writes, failure handling and scoped inverse are proposed wiring. SharedPreferences.apply alone cannot attest durable success.

## Finding 2 · Ordered menus and destination coverage

Extend AtlasGalleryHeader / AtlasHeaderOverflow (AtlasGalleryDesign.kt 827–31, 1134 onward) and share its ordered rows with LocalSearchControls (219–31). Stop auto-appending Settings. Keep the recovery callback independent of menu membership. More disappears with the last row. Filter these lists **before** rendering. Select requires a settled, current, accessible source, an idle selection host, at least one eligible object and an executable contextual operation. Suppress stale or ineffective rows. Recheck on tap.

| Screen | Order when offered | Conditions and current owner |
|---|---|---|
| Pictures | Select → Settings | MainActivity root only, outside albums, types, scoped results and task pages. Settings survives an empty library. Keep View separate. |
| Folder | Select → Declutter → Rename folder → Delete folder | AlbumPages.folderMenu (since #1227; before it PhotosHeader.photosHeaderMenu) and MainActivity.canDeclutter require an actual settled directory and selected source for Declutter. Use existing rename availability and delete predicates. Retain “Items go to Trash” for real deletion. Preserve the unavailable rename reason as status without a tappable action. An Atlas empty folder keeps its own Rename folder → Delete folder only. |
| List / living | Select → Edit rules → Rename album → Delete album | Edit rules only with a living rule. Reorder the existing entries. Keep management for a valid editable empty list. Delete album retains “Photos stay on your phone” and Undo. |
| Type and Favourites | Select | Virtual collections lack folder operations. Empty or blocked leaves no More. |
| Albums | Select → New album → New folder → Stories → Photo DNA → Hide albums | AtlasAlbumsScreen 464–77. Keep each bound creation or destination callback even when no folder qualifies. Keep Hidden and Trash utility rows and existing list management. |
| Collections landing | Stories → Photo DNA → Hide albums | CollectionsLanding 103–114. Navigation rows have no selection host. Preserve all three destinations here too. |
| People | Select → Hidden → Ignored people → Scan now | MainActivity.peopleMenu and PeopleHomeScreen 322–34. Scan requires a valid permission epoch, callable scan and available phase, with no competing run. Keep Turn on, Discover faces on empty, manual stop and Settings pause/resume where supplied. |
| Person photos | Select → Add name or Edit name → Cover photo → Merge with… → Remove from this person → Set birth date or Edit birth date → Hide this person or Show this person → Ignore this person or Stop ignoring this person | PersonPageScreen 248–67. Cover photo retains Change profile picture’s named-person face picker. Require a valid merge target, facts and callbacks for date and ignore, mayHide and non-ignored for visibility. Switch wording by current state. Preserve naming even when photos cannot be selected if editing is still authorised. |
| Search landing / no matches | Filters | LocalSearchControls toggles extraFilters. Keep search history, suggestions and eligible Save as living album in place. |
| Search results | Select → Filters | Preserve Filters while results refresh when usable. Scoped hosts with no Filters callback offer Select alone. |

**Photo action order.** MainActivity 6188–6310 supplies the callbacks. Keep MediaActionSet and SamsungSelectionChrome’s direct transfer slot. On S24+ the pill reads Share → Delete → Add to album → More. List and living membership substitutes Remove (spoken “Remove from album”). Selection More reads Favourite or Unfavourite → Create (2–50 stills) → Remove from this person (eligible person subset) → AI Edit (one still) → Swap person (supported single still) → Copy to folder → Move to folder → Hide. Omit unbound rows. Favourite toggles according to whether all are favourites. Keep platform checks for trash, favourite and transfers, Android consent, Share limits (500 items and 400 KB) with the reason before tapping, and batch progress, Cancel remaining and retry per [parity §5](../product/SAMSUNG_PARITY_SPEC.md#5-selection-menus-settings-pr-5). Selection More never repeats direct album actions.

**People queues.** [The help card](evidence/one3/frames.html#people-return-light200) keeps Same person? → New faces to name → Mixed-up groups. Use peopleHelpRows, omitting zero or unbound queues, allowing an unknown Same person? count and falling back to unknown observations for new faces. Show skipped stays inside Same person?. Keep hidden split review in Hidden. One6aPeopleHelpEvidenceTest exercises the card. These are already outside More. Do not reintroduce or remove them.

### The only proposed destination removal is duplicate Settings

The following paths are verified against source connections, pending end-to-end testing. Dismiss overlays and exit selection first. Each row ends with the same [Pictures More](evidence/one3/frames.html#pictures-menu-dark200) → [Settings](evidence/one3/frames.html#settings-open-dark200) → Back → [Pictures](evidence/one3/frames.html#pictures-return-dark200). Back from diagnostics or insights pops that child first. Preserve Pictures position through recreation. There is **no Pictures gear**.

| Former automatic entry | Path to root Pictures |
|---|---|
| Collections landing and Albums header | Tap Pictures on the slab. |
| Folder, list and living details | Back via closeAlbumRoute to Albums, then Pictures. For a route launched from insights, Back restores insights, then Settings and its origin. Exit to the slab before navigating. |
| Recent, other types and Favourites | Back to Collections, then Pictures. |
| People and imported result headers | Close the result to People, then Pictures. From a named person page Back to People first. That page has no duplicate Settings to remove. |
| Search landing and results, including local Search bars | Close IME and scoped search as needed, then Pictures. For face or similar results close to the originating viewer or grid, leave the viewer and use Pictures. |
| Other shared-header callers, including insights | No implicit append. Back from insights already reaches Settings. Keep explicit access and indexing recovery actions. |

MainActivity 6997–7036, 8060, 8137, 8224 and 8603 supply the header and Search callbacks. Separate the Albums access-failure action (AtlasAlbumsScreen 522), scene Library status, visual-index and storage detours from routine navigation. They remain targeted recovery, never extra overflow entries. SettingsBackNavigationJourneyTest currently opens from each tab and expects that tab back. Replace those openers with the paths above, assert absence elsewhere and return to **Pictures** for this temporary entry. Keep tests of nested Back and recreation. In [#1219](https://github.com/LPStruiksma/atlas-gallery/issues/1219) prove Collections → header gear → Settings → Back → Collections, then atomically retire Pictures → Settings. If the gear is absent keep the temporary row.

Keep Stories and Hidden until #1219 proves their Collections paths, Photo DNA and Declutter until [Clean up](https://github.com/LPStruiksma/atlas-gallery/issues/1222), Hide albums until a tested management replacement exists, Hidden people and Ignored people until their respective [People migration](https://github.com/LPStruiksma/atlas-gallery/issues/1221) paths are proved, and scan controls until [Settings](https://github.com/LPStruiksma/atlas-gallery/issues/1213) covers them. [Visible Search filters](https://github.com/LPStruiksma/atlas-gallery/issues/1228) retire Filters only once usable. Then landing loses More when empty and results keep Select. No speculative removal in this slice.

## Finding 3 · Android reference comparison

Documentation inspected 2026-12-27. These observations refer to the published examples. No Samsung device comparison is claimed.

| Reference | Observed pattern | ATLAS adaptation |
|---|---|---|
| Android Developers, [Compose menus](https://developer.android.com/develop/ui/compose/components/menu) | An overflow button controls expansion, items have individual callbacks, dismissal closes the popup and longer lists scroll. | Keep that behaviour and the familiar trailing trigger. Use a bottom-aligned sheet of paper rows for thumb reach and text growth. Keep destinations only under the staged rule in [One Atlas §§3–5](ONE_ATLAS.md). |
| Android Developers, [Add menus, contextual action mode](https://developer.android.com/develop/ui/views/components/menus#CAB) | Long-touch or a check can start a temporary mode with actions for multiple objects and an upper contextual bar. | Keep the count above and actions near the thumb. Explicit Select permits zero picks and gives TalkBack and gesture-independent entry. Hold still starts photo selection, while Albums needs hold for cover, shortcut and reorder. Distinct ID sets let people hide a person or album without affecting every underlying file. |

## Finding 4 · Stress and recovery matrix

Every selectable scope includes the five unavailable states below. Use the screen links to compare the same state across scopes. The board varies illustrative data independently of live library permissions.

| Frame pair | Transition and acceptance |
|---|---|
| [Empty type](evidence/one3/frames.html#type-empty-light) · [empty folder](evidence/one3/frames.html#folder-empty-dark200) | No check targets. Type has no overflow. A valid empty folder retains management. On a zero-result search keep Filters. |
| [Loading](evidence/one3/frames.html#people-loading-dark) · [busy](evidence/one3/frames.html#living-busy-light200) | Initial read uses AtlasEmptyState and the sphere arc. Refresh keeps authorised pixels. Withhold Select while the operation owns the source. Restore on settlement. |
| [Error](evidence/one3/frames.html#albums-error-light200) · [retry result](evidence/one3/frames.html#albums-return-light200) | Announce failure, focus Retry, reload the same source, restore the previous anchor. Another failure leaves Retry reachable. |
| [Inaccessible](evidence/one3/frames.html#person-access-dark200) · [after grant](evidence/one3/frames.html#person-return-dark200) | Hide protected pixels. Review access invokes the grant host. On denial stay here with Back. On partial grant bind only readable keys. |
| [Large library](evidence/one3/frames.html#pictures-large-light) · [enlarged](evidence/one3/frames.html#pictures-large-dark200) | 100,000-photo fixture. Keep lazy rows, stable date anchor and scope-bound All. Test real performance separately. |
| [Menu top](evidence/one3/frames.html#person-menu-light200) · [end](evidence/one3/frames.html#person-end-light200) · [Albums end](evidence/one3/frames.html#albums-end-dark200) | Wheel or drag within the sheet. Reveal the entire focused row. Preserve final padding above the gesture inset. Back or outside restores the opener without executing a row. |
| [Landing IME](evidence/one3/frames.html#landing-typing-light200) · [Filters](evidence/one3/frames.html#landing-keyboard-light200) · [results IME](evidence/one3/frames.html#results-keyboard-dark200) · [zero](evidence/one3/frames.html#results-zero-dark200) | Reserve the keyboard height once. Select closes menu and IME, preserves the query, greys and locks search. Back ends selection before leaving results. Restore editing on focus, with no unsolicited keyboard. |
| [Person actions](evidence/one3/frames.html#person-actions-dark200) · [Back](evidence/one3/frames.html#person-picked-dark200) · [cancel](evidence/one3/frames.html#person-return-dark200) | First Back closes contextual More. Second Back cancels selection. The next Back leaves the page. A cancelled predictive gesture commits nothing. |

**Reach and focus.** The 360 × 780 dp proposal assumes 3 px/dp, a 24 dp top cutout band and 24 dp gesture band. Recompute from actual safe and IME insets. Keep More’s 48 dp hit box inside the safe top. The bottom sheet ends at y 746 dp or 496 with the illustrative 250 dp keyboard. A tall menu may require a reach for Select. Keep rows scrollable, contextual actions in the lower band and system Back available from either side. At 200% use the compact headline, wrap long rows and stack slab actions. Scroll the last content row clear of the measured slab and single message lane.

TalkBack order is Back where applicable, heading, View or search controls, More, content in reading order, then navigation. In a modal sheet isolate the background, announce the pane and focus the first enabled row. Restore More on dismissal, or the heading if it vanished. Select moves focus to the selection heading and announces scope and count, then All with checked state, eligible objects by visual order and the action pill. Announce a row once with name, count and checked state. Decorative crops and rings are silent. Retain focus on toggle and announce count changes politely. After cancellation restore the initiating tile for hold or More for explicit entry. After successful hide focus the next surviving row or empty heading and expose Undo. Do not steal focus on background refresh.

## Finding 5 · Editorial and craft cell K

[Editorial](EDITORIAL.md) sets the visual values over [Quiet Frame](QUIET_FRAME.md). Follow the [shared parts precedent](ONE2_PREFLIGHT.md). Annotations live beside the phone.

| Detail | Design measurement |
|---|---|
| Paper and ink | Light ground #FBFBF8, ink #0E1030, secondary #5A5F7A, rule #E3E4EC. Dark ground #000000, ink #F2F3F8, secondary #9AA0B8, rule #24263A. Sheets reuse paper, 22 dp corners and 1 dp rules. |
| Hierarchy | Funnel Display 700 at 52/54 sp, −0.045 em. Compact 32/36 sp doubled at 200%. Funnel Sans 600 at 18/24 for sections, 15/22 for menu actions, 14/20 secondary. Day number Display 300 at 44 sp. |
| Space | 20 dp content gutters, 178 dp day hero, 2 dp photo gaps, 4 dp tile corners. Targets at least 48 dp including All and icon hit areas. Menu rows 52 dp minimum or 72 dp at 200%, growing for wraps. Slab radius 24 dp. |
| Signature | Top leading corner of the photo, album cover or first portrait in the person strip. A 22 dp lapis sphere with 2 dp white halo and check replaces the empty ring. The whole object toggles. For ordered tasks substitute pick number. Brand fill #2639C9 / #3448E0 and brand text #2639C9 / #8C9BFF. |

| Cell K question | Assessment of these drawings |
|---|---|
| Real imagery | Embedded [ONE-14 stock](one14-fold-frames/photos/) from Lorem Picsum under the Unsplash licence. Fictional people and counts. The same source crop represents Ada across person and People frames. No personal media. |
| Captions | Landscape results carry a matching query. Counts refer to the whole fixture, including offscreen members. Portrait strips use zoom variants of a single portrait per identity. Repetition is visible, especially on Ada’s page. Use varied licensed same-subject shots for implementation evidence. |
| One idea | At rest the headline leads into the image or first collection row. Selection replaces the headline. At 200% the action slab folds to two rows so the marked pair stays legible. No floating panel of instructions. |
| Copy | Counts, dates and names carry context. Removed duplicate queue links and redundant Settings chrome. The deletion consequence is adjacent to its operation. |
| Accent | Compare [photos](evidence/one3/frames.html#pictures-picked-light200), [folders](evidence/one3/frames.html#albums-picked-dark200) and [people](evidence/one3/frames.html#people-picked-light200). The same small mark holds state without tinting an entire photo. Only active controls, brand and date share lapis. |
| Premium test | Against the photographic rhythm of Apple Photos, Google Photos and magazine spreads, the full-width image, short labels and restrained rules give priority to content. The repeated portraits and density of the transitional person menu are the weakest points. Keep varied imagery and test the final scroll stop. Avoid adding another card or accent to distinguish destinations. |

## Evidence handoff

Local checks on the uncommitted proposal used Node with a minimal DOM stub to resolve the 456 index entries and librsvg to rasterise every SVG at 1080 × 2340. Representative frames were inspected visually. Browser layout, input and PR-head evidence remain unverified.

The local board can be checked with the following browser-console probe after opening the downloaded file. It visits each fragment, waits for fonts and layout, checks one matching SVG and its intrinsic dimensions, and restores the original fragment.

```js
await document.fonts.ready
const start = location.hash
const links = [...document.querySelectorAll('#index a')]
const ids = new Set(links.map(a => a.hash))
if (links.length !== 456 || ids.size !== links.length) throw Error('Index mismatch')
for (const hash of ids) {
  show(hash)
  await new Promise(requestAnimationFrame)
  const frame = document.querySelector(hash)
  if (document.querySelectorAll(hash).length !== 1 ||
      frame?.getAttribute('width') !== '1080' || frame?.getAttribute('height') !== '2340' ||
      frame.viewBox.baseVal.width !== 360 || frame.viewBox.baseVal.height !== 780)
    throw Error(hash)
}
show(start)
```

At the evidence PR head, pin the board and matrix links to that SHA, run the browser check, inspect both themes and enlarged states, and attach the five responses above. Require green exact-head CI and independent evidence review. After merge report both immutable links to [#1212](https://github.com/LPStruiksma/atlas-gallery/issues/1212) for Strategy’s revised brief and independent design recheck.

For the later implementation, add OneAtlasMenusJourneyTest and extend SettingsBackNavigationJourneyTest, AlbumsJourneyTest, LivingAlbumsJourneyTest, SearchSelectionJourneyTest and PersonPageSelectionJourneyTest. Replay Sys1AlbumPinJourneyTest and One6aPeopleHelpEvidenceTest. Exercise actual callbacks, mixed scopes, stale grants, gestures, Back, recovery, keyboard, insets and accessibility. Require the parent’s own independent preflight, exact-head Gradle and emulator CI, S24+ runtime renders and independent review. This board supplies none of those verdicts.
