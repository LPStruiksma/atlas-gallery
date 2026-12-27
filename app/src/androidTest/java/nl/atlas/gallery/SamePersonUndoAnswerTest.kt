package nl.atlas.gallery

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Random
import java.util.UUID
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.FaceMetric
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #1199: Undo after a Yes or a No in "Same person?", with real taps on the real screen, host and
 * store. The faces are drawings; two questions: 5 and 4 photos of the one, 3 and 2 of the other.
 */
@RunWith(AndroidJUnit4::class)
class SamePersonUndoAnswerTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(target.cacheDir, "same-undo-" + UUID.randomUUID())
    private lateinit var store: FaceIndexStore
    private lateinit var host: PeopleDiscoveryHost
    private lateinit var epoch: String

    private var composing by mutableStateOf(true)
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)

    @After fun cleanup() {
        composing = false
        compose.waitForIdle()
        if (::host.isInitialized) host.pause()
        PeopleScanWorkRuntime.clear()
        if (::store.isInitialized) store.close()
        dir.deleteRecursively()
    }

    @Test fun aWrongAnswerIsTakenBack() {
        open()
        val before = live()

        compose.tap(hasTestTag(YES))
        asks(3, 2, "1 open question")
        offersUndo()
        look("same-1199-after-yes-light")
        dark = true
        look("same-1199-after-yes-dark")
        fontScale = 2f
        look("same-1199-after-yes-dark-200")
        fontScale = 1f
        dark = false

        compose.tap(hasTestTag(UNDO))
        asks(5, 4, "2 open questions")
        assertSamePeople(before, live())
        compose.awaitThat("one step only", WAIT_MS) { !compose.exists(hasTestTag(UNDO)) }
        look("same-1199-after-undo-light")

        compose.tap(hasTestTag(NO))
        asks(3, 2, "1 open question")
        offersUndo()
        look("same-1199-after-no-light")
        compose.tap(hasTestTag(UNDO))
        asks(5, 4, "2 open questions")
        assertSamePeople(before, live())
    }

    @Test fun nothingIsTakenBackAfterAnotherChange() {
        open()
        compose.tap(hasTestTag(YES))
        offersUndo()
        val answered = live()
        // Somebody is named on another way than this screen.
        val group = answered.clusters.unknownClusters.first { it.members.size == 3 }
        assertTrue(host.review(PeopleClusterReviewCommand(answered,
            PeopleReviewAction.NameCluster(group.id, PersonKey("native-other"), "Synthetic Ada"))))
        val changed = live()
        compose.tap(hasTestTag(UNDO))
        compose.awaitThat("the reason", WAIT_MS) {
            compose.exists(hasText("The people changed in the meantime. Please answer again."))
        }
        compose.awaitThat("a question", WAIT_MS) { compose.exists(hasTestTag(YES)) }
        assertSamePeople(changed, live())
        look("same-1199-refused-light")
        dark = true
        look("same-1199-refused-dark")
        fontScale = 2f
        look("same-1199-refused-dark-200")
    }

    private fun offersUndo() = compose.awaitThat("Undo", WAIT_MS) { compose.exists(hasTestTag(UNDO)) }

    private fun look(name: String) {
        compose.waitForIdle()
        compose.awaitScreenStill(name)
        saveUiEvidence("$name.png")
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

    private fun asks(first: Int, second: Int, count: String) =
        compose.awaitThat("$first and $second faces, $count", WAIT_MS) {
            listOf("$first faces", "$second faces", count).all { compose.exists(hasText(it), useUnmergedTree = true) }
        }

    private fun newHost(): PeopleDiscoveryHost {
        val file = File(dir.apply { mkdirs() }, "faces.db")
        val context: Context = object : ContextWrapper(target) {
            override fun getDatabasePath(name: String): File = file
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?
            ): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, factory)
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?
            ): SQLiteDatabase = SQLiteDatabase.openDatabase(
                file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        }
        store = FaceIndexStore(context)
        return PeopleDiscoveryHost(
            store = store,
            photoGrantCurrent = { true },
            inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
            readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            },
            faceCropDecoder = FaceCropDecoder { uri, _ ->
                val id = uri.substringAfterLast('/').toInt()
                SyntheticFace.bitmap(SyntheticFace.Spec(240, 300, 0.44f + 0.01f * (id % 10), 0.5f, 1.1f + 0.04f * (id % 7)))
            })
    }

    private fun open() {
        host = newHost()
        host.start("gallery-1", (1L..14L).map(::photo))
        epoch = checkNotNull(store.activeEpoch())
        val (a, b) = lookAlikes(171)
        val (c, d) = lookAlikes(172, a, b)
        for (face in List(5) { a } + List(4) { b } + List(3) { c } + List(2) { d }) {
            val lease = checkNotNull(store.claim(epoch, 60_000))
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(face), SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        assertEquals(listOf(5, 4, 3, 2), checkNotNull(host.reviewState(epoch)).clusters.unknownClusters.map { it.members.size })
        val people = PeopleHomeSummary(epoch, "synthetic", emptyMap(), emptyList())
        compose.activityRule.scenario.onActivity { applyAtlasSystemBars(it.window) }
        compose.setContent {
            if (composing) AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        SamePersonQueueRoute(host, people) {}
                    }
                }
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
        const val WAIT_MS = 30_000L
        const val YES = "atlas-same-queue-yes"
        const val NO = "atlas-same-queue-no"
        const val UNDO = "atlas-same-queue-undo"
    }
}
