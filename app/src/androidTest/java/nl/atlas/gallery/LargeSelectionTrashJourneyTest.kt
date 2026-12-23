package nl.atlas.gallery

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureorganization.BatchCounts
import nl.atlas.gallery.featureorganization.BatchDeviceStore
import nl.atlas.gallery.featureorganization.BatchItemResult
import nl.atlas.gallery.featureorganization.BatchOperationPanel
import nl.atlas.gallery.featureorganization.BatchOperations
import nl.atlas.gallery.featureorganization.BatchOutcome
import nl.atlas.gallery.featureorganization.BatchPhase
import nl.atlas.gallery.featureorganization.BatchProgress
import nl.atlas.gallery.featureorganization.BatchRoundAction
import nl.atlas.gallery.featureorganization.BatchShareLimit
import nl.atlas.gallery.featureorganization.BatchStop
import nl.atlas.gallery.featureorganization.SamsungSelectionBottomBar
import nl.atlas.gallery.featureorganization.SelectionMoreAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.featureorganization.batchOutcomeText
import nl.atlas.gallery.featureorganization.batchShareLimitText
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.Recreate
import nl.atlas.gallery.testkit.awaitCatalogueAtRest
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.recreateMidTask
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.testShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * LIMIT-1 (#1196) in the real Activity at the S24+ size, on invented flat
 * squares this file draws, inserts and deletes. Everything is counted in
 * MediaStore itself, never read from Atlas's own message alone.
 *
 * An album of 450, over the old Trash limit of 200, goes to Trash in one go.
 */
@RunWith(AndroidJUnit4::class)
class LargeSelectionTrashJourneyTest {
    private val library = LargeLibrary(BIG to 450, BYSTANDER to 3)
    private val compose = createAndroidComposeRule<MainActivity>()
    private val steps = LargeSelectionSteps(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark = false)).around(library).around(compose)

    @Test fun aWholeAlbumOverTheOldLimitGoesToTrashInOneGo() {
        assertEquals(450, library.active(BIG).size)
        steps.openFolder(BIG)
        steps.selectWholeFolder("450 selected")
        compose.onNodeWithTag("atlas-selection-trash").assertIsEnabled()
        compose.onNodeWithTag("atlas-selection-share").assertIsEnabled()
        saveUiEvidence("limit1-over-old-limit.png")

        compose.tap(hasTestTag("atlas-selection-trash"))
        steps.answerConsent(allow = true, shot = "limit1-trash-consent.png")
        steps.awaitResult("450 moved to Trash.")
        compose.awaitWindowSettled()
        assertTrue("Undo of one round", compose.exists(hasTestTag("atlas-trash-undo")))
        saveUiEvidence("limit1-trash-done.png")
        assertEquals("still in the folder", emptySet<Long>(), library.active(BIG))
        assertEquals("in Trash", 450, library.trashed(BIG))
        assertEquals("another album", 3, library.active(BYSTANDER).size)
    }
}

/**
 * 2,050 items need two of Android's confirmations. The first is allowed, the
 * second denied: 2,000 are in Trash, exactly the other 50 stay selected, and
 * Delete again finishes only those.
 */
