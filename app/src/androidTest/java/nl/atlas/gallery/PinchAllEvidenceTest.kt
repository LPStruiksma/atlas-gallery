package nl.atlas.gallery

import android.content.Context
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featurealbums.AlbumLoadIssue
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurealbums.AtlasAlbumsScreen
import nl.atlas.gallery.featurealbums.rememberAlbumsTileDensity
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.TILE_DENSITY_PREFS
import nl.atlas.gallery.featuredesign.TileDensityControl
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.featurepeopleui.rememberPeopleTileDensity
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * PINCH-ALL (#1643, brief r3b, frames docs/design/pinch-all-preflight/):
 * pinch and the View sheet change People (Expanded, Compact) and Albums
 * (Large, Medium, Small), the touched person or album keeps its place, the
 * stop is stored per screen, and a held album never starts a pinch.
 * Synthetic names and painted stills only. Manifest:
 * scripts/ui-evidence.d/1643-pinch-all.txt.
 */
private val PEOPLE = listOf("Mila Jansen", "Daan de Vries", "Mum and Dad", "Sanne",
    "Joris Bakker", "Noor", "Ravi", "Lotte", "Eva", "Fien Willemsen-van der Berg",
    "Pim", "Sem", "Lieke", "Bram")

private fun peopleProfiles() = PEOPLE.mapIndexed { i, name ->
    // One unnamed person (index 10) shows "Add name" in both stops.
    PeopleProfileUi(i + 1L, if (i == 10) "" else name, accessiblePhotos = 1240 - i * 83,
        confirmedPhotoReferences = 1240 - i * 83)
}

private fun stills(person: Long): List<MediaRecord> = listOf(4 to 3, 3 to 4, 1 to 1)
    .mapIndexed { i, (w, h) ->
        MediaRecord(person * 10 + i, "content://synthetic/${person * 10 + i}",
            "Synthetic still", "DCIM/ATLAS-SYNTHETIC/", 1L, 0L, false,
            widthPixels = w * 400, heightPixels = h * 400)
    }

private val ALBUM_TITLES = listOf("Camera", "Screenshots", "Weekend", "Garden", "Holidays",
    "Bikes", "Kitchen", "Snow", "Beach days", "Market", "Concerts", "Museum", "Harbour",
    "Forest walks", "Family", "Birthdays", "Rooftops", "Lake", "Trains", "Bakery",
    "Flowers", "Night city", "Sports", "Old house", "Dogs", "Cats", "Road trip",
    "Picnics", "Rain", "Studio")
private const val FAMILY = 14

private fun albums() = ALBUM_TITLES.mapIndexed { i, title ->
    AlbumSummary("Pictures/Synthetic/$title/", title, 40 + i * 7, 40 + i * 7, 0, null, false, 100L - i)
}

private fun clearStops() = InstrumentationRegistry.getInstrumentation().targetContext
    .getSharedPreferences(TILE_DENSITY_PREFS, Context.MODE_PRIVATE).edit().clear().commit()

private fun storedStop(screen: String): Int = InstrumentationRegistry.getInstrumentation().targetContext
    .getSharedPreferences(TILE_DENSITY_PREFS, Context.MODE_PRIVATE).getInt(screen, -1)

/**
 * Two fingers closing (in) or spreading (out) around [centre], in the node's own
 * coordinates. Vertical, and every point kept inside the node: a finger placed
 * outside the window is never delivered (CI: a spread over a left-column tile
 * started at negative x and no pinch arrived).
 */
private fun SemanticsNodeInteraction.pinchAt(centre: Offset, inward: Boolean) = performTouchInput {
    val far = Offset(0f, width * 0.22f)
    val near = Offset(0f, width * 0.06f)
    val (from, to) = if (inward) far to near else near to far
    fun inside(p: Offset) = Offset(p.x.coerceIn(2f, width - 2f), p.y.coerceIn(2f, height - 2f))
    pinch(inside(centre - from), inside(centre - to), inside(centre + from), inside(centre + to),
        durationMillis = 500)
}

private fun bounds(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInRoot

@Composable
private fun EvidencePeople(dark: Boolean, scale: Float, opened: (Long) -> Unit,
    onControl: (TileDensityControl) -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
        AtlasGalleryTheme(dark = dark) {
            Scaffold(containerColor = MaterialTheme.colorScheme.background,
                bottomBar = { AtlasGalleryNavigation(AtlasDestination.PEOPLE, onSelect = {}) }) { padding ->
                val profiles = remember { peopleProfiles() }
                val control = rememberPeopleTileDensity().also(onControl)
                PeopleHomeScreen(
                    state = PeopleHomeUiState(profiles = profiles),
                    onOpenProfile = opened,
                    importedPhotoRows = profiles.associate { it.personId to stills(it.personId) },
                    photoPreview = { photo, modifier -> PinchStill(photo.id, modifier) },
                    tileDensity = control,
                    modifier = Modifier.fillMaxSize().padding(padding)
                )
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class PinchAllPeopleEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Before fun fresh() { clearStops() }
    // Later tests in the shard open the real People and Albums: leave no stored size behind.
    @After fun leaveNoStop() { clearStops() }

    private fun person(id: Long) = compose.onNodeWithTag("atlas-people-profile-$id")
    private fun grid() = compose.onNodeWithTag("atlas-people-home")
    private fun compact() = compose.exists(hasTestTag("atlas-people-compact-cover"), useUnmergedTree = true)

    /** Pinches over person [id] and checks the same person's top stays put. */
    private fun pinchOn(id: Long, inward: Boolean) {
        val before = bounds(person(id))
        val gridTop = bounds(grid()).topLeft
        grid().pinchAt(before.center - gridTop, inward)
        compose.awaitThat("the stop changed") { compact() == inward }
        compose.waitForIdle()
        val after = bounds(person(id))
        assertTrue("person $id keeps its top through the change (${before.top} -> ${after.top})",
            abs(after.top - before.top) <= 3f)
    }

    @Test fun pinchAndViewSheetSwitchExpandedAndCompactAroundTheSamePerson() {
        var dark by mutableStateOf(false)
        var scale by mutableStateOf(1f)
        var opened: Long? = null
        var control: TileDensityControl? = null
        compose.setContent { EvidencePeople(dark, scale, { opened = it }, { control = it }) }
        for (theme in listOf(false, true)) for (font in listOf(1f, 2f)) {
            val look = "${if (theme) "dark" else "light"}-${(font * 100).toInt()}"
            compose.runOnIdle { dark = theme; scale = font; control!!.select(0) }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-people-view").assertIsDisplayed()
            grid().performScrollToIndex(0)
            compose.waitForIdle()
            saveUiEvidence("pinch-1643-people-expanded-$look.png")

            // Pinch in over Ravi (id 7), scrolled to the top so rows lie above him in both stops.
            grid().performScrollToIndex(7)
            compose.waitForIdle()
            pinchOn(7, inward = true)
            assertNull("a claimed pinch never opens the person under it", opened)
            assertEquals(1, storedStop("people"))
            // The unnamed person (grid item 11, after the head) is below the fold at the top;
            // the lazy grid only composes what is on screen, so bring it in first.
            grid().performScrollToIndex(11)
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-people-add-name").assertIsDisplayedSomewhere()
            grid().performScrollToIndex(0)
            compose.waitForIdle()
            saveUiEvidence("pinch-1643-people-compact-$look.png")

            // Pinch out returns to Expanded around the same person.
            grid().performScrollToIndex(7)
            compose.waitForIdle()
            pinchOn(7, inward = false)
            assertEquals(0, storedStop("people"))

            // The View sheet offers the same stops and makes the same change.
            compose.onNodeWithTag("atlas-people-view").performClick()
            compose.awaitThat("View sheet open") { compose.exists(hasTestTag("atlas-view-people-1")) }
            compose.waitForIdle()
            saveUiEvidence("pinch-1643-people-view-sheet-$look.png")
            compose.onNodeWithTag("atlas-view-people-1").performClick()
            compose.awaitThat("Compact from the sheet") { compact() }
            compose.onNodeWithTag("one2-view-close").performClick()
            compose.awaitThat("sheet closed") { !compose.exists(hasTestTag("atlas-view-people-1")) }
            assertEquals(1, storedStop("people"))
        }
        // #2527: three and four people across, one size further each time.
        for (theme in listOf(false, true)) for (font in listOf(1f, 2f)) {
            val look = "${if (theme) "dark" else "light"}-${(font * 100).toInt()}"
            compose.runOnIdle { dark = theme; scale = font }
            for ((stop, name) in listOf(2 to "medium", 3 to "small")) {
                compose.runOnIdle { control!!.select(stop) }
                compose.waitForIdle()
                grid().performScrollToIndex(0)
                compose.waitForIdle()
                val across = compose.onAllNodesWithTag("atlas-people-compact-cover", useUnmergedTree = true)
                    .fetchSemanticsNodes().map { it.boundsInRoot.top }.let { tops -> tops.count { abs(it - tops[0]) < 2f } }
                assertEquals("people across at $name", stop + 1, across)
                saveUiEvidence("people-2527-$name-$look.png")
            }
        }
        compose.runOnIdle { control!!.select(1) }
        compose.waitForIdle()
        // TalkBack twin of the pinch: a custom action on the list.
        val actions = grid().fetchSemanticsNode().config
            .getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }
        assertEquals(listOf("Make tiles larger", "Make tiles smaller"), actions)
        compose.waitForIdle()
        assertTrue("live region for the stop change",
            compose.exists(hasTestTag("atlas-tile-density-announce"), useUnmergedTree = true))
    }

    private fun SemanticsNodeInteraction.assertIsDisplayedSomewhere() = also {
        // "Add name" may sit below the fold; it must exist as its own target.
        it.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)
            ?: throw AssertionError("Add name has no click action")
    }
}

@RunWith(AndroidJUnit4::class)
class PinchAllPeopleLandscapeEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule(landscape = true)).around(compose)

    @Before fun fresh() { clearStops() }
    // Later tests in the shard open the real People and Albums: leave no stored size behind.
    @After fun leaveNoStop() { clearStops() }

    @Test fun compactInLandscapeShowsTheFirstRowsNames() {
        var dark by mutableStateOf(false)
        var control: TileDensityControl? = null
        compose.setContent { EvidencePeople(dark, 1f, {}, { control = it }) }
        for (theme in listOf(false, true)) {
            compose.runOnIdle { dark = theme; control!!.select(1) }
            compose.waitForIdle()
            val root = compose.onNode(isRoot()).fetchSemanticsNode().boundsInRoot
            assertTrue("laid out in landscape ($root)", root.width > root.height)
            // Review note on frame 12: at least the first row's names above the fold. Every look reads all the
            // places again: in run 53240539291 the page moved between the first tile and the covers (0 across).
            compose.awaitThat("the first row's name and count visible, and more than two across in landscape") {
                val first = bounds(compose.onNodeWithTag("atlas-people-profile-1"))
                val grid = bounds(compose.onNodeWithTag("atlas-people-home"))
                val across = compose.onAllNodesWithTag("atlas-people-compact-cover", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .map { it.boundsInRoot.top }.count { abs(it - first.top) < 2f }
                Log.i("ATLAS_1643", "landscape: tile $first, list $grid, $across across")
                first.bottom <= grid.bottom && across > 2
            }
            saveUiEvidence("pinch-1643-people-landscape-compact-${if (theme) "dark" else "light"}.png")
        }
    }
}

@RunWith(AndroidJUnit4::class)
class PinchAllAlbumsEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Before fun fresh() { clearStops() }
    // Later tests in the shard open the real People and Albums: leave no stored size behind.
    @After fun leaveNoStop() { clearStops() }

    private fun grid() = compose.onNodeWithTag("atlas-album-grid")
    private fun family() = compose.onNode(hasTestTag("atlas-album-card") and
        hasContentDescription("Family", substring = true))
    private fun columns(): Int {
        val cards = compose.onAllNodesWithTag("atlas-album-card").fetchSemanticsNodes()
        val top = cards.minOf { it.boundsInRoot.top }
        return cards.count { abs(it.boundsInRoot.top - top) < 2f }
    }

    private fun pinchOnFamily(inward: Boolean, expectColumns: Int) {
        val before = bounds(family())
        val gridTop = bounds(grid()).topLeft
        grid().pinchAt(before.center - gridTop, inward)
        compose.awaitThat("$expectColumns across") { columns() == expectColumns }
        compose.waitForIdle()
        val after = bounds(family())
        assertTrue("Family keeps its top (${before.top} -> ${after.top})", abs(after.top - before.top) <= 3f)
    }

    private fun pinchOnFamilyAfterScroll(inward: Boolean, expectColumns: Int) {
        grid().performScrollToIndex(FAMILY)
        compose.waitForIdle()
        pinchOnFamily(inward, expectColumns)
    }

    @Test fun pinchStepsLargeMediumSmallAroundFamilyAndHoldNeverPinches() {
        var dark by mutableStateOf(false)
        var issue by mutableStateOf<AlbumLoadIssue?>(null)
        var reordered = 0
        var control: TileDensityControl? = null
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                Scaffold(containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = { AtlasGalleryNavigation(AtlasDestination.ALBUMS, onSelect = {}) }) { padding ->
                    val density = rememberAlbumsTileDensity().also { control = it }
                    // One list for the whole test: the grid keys albums by identity.
                    val list = remember { albums() }
                    AtlasAlbumsScreen(
                        albums = list, sort = AlbumSort.CUSTOM, onSort = {},
                        onOpenAlbum = {}, mediaFilter = AlbumMediaFilter.ALL, onMediaFilterChange = {},
                        loadIssue = issue, onRetry = {},
                        coverIllustration = { album -> PinchStill(album.latestAtMillis, Modifier.fillMaxSize()) },
                        onReorderAlbums = { reordered++ },
                        columnsMinSize = 96.dp,
                        tileDensity = density,
                        modifier = Modifier.fillMaxSize().padding(padding)
                    )
                }
            }
        }
        for (theme in listOf(false, true)) {
            val look = if (theme) "dark" else "light"
            compose.runOnIdle { dark = theme; issue = null; control!!.select(1) }
            compose.waitForIdle()
            assertEquals("Medium is today's three across", 3, columns())
            saveUiEvidence("pinch-1643-albums-medium-$look.png")

            grid().performScrollToIndex(FAMILY)
            compose.waitForIdle()
            pinchOnFamily(inward = false, expectColumns = 2)
            assertEquals(0, storedStop("albums"))
            saveUiEvidence("pinch-1643-albums-large-$look.png")
            pinchOnFamily(inward = true, expectColumns = 3)
            pinchOnFamily(inward = true, expectColumns = 4)
            assertEquals(2, storedStop("albums"))
            saveUiEvidence("pinch-1643-albums-small-$look.png")

            // Review of 07d652b: a pinch on the last album, near the right edge, keeps that
            // album on screen even though the grid can't scroll it to its old top.
            val lastIndex = ALBUM_TITLES.lastIndex
            grid().performScrollToIndex(lastIndex)
            compose.waitForIdle()
            val last = compose.onNode(hasTestTag("atlas-album-card") and
                hasContentDescription(ALBUM_TITLES[lastIndex], substring = true))
            val lastBefore = bounds(last)
            val gridBox = bounds(grid())
            grid().pinchAt(Offset(lastBefore.right - 12f, lastBefore.center.y) - gridBox.topLeft, inward = false)
            // Count across on the last album's own row: mid-list, clipped cards at the
            // top edge (and items still leaving) share a top and over-count columns().
            fun acrossOnLastRow(): Int {
                val top = bounds(last).top
                return compose.onAllNodesWithTag("atlas-album-card").fetchSemanticsNodes()
                    .count { abs(it.boundsInRoot.top - top) < 2f }
            }
            compose.awaitThat("3 across after the last-row pinch") { acrossOnLastRow() == 3 }
            compose.waitForIdle()
            val lastAfter = bounds(last)
            assertTrue("the last album stays fully in the grid ($lastAfter in $gridBox)",
                lastAfter.top >= gridBox.top - 1f && lastAfter.bottom <= gridBox.bottom + 1f)
            assertEquals(1, storedStop("albums"))
            pinchOnFamilyAfterScroll(inward = true, expectColumns = 4)

            compose.onNodeWithTag("atlas-albums-view").performClick()
            compose.awaitThat("View sheet open") { compose.exists(hasTestTag("atlas-view-albums-0")) }
            compose.waitForIdle()
            saveUiEvidence("pinch-1643-albums-view-sheet-$look.png")
            compose.onNodeWithTag("atlas-view-albums-1").performClick()
            compose.awaitThat("Medium from the sheet") { columns() == 3 }
            compose.onNodeWithTag("one2-view-close").performClick()
            compose.awaitThat("sheet closed") { !compose.exists(hasTestTag("atlas-view-albums-1")) }

            // Frame 17: a held album with a second finger spreading is a hold, never a pinch.
            val held = bounds(family()).center - bounds(grid()).topLeft
            grid().performTouchInput {
                down(0, held)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
                down(1, held + Offset(40f, 0f))
                repeat(10) { step ->
                    moveTo(1, held + Offset(40f + step * 40f, 0f)); advanceEventTime(16)
                }
                up(1); up(0)
            }
            compose.waitForIdle()
            assertEquals("a hold does not change the size", 1, control!!.stop)
            assertEquals("held and released in place: no reorder", 0, reordered)

            // The error state keeps the View icon and the stop.
            compose.runOnIdle { issue = AlbumLoadIssue.READ_FAILED }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-albums-view").assertIsDisplayed()
            saveUiEvidence("pinch-1643-albums-error-$look.png")
        }
    }
}

