# PERF-0 — aggregate-only performance baseline

Source: [performance track #119](https://github.com/LPStruiksma/atlas-gallery/issues/119), [instrumentation unit #121](https://github.com/LPStruiksma/atlas-gallery/issues/121).

## Measurement and privacy boundary

The process-local `PerformanceAggregates` store retains at most 256 numeric samples per allowlisted metric. It reports nearest-rank p50/p90/p95 with counts; an instrumented metric with zero samples shows **No data yet. Do this action once.**, and an action with no source hook (A12–A22) shows **Not built yet**; never a fabricated zero. It never stores media URIs, filenames, person identities, search text, bitmap bytes, persistent analytics or network telemetry. The named `android.os.Trace` sections contain only constant labels (`atlas_activity_content` and `atlas_grid_scroll`).

**Settings → Advanced options → Performance** shows the latest read-only aggregate rows (#121 design brief revision 2): five headline rows first (cold start, grid frame time with % over frame budget, face scanning, visual indexing, peak Java heap), then **Action details** for 18 actions. A1, A2, A5 and A8 are omitted from display only because the headline measurements already cover those facts or provide a more useful measure. A3 and A4 remain separate rather than repeating a combined viewer preview headline. All 22 catalog keys and stored samples remain unchanged. Labels are plain words (the A1–A22 keys stay in this document and the tests); values give units, p50/p90/p95 and "N samples", and wrap under the label. Opening the Performance section forwards pending viewer samples and samples peak Java heap once; there is no continuous polling while Settings is open.

Grid frame intervals come from consecutive `Choreographer.FrameCallback` timestamps while a Photos, Search or person grid is actively scrolling. The frame callback is registered only during active scroll and is removed when scrolling ends or the route changes. Sampling uses Android's display frame clock without keeping Compose's animation clock continuously pending (which can prevent UI tests from reaching idle). `grid_frame_over_budget` records a 0/1 sample using the current display refresh rate (`1000 / Hz` milliseconds); Settings reports the fraction over budget with its own count. These are sampled frame-clock intervals, **not** a Perfetto/JankStats end-to-end GPU presentation trace, and sampling only active scrolls does not establish a whole-app jank rate.

The viewer probe reports selection/pager entry → first Coil preview. This is neither finger-down-to-display latency nor full-resolution image decode. The cold-start proxy ends at the next Compose frame following a mounted non-empty Photos grid, not a hardware presentation fence. Scanner throughput measures **successful positive** face or visual stage completions per measured stage duration; empty, held or zero-duration work is omitted. Peak heap fraction is `(totalMemory - freeMemory) / maxMemory`, sampled on demand.

## A1–A22 coverage

| Action | Live timing boundary in PERF-0 | Status |
|---|---|---|
| A1 App open → cached grid | OS process start (`Process.getStartElapsedRealtime`) → first Compose Photos grid frame | Proxy wired |
| A2 Grid scroll / fling | Consecutive active-scroll Compose frame intervals | Wired |
| A3 Open photo | Initial viewer page entry → preview-ready | Preview proxy wired |
| A4 Viewer swipe | Subsequent page entry or filmstrip selection → preview-ready | Preview proxy wired |
| A5 Face + visual indexing | Successful bounded worker stage elapsed time | Wired |
| A6 New photo appears | Published, authorized non-cached catalogue → next Compose frame | Publication proxy wired |
| A7 Return from viewer | Viewer close → next Compose frame | Proxy wired |
| A8 Memory / stability | Duration of on-demand Java heap sample | Sampling proxy wired |
| A9 Open People | People-tab selection → next Compose frame | Wired |
| A10 Open person / scroll | Reviewed-person entry → next Compose frame; person-grid frame intervals | Wired |
| A11 Search | Search-tab selection → next Compose frame | Wired |
| A12–A22 | Fixed keys and Settings rows only; no source hooks | Explicit follow-up |

Every wired action records milliseconds under `action_aN_ms`. Only measurements actually seen in a running process have samples. The A3/A4 split is assigned when samples are forwarded, using the first completed viewer-preview sample after an open as A3. Sampling may miss interrupted gestures or image loads; it does not manufacture completions.

## Targets versus measured device baseline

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

## #31 persistence acceptance benchmark (#1379)

Automated acceptance for [#31](https://github.com/LPStruiksma/atlas-gallery/issues/31) runs in the existing API 35 emulator job (`emulator-ui shard 1`, or shard 0 in an unsharded run) via `PersistenceAcceptanceBenchmarkTest` driven by `scripts/ci_android_upgrade_emulator.sh`. It uses synthetic fixtures only (6 scanned synthetic face photos + 12 pending synthetic photos, isolated app-private SQLite stores and preferences) and never touches real photos, faces, or names.

Each run seeds a partway People and visual-index scan with formed People groups, then executes:
- **5 force-stop relaunch cycles** (`adb shell am force-stop nl.atlas.gallery` between separate OS processes), and
- **5 background/foreground cycles** (`Lifecycle.State.CREATED` → `Lifecycle.State.RESUMED`).

Every cycle asserts that Photos (`atlas-timeline-grid`, no `atlas-first-scan`) and Albums (`atlas-album-card`) render a readable first frame, the People group count (named and unnamed) matches before relaunch/resume without flashing `"No people"` or `"Discover faces"`, Settings never shows `"Face scanning: Unavailable"` or `"Restoring…"`, and both face and visual scan progress continue forward from where they left off instead of restarting from zero.

**Crash diagnostics:** each phase (seed, each force-stop cycle, warm resume and cleanup), including failed instrumentation, writes its full crash buffer, logcat exit status (`.log.status`) and instrumentation output to `app/build/outputs/androidTest-results/accept1379/` in the existing shard test-results artifact. A failed phase captures before cleanup, and a failure outside instrumentation also gets a pre-cleanup snapshot. Unrelated crashes are logged with their full message and trace and do not fail the benchmark; cleanup does not replace an earlier failure status.

**Where to read the timings:** open the `emulator-ui shard 1` job log (or shard 0 when unsharded) and expand `ATLAS_PERSIST31 #31 persistence acceptance benchmark (#1379)`. Each run prints:
- per-cycle lines (`sample mode=cold|warm cycle=1..5 ...`),
- six aggregate summary lines (`aggregate mode=cold|warm metric=photos_ms|albums_ms|people_ms n=5 p50_ms=... p90_ms=... emulator=... api=... head=...`), also mirrored into `ATLAS_SCALE` (`event=persist31_summary`), and
- one budget verdict line (`budget baseline_cold_p50_ms=... measured_cold_p50_ms=... multiplier=1.5 status=...`).

**Budget gate:** fails on any state assertion failure, or when the cold-start Photos median (`p50_ms`) exceeds **1.5×** the recorded emulator cold-start median below. Until [#1360](https://github.com/LPStruiksma/atlas-gallery/pull/1360) records a numeric emulator baseline here, the check records all timings (`status=baseline_pending`) and fails only on state assertions. These are relative hosted API 35 emulator timings, not physical S24+ numbers.

- `persistence_acceptance_cold_p50_ms: pending` (awaiting #1360 emulator baseline)

