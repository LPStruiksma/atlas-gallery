package nl.atlas.gallery.featuresearch.scene

import android.app.Application
import android.graphics.BitmapFactory
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MEDIA_SORT_PREFS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.NativePersonAlbumRequest
import nl.atlas.gallery.NativePersonAlbumRoute
import nl.atlas.gallery.PageScenes
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.PeopleOptIn
import nl.atlas.gallery.PeopleOptInMemory
import nl.atlas.gallery.PeoplePowerState
import nl.atlas.gallery.PeopleScanScheduling
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.PersonPageHostedSelection
import nl.atlas.gallery.PublishedFaceScope
import nl.atlas.gallery.PublishedVisualScope
import nl.atlas.gallery.SortDirection
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featuresearch.AtlasBottomSearchPanel
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.feedback.SceneFeedbackLedger
import nl.atlas.gallery.featurevisual.nls.feedback.SceneFeedbackPersistence
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaTokenizerSetup
import nl.atlas.gallery.featurevisual.nls.tokenizer.TokenizerSetupState
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import nl.atlas.gallery.personSceneMatches
import nl.atlas.gallery.personSortPrefPrefix
import nl.atlas.gallery.rememberPageScenes
import nl.atlas.gallery.writeMediaSort
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FIND-1A (#2098): scene search on a person's page. The ranking is the whole
 * library's own order restricted to the person, and the real page route shows it
 * after the word matches. Invented photos, vectors and people only; the renders
 * use the stock photos of docs/design/scene-search-248 as tiles.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonSceneSearchJvmTest {
    @get:Rule val compose = createComposeRule()

    private val version = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION

    private fun row(key: String, vector: FloatArray) = VisualIndexedVector(
        VisualMedia(key, "r", null), version, vector, VisualVectorCursor("epoch", version, key, null))

    private inner class Index(rows: List<VisualIndexedVector>) : VisualVectorSource {
        private val sorted = rows.sortedBy { it.media.key }
        override val modelVersion = version
        override fun page(after: VisualVectorCursor?, limit: Int) =
            sorted.filter { after == null || it.media.key > after.mediaKey }.take(limit)
        override fun lookup(media: VisualMedia) = sorted.firstOrNull { it.media == media }?.vector
    }

    /** The shared port over an in-memory index; key and URI both follow the photo's id. */
    private inner class Port(rows: List<VisualIndexedVector>, private val ready: () -> Boolean,
                             private val live: () -> Boolean = { true },
                             private val encode: (String) -> FloatArray) : SceneSearchPort {
        private val index = Index(rows)
        override fun liveScope() = if (live()) "s" else null
        override fun scopeCurrent(scope: String) = scope == "s"
        override fun source(scope: String) = index
        override fun mediaKey(record: MediaRecord) = key(record.id)
        override fun authorizedUri(scope: String, media: VisualMedia) = uri(media.key.removePrefix("k").toLong())
        override fun tokenizerReady() = ready()
        override val encoder = SceneTextEncoder { text, _ -> encode(text) }
    }

    private class Memory : SceneFeedbackPersistence {
        private var bytes: ByteArray? = null
        override fun read() = bytes
        override fun write(bytes: ByteArray) { this.bytes = bytes }
        override fun erase() { bytes = null }
    }

    private fun key(id: Long) = "k%06d".format(Locale.ROOT, id)
    private fun uri(id: Long) = "content://media/external_primary/images/media/$id"
    private val day = 86_400_000L
    private val now = 1_760_000_000_000L

    /** Photo 1 is the newest. */
    private fun photo(id: Long, name: String = "IMG_$id.jpg") = MediaRecord(id, uri(id), name,
        "DCIM/Camera/", 1_000L + id, now - id * day, isVideo = false, volumeName = "external_primary",
        widthPixels = 480, heightPixels = 480)

    private fun axis(i: Int) = FloatArray(768).also { it[i] = 1f }

    private val tokenizerDir = Files.createTempDirectory("person-tokenizer").toFile()
    private fun tokenizer(fetch: () -> Unit = { throw IOException("synthetic offline") }) =
        GemmaTokenizerSetup(tokenizerDir, 10L, "0".repeat(64)) { _: File, _: (Long) -> Unit ->
            fetch()
        }

    // ---- The set and its ranking -------------------------------------------------

    /** What the page's Search key asks for, answered by the real engine. */
    private fun search(rows: List<VisualIndexedVector>, query: FloatArray, person: List<MediaRecord>) = runBlocking {
        val session = SceneSearchSession(Port(rows, { true }, encode = { query }), Dispatchers.Default)
        val host = SceneSearchHost(CoroutineScope(SupervisorJob() + Dispatchers.Default), session,
            tokenizer(), SceneFeedbackLedger(Memory()))
        host.submit("beach at sunset", LocalSearchFacets(text = "beach at sunset"), person, emptyList(),
            "1", emptyMap(), Locale.ENGLISH)
        withTimeout(30_000) { session.state.first { it is SceneSearchState.Results } } as SceneSearchState.Results
    }

    /** #2303: the photos stay on screen meanwhile, so days and another order line would only blink above them. */
    @Test fun theOrderOfAPageStandsWhileItsScenesArePutAmongChangedPhotos() {
        val session = SceneSearchSession(Port(listOf(1L, 2L).map { row(key(it), axis(0)) }, { true }, encode = { axis(0) }))
        val host = SceneSearchHost(CoroutineScope(SupervisorJob() + Dispatchers.Default), session,
            tokenizer(), SceneFeedbackLedger(Memory()))
        val search = ScopedSearchState("beach at sunset").apply { submit() }
        val byDate = MediaSort(MediaSortKey.DATE_CREATED, SortDirection.DESCENDING)
        var photos by mutableStateOf(listOf(photo(1), photo(2)))
        var page: PageScenes? = null
        /** In every composition: whether the scenes are awaited, what the page is sorted by, whose order line it has. */
        val seen = mutableListOf<List<Any?>>()
        compose.setContent {
            val words = remember(photos) { ArrayList<MediaRecord>() }
            page = rememberPageScenes(search, photos, words, emptyList(), "1", emptyMap(), { host })
                ?.also { seen += listOf(it.awaited, it.sortOf(byDate), it.order != null) }
        }
        waitFor("the scenes") { page?.items?.size == 2 }
        seen.clear()
        compose.runOnIdle { photos = listOf(photo(1), photo(2), photo(3)) }
        compose.waitForIdle()
        waitFor("the scenes among the changed photos") { seen.isNotEmpty() && page?.items?.size == 2 }
        assertEquals("best first, on its own order line, all the time",
            setOf(listOf(true, null, true), listOf(false, null, true)), seen.toSet())
    }

    @Test fun resultsAreTheLibraryRankingRestrictedToThePerson() {
        val random = Random(2098)
        fun unit(): FloatArray {
            val v = FloatArray(768) { random.nextGaussian().toFloat() }
            val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
            return FloatArray(768) { v[it] / norm }
        }
        val library = (1L..400L).map { photo(it) }
        val vectors = library.associate { it.id to unit() }
        val query = unit()
        val person = library.shuffled(random).take(80).sortedBy { it.id }
        val personIds = person.map { it.id }.toSet()
        val ranking = library.map { it.id }.sortedByDescending { id ->
            vectors.getValue(id).indices.sumOf { (vectors.getValue(id)[it] * query[it]).toDouble() }
        }
        val rows = vectors.map { (id, v) -> row(key(id), v) }

        val everyone = search(rows, query, library).tiles.map { it.record.id }
        val results = search(rows, query, person)
        val shown = results.tiles.map { it.record.id }

        assertTrue("a photo outside the person", personIds.containsAll(shown))
        assertEquals("ranked among the person's photos only", 80, results.scanned)
        assertEquals("the library's own order", ranking.take(60), everyone)
        assertEquals("the library's order, restricted to the person",
            ranking.filter { it in personIds }.take(60), shown)
        // Cutting the library's answer down afterwards would lose most of them.
        assertTrue(ranking.take(100).count { it in personIds } < shown.size)
    }

    @Test fun wordsComeFirstThenScenesOfPhotosThePersonStillHas() {
        val person = (1L..6L).map { photo(it) }
        val words = listOf(person[4], person[1])
        fun tile(id: Long, cosine: Float) = SceneTile(photo(id), null, cosine)
        val tiles = listOf(tile(9, .95f), tile(3, .85f), tile(2, .7f), tile(4, .55f))

        val merged = personSceneMatches(words, tiles, person)
        assertEquals("9 is not this person's; 2 is already a word match",
            listOf(5L, 2L, 3L, 4L), merged.map { it.id })
        assertSame("the page's own current row", person[2], merged[2])

        val less = person.filter { it.id != 3L }
        assertEquals("3 left the person after the search ran",
            listOf(5L, 2L, 4L), personSceneMatches(words, tiles, less).map { it.id })
        assertSame("no scene to add keeps the very list", words, personSceneMatches(words, tiles.take(1), person))
        assertSame(words, personSceneMatches(words, emptyList(), person))
    }

    // ---- The real page over a real People store ----------------------------------

    private val memory = object : PeopleOptInMemory {
        var optIn: PeopleOptIn? = null
        var published: PublishedFaceScope? = null
        override fun load() = optIn
        override fun save(value: PeopleOptIn?) { optIn = value }
        override fun loadVisual() = false
        override fun saveVisual(enabled: Boolean) = Unit
        override fun loadPublished() = published
        override fun savePublished(value: PublishedFaceScope?) { published = value }
        override fun loadPublishedVisual(): PublishedVisualScope? = null
        override fun savePublishedVisual(value: PublishedVisualScope?) = Unit
    }
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val store by lazy { FaceIndexStore(app) }
    private val people by lazy {
        PeopleDiscoveryHost(
            store = store, photoGrantCurrent = { true }, photoGrantToken = { "synthetic-full-grant" },
            optInMemory = memory, inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
            readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            })
    }
    private var seeded = false

    /** Ada is in 1..6; 7..12 show nobody. 9 is the best beach of the whole library, by name and scene. */
    private val library = (1L..12L).map { id ->
        photo(id, if (id == 2L || id == 5L || id == 9L) "beach $id.jpg" else "IMG_$id.jpg")
    }
    private val scores = mapOf(1L to .30f, 2L to .70f, 3L to .85f, 4L to .55f, 5L to .20f, 6L to .40f,
        9L to .95f, 10L to .60f)
    private val beachIndex = scores.map { (id, s) ->
        row(key(id), FloatArray(768).also { it[0] = s; it[1] = sqrt(1f - s * s) })
    }

    @Before fun tiles() = stockTiles()

    @After fun cleanup() {
        if (seeded) {
            people.pause()
            PeopleScanWorkRuntime.clear()
            store.close()
        }
        resetTiles()
        tokenizerDir.deleteRecursively()
    }

    private fun faceMedia(record: MediaRecord) = FaceVisibleMedia(
        uri = record.uri, volumeName = "external_primary", isVideo = false, id = record.id,
        providerVersion = "synthetic-provider", generationModified = 10 + record.id,
        sizeBytes = record.sizeBytes, modifiedAtSeconds = 1_700_000_000L + record.id, editorRevision = 0L,
        widthPixels = 480, heightPixels = 480, orientationDegrees = 0)

    /** People on; one invented face on the photos of [with], grouped and named Ada. */
    private fun seedAda(with: Set<Long>): PersonKey {
        seeded = true
        val media = library.map(::faceMedia)
        val holders = media.filter { it.id in with }
            .map { requireNotNull(it.durableFaceKeyOrNull()).canonicalMediaKey }.toSet()
        people.start("1", media)
        val epoch = requireNotNull(store.activeEpoch())
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            val faces = if (lease.media.key in holders) 1 else 0
            assertTrue(store.completeEmbeddings(lease, List(faces) { IndexedFaceBox(0f, 0f, 1f, 1f) },
                List(faces) { FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f } },
                SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        val review = requireNotNull(people.reviewState(epoch))
        val group = review.clusters.unknownClusters.single()
        val person = PersonKey("native-" + group.id.anchor.localHex)
        assertTrue(people.review(PeopleClusterReviewCommand(review,
            PeopleReviewAction.NameCluster(group.id, person, "Ada"))))
        return person
    }

    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var grant by mutableStateOf("1")
    /** Another page is on top: this one is not composed, as under the viewer and during a rotation. */
    private var covered by mutableStateOf(false)
    @Volatile private var languageFile = true
    @Volatile private var failure: Throwable? = null
    @Volatile private var hold: CountDownLatch? = null
    /** The exact list the page shows, as the app's shared selection and viewer get it. */
    @Volatile private var shown: List<MediaRecord>? = null
    /** Every list the page showed, the ids in order. */
    private val lists = java.util.Collections.synchronizedList(ArrayList<List<Long>>())
    private lateinit var grid: LazyGridState
    /** A photo covers the page, or the phone turns: the page is gone, what the app keeps of it is not. */
    private var away by mutableStateOf(false)

    /** What the page is given as the whole library; People follows it with its next start. */
    private var inLibrary by mutableStateOf(library)
    /** Holds the search for words from its next start on, as over a very large library. */
    @Volatile private var wordsHeld: CountDownLatch? = null
    private val wordsRead = AtomicInteger()
    /** Nobody was imported. The search for words reads this list first, off the main thread. */
    private val imported = object : AbstractList<PersonEntry>() {
        override val size: Int get() {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                wordsRead.incrementAndGet()
                wordsHeld?.let { check(it.await(30, TimeUnit.SECONDS)) { "the held words were never released" } }
            }
            return 0
        }
        override fun get(index: Int): PersonEntry = throw IndexOutOfBoundsException("$index of none")
    }

    private val port by lazy {
        // As the app's port: no scope while People has not followed the shown library yet.
        Port(beachIndex, { languageFile }, { people.publishedAvatarEpoch(grant) != null }) { text ->
            hold?.let { check(it.await(30, TimeUnit.SECONDS)) { "the held search was never released" } }
            failure?.let { throw it }
            axis(if ("beach" in text || "strand" in text) 0 else 5)
        }
    }

    /** [production]: the page's own scene host instead of the synthetic port. */
    private fun openAda(with: Set<Long> = (1L..6L).toSet(), sort: MediaSort? = null, production: Boolean = false,
                        keep: Boolean = false, bar: AtlasBottomSearchState? = null,
                        search: ScopedSearchState = ScopedSearchState()) {
        val person = seedAda(with)
        val target = PersonPageTarget.Named(person)
        if (sort != null) app.getSharedPreferences(MEDIA_SORT_PREFS, 0)
            .writeMediaSort(personSortPrefPrefix(target), sort)
        val review = requireNotNull(people.reviewState(requireNotNull(store.activeEpoch())))
        val summary = PeopleHomeSummary(review.permissionEpoch, review.sourceGeneration, emptyMap())
        val request = NativePersonAlbumRequest(target, "Ada")
        val hosted = PersonPageHostedSelection(null, {}, { shown = it; if (it != null) lists += it.map { photo -> photo.id } }, {})
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale),
                LocalAtlasBottomSearch provides bar) {
                AtlasGalleryTheme(dark = dark) {
                    Scaffold(containerColor = MaterialTheme.colorScheme.background, bottomBar = {
                        AtlasGalleryNavigation(AtlasDestination.ALBUMS, onSelect = {})
                    }) { insets ->
                        // The app ends this page above the slab.
                        Box(Modifier.fillMaxSize().padding(bottom = insets.calculateBottomPadding())) {
                            if (away) Unit
                            else if (production) NativePersonAlbumRoute(people, "1", request, summary, library,
                                rememberLazyGridState(), 1L, onBack = {}, onOpen = { _, _ -> },
                                onSearchWholeLibrary = {}, hostedSelection = hosted)
                            else if (!covered) NativePersonAlbumRoute(people, grant, request, summary, inLibrary,
                                rememberLazyGridState().also { grid = it }, grant.toLong(), onBack = {}, onOpen = { _, _ -> },
                                facetPeople = imported,
                                onSearchWholeLibrary = {}, hostedSelection = hosted,
                                keepWhileRefreshing = keep, gridEpoch = 1L, search = search,
                                sceneSearch = {
                                    val scope = rememberCoroutineScope()
                                    remember {
                                        SceneSearchHost(scope, SceneSearchSession(port), tokenizer(),
                                            SceneFeedbackLedger(Memory()))
                                    }
                                })
                            if (bar != null) Box(Modifier.align(Alignment.BottomCenter)) {
                                AtlasBottomSearchPanel(bar)
                            }
                        }
                    }
                }
            }
        }
        waitFor("Ada's photos") { shown?.size == with.size }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        try { compose.waitUntil(20_000) { condition() } }
        catch (late: Throwable) { throw AssertionError("$what never came; the page shows ${shown?.map { it.id }}", late) }
        compose.waitForIdle()
    }
    private fun exists(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun shows(tag: String) = waitFor(tag) { exists(hasTestTag(tag)) }
    private fun shows(vararg ids: Long) = waitFor("photos ${ids.toList()}") { shown?.map { it.id } == ids.toList() }
    private fun search(words: String) {
        if (!exists(hasTestTag("atlas-search-bar"))) compose.onNodeWithTag("atlas-search-expand").performClick()
        shows("atlas-search-bar")
        if (exists(hasTestTag("atlas-search-clear"))) compose.onNodeWithTag("atlas-search-clear").performClick()
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput(words)
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
    }
    private fun top(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNode().positionInRoot.y

    @Test fun submittingShowsWordsThenScenesOfThisPersonAndClearingReturnsTheGrid() {
        openAda()
        shows(1, 2, 3, 4, 5, 6)
        compose.onNodeWithTag("atlas-search-expand").performClick()
        shows("atlas-search-bar")
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("beach")
        // Typing alone is the word search, as before.
        shows(2, 5)
        assertTrue(!exists(hasTestTag("atlas-scene-results-line")))
        val name = top("atlas-person-name")
        val order = top("atlas-photos-sort")

        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        shows("atlas-scene-results-line")
        shows(2, 5, 3, 4, 6, 1)
        assertTrue("9 is the best beach, but not Ada's", !exists(hasTestTag("atlas-timeline-media-9")))
        assertEquals("the name moved", name, top("atlas-person-name"), 0.5f)
        assertEquals("the order line moved", order, top("atlas-photos-sort"), 0.5f)
        assertTrue("the results line sits under the order line", top("atlas-scene-results-line") > order)
        // The page keeps the photos with these words, under their days, until the scenes are laid out (#2729).
        waitFor("a ranked list, which has no date headers,") {
            !exists(SemanticsMatcher("date header") { node ->
                node.config.any { it.key.name == "TestTag" &&
                    it.value.toString().startsWith("atlas-timeline-header-") }
            })
        }

        compose.onNodeWithTag("atlas-search-clear").performClick()
        shows(1, 2, 3, 4, 5, 6)
        waitFor("no scene line") { !exists(hasTestTag("atlas-scene-results-line")) }
    }

    /** #181: a search by face or with a picture opens over the page; Back must bring back what it searched in. */
    @Test fun aPageThatKeptItsWordsBringsTheirScenesBackToo() {
        openAda(search = ScopedSearchState())
        search("beach")
        shows(2, 5, 3, 4, 6, 1)
        fun awayAndBack() {
            away = true
            waitFor("another page") { !exists(hasTestTag("atlas-person-page")) }
            shown = null
            away = false
            shows("atlas-person-page")
        }
        awayAndBack()
        shows("atlas-scene-results-line")
        shows(2, 5, 3, 4, 6, 1)

        compose.onNodeWithTag("atlas-search-clear").performClick()
        shows(1, 2, 3, 4, 5, 6)
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("beach")
        shows(2, 5)
        awayAndBack()
        shows(2, 5)
        assertTrue("typed words were never a scene search", !exists(hasTestTag("atlas-scene-results-line")))
    }

    /** #660: the bar above the slab is the same search, so its Search key looks for scenes too. */
    @Test fun theBarAboveTheSlabSearchesScenesToo() {
        val bar = AtlasBottomSearchState()
        openAda(bar = bar)
        compose.runOnIdle { assertTrue(bar.requestOpen()) }
        shows("atlas-bottom-search")
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("child on the beach")
        // No photo has these words: the bar says so until the Search key.
        shows("atlas-bottom-search-no-results")
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        shows("atlas-scene-results-line")
        shows(3, 2, 4, 6, 1, 5)
        waitFor("no line that nothing matches") { !exists(hasTestTag("atlas-bottom-search-no-results")) }
    }

    @Test fun aChosenSortKeepsItsPlaceBeforeDuringAndAfterTheSearch() {
        openAda(sort = MediaSort(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING))
        shows(6, 5, 4, 3, 2, 1)
        search("beach")
        shows(5, 2, 3, 4, 6, 1)
        // Clearing sorts the whole person again; the open search bar stays open.
        compose.onNodeWithTag("atlas-search-clear").performClick()
        shows(6, 5, 4, 3, 2, 1)
        assertTrue("the search bar closed under the user", exists(hasTestTag("atlas-search-bar")))
        // Dutch words search the same way.
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("kind op het strand")
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        shows(3, 2, 4, 6, 1, 5)
    }

    private fun line(text: String) =
        compose.onNodeWithTag("atlas-photos-sort").assertContentDescriptionEquals("Sort: $text")
    private fun pick(key: String) {
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        compose.onNodeWithTag("atlas-media-sort-$key").performClick()
    }

    /** #177: scenes stand best first, so the line may not go on naming the page's own order. */
    @Test fun theOrderLineSaysTheOrderInForceAndSortsScenesToo() {
        openAda(sort = MediaSort(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING))
        line("Date taken, oldest first")
        search("beach")
        shows(5, 2, 3, 4, 6, 1)
        line("Relevance")
        compose.onNodeWithText("6 scene matches, best first").assertExists()
        pick("size")
        shows(6, 5, 4, 3, 2, 1)
        line("Size, largest first")
        compose.onNodeWithText("6 scene matches").assertExists()
        pick("relevance")
        shows(5, 2, 3, 4, 6, 1)
        compose.onNodeWithText("6 scene matches, best first").assertExists()
        pick("size")
        shows(6, 5, 4, 3, 2, 1)
        // Other words are another search, and the page itself never changed its order.
        search("kind op het strand")
        shows(3, 2, 4, 6, 1, 5)
        line("Relevance")
        compose.onNodeWithTag("atlas-search-clear").performClick()
        shows(6, 5, 4, 3, 2, 1)
        line("Date taken, oldest first")
    }

    /** #177: as in Pictures, only another order goes to the top. A low window, so that six photos scroll. */
    @Config(qualifiers = "w412dp-h420dp-xxhdpi")
    @Test fun anotherOrderOfTheScenesStartsAtItsTop() {
        openAda()
        search("beach")
        shows(2, 5, 3, 4, 6, 1)
        fun place() = grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset
        fun choose(key: String) {
            for (tag in listOf("atlas-photos-sort", "atlas-media-sort-$key"))
                compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        }
        fun down(): Pair<Int, Int> {
            compose.runOnIdle { grid.requestScrollToItem(5) }
            compose.waitForIdle()
            return place().also { assertTrue("scrolled: $it", it != 0 to 0) }
        }
        val before = down()
        choose("relevance")
        compose.waitForIdle()
        assertEquals("the order it has is no other order", before, place())
        choose("size")
        shows(6, 5, 4, 3, 2, 1)
        assertEquals(0 to 0, place())
        down()
        choose("random")
        waitFor("another order") { shown != null && shown?.map { it.id } != listOf(6L, 5L, 4L, 3L, 2L, 1L) }
        assertEquals(0 to 0, place())
    }

    /** #177: the page keeps its words over Back and a rotation, so also what the Search key found for them. */
    @Test fun aPageThatComesBackAsksForItsScenesAgainInTheSameOrder() {
        openAda(search = ScopedSearchState())
        search("beach")
        shows(2, 5, 3, 4, 6, 1)
        pick("size")
        shows(6, 5, 4, 3, 2, 1)
        fun leaveAndReturn() {
            compose.runOnIdle { away = true }
            waitFor("no page") { shown == null }
            lists.clear()
            compose.runOnIdle { away = false }
            // The write reaches the page only when the main looper runs, which waiting on [shown] alone does not do.
            compose.waitForIdle()
        }
        leaveAndReturn()
        shows(6, 5, 4, 3, 2, 1)
        line("Size, largest first")
        assertEquals("a shorter list first would lose the place", listOf(listOf(6L, 5L, 4L, 3L, 2L, 1L)), lists.distinct())

        // Words that were only typed come back as words.
        compose.onNodeWithTag("atlas-search-clear").performClick()
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("beach 5")
        shows(5)
        leaveAndReturn()
        shows(5)
        assertTrue(!exists(hasTestTag("atlas-scene-results-line")))

        // Close ends the search: the same words again are a new one, on Relevance.
        compose.onNodeWithTag("atlas-search-close").performClick()
        shows(1, 2, 3, 4, 5, 6)
        search("beach")
        shows(2, 5, 3, 4, 6, 1)
        line("Relevance")
    }

    /** Past twelve words the word search gives up at once, with the same empty list as before. */
    @Test fun aLongDescriptionFindsItsScenesUnderAChosenSort() {
        openAda(sort = MediaSort(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING))
        search("a wide sandy beach with people and their dogs running in the evening light")
        shows("atlas-scene-results-line")
        shows(3, 2, 4, 6, 1, 5)
    }

    /** A photo's Details keep the page while People reads the changed library (#2181). */
    @Test fun aSearchWaitsUntilPeopleFollowsAChangedLibrary() {
        openAda(keep = true)
        search("beach")
        shows(2, 5, 3, 4, 6, 1)
        compose.runOnIdle { grant = "2" }
        repeat(20) { compose.waitForIdle(); Thread.sleep(20) }
        assertTrue("Visual search is on", !exists(hasTestTag("atlas-scene-index-off")))
        people.start("2", library.map(::faceMedia))
        shows("atlas-scene-results-line")
        shows(2, 5, 3, 4, 6, 1)
    }

    private fun onPage() = library.map { it.id }.filter { exists(hasTestTag("atlas-timeline-media-$it")) }

    /** #2266: looking through a changed library takes a while; the page may not be empty that long. */
    @Test fun theSamePhotosStayWhileAChangedLibraryIsLookedThrough() {
        openAda(sort = MediaSort(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING), keep = true)
        fun change(epoch: String, left: List<MediaRecord>, before: List<Long>, order: String) {
            waitFor("$before on the page") { onPage() == before } // They are found first, and then laid out (#2729).
            val held = CountDownLatch(1)
            wordsRead.set(0)
            wordsHeld = held
            try {
                compose.runOnIdle { grant = epoch; inLibrary = left }
                people.start(epoch, left.map(::faceMedia))
                waitFor("another look at the photos") { wordsRead.get() > 0 && shown == null }
                repeat(5) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                    assertEquals("until the answer is there", before, onPage())
                    line(order)
                }
            } finally {
                wordsHeld = null
                held.countDown()
            }
        }
        compose.onNodeWithTag("atlas-search-expand").performClick()
        shows("atlas-search-bar")
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("IMG")
        shows(6, 4, 3, 1)
        val without3 = library.filter { it.id != 3L }
        change("2", without3, listOf(1, 3, 4, 6), "Date taken, oldest first")
        shows(6, 4, 1)
        then(listOf(1, 3, 4, 6), listOf(1, 4, 6))

        search("beach")
        shows(5, 2, 4, 6, 1)
        change("3", without3.filter { it.id != 6L }, listOf(1, 2, 4, 5, 6), "Relevance")
        shows(5, 2, 4, 1)
        then(listOf(1, 2, 4, 5, 6), listOf(1, 2, 4, 5))
    }

    /** #2729: the page goes from these photos to those once they are laid out, and never past an empty one. */
    private fun then(before: List<Long>, after: List<Long>) = waitFor("$after on the page") {
        val now = onPage()
        assertTrue("$now", now == before || now == after)
        now == after
    }

    /** #2266: People reads a changed library a while after the page has it, and then has nothing new to show. */
    @Test fun peopleCatchingUpDoesNotSearchTheSamePhotosAgain() {
        openAda(keep = true)
        compose.onNodeWithTag("atlas-search-expand").performClick()
        shows("atlas-search-bar")
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("IMG")
        shows(1, 3, 4, 6)
        val left = library.filter { it.id != 3L }
        compose.runOnIdle { grant = "2"; inLibrary = left }
        shows(1, 4, 6)
        val photos = shown
        val reads = wordsRead.get()
        people.start("2", left.map(::faceMedia))
        waitFor("People follows") { people.publishedAvatarEpoch("2") != null }
        repeat(30) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle(); Thread.sleep(10) }
        assertSame("the very same list", photos, shown)
        assertEquals("no second search", reads, wordsRead.get())
    }

    /** #2266: the app keeps the words; the scenes of their last Search key come back with them. */
    @Test fun aPageThatComesBackLooksForItsScenesAgain() {
        openAda()
        search("beach")
        shows(2, 5, 3, 4, 6, 1)
        fun coverAndReturn() {
            compose.runOnIdle { covered = true }
            waitFor("the page is gone") { !exists(hasTestTag("atlas-person-name")) }
            compose.runOnIdle { shown = null; covered = false }
            // Waiting for [shown] alone never lets Compose hear of it.
            compose.waitForIdle()
        }
        coverAndReturn()
        shows("atlas-scene-results-line")
        shows(2, 5, 3, 4, 6, 1)
        assertTrue("its words", exists(hasSetTextAction() and hasText("beach")))
        // Letters typed after it were never searched for with the key: only the words find.
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput(" 5")
        shows(5)
        coverAndReturn()
        shows(5)
        assertTrue(!exists(hasTestTag("atlas-scene-results-line")))
    }

    @Test fun newWordsDropTheOldScenesUntilTheSearchKey() {
        openAda()
        search("beach")
        shows(2, 5, 3, 4, 6, 1)
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput(" 5")
        shows(5)
        waitFor("no scene line") { !exists(hasTestTag("atlas-scene-results-line")) }
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        shows("atlas-scene-results-line")
        shows(5, 3, 2, 4, 6, 1)
    }

    @Test fun withoutTheLanguageFileThePageShowsTheSharedCardAndDownloadsNothing() {
        openAda(production = true)
        search("on dad\u2019s shoulders at the beach")
        shows("atlas-scene-language-file")
        val language = SceneSearchDevice.of(app).tokenizer
        assertEquals("nothing is downloaded before Download", TokenizerSetupState.Absent, language.state.value)
        assertTrue(!File(app.noBackupFilesDir, "nls-tokenizer").exists())
        assertTrue(!exists(hasText("No photos yet")))
        compose.onNodeWithText("Not now").performClick()
        shows("atlas-person-search-empty")
        compose.onNodeWithText("No results for \u201Con dad\u2019s shoulders at the beach\u201D").assertExists()
    }

    @Test fun aFailureShowsItsRawCauseAndTryAgainSearchesAgain() {
        failure = IllegalStateException("Text tower: tensor 7 is missing")
        openAda()
        search("sunset over water")
        shows("atlas-scene-failed")
        compose.onNodeWithText("java.lang.IllegalStateException: Text tower: tensor 7 is missing").assertExists()
        assertTrue(!exists(hasTestTag("atlas-person-search-empty")))
        failure = null
        compose.onNodeWithText("Try again").performClick()
        shows("atlas-scene-results-line")
    }

    // ---- Renders to judge against docs/design/scene-search-248 --------------------

    private fun render(name: String) {
        // The grid places its rows off the main thread: never record it before its first photo.
        waitFor("the grid of $name") {
            shown.isNullOrEmpty() || exists(hasTestTag("atlas-timeline-media-${shown!!.first().id}"))
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(JVM_SCREENSHOT_DIR, "person-scene-$name.png").path,
            RoborazziOptions(taskType = RoborazziTaskType.Record))
    }
    private fun renderAll(name: String) {
        for ((theme, isDark) in listOf("light" to false, "dark" to true)) {
            compose.runOnIdle { dark = isDark; fontScale = 1f }
            render("$name-$theme")
        }
        compose.runOnIdle { dark = false; fontScale = 2f }
        render("$name-font200")
        compose.runOnIdle { fontScale = 1f }
    }

    @Test fun renderTheStates() {
        openAda()
        renderAll("0-page")
        languageFile = false
        search("beach in the evening")
        shows("atlas-scene-language-file")
        renderAll("1-language-file")
        languageFile = true
        val held = CountDownLatch(1)
        hold = held
        search("beach")
        shows("atlas-scene-searching")
        renderAll("2-searching")
        hold = null
        held.countDown()
        shows(2, 5, 3, 4, 6, 1)
        renderAll("3-results")
        failure = IllegalStateException("Text tower: tensor 7 is missing")
        search("sunset over water")
        shows("atlas-scene-failed")
        renderAll("4-failure")
    }

    @Test fun renderOnePhotoAndNoMatch() {
        openAda(with = setOf(3L))
        renderAll("5-one-photo-page")
        search("beach")
        shows(3)
        shows("atlas-scene-results-line")
        renderAll("6-one-photo-results")
    }

    @Test fun nothingFoundSaysSo() {
        // 7 has a face but no picture in the index, nor have the words a match.
        openAda(with = setOf(7L, 8L))
        search("beach")
        shows("atlas-scene-index-building")
        assertTrue(!exists(hasText("No photos yet")))
        renderAll("7-index-building")
    }

    /** At 200 % font the card is taller than the space under the header: its buttons stay reachable. */
    @Test fun theCardsButtonsAreReachableAt200PercentFont() {
        languageFile = false
        openAda()
        compose.runOnIdle { fontScale = 2f }
        search("on dad\u2019s shoulders at the beach")
        shows("atlas-scene-language-file")
        repeat(3) {
            compose.onNodeWithTag("atlas-scrolling-header").performTouchInput { swipeUp() }
            compose.waitForIdle()
        }
        val button = compose.onNodeWithText("Download").fetchSemanticsNode().boundsInRoot
        val slab = compose.onNodeWithTag("atlas-nav-pill").fetchSemanticsNode().boundsInRoot
        assertTrue("Download $button under the slab $slab", button.height > 0 && button.bottom <= slab.top + 1f)
        render("8-language-file-font200-scrolled")
    }

    @OptIn(DelicateCoilApi::class)
    private fun stockTiles() {
        val stock = listOf(1005, 64, 129, 338, 65, 1011, 1025, 1012, 1027, 1040, 1062, 1074)
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).components {
            add(Interceptor { chain ->
                val id = chain.request.data.toString().substringAfterLast('/').toIntOrNull()
                val file = id?.let { File("../docs/design/scene-search-248/photos", "p${stock[(it - 1) % stock.size]}.jpg") }
                val bitmap = file?.let { BitmapFactory.decodeFile(it.path) }
                if (bitmap != null) SuccessResult(bitmap.asImage(), chain.request, DataSource.MEMORY)
                else ErrorResult(null, chain.request, IOException("no stock photo for ${chain.request.data}"))
            })
        }.build())
    }

    @OptIn(DelicateCoilApi::class)
    private fun resetTiles() = SingletonImageLoader.reset()
}
