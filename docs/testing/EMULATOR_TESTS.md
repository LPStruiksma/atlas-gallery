# Emulator tests: the rules

One pattern for every instrumented test in `app/src/androidTest`. It comes from the 2026-11-18 audit of the whole emulator suite (#437). The kit lives in `app/src/androidTest/java/nl/atlas/gallery/testkit/`; `TestKitSelfTest` proves each helper and each fact below on the emulator, and `test/additive-regressions/ui-test-reliability.mjs` stops the old patterns from growing.

## The ten rules

**1. Wait for an outcome, never for a time.** Every wait is `awaitThat("label") { condition }` (or `waitForNode(matcher)` for "this node exists"). On timeout it reports the label, the test line, the screen and the device. No `Thread.sleep`, no bare `waitUntil`. A slow `captureWhole()` inside the condition (no frame within its own 2 s) is one failed look; the wait goes on until its own limit. A test that encodes its own clip gets each input buffer from `encoder.awaitInputBuffer("frame $frame") { drain(false) }`, which has a time limit (#2248), and ends with `closeTestClip(muxer, muxerStarted, encoder, encoderStarted)`: an encoder that does not stop is logged and still released (#2369).

```kotlin
compose.awaitThat("the person album to open") { compose.exists(hasTestTag("atlas-native-person-album")) }
```

**2. The keyboard is always in a named state.** After typing, the keyboard is hidden (the default) or shown and still. A screenshot that should show the keyboard comes after `KeyboardAfter.Shown`.

```kotlin
compose.typeText(hasTestTag("atlas-group-name"), "Synthetic Ada")                    // hidden again
compose.typeText(hasTestTag("atlas-group-name"), "Synthetic Ada", KeyboardAfter.Shown) // up, height stable
```

**3. `tap(matcher)` is the tap.** It waits for the node, scrolls it into view, requires it enabled, whole on screen, above the keyboard (up to three seconds: a dialog is lifted a moment after its keyboard comes up) and still on two frames, then sends a real pointer DOWN and UP at its centre. A cut-off or disabled node fails with its bounds; a node that moves while the pointer is down fails with both positions. It never retries. A click action (`OnClick`) is only for tests of the accessibility route.

```kotlin
compose.tap(hasTestTag("atlas-group-create-person"))
```

**4. A test about touch delivery names the effect** (TOUCH-1, gestures, hit targets): `tap(matcher) { effect }`. No effect within the timeout is a failure that says where the pointer went and what is there now.

```kotlin
compose.tap(hasTestTag("atlas-unknown-skip")) { skipped == 1 }
```

**5. After anything that opens another window** (sheet, menu, dialog, system dialog), wait for its first node before touching it. A popup is a separate window that attaches a moment later.

```kotlin
compose.tap(hasTestTag("atlas-photos-sort"))
compose.awaitThat("the sort sheet") { compose.exists(hasTestTag("atlas-photos-sort-date")) }
compose.tap(hasTestTag("atlas-photos-sort-date"))
```

**6. After anything that changes the window** (display size, rotation, night mode, recreate, coming back from a system dialog), call `compose.awaitWindowSettled()`. Compose itself waits without a time limit for the next frame of the first open window, so a window that Android closes at that moment used to hang the whole shard (#2223); see "The hang watch" under "Reading a red shard".

**7. Device settings change only through kit rules**, which restore the old value. Every test leaves the keyboard hidden. All tests of a shard share one device and one process: what one test leaves behind, the next one meets.

**8. Product code does not wait a fixed time for the system.** React to the inset, layout or state itself. A refused action logs why.

**9. Capture only a node that is whole on screen.** `captureToImage()` copies only the visible part of a node; `node.captureWhole()` scrolls it in and refuses a node that is still cut. A lazy list prepares its next row in idle time: `onAllNodes` returns that row too, at the list's top-left corner. When a test reads positions, count only nodes with `layoutInfo.isPlaced` ([#1839](https://github.com/LPStruiksma/atlas-gallery/issues/1839)).

Exception for **failure-only forensics**: `node.captureTimeoutViewport()` (testkit) intentionally records the current clipped viewport *without scrolling*. Use it only after an assertion timeout when the cut-off or moving state itself is evidence, never for passing assertions or acceptance screenshots. Compare it with the node's geometry in the same failure log.

**10. Use the app the way the owner does** (REAL-USE-1, [#1925](https://github.com/LPStruiksma/atlas-gallery/issues/1925)). Five owner-found incidents in one week passed every journey because the journeys ran with animations off, on a still library, never left a screen and pressed Back one page at a time. So, in the journey that already covers the screen (`testkit/RealUse.kt`, proven in `TestKitSelfTest` and `RealUseSelfTest`):
- a screen that loads, saves or runs work for more than a second also runs its **busy-library** variant (`busyLibrary { busy -> … }`) and its **leave-and-return** variant (`leaveAndReturn()`, and `recreateMidTask()` on the real `MainActivity`: the debug test host declares `configChanges`, so rotation never recreates it);
- a jump from one place to another gets a **Back chain** (`backChain(BackStop(…), …)`) of real Back keys back to where it started;
- a claim about motion runs under **`withRealMotion { … }`** (window, transition and animator scale 1). CI keeps `disable-animations: true`; the test turns motion on for its own block.

A variant that is red on `main` only because its product fix has not landed is handed to that fix's unit with the raw failure and the ready test; it is never merged red and never skipped.

For People scan continuity, MediaStore churn alone is not scan evidence. The
`busyLibrary` work history can record a worker that ran briefly or already
finished. To count the People interruption variant as proven, record a real
scan progressing over the interruption on the existing large synthetic fixture,
alongside the preview assertions. The still-library preview journey and
synthetic catalogue-churn test are separate evidence and cannot substitute.

## Which helper do I use

| I want to | Use | Not |
|---|---|---|
| wait for something | `awaitThat(label) { … }`, `waitForNode(matcher)` | `Thread.sleep`, a private `waitFor` |
| press a button | `tap(matcher)` | `performClick()` |
| prove a touch arrives | `tap(matcher) { effect }` | a retry loop around a click |
| type | `typeText(matcher, text)` | `performTextInput` and hope |
| screenshot or assert with the keyboard up | `typeText(…, KeyboardAfter.Shown)`, `assertAboveKeyboard(matcher)` | a check on `boundsInWindow` |
| read pixels of a node | `node.captureWhole()` | `captureToImage()` |
| screenshot real content (thumbnails, face crops) | `awaitScreenStill(label)` before `saveUiEvidence` | sleeping a second |
| change the animator scale | `withAnimatorScale(scale) { … }` | a private `settings put` |
| read the result of an activity | `awaitThat("…") { scenario.state == DESTROYED }`, then `scenario.result` | `scenario.result` straight after the tap |
| let a product timer pass | `advanceVirtualTime(ms)` | sleeping |
| choose the keyboard | `KeyboardRule()` (none), `KeyboardRule(TestKeyboard.Fixed)` | the emulator's own |
| show the owner's motion (all three scales at 1) | `withRealMotion { … }` | `withAnimatorScale("1")` alone, which leaves window and transition at 0 |
| load a screen while the library is busy | `busyLibrary { busy -> … }`, `awaitThat(busy, label) { … }` | a still fixture library only |
| leave mid-task and come back, or recreate the real activity | `leaveAndReturn()`, `recreateMidTask(Recreate.ROTATION)` / `Recreate.DONT_KEEP_ACTIVITIES` | `scenario.moveToState`, a rotation on the `configChanges` test host |
| check Back across places | `backChain(BackStop(label, page, firstItem), …)` | `onBackPressedDispatcher.onBackPressed()` one page at a time |
| start Pictures on a known zoom stop | nothing: every test starts on the 7-column squares (`testkit/PicturesStopListener`, from the androidTest manifest). `PicturesTestStopRule("MEDIUM")` for the day rows, `(null)` for a first start | a private write to `atlas_featuregrid_density` |
| describe the device in a failure | `describeDevice()` | a private `shell("dumpsys …")` |

## Why

### A click on a cut-off node is lost without an error

`performClick()` is `performTouchInput { click() }`: a touch at the centre of the node's **clipped** bounds (`ui-test` 1.11, `visibleSize` is `boundsInRoot`). A node scrolled out of its list, or below a list that just shrank for the keyboard, has empty clipped bounds. The touch lands elsewhere, nothing happens, nothing fails; the test times out later on whatever the tap should have caused. `captureToImage()` has the same blind spot, and so has any "is it above the keyboard" check on clipped bounds: off screen they collapse onto the viewport edge and pass.

`PeoplePrototypeJourneyTest` "the name is stored" failed 12 of 12 (run 44326214186) with Create brought into view but never tapped. With the click replaced by scroll-into-view plus a visibility check it passed 12 of 12 on two emulators (run 44335143186).

`tap()` does not see other content drawn on top of the node (a floating bar). Compose test pointers go straight to the Compose view: they never pass the window, so the keyboard window cannot take them and a `Window.Callback` never sees them. Only `UiAutomation.injectInputEvent` travels the real path.

### Two clocks

Everything inside Compose runs on the test's **virtual** clock: `delay()` in a `LaunchedEffect`, animations, snackbar timeouts. It moves only when the test advances it. `waitForIdle()` does not run a pending `delay()`, and sleeping moves nothing. `awaitThat` advances it one 16 ms frame per poll of about 10 ms real time.

A coroutine of the composition (`rememberCoroutineScope`, `LaunchedEffect`) also goes on only while the test thread is in a Compose wait, even when what it waited for came back from `Dispatchers.IO` long ago (`ComposeTestThreadTest`). So never block the test thread on what a tap started: `scenario.result`, `latch.await()` or `runBlocking` straight after the tap can wait forever for a coroutine that nothing resumes. Wait for the outcome with `awaitThat`, then read it. The picker tests kept failing on this ([#1933](https://github.com/LPStruiksma/atlas-gallery/issues/1933)): `scenario.result` gave up after 45 s whenever MediaStore answered later than the tap's own wait.

Everything outside Compose runs on **real** time: the keyboard, window insets, image decodes, SQLite, MediaStore, system dialogs, `Dispatchers.IO`.

A product rule like "bring the name form into view 300 ms after the keyboard" mixes both. So: wait for the real event (`awaitKeyboardShown`, `awaitThat`), then let product timers run (`advanceVirtualTime`). `awaitKeyboardShown` does both.

### The emulator's keyboard

LatinIME takes 0.3 to 2 s to appear, changes height with its suggestion strip, can open its own permission screen over ATLAS (#424), and on one shard never came back after a display reset. `typeText` and `hideKeyboard` make tests independent of when it arrives.

So tests bring their own. The androidTest APK carries two input methods (nothing ships in ATLAS), chosen with `KeyboardRule`:

- `TestKeyboard.None`, the default for every test: fields take focus and text; nothing slides up.
- `TestKeyboard.Fixed`, for tests whose claim is about layout above the keyboard, and for evidence that shows a keyboard: a flat panel that says "Test keyboard", 918 px tall at 1080x2340 (the height LatinIME had there) or the height the rule names. On the CI emulator it opened at one height on 80 of 80 opens, in 0.5 to 1.1 s. The open animation is the platform's and runs as for any keyboard.

```kotlin
@get:Rule val chain: RuleChain = RuleChain
    .outerRule(KeyboardRule(TestKeyboard.Fixed))   // outermost: chosen before the Activity starts
    .around(S24DisplayRule()).around(compose)
```

`typeText`, `hideKeyboard` and `awaitKeyboardShown` work the same with either. No migrated test depends on LatinIME.

In a Dialog or Popup the kit sends keyboard requests to the focused window. A Dialog sits above the keyboard, so its own IME inset stays 0 while the keyboard is up; the kit then counts the keyboard as up when that window asks for it and the input method's window is on screen, and waits until the Dialog has stopped moving. Each keyboard wait logs, under `ATLAS_TESTKIT`, every Compose window with its focus and IME inset and which one it picked.

Kit code that the system starts must be plain Java on `android.*` only. The system runs an input method in the test package's own process, where the app's classes, AndroidX and the Kotlin library do not exist.

## When the full emulator run starts

The full suite (~48 min) runs only where it can catch something. The flow (goal #986, made automatic by owner decision, Lukas 2026-11-29: atlas-gallery is public, so Actions minutes are free; skip only what cannot affect the APK):

0. **Local first.** Before opening or updating a PR, a seat that can run a shell sets up the toolchain with `scripts/dev/seat-android-setup.sh` ([#1246](https://github.com/LPStruiksma/atlas-gallery/pull/1246)), then runs `gradle :app:testDebugUnitTest :app:assembleDebug` and, for a UI change, renders its state frames on the JVM (Robolectric/Roborazzi, [#1245](https://github.com/LPStruiksma/atlas-gallery/issues/1245)). The PR body lists the commands and results. Local runs find the cheap failures before CI does; they never replace exact-head CI, which stays the final gate. JVM renders count as design and pre-build state frames for stateless screens; device behavior (gestures, MediaStore, permissions, lifecycle) still needs the emulator run.
1. Every app/Gradle/emulator-CI-triggering push to a non-draft PR runs the build and the JVM tests. In the same run, `scripts/ci_emulator_scope.py` reads the changed paths of the test merge commit (both names for a rename, with NUL separators) and starts the emulator suite automatically unless every path is outside the app and emulator/build trigger paths or confined to the JVM test source set (`app/src/test/**`). All production source, resources, assets, the manifest, `androidTest`, Gradle files, deleted production source, emulator workflows and scripts (including the classifier and its tests) start it. A plain Kotlin/Java file without Compose may still be reached from Android runtime; the classifier cannot prove rule-7 isolation from paths or source markers, so even a potentially eligible production-source change runs automatically. The rule-7 exemption remains an independent Review decision for heads where no emulator run applies; it cannot erase a dispatched run. Any doubt (no merge commit, unreadable diff/file) starts the suite, retaining the underlying error in the CI log. A draft PR never starts it; marking it ready for review does.
2. Review reads the code; findings go back to Dev. The emulator run is usually done by the time Review gets there.
3. `emulator:run` is now only a manual re-run: Review or Dev adds it to rerun the suite on the same head (for example after a known flake), or to force a run on a head the scope script skipped. `review-emulator-trigger.yml` dispatches `build-apk.yml` once with `run_ui_tests=true` and removes the label; it refuses a draft and a head that moved after the label was added. A seat never dispatches `build-apk.yml` (directly or through `emulator:run`) for a head whose own `pull_request` run is queued, running, or green with `emulator-ui`; dispatch only after that run finished red with a known flake (one re-run) or skipped the suite for a head that needs it.
4. A new push starts a new automatic run; the per-ref concurrency group cancels the run on the older head.
5. Review's receipt names the exact head and the green `emulator-ui` run on it. A red run goes back to Dev (known flakes per `docs/agents/known-flakes.md` in AutoDev); without a green `emulator-ui` run on the exact head there is no CLEAN receipt, so no merge (except for a subsequent PR meeting the owner-authorized rule 7, or a docs-only PR as defined there). The merge join itself still treats a skipped check as passing, so this rule lives in the Review receipt.
6. UI pull requests still need their rendered evidence from the emulator run. To check only the evidence classes while reviewing, use the stress lane below on a throwaway branch (about 8 minutes). It never replaces the full run on the PR head.


7. **Prospective JVM-only exemption (owner-authorized policy).** This is a change to the Review-side promotion gate, not a change to GitHub required checks or the merge join. It takes effect only after Lukas explicitly approves and merges the policy PR, following independent Review under the preceding live rule 5. A candidate cannot apply this exemption to its own review or use it to authorize itself.

   For a subsequent code PR, Review may accept a head with no emulator run (the scope script skipped it, or no run applies) only if **all** of the following hold on the exact candidate head:

   - The unit explicitly says `UI: no`. The diff and its affected call sites/dependencies positively establish that the changed production behavior runs on a plain JVM and is isolated from Android runtime and instrumented behavior (for example, an unwired, dormant pure-Kotlin algorithm with synthetic inputs). Absence of UI files or presence of JVM tests alone is not evidence of isolation; Android stubs/mocks cannot establish device behavior.
   - The diff does not change `androidTest`, Android resources or manifests, Gradle/build configuration, Compose/UI code, navigation or DI wiring, Android framework calls, MediaStore/ContentResolver or other providers, permissions, activity/process lifecycle, Android persistence/storage, device I/O, or emulator/CI workflows, scripts or evidence. Runtime-facing changes remain under rule 5 even when labelled `UI: no`.
   - Review identifies the affected logic and call sites (including why it is not reachable from an Android/instrumented path), names the JVM regression tests exercising the change, and verifies green exact-head Android build and JVM tests and every other required check. If isolation, coverage or check applicability is unclear, rule 5 applies.

   Before dispatch, Review records the exact head and eligibility evidence. In the final receipt use `Emulator: exempt (JVM-only, rule 7)` with the supporting paths, tests and exact-head CI links. A skipped emulator check by itself is not proof of eligibility. If an emulator run has already been dispatched for the head, rule 5 still governs its outcome; neither this exemption nor a skipped check can erase a failed or pending run. Required checks, the known-flake policy, independent Review, the trusted merge join and all other promotion gates remain unchanged.

   Example: the unwired pure-JVM head-mask composition logic and synthetic tests in [#1098](https://github.com/LPStruiksma/atlas-gallery/pull/1098) illustrate the kind of dormant algorithm that can qualify on a future head, provided Review proves isolation for the **whole** diff (including transport, lineage and any runtime-facing dependencies). By contrast, a `UI: no` change to the GalleryRepository MediaStore observer or ContentResolver handling ([#1043](https://github.com/LPStruiksma/atlas-gallery/issues/1043)) affects device behavior and requires the full emulator run.

   **Existing red evidence:** [#1098's routed failure](https://github.com/LPStruiksma/atlas-gallery/pull/1098#issuecomment-7229583357) stays with Dev under the live rule 5 and known-flake policy. This policy does not release that PR or any red head. Dev must diagnose and correct the failures (or use an already-authorized known-flake disposition). A genuinely corrected or independently authorized new eligible head must receive fresh Review and green required CI; any new use of rule 7 needs the owner-authorized live policy and the eligibility evidence above. Do not manufacture a new head merely to hide red evidence.

   **Docs-only PRs** (every changed path, old and new name for a rename, is under `docs/**` or `changelog.d/**`, or is a `*.md` file in the repository root; nothing under `app/**` and nothing matching either workflow's trigger paths, so asset files such as `app/src/main/assets/**/SOURCE.md` never count): they cannot change the APK, so they need no emulator run and no Android build. This applies only to PRs reviewed after Lukas merged this exemption (#1180); a run already dispatched on the head still governs under rule 5; their exact-head checks are the workflows that actually run on them. Do not claim the Android checks ran or apply the JVM-code exemption to them. The `emulator:run` label starts no run on such a head anyway, because the path filters in `review-emulator-trigger.yml` and `build-apk.yml` list only app, Gradle and CI-script paths. Review writes `Emulator: N/A (docs-only)` in the receipt. The rule-7 policy PR itself remained under the preceding live rule 5 and required Lukas's merge because it changed the effective Review/promotion policy (owner decision for docs-only PRs: Lukas's merge of #1180).

   **Design-evidence-only PRs** (owner decision, Lukas 2026-11-29: every changed path, old and new name for a rename, is under `docs/**` or `changelog.d/**`, is a `*.md` file in the repository root, or is under `tools/design/**` (the synthetic design-board generators, their checkers and tests); nothing under `app/**` and nothing matching either workflow's trigger paths): they cannot change the APK and `tools/design/**` is never built into the app, so they need no emulator run and no Android build. The same conditions as the docs-only exemption apply: it covers only PRs reviewed after Lukas merges this change, a run already dispatched on the head still governs under rule 5, and Review must not claim the Android checks ran. Review checks the diff paths itself and does not rely on a skipped check. The design checker and the `tools/design` tests are the evidence for the PR, so the receipt records their exact commands and results from the PR's manifest or CI, and the UI-evidence rules (rendered proof, independent visual check) still apply in full. Review writes `Emulator: N/A (design-evidence-only)` in the receipt. This changes the effective Review/promotion policy, so it takes effect only on Lukas's merge of the PR that adds it.


## Stress a test

One sample per 25-minute suite cannot tell a 30% flake from a fix. To repeat a test, commit `scripts/ci-opt-in/stress-classes` on a throwaway branch and dispatch `build-apk.yml` with `run_ui_tests`:

```
# <count> <Class or Class#method>
8 nl.atlas.gallery.PeoplePrototypeJourneyTest
8 nl.atlas.gallery.testkit.TestKitSelfTest#tapWithAnEffectFailsWhenNothingHappens
```

Each line runs as its own instrumentation run with the suite's listener, on all four suite shards (four independent emulators), and prints `STRESS <target> run i/n: PASS` or `FAIL` with the failure and the kit's log lines. About 8 minutes for 10 runs of one class. The full suite is skipped on such a head, and the static job fails while the file exists, so it cannot reach main: never open a PR from that branch. Call a flake fixed only after a stress run on the fix head.

For cross-branch failure triage, run `python3 scripts/emulator_flake_census.py` (last three UTC days), or pass `SINCE_ISO` and optional `--until` to reproduce a fixed window. `--json` emits machine-readable counts and `--test Class.method` adds matching run/job links. Counts are per distinct shard job from the latest run attempt; missing logs are reported separately and cause a nonzero exit, not an infrastructure-failure classification. The script uses public GitHub REST endpoints without credentials; anonymous API limits or unavailable logs can prevent a complete census. Run the offline regression with `python3 -m unittest discover -s scripts -p 'test_emulator_flake_census.py'`.

## When JVM unit tests fail

On a failed Actions run, open the `build` job's Artifacts section and download `ATLAS-jvm-test-report` for the HTML and XML test reports.

## Reading a red shard

Every normal suite shard checks the keyboard after unfiltered class discovery and before the selected JUnit suite. The dedicated upgrade proof is unchanged. For a red keyboard check, the full instrumentation and logcat output is stored in `ui-evidence/keyboard-health-shard*.txt` and `ui-evidence/keyboard-health-log-shard*.txt`.

1. **Keyboard health check**, before any test. `KeyboardHealthTest` focuses a field with the emulator's own keyboard (no `KeyboardRule`), waits for it to open (`awaitKeyboardShown`) and closes it. On a pass the log says `PASS: keyboard health check: …` with the keyboard height. On a fail the shard stops before the suite with one line, `::error::IME unavailable on this emulator: <reason> | <describeDevice()>`, instead of every typing test going red on its own. No suite test ran, but the check is itself a test, so it is an ordinary red and never earns the one re-run kept for infrastructure failures before any test runs (ATLAS Strategy ruling on #548, 2026-11-21): repair the head or route to Strategy.
2. **The suite**, with `AtlasRunListener` registered by the script (runner argument `listener=nl.atlas.gallery.testkit.AtlasRunListener`, no Gradle change). At the start of the run it records the baseline: keyboard hidden, display size and density, animator scale, night mode and the app on top. Before each test it compares the device with it. Anything still different after 1.5 s is one line and is put back (a keyboard counts when `dumpsys input_method` says `mInputShown=true`; the app on top and a system dialog come from the `mCurrentFocus` line of `dumpsys window displays`). That check reads no accessibility windows: in the #870 A/B an earlier version that turned on UiAutomation's interactive windows and read the window list before every test came with teardown failures the same tests never showed without it. Interactive windows are switched on only to answer a dialog the check found, and back off after. The run's last `ATLAS_BASELINE checked <n> test(s) in <ms> ms` line gives the cost per test:

   ```
   ATLAS_BASELINE drift keyboard shown, top app nl.atlas.gallery (baseline com.google.android.apps.nexuslauncher) left by nl.atlas.gallery.SomeTest#someMethod
   ```

   Read that cost first when a shard runs slower than its weights predict: 15,000 to 30,000 ms for a whole shard is normal. In #2187 shard 0 spent 837,000 to 908,000 ms there, about 3.2 s before each of 250 tests, waiting for a Settings page the #1460 probe had left open and that had since crashed; it looked like a slow disk because short database tests lost the most in proportion.

   A system "isn't responding" dialog (Quickstep on the CI emulator) is answered with Wait first and logged as `drift system 'isn't responding' dialog`. Then the keyboard goes (Back), then Back for a non-ATLAS app on top, then animator scale, night mode and display size and density are restored. `restore incomplete: …` names what could not be put back (a rotation, for one). When the app that was on top at the start is gone and the home screen shows instead, one `baseline top app <package> is gone; from here the baseline is the home screen <package>` line follows the drift line and the listener stops waiting for it. At the end, `summary <class> left drift <n> time(s)` lists the classes that broke rule 7. Fix the test named after `left by`, not the one that failed next.

   **The quiet home screen** (#1368). The same listener runs the suite with an empty black home screen from the test APK (`QuietHomeActivity`) in place of the emulator's launcher, and gives the launcher its place back at the end. The baseline line then says `home nl.atlas.gallery.test`. Android gives the closing of a test's last activity to the launcher to play; a change to dark or light at that moment also makes the launcher build its navigation bar again, and its main thread, its render thread and the closing window then waited for each other for ever. The test failed in `Activity never becomes requested state [DESTROYED] (last lifecycle transition = PAUSED)` or in a wait for the answer of an activity that had long finished, and tests after it did too (run [51281454077](https://github.com/LPStruiksma/atlas-gallery/actions/runs/51281454077): 15 times in 4 of 8 runs of `ExternalPickerJourneyTest`). A test that needs a launcher (none does today) must start it itself.

   **The missing navigation bar** (#2143). The emulator's launcher makes the navigation bar, after it has heard that the user is unlocked. Now and then it is still starting at that moment and never hears it; the device then has no bar for the whole shard, and every page is one bar (48 dp) longer at the bottom. In [run 50732227933](https://github.com/LPStruiksma/atlas-gallery/actions/runs/50732227933) a message at the bottom of an empty black page fell outside the part that the blank-picture check reads, and the test failed with `is blank: 59040 of 59040 content samples are one colour (#000000)`. None of 173 shards from 12-23 and 12-24 had it. Before the first test the listener now looks for the bar and, when there is none, stops the launcher once; Android starts it again, it finds the user unlocked, and the bar is there about a second later (12 of 12 times in [run 51662255427](https://github.com/LPStruiksma/atlas-gallery/actions/runs/51662255427)). The log tag `ATLAS_TESTKIT` says `this device has no navigation bar` and whether it came back. To check an older shard: `navigation bar Insets{left=0, top=0, right=0, bottom=0}` under the tag `ATLAS_S24_DISPLAY`.

   **The message that waits for a page** (#2340). When a save fails and no page can say so, the app keeps the reason and the next page shows it. All tests share one process, so a refusal in a test that shows only a part of the app came up as a card in the next test, on top of the row that test tapped: `tap(…'atlas-collections-category-people') had no effect`, with nothing over the row any more when the failure was written. The listener now drops such a message before each test and logs `drift the message '…' that no page had shown yet left by <test>`. A tap without an effect also says what was on top at the touch, not only what is there afterwards.

   **The hang watch** (#2223). The same listener keeps an eye on every test. When the test thread waits for a frame of a window that has just closed, it frees that wait after about 8 seconds and logs `ATLAS_HANG <test> waited for a frame of a window that is closed`; the test goes on and is not red for it. When a test runs for 10 minutes (the longest normal one takes 5.4), it logs every thread's stack under `ATLAS_HANG` and interrupts the test, so one test is red instead of the whole shard being cancelled at 55 minutes. `SuiteHangWatchTest` makes both cases on purpose. When a finishing activity is still paused after 10 seconds, the stacks of all threads, Android's list of activities and transitions, and the launcher's stacks go to the log under `ATLAS_HANG … is finishing and still paused`, once per test, without changing the test.
3. **Failure state.** Every failing test gets one `ATLAS_DIAG <Class#method> <describeDevice()>` line: keyboard, display, animator scale, night mode, focused window and top activity at the moment of failure, without a diagnostic branch.

After the main and isolated suite passes the script prints the `ATLAS_BASELINE` and `ATLAS_DIAG` lines in one group, next to `ATLAS_PERF10`. So for a red shard: read the failing test's own message, then its `ATLAS_DIAG` line, then any drift line just before it.

`AtlasRunListenerSelfTest` proves the listener on a device. It is skipped unless the runner argument `atlas_listener_selftest=true` is set, which only the opt-in stress run passes: list `1 nl.atlas.gallery.testkit.AtlasRunListenerSelfTest` in `scripts/ci-opt-in/stress-classes` on a throwaway branch. Its first test ends with the keyboard up and a `wm size` override, its second must start with the keyboard hidden and the display back at the baseline after one drift line naming the first, and its third fails on purpose to print an `ATLAS_DIAG` line (so that stress run is red by design). A keyboard left up by a test's own Activity is usually gone before the next test anyway: the runner's ActivityFinisher closes every Activity after each test. A keyboard drift line therefore points at a window outside the test, such as a system dialog or a crashed or leftover app.

## When an emulator test fails

1. Read the failing step's own message first: `awaitThat`, and `tap` print what was on screen and the device state.
2. Decide which clock the missing event runs on before touching a timeout.
3. A failure before any test ran (Maven 429, KVM, emulator boot) gets one re-run of that job per head. A failed assertion never does.
4. Never fix a test by sleeping longer or retrying the tap: each hides what a person would hit.
5. A system "isn't responding" dialog for the launcher is the emulator's, not ATLAS's (#1110). The shard script turns Android's error dialogs off (`hide_error_dialogs`), so a process that stops answering is ended instead of asking, and it prints the launcher's ANR record (`#1110 launcher ANR record`) before and after the suite. Read that group when the keyboard, a chooser or a real injected touch seems to go nowhere. An ATLAS ANR ends the app and fails its test.
6. A PERF-A1A cold launch is printed as `unmeasured_attempt` and repeated in a new process, at most twice per run, only when the app's four `frame_diag` snapshots prove the frame reporter stalled: same live process, no crash or ANR, the cached draw still outstanding, `metric_cb` frozen while frames keep coming (#1051). Any other miss prints `not_retried` with its reason and fails. It never enters the timings; five exact completed-frame samples are still required. In the 150,000-photo run a first page that was drawn only after the scan had confirmed the cache (`first_draw=scan_ticket_…`) is an `invalid_attempt`, at most twice (#1439). In the six-photo run the scan is over before any page can be drawn, so there it is only printed and counted (`after_scan=`); `PicturesTopJvmTest` holds the scan and proves that the cached page does not wait for it.
7. The job log shows excerpts of these records. The full output of every command, with errors and exit status, is in the shard artifact: `ui-evidence/diag-1110-launcher-*.txt` and `ui-evidence/diag-1051-perf-a1-attempt-*.txt`.
8. One display for the connected suite. The emulator's launcher rebuilds the navigation bar 0.4 to 3.4 s after every `wm size` or `wm density` change; until then the bar keeps its old pixel height (126 px at 420 dpi, 135 px at 450), so a content area measured in between moves by 3.2 dp (#968, run 46357275671), and each rebuild can hang or crash the launcher (#1110, run 46479977805). The shard script therefore sets 1080x2340 at 450 dpi once before `connectedDebugAndroidTest` and resets it after; every test in that suite, with or without `S24DisplayRule`, runs at that size. The rule changes the display only when it finds another one (landscape tests, local runs); it then waits for the bar at the new density, logs `ATLAS_S24_DISPLAY navigation bar rescaled … after_ms=`, and puts back what it found. It never fails a test: a bar it cannot read or that does not arrive in 4 s is logged as a warning.
9. Suite shard 1 (and an unsharded run) opts into the read-only JUnit `ShardDisplayBoundaryListener` (#1354). The artifact `ui-evidence/diag-1354-display-shard*.txt` streams test start/end identity, PID, uptime, display rotation/size/cutout, rotation settings, configuration and context-window metrics before the ring buffer can overwrite them. Null values and read exceptions are distinct; the metrics are not the Activity's root insets. Compare ordered boundary pairs against the actual failing test XML to find a persistent state transition. Missing boundary records, a stream failure, or a green run without a recurrence do not establish a cause. No display restore or assertion is changed by the observer.
   - Startup evidence: `ui-evidence/diag-1354-startup-shard*.txt` contains host `before-set` and `after-set` records around the unchanged #968 size/density pair. Each command retains full combined stdout/stderr, exit status and host UTC start/end; device `/proc/uptime` brackets each phase. Reads are sequential, not atomic, and the size vs density interval is deliberately unresolved (the existing `&&` mutation is unchanged). The first JUnit start additionally records the same shell sources once, with epoch/elapsed clocks in the existing boundary stream: group by `startupCommand`, decode each `startupChunk` base64 separately in index order and concatenate bytes; compare chunk count/byte total to `startupBytes` and look for the raw `__ATLAS_EXIT_STATUS__` marker. Missing chunks/marker or read exceptions are incomplete evidence, not absent cutout. Shell reads add observation overhead between phase timestamps; instrumentation metrics are sampled before the shell sequence, not live Activity root insets. The existing landscapePinch resize/restore boundary remains the recovery comparison. No new mutation, sleep, retry, or changed assertion; no causal inference from a green non-recurrence.
10. A People review tap that seems lost (New faces: Create, Add to, Merge, Later and so on): search the logcat for `ATLAS_REVIEW refused` first (#447). One line per refused tap: `action=` is the button, `reason=` is `epoch` (the photo grant changed), `generation` or `stale-snapshot` (the page held a replaced snapshot) or `no-live` (nothing to compare with), `where=screen` was refused before the write and `where=host` by the write itself, with its code and detail. No line means that the tap never reached the button: look for a covering window or the keyboard instead.

## The ratchet

`test/additive-regressions/ui-test-reliability.mjs` runs in the cheap static job. Per test file it counts sleeps, raw captures, raw typing without a `KeyboardRule`, private device-state writes and private waits, and fails when a file has more than `ui-test-debt.json` records (a new file starts at zero). Raw clicks are counted but not enforced yet. After migrating a file, lower its numbers:

```
ATLAS_UI_DEBT_WRITE=1 node test/additive-regressions/ui-test-reliability.mjs
```

### Day-row fling measurement (#1440)

`DayRowsEvidenceTest.flingFrameTimesOn150kLibrary` bypasses the Compose test rule and launches a normal Android activity for each arm (four-column squares, ORIGINAL, LARGE, MEDIUM), with the same 150,000 synthetic records and 64 image files. Memory caches are cleared per arm; disk cache is uncontrolled. The window uses the real Android frame clock, real touchscreen throws (13 steps spaced by 16 ms), and waits for visible content and for each throw to move and settle on physical frames. Setup and inter-throw idle are outside the measured timestamp intervals.

The schema-2 `ATLAS_SCALE 661-day-rows json` report requires at least 300 usable completed window frames **per arm**. It reports p50/p90/p99 render durations, janky frames and percentage using each frame's platform deadline (API 31+, otherwise the display refresh period), refresh rate, invalid samples and dropped metric callbacks, and percentage-point deltas versus squares. Separate `661-day-rows throw` lines retain each throw's position change, callback counts and usable sample count without overflowing one logcat line. First-draw and out-of-interval metrics are excluded. Fewer than 300 frames is an evidence failure, not a jank threshold. Emulator jank is diagnostic only: a day-stop delta over one percentage point requires profiling and before/after evidence under #1440; it is not an emulator pass/fail performance gate. Real S24+ acceptance remains separate.

## Full dispatch topology (CI speed U4, #989)

An app-affecting non-draft PR or opt-in API35 (or separately requested API34) dispatch starts the build and `emulator-build` at once, and after `emulator-build` four independent suite shards (indices 0–3, `ATLAS_SHARD_COUNT=4`) and `emulator-upgrade` side by side, on standard hosted runners. On PRs a cheap read-only `emulator-scope` job computes the existing scope decision independently of the build; dispatch runs skip that job and start the lanes immediately. The 70-minute stopgap is replaced by a 45-minute cap for the four-shard layout. Each suite shard discovers the complete normal AndroidJUnitRunner inventory with an unfiltered log-only run, then passes a deterministic whole-class selector to Gradle. Classes are assigned longest measured class time first to the least-loaded of four partitions, with stable class-name and shard-index tie breaks. Class times come from `scripts/ci_suite_weights.json` (milliseconds per class, summed from one complete run's XML); a class it does not list costs its method count times the file's mean method time. Eight memory-heavy scale classes (`MEMORY_HEAVY` in `scripts/ci_suite_partition.py`) are first spread across the shards, two per shard, because one shard runs all its classes in a single app process: on PR run [48357597172](https://github.com/LPStruiksma/atlas-gallery/actions/runs/48357597172) the shard that drew five of them was killed by lowmemorykiller at its last class on both attempts (#1760). The three #1040 classes (`ISOLATED_1040`, the same set as `isolated_1040_classes` in the emulator script) are left out of every selector; shard 3 runs them once after its suite in a fresh app process, and the aggregate counts their XML under `connected-isolated-1040/` as part of shard 3. Suite shard emulators get `ram-size: 4096M` instead of the pixel_6 profile's 2560 MB: one shard's suite runs in a single app process, and lmkd killed it at about 1.0 GB RSS plus 1.5 GB swap on PR runs [48357597172](https://github.com/LPStruiksma/atlas-gallery/actions/runs/48357597172) and [48436034915](https://github.com/LPStruiksma/atlas-gallery/actions/runs/48436034915) (#1760). Each shard is capped at 45 minutes; the weights are a balancing estimate, not a runtime guarantee. A shard normally needs about 17 test minutes plus 5 to 6 minutes of start and discovery, but dispatch [48267400080](https://github.com/LPStruiksma/atlas-gallery/actions/runs/48267400080) showed a slow runner with a cold Gradle cache: shard 2 spent 9 minutes before its suite and then ran it about 1.5 times slower, reaching 206 of 223 tests with 0 failures when a 35-minute cap cancelled it. The first three-shard runs balanced by method count (dispatch [48237536811](https://github.com/LPStruiksma/atlas-gallery/actions/runs/48237536811)) gave shard 0 18 minutes of tests and hit the 35-minute cap on shards 1 and 2 with 0 failures, which is why the split now uses measured time and four shards (about 18 test minutes each by the committed weights, plus about 6 minutes of emulator start, build and discovery).

Refresh the weights when shards drift apart: download every suite shard artifact of one green run and run `python3 scripts/ci_suite_partition.py weights <shard dirs…> > scripts/ci_suite_weights.json`. Because the aggregate recomputes the partition from the same file, a refresh changes only which shard runs a class, never which tests run. The dedicated proof lane builds the baseline and candidate, preserves the real install -r seed/verify/cleanup and before/after Albums and BRAND-L2 captures, runs StrictMode and splash, PERF-A1A and separate-process People/worker proofs. It never runs the connected suite. Legacy signer recovery retains the default `ATLAS_PHASES=all` contract.

The single `emulator-ui` join requires the applicable scope decision, build, upgrade and all suite shards to succeed, downloads their evidence artifacts (including `ATLAS-android-UI-evidence-shard-upgrade`), and verifies the full declared PNG set and parity checks. A skipped PR-event aggregate is not acceptance. The aggregate independently parses each shard's raw unfiltered discovery and checks the inventories agree, that the actual class selectors match the deterministic disjoint partition, and that the XML test identities (class + full method name, including parameter variants) equal the assigned inventory exactly once. Missing or duplicate identities, missing XML, selector/discovery errors, empty partitions and failed tests fail closed. The raw discovery, selectors and XML are retained for independent Review; compare the full union to the original two-shard run as well. Review must inspect two full dispatch runs on the exact candidate head. Record per-job and run-start-to-aggregate-completion timings, with a target of 30 minutes or less on each dispatch. No test quarantine, reduced evidence or paid runners to meet the target.

## One build for all emulators (#2278)

`emulator-build` compiles the app and its test app once, without an emulator. It hands over the entries of Gradle's build cache (artifact `ATLAS-emulator-build-cache`, kept one day). Each emulator job puts them in its own cache folder and then calls Gradle with the same command as before. Gradle compares the content of every input itself, so it takes an entry only when that entry fits exactly, and compiles whatever is missing. A lost or expired artifact therefore costs time, never correctness: the log line `N actionable tasks: … from cache` shows how much was taken over.

Entries over 64 MB are left out. That is the packed model files (377 MB), which each job makes again in seconds.

When `emulator-build` fails, the code does not compile: no emulator starts, and `emulator-ui` is red with `The test apps for the emulators did not build`. On a clean merge of `main` that skips the suite, `emulator-build` is skipped too and `emulator-upgrade` compiles for itself.

## CI U3: one method-level replay after a red connected suite (#988)

When a sharded `connectedDebugAndroidTest` exits red, the shard reads the original `app/build/outputs/androidTest-results/connected/**/TEST-*.xml` reports. If they contain one to five distinct failed `Class#method` identities whose declaring androidTest files match the base checkout (`upgrade-baseline` in the legacy all-phase job; in the U4 suite shards a sparse `retry-baseline` checkout of the base's `app/src/androidTest`), the runner sets the suite's display again (#2305), reinstalls the same built app/test APKs and invokes AndroidJUnitRunner exactly once with the suite's listener and `-e class Class#method,...`, for at most 15 minutes. More than five failures, missing or unparseable XML, a new, changed or unlocatable test class, and a failed reinstall make the attempt ineligible. Upgrade, restore and separate process phases are never retried. The first-run XML and logs remain intact.

**Any first-run connected-suite failure leaves the shard red, even when the method replay passes.** Replay is diagnostic evidence for R-MERGE-11, not a way to turn an unlisted or touched test green. Each eligible failed method emits `ATLAS_RETRY first-failure method=Class#method`, a GitHub `::warning::`, and after the one runner invocation its own verdict: `ATLAS_RETRY first-failure method=Class#method replay=pass`, or `replay=fail (<why>)` when it failed again, did not finish, did not start or was skipped (`scripts/ci_android_replay_verdicts.py`). `ATLAS_RETRY replay exit N` is the exit status of the command itself. The shard writes `ui-evidence/retry-summary.txt` alongside screenshot evidence. Review or the existing merge policy determines whether an initial failure qualifies as a tracked flake; a successful replay does not itself waive the red CI result.

## Carry-forward: rerun only what a test-only head changed (CI speed U6, #991)

Owner words (Lukas, 2026-11-22 16:49Z): "maybe we can do the testing in such a way that its output can still be used, even though it might have failed. So the next testing round we don't have to redo some tests."

**When.** Automatically (U6b, #2166): every emulator run, a non-draft pull request run or a dispatch with `run_ui_tests=true`, first looks for an earlier full run it can reuse. `scripts/ci_emulator_carry_plan.sh` (the `emulator-carry` job) lists the newest completed runs of this workflow on the same branch, skips runs of the same head, and tries up to five, newest first, until one is eligible. A seat therefore does nothing: pushing a fix to a red test makes the next PR run carry. Turn it off for one dispatch with `carry_from_run=off`, or for a PR with the label `emulator:full-suite`; `carry_from_run=<run id>` uses exactly that run. A refused candidate is cheap: the path check runs before any artifact download, and every candidate's reason is kept. Anything that is not eligible runs the full suite as usual, so a wrong guess costs nothing but time.

**Eligible** (`scripts/ci_emulator_carry_forward.py plan`, run by the `emulator-carry` job): the earlier run is this workflow, on the same repository and branch, completed, on the same emulator API level (each shard records it in `ui-evidence/emulator-api.txt`; a `pull_request` run without that file is API 35), and itself a full run (not a carry run). Its four shard artifacts still exist (7-day retention), with identical unfiltered discovery and the full-suite selectors. Git proves its head is an ancestor of the new head, and every changed path is under `app/src/androidTest/`, `scripts/ui-evidence.d/`, `docs/` or `changelog.d/`. Android test changes are added or modified `.kt`/`.java` files only (no deletion, type change, asset or manifest), and a modified file declares at top level only test classes the earlier run discovered, plus file-private helpers. A change to a shared helper (`object Fixtures`, a top-level function other tests import) runs the full suite, because unchanged classes use it. At most 25 classes may need a rerun; past that the four full shards are faster. The decision and its reasons are the job's log line `ATLAS_CARRY ...` and the `ATLAS-emulator-carry-plan` artifact (`decision.txt`, plus each candidate's API answer and plan output under `run-<id>/`); a refusal is a notice, never a failure.

**What runs.** One suite shard (`emulator-ui shard 0`) discovers the new head's full inventory, then reruns every discovered class whose source changed and every class with a test that did not pass in the earlier run (failed, errored, or never reported, for example after a crash). This is by whole class, so parameterised methods need no special handling. A rerun #1040 isolated class runs in its own fresh process as on shard 3. The selection is in `ui-evidence/carry-selector.txt`; with nothing to rerun in the main suite, Gradle is not started (an empty class filter would run everything). `emulator-upgrade` and the build always run in full.

**What the `emulator-ui` check proves.** `ci_emulator_carry_forward.py verify` downloads the earlier run's shard artifacts again and checks that the shard's selection equals the plan's, that every rerun test passed and the rerun XML has exactly the identities of the rerun classes, and that every other discovered test of the new head passed in the earlier run. Screenshots merge earlier run first, then this run (`ci_ui_evidence.sh merge`, newer file wins), and the usual declared-set check runs on the union. The log and the `ATLAS-android-UI-evidence` artifact carry `CARRIED from run <id> head <sha>: <n> tests carried, <m> rerun in <k> classes` and the rerun class list.

**Review.** A receipt for a carried head names both runs: the earlier full run and its head, and the carry run on the exact head. A red earlier run is fine as the base: its failed tests are exactly what reruns. Rule 5 and the known-flake policy apply to the carry run like any other.

## Clean merge of main: skip the suite after a tested, reviewed head (CI speed U6c, #2271)

**Why.** Many open pull requests change the same few files, so after each merge the next one has to take in `main`. The merge rule ([AutoDev `AGENTS.md`, "Merge rule"](https://github.com/LPStruiksma/autodev/blob/main/AGENTS.md#merge-rule)) reuses the emulator result of the head below such a merge when the pull request's own change did not move. The merge check calls that `carried-merge` and needs the emulator jobs skipped on the new head. Without that, every merge cost the next pull request another full run.

**When.** Automatically, in the `emulator-scope` job (`scripts/ci_emulator_main_merge.py`). `emulator-ui shard N` and `emulator-ui` are skipped when all of this is true: the head merges a commit of `main` into the earlier head of the pull request; Git makes exactly that tree by itself, without a conflict; the pull request's own added and removed lines are the same, or the whole tree is the same (the parent in a stack was just merged; name it with `Stacked on: #N`); `main` changed no workflow, build or protected file since (a changed emulator script counts like changed app code: it ran the whole suite in its own pull request); `build`, `emulator-upgrade` and `emulator-ui` ran on the earlier head and are green; and the newest Review receipt for that head says CLEAN. `build`, `emulator-upgrade` and the static checks always run. In every other case the suite runs, and the job log says why after `ATLAS_MAIN_MERGE`. The label `emulator:full-suite` forces the suite.

**How to use it.** Wait for the CLEAN receipt, then merge `main` in once, right before the merge. The merge check takes the result only while that `main` is still the newest, and only from the head directly below: a second merge of `main` on top runs the suite again.

**Old branches stop with `NO TESTS RAN`.** `build` checks out the pull request head, but each step it runs comes from the workflow on `main`. When `main` adds a test script to `build` (#2272 added `scripts/test_ci_emulator_main_merge.py` on 2026-12-23), a branch that does not contain that `main` lacks the file. `unittest discover` then finds nothing, prints `NO TESTS RAN`, and the job ends with `Process completed with exit code 5`. That says nothing about the pull request. The cure is a normal merge of live `main` in the same push. So when you push to an open pull request, merge `main` first if the branch is behind. Example: #2261, [job](https://github.com/LPStruiksma/atlas-gallery/actions/runs/51237308320/job/158264978979). A named error for this case is planned (see the unit linked in #2271).

## Reliability audit follow-up (#437)

None of the cases below is in the [known-flake register](https://github.com/LPStruiksma/autodev/blob/main/docs/agents/known-flakes.json) any more: a red run is a new fact, whatever it looks like. The historical cases help distinguish failures that look alike in a shard summary. This review uses the linked issue reports and their original runs.

| Case and evidence | What the failure establishes | What to check first |
|---|---|---|
| Design6QuietStates and ViewerLightSystemBars ([#1623](https://github.com/LPStruiksma/atlas-gallery/issues/1623), [first job](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47967488630/job/147148786476), [another branch](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47973650675/job/147169255597)) | ADB reported the device offline before four cases in one process reported `activity=none` during teardown. That ordering alone cannot establish what caused the failures. | Match the first failing assertion and screenshot to the device timeline. A missing activity after close cannot establish a blank frame or wrong bar colour. |
| An activity that does not close ([#1368](https://github.com/LPStruiksma/atlas-gallery/issues/1368), first seen in [AI Edit](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46570456121/job/142382770814), [15 records of the moment](https://github.com/LPStruiksma/atlas-gallery/actions/runs/51281454077/job/158418474800)) | The activity finishes, stays PAUSED and never reaches STOPPED. In all 15 records ATLAS was not blocked: Android was waiting for the emulator's home screen to show first. The home screen could not draw, because its main thread waited for its own render thread. The 12 records that contain that thread show it hung in `BLASTBufferQueue::onFrameAvailable`. 14 of the 15 were dark-theme runs, and in all 15 the home screen still had to rebuild itself, which it does after a change of theme. | Not the journey and not AI Edit. Look in the logcat for `ReferenceQueueDaemon timed out while targeting android.graphics.HardwareRenderer$DestroyContextRunnable` from `com.android.launcher3`. One stuck home screen fails several tests in a row. A longer wait or a retry does not help; the repair belongs to the emulator's home screen. |
| AI Edit Save ([#1039](https://github.com/LPStruiksma/atlas-gallery/issues/1039), [job](https://github.com/LPStruiksma/atlas-gallery/actions/runs/45526958305/job/138913588168)) | Settings remained visible when the wait for `aie-services` expired. A visible Save node cannot prove delivery. | Compare IME height, focus and Save bounds at DOWN and UP with the first observed destination or validation response. |
| Four-column fling ([#1013](https://github.com/LPStruiksma/atlas-gallery/issues/1013), [zero movement](https://github.com/LPStruiksma/atlas-gallery/actions/runs/45205919850), [passing comparison](https://github.com/LPStruiksma/atlas-gallery/actions/runs/45194687492)) | The first throw left scroll at 0.0. Frame callbacks alone cannot prove the grid consumed input. Repaired by [#2274](https://github.com/LPStruiksma/atlas-gallery/pull/2274): the throws wait until ATLAS has the window's focus, and alternate down and up. | Verify focus, stable screen coordinates and available scroll range before starting the sampler. Correlate injected event times with the first offset change. Keep all five measured throws. |

Two gaps recur. Compose can be idle while Android is still changing focus, insets or layout. Later diagnostics can also outlive the activity that owned the failing screen. Neither gap establishes a single device fault across these runs.

**Proposed pattern for follow-up work** — establish readiness, act once, then observe the named effect. After a window change use `awaitWindowSettled()`. Type with `typeText` and its hidden keyboard default, or request `KeyboardAfter.Shown` and check clearance when the IME is part of the claim. Use the kit's real `tap(matcher) { effect }` for delivery checks. For Save, require the services screen. For a fling, keep synchronization outside the timed gesture and require actual directional movement afterward.

On failure preserve the original assertion, device state and input trace before teardown, then retain close and observer errors separately. Keep the [#1430](https://github.com/LPStruiksma/atlas-gallery/issues/1430) two-failure stop. [Observer exit 127](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47072869472/job/144136479388) concerns log collection and cannot explain a missed tap by itself.

### R-MERGE-11 disposition for [#1965](https://github.com/LPStruiksma/atlas-gallery/issues/1965)

Track only `UnknownFacesKeyboardInsetsTest#keyboardOpenListEndsAtKeyboardTopAndNameFormStaysVisible` failing in `captureOpening` with `java.lang.IllegalStateException: dark intermediate opening inset not delivered; peak=918` as an intermittent capture failure. The [first shard report and device logs](https://github.com/LPStruiksma/atlas-gallery/actions/runs/49009476329/artifacts/16633492373) show no inset in the 229–688 px capture range within 15 s. At 18:42:41.343 cleanup still saw activity focus and a 918 px IME. ATLAS was focused at pause, then the activity was destroyed at 18:42:42.204 before the outer rule sampled Home. Neither Home nor a ColorBuffer error identifies this failure or establishes a shared cause with [#1938](https://github.com/LPStruiksma/atlas-gallery/issues/1938).

On `5fb8ae161c445493d486d7a6dd334a7fb0a04f7a` the [method replay](https://github.com/LPStruiksma/atlas-gallery/actions/runs/49009476329/job/150744993959) passed. The [full shard rerun](https://github.com/LPStruiksma/atlas-gallery/actions/runs/49009476329/job/150758375891) also passed with [dark capture bracketed at 246 and 440 px](https://github.com/LPStruiksma/atlas-gallery/actions/runs/49009476329/artifacts/16634643219). No waiver was needed. For a future red, require the exact cause in both full attempts, an untouched test file, an open matching issue or valid listing, and no other unexplained reds. Link the issue in the merge record. Layout assertions remain separate failures.

Isolation on current main remains pending. Use the [stress lane](#stress-a-test) on API 35 with this single line in the throwaway branch's stress file.

```text
8 nl.atlas.gallery.UnknownFacesKeyboardInsetsTest#keyboardOpenListEndsAtKeyboardTopAndNameFormStaysVisible
```
