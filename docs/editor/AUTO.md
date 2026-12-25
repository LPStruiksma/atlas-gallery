# EDIT-6 — Automatic straightening and tone

Status: **pure Kotlin suggestion algorithms implemented**. Render/export and UI integration remain separate work.

## Contract

- Pure Kotlin under `app/src/main/java/nl/atlas/gallery/featureeditor/auto/`; synthetic JVM tests under `app/src/test/java/nl/atlas/gallery/featureeditor/auto/`. No Android UI, Gradle/dependency changes, ML models, or writes to `featureeditor/engine/**`.
- `AutoStraighten.suggest(luma, width, height): StraightenSuggestion?` operates on a downscaled luminance plane, with a documented pixel representation. Detect consistent horizontal or vertical line evidence (Hough or equivalent gradient voting), report an angle in `-45..45` and meaningful confidence, return `null` for insufficient/ambiguous evidence. Convert an accepted suggestion to `EditOperation.Straighten(id, degrees)` for `EditHistory`. Confirm sign convention and no-op behaviour in tests.
- `AutoAdjust.suggest(stats): List<EditOperation.Adjust>` uses a documented immutable histogram/statistics representation. Emit deterministic, finite, within-`AdjustParam`-bounds values for exposure, contrast, highlights, shadows, temperature and tint. Stable operation IDs must be suitable for recipes/history. Neutral inputs should be approximately zero.
- Synthetic tests cover rotated line grids and horizons with maximum absolute angular error 0.5°, texture-only/no-line `null`, under-/over-exposed gradients moving toward mid-grey, white-balance casts, neutral images, determinism, invalid inputs, and bounds.
- Performance target: both suggestions ≤30 ms each at 512 px long edge on a reproducible JVM benchmark, with machine/JDK, warmup, sample count and percentile documented below. Phone/emulator timings are separate future proof.

## Algorithms

`AutoStraighten` accepts a row-major, stride-free unsigned 8-bit luminance plane. It applies a
Sobel filter, separates approximately horizontal and vertical evidence, and votes in a Hough accumulator.
The search covers −60° through +60° in 1° steps and refines the strongest peak at 0.25°
intervals between its neighbours. Refinement averages scores from two projection grids offset
by half a pixel to reduce rounding bias. The overlap beyond 45° handles near-diagonal edges
whose Sobel components tie. The correction rotates the line to the nearer axis, clockwise positive, within ±45°.
A peak needs both line concentration and separation from its strongest distant competitor.
Otherwise the result is `null`. Ceiling-divided stride keeps the vote to 8,000 points or fewer.
Pass `history.nextId()` to `suggestion.asOperation` before applying an accepted correction.

`ToneStatistics` owns defensive copies of three 256-bin RGB histograms with equal, non-zero sample
counts. `AutoAdjust` derives mean and 5th/95th percentiles, applies documented neutral targets
(middle grey and a 5–95% range), and uses channel means for grey-world temperature/tint. When the 5th–95th
percentile span falls below 10% of full scale, contrast, highlights and shadows taper linearly
to zero to avoid stretching noise in flat fields. Exposure and white balance remain active.
It always returns the same six stable operation IDs in renderer order and clamps every finite value to its
`AdjustParam` range.

## Measurement record

Desktop JVM measurement on 2026-11-20: Linux x86_64 container, OpenJDK 21.0.2, Kotlin compiler
2.0.21. `AutoBenchmarkTest` constructs a 512×384 synthetic grid and neutral histograms, performs
20 warm-up calls, then records 200 calls per algorithm with `System.nanoTime()`. Run it with:

    gradle :app:testDebugUnitTest --tests nl.atlas.gallery.featureeditor.auto.AutoBenchmarkTest --no-daemon

The repository checkout did not contain `./gradlew`, and the installed Gradle could not resolve the
future Android Gradle Plugin 8.13.2. Therefore the same benchmark body was compiled directly with
the installed Kotlin compiler and run with `java`. Results were: auto-straighten median **18.430
ms**, p95 **20.097 ms**, max **25.807 ms**; auto-tone median **0.042 ms**, p95 **0.150 ms**, max
**0.312 ms**. The earlier desktop p95 values met the 30 ms target **before the sampling-cap correction**.
The regression benchmark now also records `straighten-dense` on 512×384 two-pixel stripes;
record its new timings from a fresh run rather than treating the earlier numbers as exact-head
measurements. These are reproducible desktop JVM numbers, not hosted-CI or Samsung S24+ measurements.

### Hosted baseline, before dense-loop optimization (2026-11-30)

