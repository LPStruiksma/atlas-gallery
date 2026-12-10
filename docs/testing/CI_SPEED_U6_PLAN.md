# CI speed U6 implementation staging

Refs #991.

Scope: carry forward emulator test and UI evidence results only when the previous workflow run belongs to the same PR branch, its checked head is an ancestor of the new head, and all intervening changes are confined to `app/src/androidTest/**`, `scripts/ui-evidence.d/**`, `docs/**`, or `changelog.d/**`. Every other change must run the full suite.

Implementation must rerun changed androidTest classes plus every previously failed method; retain the complete prior failure record, merge screenshots with newer files winning, and print carried run/head/count and the rerun class list. Fail closed on missing/untrusted prior artifacts or ambiguous ancestry. Document and prove one noneligible main-code change and one eligible test-only change with distinct exact-head runs.

The protected `.github/workflows/build-apk.yml` may only be changed by an authorized non-Codex Dev route, independently reviewed, and merged by Lukas. This staging document does not establish a passing test result or approval.
