package nl.atlas.gallery

import android.accessibilityservice.AccessibilityService
import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #19, Samsung parity spec §2: the real Photos action opens a bottom choice
 * sheet. These two emulator journeys use invented media, both phone themes
 * and S24+ screenshots. No production/personal MediaStore content is needed.
 */
@RunWith(AndroidJUnit4::class)
class PhotosSortLightJourneyTest : PhotosSortSheetJourneyTest(dark = false)

@RunWith(AndroidJUnit4::class)
class PhotosSortDarkJourneyTest : PhotosSortSheetJourneyTest(dark = true)

abstract class PhotosSortSheetJourneyTest(private val dark: Boolean) {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val fixtures = SyntheticHeaderFixtures(
        sizes = listOf(120 to 90, 260 to 200, 80 to 60, 300 to 240, 180 to 140, 400 to 320),
        // Only two names share the subset token; keep the reviewed-person names unchanged.
        nameOf = { step, _ ->
            val suffix = if (step == 1 || step == 5) "_SORTSUBSET" else ""
            "IMG_HEADER_FIXTURE_${step}${suffix}.png"
        }
    )
    private val insightsWitnesses = InsightsSortWitnessRule()
    private val mode = if (dark) "dark" else "light"

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(PhotosSortNightModeRule(dark)).around(fixtures).around(insightsWitnesses).around(ReviewedSortFixtureRule())
        // Every scope starts unsaved (folder defaults to size descending) before the Activity composes.
        .around(ScopedSortPrefsRule(ScopedSortPrefsRule.ALL_SCOPES)).around(compose)

    @Test fun everySortChoiceIsAccessibleSelectedAndClosesToPhotos() {
        compose.waitForNode(hasTestTag("atlas-photos-sort"))
        compose.waitForNode(hasText("photos & videos", substring = true))
        // A previous journey can leave Pictures persisted in any sort mode.
        // Set the desired mode explicitly and verify what the sheet renders.
        for (choice in MediaSortKey.entries) {
            open()
            compose.tap(hasTestTag(choice.tag()))
            closed()
            compose.waitForNode(hasText("photos & videos", substring = true))
            compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()

            open()
            compose.onNodeWithTag(choice.tag()).assertIsSelected()
            MediaSortKey.entries.forEach { entry ->
                compose.onNodeWithTag(entry.tag()).assertExists()
            }
            // Each of the five new choices has a rendered
            // light/dark sheet with its active radio indicator.
            compose.waitForIdle()
            saveUiEvidence("sort-12-${choice.name.lowercase()}-$mode.png")
            back()
            closed()
        }

        open()
        compose.onNodeWithTag(MediaSortKey.RANDOM.tag()).assertIsSelected()
        compose.onNodeWithTag("atlas-photos-reshuffle").assertExists()
        compose.tap(hasTestTag("atlas-photos-reshuffle"))
        closed()
        compose.onNodeWithTag("atlas-nav-photos").assertIsSelected()

        // Android Back dismisses without applying another order.
        open()
        compose.onNodeWithTag(MediaSortKey.RANDOM.tag()).assertIsSelected()
        back()
        closed()
        open()
        compose.onNodeWithTag(MediaSortKey.RANDOM.tag()).assertIsSelected()
        back()
        closed()
    }

