# PERF-SCAN-1B: standalone 270k MediaStore benchmark

This is **not** a synthetic in-memory list benchmark. The opt-in Android
instrumentation test writes 270,000 invented 1x1 PNG files into an isolated
API 35 emulator's real MediaStore provider, then calls the production
`GalleryRepository.load()` for three full scans and three
`load(previous = media)` scans. The seed cost is kept outside the timed scans.

## Isolation and prerequisites

The script `scripts/run_perf_scan_1b_emulator.sh` refuses non-GitHub hosts,
non-emulators, multiple devices, and non-API35 images. It must run on a **fresh,
disposable** emulator, not a local device or a runner containing personal media.
Seeded entries use the dedicated `Pictures/ATLAS-PerfScan1B/` folder. No app
permissions or MediaStore visibility filters are modified. The emulator is
destroyed after the job; the cleanup test deliberately never mass-deletes media.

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
Seed insertion may be expensive or hit emulator storage limits, and must fail
with a raw diagnostic rather than quietly reducing the required 270k rows.

## Interpreting results

The measured full scan includes actual provider query and row decoding. The
instrumentation result `event=measure` logs `full_ms`,
`previous_media_ms`, total visible fixture rows and reused record count.
On the existing #1551 carrier head, `ATLAS_SCAN event=scan_profile` separately
reports provider `query_ms`, aggregate `cursor_processing_ms`, other elapsed
time and full scan time. **It does not yet separate cursor traversal from
`MediaRecord` construction**, so it cannot identify that dominant subphase.
Capture each of the three rounds in raw logs; do not infer missing phase
timings. For fair before/after, run the *same* harness and API/emulator profile
on the baseline and optimized exact SHAs, with independent fresh emulators and
all 270k rows confirmed before sampling.

## Workflow boundary

No new workflow or workflow permission changes are included here. The existing
`perf-a1-scale.yml` has the appropriate trusted-main exact-SHA workflow_dispatch
pattern but its 150k cached-frame job **does not run this benchmark**.
A small *separate* workflow-authority change will be needed to expose this
harness through a trusted-main dispatch and unconditional raw artifact upload,
subject to the project's protected/authority approval. Until that is merged
and the actual Android run succeeds, this PR is **implementation scaffolding,
not an accepted 270k performance result**.

Carrier: https://github.com/LPStruiksma/atlas-gallery/pull/1551
Unit: https://github.com/LPStruiksma/atlas-gallery/issues/1557
