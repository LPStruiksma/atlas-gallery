package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import kotlin.math.abs
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PEOPLE-NAV (#1646) in the real MainActivity: a page opened over a People list gives its place
 * and its search back, on Back and after a rotation, and an "Add name" circle opens that group.
 * The app's own store, grouping and host with invented people; no model runs. The emulator
 * journeys (PeopleNavJourneyTest) add the real keyboard, bars and pixels.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PeopleNavJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val fakePeople = FakePeople()
    private val people = NavPeople(fakePeople)

    @get:Rule val chain: RuleChain = RuleChain
        .outerRule(FakeMediaLibrary(List(NavPeople.PHOTOS) { step ->
            FakePicture("IMG_1646_$step.png", "Pictures/ATLAS-PeopleNav/", 1_790_000_000_000L - step * 1_000L)
        })).around(fakePeople).around(compose)

    /**
     * The first row that reaches into a list, how far its top is from the list's top, and the
     * list's own count of rows and pixels above it ("Add name" rows all read the same).
     */
    private data class Place(val row: String, val offset: Float, val above: Float)

    @Test fun backFromAPersonKeepsThePlace() {
        openPeople()
        val start = place(HOME)
        scroll(HOME, 6_000f)
        scroll(HOME, 137f)
        val before = place(HOME)
        assertTrue("the list moved from $start to $before", before.row != start.row)
        openRow(HOME, PERSON)
        systemBack()
        assertPlace("Back", before, HOME)
        openRow(HOME, PERSON)
        compose.onNodeWithTag("atlas-header-back").performClick()
        assertPlace("the header's Back", before, HOME)
    }

    @Test fun backFromAPersonKeepsTheSearchWithoutTheKeyboard() {
        openPeople()
        search("Synthetic 01")
        waitFor("only the matches") { onlyMatches(HOME, FOUND) }
        scroll(HOME, 700f)
        val before = place(HOME)
        openRow(HOME, PERSON)
        systemBack()
        assertPlace("Back", before, HOME)
        assertEquals("Synthetic 01", typed())
        compose.onNodeWithTag(FIELD).assertIsNotFocused()
        // The next Back ends the search, as it did before a person was opened.
        systemBack()
        waitFor("the search is closed") { !exists(hasTestTag(FIELD)) }
        scroll(HOME, -20_000f)
        assertFalse("everybody is back", onlyMatches(HOME, FOUND))
    }

    @Test fun aRotationKeepsThePlaceAndTheSearch() {
        openPeople()
        scroll(HOME, 5_000f)
        val scrolled = place(HOME)
        compose.activityRule.scenario.recreate()
        assertPlace("a rotation", scrolled, HOME)
        search("Synthetic 01")
        waitFor("only the matches") { onlyMatches(HOME, FOUND) }
        // Off the end: the scan line comes a moment after a rotation and takes its height from the list.
        scroll(HOME, -400f)
        val found = place(HOME)
        compose.activityRule.scenario.recreate()
        assertPlace("a rotation of the results", found, HOME)
        assertEquals("Synthetic 01", typed())
        compose.onNodeWithTag(FIELD).assertIsNotFocused()
    }

    @Test fun theHiddenListKeepsItsPlaceAndItsSearch() {
        openPeople()
        openHidden()
        scroll(HIDDEN, 900f)
        val before = place(HIDDEN)
        openRow(HIDDEN, HIDDEN_PERSON)
        systemBack()
        assertPlace("Back from a hidden person", before, HIDDEN)
        search("Hidden 1")
        waitFor("only the hidden matches") { onlyMatches(HIDDEN, FOUND_HIDDEN) }
        val found = place(HIDDEN)
        openRow(HIDDEN, HIDDEN_PERSON)
        systemBack()
        assertPlace("Back from a found hidden person", found, HIDDEN)
        assertEquals("Hidden 1", typed())
        systemBack()
        waitFor("the search is closed") { !exists(hasTestTag(FIELD)) }
        systemBack()
        waitFor("the page Hidden") { exists(hasTestTag("atlas-hidden-people-open")) }
        assertFalse("the words of Hidden stay in Hidden", exists(hasTestTag(FIELD)))
    }

    /** ONE-14A (#1898): Same person? is a page over People, kept when the phone turns. */
    @Test fun samePersonIsAPageThatARotationKeepsAndBackGivesThePlaceBack() {
        openPeople()
        // #1221: with the number its own page gives.
        waitFor("the number of questions") {
            runCatching { compose.onNodeWithTag(HOME).performScrollToNode(hasTestTag(SAME)) }.isSuccess &&
                compose.onAllNodes(hasTestTag("$SAME-count") and hasText("1"), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        settle()
        val before = place(HOME)
        fun open() {
            val row = compose.onNodeWithTag(SAME, useUnmergedTree = true).fetchSemanticsNode()
            val click = checkNotNull(row.config[SemanticsActions.OnClick].action)
            compose.runOnUiThread { click() }
            waitFor("the page") { exists(hasTestTag("atlas-same-queue")) && exists(hasText("1 open question")) }
            settle()
        }
        open()
        assertFalse("the page has the screen to itself", exists(hasTestTag("atlas-nav-albums")))
        compose.activityRule.scenario.recreate()
        waitFor("the page after a rotation") {
            exists(hasTestTag("atlas-same-queue")) && exists(hasText("1 open question"))
        }
        assertFalse(exists(hasTestTag(HOME)))
        systemBack()
        assertPlace("Back from Same person?", before, HOME)
        open()
        compose.onNodeWithTag("atlas-same-queue-close").performClick()
        assertPlace("the header's Back", before, HOME)
    }

    @Test fun anAddNameCircleOpensThatGroupAndBackKeepsThePlace() {
        openPeople()
        compose.onNodeWithTag(HOME).performScrollToNode(hasTestTag(UNNAMED))
        scroll(HOME, 200f)
        val before = place(HOME)
        val groups = people.unnamedSizes()
        openRow(HOME, UNNAMED)
        assertFalse("not the general review", exists(hasTestTag("atlas-unknown-face-review-screen")))
        waitFor("the group's own photos") { photos().size == NavPeople.GROUP }
        assertTrue("the page offers Add name", exists(hasText("Add name")))
        systemBack()
        assertPlace("Back from a group", before, HOME)
        assertEquals("nothing was named", groups, people.unnamedSizes())
    }

    @Test fun namingAnOpenedGroupKeepsThePlaceOfTheRowsAroundIt() {
        openPeople()
        compose.onNodeWithTag(HOME).performScrollToNode(hasTestTag(UNNAMED))
        settle()
        val before = place(HOME)
        assertTrue("a named person is on top: $before", "Synthetic" in before.row)
        openRow(HOME, UNNAMED)
        waitFor("the group's own photos") { photos().size == NavPeople.GROUP }
        // The name dialog's own text field never lets this clock come to rest (#1245), so the name
        // is stored without it; the page then goes Back by itself. The emulator journey types it.
        people.nameTheFirstGroup("Aaa Synthetic")
        waitFor("People") { exists(hasTestTag(HOME)) && !exists(hasTestTag("atlas-person-page")) }
        waitFor("one group fewer") { people.unnamedSizes().size == NavPeople.GROUPS - 1 }
        // The new name stands above, so the list moved with the rows that were on screen.
        assertPlace("Back after naming", before, HOME, sameRowsAbove = false)
    }

    @Test fun aGroupNamedMeanwhileLeavesTheOtherGroupsWhereTheyWere() {
        openPeople()
        compose.onNodeWithTag(HOME).performScrollToNode(hasTestTag(UNNAMED))
        settle()
        // The first group to the top, then the second.
        repeat(2) {
            val next = rows(HOME).first {
                it.config[SemanticsProperties.TestTag] == UNNAMED && it.positionInRoot.y >= bounds(HOME).top
            }
            scroll(HOME, next.positionInRoot.y - bounds(HOME).top + 5f)
        }
        val before = place(HOME)
        assertTrue("only groups on screen", rows(HOME).all { it.config[SemanticsProperties.TestTag] == UNNAMED })
        openRow(HOME, UNNAMED)
        people.nameTheFirstGroup("Aaa Synthetic")
        settle()
        systemBack()
        // One name more and one group fewer above it: the same number of rows.
        assertPlace("Back to the groups", before, HOME)
    }

    // ---- Steps ----------------------------------------------------------------

    private fun openPeople() {
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        waitFor("People follows the library") { fakePeople.ready }
        people.seed()
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val card = hasTestTag("atlas-collections-category-people")
        // The cards arrive one after the other and can push this one off the screen again.
        settle()
        waitFor("the People card") {
            exists(card) || runCatching {
                compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
            }.isSuccess && exists(card)
        }
        compose.onNode(card).performClick()
        waitFor("the people") { rows(HOME).isNotEmpty() }
        settle()
    }

    private fun openHidden() {
        // #1221: from Collections, Hidden.
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val hidden = hasTestTag("atlas-albums-hidden-row")
        settle()
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(hidden)
        compose.onNode(hidden).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("the row of hidden people") { exists(hasTestTag("atlas-hidden-people-open")) }
        compose.onNodeWithTag("atlas-hidden-people-open").performClick()
        waitFor("the hidden people") { exists(hasTestTag(HIDDEN)) && rows(HIDDEN).isNotEmpty() }
        settle()
    }

    private fun search(words: String) {
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the search field") { exists(hasTestTag(FIELD)) }
        compose.onNodeWithTag(FIELD).performTextInput(words)
        settle()
    }

    private fun openRow(list: String, tag: String) {
        val top = bounds(list).top
        val row = rows(list).filter { it.config[SemanticsProperties.TestTag] == tag && it.positionInRoot.y >= top }
            .minBy { it.positionInRoot.y }
        val click = checkNotNull(row.config[SemanticsActions.OnClick].action)
        compose.runOnUiThread { click() }
        waitFor("the page of ${label(row)}") { exists(hasTestTag("atlas-person-page")) && !exists(hasTestTag(list)) }
        settle()
    }

    private fun systemBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun scroll(list: String, px: Float) {
        compose.onNodeWithTag(list).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) }
        settle()
    }

    private fun assertPlace(after: String, before: Place, list: String, sameRowsAbove: Boolean = true) {
        waitFor("the list after $after") { exists(hasTestTag(list)) && rows(list).isNotEmpty() }
        settle()
        val now = place(list)
        assertEquals("the first row after $after", before.row, now.row)
        assertTrue("its place after $after: was ${before.offset}, is ${now.offset}", abs(before.offset - now.offset) <= 2f)
        if (sameRowsAbove) assertEquals("what is above it after $after", before.above, now.above, 2f)
    }

    // ---- What the lists show ----------------------------------------------------

    private fun bounds(list: String) = compose.onNodeWithTag(list).fetchSemanticsNode().boundsInRoot

    /** The rows that reach into the list, top to bottom. */
    private fun rows(list: String): List<SemanticsNode> {
        val area = compose.onAllNodes(hasTestTag(list)).fetchSemanticsNodes().singleOrNull()?.boundsInRoot
            ?: return emptyList()
        return compose.onAllNodes(ROW, useUnmergedTree = true).fetchSemanticsNodes()
            .filter { it.positionInRoot.y + it.size.height > area.top && it.positionInRoot.y < area.bottom }
            .sortedBy { it.positionInRoot.y }
    }

    private fun onlyMatches(list: String, found: Regex) =
        rows(list).let { shown -> shown.isNotEmpty() && shown.all { found.containsMatchIn(label(it)) } }

    private fun label(node: SemanticsNode): String =
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: texts(node).joinToString()

    private fun texts(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::texts)

    private fun place(list: String): Place {
        val first = rows(list).first()
        return Place(label(first), first.positionInRoot.y - bounds(list).top,
            compose.onNodeWithTag(list).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value())
    }

    private fun typed(): String? = compose.onAllNodes(hasTestTag(FIELD)).fetchSemanticsNodes().singleOrNull()
        ?.config?.getOrNull(SemanticsProperties.EditableText)?.text

    private fun photos() = compose.onAllNodes(PHOTO, useUnmergedTree = true).fetchSemanticsNodes()

    private fun exists(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    private fun settle() = frames(20)

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; on screen: " +
                compose.onAllNodes(SemanticsMatcher("tagged") {
                    it.config.getOrNull(SemanticsProperties.TestTag) != null
                }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
                    .map { it.config[SemanticsProperties.TestTag] }.distinct())
            frames(2)
        }
    }

    private companion object {
        const val HOME = "atlas-people-home"
        const val HIDDEN = "atlas-people-hidden-list"
        const val PERSON = "atlas-native-person-album"
        const val HIDDEN_PERSON = "atlas-people-hidden-person"
        const val SAME = "atlas-people-same-open"
        const val UNNAMED = "atlas-people-unnamed"
        const val FIELD = "atlas-scoped-search-field"
        /** Every word of the search is somewhere in the name: "01" also finds 001. */
        val FOUND = Regex("Synthetic (001|01\\d)")
        val FOUND_HIDDEN = Regex("Hidden (01|1\\d|21)")
        val ROW = SemanticsMatcher("a row of a People list") {
            it.config.getOrNull(SemanticsProperties.TestTag) in setOf(PERSON, HIDDEN_PERSON, UNNAMED)
        }
        val PHOTO = SemanticsMatcher("a photo") {
            it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}

/** [NAMED] named people and [HIDDEN] hidden ones with a photo each, and [GROUPS] unnamed groups of [GROUP] photos. */
private class NavPeople(private val people: FakePeople) {
    fun unnamedSizes(): List<Int> = people.home().unnamed.map { it.faceCount }

    fun seed() {
        // The last two groups look alike: the one question of Same person?.
        people.scan(alike = mapOf(NAMED + HIDDEN + GROUPS - 1 to NAMED + HIDDEN + GROUPS - 2)) { n ->
            if (n < NAMED + HIDDEN) n else NAMED + HIDDEN + (n - NAMED - HIDDEN) / GROUP
        }
        val singles = people.unknown().filter { it.members.size == 1 }
        check(singles.size == NAMED + HIDDEN) { "${singles.size} single faces" }
        singles.forEachIndexed { n, group ->
            val hidden = n >= NAMED
            val name = if (hidden) "Hidden %02d".format(n - NAMED) else "Synthetic %03d".format(n)
            val person = PersonKey("native-" + group.id.anchor.localHex)
            people.edit(PeopleReviewAction.NameCluster(group.id, person, name))
            if (hidden) people.edit(PeopleReviewAction.SetPersonHidden(person, true))
        }
        check(unnamedSizes() == List(GROUPS) { GROUP }) { "unnamed groups ${unnamedSizes()}" }
    }

    /** The first "Add name" row gets its name, on any other way than its open page. */
    fun nameTheFirstGroup(name: String) {
        val face = people.home().unnamed.first().anchorUid
        val group = people.unknown().single { it.id.anchor.localHex == face }
        people.edit(PeopleReviewAction.NameCluster(group.id, PersonKey("native-$face"), name))
    }

    companion object {
        const val NAMED = 30
        const val HIDDEN = 24
        const val GROUPS = 12
        const val GROUP = 3
        const val PHOTOS = NAMED + HIDDEN + GROUPS * GROUP
    }
}
