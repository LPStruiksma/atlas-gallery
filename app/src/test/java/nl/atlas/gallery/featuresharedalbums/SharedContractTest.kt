package nl.atlas.gallery.featuresharedalbums

import org.junit.Assert.*
import org.junit.Test

class SharedContractTest {
    private val alice = Principal("provider", "alice", 1)
    private val bob = Principal("provider", "bob", 2)
    private val album = AlbumId("provider", "album", "incarnation1")
    private val other = album.copy(incarnation = "incarnation2")
    private fun item(id: String, time: Long?, entitled: Boolean = true, still: Still? = Still(20, 10, 90, false)) =
        SharedItem(id, "alice", entitled, time, still)
    private fun snapshot(items: List<SharedItem> = emptyList(), complete: Boolean = true, revision: String = "10",
                         roles: List<Member> = listOf(Member("alice", Role.OWNER))) =
        Snapshot(alice, album, revision, roles, true, items, complete, 999)
    @Test fun currentRequestAndIncarnationNotRevisionOrder() {
        val session = SharedSession()
        session.switchAccount(alice)
        val first = session.beginRead(album)!!
        val second = session.beginRead(album)!!
        assertFalse(session.publish(first, snapshot(listOf(item("old", 1)))))
        assertTrue(session.publish(second, snapshot(listOf(item("new", 2)))))
        assertFalse(session.publish(second, snapshot(listOf(item("duplicate", 3)))))
        val recreated = session.beginRead(other)!!
        assertEquals(Availability.UNAVAILABLE, session.projection(album).availability)
        assertTrue(session.publish(recreated, snapshot(revision = "1").copy(album = other)))
        assertEquals(Availability.EMPTY, session.projection(other).availability)
        assertNull(session.beginRead(other.copy(incarnation = "")))
        session.switchAccount(bob)
        assertFalse(session.publish(recreated, snapshot()))
        assertEquals(Availability.UNAVAILABLE, session.projection(other).availability)
    }
    @Test fun entitlementCompletenessAndStillGeometry() {
        val session = SharedSession()
        session.switchAccount(alice)
        val key = session.beginRead(album)!!
        val items = listOf(item("private", 100, false), item("a", 9), item("a", 9),
            item("b", 8, still = Still(10, 20, 0, true)), item("c", 7, still = null),
            item("d", null), item("e", 6), item("f", 5))
        assertTrue(session.publish(key, snapshot(items, false)))
        val row = session.projection(album)
        assertNull(row.count)
        assertTrue(row.provisional)
        assertEquals(9L, row.latestContribution!!)
        assertEquals(listOf("a", "b", "e", "f"), row.stills.map { it.item.id })
        assertEquals(0.5, row.stills.first().aspect, 0.0001)
        assertTrue(row.stills[1].poster)
        assertEquals(setOf("a","b","c","d","e","f"), row.items.map { it.id }.toSet())
        val next = session.beginRead(album)!!
        assertTrue(session.publish(next, snapshot(items)))
        assertEquals(6, session.projection(album).count!!)
        session.invalidate(album, Availability.OFFLINE)
        assertTrue(session.projection(album).items.isEmpty())
        assertFalse(session.publish(next, snapshot(items)))
    }
    @Test fun duplicateTitlesAndItemIdsRemainScopedToAlbum() {
        val session = SharedSession()
        session.switchAccount(alice)
        val secondAlbum = album.copy(id = "another")
        val key = session.beginRead(album)!!
        val secondKey = session.beginRead(secondAlbum)!!
        val firstSnapshot = snapshot(listOf(item("same", 1))).copy(title = "Trips")
        assertTrue(session.publish(key, firstSnapshot))
        assertTrue(session.publish(secondKey, firstSnapshot.copy(album = secondAlbum)))
        assertEquals("Trips", session.projection(album).title)
        assertEquals("Trips", session.projection(secondAlbum).title)
        assertNotEquals(session.projection(album).items.single(), session.projection(secondAlbum).items.single())
        session.invalidate(album)
        assertTrue(session.projection(album).items.isEmpty())
        assertEquals(1, session.projection(secondAlbum).items.size)
    }
    @Test fun conflictingMembershipAndUnknownEntitlementDeny() {
        val session = SharedSession()
        session.switchAccount(alice)
        val key = session.beginRead(album)!!
        assertFalse(session.publish(key, snapshot(listOf(item("x", 1)), roles =
            listOf(Member("alice", Role.VIEWER), Member("alice", Role.OWNER)))))
        assertEquals(Availability.REVOKED, session.projection(album).availability)
        val next = session.beginRead(album)!!
        assertFalse(session.publish(next, snapshot(roles = emptyList())))
        assertTrue(session.projection(album).items.isEmpty())
        val entitled = session.beginRead(album)!!
        assertTrue(session.publish(entitled, snapshot(listOf(item("unknown", 99).copy(entitled = null)))))
        assertTrue(session.projection(album).items.isEmpty())
        assertNull(session.projection(album).count)
        assertNull(session.projection(album).latestContribution)
        assertTrue(session.projection(album).stills.isEmpty())
    }
    @Test fun roleMatrixAndInviteClock() {
        val expected = mapOf(
            Kind.CREATE to setOf(Role.OWNER,Role.CONTRIBUTOR,Role.VIEWER,Role.NONMEMBER),
            Kind.ACCEPT to setOf(Role.NONMEMBER),
            Kind.INVITE to setOf(Role.OWNER),
            Kind.REVOKE_INVITE to setOf(Role.OWNER),
            Kind.CONTRIBUTE to setOf(Role.OWNER,Role.CONTRIBUTOR),
            Kind.REMOVE_OWN_ITEM to setOf(Role.OWNER,Role.CONTRIBUTOR),
            Kind.REMOVE_OTHER_ITEM to setOf(Role.OWNER),
            Kind.REMOVE_MEMBER to setOf(Role.OWNER),
            Kind.REMOVE_OWNER to emptySet(),
            Kind.LEAVE to setOf(Role.OWNER,Role.CONTRIBUTOR,Role.VIEWER),
            Kind.CLOSE to setOf(Role.OWNER))
        for (role in Role.entries) for (kind in Kind.entries) {
            assertEquals("$role $kind", role in expected.getValue(kind),
                roleAllows(role, kind, otherOwner = true))
        }
        assertFalse(roleAllows(Role.OWNER, Kind.LEAVE, otherOwner = false))
        assertFalse(roleAllows(Role.OWNER, Kind.LEAVE, otherOwner = null))
        assertFalse(InviteState.EXPIRED.visible(0, 100))
        assertFalse(InviteState.PENDING.visible(200, 100))
        assertTrue(InviteState.PENDING.visible(0, 100))
        assertFalse(InviteState.UNKNOWN.visible(0, 100))
        assertFalse(InviteState.REVOKED.visible(0, 100))
    }
    @Test fun commandRetryConflictFreshReadabilityAndLateOutcome() {
        val session = SharedSession()
        session.switchAccount(alice)
        val request = session.beginRead(album)!!
        assertTrue(session.publish(request, snapshot()))
        val cmd = session.command(album, Kind.CONTRIBUTE, "op", "10",
            Payload(selected = listOf("photo")))!!
        val authority = Authority(alice, album, "10", Role.OWNER, true, providerAllows = true, authorizedPayload = cmd.payload)
        assertEquals(Decision.ALLOW, session.authorize(cmd, authority, mapOf("photo" to true)))
        assertEquals(Decision.DENY, session.authorize(cmd, authority, mapOf("photo" to false)))
        assertEquals(Decision.CONFLICT, session.authorize(cmd.copy(payload = Payload(selected = listOf("other"))),
            authority, mapOf("other" to true)))
        assertEquals(Decision.CONFLICT, session.authorize(cmd, authority.copy(revision = "11"), mapOf("photo" to true)))
        assertTrue(session.admitOutcome(cmd))
        session.switchAccount(bob)
        assertFalse(session.admitOutcome(cmd))
        assertEquals(Decision.DENY, session.authorize(cmd, authority, mapOf("photo" to true)))
        session.switchAccount(null)
        assertFalse(session.admitOutcome(cmd))
    }
    @Test fun mismatchedSnapshotAndScopedRevocation() {
        val session = SharedSession()
        session.switchAccount(alice)
        val key = session.beginRead(album)!!
        assertFalse(session.publish(key, snapshot().copy(principal = bob)))
        val next = session.beginRead(album)!!
        assertTrue(session.publish(next, snapshot()))
        val cmd = session.command(album, Kind.REMOVE_OWN_ITEM, "remove", "10", Payload(target = "a"))!!
        val authority = Authority(alice, album, "10", Role.OWNER, true, providerAllows = true,
            targetContributor = "alice", authorizedPayload = cmd.payload)
        assertEquals(Decision.DENY, session.authorize(cmd, authority.copy(providerAllows = false)))
        assertEquals(Decision.DENY, session.authorize(cmd, authority.copy(authorizedPayload = Payload(target = "b"))))
        assertEquals(Decision.DENY, session.authorize(cmd, authority.copy(targetContributor = "bob")))
        assertEquals(Decision.ALLOW, session.authorize(cmd, authority))
        session.invalidate(album)
        assertFalse(session.admitOutcome(cmd))
        assertEquals(Decision.DENY, session.authorize(cmd, authority))
    }
    @Test fun providerAuthoritativeInviteAndUnknownSelection() {
        val session = SharedSession()
        session.switchAccount(alice)
        val accept = session.command(null, Kind.ACCEPT, "accept", null, Payload(target = "invite-ref"))!!
        val authority = Authority(alice, null, null, Role.NONMEMBER, null, providerAllows = true,
            inviteValid = false, authorizedPayload = accept.payload)
        assertEquals(Decision.DENY, session.authorize(accept, authority))
        assertEquals(Decision.ALLOW, session.authorize(accept, authority.copy(inviteValid = true)))
        val key = session.beginRead(album)!!
        assertTrue(session.publish(key, snapshot()))
        val contribute = session.command(album, Kind.CONTRIBUTE, "select", "10",
            Payload(selected = listOf("photo", "video")))!!
        val grant = Authority(alice, album, "10", Role.OWNER, true, providerAllows = true,
            authorizedPayload = contribute.payload)
        assertEquals(Decision.DENY, session.authorize(contribute, grant, mapOf("photo" to true)))
        assertEquals(Decision.ALLOW, session.authorize(contribute, grant, mapOf("photo" to true, "video" to true)))
    }
    @Test fun acceptInFlightCannotSurviveScopedRevocation() {
        val session = SharedSession()
        session.switchAccount(alice)
        val accept = session.command(null, Kind.ACCEPT, "accept-old", null, Payload(target = "invite-ref"))!!
        val authority = Authority(alice, null, null, Role.NONMEMBER, null, providerAllows = true,
            inviteValid = true, authorizedPayload = accept.payload)
        assertEquals(Decision.ALLOW, session.authorize(accept, authority))
        assertTrue(session.admitOutcome(accept))
        // There need not have been an album read or membership before the invitation.
        session.invalidate(album)
        assertFalse(session.admitOutcome(CommandOutcome(accept, CommandStatus.SUCCEEDED, "11")))
        assertEquals(Decision.DENY, session.authorize(accept, authority))
        val fresh = session.command(null, Kind.ACCEPT, "accept-fresh", null, accept.payload)!!
        assertEquals(Decision.DENY, session.authorize(fresh, authority.copy(inviteValid = false)))
        assertFalse(session.admitOutcome(fresh))
        assertEquals(Decision.ALLOW, session.authorize(fresh, authority))
        assertTrue(session.admitOutcome(fresh))
        val create = session.command(null, Kind.CREATE, "create-unrelated", null, Payload(title = "Trips"))!!
        val createAuthority = authority.copy(authorizedPayload = create.payload)
        assertEquals(Decision.ALLOW, session.authorize(create, createAuthority))
        session.invalidateInvites()
        assertFalse(session.admitOutcome(fresh))
        assertEquals(Decision.DENY, session.authorize(fresh, authority))
        assertTrue(session.admitOutcome(create))
    }
    @Test fun deniedFirstSubmissionStillBindsOperationPayload() {
        val session = SharedSession()
        session.switchAccount(alice)
        assertTrue(session.publish(session.beginRead(album)!!, snapshot()))
        val original = session.command(album, Kind.CONTRIBUTE, "retry", "10",
            Payload(selected = listOf("photo-a")))!!
        val authority = Authority(alice, album, "10", Role.OWNER, true, providerAllows = true,
            authorizedPayload = original.payload)
        assertEquals(Decision.DENY, session.authorize(original, authority, mapOf("photo-a" to false)))
        assertFalse(session.admitOutcome(original))
        val changed = original.copy(payload = Payload(selected = listOf("photo-b")))
        assertEquals(Decision.CONFLICT, session.authorize(changed,
            authority.copy(authorizedPayload = changed.payload), mapOf("photo-b" to true)))
        assertFalse(session.admitOutcome(changed))
        assertEquals(Decision.DENY, session.authorize(original, authority, mapOf("photo-a" to false)))
        assertEquals(Decision.ALLOW, session.authorize(original, authority, mapOf("photo-a" to true)))
        assertTrue(session.admitOutcome(original))
    }
    @Test fun wrongActorAndStaleSubmissionCannotReserveOperation() {
        val session = SharedSession()
        session.switchAccount(alice)
        val old = session.command(null, Kind.CREATE, "create", null, Payload(title = "Old"))!!
        val authority = Authority(alice, null, null, Role.NONMEMBER, null, providerAllows = true,
            authorizedPayload = old.payload)
        assertEquals(Decision.DENY, session.authorize(old, authority.copy(principal = bob)))
        session.switchAccount(null)
        session.switchAccount(alice)
        assertEquals(Decision.DENY, session.authorize(old, authority))
        val fresh = session.command(null, Kind.CREATE, "create", null, Payload(title = "Fresh"))!!
        assertEquals(Decision.ALLOW, session.authorize(fresh, authority.copy(authorizedPayload = fresh.payload)))
    }
    @Test fun diagnosticPreservesUnknownFieldsAndOnlyOmitsSensitiveValues() {
        val record = mapOf("reason" to "timeout secret-value", "novel" to "raw trace 123",
            "revision" to "10", "invite" to "secret-value")
        val diagnostic = Diagnostic.from(record, setOf("secret-value"))
        assertEquals("timeout [omitted]", diagnostic.entries.toMap()["reason"])
        assertEquals("raw trace 123", diagnostic.entries.toMap()["novel"])
        assertEquals("10", diagnostic.entries.toMap()["revision"])
        assertFalse(diagnostic.toString().contains("secret-value"))
    }

