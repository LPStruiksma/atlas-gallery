# TRIP-ROUTE #1786: JVM renders of the build

Rendered by `TripRouteJvmScreenshotTest` (Robolectric + Roborazzi, 1080 x 2340 at 480 dpi, shown here at half size and 256 colours). A synthetic six-day Iceland trip: five days with a place, day 4 without one. Photos are Unsplash-licensed stock images via picsum.photos (the same set as the design frames in PR #1896), kept in `app/src/test/resources/trip-route/` and `app/src/androidTest/assets/trip-route/`. No personal media.

| File | State |
|---|---|
| page-light / page-dark | Route page |
| selected-light | Route page with day 5 marked (after its photos or the player) |
| long-title-light | N3: a title that would split "September" uses short months, two lines max |
| page-200-light, page-200-whole-dark | 200 % text, first screen and the whole page (N2: 16 dp between map labels and "Follow the route") |
| day-light, day-200-dark | One day's photos |
| between-light | Player moment: the line travels from day 2 to day 3 |
| between-no-location-light | N4: a day without a place shows its lede only, "No location" |
| progress-light | Player progress grouped per day |
| landscape-light / landscape-dark | N5: map beside the header and the day strip |

The emulator journey (`TripRouteJourneyTest`, manifest `scripts/ui-evidence.d/1786-trip-route.txt`) captures the same states on the real app at S24+ size, plus the shared Stories loading state.
