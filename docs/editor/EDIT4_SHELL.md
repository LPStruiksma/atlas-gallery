# EDIT-4 · Atlas Editor shell (implemented)

Unit [#634](https://github.com/LPStruiksma/atlas-gallery/issues/634), goal [#629](https://github.com/LPStruiksma/atlas-gallery/issues/629) M1. Build contract: the issue body and the passed design preflight ([receipt](https://github.com/LPStruiksma/atlas-gallery/issues/634#issuecomment-7028825782), board and contract at [3fe9d79](https://github.com/LPStruiksma/atlas-gallery/blob/3fe9d79f183dd53f1553300dc0833ef93a5d3667/docs/editor/EDIT4_PREFLIGHT.md)). Look: current Lapis / Quiet Frame tokens through `AtlasGalleryTheme` only; no colour literals in the editor.

## Entry and exit

- **Viewer pencil** (eligible MediaStore photo, library viewer only) opens Atlas Editor on the focused photo, drawn over the viewer inside `GalleryViewer`. Closing it lands on the same photo and filmstrip position.
- **More → Open in Samsung editor** keeps today's `PhotoEditorHandoff` routes unchanged ([handoff doc](../SAMSUNG_EDITOR_HANDOFF.md)). Videos have no pencil and no such item (unchanged until M6).
- Save in place refreshes only that photo (`EditorReturnState.savedInPlace`); Save as copy closes with "Saved as copy" and asks the gallery to rescan. Revert keeps the editor open and reloads the reverted photo.

## Layout and states

Top bar: Cancel · Undo · Redo · Revert (only with an unchanged Atlas Save, i.e. EDIT-3 `canRevert`) · Save (filled) · ⋮ with **Save as copy**. The actions sit in a `FlowRow`, so at 200% font they wrap to a second row instead of shrinking; every target is at least 48 dp (asserted in the evidence test). Preview: aspect-fit photo, pinch zoom and pan (view only, never the recipe), press and hold 150 ms without moving to show the original, plus a Compare button once there is an edit (touch: hold; TalkBack and keyboard: click toggles). Bottom: Transform, Adjust, Filters, Decorate, AI tabs in a horizontal scroller, all **disabled** until their panel units merge (no fake controls). The AI tab hosts AI Edit and Face Swap only once EDIT-5 #635 lands.

| State | Copy | Behaviour |
| --- | --- | --- |
| Opening | hairline + `00 / 01` | indeterminate until the first photo pixel |
| Clean | — | Save, Save as copy, Compare off; Back closes at once |
| Edited | Compare | Save enabled; Back asks |
| Dirty Back | **Discard changes?** · Keep editing / Discard | Cancel, gesture and system Back all land here |
| Saving / Reverting | **Saving…** / **Reverting…** | touches blocked, no duplicate submit, Back waits |
| Save failed | **Couldn't save photo** · Try again / Cancel | recipe kept; a declined write consent counts as a failure |
| HEIF and similar | **Save as copy?** · Save as copy / Cancel | EDIT-3 `CopyRequired`; never transcoded in place |
| Revert | **Revert to original?** · Cancel / Revert | EDIT-3 byte-identical restore |
| Interrupted Save (EDIT-3 `recover()` conflict) | **Last save didn't finish** · Finish saving / Leave as is | nothing is written until the user picks Finish saving; then `resolveInterruptedWrite(uri, observedSha)`, with write consent if needed; a changed photo is looked at again. Without a readable digest: Try again / Cancel |
| Unavailable / decode error | **Photo unavailable** / **Couldn't open photo** · Try again / Cancel | no neighbour photo substituted |

All states are plain data in `EditorShellState` (JVM test `EditorShellStateTest`) and rendered by the stateless `AtlasEditorScreen` (evidence test `AtlasEditorShellEvidenceTest`, manifest `scripts/ui-evidence.d/634-editor-shell.txt`).

## Save as copy requests

Each explicit Save as copy (the menu item or the HEIF offer) gets a new `copyRequestId`; Try again reuses it. It is stored with its recipe in `noBackupFilesDir/editor-copy-intents/` (`EditorCopyIntents`), so after process death the next open of that photo calls `resumeCopy` and reports a copy that was already published instead of making a second one. The record is dropped once the copy is confirmed, or when the user cancels the failed copy.

**Known limit (EDIT-3 contract):** a photo Atlas saved before and that another app changed since cannot be saved again (Save and Save as copy both fail closed in `EditorSaver`, to avoid attaching an old recipe to new pixels). The shell shows "Couldn't save photo"; resolving that needs an EDIT-3 decision.

## Pixels

`EditorPhotoLoader` decodes with `ImageDecoder`, which applies EXIF orientation, so the recipe source is always the upright picture and EDIT-3's `Orientation = normal` is right. The preview is a screen-size proxy (power-of-two subsample, long edge 1024 to 2560 px). An empty recipe shows the proxy directly, so the first pixel never waits for the renderer; otherwise the displayed recipe renders through EDIT-2's `PlanRenderer` at proxy size. Save decodes full resolution, exports through `PlanRenderer.export` and hands EDIT-3 an `EditedImageSource` (Ultra HDR gainmap moved through the same plan on Android 14+). A photo with an unchanged Atlas Save reopens from the kept original plus its recipe, so edits continue non-destructively.

M2 tools that drag at display refresh are expected to move the preview onto `EditorPreviewSurface` (GPU, per frame); the shell's one entry point for every tool is `EditorShellState.edit(op)` through the single `EditHistory`.

## Open-time measurement (BUDGETS.md)

Start: `editorOpenStart()` at the pencil tap (async trace section `editor_open`). End: the draw pass of the first frame showing the photo (`first_photo_pixel`), recorded in `EditorOpenTiming` and logged as `AtlasEditor open_ms=`. `AtlasEditorJourneyTest` opens a generated 12 MP EXIF-rotated JPEG ten times and logs `ATLAS_EDIT4_OPEN` lines (first open in the process, then nine warm). These are **EMULATOR** numbers; a true cold start (force-stop) and the S24+ canary remain open, as BUDGETS.md requires.

## Deliberate deviations

- Save as copy stays on the original photo in the viewer (the copy appears after the rescan) instead of jumping to the copy.
- Light and dark follow the phone setting, although the viewer behind stays dark.
