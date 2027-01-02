package nl.atlas.gallery

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.Intent
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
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
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featureshare.ShareDerivativeProvider
import nl.atlas.gallery.featuretrash.TrashRowState
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.tapFavouriteOfSelection
import nl.atlas.gallery.testkit.typeText
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * J1 (#2133, goal #97): the Atlas daily-use acceptance journey, written down in
 * docs/acceptance/daily-journey.md and run alongside M1 on the real
 * MainActivity (the whole AtlasApp scaffold, not a screen in a harness), at the
 * S24+ size, over synthetic MediaStore media only.
 *
 * It measures; it does not block. Every step is run in order and reported as one
 * JSON line {step, name, pass, reason} in `acceptance-daily-journey.jsonl` (pulled
 * by scripts/ci_ui_evidence.sh), then a last line `journey: atlas-daily passed N/M`.
 * A step the app cannot do yet fails with the exact error it hit; it is never
 * skipped. The test itself only fails when it cannot write its report, so a product
 * gap shows up as a failing step on the journey, not as a red emulator job.
 */
@RunWith(AndroidJUnit4::class)
class AcceptanceDailyJourneyTest : AcceptanceJourney() {
    @get:Rule val chain: RuleChain = journeyRules(syntheticPeople("atlasM1Journey"))

    private val shots = mutableSetOf<String>()

    @Test fun atlasDailyJourney() {
        var gridMark: Long? = null // first visible tile after Back from the viewer (step 6)

        step(1, "Open the app to the photo grid") {
            compose.awaitThat("the Photos grid with a photo tile", 90_000L) {
                compose.exists(gridMatcher) && tiles().isNotEmpty()
            }
            compose.awaitWindowSettled()
            shot("acceptance-daily-grid")
        }
        step(2, "Scroll a large synthetic library") {
            val before = firstTile()
            repeat(6) {
                compose.onAllNodes(gridMatcher).onFirst().performTouchInput { swipeUp() }
                compose.waitForIdle()
            }
            compose.awaitThat("tiles after scrolling") { tiles().size >= 6 }
            check(firstTile() != before) {
                "the grid still starts at tile $before after six upward swipes over $LIBRARY photos"
            }
        }
        var opened = -1
        step(3, "Open a photo and swipe to the next") {
            val tile = tiles().first()
            compose.tap(tileMatcher(tile))
            compose.awaitThat("the viewer counter", 20_000L) { compose.exists(counter) }
            compose.awaitWindowSettled()
            opened = viewerIndex()
            compose.swipeViewerPhoto()
            compose.awaitThat("the viewer to move to the next photo", 10_000L) {
                viewerIndex() == opened + 1
            }
        }
        step(4, "Pinch to zoom the photo") {
            // The zoom pose is a test-only probe the real app does not publish, so the
            // observable is the viewer's own rule: a zoomed photo pans instead of paging.
            compose.showViewerFullScreen()
            val before = viewerIndex()
            compose.onNodeWithTag("atlas-main-pager").performTouchInput {
                pinch(center - Offset(40f, 0f), center - Offset(240f, 0f),
                    center + Offset(40f, 0f), center + Offset(240f, 0f), 400L)
            }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-main-pager").performTouchInput {
                swipeLeft(startX = right * .8f, endX = right * .6f, durationMillis = 200)
            }
            compose.waitForIdle()
            check(viewerIndex() == before) {
                "after a pinch out a short swipe still paged from photo ${before + 1} to " +
                    "${viewerIndex() + 1}: the photo did not zoom"
            }
        }
        step(5, "Share the photo") {
            compose.tap(hasTestTag("atlas-share-media"))
            val own = compose.activity.packageName
            val automation = interactiveUiAutomation()
            compose.awaitThat("the share sheet (a window of another app) or ATLAS's share sheet", 20_000L) {
                val roots = runCatching { automation.windows.mapNotNull { it.root } }
                    .getOrDefault(emptyList())
                roots.any { it.packageName?.toString() != own } ||
                    compose.exists(hasTestTag("atlas-share-location-sheet"))
            }
            automation.executeShellCommand("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS").close()
            compose.awaitThat("the viewer back after the share sheet", 20_000L) {
                compose.exists(counter)
            }
            if (compose.exists(hasTestTag("atlas-share-location-sheet"))) {
                compose.tap(hasTestTag("atlas-share-location-cancel"))
            }
        }
        step(6, "Back from the viewer lands on the grid") {
            back()
            compose.awaitThat("the grid with tiles after Back", 20_000L) {
                compose.exists(gridMatcher) && tiles().size >= 6
            }
            gridMark = firstTile()
        }
        step(7, "Open Collections and a story") {
            compose.tap(hasTestTag("atlas-nav-albums")) {
                compose.exists(hasTestTag("atlas-collections-landing"))
            }
            compose.openStories()
            compose.awaitThat("the story grid", 60_000L) { compose.exists(hasTestTag("atlas-stories-grid")) }
            compose.tap(hasTestTag("atlas-story-on_this_day"))
            compose.awaitThat("the story player", 30_000L) { compose.exists(hasTestTag("atlas-story-player")) }
        }
        step(8, "Play the story and close it") {
            compose.awaitThat("a moment of the story playing") {
                compose.exists(hasContentDescription("Moment ", substring = true))
            }
            compose.tap(hasTestTag("atlas-story-next"))
            compose.awaitThat("the story to reach another moment", 10_000L) {
                compose.exists(hasContentDescription("Moment 2 of", substring = true))
            }
            compose.tap(hasTestTag("atlas-story-close"))
            compose.awaitThat("the story player to close", 15_000L) {
                !compose.exists(hasTestTag("atlas-story-player"))
            }
            compose.awaitWindowSettled()
            shot("acceptance-daily-story-close")
        }
        step(9, "Search by a place") {
            // The place is the album folder name the photos sit in.
            val beachIds = ids("%$BEACH%")
            check(beachIds.isNotEmpty()) { "the fixture library has no $BEACH photos" }
            compose.openGlobalSearch()
            compose.typeText(hasTestTag("atlas-search-field"), "Beach", KeyboardAfter.Hidden)
            compose.awaitThat("search results that are all from the $BEACH folder", 30_000L) {
                val seen = tiles()
                seen.isNotEmpty() && seen.all { it in beachIds }
            }
        }
        step(10, "Return to the grid at the same position") {
            compose.tap(hasTestTag("atlas-nav-photos"))
            compose.awaitThat("the Photos grid again", 20_000L) {
                compose.exists(gridMatcher) && tiles().isNotEmpty()
            }
            compose.awaitWindowSettled()
            val mark = gridMark
            check(mark != null) { "step 6 never recorded the grid position" }
            check(firstTile() == mark) {
                "the grid starts at tile ${firstTile()} but started at $mark before the " +
                    "Collections and Search visits"
            }
        }

        report()
    }

    @Test fun atlasM1Journey() {
        val previousRemove = ShareLocationModel.rememberedRemove(instrumentation.targetContext)
        var moved: Uri? = null
        try {
            step(1, "Move a photo to Trash and see it there") {
                pictures()
                val photo = insertPhoto()
                moved = photo
                val tile = showPhoto(photo)
                compose.onNode(tile).performTouchInput { longClick() }
                compose.waitForNode(hasText("1 selected"))
                compose.tap(hasTestTag("atlas-selection-trash"))
                allowConsent("move to Trash")
                openTrash(photo)
            }
            step(2, "Restore the photo to Pictures") {
                // Usually step 1's photo with Trash still open. When step 1 failed earlier,
                // Restore is still judged on its own.
                val photo = moved ?: insertPhoto()
                if (stateOf(photo) != TrashRowState.TRASHED) seedTrash(photo)
                if (!compose.exists(hasTestTag("atlas-trash-tile"))) {
                    pictures()
                    openTrash(photo)
                }
                trashAction(photo, "restore", TrashRowState.ACTIVE)
                pictures()
                showPhoto(photo)
            }
            step(3, "Delete forever from Trash and MediaStore") {
                pictures()
                removeOwnTrash()
                val photo = insertPhoto()
                seedTrash(photo)
                openTrash(photo)
                trashAction(photo, "delete", TrashRowState.MISSING)
            }
            step(4, "Delete a folder from More and find its photos in Trash") {
                pictures()
                val folder = "ATLAS-M1-${java.util.UUID.randomUUID().toString().take(8)}"
                val photos = List(2) { insertPhoto(folder) }
                photos.forEach { awaitPublished(it) }
                openAlbum(folder)
                compose.tap(hasTestTag("atlas-header-more")) { compose.exists(hasTestTag("atlas-folder-select")) }
                val members = library().filter { it.relativePath.trimEnd('/') == "Pictures/$folder" }
                check(members.size == photos.size && members.map { it.id }.toSet() == photos.map { ContentUris.parseId(it) }.toSet()) {
                    "Unexpected membership in $folder: ${members.map { it.id }} for $photos"
                }
                compose.waitForNode(hasTestTag("atlas-folder-delete"))
                compose.tap(hasTestTag("atlas-folder-delete"))
                allowConsent("delete folder")
                var states = emptyMap<String, TrashRowState>()
                val late = runCatching {
                    compose.awaitThat("the photos of $folder in Trash", 30_000L) {
                        states = trash.states(photos.map { it.toString() })
                        states.values.all { it == TrashRowState.TRASHED }
                    }
                }.exceptionOrNull()
                check(late == null) { "After Delete folder: $states; $late" }
            }
            step(5, "Share a JPEG with Remove location") { shareWithoutLocation("jpeg") }
            step(6, "Share a HEIC with Remove location") { shareWithoutLocation("heic") }
            step(7, "Tap Pictures again to see the newest photo") {
                fun newestPhoto() = library().filterNot { it.isVideo }.maxBy { it.takenAtMillis }.id
                fun visibleTiles() = tiles { !it.boundsInRoot.isEmpty }
                var target: Long? = null
                var top = emptyList<String>()
                try {
                    pictures()
                    awaitLibraryStill(inPictures = true)
                    val newest = newestPhoto().also { target = it }
                    grid.performScrollToIndex(0)
                    compose.awaitWindowSettled()
                    top = gridReport()
                    top.forEach { Log.i("ATLAS_DIAG", "step 7 at the top: $it") }
                    check(newest in visibleTiles()) { "Newest photo $newest missing at the top of Pictures: ${tiles()}" }
                    scrollUntilGone(newest)
                    check(newest !in visibleTiles()) { "Newest tile $newest never left the screen" }
                    compose.tap(hasTestTag("atlas-nav-photos"))
                    compose.awaitThat("Pictures at the top with newest tile $newest") {
                        scrollValue() == 0f && newest in visibleTiles()
                    }
                } catch (failure: Throwable) {
                    fun read(value: () -> Any?) = runCatching(value).getOrElse { it }
                    val scroll = read { scrollValue() }
                    val first = read { visibleTiles().firstOrNull() }
                    val position = read {
                        val id = target ?: newestPhoto()
                        val nodes = compose.onAllNodes(tileMatcher(id), useUnmergedTree = true)
                            .fetchSemanticsNodes(atLeastOneRootRequired = false)
                        "$id bounds=${nodes.map { it.boundsInRoot }}"
                    }
                    throw AssertionError("scroll=$scroll, first=$first, newest=$position, " +
                        "at the top: $top: $failure", failure)
                }
            }
            step(8, "Keep the grid position when a photo arrives in the viewer") {
                pictures()
                scrollDown()
                val mark = checkNotNull(firstTile())
                val before = tileTops()
                val library = ids("%ATLAS-Journey-%")
                val visible = tiles().filter { it in library }
                check(visible.isNotEmpty()) { "No synthetic journey tiles in ${tiles()}" }
                compose.tap(tileMatcher(visible[visible.size / 2]))
                compose.waitForNode(counter)
                awaitPublished(insertPhoto())
                back()
                compose.awaitThat("Pictures after Back") { compose.exists(gridMatcher) && tiles().isNotEmpty() }
                compose.awaitWindowSettled()
                // The new photo moves every later tile one place along its row, so the photo
                // that was first may sit one column further: its height is what must not change.
                val after = tileTops()
                val top = checkNotNull(before[mark])
                check(after[mark]?.let { kotlin.math.abs(it - top) <= 2 } == true) {
                    "Photo $mark was first at height $top before the insert, now ${after[mark]}; " +
                        "before=$before after=$after"
                }
            }
            step(9, "Favourite a photo without changing the person's photo count") {
                pictures()
                openSyntheticPerson()
                val count = "atlas-person-album-count"
                compose.waitForNode(hasTestTag(count))
                fun countText() = compose.onNodeWithTag(count).fetchSemanticsNode().config[SemanticsProperties.Text]
                val before = countText()
                compose.awaitThat("a synthetic photo on the person page") { tiles().any { it in personIds } }
                val id = tiles().first { it in personIds }
                fun where() = compose.onNode(tileMatcher(id)).fetchSemanticsNode().boundsInRoot
                Log.i("ATLAS_TESTKIT", "P2690 test: first hold on $id at ${where()} tiles=${tiles()}")
                val middle = where().center
                compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("over the photo") {
                    it.boundsInRoot.contains(middle) }, useUnmergedTree = true).fetchSemanticsNodes().forEach {
                    Log.i("ATLAS_TESTKIT", "P2690 test: over $middle: ${it.id} ${it.boundsInRoot} ${it.config}".take(400))
                }
                compose.onNode(tileMatcher(id)).performTouchInput {
                    Log.i("ATLAS_TESTKIT", "P2690 test: finger at $center visible=$visibleSize clock=${compose.mainClock.currentTime} long=${viewConfiguration.longPressTimeoutMillis}")
                    longClick()
                }
                Log.i("ATLAS_TESTKIT", "P2690 test: first hold done, now at ${where()}")
                val first = runCatching { compose.awaitThat("first", 8_000L) { compose.exists(hasText("1 selected")) } }.isSuccess
                Log.i("ATLAS_TESTKIT", "P2690 test: first hold selected=$first at ${where()}")
                if (!first) {
                    compose.onNode(tileMatcher(id)).performTouchInput { longClick() }
                    val second = runCatching { compose.awaitThat("second", 8_000L) { compose.exists(hasText("1 selected")) } }.isSuccess
                    Log.i("ATLAS_TESTKIT", "P2690 test: second hold selected=$second at ${where()}")
                }
                compose.waitForNode(hasText("1 selected"))
                compose.tapFavouriteOfSelection()
                fun favourite() = library().any { it.id == id && it.isFavorite }
                allowConsent("favourite") { favourite() }
                compose.awaitThat("photo $id favourited and selection closed") {
                    !compose.exists(hasTestTag("atlas-selection-bottom-bar")) && favourite()
                }
                compose.awaitWindowSettled()
                compose.waitForNode(hasTestTag(count))
                check(countText() == before) { "Person count was $before, now ${countText()}" }
            }
            reportMilestone("m1")
        } finally {
            ShareLocationModel.rememberRemove(instrumentation.targetContext, previousRemove)
            removeCreated()
        }
    }

    @Suppress("DEPRECATION")
    private fun shareWithoutLocation(format: String) {
        pictures()
        val original = insertPhoto(format = format)
        fun gps(uri: Uri): List<Float>? = requireNotNull(resolver.openInputStream(uri)).use {
            val coordinates = FloatArray(2)
            if (ExifInterface(it).getLatLong(coordinates)) coordinates.toList() else null
        }
        val before = checkNotNull(gps(original)) { "Synthetic $format $original has no readable GPS" }
        compose.tap(showPhoto(original)) { compose.exists(counter) }

        // As in Share1aLocationEvidenceTest, intercept before any external app can open.
        val seen = java.util.concurrent.atomic.AtomicReference<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CHOOSER && intent.action != Intent.ACTION_SEND) return null
                seen.set(Intent(intent))
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            compose.tap(hasTestTag("atlas-share-media")) { compose.exists(hasTestTag("atlas-share-location-sheet")) }
            if (compose.exists(hasTestTag("atlas-share-location-status-off"))) {
                compose.tap(hasTestTag("atlas-share-remove-location"))
            }
            compose.awaitThat("verified $format copy without location") {
                val failure = listOf("unsupported", "failed", "unknown", "no_location").firstOrNull {
                    compose.exists(hasTestTag("atlas-share-location-status-$it"))
                }
                check(failure == null) { "$format: $failure. ${compose.screenDump("Remove location")}" }
                compose.exists(hasTestTag("atlas-share-location-status-ready"))
            }
            compose.tap(hasTestTag("atlas-share-location-share"))
            compose.awaitThat("the $format chooser") { seen.get() != null }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        val chooser = seen.get()
        check(chooser.action == Intent.ACTION_CHOOSER) { "Expected chooser, got $chooser" }
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        check(send.action == Intent.ACTION_SEND) { "Expected ACTION_SEND, got $send" }
        val copy = requireNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        check(copy.authority == ShareDerivativeProvider.authority(instrumentation.targetContext) &&
            send.clipData?.getItemAt(0)?.uri == copy) { "Expected a shared derivative, got $copy and ${send.clipData}" }
        val sharedGps = gps(copy)
        val after = gps(original)
        check(sharedGps == null && after == before) {
            "$format GPS: shared $copy=$sharedGps, original $original before=$before after=$after"
        }
    }

    private fun report() {
        // Whatever the failures were, the two renders still exist.
        shot("acceptance-daily-grid")
        shot("acceptance-daily-story-close")
        report("acceptance-daily-journey.jsonl", "journey: atlas-daily passed", TAG)
    }

    /** Saves a render once; a later call for the same name only fills it if no earlier step did. */
    private fun shot(name: String) {
        if (name in shots) return
        runCatching { saveUiEvidence("$name.png") }
            .onSuccess { shots += name }
            .onFailure { Log.w(TAG, "render $name failed: $it") }
    }

    private fun firstTile(): Long? = tiles().firstOrNull()

    /** Tops of the visible media tiles in px (unclipped), by photo id, in reading order. */
    private fun tileTops(): Map<Long, Int> = compose.onAllNodes(SemanticsMatcher("a media tile") {
        tileId(it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) != null
    }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .associate { checkNotNull(tileId(it.config[SemanticsProperties.TestTag])) to it.positionInRoot.y.toInt() }

    private fun viewerIndex(): Int = compose.onNodeWithTag("atlas-photo-counter")
        .fetchSemanticsNode().config[SemanticsProperties.Text]
        .joinToString("") { it.text }.substringBefore(" of ").trim().toInt() - 1
}