    @Test fun albumSortIsIndependentOfPicturesAndPersistsOnReopen() {
        val prefs = compose.activity.getSharedPreferences("atlas_media_sort", android.content.Context.MODE_PRIVATE)
        val oldAlbumKey = prefs.getString("album.key", null)
        val oldAlbumDirection = prefs.getString("album.direction", null)
        val picturesKey = prefs.getString("pictures.key", null)
        val picturesDirection = prefs.getString("pictures.direction", null)
        try {
            compose.tap(hasTestTag("atlas-nav-albums"))
            val card = hasTestTag("atlas-album-card") and
                hasText("ATLAS-Header-Fixture", substring = true)
            compose.tap(card)
            compose.waitForNode(hasTestTag("atlas-header-title") and hasText("ATLAS-Header-Fixture", substring = true))
            compose.waitForNode(hasTestTag("atlas-album-sort"))
            compose.tap(hasTestTag("atlas-album-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-file_name"))
            compose.tap(hasTestTag("atlas-media-sort-file_name"))
            closed()
            compose.tap(hasTestTag("atlas-album-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-direction-ascending"))
            compose.tap(hasTestTag("atlas-media-sort-direction-ascending"))
            closed()
            compose.awaitThat("album preference only") {
                prefs.getString("album.key", null) == "FILE_NAME" &&
                    prefs.getString("album.direction", null) == "ASCENDING"
            }
            org.junit.Assert.assertEquals(picturesKey, prefs.getString("pictures.key", null))
            org.junit.Assert.assertEquals(picturesDirection, prefs.getString("pictures.direction", null))
            compose.tap(hasTestTag("atlas-album-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-direction-ascending"))
            compose.onNodeWithTag("atlas-media-sort-file_name").assertIsSelected()
            compose.onNodeWithTag("atlas-media-sort-direction-ascending").assertIsSelected()
            compose.awaitScreenStill("sort1-177-album-name-$mode")
            saveUiEvidence("sort1-177-album-name-$mode.png")
            back()
            closed()
            back()
            compose.tap(card)
            compose.waitForNode(hasTestTag("atlas-header-title") and hasText("ATLAS-Header-Fixture", substring = true))
            compose.tap(hasTestTag("atlas-album-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-file_name"))
            compose.onNodeWithTag("atlas-media-sort-file_name").assertIsSelected()
            back()
            closed()
        } finally {
            prefs.edit().putString("album.key", oldAlbumKey)
                .putString("album.direction", oldAlbumDirection).apply()
        }
    }

