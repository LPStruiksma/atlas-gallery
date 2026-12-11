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
        val request = ProviderRequests.command(token, cmd, emptyList())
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
}
