package nl.atlas.gallery.featurepeople.splitcommit

import android.app.Application
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.PeopleOptIn
import nl.atlas.gallery.PeopleOptInMemory
import nl.atlas.gallery.PeoplePowerState
import nl.atlas.gallery.PeopleReviewOutcome
import nl.atlas.gallery.PeopleScanScheduling
import nl.atlas.gallery.PublishedFaceScope
import nl.atlas.gallery.PublishedVisualScope
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.SFaceMetricData
import nl.atlas.gallery.featurepeople.groups.DeclinedAssociations
import nl.atlas.gallery.featurepeople.groups.PersonGroupFileStore
import nl.atlas.gallery.featurepeople.groups.PersonGroupHolder
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepeople.splitinput.SplitSubject
import nl.atlas.gallery.featurepeople.splitplan.SplitAcceptanceGroup
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeople.identity.ReviewTap
import nl.atlas.gallery.featurepeople.identity.TapCount
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.NativePeopleNamesBackupCodec
import nl.atlas.gallery.featurepersistence.PendingPeopleUndo
import nl.atlas.gallery.featurepersistence.PeopleUndoMapDelta
import nl.atlas.gallery.featurepersistence.PeopleUndoSetDelta
import nl.atlas.gallery.featurepersistence.PeopleUndoDelta
import nl.atlas.gallery.featurepersistence.PeopleUndoToken
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * SPLIT-2A (#233): an accepted split through the app's own host, real SQLite
 * and a real reopen. Every photo holds one invented face; unless a test says
 * otherwise all of them have the same direction, so nothing but the stored
 * decision tells the people apart.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SplitCommitHostTest {
    private val memory = object : PeopleOptInMemory {
        var optIn: PeopleOptIn? = null
        var published: PublishedFaceScope? = null
        override fun load() = optIn
        override fun save(value: PeopleOptIn?) { optIn = value }
        override fun loadVisual() = false
        override fun saveVisual(enabled: Boolean) = Unit
        override fun loadPublished() = published
        override fun savePublished(value: PublishedFaceScope?) { published = value }
        override fun loadPublishedVisual(): PublishedVisualScope? = null
        override fun savePublishedVisual(value: PublishedVisualScope?) = Unit
    }
    private var granted: () -> Boolean = { true }
    private var store = FaceIndexStore(RuntimeEnvironment.getApplication())
    private var host = newHost()
    private val ada = PersonKey("synthetic-ada")
    private val photos = (1L..8L).map(::photo)

    private fun groupsFile() = PersonGroupFileStore.inFilesDir(RuntimeEnvironment.getApplication().filesDir)
    /** As the app reads it after a start. */
    private fun declined() = DeclinedAssociations.inFilesDir(RuntimeEnvironment.getApplication().filesDir) { what, error ->
        throw AssertionError(what, error) }
    private fun newHost() = PeopleDiscoveryHost(
        store = store,
        personGroups = PersonGroupHolder(groupsFile()),
        declinedAssociations = declined(),
        photoGrantCurrent = { granted() },
        photoGrantToken = { "synthetic-full-grant" },
        optInMemory = memory,
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })

    @After fun cleanup() {
        granted = { true }
        host.pause()
        PeopleScanWorkRuntime.clear()
        store.close()
    }

    /** The process ends and the app opens again on [visible]; the faces of any other photo go. */
    private fun restart(visible: List<FaceVisibleMedia> = photos) {
        PeopleScanWorkRuntime.clear()
        store.close()
        store = FaceIndexStore(RuntimeEnvironment.getApplication())
        host = newHost()
        host.onGalleryPublication("gallery-after-restart") { visible }
    }

    private fun photo(id: Long) = FaceVisibleMedia(
        uri = "content://media/external_primary/images/media/$id",
        volumeName = "external_primary", isVideo = false, id = id,
        providerVersion = "synthetic-provider", generationModified = 10 + id,
        sizeBytes = 1_000L + id, modifiedAtSeconds = 1_700_000_000L + id, editorRevision = 0L,
        widthPixels = 480, heightPixels = 480, orientationDegrees = 0)

    private val sameLook = FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f }

    /** Finds one face that looks like [look] in every photo not read yet, and groups again. */
    private fun scan(look: FloatArray = sameLook) {
        val epoch = epoch()
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(look),
                SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
    }

    /**
     * Invented faces that are compared as exactly the directions asked for.
     * Grouping first takes the average face away and counts closeness to
     * crowded regions against a face, so these add that average back and stand
     * square to it and to every such region.
     */
    private val looks by lazy {
        val size = SFaceMetricData.DIMENSION
        val data = java.nio.ByteBuffer.wrap(java.util.Base64.getDecoder().decode(SFaceMetricData.BASE64))
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val average = DoubleArray(size) { data.float.toDouble() }
        repeat(SFaceMetricData.PROTOTYPES) { data.float }
        val crowded = List(SFaceMetricData.PROTOTYPES) { DoubleArray(size) { data.get().toDouble() } }
        fun dot(a: DoubleArray, b: DoubleArray) = a.indices.sumOf { a[it] * b[it] }
        val square = ArrayList<DoubleArray>()
        for (next in listOf(average) + crowded + List(3) { axis -> DoubleArray(size) { if (it == axis) 1.0 else 0.0 } }) {
            val rest = next.copyOf()
            for (done in square) dot(rest, done).let { d -> for (i in rest.indices) rest[i] -= d * done[i] }
            val length = Math.sqrt(dot(rest, rest))
            check(length > 1e-3) { "not a new direction: $length" }
            square += DoubleArray(size) { rest[it] / length }
        }
        val axes = square.takeLast(3)
        val reach = Math.sqrt(1 - dot(average, average))
        fun(x: Double, y: Double, z: Double): FloatArray {
            check(Math.abs(x * x + y * y + z * z - 1) < 1e-6) { "not a direction: $x $y $z" }
            return FloatArray(size) {
                (average[it] + reach * (x * axes[0][it] + y * axes[1][it] + z * axes[2][it])).toFloat() }
        }
    }

    private fun epoch() = requireNotNull(store.activeEpoch())
    private fun review() = requireNotNull(host.reviewState(epoch()))
    private fun send(action: PeopleReviewAction, state: PeopleClusterReviewState = review()) =
        host.reviewWithResult(PeopleClusterReviewCommand(state, action))
    private fun accepted(outcome: PeopleReviewOutcome): PeopleReviewOutcome.Accepted {
        assertTrue("$outcome", outcome is PeopleReviewOutcome.Accepted)
        return outcome as PeopleReviewOutcome.Accepted
    }
    private fun refused(outcome: PeopleReviewOutcome): PeopleReviewOutcome.Refused {
        assertTrue("$outcome", outcome is PeopleReviewOutcome.Refused)
        return outcome as PeopleReviewOutcome.Refused
    }
    private fun facesOf(subject: SplitSubject) =
        SplitCommit.sourceFaces(review().clusters, subject).sortedBy { it.localHex }
    private fun groups() = review().clusters.unknownClusters.map { it.members.toSet() }.toSet()

    /** Eight photos, one group; six faces confirmed as Ada and two the app adds by itself when [named]. */
    private fun seed(named: Boolean): SplitSubject {
        host.start("gallery-1", photos.take(if (named) 6 else 8))
        scan()
        val group = review().clusters.unknownClusters.single()
        if (!named) return SplitSubject.Unnamed(group.id)
        accepted(send(PeopleReviewAction.NameCluster(group.id, ada, "Ada")))
        host.onGalleryPublication("gallery-2") { photos }
        scan()
        assertEquals(2, review().clusters.matched.size)
        return SplitSubject.Named(ada)
    }

    private fun split(
        subject: SplitSubject, groups: List<List<NativeFaceObservationId>>,
        unsure: List<NativeFaceObservationId> = emptyList(), state: PeopleClusterReviewState = review()
    ) = PeopleReviewAction.AcceptSplit(subject, SplitCommit.approval(state.clusters,
        state.sourceGeneration, subject, groups.mapIndexed { i, faces ->
            SplitAcceptanceGroup("group-$i", faces, faces.take(2)) }, unsure, true))

    /** Ada keeps five of her faces, one confirmed and one added face leave, one added face is Unsure. */
    private fun namedSplit(): PeopleReviewAction.AcceptSplit {
        val confirmed = review().clusters.reviews.confirmed.keys.sortedBy { it.localHex }
        val added = review().clusters.matched.keys.sortedBy { it.localHex }
        return split(SplitSubject.Named(ada), listOf(confirmed.take(5), listOf(confirmed[5], added[0])),
            listOf(added[1]))
    }

    private fun rows(table: String, columns: String): List<String> =
        store.readableDatabase.rawQuery("SELECT $columns FROM $table ORDER BY 1,2", null).use { c ->
            buildList { while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") {
                c.getString(it) ?: "null" }) }
        }
    /** Everything a review may change, as stored. Not the review number, tally or journal. */
    private fun people() = mapOf(
        "people_names" to "person_key,name", "people_hidden" to "person_key,1",
        "people_confirmed" to "face_uid,person_key", "people_cannot_link" to "face_a,face_b",
        "people_rejected" to "face_uid,person_key", "people_same_unknown" to "face_a,face_b",
        "people_mixed_group" to "anchor_uid,fingerprint", "people_split_placed" to "face_uid,person_key",
        "people_split_apart" to "face_a,face_b", "cluster_members" to "face_uid,anchor_uid", "people_matched" to "face_uid,person_key",
        "people_home" to "person_key,name,face_count", "people_cover_override" to "person_key,face_uid"
    ).mapValues { (table, columns) -> rows(table, columns) }
    private fun everythingElse() = mapOf(
        "people_review_generation" to "singleton,revision", "people_review_tally" to "kind,taps,faces",
        "people_undo_journal" to "singleton,generation,operation_id,hex(delta)"
    ).mapValues { (table, columns) -> rows(table, columns) }
    /** What describes the photos and the faces found in them. */
    private fun photoRows() = mapOf("catalog" to "media_key,revision,state,attempts",
        "faces" to "face_uid,media_key,ordinal,l,t,r,b", "embeddings" to "face_uid,source_revision,hex(vector)")
        .mapValues { (table, columns) -> rows(table, columns) }

    private fun assertSplitOfAda(action: PeopleReviewAction.AcceptSplit) {
        val (kept, left) = action.approval.groups.map { it.members.toSet() }
        val state = review()
        assertEquals("Ada", state.names[ada])
        assertEquals(1, state.names.size)
        assertEquals(kept, state.clusters.reviews.confirmed.keys)
        assertEquals("Unsure stays with Ada", kept + action.approval.unsure,
            SplitCommit.sourceFaces(state.clusters, SplitSubject.Named(ada)))
        assertEquals(setOf(left), groups())
        assertEquals(left, state.clusters.reviews.rejectedPeople.map { it.observation }.toSet())
        assertEquals(4, state.clusters.reviews.cannotLink.size)
        assertEquals(state.clusters.reviews.cannotLink, state.clusters.reviews.splitApart)
    }

    @Test fun oneSplitIsOneStoredChangeWithOneUndoAlsoAfterRestarts() {
        seed(named = true)
        accepted(send(PeopleReviewAction.MarkMixedSides(setOf(PersonPageTarget.Named(ada)))))
        val before = people()
        val photosBefore = photoRows()
        assertEquals(1, before.getValue("people_mixed_group").size)
        val action = namedSplit()
        val token = requireNotNull(accepted(send(action)).undo)
        assertSplitOfAda(action)
        assertTrue("the mark is answered", people().getValue("people_mixed_group").isEmpty())
        assertEquals(TapCount(1, 2), store.peopleReviewTally(epoch())!![ReviewTap.TAKEN_OUT])
        val after = people()

        restart()
        assertEquals(after, people())
        assertSplitOfAda(action)
        assertEquals("the one Undo is still offered", token, host.availableReviewUndo(epoch()))
        accepted(host.undoReview(token))
        assertEquals("names, facts, groups and the mark as before the split", before, people())
        assertEquals(TapCount(0, 0), store.peopleReviewTally(epoch())!![ReviewTap.TAKEN_OUT])
        assertEquals("UNDO_EXPIRED", refused(host.undoReview(token)).code)
        assertEquals(before, people())

        restart()
        assertEquals(before, people())
        assertNull(host.availableReviewUndo(epoch()))
        assertEquals("UNDO_EXPIRED", refused(host.undoReview(token)).code)
        assertEquals("no photo, face or vector row changed", photosBefore, photoRows())
    }

    @Test fun anUnnamedGroupBecomesThreePeopleAndOneAgain() {
        val source = seed(named = false)
        val faces = facesOf(source)
        val before = people()
        val parts = (0..2).map { part -> faces.filterIndexed { i, _ -> i < 6 && i % 3 == part } }
        val token = requireNotNull(accepted(send(split(source, parts, faces.drop(6)))).undo)
        val expected = (parts.map { it.toSet() } + listOf(faces.drop(6).toSet())).toSet()
        assertEquals(expected, groups())
        assertTrue(review().names.isEmpty())
        assertEquals("four facts for each two of the three groups", 12,
            review().clusters.reviews.cannotLink.size)
        restart()
        assertEquals(expected, groups())
        accepted(host.undoReview(token))
        assertEquals(before, people())
        assertEquals(setOf(faces.toSet()), groups())
    }

    @Test fun newPhotosDoNotMergeTheGroupsAgain() {
        seed(named = true)
        val action = namedSplit()
        val token = requireNotNull(accepted(send(action)).undo)
        val (kept, left) = action.approval.groups.map { it.members.toSet() }
        host.onGalleryPublication("gallery-3") { photos + (20L..25L).map(::photo) }
        scan()
        val state = review()
        assertEquals(14, state.clusters.faceCount)
        assertEquals(kept, state.clusters.reviews.confirmed.keys)
        val shown = SplitCommit.sourceFaces(state.clusters, SplitSubject.Named(ada))
        assertTrue("Unsure is still Ada's", shown.containsAll(kept + action.approval.unsure))
        assertTrue("a released face came back", left.none { it in shown })
        assertEquals("the other person is still one group", 1,
            left.map { requireNotNull(state.clusters.clusterOf(it)) }.toSet().size)
        assertTrue("the photo list changed, so the old Undo is refused",
            host.undoReview(token) is PeopleReviewOutcome.Refused)
    }

    @Test fun aFailureAnywhereInTheWriteLeavesNothingBehind() {
        seed(named = true)
        accepted(send(PeopleReviewAction.MarkMixedSides(setOf(PersonPageTarget.Named(ada)))))
        val action = namedSplit()
        val state = review()
        val before = people() + everythingElse()
        // In the order the transaction reaches them, first to last.
        for (step in listOf("DELETE ON people_confirmed", "INSERT ON people_cannot_link",
            "INSERT ON people_rejected", "DELETE ON people_mixed_group", "INSERT ON people_split_placed",
            "INSERT ON people_split_apart", "INSERT ON cluster_members", "DELETE ON people_matched", "UPDATE ON people_review_generation",
            "INSERT ON people_home", "INSERT ON people_undo_journal")) {
            store.writableDatabase.execSQL("CREATE TEMP TRIGGER split_fail BEFORE $step " +
                "BEGIN SELECT RAISE(ABORT, 'synthetic failure at $step'); END")
            val outcome = refused(send(action, state))
            store.writableDatabase.execSQL("DROP TRIGGER split_fail")
            assertEquals(step, "COMMIT_EXCEPTION", outcome.code)
            assertTrue("$step lost its reason: ${outcome.detail}",
                outcome.detail.contains("synthetic failure at $step") &&
                    outcome.detail.contains(outcome.error!!.javaClass.name))
            assertEquals("$step left a part of the split", before, people() + everythingElse())
        }
        // A write that is silently dropped is a failure too.
        store.writableDatabase.execSQL("CREATE TEMP TRIGGER split_skip BEFORE INSERT ON people_split_placed " +
            "BEGIN SELECT RAISE(IGNORE); END")
        assertEquals("COMMIT_EXCEPTION", refused(send(action, state)).code)
        store.writableDatabase.execSQL("DROP TRIGGER split_skip")
        assertEquals(before, people() + everythingElse())

        accepted(send(action, state))
        assertSplitOfAda(action)
    }

    @Test fun aFailedUndoKeepsTheSplitAndCanBeTriedAgain() {
        seed(named = true)
        val before = people()
        val token = requireNotNull(accepted(send(namedSplit())).undo)
        val split = people() + everythingElse()
        store.writableDatabase.execSQL("CREATE TEMP TRIGGER undo_fail BEFORE DELETE ON people_rejected " +
            "BEGIN SELECT RAISE(ABORT, 'synthetic undo failure'); END")
        val outcome = refused(host.undoReview(token))
        store.writableDatabase.execSQL("DROP TRIGGER undo_fail")
        assertEquals("UNDO_COMMIT_EXCEPTION", outcome.code)
        assertTrue(outcome.detail, outcome.detail.contains("synthetic undo failure"))
        assertEquals(split, people() + everythingElse())
        accepted(host.undoReview(token))
        assertEquals(before, people())
    }

    @Test fun aStaleSourceIsRefusedWithItsReason() {
        seed(named = true)
        val old = review()
        val action = namedSplit()
        accepted(send(PeopleReviewAction.RenamePerson(ada, "Ada Two")))
        val now = people() + everythingElse()
        assertEquals("the page still shows the older People", "STALE_SNAPSHOT", refused(send(action, old)).code)
        val stale = refused(send(action))
        assertEquals("SPLIT_STALE_SOURCE", stale.code)
        assertTrue(stale.detail, stale.detail.contains(old.sourceGeneration) &&
            stale.detail.contains(review().sourceGeneration))
        assertEquals(now, people() + everythingElse())

        // The store moved on without this host.
        val state = review()
        val current = namedSplit()
        assertTrue(store.setPersonCoverOverride(epoch(), ada, null))
        val moved = people() + everythingElse()
        val behind = refused(send(current, state))
        assertEquals("COMMIT_STALE", behind.code)
        val generations = Regex("people-review:\\d+").findAll(behind.detail).map { it.value }.toList()
        assertEquals("${behind.detail} names both", 2, generations.toSet().size)
        assertEquals(moved, people() + everythingElse())
    }

    @Test fun lostAccessIsRefusedWithItsReason() {
        seed(named = true)
        val state = review()
        val action = namedSplit()
        val before = people() + everythingElse()
        granted = { false }
        val lost = refused(send(action, state))
        assertEquals("SCOPE_REPLACED", lost.code)
        assertTrue(lost.detail, lost.detail.contains("photo access is not granted now"))
        // Access goes while the split is being worked out.
        var asked = 0
        granted = { asked++ == 0 }
        val during = refused(send(action, state))
        granted = { true }
        assertEquals("SCOPE_REPLACED", during.code)
        assertTrue("asked again before the write", asked >= 2)
        assertEquals(before, people() + everythingElse())
        store.invalidatePermissionScope()
        assertEquals("COMMIT_STALE", refused(send(action, state)).code)
    }

    @Test fun anEditedApprovalIsRefusedWithItsReason() {
        seed(named = true)
        val good = namedSplit()
        val before = people() + everythingElse()
        val swapped = good.copy(approval = good.approval.copy(groups = good.approval.groups.reversed()
            .mapIndexed { i, g -> g.copy(members = g.members + good.approval.groups[i].members.take(1)) }))
        val outcome = refused(send(swapped))
        assertEquals("SPLIT_DUPLICATE_FACE", outcome.code)
        assertTrue(outcome.detail, outcome.detail.contains("group sizes"))
        assertEquals(before, people() + everythingElse())
    }

    @Test fun theChosenCoverComesBackWithUndo() {
        seed(named = true)
        val action = namedSplit()
        val leaving = action.approval.groups[1].members[0]
        assertTrue(store.setPersonCoverOverride(epoch(), ada, leaving.localHex))
        val before = people()
        assertEquals(1, before.getValue("people_cover_override").size)
        val token = requireNotNull(accepted(send(namedSplit())).undo)
        assertNull("the cover left with its face", store.personCoverOverride(epoch(), ada))
        restart()
        accepted(host.undoReview(token))
        assertEquals(leaving.localHex, store.personCoverOverride(epoch(), ada))
        assertEquals(before, people())
    }

    @Test fun undoOfNamingASplitGroupGivesThatGroupBack() {
        val source = seed(named = false)
        val faces = facesOf(source)
        val parts = listOf(faces.filterIndexed { i, _ -> i % 2 == 0 }, faces.filterIndexed { i, _ -> i % 2 == 1 })
        val first = requireNotNull(accepted(send(split(source, parts))).undo)
        val before = people()
        val second = requireNotNull(accepted(send(PeopleReviewAction.NameCluster(
            requireNotNull(review().clusters.clusterOf(parts[1][0])), ada, "Ada"))).undo)
        assertEquals("only the last change can be undone", "UNDO_REPLACED", refused(host.undoReview(first)).code)
        accepted(host.undoReview(second))
        assertEquals(before, people())
        assertEquals(parts.map { it.toSet() }.toSet(), groups())
    }

    @Test fun aStoreFromBeforeSplitsKeepsItsPeopleAndItsUndo() {
        seed(named = true)
        val before = people()
        val token = requireNotNull(accepted(send(PeopleReviewAction.RenamePerson(ada, "Ada Two"))).undo)
        assertTrue("a journal without split parts keeps the first format",
            rows("people_undo_journal", "singleton,hex(delta)").single().startsWith("1|00000001"))
        store.writableDatabase.execSQL("DROP TABLE people_split_placed")
        store.writableDatabase.execSQL("DROP TABLE people_split_apart")
        restart()
        assertEquals("Ada Two", review().names[ada])
        accepted(host.undoReview(token))
        assertEquals(before, people())
        accepted(send(namedSplit()))
        assertEquals(3, rows("people_split_placed", "face_uid,person_key").size)
        assertEquals(4, rows("people_split_apart", "face_a,face_b").size)
    }

    @Test fun aGroupGoesBackToThePersonWithOneExactUndo() {
        seed(named = true)
        val faces = review().clusters
        val confirmed = faces.reviews.confirmed.keys.sortedBy { it.localHex }
        val added = faces.matched.keys.sortedBy { it.localHex }
        // The split shows Ada by a face the app had added; that face must not leave her later.
        val kept = listOf(added[0]) + confirmed.take(5)
        val left = listOf(confirmed[5], added[1])
        accepted(send(split(SplitSubject.Named(ada), listOf(kept, left))))
        fun group() = requireNotNull(review().clusters.clusterOf(left[0]))
        /** [action] is stored and survives a restart with its Undo, which brings back every row. */
        fun thereAndBack(action: PeopleReviewAction, hers: Collection<NativeFaceObservationId>, there: () -> Unit = {}) {
            val before = people()
            val tally = store.peopleReviewTally(epoch())
            val token = requireNotNull(accepted(send(action)).undo)
            restart()
            there()
            assertEquals(hers.toSet(), facesOf(SplitSubject.Named(ada)).toSet())
            assertTrue("no \"not Ada\" fact is left on a face that is hers",
                review().clusters.reviews.rejectedPeople.none { it.observation in hers })
            assertEquals(token, host.availableReviewUndo(epoch()))
            accepted(host.undoReview(token))
            assertEquals(before, people())
            assertEquals("UNDO_EXPIRED", refused(host.undoReview(token)).code)
            assertEquals("the tap is not counted twice", tally!!.filterKeys { it != ReviewTap.UNDONE },
                store.peopleReviewTally(epoch())!!.filterKeys { it != ReviewTap.UNDONE }
                    .filter { (tap, count) -> tap in tally || count != TapCount(0, 0) })
        }
        thereAndBack(PeopleReviewAction.AssignCluster(group(), ada), kept + left)
        thereAndBack(PeopleReviewAction.ReassignFace(left[0], ada), kept + left[0])
        val eva = PersonKey("synthetic-eva")
        accepted(send(PeopleReviewAction.NameCluster(group(), eva, "Eva")))
        assertTrue(store.setPersonCoverOverride(epoch(), eva, left[1].localHex))
        accepted(send(PeopleReviewAction.SetPersonHidden(eva, true)))
        assertEquals(1, people().getValue("people_cover_override").size)
        // #1756: their labels go along and come back as well, also when Atlas was closed in between.
        val own = mapOf(eva.value to PersonGroups("Friend", setOf("Rowing")), ada.value to PersonGroups("Sister"))
        for ((person, labels) in own) host.setPersonGroups(PersonKey(person), PersonGroups(), labels)
        assertEquals(own, groupsFile().read().members)
        // #2548: so does what Atlas may not ask again.
        host.declineAssociation(eva, "University")
        host.declineAssociation(ada, "Work")
        fun nos() = listOf(eva, ada).map { declined().of(it.value) }
        thereAndBack(PeopleReviewAction.MergePeople(eva, ada), kept + left) {
            assertEquals(listOf(emptySet(), setOf("university", "work")), nos())
            assertEquals(mapOf(ada.value to PersonGroups("Sister", setOf("Rowing", "Friend"))), groupsFile().read().members)
        }
        assertEquals(own, groupsFile().read().members)
        assertEquals(listOf(setOf("university"), setOf("work")), nos())
        // For good this time, and Ada can be split once more.
        accepted(send(PeopleReviewAction.MergePeople(eva, ada)))
        host.onGalleryPublication("gallery-3") { photos + photo(20) }
        scan()
        assertEquals(9, facesOf(SplitSubject.Named(ada)).size)
        assertTrue(people().getValue("people_cannot_link").isEmpty())
        accepted(send(split(SplitSubject.Named(ada), listOf(confirmed + added[0],
            facesOf(SplitSubject.Named(ada)) - confirmed.toSet() - added[0]))))
    }

    @Test fun unsureFacesStayNobodysWithNewPhotosAndNames() {
        val faces = facesOf(seed(named = false))
        val unsure = faces.takeLast(2)
        accepted(send(split(SplitSubject.Unnamed(review().clusters.unknownClusters.single().id),
            listOf(faces.take(3), faces.subList(3, 6)), unsure)))
        val more = photos + photo(20)
        host.onGalleryPublication("gallery-2") { more }
        scan()
        restart(more)
        assertEquals(9, review().clusters.faceCount)
        fun groupOf(face: NativeFaceObservationId) = requireNotNull(review().clusters.clusterOf(face))
        assertEquals("the two groups and what is left", 3, faces.map(::groupOf).toSet().size)
        assertEquals(1, unsure.map(::groupOf).toSet().size)
        val before = people()
        val token = requireNotNull(accepted(send(
            PeopleReviewAction.NameCluster(groupOf(faces[0]), ada, "Ada"))).undo)
        val hers = facesOf(SplitSubject.Named(ada))
        assertTrue(hers.containsAll(faces.take(3)))
        assertTrue("an Unsure face got a name nobody gave it", unsure.none { it in hers })
        accepted(host.undoReview(token))
        assertEquals(before, people())
    }

    /**
     * The merge moves the lone face from "nobody's" to the person, which both
     * mean a group of its own, so the Undo holds no group at all. That says the
     * groups are as they were, not that they must be worked out again: the
     * other group has grown since, and would now take the lone face in.
     */
    @Test fun undoOfAMergeLeavesAFaceThatFitsBothPeopleAlone() {
        fun turned(degrees: Double) = Math.toRadians(degrees).let { looks(Math.cos(it), Math.sin(it), 0.0) }
        val between = Math.toRadians(30.0)
        var shown = photos.take(6)
        /** [count] more photos of somebody who looks like [look]; the faces found in them. */
        fun more(count: Int, look: FloatArray): Set<NativeFaceObservationId> {
            val old = review().clusters.faces.keys
            shown = shown + (1..count).map { photo(shown.size + it.toLong()) }
            host.onGalleryPublication("gallery-of-${shown.size}") { shown }
            scan(look)
            return review().clusters.faces.keys - old
        }
        host.start("gallery-1", shown)
        scan(turned(0.0))
        val adas = review().clusters.faces.keys.toSet()
        val evas = more(3, turned(60.0))
        accepted(send(PeopleReviewAction.NameCluster(review().clusters.unknownClusters.single().id, ada, "Ada")))
        accepted(send(split(SplitSubject.Named(ada), listOf(adas.toList(), evas.toList()))))
        val eva = PersonKey("synthetic-eva")
        accepted(send(PeopleReviewAction.NameCluster(
            requireNotNull(review().clusters.clusterOf(evas.first())), eva, "Eva")))
        // 0.40 like the lone face: too little for a group of two, enough for one of three.
        val stranger = looks(0.4 * Math.cos(between), 0.4 * Math.sin(between), Math.sqrt(1 - 0.16))
        val others = more(2, stranger)
        val lone = more(1, turned(30.0))
        val grown = others + more(1, stranger)
        assertEquals("it fits Ada and Eva, so it is nobody's", setOf(grown, lone), groups())
        val before = people()

        val token = requireNotNull(accepted(send(PeopleReviewAction.MergePeople(eva, ada))).undo)
        assertEquals("one person left, so it is hers", lone, review().clusters.matched.keys)
        assertEquals("no group changed", PeopleUndoMapDelta.NONE,
            requireNotNull(store.peopleUndo(epoch())).delta.groups)
        accepted(host.undoReview(token))
        assertEquals(setOf(grown, lone), groups())
        assertEquals(before, people())
    }

    private fun backup(grant: String = "gallery-2") = host.exportNamesBackup(grant)
    private fun import(bytes: ByteArray, grant: String = "gallery-2") =
        host.importNamesBackup(grant, bytes, NativePeopleNamesBackupCodec.checksum(bytes))

    /** Ada has exactly [hers], nothing stored says otherwise, also after a restart, and she can be split. */
    private fun assertAdaCanBeSplit(hers: Set<NativeFaceObservationId>) {
        fun check() {
            val state = review()
            assertEquals(hers, facesOf(SplitSubject.Named(ada)).toSet())
            val facts = state.clusters.reviews
            assertTrue("\"not Ada\" about a face of hers",
                facts.rejectedPeople.none { it.person == ada && it.observation in hers })
            assertTrue("\"not the same person\" about two faces of hers",
                facts.cannotLink.none { it.first in hers && it.second in hers })
            assertTrue(facts.cannotLink.containsAll(facts.splitApart))
            assertTrue("a confirmed face is also left somewhere by a split",
                facts.placed.keys.none { it in facts.confirmed })
        }
        check()
        restart()
        check()
        val (confirmed, added) = hers.sortedBy { it.localHex }
            .partition { it in review().clusters.reviews.confirmed }
        val token = requireNotNull(accepted(send(split(SplitSubject.Named(ada),
            listOf(confirmed.drop(2) + added, confirmed.take(2))))).undo)
        assertEquals(hers - confirmed.take(2).toSet(), facesOf(SplitSubject.Named(ada)).toSet())
        accepted(host.undoReview(token))
        check()
    }

    @Test fun aNamesBackupFromBeforeTheSplitGivesItsConfirmedFacesBackWhole() {
        seed(named = true)
        val beforeSplit = backup()
        val confirmed = review().clusters.reviews.confirmed.keys.sortedBy { it.localHex }
        val added = review().clusters.matched.keys.sortedBy { it.localHex }
        // The split shows Ada by a face the app had added; the import must not push that face out.
        accepted(send(split(SplitSubject.Named(ada), listOf(listOf(added[0]) + confirmed.take(5),
            listOf(confirmed[5], added[1])))))
        assertTrue(review().clusters.reviews.cannotLink.any { it.first == added[0] || it.second == added[0] })
        import(beforeSplit)
        assertEquals("Ada", review().names[ada])
        assertEquals(confirmed.toSet(), review().clusters.reviews.confirmed.keys)
        assertTrue("the backup says nothing about this face, so the split still holds",
            review().clusters.reviews.rejectedPeople.any { it.observation == added[1] })
        assertAdaCanBeSplit(confirmed.toSet() + added[0])
    }

    @Test fun aRestoredNameEndsAnOlderNotThisPersonGivenByHand() {
        seed(named = true)
        val old = backup()
        val confirmed = review().clusters.reviews.confirmed.keys.sortedBy { it.localHex }
        val everyone = facesOf(SplitSubject.Named(ada)).toSet()
        accepted(send(PeopleReviewAction.SplitPerson(ada, setOf(confirmed[0], confirmed[1]))))
        assertEquals(everyone - confirmed.take(2).toSet(), facesOf(SplitSubject.Named(ada)).toSet())
        import(old)
        assertAdaCanBeSplit(everyone)
    }

    @Test fun aBackupOfTheSplitDoesNotUndoTheAnswerThatTheyAreOnePerson() {
        seed(named = true)
        val confirmed = review().clusters.reviews.confirmed.keys.sortedBy { it.localHex }
        val added = review().clusters.matched.keys.sortedBy { it.localHex }
        val everyone = (confirmed + added).toSet()
        val left = listOf(confirmed[5], added[1])
        accepted(send(split(SplitSubject.Named(ada), listOf(listOf(added[0]) + confirmed.take(5), left))))
        val apart = backup()
        accepted(send(PeopleReviewAction.AssignCluster(
            requireNotNull(review().clusters.clusterOf(left[0])), ada)))
        import(apart)
        assertAdaCanBeSplit(everyone)

        // A face that a later split left with her counts the same as a confirmed one.
        val again = requireNotNull(accepted(send(split(SplitSubject.Named(ada),
            listOf(confirmed + added[1], listOf(added[0]))))).undo)
        val without = backup("gallery-after-restart")
        accepted(host.undoReview(again))
        accepted(send(split(SplitSubject.Named(ada),
            listOf(listOf(added[0]) + confirmed.take(5), left))))
        import(without, "gallery-after-restart")
        assertAdaCanBeSplit(everyone)
    }

    @Test fun anImportThatFailsHalfwayChangesNothing() {
        seed(named = true)
        val beforeSplit = backup()
        accepted(send(namedSplit()))
        val split = people() + everythingElse()
        for (step in listOf("people_confirmed", "people_rejected", "people_split_placed",
            "people_split_apart", "people_cannot_link")) {
            val change = if (step == "people_confirmed") "INSERT" else "DELETE"
            store.writableDatabase.execSQL("CREATE TEMP TRIGGER import_fail BEFORE $change ON $step " +
                "BEGIN SELECT RAISE(ABORT, 'synthetic failure at $step'); END")
            val error = runCatching { import(beforeSplit) }.exceptionOrNull()
            store.writableDatabase.execSQL("DROP TRIGGER import_fail")
            assertTrue("$step: $error", "$error".contains("synthetic failure at $step"))
            assertEquals(step, split, people() + everythingElse())
        }
    }

    @Test fun anUndoLargerThanOneCursorRowIsReadBack() {
        seed(named = true)
        val state = review()
        val many = (1..40_000).associate { n ->
            n.toString(16).padStart(32, '0') to (n + 1).toString(16).padStart(32, 'f') }
        val none = PeopleUndoSetDelta<Pair<String, String>>(emptySet(), emptySet())
        val delta = PeopleUndoDelta(PeopleUndoMapDelta.NONE, none, none, none, none,
            PeopleUndoMapDelta.NONE, PeopleUndoSetDelta(emptySet(), emptySet()),
            groups = PeopleUndoMapDelta(many, many.mapValues { null }))
        val generation = requireNotNull(store.commitPeopleReview(epoch(),
            state.sourceGeneration.substringAfter('|'), state.clusters, state.names, state.hidden,
            pendingUndo = PendingPeopleUndo("large", "AcceptSplit", delta, null)))
        val bytes = rows("people_undo_journal", "singleton,length(delta)").single().substringAfter('|').toInt()
        assertTrue("$bytes bytes is not more than a cursor row holds", bytes > 2 * 1024 * 1024)
        val stored = requireNotNull(store.peopleUndo(epoch()))
        assertEquals(PeopleUndoToken(epoch(), generation, "large"), stored.token)
        assertEquals(delta, stored.delta)
    }

    @Test fun aRestageDuringTheSplitDoesNotLoseIt() {
        seed(named = true)
        val old = epoch()
        val action = namedSplit()
        accepted(send(action))
        // Nothing reads People between the split and the change of the photo list.
        host.onGalleryPublication("gallery-3") { photos + photo(30) }
        assertNotEquals(old, epoch())
        assertNotNull(review())
        assertSplitOfAda(action)
    }
}
