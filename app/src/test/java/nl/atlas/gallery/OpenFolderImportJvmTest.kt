package nl.atlas.gallery

import android.content.Context
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featuregrid.LARGER_TILES_ACTION
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * #2303, in the real MainActivity: an open folder keeps its photos on screen while photos are imported,
 * also a folder as long as Camera, and in the photos' own proportions.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class OpenFolderImportJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first; the last two are in Hills. */
    private val library = FakeMediaLibrary(List(LONG + 2) { picture(it, if (it < LONG) HARBOUR else HILLS) })
    private val people = FakePeople()
    private val model get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(compose)

    private fun picture(step: Int, folder: String) =
        FakePicture("IMG_2303_$step.png", "Pictures/$folder/", 1_790_000_000_000L - step * 1_000L)

    @Test fun aPhotoInAnotherFolderLeavesThePageAsItIs() {
        openHarbour()
        import(picture(-1, HILLS))
        assertEquals(1L, first())
    }

    @Test fun aPhotoInThisFolderJoinsTheOthers() {
        openHarbour()
        import(picture(-1, HARBOUR))
        waitFor("the new photo") { first() == NEW }
    }

    /** #576: away from the top the photos stay where they are; the new one is above them. */
    @Test fun aScrolledFolderStaysAtItsPlace() {
        openHarbour()
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToIndex(60)
        frames(20)
        val photo = checkNotNull(first())
        fun top() = tiles().firstOrNull { it.first == photo }?.second?.y
        val before = top()
        val seen = mutableListOf<Float?>()
        import(picture(-1, HARBOUR)) { seen += top() }
        assertEquals("where photo $photo was", listOf(before), seen.distinct())
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToIndex(0)
        waitFor("the new photo") { first() == NEW }
    }

    /** #177: a folder with an order of its own, here Z to A by name, is sorted once more for every new photo. */
    @Test fun theSameInAnOrderOfItsOwn() {
        val page = albumPage("external_primary", "Pictures/$HARBOUR/")
        sorts().edit()
            .putString("$page.key", MediaSortKey.FILE_NAME.name)
            .putString("$page.direction", SortDirection.DESCENDING.name).commit()
        openHarbour(top = LONG.toLong())
        import(picture(LONG + 9_000, HARBOUR))
        waitFor("the new photo") { first() == NEW }
    }

    @Test fun theSameInDayRowsOfTheirOwnProportions() {
        openHarbour()
        larger("Large rows, real shape")
        import(picture(-1, HARBOUR))
        waitForTheNewPhotoOnTop()
    }

    @Test fun theSameWithOnePhotoPerRow() {
        openHarbour()
        larger("One photo per row, real shape")
        import(picture(-1, HARBOUR))
        waitForTheNewPhotoOnTop()
    }

    /**
     * The app does not keep a library back for its lists for ever (#2312): then it is sorted while the folder
     * is on screen. By name, because that takes longer than a frame.
     */
    @Test fun theSameWhenItsListIsNotReadyWithTheLibrary() {
        sorts().writeMediaSort("pictures", MediaSort(MediaSortKey.FILE_NAME, SortDirection.DESCENDING))
        compose.activityRule.scenario.recreate()
        openHarbour(top = LONG.toLong())
        val shown = model.publishedInventory.value.items
        compose.runOnUiThread { runBlocking { model.listsAhead.prepare(shown, shown.take(1)) } }
        Thread.sleep(2_100)
        import(picture(LONG + 9_000, HARBOUR))
        waitFor("the new photo") { first() == NEW }
    }

    /** #2266: with a search in the folder its matches stay, and the ones on screen where they are. */
    @Test fun theSameWithASearchInTheFolder() {
        openHarbour()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the page's search field") { exists(hasTestTag("atlas-scoped-search-field")) }
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("img_2303")
        frames(60)
        waitFor("the matches") { first() == 1L }
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToIndex(60)
        frames(20)
        val photo = checkNotNull(first())
        fun top() = tiles().firstOrNull { it.first == photo }?.second?.y
        val before = top()
        val seen = mutableListOf<Float?>()
        import(picture(-1, HARBOUR)) { seen += top() }
        assertEquals("where photo $photo was", listOf(before), seen.distinct())
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToIndex(0)
        waitFor("the new photo") { first() == NEW }
    }

    /** #1681: far down the folder the photos stay where they are, as on Pictures. */
    @Test fun farDownThePhotosStayWhereTheyAre() = farDown("atlas-timeline-grid")

    @Test fun farDownTheRowsStayWhereTheyAre() {
        openHarbour()
        larger("Large rows, real shape")
        farDown("atlas-ratio-gallery", open = false)
    }

    private fun farDown(grid: String, open: Boolean = true) {
        if (open) openHarbour()
        compose.onNodeWithTag(grid).performScrollToIndex(300)
        frames(60)
        val before = tiles().toMap()
        assertTrue("far down: ${before.keys}", before.keys.min() > 200)
        import(picture(-1, HARBOUR))
        // One more photo moves the others along: each goes one place to the right, the last of a row to the next.
        waitFor("the folder with the new photo") {
            tiles().any { (photo, place) -> before[photo]?.let { abs(it.x - place.x) > 1f } == true }
        }
        frames(60)
        val same = tiles().count { (photo, place) -> before[photo]?.let { abs(it.y - place.y) <= 1f } == true }
        assertTrue("$same of ${before.size} photos at their height; before $before, now ${tiles()}",
            same >= before.size * 2 / 3)
    }

    /** The photos a search found stay until the whole folder is laid out again. */
    @Test fun aSearchThatIsClearedLeavesNoEmptyPage() {
        openHarbour()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the field") { exists(hasTestTag(FIELD)) }
        compose.onNodeWithTag(FIELD).performTextInput("2303_7.")
        waitFor("the one photo of that name") { tiles().size == 1 }
        frames(60)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(FIELD).performTextReplacement("")
        val seen = List(120) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(2)
            tiles().size
        }
        compose.mainClock.autoAdvance = true
        assertEquals("frames without photos: $seen", 0, seen.count { it == 0 })
        waitFor("the whole folder") { first() == 1L && tiles().size > 1 }
    }

    /** #783: what is selected stays selected, and its circle on screen, while the new photo joins the folder. */
    @Test fun aSelectionStaysOnScreen() {
        openHarbour()
        val second = nodes { tag(it) == "atlas-timeline-media-2" }
        compose.runOnIdle { second.single().config[SemanticsActions.OnLongClick].action!!() }
        waitFor("the selection") { selected() == 1 }
        val counts = mutableListOf<Int>()
        import(picture(-1, HARBOUR)) { counts += selected() }
        assertEquals("frames without the selection", 0, counts.count { it != 1 })
        waitFor("the new photo") { first() == NEW }
        assertEquals(1, selected())
    }

    /** A photo that another app deleted is drawn until the others are laid out: a tap opens no other photo. */
    @Test fun aTapOnAPhotoThatJustLeftOpensNoOther() {
        openHarbour()
        import(picture(-1, HARBOUR))
        waitFor("the new photo") { first() == NEW && exists(hasText("2,101 photos")) }
        compose.mainClock.autoAdvance = false
        library.removeLastAdded()
        var steps = 0
        while (!exists(hasText("2,100 photos"))) {
            check(steps++ < 5_000) { "the app never missed the photo" }
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(2)
        }
        val left = nodes { tag(it) == "atlas-timeline-media-$NEW" }.singleOrNull()
        checkNotNull(left) { "it left the screen before the others were laid out" }
        compose.runOnUiThread { left.config[SemanticsActions.OnClick].action!!() }
        compose.mainClock.autoAdvance = true
        frames(60)
        assertEquals("photos open", 0, nodes { tag(it) == "atlas-viewer" }.size)
        assertEquals(1L, first())
    }

    private fun sorts() = compose.activity.getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE)

    private fun selected() =
        nodes { it.config.getOrNull(SemanticsProperties.Selected) == true && TILE.containsMatchIn(tag(it)) }.size

    private fun tag(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()

    private fun openHarbour(top: Long = 1L) {
        waitFor("Pictures") { tiles().isNotEmpty() }
        waitFor("People follows the library") { people.ready }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val card = hasTestTag("atlas-collections-category-albums")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
        compose.onNode(card).performClick()
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        waitFor("the folder's card") { exists(folder) }
        compose.onNode(folder).performClick()
        waitFor("the folder") { exists(hasTestTag("atlas-timeline-grid")) && first() == top }
        frames(60)
    }

    /** TalkBack's "Larger tiles" until the page says [stop]: the same steps as a pinch. */
    private fun larger(stop: String) {
        while (size() != stop) {
            val before = size()
            var larger: CustomAccessibilityAction? = null
            waitFor("larger tiles than $before") {
                larger = nodes { larger(it) != null }.firstOrNull()?.let(::larger)
                larger != null
            }
            compose.runOnIdle { larger!!.action() }
            waitFor("another size than $before") { size() != before && tiles().isNotEmpty() }
        }
        frames(60)
    }

    /** What the page says its tile size is, such as "4 columns". */
    private fun size(): String? = nodes { true }
        .mapNotNull { it.config.getOrNull(SemanticsProperties.StateDescription) }
        .firstOrNull { it.endsWith(" columns") || it.endsWith(", real shape") }

    private fun larger(node: SemanticsNode) = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        .firstOrNull { it.label == LARGER_TILES_ACTION }

    /** One more photo in the library; no frame until well after the app has it is without photos. */
    private fun import(photo: FakePicture, eachFrame: () -> Unit = {}) {
        val before = people.epoch
        compose.mainClock.autoAdvance = false
        library.add(photo)
        val seen = mutableListOf<Int>()
        var after = 0
        while (after < 60) {
            check(seen.size < 5_000) { "the app never had the new photo: $seen" }
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(2)
            seen += tiles().size
            eachFrame()
            if (people.epoch != before && people.ready) after++
        }
        compose.mainClock.autoAdvance = true
        assertEquals("frames without photos", 0, seen.count { it == 0 })
    }

    /** The rows stay at the photo that was in the middle when they became larger. */
    private fun waitForTheNewPhotoOnTop() = waitFor("the new photo") {
        compose.onNodeWithTag("atlas-ratio-gallery").performScrollToIndex(0)
        compose.waitForIdle()
        first() == NEW
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; on screen:\n" +
                compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE))
            frames(1)
        }
    }

    private fun nodes(which: (SemanticsNode) -> Boolean) =
        compose.onAllNodes(SemanticsMatcher("such a node", which)).fetchSemanticsNodes()

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    /** The photo in the top left corner, by its MediaStore id. */
    private fun first(): Long? = tiles().minWithOrNull(compareBy({ it.second.y }, { it.second.x }))?.first

    private fun tiles() = compose.onAllNodes(SemanticsMatcher("media tile") { node ->
        TILE.containsMatchIn(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
    }, useUnmergedTree = true).fetchSemanticsNodes().map { node ->
        TILE.find(node.config[SemanticsProperties.TestTag])!!.groupValues[1].toLong() to node.positionInRoot
    }

    private companion object {
        const val HARBOUR = "ATLAS-Harbour"
        const val HILLS = "ATLAS-Hills"
        const val FIELD = "atlas-scoped-search-field"
        const val LONG = 2_100
        const val NEW = LONG + 3L
        val TILE = Regex("^atlas-(?:timeline|ratio)-media-(\\d+)")
    }
}
