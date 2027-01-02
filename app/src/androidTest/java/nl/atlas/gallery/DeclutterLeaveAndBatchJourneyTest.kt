package nl.atlas.gallery

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import nl.atlas.gallery.testkit.testShell
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Corrected B1-r3 screen-level journeys. Synthetic records only; the
 * completion callback is simulated here. Real Android consent is a separate
 * acceptance journey, not established by these tests. */
@RunWith(AndroidJUnit4::class)
class DeclutterLeaveAndBatchJourneyTest {
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain
        .outerRule(KeyboardRule()).around(S24DisplayRule()).around(rule)

    private val folder = "Pictures/ATLAS-Synthetic-1195/"
    private fun deck(count: Int) = (1..count).map { i ->
        MediaRecord(
            i.toLong(), "content://nl.atlas.gallery.test.invalid/1195/$i",
            "Synthetic-1195-$i.png", folder, i * 1024L, i.toLong(), false
        )
    }

    private fun stage(count: Int) {
        repeat(count) { i ->
            // S24DisplayRule changes display size/density before the activity starts.
            // The real window insets can still move while Compose reports idle.
            // Wait for the focused window and stable insets before each physical tap;
            // do not retry a delivered pointer or relax the tap's geometry checks.
            rule.awaitWindowSettled()
            rule.tap(hasTestTag("atlas-declutter-discard")) {
                rule.exists(hasText("Review staged (${i + 1})"))
            }
        }
    }

