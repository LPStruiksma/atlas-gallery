package nl.atlas.gallery.featuredesign

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class One2PartsEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun portraitParts() {
        var dark by mutableStateOf(false)
        var scale by mutableFloatStateOf(1f)
        var rtl by mutableStateOf(false)
        var screen by mutableStateOf("sheet")
        var sort by mutableStateOf("Date created")
        var size by mutableStateOf("Large")
        var dates by mutableStateOf(true)
        var realShapes by mutableStateOf(false)
        var order by mutableStateOf(false)
        var partial by mutableStateOf(false)
        var message by mutableStateOf("Moved 12 synthetic photos to a very long album name without losing their original dates.")
        var action by mutableStateOf(false)
        var invoked = 0
        var dismissed = 0
        var dateChanges = 0
        var shapeChanges = 0
        var orderChanges = 0
        var compactReturns = 0
        var confirmations = 0
        var navigations = 0
        var searches = 0
        var moreActions = 0
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale),
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                AtlasGalleryTheme(dark = dark) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            val variant = when(screen) {
                                "page" -> AtlasHeaderVariant.Page
                                "task" -> AtlasHeaderVariant.Task
                                else -> AtlasHeaderVariant.Place
                            }
                            AtlasPageHeader(if (screen == "sheet") "Pictures" else "A long synthetic collection title",
                                variant, onNavigate = { navigations++ },
                                actions = listOf(AtlasHeaderAction("Search", Icons.Filled.Search) { searches++ }),
                                more = AtlasHeaderAction("More", Icons.Filled.MoreVert) { moreActions++ },
                                modifier = Modifier.testTag("fixture-page-header"))
                            if (screen == "pictures") TextButton(onClick = { screen = "sheet" },
                                modifier = Modifier.testTag("open-view")) { Text("Open View") }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                when(screen) {
                                    "empty" -> Text("No photos yet", Modifier.align(Alignment.Center))
                                    "loading" -> AtlasLoadingArc(0.5f, Modifier.align(Alignment.Center))
                                    "error" -> Text("Could not load photos", Modifier.align(Alignment.Center))
                                    else -> FixtureGrid(sort)
                                }
                                if (screen == "message" && message.isNotEmpty())
                                    AtlasMessage(message, if (action) AtlasMessageAction("Try again") { invoked++ } else null,
                                        Modifier.align(Alignment.BottomCenter).padding(6.dp))
                            }
                            AtlasGalleryNavigation(AtlasDestination.PHOTOS, {})
                        }
                        if (screen == "sheet") AtlasViewSheet(
                            sections = fixtureSections(sort, size, dates, realShapes, order, partial,
                                { sort = it }, { size = it; realShapes = false },
                                { dates = it; dateChanges++ }, { realShapes = it; shapeChanges++ },
                                { order = it; orderChanges++ }, { size = "Small"; realShapes = false; compactReturns++ },
                                { invoked++ }),
                            onDismiss = { screen = "pictures"; dismissed++ })
                        if (screen == "confirm") AtlasConfirm(
                            "Discard changes to a very long synthetic album name?",
                            "Your unsaved changes will be lost.", "Discard changes",
                            onConfirm = { confirmations++; screen = "pictures" },
                            onDismiss = { screen = "pictures"; dismissed++ })
                    }
                }
            }
        }
        fun shot(name: String) {
            compose.waitForIdle()
            saveUiEvidence("one2-$name.png")
        }
        fun scrollTo(tag: String) = compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        // The retained gallery navigation also exposes Search; scope to the header under test.
        fun headerAction(label: String) = compose.onNode(
            hasContentDescription(label) and hasAnyAncestor(hasTestTag("fixture-page-header")))
        var confirmTextHeight = 0.dp
        for (isDark in listOf(false, true)) {
            val theme = if (isDark) "dark" else "light"
            compose.runOnIdle {
                dark = isDark; scale = 1f; rtl = false; screen = "sheet"; sort = "Date created"
                partial = false; size = "Large"; dates = true; realShapes = false; order = false
            }
            compose.awaitThat("View sheet opened") { compose.onAllNodesWithTag("one2-view-close").fetchSemanticsNodes().isNotEmpty() }
            scrollTo("sort-Date created").assertIsSelected()
            shot("top-$theme")
            scrollTo("dates").assert(hasText("Show dates")).assertIsOn()
            scrollTo("real-shapes").assert(hasText("Real shapes, no cropping")).assertIsOff()
            shot("square-$theme")
            scrollTo("real-shapes").performClick()
            scrollTo("real-shapes").assertIsOn()
            scrollTo("size-Large").assertIsSelected()
            scrollTo("real-shapes")
            shot("shapes-$theme")
            scrollTo("real-shapes").performClick()
            scrollTo("real-shapes").assertIsOff()
            scrollTo("dates").performClick()
            scrollTo("dates").assertIsOff()
            shot("dates-off-$theme")
            scrollTo("dates").performClick()
            scrollTo("dates").assertIsOn()
            scrollTo("sort-File name").performClick() // accessibility action
            scrollTo("order-A to Z").assertIsSelected()
            scrollTo("order-Z to A").performClick()
            scrollTo("order-Z to A").assertIsSelected()
            shot("name-$theme")
            scrollTo("dates").assert(hasText("Timeline layout")).assertIsOn()
            scrollTo("dates").performClick()
            scrollTo("dates").assertIsOff()
            shot("timeline-off-$theme")
            scrollTo("dates").performClick()
            scrollTo("dates").assertIsOn()
            shot("timeline-on-$theme")
            scrollTo("sort-Size").performClick()
            scrollTo("order-Largest first").assertIsDisplayed()
            shot("size-$theme")
            scrollTo("sort-Random").performClick()
            scrollTo("shuffle").performClick()
            compose.onNodeWithTag("order-A to Z").assertDoesNotExist()
            shot("random-$theme")
            scrollTo("size-Original proportions").performClick()
            scrollTo("size-Original proportions").assertIsSelected()
            scrollTo("compact").assert(hasText("Return to small tiles"))
            shot("compact-$theme")
            scrollTo("compact").performClick()
            scrollTo("size-Small").assertIsSelected()
            compose.onNodeWithTag("compact").assertDoesNotExist()
            scrollTo("size-Years").performClick()
            scrollTo("size-Years").assertIsSelected()
            compose.onNodeWithTag("compact").assertDoesNotExist()
            scrollTo("dates").assertIsDisplayed()
            compose.onNodeWithTag("one2-view-close").assertIsDisplayed()
            shot("end-$theme")
            compose.runOnIdle { sort = "File name" }
            val ltrRow = scrollTo("sort-File name").getBoundsInRoot()
            val ltrClose = compose.onNodeWithTag("one2-view-close").getBoundsInRoot()
            assertTrue("LTR close sits at the end", ltrClose.left > ltrRow.left + (ltrRow.right - ltrRow.left) / 2)
            compose.runOnIdle { scale = 2f; rtl = true }
            val fontRow = scrollTo("sort-File name").assertIsSelected().getBoundsInRoot()
            val rtlClose = compose.onNodeWithTag("one2-view-close").getBoundsInRoot()
            // The sheet window must keep the caller's font scale and direction, not its own.
            assertTrue("200% row taller than 100% row: ${fontRow.height} vs ${ltrRow.height}", fontRow.height > ltrRow.height)
            assertTrue("RTL close sits at the start", rtlClose.right < fontRow.left + (fontRow.right - fontRow.left) / 2)
            shot("font-top-$theme")
            scrollTo("dates").assert(hasText("Timeline layout")).assertIsOn()
            shot("font-end-$theme")
            compose.onNodeWithTag("one2-view-close").performClick()
            compose.awaitThat("full sheet dismissed") { compose.onAllNodesWithTag("one2-view-close").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("open-view").assertIsDisplayed()
            compose.runOnIdle { partial = true }
            compose.onNodeWithTag("open-view").performClick()
            compose.awaitThat("partial sheet") { compose.onAllNodesWithTag("size-Original proportions").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("sort-Date created").assertDoesNotExist()
            scrollTo("size-Years")
            shot("single-$theme")
            // Actual Android Back dismisses the modal window, not a direct callback invocation.
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            compose.awaitThat("system Back dismissed sheet") { compose.onAllNodesWithTag("one2-view-close").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("open-view").assertIsDisplayed()
            for (font in listOf(1f, 2f)) {
                val prefix = if (font == 1f) "" else "font-"
                compose.runOnIdle { scale = font; rtl = false; screen = "message"; action = false; message = "Moved 12 synthetic photos to a very long album name without losing their original dates." }
                shot("${prefix}message-$theme")
            compose.runOnIdle { action = true; message = "Could not finish the synthetic operation." }
            compose.onNodeWithText("Try again").assertIsDisplayed().performClick()
            shot("${prefix}action-$theme")
            compose.runOnIdle { action = false; message = "Replacement result" }
            compose.onNodeWithText("Try again").assertDoesNotExist()
            shot("${prefix}replacement-$theme")
            compose.runOnIdle { message = ""; screen = "pictures" }
            compose.onNodeWithText("Replacement result").assertDoesNotExist()
            shot("${prefix}expired-$theme")
            compose.runOnIdle { screen = "confirm" }
            compose.awaitThat("confirm open") { compose.onAllNodesWithText("Discard changes").fetchSemanticsNodes().isNotEmpty() }
            val confirmText = compose.onNodeWithText("Your unsaved changes will be lost.").performScrollTo().assertIsDisplayed().getBoundsInRoot()
            if (font == 1f) confirmTextHeight = confirmText.height
            else assertTrue("200% dialog text taller than 100%: ${confirmText.height} vs $confirmTextHeight", confirmText.height > confirmTextHeight)
            compose.onNodeWithText("Discard changes").performScrollTo().assertIsDisplayed()
            shot("${prefix}confirm-$theme")
                compose.onNodeWithText("Cancel").performScrollTo().performClick()
                compose.awaitThat("cancel dismissed confirm") { compose.onAllNodesWithText("Discard changes").fetchSemanticsNodes().isEmpty() }
                compose.runOnIdle { screen = "confirm" }
                compose.awaitThat("confirm reopened") { compose.onAllNodesWithText("Discard changes").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Discard changes").performScrollTo().performClick()
                compose.awaitThat("primary dismissed confirm") { compose.onAllNodesWithText("Discard changes").fetchSemanticsNodes().isEmpty() }
                for (state in listOf("place", "page", "task")) {
                    compose.runOnIdle { screen = state }
                    shot("$prefix$state-$theme")
                    when (state) {
                        "place" -> {
                            headerAction("Back").assertDoesNotExist()
                            headerAction("Close").assertDoesNotExist()
                        }
                        "page" -> headerAction("Back").assertIsDisplayed().performClick()
                        "task" -> headerAction("Close").assertIsDisplayed().performClick()
                    }
                    headerAction("Search").assertIsDisplayed().performClick()
                    headerAction("More").assertIsDisplayed().performClick()
                }
            }
            for (state in listOf("empty", "loading", "error", "large")) {
                compose.runOnIdle { screen = state }
                shot("$state-$theme")
            }
        }
        compose.runOnIdle {
            assertEquals(6, invoked) // two shuffles, four message actions
            assertEquals(8, dismissed) // explicit close, system Back, two cancels per theme
            assertEquals(8, dateChanges)
            assertEquals(4, shapeChanges)
            assertEquals(2, orderChanges)
            assertEquals(2, compactReturns)
            assertEquals(4, confirmations)
            assertEquals(8, navigations)
            assertEquals(12, searches)
            assertEquals(12, moreActions)
        }
    }
}

@RunWith(AndroidJUnit4::class)
class One2PartsLandscapeEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain = RuleChain.outerRule(S24DisplayRule(landscape = true)).around(compose)

    @Test fun landscapeScrollEndpoints() {
        var dark by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                AtlasGalleryTheme(dark = dark) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            FixtureGrid("Date created")
                            AtlasViewSheet(fixtureSections("Date created", "Large", true, false, false, false,
                                {}, {}, {}, {}, {}, {}, {}), onDismiss = {})
                        }
                    }
                }
            }
        }
        compose.awaitThat("landscape sheet") { compose.onAllNodesWithTag("one2-view-close").fetchSemanticsNodes().isNotEmpty() }
        for (isDark in listOf(false,true)) {
            compose.runOnIdle { dark = isDark }
            val theme = if (isDark) "dark" else "light"
            val row = compose.onNodeWithTag("sort-Date created").performScrollTo().assertIsDisplayed().getBoundsInRoot()
            // 100% rows are 48 dp; a 200% row with 24 sp body text is taller.
            assertTrue("landscape sheet row at 200%: ${row.height}", row.height > 56.dp)
            saveUiEvidence("one2-land-top-$theme.png")
            compose.onNodeWithTag("dates").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("one2-view-close").assertIsDisplayed()
            saveUiEvidence("one2-land-end-$theme.png")
        }
    }
}