@RunWith(AndroidJUnit4::class)
class LargeSelectionRoundsJourneyTest {
    private val library = LargeLibrary(BIG to 2_050, BYSTANDER to 3)
    private val compose = createAndroidComposeRule<MainActivity>()
    private val steps = LargeSelectionSteps(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark = false)).around(library).around(compose)

    @Test fun aSecondRoundThatIsDeniedLeavesExactlyTheRestSelected() {
        steps.openFolder(BIG)
        steps.selectWholeFolder("2,050 selected")
        // Share alone is off, and says why before a tap.
        compose.onNodeWithTag("atlas-selection-share").assertIsNotEnabled()
        compose.onNodeWithTag("atlas-selection-trash").assertIsEnabled()
        assertTrue(compose.exists(hasTestTag("atlas-selection-share-limit") and
            hasText("Share up to 500 items at a time.")))
        saveUiEvidence("limit1-share-over-limit.png")

        compose.tap(hasTestTag("atlas-selection-trash"))
        steps.answerConsent(allow = true)
        compose.awaitThat("2,000 in Trash and a question about the other 50", 120_000L) {
            library.active(BIG).size == 50 && steps.batchLog("consent requested steps=50 round=2")
        }
        steps.answerConsent(allow = false, shot = "limit1-second-round-consent.png")
        steps.awaitResult("Stopped. 2,000 moved, 50 left unchanged.")
        compose.awaitWindowSettled()
        steps.shown(hasTestTag("atlas-selection-count") and hasText("50 selected"))
        saveUiEvidence("limit1-round-cancelled.png")
        val left = library.active(BIG)
        assertEquals("not in Trash", 50, left.size)
        assertEquals("in Trash", 2_000, library.trashed(BIG))

        // The retry asks about those 50 only.
        compose.awaitThat("Delete is available again", 60_000L) { steps.enabled("atlas-selection-trash") }
        compose.tap(hasTestTag("atlas-selection-trash"))
        steps.answerConsent(allow = true)
        steps.awaitResult("50 moved to Trash.")
        compose.awaitWindowSettled()
        assertEquals("still in the folder", emptySet<Long>(), library.active(BIG))
        assertEquals("in Trash", 2_050, library.trashed(BIG))
        assertEquals("another album", 3, library.active(BYSTANDER).size)
    }
}

/**
 * Favourite, Copy and Move of 1,200 items, over the old limit of 500. The
 * first copy is stopped halfway, the second copies only the rest while the
 * phone is turned: each photo ends up in the folder exactly once. "Halfway" is
 * a held copy ([HeldCopies]), so it is the same on a slow and a fast emulator.
 */
@RunWith(AndroidJUnit4::class)
class LargeSelectionFavouriteCopyMoveJourneyTest {
    private val library = LargeLibrary(BIG to TOTAL, COPIES to 1, MOVED to 1, BYSTANDER to 3)
    private val compose = createAndroidComposeRule<MainActivity>()
    private val steps = LargeSelectionSteps(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark = true)).around(library).around(compose)

    @Test fun everyActionTakesTheWholeAlbumAndARetryRepeatsNothing() {
        val originals = library.names(BIG)
        assertEquals(TOTAL, originals.size)

        // Favourite. The test images approve this request without a dialog; other images may ask.
        steps.openFolder(BIG)
        steps.selectWholeFolder("1,200 selected")
        compose.tap(hasTestTag("atlas-selection-more"))
        steps.shown(hasTestTag("atlas-selection-more-favourite"))
        compose.tap(hasTestTag("atlas-selection-more-favourite"))
        steps.answerConsent(allow = true, unasked = { steps.resultSays("1,200 added to Favourites.") })
        steps.awaitResult("1,200 added to Favourites.")
        compose.awaitWindowSettled()
        assertEquals("favourites", TOTAL, library.favourites(BIG))
        assertEquals("favourites elsewhere", 0, library.favourites(BYSTANDER))

        // Copy, stopped halfway: 300 are done, the next ones have not begun.
        val held = HeldCopies(compose, limit = 300)
        steps.selectWholeFolder("1,200 selected")
        steps.pickFolder("atlas-selection-copy-to-album", COPIES)
        compose.awaitThat("300 copies and the panel", 120_000L) {
            library.names(COPIES).size == 301 && compose.exists(hasTestTag("atlas-batch-cancel"))
        }
        compose.tap(hasTestTag("atlas-batch-cancel"))
        steps.awaitResult("Stopped. 300 copied, 900 not copied.")
        compose.waitForIdle()
        saveUiEvidence("limit1-copy-stopped-dark.png")
        val copied = library.names(COPIES) - library.first(COPIES)
        assertEquals("copied before Cancel remaining", 300, copied.size)
        steps.shown(hasTestTag("atlas-selection-count") and hasText("900 selected"))
        assertTrue("only photos of the selection", originals.containsAll(copied))

        // The retry copies the rest, and turning the phone in the middle neither stops nor repeats it.
        held.limit = 200
        compose.awaitThat("Copy is available again", 60_000L) { steps.enabled("atlas-selection-more") }
        steps.pickFolder("atlas-selection-copy-to-album", COPIES)
        compose.awaitThat("200 more copies and the panel", 120_000L) {
            library.names(COPIES).size == 501 && compose.exists(hasTestTag("atlas-batch-panel"))
        }
        compose.recreateMidTask(Recreate.ROTATION)
        steps.shown(hasTestTag("atlas-batch-panel"))
        assertEquals("the same copy still waits", 501, library.names(COPIES).size)
        held.limit = Int.MAX_VALUE
        compose.awaitThat("every photo copied", 120_000L) { library.names(COPIES).size >= TOTAL + 1 }
        compose.awaitThat("the copy panel closed", 60_000L) { !compose.exists(hasTestTag("atlas-batch-panel")) }
        assertEquals("each photo once", originals + library.first(COPIES), library.names(COPIES))
        assertEquals("files in the folder", TOTAL + 1, library.active(COPIES).size)
        assertEquals("the originals", originals, library.names(BIG))

        // Move, with one of Android's confirmations.
        steps.openFolder(BIG)
        steps.selectWholeFolder("1,200 selected")
        steps.pickFolder("atlas-selection-move-to-album", MOVED)
        steps.answerConsent(allow = true)
        steps.awaitResult("Moved 1,200 items to $MOVED")
        compose.awaitWindowSettled()
        saveUiEvidence("limit1-move-done-dark.png")
        assertEquals("left behind", emptySet<Long>(), library.active(BIG))
        assertEquals("moved", originals + library.first(MOVED), library.names(MOVED))
        assertEquals("another album", 3, library.active(BYSTANDER).size)
    }

    private companion object {
        const val TOTAL = 1_200
    }
}