    @Test fun folderSortSheetFromInsights() {
        val prefs = compose.activity.getSharedPreferences("atlas_media_sort", android.content.Context.MODE_PRIVATE)
        val old = prefs.all.filterKeys { it.startsWith("folder.") }
        val untouched = prefs.all.filterKeys { it.startsWith("pictures.") || it.startsWith("album.") }
        try {
            val reset = prefs.edit()
            old.keys.forEach { reset.remove(it) }
            check(reset.commit())
            compose.activityRule.scenario.recreate()
            compose.awaitWindowSettled()
            compose.tap(hasTestTag("atlas-header-more"))
            compose.waitForNode(hasTestTag("atlas-library-status"))
            compose.tap(hasTestTag("atlas-library-status"))
            compose.waitForNode(hasTestTag("atlas-settings-library-insights"))
            compose.tap(hasTestTag("atlas-settings-library-insights"))
            compose.waitForNode(hasTestTag("atlas-insights-list"))
            val folder = hasTestTag("atlas-insights-row") and
                androidx.compose.ui.test.hasContentDescription("ATLAS-Header-Fixture", substring = true)
            if (!compose.exists(folder)) {
                compose.tap(hasTestTag("atlas-insights-all-folders"))
                compose.onNodeWithTag("atlas-insights-list").performScrollToNode(folder)
            }
            compose.onNode(folder and androidx.compose.ui.test.hasContentDescription("opens largest files first", substring = true)).assertExists()
            compose.tap(folder)
            compose.waitForNode(hasTestTag("atlas-folder-sort"))
            val items = fixtureOrder()
            assertFixtureOrder(items.sortedWith(compareByDescending<Triple<Long, String, Long>> { it.third }.thenBy { it.first }).map { it.first })
            compose.tap(hasTestTag("atlas-folder-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-size"))
            compose.onNodeWithTag("atlas-media-sort-size").assertIsSelected()
            compose.onNodeWithTag("atlas-media-sort-direction-descending").assertIsSelected()
            compose.waitForNode(hasTestTag("atlas-media-sort-file_name"))
            compose.tap(hasTestTag("atlas-media-sort-file_name"))
            closed()
            compose.tap(hasTestTag("atlas-folder-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-direction-ascending"))
            compose.tap(hasTestTag("atlas-media-sort-direction-ascending"))
            closed()
            assertFixtureOrder(items.sortedBy { it.second }.map { it.first })
            compose.tap(hasTestTag("atlas-folder-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-file_name"))
            compose.onNodeWithTag("atlas-media-sort-file_name").assertIsSelected()
            compose.awaitScreenStill("sort1-177-folder-name-$mode")
            saveUiEvidence("sort1-177-folder-name-$mode.png")
            back()
            closed()
            back()
            compose.waitForNode(hasTestTag("atlas-insights-list"))
            compose.onNodeWithTag("atlas-insights-list").performScrollToNode(folder)
            compose.onNode(folder and androidx.compose.ui.test.hasContentDescription("opens with saved sort", substring = true)).assertExists()
            compose.tap(folder)
            compose.waitForNode(hasTestTag("atlas-folder-sort"))
            assertFixtureOrder(items.sortedBy { it.second }.map { it.first })
            compose.tap(hasTestTag("atlas-folder-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-file_name"))
            compose.onNodeWithTag("atlas-media-sort-file_name").assertIsSelected()
            back()
            closed()
            // The saved folder choice survives recreation of the Activity (set BEFORE this recreate).
            compose.activityRule.scenario.recreate()
            compose.awaitWindowSettled()
            compose.waitForNode(hasTestTag("atlas-folder-sort"))
            assertFixtureOrder(items.sortedBy { it.second }.map { it.first })
            // Search a genuine subset in the saved file-name order. Viewer Back closes
            // the anchored search on main; the full sorted folder must be restored.
            val nameOrder = items.sortedBy { it.second }.map { it.first }
            val subset = items.filter { "SORTSUBSET" in it.second }
            val subsetOrder = subset.sortedBy { it.second }.map { it.first }
            check(subset.size == 2 && subset.size < items.size)
            check(subsetOrder != subset.sortedByDescending { it.third }.map { it.first }) {
                "Subset must distinguish file name ascending from size descending"
            }
            fun openFolderSearch() {
                compose.tap(hasTestTag("atlas-search-expand"))
                compose.waitForNode(hasTestTag("atlas-scoped-search-field"))
            }
            fun assertFolderAfterViewer() {
                compose.waitForNode(hasTestTag("atlas-folder-sort"))
                compose.awaitThat("viewer Back closes scoped search") {
                    !compose.exists(hasTestTag("atlas-scoped-search-field"))
                }
                compose.waitForNode(androidx.compose.ui.test.hasContentDescription("Sort: File name"))
                org.junit.Assert.assertEquals("FILE_NAME", prefs.getString("folder.key", null))
                org.junit.Assert.assertEquals("ASCENDING", prefs.getString("folder.direction", null))
                assertFixtureOrder(nameOrder)
            }
            openFolderSearch()
            compose.typeText(hasTestTag("atlas-scoped-search-field"), "SORTSUBSET")
            assertFixtureOrder(subsetOrder)
            compose.tap(tile(subsetOrder.first()))
            compose.waitForNode(hasTestTag("atlas-photo-counter") and hasText("1 of ${subsetOrder.size}"))
            back()
            assertFolderAfterViewer()
            openFolderSearch()
            compose.onNodeWithTag("atlas-scoped-search-field").performTextClearance()
            val single = items.first { it.first !in subsetOrder }
            compose.typeText(hasTestTag("atlas-scoped-search-field"), single.second)
            assertFixtureOrder(listOf(single.first))
            compose.tap(tile(single.first))
            compose.waitForNode(hasTestTag("atlas-photo-counter") and hasText("1 of 1"))
            back()
            assertFolderAfterViewer()
            openFolderSearch()
            compose.onNodeWithTag("atlas-scoped-search-field").performTextClearance()
            compose.typeText(hasTestTag("atlas-scoped-search-field"), "no-such-sort-fixture")
            compose.waitForNode(hasTestTag("atlas-feature-grid-empty") or hasText("No results", substring = true))
            compose.awaitScreenStill("sort1-177-folder-empty-$mode")
            saveUiEvidence("sort1-177-folder-empty-$mode.png")
            compose.tap(androidx.compose.ui.test.hasContentDescription("Close search"))
            back()
            compose.waitForNode(hasTestTag("atlas-insights-list"))
            val type = hasTestTag("atlas-insights-row") and
                androidx.compose.ui.test.hasContentDescription("opens largest files first", substring = true) and
                androidx.compose.ui.test.hasContentDescription("Photos,", substring = true)
            // The extra fixtures live outside the folder and reviewed-person scopes.
            val witnessPhotos = fixtureOrder(INSIGHTS_SORT_WITNESS_FOLDER, 3)
            val yearPhotos = witnessPhotos.filter { it.second.startsWith("IMG_2019") }
            val otherYear = witnessPhotos.single { it.second.startsWith("IMG_2020") }
            check(yearPhotos.size == 2)
            val videoId = requireNotNull(insightsWitnesses.videoId)
            val videos = hasTestTag("atlas-insights-row") and
                androidx.compose.ui.test.hasContentDescription("Videos,", substring = true)
            // Establish that the deliberately excluded video really reached the catalog.
            compose.onNodeWithTag("atlas-insights-list").performScrollToNode(videos)
            compose.tap(videos)
            compose.waitForNode(hasTestTag("atlas-insights-sort"))
            compose.awaitThat("synthetic video catalogued in Videos") { videoId in visibleTileIds() }
            back()
            compose.waitForNode(hasTestTag("atlas-insights-list"))
            val photoCount = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
                .query(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(android.provider.MediaStore.MediaColumns._ID), null, null, null)
                ?.use { it.count } ?: error("Cannot count catalogued photos")
            val allFixturePhotos = items + witnessPhotos
            check(photoCount >= allFixturePhotos.size)
            verifyVisitLocalInsightsRoute(type, allFixturePhotos, photoCount, setOf(videoId))
            val yearRow = hasTestTag("atlas-insights-row") and
                androidx.compose.ui.test.hasContentDescription("opens largest files first", substring = true) and
                SemanticsMatcher("row starting with 2019,") { node ->
                    node.config.getOrNull(SemanticsProperties.ContentDescription)
                        ?.any { it.startsWith("2019, ") } == true
                }
            // Fixed June dates + filename hints avoid the scanner/year-boundary ambiguity.
            verifyVisitLocalInsightsRoute(yearRow, yearPhotos, 2,
                setOf(otherYear.first, videoId) + items.map { it.first })
            org.junit.Assert.assertEquals("FILE_NAME", prefs.getString("folder.key", null))
            org.junit.Assert.assertEquals(untouched, prefs.all.filterKeys { it.startsWith("pictures.") || it.startsWith("album.") })
            org.junit.Assert.assertTrue(prefs.all.keys.none { it.startsWith("insights.") })
        } finally {
            val editor = prefs.edit()
            prefs.all.keys.filter { it.startsWith("folder.") }.forEach { editor.remove(it) }
            old.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Long -> editor.putLong(key, value)
                }
            }
            check(editor.commit())
        }
    }

    @Test fun reviewedPersonSortKeepsScopedOrderAndQuery() {
        val prefs = compose.activity.getSharedPreferences("atlas_media_sort", android.content.Context.MODE_PRIVATE)
        val old = prefs.all.filterKeys { it.startsWith("reviewed-person.") }
        val untouched = prefs.all.filterKeys { it.startsWith("pictures.") || it.startsWith("person.") }
        try {
            compose.tap(hasTestTag("atlas-nav-search"))
            compose.waitForNode(hasTestTag("atlas-search-field"))
            compose.typeText(hasTestTag("atlas-search-field"), REVIEWED_SORT_NAME)
            compose.tap(hasTestTag("atlas-search-person-$REVIEWED_SORT_ID"))
            compose.waitForNode(hasTestTag("atlas-reviewed-person-sort"))
            val items = fixtureOrder().filter { it.second in REVIEWED_SORT_FILES }
            check(items.size == REVIEWED_SORT_FILES.size)
            compose.tap(hasTestTag("atlas-reviewed-person-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-file_name"))
            compose.tap(hasTestTag("atlas-media-sort-file_name"))
            closed()
            compose.tap(hasTestTag("atlas-reviewed-person-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-direction-ascending"))
            compose.tap(hasTestTag("atlas-media-sort-direction-ascending"))
            closed()
            val expected = items.sortedBy { it.second }.map { it.first }
            assertFixtureOrder(expected)
            compose.tap(hasTestTag("atlas-reviewed-person-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-file_name"))
            compose.onNodeWithTag("atlas-media-sort-file_name").assertIsSelected()
            compose.awaitScreenStill("sort1-177-reviewed-person-name-$mode")
            saveUiEvidence("sort1-177-reviewed-person-name-$mode.png")
            back()
            closed()
            compose.tap(hasTestTag("atlas-search-expand"))
            compose.waitForNode(hasTestTag("atlas-scoped-search-field"))
            compose.typeText(hasTestTag("atlas-scoped-search-field"), REVIEWED_SORT_FILES.first())
            compose.waitForNode(hasTestTag("atlas-person-album-count") and hasText("1 linked", substring = true))
            val only = items.single { it.second == REVIEWED_SORT_FILES.first() }.first
            compose.tap(hasTestTag("atlas-grid-media-$only-photo"))
            compose.waitForNode(hasTestTag("atlas-photo-counter") and hasText("1 of 1"))
            back()
            compose.waitForNode(hasTestTag("atlas-person-album-count") and hasText("1 linked", substring = true))
            org.junit.Assert.assertEquals(untouched, prefs.all.filterKeys { it.startsWith("pictures.") || it.startsWith("person.") })
        } finally {
            val editor = prefs.edit()
            prefs.all.keys.filter { it.startsWith("reviewed-person.") }.forEach { editor.remove(it) }
            old.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Long -> editor.putLong(key, value)
                }
            }
            check(editor.commit())
        }
    }

    /**
     * A type or year row: opens size descending every visit, an explicit re-sort lasts for that
     * visit including Activity recreation, and exit then re-entry starts size descending again.
     * Check the independent total, all expected witnesses in order, and excluded witnesses
     * on every visit/order. When the scope is all fixtures, require exact tile membership.
     */
    private fun verifyVisitLocalInsightsRoute(
        row: SemanticsMatcher, scope: List<Triple<Long, String, Long>>,
        total: Int, excluded: Set<Long>
    ) {
        val largestFirst = scope.sortedWith(compareByDescending<Triple<Long, String, Long>> { it.third }
            .thenBy { it.first }).map { it.first }
        val byName = scope.sortedBy { it.second }.map { it.first }
        check(scope.size >= 2 && largestFirst != byName) { "Fixture must distinguish size and name order" }
        check(excluded.isNotEmpty() && scope.none { it.first in excluded })
        fun assertOrder(expected: List<Long>) {
            val count = java.text.NumberFormat.getIntegerInstance().format(total)
            compose.awaitThat("scoped count $total, ordered witnesses and excluded witnesses absent", timeoutMs = 60_000L) {
                val visible = visibleTileIds()
                compose.exists(hasText("$count photos & videos")) &&
                    visible.none { it in excluded } &&
                    (if (total == expected.size) visible == expected else visible.filter { it in expected } == expected)
            }
        }
        fun enter() {
            compose.waitForNode(hasTestTag("atlas-insights-list"))
            compose.onNodeWithTag("atlas-insights-list").performScrollToNode(row)
            compose.tap(row)
            compose.waitForNode(hasTestTag("atlas-insights-sort"))
        }
        fun openSheet() {
            compose.tap(hasTestTag("atlas-insights-sort"))
            compose.waitForNode(hasTestTag("atlas-media-sort-size"))
        }
        enter()
        assertOrder(largestFirst)
        openSheet()
        compose.onNodeWithTag("atlas-media-sort-size").assertIsSelected()
        compose.onNodeWithTag("atlas-media-sort-direction-descending").assertIsSelected()
        compose.tap(hasTestTag("atlas-media-sort-file_name"))
        closed()
        openSheet()
        compose.tap(hasTestTag("atlas-media-sort-direction-ascending"))
        closed()
        assertOrder(byName)
        compose.activityRule.scenario.recreate()
        compose.awaitWindowSettled()
        compose.waitForNode(hasTestTag("atlas-insights-sort"))
        assertOrder(byName)
        openSheet()
        compose.onNodeWithTag("atlas-media-sort-file_name").assertIsSelected()
        compose.onNodeWithTag("atlas-media-sort-direction-ascending").assertIsSelected()
        back()
        closed()
        back()
        enter()
        assertOrder(largestFirst)
        openSheet()
        compose.onNodeWithTag("atlas-media-sort-size").assertIsSelected()
        compose.onNodeWithTag("atlas-media-sort-direction-descending").assertIsSelected()
        back()
        closed()
        back()
    }

    private fun tile(id: Long) = hasTestTag("atlas-timeline-media-$id") or hasTestTag("atlas-grid-media-$id-photo")

    private fun fixtureOrder(
        folder: String = "Pictures/ATLAS-Header-Fixture/", expectedCount: Int = 6
    ): List<Triple<Long, String, Long>> {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val rows = mutableListOf<Triple<Long, String, Long>>()
        resolver.query(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(android.provider.MediaStore.MediaColumns._ID,
                android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                android.provider.MediaStore.MediaColumns.SIZE),
            "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf(folder), null)?.use { cursor ->
            while (cursor.moveToNext()) rows += Triple(cursor.getLong(0), cursor.getString(1), cursor.getLong(2))
        }
        check(rows.size == expectedCount && rows.map { it.third }.distinct().size > 1)
        return rows
    }

    /** Every media tile on screen, in reading order: nothing outside [expected] may be present. */
    private fun visibleTileIds(): List<Long> =
        compose.onAllNodes(SemanticsMatcher("media tiles") { node ->
            fixtureId(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) != null
        }, useUnmergedTree = true).fetchSemanticsNodes()
            .sortedWith(compareBy({ it.boundsInRoot.top.toInt() / 8 }, { it.boundsInRoot.left }))
            .mapNotNull { fixtureId(it.config[SemanticsProperties.TestTag]) }
            .distinct()

    /** Complete scope: exactly these tiles, in exactly this order. A leaked tile fails. */
    private fun assertFixtureOrder(expected: List<Long>) {
        compose.awaitThat("exactly the scoped tiles $expected in order", timeoutMs = 60_000L) {
            visibleTileIds() == expected
        }
    }

    private fun fixtureId(tag: String): Long? = when {
        tag.startsWith("atlas-timeline-media-") -> tag.removePrefix("atlas-timeline-media-").toLongOrNull()
        tag.startsWith("atlas-grid-media-") -> tag.removePrefix("atlas-grid-media-").substringBefore('-').toLongOrNull()
        else -> null
    }

    /**
     * Opens the sheet and returns once its first and last choice exist (rule 5):
     * the sheet is a separate window that attaches a moment after the tap.
     */
    private fun open() {
        compose.tap(hasTestTag("atlas-photos-sort"))
        compose.awaitThat("the sort sheet open with all choices") {
            compose.exists(hasTestTag(MediaSortKey.entries.first().tag())) &&
                compose.exists(hasTestTag(MediaSortKey.entries.last().tag()))
        }
    }

    private fun closed() {
        compose.waitUntil(10_000L) {
            compose.onAllNodes(hasTestTag("atlas-photos-sort-sheet"))
                .fetchSemanticsNodes().isEmpty()
        }
    }

    private fun back() {
        // #82: on CI a launcher ANR dialog ("Application Not Responding:
        // com.android.launcher3") took window focus just before the final Back,
        // consumed it, and the sheet correctly stayed open (PR #115 shard 0,
        // ATLAS_SORT_BACK log). Only press Back once ATLAS holds focus; the
        // gesture and the sheet assertion are unchanged.
        awaitAppFocus()
        val before = describeFocus()
        android.util.Log.i("ATLAS_SORT_BACK", "before Android Back: $before")
        val accepted = try {
            InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(
                AccessibilityService.GLOBAL_ACTION_BACK)
        } finally {
            android.util.Log.i("ATLAS_SORT_BACK", "after Android Back: ${describeFocus()}")
        }
        assertTrue("Android Back action accepted (before: $before)", accepted)
        // The API35 emulator's Launcher3 sometimes raises an ANR between
        // awaitAppFocus() and the global Back action. That system dialog can
        // consume Back, leaving this app's sheet open. Only retry when the
        // launcher ANR was actually focused AND the sheet remains present;
        // an app-owned sheet that fails to close must still fail this test.
        compose.waitForIdle()
        val after = describeFocus()
        if (after.contains("Application Not Responding: com.android.launcher3") &&
            compose.onAllNodes(hasTestTag("atlas-photos-sort-sheet"))
                .fetchSemanticsNodes().isNotEmpty()) {
            clearSystemAnrDialogs(attempts = 1)
            awaitAppFocus()
            val retriedFrom = describeFocus()
            assertTrue("ATLAS must regain focus after Launcher3 ANR: $retriedFrom",
                APP_FOCUS.containsMatchIn(retriedFrom))
            assertTrue("Android Back retry after Launcher3 ANR accepted",
                InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(
                    AccessibilityService.GLOBAL_ACTION_BACK))
        }
    }

    /**
     * Waits up to 10 s for an ATLAS window to hold focus, pressing Wait on a
     * launcher ANR dialog meanwhile. As before, a timeout is not a failure
     * here: the Back assertions that follow decide.
     */
    private fun awaitAppFocus() {
        try {
            compose.awaitThat("an ATLAS window to hold focus", timeoutMs = 10_000L) {
                APP_FOCUS.containsMatchIn(describeFocus()) ||
                    clearSystemAnrDialogs(attempts = 1).let { false }
            }
        } catch (timeout: AssertionError) {
            android.util.Log.w("ATLAS_SORT_BACK", "no ATLAS focus after 10 s: ${timeout.message}")
        }
    }

    private fun MediaSortKey.tag() = "atlas-media-sort-${name.lowercase()}"
}

