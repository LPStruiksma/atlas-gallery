package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import nl.atlas.gallery.DrainMainLooperRule
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PeopleDiscoveryStatus
import nl.atlas.gallery.SearchPagesShell
import nl.atlas.gallery.SearchPagesShell.Page
import nl.atlas.gallery.ViewerPage
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleActionAvailability
import nl.atlas.gallery.namedRoster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** SAVED-1B (#578): the chip that leaves an album or a person out, in the search inside a page and on the Search tab. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ExcludeChipJvmTest {
    @get:Rule(order = -2) val drain = DrainMainLooperRule()
    @get:Rule val compose = createComposeRule()
    private val shell = SearchPagesShell()
    private var filters by mutableStateOf(LocalSearchFacets())

    private fun show(dark: Boolean = false, fontScale: Float = 1f, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun page(page: Page, dark: Boolean = false, fontScale: Float = 1f) {
        shell.page = page
        show(dark, fontScale) { shell.Content() }
    }

    private val field get() = compose.onNodeWithTag("atlas-scoped-search-field")
    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun await(what: String, condition: () -> Boolean) = try {
        compose.waitUntil(what, 10_000L, condition)
    } catch (timeout: Throwable) {
        throw AssertionError("$what; chips ${shell.search.facets}; on screen:\n" +
            compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE), timeout)
    }
    private fun pick(typed: String, chip: String) {
        field.performTextInput(typed)
        await("$chip offered") { exists(hasContentDescription("$chip, add as filter")) }
        compose.onNode(hasContentDescription("$chip, add as filter")).performScrollTo().performClick()
        await("$chip chosen") { exists(hasContentDescription(chip)) }
    }
    /** The words of [chip] open the choice, and [choice] is taken. */
    private fun choose(chip: String, choice: String) {
        compose.onNode(hasContentDescription(chip)).performScrollTo().performClick()
        await("the choice of $chip") { exists(hasTestTag("atlas-leave-out-menu")) }
        compose.onNode(hasText(choice)).performClick()
        compose.waitForIdle()
        assertFalse("the choice closes", exists(hasTestTag("atlas-leave-out-menu")))
    }
    private fun awaitPhotos(expected: List<MediaRecord>) {
        val tags = expected.map { "photo-${it.id}" }
        await("photos ${expected.map { it.id }}") {
            compose.onAllNodes(SemanticsMatcher("a photo tile") { node ->
                node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("photo-") == true
            }).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] } == tags
        }
    }
    private fun of(key: String) = shell.everybody.photoUris(key)!!

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage(JVM_SCREENSHOT_DIR.resolve("exclude-578-$name.png").path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test fun anAlbumOnPicturesTurnsBackAndGoes() {
        page(Page.PICTURES)
        compose.onNodeWithTag("atlas-search-expand").performClick()
        pick("harb", "Album Harbour")
        awaitPhotos(shell.harbour)
        frame("include-light")
        compose.onNode(hasContentDescription("Album Harbour")).performClick()
        await("the choice") { exists(hasTestTag("atlas-leave-out-menu")) }
        frame("menu-light")
        compose.onNode(hasText("Leave out")).performClick()
        awaitPhotos(shell.hills)
        assertTrue("the word says it", exists(hasText("Not Harbour")))
        assertTrue("TalkBack says it", exists(hasContentDescription("Album Harbour, left out")))
        frame("leave-out-light")
        choose("Album Harbour, left out", "Show only")
        awaitPhotos(shell.harbour)
        choose("Album Harbour", "Leave out")
        awaitPhotos(shell.hills)
        // The cross takes it away at once, and the page is as it was.
        compose.onNode(hasContentDescription("Album Harbour, left out, remove filter")).performClick()
        awaitPhotos(shell.library)
        assertEquals(LocalSearchFacets(), shell.search.facets)
    }

    @Test fun inTheBarUnderTheThumbOneOfTwoPeopleIsLeftOut() {
        page(Page.PICTURES)
        compose.runOnIdle { assertTrue(shell.bar.requestOpen()) }
        compose.waitForIdle()
        pick("ad", "Person Ada")
        pick("harb", "Album Harbour")
        choose("Person Ada", "Leave out")
        awaitPhotos(shell.harbour.filter { it.uri !in of("ada") })
        assertTrue("the bar stays open", shell.bar.open)
        choose("Person Ada, left out", "Remove")
        awaitPhotos(shell.harbour)
        choose("Album Harbour", "Remove")
        awaitPhotos(shell.library)
        pick("bo", "Person Bo")
        choose("Person Bo", "Leave out")
        awaitPhotos(shell.library.filter { it.uri !in of("bo") })
        pick("ad", "Person Ada")
        awaitPhotos(shell.library.filter { it.uri in of("ada") && it.uri !in of("bo") })
        frame("two-people-light")
    }

    /** People turned off: nobody's photos are known, so leaving Ada out may not show hers. */
    @Test fun somebodyWhosePhotosCannotBeReadIsNotShownWhenTurnedToLeaveOut() {
        val people = shell.everybody
        shell.named = ScopedNamedPeople(people.named, people.photoUris, awaitPhotoUris = { null })
        page(Page.PICTURES)
        compose.onNodeWithTag("atlas-search-expand").performClick()
        pick("ad", "Person Ada")
        await("none of Ada") { exists(hasText("No matching pictures")) }
        choose("Person Ada", "Leave out")
        repeat(30) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        Thread.sleep(200)
        await("nothing instead of everything") { exists(hasText("No matching pictures")) }
        awaitPhotos(emptyList())
        // And back to everything once she is no longer asked about.
        choose("Person Ada, left out", "Remove")
        awaitPhotos(shell.library)
    }

    /** The roster as the app makes it from the host's own status, before, while and after People is off. */
    @Test fun turningPeopleOffBringsNobodyBackWhoWasLeftOut() {
        val people = shell.everybody
        page(Page.PICTURES)
        compose.onNodeWithTag("atlas-search-expand").performClick()
        pick("ad", "Person Ada")
        choose("Person Ada", "Leave out")
        val withoutAda = shell.library.filter { it.uri !in of("ada") }
        awaitPhotos(withoutAda)
        val off = namedRoster(PeopleDiscoveryStatus(FaceDiscoveryUiState(FaceDiscoveryPhase.READY), "epoch",
            PeopleActionAvailability()))
        compose.runOnIdle { shell.named = ScopedNamedPeople(emptyList(), { null }, roster = off) }
        await("nothing instead of everything") { exists(hasText("No matching pictures")) }
        awaitPhotos(emptyList())
        assertTrue("the reason stays in sight", exists(hasText("Not Ada")))
        compose.runOnIdle { shell.named = people }
        awaitPhotos(withoutAda)
        choose("Person Ada, left out", "Remove")
        awaitPhotos(shell.library)
    }

    @Test fun aPersonFromAnImportOrADateHasNoChoice() {
        page(Page.PICTURES)
        compose.onNodeWithTag("atlas-search-expand").performClick()
        field.performTextInput("mila")
        await("Mila offered") { exists(hasContentDescription("Person Mila, add as filter")) }
        compose.onNode(hasContentDescription("Person Mila, add as filter")).performScrollTo().performClick()
        val chip = hasContentDescription("Person Mila, remove filter")
        await("Mila chosen") { exists(chip) }
        compose.onNode(chip).performClick()
        awaitPhotos(shell.library)
        assertFalse(exists(hasTestTag("atlas-leave-out-menu")))
    }

    @Test fun thePeopleTabFollowsAnAlbumLeftOut() {
        page(Page.PEOPLE)
        compose.onNodeWithTag("atlas-search-expand").performClick()
        pick("hill", "Album Hills")
        choose("Album Hills", "Leave out")
        await("who is anywhere but in Hills") { exists(hasText("Ada")) && !exists(hasText("Bo")) }
    }

    @Test fun everythingLeftOutInTheDark() {
        page(Page.PICTURES, dark = true)
        compose.onNodeWithTag("atlas-search-expand").performClick()
        pick("hill", "Album Hills")
        choose("Album Hills", "Leave out")
        frame("leave-out-dark")
        pick("harb", "Album Harbour")
        choose("Album Harbour", "Leave out")
        await("nothing is left") { exists(hasText("No matching pictures")) }
        frame("no-match-dark")
    }

    @Test fun atTwiceTheTextTheChipsWrap() {
        page(Page.PICTURES, fontScale = 2f)
        compose.onNodeWithTag("atlas-search-expand").performClick()
        pick("harb", "Album Harbour")
        pick("ad", "Person Ada")
        choose("Album Harbour", "Leave out")
        awaitPhotos(shell.hills.filter { it.uri in of("ada") })
        val screen = compose.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().boundsInRoot
        for (name in listOf("Album Harbour, left out", "Person Ada")) {
            val at = compose.onNode(hasContentDescription(name)).fetchSemanticsNode().boundsInRoot
            assertTrue("$name is on the page: $at of $screen", at.left >= 0f && at.right <= screen.right)
        }
        frame("font200-light")
    }

    /** A move into the folder that is left out takes the photo out of the viewer's pages, as it does from the list. */
    @Test fun theViewersPagesFollow() {
        val page = ViewerPage(searches = listOf(LocalSearchFacets(excludedAlbumLocations =
            setOf(SearchAlbumLocation("external", SearchPagesShell.HILLS)))))
        assertTrue(page.holds(shell.harbour[0]))
        assertFalse(page.holds(shell.harbour[0].copy(relativePath = SearchPagesShell.HILLS)))
    }

    @Test fun theSearchTabTurnsThemToo() {
        filters = LocalSearchFacets(nativePersonKeys = setOf("ada", "bo"),
            albumLocations = setOf(SearchAlbumLocation("external_primary", "Pictures/Beach/")))
        var named by mutableStateOf(listOf(SearchPerson("ada", "Ada"), SearchPerson("bo", "Bo")))
        show { Column { LocalSearchControls(filters = filters, people = emptyList(), history = EphemeralSearchHistory(),
            onlyTheseFacesAvailable = false, onFiltersChange = { filters = it }, onSubmittedQuery = {},
            onClearHistory = {}, namedPeople = named, hasResults = true, onSaveAsLivingAlbum = {}) } }
        choose("Person Bo", "Leave out")
        choose("Album Beach", "Leave out")
        val out = LocalSearchFacets(nativePersonKeys = setOf("ada"), excludedNativePersonKeys = setOf("bo"),
            excludedAlbumLocations = setOf(SearchAlbumLocation("external_primary", "Pictures/Beach/")))
        assertEquals(out, filters)
        assertTrue(exists(hasText("Not Bo")) && exists(hasText("Not Beach")))
        frame("search-tab-light")
        // A scan takes the names away for a moment; what is missing keeps its reason in sight.
        compose.runOnIdle { named = emptyList() }
        compose.waitForIdle()
        assertTrue(exists(hasText("Not Bo")))
        compose.runOnIdle { named = listOf(SearchPerson("ada", "Ada"), SearchPerson("bo", "Bo")) }
        compose.onNode(hasContentDescription("Person Bo, left out, remove filter")).performScrollTo().performClick()
        compose.onNodeWithTag("atlas-search-albums-clear").performClick()
        compose.waitForIdle()
        assertEquals(LocalSearchFacets(nativePersonKeys = setOf("ada")), filters)
    }
}
