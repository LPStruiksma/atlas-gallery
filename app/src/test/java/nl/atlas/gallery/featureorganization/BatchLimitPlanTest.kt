package nl.atlas.gallery.featureorganization

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import nl.atlas.gallery.CurrentDeclutterMedia
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.jvmScreenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun photo(id: Long, folder: String = "Pictures/Fiction/") = MediaRecord(
    id, "content://media/external_primary/images/media/$id", "p$id.jpg", folder, 10L, id, false,
    modifiedAtSeconds = 1_760_000_000L, volumeName = "external_primary")

/** LIMIT-1 rev 3 (#1196): total selection is not a MediaStore round or Share payload. */
class BatchLimitPlanTest {
    private val offered = BatchSelectionAction.entries.toSet()
    private val mutations = setOf(BatchSelectionAction.TRASH,
        BatchSelectionAction.FAVORITE, BatchSelectionAction.COPY, BatchSelectionAction.MOVE)
    private val family = AlbumTransferTarget("external_primary", "Pictures/Fiction-Family/", "Fiction-Family")

    @Test fun nonShareActionsRemainReachableAcrossOldCapsAndRoundBoundaries() {
        for (count in listOf(1, 200, 201, 500, 501, 2000, 2001, 5400, 150000)) {
            val plan = planBatchSelection(
                BatchSelectionUiState(count, count, sourceCurrent = true), offered)
            assertTrue("count=$count", plan.actions.containsAll(mutations))
            assertTrue("count=$count", plan.presentedActions.containsAll(mutations))
            assertEquals(count <= MAX_BATCH_SHARE_ITEMS, BatchSelectionAction.SHARE in plan.actions)
        }
    }

    @Test fun emptyStaleAndBusySelectionsNeverEnableMutations() {
        for (state in listOf(
            BatchSelectionUiState(0, 150000, sourceCurrent = true),
            BatchSelectionUiState(5400, 150000, sourceCurrent = false),
            BatchSelectionUiState(5400, 150000, sourceCurrent = true, isOperating = true)
        )) {
            assertTrue(planBatchSelection(state, offered).actions.isEmpty())
        }
    }

    @Test fun transferEligibilityIsIndependentOfShareCountButStillRequiresAccess() {
        val records = (1L..5400L).map(::photo)
        val selection = GalleryBatchSelection.of(records, 1L, records.map { it.uri }.toSet())!!
        assertEquals(BatchTransferGate.PROCEED,
            gateBatchTransfer(selection, false, true, true))
        assertEquals(BatchTransferGate.ACCESS_CHANGED,
            gateBatchTransfer(selection, false, false, true))
        assertEquals(BatchTransferGate.IGNORE,
            gateBatchTransfer(selection, true, true, true))
    }

    @Test fun shareIsLimitedByCountAndByMessageSizeAndSaysWhich() {
        fun uris(n: Int, length: Int = 50) = (1..n).map { it.toString().padStart(length, '0') }
        assertEquals(BatchShareLimit.NONE, batchShareLimit(uris(500)))
        assertNull(batchShareLimitText(batchShareLimit(uris(500))))
        assertEquals("Share up to 500 items at a time.",
            batchShareLimitText(batchShareLimit(uris(501))))
        // Few items, but addresses so long that the message would not fit.
        assertEquals("These selected items are too large to share together.",
            batchShareLimitText(batchShareLimit(uris(400, 1_000))))
        // The estimate stays above every size measured on Android 11, 13 and 15 (#1196).
        assertTrue(batchShareBytes(uris(1_693, 47)) > 515_000)
    }

    @Test fun narrowingKeepsOnlyItemsThatWereSelected() {
        val records = (1L..5L).map(::photo)
        val selection = GalleryBatchSelection.of(records, 3L, records.take(4).map { it.uri }.toSet())!!
        val narrowed = selection.narrowedTo(listOf(records[1].uri, records[4].uri))!!
        assertEquals(setOf(records[1].uri), narrowed.uris)
        assertTrue(narrowed.isCurrentFor(records, 3L, accessOk = true))
        assertNull(selection.narrowedTo(emptyList()))
    }