    @Test fun terminalFailureBindsCurrentRequestWithoutGrantingAuthority() {
        val session = SharedSession()
        session.switchAccount(alice)
        val cmd = session.command(null, Kind.CREATE, "terminal", null, Payload(title = "Trips"))!!
        val first = session.reserveTerminal(cmd)!!
        assertFalse(session.admitOutcome(cmd))
        val changed = cmd.copy(payload = Payload(title = "Other"))
        assertNull(session.reserveTerminal(changed))
        val second = session.reserveTerminal(cmd)!!
        val denied = CommandOutcome(cmd, CommandStatus.DENIED, null)
        assertFalse(session.admitTerminal(first, denied))
        assertFalse(session.admitTerminal(second, denied.copy(command = changed)))
        assertFalse(session.admitTerminal(second, denied.copy(status = CommandStatus.SUCCEEDED)))
        assertTrue(session.admitTerminal(second, denied))
        assertFalse(session.admitTerminal(second, denied))
        assertFalse(session.admitOutcome(cmd))
    }

    @Test fun terminalFailureCannotSurviveScopeOrAccountInvalidation() {
        val session = SharedSession()
        session.switchAccount(alice)
        assertTrue(session.publish(session.beginRead(album)!!, snapshot()))
        val cmd = session.command(album, Kind.CLOSE, "close", "10", Payload())!!
        val request = session.reserveTerminal(cmd)!!
        val error = CommandOutcome(cmd, CommandStatus.ERROR, null)
        session.invalidate(album, Availability.OFFLINE)
        assertFalse(session.admitTerminal(request, error))
        val create = session.command(null, Kind.CREATE, "new", null, Payload(title = "New"))!!
        val pending = session.reserveTerminal(create)!!
        session.switchAccount(null)
        session.switchAccount(alice)
        assertFalse(session.admitTerminal(pending, CommandOutcome(create, CommandStatus.OFFLINE, null)))
        assertNull(session.reserveTerminal(create))
    }

