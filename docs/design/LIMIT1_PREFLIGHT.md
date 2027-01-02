# LIMIT-1A — large-selection synthetic capability evidence (#1290)

Status: **Measured on disposable AOSP emulators (API 30, 33, 35); no production policy, cap, UI, or permission changes.** No physical S24+ or API 36 (BAKLAVA) verification. All runtime numbers below come from exact-head hosted CI artifacts; no safe universal batch size is inferred across untested OEMs or third-party receivers.

## Current-main policy versus Android

> Since #1196 the policy below is history: Trash, Favorite, Copy and Move have no total limit, and one MediaStore request holds at most 2,000 items (`BatchRoundCoordinator.kt`). Share keeps 500 items and 400,000 bytes (`BatchSharePayload.kt`); the share sheet itself is still not measured.

Source: [GalleryBatchSelection.kt](../../app/src/main/java/nl/atlas/gallery/featureorganization/GalleryBatchSelection.kt), [BatchSelectionPolicy.kt](../../app/src/main/java/nl/atlas/gallery/featureorganization/BatchSelectionPolicy.kt), [BatchTransferGate.kt](../../app/src/main/java/nl/atlas/gallery/featureorganization/BatchTransferGate.kt), [MainActivity.kt](../../app/src/main/java/nl/atlas/gallery/MainActivity.kt).