    private fun captureReviewVariants(
        frame: String,
        setAppearance: (Boolean, Float) -> Unit,
        expected: String,
        enabled: Boolean
    ) {
        for (dark in listOf(false, true)) for (scale in listOf(1f, 2f)) {
            rule.runOnIdle { setAppearance(dark, scale) }
            rule.awaitWindowSettled()
            val action = rule.onNodeWithTag("atlas-declutter-trash")
                .assertIsDisplayed().assertTextContains(expected)
            if (enabled) action.assertIsEnabled() else action.assertIsNotEnabled()
            val bounds = action.getUnclippedBoundsInRoot()
            val surface = rule.onNodeWithTag("atlas-declutter-surface").getUnclippedBoundsInRoot()
            val body = rule.onNodeWithTag("atlas-declutter-review-body").getUnclippedBoundsInRoot()
            assertTrue("Delete target clipped or below review viewport: $bounds / $surface",
                (bounds.bottom - bounds.top) >= 48.dp && bounds.top >= body.bottom &&
                    bounds.left >= surface.left && bounds.right <= surface.right &&
                    bounds.bottom <= surface.bottom)
            val label = rule.onNodeWithText(expected, useUnmergedTree = true)
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Delete text outside action: $label / $bounds",
                label.left >= bounds.left && label.right <= bounds.right &&
                    label.top >= bounds.top && label.bottom <= bounds.bottom)
            saveUiEvidence("declutter-1195-$frame-${if (dark) "dark" else "light"}-${scale.toInt()}x.png")
        }
        rule.runOnIdle { setAppearance(false, 1f) }
    }

    @Test fun headerBackCancelThenDiscardPreservesTwentyChoices() {
        val records = deck(21)
        var exited by mutableStateOf(false)
        var requests = 0
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        rule.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(density.density, fontScale)
            ) {
                AtlasGalleryTheme(dark = dark) {
                    if (exited) Text("Exited") else DeclutterScreen(
                        folder, records, onExit = { exited = true },
                        onTrashRequest = { requests++ }
                    )
                }
            }
        }
        stage(20)
        rule.awaitWindowSettled()
        rule.tap(hasContentDescription("Back to Gallery")) {
            rule.exists(hasTestTag("atlas-declutter-leave-dialog"))
        }
        rule.onNodeWithText("Your 20 set-aside choices will be lost.").assertExists()
        saveUiEvidence("declutter-1195-A-discard-light.png")
        for (night in listOf(false, true)) for (scale in listOf(1f, 2f)) {
            rule.runOnIdle { dark = night; fontScale = scale }
            val dialog = rule.onNodeWithTag("atlas-declutter-leave-dialog")
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            val stay = rule.onNodeWithTag("atlas-declutter-leave-stay")
                .assertIsDisplayed().assertIsEnabled().getUnclippedBoundsInRoot()
            val discard = rule.onNodeWithTag("atlas-declutter-leave-search")
                .assertIsDisplayed().assertIsEnabled().getUnclippedBoundsInRoot()
            for (action in listOf(stay, discard)) {
                assertTrue("Discard dialog action clipped: $action / $dialog",
                    // Float rounding can report 47.99999dp for a physical 48dp target.
                    (action.bottom - action.top) + 0.01.dp >= 48.dp && action.left >= dialog.left &&
                        action.right <= dialog.right && action.top >= dialog.top &&
                        action.bottom <= dialog.bottom)
            }
            if (scale == 2f) assertTrue("Large dialog actions must stack: $stay / $discard",
                stay.top >= discard.bottom || discard.top >= stay.bottom)
            saveUiEvidence("declutter-1195-A-${if (night) "dark" else "light"}-${scale.toInt()}x.png")
        }
        rule.runOnIdle { dark = false; fontScale = 1f }
        rule.onNodeWithTag("atlas-declutter-leave-stay").performClick()
        rule.onNodeWithText("Review staged (20)").assertExists()
        rule.onNodeWithContentDescription("Back to Gallery").performClick()
        rule.onNodeWithTag("atlas-declutter-leave-search").performClick()
        rule.onNodeWithText("Exited").assertExists()
        rule.runOnIdle { assertEquals(0, requests) }
    }

    @Test fun review201UsesExactRoundsAndCancellationPreservesOrder() {
        val records = deck(201)
        val requests = mutableListOf<List<MediaRecord>>()
        var verifying by mutableStateOf(false)
        var completed by mutableStateOf<List<MediaRecord>?>(null)
        var exited by mutableStateOf(false)
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        rule.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(density.density, fontScale)
            ) {
                AtlasGalleryTheme(dark = dark) {
                    if (exited) Text("Exited") else DeclutterScreen(folder, records,
                        onExit = { exited = true }, verifying = verifying,
                        completedBatch = completed,
                        onBatchConsumed = { final -> completed = null; verifying = false; exited = final },
                        onTrashRequest = { requests.add(it); verifying = true })
                }
            }
        }
        stage(201)
        rule.awaitWindowSettled()
        rule.tap(hasTestTag("atlas-declutter-review")) {
            rule.exists(hasTestTag("atlas-declutter-trash"))
        }
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 200 of 201")
            .assertIsEnabled()
        saveUiEvidence("declutter-1195-B-201-light.png")
        val appearance: (Boolean, Float) -> Unit = { night, scale -> dark = night; fontScale = scale }
        captureReviewVariants("B-201", appearance, "Delete 200 of 201", true)
        rule.runOnIdle { dark = true; fontScale = 2f }
        saveUiEvidence("declutter-1195-F-201-dark-large.png")
        rule.runOnIdle { dark = false; fontScale = 1f }
        rule.onNodeWithTag("atlas-declutter-trash").performClick()
        rule.onNodeWithTag("atlas-declutter-confirm").assertDoesNotExist()
        rule.onNodeWithTag("atlas-declutter-trash").assertIsNotEnabled()
        rule.runOnIdle { assertEquals(records.take(200), requests.single()) }
        saveUiEvidence("declutter-1195-C-checking-light.png")
        captureReviewVariants("C-checking", appearance, "Delete 200 of 201", false)
        // Simulate cancellation, not a real Android activity result.
        rule.runOnIdle { verifying = false }
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 200 of 201")
        saveUiEvidence("declutter-1195-E-cancelled-light.png")
        captureReviewVariants("E-cancelled", appearance, "Delete 200 of 201", true)
        rule.onNodeWithTag("atlas-declutter-trash").performClick()
        rule.runOnIdle {
            assertEquals(requests[0], requests[1])
            completed = requests[1]
        }
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 1").assertIsEnabled()
        rule.onNodeWithText("1 set aside").assertExists()
        saveUiEvidence("declutter-1195-D-between-rounds-light.png")
        captureReviewVariants("D-between-rounds", appearance, "Delete 1", true)
        rule.onNodeWithTag("atlas-declutter-trash").performClick()
        rule.runOnIdle { assertEquals(records.drop(200), requests[2]); verifying = false }
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 1").assertIsEnabled()
        rule.onNodeWithTag("atlas-declutter-trash").performClick()
        rule.runOnIdle { assertEquals(requests[2], requests[3]); completed = requests[3] }
        rule.onNodeWithText("Exited").assertExists()
    }

    @Test fun reviewRemoveDoesNotPersistKeepAndPhotoReturnsOnReopen() {
        val records = deck(1)
        val store = InMemoryDeclutterKeepStore()
        val scope = declutterScopeKey("album", folder, sort = "size")
        var generation by mutableIntStateOf(0)
        var requests = 0
        rule.setContent {
            AtlasGalleryTheme(dark = false) {
                key(generation) {
                    DeclutterScreen(folder, records, onExit = {},
                        onTrashRequest = { requests++ }, scopeKey = scope, keepStore = store)
                }
            }
        }
        stage(1)
        rule.awaitWindowSettled()
        rule.tap(hasTestTag("atlas-declutter-review")) {
            rule.exists(hasTestTag("atlas-declutter-trash"))
        }
        rule.awaitWindowSettled()
        rule.tap(hasText("Remove")) {
            rule.exists(hasText("No staged files yet"))
        }
        rule.runOnIdle {
            assertEquals(0, store.load(scope).size)
            assertEquals(0, requests)
            generation++
        }
        rule.awaitWindowSettled()
        rule.onNodeWithTag("atlas-declutter-complete").assertDoesNotExist()
        rule.onNodeWithTag("atlas-declutter-card").assertExists()
        rule.onNodeWithTag("atlas-declutter-review").performClick()
        rule.onNodeWithText("No staged files yet").assertIsDisplayed()
        rule.onNodeWithTag("atlas-declutter-trash").assertIsNotEnabled()
        rule.onNodeWithText("Return to swiping").assertIsDisplayed()
        saveUiEvidence("declutter-1195-empty-light.png")
        rule.onNodeWithText("Return to swiping").performClick()
        rule.onNodeWithContentDescription("Back to Gallery").performClick()
        rule.onNodeWithTag("atlas-declutter-leave-dialog").assertDoesNotExist()
    }
}

