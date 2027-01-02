package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.captureWhole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * BRAND-V16 (#802): the real album detail through MainActivity at 200% font,
 * light and dark, with the synthetic three-photo ATLAS-Theme-Fixture album.
 * The 38/44 title, the plain "3 photos" count, Back and sort stay on screen.
 */
@RunWith(AndroidJUnit4::class)
class BrandV16AlbumDetailLightLargeFontEvidenceTest : BrandV16AlbumDetailEvidence(dark = false)

@RunWith(AndroidJUnit4::class)
class BrandV16AlbumDetailDarkLargeFontEvidenceTest : BrandV16AlbumDetailEvidence(dark = true)

abstract class BrandV16AlbumDetailEvidence(private val dark: Boolean) {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, 2f)).around(ThemeFixtures()).around(compose)

    private val mode = if (dark) "dark" else "light"

    @Test fun albumDetailAtLargeFont() {
        compose.openAlbumsSection()
        val fixtureAlbum = hasTestTag("atlas-album-card") and
            hasText("ATLAS-Theme-Fixture", substring = true)
        compose.bringAlbumCard(fixtureAlbum)
        // This is a detail-layout evidence test, not a hit-target test. At
        // 200% font the floating navigation pill can intercept a physical tap
        // on the card's centre and switch back to Pictures. Invoke the card's
        // accessible Open album action so the layout is actually captured.
        compose.onAllNodes(fixtureAlbum).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForNode(hasTestTag("atlas-header-title") and
            hasText("ATLAS-Theme-Fixture", substring = true))
        compose.waitForNode(hasTestTag("atlas-header-subtitle") and hasText(" photo", substring = true))
        compose.waitForIdle()
        compose.awaitWindowSettled()
        saveUiEvidence("brand-v16-802-album-detail-$mode-font200.png")
        compose.onNodeWithTag("atlas-header-back").assertIsDisplayed()
        compose.onNodeWithTag("atlas-photos-sort").assertIsDisplayed()
        val back = compose.onNodeWithTag("atlas-header-back").getUnclippedBoundsInRoot()
        // 48 dp target; bounds come back in float px (135 px at 450 dpi can read 47.999996 dp).
        assertTrue("back height ${back.height}", back.height.value >= 48f - 0.01f)
    }
}

private fun contrast(a: Color, b: Color): Double {
    val la = a.luminance() + 0.05
    val lb = b.luminance() + 0.05
    return (max(la, lb) / min(la, lb)).toDouble()
}
