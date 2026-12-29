package nl.atlas.gallery.featuresharedalbums.adapter

import nl.atlas.gallery.featuresharedalbums.*
import org.junit.Assert.*
import org.junit.Test

class ProviderWireTest {
    private val actor = Principal("atlas-local", "alice", 1)
    private val scope = AlbumId("atlas-local", "0123456789abcdef0123456789abcdef", "fedcba9876543210fedcba9876543210")
    private val principal = """{"provider":"atlas-local","id":"alice","generation":1}"""
    private val album = """{"provider":"atlas-local","id":"0123456789abcdef0123456789abcdef","incarnation":"fedcba9876543210fedcba9876543210"}"""
    private fun headers(mime: String = "application/json") = listOf("Content-Type" to mime,
        "X-Atlas-Provider" to "atlas-local", "X-Atlas-Principal" to "alice", "X-Atlas-Generation" to "1")
    private fun response(body: String, headers: List<Pair<String, String>> = headers()) =
        ProviderResponse(200, headers, body.toByteArray())
    private fun rejects(action: () -> Unit) {
        try { action(); fail("Expected protocol rejection") } catch (_: JsonDecodeException) {}
    }

    @Test fun listEstablishesAuthenticatedIdentityAndRequiresExactTypes() {
        val value = """{"principal":$principal,"albums":[{"album":$album,"title":"Trips","revision":"opaque","role":"OWNER"}]}"""
        val list = ProviderWire.list(response(value), null)
        assertEquals(actor, list.principal)
        assertEquals(listOf(AlbumRow(scope, "Trips", "opaque", Role.OWNER)), list.albums)
        rejects { ProviderWire.list(response(value), actor.copy(generation = 2)) }
        rejects { ProviderWire.list(response(value.replace(principal, "null")), null) }
        rejects { ProviderWire.list(response(value.replace("\"OWNER\"", "\"ADMIN\"")), null) }
        rejects { ProviderWire.list(response(value.replace("\"opaque\"", "42")), null) }
        rejects { ProviderWire.list(response(value, headers() + ("content-type" to "application/json")), null) }
        rejects { ProviderWire.list(response(value, headers("text/html")), null) }
        rejects { ProviderWire.list(response(value, headers().map { if (it.first == "X-Atlas-Principal") it.first to "bob" else it }), null) }
    }

    @Test fun snapshotKeepsPartialCountAndChecksScopeAndPrincipal() {
        val value = """{"principal":$principal,"snapshot":{"principal":$principal,"album":$album,"revision":"r","members":[{"id":"alice","role":"OWNER"}],"completeMembers":true,"items":[{"id":"one","contributor":"alice","entitled":true,"contributionTime":19,"still":{"width":20,"height":10,"orientation":90,"poster":false}}],"completeItems":false,"providerTotal":null,"title":null},"authority":{"role":"OWNER","otherOwner":false,"providerAllows":true}}"""
        val snapshot = ProviderWire.snapshot(response(value), actor, scope)
        assertFalse(snapshot.completeItems)
        assertNull(snapshot.providerTotal)
        assertEquals(Still(20, 10, 90, false), snapshot.items.single().still)
        rejects { ProviderWire.snapshot(response(value), actor, scope.copy(incarnation = "different")) }
        rejects { ProviderWire.snapshot(response(value.replace("\"entitled\":true", "\"entitled\":\"true\"")), actor, scope) }
    }

    @Test fun failureStatusMustMatchEnvelopeAndCannotAssertAnotherActor() {
        val body = """{"status":"CONFLICT","principal":$principal,"diagnostic":{"reason":"revision","httpStatus":409,"newField":{"number":42}}}"""
        val error = ProviderWire.failure(ProviderResponse(409, headers(), body.toByteArray()), actor)
        assertEquals(CommandStatus.CONFLICT, error)
        rejects { ProviderWire.failure(ProviderResponse(403, headers(), body.toByteArray()), actor) }
        rejects { ProviderWire.failure(ProviderResponse(409, headers(), body.toByteArray()), actor.copy(id = "bob")) }
        val denied = """{"status":"DENIED","diagnostic":{"reason":"expired","httpStatus":401}}"""
        assertEquals(CommandStatus.DENIED, ProviderWire.failure(ProviderResponse(401, listOf("Content-Type" to "application/json"), denied.toByteArray()), actor))
    }

