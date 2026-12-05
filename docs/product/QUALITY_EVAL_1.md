# QUALITY-EVAL-1 — full Kotlin host-JVM cost

Unit: [#937](https://github.com/LPStruiksma/atlas-gallery/issues/937) · Feasibility: [QUALITY-0](QUALITY_0.md) · Human preference: [#1089](https://github.com/LPStruiksma/atlas-gallery/issues/1089)

**Status: MEASURED on a GitHub-hosted JVM; final PR-head verification is separate.** The host benchmark is not a phone benchmark or calibration of keeper thresholds.

## Method

The JUnit test `PhotoQualitySignalsBenchmarkTest.benchmarkPredecodedArgb` calls the actual merged `PhotoQualitySignals.analyseArgb8888` with preallocated contiguous ARGB8888 arrays of 512×384, 1024×768 and 2048×1536 pixels. Each size uses a fixed-seed 32-bit LCG generating RGB values and occasional transparent pixels. No external images, user data or Android APIs are used. The production implementation samples at most 256 pixels on the longest edge, so these sizes all produce 256×192 sampled grids; larger input dimensions are not evidence of proportional arithmetic work.

An untimed reference call and 20 warmups per size precede 50 individually timed calls, measured with `System.nanoTime()`. Input generation, image decode, I/O, face detection, scheduling and result assertions are outside the timed interval. The test consumes each result and verifies deterministic equality, sample dimensions, valid sample counts and finite/bounded blur and exposure observations. Both observations are expected for these dense synthetic fixtures. Timing and allocation values never affect pass/fail.

Each size emits one `QUALITY_EVAL_1` line followed by a JSON object with environment, OS and JVM details, dimensions, warmup/sample counts, p50 and p95 in milliseconds (nearest rank of 50 sorted observations, ranks 25 and 48), and mean allocated bytes per measured call. Allocation uses the current worker thread's JVM allocation counter (the `com.sun.management.ThreadMXBean` extension) resolved by reflection at runtime to avoid Android compile-classpath dependencies, only if supported and enabled; missing or invalid readings produce the string `NOT MEASURED` rather than zero. The measured allocation delta includes incidental measurement overhead (including reflective counter reads), not retained or peak memory, and excludes the preallocated input array and correctness assertions. GC/JIT, runner contention and the single synthetic fixture per size limit generalization; the ordered sizes share one JVM process.

## Host CI results

Run with `gradle :app:testDebugUnitTest` (the existing `build-apk.yml` Gradle step), or for local inspection:

```sh
gradle :app:testDebugUnitTest --tests 'nl.atlas.gallery.featurecuration.quality.PhotoQualitySignalsBenchmarkTest' --info --no-daemon
```

| ARGB input | Warmups | Samples | p50 ms | p95 ms | Mean allocated bytes/call |
|---|---:|---:|---|---|---|
| 512×384 | 20 | 50 | 4.759181 | 4.939965 | 394584.0 |
| 1024×768 | 20 | 50 | 4.764536 | 4.812049 | 394584.0 |
| 2048×1536 | 20 | 50 | 4.781753 | 4.921071 | 394584.0 |

Measured 2026-11-29 on the disposable evidence-only [PR #1104](https://github.com/LPStruiksma/atlas-gallery/pull/1104), exact head `47bf979c3ab685c1cfe93ea258584b9a06a0f0a0`: [successful run 46322811261](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46322811261), [raw build log](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46322811261/job/141534645938), [measurement receipt](https://github.com/LPStruiksma/atlas-gallery/pull/1104#issuecomment-7269183649). The build executed `:app:testDebugUnitTest` on ubuntu-24.04, Temurin JDK 17; actual runtime OpenJDK 64-Bit Server VM 17.0.21.1, Linux 7.0.0-1018-aws, amd64.

The measurement candidate and this benchmark branch have identical benchmark test blob `42a5c344155811292420b7db9b4a97d09a27b59f` and scorer blob `f22a20259e0f9ff1fa1f770b89915ebbc6627315`; the scorer also matches integrated main `b3b99b261afefa32edd85999d806a30f6ea79818`. The disposable candidate used a narrowly scoped Gradle stdout listener (helper blob `257543ff96c67a5c8c1e78f37b449948f2295498` versus original `7578aefe90a3bb8792b0b66f4caf83d86c3ad4f3`) to expose only this test's prefixed lines; the listener is not included in this PR. No claim is made that the figures were measured at this report's final head or on a phone. Final-head required CI and independent Review remain separate acceptance checks. The existing test also prints to stdout and attempts to append the same lines to the step summary when available.

Raw records (verbatim):

```text
QUALITY_EVAL_1 {"environment":"host-JVM","os":"Linux","os_version":"7.0.0-1018-aws","arch":"amd64","jvm":"OpenJDK 64-Bit Server VM","java_version":"17.0.21.1","width":512,"height":384,"warmups":20,"samples":50,"p50_ms":4.759181,"p95_ms":4.939965,"mean_allocated_bytes_per_call":394584.0}
QUALITY_EVAL_1 {"environment":"host-JVM","os":"Linux","os_version":"7.0.0-1018-aws","arch":"amd64","jvm":"OpenJDK 64-Bit Server VM","java_version":"17.0.21.1","width":1024,"height":768,"warmups":20,"samples":50,"p50_ms":4.764536,"p95_ms":4.812049,"mean_allocated_bytes_per_call":394584.0}
QUALITY_EVAL_1 {"environment":"host-JVM","os":"Linux","os_version":"7.0.0-1018-aws","arch":"amd64","jvm":"OpenJDK 64-Bit Server VM","java_version":"17.0.21.1","width":2048,"height":1536,"warmups":20,"samples":50,"p50_ms":4.781753,"p95_ms":4.921071,"mean_allocated_bytes_per_call":394584.0}
```

## Boundaries

- S24+ elapsed time, memory and energy: **NOT MEASURED**.
- Human-preference agreement: **NOT MEASURED** here; independent licensed-pair protocol and evaluation owned by [#1089](https://github.com/LPStruiksma/atlas-gallery/issues/1089).
- No production scanner, UI, signal thresholds, deletion, hiding, or keeper policy changes.