/** Isolated because SystemUI navigation overlays are device-wide. The normal
 * connected suite does not mutate them; CI launches this class separately. */
@RunWith(AndroidJUnit4::class)
class DeclutterGesture1195Test {
    private val rule = createComposeRule()
    private val isolated = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                org.junit.Assume.assumeTrue(
                    InstrumentationRegistry.getArguments().getString("class")
                        ?.substringBefore('#') == "nl.atlas.gallery.DeclutterGesture1195Test")
                base.evaluate()
            }
        }
    }
    @get:Rule val chain: RuleChain = RuleChain.outerRule(isolated)
        .around(S24DisplayRule()).around(GestureNavigationOverlayRule()).around(rule)

    @Test fun edgeBackCancelsWithoutLosingOrderAndZeroChoicesExit() {
        val rows = (1L..3L).map { MediaRecord(it,
            "content://nl.atlas.gallery.test.invalid/1195/gesture/$it", "Gesture-$it",
            "Pictures/ATLAS-Synthetic-1195/", it * 1024, it, false) }
        var generation by mutableIntStateOf(0)
        var exited by mutableStateOf(false)
        var submitted: List<MediaRecord>? = null
        rule.setContent {
            AtlasGalleryTheme(dark = false) {
                key(generation) {
                    if (exited) Text("Exited") else DeclutterScreen("Pictures/ATLAS-Synthetic-1195/",
                        rows, onExit = { exited = true }, onTrashRequest = { submitted = it })
                }
            }
        }
        fun edgeBack() {
            rule.awaitWindowSettled()
            assertEquals("2", testShell("settings get secure navigation_mode").trim())
            val metrics = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
            testShell("input swipe 1 ${metrics.heightPixels / 2} ${metrics.widthPixels / 2} ${metrics.heightPixels / 2} 300")
        }
        repeat(2) { rule.onNodeWithTag("atlas-declutter-discard").performClick() }
        edgeBack()
        rule.awaitThat("gesture discard guard") { rule.exists(hasTestTag("atlas-declutter-leave-dialog")) }
        rule.onNodeWithText("Your 2 set-aside choices will be lost.").assertExists()
        saveUiEvidence("declutter-1195-real-A-gesture.png")
        rule.onNodeWithTag("atlas-declutter-leave-stay").performClick()
        rule.onNodeWithText("Review staged (2)").assertExists()
        rule.onNodeWithTag("atlas-declutter-review").performClick()
        rule.onNodeWithTag("atlas-declutter-trash").performClick()
        rule.runOnIdle {
            assertEquals(rows.take(2), submitted)
            generation++
            submitted = null
        }
        edgeBack()
        rule.awaitThat("zero choices exits immediately") { rule.exists(hasText("Exited")) }
        rule.onNodeWithTag("atlas-declutter-leave-dialog").assertDoesNotExist()
        rule.runOnIdle { assertEquals(null, submitted) }
    }
}

