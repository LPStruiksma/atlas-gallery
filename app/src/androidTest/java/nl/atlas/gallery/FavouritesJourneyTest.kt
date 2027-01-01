package nl.atlas.gallery

import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.tapFavouriteOfSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * FAV-1 (#1189) in the real MainActivity, six synthetic photos: one gets its heart in the viewer,
 * one from outside the app (a MediaStore write). Search's Favourites filter and the first row of
 * Collections show both without a restart. Inside the page, Unfavourite takes one away and leaves
 * the other; the last heart goes in the viewer and the page stays with "No favourites" and Back;
 * Collections then has no Favourites row.
 */
@RunWith(AndroidJUnit4::class)
class FavouritesLightJourneyTest : FavouritesJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class FavouritesDarkLargeFontJourneyTest : FavouritesJourney(dark = true, fontScale = 2f)

abstract class FavouritesJourney(dark: Boolean, private val fontScale: Float) {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(FIXTURES) { if (it % 2 == 0) 160 to 120 else 120 to 160 },
        folderOf = { FOLDER },
        nameOf = { step, _ -> "$PREFIX$step.png" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.None))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark, fontScale))
        .around(fixtures).around(compose)

    private val mode = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"
    private val row = hasTestTag("atlas-collections-favourites")
    private val title = hasTestTag("atlas-header-title") and hasText("Favourites")
    private val resolver get() = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver

    @Test fun theHeartFillsAndEmptiesFavourites() {
        compose.awaitThat("the synthetic photos", WAIT_MS) { photos().size == FIXTURES }
        val (viewerHeart, outsideHeart) = photos().sortedByDescending { it.takenAtMillis }.map { it.id }

        // One heart in the viewer, through Android's own question; one from outside the app.
        openInViewer(viewerHeart)
        toggleHeartInViewer(viewerHeart, on = true)
        leaveViewer()
        val outside = ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, 1) }
        assertEquals(1, resolver.update(uriOf(outsideHeart), outside, null, null))
        compose.awaitThat("both hearts in the library, without a restart", WAIT_MS) {
            photos().filter { it.isFavorite }.map { it.id }.toSet() == setOf(viewerHeart, outsideHeart)
        }

        // Search: the shortcut turns the Favourites filter on; Clear filters turns it off.
        compose.openGlobalSearch()
        compose.waitForNode(hasTestTag("atlas-search-start-FAVOURITES"), WAIT_MS)
        compose.tap(hasTestTag("atlas-search-start-FAVOURITES")) {
            compose.exists(hasTestTag("atlas-search-favourites") and isSelected())
        }
        // At 200% text the filters can fill the screen above the results.
        if (fontScale == 1f) compose.awaitThat("exactly the two favourites in Search", WAIT_MS) {
            shownTiles() == setOf(viewerHeart, outsideHeart)
        }
        evidence("search")
        compose.tap(hasTestTag("atlas-search-clear-filters")) {
            !compose.exists(hasTestTag("atlas-search-favourites") and isSelected())
        }

        // Collections: the Favourites row counts both and opens the page.
        compose.tap(hasTestTag("atlas-nav-albums")) { compose.exists(hasTestTag("atlas-collections-landing")) }
        compose.waitForNode(row and hasText("2 photos", substring = true), WAIT_MS)
        compose.waitForNode(hasText(FOLDER), WAIT_MS)
        // ONE-5 (#1219): under the large photo of the newest album, and before the four collections.
        fun top(matcher: SemanticsMatcher) = compose.onAllNodes(matcher)
            .fetchSemanticsNodes().firstOrNull()?.positionInRoot?.y
        val favourites = requireNotNull(top(row))
        assertTrue("Favourites is under the large photo", requireNotNull(top(hasText(FOLDER))) < favourites)
        top(hasTestTag("atlas-collections-category-albums"))?.let {
            assertTrue("Favourites is above Albums", favourites < it)
        }
        evidence("row")
        compose.tap(row, timeoutMs = WAIT_MS) { compose.exists(title) }
        compose.awaitThat("the page shows both", WAIT_MS) { shownTiles() == setOf(viewerHeart, outsideHeart) }
        compose.waitForNode(hasText("2 photos"), WAIT_MS)
        evidence("page")

        // Unfavourite one inside the page: it goes, the other stays.
        compose.onNodeWithTag("atlas-timeline-media-$outsideHeart").performTouchInput { longClick() }
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("1 selected"), WAIT_MS)
        compose.waitForNode(hasTestTag("atlas-selection-more"), WAIT_MS)
        // Large text leaves room for four buttons: the heart is then a row of More.
        if (fontScale == 1f) {
            compose.waitForNode(hasTestTag("atlas-selection-favourite") and hasText("Unfavourite"), WAIT_MS)
        }
        compose.tapFavouriteOfSelection()
        allowUntil("Unfavourite") { !isFavourite(outsideHeart) }
        compose.awaitThat("one favourite is left on the page", WAIT_MS) {
            shownTiles() == setOf(viewerHeart) && compose.exists(hasText("1 photo")) &&
                !compose.exists(hasTestTag("atlas-selection-bottom-bar"))
        }
        evidence("one-left")

        // The last heart goes in the viewer: the page stays and says so.
        openInViewer(viewerHeart)
        toggleHeartInViewer(viewerHeart, on = false)
        leaveViewer()
        compose.waitForNode(hasTestTag("atlas-favourites-empty") and hasText("No favourites"), WAIT_MS)
        assertTrue("still the Favourites page", compose.exists(title))
        evidence("empty")

        // Back: Collections, without the row.
        compose.tap(hasTestTag("atlas-header-back")) { compose.exists(hasTestTag("atlas-collections-landing")) }
        compose.waitForNode(hasText(FOLDER), WAIT_MS)
        compose.awaitThat("no Favourites row", WAIT_MS) { !compose.exists(row) }
        evidence("no-favourites")
    }

    private fun photos(): List<MediaRecord> {
        val gallery = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        return gallery.publishedInventory.value.items.filter { it.name.startsWith(PREFIX) }
    }

    private fun uriOf(id: Long): Uri =
        ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

    private fun isFavourite(id: Long): Boolean = resolver.query(uriOf(id),
        arrayOf(MediaStore.MediaColumns.IS_FAVORITE), null, null, null)
        ?.use { it.moveToFirst() && it.getInt(0) == 1 } == true

    /** Ids of the photo tiles on screen, in the page's grid or in Search's. */
    private fun shownTiles(): Set<Long> = compose.onAllNodes(SemanticsMatcher("photo tile") { tileId(
        it.config.getOrNull(SemanticsProperties.TestTag)) != null }, useUnmergedTree = true)
        .fetchSemanticsNodes().mapNotNull { tileId(it.config.getOrNull(SemanticsProperties.TestTag)) }.toSet()

    private fun tileId(tag: String?): Long? = tag?.let {
        Regex("atlas-timeline-media-(\\d+)|atlas-grid-media-(\\d+)-photo").matchEntire(it)
    }?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toLong()

    private fun openInViewer(id: Long) {
        val tile = hasTestTag("atlas-timeline-media-$id")
        compose.waitForNode(tile, WAIT_MS)
        compose.awaitScreenStill("opening photo $id")
        compose.tap(tile, timeoutMs = WAIT_MS) { compose.exists(hasTestTag("atlas-viewer")) }
    }

    private fun toggleHeartInViewer(id: Long, on: Boolean) {
        // The heart is a row in More (#142).
        compose.tap(hasTestTag("atlas-viewer-more"), timeoutMs = WAIT_MS) {
            compose.exists(hasTestTag("atlas-viewer-favourite"))
        }
        compose.tap(hasTestTag("atlas-viewer-favourite"))
        allowUntil(if (on) "Favourite" else "Unfavourite") { isFavourite(id) == on }
        compose.awaitThat("the library knows photo $id's heart is ${if (on) "on" else "off"}", WAIT_MS) {
            photos().single { it.id == id }.isFavorite == on
        }
    }

    private fun leaveViewer() {
        compose.tap(hasTestTag("atlas-back"), timeoutMs = WAIT_MS) {
            !compose.exists(hasTestTag("atlas-viewer"))
        }
    }

    /** Android owns the question; press its Allow whenever it shows, until MediaStore reads [done]. */
    private fun allowUntil(what: String, done: () -> Boolean) {
        val automation = interactiveUiAutomation()
        compose.awaitThat("$what to reach MediaStore", WAIT_MS) {
            if (done()) return@awaitThat true
            clearSystemAnrDialogs()
            (automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow))
                .filter { it.packageName?.toString()?.startsWith("com.android.providers.media") == true }
                .firstNotNullOfOrNull { allowButton(it, 0) }
                ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            false
        }
    }

    private fun allowButton(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 30) return null
        val label = node.text?.toString()?.trim().orEmpty()
        if (label.equals("Allow", true) || label.startsWith("Allow ", true)) {
            generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }?.let { return it }
        }
        return (0 until node.childCount).firstNotNullOfOrNull { allowButton(node.getChild(it), depth + 1) }
    }

    private fun evidence(state: String) {
        compose.awaitScreenStill("fav1-1189-$state-$mode")
        saveUiEvidence("fav1-1189-$state-$mode.png")
    }

    private companion object {
        const val FIXTURES = 6
        const val FOLDER = "ATLAS-Fav-1189"
        const val PREFIX = "IMG_FAV1189_"
        const val WAIT_MS = 60_000L
    }
}
