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

Review findings this contract answers: round 1 [R1](https://github.com/LPStruiksma/atlas-gallery/pull/1145#issuecomment-7240406094) (head 0d3db82, 5 findings), round 2 [R2](https://github.com/LPStruiksma/atlas-gallery/pull/1145#issuecomment-7240789754) (head 2fbce7d, 3 findings), the shell gap in the [#1146 handoff](https://github.com/LPStruiksma/atlas-gallery/pull/1146#issuecomment-7240842771) (SG), the 5 findings of [PR #1148 review round 1](https://github.com/LPStruiksma/atlas-gallery/pull/1148#issuecomment-7242200602) (head c166f44: render base, retention, copy intent, migration, source-version bracket), and the 7 gaps of the [gap pass](https://github.com/LPStruiksma/atlas-gallery/issues/1147#issuecomment-7240885849) (GP1–GP7, answered as G1–G7 in the issue body).

## 1. Terms

- **Row identity** (`identity`): today `sha256(_ID, VOLUME_NAME, DATE_ADDED, OWNER_PACKAGE_NAME, GENERATION_ADDED on API 30+, MediaStore version)` ([SV:596–611](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L596-L611)). It names *which row*, not *which bytes*. A different identity at the same URI is positive evidence that the recorded row is gone (deleted, or the volume database was rebuilt).
- **Row version** (`rowVersion`, proposed): `GENERATION_MODIFIED` (API 30+), `DATE_MODIFIED`, `SIZE`. Evidence only: a *changed* row version is positive evidence of a modification; an *unchanged* one proves nothing (the scanner can lag), so the digest stays authoritative. API 29 has no generation: digest only. Atlas already reads `GENERATION_MODIFIED` elsewhere (`featuremedia/MicroWarmMediaSource.kt`).
- **View** and **view digest**: the bytes Atlas can read through a given descriptor. `UNREDACTED` = read through an `rw` descriptor (own row, or after write consent; MediaProvider never redacts it, [SV:628–642](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L628-L642)). `REDACTED` = read-only open of another app's photo without `ACCESS_MEDIA_LOCATION`: GPS EXIF zeroed ([SAVE:19–21](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/docs/editor/SAVE.md?plain=1#L19-L21)). A digest is only comparable with a digest of the **same view**. Comparing across views is *unknown*, never conflict.
- **Bracketed observation** (proposed, `O`): `{identity, rowVersion, view, byteDigest, pixelDigest}` of one row, taken as *query identity/rowVersion → read bytes through one descriptor → query identity/rowVersion again*; valid only if both queries agree. The bytes, the digests and the identity then belong to the same row version; a disagreement is a *changing* row (retry once, then UNKNOWN).
- **View classification**: `UNREDACTED` only when the bytes came through an `rw` descriptor; any read-only descriptor is `RO` (it may or may not be redacted; Atlas never assumes which, and the classification is never inferred from consent state).
- **Pixel digest**: `sha256` of the decoded, upright, full-resolution pixels (one decoder configuration, recorded with the digest). Redaction changes only EXIF, so a pixel digest is comparable across views; a byte digest is not.
- **Row observation** vs **render base** (two different things, both bound to every Save): the *row observation* `O_open` is what the row held when the editor opened (authority for any later write, Revert and conflict detection). The *render base* `R` is the immutable bytes the recipe applies to: for a photo without a healthy record, a private copy of the observed bytes; for a healthy reopened Atlas record, the record's verified base blob (`baseSha`, [SV:220–223](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L220-L223), [PL:83–92](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L83-L92)), **not** the row's rendered pixels. Preview, export and carried metadata come from `R`.
- **Record**: the per-URI journal directory `noBackupFilesDir/editor-save/<sha256(uri)>/` ([ST:47–53](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L47-L53)) with `meta.properties` as the single commit point ([ST:250–265](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L250-L265)).
- **Recovery version**: a content-addressed, digest-verified private copy of bytes that existed in a MediaStore row before Atlas overwrote them (the existing `original.bin` is one; G3 adds the others). Referenced by the record until explicit informed discard.
- **Intent key** (G4): `sha256(contractVersion, sourceIdentity, O_open.view, O_open.byteDigest, O_open.pixelDigest, recordSeq or none, R.sha, recipeSha, mode, outputPolicy)`. `outputPolicy` = output format, `keepLocation`, metadata profile (`EDITOR_CARRY_ALL` or `AI_ALLOWLIST`), provenance profile (none, or AI label + lineage).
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
| IP-0 | none yet; reads Q-FACTS, Q-CONSENT, Q-RW, Q-ID, record ([SV:205–219](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L205-L219)) | nothing changed | `NeedsWriteConsent` | **never-saved photo:** B is read as `current` and journaled as original and base although the caller rendered A (R2-1). **Saved photo:** `check` "Media changed outside Atlas" with no exit (SG) | §3 A1–A8, §4 G1 |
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
| CP-1 | `existingNames` query, name picked ([SV:263](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L263), [SV:613–621](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L613-L621)) | — | throws | another app may take the name before CP-6 (provider renames or refuses) | §5 C5, C9 |
| CP-2 | **insert pending row** ([SV:265–274](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L265-L274)) | invisible pending row, not journaled, expires on its own | throws | n/a | §5 C1–C3 |
| CP-3 | Q-ID of new row ([SV:277](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L277)) | as CP-2 | throws, row leaks until expiry | n/a | §5 C3 |
| CP-4 | base blob, recipe blob, `pending.bin`, meta `COPY_PENDING`, request index ([ST:189–198](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L189-L198)); five separate durable effects | recovery reconciles exact owned row ([SV:540–559](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L540-L559)); a crash between blob, meta and index writes leaves partial state | — | — | §5 C1, CB-1…7 |
| CP-5 | P-WRITE into the pending row ([SV:286](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L286)) | exact owned pending, digest ≠ pending → recovery **deletes row first, then releases** ([SV:550–552](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L550-L552)) | failure path deletes row then releases ([SV:290–300](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L290-L300)) | n/a | §5 C6–C8 (R2-3) |
| CP-6 | publish: rename + `IS_PENDING=0` in one update ([SV:338–347](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L338-L347)) | published, `COPY_PENDING`: recovery commits if digest matches ([SV:554–558](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L554-L558)) | count ≠ 1 throws; row stays pending with complete bytes → recovery publishes again later (loop if refusal persists); a lost update response is reported as failure although published | n/a | §5 C5, C9, CB-11 |
| CP-7 | meta → `COMMITTED` ([ST:201–206](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L201-L206)) | done | — | — | — |
| CP-8 | shell clears its copy intent ([HO:189](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L189)) | `resumeCopy` on next open reports "Saved as copy" ([HO:115–119](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L115-L119)) | — | — | §5 C10 |
| CP-X | failure path: delete exact owned incomplete row (P-DELETE) then `discardUnpublishedCopy` (index delete, record clear) ([SV:293–298](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L293-L298), [ST:231–240](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L231-L240)) | **death after delete, before release: `COPY_PENDING` + index point at a missing row; every recovery fails Q-ROW; `copyReceipt` refuses; no API resolves it** (R2-3) | delete refused → record kept | — | §5 C6–C8, CB-13/14 |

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
| RC-R | REVERTING: **clears the whole record** on original digest ([SV:535](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L535), via [ST:242–248](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L242-L248)), abort on before-write, else conflict ([SV:532–539](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L532-L539)) | a crash after the provider write and before meta commit, then recovery, deletes the record, including any version Atlas would have promised to keep | replace `clear` with non-destructive `REVERTED` commit §7.1; keep the exact-digest decisions |
| RC-C1 | COPY_PENDING pending + complete → publish + commit ([SV:544–548](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L544-L548)) | automatic provider mutation on an app-owned row during *any* open | allowed (exact owned, never visible-row delete) §5 |
| RC-C2 | COPY_PENDING pending + incomplete → delete row, then release ([SV:549–552](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L549-L552)) | same non-recoverable gap as CP-X | §5 C6 |
| RC-C3 | COPY_PENDING published → commit if digest matches ([SV:554–558](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L554-L558)) | published copy changed → conflict forever | §5 C5 |
| RC-X | any exception → conflict, artifacts kept ([SV:561–564](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L561-L564)) | UNKNOWN and POSITIVE not separated; missing row = unreadable | §6 |
| RM-1 | `resumeCopy`: recover, then `copyReceipt` ([SV:139–146](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L139-L146)) | null = never journaled → shell drops intent; exception → intent kept, user sees nothing ([PL:115–124](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L115-L124)) | §5 C10 |
| SH-1 | `EditorCopyIntents.begin`: `retry=false` **overwrites** an existing intent for the same source, even unresolved ([CI:22–30](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L22-L30)) | lost request ID → a second visible copy is possible | §5 C11, §8 |
| SH-2 | intent file write: `writeText` + `renameTo`, no fsync, no version ([CI:51–57](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L51-L57)); unreadable file → `null` ([CI:45–49](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L45-L49)) | silent "no intent" | §8 |
| SH-3 | consent continuations `pendingSave/Revert/Resolve` are `remember`, not saveable ([HO:103–105](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L103-L105)) | activity recreation during the system dialog drops the continuation; user taps again; nothing written | keep, document §9 |
| SH-4 | `export` decodes `photo.pixels` again at Save time and after consent ([PL:158–178](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L158-L178), [HO:164](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L164), [HO:182](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L182)) | for a `Media` source the exported pixels are the **current** bytes, not the opened ones (strengthens R2-1) | §3 A2, A3 (render base) |
| SH-5 | open decodes through a read-only `ImageDecoder` source ([PL:35–37](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L35-L37), [PL:128–139](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L128-L139)) | open view is REDACTED for other apps' photos; saver digests are UNREDACTED: no common digest exists today | §3 A1, A7 |

### 2.7 Other source observations (not in R1/R2)

| # | Observation | Pin | Severity | Contract |
| --- | --- | --- | --- | --- |
| N1 | `.discard-*` directories from an interrupted `clear` are never collected | [ST:242–248](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L242-L248), [ST:88–96](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L88-L96) | storage, privacy | §8 |
| N2 | Clearing a COPY record (Revert of a copy edited in place) leaves its `copy-request-*` index; that request ID then fails "Copy receipt missing" forever | [ST:211–216](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L211-L216), [ST:242–248](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L242-L248) | stuck retry | §5 C10, §8 |
| N3 | An in-place Save of a copy turns its record into `IN_PLACE` but keeps `requestId`; `copyReceipt` then fails `kind == COPY` for that request | [ST:129–134](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L129-L134), [SV:308](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L308) | stuck retry | §5 C10 |
| N4 | A copy intent binds only the recipe, not source identity, view digest, mode or output policy | [CI:20–30](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L20-L30) | wrong reuse | §5 C11 |
| N5 | `atomicWrite` fsyncs the file but not the parent directory after rename | [ST:267–272](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L267-L272) | power-loss durability unproven (process death is fine) | §7 F5 |
| N6 | Reopen compares `read()` (may be REDACTED once a consent grant is gone) with an UNREDACTED `savedSha`; a mismatch is read as "changed outside" | [SV:496–506](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L496-L506), [SV:644–655](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L644-L655) | false conflict | §3 A3, A5, A9 |
| N7 | A refused publish (CP-6) leaves a complete owned pending row that recovery tries to publish on every open, with no exit | [SV:338–347](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L338-L347), [SV:544–548](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L544-L548) | loop | §5 C9 |
| N8 | EditorSaver and AiEditSaver use two separate process-wide mutexes | [SV:678–679](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L678-L679), [AI:388](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L388) | compatible today (AI never writes a source) | §5 G4 table |
| N9 | AI recovery treats "row not visible, wrong owner or wrong folder" as absent and drops the intent (never deletes) | [AI:293–300](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L293-L300) | lineage evidence lost, no data loss | §9 EDIT-5 |
| N10 | AI `copyExif` reads the original read-only, so `keepGps = true` on another app's photo copies a redacted location | [AI:108–109](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L108-L109) | AI policy note | §9 EDIT-5 |
| N11 | `abortPending` leaves next-blobs, and for a COPY record edited in place leaves the new `original.bin` and `originalSha` | [ST:162–169](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L162-L169) | harmless, un-GC'd | §8 |

## 3. Contract A: row observation and render base (Done A; R2-1, SH-4, SH-5, N6)

**Invariant A.** A Save (either mode) writes, journals and reports a result only when (1) the row still holds what `O_open` observed, compared like with like, and (2) the output was rendered from the render base `R` the user saw, with the recipe that applies to `R`. Otherwise nothing is written over the row and the user gets an exit (§4, §6). Copy exits stay available whenever only the row observation is uncertain, because a copy never writes the row.

### 3.1 Open

| # | Case | Steps (all under the lock) | Result | Fail-closed |
| --- | --- | --- | --- | --- |
| A1 | Any open | bracketed observation `O_open` of the row: `rw` descriptor if it opens without consent (view UNREDACTED), else one read-only descriptor (view RO); never `setRequireOriginal`. Record `{identity, rowVersion, view, byteDigest, pixelDigest}` | `O_open` saved in shell state (saveable) | brackets disagree twice → `Unavailable(changing)`; read fails → `Unavailable` (UNKNOWN, retry); no `O_open`, no Save |
| A2 | No record, or record not healthy | `R` = private copy of exactly the bytes read in A1 (`editor-open/<session>/`), verified against `O_open.byteDigest`; recipe starts empty | preview and export decode `R` only | — |
| A3 | Healthy reopened record (COMMITTED, identity = `O_open.identity`, and `O_open` matches the record's saved output in the same view: UNREDACTED ↔ `savedSha`, RO ↔ `savedRoSha` where that pair was verified (A9), else pixel digest ↔ `savedPixelDigest` **and** rowVersion = `savedRowVersion` on API 30+) | `R` = record base blob, verified against `baseSha`; recipe = record recipe, validated against `R`'s dimensions ([PL:88–91](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L88-L91)) | continues the non-destructive edit: the recipe is applied once, to `R` (R1-3) | base blob damaged → open `O_open` bytes as a fresh, read-only-until-consent lineage (G1-1), never apply the recipe to the row pixels |
| A4 | Stale record (identity same, saved-output comparison POSITIVE different) | `R` = A2 bytes (the external version B); the record's recipe is **not** loaded | G1-1 exits | — |
| A5 | Undecidable (record exists, but only a cross-view comparison without a verified pair or pixel digest is available, e.g. RO byte digest vs UNREDACTED `savedSha`, N6) | `R` = A2 bytes; record untouched | open read-only as the current version; Save in place offered only after consent re-observes in UNREDACTED view (A7); copy always available | never labelled "changed outside" (UNKNOWN, not POSITIVE) |
| A6 | Identity differs from the record (URI reused, database rebuilt) | record is orphaned recovery (§8) | opens as an unrelated new photo | the record is never applied to it |

### 3.2 Save

| # | When | Checks | Durable effect | Result | Fail-closed |
| --- | --- | --- | --- | --- | --- |
| A7 | In place, after consent and on every retry | bracketed observation `O_now` through `rw` (UNREDACTED). Compare with `O_open`: identity equal; rowVersion equal where available; then **same view** → byte digests equal; **view switched** (`O_open` was RO) → pixel digests equal **and** (API 30+) rowVersion equal; on API 29 a view switch is undecidable | only after the checks pass: journal `O_now` bytes as pre-write/original (§7), `R` as base, recipe, pending | `Saved` | POSITIVE → `ChangedSinceOpen(token(O_now))` → G1; undecidable or UNKNOWN → in-place refused with **Reopen current version** (re-observe in UNREDACTED view; keep the recipe only if `R` is unchanged, i.e. A3 still holds or the new pixel digest equals `R`'s) and **Save as copy** exits; nothing written |
| A8 | Healthy reopened record, second Save | A7 plus: record still COMMITTED, `recordSeq` = the one seen at open, identity = record | as A7; base stays the record's `R` | recipe/base lineage preserved; Revert bytes unchanged | `recordSeq` moved (another Save/Revert happened) → `ChangedSinceOpen` |
| A9 | After a successful in-place write | inside one bracket: `rw` readback = `pendingSha`; then one RO read; record `savedRoSha` **only if** its pixel digest equals the pending pixel digest and the bracket held; always record `savedPixelDigest`, `savedRowVersion` | meta commit | reopen can compare like with like (fixes N6) | pair not verified → no `savedRoSha`; later reopens fall back to pixel digest + rowVersion (A3) or UNKNOWN (A5) |
| A10 | Save as copy | `R` and recipe from the open; source re-observation optional | §5 copy transaction; base = `R` | copy of exactly what the user saw | source POSITIVE or UNKNOWN does **not** block: the copy never writes the source |
| A11 | Copy from a healthy reopened record | as A10 with `R` = record base | copy record base = the same `R` blob digest; reopening the copy applies the recipe once | — | — |

Redaction: the pixels of RO and UNREDACTED reads are identical (redaction only zeroes GPS EXIF), so an RO `R` renders the same picture. **Residual (F2):** a change touching only GPS EXIF between open and Save, on another app's photo, on **API 29** (no rowVersion), is invisible to the pixel digest; on API 30+ rowVersion makes it POSITIVE. This residual applies only after A1's bracket and A7's like-with-like rules; it is not a waiver for anything else. The journaled original is always the UNREDACTED `O_now` read after consent, so Revert stays byte-exact.

URI reuse: identity includes `DATE_ADDED`, `GENERATION_ADDED` and the volume database version; a reused `_ID` after deletion or a rebuilt database yields a different identity → POSITIVE "row gone" (A6). The bracket in A1/A7 ensures bytes and identity belong to one row version even if reuse happens during the read.

## 4. Contract B: version-bound confirmation (Done B; R2-2) and G1 external edit

### 4.1 Revert and every confirmed overwrite

`force: Boolean` is retired. Every user confirmation that permits writing over bytes Atlas did not write is a version token.

| # | State | Precondition | Durable effect | Provider op | Result | Restart | Fail-closed |
| --- | --- | --- | --- | --- | --- | --- | --- |
| B1 | Revert, unchanged | COMMITTED IN_PLACE; identity = record; digest = `savedSha` | G3 pre-write retain (dedup: equals the Atlas output, may already be retained), meta `REVERTING` | Q-CONSENT, Q-RW, final recheck, P-WRITE original | `Reverted`: meta → `REVERTED` (non-destructive terminal state, §7.1); the record and every retained version stay | RC-R | see §6 |
| B2 | Revert, external B present | digest = B ≠ `savedSha`, identity same | none | reads only | `ChangedOutside(token{identity,rowVersion,UNREDACTED,B,recordSeq})` | — | — |
| B3 | User confirms "Revert anyway" with token(B) | — | after consent: re-read; **only if** identity, rowVersion and digest = token: retain B verified (G3), meta `REVERTING{beforeWrite=B, token}` | final recheck then P-WRITE | `Reverted` (meta `REVERTED`); B and earlier versions recoverable as copies | RC-R with B as before-write | consent declined → nothing; |
| B4 | C appears before confirm or during consent | digest = C ≠ B | none | — | `ChangedAgain(token(C))`: the B approval is void; ask again with C | — | **C untouched** |
| B5 | Repeated / double confirm | token already consumed (`recordSeq` moved) | none | — | `AlreadyDone` or `ChangedAgain`, typed, never an exception (fixes RS-0) | — | — |
| B6 | Consent round trip | any token | — | — | the token survives activity recreation (saveable); after `RESULT_OK` the saver re-reads, never trusts the pre-consent read | — | — |

`resolveInterruptedWrite(uri, observedSha)` already binds to a digest ([SV:171–191](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L171-L191)); it adopts the same token (adds identity, rowVersion, recordSeq) and G3 retention of the observed bytes before RS-2.

### 4.2 G1: stale record, external version, fresh lineage (SG, GP1)

A COMMITTED record whose row (same identity) now holds bytes B ≠ `savedSha` is **stale**. Atlas never adopts B as the recipe base of the old record and never carries the old recipe onto B.

| # | State | User-visible exit | Durable effect | Provider op | Result | Restart |
| --- | --- | --- | --- | --- | --- | --- |
| G1-1 | Open finds stale record | **Leave** (close), **Edit current version** (read-only until consent below), **Revert to Atlas original** (B3 path), **Restore earlier Atlas version as copy** | none at open | reads | editor opens read-only on render base B (A4), labelled as the external version | — |
| G1-2 | User chooses Edit current version, then Save in place | fresh consent bound to `token(B)` (identity + digest of B) | new lineage: the old record moves to `lineages/<n>/` **as a whole** (original, recipe, base, retained versions) and stays referenced; a new current record starts with `original = B` (verified U read), base = B | Q-CONSENT, A7 checks against token(B) | Saved; Revert now restores **B** byte for byte; the previous Atlas original/recipe are recoverable only as a separate copy (never written over the row silently) | crash before the meta swap: old record still current (no change); after: new record current, old lineage listed |
| G1-3 | B changes again (C) before G1-2 commits | — | none | — | `ChangedAgain(token(C))`, the fresh consent is void | — |
| G1-4 | Save as copy from the stale photo | — | copy record only (§5), base = render base B; the stale in-place record is untouched | insert/publish | copy saved; stale record and its recovery bytes untouched | §5 |
| G1-5 | Restore earlier Atlas version (from any lineage) | explicit choice | none to the row | insert new item from the retained bytes (§5 copy transaction, `outputPolicy = byte-exact`) | new copy holding those exact bytes | §5 |

The lineage swap (G1-2) is one meta write: `current → lineages/<seq>` is recorded in the new meta before the old meta is moved, and recovery accepts either "old current, no new" or "new current referencing old lineage". There is no state in which neither exists.

## 5. Contract C: copy transaction, exact owned row, same-intent retry (Done C; R1-5, R2-3, N2, N3, N4, N7, SH-1)

**Request directory.** Every copy request has its own directory `editor-save/requests/<sha256(requestId)>/` holding its payload blobs and one `meta` file, which is the **single commit point** for the request (no separate index file that can disagree with a record). After publication a per-URI copy record (for reopen/Revert of the copy) is created from the request, and the request meta keeps the receipt. States: `COPY_INTENT` → `COPY_PENDING` → `COPY_PUBLISHING` → `PUBLISHED`, or → `COPY_DISCARDING` → `GONE`; plus `CONFLICT` and `LEGACY_UNKNOWN` (§8).

### 5.1 Transitions

| # | Step | Precondition | Durable effect (in order) | Provider op | Result | Restart reconciliation | Fail-closed |
| --- | --- | --- | --- | --- | --- | --- | --- |
| C1 | Intent | intent key (§1) bound to request ID (C9); storage admitted (§7) | write base blob, recipe blob, pending bytes, output policy into the request dir, fsync each and the dir; then meta `COPY_INTENT{requestId, intentKey, payload digests, token, volume, relativePath, intendedName}` | none | — | blobs without meta: orphan, GC (§8) | — |
| C2 | Insert | `COPY_INTENT`, no unresolved insert for this request | none before the call | insert pending row with the token name | URI returned | — | insert throws → C3 lookup decides (the provider may have inserted) |
| C3 | Adopt | URI known (from C2) or found by lookup | bracketed observation of the row: owner = Atlas, pending, token name, volume/path match; then meta `COPY_PENDING{uri, destIdentity}` | Q-ID, Q-ROW | row adopted | `COPY_INTENT` after restart: **token lookup** (owned rows in that folder with exactly the token name, pending included): **unique** → adopt (C3); **none, decisively** (volume mounted, collection cursor non-null, no exception) → `GONE{reason: NEVER_INSERTED}`; **ambiguous** (>1 match) → `CONFLICT`, nothing deleted or released; **unknown** → keep `COPY_INTENT` | a retry with the same ID while `COPY_INTENT` or `CONFLICT` is unresolved never inserts again |
| C4 | Write | `COPY_PENDING`, exact owned pending row (destIdentity) | none | P-WRITE (truncate-write + readback) | row holds `pendingSha` | partial → C6 | — |
| C5 | Publish | complete exact owned pending row | meta `COPY_PUBLISHING` | one update: rename + `IS_PENDING=0` | then meta `PUBLISHED{uri, destIdentity, publishedSha, displayName, result}`, then the per-URI copy record | `COPY_PUBLISHING`: observe row: published with destIdentity and digest = `pendingSha` → `PUBLISHED` (covers a lost update response); still pending + complete → publish again; published but digest differs → `PUBLISHED{changedSince: true}` (a visible user item; never deleted, never rewritten); identity differs or absent → C8 | update refused → C9 |
| C6 | Incomplete owned pending row must go | exact owned (destIdentity), pending, digest ≠ `pendingSha` | **meta `COPY_DISCARDING` first** | then delete that exact URI | row gone | `COPY_DISCARDING`: confirmed absent (C7) → `GONE{reason: DISCARDED}`; still the exact owned pending row → delete again; anything else → `CONFLICT` | delete refused or UNKNOWN → keep `COPY_DISCARDING`; **never** release while the row may exist |
| C7 | Confirmed absence | — | — | exact-URI query with `setIncludePending` on a **mounted** volume returns a cursor with **zero rows**, and a collection query on that volume in the same step succeeds, no SecurityException; *or* the row exists with an identity ≠ destIdentity | POSITIVE absent | — | null cursor, SecurityException, unmounted volume, provider exception → UNKNOWN, state kept |
| C8 | Gone after insert | `COPY_PENDING`/`COPY_PUBLISHING` and C7 absent (expiry, user deletion, AI Undo [AIU:375–430](https://github.com/LPStruiksma/atlas-gallery/blob/2774736be56bdef92dd3485eded876b6254da6ad/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L375-L430)) | meta `GONE{reason}`; payload blobs released only with the state change | none | same-ID retry → `CopyGone` | idempotent | UNKNOWN → keep |
| C9 | Publish refused (N7) | update count ≠ 1 | attempt counter in meta | — | after 3 refusals: typed `CopyStuck`, exits **Try again** and **Discard pending copy** (C6, only for an unpublished owned row) | — | never auto-delete a complete pending row without the user's choice |
| C10 | Same-ID retry / resumeCopy | request meta exists | none | bracketed observation of `PUBLISHED.uri` | identity = destIdentity → `Saved(uri, result)` (plus `changedSince` if the copy was edited later; the receipt does not depend on the per-URI copy record, so N2/N3 cannot break it); identity differs or absent (C7) → `CopyGone` (never returns an unrelated item at a reused URI); `GONE` → `CopyGone`; `CONFLICT`/`LEGACY_UNKNOWN` → `CopyUnresolved` with exits | — | intent key differs → `IntentMismatch` (POSITIVE, typed); UNKNOWN → `Unavailable(retry)` |
| C11 | Request ID issuance (shell) | — | `EditorCopyIntents` v2 stores `{requestId, intentKey, state}`; `begin(retry = false)` **refuses to overwrite** an unresolved intent: it first reconciles (C10) and issues a new ID only when the old one is `PUBLISHED`, `GONE` or explicitly abandoned by the user | — | one visible copy per intent | intent file fsynced, versioned (§8) | unreadable intent file → UNKNOWN: keep it, offer Try again, never treat as "no intent" |

Published copies are never deleted or duplicated by retry or recovery: C6 deletes only an unpublished exact owned row; `GONE`, `CONFLICT` and `LEGACY_UNKNOWN` never insert on retry; a new copy always needs a new ID from an explicit user action.

### 5.2 Corrected copy boundaries (each gets a kill test, T-CP-*)

| ID | After this durable effect, before the next | Reconciliation |
| --- | --- | --- |
| CB-1…4 | each payload blob of C1 | no meta: orphans, GC; nothing inserted |
| CB-5 | meta `COPY_INTENT` | token lookup (C3) |
| CB-6 | provider insert (URI not yet journaled; response may be lost) | token lookup: unique / none / ambiguous / unknown |
| CB-7 | meta `COPY_PENDING` | observe row: complete → C5; incomplete → C6; absent → C8 |
| CB-8 | partial P-WRITE | C6 |
| CB-9 | full P-WRITE, before `COPY_PUBLISHING` | C5 |
| CB-10 | meta `COPY_PUBLISHING` | observe: pending → publish again; published → `PUBLISHED` |
| CB-11 | provider publish succeeded, response lost / exception | as CB-10 (published, digest matches → `PUBLISHED`) |
| CB-12 | meta `PUBLISHED`, before the per-URI copy record | create the copy record from the request payload (idempotent) |
| CB-13 | meta `COPY_DISCARDING` | C6 |
| CB-14 | provider delete succeeded, before `GONE` | C7 absent → `GONE` |

## 6. G2: evidence, unknown and exits for every non-success transition

| Situation | Class | May block | Must not block | Exits |
| --- | --- | --- | --- | --- |
| Identity differs (row deleted, URI reused, DB rebuilt) | POSITIVE | any write to that URI for that record | opening the current row as a new photo; copy; other photos | Leave; Restore retained versions as copy; Discard record (informed) |
| Same identity, readable different digest, same view | POSITIVE | in-place write bound to old token | read-only open, copy from the render base, G1 fresh lineage | G1 exits; version-bound Revert |
| Row version changed, digest matches | POSITIVE | in-place write | copy from the render base | Reopen current version; Leave |
| Brackets disagree during a read (row changing) | UNKNOWN | in-place write | copy from an earlier verified render base | Try again |
| View switched and undecidable (API 29, RO open vs UNREDACTED after consent) | UNKNOWN | in-place write | copy from the render base | Reopen current version (A7); Save as copy |
| Confirmed absent (C7) | POSITIVE | — | everything | `GONE` receipt (copy); Restore retained as copy (in place) |
| Consent declined | UNKNOWN (user) | that write | everything else | Try again; Save as copy; Leave |
| SecurityException on read | UNKNOWN | writes/deletes on that row | open of other photos, copy from the render base, editing | Try again |
| Volume unmounted | UNKNOWN | writes/deletes on that volume | other volumes | Try again when mounted |
| Null cursor / provider exception | UNKNOWN | writes/deletes on that row | others | Try again |
| Journal corrupt / digest mismatch of a blob | POSITIVE (private damage) | writes needing that blob | writes not needing it; recovery bytes that still verify are kept and exportable | Recover verifiable versions as copy; Discard damaged record (informed) |
| Journal version unsupported (newer) | POSITIVE (format) | all writes to that root | reads, rendering, AI copy (separate store) | Update app; Leave |
| Interrupted write, digest = neither | UNKNOWN (cannot tell partial from external) | auto write | read-only open, copy | Finish saving (token); Leave as is; Recover original as copy |
| Insufficient private storage | POSITIVE | the mutation that needs it | copy if it fits; reads | Free space; Save as copy; Discard eligible versions (informed) |
| Other records unresolved (noise) | — | **nothing** for this photo | a clean, unrelated photo always saves | — |

Rules. An UNKNOWN may stop an irreversible write or delete **on the identity it concerns**, never unrelated reads, renders, copies or other photos. Recovery of one record never blocks another ([SV:510–567](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L510-L567) already isolates per record; keep it). The sole verified recovery bytes are never discarded to unblock anything; "Discard" is an explicit, informed, version-bound choice that the UI names. Every exit has a test (T-G2-*).

## 7. G3: pre-write retention, storage admission, residual race, go/no-go

**Retain before every in-place overwrite** (Save, confirmed Revert, resolve, G1 lineage write, restore): after consent, read the exact pre-write bytes X through `rw`, check digest = the token / expected digest, write X as a content-addressed version blob, fsync file **and** directory (fixes N5), read back and verify, reference it in meta (`retained[] = {sha, reason: ORIGINAL|PRE_WRITE|PRE_REVERT|LINEAGE, createdAt}`), and only then the final recheck and P-WRITE. Identical bytes are stored once (dedup by digest, with one reference per reason). Atlas's own previous output is a prior version too and is retained (strict reading of G3); Strategy may relax that only with an explicit decision (O4).

**Final recheck** sits immediately before `openOutputStream("wt")`: identity, rowVersion, digest of a fresh `rw` read = X. Between that read and the truncate there is no suspension, encode, consent, journal write or other IO.

**Storage admission** before any mutation: `needed = size(X if not already retained) + size(pending) + size(new base/recipe blobs) + reserve`, `reserve = max(64 MiB, 2 × largest blob)`, checked with `StatFs` on `noBackupFilesDir`. Short → typed `InsufficientStorage(needed)` before anything is written; nothing is evicted silently. Release rules are in §7.2.

### 7.1 Terminal commits are non-destructive

No successful operation, recovery step or abort ever removes a record that holds a retained reference. `store.clear` ([ST:242–248](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L242-L248)) is used only for a record with **no** retained references.

| Operation | Today | Contract terminal commit |
| --- | --- | --- |
| Revert success ([SV:492](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L492)) and RC-R on original digest ([SV:535](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L535)) | `clear` the whole record | meta → `REVERTED{savedSha = originalSha, retained[] += PRE_REVERT(X), recipe moved to lineage}`; nothing deleted; a later Save starts from the original as row content and keeps the earlier references |
| Resolve of an interrupted Revert ([SV:188](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L188)) | `clear` | same `REVERTED` commit; the observed bytes were retained first (RS-2) |
| Resolve of an interrupted Save ([SV:187](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L187)) | commit | commit with `retained[] += PRE_WRITE(observed)` |
| Abort of a WRITING Save with digest = before-write ([ST:162–169](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L162-L169)) | restores previous state; for a first Save `clear`s the record (deletes `original.bin`) | first Save: the row was never written, so `original.bin` is not a recovery version yet (its bytes are the row's verified current content, proven by the digest match); the abort may delete only blobs that this transaction created and never referenced in a committed meta. Later Saves: restore the previous COMMITTED meta exactly, keep every earlier reference |
| Abort of a Revert ([ST:178–182](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L178-L182)) | back to COMMITTED | same, plus keep `PRE_REVERT(X)` if it was written (dedup) |
| Crash after the provider write, before meta commit (IP-7→IP-8, RV-3→RV-4) | recovery commits or clears by digest | recovery commits **non-destructively** by digest; X was retained before the write, so it survives every crash point |

### 7.2 Per-version release criteria

| Reason | Created by | Released only by |
| --- | --- | --- |
| `ORIGINAL` | first in-place Save (U read after consent) | explicit informed discard of that version (version-bound: names its digest and date), never by Revert, restore, export or GC |
| `PRE_WRITE` | every later in-place overwrite (Save, resolve, G1-2) | explicit informed discard |
| `PRE_REVERT` | every Revert / restore | explicit informed discard |
| `LINEAGE` (G1 old record: original, base, recipe, retained) | G1-2 swap | explicit informed discard of that lineage |
| copy request payload | C1 | the request reaching `PUBLISHED` (payload copied into the per-URI copy record) or `GONE` |
| open session `R` copy (A2) | open | end of the editor session, or GC of a dead session |
| transaction scratch (`pending.bin`, next blobs of an aborted transaction) | prepare | commit/abort of that transaction |

A restored or exported copy does **not** release anything: the row and the new item are mutable user items. An export may be offered next to Discard ("exported; also delete the private copy?"), but the discard is still the user's explicit choice. Storage pressure leads to `InsufficientStorage` refusal (above), never to release. The only losses outside this table are the storage-loss limits of §8.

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
| Store root | none | new root `editor-save-v2/` with `FORMAT` = `{"format":"atlas-editor-save","version":2}` written once, atomically (migration below) |
| Record meta | `meta.properties`, no version key ([ST:250–265](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L250-L265)) | `schema=2`, `recordSeq`, `retained[]` (sha, reason, createdAt), `lineages[]`, `savedRoSha`, `savedPixelDigest`, `savedRowVersion`, state incl. `REVERTED`, `token` for in-flight ops |
| Copy request index | text file = URI ([ST:208–229](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L208-L229)), separate from the record | request directory `requests/<sha256(requestId)>/` with payload blobs and one meta `{v:2, requestId, intentKey, state, uri?, destIdentity?, receipt?}` as single commit point (§5); `GONE`/`LEGACY_UNKNOWN` receipts kept |
| Shell copy intents | 2 lines, no version, no fsync ([CI:40–57](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L40-L57)) | `v2` header, `{requestId, intentKey, state}`, fsync + atomic rename; v1 readable |
| Open render base copies (A2) | none | `editor-open/<session>/` scratch, released at session end |

Migration (v1 = the 2fbce7d layout, no `schema`). **No v1 transition ever runs during or after migration**: the v1 recovery itself is the stopped, unsafe contract (it deletes a pending row before releasing its index, [SV:549–552](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L549-L552) / [ST:231–239](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L231-L239), and clears Revert records, [SV:532–538](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L532-L538)).
1. **Parse v1 read-only.** Under the lock, before any provider call, read every v1 meta and request index without writing; unparseable or unknown-state entries become `LEGACY_UNKNOWN` evidence, kept as files.
2. **Copy, do not move.** Write the v2 root (`editor-save-v2/`) from the parsed data: every v1 `original.bin`, base, recipe and `pending.bin` blob becomes a v2 retained reference (`ORIGINAL`, `LINEAGE`, or `LEGACY_PENDING`) after digest verification; a blob that fails verification is kept as evidence and its record marked damaged (§6). Then atomically rename the v1 root to `editor-save-v1-migrated/` (kept until explicit discard; never read by v2 again except for evidence).
3. **Map states, then reconcile with v2 rules only.** v1 `COMMITTED` → v2 COMMITTED; v1 `WRITING` / `REVERTING` → v2 same states with v2 non-destructive commits (§7.1); v1 `COPY_PENDING` → v2 request in `COPY_PENDING` with `destIdentity` = the v1 recorded identity, reconciled by C5/C6/C7 (so an incomplete owned pending row goes through `COPY_DISCARDING` first, and denied vs absent are distinguished).
4. **Old request IDs.** A v1 request index whose record exists and is committed → adopted as `PUBLISHED{uri, destIdentity}` only after a bracketed observation shows the row with that identity; otherwise `GONE` (confirmed absent) or `LEGACY_UNKNOWN` (unknown). A v1 index pointing at a missing record (N2) → `LEGACY_UNKNOWN`. `LEGACY_UNKNOWN` never inserts on retry: `CopyUnresolved` with exits (open the folder, start a new copy explicitly).
5. **v1 shell intents** (`{requestId, recipe}`, [CI:45–49](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L45-L49)) carry no intent key: they may only resume an adopted `PUBLISHED` receipt; anything else is shown as unresolved and needs a new explicit intent.
A newer, unknown root version makes the store read-only (§6).

Downgrade: after step 2 the v1 root no longer exists under its v1 name, so a downgraded v1 build finds no records: Revert and copy retry are unavailable there, but it runs no destructive v1 recovery and every byte stays in `editor-save-v2/` and `editor-save-v1-migrated/` for the upgraded build. Downgrade is therefore *safe but degraded*, and the implementation plan must test it (T-G5-6).

Identity validation on reuse, deletion and restoration: every use re-checks identity (§3). A record whose identity is POSITIVE-gone keeps its recovery versions as **orphaned recovery** (listed, restorable as copy) until explicit discard (decision O3 for deleted photos).

Garbage collection (on start and after each operation, under the lock, never on UNKNOWN):
- `.discard-*` directories: delete (already detached; N1).
- record directory without meta older than 24 h: delete (IP-1 orphans, N11); request directory without meta older than 24 h: delete (CB-1…4, nothing was inserted).
- blob not referenced by meta (`base`, `recipe`, `next*`, `original`, `retained`, lineages): delete only when the record is in a terminal state.
- `pending.bin` with a COMMITTED record: delete.
- `cacheDir` `atlas-edit-*` temps (W-TMP) and `editor-open/*` of ended sessions: delete.
- request receipts (`PUBLISHED`, `GONE`, `LEGACY_UNKNOWN`): kept; they are small and stop silent duplicates (N2).
- unknown files: left alone.

Never deleted by GC: any referenced recovery version (§7.2), original, active render base, request receipt, and never any MediaStore row (published rows are user items). No silent clearing.

Limits: `noBackupFilesDir` is lost on clear-data and uninstall and is not transferred by device migration or backup. Then Revert and every recovery version are gone; Atlas does not promise recovery across loss of private storage and the UI never implies it. A rebuilt media database changes every identity: records become orphaned recovery (above).

## 9. G4: interleavings, locking, intent

**Ownership.** One process-wide mutation lock (today `EditorSaver.mutex`, [SV:678–679](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L678-L679)) serialises every editor mutation and every recovery step. Durable ownership is the record state: a non-COMMITTED record owns its identity until reconciled; any other mutation on that identity returns typed `Unresolved(token)`. Atlas runs in one process (no `android:process` in the manifest); if a second process ever runs EditorSaver, the lock must become a file lock on `editor-save/.lock`. There is no cross-app lock and none is assumed. Lock order when two rows are involved (copy, restore-as-copy): the global lock only; if per-identity locks are introduced later, take them in identity-hash order, and a new destination row is unlocked until journaled.

| Holder ↓ / requested → (same identity) | Save in place | Save as copy | Revert | Resolve | Recover | resumeCopy | AI copy (AiEditSaver) | Open/read |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Save in place (in flight) | queue; then token check (A7) | queue | queue; token check | queue | queue | queue | runs (separate lock, never writes the source) | runs (read-only) |
| Save as copy (COPY_PENDING for source X) | runs after; copy holds its own base/pending blobs | new ID only after C11 reconcile | runs | runs | reconciles copy | returns that request | runs | runs |
| Revert | queue; token check | queue | dedup by token (B5) | queue | queue | queue | runs | runs |
| Resolve | queue | queue | queue | dedup (B5) | queue | queue | runs | runs |
| Unresolved WRITING/REVERTING record | `Unresolved` | allowed from the render base (copy never writes X) | `Unresolved` | the only allowed writer | reconciles | runs | runs | read-only open |
| Stale COMMITTED record (G1) | G1-2 only | allowed (G1-4) | B2/B3 | — | no-op | runs | runs | runs |
| Saved copy Y with its own record | Y: normal in-place rules; X unaffected | Y as source: normal | Y: Revert to Y's pre-Save bytes | — | — | request receipt stays `PUBLISHED(Y, destIdentity)` (C10) | runs | runs |

Double tap: the shell blocks a second submit while busy ([SS:24–30](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorShellState.kt#L24-L30), [SS:69–70](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorShellState.kt#L69-L70)); the saver also deduplicates by intent key (in place: committed record with the same intent key and current digest = `savedSha` → `Saved` without writing) and by token (B5). Two hosts in one process: serialised by the lock; the second host's stale `O_open` fails A7/A8 → G1. Queued operations re-validate their token after acquiring the lock; a queue never carries a stale approval. After restart, queued in-memory operations are gone; only journal states survive and recovery reconciles them.

**Intent key** (§1) binds source identity, open view and digest, recipe and base digest, mode and output policy. Same request ID + same intent key resumes. A changed intent key needs a fresh ID, and only after the old request is reconciled to `PUBLISHED`, `GONE` or explicitly abandoned (C11).

## 10. G6: consumers, policy and follow-up docs

| Consumer | Pin | Depends on | Must change (follow-up units) |
| --- | --- | --- | --- |
| EditorSaver | [SV:86–193](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L86-L193) | — | typed results (`ChangedSinceOpen`, `ChangedAgain`, `Unavailable`, `Unresolved`, `InsufficientStorage`, `IntentMismatch`, `CopyGone`, `CopyStuck`, `AlreadyDone`); token APIs replace `force`; G3 retention with non-destructive terminal commits (§7.1); copy request directory (§5); output policy parameter |
| EditorSaveStore | [ST:17–278](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L17-L278) | — | v2 formats, request directories with receipts, `COPY_DISCARDING`, `REVERTED`, retained versions, lineages, GC (§8) |
| EditorPhotoLoader | [PL:69–200](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorPhotoLoader.kt#L69-L200) | saver | bracketed `O_open` (A1); render base `R` = snapshot copy or verified record base (A2/A3); export and metadata from `R`; like-with-like reopen (A3/A5); stale-record detection (A4) |
| AtlasEditorHost | [HO:76–322](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L76-L322) | loader, saver, intents | carry `O_open`, `R` and tokens; saveable consent continuations; G1/B/C exits; stop mapping every failure to "Couldn't save photo" ([HO:201–206](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/AtlasEditorHost.kt#L201-L206)) |
| EditorShellState | [SS:14–145](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorShellState.kt#L14-L145) | — | new states listed below |
| EditorCopyIntents | [CI:19–58](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/featureeditor/ui/EditorCopyIntents.kt#L19-L58) | — | v2 intent key, no overwrite of unresolved intent (C11), fsync |
| EditorReturnState / viewer cache | [RS:10–33](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/EditorReturnState.kt#L10-L33), [GV:1183–1195](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/app/src/main/java/nl/atlas/gallery/GalleryViewer.kt#L1183-L1195) | saver callbacks | G1-2 write, B3 Revert, restore and resolve refresh exactly like `savedInPlace`; a new copy triggers the rescan |
| AI Edit / Erase / Face Swap / Identity Studio | [VM:466–477](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/ui/AiEditViewModel.kt#L466-L477), [IDS:31–35](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureidentity/save/IdentityEditSave.kt#L31-L35), [AI:175–260](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L175-L260), [AIU:375–430](https://github.com/LPStruiksma/atlas-gallery/blob/2774736be56bdef92dd3485eded876b6254da6ad/app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt#L375-L430) | own `AiEditSaver` (copy-only, separate lock) | EDIT-5 adapter: `outputPolicy = AI_ALLOWLIST` (GPS off unless opted in, allowlisted EXIF, IPTC label, private lineage SQLite), copy mode only, no source writes, its own request ID per Accept; session Undo deletion is seen by C7 and recorded as `GONE` (C8) |

**AI privacy and provenance (unchanged by this contract).** GPS is discarded by default and copied only on opt-in ([SP:64](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/docs/ai-edit/SAVE_POLICY.md?plain=1#L64)); only allowlisted EXIF; the existing AI copy flow never writes its source ([SP:3–4](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/docs/ai-edit/SAVE_POLICY.md?plain=1#L3-L4)); IPTC `compositeWithTrainedAlgorithmicMedia` and `xmp:CreatorTool` are written; prompt and settings stay in private SQLite. The ordinary editor's `keepLocation = true` and carry-all EXIF ([SV:108](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L108), [SV:453–471](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L453-L471)) must **not** be inherited by AI output; the output policy is part of the intent key so a policy change can never reuse an AI request.

**Contradictions for Strategy (no production policy changed here):**
- **O1** SAVE.md calls EDIT-3 the "one save path" for AI results ([SAVE:3](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/docs/editor/SAVE.md?plain=1#L3)), but its metadata rule is carry-all with `keepLocation = true` ([SAVE:48](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/docs/editor/SAVE.md?plain=1#L48)), which contradicts SAVE_POLICY ([SP:64](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/docs/ai-edit/SAVE_POLICY.md?plain=1#L64)). Resolution proposed: output policy parameter, AI profile copy-only; Strategy confirms before EDIT-5.
- **O2** EDIT4_SHELL describes Revert as always byte-identical restore and has no stale-record path ([SHELL:24](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/docs/editor/EDIT4_SHELL.md?plain=1#L24), [SHELL:34](https://github.com/LPStruiksma/atlas-gallery/blob/a8a0082b494ee041b10cf4374003e51b5191bf09/docs/editor/EDIT4_SHELL.md?plain=1#L34)); SAVE.md exposes `force` ([SAVE:29](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/docs/editor/SAVE.md?plain=1#L29)). Both retire in favour of B/G1.
- **O3** Recovery bytes of a photo the user deleted stay in private storage until discard (§8). Privacy-friendly alternative: release when Atlas's own trash flow deleted it with consent. Strategy (or Lukas, if it is a product choice) decides.
- **O4** G3 read strictly retains every Atlas intermediate version; storage cost is unmeasured (F3). Relaxing it needs an explicit decision.
- **O5** F2 residual (GPS-only change invisible in REDACTED view) can only be closed with `ACCESS_MEDIA_LOCATION`, a human-gated permission change. Accept as residual or ask Lukas.

**UI states needing a fresh design preflight** (not designed here): changed outside Atlas (G1-1: Leave / Edit current version / Revert to Atlas original / Restore earlier version as copy); start new lineage confirmation bound to the current version (G1-2); version-bound "Revert anyway" and "changed again" (B2–B4); interrupted save or revert, extended with "Recover original as copy" (§6); copy unresolved, copy stuck and copy gone (C9, C10); insufficient storage (§7); recovery versions list and informed discard (§7, §8); unsupported journal version (§6); unavailable with retry (denied, unmounted); copy-only mode if the go/no-go fails (§7). The existing motion-clip warning ([PAR:179](https://github.com/LPStruiksma/atlas-gallery/blob/ba436a3326693ce9c676de824c2114806c25b71d/docs/editor/PARITY.md?plain=1#L179)) and AI label stay.

**Docs to update in follow-up units** (this unit edits none of them): `docs/editor/SAVE.md` (exists only on #1145), `docs/editor/EDIT4_SHELL.md` (exists only on #1146), `docs/editor/PARITY.md` (state matrix, motion-clip warning, new states), `docs/ai-edit/SAVE_POLICY.md` (EDIT-5 adapter note, #1145 and #1066 deltas), `docs/editor/AI_TOOLS.md` (save-path sentence), `docs/SAMSUNG_EDITOR_HANDOFF.md` (touched by #1146), and the changelog fragment of #1145 (`changelog.d/633-editor-save.md`).

## 11. Traceability

| Finding | Where answered | Tests |
| --- | --- | --- |
| R1-1 read failure treated as deletion; unknown digest overwritten; REVERTING rewrites blindly | §6 classes, RC-W exact decisions kept, RC-R made non-destructive (§7.1), §3 A7, C7 | T-G2-1…6, T-RV-2, T-RV-3 |
| R1-2 recipe promoted before meta | fixed at 2fbce7d (immutable blobs, [ST:153–160](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L153-L160)); kept; IP-2…IP-8 | T-IP-3, T-IP-4 |
| R1-3 recipe lineage from current bytes | fixed at 2fbce7d (base blobs); §3 separates the row observation from the render base: a healthy reopen renders the record base (A3), second Save and copy keep it (A8, A11) | T-A-8…11, T-L-1 |
| R1-4 XMP namespace handling | fixed at 2fbce7d (namespace-aware parser, [SAVE:49](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/docs/editor/SAVE.md?plain=1#L49)); metadata lineage tests kept | T-M-1, T-M-2 |
| R1-5 copy published before recipe journaled | fixed at 2fbce7d (CP-4 before CP-5); C1 adds a pre-insert intent with durable payload | T-CP-1…14 |
| R2-1 render source not bound | §3 A1–A6, SH-4, SH-5 | T-A-1…7 |
| R2-2 unversioned force Revert | §4 B1–B6 | T-B-1…5 |
| R2-3 copy delete before release; absent vs denied | §5 C6–C8, CB-13/14 | T-C-1…6 |
| SG stale record, no way forward | §4.2 G1 | T-G1-1…6 |
| GP1 / G1 | §4.2 | T-G1-* |
| GP2 / G2 | §6 | T-G2-* |
| GP3 / G3 | §7 | T-G3-* |
| GP4 / G4 | §9 | T-G4-* |
| GP5 / G5 | §8 | T-G5-* |
| GP6 / G6 | §0, §10 | T-AI-1…3 |
| GP7 / G7 | §2 (inventory), §11, §12 | all |
| N1–N11 | §2.7 | T-G5-1…4, T-C-5, T-C-7, T-A-6, T-G4-6 |
| PR #1148 receipt 1 (render base; retention; copy intent; migration; source-version bracket) | §3, §7.1–7.2, §5, §8 migration, §1 bracket | T-A-8…14, T-RV-3/4, T-CP-1…14, T-C-9/10, T-G5-5…8 |

## 12. Synthetic adversarial test matrix (proposed, none executed)

Tiers: **JVM** = unit test with fault injection through two new seams: `MediaGateway` (wraps every ContentResolver call: query, open `rw`/`r`, `wt` write, insert, update, delete, consent; scriptable outcomes and external writers) and `JournalFs` (kill after the n-th durable write, corrupt a file, report free space). **EMU** = instrumented test on the emulator's real MediaProvider with synthetic images only, run under the `emulator:run` label. Existing hooks `beforeMediaWrite`, `afterCopyPublish`, `beforeRead` ([SV:89–92](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaver.kt#L89-L92)) and `beforeCommitMeta` ([ST:17](https://github.com/LPStruiksma/atlas-gallery/blob/2fbce7d9e248e07d72e46b60f611728a976a30c6/app/src/main/java/nl/atlas/gallery/featureeditor/save/EditorSaveStore.kt#L17)) are kept. The system consent dialog itself is not automatable reliably (F6): consent boundaries are JVM; EMU uses Atlas-owned rows plus an Atlas-owned "other app" stand-in only where the platform allows.

| ID | Tier | Seam | Precondition | Action / fault | Observable invariant |
| --- | --- | --- | --- | --- | --- |
| T-A-1 | JVM | Gateway external writer | never-saved A opened (UNREDACTED) | B written before Save, in place | `ChangedSinceOpen`; no journal; row = B |
| T-A-2 | JVM | Gateway consent + writer | A opened REDACTED (other app) | B written during consent | after `RESULT_OK`: `ChangedSinceOpen`; B untouched; no original journaled |
| T-A-3 | JVM | Gateway | same, no change | consent granted | original journaled = UNREDACTED U; render from the A2 render base |
| T-A-4 | JVM | Gateway rowVersion | REDACTED open | GPS-only change, generation bumped | POSITIVE via rowVersion; API 29 profile documents residual |
| T-A-5 | JVM | Gateway | A opened, B written | Save as copy | copy built from render base A; source untouched |
| T-A-6 | JVM | Gateway views | Atlas-saved other-app photo, grant gone | reopen | UNKNOWN, read-only open, no "changed outside" (N6) |
| T-A-7 | EMU | — | own synthetic row | URI deleted and re-inserted (new identity) | record not applied; POSITIVE gone |
| T-A-8 | JVM | — | Save rotate 90°, reopen | open | render base = record base; rotation applied once (healthy reopen) |
| T-A-9 | JVM | — | as T-A-8 | second Save in place | base unchanged; Revert still restores the first original |
| T-A-10 | JVM | — | as T-A-8 | Save as copy, reopen the copy | copy base digest = record base; rotation applied once |
| T-A-11 | JVM | Gateway | Atlas-saved, external B (same identity) | open | stale (A4): recipe not loaded; render base = B |
| T-A-12 | JVM | Gateway (writer between brackets) | any | B written during the open read, or URI reused mid-read | brackets disagree → retry → `Unavailable(changing)`; never bytes A paired with identity/version B |
| T-A-13 | JVM | Gateway views | RO open of other-app photo | after consent the RO descriptor returns unredacted bytes (view switch) | API 30+: pixel digest + rowVersion decide; API 29: in-place refused, Reopen and copy offered |
| T-A-14 | JVM | Gateway | in-place write done | RO read after write differs in pixels, or bracket breaks | no `savedRoSha` recorded; later reopen uses pixel digest/rowVersion or UNKNOWN |
| T-B-1 | JVM | Gateway | A→Atlas Save→B | Revert, confirm token(B), C appears before write | `ChangedAgain(C)`; C untouched |
| T-B-2 | JVM | Gateway | same | confirm token(B), unchanged | B retained and verified; row = original; B restorable as copy |
| T-B-3 | JVM | Gateway | same | confirm twice | second call `AlreadyDone`/`ChangedAgain`, no exception, one write |
| T-B-4 | JVM | Gateway consent | token(B) | consent round trip with activity recreation | token survives; re-read before write |
| T-B-5 | EMU | — | own row | Save, external (test) write B, Revert flow | byte-exact original; B retained |
| T-IP-1…5 | JVM | JournalFs kill after IP-1…IP-5 | first and second Save | restart, recover, Save again, Revert | no lost original; exact abort/commit; Revert byte-exact |
| T-IP-6 | JVM | Gateway partial write | IP-7 partial | restart | conflict; Finish saving (token) and Leave both work; observed bytes retained before Finish |
| T-IP-7 | EMU | `beforeMediaWrite` | own row | kill-style throw at IP-6, restart | row unchanged; record aborted |
| T-CP-1…14 | JVM | JournalFs + Gateway | copy | kill at each of CB-1…CB-14 (incl. lost publish response, CB-11) | at most one visible copy; same-ID retry returns it or `CopyGone`; no orphan visible row |
| T-C-9 | JVM | Gateway | `COPY_INTENT`, insert happened, URI not journaled | token query denied / returns 2 rows / returns 0 on an unmounted volume | keep / `CONFLICT` / keep; never release, never insert again |
| T-C-10 | JVM | Gateway | `PUBLISHED{uri, destIdentity}` | copy deleted and URI reused by another item | retry → `CopyGone`, never the unrelated item |
| T-C-1 | JVM | Gateway | incomplete owned pending | kill after delete, before release | `COPY_DISCARDING` + confirmed absent → `GONE`; retry `CopyGone` |
| T-C-2 | JVM | Gateway | `COPY_PENDING` | row expired (absent) | `GONE` receipt; no new copy without new intent |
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
| T-G5-1 | JVM | — | v1 records of each state | upgrade | parsed read-only; v2 root written; v1 root renamed; only v2 rules run |
| T-G5-5 | JVM | Gateway | v1 `COPY_PENDING`, incomplete owned row, delete interrupted (v1 failure mode) | upgrade | `COPY_DISCARDING` first, then C7: absent → `GONE`, denied → kept |
| T-G5-6 | JVM | — | migrated store | run v1 code on it (downgrade) | v1 finds no records; no provider write or delete |
| T-G5-7 | JVM | Gateway | v1 index with committed record; v1 index with missing record; v1 shell intent | upgrade, retry | `PUBLISHED` after identity check; `LEGACY_UNKNOWN` (no insert); intent resumes only an adopted receipt |
| T-G5-8 | JVM | JournalFs | v1 REVERTING at original digest | upgrade | non-destructive `REVERTED`; legacy blobs retained |
| T-G5-2 | JVM | — | root `version: 3` | any write | read-only; open works |
| T-G5-3 | JVM | JournalFs | orphan dirs, blobs, temps, `.discard-*` | GC | only unreferenced artifacts removed; referenced versions kept |
| T-G5-4 | JVM | Gateway | record whose row is gone | open list | orphaned recovery listed; restore as copy works |
| T-L-1 | EMU | — | Save→reopen→Copy→reopen; Copy→reopen→Save→Revert | — | no double-applied recipe; Revert to copy's own pre-Save bytes |
| T-M-1 | JVM | — | XMP with root namespaces, alternate prefixes | carry | valid XML; layout removed by expanded name |
| T-M-2 | EMU | — | motion photo, Ultra HDR | geometry Save, colour Save, undo to geometry | clip kept/dropped/restored from base; gainmap aligned |
| T-AI-1 | JVM | — | EDIT-5 adapter with `AI_ALLOWLIST` | save | no GPS unless opted in; allowlist only; IPTC label; no source write |
| T-AI-2 | JVM | — | AI request ID reused with editor policy | — | `IntentMismatch` |
| T-AI-3 | JVM | Gateway | AI session Undo deletes a copy that has an editor record | access | C7 confirmed absent → `GONE` |
| T-RV-2 | JVM | Gateway | interrupted Revert, digest = neither | restart | conflict; Finish (token) or Leave; observed retained |
| T-RV-3 | JVM | JournalFs | Revert over external B | kill after the provider write, before meta commit; restart | `REVERTED`; original, B and every earlier version still listed and restorable |
| T-RV-4 | JVM | Gateway | `REVERTED` record | external edit C, then Save, then Revert | C retained before overwrite; all earlier versions still present |
| T-RV-5 | JVM | JournalFs | first Save | abort at before-write digest | only this transaction's unreferenced blobs removed; nothing promised is lost |

## 13. Residual risks and rollback

- **Residual race (§7):** an external write inside the recheck→truncate window is lost. Bounded, not eliminated. Copy-only fallback removes it.
- **F2 redaction:** GPS-only changes on other apps' photos are invisible in the REDACTED view without a human-gated permission.
- **Private storage loss:** clear-data, uninstall, migration lose all recovery (§8).
- **Rollback of this unit:** it adds one docs file; a plain revert removes it. Rollback of the future implementation: downgrade is safe but degraded (§8): a v1 build sees no records, runs no destructive v1 recovery, and the v2 and migrated v1 directories keep every byte for the next upgrade.

## 14. Gaps that block implementation feasibility (for Strategy)

- **F1** No platform compare-and-swap: in-place needs the go/no-go of §7.
- **F2** GPS-only change undetectable in REDACTED view (O5).
- **F3** Storage cost of strict retention is unmeasured: a benchmark on synthetic 12 MP JPEG/HEIF series is needed before choosing admission numbers (O4).
- **F4** Pending-row expiry and confirmed-absence behaviour differ between API 29 and 30+; needs an EMU probe before C7 is relied on.
- **F5** Directory fsync after rename on Android file systems: process death is covered by the current design; power loss is unproven.
- **F6** The system consent dialog cannot be driven reliably in CI; consent boundaries are proven at JVM only.
- **F7** Whether a `createWriteRequest` grant persists across process death or reboot is not established in this repository; A5 must not depend on it (it does not: it falls back to UNKNOWN).
- **F8** O1–O5 need Strategy (O3, O5 possibly Lukas).

## 15. Proof for this unit

Executed: reading of every pinned file above, cross-checked against the R1/R2 receipts, the #1146 handoff and the gap pass; exact-head CI (`AutoDev tenant check`, public text guard) on the PR that adds this file. Not executed: any Android runtime, emulator or device run, any test in §12. No eval/held-out read.
