package nl.atlas.gallery

import android.content.Context
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import nl.atlas.gallery.featuregrid.ORIGINAL_PROPORTIONS_ACTION
import nl.atlas.gallery.testkit.assertFullyVisible
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.tap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #23: the real MainActivity and its dated Photos grid, not a mock navigator.
 * Invented MediaStore PNGs; capture both themes at 1080x2340.
 */
@RunWith(AndroidJUnit4::class)
class SharedPhotoLightJourneyTest : SharedPhotoJourneyTest(dark = false)

@RunWith(AndroidJUnit4::class)
class SharedPhotoDarkJourneyTest : SharedPhotoJourneyTest(dark = true)

abstract class SharedPhotoJourneyTest(private val dark: Boolean) {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val mixedSizes = listOf(
        240 to 160, 160 to 240, 180 to 180, 320 to 100, 100 to 320, 240 to 180)
    // Only the offscreen case needs a large dated catalogue. Restore the two
    // sort preferences after its disposable activity and fixtures are gone.
    private val fixtures = TestRule { base, description ->
        if (description.methodName == "viewerOpenTimingFromSyntheticGridTile") {
            SyntheticHeaderFixtures(sizes = listOf(4032 to 3024),
                folderOf = { "ATLAS-Flow3-Timing" }).apply(base, description)
        } else if (description.methodName == "nonGridStoryReturnFadesWithoutTile") {
            val today = java.time.LocalDate.now()
            val zone = java.time.ZoneId.systemDefault()
            SyntheticHeaderFixtures(
                sizes = mixedSizes,
                folderOf = { "ATLAS-Flow3-Story" },
                takenOf = { step, _ -> today.minusYears(step.toLong()).atTime(12, 0)
                    .atZone(zone).toInstant().toEpochMilli() },
                // Date in the name too: the scanner can drop DATE_TAKEN on PNGs,
                // and On this day needs the years-ago dates.
                nameOf = { step, taken -> datedFixtureName("F3S", step, taken) }
            ).apply(base, description)
        } else if (description.methodName != "offscreenSettledPhotoReturnsToItsOwnTile") {
            SyntheticHeaderFixtures(sizes = mixedSizes).apply(base, description)
        } else {
            object : Statement() {
                override fun evaluate() {
                    val context = InstrumentationRegistry.getInstrumentation().targetContext
                    val prefs = context.getSharedPreferences("atlas_media_sort", Context.MODE_PRIVATE)
                    val key = prefs.getString("pictures.key", null)
                    val direction = prefs.getString("pictures.direction", null)
                    try {
                        check(prefs.edit().putString("pictures.key", "DATE_CREATED")
                            .putString("pictures.direction", "DESCENDING").commit())
                        SyntheticHeaderFixtures(
                            sizes = List(OFFSCREEN_COUNT) { mixedSizes[it % mixedSizes.size] },
                            folderOf = { OFFSCREEN_FOLDER },
                            // The date is also in the name (IMG_yyyyMMdd_HHmmss), so the
                            // dated order holds when the emulator's scanner drops
                            // DATE_TAKEN on these PNGs (seen 12-08: all 40 under one day).
                            nameOf = { step, taken -> datedFixtureName("F3O", step, taken) }
                        ).apply(base, description).evaluate()
                    } finally {
                        check(prefs.edit().putString("pictures.key", key)
                            .putString("pictures.direction", direction).commit())
                    }
                }
            }
        }
    }
    private val mode = if (dark) "dark" else "light"

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(SharedPhotoNightRule(dark)).around(SharedPhotoScaleRule()).around(fixtures).around(compose)

    private val tile = SemanticsMatcher("authorized photo tile") { node ->
        val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
        tag.startsWith("atlas-timeline-media-") || tag.startsWith("atlas-grid-media-")
    }

