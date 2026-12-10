# Share derivative provider (#1124, SHARE-1A-P)

Transport only. ATLAS can hand another app one already-sanitized still-image derivative through a dedicated, isolated, expiring, read-only provider. No share UI uses it yet (consumer #1123 is held), the provider is not a sanitizer, and nothing here changes, copies or names an original. No user-visible capability is claimed.

Code: [`ShareDerivativeProvider.kt`](../../app/src/main/java/nl/atlas/gallery/featureshare/ShareDerivativeProvider.kt), [`ShareDerivativeStore.kt`](../../app/src/main/java/nl/atlas/gallery/featureshare/ShareDerivativeStore.kt). Proof: [SHARE_PROVIDER_PROOF.md](../testing/SHARE_PROVIDER_PROOF.md).

## Registration

```xml
<provider android:name=".featureshare.ShareDerivativeProvider"
    android:authorities="${applicationId}.share"
    android:exported="false" android:grantUriPermissions="false">
    <grant-uri-permission android:pathPattern="/v1/......................" />
</provider>
```

A separate provider; the diagnostics FileProvider and every intent filter are unchanged. No new permission, `readPermission`, network, service, WorkManager use, dependency or startup edit. The `grant-uri-permission` pattern is a length-shaped eligibility gate only (22 single-character wildcards); the provider validates the real shape itself.

## URI and token

Only `content://<applicationId>.share/v1/<token>` is accepted, compared on the raw string: no query, fragment, extra segment, encoded alias, traversal, root, collection or other authority. The token is 16 bytes from `SecureRandom` as canonical unpadded base64url (22 characters; decode and re-encode must be equal). Duplicates are rejected without overwriting and tokens are never reused. Stored file names are the SHA-256 of the token, never the token, a source path or an original name.

## Caller rules

- External callers need the actual calling UID's exact temporary read grant (`checkUriPermission` for the calling pid/uid) on every `query` and `openFile`, in addition to the framework's own check. There is no shell or system shortcut for data.
- ATLAS issues grants only as exact read grants: an explicit `ACTION_SEND` with the MIME type and one `ClipData` URI, `FLAG_GRANT_READ_URI_PERMISSION` only. Never prefix, persistable or write grants.
- `query` returns only `OpenableColumns.DISPLAY_NAME` (`share.<ext>`) and `SIZE`; any other column, selection or sort is refused. `openFile` accepts only mode `"r"` (`MODE_READ_ONLY`). `insert`, `update`, `delete` and `call` throw. No original fallback.
- MIME: API 34+ `getTypeAnonymous` returns null for everyone. `getType` returns the committed type only to ATLAS itself or an exact read-granted caller, otherwise null. **API 29–33 exception:** the framework mediates a cold `getType` as `SYSTEM_UID` with the caller identity cleared, so for that MIME-only call a live, unexpired canonical token returns its allowlisted type and anything else null. This is an accepted existence/type oracle for an already-known 128-bit token: no name, size or bytes. Recipient compatibility on other apps is not claimed beyond the synthetic recipient proof.

## Content

Still images only. Allowlisted containers: `image/jpeg`, `image/png`, `image/webp`, `image/heic`, `image/heif`. Allowlisting a container is not a claim that its sanitization works; #1123 must prove each type before enabling it. Video derivatives are unsupported (maximum size 0); the existing video Off path is untouched. Other types, and types inferred from file names, are rejected.

Publication (`ShareDerivativeProvider.publish`, app-internal, off the main thread): admit under quota → write exactly the declared bytes into a private stage → atomic commit (data rename, then record rename; the record rename is publication). Uncommitted, canceled, failed or abandoned stages are never resolvable and are removed on recovery after process recreation.

## Lifetime

Hard 24 hours (86,400,000 ms) from atomic publication, on `SystemClock.elapsedRealtime()` of the publishing boot, with the boot identified by persisted `Settings.Global.BOOT_COUNT`. Not from chooser return or first read; a still-valid copy is not deleted because the chooser returned. No wall-clock fallback: wall-clock changes cannot extend it.

One eligibility predicate (`ShareDerivativeStore.resolve`) serves every data and MIME path and re-reads the persisted record on each access. An entry is ineligible at or after its deadline, or on a changed or unreadable boot count, elapsed time below the publication sample, a corrupt, missing or mismatched record or data file, or deadline overflow. Ineligible entries are denied at the read boundary even if cleanup has not run, then revoked (resource-wide two-argument `revokeUriPermission(uri, FLAG_GRANT_READ_URI_PERMISSION)`) and deleted. Revocation uses only a token whose SHA-256 is the entry's file key: the requested token on a read, else the record's token, this process's own issue map, or the entry's `<key>.tok` file, so a record copied from another entry never revokes that other entry. If revocation throws, the files stay (still denied) and a later cleanup retries. If no key-verified token survives at all (record and token file both lost after process recreation), no grant can be targeted: the files are deleted, the read boundary keeps denying, a `revoke-unrecoverable` failure is recorded, and any later access with the exact token (which reaches the store only with an exact grant, as ATLAS, or as legacy mediated `getType`) revokes that token's grant. Whether that residual case (a grant whose holder never presents its token again, until reboot) is acceptable is a Strategy decision on #1124. Retained failures (failed revocation, deletion or measurement, strays, entries without a readable record) keep cleanup scheduled every 60 s while the process lives, independent of entry deadlines. A reboot therefore invalidates everything; there are no persistent grants. Already-opened descriptors and copies a recipient made cannot be recalled.

## Quota

At most 64 staged plus committed entries, 64 MiB (67,108,864 bytes) per image and 256 MiB (268,435,456 bytes) staged plus committed in total, including in-flight reservations. Admission, publication and cleanup are serialized; oversize or over-budget work is refused before writing. A valid committed entry is never evicted (expired entries are not valid and are removed first). A stage keeps its reservation until its writer has returned and its part file is deleted, so canceling a running write does not free bytes early; overlapping writes of one stage are refused. Files that could not be deleted keep counting toward the 256 MiB cap (a directory counts every regular file inside it) until a later cleanup removes them. Only `NoSuchFileException` counts as absent: any other stat error makes usage unknown, so new admissions return `StorageFailure("usage-unknown")` and nothing is reported as deleted. A writer always finalizes its stage, whatever the supplied stream throws. Count or aggregate exhaustion returns the distinct typed `BudgetExhausted(COUNT|BYTES)`, separate from `Oversize`, `Unsupported` and `StorageFailure(reason)`. #1123 must keep On and show a recoverable message in its failure/Retry/Cancel state (for example "Share storage is full. Try again after earlier shares expire."), never switch Off or dispatch an original.

## Startup and cleanup

`onCreate` does no disk, settings or directory I/O: it queues bounded cleanup on the provider's own daemon thread and returns. Cleanup runs at start (background recovery after process recreation), on access and publication, and at the next deadline while the process lives. It touches only the provider's own subtree (`cacheDir/atlas-share-v1`) and own tokens. No symlinks: the root, `staging/` and `committed/` must be real directories and every payload, record and token file a regular file (an entry with a missing or non-regular token file is ineligible), checked without following links; a link fails closed and cleanup deletes the link itself, never its target. `openFile` opens with `O_NOFOLLOW` and serves the descriptor only if it is a regular file of the committed size with the same device and inode as the checked name. Every cleanup, revocation, deletion, open or background-task failure is kept as a full record (operation, reason, exception class, message, stack; the token text replaced by `[token]`) in `ShareDerivativeStore.failures()` and logged under tag `AtlasShare`. No exact deletion time is promised while ATLAS is force-stopped; the read boundary still denies.

## Retention and rollback

Only generated derivatives live in `cacheDir/atlas-share-v1` (`staging/`, `committed/` with `.bin`, `.rec` and `.tok` files). A plain revert removes the provider registration and code; the left-over private cache files are then unreachable and can be deleted safely (or are removed with the app cache). Originals are never touched.
