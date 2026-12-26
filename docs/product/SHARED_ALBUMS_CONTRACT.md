# SHARED-A — provider-neutral shared albums contract

Issue [#1305](https://github.com/LPStruiksma/atlas-gallery/issues/1305), discovery [#1294](https://github.com/LPStruiksma/atlas-gallery/issues/1294), later consumer [#1307](https://github.com/LPStruiksma/atlas-gallery/issues/1307). Contract only: no shipped service, provider, UI, account, upload, download, cache, notification or index. Samsung's documented persistent album/invite/contribution features are the parity target; the role policy below is an ATLAS proposal, not observed Samsung behavior. [Samsung shared album guide](https://www.samsung.com/ae/support/mobile-devices/samsung-gallery-creating-a-shared-album/).

## Boundaries and invariants

* All identifiers are opaque non-secret references, scoped by provider and album incarnation; no path, title, thumbnail or bare local URI proves identity or access. The caller supplies authoritative account generation, and serializes the coordinator's transitions and callbacks. Switch/sign-out clears projection; scope invalidation clears rows and outstanding reads. A new read replaces the previous request token, including on equal revision; revision is an opaque conflict precondition, not an ordering clock. A new incarnation may have a lower revision. Never start a read for an old incarnation without fresh authoritative identity resolution; if the provider cannot distinguish incarnations, require fresh reauthorization or decline the snapshot.
* Snapshot input must be authenticated and freshly authorized by a future adapter. Conflicting membership rows or unknown/revoked current membership invalidate the album. Only explicitly entitled items appear in any projected row/detail/viewer list. Duplicate contradictory item rows are excluded. An authoritative complete listing can yield a distinct entitled count; partial/ambiguous listing yields unknown count, never the unfiltered provider total. Date and recent stills use observed entitled contribution time, with deterministic ID tie-break, provisional while partial. Missing geometry/time gives no invented still. Orientation determines effective aspect; authorized video posters are identified separately. Four stills maximum. No global Photos/People/search indexing.
* Offline/error/revoked states clear all projected media. No stale cache authorization; no promise of erasing copies already downloaded by recipients. A later adapter must reauthorize at actual media open, not use a previous projection as a grant.
* Commands bind actor, session epoch, album/incarnation (provider scope for create/accept), operation key, kind and payload. The operation key is scoped to provider, principal, album and kind. The first current, authenticated submission reserves its identity and payload even when mutable policy/readability checks deny it; a different payload conflicts. A reservation alone cannot admit an outcome: an ALLOW must have occurred. Old generation/scope results and retries are denied. Fresh provider role/target authorization and expected revision are checked on every execution and retry. Before membership, ACCEPT uses a separate provider-wide invite epoch because the opaque invite reference need not identify the album. Album invalidation or known incarnation replacement conservatively invalidates all pending accepts for the current provider; invite-only revocation must also call invalidateInvites() before callbacks. A fresh authorized action uses a new operation key. CREATE and unrelated album commands retain their existing scope. The in-process ledger is not durable remote idempotency; the actual service must bind target identity and payload atomically to the authorization and implement durable dedup. ALLOW is a policy decision, not a successful upload. Only an authoritative provider outcome can report success; local originals are never changed.
* Invite acceptance/expiry/revocation/replay is provider-authoritative. The device clock may hide a pending invitation early, never authorize one. Invite link/token/auth material is a bearer credential; only non-secret invite references enter these types. The future adapter must classify sensitive values before constructing diagnostics; replace only actual sensitive values with an omission marker, retain all other raw fields and text, including unfamiliar fields. Never log a raw invite URL or auth material. No real private records in GitHub.
* Contribution uses selected opaque local references only. Revalidate each selected item immediately at submit and again at actual open/transfer; identical Android grant flags do not prove readability. Unknown or unreadable item denies the whole selection. No substitutes, no local mutation.

### Contribution recovery

An offline result clears the visible scope. After authenticated listing and a fresh snapshot with contribution rights, explicit recovery may replace the local epochs and credential generation of the original operation. The stable principal, album and incarnation, operation key, original expected revision, payload and exact ordered manifest must match. Ordinary old-epoch submissions and callbacks remain invalid. Each terminal reservation starts without ALLOW and can be consumed only once.

Re-reserving discovers missing ranges, closed staging or a commit. Uncommitted work requires continued readability of the entire selection. The provider checks generation and membership on each step. A stale finalize or a change of credential generation can require takeover under a new key at a fresh revision. A committed receipt uses the original manifest and a fresh current revision, confers no command authority and requires no new media transfer.

## Proposed role policy

All operations require current authenticated principal and provider authorization; membership operations require a fresh album revision. Nonmember is an authoritative role, not missing data. Accept is only for a provider-validated pending invite for an album not already joined; invited role is determined by the provider.

| Command | Owner | Contributor | Viewer | Nonmember |
| --- | --- | --- | --- | --- |
| Create | yes | yes | yes | yes |
| Accept | no | no | no | yes |
| Invite contributor/viewer or revoke invite | yes | no | no | no |
| Contribute | yes | yes | no | no |
| Remove own item | yes | yes | no | no |
| Remove another item | yes | no | no | no |
| Remove another non-owner member | yes | no | no | no |
| Remove owner | no | no | no | no |
| Leave | only if another owner authoritatively remains | yes | yes | no |
| Close/delete shared album | yes | no | no | no |

Provider may narrow but never widen this policy. Conflicting roles, missing ownership count, unknown targets and unknown grant deny relevant actions. Close affects shared provider content/membership only; transfer of ownership is not in this slice.

## Provider evaluation (desk research, no live service)

| Candidate | Published evidence | Unknowns before adoption |
| --- | --- | --- |
| Owner-hosted Nextcloud | [OCS Share API](https://docs.nextcloud.com/server/stable/developer_manual/client_apis/OCS/ocs-share-api.html) documents user/group/link shares and permissions; [WebDAV](https://docs.nextcloud.com/server/stable/developer_manual/client_apis/WebDAV/basic.html) documents authenticated file operations. | Album membership semantics beyond folder sharing, contributor-owned removal, provider incarnation/revision, single-use invitations, atomic idempotency, exact revocation, per-instance quotas and retention/backups. Owner bears hosting, TLS, updates, storage and abuse response. No assumption existing instance. |
| Managed service (e.g. Supabase) | [Storage access control](https://supabase.com/docs/guides/storage/security/access-control) documents RLS on object operations; [signed URLs](https://supabase.com/docs/guides/storage/security/signing-keys) are time-limited bearer access. | Custom album schema, membership transaction and idempotency, identity lifecycle, quotas, storage/egress costs, deletion/backup retention and region; signed URLs can outlive membership and caches can retain data. Service keys bypass RLS; never ship one. [Cache caveat](https://supabase.com/kb/troubleshooting/storage-private-bucket-files-still-accessible-after-remove-access-or-logout). |
| Android direct export | Existing ViewerShareHandoff and MainActivity ACTION_SEND / ACTION_SEND_MULTIPLE provide selected temporary read grants. | No shared persistent membership, remote revocation, sync, invite lifecycle or contribution management. Useful separate feature, not parity. |

No supported public Samsung collaboration API was established in this investigation. Do not build against undocumented private endpoints. Recommend Strategy first evaluate an owner-controlled synthetic-only service contract (Nextcloud if its published API can implement the full policy; otherwise compare a custom managed backend), not pick or provision one yet. For each candidate require demonstrated authenticated two-account role matrix, invite expiry/replay/revocation and account switch, atomic revision/idempotency, object upload/download size and MIME limits, rate/abuse controls, deletion and backup/recipient-copy limitations, bounded offline behavior or explicit deny, region/consent, and itemized storage/egress/hosting cost with an approved ceiling. No real media until explicit authority.

Future implementation requires separate Strategy units and owner authorization for new account/credentials, off-device personal media, external service and spend; any network scope change needs manifest/build/authority and network-fence review. No such changes here. UI #1307 needs independent design preflight and hosted emulator evidence against the chosen real provider contract. This slice is not parity delivered.

## Proof

Synthetic JVM tests exercise request/identity/revision admission, entitlement/geometry, role matrix, invite clock, readability, retries and diagnostic preservation. Hosted exact-head JVM and Android builds are required; no local test result is asserted. No manifest, network fence, host or existing album code changes. Revert the isolated new package, tests and this document to undo.
