# Clean up: the rows stay where they are (#2744)

A finger on its way to Storage met Keep or delete, one by one: the rows moved down each time something came in above
them. Now the page keeps the same room above the rows from its first frame to the answer, and a row keeps room for the
longest answer it can get. The page at the end is the same, pixel for pixel, as it was.

![A finger that aims at Storage when the page opens](before-and-now.webp)

The red circle is the middle of Storage when the page opens.

## Where the rows stand

Their tops in px on 1080 × 2340 (3 px to a dp), a visit after an earlier look, the same composed page and list, never
scrolled. Measured with the states of `CleanUpPageJvmTest`.

| | Exact copies | Similar photos | Largest files | Keep or delete | Storage |
|---|---|---|---|---|---|
| **Before:** first frame | 567 | 798 | 1029 | 1260 | 1491 |
| the look is known to go on | 711 | 942 | 1173 | 1404 | 1635 |
| the sizes are there | 764 | 995 | 1226 | 1457 | 1688 |
| the look is over | 1040 | 1271 | 1502 | 1733 | 1964 |
| the same with fewer than three photos to show | 620 | 851 | 1082 | 1313 | 1544 |
| the look failed | 944 | 1175 | 1406 | 1637 | 1868 |
| **Now:** every one of these | 1040 | 1271 | 1502 | 1733 | 1964 |
| every one but the failed one, with fewer than three photos to show | 620 | 851 | 1082 | 1313 | 1544 |

## What stands in that room

| State | Above the rows | In the rows |
|---|---|---|
| Just opened, an earlier look is there | the places of the three photos | the arc and "Checking copies…" in Exact copies |
| Looking for copies | the three photos | the arc and "Checking 6,240 of 18,412 photos" in Exact copies |
| Looking for pairs | the three photos | the copies; the arc and the count in Similar photos |
| Done | the three photos | the answers |
| Never looked | Start checking | Not checked yet |
| Stopped half way | how far it came, and Continue checking | the copies, "41 pairs so far" |
| The look failed | what failed, and Try again | the copies if they are known, else Check failed |
| The sizes failed, none known | the places of the photos; what failed and Try again where the sizes stand | no sizes, and Largest files stays shut |
| Some photos allowed, 200 % letters, on its side, fewer than three photos | nothing but the action, when there is one | the same |

![Every state, light and dark](states.webp)

What still moves the rows, and why: without the three photos there is no room that is kept, so an action that comes at the
end of a look that stopped half way or failed stands above the rows then. Room that is always empty would push Storage off
those screens. The line that the sizes could not be added up again, under the sizes of an earlier library, moves them too.

TalkBack hears a row as one button with its answer, as before. "Checking copies…" is said once; a count that runs is not
read out each time.

Synthetic library, licensed stock photos.
