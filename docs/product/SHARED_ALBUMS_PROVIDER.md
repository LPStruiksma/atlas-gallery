# SHARED-C — synthetic durable collaboration service

Unit [#1332](https://github.com/LPStruiksma/atlas-gallery/issues/1332), contract [SHARED-A](SHARED_ALBUMS_CONTRACT.md), discovery [#1294](https://github.com/LPStruiksma/atlas-gallery/issues/1294). This is a runnable Python stdlib/SQLite service for disposable synthetic loopback proof, **not** a deployment, production identity, Android network integration, shipped feature or claim of Samsung parity.

## Reproduce

From repository root, with Python 3 (stdlib sqlite3, no dependencies):
    python3 -B tools/shared_albums_provider/test_provider.py

The existing tenant static CI executes:
    node --test test/additive-regressions/shared-albums-provider.mjs

The suite generates runtime-only credentials and fixture bytes, binds port 0 on IPv4 loopback, uses a disposable database, injects the clock, runs real HTTP client calls, deterministic concurrency barriers, restart and failure injection. It prints Python/SQLite versions, suite elapsed seconds and full unittest failures. No external traffic or actual photos. Target under 60 s; the Node subprocess has a 120 s failsafe within the existing five-minute static job. Exact-head CI is the evidence, not this document. To undo, revert the isolated tool directory, additive test and document; no Android or existing data changes.

For local synthetic harnesses import Provider(path, clock=...) and serve(provider) from the tool directory. The caller owns serve_forever/shutdown/server_close and disposable DB lifetime. Provider.credential(id) creates or rotates a synthetic principal, Provider.revoke(id) revokes it; neither is an HTTP endpoint. Never pass real accounts or real media. No bind or port override, no default credentials, no persistent bearer strings. Schema v1 is initialized transactionally and rejects unknown versions. SQLite transaction rollback, foreign keys, secure_delete and unique operation identities preserve state; delete the disposable DB after the proof. secure_delete is not forensic or backup erasure.

## HTTP v1

All endpoints require one Authorization: Bearer <runtime token> header. No credentials in paths, queries, command payload, diagnostics or SQLite (only SHA-256 verifiers of cryptographically random high-entropy credentials). The fixture credential issuer is separate from authentication and from command/role policy. Authentication and authorization run inside the same SQLite transaction as the action. Rotation, revoke and signout invalidate old verifiers and advance durable generation; a new credential for the same stable principal must reauthorize. Tokens and invitation proof are distinct.

JSON POST requires one Content-Length, application/json, no transfer encoding or duplicate fields, bounded body. JSON response is UTF-8, no-store, connection close. Each authenticated response carries principal object (binary media carries X-Atlas-Provider, X-Atlas-Principal and X-Atlas-Generation instead). HTTP 200 success; 401 missing/stale authentication, 403 current denial, 409 binding or revision conflict, 400 malformed/unsupported, 404 unknown route, 413 capacity, 503 storage failure. Failure has status and diagnostic (reason, httpStatus, raw trace for unexpected SQLite/I/O/parsing failure). Generated failure records also go to stderr, not raw request bodies/headers or arbitrary URLs. Base HTTP parser failures retain their specific reason and nonsensitive framing detail; explicit bearer values and known synthetic credentials (matched by stored verifier) are omitted from both response and stderr. If verifier lookup fails, possible credential-shaped values are omitted and the exact lookup failure is recorded. A transport refusal/timeout is client OFFLINE or UNAVAILABLE; it never becomes a fake success. No retry grant from HTTP caching.

| Endpoint | Request | Successful response (in addition to principal) |
| --- | --- | --- |
| GET /v1/albums | none | albums array of current member-only album, title, revision, role |
| GET /v1/albums/{id}/{incarnation} | optional limit=N for a bounded prefix | snapshot, role summary authority; omitted limit is complete refresh |
| GET /v1/albums/{id}/{incarnation}/media/{item} | none | authorized binary bytes with verified MIME; no signed/public URL |
| POST /v1/command | command below | outcome and transaction-bound authority; bearer only for first successful INVITE |
| POST /v1/redeem | bearer string in JSON only | invite {reference,state,expiry}, no bearer, no membership |
| POST /v1/receipt | command (exact original canonical binding), revision (fresh result album revision) | receipt=true, currentRevision, original nonsecret outcome; **no** fresh command authority |
| POST /v1/signout | empty object | signedOut=true; old generation returned for this authenticated operation, next request denied |

Command example (all IDs are opaque nonsecret references, illustrative only):

    {
      "kind": "CONTRIBUTE",
      "album": {"provider":"atlas-local","id":"opaque","incarnation":"opaque"},
      "operation":"unique-key",
      "expectedRevision":"opaque-revision",
      "payload":{"selected":["local-reference"]},
      "uploads":[{"ref":"local-reference","mime":"image/png","data":"<base64 bytes>"}]
    }

For CREATE and ACCEPT, album and expectedRevision are null. CREATE payload title; INVITE payload target (client-generated unique opaque nonsecret invite reference), inviteRole CONTRIBUTOR or VIEWER; REVOKE_INVITE and ACCEPT target invite reference; REMOVE_OWN_ITEM/REMOVE_OTHER_ITEM target item ID; REMOVE_MEMBER target member ID; LEAVE/CLOSE empty payload. REMOVE_OWNER is always denied. Other payload fields default to null or empty selected list. The contribution adapter must supply exactly the selected readable references and bytes, and must independently revalidate actual Android URI/grant readability at submit and transfer. Service cannot infer Android readability from a local reference; it verifies each submitted byte payload and refuses partial selections. No server-side fetch or file path is accepted.

## SHARED-A field mapping

All identifiers are provider scoped; provider is the fixed synthetic atlas-local. Album IDs/incarnations and item IDs are secure random nonsecret references. Recreate produces a new album ID and incarnation; a closed scope never authorizes. Revision is random and opaque, changes with each committed mutation, not ordered. All members currently have item entitlement under this role model; removing membership invalidates every subsequent access. There is no global index or unentitled count.

| Kotlin type/field | HTTP source and authority |
| --- | --- |
| Principal.provider/id/generation | principal on each authenticated response or binary headers; authenticated stable identity and service-issued durable generation, never caller assertions |
| AlbumId.provider/id/incarnation | album object from list/snapshot/outcome; exact current incarnation in scoped requests |
| Member.id/role | snapshot.members, complete current roster including caller; OWNER/CONTRIBUTOR/VIEWER; NONMEMBER only when authoritative absence applies in command policy |
| SharedItem.id/contributor/entitled/contributionTime | snapshot.items, DB item ID/contributor, true only after current membership, provider milliseconds since epoch (injected clock in suite) |
| Still.width/height/orientation/poster | verified geometry only; null if not established; no invented poster; see validation below |
| Snapshot.principal/album/revision | snapshot fields, bound to authenticated read |
| Snapshot.members/completeMembers | full current roster, true; no partial roster in this slice |
| Snapshot.items/completeItems/providerTotal | entitled-only prefix or full list, false/null if truncated; complete count equals entitled distinct items; no count inferred while partial |
| Snapshot.title | stored title, null when absent |
| Authority.principal/album/revision/role/otherOwner/providerAllows | command success authority is pre-mutation transaction evidence bound to current principal, scope and revision; provider scope revision/album null, role NONMEMBER (no selected album), otherOwner null; owner count from membership; providerAllows=true only on committed valid command |
| Authority.inviteValid/targetContributor/targetRole/authorizedPayload | true only on accepted current proof; exact actual contributor/role where applicable else null; canonical selected/target/inviteRole/title binding |
| Command.principal/album/kind/operation/expectedRevision/payload | principal is established by transport, not transmitted as assertion; command uses the exact scope/key/kind/revision and normalized payload; local sessionEpoch/epoch remain client-side |
| CommandOutcome.command/status/revision/diagnostic | original current local command, outcome.status/revision (null for close), HTTP status mapping above, diagnostics verbatim except actual credential/private values; failure envelope is not a committed outcome |
| InviteState / expiry | provider PENDING/ACCEPTED/REVOKED, computed EXPIRED at provider clock; successful redemption returns pending reference and expiry; unknown/unavailable denied, no recipient leakage |

Snapshot role summary is NOT a command authority. Successful command authority is an assertion about the atomic pre-mutation check, not a reusable grant. The Android session serializes account switch/signout, read tokens, album incarnation and provider-wide invite epoch independently; invalidate pending callbacks on known revocation, provider failure, scope replacement and account changes. Never equate service generation or revision with local epochs. A receipt is not a newly authorized command for SharedSession; refresh authoritative state and admit only still-current original callbacks. Reconnect/explicit refresh is the sync mechanism, no pretend background synchronization.

## Transactions, retries, invitations and access

BEGIN IMMEDIATE serializes reads and writes across independent connections. An operation identity is (fixed provider, stable principal, provider scope or exact album/incarnation, kind, key). The canonical normalized command including expected revision and selected bytes is hashed and bound on first authenticated well-formed submission; changed payload conflicts, including after mutable denial. Savepoint rolls back denied action but retains reservation. DB failure rolls back the transaction (including any new reservation); retry only after fresh authorization. A committed scoped command always advances revision or deletes scope; old-revision retry conflicts, not another mutation. CREATE duplicate requires receipt recovery; ACCEPT duplicate is denied by consumed invite/current membership. Fresh-current receipt checks principal, original binding, current exact album and revision, role, applicable original target facts and extant contributed item entitlement; it discloses no outcome to a removed/downgraded actor or closed scope. Receipt sends original request again (including selected bytes for binding) but does not store or mutate them; optimize transport only with a future equivalent authenticated binding design. Invite receipt never returns raw bearer. Lost invite creation delivery: authorized revoke/reissue with new operation key. Lost acceptance/command response: current-authorized receipt or fresh read, never duplicate mutation. LEAVE/CLOSE may lose the authority needed for a receipt; fresh list is authoritative.

The sole owner creates contributor/viewer links; no ownership transfer in SHARED-A. First authenticated eligible nonmember presenting the bearer binds pending invite to stable principal and generation. This does **not** identify the intended human. Owner must deliver to intended recipient; revoke/reissue after misdelivery. Redeem is repeatable by same principal with the bearer until expiry/revocation/acceptance; it does not extend expiry or consume. Rotation requires bearer reproof, old credentials fail. ACCEPT with nonsecret reference alone fails unless current proof exists, and commits membership plus consumption atomically. Revoke/expiry/rollback races never grant membership. No external message is sent. No additional owner can be enrolled via this API; role policy permits existing owner to leave only if another owner authoritatively remains.

Media read authenticates, checks album incarnation/membership and item membership in the transaction, then returns bounded buffered bytes after commit. If removal/revoke wins first, read is denied; if read wins first, already authorized in-flight bytes may finish. Later requests always reauthorize. Removing member is not a promise to erase their copies or contributions; owner may remove other items. CLOSE deletes shared media/members/invites transactionally, never local originals; old receipt records remain inaccessible, not an erasure promise for backups or recipients.

## Media and resources

Only synthetic test media. Bounded base64 body 16 MiB, individual decoded media 8 MiB, aggregate fixture media 256 MiB, dimensions up to 16384 per axis and 80 million pixels. Bounds protect this buffered test process from memory/disk/geometry exhaustion, not a product quota. Eight concurrent buffered requests; excess connections refused as unavailable, five-second socket/SQLite busy timeout. No filesystem writes to caller paths, traversal, redirects or URL fetching. Partial body never enters mutation. Ordinary HTTP access logging is suppressed; parser, dispatch and provider failure diagnostics preserve the original reason and trace in both the error envelope (when a response exists) and stderr. Request-line/header timeouts retain the base handler's error and available request context in stderr even when the socket closes without a response. Explicit credential fields and matching generated credential substrings are omitted, including within longer identifiers; unrelated diagnostic text is retained. If the verifier lookup fails, possible credential values are omitted and the original lookup failure is recorded alongside the error. A multi-file contribution validates all before any insert; metadata and binary bytes are one transaction. Explicit limits on reference length (128 ASCII URL-safe chars) and title (1024 chars) protect bounded protocol parsing. Production requires storage/metadata and operation-ledger quota/retention, request rates, backpressure and streaming; this is not internet-abuse hardening.

* PNG: signature, bounded IHDR geometry and fields, chunk framing and CRC, nonempty IDAT and exact IEND; eXIf presence means no claimed orientation. Without orientation metadata, PNG native raster geometry is unrotated. Not a pixel decoder.
* JPEG: SOI, bounded marker lengths/SOF geometry, scan framing, EOI with no trailing bytes; TIFF IFD orientation 1/3/6/8 mapped to 0/180/90/270, conflicting/unknown/mirrored orientation gives no Still. No image decoder.
* MP4: bounded ISO-BMFF boxes including extended lengths, ftyp, video track handler/sample-description hierarchy, nonempty mdat. No claimed rotation/geometry or poster, no codec/sample decode. A later poster must be a separately structurally verified image tied to the same item and entitlement; this implementation returns no poster. No arbitrary trailing junk outside valid boxes; no general polyglot/malware detection claimed.

Unsupported formats are explicit error, not a statement that the final product is restricted to these formats. Tests use structurally generated JPEG and video fixtures, valid minimal PNG, malformed/truncated/trailing/mismatched and oversized fixtures. Structural verification does not guarantee decodability, content safety, or actual codec validity.

## Production path (no provisioning)

Recommend owner-hosted custom adapter first, on an existing owner-controlled computer **if available**, for synthetic loopback evaluation with no new account or spend. Current service must not be exposed outside loopback. Nextcloud's [OCS shares](https://docs.nextcloud.com/server/stable/developer_manual/client_apis/OCS/ocs-share-api.html) and [WebDAV](https://docs.nextcloud.com/server/stable/developer_manual/client_apis/WebDAV/basic.html) may serve as storage but equivalence to transactional policy, invitation proof, incarnation and per-open authorization is unproven. Managed storage similarly requires custom authorization/transactions and avoids neither egress nor deletion caveats. No evidence of an existing host, managed account, approved region or ceiling; no deployment choice or cost commitment is made.

Capacity/cost estimate inputs for a later owner-approved selection (illustrative, not market prices):
- N active albums × average items × average bytes = live storage; e.g. 20 × 500 × 5 MiB = about 49 GiB.
- Backup with two full copies: about 98 GiB additional, total about 147 GiB before database/index overhead and retention growth.
- Egress: two full recipient downloads of that illustrative set ≈ 98 GiB, plus refresh/poster traffic; ingress ≈ 49 GiB.
- Itemized monthly cost = host/compute + live storage × storage rate + retained backup bytes × backup rate + egress × transfer rate + domain/TLS/operations if applicable; owner-hosted electricity = watts × 24 × days / 1000 × local tariff, plus disks/network/backups and maintenance. Existing owner resources might avoid new account fees but are not zero total cost. No tariff/account assumptions or raised ceiling.

Before deployment: production identity enrollment/recovery/revocation, TLS and authenticated service origin, durable storage/backup restore and deletion retention, abuse/rate controls, disk/operation ledger quota and streaming, availability/observability, consent, data residency/region, actual itemized cost and approved authority. Do not copy real data to GitHub or off device. Strategy must package protected Android manifest/network-fence authority separately; exact service origin allow-list, no arbitrary URLs, no public object URLs, TLS/auth integration, explicit synthetic-only network proof, correct credential storage/account switching and callback fencing, selection grants, no global indexing. Android consumer #1307 still needs independent preflight and rendered exact-head proof; #1294 owns coordination. No Android files, workflows, permissions or production identities changed.
