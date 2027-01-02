package nl.atlas.gallery

import android.os.SystemClock
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #2353 on the real MainActivity: the headline of Pictures, Albums and an album leaves with the
 * photos. At no distance is there more room under the header than at the top of the page.
 * Synthetic tiles only.
 */
abstract class HeadlineLeavesJourney(dark: Boolean, fontScale: Float) {
    private val look = (if (dark) "dark" else "light") + if (fontScale > 1f) "-font200" else ""
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark = dark, fontScale = fontScale))
        .around(PicturesTestStopRule("MEDIUM")) // Pictures as on a first start: rows per day. An album is in squares.
        .around(SyntheticHeaderFixtures(sizes = List(FIXTURES) { 120 to 90 },
            folderOf = { step -> if (step <= IN_ALBUM) ALBUM else "ATLAS-Shore-" + (step - IN_ALBUM + 1) / 2 }))
        .around(compose)

    @Test fun theHeadlineOfPicturesAlbumsAndAnAlbumLeavesWithThePhotos() {
        compose.awaitThat("Pictures", timeoutMs = 60_000L) { compose.exists(TILE) }
        // Other tests' photos can still arrive in pages: each page of them may move the rows.
        var seen = emptyList<String>()
        var since = SystemClock.uptimeMillis()
        compose.awaitThat("the same photos on the screen", timeoutMs = 180_000L) {
            val now = compose.onAllNodes(TILE).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
            if (now != seen) { seen = now; since = SystemClock.uptimeMillis() }
            SystemClock.uptimeMillis() - since >= 8_000L
        }
        compose.headlineLeaves("pictures", look, "atlas-ratio-gallery", TILE)

        compose.openAlbumsSection()
        val card = hasTestTag("atlas-album-card")
        val unsorted = hasTestTag("atlas-albums-unsorted")
        compose.awaitThat("the albums", timeoutMs = 60_000L) {
            compose.exists(unsorted and hasText("not in any album", substring = true))
        }
        // At 200 per cent the folders start below the first screen: your own albums and Unsorted come first.
        compose.headlineLeaves("albums", look, "atlas-album-grid", card or unsorted or
            hasTestTag("atlas-list-album-card") or hasTestTag("atlas-albums-new-album-card"))

        val album = card and hasText(ALBUM, substring = true)
        // At 200 per cent the card stands lower than the first screen.
        compose.onNodeWithTag("atlas-album-grid").performScrollToNode(album)
        compose.liftAboveNavPill(album, "atlas-album-grid")
        compose.tap(album) { compose.exists(hasTestTag("atlas-header-back")) }
        compose.awaitThat("the photos of the album", timeoutMs = 60_000L) { compose.exists(TILE) }
        compose.headlineLeaves("album", look, PHOTOS, TILE)
    }

    private companion object {
        const val ALBUM = "ATLAS-Summer-2353"
        const val IN_ALBUM = 60
        const val FIXTURES = 90
    }
}

@RunWith(AndroidJUnit4::class)
class HeadlineLeavesLightJourneyTest : HeadlineLeavesJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class HeadlineLeavesDarkJourneyTest : HeadlineLeavesJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class HeadlineLeavesLargeFontJourneyTest : HeadlineLeavesJourney(dark = false, fontScale = 2f)

/** #2353: the face, name and count of a person leave in the same way. Names and photos are invented. */
@RunWith(AndroidJUnit4::class)
class PersonHeaderLeavesTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val photos = (1L..60L).map { id ->
        MediaRecord(id, "content://synthetic/person/$id", "IMG_$id.jpg", "DCIM/Camera/", sizeBytes = 350_000L,
            takenAtMillis = 1_700_000_000_000L - id * 86_400_000L, isVideo = false,
            modifiedAtSeconds = 1_700_000_000L)
    }

    @Test fun theHeaderOfAPersonLeavesWithThePhotos() {
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasEvidenceHarness(dark = dark) {
                    PersonPageScreen(
                        ui = PersonPageUi("Sam Verbeek", photos, hidden = false, mayHide = true),
                        gridState = rememberLazyGridState(), catalogueEpoch = 1L, portrait = {},
                        onBack = {}, onOpen = {}, onDialog = {}, nameDialog = {}, mergePicker = {}, onHide = {},
                        selectedUris = null, onSelectionChange = {}, onRemoveSelected = null, confirmMerge = {},
                        sort = MediaSort.default, onSort = {}, onShuffle = {})
                }
            }
        }
        for (look in listOf("light", "dark", "light-font200")) {
            compose.runOnIdle { dark = look == "dark"; fontScale = if (look.endsWith("200")) 2f else 1f }
            compose.waitForIdle()
            compose.headlineLeaves("person", look, PHOTOS, TILE)
        }
    }
}

private const val PHOTOS = "atlas-timeline-grid"
private val MEDIA = Regex("atlas-(?:timeline|ratio)-media-\\d+(?:-photo)?")
private val TILE = SemanticsMatcher("a photo") { node ->
    MEDIA.matches(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
}

/** Scrolls the page to each distance, holds the room under its header against that at the top, and back. */
private fun ComposeTestRule.headlineLeaves(page: String, look: String, gridTag: String, photo: SemanticsMatcher) {
    fun places(matcher: SemanticsMatcher) = onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()
        .filter { it.layoutInfo.isPlaced }
        .map { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }
    /** From the lowest thing the header still shows to the first photo that is not behind it. */
    fun room(): Float {
        val shown = (places(hasTestTag("atlas-header")) + places(hasTestTag("atlas-photos-sort")) +
            places(hasTestTag("atlas-album-sort")) + places(hasTestTag("atlas-album-hero"))).maxOf { it.bottom }
        return places(photo).filter { it.bottom > shown }.minOf { it.top } - shown
    }
    val rest = room()
    val wrong = ArrayList<String>()
    var at = 0
    for (dp in listOf(0, 1, 60, 200, 0)) {
        val px = (dp - at) * density.density
        if (px != 0f) onNodeWithTag(gridTag).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) }
        val back = at > dp
        at = dp
        val state = "headline-2353-$page-$look-$dp"
        waitForIdle()
        awaitScreenStill(state)
        val now = room()
        if (now > rest + 2f) wrong += "$dp dp: $now px between the header and the photos, $rest px at the top"
        if (!back) saveUiEvidence("$state.png")
    }
    assertTrue("$page, $look\n" + wrong.joinToString("\n"), wrong.isEmpty())
}
