# NLS-5A: shared retrieval baseline and per-person clothing crops

Unit [#1310](https://github.com/LPStruiksma/atlas-gallery/issues/1310), parent [#1264](https://github.com/LPStruiksma/atlas-gallery/issues/1264), goal [#94](https://github.com/LPStruiksma/atlas-gallery/issues/94). Measured on a 4 vCPU, 15 GB cloud host (Python 3.13, ONNX Runtime 1.31.1), 2026-11-30. An independent rerun on a second host (below, #1367) reproduced every ranking and metric byte for byte (the shuffled-query control also depends on the seeded permutation, so it reproduces too).

**Verdict: drop the crop lever.** Neither pre-registered crop fusion improved P@10, nDCG@10 or hard-negative error on either language, every interval includes zero, and the cost is large. The baseline and NLS-2A scoring below are frozen for NLS-5B and the caption follow-up.

## What was frozen

| Pin | Value |
|---|---|
| Gallery A (NLS-0) | 4,824 CC BY 2.0 Open Images images, 33 EN/NL queries, [manifest](../../tools/visual_search_bench/data/nls0_manifest.csv), [judgments](../../tools/visual_search_bench/data/nls0_judgments.csv) (unchanged) |
| Gallery B (outfit slice) | 3,634 CC BY 2.0 validation/test images, 35 EN/colloquial-NL queries over garments, accessories and simple compositions, [queries](../../tools/visual_search_bench/nls5/crops/outfit_queries.json), [manifest](../../tools/visual_search_bench/nls5/crops/data/outfit_manifest.csv), [judgments](../../tools/visual_search_bench/nls5/crops/data/outfit_judgments.csv). Built by `build_outfit_slice.py` with NLS-0's pos / hard-negative rules (hard negative = exactly one constraint verified false). Three drafted queries were dropped for under 20 positives (listed in the queries file). Open Images has no colour attribute, so this slice has **no colour queries**. |
| Image tower | shipped SigLIP 2 B/16 int8, SHA-256 `74da3ac2…0f5336` (checked against the app asset) |
| Text tower | int8 export of the pinned checkpoint (`siglip2_b16_224.npz` SHA-256 `74abfd24…eaad4e`, Gemma tokenizer `6969e640…1d0ef6`, both match `models.json`); Apache-2.0 SigLIP 2 weights |
| Detectors | YuNet (MIT) and MediaPipe person + BlazePose (Apache-2.0), the shipped assets |
| Ordering | score descending, then ImageID ascending; NLS-2A output is the returned-list order (reranked top 100, tail untouched) |

All digests (queries, judgments, manifest, licensed gallery, image vectors, detections, tower files, library versions) are in the `pins` block of each results JSON. Frozen top-100 rankings per query, language and method: [`nls0_rankings.json`](results/nls5/baseline/nls0_rankings.json), [`outfit_rankings.json`](results/nls5/baseline/outfit_rankings.json). Later levers should use `tools/visual_search_bench/nls5/baseline/baseline.py` (slice loader, plain and NLS-2A scoring, `evaluate`, seeded `paired` bootstrap) instead of building another index.

## Baseline results (macro over queries)

Plain int8 cosine reproduces NLS-0 exactly (EN P@10 0.4848, NL 0.4273). NLS-2A is `nls5/baseline/nls2a.py`, a Python port of the Kotlin rerank and the [contract](NLS_2A_RERANK_CONTRACT.md) (population SD of the top-100 cosines, bounded count agreement, relative clipped negative cosine, missing counts neutral, untouched tail). It is **not** NLS-0's heuristic and does not reuse its numbers. All gallery images were detected, so a face and person count of 0 is an observed zero. Parsed cues are in each JSON (`nls2a_parsed`).

| Slice | Lang | Method | P@10 | R@50 | nDCG@10 | HN error |
|---|---|---|---|---|---|---|
| NLS-0 (33) | EN | plain cosine | 0.4848 | 0.5923 | 0.5185 | 0.2726 |
| | | NLS-2A | 0.5212 | 0.6001 | 0.5611 | 0.2744 |
| | NL | plain cosine | 0.4273 | 0.5018 | 0.4548 | 0.3184 |
| | | NLS-2A | 0.4394 | 0.5212 | 0.4585 | 0.3152 |
| Outfit (35) | EN | plain cosine | 0.7971 | 0.4259 | 0.7936 | 0.3344 |
| | | NLS-2A | 0.8171 | 0.4320 | 0.8272 | 0.3284 |
| | NL | plain cosine | 0.7200 | 0.3844 | 0.7223 | 0.3574 |
| | | NLS-2A | 0.7714 | 0.3994 | 0.7833 | 0.3501 |

Paired P@10 delta, NLS-2A minus plain, 95% bootstrap over queries (seed 5, 10,000 resamples):

| Slice | Lang | Delta | 95% interval | Improved / regressed / equal |
|---|---|---|---|---|
| NLS-0 | EN | +0.036 | [-0.003, +0.079] | 11 / 5 / 17 |
| NLS-0 | NL | +0.012 | [-0.024, +0.049] | 9 / 8 / 16 |
| Outfit | EN | +0.020 | [-0.006, +0.043] | 9 / 3 / 23 |
| Outfit | NL | +0.051 | [+0.029, +0.077] | 14 / 0 / 21 |

Read: NLS-2A's gain is small and mostly not distinguishable from noise except Outfit NL. Which cue drives the Outfit gain was not isolated in this run (the parsed cues per query are in `nls2a_parsed`); NLS-2A has no clothing term, so it is not clothing understanding. Hard-negative error moves by under 0.01 everywhere. Per-query, per-category and per-crux (`hn_err_by_kind`) numbers with denominators are in the JSONs. Chance P@10 is 0.108 on Outfit; the shuffled-query control scores 0.234 EN / 0.077 NL there (a random permutation can leave a query on or near its own vector, so treat the control as a sanity floor, not an exact chance estimate).

Language/kind breakdown caveat: on Outfit nearly every hard negative differs by a verified garment or person label (one crux kind), so the by-kind split is thin; the "count" kind comes from queries that name a person constraint.

## Crop lever (outfit slice only)

Pre-registered before any number was seen, no weights tuned on judgments: for each image, the up to 2 largest detected bodies (MediaPipe boxes, YuNet faces expanded to an upper body, as NLS-0) are embedded with the same image tower and compared with the same query vector. They re-order only the plain top 100 (same pool as baseline and NLS-2A; tail untouched, nothing filtered). `crop_max` = max(full, best crop); `crop_mean` = mean(full, best crop) where a crop exists.

| Lang | Method | P@10 | Delta vs plain | 95% interval | Improved / regressed | R@50 delta | HN error delta |
|---|---|---|---|---|---|---|---|
| EN | crop_max | 0.7771 | -0.020 | [-0.051, +0.009] | 3 / 8 | +0.004 | -0.001 |
| EN | crop_mean | 0.7943 | -0.003 | [-0.023, +0.017] | 4 / 6 | -0.002 | -0.001 |
| NL | crop_max | 0.7000 | -0.020 | [-0.066, +0.023] | 9 / 13 | +0.006 | -0.001 |
| NL | crop_mean | 0.7143 | -0.006 | [-0.034, +0.023] | 6 / 9 | +0.003 | 0.000 |

Candidate recall ceiling and coverage over the 3,650 judged positives: 39.1% (EN) and 34.7% (NL) are in the top-100 pool, so any re-order of the pool can reach at most that share; 92.1% of positives have at least one crop (82.9% of hard-negative judgments also have one, so coverage does not discriminate). Crops add no measurable signal over the full image here; why was not isolated. No category suppression was applied.

Cost, for a lever with no measured gain: 1.51 crops per image measured (5,484 crops on 3,634 images), 0.053 s per crop on this host. **Estimate, not a device measurement:** at 60-150 ms per crop on the S24+ (VS-S0 range) and 150k images, about 226k extra embeddings, 3.8-9.4 extra indexing hours and 174 MB extra int8 index.

## Decision

- Crop lever: **drop**. Do not build crop indexing.
- NLS-2A: keep as built; this study neither confirms a large gain nor shows harm. Colour, colloquial attribute and multi-garment queries remain **unmeasured** here because no licensed colour labels exist.
- NLS-5B and the caption follow-up should start from the frozen rankings above. No claim is made about captions or query-reader gains.

## Limitations

Dutch queries are Dev-written (native check welcome); Open Images annotations are incomplete, so judged lists are condensed lists (unjudged images neither help nor hurt); the host is a cloud VM, not the phone; the NLS-0 detection step is deterministic but was run once.

## Independent rerun (NLS-5A-R, #1367)

Host: Claude cloud container (not the Codex "autodev-all" host that produced #1352), 4 vCPU, 15 GB RAM, Python 3.13.18, 2026-12-09. Main at `e396f0ac`. Cache started empty: images fetched from the pinned Open Images metadata (fetch repeated until 0 skips), then image vectors, detections and crop vectors computed on this host. The container restarts long jobs, so the pipeline ran in several foreground passes that reuse the same cache; the last pass ran end to end from cache (`rc=0`, 8 min 53 s).

```bash
VS_CACHE=/tmp/nls5-cache bash tools/visual_search_bench/nls5/baseline/run_nls5a.sh
```

| File under `results/nls5/` | Committed SHA-256 | Rerun |
|---|---|---|
| `baseline/nls0_rankings.json` | `1dd3676a…` | **match** |
| `baseline/outfit_rankings.json` | `430661fa…` | **match** |
| `crops/outfit_crops_plain_top100.json` | `0b710d21…` | **match** |
| `baseline/nls0.json` | `ec99ebd7…` | differs in one timing line only (`image_embedding_seconds_incl_cache`) |
| `baseline/outfit.json` | `e96f5ed9…` | differs in one timing line only (`image_embedding_seconds_incl_cache`) |
| `crops/outfit_crops.json` | `cd4b7fd9…` | differs in one timing line only (`host_seconds_per_crop`) |

Every ranking, metric, interval and `pins` digest (including the image-vector and detection digests computed independently here) is byte-identical; only the three wall-clock fields above differ, which the unit allows. The baseline stands for NLS-5B #1311.

## Reproduce

```bash
tools/visual_search_bench/nls5/baseline/run_nls5a.sh   # about 90 minutes cold, ~12 GB cache
python3 -m unittest discover -s tools/visual_search_bench/nls5/baseline -p 'test_*.py'
```

Commands per stage are in the script. Results: `docs/visual-search/results/nls5/{baseline,crops}/`. Nothing here ships in the APK or runs in CI beyond the offline unit tests; no personal photos, identities, raw images or model bytes are committed.
