# Atlas Editorial: the base look (direction C)

Chosen by Lukas on 2026-12-09 at 23:47Z (Claude project thread "Raise Atlas visual design quality"). His words: "I think C probably looks the best and also fits the closest to your photos as a personal story ... North Star." He also wrote that the quiet, minimal direction "looks way too much like just any old regular gallery app", and that he wants a UI that is "creative, out of the box, makes people think, wow, why aren't all gallery apps like this?"

Board with the three directions and the signature ideas: https://claude.ai/artifact/NYi575VBkQugaWwQjEUJ2t (row C). Owner pillars for new ideas: [`signature-ideas/README.md`](signature-ideas/README.md#steer-for-future-idea-rounds-two-pillars).

**Scope.** This file sets the **look**: type scale, page composition, colour use and the craft bar. [Quiet Frame v3](QUIET_FRAME.md) still sets identity, structure and navigation: two places and search, the slab, the held sphere, justified real-shape day rows and the atlas overlay. [One Atlas](ONE_ATLAS.md) still sets order, menus, shared patterns and vocabulary. Samsung parity still sets features and in-feature behaviour. Where this file and Quiet Frame differ on a visual value, this file wins, and the difference is listed under "Amends Quiet Frame". This document changes no app code.

## Idea

**A photo magazine of your own life.** Each day, place and person is laid out like a page: a big typographic headline, one hero photo chosen for it, then the rest at their real shapes. Everyday photos are placed in a context (a day, a trip, a person, a home) where they gain meaning. The chrome is type and white space, not boxes and cards.

## Page grammar

1. **Headline.** Month, person, album or place name in Funnel Display 700 at **52 / 54 sp**, tracking `−0.045em`, in `ink`. The year or count sits on the same baseline in Funnel Display 500, 22 sp, `ink-secondary`. A 1 dp `rule` line closes the headline block.
2. **Day lede.** The day number is set large and light (Funnel Display 300, 44 sp, `brand-text`) beside two lines: "Sunday, Santorini" (Funnel Sans 600, 14 sp) and a plain count line ("31 photos and 2 videos"). The number is a date, not a decoration. The headline over the page says the month, so a lede names it only on the first day of another month and in an album ("May · 6 photos"). No invented captions: a caption is only shown when it comes from the user, a place, people or a real event.
3. **Hero.** A day with 20 or more photos (videos do not count) opens with one photo as wide as the page: 228 dp high at the large size, 180 dp at the medium size, none where every photo already has its own row or where the page is wider than 500 dp. The rest of the day follows in justified real-shape rows (2 dp gaps; 4 dp corner radius in this look). Smaller days have the lede and rows only. The photo is the best one of the day: a landscape photo on which the low frame cuts nobody's head off, then one with a heart, then the one with the best picture of a face (People's own quality measure), then the first. Screenshots and videos never open a day. Atlas chooses in the background and shows the choice from its next start, so a page never changes while somebody looks at it; before the first choice it is the first landscape photo, else the first photo. The crop keeps the faces in view. The page keeps the margins of its headline (`AtlasSpace.Gutter`, 16 dp), so that the month, the day and the photos share one left edge.
4. **Density.** Day zoom is the editorial page. **Pinching out goes to month and year zoom, which stay the dense square-tile grid of Quiet Frame**, so finding one photo fast is never slower than in Samsung Gallery. The hero layout never applies above day zoom.
5. **Viewer.** The photo sits on black at the top. Below it is a **details sheet** in `ground`: date and time (brand-text, 12.5 sp), the place as a 32 sp headline, the people in it, then actions and "More from this evening". Dragging the photo up hides the sheet and shows the photo full-screen on black. The action set and the ring-only filmstrip (2 dp white ring, no sphere) stay as in Quiet Frame and One Atlas.
6. **People and Collections.** A collection page opens with a hero (most pictured person this year, newest trip) and then rows: name (Funnel Display 600, 18 sp), plain count, and a strip of 3 real photos. Portraits are rounded squares (4 dp), not circles.

## Colour

Light theme is the editorial default look; dark follows the system setting (Same as phone, Light, Dark stay as decided).

| Token | Light | Dark |
|---|---|---|
| ground (paper) | `#FBFBF8` | `#000000` |
| rule | `#E3E4EC` | `#24263A` |
| ink | `#0E1030` | `#F2F3F8` |
| ink-secondary | `#5A5F7A` | `#9AA0B8` |
| brand-text | `#2639C9` | `#8C9BFF` |
| brand-fill | `#2639C9` | `#3448E0` |

Lapis marks the brand and what is active: the wordmark, the day number, the slab, the selected sphere, one primary action per screen. Everything else is ink on paper. No second accent.

## Craft bar (Review cell K)

Every UI preflight and every UI Review answers these with the rendered frames, and a "no" is a finding like any other cell:

1. **Real-looking frames.** Frames use licence-clean stock photos (Lorem Picsum, Unsplash licence) or synthetic renders that look like photos. No clip-art faces, drawn mountains or annotation overlays on the screen itself; notes go beside the frame.
2. **Captions match photos.** Every name, place and count matches what the photo shows, and a person looks the same on every frame of a unit.
3. **One idea per screen.** Each screen has one typographic idea (the headline) and one hero. No cards inside cards, no stock Material menus where a sheet or row fits.
4. **No explanatory taglines.** Subtitles are counts, dates or places. Text that explains the feature belongs in the brief, not on the screen.
5. **Accent discipline.** Lapis only on the brand and active things, as above.
6. **Premium test.** Placed next to Apple Photos, Google Photos and a good print magazine, the screen does not look like a template, a student project or a settings page. When the answer is no, the finding names the element that fails (type, spacing, photo choice, colour, chrome) and the fix.

Seats building or reviewing Atlas UI load the `frontend-design` skill (or their platform's equivalent design guidance) before drawing frames.

## Amends Quiet Frame

- Screen title: 52 / 54 sp Funnel Display 700 in `ink` (was 38 / 44 sp in `brand-text`). Sub-screens and sheets may use 32 / 36 sp.
- Light ground: paper `#FBFBF8` (was `#FFFFFF`); a `rule` token is added.
- Day-zoom tile radius: 4 dp (was 8 dp for strips); hero photo per day as above.
- Viewer: details sheet under the photo, which can be dragged away to full screen (was actions on a lapis slab over black). Actions, filmstrip ring and gestures are unchanged.
- Everything else in Quiet Frame and One Atlas stands: two places and search, the lapis slab and held sphere, square tiles from month zoom outward, the atlas overlay, 48 dp targets, no added confirmations, vocabulary.

## Next

A follow-up unit redraws Pictures, viewer, People and the 14 signature ideas on this look, and BRAND units implement it in order (tokens and type first, then Pictures day page, viewer sheet, People and Collections).
