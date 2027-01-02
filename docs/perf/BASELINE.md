# PERF-0 — aggregate-only performance baseline

Source: [performance track #119](https://github.com/LPStruiksma/atlas-gallery/issues/119), [instrumentation unit #121](https://github.com/LPStruiksma/atlas-gallery/issues/121).

## Measurement and privacy boundary

The process-local `PerformanceAggregates` store retains at most 256 numeric samples per allowlisted metric. It reports nearest-rank p50/p90/p95 with counts; an instrumented metric with zero samples shows **No data yet. Do this action once.**, and an action with no source hook (A12–A22) shows **Not built yet**; never a fabricated zero. It never stores media URIs, filenames, person identities, search text, bitmap bytes, persistent analytics or network telemetry. The named `android.os.Trace` sections contain only constant labels (`atlas_activity_content` and `atlas_grid_scroll`).

**Settings → Advanced options → Performance** shows the latest read-only aggregate rows (#121 design brief revision 2): five headline rows first (cold start, grid frame time with % over frame budget, face scanning, visual indexing, peak Java heap), then **Action details** for 18 actions. A1, A2, A5 and A8 are omitted from display only because the headline measurements already cover those facts or provide a more useful measure. A3 and A4 remain separate rather than repeating a combined viewer preview headline. All 22 catalog keys and stored samples remain unchanged. Labels are plain words (the A1–A22 keys stay in this document and the tests); values give units, p50/p90/p95 and "N samples", and wrap under the label. Opening the Performance section forwards pending viewer samples and samples peak Java heap once; there is no continuous polling while Settings is open.

Grid frame intervals come from consecutive `Choreographer.FrameCallback` timestamps while a Photos, Search or person grid is actively scrolling. The frame callback is registered only during active scroll and is removed when scrolling ends or the route changes. Sampling uses Android's display frame clock without keeping Compose's animation clock continuously pending (which can prevent UI tests from reaching idle). `grid_frame_over_budget` records a 0/1 sample against the app's own vsync period: since PERF-FLING-2 (#2158) the counter listens with `Choreographer.VsyncCallback` (API 33+) and takes the period from the frame's timelines, because `Display.refreshRate` is the panel mode's rate (120 Hz on an S24+) even when frames are paced at 60 Hz, which made the owner's v3 run read "100% over budget" with nothing late. Without timelines it falls back to `1000 / Hz`. An interval counts as over budget past 1.2 budgets (vsync timestamps jitter; a missed refresh is at least two). Settings reports the fraction over budget with its own count and the median budget used (`budget 16.7 ms (60 Hz)`). Per scroll it also keeps blocking GC time and the composition time of grid tiles and date headers (`Grid scroll: …` rows; systrace sections `atlas_grid_tile`, `atlas_grid_header`). These are sampled frame-clock intervals, **not** a Perfetto/JankStats end-to-end GPU presentation trace, and sampling only active scrolls does not establish a whole-app jank rate.

The viewer probe reports selection/pager entry → first Coil preview. This is neither finger-down-to-display latency nor full-resolution image decode. Cold start and warm resume (#1045) end at a renderer-completed, grant-correct Photos grid draw matched to the exact Window FrameMetrics vsync, not a hardware presentation fence. Cold requires a cached grid and begins at OS process start; warm requires a real stopped-to-started Activity return with Photos active and starts at onStart. Missing or invalid draws are omitted, never stored as zero. Scanner throughput measures **successful positive** face or visual stage completions per measured stage duration; empty, held or zero-duration work is omitted. Peak heap fraction is `(totalMemory - freeMemory) / maxMemory`, sampled on demand.

## Reading the on-device speed test

Version 3 runs the five foreground gestures first. Keep Atlas visible until the gestures finish. Their Android FrameMetrics deadlines measure work on the window. The passive grid counter uses the display rate at the start of each scroll and rounds one refresh up to the next whole nanosecond. This allows both 8,333,333 ns and 8,333,334 ns for a regular 120 Hz tick.

The two library steps can each discard one scan if the provider changes. Atlas checks that the grant is unchanged before and after the settling delay. The total includes the discarded attempt and the delay. Only completed scans contribute round times and item counts. The Problems section keeps the original exception even after recovery.

`people_ready` waits for a readable publication under the current grant. `people_membership` reads aggregate membership from SQLite and reports the number of confirmed and automatically matched faces. Version 2's `people_rebuild` reconstructed a review snapshot from vectors, so those timings are incomparable. Use the recorded publication and restage durations in diagnostics to investigate actual background work. Progress can be unavailable during grouping.

Version 4 (#2156) adds, all as numbers or fixed words: each smoothness row ends with the display rate reported and the frame cadence actually delivered (median vsync gap), and the FrameMetrics stages (input, animation, layout, draw, sync, commands, swap, gpu, delay) that the janky frames spent their time in. Timed rows end with the People background work state at their start and end. "Conditions at start/end" give battery, charging, thermal status and power save. `scene_search_first` (text model released first) and `scene_search` run the real Search-tab scene session on the fixed query "a person standing outside"; their phase split is in the "Scene search: …" rows. "App library scans this session" lists the app's own scans, which `library_incremental_reload` (a full scan reusing objects) is not. A missing cold start row says how to record one.

The rest of version 4 (#2156): `library_incremental_reload` is now labelled "Load with previous inventory (full scan)", and `library_refresh` times the app's own refresh, `GalleryRepository.loadIncremental` (the generation delta a change notification runs) from a checkpoint read before its rounds; when the provider refuses the delta the round times the full scan the app falls back to, and the row says how many rounds took which path (the first refusal's record is under Problems); below Android 11 it says the delta is unavailable. `find_similar` runs the viewer's Find similar session on the middle photo (round 1 also loads the image model); a missing index is a skip with its reason. `video_first_frame` opens the middle video with ExoPlayer, paused and muted, onto an offscreen surface, to its first rendered frame. Timed rows also say what ran beside each round: People work state with the shared worker's stage (faces, visual or quality backfill), thermal status and charging. After the original five, unchanged journeys come `people_tab_open`, `person_page_scroll` (the first person tile; skipped with a reason when there are no named people) and `stories_open`. Every journey row also gives the display mode and the three app sections (constant names: `atlas_grid_tile`, `atlas_grid_header`, the `atlas_video_*` sections) with the most time inside janky frames; Android trace sections cannot be read back in process, so only sections routed through `AppTraceSpans` count. "Heap peak during this run" names the step after the highest Java heap sample and, from that same moment, the native heap, the in-memory thumbnails (measured), the inventory (an estimate from row count and name lengths) and why People and the visual store have no number. A missing cold start row says to force stop Atlas, open it from the home screen and run the test again.

Both `people_tab_open` and `person_page_scroll` report the time from the People tap until `atlas-people-home` appears, including restoration. They wait up to 30 s. On timeout the skip gives the elapsed time and whether `atlas-people-restoring` was present on the last poll. A ready home with no named people skips only the person scroll. Its frame measurements cover the scroll separately from opening People.

Heap samples taken around the timed steps update the observed process high-water mark. Allocations between samples can still be missed. Sampling inside the speed test does not add A8 user actions.

## A1–A22 coverage

| Action | Live timing boundary in PERF-0 | Status |
|---|---|---|
| A1 App open → cached grid | OS process start (`Process.getStartElapsedRealtime`) → completed cached Photos grid frame | Wired |
| Resume to Photos | Same-Activity stop/start → completed Photos grid frame | Wired, separate `warm_resume_ms` |
| A2 Grid scroll / fling | Consecutive active-scroll Compose frame intervals of Pictures, an album, Search results, a person, the pages Details opens and the Albums covers (#1018); other lists (Trash, face results, Stories) are not counted | Wired |
| A3 Open photo | Initial viewer page entry → preview-ready | Preview proxy wired |
| A4 Viewer swipe | Subsequent page entry or filmstrip selection → preview-ready | Preview proxy wired |
| A5 Face + visual indexing | Successful bounded worker stage elapsed time | Wired |
| A6 New photo appears | Published, authorized non-cached catalogue → first Compose frame of the shown page that has photos (#1018); dropped when the page changes first | Publication proxy wired |
| A7 Return from viewer | Viewer close → next Compose frame | Proxy wired |
| A8 Memory / stability | Duration of on-demand Java heap sample | Sampling proxy wired |
| A9 Open People | People-tab selection → next Compose frame | Wired |
| A10 Open person / scroll | Person-page entry from anywhere (#1020) → next Compose frame; person-grid frame intervals | Wired |
| A11 Search | Search page opened, by its tab or "Whole library" on any page (#1020) → next Compose frame; Back to it is no entry | Wired |
| A12–A22 | Fixed keys and Settings rows only; no source hooks | Explicit follow-up |

Every wired action records milliseconds under `action_aN_ms`. Only measurements actually seen in a running process have samples. The A3/A4 split is assigned when samples are forwarded, using the first completed viewer-preview sample after an open as A3. Sampling may miss interrupted gestures or image loads; it does not manufacture completions.

## Targets versus measured device baseline

The latest owner-phone numbers live in [DEVICE_BASELINE.md](DEVICE_BASELINE.md) (Atlas 0.37.10, 2026-12-21). Read that page first; the table below is the original #119 frame.

| Metric | Target (#119) | Real S24+ device baseline |
|---|---|---|
| Cold start → cached grid | p50 ≤ 500 ms | Pending device runs |
| Grid frames above refresh budget | < 1% | Pending representative scroll runs |
| Viewer tap → **full** image | p50 ≤ 150 ms | Not measured: preview proxy only |
| Face + visual indexing | +30% photos/min versus earlier baseline | Pending matched-corpus device runs |
| Peak Java heap at 250k media | < 60% maximum heap | Pending device stress run |

To compare future device results: force-stop/relaunch three times with the same authorized cached catalogue; record p50/p95 and n; repeat a fixed scripted grid fling and its refresh Hz; open a synthetic viewer set; run permitted face and visual work under comparable charging/thermal state; and sample heap using an agreed 250k-item test corpus. Record build SHA, device, cache/permission conditions, units, timestamps and counts, **never** identifying media. Do not backfill these pending cells from a JVM unit test, screenshot or proxy metric.

## Face ONNX thread budget: emulator evidence only

These rows are API 35 emulator measurements with the synthetic 24-photo corpus of `FaceScanThroughputBenchmarkTest` (opt-in, `-e atlasFaceScanBench true`). They are **not** the S24+ device baseline above, which stays pending, and they do not by themselves change `FaceOnnxThreads`.

| Unit | Conditions | Result | Evidence |
|---|---|---|---|
| PERF-4A (#1058) | 2 vCPU API 35, two independent emulators, idle (no foreground work), 1 → 2 → 1 intra-op thread groups | Median paired gain +58.0% and +60.4%; 3/3 valid groups each; 24/24 photos, 48 faces, raw-bit identical persisted faces | [PR #1341 evidence](https://github.com/LPStruiksma/atlas-gallery/pull/1341#issuecomment-7290024628), [run 46497527266](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46497527266) |
| PERF-4B (#1390) | Same groups, each scan run competing with continuous cached Pictures-grid flings in the real MainActivity (`measureFaceScanUnderForegroundFling`) | Median paired gain +24.8% and +23.4% (below the 30% threshold); 3/3 valid groups each, 1-thread drift ≤ 4.5%; 24/24 photos, 48 faces, raw-bit identical to an idle 1-thread reference on both emulators. Frames inside the scan windows (60 Hz, over budget = interval > 25 ms): median paired change with 2 threads −0.26 and 0.00 percentage points, p95 16.67 ms in every run, worst single interval 50 ms (a 1-thread run). Foreground work alone cost 1 thread about 18–20% throughput versus the idle reference. Fling capture covered 61–70% of each scan window | [run 47350514049](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47350514049), [#1390](https://github.com/LPStruiksma/atlas-gallery/issues/1390) |

Multicore emulators and physical devices are not measured; no general or device policy follows from these rows.

## Verification and acceptance

Deterministic JVM tests cover percentile/ring-buffer bounds, unknown keys, frame over-budget ratios, and initial-viewer/swipe preview samples. `PerformanceReportTest` pins the Settings copy. `PerformanceSettingsJourneyTest` renders the Settings screen with fixed synthetic aggregates at 1080×2340 and declares nine screenshots (`scripts/ui-evidence.d/63-perf-0.txt`): overview and action details in light and dark, populated and empty, plus the overview at 200% font.

The code and tests on this PR are **not automatically evidence of a green run**. The exact-head Android build/JVM checks must pass, followed by the API35 emulator shards, screenshot artifact validation, an independent CLEAN Review and a checked merge join. The PR's current draft/dev state must not be called accepted until the required CI and rendered images actually exist. No owner-phone measurements are claimed.

## Automatic cold / warm timing (#1045)

Settings → Advanced options → Performance retains current-main's five overview rows and eighteen catalog action rows, and adds a separately keyed **Resume to photos** detail row. Cold and warm samples use the existing bounded numeric store; old cold proxy samples are not directly comparable. The existing Review-triggered `emulator:run` shard 0 emits five cold force-stop samples and five same-PID HOME/return samples, with p50/p90/p95, emulator model/API and head. A missing completed warm frame fails the synthetic proof. The #31 relaunch test emits `ATLAS_READINESS1045` for People first named state and Settings readable-state separately. Hosted emulator timings are not S24+ device observations.

## PERF-GRID-3 (#1216): per-frame grid tile work during fling

Scope: removes per-frame work from visible grid tiles in `AtlasTimelineGallery`, `AtlasFeatureGrid`, `AtlasRatioGallery`, `MediaPreview` and `GridTilePreview` without changing thumbnail quality, zoom ladder, shared-element motion, selection or TalkBack labels:
- Replaces per-frame `.onGloballyPositioned { boundsInWindow() }` with `.onPlaced` coordinate retention and click-time `boundsInWindow()` computation for `SharedPhotoOrigins`.
- Isolates `ThumbnailPipeline.fastScroll` observation inside `FastScrollSharpWaiter` so tiles that already requested their sharp layer do not subscribe or recompose on fast-scroll start/end; initial state is checked via `Snapshot.withoutReadObservation`.
- Adds `contentType` to `AtlasTimelineGallery`'s `itemsIndexed` so date headers and photo tiles use separate Compose reuse pools.
- Reads `MediaRecord.uri` once per tile composition; builds one canonical presentation prefix from that URI for the sharp request, timeline alternate-size fallback and in-memory micro key, and builds `"Open …"` / `"Select …"` / `"Deselect …"` labels lazily inside `Modifier.semantics`.

> **Not valid as fling timings (found in #2158).** The four rows below, and every `PerfA2GridFlingFramesBenchmarkTest` number before schema 2, timed a still screen: under a Compose test rule the fling runs on the test clock, which stands still during a capture, and CI turns animations off. In [run 51050706226](https://github.com/LPStruiksma/atlas-gallery/actions/runs/51050706226) ten throws scrolled 16k to 56k px without one tile composed inside a capture. Use the PERF-FLING-3 section.

### Post-PERF-LOG-1 (`#1215`) emulator baseline on `main` (`PerfA2GridFlingFramesBenchmarkTest`, API 35 `sdk_phone64_x86_64`, 1080×2340@450, 60 Hz)

| Run (post-`#1250` `main`) | Columns | Pooled samples | Frame p50 (ms) | Frame p95 (ms) | Over-budget (>25 ms) | Throw 1 (memory-cleared) |
|---|---:|---:|---:|---:|---:|---|
| [run 46581589408](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46581589408) (`cf583ad`) | 4 | 138 | 16.67 | 16.67 | 0.0% (0/138) | p50 16.67 ms, p95 16.67 ms, 0.0% |
| [run 46581589408](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46581589408) (`cf583ad`) | 7 | 142 | 16.67 | 50.00 | 15.49% (22/142) | p50 33.33 ms, p95 66.67 ms, 62.86% (22/35) |
| [run 46573046403](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46573046403) (`974d798`) | 4 | 135 | 16.67 | 16.67 | 0.0% (0/135) | p50 16.67 ms, p95 16.67 ms, 0.0% |
| [run 46573046403](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46573046403) (`974d798`) | 7 | 142 | 16.67 | 16.67 | 2.11% (3/142) | p50 16.67 ms, p95 33.33 ms, 8.82% (3/34) |

### Paired fast-scroll recomposition counts (JVM Compose, `PerfGrid3TileWorkTest`)

| Scenario (MicroThumbnails active) | Legacy unconditional `fastScroll` read | Candidate (`FastScrollSharpWaiter` + `withoutReadObservation`) |
|---|---:|---:|
| 4-column `AtlasTimelineGallery` (24 visible tiles): start / end | 24 / 24 | **0 / 0** |
| 7-column `AtlasTimelineGallery` (70 visible tiles): start / end | 70 / 70 | **0 / 0** |
| Mixed (8 already-sharp + 4 waiting during fling): start / end / 2nd start | 8 / 12 / 12 | **0 / 4 (0 already-sharp, 4 waiting woken) / 0** |

Note: `GridThumbnailFlingBenchmarkTest` is the opt-in 20k-photo placeholder benchmark; fling frame timing on the two Pictures surfaces, the Medium day rows and the 7-column squares (`mediumRowsFling`, `sevenColumnFling`; the earlier `fourColumnFling` measured squares Pictures no longer shows, #1439), lives in `PerfA2GridFlingFramesBenchmarkTest` and runs in every standard `emulator:run`. The legacy arm reproduces the old unconditional observation in the candidate build, not a full old-build frame benchmark. Paired legacy-vs-candidate fast-scroll recomposition counts are verified in JVM Compose (`PerfGrid3TileWorkTest`) and on the API 35 emulator (`PerfGrid3FlingRecompositionAndroidTest`, logging `ATLAS_SCALE: PERF-GRID-3`). Exact-head after-change emulator numbers are recorded from the PR's `emulator:run` rather than backfilled from JVM runs.

## PERF-FLING-3 (#2158): where a long fling frame spends its time

`PerfA2GridFlingFramesBenchmarkTest` (schema 2) opens the real MainActivity without a Compose test rule, with animations on, and throws the Pictures grid five times with real touches. It reads FrameMetrics per drawn frame, vsync intervals (the passive counter's view), main-thread CPU time, blocking GC, and the named parts `atlas_grid_tile`, `atlas_grid_header`, `atlas_grid_prefetch` (main thread) and `atlas_grid_micro_read` / `_make` (workers). A throw in which no tile was composed fails. Two extra throws, outside the numbers, sample the main thread's stack.

**Emulator evidence, not the owner's phone.** API 35 `sdk_phone64_x86_64`, 1080x2340@450, 60 Hz, 1,000 synthetic photos, eight runs per arm on four emulators each. Same benchmark in both arms: [before](https://github.com/LPStruiksma/atlas-gallery/actions/runs/51070631266), [after](https://github.com/LPStruiksma/atlas-gallery/actions/runs/51070635477). Medians of the eight pooled runs:

| | 4 columns before | after | 7 columns before | after |
|---|---:|---:|---:|---:|
| Main-thread work per frame p50 (ms) | 13.7 | 6.1 | 17.6 | 6.9 |
| p95 (ms) | 84.7 | 49.8 | 117.7 | 66.5 |
| p99 (ms) | 123.7 | 77.8 | 214.4 | 98.5 |
| Frames with over 33 ms of main-thread work | 30.0% | 12.4% | 34.3% | 17.6% |
| Main-thread CPU, five throws (ms) | 1,408 | 856 | 2,168 | 1,338 |
| Preparing photos ahead, main thread (ms) | 241 | 45 | 463 | 77 |
| Composing tiles, main thread (ms) | 193 | 139 | 341 | 280 |

**Measured cause.** Choosing which photos to prepare ahead cost the main thread more than composing the tiles. Each finished load looked at the whole window again, one cache key per photo, and an unreadable photo was loaded again for as long as it stayed in the window (`GridThumbnailPrefetchWorkTest`). Each photo ahead is now looked at once per window. Choosing the photos a pinch would show, which starts as a scroll stops, moved to a worker thread.

**Read with care.** The two arms ran on different hosts: composing a tile, which did not change, also came out 18 to 34% cheaper after, so part of every gain is a faster host. Against that yardstick, preparing photos went from 1.2 to 0.4 times the tile cost at 4 columns and from 1.4 to 0.4 at 7. Total frame time and the FrameMetrics janky share (92 to 100% in both arms) are set by software rendering; more than half of the stack samples in long frames wait for it. Blocking GC was zero in 14 of 16 runs in each arm. Texture upload (FrameMetrics sync) had a p95 of 1.98 to 5.09 ms per run. The fixture shows almost no date headers (64 composed in all 32 runs), so their cost is not judged here.

**Not explained here:** which part filled the owner's 117 ms p99 frame. The speed test now also lists "Grid scroll: preparing photos ahead per scroll", so the next run on the phone can say. Targets there stay at most 5% janky and p99 at most 33 ms.

### PERF-FLING-2 comparison detail · Refs #2158

These are the schema 2 logs linked above, before (`437ddde`) and after (`8d1b91d`) the prefetch fix in [#2207](https://github.com/LPStruiksma/atlas-gallery/pull/2207). They predate schema 3 and the additional reuse of the micro-thumbnail memory key between lookup and queued load. No speedup is attributed to that reuse here.

Throw 1 cleared both memory caches. Throws 2–5 continued without clearing. Disk state was uncontrolled. **N** sums FrameMetrics frames across eight runs. Each triple gives p50/p95/p99 in ms, taking the median of each reported statistic across runs. **All** uses each run's five-throw pool before taking medians. Main sums input, animation, measure/layout and draw. Janky means total exceeded that frame's deadline. Interval is the benchmark's callback gap over the drawn span, with late defined as over 1.2 × 16.67 ms at the reported 60 Hz. Schema 2 omitted interval counts and in-scroll mode changes. The two comparison builds joined vsync timestamps across throws before differencing, so the pooled interval cells are omitted.

| Cols | Arm | Throw | N | Main | >33 ms % | Total | Janky % | Interval | Late % |
|---:|---|---:|---:|---|---:|---|---:|---|---:|
| 4 | before | 1 | 135 | 28.3/120.5/168.2 | 42.5 | 233.5/450.3/500.2 | 100.0 | 66.7/191.7/208.3 | 82.9 |
| 4 | before | 2 | 173 | 11.9/105.1/118.6 | 30.6 | 182.4/275.5/325.7 | 100.0 | 66.7/141.7/150.0 | 90.7 |
| 4 | before | 3 | 171 | 14.0/69.3/83.5 | 23.0 | 179.4/219.4/224.3 | 100.0 | 66.7/100.0/133.3 | 84.6 |
| 4 | before | 4 | 189 | 12.0/52.3/62.4 | 27.1 | 163.4/201.7/204.5 | 100.0 | 50.0/83.3/108.3 | 90.0 |
| 4 | before | 5 | 175 | 11.7/57.8/70.9 | 19.9 | 169.5/194.7/198.7 | 100.0 | 50.0/100.0/133.3 | 76.0 |
| 4 | before | all | 843 | 13.7/84.7/123.7 | 30.0 | 176.3/283.7/450.3 | 99.0 | — | — |
| 4 | after | 1 | 176 | 17.6/62.8/85.0 | 24.9 | 168.5/319.1/366.8 | 100.0 | 66.7/133.3/150.0 | 88.2 |
| 4 | after | 2 | 177 | 7.7/52.8/77.8 | 16.7 | 145.8/192.1/202.0 | 100.0 | 50.0/83.3/100.0 | 90.0 |
| 4 | after | 3 | 205 | 6.6/46.3/54.7 | 13.7 | 130.8/167.0/178.7 | 95.9 | 50.0/66.7/91.7 | 76.4 |
| 4 | after | 4 | 218 | 5.4/34.2/52.3 | 5.6 | 122.0/153.7/153.8 | 93.0 | 50.0/75.0/91.7 | 76.4 |
| 4 | after | 5 | 215 | 5.5/35.4/49.3 | 6.1 | 131.9/152.4/160.3 | 96.4 | 50.0/83.3/100.0 | 83.3 |
| 4 | after | all | 991 | 6.1/49.8/77.8 | 12.4 | 136.1/196.3/319.1 | 95.2 | — | — |
| 7 | before | 1 | 203 | 21.8/185.5/273.8 | 42.7 | 250.2/525.6/575.3 | 100.0 | 91.7/191.7/300.0 | 83.6 |
| 7 | before | 2 | 151 | 18.7/143.6/166.2 | 34.7 | 201.9/427.6/443.4 | 100.0 | 66.7/166.7/258.3 | 93.9 |
| 7 | before | 3 | 178 | 17.2/78.5/87.2 | 31.2 | 185.7/233.8/247.9 | 100.0 | 66.7/100.0/133.3 | 82.1 |
| 7 | before | 4 | 192 | 15.7/78.5/105.0 | 30.7 | 174.9/235.1/237.7 | 100.0 | 66.7/108.3/116.7 | 90.7 |
| 7 | before | 5 | 173 | 18.8/64.3/85.5 | 34.8 | 182.5/217.2/226.6 | 100.0 | 66.7/108.3/133.3 | 82.0 |
| 7 | before | all | 897 | 17.6/117.7/214.4 | 34.3 | 192.2/377.1/556.8 | 100.0 | — | — |
| 7 | after | 1 | 343 | 2.3/79.0/104.5 | 18.5 | 183.5/233.5/248.9 | 100.0 | 50.0/108.3/125.0 | 70.6 |
| 7 | after | 2 | 183 | 10.4/87.1/106.3 | 25.7 | 160.5/316.3/335.7 | 100.0 | 58.3/116.7/216.7 | 88.2 |
| 7 | after | 3 | 213 | 10.3/61.4/64.7 | 16.4 | 146.4/188.0/195.5 | 100.0 | 50.0/91.7/100.0 | 88.0 |
| 7 | after | 4 | 209 | 8.4/48.8/57.3 | 16.0 | 130.4/171.5/191.8 | 92.6 | 50.0/83.3/100.0 | 86.1 |
| 7 | after | 5 | 225 | 10.4/55.8/67.0 | 20.3 | 142.3/165.6/175.7 | 98.4 | 50.0/83.3/91.7 | 83.7 |
| 7 | after | all | 1173 | 6.9/66.5/98.5 | 17.6 | 150.6/225.2/334.0 | 97.7 | — | — |

The [final #2207 head, e53dbf3](https://github.com/LPStruiksma/atlas-gallery/actions/runs/51075801007/job/157746715868) pooled gaps **within** throws. In that separate single run, four columns had 121 drawn frames, interval 50.0/100.0/133.3 ms, 85.12% late and 98.35% FrameMetrics janky. Seven had 133 drawn frames, interval 66.7/116.7/216.7 ms, 85.51% late and 98.50% janky. These drawn-span estimates differ from jank by over five points at both densities.

Across the four longest main-thread frames of each pooled run (32 per arm and density), summed `atlas_grid_prefetch` fell from 306 to 23 ms at four columns and 490 to 32 ms at seven. `atlas_grid_tile` fell from 190 to 114 ms and 426 to 184 ms. None contained a recorded `atlas_grid_header`. Across all throws the worker `atlas_grid_micro_make` count increased from 698 to 1,066 at four columns and 1,581 to 1,943 at seven. The improvement cannot be explained by doing fewer micro-thumbnail generations. Both densities improved on pooled main p99 and the share above 33 ms. Interval misses rose on some throws, including four-column throw 1 and seven-column throw 3. The 60 Hz display report and 50–67 ms median delivered gaps do not establish an app rate request. No explicit 60 Hz window, surface or child-view request was found in Atlas source.

### Reading schema 3

Use `fourColumnFling` and `sevenColumnFling` on the same exact-head `emulator:run`. Compare `throw`, `repeated` (2–5) and `pooled` (1–5). The legacy `passive_*` fields retain the drawn-span estimate. `active_*` samples come from the scrolling grid itself, alongside observed `display_modes_hz` and per-tick `app_budget_ms`. For agreement compare the two `matched_*` percentages only when `matched_n` is nonzero. These pair each interval start with the actual FrameMetrics vsync of a draw. Empty distributions report −1. Callback gaps measure delivery cadence. FrameMetrics measures window work.

For the longest main frames, read `atlas_grid_header_layout` (header measurement) separately from header composition. `worker_decode_ms` sums overlapping `atlas_grid_decode` worker time, including source access and scaling on generation. It can overlap across threads and nest inside micro reads or makes. Do not add it to main time. `sync_ms` measures FrameMetrics sync, which may include texture uploads. Read it alongside RenderThread command issue time (`commands_ms`). Neither isolates upload time. Blocking GC deltas cover the throw and cannot identify an individual frame.

Keep [#2158](https://github.com/LPStruiksma/atlas-gallery/issues/2158) on `verify:live` for independent verification within 168 hours of release. On the owner device require `feel_grid_fling` ≤5% janky and p99 ≤33 ms, and the Grid frame time over-budget share within five percentage points of FrameMetrics jank for comparable scroll samples.

## PERF-KEY-1 (#1209): pictures read again after a library change

Every key of a decoded picture carried the catalogue's publication counter, so each publication made the app read and decode all of them again. The key now carries the media grant's generation (`featuremedia/DecodedImageFence.kt`), which a library change does not move.

JVM, `DecodedImageFenceTest`: a library of 2,000 invented photos, 62 pictures in memory (60 grid tiles of four columns, and one opened photo at 800 and 2400 px), real Coil requests and memory cache.

| Pictures read again | Before | After |
|---|---:|---:|
| Refresh that changed nothing (also every cold start) | 62 of 62 | 0 |
| One photo added | 62 of 62 | 3 (the new tile, and the two sizes of the photo now opened) |
| One photo edited | all (same rule, not run) | 1 |
| Access shrank, was lost, or hand-picked photos were published again | all (same rule, not run) | 62 of 62, by design |

Emulator, the real Pictures screen of 24 drawn photos, one photo added (`LibraryChangeKeepsPicturesJourneyTest`, API 35):

| | Before | After |
|---|---|---|
| Unchanged photos read again | yes, the test fails ([run 51231179596](https://github.com/LPStruiksma/atlas-gallery/actions/runs/51231179596)) | 0 on four of four emulators ([run 51231176623](https://github.com/LPStruiksma/atlas-gallery/actions/runs/51231176623)) |
| Picture memory, before and after the change (`ATLAS_PINCH`) | 22.2 MB → 44.8 MB: every picture decoded a second time | 22.2 MB → 23.1 MB: the new photo at two sizes |

## PERF-10 (#1820) — one new picture at SMALL

`GalleryMediaStoreObserverJourneyTest` on API 35 uses 240 synthetic 48 × 48 PNGs, newest first, at the top of the seven-column grid. Five successive inserts run from clearing `IS_PENDING` to the new inventory item and its composed tile. The nearest-rank p50 is the third sorted sample. The limit is 1,000 ms.

| Seven-column run | Samples (ms) | p50 (ms) | App source opens per delta |
|---|---|---:|---|
| [16d38c5d before #1959](https://github.com/LPStruiksma/atlas-gallery/actions/runs/48460881116) | 1555, 579, 2288, 2153, 611 | 1555 | 97–106 |
| [1342204d after #1959 and #1641, shard 2](https://github.com/LPStruiksma/atlas-gallery/actions/runs/52049308613/job/160937464096) | 347, 372, 324, 345, 334 | 345 | Provider lines absent from the job log |
| [de48f01a, shard 2](https://github.com/LPStruiksma/atlas-gallery/actions/runs/52120422705/job/161166005853) | 282, 329, 333, 321, 292 | 321 | Refresh of an unchanged library: 2, both started by the look-ahead (`prefetch_sharp`); all 70 tiles on screen came from memory. The insert was not reached |
| [736a8ec8, shard 1](https://github.com/LPStruiksma/atlas-gallery/actions/runs/52227482926) | 303, 292, 287, 335, 346 | 303 | 3 for the insert: the new photo twice (its tile and its small copy), and the small copy of the one tile that it pushed off the screen. 2 for a refresh of an unchanged library, both look-ahead photos below the screen. No tile on screen was read again |

The decoded-picture key change in #1959 is described above. The later timing meets the target. It cannot establish the seven-column source count.

For read counts, the journey separately refreshes the unchanged library and inserts one more PNG. Read `ATLAS_PERF10 event=small_reads` alongside the copied `ATLAS_SCAN` and MediaProvider lines. The marker follows the PNG write. Count `Open with lower FS` for the app UID through three seconds of quiet. No photo on screen may be opened again. Besides the new picture (its tile and its small copy) for `delta_published changed=0` (zero exact-row probes), only photos beside the screen that the look-ahead reads may be opened, once each. Prefetch and neighbour counts are loads started after cache checks. Visible counts are successful sharp tile requests, split by Coil memory-cache and disk results. Micro disk hits come from the separate thumbnail store.

## PERF-PUB-2 (#1211): one new photo no longer writes the whole People and visual catalogue

After every library change Atlas compared all photos with the People catalogue and, when anything differed, staged and wrote every row again in both databases. Now it compares the new library with the one the catalogue was made from, and writes only the rows that differ.

JVM on a cloud computer, `PeoplePublicationCostTest`, 250,000 invented photos and videos, no faces scanned:

| | Before (b2aa565e9) | After |
|---|---:|---:|
| One photo added | 18,736 ms, 1,000,504 rows written | 411 ms, 6 rows |
| One photo removed | 19,017 ms, 1,000,501 rows | 402 ms, 6 rows |
| Library read again, nothing changed | 1,585 ms, 0 rows | 108 ms, 0 rows |
| Whole catalogue written (first time, changed models, see below) | 18,988 ms | 15,688 ms |

Rows are SQLite's own count of changed rows in the face and the visual database together. About 250 of the 411 ms is the hash of the whole library that the app keeps to recognise it after a restart.

The whole catalogue is still written when the process has not seen the library the catalogue was made from (a start that finds no saved library, or another one), after a change of access, detector or model, when more than 10,000 rows changed, when a cap is reached, when one item is listed twice, and whenever a store finds that it holds something else than expected. The log then says why: `publication_update refused reason=…`.

`PeopleChangedRowsTest` makes 360 random library changes both ways, with scans, names, covers, moments and open leases in between, and compares every table of both databases.

On the phone: 48,495 ms for 0.40.1 (`DEVICE_BASELINE.md`, last step `restage`). To compare, read `publication_update … rows=… ms=…` in the log, or "last step `update`" in the next speed test.

## PERF-TILE-2 (#1229): a sharp copy of each photo on the phone

Refs #119 A2 (grid scroll), A4 (thumbnail/decode), A12 and A15. Atlas keeps a copy of each photo you look at, its shortest side 544 pixels, and reads that instead of the camera's file when the photo is no longer in memory. Everything below is the emulator with invented photos: 2 cores, Android 15. Phone figures come from the speed test (`DEVICE_BASELINE.md`).

### One picture

`MediaThumbnailBenchmarkTest`, a tile of 544 pixels through the app's own image loader, 30 samples after the first, [run 53117449248, shard 0](https://github.com/LPStruiksma/atlas-gallery/actions/runs/53117449248/job/164498708971). p50 / p95 in ms:

| Photo | Without copies | No copy yet | With a copy | Android's own thumbnail | Making a copy | Size of the copy |
|---|---:|---:|---:|---:|---:|---:|
| JPEG, 12 MP, 4.5 MB | 89.0 / 109.5 | 89.8 / 92.5 | 6.2 / 13.4 | 3.0 / 4.9 | 91.0 | 108 KB |
| JPEG, 50 MP, 18.2 MB | 300.9 / 305.7 | 300.2 / 315.2 | 6.1 / 7.6 | 3.0 / 3.3 | 299.8 | 107 KB |
| HEIC, 12 MP, 5.1 MB | 529.9 / 568.3 | 532.7 / 570.7 | 6.2 / 8.4 | 3.2 / 3.8 | 529.6 | 120 KB |

- A tile without a copy is as fast as before: the copy is made after the tile has its picture, on one thread with background priority.
- Android's own thumbnail is no source for the copy. Asked for 544 pixels, `loadThumbnail` gave 571x428 and 544x408, shorter than a tile needs at three columns, and the first one took as long as the original (84.9, 291.8, 558.2 ms).
- The copies look like the original at that size: likeness to the exact average of the photo 24.0, 23.7 and 23.0 dB, against 24.4, 23.7 and 21.7 dB for the original's own decode, and 20.7 to 21.4 dB for Android's thumbnail.
- These photos are full of noise, so the copies are large. The plain ones of the scroll test take 32 KB.

The older comparison at 384 pixels, which led to this tier, gave the same picture in [run 52638968799](https://github.com/LPStruiksma/atlas-gallery/actions/runs/52638968799) and again in the run above: original 73.2, 282.8 and 520.4 ms against 1.0 to 1.2 ms for a stored file, and for a 1080p video 78.0 ms against 0.57 ms stored and 1.69 ms from Android. The emulator has no encoder for 4K video, so that row is missing.

### A whole screen

Time from the end of a movement until every picture of the screen is sharp. 1,200 photos of 12 megapixels, three rounds on one emulator, [run 53127880811](https://github.com/LPStruiksma/atlas-gallery/actions/runs/53127880811), p95:

| Columns | Small copies only | With sharp copies | Ratio | Late frames |
|---|---:|---:|---:|---:|
| 4 | 2,251 ms | 1,423 ms | 0.63 | 60.3 % to 65.6 % |
| 3 | 1,268 ms | 623 ms | 0.49 | 58.5 % to 64.6 % |

Every movement ended sharp, without grey tiles in either arm. The goal was half the time and no more late frames, so **on the emulator the goal is not met**. A system trace of the same run shows what is left:

- Reading and decoding a picture, without the graphics part: 204 ms from the original, 37 ms from a copy (p50, all threads busy).
- With copies the emulator's drawing thread is busy 87 to 101 % of the longer waits, some 30 frames of 60 ms, nearly all of it waiting for the emulated graphics card. Handing one picture to that card takes another 82 ms. So this test then measures the emulated card. The extra late frames have the same cause: more pictures arrive while the grid still moves.

Photos of 1.2 megapixels hardly gain anything in this test. What a phone gains has to come from its own speed test.

### How much fits

At most 4 GB, a thirty-second of the phone's storage if that is less (below 128 GB), and never so much that less than 2 GB stays free. At some 50 KB a copy that is 80,000 photos, 30 % of a library of 270,000, the newest first. The two kinds of test photos show the limits: 133,000 (49 %) at 32 KB and 39,000 (14 %) at 110 KB. How large the copies of real photos are is in the report of the speed test ("sharp pictures"). Without a copy a photo is shown as it was before.

Not served from a copy: the day view (up to 900 pixels), an open photo, the editor, a photo whose short side is at most 680 pixels or six times as long as it is high, and a photo that has just been edited. On a screen 1,440 pixels wide three columns ask for more than 544 pixels and read the original too; four and more use the copy.

Under test instrumentation no copies are made or swept unless a test asks for it, and the budget of an emulator is 256 MB.

### Made ahead while charging (#2630)

While the phone charges, and is not hot, Atlas makes the copies of photos and videos that have none yet, newest first, after the small ones. `MediaThumbnailBenchmarkTest#aChargeMakesTheSharpCopiesAhead` runs that work and then reads the pictures as a tile does. Middle of three rounds, [run 53139047463, shard 0](https://github.com/LPStruiksma/atlas-gallery/actions/runs/53139047463/job/164562625241); "on demand" and "no copy" are `sharp_warm` and `micro_only` of the same run, p50 / p95 in ms:

| Source | Small copy | Sharp copy | Sharp, a minute | No copy | Copy made on demand | Copy made while charging | Size |
|---|---:|---:|---:|---:|---:|---:|---:|
| JPEG, 12 MP | 45 ms | 69 ms | 874 | 67.5 / 75.0 | 5.4 / 8.0 | 5.3 / 11.3 | 108 KB |
| JPEG, 50 MP | 166 ms | 237 ms | 253 | 231.6 / 235.1 | 5.0 / 5.5 | 5.2 / 9.2 | 107 KB |
| HEIC, 12 MP | 423 ms | 421 ms | 142 | 404.5 / 452.5 | 5.1 / 7.3 | 5.1 / 6.8 | 120 KB |
| Video, 1080p | 65 ms | 94 ms | 641 | 63.6 / 71.7 | 5.6 / 8.2 | 5.4 / 8.2 | 16 KB |

- A copy made while charging is read as fast as one made on demand. What charging adds is that the first look at a photo is sharp at once too.
- A video shows its first frame, in the grid and in its copy. Android's own thumbnail is no source for it: 540x304 where a tile asks for 967x544, and a frame from another moment.
- 4K video is not measured: `MediaThumbnailBenchmarkTest$Unsupported: encoder rejected 3840x2160`.
- A charge with nothing left to do looked through the 40 pictures in 4 ms.

**After one charge**, calculated from these times for a library of 270,000 that has no copies yet. First all small copies, then sharp ones until the store holds what it keeps (80,000 at some 50 KB a copy, 30 % of the library):

| All photos are | All small copies | 80,000 sharp copies | Together | In a charge of 8 hours |
|---|---:|---:|---:|---|
| JPEG, 12 MP | 3.4 h | 1.5 h | 4.9 h | everything that fits |
| JPEG, 50 MP | 12.4 h | 5.3 h | 17.7 h | 64 % of the small ones; the sharp ones are done in the third charge |
| HEIC, 12 MP | 31.7 h | 9.4 h | 41.1 h | 25 % of the small ones; the sharp ones are done in the sixth charge |

That is time at work on an emulator of 2 cores, which reads HEIC without the help of a chip. Android also stops such work after some minutes and lets it go on later; it then continues where it was. Copies of photos you look at are made in between as before. How far the phone is, and at how many copies a minute, is in the diagnostics ("Sharp thumbnails while charging").

### Repeat it

`adb shell am instrument -w -e atlas_media_benchmark_opt_in true -e class nl.atlas.gallery.MediaThumbnailBenchmarkTest nl.atlas.gallery.test/androidx.test.runner.AndroidJUnitRunner`, and the same with `-e atlas_thumbnail_fling_opt_in true -e atlas_thumbnail_fling_photo 12mp -e class nl.atlas.gallery.featuregrid.GridThumbnailFlingBenchmarkTest`. Results are in logcat under `ATLAS_M_BENCH` and `ATLAS_SCALE`.