/** A painted still (sky, hills, sun) coloured by [seed]. Invented; never a real photo. */
@Composable
private fun PinchStill(seed: Long, modifier: Modifier) {
    val skies = listOf(0xFF9CC3E6 to 0xFFF4D9B0, 0xFF6F8FB8 to 0xFFE9B58E,
        0xFFB8D4E8 to 0xFFF0EEE6, 0xFF3D5A80 to 0xFFE08E6D)
    val hills = listOf(0xFF4E7D5B, 0xFF6B8F4E, 0xFF5D6E7E, 0xFF8A6D4B)
    val (top, horizon) = skies[(seed % skies.size).toInt()]
    val hill = Color(hills[((seed / 3) % hills.size).toInt()])
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(Color(top), Color(horizon))))
        drawCircle(Color(0xFFFFF3D6), size.minDimension * 0.09f,
            Offset(size.width * (0.25f + (seed % 5) * 0.12f), size.height * 0.32f))
        drawOval(hill.copy(alpha = 0.85f), Offset(-size.width * 0.2f, size.height * 0.58f),
            Size(size.width * 0.9f, size.height * 0.7f))
        drawOval(hill, Offset(size.width * 0.35f, size.height * 0.66f),
            Size(size.width * 0.95f, size.height * 0.6f))
    }
}
