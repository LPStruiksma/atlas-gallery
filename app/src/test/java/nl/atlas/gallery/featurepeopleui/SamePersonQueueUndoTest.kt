package nl.atlas.gallery.featurepeopleui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import java.util.Random
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.PeopleOptIn
import nl.atlas.gallery.PeopleOptInMemory
import nl.atlas.gallery.PeoplePowerState
import nl.atlas.gallery.PeopleScanScheduling
import nl.atlas.gallery.PublishedFaceScope
import nl.atlas.gallery.SamePersonQueueRoute
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.FaceMetric
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.awaitStoreReaders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #1199: Undo after a Yes or a No in "Same person?", on the real screen, host and store. Two
 * questions about invented people: 5 and 4 photos of the one, 3 and 2 of the other.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SamePersonQueueUndoTest {
    @get:Rule val compose = createComposeRule()

    private val store = FaceIndexStore(RuntimeEnvironment.getApplication())
    private val host = PeopleDiscoveryHost(
        store = store,
        photoGrantCurrent = { true },
        photoGrantToken = { "synthetic-full-grant" },
        optInMemory = object : PeopleOptInMemory {
            private var optIn: PeopleOptIn? = null
            private var published: PublishedFaceScope? = null
            override fun load() = optIn
            override fun save(value: PeopleOptIn?) { optIn = value }
            override fun loadPublished() = published
            override fun savePublished(value: PublishedFaceScope?) { published = value }
        },
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })
    private lateinit var epoch: String

    private var shown by mutableStateOf(true)

    @After fun cleanup() {
        shown = false
        compose.waitForIdle()
        awaitStoreReaders()
        host.pause()
        PeopleScanWorkRuntime.clear()
        store.close()
    }

    @Test fun aWrongYesIsTakenBack() = answerAndUndo("yes")

    @Test fun aWrongNoIsTakenBack() = answerAndUndo("no")

    /** The list is read again some time after an answer; Undo still brings the question back. */
    @Test fun undoAlsoWorksAfterTheListWasReadAgain() = answerAndUndo("yes") {
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        asks(3, 2, "1 open question")
    }

    private fun answerAndUndo(answer: String, meanwhile: () -> Unit = {}) {
        open()
        val before = live()
        assertFalse("nothing to undo yet", shows(UNDO))
        tap("atlas-same-queue-$answer")
        asks(3, 2, "1 open question")
        wait("Undo") { shows(UNDO) }
        assertNotEquals(before.clusters.reviews, live().clusters.reviews)
        meanwhile()
        tap("atlas-same-queue-undo")
        asks(5, 4, "2 open questions")
        assertSamePeople(before, live())
        assertSamePeople(before, checkNotNull(store.peopleReview(epoch)).let {
            before.copy(clusters = it.clusters, names = it.names) })
        assertFalse("one step only", shows(UNDO))
        // And the question can be answered again.
        tap("atlas-same-queue-$answer")
        asks(3, 2, "1 open question")
    }

    @Test fun undoAfterTheLastQuestionBringsItBack() {
        open()
        tap("atlas-same-queue-yes")
        asks(3, 2, "1 open question")
        wait("the first answer is written") { shows(UNDO) }
        val before = live()
        tap("atlas-same-queue-no")
        wait("no questions") { shows(hasText("No open questions.")) && shows(UNDO) }
        tap("atlas-same-queue-undo")
        // Only the second answer: the first Yes stands.
        asks(3, 2, "1 open question")
        assertSamePeople(before, live())
        assertFalse(shows(UNDO))
    }

    @Test fun nothingIsTakenBackAfterAnotherChange() {
        open()
        tap("atlas-same-queue-yes")
        wait("Undo") { shows(UNDO) }
        val answered = live()
        // Somebody is named on another way than this screen.
        val group = answered.clusters.unknownClusters.first { it.members.size == 3 }
        assertTrue(host.review(PeopleClusterReviewCommand(answered, PeopleReviewAction.NameCluster(
            group.id, nl.atlas.gallery.featurepeople.cluster.PersonKey("native-other"), "Ada"))))
        val changed = live()
        wait("Undo is still there to say so") { shows(UNDO) }
        tap("atlas-same-queue-undo")
        wait("the reason") { shows(hasText("The people changed in the meantime. Please answer again.")) }
        assertFalse(shows(UNDO))
        assertSamePeople(changed, live())
        // From the list read after that change: a tap while it replaces the old one is meant for neither.
        wait("the next question") { shows(hasText("Ada")) && shows(hasTestTag("atlas-same-queue-yes")) }
        tap("atlas-same-queue-no")
        wait("the message goes with the next answer") { !shows(hasText("The people changed", substring = true)) }
    }

    @Test fun anUndoThatCannotBeSavedCanBeTappedAgain() {
        open()
        val before = live()
        tap("atlas-same-queue-yes")
        wait("Undo") { shows(UNDO) }
        val answered = live()
        store.writableDatabase.execSQL("CREATE TRIGGER refuse BEFORE UPDATE ON cluster_generation " +
            "BEGIN SELECT RAISE(ABORT, 'synthetic refusal'); END")
        tap("atlas-same-queue-undo")
        wait("the reason") { shows(hasText("Couldn’t undo. Try again.")) }
        assertSamePeople(answered, live())
        store.writableDatabase.execSQL("DROP TRIGGER refuse")
        tap("atlas-same-queue-undo")
        asks(5, 4, "2 open questions")
        assertSamePeople(before, live())
        assertFalse(shows(hasText("Couldn’t undo. Try again.")))
    }

    private fun live() = checkNotNull(host.liveReview(epoch) ?: host.reviewState(epoch))

    private fun assertSamePeople(expected: PeopleClusterReviewState, actual: PeopleClusterReviewState) {
        fun groups(state: PeopleClusterReviewState) =
            state.clusters.unknownClusters.map { it.id to it.members.toSet() }.toSet()
        assertEquals(groups(expected), groups(actual))
        assertEquals(expected.names, actual.names)
        assertEquals(expected.clusters.reviews.confirmed, actual.clusters.reviews.confirmed)
        assertEquals(expected.clusters.reviews.cannotLink, actual.clusters.reviews.cannotLink)
    }

    private fun asks(first: Int, second: Int, count: String) = try {
        wait("$first and $second faces, $count") {
            shows(hasText("$first faces")) && shows(hasText("$second faces")) && shows(hasText(count))
        }
    } catch (late: ComposeTimeoutException) {
        val texts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.Text] }
        throw AssertionError("${late.message}; the screen says $texts", late)
    }

    private fun tap(tag: String) {
        wait("$tag to tap") { shows(hasTestTag(tag)) }
        // The answers of a new question take a tap only after a moment.
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNode(hasTestTag(tag)).performClick()
        compose.waitForIdle()
    }

    private fun shows(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun wait(what: String, done: () -> Boolean) = compose.waitUntil(what, 20_000) {
        compose.waitForIdle()
        done()
    }

    private fun open() {
        host.start("gallery-1", (1L..14L).map(::photo))
        epoch = checkNotNull(store.activeEpoch())
        val (a, b) = lookAlikes(171)
        val (c, d) = lookAlikes(172, a, b)
        val faces = List(5) { a } + List(4) { b } + List(3) { c } + List(2) { d }
        for (face in faces) {
            val lease = checkNotNull(store.claim(epoch, 1_000))
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(face), SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        val state = checkNotNull(host.reviewState(epoch))
        assertEquals(listOf(5, 4, 3, 2), state.clusters.unknownClusters.map { it.members.size })
        compose.setContent {
            AtlasGalleryTheme(dark = true) {
                if (shown) SamePersonQueueRoute(host, PeopleHomeSummary(epoch, "synthetic", emptyMap(), emptyList())) {}
            }
        }
        asks(5, 4, "2 open questions")
    }

    private fun photo(id: Long) = FaceVisibleMedia(
        uri = "content://media/external_primary/images/media/$id",
        volumeName = "external_primary", isVideo = false, id = id,
        providerVersion = "synthetic-provider", generationModified = 10 + id,
        sizeBytes = 1_000L + id, modifiedAtSeconds = 1_700_000_000L + id, editorRevision = 0L,
        widthPixels = 480, heightPixels = 480, orientationDegrees = 0)

    /** Two invented faces enough alike to be asked about, not enough to be one group, and like nobody of [others]. */
    private fun lookAlikes(seed: Long, vararg others: FloatArray): Pair<FloatArray, FloatArray> {
        fun score(a: FloatArray, b: FloatArray): Double {
            val one = FaceMetric.SFACE.apply(a)
            val two = FaceMetric.SFACE.apply(b)
            return one.vector.indices.sumOf { one.vector[it].toDouble() * two.vector[it] } - (one.crowd + two.crowd) / 2.0
        }
        fun unit(raw: FloatArray): FloatArray {
            val length = kotlin.math.sqrt(raw.sumOf { it.toDouble() * it }).toFloat()
            return FloatArray(raw.size) { raw[it] / length }
        }
        val random = Random(seed)
        repeat(4_000) {
            val raw = FloatArray(SFaceModel.DIMENSION) { random.nextFloat() * 2f - 1f }
            val a = unit(raw)
            val b = unit(FloatArray(raw.size) { raw[it] * 0.45f + (random.nextFloat() * 2f - 1f) * 0.9f })
            if (score(a, b) in 0.315..0.335 && others.all { score(a, it) < 0.10 && score(b, it) < 0.10 }) return a to b
        }
        error("no two faces in the range that is asked about")
    }

    private companion object {
        val UNDO = hasTestTag("atlas-same-queue-undo")
    }
}