@RunWith(AndroidJUnit4::class)
class LargeSelectionLightStatesTest : LargeSelectionStates(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class LargeSelectionDark200StatesTest : LargeSelectionStates(dark = true, fontScale = 2f)

/** States the real library cannot be asked for: a round in progress, no answer from MediaStore, a checked retry. */
abstract class LargeSelectionStates(private val dark: Boolean, fontScale: Float) {
    private val look = if (dark) "dark200" else "light"
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(compose)

    @Test fun progressProviderFailureAndRetry() {
        var progress by mutableStateOf<BatchProgress?>(progress(2_000, BatchPhase.CONSENT))
        var unchecked by mutableStateOf<BatchOutcome?>(null)
        var cancelled = 0
        var checked = 0
        val messages = SelectionResultMessages()
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = {
                        val now = progress
                        if (now == null) SelectionResultSnackbarHost(messages)
                        else BatchOperationPanel(now, unchecked, onCancel = { cancelled++ },
                            onCheck = { checked++ }, onClose = {})
                    },
                    bottomBar = {
                        SamsungSelectionBottomBar(count = 5_400, enabled = progress == null, allFavourite = false,
                            onShare = {}, onTrash = {}, onFavourite = {},
                            moreActions = listOf(SelectionMoreAction("Copy to folder",
                                "atlas-selection-copy-to-album") {}),
                            shareLimit = batchShareLimitText(BatchShareLimit.COUNT))
                    }
                ) { insets -> Box(Modifier.fillMaxSize()) { insets.calculateTopPadding() } }
            }
        }

        // Between two of Android's confirmations.
        compose.waitForNode(hasTestTag("atlas-batch-count") and hasText("2,000 of 5,400 moved to Trash"))
        compose.waitForNode(hasTestTag("atlas-batch-detail") and hasText("Round 2 of 3 pending"))
        compose.onNodeWithTag("atlas-batch-cancel").assertHeightIsAtLeast(48.dp)
        compose.waitForIdle()
        saveUiEvidence("limit1-progress-$look.png")
        compose.tap(hasTestTag("atlas-batch-cancel")) { cancelled == 1 }

        // MediaStore stopped answering: the real reason, and no way to change anything yet.
        val unreadable = outcome(confirmed = 2_000, unknown = 2_000, rechecked = false, stop = BatchStop(
            "Reading the result back failed: java.lang.IllegalStateException: MediaStore returned " +
                "no cursor for 500 selected items", byUser = false))
        compose.runOnIdle { unchecked = unreadable }
        compose.waitForNode(hasText("2,000 outcome not verified."), useUnmergedTree = true)
        compose.onNodeWithTag("atlas-batch-check").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("atlas-batch-close").assertHeightIsAtLeast(48.dp)
        compose.waitForIdle()
        saveUiEvidence("limit1-provider-failure-$look.png")
        compose.tap(hasTestTag("atlas-batch-check")) { checked == 1 }

        // Read again: only the verified rest is offered for a retry.
        val retry = batchOutcomeText(outcome(confirmed = 2_000, unknown = 0, rechecked = true, stop = null))
        compose.runOnIdle { progress = null; messages.show(retry) }
        compose.waitForNode(hasTestTag("atlas-selection-result-text") and
            hasText("3,400 verified unchanged.", substring = true))
        compose.onNodeWithTag("atlas-selection-trash").assertIsEnabled()
        compose.waitForIdle()
        saveUiEvidence("limit1-retry-$look.png")
    }

    private fun progress(confirmed: Int, phase: BatchPhase) = BatchProgress(1L, BatchRoundAction.TRASH, null, null,
        BatchCounts(confirmed, 0, 0, 0, 0, TOTAL - confirmed), round = 2, rounds = 3, phase = phase, stop = null)

    private fun outcome(confirmed: Int, unknown: Int, rechecked: Boolean, stop: BatchStop?) = BatchOutcome(
        1L, BatchRoundAction.TRASH, null, null,
        BatchCounts(confirmed, 0, 0, 0, unknown, TOTAL - confirmed - unknown),
        confirmed = List(confirmed) { "done$it" }, remaining = List(TOTAL - confirmed) { "left$it" },
        verified = rechecked, stop = stop, failure = null, reasons = emptyMap(), rechecked = rechecked)

    private companion object {
        const val TOTAL = 5_400
    }
}

