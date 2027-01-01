package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.util.Locale
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #788: the name of a person as the headline, and one large photo under it. Stock photos, invented names. */
@OptIn(DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonPageTopJvmTest {
    @get:Rule val compose = createComposeRule()

    private val files = File("../docs/design/org-live/photos").listFiles()!!.filter { it.extension == "jpg" }
        .sortedBy { it.name }
    private val oldLocale = Locale.getDefault()

    @Before fun images() {
        Locale.setDefault(Locale.UK)
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(RuntimeEnvironment.getApplication()).components {
            add(Interceptor { chain ->
                val id = chain.request.data.toString().substringAfterLast('/').toInt()
                SuccessResult(BitmapFactory.decodeFile(files[(id - 1) % files.size].path).asImage(), chain.request,
                    DataSource.MEMORY)
            })
        }.build())
    }

    @After fun restore() {
        Locale.setDefault(oldLocale)
        SingletonImageLoader.reset()
    }

    private fun photo(name: String, day: Int = 0, copy: Int = 0): MediaRecord {
        val at = files.indexOfFirst { it.nameWithoutExtension == name }
        check(at >= 0) { "no stock photo $name" }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            .also { BitmapFactory.decodeFile(files[at].path, it) }
        val id = at + 1L + copy * files.size
        return MediaRecord(id, "content://media/external/images/media/$id", "Synthetic_$id", "DCIM/Camera/",
            3_000_000L, 1_763_000_000_000L - day * 86_400_000L, false, modifiedAtSeconds = 1_763_000_000L,
            widthPixels = size.outWidth, heightPixels = size.outHeight)
    }

    private val lake = photo("mila-lake")
    private val lakeFace = IndexedFaceBox(.47f, .2f, .58f, .42f)
    private val photos = List(8) { round ->
        listOf("mila-sun", "mila-lake", "sanne", "mila-field").mapIndexed { i, name -> photo(name, round * 9 + i, round) }
    }.flatten()

    private val did = mutableListOf<String>()

    @Composable
    private fun Page(
        name: String? = "Mila",
        items: List<MediaRecord>? = photos,
        picture: PersonPicture = PersonPicture.Photo(lake, lakeFace),
        groups: String = "",
        selected: Set<String>? = null,
        onChangePortrait: (() -> Unit)? = { did += "chooser" },
        narrowed: Boolean = false,
        samePerson: (@Composable () -> Unit)? = null
    ) = PersonPageScreen(
        ui = PersonPageUi(name, items, hidden = false, mayHide = name != null, groups = groups),
        gridState = rememberLazyGridState(), catalogueEpoch = 1L,
        portrait = { Image(BitmapFactory.decodeFile(files.first { it.nameWithoutExtension == "sanne" }.path).asImageBitmap(),
            null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) },
        picture = picture, onPicture = { did += "picture ${it.name}" },
        onBack = {}, onOpen = { did += "open ${it.name}" }, onDialog = { did += "dialog $it" },
        nameDialog = {}, mergePicker = {}, onHide = {}, selectedUris = selected, onSelectionChange = { did += "select" },
        onRemoveSelected = null, confirmMerge = {}, samePerson = samePerson, onChangePortrait = onChangePortrait,
        sort = MediaSort.default, onSort = {}, narrowed = narrowed, onGroups = { did += "groups" })

    /** Waits for the photos themselves: the grid lays them out off the main thread. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun render(name: String, scales: List<Float> = listOf(1f, 2f), tiles: Boolean = true,
        content: @Composable () -> Unit) {
        var look by mutableStateOf(false to 1f)
        compose.setContent {
            val (dark, scale) = look
            AtlasGalleryTheme(dark = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    Surface(color = MaterialTheme.colorScheme.background, content = content)
                }
            }
        }
        for (scale in scales) for (dark in listOf(false, true)) {
            compose.runOnIdle { look = dark to scale }
            if (tiles) compose.waitUntil(20_000L) {
                compose.waitForIdle()
                compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            val file = File(JVM_SCREENSHOT_DIR,
                "person-788-$name-${(scale * 100).toInt()}-${if (dark) "dark" else "light"}.png")
            check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
            captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
            assertTrue("${file.name} written", file.length() > 0)
        }
    }

    @Test fun manyPhotos() = render("many") { Page(groups = "Friend, Rowing") }
    @Test fun twoPhotos() = render("two", listOf(1f)) { Page(items = photos.take(2), picture = PersonPicture.Face) }
    @Test fun noPhotos() = render("none", listOf(1f), tiles = false) { Page(items = emptyList(), picture = PersonPicture.Face) }
    @Test fun whileItLoads() = render("loading", listOf(1f), tiles = false) { Page(items = null, picture = PersonPicture.Photo(null)) }
    @Test fun withoutAName() = render("unnamed") { Page(name = null, onChangePortrait = null) }
    @Test fun aLongName() = render("long-name") { Page(name = "Anne Marie van den Berg-Jansen", groups = "Aunt") }
    @Test fun selecting() = render("selecting", listOf(1f)) { Page(selected = setOf(photos[1].uri)) }
    @Test fun aQuestion() = render("same-person") {
        Page(samePerson = { SamePersonCard(4, { Image(BitmapFactory.decodeFile(files.first().path).asImageBitmap(), null,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }) {} })
    }
    @Config(sdk = [35], qualifiers = "w780dp-h360dp-land-480dpi")
    @Test fun onItsSide() = render("side", listOf(1f)) { Page(groups = "Friend") }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { AtlasGalleryTheme { content() } }
        compose.waitForIdle()
    }

    private fun exists(tag: String) =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun thePhotoOpensAndItsPencilChangesIt() {
        show { Page() }
        compose.onNodeWithTag("atlas-person-hero").performClick()
        compose.onNodeWithContentDescription("Cover photo").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithTag("atlas-person-name").performClick()
        assertEquals(listOf("picture ${lake.name}", "chooser", "dialog ${PersonPageDialog.EditName}"), did)
        compose.onNodeWithTag("atlas-header-more").performClick()
        compose.onNodeWithText("Cover photo").assertExists()
    }

    private fun top(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
        .singleOrNull()?.takeIf { it.layoutInfo.isPlaced }?.positionInRoot?.y

    private fun touchPhoto(block: TouchInjectionScope.() -> Unit) {
        compose.onNodeWithTag("atlas-person-hero").performTouchInput(block)
        compose.waitForIdle()
    }

    private fun tiles() = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** It is most of the first screen: a finger that lands on it must move the page as it does on the photos. */
    @Test fun aDragOrAPinchOnTheLargePhotoReachesThePhotos() {
        show { Page() }
        compose.waitUntil(20_000L) { compose.waitForIdle(); tiles() }
        val rest = checkNotNull(top("atlas-person-hero"))
        val up = Offset(0f, -200f)
        touchPhoto { down(center); repeat(4) { moveBy(up / 4f) }; advanceEventTime(200); up() }
        val moved = rest - checkNotNull(top("atlas-person-hero"))
        assertTrue("the page moved $moved px", moved in 100f..210f)
        touchPhoto { down(center); repeat(4) { moveBy(-up / 2f) }; advanceEventTime(200); up() }
        assertEquals(rest, top("atlas-person-hero"))
        touchPhoto { down(center); advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100); up() }
        val pinch: TouchInjectionScope.() -> Unit = {
            pinch(center - Offset(40f, 0f), center - Offset(width * .4f, 0f),
                center + Offset(40f, 0f), center + Offset(width * .4f, 0f), 400L)
        }
        repeat(3) { if (!exists("atlas-ratio-gallery")) touchPhoto(pinch) }
        assertTrue("the real shapes", exists("atlas-ratio-gallery"))
        assertTrue("nothing was opened or selected: $did", did.none { it.startsWith("open") || it.startsWith("select") })

        // The rows of real shapes: the page is the same, and she leaves with them too.
        assertEquals(rest, top("atlas-person-hero"))
        touchPhoto { down(center); repeat(4) { moveBy(up / 4f) }; advanceEventTime(200); up() }
        val leaving = rest - checkNotNull(top("atlas-person-hero"))
        assertTrue("the rows moved $leaving px", leaving in 100f..210f)
    }

    @Test fun whoHasNoChooserHasNoPencil() {
        show { Page(name = null, onChangePortrait = null) }
        compose.onNodeWithTag("atlas-person-name").assertTextEquals("Add name")
        assertTrue(exists("atlas-person-hero") && !exists("atlas-person-portrait-target"))
    }

    @Test fun theNameStaysInItsPlaceWhenThePictureIsFoundAndWhileLookingForWords() {
        var picture by mutableStateOf<PersonPicture>(PersonPicture.Undecided)
        var narrowed by mutableStateOf(false)
        show { Page(picture = picture, narrowed = narrowed) }
        val name = compose.onNodeWithTag("atlas-person-name").getBoundsInRoot()
        compose.runOnIdle { picture = PersonPicture.Photo(null) }
        val place = compose.onNodeWithTag("atlas-person-hero-place").getBoundsInRoot()
        compose.runOnIdle { picture = PersonPicture.Photo(lake) }
        assertEquals("the photo fills the place that was kept", place,
            compose.onNodeWithTag("atlas-person-hero").getBoundsInRoot())
        compose.runOnIdle { narrowed = true }
        compose.waitForIdle()
        assertTrue("found photos get the room", !exists("atlas-person-hero"))
        assertEquals(name, compose.onNodeWithTag("atlas-person-name").getBoundsInRoot())
    }

    @Test fun aFaceIsInSightAndThePhotoFillsItsFrame() {
        val frame = 328f to 228f
        val faces = listOf(null, IndexedFaceBox(.47f, .2f, .58f, .42f), IndexedFaceBox(0f, 0f, .05f, .06f),
            IndexedFaceBox(.9f, .9f, 1f, 1f), IndexedFaceBox(.1f, .1f, .9f, .9f))
        for (aspect in listOf(.4f, .75f, 1f, 1.5f, 3f)) for (face in faces) {
            val cut = personHeroCut(frame.first, frame.second, aspect, face)
            val about = "$aspect $face $cut"
            assertEquals(about, aspect, cut.width / cut.height, .01f)
            assertTrue(about, cut.x <= 0f && cut.y <= 0f &&
                cut.x + cut.width >= frame.first - .01f && cut.y + cut.height >= frame.second - .01f)
            if (face != null) {
                val x = cut.x + (face.left + face.right) / 2 * cut.width
                val y = cut.y + (face.top + face.bottom) / 2 * cut.height
                assertTrue("$about face at $x, $y", x in 0f..frame.first && y in 0f..frame.second)
            }
        }
        // A face that is small in the photo comes closer, but never more than twice.
        assertEquals(2f, personHeroCut(328f, 228f, 1.5f, IndexedFaceBox(.5f, .3f, .53f, .35f)).height / 228f, .01f)
    }

    private companion object {
        val TILE = SemanticsMatcher("a photo") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}
