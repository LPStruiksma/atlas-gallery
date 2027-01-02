# Stories: which ones there are and how Atlas chooses

Goal: [#100](https://github.com/LPStruiksma/atlas-gallery/issues/100). Code: [`featurestories/`](../../app/src/main/java/nl/atlas/gallery/featurestories). Stories lives in Collections; it has no tab, no notification and nothing to set up first.

## Rules for every story

1. **Only what Atlas knows.** Title and caption say dates, counts and names the owner typed. No guessed occasion, relationship, place name or feeling.
2. **Only photos that say when they were taken.** A file that knows no more than its file date is left out of the kinds of STORY-1 and later, or a copied folder would look like one very big day. Screenshots are in no suggested story.
3. **One photo per moment.** What was taken within ten minutes is one moment. A favourite stands for its moment, then the photo in the middle. When there are more moments than places, those you took most of go first, spread over the days, months or years of the story.
4. **Nothing about absence.** No "not seen for a while", nobody named as missing.
5. **On this phone.** Worked out while Collections is open, off the main thread, and never stored.

## Kinds

| Kind | When there is one | Title |
|---|---|---|
| On this day | 3 items on this date in earlier years | On this day |
| Years ago this week | 4 items within 3 days of today in earlier years, and no On this day | Years ago this week; Five years ago this week |
| Season | this season with 3 days of photos in 3 earlier years | Earlier winters |
| Year | photos in 6 months. This year in December, last year in January, and one earlier year each week | 2026 |
| Last month | 4 items | November recap |
| Favourites | 4 favourites in 120 days | Favorite moments |
| Big day | 20 items in 8 moments over 3 hours, three times that year's usual day, outside a trip | Saturday 14 June |
| Trip | 2 days more than 50 km from home | 7 – 12 March |
| Same place | 3 visits, 3 weeks apart, in 2 years, more than 2 km from home; not a place with more than 12 days a year | The same place again |
| Time of day | 8 days with photos from 4 to 7, or from 0 to 4 | Early mornings; Late nights |
| Videos | 5 days with a video in one year, another year each week | Videos from 2024 |
| Through the years | a named person, see `YearsStoryPlanner` | the name |
| The same table | a gathering with 3 named people that came back in 3 years, see `TableYearsPlanner`; stands high around its own date | Around 25 December |
| Two people | on the same photo on 4 days, in 2 years; at most four pairs, and two with the same person | Mila and Daan |
| Together | four or more named people on one photo, on 4 days | Together |
| A group | an association at least three named people have, or a family role, see `GroupStories`; days on which three of them were in photos of one occasion (less than 3 hours from one photo to the next), 4 such days, in 2 years; at most four groups | the owner’s own word; Family |
| Somebody new | first photo at most 180 days ago, in a library at least a year older; 3 days in the first six weeks, and only the photos of those weeks | Noor’s first photos |
| Birthday | from 2 days before to 4 days after a birthday the owner filled in; photos within a day of it in 2 earlier years | Mila’s birthdays |
| Theme | one of the tags in `ThemeStories.THEMES` on 4 days in 2 years; at most three, in turn. Snow, Christmas and fireworks only within 30 days of where they were in 2 earlier years | Dogs; Snow |

A tag is a suggestion and is sometimes wrong. Themes use only tags that were right at least four times in five in the [calibration](../visual-search/TAGS_0.md), and a day counts only when two of its moments carry the tag and those are at least a quarter of that day. With 0.8% wrong photos, the most among these tags, one wrong moment is ordinary; two out of eight on one day happen about twice in a thousand such days. Themes need the visual index of Search; without it there are none.

The stories about people use the faces the owner confirmed and those Atlas accepted by itself, as a person's page does; a face that is still a question is in none. They read the 24 people with the most photos, and everybody whose first photo is recent. A story keeps the keys of everybody it is about, and goes the moment one of them is hidden or ignored. When People or a group changes while Stories is open, a photo that somebody was taken off leaves the story first, and then everything is looked for again; when it changes while Stories is closed, Stories does not open with what was found before. Closing Stories stops the reading. New tags are looked at whenever Stories opens.

A group has only what the owner wrote down: Atlas suggests no story for people it merely sees together often, and gives nobody a word. A partner is family only when the owner says so. The story goes the moment one of its people leaves the group; its key does not have the word, and no log has either. The 48 people with the most photos who are in a group are read.

"Home" is the area with the most days that have a position. Without it there is no trip, no place and no time of day. A photo keeps an instant and not the clock of the country, so early and late count only photos taken within 7.5 degrees of longitude from home: noon in Japan is no night.

## The order ("Suggested")

`arrangeStories` scores each card: half how well it fits today, a third how much it is about people and days that matter, and a small part that turns on Monday. Then it takes the best one again and again, while a kind waits longer for each card it already has and most of all right after itself. A story from dates or places, or about two people, that repeats at least 60% of another story is left out, except beside one person's years: everything with people is part of somebody's years. Together makes way for the same photos under a group's own word. No two stories show the same cover while one has another photo. The same library on the same day gives the same page.

## The page

In "Suggested" the first story is large, and the others stand in rows by what they are about: People, Trips and places, Days and years, Themes, Your stories (`StoriesRowKind`). A row stands where its best story stands; the owner's own stories are always last. With fewer than six stories there are no headings: the others stand in two columns under the large one. Another order, or a search, is one list in two columns. The drawings are in [the Stories page](../design/STORIES_PAGE_PREFLIGHT.md).

From the first touch on, stories keep their places until the page is opened again: what is found later joins at the end of its row. After a turn of the phone, or when the library is read again, a page that was moved waits up to two seconds for the stories it had, because those about people come last.

## Leaving something out

A long press on a story, or the three dots in an open one, offers what fits that story: each person it is about (at most four), the day of the photo on screen, and its kind; a theme or a group by its own title. The message has Undo, and "Left out of Stories" at the end of the page lists every choice and brings it back.

| Left out | What it does |
|---|---|
| A person | no story about them, alone or with others, and no photo they are recognised in, in a story or on a cover |
| A day | no photo of that date in any suggested story |
| A kind, a theme or a group | no such story |

Stories are planned again without those photos, so counts and covers are right too. The owner's own stories stay as they are, and so does the slideshow on a person's own page: there somebody asked for that person. Until it is known what is left out, the page waits and shows nothing. If the file cannot be read it is kept as it is and the error is logged; then Stories shows everything, and leaving out says that it could not be saved.

The choices stand in `stories/left-out-v1.txt` in the app's own files: keys, dates and kinds, no name of a person. They follow a person when two groups of faces are joined, and its Undo; what such a change does is written down before it is made, so nobody comes back because Atlas was closed in between. They are not in Atlas's backup file yet.

## Adding a source

Write a `StorySource`, or for people and themes a host that reads its store and returns `StoryCard`s with a `StoryRank`, and give the cards to `arrangeStories` with the rest. Nothing else has to know. Waiting for this: events ([#670](https://github.com/LPStruiksma/atlas-gallery/issues/670)).
