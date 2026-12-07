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

### Corrected retained-area protocol — awaiting measured CI matrix

The independent review at [PR #1474](https://github.com/LPStruiksma/atlas-gallery/pull/1474#issuecomment-7467924776) identified that the earlier implementation multiplied both image side lengths by the nominal area fraction. Consequently the earlier reported 75%/42%/20% conditions actually kept approximately 56.25%/17.64%/4% area before rounding (at 288 px, old integer sides yielded 56.25%/17.36%/3.92%). The 20%-labelled 57-pixel edge crop was below ORB's 63-pixel keypoint footprint, so its zero retrievals cannot be cited as a measurement for a genuine 20%-area crop.

The corrected implementation computes each crop side as `round(side * sqrt(retained_area_fraction))`; 288-pixel square inputs retain approximately 75%, 42% and 20% area (249, 187 and 129 pixels per side, respectively). Focused assertions exercise these crop areas and both 20%-area corners. The study's two procedural “families” are different seeded texture groups, not demonstrably different image generator families. Per-bucket `derived_completed` and `negative_completed` now distinguish denominators.

**The earlier 42/64 retrieved, 22/64 missed, 34/5/3 verifier totals, per-condition table and stage latency measurements are superseded and must not be used for a feasibility decision.** They were measured with incorrect crop geometry on [head 1755495](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47720215185), not with this correction. No replacement measurements, exact-head green CI, or pinned-public cohort results are asserted here. To generate replacement evidence, run the focused unittest in hosted CI and retain the complete `DNA_L1_ACTUAL_SQLITE_OPENCV_MATRIX=` JSON, its `environment.code_revision.sha`, job URL, condition counts, index bytes and stage timings; only then replace this pending section with observed results. The separate-frame and unrelated-scene findings from that earlier run likewise remain historical rather than current-head evidence.

## Interpretation and follow-up

Strong review offers on separately simulated frames are an explicit risk, not proof of shared exposure. Retrieval and geometric verification may both fail on small cropped/tonally modified images; no target recall or false-positive gate is invented. This study has no physical independent-shutter negatives, representative 150k-photo corpus, real S24+ latency/thermal/memory profile, field provenance or production calibration. The previous synthetic results are invalidated by the corrected area protocol, and independent-shutter and device evidence are still absent; this supports **no-go for automatic lineage inference or a release claim**; keep this study review-only and follow up on physical shutter negatives and a device evaluation. Goal #102 owns the separate licensed-shutter and device feasibility follow-up; this PR can be reverted without affecting product data.
