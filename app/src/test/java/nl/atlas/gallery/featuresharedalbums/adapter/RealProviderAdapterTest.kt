package nl.atlas.gallery.featuresharedalbums.adapter

import nl.atlas.gallery.featuresharedalbums.*
import org.junit.Assert.*
import org.junit.Test
import java.io.Closeable
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

private class LocalProviderHarness : Closeable {
    private val stderr = File.createTempFile("shared-provider", ".stderr")
    private val script = File("src/test/resources/shared_albums/harness.py").absoluteFile
    private val process: Process
    private val reader = Executors.newSingleThreadExecutor()
    private val input: java.io.BufferedReader
    private val output: java.io.BufferedWriter
    private var port = 0

    init {
        require(script.isFile) { "Missing provider harness: " + script.path }
        process = try {
            ProcessBuilder("python3", "-B", script.path).redirectError(stderr).start()
        } catch (error: Exception) {
            stderr.delete()
            throw error
        }
        input = process.inputStream.bufferedReader()
        output = process.outputStream.bufferedWriter()
        try { port = number(read(), "port") }
        catch (error: Exception) {
            close()
            throw error
        }
    }

    private fun read(): JsonValue.Obj {
        val line = try { reader.submit<String?> { input.readLine() }.get(15, TimeUnit.SECONDS) }
            catch (e: Exception) { throw IllegalStateException("Provider control read failed: " + stderr.readText(), e) }
            ?: throw IllegalStateException("Provider control pipe closed: " + stderr.readText())
        // Never print a control response, which may contain runtime credentials.
        return StrictJson.decode(line.toByteArray()) as? JsonValue.Obj
            ?: throw IllegalStateException("Expected control object")
    }
    private fun number(obj: JsonValue.Obj, key: String) =
        (obj.fields[key] as? JsonValue.Num)?.lexeme?.toIntOrNull()
            ?: throw IllegalStateException("Missing control number: $key")
    private fun send(json: String): JsonValue.Obj {
        output.write(json)
        output.newLine()
        output.flush()
        return read()
    }
    fun credential(id: String): SessionToken {
        require(id.matches(Regex("[a-z]+")))
        val obj = send("""{"action":"credential","identity":"$id"}""")
        return SessionToken((obj.fields["token"] as? JsonValue.Str)?.value
            ?: throw IllegalStateException("Missing synthetic credential"))
    }
    fun revoke(id: String) {
        require(id.matches(Regex("[a-z]+")))
        send("""{"action":"revoke","identity":"$id"}""")
    }
    fun restart() { port = number(send("""{"action":"restart"}"""), "port") }
    fun advance(milliseconds: Long) { send("""{"action":"advance","milliseconds":$milliseconds}""") }

    val transport = ProviderTransport { request ->
        val connection = URL("http://127.0.0.1:$port" + request.path).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.requestMethod = request.method
            connection.setRequestProperty("Authorization", "Bearer " + request.token.value)
            request.body?.let { body ->
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val headers = connection.headerFields.entries.flatMap { (name, values) ->
                if (name == null) emptyList() else values.map { name to it }
            }
            val data = (if (status >= 400) connection.errorStream else connection.inputStream)
                ?.use { it.readBytes() } ?: ByteArray(0)
            ProviderResponse(status, headers, data)
        } finally {
            connection.disconnect()
        }
    }

