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

The focused real SQLite/OpenCV test prints `DNA_L1_ACTUAL_SQLITE_OPENCV_MATRIX=` followed by JSON with exact runtime and per-condition/source/scene results, so hosted exact-head CI can retain observed evidence. This draft update was authored by a ChatGPT Dev seat that **cannot run tests or Node commands**. Accordingly **no actual test/matrix results or CI success are claimed in this commit**. Inspect the exact-head CI job logs and the full expanded-matrix command output before accepting the unit; record actual values and limitations here in a subsequent Dev update. Syntax or simulated expectations are not a substitute for execution.

## Interpretation and follow-up

Strong review offers on separately simulated frames are an explicit risk, not proof of shared exposure. Retrieval and geometric verification may both fail on small cropped/tonally modified images; no target recall or false-positive gate is invented. This study has no physical independent-shutter negatives, representative 150k-photo corpus, real S24+ latency/thermal/memory profile, field provenance or production calibration. The recommended disposition before observed evidence is **no release or automatic lineage inference**. Goal #102 owns the separate licensed-shutter and device feasibility follow-up; this PR can be reverted without affecting product data.
