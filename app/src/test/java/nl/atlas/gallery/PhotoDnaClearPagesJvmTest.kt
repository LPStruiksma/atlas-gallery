package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import nl.atlas.gallery.featurecuration.CurationAsset
import nl.atlas.gallery.featurecuration.CurationReviewPlan
import nl.atlas.gallery.featurecuration.PhotoDnaBulkPlan.StopCause
import nl.atlas.gallery.featurecuration.PhotoDnaChoices
import nl.atlas.gallery.featurecuration.PhotoDnaClearChecking
import nl.atlas.gallery.featurecuration.PhotoDnaClearChoice
import nl.atlas.gallery.featurecuration.PhotoDnaClearCopy
import nl.atlas.gallery.featurecuration.PhotoDnaClearEnd
import nl.atlas.gallery.featurecuration.PhotoDnaClearOutcomePage
import nl.atlas.gallery.featurecuration.PhotoDnaClearReview
import nl.atlas.gallery.featurecuration.PhotoDnaClearStep
import nl.atlas.gallery.featurecuration.PhotoDnaPart
import nl.atlas.gallery.featurecuration.PhotoDnaReviewScreen
import nl.atlas.gallery.featurecuration.cleanupSize
import nl.atlas.gallery.featurecuration.photoDnaClearList
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * DNA-B1 (#1198): "Clear all duplicates" on Exact copies and the pages behind it, in every state of
 * docs/design/DNA_B1_PREFLIGHT. Licensed stock photos of docs/design/org-live and invented names only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PhotoDnaClearPagesJvmTest {
    private val bitmaps = HashMap<String, ImageBitmap>()
    private val photo: @Composable (CurationAsset, Modifier) -> Unit = { asset, modifier ->
        val name = asset.uri.substringAfterLast('/').substringBefore('~')
        Image(bitmaps.getOrPut(name) { BitmapFactory.decodeFile(File("../docs/design/org-live/photos", "$name.jpg").path)
            .asImageBitmap() }, null, modifier.clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
    }

    /** One photo so many times; the first [hearts] are favourites. */
    private fun group(key: Char, photo: String, name: String, copies: Int, bytes: Long, hearts: Int = 0) =
        List(copies) { CurationAsset("content://media/$photo~${it + 10}", "r1", bytes,
            if (it == 0) "$name.jpg" else "$name ($it).jpg", key.toString().repeat(64), "r1", favorite = it < hearts) }

    private val fjord = group('a', "s-fjord", "Fjord", 41, 4_400_000L, hearts = 2)
    private val coast = group('b', "s-coast", "Coast", 3, 4_100_000L)
    private val arches = group('c', "s-arches", "Arches", 207, 4_300_000L)
    private val hearts = group('d', "s-canyon", "Canyon", 2, 3_000_000L, hearts = 2)
    private val plan = CurationReviewPlan.build("e", fjord + coast + arches + hearts, emptyList())
    private val small = CurationReviewPlan.build("e", coast, emptyList())
    private val kept = CurationReviewPlan.build("e", hearts, emptyList())
    private val photos = listOf(arches[0], fjord[0], coast[0])

    private fun choice(plan: CurationReviewPlan = this.plan, change: PhotoDnaClearChoice.() -> Unit = {}) =
        PhotoDnaClearChoice().apply { start(plan, emptyMap()); change() }

    @Composable
    private fun Copies(plan: CurationReviewPlan, more: Boolean = false, limited: Boolean = false, clear: Boolean = true) =
        PhotoDnaReviewScreen(plan, photo, onReviewRequested = {}, onComparePair = {}, onDeclutterSource = { _, _ -> },
            onKeeperChosen = { _, _ -> }, choices = PhotoDnaChoices(), part = PhotoDnaPart.EXACT, onBack = {},
            moreCopies = more, limited = limited, onClearAll = if (clear) ({ did += "clear" }) else null)

    private val did = mutableListOf<String>()

    @Composable
    private fun Review(plan: CurationReviewPlan = this.plan, choice: PhotoDnaClearChoice = choice(plan),
        soFar: Boolean = false, current: Boolean = true, asks: Boolean = true) =
        PhotoDnaClearReview(plan, choice, soFar, current, asks, photo, photo, { did += "cancel" }, { did += "move" })

    private fun outcome(moved: Int, end: PhotoDnaClearEnd, uncertain: Int = 0, file: CurationAsset? = null,
        total: Int = 248, allThere: Boolean = moved + uncertain == 0) = PhotoDnaClearStep.Outcome(total, moved, uncertain, end,
        file, allThere, photos, listOf(coast[0]), listOf(fjord[0], coast[0]))
    @Composable
    private fun Outcome(step: PhotoDnaClearStep.Outcome) =
        PhotoDnaClearOutcomePage(step, photo, { did += "done" }, { did += "trash" })
    private fun checking(moved: Int) = PhotoDnaClearStep.Checking(248, moved, photos, minOf(200, 248 - moved), 251 - moved, true)

    private fun render(name: String, scales: List<Float> = listOf(1f, 2f), content: @Composable () -> Unit) {
        val was = Locale.getDefault()
        Locale.setDefault(Locale.UK)
        try {
            for (scale in scales) {
                val pair = jvmScreenshot("dna-b1-$name-${(scale * 100).toInt()}") {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        Box(Modifier.statusBarsPadding()) { content() }
                    }
                }
                assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
            }
        } finally {
            Locale.setDefault(was)
        }
    }

    private val cancelled = outcome(0, PhotoDnaClearEnd.No(1, null))
    private val failedFirst = outcome(0, PhotoDnaClearEnd.Check(StopCause.REVISION_CHANGED, coast[1].uri), file = coast[1])
    private val goneFirst = outcome(0, PhotoDnaClearEnd.Check(StopCause.KEEPER_MISSING, coast[0].uri), file = coast[0])
    private val partial = outcome(200, PhotoDnaClearEnd.No(2, null))
    private val failedLater = outcome(200, PhotoDnaClearEnd.Check(StopCause.COPY_PROTECTED, coast[1].uri), file = coast[1])
    private val uncertain = outcome(182, PhotoDnaClearEnd.Uncertain, uncertain = 18)
    private val complete = outcome(248, PhotoDnaClearEnd.Complete)

    @Test fun picturesOfExactCopies() = render("copies") { Copies(plan) }
    @Test fun picturesWithNothingToClear() = render("copies-nothing") { Copies(kept) }
    @Test fun picturesOfLimitedAccess() = render("copies-limited") { Copies(small, more = true, limited = true) }
    @Test fun picturesOnAndroidTen() = render("copies-android-10", listOf(1f)) { Copies(small, clear = false) }
    @Test fun picturesOfTheReview() = render("review") { Review(soFar = true) }
    @Test fun picturesOfAnOpenGroup() = render("review-open") {
        Review(choice = choice { toggle(arches[0].sha256!!); select(arches[1].uri, false) }) }
    @Test fun picturesWithNothingChosen() = render("review-nothing", listOf(1f)) {
        Review(small, choice(small) { coast.forEach { select(it.uri, false) } }) }
    @Test fun picturesOfTheFirstCheck() = render("checking") { PhotoDnaClearChecking(checking(0), 140, photo) {} }
    @Test fun picturesOfALaterCheck() = render("checking-later") { PhotoDnaClearChecking(checking(200), 20, photo) {} }
    @Test fun picturesOfACancel() = render("cancelled") { Outcome(cancelled) }
    @Test fun picturesOfAChangedFile() = render("check-failed-first") { Outcome(failedFirst) }
    @Test fun picturesOfAMissingFile() = render("check-gone-first", listOf(1f)) { Outcome(goneFirst) }
    @Test fun picturesOfASecondCancel() = render("partial") { Outcome(partial) }
    @Test fun picturesOfALaterChange() = render("check-failed-later") { Outcome(failedLater) }
    @Test fun picturesOfUncertainFiles() = render("uncertain") { Outcome(uncertain) }
    @Test fun picturesOfTheEnd() = render("complete") { Outcome(complete) }

    @Config(sdk = [35], qualifiers = "w780dp-h360dp-land-480dpi")
    @Test fun picturesOnItsSide() {
        render("side-copies") { Copies(plan) }
        render("side-review") { Review(choice = choice { toggle(coast[0].sha256!!) }) }
        render("side-checking") { PhotoDnaClearChecking(checking(0), 140, photo) {} }
        render("side-uncertain") { Outcome(uncertain) }
        render("side-complete") { Outcome(complete) }
    }

    @get:Rule val compose = createComposeRule()
    private fun show(content: @Composable () -> Unit) = compose.setContent { AtlasGalleryTheme(dark = false) { content() } }
    private fun words(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text]
        .joinToString("|") { it.text }
    private fun total() = words("photo-dna-clear-total")

    @Test fun theNumbersFollowEachChoice() {
        val choice = choice()
        show { Review(choice = choice) }
        assertEquals("247 files go to Trash, ${cleanupSize(39 * 4_400_000L + 2 * 4_100_000L + 206 * 4_300_000L)}", total())
        compose.onNodeWithTag("photo-dna-clear-list").performScrollToNode(hasText("1 more group", substring = true))
        compose.onNodeWithTag("photo-dna-clear-list").performScrollToNode(hasContentDescription(
            "2 copies go to Trash. Keeps Coast.jpg."))
        compose.onNode(hasContentDescription("2 copies go to Trash. Keeps Coast.jpg.")).performClick()
        compose.onNodeWithTag("photo-dna-clear-list").performScrollToNode(hasTestTag("photo-dna-clear-open"))
        compose.onNode(hasContentDescription("Select Coast (1).jpg")).performClick()
        assertTrue(total(), total().startsWith("246 files"))
        // To keep that one puts the earlier kept one with the rest.
        compose.onNode(hasText("Coast (1).jpg") and hasTestTag("photo-dna-keeper")).performClick()
        assertTrue(total(), total().startsWith("247 files"))
        assertEquals(mapOf(coast[1].sha256!! to coast[1].uri), choice.keepers.toMap())
        assertTrue(choice.leftOut.isEmpty())
        compose.onNodeWithTag("photo-dna-clear-move").assertIsEnabled().performClick()
        compose.onNodeWithTag("photo-dna-clear-cancel").performClick()
        assertEquals(listOf("move", "cancel"), did)
    }

    @Test fun withNothingChosenOrAnOlderLibraryNothingCanMove() {
        val choice = choice(small)
        var current by mutableStateOf(true)
        show { Review(small, choice, current = current) }
        compose.onNodeWithTag("photo-dna-clear-move").assertIsEnabled()
        compose.runOnIdle { current = false }
        compose.onNodeWithTag("photo-dna-clear-move").assertIsNotEnabled()
        compose.runOnIdle { current = true; coast.forEach { choice.select(it.uri, false) } }
        assertEquals("No files chosen", total())
        compose.onNodeWithTag("photo-dna-clear-move").assertIsNotEnabled()
    }

    @Test fun aNewerLibraryKeepsWhatWasChosen() {
        val choice = choice { keep(coast[0].sha256!!, coast[2].uri); select(fjord[5].uri, false) }
        choice.follow(CurationReviewPlan.build("f", fjord + coast.take(2) + arches, emptyList()))
        assertTrue("its kept copy is gone", choice.keepers.isEmpty())
        assertEquals(setOf(fjord[5].uri), choice.leftOut)
        val list = photoDnaClearList(plan, emptyMap(), choice.leftOut)
        assertEquals(listOf(3, 1), listOf(list.rows.size, list.untouched))
        val row = list.rows.single { it.group.key == fjord[0].sha256 }
        assertEquals(listOf(38, 1, 1), listOf(row.going.size, row.protectedCopies, row.leftOut))
    }

    /** A favourite and one plain copy: keep the plain one, and the group is still there to change it back. */
    @Test fun keepingThePlainCopyBesideAFavouriteLeavesTheGroupOnThePage() {
        val pair = group('e', "s-canyon", "Pair", 2, 4_100_000L, hearts = 1)
        val plan = CurationReviewPlan.build("e", pair + coast, emptyList())
        val choice = choice(plan) { toggle(pair[0].sha256!!) }
        show { Review(plan, choice) }
        fun tap(name: String) = compose.onNode(hasText(name) and hasTestTag("photo-dna-keeper")).performClick()
        fun list() = photoDnaClearList(plan, choice.keepers.toMap(), choice.leftOut)
        compose.onNode(hasContentDescription("1 copy goes to Trash. Keeps Pair.jpg.")).assertExists()
        val before = total()
        tap("Pair (1).jpg")
        compose.onNode(hasContentDescription("Nothing goes to Trash. Keeps Pair (1).jpg. 1 protected copy stays.")).assertExists()
        assertEquals(listOf(2, 2, 0), list().run { listOf(rows.size, files, untouched) })
        tap("Pair.jpg")
        assertEquals(before, total())
        assertEquals(listOf(2, 3, 0), list().run { listOf(rows.size, files, untouched) })
    }

    @Test fun androidTenHasNoButton() {
        show { Copies(small, clear = false) }
        assertEquals(0, compose.onAllNodes(hasTestTag("photo-dna-clear-all")).fetchSemanticsNodes().size)
        assertEquals(PhotoDnaClearCopy.TOO_OLD, words("photo-dna-clear-note"))
    }

    @Test fun trashIsOfferedOnlyWhereAPlaceIsUnknown() {
        var step by mutableStateOf(uncertain)
        show { Outcome(step) }
        compose.onNodeWithTag("photo-dna-clear-open-trash").performClick()
        compose.runOnIdle { step = partial }
        assertEquals(0, compose.onAllNodes(hasTestTag("photo-dna-clear-open-trash")).fetchSemanticsNodes().size)
        compose.onNodeWithTag("photo-dna-clear-list").performScrollToIndex(0)
        compose.onNodeWithTag("photo-dna-clear-done").performClick()
        assertEquals(listOf("trash", "done"), did)
    }

    @Test fun everyEndIsSaidInFull() {
        fun why(step: PhotoDnaClearStep.Outcome) = PhotoDnaClearCopy.why(step)
        assertEquals("You cancelled when Android asked. All 248 files are still in Pictures.", why(cancelled))
        assertEquals("Coast (1).jpg changed after you looked at it, so Atlas stopped. All 248 files are still in Pictures.", why(failedFirst))
        assertEquals("Coast.jpg is a copy to keep, and it is gone, so Atlas stopped. All 248 files are still in Pictures.", why(goneFirst))
        assertEquals("You cancelled the second time Android asked.", why(partial))
        assertEquals("Coast (1).jpg is protected now. Atlas stopped before Android asked again.", why(failedLater))
        assertEquals("You cancelled when Android asked. The file is still in Pictures.",
            why(outcome(0, PhotoDnaClearEnd.No(1, null), total = 1)))
        assertEquals("You cancelled when Android asked. Atlas moved nothing.",
            why(outcome(0, PhotoDnaClearEnd.No(1, null), allThere = false)))
        assertEquals(listOf("248 files in Trash", "1 file in Trash", "200 of 248 in Trash"), listOf(
            PhotoDnaClearCopy.moved(248, 248), PhotoDnaClearCopy.moved(1, 1), PhotoDnaClearCopy.moved(200, 248)))
        assertEquals(listOf("Keeps one of each, and 1 protected copy.", "Android will ask twice."),
            PhotoDnaClearCopy.notes(1, false, 248))
        assertEquals(listOf("Keeps one of each."), PhotoDnaClearCopy.notes(0, false, 200))
        assertEquals("Android will ask 3 times.", PhotoDnaClearCopy.notes(0, true, 401).last())
    }
}
