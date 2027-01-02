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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceMediaSourceKey
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.groups.PersonGroupFileStore
import nl.atlas.gallery.featurepeople.groups.PersonGroupHolder
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepeople.groups.PersonGroupsEdit
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * YEARS-1 (#586), end to end in the real MainActivity on the S24+ display: a birth date typed on
 * the real keyboard, the person's Story opened from their page with the age on it, then Ignore, its
 * Undo, and the way back through Ignored people.
 *
 * Fixture: synthetic photos (one drawn head each) in MediaStore, four in each of [YEARS] of one
 * invented person and three of another. The test answers the scan itself; no face is detected and no
 * real person or photo is involved.
 */
@RunWith(AndroidJUnit4::class)
class PersonYearsLightJourneyTest : PersonYearsJourney(dark = false)

@RunWith(AndroidJUnit4::class)
class PersonYearsDarkJourneyTest : PersonYearsJourney(dark = true)

abstract class PersonYearsJourney(dark: Boolean) : PersonYearsSetup(dark, "586-person-years") {
    @Test fun aBirthDateTheStoryAndIgnoringTogether() {
        seedPeople()
        openPerson("Mila", PERSON)
        compose.waitForNode(hasTestTag("atlas-person-years"), WAIT_MS, useUnmergedTree = true)
        evidence("person-page")

        // A date that does not exist is refused, then put right on the same keyboard.
        choose("atlas-person-birth-date")
        fill("31", "2", "2003")
        note("Enter a valid date.")
        evidence("birth-date-wrong")
        compose.tap(hasTestTag("atlas-birth-date-close"))
        gone("atlas-birth-date")
        choose("atlas-person-birth-date")
        fill("20", "8", "2002")
        note("2002")
        evidence("birth-date")
        compose.tap(hasTestTag("atlas-birth-date-save"))
        gone("atlas-birth-date")
        compose.awaitThat("the saved birth date", WAIT_MS) { review().birthDates.values.singleOrNull() == LocalDate.of(2002, 8, 20) }

        // The Story, from the row on the page and back to it.
        compose.tap(hasTestTag("atlas-person-years"))
        compose.waitForNode(hasTestTag("atlas-story-years-strip"), WAIT_MS, useUnmergedTree = true)
        compose.tap(hasTestTag("atlas-story-pause"))
        compose.tap(hasTestTag("atlas-story-year-${YEARS.last()}"))
        compose.awaitThat("the last year with the age", WAIT_MS) {
            compose.exists(hasContentDescription("Mila, 2025, age 22, photo", substring = true), useUnmergedTree = true)
        }
        evidence("story")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForNode(hasTestTag("atlas-person-page"), WAIT_MS, useUnmergedTree = true)

        // Ignored and back with Undo.
        choose("atlas-person-ignore")
        compose.awaitThat("People without Mila", WAIT_MS) { listed("Daan", PERSON) && !listed("Mila", PERSON) }
        compose.waitForNode(hasText("Mila is ignored"), WAIT_MS, useUnmergedTree = true)
        evidence("ignored-undo")
        compose.tap(hasTestTag("atlas-person-undo"))
        compose.awaitThat("Mila is back", WAIT_MS) { listed("Mila", PERSON) }

        // Ignored again, and no longer from the list of ignored people.
        openPerson("Mila", PERSON)
        choose("atlas-person-ignore")
        compose.awaitThat("People without Mila", WAIT_MS) { listed("Daan", PERSON) && !listed("Mila", PERSON) }
        compose.openLeftOutPeople(ignored = true)
        compose.awaitThat("the ignored people", WAIT_MS) { listed("Mila", IGNORED) }
        evidence("ignored-people")
        openPerson("Mila", IGNORED)
        assertFalse("no Story of an ignored person", compose.exists(hasTestTag("atlas-person-years"), useUnmergedTree = true))
        choose("atlas-person-ignore")
        compose.waitForNode(hasTestTag("atlas-person-years"), WAIT_MS, useUnmergedTree = true)
        assertEquals("the birth date stayed", 1, review().birthDates.size)
        assertEquals(emptySet<PersonKey>(), review().ignored)
    }

    private fun fill(day: String, month: String, year: String) {
        compose.waitForNode(hasTestTag("atlas-birth-date"), WAIT_MS, useUnmergedTree = true)
        for ((field, words) in listOf("day" to day, "month" to month, "year" to year))
            compose.typeText(hasTestTag("atlas-birth-date-$field"), words, KeyboardAfter.Shown)
    }

    private fun note(words: String) =
        compose.awaitThat("\"$words\" under the birth date", WAIT_MS) { words in text("atlas-birth-date-note") }
}

/**
 * The photos, the two invented people and the hands of [PersonYearsJourney]. [shots] is how its frames start,
 * [years] those in which Mila was photographed, four times each.
 */
abstract class PersonYearsSetup(dark: Boolean, private val shots: String, fontScale: Float = 1f,
                                private val years: List<Int> = YEARS) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val dir = File(target.cacheDir, "person-years-586-" + UUID.randomUUID())
    private val inserted = mutableListOf<Uri>()
    private val suffix = if (fontScale > 1f) "font200" else if (dark) "dark" else "light"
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

    protected fun choose(item: String) {
        compose.awaitScreenStill(LOG)
        compose.tap(hasTestTag("atlas-header-more"))
        compose.tap(hasTestTag(item))
    }

    protected fun gone(tag: String) =
        compose.awaitThat("$tag is closed", WAIT_MS) { !compose.exists(hasTestTag(tag), useUnmergedTree = true) }

    protected fun row(name: String, tag: String) = SemanticsMatcher("$name in a row $tag") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag) == tag && words(node).any { Regex("\\b$name\\b") in it }
    }
    private fun words(node: androidx.compose.ui.semantics.SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::words)

    protected fun listed(name: String, tag: String) = compose.exists(row(name, tag), useUnmergedTree = true)

    protected fun openPerson(name: String, tag: String) {
        compose.awaitThat("$name is listed", WAIT_MS) { listed(name, tag) }
        if (tag == PERSON) compose.onNodeWithTag("atlas-people-home").performScrollToNode(row(name, tag))
        compose.awaitScreenStill(LOG)
        compose.tap(row(name, tag))
        compose.waitForNode(hasTestTag("atlas-person-page"), WAIT_MS, useUnmergedTree = true)
        compose.awaitScreenStill(LOG)
    }

    protected fun text(tag: String): String =
        words(compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()).joinToString(" ")

    protected fun evidence(name: String) {
        compose.awaitScreenStill(LOG)
        saveUiEvidence("$shots-$name-$suffix.png")
    }

    protected fun review() = requireNotNull(host.reviewState(requireNotNull(store.activeEpoch())))

    /** #2344: the background scan as WorkManager runs it, until it had its look at [photos] photos of [name]. */
    protected fun lookAtEyes(name: String, photos: Int) = compose.awaitThat("a look at the eyes in $photos photos", WAIT_MS) {
        runBlocking { runPeopleScanBatch(target, thermalAllowed = { true }) { false } }
        val person = review().names.entries.single { it.value == name }.key
        store.servedPersonYears(requireNotNull(store.activeEpoch()), person)?.faces.orEmpty().count { it.eyesSettled } == photos
    }

    /** #2343: ignored on another way than the page that is open, or no longer. */
    protected fun ignore(name: String, on: Boolean) {
        val person = review().names.entries.single { it.value == name }.key
        host.setPersonIgnored(person, on)?.let { error("$name was not ignored: ${it.code} ${it.detail}") }
    }

    /** #2519: a role and associations given to somebody before the page under test opens. */
    protected fun give(name: String, groups: PersonGroups) {
        val person = review().names.entries.single { it.value == name }.key
        val outcome = host.setPersonGroups(person, PersonGroups(), groups)
        check(outcome is PersonGroupsEdit.Saved) { "$name has no groups: $outcome" }
    }

    // ---- Fixture --------------------------------------------------------------

    private fun insertPhotos() {
        val days = years.flatMap { year -> (1..4).map { LocalDateTime.of(year, 3, it, 12, 0) } } +
            (1..OTHERS).map { LocalDateTime.of(2021, 5, it, 12, 0) }
        days.forEachIndexed { i, day ->
            val at = day.atZone(ZoneId.systemDefault())
            val taken = at.toInstant().toEpochMilli()
            val uri = requireNotNull(target.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "ATLAS_YEARS586_$i.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$FOLDER/")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })) { "Could not create synthetic photo $i" }
            inserted += uri
            val file = File(dir.apply { mkdirs() }, "photo.jpg")
            val bitmap = head(i)
            try { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) } }
            finally { bitmap.recycle() }
            // In the photo itself, with its time zone: MediaStore reads the file when it is published and
            // replaces a date that was only given to it.
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, at.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")))
                setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, at.format(DateTimeFormatter.ofPattern("xxx")))
                saveAttributes()
            }
            requireNotNull(target.contentResolver.openOutputStream(uri)).use { it.write(file.readBytes()) }
            target.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null)
            val stored = target.contentResolver.query(uri, arrayOf(MediaStore.Images.Media.DATE_TAKEN), null, null, null)!!
                .use { check(it.moveToFirst()); if (it.isNull(0)) null else it.getLong(0) }
            check(stored == taken) { "photo $i of $day: MediaStore says taken at $stored, not at $taken" }
        }
    }

    /** Photo [i]: a drawn head, each time elsewhere and in another size. */
    protected open fun head(i: Int): Bitmap = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888).also { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(i * 37f % 360f, 0.35f, 0.75f)))
        val face = box(i)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF1C9A5.toInt() }
        canvas.drawOval(face.left * 480, face.top * 640, face.right * 480, face.bottom * 640, paint)
        paint.color = 0xFF20222A.toInt()
        val eye = (face.right - face.left) * 24
        for (side in listOf(0.32f, 0.68f)) canvas.drawCircle((face.left + (face.right - face.left) * side) * 480,
            (face.top + (face.bottom - face.top) * 0.42f) * 640, eye, paint)
    }

    protected open fun box(i: Int): IndexedFaceBox {
        val left = 0.15f + i % 3 * 0.12f
        val top = 0.12f + i % 4 * 0.08f
        val size = 0.28f + i % 5 * 0.03f
        return IndexedFaceBox(left, top, left + size, top + size)
    }

    /** What looks at the photos in the background; the test itself answers the scan. */
    protected open fun locator(): OnDeviceFaceLocator = OnDeviceFaceLocator { emptyList() }

    /** Photo [i] as that reads it. */
    protected open fun read(i: Int): Bitmap = throw AssertionError("nothing is scanned")

    /** Which photo of this test a key of the catalogue is. */
    private fun numbers(): Map<String, Int> = inserted.withIndex().flatMap { (i, uri) ->
        FaceMediaSourceKey.canonicalKeysForMediaStoreRow(MediaStore.VOLUME_EXTERNAL_PRIMARY,
            requireNotNull(uri.lastPathSegment).toLong()).map { it to i }
    }.toMap()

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
            inferenceFactory = { locator() },
            readerFor = { FaceFrameReader { lease, _ -> AndroidBitmapFaceFrame(read(requireNotNull(numbers()[lease.media.canonicalMediaKey]))) } },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            },
            optInMemory = optIn,
            faceCropDecoder = MediaStoreFaceCropDecoder(target.contentResolver),
            personGroups = PersonGroupHolder(PersonGroupFileStore(File(dir, "person-groups-v1.txt")))
        )
        PeopleDiscoveryHost.replaceAppForTest(host)
    }

    /**
     * Publish through the app's own "Group faces into people", then answer the scan with the two people.
     * [stranger] of them stays without a name.
     */
    protected fun seedPeople(stranger: String? = null) {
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
        val places = numbers()
        var seen = 0
        while (true) {
            val lease = store.claim(epoch, 60_000) ?: break
            // Whatever else the emulator library holds shows nobody.
            val i = places[lease.media.key]
            if (i != null) seen++
            val identity = i?.let { if (it < years.size * 4) 0 else 1 }
            check(store.completeEmbeddings(lease, listOfNotNull(i?.let(::box)),
                listOfNotNull(identity?.let { own -> FloatArray(SFaceModel.DIMENSION) { if (it == own) 1f else 0f } }),
                SFaceModel.EMBEDDER_VERSION)) { "${lease.media.key} was not stored" }
        }
        check(seen == inserted.size) { "expected ${inserted.size} published photos, found $seen" }
        check(store.materializeClusters(epoch))
        for (group in review().clusters.unknownClusters) {
            val name = if (group.members.size == OTHERS) "Daan" else "Mila"
            if (name == stranger) continue
            check(host.review(PeopleClusterReviewCommand(review(), PeopleReviewAction.NameCluster(group.id,
                PersonKey("native-" + group.id.anchor.localHex), name)))) { "$name was not named" }
        }
        // The host re-reads on its change counter: pause and resume only bump it.
        host.pause()
        host.resume()
        compose.awaitThat("Mila and Daan are listed", WAIT_MS) { listed("Mila", PERSON) }
    }

    protected companion object {
        val YEARS = listOf(2017, 2019, 2021, 2023, 2025)
        const val OTHERS = 3
        const val FOLDER = "ATLAS-Years-586"
        const val LOG = "person-years-586"
        const val WAIT_MS = 60_000L
        const val PERSON = "atlas-native-person-album"
        const val IGNORED = "atlas-people-ignored-person"
    }
}
