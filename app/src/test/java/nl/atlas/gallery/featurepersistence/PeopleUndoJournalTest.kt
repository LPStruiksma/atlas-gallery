package nl.atlas.gallery.featurepersistence

import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.personPageFacts
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1750: pure JVM proof of exact inverse, small persistent payload and reload. */
class PeopleUndoJournalTest {
    private val ada = PersonKey("synthetic-ada")
    private val bo = PersonKey("synthetic-bo")
    private fun faceId(n: Int) = NativeFaceObservationId(n.toString(16).padStart(32, '0'))
    private fun face(n: Int, x: Float, y: Float) =
        FaceEmbedding(faceId(n), "synthetic-v1", floatArrayOf(x, y))

    /** Five confirmed photos belonging to Ada, two to Bo, one unnamed. */
    private fun people(): PeopleClusterReviewState {
        var state = PeopleClusterReviewState("epoch-1", "epoch-1|people-review:8",
            FaceClusterer.update(
                FaceClusterState.empty("synthetic-v1", 2, ClusterPolicy.SFACE_CONSERVATIVE),
                add = (1..5).map { face(it, 1f, 0f) } +
                    listOf(face(6, 0f, 1f), face(7, 0f, 1f), face(8, -1f, 0f))))
        for ((n, person, name) in listOf(Triple(1, ada, "Ada"), Triple(6, bo, "Bo"))) {
            val group = state.clusters.unknownClusters.first { faceId(n) in it.members }
            state = requireNotNull(reviewPeopleCluster(state,
                PeopleReviewAction.NameCluster(group.id, person, name)))
        }
        return state.copy(undoHistory = emptyList())
    }

    private fun apply(before: PeopleClusterReviewState, action: PeopleReviewAction) =
        requireNotNull(reviewPeopleCluster(before, action))
            .copy(undoHistory = emptyList())

    private fun inverse(
        before: PeopleClusterReviewState, action: PeopleReviewAction
    ): PeopleClusterReviewState {
        val after = apply(before, action)
        val delta = requireNotNull(PeopleUndoJournal.capture(before, after, action))
        val encoded = PeopleUndoJournal.encode(delta)
        val persisted = PeopleUndoJournal.decode(encoded)
        assertEquals("the delta must survive persisted serialization", delta, persisted)
        assertTrue("inverse stores only changed metadata", encoded.size < 15_000)
        val coldState = after.copy(sourceGeneration = "epoch-1|people-review:9",
            undoHistory = emptyList()) // simulate reconstructing a cold host cache
        val restored = requireNotNull(PeopleUndoJournal.restore(coldState, persisted))
        assertEquals(before.names, restored.names)
        assertEquals(before.hidden, restored.hidden)
        assertEquals(before.clusters.reviews, restored.clusters.reviews)
        assertEquals(before.clusters.reviews.confirmed.size,
            restored.clusters.reviews.confirmed.size)
        return restored
    }

    @Test fun removeExactlyTwoRestoresBothMembershipsAndCount() {
        val original = people()
        val before = requireNotNull(personPageFacts(original, PersonPageTarget.Named(ada)))
        assertEquals(5, before.faces.size)
        val removed = setOf(faceId(2), faceId(3))
        val action = PeopleReviewAction.SplitPerson(ada, removed)
        val after = apply(original, action)
        assertEquals(3, personPageFacts(after, PersonPageTarget.Named(ada))!!.faces.size)
        assertTrue(removed.none { it in after.clusters.reviews.confirmed })
        val restored = inverse(original, action)
        assertEquals(5, personPageFacts(restored, PersonPageTarget.Named(ada))!!.faces.size)
        assertTrue(removed.all { restored.clusters.reviews.confirmed[it] == ada })
    }

    @Test fun hideAndShowRestoreOnlyTheLastVisibilityWrite() {
        val original = people()
        val hidden = apply(original, PeopleReviewAction.SetPersonHidden(ada, true))
        assertEquals(original.hidden, inverse(original,
            PeopleReviewAction.SetPersonHidden(ada, true)).hidden)
        assertEquals(hidden.hidden, inverse(hidden,
            PeopleReviewAction.SetPersonHidden(ada, false)).hidden)
        assertNull(reviewPeopleCluster(hidden, PeopleReviewAction.SetPersonHidden(ada, true)))
        assertNull(reviewPeopleCluster(original, PeopleReviewAction.SetPersonHidden(ada, false)))
    }

