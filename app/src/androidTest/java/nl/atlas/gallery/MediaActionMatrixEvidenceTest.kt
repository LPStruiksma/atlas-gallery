package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featureorganization.AtlasBatchSelectionBar
import nl.atlas.gallery.featureorganization.BatchSelectionMode
import nl.atlas.gallery.featureorganization.BatchSelectionUiState
import nl.atlas.gallery.featureorganization.SELECTION_ADD_TO_ALBUM_TAG
import nl.atlas.gallery.featureorganization.SELECTION_REMOVE_FROM_ALBUM_TAG
import nl.atlas.gallery.featureorganization.SELECTION_REMOVE_FROM_PERSON_TAG
import nl.atlas.gallery.featureorganization.SamsungSelectionBottomBar
import nl.atlas.gallery.featureorganization.SelectionMoreAction
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * QUICK-1 (#1799): the per-context action matrix, rendered from the real selection
 * pill, Trash bar and viewer slab with invented media. Contexts: Pictures
 * (Search and Hidden hosts offer the same set), album, person page, Trash, viewer
 * photo and viewer video; one and many selected where it differs; light, dark
 * and 200% font; foreground and More.
 */
@RunWith(AndroidJUnit4::class)
class MediaActionMatrixEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private fun more(label: String, tag: String) = SelectionMoreAction(label, tag) {}

    private val contexts = listOf(
        "pictures" to listOf(
            more("Add to album", SELECTION_ADD_TO_ALBUM_TAG),
            more("Copy to folder", "atlas-selection-copy-to-album"),
            more("Move to folder", "atlas-selection-move-to-album"),
            more("Hide", "atlas-selection-hide")),
        "album" to listOf(
            more("Remove from album", SELECTION_REMOVE_FROM_ALBUM_TAG),
            more("Copy to folder", "atlas-selection-copy-to-album"),
            more("Move to folder", "atlas-selection-move-to-album"),
            more("Hide", "atlas-selection-hide")),
        // Search results and the Hidden view are hosted by the same MainActivity pill call
        // as Pictures; their own More lists (AI Edit for one photo, Hide/Unhide) are rendered.
        "search" to listOf(
            more("AI Edit", "atlas-selection-ai-edit"),
            more("Add to album", SELECTION_ADD_TO_ALBUM_TAG),
            more("Copy to folder", "atlas-selection-copy-to-album"),
            more("Move to folder", "atlas-selection-move-to-album"),
            more("Hide", "atlas-selection-hide")),
        "hidden" to listOf(
            more("Add to album", SELECTION_ADD_TO_ALBUM_TAG),
            more("Copy to folder", "atlas-selection-copy-to-album"),
            more("Move to folder", "atlas-selection-move-to-album"),
            more("Unhide", "atlas-selection-hide")),
        "person" to listOf(
            more("Remove from this person", SELECTION_REMOVE_FROM_PERSON_TAG),
            more("Add to album", SELECTION_ADD_TO_ALBUM_TAG),
            more("Copy to folder", "atlas-selection-copy-to-album"),
            more("Hide", "atlas-selection-hide"))
    )

    @Test fun pillContextsInBothThemesAndLargeFont() {
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var context by mutableStateOf(contexts[0])
        var count by mutableStateOf(1)
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasEvidenceHarness(dark = dark) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        SamsungSelectionBottomBar(
                            count = count, enabled = true, allFavourite = false,
                            onShare = {}, onTrash = {}, onFavourite = {},
                            moreActions = context.second)
                    }
                }
            }
        }
        for ((theme, scale) in listOf("light" to 1f, "dark" to 1f, "light-font200" to 2f,
                "dark-font200" to 2f)) {
            for (ctx in contexts) {
                for (n in listOf(1, 5)) {
                    compose.runOnIdle {
                        dark = theme.startsWith("dark"); fontScale = scale
                        context = ctx; count = n
                    }
                    compose.waitForIdle()
                    saveUiEvidence("quick-1-${ctx.first}-$n-$theme.png")
                    if (n == 5) {
                        compose.onNodeWithTag("atlas-selection-more").performClick()
                        compose.waitForNode(hasTestTag("atlas-selection-more-menu"))
                        compose.waitForIdle()
                        saveUiEvidence("quick-1-${ctx.first}-more-$theme.png")
                        compose.onNodeWithTag("atlas-selection-more").performClick()
                        compose.waitForIdle()
                    }
                }
            }
        }
    }

    @Test fun trashContextInBothThemesAndLargeFont() {
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasEvidenceHarness(dark = dark) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        AtlasBatchSelectionBar(
                            state = BatchSelectionUiState(3, 12, sourceCurrent = true,
                                mode = BatchSelectionMode.TRASH),
                            onExit = {}, onSelectAll = {}, onTrash = {}, onRestore = {})
                    }
                }
            }
        }
        for ((theme, scale) in listOf("light" to 1f, "dark" to 1f, "light-font200" to 2f,
                "dark-font200" to 2f)) {
            compose.runOnIdle { dark = theme.startsWith("dark"); fontScale = scale }
            compose.waitForIdle()
            saveUiEvidence("quick-1-trash-3-$theme.png")
        }
    }

    @Test fun viewerPhotoAndVideoInBothThemes() {
        // Real MediaStore rows (decodable PNG and a short clip), so the viewer loads them.
        val fixtures = V01Fixtures()
        fixtures.apply(object : org.junit.runners.model.Statement() {
            override fun evaluate() { viewerRenders(fixtures) }
        }, org.junit.runner.Description.EMPTY).evaluate()
    }

    private fun viewerRenders(fixtures: V01Fixtures) {
        var dark by mutableStateOf(false)
        var startPhoto by mutableStateOf(true)
        val context = androidx.test.platform.app.InstrumentationRegistry
            .getInstrumentation().targetContext
        fun record(uri: android.net.Uri, video: Boolean) = MediaRecord(
            android.content.ContentUris.parseId(uri), uri.toString(),
            if (video) "Fictional clip" else "Fictional photo", "Pictures/ATLAS-V01-785/", 100, 0,
            isVideo = video)
        val photo = record(fixtures.photos[0], false)
        val clip = record(fixtures.video, true)
        val items = listOf(photo, clip)
        compose.setContent {
            AtlasEvidenceHarness(edgeToEdge = true, dark = dark) {
                androidx.compose.runtime.key(startPhoto) {
                    GalleryViewer(items, if (startPhoto) photo.uri else clip.uri,
                        onEdit = { true }, onTrashed = {}, onBack = {})
                }
            }
        }
        for (theme in listOf("light", "dark")) {
            for (isPhoto in listOf(true, false)) {
                compose.runOnIdle { dark = theme == "dark"; startPhoto = isPhoto }
                compose.waitForNode(hasTestTag("atlas-viewer-action-slab"))
                compose.waitUntil(20_000L) {
                    compose.onAllNodes(androidx.compose.ui.test.hasText("Can\u2019t open photo"))
                        .fetchSemanticsNodes().isEmpty()
                }
                compose.waitForIdle()
                saveUiEvidence("quick-1-viewer-${if (isPhoto) "photo" else "video"}-$theme.png")
            }
        }
    }
}
