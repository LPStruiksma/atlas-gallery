package nl.atlas.gallery

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import java.time.LocalDateTime
import java.time.ZoneId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.SearchHistoryState
import nl.atlas.gallery.featuresearch.searchHistoryStoreFor
import nl.atlas.gallery.featurevisual.tags.store.VisualTagHook
import nl.atlas.gallery.testkit.ChangingMediaLibrary
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * YEARS-1 (#586): the real MainActivity with the app's own People store, grouping and host, and the
 * hands and eyes a test of a person through the years needs. Invented people; no model runs.
 *
 * Mila is on photos 1 to 20, four in each of [YEARS] and oldest first; Daan is on three of 2021.
 * Once People is open the clock never runs by itself: a playing Story and a text field's cursor
 * would keep it busy.
 */
internal abstract class PersonYearsDriver(
    pictures: List<ChangingPicture> = milaAndDaan(),
    private val facesOf: (Long) -> List<FakeFace> = { listOf(FakeFace(if (it <= MILAS) 0 else 1)) },
    tags: VisualTagHook? = null
) {
    protected val library = ChangingMediaLibrary(pictures)
    protected val people = FakePeople(tags)
    protected val compose = createAndroidComposeRule<MainActivity>()

    /** The app keeps one search history per process: what the test before searched would stand under the field. */
    private val noRecentSearches = object : ExternalResource() {
        override fun before() {
            searchHistoryStoreFor(RuntimeEnvironment.getApplication()).update { SearchHistoryState() }
        }
    }
    @get:Rule(order = -2) val drain = DrainMainLooperRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(noRecentSearches).around(compose)

    protected val vm get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
    protected val mila: PersonKey get() = people.review().names.entries.single { it.value == "Mila" }.key

    // ---- Steps ----------------------------------------------------------------

    /** People, with a group of each of these many faces named so. */
    protected fun openPeople(names: Map<Int, String> = mapOf(MILAS.toInt() to "Mila", DAANS to "Daan")) {
        waitFor("the slab") { exists("atlas-nav-albums") }
        peopleFollow()
        people.scanPhotos(library.pictures.associate { it.id to facesOf(it.id) })
        names.forEach { (faces, name) -> people.nameGroup(faces, name) }
        click("atlas-nav-albums")
        waitFor("Collections") { exists("atlas-collections-landing") }
        val card = hasTestTag("atlas-collections-category-people")
        settle()
        waitFor("the People card") {
            exists(card) || runCatching {
                compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
            }.isSuccess && exists(card)
        }
        click("atlas-collections-category-people")
        val first = names.values.first()
        waitFor("$first in People") { exists(person(first)) }
        settle()
        compose.mainClock.autoAdvance = false
    }

    protected fun openPerson(name: String, row: String = PERSON) {
        click(person(name, row))
        waitFor("the page of $name") { exists("atlas-person-page") && nodes(hasTestTag("atlas-person-name")).any { name in words(it) } }
        settle()
    }

    /** #1221: who is hidden or ignored, from Collections, Hidden. */
    protected fun openLeftOut(ignored: Boolean) {
        openHiddenPage()
        click(if (ignored) "atlas-ignored-people-open" else "atlas-hidden-people-open")
        settle()
    }

    protected fun openHiddenPage() {
        click("atlas-nav-albums")
        waitFor("Collections") { exists("atlas-collections-landing") }
        settle()
        // A list only scrolls with a running clock, as in openPeople.
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(hasTestTag("atlas-albums-hidden-row"))
        compose.mainClock.autoAdvance = false
        click("atlas-albums-hidden-row")
        waitFor("the page Hidden") { exists("atlas-hidden") }
        settle()
    }

    /** What a person's page has under ⋮. */
    protected fun choose(item: String) {
        openMenu()
        click(item)
        settle()
    }

    protected fun openMenu() {
        click("atlas-header-more")
        waitFor("the menu") { menu().isNotEmpty() }
        settle()
    }

    protected fun openYears() {
        waitFor("the row of the Story") { exists(ROW) }
        click(ROW)
        waitFor("the player") { exists(PLAYER) }
        settle()
    }

    protected fun click(tag: String) = click(hasTestTag(tag))
    protected fun click(what: SemanticsMatcher) {
        waitFor("something to tap: ${what.description}") { exists(what) }
        compose.onNode(what).performSemanticsAction(SemanticsActions.OnClick)
        frames(2)
    }

    protected fun type(tag: String, words: String) {
        compose.onNodeWithTag(tag).performTextInput(words)
        settle()
    }

    protected fun systemBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    protected fun turnThePhone() {
        compose.activityRule.scenario.recreate()
        settle()
    }

    private fun peopleFollow() =
        waitFor("People follows the library", { "${library.pictures.size} photos, handed over: ${people.publications()}" }) {
            people.follows(library.pictures.size)
        }

    /**
     * Another library from the start. The app is reading the first one by now, and would see the other
     * or not: so it gets through with that first, and then hears of the change.
     */
    protected fun startWith(pictures: List<ChangingPicture>) {
        peopleFollow()
        libraryIs(pictures)
    }

    /** The library as another app left it. */
    protected fun libraryIs(pictures: List<ChangingPicture>) {
        val epoch = vm.publishedInventory.value.epoch
        val served = people.epoch
        library.pictures = pictures
        compose.runOnUiThread { vm.refresh() }
        waitFor("the new library") { vm.publishedInventory.value.epoch != epoch }
        // It hears of it a moment later, and is still done with the library before it until then.
        waitFor("People follows it") { people.epoch != served && people.ready }
    }

    // ---- What is on screen ------------------------------------------------------

    /** The row of [name] in a list of people; its name may be drawn or said. */
    protected fun person(name: String, row: String = PERSON) = SemanticsMatcher("$name in a row $row") {
        it.config.getOrNull(SemanticsProperties.TestTag) == row && words(it).any { word -> Regex("\\b$name\\b") in word }
    }
    private fun words(node: SemanticsNode): List<String> = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::words)

    protected fun exists(tag: String) = exists(hasTestTag(tag))
    protected fun exists(what: SemanticsMatcher) = nodes(what).isNotEmpty()

    protected fun nodes(what: SemanticsMatcher): List<SemanticsNode> =
        compose.onAllNodes(what, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

    protected fun node(tag: String): SemanticsNode = nodes(hasTestTag(tag)).single()

    protected fun said(node: SemanticsNode): String =
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()

    /** The words of [tag], its own and those inside it. */
    protected fun text(tag: String): String = texts(node(tag)).joinToString(" ")
    private fun texts(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::texts)

    /** The tags of the open ⋮ menu, top to bottom. */
    protected fun menu(): List<String> = nodes(SemanticsMatcher("a menu item") {
        it.config.getOrNull(SemanticsProperties.TestTag) in MENU
    }).sortedBy { it.positionInRoot.y }.map { it.config[SemanticsProperties.TestTag] }

    /** What TalkBack says about the photo on screen. */
    protected fun photo(): String? = nodes(SemanticsMatcher("the photo of a Story") {
        said(it).matches(Regex("Mila, \\d{4},.*photo \\d+ of \\d+.*"))
    }).singleOrNull()?.let(::said)

    // ---- Time -------------------------------------------------------------------

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    protected fun settle() = frames(30)

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    protected fun waitFor(what: String, found: () -> String = { "" }, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; ${found()}; on screen: " +
                nodes(SemanticsMatcher("tagged") { it.config.getOrNull(SemanticsProperties.TestTag) != null })
                    .map { it.config[SemanticsProperties.TestTag] }.distinct())
            frames(2)
        }
    }

    companion object {
        const val PERSON = "atlas-native-person-album"
        const val HIDDEN = "atlas-people-hidden-person"
        const val IGNORED = "atlas-people-ignored-person"
        const val PLAYER = "atlas-story-years-strip"
        const val ROW = "atlas-person-years"
        const val MILAS = 20L
        const val DAANS = 3
        val YEARS = listOf(2018, 2020, 2022, 2024, 2026)
        private val MENU = setOf("atlas-person-select", "atlas-person-edit-name", "atlas-person-change-picture", "atlas-person-merge",
            "atlas-person-remove", "atlas-person-birth-date", "atlas-person-groups-open", "atlas-person-hide", "atlas-person-ignore")

        fun taken(year: Int, month: Int, day: Int): Long = LocalDateTime.of(year, month, day, 12, 0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        fun milaAndDaan(): List<ChangingPicture> = YEARS.flatMapIndexed { at, year ->
            (1..4).map { n -> ChangingPicture(at * 4L + n, "IMG_586_${year}_$n.png", "Pictures/ATLAS-Years/",
                taken(year, 3, n)) }
        } + (1..DAANS).map { n ->
            ChangingPicture(MILAS + n, "IMG_586_daan_$n.png", "Pictures/ATLAS-Years/", taken(2021, 5, n))
        }
    }
}
