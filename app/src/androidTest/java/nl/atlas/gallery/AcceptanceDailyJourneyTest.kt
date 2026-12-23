package nl.atlas.gallery

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.ContentValues
import android.content.ContextWrapper
import android.content.Intent
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceEmbeddedDetection
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FacePixelBounds
import nl.atlas.gallery.featureface.FaceSourceSkipped
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.YuNetModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featureshare.ShareDerivativeProvider
import nl.atlas.gallery.featuretrash.TrashLoad
import nl.atlas.gallery.featuretrash.TrashRepository
import nl.atlas.gallery.featuretrash.TrashRowState
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.time.LocalDate
import java.time.ZoneId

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
class AcceptanceDailyJourneyTest {
    private val zone = ZoneId.systemDefault()

    // 160 invented photos, one per day. The first four are dated on today's
    // month/day in earlier years so the On this day story qualifies. Every third
    // photo lives in the "Beach" folder (the place search finds), the rest in "City".
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(LIBRARY) { 120 to 90 },
        folderOf = { step -> if (step % 3 == 0) BEACH else CITY },
        // The story photos carry their date in a camera-style name too: the emulator's
        // media scanner can drop DATE_TAKEN on a PNG without EXIF (as StoriesJourneyTest).
        nameOf = { step, _ ->
            if (step <= 4) "IMG_${onThisDay(step).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)}_10000$step.png"
            else "JOURNEYPIC_$step.png"
        },
        takenOf = { step, now ->
            if (step <= 4) onThisDay(step).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
            else now - step * 86_400_000L
        })
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(fixtures).around(m1People()).around(compose)

    /** Multiples of four years keep a Feb 29 run on a real leap day. */
    private fun onThisDay(step: Int): LocalDate = LocalDate.now(zone).minusYears(4L * step)

    private class Outcome(val step: Int, val name: String, val pass: Boolean, val reason: String)

    private val outcomes = mutableListOf<Outcome>()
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
            compose.onNodeWithTag("atlas-main-pager").performTouchInput { swipeLeft() }
            compose.awaitThat("the viewer to move to the next photo", 10_000L) {
                viewerIndex() == opened + 1
            }
        }
        step(4, "Pinch to zoom the photo") {
            // The zoom pose is a test-only probe the real app does not publish, so the
            // observable is the viewer's own rule: a zoomed photo pans instead of paging.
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
            compose.tap(hasTestTag("atlas-header-more"))
            compose.awaitThat("the Stories menu entry") {
                compose.exists(hasTestTag("atlas-albums-menu-stories"))
            }
            compose.tap(hasTestTag("atlas-albums-menu-stories"))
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
            compose.tap(hasTestTag("atlas-nav-search"))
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

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val resolver get() = instrumentation.targetContext.contentResolver
    private val trash get() = TrashRepository(instrumentation.targetContext)
    private val created = mutableListOf<Uri>()
    private val grid get() = compose.onAllNodes(gridMatcher).onFirst()

    // PersonPageSelectionJourneyTest's isolated store with synthetic detections, no model or photo reads.
    private lateinit var people: PeopleDiscoveryHost
    private var personIds = emptySet<Long>()

    private fun m1People() = TestRule { base, description ->
        if (description.methodName != "atlasM1Journey") base else object : Statement() {
            override fun evaluate() {
                val target = instrumentation.targetContext
                val db = "m1-${java.util.UUID.randomUUID()}.db"
                val store = FaceIndexStore(object : ContextWrapper(target) {
                    override fun getDatabasePath(name: String) = target.getDatabasePath(db)
                    override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
                        target.openOrCreateDatabase(db, mode, factory)
                    override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                        errorHandler: DatabaseErrorHandler?) = target.openOrCreateDatabase(db, mode, factory, errorHandler)
                })
                PeopleScanWorkRuntime.clear()
                try {
                    people = PeopleDiscoveryHost(
                        store = store, photoGrantCurrent = { true },
                        inferenceFactory = {
                            FaceEmbeddingPipeline(YuNetModel.DETECTOR_VERSION, SFaceModel.EMBEDDER_VERSION) {
                                listOf(FaceEmbeddedDetection(FacePixelBounds(20, 20, 64, 64),
                                    FloatArray(SFaceModel.DIMENSION) { if (it == 3) 1f else 0f }))
                            }
                        },
                        readerFor = { directory ->
                            FaceFrameReader { lease, _ ->
                                val uri = Uri.parse(directory.authorizedUri(lease.media))
                                if (ContentUris.parseId(uri) !in personIds) throw FaceSourceSkipped("NOT_A_FIXTURE")
                                AndroidBitmapFaceFrame(Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888))
                            }
                        },
                        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
                        scheduler = object : PeopleScanScheduling {
                            override fun start() = Unit
                            override fun next() = Unit
                            override fun later() = Unit
                            override fun cancel() = Unit
                        })
                    PeopleDiscoveryHost.replaceAppForTest(people)
                    base.evaluate()
                } finally {
                    PeopleDiscoveryHost.replaceAppForTest(null)
                    PeopleScanWorkRuntime.clear()
                    store.close()
                    target.deleteDatabase(db)
                }
            }
        }
    }

    private fun openSyntheticPerson() {
        personIds = ids("%ATLAS-Journey-%").take(6).toSet()
        check(personIds.size == 6) { "Expected six synthetic person photos, got $personIds" }
        compose.openPeopleSection()
        compose.waitForNode(hasTestTag("atlas-people-home"))
        if (compose.exists(hasText("Discover faces"))) compose.tap(hasText("Discover faces"))
        else {
            compose.tap(hasTestTag("atlas-header-more"))
            compose.waitForNode(hasTestTag("atlas-people-start"))
            compose.tap(hasTestTag("atlas-people-start"))
        }
        val target = instrumentation.targetContext
        fun epoch() = PeopleScanWorkRuntime.acquire(target)?.use { it.epoch }
        compose.awaitThat("synthetic People scan", 60_000L) {
            val current = epoch() ?: return@awaitThat false
            val result = runBlocking { runPeopleScanBatch(target) { false } }
            result?.stop == FaceBatchStop.NO_PENDING && epoch() == current
        }
        val scope = checkNotNull(epoch())
        val group = checkNotNull(people.reviewState(scope)).clusters.unknownClusters.single()
        val anchor = group.id.anchor.localHex
        check(people.nameUnknownCluster(PhotoPerson.Unnamed(scope, anchor, anchor), "ATLAS-M1")) {
            "Could not name the synthetic group in $scope"
        }
        val person = hasTestTag("atlas-native-person-album") and hasContentDescription("ATLAS-M1", substring = true)
        compose.waitForNode(person)
        compose.tap(person)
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
                compose.openAlbumsSection()
                val card = hasTestTag("atlas-album-card") and hasText(folder, substring = true)
                compose.onNodeWithTag("atlas-album-grid").performScrollToNode(card)
                // A card can sit under the floating nav pill (FolderTrashJourneyTest), so use its own action.
                compose.onNode(card).performSemanticsAction(SemanticsActions.OnClick)
                compose.waitForNode(hasTestTag("atlas-header-title") and hasText(folder))
                compose.tap(hasTestTag("atlas-header-more")) { compose.exists(hasTestTag("atlas-library-status")) }
                val members = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
                    .publishedInventory.value.items.filter { it.relativePath.trimEnd('/') == "Pictures/$folder" }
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
                pictures()
                grid.performScrollToIndex(0)
                compose.awaitWindowSettled()
                val inventory = ViewModelProvider(compose.activity)[GalleryViewModel::class.java].publishedInventory.value
                val newest = inventory.items.filterNot { it.isVideo }.maxBy { it.takenAtMillis }.id
                check(newest in tiles()) { "Newest photo $newest missing at the top of Pictures: ${tiles()}" }
                scrollDown()
                check(newest !in tiles()) { "Newest tile $newest never left the screen" }
                compose.tap(hasTestTag("atlas-nav-photos"))
                compose.awaitThat("Pictures at the top with newest tile $newest") {
                    scrollValue() == 0f && newest in tiles()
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
                compose.onNode(tileMatcher(id)).performTouchInput { longClick() }
                compose.waitForNode(hasText("1 selected"))
                compose.tap(hasTestTag("atlas-selection-more"))
                compose.tap(hasTestTag("atlas-selection-more-favourite"), useUnmergedTree = true)
                val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
                fun favourite() = vm.publishedInventory.value.items.any { it.id == id && it.isFavorite }
                allowConsent("favourite") { favourite() }
                compose.awaitThat("photo $id favourited and selection closed") {
                    !compose.exists(hasTestTag("atlas-selection-bottom-bar")) && favourite()
                }
                compose.awaitWindowSettled()
                compose.waitForNode(hasTestTag(count))
                check(countText() == before) { "Person count was $before, now ${countText()}" }
            }
            runCatching { report("acceptance-m1-journey.jsonl", "journey: atlas-m1 passed", "ATLAS_DIAG") }
                .onFailure { Log.e("ATLAS_DIAG", "Writing acceptance-m1-journey.jsonl", it) }
        } finally {
            ShareLocationModel.rememberRemove(instrumentation.targetContext, previousRemove)
            created.forEach { uri ->
                runCatching { resolver.delete(uri, null, null) }
                    .onFailure { Log.w(TAG, "Cleanup $uri", it) }
            }
        }
    }

    // Return from the previous step, including an unsupported action's still-open menu.
    private fun pictures() {
        for (tag in listOf("atlas-library-status", "atlas-share-location-sheet", "atlas-viewer",
            "atlas-trash-preview", "atlas-trash", "atlas-selection-bottom-bar")) {
            if (compose.exists(hasTestTag(tag))) dismissWithBack(compose, hasTestTag(tag))
        }
        // An open folder also selects Pictures, but its grid contains only that folder.
        val folder = hasTestTag("atlas-header-title") and hasText("ATLAS-M1-", substring = true)
        if (compose.exists(folder)) dismissWithBack(compose, folder)
        val photos = hasTestTag("atlas-nav-photos")
        compose.waitForNode(photos)
        if (!compose.exists(photos and androidx.compose.ui.test.isSelected())) {
            compose.tap(photos) { compose.exists(photos and androidx.compose.ui.test.isSelected()) }
        }
        compose.awaitThat("Pictures grid with tiles", 60_000L) { compose.exists(gridMatcher) && tiles().isNotEmpty() }
    }

    private fun scrollValue() = grid.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun scrollDown() {
        grid.performScrollToIndex(30)
        compose.awaitThat("Pictures beyond the first row") { scrollValue() > 0f && tiles().size >= 3 }
        compose.awaitWindowSettled()
    }

    private fun awaitPublished(uri: Uri) {
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        compose.awaitThat("Atlas inventory includes $uri", 30_000L) {
            vm.publishedInventory.value.items.any { it.id == ContentUris.parseId(uri) && !it.isVideo }
        }
    }

    private fun showPhoto(uri: Uri): SemanticsMatcher {
        awaitPublished(uri)
        val tile = tileMatcher(ContentUris.parseId(uri))
        grid.performScrollToNode(tile)
        compose.waitForNode(tile)
        return tile
    }

    private fun openTrash(photo: Uri) {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums")) { compose.exists(hasTestTag("atlas-collections-landing")) }
        val row = hasTestTag("atlas-collections-trash-row")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(row)
        compose.liftAboveNavPill(row, "atlas-collections-list")
        // The Android consent window may just have closed over this screen.
        compose.awaitWindowSettled()
        compose.tap(row) { compose.exists(hasTestTag("atlas-trash")) }
        compose.waitForNode(hasTestTag("atlas-trash-tile"))
        onlyTrashPhoto(photo)
    }

    private fun stateOf(photo: Uri) = trash.states(listOf(photo.toString()))[photo.toString()]

    /** Puts one of this test's own photos in Trash without the app. */
    private fun seedTrash(photo: Uri) {
        check(photo in created) { "$photo is not this test's photo" }
        check(resolver.update(photo, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_TRASHED, 1)
        }, null, null) == 1) { "Could not seed Trash with $photo" }
    }

    /** Clears what earlier steps left in Trash, so a step fails for its own reason. Only this test's rows. */
    private fun removeOwnTrash() = created.filter { stateOf(it) == TrashRowState.TRASHED }.forEach { uri ->
        resolver.delete(uri, null, null)
        check(stateOf(uri) == TrashRowState.MISSING) { "Earlier photo $uri is still in Trash: ${stateOf(uri)}" }
    }

    // Trash tiles expose no ID. Never act on an ambiguous tile or empty the bin.
    private fun onlyTrashPhoto(photo: Uri) {
        val load = trash.load()
        check(photo in created && load is TrashLoad.Items && !load.limited &&
            load.items.singleOrNull()?.uri == photo.toString()) { "Expected only $photo in Trash, got $load" }
    }

    private fun trashAction(photo: Uri, action: String, expected: TrashRowState) {
        onlyTrashPhoto(photo)
        compose.tap(hasTestTag("atlas-trash-tile")) { compose.exists(hasTestTag("atlas-trash-preview")) }
        compose.tap(hasTestTag("atlas-trash-preview-$action"))
        allowConsent(action)
        compose.waitForNode(hasTestTag("atlas-trash-empty"))
        val states = trash.states(listOf(photo.toString()))
        check(states[photo.toString()] == expected) { "Expected $expected after $action, got $states" }
    }

    // TrashJourneyTest's MediaProvider-only Allow path. Never accept another app's dialog.
    private fun allowConsent(action: String, done: () -> Boolean = { false }) {
        fun allowButton(): AccessibilityNodeInfo? {
            clearSystemAnrDialogs()
            val ui = interactiveUiAutomation()
            val roots = ui.windows.mapNotNull { it.root } + listOfNotNull(ui.rootInActiveWindow)
            return roots.filter { it.packageName?.toString()?.startsWith("com.android.providers.media") == true }
                .flatMap { it.findAccessibilityNodeInfosByText("Allow") }
                .firstNotNullOfOrNull { node ->
                    val label = node.text?.toString()?.trim().orEmpty()
                    if (label.equals("Allow", true) || label.startsWith("Allow ", true))
                        generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
                    else null
                }
        }
        compose.awaitThat("Android MediaProvider consent for $action", 30_000L) {
            if (done()) return@awaitThat true
            val button = allowButton() ?: return@awaitThat false
            check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Allow refused for $action: $button" }
            true
        }
        compose.awaitThat("Android's $action dialog to close") { allowButton() == null }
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

    private fun insertPhoto(folder: String = "ATLAS-M1", format: String = "jpeg"): Uri {
        val bytes = if (format == "heic") gpsHeic() else gpsJpeg()
        val uri = requireNotNull(resolver.insert(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "M1-${System.nanoTime()}.$format")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/$folder/")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/$format")
                put(MediaStore.MediaColumns.DATE_TAKEN, System.currentTimeMillis())
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        created += uri
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
        check(resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null) == 1) { "Could not publish $uri" }
        return uri
    }

    // Share1aFixtures' 128-byte synthetic TIFF (GPS IFD, 52°22' N, 4°53' E).
    private fun gpsExif() = "Exif\u0000\u0000".toByteArray() + Base64.decode(
        "TU0AKgAAAAgAAYglAAQAAAABAAAAGgAAAAAABAABAAIAAAACTgAAAAACAAUAAAADAAAAUAADAAIAAAACRQAAAAAE" +
            "AAUAAAADAAAAaAAAAAAAAAA0AAAAAQAAABYAAAABAAAAAAAAAAEAAAAEAAAAAQAAADUAAAABAAAAAAAAAAE=",
        Base64.DEFAULT)

    private fun gpsJpeg(): ByteArray {
        val bitmap = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        try {
            bitmap.eraseColor(android.graphics.Color.BLUE)
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out))
        } finally {
            bitmap.recycle()
        }
        val jpeg = out.toByteArray()
        val exif = gpsExif()
        return ByteBuffer.allocate(jpeg.size + 4 + exif.size).put(jpeg, 0, 2)
            .putShort(0xffe1.toShort()).putShort((exif.size + 2).toShort()).put(exif)
            .put(jpeg, 2, jpeg.size - 2).array()
    }

    /** Keep the editor fixture's encoded image and properties, adding Exif item 2 describing image 1. */
    private fun gpsHeic(): ByteArray {
        val source = instrumentation.context.assets.open("editor/synthetic-quadrant-64x48.heic").use { it.readBytes() }
        fun int(n: Int) = ByteBuffer.allocate(4).putInt(n).array()
        fun short(n: Int) = ByteBuffer.allocate(2).putShort(n.toShort()).array()
        fun box(type: String, data: ByteArray) = int(8 + data.size) + type.toByteArray() + data
        fun full(type: String, data: ByteArray) = box(type, int(0) + data)
        fun payload(type: String): ByteArray {
            val offset = source.toString(Charsets.ISO_8859_1).indexOf(type) - 4
            check(offset >= 0) { "Missing $type in synthetic HEIC" }
            return source.copyOfRange(offset + 8, offset + ByteBuffer.wrap(source).getInt(offset))
        }
        val image = payload("mdat")
        val exif = int(6) + gpsExif()
        fun item(id: Int, type: String) = box("infe", int(2 shl 24) + short(id) + short(0) +
            type.toByteArray() + byteArrayOf(0))
        fun location(id: Int, offset: Int, size: Int) =
            short(id) + short(0) + short(1) + int(offset) + int(size)
        fun meta(start: Int) = full("meta", box("hdlr", payload("hdlr")) + full("pitm", short(1)) +
            full("iloc", short(0x4400) + short(2) + location(1, start, image.size) +
                location(2, start + image.size, exif.size)) +
            full("iinf", short(2) + item(1, "hvc1") + item(2, "Exif")) +
            full("iref", box("cdsc", short(2) + short(1) + short(1))) + box("iprp", payload("iprp")))
        val ftyp = box("ftyp", payload("ftyp"))
        return ftyp + meta(ftyp.size + meta(0).size + 8) + box("mdat", image + exif)
    }

    // ---- the step runner and the report ----

    private fun step(number: Int, name: String, body: () -> Unit) {
        val outcome = try {
            body()
            Outcome(number, name, true, "")
        } catch (e: Throwable) {
            // The full raw error: nothing is shortened or swapped for a label.
            Outcome(number, name, false, "${e.javaClass.name}: ${e.message}")
        }
        Log.i(TAG, "step ${outcome.step} ${if (outcome.pass) "PASS" else "FAIL"} ${outcome.name} ${outcome.reason}")
        outcomes += outcome
    }

    private fun report() {
        // Whatever the failures were, the two renders still exist.
        shot("acceptance-daily-grid")
        shot("acceptance-daily-story-close")
        report("acceptance-daily-journey.jsonl", "journey: atlas-daily passed", TAG)
    }

    private fun report(file: String, summary: String, logTag: String) {
        val passed = outcomes.count { it.pass }
        val lines = outcomes.map {
            JSONObject().put("step", it.step).put("name", it.name).put("pass", it.pass)
                .put("reason", it.reason).toString()
        } + "$summary $passed/${outcomes.size}"
        // The shard prints ATLAS_DIAG, but only pulls the daily JSONL by name.
        lines.forEach { Log.i(logTag, it) }
        writeUiEvidenceFile(file, (lines.joinToString("\n") + "\n").toByteArray())
    }

    /** Saves a render once; a later call for the same name only fills it if no earlier step did. */
    private fun shot(name: String) {
        if (name in shots) return
        runCatching { saveUiEvidence("$name.png") }
            .onSuccess { shots += name }
            .onFailure { Log.w(TAG, "render $name failed: $it") }
    }

    // ---- reading the screen ----

    private val gridMatcher = hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-ratio-gallery") or
        hasTestTag("atlas-feature-grid")

    private val counter = hasTestTag("atlas-photo-counter")

    private fun tileMatcher(id: Long) = SemanticsMatcher("tile $id") { node ->
        tileId(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) == id
    }

    private fun tileId(tag: String): Long? = when {
        tag.startsWith("atlas-timeline-media-") -> tag.removePrefix("atlas-timeline-media-").toLongOrNull()
        tag.startsWith("atlas-grid-media-") -> tag.removePrefix("atlas-grid-media-").substringBefore('-').toLongOrNull()
        else -> null
    }

    /** Visible tile ids in reading order. */
    private fun tiles(): List<Long> = compose.onAllNodes(SemanticsMatcher("a media tile") {
        tileId(it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) != null
    }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        .sortedWith(compareBy({ it.boundsInRoot.top.toInt() / 8 }, { it.boundsInRoot.left }))
        .mapNotNull { tileId(it.config[SemanticsProperties.TestTag]) }.distinct()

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

    /** MediaStore ids of the fixtures whose folder matches [pathLike]. */
    private fun ids(pathLike: String): Set<Long> {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val out = mutableSetOf<Long>()
        resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf(pathLike, "JOURNEYPIC_%"), null)?.use { c ->
            while (c.moveToNext()) out += c.getLong(0)
        }
        return out
    }

    private fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private companion object {
        const val TAG = "ATLAS_JOURNEY"
        const val LIBRARY = 160
        const val BEACH = "ATLAS-Journey-Beach"
        const val CITY = "ATLAS-Journey-City"
    }
}
