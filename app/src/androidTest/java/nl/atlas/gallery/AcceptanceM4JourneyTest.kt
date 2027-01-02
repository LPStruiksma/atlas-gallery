package nl.atlas.gallery

import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import nl.atlas.gallery.featurenotes.PhotoNoteStore
import nl.atlas.gallery.featuresearch.SearchHistoryScope
import nl.atlas.gallery.featuresearch.searchHistoryStoreFor
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * J-M4 (#2446, goal #97): memories and finding back, as a person uses them. The steps are written
 * down in docs/acceptance/daily-journey.md; library, runner and report are those of the daily
 * journey ([AcceptanceJourney]). It measures and does not block: a step the app cannot do yet is a
 * line with `pass:false` and the raw error in `acceptance-m4-journey.jsonl`.
 *
 * Every step starts from Pictures with photos of its own, so it fails for its own reason only; the
 * first two share one gathering. People, photos and words are invented.
 */
@RunWith(AndroidJUnit4::class)
class AcceptanceM4JourneyTest : AcceptanceJourney(traces = true) {
    /** The memories and searches of this app are files that the other tests of a shard use too. */
    private val nothingKept = object : ExternalResource() {
        override fun before() = clear()
        override fun after() = clear()
        private fun clear() {
            PhotoNoteStore(instrumentation.targetContext).use { store -> store.notes().forEach { store.clear(it.id) } }
            searchHistoryStoreFor(instrumentation.targetContext).apply {
                load()
                update { it.clear(SearchHistoryScope.GLOBAL).clear(SearchHistoryScope.ALBUM) }
                flush()
            }
        }
    }

    @get:Rule val chain: RuleChain = journeyRules(syntheticPeople("atlasM4Journey"), nothingKept)

    @Test fun atlasM4Journey() {
        try {
            step(1, "See a gathering of three years, a row for each year") {
                openGathering()
                val places = YEARS.associateWith { year -> PEOPLE.map { place(it, year) } }
                val columns = places.mapValues { (_, row) -> row.map { it.x } }
                check(columns.values.toSet().size == 1 && columns.values.first().toSet().size == PEOPLE.size) {
                    "$PEOPLE do not stand in one column each: $columns"
                }
                val heights = places.mapValues { (_, row) -> row.map { it.y }.toSet() }
                check(heights.values.all { it.size == 1 } && heights.values.toSet().size == YEARS.size) {
                    "The years do not stand in one row each: $heights"
                }
            }
            step(2, "Open a photo of it, and Back to the same year") {
                openGathering()
                val (who, year) = PEOPLE[1] to YEARS[1]
                val before = place(who, year)
                compose.tap(cell(who, year), useUnmergedTree = true) { compose.exists(viewer) }
                compose.awaitScreenStill("the photo of $who in $year")
                back()
                compose.awaitThat("the gathering after one Back", WAIT_MS) {
                    !compose.exists(viewer) && compose.exists(cell(who, year), useUnmergedTree = true)
                }
                compose.awaitScreenStill("the gathering again")
                val after = place(who, year)
                check((after - before).getDistance() <= 2f) { "$who in $year stood at $before, and after Back at $after" }
            }
            step(3, "Write a memory, close Atlas, and read it again") {
                val text = "We slept in the harbour office"
                val photo = photoWithMemory(41, text)
                closeAndOpenAtlas()
                openDetails(photo)
                awaitMemory(text)
            }
            step(4, "Find a photo by a word of its memory") {
                photoWithMemory(42, "Grandma lost her umbrella at the lighthouse")
                home()
                openLibrarySearch()
                compose.typeText(field, "umbrella", KeyboardAfter.Hidden)
                compose.waitForNode(memoryFound, WAIT_MS)
                val results = compose.onAllNodes(memoryFound).fetchSemanticsNodes().size
                check(results == 1) { "One photo has this word in its memory, and Search shows $results" }
                compose.tap(memoryFound) { compose.exists(viewer) }
                awaitMemory("Grandma lost her umbrella at the lighthouse")
            }
            step(5, "Move the photo to another folder with its memory") {
                val text = "The boat came two hours late"
                insertPhoto(MOVED).also { awaitPublished(it) }
                val photo = photoWithMemory(43, text)
                home()
                compose.onNode(showPhoto(photo)).performTouchInput { longClick() }
                compose.waitForNode(hasText("1 selected"), WAIT_MS)
                compose.tap(hasTestTag("atlas-selection-more"))
                compose.waitForNode(hasTestTag("atlas-selection-move-to-album"), WAIT_MS)
                compose.tap(hasTestTag("atlas-selection-move-to-album"))
                compose.waitForNode(hasTestTag("atlas-album-picker-grid"), WAIT_MS)
                compose.onNodeWithTag("atlas-album-picker-grid").performScrollToNode(hasText(MOVED))
                compose.awaitScreenStill("the albums to choose from")
                compose.tap(hasText(MOVED))
                allowConsent("move") { folderOf(photo) == "Pictures/$MOVED/" }
                compose.awaitThat("$photo in $MOVED, in Android and in Atlas", WAIT_MS) {
                    folderOf(photo) == "Pictures/$MOVED/" &&
                        library().any { it.id == ContentUris.parseId(photo) && it.relativePath == "Pictures/$MOVED/" }
                }
                openDetails(photo)
                awaitMemory(text)
            }
            step(6, "Type and be offered an earlier search, a month and a file name") {
                // A month that the library of the last 160 days and its photos of this day do not have.
                val month = LocalDate.now(zone).plusMonths(4).minusYears(2).withDayOfMonth(3)
                val monthName = month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
                val letters = monthName.take(3).lowercase(Locale.ENGLISH)
                val ofMonth = (0L..1L).map { addPhoto(OWN, month.plusDays(it).atTime(12, 0)) }
                val ofName = (1..3).map { insertPhoto(OWN, name = "${letters}wharf_$it.jpeg") }
                val searched = insertPhoto(OWN, name = "${letters}bridge.jpeg")
                (ofName + searched).forEach { awaitPublished(it) }
                awaitLibraryStill()
                search("${letters}bridge")
                compose.onNode(field).performImeAction()
                awaitResults("the photo ${letters}bridge", listOf(searched))

                val offers = listOf(
                    Triple("the earlier search", "Recent search ${letters}bridge, search again", listOf(searched)),
                    Triple("the month", "Date $monthName ${month.year}, add as filter", ofMonth),
                    Triple("the file name", "File name ${letters}wharf, search for this", ofName))
                for ((what, words, photos) in offers) {
                    search(letters)
                    compose.awaitThat("an earlier search, a month and a file name for '$letters'", WAIT_MS) {
                        offers.all { compose.exists(hasContentDescription(it.second)) }
                    }
                    compose.awaitScreenStill("the offers for '$letters'")
                    compose.tap(hasContentDescription(words)) { typed() != letters }
                    awaitResults("the photos of $what", photos)
                }
            }
            step(7, "Open the search of an album halfway, and Back to the same photos") {
                home()
                openAlbum(BEACH)
                searchHere()
                compose.typeText(fieldHere, "JOURNEYPIC", KeyboardAfter.Hidden)
                compose.onNode(fieldHere).performImeAction()
                compose.awaitThat("the search among this album's earlier ones", WAIT_MS) {
                    searchHistoryStoreFor(instrumentation.targetContext).state.value
                        .entries(SearchHistoryScope.ALBUM).any { it.text == "JOURNEYPIC" }
                }
                compose.onNode(fieldHere).performTextClearance()
                leaveSearch()
                compose.waitForNode(hasTestTag("atlas-header-title") and hasText(BEACH), WAIT_MS)
                scrollDown()
                compose.awaitScreenStill("the album halfway down")
                val before = shownPhotos()
                searchHere()
                compose.waitForNode(hasTestTag("atlas-search-recents"), WAIT_MS)
                compose.awaitScreenStill("the open search with its earlier ones")
                leaveSearch()
                compose.awaitScreenStill("the album again")
                val after = shownPhotos()
                check(after == before) { "On screen were $before, and after Back $after" }
            }
            reportMilestone("m4")
        } finally {
            removeCreated()
        }
    }

    // ---- the gathering ----

    private var gathered = false

    /** Christmas dinner of three people in three years, opened from Stories. */
    private fun openGathering() {
        home()
        if (!gathered) {
            val photosOf = PEOPLE.withIndex().associate { (person, name) ->
                // Some more photos of each on other days: the number of photos tells the people apart.
                val days = YEARS.map { LocalDateTime.of(it, 12, 25, 18, person * 5) } +
                    (0..6 - person).map { LocalDateTime.of(2021, 5, 1 + person * 9 + it, 12, 0) }
                name to days.map { insertDated(it) }
            }
            photosOf.values.flatten().forEach { awaitPublished(it) }
            awaitLibraryStill()
            nameSyntheticPeople(photosOf.mapValues { (_, photos) -> photos.map(ContentUris::parseId).toSet() })
            gathered = true
            home()
        }
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums")) { compose.exists(hasTestTag("atlas-collections-landing")) }
        awaitLibraryStill()
        val stories = hasTestTag("atlas-stories-grid")
        compose.openCollectionsCategory("stories", stories)
        val card = hasTestTag("atlas-story-table_years")
        compose.awaitThat("the gathering among the stories", 60_000L) {
            compose.exists(card) || runCatching { compose.onNode(stories).performScrollToNode(card) }.isSuccess
        }
        compose.awaitScreenStill("the stories")
        compose.liftAboveNavPill(card, "atlas-stories-grid")
        compose.tap(card)
        compose.awaitThat("everybody in every year", WAIT_MS) {
            YEARS.all { year -> PEOPLE.all { compose.exists(cell(it, year), useUnmergedTree = true) } }
        }
        compose.awaitScreenStill("the gathering")
    }

    private fun insertDated(taken: LocalDateTime): Uri = insertPhoto(OWN,
        name = "IMG_${taken.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))}.jpeg",
        taken = taken.atZone(zone).toInstant().toEpochMilli())

    private fun cell(who: String, year: Int) = SemanticsMatcher("$who in $year") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-table-$year-") &&
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull() == "$who, $year"
    }

    private fun place(who: String, year: Int): Offset =
        compose.onNode(cell(who, year), useUnmergedTree = true).fetchSemanticsNode().positionInRoot

    // ---- a photo and its memory ----

    private val viewer = hasTestTag("atlas-viewer")
    private val memory = hasTestTag("atlas-memory-text")
    private val memoryFound = hasTestTag("atlas-memory-result")

    /** A new photo from [daysAgo], with [text] written on it in its details; the photo stays open. */
    private fun photoWithMemory(daysAgo: Long, text: String): Uri {
        home()
        val photo = addPhoto(OWN, LocalDateTime.now(zone).minusDays(daysAgo))
        openDetails(photo)
        val field = hasTestTag("atlas-memory-field")
        compose.tap(hasTestTag("atlas-memory-add")) { compose.exists(field) }
        // Nothing confirms it: the keyboard that goes away ends the typing.
        compose.typeText(field, text, KeyboardAfter.Hidden)
        awaitMemory(text)
        return photo
    }

    private fun openDetails(photo: Uri) {
        home()
        awaitPublished(photo)
        awaitLibraryStill()
        // The line that says what was done with a selection lies over the last rows, and takes the tap there.
        compose.awaitThat("the last result is gone", WAIT_MS) { !compose.exists(hasTestTag("atlas-selection-result-text")) }
        val tile = showPhoto(photo)
        compose.liftAboveNavPill(tile, listOf("atlas-timeline-grid", "atlas-ratio-gallery", "atlas-feature-grid")
            .first { compose.exists(hasTestTag(it)) })
        compose.awaitScreenStill("the photo in Pictures")
        compose.tap(tile) { compose.exists(viewer) }
        compose.openViewerDetails()
    }

    private fun awaitMemory(text: String) {
        fun shown() = compose.onAllNodes(memory).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        try {
            compose.awaitThat("the memory '$text' with the photo", WAIT_MS) { shown().any { text in it } }
        } catch (late: AssertionError) {
            throw AssertionError("memories on screen: ${shown()}; ${late.message}", late)
        }
    }

    private fun folderOf(photo: Uri): String? =
        resolver.query(photo, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    /** Atlas goes with everything it had open, and starts again as from its icon; its process stays. */
    private fun closeAndOpenAtlas() {
        val scenario = compose.activityRule.scenario
        val start = Intent(compose.activity.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        scenario.onActivity { it.finishAndRemoveTask() }
        compose.awaitThat("Atlas to close", WAIT_MS) { scenario.state == Lifecycle.State.DESTROYED }
        // The same intent, so the test rule follows the new Activity as it did the first.
        instrumentation.targetContext.startActivity(start)
        compose.awaitThat("Atlas to open", WAIT_MS) { scenario.state == Lifecycle.State.RESUMED }
    }

    // ---- searching ----

    /** The Search tab's field, and the field of the screen that is open. */
    private val field = hasTestTag("atlas-search-field")
    private val fieldHere = hasTestTag("atlas-scoped-search-field")

    /** Pictures, whatever the step before left open. */
    private fun home() = pictures(listOf("atlas-album-picker", "atlas-viewer", "atlas-table",
        "atlas-selection-bottom-bar", JourneyTags.SEARCH_BAR, "atlas-search-bar", "atlas-header-back"))

    /** The Search tab without words and filters. */
    private fun openLibrarySearch() {
        compose.openGlobalSearch()
        for (tag in listOf("atlas-search-reset-all", "atlas-search-clear-filters")) {
            if (compose.exists(hasTestTag(tag))) compose.tap(hasTestTag(tag)) { !compose.exists(hasTestTag(tag)) }
        }
    }

    /** Types [words] in an empty Search tab. */
    private fun search(words: String) {
        home()
        openLibrarySearch()
        if (typed().isNotEmpty()) compose.onNode(field).performTextClearance()
        compose.typeText(field, words, KeyboardAfter.Hidden)
    }

    private fun typed(): String = compose.onNode(field).fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    /** The search of the screen that is open: its own button where it has one, else the slab's. */
    private fun searchHere() {
        val own = hasTestTag("atlas-search-expand")
        compose.tap(if (compose.exists(own)) own else hasTestTag("atlas-nav-search")) { compose.exists(fieldHere) }
    }

    /** Back until the search field is gone; the first Back can belong to the keyboard. */
    private fun leaveSearch() {
        repeat(2) { if (compose.exists(fieldHere)) back() }
        compose.awaitThat("the search to close after Back") { !compose.exists(fieldHere) }
    }

    // ---- what is on screen ----

    /** A lazy grid also makes tiles that it does not place yet; those are not on screen. */
    private fun shownTiles() = tiles { it.layoutInfo.isPlaced && it.boundsInRoot.height > 0f }

    /** Every photo on screen with its place, to the pixel. */
    private fun shownPhotos(): Map<Long, Pair<Int, Int>> = shownTiles().associateWith { id ->
        compose.onAllNodes(tileMatcher(id), useUnmergedTree = true).onFirst().fetchSemanticsNode().positionInRoot
            .let { it.x.toInt() to it.y.toInt() }
    }

    private fun awaitResults(what: String, photos: List<Uri>) {
        val expected = photos.map(ContentUris::parseId).toSet()
        var seen = emptyList<Long>()
        try {
            compose.awaitThat("$what and no others: $expected", WAIT_MS) { seen = shownTiles(); seen.toSet() == expected }
        } catch (late: AssertionError) {
            throw AssertionError("tiles on screen: $seen; ${late.message}", late)
        }
    }

    private companion object {
        const val WAIT_MS = 30_000L
        const val OWN = "ATLAS-M4-Own"
        const val MOVED = "ATLAS-M4-Moved"
        val PEOPLE = listOf("Ada", "Ben", "Mei")
        val YEARS = listOf(2016, 2017, 2018)
    }
}
