# Owner-device performance baseline (current)

Every Atlas seat reads this page before performance work. It holds the latest numbers from Lukas's own phone. They are aggregate numbers only: no photo, name, place, file name or search text. A newer owner speed test replaces the "Current" section and moves the old one to "History".

Source: Lukas, AutoDev Claude project thread, 2026-12-21 16:00Z (message `cmsg_019fpwdUqfs3YPXgjhfPFHReTi3bGVvcPdG2iFTChphVs2`). Units filed from it: #2155 scene search, #2156 speed test v4, #2157 People reads, #2158 fling stalls; pinch stays #1912/#1913, full scan #1547. Goal: [#119](https://github.com/LPStruiksma/atlas-gallery/issues/119).

## Current: Atlas 0.37.10, build 261221093 (2026-12-21)

Device and conditions: Samsung S24+ (SM-S926B), Android 17 (API 37), heap class 256 MiB, heap limit 512 MiB. 265,121 photos and 6,859 videos (271,980 items, 411 folders, one volume, full photo access). Published inventory equals MediaStore (difference 0). Battery 53%, charging, thermal status 1, power save off, battery optimisation exempt. People background work was RUNNING during the run. Visual index 102,598 of 271,951 done. Speed test v3, 5 rounds, total 348.3 s.

### Smoothness (FrameMetrics, hands-off scripted gestures)

| Step | Frames | Janky | Deadline | p50 | p90 | p99 | vs 5% budget |
|---|---:|---:|---:|---:|---:|---:|---|
| `feel_grid_fling` grid fling | 256 | 11.7% (30) | 16.6 ms | 5.6 ms | 22.0 ms | 116.9 ms | over |
| `feel_grid_pinch` grid pinch out and back | 488 | **85.5% (417)** | 41.7 ms | 47.9 ms | 68.5 ms | 129.5 ms | over |
| `feel_viewer_swipe` 10 viewer swipes | 765 | 4.7% (36) | 16.5 ms | 3.5 ms | 7.5 ms | 15.2 ms | within |
| `feel_details` details open/close | 84 | 3.6% (3) | 8.3 ms | 3.1 ms | 5.5 ms | 21.0 ms | within |
| `feel_filmstrip` filmstrip scrub | 218 | 4.6% (10) | 16.6 ms | 4.1 ms | 7.6 ms | 22.4 ms | within |

### Timed steps

| Step | Median | Min | Max | Rounds | Items |
|---|---:|---:|---:|---:|---:|
| `library_read` cold full scan | 38.1 s | 32.8 s | 68.0 s | 3 | 271,980 |
| `library_incremental_reload` load with previous inventory | 32.6 s | 31.0 s | 32.6 s | 3 | 271,980 |
| `search_year` year search over all photos | 664 ms | 537 ms | 736 ms | 5 | 144,060 |
| `thumbnails` 30 thumbnails | 137 ms | 123 ms | 1,221 ms | 5 | 30 |
| `full_photo` 3 full-size photos | 66 ms | 64 ms | 70 ms | 5 | 3 |
| `people_ready` | 0.4 ms | | | 1 | |
| `people_status` | **5,648 ms** | 1,672 ms | 7,131 ms | 5 | |
| `people_membership` published counts | 230 ms | 210 ms | 335 ms | 5 | 82,289 |
| `person_open` biggest person | 984 ms | 866 ms | **5,367 ms** | 5 | 11,455 |
| `photo_people` who is in 20 photos | 9.2 ms | 5.3 ms | 44 ms | 5 | 12 |
| `swap_person_photos` find a person's photos | **5,041 ms** | 610 ms | 5,566 ms | 5 | 200 |
| `face_find` faces in 3 photos | 200 ms | 171 ms | 211 ms | 5 | 5 |

### Recorded while using the app (passive PERF-0 store)

| Metric | Value |
|---|---|
| Cold start to cached photos | no samples |
| Grid frame time | p50/p90/p95 17 ms, 256 samples, **100% over frame budget** |
| Face scanning | p50 890, p90 1,088 photos/min (4 samples) |
| Visual indexing | p50 144, p90 252, p95 290 photos/min (33 samples) |
| Java heap peak | 73% of maximum (13 samples) |
| Open a photo | p50 2.7, p90 19 ms (4) |
| Viewer swipe | p50 0.5, p90 6.5, p95 40 ms (12) |
| New photo appears | 18 ms (1) |
| Return from viewer | p50 21, p90 32 ms (4) |
| Open Search | 118 ms (1) |
| Swap person phases (`swap_people_ms` … `swap_version_ms`) | no samples |

