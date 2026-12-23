package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.performScrollTo
import nl.atlas.gallery.testkit.awaitWindowSettled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * ROT-1 (#1192): turning the phone must not close what is open. These journeys
 * launch the real [MainActivity] (not the test-only ComponentActivity, whose
 * debug manifest suppresses recreation) and rotate the display for real, in both
 * directions, on invented media this test inserts and deletes.
 *
 * MainActivity declares no configChanges, so every rotation here is a new
 * Activity; what survives is exactly what the retained ViewModel carries
 * (RotationRoutes), never a Bundle, disk copy or process-death restore.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityRotationJourneyTest {
    private val fixtures = RotationFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule())
        .around(S24DisplayRule()).around(VideoAutoplayRule(on = true)).around(fixtures).around(compose)

    @After
    fun unfreezeRotation() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .setRotation(android.app.UiAutomation.ROTATION_FREEZE_0)
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
    }

    /** 1 + 2 of the unit's Done: same item, same list, and Back still reaches the grid. */
    @Test fun photoViewerKeepsTheSwipedItemThroughBothRotationsAndBackReachesTheGrid() {
        awaitTimeline()
        compose.tap(hasTestTag("atlas-timeline-media-${fixtures.photoIds[1]}"))
        awaitViewerPhoto()
        // Swipe once so the settled item differs from the one opened.
        compose.onNodeWithTag("atlas-viewer").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        val name = settledPhotoName()
        assertTrue("a fixture photo is shown: $name", name.startsWith("ATLAS_ROT1_"))

        rotateTo(landscape = true)
        awaitViewerPhoto()
        assertEquals("landscape shows the same photo", name, settledPhotoName())

        rotateTo(landscape = false)
        awaitViewerPhoto()
        assertEquals("back in portrait still the same photo", name, settledPhotoName())

        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("Back leaves the viewer for the grid", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-viewer")) &&
                compose.exists(hasTestTag("atlas-nav-photos"))
        }
    }


    /** ROT-1c: the real MainActivity holds a nested Details route over its original photo. */
    @Test fun detailsFolderPhotoKeepsItsStackThroughBothRotations() {
        awaitTimeline()
        val originalId = fixtures.photoIds[0]
        val siblingId = fixtures.photoIds[1]
        compose.tap(hasTestTag("atlas-timeline-media-${originalId}"))
        awaitViewerPhoto()
        val original = settledPhotoName()

        compose.tap(hasTestTag("atlas-viewer-details-open"))
        compose.awaitThat("Details sheet is open", timeoutMs = 30_000L) {
            compose.exists(hasTestTag("atlas-viewer-details"))
        }
        compose.onNodeWithTag("atlas-details-open-folder").performScrollTo().performClick()
        compose.awaitThat("folder from Details", timeoutMs = 30_000L) {
            compose.exists(hasTestTag("atlas-details-folder-album"))
        }
        val inFolder = hasAnyAncestor(hasTestTag("atlas-details-folder-album"))
        compose.awaitThat("sibling in folder", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-grid-media-${siblingId}-photo") and inFolder)
        }
        compose.tap(hasTestTag("atlas-grid-media-${siblingId}-photo") and inFolder)
        compose.awaitThat("nested photo above folder", timeoutMs = 30_000L) {
            compose.exists(hasTestTag("atlas-details-layer-photo"))
        }

        rotateTo(landscape = true)
        compose.awaitThat("landscape retains nested photo and folder", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-details-layer-photo"))
        }
        rotateTo(landscape = false)
        compose.awaitThat("portrait retains nested photo and folder", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-details-layer-photo"))
        }

        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.awaitThat("Back reveals folder", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-details-layer-photo")) &&
                compose.exists(hasTestTag("atlas-details-folder-album"))
        }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.awaitThat("Back reveals original Details", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-details-folder-album")) &&
                compose.exists(hasTestTag("atlas-viewer-details"))
        }
        assertEquals("Details is on original photo", original, settledPhotoName())
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.awaitThat("Back closes Details only", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-viewer-details")) &&
                compose.exists(hasTestTag("atlas-viewer"))
        }
        assertEquals("original viewer item remains", original, settledPhotoName())
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.awaitThat("Back reaches grid", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-viewer")) &&
                compose.exists(hasTestTag("atlas-nav-photos"))
        }
    }

    /** A dismissed Details stack cannot spring back on another ordinary rotation. */
    @Test fun dismissedDetailsDoNotReappearAfterRotation() {
        awaitTimeline()
        compose.tap(hasTestTag("atlas-timeline-media-${fixtures.photoIds[0]}"))
        awaitViewerPhoto()
        compose.tap(hasTestTag("atlas-viewer-details-open"))
        compose.awaitThat("Details", timeoutMs = 30_000L) {
            compose.exists(hasTestTag("atlas-viewer-details"))
        }
        compose.onNodeWithTag("atlas-details-open-day").performScrollTo().performClick()
        compose.awaitThat("day layer", timeoutMs = 30_000L) {
            compose.exists(hasTestTag("atlas-details-layer-day"))
        }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("day dismissed", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-details-layer-day"))
        }
        rotateTo(landscape = true)
        rotateTo(landscape = false)
        compose.awaitThat("day stays dismissed and Details stays open", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-details-layer-day")) &&
                compose.exists(hasTestTag("atlas-viewer-details"))
        }
    }

    /** 3: a playing video resumes at its position and keeps playing. */
    @Test fun playingVideoKeepsItsPositionAndPlayStateThroughRotation() {
        awaitTimeline()
        compose.tap(hasTestTag("atlas-timeline-media-${fixtures.videoId}"))
        compose.awaitThat("video player is up", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-viewer-video-player")) &&
                compose.exists(hasTestTag("atlas-video-play-pause"))
        }
        // VIDEO-AUTO (#1652): "Play videos automatically" (default ON) starts it; no tap.
        compose.awaitThat("video is playing and past 3 s", timeoutMs = 30_000L) {
            compose.exists(hasContentDescription("Pause video")) && (videoSeconds() ?: 0) >= 3
        }
        val before = checkNotNull(videoSeconds())

        rotateTo(landscape = true)
        compose.awaitThat("landscape video is back, playing", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-viewer-video-player")) &&
                compose.exists(hasContentDescription("Pause video"))
        }
        // The clock catches up with the player a moment after it is back on screen.
        compose.awaitThat("resumed within one second of where it was ($before s)", timeoutMs = 10_000L) {
            (videoSeconds() ?: 0) >= before - 1
        }
        val landscape = checkNotNull(videoSeconds())

        rotateTo(landscape = false)
        compose.awaitThat("portrait video is back, playing", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-viewer-video-player")) &&
                compose.exists(hasContentDescription("Pause video"))
        }
        compose.awaitThat("and again in portrait", timeoutMs = 10_000L) {
            (videoSeconds() ?: 0) >= landscape - 1
        }

        // A paused video stays paused through a rotation.
        compose.tap(hasTestTag("atlas-video-play-pause"))
        compose.awaitThat("paused", timeoutMs = 10_000L) {
            compose.exists(hasContentDescription("Play video"))
        }
        val paused = checkNotNull(videoSeconds())
        rotateTo(landscape = true)
        compose.awaitThat("paused video is back", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-viewer-video-player")) &&
                compose.exists(hasContentDescription("Play video"))
        }
        compose.awaitThat("paused at about the same place ($paused s)", timeoutMs = 10_000L) {
            videoSeconds()?.let { kotlin.math.abs(it - paused) <= 1 } == true
        }
        compose.awaitThat("and still paused: the restored entry is not a new autoplay (#1652)", timeoutMs = 5_000L) {
            compose.exists(hasContentDescription("Play video"))
        }
    }

    /** 4: an active search keeps its text through both rotations. */
    @Test fun searchTextSurvivesBothRotations() {
        awaitTimeline()
        compose.tap(hasTestTag("atlas-nav-search"))
        compose.awaitThat("search field", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-search-field"))
        }
        compose.typeText(hasTestTag("atlas-search-field"), "ATLAS_ROT1", KeyboardAfter.Hidden)
        compose.awaitThat("the field holds the typed text", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-search-field") and hasText("ATLAS_ROT1"))
        }
        compose.awaitThat("results for the typed text", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-search-declutter"))
        }

        rotateTo(landscape = true)
        compose.awaitThat("landscape keeps the text and its results", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-search-field") and hasText("ATLAS_ROT1")) &&
                compose.exists(hasTestTag("atlas-search-declutter"))
        }
        rotateTo(landscape = false)
        compose.awaitThat("portrait keeps the text and its results", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-search-field") and hasText("ATLAS_ROT1")) &&
                compose.exists(hasTestTag("atlas-search-declutter"))
        }
    }

    /**
     * ROT-1b (#1944): the step and the photo it started from survive both rotations, and Back
     * reopens that photo. The steps are opened on the retained stack directly, because this
     * fixture has no face or visual index; real results: FaceSearchRotationJourneyTest.
     */
    @Test fun faceChooserAndSimilarStepKeepTheirReferenceThroughBothRotations() {
        awaitTimeline()
        val mediaId = fixtures.photoIds[2]
        val name = openSearchStep(mediaId, face = true)
        rotateTo(landscape = true)
        assertReferenceAfterRotation(mediaId, face = true)
        rotateTo(landscape = false)
        assertReferenceAfterRotation(mediaId, face = true)
        backReopens(name)

        openSearchStep(mediaId, face = false)
        rotateTo(landscape = true)
        assertReferenceAfterRotation(mediaId, face = false)
        rotateTo(landscape = false)
        assertReferenceAfterRotation(mediaId, face = false)
        backReopens(name)
    }

    /** ROT-1b (#1944): a search last checked on another grant or publication does not come back. */
    @Test fun aSearchFromAnotherGrantOrPublicationClosesOnRotation() {
        awaitTimeline()
        val mediaId = fixtures.photoIds[2]
        openSearchStep(mediaId, face = true)
        staleGate { grants, epoch -> RotationRoutes.DeclutterGate(grants.copy(videos = !grants.videos), epoch) }
        rotateTo(landscape = true)
        assertTrue("another grant closes face search", !currentNav().holdsSearch)
        assertTrue(!compose.exists(hasTestTag("atlas-face-search")))

        openSearchStep(mediaId, face = false)
        staleGate { grants, epoch -> RotationRoutes.DeclutterGate(grants, epoch + 1) }
        rotateTo(landscape = false)
        assertTrue("another publication closes Find similar", !currentNav().holdsSearch)
        assertTrue(!compose.exists(hasTestTag("atlas-find-similar")))
    }

    private fun onViewModel(block: (GalleryViewModel) -> Unit) =
        compose.activityRule.scenario.onActivity { activity ->
            block(androidx.lifecycle.ViewModelProvider(activity)[GalleryViewModel::class.java])
        }

    /** Opens a search step as the viewer does, from [id] in the whole library; returns its file name. */
    private fun openSearchStep(id: Long, face: Boolean): String {
        var name = ""
        onViewModel { vm ->
            val items = vm.publishedInventory.value.items
            val photo = items.first { it.id == id && !it.isVideo }
            name = photo.name
            val origin = Same(items to photo.uri)
            vm.editNav {
                if (face) it.copy(faceOrigin = origin,
                    faceStep = nl.atlas.gallery.featuresearch.face.FaceSearchStep.PickFace(
                        photo, fromChooser = false))
                else it.copy(similarOrigin = origin,
                    similarStep = nl.atlas.gallery.featuresearch.visual.FindSimilarStep.Results)
            }
            vm.settleNav()
        }
        compose.awaitThat("the search step is open and its grant recorded", timeoutMs = 30_000L) {
            var recorded = false
            onViewModel { recorded = it.rotation.resultGate != null }
            recorded && compose.exists(hasTestTag(if (face) "atlas-face-search" else "atlas-find-similar"))
        }
        return name
    }

    private fun staleGate(change: (GalleryMediaGrant, Long) -> RotationRoutes.DeclutterGate) =
        onViewModel { vm ->
            val gate = requireNotNull(vm.rotation.resultGate)
            vm.rotation.resultGate = change(gate.grants, gate.epoch)
        }

    private fun currentNav(): NavPageState {
        lateinit var state: NavPageState
        onViewModel { state = it.navView.value.state }
        return state
    }

    private fun assertReferenceAfterRotation(id: Long, face: Boolean) {
        compose.awaitThat("the search step is drawn again", timeoutMs = 30_000L) {
            compose.exists(hasTestTag(if (face) "atlas-face-search" else "atlas-find-similar"))
        }
        val state = currentNav()
        assertTrue("route remains open after Activity recreation",
            if (face) state.faceStep is nl.atlas.gallery.featuresearch.face.FaceSearchStep.PickFace
            else state.similarStep == nl.atlas.gallery.featuresearch.visual.FindSimilarStep.Results)
        assertTrue("the exact original photo is retained",
            (if (face) state.faceOrigin else state.similarOrigin)
                ?.value?.second?.endsWith("/$id") == true)
    }

    /** Back from a step reopens the photo it started from; one more Back is the grid again. */
    private fun backReopens(name: String) {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        awaitViewerPhoto()
        assertEquals("Back reopens the photo the search started from", name, settledPhotoName())
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("Back reaches the grid", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-viewer")) && compose.exists(hasTestTag("atlas-nav-photos"))
        }
    }

    /** 5: a Declutter review keeps its card and its staged choices. */
    @Test fun declutterReviewKeepsItsPositionAndStagedChoicesThroughRotation() {
        compose.openAlbumsSection()
        val album = hasTestTag("atlas-album-card") and hasText(fixtures.album, substring = true)
        compose.awaitThat("synthetic album", timeoutMs = 60_000L) { compose.exists(album) }
        compose.tap(album) { compose.exists(hasTestTag("atlas-header-more")) }
        compose.tap(hasTestTag("atlas-header-more")) { compose.exists(hasTestTag("atlas-open-declutter")) }
        compose.tap(hasTestTag("atlas-open-declutter")) {
            compose.exists(hasTestTag("atlas-declutter-discard"))
        }
        // Set two photos aside; the third card is now the current one.
        repeat(2) { i ->
            compose.tap(hasTestTag("atlas-declutter-discard")) {
                compose.exists(hasText("Review staged (${i + 1})"))
            }
        }
        val card = declutterCardName()

        rotateTo(landscape = true)
        compose.awaitThat("landscape review keeps both choices", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-declutter-discard")) &&
                compose.exists(hasText("Review staged (2)"))
        }
        assertEquals("same card in landscape", card, declutterCardName())

        rotateTo(landscape = false)
        compose.awaitThat("portrait review keeps both choices", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-declutter-discard")) &&
                compose.exists(hasText("Review staged (2)"))
        }
        assertEquals("same card in portrait", card, declutterCardName())
    }

    private fun awaitTimeline() {
        compose.awaitThat("the Photos timeline with the fixtures", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-nav-photos")) &&
                fixtures.photoIds.all { compose.exists(hasTestTag("atlas-timeline-media-$it")) }
        }
        // The fixture inserts publish one by one (9 publications in ~2 s on the hosted
        // emulator). A viewer opened on a publication that is then replaced closes at
        // the access boundary, so tap only once the catalogue has stopped republishing.
        val vm = androidx.lifecycle.ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        var epoch = vm.publishedInventory.value.epoch
        var stableSince = android.os.SystemClock.uptimeMillis()
        compose.awaitThat("the Photos catalogue stops republishing", timeoutMs = 60_000L) {
            val now = vm.publishedInventory.value.epoch
            if (now != epoch) { epoch = now; stableSince = android.os.SystemClock.uptimeMillis() }
            !vm.busy.value && android.os.SystemClock.uptimeMillis() - stableSince >= 1_500L
        }
    }

    private fun awaitViewerPhoto() {
        compose.awaitThat("the photo viewer shows a photo", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-viewer")) &&
                compose.onAllNodes(hasContentDescription("Photo viewer: ", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    private fun settledPhotoName(): String {
        val names = compose.onAllNodes(hasContentDescription("Photo viewer: ", substring = true))
            .fetchSemanticsNodes().mapNotNull {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            }.map { it.removePrefix("Photo viewer: ") }.distinct()
        check(names.size == 1) { "expected one focused photo, saw $names" }
        return names.single()
    }

    /** Whole seconds shown in "m:ss / m:ss", or null while the row is not up. */
    private fun videoSeconds(): Int? {
        // The scrubber's own position survives layouts that hide the timecode (narrow landscape).
        compose.onAllNodesWithTag("atlas-video-frame-strip", useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
            ?.config?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
            ?.let { return (it.current / 1000f).toInt() }
        compose.onAllNodesWithTag("atlas-video-play-pill", useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
            ?.config?.getOrNull(SemanticsProperties.StateDescription)
            ?.let { label ->
                val parts = label.substringBefore(" of").trim().split(':').map { it.toIntOrNull() ?: return null }
                if (parts.size == 2) return parts[0] * 60 + parts[1]
            }
        val text = compose.onAllNodesWithTag("atlas-video-time", useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
            ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
            ?: return null
        val (minutes, seconds) = text.substringBefore(" /").trim().split(':')
            .map { it.toIntOrNull() ?: return null }.takeIf { it.size == 2 } ?: return null
        return minutes * 60 + seconds
    }

    private fun declutterCardName(): String =
        compose.onNode(hasText("ATLAS_ROT1_", substring = true))
            .fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }

    private fun activityIdentity(): Int {
        var identity = 0
        compose.activityRule.scenario.onActivity { identity = System.identityHashCode(it) }
        return identity
    }

    /** Real device rotation: MainActivity has no configChanges, so Android recreates it. */
    private fun rotateTo(landscape: Boolean) {
        val before = activityIdentity()
        InstrumentationRegistry.getInstrumentation().uiAutomation.setRotation(
            if (landscape) android.app.UiAutomation.ROTATION_FREEZE_90
            else android.app.UiAutomation.ROTATION_FREEZE_0)
        compose.waitUntil(30_000L) {
            compose.activityRule.scenario.state == androidx.lifecycle.Lifecycle.State.RESUMED &&
                activityIdentity() != before
        }
        compose.waitUntil(30_000L) {
            val root = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
                .maxByOrNull { it.boundsInRoot.width * it.boundsInRoot.height }?.boundsInRoot
            root != null && (root.width > root.height) == landscape
        }
        compose.awaitWindowSettled()
        compose.waitForIdle()
    }

    /** Five invented PNGs in one album and one 12 s clip, inserted and deleted by this rule. */
    private class RotationFixtures : TestRule {
        val album = "ATLAS-ROT1-" + java.util.UUID.randomUUID().toString().take(8)
        private val photoUris = mutableListOf<Uri>()
        private var videoUri: Uri? = null
        lateinit var context: Context
        val photoIds: List<Long> get() = photoUris.map { ContentUris.parseId(it) }
        val videoId: Long get() = ContentUris.parseId(requireNotNull(videoUri))

        override fun apply(base: Statement, description: Description): Statement =
            object : Statement() {
                override fun evaluate() {
                    val instrumentation = InstrumentationRegistry.getInstrumentation()
                    context = instrumentation.targetContext
                    listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                        .forEach {
                            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
                        }
                    clearGalleryInventoryCacheForTest(context)
                    try {
                        insertAll()
                        base.evaluate()
                    } finally {
                        (photoUris + listOfNotNull(videoUri)).forEach {
                            runCatching { context.contentResolver.delete(it, null, null) }
                        }
                    }
                }
            }

        private fun insertAll() {
            // Newest first at the top of the timeline: a few days ahead, one minute apart.
            val noon = java.time.LocalDate.now().plusDays(3).atTime(12, 0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            repeat(5) { i ->
                val taken = noon - i * 60_000L
                val uri = requireNotNull(context.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, "ATLAS_ROT1_$i.png")
                        put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/$album/")
                        put(MediaStore.Images.Media.DATE_TAKEN, taken)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    })) { "Could not create fixture $i" }
                photoUris += uri
                val bitmap = Bitmap.createBitmap(96 + i, 96, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.rgb(200 - 30 * i, 80 + 25 * i, 60 + 35 * i))
                    requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally {
                    bitmap.recycle()
                }
                check(context.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                    put(MediaStore.Images.Media.DATE_TAKEN, taken)
                }, null, null) == 1)
            }
            insertVideo(noon - 5 * 60_000L)
        }

        private fun insertVideo(taken: Long) {
            val file = File.createTempFile("rot-1192-", ".mp4", context.cacheDir)
            try {
                encodeVideo(file)
                val resolver = context.contentResolver
                val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, "ATLAS_ROT1_clip.mp4")
                        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/ATLAS-CLIPS-${album.removePrefix("ATLAS-ROT1-")}/")
                        put(MediaStore.Video.Media.DATE_TAKEN, taken)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    })).also { videoUri = it }
                requireNotNull(resolver.openOutputStream(uri)).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                check(resolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                    put(MediaStore.Video.Media.DATE_TAKEN, taken)
                }, null, null) == 1)
            } finally {
                file.delete()
            }
        }

        /** 12 s offline H.264 clip at 10 fps; first half cyan, second half magenta. */
        private fun encodeVideo(file: File) {
            val frames = 120
            val fps = 10
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, SIDE, SIDE)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 400_000)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerStarted = false
            var encoderStarted = false
            var track = -1
            val info = MediaCodec.BufferInfo()
            fun drain(ending: Boolean) {
                repeat(1_000) {
                    val output = encoder.dequeueOutputBuffer(info, 20_000L)
                    if (output == MediaCodec.INFO_TRY_AGAIN_LATER && !ending) return
                    if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        check(!muxerStarted)
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    } else if (output >= 0) {
                        val buffer = requireNotNull(encoder.getOutputBuffer(output))
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0) {
                            check(muxerStarted)
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buffer, info)
                        }
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        encoder.releaseOutputBuffer(output, false)
                        if (eos) return
                    }
                }
                error("Synthetic video encoder did not reach EOS")
            }
            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                encoderStarted = true
                for (frame in 0 until frames) {
                    var input = encoder.dequeueInputBuffer(100_000L)
                    while (input < 0) {
                        drain(false)
                        input = encoder.dequeueInputBuffer(100_000L)
                    }
                    requireNotNull(encoder.getInputImage(input)).use { fillYuv(it, frame < frames / 2) }
                    encoder.queueInputBuffer(input, 0, SIDE * SIDE * 3 / 2,
                        frame.toLong() * 1_000_000L / fps, 0)
                    drain(false)
                }
                var input = encoder.dequeueInputBuffer(100_000L)
                while (input < 0) {
                    drain(false)
                    input = encoder.dequeueInputBuffer(100_000L)
                }
                encoder.queueInputBuffer(input, 0, 0, frames.toLong() * 1_000_000L / fps,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(true)
            } finally {
                if (muxerStarted) muxer.stop()
                muxer.release()
                if (encoderStarted) encoder.stop()
                encoder.release()
            }
        }

        private fun fillYuv(image: Image, cyan: Boolean) {
            val value = if (cyan) byteArrayOf(170.toByte(), 128.toByte(), 40.toByte())
                else byteArrayOf(106.toByte(), 202.toByte(), 222.toByte())
            image.planes.forEachIndexed { index, plane ->
                val side = if (index == 0) SIDE else SIDE / 2
                for (row in 0 until side) for (col in 0 until side) {
                    plane.buffer.put(row * plane.rowStride + col * plane.pixelStride, value[index])
                }
            }
        }

        private companion object {
            const val SIDE = 240
        }
    }
}
