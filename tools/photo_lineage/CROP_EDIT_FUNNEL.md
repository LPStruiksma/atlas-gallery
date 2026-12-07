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

### Observed synthetic matrix on implementation head `1755495813e72deaf2d811bcc0757a24bc337f36`

Evidence: [ATLAS Photo DNA synthetic safety workflow run 47720215185](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47720215185), job `synthetic-lineage`, stdout line `DNA_L1_ACTUAL_SQLITE_OPENCV_MATRIX=`. The exact checked-out git revision was verified in the printed JSON. **389 tests passed**, and the existing synthetic precision/recall `ci_gate` step passed. This is correlated synthetic evidence, not release validation.

- Protocol: ORB, 2 procedural families × 2 scenes, 4 distinct-seed shared-logo distractors, 288×288 source frames, top_k=20, posting budget 50,000, document budget 1,000. Temporary SQLite index 102,400 bytes.
- Constructed derivations: 64/64 completed; rank@1=42/64, rank@5=42/64, rank@20=42/64. **22/64 retrieval misses**. Among the 42 retrieved true originals, geometric verification was **34 candidate, 5 review, 3 unknown/abstain**. No budget/invalid/incomplete aborts occurred in this normal matrix; separately focused tests force these paths and retain original diagnostics.
- Same-scene separately *simulated* time steps: 4/4 completed; **4/4 had a strong candidate review offer**, total four candidate offers (and one additional unknown candidate comparison). These are not real independent camera shutters.
- Shared-logo unrelated-scene queries: 4/4 completed, **zero candidate/review offers** in this selected cohort; no population false-positive claim.
- Stage totals measured in that CI runner: indexing 78.097 ms, SQLite shortlist 379.809 ms, geometry 856.377 ms, total execution 1,703.925 ms. Environment: Python 3.12.16, OpenCV 4.14.0, NumPy 2.5.5, Pillow 12.3.0, Linux 7.0.0-1020-azure x86_64. Not Android/device latency.
- The optional public cohort was **not requested** in this measured run. No pinned-public result or unavailable-asset claim is inferred from this run; the dedicated missing-asset regression is a simulated failure-path test.

Per-condition derived retrieval, each with denominator 4 completed queries (all observed retrieved hits were rank 1, so rank@1=@5=@20 here):

| Condition | Rank@1/5/20 | Retrieval misses | Geometry unknown on retrieved original |
| --- | ---: | ---: | ---: |
| 20% NW crop | 0/4 | 4 | 0 |
| 20% NW compound | 0/4 | 4 | 0 |
| 20% SE crop | 0/4 | 4 | 0 |
| 20% SE compound | 0/4 | 4 | 0 |
| 42% NW crop | 4/4 | 0 | 1 |
| 42% NW compound | 2/4 | 2 | 1 |
| 42% SE crop | 3/4 | 1 | 1 |
| 42% SE compound | 1/4 | 3 | 0 |
| 75% NW crop / compound | 4/4 each | 0 each | 0 each |
| 75% SE crop / compound | 4/4 each | 0 each | 0 each |
| Resize / rotate / tone / JPEG controls | 4/4 each | 0 each | 0 each |

The CI log retains the complete per-source, per-scene, per-condition JSON, including negative-class counts, exact environment and stage timing. Subsequent documentation-only commits do not constitute new experiment observations; require green CI on the final PR head before independent Review.

## Interpretation and follow-up

Strong review offers on separately simulated frames are an explicit risk, not proof of shared exposure. Retrieval and geometric verification may both fail on small cropped/tonally modified images; no target recall or false-positive gate is invented. This study has no physical independent-shutter negatives, representative 150k-photo corpus, real S24+ latency/thermal/memory profile, field provenance or production calibration. The observed 22/64 synthetic retrieval misses and 4/4 separate-frame strong review offers support **no-go for automatic lineage inference or a release claim**; keep this study review-only and follow up on physical shutter negatives and a device evaluation. Goal #102 owns the separate licensed-shutter and device feasibility follow-up; this PR can be reverted without affecting product data.
