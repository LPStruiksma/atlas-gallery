package nl.atlas.gallery

import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CancellationException
import nl.atlas.gallery.featureface.FaceEyes
import nl.atlas.gallery.featureface.FaceEyesLook
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featurepersistence.StoredYearsFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #2344: whose photos are read for their eyes, how often, and what stops that. Invented rows only. */
@RunWith(RobolectricTestRunner::class)
class PeopleStoryEyesTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private val now = millis(2026, 11, 6)
    private val eyes = FaceEyes(.3f, .3f, .5f, .35f)

    private fun millis(year: Int, month: Int, day: Int) =
        LocalDate.of(year, month, day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun photo(id: Int, year: Int, day: Int, hidden: Boolean = false) =
        MediaRecord(id = id.toLong(), uri = "content://media/external_primary/images/media/$id", name = "IMG_$id.jpg",
            relativePath = if (hidden) "DCIM/.private/" else "DCIM/Camera/", sizeBytes = 1_000L,
            takenAtMillis = millis(year, 1 + day / 28, 1 + day % 28), isVideo = false, dateSource = MediaDateSource.TAKEN)

    private fun face(key: String, settled: Boolean = false, quality: Float? = .5f) =
        StoredYearsFace(IndexedMedia(key, "1"), true, quality, false, IndexedFaceBox(.2f, .2f, .6f, .7f),
            eyesSettled = settled, uid = key.padStart(32, '0').takeLast(32))

    /** People with the faces of each Story, and an index that remembers what was stored. */
    private inner class People(val stories: MutableMap<PersonKey, List<StoredYearsFace>>) : StoryEyesSource {
        var basis: Any? = "one"
        val asked = ArrayList<PersonKey>()
        val looked = ArrayList<String>()
        val stored = LinkedHashMap<String, FaceEyesLook?>()
        var tries = HashMap<String, Int>()
        var onLook: (String) -> FaceEyesLook = { FaceEyesLook.Found(eyes) }
        var onAsk: (PersonKey, () -> Unit) -> Unit = { _, _ -> }

        override fun basis() = basis
        override fun people() = stories.keys.toList()
        override fun storyFaces(person: PersonKey, checkpoint: () -> Unit): List<StoredYearsFace> {
            asked += person
            onAsk(person, checkpoint)
            return stories.getValue(person).map {
                it.copy(eyesSettled = it.eyesSettled || it.media.key in stored && stored[it.media.key] != null || (tries[it.media.key] ?: 0) >= 3)
            }
        }
        override fun look(face: StoredYearsFace, canContinue: () -> Boolean): FaceEyesLook {
            looked += face.media.key
            return onLook(face.media.key)
        }
        override fun store(person: PersonKey, face: StoredYearsFace, look: FaceEyesLook?): Boolean {
            stored[face.media.key] = look
            if (look == null) tries.merge(face.media.key, 1, Int::plus)
            return true
        }
    }

    private fun people(vararg stories: Pair<String, List<String>>) =
        People(stories.associateTo(LinkedHashMap()) { (who, keys) -> PersonKey(who) to keys.map(::face) })

    private fun StoryEyesWalk.toTheEnd(source: StoryEyesSource): Int {
        var looked = 0
        repeat(10_000) { step(source) { true }.let { looked += it.looked; if (!it.more) return looked } }
        error("no end")
    }

    /**
     * 150,000 photos. Two people have a Story of five years; one has thousands of photos of a single
     * year, one has too few, and nobody knows the rest. Only what the two Stories show is read.
     */
    @Test fun onlyThePhotosOfAStoryAreReadHoweverLargeTheLibraryIs() {
        val library = List(LIBRARY) { photo(it, 2018 + it % 5, it / 5 % 300, hidden = it % 1_000 == 7) }
        val records = RecordsByUri(library)
        fun of(photos: List<MediaRecord>, settled: (Int) -> Boolean = { false }) =
            photos.mapIndexed { at, one -> face(one.id.toString(), settled(at), quality = (at % 97) / 100f) } to photos.map { it.uri }
        val known = linkedMapOf(
            PersonKey("one-year") to of(library.filter { it.id % 5 == 0L }.take(20_000)),
            PersonKey("mila") to of(library.filter { it.id % 11 == 0L }.take(9_000)),
            PersonKey("daan") to of(library.filter { it.id % 7 == 0L }.take(400)),
            PersonKey("few") to of(library.take(6)))
        val source = object : StoryEyesSource {
            val looked = ArrayList<String>()
            override fun basis() = "library"
            override fun people() = known.keys.toList()
            override fun storyFaces(person: PersonKey, checkpoint: () -> Unit): List<StoredYearsFace> {
                val (faces, uris) = known.getValue(person)
                return yearsStoryFaces(faces, zone, now, checkpoint) { records.find(uris[it]) }
            }
            override fun look(face: StoredYearsFace, canContinue: () -> Boolean) = FaceEyesLook.Found(eyes).also { looked += face.media.key }
            override fun store(person: PersonKey, face: StoredYearsFace, look: FaceEyesLook?) = true
        }
        StoryEyesWalk { 0L }.toTheEnd(source)
        // What the cards show, from the same faces, is what was read: no photo more, no photo less, none twice.
        val shown = listOf("mila", "daan").flatMap { who ->
            val (faces, uris) = known.getValue(PersonKey(who))
            checkNotNull(yearsCard(PersonKey(who), who, PersonYearsFaces(null, faces, uris), records, zone, now)).items.map { it.uri.substringAfterLast('/') }
        }
        assertEquals(shown, source.looked)
        assertEquals("two photos for each of five years, twice", 20, source.looked.size)
        assertTrue(source.looked.none { it.toInt() % 1_000 == 7 })
    }

    @Test fun eachStepLooksAtOneFaceAndWhatIsDoneIsNotDoneAgain() {
        val people = people("mila" to listOf("a", "b"), "nobody" to emptyList(), "daan" to listOf("c"))
        val walk = StoryEyesWalk { 0L }
        assertEquals(StoryEyesStep(1, more = true), walk.step(people) { true })
        assertEquals(listOf("a"), people.looked)
        walk.toTheEnd(people)
        assertEquals(listOf("a", "b", "c"), people.looked)
        assertEquals(3, walk.found)
        assertEquals(StoryEyesStep(0, more = false), walk.step(people) { true })
        // Another process begins with nobody in mind and finds everything done.
        assertEquals(0, StoryEyesWalk { 0L }.toTheEnd(people))
        assertEquals(3, people.looked.size)
    }

    @Test fun whatWasInterruptedGoesOnWhereItWas() {
        val people = people("mila" to listOf("a", "b"), "daan" to listOf("c"))
        val walk = StoryEyesWalk { 0L }
        var charging = true
        walk.step(people) { charging }
        // Unplugged before anything is asked, while the photos of somebody are read, and while one is looked at.
        charging = false
        assertEquals(StoryEyesStep(0, more = false), walk.step(people) { charging })
        assertEquals(1, people.looked.size)
        charging = true
        people.onLook = { charging = false; FaceEyesLook.Found(eyes) }
        assertEquals(StoryEyesStep(0, more = false), walk.step(people) { charging })
        assertEquals("nothing is stored once the work had to stop", setOf("a"), people.stored.keys)
        charging = true
        people.onLook = { FaceEyesLook.Found(eyes) }
        assertEquals(StoryEyesStep(1, more = true), walk.step(people) { charging })
        people.onAsk = { _, checkpoint -> charging = false; checkpoint() }
        assertEquals(StoryEyesStep(0, more = false), walk.step(people) { charging })
        charging = true
        people.onAsk = { _, _ -> }
        walk.toTheEnd(people)
        assertEquals(setOf("a", "b", "c"), people.stored.keys)
        assertEquals(listOf("a", "b", "b", "c"), people.looked)
    }

    @Test fun somebodyWhoWasHiddenMeanwhileGetsNothingAndNobodyIsForgotten() {
        val people = people("mila" to listOf("a", "b"), "daan" to listOf("c"))
        val walk = StoryEyesWalk { 0L }
        people.onLook = {
            people.stories.remove(PersonKey("mila"))
            people.basis = "without mila"
            FaceEyesLook.Found(eyes)
        }
        walk.step(people) { true }
        assertEquals(emptySet<String>(), people.stored.keys)
        people.onLook = { FaceEyesLook.Found(eyes) }
        walk.toTheEnd(people)
        assertEquals(setOf("c"), people.stored.keys)
        assertEquals(1, walk.found)
        people.basis = null
        assertEquals("People cannot answer", StoryEyesStep(0, more = false), walk.step(people) { true })
    }

    @Test fun aPhotoThatCannotBeReadIsTriedThreeTimesAndOneWithoutClearEyesOnce() {
        val people = people("mila" to listOf("broken", "unclear", "fine"))
        people.onLook = {
            when (it) {
                "broken" -> throw IOException("invented: no such file")
                "unclear" -> FaceEyesLook.Unsure
                else -> FaceEyesLook.Found(eyes)
            }
        }
        // Each process goes over the same Story again.
        repeat(6) { StoryEyesWalk { 0L }.toTheEnd(people) }
        assertEquals(mapOf("broken" to 3, "unclear" to 1, "fine" to 1), people.looked.groupingBy { it }.eachCount())
        assertEquals(FaceEyesLook.Unsure, people.stored["unclear"])
    }

    @Test fun aLostGrantAStopAndABusyFaceFinderStoreNothing() {
        val people = people("mila" to listOf("a"))
        val walk = StoryEyesWalk { 0L }
        people.onLook = { throw SecurityException("invented: revoked") }
        assertEquals(StoryEyesStep(0, more = false), walk.step(people) { true })
        people.onLook = { FaceEyesLook.Stopped }
        assertEquals(StoryEyesStep(0, more = true), walk.step(people) { true })
        people.onLook = { throw CancellationException("invented: cancelled") }
        assertThrows(CancellationException::class.java) { walk.step(people) { true } }
        assertEquals(emptyMap<String, FaceEyesLook?>(), people.stored)
        people.onLook = { FaceEyesLook.Found(eyes) }
        assertEquals(StoryEyesStep(1, more = false), walk.step(people) { true })
    }

    /** Finding out who has a Story takes time of its own: a batch ends in between. */
    @Test fun readingWhoHasAStoryIsSpreadOverBatches() {
        var clock = 0L
        val people = people(*(1..10).map { "person-$it" to emptyList<String>() }.toTypedArray(), "mila" to listOf("a"))
        people.onAsk = { _, _ -> clock += 400 }
        val walk = StoryEyesWalk { clock }
        assertEquals(StoryEyesStep(0, more = true), walk.step(people) { true })
        assertEquals(3, people.asked.size)
        walk.toTheEnd(people)
        assertEquals(listOf("a"), people.looked)
        assertEquals(11, people.asked.size)
    }

    private companion object { const val LIBRARY = 150_000 }
}