/** B1-r3: actual MainActivity and MediaProvider consent, disposable fixture rows only. */
@RunWith(AndroidJUnit4::class)
class DeclutterActualTrashJourneyTest {
    private val fixtures = DeclutterBatchFixtures()
    private val rule = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule())
        .around(S24DisplayRule()).around(fixtures).around(rule)

    @Test fun cancelApprove200CancelApproveOneThroughActualAndroidConsent() {
        rule.openAlbumsSection()
        val album = hasTestTag("atlas-album-card") and hasText(fixtures.album, substring = true)
        rule.awaitThat("synthetic album", timeoutMs = 60_000L) { rule.exists(album) }
        rule.tap(album) { rule.exists(hasTestTag("atlas-header-more")) }
        rule.tap(hasTestTag("atlas-header-more")) { rule.exists(hasTestTag("atlas-open-declutter")) }
        rule.tap(hasTestTag("atlas-open-declutter")) {
            rule.exists(hasTestTag("atlas-declutter-discard"))
        }

        val order = mutableListOf<Long>()
        repeat(201) { i ->
            rule.awaitWindowSettled()
            val text = rule.onNode(hasText("ATLAS_1195_", substring = true))
                .fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }
            val name = fixtures.uris.keys.single { text.startsWith(it) }
            order.add(ContentUris.parseId(requireNotNull(fixtures.uris[name])))
            rule.tap(hasTestTag("atlas-declutter-discard")) {
                rule.exists(hasText("Review staged (${i + 1})"))
            }
            if (i == 19) {
                // Activity Back and the header share the same review-owned guard.
                rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                rule.onNodeWithTag("atlas-declutter-leave-dialog").assertExists()
                rule.onNodeWithText("Your 20 set-aside choices will be lost.").assertExists()
                saveUiEvidence("declutter-1195-real-A-system-back.png")
                rule.onNodeWithTag("atlas-declutter-leave-stay").performClick()
                rule.onNodeWithText("Review staged (20)").assertExists()
            }
        }
        assertEquals(fixtures.ids, order.toSet())
        fixtures.assertTrashed(emptySet())
        rule.tap(hasTestTag("atlas-declutter-review")) {
            rule.exists(hasTestTag("atlas-declutter-trash"))
        }
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 200 of 201")
        saveUiEvidence("declutter-1195-real-B-201.png")

        val first = order.take(200).toSet()
        rule.answerTrashConsent(allow = false, frame = "declutter-1195-real-C-android-first.png")
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 200 of 201")
            .assertIsEnabled()
        fixtures.assertTrashed(emptySet())
        saveUiEvidence("declutter-1195-real-E-first-cancel.png")

        rule.answerTrashConsent(allow = true)
        rule.awaitThat("one remaining staged row", timeoutMs = 30_000L) {
            rule.exists(hasTestTag("atlas-declutter-trash") and hasText("Delete 1"))
        }
        fixtures.assertTrashed(first)
        rule.onNodeWithText("1 set aside").assertExists()
        saveUiEvidence("declutter-1195-real-D-between-rounds.png")

        rule.answerTrashConsent(allow = false)
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 1").assertIsEnabled()
        fixtures.assertTrashed(first)
        rule.answerTrashConsent(allow = true)
        rule.awaitThat("final round exits", timeoutMs = 30_000L) {
            !rule.exists(hasTestTag("atlas-declutter-surface"))
        }
        fixtures.assertTrashed(fixtures.ids)
    }
}