private const val REVIEWED_SORT_ID = 887177L
private const val REVIEWED_SORT_NAME = "Synthetic Sort Person"
private val REVIEWED_SORT_FILES = listOf("IMG_HEADER_FIXTURE_2.png", "IMG_HEADER_FIXTURE_4.png", "IMG_HEADER_FIXTURE_6.png")

/** Add only synthetic reviewed rows before the Activity reads its roster; remove only those rows. */
private class ReviewedSortFixtureRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            if (description.methodName != "reviewedPersonSortKeepsScopedOrderAndQuery") {
                base.evaluate()
                return
            }
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            PeopleRepository(context).use { people ->
                check(people.people().none { it.id == REVIEWED_SORT_ID })
                val db = people.writableDatabase
                val inserted = mutableListOf<Long>()
                try {
                    REVIEWED_SORT_FILES.forEachIndexed { index, name ->
                        val faceId = REVIEWED_SORT_ID * 10 + index
                        db.insertOrThrow("assignments", null, android.content.ContentValues().apply {
                            put("face_id", faceId)
                            put("person_id", REVIEWED_SORT_ID)
                            put("person_name", REVIEWED_SORT_NAME)
                            put("image_path", "/storage/emulated/0/Pictures/ATLAS-Header-Fixture/$name")
                        })
                        inserted += faceId
                    }
                    base.evaluate()
                } finally {
                    inserted.forEach {
                        db.delete("assignments", "face_id = ? AND person_id = ?", arrayOf(it.toString(), REVIEWED_SORT_ID.toString()))
                    }
                }
            }
        }
    }
}