    override fun close() {
        try {
            if (process.isAlive) {
                // EOF is also a normal stop; no control values are logged.
                output.close()
                if (!process.waitFor(10, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(5, TimeUnit.SECONDS)
                    throw IllegalStateException("Provider child did not exit: " + stderr.readText())
                }
            }
            if (process.exitValue() != 0) throw IllegalStateException("Provider child exit " +
                process.exitValue() + ": " + stderr.readText())
        } finally {
            if (process.isAlive) process.destroyForcibly()
            reader.shutdownNow()
            input.close()
            stderr.delete()
        }
    }
}

class RealProviderAdapterTest {
    private fun png(): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        out.write(byteArrayOf(0x89.toByte(), 80, 78, 71, 13, 10, 26, 10))
        fun chunk(name: String, data: ByteArray) {
            val tag = name.toByteArray(Charsets.US_ASCII)
            val crc = CRC32().also { it.update(tag); it.update(data) }
            out.writeInt(data.size); out.write(tag); out.write(data); out.writeInt(crc.value.toInt())
        }
        chunk("IHDR", ByteBuffer.allocate(13).putInt(1).putInt(1).put(byteArrayOf(8, 2, 0, 0, 0)).array())
        val compressed = ByteArrayOutputStream()
        DeflaterOutputStream(compressed).use { it.write(byteArrayOf(0, 0xff.toByte(), 0, 0)) }
        chunk("IDAT", compressed.toByteArray())
        chunk("IEND", byteArrayOf())
        return bytes.toByteArray()
    }
    private fun <T> value(result: AdapterResult<T>): T = when (result) {
        is AdapterResult.Value -> result.value
        else -> throw AssertionError("Expected current successful result: $result")
    }
    private fun denied(result: AdapterResult<*>, status: CommandStatus = CommandStatus.DENIED) {
        assertTrue("Expected refusal: $result", result is AdapterResult.Failed)
        assertEquals(status, (result as AdapterResult.Failed).status)
    }
    private fun prepare(client: SharedAdapter, album: AlbumId?, kind: Kind, op: String,
                        payload: Payload = Payload()): PreparedCommand =
        value(client.prepare(album, kind, op, album?.let { value(client.snapshot(it)).revision }, payload))
    private fun connect(harness: LocalProviderHarness, id: String, reader: SelectedContent? = null): Pair<SharedAdapter, SessionToken> {
        val token = harness.credential(id)
        val client = SharedAdapter(harness.transport, reader)
        client.connect(token)
        assertEquals(id, value(client.list()).principal.id)
        return client to token
    }

    @Test fun realTwoPrincipalLifecyclePartialListingAndRevocation() = LocalProviderHarness().use { h ->
        val fixture = png()
        val selection = SelectedContent(SelectedReader { ref -> SelectedBytes(ref, "image/png", fixture.copyOf()) })
        val (alice, _) = connect(h, "alice")
        val (bob, _) = connect(h, "bob", selection)
        val created = value(alice.execute(prepare(alice, null, Kind.CREATE, "create", Payload(title = "Synthetic"))))
        val album = created.album
        assertTrue(value(bob.list()).albums.isEmpty())
        var proof: InviteBearer? = null
        val invitation = prepare(alice, album, Kind.INVITE, "invite", Payload(target = "invite-ref", inviteRole = Role.CONTRIBUTOR))
        val invited = value(alice.execute(invitation) { proof = it })
        val pending = value(bob.redeem(requireNotNull(proof)))
        assertEquals("invite-ref", pending.reference)
        assertFalse(invited.toString().contains(requireNotNull(proof).value))
        proof = null
        value(bob.execute(prepare(bob, null, Kind.ACCEPT, "accept", Payload(target = pending.reference))))
        value(bob.list())
        val contribution = prepare(bob, album, Kind.CONTRIBUTE, "contribute", Payload(selected = listOf("one", "two")))
        val uploaded = value(bob.execute(contribution))
        assertEquals(2, uploaded.items.size)
        val partial = value(alice.snapshot(album, 1))
        assertFalse(partial.completeItems)
        assertNull(alice.projection(album).count)
        value(alice.snapshot(album))
        assertEquals(2, alice.projection(album).count)
        val item = ItemId(album, uploaded.items.first())
        assertArrayEquals(fixture, value(alice.openMedia(item)).bytes)
        value(bob.snapshot(album))
        value(alice.execute(prepare(alice, album, Kind.REMOVE_OTHER_ITEM, "remove-item", Payload(target = item.id))))
        denied(bob.openMedia(item))
        value(bob.snapshot(album))
        value(alice.execute(prepare(alice, album, Kind.REMOVE_MEMBER, "remove-member", Payload(target = "bob"))))
        denied(bob.openMedia(ItemId(album, uploaded.items.last())))
        assertTrue(bob.projection(album).items.isEmpty())
        denied(bob.snapshot(album))
        value(alice.execute(prepare(alice, album, Kind.CLOSE, "close")))
        assertTrue(value(alice.list()).albums.isEmpty())
        assertTrue(value(alice.signout()))
        assertNull(alice.principal())
    }

    @Test fun realRestartReceiptAndGenerationRejection() = LocalProviderHarness().use { h ->
        val (alice, originalToken) = connect(h, "alice")
        val original = prepare(alice, null, Kind.CREATE, "create-recover", Payload(title = "Synthetic"))
        val created = value(alice.execute(original))
        val scope = created.album
        // The same original mutation cannot execute again.
        denied(alice.execute(original), CommandStatus.CONFLICT)
        h.restart()
        val fresh = SharedAdapter(h.transport)
        fresh.connect(originalToken)
        value(fresh.list())
        val revision = value(fresh.snapshot(scope)).revision
        val rebound = value(fresh.rebind(original))
        val recovered = value(fresh.recover(rebound, scope, revision))
        assertTrue(recovered.recovered)
        assertEquals(created.outcome.revision, recovered.outcome.revision)
        assertEquals(1, value(fresh.list()).albums.size)
        val replacement = h.credential("alice")
        denied(fresh.list())
        assertNull(fresh.principal())
        fresh.connect(replacement)
        assertEquals(2L, value(fresh.list()).principal.generation)
        h.revoke("alice")
        denied(fresh.list())
        assertNull(fresh.principal())
    }

