package nl.atlas.gallery.featureintents

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #800 in the real MainActivity: another app asks for photos. Pictures of every page of the picker
 * in the Editorial look, and the walk between them. Stock photos, invented names.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ExternalPickerLookJvmTest {
    private val files = listOf(1018, 1019, 1022, 1035, 1036, 1039, 1044, 1052, 1053, 509, 515, 557, 559, 573)
        .map { n -> javaClass.getResourceAsStream("/trip-route/p$n.jpg")!!.use { it.readBytes() } }
    private val folders = listOf("DCIM/Camera/", "Pictures/Lisbon/", "Pictures/Garden/", "Pictures/Long weekend by the sea/",
        "Pictures/Recipes/")
    /** Newest first, ids 1 to 56, four days. */
    private val library = FakeMediaLibrary(List(56) { i ->
        FakePicture("IMG_800_$i.jpg", folders[i % folders.size], 1_790_000_000_000L - i / 14 * 86_400_000L - i * 60_000L,
            file = { files[i % files.size] })
    })
    private val compose = createEmptyComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)
    private lateinit var scenario: ActivityScenario<MainActivity>

    @After fun noInventedPeople() { PickerPeople.replaceForTest = null }

    private fun open(type: String = "image/*", multiple: Boolean = true) {
        scenario = ActivityScenario.launchActivityForResult(
            Intent(RuntimeEnvironment.getApplication() as Context, MainActivity::class.java)
                .setAction(Intent.ACTION_GET_CONTENT).setType(type).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple))
    }

    private fun people() {
        val names = listOf("Ada", "Grace", "Noor", "Long-named Wilhelmina")
        PickerPeople.replaceForTest = PickerPeople(
            people = names.mapIndexed { i, name -> PickerPerson("p$i", name) },
            available = true,
            mediaUris = { key -> (1L..56L).filter { it % 4 == key.drop(1).toLong() }
                .mapTo(HashSet()) { "content://media/external_primary/images/media/$it" } },
            avatar = { person, modifier ->
                val bytes = files[person.key.drop(1).toInt() + 3]
                Image(BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap(), null, modifier,
                    contentScale = ContentScale.Crop)
            }
        )
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }
    private fun exists(what: SemanticsMatcher) = compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()
    private fun exists(tag: String) = exists(hasTestTag(tag))
    private fun waitFor(what: String, reached: () -> Boolean) {
        val until = System.nanoTime() + 30_000_000_000L
        while (!reached()) {
            if (System.nanoTime() > until)
                throw AssertionError("not reached: $what\n" + compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE))
            frames(1)
        }
    }
    private fun tap(tag: String) {
        waitFor(tag) { exists(tag) }
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun shot(name: String) {
        frames(40)
        val file = File(JVM_SCREENSHOT_DIR, "pick800-$name.png")
        file.delete()
        compose.onAllNodes(isRoot()).onFirst()
            .captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.path, file.exists())
    }

    private fun everyLook(name: String, ready: () -> Boolean) {
        shot("$name-light")
        for ((label, night, font) in listOf(Triple("dark", "+night", 1f), Triple("large", "+notnight", 2f), Triple("", "+notnight", 1f))) {
            scenario.onActivity { }
            RuntimeEnvironment.setQualifiers(night)
            RuntimeEnvironment.setFontScale(font)
            scenario.recreate()
            waitFor("$name again in $label") { ready() }
            if (label.isNotEmpty()) shot("$name-$label")
        }
    }

    private fun photo(id: Int) = "atlas-timeline-media-$id"

    @Test fun picturesOfEveryPage() {
        people()
        open()
        waitFor("the photos") { exists(photo(1)) }
        shot("none")
        tap(photo(2)); tap(photo(5))
        everyLook("pictures") { exists(photo(1)) }
        tap(ExternalPickerTags.TAB_ALBUMS)
        everyLook("albums") { exists("atlas-album-card") }
        compose.onAllNodes(hasTestTag("atlas-album-card")).onFirst().performClick()
        waitFor("an album") { exists(ExternalPickerTags.ALBUM_BACK) }
        everyLook("album") { exists(ExternalPickerTags.ALBUM_BACK) && exists(photo(1)) }
        tap(ExternalPickerPeopleTags.TAB)
        everyLook("people") { exists(ExternalPickerPeopleTags.row("p1")) }
        tap(ExternalPickerPeopleTags.row("p1"))
        everyLook("person") { exists(ExternalPickerPeopleTags.PERSON_BACK) && exists(photo(1)) }
        scenario.close()
    }

    @Test fun nothingToChooseAndNoPeople() {
        PickerPeople.replaceForTest = PickerPeople(emptyList(), false, { null }, { _, _ -> })
        open("video/*")
        waitFor("nothing of this kind") { exists(ExternalPickerTags.EMPTY) }
        shot("empty")
        scenario.close()
        open()
        waitFor("the photos") { exists(photo(1)) }
        tap(ExternalPickerPeopleTags.TAB)
        waitFor("no people") { exists(ExternalPickerPeopleTags.EMPTY) }
        shot("no-people")
        scenario.close()
    }

    @Test fun aPhotoThatCannotBeOpened() {
        scenario = ActivityScenario.launchActivityForResult(
            Intent(RuntimeEnvironment.getApplication() as Context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://synthetic.gone/1"), "image/jpeg"))
        waitFor("it says so") { exists(ExternalViewerTags.ERROR) }
        shot("cannot-open")
        scenario.close()
    }

    @Test fun aPersonIsFoundByNameAndTheChoiceGoesBackToTheOtherApp() {
        people()
        open()
        tap(ExternalPickerPeopleTags.TAB)
        tap("atlas-search-expand")
        waitFor("the field") { exists(FIELD) }
        compose.onNodeWithTag(FIELD).performTextReplacement("nobody")
        waitFor("nobody is called that") { exists(hasText("No one called “nobody”")) }
        shot("people-no-match")
        compose.onNodeWithTag(FIELD).performTextReplacement("gra")
        waitFor("only Grace") { exists(ExternalPickerPeopleTags.row("p1")) && !exists(ExternalPickerPeopleTags.row("p0")) }
        shot("people-search")
        tap(ExternalPickerPeopleTags.row("p1"))
        tap(photo(5))
        tap(photo(1))
        tap(ExternalPickerPeopleTags.PERSON_BACK)
        waitFor("her name still in the field") { exists(hasTestTag(FIELD) and hasText("gra")) }
        assertFalse("and still only Grace", exists(ExternalPickerPeopleTags.row("p0")))
        tap(ExternalPickerTags.TAB_PICTURES)
        waitFor("both choices kept") { exists(hasTestTag(ExternalPickerTags.DONE) and hasText("Done (2)")) }
        tap(ExternalPickerTags.DONE)
        val clip = answer().also { assertEquals(Activity.RESULT_OK, it.resultCode) }.resultData!!.clipData!!
        assertEquals("in the order of choosing", listOf(5L, 1L),
            List(clip.itemCount) { ContentUris.parseId(clip.getItemAt(it).uri) })
    }

    @Test fun cancelStandsOnEveryPageAndHandsBackNothing() {
        open()
        tap(photo(1))
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToIndex(50)
        waitFor("the headline passed into the bar") { exists(hasTestTag(ExternalPickerTags.TITLE) and hasText("Choose photos")) }
        shot("scrolled")
        assertTrue("Cancel stays in reach", exists(ExternalPickerTags.CANCEL))
        tap(ExternalPickerTags.TAB_ALBUMS)
        tap("atlas-album-sort")
        waitFor("the orders") { exists("atlas-album-sort-name") }
        assertFalse("the user's own order belongs to the Albums page", exists("atlas-album-sort-custom"))
        tap("atlas-album-sort-name")
        tap("atlas-search-expand")
        waitFor("the field") { exists(FIELD) }
        compose.onNodeWithTag(FIELD).performTextReplacement("lisb")
        waitFor("one album") { compose.onAllNodes(hasTestTag("atlas-album-card")).fetchSemanticsNodes().size == 1 }
        tap("atlas-album-card")
        waitFor("its name is the headline") { exists(hasTestTag(ExternalPickerTags.TITLE) and hasText("Lisbon")) }
        // They come later, and a tap while the header is laid out again for them is lost.
        waitFor("its photos") { exists(photo(2)) }
        tap(ExternalPickerTags.CANCEL)
        assertEquals(Activity.RESULT_CANCELED, answer().resultCode)
    }

    /** The app has finished: what the other app gets. */
    private fun answer(): Instrumentation.ActivityResult {
        waitFor("the picker closes") {
            var closing = true
            if (scenario.state != Lifecycle.State.DESTROYED) scenario.onActivity { closing = it.isFinishing }
            closing
        }
        return scenario.result
    }

    private companion object {
        const val FIELD = "atlas-scoped-search-field"
    }
}
