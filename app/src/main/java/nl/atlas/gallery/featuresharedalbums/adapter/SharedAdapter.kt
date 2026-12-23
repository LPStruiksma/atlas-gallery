package nl.atlas.gallery.featuresharedalbums.adapter

import nl.atlas.gallery.featuresharedalbums.*

internal sealed interface AdapterResult<out T> {
    data class Value<T>(val value: T) : AdapterResult<T>
    data class Failed(val status: CommandStatus, val availability: Availability,
                      val diagnostic: Diagnostic) : AdapterResult<Nothing>
    data object Superseded : AdapterResult<Nothing>
}

internal data class CommittedCommand(val outcome: CommandOutcome, val album: AlbumId,
                                     val items: List<String>, val recovered: Boolean)
internal data class PreparedCommand(val command: Command, val selection: SelectedContent.Binding?)

// Transport runs outside the serialized admission lock. Nothing in this module
// creates a transport, holds a provider origin, or stores authorized media.
internal class SharedAdapter(private val transport: ProviderTransport,
                             private val selected: SelectedContent? = null) {
    private val lock = Any()
    private val session = SharedSession()
    private var credential: SessionToken? = null
    private var actor: Principal? = null
    private var accountEpoch = 0L
    private var serial = 0L
    private var inviteEpoch = 0L
    private val slots = mutableMapOf<String, Long>()
    private val scopes = mutableSetOf<AlbumId>()
    private val scopeEpochs = mutableMapOf<AlbumId, Long>()
    private val readEpochs = mutableMapOf<AlbumId, Long>()
    private var albums: List<AlbumRow> = emptyList()

    private class Ticket(val account: Long, val token: SessionToken, val principal: Principal?,
                         val slot: String, val serial: Long, val album: AlbumId?,
                         val scopeEpoch: Long?, val inviteEpoch: Long?, val readEpoch: Long?)

    private fun reset(token: SessionToken?) {
        accountEpoch++
        inviteEpoch++
        slots.clear()
        scopes.clear()
        scopeEpochs.clear()
        readEpochs.clear()
        albums = emptyList()
        actor = null
        credential = token
        session.switchAccount(null)
    }
    fun connect(token: SessionToken) = synchronized(lock) { reset(token) }
    fun principal(): Principal? = synchronized(lock) { actor }
    fun listing(): List<AlbumRow> = synchronized(lock) { albums.toList() }
    fun projection(album: AlbumId): Projection = synchronized(lock) { session.projection(album) }

    private fun ticket(slot: String, album: AlbumId? = null, invite: Boolean = false,
                       bindRead: Boolean = false): Ticket? {
        val token = credential ?: return null
        val next = ++serial
        slots[slot] = next
        return Ticket(accountEpoch, token, actor, slot, next, album,
            album?.let { scopeEpochs[it] ?: 0L }, inviteEpoch.takeIf { invite },
            if (bindRead && album != null) readEpochs[album] ?: 0L else null)
    }
    private fun current(t: Ticket): Boolean = accountEpoch == t.account &&
        credential === t.token && actor == t.principal && slots[t.slot] == t.serial &&
        (t.album == null || (scopeEpochs[t.album] ?: 0L) == t.scopeEpoch) &&
        (t.inviteEpoch == null || t.inviteEpoch == inviteEpoch) &&
        (t.readEpoch == null || t.readEpoch == (t.album?.let { readEpochs[it] } ?: 0L))
    private fun invalidate(album: AlbumId, availability: Availability) {
        scopeEpochs[album] = ++serial
        readEpochs[album] = ++serial
        session.invalidate(album, availability)
        inviteEpoch++
    }
    private fun invalidateAll(availability: Availability) {
        scopes.toList().forEach { invalidate(it, availability) }
        slots.clear()
        scopes.clear()
        albums = emptyList()
        session.invalidateInvites()
        inviteEpoch++
    }

    private fun diagnostic(reason: String): Diagnostic =
        Diagnostic.from(mapOf("reason" to reason), emptySet())
    private fun localFailure(reason: String, status: CommandStatus = CommandStatus.ERROR) =
        AdapterResult.Failed(status, Availability.UNAVAILABLE, diagnostic(reason))

    private fun diagnostic(request: ProviderRequest, response: ProviderResponse?, error: Throwable?): Diagnostic {
        val raw = linkedMapOf<String, String>()
        val sensitive = request.sensitive.toMutableSet()
        sensitive += request.token.value
        if (response != null) {
            raw["httpStatus"] = response.status.toString()
            // A media body is never a diagnostic. Only JSON/error text is kept,
            // with explicit secret fields and known submitted secrets omitted.
            val mime = response.headers.filter { it.first.equals("Content-Type", true) }
            response.headers.forEachIndexed { i, (key, value) ->
                if (key.equals("Authorization", true) || key.equals("Set-Cookie", true) ||
                    key.equals("Cookie", true)) sensitive += value
                raw["header[$i]:$key"] = value
            }
            if (!request.path.contains("/media/") || response.status != 200 || mime.any { it.second == "application/json" }) {
                val body = response.bytes.toString(Charsets.UTF_8)
                // Secret fields may be echoed even in an invalid envelope.
                Regex(""""(?:bearer|token|authorization|data)"\s*:\s*"([^"\\]*(?:\\.[^"\\]*)*)"""",
                    RegexOption.IGNORE_CASE).findAll(body).forEach { match ->
                    val encoded = match.groupValues[1]
                    sensitive += encoded
                    try {
                        val decoded = StrictJson.decode(("\"" + encoded + "\"").toByteArray()) as? JsonValue.Str
                        decoded?.value?.let { sensitive += it }
                    } catch (_: JsonDecodeException) {
                        // The raw parser failure below retains the malformed framing.
                    }
                }
                raw["body"] = body
            } else raw["bodyLength"] = response.bytes.size.toString()
        }
        if (error != null) {
            raw["reason"] = error.message ?: error.javaClass.name
            raw["trace"] = error.stackTraceToString()
        }
        return Diagnostic.from(raw, sensitive)
    }
    private class Exchange(val response: ProviderResponse?, val error: Exception?)
    private fun exchange(request: ProviderRequest): Exchange = try {
        Exchange(transport.execute(request), null)
    } catch (error: Exception) {
        Exchange(null, error)
    }

    private fun failure(t: Ticket, request: ProviderRequest, exchange: Exchange,
                        decodeError: Exception? = null, snapshot: Boolean = false,
                        command: PreparedCommand? = null, terminal: TerminalRequest? = null): AdapterResult<Nothing> {
        val response = exchange.response
        var error = decodeError ?: exchange.error
        val status = if (response == null) CommandStatus.OFFLINE else if (error != null) CommandStatus.ERROR
        else try {
            ProviderWire.failure(response, t.principal)
        } catch (invalid: JsonDecodeException) {
            error = invalid
            CommandStatus.ERROR
        }
        val state = when {
            status == CommandStatus.OFFLINE -> Availability.OFFLINE
            response?.status == 401 && status == CommandStatus.DENIED -> Availability.UNAVAILABLE
            response?.status == 403 && status == CommandStatus.DENIED ->
                if (snapshot) Availability.REVOKED else Availability.UNAVAILABLE
            else -> Availability.ERROR
        }
        val record = diagnostic(request, response, error)
        // Capture the current terminal result before atomic invalidation.
        if (command != null && terminal != null &&
            !session.admitTerminal(terminal, CommandOutcome(command.command, status, null, record)))
            return AdapterResult.Superseded
        if (response?.status == 401 && status == CommandStatus.DENIED) {
            reset(null)
        } else if (t.album != null && status != CommandStatus.OFFLINE) {
            invalidate(t.album, state)
        } else {
            invalidateAll(state)
        }
        return AdapterResult.Failed(status, state, record)
    }

    fun list(): AdapterResult<AlbumListing> {
        val t = synchronized(lock) { ticket("list") } ?: return localFailure("No current credential", CommandStatus.DENIED)
        val req = ProviderRequests.list(t.token)
        val x = exchange(req)
        return synchronized(lock) {
            if (!current(t)) return@synchronized AdapterResult.Superseded
            if (x.response?.status != 200) return@synchronized failure(t, req, x)
            val value = try { ProviderWire.list(x.response, t.principal) }
                catch (e: JsonDecodeException) { return@synchronized failure(t, req, x, e) }
            if (actor == null) {
                actor = value.principal
                session.switchAccount(value.principal)
            }
            val present = value.albums.map { it.album }.toSet()
            scopes.filter { it !in present }.forEach { invalidate(it, Availability.REVOKED) }
            val previous = albums.associateBy { it.album }
            value.albums.filter { row -> previous[row.album]?.let { it.revision != row.revision || it.role != row.role } == true }
                .forEach { invalidate(it.album, Availability.UNAVAILABLE) }
            scopes.retainAll(present)
            scopes.addAll(present)
            albums = value.albums.toList()
            AdapterResult.Value(value)
        }
    }

    fun snapshot(album: AlbumId, limit: Int? = null): AdapterResult<Snapshot> {
        val (t, read, req) = synchronized(lock) {
            if (actor == null || album !in scopes) return localFailure("Scope not in current authenticated listing", CommandStatus.DENIED)
            val token = ticket("read:$album", album) ?: return localFailure("No current credential")
            val request = try { ProviderRequests.snapshot(token.token, album, limit) }
                catch (e: IllegalArgumentException) { return localFailure(e.message ?: "Invalid scope") }
            val key = session.beginRead(album) ?: return localFailure("Cannot bind read")
            readEpochs[album] = ++serial
            Triple(token, key, request)
        }
        val x = exchange(req)
        return synchronized(lock) {
            if (!current(t)) return@synchronized AdapterResult.Superseded
            if (x.response?.status != 200) return@synchronized failure(t, req, x, snapshot = true)
            val value = try { ProviderWire.snapshot(x.response, t.principal!!, album) }
                catch (e: JsonDecodeException) { return@synchronized failure(t, req, x, e, snapshot = true) }
            if (!session.publish(read, value)) {
                return@synchronized failure(t, req, x, JsonDecodeException("Snapshot admission rejected"), snapshot = true)
            }
            AdapterResult.Value(value)
        }
    }

    fun openMedia(item: ItemId): AdapterResult<MediaBytes> {
        val (t, req) = synchronized(lock) {
            if (actor == null || item.album !in scopes ||
                item !in session.projection(item.album).items)
                return localFailure("Media not in current entitled projection", CommandStatus.DENIED)
            val token = ticket("media:$item", item.album, bindRead = true) ?: return localFailure("No current credential")
            val request = try { ProviderRequests.media(token.token, item) }
                catch (e: IllegalArgumentException) { return localFailure(e.message ?: "Invalid item") }
            token to request
        }
        val x = exchange(req)
        return synchronized(lock) {
            if (!current(t) || item !in session.projection(item.album).items)
                return@synchronized AdapterResult.Superseded
            if (x.response?.status != 200) return@synchronized failure(t, req, x)
            val value = try { ProviderWire.media(x.response, t.principal!!) }
                catch (e: JsonDecodeException) { return@synchronized failure(t, req, x, e) }
            AdapterResult.Value(value)
        }
    }

    fun prepare(album: AlbumId?, kind: Kind, operation: String, revision: String?,
                payload: Payload): AdapterResult<PreparedCommand> {
        val cmd = synchronized(lock) {
            if (album != null && album !in scopes)
                return localFailure("Scope not in current listing", CommandStatus.DENIED)
            session.command(album, kind, operation, revision, payload)
        } ?: return localFailure("Cannot bind command", CommandStatus.DENIED)
        val binding = if (kind == Kind.CONTRIBUTE) {
            val reader = selected ?: return localFailure("Selected-content reader unavailable", CommandStatus.DENIED)
            try { reader.submit(cmd.payload.selected) }
            catch (e: SelectionFailure) { return AdapterResult.Failed(CommandStatus.DENIED, Availability.UNAVAILABLE, e.diagnostic) }
        } else null
        return AdapterResult.Value(PreparedCommand(cmd, binding))
    }

    private fun uploads(prepared: PreparedCommand): List<SelectedBytes> =
        if (prepared.command.kind == Kind.CONTRIBUTE) {
            val reader = selected ?: throw IllegalArgumentException("Selected-content reader unavailable")
            val binding = prepared.selection ?: throw IllegalArgumentException("Missing selected-content binding")
            reader.transfer(binding)
        } else emptyList()

    fun execute(prepared: PreparedCommand, inviteHandoff: ((InviteBearer) -> Unit)? = null): AdapterResult<CommittedCommand> =
        submit(prepared, null, null, inviteHandoff)

    // Rebuild the original nonsecret command under a new current session after a
    // fresh list/snapshot. The provider verifies exact original bytes and binding.
    // Caller must supply original selected binding in memory; never recover from
    // persisted media or bearer values.
    fun rebind(original: PreparedCommand): AdapterResult<PreparedCommand> = synchronized(lock) {
        val old = original.command
        val now = actor
        if (now == null || now.provider != old.principal.provider || now.id != old.principal.id)
            return@synchronized localFailure("Original principal does not match current account", CommandStatus.DENIED)
        val cmd = session.command(old.album, old.kind, old.operation, old.expectedRevision, old.payload)
            ?: return@synchronized localFailure("Refresh original scope before recovery")
        AdapterResult.Value(PreparedCommand(cmd, original.selection))
    }

    fun recover(prepared: PreparedCommand, currentAlbum: AlbumId, currentRevision: String): AdapterResult<CommittedCommand> =
        submit(prepared, currentAlbum, currentRevision, null)

    private fun submit(prepared: PreparedCommand, receiptAlbum: AlbumId?, receiptRevision: String?,
                       handoff: ((InviteBearer) -> Unit)?): AdapterResult<CommittedCommand> {
        val cmd = prepared.command
        val (t, terminal) = synchronized(lock) {
            if (cmd.principal != actor || (receiptAlbum != null && receiptAlbum !in scopes))
                return localFailure("Command account or recovery scope unavailable", CommandStatus.DENIED)
            val token = ticket("command", receiptAlbum ?: cmd.album, cmd.kind == Kind.ACCEPT,
                bindRead = receiptAlbum != null)
                ?: return localFailure("No current credential")
            val reserved = session.reserveTerminal(cmd)
                ?: return localFailure("Command binding unavailable or conflicts", CommandStatus.CONFLICT)
            token to reserved
        }
        val req = try {
            val bytes = uploads(prepared)
            if (receiptAlbum == null) ProviderRequests.command(t.token, cmd, bytes)
            else ProviderRequests.receipt(t.token, cmd, requireNotNull(receiptRevision), bytes)
        } catch (e: Exception) {
            val diag = if (e is SelectionFailure) e.diagnostic else Diagnostic.from(mapOf(
                "reason" to (e.message ?: e.javaClass.name), "trace" to e.stackTraceToString()), setOf(t.token.value))
            return synchronized(lock) {
                if (!current(t) || !session.admitTerminal(terminal, CommandOutcome(cmd, CommandStatus.DENIED, null, diag)))
                    AdapterResult.Superseded
                else AdapterResult.Failed(CommandStatus.DENIED, Availability.UNAVAILABLE, diag)
            }
        }
        // Recheck immediately before handing bytes to transport.
        synchronized(lock) { if (!current(t)) return AdapterResult.Superseded }
        val x = exchange(req)
        return synchronized(lock) {
            if (!current(t)) return@synchronized AdapterResult.Superseded
            if (x.response?.status != 200)
                return@synchronized failure(t, req, x, command = prepared, terminal = terminal)
            val wire: WireOutcome
            try {
                if (receiptAlbum != null) {
                    val receipt = ProviderWire.receipt(x.response, cmd, receiptAlbum, requireNotNull(receiptRevision))
                    wire = receipt.outcome
                    val outcome = CommandOutcome(cmd, CommandStatus.SUCCEEDED, wire.revision)
                    if (!session.admitRecovered(terminal, outcome, receiptAlbum, receipt.currentRevision))
                        throw JsonDecodeException("Current receipt admission rejected")
                } else {
                    val result = ProviderWire.command(x.response, cmd)
                    wire = result.outcome
                    val readable = cmd.payload.selected.associateWith { true }
                    if (session.authorize(cmd, result.authority, readable) != Decision.ALLOW ||
                        !session.admitAuthorized(terminal, CommandOutcome(cmd, CommandStatus.SUCCEEDED, wire.revision)))
                        throw JsonDecodeException("Current transaction authority admission rejected")
                }
            } catch (e: JsonDecodeException) {
                return@synchronized failure(t, req, x, e, command = prepared, terminal = terminal)
            }
            if (receiptAlbum == null) {
                scopes.add(wire.album)
                invalidate(wire.album, Availability.UNAVAILABLE)
                if (cmd.kind in setOf(Kind.CLOSE, Kind.LEAVE)) {
                    scopes.remove(wire.album)
                    albums = albums.filter { it.album != wire.album }
                }
                // Invitation proof is passed only directly to an active local
                // callback; not retained in outcomes or adapter state.
                if (wire.bearer != null && handoff != null) {
                    try {
                        handoff(wire.bearer)
                        if (accountEpoch != t.account || credential !== t.token || actor != t.principal)
                            return@synchronized AdapterResult.Superseded
                    }
                    catch (e: Exception) {
                        val d = Diagnostic.from(mapOf("reason" to (e.message ?: e.javaClass.name),
                            "trace" to e.stackTraceToString()), setOf(t.token.value, wire.bearer.value))
                        return@synchronized AdapterResult.Failed(CommandStatus.ERROR, Availability.UNAVAILABLE, d)
                    }
                }
            }
            AdapterResult.Value(CommittedCommand(CommandOutcome(cmd, CommandStatus.SUCCEEDED, wire.revision),
                wire.album, wire.items, receiptAlbum != null))
        }
    }

    fun redeem(bearer: InviteBearer): AdapterResult<PendingInvite> {
        val t = synchronized(lock) {
            if (actor == null) return localFailure("Establish authenticated account first", CommandStatus.DENIED)
            ticket("redeem", invite = true)
        } ?: return localFailure("No current credential")
        val req = ProviderRequests.redeem(t.token, bearer)
        val x = exchange(req)
        return synchronized(lock) {
            if (!current(t)) return@synchronized AdapterResult.Superseded
            if (x.response?.status != 200) return@synchronized failure(t, req, x)
            val invite = try { ProviderWire.redeem(x.response, t.principal!!) }
                catch (e: JsonDecodeException) { return@synchronized failure(t, req, x, e) }
            AdapterResult.Value(invite)
        }
    }

    fun signout(): AdapterResult<Boolean> {
        val pair = synchronized(lock) {
            val token = credential
            val who = actor
            reset(null)
            if (token == null || who == null) return localFailure("No established remote account", CommandStatus.DENIED)
            who to ProviderRequests.signout(token)
        }
        val (who, request) = pair
        val x = exchange(request)
        // Isolated teardown reply cannot clear or alter a subsequent account.
        if (x.response?.status == 200) {
            try { return AdapterResult.Value(ProviderWire.signout(x.response, who)) }
            catch (e: JsonDecodeException) {
                return AdapterResult.Failed(CommandStatus.ERROR, Availability.UNAVAILABLE, diagnostic(request, x.response, e))
            }
        }
        var error = x.error
        val status = if (x.response == null) CommandStatus.OFFLINE else try {
            ProviderWire.failure(x.response, who)
        } catch (e: JsonDecodeException) {
            error = e
            CommandStatus.ERROR
        }
        return AdapterResult.Failed(status, if (status == CommandStatus.OFFLINE) Availability.OFFLINE else Availability.UNAVAILABLE,
            diagnostic(request, x.response, error))
    }
}
