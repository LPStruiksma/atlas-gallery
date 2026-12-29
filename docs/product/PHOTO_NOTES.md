# Photo memories (NOTE-1A, #2443)

A memory is the typed note a person keeps on the back of a photo — who was there, what was said, why it mattered. A memory on the wrong photo is the one failure that is not allowed, so the store and its link to the photo follow the same proof rules as albums ([`ORGANIZATION.md`](ORGANIZATION.md)).

## Where a memory is kept

- One small app-private SQLite database of its own: `atlas_photo_notes.db` (`PhotoNoteStore`, off-main-thread facade `PhotoNotes`).
- Nothing is ever written into the photo file itself, and no copy or move of any media file happens.
- Each row holds:
  - a random portable `uid` (never derived from the photo),
  - the typed `text`,
  - `created_at` and `updated_at` timestamps (when the memory was written and last changed),
  - the photo it belongs to as a `MediaRef` (row locator, folder/name hints, capture signature, optional sampled byte fingerprint, and local installation binding).
- `PhotoNoteStore` shares the installation id (`noBackupFilesDir/collections-installation`) and the `MediaRef` SQLite row codec with `CollectionLedger`, so a database copied from another installation never carries local row authority.
- Write, change, clear and undo of a clear each write one small record. Reading the memory of one photo queries only that photo's indexed `(volume, media_id)` row(s) without scanning other memories, off the main thread, and verifies identity through `MediaRefResolver` before returning it. A single-photo read accepts only `ROW`, `ROW_CONFIRMED` or `FINGERPRINT`. Matches that require checking for lookalikes wait for `resolveAll` across the library.

## How a memory stays with the right photo

Which photo a memory belongs to is decided solely by `MediaRefResolver` with the existing bounded byte fingerprints — never by a second identity scheme and never by guessing:

| What happened | What happens to the memory |
|---|---|
| Unchanged photo on the same installation | Attached immediately on exact local binding (no file read). |
| Renamed, moved to another folder or card, or rescanned | Follows the photo once proven by `MediaRefResolver` (local binding, fingerprint, or discriminating camera capture signature) and updates its stored hints. |
| Recycled MediaStore row id or different bytes at the same path | Refused. Never attached to the new photo; the memory keeps its original evidence. |
| Two lookalike files (same name and size) without byte proof | Kept as **photo unknown** (`PHOTO_UNKNOWN` / `AMBIGUOUS`), attached to neither, with the candidate photos available so the person can choose. |
| Restored on another installation | Local row binding is cleared on open. Reattaches only on independent proof (fingerprint or camera capture signature); otherwise stays **photo unknown** until chosen. |
| Deleted (or in Trash) | Kept as **photo missing** (`PHOTO_MISSING` / `MISSING`). Returns automatically when the photo comes back. |
| Card unmounted or photo access limited / revoked | Kept as **photo inaccessible** (`PHOTO_INACCESSIBLE` / `INACCESSIBLE`). Returns automatically when the card or access comes back. |
| Person chooses a photo for an unknown memory | Attached to the chosen photo (`assignToPhoto`), keeping the memory's uid, text and timestamps intact. If a catalogue scan was already running, it skips the outdated result for that memory. |

## Damaged database and privacy

- **Damaged database:** if `atlas_photo_notes.db` cannot be opened or read due to SQLite corruption, `PhotoNoteStore` sets the damaged database (and any `-wal`, `-shm` or `-journal` sidecars) aside under `<name>.corrupt-<timestamp>-<id>`, logs the raw SQLite error under `ATLAS_NOTES` without any memory text, and opens a fresh database so Atlas starts cleanly and new memories can be written. An unsupported future schema version is refused rather than reset.
- **Privacy:** memory text never appears in logs, exception messages, object `toString()` representations or diagnostics exports. Diagnostics expose aggregate counts and raw database-recovery errors only.

## Backup and restore (NOTE-1C, #2445)

The existing People names backup (`.atlasnames`) includes every memory, even one whose photo is missing. It keeps the text, portable uid, creation and edit times, and the same photo hints as an album export (volume and row locator, folder and file name, capture signature and optional sampled fingerprint). It leaves out photo bytes, local database ids, installation bindings and pending editor writes. The file is unencrypted. Choose local storage to keep it offline.

The checksum covers the memories and the People data together. With no memories the file is unchanged. Older Atlas readers reject extra sections, so the file carries numbered chunks under reserved unknown keys in the rejected-pairs section. Older readers skip these keys and still read names. Current readers separate the chunks before counting or applying People decisions. Older files add no memories.

Restore keeps local memories. A repeated uid with the same text adds nothing. If the text changed, Atlas keeps both versions and gives the incoming version a stable separate uid. Different memories can share one photo. Each restored memory starts as **photo unknown**. Atlas checks the current library and later scans with `MediaRefResolver`. A row number alone cannot attach the memory.
