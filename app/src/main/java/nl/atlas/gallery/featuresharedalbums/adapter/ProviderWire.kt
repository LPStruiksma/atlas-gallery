package nl.atlas.gallery.featuresharedalbums.adapter

import nl.atlas.gallery.featuresharedalbums.*

internal class ProviderResponse(val status: Int, val headers: List<Pair<String, String>>, val bytes: ByteArray) {
    override fun toString() = "ProviderResponse(status=$status)"
}

internal class SessionToken internal constructor(internal val value: String) {
    override fun toString() = "SessionToken"
}
internal class InviteBearer internal constructor(internal val value: String) {
    override fun toString() = "InviteBearer"
}

internal data class AlbumRow(val album: AlbumId, val title: String?, val revision: String, val role: Role)
internal data class AlbumListing(val principal: Principal, val albums: List<AlbumRow>)
internal class MediaBytes(val mime: String, val bytes: ByteArray)
internal data class PendingInvite(val reference: String, val state: InviteState, val expiry: Long)
internal class WireOutcome(val album: AlbumId, val revision: String?, val items: List<String>,
                           val reference: String?, val state: InviteState?, val expiry: Long?,
                           val bearer: InviteBearer?)
internal class WireCommand(val outcome: WireOutcome, val authority: Authority)
internal class WireReceipt(val outcome: WireOutcome, val currentRevision: String)

internal object ProviderWire {
    private fun invalid(reason: String): Nothing = throw JsonDecodeException(reason)
    private fun JsonValue.obj(): JsonValue.Obj = this as? JsonValue.Obj ?: invalid("Expected object")
    private fun JsonValue.Obj.field(key: String): JsonValue =
        fields[key] ?: invalid("Missing required field: $key")
    private fun JsonValue.str(): String = (this as? JsonValue.Str)?.value ?: invalid("Expected string")
    private fun JsonValue.ref(): String = str().takeIf { it.isNotBlank() } ?: invalid("Empty reference")
    private fun JsonValue.long(): Long =
        (this as? JsonValue.Num)?.lexeme?.toLongOrNull() ?: invalid("Expected integral number")
    private fun JsonValue.int(): Int = long().let {
        if (it !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) invalid("Integer out of range")
        it.toInt()
    }
    private fun JsonValue.bool(): Boolean = (this as? JsonValue.Bool)?.value ?: invalid("Expected boolean")
    private fun JsonValue.arr(): List<JsonValue> = (this as? JsonValue.Arr)?.values ?: invalid("Expected array")
    private inline fun <T> JsonValue.nullable(convert: (JsonValue) -> T): T? =
        if (this === JsonValue.Null) null else convert(this)
    private inline fun <reified E : Enum<E>> JsonValue.enum(): E =
        enumValues<E>().firstOrNull { it.name == str() } ?: invalid("Unknown enum value")
    private fun JsonValue.principal(): Principal = obj().let {
        val provider = it.field("provider").ref()
        val generation = it.field("generation").long()
        if (provider != "atlas-local" || generation <= 0) invalid("Invalid provider principal")
        Principal(provider, it.field("id").ref(), generation)
    }
    private fun JsonValue.album(): AlbumId = obj().let {
        val provider = it.field("provider").ref()
        val id = it.field("id").ref()
        val incarnation = it.field("incarnation").ref()
        if (provider != "atlas-local" || !id.matches(Regex("[0-9a-f]{32}")) ||
            !incarnation.matches(Regex("[0-9a-f]{32}"))) invalid("Invalid album scope")
        AlbumId(provider, id, incarnation)
    }
    private fun memberRole(role: Role): Role {
        if (role !in setOf(Role.OWNER, Role.CONTRIBUTOR, Role.VIEWER)) invalid("Invalid member role")
        return role
    }
    private fun ProviderResponse.header(name: String, required: Boolean = true): String? {
        val matches = headers.filter { it.first.equals(name, ignoreCase = true) }
        if (matches.size > 1 || (required && matches.size != 1)) invalid("Missing or duplicate header: $name")
        return matches.singleOrNull()?.second
    }
    private fun ProviderResponse.headerPrincipal(required: Boolean): Principal? {
        val provider = header("X-Atlas-Provider", required)
        val id = header("X-Atlas-Principal", required)
        val rawGeneration = header("X-Atlas-Generation", required)
        if (provider == null && id == null && rawGeneration == null) return null
        val generation = rawGeneration?.toLongOrNull()
        if (provider != "atlas-local" || id.isNullOrBlank() || generation == null || generation <= 0)
            invalid("Invalid principal headers")
        return Principal("atlas-local", id, generation)
    }
    private fun ProviderResponse.json(): JsonValue.Obj {
        if (header("Content-Type") != "application/json") invalid("Expected JSON content type")
        return StrictJson.decode(bytes).obj()
    }
    private fun authenticated(response: ProviderResponse, expected: Principal?): Pair<JsonValue.Obj, Principal> {
        if (response.status != 200) invalid("Expected successful HTTP response")
        val obj = response.json()
        val actor = obj.field("principal").principal()
        if (response.headerPrincipal(true) != actor || (expected != null && actor != expected))
            invalid("Authenticated response identity mismatch")
        return obj to actor
    }