    @Test fun realTransportLateOldAccountAndOfflineRecovery() = LocalProviderHarness().use { h ->
        val a = h.credential("alice")
        val b = h.credential("bob")
        var switchOnResponse = false
        var offline = false
        lateinit var client: SharedAdapter
        client = SharedAdapter(ProviderTransport { request ->
            if (offline) throw java.io.IOException("Synthetic transport unavailable")
            val response = h.transport.execute(request)
            if (switchOnResponse) {
                switchOnResponse = false
                client.connect(b)
                value(client.list())
            }
            response
        })
        client.connect(a)
        value(client.list())
        h.revoke("alice")
        switchOnResponse = true
        assertEquals(AdapterResult.Superseded, client.list())
        assertEquals("bob", client.principal()?.id)
        offline = true
        denied(client.list(), CommandStatus.OFFLINE)
        assertEquals("bob", client.principal()?.id)
        offline = false
        assertEquals("bob", value(client.list()).principal.id)
    }

    @Test fun everyEndpointAdmitsOnlyCurrentTypedFailureAndClearsEntitlements() = LocalProviderHarness().use { h ->
        val fixture = png()
        val selection = SelectedContent(SelectedReader { ref -> SelectedBytes(ref, "image/png", fixture.copyOf()) })
        val (owner, token) = connect(h, "alice", selection)
        val original = prepare(owner, null, Kind.CREATE, "matrix-create", Payload(title = "Synthetic"))
        val album = value(owner.execute(original)).album
        val uploaded = value(owner.execute(prepare(owner, album, Kind.CONTRIBUTE, "matrix-upload",
            Payload(selected = listOf("one")))))
        val item = ItemId(album, uploaded.items.single())
        val endpoints = listOf("list", "snapshot", "media", "command", "redeem", "receipt", "signout")
        for (endpoint in endpoints) for (http in listOf(400, 401, 403, 404, 409, 413, 503, 302, 418, -1, 200)) {
            var inject = false
            var injected = 0
            val expected = when (http) {
                401, 403 -> CommandStatus.DENIED
                409 -> CommandStatus.CONFLICT
                -1 -> CommandStatus.OFFLINE
                else -> CommandStatus.ERROR
            }
            val client = SharedAdapter(ProviderTransport { request ->
                if (!inject) h.transport.execute(request) else {
                    injected++
                    if (http == -1) throw java.io.IOException("Synthetic matrix offline")
                    val headers = mutableListOf("Content-Type" to "application/json")
                    val who = if (http == 401) "" else {
                        headers += listOf("X-Atlas-Provider" to "atlas-local",
                            "X-Atlas-Principal" to "alice", "X-Atlas-Generation" to "1")
                        ""","principal":{"provider":"atlas-local","id":"alice","generation":1}"""
                    }
                    val body = if (http == 200) """{"malformed":true}""" else
                        """{"status":"${expected.name}"$who,"diagnostic":{"httpStatus":$http,"reason":"matrix","extra":"keep-this","token":"${token.value}"}}"""
                    ProviderResponse(http, headers, body.toByteArray())
                }
            })
            client.connect(token)
            value(client.list())
            val revision = value(client.snapshot(album)).revision
            val command = if (endpoint == "command")
                value(client.prepare(album, Kind.CLOSE, "matrix-close", revision, Payload())) else null
            val recovery = if (endpoint == "receipt") value(client.rebind(original)) else null
            inject = true
            val result = when (endpoint) {
                "list" -> client.list()
                "snapshot" -> client.snapshot(album)
                "media" -> client.openMedia(item)
                "command" -> client.execute(requireNotNull(command))
                "redeem" -> client.redeem(InviteBearer("synthetic-matrix-invite"))
                "receipt" -> client.recover(requireNotNull(recovery), album, revision)
                else -> client.signout()
            }
            val context = "$endpoint/$http"
            assertEquals(context, 1, injected)
            assertTrue(context, result is AdapterResult.Failed)
            val failed = result as AdapterResult.Failed
            assertEquals(context, expected, failed.status)
            assertTrue(context, client.projection(album).items.isEmpty())
            assertNull(context, client.projection(album).count)
            if (http == 401 || endpoint == "signout") assertNull(context, client.principal())
            else assertEquals(context, "alice", client.principal()?.id)
            if (endpoint == "snapshot" && http == 403)
                assertEquals(context, Availability.REVOKED, failed.availability)
            if (http == -1) assertTrue(context, failed.diagnostic.toString().contains("Synthetic matrix offline"))
            else if (http != 200) assertTrue(context, failed.diagnostic.toString().contains("keep-this"))
            assertFalse(context, failed.diagnostic.toString().contains(token.value))
        }
    }