    @Test fun mediaOnlyAdmitsMatchingAuthorizedMimeAndIdentity() {
        fun media(status: Int = 200, mime: String = "image/png", extra: List<Pair<String, String>> = emptyList()) =
            ProviderResponse(status, headers(mime) + ("Content-Length" to "3") + extra,
                ByteArray(0), byteArrayOf(1, 2, 3).inputStream())
        assertEquals(3L, ProviderWire.media(media(), actor).length)
        rejects { ProviderWire.media(media(mime = "text/html"), actor) }
        rejects { ProviderWire.media(media(), actor.copy(generation = 2)) }
        rejects { ProviderWire.media(media(extra = listOf("X-Atlas-Generation" to "1")), actor) }
        rejects { ProviderWire.media(media(extra = listOf("Content-Length" to "3")), actor) }
        val suffix = MediaRange(null, 3)
        val partial = media(206, extra = listOf("Content-Range" to "bytes 7-9/10"))
        assertEquals(10L, ProviderWire.media(partial, actor, suffix).total)
        rejects { ProviderWire.media(media(), actor, suffix) }
        rejects { ProviderWire.media(partial, actor) }
        rejects { ProviderWire.media(partial, actor, MediaRange(6)) }
        rejects { ProviderWire.media(media(206), actor, suffix) }
        val error = """{"principal":$principal,"status":"ERROR","diagnostic":{"httpStatus":416}}""".toByteArray()
        val denied = ProviderResponse(416, headers() + listOf("Content-Length" to error.size.toString(),
            "Content-Range" to "bytes */10"), error)
        rejects { ProviderWire.media(denied, actor, MediaRange(9)) }
        rejects { ProviderWire.media(denied, actor) }
        rejects { ProviderWire.media(ProviderResponse(416, denied.headers, error + 0.toByte()), actor, MediaRange(10)) }
    }

    @Test fun reservationAndChunkRequireExactBindingAndConsistentProgress() {
        val id = "a".repeat(32)
        val content = SelectedContent { SelectedStream(it, "image/png", ByteArray(7).inputStream()) }
        val binding = content.submit(listOf("one"))
        val hash = binding.entries.single().digest
        val cmd = Command(actor, scope, 1, 1, Kind.CONTRIBUTE, "op", "rev", Payload(listOf("one")))
        val view = """{"principal":$principal,"upload":{"album":$album,"id":"$id","operation":"op","expectedRevision":"rev","state":"OPEN","verified":false,"chunkSize":3,"expiry":12,"items":[{"index":0,"ref":"one","mime":"image/png","length":7,"sha256":"$hash","received":[[0,3],[6,7]]}]}}"""
        fun decode(raw: String) = ProviderWire.reservation(response(raw), cmd, binding, UploadIdentity(id, 3, 12))
        assertEquals(listOf(0L..2L, 6L..6L), decode(view).received.single())
        for ((key, replacement) in listOf(
            principal to principal.replace("alice", "bob"), "generation\":1" to "generation\":2",
            scope.id to "1".repeat(32), scope.incarnation to "2".repeat(32), "\"op\"" to "\"other\"",
            "\"rev\"" to "\"stale\"", id to "b".repeat(32), "OPEN" to "UNKNOWN", "OPEN" to "CLOSED",
            "false" to "true", "false" to "0", "expiry\":12" to "expiry\":null",
            "chunkSize\":3" to "chunkSize\":0", "chunkSize\":3" to "chunkSize\":1",
            "index\":0" to "index\":1", "one" to "two", "image/png" to "image/jpeg",
            "length\":7" to "length\":6", hash to "0".repeat(64)
        )) rejects { decode(view.replace(key, replacement)) }
        for (bad in listOf("[0,0]", "[-3,3]", "[0,2]", "[1,3]", "[0,9]", "[0,6],[3,7]", "[6,7],[0,3]", "[0]"))
            rejects { decode(view.replace("[0,3],[6,7]", bad)) }
        val closed = view.replace("OPEN", "CLOSED").replace("[0,3],[6,7]", "[0,7]")
        assertEquals(UploadState.CLOSED, decode(closed).state)
        rejects { decode(closed.replace("CLOSED", "COMMITTED")) }
        val ack = """{"principal":$principal,"chunk":{"upload":"$id","item":0,"offset":3,"length":3,"sha256":"$hash","duplicate":false}}"""
        val expected = Chunk(id, 0, 3, 3, hash)
        assertFalse(ProviderWire.acknowledge(response(ack), actor, expected))
        for (wrong in listOf(expected.copy(upload = "bad"), expected.copy(item = 1), expected.copy(offset = 0),
            expected.copy(length = 4), expected.copy(digest = "bad")))
            rejects { ProviderWire.acknowledge(response(ack), actor, wrong) }
        rejects { ProviderWire.acknowledge(response(ack.replace("false", "0")), actor, expected) }
    }
}