### Diagnostics v1 (aggregates)

People: phase REVIEW_AVAILABLE, 271,951 eligible and processed, 338,619 faces, 35,800 clusters, not dirty. Last publication 87,473 ms; last step `restage` DONE in 44,109 ms. Databases: face 727 MB, visual 259 MB, People 32 KB, curation 20 KB. Thumbnail cache 805 MB, inventory cache 34 MB. Free storage 9.3 GB. Heap used at capture 334 MB of 512 MB (65%).

Real app scans in the log: `elapsed_ms=17260 reused=271951` and `elapsed_ms=8531 reused=271980`, both SUCCESS. Last crash: `java.lang.OutOfMemoryError` on 0.9.2 (2026-11-22), none since. Five recent process exits all have reason 16 (`ApplicationExitInfo.REASON_PACKAGE_UPDATED`, i.e. app updates, not kills), with RSS up to 789 MB at exit.

## How to read it

- **Pinch is the worst path.** Even on a relaxed 41.7 ms deadline, the median frame (47.9 ms) misses it, so nearly every pinch frame does too much work, not a few spikes.
- **Fling is fine on average but has long stalls.** p50 5.6 ms, p99 117 ms: about 1 frame in 9 drops, and the worst ones take 7 frames.
- **The passive grid counter disagrees with FrameMetrics.** It saw 17 ms intervals on every frame while FrameMetrics work was 5.6 ms. So the display delivered 60 Hz during scroll, or the counter's refresh rate is wrong. Treat "100% over budget" as unexplained until a seat records the display mode during the scroll.
- **People reads are slow and vary 4x.** `people_status` 1.7 to 7.1 s and `swap_person_photos` 0.6 to 5.6 s, both while the background People worker was RUNNING. Lock or I/O contention with the worker is the leading suspect; the speed test does not record it yet.
  - Cause found (#2157, code reading plus `PeopleReadLatencyTest`): all three steps read the People home summary (`people_status` directly, `person_open` and `swap_person_photos` through the biggest person), and the face-quality backfill the worker runs on a fully scanned library threw that summary away after every photo it scored. So nearly every read rebuilt the whole-library summary (all named faces joined, 35,800 groups counted). On top, the visual-index counts in `people_status` queued behind the indexer's own lock, and `person_open` checked the photo grant twice per photo. Fixed by #2157's PR; Export diagnostics now has a "People reads this session" line (home served vs rebuilt, rebuild and visual-count times). The owner's next speed test confirms the numbers.
- **`library_incremental_reload` is not the app's refresh.** It calls `GalleryRepository.load(previous = …)`, a full MediaStore scan that only reuses objects. The app's real refresh logged 8.5 s. Seats must not read 32.6 s as the incremental refresh cost.
- **Heap is close.** 73% peak is over the 60% target with a 512 MB limit; RSS was up to 789 MB at an update exit.
- **Not measured at all:** cold start, scene search ("man standing" felt slow to Lukas), Find similar, Stories, video start, Collections and albums, Trash, sharing, the People tab first frame, and per-model visual indexing.

## Targets for the units filed from this run

| Metric | Now | Target |
|---|---:|---:|
| `feel_grid_pinch` janky | 85.5% | ≤ 5% at the same deadline |
| `feel_grid_fling` janky / p99 | 11.7% / 117 ms | ≤ 5% / ≤ 33 ms |
| `people_status` median | 5.6 s | ≤ 300 ms, max ≤ 1 s |
| `swap_person_photos` median | 5.0 s | ≤ 500 ms |
| `person_open` max | 5.4 s | ≤ 1.5 s |
| Scene search, warm query | not measured | ≤ 500 ms at 100k vectors |
| Cold start to cached photos | not measured | p50 ≤ 500 ms |
| Java heap peak | 73% | < 60% |

## History

- 0.19.3 (2026-12-10): People steps skipped (grant captured at tap; fixed by #1838). `library_read` 36.6 s median under power save, thermal 2.
- 0.15.0 (2026-12-07): `library_read` median 35.3 s; cold start to cached photos 746 ms (one sample). See #1547.
