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
internal data class PreparedCommand(val command: Command, val selection: SelectedContent.Binding?,
                                    private val submitted: Command = command,
                                    private val submittedSelection: SelectedContent.Binding? = selection) {
    fun matchesSubmission() = command == submitted && selection === submittedSelection
}

internal class TransferStopped(val result: AdapterResult<Nothing>) : RuntimeException()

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

    private fun diagnostic(request: ProviderRequest, response: ProviderResponse?, error: Throwable?,
                           mediaOffset: Long? = null): Diagnostic {
        val raw = linkedMapOf<String, String>()
        raw["step"] = request.path.substringBefore('?')
        request.chunk?.let {
            raw["item"] = it.item.toString()
            raw["offset"] = it.offset.toString()
        }
        request.range?.let { raw["range"] = it.header }
        mediaOffset?.let { raw["offset"] = it.toString() }
        val sensitive = request.sensitive.toMutableSet()
        sensitive += request.token.value
        if (response != null) {
            raw["httpStatus"] = response.status.toString()
            // Only a body that can be media is left out; every other answer keeps its text,
            // also a gateway's HTML page, with secret fields and submitted secrets omitted.
            val types = response.headers.filter { it.first.equals("Content-Type", true) }
                .map { it.second.trim().lowercase(java.util.Locale.ROOT) }
            response.headers.forEachIndexed { i, (key, value) ->
                if (key.equals("Authorization", true) || key.equals("Set-Cookie", true) ||
                    key.equals("Cookie", true)) sensitive += value
                raw["header[$i]:$key"] = value
            }
            val mediaRequest = request.path.contains("/media/")
            val mayBeMedia = (mediaRequest && response.status in setOf(200, 206)) || types.any {
                it.startsWith("image/") || it.startsWith("video/") || it.startsWith("application/octet-stream")
            }
            if (!mayBeMedia) {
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
                        command: PreparedCommand? = null, terminal: TerminalRequest? = null,
                        mediaOffset: Long? = null): AdapterResult<Nothing> {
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
        val record = diagnostic(request, response, error, mediaOffset)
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
        synchronized(lock) { if (!current(t)) return AdapterResult.Superseded }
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
        synchronized(lock) { if (!current(t)) return AdapterResult.Superseded }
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

    // The consumer borrows this buffer only until it returns. A short or failed
    // stream never yields a successful terminal result, even after partial delivery.
    fun openMedia(item: ItemId, range: MediaRange? = null,
                  consume: (ByteArray, Int) -> Unit = { _, _ -> }): AdapterResult<MediaRead> {
        val (t, req) = synchronized(lock) {
            if (actor == null || item.album !in scopes ||
                item !in session.projection(item.album).items)
                return localFailure("Media not in current entitled projection", CommandStatus.DENIED)
            val token = ticket("media:$item", item.album, bindRead = true) ?: return localFailure("No current credential")
            val request = try { ProviderRequests.media(token.token, item, range) }
                catch (e: IllegalArgumentException) { return localFailure(e.message ?: "Invalid item") }
            token to request
        }
        fun entitled() = current(t) && item in session.projection(item.album).items
        synchronized(lock) { if (!entitled()) return AdapterResult.Superseded }
        val x = exchange(req)
        var delivered = 0L
        try {
            val result = x.response?.media.use { stream ->
                val info = synchronized(lock) {
                    if (!entitled()) return AdapterResult.Superseded
                    val response = x.response
                    if (response == null || response.status !in setOf(200, 206, 416))
                        return failure(t, req, x)
                    val read = ProviderWire.media(response, requireNotNull(t.principal), range)
                    if (read.status == 416) return AdapterResult.Value(read.copy(diagnostic = diagnostic(req, response, null)))
                    read
                }
                val input = requireNotNull(stream)
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    synchronized(lock) { if (!entitled()) return AdapterResult.Superseded }
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0 || n > info.length - delivered)
                        throw JsonDecodeException("Invalid media read of $n bytes at $delivered for ${info.length}")
                    synchronized(lock) {
                        if (!entitled()) return AdapterResult.Superseded
                        consume(buffer, n)
                        delivered += n
                    }
                }
                if (delivered != info.length)
                    throw JsonDecodeException("Short media body: received $delivered of ${info.length} bytes")
                info
            }
            return synchronized(lock) {
                if (entitled()) AdapterResult.Value(result) else AdapterResult.Superseded
            }
        } catch (error: Exception) {
            return synchronized(lock) {
                if (!entitled()) AdapterResult.Superseded
                else failure(t, req, x, error, mediaOffset = delivered)
            }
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
            catch (e: SelectionFailure) {
                return synchronized(lock) {
                    if (session.command(album, kind, operation, revision, cmd.payload) != cmd)
                        return@synchronized AdapterResult.Superseded
                    val raw = e.diagnostic.entries.toMap() + ("step" to "submit selection")
                    AdapterResult.Failed(CommandStatus.DENIED, Availability.UNAVAILABLE,
                        Diagnostic.from(raw, setOfNotNull(credential?.value)))
                }
            }
        } else null
        return synchronized(lock) {
            if (session.command(album, kind, operation, revision, cmd.payload) != cmd) AdapterResult.Superseded
            else AdapterResult.Value(PreparedCommand(cmd, binding))
        }
    }

    private data class UploadKey(val actor: String, val album: AlbumId, val operation: String)
    private val uploads = mutableMapOf<UploadKey, UploadIdentity>()

    private inner class Transfer(val t: Ticket, val prepared: PreparedCommand, val terminal: TerminalRequest) {
        private val cmd = prepared.command
        private val binding = requireNotNull(prepared.selection)
        private val key = UploadKey(cmd.principal.id, requireNotNull(cmd.album), cmd.operation)

        private fun checkCurrent() {
            if (!current(t) || !session.pending(terminal)) throw TransferStopped(AdapterResult.Superseded)
        }

        private fun <T> step(request: ProviderRequest, decode: (ProviderResponse) -> T): T {
            synchronized(lock) { checkCurrent() }
            val x = exchange(request)
            return synchronized(lock) {
                checkCurrent()
                if (x.response?.status != 200)
                    throw TransferStopped(failure(t, request, x, command = prepared, terminal = terminal))
                try {
                    decode(x.response)
                } catch (e: JsonDecodeException) {
                    throw TransferStopped(failure(t, request, x, e, command = prepared, terminal = terminal))
                }
            }
        }

        fun stage(): Reservation {
            val upload = step(ProviderRequests.reserve(t.token, cmd, binding)) {
                ProviderWire.reservation(it, cmd, binding, uploads[key]).also { view ->
                    uploads[key] = view.identity
                }
            }
            if (upload.state == UploadState.COMMITTED) return upload
            val id = upload.identity.id
            try {
                val content = selected ?: throw SelectionFailure(Diagnostic.from(mapOf(
                    "reference" to binding.entries.first().reference,
                    "reason" to "Selected-content reader unavailable"), emptySet()))
                content.verify(binding)
                if (upload.state == UploadState.OPEN) {
                    binding.entries.forEachIndexed { index, entry ->
                        content.transfer(entry, upload.identity.grid, upload.received[index]) { offset, bytes ->
                            val request = ProviderRequests.chunk(t.token, id, index, offset, bytes)
                            step(request) { ProviderWire.acknowledge(it, cmd.principal, requireNotNull(request.chunk)) }
                        }
                    }
                    content.verify(binding)
                }
            } catch (error: SelectionFailure) {
                cancel(id, error)
            }
            return upload
        }

        private fun cancel(id: String, error: SelectionFailure): Nothing {
            val request = ProviderRequests.cancel(t.token, id)
            synchronized(lock) { checkCurrent() }
            val x = exchange(request)
            synchronized(lock) {
                checkCurrent()
                val raw = error.diagnostic.entries.toMap().toMutableMap()
                raw["step"] = "validate selection"
                val invalid = try {
                    if (x.response?.status == 200) ProviderWire.cancelled(x.response, cmd.principal, id)
                    else if (x.response != null) ProviderWire.failure(x.response, cmd.principal)
                    null
                } catch (e: JsonDecodeException) { e }
                if (x.response?.status != 200 || invalid != null) {
                    diagnostic(request, x.response, invalid ?: x.error).entries.forEach { (k, v) -> raw["cancel.$k"] = v }
                }
                val record = Diagnostic.from(raw, setOf(t.token.value))
                val outcome = CommandOutcome(cmd, CommandStatus.DENIED, null, record)
                if (!session.admitTerminal(terminal, outcome)) throw TransferStopped(AdapterResult.Superseded)
                if (x.response?.status == 401 && invalid == null) reset(null)
                else if (x.response == null) invalidateAll(Availability.OFFLINE)
                else if (x.response.status != 200 || invalid != null) invalidate(key.album, Availability.ERROR)
                throw TransferStopped(AdapterResult.Failed(CommandStatus.DENIED, Availability.UNAVAILABLE, record))
            }
        }
    }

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
        val cmd = if (old.kind == Kind.CONTRIBUTE) {
            val binding = original.selection
            if (binding == null || !original.matchesSubmission() || old.album == null || old.album !in scopes)
                return@synchronized localFailure("Original contribution binding unavailable", CommandStatus.CONFLICT)
            session.rebindContribution(old, ProviderRequests.manifest(binding))
        } else session.command(old.album, old.kind, old.operation, old.expectedRevision, old.payload)
        if (cmd == null) return@synchronized localFailure("Refresh original scope before recovery")
        AdapterResult.Value(PreparedCommand(cmd, original.selection))
    }

    // A stale finalize leaves verified staging at the provider. The caller
    // supplies a new operation key so even a lost takeover reply can be retried.
    fun takeover(original: PreparedCommand, operation: String): AdapterResult<PreparedCommand> {
        val old = original.command
        val album = old.album ?: return localFailure("Missing contribution scope")
        if (old.kind != Kind.CONTRIBUTE || old.operation == operation || operation.isBlank() ||
            !original.matchesSubmission() || original.selection == null)
            return localFailure("Takeover requires an original contribution and a new operation")
        synchronized(lock) {
            if (actor?.provider != old.principal.provider || actor?.id != old.principal.id)
                return localFailure("Original principal does not match current account", CommandStatus.DENIED)
        }
        when (val fresh = snapshot(album)) {
            is AdapterResult.Failed -> return fresh
            AdapterResult.Superseded -> return AdapterResult.Superseded
            is AdapterResult.Value -> return synchronized(lock) {
                val rebound = rebind(original)
                if (rebound !is AdapterResult.Value) return@synchronized rebound
                val next = session.command(album, old.kind, operation, fresh.value.revision, old.payload)
                    ?: return@synchronized localFailure("Cannot bind takeover")
                AdapterResult.Value(PreparedCommand(next, original.selection))
            }
        }
    }

    fun recover(prepared: PreparedCommand, currentAlbum: AlbumId, currentRevision: String): AdapterResult<CommittedCommand> =
        submit(prepared, currentAlbum, currentRevision, null)

    private fun submit(prepared: PreparedCommand, receiptAlbum: AlbumId?, receiptRevision: String?,
                       handoff: ((InviteBearer) -> Unit)?): AdapterResult<CommittedCommand> {
        val cmd = prepared.command
        val (t, terminal) = synchronized(lock) {
            if (cmd.principal != actor || (receiptAlbum != null && receiptAlbum !in scopes))
                return localFailure("Command account or recovery scope unavailable", CommandStatus.DENIED)
            val contribution = cmd.kind == Kind.CONTRIBUTE
            if (contribution != (prepared.selection != null)) return localFailure("Missing or unexpected selection")
            if (contribution && (!prepared.matchesSubmission() || cmd.album == null || cmd.album !in scopes ||
                    session.contributionRevision(cmd.album) == null ||
                    (receiptAlbum != null && (receiptAlbum != cmd.album ||
                        receiptRevision != session.contributionRevision(cmd.album)))))
                return localFailure("Contribution binding or current scope unavailable", CommandStatus.CONFLICT)
            val reserved = session.reserveTerminal(cmd, prepared.selection?.let(ProviderRequests::manifest))
                ?: return localFailure("Command binding unavailable or conflicts", CommandStatus.CONFLICT)
            val token = ticket("command", receiptAlbum ?: cmd.album, cmd.kind == Kind.ACCEPT,
                bindRead = receiptAlbum != null || contribution)
                ?: return localFailure("No current credential")
            token to reserved
        }
        var recoveryScope = receiptAlbum
        var revision = receiptRevision
        val req = try {
            val upload = if (cmd.kind == Kind.CONTRIBUTE && receiptAlbum == null)
                Transfer(t, prepared, terminal).stage() else null
            if (upload?.state == UploadState.COMMITTED) {
                recoveryScope = requireNotNull(cmd.album)
                revision = synchronized(lock) { session.contributionRevision(requireNotNull(cmd.album)) }
            }
            when {
                recoveryScope != null -> ProviderRequests.receipt(t.token, cmd, requireNotNull(revision), prepared.selection)
                upload != null -> ProviderRequests.finalizeUpload(t.token, upload.identity.id)
                else -> ProviderRequests.command(t.token, cmd)
            }
        } catch (stop: TransferStopped) {
            return stop.result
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
        synchronized(lock) { if (!current(t) || !session.pending(terminal)) return AdapterResult.Superseded }
        val x = exchange(req)
        return synchronized(lock) {
            if (!current(t) || !session.pending(terminal)) return@synchronized AdapterResult.Superseded
            if (x.response?.status != 200)
                return@synchronized failure(t, req, x, command = prepared, terminal = terminal)
            val wire: WireOutcome
            try {
                if (recoveryScope != null) {
                    val receipt = ProviderWire.receipt(x.response, cmd, recoveryScope, requireNotNull(revision))
                    wire = receipt.outcome
                    val outcome = CommandOutcome(cmd, CommandStatus.SUCCEEDED, wire.revision)
                    if (!session.admitRecovered(terminal, outcome, recoveryScope, receipt.currentRevision))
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
            if (recoveryScope == null) {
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
                wire.album, wire.items, recoveryScope != null))
        }
    }

    fun redeem(bearer: InviteBearer): AdapterResult<PendingInvite> {
        val t = synchronized(lock) {
            if (actor == null) return localFailure("Establish authenticated account first", CommandStatus.DENIED)
            ticket("redeem", invite = true)
        } ?: return localFailure("No current credential")
        val req = ProviderRequests.redeem(t.token, bearer)
        synchronized(lock) { if (!current(t)) return AdapterResult.Superseded }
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
