# SEARCH-START #1651 — pre-build synthetic S24+ wireframes (2026-12-09)

Eight authored SVG frames, each **1080 × 2340 pixels**; **not** screenshots of the Android app or an emulator. Face images are synthetic geometric placeholders. SVG uses declared Funnel Sans with Arial fallback; typeface fidelity is not claimed. A design density assumption of **3 px/dp** (360 × 780dp), not a measured S24+ setting, is used for tap-target calculations.

| Frame | State |
| --- | --- |
| [01-populated-ime](01-populated-ime.svg) | Populated, recents and keyboard |
| [02-history-off-ime](02-history-off-ime.svg) | History disabled and keyboard |
| [03-no-people-ime](03-no-people-ime.svg) | People unavailable and keyboard |
| [04-person-results](04-person-results.svg) | Person facet selected and keyboard dismissed |
| [05-video-results](05-video-results.svg) | Videos selected and keyboard dismissed |
| [06-huge-people-200pct](06-huge-people-200pct.svg) | 68+ people and 200% font stress: proposed wide stacked controls in a scrolled keyboard-open view |
| [07-dark-populated](07-dark-populated.svg) | Dark theme and keyboard |
| [08-no-eligible](08-no-eligible.svg) | No eligible suggestions and keyboard |

### Measured frame coordinates (px)
* IME-open: synthetic keyboard starts at **y=1550**; suggestion scroll viewport **y=300–1260**; expanded Search bar **(32,1275), 1016×140**; navigation slab **(178,1427), 724×116**. The bar is **above** the slab, both above keyboard (slab ends y=1543). This demonstrates proposed non-overlap **in the wireframe only**; actual Android window-inset/slab behavior needs independent emulator measurement.
* IME-closed results: Search **(32,2050), 1016×140**, slab **(178,2202), 724×116**; active facet at **(52,475), 315×151**.
* Face portraits: **168px diameter = 56dp assumed**; actionable All people target **438×150px = 50dp tall**, shortcut controls **148px = 49.3dp tall**; 48dp minimum for all tap regions.
* Insets at y=0…80 (illustrative status region) and y=2320…2340 (gesture line concept) require platform validation. Horizontal People overflow depicts top five eligible named groups, navigable via scroll and TalkBack, with All people at end.
* 200%-font and dark variants are **design stress sketches**, not actual accessibility/theme settings or captured screen responses. Content is clipped to the scroll viewport so it must scroll to expose overflow rather than place touch targets under keyboard.

### 200%-font correction after independent preflight
The 2026-12-09 [preflight finding](https://github.com/LPStruiksma/atlas-gallery/issues/1651#issuecomment-7542181677) identified overflowing fixed-width controls in frame 06. Frame 06 now replaces three narrow side-by-side shortcuts with **940px-wide stacked rows** (minimum 148px/49.3dp tall under the 3px/dp assumption) and breaks “This month in earlier years” into two lines within a 212px-high row. At 66px type, the longest unwrapped row labels have ample 874px interior width. **All people** is now a 700×150px button at x52–752, y1075–1225 (50dp high under the stated density assumption). The horizontal strip remains independently scrollable, with full names announced by TalkBack; clipping is the vertical scroll viewport at y300–1260, not text clipping inside chips. The keyboard-open synthetic frame displays the first portion of a scrollable list; lower rows are intentionally out of frame, not absent or placed behind the keyboard. This same frame schematically shows All people at the *end* of a horizontally scrolled strip, not at the same horizontal offset as the initial faces. The independent preflight should assess this convention explicitly, rather than count it as a tested scroll transition. Scroll to expose each full control before interacting, with the fixed search bar/slab unchanged.

Still unverified: the synthetic geometry does not establish Android dynamic type layout, touch bounds, scroll mechanics or actual IME occlusion. Those are mandatory post-build emulator checks.

### Data/behavior contract
People: only named person groups with at least one accessible searchable media item; sorted by accessible photo count descending, normalized display name ascending, stable person ID ascending. Top five in horizontal preview, full accessible names and All people route. No similarity-confidence claims. Tap reuses existing person search with removable chip; Back dismisses IME first.

Shortcuts appear only if already-loaded *accessible* data proves a result: Videos, Favourites, Screenshots, This month in earlier years (month same, year less than current local year), Largest files (known supported size). No blocking data fetch on opening Search, no fake loading/no false zero. Empty state omits all empty sections; history-off retains People/shortcuts. Partial library grants yield only granted rows.

### Identity and references
[Quiet Frame](https://github.com/LPStruiksma/atlas-gallery/blob/main/docs/design/QUIET_FRAME.md) governs light/dark ground, surface, ink, ink-secondary, brand-fill/brand-text; Search above centred lapis slab with held-sphere search mark. Proposed Funnel Sans section 18/24sp and body 15/22sp must be checked with actual bundled fonts. Non-brand fills in illustration represent only synthetic content and keyboard.

Reference observation scope checked **2026-12-09**: [Android Material 3 SearchBar](https://developer.android.com/develop/ui/compose/components/search-bar) documents expandable suggestions/results; this proposal adapts it to the existing bar rather than adding a second bar. [Immich face recognition](https://docs.immich.app/features/facial-recognition/) documents face-thumbnail navigation; **not** evidence of search placement or count sorting. ATLAS count sorting and horizontal preview are deliberate departures. No proprietary assets/screenshots copied.

**Still unproven:** actual app geometry, platform insets, font loading, 200%-scale interactions, TalkBack order, keyboard host resizing, dark accessibility contrast. These need independent pre-build critique and, after implementation, exact-head Android rendered UI journey and green CI. No Node/Gradle/emulator tests were run. This PR changes **design evidence only**, not code or runtime behavior.