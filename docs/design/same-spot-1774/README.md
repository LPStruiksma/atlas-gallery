# SAME-SPOT #1774 · pre-build design frames

Drawn frames for [#1774](https://github.com/LPStruiksma/atlas-gallery/issues/1774) (signature idea 3, "You stood here before"). They answer the BLOCKING design preflight [7594951267](https://github.com/LPStruiksma/atlas-gallery/issues/1774#issuecomment-7594951267). This folder is design only. It holds no app code.

Start from `00-overview.jpg`, which shows all 25 frames. Each sheet in `frames/` is the 1080 × 2340 px phone (360 × 780 dp at 3×, S24+) with a notes column beside it. Magenta marks are annotation only: numbered callouts, dashed touch targets and hatched system insets. Green boxes in `11-talkback` are TalkBack focus stops.

| # | State | Frames |
|---|---|---|
| 01 | Viewer, chrome on, 3 earlier visits | `01-viewer-3-visits.png`, `…-font200.png` |
| 02 | Details open, 3 earlier visits | `02-details-3-visits.png`, `…-dark.png`, `…-font200.png`, `…-dark-font200.png`, `…-font200-nl.png`, `…-dark-nl.png` (Dutch dates) |
| 03 | Details open, 2 earlier visits | `03-details-2-visits.png`, `…-dark.png`, `…-font200.png`, `…-dark-font200.png` |
| 04 | No match (also no GPS, 0,0, malformed, same day only, look-alike only) | `04-no-match.png`, `…-dark.png` |
| 05 | Chrome hidden (one tap) | `05-chrome-hidden.png` |
| 06 | Pinch zoom | `06-zoomed.png` |
| 07 | A visit opened (2019) | `07-visit-open.png`, `…-font200.png` |
| 08 | Back from the visit: Details restored | `08-back-restored.png`, `…-dark.png` |
| 09 | Details opened before the finder answered | `09-finding.png`, `…-dark.png` |
| 10 | Location not readable (redacted, not granted, revoked) | `10-no-location-access.png` |
| 11 | TalkBack focus order | `11-talkback.png`, `…-dark.png` |

The viewer ground is `#000000` in both themes. Viewer-only frames (01, 05, 06, 07, 10) are therefore drawn once. Details frames come in light (Editorial paper) and dark.

## Design decisions

- **One feature in two existing places, with no new surface.** The feature lives as one line of the existing bottom chrome (01) and as one section of the one Details surface (02). There is no modal, no floating card and no second action bar. The chrome line is type on the existing scrim, plus the visit photos. It hides with the chrome (05), during pinch zoom (06) and while Details is open. Details then shows the full section.
- **Where in Details.** The section sits straight under the capture date and above the file rows. It is the "meaning" part of the photo, as the Editorial sheet orders it: date, place, people, then facts. Details follows the live #details-motion structure: one surface with no handle, scrim or corner. Its colours follow Editorial: paper in light, black in dark.
- **Visits.** The section shows up to three earlier visit days, oldest first, each with year and day. When there are more than three, it shows the earliest, the latest and the one nearest the middle, and the count gives the real number. Each visit is a single target (≥ 48 dp). At 200 % font the visits become one row each, so long localized dates never squeeze.
- **Opening a visit.** Tapping a visit opens the shared viewer on top, with the same-spot set as its items: every visit day plus today, oldest first. You can walk through the years at that spot with a swipe or the ring-only filmstrip. This viewer never offers a further same-spot set, so it cannot chain. Back returns to the starting photo in the state you left it: Details at the same scroll, or chrome on at fit zoom.
- **No lapis.** Nothing in this feature is an active state, so it uses ink, ink-secondary and the rule colour only. The lapis "Details" label and the action slab are the live ones.
- **No speculation.** The row and section appear only when a match is confirmed: GPS on both photos within 150 m, on a different calendar day. Visual similarity can refine which photo stands for a visit day and how it is cropped. It never creates a match alone. While the finder runs, nothing is reserved and nothing is inserted into an open Details surface (09).
- **Copy.** "You stood here before" (title), "3 visits" (count), "In 2019, 2022 and 2024" (chrome line), and "Same spot" with month and year (visit viewer). There are no taglines and no place names. Atlas does no reverse geocoding.

## Deviations from the design target (`signature-ideas/editorial/03-same-spot.jpg`)

- The headline is the capture date, not a place name ("Oia, Santorini"). The brief rules out online maps and reverse geocoding, and Atlas has no trusted offline place name. The Details headline stays as it is live today.
- The current photo is not one of the visit tiles, and no tile carries a lapis ring. The section lists earlier visits only, and lapis is kept for active states.
- The target places the action buttons in the sheet. These frames keep the live action slab and ring-only filmstrip, as Quiet Frame, One Atlas and the Editorial amendments ("actions, filmstrip ring and gestures are unchanged") require.
- A chrome line was added (01) so the feature can be found without opening Details, as Done 1 and 3 of the brief ask.

## Build contract (for the build after Design: PASS)

- **Finder.** A pure Kotlin finder, tested on the JVM, runs over the catalogue's GPS. It uses a 150 m haversine threshold and excludes the same calendar day (local time of capture). Redacted, 0,0, NaN or out-of-range coordinates count as no GPS. Duplicates (same file identity) are collapsed. Visual similarity is optional: when an embedding exists it picks the best photo per day and sets the crop, and it never adds a match.
- **GPS source.** Real coordinates need `ACCESS_MEDIA_LOCATION` from MEDIA-LOCATION-1 #1460 / PR #1722. Until that merges, Android returns redacted values, and the UI shows frame 10 (nothing). The feature never asks for a permission and adds no second permission path.
- **TalkBack.** The chrome line reads "You stood here before, in 2019, 2022 and 2024, button, opens details". Each visit reads "14 August 2019, earlier visit, button". The section heading is a heading. Year and day are merged into one focus stop per visit.
- **Rollback.** Revert the feature PR. The viewer is otherwise unchanged.

## Reproduce

```
python3 make_frames.py frames
node render.js frames ../../../app/src/main/res/font
```

Photos are licence-clean Lorem Picsum stock (Unsplash licence): id 49 (Oia), 1015 (fjord), 1040 (castle), plus filmstrip neighbours 10, 28, 29, 57, 103 and 116. The earlier visits are crops and colour grades of the same stock photo. They stand in for other days at one spot, because stock has no single place photographed over several years. All dates and counts are synthetic.
