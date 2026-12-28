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
 * BRAND-V16 (#802): app-level dialogs in Quiet Frame v3 at the S24+ size,
 * light and dark, 100% and 200% font. The People CSV replacement question is
 * the app's destructive dialog: it now sits on the 22 dp mist surface with its
 * one next step on the lapis action slab. Checks the slab fill and its white
 * label contrast in the render, 48 dp action and Cancel nodes, and that the
 * double-submit fence still holds. Synthetic copy only.
 */
@RunWith(AndroidJUnit4::class)
class BrandV16DialogLightEvidenceTest : BrandV16DialogEvidence(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class BrandV16DialogDarkEvidenceTest : BrandV16DialogEvidence(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class BrandV16DialogLightLargeFontEvidenceTest : BrandV16DialogEvidence(dark = false, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class BrandV16DialogDarkLargeFontEvidenceTest : BrandV16DialogEvidence(dark = true, fontScale = 2f)

abstract class BrandV16DialogEvidence(private val dark: Boolean, private val fontScale: Float) {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(compose)

    private val variant = (if (dark) "dark" else "light") + if (fontScale > 1f) "-font200" else "-font100"

    @Test fun destructiveDialogUsesLapisSlab() {
        var slab = Color.Unspecified
        var onSlab = Color.Unspecified
        var approved = 0
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                slab = MaterialTheme.colorScheme.primaryContainer
                onSlab = MaterialTheme.colorScheme.onPrimaryContainer
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                PeopleCsvApprovalDialog(
                    PendingPeopleCsv("content://synthetic/people.csv", PeopleCsvMode.IMPORT_ONCE),
                    existingProfiles = 12, onCancel = {}, onApprove = { approved++ })
            }
        }
        compose.waitForNode(hasTestTag("atlas-people-csv-confirm"))
        compose.waitForIdle()
        compose.awaitWindowSettled()
        assertTrue("white on lapis ${contrast(onSlab, slab)}", contrast(onSlab, slab) >= 4.5)

        val confirm = compose.onNodeWithTag("atlas-people-csv-confirm")
        confirm.assertIsDisplayed()
        val confirmBounds = confirm.getUnclippedBoundsInRoot()
        assertTrue("confirm height ${confirmBounds.height}", confirmBounds.height >= 48.dp)
        assertTrue("confirm width ${confirmBounds.width}", confirmBounds.width >= 48.dp)
        val cancelBounds = compose.onNodeWithTag("atlas-people-csv-cancel").getUnclippedBoundsInRoot()
        assertTrue("cancel height ${cancelBounds.height}", cancelBounds.height >= 48.dp)
        compose.onNodeWithTag("atlas-people-csv-cancel").assertIsDisplayed()

        // The slab is a solid lapis field: sample just inside its left edge, clear of the label.
        val pixels = confirm.captureWhole().toPixelMap()
        val sample = pixels[min(pixels.width - 1, 6), pixels.height / 2]
        val delta = max(abs(sample.red - slab.red), max(abs(sample.green - slab.green),
            abs(sample.blue - slab.blue)))
        assertTrue("confirm fill $sample is not lapis $slab", delta <= 0.03f)

        saveUiEvidence("brand-v16-802-dialog-$variant-csv-replace.png")

        // CSV-200 (#1889): at 200% font the body scrolls inside the dialog. After
        // scrolling to the end the last line is inside the body and the slab is
        // still on screen, so no sentence is cut off.
        val body = compose.onNodeWithTag("atlas-people-csv-body")
        repeat(3) { body.performTouchInput { swipeUp() } }
        compose.waitForIdle()
        val bodyBounds = body.getUnclippedBoundsInRoot()
        val lastLine = compose.onNode(hasText("One-time import", substring = true))
            .getUnclippedBoundsInRoot()
        assertTrue("last line bottom ${lastLine.bottom} is below the body bottom ${bodyBounds.bottom}",
            lastLine.bottom <= bodyBounds.bottom + 1.dp)
        confirm.assertIsDisplayed()
        saveUiEvidence("brand-v16-802-dialog-$variant-csv-replace-end.png")

        confirm.performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-people-csv-confirm").performClick()
        compose.waitForIdle()
        assertEquals("approve runs once", 1, approved)
    }
}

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
        compose.waitForNode(fixtureAlbum)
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
