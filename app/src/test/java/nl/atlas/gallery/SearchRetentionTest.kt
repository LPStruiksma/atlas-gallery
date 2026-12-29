package nl.atlas.gallery

import java.util.Locale
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.UnknownFaceBox
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.search.FaceSearchCorpus
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featuresearch.currentResults
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featuresearch.face.FaceSearchSession
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.face.QueryFace
import nl.atlas.gallery.featuresearch.sameContentAs
import nl.atlas.gallery.featuresearch.scene.SceneSearchPort
import nl.atlas.gallery.featuresearch.scene.SceneSearchSession
import nl.atlas.gallery.featuresearch.scene.SceneSearchState
import nl.atlas.gallery.featuresearch.scene.currentScenes
import nl.atlas.gallery.featuresearch.visual.FindSimilarPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarSession
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.pose.PoseDescriptor
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * KEEP-2 (#2266): search by face, Find similar and scene search over the same invented library. All three
 * follow one rule: their results stay while the library changes, without the photos that left it, and all
 * of them go at once with the photo access they were found on. Synthetic vectors only.
 */
class SearchRetentionTest {
    /** The library, People's scope over it and the photo access, as the app's ports report them. */
    private class World {
        var rows = (1L..6L).map { photo(it) }
        var hidden = emptySet<Long>()
        private var library = 1
        /** Null for the moment in which People still follows a new library. */
        var scope: String? = "library-1"
        /** Null without photo access, or with face discovery off. */
        var access: Any? = "all photos"

        fun records(uris: Set<String>) = rows.filter { it.uri in uris && it.id !in hidden }.associateBy { it.uri }

        fun change(to: (List<MediaRecord>) -> List<MediaRecord>) {
            rows = to(rows)
            scope = "library-${++library}"
        }
    }

    /** What the three searches have in common, for the tests below. */
    private abstract class Search(val name: String, val world: World) {
        abstract fun search()
        abstract fun revalidate(): Boolean
        /** The ids found, best first; null when there are no results. */
        abstract fun found(): List<Long>?
        abstract fun records(): List<MediaRecord>
        abstract fun revoked(): Boolean
        abstract fun state(): Any
        /** Runs in the middle of every search. */
        var during: () -> Unit = {}
        /** What the host does after every library change. */
        fun follow(change: (List<MediaRecord>) -> List<MediaRecord>) {
            world.change(change)
            assertTrue("$name holds in a newer library", revalidate())
        }
    }

    private class ByFace(world: World) : Search("face", world) {
        var personNow: String? = "Ada"
        val port = object : FaceSearchPort {
            override fun liveEpoch() = world.scope?.takeIf { world.access != null }
            override fun scopeCurrent(epoch: String) = epoch == liveEpoch()
            override fun access() = world.access
            override fun corpus(epoch: String): FaceSearchCorpus? {
                during()
                if (!scopeCurrent(epoch)) return null
                return FaceSearchCorpus.Builder(SFaceModel.EMBEDDER_VERSION).apply {
                    for (id in RANKED) add(observation(id), IndexedMedia("k$id", "1"), IndexedFaceBox(0f, 0f, 1f, 1f),
                        null, like(id, SFaceModel.DIMENSION))
                }.build(ClusterReviewFacts(confirmed = mapOf(observation(RANKED.first()) to ADA)), clustersPublished = true)
            }
            override fun authorizedUri(epoch: String, media: IndexedMedia) =
                uri(media.key.drop(1).toLong()).takeIf { scopeCurrent(epoch) }
            override fun personName(epoch: String, person: PersonKey) = personNow.takeIf { scopeCurrent(epoch) }
            override fun queryCapture(epoch: String) = null
            override fun querySource(epoch: String, photo: MediaRecord) = null
            override fun indexedFaceCount(epoch: String, photo: MediaRecord) = 0
        }
        val session = FaceSearchSession(port, world::records, Dispatchers.Unconfined, Dispatchers.Unconfined)
        private fun results() = session.state.value as? FaceSearchState.Results
        override fun search() = runBlocking {
            session.search(QueryFace(axis(SFaceModel.DIMENSION), SFaceModel.EMBEDDER_VERSION, UnknownFaceBox(0f, 0f, 1f, 1f)))
        }
        override fun revalidate() = session.revalidate()
        override fun found() = results()?.records?.map { it.id }
        override fun records() = results()!!.records
        override fun revoked() = session.state.value == FaceSearchState.Revoked
        override fun state(): Any = session.state.value
    }

    private class Similar(world: World) : Search("similar", world) {
        var poses: Map<Long, FloatArray> = emptyMap()
        var duringPose: () -> Unit = {}
        val port = object : FindSimilarPort {
            override val modelVersion = "invented:1"
            override fun liveScope() = world.scope?.takeIf { world.access != null }
            override fun scopeCurrent(scope: String) = scope == liveScope()
            override fun access() = world.access
            override fun source(scope: String): VisualVectorSource? {
                during()
                return if (scopeCurrent(scope)) Index(modelVersion, 16) { scopeCurrent(scope) } else null
            }
            override fun media(scope: String, record: MediaRecord): VisualMedia? = null
            override fun authorizedUri(scope: String, media: VisualMedia) =
                uri(media.key.drop(1).toLong()).takeIf { scopeCurrent(scope) }
            override fun embed(reference: FindSimilarReference) = axis(16)
            override fun referencePose(reference: FindSimilarReference): FloatArray? {
                duringPose()
                return poses[0L]
            }
            override fun candidatePose(media: VisualMedia, uri: String) = poses[media.key.drop(1).toLong()]
        }
        val session = FindSimilarSession(port, world::records, Dispatchers.Unconfined)
        fun results() = session.state.value as? FindSimilarState.Results
        override fun search() = runBlocking { session.search(FindSimilarReference(photo(99))) }
        override fun revalidate() = session.revalidate()
        override fun found() = results()?.records?.map { it.id }
        override fun records() = results()!!.records
        override fun revoked() = session.state.value == FindSimilarState.Revoked
        override fun state(): Any = session.state.value
    }

    /** Scenes keep all they found; the page shows the ones its library has ([currentScenes]). */
    private class Scenes(world: World) : Search("scenes", world) {
        val port = object : SceneSearchPort {
            override fun liveScope() = world.scope?.takeIf { world.access != null }
            override fun scopeCurrent(scope: String) = scope == liveScope()
            override fun access() = world.access
            override fun source(scope: String): VisualVectorSource? {
                during()
                // Scenes have no "too unlike": every indexed photo is found. 3 and 5 are not indexed yet.
                return if (scopeCurrent(scope)) Index(OfflineSceneTextEncoder.IMAGE_MODEL_VERSION, 768, RANKED.sorted()) {
                    scopeCurrent(scope)
                } else null
            }
            override fun mediaKey(record: MediaRecord) = "k${record.id}"
            override fun authorizedUri(scope: String, media: VisualMedia) =
                uri(media.key.drop(1).toLong()).takeIf { scopeCurrent(scope) }
            override fun tokenizerReady() = true
            override val encoder = SceneTextEncoder { _, _ -> axis(768) }
        }
        val session = SceneSearchSession(port, Dispatchers.Unconfined)
        override fun search() = ask(keepShown = false)
        fun ask(keepShown: Boolean) = runBlocking {
            session.search(WORDS, Locale.ENGLISH, world.rows, keepShown = keepShown)
        }
        override fun revalidate() = session.revalidate()
        private fun tiles() = (session.state.value as? SceneSearchState.Results)?.tiles
            ?.let { currentScenes(it, world.rows.filter { row -> row.id !in world.hidden }) }
        override fun found() = tiles()?.map { it.record.id }
        override fun records() = tiles()!!.map { it.record }
        override fun revoked() = session.state.value == SceneSearchState.Stopped(WORDS, "REVOKED")
        override fun state(): Any = session.state.value
    }

    /** Each of the three, on a library of its own. */
    private fun each(test: Search.() -> Unit) = listOf(::ByFace, ::Similar, ::Scenes).forEach { it(World()).test() }

    @Test fun aNewerLibraryOnTheSameAccessKeepsEveryResultInPlace() = each {
        search()
        assertEquals(name, RANKED, found())
        val before = state()
        follow { it + photo(7) }
        assertEquals(name, RANKED, found())
        assertEquals("$name: the page has nothing to draw anew", before, state())
        // Android gives a favourite, a rename and a move a new generation; it is the same photo.
        follow { rows -> rows.map { if (it.id == 4L) photo(4, favourite = true, name = "renamed.jpg", generation = 9) else it } }
        assertEquals(name, RANKED, found())
        val changed = records().single { it.id == 4L }
        assertTrue("$name shows the row as it is now", changed.isFavorite && changed.name == "renamed.jpg")
    }

    @Test fun aPhotoThatLeavesTheLibraryLeavesTheResultsAndReturnsToItsPlace() = each {
        search()
        follow { rows -> rows.filter { it.id != 4L } }
        assertEquals(name, RANKED - 4L, found())
        follow { rows -> rows + photo(4) }
        assertEquals("$name: restored from the trash", RANKED, found())
        follow { emptyList() }
        assertEquals("$name: nothing is left, and nothing was revoked", emptyList<Long>(), found())
        assertFalse(name, revoked())
    }

    @Test fun anEditedPhotoIsAnotherPhoto() = each {
        search()
        follow { rows -> rows.map { if (it.id == 2L) photo(2, size = 5_000, generation = 9) else it } }
        assertEquals(name, RANKED - 2L, found())
    }

    @Test fun aHiddenPhotoLeavesTheResultsAndUndoReturnsIt() = each {
        search()
        world.hidden = setOf(6L)
        assertTrue(name, revalidate())
        assertEquals(name, RANKED - 6L, found())
        world.hidden = emptySet()
        assertTrue(name, revalidate())
        assertEquals(name, RANKED, found())
    }

    /** People serves no scope while it reads a new library; that is no lost access. */
    @Test fun resultsHoldWhilePeopleFollowsTheLibrary() = each {
        search()
        world.scope = null
        assertTrue(name, revalidate())
        assertEquals(name, RANKED, found())
    }

    @Test fun anotherPhotoAccessEndsAllResultsAtOnce() = each {
        for (access in listOf("only the photos the user picked", null)) {
            world.access = "all photos"
            search()
            assertEquals(name, RANKED, found())
            world.access = access
            assertFalse("$name on $access", revalidate())
            assertNull(name, found())
            assertTrue(name, revoked())
            // Not even when the old access comes back.
            world.access = "all photos"
            revalidate()
            assertNull(name, found())
        }
    }

    @Test fun aSearchThatALibraryChangeOvertakesStartsAgain() = each {
        var changes = 1
        during = { if (changes-- > 0) world.change { rows -> rows.filter { it.id != 4L } } }
        search()
        assertEquals("$name: in the library as it became", RANKED - 4L, found())
    }

    @Test fun aSearchWhoseAccessGoesHalfwayFindsNothing() = each {
        during = { world.access = "only the photos the user picked"; world.change { it } }
        search()
        assertNull(name, found())
        assertTrue(name, revoked())
    }

    /** A library that never comes to rest ends the search with a reason, never in a search without end. */
    @Test fun aLibraryThatKeepsChangingEndsTheSearch() = each {
        during = { world.change { it } }
        search()
        assertNull(name, found())
        assertFalse("$name still runs", state() == FaceSearchState.Searching || state() == FindSimilarState.Searching ||
            state() is SceneSearchState.Searching)
    }

    @Test fun aClosedSearchStaysClosedWhenTheLibraryChanges() {
        ByFace(World()).run { search(); session.clear(); follow { it + photo(7) }; assertEquals(FaceSearchState.Idle, state()) }
        Similar(World()).run { search(); session.clear(); follow { it + photo(7) }; assertEquals(FindSimilarState.Idle, state()) }
        Scenes(World()).run { search(); session.clear(); follow { it + photo(7) }; assertEquals(SceneSearchState.Idle, state()) }
    }

    /** The offer to open a person's album shows their name of today. */
    @Test fun thePersonOnFaceResultsCanBeRenamed() = ByFace(World()).run {
        search()
        assertEquals("Ada", (state() as FaceSearchState.Results).personName)
        personNow = "Ada Lovelace"
        follow { it }
        assertEquals("Ada Lovelace", (state() as FaceSearchState.Results).personName)
        // Between two groupings nobody has a name.
        personNow = null
        follow { it }
        assertEquals("Ada Lovelace", (state() as FaceSearchState.Results).personName)
    }

    @Test fun thePoseOrderHoldsInAChangedLibrary() = Similar(World()).run {
        search()
        // Photo 6 has the reference's pose (0), the others none of it.
        val body = FloatArray(PoseDescriptor.SIZE) { if (it % 3 == 0) 1f else 0f }
        poses = (RANKED + 0L).associateWith { if (it == 6L || it == 0L) body else FloatArray(PoseDescriptor.SIZE) }
        runBlocking { session.setPose(true) }
        val byPose = found()!!
        assertEquals("the pose decides", 6L, byPose.first())
        assertEquals("over the same photos", RANKED.toSet(), byPose.toSet())
        follow { rows -> rows.filter { it.id != 4L } }
        assertEquals(byPose - 4L, found())
        assertTrue(results()!!.poseEnabled)
        runBlocking { session.setPose(false) }
        assertEquals("the order of likeness, still without it", RANKED - 4L, found())
        follow { rows -> rows + photo(4) }
        assertEquals(RANKED, found())
        // A change while the poses are compared: the answer has the library as it became.
        duringPose = { world.change { rows -> rows.filter { it.id != 2L } }; revalidate() }
        runBlocking { session.setPose(true) }
        assertEquals(byPose - 2L, found())
    }

    /** Asked again for a newer library, the scenes on screen stay until there are new ones. */
    @Test fun scenesAskedAgainStayUntilTheAnswer() = Scenes(World()).run {
        search()
        world.change { it + photo(7) }
        during = { assertEquals("while asking", RANKED, found()) }
        ask(keepShown = true)
        assertEquals(RANKED, found())
        assertEquals(world.scope, (state() as SceneSearchState.Results).scope)
        // The index is not ready for this library: what was found holds.
        during = {}
        val rows = world.rows
        world.change { emptyList() }
        ask(keepShown = true)
        world.rows = rows
        assertEquals(RANKED, found())
        // Face discovery off: nothing holds.
        world.access = null
        ask(keepShown = true)
        assertNull(found())
    }

    @Test fun onlyAnEditMakesARowAnotherPhoto() {
        assertTrue(photo(1).sameContentAs(photo(1)))
        assertTrue(photo(1, favourite = true, name = "b.jpg", generation = 5).sameContentAs(photo(1)))
        assertFalse(photo(1, size = 2).sameContentAs(photo(1)))
        assertFalse(photo(2).sameContentAs(photo(1)))
        // Rows without the facts that show an edit: any change counts.
        assertFalse(photo(1, size = 0, generation = 5).sameContentAs(photo(1, size = 0)))
        assertTrue(photo(1, size = 0).sameContentAs(photo(1, size = 0)))
    }

    @Test fun aListFollowsTheLibraryInItsOwnOrder() {
        val rows = (1L..4L).map { photo(it) }
        val list = listOf(rows[2], rows[0], rows[3])
        assertSame("nothing changed", list, currentResults(list, rows.reversed()))
        val liked = photo(1, favourite = true)
        val now = currentResults(list, listOf(liked, rows[1], rows[2]))
        assertNotSame(list, now)
        assertEquals(listOf(rows[2], liked), now)
    }

    /** Vectors of photos 2, 4, 6 and 1, as [RANKED]; 3 and 5 look like something else. */
    private class Index(
        override val modelVersion: String, private val size: Int, indexed: Iterable<Long> = 1L..6L,
        private val current: () -> Boolean
    ) : VisualVectorSource {
        private val rows = indexed.map { id -> VisualMedia("k$id", "1", null) to like(id, size) }
        override fun isCurrent() = current()
        override fun page(after: VisualVectorCursor?, limit: Int) = rows
            .filter { after == null || it.first.key > after.mediaKey }.take(limit)
            .map { (media, vector) -> VisualIndexedVector(media, modelVersion, vector,
                VisualVectorCursor("e", modelVersion, media.key, null)) }
        override fun lookup(media: VisualMedia) = rows.firstOrNull { it.first == media }?.second
    }

    private companion object {
        /** What every search finds, best first. */
        val RANKED = listOf(2L, 4L, 6L, 1L)
        const val WORDS = "child on the beach"
        val ADA = PersonKey("native-ada")

        fun uri(id: Long) = "content://media/external_primary/images/media/$id"
        fun photo(
            id: Long, size: Long = 1_000 + id, favourite: Boolean = false, name: String = "synthetic-$id.jpg",
            generation: Long = 1
        ) = MediaRecord(id, uri(id), name, "DCIM/Camera/", size, id * 1_000, false, modifiedAtSeconds = 100 + id,
            providerVersion = "v", generationModified = generation, widthPixels = 40, heightPixels = 30,
            isFavorite = favourite, favoriteKnown = true)

        fun observation(id: Long) = NativeFaceObservationId("%032x".format(id))
        fun axis(size: Int) = FloatArray(size).also { it[0] = 1f }
        /** How much photo [id] is like the question. */
        fun like(id: Long, size: Int): FloatArray {
            val rank = RANKED.indexOf(id)
            val likeness = if (rank < 0) 0f else 0.92f - rank * 0.03f
            return FloatArray(size).also {
                it[0] = likeness
                it[1 + id.toInt()] = sqrt(1f - likeness * likeness)
            }
        }
    }
}
