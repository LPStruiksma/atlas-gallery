package nl.atlas.gallery.featureorganization

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1190: exact identity and refusal tests for physical folder operations. */
class AlbumManagePlanTest {
    private val source = AlbumBucketKey("external_primary", "Pictures/Travel/Trip/")
    private val available = AlbumManageScope(source, physical = true, complete = true,
        hasHiddenOrExcludedMembers = false, systemFolder = false)

    private fun media(id: Long, name: String = "IMG$id.jpg",
        path: String = source.relativePath, volume: String = source.volumeName) =
        MediaRecord(id, "content://media/$volume/images/media/$id", name, path,
            100L, 0L, false, volumeName = volume)

    private fun accepted(decision: AlbumManageDecision) =
        (decision as AlbumManageDecision.Accepted).plan

    @Test fun renameKeepsParentAndExactVolumeAndNames() {
        val records = listOf(media(1), media(2))
        val plan = accepted(planAlbumRename(available, records, "Spring",
            emptySet(), emptySet(), 2_000))
        assertEquals(AlbumBucketKey("external_primary", "Pictures/Travel/Spring/"),
            plan.destination)
        assertEquals(records.map { it.uri }, plan.uris)
        assertTrue(albumManageMembershipCurrent(plan, records.reversed()))
        assertFalse(albumManageMembershipCurrent(plan, records.dropLast(1)))
        assertFalse(albumManageMembershipCurrent(plan, listOf(media(1, "changed.jpg"), media(2))))
        assertFalse(albumManageMembershipCurrent(plan, listOf(media(1, volume = "1234-ABCD"), media(2))))
    }

    @Test fun refusesUnsafeScopeEvenWithVisibleMembers() {
        val records = listOf(media(1))
        val cases = listOf(
            available.copy(physical = false) to AlbumManageRefusal.NOT_PHYSICAL,
            available.copy(complete = false) to AlbumManageRefusal.INCOMPLETE_SCOPE,
            available.copy(hasHiddenOrExcludedMembers = true) to AlbumManageRefusal.HIDDEN_MEMBERS,
            available.copy(systemFolder = true) to AlbumManageRefusal.SYSTEM_FOLDER
        )
        cases.forEach { (scope, refusal) ->
            assertEquals(AlbumManageDecision.Refused(refusal),
                planAlbumRename(scope, records, "New", emptySet(), emptySet(), 2_000))
            assertEquals(AlbumManageDecision.Refused(refusal),
                planAlbumTrash(scope, records, 2_000))
        }
    }

    @Test fun refusesClashesBadNamesAndStaleOrDuplicatedMembers() {
        val records = listOf(media(1), media(2))
        assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.INVALID_NAME),
            planAlbumRename(available, records, "Bad/Name", emptySet(), emptySet(), 2_000))
        assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.DESTINATION_EXISTS),
            planAlbumRename(available, records, "spring",
                setOf(AlbumBucketKey("external", "Pictures/Travel/Spring/")), emptySet(), 2_000))
        assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.DESTINATION_EXISTS),
            planAlbumRename(available, records, "Spring", emptySet(), setOf("Other.jpg"), 2_000))
        assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.STALE_MEMBERSHIP),
            planAlbumTrash(available, listOf(media(1, path = "Pictures/Elsewhere/")), 2_000))
        assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.DUPLICATE_ITEM),
            planAlbumTrash(available, listOf(media(1), media(1)), 2_000))
        assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.SOURCE_COLLISION),
            planAlbumRename(available, listOf(media(1, "A.jpg"), media(2, "a.JPG")),
                "Spring", emptySet(), emptySet(), 2_000))
    }

    @Test fun trashAndRenameRejectMalformedPhysicalPaths() {
        val paths = listOf("", "/", "Pictures/Trip", "/Pictures/Trip/",
            "Pictures//Trip/", "Pictures/../Trip/", "Pictures/./Trip/", "Pictures\\Trip/")
        paths.forEach { path ->
            val bad = available.copy(bucket = source.copy(relativePath = path))
            val records = listOf(media(1, path = path))
            assertEquals("rename: $path", AlbumManageDecision.Refused(AlbumManageRefusal.NOT_PHYSICAL),
                planAlbumRename(bad, records, "Spring", emptySet(), emptySet(), 2_000))
            assertEquals("trash: $path", AlbumManageDecision.Refused(AlbumManageRefusal.NOT_PHYSICAL),
                planAlbumTrash(bad, records, 2_000))
        }
    }

    @Test fun invalidConsentLimitNeverCreatesAnAcceptedPlan() {
        val records = listOf(media(1))
        for (limit in listOf(0, -1)) {
            assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.TOO_MANY_ITEMS),
                planAlbumRename(available, records, "Spring", emptySet(), emptySet(), limit))
            assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.TOO_MANY_ITEMS),
                planAlbumTrash(available, records, limit))
        }
    }

    @Test fun membershipRecheckRejectsDuplicateObservedItems() {
        val records = listOf(media(1), media(2))
        val plan = accepted(planAlbumTrash(available, records, 2_000))
        assertFalse(albumManageMembershipCurrent(plan, listOf(media(1), media(1))))
    }

    @Test fun consentScopeRecheckRejectsChangedEligibilityWithSameVisibleUris() {
        val records = listOf(media(1), media(2))
        val plan = accepted(planAlbumRename(available, records, "Spring",
            emptySet(), emptySet(), 2_000))
        assertTrue(albumManageScopeCurrent(plan, available, records.reversed()))
        assertFalse(albumManageScopeCurrent(plan, available.copy(complete = false), records))
        assertFalse(albumManageScopeCurrent(plan,
            available.copy(hasHiddenOrExcludedMembers = true), records))
        assertFalse(albumManageScopeCurrent(plan, available.copy(physical = false), records))
        assertFalse(albumManageScopeCurrent(plan, available.copy(systemFolder = true), records))
        assertFalse(albumManageScopeCurrent(plan,
            available.copy(bucket = source.copy(volumeName = "1234-ABCD")), records))
        assertFalse(albumManageScopeCurrent(plan,
            available.copy(bucket = source.copy(relativePath = "Pictures/Other/")), records))
    }

    @Test fun consentScopeRecheckRejectsChangedMembershipOrNames() {
        val records = listOf(media(1), media(2))
        val plan = accepted(planAlbumTrash(available, records, 2_000))
        assertFalse(albumManageScopeCurrent(plan, available, records.dropLast(1)))
        assertFalse(albumManageScopeCurrent(plan, available,
            listOf(media(1), media(2, name = "renamed.jpg"))))
        assertFalse(albumManageScopeCurrent(plan, available,
            listOf(media(1), media(1))))
    }

    @Test fun neverSilentlyChunksConsentBeyondPlatformLimit() {
        val records = (1L..2_001L).map { media(it) }
        assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.TOO_MANY_ITEMS),
            planAlbumRename(available, records, "Spring", emptySet(), emptySet(), 10_000))
        assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.TOO_MANY_ITEMS),
            planAlbumTrash(available, records, 10_000))
        assertEquals(AlbumManageDecision.Refused(AlbumManageRefusal.TOO_MANY_ITEMS),
            planAlbumTrash(available, records.take(3), 2))
    }
}