private const val TAG = "ATLAS_TEST_LARGE_SELECTION"
private const val ROOT = "Pictures/ATLAS-Large-"
private const val BIG = "ATLAS-Large-Trips"
private const val BYSTANDER = "ATLAS-Large-Bystander"
private const val COPIES = "ATLAS-Large-Copies"
private const val MOVED = "ATLAS-Large-Moved"

/** The steps a person takes, shared by the journeys above. */
private class LargeSelectionSteps(private val compose: AndroidComposeTestRule<*, MainActivity>) {
    fun shown(matcher: SemanticsMatcher) =
        compose.awaitThat("shown: ${matcher.description}", 60_000L) { compose.exists(matcher) }

    fun enabled(tag: String) = compose.exists(hasTestTag(tag) and androidx.compose.ui.test.isEnabled())

    fun resultSays(part: String) =
        compose.exists(hasTestTag("atlas-selection-result-text") and hasText(part, substring = true))

    fun awaitResult(part: String) = compose.awaitThat("the result \"$part\"", 120_000L) { resultSays(part) }

    /** Atlas's own line for the round it is asking about, from the running batch. */
    fun batchLog(line: String) = testShell("logcat -d -s ATLAS_BATCH:I").contains(line)

    fun openFolder(title: String) {
        val page = hasTestTag("atlas-header-title") and hasText(title)
        if (compose.exists(page)) return
        compose.openAlbumsSection()
        // Thousands of new photos reach Atlas in steps, and each step builds the folder cards again.
        compose.awaitCatalogueAtRest()
        val card = hasTestTag("atlas-album-card") and hasText(title, substring = true)
        // Albums shows "Loading albums…" for a moment after each of those publications (#2312):
        // a card found before one is gone after it (run 51281217785).
        compose.awaitCatalogueAtRest()
        compose.awaitThat("album card $title", 60_000L) {
            runCatching { compose.onNodeWithTag("atlas-album-grid").performScrollToNode(card) }.isSuccess
        }
        // The card can sit under the floating slab; opening it is not what this test is about.
        compose.onNode(card).performSemanticsAction(SemanticsActions.OnClick)
        shown(page)
    }

