package nl.atlas.gallery

import android.view.View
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas as BitmapCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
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
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster
import nl.atlas.gallery.featurepeople.splitpreview.REVIEW_SETTLE_MS
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewFace
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewGroup
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewScreen
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewStatus
import nl.atlas.gallery.featurepeople.splitpreview.SplitPreviewUiModel
import nl.atlas.gallery.featurepeopleui.DetectedFaceReviewCandidate
import nl.atlas.gallery.featurepeopleui.DetectedFaceReviewKey
import nl.atlas.gallery.featurepeopleui.DetectionReviewChoice
import nl.atlas.gallery.featurepeopleui.NativeFaceReviewQueue
import nl.atlas.gallery.featurepeopleui.NativePersonAlbum
import nl.atlas.gallery.featurepeopleui.NativeReviewActionSnapshot
import nl.atlas.gallery.featurepeopleui.NativeReviewScope
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.SamePersonQueueItem
import nl.atlas.gallery.featurepeopleui.UnknownFacesReviewScreen
import nl.atlas.gallery.featurepeopleui.groupWithMost
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.testkit.OpenWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    private fun show(scale: Float = 1f, dark: Boolean = false, name: String = "",
                     content: @Composable () -> Unit) {
        shot = Shot(name, scale, dark, content)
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
        compose.waitForIdle()
    }

    /** One state, light and dark; [act] brings the screen into the state first. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shoot(name: String, vararg scales: Float = floatArrayOf(1f), act: () -> Unit = {},
                      dialog: Boolean = false, content: @Composable () -> Unit) {
        for (scale in scales) for (dark in listOf(false, true)) {
            val file = File(JVM_SCREENSHOT_DIR,
                "$name-${(scale * 100).toInt()}-${if (dark) "dark" else "light"}.png")
            check(!file.exists() || file.delete()) { "cannot delete ${file.absolutePath}" }
            show(scale, dark, name, content)
            act()
            compose.waitForIdle()
            val record = RoborazziOptions(taskType = RoborazziTaskType.Record)
            // A dialog is a window of its own, so the whole screen is captured with it.
            if (dialog) captureScreenRoboImage(file.path, roborazziOptions = record)
            else compose.onRoot().captureRoboImage(file.path, roborazziOptions = record)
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
                           undo: Boolean = false, error: String? = null, busy: Boolean = false,
                           onMark: () -> Unit = {}, onAnswer: (Boolean) -> Unit = {},
                           opening: SamePersonOpening? = null, notice: SamePersonNotice? = null,
                           face: @Composable (NativeFaceObservationId) -> Unit = { Portrait(it) }
    ) = SamePersonQueueScreen(
        item = item, open = open, loaded = loaded, skippedSome = skipped, onShowSkipped = {},
        markSubject = first, markOther = second, actionBusy = busy, canUndoMixed = undo,
        onToggleSubject = {}, onToggleOther = {}, onMarkMixed = onMark, onUndoMixed = {},
        face = face, onAnswer = onAnswer, onSkip = {}, onClose = {},
        onNameSubject = {}, onNameOther = {}, nameError = error, opening = opening, notice = notice)

    /** #170: the question with every face of a side to look at, [chosen] of them to be taken out. */
    @Composable
    private fun OpenSide(item: SamePersonQueueItem, subject: Boolean?, chosen: Int? = null) {
        val person = if (subject == false || item.subjectName == null) BEN else MILA
        val all = remember { if (subject == false) faces(MILA, item.otherFaces, 20) else faces(person, item.subjectFaces) }
        SamePerson(item, opening = SamePersonOpening(remember {
            SamePersonSides().apply {
                if (subject != null) open(item, subject, null)
                if (chosen != null) choose(all.drop(2).take(chosen).toSet())
            }
        }, all) { _, _ -> })
    }

    @Test fun recordsAnOpenSide() {
        shoot("170-same-closed", 1f, 2f) { OpenSide(named, null) }
        shoot("170-same-open", 1f, 2f) { OpenSide(named, true) }
        shoot("170-same-choosing", 1f, 2f) { OpenSide(named, false, 3) }
        shoot("170-same-all-chosen", 1f) { OpenSide(unnamed, true, 6) }
        recorded()
    }

    @Config(qualifiers = LANDSCAPE)
    @Test fun recordsAnOpenSideInLandscape() {
        shoot("170-land-same-closed") { OpenSide(named, null) }
        shoot("170-land-same-open", 1f, 2f) { OpenSide(named, true) }
        shoot("170-land-same-choosing") { OpenSide(named, false, 3) }
        recorded()
    }

    @Config(qualifiers = UNFOLDED)
    @Test fun recordsAnOpenSideUnfolded() {
        shoot("170-unfolded-same-open") { OpenSide(named, true) }
        recorded()
    }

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
        shoot("1898-same-changed", 1f, 2f) { SamePerson(named, notice = SamePersonNotice.Changed {}) }
        shoot("1898-same-saving", 1f) { SamePerson(named, notice = SamePersonNotice.Saving, busy = true) }
        recorded()
    }

    /** The merge question as the queue asks it, both portraits in. */
    @Composable
    private fun MergeDialog(name: String? = null, error: String? = null, loading: Boolean = false) {
        SamePerson(named)
        PersonMergeConfirm(name, NativePersonAlbum(PersonKey("synthetic-ada"), "Ada", faces(ADA, 24), emptyList()),
            onDismiss = {}, onMerge = {},
            portraits = {
                SamePersonMergeFaces(portraitBitmap(face(MILA, 0)) to (name ?: "Unnamed group"),
                    portraitBitmap(face(ADA, 0)).takeIf { !loading } to "Ada")
            }, loading = loading, error = error, onRetry = {})
    }

    private fun inDialog(text: String) =
        compose.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    /** Every line can be brought fully into view, and the faces stay clear of the buttons. */
    private fun assertDialogReachable(faceTag: String, confirmTag: String, vararg lines: String) {
        val button = compose.onNodeWithTag(confirmTag).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot.top
        for (line in lines) {
            val node = inDialog(line).performScrollTo().assertIsDisplayed().fetchSemanticsNode()
            assertEquals("$line is cut", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
            assertTrue("$line under the buttons", node.boundsInRoot.bottom <= button)
        }
        for (index in 0..1) {
            val face = compose.onNodeWithTag("$faceTag-$index").performScrollTo().fetchSemanticsNode()
            assertTrue("face $index under the buttons", face.boundsInRoot.bottom <= button)
        }
    }

    /** The phone's own text size: a dialog is a window of its own and only follows that one. */
    private val phoneText get() = RuntimeEnvironment.getApplication().resources.configuration.fontScale

    private fun assertMergeDialogsReachable() {
        for ((name, error, loading, line) in listOf(
            Merge(null, null, false, "These photos will be added to Ada."),
            Merge("Mila Verbeek", null, false, "Mila Verbeek and Ada will become one person."),
            Merge(null, null, true, "Loading faces…"),
            Merge(null, "Couldn’t save name. Try again.", false, "Couldn’t save name. Try again."),
            Merge(null, "Face unavailable. Try again.", false, "Face unavailable. Try again.")
        )) {
            show(phoneText) { MergeDialog(name, error, loading) }
            assertDialogReachable("atlas-same-queue-merge-face", "atlas-person-merge-confirm",
                name ?: "Unnamed group", "Ada", line)
        }
    }

    private data class Merge(val name: String?, val error: String?, val loading: Boolean, val line: String)

    @Config(qualifiers = LANDSCAPE)
    @Test fun landscapeMergeDialogKeepsEveryLineReachable() {
        assertMergeDialogsReachable()
        // Small enough that the question is read without scrolling.
        show { MergeDialog() }
        assertTrue(inDialog("These photos will be added to Ada.").fetchSemanticsNode()
            .let { it.boundsInRoot.height >= it.size.height - 1f })
    }

    @Config(qualifiers = LANDSCAPE, fontScale = 2f)
    @Test fun landscapeLargeTextMergeDialogKeepsEveryLineReachable() = assertMergeDialogsReachable()

    @Config(fontScale = 2f)
    @Test fun largeTextMergeDialogKeepsEveryLineReachable() = assertMergeDialogsReachable()

    private fun scrolled() = compose.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    @Test fun nextQuestionStartsAtItsTopWithEmptyTicks() {
        var item by mutableStateOf(named)
        show(2f) { SamePerson(item, first = item === named) }
        compose.onNodeWithTag("atlas-same-queue-other-mixed").performScrollTo()
        assertTrue("the question scrolls", scrolled() > 0f)
        compose.onAllNodesWithTag("atlas-selection-sphere", useUnmergedTree = true).assertCountEquals(1)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { Snapshot.withMutableSnapshot { item = unnamed } }
        // The tick takes 200 ms to fade.
        compose.mainClock.advanceTimeBy(64)
        compose.onNodeWithText("Name first group").assertExists()
        compose.onAllNodesWithTag("atlas-selection-sphere", useUnmergedTree = true).assertCountEquals(0)
        assertEquals(0f, scrolled(), 0f)
    }

    /** Marks the first question, then taps the same spot again on the question that replaces it. */
    private fun assertSlowDoubleTapAnswersNothing(scale: Float) {
        var item by mutableStateOf(named)
        val answers = mutableListOf<Boolean>()
        show(scale) {
            SamePerson(item, second = item === named, onMark = { item = unnamed },
                onAnswer = { answers += it })
        }
        val yes = compose.onNodeWithTag("atlas-same-queue-yes")
        val spot = compose.onNodeWithTag("atlas-same-queue-confirm-mixed")
            .fetchSemanticsNode().boundsInRoot.center
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { click(spot) }
        compose.mainClock.advanceTimeBy(300)
        assertTrue("the next question shows", item === unnamed)
        assertTrue("Yes took the spot", yes.fetchSemanticsNode().boundsInRoot.contains(spot))
        compose.onRoot().performTouchInput { click(spot) }
        compose.mainClock.advanceTimeBy(50)
        assertEquals("the second tap answered the next question", emptyList<Boolean>(), answers)
        // TalkBack never sees a disabled button, and its own activation answers.
        yes.assertIsEnabled()
        compose.mainClock.advanceTimeBy(REVIEW_SETTLE_MS)
        yes.performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeBy(50)
        assertEquals(listOf(true), answers)
    }

    @Test fun largeTextSlowDoubleTapDoesNotAnswerTheNextQuestion() = assertSlowDoubleTapAnswersNothing(2f)

    @Config(qualifiers = LANDSCAPE)
    @Test fun landscapeSlowDoubleTapDoesNotAnswerTheNextQuestion() = assertSlowDoubleTapAnswersNothing(1f)

    @Test fun firstQuestionAnswersAtOnceAndCloseRestsWhileBusy() {
        val answers = mutableListOf<Boolean>()
        var busy by mutableStateOf(false)
        show { SamePerson(named, busy = busy, onAnswer = { answers += it }) }
        compose.onNodeWithTag("atlas-same-queue-close").assertIsEnabled()
        compose.onNodeWithTag("atlas-same-queue-no").performClick()
        compose.runOnIdle { assertEquals(listOf(false), answers); busy = true }
        compose.onNodeWithTag("atlas-same-queue-close").assertIsNotEnabled()
    }

    @Config(qualifiers = UNFOLDED)
    @Test fun wideTallWindowKeepsTheWholeFace() {
        shoot("v05-unfolded-same-question") { SamePerson(named) }
        show { SamePerson(named, face = { Box(Modifier.fillMaxSize().testTag("face-${it.localHex}")) }) }
        val face = compose.onNodeWithTag("face-${named.subjectSamples.first().localHex}")
            .fetchSemanticsNode().size
        assertEquals(0.78f, face.width.toFloat() / face.height, 0.02f)
        recorded()
    }

    /** Three-button navigation in landscape: a 48 dp bar at the right. */
    @Config(qualifiers = LANDSCAPE)
    @Test fun sideNavigationBarCoversNothing() {
        lateinit var view: View
        val bar = WindowInsetsCompat.Builder().setInsets(
            WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 48 * 3, 0)).build()
        fun right(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.right
        fun assertClear(vararg tags: String, content: @Composable () -> Unit) {
            show { view = LocalView.current; content() }
            compose.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(view, bar) }
            compose.waitForIdle()
            for (tag in tags) assertTrue("$tag under the bar", right(tag) <= (780 - 48) * 3f)
        }
        assertClear("atlas-same-queue-other", "atlas-same-queue-yes", "atlas-same-queue-undo") {
            SamePerson(named, undo = true)
        }
        assertClear("split-preview-group-1", "split-preview-accept") { Split(twoGroups) }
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
                         ready: Boolean = true, grant: String = this.grant, refreshing: Boolean = false,
                         access: String = "synthetic-access", busy: () -> Boolean = { false },
                         onNextPage: () -> Unit = {}) {
        Box(Modifier.fillMaxSize()) {
            Review(state, Modifier.statusBarsPadding().padding(bottom = 84.dp), queue, ready, grant, refreshing,
                access, busy, onNextPage)
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                AtlasGalleryNavigation(AtlasDestination.PEOPLE, onSelect = {})
            }
        }
    }

    @Composable
    private fun Review(state: PeopleClusterReviewState?, modifier: Modifier,
                       queue: NativeFaceReviewQueue? = null, ready: Boolean = true, grant: String = this.grant,
                       refreshing: Boolean = false, access: String = "synthetic-access",
                       busy: () -> Boolean = { false }, onNextPage: () -> Unit = {}) =
        UnknownFacesReviewScreen(
            queue = queue, currentPermissionEpoch = grant, currentSourceGeneration = index,
            liveReviewStateAtAction = { NativeReviewActionSnapshot(NativeReviewScope(grant, index), queue) },
            reviewBackendReady = ready,
            onDecide = {}, onClose = {}, modifier = modifier, onNextPage = onNextPage,
            busy = busy, photoAccess = access,
            clusterReview = state, liveClusterReviewAtAction = { state },
            onClusterReviewCommand = {}, refreshing = refreshing,
            clusterFacePreview = {
                Portrait(it, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).testTag("crop"))
            },
            clusterFaceLarge = { Portrait(it, Modifier.fillMaxSize().testTag("large-crop")) },
            sourcePreview = {
                Portrait(face(it.key.nativeFaceUid.takeLast(2).toInt(16) % 6, 3),
                    Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
            })

    private fun scrollTo(tag: String) =
        compose.onNodeWithTag("atlas-unknown-face-review-screen").performScrollToNode(hasTestTag(tag))

    private fun scrollToText(text: String) =
        compose.onNodeWithTag("atlas-unknown-face-review-screen").performScrollToNode(hasText(text))

    /** Sets the text without focus: a focused field's caret never lets the test clock idle. */
    private fun typeName(name: String) = compose.onNodeWithTag("atlas-group-name")
        .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(name)) }

    // The keyboard (#2044, #1898). Its inset comes in steps, as Android animates it.

    private lateinit var view: View

    private fun insets(px: Int) {
        ViewCompat.dispatchApplyWindowInsets(view, WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, STATUS_BAR, 0, 0))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px))
            .setVisible(WindowInsetsCompat.Type.ime(), px > 0).build())
    }

    private fun keyboard(px: Int) {
        compose.runOnUiThread { insets(px) }
        compose.waitForIdle()
    }

    private fun top(tag: String) =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y

    private fun scrollBy(px: Float) {
        compose.onNodeWithTag("atlas-unknown-face-review-screen")
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) }
        compose.waitForIdle()
    }

    /** New faces with "Find a person" open on one match, as the emulator's touch test has it. */
    private fun showDestination() {
        show { view = LocalView.current; NewFaces(review(NOOR to 1, people = listOf(MILA to "Mila Verbeek"))) }
        keyboard(0)
        compose.onNodeWithTag("atlas-group-1-destination-toggle-search")
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-group-1-destination-search")
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Mila")) }
        compose.waitForIdle()
    }

    /** A finger on its way to a person lands on that person, whatever the keyboard does meanwhile. */
    @Config(qualifiers = S24_PLUS)
    @Test fun aRowStaysPutWhileTheKeyboardOpensAndCloses() {
        showDestination()
        val steps = listOf(5, 60, 240, 610, KEYBOARD, 610, 240, 60, 5, 0)
        for (scrolled in listOf(0f, 40f, 300f)) {
            scrollBy(scrolled)
            val rows = listOf(OPTION, "atlas-group-1-destination-search", "atlas-group-name").associateWith(::top)
            for (px in steps) {
                keyboard(px)
                for ((tag, y) in rows) assertEquals("$tag, keyboard $px px, scrolled $scrolled", y, top(tag), 0.5f)
            }
            scrollBy(-scrolled)
        }
    }

    /** The headline folds with the scroll, and a row moves by exactly what the finger moved. */
    @Config(qualifiers = S24_PLUS)
    @Test fun theHeadlineFoldsWithoutMovingARow() {
        showDestination()
        val start = top(OPTION)
        val open = compose.onNodeWithTag("atlas-header-title").getUnclippedBoundsInRoot()
        for (step in 1..8) {
            scrollBy(30f)
            assertEquals("scrolled ${step * 30}", start - step * 30, top(OPTION), 1f)
        }
        val folded = compose.onNodeWithTag("atlas-header-title").getUnclippedBoundsInRoot()
        assertTrue("the headline is in the bar: $open, $folded", folded.top < open.top)
        for (step in 7 downTo 0) {
            scrollBy(-30f)
            assertEquals("scrolled back to ${step * 30}", start - step * 30, top(OPTION), 1f)
        }
        assertEquals(open, compose.onNodeWithTag("atlas-header-title").getUnclippedBoundsInRoot())
    }

    /**
     * The name field has the cursor and the keyboard is up: the question, the field, the names it
     * may be and the button stand between the faces (or the bar) and the keyboard.
     */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun assertNameFormClear(name: String, state: PeopleClusterReviewState, typed: String?, vararg rows: String) {
        for (dark in listOf(false, true)) OpenWindows {
            AtlasGalleryTheme(dark = dark) {
                view = LocalView.current
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Review(state, Modifier.statusBarsPadding())
                }
            }
        }.use { page ->
            insets(0)
            page.click("atlas-group-name")
            for (px in listOf(5, 300, 700, KEYBOARD)) { insets(px); page.settle(100) }
            page.settle(2_000)
            if (typed != null) { page.type("atlas-group-name", typed); page.settle(2_000) }
            view.captureRoboImage(File(JVM_SCREENSHOT_DIR, "$name-${if (dark) "dark" else "light"}.png").path,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))

            fun SemanticsNode.top() = positionInRoot.y
            fun SemanticsNode.bottom() = positionInRoot.y + size.height
            fun said(words: String) = page.nodes().first { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == words } == true
            }
            val keyboardTop = view.height - KEYBOARD
            val list = page.node("atlas-unknown-face-review-screen")
            assertEquals("the list ends at the keyboard", keyboardTop.toFloat(), list.bottom(), 2f)
            // Pinned faces stand over the form; unpinned ones scroll with it.
            val header = page.nodes().filter {
                it.config.getOrNull(SemanticsProperties.TestTag) == "atlas-unknown-group-header" &&
                    it.top() < page.node("atlas-group-name").top()
            }.maxByOrNull { it.top() }
            if (header != null) assertTrue("$name: an empty band over the faces",
                header.top() - list.top() <= 4 * 450 / 160f + 1f)
            val faces = header?.bottom() ?: list.top()
            val edge = maxOf(faces, list.top())
            assertTrue("$name: the field is clear", page.node("atlas-group-name").top() >= edge)
            assertTrue("$name: the question is clear", said("Who is this?").top() >= edge - 1f)
            for (row in rows) said(row).let {
                assertTrue("$name: $row is ${it.top()}..${it.bottom()}, keyboard $keyboardTop",
                    it.top() >= edge && it.bottom() <= keyboardTop)
            }
        }
    }

    @Config(qualifiers = S24_PLUS)
    @Test fun theNameFormStandsBetweenTheFacesAndTheKeyboard() {
        assertNameFormClear("v05-new-keyboard", review(NOOR to 12), null, "Create person")
        assertNameFormClear("v05-new-keyboard-typed", review(NOOR to 12), "Sam", "Create person")
        assertNameFormClear("v05-new-keyboard-suggestion", suggested, null,
            "Create person", "Looks like someone you know?", "Add", "Not Mila Verbeek")
        assertNameFormClear("v05-new-keyboard-duplicate", suggested, "ada", "Add", "Create another ada")
    }

    @Config(qualifiers = S24_PLUS, fontScale = 1.3f)
    @Test fun theNameFormStandsThereAtLargerTextToo() {
        assertNameFormClear("v05-new-keyboard-130", review(NOOR to 12), "Sam", "Create person")
    }

    /** The form can be taller than what a keyboard leaves of a low window: its end gives way, not the field. */
    @Config(qualifiers = LANDSCAPE)
    @Test fun theNameFieldStaysWholeOverALandscapeKeyboard() {
        val group = review(NOOR to 12, people = listOf(MILA to "Mila Verbeek", ADA to "Ada"), near = 0)
        // Scrolled on a little, the line of text is still in sight, so typing alone moves nothing back.
        for ((typed, away) in listOf(null to 0f, "ada" to 0f, "ada" to 50f)) for (keyboard in listOf(420, 480, 540)) OpenWindows {
            AtlasGalleryTheme(dark = false) {
                view = LocalView.current
                Surface(Modifier.fillMaxSize()) { Review(group, Modifier.statusBarsPadding()) }
            }
        }.use { page ->
            insets(0)
            page.click("atlas-group-name")
            for (px in listOf(5, 200, keyboard)) { insets(px); page.settle(100) }
            page.settle()
            if (away > 0f) {
                page.scroll("atlas-unknown-face-review-screen", away)
                assertEquals("the field is cut off first", page.node("atlas-unknown-face-review-screen").positionInRoot.y - away,
                    page.node("atlas-group-name").positionInRoot.y, 1f)
            }
            if (typed != null) page.type("atlas-group-name", typed)
            val list = page.node("atlas-unknown-face-review-screen")
            val field = page.node("atlas-group-name")
            val listTop = list.positionInRoot.y
            val top = field.positionInRoot.y
            assertTrue("typed $typed, scrolled $away, keyboard $keyboard: the field starts at $top, the list at $listTop", top >= listTop)
            assertTrue("typed $typed, scrolled $away, keyboard $keyboard: the field ends under the keyboard",
                top + field.size.height <= listTop + list.size.height)
        }
    }

    // See all faces (#1898).

    private fun facesOpen() =
        compose.onAllNodesWithTag("atlas-all-faces-page").fetchSemanticsNodes().isNotEmpty()

    /** The highest one on screen: pinned faces come last in the tree. */
    private fun highest(what: SemanticsMatcher) = compose.onAllNodes(what).let { all ->
        all[all.fetchSemanticsNodes().withIndex().minBy { it.value.positionInRoot.y }.index]
    }

    private fun seeAll() {
        highest(hasText("See all faces")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun sizeIn(tile: String, crop: String) = compose.onNode(hasTestTag(crop) and
        hasAnyAncestor(hasTestTag(tile)), useUnmergedTree = true).fetchSemanticsNode().size

    @Test fun theFacesPageShowsOneLargeFaceAndFullTiles() {
        show { NewFaces(review(NOOR to 12)) }
        seeAll()
        val hero = compose.onNodeWithTag("atlas-all-faces-hero").fetchSemanticsNode().size
        assertEquals("as large as a sharp crop is", 228 * 3, hero.width)
        assertEquals("a crop is square", hero.width, hero.height)
        val large = sizeIn("atlas-all-faces-hero", "large-crop")
        assertTrue("the face fills it: $large in $hero", large.width >= hero.width && large.height >= hero.height)
        compose.onNodeWithText("Face 1 of 12").assertIsDisplayed()
        compose.onNodeWithTag("atlas-all-faces-tile-0").assertIsSelected()
            .assertContentDescriptionEquals("Face 1 of 12")
        compose.onNodeWithTag("atlas-all-faces-tile-7").assertIsNotSelected().performClick()
        compose.onNodeWithTag("atlas-all-faces-tile-7").assertIsSelected()
        compose.onNodeWithTag("atlas-all-faces-tile-0").assertIsNotSelected()
        compose.onNodeWithText("Face 8 of 12").assertIsDisplayed()
    }

    /** The keyboard goes when the page takes the window focus, and the faces under it change rows. */
    private fun assertFacesPageOutlivesTheKeyboard(state: PeopleClusterReviewState) {
        show { view = LocalView.current; NewFaces(state) }
        keyboard(900)
        seeAll()
        compose.onNodeWithTag("atlas-all-faces-tile-1").performSemanticsAction(SemanticsActions.OnClick)
        for (px in listOf(500, 40, 0)) {
            keyboard(px)
            assertTrue("open with $px px of keyboard", facesOpen())
        }
        compose.onNodeWithTag("atlas-all-faces-tile-1").assertIsSelected()
        compose.onNodeWithTag("atlas-all-faces-back").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertFalse(facesOpen())
    }

    @Test fun theFacesPageOutlivesTheKeyboard() = assertFacesPageOutlivesTheKeyboard(review(NOOR to 12))
    @Test fun theFacesPageOutlivesTheKeyboardBesideAMatch() = assertFacesPageOutlivesTheKeyboard(suggested)
    @Config(qualifiers = LANDSCAPE)
    @Test fun theFacesPageOutlivesTheKeyboardInLandscape() = assertFacesPageOutlivesTheKeyboard(review(NOOR to 12))

    /** The highest name field on screen, and what is typed in it. */
    private fun field() = highest(hasTestTag("atlas-group-name"))
    private fun typed() = field().fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun type(name: String) {
        field().performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(name)) }
        compose.waitForIdle()
    }

    /**
     * Every scan batch and every refused tap hands the page new objects of the same groups, and
     * every new photo another catalogue epoch: with the same photo access all of it stays.
     */
    @Test fun theSameAccessKeepsThePlaceTheTypedNameAndTheFacesPage() {
        val groups = review(NOOR to 6, BEN to 5, ADA to 4)
        var state by mutableStateOf(groups)
        var epoch by mutableStateOf(grant)
        var loading by mutableStateOf(false)
        show {
            NewFaces(state.copy(permissionEpoch = epoch), ready = !loading, grant = epoch, refreshing = loading)
        }
        fun reload(with: PeopleClusterReviewState) { compose.runOnIdle { state = with }; compose.waitForIdle() }
        fun regroup(add: List<Int> = emptyList(), remove: List<Int> = emptyList()) = reload(state.copy(
            clusters = FaceClusterer.update(state.clusters, remove = remove.map { face(BEN, it) }, add = add.map {
                FaceEmbedding(face(BEN, it), "synthetic-v05", FloatArray(8).also { v -> v[1] = 1f })
            })))
        // Each group is its faces and its card, so this is the second one.
        compose.onNodeWithTag("atlas-unknown-face-review-screen").performScrollToIndex(2)
        scrollBy(300f)
        compose.onAllNodesWithText("6 faces").assertCountEquals(0)
        type("Sam")
        val place = field().fetchSemanticsNode().positionInRoot.y
        fun stays() {
            assertEquals("the page stays where it was", place, field().fetchSemanticsNode().positionInRoot.y, 1f)
            assertEquals("Sam", typed())
        }
        compose.runOnIdle { loading = true }
        stays()
        compose.runOnIdle { loading = false; state = state.copy() }
        stays()
        compose.runOnIdle { epoch = "another-catalogue" }
        stays()

        // The group grows by a face that sorts first, so it gets another id too.
        seeAll()
        compose.onNodeWithTag("atlas-all-faces-tile-3").performSemanticsAction(SemanticsActions.OnClick)
        regroup(add = listOf(0))
        compose.onNodeWithText("6 faces in this group").assertIsDisplayed()
        compose.onNodeWithTag("atlas-all-faces-tile-4").assertIsSelected()
        regroup(remove = listOf(43))
        compose.onNodeWithText("5 faces in this group").assertIsDisplayed()
        regroup(remove = listOf(0, 40, 41, 42, 44))
        assertFalse("a group that is gone closes the page", facesOpen())

        compose.onNodeWithTag("atlas-unknown-face-review-screen").performScrollToIndex(0)
        compose.onAllNodesWithText("5 faces").assertCountEquals(0)
        assertEquals("and its name is on no other", "", typed())
    }

    /** Another photo access starts with nothing of the last one. */
    @Test fun anotherAccessStartsWithNothing() {
        val groups = review(NOOR to 6, BEN to 5, ADA to 4)
        var access by mutableStateOf("some-photos")
        show { NewFaces(groups, access = access) }
        compose.onNodeWithTag("atlas-unknown-face-review-screen").performScrollToIndex(2)
        scrollBy(300f)
        type("Kim")
        seeAll()
        assertEquals("Kim", typed())
        compose.onNodeWithText("5 faces in this group").assertIsDisplayed()
        compose.runOnIdle { access = "other-photos" }
        compose.waitForIdle()
        assertFalse(facesOpen())
        assertEquals("", typed())
        highest(hasText("6 faces")).assertIsDisplayed()
        compose.onNodeWithTag("atlas-unknown-face-review-screen").performScrollToIndex(2)
        assertEquals("", typed())
    }

    /** A typed name goes with most of its faces, and with nobody when that is not clear. */
    @Test fun aTypedNameGoesWithMostOfItsFaces() {
        fun group(vararg faces: Int) = UnknownFaceCluster(
            FaceClusterId(face(NOOR, faces.first())), faces.map { face(NOOR, it) }, null)
        val typedFor = (0..5).map { face(NOOR, it) }.toSet()
        fun of(vararg groups: UnknownFaceCluster) = groupWithMost(typedFor, groups.toList())
        val most = group(1, 2, 3)
        assertEquals(most to 3, of(group(0, 8, 9, 10, 11), most, group(4, 5)))
        assertEquals("a tie", null, of(group(0, 1, 2), group(3, 4, 5)))
        assertEquals("none of them left", null, of(group(8, 9)))
        assertEquals(null, of())
    }

    /** From a tap until its result is here no button sends anything, this one neither. */
    @Test fun moreUnknownFacesWaitsForThePage() {
        var busy by mutableStateOf(false)
        var asked = 0
        show {
            NewFaces(null, candidates(DetectionReviewChoice.LATER), busy = { busy }, onNextPage = { asked++ })
        }
        scrollToText("More unknown faces")
        val more = compose.onNodeWithText("More unknown faces")
        val tap = checkNotNull(more.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        // A second tap in the same frame: the button does not know yet.
        compose.runOnUiThread { busy = true; tap() }
        compose.waitForIdle()
        assertEquals("sent while the page still loads", 0, asked)
        more.assertIsNotEnabled()
        compose.runOnIdle { busy = false }
        more.assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, asked)
    }

    private val suggested by lazy {
        review(NOOR to 12, BEN to 5, people = listOf(MILA to "Mila Verbeek", ADA to "Ada"), near = 0)
    }

    /** Opens "Add these faces to Mila Verbeek?". */
    private fun openAdd() = compose.onNode(hasText("Add") and hasClickAction())
        .performSemanticsAction(SemanticsActions.OnClick)

    private fun assertAddDialogReachable() {
        show(phoneText) { NewFaces(suggested) }
        openAdd()
        compose.waitForIdle()
        inDialog("Add these faces to Mila Verbeek?").assertIsDisplayed()
        assertDialogReachable("atlas-group-confirm-face", "atlas-group-1-destination-confirm",
            "12 faces", "Mila Verbeek")
    }

    @Config(qualifiers = LANDSCAPE)
    @Test fun landscapeAddDialogKeepsEveryLineReachable() = assertAddDialogReachable()

    @Config(qualifiers = LANDSCAPE, fontScale = 2f)
    @Test fun landscapeLargeTextAddDialogKeepsEveryLineReachable() = assertAddDialogReachable()

    @Config(fontScale = 2f)
    @Test fun largeTextAddDialogKeepsEveryLineReachable() = assertAddDialogReachable()

    @Test fun recordsConfirmDialogs() = recordConfirmDialogs("v05")

    @Config(fontScale = 2f)
    @Test fun recordsLargeTextConfirmDialogs() = recordConfirmDialogs("v05")

    @Config(qualifiers = LANDSCAPE)
    @Test fun recordsLandscapeConfirmDialogs() = recordConfirmDialogs("v05-land")

    @Config(qualifiers = LANDSCAPE, fontScale = 2f)
    @Test fun recordsLandscapeLargeTextConfirmDialogs() = recordConfirmDialogs("v05-land")

    private fun recordConfirmDialogs(prefix: String) {
        shoot("$prefix-dialog-add", phoneText, act = { openAdd() }, dialog = true) { NewFaces(suggested) }
        shoot("$prefix-dialog-merge", phoneText, dialog = true) { MergeDialog("Mila Verbeek") }
        shoot("$prefix-dialog-merge-error", phoneText, dialog = true) {
            MergeDialog(error = "Couldn’t save name. Try again.")
        }
        recorded()
    }

    /** Half a split screen: short like a landscape phone, but as narrow as a portrait one. */
    @Config(qualifiers = "w360dp-h420dp-480dpi")
    @Test fun shortNarrowWindowKeepsCountLinkAndSixFaces() {
        val one = review(NOOR to 12)
        shoot("v05-short-new-group", 1f, 2f) { NewFaces(one) }
        for (scale in listOf(1f, 2f)) {
            show(scale) { NewFaces(one) }
            for (n in 1..6) compose.onNodeWithTag("atlas-group-face-$n").assertIsDisplayed()
                .getUnclippedBoundsInRoot().let { assertTrue("face $n is cut", it.right <= 345.dp) }
            for ((words, width) in listOf("12 faces" to 50.dp, "See all faces" to 70.dp))
                compose.onNodeWithText(words).assertIsDisplayed()
                    .getUnclippedBoundsInRoot().let {
                        assertTrue("$words is squeezed", it.right - it.left >= width * scale)
                    }
        }
        recorded()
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

    private val twoGroups = listOf(group("a", "Suggested person 1", NOOR, 41),
        group("b", "Suggested person 2", BEN, 3))

    @Test fun unsureFacesWithoutSuggestedGroupsKeepTheirActions() {
        val unsure = splitFaces(ADA, 5)
        var selected by mutableStateOf<String?>(null)
        var adjusted = 0
        val moved = mutableListOf<Pair<String, String?>>()
        val page = @Composable {
            SplitPreviewScreen(SplitPreviewUiModel(emptyList(), unsure), onAccept = {},
                onAdjust = { adjusted++ }, onCancel = {}, onManualSplit = {},
                onSelectFace = { selected = it }, onMoveFace = { face, to -> moved += face to to },
                selectedFaceHandle = selected,
                facePreview = { Portrait(NativeFaceObservationId(it!!), Modifier.size(48.dp)) })
        }
        shoot("v05-split-only-unsure", 1f, content = page)
        compose.onNodeWithText("No faces to split.").assertDoesNotExist()
        compose.onNodeWithText("No clear split").assertIsDisplayed()
        compose.onNodeWithTag("split-preview-unsure").assertIsDisplayed()
        compose.onNodeWithTag("split-preview-unsure-face-2").performClick()
        compose.onNodeWithText("See all 5 unsure faces").performClick()
        compose.onNodeWithTag("split-preview-move-to-unsure").performClick()
        compose.runOnIdle {
            assertEquals(unsure[1].handle, selected)
            assertEquals(1, adjusted)
            assertEquals(listOf<Pair<String, String?>>(unsure[1].handle to null), moved)
        }
        recorded()
    }

    @Test fun recordsSplitPreviewStates() {
        val two = twoGroups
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

    /** The folded header drops its count line, so the page itself carries it. */
    @Config(qualifiers = LANDSCAPE)
    @Test fun landscapeKeepsTheCountAndTheResult() {
        show { SamePerson(named) }
        compose.onNodeWithText("12 open questions").assertIsDisplayed()
        show { Split(twoGroups) }
        compose.onNodeWithText("2 suggested people, 44 faces").assertIsDisplayed()
        shoot("v05-land-split-none") { Split(twoGroups.take(1)) }
        compose.onNodeWithText("No clear split").assertIsDisplayed()
        recorded()
    }

    @Config(qualifiers = LANDSCAPE)
    @Test fun recordsLandscape() {
        shoot("v05-land-same-question", 1f, 2f) { SamePerson(named) }
        shoot("1898-land-same-changed") { SamePerson(named, notice = SamePersonNotice.Changed {}) }
        shoot("v05-land-same-marked") { SamePerson(named, first = true, second = true) }
        shoot("v05-land-new-suggestion", 1f, 2f) { NewFaces(suggested) }
        shoot("v05-land-split-ready") { Split(twoGroups) }
        recorded()
    }

    private companion object {
        const val LANDSCAPE = "w780dp-h360dp-land-480dpi"
        const val UNFOLDED = "w690dp-h840dp-480dpi"
        const val S24_PLUS = "w384dp-h832dp-450dpi"
        const val STATUS_BAR = 125
        const val KEYBOARD = 918
        const val OPTION = "atlas-group-1-destination-option-1"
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
private fun Portrait(id: NativeFaceObservationId, modifier: Modifier = Modifier.fillMaxSize()) =
    Canvas(modifier.clipToBounds()) { portrait(id) }

internal fun portraitBitmap(id: NativeFaceObservationId) = ImageBitmap(192, 192).also {
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, BitmapCanvas(it), Size(192f, 192f)) {
        portrait(id)
    }
}

private fun DrawScope.portrait(id: NativeFaceObservationId) {
    val number = id.localHex.takeLast(4).toInt(16)
    val person = number / 0x100
    val i = number % 0x100
    val skin = Color(listOf(0xFFE8B896, 0xFFC68B65, 0xFFF0C8A8, 0xFF9A6646, 0xFFD9A07A, 0xFFE8B896)[person % 6])
    val hair = Color(listOf(0xFF6B4A32, 0xFF1E1E26, 0xFF8A6A48, 0xFF2A1D18, 0xFF3B2A20, 0xFFB08A5A)[person % 6])
    val top = Color(listOf(0xFF7E3F3F, 0xFF3F5F7E, 0xFF4F6B4A, 0xFF8A7A3E, 0xFF5B4B7A, 0xFF40616B)[(person + i) % 6])
    val (sky, wall) = listOf(0xFFB9C7D8 to 0xFF8795A8, 0xFFE6D3B8 to 0xFFB79A78,
        0xFFC9D8C4 to 0xFF8CA28A, 0xFF6F7C90 to 0xFF3E4858)[(i + person) % 4]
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
        Size(r * 0.6f, r * 0.36f), style = Stroke(r * 0.07f))
}
