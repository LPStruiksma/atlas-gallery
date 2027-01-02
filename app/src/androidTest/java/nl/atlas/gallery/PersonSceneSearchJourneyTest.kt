package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceSourceSkipped
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.onnx.OnnxFaceEmbedder
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featuresearch.scene.SceneSearchHost
import nl.atlas.gallery.featuresearch.scene.SceneSearchPort
import nl.atlas.gallery.featuresearch.scene.SceneSearchSession
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.feedback.SceneFeedbackLedger
import nl.atlas.gallery.featurevisual.nls.feedback.SceneFeedbackPersistence
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaTokenizerSetup
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.assertFullyVisible
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/** MediaStore rows and the app-private People database of one test; all of it is gone afterwards. */
private class PersonSceneFixture(name: String) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val target: Context = instrumentation.targetContext
    private val dir = File(target.cacheDir, "$name-" + UUID.randomUUID())
    private val inserted = mutableListOf<Uri>()
    private val stores = mutableListOf<FaceIndexStore>()

    fun file(name: String) = File(dir.apply { check(isDirectory || mkdirs()) { "Could not create $this" } }, name)

    fun rule(before: () -> Unit) = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                    .forEach { instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it) }
                PeopleScanWorkRuntime.clear()
                try {
                    before()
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

    /** Writes [bitmap] as a photo taken [daysAgo] and answers its MediaStore id. */
    fun insert(name: String, bitmap: Bitmap, daysAgo: Int): Long {
        val resolver = target.contentResolver
        val taken = System.currentTimeMillis() - daysAgo * DAY_MS
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "$FOLDER/")
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })) { "Could not create the fixture $name" }
        inserted += uri
        try {
            requireNotNull(resolver.openOutputStream(uri)).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
        }, null, null)
        return ContentUris.parseId(uri)
    }

    fun store(): FaceIndexStore {
        val database = file("faces.db")
        return FaceIndexStore(object : ContextWrapper(target) {
            override fun getDatabasePath(name: String): File = database
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?
            ): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(database, factory)
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?
            ): SQLiteDatabase = SQLiteDatabase.openDatabase(
                database.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        }).also { stores += it }
    }

    val memory = object : PeopleOptInMemory {
        @Volatile var value: PeopleOptIn? = null
        override fun load() = value
        override fun save(value: PeopleOptIn?) { this.value = value }
    }
    val quiet = object : PeopleScanScheduling {
        override fun start() = Unit
        override fun next() = Unit
        override fun later() = Unit
        override fun cancel() = Unit
    }

    companion object {
        const val FOLDER = "Pictures/ATLAS-FIND-1A"
        const val DAY_MS = 86_400_000L
    }
}

private const val WAIT_MS = 60_000L

/**
 * FIND-1A (#2098) on the emulator: scene search on the real person page, over a
 * real app-private People store and real MediaStore thumbnails. Every photo is
 * drawn by this test, "Ada" is invented, and the visual index is a small
 * synthetic one behind the shared scene host, so this proves the page, not the
 * model. The best "beach" of the library is a photo without Ada: it must never
 * show here. States: language file absent, searching, results (light, dark, 200 %
 * font), raw failure, nothing found, and a person with one photo.
 */
