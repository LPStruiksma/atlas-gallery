package nl.atlas.gallery

import android.content.ContentUris
import android.content.ContentValues
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.ViewModelProvider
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
import nl.atlas.gallery.featuregrid.TimelineAnchorPublication
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featuretrash.TrashLoad
import nl.atlas.gallery.featuretrash.TrashRepository
import nl.atlas.gallery.featuretrash.TrashRowState
import nl.atlas.gallery.testkit.ConfigurationRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.visibilityProblem
import org.json.JSONObject
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * What the acceptance journeys share (docs/acceptance/daily-journey.md): the invented
 * library, the step runner with its JSONL report, and the ways to put a photo in the
 * library, find it on screen and get back to Pictures. The steps themselves are in
 * AcceptanceDailyJourneyTest (daily and M1), AcceptanceM2JourneyTest,
 * AcceptanceM3JourneyTest and AcceptanceM4JourneyTest.
 *
 * With [traces] a failed step reports its whole stack trace, not only the error's own text.
 */
abstract class AcceptanceJourney(private val traces: Boolean = false) {
    protected val zone: ZoneId = ZoneId.systemDefault()

    // 160 invented photos, one per day. The first four are dated on today's
    // month/day in earlier years so the On this day story qualifies. Every third
    // photo lives in the "Beach" folder (the place search finds), the rest in "City".
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(LIBRARY) { 120 to 90 },
        folderOf = { step -> if (step % 3 == 0) BEACH else CITY },
        // The story photos carry their date in a camera-style name too: the emulator's
        // media scanner can drop DATE_TAKEN on a PNG without EXIF (as StoriesJourneyTest).
        nameOf = { step, taken ->
            if (step <= 4) "IMG_${onThisDay(step).format(DateTimeFormatter.BASIC_ISO_DATE)}_10000$step.png"
            else datedPngName(taken, "JOURNEYPIC_$step")
        },
        takenOf = { step, now ->
            if (step <= 4) onThisDay(step).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
            else now - step * 86_400_000L
        })
    protected val compose = createAndroidComposeRule<MainActivity>()

    private val device = ConfigurationRule()

    /** The S24+ screen, the library, then [inner], and the app last. */
    protected fun journeyRules(vararg inner: TestRule): RuleChain {
        val message = object : ExternalResource() {
            override fun before() = device.fullScreenMessageSeen()
        }
        val outer = RuleChain.outerRule(S24DisplayRule()).around(device).around(message).around(fixtures)
        return inner.fold(outer) { chain, rule -> chain.around(rule) }.around(compose)
    }

    /** Multiples of four years keep a Feb 29 run on a real leap day. */
    private fun onThisDay(step: Int): LocalDate = LocalDate.now(zone).minusYears(4L * step)

    protected val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    protected val resolver get() = instrumentation.targetContext.contentResolver
    protected val trash get() = TrashRepository(instrumentation.targetContext)
    protected val created = mutableListOf<Uri>()

    // ---- the step runner and the report ----

    private class Outcome(val step: Int, val name: String, val pass: Boolean, val reason: String)

    private val outcomes = mutableListOf<Outcome>()

    protected fun step(number: Int, name: String, body: () -> Unit) {
        val outcome = try {
            body()
            Outcome(number, name, true, "")
        } catch (e: Throwable) {
            // The full raw error: nothing is shortened or swapped for a label.
            Outcome(number, name, false,
                if (traces) e.stackTraceToString() else "${e.javaClass.name}: ${e.message}")
        }
        Log.i(TAG, "step ${outcome.step} ${if (outcome.pass) "PASS" else "FAIL"} ${outcome.name} ${outcome.reason}")
        outcomes += outcome
    }

    protected fun report(file: String, summary: String, logTag: String) {
        val passed = outcomes.count { it.pass }
        val lines = outcomes.map {
            JSONObject().put("step", it.step).put("name", it.name).put("pass", it.pass)
                .put("reason", it.reason).toString()
        } + "$summary $passed/${outcomes.size}"
        // The shard prints ATLAS_DIAG, but only pulls the daily JSONL by name.
        // Android cuts a log line after 4,068 bytes, and a trace is longer than that.
        lines.flatMap { if (traces) it.chunked(1_200) else listOf(it) }.forEach { Log.i(logTag, it) }
        writeUiEvidenceFile(file, (lines.joinToString("\n") + "\n").toByteArray())
    }

    /** The report of milestone [name] ("m1"), in the log lines that the shard prints. */
    protected fun reportMilestone(name: String) {
        runCatching { report("acceptance-$name-journey.jsonl", "journey: atlas-$name passed", "ATLAS_DIAG") }
            .onFailure { Log.e("ATLAS_DIAG", "Writing acceptance-$name-journey.jsonl", it) }
    }

    protected fun removeCreated() = created.forEach { uri ->
        runCatching { resolver.delete(uri, null, null) }
            .onFailure { Log.w(TAG, "Cleanup $uri", it) }
    }

    // ---- invented people ----

    // PersonPageSelectionJourneyTest's isolated store with synthetic detections, no model or photo reads.
    private lateinit var people: PeopleDiscoveryHost
    private val scanned = java.util.Collections.synchronizedSet(mutableSetOf<Long>())
    private var named = false

    /** Who is on a photo: its id and the number of the one invented person on it. */
    private val faces = java.util.concurrent.ConcurrentHashMap<Long, Int>()

    /** The photos with an invented face on them. */
    protected val personIds: Set<Long> get() = faces.keys.toSet()

    /** People for the test method [journey], on a store of its own. */
    protected fun syntheticPeople(journey: String) = TestRule { base, description ->
        if (description.methodName != journey) base else object : Statement() {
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
                            FaceEmbeddingPipeline(YuNetModel.DETECTOR_VERSION, SFaceModel.EMBEDDER_VERSION) { frame ->
                                val person = frame.widthPixels - FRAME_WIDTH
                                listOf(FaceEmbeddedDetection(FacePixelBounds(20, 20, 64, 64),
                                    FloatArray(SFaceModel.DIMENSION) { if (it == 3 + person) 1f else 0f }))
                            }
                        },
                        readerFor = { directory ->
                            FaceFrameReader { lease, _ ->
                                val id = ContentUris.parseId(Uri.parse(directory.authorizedUri(lease.media)))
                                val person = faces[id] ?: throw FaceSourceSkipped("NOT_A_FIXTURE")
                                scanned += id
                                // The width says who it is; nothing looks at the pixels.
                                AndroidBitmapFaceFrame(
                                    Bitmap.createBitmap(FRAME_WIDTH + person, 90, Bitmap.Config.ARGB_8888))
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

    /** Runs People's scan until nothing waits, also for photos that came in after an earlier scan. */
    protected fun scanPeople(extra: Set<Long> = emptySet()): String {
        val target = instrumentation.targetContext
        fun epoch() = PeopleScanWorkRuntime.acquire(target)?.use { it.epoch }
        compose.awaitThat("synthetic People scan", 60_000L) {
            val current = epoch() ?: return@awaitThat false
            val result = runBlocking { runPeopleScanBatch(target) { false } }
            result?.stop == FaceBatchStop.NO_PENDING && epoch() == current && scanned.containsAll(extra)
        }
        return checkNotNull(epoch())
    }

    /** Six library photos and [extra] become one named person, once; then that person's page opens. */
    protected fun openSyntheticPerson(extra: Set<Long> = emptySet()) {
        if (!named) {
            val six = ids("%ATLAS-Journey-%").take(6).toSet()
            check(six.size == 6) { "Expected six synthetic person photos, got $six" }
            (six + extra).forEach { faces[it] = 0 }
        }
        compose.openPeopleSection()
        compose.waitForNode(hasTestTag("atlas-people-home"))
        if (!named) {
            discoverFaces()
            val scope = scanPeople(extra)
            val group = checkNotNull(people.reviewState(scope)).clusters.unknownClusters.single()
            val anchor = group.id.anchor.localHex
            check(people.nameUnknownCluster(PhotoPerson.Unnamed(scope, anchor, anchor), "ATLAS-M1")) {
                "Could not name the synthetic group in $scope"
            }
            named = true
        }
        val person = hasTestTag("atlas-native-person-album") and hasContentDescription("ATLAS-M1", substring = true)
        compose.waitForNode(person)
        compose.tap(person)
    }

    private fun discoverFaces() {
        if (compose.exists(hasText("Group faces into people"))) compose.tap(hasText("Group faces into people"))
        else {
            compose.waitForNode(hasTestTag("atlas-people-start"))
            compose.tap(hasTestTag("atlas-people-start"))
        }
    }

    /**
     * Several named people: each name with the photos that this person alone is on. No two may have the
     * same number of photos, because that number tells People's unnamed groups apart.
     */
    protected fun nameSyntheticPeople(photosOf: Map<String, Set<Long>>) {
        val nameOf = photosOf.entries.associate { (name, photos) -> photos.size to name }
        check(nameOf.size == photosOf.size) { "Two people have the same number of photos: ${photosOf.mapValues { it.value.size }}" }
        photosOf.values.forEachIndexed { person, photos -> photos.forEach { faces[it] = person } }
        compose.openPeopleSection()
        compose.waitForNode(hasTestTag("atlas-people-home"))
        discoverFaces()
        val scope = scanPeople(personIds)
        fun unnamed() = checkNotNull(people.reviewState(scope)).clusters.unknownClusters
        val sizes = unnamed().map { it.members.size }
        check(sizes.toSet() == nameOf.keys && sizes.size == nameOf.size) { "Expected groups of ${nameOf.keys}, got $sizes" }
        unnamed().map { it.id.anchor.localHex to nameOf.getValue(it.members.size) }.forEach { (anchor, name) ->
            check(people.nameUnknownCluster(PhotoPerson.Unnamed(scope, anchor, anchor), name)) {
                "Could not name $name in $scope"
            }
        }
    }

    // ---- getting around ----

    /**
     * Return from the previous step, whatever it left open: [layers] are closed with Back, the top one
     * first, including an unsupported action's still-open menu.
     */
    protected fun pictures(layers: List<String> = listOf("atlas-photos-select", "atlas-folder-select", "atlas-share-location-sheet",
        "atlas-viewer", "atlas-trash-preview", "atlas-trash", "atlas-selection-bottom-bar")) {
        for (tag in layers) {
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

    protected fun openAlbum(folder: String) {
        compose.openAlbumsSection()
        val card = hasTestTag("atlas-album-card") and hasText(folder, substring = true)
        compose.onNodeWithTag("atlas-album-grid").performScrollToNode(card)
        // A card can sit under the floating nav pill (FolderTrashJourneyTest), so use its own action.
        compose.onNode(card).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForNode(hasTestTag("atlas-header-title") and hasText(folder))
    }

    protected fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    // ---- the photos on screen ----

    protected val gridMatcher = hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-ratio-gallery") or
        hasTestTag("atlas-feature-grid")

    protected val grid get() = compose.onAllNodes(gridMatcher).onFirst()

    protected val counter = hasTestTag("atlas-photo-counter")

    protected fun tileMatcher(id: Long) = SemanticsMatcher("tile $id") { node ->
        tileId(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) == id
    }

    protected fun tileId(tag: String): Long? = when {
        tag.startsWith("atlas-timeline-media-") -> tag.removePrefix("atlas-timeline-media-").toLongOrNull()
        tag.startsWith("atlas-grid-media-") -> tag.removePrefix("atlas-grid-media-").substringBefore('-').toLongOrNull()
        else -> null
    }

    /** Tile ids in reading order. A row that the grid only prepares reports the grid's corner and is left out (#2648). */
    protected fun tiles(shown: (SemanticsNode) -> Boolean = { true }): List<Long> =
        compose.onAllNodes(SemanticsMatcher("a media tile") {
            tileId(it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) != null
        }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .filter { it.layoutInfo.isPlaced && shown(it) }
            .sortedWith(compareBy({ it.boundsInRoot.top.toInt() / 8 }, { it.boundsInRoot.left }))
            .mapNotNull { tileId(it.config[SemanticsProperties.TestTag]) }.distinct()

    protected fun scrollValue() = grid.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    protected fun scrollDown() {
        grid.performScrollToIndex(30)
        compose.awaitThat("Pictures beyond the first row") { scrollValue() > 0f && tiles().size >= 3 }
        compose.awaitWindowSettled()
    }

    /** Scrolls on, a screen at a time, until tile [id] is gone or the library ends. */
    protected fun scrollUntilGone(id: Long) {
        val bounds = grid.fetchSemanticsNode().boundsInRoot
        fun shown() = id in tiles { !it.boundsInRoot.isEmpty }
        while (shown()) {
            val before = scrollValue()
            grid.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, bounds.height * .8f) }
            compose.awaitWindowSettled()
            if (scrollValue() == before) return
        }
    }

    /** What Pictures shows now: grids, order, columns and the first 35 cells with a photo's id and taken time. */
    protected fun gridReport(): List<String> {
        val nodes = compose.onAllNodes(gridMatcher).fetchSemanticsNodes(atLeastOneRootRequired = false)
        val records = library().associateBy { it.isVideo to it.id }
        val cells = compose.onAllNodes(SemanticsMatcher("a media tile") {
            tileId(it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) != null
        }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .filter { it.layoutInfo.isPlaced && !it.boundsInRoot.isEmpty }
            .sortedWith(compareBy({ it.boundsInRoot.top.toInt() / 8 }, { it.boundsInRoot.left }))
        // Empty preferences mean the order that Atlas starts with: date taken, newest first.
        val sortPrefs = instrumentation.targetContext.getSharedPreferences(MEDIA_SORT_PREFS, android.content.Context.MODE_PRIVATE)
        val columns = cells.map { it.boundsInRoot.left.toInt() }.distinct().sorted()
        // Empty cells of a day's last row show as a jump in the column number.
        val rows = cells.groupBy { it.boundsInRoot.top.toInt() }.toSortedMap().values.take(35)
        return listOf("grids=${nodes.map { it.config.getOrNull(SemanticsProperties.TestTag) to it.boundsInRoot }} " +
            "columns=${columns.size} lefts=$columns sort=${sortPrefs.all}") + rows.mapIndexed { row, tiles ->
            "row $row: " + tiles.joinToString { tile ->
                val id = checkNotNull(tileId(tile.config[SemanticsProperties.TestTag]))
                // An image and a video can have the same number, so name each that has it.
                val of = listOfNotNull(records[false to id], records[true to id])
                "c${columns.indexOf(tile.boundsInRoot.left.toInt())}=$id" + of.map {
                    "${if (it.isVideo) "video" else "photo"} ${java.time.Instant.ofEpochMilli(it.takenAtMillis)}" }
            }
        }
    }

    protected fun showPhoto(uri: Uri): SemanticsMatcher {
        awaitPublished(uri, inPictures = true)
        val tile = tileMatcher(ContentUris.parseId(uri))
        grid.performScrollToNode(tile)
        compose.waitForNode(tile)
        return tile
    }

    // ---- the library ----

    private val gallery get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    /** Every photo and video that Atlas knows now. */
    protected fun library(): List<MediaRecord> = gallery.publishedInventory.value.items

    // PicturesStopListener starts these journeys on the timeline. PicturesKeeper can still
    // be showing the previous publication, and scrolling can delay its replacement.
    private fun gridShows(epoch: Long) = compose.exists(hasTestTag("atlas-timeline-grid") and
        SemanticsMatcher.expectValue(TimelineAnchorPublication, epoch))

    protected fun awaitPublished(uri: Uri, inPictures: Boolean = false) {
        val video = "/video/" in uri.toString()
        val id = ContentUris.parseId(uri)
        val where = if (inPictures) "Pictures grid" else "Atlas inventory"
        compose.awaitThat("$where includes $uri", 30_000L) {
            val published = gallery.publishedInventory.value
            published.items.any { it.id == id && it.isVideo == video } &&
                (!inPictures || gridShows(published.epoch))
        }
    }

    /** A library that is still publishing can move or replace the tile under a finger. */
    protected fun awaitLibraryStill(inPictures: Boolean = false) {
        var epoch = gallery.publishedInventory.value.epoch
        var since = SystemClock.uptimeMillis()
        compose.awaitThat("the library to stop publishing", 60_000L) {
            val now = gallery.publishedInventory.value.epoch
            if (now != epoch) {
                epoch = now
                since = SystemClock.uptimeMillis()
            }
            !gallery.busy.value && SystemClock.uptimeMillis() - since >= 1_500L &&
                (!inPictures || gridShows(now))
        }
    }

    /** MediaStore ids of the fixtures whose folder matches [pathLike]. */
    protected fun ids(pathLike: String): Set<Long> {
        val out = mutableSetOf<Long>()
        resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf(pathLike, "IMG_%_JOURNEYPIC_%"), null)?.use { c ->
            while (c.moveToNext()) out += c.getLong(0)
        }
        return out
    }

    protected fun insertPhoto(
        folder: String = "ATLAS-M1",
        format: String = "jpeg",
        name: String = "M1-${System.nanoTime()}.$format",
        taken: Long = System.currentTimeMillis(),
        bytes: ByteArray = if (format == "heic") gpsHeic() else gpsJpeg()
    ): Uri = insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        "Pictures/$folder/", name, "image/$format", taken, bytes)

    /**
     * A photo of [taken] in [folder], known to Atlas. The date is in the file name as well, because
     * Android's media scanner can drop the one MediaStore was given.
     */
    protected fun addPhoto(folder: String, taken: LocalDateTime, bytes: ByteArray = gpsJpeg()): Uri =
        insertPhoto(folder, name = "IMG_${taken.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))}.jpeg",
            taken = taken.atZone(zone).toInstant().toEpochMilli(), bytes = bytes)
            .also { awaitPublished(it); awaitLibraryStill() }

    protected fun insertVideo(folder: String, name: String, bytes: ByteArray): Uri =
        insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            "Movies/$folder/", name, "video/mp4", System.currentTimeMillis(), bytes)

    private fun insert(collection: Uri, path: String, name: String, type: String, taken: Long, bytes: ByteArray): Uri {
        val uri = requireNotNull(resolver.insert(collection,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.RELATIVE_PATH, path)
                put(MediaStore.MediaColumns.MIME_TYPE, type)
                put(MediaStore.MediaColumns.DATE_TAKEN, taken)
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

    /** A plain 4:3 photo with a location. */
    protected fun gpsJpeg(colour: Int = android.graphics.Color.BLUE): ByteArray {
        val bitmap = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        try {
            bitmap.eraseColor(colour)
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

    // ---- Trash and Android's own questions ----

    protected fun openTrash() {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums")) { compose.exists(hasTestTag("atlas-collections-landing")) }
        // A refresh can add albums and types above Trash after the lazy list first found it.
        awaitLibraryStill()
        val row = hasTestTag("atlas-collections-trash-row")
        val list = "atlas-collections-list"
        compose.awaitThat("Trash to stay in view as Collections settles") {
            compose.onNodeWithTag(list).performScrollToNode(row)
            compose.liftAboveNavPill(row, list)
            // The Android consent window may just have closed over this screen.
            compose.awaitWindowSettled()
            compose.onAllNodes(row).fetchSemanticsNodes().singleOrNull()?.let {
                it.layoutInfo.isPlaced && it.visibilityProblem() == null
            } == true
        }
        compose.tap(row) { compose.exists(hasTestTag("atlas-trash")) }
        compose.waitForNode(hasTestTag("atlas-trash-tile"))
    }

    protected fun openTrash(photo: Uri) {
        openTrash()
        onlyTrashPhoto(photo)
    }

    protected fun stateOf(photo: Uri) = trash.states(listOf(photo.toString()))[photo.toString()]

    /** Puts one of this test's own photos in Trash without the app. */
    protected fun seedTrash(photo: Uri) {
        check(photo in created) { "$photo is not this test's photo" }
        check(resolver.update(photo, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_TRASHED, 1)
        }, null, null) == 1) { "Could not seed Trash with $photo" }
    }

    /** Clears what earlier steps left in Trash, so a step fails for its own reason. Only this test's rows. */
    protected fun removeOwnTrash() = created.filter { stateOf(it) == TrashRowState.TRASHED }.forEach { uri ->
        resolver.delete(uri, null, null)
        check(stateOf(uri) == TrashRowState.MISSING) { "Earlier photo $uri is still in Trash: ${stateOf(uri)}" }
    }

    // Trash tiles expose no ID. Never act on an ambiguous tile or empty the bin.
    private fun onlyTrashPhoto(photo: Uri) {
        val load = trash.load()
        check(photo in created && load is TrashLoad.Items && !load.limited &&
            load.items.singleOrNull()?.uri == photo.toString()) { "Expected only $photo in Trash, got $load" }
    }

    protected fun trashAction(photo: Uri, action: String, expected: TrashRowState) {
        onlyTrashPhoto(photo)
        compose.tap(hasTestTag("atlas-trash-tile")) { compose.exists(hasTestTag("atlas-trash-preview")) }
        compose.tap(hasTestTag("atlas-trash-preview-$action"))
        allowConsent(action)
        compose.waitForNode(hasTestTag("atlas-trash-empty"))
        val states = trash.states(listOf(photo.toString()))
        check(states[photo.toString()] == expected) { "Expected $expected after $action, got $states" }
    }

    // TrashJourneyTest's MediaProvider-only Allow path. Never accept another app's dialog.
    protected fun allowConsent(action: String, done: () -> Boolean = { false }) {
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

    protected companion object {
        const val TAG = "ATLAS_JOURNEY"
        const val LIBRARY = 160
        /** Of the made-up frame that a face scan reads; the number of the person on it comes on top. */
        private const val FRAME_WIDTH = 120
        const val BEACH = "ATLAS-Journey-Beach"
        const val CITY = "ATLAS-Journey-City"
    }
}

/**
 * Tags of the M2 and M3 units, as plain text: main does not have them until the unit named above
 * them merges, and until then the step that looks for one fails. This is their only place in the
 * journeys. Every other tag that a journey uses is on main already.
 */
internal object JourneyTags {
    // #660
    const val SEARCH_BAR = "atlas-bottom-search"
    const val SEARCH_BAR_FACES = "atlas-bottom-search-faces"
    // #181
    const val INSIDE = "atlas-search-inside"
    const val INSIDE_PHOTOS = "atlas-search-inside-photos"
    const val INSIDE_PHOTO = "atlas-search-inside-photo-"
    const val INSIDE_FACE = "atlas-search-inside-face-"
    const val INSIDE_FIND = "atlas-search-inside-find"
    const val INSIDE_RESULTS = "atlas-search-inside-results"
    const val INSIDE_RESULT = "atlas-search-inside-result-"
    // #1189
    const val FAVOURITES_ROW = "atlas-collections-favourites"
    // #580
    const val VIDEO_SPEED = "atlas-video-speed"
    const val VIDEO_SPEED_2X = "atlas-video-speed-2"
    // #583
    const val MOTION_BUTTON = "atlas-motion-button"
    // #142
    const val SHEET_HANDLE = "atlas-viewer-sheet-handle"
}