    fun list(response: ProviderResponse, expected: Principal?): AlbumListing {
        val (obj, actor) = authenticated(response, expected)
        val rows = obj.field("albums").arr().map { row ->
            row.obj().let { AlbumRow(it.field("album").album(), it.field("title").nullable { v -> v.str() },
                it.field("revision").ref(), memberRole(it.field("role").enum<Role>())) }
        }
        if (rows.map { it.album.id }.distinct().size != rows.size) invalid("Duplicate album identity")
        return AlbumListing(actor, rows)
    }

    fun snapshot(response: ProviderResponse, expected: Principal, scope: AlbumId): Snapshot {
        val (obj, actor) = authenticated(response, expected)
        val row = obj.field("snapshot").obj()
        if (row.field("principal").principal() != actor || row.field("album").album() != scope)
            invalid("Snapshot identity mismatch")
        val members = row.field("members").arr().map { value -> value.obj().let {
            Member(it.field("id").ref(), memberRole(it.field("role").enum<Role>()))
        } }
        val items = row.field("items").arr().map { value -> value.obj().let {
            val still = it.field("still").nullable { v -> v.obj().let { s ->
                Still(s.field("width").int(), s.field("height").int(), s.field("orientation").int(),
                    s.field("poster").bool()).also { geometry ->
                    if (!geometry.valid()) invalid("Invalid still geometry")
                }
            } }
            SharedItem(it.field("id").ref(), it.field("contributor").ref(), it.field("entitled").nullable { v -> v.bool() },
                it.field("contributionTime").nullable { v -> v.long() }, still)
        } }
        val complete = row.field("completeItems").bool()
        val total = row.field("providerTotal").nullable { it.int() }
        if ((!complete && total != null) || (complete && total != items.filter { it.entitled == true }.map { it.id }.distinct().size))
            invalid("Invalid entitled total")
        val summary = obj.field("authority").obj()
        val role = memberRole(summary.field("role").enum<Role>())
        if (!summary.field("providerAllows").bool() ||
            members.filter { it.id == actor.id }.map { it.role }.distinct() != listOf(role) ||
            summary.field("otherOwner").bool() != members.any { it.id != actor.id && it.role == Role.OWNER })
            invalid("Snapshot membership summary mismatch")
        return Snapshot(actor, scope, row.field("revision").ref(), members, row.field("completeMembers").bool(),
            items, complete, total, row.field("title").nullable { it.str() })
    }

    fun media(response: ProviderResponse, expected: Principal): MediaBytes {
        if (response.status != 200 || response.headerPrincipal(true) != expected)
            invalid("Media response identity or status mismatch")
        val mime = response.header("Content-Type") ?: invalid("Missing media type")
        if (mime !in setOf("image/png", "image/jpeg", "video/mp4") || response.bytes.isEmpty())
            invalid("Invalid media type or empty media body")
        return MediaBytes(mime, response.bytes.copyOf())
    }

    fun failure(response: ProviderResponse, expected: Principal?): CommandStatus {
        if (response.status == 200) invalid("Success is not a failure envelope")
        val obj = response.json()
        val actor = obj.fields["principal"]?.principal()
        if (actor != response.headerPrincipal(false) || (actor != null && actor != expected) ||
            (actor == null && response.status in setOf(403, 409)))
            invalid("Failure response identity mismatch")
        val status = when (response.status) {
            401, 403 -> CommandStatus.DENIED
            409 -> CommandStatus.CONFLICT
            else -> CommandStatus.ERROR
        }
        if (obj.field("status").enum<CommandStatus>() != status ||
            obj.field("diagnostic").obj().field("httpStatus").int() != response.status)
            invalid("Failure envelope status mismatch")
        return status
    }

