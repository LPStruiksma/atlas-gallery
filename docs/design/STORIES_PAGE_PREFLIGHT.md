# The Stories page

[Unit #792](https://github.com/LPStruiksma/atlas-gallery/issues/792) · [How Atlas picks stories](https://github.com/LPStruiksma/atlas-gallery/pull/2543) · [Goal #100](https://github.com/LPStruiksma/atlas-gallery/issues/100)

“I would like to greatly expand its functionality, be more creative and smart in understanding what type of stories to show a greater variation of stories.”

These are drawings for independent review, made before anything is built. With the new kinds of story a library can hold thirty or more. Two equal columns make them one long list in which today's story looks like all the others. Here the best story of today opens the page, and the rest stand in rows by what they are about.

## What was compared

| Looked at | What carries over | What changes and why |
| --- | --- | --- |
| Samsung Gallery, from its help pages on [the Gallery](https://www.samsung.com/us/support/answer/ANS10002535) and [stories](https://www.samsung.com/us/support/answer/ANS10004859), read on 31 December 2026. No device was used, and the pages do not say in which order stories stand | Stories have a page of their own, reached from Collections; Gallery makes them by itself and you can add your own; the newest One UI makes a story from a sentence you type | Atlas says why a story is there by the row it stands in, and leads with the one that fits today |
| Atlas [Collections and person pages](EDITORIAL.md) | One large photo, then headed rows that move sideways | The row's tiles carry a title and a date line, because a story's photo alone does not say what it is |

## The page

Each phone frame is 1080 × 2340: 384 × 832 dp at 2.8125 px/dp, with 29 dp for status. Margins are 20 dp, corners 4 dp. No text lies on a photo. See [Editorial](EDITORIAL.md) and [One Atlas](ONE_ATLAS.md#3-house-rules-for-every-dev-brief-and-review-receipt).

### 1 · Today's story first

[<img src="stories-page-preflight/01-light.png" width="384" alt="Stories headline, a wide winter photo titled Years ago this week, and a row of people below">](stories-page-preflight/01-light.png)

The header, headline (52/54 sp) and order line are today's shared parts. The first story of “Suggested” takes the full content width, 344 × 228 dp, with its title at 32/36 sp and one 14 sp line. Below it each row has an 18 sp heading and tiles of 144 × 180 dp, 8 dp apart. The third tile is cut by the edge, which shows that the row moves.

### 2 · Further down

[<img src="stories-page-preflight/02-further-down.png" width="384" alt="Rows Trips and places, moved sideways, and Days and years">](stories-page-preflight/02-further-down.png)

| Row | Stories in it |
| --- | --- |
| People | a person's years, two people, everybody together, first photos of somebody new, birthdays, a yearly gathering |
| Trips and places | trips, the same place again |
| Days and years | this day, this week, a big day, last month, a season, a year |
| Themes | dogs, snow, waterfalls and other themes, videos, times of day, favourites |
| Your stories | the stories you made yourself, in your own order |

A row stands where its best story stands in “Suggested”, so the rows change places as the days pass. “Your stories” is always last, as it is today. Inside a row the stories keep the order of “Suggested”. The large story is not repeated in its row. A row without stories is not there.

### 3 · Dark

[<img src="stories-page-preflight/03-dark.png" width="384" alt="The same page on black">](stories-page-preflight/03-dark.png)

### 4 · Text at 200%

[<img src="stories-page-preflight/04-large-text.png" width="384" alt="Large title on two lines above a row with wider tiles">](stories-page-preflight/04-large-text.png)

The page has moved up 250 dp here. Tiles grow to 240 × 240 dp so that a name fits on a line. Titles take two lines at most, then an ellipsis.

### 5 · Few stories

[<img src="stories-page-preflight/05-few.png" width="384" alt="The large story above two tiles side by side, without headings">](stories-page-preflight/05-few.png)

With fewer than six stories, headings would each stand above one tile. The large story stays and the others follow in two columns.

### 6 · Another order, or a search

[<img src="stories-page-preflight/06-by-date.png" width="384" alt="Two columns of stories, newest first">](stories-page-preflight/06-by-date.png)

Someone who picks “Date taken” or searches wants one list. The page is then two columns without a large story or rows. The page is the one of today with the tiles of this design.

### 7 · On its side

[<img src="stories-page-preflight/07-landscape.png" width="640" alt="The large photo on the left with its title beside it">](stories-page-preflight/07-landscape.png)

On a short window the header folds as it does now. The photo is 300 × 200 dp with its title beside it, so both are seen at once.

## Touch, voice and states

| Case | What happens |
| --- | --- |
| Tap on a photo or its text | Opens the story as now: playback, a trip's route, or the years page |
| Back from a story | The page and every row stand where they were, also after rotation |
| TalkBack | One stop per story: “Ada, 2018 to 2026, 42 moments”. Headings are headings. |
| Many stories | Rows build only the tiles near the screen |
| New day or new photos | The order changes the next time the page is opened, not under a finger |
| Getting stories ready, no stories, no search result | The three states of today, unchanged |
| A photo that does not load | The tile keeps its size on the plain surface colour, with title and line |
| Some photos of an own story are gone | “3 items unavailable” stays, under the line |

The dark strip with “32 moments” leaves the covers. The number stays in the spoken text and in the story itself.

Playback is not part of this drawing. It stays full screen on black. “Don't show this” for a person, a day or a kind of story is a unit of its own.

## Reproduce

Run `node tools/design/stories_page_preflight.cjs` from the repository root, with Playwright and Chromium. The committed images are reduced to 256 colours afterwards. The [renderer](../../tools/design/stories_page_preflight.cjs) uses the bundled Funnel fonts and photos that are already in this repository: Lorem Picsum stock (Unsplash licence) and the [generated sheet of fictional portraits](table1-preflight/source/portraits.png). It reads no gallery or network data.
