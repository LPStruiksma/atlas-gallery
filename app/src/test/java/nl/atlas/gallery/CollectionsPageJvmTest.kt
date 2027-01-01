package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import java.io.File
import java.util.Locale
import nl.atlas.gallery.featuredesign.AtlasCollectionsSection
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionCategoryFacts
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.CollectionSourceState
import nl.atlas.gallery.featuredesign.CollectionTypeBand
import nl.atlas.gallery.featuredesign.CollectionTypeRow
import nl.atlas.gallery.featuredesign.CollectionsLanding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-5 (#1219): Collections as the home of everything that is not a date. Pictures of the real
 * page with licence-clean stock photos (docs/design/org-live/photos) and invented names, and what
 * the page promises: one gear, one large photo, every place one row.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class CollectionsPageJvmTest {
    private val files = File("../docs/design/org-live/photos").listFiles()!!.filter { it.extension == "jpg" }
        .sortedBy { it.name }
    private val bitmaps = HashMap<Long, ImageBitmap>()
    private fun bitmap(id: Long) = bitmaps.getOrPut(id) {
        BitmapFactory.decodeFile(files[id.toInt() - 1].path).asImageBitmap()
    }

    private fun photo(name: String): MediaRecord {
        val id = files.indexOfFirst { it.nameWithoutExtension == name } + 1L
        check(id > 0) { "no stock photo $name in ${files.map { it.name }}" }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            .also { BitmapFactory.decodeFile(files[id.toInt() - 1].path, it) }
        return MediaRecord(id, "content://media/external/images/media/$id", "Synthetic_$id", "DCIM/Camera/",
            3_000_000L, 1_763_000_000_000L - id * 86_400_000L, false,
            widthPixels = size.outWidth, heightPixels = size.outHeight)
    }
    private fun photos(vararg names: String) = names.map(::photo)

    private val opened = mutableListOf<String>()
    private fun member(name: String, count: String, date: String?, vararg names: String) =
        CollectionLandingMember(name, count, date, photos(*names), onOpen = { opened += name })

    private val mila = member("Mila", "1,204 photos", "13 Nov 2025", "mila-sun", "mila-field", "mila-lake")
    private val people = listOf(mila,
        member("Daan", "862 photos", "12 Nov 2025", "daan-lake", "daan", "daan-dusk"),
        member("Mum and Dad", "540 photos", "9 Nov 2025", "mumdad", "s-steps", "s-hills"),
        member("Bo", "311 photos", "2 Nov 2025", "bo", "s-shore", "s-sand"))
    private val albums = listOf(
        member("Camera", "8,412 photos and 377 videos", "13 Nov 2025", "santorini", "s-cliff", "garda"),
        member("Coastal weekend", "84 photos", "12 Nov 2025", "s-coast", "s-waves", "s-bay"))
    private val categories = mapOf(
        AtlasCollectionsSection.ALBUMS to CollectionCategoryFacts("42 albums", photos("santorini", "s-coast", "s-fjord")),
        AtlasCollectionsSection.PEOPLE to CollectionCategoryFacts("38 people", photos("mila-sun", "daan-lake", "mumdad")))
    private fun type(tag: String, name: String, count: String, vararg names: String) =
        CollectionTypeRow(tag, member(name, count, null, *names))

    @Composable
    private fun Page(
        members: List<CollectionLandingMember> = people + albums,
        access: CollectionAccess = CollectionAccess.FULL,
        load: CollectionLoad = CollectionLoad.READY,
        peopleState: CollectionSourceState = CollectionSourceState.READY,
        from: Int = 0
    ) {
        val types = remember { CollectionTypeBand(listOf(
            type("video", "Videos", "377 videos", "s-falls", "s-river", "s-waves"),
            type("screenshot", "Screenshots", "1,032 photos", "s-arches", "s-valley", "s-canyon"),
            type("selfie", "Selfies", "96 photos", "sanne", "mila-lake", "daan-mist")),
            emptyList(), allFailed = false, reading = false, progress = mutableStateOf(null)) }
        CollectionsLanding(members = members, access = access, load = load,
            listState = rememberLazyListState(from), onCategory = { opened += it.name },
            onSettings = { opened += "settings" }, onCleanUp = { opened += "clean up" }, onRetry = { opened += "retry" },
            hiddenCount = 12, onOpenHidden = { opened += "hidden" }, onOpenTrash = { opened += "trash" },
            onRequestAccess = { opened += "access" }, peopleState = peopleState,
            favourites = member("Favourites", "328 photos and 14 videos", null, "s-fjord", "sanne", "garda"),
            types = types, categories = if (load == CollectionLoad.READY) categories else emptyMap(),
        ) { media, modifier -> Image(bitmap(media.id), null, modifier, contentScale = ContentScale.Crop) }
    }

    private fun render(name: String, scales: List<Float> = listOf(1f, 2f), content: @Composable () -> Unit) {
        val was = Locale.getDefault()
        Locale.setDefault(Locale.UK)
        try {
            for (scale in scales) {
                val pair = jvmScreenshot("one5-1219-$name-${(scale * 100).toInt()}") {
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

    @Test fun picturesOfThePage() = render("page") { Page() }
    @Test fun picturesOfTheMiddle() = render("middle") { Page(from = 5) }
    @Test fun picturesOfTheEnd() = render("end") { Page(from = 40) }
    @Test fun picturesWhileItLoads() = render("loading", listOf(1f)) { Page(emptyList(), load = CollectionLoad.LOADING) }
    @Test fun picturesWithoutPeople() = render("albums-only", listOf(1f)) { Page(albums) }
    @Test fun picturesWithoutAccess() = render("no-access", listOf(1f)) { Page(emptyList(), CollectionAccess.OFF) }
    @Config(sdk = [35], qualifiers = "w780dp-h360dp-land-480dpi")
    @Test fun picturesOnItsSide() = render("side", listOf(1f)) { Page() }

    @get:Rule val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) = compose.setContent { AtlasGalleryTheme(dark = false) { content() } }
    private fun press(tag: String) {
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performClick()
    }

    @Test fun everyPlaceIsOneRowAndTheGearIsTheOnlyHeaderAction() {
        show { Page() }
        compose.onNodeWithTag("atlas-header-more").assertDoesNotExist()
        compose.onNodeWithTag("atlas-collections-settings").performClick()
        listOf("albums", "people", "stories").forEach { press("atlas-collections-category-$it") }
        listOf("atlas-collections-clean-up", "atlas-collections-trash-row", "atlas-albums-hidden-row").forEach(::press)
        assertEquals(listOf("settings", "ALBUMS", "PEOPLE", "STORIES", "clean up", "trash", "hidden"), opened)
    }

    @Test fun theLargePhotoIsThePersonPicturedLastAndIsNotARowAsWell() {
        show { Page() }
        compose.onNodeWithTag("atlas-collections-hero").assertHasClickAction().performClick()
        assertEquals(listOf("Mila"), opened)
        assertEquals("Mila is the large photo and no row", 1,
            compose.onAllNodesWithText("Mila").fetchSemanticsNodes().size)
    }

    @Test fun whileThePeopleAreReadThePlaceOfTheLargePhotoIsKept() {
        var load by mutableStateOf(CollectionLoad.LOADING)
        show { Page(if (load == CollectionLoad.READY) people else emptyList(), load = load) }
        val before = compose.onNodeWithTag("atlas-collections-category-albums").fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithTag("atlas-collections-hero-place").assertExists()
        load = CollectionLoad.READY
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-collections-hero").assertExists()
        val after = compose.onNodeWithTag("atlas-collections-category-albums").fetchSemanticsNode().boundsInRoot.top
        assertEquals("the rows stay where they were", before, after, 1f)
    }
}
