package nl.atlas.gallery

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceMediaSourceKey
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
 * TABLE-1 (#2413), end to end in the real MainActivity on the S24+ display: a gathering that comes back is
 * opened from Stories, scrolled down the years and across the people, a photo is opened and closed again, and
 * a photo that is deleted meanwhile leaves its place empty.
 *
 * Fixture: synthetic photos (one drawn head each) in MediaStore, of invented people around 25 December. The
 * test answers the scan itself; no face is detected and no real person or photo is involved. The JVM test
 * TableYearsInTheAppJvmTest has the same page with the generated portraits of the design frames.
 */
@RunWith(AndroidJUnit4::class)
class TableYearsLightEvidenceTest : TableYearsEvidence("light") {
    @Test fun eightYearsWithFivePeople() {
        open()
        evidence("eight")
        scrollAcross()
        compose.awaitThat("the last person", WAIT_MS) { shown(2021, ROSA) }
        evidence("scrolled")
        val before = place(2021, ROSA)
        compose.tap(cell(2021, ROSA))
        compose.waitForNode(hasTestTag("atlas-viewer"), WAIT_MS, useUnmergedTree = true)
        evidence("photo")
        back()
        compose.awaitThat("the page again", WAIT_MS) {
            !compose.exists(hasTestTag("atlas-viewer"), useUnmergedTree = true) && shown(2021, ROSA)
        }
        compose.awaitScreenStill(LOG)
        assertEquals("the same year and the same person", before, place(2021, ROSA))
        evidence("back")
        // Deleted while the page is open: the place is empty and nobody moves.
        delete(2021, ROSA)
        compose.awaitThat("an empty place", WAIT_MS) { !shown(2021, ROSA) && shown(2022, ROSA) }
        evidence("empty")
        back()
        compose.waitForNode(hasTestTag(CARD), WAIT_MS, useUnmergedTree = true)
    }
}

@RunWith(AndroidJUnit4::class)
class TableYearsDarkEvidenceTest : TableYearsEvidence("dark", dark = true) {
    @Test fun eightYearsInDark() { open(); evidence("eight") }
}

@RunWith(AndroidJUnit4::class)
class TableYearsLargeTextEvidenceTest : TableYearsEvidence("font200", fontScale = 2f) {
    @Test fun eightYearsWithLargeText() { open(); evidence("eight") }
}

@RunWith(AndroidJUnit4::class)
class TableYearsThreeEvidenceTest : TableYearsEvidence("three", family = listOf(2016, 2017, 2018).associateWith { listOf(0, 1, 2) }) {
    @Test fun threeYears() {
        open()
        for (year in 2016..2018) for (person in 0..2) assertTrue("$year, $person", shown(year, person))
        evidence("light")
    }
}

abstract class TableYearsEvidence(private val look: String, dark: Boolean = false, fontScale: Float = 1f,
                                  private val family: Map<Int, List<Int>> = FAMILY) {
    private class Shot(val person: Int, val year: Int, val at: LocalDateTime)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val dir = File(target.cacheDir, "table-years-2413-" + UUID.randomUUID())
    private val present = family.values.flatten().distinct().sorted()
    /** The gatherings, and a few photos of everybody in May, so that no two people have the same number of faces. */
    private val shots = family.flatMap { (year, there) -> there.map { Shot(it, year, LocalDateTime.of(year, 12, 25, 18, it * 5)) } } +
        present.flatMap { person -> (1..extra(person)).map { Shot(person, 0, LocalDateTime.of(2021, 5, 1 + person * 5 + it / 2, 12, it)) } }
    private val inserted = mutableListOf<Uri>()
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
                    if (::store.isInitialized) runCatching { store.close() }
                    dir.deleteRecursively()
                    inserted.forEach { runCatching { target.contentResolver.delete(it, null, null) } }
                }
            }
        }
    }
    protected val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(setup).around(compose)

    // ---- Steps ----------------------------------------------------------------

    /** Names everybody, and opens the gathering from Stories. */
    protected fun open() {
        seedPeople()
        back()
        val stories = hasTestTag("atlas-stories-grid")
        val card = hasTestTag(CARD)
        val row = hasTestTag("atlas-stories-row-people")
        compose.openCollectionsCategory("stories", stories, WAIT_MS)
        compose.awaitThat("the gathering among the stories", WAIT_MS) {
            compose.exists(card) || runCatching { compose.onNode(stories).performScrollToNode(card) }.isSuccess ||
                // A page that has moved keeps its places (#792): what is found later stands at the end of its row.
                runCatching {
                    compose.onNode(stories).performScrollToNode(row)
                    compose.onNode(hasScrollToNodeAction() and hasAnyAncestor(row)).performScrollToNode(card)
                }.isSuccess
        }
        compose.awaitScreenStill(LOG)
        compose.liftAboveNavPill(card, "atlas-stories-grid")
        evidence("stories")
        compose.tap(card)
        compose.waitForNode(hasTestTag("atlas-table-names"), WAIT_MS, useUnmergedTree = true)
        compose.awaitThat("the first year", WAIT_MS) { shown(2016, 0) }
    }

    protected fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    protected fun scrollAcross() {
        compose.onNodeWithTag("atlas-table-names").performSemanticsAction(SemanticsActions.ScrollBy) { it(5_000f, 0f) }
        compose.awaitScreenStill(LOG)
    }

    protected fun cell(year: Int, person: Int) = SemanticsMatcher("${NAMES[person]} in $year") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-table-$year-") &&
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.single() == "${NAMES[person]}, $year"
    }

    protected fun shown(year: Int, person: Int) = compose.exists(cell(year, person), useUnmergedTree = true)
    protected fun place(year: Int, person: Int) =
        compose.onNode(cell(year, person), useUnmergedTree = true).fetchSemanticsNode().positionInRoot

    protected fun delete(year: Int, person: Int) {
        val uri = inserted[shots.indexOfFirst { it.year == year && it.person == person }]
        check(target.contentResolver.delete(uri, null, null) == 1) { "$uri was not deleted" }
    }

    protected fun evidence(name: String) {
        compose.awaitScreenStill(LOG)
        saveUiEvidence("table-years-$look-$name.png")
    }

    private fun review() = requireNotNull(host.reviewState(requireNotNull(store.activeEpoch())))

    // ---- Fixture --------------------------------------------------------------

    private fun insertPhotos() = shots.forEachIndexed { i, shot ->
        val at = shot.at.atZone(ZoneId.systemDefault())
        val taken = at.toInstant().toEpochMilli()
        val uri = requireNotNull(target.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "ATLAS_TABLE2413_$i.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$FOLDER/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })) { "Could not create synthetic photo $i" }
        inserted += uri
        val file = File(dir.apply { mkdirs() }, "photo.jpg")
        val bitmap = head(i, shot.person)
        try { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) } }
        finally { bitmap.recycle() }
        // In the photo itself, with its time zone: MediaStore reads the file when it is published.
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, at.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")))
            setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, at.format(DateTimeFormatter.ofPattern("xxx")))
            saveAttributes()
        }
        requireNotNull(target.contentResolver.openOutputStream(uri)).use { it.write(file.readBytes()) }
        target.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        val stored = target.contentResolver.query(uri, arrayOf(MediaStore.Images.Media.DATE_TAKEN), null, null, null)!!
            .use { check(it.moveToFirst()); if (it.isNull(0)) null else it.getLong(0) }
        check(stored == taken) { "photo $i of ${shot.at}: MediaStore says taken at $stored, not at $taken" }
    }

    /** Photo [i]: a drawn head, each time elsewhere and in another size; everybody has their own colours. */
    private fun head(i: Int, person: Int): Bitmap = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888).also { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(person * 68f, 0.35f, 0.55f + i % 4 * 0.1f)))
        val face = box(i)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF1C9A5.toInt() }
        canvas.drawOval(face.left * 480, face.top * 640, face.right * 480, face.bottom * 640, paint)
        paint.color = 0xFF20222A.toInt()
        val eye = (face.right - face.left) * 24
        for (side in listOf(0.32f, 0.68f)) canvas.drawCircle((face.left + (face.right - face.left) * side) * 480,
            (face.top + (face.bottom - face.top) * 0.42f) * 640, eye, paint)
    }

    private fun box(i: Int): IndexedFaceBox {
        val left = 0.15f + i % 3 * 0.12f
        val top = 0.12f + i % 4 * 0.08f
        val size = 0.28f + i % 5 * 0.03f
        return IndexedFaceBox(left, top, left + size, top + size)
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
        store = FaceIndexStore(context)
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

    /** Publish through the app's own "Group faces into people", then answer the scan with the invented people. */
    private fun seedPeople() {
        compose.openPeopleSection(WAIT_MS)
        compose.waitForNode(hasTestTag("atlas-people-home"), WAIT_MS, useUnmergedTree = true)
        compose.tap(hasText("Group faces into people"), timeoutMs = WAIT_MS) {
            PeopleScanWorkRuntime.acquire(target)?.use { true } == true ||
                compose.exists(hasTestTag("atlas-people-progress-line"), useUnmergedTree = true)
        }
        compose.awaitThat("a published catalogue", WAIT_MS) {
            PeopleScanWorkRuntime.acquire(target)?.use { true } == true
        }
        val epoch = requireNotNull(store.activeEpoch())
        val places = inserted.withIndex().flatMap { (i, uri) ->
            FaceMediaSourceKey.canonicalKeysForMediaStoreRow(MediaStore.VOLUME_EXTERNAL_PRIMARY,
                requireNotNull(uri.lastPathSegment).toLong()).map { it to i }
        }.toMap()
        var seen = 0
        while (true) {
            val lease = store.claim(epoch, 60_000) ?: break
            // Whatever else the emulator library holds shows nobody.
            val i = places[lease.media.key]
            if (i != null) seen++
            check(store.completeEmbeddings(lease, listOfNotNull(i?.let(::box)),
                listOfNotNull(i?.let { FloatArray(SFaceModel.DIMENSION) { axis -> if (axis == shots[it].person) 1f else 0f } }),
                SFaceModel.EMBEDDER_VERSION)) { "${lease.media.key} was not stored" }
        }
        check(seen == inserted.size) { "expected ${inserted.size} published photos, found $seen" }
        check(store.materializeClusters(epoch))
        val byCount = present.associateBy { person -> shots.count { it.person == person } }
        check(byCount.size == present.size) { "two people have the same number of faces" }
        for (group in review().clusters.unknownClusters) {
            val name = NAMES[byCount.getValue(group.members.size)]
            check(host.review(PeopleClusterReviewCommand(review(), PeopleReviewAction.NameCluster(group.id,
                PersonKey("native-" + group.id.anchor.localHex), name)))) { "$name was not named" }
        }
        // The host re-reads on its change counter: pause and resume only bump it.
        host.pause()
        host.resume()
        compose.awaitThat("Ada is listed", WAIT_MS) {
            compose.exists(SemanticsMatcher("Ada in People") { "Ada" in words(it).joinToString(" ") &&
                it.config.getOrNull(SemanticsProperties.TestTag) == "atlas-native-person-album" }, useUnmergedTree = true)
        }
        compose.awaitScreenStill(LOG)
    }

    private fun words(node: androidx.compose.ui.semantics.SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::words)

    protected companion object {
        const val CARD = "atlas-story-table_years"
        const val ROSA = 4
        const val WAIT_MS = 60_000L
        const val LOG = "table-years-2413"
        const val FOLDER = "ATLAS-Table-2413"
        val NAMES = listOf("Ada", "Ben", "Mei", "Piet", "Rosa")
        fun extra(person: Int) = listOf(7, 6, 4, 3, 2)[person]
        /** Ben is not there in 2018; Rosa from 2019 on. */
        val FAMILY = listOf(2016, 2017, 2018, 2019, 2021, 2022, 2024, 2025).associateWith { year ->
            listOfNotNull(0, 1.takeIf { year != 2018 }, 2, 3, 4.takeIf { year >= 2019 })
        }
    }
}