    /** Hold one photo, then All: the way to take a month or a whole folder. */
    fun selectWholeFolder(expected: String) {
        val tile = SemanticsMatcher("a photo") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("atlas-timeline-media-") == true
        }
        // Thousands of fresh or changed rows reach Atlas in steps, and each step empties the open folder briefly.
        compose.awaitCatalogueAtRest()
        shown(tile)
        compose.waitForIdle()
        compose.onAllNodes(tile)[0].performTouchInput { longClick() }
        shown(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        compose.tap(hasTestTag("atlas-selection-all"))
        shown(hasTestTag("atlas-selection-count") and hasText(expected))
        compose.waitForIdle()
    }

    fun pickFolder(action: String, title: String) {
        compose.tap(hasTestTag("atlas-selection-more"))
        shown(hasTestTag(action))
        compose.tap(hasTestTag(action))
        shown(hasTestTag("atlas-album-picker-grid"))
        compose.awaitThat("$title in the picker", 60_000L) {
            runCatching { compose.onNodeWithTag("atlas-album-picker-grid").performScrollToNode(hasText(title)) }.isSuccess
        }
        compose.tap(hasText(title))
    }

    /**
     * Presses Allow or Deny once, in MediaProvider's own window and never in
     * another app's, then waits until exactly that window is gone. A second
     * question is a second call. [unasked]: this Android approved without a
     * question. While its window is in front, only exists() may look at Atlas.
     */
    fun answerConsent(allow: Boolean, shot: String? = null, unasked: () -> Boolean = { false }) {
        val automation = interactiveUiAutomation()
        var pending = shot
        var pressed: Int? = null
        fun windows() = automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow)
        fun keepWaiting(roots: List<AccessibilityNodeInfo>) {
            roots.firstOrNull { it.findAccessibilityNodeInfosByText("isn't responding").isNotEmpty() }
                ?.let { anr -> button(anr) { it.equals("Wait", true) }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        }
        compose.awaitThat("Android's question answered (allow=$allow)", timeoutMs = 120_000L) {
            if (unasked()) return@awaitThat true
            val roots = windows()
            keepWaiting(roots)
            val answer = roots.filter {
                it.packageName?.toString()?.startsWith("com.android.providers.media") == true
            }.firstNotNullOfOrNull { root ->
                button(root) { label ->
                    if (allow) label.equals("Allow", true) || label.startsWith("Allow ", true)
                    else label.equals("Deny", true) || label.equals("Cancel", true) ||
                        label.equals("Don't allow", true)
                }
            }
            if (answer != null) {
                pending?.let { saveUiEvidence(it); pending = null }
                val window = answer.windowId
                if (answer.performAction(AccessibilityNodeInfo.ACTION_CLICK)) pressed = window
            }
            pressed != null
        }
        Log.i(TAG, "consent allow=$allow window=$pressed")
        val answered = pressed ?: return
        compose.awaitThat("the answered question is gone (allow=$allow)", timeoutMs = 120_000L) {
            keepWaiting(windows())
            automation.windows.none { it.id == answered }
        }
    }

    /** Only a button that can be pressed: after an answer Android keeps its window open while it works. */
    private fun button(root: AccessibilityNodeInfo, accept: (String) -> Boolean): AccessibilityNodeInfo? {
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 30) return null
            val label = (node.text ?: node.contentDescription)?.toString()?.trim()
            if (label != null && accept(label)) {
                return generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable && it.isEnabled }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)?.let { return it }
            return null
        }
        return walk(root, 0)
    }
}

/**
 * Atlas's real copies, but each batch waits before it begins item number
 * [limit] + 1. The middle of a copy then lasts until the test goes on.
 */
private class HeldCopies(compose: AndroidComposeTestRule<*, MainActivity>, limit: Int) {
    private val open = MutableStateFlow(limit)
    var limit: Int by open::value

