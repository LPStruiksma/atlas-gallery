# Owner-device performance baseline (current)

Every Atlas seat reads this page before performance work. It holds the latest numbers from Lukas's own phone. They are aggregate numbers only: no photo, name, place, file name or search text. A newer owner speed test replaces the "Current" section and moves the old one to "History".

Source: Lukas, AutoDev Claude project, 2026-12-23 18:37Z (message `cmsg_019fpwdUqfs3YPXgjhfPFHRe89xU4BhWApRXRndSGz6M3z`), speed test v4. Units filed from it: #2322 scene search and Find similar, #2323 fling at 120 Hz, #2324 ANR traces; numbers added to #2155, #1912, #1805 and #1547. Previous baseline: 0.37.10 (2026-12-21), summarised under History. Goal: [#119](https://github.com/LPStruiksma/atlas-gallery/issues/119).

## Current: Atlas 0.40.1, build 261223167 (2026-12-23)

Device and conditions: Samsung S24+ (SM-S926B), Android 17 (API 37), heap class 256 MiB, heap limit 512 MiB. 265,159 photos and 6,862 videos (272,021 items, 412 folders, one volume, full photo access). Published inventory equals MediaStore (difference 0). Battery 98% to 95%, **not charging**, thermal 0 at start and 1 at the end, power save off, battery optimisation exempt. People work was **idle** (ENQUEUED, phase WAITING_FOR_CHARGER, 272,019 of 272,021 processed). Visual index 109,898 of 272,021 done. Speed test v4, 5 rounds, total 387.2 s.