/** Real host validation failure: a staged synthetic row changes after review. */
@RunWith(AndroidJUnit4::class)
class DeclutterValidationError1195Test {
    private val fixtures = DeclutterBatchFixtures(1)
    private val rule = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule())
        .around(S24DisplayRule()).around(fixtures).around(rule)

    @Test fun changedRowRejectsConsentAndRetainsChoice() {
        rule.openAlbumsSection()
        val album = hasTestTag("atlas-album-card") and hasText(fixtures.album, substring = true)
        rule.awaitThat("synthetic validation album", timeoutMs = 60_000L) { rule.exists(album) }
        rule.tap(album) { rule.exists(hasTestTag("atlas-header-more")) }
        rule.tap(hasTestTag("atlas-header-more")) { rule.exists(hasTestTag("atlas-open-declutter")) }
        rule.tap(hasTestTag("atlas-open-declutter")) { rule.exists(hasTestTag("atlas-declutter-discard")) }
        rule.onNodeWithTag("atlas-declutter-discard").performClick()
        rule.onNodeWithTag("atlas-declutter-review").performClick()
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        assertEquals(1, resolver.update(fixtures.uris.values.single(), ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "ATLAS_1195_changed.png")
        }, null, null))
        rule.onNodeWithTag("atlas-declutter-trash").performClick()
        // Toast accessibility events vary by Android release; assert the durable
        // in-app error instead, while retaining the refusal and no-trash checks.
        rule.awaitThat("stale MediaStore row refused", timeoutMs = 15_000L) {
            rule.exists(hasTestTag("atlas-declutter-validation-error"))
        }
        rule.onNodeWithTag("atlas-declutter-validation-error")
            .assertTextEquals("Selected files changed or became inaccessible. " +
                "Start this review again; nothing was trashed.")
        saveUiEvidence("declutter-1195-validation-error-light.png")
        rule.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 1").assertIsEnabled()
        rule.onNodeWithText("1 set aside").assertExists()
        fixtures.assertTrashed(emptySet())
    }
}

