package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.CollectionSourceState
import nl.atlas.gallery.featuredesign.CollectionsLanding
import nl.atlas.gallery.featuredesign.CollectionsLoadView
import nl.atlas.gallery.featuredesign.collectionsLoadView
import nl.atlas.gallery.testkit.sampleOnFrames
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * COLL-LOAD-1 (#1798): the Collections landing never shows the page-wide
 * "Could not load collections" for one late or failed source. Synthetic
 * members and flat-colour previews only; no MediaStore or personal media.
 */
@RunWith(AndroidJUnit4::class)
class CollectionsLoadStatesEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(compose)

    private fun image(id: Long) = MediaRecord(id = id, uri = "content://atlas/synthetic/$id",
        name = "synthetic-$id", relativePath = "Pictures/Synthetic/",
        sizeBytes = 1024, takenAtMillis = 1000L * id, isVideo = false,
        widthPixels = 800, heightPixels = 1200)

    private val swatches = listOf(Color(0xFF6B7F99), Color(0xFFB59A7A), Color(0xFF7FA38C),
        Color(0xFF9C7FA3))

    @Test fun oneSourceLateOrFailedNeverFailsTheWholePage() {
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var view by mutableStateOf(CollectionsLoadView(CollectionLoad.READY,
            CollectionSourceState.READY, CollectionSourceState.READY))
        val retries = mutableListOf<Unit>()
        val person = CollectionLandingMember("Synthetic Ada", "Person", "12 photos",
            "1 Jan 2001", (1L..4L).map(::image), onOpen = {})
        val album = CollectionLandingMember("Synthetic trip", "Album", "40 items",
            "2 Jan 2001", (5L..8L).map(::image), onOpen = {})
        compose.setContent {
            Design6SystemBars(dark)
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides
                Density(density.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                            val v = view
                            // The host only passes members its ready sources produced.
                            val members = buildList {
                                if (v.people == CollectionSourceState.READY) add(person)
                                if (v.albums == CollectionSourceState.READY) add(album)
                            }
                            CollectionsLanding(
                                members = members, access = CollectionAccess.FULL,
                                load = v.page, listState = rememberLazyListState(),
                                onCategory = {}, onSettings = {}, onPhotoDna = {},
                                onHideAlbums = {}, onRetry = { retries += Unit },
                                albumsState = v.albums, peopleState = v.people
                            ) { record, modifier ->
                                Box(modifier.background(swatches[(record.id % 4).toInt()]))
                            }
                        }
                    }
                }
            }
        }
        fun show(state: CollectionsLoadView, name: String) {
            compose.runOnIdle { view = state }
            compose.waitForIdle()
            compose.onNodeWithText("Could not load collections").let {
                if (state.page == CollectionLoad.FAILED) it.assertIsDisplayed()
                else it.assertDoesNotExist()
            }
            sampleOnFrames(frames = 3) { }
            saveUiEvidence("$name.png")
        }
        val ready = CollectionSourceState.READY
        val loading = CollectionSourceState.LOADING
        val failed = CollectionSourceState.FAILED
        for (theme in listOf(false, true)) {
            val mode = if (theme) "dark" else "light"
            compose.runOnIdle { dark = theme; fontScale = 1f }
            show(collectionsLoadView(CollectionLoad.READY, ready, ready, ready),
                "1798-collections-ready-$mode")
            // People roster moved on during a scan: albums show, People waits.
            show(collectionsLoadView(CollectionLoad.READY, ready, ready, loading),
                "1798-collections-people-stale-$mode")
            compose.onNodeWithText("Synthetic trip").assertIsDisplayed()
            compose.onNodeWithTag("atlas-collections-source-loading-people").assertIsDisplayed()
            show(collectionsLoadView(CollectionLoad.READY, failed, ready, ready),
                "1798-collections-albums-failed-$mode")
            compose.onNodeWithText("Synthetic Ada").assertIsDisplayed()
            compose.onNodeWithText("Albums could not load").assertIsDisplayed()
            show(collectionsLoadView(CollectionLoad.READY, failed, ready, failed),
                "1798-collections-all-failed-$mode")
        }
        compose.runOnIdle { dark = false; fontScale = 2f }
        show(collectionsLoadView(CollectionLoad.READY, ready, ready, failed),
            "1798-collections-people-failed-font200-light")
        compose.onNodeWithText("People could not load").assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle { assertEquals(1, retries.size) }
    }
}
