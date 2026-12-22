# TRASH-1A — synthetic capability probe and proposed pre-build frames

Parent [#1188](https://github.com/LPStruiksma/atlas-gallery/issues/1188); evidence unit [#1260](https://github.com/LPStruiksma/atlas-gallery/issues/1260). **Checkpoint, not an acceptance receipt.** Frames redrawn 2026-12-13 for spec rev 3 (see below); the evidence matrix is unchanged apart from the #1699 note. Nothing ships to Atlas and none of these frames are implementation screenshots. No owner media, permission changes or production behavior changes.

## Provider evidence matrix (not accepted)

Official API reference: [MediaStore](https://developer.android.com/reference/android/provider/MediaStore) (API 30 adds trash/delete requests and the trashed-match argument), [shared media](https://developer.android.com/training/data-storage/shared/media) (ownership affects access and modification consent). These are platform contracts, not observed provider behavior. [Samsung Gallery Trash help](https://www.samsung.com/ca/support/mobile-devices/use-the-trash-feature-of-the-gallery-app-on-your-samsung-galaxy-device/) describes viewing, restoring and deleting Gallery items; Atlas layout follows [Quiet Frame](QUIET_FRAME.md) and [One Atlas](ONE_ATLAS.md), not Samsung's UI. Do not copy a fixed retention period: derive display from actual expiry when known.

| API | Grants | Atlas-owned photo/video | Independent owner photo/video | Native approval/cancel | Evidence |
|---|---|---|---|---|---|
| 29 | legacy read / denied | unverified; API absence check only | unverified | API unavailable by contract | no run |
| 30 | legacy read / denied | unverified | unverified | unverified | no workflow input |
| 33 | full / denied | unverified | unverified | unverified | no workflow input |
| 34 | full / selected / denied | unverified | unverified | unverified | manual workflow input exists; no run |
| 35 | actual grant logged by probe | observed: one synthetic photo and one video, direct trash, restore, re-trash, delete, active sentinel untouched ([#1699 receipt](https://github.com/LPStruiksma/atlas-gallery/pull/1699#issuecomment-7551477221)) | unverified | unverified: `PendingIntent.cancel()` refused with `SecurityException: Permission Denial: cancelIntentSender()` | [run 48289114027](https://github.com/LPStruiksma/atlas-gallery/actions/runs/48289114027) |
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

## Pre-build frames (spec rev 3: One Atlas structure + Editorial look)

Redrawn for the design preflight [B1-B6](https://github.com/LPStruiksma/atlas-gallery/issues/1188#issuecomment-7681451013) against [spec rev 3](https://github.com/LPStruiksma/atlas-gallery/issues/1188#issuecomment-7682242476). Drawn concepts, not device renders. Source: [`trash-1-preflight/make_frames.py`](trash-1-preflight/make_frames.py) + [`render.js`](trash-1-preflight/render.js), built on the ORG-LIVE generator (PR #1917, passed on C): Funnel fonts measured from the app's TTFs, phone 360 × 780 dp at 3× (S24+ 1080 × 2340), notes column right, magenta = annotation only (callouts, dashed real-size targets, hatched insets).

Start with the overviews: [light](trash-1-preflight/00-overview-light.jpg), [dark](trash-1-preflight/00-overview-dark.jpg), [200 % font](trash-1-preflight/00-overview-font200.jpg). Every sheet is in [`trash-1-preflight/frames/`](trash-1-preflight/frames/) as `<state>-<light|dark>[-font200].png` (with its SVG): 18 states × light and dark, plus 10 states × light and dark at 200 % = 56 sheets.

| # | State | Answers | 200 % |
|---|---|---|---|
| [01](trash-1-preflight/frames/01-entry-light.png) | Entry: Collections, "Look after your library" band, Trash row pressed, slab with Collections lit | B2 | [yes](trash-1-preflight/frames/01-entry-light-font200.png) |
| [02](trash-1-preflight/frames/02-loading-light.png) | Loading (held-sphere arc, no count, no Empty) | | |
| [03](trash-1-preflight/frames/03-empty-light.png) | Confirmed empty: "Trash is empty." only, shared empty state | B5 | [yes](trash-1-preflight/frames/03-empty-light-font200.png) |
| [04](trash-1-preflight/frames/04-limited-light.png) | Limited access: disclosure, Choose more photos, Empty names the visible count | | [yes](trash-1-preflight/frames/04-limited-light-font200.png) |
| [05](trash-1-preflight/frames/05-error-light.png) | Query error with the real reason and Retry | | [yes](trash-1-preflight/frames/05-error-light-font200.png) |
| [06](trash-1-preflight/frames/06-few-light.png) | Few items: Editorial head, "Empty Trash, 5 items", sections by expiry | B1, B4 | [yes: populated grid with slab](trash-1-preflight/frames/06-few-light-font200.png) |
| [07](trash-1-preflight/frames/07-many-light.png) | Many items (214) | B1 | |
| [08](trash-1-preflight/frames/08-preview-photo-light.png) | Photo preview: Editorial viewer, details sheet, Restore, Delete forever | non-blocking note | [yes](trash-1-preflight/frames/08-preview-photo-light-font200.png) |
| [09](trash-1-preflight/frames/09-preview-video-light.png) | Video preview | | |
| [10](trash-1-preflight/frames/10-selected-light.png) | Selection: cross, "2 selected", held spheres, Restore + "Delete forever, 2" | B3, B4, B5 | [yes: selection](trash-1-preflight/frames/10-selected-light-font200.png) |
| [11](trash-1-preflight/frames/11-bulk-scope-light.png) | Explicit bulk scope: 2.346 selected, "Delete forever, 2.346" | | |
| [12](trash-1-preflight/frames/12-consent-light.png) | Android consent, labelled on the frame as a placeholder | B4, non-blocking note | |
| [13](trash-1-preflight/frames/13-cancelled-light.png) | Cancelled: "Cancelled. Everything is still in Trash." | B5 | [yes](trash-1-preflight/frames/13-cancelled-light-font200.png) |
| [14](trash-1-preflight/frames/14-continue-light.png) | Continuation after the first 2.000: "Delete forever, 346" | | [yes](trash-1-preflight/frames/14-continue-light-font200.png) |
| [15](trash-1-preflight/frames/15-partial-light.png) | Partial result with the provider reason, "Restore again, 2 items" | | [yes](trash-1-preflight/frames/15-partial-light-font200.png) |
| [16](trash-1-preflight/frames/16-restored-light.png) | Restored: "3 restored to Camera." | | |
| [17](trash-1-preflight/frames/17-unknown-expiry-light.png) | Unknown expiry: "Deletion date unavailable" section | B5 | |
| [18](trash-1-preflight/frames/18-talkback-light.png) | TalkBack focus order | | |

### How each finding is answered

- **B1 look.** Paper `#FBFBF8` / black ground; "Trash" in Funnel Display 700 52/54 sp ink with the count on its baseline (Display 500 22 sp ink-secondary); a 1 dp rule closes the head; lapis only on the slab, the selection spheres and the one primary action per screen (Restore, Choose more photos, Retry). Tiles are Lorem Picsum stock (Unsplash licence) at real shapes, 2 dp gaps, 4 dp radius, and the same items keep the same section and type (photo or video, with a duration badge) on every frame. No drawn mountains.
- **B2 entry.** Trash is a place, so it is a row on Collections, never a menu item. `CollectionsLanding.kt` already renders a Hidden row after its sections; TRASH-1 adds the Trash row there (API 30+; API 29 shows none). When ONE-5 #1219 lands, the same row moves into its "Look after your library" band unchanged, which is what frame 01 draws. The slab stays visible with Collections lit on the entry and on every Trash page frame (hidden only while selecting, where the selection bar takes its place, and in the viewer).
- **B3 selection.** Held sphere, lapis with a 2 dp white halo, no tick; unchosen tiles show a white ring. Select is a task, so the header has a cross.
- **B4 one confirmation.** "Empty Trash, N items" and "Delete forever, N" name the exact count on the control, freeze that URI set at the tap and go straight to Android consent. No Atlas dialog.
- **B5 copy.** "Delete forever" (QUICK-1 `MediaAction.DELETE_FOREVER`), "Deleted for good in N days", "Deletion date unavailable", "Cancelled. Everything is still in Trash.", "Trash is empty." with no explainer.
- **B6 200 %.** Populated grid with the slab (06) and a selection with its bar (10), both with insets, plus eight more states. Headline about 73 sp; all text scales; slab labels and video durations cap at 150 %; two-button bars stack full width.

**Design choices Review may challenge:** expiry is a section title (newest first) instead of a line under every tile; Trash has no hero photo; "Empty Trash" sits in the head, out of the thumb zone, while the selection actions are in it; the selection title uses the Editorial sub-screen size (32/36 sp) so the count never wraps; the Trash selection bar is two named buttons (ONE_ATLAS Trash set: Restore, Delete forever, nothing in More) instead of the shared icon bar, because an irreversible action should read as words. Conformance row: "Collections home, Trash, Hidden, Favourites, Settings gear" ([CONFORMANCE.md](CONFORMANCE.md)).

**Not shown, by design:** API 29 (no Trash row, current behaviour unchanged). **Still unverified** (not a design question): native approve and cancel results, other API/grant combinations, independent-owner rows and expiry, per the matrix above.
