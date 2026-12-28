package nl.atlas.gallery

import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * SORT-1S (#177) on the real MainActivity: a folder gets an order of its own, a search inside it
 * stands in that order, and the whole-library search opens on Relevance and sorts too. Twelve
 * drawings whose names run another way than their dates; the JVM journeys cover the other pages,
 * the viewer, Back and rotation.
 */
abstract class SearchPagesSortJourney(dark: Boolean, fontScale: Float) {
    private val mode = (if (dark) "dark" else "light") + if (fontScale > 1f) "-font200" else ""
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = dark, fontScale = fontScale))
        .around(SyntheticHeaderFixtures(
            sizes = List(FIXTURES) { 120 to 90 },
            folderOf = { FOLDER },
            takenOf = { step, now -> now - step * 3_600_000L },
            nameOf = { step, _ -> "sort177_${step * 5 % 13}_${if (step % 2 == 0) "beach" else "city"}.png" }
        )).around(compose)

    @Test fun aFolderItsSearchAndTheLibrarySearchSort() {
        compose.openAlbumsSection()
        val card = hasTestTag("atlas-album-card") and hasText(FOLDER, substring = true)
        compose.awaitThat("the synthetic folder", timeoutMs = 60_000L) { compose.exists(card) }
        compose.liftAboveNavPill(card, "atlas-album-grid")
        compose.tap(card) { compose.exists(hasTestTag("atlas-header-back")) }
        compose.awaitThat("the folder's photos") { shown().size >= 3 }

        pick("file_name")
        awaitLine("File name, Z to A")
        awaitOrder("the folder, Z to A", names().sortedDescending())
        shoot("album-name")
        compose.tap(hasTestTag("atlas-search-expand")) { compose.exists(PAGE_FIELD) }
        compose.typeText(PAGE_FIELD, "beach")
        awaitOrder("a search in it, Z to A", names().filter { "beach" in it }.sortedDescending())
        awaitLine("File name, Z to A")
        shoot("album-search")
        compose.tap(hasTestTag("atlas-search-close")) { !compose.exists(PAGE_FIELD) }

        compose.tap(hasTestTag("atlas-nav-search")) { compose.exists(LIBRARY) }
        compose.tap(LIBRARY) { compose.exists(FIELD) }
        compose.typeText(FIELD, "sort177")
        awaitLine("Relevance")
        compose.awaitThat("the matches") { shown().size >= 3 }
        shoot("search-relevance")
        pick("file_name")
        awaitLine("File name, Z to A")
        awaitOrder("the whole library, Z to A", names().sortedDescending())
        shoot("search-name")
    }

    private fun pick(key: String) {
        compose.tap(hasTestTag("atlas-photos-sort")) { compose.exists(hasTestTag("atlas-media-sort-$key")) }
        compose.tap(hasTestTag("atlas-media-sort-$key")) { !compose.exists(hasTestTag("atlas-photos-sort-menu")) }
    }

    private fun awaitLine(text: String) = compose.awaitThat("the order line: $text") {
        compose.exists(hasTestTag("atlas-photos-sort") and hasContentDescription("Sort: $text"))
    }

    /** Natural order, as the app's own name sort: the numbers run to twelve. */
    private fun List<String>.sortedDescending() = sortedWith(compareByDescending { it.split("_")[1].toInt() })

    private fun awaitOrder(what: String, expected: List<String>) {
        try {
            compose.awaitThat(what, timeoutMs = 30_000L) {
                shown().let { it.size >= minOf(3, expected.size) && it == expected.take(it.size) }
            }
        } catch (timeout: AssertionError) {
            throw AssertionError("${timeout.message}; expected $expected, on screen ${shown()}", timeout)
        }
    }

    private fun shoot(name: String) {
        compose.awaitScreenStill("sort-177-$name-$mode")
        saveUiEvidence("sort-177-$name-$mode.png")
    }

    /** The names behind the laid out tiles, top to bottom and left to right, also of those below the window. */
    private fun shown(): List<String> {
        val byId = stored()
        return compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            .mapNotNull { byId[TAG.matchEntire(it.config[SemanticsProperties.TestTag])!!.groupValues[1].toLong()] }
    }

    private fun names() = stored().values.toList()

    /** This test's rows in MediaStore: id to name. */
    private fun stored(): Map<Long, String> = compose.activity.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME),
        "${MediaStore.Images.Media.DISPLAY_NAME} LIKE 'sort177!_%' ESCAPE '!'", null, null
    )!!.use { rows -> buildMap { while (rows.moveToNext()) put(rows.getLong(0), rows.getString(1)) } }

    private companion object {
        const val FOLDER = "ATLAS-Sort-177"
        const val FIXTURES = 12
        val PAGE_FIELD = hasTestTag("atlas-scoped-search-field")
        val FIELD = hasTestTag("atlas-search-field")
        val LIBRARY = hasTestTag("atlas-search-scope-library")
        val TAG = Regex("atlas-(?:timeline|grid)-media-(\\d+)(?:-photo)?")
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.let(TAG::matches) == true
        }
    }
}

@RunWith(AndroidJUnit4::class)
class SearchPagesSortLightJourneyTest : SearchPagesSortJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class SearchPagesSortDarkLargeFontJourneyTest : SearchPagesSortJourney(dark = true, fontScale = 2f)
