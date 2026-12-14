package nl.atlas.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.LocalAtlasHeaderCollapsed
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * EDITORIAL-0 (#2027): JVM renders (1080 x 2340, light and dark) of the shared header in the
 * Atlas Editorial look: the 52 sp ink headline with its count line and 1 dp rule, the year on
 * the headline's baseline, the 32 sp sub-screen headline, a long title that falls back to
 * 32 sp, the folded slim bar while scrolled, and 200 % text. Tiles are painted gradients at
 * the 4 dp photo-tile corner. Record only (app/build/outputs/roborazzi/); the emulator renders
 * are the Android proof.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class EditorialHeaderJvmScreenshotTest {
    private val menu = listOf(AtlasHeaderMenuItem("Select", "select") {})

    @Composable
    private fun SearchAction() = IconButton(onClick = {}) {
        Icon(Icons.Outlined.Search, contentDescription = "Search")
    }

    @Composable
    private fun Tiles(rows: Int = 3) {
        val palettes = listOf(
            listOf(Color(0xFF2F5D7C), Color(0xFFB9D3E0)), listOf(Color(0xFFC08A5B), Color(0xFFF1D9B5)),
            listOf(Color(0xFF3E6B48), Color(0xFFC9DDB0)), listOf(Color(0xFF6D5A7E), Color(0xFFE2C6D6)))
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            repeat(rows) { r ->
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf(1.4f, 0.75f, 1f).forEachIndexed { i, w ->
                        val p = palettes[(r + i) % palettes.size]
                        Canvas(Modifier.weight(w).height(108.dp)
                            .clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))) {
                            drawRect(Brush.linearGradient(p, Offset.Zero, Offset(size.width, size.height)))
                        }
                    }
                }
            }
        }
    }

    private fun render(name: String, content: @Composable () -> Unit) {
        val pair = jvmScreenshot(name) { Column(Modifier.statusBarsPadding()) { content() } }
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }

    /** Strategy split (#2027): every screen but the four landing pages keeps the slim header. */
    @Test fun slimHeaderKeepsTitleInTheBar() = render("editorial0-slim-pictures") {
        AtlasGalleryHeader("Pictures", subtitle = "1,204 photos and 31 videos", menuItems = menu,
            actions = { SearchAction() })
        Tiles()
    }

    @Test fun pageHeadlineWithCountAndRule() = render("editorial0-page-people") {
        AtlasGalleryHeader("People", subtitle = "38 people and 2 pets", onBack = {}, menuItems = menu,
            headline = AtlasHeadline.Page, actions = { SearchAction() })
        Tiles()
    }

    @Test fun pageHeadlineWithYearOnTheBaseline() = render("editorial0-page-month") {
        AtlasGalleryHeader("December", secondary = "2026", subtitle = "1,204 photos and 31 videos",
            menuItems = menu, headline = AtlasHeadline.Page)
        Tiles()
    }

    @Test fun subScreenHeadline() = render("editorial0-sub-hide-albums") {
        AtlasGalleryHeader("Hide albums", onBack = {}, headline = AtlasHeadline.Sub)
        Tiles()
    }

    @Test fun longPageTitleFallsBackToTheSubSize() = render("editorial0-page-long-title") {
        AtlasGalleryHeader("Summer on Santorini and Naxos", subtitle = "412 photos and 9 videos",
            onBack = {}, menuItems = menu, headline = AtlasHeadline.Page, actions = { SearchAction() })
        Tiles()
    }

    @Test fun foldedSlimBarWhileScrolled() = render("editorial0-folded") {
        CompositionLocalProvider(LocalAtlasHeaderCollapsed provides true) {
            AtlasGalleryHeader("People", subtitle = "38 people and 2 pets", onBack = {},
                menuItems = menu, headline = AtlasHeadline.Page, actions = { SearchAction() })
        }
        Tiles()
    }

    @Test fun pageHeadlineAtTwoHundredPercentText() = render("editorial0-page-200") {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 2f)) {
            AtlasGalleryHeader("People", subtitle = "38 people and 2 pets", onBack = {},
                menuItems = menu, headline = AtlasHeadline.Page, actions = { SearchAction() })
            Tiles(2)
        }
    }
}
