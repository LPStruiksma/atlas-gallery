package nl.atlas.gallery.featureorganization

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1853: Rename folder runner outcomes against an in-memory MediaStore. */
class FolderRenameRunnerTest {
    private val source = AlbumBucketKey("external_primary", "Pictures/Trips/")
    private val destination = AlbumBucketKey("external_primary", "Pictures/Holidays/")

    /** Rows are uri → (path, name). [failUpdate]/[ignoreUpdate] model provider failures. */
    private class FakeStore(rows: Map<String, Pair<String, String>>) : FolderRenameStore {
        val rows = LinkedHashMap(rows)
        var scopeOverride: ((AlbumBucketKey) -> AlbumManageScope)? = null
        val failUpdate = HashSet<String>()
        val ignoreUpdate = HashSet<String>()
        val vanishAfterUpdate = HashSet<String>()
        val unreadable = HashSet<String>()
        val extraFolders = HashSet<AlbumBucketKey>()
        val updates = ArrayList<String>()

        override fun scope(bucket: AlbumBucketKey) = scopeOverride?.invoke(bucket) ?: AlbumManageScope(
            bucket, physical = true, complete = true, hasHiddenOrExcludedMembers = false,
            systemFolder = albumManageSystemFolder(bucket.relativePath))

        override fun members(bucket: AlbumBucketKey) = rows.filter { it.value.first == bucket.relativePath }
            .map { (uri, row) ->
                MediaRecord(uri.substringAfterLast('/').toLong(), uri, row.second, row.first,
                    100L, 0L, false, volumeName = bucket.volumeName)
            }

        override fun existingFolders(destination: AlbumBucketKey): Set<AlbumBucketKey> =
            (rows.values.map { AlbumBucketKey(destination.volumeName, it.first) } + extraFolders)
                .filter { it.relativePath.equals(destination.relativePath, ignoreCase = true) }.toSet()

        override fun namesIn(folder: AlbumBucketKey) =
            rows.values.filter { it.first == folder.relativePath }.map { it.second }.toSet()

        override fun applyRelativePath(uri: String, relativePath: String): Int {
            updates += uri
            if (uri in failUpdate) throw SecurityException("synthetic denial for $uri")
            if (uri in ignoreUpdate) return 0
            val row = rows[uri] ?: return 0
            rows[uri] = relativePath to row.second
            if (uri in vanishAfterUpdate) rows.remove(uri)
            return 1
        }

        override fun observe(uri: String): FolderRenameObservation? = rows[uri]?.let {
            FolderRenameObservation(it.first, it.second, uri !in unreadable,
                if (uri in unreadable) "java.io.FileNotFoundException: synthetic" else null)
        }
    }

    private fun uri(id: Int) = "content://media/external_primary/images/media/$id"

    private fun store(count: Int = 3) =
        FakeStore((1..count).associate { uri(it) to (source.relativePath to "IMG_$it.jpg") })

    private fun pendingFor(runner: FolderRenameRunner, name: String = "Holidays"): FolderRenamePending {
        val decision = runner.plan(source, name)
        return FolderRenamePending((decision as AlbumManageDecision.Accepted).plan, name, retry = false)
    }

    @Test fun allItemsMoveAndAreVerified() {
        val fake = store()
        val runner = FolderRenameRunner(fake)
        val pending = pendingFor(runner)
        assertEquals(destination, pending.destination)
        assertNull(runner.currentBeforeConsent(pending))
        val outcome = runner.onConsent(pending, resultOk = true) as FolderRenameConsentOutcome.Applied
        assertTrue(outcome.result.complete)
        assertEquals(3, outcome.result.moved)
        assertTrue(fake.rows.values.all { it.first == destination.relativePath })
        assertEquals("Renamed to Holidays", folderRenameMessage(outcome))
        assertFalse(folderRenameOffersRetry(outcome))
    }

    @Test fun partialAndUnknownAreReportedSeparatelyWithRawReasons() {
        val fake = store(4)
        fake.failUpdate += uri(2)
        fake.ignoreUpdate += uri(3)
        fake.unreadable += uri(4)
        val runner = FolderRenameRunner(fake)
        val result = (runner.onConsent(pendingFor(runner), true) as FolderRenameConsentOutcome.Applied).result
        assertEquals(FolderRenameItemOutcome.MOVED, result.outcomes[uri(1)])
        assertEquals(FolderRenameItemOutcome.NOT_MOVED, result.outcomes[uri(2)])
        assertEquals(FolderRenameItemOutcome.NOT_MOVED, result.outcomes[uri(3)])
        // Moved on disk but not readable afterwards: not claimed as moved.
        assertEquals(FolderRenameItemOutcome.UNKNOWN, result.outcomes[uri(4)])
        assertTrue(result.reasons.getValue(uri(2)).contains("java.lang.SecurityException: synthetic denial"))
        assertTrue(result.reasons.getValue(uri(3)).contains("update rows=0"))
        assertTrue(result.reasons.getValue(uri(4)).contains("readFailure=java.io.FileNotFoundException: synthetic"))
        assertEquals("Moved 1 of 4 to Holidays · 2 not moved · 1 not confirmed",
            folderRenameResultText(result))
        assertTrue(folderRenameOffersRetry(FolderRenameConsentOutcome.Applied(result)))
    }

