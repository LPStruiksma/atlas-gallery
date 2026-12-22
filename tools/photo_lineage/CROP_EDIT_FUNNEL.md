# DNA-L1 — crop/edit retrieval-to-verification funnel

Unit [#1470](https://github.com/LPStruiksma/atlas-gallery/issues/1470), goal [#102](https://github.com/LPStruiksma/atlas-gallery/issues/102). **Research-only.** No production code, existing fingerprint/index format, matcher threshold, gallery contents, or release decision is changed. All candidate and review outcomes require a human; none authorizes grouping, source-exposure equivalence, keeper selection or deletion.

## Protocol

Run the unchanged real `retrieval.index_folder` / `retrieval.shortlist` SQLite postings index and `matcher.compare_arrays` OpenCV geometric verifier on a new temporary directory. Generated source files remain unchanged and disappear with the disposable directory. No owner photos are opened. The benchmark predeclares 16 conditions: independent resize, rotation, gamma-tone and JPEG controls; 75%, 42% and 20% retained-area crops anchored to both northwest and southeast edges; and the same six crops compounded with resize, 27-degree rotation, gamma and JPEG re-encoding. The 20% crops are intentionally difficult edge cases, not a quality target.

For each family and scene, generate a procedurally textured background with a shared `ATLAS` logo. Index its frame-0 rendering; use frame-0 edits as **constructed derivations**, and independently render frame 1 of the same simulated backdrop as a **different simulated time step**. Generate a distinct-seed shared-logo image as a visually confusable **unrelated scene**. Optional `--public` loads *only* the five pre-existing CC0/public-domain SHA-pinned bundled scikit-image samples through `public_domain_smoke`; all pins and licenses are reported. Missing/mismatched optional assets are explicitly unavailable, not substituted, downloaded or silently counted as public evidence. The optional public loader retains a center square and resizes it for the same 256–360px crop protocol without changing the SHA-pinned originals. Public sources have no genuine same-scene negative cohort.

The shortlist searches up to rank 20 with explicit posting/doc budgets; a retrieval miss is a **completed derived query** whose true source is absent from the returned top 20. Geometry is evaluated for the true derived-source pair only when it was retrieved: `unknown` then counts as verifier abstention, separately from retrieval misses. Other retrieved sources in the negative classes are all geometrically checked, with counts of candidate/review/unknown and human-review offers. Per-condition, per-source, per-scene, per-cohort and truth-class tables carry attempted/completed denominators and rank@1/5/20 numerators. A budget exception is not an empty shortlist. Invalid results and incomplete index builds are separately counted, with original exception message, arguments and traceback retained in the report. Stage latencies, SQLite index bytes, exact git revision (or an explicit diagnostic if unavailable), Python/OS/OpenCV/NumPy/Pillow provenance and source-license pins accompany the outcome. Counts are correlated by scene, not population estimates.

## Reproduction and evidence

Run from the repository root in an environment with `tools/photo_lineage/requirements.txt` installed:

```bash
python -m unittest tools.photo_lineage.tests.test_crop_edit_funnel -v
python -m unittest discover -s tools/photo_lineage/tests -v
python -m tools.photo_lineage.ci_gate
python -m tools.photo_lineage.crop_edit_funnel --scenes 2 --families 2 --distractors 4 --size 288 --algorithm orb
python -m tools.photo_lineage.crop_edit_funnel --scenes 2 --families 2 --distractors 4 --size 288 --algorithm orb --public
```

The focused real SQLite/OpenCV test prints `DNA_L1_ACTUAL_SQLITE_OPENCV_MATRIX=` followed by JSON with exact runtime and per-condition/source/scene results. A ChatGPT Dev seat authored the files but did **not** run local tests, Node or the standalone CLI commands. Instead, the hosted Photo DNA safety workflow executed `python -m unittest discover -s tools/photo_lineage/tests -v` (which runs the full 2-family/2-scene/4-distractor matrix via the focused test) and `python -m tools.photo_lineage.ci_gate`. The two standalone experiment CLI commands above are reproducible follow-ups, **not separately executed** in this Dev turn.

### Corrected retained-area protocol — measured synthetic CI matrix

The independent review at [PR #1474](https://github.com/LPStruiksma/atlas-gallery/pull/1474#issuecomment-7467924776) identified that the earlier implementation multiplied both image side lengths by the nominal area fraction, retaining approximately fraction² of the image area (at 288 px, old integer sides retained 56.25%/17.36%/3.92% instead of 75%/42%/20%). The old 57-pixel edge crop was below ORB's 63-pixel keypoint footprint, so its zero retrievals were not a valid test of a 20%-area crop.

The corrected implementation computes each side as `round(side * sqrt(retained_area_fraction))`; 288-pixel square inputs retain approximately 75%, 42% and 20% area (249, 187 and 129 pixels per side). Focused assertions exercise these crop areas and both 20%-area corners. Its two procedural “families” are different seeded texture groups, **not** independently validated image generator families. Bucket denominators distinguish completed constructed derivations from negative queries.

**Observed corrected run:** [hosted Photo DNA synthetic safety job](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47723820496/job/146317381914), which prints the **complete machine-readable** `DNA_L1_ACTUAL_SQLITE_OPENCV_MATRIX=` JSON (including all per-condition, per-source, per-scene, per-cohort and truth-class counters). Tested git revision: [`8a1afdf7a64cb491f5fe2a7375d972b056f0778b`](https://github.com/LPStruiksma/atlas-gallery/commit/8a1afdf7a64cb491f5fe2a7375d972b056f0778b); it is the **pre-documentation** corrected Python/test head. The benchmark code and tests were unchanged after that run; this documentation-only follow-up does not purport to be separately tested. Job ran `python -m unittest discover -s tools/photo_lineage/tests -v` (389 tests passed, including the real temp SQLite/OpenCV matrix) and `python -m tools.photo_lineage.ci_gate` (passed). No local Python or Node was executed by the ChatGPT seats. Exact-head status of the documentation follow-up must be checked independently.

**Parameters:** {"algorithm":"orb","distractors":4,"families":2,"max_distinct_documents":1000,"max_posting_visits":50000,"public_requested":false,"scenes":2,"size":288,"top_k":20}. All 72/72 synthetic queries completed: 64 constructed derivations and eight negative queries. Rank@1/5/20 was **49/64** at each cutoff (15/64 retrieval misses); the 49 retrieved true-source pairs yielded **46 candidate / 2 review / 1 unknown**, i.e. **one verifier abstention distinct from 15 retrieval misses**. All four separately simulated time-step queries gave a candidate review offer, demonstrating a provenance-confusion risk, not exposure equivalence; none of four unrelated shared-logo queries gave a review offer. The raw `negative_unknown` count of 1 in the time-step class is a verifier outcome among checked non-target pairs, not an additional query or a review offer. No failures or incomplete runs were reported.

**Runner environment:** Python 3.12.16; Linux-7.0.0-1020-azure-x86_64-with-glibc2.43; OpenCV 4.14.0, NumPy 2.5.5, Pillow 12.3.0. Disposable SQLite index: **102,400 bytes**. Measured summed stage elapsed times (ms): index **115.084**, shortlist **402.827**, verification **833.21**, end-to-end **1733.891**. These are hosted-run measurements of a tiny correlated synthetic cohort, not mobile performance estimates.

The condition/source/scene tables below are direct transcriptions of the logged counters. Missing verdict columns count as zero; rank@1/5/20 uses *derived-completed* as denominator, while negative offers use *negative-completed*. Retrieval misses are not verifier abstentions. See the [complete job log](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47723820496/job/146317381914) for the unrounded JSON record and revision provenance.

#### Per-condition

| Bucket | Completed | Rank@1/5/20 (derived) | Retrieval misses | Verifier candidate/review/unknown (derived) | Negative candidate/review/unknown | Negative queries with offer |
| --- | ---: | --- | ---: | --- | --- | ---: |
| `crop_20_northwest_compound` | 4/4 | 1/1/1 of 4 | 3 | 0/1/0 | — | — |
| `crop_20_northwest_crop` | 4/4 | 4/4/4 of 4 | 0 | 2/1/1 | — | — |
| `crop_20_southeast_compound` | 4/4 | 1/1/1 of 4 | 3 | 1/0/0 | — | — |
| `crop_20_southeast_crop` | 4/4 | 3/3/3 of 4 | 1 | 3/0/0 | — | — |
| `crop_42_northwest_compound` | 4/4 | 2/2/2 of 4 | 2 | 2/0/0 | — | — |
| `crop_42_northwest_crop` | 4/4 | 4/4/4 of 4 | 0 | 4/0/0 | — | — |
| `crop_42_southeast_compound` | 4/4 | 1/1/1 of 4 | 3 | 1/0/0 | — | — |
| `crop_42_southeast_crop` | 4/4 | 4/4/4 of 4 | 0 | 4/0/0 | — | — |
| `crop_75_northwest_compound` | 4/4 | 3/3/3 of 4 | 1 | 3/0/0 | — | — |
| `crop_75_northwest_crop` | 4/4 | 4/4/4 of 4 | 0 | 4/0/0 | — | — |
| `crop_75_southeast_compound` | 4/4 | 2/2/2 of 4 | 2 | 2/0/0 | — | — |
| `crop_75_southeast_crop` | 4/4 | 4/4/4 of 4 | 0 | 4/0/0 | — | — |
| `jpeg_only` | 4/4 | 4/4/4 of 4 | 0 | 4/0/0 | — | — |
| `resize_only` | 4/4 | 4/4/4 of 4 | 0 | 4/0/0 | — | — |
| `rotate_only` | 4/4 | 4/4/4 of 4 | 0 | 4/0/0 | — | — |
| `separate_time_step` | 4/4 | — | — | — | 4/0/1 | 4 |
| `tone_only` | 4/4 | 4/4/4 of 4 | 0 | 4/0/0 | — | — |
| `unrelated_shared_logo` | 4/4 | — | — | — | 0/0/0 | 0 |

#### Per-source

| Bucket | Completed | Rank@1/5/20 (derived) | Retrieval misses | Verifier candidate/review/unknown (derived) | Negative candidate/review/unknown | Negative queries with offer |
| --- | ---: | --- | ---: | --- | --- | ---: |
| `family_0_scene_0` | 18/18 | 15/15/15 of 16 | 1 | 15/0/0 | 1/0/0 | 1 |
| `family_0_scene_1` | 18/18 | 11/11/11 of 16 | 5 | 10/0/1 | 1/0/1 | 1 |
| `family_1_scene_0` | 18/18 | 11/11/11 of 16 | 5 | 11/0/0 | 1/0/0 | 1 |
| `family_1_scene_1` | 18/18 | 12/12/12 of 16 | 4 | 10/2/0 | 1/0/0 | 1 |

#### Per-scene

| Bucket | Completed | Rank@1/5/20 (derived) | Retrieval misses | Verifier candidate/review/unknown (derived) | Negative candidate/review/unknown | Negative queries with offer |
| --- | ---: | --- | ---: | --- | --- | ---: |
| `synthetic_0_0` | 18/18 | 15/15/15 of 16 | 1 | 15/0/0 | 1/0/0 | 1 |
| `synthetic_0_1` | 18/18 | 11/11/11 of 16 | 5 | 10/0/1 | 1/0/1 | 1 |
| `synthetic_1_0` | 18/18 | 11/11/11 of 16 | 5 | 11/0/0 | 1/0/0 | 1 |
| `synthetic_1_1` | 18/18 | 12/12/12 of 16 | 4 | 10/2/0 | 1/0/0 | 1 |

#### Per-truth-class

| Bucket | Completed | Rank@1/5/20 (derived) | Retrieval misses | Verifier candidate/review/unknown (derived) | Negative candidate/review/unknown | Negative queries with offer |
| --- | ---: | --- | ---: | --- | --- | ---: |
| `derived` | 64/64 | 49/49/49 of 64 | 15 | 46/2/1 | — | — |
| `separate_simulated_frame` | 4/4 | — | — | — | 4/0/1 | 4 |
| `unrelated_scene` | 4/4 | — | — | — | 0/0/0 | 0 |

#### Per-cohort

| Bucket | Completed | Rank@1/5/20 (derived) | Retrieval misses | Verifier candidate/review/unknown (derived) | Negative candidate/review/unknown | Negative queries with offer |
| --- | ---: | --- | ---: | --- | --- | ---: |
| `synthetic` | 72/72 | 49/49/49 of 64 | 15 | 46/2/1 | 4/0/1 | 4 |

**Superseded measurements:** the old **42/64 retrieved, 22/64 missed, 34/5/3 verifier totals** and their latencies came from incorrectly sized crops at [earlier run 47720215185](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47720215185) and **must not** be used for feasibility assessment. The optional SHA-pinned public cohort was **not run**; no public accuracy claim is made. Neither separate simulated time steps nor synthetic shared-logo distractors are physical independent-shutter examples.

## Interpretation and follow-up

Strong review offers on separately simulated frames are an explicit risk, not proof of shared exposure. Retrieval and geometric verification may both fail on small cropped/tonally modified images; no target recall or false-positive gate is invented. This study has no physical independent-shutter negatives, representative 150k-photo corpus, real S24+ latency/thermal/memory profile, field provenance or production calibration. The previous synthetic results are invalidated by the corrected area protocol, and independent-shutter and device evidence are still absent; this supports **no-go for automatic lineage inference or a release claim**; keep this study review-only and follow up on physical shutter negatives and a device evaluation. Goal #102 owns the separate licensed-shutter and device feasibility follow-up; this PR can be reverted without affecting product data.