    @Test fun firstNameUndoRestoresGenuinelyUnnamedCluster() {
        val original = people()
        val unnamed = original.clusters.unknownClusters.single()
        val cy = PersonKey("synthetic-cy")
        val restored = inverse(original,
            PeopleReviewAction.NameCluster(unnamed.id, cy, "Cy"))
        assertFalse(cy in restored.names)
        assertFalse(cy in restored.clusters.reviews.confirmed.values)
        assertTrue(restored.clusters.unknownClusters.any { faceId(8) in it.members })
    }

    @Test fun renameUndoReturnsTheExactOldName() {
        val original = people()
        val restored = inverse(original,
            PeopleReviewAction.RenamePerson(ada, "Ada Lovelace"))
        assertEquals("Ada", restored.names[ada])
    }

    @Test fun oneFaceUnassignCanBeRestored() {
        val original = people()
        val restored = inverse(original, PeopleReviewAction.UnassignFace(faceId(2)))
        assertEquals(ada, restored.clusters.reviews.confirmed[faceId(2)])
    }

    @Test fun unsupportedCommandsCannotAdvertiseUndo() {
        val original = people()
        val merged = apply(original, PeopleReviewAction.MergePeople(ada, bo))
        assertNull(PeopleUndoJournal.capture(original, merged,
            PeopleReviewAction.MergePeople(ada, bo)))
        assertFalse(PeopleUndoJournal.supported(PeopleReviewAction.Undo))
    }

    @Test fun staleReplacementAndChangedRowsRefuseInsteadOfReplaying() {
        val original = people()
        val rename = PeopleReviewAction.RenamePerson(ada, "Ada Two")
        val after = apply(original, rename)
        val delta = requireNotNull(PeopleUndoJournal.capture(original, after, rename))
        val newer = apply(after, PeopleReviewAction.RenamePerson(ada, "Ada Three"))
        assertNull("an unrelated later rename must not be reverted",
            PeopleUndoJournal.restore(newer, delta))
        val replaced = after.copy(names = after.names + (ada to "Unexpected"))
        assertNull(PeopleUndoJournal.restore(replaced, delta))
        assertEquals("Ada", requireNotNull(PeopleUndoJournal.restore(after, delta)).names[ada])
    }

    @Test fun malformedOrUnknownJournalVersionCannotBecomeAnUndo() {
        val original = people()
        val next = apply(original, PeopleReviewAction.RenamePerson(ada, "A"))
        val encoded = PeopleUndoJournal.encode(
            requireNotNull(PeopleUndoJournal.capture(original, next,
                PeopleReviewAction.RenamePerson(ada, "A"))))
        val wrongVersion = encoded.copyOf().apply { this[3] = 2 }
        try {
            PeopleUndoJournal.decode(wrongVersion)
            throw AssertionError("unknown version accepted")
        } catch (_: IllegalArgumentException) { }
        assertNotNull(PeopleUndoJournal.decode(encoded))
    }

    /** The bytes a build from before splits (#233) wrote for this change, spelled out field by field. */
    @Test fun journalsStoredBeforeSplitsStayReadable() {
        val original = people()
        val action = PeopleReviewAction.UnassignFace(faceId(2))
        val delta = requireNotNull(PeopleUndoJournal.capture(original, apply(original, action), action))
        val stored = java.io.ByteArrayOutputStream().also { bytes ->
            java.io.DataOutputStream(bytes).use { out ->
                fun none(sets: Int) = repeat(sets * 2) { out.writeInt(0) } // removed and added
                out.writeInt(1)
                out.writeInt(1) // confirmed: one face, Ada before and nobody after
                out.writeUTF(faceId(2).localHex)
                out.writeBoolean(true); out.writeUTF(ada.value); out.writeBoolean(false)
                none(1) // cannot-link
                out.writeInt(0); out.writeInt(1) // rejected: one added
                out.writeUTF(faceId(2).localHex); out.writeUTF(ada.value)
                none(2) // same person, not one person
                out.writeInt(0) // names
                none(1) // hidden
            }
        }.toByteArray()
        assertEquals(delta, PeopleUndoJournal.decode(stored))
        assertTrue("and that is still what is written without a split",
            stored.contentEquals(PeopleUndoJournal.encode(delta)))
        assertEquals(original.clusters.reviews, requireNotNull(PeopleUndoJournal.restore(
            apply(original, action), PeopleUndoJournal.decode(stored))).clusters.reviews)
    }