[Evidence receipt](https://github.com/LPStruiksma/atlas-gallery/issues/1282#issuecomment-7421698388);
[successful hosted job](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46357677586/job/141645479838).
Carrier 23414ac8a59673664c2f1a0036a93c210500b49e matched all seven EDIT-6 blobs from
cd687430fe098bfe5cc086dc7438030a825c1870. Linux amd64 Intel Xeon 6975P-C,
Eclipse Temurin JDK 17.0.21.1+2, Kotlin 2.4.10, Gradle 8.13; 512×384, 20 warmups,
200 samples per case, same benchmark body.

| Case | Median (ms) | p95 (ms) | Max (ms) | 30 ms p95 |
| --- | ---: | ---: | ---: | --- |
| straighten | 5.878267 | 6.145605 | 10.093213 | pass |
| straighten-dense | 9.937583 | 36.086013 | 60.65279 | miss |
| tone | 0.022677 | 0.034032 | 0.061951 | pass |

The dense miss is retained, not attributed to a particular cause without measurement.
The primitive-loop and confidence-selection repairs require a fresh hosted run on matching
repaired blobs before claiming the target is met. These measurements are not phone timings.

### Dense vertical grid confidence diagnosis (synthetic, not hosted acceptance)

A source-equivalent, independent numeric readout of the 512×384 spacing-16 vertical grid
tilted -5° showed 4,243 horizontal and 48,486 vertical gradient pixels. The selected
vertical family uses stride 7 and 6,927 sampled points. Its strongest accumulator vote
was correctly at -5° (score 345,459; best distant runner 155,587), giving concentration
0.075309 and angular dominance 0.549622. The former rule rejected the correct angle
because it required concentration >=0.08 even with a strongly dominant winner. A
second vertical grid at +4° similarly had concentration 0.071263, dominance 0.518069.

The repair weights concentration by the dominance of the winning angle, while retaining
the 0.08 combined confidence target and the 0.015 minimum dominance safeguard. On the
source-equivalent probes, revised confidence is about 0.1167 (-5° vertical) and 0.1082
(+4° vertical); deterministic pseudo-random texture has concentration 0.043287,
dominance 0.008837 and revised confidence about 0.00154, so remains rejected.
The dense horizontal and vertical angle assertions and random/flat rejection tests
remain in place. These independently computed diagnostics do not verify Kotlin execution
or a successful benchmark. Only new exact-head hosted JVM CI followed by the disposable
matched-source carrier can establish acceptance.

### Hosted repaired-algorithm acceptance (2026-12-10; source matched)

[Accepted source-matched evidence](https://github.com/LPStruiksma/atlas-gallery/issues/1466#issuecomment-7608456063) and
[complete successful Android JVM job log](https://github.com/LPStruiksma/atlas-gallery/actions/runs/48302950127/job/148299791358).
The **disposable carrier** [#1467](https://github.com/LPStruiksma/atlas-gallery/pull/1467), at
`8d93acd8c7f64fffde3d3594488bc8141963bbe0`, used the same seven EDIT-6 source,
test and documentation blobs as implementation head `de736610c14fb6f57295d98235d5d7ca1ec7d7fe`;
its only carrier-specific addition enabled Gradle benchmark stdout capture. The carrier was **closed
unmerged**. This run validates the unchanged repaired implementation, not a future modified
algorithm or the latest `main` integration.

Host: Linux amd64, AMD EPYC 9V45 96-Core Processor, Eclipse Temurin JDK 17.0.21.1+2,
Gradle 8.13; Kotlin compiler/plugin version 2.4.10 is recorded in this project's build context
(the hosted job does not independently print its version). The existing
`AutoBenchmarkTest.benchmarkAt512PixelLongEdge` uses 512×384 synthetic normal/dense images and
neutral histograms, 20 warm-up iterations and 200 `System.nanoTime` samples per case.
`:app:testDebugUnitTest` completed and the job ended `BUILD SUCCESSFUL in 5m 53s`.

| Case | Median (ms) | p95 (ms) | Max (ms) | 30 ms p95 |
| --- | ---: | ---: | ---: | --- |
| straighten | 2.269742 | 2.461732 | 3.600169 | pass |
| straighten-dense | 3.733209 | 4.773588 | 7.193788 | pass |
| tone | 0.023896 | 0.034552 | 0.060601 | pass |

All three measured p95 values meet the 30 ms JVM target; the prior dense baseline miss above
remains for provenance. This is **hosted synthetic JVM evidence only**; not an emulator, device,
Samsung S24+ or UI-parity measurement. A new EDIT-6 code change requires new matched-source
benchmark evidence; a main merge with these seven blobs unchanged does not change this measured
algorithm, but still requires new exact-head CI.

### Full-range search on the local JVM

Linux x86_64, Intel Xeon (Skylake), OpenJDK 17.0.2, Kotlin 1.9.23, JUnit 4.13.
The local run used the same `AutoBenchmarkTest` directly with JUnitCore, 512×384 inputs,
20 warmups and 200 samples per case. Tone timing starts with the histogram already built.
During concurrent repository tests, the initial half-degree scan took 32.825 ms at p95
on dense stripes. The final coarse search with quarter-degree refinement met the 30 ms p95
target both during the repository tests and in a separate benchmark-only run.

| Case | Median (ms) | p95 (ms) | Max (ms) |
| --- | ---: | ---: | ---: |
| straighten (concurrent) | 8.022 | 13.740 | 23.226 |
| straighten-dense (concurrent) | 9.099 | 17.221 | 26.326 |
| tone (concurrent) | 0.087 | 0.224 | 3.724 |
| straighten (isolated) | 7.538 | 8.526 | 9.561 |
| straighten-dense (isolated) | 8.788 | 11.541 | 17.082 |
| tone (isolated) | 0.030 | 0.203 | 1.593 |

A local sweep of the 320×240 synthetic grid at 0.5° increments from −44.5° to +44.5°
in both orientations recovered all 358 corrections within 0.5°. Hosted CI and device
measurements for this revision remain separate checks.

## Parity

The [EDIT-0 ledger](PARITY.md) marks Transform/Auto-straighten and Tone/Auto adjust as planned for M2/M3, with Samsung S24+ specifics still needing device observation. This algorithm unit proves neither Samsung UI parity nor render/export integration.
