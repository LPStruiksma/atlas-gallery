package nl.atlas.gallery

import android.util.Log
import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.res.Configuration
import android.os.Bundle
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.view.MotionEvent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import nl.atlas.gallery.testkit.ConfigurationRule
import nl.atlas.gallery.testkit.testShell
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * TIPS-1 (#1650) in the real Activity at the S24+ size, both system themes, on invented
 * PNGs this test draws, inserts and deletes. Each scene starts its own foreground session
 * (the Activity is stopped and started again, the real lifecycle path) and then skips the
 * 60-second first-minute guard through [GestureTips.startProcessSessionForTest]; nothing
 * else about the tip system is faked. Screenshots go to the emulator UI-evidence folder.
 */
@RunWith(AndroidJUnit4::class)
class GestureTipsLightJourneyTest : GestureTipsJourney(dark = false)

@RunWith(AndroidJUnit4::class)
class GestureTipsDarkJourneyTest : GestureTipsJourney(dark = true)

abstract class GestureTipsJourney(private val dark: Boolean) {
    private val theme = if (dark) "dark" else "light"
    private val fixtures = TipFixtures(theme)
    private val config = ConfigurationRule()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(config)
        .around(fixtures)
        .around(FreshTipHistoryRule())
        .around(compose)

    private val prefs get() = InstrumentationRegistry.getInstrumentation().targetContext
        .getSharedPreferences("atlas-gesture-tips", android.content.Context.MODE_PRIVATE)

    /** Pictures: the size tip after the third entry, once; the first touch anywhere dismisses it. */
    @Test fun picturesTipShowsOnceAndTheFirstTouchDismissesIt() {
        awaitLibrary()
        startAgedSession()
        // Entries count real Pictures entries; three round trips through Collections.
        // Each tap must land (Collections really opens, Pictures really returns), or the
        // entry count never reaches three and the failure would only say "no tip".
        // Stop at the first entry that brings the cue: the next tap on Collections would
        // (correctly) dismiss it as navigation. The launch and theme change already count.
        for (round in 0 until 3) {
            if (runCatching {
                    compose.waitForNode(hasTestTag("atlas-gesture-tip"), 5_000L)
                }.isSuccess) break
            compose.tap(hasTestTag("atlas-nav-albums"), timeoutMs = 20_000L) {
                compose.exists(hasTestTag("atlas-collections-landing")) ||
                    compose.exists(hasTestTag("atlas-album-grid"))
            }
            compose.tap(hasTestTag("atlas-nav-photos"), timeoutMs = 20_000L) {
                !compose.exists(hasTestTag("atlas-collections-landing")) &&
                    compose.exists(hasTestTag("atlas-timeline-media-${fixtures.ids[0]}"))
            }
            android.util.Log.i("ATLAS_TIPS_1650", "Pictures entry round ${round + 1} landed")
        }
        awaitTip("Pinch to change the size")
        assertGlyph()
        assertTipAbove("atlas-nav-pill")
        assertEquals(true, prefs.getBoolean("shown_GRID_SIZE", false))
        saveUiEvidence("tips-1650-$theme-pictures.png")

        // First touch anywhere (a real window touch, not a Compose-injected one) dismisses
        // the cue and still reaches the app underneath.
        windowTouchAt(hasTestTag("atlas-header-title"))
        compose.waitUntil(10_000L) {
            compose.onAllNodes(hasTestTag("atlas-gesture-tip")).fetchSemanticsNodes().isEmpty()
        }

        // One per session: the next navigation offers nothing more.
        compose.tap(hasTestTag("atlas-nav-albums"))
        compose.waitForIdle()
        compose.tap(hasTestTag("atlas-nav-photos"))
        compose.waitForNode(hasTestTag("atlas-timeline-media-${fixtures.ids[0]}"))
        assertNoTipFor(3_000L)
    }

    /** Selection and the photo viewer each show their own cue, each in its own session. */
    @Test fun selectionAndPhotoViewerTips() {
        awaitLibrary()
        startAgedSession()
        compose.onNodeWithTag("atlas-timeline-media-${fixtures.ids[0]}").performTouchInput { longClick() }
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        awaitTip("Drag to select more")
        assertGlyph()
        assertTipAbove("atlas-selection-pill")
        // The cue changes nothing about the selection.
        compose.onAllNodes(hasTestTag("atlas-selection-count") and hasText("1 selected")).assertCountEquals(1)
        saveUiEvidence("tips-1650-$theme-selection.png")
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitUntil(15_000L) {
            compose.onAllNodes(hasTestTag("atlas-selection-count")).fetchSemanticsNodes().isEmpty()
        }

        newForegroundSession()
        compose.tap(hasTestTag("atlas-timeline-media-${fixtures.ids[1]}"))
        // The cue belongs to the full-screen photo (#142).
        compose.showViewerFullScreen()
        awaitTip("Swipe up for details, or tap the info button")
        assertGlyph()
        assertEquals(true, prefs.getBoolean("shown_VIEWER_DETAILS", false))
        saveUiEvidence("tips-1650-$theme-viewer-photo.png")
    }

    /**
     * #1650 item 3: Settings -> Gestures -> Show tips again, pressed in a session that has
     * shown nothing. The cue already seen must not come back in this session; it comes back
     * in the next one. A completed gesture stays suppressed throughout.
     */
    @Test fun showTipsAgainWaitsForTheNextForegroundSession() {
        awaitLibrary()
        // An earlier session already showed the viewer details cue.
        startAgedSession()
        compose.tap(hasTestTag("atlas-timeline-media-${fixtures.ids[1]}"))
        // The cue belongs to the full-screen photo (#142).
        compose.showViewerFullScreen()
        awaitTip("Swipe up for details, or tap the info button")
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        GestureTips.from(InstrumentationRegistry.getInstrumentation().targetContext)
            .performed(GestureTips.Kind.CLEAN_UP)

        // A new session that shows nothing before the reset.
        newForegroundSession(aged = false)
        compose.waitForNode(hasTestTag("atlas-header-more"))
        compose.tap(hasTestTag("atlas-header-more"))
        compose.waitForNode(hasTestTag("atlas-library-status"))
        compose.tap(hasTestTag("atlas-library-status"))
        compose.waitForNode(hasTestTag("atlas-settings-screen"))
        compose.waitForNode(hasTestTag("atlas-settings-gestures"))
        compose.onNodeWithTag("atlas-settings-gestures").performScrollTo()
        compose.tap(hasTestTag("atlas-settings-gestures"))
        compose.waitForNode(hasTestTag("atlas-gestures-screen"))
        compose.waitForIdle()
        saveUiEvidence("tips-1650-$theme-gestures-first.png")
        compose.onNodeWithTag("atlas-gestures-reset").performScrollTo()
        compose.waitForIdle()
        saveUiEvidence("tips-1650-$theme-gestures-last.png")
        compose.tap(hasTestTag("atlas-gestures-reset"))
        val tips = GestureTips.from(InstrumentationRegistry.getInstrumentation().targetContext)
        assertTrue("reset waits for the next session", tips.resetPending)
        assertTrue("seen cue still seen in this session", prefs.getBoolean("shown_VIEWER_DETAILS", false))
        compose.tap(hasTestTag("atlas-gestures-back"))
        compose.waitForNode(hasTestTag("atlas-settings-screen"))
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitForNode(hasTestTag("atlas-timeline-media-${fixtures.ids[1]}"))

        // Same session, past the first minute: the details cue must not replay.
        GestureTips.startProcessSessionForTest(SystemClock.elapsedRealtime() - 61_000L)
        compose.tap(hasTestTag("atlas-timeline-media-${fixtures.ids[1]}"))
        compose.showViewerFullScreen()
        assertNoTipText("Swipe up for details, or tap the info button", 4_000L)
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitForNode(hasTestTag("atlas-nav-photos"))

        // The next foreground session applies the reset; completed gestures stay done.
        newForegroundSession()
        assertFalse(tips.resetPending)
        assertFalse(prefs.getBoolean("shown_VIEWER_DETAILS", false))
        assertTrue(prefs.getBoolean("done_CLEAN_UP", false))
        compose.tap(hasTestTag("atlas-timeline-media-${fixtures.ids[1]}"))
        // The cue belongs to the full-screen photo (#142).
        compose.showViewerFullScreen()
        awaitTip("Swipe up for details, or tap the info button")
        saveUiEvidence("tips-1650-$theme-viewer-after-reset.png")
    }

    /** 200 % text with animations off, then landscape: the viewer cue is deferred unspent. */
    @Test fun largeTextReducedMotionAndLandscape() {
        awaitLibrary()
        config.animatorScale(0f)
        config.fontScale(2f)
        awaitActivityWith("font scale 2") { abs(it.fontScale - 2f) < 0.01f }
        compose.awaitWindowSettled()
        awaitLibrary()
        startAgedSession()
        compose.onNodeWithTag("atlas-timeline-media-${fixtures.ids[0]}").performTouchInput { longClick() }
        compose.waitForNode(hasTestTag("atlas-selection-count"))
        awaitTip("Drag to select more")
        assertTipAbove("atlas-selection-pill")
        saveUiEvidence("tips-1650-$theme-selection-200-reduced-motion.png")
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitUntil(15_000L) {
            compose.onAllNodes(hasTestTag("atlas-selection-count")).fetchSemanticsNodes().isEmpty()
        }

        config.fontScale(1f)
        config.rotate(landscape = true)
        awaitActivityWith("font scale 1 in landscape") {
            abs(it.fontScale - 1f) < 0.01f && it.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
        compose.awaitWindowSettled()
        awaitLibrary()
        newForegroundSession()
        compose.tap(hasTestTag("atlas-timeline-media-${fixtures.ids[1]}"))
        // Landscape has no free band above the viewer slab: no cue over the photo, nothing spent.
        compose.waitForNode(hasTestTag("atlas-viewer-bottom-chrome"))
        assertNoTipFor(10_000L)
        for (kind in listOf("VIEWER_DETAILS", "VIEWER_CLOSE", "VIEWER_ZOOM")) {
            assertFalse("$kind marked shown in landscape", prefs.getBoolean("shown_$kind", false))
        }
        saveUiEvidence("tips-1650-$theme-viewer-landscape.png")

        // #2126: end in portrait with a resumed portrait Activity, so this
        // MainActivity never closes in landscape while the rule's restore turns
        // the display back. When that race ran with ~0.4 s to the next test,
        // every later MainActivity in the shard opened at ROTATION_90 although
        // user_rotation read 0 (27 unrelated failures); with ~1 s it did not.
        config.rotate(landscape = false)
        awaitActivityWith("portrait after the landscape viewer") {
            it.orientation == Configuration.ORIENTATION_PORTRAIT
        }
        compose.awaitWindowSettled()
        Log.i("ATLAS_TIPS", "landscape journey ended: " +
            testShell("dumpsys window displays").lineSequence()
                .filter { "mRotation" in it || "mUserRotation" in it || "mFixedToUserRotation" in it }
                .joinToString(" | ") { it.trim() })
    }

    private var themed = false

    private fun awaitLibrary() {
        if (!themed) {
            themed = true
            config.night(dark)
            awaitActivityWith(if (dark) "night mode" else "day mode") {
                (it.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) == dark
            }
            compose.awaitWindowSettled()
        }
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        compose.waitForNode(hasTestTag("atlas-timeline-media-${fixtures.ids[0]}"))
        compose.waitForNode(hasTestTag("atlas-timeline-media-${fixtures.ids[1]}"))
        compose.waitForIdle()
    }

    /**
     * After a change that recreates the Activity: waits, without touching Compose, until a
     * resumed Activity has the new configuration. A Compose call made while the old window
     * detaches can post its frame wait to a view that never draws again, and the test then
     * spins until the shard limit (#2123). Only lifecycle callbacks; nothing waits for a time.
     */
    private fun awaitActivityWith(label: String, timeoutMs: Long = 15_000L, matches: (Configuration) -> Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val ready = CountDownLatch(1)
        val seen = mutableListOf<String>()
        fun check(activity: Activity) {
            val configuration = activity.resources.configuration
            synchronized(seen) { seen += "${activity.javaClass.simpleName}@${activity.hashCode()} $configuration" }
            if (!activity.isFinishing && matches(configuration)) ready.countDown()
        }
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) = check(activity)
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        instrumentation.runOnMainSync {
            app.registerActivityLifecycleCallbacks(callbacks)
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach(::check)
        }
        try {
            assertTrue("no resumed Activity with $label within $timeoutMs ms; resumed: " +
                synchronized(seen) { seen.toList() }, ready.await(timeoutMs, TimeUnit.MILLISECONDS))
        } finally {
            instrumentation.runOnMainSync { app.unregisterActivityLifecycleCallbacks(callbacks) }
        }
    }

    private fun startAgedSession() {
        GestureTips.startProcessSessionForTest(SystemClock.elapsedRealtime() - 61_000L)
    }

    /** Stop and start the Activity: the real background/foreground path, then skip the guard. */
    private fun newForegroundSession(aged: Boolean = true) {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.awaitWindowSettled()
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        if (aged) startAgedSession()
    }

    private fun awaitTip(text: String) {
        try {
            compose.waitForNode(hasTestTag("atlas-gesture-tip-text") and hasText(text), useUnmergedTree = true)
        } catch (missing: AssertionError) {
            // Raw state for the next seat: which tips were painted (shown_), done, or pending reset.
            throw AssertionError("cue \"$text\" never appeared; tip store=${prefs.all.toSortedMap()}", missing)
        }
        compose.waitForIdle()
    }

    private fun assertGlyph() {
        compose.onAllNodes(hasTestTag("atlas-gesture-tip-glyph"), useUnmergedTree = true).assertCountEquals(1)
    }

    private fun assertTipAbove(anchor: String) {
        val tip = compose.onNodeWithTag("atlas-gesture-tip").getUnclippedBoundsInRoot()
        val pill = compose.onNodeWithTag(anchor).getUnclippedBoundsInRoot()
        assertTrue("cue ${tip.bottom} must sit above $anchor ${pill.top}", tip.bottom <= pill.top)
    }

    /** Fails if [matcher] appears within [millis]; polls with Compose's own wait, never a sleep. */
    private fun assertNeverAppears(matcher: SemanticsMatcher, millis: Long) {
        val appeared = runCatching {
            compose.waitUntil(millis) {
                compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
        }.isSuccess
        assertFalse("${matcher.description} appeared within $millis ms", appeared)
    }

    private fun assertNoTipFor(millis: Long) = assertNeverAppears(hasTestTag("atlas-gesture-tip"), millis)

    private fun assertNoTipText(text: String, millis: Long) =
        assertNeverAppears(hasTestTag("atlas-gesture-tip-text") and hasText(text), millis)

    /** A tap through the window (Instrumentation), the path the first-touch observer watches. */
    private fun windowTouchAt(matcher: SemanticsMatcher) {
        val bounds = compose.onNode(matcher).fetchSemanticsNode().boundsInWindow
        val x = bounds.center.x
        val y = bounds.center.y
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        val pressed = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0)
        val released = MotionEvent.obtain(down, down + 50L, MotionEvent.ACTION_UP, x, y, 0)
        try {
            instrumentation.sendPointerSync(pressed)
            instrumentation.sendPointerSync(released)
        } finally {
            pressed.recycle()
            released.recycle()
        }
    }
}

/** No earlier tip history and no live session, before the Activity starts and after the test. */
private class FreshTipHistoryRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val target = InstrumentationRegistry.getInstrumentation().targetContext
            target.getSharedPreferences("atlas-gesture-tips", android.content.Context.MODE_PRIVATE)
                .edit().clear().commit()
            GestureTips.endProcessSessionForTest()
            try {
                base.evaluate()
            } finally {
                target.getSharedPreferences("atlas-gesture-tips", android.content.Context.MODE_PRIVATE)
                    .edit().clear().commit()
                GestureTips.endProcessSessionForTest()
            }
        }
    }
}

