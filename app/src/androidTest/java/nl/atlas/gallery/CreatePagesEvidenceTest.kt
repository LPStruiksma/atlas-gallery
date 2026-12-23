package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurecreate.CollagePage
import nl.atlas.gallery.featurecreate.CreateTestHooks
import nl.atlas.gallery.featurecreate.GifPage
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #1596 CREATE-1 pages on S24+ (1080 × 2340) in dark at 100 % and light and dark
 * at 200 % font: the real Collage and GIF pages on invented scenes
 * ([CreateFixtures]), plus the not-enough-space line at 200 %. The journey in
 * [CreateCollageGifJourneyTest] covers light 100 % in the real Activity.
 */
@RunWith(AndroidJUnit4::class)
class CreatePagesDark100EvidenceTest : CreatePagesEvidence(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class CreatePagesLight200EvidenceTest : CreatePagesEvidence(dark = false, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class CreatePagesDark200EvidenceTest : CreatePagesEvidence(dark = true, fontScale = 2f)

abstract class CreatePagesEvidence(private val dark: Boolean, private val fontScale: Float) {
    private val fixtures = CreateFixtures(12)
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    private val suffix get() = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    @Test fun collagePageAndNoSpace() {
        val photos = fixtures.records().take(4)
        compose.setContent {
            Design6SystemBars(dark)
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    CollagePage(photos, onBack = {}, onSaved = {}, onFreeUpSpace = {})
                }
            }
        }
        compose.awaitThat("decoded photos drawn", 60_000L) {
            compose.onAllNodes(hasTestTag("atlas-create-photo"), useUnmergedTree = true).fetchSemanticsNodes().size >= 4 + 4 * 4
        }
        saveUiEvidence("create-1596-collage-$suffix.png") { compose.waitForIdle() }

        if (fontScale > 1f) {
            CreateTestHooks.freeBytesOverride = 1L * 1024 * 1024
            compose.onNodeWithTag("atlas-create-save").performClick()
            compose.awaitThat("Free up space", 60_000L) { compose.exists(hasTestTag("atlas-create-free-space")) }
            saveUiEvidence("create-1596-no-space-$suffix.png") { compose.waitForIdle() }
        }
    }

    @Test fun gifPage() {
        val photos = fixtures.records()
        compose.setContent {
            Design6SystemBars(dark)
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    GifPage(photos, onBack = {}, onSaved = {}, onFreeUpSpace = {})
                }
            }
        }
        compose.awaitThat("decoded photos drawn", 60_000L) {
            compose.onAllNodes(hasTestTag("atlas-create-photo"), useUnmergedTree = true).fetchSemanticsNodes().size >= 1 + 6
        }
        saveUiEvidence("create-1596-gif-$suffix.png") { compose.waitForIdle() }
    }

}