**Not like for like with 0.37.10:** that run was charging with the People worker RUNNING; this one ran on battery with it idle. The People and library gains below are real code gains (#2157, #1929) but part of each may be the quieter phone. Only a run with the worker running shows the contention case.

### Smoothness (FrameMetrics, hands-off scripted gestures)

| Step | Frames | Janky | Deadline | p50 | p90 | p99 | Display | 0.37.10 |
|---|---:|---:|---:|---:|---:|---:|---|---|
| `feel_grid_fling` grid fling | 1,091 | **16.9% (184)** | 16.7 ms | 10.7 ms | 22.9 ms | 39.7 ms | 120 Hz, frames every 8.3 ms | 11.7%, p99 116.9 ms |
| `feel_grid_pinch` pinch out and back | 360 | **76.1% (274)** | 33.4 ms | 45.8 ms | 60.1 ms | **251.8 ms** | 120 Hz mode, frames every 25 ms (40 Hz) | 85.5% at 41.7 ms, p50 47.9, p99 129.5 |
| `feel_viewer_swipe` 10 swipes | 438 | 2.1% | 16.7 ms | 4.1 ms | 9.9 ms | 19.6 ms | 60 Hz | 4.7% |
| `feel_details` open and close | 44 | 2.3% | 16.7 ms | 3.9 ms | 7.2 ms | 19.3 ms | 60 Hz | 3.6% |
| `feel_filmstrip` scrub | 130 | 0.8% | 16.7 ms | 4.6 ms | 8.3 ms | 10.7 ms | 60 Hz | 4.6% |
| `feel_viewer_sheet` swipe with details (new) | 241 | 4.1% | 16.7 ms | 4.0 ms | 9.6 ms | 24.3 ms | 60 Hz | not measured |
| `stories_open` (new) | 22 | 0.0% | 16.7 ms | 4.4 ms | 6.7 ms | 13.6 ms | 60 Hz; stories after 319 ms | not measured |
| `people_tab_open`, `person_page_scroll` (new) | skipped: "People did not open (no atlas-people-home)" | | | | | | | |

Janky-frame causes (share of janky frames): fling delay 40%, animation 28%, commands 17%; pinch commands 53%, delay 18%, GPU 11%. App sections that ran during janky frames: fling `atlas_grid_decode` 5,410 ms, `atlas_grid_micro_make` 5,125 ms, `atlas_grid_micro_read` 1,043 ms; pinch 4,871 / 3,944 / 2,056 ms. These sections are counted on every thread, so they say what ran while frames were late, not that the main thread ran them.

### Timed steps

| Step | Median | Min | Max | Rounds | Items | 0.37.10 median |
|---|---:|---:|---:|---:|---:|---:|
| `library_read` cold full scan | 3,759 ms | 3,528 ms | 12.4 s | 3 | 272,021 | 38.1 s |
| `library_incremental_reload` full scan with previous inventory | 3,550 ms | 3,359 ms | 3,606 ms | 3 | 272,021 | 32.6 s |
| `library_refresh` the app's generation delta (new) | 347 ms | 340 ms | 353 ms | 3 | 272,021 | not measured |
| `search_year` | 331 ms | 331 ms | 366 ms | 5 | 144,101 | 664 ms |
| `thumbnails` 30 | 117 ms | 113 ms | 821 ms | 5 | 30 | 137 ms |
| `full_photo` 3 | 55 ms | 49 ms | 64 ms | 5 | 3 | 66 ms |
| `people_ready` | 0.1 ms | | | 1 | | 0.4 ms |
| `people_status` | 472 ms | 468 ms | 477 ms | 5 | | 5,648 ms |
| `people_membership` | 40 ms | 40 ms | 41 ms | 5 | 82,289 | 230 ms |
| `person_open` biggest person | 385 ms | 378 ms | 391 ms | 5 | 11,455 | 984 ms (max 5,367) |
| `photo_people` 20 photos | 4.1 ms | 1.9 ms | 27 ms | 5 | 16 | 9.2 ms |
| `swap_person_photos` | 186 ms | 180 ms | 247 ms | 5 | 200 | 5,041 ms |
| `face_find` 3 photos | 133 ms | 131 ms | 258 ms | 5 | 5 | 200 ms |
| `scene_search_first` (new) | **27.6 s** | | | 1 | 60 | not measured |
| `scene_search` next queries (new) | **31.0 s** | 27.9 s | 35.8 s | 5 | 60 | not measured |
| `find_similar` (new) | **13.7 s** | 12.5 s | 14.2 s | 5 | 500 | not measured |
| `video_first_frame` (new) | 91 ms | 90 ms | 346 ms | 3 | 1 | not measured |

### Recorded while using the app (passive store)

| Metric | Value | 0.37.10 |
|---|---|---|
| Cold start to cached photos | p50 830, p90 864 ms (2 samples) | no samples |
| Grid frame time | p50 8.3, p90 17 ms, 256 samples, 19.1% over the 8.3 ms (120 Hz) budget | "100% over" (counter bug, fixed by #2158) |
| Grid scroll, per scroll | tile composition p50 28, p90 38 ms; preparing photos ahead p50 13 ms; blocking GC 0 ms | not measured |
| Scene search, whole query | p50 29.0 s, p90 35.8 s (6) | |
| … photos allowed by the chips | p50 4.9 s, p90 5.8 s | |
| … compare with indexed photos | **p50 24.2 s, p90 29.8 s** | |
| … language file, model check, model start, read the words | p50 9.8, 0.1, 0.0, 46 ms (first query: 481 and 547 ms) | |
| Open a photo / viewer swipe / return from viewer | p50 0.7 / 0.5 / 33 ms | 2.7 / 0.5 / 21 ms |
| Open People | p50 14, p90 24 ms (2) | |
| New photo appears | 4.1 ms (1) | 18 ms |
| App library scan | 884 ms, all 272,021 rows reused | 8.5 to 17 s |
| Heap peak during the run | 51% of maximum (259 MB of 512 MB) after `scene_search_first`; native 480 MB; thumbnails in memory 176 MB (pixels in native memory); inventory about 53 MB (estimate) | 73% |
| Face scanning, visual indexing | no data this session | |

### Diagnostics v1 (aggregates)

People: 338,622 faces, 35,802 clusters, not dirty, 0 pending; last step `restage` DONE in 48,495 ms. People reads this session: home served 106 times, **rebuilt once in 12,633 ms**; visual counts 13 reads, max 3,321 ms, total 19,480 ms. Databases: face 737 MB, visual 349 MB, People 32 KB, curation 20 KB. Thumbnail cache 805 MB, inventory cache 34 MB. Free storage 7.2 GB. Heap at capture 241 MB of 512 MB. Background visual work: unavailable.

Recent process exits: **two with reason 6 (`ApplicationExitInfo.REASON_ANR`, RSS 407 and 425 MB)** and three with reason 16 (app updates). The last crash is still the 0.9.2 OutOfMemoryError of 2026-11-22. Usage upload is on, with no upload yet.

## How to read it

- **Scene search is now the slowest thing in Atlas.** About 30 s per query, warm or cold: 24 s comparing the query with the indexed vectors and 5 s working out which photos the chips allow. Model load and tokenizer (#2155) now cost almost nothing. It is a scan of 110k vectors (1/2.5 of the library), so a fully indexed library would take about 70 s unless the scan changes. Find similar (13.7 s) uses the same vector store. Unit [#2322](https://github.com/LPStruiksma/atlas-gallery/issues/2322).
- **Pinch is still the worst gesture.** The median frame (45.8 ms) misses the deadline, as in 0.37.10, and the worst frames got longer (p99 252 ms). The two deadlines differ (33.4 vs 41.7 ms) because the frame cadence differs, so compare the medians, not the janky shares. Draw commands lead (53%). #1912.
- **Fling has shorter stalls but more of them, at 120 Hz.** p99 fell from 117 to 40 ms; janky frames rose from 11.7% to 16.9% at the same 16.7 ms deadline, and the median frame (10.7 ms) misses the 120 Hz frame time of 8.3 ms. Thumbnail decode and micro-thumbnail work run in almost every janky frame. Unit [#2323](https://github.com/LPStruiksma/atlas-gallery/issues/2323). Those sections ran on worker threads, not in the frame; from the build with #2323 on, a section off the main thread is marked `(worker)`, and the journey ends with how many small thumbnails were ready, made and kept, and how full their store is.
- **People's first open takes over 10 s.** The People steps were skipped because the page showed "Restoring people" for more than the test's 10 s wait. This is the app, not the test: diagnostics record one People home rebuild of 12.6 s. Once built, reads are fast (`people_status` 472 ms, `swap_person_photos` 186 ms, `person_open` max 391 ms). #1805.
- **The library scan is fixed.** `library_read` 38.1 s to 3.8 s, the app's own scan 884 ms, and the real refresh path 347 ms (#1547, #1929).
- **Two ANRs since the last update.** The 0.40.1 diagnostics kept the exit reason but not the ANR trace, so nobody can tell yet which screen froze. From [#2324](https://github.com/LPStruiksma/atlas-gallery/issues/2324) on, every exit is printed with its name, time, version and importance, and an ANR also with Android's description, the whole main thread and the first frames plus every Atlas frame of the other threads. Android keeps the dump itself, so the next export can still show these two if it has not dropped them. When a trace arrives, file one fix unit per distinct main-thread stack.
- **Diagnostics v2 fields ([#2192](https://github.com/LPStruiksma/atlas-gallery/issues/2192)).** Exports after 0.40.1 carry the header `ATLAS diagnostics v2 (aggregate-only)` while preserving all v1 fields and the combined `visual_photos_min` metric in `PerformanceAggregates`.
  - **Per-model visual indexing throughput:** Each embedding model that ran batches in the current process gets its own `Visual indexing throughput (<modelVersion>):` line (for example `siglip2_b16_224.int8:74da3ac2b46e`), showing aggregate `items/min`, committed item count, elapsed batch ms, mean `ms/item`, and measured batch count from actual batch counts and positive elapsed batch time (excluding one-time model load and tag sweeps). Measurements stay separate across model changes. Interrupted, skipped-only, or invalid-timing batches are reported separately and shown as `unmeasured (...)` instead of `0 items/min`. When no batches ran, a single `Visual indexing throughput:` line gives the explicit reason (`no photo access`, `visual indexing opted out`, `visual model not present`, `visual model not verified`, `visual index complete; no batches ran this session`, or `no visual indexing batches completed this session`).
  - **Swap person phases:** Every recorded phase in `PerformanceAggregates.SWAP_KEYS` (`swap_people_ms`, `swap_refs_ms`, `swap_target_ms`, `swap_first_version_ms`, `swap_version_ms`) keeps its `p50 / p90 / max` ms and sample count. Absent phases explicitly distinguish `no samples (not run in this version)` from `no samples (phase not reached)` rather than reporting 0 ms.
- **The viewer runs at 60 Hz, the grid at 120 Hz.** Every viewer journey reported display mode 10 (60 Hz). Not a bug in itself, but worth knowing when comparing frame times.
- **Still not measured:** face scanning and visual indexing rate (no work ran), Collections and albums, Trash, sharing.

## First fling after launch (#2323)

What the 0.47.3 and 0.48.5 runs showed ([0.47.3, 120 Hz](https://github.com/LPStruiksma/atlas-gallery/issues/2323#issuecomment-8082035230): 49.6 % janky, p99 202.5 ms; [0.48.5, 60 Hz](https://github.com/LPStruiksma/atlas-gallery/issues/2323#issuecomment-8082482861): 5.6 %, p99 53.5 ms, not comparable, a different refresh rate and day rows) points at the start: the fling ran with `store size not read yet`. The overlap with the library scan was inferred from times, not recorded.

### What the emulator measured

Both earlier API 35 runs used the Settings journey on a 60 Hz emulator (1080×2400). Each fling sample includes three throws in each direction. These are historical observations from separate runners. Frame deadlines differed and neither run exercised the populated-store setup below.

| Build and sample | Frames | Janky | p99 | Startup overlap |
|---|---:|---:|---:|---|
| [Main change #2499](https://github.com/LPStruiksma/atlas-gallery/actions/runs/52523152931/job/162502053766), first | 85 | 98.8% | 271.7 ms | Unmeasured |
| Same build, pinch | 28 | 100% | 635.8 ms | Unmeasured |
| [#2488 at 17e08239](https://github.com/LPStruiksma/atlas-gallery/actions/runs/52459900986/job/162314216297), first | 114 | 93.9% | 333.3 ms | None recorded |
| Same build, repeat | 109 | 93.6% | 217.0 ms | None recorded |
| Same build, pinch | 33 | 97.0% | 385.5 ms | Unmeasured |

The main run made and kept 26 small thumbnails. Worker time overlapping late frames included 3,957.9 ms making previews and 2,946.0 ms decoding. Worker time can overlap across threads. The earlier PR reused the repeat's attribution for the first sample, so its worker breakdown cannot establish the first fling's cost. These runs cannot establish a refresh bottleneck or a speedup.

### Refs #2323 · verification after takeover

- The battery planner calls `prepareCatalog` before the warmer. Both that walk and paged sizing now wait between folders during scrolling. A failed or interrupted walk leaves the previous complete size or an unknown size. The paged worker recounts after a completed orphan sweep before evicting live copies.
- With inventory already visible, refresh waits before starting a read and before processing its result. A provider call already in progress can finish. The first usable inventory proceeds immediately. Compare the time a job was open with its refresh read or folder walk time inside the FrameMetrics window.
- `feel_grid_fling` keeps the first result and its thumbnail counters. The same six touches run again after refresh and sizing settle (up to 60 seconds of waiting). A changed starting view, timeout or restarted job is reported as an unavailable comparison. Each sample uses its own frame deadlines.
- Pending matched emulator comparison on main and candidate. Run `SpeedTestSmoothnessJourneyTest` and `GridThumbnailFlingBenchmarkTest.populatedStoreDuringDayRowFlings` with the same API 35 image, display and animations. The latter uses 160 synthetic pictures on Medium day rows, starts refresh and a fresh walk of 4,096 synthetic JPEGs on the first real scroll, and logs `ATLAS_SCALE populated_store`. Repeat on each build and compare first and settled jank, p99, work intervals and pinch separately. Keep every first sample.

Independent live verification remains due within 168 hours of release on the cool S24+ at 120 Hz on battery. Require ≤5% janky frames and p99 ≤33 ms on the first `feel_grid_fling`, with overlap and the settled comparison reported. Emulator results cannot establish this target.

## People memory at this library size (#2349)

Measured on a JVM, not on the phone: 338,624 synthetic faces in 35,801 groups through the real `FaceIndexStore`, live objects only, above what the process held before. Repeat with `ATLAS_HEAP_PEAK=publish,review,both gradle :app:testDebugUnitTest --tests '*PeopleHeapPeakProbe'`.

| Work | Before | After |
|---|---:|---:|
| Placing 200 new faces | 219 MB | 166 MB |
| Reading the review for a person page | 193 MB | 139 MB |
| Both at the same time | 334 MB | 179 MB |
| Review kept in memory after that page | 115 MB | 100 MB |

An answer that is compared with every stored row ("Same person?", a name) needs 47 MB on top of the review it was given on; 75 MB before.

Answers in a row and the People page, same library (`ATLAS_HEAP_PEAK=answers,strips`):

| Work | 0.48.5 | Before | After |
|---|---:|---:|---:|
| Kept after each "Same person?" answer | 11 MB, no limit | up to 2.5 MB, no limit | last 5 only |
| Kept over 12 answers | about 125 MB (from 6) | 12 MB | 7 MB |
| Table of photos while the People strips are made (272,055 photos) | 35 MB | 35 MB | 2 MB |

The heap limit is 512 MB, and the inventory (about 53 MB per copy) and the UI come on top. **Where 0.42.3 crashed** (2026-12-25, heap at 509 of 512 MB, stack from the 0.47.3 export): `FaceIndexStore.commitPeopleReview` was reading back the whole membership after a "Same person?" answer, not grouping, as was first assumed.

The speed test of 0.47.3 (2026-12-26) peaked at 75% (381.8 MB) after `library_refresh`. That counts the garbage of the full scans before it. From the next version on the line also says how much is still in use after a collection.

## What the speed test and the diagnostics say about waiting (version 5, #2689)

Frame rows count pictures that came late. A screen that stands still for 600 ms and then moves fluently has no late picture, so up to version 4 that wait was in no number. From version 5 on every smoothness row also says how long the finger waited:

`answer on screen: 10 swipes after 9 ms, slowest 640 ms (number 3), still again after 410 ms, slowest 1200 ms`

- **after**: from the touch (or Back, or letter) to the end of the first picture made for it. Median first, then the slowest with its place in the step. More than 100 ms feels slow, more than 250 ms feels stuck.
- **still again**: to the last picture before nothing moved for 100 ms. Absent when the next move came first.
- The line `Waiting for the screen, all smoothness steps:` adds all steps up and names the three slowest answers.

The ten steps of version 5 follow the old nine, which keep their order and work, so their rows can still be compared:

| Step | What the finger does |
|---|---|
| `feel_viewer_back` | opens photos and goes Back, right after opening and after a rest, also from a photo opened just before |
| `feel_quick_swipes` | swipes on without waiting, right after opening a photo and in a photo opened again; says how many photos were passed |
| `feel_quick_back` | three Backs one after the other from a photo; says where Atlas was left |
| `feel_zoom` | double tap, pinch and drag in a zoomed photo |
| `feel_video` | opens a video, lets it play, goes on to the next item and Back |
| `feel_editor` | opens the editor and leaves it |
| `feel_date_scrub` | drags the date handle through the library |
| `feel_search` | opens Search and types a year letter by letter |
| `feel_albums` | opens Albums, scrolls, opens an album, scrolls, opens a photo and goes back to the top |
| `feel_pages` | opens and leaves every page of Collections |

Coming back from another app stays in `warm_resume_ms`, which is measured in normal use.

**Normal use.** The diagnostics have a line per version, `Waiting in normal use`, with the same answers counted per screen, and a `Held` line for every time the main thread was busy for 250 ms or longer: when, how long, on which screen, how long after which gesture, and the places in the code it was in. It holds fixed words and code places only, no photo, name or folder. The newest 15 and the longest 25 are kept, for three versions.

**What a frame is made of.** Every smoothness row also says what a normal frame costs, not only a late one (`a normal frame: commands 12.9 ms, …`, the median of each stage), how many frames were drawn in HDR with their median beside the others, and per frame how long the main thread and the render thread were at work or waited for a core. When `commands` is much longer than the render thread was at work, the picture waited for a free place in the screen's queue: a delay, not work. A median of `commands` and the other stages together near one picture (16.7 ms at 60 Hz) is the sign of it.

**A step that goes on and on.** After 1, 5 and 15 minutes in one step the speed test keeps what every thread in Atlas's own code is doing, as in a crash record. The diagnostics do the same at the moment they are written. In 0.65.0 one step waited 47 minutes for People, and nothing said for what.

**The first scene search** says where its copy of the index came from: opened again from its files, renewed, or built from the database. Only the last one reads the whole index, and it happens once.

## Targets

| Metric | 0.37.10 | 0.40.1 | Target |
|---|---:|---:|---:|
| Scene search, warm query | not measured | 31.0 s | ≤ 500 ms at 110k vectors, ≤ 1 s at 272k |
| Find similar | not measured | 13.7 s | ≤ 1 s |
| `feel_grid_pinch` median frame | 47.9 ms | 45.8 ms | ≤ the deadline; janky ≤ 5% |
| `feel_grid_fling` janky / p99 | 11.7% / 117 ms | 16.9% / 40 ms | ≤ 5% / ≤ 33 ms |
| People first open (cold summary) | not measured | > 10 s (rebuild 12.6 s) | ≤ 1 s to first rows |
| `people_status` median, worker running | 5.6 s | 472 ms (worker idle) | ≤ 300 ms, max ≤ 1 s, also with the worker running |
| Cold start to cached photos | not measured | p50 830 ms | p50 ≤ 500 ms |
| Java heap peak | 73% | 51% | < 60% |
| ANR exits | not recorded | 2 | 0, and every one keeps its trace |
| `library_read` | 38.1 s | 3.8 s | met (≤ 5 s) |

## History

- 0.65.0 (2027-01-02, speed test v4, charging, thermal 0; 272,459 items; before it, in brackets, 0.49.15 of 2026-12-31). Better: fling 0.3% late, pinch 18.2% (81.8%), filmstrip 6.4% (8.9%), viewer with details p99 48.5 ms (946 ms), Find similar 634 ms (5.2 s), cold start 323 ms (620 ms), heap peak 84% (92%). Worse: viewer swipe 37.4% (16.2%) and open and swipe with details 36.6% (21.3%), both with a video playing in them, which slowed all of Atlas to 30 pictures a second (#2696); `people_ready` 47 minutes, `person_open` 9.3 s (1.4 s), `swap_person_photos` 8.9 s (0.8 s), `people_membership` 1.4 s (0.1 s) and the first scene search 48.1 s (18.5 s), most likely all held up by one read over the whole library that ran eighteen times (#2695).
- 0.37.10 (2026-12-21, speed test v3, charging, People worker RUNNING; source `cmsg_019fpwdUqfs3YPXgjhfPFHReTi3bGVvcPdG2iFTChphVs2`): pinch 85.5% janky (p50 47.9 ms at a 41.7 ms deadline), fling 11.7% janky with p99 117 ms, `library_read` 38.1 s, `people_status` 5.6 s, `swap_person_photos` 5.0 s, `person_open` max 5.4 s, heap peak 73%. Units filed: #2155 scene search, #2156 speed test v4, #2157 People reads, #2158 fling stalls. The full tables are in git history of this file (PR #2159).
- 0.19.3 (2026-12-10): People steps skipped (grant captured at tap; fixed by #1838). `library_read` 36.6 s median under power save, thermal 2.
- 0.15.0 (2026-12-07): `library_read` median 35.3 s; cold start to cached photos 746 ms (one sample). See #1547.
