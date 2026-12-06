# Share location sanitizer (#1514, SHARE-1A-S)

Standalone implementation only. No viewer or provider/store is wired to it and no user-visible capability is claimed. Originals are opened read-only and never modified; the sanitizer has no network or publication path.

## Result, source, and ownership contract

`SourceRevision` binds the captured private snapshot to URI, row ID, declared size, modified value, optional generation, declared MIME, provenance state, and the snapshot SHA-256. Identity is read before and after the bounded copy. Missing identity/provenance, a changed tuple, size mismatch, cancellation, or any failure produces no handle. The digest binds the result to captured bytes, not an atomic MediaStore transaction: #1123 must recheck current identity/generation and compare a fresh bounded digest when identity is weak before dispatch.

`Verified` contains sniffed MIME, exact size and SHA-256, the revision, separate original-location knowledge, and an owned read-only private handle. It is always a derivative, including when no carrier was observed. The caller owns `close`, which deletes it; #1123 must digest the same handle before publication and then close it. `Declined`, `Stale`, `Canceled`, `Oversize`, and `Failed(full diagnostic)` expose no bytes. Work and verified files use neutral random names below a caller-supplied isolated app-private sanitizer root, not `cacheDir/atlas-share-v1`; failed work is deleted in `finally`, and abandoned `work-*` files are removed at the next use. A process kill can retain a verified file until its owner or app-private-data cleanup removes it. Provider quota, expiry, grants, names, and API are unchanged.

The source and output limit is 64 MiB (67,108,864 bytes). Reads are 64 KiB and short/zero reads, malformed lengths, overflow, MIME mismatch, stale identity, cancellation, and errors fail closed. The implementation presently holds the bounded snapshot in memory while reconstructing, so its additional allocation can approach twice the item size; #1123 must not enable this consumer until a bounded-memory follow-up and hosted device pressure proof are accepted.

## Actual format matrix

| Sniffed container | State | Reconstruction, preservation, verification, and limits |
|---|---|---|
| PNG | **Verified (structural/JVM); consumer remains off** | CRC-valid structure is walked. `eXIf`, `tEXt`, `zTXt`, and `iTXt` are removed. Only `IHDR`, `PLTE`, `IDAT`, `IEND`, validated color (`iCCP`, `sRGB`, `gAMA`, `cHRM`), `pHYs`, and `tRNS` are retained; compressed IDAT bytes, dimensions, color and transparency are not re-encoded. A separate post-reconstruction walk permits no other carrier. Synthetic tests cover metadata removal, payload/color retention, malformed input and framework sample decode. Arbitrary ancillary chunks and textual metadata are intentionally lost. Original-location knowledge is `PRESENT` when a removed carrier exists, otherwise `UNKNOWN` (never inferred absent). |
| WebP | **Verified (structural/JVM); consumer remains off** | RIFF length and chunk bounds are walked. A single still `VP8 `/`VP8L` payload plus `ALPH`/`ICCP` is reconstructed byte-identically; `EXIF` and `XMP ` are removed. Animation and multiple/no still payloads fail. A separate output walk admits only those named chunks. Synthetic proof covers carrier removal and payload retention. Android framework decode proof and VP8X feature-bit reconstruction are not yet available, so #1123 must keep this type off. |
| JPEG | **Declined** | Signature is attempted, then declined: safe orientation-only EXIF reconstruction, IPTC/extended-XMP removal, MPF dependency analysis, secondary image/trailer/motion stripping, and an independent verifier are not available under existing dependencies. |
| HEIC | **Declined** | Signature/brand is attempted, then declined: current dependencies provide no independent bounded ISO-BMFF item/property/auxiliary metadata verifier. No binary fixture was committed and no encoder availability is treated as proof. |
| HEIF | **Declined** | Same concrete ISO-BMFF limitation as HEIC. |

Verified absence is metadata-carrier absence only, never visual-place or steganography anonymization. Unknown, inaccessible, redacted, zero-filled, duplicate, nested, malformed, or opaque metadata is not treated as proof of no original location; unsupported structures fail or are declined rather than copied. The PNG/WebP policy copies no arbitrary free text, unknown extension, or uninspected nested payload.

## Synthetic proof and remaining verification

JVM fixtures are generated in test code (no real media and no committed HEIC/HEIF binaries). They exercise all five allowlisted signatures; positive PNG/WebP carriers; MIME mismatch; malformed/truncated bytes; stale same-size identity; unavailable provenance; cancellation; short read; orphan cleanup; digest/size; ownership deletion; and no handle on non-success. The Android test independently asks the framework to decode the verified generated PNG and checks its dimensions. Exact-head hosted Android/JVM compile/tests and emulator execution plus independent PR review remain required; local compilation is not emulator evidence. JPEG, HEIC, HEIF and WebP consumer enablement remain off. No Samsung parity, publication, recipient, visual anonymization, or provider behavior is claimed.