    @Test fun realRevokedInviteLeaveAndDeniedReceiptAfterRestart() = LocalProviderHarness().use { h ->
        val (alice, _) = connect(h, "alice")
        val (bob, token) = connect(h, "bob")
        val album = value(alice.execute(prepare(alice, null, Kind.CREATE, "leave-create",
            Payload(title = "Synthetic")))).album
        fun invite(reference: String): InviteBearer {
            var proof: InviteBearer? = null
            value(alice.execute(prepare(alice, album, Kind.INVITE, reference,
                Payload(target = reference, inviteRole = Role.CONTRIBUTOR))) { proof = it })
            return requireNotNull(proof)
        }
        val revoked = invite("revoked-link")
        val pending = value(bob.redeem(revoked))
        val pendingAccept = prepare(bob, null, Kind.ACCEPT, "revoked-accept", Payload(target = pending.reference))
        value(alice.execute(prepare(alice, album, Kind.REVOKE_INVITE, "revoke",
            Payload(target = pending.reference))))
        denied(bob.execute(pendingAccept))
        denied(bob.redeem(revoked))
        assertTrue(value(bob.list()).albums.isEmpty())

        val valid = value(bob.redeem(invite("leave-link")))
        val accepted = prepare(bob, null, Kind.ACCEPT, "leave-accept", Payload(target = valid.reference))
        value(bob.execute(accepted))
        value(bob.list())
        h.restart()
        val stale = SharedAdapter(h.transport)
        stale.connect(token)
        value(stale.list())
        val revision = value(stale.snapshot(album)).revision
        val rebound = value(stale.rebind(accepted))
        value(bob.execute(prepare(bob, album, Kind.LEAVE, "leave")))
        assertTrue(value(bob.list()).albums.isEmpty())
        denied(stale.recover(rebound, album, revision))
        assertTrue(stale.projection(album).items.isEmpty())
        assertNull(stale.projection(album).count)
        assertTrue(value(stale.list()).albums.isEmpty())
    }

    @Test fun realRestartRejectsStaleRevisionAndChangedReceiptBinding() = LocalProviderHarness().use { h ->
        val (alice, token) = connect(h, "alice")
        val original = prepare(alice, null, Kind.CREATE, "receipt-create", Payload(title = "Synthetic"))
        val album = value(alice.execute(original)).album
        val oldRevision = value(alice.snapshot(album)).revision
        value(alice.execute(prepare(alice, album, Kind.INVITE, "receipt-invite",
            Payload(target = "receipt-link", inviteRole = Role.VIEWER))))
        h.restart()
        val fresh = SharedAdapter(h.transport)
        fresh.connect(token)
        value(fresh.list())
        val newRevision = value(fresh.snapshot(album)).revision
        assertNotEquals(oldRevision, newRevision)
        denied(fresh.recover(value(fresh.rebind(original)), album, oldRevision), CommandStatus.CONFLICT)
        assertNull(fresh.projection(album).count)
        val changedClient = SharedAdapter(h.transport)
        changedClient.connect(token)
        value(changedClient.list())
        val current = value(changedClient.snapshot(album)).revision
        val changed = original.copy(command = original.command.copy(payload = Payload(title = "Different")))
        denied(changedClient.recover(value(changedClient.rebind(changed)), album, current), CommandStatus.CONFLICT)
        assertEquals(1, value(changedClient.list()).albums.size)
    }

