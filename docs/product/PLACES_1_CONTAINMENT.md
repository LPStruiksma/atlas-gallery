# PLACES-1 · Offline boundary containment

**PLACES-0 §4 item 3 failed the accuracy gate.** The offshore point returned `unknown` in both extracts. Baarle-Hertog returned `NLD/Noord-Brabant` instead of `BEL/Antwerp`. Both layers agree on the wrong country for the fixture. Kanne also crossed into the Netherlands, Vlieland fell outside the polygons and Vaals changed from unknown to German when Germany was included. A separate northward ray test on the unquantised country rings without the index reproduced all four country outcomes. Changing the spatial index alone cannot fix them.

## Public source and coverage

Made with Natural Earth. [Public domain terms](https://www.naturalearthdata.com/about/terms-of-use/). The [pinned 1:10 million source](https://github.com/nvkelso/natural-earth-vector/tree/ca96624a56bd078437bca8184e78163e5039ad19) has [country polygons](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_0_countries.geojson), [province geometry](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.shp), [province attributes](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.dbf) and [county polygons](https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_2_counties.geojson). Each input's bytes and SHA-256 follow its URL in the raw log. The [admin2 layer covers only the US](https://www.naturalearthdata.com/downloads/10m-cultural-vectors/10m-admin-2-counties/). NL and BE have **zero** admin2 features here. The global file contains the entire published layers. Its size understates the cost of worldwide admin2 coverage.

## Desktop results

Linux x86_64, CPython 3.14.4 and Kotlin 1.9.23 on OpenJDK 17.0.2. Index bytes include the cell directory and labels. Times are milliseconds.

| Scope | Country / admin1 / admin2 features | Bytes | p50 | p95 | p99 | Peak RSS KiB |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Python NL + BE | 2 / 26 / 0 | 182,559 | 0.305 | 1.172 | 1.943 | 24,016 |
| Python Global | 258 / 4,596 / 3,224 | 18,582,527 | 0.554 | 2.008 | 3.014 | 25,764 |
| Kotlin JVM NL + BE | 2 / 26 / 0 | 182,559 | 0.006 | 0.038 | 0.053 | 68,912 |
| Kotlin JVM Global | 258 / 4,596 / 3,224 | 18,582,527 | 0.012 | 0.045 | 0.072 | 84,460 |

| Scope | NL town | Coast | Border | BE city | Label | Inherited | US admin2 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| NL + BE | 3/5 | 2/2 | 1/3 | 4/4 | 1/1 | 11/15 | Outside scope |
| Global | 3/5 | 2/2 | 1/3 | 4/4 | 1/1 | 11/15 | 2/2 |

## What the numbers mean

The reader memory-maps a big-endian file. A three-character geohash selects polygon components by expanded bounding box. Each component stores its label and signed microdegree coordinates once. Blocks of up to 32 edges have latitude and east bounds so the eastward ray can skip them. Odd-even crossings include hole rings. A point within 0.0001° Euclidean distance of any candidate segment returns `ambiguous`, as do conflicting countries or multiple distinct labels at one level. The band is angular, roughly 11 m north-south and 7 m east-west here. It tests numerical and small positional uncertainty. It cannot restore geometry removed during map generalisation. No containing country gives `unknown`. Missing descendants stop the path at the last contiguous level.

The 15 [PLACES-0 cases](../../tools/places_geonames/places_queries_nl_be.json) supply the points, kinds and country expectations. [The overlay](../../tools/places_boundaries/boundary_queries.json) adds administrative labels. Success requires an exact country and province path or the specified unknown state. The label row tests Den Haag's province only. No score proves a city, municipality or bilingual name. Germany is outside the regional extract and inside the world extract. Two additional US controls exercise actual county polygons. The world result measures storage for the supplied layers and lookup on these probes only.

Each fresh Python process checks every case once, then cycles through them in file order for 20,000 timed calls. Percentiles use PLACES-0's sorted sample offsets. Linux maximum RSS includes the interpreter, touched mapped pages and timings. It excludes the separate preparation process. These are warm, repeated lookups on a small set.

## Replay

Place the four public inputs named in the raw log in `/tmp` using their original basenames. Preparation uses PyShp 2.3.1 for the province shapefile. Lookup and Python regression tests use the standard library. No data downloads run in either reader.

```sh
python -m pytest tools/places_boundaries
p=tools/places_boundaries/places_boundaries.py
for scope in NL,BE global; do
  python3 "$p" prepare --country "$scope" --source /tmp --output "/tmp/$scope.bin"
  python3 "$p" bench --country "$scope" --index "/tmp/$scope.bin"
  echo "bench exit $?"
  PLACES_SCOPE="$scope" PLACES_INDEX="/tmp/$scope.bin" gradle :app:testDebugUnitTest --tests nl.atlas.gallery.featureplaces.BoundaryContainmentTest --rerun-tasks
done
```

A failed expectation makes bench exit 1 after reporting all cases. JUnit always builds a synthetic hole/exclave index with the Python writer and checks the Kotlin reader. With the environment variables above it also checks each public result against Python before timing the same index. Agreement alone cannot establish geographic correctness. CI at `0d9e653` exercised only the synthetic fixture. Each desktop JUnit run used a fresh JVM and matched Python on all public probes (15 regional, 17 global), including the geographic errors. Linux VmHWM includes JVM startup, the synthetic benchmark and the public run. Latency and memory were **not measured on Android**.

## Raw output

The case columns are ID, expected path, observed path and pass flag. Both preparations exited 0.

```text
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_0_countries.geojson 13287234 239eec57ac17f100a11e2536cffc56752c318b50ae765b0918ff7aab4ce8f255
countries 2
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.shp 20998780 c6f5c8b4b1320d9417033762419c6df1eb423989cd880fba78ea0b1e3522cbe4
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.dbf 15161514 7b3244333680d6aec58cc49bde9484177a0baa44c974ec9d371a8f7f1cdb5359
states_provinces 26
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_2_counties.geojson 7976282 9a80308d80eef51a0c1ade49aeb9ca877957a346f880e177a85527ef6cfdd1bb
counties 0
Made with Natural Earth (public domain) NL,BE 182559 93a54ff01335f11f141994f99b5606842c808c067f16527e10776a4cc96cf2cf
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
bytes 182559 samples 20000 p50/p95/p99 ns 304691 1171985 1943382 max RSS KiB 24016
bench exit 1
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_0_countries.geojson 13287234 239eec57ac17f100a11e2536cffc56752c318b50ae765b0918ff7aab4ce8f255
countries 258
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.shp 20998780 c6f5c8b4b1320d9417033762419c6df1eb423989cd880fba78ea0b1e3522cbe4
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/10m_cultural/ne_10m_admin_1_states_provinces.dbf 15161514 7b3244333680d6aec58cc49bde9484177a0baa44c974ec9d371a8f7f1cdb5359
states_provinces 4596
https://raw.githubusercontent.com/nvkelso/natural-earth-vector/ca96624a56bd078437bca8184e78163e5039ad19/geojson/ne_10m_admin_2_counties.geojson 7976282 9a80308d80eef51a0c1ade49aeb9ca877957a346f880e177a85527ef6cfdd1bb
counties 3224
Made with Natural Earth (public domain) global 18582527 cb5a6f0f9279dee17633819698146b7afaa21dd127431481804ded4dee901648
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
bytes 18582527 samples 20000 p50/p95/p99 ns 553723 2007822 3014444 max RSS KiB 25764
bench exit 1
```

The GitHub connector supplied the public inputs. The 10m admin1 GeoJSON request returned the following diagnostic before switching to the same layer's shapefile.

```text
tool call error: tool call failed for `codex_apps/github.fetch_file`

Caused by:
    timed out awaiting tools/call after 300s
```

The initial seat lacked a Python alias and pytest. The rerun used a temporary alias to Python 3.14.4 and upstream pytest 8.4.2, pluggy 1.6.0 and iniconfig 2.1.0 sources. That seat had no JVM or Gradle executable.

```text
$ python -m pytest tools/places_boundaries
/bin/bash: line 1: python: command not found
$ python3 -m pytest tools/places_boundaries
/usr/bin/python3: No module named pytest
$ gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon
/bin/bash: line 1: gradle: command not found
```

The fix round reran the boundary tests with the same Python environment.

```text
$ python -m pytest tools/places_boundaries
============================= test session starts ==============================
platform linux -- Python 3.14.4, pytest-8.4.2, pluggy-1.6.0
rootdir: /home/autodev/codex-seat/work/atlas-gallery-2109-cx-aba05e25202f85ea01a9ffedb40ebc56
plugins: typeguard-4.4.4
collected 3 items

tools/places_boundaries/test_places_boundaries.py ...                    [100%]

============================== 3 passed in 0.15s ===============================
```

Gradle was unavailable and the SDK setup failed. The desktop run used JUnitCore directly on the unchanged test and the two files whose hashes appear above. The temporary OpenJDK runtime used unpacked JMODs with module hash checks disabled for the exploded modules. For replay with a standard JDK, set `j` to the JDK directory, put the Kotlin compiler distribution libraries, JUnit 4.13 and Hamcrest Core 1.3 in `$j/kt`, and omit `-no-jdk` and the `$j/modules/java.base:` classpath entry.

```text
$ ANDROID_HOME=/tmp/pl2109-sdk bash scripts/dev/seat-android-setup.sh
seat-android-setup: installing Android command-line tools into /tmp/pl2109-sdk
curl: (6) Could not resolve host: dl.google.com
seat-android-setup: FAILED: download of commandlinetools-linux-13114758_latest.zip failed (curl exit 6)
$ sha256sum /tmp/NL,BE.bin /tmp/global.bin
93a54ff01335f11f141994f99b5606842c808c067f16527e10776a4cc96cf2cf  /tmp/NL,BE.bin
cb5a6f0f9279dee17633819698146b7afaa21dd127431481804ded4dee901648  /tmp/global.bin
$ j=/tmp/plj
$ "$j/bin/java" -cp "$j/kt/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -version -no-stdlib -no-reflect -no-jdk -classpath "$j/modules/java.base:$j/kt/kotlin-stdlib.jar:$j/kt/junit.jar:$j/kt/hamcrest.jar" -d "$j/classes" app/src/test/java/nl/atlas/gallery/featureplaces/BoundaryContainmentTest.kt
info: kotlinc-jvm 1.9.23 (JRE 17.0.2+0-8398292)
$ for scope in NL,BE global; do
  PLACES_SCOPE="$scope" PLACES_INDEX="/tmp/$scope.bin" "$j/bin/java" -cp "$j/classes:$j/kt/kotlin-stdlib.jar:$j/kt/junit.jar:$j/kt/hamcrest.jar" org.junit.runner.JUnitCore nl.atlas.gallery.featureplaces.BoundaryContainmentTest
done
JUnit version 4.13
.synthetic bytes=131871 samples=20000 p50/p95/p99 ns 2266 24122 73169 VmHWM:	   55516 kB
NL,BE bytes=182559 samples=20000 p50/p95/p99 ns 5826 37565 52962 VmHWM:	   68912 kB

Time: 1.011

OK (1 test)

JUnit version 4.13
.synthetic bytes=131871 samples=20000 p50/p95/p99 ns 1969 17388 49160 VmHWM:	   58044 kB
global bytes=18582527 samples=20000 p50/p95/p99 ns 11709 44821 71709 VmHWM:	   84460 kB

Time: 1.027

OK (1 test)

```

## Decision for PLACES-0 §4 item 4

**NO-GO for building the per-media-key place index from this source.** Re-evaluate with detailed, mutually consistent land boundaries that preserve exclaves, cover local administrative levels and pass the unchanged border and offshore probes.

**Naming rule.** A Places destination may display only the deepest verified administrative label in a unique, contiguous containing hierarchy from a validated source, at its actual administrative level. Require a trusted original location with current access. Absent, redacted, untrusted or uncovered positions are `unknown`. Competing paths, inconsistent parents or an uncertainty region touching an edge are `ambiguous`. Neither state gets a name. Never infer a town from a province, municipal capital, nearest point or Same Spot radius. With this failed source, publish no derived place names.
