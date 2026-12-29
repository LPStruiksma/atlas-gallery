package nl.atlas.gallery

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featurepersistence.HiddenMediaStore
import nl.atlas.gallery.featuresearch.UtilityType
import nl.atlas.gallery.testkit.CameraFile
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.FakeVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * COLLECT-1 (#576) in the real MainActivity: the rows "By type" in Collections and the page behind
 * each, over a library where every type has photos that belong to it and photos that only look like
 * it. The files are real files with what a camera writes into them. Synthetic pictures only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class MediaTypesInTheAppJvmTest : TypePagesDriver() {
    @Test fun eachTypeHasARowWithWhatBelongsToIt() {
        openCollections()
        val rows = UtilityType.entries.mapNotNull { type -> rowText(type)?.let { type to it } }
        assertEquals(listOf(
            UtilityType.VIDEO to "Videos, 4 videos, latest ${date(1)}",
            UtilityType.SCREENSHOT to "Screenshots, 12 photos, latest ${date(SHOTS.minOf(::days))}",
            UtilityType.RECENTLY_ADDED to "Recently added, 4 photos and 1 video, latest ${date(0, NOW - DAY_MILLIS)}",
            UtilityType.SELFIE to "Selfies, 8 photos, latest ${date(SELFIES.minOf(::days))}",
            UtilityType.PANORAMA to "Panoramas, 3 photos, latest ${date(PANORAMAS.minOf(::days))}",
            UtilityType.SLOW_MOTION to "Slow motion, 1 video, latest ${date(1)}",
            UtilityType.LARGE_FILE to "Large files, 4 photos and 1 video, latest ${date(4)}"), rows)
        // Under the rows with names, above Hidden and Trash.
        compose.onNodeWithTag(LANDING).performScrollToNode(hasTestTag("atlas-albums-hidden-row"))
        assertTrue(top("atlas-collections-type-large_file") < top("atlas-albums-hidden-row"))
        compose.onNodeWithTag(LANDING).performScrollToNode(hasTestTag("atlas-collections-types"))
        assertTrue(top("atlas-collections-category-stories") < top("atlas-collections-types"))
    }

    @Test fun eachPageShowsWhatItsRowCountsAndBackIsTheRow() {
        openCollections()
        for ((type, expected) in mapOf(
            UtilityType.VIDEO to listOf(101, 102, 103, 104),
            UtilityType.SCREENSHOT to newest(SHOTS),
            // The order it is about: when it came, whatever day it was taken.
            UtilityType.RECENTLY_ADDED to ADDED,
            UtilityType.SELFIE to newest(SELFIES),
            UtilityType.PANORAMA to newest(PANORAMAS),
            UtilityType.SLOW_MOTION to listOf(101),
            UtilityType.LARGE_FILE to listOf(104) + largest(LARGE))) {
            openType(type)
            awaitGrid(type.label, expected)
            waitFor("exactly those") { ids().size == expected.size }
            assertLine(when (type) {
                UtilityType.RECENTLY_ADDED -> "Date added"
                UtilityType.LARGE_FILE -> "Size, largest first"
                else -> "Date taken, newest first"
            })
            back()
            waitFor("its row in Collections") { exists(row(type)) }
        }
    }

    @Test fun aTypeSortsAndSearchesLikeEveryAlbumAndKeepsItsOrder() {
        openCollections()
        openType(UtilityType.SCREENSHOT)
        awaitGrid("as in Pictures", newest(SHOTS))
        aToZ()
        awaitGrid("A to Z", names(SHOTS))
        // "beach" is also on photos that are no screenshot.
        searchHere("beach")
        val found = SHOTS.filter { it in BEACHES }
        awaitGrid("the screenshots of a beach", names(found))
        waitFor("only those") { ids().size == found.size }
        assertLine("File name, A to Z")

        openPhoto(names(found)[1])
        assertEquals("the viewer pages through them", names(found), model.rotation.viewer?.items?.map { it.id.toInt() })
        rotate()
        waitFor("the photo after the rotation") { exists(hasTestTag("atlas-viewer")) }
        back()
        awaitGrid("the search behind it", names(found))
        compose.onNodeWithTag(PAGE_FIELD).performTextClearance()
        awaitGrid("all of them again", names(SHOTS))

        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures") { ids().isNotEmpty() && !exists(title(UtilityType.SCREENSHOT)) }
        assertLine("Date taken, newest first")
        openCollections()
        openType(UtilityType.SCREENSHOT)
        awaitGrid("A to Z on the next visit", names(SHOTS))
        back()
        openType(UtilityType.SELFIE)
        awaitGrid("another type has its own", newest(SELFIES))
    }

    /** "Date added" and "largest first" are where these two open, not where they have to stay. */
    @Test fun theTwoWithAnOrderOfTheirOwnSortToo() {
        openCollections()
        openType(UtilityType.RECENTLY_ADDED)
        awaitGrid("the last one first", ADDED)
        pick("date_created")
        awaitGrid("by the day it was taken", listOf(103) + newest(ADDED - 103))
        assertLine("Date taken, newest first")
        pick("added")
        awaitGrid("the last one first again", ADDED)
        back()
        openType(UtilityType.LARGE_FILE)
        awaitGrid("largest first", listOf(104) + largest(LARGE))
        flip()
        awaitGrid("smallest first", largest(LARGE).asReversed() + 104)
        rotate()
        awaitGrid("a turned phone", largest(LARGE).asReversed() + 104)
        assertLine("Size, smallest first")
    }

    /** To the grid below, "Date added" and Random are both an order without days. */
    @Test fun aShuffleOfWhatCameLastStartsAtTheTop() {
        // In the last minute: a photo from the future did not come lately.
        repeat(60) { library.add(FakePicture("beach_more_%02d.png".format(it), CAMERA, NOW, addedAtMillis = NOW - (60 - it) * 1_000L)) }
        openCollections()
        openType(UtilityType.RECENTLY_ADDED)
        val last = PICTURES.size + 60
        awaitGrid("the last one first", List(60) { last - it })
        // Null for the moment in which the page has no grid: it is being put in another order.
        fun scrolled() = compose.onAllNodes(hasTestTag("atlas-timeline-grid")).fetchSemanticsNodes().firstOrNull()
            ?.config?.get(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke()
        pick("random")
        waitFor("another order from the top", { "at ${scrolled()}, ${ids()}" }) {
            scrolled() == 0f && ids().let { it.isNotEmpty() && it != it.sortedDescending() }
        }
        pick("added")
        waitFor("the last one first again", { "at ${scrolled()}, ${ids()}" }) { scrolled() == 0f && ids().firstOrNull() == last }
    }

    @Test fun aPageSurvivesARotationWithItsRowsStillToBeCounted() {
        openCollections()
        for ((type, expected) in listOf(UtilityType.SELFIE to newest(SELFIES), UtilityType.RECENTLY_ADDED to ADDED)) {
            openType(type)
            awaitGrid(type.label, expected)
            rotate()
            awaitGrid("a turned phone", expected)
            assertTrue(exists(title(type)))
            back()
            waitFor("Collections") { exists(row(type)) }
        }
    }

    @Test fun aNewPhotoComesOntoThePageAndItsRow() {
        openCollections()
        openType(UtilityType.SCREENSHOT)
        awaitGrid("before", newest(SHOTS))
        library.add(FakePicture("beach_new.png", SCREENSHOTS, NOW, addedAtMillis = NOW))
        val new = PICTURES.size + 1
        awaitGrid("the new one first", listOf(new) + newest(SHOTS))
        back()
        waitFor("13 screenshots") { rowText(UtilityType.SCREENSHOT)?.startsWith("Screenshots, 13 photos") == true }
        openType(UtilityType.RECENTLY_ADDED)
        awaitGrid("and it is the last one added", listOf(new) + ADDED)
        back()
        // A selfie is one as soon as its file was read.
        openType(UtilityType.SELFIE)
        library.add(FakePicture("beach_selfie.jpg", CAMERA, NOW, file = { camera(CameraFile.FRONT_LENS) }))
        awaitGrid("the new selfie first", listOf(new + 1) + newest(SELFIES))
    }

    /** The setting is read when the page is built, so another choice comes with a turn of the phone. */
    @Test fun aHiddenAlbumIsNotOnThePageNorInTheRow() {
        fun hide(vararg albums: AlbumBucketKey) {
            HiddenAlbums.write(HiddenAlbums.preferences(RuntimeEnvironment.getApplication()), albums.toSet())
            rotate()
        }
        openCollections()
        openType(UtilityType.SCREENSHOT)
        awaitGrid("without the hidden album", newest(SHOTS))
        hide()
        awaitGrid("shown again", newest(SHOTS + 60))
        hide(PRIVATE, AlbumBucketKey("external_primary", SCREENSHOTS))
        waitFor("nothing left") { ids().isEmpty() && exists(hasText("No screenshots")) }
        assertTrue("the page stays, with its title", exists(title(UtilityType.SCREENSHOT)))
        back()
        waitFor("Collections without that row") { rowText(UtilityType.VIDEO) != null && rowText(UtilityType.SCREENSHOT) == null }
        assertEquals("the video in that album is hidden too", "Videos, 3 videos, latest ${date(1)}", rowText(UtilityType.VIDEO))
    }

    /** The full list waits for the count, or the place of a type's row is clamped to a shorter list. */
    @Test fun thePlaceOfATypesRowIsThereAfterARotation() {
        look(font = 2f)
        openCollections()
        compose.onNodeWithTag(LANDING).performScrollToNode(row(UtilityType.PANORAMA))
        frames(20)
        val before = top("atlas-collections-type-panorama")
        rotate()
        waitFor("the row") { exists(row(UtilityType.PANORAMA)) }
        frames(20)
        assertEquals(before, top("atlas-collections-type-panorama"), 1f)
    }

    @Test fun thePlaceInCollectionsIsThereAfterAPage() {
        openCollections()
        compose.onNodeWithTag(LANDING).performScrollToNode(row(UtilityType.LARGE_FILE))
        frames(20)
        val before = top("atlas-collections-type-large_file")
        compose.onNode(row(UtilityType.LARGE_FILE)).performSemanticsAction(SemanticsActions.OnClick)
        awaitGrid("Large files", listOf(104) + largest(LARGE))
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToIndex(0)
        back()
        waitFor("the row") { exists(row(UtilityType.LARGE_FILE)) }
        frames(20)
        assertEquals(before, top("atlas-collections-type-large_file"), 1f)
    }
}

/** The app over a library where every type has media that belong to it and media that only look like it. */
internal abstract class TypePagesDriver : SortedPagesDriver(PICTURES, VIDEOS) {
    /** Before the app starts: photo 62 is hidden, and so is the album that holds screenshot 60. */
    @get:Rule(order = -3) val hidden = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            HiddenAlbums.write(HiddenAlbums.preferences(app), setOf(PRIVATE))
            HiddenMediaStore(app).use { check(it.hide(listOf("external_primary/62"))) }
        }
    }

    @Before fun theAppIsUp() = waitFor("Pictures") { ids().isNotEmpty() }

    protected fun openCollections() {
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag(LANDING)) }
        // Every file is read: the row of a type that needs it is there, and nothing is still looking.
        waitFor("the types", { ShadowLog.getLogsForTag("AtlasFileMarks").joinToString("\n") { "${it.msg} ${it.throwable}" } }) {
            rowText(UtilityType.SELFIE)?.startsWith("Selfies, 8 photos") == true &&
                rowText(UtilityType.PANORAMA)?.startsWith("Panoramas, 3 photos") == true
        }
    }

    protected fun openType(type: UtilityType) {
        waitFor("Collections") { exists(hasTestTag(LANDING)) }
        waitFor("the row of ${type.label}") { rowText(type) != null }
        compose.onNode(row(type)).performSemanticsAction(SemanticsActions.OnClick) // it may stand behind the slab
        waitFor("the page") { exists(title(type)) && ids().isNotEmpty() }
    }

    /** What TalkBack reads for the row; null when there is none in the list. */
    protected fun rowText(type: UtilityType): String? {
        if (runCatching { compose.onNodeWithTag(LANDING).performScrollToNode(row(type)) }.isFailure) return null
        return compose.onAllNodes(row(type)).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
    }

    protected fun top(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    protected companion object {
        const val LANDING = "atlas-collections-list"
        const val SCREENSHOTS = "Pictures/Screenshots/"
        const val CAMERA = "DCIM/Camera/"
        const val DAY_MILLIS = 86_400_000L
        /** "Recently added" looks at the clock of this machine. */
        val NOW = System.currentTimeMillis()
        val PRIVATE = AlbumBucketKey("external_primary", "Pictures/Private/Screenshots/")

        fun row(type: UtilityType) = hasTestTag("atlas-collections-type-" + type.name.lowercase())
        fun title(type: UtilityType) = hasTestTag("atlas-header-title") and hasText(type.label)
        fun date(days: Long, from: Long = NOW - TAKEN_AGO): String = java.text.DateFormat
            .getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(from - days * 3_600_000L))

        /** Everything was taken long ago, so only the date added makes something recent. */
        const val TAKEN_AGO = 400 * DAY_MILLIS
        val SHOTS = (31..42).toList()
        val SELFIES = (43..50).toList()
        val PANORAMAS = (51..53).toList()
        val LARGE = (54..57).toList()
        /** The last one first. */
        val ADDED = listOf(33, 5, 103, 45, 17)
        val ADDED_DAYS = mapOf(33 to 1, 5 to 2, 103 to 3, 45 to 20, 17 to 29)

        fun picture(n: Int): ByteArray = ByteArrayOutputStream().also { out ->
            Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).run {
                eraseColor(android.graphics.Color.HSVToColor(floatArrayOf(n * 5f, .5f, .8f)))
                compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
        }.toByteArray()
        fun camera(lens: String? = null, xmp: String? = null, samsung: List<Pair<Int, String>> = emptyList(), n: Int = 1) =
            CameraFile(lens, xmp, samsung, picture = picture(n)).bytes()

        val PICTURES = (1..62).map { n ->
            val jpg = name(n).replace(".png", ".jpg")
            val taken = NOW - TAKEN_AGO - days(n) * 3_600_000L
            val plain = FakePicture(name(n), CAMERA, taken,
                color = android.graphics.Color.HSVToColor(floatArrayOf(n * 5f, 0.55f, 0.8f)),
                addedAtMillis = ADDED_DAYS[n]?.let { NOW - it * DAY_MILLIS } ?: taken)
            when (n) {
                in SHOTS -> plain.copy(folder = SCREENSHOTS)
                in 43..46 -> plain.copy(name = jpg, file = { camera(CameraFile.FRONT_LENS, n = n) })
                in 47..50 -> plain.copy(name = jpg, file = { camera(samsung = listOf(CameraFile.SAMSUNG_SELFIE), n = n) })
                51 -> plain.copy(name = jpg, file = { camera(samsung = listOf(CameraFile.SAMSUNG_PANORAMA), n = n) })
                52, 53 -> plain.copy(name = jpg, file = { camera(xmp = CameraFile.photoSphere(), n = n) })
                in LARGE -> plain.copy(sizeBytes = 100_000_000L + n)
                // These only look like it.
                58 -> plain.copy(name = "PANO_beach.jpg", file = { camera(n = n) })
                59 -> plain.copy(name = "selfie_front_camera.jpg",
                    file = { camera("Pixel 7 back camera 6.81mm f/1.85", n = n) })
                60 -> plain.copy(folder = PRIVATE.relativePath)
                // A camera's file that cannot be opened.
                61 -> plain.copy(name = jpg, file = { throw FileNotFoundException("synthetic: no file") })
                62 -> plain.copy(name = "hidden.jpg", file = { camera(CameraFile.FRONT_LENS, n = n) })
                else -> plain
            }
        }
        val VIDEOS = listOf(
            FakeVideo(101, "wave.mp4", CAMERA, NOW - TAKEN_AGO - 3_600_000L, 9_000, captureFps = 240),
            FakeVideo(102, "slowmo_240fps.mp4", CAMERA, NOW - TAKEN_AGO - 2 * 3_600_000L, 9_000, captureFps = 30),
            FakeVideo(103, "recording.mp4", SCREENSHOTS, NOW - TAKEN_AGO - 3 * 3_600_000L, 9_000,
                addedAtMillis = NOW - 3 * DAY_MILLIS),
            FakeVideo(104, "long.mp4", CAMERA, NOW - TAKEN_AGO - 4 * 3_600_000L, 9_000, sizeBytes = 4_000_000_000L))
    }
}
