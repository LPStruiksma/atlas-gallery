package nl.atlas.gallery

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featurecollections.AlbumActions
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featurepersistence.PeopleBackupRow
import nl.atlas.gallery.featuresearch.SearchHistoryState
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.searchHistoryStoreFor
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.FakeVideo
import nl.atlas.gallery.testkit.FakeVideos
import nl.atlas.gallery.testkit.keepPeople
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.robolectric.RuntimeEnvironment

/**
 * The real MainActivity over sixty invented pictures whose date, name and size orders all differ,
 * with the hands and eyes that a test of the sorted pages needs (SORT-1S, #177). The colour of a
 * picture goes round the wheel with its size, so an order can be seen on a render as well.
 */
internal abstract class SortedPagesDriver(pictures: List<FakePicture> = SIXTY, videos: List<FakeVideo> = emptyList(),
    startStop: String? = "SMALL") {
    protected val compose = createAndroidComposeRule<MainActivity>()
    protected val library = FakeMediaLibrary(pictures, startStop)
    protected val people = FakePeople()

    /** Vera was kept from an earlier list, on the first twelve pictures. */
    private val importedList = object : ExternalResource() {
        override fun before() {
            PeopleRepository(RuntimeEnvironment.getApplication()).use { store ->
                store.keepPeople(VERA.map {
                    PeopleBackupRow(it.toLong(), 77, "Vera", "/storage/emulated/0/Pictures/$HARBOUR/${name(it)}")
                })
            }
        }
    }

    /** The app keeps one search history per process: what the test before searched would stand under the field. */
    private val noRecentSearches = object : ExternalResource() {
        override fun before() {
            searchHistoryStoreFor(RuntimeEnvironment.getApplication()).update { SearchHistoryState() }
        }
    }

    @get:Rule(order = -2) val drain = DrainMainLooperRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(FakeVideos(videos))
        .around(people).around(importedList).around(noRecentSearches).around(compose)

    protected val model get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
    protected val prefs get() = RuntimeEnvironment.getApplication()
        .getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE)

    protected fun openSearch() {
        waitFor("the slab") { exists(hasTestTag("atlas-nav-search")) && ids().isNotEmpty() }
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("the search bar") { exists(hasTestTag("atlas-search-scope-library")) }
        compose.onNodeWithTag("atlas-search-scope-library").performClick()
        waitFor("the Search tab") { exists(hasTestTag(FIELD)) }
    }

    protected fun type(words: String) = compose.onNodeWithTag(FIELD).performTextInput(words)

    protected fun photosOnly() {
        compose.onNodeWithTag("atlas-search-kind-PHOTOS").performClick()
        waitFor("photos only") { model.rotation.searchSession?.facets?.kind == SearchMediaKind.PHOTOS }
    }

    protected fun searchHere(words: String) {
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the page's search field") { exists(hasTestTag(PAGE_FIELD)) }
        compose.onNodeWithTag(PAGE_FIELD).performTextInput(words)
    }

    protected fun openCollection(category: String, landed: SemanticsMatcher) {
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val card = hasTestTag("atlas-collections-category-$category")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
        compose.onNode(card).performSemanticsAction(SemanticsActions.OnClick) // it may stand behind the slab
        waitFor(category) { exists(landed) }
    }

    /** A folder of the phone, or with [made] an album made in Atlas. */
    protected fun openAlbum(folder: String, made: Boolean = false) {
        openCollection("albums", hasTestTag("atlas-album-grid"))
        val card = if (made) hasTestTag("atlas-list-album-card") and hasContentDescription(folder, substring = true)
            else hasTestTag("atlas-album-card") and hasText(folder, substring = true)
        waitFor("the card of $folder") {
            runCatching { compose.onNodeWithTag("atlas-album-grid").performScrollToNode(card) }.isSuccess
        }
        compose.onNode(card).performSemanticsAction(SemanticsActions.OnClick)
        waitFor(folder) { exists(hasTestTag("atlas-header-title") and hasText(folder)) && ids().isNotEmpty() }
    }

    /** The only album of the test: one from the test before would otherwise still be there. */
    protected fun makeAlbum(title: String, chosen: List<Int>) {
        runBlocking { model.collections.edit { all -> all.collections().forEach { all.deleteCollection(it.id) } } }
        val rows = model.publishedInventory.value.items.associateBy { it.id.toInt() }
        AlbumActions(model.collections, CoroutineScope(Dispatchers.Main), SelectionResultMessages())
            .create(title, { chosen.map(rows::getValue) })
    }

    protected fun openFromDetails(link: String, page: String, opened: Boolean = false) {
        // A photo opens above its details (#142); the button is there only for a photo that fills the screen.
        if (!opened && !exists(hasTestTag(link))) compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        waitFor("Details with $link") { exists(hasTestTag(link)) }
        // The people line comes last and moves the rows under it: a tap aimed before it lands beside the link.
        waitFor("the people line") {
            exists(hasTestTag("atlas-details-people")) || exists(hasTestTag("atlas-details-people-not-checked"))
        }
        compose.onNodeWithTag(link).performScrollTo().performClick()
        waitFor(page) { exists(hasTestTag(page)) }
    }

    protected fun openPhoto(id: Int, page: SemanticsMatcher? = null) {
        compose.onNode(tile(id).on(page), useUnmergedTree = true).performTouchInput { click() }
        waitFor("photo $id") { exists(hasTestTag("atlas-viewer")) }
    }

    protected fun pick(key: String, page: SemanticsMatcher? = null) {
        waitFor("the order line") { exists(hasTestTag("atlas-photos-sort").on(page)) }
        compose.onNode(hasTestTag("atlas-photos-sort").on(page)).performClick()
        waitFor("the order menu") { exists(hasTestTag("atlas-media-sort-$key")) }
        compose.onNodeWithTag("atlas-media-sort-$key").performClick()
        waitFor("the menu to close") { !exists(hasTestTag("atlas-photos-sort-menu")) }
    }

    protected fun flip(page: SemanticsMatcher? = null) {
        compose.onNode(hasTestTag("atlas-photos-sort-direction").on(page)).performClick()
    }

    /** Another key keeps the direction, as in Pictures: newest first becomes Z to A. */
    protected fun aToZ(page: SemanticsMatcher? = null) { pick("file_name", page); flip(page) }

    protected fun assertLine(text: String) {
        val said = compose.onNodeWithTag("atlas-photos-sort").fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].single()
        assertEquals("Sort: $text", said)
    }

    /** Waits until the grid shows [expected] from its first photo on, and stays so. */
    protected fun awaitGrid(what: String, expected: List<Int>, page: SemanticsMatcher? = null) {
        var steady = 0
        waitFor("$what: ${expected.take(12)}…", { "shown ${ids(page)}" }) {
            val shown = ids(page)
            steady = if (shown.size >= minOf(6, expected.size) && shown == expected.take(shown.size)) steady + 1 else 0
            steady >= 5
        }
    }

    /** The photos in the grid on screen, in reading order; [which] of them, all from one look at the screen. */
    protected fun ids(page: SemanticsMatcher? = null, which: (SemanticsNode) -> Boolean = { true }): List<Int> =
        compose.onAllNodes(TILE.on(page), useUnmergedTree = true).fetchSemanticsNodes().filter(which)
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            .map { TAG.matchEntire(it.config[SemanticsProperties.TestTag])!!.groupValues[1].toInt() }

    protected fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        frames(5)
    }

    /** Another look at the same page: the phone on its side, dark, or with larger text. */
    protected fun look(night: Boolean = false, font: Float = 1f, landscape: Boolean = false) {
        if (landscape) RuntimeEnvironment.setQualifiers("+w780dp-h360dp-land")
        if (night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(font)
        rotate()
    }

    protected fun rotate() {
        val before = model
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertTrue("the ViewModel outlives the Activity", before === model)
    }

    protected fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    protected fun waitFor(what: String, more: () -> String = { "" }, reached: () -> Boolean) {
        val until = System.nanoTime() + 30_000_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached: $what; ${more()}; on screen:\n" +
                compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE))
            frames(1)
        }
    }

    protected fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    protected companion object {
        const val HARBOUR = "ATLAS-Harbour"
        const val HILLS = "ATLAS-Hills"
        const val FIELD = "atlas-search-field"
        const val PAGE_FIELD = "atlas-scoped-search-field"
        /** Noon UTC, so that the hours below fall on whole days in every order. */
        const val NOW = 1_790_000_000_000L - 1_790_000_000_000L % 86_400_000L + 43_200_000L
        val BEACHES = (1..60).filter { it % 2 == 1 }
        val CLIFFS = (1..60).filter { it % 2 == 0 }
        val VERA = (1..12).toList()

        val SIXTY get() = (1..60).map { n ->
            FakePicture(name(n), "Pictures/${if (n <= 45) HARBOUR else HILLS}/", NOW - days(n) * 3_600_000L,
                color = android.graphics.Color.HSVToColor(floatArrayOf(n * 5f, 0.55f, 0.35f + n / 100f)))
        }

        // Three orders that have nothing to do with each other. The fake library's sizes grow with the id.
        fun days(n: Int) = n * 7L % 61L
        fun name(n: Int) = (if (n % 2 == 1) "beach" else "cliff") + "_%02d.png".format(n * 11 % 61)
        fun day(n: Int) = java.time.Instant.ofEpochMilli(NOW - days(n) * 3_600_000L)
            .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        fun newest(of: List<Int>) = of.sortedBy(::days)
        fun largest(of: List<Int>) = of.sortedDescending()
        fun names(of: List<Int>) = of.sortedBy(::name)
        fun shuffled(of: List<Int>, seed: Long) = sortMedia(of.map { n ->
            MediaRecord(id = n.toLong(), uri = "content://media/external/images/media/$n", name = name(n),
                relativePath = "", sizeBytes = 1L, takenAtMillis = 1L, isVideo = false)
        }, MediaSort(MediaSortKey.RANDOM, SortDirection.DESCENDING), seed).map { it.id.toInt() }

        val TAG = Regex("atlas-(?:timeline|grid|ratio)-media-(\\d+)(?:-photo)?")
        val TILE = SemanticsMatcher("a photo") { node ->
            TAG.matches(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
        }
        fun tile(id: Int) = SemanticsMatcher("photo $id") { node ->
            TAG.matchEntire(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())?.groupValues?.get(1) == "$id"
        }
        fun SemanticsMatcher.on(page: SemanticsMatcher?) = if (page == null) this else this and hasAnyAncestor(page)
        val FOLDER_PAGE = hasTestTag("atlas-details-folder-album")
        val DAY = hasTestTag("atlas-details-layer-day")
        val LIST = hasTestTag("atlas-details-list-album")
    }
}