    @Test fun terminalFailureAndOrdinaryAuthorityRemainSeparate() {
        val session = SharedSession()
        session.switchAccount(alice)
        val cmd = session.command(null, Kind.CREATE, "create-fenced", null, Payload(title = "Trips"))!!
        val request = session.reserveTerminal(cmd)!!
        val authority = Authority(alice, null, null, Role.NONMEMBER, null,
            providerAllows = true, authorizedPayload = cmd.payload)
        assertFalse(session.admitOutcome(cmd))
        assertEquals(Decision.ALLOW, session.authorize(cmd, authority))
        assertTrue(session.admitOutcome(cmd))
        assertFalse(session.admitTerminal(request, CommandOutcome(cmd, CommandStatus.SUCCEEDED, "11")))
    }

    @Test fun authorizedTerminalSuccessConsumesExactRequest() {
        val session = SharedSession()
        session.switchAccount(alice)
        val cmd = session.command(null, Kind.CREATE, "success-once", null, Payload(title = "Trips"))!!
        val first = session.reserveTerminal(cmd)!!
        val second = session.reserveTerminal(cmd)!!
        val authority = Authority(alice, null, null, Role.NONMEMBER, null,
            providerAllows = true, authorizedPayload = cmd.payload)
        val result = CommandOutcome(cmd, CommandStatus.SUCCEEDED, "11")
        assertFalse(session.admitAuthorized(second, result))
        assertEquals(Decision.ALLOW, session.authorize(cmd, authority))
        assertFalse(session.admitAuthorized(first, result))
        assertTrue(session.admitAuthorized(second, result))
        assertFalse(session.admitAuthorized(second, result))
    }

