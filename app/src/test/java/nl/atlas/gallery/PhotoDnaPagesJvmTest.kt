package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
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
import nl.atlas.gallery.featureaiedit.save.AiEditProvenanceGroup
import nl.atlas.gallery.featurecuration.CurationAsset
import nl.atlas.gallery.featurecuration.CurationPairEvidence
import nl.atlas.gallery.featurecuration.CurationPairKind
import nl.atlas.gallery.featurecuration.CurationReviewPlan
import nl.atlas.gallery.featurecuration.CurationReviewRequest
import nl.atlas.gallery.featurecuration.PairsLook
import nl.atlas.gallery.featurecuration.PhotoDnaChoices
import nl.atlas.gallery.featurecuration.PhotoDnaPart
import nl.atlas.gallery.featurecuration.PhotoDnaReviewScreen
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasToolWorking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-7 (#1222) part 2: the pages Exact copies and Similar photos, in every state. Licensed stock
 * photos of docs/design/org-live and invented names only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PhotoDnaPagesJvmTest {
    private val bitmaps = HashMap<String, ImageBitmap>()
    private fun picture(uri: String): ImageBitmap = bitmaps.getOrPut(uri.substringAfterLast('/').substringBefore('~')) {
        BitmapFactory.decodeFile(File("../docs/design/org-live/photos",
            uri.substringAfterLast('/').substringBefore('~') + ".jpg").path).asImageBitmap()
    }
    private val photoOf: @Composable (String, Modifier) -> Unit = { uri, modifier ->
        Image(picture(uri), null, modifier, contentScale = ContentScale.Crop)
    }

    /** [photo] names the stock picture; what follows ~ tells its copies apart. */
    private fun asset(photo: String, title: String, group: Char? = null, bytes: Long = 4_000_000L,
        favorite: Boolean = false) = CurationAsset("content://media/$photo", "r1", bytes, title,
        group?.toString()?.repeat(64), group?.let { "r1" }, favorite = favorite)
    private fun pair(left: CurationAsset, right: CurationAsset) =
        CurationPairEvidence(left.uri, right.uri, CurationPairKind.GEOMETRIC_CANDIDATE, "e", "r1", "r1")

    private val two = listOf(asset("s-fjord~1", "Lake 01.jpg", 'a', 100_000_000L),
        asset("s-fjord~2", "Lake 02.jpg", 'a', 100_000_000L))
    private val three = listOf(asset("s-coast~1", "IMG_20260814_193201.jpg", 'b', 9_000_000L, favorite = true),
        asset("s-coast~2", "IMG_20260814_193201(1).jpg", 'b', 9_000_000L),
        asset("s-coast~3", "Coast for the calendar.jpg", 'b', 9_000_000L))
    private val alike = listOf(asset("s-arches", "Arches 01.jpg"), asset("s-canyon", "Arches 02.jpg"),
        asset("daan-lake", "Lake 03.jpg"), asset("daan-mist", "Lake 04.jpg"))
    private val copies = CurationReviewPlan.build("e", two + three, emptyList())
    private val oneGroup = CurationReviewPlan.build("e", two, emptyList())
    private val pairs = CurationReviewPlan.build("e", alike,
        listOf(pair(alike[0], alike[1]), pair(alike[2], alike[3])))
    private val none = CurationReviewPlan.build("e", emptyList(), emptyList())
    private val edits = listOf(AiEditProvenanceGroup("content://media/garda",
        listOf("content://media/garda~a", "content://media/garda~b")))

    private val did = mutableListOf<String>()
    private val asked = mutableListOf<CurationReviewRequest>()
    private val choices = PhotoDnaChoices()

    @Composable
    private fun Page(plan: CurationReviewPlan, part: PhotoDnaPart?, look: PairsLook = PairsLook.DONE,
        ai: List<AiEditProvenanceGroup> = emptyList(), notice: (@Composable () -> Unit)? = null, from: Int = 0) =
        PhotoDnaReviewScreen(plan, { asset, modifier ->
            photoOf(asset.uri, modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp))) },
            onReviewRequested = { asked += it }, onComparePair = { did += "compare ${it.left.title} ${it.right.title}" },
            onDeclutterSource = { id, uris -> did += "deck ${id.substringBefore(':')} ${uris.size}" },
            onKeeperChosen = { _, uri -> did += "keep ${uri.substringAfterLast('/')}" }, choices = choices,
            provenance = ai, provenanceThumbnail = photoOf, onOpenProvenancePhoto = { did += "open" },
            listState = rememberLazyListState(from), part = part, onBack = { did += "back" }, notice = notice,
            pairsLook = look)

    private fun render(name: String, scales: List<Float> = listOf(1f), content: @Composable () -> Unit) {
        val was = Locale.getDefault()
        Locale.setDefault(Locale.UK)
        try {
            for (scale in scales) {
                val pair = jvmScreenshot("one7-1222-$name-${(scale * 100).toInt()}") {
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

    private val both = listOf(1f, 2f)
    @Test fun picturesOfTheCopies() = render("copies", both) { Page(copies, PhotoDnaPart.EXACT) }
    @Test fun picturesOfASelectedCopy() {
        choices.picks[copies.exactGroups[0].key] = setOf(two[1].uri)
        render("copies-selected", both) { Page(copies, PhotoDnaPart.EXACT) }
    }
    @Test fun picturesOfMoreCopies() = render("copies-more") { Page(copies, PhotoDnaPart.EXACT, from = 3) }
    @Test fun picturesWithoutCopies() = render("copies-none") { Page(none, PhotoDnaPart.EXACT) }
    @Test fun picturesWhileItChecksAgain() = render("copies-again") {
        Page(oneGroup, PhotoDnaPart.EXACT, notice = { AtlasToolWorking("Checking the selected files again…", null, "again") }) }
    @Test fun picturesOfThePairs() = render("pairs", both) { Page(pairs, PhotoDnaPart.SIMILAR) }
    @Test fun picturesWhileItLooksForPairs() = render("pairs-looking") { Page(none, PhotoDnaPart.SIMILAR, PairsLook.RUNNING) }
    @Test fun picturesOfAiEdits() = render("pairs-ai") { Page(none, PhotoDnaPart.SIMILAR, ai = edits) }
    @Test fun picturesOfBoth() = render("both") { Page(CurationReviewPlan.build("e", two + alike,
        listOf(pair(alike[0], alike[1]))), null) }
    @Config(sdk = [35], qualifiers = "w780dp-h360dp-land-480dpi")
    @Test fun picturesOnItsSide() = render("copies-side") { Page(copies, PhotoDnaPart.EXACT) }

    @get:Rule val compose = createComposeRule()
    private fun show(content: @Composable () -> Unit) = compose.setContent { AtlasGalleryTheme(dark = false) { content() } }
    private fun all(tag: String) = compose.onAllNodes(hasTestTag(tag))
    private fun count(tag: String) = all(tag).fetchSemanticsNodes().size
    private fun words(name: String) = compose.onNode(hasTestTag("photo-dna-keeper") and hasText(name))
        .fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    /** What happens to a copy stands under its name, and a kept one has nothing to tap. */
    @Test fun aCopyIsSelectedReviewedAndKept() {
        show { Page(oneGroup, PhotoDnaPart.EXACT) }
        assertEquals(listOf("Lake 01.jpg", "Keep"), words("Lake 01.jpg"))
        assertEquals(listOf("Lake 02.jpg"), words("Lake 02.jpg"))
        compose.onNodeWithTag("photo-dna-final-review").assertIsNotEnabled()
        all("photo-dna-stage")[0].assertIsNotEnabled()
        all("photo-dna-stage")[1].performClick()
        assertEquals(listOf("Lake 02.jpg", "Selected"), words("Lake 02.jpg"))
        compose.onNodeWithTag("photo-dna-final-review").assertIsEnabled().performClick()
        assertEquals(setOf(two[1].uri), asked.single().explicitlySelectedUris)
        assertEquals(two[0].uri, asked.single().keeperUri)

        // To keep the selected one takes it out of the selection.
        all("photo-dna-keeper")[1].performClick()
        assertEquals(listOf("Lake 02.jpg", "Keep"), words("Lake 02.jpg"))
        all("photo-dna-keeper")[0].assertIsNotSelected()
        compose.onNodeWithTag("photo-dna-final-review").assertIsNotEnabled()
        assertEquals(listOf("keep s-fjord~2"), did)

        // The app could not save that choice: Keep goes back.
        compose.runOnIdle { choices.resetKeeper(oneGroup.exactGroups.single().key) }
        all("photo-dna-keeper")[0].assertIsSelected()
    }

    @Test fun aChoiceOutlivesScrolling() {
        show { Page(copies, PhotoDnaPart.EXACT) }
        all("photo-dna-stage")[1].performClick()
        compose.onNodeWithTag("photo-dna-list").performScrollToNode(hasText("3 copies", substring = true))
        compose.onNodeWithTag("photo-dna-list").performScrollToIndex(0)
        assertEquals(listOf("Lake 02.jpg", "Selected"), words("Lake 02.jpg"))
    }

    @Test fun whatTalkBackHears() {
        show { Page(copies, PhotoDnaPart.EXACT) }
        compose.onNodeWithTag("photo-dna-list").performScrollToNode(hasText("3 copies", substring = true))
        val favourite = compose.onNode(hasContentDescription("IMG_20260814_193201.jpg, protected")).fetchSemanticsNode()
        assertTrue(favourite.config.getOrNull(SemanticsProperties.Disabled) != null)
        val line = compose.onNode(hasText("3 copies, up to ", substring = true)).fetchSemanticsNode()
        assertTrue(line.config.getOrNull(SemanticsProperties.Heading) != null)
        compose.onNodeWithTag("photo-dna-copies").performScrollToIndex(2)
        compose.onNode(hasContentDescription("Select Coast for the calendar.jpg")).assertIsEnabled()
    }

    @Test fun aPairIsComparedOrGoneThrough() {
        show { Page(pairs, PhotoDnaPart.SIMILAR) }
        for (line in listOf("Pair 1 of 2", "Pair 2 of 2")) {
            compose.onNodeWithTag("photo-dna-list").performScrollToNode(hasText(line))
            assertEquals(1, compose.onAllNodes(hasText(line)).fetchSemanticsNodes().size)
        }
        compose.onNodeWithTag("photo-dna-list").performScrollToIndex(0)
        all("photo-dna-compare")[0].performClick()
        all("photo-dna-declutter-pair")[0].performClick()
        assertEquals(listOf("compare Lake 03.jpg Lake 04.jpg", "deck visual 2"), did)
        assertEquals("nothing to delete here", 0, count("photo-dna-stage") + count("photo-dna-final-review"))
    }

    @Test fun nothingFoundIsSaidOnlyWhenTheLookIsOver() {
        val look = mutableStateMapOf(0 to PairsLook.RUNNING)
        show { Page(none, PhotoDnaPart.SIMILAR, look.getValue(0)) }
        compose.onNode(hasText("Checking pairs…")).assertExists()
        for ((state, words) in listOf(PairsLook.PARTIAL to "No similar photos so far", PairsLook.DONE to "No similar photos",
            PairsLook.FAILED to "Atlas couldn't check for pairs.")) {
            compose.runOnIdle { look[0] = state }
            compose.onNode(hasText(words)).assertExists()
        }
        compose.onNodeWithTag("atlas-photo-dna-back").performClick()
        assertEquals(listOf("back"), did)
    }
}
