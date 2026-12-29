# TRIP-ROUTE #1786 · pre-build design frames

Drawn frames for [#1786](https://github.com/LPStruiksma/atlas-gallery/issues/1786) (signature idea 13, "The route"). They answer the BLOCKING design preflight [7595034105](https://github.com/LPStruiksma/atlas-gallery/issues/1786#issuecomment-7595034105) against the brief [7588625286](https://github.com/LPStruiksma/atlas-gallery/issues/1786#issuecomment-7588625286). This folder is design only. It holds no app code.

Start from `00-overview.jpg`, which shows all 17 sheets. Each sheet in `frames/` is the 1080 × 2340 px phone (360 × 780 dp at 3×, S24+) with a notes column beside it. Magenta marks are annotation only: numbered callouts, dashed touch targets and hatched system insets. Green boxes in `08-talkback` are TalkBack focus stops.

| # | State | Frames |
|---|---|---|
| 00 | Reference row: Atlas Stories grid and player as built on main | `00-reference.png` |
| 01 | Route page, trip with 5 GPS stops over 6 days | `01-route.png`, `…-dark.png`, `…-font200.png`, `…-dark-font200.png` |
| 02 | Back from a day: route restored, day 3 selected, strip scrolled to it | `02-day-selected.png`, `…-dark.png` |
| 03 | A day of the trip (day 3) | `03-day.png`, `…-dark.png`, `…-font200.png` |
| 04 | Play the trip: travelling between day 2 and day 3 (also covers Remove animations) | `04-between.png` |
| 05 | Play the trip: a photo playing | `05-playing.png`, `…-font200.png` |
| 06 | Play the trip: paused | `06-paused.png` |
| 07 | Trip with fewer than 2 GPS stops: the normal story (also covers location revoked) | `07-fallback.png` |
| 08 | TalkBack focus order on the route page | `08-talkback.png`, `…-dark.png` |

The player ground is `#000000` in both themes, so player frames (04 to 07) are drawn once. Route and day pages come in Editorial paper (light) and black (dark).

## Design decisions

- **Inside Stories, not beside it.** Collections → Stories → the trip's tile. A qualifying trip opens on its route page; Play the trip enters the existing Stories player. No new tab, entry point, sheet or player.
- **The route is the hero.** Editorial headline (trip name 52 sp, "March 2026" on its baseline, a factual line of days, stops and photos, a 1 dp rule), then the full-bleed route, then "Follow the route", then the pinned "Play the trip". The covers are the photos that carry the screen.
- **Honest map.** The backdrop is a coastline drawn on the phone from bundled public-domain data (Natural Earth 1:50m land): land a shade off paper, coast 0.8 dp, a 28 dp fade at the top and bottom edges. There are no tiles, streets, place names or network calls. The dotted line is straight between stops, because it connects observed places and does not claim a road.
- **One stop per GPS day.** Each stop is an exact point plus a 52 dp round cover on a short leader. Covers are placed by a deterministic greedy placer, so stops 25 km apart (days 3 and 4) never hide each other. The 56 dp cover is the target, and the decorative line is not.
- **Every day is listed.** The strip shows all days in order, including a day whose photos have no location (day 5, "No location"). It is also the full TalkBack alternative to the map.
- **Lapis discipline.** On the route page "Play the trip" is the only lapis element. Selection (frame 02) and the travelling line in the player (frame 04) are active states, so they may use it. The day number in the day lede follows the Editorial Pictures grammar.
- **Day page = the Pictures day page.** It uses sub-page headline, day lede, hero and justified real-shape rows, so a trip day looks like a day in Pictures, filtered to the trip.
- **Player, extended.** All of today's controls, gestures, timing, pause and resume, Open photo, Back and saved-position rules stay. The changes are progress grouped per day, a day line under the title, and a 1.6 s "between days" route moment. With Remove animations on, that moment becomes a 1 s still.
- **Fallback is today.** A trip with 0 or 1 stop has no route page. Its tile starts the existing player directly, with no empty map and no message.

## Deviations from the design target (`signature-ideas/editorial/13-the-route.jpg`)

- **No place names** (Füssen, Innsbruck…) on the map or the cards. The brief rules out naming a place from the nearest point, and Atlas has no trusted offline place source. Stops are labelled "Day N".
- **No terrain lines, rivers or roads.** The target's backdrop is drawn art. The only backdrop data we can honestly draw offline is the coastline.
- **No share button.** "Not this: posting anywhere."
- **Bottom sheet → page section.** The target's day strip sits in a sheet with a handle. Here it is a plain section of the page, so no nested sheet is needed and the "one surface" rule holds. "Play the trip" is pinned so it stays in view with the route.
- **Covers on leaders.** In the target, covers sit on the path. Here each stop is a point with the cover beside it, so close stops stay readable.

## Build contract (for the build after Design: PASS)

- **Route builder (pure Kotlin, JVM-tested).** Input: the story's eligible media after StoryPlanner's vetoes (hidden, trashed, excluded, grant epoch, catalogue revision). Days are local calendar days in the device zone, ordered by capture instant with a stable URI tie-break. GPS is valid when it is finite, in range, not (0,0) and not redacted. Points are deduplicated by file identity. A day's stop is the medoid of its valid points, so it is a real photo location and never an average that lands at sea. Several points on one day still make one stop. A trip qualifies when it has at least 2 stops. Longitudes are unwrapped across the antimeridian before fitting.
- **Coastline asset.** Bundle Natural Earth land, 1:50m (world: 545 KB as topojson) or 1:110m (≈ 100 KB). Which resolution is an APK-size call for the build PR. This folder ships only the Iceland rings (`iceland-50m.json`, 8 KB) for the frames.
- **Trip source.** Trip grouping comes from EVENTS-0 [#670](https://github.com/LPStruiksma/atlas-gallery/issues/670) and is not claimed shipped. The route renderer takes any story's eligible media, so a manual story with at least 2 stops can use it too.
- **Location access.** Real coordinates need `ACCESS_MEDIA_LOCATION` (MEDIA-LOCATION-1 #1460). Redacted values count as no GPS, which gives frame 07. A revoked grant re-plans the deck and replaces the page. The feature asks for no permission itself.
- **State.** Selected day and strip scroll are saved with the story key and fingerprint. Back from a day, or from the player, restores them (frame 02).
- **TalkBack.** Strings are in `NOTES["08-talkback"]` in `make_frames.py`. The map backdrop and the line are not focusable.
- **Rollback.** Revert the feature PR. Stories go back to opening the player directly.

## Reproduce

```
python3 make_frames.py frames
NODE_PATH=$(npm root -g) node render.js frames ../../../app/src/main/res/font
```

Run `render.js` from outside the repo, or with `NODE_PATH` set, so Playwright resolves. PNGs are then quantized to 256 colours (PIL, no dither).

Photos are licence-clean Lorem Picsum stock (Unsplash licence), ids 1019, 612, 1053, 938, 1044, 557, 1035, 509, 928, 573, 1039, 1018, 1052, 515, 969, 964, 1036, 559, 905, 901, 1022 and 908. The trip, its dates, stop positions and counts are synthetic. The stop positions stand for Reykjavík, Gullfoss, Skógafoss, Vík and Jökulsárlón, and appear on the frames only as positions, never as names. The coastline is Natural Earth 1:50m land (public domain), via world-atlas `land-50m.json`.
