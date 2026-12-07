# PERF-6: 250k synthetic Android heap acceptance

Unit: [#127](https://github.com/LPStruiksma/atlas-gallery/issues/127) · Goal: [#119](https://github.com/LPStruiksma/atlas-gallery/issues/119), A8.

## Scope and target

`GalleryInventoryHeapStressTest.synthetic250kRetainedStagesAndSampledHighWater` constructs 250,000 deterministic MediaStore-shaped `MediaRecord` values, then keeps the catalogue, sorted list, two timeline density plans, album summaries, and a lazy People view/directory reachable simultaneously. It checks catalogue size, index resolution, album count and directory population.

The test samples `Runtime.totalMemory() - Runtime.freeMemory()` on a 2 ms background loop while the model is built. It records each retained stage, baseline, maximum observed used heap, `Runtime.maxMemory()`, the observed high-water fraction and final retained bytes per item. It asserts **sampled peak / maxMemory < 0.60**. This is a *sampled* high-water mark, not an exact allocation peak: short-lived allocations can fall between samples. GC and emulator heap configuration affect the number.

The `ATLAS_SCALE: PERF-6-250k` log line is the evidence surface. The exact-head Review run should preserve the line together with the PR head SHA, emulator image/API/heap configuration and CI URL. If the existing emulator runner does not collect this test, register it in the runner before treating the result as acceptance.

## Evidence status

- JVM retained-holder baseline: [PERF_6_HEAP.md](PERF_6_HEAP.md), including the existing `GalleryInventoryMemoryTest` bytes/item and People projection coverage.
- Android 250k combined model: **measured on head `9faa52d25e1a8a32c7f90c48852273e2f6be872d`** via [hosted emulator run 47027215416, shard 0](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47027215416/job/143983995842), API 35 `sdk_phone64_x86_64`. Raw logcat: `ATLAS_SCALE: PERF-6-250k rows=250000 max_heap_mib=576 baseline_mib=10 sampled_peak_mib=99 sampled_peak_fraction=0.1725 retained_bytes_per_item=256.5 sample_interval_ms=2 catalogue_mib=48 sorted_mib=57 timeline_medium_mib=69 timeline_two_densities_mib=80 albums_mib=69 people_directory_mib=71`. **Synthetic model assertion passed**; aggregate emulator run is **red** because shard 1 failed four unrelated UI tests ([full shard 1 log](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47027215416/job/143983995692)): two Design6 first-frame blank captures (#1371), two Viewer landscape cutout assertions (#1354). See [known-flake register](https://github.com/LPStruiksma/autodev/blob/main/docs/agents/known-flakes.json). This measurement is not a full-suite or merge acceptance verdict; a fresh exact-head CI/Review disposition is still required.
- Owner-device / real MediaStore / bitmap decode / cursor / live permission behavior: **not measured**.

This model-only test cannot establish that a full real-device scan stays below 60% of the heap limit. It is a repeatable synthetic regression gate, not a substitute for PERF-0's real pipeline measurement. No `largeHeap` flag, feature removal, real media or private data is involved.
