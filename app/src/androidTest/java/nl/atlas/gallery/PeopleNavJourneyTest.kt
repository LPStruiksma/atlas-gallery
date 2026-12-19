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
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import nl.atlas.gallery.featurepersistence.FaceEmbeddingVectorCodec
import nl.atlas.gallery.featurepersistence.FaceIndexStore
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
 * the People list keeps its search query and its scroll place (the first visible
 * tile and its pixel offset) when a person page opens above it and Back returns,
 * and across an Activity recreation.
 *
 * Fixture: [PEOPLE] synthetic photos (flat colour PNGs) in MediaStore, published
 * by the app's own "Discover faces" through a real [PeopleDiscoveryHost] over an
 * app-private [FaceIndexStore]; one invented named person per photo is then
 * written to that store the way [Perf11CPersonRouteBenchmarkTest] writes it.
 * No face is detected and no real person or photo is involved.
 * Not covered here: the Hidden list and the unnamed-group page (the latter is
 * [PeoplePrototypeJourneyTest]); the same hoisting applies to both.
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
        compose.awaitScreenStill("people-nav-1646")
        saveUiEvidence("1646-people-nav-search-back-$suffix.png")
    }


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
        for (i in 0 until PEOPLE) {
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

    /** Publish through the app's own "Discover faces", then give each fixture photo its own named person. */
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
        val db = store.writableDatabase
        val rows = ArrayList<Pair<String, String>>()
        db.rawQuery("SELECT media_key,revision FROM catalog", null).use { c ->
            while (c.moveToNext()) rows += c.getString(0) to c.getString(1)
        }
        // The catalogue keys are opaque hashes, so every published photo gets its own person:
        // the 48 fixtures plus whatever else the emulator library holds (a handful at most).
        check(rows.size in PEOPLE until 100) {
            "expected between $PEOPLE and 99 published rows, found ${rows.size}; " +
                "sample keys ${rows.take(3).map { it.first }}"
        }
        val mine = rows.sortedBy { it.first }
        db.beginTransaction()
        try {
            mine.forEachIndexed { n, (key, revision) ->
                val uid = "%032x".format(n + 1)
                val person = "person-%03d".format(n)
                db.execSQL("INSERT INTO people_names(person_key,name) VALUES(?,?)",
                    arrayOf(person, "Synthetic %03d".format(n)))
                db.execSQL("UPDATE catalog SET state='processed' WHERE media_key=?", arrayOf(key))
                db.execSQL("INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b) VALUES(?,0,?,0.1,0.1,0.5,0.5)",
                    arrayOf<Any>(key, uid))
                db.execSQL("INSERT INTO embeddings(face_uid,source_revision,model_version,vector) VALUES(?,?,?,?)",
                    arrayOf<Any>(uid, revision, SFaceModel.EMBEDDER_VERSION,
                        FaceEmbeddingVectorCodec.encode(FloatArray(SFaceModel.DIMENSION).also {
                            it[n % SFaceModel.DIMENSION] = 1f })))
                db.execSQL("INSERT INTO people_confirmed(face_uid,person_key) VALUES(?,?)",
                    arrayOf<Any>(uid, person))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        db.execSQL("UPDATE cluster_generation SET dirty=0,pending=0 WHERE singleton=1")
        // The host re-reads on its change counter: pause and resume only bump it.
        host.pause()
        host.resume()
        compose.awaitThat("$PEOPLE named people are listed", WAIT_MS) {
            compose.onAllNodes(hasTestTag("atlas-native-person-album"), useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }

    private companion object {
        const val PEOPLE = 48
        const val FOLDER = "ATLAS-PeopleNav-1646"
        const val WAIT_MS = 60_000L
        const val QUERY = "Synthetic 03"
        val NAME_RE = Regex("Synthetic \\d{3}")
    }
}
