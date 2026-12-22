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
        val data = byteArrayOf(1, 2, 3)
        assertArrayEquals(data, ProviderWire.media(ProviderResponse(200, headers("image/png"), data), actor).bytes)
        rejects { ProviderWire.media(ProviderResponse(200, headers("text/html"), data), actor) }
        rejects { ProviderWire.media(ProviderResponse(200, headers("image/png"), data), actor.copy(generation = 2)) }
        rejects { ProviderWire.media(ProviderResponse(200, headers("image/png") + ("X-Atlas-Generation" to "1"), data), actor) }
    }
}