    @Test fun aRowThatVanishesIsUnknownNotMoved() {
        val fake = store(2)
        fake.vanishAfterUpdate += uri(2)
        val runner = FolderRenameRunner(fake)
        val result = (runner.onConsent(pendingFor(runner), true) as FolderRenameConsentOutcome.Applied).result
        assertEquals(FolderRenameItemOutcome.UNKNOWN, result.outcomes[uri(2)])
        assertTrue(result.reasons.getValue(uri(2)).contains("row not returned after update"))
    }

    @Test fun deniedWritesNothing() {
        val fake = store()
        val runner = FolderRenameRunner(fake)
        val outcome = runner.onConsent(pendingFor(runner), resultOk = false)
        assertEquals(FolderRenameConsentOutcome.Denied, outcome)
        assertTrue(fake.updates.isEmpty())
        assertEquals("Rename canceled · your folder is unchanged", folderRenameMessage(outcome))
    }

    @Test fun recreatedActivityNeverReappliesConsent() {
        val fake = store()
        val runner = FolderRenameRunner(fake)
        pendingFor(runner) // the plan that existed before recreation is gone
        val outcome = runner.onConsent(null, resultOk = true)
        assertEquals(FolderRenameConsentOutcome.LostPlan, outcome)
        assertTrue(fake.updates.isEmpty())
    }

    @Test fun folderChangedAfterConsentIsStaleAndWritesNothing() {
        val fake = store()
        val runner = FolderRenameRunner(fake)
        val pending = pendingFor(runner)
        fake.rows[uri(9)] = source.relativePath to "IMG_9.jpg" // a new photo arrived
        val outcome = runner.onConsent(pending, true)
        assertTrue(outcome is FolderRenameConsentOutcome.Stale)
        assertTrue(fake.updates.isEmpty())
        assertEquals("Folder changed · nothing was renamed. Try again", folderRenameMessage(outcome))
    }

    @Test fun scopeTurningHiddenOrDestinationAppearingIsStale() {
        val fake = store()
        val runner = FolderRenameRunner(fake)
        val pending = pendingFor(runner)
        fake.scopeOverride = { AlbumManageScope(it, true, true, hasHiddenOrExcludedMembers = true, systemFolder = false) }
        assertNotNull(runner.currentBeforeConsent(pending))
        fake.scopeOverride = null
        fake.extraFolders += AlbumBucketKey(source.volumeName, "Pictures/holidays/")
        assertEquals("destination folder now exists", runner.currentBeforeConsent(pending))
        assertTrue(runner.onConsent(pending, true) is FolderRenameConsentOutcome.Stale)
        assertTrue(fake.updates.isEmpty())
    }

    @Test fun collisionAndCaseOnlyRenameAreRefusedWithPlainCopy() {
        val fake = store()
        fake.rows[uri(20)] = "Pictures/Holidays/" to "OTHER.jpg"
        val runner = FolderRenameRunner(fake)
        val refused = runner.plan(source, "holidays") as AlbumManageDecision.Refused
        assertEquals(AlbumManageRefusal.DESTINATION_EXISTS, refused.reason)
        assertEquals("A folder with this name already exists", folderRenameRefusalText(refused.reason))
        assertEquals(AlbumManageRefusal.DESTINATION_EXISTS,
            (runner.plan(source, "trips") as AlbumManageDecision.Refused).reason)
        assertEquals(AlbumManageRefusal.INVALID_NAME,
            (runner.plan(source, "a/b") as AlbumManageDecision.Refused).reason)
    }

    @Test fun retryMovesOnlyItemsLeftBehindAfterFreshPlan() {
        val fake = store(3)
        fake.failUpdate += uri(2)
        val runner = FolderRenameRunner(fake)
        runner.onConsent(pendingFor(runner), true)
        fake.failUpdate.clear()
        val retry = (runner.planRetry(source, destination) as AlbumManageDecision.Accepted).plan
        assertEquals(listOf(uri(2)), retry.uris)
        val pending = FolderRenamePending(retry, "Holidays", retry = true)
        assertNull(runner.currentBeforeConsent(pending))
        val result = (runner.onConsent(pending, true) as FolderRenameConsentOutcome.Applied).result
        assertTrue(result.complete)
        assertTrue(fake.rows.values.all { it.first == destination.relativePath })
    }

