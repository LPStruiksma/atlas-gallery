package nl.atlas.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewFace
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewGroup
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewScreen
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewStatus
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewUiModel
import nl.atlas.gallery.featurepeopleui.DetectedFaceReviewCandidate
import nl.atlas.gallery.featurepeopleui.DetectedFaceReviewKey
import nl.atlas.gallery.featurepeopleui.DetectionReviewChoice
import nl.atlas.gallery.featurepeopleui.NativeFaceReviewQueue
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.SamePersonQueueItem
import nl.atlas.gallery.featurepeopleui.UnknownFacesReviewScreen
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * BRAND-V05 (#789): JVM renders (1080 x 2340, light and dark, 100% and 200%
 * text, and a landscape phone) of Same person?, New faces and Split this
 * group, recorded by the ordinary unit-test run under
 * app/build/outputs/roborazzi/. Invented names and painted faces only; the
 * emulator journeys are the Android proof.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PeopleReviewJvmScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private class Shot(val name: String, val scale: Float, val dark: Boolean,
                       val content: @Composable () -> Unit)

    private var shot by mutableStateOf<Shot?>(null)
    private var started = false
    private val files = mutableListOf<File>()

    /** One state, light and dark; [act] brings the screen into the state first. */
    private fun shoot(name: String, vararg scales: Float = floatArrayOf(1f), act: () -> Unit = {},
                      content: @Composable () -> Unit) {
        if (!started) {
            started = true
            compose.setContent {
                shot?.let { now ->
                    key(now) {
                        AtlasGalleryTheme(dark = now.dark) {
                            val density = LocalDensity.current
                            CompositionLocalProvider(
                                LocalDensity provides Density(density.density, now.scale)
                            ) {
                                Surface(Modifier.fillMaxSize(),
                                    color = MaterialTheme.colorScheme.background) { now.content() }
                            }
                        }
                    }
                }
            }
        }
        for (scale in scales) for (dark in listOf(false, true)) {
            val file = File(JVM_SCREENSHOT_DIR,
                "$name-${(scale * 100).toInt()}-${if (dark) "dark" else "light"}.png")
            check(!file.exists() || file.delete()) { "cannot delete ${file.absolutePath}" }
            shot = Shot(name, scale, dark, content)
            compose.waitForIdle()
            act()
            compose.waitForIdle()
            compose.onRoot().captureRoboImage(file.path,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            files += file
        }
    }

    private fun recorded() = files.forEach { assertTrue(it.path, it.length() > 0) }

    // ---- Same person? ------------------------------------------------------

    private val named = SamePersonQueueItem(PersonPageTarget.Named(PersonKey("synthetic-mila")),
        "Mila Verbeek", 214, faces(MILA, 4), FaceClusterId(face(MILA, 20)), 38, faces(MILA, 4, 20))
    private val unnamed = SamePersonQueueItem(
        PersonPageTarget.Unnamed(FaceClusterId(face(BEN, 0))), null, 6, faces(BEN, 2),
        FaceClusterId(face(NOOR, 0)), 1, faces(NOOR, 1))

    @Composable
    private fun SamePerson(item: SamePersonQueueItem?, open: Int = 12, loaded: Boolean = true,
                           skipped: Boolean = false, first: Boolean = false, second: Boolean = false,
                           undo: Boolean = false, error: String? = null) = SamePersonQueueScreen(
        item = item, open = open, loaded = loaded, skippedSome = skipped, onShowSkipped = {},
        markSubject = first, markOther = second, actionBusy = false, canUndoMixed = undo,
        onToggleSubject = {}, onToggleOther = {}, onMarkMixed = {}, onUndoMixed = {},
        face = { Portrait(it) }, onAnswer = {}, onSkip = {}, onClose = {},
        onNameSubject = {}, onNameOther = {}, nameError = error)

    @Test fun recordsSamePersonStates() {
        shoot("v05-same-question", 1f, 2f) { SamePerson(named) }
        shoot("v05-same-marked", 1f, 2f) { SamePerson(named, second = true) }
        shoot("v05-same-few-faces", 1f) { SamePerson(unnamed, open = 1, undo = true) }
        shoot("v05-same-error", 1f, 2f) {
            SamePerson(named, undo = true, error = "Group changed. Try again.")
        }
        shoot("v05-same-empty", 1f, 2f) { SamePerson(null, open = 0) }
        shoot("v05-same-skipped", 1f, 2f) { SamePerson(null, open = 0, skipped = true) }
        shoot("v05-same-loading", 1f) { SamePerson(null, open = 0, loaded = false) }
        recorded()
    }

    // ---- New faces ---------------------------------------------------------

    private val grant = "synthetic-grant"
    private val index = "synthetic-index"

    /** Group vectors a fixed angle apart; [near] people suggest, strangers do not. */
    private fun review(vararg groups: Pair<Int, Int>, people: List<Pair<Int, String>> = emptyList(),
                       near: Int? = null): PeopleClusterReviewState {
        val model = "synthetic-v05"
        fun vector(axis: Int, i: Int, toward: Int? = null) = FloatArray(8).also {
            it[axis] = 1f
            if (toward != null) it[toward] = 1.2f
            it[7] = i * 0.0001f
        }
        var state = PeopleClusterReviewState(grant, index, FaceClusterer.update(
            FaceClusterState.empty(model, 8, ClusterPolicy.SFACE_CONSERVATIVE),
            add = people.flatMapIndexed { axis, (person, _) ->
                (0 until 24).map { FaceEmbedding(face(person, it), model, vector(axis, it)) }
            }))
        for ((person, name) in people) {
            val group = state.clusters.unknownClusters.single { face(person, 0) in it.members }
            state = reviewPeopleCluster(state, PeopleReviewAction.NameCluster(
                group.id, PersonKey("synthetic-person-$person"), name))!!
        }
        return state.copy(clusters = FaceClusterer.update(state.clusters,
            add = groups.flatMapIndexed { n, (person, count) ->
                (0 until count).map {
                    FaceEmbedding(face(person, 40 + it), model,
                        vector(people.size + n, it, near.takeIf { n == 0 }))
                }
            }))
    }

    private fun candidates(vararg decisions: DetectionReviewChoice) = NativeFaceReviewQueue(
        grant, index, decisions.mapIndexed { i, decision ->
            DetectedFaceReviewCandidate(
                DetectedFaceReviewKey("%032x".format(900 + i), "synthetic-media-$i", "r1", "d1", grant, 0),
                "Detected face ${i + 1}", "Found on this device. Not a named person.", decision)
        }, totalVisibleObservations = 48, hasMore = true)

    /** The page as the app shows it: 56 dp host previews with 12 dp corners, list above the tab pill. */
    @Composable
    private fun NewFaces(state: PeopleClusterReviewState?, queue: NativeFaceReviewQueue? = null,
                         ready: Boolean = true) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 84.dp)) {
                UnknownFacesReviewScreen(
                    queue = queue, currentPermissionEpoch = grant, currentSourceGeneration = index,
                    liveReviewStateAtAction = { null }, reviewBackendReady = ready,
                    onDecide = {}, onClose = {}, modifier = Modifier.weight(1f), onNextPage = {},
                    clusterReview = state, liveClusterReviewAtAction = { state },
                    onClusterReviewCommand = {},
                    clusterFacePreview = {
                        Portrait(it, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
                    },
                    sourcePreview = {
                        Portrait(face(it.key.nativeFaceUid.takeLast(2).toInt(16) % 6, 3),
                            Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
                    })
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                AtlasGalleryNavigation(AtlasDestination.PEOPLE, onSelect = {})
            }
        }
    }

    private fun scrollTo(tag: String) =
        compose.onNodeWithTag("atlas-unknown-face-review-screen").performScrollToNode(hasTestTag(tag))

    private fun scrollToText(text: String) =
        compose.onNodeWithTag("atlas-unknown-face-review-screen").performScrollToNode(hasText(text))

    /** Sets the text without focus: a focused field's caret never lets the test clock idle. */
    private fun typeName(name: String) = compose.onNodeWithTag("atlas-group-name")
        .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(name)) }

    private val suggested by lazy {
        review(NOOR to 12, BEN to 5, people = listOf(MILA to "Mila Verbeek", ADA to "Ada"), near = 0)
    }

    @Test fun recordsNewFacesGroups() {
        val one = review(NOOR to 12)
        shoot("v05-new-group", 1f, 2f) { NewFaces(one) }
        shoot("v05-new-named", 1f, 2f, act = { typeName("Sam") }) { NewFaces(one) }
        shoot("v05-new-suggestion", 1f, 2f) { NewFaces(suggested) }
        shoot("v05-new-duplicate", 1f, 2f, act = { typeName("ada") }) { NewFaces(suggested) }
        val pair = review(NOOR to 2, BEN to 1)
        shoot("v05-new-few-faces", 1f) { NewFaces(pair) }
        shoot("v05-new-read-only", 1f) { NewFaces(one, ready = false) }
        recorded()
    }

    @Test fun recordsNewFacesSplit() {
        val one = review(NOOR to 60)
        shoot("v05-new-split", 1f, 2f, act = {
            scrollToText("Some faces are different")
            compose.onNodeWithText("Some faces are different").performClick()
            for (n in listOf(2, 7)) {
                scrollTo("atlas-group-1-destination-face-$n")
                compose.onNodeWithTag("atlas-group-1-destination-face-$n").performClick()
            }
        }) { NewFaces(one) }
        shoot("v05-new-split-actions", 1f, 2f, act = {
            scrollToText("Some faces are different")
            compose.onNodeWithText("Some faces are different").performClick()
            scrollTo("atlas-group-1-destination-face-2")
            compose.onNodeWithTag("atlas-group-1-destination-face-2").performClick()
            scrollToText("Move selected face")
        }) { NewFaces(one) }
        recorded()
    }

    @Test fun recordsNewFacesPeopleAndCandidates() {
        val people = review(people = listOf(MILA to "Mila Verbeek", ADA to "Ada"))
        shoot("v05-new-people", 1f, 2f) { NewFaces(people) }
        val queue = candidates(DetectionReviewChoice.UNREVIEWED, DetectionReviewChoice.LATER,
            DetectionReviewChoice.NOT_A_FACE, DetectionReviewChoice.UNREVIEWED)
        shoot("v05-new-candidates", 1f, 2f) { NewFaces(null, queue) }
        shoot("v05-new-candidates-read-only", 1f) { NewFaces(null, queue, ready = false) }
        val none = NativeFaceReviewQueue(grant, index, emptyList(), 0, false)
        shoot("v05-new-empty", 1f, 2f) { NewFaces(null, none) }
        recorded()
    }

    // ---- Split this group --------------------------------------------------

    private fun splitFaces(person: Int, count: Int) =
        faces(person, count).map { SplitPreviewFace("synthetic-${it.localHex}", it.localHex) }

    private fun group(id: String, label: String, person: Int, count: Int) =
        SplitPreviewGroup(id, label, splitFaces(person, count))

    @Composable
    private fun Split(groups: List<SplitPreviewGroup>, unsure: List<SplitPreviewFace> = emptyList(),
                      status: SplitPreviewStatus = SplitPreviewStatus.READY,
                      selected: String? = null) = SplitPreviewScreen(
        model = SplitPreviewUiModel(groups, unsure, status = status),
        onAccept = {}, onAdjust = {}, onCancel = {}, onManualSplit = {}, onSelectFace = {},
        onMoveFace = { _, _ -> }, selectedFaceHandle = selected,
        facePreview = { handle ->
            if (handle != null) Portrait(NativeFaceObservationId(handle), Modifier.size(48.dp))
        })

    @Test fun recordsSplitPreviewStates() {
        val two = listOf(group("a", "Suggested person 1", NOOR, 41),
            group("b", "Suggested person 2", BEN, 3))
        val unsure = splitFaces(ADA, 2)
        shoot("v05-split-ready", 1f, 2f) { Split(two, unsure) }
        shoot("v05-split-selected", 1f, 2f) { Split(two, unsure, selected = two[0].faces[1].handle) }
        shoot("v05-split-unsure", 1f, act = {
            compose.onNodeWithTag("split-preview-screen")
                .performScrollToNode(hasTestTag("split-preview-unsure"))
        }) { Split(two, unsure, selected = two[0].faces[1].handle) }
        shoot("v05-split-none", 1f, 2f) { Split(two.take(1)) }
        shoot("v05-split-empty", 1f) { Split(emptyList()) }
        shoot("v05-split-loading", 1f) { Split(emptyList(), status = SplitPreviewStatus.LOADING) }
        shoot("v05-split-error", 1f, 2f) { Split(emptyList(), status = SplitPreviewStatus.ERROR) }
        recorded()
    }

    @Config(qualifiers = "w780dp-h360dp-land-480dpi")
    @Test fun recordsLandscape() {
        shoot("v05-land-same-question") { SamePerson(named) }
        shoot("v05-land-same-marked") { SamePerson(named, first = true, second = true) }
        shoot("v05-land-new-suggestion") { NewFaces(suggested) }
        shoot("v05-land-split-ready") {
            Split(listOf(group("a", "Suggested person 1", NOOR, 41),
                group("b", "Suggested person 2", BEN, 3)))
        }
        recorded()
    }

    private companion object {
        const val MILA = 0
        const val NOOR = 1
        const val BEN = 2
        const val ADA = 3

        fun face(person: Int, i: Int) =
            NativeFaceObservationId("%032x".format(person * 0x100 + i + 1))

        fun faces(person: Int, count: Int, from: Int = 0) =
            (from until from + count).map { face(person, it) }
    }
}