    @Test fun aRowIsOnlyTouchedWhileItIsStillTheSelectedItem() {
        val item = photo(7)
        fun row(name: String = item.name, path: String = item.relativePath, size: Long = item.sizeBytes,
                trashed: Boolean = false, favourite: Boolean = false, video: Boolean = false) =
            BatchRow(CurrentDeclutterMedia(7, name, path, size, item.modifiedAtSeconds, trashed),
                video, "external_primary", favourite)
        fun intent(action: BatchRoundAction, favourite: Boolean? = null) = FrozenBatchIntent(action,
            listOf(item.uri), favourite,
            family.takeIf { action == BatchRoundAction.MOVE || action == BatchRoundAction.COPY })
        val trash = intent(BatchRoundAction.TRASH)
        assertEquals(BatchObservation.Ready, batchVerdict(trash, item, row()))
        assertEquals(BatchObservation.Done, batchVerdict(trash, item, row(trashed = true)))
        val edited = batchVerdict(trash, item, row(name = "secret-name.jpg", size = 11)) as BatchObservation.Changed
        assertTrue(edited.reason, "same_name=false" in edited.reason && "size=10->11" in edited.reason)
        assertFalse("a reason never carries a file name", "secret-name" in edited.reason)
        assertTrue(batchVerdict(trash, item, row(video = true)) is BatchObservation.Changed)
        for (direction in listOf(true, false)) {
            val favourite = intent(BatchRoundAction.FAVOURITE, direction)
            assertEquals(BatchObservation.Ready, batchVerdict(favourite, item, row(favourite = !direction)))
            assertEquals(BatchObservation.Done, batchVerdict(favourite, item, row(favourite = direction)))
        }
        val move = intent(BatchRoundAction.MOVE)
        assertEquals(BatchObservation.Ready, batchVerdict(move, item, row()))
        assertEquals(BatchObservation.Done, batchVerdict(move, item, row(path = family.relativePath)))
        assertTrue(batchVerdict(move, item, row(path = "Pictures/Elsewhere/")) is BatchObservation.Changed)
        for (action in listOf(move, intent(BatchRoundAction.COPY), intent(BatchRoundAction.FAVOURITE, true)))
            assertTrue(batchVerdict(action, item, row(trashed = true)) is BatchObservation.Changed)
    }
}

