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
