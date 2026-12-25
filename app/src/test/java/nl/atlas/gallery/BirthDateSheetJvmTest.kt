package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextRange
import java.time.LocalDate
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurepeopleui.BirthDateDraft
import nl.atlas.gallery.featurepeopleui.BirthDateSheet
import nl.atlas.gallery.testkit.OpenWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** YEARS-1 (#586): the birth date sheet by itself, with its keyboard focus. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rGB-$JVM_SCREENSHOT_QUALIFIERS")
class BirthDateSheetJvmTest {
    private val today = LocalDate.of(2026, 11, 6)
    private val saved = ArrayList<LocalDate?>()

    private fun open(draft: BirthDateDraft, check: OpenWindows.() -> Unit) = OpenWindows {
        AtlasGalleryTheme(dark = false) { BirthDateSheet("Mila", draft, today, onDismiss = {}, onSave = { saved += it }) }
    }.use(check)

    private fun OpenWindows.note() = node("$SHEET-note").config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

    @Test fun threeNumbersAreEnough() = open(BirthDateDraft(null)) {
        assertTrue("the keyboard is there at once", focused("$SHEET-day"))
        assertNull(find("$SHEET-clear"))
        type("$SHEET-day", "20")
        assertTrue("a full field moves on", focused("$SHEET-month"))
        type("$SHEET-month", "08")
        assertTrue(focused("$SHEET-year"))
        type("$SHEET-year", "20 03")
        assertEquals("only numbers", "2003", text("$SHEET-year"))
        assertEquals("the date in words", "20 August 2003", note())
        done("$SHEET-year")
        assertEquals("the keyboard's Done saves", listOf<LocalDate?>(LocalDate.of(2003, 8, 20)), saved)
    }

    @Test fun aSavedDateIsReplacedByTypingAndCanBeCleared() = open(BirthDateDraft(LocalDate.of(2003, 8, 20))) {
        assertEquals(listOf("20", "8", "2003"), listOf("day", "month", "year").map { text("$SHEET-$it") })
        assertEquals("the number is selected", TextRange(0, 2), selection("$SHEET-day"))
        assertEquals("the other two are not", listOf(TextRange(1), TextRange(4)), listOf("month", "year").map { selection("$SHEET-$it") })
        type("$SHEET-day", "1")
        assertEquals("1 August 2003", note())
        type("$SHEET-day", "2")
        assertEquals("the next one is, once you are there", TextRange(0, 1), selection("$SHEET-month"))
        type("$SHEET-month", "9")
        assertEquals("12 September 2003", note())
        click("$SHEET-clear")
        assertEquals(listOf<LocalDate?>(null), saved)
    }

    @Test fun onlyAFullDateIsCalledWrongAndItIsNeverSaved() {
        for ((day, month, year) in listOf(Triple("31", "2", "2003"), Triple("20", "13", "2003"), Triple("7", "11", "2026"),
            Triple("20", "8", "1899"))) open(BirthDateDraft(null)) {
            type("$SHEET-day", day)
            type("$SHEET-month", month)
            type("$SHEET-year", year.take(3))
            assertEquals("not finished: $day-$month", "", note().orEmpty())
            type("$SHEET-year", year.drop(3))
            assertEquals("$day-$month-$year", "Enter a valid date.", note())
            click("$SHEET-save")
            assertEquals(emptyList<LocalDate?>(), saved)
        }
    }

    @Test fun whyItCouldNotBeSavedIsSaidInTheSheet() {
        val draft = BirthDateDraft(LocalDate.of(2003, 8, 20))
        open(draft) {
            draft.problem = "Nothing was changed."
            settle()
            assertEquals("Nothing was changed.", note())
            type("$SHEET-day", "1")
            assertEquals("typing on starts afresh", "1 August 2003", note())
        }
    }

    private companion object { const val SHEET = "atlas-birth-date" }
}
