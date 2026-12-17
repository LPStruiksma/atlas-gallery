package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.abs
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.testkit.ConfigurationRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.navigationSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * BRAND-L4 (#657, #413): S24+ full-device proof of the Lapis slab: Pictures,
 * Collections and the search sphere stay in ONE centred slab at 100, 130 and
 * 200 % font in both themes; every target is at least 48 dp and no two
 * overlap; each label stays inside its own pill; People keeps Collections
 * current (it is a Collections section, not a place).
 */
@RunWith(AndroidJUnit4::class)
class NavigationFontScaleEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val targets = listOf("photos", "albums", "search")

    @Test fun peopleRouteKeepsCollectionsCurrent() {
        assertEquals(AtlasDestination.ALBUMS, navigationSelection(AtlasDestination.PEOPLE))
        listOf(AtlasDestination.PHOTOS, AtlasDestination.ALBUMS, AtlasDestination.SEARCH)
            .forEach { assertEquals(it, navigationSelection(it)) }
    }

    @Test fun slabKeepsThreeSeparateTargetsInOneCentredSlabAt100130And200PercentInBothThemes() {
        var fontScale by mutableFloatStateOf(1f)
        var dark by mutableStateOf(false)
        var selected by mutableStateOf(AtlasDestination.PHOTOS)
        var minTargetPx = 0f
        var screenWidthPx = 0f
        compose.setContent {
            val density = LocalDensity.current
            minTargetPx = with(density) { AtlasTokens.Spacing.MinimumTarget.toPx() }
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Box(Modifier.fillMaxSize().onSizeChanged { screenWidthPx = it.width.toFloat() }) {
                        AtlasGalleryNavigation(
                            selected = selected,
                            onSelect = {},
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }
            }
        }

        for (themeDark in listOf(false, true)) {
            for ((scale, suffix, choice) in listOf(
                Triple(1f, "100", AtlasDestination.PHOTOS),
                Triple(1.3f, "130", AtlasDestination.PHOTOS),
                Triple(2f, "200", AtlasDestination.PHOTOS),
                Triple(2f, "200", AtlasDestination.ALBUMS),
                Triple(2f, "200", AtlasDestination.PEOPLE),
                Triple(2f, "200", AtlasDestination.SEARCH)
            )) {
                compose.runOnIdle { dark = themeDark; fontScale = scale; selected = choice }
                compose.waitForIdle()
                val current = navigationSelection(choice).name.lowercase()
                for (name in targets) {
                    val tab = compose.onNodeWithTag("atlas-nav-$name", useUnmergedTree = true)
                    if (name == current) tab.assertIsSelected() else tab.assertIsNotSelected()
                }
                compose.onNodeWithTag("atlas-nav-people", useUnmergedTree = true).assertDoesNotExist()
                val where = "at $suffix% ${if (themeDark) "dark" else "light"} with $choice"
                val slab = compose.onNodeWithTag("atlas-nav-pill", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                // Short and centred: equal margins left and right, inside the screen.
                assertTrue("slab off-centre $where: $slab in $screenWidthPx",
                    abs(slab.left - (screenWidthPx - slab.right)) <= 2f)
                assertTrue("slab escapes screen $where", slab.left >= 0f && slab.right <= screenWidthPx)
                val boxes = targets.map { name ->
                    val box = compose.onNodeWithTag("atlas-nav-$name", useUnmergedTree = true)
                        .fetchSemanticsNode().boundsInRoot
                    assertContained("target $name $where", slab, box)
                    assertTrue("target $name under 48 dp $where: $box",
                        box.width >= minTargetPx - 1f && box.height >= minTargetPx - 1f)
                    box
                }
                for (i in boxes.indices) for (j in i + 1 until boxes.size) {
                    val overlap = boxes[i].intersect(boxes[j])
                    assertTrue("targets ${targets[i]} and ${targets[j]} overlap $where",
                        overlap.width <= 0.5f || overlap.height <= 0.5f)
                }
                for ((name, box) in targets.zip(boxes).take(2)) {
                    val label = compose.onNodeWithTag("atlas-nav-label-$name",
                        useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    assertContained("label $name inside its pill $where", box, label)
                }
                val state = if (choice == AtlasDestination.PHOTOS) "" else "-" + choice.name.lowercase()
                saveUiEvidence("nav-413-font$suffix$state-${if (themeDark) "dark" else "light"}.png")
            }
        }
    }

    @Test fun narrowSubtitleWrapsAt200InBothHeaderStyles() {
        var fontScale by mutableFloatStateOf(1f)
        var headline by mutableStateOf(AtlasHeadline.Slim)
        var dark by mutableStateOf(false)
        val count = "30 photos & videos"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Box(Modifier.width(180.dp)) {
                        AtlasGalleryHeader(title = "Pictures", subtitle = count, headline = headline)
                    }
                }
            }
        }
        val subtitle = compose.onNodeWithTag("atlas-header-subtitle", useUnmergedTree = true)
        for (candidate in listOf(AtlasHeadline.Slim, AtlasHeadline.Page)) {
            for (darkTheme in listOf(false, true)) {
                compose.runOnIdle { headline = candidate; dark = darkTheme; fontScale = 1f }
                subtitle.assertSubtitleLayout("100% $candidate", requireComplete = false).also {
                    assertEquals("compact subtitle line count for $candidate", 1, it.lineCount)
                }
                compose.runOnIdle { fontScale = 2f }
                subtitle.assertSubtitleLayout("200% $candidate", requireComplete = true).also {
                    assertEquals("constrained subtitle must wrap for $candidate", 2, it.lineCount)
                }
            }
        }
    }

    private fun assertContained(what: String, parent: Rect, child: Rect) {
        val tolerance = 1f
        assertTrue("$what escapes bounds: parent=$parent child=$child",
            child.left >= parent.left - tolerance &&
                child.top >= parent.top - tolerance &&
                child.right <= parent.right + tolerance &&
                child.bottom <= parent.bottom + tolerance)
    }
}



