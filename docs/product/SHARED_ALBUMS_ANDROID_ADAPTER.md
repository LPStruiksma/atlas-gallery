# SHARED-D — Android shared-album adapter

Unit [#1455](https://github.com/LPStruiksma/atlas-gallery/issues/1455), [SHARED-A contract](SHARED_ALBUMS_CONTRACT.md), [SHARED-C provider](SHARED_ALBUMS_PROVIDER.md). This is an adapter for the synthetic HTTP v1 contract, not a deployed feature or a parity claim. Production networking, permissions and provider readiness remain separate (#1456, #1457), and consumer/device proof remains #1307.

## Mapping

| Operation | Request and admission |
| --- | --- |
| List | Fixed provider path; first successful response establishes principal and generation from matching body and headers. Later requests require the current account and request identity. Removed or changed scopes invalidate projections. |
| Snapshot | Exact album/incarnation path and optional prefix; matching actor, scope and strict typed fields; SharedSession read key; no inferred total for a partial listing. |
| Media | Current entitled item and fresh per-open request, matching principal headers and verified provider MIME. Scope/read invalidation discards stale callbacks. Returned bytes are not indexed or cached by the adapter. |
| Command | Exact current immutable command and canonical payload, no transmitted local epochs or caller identity. Revalidate selected content; genuine matching transaction Authority plus ordinary ALLOW and one-shot current request admission. |
| Redeem | Dedicated transient invite proof holder, pending reference and expiry only; no membership fabricated. |
| Receipt | Exact original canonical binding including selected bytes, fresh current album/revision and provider receipt; independent recovery admission, never fresh ALLOW. Rebind only same stable principal after a fresh account/list/read; if unavailable, refresh only. |
| Signout | Local account and projections cleared first, isolated teardown token/reference; only matching signedOut acknowledgement reports remote success. |

A session token or invite proof is a non-data identity holder with a nonsecret string representation. Invite delivery is a current local callback, never an external send. The request transport is injected; main code has no service origin or network implementation.

Status handling: 200 requires endpoint-specific validated shape; 401 clears the current account only on an admitted authentication failure; 403 maps command denial, snapshot revocation or item/list unavailability; 409 maps conflict and invalidates stale projections; other status codes and malformed or wrong-identity responses map error; transport failures map offline. No status manufactures transaction authority. Current failures are captured before invalidation; superseded callbacks cannot alter a newer account/read. Diagnostics retain nonsecret protocol/error context; adversarial credential echo, wrong identity and all status/endpoint combinations are covered by authored tests; named execution evidence and independent review remain required.

## Selected content and proof

The ContentResolver-backed reader uses selected opaque references mapped to content URIs. Actual resolver open/read enforces effective access, rather than requiring a temporary grant flag for app-owned content. Submit reads all selected references and records MIME/digest; transfer reopens and checks the same whole selection before request construction. An unreadable, revoked or changed item refuses the entire selection. The synthetic provider's existing per-item capacity applies; no local original is modified.

Robolectric fixture tests use a synthetic ContentProvider that throws on revoked access; this is not proof of physical-device URI grant revocation. #1307 owns that journey.

Run the existing hosted Gradle testDebugUnitTest lane. RealProviderAdapterTest launches the merged Python provider with python3 -B through app/src/test/resources/shared_albums/harness.py, uses private stdin/stdout fixture control, IPv4 loopback, independent clients and a disposable database. Restart keeps that database; child/server/database are closed on exit. No fallback or Assume skip is intended. Named real tests cover lifecycle, partial listing, per-open revocation, receipt across restart, stale credential/account callbacks and offline recovery; the 77-case injected endpoint failure matrix; actual revoked invite and member leave followed by denied restart receipt; stale revision and changed receipt binding; whole-selection transfer refusal before any command send and late same-scope read failure after a fresh projection; malformed credential echoes and wrong-identity 401; and an isolated signout acknowledgement after a new account connects. Other JVM tests cover strict JSON, typed response/headers, canonical requests and terminal admission.

**Evidence status:** exact head 54e5ef47e60200653e9a4349a5256c63d504a334 passed the [Android JVM/build job](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47480981062/job/145551593948) and [tenant check](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47480981066). Success XML is not uploaded by the existing workflow; the accessible job log shows testDebugUnitTest and BUILD SUCCESSFUL but not the required named provider and resolver cases. New credential/identity/signout tests are authored, not yet executed on the new candidate. Strategy must arrange exact-head named XML or raw test-report evidence through an existing authorized path before review; no workflow edit is part of this unit. No actual device, personal media, live endpoint, production deployment or Samsung parity is claimed. Revert the isolated adapter/tests/harness/document and additive SharedContract changes to undo.
