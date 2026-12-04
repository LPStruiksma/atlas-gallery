package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Assert.assertEquals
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
        var order by mutableStateOf(false)
        var partial by mutableStateOf(false)
        var message by mutableStateOf("Moved 12 synthetic photos to a very long album name without losing their original dates.")
        var action by mutableStateOf(false)
        var invoked = 0
        var dismissed = 0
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
                                variant, onNavigate = { dismissed++ },
                                actions = listOf(AtlasHeaderAction("Search", Icons.Filled.Search) {}),
                                more = AtlasHeaderAction("More", Icons.Filled.MoreVert) {})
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
                            sections = fixtureSections(sort, size, dates, order, partial,
                                { sort = it }, { size = it }, { dates = it }, { order = it }, { invoked++ }),
                            onDismiss = { screen = "pictures"; dismissed++ })
                        if (screen == "confirm") AtlasConfirm(
                            "Discard changes to a very long synthetic album name?",
                            "Your unsaved changes will be lost.", "Discard changes",
                            onConfirm = { invoked++; screen = "pictures" },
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
        for (isDark in listOf(false, true)) {
            val theme = if (isDark) "dark" else "light"
            compose.runOnIdle { dark = isDark; scale = 1f; rtl = false; screen = "sheet"; sort = "Date created"; partial = false }
            compose.awaitThat("View sheet opened") { compose.onAllNodesWithTag("one2-view-close").fetchSemanticsNodes().isNotEmpty() }
            scrollTo("sort-Date created").assertIsSelected()
            shot("top-$theme")
            scrollTo("sort-File name").performClick() // accessibility action
            scrollTo("order-A to Z").assertIsDisplayed()
            shot("name-$theme")
            scrollTo("sort-Size").performClick()
            scrollTo("order-Largest first").assertIsDisplayed()
            shot("size-$theme")
            scrollTo("sort-Random").performClick()
            scrollTo("shuffle").performClick()
            compose.onNodeWithTag("order-A to Z").assertDoesNotExist()
            shot("random-$theme")
            scrollTo("size-Original proportions").performClick()
            scrollTo("size-Original proportions").assertIsSelected()
            scrollTo("compact").assertIsDisplayed()
            scrollTo("size-Years").performClick()
            scrollTo("size-Years").assertIsSelected()
            compose.onNodeWithTag("compact").assertDoesNotExist()
            scrollTo("dates").assertIsDisplayed()
            compose.onNodeWithTag("one2-view-close").assertIsDisplayed()
            shot("end-$theme")
            compose.runOnIdle { scale = 2f; rtl = true; sort = "Date created" }
            scrollTo("sort-Date created")
            shot("font-top-$theme")
            scrollTo("dates")
            shot("font-end-$theme")
            compose.onNodeWithTag("one2-view-close").performClick()
            compose.runOnIdle { screen = "sheet"; partial = true }
            compose.awaitThat("partial sheet") { compose.onAllNodesWithTag("size-Original proportions").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("sort-Date created").assertDoesNotExist()
            scrollTo("size-Years")
            shot("single-$theme")
            compose.onNodeWithTag("one2-view-close").performClick()
            compose.runOnIdle { rtl = false; screen = "message"; action = false; message = "Moved 12 synthetic photos to a very long album name without losing their original dates." }
            shot("message-$theme")
            compose.runOnIdle { action = true; message = "Could not finish the synthetic operation." }
            compose.onNodeWithText("Try again").assertIsDisplayed().performClick()
            shot("action-$theme")
            compose.runOnIdle { action = false; message = "Replacement result" }
            compose.onNodeWithText("Try again").assertDoesNotExist()
            shot("replacement-$theme")
            compose.runOnIdle { message = ""; screen = "pictures" }
            compose.onNodeWithText("Replacement result").assertDoesNotExist()
            shot("expired-$theme")
            compose.runOnIdle { screen = "confirm" }
            compose.awaitThat("confirm open") { compose.onAllNodesWithText("Discard changes").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Discard changes").performScrollTo().assertIsDisplayed()
            shot("confirm-$theme")
            compose.onNodeWithText("Cancel").performScrollTo().performClick()
            for (state in listOf("place","page","task","empty","loading","error","large")) {
                compose.runOnIdle { screen = state }
                shot("$state-$theme")
            }
        }
        compose.runOnIdle { assertEquals(4, invoked); assertEquals(6, dismissed) }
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
                            AtlasViewSheet(fixtureSections("Date created", "Large", true, false, false,
                                {}, {}, {}, {}, {}), onDismiss = {})
                        }
                    }
                }
            }
        }
        compose.awaitThat("landscape sheet") { compose.onAllNodesWithTag("one2-view-close").fetchSemanticsNodes().isNotEmpty() }
        for (isDark in listOf(false,true)) {
            compose.runOnIdle { dark = isDark }
            val theme = if (isDark) "dark" else "light"
            compose.onNodeWithTag("sort-Date created").performScrollTo().assertIsDisplayed()
            saveUiEvidence("one2-land-top-$theme.png")
            compose.onNodeWithTag("dates").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("one2-view-close").assertIsDisplayed()
            saveUiEvidence("one2-land-end-$theme.png")
        }
    }
}

private fun fixtureSections(sort: String, size: String, dates: Boolean, ascending: Boolean, partial: Boolean,
    onSort: (String) -> Unit, onSize: (String) -> Unit, onDates: (Boolean) -> Unit,
    onOrder: (Boolean) -> Unit, shuffle: () -> Unit): List<AtlasViewSection> = buildList {
    if (!partial) {
        add(AtlasViewSection("Sort by", listOf("Date created","Date modified","File name","Size","Random").map {
            AtlasViewChoice.Radio("sort-$it", it, it == sort) { onSort(it) }
        }))
        val order = when(sort) {
            "File name" -> listOf("A to Z","Z to A")
            "Size" -> listOf("Largest first","Smallest first")
            else -> listOf("Newest first","Oldest first")
        }
        if (sort == "Random") add(AtlasViewSection("Order", listOf(AtlasViewChoice.Command("shuffle","Shuffle again",shuffle))))
        else add(AtlasViewSection("Order", order.mapIndexed { i, label ->
            AtlasViewChoice.Radio("order-$label",label,ascending == (i == 1)) { onOrder(i == 1) }
        }))
    }
    add(AtlasViewSection("Tile size", listOf("Original proportions","Large","Medium","Small","Months","Years").map {
        AtlasViewChoice.Radio("size-$it",it,it == size) { onSize(it) }
    }))
    if (!partial) add(AtlasViewSection(null, buildList {
        if (size in listOf("Original proportions", "Large", "Medium"))
            add(AtlasViewChoice.Command("compact", "Return to small tiles") { onSize("Small") })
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
