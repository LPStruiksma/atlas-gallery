package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.ByteArrayOutputStream
import java.io.File
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.FakeVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PEOPLE-FILTER-2 (#2529) in the real MainActivity, with the app's own People store: the row of faces and photos or
 * videos inside an album. Invented people with drawn faces.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class AlbumPageFilterInTheAppJvmTest : SortedPagesDriver(PICTURES, VIDEOS) {
    @Test fun aFaceLeavesThePhotosOfTheAlbumWithEverybodyChosen() {
        peopleAreKnown()
        openHarbour()
        assertEquals("most photos in this album first, and nobody who is only elsewhere", listOf("Ada", "Bo"), row())
        tap("Ada")
        shows("Ada's here, not those in the other album", newest(ADA.filter { it in HERE }), "8 photos")
        tap("Bo")
        shows("both on one photo", newest(listOf(1, 2, 3)), "3 photos")
        flip()
        shows("in the album's own order", newest(listOf(1, 2, 3)).reversed(), "3 photos")
        flip()
        shows("and back", newest(listOf(1, 2, 3)), "3 photos")

        openPhoto(newest(listOf(1, 2, 3)).first())
        back()
        shows("Back from a photo", newest(listOf(1, 2, 3)), "3 photos")
        rotate()
        shows("after turning the phone", newest(listOf(1, 2, 3)), "3 photos")

        tap("Ada")
        shows("Bo alone", newest(BO), "4 photos")
        tap("Bo")
        shows("everything again", listOf(101, 102) + newest(HERE), "16 photos and 2 videos")
    }

    @Test fun viewShowsPhotosOrVideosOfTheAlbum() {
        peopleAreKnown()
        openHarbour()
        val room = underHeader(101)
        show("videos")
        shows("the videos", listOf(101, 102), "2 videos")
        assertEquals("nobody is known on a video here", emptyList<String>(), row())
        assertEquals("no gap where the faces were", room, underHeader(101))
        show("photos")
        shows("the photos", newest(HERE), "16 photos")
        tap("Ada")
        show("videos")
        waitFor("nothing is left, and it says of what") { exists(hasText("No videos")) && exists(hasText("0 videos")) }
        assertEquals("the face that has to be tapped off is still there", listOf("Ada"), row())
        tap("Ada")
        shows("the videos again", listOf(101, 102), "2 videos")
        back()
        openHarbour()
        shows("another visit starts with everything", listOf(101, 102) + newest(HERE), "16 photos and 2 videos")
    }

    @Test fun anAlbumMadeInAtlasHasTheSame() {
        peopleAreKnown()
        makeAlbum("Summer", listOf(1, 2, 7, 12, 20, 101))
        openAlbum("Summer", made = true)
        waitFor("its faces") { row() == listOf("Bo", "Ada", "Mila") || row() == listOf("Ada", "Bo", "Mila") }
        tap("Mila")
        shows("from another folder", listOf(20), "1 photo")
        tap("Mila")
        show("videos")
        shows("its video", listOf(101), "1 video")
    }

    @Test fun picturesStaysAsItWas() {
        peopleAreKnown()
        assertEquals(emptyList<String>(), row())
        compose.onNodeWithTag("atlas-photos-view").performClick()
        waitFor("the View sheet") { exists(hasTestTag("one2-view-close")) }
        assertFalse(exists(hasTestTag("atlas-view-show-videos")))
    }

    @Test fun rendersLight() = renders("light-100")
    @Test fun rendersDarkAt200Percent() = renders("dark-200", night = true, font = 2f)

    private fun renders(look: String, night: Boolean = false, font: Float = 1f) {
        look(night, font)
        peopleAreKnown()
        openHarbour()
        waitFor("the pictures of the faces") {
            compose.onAllNodes(hasTestTag("atlas-person-face"), useUnmergedTree = true).fetchSemanticsNodes().size == 2
        }
        frame("album-2529-all-$look")
        tap("Ada")
        tap("Bo")
        shows("both", newest(listOf(1, 2, 3)), "3 photos")
        frame("album-2529-two-faces-$look")
        tap("Ada")
        tap("Bo")
        show("videos")
        shows("the videos", listOf(101, 102), "2 videos")
        frame("album-2529-videos-$look")
        compose.onNodeWithTag("atlas-photos-view").performClick()
        compose.onNodeWithTag("atlas-view-show-videos").performScrollTo()
        frame("album-2529-sheet-$look")
    }

    // ---- Steps ----------------------------------------------------------------

    private fun peopleAreKnown() {
        people.crops = MediaStoreFaceCropDecoder(RuntimeEnvironment.getApplication().contentResolver)
        waitFor("Pictures") { ids().isNotEmpty() }
        waitFor("People follows the library") { people.ready }
        people.scanPhotos(PICTURES.indices.associate { at -> at + 1L to on(at + 1).map { FakeFace(it, box(it)) } })
        people.nameGroup(ADA.size, "Ada")
        people.nameGroup(BO.size, "Bo")
        people.nameGroup(MILA.size, "Mila")
    }

    private fun openHarbour() {
        openAlbum(HARBOUR)
        waitFor("the faces") { row().size == 2 }
    }

    private fun row(): List<String> = compose.onAllNodes(hasTestTag("atlas-people-strip-face")).fetchSemanticsNodes()
        .sortedBy { it.positionInRoot.x }
        .map { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().single() }

    /** From the end of the header to photo [id]. */
    private fun underHeader(id: Int): Float {
        frames(8)
        val header = compose.onNodeWithTag("atlas-scrolling-header").fetchSemanticsNode().boundsInRoot.bottom
        return compose.onNode(tile(id), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top - header
    }

    private fun tap(person: String) {
        compose.onNode(hasTestTag("atlas-people-strip-face") and hasContentDescription(person)).performClick()
    }

    private fun show(kind: String) {
        compose.onNodeWithTag("atlas-photos-view").performClick()
        waitFor("the View sheet") { exists(hasTestTag("atlas-view-show-$kind")) }
        compose.onNodeWithTag("atlas-view-show-$kind").performScrollTo().performClick()
        compose.onNodeWithTag("one2-view-close").performClick()
        waitFor("the sheet is gone") { !exists(hasTestTag("one2-view-close")) }
    }

    private fun shows(what: String, photos: List<Int>, count: String) {
        awaitGrid(what, photos)
        if (photos.size <= 6) waitFor("$what: only $photos", { "shown ${ids()}" }) { ids() == photos }
        waitFor("$what: $count") { exists(hasText(count)) }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        frames(8)
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        val roots = compose.onAllNodes(isRoot())
        roots[roots.fetchSemanticsNodes().lastIndex].captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    private companion object {
        /** 1 to 16 are in the harbour, 17 to 24 in the hills. */
        val HERE = (1..16).toList()
        val ADA = listOf(1, 2, 3, 4, 5, 6, 8, 9, 17, 18)
        val BO = listOf(1, 2, 3, 7)
        val MILA = listOf(20, 21, 22)

        fun on(n: Int): List<Int> = listOf(ADA, BO, MILA).mapIndexedNotNull { who, photos -> who.takeIf { n in photos } }
        fun box(who: Int) = IndexedFaceBox(0.02f + who * 0.33f, 0.25f, 0.32f + who * 0.33f, 0.65f)

        val PICTURES = (1..24).map { n ->
            FakePicture(name(n), "Pictures/${if (n in HERE) HARBOUR else HILLS}/", NOW - days(n) * 3_600_000L,
                file = { drawn(n) })
        }
        val VIDEOS = listOf(101L, 102L).map { id ->
            FakeVideo(id, "wave_$id.mp4", "Pictures/$HARBOUR/", NOW + (103 - id) * 3_600_000L, 9_000)
        }

        /** A coloured square with a drawn head for everybody on it. */
        fun drawn(n: Int): ByteArray = ByteArrayOutputStream().also { out ->
            Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888).run {
                val canvas = Canvas(this)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                canvas.drawColor(Color.HSVToColor(floatArrayOf(n * 15f % 360f, 0.3f, 0.85f)))
                for (who in on(n)) {
                    val at = box(who)
                    val x = (at.left + at.right) * 240f
                    fun color(vararg of: Long) { paint.color = of[who].toInt() }
                    color(0xFF3B2A20, 0xFF1F1C22, 0xFFB5713A); canvas.drawCircle(x, 190f, 62f, paint)
                    color(0xFFE9B994, 0xFFB98058, 0xFFF2CFB2); canvas.drawCircle(x, 208f, 48f, paint)
                    color(0xFF35506B, 0xFF466B4F, 0xFF7A3E48); canvas.drawOval(x - 72f, 262f, x + 72f, 420f, paint)
                    paint.color = 0xFF2A2320.toInt()
                    canvas.drawCircle(x - 17f, 204f, 5f, paint); canvas.drawCircle(x + 17f, 204f, 5f, paint)
                }
                compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }.toByteArray()
    }
}
