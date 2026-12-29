# USAGE-0 export format (#173)

"Record usage for tuning" (Settings → Advanced) is off by default. While it is on, ATLAS keeps **per-day aggregates on this phone**: no third-party SDK, and nothing leaves it unless the owner shares it or turns on the [daily upload](#daily-upload-usage-2-2160). "Export usage" writes one file, `atlas-usage-<yyyymmdd>.json`, to the app cache and opens Android's share sheet (`ACTION_SEND`, user-initiated). It reuses the `<applicationId>.diagnostics` FileProvider with an added `usage/` cache path. `scripts/usage_rank.py` (USAGE-1, [USAGE_RANKING.md](USAGE_RANKING.md)) reads the file offline. **Never commit a real export to GitHub.**

## What is recorded, per local day
- A count per action ID **A1–A22** ([#119](https://github.com/LPStruiksma/atlas-gallery/issues/119)). Scrolls (A2, A10) count once per scroll, not once per frame.
- Dwell seconds per screen ID **D1–D19** ([#120](https://github.com/LPStruiksma/atlas-gallery/issues/120)); stops while the app is in the background.
- For actions with a PERF-0 marker: latency p50 and p90 over the last 128 samples of the day, and for A2/A10 the share of frames over budget.
- Scanner minutes and photos per minute.

Nothing else: no timestamps finer than a day, no sequence of actions, no photo, face, name, file name, URI, album, search text or location. Rolling 90 days; older days are deleted. "Clear usage" deletes every day at once. Turning the switch off keeps existing days until Clear.

## Schema (version 1)
```json
{"schema_version":1,"days":[{"day":"2026-11-21",
  "actions":{"A1":3,"A15":12},
  "screens_seconds":{"D1":420,"D17":15},
  "performance":{"A1":{"p50_ms":412,"p90_ms":690},"A2":{"p50_ms":9,"p90_ms":18,"jank_percent":1.2}},
  "scanner":{"minutes":2.0,"photos_per_minute":300.0}}]}
```
- Every key is a fixed field name or an enum ID; the only string values are the schema's `YYYY-MM-DD` day. Everything else is a number. `UsageAggregatesTest.exportHasNoFreeText` fails if any other string can appear.
- **Not measured is absence, not zero.** An ID with no recorded count or timing is omitted. `performance` has no entry for an action without a timing hook.

## Coverage today
Counts and timings come from the PERF-0 markers: A1, A2, A3, A4, A5 (scanner), A6, A7, A9, A10, A11. Also counted: A15 (bottom-tab switch) and A22 (opening Settings). Dwell covers the main tabs (D1, D5, D6, D7), the viewer (D2), a person page (D8), Stories (D15), Photo DNA (D18) and Settings (D17). The other IDs are not instrumented yet, so their absence is not evidence of no use. A new feature adds an enum ID in `UsageAggregates.kt` and a hook; it never reuses free text.

## Settings copy
Toggle "Record usage for tuning" ("Daily counts, timings and scan speed. No photos, names or places."), "Export usage" (disabled with "Nothing recorded yet"), "Clear usage" (snackbar "Usage cleared"). Failures: "Couldn't prepare usage file. Try again." (the file could not be written) and "Couldn't open sharing. Try again." (Android refused to open the sheet). Data is kept on failure; cancelling the sheet changes nothing. **No receiving app:** ATLAS cannot tell, because on Android 11+ share targets are invisible without a protected manifest `<queries>` entry. Android's own sheet then says "No apps can perform this action" and nothing is lost. Lukas accepted this on 2026-11-21 over adding the manifest entry (project thread decision card), so the brief's "no share target" row is satisfied by the system panel.

## Daily upload (USAGE-2, #2160)
"Upload usage daily" (Settings → Advanced options, below "Clear usage") is off by default. Turning it on asks for an upload key first and also turns on "Record usage for tuning", since an upload without daily counts says little. Once a day, on unmetered network while charging, a WorkManager job writes to the **private** repository [LPStruiksma/atlas-usage](https://github.com/LPStruiksma/atlas-usage), folder `usage/<yyyy-mm-dd>/` (the day of the upload; names end in the time, so nothing is overwritten):

| File | Holds |
|---|---|
| `usage-<HHmmss>.json` | The schema above, for the days since the last upload. The last uploaded day is repeated, because it may have been partial: use the newest file for a day |
| `speed-test-<HHmmss>.txt` | The last speed test report, when there is a new one |
| `diagnostics-<HHmmss>.txt` | A fresh diagnostics report, the Performance rows and the upload's own failure records. Library and People counts say "unavailable": the background job never opens the library. The speed test report has them |
| `trace-<HHmmss>.perfetto-trace.gz` | Each trace recorded while the upload was on. Opens in [ui.perfetto.dev](https://ui.perfetto.dev) |

**What stays on the phone.** The first and third file come from closed vocabularies, except for ANR exits in the third: Android's description and thread dump are copied with every address, storage or app file path and media file name replaced by its kind (`withoutPrivateText`, #2324). A speed test can hold error records, so `UsageUploadPrivacy` withholds the message of any line with a path, URI, media file name or foreign text, keeps the exception class and stack frames, and says so in place. A trace is searched for media addresses, storage paths and media file names; one that has any is not queued, and Settings says why.

**Key.** A GitHub fine-grained token with "Contents: read and write" on that one repository. That repository holds nothing but these uploads (Lukas, 2026-12-21), so a leaked key exposes only usage data. It is stored with the same Android Keystore vault as the AI Edit keys, sent only in the `Authorization` header to the one address `network-scope-191.mjs` allows, never follows a redirect, and is taken out of every failure record. The dialog can replace or remove it.

**Failures.** Settings shows the real reason ("Upload failed: HTTP 401 Bad credentials"). The status, whole reply or stack trace is kept until an upload succeeds and is part of "Export diagnostics" and the next `diagnostics` file. Network, rate-limit, conflict and server failures are retried with backoff; the rest wait for the next day or a new key. Turning the switch off cancels the job, closes a request in flight and drops queued traces.

**Record a trace** needs Android 15. Android's ProfilingManager records up to 30 s of ATLAS's own process, also while the owner uses the rest of the app; "Stop" ends it early. The share sheet opens when it ends, or the "Share trace" row waits when Settings was closed. Android limits how often an app may record; its error is shown as it is.
