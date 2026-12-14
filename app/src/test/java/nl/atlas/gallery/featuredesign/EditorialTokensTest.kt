package nl.atlas.gallery.featuredesign

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * EDITORIAL-0 (#2027): the Atlas Editorial look (docs/design/EDITORIAL.md) is folded into
 * the theme roles: paper ground, a rule role, 52 / 32 sp ink headlines and 4 dp photo tiles,
 * and every text role keeps 4.5:1 on paper and on black.
 */
class EditorialTokensTest {
    private val light = AtlasTokens.Colors.Light
    private val dark = AtlasTokens.Colors.Dark

    private fun contrast(a: Color, b: Color): Double {
        val x = a.luminance().toDouble()
        val y = b.luminance().toDouble()
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    @Test fun groundIsPaperInLightAndBlackInDarkAndTheViewerStaysBlack() {
        assertEquals(Color(0xFFFBFBF8), light.Ground)
        assertEquals(Color(0xFF000000), dark.Ground)
        assertEquals(Color(0xFF000000), light.ViewerGround)
        assertEquals(Color(0xFF000000), dark.ViewerGround)
        assertEquals(Color(0xFF000000), AtlasTokens.Colors.Viewer.Backdrop)
        // Every place the theme ground is read: background, the page colour and the bars' page.
        assertEquals(light.Ground, lightGalleryColors.background)
        assertEquals(light.Ground, lightGalleryColors.surfaceContainerLowest)
        assertEquals(light.Ground, AtlasTokens.Colors.Paper)
        assertEquals(light.Ground, AtlasTokens.Colors.Editorial.LightPaper)
    }

    @Test fun ruleIsAThemeRoleInBothThemes() {
        assertEquals(Color(0xFFE3E4EC), light.Rule)
        assertEquals(Color(0xFF24263A), dark.Rule)
        assertEquals(light.Rule, lightGalleryColors.outlineVariant)
        assertEquals(dark.Rule, darkGalleryColors.outlineVariant)
        assertEquals(light.Rule, AtlasTokens.Colors.Editorial.LightRule)
        assertEquals(dark.Rule, AtlasTokens.Colors.Editorial.DarkRule)
    }

    @Test fun photoTilesAndPortraitsHaveFourDpCorners() {
        val r = AtlasTokens.Radii
        listOf(r.PhotoTile, r.GridTile, r.Cover, r.CollectionStrip, r.PersonCover, AtlasSpace.CoverCorner)
            .forEach { assertEquals(4.dp, it) }
    }

    @Test fun headlinesAreFiftyTwoAndThirtyTwoSpInkWithTightTracking() {
        listOf(false to light.Ink, true to dark.Ink).forEach { (isDark, ink) ->
            val t = lapisTypography(isDark)
            assertEquals(52.sp, t.displayMedium.fontSize)
            assertEquals(54.sp, t.displayMedium.lineHeight)
            assertEquals(32.sp, t.headlineLarge.fontSize)
            assertEquals(36.sp, t.headlineLarge.lineHeight)
            listOf(t.displayMedium, t.headlineLarge).forEach { style ->
                assertEquals(ink, style.color)
                assertEquals((-0.045f).em, style.letterSpacing)
                assertEquals(androidx.compose.ui.text.font.FontWeight.Bold, style.fontWeight)
            }
        }
    }

    @Test fun aPageHeadlineFallsBackToTheSubSizeOnlyWhenItCannotFitOneLine() {
        assertTrue(headlineFitsPage(titleWidthPx = 500, availablePx = 960))
        assertTrue(headlineFitsPage(titleWidthPx = 960, availablePx = 960))
        assertFalse(headlineFitsPage(titleWidthPx = 961, availablePx = 960))
        assertFalse(headlineFitsPage(titleWidthPx = 10, availablePx = 0))
    }

    @Test fun aLandscapePhoneKeepsTheTitleInTheSlimBar() {
        assertTrue(atlasShortWindow(384))   // S24+ landscape, 1080 px at 450 dpi
        assertFalse(atlasShortWindow(832))  // S24+ portrait
        assertFalse(atlasShortWindow(0))    // unknown: keep the headline
    }

    /** Done 5: every text role on paper and on black, numbers printed for the PR. */
    @Test fun everyTextRoleMeetsFourPointFiveOnPaperAndOnBlack() {
        val rows = listOf(
            Triple("light", light.Ground, listOf("ink" to light.Ink, "ink-secondary" to light.InkSecondary,
                "brand-text" to light.BrandText, "primary" to lightGalleryColors.primary,
                "onSurfaceVariant" to lightGalleryColors.onSurfaceVariant)),
            Triple("dark", dark.Ground, listOf("ink" to dark.Ink, "ink-secondary" to dark.InkSecondary,
                "brand-text" to dark.BrandText, "primary" to darkGalleryColors.primary,
                "onSurfaceVariant" to darkGalleryColors.onSurfaceVariant))
        )
        rows.forEach { (theme, ground, roles) ->
            roles.forEach { (role, text) ->
                val c = contrast(text, ground)
                println("EDITORIAL-0 contrast $theme $role on ground: ${"%.2f".format(c)}:1")
                assertTrue("$theme $role on ground: $c", c >= 4.5)
            }
        }
        // The rule is a hairline, not text: it must stay visible yet quiet on its ground.
        assertTrue(contrast(light.Rule, light.Ground) in 1.1..2.0)
        assertTrue(contrast(dark.Rule, dark.Ground) in 1.1..2.0)
    }
}
