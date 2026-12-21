package nl.atlas.gallery

import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.NativePersonCollectionRow
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * PEOPLE-OPEN-1 (#1805): People keeps what it showed while a busy library
 * restages the face catalogue under a new epoch, and drops it on any grant,
 * Hidden or opt-in change. Synthetic names and keys only.
 */
class PeopleDisplayModelTest {
    private val full = GalleryMediaGrant(images = true, videos = true, selected = false)
    private val picked = GalleryMediaGrant(images = false, videos = false, selected = true)
    private val hidden = setOf("k1")
    private val albums = emptySet<AlbumBucketKey>()
    private val person = PersonKey("synthetic-person")
    private fun roster(epoch: String) = PeopleHomeSummary(epoch, "$epoch|1",
        mapOf(person to PeopleHomePerson("Synthetic", 3, "cover", 3)))

    private fun kept() = PeopleDisplayModel().apply {
        keep(full, hidden, albums, roster("atlas-face-old"), emptyMap(), optedIn = true)
    }

    @Test fun aNewFaceEpochDoesNotDropTheFrame() {
        val model = kept()
        // The host restaged to a new epoch: the old roster is still shown.
        val held = model.held(full, hidden, albums) { true }
        assertNotNull(held)
        assertSame("atlas-face-old", held!!.roster.permissionEpoch)
    }

    @Test fun aTransientGapKeepsTheFrame() {
        val model = kept()
        val before = model.frame
        model.keep(full, null, albums, null, emptyMap(), optedIn = true)
        model.keep(full, hidden, albums, null, emptyMap(), optedIn = true)
        assertSame(before, model.frame)
    }

    @Test fun anAuthoritativeRosterReplacesTheFrame() {
        val model = kept()
        val fresh = roster("atlas-face-new")
        model.keep(full, hidden, albums, fresh, emptyMap(), optedIn = true)
        assertSame(fresh, model.frame?.roster)
    }

    @Test fun grantHiddenAlbumsOrHostChangesHideTheFrame() {
        val model = kept()
        assertNull(model.held(picked, hidden, albums) { true })
        assertNull(model.held(full.copy(videos = false), hidden, albums) { true })
        assertNull(model.held(full, setOf("k2"), albums) { true })
        assertNull(model.held(full, null, albums) { true })
        assertNull(model.held(full, hidden, setOf(AlbumBucketKey("external_primary", "DCIM/x/"))) { true })
        assertNull(model.held(full, hidden, albums) { false })
    }

    @Test fun aNarrowedGrantOrOptOutDropsTheFrame() {
        val narrowed = kept().apply { keep(picked, hidden, albums, null, emptyMap(), optedIn = true) }
        assertNull(narrowed.frame)
        val optedOut = kept().apply { keep(full, hidden, albums, null, emptyMap(), optedIn = false) }
        assertNull(optedOut.frame)
    }

    private val row = NativePersonCollectionRow(person, "Old name", 3, 1L, emptyList())

    @Test fun collectionsKeepsTheLastRowsWhileANewEpochReloads() {
        val model = kept()
        assertEquals(listOf(row), model.landing(listOf(row), model.frame, roster("atlas-face-old")))
        // The new epoch's projection is not loaded yet: the row stays, renamed.
        val bridged = model.landing(null, model.held(full, hidden, albums) { true },
            PeopleHomeSummary("atlas-face-new", "x|1",
                mapOf(person to PeopleHomePerson("Synthetic", 3, "cover", 3))))
        assertEquals(listOf(row.copy(name = "Synthetic")), bridged)
    }

    @Test fun collectionsDropsRowsWithoutAFrameOrForRemovedPeople() {
        val model = kept()
        model.landing(listOf(row), model.frame, roster("atlas-face-old"))
        assertNull(model.landing(null, null, roster("atlas-face-new")))
        assertNull(model.landing(null, model.frame, null))
        assertEquals(emptyList<NativePersonCollectionRow>(), model.landing(null, model.frame,
            PeopleHomeSummary("atlas-face-new", "x|1", emptyMap())))
    }
}
