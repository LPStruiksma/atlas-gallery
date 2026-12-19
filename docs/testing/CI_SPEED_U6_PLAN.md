# CI speed U6 implementation staging

Refs #991.

Scope: carry forward emulator test and UI evidence results only when the previous workflow run belongs to the same PR branch, its checked head is an ancestor of the new head, and all intervening changes are confined to `app/src/androidTest/**`, `scripts/ui-evidence.d/**`, `docs/**`, or `changelog.d/**`. Every other change must run the full suite.

Implementation must rerun changed androidTest classes plus every previously failed method; retain the complete prior failure record, merge screenshots with newer files winning, and print carried run/head/count and the rerun class list. Fail closed on missing/untrusted prior artifacts or ambiguous ancestry. Document and prove one noneligible main-code change and one eligible test-only change with distinct exact-head runs.

The protected `.github/workflows/build-apk.yml` may only be changed by an authorized non-Codex Dev route, independently reviewed, and merged by Lukas. This staging document does not establish a passing test result or approval.

## Script contract for the authorized workflow change

`scripts/ci_emulator_carry_forward.py classify PRIOR_HEAD CURRENT_HEAD` prints
`carry=true` only when Git proves that the prior head is an ancestor and every
intervening path is under `app/src/androidTest/`, `scripts/ui-evidence.d/`,
`docs/`, or `changelog.d/`. An unknown commit, failed diff, main-code change,
build change, rename involving an ineligible name, or any other path prints
`carry=false`, retains the concrete diagnostic, and requires the full suite.

After the workflow independently verifies the downloaded artifact belongs to
the same PR branch and exact prior head, `select PRIOR_HEAD CURRENT_HEAD RESULTS`
emits the union of every failed `Class#method` in the prior shards' JUnit XML
and every class declared by a changed Kotlin or Java Android-test source file.
Missing or malformed XML and ambiguous changed sources fail closed. The job
must log the carried run ID, prior head, carried screenshot/test counts, and
the complete selector list.

`scripts/ci_ui_evidence.sh merge PRIOR_DIR CURRENT_DIR...` merges screenshot
artifacts from oldest to newest, so a newly captured PNG replaces the carried
PNG of the same name while untouched prior screenshots remain. `verify` still
checks the final union against the declarations. Artifact trust, branch/head
matching, download, and workflow wiring remain deferred to the authorized Dev
change to `.github/workflows/build-apk.yml`.

## Dev recovery checkpoint (2026-12-11)

The five-file Codex patch was recovered onto this PR at commit `5912d11fdf0362835b89b985662b8cd3491c1f83` after the apply bot refused the original reply solely because `scripts/ci_emulator_carry_forward.py` was outside its writable prefixes. The helper is deliberately **not enabled** by the workflow: the four-shard aggregate currently requires an unfiltered discovery, complete per-shard identities and screenshots, so calling `select` without carrying and verifying all the untouched identities would silently discard coverage. Existing full-suite behavior is unchanged.

### Remaining integration work

1. Add `carry_from_run` as an explicit workflow dispatch input, and verify the referenced Actions run is this exact workflow on the same repository and PR branch, with a matching recorded prior head, before downloading artifacts. Retain the API response, artifact paths and exact refusal if trust or download fails; run the full suite in that case.
2. Fetch ancestry and compare old/new paths using the helper. Full-suite fallback must handle non-ancestor heads, missing objects, any change outside the four named eligible prefixes (including changes to the helper or workflow itself), deletions/renames involving another prefix, missing/malformed XML, and incomplete prior shard results. Never infer green from an earlier red run.
3. For eligible heads, validate the prior complete unfiltered discovery and four-shard JUnit identity union; rerun every changed Android-test class and every previously failed method (do not skip unchanged failed methods). Handle zero-rerun changes without accidentally invoking all tests. Preserve the prior initial failure reports unmodified, overlay current XML by unique test identity, and prove no missing/duplicate test identities against discovery. In particular, reconcile `ci_suite_partition.py verify`, isolated `#1040` classes, and the existing U3 retry path.
4. Merge old and new screenshot inputs in that order using `ci_ui_evidence.sh merge` so newer files win; keep the existing declaration/parity verifier. The aggregate needs to report carried run/head/count, carried and re-run selectors, and exact-head evidence artifacts. Do not let a successful partial-run status replace a prior failed method that was not actually rerun.
5. Update `docs/testing/EMULATOR_TESTS.md`, add host tests for artifact trust and carry aggregate verification, and provide **two distinct exact-head runs**: a test-only descendant that carries a previous result, and an `app/src/main/**` descendant that runs the entire suite. Only then make this draft ready for independent Review; protected `.github/workflows/build-apk.yml` requires Lukas to merge after CLEAN.

Tests in this Dev turn: not executed (this ChatGPT seat has no permitted local test execution). Codex's earlier PASS report is not an exact-head CI result for the recovered commit.
