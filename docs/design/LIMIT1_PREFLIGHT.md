# LIMIT-1A — large-selection evidence checkpoint (#1290)

Status: **UNMEASURED checkpoint**. No production policy or UI changes. No local Android execution. All runtime cells require exact-head CI and raw test output; passing the test means the observer ran, not that any provider size is safe.

## Current-main policy versus Android

Source: [GalleryBatchSelection.kt](../../app/src/main/java/nl/atlas/gallery/featureorganization/GalleryBatchSelection.kt), [BatchSelectionPolicy.kt](../../app/src/main/java/nl/atlas/gallery/featureorganization/BatchSelectionPolicy.kt), [BatchTransferGate.kt](../../app/src/main/java/nl/atlas/gallery/featureorganization/BatchTransferGate.kt). Current selection policy disables Trash above 200 and Share above 500; Copy/Move's host gate refuses above 500 even though the presentation policy can show them enabled. This is source evidence, with a synthetic runtime policy test pending. It is not a measured platform limit.

Android [MediaStore reference](https://developer.android.com/reference/android/provider/MediaStore) documents a 2,000-URI maximum per request for apps targeting BAKLAVA and higher. It does not establish that earlier system images implement that bound. The [TransactionTooLargeException reference](https://developer.android.com/reference/android/os/TransactionTooLargeException) describes a shared 1 MB Binder transaction buffer, not a per-intent safe URI count.

## Reproducible matrix

`LargeSelectionCapabilityProbeTest` uses current target context, prints actual API, target SDK, image identity, UID/package and grants. On disposable emulators only, it inserts uniquely named, independently readable synthetic PNGs, validates ownership and active state, grows a distinct URI list to each requested size, constructs each request without sending or canceling it, records the returned token's creator package/UID and `launch=NOT_LAUNCHED`, lets the local reference go out of scope, re-queries the active sentinel and each fixture row, and cleans only exact returned URIs in finally. Reuses fixtures only across nonmutating construction cases. Setup/cleanup failures fail the test and retain trace; request errors are recorded as observations. No permission changes. No real photos. No simulated consent.

Run on the already-authorized disposable emulator with test APK installed:
```sh
adb shell am instrument -w -r -e class nl.atlas.gallery.LargeSelectionCapabilityProbeTest nl.atlas.gallery.test/androidx.test.runner.AndroidJUnitRunner
```
For CI use the normal PR build and independent Review's `emulator:run` label. Inspect exact-head API35 instrumentation status, logs and shard artifacts for `ATLAS_LIMIT1290`; missing rows are not passes. Run links pending. API30/33 not offered by main build-apk workflow (34/35 only, label uses 35). #1129 is separate proof work, not an available LIMIT1 route. Do not edit that branch or #1266.

| Distinct valid URIs | API30 T/F/W | API33 T/F/W | API35 T/F/W |
|---:|---|---|---|
| 200 | not run | not run | pending |
| 201 | not run | not run | pending |
| 500 | not run | not run | pending |
| 501 | not run | not run | pending |
| 1000 | not run | not run | pending |
| 2000 | not run | not run | pending |
| 2001 | not run | not run | pending |
| 5000 | not run | not run | pending |

T/F/W = createTrashRequest / createFavoriteRequest / createWriteRequest. For every cell record request returned with creator package/UID or exact exception/trace, and `launch=NOT_LAUNCHED`; dropping a local reference is not cancellation of a provider-owned token. Native launch, native approve/cancel and independently queried mutation result are **NOT RUN** on every row in this checkpoint. The post-query active rows are a nonmutation control, not consent evidence. Ownership is Atlas-created only. Do not infer cross-app access. No per-operation/API safe round size can be asserted.

| Missing measurement | Status / next |
|---|---|
| Other-app ownership and native approval/cancel | Unknown; distinct fixture producer and clean state for every mutating round; re-query all exact rows and sentinel |
| Share ACTION_SEND_MULTIPLE + ClipData | Unknown; existing test recipient only finishes after JSON ACTION_SEND, never verifies image URI reads. Need independent receiver with count/read checks, repeat adjacent boundary and report image/receiver variance |
| Copy/Move | Unknown; actual copy/write/read outcomes required, separate from write-request construction |
| API30/33 | Unknown; propose one shared narrow disposable capability route with #1260, separately classified by Strategy; no protected changes bundled |
| API35 exact-head logs and artifacts | Pending; link job and fill measured cells on completion |
| Physical S24+ | Not tested; no owner data or device |

## Proposed states (not screenshots)

Isolated SVGs use the current selection count/exit and Quiet Frame palette, sphere and lower action area. Each file has 1080×2340 canvas; 360×780 logical coordinate space. Font fallback means actual Funnel text metrics and 200% scaling need runtime review. Proposed counts (501, 200, 301) are examples, not evidence or policy. Native consent is represented only by the preceding Atlas handoff; no imitation of OS UI. Buttons have proposed 48+ dp touch areas; bottom inset 40 dp; top inset 32 dp. At 200%, actions wrap and remain in the lower half where feasible; verify scroll/focus and clipping in implementation. TalkBack order: selection count, exit, selected thumbnails (selected state), state message, actions; announce progress on confirmed changes and preserve focus after OS return. Back before consent exits without mutation; during operation cancel remaining only; no claim that cancel undoes completed work. Exact reach/insets/TalkBack are not tested.

| State | Light | Dark | Light 200% | Dark 200% | Annotation |
|---|---|---|---|---|---|
| over-cap | [frame](limit1-preflight/over-cap-light.svg) | [frame](limit1-preflight/over-cap-dark.svg) | [frame](limit1-preflight/over-cap-light-large.svg) | [frame](limit1-preflight/over-cap-dark-large.svg) | Selection stays intact; no cap is approved. |
| share-unavailable | [frame](limit1-preflight/share-unavailable-light.svg) | [frame](limit1-preflight/share-unavailable-dark.svg) | [frame](limit1-preflight/share-unavailable-light-large.svg) | [frame](limit1-preflight/share-unavailable-dark-large.svg) | Reason visible before tapping; no claim of safe transport. |
| consent-boundary | [frame](limit1-preflight/consent-boundary-light.svg) | [frame](limit1-preflight/consent-boundary-dark.svg) | [frame](limit1-preflight/consent-boundary-light-large.svg) | [frame](limit1-preflight/consent-boundary-dark-large.svg) | Only Atlas handoff shown; not a native-dialog screenshot. |
| progress | [frame](limit1-preflight/progress-light.svg) | [frame](limit1-preflight/progress-dark.svg) | [frame](limit1-preflight/progress-light-large.svg) | [frame](limit1-preflight/progress-dark-large.svg) | Only confirmed results count; illustrative round size. |
| cancel-partial | [frame](limit1-preflight/cancel-partial-light.svg) | [frame](limit1-preflight/cancel-partial-dark.svg) | [frame](limit1-preflight/cancel-partial-light-large.svg) | [frame](limit1-preflight/cancel-partial-dark-large.svg) | Earlier successes remain; cancel is not rollback. |
| provider-failure | [frame](limit1-preflight/provider-failure-light.svg) | [frame](limit1-preflight/provider-failure-dark.svg) | [frame](limit1-preflight/provider-failure-light-large.svg) | [frame](limit1-preflight/provider-failure-dark-large.svg) | Unknown outcome is not silently treated as failure or success. |
| success | [frame](limit1-preflight/success-light.svg) | [frame](limit1-preflight/success-dark.svg) | [frame](limit1-preflight/success-light-large.svg) | [frame](limit1-preflight/success-dark-large.svg) | Only re-query can establish completion. |
| empty | [frame](limit1-preflight/empty-light.svg) | [frame](limit1-preflight/empty-dark.svg) | [frame](limit1-preflight/empty-light-large.svg) | [frame](limit1-preflight/empty-dark-large.svg) | No provider request. |
| retry | [frame](limit1-preflight/retry-light.svg) | [frame](limit1-preflight/retry-dark.svg) | [frame](limit1-preflight/retry-light-large.svg) | [frame](limit1-preflight/retry-dark-large.svg) | Retry only independently verified outstanding items. |

## Exit

Checkpoint only: Refs #1290, not Closes. Independent Review to inspect the probe and trigger exact-head API35; return #1290 to Strategy with missing matrix and shared route proposal. Keep parent #1196 open; do not approve batch limits or ship UI. Rollback plain revert.
