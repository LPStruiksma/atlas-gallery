package nl.atlas.gallery

import nl.atlas.gallery.testkit.tap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Calendar
import java.util.TimeZone
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.featuresearch.planSearchStart
import nl.atlas.gallery.featuresearch.searchWithFacets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * SEARCH-START (#1651) rendered proof: at rest, Search shows a People row
 * (ranked by accessible photo count) and one-tap shortcut chips planned by the
 * real planSearchStart from the catalogue. Tapping Screenshots applies a real
 * quick facet (results from the real searchWithFacets) shown as a removable
 * chip; removing it returns to the at-rest destinations. Names, faces and
 * photos are invented and drawn locally.
 */
@RunWith(AndroidJUnit4::class)
class SearchStartEvidenceTest {
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val people = listOf(
        SearchPerson("p1", "Susanne de Vries"), SearchPerson("p2", "Sam"),
        SearchPerson("p3", "Sophie"), SearchPerson("p4", "Daan"), SearchPerson("p5", "Noor"))
    // p5 has no accessible photos, so it must not appear in the People row.
    private val counts = mapOf("p1" to 42, "p2" to 7, "p3" to 19, "p4" to 3, "p5" to 0)

    private val now = System.currentTimeMillis()
    private fun yearsAgo(years: Int, hour: Int) = Calendar.getInstance(TimeZone.getDefault()).apply {
        timeInMillis = now; add(Calendar.YEAR, -years); set(Calendar.HOUR_OF_DAY, hour)
    }.timeInMillis

    // 16 invented items: camera photos, four screenshots, two videos, favourites,
    // and some from this month in earlier years.
    private val media = (1L..16L).map { id ->
        val screenshot = id % 4 == 0L
        MediaRecord(id, "content://synthetic/start/$id", "IMG_$id.jpg",
            if (screenshot) "Pictures/Screenshots/" else "DCIM/Camera/",
            sizeBytes = 500_000L * id, takenAtMillis = yearsAgo((id % 3).toInt() + 1, 12),
            isVideo = id == 5L || id == 11L,
            isFavorite = id % 5 == 0L, favoriteKnown = true)
    }

    @Test fun atRestDestinationsAndRemovableQuickFacet() {
        val plan = planSearchStart(media, now)
        assertTrue("planner offered no shortcuts", plan.available.isNotEmpty())
        var shown = -1
        var current = LocalSearchFacets()
        var dark by mutableStateOf(true)
        compose.setContent {
            var filters by remember { mutableStateOf(LocalSearchFacets()) }
            val results = remember(filters) {
                if (filters == LocalSearchFacets()) media
                else searchWithFacets(media, emptyList(), filters,
                    mediaVolumeOf = { it.volumeName },
                    largestFileFloorBytes = plan.largestFileFloorBytes)
            }
            shown = results.size
            current = filters
            AtlasGalleryTheme(dark = dark) {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = { AtlasGalleryNavigation(AtlasDestination.SEARCH, onSelect = {}) }
                ) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(top = 12.dp)) {
                        LocalSearchControls(
                            filters = filters, people = emptyList(),
                            history = EphemeralSearchHistory(emptyList(), "synthetic-grant"),
                            onlyTheseFacesAvailable = false,
                            onFiltersChange = { filters = it },
                            onSubmittedQuery = {},
                            onClearHistory = {},
                            currentPermissionEpoch = "synthetic-grant",
                            onSearchByFace = {}, onFindSimilar = {},
                            namedPeople = people,
                            personAvatar = { StartFace(it.key.hashCode().toLong()) },
                            hasResults = filters != LocalSearchFacets() && results.isNotEmpty(),
                            personPhotoCounts = counts,
                            quickMedia = plan.available,
                            onAllPeople = {}
                        )
                        if (filters != LocalSearchFacets()) {
                            LazyVerticalGrid(GridCells.Fixed(4),
                                contentPadding = PaddingValues(top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.testTag("evidence-results")) {
                                items(results, key = { it.id }) { StartPhoto(it) }
                            }
                        }
                    }
                }
            }
        }
        waitFor("atlas-search-start-people")
        waitFor("atlas-search-start-SCREENSHOTS")
        compose.runOnIdle {
            assertEquals("p5 (no photos) must be absent", 4,
                compose.onAllNodes(hasTestTag("atlas-search-start-person"), useUnmergedTree = true)
                    .fetchSemanticsNodes().size)
        }
        compose.waitForIdle()
        saveUiEvidence("search-start-1651-dark.png")
        dark = false
        compose.waitForIdle()
        saveUiEvidence("search-start-1651-light.png")
        dark = true
        compose.waitForIdle()

        compose.tap(hasTestTag("atlas-search-start-SCREENSHOTS"))
        waitFor("atlas-search-quick-facet-remove")
        compose.runOnIdle {
            assertEquals(SearchQuickFacet.SCREENSHOTS, current.quickFacet)
            assertEquals(4, shown)
        }
        compose.waitForIdle()
        saveUiEvidence("search-start-1651-facet.png")

        compose.tap(hasTestTag("atlas-search-quick-facet-remove"))
        compose.waitUntil(10_000L) { current == LocalSearchFacets() }
        waitFor("atlas-search-start-people")
    }

    private fun waitFor(tag: String) {
        try {
            compose.waitUntil(30_000L) {
                compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            val tree = runCatching { compose.onRoot().printToString() }.getOrDefault("?")
            throw AssertionError("Timed out waiting for $tag. Screen:\n$tree", e)
        }
    }
}

/** An invented photo tile; screenshots are pale, camera photos are scenes. */
@androidx.compose.runtime.Composable
private fun StartPhoto(record: MediaRecord) {
    val tones = listOf(0xFF4E7D6B, 0xFF3F6E8C, 0xFF8A6D3B, 0xFF6D5C8A)
    val tone = if (record.relativePath.contains("Screenshots")) 0xFFB0BEC5
        else tones[(record.id % tones.size).toInt()]
    Box(Modifier.aspectRatio(1f).background(Color(tone)))
}

/** A flat, invented face: backdrop, skin oval, two eyes. */
@androidx.compose.runtime.Composable
private fun StartFace(seed: Long) {
    val backdrops = listOf(0xFF5C6B73, 0xFF8D6E63, 0xFF4E7D6B, 0xFF6D5C8A)
    val skins = listOf(0xFFF1C9A5, 0xFFD9A47E, 0xFFB57B55, 0xFF8D5B3C)
    val i = Math.floorMod(seed, 4L).toInt()
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Color(backdrops[i]))
        val w = size.width
        val h = size.height
        drawOval(Color(skins[i]), Offset(w * 0.28f, h * 0.2f), Size(w * 0.44f, h * 0.56f))
        drawOval(Color(skins[i]), Offset(w * 0.12f, h * 0.78f), Size(w * 0.76f, h * 0.5f))
        drawCircle(Color(0xFF2B2B2B), w * 0.035f, Offset(w * 0.42f, h * 0.44f))
        drawCircle(Color(0xFF2B2B2B), w * 0.035f, Offset(w * 0.58f, h * 0.44f))
    }
}