/** The host side of a batch: exact results, a recreated activity, a restarted app and the selection. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class BatchOperationHostJvmTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val photos = (1L..2_500L).map(::photo)
    private val trashed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var operations by mutableStateOf(BatchOperations(app))
    private var selection by mutableStateOf<GalleryBatchSelection?>(
        GalleryBatchSelection.of(photos, 1L, photos.map { it.uri }.toSet()), referentialEqualityPolicy())
    private val results = SelectionResultMessages()
    private var undo: List<String>? = null

    /** Android's side of the launcher: remembers what was opened and answers on request. */
    private val launches = ArrayList<Int>()
    private val registry = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                                         options: ActivityOptionsCompat?) { launches += requestCode }
        }
    }

    private fun library(rounds: MutableList<BatchRound>) = { intent: FrozenBatchIntent, _: List<MediaRecord>,
        _: List<AlbumTransferStep>, _: GalleryMediaGrant, _: (String) -> Unit ->
        object : BatchDeviceStore {
            override val locationUnavailable = 0
            override fun accessProblem(): String? = null
            override fun observe(identities: List<String>) = identities.associateWith {
                if (it in trashed) BatchObservation.Done else BatchObservation.Ready }
            override suspend fun apply(identity: String) = error("Trash changes nothing itself: ${intent.action}")
            override fun request(round: BatchRound): PendingIntent {
                rounds += round
                return PendingIntent.getActivity(app, round.index, Intent("synthetic"), PendingIntent.FLAG_IMMUTABLE)
            }
        }
    }

    @Composable private fun Content() {
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
            BatchOperationHost(operations, BatchScreen(results, { selection }, { selection = it },
                shown = { photos to 1L }, reselect = { selection = it },
                onTransferred = { _, _, _ -> error("not a transfer") }, onLibraryChanged = {},
                onUndo = { undo = it }, onOpenTrash = {}))
        }
    }

    /** The batch works on real threads and hands over on the main one, which only runs here when asked. */
    private fun eventually(condition: () -> Boolean) = compose.waitUntil(10_000) {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        condition()
    }

    private fun answer(code: Int) = compose.runOnIdle {
        assertTrue(registry.activityResultRegistry.dispatchResult(launches.last(), code, null))
    }

    @Test fun aRecreatedActivityNeitherAsksAgainNorLosesTheRound() {
        val rounds = ArrayList<BatchRound>()
        operations.stores = library(rounds)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Content() }
        compose.runOnIdle { operations.start(BatchRoundAction.TRASH, selection!!,
            GalleryMediaGrant(true, true, false)) }
        eventually { launches.size == 1 }
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals("the open confirmation is not opened twice", 1, launches.size)

        trashed += rounds[0].identities
        answer(android.app.Activity.RESULT_OK)
        eventually { launches.size == 2 }
        answer(android.app.Activity.RESULT_CANCELED)
        eventually { results.current != null && !operations.running }
        assertEquals("Stopped. 2,000 moved, 500 left unchanged.", results.current!!.text)
        assertEquals("only the verified rest stays selected",
            photos.drop(2_000).map { it.uri }.toSet(), selection!!.uris)
        compose.runOnIdle { results.current!!.action!!.onClick() }
        assertEquals("Undo names exactly the confirmed items", photos.take(2_000).map { it.uri }, undo)
    }

    @Test fun aResultFromBeforeARestartChangesNoNewSelection() {
        val rounds = ArrayList<BatchRound>()
        operations.stores = library(rounds)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Content() }
        compose.runOnIdle { operations.start(BatchRoundAction.TRASH, selection!!,
            GalleryMediaGrant(true, true, false)) }
        eventually { launches.size == 1 }
        // A new process: saved state comes back, the running batch does not.
        compose.runOnIdle {
            operations = BatchOperations(app)
            selection = GalleryBatchSelection.of(photos, 1L, setOf(photos[9].uri))
        }
        restoration.emulateSavedInstanceStateRestore()
        answer(android.app.Activity.RESULT_OK)
        compose.waitForIdle()
        assertEquals("Atlas restarted before this finished. Check your photos, " +
            "then select the ones that are left.", results.current?.text)
        assertEquals(setOf(photos[9].uri), selection!!.uris)
        assertFalse(operations.running)
        assertEquals("nothing is asked again by itself", 1, launches.size)
    }

    @Test fun aSecondTapAndALeftSelectionAreSafe() {
        val rounds = ArrayList<BatchRound>()
        operations.stores = library(rounds)
        compose.setContent { Content() }
        val grant = GalleryMediaGrant(true, true, false)
        compose.runOnIdle {
            operations.start(BatchRoundAction.TRASH, selection!!, grant)
            operations.start(BatchRoundAction.FAVOURITE, selection!!, grant)
        }
        eventually { launches.size == 1 }
        // Back leaves selection mode while Android asks; the batch goes on to its truthful end.
        compose.runOnIdle { selection = null }
        answer(android.app.Activity.RESULT_CANCELED)
        eventually { !operations.running }
        assertEquals("Trash canceled · your photos are unchanged", results.current!!.text)
        assertNull("a selection the user left does not come back", selection)
        assertEquals(1, rounds.size)
    }
}

