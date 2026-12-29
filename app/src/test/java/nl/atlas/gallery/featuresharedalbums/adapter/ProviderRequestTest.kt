package nl.atlas.gallery.featuresharedalbums.adapter

import nl.atlas.gallery.featuresharedalbums.*
import org.junit.Assert.*
import org.junit.Test

class ProviderRequestTest {
    @Test fun requestNeverSendsLocalEpochOrPrincipalAssertion() {
        val session = SharedSession()
        session.switchAccount(Principal("atlas-local", "alice", 1))
        val cmd = session.command(null, Kind.CREATE, "op", null, Payload(title = "A \"title\"\n"))!!
        val token = SessionToken("synthetic-session-token")
        val request = ProviderRequests.command(token, cmd)
        assertEquals("/v1/command", request.path)
        assertEquals("POST", request.method)
        val raw = request.body!!.toString(Charsets.UTF_8)
        val obj = StrictJson.decode(request.body!!) as JsonValue.Obj
        assertEquals(setOf("kind", "album", "operation", "expectedRevision", "payload"), obj.fields.keys)
        assertFalse(raw.contains("alice"))
        assertFalse(raw.contains(token.value))
        assertFalse(request.toString().contains(token.value))
        assertFalse(SessionToken(token.value) == token)
    }

    @Test fun inviteProofOnlyTravelsInDedicatedRequestBody() {
        val bearer = InviteBearer("synthetic-invitation-proof")
        val token = SessionToken("synthetic-session-token")
        val request = ProviderRequests.redeem(token, bearer)
        assertEquals("/v1/redeem", request.path)
        assertEquals(JsonValue.Obj(mapOf("bearer" to JsonValue.Str(bearer.value))),
            StrictJson.decode(request.body!!))
        assertFalse(request.toString().contains(bearer.value))
        assertFalse(bearer.toString().contains(bearer.value))
        assertFalse(InviteBearer(bearer.value) == bearer)
    }

    @Test fun pathConstructionRejectsUnscopedOrMalformedReferences() {
        val token = SessionToken("synthetic")
        val scope = AlbumId("atlas-local", "0123456789abcdef0123456789abcdef", "fedcba9876543210fedcba9876543210")
        assertEquals("/v1/albums/" + scope.id + "/" + scope.incarnation + "?limit=2",
            ProviderRequests.snapshot(token, scope, 2).path)
        try {
            ProviderRequests.snapshot(token, scope.copy(id = "../other"), null)
            fail("Expected invalid scope rejection")
        } catch (_: IllegalArgumentException) {}
    }

    @Test fun reservationAndReceiptCarryOnlyTheOrderedManifestAndChunkIsRaw() {
        val token = SessionToken("secret")
        val album = AlbumId("atlas-local", "a".repeat(32), "b".repeat(32))
        val data = "synthetic media".toByteArray()
        val binding = SelectedContent { SelectedStream(it, "image/png", data.inputStream()) }
            .submit(listOf("two", "one"))
        val cmd = Command(Principal("atlas-local", "alice", 1), album, 1, 2, Kind.CONTRIBUTE, "op",
            "before", Payload(listOf("two", "one")))
        val reserve = ProviderRequests.reserve(token, cmd, binding)
        val receipt = ProviderRequests.receipt(token, cmd, "now", binding)
        val manifest = ProviderRequests.manifest(binding)
        assertTrue(manifest.indexOf("two") < manifest.indexOf("one"))
        assertTrue(manifest.contains(data.sha256()))
        for (request in listOf(reserve, receipt)) {
            val raw = requireNotNull(request.body).toString(Charsets.UTF_8)
            assertTrue(raw.contains(manifest))
            assertTrue(raw.contains("before"))
            assertFalse(raw.contains("uploads"))
            assertFalse(raw.contains("data"))
            assertFalse(raw.contains("alice"))
        }
        val chunk = ProviderRequests.chunk(token, "c".repeat(32), 1, 0L, data)
        assertArrayEquals(data, chunk.body)
        assertTrue(chunk.path.endsWith("item=1&offset=0&length=${data.size}&sha256=${data.sha256()}"))
        assertEquals("bytes=7-", MediaRange(7).header)
        assertEquals("bytes=-3", MediaRange(null, 3).header)
    }
}
