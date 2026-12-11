# DNA-L2 — rights-gated, independently captured shutter negatives

Unit [#1540](https://github.com/LPStruiksma/atlas-gallery/issues/1540), goal [#102](https://github.com/LPStruiksma/atlas-gallery/issues/102). Research only. The runner is additive and uses the existing SQLite inverted-word index, shortlist and OpenCV geometric verifier unchanged. No production grouping, duplicate threshold, keeper or delete decision is permitted. The separate Android S24+ experiment is **not** authorized by this unit.

## Evidence boundary

**Physical cohort status in this PR: NOT EXECUTED / UNAVAILABLE.** No licensed per-file NIND images were retrieved or admitted by this Dev seat. There are **zero confirmed independent-shutter examples measured by this PR**; do not copy L1 synthetic metrics into physical denominators. Synthetic fixture regression tests cover code paths, not physical accuracy. Do not assign rank, verifier rate, capacity, calibration or runtime conclusions to physical images before a genuine licensed run.

The [public validation plan](PUBLIC_VALIDATION_PLAN.md) recommends NIND; the Commons collection is **not** blanket permission. Before staging each image, visit the **individual Wikimedia file page**, capture its exact per-file license, credited author and license URL, review subject/privacy suitability, and collect independent exposure evidence from the source metadata/publication. Cross-file scene grouping and capture/ISO sequence identity require an independent source record. A similar filename, timestamp or matching scene cannot establish that two images are distinct shutters. Prefer a small non-personal, explicitly documented NIND pair; if unavailable, record the original license or acquisition failure without substituting procedural images.

The runner does **no network activity**. A human/researcher first stages two to sixteen licensed files in a **separate local folder**, plus a JSON manifest. Each file has an exact SHA-256, source page, per-file rights attestation, credited author, independently verified exposure ID and capture-evidence note. The runner checks all manifest fields, paths and hashes *before decoding any pixels*. Assertions are human-curated claims, not rights verification by software: a syntactically valid but fictional source URL is not independent proof. Never commit photos, staged manifests containing identifiable people, owner media or local private paths.

## Staging format

Example structure only; replace every placeholder with verified source facts and checksums from source pages. This example is **not a runnable verified dataset**:

```json
{
  "schema": "atlas-physical-shutter-v1",
  "cohort": "nind_checked_01",
  "split": {"scene_s": "evaluation", "scene_t": "development"},
  "records": [
    {
      "id": "frame_s1", "scene_id": "scene_s", "exposure_id": "camera_shutter_s1",
      "source_page": "https://commons.wikimedia.org/wiki/File:REPLACE_WITH_VERIFIED_PAGE",
      "license": "CC BY 4.0", "license_url": "https://creativecommons.org/licenses/by/4.0/",
      "attribution": "REPLACE_WITH_VERIFIED_PHOTOGRAPHER",
      "rights_verified": true, "exposure_verified": true,
      "capture_evidence": "REPLACE_WITH_SOURCE_EVIDENCE_FOR_DISTINCT_SHUTTER",
      "sha256": "REPLACE_WITH_64_LOWERCASE_HEX_DIGITS", "path": "staged/frame_s1.jpg"
    }
  ]
}
```

Add independently verified frames of the same scene plus another scene in the opposite split. Each distinct photo is an indexed source. The same exposure is **never entered twice** under alternate IDs. Generated crops/compound edits from a verified physical photo are the only known-same-exposure positive queries. Other physical frames of that scene are explicit **independent_same_scene** negatives, while a representative frame of a different scene is **unrelated_scene**. No model result upgrades a same-scene pair into a same-exposure positive.

## Reproduction

From the repository root with `tools/photo_lineage/requirements.txt` installed, using an offline staging directory outside the repository:

```bash
python -m unittest tools.photo_lineage.tests.test_physical_shutter_funnel -v
python -m unittest discover -s tools/photo_lineage/tests -v
python -m tools.photo_lineage.ci_gate
python -m tools.photo_lineage.physical_shutter_funnel --manifest /separate/verified-stage/manifest.json
```

The runner reads staged source files and hashes them before and after the benchmark. It only writes normalized (center-square, max 800px, then 288px), grayscale PNG index copies, edited queries and the index into a **disposable temporary directory**, removed before exit. Every source produces the 16 L1 predeclared conditions (75/42/20 percent off-center northwest/southeast retained **area**, crop-only and compound, plus isolated resize/rotate/tone/JPEG). The unchanged shortlist uses top-K 20 and explicit posting/document budgets; the unchanged verifier returns candidate/review/unknown. A review offer is **not proof** of exposure equality. Every negative query is also indexed: the queried source/exposure itself is excluded before tallying retrievals, verifier verdicts or offers. Other independently verified shutter exposures from the query's scene are the only **independent_same_scene** candidates. Other-scene indexed exposures are the only **unrelated_scene** candidates; same-scene hits do not enter that control. Each source is queried once as an independent-shutter negative, and one different-scene control is queried once for the cohort. The retrieved top-K 20 is filtered by these explicit truth classes, so an excluded self-hit is never reported as a false review offer. A retrieved *different* exposure remains a negative even when geometry is strong.

The JSON output includes case-level attempted/completed status and per-cohort, split, source, scene, exposure, condition and truth counts; rank@1/5/20 and top-K misses for known derivations; verifier abstentions separately from retrieval misses; negative query review offers and indexed source/exposure geometry attribution (query_source is the manifest record ID; query_exposure is the independent shutter ID); full original non-sensitive failure arguments and traces for rights, budget, malformed and incomplete outcomes; index bytes, stage latencies and revision/runtime metadata. Split membership is predeclared at **scene** grain; no threshold fitting or selection is performed on either split. A few correlated physical scenes cannot calibrate accuracy, and the synthetic L1 [72/72 diagnostic](CROP_EDIT_FUNNEL.md) must remain separate.

**Execution note:** This ChatGPT Dev seat cannot run Python or Node locally, and has not run the benchmark on independently verified real files. The deterministic synthetic fixtures are intended for the existing hosted Photo DNA safety CI. CI pass is evidence of regression behavior and the temporary SQLite/OpenCV pipeline, **not** evidence of physical retrieval performance. If the fixture, hosted test or image acquisition fails, retain the exact error, do not claim a completed physical study. Roll back by reverting only these three research files.
