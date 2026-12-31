package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import org.robolectric.RuntimeEnvironment

/**
 * TABLE-1 (#2413): the real MainActivity over one invented family at the end of December. The portraits are
 * the generated sheet of the design frames (docs/design/table1-preflight/source): no real person is in it.
 *
 * [who] says which of [NAMES] is there in each year. Ada and Ben are always on one photo together. Everybody
 * is also on a few photos of May 2021, so that no two of them have the same number of faces.
 */
internal abstract class TableYearsDriver(private val who: Map<Int, List<Int>>) :
    PersonYearsDriver(pictures(who), { id -> facesOf(id) }) {

    /** Stories, with everybody named and the gathering among its cards. */
    protected fun openStories(expected: Boolean = true) {
        waitFor("the slab") { exists("atlas-nav-albums") }
        waitFor("People follows the library") { people.follows(library.pictures.size) }
        people.scanPhotos(library.pictures.associate { it.id to facesOf(it.id) })
        val present = who.values.flatten().distinct().sorted()
        for (person in present) people.nameGroup(who.values.count { person in it } + extra(person), NAMES[person])
        enterStories()
        compose.mainClock.autoAdvance = false
        if (expected) waitFor("the gathering") { exists(CARD) }
    }

    /** Scrolling to a card needs a clock that runs. */
    private fun enterStories() {
        click("atlas-nav-albums")
        waitFor("Collections") { exists("atlas-collections-landing") }
        val card = hasTestTag("atlas-collections-category-stories")
        settle()
        waitFor("the Stories card") {
            exists(card) || runCatching {
                compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
            }.isSuccess && exists(card)
        }
        click("atlas-collections-category-stories")
        waitFor("Stories") { exists("atlas-stories-back") }
    }

    protected fun openTable() {
        click(CARD)
        waitFor("the page") { exists("atlas-table-names") }
        settle()
    }

    protected fun key(name: String): PersonKey = people.review().names.entries.single { it.value == name }.key

    /** The names on the page, from left to right. */
    protected fun names(): List<String> = text("atlas-table-names").split(" ")

    /** What is on the page now: "Mei, 2019" for each photo in sight, by year and then by person. */
    protected fun cells(): List<String> = nodes(CELL).sortedBy { it.config[SemanticsProperties.TestTag] }.map(::said)

    protected fun at(tag: String): Offset = node(tag).positionInRoot

    protected fun scroll(tag: String, x: Float = 0f, y: Float = 0f) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.ScrollBy) { it(x, y) }
        settle()
    }

    /** The photos are read on other threads: real time passes first. */
    @OptIn(ExperimentalRoborazziApi::class)
    protected fun frame(name: String) {
        repeat(6) { settle() }
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        check(!file.exists() || file.delete()) { "cannot delete $file" }
        compose.onAllNodes(isRoot()).onFirst()
            .captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        check(file.length() > 0) { "$file was not written" }
    }

    protected fun look(night: Boolean = false, font: Float = 1f, landscape: Boolean = false) {
        RuntimeEnvironment.setQualifiers(if (landscape) "+w780dp-h360dp-land" else "+w360dp-h780dp-port")
        RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
        RuntimeEnvironment.setFontScale(font)
        turnThePhone()
        waitFor("the page after the turn") { exists("atlas-table-names") }
        settle()
    }

    companion object {
        const val CARD = "atlas-story-table_years"
        val NAMES = listOf("Ada", "Ben", "Mei", "Piet", "Rosa")
        val EIGHT = listOf(2016, 2017, 2018, 2019, 2021, 2022, 2024, 2025)
        private val CELL = SemanticsMatcher("a photo of the page") {
            it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
               .matches(Regex("atlas-table-\\d{4}-\\d+"))
        }

        /** Photo [person] of the gathering of [year]; Ada's is Ben's too when both are there. */
        fun photo(year: Int, person: Int): Long = year * 10L + person
        private fun extra(person: Int) = listOf(7, 6, 4, 3, 2)[person]
        private const val EXTRAS = 100_000L

        private val HEAD = IndexedFaceBox(0.26f, 0.14f, 0.78f, 0.74f)
        private fun half(right: Boolean) = IndexedFaceBox((HEAD.left + if (right) 1f else 0f) / 2, HEAD.top,
            (HEAD.right + if (right) 1f else 0f) / 2, HEAD.bottom)

        private fun facesOf(id: Long): List<FakeFace> = when {
            id >= EXTRAS -> listOf(FakeFace(((id - EXTRAS) / 10).toInt(), HEAD))
            id % 10 == 9L -> listOf(FakeFace(0, half(false)), FakeFace(1, half(true)))
            else -> listOf(FakeFace((id % 10).toInt(), HEAD))
        }

        fun pictures(who: Map<Int, List<Int>>): List<ChangingPicture> = who.flatMap { (year, there) ->
            // A few days earlier or later each year, as such an evening is.
            val day = 24 + year % 3
            fun one(id: Long, minutes: Int, column: Int, columns: Int) = ChangingPicture(id, "IMG_2413_$id.png",
                "Pictures/ATLAS-Table/", taken(year, 12, day) + (6 * 60 + minutes) * 60_000L,
                image = portrait(EIGHT.indexOf(year), column, columns), width = SIDE * columns, height = SIDE)
            val pair = 0 in there && 1 in there
            (if (pair) listOf(one(year * 10L + 9, 0, 0, 2)) else emptyList()) +
                there.filterNot { pair && it < 2 }.map { one(photo(year, it), 10 * it, it, 1) }
        } + who.values.flatten().distinct().flatMap { person ->
            (1..extra(person)).map { n -> ChangingPicture(EXTRAS + person * 10L + n, "IMG_2413_may_${person}_$n.png",
                "Pictures/ATLAS-Table/", taken(2021, 5, 1) + (person * 10 + n) * 3_600_000L * 8) }
        }

        private const val SIDE = 480
        private val files = HashMap<String, File>()

        /** One or two neighbours of a row of the sheet, without its seams. */
        private fun portrait(row: Int, column: Int, columns: Int): File = files.getOrPut("$row-$column-$columns") {
            val sheet = checkNotNull(BitmapFactory.decodeFile("../docs/design/table1-preflight/source/portraits.png"))
            val out = Bitmap.createBitmap(SIDE * columns, SIDE, Bitmap.Config.ARGB_8888)
            repeat(columns) { n ->
                val x = (column + n) * 181 + 2
                val y = row * 181 + 2
                Canvas(out).drawBitmap(sheet, Rect(x, y, x + 177, y + 177), Rect(n * SIDE, 0, (n + 1) * SIDE, SIDE),
                    Paint(Paint.FILTER_BITMAP_FLAG))
            }
            sheet.recycle()
            File.createTempFile("table-$row-$column-", ".png").also { file ->
                file.deleteOnExit()
                file.outputStream().use { check(out.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                out.recycle()
            }
        }
    }
}
