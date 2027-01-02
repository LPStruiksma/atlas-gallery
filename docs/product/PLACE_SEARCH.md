# PLACE-SEARCH: "my family in Paris"

Unit: [#2553](https://github.com/LPStruiksma/atlas-gallery/issues/2553). Search and the search bars of Pictures, albums and people find photos and videos by the place they are from, beside people, dates and described scenes.

## What a place is here

The question is "which photos are from Paris", not "what is the name of this spot". A photo may be from several places at once: Montmartre, Paris, Île-de-France and France. Near a border it may be found under both towns. **Do not write one of these names under a photo.** (A whole day can have a name: see below.) Naming a single photo needs the containment rule of [PLACES-1](PLACES_1_CONTAINMENT.md).

A position is from:

- the nearest town, village or neighbourhood of the list, up to 15 km away (`PlaceAtlas.at`);
- the main town of that place's municipality;
- every town it is close enough to for its size: `0.015 × inhabitants^0.45` km, at least 1 km (Paris 10.6 km, a town of 50,000 2 km), unless the municipality it lies in has a main town of at least a third of that size;
- the province or region, district, island and country of the nearest place, up to 60 km away.

A photo without a position is from the place its album is named after ("Paris 2015"), when the library has photos of that place with a position. A photo with a position is only where that says.

## What is read

`featuresearch/SearchPlaces.kt`. Only places the library has photos of are known, so nobody finds Berlin who never took a photo there.

- After "in", "near", "from", "naar", "rond", "op" and the like, or anywhere in the sentence when the name is no ordinary word. "Nice" and "Best" are places only after such a small word with nothing going on after them: "nice weather" stays a description.
- People go first: "Paris" is Paris Visser when there is one, "in Paris" is the town.
- One name for several places means the one with most photos, and the town rather than the province around it. "Paris, Texas" says which.
- Several places are alternatives; a place and people are both required, also with Either.

## How good it is

Measured with `PlaceAtlasMeasurementTest` on the shipped file and code, on 2026-12-31. Buildings of GeoNames stand in for photos, with the municipality GeoNames gives them. All towns of 50,000 inhabitants or more in nine countries:

| | Towns | Found | Right |
| --- | --- | --- | --- |
| Netherlands | 43 | 94.6% | 93.7% |
| Belgium | 15 | 90.1% | 79.9% |
| France | 95 | 87.4% | 89.5% |
| Germany | 110 | 84.8% | 95.9% |
| Great Britain | 126 | 92.3% | 91.7% |
| Greece | 16 | 94.1% | 94.4% |
| Italy | 121 | 92.5% | 97.4% |
| Portugal | 18 | 97.4% | 91.4% |
| Spain | 123 | 89.1% | 94.0% |
| **All** | **667** | **90.1%** | **93.5%** |

The country is right for 99.7% of 173,048 buildings. Not measured: other continents, real photos (they cluster where people go, not where buildings stand), and the time on a phone. "Not right" is mostly just over the municipal border: Belgian cities have suburbs of their own.

## Where a day was: "Sunday, Santorini"

Unit: [#2569](https://github.com/LPStruiksma/atlas-gallery/issues/2569). Over the days of Pictures the list does name something: a day, never one photo. Many positions that say the same are far less often wrong than one position near a border. The rule (`featureplaces/DayPlace.kt`):

- Each position has one town (`PlaceAtlas.spot`): the main town of its municipality when it is close enough to that for its size, else the nearest village of 1,000 people or more within 3 km.
- A day with three positions or more is called after the town that 80% of them share. On an island with no town of 10,000 people there, it is called after the island. Failing that, it is called after the region that 80% share, else the country, else nothing.
- An ordinary day has no name: one in a place with photos from 30 or more days of the year around it. That is where somebody lives or works. Only trips are named, and nobody has to say where home is.
- Photos without a position say nothing. Without Android's permission to see where photos were taken no day has a name; Pictures does not ask for it.

Measured with `DayPlaceMeasurementTest` on 2027-01-01. A day is 3 to 14 buildings of GeoNames within 1 km, or 3 km, of a building chosen at random; 4,000 days per country and distance. "Right" means that more than half of them lie in the municipality of the town that is named.

| | Town named, 1 km | Right | Town named, 3 km | Right | Half a day in each of two towns: called after one |
| --- | --- | --- | --- | --- | --- |
| Netherlands | 93.5% | 98.3% | 70.1% | 98.6% | 10.6% |
| Belgium | 70.5% | 93.0% | 54.2% | 97.7% | 6.8% |
| France | 86.5% | 91.0% | 57.7% | 92.8% | 12.3% |
| Germany | 94.2% | 90.8% | 72.5% | 88.9% | 23.9% |
| Great Britain | 88.9% | 96.7% | 65.4% | 98.0% | 16.1% |
| Greece | 40.2% | 86.6% | 38.1% | 89.8% | 15.5% |
| Italy | 87.2% | 97.3% | 72.1% | 97.6% | 11.9% |
| Portugal | 88.3% | 97.5% | 75.3% | 96.5% | 14.6% |
| Spain | 87.2% | 93.0% | 75.2% | 92.8% | 28.4% |

Most other days are called after an island (more than half of them in Greece), a region or a country. What is wrong is nearly always the neighbour just over a municipal border: among the days within 1 km that touch a border, 39% (Belgium) to 90% (Portugal) of the towns named are right. Not measured: real photos, other continents and the time on a phone.

`KeepDayPlaces` finds the names in the background, once all positions are read, and `DayPlaces` keeps them for the next start in a file of the app's own that is not backed up. The list of places is opened only when a position or a day changed. Taking the permission away deletes the file.

## The data

`app/src/main/assets/maps/places.bin`, 3.7 MB, made by `tools/maps/make_places_bin.py`, which describes the sources and the format: 254,238 towns, villages and neighbourhoods and 38,307 areas, with their English, Dutch and local names.

- [GeoNames](https://www.geonames.org/), CC BY 4.0. The credit stands in Settings, About; keep it there.
- [Natural Earth](https://www.naturalearthdata.com/), public domain, for the islands.

It takes about 15 MB of memory while it is open. `LibraryPlaces` opens it for the first search, keeps only the library's own places and lets it go.

## Positions

`SameSpotService` reads them from the files, once per file, on the phone: photos first, then videos. It needs Android's permission to see locations in media. Search asks for it where it matters, on the page it opens with and when "in Paris" is typed, and says how far the reading is while it lasts.