    private fun firstTile(): String {
        compose.waitUntil(60_000L) {
            compose.onAllNodes(tile, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        return compose.onAllNodes(tile, useUnmergedTree = true).fetchSemanticsNodes()
            .first().config[SemanticsProperties.TestTag]
    }

    @Test fun photoTravelsFromMeasuredTileAndReturnsToSameCell() {
        val tileTag = firstTile()
        val a3Before = actionSamples(3)
        val a7Before = actionSamples(7)
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag(tileTag, useUnmergedTree = true).performClick()
            compose.mainClock.advanceTimeBy(80L)
            compose.waitForIdle()
            val moving = compose.onNodeWithTag("atlas-shared-photo-enter")
                .fetchSemanticsNode().boundsInRoot
            val viewer = compose.onNodeWithTag("atlas-viewer")
                .fetchSemanticsNode().boundsInRoot
            assertTrue("entry should expand from a measured thumbnail", moving.width < viewer.width)
            assertTrue("entry height should be smaller than full viewer", moving.height < viewer.height)
            saveUiEvidence("shared-23-enter-$mode.png")

            compose.mainClock.advanceTimeBy(320L)
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-photo-counter").assertExists()
            // A3 must publish while the viewer is still mounted, not on Back.
            compose.mainClock.autoAdvance = true
            compose.awaitThat("shared entry publishes A3 before Back") { actionSamples(3) > a3Before }
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("atlas-back").performClick()
            compose.mainClock.advanceTimeBy(80L)
            compose.waitForIdle()
            val returning = compose.onNodeWithTag("atlas-shared-photo-exit")
                .fetchSemanticsNode().boundsInRoot
            assertTrue("Back should contract the displayed photo", returning.width < viewer.width)
            saveUiEvidence("shared-23-exit-$mode.png")

            compose.mainClock.advanceTimeBy(320L)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitUntil(10_000L) {
            compose.onAllNodes(hasTestTag("atlas-viewer")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag(tileTag, useUnmergedTree = true).assertExists()
        compose.awaitThat("shared exit publishes A7") { actionSamples(7) > a7Before }

        // Reopen, move to a different settled photo, and Back. The original
        // thumbnail must not be reused for a different MediaStore URI.
        val reopenA3Before = actionSamples(3)
        captureReturnGridReference()
        compose.onNodeWithTag(tileTag, useUnmergedTree = true).performClick()
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
        compose.awaitThat("reopened focused preview is a Coil memory cache hit") {
            compose.onAllNodes(SemanticsMatcher("memory-cached focused preview") {
                it.config.getOrNull(ViewerPhotoPreviewMemoryHitKey) == true
            }, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.awaitThat("cached reopen publishes a fresh A3 before Back") {
            actionSamples(3) > reopenA3Before
        }
        val a4Before = actionSamples(4)
        val start = counter().substringBefore(" of ").toInt() - 1
        val target = if (start == 0) 1 else start - 1
        compose.onNodeWithTag("atlas-thumbnail-$target").performClick()
        compose.awaitThat("filmstrip target settled") { counter().startsWith("${target + 1} of ") }
        compose.awaitThat("filmstrip selection publishes A4 before Back") { actionSamples(4) > a4Before }
        compose.mainClock.advanceTimeBy(600L)
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("atlas-back").performClick()
            captureReturnMidpoint("flow3-paged-back-mid-$mode.png")
        } finally {
            compose.mainClock.autoAdvance = true
        }
        awaitClosed()
        returnGridReference?.recycle()
        returnGridReference = null
        saveUiEvidence("shared-23-far-scrub-$mode.png")
    }

    private fun captureReturnMidpoint(shot: String) {
        // Measurement is asynchronous; don't sample at a fixed time after Back.
        repeat(100) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            if (compose.onAllNodes(hasTestTag("atlas-shared-photo-exit"))
                    .fetchSemanticsNodes().isNotEmpty()) {
                compose.mainClock.advanceTimeBy(64L)
                compose.waitForIdle()
                // #1605 review: a Back before the sharp-gated preparation must
                // still travel toward the measured tile, not fade in place. A
                // ratio tile can be full width, so check motion, not size.
                val exit = compose.onNodeWithTag("atlas-shared-photo-exit")
                    .fetchSemanticsNode().boundsInRoot
                saveUiEvidence(shot)
                if (shot.startsWith("flow3-paged-back-mid-") ||
                    shot.startsWith("flow3-ratio-back-mid-")) {
                    assertMeasuredReturnGridGround(shot, exit)
                }
                compose.mainClock.advanceTimeBy(48L)
                compose.waitForIdle()
                val later = compose.onAllNodes(hasTestTag("atlas-shared-photo-exit"))
                    .fetchSemanticsNodes().firstOrNull()?.boundsInRoot
                assertTrue("Back midpoint should move the photo toward its tile: $exit then $later",
                    later != null && later != exit)
                compose.mainClock.advanceTimeBy(320L)
                return
            }
        }
        throw AssertionError("Settled synthetic photo did not start a measured return")
    }

    // #1633: a motion-only assertion missed the opaque-black midpoint. Compare
    // exposed pixels against this journey's already-rendered grid, rather than
    // accepting any bright overlay (or relying on a fixed paper colour).
    private var returnGridReference: android.graphics.Bitmap? = null

    private fun captureReturnGridReference() {
        returnGridReference?.recycle()
        returnGridReference = requireNotNull(InstrumentationRegistry.getInstrumentation()
            .uiAutomation.takeScreenshot()) { "no grid screenshot before Back" }
    }

    private fun assertMeasuredReturnGridGround(shotName: String, movingPhoto: androidx.compose.ui.geometry.Rect) {
        if (dark) return
        val reference = requireNotNull(returnGridReference) {
            "$shotName: no pre-open grid reference"
        }
        val shot = requireNotNull(InstrumentationRegistry.getInstrumentation()
            .uiAutomation.takeScreenshot()) { "no midpoint screenshot for $shotName" }
        try {
            val left = movingPhoto.left.toInt().coerceIn(0, shot.width)
            val right = movingPhoto.right.toInt().coerceIn(0, shot.width)
            val gutters = buildList {
                if (left > 36) add((left / 2).coerceIn(2, shot.width - 3))
                if (right < shot.width - 36) add(((right + shot.width) / 2).coerceIn(2, shot.width - 3))
            }
            // A full-width ratio photo still exposes the page above/below its
            // fitted moving frame. Sample those strips without touching it.
            val above = movingPhoto.top.toInt().coerceIn(0, shot.height)
            val below = movingPhoto.bottom.toInt().coerceIn(0, shot.height)
            val rows = buildList {
                if (above > 360) add(((above + 320) / 2).coerceIn(320, shot.height - 2))
                if (below < shot.height - 100) add(((below + shot.height) / 2).coerceIn(1, shot.height - 2))
                addAll(listOf(.40f, .52f, .64f).map { (shot.height * it).toInt() })
            }
            val coordinates = gutters.flatMap { x ->
                rows.filter { y -> y < movingPhoto.top || y > movingPhoto.bottom }
                    .map { y -> x to y }
            } + if (gutters.isEmpty()) rows.filter { y ->
                y < movingPhoto.top || y > movingPhoto.bottom
            }.map { y -> (shot.width / 2) to y } else emptyList()
            assertTrue("$shotName: no exposed sample outside returning photo $movingPhoto",
                coordinates.isNotEmpty())
            // The chosen fixture stays in the same grid at this point. Require
            // the paper-coloured pixels in the screenshot to match that exact
            // grid pixel, rather than confusing a fade to white with the page.
            val comparisons = coordinates.map { (x, y) ->
                val now = shot.getPixel(x, y)
                val before = reference.getPixel(x, y)
                val distance = kotlin.math.abs(android.graphics.Color.red(now) - android.graphics.Color.red(before)) +
                    kotlin.math.abs(android.graphics.Color.green(now) - android.graphics.Color.green(before)) +
                    kotlin.math.abs(android.graphics.Color.blue(now) - android.graphics.Color.blue(before))
                distance to before
            }
            assertTrue("$shotName: current grid paper not visible at Back midpoint: $comparisons",
                comparisons.any { (distance, before) ->
                    distance < 15 &&
                        android.graphics.Color.red(before) in 240..254 &&
                        android.graphics.Color.green(before) in 240..254 &&
                        android.graphics.Color.blue(before) in 235..252
                })
        } finally {
            shot.recycle()
        }
    }

    private fun awaitClosed() {
        compose.waitUntil(10_000L) {
            compose.onAllNodes(hasTestTag("atlas-viewer")).fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
    }

    @Test fun downwardGestureReversesThenCommitsToMeasuredTile() {
        val tileTag = firstTile()
        compose.onNodeWithTag(tileTag, useUnmergedTree = true).performClick()
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
        val decoded = SemanticsMatcher("focused decoded photo") {
            it.config.getOrNull(ViewerPhotoDecodedKey) == true
        }
        compose.waitUntil(30_000L) {
            compose.onAllNodes(decoded).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()
        awaitRevealReady()
        val photo = compose.onNodeWithTag("atlas-viewer-drag-photo")
        val resting = photo.fetchSemanticsNode().boundsInRoot
        val startCounter = counter()
        val pager = compose.onNodeWithTag("atlas-main-pager")
        compose.mainClock.autoAdvance = false
        try {
            pager.performTouchInput {
                down(center.copy(y = height * .25f))
                repeat(6) { moveBy(Offset(0f, height * .025f)) }
            }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            val dragged = photo.fetchSemanticsNode().boundsInRoot
            assertTrue("Held drag must move and shrink the photo",
                dragged.top > resting.top && dragged.width < resting.width)
            saveUiEvidence("flow3-drag-held-$mode.png")
            assertGridShowsThrough(dragged.top, "held down-drag")
            pager.performTouchInput {
                repeat(6) { moveBy(Offset(0f, -height * .025f)) }
                up()
            }
            compose.mainClock.advanceTimeBy(600L)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        assertTrue("Reversed drag must keep the settled photo", counter() == startCounter)
        assertTrue("Reversal must restore fitted width",
            kotlin.math.abs(photo.fetchSemanticsNode().boundsInRoot.width - resting.width) < 2f)
        saveUiEvidence("flow3-drag-reversed-$mode.png")

        compose.mainClock.autoAdvance = false
        try {
            pager.performTouchInput {
                down(center.copy(y = height * .25f))
                repeat(10) { moveBy(Offset(0f, height * .035f)) }
            }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            saveUiEvidence("flow3-drag-commit-held-$mode.png")
            pager.performTouchInput { up() }
            captureReturnMidpoint("flow3-drag-commit-mid-$mode.png")
        } finally {
            compose.mainClock.autoAdvance = true
        }
        awaitClosed()
        compose.onNodeWithTag(tileTag, useUnmergedTree = true).assertExists()
        saveUiEvidence("flow3-drag-returned-$mode.png")
    }

    @Test fun belowFitPinchReversesThenCommitsToMeasuredTile() {
        val tileTag = firstTile()
        compose.onNodeWithTag(tileTag, useUnmergedTree = true).performClick()
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
        val decoded = SemanticsMatcher("focused decoded photo") {
            it.config.getOrNull(ViewerPhotoDecodedKey) == true
        }
        compose.waitUntil(30_000L) {
            compose.onAllNodes(decoded).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()
        awaitRevealReady()
        val startCounter = counter()
        val pager = compose.onNodeWithTag("atlas-main-pager")

        fun moveSpan(from: Float, to: Float) {
            pager.performTouchInput {
                for (i in 1..8) {
                    val span = width * (from + (to - from) * i / 8f)
                    moveTo(0, center - Offset(span, 0f))
                    moveTo(1, center + Offset(span, 0f))
                }
            }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }

        fun beginPinch() {
            pager.performTouchInput {
                down(0, center - Offset(width * .25f, 0f))
                down(1, center + Offset(width * .25f, 0f))
            }
        }

        compose.mainClock.autoAdvance = false
        try {
            beginPinch()
            moveSpan(.25f, .17f)
            compose.onNodeWithTag("atlas-shared-photo-exit").assertDoesNotExist()
            saveUiEvidence("flow3-pinch-held-$mode.png")
            // The pinch pose is drawn inside the full-screen photo node, so its
            // bounds stay at the top. A pinch to 68% of fit keeps the photo
            // below y=700 on the 1080x2340 S24 display: sample above that.
            assertGridShowsThrough(700f, "held below-fit pinch")
            moveSpan(.17f, .25f)
            pager.performTouchInput { up(0); up(1) }
            compose.mainClock.advanceTimeBy(600L)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        assertTrue("Reversed pinch must keep the settled photo", counter() == startCounter)
        compose.onNodeWithTag("atlas-shared-photo-exit").assertDoesNotExist()
        saveUiEvidence("flow3-pinch-reversed-$mode.png")

        compose.mainClock.autoAdvance = false
        try {
            beginPinch()
            moveSpan(.25f, .13f)
            pager.performTouchInput { up(0); up(1) }
            captureReturnMidpoint("flow3-pinch-commit-mid-$mode.png")
        } finally {
            compose.mainClock.autoAdvance = true
        }
        awaitClosed()
        compose.onNodeWithTag(tileTag, useUnmergedTree = true).assertExists()
        saveUiEvidence("flow3-pinch-returned-$mode.png")
    }

    // Resolve only the IDs of this journey's synthetic fixture rows. The
    // final grid assertion must name the same photo chosen in the filmstrip.
    private fun offscreenTileTag(step: Int): String {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val id = requireNotNull(resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?",
            arrayOf("Pictures/$OFFSCREEN_FOLDER/", "IMG_%_F3O-$step.png"),
            null
        )).use { cursor ->
            check(cursor.moveToFirst()) { "Missing synthetic offscreen fixture $step" }
            val result = cursor.getLong(0)
            check(!cursor.moveToNext()) { "Duplicate synthetic offscreen fixture $step" }
            result
        }
        return "atlas-timeline-media-$id"
    }

    // The measured return tile must be in place before a gesture can reveal it.
    private fun awaitRevealReady() {
        val ready = SemanticsMatcher.expectValue(ViewerReturnRevealReadyKey, true)
        compose.awaitThat("the settled photo's grid tile is measured under the viewer", 10_000L) {
            compose.onAllNodes(ready, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    // Brief frames B-D (#593): the black ground recedes over the positioned grid.
    // Only the light theme can tell a revealed grid (white page) from black.
    private fun assertGridShowsThrough(photoTop: Float, what: String) {
        if (dark) return
        val shot = requireNotNull(InstrumentationRegistry.getInstrumentation()
            .uiAutomation.takeScreenshot()) { "no screenshot for $what" }
        try {
            // A band between the top chrome and the moved photo is ground only.
            val y = ((photoTop + 320f) / 2f).toInt().coerceIn(320, shot.height - 1)
            assertTrue("$what: photo top $photoTop leaves no ground band", photoTop > 360f)
            val samples = listOf(.1f, .3f, .5f, .7f, .9f).map { fx ->
                val c = shot.getPixel((shot.width * fx).toInt(), y)
                (android.graphics.Color.red(c) * 299 + android.graphics.Color.green(c) * 587 +
                    android.graphics.Color.blue(c) * 114) / 1000
            }
            assertTrue("$what: ground behind the photo is still black at y=$y, luma $samples",
                samples.maxOrNull()!! > 40)
        } finally {
            shot.recycle()
        }
    }

    private fun datedFixtureName(prefix: String, step: Int, taken: Long): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ROOT)
            .format(java.util.Date(taken))
        return "IMG_${stamp}_$prefix-$step.png"
    }

    @Test fun offscreenSettledPhotoReturnsToItsOwnTile() {
        val openingTag = offscreenTileTag(1)
        val targetTag = offscreenTileTag(OFFSCREEN_COUNT)
        compose.waitForNode(hasTestTag(openingTag))
        compose.onNodeWithTag(openingTag, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(targetTag, useUnmergedTree = true).assertDoesNotExist()
        saveUiEvidence("flow3-offscreen-before-$mode.png")

        compose.onNodeWithTag(openingTag, useUnmergedTree = true).performClick()
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
        assertTrue("Expected isolated dated fixture order", counter() == "1 of $OFFSCREEN_COUNT")
        compose.onNodeWithTag("atlas-filmstrip").performScrollToIndex(OFFSCREEN_COUNT - 1)
        compose.waitForNode(hasTestTag("atlas-thumbnail-${OFFSCREEN_COUNT - 1}"))
        compose.onNodeWithTag("atlas-thumbnail-${OFFSCREEN_COUNT - 1}").performClick()
        compose.waitUntil(10_000L) { counter() == "$OFFSCREEN_COUNT of $OFFSCREEN_COUNT" }
        compose.mainClock.advanceTimeBy(600L)

        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("atlas-back").performClick()
            captureReturnMidpoint("flow3-offscreen-back-mid-$mode.png")
        } finally {
            compose.mainClock.autoAdvance = true
        }
        awaitClosed()
        compose.onNodeWithTag(targetTag, useUnmergedTree = true).assertIsDisplayed()
        saveUiEvidence("flow3-offscreen-returned-$mode.png")
    }

    @Test fun quickBackDuringEntryDoesNotLeakIntoNextPhoto() {
        val firstTag = firstTile()
        val enter = hasTestTag("atlas-shared-photo-enter")
        val exit = hasTestTag("atlas-shared-photo-exit")
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag(firstTag, useUnmergedTree = true).performClick()
            compose.mainClock.advanceTimeBy(80L)
            compose.waitForIdle()
            assertTrue("Quick Back requires an active entry overlay",
                compose.onAllNodes(enter).fetchSemanticsNodes().size == 1)
            saveUiEvidence("flow3-quick-entry-$mode.png")
            compose.onNodeWithTag("atlas-back").performClick()
            repeat(20) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                val entering = compose.onAllNodes(enter).fetchSemanticsNodes().size
                val exiting = compose.onAllNodes(exit).fetchSemanticsNodes().size
                assertTrue("Entry and return overlays must not coexist", entering + exiting <= 1)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        awaitClosed()
        compose.onNodeWithTag("atlas-shared-photo-enter").assertDoesNotExist()
        compose.onNodeWithTag("atlas-shared-photo-exit").assertDoesNotExist()
        compose.onNodeWithTag(firstTag, useUnmergedTree = true).assertIsDisplayed()
        saveUiEvidence("flow3-quick-returned-$mode.png")

        val secondTag = compose.onAllNodes(tile, useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag] }.first { it != firstTag }
        compose.onNodeWithTag(secondTag, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(secondTag, useUnmergedTree = true).performClick()
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-shared-photo-enter").assertDoesNotExist()
        compose.onNodeWithTag("atlas-shared-photo-exit").assertDoesNotExist()
        saveUiEvidence("flow3-quick-reopened-$mode.png")
        compose.onNodeWithTag("atlas-back").performClick()
        awaitClosed()
        compose.onNodeWithTag(secondTag, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun originalRatioPhotoTravelsBackToSameTile() {
        firstTile()
        val grid = compose.onAllNodes(hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-feature-grid"))
            .fetchSemanticsNodes()
        // Use the existing accessible layout action, not an unrelated pinch threshold.
        val action = grid.flatMap { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty() }
            .first { it.label == ORIGINAL_PROPORTIONS_ACTION }
        compose.runOnIdle { check(action.action()) }
        compose.waitForNode(hasTestTag("atlas-ratio-gallery"))
        // Run 47975493715 (dark) entered the six-photo ratio list at its end
        // (scroll 2511/2611), where only square fixtures were composed.
        compose.onNodeWithTag("atlas-ratio-gallery").performScrollToIndex(0)
        compose.waitForIdle()
        val ratioTile = SemanticsMatcher("non-square synthetic ratio photo") { node ->
            val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            tag.startsWith("atlas-ratio-media-") && tag.endsWith("-photo") &&
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    .any { it.startsWith("IMG_HEADER_FIXTURE_") } &&
                node.boundsInRoot.width > 0f && node.boundsInRoot.height > 0f &&
                kotlin.math.abs(node.boundsInRoot.width / node.boundsInRoot.height - 1f) > .15f
        }
        compose.waitForNode(ratioTile)
        compose.waitForIdle()
        val tileTag = compose.onAllNodes(ratioTile).fetchSemanticsNodes()
            .first().config[SemanticsProperties.TestTag]
        compose.onNodeWithTag(tileTag).assertIsDisplayed()
        saveUiEvidence("flow3-ratio-before-$mode.png")
        captureReturnGridReference()

        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag(tileTag).performClick()
            compose.mainClock.advanceTimeBy(80L)
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-shared-photo-enter").assertExists()
            saveUiEvidence("flow3-ratio-enter-$mode.png")
            compose.mainClock.advanceTimeBy(320L)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
        compose.mainClock.advanceTimeBy(600L)
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("atlas-back").performClick()
            captureReturnMidpoint("flow3-ratio-back-mid-$mode.png")
        } finally {
            compose.mainClock.autoAdvance = true
        }
        awaitClosed()
        compose.onNodeWithTag("atlas-ratio-gallery").assertIsDisplayed()
        compose.onNodeWithTag(tileTag).assertIsDisplayed()
        saveUiEvidence("flow3-ratio-returned-$mode.png")
        returnGridReference?.recycle()
        returnGridReference = null
    }

    // Stories remains on the Albums tab (no mounted return grid). Exercise
    // the real host's no-target branch rather than making a fake tile vanish.
    @Test fun nonGridStoryReturnFadesWithoutTile() {
        firstTile()
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        // BRAND-L5: Collections opens a landing; Stories is one of its categories.
        compose.waitForNode(hasTestTag("atlas-collections-category-stories"))
        compose.onNodeWithTag("atlas-collections-category-stories").performClick()
        compose.waitForNode(hasTestTag("atlas-story-on_this_day"))
        compose.onNodeWithTag("atlas-story-on_this_day").performClick()
        compose.waitForNode(hasTestTag("atlas-story-open-gallery"))
        val pause = hasContentDescription("Pause slideshow")
        if (compose.onAllNodes(pause).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(pause).performClick()
        }
        val moment = SemanticsMatcher("current synthetic story moment") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                .any { it.startsWith("Moment ") }
        }
        compose.waitForNode(moment)
        val before = compose.onNode(moment).fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
        saveUiEvidence("flow3-story-before-$mode.png")
        compose.onNodeWithTag("atlas-story-open-gallery").performClick()
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-shared-photo-enter").assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("atlas-back").performClick()
            repeat(5) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                compose.onNodeWithTag("atlas-shared-photo-exit").assertDoesNotExist()
            }
            compose.onNodeWithTag("atlas-viewer").assertExists()
            saveUiEvidence("flow3-story-fade-mid-$mode.png")
            repeat(20) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                compose.onNodeWithTag("atlas-shared-photo-exit").assertDoesNotExist()
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        awaitClosed()
        compose.waitForNode(hasTestTag("atlas-story-player"))
        compose.waitForNode(moment)
        assertTrue("No-target Back must restore the same story moment",
            compose.onNode(moment).fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription] == before)
        saveUiEvidence("flow3-story-restored-$mode.png")
    }


    /**
     * PERF-3 on the actual grid -> MainActivity viewer path, not the isolated
     * GalleryViewer arm switch. Synthetic 12 MP PNG, one first open and four
     * repeats; no cold-cache or physical-device claim. A real touchscreen
     * event is required here because timing a Compose test-kit tap includes
     * its layout preflight and virtual-clock manipulation.
     */
    @Test fun viewerOpenTimingFromSyntheticGridTile() {
        val timingTile = SemanticsMatcher("synthetic 12 MP timing tile") { node ->
            tile.matches(node) && node.config.getOrNull(SemanticsProperties.ContentDescription)
                .orEmpty().any { it.startsWith("IMG_HEADER_FIXTURE_1.") }
        }
        compose.waitForNode(timingTile)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val window = compose.activity.window
        val frames = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, Long>>())
        val dropped = java.util.concurrent.atomic.AtomicInteger()
        val thread = android.os.HandlerThread("flow3-frame-metrics").apply { start() }
        val listener = android.view.Window.OnFrameMetricsAvailableListener { _, metrics, lost ->
            dropped.addAndGet(lost)
            val start = metrics.getMetric(android.view.FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            val duration = metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
            if (start > 0L && duration > 0L) frames.add(start to duration)
        }
        data class Open(val start: Long, val end: Long, val first: Long, val sharp: Long,
            val cachedBeforeTap: List<String>, val previewMemoryHit: Boolean?)
        val opens = mutableListOf<Open>()
        val focused = SemanticsMatcher("timing photo with both PERF-3 stamps") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                .any { it.startsWith("Photo viewer: IMG_HEADER_FIXTURE_1.") } &&
                (node.config.getOrNull(ViewerPhotoFirstFrameAtKey) ?: 0L) > 0L &&
                (node.config.getOrNull(ViewerPhotoSharpAtKey) ?: 0L) > 0L
        }
        // #1605 timing diagnostic: which sizes of the timing photo are in the
        // memory cache at the tap (PERF-3 borrows the sharpest one as the
        // first frame), keyed by the photo's own MediaStore URI.
        val fixtureUri = instrumentation.targetContext.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ? AND ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
            arrayOf("IMG_HEADER_FIXTURE_1.%", "Pictures/ATLAS-Flow3-Timing/%"), null
        )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)).toString() else null }
        fun cachedSizes(): List<String> {
            val uri = fixtureUri ?: return listOf("uri-not-found")
            val cache = coil3.SingletonImageLoader.get(instrumentation.targetContext).memoryCache
                ?: return listOf("no-memory-cache")
            val keys = cache.keys.map { it.key }
            val id = uri.substringAfterLast('/')
            val mine = keys.filter { it.startsWith("atlas-media-v2|") &&
                it.contains("|${id.length}:$id|") }.map { it.substringAfterLast('|') }.sorted()
            // Empty: say what the cache holds, so a wrong match is visible.
            return mine.ifEmpty { listOf("none-of-${keys.size}:$uri") +
                keys.filter { it.startsWith("atlas-media-v2|") }.take(2).map { it.take(140) } }
        }
        try {
            instrumentation.runOnMainSync {
                window.addOnFrameMetricsAvailableListener(listener, android.os.Handler(thread.looper))
            }
            repeat(5) {
                // Merged tree: the tile merges its child's description.
                val target = compose.onNode(timingTile).assertFullyVisible()
                compose.waitForIdle()
                val bounds = target.fetchSemanticsNode().boundsInWindow
                val origin = IntArray(2)
                instrumentation.runOnMainSync { window.decorView.getLocationOnScreen(origin) }
                val x = bounds.center.x + origin[0]
                val y = bounds.center.y + origin[1]
                val cachedBeforeTap = cachedSizes()
                val start = System.nanoTime()
                val downAt = android.os.SystemClock.uptimeMillis()
                for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                    val event = android.view.MotionEvent.obtain(
                        downAt, android.os.SystemClock.uptimeMillis(), action, x, y, 0)
                    try {
                        event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                        check(instrumentation.uiAutomation.injectInputEvent(event, true)) {
                            "FLOW-3 real timing tap rejected"
                        }
                    } finally { event.recycle() }
                }
                compose.awaitThat("the tapped synthetic photo has first and sharp callbacks", 60_000L) {
                    compose.onAllNodes(focused, useUnmergedTree = true).fetchSemanticsNodes().size == 1
                }
                val config = compose.onNode(focused, useUnmergedTree = true).fetchSemanticsNode().config
                val first = config[ViewerPhotoFirstFrameAtKey]
                val sharp = config[ViewerPhotoSharpAtKey]
                val previewMemoryHit = config.getOrNull(ViewerPhotoPreviewMemoryHitKey)
                compose.awaitThat("the shared entry overlay has completed") {
                    compose.onAllNodes(hasTestTag("atlas-shared-photo-enter")).fetchSemanticsNodes().isEmpty()
                }
                compose.waitForIdle()
                val end = System.nanoTime()
                assertTrue("PERF-3 callback stamps must belong to this open",
                    first in start..end && sharp in start..end)
                opens += Open(start, end, first, sharp, cachedBeforeTap, previewMemoryHit)
                compose.tap(hasTestTag("atlas-back")) {
                    compose.onAllNodes(hasTestTag("atlas-viewer")).fetchSemanticsNodes().isEmpty()
                }
                // The returning tile is revealed once the exit lands; wait for it
                // (merged tree, as above) instead of sampling the first idle frame.
                compose.awaitThat("the timing tile is shown again after Back") {
                    runCatching { compose.onNode(timingTile).assertIsDisplayed() }.isSuccess
                }
            }
        } finally {
            instrumentation.runOnMainSync { window.removeOnFrameMetricsAvailableListener(listener) }
            thread.quitSafely()
            thread.join(5000L)
            check(!thread.isAlive) { "FLOW-3 frame metrics listener did not stop" }
        }
        val captured = synchronized(frames) { frames.toList() }
        fun ms(ns: Long) = ns / 1e6
        fun p90(values: List<Long>): Double =
            ms(values.sorted()[kotlin.math.ceil(values.size * .90).toInt() - 1])
        for ((index, open) in opens.withIndex()) {
            val durations = captured.filter { (vsync, _) -> vsync in open.start..open.end }
                .map { it.second }
            assertTrue("FLOW-3 open " + (index + 1) + " has no real Window frame metrics", durations.isNotEmpty())
            val report = org.json.JSONObject()
                .put("theme", mode)
                .put("trial", index + 1)
                .put("cache", if (index == 0) "first_open_grid_visible" else "repeat_same_photo")
                .put("first_callback_ms", ms(open.first - open.start))
                .put("sharp_2400_callback_ms", ms(open.sharp - open.start))
                .put("frame_count", durations.size)
                .put("frame_p90_ms", p90(durations))
                .put("frame_total_ms", org.json.JSONArray(durations.map { ms(it) }))
                .put("listener_drops_all_trials", dropped.get())
                .put("refresh_hz", compose.activity.display?.refreshRate ?: 0f)
                .put("cached_sizes_before_tap", org.json.JSONArray(open.cachedBeforeTap))
                .put("preview_memory_hit", open.previewMemoryHit?.toString() ?: "not-reported")
            android.util.Log.i("ATLAS_SCALE", "FLOW3_OPEN_TIMING " + report)
            println("FLOW3_OPEN_TIMING " + report)
        }
        assertTrue("Expected five independent open windows", opens.size == 5)
    }

    @Test fun reducedMotionSkipsOverlayWithoutBreakingViewerBack() {
        val tileTag = firstTile()
        val before = shell23("settings get global animator_duration_scale").trim()
        shell23("settings put global animator_duration_scale 0")
        try {
            compose.onNodeWithTag(tileTag, useUnmergedTree = true).performClick()
            compose.waitForNode(hasTestTag("atlas-photo-counter"))
            compose.onNodeWithTag("atlas-shared-photo-enter").assertDoesNotExist()
            saveUiEvidence("shared-23-reduced-$mode.png")
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("atlas-back").performClick()
            compose.mainClock.advanceTimeBy(48L)
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-shared-photo-exit").assertDoesNotExist()
            compose.onNodeWithTag("atlas-viewer").assertDoesNotExist()
            compose.mainClock.autoAdvance = true
            compose.waitForNode(hasTestTag(tileTag))
            compose.onNodeWithTag(tileTag, useUnmergedTree = true).assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
            if (before == "null" || before.isBlank())
                shell23("settings delete global animator_duration_scale")
            else shell23("settings put global animator_duration_scale $before")
        }
    }

    private companion object {
        const val OFFSCREEN_COUNT = 40
        const val OFFSCREEN_FOLDER = "ATLAS-Flow3-Offscreen"
    }

    private fun counter() = compose.onNodeWithTag("atlas-photo-counter")
        .fetchSemanticsNode().config[SemanticsProperties.Text]
        .joinToString("") { it.text }

    private fun actionSamples(action: Int): Int {
        var count = -1
        compose.runOnIdle {
            count = PerformanceSession.aggregate.snapshot("action_a${action}_ms").count
        }
        return count
    }
}

/**
 * The standard CI emulator launches with disable-animations=true. Enable the
 * two relevant Android scales ONLY for this synthetic transition journey and
 * restore their exact previous values (including missing settings) afterward.
 */
private class SharedPhotoScaleRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val animator = shell23("settings get global animator_duration_scale").trim()
                val transition = shell23("settings get global transition_animation_scale").trim()
                shell23("settings put global animator_duration_scale 1")
                shell23("settings put global transition_animation_scale 1")
                try { base.evaluate() }
                finally {
                    restore23("animator_duration_scale", animator)
                    restore23("transition_animation_scale", transition)
                }
            }
        }
}

private fun restore23(key: String, oldValue: String) {
    if (oldValue == "null" || oldValue.isBlank())
        shell23("settings delete global $key")
    else shell23("settings put global $key $oldValue")
}

private class SharedPhotoNightRule(private val dark: Boolean) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val before = shell23("cmd uimode night").substringAfter(":").trim()
                shell23("cmd uimode night " + if (dark) "yes" else "no")
                try { base.evaluate() }
                finally {
                    if (before in setOf("yes", "no", "auto"))
                        shell23("cmd uimode night $before")
                }
            }
        }
}

private fun shell23(command: String): String {
    val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
        .executeShellCommand(command)
    return ParcelFileDescriptor.AutoCloseInputStream(pfd)
        .use { it.readBytes().decodeToString() }
}
