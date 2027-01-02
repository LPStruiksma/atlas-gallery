package nl.atlas.gallery.featuresharedalbums

// These are opaque, non-secret references, never account credentials, URI grants or links.
data class Principal(val provider: String, val id: String, val generation: Long)
data class AlbumId(val provider: String, val id: String, val incarnation: String) {
    internal fun valid() = provider.isNotBlank() && id.isNotBlank() && incarnation.isNotBlank()
}
data class ItemId(val album: AlbumId, val id: String)
enum class Role { OWNER, CONTRIBUTOR, VIEWER, NONMEMBER, UNKNOWN }
data class Member(val id: String, val role: Role)
enum class InviteState {
    PENDING, ACCEPTED, EXPIRED, REVOKED, UNKNOWN;
    // A display hint only. The provider alone validates acceptance and replay.
    fun visible(deviceTime: Long, providerExpiry: Long?) =
        this == PENDING && (providerExpiry == null || deviceTime < providerExpiry)
}
data class Still(val width: Int, val height: Int, val orientation: Int, val poster: Boolean) {
    internal fun valid() = width > 0 && height > 0 && orientation in setOf(0, 90, 180, 270)
    internal fun aspect() = if (orientation == 90 || orientation == 270)
        height.toDouble() / width else width.toDouble() / height
}
data class SharedItem(val id: String, val contributor: String, val entitled: Boolean?,
                      val contributionTime: Long?, val still: Still?)
data class Snapshot(val principal: Principal, val album: AlbumId, val revision: String, val members: List<Member>, val completeMembers: Boolean,
                    val items: List<SharedItem>, val completeItems: Boolean, val providerTotal: Int? = null, val title: String? = null)
enum class Availability { LOADING, EMPTY, READY, ERROR, OFFLINE, REVOKED, UNAVAILABLE }
data class StillReference(val item: ItemId, val width: Int, val height: Int, val orientation: Int,
                          val aspect: Double, val poster: Boolean)
data class Projection(val availability: Availability, val items: List<ItemId> = emptyList(),
                      val count: Int? = null, val latestContribution: Long? = null,
                      val provisional: Boolean = false, val stills: List<StillReference> = emptyList(),
                      val title: String? = null)
data class ReadKey internal constructor(val principal: Principal, val album: AlbumId, val epoch: Long, val token: Long)

enum class Kind { CREATE, ACCEPT, INVITE, REVOKE_INVITE, CONTRIBUTE, REMOVE_OWN_ITEM,
    REMOVE_OTHER_ITEM, REMOVE_MEMBER, REMOVE_OWNER, LEAVE, CLOSE }

fun roleAllows(role: Role, kind: Kind, otherOwner: Boolean? = null): Boolean = when (kind) {
    Kind.CREATE -> role != Role.UNKNOWN
    Kind.ACCEPT -> role == Role.NONMEMBER
    Kind.INVITE, Kind.REVOKE_INVITE, Kind.REMOVE_OTHER_ITEM, Kind.REMOVE_MEMBER, Kind.CLOSE -> role == Role.OWNER
    Kind.CONTRIBUTE, Kind.REMOVE_OWN_ITEM -> role == Role.OWNER || role == Role.CONTRIBUTOR
    Kind.REMOVE_OWNER -> false
    Kind.LEAVE -> role == Role.CONTRIBUTOR || role == Role.VIEWER || (role == Role.OWNER && otherOwner == true)
}

// Payload contains only opaque non-secret references. No local original is modified.
data class Payload(val selected: List<String> = emptyList(), val target: String? = null,
                   val inviteRole: Role? = null, val title: String? = null)
data class Command internal constructor(val principal: Principal, val album: AlbumId?, val epoch: Long,
                                        val sessionEpoch: Long, val kind: Kind, val operation: String,
                                        val expectedRevision: String?, val payload: Payload)
data class Authority(val principal: Principal, val album: AlbumId?, val revision: String?, val role: Role,
                     val otherOwner: Boolean?, val providerAllows: Boolean,
                     val inviteValid: Boolean = false, val targetContributor: String? = null,
                     val targetRole: Role? = null, val authorizedPayload: Payload)
enum class Decision { ALLOW, DENY, CONFLICT }
enum class CommandStatus { SUCCEEDED, DENIED, CONFLICT, ERROR, OFFLINE }
data class CommandOutcome(val command: Command, val status: CommandStatus, val revision: String?,
                          val diagnostic: Diagnostic? = null)

// Reference identity distinguishes successive submissions of an identical command.
// This is only a local admission handle, never remote authority.
class TerminalRequest internal constructor(internal val command: Command)

