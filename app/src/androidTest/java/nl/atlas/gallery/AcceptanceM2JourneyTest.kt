package nl.atlas.gallery

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.toFaceVisibleMedia
import nl.atlas.gallery.featuresearch.scene.SceneSearchPort
import nl.atlas.gallery.featuresearch.scene.sceneSearchPortForTest
import nl.atlas.gallery.featuretrash.TrashLoad
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.onnx.SiglipModel
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.keyboardInsetPx
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * J-M2 (#2283, goal #97): search and sort on every screen, as a person uses them. The steps are
 * written down in docs/acceptance/daily-journey.md; library, runner and report are those of the
 * daily journey ([AcceptanceJourney]). It measures and does not block: a step the app cannot do yet
 * is a line with `pass:false` and the raw error in `acceptance-m2-journey.jsonl`.
 *
 * Every step starts from Pictures and makes the photos and the search it needs, so it fails for
 * its own reason only.
 */
@RunWith(AndroidJUnit4::class)
class AcceptanceM2JourneyTest : AcceptanceJourney(traces = true) {
    @get:Rule val chain: RuleChain = journeyRules(syntheticPeople("atlasM2Journey"), DefaultOrders())

    @Test fun atlasM2Journey() {
        try {
            step(1, "Find a folder's photos with a search field under the thumb") {
                home()
                compose.tap(navSearch) { compose.exists(fieldHere) || compose.exists(field) }
                compose.awaitScreenStill("the open search field")
                val open = if (compose.exists(fieldHere)) fieldHere else field
                val middle = compose.onNode(open).fetchSemanticsNode().boundsInWindow.center.y
                val height = compose.activity.window.decorView.height
                // The keyboard is up now: the field stands in the part of the window it leaves free.
                val keyboard = compose.keyboardInsetPx()
                val free = height - keyboard
                check(keyboard > 0) { "The keyboard is not up: its inset is $keyboard px, the window is $height px" }
                check(middle >= free * 2 / 3f) {
                    "The search field is at $middle px; the keyboard's top is at $free px of a window of " +
                        "$height px: not in the lower third of the part the keyboard leaves free"
                }
                compose.typeText(open, "Beach", KeyboardAfter.Hidden)
                awaitTiles("photos from $BEACH only") { it.isNotEmpty() && inFolder(BEACH).containsAll(it) }
            }
            step(2, "Keep the field, the words and the filter after a photo") {
                home()
                searchHere()
                compose.typeText(fieldHere, "Beach", KeyboardAfter.Hidden)
                choose(hasContentDescription("Album $BEACH, add as filter"))
                val filter = hasContentDescription("Album $BEACH, remove filter")
                compose.waitForNode(filter, WAIT_MS)
                compose.typeText(fieldHere, "JOURNEYPIC", KeyboardAfter.Hidden)
                val library = ids("%$BEACH%")
                awaitTiles("photos named JOURNEYPIC from $BEACH only") { it.isNotEmpty() && library.containsAll(it) }
                compose.awaitScreenStill("the filtered photos")
                val before = shownTiles()
                compose.tap(tileMatcher(before.first())) { compose.exists(viewer) }
                back()
                compose.awaitThat("the viewer to close") { !compose.exists(viewer) }
                compose.awaitThat("the search field after Back") { compose.exists(fieldHere) }
                check(typed(fieldHere) == "JOURNEYPIC") { "After Back the field says '${typed(fieldHere)}'" }
                check(compose.exists(filter)) {
                    "After Back the filter ${filter.description} is gone: ${compose.screenDump("the filter")}"
                }
                awaitTiles("the same photos after Back: $before") { it == before }
            }
            step(3, "Sort the results oldest first") {
                beachResults()
                val oldest = inFolderRecords(BEACH).minBy { it.takenAtMillis }.id
                oldestFirst()
                awaitTiles("the oldest photo $oldest of $BEACH first") { it.firstOrNull() == oldest }
            }
            step(4, "Select two results and favourite them") {
                val two = beachResults().take(2)
                check(two.size == 2) { "Expected at least two results, got $two" }
                compose.onNode(tileMatcher(two[0])).performTouchInput { longClick() }
                compose.waitForNode(hasText("1 selected"), WAIT_MS)
                compose.tap(tileMatcher(two[1])) { compose.exists(hasText("2 selected")) }
                compose.tap(hasTestTag("atlas-selection-more"))
                compose.waitForNode(hasTestTag("atlas-selection-more-favourite"), WAIT_MS, useUnmergedTree = true)
                compose.tap(hasTestTag("atlas-selection-more-favourite"), useUnmergedTree = true)
                allowConsent("favourite") { favourites().containsAll(two) }
                compose.awaitThat("a heart on both photos $two", WAIT_MS) {
                    favourites().containsAll(two) && favouritesInAtlas().containsAll(two)
                }
            }
            step(5, "Keep the results while a photo comes in") {
                beachResults()
                // The new photo belongs at the far end, so the photos on screen must not move.
                val sorted = compose.exists(orderLine)
                if (sorted) oldestFirst()
                compose.awaitScreenStill("the results")
                val orderBefore = if (sorted) order() else "no order line"
                val before = shownTiles()
                addPhoto(BEACH, if (sorted) LocalDateTime.now(zone) else LocalDateTime.of(2000, 1, 2, 12, 0))
                compose.awaitScreenStill("the results with a new photo in the library")
                val words = if (compose.exists(field)) typed(field) else "no search field"
                check(words == "Beach") { "The field said 'Beach' before the new photo, now '$words'" }
                check(compose.exists(photosOnly and isSelected())) {
                    "The Photos filter is off after the new photo: ${compose.screenDump("the Photos filter")}"
                }
                val orderNow = if (compose.exists(orderLine)) order() else "no order line"
                check(orderNow == orderBefore) { "The order was '$orderBefore' before the new photo, now '$orderNow'" }
                check(shownTiles() == before) { "On screen were $before before the new photo, now ${shownTiles()}" }
            }
            step(6, "Search inside an album with a chip") {
                home()
                val album = album()
                openAlbum(ALBUM)
                searchHere()
                compose.typeText(fieldHere, "3 May 2001", KeyboardAfter.Hidden)
                choose(hasTestTag("atlas-scoped-date-suggestion"), useUnmergedTree = true)
                compose.waitForNode(hasTestTag("atlas-scoped-date-chip"), WAIT_MS)
                // Another album has a photo of that day too.
                awaitTiles("the one photo of 3 May 2001 in $ALBUM: ${album.ofTheDay}") { it == listOf(album.ofTheDay) }
            }
            step(7, "Describe a scene on a person's page") {
                home()
                openSyntheticPerson(album().withPerson)
                compose.waitForNode(hasTestTag("atlas-person-album-count"))
                awaitLibraryStill()
                val (ofPerson, others) = library().filter { !it.isVideo }.partition { it.id in personIds }
                // Oldest first, an order that this page does not have by itself.
                val fitting = ofPerson.sortedBy { it.takenAtMillis }.take(3)
                // Everybody else's photos fit the words better, so only the person can keep them out.
                val fits = others.associateWith { .95f } + fitting.mapIndexed { i, photo -> photo to .9f - i * .1f }
                sceneSearchPortForTest = { app -> MadeUpScenes(app, fits) }
                try {
                    searchHere()
                    compose.typeText(fieldHere, "sunset over water", KeyboardAfter.Hidden)
                    compose.onNode(fieldHere).performImeAction()
                    fun shows(state: String) = compose.exists(hasTestTag("atlas-scene-$state"), useUnmergedTree = true)
                    compose.awaitThat("scene search on the person's page to answer", WAIT_MS) { SCENE_STATES.any(::shows) }
                    check(shows("results-line")) {
                        "Scene search answered without results: ${compose.screenDump("scene results")}"
                    }
                    val best = fitting.map { it.id }
                    awaitTiles("only this person's photos that fit, best first: $best") { it == best }
                } finally {
                    sceneSearchPortForTest = null
                }
            }
            step(8, "See the same favourites in the album and in Search") {
                home()
                repeat(2) {
                    val photo = insertPhoto(OWN)
                    check(resolver.update(photo, ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_FAVORITE, 1)
                    }, null, null) == 1) { "Could not favourite $photo" }
                }
                awaitLibraryStill()
                val hearts = favourites()
                compose.awaitThat("Atlas to know the favourites $hearts", WAIT_MS) { favouritesInAtlas() == hearts }
                compose.tap(hasTestTag("atlas-nav-albums")) { compose.exists(hasTestTag("atlas-collections-landing")) }
                val row = hasTestTag(JourneyTags.FAVOURITES_ROW)
                compose.onNodeWithTag("atlas-collections-list").performScrollToNode(row)
                compose.liftAboveNavPill(row, "atlas-collections-list")
                compose.tap(row) { compose.exists(hasTestTag("atlas-header-title") and hasText("Favourites")) }
                awaitTiles("exactly the favourites $hearts in the album") { it.toSet() == hearts }
                home()
                openLibrarySearch()
                val shortcut = hasTestTag("atlas-search-start-FAVOURITES")
                compose.waitForNode(shortcut, WAIT_MS)
                compose.tap(shortcut) { !compose.exists(shortcut) }
                awaitTiles("exactly the favourites $hearts in Search") { it.toSet() == hearts }
            }
            step(9, "Sort Trash") {
                home()
                removeOwnTrash()
                // The shape tells the photos apart on screen; more pixels of noise make a larger file.
                val shapes = listOf(80 to 160, 240 to 120, 100 to 100).associate { (width, height) ->
                    insertPhoto(OWN, format = "png", bytes = noise(width, height)) to width.toFloat() / height
                }
                val largestFirst = shapes.keys.sortedByDescending { uri ->
                    requireNotNull(resolver.openFileDescriptor(uri, "r")).use { it.statSize }
                }
                shapes.keys.forEach(::seedTrash)
                val load = trash.load()
                check(load is TrashLoad.Items && load.items.map { it.uri }.toSet() ==
                    shapes.keys.map { it.toString() }.toSet()) { "Expected only ${shapes.keys} in Trash, got $load" }
                openTrash()
                check("Days left" in order()) { "Trash opened with the order '${order()}', not Days left" }
                sortBy("size")
                awaitTrash("largest first", shapes, largestFirst)
                compose.tap(hasTestTag("atlas-photos-sort-direction")) { "smallest first" in order() }
                awaitTrash("smallest first", shapes, largestFirst.reversed())
            }
            step(10, "Search with a photo inside an album") {
                home()
                val album = album()
                // The face search reads People's index: every photo of the invented person has to be in it.
                openSyntheticPerson(album.withPerson)
                scanPeople(album.withPerson)
                home()
                openAlbum(ALBUM)
                compose.tap(navSearch) { compose.exists(hasTestTag(JourneyTags.SEARCH_BAR)) }
                compose.awaitScreenStill("the open search bar")
                val faces = hasTestTag(JourneyTags.SEARCH_BAR_FACES)
                val facesNode = compose.onNode(faces).fetchSemanticsNode()
                val facesBottom = facesNode.positionInWindow.y + facesNode.size.height
                val height = compose.activity.window.decorView.height
                val keyboard = compose.keyboardInsetPx()
                val keyboardTop = height - keyboard
                check(facesBottom <= keyboardTop) {
                    "The Faces button's bottom is at ${facesBottom.toInt()} px; the keyboard's top is at " +
                        "$keyboardTop px of a window of $height px"
                }
                compose.tap(faces) { compose.exists(hasTestTag(JourneyTags.INSIDE)) }
                // Newest first: 0 is the photo without a face, 1 and 2 are of the person.
                val photo = hasTestTag(JourneyTags.INSIDE_PHOTO + 1)
                compose.onNodeWithTag(JourneyTags.INSIDE_PHOTOS).performScrollToNode(photo)
                compose.tap(photo)
                compose.waitForNode(hasTestTag(JourneyTags.INSIDE_FACE + 0))
                val results = hasTestTag(JourneyTags.INSIDE_RESULTS)
                compose.tap(hasTestTag(JourneyTags.INSIDE_FIND)) { compose.exists(results) }
                var found = emptyList<String>()
                val late = runCatching {
                    compose.awaitThat("results", 60_000L) { found = insideResults(); found.isNotEmpty() }
                }.exceptionOrNull()
                check(late == null && found.toSet() == album.namesWithPerson) {
                    "Expected ${album.namesWithPerson} from $ALBUM, found $found; $late"
                }
                compose.waitForNode(hasText("Matches in", substring = true) and hasText(ALBUM, substring = true), WAIT_MS)
                back()
                compose.awaitThat("the album's photos to choose from after Back") {
                    !compose.exists(results) && compose.exists(hasTestTag(JourneyTags.INSIDE))
                }
                back()
                compose.awaitThat("the album after a second Back") {
                    !compose.exists(hasTestTag(JourneyTags.INSIDE)) &&
                        compose.exists(hasTestTag("atlas-header-title") and hasText(ALBUM))
                }
            }
            reportMilestone("m2")
        } finally {
            removeCreated()
        }
    }

    // ---- getting around ----

    private val navSearch = hasTestTag("atlas-nav-search")
    /** The Search tab's field, and the field of the screen that is open. */
    private val field = hasTestTag("atlas-search-field")
    private val fieldHere = hasTestTag("atlas-scoped-search-field")
    private val photosOnly = hasTestTag("atlas-search-kind-PHOTOS")
    private val orderLine = hasTestTag("atlas-photos-sort")
    private val viewer = hasTestTag("atlas-viewer")

    /** Pictures, whatever the step before left open. */
    private fun home() = pictures(listOf("atlas-photos-sort-menu", "atlas-library-status", "atlas-viewer",
        JourneyTags.INSIDE_RESULTS, JourneyTags.INSIDE, "atlas-selection-bottom-bar", "atlas-trash-preview",
        "atlas-trash", JourneyTags.SEARCH_BAR, "atlas-search-bar", "atlas-person-page", "atlas-header-back"))

    /** The search of the screen that is open: its own button where it has one, else the slab's. */
    private fun searchHere() {
        val own = hasTestTag("atlas-search-expand")
        compose.tap(if (compose.exists(own)) own else navSearch) { compose.exists(fieldHere) }
    }

    /** Takes an offered filter where it is at that moment: the list still settles while the keyboard leaves. */
    private fun choose(offered: SemanticsMatcher, useUnmergedTree: Boolean = false) {
        compose.waitForNode(offered, WAIT_MS, useUnmergedTree)
        compose.onNode(offered, useUnmergedTree).performClick()
    }

    /** The Search tab without words and filters. */
    private fun openLibrarySearch() {
        compose.openGlobalSearch()
        for (tag in listOf("atlas-search-reset-all", "atlas-search-clear-filters")) {
            if (compose.exists(hasTestTag(tag))) compose.tap(hasTestTag(tag)) { !compose.exists(hasTestTag(tag)) }
        }
    }

    /** Searches the whole library for [BEACH]'s photos, with the Photos filter; answers the photos on screen. */
    private fun beachResults(): List<Long> {
        home()
        openLibrarySearch()
        compose.typeText(field, "Beach", KeyboardAfter.Hidden)
        val beach = inFolder(BEACH)
        awaitTiles("results from $BEACH only") { it.isNotEmpty() && beach.containsAll(it) }
        if (!compose.exists(photosOnly and isSelected())) {
            compose.tap(photosOnly) { compose.exists(photosOnly and isSelected()) }
        }
        compose.awaitScreenStill("the results of Beach")
        return awaitTiles("photos from $BEACH only") { it.isNotEmpty() && beach.containsAll(it) }
    }

    // ---- the order line ----

    private fun order(): String = compose.onNode(orderLine).fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()

    private fun sortBy(key: String) {
        val choice = hasTestTag("atlas-media-sort-$key")
        compose.tap(orderLine) { compose.exists(choice) }
        compose.tap(choice) { !compose.exists(hasTestTag("atlas-photos-sort-menu")) }
    }

    private fun oldestFirst() {
        sortBy("date_created")
        if ("oldest first" !in order()) {
            compose.tap(hasTestTag("atlas-photos-sort-direction")) { "oldest first" in order() }
        }
    }

    // ---- what is on screen ----

    private fun typed(field: SemanticsMatcher): String? = compose.onNode(field).fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.EditableText)?.text

    /** A lazy grid also makes tiles that it does not place yet; those are not on screen. */
    private fun shownTiles() = tiles { it.layoutInfo.isPlaced && it.boundsInRoot.height > 0f }

    private fun awaitTiles(what: String, accept: (List<Long>) -> Boolean): List<Long> {
        var seen = emptyList<Long>()
        try {
            compose.awaitThat(what, WAIT_MS) { seen = shownTiles(); accept(seen) }
        } catch (late: AssertionError) {
            throw AssertionError("tiles on screen: $seen; ${late.message}", late)
        }
        return seen
    }

    /** A Trash tile names no photo, so the photos are told apart by their shapes. */
    private fun awaitTrash(what: String, shapes: Map<Uri, Float>, expected: List<Uri>) {
        var seen = emptyList<Uri>()
        try {
            compose.awaitThat("Trash $what: $expected", WAIT_MS) {
                seen = compose.onAllNodes(hasTestTag("atlas-trash-tile"))
                    .fetchSemanticsNodes(atLeastOneRootRequired = false).filter { it.layoutInfo.isPlaced }
                    .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
                    .map { tile -> shapes.minBy { abs(it.value - tile.size.width.toFloat() / tile.size.height) }.key }
                seen == expected
            }
        } catch (late: AssertionError) {
            throw AssertionError("tiles in Trash: $seen; ${late.message}", late)
        }
    }

    /** The file names behind the results of a search inside a screen, best first. */
    private fun insideResults(): List<String> = generateSequence(0) { it + 1 }
        .map { compose.onAllNodes(hasTestTag(JourneyTags.INSIDE_RESULT + it)).fetchSemanticsNodes(false).firstOrNull() }
        .takeWhile { it != null }
        .map { it?.config?.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString().substringAfterLast(", ") }
        .toList()

    // ---- the photos behind it ----

    private fun inFolderRecords(folder: String) =
        library().filter { it.relativePath.trimEnd('/') == "Pictures/$folder" }

    private fun inFolder(folder: String): Set<Long> = inFolderRecords(folder).map { it.id }.toSet()

    private fun favouritesInAtlas(): Set<Long> = library().filter { it.isFavorite }.map { it.id }.toSet()

    /** The photos that Android itself calls favourites. */
    private fun favourites(): Set<Long> = buildSet {
        requireNotNull(resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.IS_FAVORITE} = 1", null, null)).use {
            while (it.moveToNext()) add(it.getLong(0))
        }
    }

    /** Three photos of three years; the invented person is on the two oldest. */
    private class Album(val ofTheDay: Long, val withPerson: Set<Long>, val namesWithPerson: Set<String>)

    private var album: Album? = null

    private fun album(): Album = album ?: run {
        val days = listOf(LocalDateTime.of(2001, 5, 3, 12, 0), LocalDateTime.of(2002, 6, 4, 12, 0),
            LocalDateTime.of(2003, 7, 5, 12, 0))
        val (day, second) = days.map { ContentUris.parseId(addPhoto(ALBUM, it)) }
        addPhoto(OWN, days[0].plusHours(1))
        val person = setOf(day, second)
        Album(day, person, library().filter { it.id in person }.map { it.name }.toSet())
    }.also { album = it }

    private fun noise(width: Int, height: Int): ByteArray {
        val random = Random(width.toLong())
        val pixels = IntArray(width * height) { random.nextInt() or (0xFF shl 24) }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        try {
            return ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Scene search without its downloaded language file, text model and visual index: every photo in
     * [fits] fits any words, as well as its number says (at most 1). The search itself, the access to
     * the photos and the person's page stay the app's own.
     */
    private class MadeUpScenes(private val app: SceneSearchPort, fits: Map<MediaRecord, Float>) : SceneSearchPort by app {
        private val version = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
        private val rows = fits.map { (photo, fit) ->
            val key = checkNotNull(photo.toFaceVisibleMedia(editorRevision = 0L).durableFaceKeyOrNull()) {
                "No index key for ${photo.uri}"
            }
            VisualIndexedVector(VisualMedia(key.canonicalMediaKey, key.sourceRevision), version, vector(fit),
                VisualVectorCursor("journey", version, key.canonicalMediaKey, null))
        }.sortedBy { it.media.key }

        override val encoder = SceneTextEncoder { _, _ -> vector(1f) }
        override fun tokenizerReady() = true
        override fun source(scope: String): VisualVectorSource? = if (!app.scopeCurrent(scope)) null
            else object : VisualVectorSource {
                override val modelVersion = version
                override fun page(after: VisualVectorCursor?, limit: Int) =
                    rows.filter { after == null || it.media.key > after.mediaKey }.take(limit)
                override fun lookup(media: VisualMedia) = rows.firstOrNull { it.media == media }?.vector
            }

        private fun vector(fit: Float) = FloatArray(SiglipModel.DIMENSION).also {
            it[0] = fit
            it[1] = sqrt(1f - fit * fit)
        }
    }

    /** All tests of a shard share the app's files: start and leave every screen in its own order. */
    private class DefaultOrders : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                forget()
                try { base.evaluate() } finally { forget() }
            }
        }

        private fun forget() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            check(context.getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE).edit().clear().commit()) {
                "Could not clear $MEDIA_SORT_PREFS"
            }
        }
    }

    private companion object {
        const val WAIT_MS = 30_000L
        const val ALBUM = "ATLAS-M2-Album"
        const val OWN = "ATLAS-M2-Own"
        /** Every answer of scene search, after "atlas-scene-". */
        val SCENE_STATES = listOf("results-line", "language-file", "index-off", "index-building", "model-mismatch",
            "stopped", "failed", "language-failed")
    }
}
