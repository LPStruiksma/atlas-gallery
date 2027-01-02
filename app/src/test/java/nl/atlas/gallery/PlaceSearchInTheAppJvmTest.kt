package nl.atlas.gallery

import android.Manifest
import android.graphics.Bitmap
import android.media.ExifInterface
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.lifecycle.Lifecycle
import java.io.File
import java.nio.file.Files
import java.util.Locale
import kotlin.math.abs
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PLACE-SEARCH (#2553) in the real MainActivity, over drawn pictures whose files say where they were
 * taken. Invented people: Nora, the mother, is on photos 11 to 14 and Daan, the brother, on 15 to 17.
 * Photos 12, 13, 16 and 20 are from Paris, 3, 14 and 18 from Amsterdam, 5 and 6 say nothing, and all
 * others are from Utrecht.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PlaceSearchInTheAppJvmTest : PersonYearsDriver(pictures(), ::faces) {
    private fun openWithAFamily() {
        openPeople(mapOf(4 to "Nora", 3 to "Daan"))
        give("Nora", PersonGroups("Mother", setOf("Family")))
        give("Daan", PersonGroups("Brother", setOf("Family")))
    }

    private fun give(name: String, groups: PersonGroups) {
        val person = people.review().names.entries.single { it.value == name }.key
        people.host.setPersonGroups(person, people.groupsFile().read().members[person.value] ?: PersonGroups(), groups)
    }

    private fun openSearch() {
        click("atlas-nav-search")
        waitFor("the search bar") { exists("atlas-search-scope-library") }
        click("atlas-search-scope-library")
        waitFor("the Search tab") { exists(FIELD) }
        settle()
    }

    private fun search(words: String) {
        compose.onNodeWithTag(FIELD).performTextClearance()
        type(FIELD, words)
        compose.onNodeWithTag(FIELD).performImeAction()
        settle()
    }

    private fun shown(): List<Int> = nodes(SemanticsMatcher("a photo") {
        TILE.matches(it.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
    }).sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { TILE.matchEntire(it.config[SemanticsProperties.TestTag])!!.groupValues[1].toInt() }

    private fun awaitPhotos(what: String, expected: List<Int>) =
        waitFor(what, { "expected $expected, shown ${shown()}" }) { shown() == expected }

    private fun field(tag: String = FIELD) = node(tag).config.getOrNull(SemanticsProperties.EditableText)?.text

    @Test fun myFamilyInParis() {
        openWithAFamily()
        openSearch()
        waitFor("where the latest photos are from") { exists("atlas-search-start-place") }
        // Typed before or after Atlas knows its places: the same question.
        search("my family in Paris")
        waitFor("both chips") { exists("atlas-search-group-chip") && exists(CHIP) }
        assertEquals("Paris", text(CHIP))
        assertEquals("", field().orEmpty())
        // The keyboard covered half of the answer: Search puts it away.
        compose.onNodeWithTag(FIELD).assertIsNotFocused()
        awaitPhotos("Nora and Daan in Paris", listOf(16, 13, 12))
        turnThePhone()
        waitFor("the chip again") { exists(CHIP) }
        awaitPhotos("the same photos", listOf(16, 13, 12))
        click("atlas-search-group-remove")
        awaitPhotos("everything from Paris", listOf(20, 16, 13, 12))
        click(CHIP)
        waitFor("nothing asked, and both are remembered") { !exists(CHIP) && exists(hasText("Family in Paris")) }
        click(hasText("Family in Paris"))
        awaitPhotos("asked again", listOf(16, 13, 12))
    }

    @Test fun aPlaceIsOfferedWhileItIsTyped() {
        openWithAFamily()
        openSearch()
        waitFor("the places") { exists("atlas-search-start-place") }
        type(FIELD, "my mother in ams")
        waitFor("the town") { exists(OFFER) }
        assertEquals("Amsterdam North Holland, The Netherlands · 3 photos", text(OFFER))
        click(OFFER)
        waitFor("its chip") { exists(CHIP) }
        assertEquals("the rest of the words stays", "my mother", field())
        compose.onNodeWithTag(FIELD).performImeAction()
        awaitPhotos("Nora in Amsterdam", listOf(14))
        search("in Berlin")
        waitFor("nothing is from there") { shown().isEmpty() }
    }

    @Test fun withoutAccessItSaysWhatItNeedsAndGoesOnOnceItHasIt() {
        val app = shadowOf(RuntimeEnvironment.getApplication())
        app.denyPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        openWithAFamily()
        openSearch()
        waitFor("the way to allow it") { exists("atlas-search-places-allow") }
        type(FIELD, "my family in Paris")
        waitFor("what it needs") { exists("atlas-search-place-access") }
        app.grantPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        // Android's question lies over Atlas and goes away.
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor("it is allowed") { !exists("atlas-search-place-access") }
        compose.onNodeWithTag(FIELD).performImeAction()
        awaitPhotos("Nora and Daan in Paris", listOf(16, 13, 12))
    }

    @Test fun thePicturesBarKnowsPlacesToo() {
        openWithAFamily()
        click("atlas-nav-photos")
        waitFor("Pictures") { shown().isNotEmpty() }
        click("atlas-nav-search")
        waitFor("the bar") { exists(BAR) }
        settle()
        type(BAR, "parij")
        // The places come in while the word is there.
        waitFor("Paris is offered") { exists("atlas-scoped-place-suggestion") }
        assertTrue(text("atlas-scoped-place-suggestion"), "4 photos" in text("atlas-scoped-place-suggestion"))
        click("atlas-scoped-place-suggestion")
        awaitPhotos("everything from Paris", listOf(20, 16, 13, 12))
        assertEquals("", field(BAR))
        type(BAR, "my mother")
        compose.onNodeWithTag(BAR).performImeAction()
        awaitPhotos("Nora in Paris", listOf(13, 12))
        assertFalse("one place at a time", exists("atlas-scoped-place-suggestion"))
    }

    companion object {
        const val FIELD = "atlas-search-field"
        const val BAR = "atlas-scoped-search-field"
        const val CHIP = "atlas-search-place-chip"
        const val OFFER = "atlas-search-place-suggestion"
        val TILE = Regex("atlas-(?:timeline|grid|ratio)-media-(\\d+)(?:-photo)?")
        fun faces(photo: Long): List<FakeFace> = listOfNotNull(
            FakeFace(2).takeIf { photo in 11..14 }, FakeFace(3).takeIf { photo in 15..17 })

        fun pictures(): List<ChangingPicture> {
            val folder = Files.createTempDirectory("places").toFile()
            val paris = photo(File(folder, "paris.jpg"), 48.8584, 2.2945)
            val amsterdam = photo(File(folder, "amsterdam.jpg"), 52.3600, 4.8852)
            val utrecht = photo(File(folder, "utrecht.jpg"), 52.0907, 5.1214)
            return (1L..20L).map { n ->
                ChangingPicture(n, "IMG_$n.jpg", "Pictures/ATLAS-Years/", taken(2021, 5, n.toInt()), image = when (n) {
                    12L, 13L, 16L, 20L -> paris
                    3L, 14L, 18L -> amsterdam
                    5L, 6L -> null
                    else -> utrecht
                })
            }
        }

        fun photo(file: File, latitude: Double, longitude: Double): File {
            Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).run {
                eraseColor(0xFF2F7F86.toInt())
                file.outputStream().use { compress(Bitmap.CompressFormat.JPEG, 90, it) }
            }
            return takenAt(file, latitude, longitude)
        }

        /** Writes into [file], a JPEG, where it was taken. */
        fun takenAt(file: File, latitude: Double, longitude: Double): File {
            fun degrees(value: Double): String = abs(value).let { v ->
                val minutes = (v - v.toInt()) * 60
                String.format(Locale.ROOT, "%d/1,%d/1,%d/1000", v.toInt(), minutes.toInt(), ((minutes - minutes.toInt()) * 60_000).toInt())
            }
            ExifInterface(file.path).run {
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, degrees(latitude))
                setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, if (latitude < 0) "S" else "N")
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE, degrees(longitude))
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, if (longitude < 0) "W" else "E")
                saveAttributes()
            }
            return file
        }
    }
}