    @Test fun realTransferRefusalSendsNoPartialCommandAndLateReadFailureCannotClearFreshProjection() =
        LocalProviderHarness().use { h ->
            val fixture = png()
            var revoked = false
            var sends = 0
            var late = false
            lateinit var client: SharedAdapter
            lateinit var album: AlbumId
            val selected = SelectedContent(SelectedReader { ref ->
                if (ref == "two" && revoked) throw SelectionFailure(Diagnostic.from(
                    mapOf("reason" to "Synthetic second-item access revoked"), emptySet()))
                SelectedBytes(ref, "image/png", fixture.copyOf())
            })
            client = SharedAdapter(ProviderTransport { request ->
                if (request.path == "/v1/command") sends++
                if (late) {
                    late = false
                    value(client.snapshot(album))
                    ProviderResponse(503, listOf("Content-Type" to "application/json"),
                        """{"status":"ERROR","diagnostic":{"reason":"old read failed"}}""".toByteArray())
                } else h.transport.execute(request)
            }, selected)
            client.connect(h.credential("alice"))
            value(client.list())
            album = value(client.execute(prepare(client, null, Kind.CREATE, "grant-create",
                Payload(title = "Synthetic")))).album
            val revision = value(client.snapshot(album)).revision
            val before = sends
            val prepared = value(client.prepare(album, Kind.CONTRIBUTE, "grant-upload", revision,
                Payload(selected = listOf("one", "two"))))
            revoked = true
            val refusal = client.execute(prepared)
            denied(refusal)
            assertTrue((refusal as AdapterResult.Failed).diagnostic.toString().contains("Synthetic second-item access revoked"))
            assertEquals(before, sends)
            assertTrue(value(client.snapshot(album)).items.isEmpty())
            revoked = false
            value(client.execute(prepare(client, album, Kind.CONTRIBUTE, "grant-retry",
                Payload(selected = listOf("one", "two")))))
            value(client.snapshot(album))
            assertEquals(2, client.projection(album).count)
            late = true
            assertEquals(AdapterResult.Superseded, client.snapshot(album))
            assertEquals(2, client.projection(album).count)
        }

    @Test fun malformedEchoAndWrongIdentityCannotPublishOrResetAccount() = LocalProviderHarness().use { h ->
        val token = h.credential("alice")
        val bearer = InviteBearer("synthetic-malformed-proof")
        var injected: ProviderResponse? = null
        val client = SharedAdapter(ProviderTransport { request ->
            injected ?: h.transport.execute(request)
        })
        client.connect(token)
        value(client.list())
        val album = value(client.execute(prepare(client, null, Kind.CREATE, "echo-create",
            Payload(title = "Synthetic")))).album
        value(client.snapshot(album))
        assertEquals(0, client.projection(album).count)
        val headers = listOf("Content-Type" to "application/json",
            "X-Atlas-Provider" to "atlas-local", "X-Atlas-Principal" to "alice",
            "X-Atlas-Generation" to "1")
        injected = ProviderResponse(200, headers,
            """{"token":"${token.value}","bearer":"${bearer.value}","extra":"retain-malformed"} trailing""".toByteArray())
        val malformed = client.redeem(bearer)
        denied(malformed, CommandStatus.ERROR)
        val record = (malformed as AdapterResult.Failed).diagnostic.toString()
        assertTrue(record.contains("retain-malformed"))
        assertFalse(record.contains(token.value))
        assertFalse(record.contains(bearer.value))
        assertFalse(malformed.toString().contains(token.value))
        assertFalse(malformed.toString().contains(bearer.value))
        assertNull(client.projection(album).count)
        assertEquals("alice", client.principal()?.id)
        injected = null
        value(client.list())
        value(client.snapshot(album))
        injected = ProviderResponse(401, headers.map {
            if (it.first == "X-Atlas-Principal") it.first to "bob" else it
        }, """{"status":"DENIED","principal":{"provider":"atlas-local","id":"bob","generation":1},"diagnostic":{"httpStatus":401,"reason":"wrong actor"}}""".toByteArray())
        val wrongActor = client.list()
        denied(wrongActor, CommandStatus.ERROR)
        assertTrue((wrongActor as AdapterResult.Failed).diagnostic.toString().contains("wrong actor"))
        assertEquals("alice", client.principal()?.id)
        assertNull(client.projection(album).count)
        injected = null
        assertEquals("alice", value(client.list()).principal.id)
    }

    @Test fun realSignoutAcknowledgementCannotAlterNewAccount() = LocalProviderHarness().use { h ->
        val alice = h.credential("alice")
        val bob = h.credential("bob")
        lateinit var client: SharedAdapter
        client = SharedAdapter(ProviderTransport { request ->
            if (request.path == "/v1/signout") {
                assertNull(client.principal())
                assertTrue(client.listing().isEmpty())
                val response = h.transport.execute(request)
                client.connect(bob)
                value(client.list())
                response
            } else h.transport.execute(request)
        })
        client.connect(alice)
        value(client.list())
        assertTrue(value(client.signout()))
        assertEquals("bob", client.principal()?.id)
        assertEquals("bob", value(client.list()).principal.id)
    }

}