/** Navigates real MainActivity destinations; no dummy Search or Collections subtitle. */
@RunWith(AndroidJUnit4::class)
class HeaderSubtitleNavigationEvidenceTest {
    private val configuration = ConfigurationRule()
    private val fixtures = SyntheticHeaderFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(configuration).around(fixtures).around(compose)

    private val subtitle = hasTestTag("atlas-header-subtitle")
    private val photos = hasTestTag("atlas-nav-photos")
    private val collections = hasTestTag("atlas-nav-albums")
    private val search = hasTestTag("atlas-nav-search")
    private val searchField = hasTestTag("atlas-search-field")
    private val collectionPage = hasTestTag("atlas-collections-landing")
    private val photoCount = subtitle and hasText("photos & videos", substring = true)

    @Test fun lightSubtitleAndDestinations() = capture(dark = false)

    @Test fun darkSubtitleAndDestinations() = capture(dark = true)

    private fun capture(dark: Boolean) {
        configuration.night(dark)
        val theme = if (dark) "dark" else "light"
        for (scale in listOf(1f, 2f)) {
            configuration.fontScale(scale)
            compose.awaitThat("Gallery configuration is $theme at font scale $scale", 60_000L) {
                val current = compose.activity.resources.configuration
                current.fontScale == scale && current.isNightMode() == dark
            }
            compose.awaitWindowSettled()
            compose.tap(photos) { compose.exists(photoCount, useUnmergedTree = true) }
            compose.onNode(photoCount, useUnmergedTree = true)
                .assertSubtitleLayout("Pictures $theme at scale $scale", requireComplete = scale == 2f).also {
                    assertTrue("Unexpected Pictures line count: ${it.lineCount}", it.lineCount <= if (scale == 2f) 2 else 1)
                }
            if (scale == 2f) saveUiEvidence("header-Pictures-font200-$theme.png")

            compose.tap(collections) { compose.exists(collectionPage) }
            compose.onNodeWithTag("atlas-header-title").assertIsDisplayed()
            // The real Collections landing has a headline, not a count subtitle.
            compose.onNode(subtitle, useUnmergedTree = true).assertDoesNotExist()
            if (scale == 2f) saveUiEvidence("header-Collections-font200-$theme.png")

            compose.tap(search) { compose.exists(searchField) }
            compose.onNode(searchField).assertIsDisplayed()
            // Search owns the top surface; do not make a hidden Gallery subtitle reappear.
            compose.onNode(subtitle, useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("atlas-header").assertDoesNotExist()
            if (scale == 2f) saveUiEvidence("header-Search-font200-$theme.png")
        }

        // A short landscape window folds the Editorial block (it never grows
        // a second title). Keep the real Collections route as the check.
        configuration.rotate(landscape = true)
        compose.awaitThat("Gallery is landscape", 60_000L) {
            val current = compose.activity.resources.configuration
            current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        }
        compose.awaitWindowSettled()
        compose.tap(collections) { compose.exists(collectionPage) }
        compose.onNodeWithTag("atlas-header-title").assertIsDisplayed()
        compose.onNode(subtitle, useUnmergedTree = true).assertDoesNotExist()
    }
}

private fun SemanticsNodeInteraction.assertSubtitleLayout(
    where: String,
    requireComplete: Boolean
): TextLayoutResult {
    assertIsDisplayed()
    val layouts = mutableListOf<TextLayoutResult>()
    var accepted = false
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read ->
        accepted = read(layouts)
    }
    assertTrue("$where: GetTextLayoutResult rejected or returned ${layouts.size} results",
        accepted && layouts.size == 1)
    val result = layouts.single()
    assertTrue("$where: missing nonempty text layout",
        result.lineCount > 0 && result.layoutInput.text.isNotEmpty())
    // The approved nominal header stays compact. Only the 200% Pictures
    // acceptance requires full visibility; an empty or hidden layout never passes.
    if (!requireComplete) {
        assertEquals("$where: compact subtitle must remain one line", 1, result.lineCount)
        if (result.hasVisualOverflow) {
            assertTrue("$where: compact overflow must use the existing ellipsis", result.isLineEllipsized(0))
        } else {
            assertEquals("$where: untruncated nominal subtitle is incomplete",
                result.layoutInput.text.length, result.getLineEnd(0, visibleEnd = true))
        }
        return result
    }
    assertFalse("$where: subtitle has visual overflow", result.hasVisualOverflow)
    val last = result.lineCount - 1
    assertFalse("$where: subtitle is ellipsized", result.isLineEllipsized(last))
    assertEquals("$where: last line ends before the complete subtitle",
        result.layoutInput.text.length, result.getLineEnd(last, visibleEnd = true))
    return result
}