private class DeclutterBatchFixtures(private val count: Int = 201) : TestRule {
    val album = "ATLAS-Declutter-1195-" + java.util.UUID.randomUUID().toString().take(8)
    val uris = linkedMapOf<String, Uri>()
    val ids: Set<Long> get() = uris.values.mapTo(HashSet()) { ContentUris.parseId(it) }

    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val context = instrumentation.targetContext
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                    .forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
                clearGalleryInventoryCacheForTest(context)
                val resolver = context.contentResolver
                try {
                    repeat(count) { index ->
                        val name = "ATLAS_1195_${index.toString().padStart(3, '0')}.png"
                        val uri = requireNotNull(resolver.insert(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/$album/")
                                put(MediaStore.MediaColumns.IS_PENDING, 1)
                            }))
                        uris[name] = uri
                        val bitmap = Bitmap.createBitmap(32 + index % 20, 32, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.rgb(index % 255, 170, 220))
                            requireNotNull(resolver.openOutputStream(uri)).use {
                                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                            }
                        } finally { bitmap.recycle() }
                        check(resolver.update(uri, ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        }, null, null) == 1)
                    }
                    base.evaluate()
                } finally {
                    // Only the precise rows inserted by this fixture.
                    uris.values.forEach { resolver.delete(it, null, null) }
                }
            }
        }

    fun assertTrashed(expected: Set<Long>) = assertTrashedRows(ids, expected)
}

/** Presses the counted Delete and answers Android's own Trash dialog. */
internal fun AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>.answerTrashConsent(
    allow: Boolean, frame: String? = null
) {
    awaitWindowSettled()
    onNodeWithTag("atlas-declutter-trash").performClick()
    answerTrashQuestion(allow, frame)
    awaitThat("Activity resumed after Android consent", timeoutMs = 30_000L) {
        activityRule.scenario.state == androidx.lifecycle.Lifecycle.State.RESUMED
    }
    waitForIdle()
}

/**
 * Answers Android's own Trash dialog once it is there. [whileAsked] runs while it stands open. It does
 * not wait for the app: where files go in rounds, the next question can come at once.
 */
internal fun AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>.answerTrashQuestion(
    allow: Boolean, frame: String? = null, whileAsked: () -> Unit = {}
) {
    val rule = this
    val automation = interactiveUiAutomation()
    var consent: AccessibilityNodeInfo? = null
    rule.awaitThat("MediaProvider Trash consent", timeoutMs = 60_000L) {
        val roots = automation.windows.mapNotNull { it.root } +
            listOfNotNull(automation.rootInActiveWindow)
        consent = roots.firstOrNull {
            it.packageName?.toString()?.startsWith("com.android.providers.media") == true &&
                findButton(it) { label -> label.equals("Allow", true) ||
                    label.startsWith("Allow ", true) } != null
        }
        consent != null
    }
    val root = requireNotNull(consent)
    frame?.let { saveUiEvidence(it) }
    whileAsked()
    if (allow) {
        val button = requireNotNull(findButton(root) {
            it.equals("Allow", true) || it.startsWith("Allow ", true)
        }) { "MediaProvider consent lost its Allow button" }
        check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    } else {
        val button = findButton(root) { it.equals("Deny", true) || it.equals("Cancel", true) }
        if (button == null || !button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            check(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        }
    }
}

private fun findButton(root: AccessibilityNodeInfo, accept: (String) -> Boolean): AccessibilityNodeInfo? {
    fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 30) return null
        if (node.text?.toString()?.trim()?.let(accept) == true) {
            generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }
                ?.let { return it }
        }
        return (0 until node.childCount).firstNotNullOfOrNull {
            walk(node.getChild(it), depth + 1)
        }
    }
    return walk(root, 0)
}

/** Of the rows [ids], exactly [expected] are in Trash and none is gone. */
internal fun assertTrashedRows(ids: Set<Long>, expected: Set<Long>) {
    val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
    val args = Bundle().apply {
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
            "${MediaStore.MediaColumns._ID} IN (${ids.joinToString(",") { "?" }})")
        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, ids.map { it.toString() }.toTypedArray())
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
    }
    val seen = mutableSetOf<Long>()
    val trashed = mutableSetOf<Long>()
    requireNotNull(resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_TRASHED), args, null)).use {
        while (it.moveToNext()) {
            val id = it.getLong(0)
            seen.add(id)
            if (it.getInt(1) != 0) trashed.add(id)
        }
    }
    assertEquals(ids, seen)
    assertEquals(expected, trashed)
}