    private fun JsonValue.payload(): Payload = obj().let {
        Payload(it.field("selected").arr().map { v -> v.ref() }, it.field("target").nullable { v -> v.ref() },
            it.field("inviteRole").nullable { v -> v.enum<Role>() }, it.field("title").nullable { v -> v.str() })
    }
    private fun JsonValue.outcome(command: Command, receipt: Boolean): WireOutcome = obj().let {
        if (it.field("status").enum<CommandStatus>() != CommandStatus.SUCCEEDED)
            invalid("Expected committed outcome")
        val scope = it.field("album").album()
        val revision = it.field("revision").nullable { v -> v.ref() }
        if ((command.album != null && scope != command.album) || (revision == null) != (command.kind == Kind.CLOSE))
            invalid("Outcome scope or revision mismatch")
        val items = it.fields["items"]?.arr()?.map { v -> v.ref() } ?: emptyList()
        if (command.kind == Kind.CONTRIBUTE && (items.size != command.payload.selected.size || items.distinct().size != items.size))
            invalid("Contribution outcome mismatch")
        val reference = it.fields["reference"]?.ref()
        val state = it.fields["state"]?.enum<InviteState>()
        val expiry = it.fields["expiry"]?.long()
        val bearer = it.fields["bearer"]?.ref()?.let(::InviteBearer)
        if (receipt && bearer != null) invalid("Receipt unexpectedly contains invite proof")
        if (command.kind == Kind.INVITE && (reference != command.payload.target || state != InviteState.PENDING ||
            expiry == null || (!receipt && bearer == null))) invalid("Invite outcome mismatch")
        if (command.kind != Kind.INVITE && bearer != null) invalid("Unexpected invite proof")
        if (command.kind == Kind.REVOKE_INVITE && (reference != command.payload.target || state != InviteState.REVOKED))
            invalid("Revocation outcome mismatch")
        WireOutcome(scope, revision, items, reference, state, expiry, bearer)
    }
    fun command(response: ProviderResponse, command: Command): WireCommand {
        val (obj, actor) = authenticated(response, command.principal)
        val a = obj.field("authority").obj()
        val authority = Authority(a.field("principal").principal(), a.field("album").nullable { it.album() },
            a.field("revision").nullable { it.ref() }, a.field("role").enum<Role>(),
            a.field("otherOwner").nullable { it.bool() }, a.field("providerAllows").bool(),
            a.field("inviteValid").bool(), a.field("targetContributor").nullable { it.ref() },
            a.field("targetRole").nullable { it.enum<Role>() }, a.field("authorizedPayload").payload())
        if (authority.principal != actor || authority.album != command.album ||
            authority.revision != command.expectedRevision || authority.authorizedPayload != command.payload ||
            !authority.providerAllows) invalid("Command authority binding mismatch")
        return WireCommand(obj.field("outcome").outcome(command, false), authority)
    }
    fun receipt(response: ProviderResponse, command: Command, scope: AlbumId, revision: String): WireReceipt {
        val (obj, _) = authenticated(response, command.principal)
        val outcome = obj.field("outcome").outcome(command, true)
        if (!obj.field("receipt").bool() || obj.field("currentRevision").ref() != revision ||
            outcome.album != scope || obj.fields.containsKey("authority"))
            invalid("Receipt binding mismatch")
        return WireReceipt(outcome, revision)
    }
    fun redeem(response: ProviderResponse, expected: Principal): PendingInvite {
        val (obj, _) = authenticated(response, expected)
        return obj.field("invite").obj().let {
            val state = it.field("state").enum<InviteState>()
            if (state != InviteState.PENDING) invalid("Redeem requires pending invitation")
            PendingInvite(it.field("reference").ref(), state, it.field("expiry").long())
        }
    }
    fun signout(response: ProviderResponse, expected: Principal): Boolean {
        val (obj, _) = authenticated(response, expected)
        if (!obj.field("signedOut").bool()) invalid("Signout not acknowledged")
        return true
    }
}