    @Test fun recoveredReceiptRequiresFreshPublishedScopeAndNeverSetsAllow() {
        val session = SharedSession()
        session.switchAccount(alice)
        val create = session.command(null, Kind.CREATE, "recover-create", null, Payload(title = "Trips"))!!
        val request = session.reserveTerminal(create)!!
        val recovered = CommandOutcome(create, CommandStatus.SUCCEEDED, "original")
        assertFalse(session.admitRecovered(request, recovered, album, "current"))
        assertTrue(session.publish(session.beginRead(album)!!, snapshot(revision = "current")))
        assertFalse(session.admitRecovered(request, recovered, album, "old"))
        assertFalse(session.admitRecovered(request, recovered, other, "current"))
        assertTrue(session.admitRecovered(request, recovered, album, "current"))
        assertFalse(session.admitOutcome(create))
        assertFalse(session.admitRecovered(request, recovered, album, "current"))
        val next = session.reserveTerminal(create)!!
        session.beginRead(album)
        assertFalse(session.admitRecovered(next, recovered, album, "current"))
    }

    @Test fun contributionRecoveryRequiresFreshScopeAndClearsPriorAuthority() {
        val session = SharedSession()
        session.switchAccount(alice)
        session.publish(session.beginRead(album)!!, snapshot())
        val original = session.command(album, Kind.CONTRIBUTE, "op", "10", Payload(listOf("one")))!!
        val late = session.reserveTerminal(original, "manifest")!!
        val authority = Authority(alice, album, "10", Role.OWNER, false, true, authorizedPayload = original.payload)
        assertEquals(Decision.ALLOW, session.authorize(original, authority, mapOf("one" to true)))
        session.invalidate(album, Availability.OFFLINE)
        assertNull(session.rebindContribution(original, "manifest"))
        session.publish(session.beginRead(album)!!, snapshot(revision = "11"))
        assertNull(session.reserveTerminal(original, "manifest"))
        assertNull(session.rebindContribution(original.copy(expectedRevision = "11"), "manifest"))
        assertNull(session.rebindContribution(original, "different"))
        val rebound = session.rebindContribution(original, "manifest")!!
        assertEquals("10", rebound.expectedRevision)
        assertFalse(session.admitOutcome(rebound))
        val fresh = session.reserveTerminal(rebound, "manifest")!!
        assertFalse(session.admitAuthorized(late, CommandOutcome(original, CommandStatus.SUCCEEDED, "11")))
        val outcome = CommandOutcome(rebound, CommandStatus.SUCCEEDED, "11")
        assertFalse(session.admitAuthorized(fresh, outcome))
        assertTrue(session.admitRecovered(fresh, outcome, album, "11"))
        assertFalse(session.admitRecovered(fresh, outcome, album, "11"))
        assertFalse(session.admitOutcome(rebound))
        session.switchAccount(bob)
        assertNull(session.rebindContribution(original, "manifest"))
    }
}
