# PLACES-1: can Atlas name a place from offline borders?

Unit: [#2108](https://github.com/LPStruiksma/atlas-gallery/issues/2108), follow-up 3 of [PLACES-0](PLACES_0_FEASIBILITY.md#4-decision-and-follow-up-units). It unblocks the decision on [#1293](https://github.com/LPStruiksma/atlas-gallery/issues/1293). Nothing in the app uses this yet.

## Answer

- **Natural Earth: NO-GO.** It is small and fast enough, but it gets 4 of the 15 test points wrong. Baarle-Hertog (a Belgian town inside the Netherlands) comes out as Dutch. The borders themselves are too coarse, so no index can repair it.
- **geoBoundaries municipalities: right on all 15 points,** including Baarle-Hertog and the point at sea. This was checked on the plain source files only. An index of them, its speed, points close to a border and the rest of the world are **not measured**.
- **Next step, before the place index of PLACES-0 follow-up 4 is built:** put the geoBoundaries municipalities through this same index and measure again.

## Naming rule for a Places page

Atlas may show a name only when the photo's own, readable position lies inside exactly one area at each level of a source that passes the checks above. It shows the deepest level that is certain, as what it is (country, province, municipality).

- No position, a hidden (redacted) position, or a position outside every area: **unknown**, no name.
- Two countries or two areas at one level, or a position on a border: **ambiguous**, no name.
- Never derive a town from a province, a capital, the nearest point or a Same Spot group.
- With Natural Earth as the source, show no place names at all.

## Sources and licences

Nothing downloaded is in this repository. The tools read local files and never go online.

| Source | Files | Licence |
| --- | --- | --- |
| [Natural Earth](https://www.naturalearthdata.com/) 1:10 million, [pinned commit](https://github.com/nvkelso/natural-earth-vector/tree/ca96624a56bd078437bca8184e78163e5039ad19) | [Countries](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_0_countries.geojson), provinces ([.shp](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.shp), [.dbf](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.dbf)), [counties](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_2_counties.geojson) | [Public domain](https://www.naturalearthdata.com/about/terms-of-use/), no credit required |
| [geoBoundaries](https://www.geoboundaries.org/) gbOpen, Netherlands, 2022 | [Municipalities (ADM2)](https://www.geoboundaries.org/data/snapshots/1c423398df24ddf6e730b116567d2181c9782778d0459c3f3b76ca2f9f12b6bc/gbOpen/NLD/ADM2/geoBoundaries-NLD-ADM2.geojson), from the National Georegister | CC0 1.0. Credit to geoBoundaries required |
| geoBoundaries gbOpen, Belgium, 2018 | [Municipalities (ADM4)](https://www.geoboundaries.org/data/snapshots/1c423398df24ddf6e730b116567d2181c9782778d0459c3f3b76ca2f9f12b6bc/gbOpen/BEL/ADM4/geoBoundaries-BEL-ADM4.geojson), from Statistics Belgium through [data.namur.be](https://data.namur.be/pages/licence/) | CC BY 4.0. Credit to the source and to geoBoundaries required |

Sizes and SHA-256 of every file are in the raw output below. Natural Earth has no level below the province for the Netherlands and Belgium. Its county file [covers only the United States](https://www.naturalearthdata.com/downloads/10m-cultural-vectors/10m-admin-2-counties/), so the size of a world index with municipalities is unknown.

## Accuracy

The 15 points are those of [PLACES-0](../../tools/places_geonames/places_queries_nl_be.json), with the province that has to come out added in [boundary_queries.json](../../tools/places_boundaries/boundary_queries.json). For Natural Earth a point counts as right only when country and province both match, or when the answer is `unknown` where that is expected.

| Source | Dutch towns | Coast and sea | Border | Belgian cities | The Hague | All |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Natural Earth, index of NL + BE | 3/5 | 2/2 | 1/3 | 4/4 | 1/1 | **11/15** |
| Natural Earth, index of the world | 3/5 | 2/2 | 1/3 | 4/4 | 1/1 | **11/15** |
| geoBoundaries municipalities, plain files (country only) | 5/5 | 2/2 | 3/3 | 4/4 | 1/1 | **15/15** |

The world index also got both United States county checks right (Seattle and Portland).

The four misses are the same without the index, on the untouched country file: Vlieland lies outside every country, Vaals in Germany, Kanne and Baarle-Hertog in the Netherlands. Fifteen points show that a source fails; they do not prove that one is right everywhere.

## Size and speed

One computer (Linux x86_64, Intel Xeon 2.30 GHz), CPython 3.13 and OpenJDK 21. Both readers use the same index file. Times are per lookup, over 20,000 lookups of the same 15 (world: 17) points.

| Natural Earth index | Countries / provinces / counties | Size | Python p50 / p95 / p99 | Python peak memory | Kotlin p50 / p95 / p99 | Kotlin peak memory |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| NL + BE | 2 / 26 / 0 | 182,559 bytes | 0.106 / 0.223 / 0.252 ms | 19,616 KiB | 0.0014 / 0.0044 / 0.0094 ms | 124,584 KiB |
| World | 258 / 4,596 / 3,224 | 18,582,527 bytes | 0.179 / 0.325 / 0.355 ms | 21,848 KiB | 0.0027 / 0.0072 / 0.0171 ms | 127,704 KiB |

**Not measured on Android**, neither emulator nor phone. The memory figures are of the whole process: the Kotlin one is a Gradle test worker, which already stood near 100,000 KiB before it opened the index. The first run, on another machine, produced the same two index files byte for byte and the same answers, with slower times (Python p95 1.2 and 2.0 ms, Kotlin p95 0.04 and 0.05 ms). Its record is in [#2109](https://github.com/LPStruiksma/atlas-gallery/pull/2109).

The geoBoundaries files hold 927,235 border points for the two countries, against 548,471 for the whole world in Natural Earth's country file. At 8 bytes a point that is about 7.4 MB before any simplifying.

## How the index works

The world is cut into 32,768 cells (three-character geohash). Each cell lists the areas whose bounding box touches it. An area holds its label and its borders in whole microdegrees, in blocks of up to 32 edges that can be skipped at once. Inside or outside is decided by counting border crossings to the east, holes included. A point within 0.0001° of a border (about 11 m north-south, 7 m east-west here) is `ambiguous`. That band covers rounding; it cannot bring back a border the source has drawn in the wrong place.

[places_boundaries.py](../../tools/places_boundaries/places_boundaries.py) writes and reads the index. The Kotlin reader lives in `BoundaryContainmentTest` only and is not part of the app. In CI both are tested on a made-up map with a hole, an enclave and an overlap. Given a real index, the Kotlin test must return exactly what Python returns, right or wrong.

## Run it again

Download the files above into one folder. Making the index needs PyShp 2.3.1 for the province file; everything else uses the standard library.

```sh
python3 -m unittest discover -s tools/places_boundaries
p=tools/places_boundaries/places_boundaries.py
for scope in NL,BE global; do
  python3 "$p" prepare --country "$scope" --source /tmp/borders --output "/tmp/borders/$scope.bin"
  python3 "$p" bench --country "$scope" --index "/tmp/borders/$scope.bin"
  PLACES_SCOPE="$scope" PLACES_INDEX="/tmp/borders/$scope.bin" gradle :app:testDebugUnitTest --tests nl.atlas.gallery.featureplaces.BoundaryContainmentTest --rerun
done
python3 "$p" raw /tmp/borders/ne_10m_admin_0_countries.geojson
python3 "$p" raw /tmp/borders/geoBoundaries-NLD-ADM2.geojson /tmp/borders/geoBoundaries-BEL-ADM4.geojson
```

`bench` and `raw` exit with 1 when a point is wrong, after printing all of them. The Kotlin numbers are in the standard output of the test's XML report.

## Raw output (2026-12-23)

Index and benchmark. Columns: point, expected, found, right or not.

```text
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_0_countries.geojson 13287234 239eec57ac17f100a11e2536cffc56752c318b50ae765b0918ff7aab4ce8f255
countries 2
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.shp 20998780 c6f5c8b4b1320d9417033762419c6df1eb423989cd880fba78ea0b1e3522cbe4
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.dbf 15161514 7b3244333680d6aec58cc49bde9484177a0baa44c974ec9d371a8f7f1cdb5359
states_provinces 26
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_2_counties.geojson 7976282 9a80308d80eef51a0c1ade49aeb9ca877957a346f880e177a85527ef6cfdd1bb
counties 0
Made with Natural Earth (public domain) NL,BE 182559 93a54ff01335f11f141994f99b5606842c808c067f16527e10776a4cc96cf2cf
prepare exit 0
town-utrecht NLD/Utrecht NLD/Utrecht True
town-groningen NLD/Groningen NLD/Groningen True
town-maastricht NLD/Limburg NLD/Limburg True
town-small-vlieland NLD/Friesland unknown False
town-vaals-nl NLD/Limburg unknown False
coast-den-helder NLD/Noord-Holland NLD/Noord-Holland True
sea-north-sea-offshore unknown unknown True
border-germany-inland unknown unknown True
border-kanne-be BEL/Limburg NLD/Limburg False
border-baarle-hertog-exclave BEL/Antwerp NLD/Noord-Brabant False
be-brussels BEL/Brussels BEL/Brussels True
be-antwerp BEL/Antwerp BEL/Antwerp True
be-bruges BEL/West Flanders BEL/West Flanders True
be-liege BEL/Liege BEL/Liege True
label-en-nl-den-haag NLD/Zuid-Holland NLD/Zuid-Holland True
{'nl-town': '3/5', 'coast': '2/2', 'border': '1/3', 'be-city': '4/4', 'label': '1/1'}
bytes 182559 samples 20000 p50/p95/p99 ns 106105 223203 252106 max RSS KiB 19616
bench exit 1
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_0_countries.geojson 13287234 239eec57ac17f100a11e2536cffc56752c318b50ae765b0918ff7aab4ce8f255
countries 258
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.shp 20998780 c6f5c8b4b1320d9417033762419c6df1eb423989cd880fba78ea0b1e3522cbe4
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.dbf 15161514 7b3244333680d6aec58cc49bde9484177a0baa44c974ec9d371a8f7f1cdb5359
states_provinces 4596
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_2_counties.geojson 7976282 9a80308d80eef51a0c1ade49aeb9ca877957a346f880e177a85527ef6cfdd1bb
counties 3224
Made with Natural Earth (public domain) global 18582527 cb5a6f0f9279dee17633819698146b7afaa21dd127431481804ded4dee901648
prepare exit 0
town-utrecht NLD/Utrecht NLD/Utrecht True
town-groningen NLD/Groningen NLD/Groningen True
town-maastricht NLD/Limburg NLD/Limburg True
town-small-vlieland NLD/Friesland unknown False
town-vaals-nl NLD/Limburg DEU/Nordrhein-Westfalen False
coast-den-helder NLD/Noord-Holland NLD/Noord-Holland True
sea-north-sea-offshore unknown unknown True
border-germany-inland DEU/Niedersachsen DEU/Niedersachsen True
border-kanne-be BEL/Limburg NLD/Limburg False
border-baarle-hertog-exclave BEL/Antwerp NLD/Noord-Brabant False
be-brussels BEL/Brussels BEL/Brussels True
be-antwerp BEL/Antwerp BEL/Antwerp True
be-bruges BEL/West Flanders BEL/West Flanders True
be-liege BEL/Liege BEL/Liege True
label-en-nl-den-haag NLD/Zuid-Holland NLD/Zuid-Holland True
us-seattle USA/Washington/King USA/Washington/King True
us-portland USA/Oregon/Multnomah USA/Oregon/Multnomah True
{'nl-town': '3/5', 'coast': '2/2', 'border': '1/3', 'be-city': '4/4', 'label': '1/1', 'admin2': '2/2'}
bytes 18582527 samples 20000 p50/p95/p99 ns 179135 324809 355464 max RSS KiB 21848
bench exit 1
```

Kotlin, one Gradle run per index, 1 test, 0 failures each.

```text
synthetic bytes=131871 samples=20000 p50/p95/p99 ns 442 3127 13622 VmHWM: 101624 kB
NL,BE bytes=182559 samples=20000 p50/p95/p99 ns 1438 4357 9429 VmHWM: 124584 kB

synthetic bytes=131871 samples=20000 p50/p95/p99 ns 593 3956 13653 VmHWM: 99844 kB
global bytes=18582527 samples=20000 p50/p95/p99 ns 2715 7240 17108 VmHWM: 127704 kB
```

Plain country file of Natural Earth. Columns: point, expected country, areas that contain it, right or not.

```text
ne_10m_admin_0_countries.geojson 13287234 239eec57ac17f100a11e2536cffc56752c318b50ae765b0918ff7aab4ce8f255 features 258 points 548471
town-utrecht NLD NLD/Netherlands True
town-groningen NLD NLD/Netherlands True
town-maastricht NLD NLD/Netherlands True
town-small-vlieland NLD - False
town-vaals-nl NLD DEU/Germany False
coast-den-helder NLD NLD/Netherlands True
sea-north-sea-offshore unknown - True
border-germany-inland unknown DEU/Germany True
border-kanne-be BEL NLD/Netherlands False
border-baarle-hertog-exclave BEL NLD/Netherlands False
be-brussels BEL BEL/Belgium True
be-antwerp BEL BEL/Belgium True
be-bruges BEL BEL/Belgium True
be-liege BEL BEL/Belgium True
label-en-nl-den-haag NLD NLD/Netherlands True
raw exit 1
```

Plain municipality files of geoBoundaries, one column per file.

```text
geoBoundaries-NLD-ADM2.geojson 28657442 7e6843778f1d7392041f3a402681f5f0ef412e3e161efd54fdb4562a5e58de19 features 344 points 668108
geoBoundaries-BEL-ADM4.geojson 11215308 c020edd379953e85a424b409181d7eeea03a91e8076f8983a685c55fba2e3172 features 589 points 259127
town-utrecht NLD NLD/Utrecht - True
town-groningen NLD NLD/Groningen - True
town-maastricht NLD NLD/Maastricht - True
town-small-vlieland NLD NLD/Vlieland - True
town-vaals-nl NLD NLD/Vaals - True
coast-den-helder NLD NLD/Den Helder - True
sea-north-sea-offshore unknown - - True
border-germany-inland unknown - - True
border-kanne-be BEL - BEL/Riemst True
border-baarle-hertog-exclave BEL - BEL/Baarle-Hertog True
be-brussels BEL - BEL/Bruxelles | Brussel True
be-antwerp BEL - BEL/Antwerpen True
be-bruges BEL - BEL/Brugge True
be-liege BEL - BEL/Liège True
label-en-nl-den-haag NLD NLD/'s-Gravenhage - True
raw exit 0
```