// Adapter supplies the exact sensitive values identified at its trust boundary, including
// credentials/private data embedded in raw error text. Keep every other field verbatim.
class Diagnostic private constructor(val entries: List<Pair<String, String>>) {
    // List retains every field even when two sensitive field names redact identically.
    companion object {
        fun from(raw: Map<String, String>, sensitiveValues: Set<String>): Diagnostic {
            val values = sensitiveValues.filter { it.isNotEmpty() }.sortedByDescending { it.length }
            val pattern = values.takeIf { it.isNotEmpty() }?.joinToString("|") { Regex.escape(it) }?.let(::Regex)
            fun redact(value: String) = pattern?.replace(value) { "[omitted]" } ?: value
            return Diagnostic(raw.entries.map { redact(it.key) to redact(it.value) })
        }
    }
    override fun toString() = entries.toString()
}

/**
 * Pure, serialized-caller admission state, not a provider or durable cache.
 * A future adapter must invoke account/authorization invalidation before publishing
 * callbacks, authenticate every snapshot, and apply authorize at the actual service
 * boundary atomically with the mutation. ALLOW is never a successful remote write.
 */
class SharedSession {
    private var principal: Principal? = null
    private var sequence = 0L
    private var sessionEpoch = 0L
    private var inviteEpoch = 0L
    private data class Scope(var epoch: Long, var pending: ReadKey? = null,
                             var projection: Projection = Projection(Availability.UNAVAILABLE),
                             var revision: String? = null, var role: Role? = null)
    private val scopes = mutableMapOf<AlbumId, Scope>()
    private data class Operation(val provider: String, val principal: String, val album: AlbumId?,
                                 val kind: Kind, val key: String)
    private data class Binding(val command: Command, var allowed: Boolean = false, val manifest: String? = null)
    private val operations = mutableMapOf<Operation, Binding>()
    private var terminalPending: TerminalRequest? = null

    fun switchAccount(value: Principal?) {
        // Even a sign-out followed by the same provider generation cannot revive old callbacks.
        sessionEpoch = ++sequence
        inviteEpoch = ++sequence
        principal = value?.takeIf { it.provider.isNotBlank() && it.id.isNotBlank() }
        scopes.clear()
        terminalPending = null
        // Keep only non-secret operation identities for the lifetime of this coordinator.
    }

    fun beginRead(album: AlbumId): ReadKey? {
        val actor = principal ?: return null
        if (!album.valid() || album.provider != actor.provider) return null
        val superseded = scopes.keys.filter { it.provider == album.provider && it.id == album.id && it != album }
        if (superseded.isNotEmpty()) invalidateInvites()
        superseded.forEach { scopes.remove(it) }
        val scope = scopes.getOrPut(album) { Scope(++sequence) }
        val key = ReadKey(actor, album, scope.epoch, ++sequence)
        scope.pending = key
        scope.revision = null
        scope.projection = Projection(Availability.LOADING)
        return key
    }

    fun invalidate(album: AlbumId, state: Availability = Availability.REVOKED) {
        require(state in setOf(Availability.REVOKED, Availability.ERROR, Availability.OFFLINE, Availability.UNAVAILABLE))
        scopes[album] = Scope(++sequence, projection = Projection(state))
        if (principal?.provider == album.provider) invalidateInvites()
    }

    // Before membership, accept carries no album identity. Conservatively invalidate
    // all pending accept commands for this provider on a scoped authorization change.
    // The adapter also invokes this on invite-only revocation (no album known yet).
    fun invalidateInvites() {
        inviteEpoch = ++sequence
    }

    fun projection(album: AlbumId): Projection = scopes[album]?.projection ?: Projection(Availability.UNAVAILABLE)

    fun fail(key: ReadKey, state: Availability): Boolean {
        require(state in setOf(Availability.REVOKED, Availability.ERROR, Availability.OFFLINE, Availability.UNAVAILABLE))
        if (principal != key.principal || scopes[key.album]?.pending != key) return false
        invalidate(key.album, state)
        return true
    }