/** Real system 200% font, shared scoped sheet, with restoration by the test kit. */
@RunWith(AndroidJUnit4::class)
class ScopedSortLargeFontJourneyTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val fixtures = SyntheticHeaderFixtures()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark = false, fontScale = 2f)).around(fixtures).around(compose)

    @Test fun directionAndShuffleRemainReachableAt200Percent() {
        val prefs = compose.activity.getSharedPreferences("atlas_media_sort", android.content.Context.MODE_PRIVATE)
        val old = prefs.all.filterKeys { it.startsWith("album.") }
        try {
            compose.awaitWindowSettled()
            assertTrue(compose.activity.resources.configuration.fontScale >= 1.99f)
            compose.tap(hasTestTag("atlas-nav-albums"))
            compose.tap(hasTestTag("atlas-album-card") and hasText("ATLAS-Header-Fixture", substring = true))
            compose.waitForNode(hasTestTag("atlas-header-title") and hasText("ATLAS-Header-Fixture", substring = true))
            val opener = hasTestTag("atlas-album-sort")
            fun open() {
                compose.tap(opener)
                compose.waitForNode(hasTestTag("atlas-media-sort-size"))
            }
            fun close() = compose.awaitThat("sheet closes") { !compose.exists(hasTestTag("atlas-photos-sort-sheet")) }
            open()
            compose.tap(hasTestTag("atlas-media-sort-size"))
            close()
            for (direction in listOf("ascending", "descending")) {
                open()
                val tag = "atlas-media-sort-direction-$direction"
                compose.waitForNode(hasTestTag(tag))
                compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
                compose.awaitScreenStill("sort1-177-font200-$direction")
                saveUiEvidence("sort1-177-font200-$direction.png")
                compose.tap(hasTestTag(tag))
                close()
            }
            open()
            compose.tap(hasTestTag("atlas-media-sort-random"))
            close()
            open()
            compose.waitForNode(hasTestTag("atlas-photos-reshuffle"))
            compose.onNodeWithTag("atlas-photos-reshuffle").performScrollTo().assertIsDisplayed()
            compose.awaitScreenStill("sort1-177-font200-shuffle")
            saveUiEvidence("sort1-177-font200-shuffle.png")
            val before = prefs.getLong("album.seed", 12345L)
            compose.tap(hasTestTag("atlas-photos-reshuffle"))
            close()
            compose.awaitThat("album seed advances") { prefs.getLong("album.seed", 12345L) == before + 1 }
        } finally {
            val editor = prefs.edit()
            prefs.all.keys.filter { it.startsWith("album.") }.forEach { editor.remove(it) }
            old.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Long -> editor.putLong(key, value)
                }
            }
            check(editor.commit())
        }
    }
}

/** Changes the emulator theme before launching MainActivity and restores it. */
private class PhotosSortNightModeRule(private val dark: Boolean) : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val before = shell("cmd uimode night").substringAfter(":").trim()
                shell("cmd uimode night " + if (dark) "yes" else "no")
                try {
                    base.evaluate()
                } finally {
                    if (before in setOf("yes", "no", "auto")) shell("cmd uimode night $before")
                }
            }
        }

    private fun shell(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd)
            .use { it.readBytes().decodeToString() }
    }
}

/** `dumpsys window` focus line naming an ATLAS window (see [describeFocus]). */
private val APP_FOCUS = Regex("""mCurrentFocus=Window\{\S+ u\d+ nl\.atlas\.gallery/""")
