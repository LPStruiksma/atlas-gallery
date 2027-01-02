package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import nl.atlas.gallery.SortScreensRule.Companion.photo
import nl.atlas.gallery.featurealbums.HiddenMediaScreen
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.StoryPlaybackPosition
import nl.atlas.gallery.featurestories.StoryPlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** SORT-1R (#177): the Stories overview and Hidden, on their production screens. Invented items. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class OverviewSortJvmTest {
    private val compose = createComposeRule()
    private val screen = SortScreensRule(compose)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(screen).around(compose)

    private var open by mutableStateOf(true)

    // ---------------------------------------------------------------- Stories

    private fun story(title: String, vararg photos: Int) = StoryCard("manual:$title", title, "Your collection",
        StoryKind.MANUAL, photos.map { StoryMedia(photo(it).uri, photo(it).takenAtMillis) })

    /** As planned: newest moments are days 9, 2, 5 and 1, which is no other key's order. */
    private val stories = listOf(story("Harbour", 9, 12), story("beach 10", 2, 30), story("Beach 2", 20, 5),
        story("Attic", 1, 3))

    private fun titles() = screen.tiles("a story title") { config ->
        config.getOrElseNullable(SemanticsProperties.Text) { null }?.singleOrNull()?.text
            ?.takeIf { text -> stories.any { it.title == text } }
    }

    @Test fun storiesOpenAsPlannedAndSortByDateAndName() {
        var grant by mutableStateOf<String?>("grant")
        val playback = StoryPlaybackState()
        screen.show {
            if (open) AtlasStoriesScreen(StoryDeck("grant", "revision", stories), grant, "revision",
                onBack = { open = false }, onOpenMedia = {}, playback = playback)
        }
        // #792: the first one large, then two beside each other; the fourth stands further down.
        screen.await(stories.take(3).map { it.title }, ::titles)
        screen.assertLine("Suggested")
        assertTrue("the planned order has no direction", !screen.has("atlas-photos-sort-direction"))
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        assertTrue("a card has no file size or change date",
            !screen.has("atlas-media-sort-size") && !screen.has("atlas-media-sort-date_modified"))
        compose.onNodeWithTag("atlas-media-sort-date_created").performClick()
        screen.await(listOf("Attic", "beach 10", "Beach 2", "Harbour"), ::titles)
        screen.assertLine("Date taken, newest first")
        screen.pick("file_name")
        screen.flip()
        screen.await(listOf("Attic", "Beach 2", "beach 10", "Harbour"), ::titles)
        screen.assertLine("Name, A to Z")

        // The tapped card opens, on its own first moment.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Beach 2").performClick()
        assertEquals(StoryPlaybackPosition("grant", "revision", "manual:Beach 2", 0), playback.position)
        compose.mainClock.advanceTimeBy(100L)
        compose.onNodeWithContentDescription("Moment 1 of 2").assertExists()
        playback.position = null
        compose.mainClock.autoAdvance = true
        screen.await(listOf("Attic", "Beach 2", "beach 10", "Harbour"), ::titles)

        compose.runOnIdle { open = false }
        compose.runOnIdle { open = true }
        screen.await(listOf("Attic", "Beach 2", "beach 10", "Harbour"), ::titles)
        assertEquals("FILE_NAME", screen.prefs.getString("stories.key", null))
        assertEquals("SIZE", screen.prefs.getString("pictures.key", null))

        // Access withdrawn: a sorted overview goes at once, like the planned one.
        compose.runOnIdle { grant = null }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), titles())
        assertTrue(!screen.has("atlas-photos-sort"))
    }

    // ---------------------------------------------------------------- Hidden

    private var hidden by mutableStateOf<List<MediaRecord>?>((1..5).map { photo(it) })
    private val opened = ArrayList<Pair<List<MediaRecord>, MediaRecord>>()
    private var chosen by mutableStateOf<GalleryBatchSelection?>(null)

    private fun tiles() = screen.tagged("hidden-")

    /** What the ViewModel keeps over a rotation, and the viewer that covers Hidden. */
    private val rotation = RotationRoutes()
    private var viewer by mutableStateOf(false)

    private fun showHidden(sortable: Boolean = true) = screen.show {
        val grid = rememberHiddenGrid(rotation, open)
        if (open && !viewer) HiddenMediaScreen(hidden, gridState = grid, onOpen = { opened += hidden!! to it },
            selection = ResultsSelection(hidden.orEmpty(), 1L, { chosen }, { true }, { chosen = it }),
            onClose = { open = false },
            tileRenderer = { record, m -> Box(m.testTag("hidden-${record.id}")) },
            onOpenIn = if (sortable) ({ items, record -> opened += items to record }) else null)
    }

    /** Largest first among the first [n] photos. */
    private fun bySize(n: Int) = (1..n).sortedByDescending { photo(it).sizeBytes }

    @Test fun hiddenSortsAndOpensTheViewerInThatOrder() {
        showHidden()
        screen.await((1..5).toList(), ::tiles)
        screen.assertLine("Date taken, newest first")
        compose.onNodeWithTag("hidden-3", useUnmergedTree = true).performTouchInput { down(center); up() }
        compose.waitUntil(10_000L) { opened.size == 1 }
        assertSame("the default is the host's own list", hidden, opened.last().first)

        screen.pick("size")
        screen.await(bySize(5), ::tiles)
        screen.assertLine("Size, largest first")
        compose.onNodeWithTag("hidden-3", useUnmergedTree = true).performTouchInput { down(center); up() }
        compose.waitUntil(10_000L) { opened.size == 2 }
        assertEquals(bySize(5), opened.last().first.map { it.id.toInt() })
        assertEquals(3L, opened.last().second.id)

        compose.runOnIdle { open = false }
        compose.runOnIdle { open = true }
        screen.await(bySize(5), ::tiles)
        screen.assertLine("Size, largest first")
        assertEquals("SIZE", screen.prefs.getString("hidden.key", null))
        assertEquals("only the choice is kept, no name or address of a hidden photo",
            setOf("pictures.key", "hidden.key", "hidden.direction"), screen.prefs.all.keys)
    }

    @Test fun hiddenChoosesPhotosInAnyOrderAndKeepsItWithoutThem() {
        screen.prefs.edit().putString("hidden.key", "SIZE").putString("hidden.direction", "DESCENDING").commit()
        showHidden()
        screen.await(bySize(5), ::tiles)
        compose.onNodeWithTag("hidden-2", useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        // It rests: seen, but not to be used or read out.
        compose.onNodeWithTag("atlas-photos-sort").assertDoesNotExist()
        compose.onNodeWithTag("hidden-4", useUnmergedTree = true).performTouchInput { down(center); up() }
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(setOf(photo(2).uri, photo(4).uri), chosen!!.uris)
            hidden = hidden!!.filterNot(chosen!!::contains)
            chosen = null
        }
        screen.await(bySize(5) - setOf(2, 4), ::tiles)
        screen.assertLine("Size, largest first")
        compose.runOnIdle { hidden = emptyList() }
        compose.onNodeWithTag("atlas-hidden-empty").assertIsDisplayed()
        assertTrue("nothing to sort", !screen.has("atlas-photos-sort"))
    }

    @Test fun aNewOrderStartsAtTheTopAndLateItemsLeaveTheGridInPlace() {
        hidden = (1..200).map { photo(it) }
        showHidden()
        compose.waitUntil(10_000L) { tiles().firstOrNull() == 1 }
        val grid = compose.onNodeWithTag("atlas-hidden-grid")
        grid.performScrollToIndex(150)
        compose.waitUntil(10_000L) { 1 !in tiles() }
        screen.pick("date_modified")
        screen.flip()
        val oldest = (1..200).map { photo(it) }
            .sortedWith(mediaComparator(MediaSort(MediaSortKey.DATE_MODIFIED, SortDirection.ASCENDING), 1L))
            .map { it.id.toInt() }
        compose.waitUntil(10_000L) { tiles().firstOrNull() == oldest.first() }

        grid.performScrollToIndex(120)
        compose.waitUntil(10_000L) { tiles().firstOrNull() == oldest[120] }
        val held = "hidden-${tiles().first()}"
        fun heldAt() = compose.onAllNodesWithTag(held, useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).singleOrNull()?.positionInRoot?.y
        val place = heldAt()
        // Three photos arrive that sort before everything, and one off screen goes.
        compose.runOnIdle {
            hidden = hidden!!.filter { it.id.toInt() != oldest[3] } +
                (301..303).map { photo(it).copy(modifiedAtSeconds = 5L) }
        }
        // Long enough for the new order to be worked out and drawn.
        repeat(10) { Thread.sleep(50); compose.waitForIdle() }
        assertEquals("$held stays where the finger left it", place, heldAt())
        grid.performScrollToIndex(0)
        screen.await(listOf(301, 302, 303)) { tiles().take(3) }
    }

    /** The first photo is half scrolled away: the grid must not follow it to its new place. */
    @Test fun aNewOrderStartsAtTheTopFromJustBelowTheTop() {
        hidden = (1..100).map { photo(it) }
        showHidden()
        compose.waitUntil(10_000L) { tiles().firstOrNull() == 1 }
        for ((oldest, newest) in listOf(100 to 1, 1 to 100)) {
            compose.onNodeWithTag("atlas-hidden-grid").performTouchInput {
                down(center); moveBy(Offset(0f, -viewConfiguration.touchSlop)); moveBy(Offset(0f, -40f)); up() }
            compose.waitForIdle()
            assertTrue("the first photo is still partly on screen", newest in tiles())
            screen.flip()
            compose.waitUntil(10_000L) { tiles().firstOrNull() == oldest }
        }
    }

    @Test fun aRotationKeepsThePlaceInHiddenAlsoWhileItLoadsAgain() {
        screen.prefs.edit().putString("hidden.key", "FILE_NAME").putString("hidden.direction", "ASCENDING").commit()
        val all = (10..210).map { photo(it) }.shuffled(java.util.Random(7))
        hidden = all
        showHidden()
        compose.waitUntil(10_000L) { tiles().firstOrNull() == 10 }
        compose.onNodeWithTag("atlas-hidden-grid").performScrollToIndex(120)
        compose.waitUntil(10_000L) { 10 !in tiles() }
        val place = tiles()

        screen.rotate()
        screen.await(place, ::tiles)
        screen.assertLine("File name, A to Z")

        compose.runOnIdle { hidden = null }
        screen.rotate()
        compose.waitForIdle()
        assertEquals(emptyList<Int>(), tiles())
        compose.runOnIdle { hidden = all }
        screen.await(place, ::tiles)
    }

    @Test fun hiddenKeepsItsPlaceBehindTheViewerAndForgetsItOnClosing() {
        for (key in listOf("DATE_CREATED", "FILE_NAME")) {
            screen.prefs.edit().putString("hidden.key", key).putString("hidden.direction", "DESCENDING").commit()
            hidden = (10..210).map { photo(it) }
            if (key == "DATE_CREATED") showHidden() else compose.runOnIdle { open = true }
            compose.waitUntil(10_000L) { tiles().size > 3 }
            val top = tiles()
            compose.onNodeWithTag("atlas-hidden-grid").performScrollToIndex(120)
            compose.waitUntil(10_000L) { tiles().none { it in top } }
            val place = tiles()

            compose.runOnIdle { viewer = true }
            compose.runOnIdle { viewer = false }
            screen.await(place, ::tiles)
            // The phone turns while the photo is open.
            compose.runOnIdle { viewer = true }
            screen.rotate()
            compose.runOnIdle { viewer = false }
            screen.await(place, ::tiles)
            assertTrue(rotation.hiddenGrid != null)

            compose.runOnIdle { open = false }
            compose.waitForIdle()
            assertNull("nothing about Hidden stays in memory", rotation.hiddenGrid)
            compose.runOnIdle { open = true }
            screen.await(top, ::tiles)
            compose.runOnIdle { open = false }
        }
    }

    @Test fun hiddenWaitsForItsKeptOrder() {
        screen.prefs.edit().putString("hidden.key", "SIZE").commit()
        screen.assertLoadsQuietlyUntilSorted("atlas-hidden-grid") {
            HiddenMediaScreen(hidden, onOpen = {}, onClose = {}, onOpenIn = { _, _ -> })
        }
        screen.assertLine("Size, largest first")
    }

    @Test fun storiesWaitForTheirKeptOrder() {
        screen.prefs.edit().putString("stories.key", "FILE_NAME").commit()
        screen.assertLoadsQuietlyUntilSorted("atlas-stories-grid", loading = "atlas-stories-planning") {
            AtlasStoriesScreen(StoryDeck("grant", "revision", stories), "grant", "revision", onBack = {}, onOpenMedia = {})
        }
        screen.assertLine("Name, Z to A")
    }

    @Test fun aRotationKeepsThePlaceInStoriesAlsoWhileTheyLoadAgain() {
        screen.prefs.edit().putString("stories.key", "FILE_NAME").putString("stories.direction", "ASCENDING").commit()
        val many = (10..69).map { story("Trip $it", it) }.shuffled(java.util.Random(7))
        var deck by mutableStateOf<StoryDeck?>(StoryDeck("grant", "revision", many))
        screen.show {
            AtlasStoriesScreen(deck, "grant", "revision", onBack = {}, onOpenMedia = {}, playback = StoryPlaybackState())
        }
        fun trips() = screen.tiles("a trip title") { config ->
            config.getOrElseNullable(SemanticsProperties.Text) { null }?.singleOrNull()?.text
                ?.takeIf { it.startsWith("Trip ") }
        }
        compose.waitUntil(10_000L) { trips().firstOrNull() == "Trip 10" }
        compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(30)
        compose.waitUntil(10_000L) { "Trip 10" !in trips() }
        val place = trips()

        screen.rotate()
        screen.await(place, ::trips)
        val loaded = deck
        compose.runOnIdle { deck = null }
        screen.rotate()
        compose.waitForIdle()
        compose.runOnIdle { deck = loaded }
        screen.await(place, ::trips)

        screen.pick("date_created")
        screen.assertLine("Date taken, oldest first") // another key keeps the direction, as in Pictures
        compose.waitUntil(10_000L) { trips().firstOrNull() == "Trip 69" } // a new order starts at the top
    }

    @Test fun withoutTheOrderedOpenHiddenStaysAsItWas() {
        screen.prefs.edit().putString("hidden.key", "SIZE").commit()
        showHidden(sortable = false)
        screen.await((1..5).toList(), ::tiles)
        assertTrue(!screen.has("atlas-photos-sort"))
        compose.onNodeWithTag("hidden-3", useUnmergedTree = true).performTouchInput { down(center); up() }
        compose.waitUntil(10_000L) { opened.size == 1 }
        assertSame(hidden, opened.single().first)
        assertNull(screen.prefs.getString("hidden.direction", null))
    }
}
