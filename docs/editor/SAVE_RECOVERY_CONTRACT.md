# EDIT-3R: Save, Copy and Revert source-version and crash-recovery contract

Unit [#1147](https://github.com/LPStruiksma/atlas-gallery/issues/1147) (Spec rev 2, gap pass round 2 `Gaps: 0`), goal [#629](https://github.com/LPStruiksma/atlas-gallery/issues/629), parent [#633](https://github.com/LPStruiksma/atlas-gallery/issues/633). Owner words: “ensure full parity and similar UI and performance”, “a very central editing system”; every Atlas Save remains revertible.

**What this is.** A design contract, derived from the source at the stopped heads, that a revised EDIT-3 implementation (and the EDIT-4 shell that consumes it) must satisfy before Save/Revert resumes. **What this is not.** No production code, no test run, no UI design, no permission, manifest or spend change, no waiver. Everything under "Contract" and "Tests" below is **proposed**; the only executed evidence is the reading of the pinned source and the exact-head CI of the PR that adds this file. Strategy decides, with a separate pre-build review, whether a revised plan is safe; #1145 Dev does not resume automatically.

## 0. Evidence pins and legend

All line links are full-SHA permalinks; branches may move or vanish.

| Key | File | Pinned at |
| --- | --- | --- |
| SV | `featureeditor/save/EditorSaver.kt` | #1145 `2fbce7d9e248e07d72e46b60f611728a976a30c6` |
| ST | `featureeditor/save/EditorSaveStore.kt` | #1145 `2fbce7d9e248e07d72e46b60f611728a976a30c6` |
| SAVE | `docs/editor/SAVE.md` (not on main yet) | #1145 `2fbce7d9e248e07d72e46b60f611728a976a30c6` |
| CI | `featureeditor/ui/EditorCopyIntents.kt` | #1146 `a8a0082b494ee041b10cf4374003e51b5191bf09` |
| PL | `featureeditor/ui/EditorPhotoLoader.kt` | #1146 `a8a0082b494ee041b10cf4374003e51b5191bf09` |
| HO | `featureeditor/ui/AtlasEditorHost.kt` | #1146 `a8a0082b494ee041b10cf4374003e51b5191bf09` |
| SS | `featureeditor/ui/EditorShellState.kt` | #1146 `a8a0082b494ee041b10cf4374003e51b5191bf09` |
| RS | `EditorReturnState.kt` | #1146 `a8a0082b494ee041b10cf4374003e51b5191bf09` |
| GV | `GalleryViewer.kt` | #1146 `a8a0082b494ee041b10cf4374003e51b5191bf09` |
| SHELL | `docs/editor/EDIT4_SHELL.md` (not on main yet) | #1146 `a8a0082b494ee041b10cf4374003e51b5191bf09` |
| AI | `featureaiedit/save/AiEditSaver.kt` | live main `ba436a3326693ce9c676de824c2114806c25b71d` |
| VM | `featureaiedit/ui/AiEditViewModel.kt` | live main `ba436a3326693ce9c676de824c2114806c25b71d` |
| IDS | `featureidentity/save/IdentityEditSave.kt` | live main `ba436a3326693ce9c676de824c2114806c25b71d` |
| SP | `docs/ai-edit/SAVE_POLICY.md` | live main `ba436a3326693ce9c676de824c2114806c25b71d` |
| PAR | `docs/editor/PARITY.md` | live main `ba436a3326693ce9c676de824c2114806c25b71d` |
| AIU | `featureaiedit/save/AiEditSaver.kt` (session Undo) | #1066 `2774736be56bdef92dd3485eded876b6254da6ad` |
| AUP | `featureaiedit/save/AiEditUndoPolicy.kt` | #1066 `2774736be56bdef92dd3485eded876b6254da6ad` |

Code paths are under `app/src/main/java/nl/atlas/gallery/`. #1146 a8a0082 contains #1145 2fbce7d (it merged that head), so SV/ST are the same bytes in both.

Review findings this contract answers: round 1 [R1](https://github.com/LPStruiksma/atlas-gallery/pull/1145#issuecomment-7240406094) (head 0d3db82, 5 findings), round 2 [R2](https://github.com/LPStruiksma/atlas-gallery/pull/1145#issuecomment-7240789754) (head 2fbce7d, 3 findings), the shell gap in the [#1146 handoff](https://github.com/LPStruiksma/atlas-gallery/pull/1146#issuecomment-7240842771) (SG), and the 7 gaps of the [gap pass](https://github.com/LPStruiksma/atlas-gallery/issues/1147#issuecomment-7240885849) (GP1–GP7, answered as G1–G7 in the issue body).

## 1. Terms

- **Row identity** (`identity`): today `sha256(_ID, VOLUME_NAME, DATE_ADDED, OWNER_PACKAGE_NAME, GENERATION_ADDED on API 30+, MediaStore version)` ([SV:596–611](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L596-L611)). It names *which row*, not *which bytes*. A different identity at the same URI is positive evidence that the recorded row is gone (deleted, or the volume database was rebuilt).
- **Row version** (`rowVersion`, proposed): `GENERATION_MODIFIED` (API 30+), `DATE_MODIFIED`, `SIZE`. Evidence only: a *changed* row version is positive evidence of a modification; an *unchanged* one proves nothing (the scanner can lag), so the digest stays authoritative. API 29 has no generation: digest only. Atlas already reads `GENERATION_MODIFIED` elsewhere (`featuremedia/MicroWarmMediaSource.kt`).
- **View** and **view digest**: the bytes Atlas can read through a given descriptor. `UNREDACTED` = read through an `rw` descriptor (own row, or after write consent; MediaProvider never redacts it, [SV:628–642](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L628-L642)). `REDACTED` = read-only open of another app's photo without `ACCESS_MEDIA_LOCATION`: GPS EXIF zeroed ([SAVE:19–21](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/docs/editor/SAVE.md?plain=1#L19-L21)). A digest is only comparable with a digest of the **same view**. Comparing across views is *unknown*, never conflict.
- **Open snapshot** (proposed): what the editor opened and rendered: `{uri, identity, rowVersion, view, viewDigest, bytesRef}` where `bytesRef` is a private copy of exactly the bytes that were decoded for preview and export.
- **Record**: the per-URI journal directory `noBackupFilesDir/editor-save/<sha256(uri)>/` ([ST:47–53](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L47-L53)) with `meta.properties` as the single commit point ([ST:250–265](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L250-L265)).
- **Recovery version**: a content-addressed, digest-verified private copy of bytes that existed in a MediaStore row before Atlas overwrote them (the existing `original.bin` is one; G3 adds the others). Referenced by the record until explicit informed discard.
- **Intent key** (G4): `sha256(contractVersion, sourceIdentity, view, viewDigest, recipeSha, baseSha, mode, outputPolicy)`. `outputPolicy` = output format, `keepLocation`, metadata profile (`EDITOR_CARRY_ALL` or `AI_ALLOWLIST`), provenance profile (none, or AI label + lineage).
- **Version token** (proposed): what a confirmation is bound to: `{identity, rowVersion, view, digest, recordSeq}` where `recordSeq` increments on every meta write. Lives in shell state (saveable), is never trusted alone: the saver re-reads and compares before acting.
- **Evidence classes** (G2): `CLEAN` (exact expected match), `POSITIVE` (a readable fact contradicts the expectation: different identity, changed row version, readable different digest in the same view, confirmed absence, explicit provider refusal count), `UNKNOWN` (SecurityException or declined consent, unmounted volume, null cursor, provider exception, unreadable/corrupt/unsupported journal, IO error in private storage, cross-view comparison).
- **Boundary**: a point between two durable effects (private file write, provider mutation) where the process can die. IDs below (`IP-*`, `CP-*`, `RV-*`, `RS-*`, `RC-*`, `RM-*`, `SH-*`).

## 2. Source-first inventory at the stopped heads (G7)

Every durable write and provider call, per operation, with what happens today on crash, denial and external edit. "Today" is the behaviour of the pinned code; the contract column names the row of section 3–9 that replaces it. A provider *read/query* is listed where its failure changes the outcome.

### 2.1 Common reads and checks

| ID | Call | Today on failure / denial | Today on external edit | Contract |
| --- | --- | --- | --- | --- |
| Q-FACTS | `sourceFacts` query ([SV:571–594](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L571-L594)) | throws (no typed result) | n/a | §6 UNKNOWN, typed |
| Q-ID | `mediaIdentity` query ([SV:596–611](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L596-L611)) | throws | identity differs → `check` fails | §6: differs = POSITIVE |
| Q-CONSENT | `writeConsent`: open `rw`, close ([SV:664–676](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L664-L676)) | consent IntentSender; API 29 non-recoverable SecurityException rethrown | n/a | §3 consent boundary |
| Q-RW | `readWritable` ([SV:637–642](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L637-L642)) | throws "Cannot read unredacted media" | returns new bytes | view `UNREDACTED` |
| Q-RO | `read`: tries `rw`, `setRequireOriginal`, then plain ([SV:644–655](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L644-L655)) | may silently return a **redacted** view | returns new bytes | view must be recorded (§3) |
| Q-ROW | `copyRow` query incl. pending ([SV:321–336](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L321-L336)) | throws "Copy row inaccessible" (also for a missing row) | n/a | §5: absent vs unknown |
| P-WRITE | `writeVerified`: `openOutputStream("wt")`, write, read back ([SV:657–662](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L657-L662)) | throws; truncation may have happened | readback mismatch throws | §7 residual race |
| W-TMP | `encode` temp file in `cacheDir` ([SV:379–390](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L379-L390)) | crash leaves an unjournaled temp with edited pixels and EXIF (incl. GPS) | n/a | §8 GC |
| M-REC | `recoverBlocking` on every save, revert, resumeCopy and open ([SV:199](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L199), [SV:476](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L476), [SV:143](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L143), [PL:77–82](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L77-L82)) | per-record conflict list; may **publish or delete other app-owned pending rows** ([SV:540–559](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L540-L559)) | n/a | §5, §8 |

### 2.2 Save in place ([SV:195–256](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L195-L256), store [ST:104–160](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L104-L160))

| ID | Effect | Crash after this, before next | Denial | External edit | Contract |
| --- | --- | --- | --- | --- | --- |
| IP-0 | none yet; reads Q-FACTS, Q-CONSENT, Q-RW, Q-ID, record ([SV:205–219](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L205-L219)) | nothing changed | `NeedsWriteConsent` | **never-saved photo:** B is read as `current` and journaled as original and base although the caller rendered A (R2-1). **Saved photo:** `check` "Media changed outside Atlas" with no exit (SG) | §3 A1–A6, §4 G1 |
| IP-1 | `original.bin` atomic write, only for a new record or a COPY record edited in place ([ST:114–122](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L114-L122)) | meta-less dir (new record) or COPY record with extra file; safe, never GC'd | n/a | n/a | §8 GC |
| IP-2 | base blob ([ST:126](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L126)) | orphan blob | n/a | n/a | §8 |
| IP-3 | recipe blob ([ST:127](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L127)) | orphan blob | n/a | n/a | §8 |
| IP-4 | `pending.bin` ([ST:128](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L128)) | orphan file | n/a | n/a | §8 |
| IP-5 | meta → `WRITING` ([ST:129–136](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L129-L136)) | recovery: digest = before-write → abort ([SV:528](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L528)) | n/a | digest ≠ both → conflict, `Interrupted` UI | §3, §6 |
| IP-6 | (hook) `beforeMediaWrite`, then verify journal, recheck identity and bytes ([SV:241–251](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L241-L251)) | as IP-5 | as IP-5 | `check` fails, journal kept as WRITING, conflict next open | §7 final recheck |
| IP-7 | P-WRITE truncate + write + readback ([SV:252](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L252)) | partial bytes: conflict, explicit `resolveInterruptedWrite` | n/a | a write by C after the recheck is lost (no CAS) | §7 |
| IP-8 | meta → `COMMITTED` ([ST:145–159](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L145-L159)) | committed; `pending.bin` orphan until next prepare | n/a | n/a | — |
| IP-9 | `pending.bin` delete ([ST:159](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L159)) | — | — | — | — |
| IP-10 | Main: clear viewer cache, `onRefresh`, `onSaved` ([SV:117–121](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L117-L121)) → shell exit `SavedInPlace` → `EditorReturnState.savedInPlace` ([HO:189–194](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L189-L194), [GV:1191](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/GalleryViewer.kt#L1191), [RS:22–28](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/EditorReturnState.kt#L22-L28)) | in memory only; a crash after IP-8 shows the old bitmap until the next normal cache miss | — | — | §9 consumers |

Not retained today: the pre-write bytes of the **second and later** Save (they equal the previous Atlas output, `savedSha`), and of any confirmed resolve or Revert over external bytes (IP-7, RV-3, RS-2): G3.

### 2.3 Save as copy ([SV:258–304](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L258-L304), store [ST:184–240](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L184-L240))

| ID | Effect | Crash after this, before next | Denial / failure | External edit | Contract |
| --- | --- | --- | --- | --- | --- |
| CP-0 | reads; `copyReceipt` for the request ID ([SV:200–204](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L200-L204), [SV:306–319](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L306-L319)) | — | mismatched reuse throws, no exit | source change between open and Save: render of A, journal base B or A per record (R2-1) | §3, §5 |
| CP-1 | `existingNames` query, name picked ([SV:263](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L263), [SV:613–621](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L613-L621)) | — | throws | another app may take the name before CP-6 (provider renames or refuses) | §5 C8 |
| CP-2 | **insert pending row** ([SV:265–274](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L265-L274)) | invisible pending row, not journaled, expires on its own | throws | n/a | §5 C1 |
| CP-3 | Q-ID of new row ([SV:277](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L277)) | as CP-2 | throws, row leaks until expiry | n/a | §5 C1 |
| CP-4 | base blob, recipe blob, `pending.bin`, meta `COPY_PENDING`, request index ([ST:189–198](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L189-L198)) | recovery reconciles exact owned row ([SV:540–559](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L540-L559)) | — | — | §5 |
| CP-5 | P-WRITE into the pending row ([SV:286](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L286)) | exact owned pending, digest ≠ pending → recovery **deletes row first, then releases** ([SV:550–552](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L550-L552)) | failure path deletes row then releases ([SV:290–300](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L290-L300)) | n/a | §5 C3–C5 (R2-3) |
| CP-6 | publish: rename + `IS_PENDING=0` in one update ([SV:338–347](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L338-L347)) | published, `COPY_PENDING`: recovery commits if digest matches ([SV:554–558](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L554-L558)) | count ≠ 1 throws; row stays pending with complete bytes → recovery publishes again later (loop if refusal persists) | n/a | §5 C6, C8 |
| CP-7 | meta → `COMMITTED` ([ST:201–206](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L201-L206)) | done | — | — | — |
| CP-8 | shell clears its copy intent ([HO:189](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L189)) | `resumeCopy` on next open reports "Saved as copy" ([HO:115–119](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L115-L119)) | — | — | §5 C7 |
| CP-X | failure path: delete exact owned incomplete row (P-DELETE) then `discardUnpublishedCopy` (index delete, record clear) ([SV:293–298](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L293-L298), [ST:231–240](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L231-L240)) | **death after delete, before release: `COPY_PENDING` + index point at a missing row; every recovery fails Q-ROW; `copyReceipt` refuses; no API resolves it** (R2-3) | delete refused → record kept | — | §5 C3–C5 |

### 2.4 Revert ([SV:475–494](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L475-L494))

| ID | Effect | Crash after this, before next | Denial | External edit | Contract |
| --- | --- | --- | --- | --- | --- |
| RV-0 | reads; `ChangedOutside` if digest ≠ saved and `force` false ([SV:478–485](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L478-L485)) | — | `NeedsWriteConsent` | `ChangedOutside` is **unversioned**; a later `force = true` writes over whatever is there then (R2-2). The shell never passes `force` ([HO:214](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L214), [HO:223](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L223)) | §4 B1–B6 |
| RV-1 | meta → `REVERTING` with before-write digest ([ST:171–176](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L171-L176)) | recovery: digest = original → clear; = before-write → abort ([SV:532–538](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L532-L538)) | — | digest ≠ both → conflict | §6 |
| RV-2 | recheck identity + bytes ([SV:488–490](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L488-L490)) | as RV-1 | — | `check` fails, REVERTING kept | §7 |
| RV-3 | P-WRITE original bytes ([SV:491](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L491)) | partial: conflict → `resolveInterruptedWrite` writes original again over the observed bytes ([SV:171–191](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L171-L191)) | — | C after recheck lost; **pre-Revert bytes are not retained** | §7 G3 |
| RV-4 | `store.clear`: atomic move to `.discard-<uuid>` then recursive delete ([ST:242–248](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L242-L248)) | `.discard-*` dir never collected: `entries()` skips non-hex names ([ST:88–96](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L88-L96)) | — | — | §8 GC |
| RV-5 | Main refresh, shell `onPhotoChanged` + reopen ([SV:130–134](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L130-L134), [HO:215–218](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L215-L218)) | — | — | — | §9 |

### 2.5 Resolve interrupted write ([SV:167–191](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L167-L191), shell [HO:234–260](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L234-L260))

| ID | Effect | Crash after this | Denial | External edit | Contract |
| --- | --- | --- | --- | --- | --- |
| RS-0 | `checkNotNull` record, `check` state WRITING/REVERTING ([SV:174–175](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L174-L175)) | — | a repeated Finish after success throws instead of a typed result; shell maps to reopen ([HO:253–258](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L253-L258)) | — | §6 typed |
| RS-1 | identity, consent, journal verify, recheck digest = `observedSha` ([SV:176–185](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L176-L185)) | — | `NeedsWriteConsent` | changed → `ChangedAgain` | §4 (already version-bound) |
| RS-2 | P-WRITE intended bytes ([SV:186](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L186)) | as IP-7 / RV-3 | — | **observed bytes not retained before overwrite** | §7 G3 |
| RS-3 | commit (WRITING) or clear (REVERTING) ([SV:187–188](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L187-L188)) | — | — | — | — |

### 2.6 Recover ([SV:510–567](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L510-L567)) and resumeCopy ([SV:138–146](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L138-L146), [PL:110–124](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L110-L124))

| ID | Effect | Today | Contract |
| --- | --- | --- | --- |
| RC-W | WRITING: commit on pending digest, abort on before-write, else conflict ([SV:523–531](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L523-L531)) | exact; ambiguous kept | keep; add retained-version refs §7 |
| RC-R | REVERTING: clear on original, abort on before-write, else conflict ([SV:532–539](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L532-L539)) | exact | keep |
| RC-C1 | COPY_PENDING pending + complete → publish + commit ([SV:544–548](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L544-L548)) | automatic provider mutation on an app-owned row during *any* open | allowed (exact owned, never visible-row delete) §5 |
| RC-C2 | COPY_PENDING pending + incomplete → delete row, then release ([SV:549–552](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L549-L552)) | same non-recoverable gap as CP-X | §5 C3 |
| RC-C3 | COPY_PENDING published → commit if digest matches ([SV:554–558](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L554-L558)) | published copy changed → conflict forever | §5 C6 |
| RC-X | any exception → conflict, artifacts kept ([SV:561–564](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L561-L564)) | UNKNOWN and POSITIVE not separated; missing row = unreadable | §6 |
| RM-1 | `resumeCopy`: recover, then `copyReceipt` ([SV:139–146](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L139-L146)) | null = never journaled → shell drops intent; exception → intent kept, user sees nothing ([PL:115–124](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L115-L124)) | §5 C7 |
| SH-1 | `EditorCopyIntents.begin`: `retry=false` **overwrites** an existing intent for the same source, even unresolved ([CI:22–30](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L22-L30)) | lost request ID → a second visible copy is possible | §5 C9, §8 |
| SH-2 | intent file write: `writeText` + `renameTo`, no fsync, no version ([CI:51–57](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L51-L57)); unreadable file → `null` ([CI:45–49](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L45-L49)) | silent "no intent" | §8 |
| SH-3 | consent continuations `pendingSave/Revert/Resolve` are `remember`, not saveable ([HO:103–105](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L103-L105)) | activity recreation during the system dialog drops the continuation; user taps again; nothing written | keep, document §9 |
| SH-4 | `export` decodes `photo.pixels` again at Save time and after consent ([PL:158–178](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L158-L178), [HO:164](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L164), [HO:182](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L182)) | for a `Media` source the exported pixels are the **current** bytes, not the opened ones (strengthens R2-1) | §3 A2 |
| SH-5 | open decodes through a read-only `ImageDecoder` source ([PL:35–37](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L35-L37), [PL:128–139](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L128-L139)) | open view is REDACTED for other apps' photos; saver digests are UNREDACTED: no common digest exists today | §3 A1 |

### 2.7 Other source observations (not in R1/R2)

| # | Observation | Pin | Severity | Contract |
| --- | --- | --- | --- | --- |
| N1 | `.discard-*` directories from an interrupted `clear` are never collected | [ST:242–248](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L242-L248), [ST:88–96](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L88-L96) | storage, privacy | §8 |
| N2 | Clearing a COPY record (Revert of a copy edited in place) leaves its `copy-request-*` index; that request ID then fails "Copy receipt missing" forever | [ST:211–216](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L211-L216), [ST:242–248](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L242-L248) | stuck retry | §5 C7, §8 |
| N3 | An in-place Save of a copy turns its record into `IN_PLACE` but keeps `requestId`; `copyReceipt` then fails `kind == COPY` for that request | [ST:129–134](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L129-L134), [SV:308](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L308) | stuck retry | §5 C7 |
| N4 | A copy intent binds only the recipe, not source identity, view digest, mode or output policy | [CI:20–30](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L20-L30) | wrong reuse | §5 C9 |
| N5 | `atomicWrite` fsyncs the file but not the parent directory after rename | [ST:267–272](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L267-L272) | power-loss durability unproven (process death is fine) | §7 F5 |
| N6 | Reopen compares `read()` (may be REDACTED once a consent grant is gone) with an UNREDACTED `savedSha`; a mismatch is read as "changed outside" | [SV:496–506](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L496-L506), [SV:644–655](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L644-L655) | false conflict | §3 A5 |
| N7 | A refused publish (CP-6) leaves a complete owned pending row that recovery tries to publish on every open, with no exit | [SV:338–347](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L338-L347), [SV:544–548](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L544-L548) | loop | §5 C8 |
| N8 | EditorSaver and AiEditSaver use two separate process-wide mutexes | [SV:678–679](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L678-L679), [AI:388](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L388) | compatible today (AI never writes a source) | §5 G4 table |
| N9 | AI recovery treats "row not visible, wrong owner or wrong folder" as absent and drops the intent (never deletes) | [AI:293–300](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L293-L300) | lineage evidence lost, no data loss | §9 EDIT-5 |
| N10 | AI `copyExif` reads the original read-only, so `keepGps = true` on another app's photo copies a redacted location | [AI:108–109](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L108-L109) | AI policy note | §9 EDIT-5 |
| N11 | `abortPending` leaves next-blobs, and for a COPY record edited in place leaves the new `original.bin` and `originalSha` | [ST:162–169](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L162-L169) | harmless, un-GC'd | §8 |

## 3. Contract A: immutable open/render source (Done A; R2-1, SH-4, SH-5, N6)

**Invariant A.** A Save (either mode) writes, journals and reports a result only for the exact bytes the user saw and edited, identified by the open snapshot. If the row no longer holds them, nothing is written over it, and the user gets an exit (§4).

| # | When | Precondition | Durable effect | Provider op | Observable result | Restart | Fail-closed outcome |
| --- | --- | --- | --- | --- | --- | --- | --- |
| A1 | Open | MediaStore image row | private open snapshot: copy the bytes once, digest them, record `{identity, rowVersion, view, viewDigest}`; decode preview **and later export** from this copy only | one read: `rw` if already writable (view UNREDACTED), else read-only (view REDACTED); never `setRequireOriginal` (needs a permission Atlas does not hold) | editor opens; snapshot id in shell state (saveable) | snapshot files are session scratch; GC on start (§8) | read fails → `Unavailable` (UNKNOWN: retry); no snapshot, no Save |
| A2 | Export | snapshot exists | none | none | `EditedImageSource` rendered from snapshot bytes, never from the live URI (replaces SH-4) | — | snapshot missing or digest mismatch → `Reopen needed` (POSITIVE for private damage) |
| A3 | Save in place, before consent | snapshot | none | Q-ID, Q-CONSENT | identity ≠ snapshot → `ChangedSinceOpen` (POSITIVE) before asking consent; else `NeedsWriteConsent` or continue | — | Q-ID UNKNOWN → typed `Unavailable(retry)`, nothing written |
| A4 | Save in place, after consent (and every retry) | consent granted | none until all checks pass | Q-ID; `rw` read U (UNREDACTED); if snapshot view is REDACTED also a read-only read R | identity = snapshot; rowVersion unchanged where available; digest(same view as snapshot) = `viewDigest` (U if UNREDACTED, R if REDACTED) | — | any POSITIVE → `ChangedSinceOpen(token)` → §4 G1; UNKNOWN → `Unavailable(retry)`; **never** journal U as original or base unless A4 passed |
| A5 | Reopen of an Atlas-saved photo | COMMITTED record | record stores `savedSha` (UNREDACTED) **and** `savedViewSha` (REDACTED view of the same output, read right after IP-7) | read in the best available view | compare only like with like: UNREDACTED↔`savedSha`, REDACTED↔`savedViewSha` | — | only a cross-view comparison available → UNKNOWN (open read-only from current bytes, offer retry); **not** "changed outside" (fixes N6) |
| A6 | Save as copy | snapshot | as §5 | source read in the snapshot's view | source digest (same view) = `viewDigest`, or the copy uses the snapshot/base bytes it already holds | — | POSITIVE: the copy may still proceed **from the snapshot bytes** the user saw (it never writes the source); output EXIF comes from those bytes. UNKNOWN: same (copy needs no further source read). Report `xmpCarried`/location honestly |

Redacted vs unredacted: the render pixels of a REDACTED and UNREDACTED view are identical (redaction only zeroes GPS EXIF), so A1's REDACTED snapshot renders the same picture. **Residual (F2):** a change that only touches GPS EXIF between open and Save on another app's photo is invisible in the REDACTED view; Atlas cannot see it without `ACCESS_MEDIA_LOCATION` (owner-gated, not requested here). `rowVersion` (API 30+) narrows it: a changed generation is POSITIVE even when the redacted digest matches. The journaled original is always the UNREDACTED U read after consent, so Revert stays byte-exact.

URI reuse: identity includes `DATE_ADDED`, `GENERATION_ADDED` and the volume database version; a reused `_ID` after deletion or a rebuilt database yields a different identity → POSITIVE "row gone". A stored snapshot or record is never applied to a different identity.

## 4. Contract B: version-bound confirmation (Done B; R2-2) and G1 external edit

### 4.1 Revert and every confirmed overwrite

`force: Boolean` is retired. Every user confirmation that permits writing over bytes Atlas did not write is a version token.

| # | State | Precondition | Durable effect | Provider op | Result | Restart | Fail-closed |
| --- | --- | --- | --- | --- | --- | --- | --- |
| B1 | Revert, unchanged | COMMITTED IN_PLACE; identity = record; digest = `savedSha` | G3 pre-write retain (dedup: equals the Atlas output, may already be retained), meta `REVERTING` | Q-CONSENT, Q-RW, final recheck, P-WRITE original | `Reverted`; record keeps retained versions per §8 (not deleted outright as today RV-4) | RC-R | see §6 |
| B2 | Revert, external B present | digest = B ≠ `savedSha`, identity same | none | reads only | `ChangedOutside(token{identity,rowVersion,UNREDACTED,B,recordSeq})` | — | — |
| B3 | User confirms "Revert anyway" with token(B) | — | after consent: re-read; **only if** identity, rowVersion and digest = token: retain B verified (G3), meta `REVERTING{beforeWrite=B, token}` | final recheck then P-WRITE | `Reverted`; B recoverable as a copy | RC-R with B as before-write | consent declined → nothing; |
| B4 | C appears before confirm or during consent | digest = C ≠ B | none | — | `ChangedAgain(token(C))`: the B approval is void; ask again with C | — | **C untouched** |
| B5 | Repeated / double confirm | token already consumed (`recordSeq` moved) | none | — | `AlreadyDone` or `ChangedAgain`, typed, never an exception (fixes RS-0) | — | — |
| B6 | Consent round trip | any token | — | — | the token survives activity recreation (saveable); after `RESULT_OK` the saver re-reads, never trusts the pre-consent read | — | — |

`resolveInterruptedWrite(uri, observedSha)` already binds to a digest ([SV:171–191](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L171-L191)); it adopts the same token (adds identity, rowVersion, recordSeq) and G3 retention of the observed bytes before RS-2.

### 4.2 G1: stale record, external version, fresh lineage (SG, GP1)

A COMMITTED record whose row (same identity) now holds bytes B ≠ `savedSha` is **stale**. Atlas never adopts B as the recipe base of the old record and never carries the old recipe onto B.

| # | State | User-visible exit | Durable effect | Provider op | Result | Restart |
| --- | --- | --- | --- | --- | --- | --- |
| G1-1 | Open finds stale record | **Leave** (close), **Edit current version** (read-only until consent below), **Revert to Atlas original** (B3 path), **Restore earlier Atlas version as copy** | none at open | reads | editor opens read-only on a snapshot of B (A1), labelled as the external version | — |
| G1-2 | User chooses Edit current version, then Save in place | fresh consent bound to `token(B)` (identity + digest of B) | new lineage: the old record moves to `lineages/<n>/` **as a whole** (original, recipe, base, retained versions) and stays referenced; a new current record starts with `original = B` (verified U read), base = B | Q-CONSENT, A4 checks against token(B) | Saved; Revert now restores **B** byte for byte; the previous Atlas original/recipe are recoverable only as a separate copy (never written over the row silently) | crash before the meta swap: old record still current (no change); after: new record current, old lineage listed |
| G1-3 | B changes again (C) before G1-2 commits | — | none | — | `ChangedAgain(token(C))`, the fresh consent is void | — |
| G1-4 | Save as copy from the stale photo | — | copy record only (§5), base = snapshot of B; the stale in-place record is untouched | insert/publish | copy saved; stale record and its recovery bytes untouched | §5 |
| G1-5 | Restore earlier Atlas version (from any lineage) | explicit choice | none to the row | insert new item from the retained bytes (§5 copy transaction, `outputPolicy = byte-exact`) | new copy holding those exact bytes | §5 |

The lineage swap (G1-2) is one meta write: `current → lineages/<seq>` is recorded in the new meta before the old meta is moved, and recovery accepts either "old current, no new" or "new current referencing old lineage". There is no state in which neither exists.

## 5. Contract C: copy transaction, exact owned row, same-intent retry (Done C; R1-5, R2-3, N2, N3, N4, N7, SH-1)

States per copy record: `COPY_PENDING` → (`COPY_PUBLISHED` →) `COMMITTED`, or `COPY_DISCARDING` → `RELEASED` (tombstone).

| # | State / step | Precondition | Durable effect | Provider op | Result | Restart reconciliation | Fail-closed |
| --- | --- | --- | --- | --- | --- | --- | --- |
| C1 | Insert | intent key bound to request ID (C9); storage admitted (§7) | **before insert:** request record `{requestId, intentKey, token, volume, relativePath}` (state `COPY_INTENT`) | insert pending row with token name | row URI journaled at once (`COPY_PENDING`) | `COPY_INTENT` without URI: find only the token-named, app-owned pending row in that folder (the AI saver's rule, [AI:339–365](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L339-L365)); none → release intent | never sweep by prefix; never touch a non-token row |
| C2 | Write + verify | exact owned pending row (identity, owner, pending, token name) | none | P-WRITE | pending row holds `pendingSha` | RC-C1 | — |
| C3 | Incomplete owned pending row must go | exact owned, pending, digest ≠ `pendingSha` | **meta → `COPY_DISCARDING` first** | then delete exact URI | row gone | `COPY_DISCARDING`: query exact row → confirmed absent (C4) → release; still present and still exact owned pending → delete again; anything else → conflict | delete refused or UNKNOWN → keep `COPY_DISCARDING`, retry later; **never** release while the row may exist |
| C4 | Confirmed absence | — | — | exact-URI query with `setIncludePending` on a **mounted** volume returns a cursor with **zero rows**, the volume collection query in the same call succeeds, no SecurityException | POSITIVE absent | — | null cursor, SecurityException, unmounted volume, provider exception → UNKNOWN, record kept |
| C5 | Release | confirmed absent (C4) in `COPY_DISCARDING` or `COPY_PENDING` | request index → **tombstone** `{requestId, intentKey, outcome: GONE}`; record cleared | none | same-ID retry returns `CopyGone` (typed), never a silent new copy; the shell asks for a new intent | idempotent: tombstone present = done | — |
| C6 | Publish | complete owned pending row | meta `COPY_PUBLISHING` | one update: rename + `IS_PENDING=0` | `COMMITTED` after meta | published row + `COPY_PUBLISHING` → commit if digest matches; published but digest differs → **keep both** (it is a visible user item now): record `COMMITTED_CHANGED`, no delete, no retry write | — |
| C7 | Same-ID retry / resumeCopy | request ID known | none | read copy | committed copy matching intent key → `Saved` (existing result); tombstone → `CopyGone`; request whose record became IN_PLACE (N3) or was cleared (N2) → the request outcome stays `PUBLISHED(uri)` in the request index, independent of later edits of the copy | — | intent key differs → `IntentMismatch` (POSITIVE, typed) |
| C8 | Publish refused (N7) | update count ≠ 1 | attempt counter in meta | — | after 3 refusals: typed `CopyStuck` with exits **Try again**, **Discard pending copy** (C3 path, only for an unpublished owned row) | — | never auto-delete a complete pending row without the user's choice |
| C9 | Request ID issuance (shell) | — | `EditorCopyIntents` v2 stores `{requestId, intentKey, state}`; `begin(retry = false)` **refuses to overwrite** an unresolved intent: it first reconciles (C7) and only then issues a new ID | — | one visible copy per intent | intent file fsynced, versioned (§8) | unreadable intent file → UNKNOWN: keep file, offer Try again, never treat as "no intent" |

Published copies are never deleted or duplicated by retry or recovery (C3 deletes only unpublished exact owned rows; C5 tombstones prevent a silent second copy). A published copy that the user or another Atlas path (AI session Undo, [AIU:375–430](https://github.com/LPStruiksma/atlas-gallery/blob/2774736be56bdef92dd3485eded876b6254da6ad/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L375-L430)) deletes is detected by C4 on next access and its record released to a tombstone.

## 6. G2: evidence, unknown and exits for every non-success transition

| Situation | Class | May block | Must not block | Exits |
| --- | --- | --- | --- | --- |
| Identity differs (row deleted, URI reused, DB rebuilt) | POSITIVE | any write to that URI for that record | opening the current row as a new photo; copy; other photos | Leave; Restore retained versions as copy; Discard record (informed) |
| Same identity, readable different digest, same view | POSITIVE | in-place write bound to old token | read-only open, copy from snapshot, G1 fresh lineage | G1 exits; version-bound Revert |
| Row version changed, digest matches (redacted view) | POSITIVE (F2) | in-place write | copy from snapshot | Reopen from current; Leave |
| Confirmed absent (C4) | POSITIVE | — | everything | Release / tombstone (copy); Restore retained as copy (in place) |
| Consent declined | UNKNOWN (user) | that write | everything else | Try again; Save as copy; Leave |
| SecurityException on read | UNKNOWN | writes/deletes on that row | open of other photos, copy from snapshot, editing | Try again |
| Volume unmounted | UNKNOWN | writes/deletes on that volume | other volumes | Try again when mounted |
| Null cursor / provider exception | UNKNOWN | writes/deletes on that row | others | Try again |
| Journal corrupt / digest mismatch of a blob | POSITIVE (private damage) | writes needing that blob | writes not needing it; recovery bytes that still verify are kept and exportable | Recover verifiable versions as copy; Discard damaged record (informed) |
| Journal version unsupported (newer) | POSITIVE (format) | all writes to that root | reads, rendering, AI copy (separate store) | Update app; Leave |
| Interrupted write, digest = neither | UNKNOWN (cannot tell partial from external) | auto write | read-only open, copy | Finish saving (token); Leave as is; Recover original as copy |
| Insufficient private storage | POSITIVE | the mutation that needs it | copy if it fits; reads | Free space; Save as copy; Discard eligible versions (informed) |
| Other records unresolved (noise) | — | **nothing** for this photo | a clean, unrelated photo always saves | — |

Rules. An UNKNOWN may stop an irreversible write or delete **on the identity it concerns**, never unrelated reads, renders, copies or other photos. Recovery of one record never blocks another ([SV:510–567](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L510-L567) already isolates per record; keep it). The sole verified recovery bytes are never discarded to unblock anything; "Discard" is an explicit, informed, version-bound choice that the UI names. Every exit has a test (T-G2-*).

## 7. G3: pre-write retention, storage admission, residual race, go/no-go

**Retain before every in-place overwrite** (Save, confirmed Revert, resolve, G1 lineage write, restore): after consent, read the exact pre-write bytes X through `rw`, check digest = the token / expected digest, write X as a content-addressed version blob, fsync file **and** directory (fixes N5), read back and verify, reference it in meta (`retained[] = {sha, reason: ORIGINAL|PRE_WRITE|PRE_REVERT|LINEAGE, createdAt}`), and only then the final recheck and P-WRITE. Identical bytes are stored once (dedup by digest). Atlas's own previous output is a prior version too and is retained (strict reading of G3); Strategy may relax that only with an explicit decision (O4).

**Final recheck** sits immediately before `openOutputStream("wt")`: identity, rowVersion, digest of a fresh `rw` read = X. Between that read and the truncate there is no suspension, encode, consent, journal write or other IO.

**Storage admission** before any mutation: `needed = size(X if not already retained) + size(pending) + size(new base/recipe blobs) + reserve`, `reserve = max(64 MiB, 2 × largest blob)`, checked with `StatFs` on `noBackupFilesDir`. Short → typed `InsufficientStorage(needed)` before anything is written; nothing is evicted silently. A recovery version is released only by: explicit informed discard; a verified lossless export of those exact bytes to a new item that the user kept; or Revert/restore that made it the row's verified content and a newer retained version covers what was overwritten.

**Recovery** is a new copy (C transaction with byte-exact output) or a separately confirmed, version-bound restore (B3 rules). Never an implicit overwrite.

**Residual race (no MediaStore CAS).** Bytes C written by another app after the final recheck and before or during Atlas's truncate-write are lost and cannot be captured by this scheme. Atlas detects a writer that lands *after* its write (readback mismatch → state WRITING with unknown digest → explicit resolution, both sides retained), not one that lands inside the window. Android offers no compare-and-swap across apps; nothing here claims atomicity.

**Go/no-go for in-place (Strategy, with Review evidence):**
1. every in-place path retains and verifies X before writing (T-G3-1…4 pass);
2. the recheck→truncate window contains only the two provider calls (code review + a JVM seam test asserting call order);
3. a readback mismatch lands in explicit resolution with X and the intended bytes both retained (T-G3-5);
4. rowVersion compared where available; API 29 relies on digest only and says so;
5. Strategy judges that losing an external write landing inside that window (bounded by one provider round trip, no user interaction) is acceptable for goal #629.

If any item fails or Strategy judges the risk unacceptable: **copy-only fallback**. Save always writes a new item (current Save as copy transaction), Revert of an Atlas copy is an explicit, confirmed delete of Atlas's own published copy (AIE-21 rules, [AUP:1–48](https://github.com/LPStruiksma/atlas-gallery/blob/2774736be56bdef92dd3485eded876b6254da6ad/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditUndoPolicy.kt#L1-L48)), and no MediaStore row Atlas did not create is ever overwritten. The existing guarantees (byte-exact Revert of an in-place Save, owner gate) are not weakened by either path.

## 8. G5: lifecycle and persisted formats

| Artifact | Format today | Contract |
| --- | --- | --- |
| Store root | none | `editor-save/FORMAT` = `{"format":"atlas-editor-save","version":2}` written once, atomically |
| Record meta | `meta.properties`, no version key ([ST:250–265](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L250-L265)) | `schema=2`, `recordSeq`, `retained[]`, `lineages[]`, `savedViewSha`, `token` for in-flight ops |
| Copy request index | text file = URI ([ST:208–229](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L208-L229)) | `{v:2, requestId, intentKey, state, uri?, outcome?}`; tombstones kept |
| Shell copy intents | 2 lines, no version, no fsync ([CI:40–57](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L40-L57)) | `v2` header, `{requestId, intentKey, state}`, fsync + atomic rename; v1 readable |
| Open snapshots | none | `editor-open/<session>/` scratch |

Migration: v1 records (2fbce7d layout, no `schema`) are read with v1 rules. A v1 `COMMITTED` record migrates lazily on next successful operation (adds missing fields, never drops blobs). v1 non-COMMITTED records are reconciled by v1 rules first and never rewritten blindly. A newer, unknown version makes the root read-only (§6). A v1 copy intent without intent key is resolved through C7 by request ID only; a new intent gets a v2 file.

Identity validation on reuse, deletion and restoration: every use re-checks identity (§3). A record whose identity is POSITIVE-gone keeps its recovery versions as **orphaned recovery** (listed, restorable as copy) until explicit discard (decision O3 for deleted photos).

Garbage collection (on start and after each operation, under the lock, never on UNKNOWN):
- `.discard-*` directories: delete (already detached; N1).
- directory without `meta.properties` older than 24 h and not named by any request index: delete (IP-1 orphans, N11).
- blob not referenced by meta (`base`, `recipe`, `next*`, `original`, `retained`, lineages): delete only when the record is in a terminal state.
- `pending.bin` with a COMMITTED record: delete.
- `cacheDir` `atlas-edit-*` temps (W-TMP) and `editor-open/*` of ended sessions: delete.
- request index pointing at a missing record: becomes a tombstone (N2), never deleted silently.
- unknown files: left alone.

Never deleted by GC: any referenced recovery version, original, active snapshot, request receipt or tombstone, and never any MediaStore row (published rows are user items). No silent clearing.

Limits: `noBackupFilesDir` is lost on clear-data and uninstall and is not transferred by device migration or backup. Then Revert and every recovery version are gone; Atlas does not promise recovery across loss of private storage and the UI never implies it. A rebuilt media database changes every identity: records become orphaned recovery (above).

## 9. G4: interleavings, locking, intent

**Ownership.** One process-wide mutation lock (today `EditorSaver.mutex`, [SV:678–679](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L678-L679)) serialises every editor mutation and every recovery step. Durable ownership is the record state: a non-COMMITTED record owns its identity until reconciled; any other mutation on that identity returns typed `Unresolved(token)`. Atlas runs in one process (no `android:process` in the manifest); if a second process ever runs EditorSaver, the lock must become a file lock on `editor-save/.lock`. There is no cross-app lock and none is assumed. Lock order when two rows are involved (copy, restore-as-copy): the global lock only; if per-identity locks are introduced later, take them in identity-hash order, and a new destination row is unlocked until journaled.

| Holder ↓ / requested → (same identity) | Save in place | Save as copy | Revert | Resolve | Recover | resumeCopy | AI copy (AiEditSaver) | Open/read |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Save in place (in flight) | queue; then token check (A4) | queue | queue; token check | queue | queue | queue | runs (separate lock, never writes the source) | runs (read-only) |
| Save as copy (COPY_PENDING for source X) | runs after; copy holds its own base/pending blobs | new ID only after C9 reconcile | runs | runs | reconciles copy | returns that request | runs | runs |
| Revert | queue; token check | queue | dedup by token (B5) | queue | queue | queue | runs | runs |
| Resolve | queue | queue | queue | dedup (B5) | queue | queue | runs | runs |
| Unresolved WRITING/REVERTING record | `Unresolved` | allowed from snapshot (copy never writes X) | `Unresolved` | the only allowed writer | reconciles | runs | runs | read-only open |
| Stale COMMITTED record (G1) | G1-2 only | allowed (G1-4) | B2/B3 | — | no-op | runs | runs | runs |
| Saved copy Y with its own record | Y: normal in-place rules; X unaffected | Y as source: normal | Y: Revert to Y's pre-Save bytes | — | — | request outcome stays `PUBLISHED(Y)` (C7) | runs | runs |

Double tap: the shell blocks a second submit while busy ([SS:24–30](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorShellState.kt#L24-L30), [SS:69–70](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorShellState.kt#L69-L70)); the saver also deduplicates by intent key (in place: committed record with the same intent key and current digest = `savedSha` → `Saved` without writing) and by token (B5). Two hosts in one process: serialised by the lock; the second host's stale snapshot fails A4 → G1. Queued operations re-validate their token after acquiring the lock; a queue never carries a stale approval. After restart, queued in-memory operations are gone; only journal states survive and recovery reconciles them.

**Intent key** (§1) binds source identity, open view and digest, recipe and base digest, mode and output policy. Same request ID + same intent key resumes. A changed intent key needs a fresh ID, and only after the old request is reconciled to `PUBLISHED`, `GONE` or explicitly abandoned (C9).

## 10. G6: consumers, policy and follow-up docs

| Consumer | Pin | Depends on | Must change (follow-up units) |
| --- | --- | --- | --- |
| EditorSaver | [SV:86–193](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L86-L193) | — | typed results (`ChangedSinceOpen`, `ChangedAgain`, `Unavailable`, `Unresolved`, `InsufficientStorage`, `IntentMismatch`, `CopyGone`, `CopyStuck`, `AlreadyDone`); token APIs replace `force`; G3 retention; C3/C5; output policy parameter |
| EditorSaveStore | [ST:17–278](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L17-L278) | — | v2 formats, `COPY_DISCARDING`, tombstones, retained versions, lineages, GC (§8) |
| EditorPhotoLoader | [PL:69–200](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L69-L200) | saver | open snapshot (A1), export from snapshot (A2), view-aware reopen (A5), stale-record detection for G1-1 |
| AtlasEditorHost | [HO:76–322](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L76-L322) | loader, saver, intents | carry snapshot and tokens; saveable consent continuations; G1/B/C exits; stop mapping every failure to "Couldn't save photo" ([HO:201–206](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L201-L206)) |
| EditorShellState | [SS:14–145](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorShellState.kt#L14-L145) | — | new states listed below |
| EditorCopyIntents | [CI:19–58](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L19-L58) | — | v2 intent key, no overwrite of unresolved intent (C9), fsync |
| EditorReturnState / viewer cache | [RS:10–33](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/EditorReturnState.kt#L10-L33), [GV:1183–1195](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/GalleryViewer.kt#L1183-L1195) | saver callbacks | G1-2 write, B3 Revert, restore and resolve refresh exactly like `savedInPlace`; a new copy triggers the rescan |
| AI Edit / Erase / Face Swap / Identity Studio | [VM:466–477](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/ui/AiEditViewModel.kt#L466-L477), [IDS:31–35](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureidentity/save/IdentityEditSave.kt#L31-L35), [AI:175–260](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L175-L260), [AIU:375–430](https://github.com/LPStruiksma/atlas-gallery/blob/2774736be56bdef92dd3485eded876b6254da6ad/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L375-L430) | own `AiEditSaver` (copy-only, separate lock) | EDIT-5 adapter: `outputPolicy = AI_ALLOWLIST` (GPS off unless opted in, allowlisted EXIF, IPTC label, private lineage SQLite), copy mode only, no source writes, its own request ID per Accept; session Undo delete releases the editor copy record via C4/C5 |

**AI privacy and provenance (unchanged by this contract).** GPS is discarded by default and copied only on opt-in ([SP:64](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/docs/ai-edit/SAVE_POLICY.md?plain=1#L64)); only allowlisted EXIF; the existing AI copy flow never writes its source ([SP:3–4](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/docs/ai-edit/SAVE_POLICY.md?plain=1#L3-L4)); IPTC `compositeWithTrainedAlgorithmicMedia` and `xmp:CreatorTool` are written; prompt and settings stay in private SQLite. The ordinary editor's `keepLocation = true` and carry-all EXIF ([SV:108](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L108), [SV:453–471](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L453-L471)) must **not** be inherited by AI output; the output policy is part of the intent key so a policy change can never reuse an AI request.

**Contradictions for Strategy (no production policy changed here):**
- **O1** SAVE.md calls EDIT-3 the "one save path" for AI results ([SAVE:3](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/docs/editor/SAVE.md?plain=1#L3)), but its metadata rule is carry-all with `keepLocation = true` ([SAVE:48](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/docs/editor/SAVE.md?plain=1#L48)), which contradicts SAVE_POLICY ([SP:64](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/docs/ai-edit/SAVE_POLICY.md?plain=1#L64)). Resolution proposed: output policy parameter, AI profile copy-only; Strategy confirms before EDIT-5.
- **O2** EDIT4_SHELL describes Revert as always byte-identical restore and has no stale-record path ([SHELL:24](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/docs/editor/EDIT4_SHELL.md?plain=1#L24), [SHELL:34](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/docs/editor/EDIT4_SHELL.md?plain=1#L34)); SAVE.md exposes `force` ([SAVE:29](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/docs/editor/SAVE.md?plain=1#L29)). Both retire in favour of B/G1.
- **O3** Recovery bytes of a photo the user deleted stay in private storage until discard (§8). Privacy-friendly alternative: release when Atlas's own trash flow deleted it with consent. Strategy (or Lukas, if it is a product choice) decides.
- **O4** G3 read strictly retains every Atlas intermediate version; storage cost is unmeasured (F3). Relaxing it needs an explicit decision.
- **O5** F2 residual (GPS-only change invisible in REDACTED view) can only be closed with `ACCESS_MEDIA_LOCATION`, a human-gated permission change. Accept as residual or ask Lukas.

**UI states needing a fresh design preflight** (not designed here): changed outside Atlas (G1-1: Leave / Edit current version / Revert to Atlas original / Restore earlier version as copy); start new lineage confirmation bound to the current version (G1-2); version-bound "Revert anyway" and "changed again" (B2–B4); interrupted save or revert, extended with "Recover original as copy" (§6); copy unresolved, copy stuck and copy gone (C5, C8); insufficient storage (§7); recovery versions list and informed discard (§7, §8); unsupported journal version (§6); unavailable with retry (denied, unmounted); copy-only mode if the go/no-go fails (§7). The existing motion-clip warning ([PAR:179](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/docs/editor/PARITY.md?plain=1#L179)) and AI label stay.

**Docs to update in follow-up units** (this unit edits none of them): `docs/editor/SAVE.md` (exists only on #1145), `docs/editor/EDIT4_SHELL.md` (exists only on #1146), `docs/editor/PARITY.md` (state matrix, motion-clip warning, new states), `docs/ai-edit/SAVE_POLICY.md` (EDIT-5 adapter note, #1145 and #1066 deltas), `docs/editor/AI_TOOLS.md` (save-path sentence), `docs/SAMSUNG_EDITOR_HANDOFF.md` (touched by #1146), and the changelog fragment of #1145 (`changelog.d/633-editor-save.md`).

## 11. Traceability

| Finding | Where answered | Tests |
| --- | --- | --- |
| R1-1 read failure treated as deletion; unknown digest overwritten; REVERTING rewrites blindly | §6 classes, RC-W/RC-R kept, §3 A4, C4 | T-G2-1…6, T-RV-2 |
| R1-2 recipe promoted before meta | fixed at 2fbce7d (immutable blobs, [ST:153–160](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L153-L160)); kept; IP-2…IP-8 | T-IP-3, T-IP-4 |
| R1-3 recipe lineage from current bytes | fixed at 2fbce7d (base blobs); A1/A2 bind render to snapshot | T-A-1, T-L-1 |
| R1-4 XMP namespace handling | fixed at 2fbce7d (namespace-aware parser, [SAVE:49](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/docs/editor/SAVE.md?plain=1#L49)); metadata lineage tests kept | T-M-1, T-M-2 |
| R1-5 copy published before recipe journaled | fixed at 2fbce7d (CP-4 before CP-5); C1 adds pre-insert intent | T-CP-1, T-CP-2 |
| R2-1 render source not bound | §3 A1–A6, SH-4, SH-5 | T-A-1…7 |
| R2-2 unversioned force Revert | §4 B1–B6 | T-B-1…5 |
| R2-3 copy delete before release; absent vs denied | §5 C3–C5 | T-C-1…6 |
| SG stale record, no way forward | §4.2 G1 | T-G1-1…6 |
| GP1 / G1 | §4.2 | T-G1-* |
| GP2 / G2 | §6 | T-G2-* |
| GP3 / G3 | §7 | T-G3-* |
| GP4 / G4 | §9 | T-G4-* |
| GP5 / G5 | §8 | T-G5-* |
| GP6 / G6 | §0, §10 | T-AI-1…3 |
| GP7 / G7 | §2 (inventory), §11, §12 | all |
| N1–N11 | §2.7 | T-G5-1…4, T-C-5, T-C-7, T-A-6, T-G4-6 |

## 12. Synthetic adversarial test matrix (proposed, none executed)

Tiers: **JVM** = unit test with fault injection through two new seams: `MediaGateway` (wraps every ContentResolver call: query, open `rw`/`r`, `wt` write, insert, update, delete, consent; scriptable outcomes and external writers) and `JournalFs` (kill after the n-th durable write, corrupt a file, report free space). **EMU** = instrumented test on the emulator's real MediaProvider with synthetic images only, run under the `emulator:run` label. Existing hooks `beforeMediaWrite`, `afterCopyPublish`, `beforeRead` ([SV:89–92](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L89-L92)) and `beforeCommitMeta` ([ST:17](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L17)) are kept. The system consent dialog itself is not automatable reliably (F6): consent boundaries are JVM; EMU uses Atlas-owned rows plus an Atlas-owned "other app" stand-in only where the platform allows.

| ID | Tier | Seam | Precondition | Action / fault | Observable invariant |
| --- | --- | --- | --- | --- | --- |
| T-A-1 | JVM | Gateway external writer | never-saved A opened (UNREDACTED) | B written before Save, in place | `ChangedSinceOpen`; no journal; row = B |
| T-A-2 | JVM | Gateway consent + writer | A opened REDACTED (other app) | B written during consent | after `RESULT_OK`: `ChangedSinceOpen`; B untouched; no original journaled |
| T-A-3 | JVM | Gateway | same, no change | consent granted | original journaled = UNREDACTED U; render from snapshot |
| T-A-4 | JVM | Gateway rowVersion | REDACTED open | GPS-only change, generation bumped | POSITIVE via rowVersion; API 29 profile documents residual |
| T-A-5 | JVM | Gateway | A opened, B written | Save as copy | copy built from snapshot A; source untouched |
| T-A-6 | JVM | Gateway views | Atlas-saved other-app photo, grant gone | reopen | UNKNOWN, read-only open, no "changed outside" (N6) |
| T-A-7 | EMU | — | own synthetic row | URI deleted and re-inserted (new identity) | record not applied; POSITIVE gone |
| T-B-1 | JVM | Gateway | A→Atlas Save→B | Revert, confirm token(B), C appears before write | `ChangedAgain(C)`; C untouched |
| T-B-2 | JVM | Gateway | same | confirm token(B), unchanged | B retained and verified; row = original; B restorable as copy |
| T-B-3 | JVM | Gateway | same | confirm twice | second call `AlreadyDone`/`ChangedAgain`, no exception, one write |
| T-B-4 | JVM | Gateway consent | token(B) | consent round trip with activity recreation | token survives; re-read before write |
| T-B-5 | EMU | — | own row | Save, external (test) write B, Revert flow | byte-exact original; B retained |
| T-IP-1…5 | JVM | JournalFs kill after IP-1…IP-5 | first and second Save | restart, recover, Save again, Revert | no lost original; exact abort/commit; Revert byte-exact |
| T-IP-6 | JVM | Gateway partial write | IP-7 partial | restart | conflict; Finish saving (token) and Leave both work; observed bytes retained before Finish |
| T-IP-7 | EMU | `beforeMediaWrite` | own row | kill-style throw at IP-6, restart | row unchanged; record aborted |
| T-CP-1…4 | JVM | JournalFs + Gateway | copy | kill after C1, CP-2, CP-4, CP-6 | at most one visible copy; same-ID retry returns it |
| T-C-1 | JVM | Gateway | incomplete owned pending | kill after delete, before release | `COPY_DISCARDING` + confirmed absent → tombstone; retry `CopyGone` |
| T-C-2 | JVM | Gateway | `COPY_PENDING` | row expired (absent) | released to tombstone; no new copy without new intent |
| T-C-3 | JVM | Gateway | `COPY_PENDING` | read denied | UNKNOWN; record kept; other photos save |
| T-C-4 | JVM | Gateway | `COPY_PENDING` | volume unmounted, later mounted | kept, then reconciled |
| T-C-5 | JVM | Gateway | committed copy edited in place, then reverted (N2, N3) | resume the original request | `Saved(copy)` outcome, no exception, no duplicate |
| T-C-6 | JVM | Gateway | publish refused ×3 (N7) | — | `CopyStuck` with exits; row not auto-deleted |
| T-C-7 | JVM | shell intents | unresolved intent | user starts a new copy (SH-1) | reconcile first; one visible copy |
| T-C-8 | EMU | `afterCopyPublish` | own source | throw after publish, restart, resumeCopy | one copy, recipe present |
| T-G1-1…3 | JVM | Gateway | Atlas-saved, external B | open; Edit current version; Save | new lineage; Revert restores B; old lineage listed and restorable as copy |
| T-G1-4 | JVM | Gateway | as above | C before G1-2 commit | `ChangedAgain`; nothing written |
| T-G1-5 | JVM | JournalFs | G1-2 | kill around lineage swap | either old or new current, never neither |
| T-G1-6 | JVM | Gateway | stale record | Save as copy | copy ok; stale record untouched |
| T-G2-1 | JVM | Gateway | unrelated corrupt record on another URI (noisy) | clean photo Save | succeeds (nothing-wrong control) |
| T-G2-2 | JVM | Gateway | harmless leftover `pending.bin`, `.discard-*` | clean Save | succeeds; GC removes leftovers |
| T-G2-3…6 | JVM | Gateway | each UNKNOWN cause of §6 | Save, Revert, open | typed exit, nothing written, open still works |
| T-G3-1…4 | JVM | JournalFs | Save, Revert, resolve, G1-2 | inspect journal before P-WRITE | X retained, fsynced (file + dir), verified |
| T-G3-5 | JVM | Gateway writer after write | — | readback mismatch | explicit resolution; X and intended both retained |
| T-G3-6 | JVM | JournalFs free space | low space | Save in place | `InsufficientStorage` before any write; no eviction |
| T-G4-1 | JVM | — | two hosts, same photo | concurrent Save | serialised; second gets `ChangedSinceOpen` |
| T-G4-2 | JVM | — | COPY_PENDING for X | in-place Save of X | both succeed; copy bytes from its own base |
| T-G4-3 | JVM | — | Save in flight | Revert tapped | queued; token re-checked |
| T-G4-4 | JVM | — | same request ID, changed recipe or policy | retry | `IntentMismatch` |
| T-G4-5 | JVM | — | committed in-place with same intent key | Save again | `Saved`, no write |
| T-G4-6 | JVM | — | AI copy during editor Save of same source | — | both succeed; source written once |
| T-G5-1 | JVM | — | v1 records of each state | upgrade | COMMITTED migrates lazily; others reconciled by v1 rules |
| T-G5-2 | JVM | — | root `version: 3` | any write | read-only; open works |
| T-G5-3 | JVM | JournalFs | orphan dirs, blobs, temps, `.discard-*` | GC | only unreferenced artifacts removed; referenced versions kept |
| T-G5-4 | JVM | Gateway | record whose row is gone | open list | orphaned recovery listed; restore as copy works |
| T-L-1 | EMU | — | Save→reopen→Copy→reopen; Copy→reopen→Save→Revert | — | no double-applied recipe; Revert to copy's own pre-Save bytes |
| T-M-1 | JVM | — | XMP with root namespaces, alternate prefixes | carry | valid XML; layout removed by expanded name |
| T-M-2 | EMU | — | motion photo, Ultra HDR | geometry Save, colour Save, undo to geometry | clip kept/dropped/restored from base; gainmap aligned |
| T-AI-1 | JVM | — | EDIT-5 adapter with `AI_ALLOWLIST` | save | no GPS unless opted in; allowlist only; IPTC label; no source write |
| T-AI-2 | JVM | — | AI request ID reused with editor policy | — | `IntentMismatch` |
| T-AI-3 | JVM | Gateway | AI session Undo deletes a copy that has an editor record | access | C4 confirmed absent → tombstone |
| T-RV-2 | JVM | Gateway | interrupted Revert, digest = neither | restart | conflict; Finish (token) or Leave; observed retained |

## 13. Residual risks and rollback

- **Residual race (§7):** an external write inside the recheck→truncate window is lost. Bounded, not eliminated. Copy-only fallback removes it.
- **F2 redaction:** GPS-only changes on other apps' photos are invisible in the REDACTED view without a human-gated permission.
- **Private storage loss:** clear-data, uninstall, migration lose all recovery (§8).
- **Rollback of this unit:** it adds one docs file; a plain revert removes it. Rollback of the future implementation: the v2 store must keep reading v1 records, and a downgrade to a v1 build meets `FORMAT version 2` it cannot read; the v1 code ignores the root file but reads `meta.properties`, so a v2 meta must stay readable by v1 for COMMITTED records (extra keys are ignored by `Properties`; new states are not). The implementation plan must state whether a downgrade is supported or blocked, and test it.

## 14. Gaps that block implementation feasibility (for Strategy)

- **F1** No platform compare-and-swap: in-place needs the go/no-go of §7.
- **F2** GPS-only change undetectable in REDACTED view (O5).
- **F3** Storage cost of strict retention is unmeasured: a benchmark on synthetic 12 MP JPEG/HEIF series is needed before choosing admission numbers (O4).
- **F4** Pending-row expiry and confirmed-absence behaviour differ between API 29 and 30+; needs an EMU probe before C4 is relied on.
- **F5** Directory fsync after rename on Android file systems: process death is covered by the current design; power loss is unproven.
- **F6** The system consent dialog cannot be driven reliably in CI; consent boundaries are proven at JVM only.
- **F7** Whether a `createWriteRequest` grant persists across process death or reboot is not established in this repository; A5 must not depend on it (it does not: it falls back to UNKNOWN).
- **F8** O1–O5 need Strategy (O3, O5 possibly Lukas).

## 15. Proof for this unit

Executed: reading of every pinned file above, cross-checked against the R1/R2 receipts, the #1146 handoff and the gap pass; exact-head CI (`AutoDev tenant check`, public text guard) on the PR that adds this file. Not executed: any Android runtime, emulator or device run, any test in §12. No eval/held-out read.