/** A painted face: one look per invented person, a new pose and light per face. */
@Composable
private fun Portrait(id: NativeFaceObservationId, modifier: Modifier = Modifier.fillMaxSize()) {
    val number = id.localHex.takeLast(4).toInt(16)
    val person = number / 0x100
    val i = number % 0x100
    val skin = Color(listOf(0xFFE8B896, 0xFFC68B65, 0xFFF0C8A8, 0xFF9A6646, 0xFFD9A07A, 0xFFE8B896)[person % 6])
    val hair = Color(listOf(0xFF6B4A32, 0xFF1E1E26, 0xFF8A6A48, 0xFF2A1D18, 0xFF3B2A20, 0xFFB08A5A)[person % 6])
    val top = Color(listOf(0xFF7E3F3F, 0xFF3F5F7E, 0xFF4F6B4A, 0xFF8A7A3E, 0xFF5B4B7A, 0xFF40616B)[(person + i) % 6])
    val (sky, wall) = listOf(0xFFB9C7D8 to 0xFF8795A8, 0xFFE6D3B8 to 0xFFB79A78,
        0xFFC9D8C4 to 0xFF8CA28A, 0xFF6F7C90 to 0xFF3E4858)[(i + person) % 4]
    Canvas(modifier.clipToBounds()) {
        drawRect(Brush.verticalGradient(listOf(Color(sky), Color(wall))))
        val c = Offset(size.width * (0.44f + (i % 3) * 0.06f), size.height * (0.42f + (i % 2) * 0.04f))
        val r = size.minDimension * (0.25f + (i % 4) * 0.02f)
        drawOval(top, Offset(c.x - r * 1.9f, c.y + r * 1.25f), Size(r * 3.8f, r * 4f))
        drawRect(skin, Offset(c.x - r * 0.32f, c.y + r * 0.6f), Size(r * 0.64f, r * 0.9f))
        drawOval(hair, Offset(c.x - r * 1.12f, c.y - r * 1.4f),
            Size(r * 2.24f, r * (if (person % 2 == 0) 3.1f else 2.1f)))
        drawOval(skin, Offset(c.x - r * 0.86f, c.y - r * 1.02f), Size(r * 1.72f, r * 2.12f))
        val ink = Color(0xFF2B2B33)
        drawCircle(ink, r * 0.08f, Offset(c.x - r * 0.36f, c.y - r * 0.08f))
        drawCircle(ink, r * 0.08f, Offset(c.x + r * 0.36f, c.y - r * 0.08f))
        drawArc(ink, 25f, 130f, false, Offset(c.x - r * 0.3f, c.y + r * 0.25f),
            Size(r * 0.6f, r * 0.36f), style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.07f))
    }
}
