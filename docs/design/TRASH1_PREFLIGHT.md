# TRASH-1A — synthetic capability probe and proposed pre-build frames

Parent [#1188](https://github.com/LPStruiksma/atlas-gallery/issues/1188); evidence unit [#1260](https://github.com/LPStruiksma/atlas-gallery/issues/1260). **Checkpoint, not an acceptance receipt.** Nothing ships to Atlas and none of these frames are implementation screenshots. No owner media, permission changes or production behavior changes.

## Provider evidence matrix (not accepted)

Official API reference: [MediaStore](https://developer.android.com/reference/android/provider/MediaStore) (API 30 adds trash/delete requests and the trashed-match argument), [shared media](https://developer.android.com/training/data-storage/shared/media) (ownership affects access and modification consent). These are platform contracts, not observed provider behavior. [Samsung Gallery Trash help](https://www.samsung.com/ca/support/mobile-devices/use-the-trash-feature-of-the-gallery-app-on-your-samsung-galaxy-device/) describes viewing, restoring and deleting Gallery items; Atlas layout follows [Quiet Frame](QUIET_FRAME.md) and [One Atlas](ONE_ATLAS.md), not Samsung's UI. Do not copy a fixed retention period: derive display from actual expiry when known.

| API | Grants | Atlas-owned photo/video | Independent owner photo/video | Native approval/cancel | Evidence |
|---|---|---|---|---|---|
| 29 | legacy read / denied | unverified; API absence check only | unverified | API unavailable by contract | no run |
| 30 | legacy read / denied | unverified | unverified | unverified | no workflow input |
| 33 | full / denied | unverified | unverified | unverified | no workflow input |
| 34 | full / selected / denied | unverified | unverified | unverified | manual workflow input exists; no run |
| 35 | actual grant logged by probe | unverified | unverified | request construction only; outcome unverified | first exact-head run failed in cleanup; see below |
| 36 | full / selected / denied | unverified | unverified | unverified | SDK compile is not emulator coverage |

Probe: `app/src/androidTest/java/nl/atlas/gallery/TrashCapabilityProbeTest.kt`. It checks emulator identity before inserting three uniquely named rows: an active sentinel, a photo and a video. No shell identity adoption; logs actual Atlas UID/package and grants, exact fixture ID-scoped collection queries (default, MATCH_ONLY, MATCH_INCLUDE), row owner, trashed state and expiry, read/decode results, direct own-row restore and deletion, request construction, errors and cleanup. Native request construction and discarding an unlaunched pending intent do **not** prove cancellation or approval. No attempt to claim independent ownership using a different directory or instrumentation context. Null expiry is recorded if observed; already-expired provider behavior is not covered.

Reproduce on a disposable emulator (never a physical device) with matching APKs and actual grants:

```sh
gradle :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=nl.atlas.gallery.TrashCapabilityProbeTest --no-daemon
adb logcat -d -s ATLAS_TRASH1260:I
```

For standard exact-head CI, Review requests `emulator:run` after code pass; existing trigger hardcodes API 35. The build workflow exposes 34/35 manually, no 29/30/33/36. No new recurring job. Verify that raw probe lines survive in the instrumentation output; if not, coordinate a narrow harness change to retain this tag. CI not executed by this connector seat.

**API 35 first run:** [shard 0 log](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46346915852/job/141613408092), head `8033a575f5c79baf251476272814172569207f1b`, failed in `ownPhotoAndVideoTrashLifecycle`: `Synthetic cleanup failed: java.lang.SecurityException: nl.atlas.gallery has no access to content://media/external_primary/images/media/1000006286`. [Shard 0 evidence artifact](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46346915852/artifacts/15346381061) retains the run output. The original code attempted cleanup even after a successful exact-URI permanent delete. The correction records only a one-row direct delete as terminal and does not issue a second delete for that URI; every other created URI still receives cleanup, and cleanup errors still fail the test. This is a source-based diagnosis, not a confirmed provider cause; the corrected head must execute the probe and retain its raw trace before making any lifecycle claim. The URI is an ID of a newly inserted disposable emulator fixture, not owner media. <!-- guard: allow-public -->

**Follow-up required before #1260 completion:** independent fixture producer (separate process/UID with asserted owner, not merely a different path), native restore/delete cancel and approval with explicit exact URI requests and result reconciliation, dedicated grant transitions (permission revoke kills target process), API 29 existing-behavior check, API 30/33 and 34/35 grant matrix, API 36 if supported, null/expired observations, exact-run evidence on parent. Strategy should coordinate these narrowly rather than expand production manifest/CI authority.

## Proposed state frames

Each SVG is a standalone 1080×2340 synthetic concept with fictional thumbnails, no real data. Insets are illustrative: top status bar and bottom navigation zone reserved; 48 dp targets at S24+ scale are represented by 144 px action height. Funnel font family names are requested, browser fallback is possible; typography, contrast, actual insets and accessibility still need independent visual review. The sketches use Quiet Frame light/dark tokens, held-sphere selection, and a distinct Android-owned consent boundary. No claim that these are device renders.

| Frame | Annotation / interaction contract |
|---|---|
| [Loading](trash-1-preflight/loading.svg) | No empty claim while loading; Back returns to Collections. |
| [True empty](trash-1-preflight/empty.svg) | Only show true empty when visibility is established. |
| [Limited access](trash-1-preflight/limited.svg) | Access may hide items; review access, never imply complete emptiness. |
| [Provider error](trash-1-preflight/error.svg) | Retry reloads; preserve Back. |
| [Few items](trash-1-preflight/few.svg) | Photo and video thumbnails; per-row expiry only if known. |
| [Many items](trash-1-preflight/many.svg) | Scroll grid; no destructive action from scrolling. |
| [Video preview](trash-1-preflight/preview.svg) | Video play/preview; Back preserves Trash context; restore/delete target only this item. |
| [Selected items](trash-1-preflight/selection.svg) | Held-sphere halo, selected count, restore/delete at bottom; Back clears selection first. |
| [Empty confirmation](trash-1-preflight/empty-scope.svg) | Confirm exact visible eligible count; do not imply inaccessible items will be removed. |
| [Native consent boundary](trash-1-preflight/native-consent.svg) | Illustrative placeholder only; Android owns wording, result and dismissal. Cancel changes nothing. |
| [Cancelled outcome](trash-1-preflight/cancelled.svg) | Requery after cancellation; retain rows. |
| [Partial outcome](trash-1-preflight/partial.svg) | Requery; distinguish successes from remaining items, never report all succeeded. |
| [Unknown expiry](trash-1-preflight/unknown-expiry.svg) | Unknown is not zero days; do not promise lifetime. |
| [Dark theme](trash-1-preflight/dark.svg) | Quiet Frame dark ground, readable ink and lapis. |
| [200% font](trash-1-preflight/large-text.svg) | Illustrative 200% font wrapping; full screen must scroll when necessary. |
| [TalkBack and safe back](trash-1-preflight/talkback.svg) | Focus order: Back, heading/count, row-by-row (type, expiry, selected), Restore, Delete; announce changed count; Back clears selection, then returns to Collections. No gesture-only actions. |

**Not yet validated:** browser rendering and independent frame review; actual Android TalkBack/insets and font scaling belong to later implementation evidence. Parent remains blocked on this evidence unit until the provider matrix and design preflight are complete.
