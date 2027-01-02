# WORLD-ZOOM #1784 — design preflight

**Status:** pre-build design package. **Not Design: PASS.** This package is designed for independent Review before Android work. [Unit #1784](https://github.com/LPStruiksma/atlas-gallery/issues/1784) · [WORLD-START design](../world-start-1777/README.md) · [source board](../signature-ideas/11-zoom-out-to-the-world.jpg).

## The composition

Pictures remains the home; World is the fourth *zoom level*, not a third tab, route or independent map screen. Keep the existing Pictures/Collections/search slab. Above it, the Editorial headline reads **World**, with a plain count of photo places and GPS-less photos. The photographic, orthographic sphere is the same held sphere as WORLD-START #1777, with the **same** Natural Earth land-point source `../world-start-1777/land-points.json`, projection, clustered pin semantics and licensed `../world-start-1777/photos/` assets. Do not copy land data or build another renderer. Paper `#FBFBF8` light, black `#000000` dark, ink `#0E1030/#F2F3F8`, lapis `#2639C9/#3448E0`, brand text `#2639C9/#8C9BFF`. Editorial display headline 52/54 sp; subordinate text Funnel Sans. Lapis only for active place, level selection and active action.

The interface shows one hero globe, not a row of cards, no slogans, raw coordinates or upload/cloud elements. A small **Day · Month · Year · World** level selector is a visible counterpart to pinch and allows return to Year without a gesture. A place is drawn with the latest photo chip, a count-proportional held-sphere pin and an accessible touch region. Large clusters get a chip; overlapping places resolve through the ordered places list, never through an invented extra pin. The offline sphere rotates only while dragged.

## Frame/state matrix (phone viewport 1080 × 2340 / 360 × 780 dp)

| Frame | Theme | Geometry and content | Interaction/state |
|---|---|---|---|
| [01-world-idle-light](frames/01-world-idle-light.svg) | Light | World headline, 13 photo places, 5,450 GPS photos, 1,200 without location; hero sphere centered on Europe, 4 photographic chips; bottom slab retained | Year→World outward pinch; World active; Year scroll anchor retained |
| [02-place-sheet-light](frames/02-place-sheet-light.svg) | Light | Same globe darkened subtly; sheet integrated over lower part of sphere with **Amsterdam · 2,140 photos**, latest three photo thumbnails in real-shape strip, **Open** | Tap Amsterdam; Open filters/jumps Pictures to its photos and returns zoom to Year; swipe down or Back closes sheet |
| [03-rotate-light](frames/03-rotate-light.svg) | Light | Sphere reoriented to North America with New York photo pin visible; headline and slab do not move | One-finger drag rotates sphere; never auto-rotates; chip positions track projection |
| [04-no-gps-light](frames/04-no-gps-light.svg) | Light | Unlit sphere, **No photos with places yet**, **1,200 photos without a location** | No invented pins, no permission prompt; year return still works |
| [05-year-return-light](frames/05-year-return-light.svg) | Light | Year tile grid remains at the user's saved scroll anchor, year-level selected | Inward pinch on World returns to same date and visual anchor; alternate Year control works |
| [06-world-idle-dark](frames/06-world-idle-dark.svg) | Dark | Same real photo set and geometry as 01 with dark tokens | Color contrast and meaningful active lapis |
| [07-place-sheet-dark](frames/07-place-sheet-dark.svg) | Dark | Amsterdam sheet with same data as 02 | Sheet and bottom slab remain readable, not cards inside cards |
| [08-world-idle-font200](frames/08-world-idle-font200.svg) | Light, 200% font | Globe shifts down under the enlarged World title and three reflowed count lines | Keep 48 dp targets; level choices wrap to two lines if needed, none clipped |
| [09-place-sheet-font200](frames/09-place-sheet-font200.svg) | Light, 200% font | Enlarged sheet title deliberately ellipsizes to **Amster…** inside the 16 dp edge-safe area; one photographic thumbnail and larger Open remain above shared navigation | 58 dp Open action is unobscured at y=518–576 dp; gesture hints live in accessibility labels/documentation, not explanatory on-screen text |
| [10-place-sheet-long-name](frames/10-place-sheet-long-name.svg) | Light, long name | **Sant Julià de / Lòria, Andorra** wraps over two lines within the 16 dp edge-safe area; count, three latest photos and Open remain visible | Long-name wrapping is shown at the 1080×2340 viewport without clipping the 58 dp Open target |

The photo chips are clamped to x=16–344 dp (at least 16 dp from the edges); the 200%-font sheet title is intentionally ellipsized and a separate long-name state shows two-line wrapping. No gesture-explanation captions appear in the rendered screens; Back/swipe guidance remains in this documentation and accessibility specification.

All displayed counts and places are **synthetic**, not a claim about a real library. The four-panel storyboard remains a **concept only**. Generate the ten 1080 × 2340 phone frames from `make_frames.py` using WORLD-START's existing Natural Earth land points and licensed sample photos. Those frames are pre-build synthetic prototypes, not emulator captures; an independent reviewer must still inspect them before `Design: PASS`.

## Reproducible photographic preflight

Ten pre-generated phone-sized SVG state frames are committed in `frames/` alongside the four-panel concept. They refer to the existing licence-clean sample JPEGs by relative repository path, and use the exact same Natural Earth point data as WORLD-START. These frames are illustrative SVG artwork, **not Android screenshots**. Independent Chromium raster review occurred on earlier heads; the final ten-frame head still requires independent visual inspection.

Run `python3 docs/design/world-zoom-1784/make_frames.py` from the repository root. This produces ten standalone SVG files under `frames/` at 1080 × 2340, with relative photographic image links to `../world-start-1777/photos/`, no new source data, and documented synthetic counts. Render to PNG with a local SVG renderer or browser for visual review. The committed SVG files are 1080 × 2340 vector frames, not pre-rendered PNGs; linked JPEGs must resolve from this repository checkout. Reviewer must visually verify actual photographic crops, layout at 200% text and 48 dp targets before a PASS. The previous `world-zoom-preflight.svg` remains an early concept board, not approval evidence.

**Source-geometry corrections:** in normal light/dark place sheets, the 58 dp Open action occupies y=572–630 and the screenshot carries no explanatory close caption; the retained navigation slab begins at y=684. The large-font sheet uses 60/32/30 sp for title/count/section text, a 28 sp Open label, and no explanatory close-caption text. Its Open target is y=518–576. In the large-font idle state, count lines reflow and the globe shifts downward. These are source layouts to verify visually with an SVG/browser renderer, not a claim of raster-tested accessibility.

## Interaction, accessibility, data

- World entered only past Year via pinch-out, committed on gesture settle. Preserve the Year grid anchor and sort/filter context. Returning by inward pinch or explicit **Year** restores the same anchor, without changing media order.
- Drag rotates the orthographic sphere using gesture deltas; tap selection must be cancelled after an actual drag. Back from place sheet closes only sheet. Bottom Pictures navigation remains in the same home.
- Pin clustering and counts use locally indexed GPS only; include media with missing GPS in a separate count, not the sphere. The location grant from PR #1722 is a build dependency; no permission dialog is introduced here.
- TalkBack counterpart: a list of places sorted by count, each read as “Amsterdam, 2,140 photos”; name, count, Open and Back have labels. World is a reachable level; every gesture has a tappable equivalent.
- Exact-head implementation proof later: JVM cluster and transition tests, 150k-library frame-time evidence, light/dark/200% emulator evidence including sheet and return anchor. The current design turn does **not** implement code.

## Dependencies and review questions

Build reuses WORLD-START #1777's shared globe only when that code is merged, and checks `TimelineLayoutSwitch` ownership versus #1641 and atlas overlay #1412 before changing gestures. PR #1722 permits actual GPS extraction. Reviewer must inspect **drawn** frames before PASS, including true photographic crops and whether the sphere/level bar feel one part of Pictures; answer the Editorial craft bar explicitly: **would a top product designer ship this screen as is?**

No owner media or GPS records are used. No code change is included.
