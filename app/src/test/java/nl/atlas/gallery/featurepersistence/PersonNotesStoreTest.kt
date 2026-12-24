package nl.atlas.gallery.featurepersistence

import android.database.sqlite.SQLiteDatabase
import java.time.LocalDate
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.identity.ReviewTally
import nl.atlas.gallery.featurepeople.identity.ReviewTap
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** YEARS-1 (#586): Ignore and the typed birth date in the real People database, synthetic faces only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PersonNotesStoreTest {
    private var store = FaceIndexStore(RuntimeEnvironment.getApplication())
    private var epoch = "first"
    private val mila = PersonKey("native-mila")
    private val daan = PersonKey("native-daan")
    private val born = LocalDate.of(2003, 8, 20)
    private val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)

    @After fun close() = store.close()

    private fun photo(n: Int) = "content://synthetic/primary/image/$n#photo"

    /** The library holds [photos]; whatever is new in it is scanned, [who] it shows by its number. */
    private fun library(next: String, photos: List<String>, who: (String) -> Int,
                        quality: (String) -> FaceQuality? = { null }, video: Set<String> = emptySet()) {
        epoch = next
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, photos.map { IndexedMedia(it, "generation:1") })
        store.commitSnapshot(epoch, "detector-1")
        while (true) {
            val lease = store.claim(epoch) ?: break
            val axis = who(lease.media.key)
            assertTrue(store.completeEmbeddings(lease, listOf(box),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == axis) 1f else 0f }), SFaceModel.EMBEDDER_VERSION,
                frameMs = if (lease.media.key in video) listOf(1000L) else emptyList(),
                qualityScores = listOfNotNull(quality(lease.media.key))))
        }
        assertTrue(store.materializeClusters(epoch))
    }

    private fun state(): PeopleClusterReviewState = checkNotNull(store.peopleReview(epoch)).let {
        PeopleClusterReviewState(epoch, it.generation, it.clusters, it.names, hidden = it.hidden,
            ignored = it.ignored, birthDates = it.birthDates)
    }

    private fun act(action: PeopleReviewAction, before: PeopleClusterReviewState = state(),
                    to: PeopleClusterReviewState? = null): String {
        val next = to ?: checkNotNull(reviewPeopleCluster(before, action)) { "refused: $action" }
        return checkNotNull(store.commitPeopleReview(epoch, before.sourceGeneration, next.clusters, next.names, next.hidden,
            tally = ReviewTally(ReviewTap.UNDONE, 0).takeIf { to != null }))
    }

    /** Photos 1..6 show one person, named Mila; 7..9 another, named Daan. */
    private fun two() {
        val photos = (1..9).map(::photo)
        library("first", photos, { if (it in photos.take(6)) 0 else 1 })
        for ((size, key, name) in listOf(Triple(6, mila, "Mila"), Triple(3, daan, "Daan"))) {
            val group = state().clusters.unknownClusters.single { it.members.size == size }
            act(PeopleReviewAction.NameCluster(group.id, key, name))
        }
    }
    private fun home() = checkNotNull(store.peopleHome(epoch)).people.keys

    @Test fun anIgnoredPersonLeavesPeopleAndKeepsNameFacesAndPhotos() {
        two()
        assertEquals(setOf(mila, daan), home())
        val before = checkNotNull(store.peopleReviewGeneration(epoch))
        val edit = checkNotNull(store.setPersonIgnored(epoch, mila, true))
        assertEquals(before, edit.previous)
        assertEquals("whoever holds the review reads it again", edit.generation, store.peopleReviewGeneration(epoch))
        assertEquals(setOf(daan), home())
        val review = state()
        assertEquals(setOf(mila), review.ignored)
        assertEquals("Mila", review.names[mila])
        assertEquals(6, store.personMedia(epoch, mila).size)
        assertEquals("the Ignored people list still has a portrait", setOf(mila), store.ignoredPersonCovers(epoch).keys)
        assertEquals(emptySet<PersonKey>(), store.hiddenPersonCovers(epoch).keys)

        assertNotNull(store.setPersonIgnored(epoch, mila, false))
        assertEquals(setOf(mila, daan), home())
    }

    @Test fun whoIsHiddenAndIgnoredStaysHiddenWhenNoLongerIgnored() {
        two()
        act(PeopleReviewAction.SetPersonHidden(mila, true))
        store.setPersonIgnored(epoch, mila, true)
        store.setPersonIgnored(epoch, mila, false)
        assertEquals(setOf(daan), home())
        assertEquals(setOf(mila), state().hidden)
    }

    @Test fun ignoredPeopleAreNotInPeopleTogether() {
        two()
        fun seen() = (store.coOccurrenceProjection(epoch) as CoOccurrenceStoreProjection.Available)
            .members.map { it.personKey }.toSet()
        assertEquals(setOf(mila.value, daan.value), seen())
        store.setPersonIgnored(epoch, mila, true)
        assertEquals(setOf(daan.value), seen())
    }

    @Test fun bothSurviveARestartANewPhotoAndADifferentDetector() {
        two()
        store.setPersonIgnored(epoch, mila, true)
        store.setPersonBirthDate(epoch, mila, born)
        store.close()
        store = FaceIndexStore(RuntimeEnvironment.getApplication())
        library("second", (1..10).map(::photo), { if (it == photo(10)) 2 else error("scanned again: $it") })
        assertEquals(setOf(mila), state().ignored)
        assertEquals(mapOf(mila to born), state().birthDates)
        assertEquals(setOf(daan), home())

        // Every photo is read again by another detector: the names stay, and so does this.
        epoch = "third"
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, (1..10).map { IndexedMedia(photo(it), "generation:1") })
        store.commitSnapshot(epoch, "detector-2")
        while (true) {
            val lease = store.claim(epoch) ?: break
            val axis = if (lease.media.key in (1..6).map(::photo)) 0 else 1
            store.completeEmbeddings(lease, listOf(box),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == axis) 1f else 0f }), SFaceModel.EMBEDDER_VERSION)
        }
        store.materializeClusters(epoch)
        assertEquals("Mila", state().names[mila])
        assertEquals(setOf(mila), state().ignored)
        assertEquals(mapOf(mila to born), state().birthDates)
    }

    @Test fun aDatabaseFromBeforeOpensWithItsNamesAndCanIgnore() {
        two()
        val path = RuntimeEnvironment.getApplication().getDatabasePath(store.databaseName!!).path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            // Exactly what an app without this unit leaves behind.
            db.execSQL("DROP TABLE people_ignored")
            db.execSQL("DROP TABLE people_birth_dates")
            assertEquals("no schema step of its own, so an older app opens the file too", 3, db.version)
        }
        store = FaceIndexStore(RuntimeEnvironment.getApplication())
        library("second", (1..9).map(::photo), { error("scanned again: $it") })
        assertEquals(mapOf(mila to "Mila", daan to "Daan"), state().names)
        assertEquals(setOf(mila, daan), home())
        assertEquals(emptySet<PersonKey>(), state().ignored)
        assertNotNull(store.setPersonIgnored(epoch, daan, true))
        assertNotNull(store.setPersonBirthDate(epoch, daan, born))
        assertEquals(setOf(mila), home())
        assertEquals(mapOf(daan to born), state().birthDates)
    }

    @Test fun aBirthDateIsReplacedAndCleared() {
        two()
        store.setPersonBirthDate(epoch, mila, LocalDate.of(1999, 1, 1))
        store.setPersonBirthDate(epoch, mila, born)
        assertEquals(born, checkNotNull(store.servedPersonYears(epoch, mila)).born)
        store.setPersonBirthDate(epoch, mila, null)
        assertNull(checkNotNull(store.servedPersonYears(epoch, mila)).born)
        assertEquals(emptyMap<PersonKey, LocalDate>(), state().birthDates)
    }

    @Test fun nothingIsWrittenForAnOldPhotoListOrSomebodyWithoutAName() {
        two()
        val before = store.peopleReviewGeneration(epoch)
        assertNull(store.setPersonIgnored("gone", mila, true))
        assertNull(store.setPersonBirthDate("gone", mila, born))
        assertNull(store.setPersonIgnored(epoch, PersonKey("native-nobody"), true))
        assertNull(store.setPersonBirthDate(epoch, PersonKey("native-nobody"), born))
        assertEquals(before, store.peopleReviewGeneration(epoch))
        assertEquals(emptySet<PersonKey>(), state().ignored)
    }

    @Test fun undoThatGivesANameBackGivesTheRestBackToo() {
        two()
        store.setPersonIgnored(epoch, daan, true)
        store.setPersonBirthDate(epoch, daan, born)
        val before = state()
        val merge = PeopleReviewAction.MergePeople(daan, mila)
        act(merge, before)
        assertNull(state().names[daan])
        act(PeopleReviewAction.Undo, to = before)
        assertEquals("Daan", state().names[daan])
        assertEquals(setOf(daan), state().ignored)
        assertEquals(mapOf(daan to born), state().birthDates)
    }

    @Test fun aNewPersonUnderAFreedKeyIsNotIgnoredAndHasNoBirthDate() {
        two()
        store.setPersonIgnored(epoch, daan, true)
        store.setPersonBirthDate(epoch, daan, born)
        act(PeopleReviewAction.MergePeople(daan, mila))
        library("second", (1..12).map(::photo), { 2 })
        val group = state().clusters.unknownClusters.single()
        act(PeopleReviewAction.NameCluster(group.id, daan, "Noor"))
        assertEquals("Noor", state().names[daan])
        assertEquals(emptySet<PersonKey>(), state().ignored)
        assertEquals(emptyMap<PersonKey, LocalDate>(), state().birthDates)
        assertEquals(setOf(mila, daan), home())
    }

    @Test fun theYearsReadConfirmedAndAddedFacesOfPhotosOnly() {
        two()
        val clear = FaceQuality(0.75f, belowSizeFloor = false)
        // 10 and 11 are Mila too, found on their own; 11 is a video. 12 is nobody known.
        library("second", (1..12).map(::photo), { if (it == photo(12)) 2 else 0 },
            quality = { if (it == photo(10)) clear else null }, video = setOf(photo(11)))
        val faces = checkNotNull(store.servedPersonYears(epoch, mila)).faces
        assertEquals((1..6).map(::photo).toSet() + photo(10), faces.map { it.media.key }.toSet())
        assertEquals(setOf(photo(10)), faces.filterNot { it.confirmed }.map { it.media.key }.toSet())
        val added = faces.single { it.media.key == photo(10) }
        assertEquals(0.75f, added.quality!!, 0.0001f)
        assertEquals(box, added.box)
        assertNull(faces.first { it.confirmed }.quality)
        assertNull("an old photo list is not answered with nothing", store.servedPersonYears("first", mila))
    }

    @Test fun theNamesBackupBringsBothBack() {
        two()
        store.setPersonIgnored(epoch, daan, true)
        store.setPersonBirthDate(epoch, mila, born)
        val saved = NativePeopleNamesBackupCodec.decode(
            NativePeopleNamesBackupCodec.encode(checkNotNull(store.exportNativeNamesSnapshot(epoch))))
        assertEquals(setOf(daan.value), saved.ignored)
        assertEquals(mapOf(mila.value to born), saved.birthDates)
        store.setPersonIgnored(epoch, daan, false)
        store.setPersonBirthDate(epoch, mila, null)
        assertEquals(0, store.importNativeNamesSnapshot(epoch, saved).skipped)
        assertEquals(setOf(daan), state().ignored)
        assertEquals(mapOf(mila to born), state().birthDates)
        assertEquals(setOf(mila), home())
    }
}
