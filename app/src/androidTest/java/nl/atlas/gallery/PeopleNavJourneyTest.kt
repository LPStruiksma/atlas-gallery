package nl.atlas.gallery

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.testkit.KeyboardAfter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * PEOPLE-NAV (#1646), end to end in the real MainActivity on the S24+ display:
 * the People list and the Hidden list keep their search query and their scroll
 * place (the first visible tile and its pixel offset) when a person page opens
 * above them and Back returns, and across an Activity recreation; an "Add name"
 * row opens its own group's page and comes back to the same place.
 *
 * Fixture: [PHOTOS] synthetic photos (flat colour PNGs) in MediaStore, published
 * by the app's own "Discover faces" through a real [PeopleDiscoveryHost] over an
 * app-private [FaceIndexStore]. The test then answers the scan itself: [PEOPLE]
 * named people and [HIDDEN] hidden ones with a photo each, and [GROUPS] unnamed
 * groups of [GROUP] photos, grouped by the app's own store and named through the
 * host. No face is detected and no real person or photo is involved.
 */
@RunWith(AndroidJUnit4::class)
class PeopleNavLightJourneyTest : PeopleNavJourney(dark = false)

@RunWith(AndroidJUnit4::class)
class PeopleNavDarkJourneyTest : PeopleNavJourney(dark = true)

abstract class PeopleNavJourney(private val dark: Boolean) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val dir = File(target.cacheDir, "people-nav-1646-" + UUID.randomUUID())
    private val inserted = mutableListOf<Uri>()
    private val stores = mutableListOf<FaceIndexStore>()
    private val suffix = if (dark) "dark" else "light"
    private val optIn = object : PeopleOptInMemory {
        @Volatile var value: PeopleOptIn? = null
        override fun load() = value
        override fun save(value: PeopleOptIn?) { this.value = value }
    }
    private lateinit var host: PeopleDiscoveryHost
    private lateinit var store: FaceIndexStore

    private val setup = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                    .forEach { instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it) }
                clearGalleryInventoryCacheForTest(target)
                PeopleScanWorkRuntime.clear()
                try {
                    insertPhotos()
                    installHost()
                    base.evaluate()
                } finally {
                    PeopleDiscoveryHost.replaceAppForTest(null)
                    PeopleScanWorkRuntime.clear()
                    stores.forEach { runCatching { it.close() } }
                    dir.deleteRecursively()
                    inserted.forEach { runCatching { target.contentResolver.delete(it, null, null) } }
                }
            }
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark)).around(setup).around(compose)

    /** One tile as the list shows it: the person's name and its top edge below the list top. */
    private data class Place(val name: String, val offsetPx: Float)

    @Test fun backFromAPersonKeepsTheScrollPlace() {
        seedPeople()
        compose.awaitScreenStill("people-nav-1646")
        val firstScreen = tileNames()
        // 20+ tiles down (a tile is ~580 px tall), then a part-tile nudge so the offset is not 0.
        scrollListBy(12_000f)
        scrollListBy(137f)
        compose.awaitScreenStill("people-nav-1646")
        // Read the place and take the render at the same settled moment.
        val before = place()
        saveUiEvidence("1646-people-nav-scrolled-$suffix.png")
        assertTrue("the list travelled past the first screenful (first tile ${before.name}, " +
            "first screen $firstScreen)", before.name !in firstScreen)

        openPerson()
        goBack()

        compose.awaitScreenStill("people-nav-1646")
        val after = place()
        saveUiEvidence("1646-people-nav-after-back-$suffix.png")
        assertEquals("the same first tile after Back", before.name, after.name)
        assertTrue("the same pixel offset after Back (was ${before.offsetPx}, is ${after.offsetPx}, tile ${before.name})",
            kotlin.math.abs(before.offsetPx - after.offsetPx) <= 2f)
    }

    @Test fun backFromAPersonKeepsTheSearchAndItsResults() {
        seedPeople()
        val unfiltered = tileNames()
        compose.tap(hasTestTag("atlas-search-expand"))
        compose.typeText(hasTestTag("atlas-scoped-search-field"), QUERY, KeyboardAfter.Hidden)
        compose.awaitThat("the list is filtered by \"$QUERY\"", 30_000L) {
            tileNodes().isNotEmpty() && tileNames() != unfiltered
        }
        compose.awaitScreenStill("people-nav-1646")
        val before = place()
        val beforeShown = wholeNames()
        saveUiEvidence("1646-people-nav-search-$suffix.png")

        openPerson()
        goBack()

        val after = place()
        assertEquals("the same first result after Back", before.name, after.name)
        assertEquals("the same filtered results on screen after Back", beforeShown, wholeNames())
        assertTrue("the same pixel offset after Back (was ${before.offsetPx}, is ${after.offsetPx}, tile ${before.name})",
            kotlin.math.abs(before.offsetPx - after.offsetPx) <= 2f)
        assertTrue("the search field shows the kept query",
            compose.exists(androidx.compose.ui.test.hasText(QUERY), useUnmergedTree = true))
        // The brief: the results come back, the keyboard does not.
        compose.onNodeWithTag("atlas-scoped-search-field").assertIsNotFocused()
        compose.awaitScreenStill("people-nav-1646")
        saveUiEvidence("1646-people-nav-search-back-$suffix.png")
    }

    @Test fun theHiddenListAndAnAddNameRowComeBackToTheSamePlaceToo() {
        seedPeople()
        // An "Add name" row: past the named people, so far down the list.
        compose.onNodeWithTag("atlas-people-home").performScrollToNode(hasTestTag("atlas-people-unnamed"))
        scrollListBy(260f)
        compose.awaitScreenStill("people-nav-1646")
        val groups = rowTops("atlas-people-unnamed", "atlas-people-home")
        saveUiEvidence("1646-people-nav-add-name-$suffix.png")
        tapWholeRow("atlas-people-unnamed", "atlas-people-home")
        compose.waitForNode(hasTestTag("atlas-person-page"), WAIT_MS, useUnmergedTree = true)
        compose.awaitThat("the group's own $GROUP photos", WAIT_MS) { photosShown() == GROUP }
        assertTrue("the page offers Add name",
            compose.exists(androidx.compose.ui.test.hasText("Add name"), useUnmergedTree = true))
        compose.awaitScreenStill("people-nav-1646")
        saveUiEvidence("1646-people-nav-group-page-$suffix.png")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForNode(hasTestTag("atlas-people-unnamed"), WAIT_MS, useUnmergedTree = true)
        compose.awaitScreenStill("people-nav-1646")
        assertTops("Back from a group", groups, rowTops("atlas-people-unnamed", "atlas-people-home"))

        // Hidden: scrolled, then searched.
        compose.tap(hasTestTag("atlas-header-more"))
        compose.tap(hasTestTag("atlas-people-hidden-open"))
        compose.waitForNode(hasTestTag(HIDDEN_ROW), WAIT_MS, useUnmergedTree = true)
        compose.onNodeWithTag(HIDDEN_LIST).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 700f) }
        compose.awaitScreenStill("people-nav-1646")
        val scrolled = rowTops(HIDDEN_ROW, HIDDEN_LIST)
        saveUiEvidence("1646-people-nav-hidden-$suffix.png")
        openHiddenAndBack()
        assertTops("Back from a hidden person", scrolled, rowTops(HIDDEN_ROW, HIDDEN_LIST))
        compose.tap(hasTestTag("atlas-search-expand"))
        compose.typeText(hasTestTag("atlas-scoped-search-field"), HIDDEN_QUERY, KeyboardAfter.Hidden)
        compose.awaitThat("Hidden is filtered by \"$HIDDEN_QUERY\"", 30_000L) {
            hiddenNames().let { shown -> shown.isNotEmpty() && shown.all { it.startsWith(HIDDEN_QUERY) } }
        }
        compose.awaitScreenStill("people-nav-1646")
        val found = rowTops(HIDDEN_ROW, HIDDEN_LIST)
        openHiddenAndBack()
        assertTops("Back from a found hidden person", found, rowTops(HIDDEN_ROW, HIDDEN_LIST))
        assertTrue("the Hidden search shows its words",
            compose.exists(androidx.compose.ui.test.hasText(HIDDEN_QUERY), useUnmergedTree = true))
        saveUiEvidence("1646-people-nav-hidden-back-$suffix.png")
    }

    private fun openHiddenAndBack() {
        tapWholeRow(HIDDEN_ROW, HIDDEN_LIST)
        compose.waitForNode(hasTestTag("atlas-person-page"), WAIT_MS, useUnmergedTree = true)
        compose.awaitScreenStill("people-nav-1646")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForNode(hasTestTag(HIDDEN_ROW), WAIT_MS, useUnmergedTree = true)
        compose.awaitScreenStill("people-nav-1646")
    }

    /**
     * Taps the first row that is whole inside its list: a cut-off one would be scrolled into view first.
     * A row composed ahead of the viewport but never placed reports the list's own top as its position,
     * so without [isPlaced][androidx.compose.ui.layout.LayoutInfo.isPlaced] the tap goes to whatever is there.
     */
    private fun tapWholeRow(row: String, list: String) {
        val area = compose.onNodeWithTag(list).fetchSemanticsNode().boundsInRoot
        val id = compose.onAllNodes(hasTestTag(row)).fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced && it.positionInRoot.y >= area.top &&
                it.positionInRoot.y + it.size.height <= area.bottom }
            .minBy { it.positionInRoot.y }.id
        compose.tap(androidx.compose.ui.test.SemanticsMatcher("the first whole $row") { it.id == id })
    }

    /** The tops of the rows that reach into a list, from the list's own top. */
    private fun rowTops(row: String, list: String): List<Float> {
        val area = compose.onNodeWithTag(list, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        return compose.onAllNodes(hasTestTag(row), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .filter { it.layoutInfo.isPlaced && it.positionInRoot.y + it.size.height > area.top &&
                it.positionInRoot.y < area.bottom }
            .map { it.positionInRoot.y - area.top }.sorted()
    }

    /** The names in the Hidden list; ten match the search and about seven fit on the screen. */
    private fun hiddenNames(): List<String> = compose.onAllNodes(
        androidx.compose.ui.test.SemanticsMatcher("a hidden name") { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { HIDDEN_RE.matches(it.text) }
        }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    private fun assertTops(after: String, before: List<Float>, now: List<Float>) {
        assertTrue("$after: rows were at $before, are at $now", before.isNotEmpty() && before.size == now.size &&
            before.zip(now).all { (was, tops) -> kotlin.math.abs(was - tops) <= 2f })
    }

    private fun photosShown(): Int = compose.onAllNodes(
        androidx.compose.ui.test.SemanticsMatcher("a photo of the page") {
            it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).size

    @Test fun recreatingTheActivityKeepsTheScrollPlace() {
        seedPeople()
        compose.awaitScreenStill("people-nav-1646")
        scrollListBy(2200f)
        scrollListBy(61f)
        compose.awaitScreenStill("people-nav-1646")
        val before = place()

        compose.activityRule.scenario.recreate()
        compose.waitForNode(hasTestTag("atlas-people-home"), WAIT_MS, useUnmergedTree = true)
        compose.awaitThat("the people tiles are back", 30_000L) { tileNames().isNotEmpty() }
        compose.awaitScreenStill("people-nav-1646")

        val after = place()
        assertEquals("the same first tile after recreate", before.name, after.name)
        assertTrue("the same pixel offset after recreate (was ${before.offsetPx}, is ${after.offsetPx})",
            kotlin.math.abs(before.offsetPx - after.offsetPx) <= 2f)
    }

    @Test fun recreatingTheActivityKeepsTheSearchAndItsResults() {
        seedPeople()
        val unfiltered = tileNames()
        compose.tap(hasTestTag("atlas-search-expand"))
        compose.typeText(hasTestTag("atlas-scoped-search-field"), QUERY, KeyboardAfter.Hidden)
        compose.awaitThat("the list is filtered by \"$QUERY\"", 30_000L) {
            tileNodes().isNotEmpty() && tileNames() != unfiltered
        }
        compose.awaitScreenStill("people-nav-1646")
        val before = place()
        val beforeShown = wholeNames()

        compose.activityRule.scenario.recreate()
        compose.waitForNode(hasTestTag("atlas-people-home"), WAIT_MS, useUnmergedTree = true)
        compose.awaitThat("the filtered people are back", 30_000L) { tileNames().isNotEmpty() }
        compose.awaitScreenStill("people-nav-1646")

        assertTrue("the search field shows the kept query after recreate",
            compose.exists(androidx.compose.ui.test.hasText(QUERY), useUnmergedTree = true))
        assertEquals("the same filtered results after recreate", beforeShown, wholeNames())
        assertEquals("the same first result after recreate", before.name, place().name)
    }

    // ---- People list reads -------------------------------------------------

    private fun tileNodes(): List<SemanticsNode> =
        compose.onAllNodes(hasTestTag("atlas-native-person-album"), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)

    private fun nameOf(node: SemanticsNode): String? {
        val description = node.config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ").orEmpty()
        return NAME_RE.find(description)?.value
    }

    private fun tileNames(): Set<String> = tileNodes().mapNotNull(::nameOf).toSet()

    /** The tile nearest the list top that still reaches into view, and how far its top sits below the list top. */
    private fun place(): Place {
        val listTop = compose.onNodeWithTag("atlas-people-home", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.top
        // positionInRoot is the tile's real top; boundsInRoot is clipped to the list and would hide the offset.
        // A tile composed just past the viewport can report a stale position (not yet placed), so the
        // first tile is the lowest name among those reaching into view: names ascend down the list.
        val first = tileNodes().filter { it.positionInRoot.y + it.size.height > listTop }
            .minByOrNull { nameOf(it).orEmpty() }
        checkNotNull(first) { "no person tile reaches into the list" }
        return Place(checkNotNull(nameOf(first)) { "tile without a name" },
            first.positionInRoot.y - listTop)
    }

    private fun scrollListBy(px: Float) {
        compose.onNodeWithTag("atlas-people-home", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) }
        compose.waitForIdle()
    }

    private fun listBounds() = compose.onNodeWithTag("atlas-people-home", useUnmergedTree = true)
        .fetchSemanticsNode().boundsInRoot

    /** Tiles that sit whole inside the list, top to bottom. */
    private fun wholeTiles(): List<SemanticsNode> {
        val list = listBounds()
        return tileNodes().filter {
            it.positionInRoot.y >= list.top - 1f && it.positionInRoot.y + it.size.height <= list.bottom + 1f
        }.sortedBy { it.positionInRoot.y }
    }

    private fun wholeNames(): List<String> = wholeTiles().mapNotNull(::nameOf)

    private fun openPerson() {
        // A tile composed just past the viewport can report a stale position, so the one to tap is the
        // first whole tile by name (names ascend down the list), which is always drawn on screen.
        val name = checkNotNull(wholeNames().minOrNull()) { "no whole person tile in the list" }
        compose.tap(hasTestTag("atlas-native-person-album") and
            hasContentDescription(name, substring = true))
        compose.waitForNode(hasTestTag("atlas-person-page"), WAIT_MS, useUnmergedTree = true)
        compose.awaitScreenStill("people-nav-1646")
    }

    private fun goBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("the person page is gone and People shows", 30_000L) {
            !compose.exists(hasTestTag("atlas-person-page"), useUnmergedTree = true) &&
                compose.exists(hasTestTag("atlas-people-home"), useUnmergedTree = true) &&
                tileNodes().isNotEmpty()
        }
    }

    // ---- Fixture -----------------------------------------------------------

    private fun insertPhotos() {
        val now = System.currentTimeMillis() + 4 * 86_400_000L
        for (i in 0 until PHOTOS) {
            val taken = now - i * 60_000L
            val uri = requireNotNull(target.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_PEOPLENAV1646_$i.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$FOLDER/")
                    put(MediaStore.Images.Media.DATE_TAKEN, taken)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })) { "Could not create synthetic fixture $i" }
            inserted += uri
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                .apply { eraseColor(0xFF000000.toInt() or (i * 5000 and 0xFFFFFF)) }
            try {
                requireNotNull(target.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally { bitmap.recycle() }
            target.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null)
        }
    }

    private fun installHost() {
        val file = File(dir.apply { mkdirs() }, "faces.db")
        val context: Context = object : ContextWrapper(target) {
            override fun getDatabasePath(name: String): File = file
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?
            ): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, factory)
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?
            ): SQLiteDatabase = SQLiteDatabase.openDatabase(
                file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        }
        store = FaceIndexStore(context).also { stores += it }
        host = PeopleDiscoveryHost(
            store = store,
            photoGrantCurrent = { true },
            inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
            readerFor = { FaceFrameReader { _, _ -> throw AssertionError("nothing is scanned") } },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            },
            optInMemory = optIn
        )
        PeopleDiscoveryHost.replaceAppForTest(host)
    }

    /** Publish through the app's own "Discover faces", then answer the scan with the fixture's people. */
    private fun seedPeople() {
        compose.openPeopleSection(WAIT_MS)
        compose.waitForNode(hasTestTag("atlas-people-home"), WAIT_MS, useUnmergedTree = true)
        compose.tap(androidx.compose.ui.test.hasText("Discover faces"), timeoutMs = WAIT_MS) {
            PeopleScanWorkRuntime.acquire(target)?.use { true } == true ||
                compose.exists(hasTestTag("atlas-people-progress-line"), useUnmergedTree = true)
        }
        compose.awaitThat("a published catalogue", WAIT_MS) {
            PeopleScanWorkRuntime.acquire(target)?.use { true } == true
        }
        val epoch = requireNotNull(store.activeEpoch())
        var photo = 0
        while (true) {
            val lease = store.claim(epoch, 60_000) ?: break
            val n = photo++
            // Whatever else the emulator library holds shows nobody.
            val identity = when {
                n < PEOPLE + HIDDEN -> n
                n < PHOTOS -> PEOPLE + HIDDEN + (n - PEOPLE - HIDDEN) / GROUP
                else -> null
            }
            check(store.completeEmbeddings(lease,
                listOfNotNull(identity?.let { IndexedFaceBox(0.1f, 0.1f, 0.5f, 0.5f) }),
                listOfNotNull(identity?.let { own -> FloatArray(SFaceModel.DIMENSION) { if (it == own) 1f else 0f } }),
                SFaceModel.EMBEDDER_VERSION)) { "photo $n was not stored" }
        }
        check(photo >= PHOTOS) { "expected at least $PHOTOS published photos, found $photo" }
        check(store.materializeClusters(epoch))
        requireNotNull(host.reviewState(epoch)).clusters.unknownClusters.filter { it.members.size == 1 }
            .forEachIndexed { n, group ->
                val person = PersonKey("native-" + group.id.anchor.localHex)
                val hidden = n >= PEOPLE
                act(epoch, PeopleReviewAction.NameCluster(group.id, person,
                    if (hidden) "Hidden %02d".format(n - PEOPLE) else "Synthetic %03d".format(n)))
                if (hidden) act(epoch, PeopleReviewAction.SetPersonHidden(person, true))
            }
        // The host re-reads on its change counter: pause and resume only bump it.
        host.pause()
        host.resume()
        compose.awaitThat("$PEOPLE named people are listed", WAIT_MS) {
            compose.onAllNodes(hasTestTag("atlas-native-person-album"), useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }

    private fun act(epoch: String, action: PeopleReviewAction) =
        check(host.review(PeopleClusterReviewCommand(requireNotNull(host.reviewState(epoch)), action))) {
            "refused: $action"
        }

    private companion object {
        const val PEOPLE = 48
        const val HIDDEN = 24
        const val GROUPS = 6
        const val GROUP = 3
        const val PHOTOS = PEOPLE + HIDDEN + GROUPS * GROUP
        const val FOLDER = "ATLAS-PeopleNav-1646"
        const val WAIT_MS = 60_000L
        const val HIDDEN_LIST = "atlas-people-hidden-list"
        const val HIDDEN_ROW = "atlas-people-hidden-person"
        const val QUERY = "Synthetic 03"
        const val HIDDEN_QUERY = "Hidden 1"
        val NAME_RE = Regex("Synthetic \\d{3}")
        val HIDDEN_RE = Regex("Hidden \\d{2}")
    }
}