private fun fixtureSections(sort: String, size: String, dates: Boolean, realShapes: Boolean, ascending: Boolean, partial: Boolean,
    onSort: (String) -> Unit, onSize: (String) -> Unit, onDates: (Boolean) -> Unit,
    onShapes: (Boolean) -> Unit, onOrder: (Boolean) -> Unit, onCompact: () -> Unit, shuffle: () -> Unit): List<AtlasViewSection> = buildList {
    if (!partial) {
        add(AtlasViewSection("Sort by", listOf("Date created","Date modified","File name","Size","Random").map {
            AtlasViewChoice.Radio("sort-$it", it, it == sort) { onSort(it) }
        }))
        val order = when(sort) {
            "File name" -> listOf("A to Z","Z to A")
            "Size" -> listOf("Largest first","Smallest first")
            else -> listOf("Newest first","Oldest first")
        }
        if (sort == "Random") add(AtlasViewSection("Order", listOf(AtlasViewChoice.Command("shuffle","Shuffle again", onClick = shuffle))))
        else add(AtlasViewSection("Order", order.mapIndexed { i, label ->
            AtlasViewChoice.Radio("order-$label",label,ascending == (i == 1)) { onOrder(i == 1) }
        }))
    }
    add(AtlasViewSection("Tile size", listOf("Original proportions","Large","Medium","Small","Months","Years").map {
        AtlasViewChoice.Radio("size-$it",it,it == size) { onSize(it) }
    }))
    if (!partial) add(AtlasViewSection(null, buildList {
        // Synthetic caller state only: no claim about the production grid adapter.
        if (dates && size in listOf("Large", "Medium"))
            add(AtlasViewChoice.Toggle("real-shapes", "Real shapes, no cropping", realShapes, onShapes))
        if (size == "Original proportions")
            add(AtlasViewChoice.Command("compact", "Return to small tiles", onClick = onCompact))
        add(AtlasViewChoice.Toggle("dates",if(sort.startsWith("Date")) "Show dates" else "Timeline layout",dates,onDates))
    }))
}

@Composable
private fun FixtureGrid(sort: String) {
    val palettes = AtlasTokens.SyntheticArt.AlbumPalettes.flatten()
    val colors = if (sort == "Date created") palettes else palettes.reversed()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(5) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(4) { column ->
                    Box(Modifier.weight(1f).height(72.dp).background(colors[(row*4+column)%colors.size]))
                }
            }
        }
    }
}
