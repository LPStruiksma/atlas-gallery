# LIMIT-1A — large-selection synthetic capability evidence (#1290)

Status: **Measured on disposable AOSP emulators (API 30, 33, 35); no production policy, cap, UI, or permission changes.** No physical S24+ or API 36 (BAKLAVA) verification. All runtime numbers below come from exact-head hosted CI artifacts; no safe universal batch size is inferred across untested OEMs or third-party receivers.

## Current-main policy versus Android

Source: [GalleryBatchSelection.kt](../../app/src/main/java/nl/atlas/gallery/featureorganization/GalleryBatchSelection.kt), [BatchSelectionPolicy.kt](../../app/src/main/java/nl/atlas/gallery/featureorganization/BatchSelectionPolicy.kt), [BatchTransferGate.kt](../../app/src/main/java/nl/atlas/gallery/featureorganization/BatchTransferGate.kt), [MainActivity.kt](../../app/src/main/java/nl/atlas/gallery/MainActivity.kt).

- Current-main selection policy (verified at runtime in `LargeSelectionCapabilityProbeTest.currentSelectionPolicyBoundaries` on API 35, [#1292](https://github.com/LPStruiksma/atlas-gallery/pull/1292#issuecomment-7273324644)): Trash enabled only through `200`; Share and Copy/Move transfer gate allowed through `500`; Favorite/Copy/Move presented enabled throughout.
- Android [MediaStore reference](https://developer.android.com/reference/android/provider/MediaStore) documents a 2,000-URI maximum per request for apps targeting Android 16 (BAKLAVA / API 36) and higher. As measured below, AOSP API 30, 33, and 35 images did **not** enforce that 2,000-URI limit even with `targetSdkVersion=36`; API 36 runtime behavior remains untested here.
- Android [TransactionTooLargeException reference](https://developer.android.com/reference/android/os/TransactionTooLargeException) documents the shared 1 MB Binder transaction buffer; in practice, `ActivityTaskManager` failed `ACTION_SEND_MULTIPLE` launches around **~504–520 KB** parcel size (~512 KB async/one-way Binder ceiling) and returned `RESULT_CANCELED` or timed out without throwing in the sender.

## Run provenance and image identities

### 1. API 30 / 33 / 35 cross-UID probe (`scripts/media-probe-ci`)
- **Commit**: `85e3345ee5285a7c110cd5f48506ebe8d9177d9d`
- **Workflow run**: [46565826846](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46565826846) (`media-probe-ci.yml`, `workflow_dispatch`, all 3 jobs non-skipped `success`; both baseline `MEDIA_PROBE_PASS` and `LIMIT1A_PROBE_PASS` exited with `INSTRUMENTATION_CODE: -1` and `0` cleanup failures)
- **Synthetic fixture**: job-generated 64×64 blue JPEG (`248` bytes, `sha256=ff84f8b246299ed4c039f622d773a9a0abf6d2dfc60ebf64c42b83402dca35f2`), no real media, no `-g` or shell permission grants, Atlas APK installed only for UID separation and never launched.

| API | Job | Artifact ID | System image (`source.properties` & fingerprint) | Distinct UIDs (producer / receiver / Atlas; all target 36) | Exact-URI cleanup |
|---:|---|---|---|---|---|
| 30 | [142364385854](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46565826846/job/142364385854) | `15448911188` | `android-30;default;x86_64` rev 10 (`RSR1.210722.013.A2/10067904`) | `10131` / `10132` / `10130` | `22734 / 22734` (`0` failed) |
| 33 | [142364385977](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46565826846/job/142364385977) | `15448098175` | `android-33;default;x86_64` rev 2 (`TE1A.220922.034/10940250`) | `10127` / `10128` / `10126` | `22734 / 22734` (`0` failed) |
| 35 | [142364385517](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46565826846/job/142364385517) | `15448013494` | `android-35;default;x86_64` rev 2 (`AE3A.240806.019/12368160`) | `10149` / `10150` / `10148` | `20234 / 20234` (`0` failed) |

### 2. Carried API 35 owned request-construction matrix (#1292)
- **Commit**: `c51f92c23314ad596503b2f3cd667095ae5201a6` ([PR #1292 receipt](https://github.com/LPStruiksma/atlas-gallery/pull/1292#issuecomment-7273324644))
- **Workflow run**: [46371117678](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46371117678) (`LargeSelectionCapabilityProbeTest`, API 35, target SDK 36, owned URIs, cleanup `5001` attempted / `0` failed). Not rerun redundantly in Phase 1 on API 35.

## Phase 1 — T/F/W request construction matrix (not launched)

T/F/W = `createTrashRequest` / `createFavoriteRequest` / `createWriteRequest` on owned synthetic MediaStore item URIs (`launch=NOT_LAUNCHED`). Every cell returned a `PendingIntent` from `com.android.providers.media.module` (UID `10124` on API 30, `10116` on API 33, `10132` on API 35); post-query confirmed all `n` rows remained active/unfavorited and the independent active sentinel was untouched. Request construction alone is **not** consent or mutation proof.

| Distinct valid URIs | API 30 T/F/W (`46565826846`) | API 33 T/F/W (`46565826846`) | API 35 T/F/W (carried `#1292` / `46371117678`) |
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

Producer (`nl.atlas.mediaprobe.producer`) sent `ACTION_SEND_MULTIPLE` with `FLAG_GRANT_READ_URI_PERMISSION`, `EXTRA_STREAM` (`ArrayList<Uri>`), and `ClipData` (mirroring [MainActivity.kt](../../app/src/main/java/nl/atlas/gallery/MainActivity.kt)) directly to independent receiver `nl.atlas.mediaprobe.receiver/.Limit1AReceiverActivity`. Receiver verified `ClipData` count, `EXTRA_STREAM` count, SHA-256 byte hash of every received URI, and `SecurityException` on the ungranted sentinel URI.

| API | Coarse pass through | Binary-search boundary (`maxPass` / `firstFail`) | Repeat at `maxPass` & `firstFail` (2× each) | Raw `ActivityTaskManager` failure record (`logcat.txt`) | `ClipData`-only diagnostic at `firstFail` (no `EXTRA_STREAM`) |
|---:|---|---|---|---|---|
| 30 | `1,500` (`414,752` B); `2,000` (`552,752` B) failed (`NULL_RESULT`) | `1,871` (`517,148` B) / `1,872` (`517,424` B) | `1,871`: `0/2` pass (`NULL_RESULT`); `1,872`: `0/2` pass (`NULL_RESULT`) | `E JavaBinder: !!! FAILED BINDER TRANSACTION !!!` / `android.os.TransactionTooLargeException: data parcel size 519968..555572 bytes` | `1,872` (`210,376` B): **PASS** (`1872/1872` readable + hash match) |
| 33 | `1,500` (`456,788` B); `2,000` (`608,788` B) failed (`NULL_RESULT`) | `1,693` (`515,460` B) / `1,694` (`515,764` B, timed out in bsearch) | `1,693`: `2/2` pass; `1,694`: `2/2` pass (non-deterministic at ~516 KB; `1,702`–`2,000` failed) | `android.os.TransactionTooLargeException: data parcel size 518484..611508 bytes` | `1,694` (`217,576` B): **PASS** (`1694/1694` readable + hash match) |
| 35 | `2,000` (`488,792` B); `2,500` (`610,792` B) timed out | `2,061` (`503,676` B) / `2,062` (`503,920` B, `NULL_RESULT` in bsearch) | `2,061`: `2/2` pass; `2,062`: `2/2` pass (non-deterministic at ~504 KB; `2,125`–`2,500` timed out) | `android.os.TransactionTooLargeException: data parcel size 522088..613588 bytes` | `2,062` (`206,948` B): **PASS** (`2062/2062` readable + hash match) |

Key observations on Share:
1. **Silent failure in sender**: `startActivityForResult()` never threw in the sender; `system_server` logged `TransactionTooLargeException` when delivering `LaunchActivityItem` to the receiver and returned `RESULT_CANCELED` (`resultCode=0`, `data=null`) or timed out.
2. **Non-deterministic ceiling near ~504–518 KB**: Repeating `maxPass` and `firstFail` exposed shared-Binder-buffer jitter (e.g., `1,871` passed once then failed twice on API 30; `1,694` and `2,062` failed once then passed twice on API 33/35).
3. **API/ID-length variability**: Count ceilings differed (`~1,693` on API 33 vs `~1,871` on API 30 vs `~2,061` on API 35) because URI string lengths and Parcel framing differ across Android releases.
4. **Production overhead not yet included**: This probe sent directly to a known receiver without `Intent.createChooser` and without third-party target app limits (e.g. WhatsApp/Gmail/Samsung Share Sheet). Dropping `EXTRA_STREAM` halved parcel size, but third-party share targets often require `EXTRA_STREAM`.

## Phase 3 — Cross-UID native consent (approve & cancel), Move, and independent re-query

Clean synthetic fixture batch inserted per mutating case by `producer` (`SRC_REL_PATH=Pictures/AtlasLimit1ASrc/`); independent `receiver` UID constructed the MediaStore request and launched `startIntentSenderForResult`. `Limit1AProbe` observed the native `com.android.providers.media.module` dialog via `UiAutomation`, clicked `ALLOW` (`android:id/button1`) or `DENY` (`android:id/button2`), recorded `consentResultCode`, and independently re-queried every exact item plus the active sentinel.

| Operation & action | Counts tested | API 30 (`46565826846`) | API 33 (`46565826846`) | API 35 (`46565826846`) |
|---|---|---|---|---|
| **Trash — CANCEL** (`createTrashRequest`) | `3` | Native dialog (`DENY`), `resultCode=0`, `0/3` trashed, `3/3` active, sentinel active | Native dialog (`DENY`), `resultCode=0`, `0/3` trashed, `3/3` active, sentinel active | Native dialog (`DENY`), `resultCode=0`, `0/3` trashed, `3/3` active, sentinel active |
| **Trash — APPROVE** (`createTrashRequest`) | `3, 201, 501, 1000, 2000, 2001` | Native dialog (`ALLOW`), `resultCode=-1`, **100% trashed** (`active=0`, sentinel active; `2001` took `2.9s`) | Native dialog (`ALLOW`), `resultCode=-1`, **100% trashed** (`active=0`, sentinel active; `2001` took `3.1s`) | Native dialog (`ALLOW`), `resultCode=-1`, **100% trashed** (`active=0`, sentinel active; `2001` took `4.4s`) |
| **Favorite — CANCEL** (`createFavoriteRequest`) | `3` | **No dialog shown** (`dialog=NONE`); auto-approved `resultCode=-1`, `3/3` favorited, sentinel unfavorited | **No dialog shown** (`dialog=NONE`); auto-approved `resultCode=-1`, `3/3` favorited, sentinel unfavorited | **No dialog shown** (`dialog=NONE`); auto-approved `resultCode=-1`, `3/3` favorited, sentinel unfavorited |
| **Favorite — APPROVE** (`createFavoriteRequest`) | `3, 501, 1000, 2000, 2001` | **No dialog shown** (`dialog=NONE`); `resultCode=-1`, **100% favorited** (sentinel unfavorited; `2001` took `1.1s`) | **No dialog shown** (`dialog=NONE`); `resultCode=-1`, **100% favorited** (sentinel unfavorited; `2001` took `1.1s`) | **No dialog shown** (`dialog=NONE`); `resultCode=-1`, **100% favorited** (sentinel unfavorited; `2001` took `1.4s`) |
| **Write — CANCEL** (`createWriteRequest`) | `3` | Native dialog (`DENY`), `resultCode=0`, `3/3` in src; subsequent `update(RELATIVE_PATH)` threw `SecurityException` | Native dialog (`DENY`), `resultCode=0`, `3/3` in src; subsequent `update(RELATIVE_PATH)` threw `SecurityException` | Native dialog (`DENY`), `resultCode=0`, `3/3` in src; subsequent `update(RELATIVE_PATH)` threw `SecurityException` |
| **Move — APPROVE + `update(RELATIVE_PATH)`** | `3, 501, 1000, 2000, 2001` | Native dialog (`ALLOW`), `resultCode=-1`, `updated=n/n`, **100% in `Pictures/AtlasLimit1AMoveDest/`** (`inSrc=0`, sentinel in src; `2001` update `7.0s`) | Native dialog (`ALLOW`), `resultCode=-1`, `updated=n/n`, **100% in `Pictures/AtlasLimit1AMoveDest/`** (`inSrc=0`, sentinel in src; `2001` update `7.7s`) | Native dialog (`ALLOW`), `resultCode=-1`, `updated=n/n`, **100% in `Pictures/AtlasLimit1AMoveDest/`** (`inSrc=0`, sentinel in src; `2001` update `7.9s`) |

## Phase 4 — Actual Copy read/write/publish outcomes

Clean synthetic source rows copied to `Pictures/AtlasLimit1ACopyDest/` via `insert(IS_PENDING=1)` → stream bytes → byte-count check → `update(IS_PENDING=0)` (no write consent required).

| Count | API 30 (`46565826846`) | API 33 (`46565826846`) | API 35 (`46565826846`) |
|---:|---|---|---|
| 3 | `3/3` copied (`0` failed, `29ms`), dest active + `sizeMatch=3` + hash match, src & sentinel unchanged | `3/3` copied (`0` failed, `30ms`), dest active + `sizeMatch=3` + hash match, src & sentinel unchanged | `3/3` copied (`0` failed, `41ms`), dest active + `sizeMatch=3` + hash match, src & sentinel unchanged |
| 501 | `501/501` copied (`0` failed, `4.8s`), dest active + `sizeMatch=501` + hash match, src & sentinel unchanged | `501/501` copied (`0` failed, `5.7s`), dest active + `sizeMatch=501` + hash match, src & sentinel unchanged | `501/501` copied (`0` failed, `5.8s`), dest active + `sizeMatch=501` + hash match, src & sentinel unchanged |

## Unknowns and unmeasured conditions

| Condition | Status / limitation |
|---|---|
| Android 16 (API 36 / BAKLAVA) 2,000-URI cap | **Unknown / untested.** `media-probe-ci.yml` covers API 30, 33, 35 only. Docs state a 2,000-URI hard limit on BAKLAVA+; Strategy should not set any single MediaStore round above `2,000` without API 36 proof. |
| Share via `Intent.createChooser` & real third-party receivers | **Unknown.** Measured `~1,693`–`2,061` is direct receiver-only on short synthetic URIs; chooser wrapping, longer URIs, and target app limits will be lower. No universal safe Share cap can be guaranteed from one synthetic receiver. |
| OEM / Samsung MediaProvider Favorite prompt | **Unknown.** AOSP API 30/33/35 auto-approved `createFavoriteRequest` with no dialog; Samsung One UI / physical S24+ may prompt and must still support cancel/retry. |
| Large real-file Copy I/O (multi-MB photos/videos) | **Unknown.** Phase 4 proved MediaStore row/publish scaling at `501` items on 248-byte synthetic JPEGs, not multi-GB storage pressure or thermal throttling. |
| Physical Samsung Galaxy S24+ | **Not tested** (no owner device or private media used). |

## Reproducible command

On a disposable API 30, 33, or 35 emulator with `app-debug.apk`, `producer.apk`, and `receiver.apk` built by `scripts/media-probe-ci/build.sh` and installed without `-g`:
```sh
bash scripts/media-probe-ci/run.sh
```
In CI, `media-probe-ci.yml` runs on PR changes under `scripts/media-probe-ci/**` or via `workflow_dispatch` on the exact branch; inspect `media-probe-evidence/limit1a-instrumentation.txt`, `instrumentation.txt`, `logcat.txt`, `image.properties`, and `source.txt`.

## Proposed states (reconciled against measured evidence; not screenshots)

The 36 isolated SVGs under `limit1-preflight/` remain **proposed design artifacts**, not measured UI screenshots. Each uses a 1080×2340 canvas (360×780 logical space), current selection bar / Quiet Frame tokens, 48+ dp touch areas, 40 dp bottom / 32 dp top insets, TalkBack order (count → exit → thumbnails → message → actions), and no imitation of native OS dialogs.

Reconciliation with the API 30/33/35 measurements:
- **Trash / Move (`consent-boundary`, `progress`, `cancel-partial`, `provider-failure`, `success`, `retry`)**: Confirmed aligned. Native MediaProvider consent dialogs reliably appeared for cross-UID Trash and Move (`createWriteRequest`) across API 30/33/35 and cleanly honored `DENY` with `RESULT_CANCELED` and zero mutations. Multi-round framing should stay at or below the documented BAKLAVA 2,000-URI ceiling (exact round size to be settled by Strategy in `#1196`, coordinated with `#1260` on the shared Trash path).
- **Favorite**: Because AOSP API 30/33/35 auto-approved `createFavoriteRequest` without showing a dialog, implementation must not assume every round pauses on a visible consent sheet, while keeping `cancel-partial` / `retry` handling intact in case an OEM or newer Android version prompts.
- **Share (`over-cap`, `share-unavailable`)**: Confirmed essential. Because `ACTION_SEND_MULTIPLE` fails silently inside `system_server` (`TransactionTooLargeException`) near ~504–518 KB parcel size with non-deterministic jitter and unknown third-party target limits, the share-unavailable reason must stay visible before tapping rather than relying on a sender-side exception.
- **Copy**: Confirmed no native consent dialog is required; determinate `progress`, `cancel-partial`, and `retry` frames apply directly.

| State | Light | Dark | Light 200% | Dark 200% | Annotation |
|---|---|---|---|---|---|
| over-cap | [frame](limit1-preflight/over-cap-light.svg) | [frame](limit1-preflight/over-cap-dark.svg) | [frame](limit1-preflight/over-cap-light-large.svg) | [frame](limit1-preflight/over-cap-dark-large.svg) | Selection stays intact; illustrative count only until `#1196` settles policy. |
| share-unavailable | [frame](limit1-preflight/share-unavailable-light.svg) | [frame](limit1-preflight/share-unavailable-dark.svg) | [frame](limit1-preflight/share-unavailable-light-large.svg) | [frame](limit1-preflight/share-unavailable-dark-large.svg) | Reason visible before tapping; guards against silent `ActivityTaskManager` Binder drop. |
| consent-boundary | [frame](limit1-preflight/consent-boundary-light.svg) | [frame](limit1-preflight/consent-boundary-dark.svg) | [frame](limit1-preflight/consent-boundary-light-large.svg) | [frame](limit1-preflight/consent-boundary-dark-large.svg) | Only Atlas handoff shown; not a native-dialog screenshot. |
| progress | [frame](limit1-preflight/progress-light.svg) | [frame](limit1-preflight/progress-dark.svg) | [frame](limit1-preflight/progress-light-large.svg) | [frame](limit1-preflight/progress-dark-large.svg) | Only confirmed results count; illustrative round size. |
| cancel-partial | [frame](limit1-preflight/cancel-partial-light.svg) | [frame](limit1-preflight/cancel-partial-dark.svg) | [frame](limit1-preflight/cancel-partial-light-large.svg) | [frame](limit1-preflight/cancel-partial-dark-large.svg) | Earlier successes remain; cancel is not rollback. |
| provider-failure | [frame](limit1-preflight/provider-failure-light.svg) | [frame](limit1-preflight/provider-failure-dark.svg) | [frame](limit1-preflight/provider-failure-light-large.svg) | [frame](limit1-preflight/provider-failure-dark-large.svg) | Unknown outcome is not silently treated as failure or success. |
| success | [frame](limit1-preflight/success-light.svg) | [frame](limit1-preflight/success-dark.svg) | [frame](limit1-preflight/success-light-large.svg) | [frame](limit1-preflight/success-dark-large.svg) | Only independent re-query establishes completion. |
| empty | [frame](limit1-preflight/empty-light.svg) | [frame](limit1-preflight/empty-dark.svg) | [frame](limit1-preflight/empty-light-large.svg) | [frame](limit1-preflight/empty-dark-large.svg) | No provider request. |
| retry | [frame](limit1-preflight/retry-light.svg) | [frame](limit1-preflight/retry-dark.svg) | [frame](limit1-preflight/retry-light-large.svg) | [frame](limit1-preflight/retry-dark-large.svg) | Retry only independently verified outstanding items. |

## Exit

All LIMIT-1A synthetic capability evidence for API 30, 33, and 35 is recorded with exact-head artifacts and zero production changes. Parent `#1196` remains held until Strategy reviews this evidence, settles production batch policy / round sizes (coordinated with `#1260` on shared Trash), and routes independent design preflight. Rollback: plain revert.
