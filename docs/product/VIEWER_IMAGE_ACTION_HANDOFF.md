# Viewer image actions: wallpaper and copy boundary (SHARE-1BC-H)

Status: **wired into the viewer More menu by [#1127](https://github.com/LPStruiksma/atlas-gallery/issues/1127) (SHARE-1BC).** Helper unit [#1153](https://github.com/LPStruiksma/atlas-gallery/issues/1153). Call site: `ViewerMoreMenu.kt` (menu, eligibility, outcome → dialog) and the More block in `GalleryViewer.kt`.

Code: `app/src/main/java/nl/atlas/gallery/ViewerImageActionHandoff.kt`.
Tests: `app/src/test/.../ViewerImageActionHandoffTest.kt` (JVM decisions) and `app/src/androidTest/.../ViewerImageActionHandoffTest.kt` (real `ContentResolver` on one synthetic PNG the test inserts and deletes).

## What a caller gets

Two actions, decided separately: B (`WALLPAPER`, "Set as wallpaper") and C (`CLIPBOARD`, "Copy").

1. `eligibility(action, access, item, provider)` for what the viewer shows now. It returns `Eligible(selection)`, `Refused(ACCESS | VIDEO | URI | TYPE)` or `Unreadable`.
2. On an explicit tap, `launchWallpaper(activity, selection, access, item)` or `copyToClipboard(context, selection, access, item)` with the **current** access and item. Each re-runs every check and makes at most one platform call.

| Outcome | Meaning | Platform call made |
|---|---|---|
| `STARTED_UNCONFIRMED` | `startActivity` returned. Not proof a wallpaper was set. | yes |
| `COPIED` | `setPrimaryClip` returned. Not proof of any paste. | yes |
| `STALE` | The current item or access is not the one selected. Dismiss quietly. | no |
| `UNSUPPORTED` | Not, or no longer, an eligible access, URI or type, or the type changed since eligibility. | no |
| `UNREADABLE` | The current item no longer opens for read, or the launch was refused with `SecurityException`. Show an error. | no, or refused |
| `MISSING_HANDLER` | The direct launch threw `ActivityNotFoundException`. | refused |
| `CLIPBOARD_UNAVAILABLE` | No clipboard service. Refused before any write. | no |
| `CLIPBOARD_UNCONFIRMED` | `setPrimaryClip` threw. Whether the clip changed is unknown; don't claim success or "unchanged". | attempted |

## Eligibility, for each action on its own

- Access is `ViewerAccess.LIBRARY` (the existing enum in `GalleryViewer.kt`). `EXTERNAL` and `SECURE` never qualify.
- `MediaRecord.isVideo` is false. A video is refused whatever the provider says its type is.
- The URI is exactly `content://media/<volume>/images/media/<id>`, the shape `GalleryRepository` builds, and `<id>` equals the record's id. Refused: other authorities (documents, `FileProvider`, other apps), collections, `file://` and paths, video or `file` tables, thumbnails, query or fragment, user id or port in the authority, upper case. Other authorities stay unsupported until proven safe; there is no caller-grant route out of `EXTERNAL` or `SECURE`.
- The item opens for read (`openAssetFileDescriptor(uri, "r")`, closed at once, no bytes kept). Denied, missing or failing → `Unreadable`.
- `ContentResolver.getType` on that exact URI returns one of the action's allowlisted types. A failing lookup → `Unreadable`.

Initial allowlists (separate constants, equal today): `image/jpeg`, `image/png`, `image/webp`, `image/heif`, `image/heic`, `image/avif`. The match is exact: null, empty, `image/*`, `*/*`, `video/*`, `image/x-foo`, `image/gif`, upper case, parameters or spaces are all refused. There is no filename inference and no model MIME field (`MediaRecord` has none).

A provider's type is what MediaStore recorded. It is not proof of the bytes' format, nor that the receiving app can decode it.

## B: wallpaper

One implicit `Intent.ACTION_ATTACH_DATA`, launched directly from an `Activity`:

- `setDataAndType(uri, type)` with the exact selected URI and the validated concrete type;
- `ClipData` with that one URI and a description naming only that type;
- `FLAG_GRANT_READ_URI_PERMISSION` only. No write, persistable or prefix grant, and no new-task flag.

Not done: no chooser wrapper, no explicit package or component, no `queryIntentActivities` or `resolveActivity` preflight. The manifest has no `<queries>`, so package visibility would hide real handlers. Android shows its resolver or uses an existing default handler. The temporary read grant reaches whichever app the user or that default picks.

**Departure from the parent design.** #1127's design asked for a chooser. A chooser never throws `ActivityNotFoundException`, so a typed missing-handler result is impossible behind one. This unit launches directly instead. Before any viewer wiring, #1127 must reconcile this and get a matching design review of the affected flow.

## C: copy

`ClipboardManager.setPrimaryClip` with one `ClipData.Item(uri)` and a `ClipDescription` naming only the concrete type. No grant flag is added.

The platform mechanism is the clipboard service's own: when an app reads the primary clip, the system grants that reader temporary read access to its content URIs, provided the source app could grant it. MediaStore allows this for items ATLAS can read. Consequences, stated plainly:

- that access can outlast the viewer: it lasts until the clip is replaced or cleared;
- any eligible paste target, and the keyboard, may read it;
- ATLAS cannot control what a recipient keeps after it reads the photo.

On API 33+ the description carries `ClipDescription.EXTRA_IS_SENSITIVE`, so the system "copied" preview does not show the photo. This hides a preview; it is not access control.

The helper never reads, inspects or restores the previous clip, and never retries silently or automatically.

## What the tests prove, and what they don't

Proven, JVM: allowlists; null, wildcard, non-image, off-list and malformed types; access, video and URI refusals with no provider call; denied read and failing lookup; stale item or access with no provider call; changed type at activation; each action decided on its own; the exception → outcome mapping; no platform call on stale, unsupported or unreadable; a source guard against chooser, handler lookup, explicit target, broad grants, new-task launch, logging, clipboard reads and bitmap export.

Proven, instrumented (Review's `emulator:run`): a real `getType` on a synthetic owned PNG makes both actions eligible on their own; the exact intent (action, data, type, matching `ClipData` URI and type, read flag only, no component, package, selector or chooser extra); the exact clip (one URI, one concrete type, sensitive extra on API 33+, none below); an injected `ActivityNotFoundException` and `SecurityException`; an injected clipboard failure with exactly one write; a row deleted after eligibility and an unknown row → unreadable; a switched item → stale. The launcher and the clipboard writer are injected: no activity starts and the device clipboard is never written or read.

Not proven here:

- An injected launcher exception proves the mapping, not that some OEM really has no handler.
- Real resolver, default-handler and wallpaper-app behaviour, and real paste targets reading the clip.
- Distinct-UID receiving-app read. Parent #1127 must show it on API 29–33 and on API 34+ where available, with an independently admitted synthetic fixture; in-process mocks do not count.

#1129 (a different derivative-share grant contract) is stopped and is not evidence for this unit.

## Viewer integration (#1127)

- More shows when AI Edit applies **or** B or C is eligible. Rows, in order: AI Edit, Swap person (under a shown AI Edit), Set as wallpaper, Copy image. Ineligible rows are hidden. Eligibility runs off main for each shown item and again each time More opens; anything but `Eligible` hides the row.
- The menu is an Atlas popup (`ViewerMoreMenu`), not a `DropdownMenu`: 112–280 dp wide, ≥ 8 dp from each safe horizontal edge, ≥ 48 dp from the safe top and bottom, moves up then scrolls; a pinned "This photo" row at font scale ≥ 1.5; a 2 dp track and 6 dp thumb in a 14 dp gutter only while the rows can scroll; a partly shown row only scrolls into view on tap.
- An item or access change closes the menu with no action. The tap passes the `Selection` from eligibility plus the current access and item.
- Outcome → Atlas dialog (`viewerImageActionError`): `STARTED_UNCONFIRMED`, `COPIED`, `STALE` → none. B: `MISSING_HANDLER` → "No app can set wallpaper"; `UNSUPPORTED`/`UNREADABLE` → "Can't use this file as wallpaper". C: `UNREADABLE` → "Couldn't copy image · … The clipboard was not changed."; `UNSUPPORTED`, `CLIPBOARD_UNAVAILABLE`, `CLIPBOARD_UNCONFIRMED` → "Couldn't copy image · Atlas couldn't confirm the image was copied. Try again." OK pinned; message scrolls with a position bar.
- The distinct-UID recipient proof (#1160) was closed as not planned ([#1161](https://github.com/LPStruiksma/atlas-gallery/pull/1161)); the instrumented journey captures the real wallpaper intent and the real clip instead (`Share1bcViewerActionsEvidenceTest`).

## Earlier plan (kept for history)

Wiring into `GalleryViewer` needs, in order: the chooser departure reconciled and design-reviewed; actual UI proof; the distinct-UID recipient proof above; a call site that keeps the `Selection` from eligibility and passes the current access and item at tap time; `STALE` dismisses silently, while `UNREADABLE`, `MISSING_HANDLER` and `CLIPBOARD_UNCONFIRMED` show errors that claim no success.

Rollback: revert the helper, tests and this page. There is no call site, no stored state and no change to originals.
