# Organization without duplication

**Status:** direction set by the flagship audit of 2026-12-07 (goal [#1564](https://github.com/LPStruiksma/atlas-gallery/issues/1564)); first slice ORG-0 [#1565](https://github.com/LPStruiksma/atlas-gallery/issues/1565). Read with [`OWNER_INTENT.md`](../OWNER_INTENT.md), [`QUIET_FRAME.md`](../design/QUIET_FRAME.md) and [`ONE_ATLAS.md`](../design/ONE_ATLAS.md); where they differ, those win until Lukas changes them. This page changes no screen by itself.

**Owner words (Lukas, 2026-12-07):** "a photo should be able to belong to multiple meaningful groupings without multiplying the underlying media file." "a local-first, powerful, understandable organizational system that coexists with conventional folder-based galleries and file managers, and is not locked into Atlas." Naming decided the same evening: **Albums** are lists you make and never copy files; **Folders** are where files live. The two words are screen text only and provisional (Lukas, 19:10Z: they "still have to grow on me", and may be swapped for something better or branded); no code concept depends on them. He also asked (19:09Z) that this stay inside the one One Atlas design.

**Not this:** silent reorganizing of storage, a promise that Atlas albums appear in Samsung Gallery, album names written into the photo files, a second Collections hub, or one membership table that swallows People, Favourites and Shared albums.

## 1. What the live code does (read at `e6a79c5`)

| Area | Fact | Where |
|---|---|---|
| Catalogue | One in-memory list of `MediaRecord` from MediaStore, cached, updated by deltas. Identity is volume plus row id. | `GalleryRepository.kt`, `ArchiveLogic.kt` |
| Albums | An album is a folder: `AlbumBucketKey(volumeName, RELATIVE_PATH)`. No album exists that is only a list. | `featurealbums/AlbumCatalog.kt` |
| Copy, Move | Copy streams the bytes into a new MediaStore row. Move rewrites `RELATIVE_PATH` after Android's consent, which Android gives without a window when the user allowed that once (#1648). | `featureorganization/MediaStoreAlbumTransfer.kt` |
| Favourites | Android's shared `IS_FAVORITE` flag, written through `createFavoriteRequest`. | `MainActivity.kt`, `GalleryRepository.kt` |
| Hidden albums | A set of folder keys in preferences. | `featurealbums/HiddenAlbums.kt` |
| Hidden items | Open PR #1177: its own database keyed `volume/id`. | `featurepersistence/HiddenMedia.kt` (PR) |
| People | Face index keyed by a hash of URI, volume and row id; the provider version is in the revision, not the key. | `featureface/FaceMediaSourceKey.kt`, `featurepersistence/FaceIndexStore.kt` |
| Exact copies | Full SHA-256 with grant checks, used to authorize Keep and Trash. | `featurecuration/CurationByteHasher.kt`, `featurepersistence/CurationKeepStore.kt` |
| Persistence | Plain `SQLiteOpenHelper` stores and preferences. No Room. Backup to a chosen file exists for People. | `featurepersistence/**` |
| Collections home | Transitional landing; Albums, People, Stories. Trash, Favourites, Places, Shared albums are not built. | `featuredesign/CollectionsLanding.kt` |

Three structural findings:

1. **No lasting photo identity.** At least eight stores remember a photo by its MediaStore row id, each in its own key format. Android documents that a changed `MediaStore.getVersion` means its numbers were reset (cleared provider data, corruption, a new phone). After that a stored number can name a different photo. Nothing in Atlas survives a phone move, and Hidden (PR #1177) would then hide the wrong photos.
2. **"Album" means "folder", so grouping costs bytes.** One file has one folder. Android's shared storage offers no links: in MediaProvider's `FuseDaemon.cpp` the `link` and `symlink` operations are commented out. No app can show one file in two Samsung albums without a real copy.
3. **Membership mechanisms are multiplying.** Hidden albums, Hidden items (#1177), Favourites (#1333), Saved searches (#578), Photo DNA keeps, Shared albums (#1305 contract) and Stories each define their own "set of photos" and their own route type in the host.

Verified versus assumed: the table and findings 1 to 3 are read from source and Android's published code. **ORG-P1 is observed** on a hosted Android 15/API 35 emulator using synthetic external/shell-owned JPEG and MP4 files (table in §4). Row IDs persisted through rename, folder move, byte overwrite, and trash/restore; strikingly, **delete followed by recreation at the same path reused the row ID** without changing `MediaStore.getVersion`. A GPS-tagged JPEG read through the ordinary content URI had the same byte count but a different SHA-256. These observations are emulator-specific, not a guarantee for other Android versions/OEMs or a proof of which GPS bytes were transformed. Still unverified: Samsung Gallery's two-way `IS_FAVORITE` behavior (ORG-P2) and the original-byte view with `ACCESS_MEDIA_LOCATION` granted.

## 2. Alternatives

| Design | For | Against | Verdict |
|---|---|---|---|
| **A. Folders only** (today, and Samsung's model) | Perfect interoperability, nothing to reconcile, one simple idea | One file, one folder: a second grouping is always a copy. No links exist on Android storage. Fails the first outcome by construction. | Stays as the physical layer, not the organizing model |
| **B. Private album table on row ids** | Small, quick to build | Inherits finding 1: breaks or mis-attaches after a provider reset or a new phone. Locked into Atlas. | Rejected |
| **C. Metadata in or beside the files** (XMP keywords, sidecars) | Travels with the file, readable by desktop tools | Writing into originals changes their bytes, needs Android write consent per batch, risks HEIC, RAW and video, and churns backups. Sidecars beside photos need all-files access, a permission Atlas must not widen. Samsung Gallery reads neither. | Rejected as the store; a possible later export |
| **D. References, a ledger and explicit projections** | Organizing costs no bytes; folders stay untouched; survives resets and a new phone by proof; open export file; one mechanism other features can adopt | New identity logic that must never attach a wrong photo; Atlas albums are invisible to Samsung unless projected | **Chosen** |

D in one paragraph: a **photo reference** carries four kinds of evidence (row, folder and name, size and capture metadata, a small fingerprint of the bytes). A **ledger** stores albums and their references. A **resolver** follows each reference through change and attaches a photo only on proof. An **open export file** is the compatibility promise. **Projections** are the explicit, costed bridges to folder-based apps.

What would falsify D, and the test for each:

- A reference ever resolves to a different photo in the synthetic suite (`MediaRefResolverTest`): the evidence rules are wrong.
- Resolving after a simulated provider reset at 250k rows needs file reads or seconds of work: measured at 144 ms and zero reads for 20,000 references on the JVM.
- The ledger grows large or slow at 250k memberships: measured in `CollectionLedgerTest`; reading a 100,000-member album is the slow spot and gets its own unit (ORG-3).
- Row ids turn out not to survive external renames (ORG-P1): the design still holds, because the fingerprint path covers it, but fingerprinting must then run sooner after an add.

## 3. What the words mean

| Action | What happens to the file | What happens to albums |
|---|---|---|
| **Add to album** | Nothing. No copy, no move. | One membership is added. A photo can be in any number of albums. |
| **Remove from album** | Nothing. | That one membership goes. Undo brings it back. |
| **Delete album** | Nothing. | The album and its memberships go. Undo restores it exactly. |
| **Move to folder** | The file moves, after Android's own consent (asked each time, or once in Settings, #1648). | Unchanged: memberships follow the photo. |
| **Copy to folder** | A second file is made and uses storage. | The copy is in no album unless added. |
| **Delete** (to Trash) | The file goes to Android's Trash. | Memberships wait. Restore brings them back; emptying Trash leaves a counted "not on this phone" entry. |
| **Make a folder copy for other apps** | Copies the album's photos into a new folder and says how much storage that needs first. | Unchanged. |
| **Turn a folder of copies into an album** | Nothing at first. Optionally, the proven copies go to Trash to free space, through Android's consent. | An album is made that points at each copy's original, found anywhere on the phone. |

An album shows what is here and says what is not: "3 photos are not on this phone", "2 need a choice", "5 are on storage that is not connected". Atlas never fills such a gap with a look-alike.

**Interoperability, stated at the level that is true:**

- Folders are fully two-way with Samsung Gallery, file managers, USB and backups. Atlas never reorganizes them on its own.
- Favourites use Android's shared flag. Whether Samsung Gallery reads and writes it is unverified (ORG-P2).
- Albums are Atlas's own. They reach other apps only through "Make a folder copy" (costs storage) and come from other apps through "Turn a folder into an album" or a list of file names.
- The export file is plain JSON (`atlas-collections`, version 1): folder, file name, size, capture time and fingerprint per photo. Any tool can read it. Restore after a reinstall or on a new phone works as far as the photos themselves arrived, and reports the rest.

**Where it lives (One Atlas):** Collections, Albums. One Albums home with two sections, Albums and Folders. "Add to album" in the selection bar and the viewer's More menu opens one sheet: albums first (adds, no copy), then "Move to folder" and "Copy to folder". No new top-level place, no new chrome on Pictures. `ONE_ATLAS.md`'s line "Copy to album, Move to album → Add to album, then Copy or Move" is amended in the UI unit ORG-2, with its design brief and preflight.

### Portable `atlas-collections` v1 manifest contract (#1587)

The JSON export is an independently readable interchange file, **not** a snapshot that replaces a local album database. The root has `format: "atlas-collections"`, `version: 1`, `exportedAtMillis`, `collections` and `refs`. A `list` collection has a portable `uid`, `kind: "list"`, `title`, creation/update timestamps, and `items`, each linking a portable reference `uid` by `ref` and `addedAtMillis`. A reference has its portable `uid`, `video`, `volume`, `mediaId`, optional or null `providerVersion`, `relativePath`, `name`, `sizeBytes`, `takenAtMillis`, `takenIsCapture`, `width`, `height` and `durationMillis`. Optional `fingerprint` holds `algorithm`, `view` (`REDACTED` or `ORIGINAL`), `sizeBytes` (the fingerprint's source-byte length), and lowercase 64-character `sha256`. These are file hints, not permission to bind a foreign MediaStore row.

Import is **additive by collection UID and reference UID**: previously stored collections, references and memberships stay intact; importing again does not duplicate memberships. V1 contains no tombstones, deletion synchronization or replacement semantics. If an imported collection UID already exists with a different title, the local title wins; the divergence must be surfaced as a specific conflict reason by the conflict-reporting integration (follow-up serialized after #1585), never silently presented as a successful rename. Every imported ref starts locally unbound; `providerVersion` is only a portable hint, even if it matches the local device. Installation/provider-generation binding provenance is never exported.

Readers ignore unknown object fields. An unknown collection `kind` is skipped as a whole and its kind/index is available through `decodeWithReport`; known collection entries must be structurally valid. An unsupported version, malformed known entry, duplicate reference UID, repeated known collection UID or repeated membership refuses the entire manifest before any ledger mutation. A missing or JSON-null `providerVersion` decodes to Kotlin null. Missing optional `fingerprint` means no byte proof. No v1 version bump is implied.

Canonical, synthetic, independently parseable golden files live in [`test-fixtures/collections-v1/`](../../test-fixtures/collections-v1/). Consumers can use `minimal-v1.json` as a reference without running Atlas or opening its SQLite database. Imports should never be used to delete media or infer that a missing photo is gone.
## 4. Identity and reconciliation

### ORG-P1 observed MediaStore behavior — Android 15/API 35 emulator

Evidence: [Actions run 47921964793](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47921964793), artifact [ATLAS-android-UI-evidence-shard-0 (16110646100)](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47921964793/artifacts/16110646100), `ui-evidence/org-p1-probe.json`, produced at head `ad1b4d713344dc6aa67ffea74ab7c6f837b2f0ae`. One instrumented test passed. The table transcribes the **post-scan** row from that exact artifact; names are prefixed by synthetic run tag `orgp1_d6efb5df_`. All observed rows use `VOLUME_NAME=external_primary`. `—` means a default query found no row, not a missing artifact.

| Media and operation | `_ID` | `RELATIVE_PATH` | `DISPLAY_NAME` (without tag) | `SIZE` | `GENERATION_MODIFIED` | `IS_TRASHED` |
|---|---:|---|---|---:|---:|---:|
| JPEG baseline | 1000003049 | `Pictures/OrgP1ProbeA/` | `plain.jpg` | 779 | 29957 | 0 |
| JPEG rename | 1000003049 | `Pictures/OrgP1ProbeA/` | `plain_renamed.jpg` | 779 | 29963 | 0 |
| JPEG folder move | 1000003049 | `Pictures/OrgP1ProbeB/` | `plain_renamed.jpg` | 779 | 29964 | 0 |
| JPEG overwrite | 1000003049 | `Pictures/OrgP1ProbeB/` | `plain_renamed.jpg` | 792 | 29965 | 0 |
| JPEG trashed (include-trashed query) | 1000003049 | `Pictures/OrgP1ProbeB/` | `plain_renamed.jpg` | 792 | 29967 | 1 |
| JPEG restored | 1000003049 | `Pictures/OrgP1ProbeB/` | `plain_renamed.jpg` | 792 | 29970 | 0 |
| JPEG deleted and scanned | — | — | — | — | — | — |
| JPEG recreated, different bytes | **1000003049** | `Pictures/OrgP1ProbeB/` | `plain_renamed.jpg` | 775 | 29978 | 0 |
| MP4 baseline | 1000003052 | `Movies/OrgP1ProbeA/` | `clip.mp4` | 3317 | 29983 | 0 |
| MP4 rename | 1000003052 | `Movies/OrgP1ProbeA/` | `clip_renamed.mp4` | 3317 | 29989 | 0 |
| MP4 folder move | 1000003052 | `Movies/OrgP1ProbeB/` | `clip_renamed.mp4` | 3317 | 29990 | 0 |
| MP4 overwrite | 1000003052 | `Movies/OrgP1ProbeB/` | `clip_renamed.mp4` | 3358 | 29991 | 0 |
| MP4 trashed (include-trashed query) | 1000003052 | `Movies/OrgP1ProbeB/` | `clip_renamed.mp4` | 3358 | 29993 | 1 |
| MP4 restored | 1000003052 | `Movies/OrgP1ProbeB/` | `clip_renamed.mp4` | 3358 | 29996 | 0 |
| MP4 deleted and scanned | — | — | — | — | — | — |
| MP4 recreated, different bytes | **1000003052** | `Movies/OrgP1ProbeB/` | `clip_renamed.mp4` | 3295 | 30004 | 0 |

For both types, default queries by name/ID returned no row while trashed, while an include-trashed query found the original ID. Restoring made the ID visible again. After delete-and-scan, neither name nor ID was found; subsequent recreation **reused** the ID even though the bytes and sizes changed. The primary/external `MediaStore.getVersion` remained `1409:0640c53c-7ea0-42d0-b6fb-660798ee0f84` at baseline, all steps, and recreation. This disproves treating `volume + row ID + unchanged provider version` alone as sufficient identity proof after deletion. A row accepted without a new fingerprint or signature check can accidentally attach an old album membership to replacement bytes.

**GPS JPEG byte-view probe (no `ACCESS_MEDIA_LOCATION` grant).** Original file and plain content-URI read were both **1034 bytes** but differed: original SHA-256 `f0b464f6dcc1a24d2a7cb19f7518dc3223c817d37b82616c1342ad6010e80719`, URI SHA-256 `c2bc6e2ee3ea5dd048d0c9f8c1d16e95e0920aeea784875c9b1fcc7872a8ee6c`. Exactly **16 differing bytes in 14 contiguous ranges** (offsets from 149 through 228) were observed. The old probe called this `same_length_with_blanked_ranges` without testing whether the new values were blank; that label is not justified by this artifact. The corrected probe uses `same_length_different_bytes` and retains offsets/counts. Requesting the original via `MediaStore.setRequireOriginal` raised `java.lang.UnsupportedOperationException: Caller must hold ACCESS_MEDIA_LOCATION permission to access original`. No granted-permission comparison is claimed.

**Design implication:** Keep the sampled fingerprint and byte-view distinction, but guard against replacement even while the provider version stays constant; the seemingly stable row ID is a locator, not unconditional evidence of same media. Results here apply only to this tested emulator image.



The [#1566 probe](https://github.com/LPStruiksma/atlas-gallery/pull/1573) above found that rename, move, overwrite and trash kept the ID. Delete and recreation at the same path reused it under the same provider version. Atlas uses the ID to locate a candidate. It checks identity before publishing any album member.

| Proof | Meaning | Reads a file? |
|---|---|---|
| Exact local row | Same installation, volume, ID, known provider version, positive row generation, modification time, media kind and unchanged signature. With a stored fingerprint the path must also be unchanged. Any difference moves on to the proofs below. | No |
| Fingerprint | When a sample is stored and the row is not exactly bound, the same algorithm, byte view, size and digest must match. A mismatch vetoes that candidate. An unreadable or incompatible sample leaves it unproven. | First, middle and last 64 KiB, at most 16 candidates per reference |
| Capture without a fingerprint | Matching name, size and camera-written capture time on both sides, with compatible dimensions and duration. Filename and fallback dates do not count. | No |

Schema 3 upgrades populated v1 and v2 ledgers in place. Albums, reference UIDs, memberships, timestamps and living album data survive. Legacy rows start unbound. Atlas stores the installation ID outside Android backup and checks it against the ledger. Local bindings stay out of v1 exports. Every newly imported reference starts unbound even if the row and provider version coincide. Independent proof can establish a new local binding.

When the resolver proves that several references point to one original in the same pass, the ledger keeps the lowest auto-incremented reference ID and its export UID. Each album keeps one membership with its earliest addition time. A matching row hint alone cannot trigger a merge.

Schema 4 adds local redirects from retired IDs and UIDs to the survivor. The ledger updates redirects and memberships together, including redirects from previous merges. Remove Undo restores the original time through the old ID, and importing an older export by UID reuses the survivor. In living albums, Undo for Add and Remove follows the same redirects for pins and exclusions. A restored pin keeps the earliest addition time. The runtime publishes the committed memberships immediately. Only the surviving reference appears in new exports.

| Event | Result |
|---|---|
| Renamed or moved, same row | Update the hints after proof |
| Saved over or reverted in Atlas's editor | Stays in its albums; the written bytes become the new fingerprint |
| Edited or replaced in place by another app | Keep the membership and original evidence when the check fails |
| Provider reset or new phone | Require matching bytes or discriminating capture evidence. Path, name and size alone leave a choice |
| Moved to a new row, renamed | Relinked by fingerprint |
| Original deleted, byte-identical copy remains | Relinked to the copy: the same photo |
| Same name, size and date, different bytes | Refused by fingerprint |
| Two lookalikes without proof | Needs a choice |
| Trashed | Missing until proven again |
| Original volume unmounted | Inaccessible even if a copy is visible |
| Selected photos only | Inaccessible unless the original volume is mounted and a visible member with a stored fingerprint is still exactly bound, or a visible copy passes the byte check |

Without proof, `VOLUME_NOT_MOUNTED` takes precedence over `ACCESS_LIMITED`. With full access, lookalikes and replacements remain ambiguous. Otherwise a conflicting row gives `ROW_NOW_DIFFERENT` and an absent row gives `NO_CANDIDATE`. Neither outcome drops membership or fingerprints a suspected replacement as the original.

The synthetic reset test renumbers 1,000 members. Of 700 without camera dates and 300 with dates, half of each group have fingerprints. The expected result is 650 relinked, 350 ambiguous, zero live, missing or inaccessible, and 500 sample reads.

Limits stated plainly. The fingerprint samples the file, so it tells photos apart but is not proof against a crafted file, and it never authorizes Trash: Photo DNA's full SHA-256 keeps that job. The ORG-P1 no-permission GPS probe observed same-length but unequal bytes (not proven blanking). Each fingerprint therefore records the byte view observed, and different fingerprints from different byte views prove nothing. Equal ones are the same sampled bytes and count for the member's own row. An unchanged provider version also cannot by itself rule out a delete/recreate replacement that reuses the row ID. A cloud app that removes a local file and later restores a recompressed one yields a different file; Atlas reports it for a choice.

### List import (`ReferenceListMatcher`)

Name-only list import (`name`, `name<TAB>size`, or `name,size`) matches entries against the catalogue without reading file bytes. Distinct catalogue rows with the same case-insensitive name, byte size, and media kind—including identical-byte copies in different folders—are never coalesced by row order. When more than one distinct row matches without byte proof, `ReferenceListMatcher` reports `ListedMatch.Several` with all matching candidates in deterministic `(volumeName, id)` order so a person can choose or a later byte-proof step can resolve them. Malformed or unknown list entries keep their original diagnostics (`ListedMatch.NotFound`).

## 5. What shares what

| Kind of group | Source of truth | Shares the reference | Shares the ledger |
|---|---|---|---|
| Album (list) | Ledger | Yes | Yes |
| Folder | The filesystem, through MediaStore | No need | No |
| Favourites | Android's `IS_FAVORITE` | No need | No |
| Hidden items | Its own store today (#1177) | Should adopt (ORG-5) | May later |
| Saved search (#578) | A stored query, re-run | Only for pinned exceptions | Stores its definition as a collection kind later |
| People | Face index | Should adopt for confirmed assignments (ORG-6) | No: membership is per face, with its own review semantics |
| Places, types, Stories | Derived | No | No |
| Shared albums (#1294, #1307) | The sharing provider, with its own permissions | To link a local original to a shared item | No |

So: one reference for anything a person decides about a photo, one ledger for lists a person makes, and one read shape for the host (ORG-4) so a new kind of group stops needing its own route. Semantics and permissions stay with their owners.

## 6. Foundation plan

`featurecollections/**` is new code. Nothing existing imports it until a unit wires it in, so each step reverts cleanly and none blocks other Atlas work.

| Unit | What | Depends on | UI |
|---|---|---|---|
| **ORG-0** [#1565](https://github.com/LPStruiksma/atlas-gallery/issues/1565) | Reference, resolver, fingerprint, ledger, export file, list matcher, with synthetic tests at 250k | none | no |
| **ORG-P1** [#1566](https://github.com/LPStruiksma/atlas-gallery/issues/1566) | Emulator probe: row id through external rename, move, overwrite, trash and restore; bytes with and without media-location | none | no |
| **ORG-P2** | Owner phone check: does Samsung Gallery follow Android's favourite flag | none | no |
| **ORG-1** [#1567](https://github.com/LPStruiksma/atlas-gallery/issues/1567) | Runtime: ledger opened lazily, resolve on each published catalogue, background fingerprints, raw diagnostics counts | ORG-0 | no |
| **ORG-2** [#1568](https://github.com/LPStruiksma/atlas-gallery/issues/1568) | Albums in the app: create, Add to album sheet, album grid, Remove, Undo, "In albums" in Details; vocabulary amendment | ORG-1, design preflight | yes |
| **ORG-3** | Large albums: paged member reads, 100k-member open time on the emulator | ORG-1 | no |
| **ORG-4** | One read shape for every kind of group in the host; Favourites (#1189), Saved search (#578) and types (#576) plug into it | ORG-2 | no |
| **ORG-5** | Hidden items adopt the reference, so a provider reset cannot hide the wrong photo (#585) | ORG-1, #1177 merged | no |
| **ORG-6** | People's confirmed assignments adopt the reference, so naming work survives a new phone | ORG-1, #1546 settled | no |
| **ORG-7** | Export and restore in Settings, through the existing choose-a-file path; optional automatic copy to a chosen folder. The export must stream: at 250k memberships the file is about 46 MiB and building it as one JSON tree ran a 512 MiB test JVM out of memory (#1604) | ORG-2 | yes |
| **ORG-8** | Turn a folder of copies into an album and free the space; collect from a list of names | ORG-2, Trash #1188 | yes |
| **ORG-9** | Make a folder copy for other apps, with the storage cost shown first | ORG-2, #1185 | yes |
| **ORG-10** | Albums in Android's device-to-device transfer (manifest, owner merge, with PRIV-4 #1239) | ORG-1 | no |

ORG-1 as built (`CollectionsRuntime`):

- Idle until the album file exists: no file is opened or read for a person who never made an album. The cold-start disk cache is never resolved against; only a catalogue from a real scan, bound to the grant it was read under.
- One resolve per published catalogue, off the main thread; a newer catalogue cancels the older pass. Every album's view comes from that one pass. A snapshot carries the exact catalogue object it was computed from and is never shown for another.
- Before publishing: a member that has a stored fingerprint and whose row no longer matches its local binding exactly has its bytes checked. Other bytes at that spot make the member a choice ("replaced at its old place") and clear its binding, so later passes check its bytes until it is found by proof. A member whose installation, provider version, row generation, modified time, path and signature are all unchanged is not read again, so an unchanged library or an album edit costs no reads for existing members. Android 10 has no row generation, so there every member with a fingerprint is checked each time.
- Adding: on Android 10 a new member's bytes are sampled in the same transaction as the add, because the bytes are its only proof; a very large add therefore takes a little longer there. On later versions the first 16 photos of an add that have no camera date are sampled the same way, so a heart or rename right after the add cannot lose them. If Android 10 cannot read the photo, the member is a choice with reason `NEVER_SAMPLED` and the raw read error is logged.
- A sample is tied to the byte view it was read in. After the media-location permission changes, a member's own row stays in the album while its provider version, path, signature and modified time are unchanged (a heart moves none of these), or when its bytes read the same in both views, as they do without location tags. The background pass then replaces each such sample with one in the current view. A member from an older ledger has no stored modified time and needs a camera date instead, or a date that is itself the modified time. The update to schema 3 unbinds every member, so it marks the ones that were in their albums (`live_before_update`); the first resolve that can see the photo counts them as such and drops the mark, and limited access or an unmounted card leaves the mark. What stays a choice: a photo with location tags from an older ledger whose only date is in its file name, and one whose file was changed, moved or renamed, or that was in the trash or on an unmounted card, between the permission change and its new sample.
- Atlas's editor announces a Save or Revert (`OwnPhotoWrites`) before it writes: a member proven to be the old bytes stores the sample of the new ones beside its old proof. The next resolve reads the same row and accepts exactly those bytes, never the same bytes elsewhere. A write that failed or was cut off leaves both samples, and the file decides. If the album cannot be updated, the Save still succeeds and the raw reason is logged; the member then becomes a choice.
- An empty or damaged installation file is replaced by a new ID with the old text logged. Members lose their row binding and are proven again; albums stay.
- Background, in batches of 16 with a pause, only while Atlas is in the foreground or charging: the bounded fingerprint of album members that have none or one from the other byte view. Only album members and same-size candidates for them are ever read.
- Diagnostics are aggregate counts only (albums, references, memberships, unresolved by state and reason, without fingerprint, fingerprints taken, read failures, replaced found, last resolve time and catalogue size). Wiring them into the diagnostics export waits for that shared file to be free.

Earliest safe vertical slice: ORG-0, then ORG-1 and ORG-2. After ORG-2 the first journey works on the phone: one photo in three albums, no copies, folders untouched.

Rollback: every unit is a plain revert. The ledger file is private and additive; reverting the code leaves it unread, and no photo is ever written.

ORG-2 as built (first part, `featurecollections/AlbumsModel.kt`, `AlbumsUi.kt`, `AlbumActions.kt`):

- Albums home: an Albums section (lists; a New album card when there are none) above a Folders heading over the unchanged folder cards. Albums More starts with New album. Large type (font scale 1.5 and up) drops the home to two columns.
- Selection: Add to album is the pill's direct action and stays out of More. It opens one sheet: New album, albums most recently used first (Find an album past eight), then Move to folder ("Moves the file") and Copy to folder ("Makes a second file"), which open the existing folder picker.
- Album page: the normal grid, scoped by membership, with the count in words and "N photos are not on this phone" in the subtitle. More: Select, Rename album, Delete album ("Photos stay on your phone"). Inside an album the pill's direct action is Remove.
- Every change writes ledger rows only and says so in the one message line, with an exact Undo (Add undoes only what it added; Remove restores the original times; Delete restores the album and its members). No dialog.
- Proof: the emulator journey asserts the MediaStore row count and total bytes are unchanged after Add, Remove, Undo, Delete and Undo.
- Viewer (ORG-2b): More starts with Add to album whenever the QUICK-1 policy offers it for a library photo or video. It opens the same sheet with the albums only (Move and Copy to folder stay on the selection), and the message line with Undo shows above the filmstrip. Details gets one "In albums" row, absent when the item is in no album, with each album's name as tappable text; a name opens that album as a layer above the viewer, so Back returns to the same photo. Proof: the viewer journey asserts the MediaStore rows and bytes are unchanged after each Add.

## 7. Open owner choices

1. Albums travel with Android's phone-to-phone transfer (ORG-10). Recommended: yes. It is a manifest change, so it needs "merge N".
2. An automatic copy of the export file in a folder you choose, so a reinstall needs one tap (ORG-7). Recommended: yes, off until you pick the folder.
3. The Samsung favourite check on your phone (ORG-P2), two minutes, when convenient.

None of these blocks ORG-0 to ORG-2.