@RunWith(AndroidJUnit4::class)
class PersonSceneSearchJourneyTest {
    private val fixture = PersonSceneFixture("person-scene")
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule()).around(S24DisplayRule())
        .around(fixture.rule(::insertShots)).around(compose)

    private enum class Place { BEACH, DUNES, EVENING, GARDEN, STREET }
    /** [score]: how well the synthetic index says it fits "beach"; photo 1 is the newest. */
    private class Shot(val number: Int, val name: String, val place: Place, val score: Float,
                       val people: Int)
    private val shots = listOf(
        Shot(1, "IMG_1.png", Place.GARDEN, .30f, 1),
        Shot(2, "beach_2.png", Place.BEACH, .70f, 1),
        Shot(3, "IMG_3.png", Place.BEACH, .85f, 2),
        Shot(4, "IMG_4.png", Place.EVENING, .55f, 1),
        Shot(5, "beach_5.png", Place.STREET, .20f, 1),
        Shot(6, "IMG_6.png", Place.DUNES, .40f, 1),
        // Nobody on it, and the best beach of all, by its name and its scene.
        Shot(7, "beach_7.png", Place.BEACH, .95f, 0),
        Shot(8, "IMG_8.png", Place.STREET, .10f, 0))
    private val best = 7
    private val numbers = HashMap<Long, Int>()
    private lateinit var library: List<MediaRecord>

    private fun insertShots() {
        library = shots.map { shot ->
            val id = fixture.insert(shot.name, draw(shot), shot.number)
            numbers[id] = shot.number
            MediaRecord(id, canonical(id), shot.name, "${PersonSceneFixture.FOLDER}/", 1_000L + id,
                System.currentTimeMillis() - shot.number * PersonSceneFixture.DAY_MS, false,
                volumeName = "external_primary", widthPixels = SIDE, heightPixels = SIDE)
        }
    }

    // The face catalogue only admits canonical /<volume>/images/media/<id> URIs.
    private fun canonical(id: Long) = ContentUris.withAppendedId(
        MediaStore.Images.Media.getContentUri("external_primary"), id).toString()

    /** A plain drawing of the place, with [Shot.people] stick figures (the second on the shoulders). */
    private fun draw(shot: Shot): Bitmap {
        val bitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun band(color: Long, top: Float, bottom: Float) {
            paint.color = color.toInt()
            canvas.drawRect(0f, top * SIDE, SIDE.toFloat(), bottom * SIDE, paint)
        }
        fun disc(color: Long, x: Float, y: Float, radius: Float) {
            paint.color = color.toInt()
            canvas.drawCircle(x * SIDE, y * SIDE, radius * SIDE, paint)
        }
        when (shot.place) {
            Place.BEACH -> { band(0xFF9FD3F5, 0f, .5f); band(0xFF2F7FB5, .5f, .68f); band(0xFFF0D9A0, .68f, 1f)
                disc(0xFFFFE27A, .82f, .16f, .08f) }
            Place.EVENING -> { band(0xFFF2A65A, 0f, .5f); band(0xFF7A4E7E, .5f, .7f); band(0xFF9C7B55, .7f, 1f)
                disc(0xFFFFD08A, .5f, .5f, .12f) }
            Place.DUNES -> { band(0xFFBFDDEE, 0f, .55f); band(0xFFE6CF97, .55f, 1f); disc(0xFFD9BE80, .2f, .72f, .25f) }
            Place.GARDEN -> { band(0xFFB9E0F2, 0f, .4f); band(0xFF6FA85B, .4f, 1f); disc(0xFF3F7D45, .2f, .36f, .18f) }
            Place.STREET -> { band(0xFFC9CDD6, 0f, .3f); band(0xFFB0796A, .3f, .72f); band(0xFF6B6E76, .72f, 1f) }
        }
        fun figure(feet: Float, height: Float, shirt: Long) {
            paint.color = shirt.toInt()
            canvas.drawRoundRect(.42f * SIDE, (feet - height * .62f) * SIDE, .58f * SIDE, feet * SIDE, 24f, 24f, paint)
            disc(0xFFE9B48C, .5f, feet - height * .8f, height * .2f)
            disc(0xFF33241C, .46f, feet - height * .82f, height * .025f)
            disc(0xFF33241C, .54f, feet - height * .82f, height * .025f)
        }
        if (shot.people >= 1) figure(.95f, .5f, 0xFF2B4C9B)
        if (shot.people >= 2) figure(.52f, .3f, 0xFFD2503C)
        return bitmap
    }

    private val version = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
    private fun key(number: Int) = "k%03d".format(java.util.Locale.ROOT, number)
    private val rows by lazy { shots.map { shot ->
        VisualIndexedVector(VisualMedia(key(shot.number), "r", null), version,
            FloatArray(768).also { it[0] = shot.score; it[1] = sqrt(1f - shot.score * shot.score) },
            VisualVectorCursor("epoch", version, key(shot.number), null))
    } }
    private inner class Index : VisualVectorSource {
        override val modelVersion = version
        override fun page(after: VisualVectorCursor?, limit: Int) =
            rows.filter { after == null || it.media.key > after.mediaKey }.take(limit)
        override fun lookup(media: VisualMedia) = rows.firstOrNull { it.media == media }?.vector
    }
    private class Memory : SceneFeedbackPersistence {
        private var bytes: ByteArray? = null
        override fun read() = bytes
        override fun write(bytes: ByteArray) { this.bytes = bytes }
        override fun erase() { bytes = null }
    }

    private val fetches = AtomicInteger()
    private val encodes = AtomicInteger()
    @Volatile private var hold: CountDownLatch? = null
    @Volatile private var failure: Throwable? = null
    /** False: the index knows the photos, but none of them is readable any more. */
    @Volatile private var readable = true
    private val tokenizer by lazy {
        val synthetic = "synthetic tokenizer bytes".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(synthetic).joinToString("") { "%02x".format(it) }
        GemmaTokenizerSetup(File(fixture.file("tokenizer").path), synthetic.size.toLong(), digest) { part, progress ->
            fetches.incrementAndGet()
            part.writeBytes(synthetic)
            progress(synthetic.size.toLong())
        }
    }
    private val port = object : SceneSearchPort {
        override fun liveScope() = "s"
        override fun scopeCurrent(scope: String) = scope == "s"
        override fun source(scope: String) = Index()
        override fun mediaKey(record: MediaRecord) = numbers[record.id]?.let(::key)
        override fun authorizedUri(scope: String, media: VisualMedia) =
            if (!readable) null else library.first { key(numbers.getValue(it.id)) == media.key }.uri
        override fun tokenizerReady() = tokenizer.verifiedModel() != null
        override val encoder = SceneTextEncoder { _, _ ->
            encodes.incrementAndGet()
            hold?.let { check(it.await(WAIT_MS, TimeUnit.MILLISECONDS)) { "the held search was never released" } }
            failure?.let { throw it }
            FloatArray(768).also { it[0] = 1f }
        }
    }

    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    /** The exact list the page hands to the app's selection and viewer. */
    @Volatile private var shown: List<MediaRecord>? = null

    /** People on; one invented face on photos [with], grouped and named Ada, and her page open. */
    private fun openAda(with: Set<Int>, sort: MediaSort) {
        val store = fixture.store()
        val host = PeopleDiscoveryHost(
            store = store, photoGrantCurrent = { true },
            // The faces are written below; nothing here scans.
            inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
            readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = fixture.quiet, optInMemory = fixture.memory,
            faceCropDecoder = MediaStoreFaceCropDecoder(fixture.target.contentResolver))
        val media = library.map { record -> FaceVisibleMedia(
            uri = record.uri, volumeName = "external_primary", isVideo = false, id = record.id,
            providerVersion = "synthetic-provider-1", generationModified = 10 + record.id,
            sizeBytes = record.sizeBytes, modifiedAtSeconds = 1_700_000_000L, editorRevision = 0,
            widthPixels = SIDE, heightPixels = SIDE, orientationDegrees = 0) }
        val holders = media.filter { numbers.getValue(it.id) in with }
            .map { requireNotNull(it.durableFaceKeyOrNull()).canonicalMediaKey }.toSet()
        host.start(GRANT, media)
        val epoch = requireNotNull(store.activeEpoch())
        while (true) {
            val lease = store.claim(epoch) ?: break
            val faces = if (lease.media.key in holders) 1 else 0
            assertTrue(store.completeEmbeddings(lease, List(faces) { IndexedFaceBox(.38f, .43f, .62f, .67f) },
                List(faces) { FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f } },
                SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        val state = requireNotNull(host.reviewState(epoch))
        val group = state.clusters.unknownClusters.single()
        val person = PersonKey("native-" + group.id.anchor.localHex)
        assertTrue(host.review(PeopleClusterReviewCommand(state,
            PeopleReviewAction.NameCluster(group.id, person, "Ada"))))
        val page = PersonPageTarget.Named(person)
        fixture.target.getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE)
            .writeMediaSort(personSortPrefPrefix(page), sort)
        val summary = PeopleHomeSummary(state.permissionEpoch, state.sourceGeneration, emptyMap())
        val request = NativePersonAlbumRequest(page, "Ada")
        val hosted = PersonPageHostedSelection(null, {}, { shown = it }, {})
        compose.activityRule.scenario.onActivity { applyAtlasSystemBars(it.window) }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Scaffold(containerColor = DeepBg,
                        bottomBar = { AtlasGalleryNavigation(AtlasDestination.ALBUMS, onSelect = {}) }) { insets ->
                        // As in the app, the page ends above the slab.
                        Box(Modifier.fillMaxSize().padding(bottom = insets.calculateBottomPadding())) {
                            NativePersonAlbumRoute(host, GRANT, request, summary, library,
                                rememberLazyGridState(), 1L, onBack = {}, onOpen = { _, _ -> },
                                onSearchWholeLibrary = {}, hostedSelection = hosted,
                                sceneSearch = {
                                    // The composition's own scope, as in production.
                                    val scope = rememberCoroutineScope()
                                    remember { SceneSearchHost(scope, SceneSearchSession(port), tokenizer,
                                        SceneFeedbackLedger(Memory())) }
                                })
                        }
                    }
                }
            }
        }
    }

    private fun shows(vararg photos: Int) = compose.awaitThat("photos ${photos.toList()}", WAIT_MS) {
        shown?.map { numbers.getValue(it.id) } == photos.toList()
    }
    private fun node(tag: String) = compose.waitForNode(hasTestTag(tag), WAIT_MS, useUnmergedTree = true)
    private fun gone(tag: String) = compose.awaitThat("$tag to go", WAIT_MS) {
        !compose.exists(hasTestTag(tag), useUnmergedTree = true)
    }
    private fun top(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNode().positionInRoot.y

    private fun search(words: String) {
        if (compose.exists(hasTestTag("atlas-search-clear"))) {
            compose.tap(hasTestTag("atlas-search-clear")) { !compose.exists(hasTestTag("atlas-search-clear")) }
        }
        compose.typeText(hasTestTag("atlas-scoped-search-field"), words, KeyboardAfter.Hidden)
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
    }

    /** [still] false: the state is a moving one, so only its layout has to be there. */
    private fun evidence(name: String, still: Boolean = true) {
        compose.waitForIdle()
        if (still) compose.awaitScreenStill(name)
        saveUiEvidence("person-scene-2098-$name.png")
    }

    @Test fun describingAMomentFindsItAmongThisPersonsPhotosOnly() {
        openAda(with = (1..6).toSet(), sort = MediaSort(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING))
        shows(6, 5, 4, 3, 2, 1)
        compose.tap(hasTestTag("atlas-search-expand")) { compose.exists(hasTestTag("atlas-search-bar")) }

        // Language file absent: the words' own matches, the card, and nothing fetched.
        search("beach")
        node("atlas-scene-language-offer")
        shows(5, 2)
        assertEquals("the card alone downloads nothing", 0, fetches.get())
        assertEquals("no text inference without the file", 0, encodes.get())
        val name = top("atlas-person-name")
        val order = top("atlas-photos-sort")
        evidence("language-file")
        // Short over the matches (#2643): what it downloads is one tap away.
        compose.tap(hasContentDescription("More about search by what\u2019s in your photos"))
        node("atlas-scene-language-file")

        // Searching: the words' matches stay while the scenes are being ranked.
        val held = CountDownLatch(1)
        hold = held
        compose.tap(hasText("Download"))
        node("atlas-scene-searching")
        assertEquals(1, fetches.get())
        shows(5, 2)
        evidence("searching", still = false)

        // Results: the words first in the chosen sort, then the scenes best first.
        hold = null
        held.countDown()
        node("atlas-scene-results-line")
        shows(5, 2, 3, 4, 6, 1)
        val bestId = library.first { numbers[it.id] == best }.id
        assertTrue("the library's best beach is not Ada's",
            !compose.exists(hasTestTag("atlas-timeline-media-$bestId"), useUnmergedTree = true))
        assertEquals("the name moved", name, top("atlas-person-name"), 0.5f)
        assertEquals("the order line moved", order, top("atlas-photos-sort"), 0.5f)
        evidence("results")
        compose.runOnIdle { dark = true }
        evidence("results-dark")
        compose.runOnIdle { dark = false; fontScale = 2f }
        // At this size the header with the search bar and its chips fills the screen; the page scrolls.
        compose.onNodeWithTag("atlas-scene-results-line").performScrollTo().assertFullyVisible()
        evidence("results-font200")
        compose.runOnIdle { fontScale = 1f }

        // Cleared: the person's grid in the sort chosen for it, the bar still open.
        compose.tap(hasTestTag("atlas-search-clear"))
        shows(6, 5, 4, 3, 2, 1)
        gone("atlas-scene-results-line")
        node("atlas-search-bar")

        // Dutch words, with no photo of that name.
        search("kind op het strand")
        shows(3, 2, 4, 6, 1, 5)

        // A failure says exactly what broke, and Try again searches again.
        failure = IllegalStateException("Synthetic text tower: tensor 7 is missing")
        search("sunset over water")
        node("atlas-scene-failed")
        compose.waitForNode(hasText("java.lang.IllegalStateException: Synthetic text tower: tensor 7 is missing"),
            WAIT_MS, useUnmergedTree = true)
        evidence("failure")
        failure = null
        compose.tap(hasText("Try again"))
        node("atlas-scene-results-line")

        // Nothing at all: no word matches and no scene that may be shown.
        readable = false
        search("snow on the mountain")
        node("atlas-person-search-empty")
        compose.waitForNode(hasText("No scenes match \u201Csnow on the mountain\u201D"), WAIT_MS, useUnmergedTree = true)
        evidence("no-match")
    }

    @Test fun aPersonWithOnePhotoSearchesThatPhoto() {
        openAda(with = setOf(3), sort = MediaSort.default)
        shows(3)
        compose.tap(hasTestTag("atlas-search-expand")) { compose.exists(hasTestTag("atlas-search-bar")) }
        search("beach")
        node("atlas-scene-language-file")
        shows()
        compose.tap(hasText("Download"))
        node("atlas-scene-results-line")
        shows(3)
        compose.waitForNode(hasText("1 scene match, best first"), WAIT_MS, useUnmergedTree = true)
        evidence("one-photo")
    }

    private companion object {
        const val SIDE = 480
        const val GRANT = "1"
    }
}