    fun publish(key: ReadKey, snapshot: Snapshot): Boolean {
        val scope = scopes[key.album] ?: return false
        if (principal != key.principal || scope.pending != key || scope.epoch != key.epoch) return false
        scope.pending = null
        if (snapshot.principal != key.principal || snapshot.album != key.album) {
            invalidate(key.album)
            return false
        }
        val conflicting = snapshot.members.groupBy { it.id }.values.any { rows -> rows.map { it.role }.distinct().size > 1 }
        val role = snapshot.members.firstOrNull { it.id == key.principal.id }?.role
        if (snapshot.revision.isBlank() || conflicting || role !in setOf(Role.OWNER, Role.CONTRIBUTOR, Role.VIEWER)) {
            invalidate(key.album)
            return false
        }
        // Conflicting duplicate observations cannot create an entitlement. Exclude the
        // entire ambiguous item, even if a duplicate row claims it is readable.
        val entitled = snapshot.items.groupBy { it.id }.values.mapNotNull { rows ->
            rows.distinct().singleOrNull()?.takeIf { it.id.isNotBlank() && it.entitled == true }
        }
        val ordered = entitled.sortedWith(compareByDescending<SharedItem> { it.contributionTime != null }
            .thenByDescending { it.contributionTime }.thenBy { it.id })
        val refs = ordered.mapNotNull { item ->
            val still = item.still?.takeIf { it.valid() } ?: return@mapNotNull null
            if (item.contributionTime == null) return@mapNotNull null
            StillReference(ItemId(key.album, item.id), still.width, still.height, still.orientation, still.aspect(), still.poster)
        }.take(4)
        val ambiguous = snapshot.items.groupBy { it.id }.values.any { it.distinct().size > 1 || it.first().entitled == null || (it.first().id.isBlank() && it.first().entitled == true) }
        val complete = snapshot.completeItems && !ambiguous
        scope.revision = snapshot.revision
        scope.role = role
        scope.projection = Projection(
            availability = if (entitled.isEmpty() && complete) Availability.EMPTY else Availability.READY,
            items = ordered.map { ItemId(key.album, it.id) },
            count = if (complete) entitled.size else null,
            latestContribution = entitled.mapNotNull { it.contributionTime }.maxOrNull(),
            provisional = !complete || entitled.any { it.contributionTime == null }, stills = refs, title = snapshot.title)
        return true
    }

    private fun operation(command: Command) =
        Operation(command.principal.provider, command.principal.id, command.album, command.kind, command.operation)

    fun command(album: AlbumId?, kind: Kind, operation: String, expectedRevision: String?, payload: Payload): Command? {
        val actor = principal ?: return null
        if (operation.isBlank()) return null
        val providerScope = kind == Kind.CREATE || kind == Kind.ACCEPT
        if (providerScope != (album == null)) return null
        if (album != null && (!album.valid() || album.provider != actor.provider)) return null
        val epoch = when (kind) {
            Kind.CREATE -> sessionEpoch
            Kind.ACCEPT -> inviteEpoch
            else -> scopes[album ?: return null]?.epoch ?: return null
        }
        return Command(actor, album, epoch, sessionEpoch, kind, operation, expectedRevision,
            payload.copy(selected = java.util.Collections.unmodifiableList(payload.selected.toList())))
    }

    private fun current(command: Command): Boolean {
        if (principal != command.principal || sessionEpoch != command.sessionEpoch) return false
        if ((command.kind == Kind.CREATE || command.kind == Kind.ACCEPT) != (command.album == null)) return false
        val epoch = when (command.kind) {
            Kind.CREATE -> sessionEpoch
            Kind.ACCEPT -> inviteEpoch
            else -> command.album?.let { scopes[it]?.epoch }
        }
        return command.epoch == epoch
    }

    internal fun contributionRevision(album: AlbumId): String? =
        scopes[album]?.takeIf { it.role == Role.OWNER || it.role == Role.CONTRIBUTOR }?.revision

    // Only explicit recovery may replace the epochs of an existing contribution.
    // The adapter supplies the canonical manifest, never media or a credential.
    internal fun rebindContribution(original: Command, manifest: String): Command? {
        val album = original.album ?: return null
        val actor = principal ?: return null
        if (original.kind != Kind.CONTRIBUTE || actor.provider != original.principal.provider ||
            actor.id != original.principal.id || contributionRevision(album) == null) return null
        val key = operation(original)
        val prior = operations[key]
        val rebound = command(album, original.kind, original.operation, original.expectedRevision, original.payload)
            ?: return null
        // A fresh adapter can also import the original in-memory preparation.
        // An existing reservation can never be replaced by a different binding.
        if (prior != null) {
            if (prior.manifest != manifest || prior.command.copy(principal = actor, epoch = rebound.epoch,
                    sessionEpoch = rebound.sessionEpoch) != rebound) return null
            if (terminalPending?.command == prior.command) terminalPending = null
        }
        operations[key] = Binding(rebound, manifest = manifest)
        return rebound
    }

    // Reserve the immutable binding before a transport submission. Reuse of an
    // operation identity with a different payload or epoch cannot acquire a request.
    // A later reservation supersedes the earlier callback even for an exact retry.
    fun reserveTerminal(command: Command, manifest: String? = null): TerminalRequest? {
        if (!current(command) || command.operation.isBlank()) return null
        val binding = operations.getOrPut(operation(command)) {
            Binding(command.copy(payload = command.payload.copy(selected = command.payload.selected.toList())), manifest = manifest)
        }
        if (binding.command != command || binding.manifest != manifest) return null
        binding.allowed = false
        return TerminalRequest(binding.command).also { terminalPending = it }
    }

