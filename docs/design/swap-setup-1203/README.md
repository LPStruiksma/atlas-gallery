# The one-time download of Swap person (#1203): what it does now, and every state it should show

Evidence for [#1203](https://github.com/LPStruiksma/atlas-gallery/issues/1203), spec revision 3, before anything is built. No shipping code changes here. Three things, kept apart:

1. **[Observed](#observed-on-the-emulator)**: the sheet, the work and the Settings page of today, from a real emulator run without a network.
2. **[Reported by the owner](#reported-by-the-owner-before-1378)**: what Lukas saw on the phone before [#1378](https://github.com/LPStruiksma/atlas-gallery/pull/1378). Not seen again here, and not needed to be.
3. **[Proposed](#proposed-frames)**: 43 annotated frames, drawn in HTML. **They are not Compose renders.**

All pictures are synthetic: drawn faces, no photo of anyone. Nothing was downloaded from a model host.

## Observed on the emulator

`SwapSetupBaselineEvidenceTest` at `eff0cd6472ab173d9c2eb05bc5dcd27a29e8661f` (shipping code = `main` at `8c286cf71ba47e3f1e31b5c8ad7237201ac8f530`), API 35, 1080 × 2340 px, light, 100 % text, [run 53336928646](https://github.com/LPStruiksma/atlas-gallery/actions/runs/53336928646/job/165182624055). Wi-Fi and mobile data were switched off before Download was tapped and came back after the work was cancelled. No model file ever arrived. What the screen, WorkManager, the installer and the disk said at each step: [record.json](baseline/record.json).

| Step | On screen | Behind it |
|---|---|---|
| [1 Offer](baseline/1-offer.webp) | "Get Swap person ready", "A one-time download of about 564 MB. Your photos never leave this phone.", Download, Not now | No work, no files. `downloadBytes` 563,003,656, `peakBytesNeeded` 737,387,516, 5,139,836,928 bytes free |
| [2 Eight seconds after Download](baseline/2-after-download.webp) | An empty bar and "Downloading…", with only Not now. Nothing says that there is no connection | Work `ENQUEUED` after 459 ms, 0 attempts, waiting for a network. The installer calls it `Downloading(bytes=0)`. It never failed in those 8 seconds |
| [3 Not now, then Swap person again](baseline/3-person-again.webp) | The person made before. Nothing about the download | The same work, still waiting |
| [4 The same person tapped](baseline/4-reopened.webp) | The offer of step 1 again, with Download. The sheet does not know about the download that waits | The same work, still waiting |
| [5 Settings, Swap person](baseline/5-settings-open.webp) | "Downloading, 0 of 564 MB", an empty bar, Cancel | The same work, still waiting |
| [6 Cancel](baseline/6-settings-cancelled.webp) | "Download", "One time, 563 MB. …" at once. Nothing says that it was cancelled | Work `CANCELLED`, no files |

No notification was up at any step. The failure that the owner reported did not come back: without a connection the sheet waits, and says "Downloading…" while it does.

**Not shown by this run**, because it never had a network: a running download, a lost connection, a file check, too little space and a refusing host.

## Read in the code, not observed

Live `main` at `8c286cf71ba47e3f1e31b5c8ad7237201ac8f530`. These explain what was observed, or name what a test without a network cannot show.

| What | Where |
|---|---|
| The sheet asks only the disk whether setup is needed (`setupStatus()`), never the work. So a second visit offers Download again while the download is waiting or running. Tapping it joins the same work (`ExistingWorkPolicy.KEEP`). | `SwapPersonEntry.kt`, `SwapPersonViewModel.pickPerson` |
| When that disk read throws, the answer becomes `Ready`: the flow goes on to the photos and the engine without models. | `SwapPersonViewModel.pickPerson`, `getOrDefault(SwapSetupStatus.Ready)` |
| Waiting, waiting for a connection, waiting to try again and running are all `Downloading`. | `InstallStateMapper.map` |
| Every failure reads "The download stopped. It will pick up where it left off." That is only true for a lost connection. After a failed file check the part is deleted; too little space and a refusing host do not pick up by themselves. | `SetupSheet`, `ModelSetInstall.run` |
| `download()` blocks the flow's only background thread until the run settles. Not now over finished versions returns to the studio, but the next person, photo or version then waits behind the download. | `SwapPersonViewModel` (one-thread executor), `IdentityModelInstaller.startAndAwait` |
| When the last file checks out, the sheet goes away at once and nothing says that the person's photos are being read. Only the photo is on screen until the studio opens. | `SwapPersonViewModel.download`, `SwapPersonFlow` (stage `SETUP` without `setup`) |
| The sheet has no Cancel. Settings has one, and it does not say whether the files are really gone. | `SetupSheet`, `IdentityModelInstaller.cancel` |
| `remove()` exists but no screen calls it, and its result is dropped. Settings shows no size once the models are there. | `IdentityModelInstaller.removeNow`, `SwapPersonSettingsPage` |
| The same 563,003,656 bytes are "564 MB" in the sheet and "563 MB" in Settings. | `ceil` in `SwapPersonEntry.kt`, `formatShortFileSize` in `SwapPersonSettings.kt` |

## Reported by the owner, before #1378

Lukas, 2026-12-01 ([comment](https://github.com/LPStruiksma/atlas-gallery/issues/1203#issuecomment-7308219709)): "when I go to the AI swap person functionality in Atlas and try to download the model, it says the following immediately. Try again does not do anything." The screenshot said "The download stopped. It will pick up where it left off." #1378 connected the sheet to the real installer since.

## Proposed frames

Rendered by `node docs/design/swap-setup-1203/render/render.mjs` (384 × 832 dp at 2.8125 = **1080 × 2340 px**, the S24+ default), then packed as lossless WebP. The renderer stops when a word does not fit, a target is under 48 dp or lies under the navigation inset; it found none. `--clean` leaves the annotations out. Everything in magenta is annotation: a numbered badge, a dashed line around a target, the hatched insets (status 36 dp, gestures 24 dp), the dotted line where the sphere climbs. Light, 100 % text unless the name says otherwise. [All frames small](contact-sheet.webp).

### What changes, in one place

- **One truth.** The sheet, the Settings page and the notification read the same work and the same verified files. Opening or reopening only looks; only Download or Try again starts something.
- **Each state says what it is.** A reason is only named when it is known.
- **The held sphere instead of a bar.** The line of Quiet Frame's loading rule ("the sphere climbs an arc beside a plain progress count") is already on the person sheet one step earlier (`BusyLine`). It sits at the real part while bytes are known and climbs when they are not. It rests under "Remove animations".
- **The answers stay, the words scroll.** As `AtlasConfirm` does. Not now is the bottom answer in every state, so it never trades places with Cancel.
- **Not now is not Cancel.** While a download is under way one line says so.
- **One way to count.** Whole megabytes, rounded up, in the sheet, in Settings and in the notification: 564 MB to download (563,003,656 bytes), 578 MB on the phone (577,126,542 bytes).

### The sheet

| File | When | Annotations |
|---|---|---|
| [01-first-look](frames/01-first-look.webp) | A person was tapped; work and files are being read | 1 The tapped person, marked as today. 2 The existing busy line of the person sheet: the setup sheet only opens with a known state, so it never opens on a guess. |
| [02-check-failed](frames/02-check-failed.webp) | That read failed. Never taken as ready | 1 What went wrong. 2 Reads again, downloads nothing. 3 Not now. |
| [03-offer](frames/03-offer.webp) | Not installed, no work | 1 Title. 2 Size from `downloadBytes`. 3 The only way a download starts. 4 Not now. |
| [04-waiting](frames/04-waiting.webp) | Work is enqueued, reason unknown | 1 "Waiting to download", nothing more. 2 Closing does not stop it. 3 Stops it and removes its files. 4 Closes the sheet only. |
| [05-waiting-for-a-connection](frames/05-waiting-for-a-connection.webp) | Enqueued and the phone has no network | 1 Reason, and how much is already here; the count is left out at 0. 2 to 4 as above. |
| [06-trying-again](frames/06-trying-again.webp) | Enqueued after a lost connection, network present, WorkManager holds the next try | 1 Climbs, no number. 2 Cancel. 3 Not now. |
| [07-downloading](frames/07-downloading.webp) | Running | 1 Real bytes. 2 to 4 as above. |
| [08-checking-files](frames/08-checking-files.webp) | Running, a hash is being checked | 1 Climbs, no invented percentage. |
| [09-no-connection](frames/09-no-connection.webp) | The tries are used up | 1 Reason. 2 Starts again from what is here. 3 Not now. |
| [10-space-measured](frames/10-space-measured.webp) | Too little space, free space could be read | 1 `max(0, peakBytesNeeded + SPACE_MARGIN_BYTES − availableBytes)`, rounded up. The example is 410,000,000 bytes free: 737,387,516 + 33,554,432 − 410,000,000 = 360,941,948. |
| [11-space-not-measured](frames/11-space-not-measured.webp) | Too little space, no number | 1 No number. |
| [12-file-check-failed](frames/12-file-check-failed.webp) | A size or a hash was wrong | 1 Reason. 2 Starts over. |
| [13-host-refused](frames/13-host-refused.webp) | The host said no | 1 No promise that it goes on by itself. |
| [14-blocked](frames/14-blocked.webp) | A licence or host gate is closed | 1 What it is. 2 Close is the only answer. |
| [15-cancelling](frames/15-cancelling.webp) | Cancel was tapped; the worker stops, then the files go | 1 Until both are done. 2 Not now only hides the sheet. |
| [16-cancelled](frames/16-cancelled.webp) | Stopped, and the files are verified gone | 1 Said once; the next visit is 03. 2 Starts a new download. |
| [17-cancel-left-files](frames/17-cancel-left-files.webp) | Stopped, and files are still there | 1 What is left. 2 Removes again, downloads nothing. |
| [18-installed-goes-on](frames/18-installed-goes-on.webp) | Every file verified, same person, same session | 1 The same person. 2 Goes on by itself, once, with the busy line of today. After Not now nothing opens by itself. |
| [19-reopened](frames/19-reopened.webp) | Opened again during a download | 1 The same work, further on. No second Download. |
| [20-no-notifications](frames/20-no-notifications.webp) | Notifications are off | 1 The download is the same; the line says where to follow it. |

### Settings, Swap person

The page of today gets one group, "Swap person models". Its rows are the existing Settings rows.

| File | When | Annotations |
|---|---|---|
| [30-settings-not-installed](frames/30-settings-not-installed.webp) | Nothing here | 1 The group. 2 Download. |
| [31-settings-waiting](frames/31-settings-waiting.webp) | Waiting | 1 The same words as the sheet, for 04, 05 and 06. 2 Cancel. |
| [32-settings-downloading](frames/32-settings-downloading.webp), [33-settings-checking-files](frames/33-settings-checking-files.webp) | Running | 1 As 07 and 08. 2 Cancel. |
| [34-settings-partial](frames/34-settings-partial.webp) | Failed, a part is kept | 1 What is here and why it stopped (the words of 09 to 13). 2 Remove frees the part. |
| [35-settings-installed](frames/35-settings-installed.webp) | Installed | 1 Ready. 2 Size of the verified files. 3 Remove, and what it leaves alone. |
| [36-settings-remove-confirm](frames/36-settings-remove-confirm.webp) | Remove was tapped | 1 The models, nothing else. 2 What is freed, what stays, and how it comes back. 3 Remove. 4 Cancel. |
| [37-settings-removing](frames/37-settings-removing.webp) | Work stops, files go | 1 No way to start a download or a swap meanwhile. |
| [38-settings-remove-failed](frames/38-settings-remove-failed.webp) | Files are still there | 1 Their size now. 2 Removes again. |
| [39-settings-cancelling](frames/39-settings-cancelling.webp) | As 15 | 1 As 15. Done: 30. Files left: 38. |
| [40-settings-check-failed](frames/40-settings-check-failed.webp) | As 02 | 1 Reads again. |
| [41-settings-unavailable](frames/41-settings-unavailable.webp) | As 14 | 1 No answer to give. The row in Settings is hidden, as today; this is for a page that is already open. |

### Dark and 200 % text

| File | Shows |
|---|---|
| [50-dark-offer](frames/50-dark-offer.webp), [51-dark-downloading](frames/51-dark-downloading.webp), [52-dark-no-connection](frames/52-dark-no-connection.webp) | 03, 07 and 09 in dark |
| [53-dark-settings-installed](frames/53-dark-settings-installed.webp), [54-dark-remove-confirm](frames/54-dark-remove-confirm.webp) | 35 and 36 in dark |
| [60-font-200-offer](frames/60-font-200-offer.webp), [61-font-200-downloading](frames/61-font-200-downloading.webp), [62-font-200-left-files](frames/62-font-200-left-files.webp) | 03, 20 and 17 at 200 %. 61 has the most words of all sheets and still fits above its answers; when it does not (a shorter window), the words scroll and the answers stay. |
| [63-font-200-settings-partial](frames/63-font-200-settings-partial.webp), [64-font-200-remove-confirm](frames/64-font-200-remove-confirm.webp) | 34 and 36 at 200 % |
| [65-font-200-dark-downloading](frames/65-font-200-dark-downloading.webp) | 07 in dark at 200 % |

200 % does not double every size: Android enlarges large text less than small text. Title and body sizes are measured on the 200 % renders of today's sheet; the others follow the same curve.

### For the reviewer

- **Tokens.** Paper, ink, lapis, rule and error are the roles of `AtlasGalleryTheme`; the sheet is `SwapBottomSheet` (28 dp corners, at most 90 % high), its answers are `SwapPrimaryButton` and `SwapQuietButton`, the line is `BusyLine`, the rows are `SettingsActionRow` and `SettingsMetricRow`, the question is `AtlasConfirm`. Nothing new is needed.
- **Error colour.** Failures use the error role, as Settings does today. The failure line of today's sheet is ink.
- **Insets.** The frames show gesture navigation. The sheet already pads for the real navigation bar; no state opens the keyboard.
- **Left open on purpose.** Landscape and wide windows follow the sheet and page of today and have no frame.

## Files

- `render/frames.html`, `render/render.mjs`: source and renderer of the frames.
- `frames/`: the 43 frames. `contact-sheet.webp`: all of them.
- `baseline/`: screenshots and the record of the emulator run.
- `app/src/androidTest/java/nl/atlas/gallery/featureidentity/ui/SwapSetupBaselineEvidenceTest.kt`: the test that made them.