/**
 * FIND-1A (#2098) in the real app: the person page opened from People and from
 * its Collections row is the same page with the same scene search. The app's own
 * host answers (nothing synthetic behind the Search key), so with no language
 * file on the emulator both show the shared card, and neither downloads it.
 */
@RunWith(AndroidJUnit4::class)
class PersonSceneSearchEntrancesJourneyTest {
    private val fixture = PersonSceneFixture("person-scene-app")
    private val faces = HashMap<Long, SyntheticFace.Spec>()
    private lateinit var host: PeopleDiscoveryHost
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule()).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark = false)).around(fixture.rule(::prepare)).around(compose)

    private fun prepare() {
        clearGalleryInventoryCacheForTest(fixture.target)
        for (i in 1..6) {
            val spec = SyntheticFace.Spec(480, 480, 0.4f + 0.02f * i, 0.5f, 0.8f + 0.01f * i)
            faces[fixture.insert("IMG_FIND_1A_$i.png", SyntheticFace.bitmap(spec), i)] = spec
        }
        host = PeopleDiscoveryHost(
            store = fixture.store(), photoGrantCurrent = { true },
            inferenceFactory = {
                FaceEmbeddingPipeline.forOnnx(OnnxFaceDetector.fromAssets(fixture.target.assets),
                    OnnxFaceEmbedder.fromAssets(fixture.target.assets))
            },
            readerFor = { directory ->
                FaceFrameReader { lease, _ ->
                    val id = Uri.parse(directory.authorizedUri(lease.media)).lastPathSegment?.toLongOrNull()
                    val spec = id?.let { faces[it] } ?: throw FaceSourceSkipped("NOT_A_FIXTURE")
                    AndroidBitmapFaceFrame(SyntheticFace.bitmap(spec))
                }
            },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = fixture.quiet, optInMemory = fixture.memory,
            faceCropDecoder = MediaStoreFaceCropDecoder(fixture.target.contentResolver))
        PeopleDiscoveryHost.replaceAppForTest(host)
    }

    @Test fun bothWaysIntoAPersonOfferTheSameSceneSearch() {
        nameAda()

        // People → Ada.
        val tile = hasTestTag("atlas-native-person-album") and hasContentDescription(NAME, substring = true)
        compose.waitForNode(tile, WAIT_MS)
        compose.tap(tile, timeoutMs = WAIT_MS) { onPage() }
        sceneSearchAnswers("people")
        dismissWithBack(compose, hasTestTag("atlas-person-page"))

        // Collections → Ada's own row.
        val landing = hasTestTag("atlas-collections-landing")
        compose.tap(hasTestTag("atlas-nav-albums"), timeoutMs = WAIT_MS) { compose.exists(landing) }
        val row = hasText(NAME, substring = true) and hasClickAction()
        compose.awaitThat("Ada's row in Collections", WAIT_MS) {
            // The rows arrive with People; scrolling to one that is not there yet fails.
            runCatching { compose.onNodeWithTag("atlas-collections-list").performScrollToNode(row) }.isSuccess
        }
        compose.liftAboveNavPill(row, "atlas-collections-list")
        compose.tap(row, timeoutMs = WAIT_MS) { onPage() }
        sceneSearchAnswers("collections")
    }

    private fun onPage() = compose.exists(hasTestTag("atlas-person-page"), useUnmergedTree = true)
    private fun photos() = faces.keys.count {
        compose.exists(hasTestTag("atlas-timeline-media-$it"), useUnmergedTree = true)
    }

    private fun sceneSearchAnswers(way: String) {
        compose.awaitThat("Ada's photos", WAIT_MS) { photos() >= 2 }
        compose.tap(hasTestTag("atlas-search-expand")) { compose.exists(hasTestTag("atlas-search-bar")) }
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "kind op het strand", KeyboardAfter.Hidden)
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        compose.waitForNode(hasTestTag("atlas-scene-language-file"), WAIT_MS, useUnmergedTree = true)
        assertTrue("a search is no empty person",
            !compose.exists(hasTestTag("atlas-timeline-empty"), useUnmergedTree = true))
        compose.waitForIdle()
        compose.awaitScreenStill(way)
        saveUiEvidence("person-scene-2098-from-$way.png")
        // Close ends the search and gives the whole page back.
        compose.tap(hasTestTag("atlas-search-close")) { !compose.exists(hasTestTag("atlas-search-bar")) }
        compose.awaitThat("Ada's photos again", WAIT_MS) { photos() >= 2 }
        assertTrue(!compose.exists(hasTestTag("atlas-scene-language-file"), useUnmergedTree = true))
    }

    /** Discover faces, scan the fixtures and name their group, as in [PersonPageSelectionJourney]. */
    private fun nameAda() {
        compose.openPeopleSection(WAIT_MS)
        compose.waitForNode(hasTestTag("atlas-people-home"), WAIT_MS, useUnmergedTree = true)
        if (compose.exists(hasTestTag("atlas-people-empty"), useUnmergedTree = true) &&
            compose.exists(hasText("Group faces into people"), useUnmergedTree = true)) {
            compose.tap(hasText("Group faces into people"), timeoutMs = WAIT_MS) { scanShown() }
        } else {
            compose.awaitThat("People scan line with Turn on") {
                compose.exists(hasTestTag("atlas-people-start"), useUnmergedTree = true)
            }
            compose.tap(hasTestTag("atlas-people-start"), timeoutMs = WAIT_MS) { scanShown() }
        }
        val epoch = drainScan()
        val state = requireNotNull(host.liveReview(epoch) ?: host.reviewState(epoch))
        val group = state.clusters.unknownClusters.maxBy { it.members.size }
        assertTrue("the synthetic group holds ${group.members.size} photos", group.members.size >= 3)
        assertTrue(host.review(PeopleClusterReviewCommand(state, PeopleReviewAction.NameCluster(
            group.id, PersonKey("native-" + group.id.anchor.localHex), NAME))))
    }

    private fun scanShown(): Boolean =
        compose.exists(hasTestTag("atlas-people-progress-line"), useUnmergedTree = true) ||
            compose.exists(hasTestTag("atlas-people-empty"), useUnmergedTree = true) &&
            !compose.exists(hasText("Group faces into people"), useUnmergedTree = true)

    private fun liveScanEpoch(): String? = PeopleScanWorkRuntime.acquire(fixture.target)?.use { it.epoch }

    /** Runs scan batches until the live epoch has nothing pending. */
    private fun drainScan(): String {
        val deadline = SystemClock.elapsedRealtime() + WAIT_MS
        var batches = 0
        var moves = 0
        while (true) {
            val before = liveScanEpoch()
            val result = before?.let { runBlocking { runPeopleScanBatch(fixture.target) { false } } }
            if (result == null) {
                val left = deadline - SystemClock.elapsedRealtime()
                check(left > 0) { "no scan session within $WAIT_MS ms (epoch moved $moves times)" }
                compose.awaitThat("a scan session", left) { liveScanEpoch() != null }
                continue
            }
            if (result.stop == FaceBatchStop.NO_PENDING) {
                val after = liveScanEpoch()
                if (after == before) {
                    compose.waitForIdle()
                    return after
                }
                check(++moves <= 5) { "the gallery kept republishing: epoch moved $moves times" }
                continue
            }
            check(++batches <= 600) { "scan did not finish: ${result.stop}" }
        }
    }

    private companion object {
        const val NAME = "Fictional Ada"
    }
}