- Current-main selection policy (verified at runtime in `LargeSelectionCapabilityProbeTest.currentSelectionPolicyBoundaries` on API 35, [#1292](https://github.com/LPStruiksma/atlas-gallery/pull/1292#issuecomment-7273324644)): Trash enabled only through `200`; Share and Copy/Move transfer gate allowed through `500`; Favorite/Copy/Move presented enabled throughout.
- Android [MediaStore reference](https://developer.android.com/reference/android/provider/MediaStore) documents a 2,000-URI maximum per request for apps targeting Android 16 (BAKLAVA / API 36) and higher. As measured below, AOSP API 30, 33, and 35 images did **not** enforce that 2,000-URI limit even with `targetSdkVersion=36`; API 36 runtime behavior remains untested here.
- Android [TransactionTooLargeException reference](https://developer.android.com/reference/android/os/TransactionTooLargeException) documents the shared 1 MB Binder transaction buffer; in practice, `ActivityTaskManager` failed `ACTION_SEND_MULTIPLE` launches around **~515–518 KB** parcel size (~512 KiB async/one-way Binder ceiling) and returned `RESULT_CANCELED` or timed out without throwing in the sender.

## Run provenance and image identities

### 1. API 30 / 33 / 35 cross-UID probe (`scripts/media-probe-ci`)
- **Probe commit**: `ff4a585eb9a0f3a0c2bea25b71657587db03ccca`
- **Workflow run**: [47017999462](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47017999462) (`media-probe-ci.yml`, `pull_request`, all 3 jobs non-skipped `success`; pure-Java `Limit1ARegressionTest`, baseline `MEDIA_PROBE_PASS`, on-device `selfcheck_late_callback` + `selfcheck_multi_failure`, and `LIMIT1A_PROBE_PASS` all exited with `INSTRUMENTATION_CODE: -1` and `0` cleanup failures)
- **Synthetic fixture**: job-generated 64×64 blue JPEG (`248` bytes, `sha256=ff84f8b246299ed4c039f622d773a9a0abf6d2dfc60ebf64c42b83402dca35f2`), no real media, no `-g` or shell permission grants, Atlas APK installed only for UID separation and never launched.
- **Raw diagnostics & callback isolation verification**:
  - Every per-item Copy, Move, and Share failure (index, URI, detail, error class, message, and full stack trace) is appended verbatim to `limit1a-producer-failures.log` / `limit1a-receiver-failures.log` and emitted line-by-line to logcat/instrumentation; transport-bounded result `Intent`s carry an explicit `BOUNDED_SUMMARY` pointing to the complete artifact file, device path, log tag, and `attemptId`.
  - Every Share and Consent launch allocates a unique `requestCode` and echoed `attemptId` via `Limit1AAttemptTracker` and retires timed-out attempts (`TIMEOUT_RETIRED` + `finishActivity(requestCode)`). Late callbacks from retired attempts are logged verbatim as `LATE_CALLBACK_RETIRED_ATTEMPT` and never touch active attempts (`selfcheck_late_callback status=PASS` and `selfcheck_multi_failure status=PASS` — 2 Copy, 4 Share, and 3 Move distinct failures verified in raw artifacts — across all 3 APIs).

| API | Job | Artifact ID | System image (`source.properties` & fingerprint) | Distinct UIDs (producer / receiver / Atlas; all target 36) | Exact-URI cleanup |
|---:|---|---|---|---|---|
| 30 | [143952274768](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47017999462/job/143952274768) | `15678279634` | `android-30;default;x86_64` rev 10 (`RSR1.210722.013.A2/10067904`) | `10131` / `10132` / `10130` | `22743 / 22743` (`0` failed) |
| 33 | [143952274407](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47017999462/job/143952274407) | `15676554608` | `android-33;default;x86_64` rev 2 (`TE1A.220922.034/10940250`) | `10127` / `10128` / `10126` | `22743 / 22743` (`0` failed) |
| 35 | [143952274810](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47017999462/job/143952274810) | `15677899196` | `android-35;default;x86_64` rev 2 (`AE3A.240806.019/12368160`) | `10149` / `10150` / `10148` | `20243 / 20243` (`0` failed) |

### 2. Carried API 35 owned request-construction matrix (#1292)
- **Commit**: `c51f92c23314ad596503b2f3cd667095ae5201a6` ([PR #1292 receipt](https://github.com/LPStruiksma/atlas-gallery/pull/1292#issuecomment-7273324644))
- **Workflow run**: [46371117678](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46371117678) (`LargeSelectionCapabilityProbeTest`, API 35, target SDK 36, owned URIs, cleanup `5001` attempted / `0` failed). Not rerun redundantly in Phase 1 on API 35.

## Phase 1 — T/F/W request construction matrix (not launched)

T/F/W = `createTrashRequest` / `createFavoriteRequest` / `createWriteRequest` on owned synthetic MediaStore item URIs (`launch=NOT_LAUNCHED`). Every cell returned a `PendingIntent` from `com.android.providers.media.module` (UID `10127` on API 30, `10113` on API 33, `10128` on API 35); post-query confirmed all `n` rows remained active/unfavorited and the independent active sentinel was untouched. Request construction alone is **not** consent or mutation proof.

| Distinct valid URIs | API 30 T/F/W (`47017999462`) | API 33 T/F/W (`47017999462`) | API 35 T/F/W (carried `#1292` / `46371117678`) |
|---:|---|---|---|
| 200 | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED |
| 201 | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED |
| 500 | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED |
| 501 | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED |
| 1000 | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED |
| 2000 | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED |
| 2001 | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED |
| 5000 | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED | RETURNED / RETURNED / RETURNED |

## Phase 2 — Share (`ACTION_SEND_MULTIPLE` + `EXTRA_STREAM` + `ClipData`) boundary

Producer (`nl.atlas.mediaprobe.producer`) sent `ACTION_SEND_MULTIPLE` with `FLAG_GRANT_READ_URI_PERMISSION`, `EXTRA_STREAM` (`ArrayList<Uri>`), `ClipData`, and a unique `attemptId` (mirroring [MainActivity.kt](../../app/src/main/java/nl/atlas/gallery/MainActivity.kt)) directly to independent receiver `nl.atlas.mediaprobe.receiver/.Limit1AReceiverActivity`. Receiver echoed `attemptId`, verified `ClipData` count, `EXTRA_STREAM` count, SHA-256 byte hash of every received URI, and `SecurityException` on the ungranted sentinel URI, logging any per-item read/hash failures verbatim to `limit1a-receiver-failures.log`.

| API | Coarse pass through | Binary-search boundary (`maxPass` / `firstFail`) | Repeat at `maxPass` & `firstFail` (2× each) | Raw `ActivityTaskManager` failure record (`logcat.txt`) | `ClipData`-only diagnostic at `firstFail` (no `EXTRA_STREAM`) |
|---:|---|---|---|---|---|
| 30 | `1,500` (`414,808` B); `2,000` (`552,808` B) failed (`NULL_RESULT`) | `1,871` (`517,204` B) / `1,872` (`517,480` B, `NULL_RESULT`) | `1,871`: `2/2` pass; `1,872`: `0/2` pass (`NULL_RESULT`) | `E JavaBinder: !!! FAILED BINDER TRANSACTION !!!` / `android.os.TransactionTooLargeException: data parcel size 520300..555628 bytes` | `1,872` (`210,460` B): **PASS** (`1872/1872` readable + hash match) |
| 33 | `1,500` (`456,844` B); `2,000` (`608,844` B) failed (`NULL_RESULT`) | `1,693` (`515,516` B) / `1,694` (`515,820` B, `TIMEOUT_RETIRED` in bsearch) | `1,693`: `2/2` pass; `1,694`: `2/2` pass (borderline jitter at ~515.8 KB; `1,702`–`2,000` failed; 3 retired Phase 2 timeouts cleanly isolated) | `android.os.TransactionTooLargeException: data parcel size 518540..611564 bytes` | `1,694` (`217,660` B): **PASS** (`1694/1694` readable + hash match) |
| 35 | `2,000` (`488,848` B); `2,500` (`610,848` B) `TIMEOUT_RETIRED` | `2,116` (`517,152` B) / `2,117` (`517,396` B, `TIMEOUT_RETIRED`) | `2,116`: `2/2` pass; `2,117`: `0/2` pass (`TIMEOUT_RETIRED`; 6 retired Phase 2 timeouts cleanly isolated) | `android.os.TransactionTooLargeException: data parcel size 520192..613644 bytes` | `2,117` (`212,532` B): **PASS** (`2117/2117` readable + hash match) |

Key observations on Share:
1. **Silent failure in sender**: `startActivityForResult()` never threw in the sender; `system_server` logged `TransactionTooLargeException` when delivering `LaunchActivityItem` to the receiver and returned `RESULT_CANCELED` (`resultCode=0`, `data=null`) or timed out.
2. **Consistent ~515–518 KB parcel ceiling once late callbacks are isolated**: Retiring timed-out attempts caught 6 late `RESULT_CANCELED` callbacks on API 35 (and 3 on API 33) that previously distorted API 35's binary search (`2,061/2,062` → true boundary `2,116/2,117` at `517,152/517,396` B, passing `2/2` at `2,116` and failing `0/2` at `2,117`). API 33 still showed slight shared-Binder-buffer jitter right at `515.8 KB` (`1,694` timed out once in bsearch then passed `2/2` on repeats, while `1,702+` consistently failed).
3. **API/ID-length variability**: Count ceilings differed (`~1,693` on API 33 vs `1,871` on API 30 vs `2,116` on API 35) because URI string lengths and Parcel framing differ across Android releases.
4. **Production overhead not yet included**: This probe sent directly to a known receiver without `Intent.createChooser` and without third-party target app limits (e.g. WhatsApp/Gmail/Samsung Share Sheet). Dropping `EXTRA_STREAM` halved parcel size (~58–60% reduction), but third-party share targets often require `EXTRA_STREAM`.

## Phase 3 — Cross-UID native consent (approve & cancel), Move, and independent re-query

Clean synthetic fixture batch inserted per mutating case by `producer` (`SRC_REL_PATH=Pictures/AtlasLimit1ASrc/`); independent `receiver` UID constructed the MediaStore request and launched `startIntentSenderForResult`. `Limit1AProbe` observed the native `com.android.providers.media.module` dialog via `UiAutomation`, clicked `ALLOW` (`android:id/button1`) or `DENY` (`android:id/button2`), recorded `consentResultCode` (correlated by unique `attemptId`), and independently re-queried every exact item plus the active sentinel.

| Operation & action | Counts tested | API 30 (`47017999462`) | API 33 (`47017999462`) | API 35 (`47017999462`) |
|---|---|---|---|---|
| **Trash — CANCEL** (`createTrashRequest`) | `3` | Native dialog (`DENY`), `resultCode=0`, `0/3` trashed, `3/3` active, sentinel active | Native dialog (`DENY`), `resultCode=0`, `0/3` trashed, `3/3` active, sentinel active | Native dialog (`DENY`), `resultCode=0`, `0/3` trashed, `3/3` active, sentinel active |
| **Trash — APPROVE** (`createTrashRequest`) | `3, 201, 501, 1000, 2000, 2001` | Native dialog (`ALLOW`), `resultCode=-1`, **100% trashed** (`active=0`, sentinel active; `2001` took `3.2s`) | Native dialog (`ALLOW`), `resultCode=-1`, **100% trashed** (`active=0`, sentinel active; `2001` took `3.1s`) | Native dialog (`ALLOW`), `resultCode=-1`, **100% trashed** (`active=0`, sentinel active; `2001` took `4.2s`) |
| **Favorite — CANCEL** (`createFavoriteRequest`) | `3` | **No dialog shown** (`dialog=NONE`); auto-approved `resultCode=-1`, `3/3` favorited, sentinel unfavorited | **No dialog shown** (`dialog=NONE`); auto-approved `resultCode=-1`, `3/3` favorited, sentinel unfavorited | **No dialog shown** (`dialog=NONE`); auto-approved `resultCode=-1`, `3/3` favorited, sentinel unfavorited |
| **Favorite — APPROVE** (`createFavoriteRequest`) | `3, 501, 1000, 2000, 2001` | **No dialog shown** (`dialog=NONE`); `resultCode=-1`, **100% favorited** (sentinel unfavorited; `2001` took `1.0s`) | **No dialog shown** (`dialog=NONE`); `resultCode=-1`, **100% favorited** (sentinel unfavorited; `2001` took `1.3s`) | **No dialog shown** (`dialog=NONE`); `resultCode=-1`, **100% favorited** (sentinel unfavorited; `2001` took `1.2s`) |
| **Write — CANCEL** (`createWriteRequest`) | `3` | Native dialog (`DENY`), `resultCode=0`, `3/3` in src; subsequent `update(RELATIVE_PATH)` threw `SecurityException` | Native dialog (`DENY`), `resultCode=0`, `3/3` in src; subsequent `update(RELATIVE_PATH)` threw `SecurityException` | Native dialog (`DENY`), `resultCode=0`, `3/3` in src; subsequent `update(RELATIVE_PATH)` threw `SecurityException` |
| **Move — APPROVE + `update(RELATIVE_PATH)`** | `3, 501, 1000, 2000, 2001` | Native dialog (`ALLOW`), `resultCode=-1`, `updated=n/n` (`failed=0`), **100% in `Pictures/AtlasLimit1AMoveDest/`** (`inSrc=0`, sentinel in src; `2001` update `8.6s`) | Native dialog (`ALLOW`), `resultCode=-1`, `updated=n/n` (`failed=0`), **100% in `Pictures/AtlasLimit1AMoveDest/`** (`inSrc=0`, sentinel in src; `2001` update `7.5s`) | Native dialog (`ALLOW`), `resultCode=-1`, `updated=n/n` (`failed=0`), **100% in `Pictures/AtlasLimit1AMoveDest/`** (`inSrc=0`, sentinel in src; `2001` update `7.7s`) |

## Phase 4 — Actual Copy read/write/publish outcomes

Clean synthetic source rows copied to `Pictures/AtlasLimit1ACopyDest/` via `insert(IS_PENDING=1)` → stream bytes → byte-count check → `update(IS_PENDING=0)` (no write consent required), with every per-item error recorded verbatim in `limit1a-producer-failures.log`.

| Count | API 30 (`47017999462`) | API 33 (`47017999462`) | API 35 (`47017999462`) |
|---:|---|---|---|
| 3 | `3/3` copied (`0` failed, `36ms`), dest active + `sizeMatch=3` + hash match, src & sentinel unchanged | `3/3` copied (`0` failed, `28ms`), dest active + `sizeMatch=3` + hash match, src & sentinel unchanged | `3/3` copied (`0` failed, `34ms`), dest active + `sizeMatch=3` + hash match, src & sentinel unchanged |
| 501 | `501/501` copied (`0` failed, `6.1s`), dest active + `sizeMatch=501` + hash match, src & sentinel unchanged | `501/501` copied (`0` failed, `5.5s`), dest active + `sizeMatch=501` + hash match, src & sentinel unchanged | `501/501` copied (`0` failed, `5.6s`), dest active + `sizeMatch=501` + hash match, src & sentinel unchanged |

## Unknowns and unmeasured conditions

| Condition | Status / limitation |
|---|---|
| Android 16 (API 36 / BAKLAVA) 2,000-URI cap | **Unknown / untested.** `media-probe-ci.yml` covers API 30, 33, 35 only. Docs state a 2,000-URI hard limit on BAKLAVA+; Strategy should not set any single MediaStore round above `2,000` without API 36 proof. |
| Share via `Intent.createChooser` & real third-party receivers | **Unknown.** Measured `~1,693`–`2,116` is direct receiver-only on short synthetic URIs; chooser wrapping, longer URIs, and target app limits will be lower. No universal safe Share cap can be guaranteed from one synthetic receiver. |
| OEM / Samsung MediaProvider Favorite prompt | **Unknown.** AOSP API 30/33/35 auto-approved `createFavoriteRequest` with no dialog; Samsung One UI / physical S24+ may prompt and must still support cancel/retry. |
| Large real-file Copy I/O (multi-MB photos/videos) | **Unknown.** Phase 4 proved MediaStore row/publish scaling at `501` items on 248-byte synthetic JPEGs, not multi-GB storage pressure or thermal throttling. |
| Physical Samsung Galaxy S24+ | **Not tested** (no owner device or private media used). |

## Reproducible command

On a disposable API 30, 33, or 35 emulator with `app-debug.apk`, `producer.apk`, and `receiver.apk` built by `scripts/media-probe-ci/build.sh` (which also executes the pure-Java `Limit1ARegressionTest` suite) and installed without `-g`:
```sh
bash scripts/media-probe-ci/run.sh
```
For standalone fast regression verification without an emulator:
```sh
node --test test/additive-regressions/limit1a-probe-diagnostics-and-correlation.mjs
```
In CI, `media-probe-ci.yml` runs on PR changes under `scripts/media-probe-ci/**` or via `workflow_dispatch` on the exact branch; inspect `media-probe-evidence/limit1a-instrumentation.txt`, `limit1a-producer-failures.log`, `limit1a-receiver-failures.log`, `instrumentation.txt`, `logcat.txt`, `image.properties`, and `source.txt`.

## Proposed states (reconciled against measured evidence; not screenshots)

The 36 isolated SVGs under `limit1-preflight/` are **proposed design artifacts**, not measured UI screenshots. Parent [#1196 rev 3](https://github.com/LPStruiksma/atlas-gallery/issues/1196) governs the proposal. Each uses 1080×2340 (360×780 logical), Quiet Frame palette, Funnel Sans, white selection halos, 48+ dp action and exit targets, 32 dp top / 40 dp bottom content insets. The existing contextual selection count, exit and horizontally scrollable offered actions stay in the same context; no added screen, large panel or pre-consent step. The 200% frames depict whole-control viewport snapshots (first or last three actions, depending on context), with a scroll indicator and descriptions naming the remaining reachable actions; not an interactive scroll implementation. In live implementation TalkBack can traverse all offered actions in order. Select all and Restore remain conditional on their existing availability; this example is Pictures with the five offered actions and no Select all callback depicted. Favorite follows the existing button spelling.

- Trash, Favorite and Move use at most 2,000 distinct URIs per request, fewest rounds; the ceiling is documented for API 36, not measured on API 36. Trash goes straight to the native request when required, Move to its native write grant when required. AOSP Favorite auto-approved in the measured APIs; no fake dialog. Copy streams per item with bounded worker windows, no total cap or extra native prompt.
- Share alone retains 500 as fallback pending actual chooser measurement. The count message names that fallback before tap; the separate parcel-size example is conditional on a measured effective parcel restriction actually being in force, not a claim that the current chooser has a measured threshold. Never imply a recipient was chosen, universal safety, silent splitting or delivery.
- Progress counts independently confirmed changes only; 2,000 / 5,400 is about 37%. The sphere on an arc is a static held-sphere snapshot beside the count; reduced motion cuts immediately to the current position. Other mutating actions are frozen while active; cancel is reachable and stops further mutations, reconciles the in-flight round. After settlement restore applicable actions, with unknown outcomes requiring reconciliation before additional mutations/retry. Selection and retry never include prior successes.
- TalkBack intent: count, exit, offered action row (including offscreen actions), status, Cancel/Check results if applicable, then photos. Disabled actions remain named with their state. The settled Pictures frames have no active selection. Geometry and text wrapping are proposed; actual Android font scaling, scroll, focus, touch and runtime behavior require parent emulator verification.

| State | Light | Dark | Light 200% | Dark 200% | Annotation |
|---|---|---|---|---|---|
| over-cap | [frame](limit1-preflight/over-cap-light.svg) | [frame](limit1-preflight/over-cap-dark.svg) | [frame](limit1-preflight/over-cap-light-large.svg) | [frame](limit1-preflight/over-cap-dark-large.svg) | 501 selected; only Share unavailable under the existing 500 fallback. Trash/Favorite/Move each fit one native request; Copy has no total cap. |
| share-unavailable | [frame](limit1-preflight/share-unavailable-light.svg) | [frame](limit1-preflight/share-unavailable-dark.svg) | [frame](limit1-preflight/share-unavailable-light-large.svg) | [frame](limit1-preflight/share-unavailable-dark-large.svg) | 420 selected; conditional example only if an actual measured parcel restriction applies. Otherwise use the count-fallback example. No recipient or delivery claim. |
| consent-boundary | [frame](limit1-preflight/consent-boundary-light.svg) | [frame](limit1-preflight/consent-boundary-dark.svg) | [frame](limit1-preflight/consent-boundary-light-large.svg) | [frame](limit1-preflight/consent-boundary-dark-large.svg) | 501 selected; direct native Trash handoff, no Atlas confirmation or simulated OS dialog. Other actions paused while active. |
| progress | [frame](limit1-preflight/progress-light.svg) | [frame](limit1-preflight/progress-dark.svg) | [frame](limit1-preflight/progress-light-large.svg) | [frame](limit1-preflight/progress-dark-large.svg) | 5,400 frozen; 2,000 + 2,000 + 1,400; 2,000 confirmed, second round pending and not counted. Held sphere on arc and determinate line; cancel reachable. |
| cancel-partial | [frame](limit1-preflight/cancel-partial-light.svg) | [frame](limit1-preflight/cancel-partial-dark.svg) | [frame](limit1-preflight/cancel-partial-light-large.svg) | [frame](limit1-preflight/cancel-partial-dark-large.svg) | 2,000 confirmed moved + 3,400 verified unchanged; selection now contains only verified remainder; applicable actions restored. |
| provider-failure | [frame](limit1-preflight/provider-failure-light.svg) | [frame](limit1-preflight/provider-failure-dark.svg) | [frame](limit1-preflight/provider-failure-light-large.svg) | [frame](limit1-preflight/provider-failure-dark-large.svg) | 2,000 moved + 2,000 unverified + 1,400 not attempted; reconcile before retry, no failure claim for unknowns. |
| success | [frame](limit1-preflight/success-light.svg) | [frame](limit1-preflight/success-dark.svg) | [frame](limit1-preflight/success-light-large.svg) | [frame](limit1-preflight/success-dark-large.svg) | 5,400 confirmed moved; selection settled, compact result snackbar in Pictures. |
| empty | [frame](limit1-preflight/empty-light.svg) | [frame](limit1-preflight/empty-dark.svg) | [frame](limit1-preflight/empty-light-large.svg) | [frame](limit1-preflight/empty-dark-large.svg) | Zero selection; existing auto-exit to Pictures, no request. |
| retry | [frame](limit1-preflight/retry-light.svg) | [frame](limit1-preflight/retry-dark.svg) | [frame](limit1-preflight/retry-light-large.svg) | [frame](limit1-preflight/retry-dark-large.svg) | After reconciliation, 3,400 verified unchanged only; the contextual Trash action retries exact remaining identities, 2,000 + 1,400; no prior successes. |

## Exit

All LIMIT-1A synthetic capability evidence for API 30, 33, and 35 is recorded with exact-head artifacts, full raw per-item failure logs, isolated attempt-correlated Share/Consent callbacks, and zero production changes. LIMIT-1B corrects proposed frames only; after #1422 closes completed, parent #1196 requires a fresh independent design preflight on rev 3 and the corrected frames before production Dev. Actual chooser, API 36, OEM and third-party limitations remain unverified; coordinate shared Trash with #1260. Rollback: plain revert.