    init {
        compose.runOnUiThread {
            val operations = ViewModelProvider(compose.activity)[BatchOperations::class.java]
            val real = operations.stores
            operations.stores = { intent, records, steps, grant, log ->
                val store = real(intent, records, steps, grant, log)
                val begun = AtomicInteger()
                object : BatchDeviceStore by store {
                    override suspend fun apply(identity: String): BatchItemResult {
                        val number = begun.incrementAndGet()
                        open.first { number <= it }
                        return store.apply(identity)
                    }
                }
            }
        }
    }
}

/** Invented photos, inserted before the Activity starts and deleted afterwards, those in Trash included. */
private class LargeLibrary(private vararg val albums: Pair<String, Int>) : TestRule {
    private lateinit var context: Context
    private val resolver: ContentResolver get() = context.contentResolver

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            context = instrumentation.targetContext
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
            }
            val prefs = HiddenAlbums.preferences(context)
            val asked = if (prefs.contains(ASKED)) prefs.getBoolean(ASKED, false) else null
            // The one-time question about photo locations has its own journeys (#1460).
            prefs.edit().putBoolean(ASKED, true).commit()
            wipe()
            clearGalleryInventoryCacheForTest(context)
            try {
                albums.forEach { (album, count) -> insert(album, count) }
                base.evaluate()
            } finally {
                Log.i(TAG, "deleted ${wipe()} invented items")
                clearGalleryInventoryCacheForTest(context)
                prefs.edit().apply { if (asked == null) remove(ASKED) else putBoolean(ASKED, asked) }.commit()
            }
        }
    }

    fun active(album: String): Set<Long> = rows(album, MediaStore.MediaColumns._ID) { it.toLong() }.toSet()
    fun names(album: String): Set<String> = rows(album, MediaStore.MediaColumns.DISPLAY_NAME) { it }.toSet()
    fun first(album: String): String = name(album, 0)
    fun favourites(album: String): Int =
        rows(album, MediaStore.MediaColumns.IS_FAVORITE) { it }.count { it == "1" }
    fun trashed(album: String): Int = rows(album, MediaStore.MediaColumns._ID, MediaStore.MATCH_ONLY) { it }.size

    private fun <T> rows(album: String, column: String, trashed: Int = MediaStore.MATCH_EXCLUDE,
        read: (String) -> T): List<T> = buildList {
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.RELATIVE_PATH} = ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("Pictures/$album/"))
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, trashed)
        }
        checkNotNull(resolver.query(IMAGES, arrayOf(column), args, null)).use {
            while (it.moveToNext()) add(read(it.getString(0)))
        }
    }

    private fun name(album: String, i: Int) = "atlas-1196-${album.substringAfterLast('-')}-%04d.png".format(i)

    private fun insert(album: String, count: Int) {
        val workers = Executors.newFixedThreadPool(INSERT_WORKERS)
        try {
            (0 until count).map { i ->
                workers.submit(Callable { insertOne(album, name(album, i), PICTURES[i % PICTURES.size]) })
            }.forEach { it.get() }
        } finally {
            workers.shutdownNow()
        }
        assertEquals("inserted into $album", count, active(album).size)
    }

    private fun insertOne(album: String, name: String, picture: ByteArray): Uri {
        val uri = requireNotNull(resolver.insert(IMAGES, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/$album/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })) { "MediaStore made no row for $name" }
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(picture) }
        assertEquals("published $name", 1, resolver.update(ContentUris.withAppendedId(IMAGES, ContentUris.parseId(uri)),
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null))
        return uri
    }

    /** Only this file's own folders, also what a killed earlier run left behind. */
    private fun wipe(): Int = resolver.delete(IMAGES, Bundle().apply {
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?")
        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("$ROOT%"))
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
    })

    private companion object {
        const val ASKED = "mediaLocationAsked"
        const val INSERT_WORKERS = 4
        val IMAGES: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        /** Twelve flat colours, drawn once. */
        val PICTURES: List<ByteArray> = (0 until 12).map { i ->
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.HSVToColor(floatArrayOf(i * 30f, .55f, .85f)))
            ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                bitmap.recycle()
                out.toByteArray()
            }
        }
    }
}