/** The panel, the result and the Share limit as the phone draws them (docs/design/limit1-preflight). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class BatchPanelJvmTest {
    @get:Rule val compose = createComposeRule()

    private fun counts(confirmed: Int, unknown: Int = 0) =
        BatchCounts(confirmed, 0, 0, 0, unknown, 5_400 - confirmed - unknown)
    private fun progress(confirmed: Int, round: Int, phase: BatchPhase) = BatchProgress(1L,
        BatchRoundAction.TRASH, null, null, counts(confirmed), round, 3, phase, null)
    private val unreadable = BatchOutcome(1L, BatchRoundAction.TRASH, null, null, counts(2_000, 2_000),
        emptyList(), List(3_400) { "u$it" }, verified = false,
        stop = BatchStop("Reading the result back failed: java.lang.IllegalStateException: " +
            "MediaStore returned no cursor for 500 selected items", byUser = false),
        failure = null, reasons = emptyMap())

    @Composable private fun Pill(count: Int, enabled: Boolean) {
        SamsungSelectionBottomBar(count = count, enabled = enabled, allFavourite = false,
            onShare = {}, onTrash = {}, onFavourite = {},
            moreActions = listOf(SelectionMoreAction("Copy to folder", "atlas-selection-copy-to-album") {}),
            shareLimit = batchShareLimitText(if (count > MAX_BATCH_SHARE_ITEMS) BatchShareLimit.COUNT
                else BatchShareLimit.NONE))
    }

    @Composable private fun Screen(count: Int, enabled: Boolean = false, message: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
            message()
            Pill(count, enabled)
        }
    }

    @Composable private fun LargeFont(content: @Composable () -> Unit) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, 2f), content = content)
    }

    @Test fun everyStateIsRenderedInLightDarkAndLargeText() {
        jvmScreenshot("limit1-progress") { Screen(5_400) {
            BatchOperationPanel(progress(2_000, 2, BatchPhase.CONSENT), null, {}, {}, {}) } }
        jvmScreenshot("limit1-provider-failure") { Screen(3_400) {
            BatchOperationPanel(progress(2_000, 2, BatchPhase.VERIFYING), unreadable, {}, {}, {}) } }
        jvmScreenshot("limit1-share-limit") { Screen(501, enabled = true) {} }
        jvmScreenshot("limit1-progress-font200") { LargeFont { Screen(5_400) {
            BatchOperationPanel(progress(2_000, 2, BatchPhase.CONSENT), null, {}, {}, {}) } } }
        jvmScreenshot("limit1-provider-failure-font200") { LargeFont { Screen(3_400) {
            BatchOperationPanel(progress(2_000, 2, BatchPhase.VERIFYING), unreadable, {}, {}, {}) } } }
        jvmScreenshot("limit1-stopped") { Screen(3_400, enabled = true) {
            SelectionResultSnackbarHost(SelectionResultMessages().apply {
                show("Stopped. 2,000 moved, 3,400 left unchanged.",
                    action = SelectionResultAction("Undo", "atlas-trash-undo") {})
            }) } }
    }

    @Test fun onlyShareIsOffOverItsLimitAndItSaysWhyBeforeATap() {
        var count by mutableStateOf(500)
        compose.setContent { AtlasGalleryTheme(dark = false) { Pill(count, enabled = true) } }
        compose.onNodeWithTag("atlas-selection-share").assertIsEnabled()
        compose.onNodeWithTag("atlas-selection-share-limit").assertDoesNotExist()
        compose.runOnIdle { count = 501 }
        compose.onNodeWithTag("atlas-selection-share-limit").assertTextEquals("Share up to 500 items at a time.")
        compose.onNodeWithTag("atlas-selection-share").assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                "Share up to 500 items at a time."))
        for (tag in listOf("atlas-selection-trash", "atlas-selection-transfer", "atlas-selection-more"))
            compose.onNodeWithTag(tag).assertIsEnabled()
    }

    @Test fun cancelIsReachableOnceAndAnUnreadableResultOffersNoChange() {
        var now by mutableStateOf(progress(2_000, 2, BatchPhase.CONSENT))
        var unchecked by mutableStateOf<BatchOutcome?>(null)
        val taps = ArrayList<String>()
        compose.setContent { AtlasGalleryTheme(dark = false) {
            BatchOperationPanel(now, unchecked, { taps += "cancel" }, { taps += "check" }, { taps += "close" }) } }
        compose.onNodeWithTag("atlas-batch-count").assertTextEquals("2,000 of 5,400 moved to Trash")
        compose.onNodeWithTag("atlas-batch-detail").assertTextEquals("Round 2 of 3 pending")
        compose.onNodeWithTag("atlas-batch-cancel").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { now = now.copy(stop = BatchStop("The user tapped Cancel remaining", true)) }
        compose.onNodeWithTag("atlas-batch-detail").assertTextEquals("Stopping")
        compose.onNodeWithTag("atlas-batch-cancel").assertIsNotEnabled()
        compose.runOnIdle { unchecked = unreadable }
        compose.onNodeWithTag("atlas-batch-cancel").assertDoesNotExist()
        compose.onNodeWithTag("atlas-batch-check").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("atlas-batch-close").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("cancel", "check", "close"), taps)
        // A reason longer than the screen is kept whole and never pushes the buttons away.
        val long = "MediaStore said: " + "row refused; ".repeat(400) + "end"
        compose.runOnIdle { unchecked = unreadable.copy(stop = BatchStop(long, byUser = false)) }
        compose.onNodeWithText(long, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("atlas-batch-check").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("atlas-batch-close").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }
}
