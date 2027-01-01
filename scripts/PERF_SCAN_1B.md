# PERF-SCAN-1B: standalone 270k MediaStore benchmark

This is **not** a synthetic in-memory list benchmark. 270,000 invented 1x1
pictures are unpacked onto the media volume of an isolated API 35 emulator and
scanned by its own MediaProvider. The opt-in instrumentation test then times the
three ways the app reads the whole library: `GalleryRepository.load()`,
`load(previous = shown rows)` and the cold-start check `loadSinceCheckpoint`.

On a branch, the merge base with `main` is built with the same harness and
measured on the same emulator over the same rows, in baseline, candidate,
candidate, baseline order. A digest over every field of every record in list
order proves that both builds list the same photos in the same order. On `main`
itself there is one build and three rounds.

The library is not inserted through MediaStore: at about 34 ms per row that alone
would take longer than the job may run.

## Isolation and prerequisites

The script `scripts/run_perf_scan_1b_emulator.sh` refuses non-GitHub hosts,
non-emulators, multiple devices, and non-API35 images. It must run on a **fresh,
disposable** emulator, not a local device or a runner containing personal media.
Seeded entries use the dedicated `Pictures/ATLAS-PerfScan1B/` folder. No app
permissions or MediaStore visibility filters are modified. Unpacking needs the
emulator image's root shell (`adb root`), which the default AOSP image has. The
emulator is destroyed after the job; the cleanup test deliberately never
mass-deletes media.

The runner requires Java 17, Android SDK 35, Gradle 8.13, KVM, and the same
emulator setup as the existing `.github/workflows/perf-a1-scale.yml`. On an
isolated emulator job, check out an **exact full candidate commit SHA**, capture
the checked-out SHA and the workflow run URL, and run:

```bash
bash scripts/run_perf_scan_1b_emulator.sh
```

The script generates `ui-evidence/perf-scan-1b/` with the full Gradle build
log, install output, instrumentation phase logs, raw `ATLAS_SCAN` and
`ATLAS_SCAN1B` logcat output, crash buffer, and run identity. Upload the entire
directory as an artifact with `if: always()`; retain stdout/exit status.
A full volume or a failed scan must fail with its raw output (`seed.txt`) rather
than quietly reduce the required 270k rows.

## Interpreting results

`summary.txt` holds the medians per build and the row comparison. Every round logs
`event=measure` with `full_ms`, `previous_media_ms` and `resume_ms` (the check from a
checkpoint after one write), since #2575 also `same_ms` (nothing written since), and
`ATLAS_SCAN event=scan_profile` splits a full scan: `query_ms` is the time the scan
waited for the provider, `provider_ms` the provider's own time (pages are fetched
while the previous one is processed), `cursor_processing_ms` the time spent turning
rows into records, each again with a `video_` prefix for the videos.

Compare builds on the three `event=measure` times only. Before #1547 the provider ran
its sorted query again while the rows were read, so that build's
`cursor_processing_ms` also holds provider time.

## Running it

Dispatch `perf-scan-1b.yml` on ref `main` with `candidate_sha=<full commit SHA>`, or
comment `/run perf-scan-1b.yml candidate_sha=<full commit SHA>` as the owner. Hosted
emulator numbers compare builds with each other; they are not phone numbers. The
phone number is `library_read` in the in-app speed test.

Units: https://github.com/LPStruiksma/atlas-gallery/issues/1557 (harness), https://github.com/LPStruiksma/atlas-gallery/issues/1547 (the speedup)
