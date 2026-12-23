# NLS-3C: scene search in Search (#248)

What ships, as built (not a quality claim).

## Behaviour

- **Where:** the existing Search tab. No new screen, tab or chip system. A scene line or card sits under the chips, above the results grid ([design brief](https://github.com/LPStruiksma/atlas-gallery/issues/248#issuecomment-7825836796), pre-build frames in `docs/design/scene-search-248/`).
- **When:** on the Search key (IME action), and again when the chips or the grant change under the same words. New words clear scene results; leaving Search clears them.
- **What runs:** `SceneQueryNormalizer` → Gemma tokenizer (verified local file) → SigLIP 2 text tower (`OfflineSceneTextEncoder`) → cosine top 100 over the existing visual index → count/negation rerank (#247). Code: `featuresearch/scene/SceneSearchSession.kt`.
- **Inside the chips:** the query ranks only rows whose media is in the chip-filtered, Hidden-free catalogue (`searchAuthorizedSnapshot` with the words removed), via `VisualQueryEngine.searchScene(allowedMediaKeys = …)`. The top K is taken inside that set, never cut down afterwards.
- **Order:** lexical matches first (today's file, album, date and name words), then scene matches best first; each item once (`mergeSceneResults`). A video takes one tile at its best moment; the viewer starts it there (`SceneSearchState.Results.startPositions`).
- **Lexical fallback:** scene off, declined ("Not now"), failing or not ready → the grid is exactly the lexical result.

## States

Typed in `SceneSearchState` / `SceneSearchProblem`: language file needed, downloading, download failed (raw exception shown), index off, index still building (done/total), model mismatch, searching, results, no match, stopped (`REVOKED`, `STALE`, `CANCELLED` verbatim), failed (original throwable). None is an open-ended spinner.

## Network and privacy

- The only network call is the explicit **Download** tap: `GemmaTokenizerSetup.setUp()` fetches the pinned 4.2 MB tokenizer (#1263). Showing the card never downloads (`SceneSearchSetupJvmTest`). No query, photo or vector leaves the phone.
- Feedback ("Not right?") is opt-in: `SceneFeedbackLedger` keeps keyed digests of the query and, for "doesn't fit", the MediaStore id, on the phone (no backup), 30 days, fenced to the photo grant; "Clear my notes" and "Stop keeping notes" erase them.

## Evidence

- JVM: `SceneSearchSessionTest` (ranking, reversed relation, chip set, video moment, typed problems, revoke, raw failure), `SceneSearchSetupJvmTest`, `SceneSearchFramesJvmTest` (renders).
- Emulator: `SceneSearchJourneyTest` (synthetic index and encoder axes: card without download, Download, person chip + description, reversed relation, video moment, feedback consent/mark/missing/clear, revoke, lexical fallback; evidence PNGs).
- Still open: the live installed-cache EN/NL run on a real library (#239 `verify:live`); quality numbers stay with #247.

## NLS-1F installed-cache replay

No executed result or timings for this test yet.

Use a fresh disposable API 35 x86_64 emulator with internet for setup and a clean, full checkout of the exact PR head with both towers. Run from the repository root in Bash. Use only the disposable emulator on port 5554. The ordinary suite skips the live method when `nlsLive` is absent and keeps the golden-token test offline.

```bash
set -eo pipefail
test -z "$(git status --porcelain)"
out=$(mktemp -d)
echo "$out"
git rev-parse HEAD | tee "$out/head.txt"
gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon
export ANDROID_SERIAL=emulator-5554
adb emu avd name | tee "$out/avd.txt"
adb shell getprop ro.build.fingerprint | tee "$out/build.txt"
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
testcase=nl.atlas.gallery.featurevisual.nls.SceneTextEncoderTest#installedCacheSceneSearch
runner=nl.atlas.gallery.test/androidx.test.runner.AndroidJUnitRunner
run_phase() {
  adb shell am instrument -w -r -e class "$testcase" -e nlsLive "$1" "$runner" |
    tee "$out/$1-report.txt"
  adb logcat -d -v threadtime SceneTextEncoderTest:I '*:S' > "$out/$1.log"
  grep -F 'OK (1 test)' "$out/$1-report.txt"
  grep -F "PASS phase=$1" "$out/$1.log"
}
run_phase setup
adb shell am force-stop nl.atlas.gallery
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
adb shell dumpsys connectivity > "$out/connectivity.txt"
run_phase offline
```

Setup requires an absent cache and calls only `GemmaTokenizerSetup.setUp()` for delivery. Both phases verify the installed no-backup file against [the pinned size and SHA-256](NLS_1_TOKENIZER_LICENSE_AND_GOLDENS.md). Keep the same installation between phases. The offline phase checks for no default network before and after the run. On failure retain the reports and logs and collect the original exception, including causes, before discarding the emulator.

```bash
adb exec-out run-as nl.atlas.gallery cat no_backup/nls-239-failure.txt > "$out/failure.txt"
```

The fixture embeds synthetic pixels once with the image tower and closes it before search. The store holds a red photo, two video moments and a red duplicate outside the grant. Search must scan three of four rows. English should rank photo `p7` first and Dutch should rank video `v3` at exactly 42,137 ms ahead of the photo. The other stored moment is green at 1,203 ms. The synthetic grant uses the production Search session, store and engine. This checks integration only and makes no relational-quality claim.

The first elapsed time includes cold text model materialization. The second includes reopening the verified model. Both cover Search through tile resolution. The encoder returns after its per-call ORT session closes via `use`. Repeated successful calls demonstrate reopening, without measuring native memory. After a page read the test separately cancels, revokes the grant and invalidates the snapshot. It also revalidates the previously published Dutch result.

Within 24 hours link both non-skipped reports and logs on [#239](https://github.com/LPStruiksma/atlas-gallery/issues/239) with the SHA, AVD/API, digest, ranked identities, revisions, frame times, scores, elapsed times and lifecycle outcomes. Keep tokenizer bytes and app data local. Link exact-head build and hosted emulator CI separately. Use `Refs #239` and retain `verify:live` pending independent verification.