/** Twelve invented colour squares dated two days ahead, so they lead Newest first. Deleted afterwards. */
private class TipFixtures(private val tag: String) : TestRule {
    private val uris = mutableListOf<Uri>()
    val ids: List<Long> get() = uris.map { ContentUris.parseId(it) }

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val target = instrumentation.targetContext
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it)
            }
            clearGalleryInventoryCacheForTest(target)
            try {
                insertAll(target)
                base.evaluate()
            } finally {
                uris.forEach { runCatching { target.contentResolver.delete(it, null, null) } }
            }
        }
    }

    private fun insertAll(context: android.content.Context) {
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
        val noon = java.time.LocalDate.now().plusDays(2).atTime(12, 0)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val colours = listOf(Color.rgb(196, 120, 82), Color.rgb(64, 110, 160), Color.rgb(120, 160, 96),
            Color.rgb(210, 190, 120), Color.rgb(90, 70, 120), Color.rgb(40, 130, 130))
        repeat(12) { i ->
            val taken = noon - i * 60_000L
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_" + stamp.format(
                    java.time.Instant.ofEpochMilli(taken).atZone(java.time.ZoneId.systemDefault())) +
                    "_tips$tag$i.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ATLAS-Tips-Fixture-$tag/")
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = requireNotNull(context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "Could not create tip fixture $i" }
            uris += uri
            val bitmap = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(colours[i % colours.size])
            try {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                bitmap.recycle()
            }
            context.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null)
        }
    }
}