    /** An ordinary change drops the chosen cover too; its Undo still works the groups out again (#233). */
    @Test fun aDroppedCoverDoesNotMeanTheGroupsWereRecorded() {
        fun turned(n: Int, degrees: Double) = Math.toRadians(degrees).let {
            face(n, Math.cos(it).toFloat(), Math.sin(it).toFloat()) }
        // Face 5 looks like the two strangers, and like Ada once face 4 is no longer hers.
        val original = PeopleClusterReviewState("epoch-1", "epoch-1|people-review:8", FaceClusterer.update(
            FaceClusterState.empty("synthetic-v1", 2, ClusterPolicy.SFACE_MEASURED.copy(metric = null)),
            add = (1..3).map { turned(it, 0.0) } + turned(4, 150.0) + turned(5, 55.0) +
                turned(6, 75.0) + turned(7, 75.0),
            reviews = ClusterReviewFacts(confirmed = (1..4).associate { faceId(it) to ada })),
            names = mapOf(ada to "Ada"))
        val strangers = listOf(faceId(5), faceId(6), faceId(7))
        assertEquals(listOf(strangers), original.clusters.unknownClusters.map { it.members })
        val action = PeopleReviewAction.UnassignFace(faceId(4))
        val after = apply(original, action)
        assertTrue(faceId(5) in after.clusters.matched)
        val delta = requireNotNull(PeopleUndoJournal.capture(original, after, action))
        for (covers in listOf(emptyMap(), mapOf(ada.value to faceId(4).localHex))) {
            val restored = requireNotNull(PeopleUndoJournal.restore(after,
                PeopleUndoJournal.decode(PeopleUndoJournal.encode(delta.copy(covers = covers)))))
            assertEquals("$covers", listOf(strangers), restored.clusters.unknownClusters.map { it.members })
            assertTrue(restored.clusters.matched.isEmpty())
        }
    }

    @Test fun theSplitFormatRoundTripsAndABrokenOneIsRefused() {
        val delta = PeopleUndoDelta(PeopleUndoMapDelta.NONE,
            PeopleUndoSetDelta(emptySet(), setOf("a" to "b")), PeopleUndoSetDelta(emptySet(), emptySet()),
            PeopleUndoSetDelta(emptySet(), emptySet()), PeopleUndoSetDelta(setOf("a" to "f"), emptySet()),
            PeopleUndoMapDelta.NONE, PeopleUndoSetDelta(emptySet(), emptySet()),
            placed = PeopleUndoMapDelta(mapOf("a" to null, "b" to "p"), mapOf("a" to "", "b" to null)),
            groups = PeopleUndoMapDelta(mapOf("a" to "a"), mapOf("a" to "b")), covers = mapOf("p" to "a"),
            splitApart = PeopleUndoSetDelta(setOf("a" to "b"), setOf("c" to "d")))
        val encoded = PeopleUndoJournal.encode(delta)
        assertEquals(2, encoded[3].toInt())
        assertEquals(delta, PeopleUndoJournal.decode(encoded))
        for (broken in listOf(encoded.copyOf(encoded.size - 1), encoded + 0,
            encoded.copyOf().apply { this[3] = 3 })) {
            assertTrue(runCatching { PeopleUndoJournal.decode(broken) }.exceptionOrNull()
                is IllegalArgumentException)
        }
    }

    /** #2343: a name ends the ignoring of a group, and its Undo brings that back, also after a restart. */
    @Test fun undoOfANameIgnoresTheSameFacesAgain() {
        val before = people().copy(ignoredFaces = setOf(faceId(8)))
        val group = before.clusters.unknownClusters.single()
        val restored = inverse(before, PeopleReviewAction.NameCluster(group.id, PersonKey("synthetic-cas"), "Cas"))
        assertEquals(before.ignoredFaces, restored.ignoredFaces)
        assertEquals(before.ignoredGroups, restored.ignoredGroups)
        // Only such a write needs the newer format.
        val rename = PeopleReviewAction.RenamePerson(ada, "Ada B")
        val after = apply(before, rename)
        assertEquals(1, requireNotNull(PeopleUndoJournal.capture(before, after, rename)).version)
        assertEquals(before.ignoredFaces, after.ignoredFaces)
    }
}
