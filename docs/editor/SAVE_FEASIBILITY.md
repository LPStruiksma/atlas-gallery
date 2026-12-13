# EDIT-3F — copy-only Save feasibility (rev 2)

Unit [#1149](https://github.com/LPStruiksma/atlas-gallery/issues/1149), parent [#633](https://github.com/LPStruiksma/atlas-gallery/issues/633), goal [#629](https://github.com/LPStruiksma/atlas-gallery/issues/629). This is an investigation, not a save contract, parity claim or implementation authorization. The shipped consumer is `featureaiedit/save/AiEditSaver.kt`; its existing AndroidTest and isolated `AiEditLineageStore` are baselines, not edited.

## Evidence ledger

All actual provider operations use the target app UID and uniquely named synthetic JPEGs on the external-primary volume. F means a deterministic test-local fault model on the emulator, not provider proof. No permissions added. OBSERVED is reserved for actual logged results (for F, observations of the model only); DOCUMENTED refers to the linked API documentation; UNKNOWN covers missing evidence and limits. **Before CI, every runtime result is UNKNOWN.** No inferred successful execution.

| ID / method in SaveFeasibilityAndroidTest | Tier, API and fields to inspect | Initial state |
| --- | --- | --- |
| P01_singlePrivateSnapshot | M: openInputStream once to private file; SHA-256, decode pixel, EXIF date, XMP digest; diagnostic read after fixture mutation is not output input | UNKNOWN pending run; external writer coherence UNKNOWN |
| P02_insertAndLookup | M: fsynced intent before insert; returned URI and scoped token query; ID/owner/volume/path/name/pending; null, error, zero, one, multiple distinct | UNKNOWN pending run |
| P03_lostReplyBeforeAndAfterUriJournal | F: durable pre-URI model hides successful insert reply; zero match is unresolved; isolated real saver afterInsert injection (after recordInserted only), URI/intent and catch outcome | UNKNOWN pending run; no real pre-journal crash claim |
| P04_renameThenMove | M: update exact synthetic row, exact and original-token/path observations before/after each; refusal logged | UNKNOWN pending run |
| P05_defaultAndPendingViews | M: exact and scoped query, default vs include-pending for pending and published rows; status/count and owner/pending values | UNKNOWN pending run |
| P06_ambiguousLookupFaults | F: filtered zero, null cursor, permission error, duplicate, pending expiry modeled separately; independent absence witness only a positive control | UNKNOWN pending run; actual expiry/external visibility UNKNOWN |
| P07_exactUriCleanup | M: exact returned URI only with single ID, owner, volume, path and pending state verified, delete count and post-query; F: published, owner/path mismatch, no URI and duplicate token refuse mutation | UNKNOWN pending run |
| P08_payloadReceiptAndReferenceTransfer | F: private durable payload, receipt and referenced prewrite model; published without installed receipt, stale/newer conflict, referenced prewrite, control | UNKNOWN pending run; no production journal implemented |

Each case emits `ATLAS_SAVE_FEASIBILITY` log lines keyed by P-ID with tier, SDK, provider, volume, UID scope, view, read permission state and observation or error. Lookup count is represented by ZERO/ONE/MULTIPLE and the row list; NULL_CURSOR and error are not zero. A refusal or negative observation is valid evidence, not proof of success. A test assertion failure is not an accepted observation of success. For incomplete fixture setup, inspect the UNKNOWN record and identify the remaining untested subcases. A missing/skipped testcase or missing keyed evidence is incomplete.

### Review collection

Review first checks code, then adds `emulator:run` on this PR head per [EMULATOR_TESTS.md](../testing/EMULATOR_TESTS.md). Inspect exact-head non-skipped build-apk API 35 run, shard/job logs and `ATLAS-android-UI-evidence-shard-*` or merged `ATLAS-android-UI-evidence`, `app/build/outputs/androidTest-results` and reports. Match all eight test method names and keyed observations (including both P03/P07 tiers where applicable). Link the head, run, individual shard/job and artifact in Review; report each actual observation separately from unrelated suite failures. No CLEAN/merge without exact-head green emulator-ui. No runtime results are asserted in this document; the Review receipt supplies the observed ledger and any missing evidence. No S24+ or API29/other-API claim.

## Shipped baseline branch matrix (static trace, before emulator evidence)

Classification is conservative: **unsafe** means a code path violates this investigation's proposed copy-only constraint; **UNKNOWN** means behavior is not established by this investigation; **proven within scope** requires actual evidence, not a green build or model result. Static facts are not runtime proof. Send unsafe paths to Strategy for separate remediation, never fix them in this unit.

| Method / branch | Static assessment | Probe / limit |
| --- | --- | --- |
| saveBlocking: sourceFacts, candidate decode, copyExif | Unsafe provenance gap: original facts and EXIF are separate observations; pixels decode candidateUri, originalRevision comes from candidate; no single source-byte snapshot binds these observations. Not an original decode. | P01; external-writer coherence UNKNOWN |
| saveBlocking: registerIntent before insert, recordInserted after response | UNKNOWN across insert success with lost response; token lookup is not durable returned-URI identity. | P02/P03 |
| saveBlocking: insert null/error, recordInserted failure or later failure before published flag | Unsafe when pendingItem returns null after a possible insert: finishIntent discards journal/lineage; missing visibility is not confirmed absence. | P02/P03/P05/P06 |
| saveBlocking catch: pending row | UNKNOWN for exact URI same-uid until P07; unsafe for token-only row selected without a previously recorded URI. | P03/P07 |
| saveBlocking catch: published row | UNKNOWN runtime; code avoids deletion and retains lineage on visible published row. | P05/P07 |
| saveBlocking catch: query/delete/finishIntent failure | UNKNOWN runtime; cleanup exception is suppressed on original failure, journal intended to remain; no retry proof or transaction with provider. | P06/P08 |
| saveBlocking: update publish fails or throws after provider commits | UNKNOWN; published flag can lag provider, catch consults pendingItem; null outcome then unsafe discard. | P05/P06/P08 |
| saveBlocking: publish success, finishIntent fails | UNKNOWN; runCatching ignores cleanup failure; next recovery may retain visible published lineage, but visibility may be filtered. | P05/P08 |
| recoverInterruptedSaves: row null | Unsafe: finishes intent with discardLineage=true even when missing/filtered/unbound; no distinction. | P05/P06 |
| recoverInterruptedSaves: pending row | UNKNOWN exact URI cleanup within emulator; unsafe token-only recovery under exact-recorded-URI constraint. Delete count must equal one; delete and finishIntent not atomic. | P03/P07/P08 |
| recoverInterruptedSaves: published row | UNKNOWN; code retains lineage and finishes intent, not proof of durable payload/receipt consistency. | P05/P08 |
| recoverInterruptedSaves: lookup/delete/finishIntent throws | UNKNOWN; exception escapes, later intents may remain unprocessed. No cross-store atomicity demonstrated. | P06/P08 |
| pendingItem: recorded URI parse/collection mismatch | Rejects mutation but unsafe caller null-discard; cannot establish absence. | P06/P07 |
| pendingItem: recorded URI zero rows, owner/path mismatch | Rejects mutation but unsafe caller null-discard; moved row can still exist; visibility/ownership unknown. | P04/P05/P06 |
| pendingItem: recorded URI multiple rows | Unsafe: uses first row, no uniqueness check. Exact item cardinality is not assumed under fault model. | P06/P07 |
| pendingItem: recorded URI single matching pending or published row | UNKNOWN same-uid until observed; validates URI, owner and path, but no proof of stable identity across query and deletion/external change. | P04/P05/P07 |
| pendingItem: legacy/unbound name | No name-based deletion (static); unsafe caller discards unresolved journal rather than retaining tombstone. | P06/P07 |
| pendingItem: token lookup zero or only wrong-owner rows | Unsafe null-discard; no confirmed absence. | P02/P04/P05/P06 |
| pendingItem: token lookup single matching owner | Unsafe without a previously recorded exact URI; constructs URI from returned ID rather than binding durable intent to that URI; no external writer proof. | P02/P03/P07 |
| pendingItem: multiple matching owner rows | Rejects ambiguity by throwing (static); runtime UNKNOWN, journal handling depends on caller. | P06 |
| pendingItem: null cursor or query permission/error | Throws rather than claiming absence (static); retention/progress UNKNOWN in both callers. | P06 |

Read source: [AiEditSaver.kt](../../app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt) (`saveBlocking`, `recoverInterruptedSaves`, `pendingItem`, `copyExif`); [AiEditLineageStore.kt](../../app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditLineageStore.kt) (`registerIntent`, `recordInserted`, `finishIntent`). The P03 afterInsert seam is explicitly after recordInserted; it does not simulate pre-journal death.

## Architecture comparison — proposals, not a contract

| Concern | Copy-only first milestone | In-place / migration (deferred; no probes) |
| --- | --- | --- |
| Source identity | One read into immutable app-private byte snapshot plus digest. All source-derived decode/input, permitted EXIF/XMP and lineage use those bytes; separately bind candidate pixels to that snapshot; no later source read feeds output. No forbidden metadata copy. Initial stream coherence remains UNKNOWN and may affect copied content even though source untouched. | Bracketed/concurrent/metadata-only source-version and conditional mutation proof remain unmet. Pixel equality/rowVersion insufficient. |
| Provider identity and visibility | Durable pre-insert intent, returned URI identity, explicit unresolved tombstone/no automatic retry if ownership or visibility insufficient. P02–P07 determine evidence limitations, not authorization. | Consent and cross-app writer identity/conditional mutation UNKNOWN. |
| Durable payload and receipt | P08 models retained payload when publication exists but record is not installed; stale/newer record conflict unresolved; conditional transfer only after matching installed receipt; referenced prewrite retained. No actual provider/database atomicity established. | Prewrite retention implementation, activation marker, dual-root migration, downgrade write-disable and forward-only recovery deferred. |
| Acceptance | Copy-only feasibility or alternative architecture decision returns to Strategy; unsafe shipped branches need separate remediation. | No successful probe authorizes an in-place write; #633 Save/Revert acceptance unchanged. |

## Documented API limits

- [MediaStore.MediaColumns.IS_PENDING](https://developer.android.com/reference/android/provider/MediaStore.MediaColumns#IS_PENDING): DOCUMENTED pending item ownership/visibility semantics; no inference that any successful empty query is definitive absence.
- [MediaStore.setIncludePending](https://developer.android.com/reference/android/provider/MediaStore#setIncludePending(android.net.Uri)): DOCUMENTED deprecated API for pending visibility; probe the baseline API on 35, not a recommendation to ship it.
- [ContentResolver.query](https://developer.android.com/reference/android/content/ContentResolver#query(android.net.Uri,%20java.lang.String[],%20java.lang.String,%20java.lang.String[],%20java.lang.String)): DOCUMENTED nullable cursor/error possibilities, not cross-app visibility or atomicity.
- [MediaStore.MediaColumns.OWNER_PACKAGE_NAME](https://developer.android.com/reference/android/provider/MediaStore.MediaColumns#OWNER_PACKAGE_NAME): DOCUMENTED owner field; nullable visibility does not grant identity.
- [MediaStore.setRequireOriginal](https://developer.android.com/reference/android/provider/MediaStore#setRequireOriginal(android.net.Uri)): redacted/unredacted comparison UNKNOWN by design; no ACCESS_MEDIA_LOCATION permission. Cross-app writes, consent and other-owner pending visibility remain UNKNOWN beyond specifically documented guarantees.

No production, workflow, manifest, dependency or protected change; no real photos or device operations. Negative/inconclusive results return to Strategy, not automatic retry. Teardown only removes positively bound synthetic rows, never by wildcard/name alone.
