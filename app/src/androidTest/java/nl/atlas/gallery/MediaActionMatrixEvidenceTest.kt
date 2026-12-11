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

    private fun media() = (0L..1L).map { index ->
        MediaRecord(index, "content://media/external/images/media/${index + 9300}",
            "Fictional frame ${index + 1}", "DCIM/ATLAS-TEST/", 100, index,
            isVideo = index == 1L)
    }

    @Test fun viewerPhotoAndVideoInBothThemes() {
        var dark by mutableStateOf(false)
        var startPhoto by mutableStateOf(true)
        val items = media()
        compose.setContent {
            AtlasEvidenceHarness(edgeToEdge = true, dark = dark) {
                androidx.compose.runtime.key(startPhoto) {
                    GalleryViewer(items, if (startPhoto) items[0].uri else items[1].uri,
                        onEdit = { true }, onTrashed = {}, onBack = {})
                }
            }
        }
        for (theme in listOf("light", "dark")) {
            for (photo in listOf(true, false)) {
                compose.runOnIdle { dark = theme == "dark"; startPhoto = photo }
                compose.waitForNode(hasTestTag("atlas-viewer-action-slab"))
                compose.waitForIdle()
                saveUiEvidence("quick-1-viewer-${if (photo) "photo" else "video"}-$theme.png")
            }
        }
    }
}