    internal fun pending(request: TerminalRequest) = terminalPending === request && current(request.command)

    // Terminal failures can be reported without pretending that the provider
    // granted authority. Consume the request once, before any caller invalidation.
    // Success and recovered receipts are deliberately not admitted by this method.
    fun admitTerminal(request: TerminalRequest, outcome: CommandOutcome): Boolean {
        if (terminalPending !== request || !current(request.command) ||
            request.command != outcome.command || outcome.status == CommandStatus.SUCCEEDED) return false
        terminalPending = null
        return true
    }

    // A normal success must pass both the current request and existing ALLOW fence.
    fun admitAuthorized(request: TerminalRequest, outcome: CommandOutcome): Boolean {
        if (terminalPending !== request || request.command != outcome.command ||
            outcome.status != CommandStatus.SUCCEEDED || !admitOutcome(outcome)) return false
        terminalPending = null
        return true
    }

    // The adapter must first validate the actual provider receipt against the exact
    // canonical original command. This checks local currency only, never ALLOW.
    fun admitRecovered(request: TerminalRequest, outcome: CommandOutcome,
                       album: AlbumId, currentRevision: String): Boolean {
        if (terminalPending !== request || !current(request.command) ||
            request.command != outcome.command || outcome.status != CommandStatus.SUCCEEDED ||
            (request.command.album != null && request.command.album != album) ||
            album.provider != request.command.principal.provider ||
            currentRevision.isBlank()) return false
        val scope = scopes[album] ?: return false
        if (scope.pending != null || scope.revision != currentRevision ||
            scope.projection.availability !in setOf(Availability.READY, Availability.EMPTY)) return false
        terminalPending = null
        return true
    }

    // Authority is a fresh service-side assertion, never derived from the displayed row.
    // Recheck even on idempotent retry; provider remains responsible for durable dedup.
    fun authorize(command: Command, authority: Authority, readable: Map<String, Boolean?> = emptyMap()): Decision {
        if (!current(command) || authority.principal != command.principal || authority.album != command.album ||
            command.operation.isBlank()) return Decision.DENY
        // Bind the first current, authenticated submission even if mutable checks
        // deny it. A reserved identity alone never admits a provider outcome.
        val operation = operation(command)
        val binding = operations.getOrPut(operation) {
            Binding(command.copy(payload = command.payload.copy(selected = command.payload.selected.toList())))
        }
        if (binding.command != command) return Decision.CONFLICT
        if (!authority.providerAllows || !roleAllows(authority.role, command.kind, authority.otherOwner) ||
            authority.authorizedPayload != command.payload) return Decision.DENY
        if (command.album != null && (command.expectedRevision.isNullOrBlank() ||
                    command.expectedRevision != authority.revision)) return Decision.CONFLICT
        val payload = command.payload
        val valid = when (command.kind) {
            Kind.CREATE -> true
            Kind.ACCEPT -> authority.inviteValid && !payload.target.isNullOrBlank()
            Kind.INVITE -> payload.inviteRole in setOf(Role.CONTRIBUTOR, Role.VIEWER) && !payload.target.isNullOrBlank()
            Kind.REVOKE_INVITE -> !payload.target.isNullOrBlank()
            Kind.CONTRIBUTE -> payload.selected.isNotEmpty() && payload.selected.distinct().size == payload.selected.size &&
                payload.selected.all { it.isNotBlank() && readable[it] == true }
            Kind.REMOVE_OWN_ITEM -> !payload.target.isNullOrBlank() && authority.targetContributor == command.principal.id
            Kind.REMOVE_OTHER_ITEM -> !payload.target.isNullOrBlank() && authority.targetContributor != null &&
                authority.targetContributor != command.principal.id
            Kind.REMOVE_MEMBER -> !payload.target.isNullOrBlank() && payload.target != command.principal.id &&
                authority.targetRole in setOf(Role.CONTRIBUTOR, Role.VIEWER)
            Kind.REMOVE_OWNER -> false
            Kind.LEAVE, Kind.CLOSE -> true
        }
        if (!valid) return Decision.DENY
        binding.allowed = true
        return Decision.ALLOW
    }

    fun admitOutcome(command: Command): Boolean =
        current(command) && operations[operation(command)]?.let { it.allowed && it.command == command } == true

    fun admitOutcome(outcome: CommandOutcome): Boolean = admitOutcome(outcome.command)
}