    @Test fun retryRefusesANameTakenInTheDestination() {
        val fake = store(2)
        fake.rows[uri(30)] = destination.relativePath to "img_2.JPG"
        val runner = FolderRenameRunner(fake)
        // uri(1) already moved; uri(2) would clash with img_2.JPG.
        fake.rows[uri(1)] = destination.relativePath to "IMG_1.jpg"
        assertEquals(AlbumManageRefusal.DESTINATION_EXISTS,
            (runner.planRetry(source, destination) as AlbumManageDecision.Refused).reason)
        assertEquals(AlbumManageRefusal.STALE_MEMBERSHIP, (runner.planRetry(source,
            AlbumBucketKey(source.volumeName, "DCIM/Holidays/")) as AlbumManageDecision.Refused).reason)
    }

    @Test fun overTheCapIsRefusedAsOneRequest() {
        val fake = store(5)
        val runner = FolderRenameRunner(fake, maxConsentItems = 4)
        assertEquals(AlbumManageRefusal.TOO_MANY_ITEMS,
            (runner.plan(source, "Holidays") as AlbumManageDecision.Refused).reason)
    }

    @Test fun systemFoldersAreNeverOffered() {
        listOf("DCIM/", "Pictures/", "DCIM/Camera/", "Pictures/Screenshots/", "DCIM/Screenshots/",
            "Download/", "Download/Trips/", "Movies/Screen recordings/").forEach {
            assertTrue(it, albumManageSystemFolder(it))
        }
        listOf("Pictures/Trips/", "DCIM/Holidays/", "Pictures/Travel/Trip/").forEach {
            assertFalse(it, albumManageSystemFolder(it))
        }
    }

    @Test fun menuAvailabilityFollowsScope() {
        val ok = AlbumManageScope(source, true, true, false, false)
        assertEquals(FolderRenameAvailability.Offer, folderRenameAvailability(30, ok, 3))
        assertEquals(FolderRenameAvailability.Absent, folderRenameAvailability(29, ok, 3))
        assertEquals(FolderRenameAvailability.Absent, folderRenameAvailability(35, ok.copy(systemFolder = true), 3))
        assertEquals(FolderRenameAvailability.Absent, folderRenameAvailability(35, ok, 0))
        assertTrue(folderRenameAvailability(35, ok, 2_001) is FolderRenameAvailability.Unavailable)
        assertEquals(FolderRenameAvailability.Unavailable("Some items here are hidden, in Trash or still saving"),
            folderRenameAvailability(35, ok.copy(hasHiddenOrExcludedMembers = true), 3))
        assertEquals(FolderRenameAvailability.Unavailable("Allow access to all photos to rename this folder"),
            folderRenameAvailability(35, ok.copy(complete = false), 3))
    }

    @Test fun completedRenameRekeysOrderAndHiddenFlag() {
        val other = AlbumBucketKey("external_primary", "Pictures/Other/")
        val prefs = AlbumKeyedPreferences(listOf(other, source), setOf(source))
        val moved = rekeyAlbumPreferences(prefs, source, destination)
        assertEquals(listOf(other, destination), moved.order)
        assertEquals(setOf(destination), moved.hidden)
        val untouched = AlbumKeyedPreferences(listOf(other), emptySet())
        assertEquals(untouched, rekeyAlbumPreferences(untouched, source, destination))
    }

    @Test fun liveNameCheckDimsUnchangedAndShowsSaveRefusal() {
        assertEquals(nl.atlas.gallery.featurecollections.AlbumNameCheck.Blank,
            folderNameCheck("Trips", "Trips", null, busy = false))
        assertEquals(nl.atlas.gallery.featurecollections.AlbumNameCheck.Ok,
            folderNameCheck("Holidays", "Trips", null, busy = false))
        assertEquals(nl.atlas.gallery.featurecollections.AlbumNameCheck.Problem("Names can't start with a dot"),
            folderNameCheck(".x", "Trips", null, busy = false))
        assertEquals(nl.atlas.gallery.featurecollections.AlbumNameCheck.Problem("A folder with this name already exists"),
            folderNameCheck("Holidays ", "Trips", "Holidays" to "A folder with this name already exists", false))
        assertEquals(nl.atlas.gallery.featurecollections.AlbumNameCheck.Blank,
            folderNameCheck("Holidays", "Trips", null, busy = true))
    }
}
