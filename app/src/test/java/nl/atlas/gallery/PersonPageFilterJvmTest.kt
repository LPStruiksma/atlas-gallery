package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.personPageFacts
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.PageFilter
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.SearchMediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PEOPLE-FILTER-1 (#2528): the real page of a person over the real People store. Its row of faces keeps
 * the photos with everybody tapped, its View sheet photos or videos. PERSON-ALBUMS-1 (#2530): and its order
 * Album puts them under the names of their albums. Invented people, stock pictures.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonPageFilterJvmTest {
    private val compose = createComposeRule()
    private val screens = SortScreensRule(compose)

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
    private val store = FaceIndexStore(RuntimeEnvironment.getApplication())
    private val host = PeopleDiscoveryHost(
        store = store, photoGrantCurrent = { true }, photoGrantToken = { "synthetic-full-grant" },
        optInMemory = memory, inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        faceCropDecoder = object : FaceCropDecoder {
            override fun decode(authorizedUri: String, box: IndexedFaceBox) =
                drawnFace(who.indices.minBy { abs(boxOf(who[it]).left - box.left) })
            override fun decodeAt(authorizedUri: String, box: IndexedFaceBox, frameMs: Long?) = decode(authorizedUri, box)
        },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })

    private val who = listOf("Ada", "Bo", "Mila", "Noor")
    /** Ada is on every photo; no two people are on equally many. */
    private val on = mapOf("Ada" to (1L..16L).toSet(), "Bo" to (1L..8L).toSet(),
        "Mila" to setOf(1L, 2L, 3L, 4L, 9L, 10L), "Noor" to setOf(5L, 6L, 11L))
    private val videos = setOf(4L, 11L, 12L)

    private val search = ScopedSearchState()
    private val grid = LazyGridState()
    private var people by mutableStateOf<PeopleHomeSummary?>(null)
    private var shown: List<Long>? = null
    private var open by mutableStateOf(true)
    /** What the viewer was opened with: how many photos, and which one first. */
    private var opened: Pair<Int, Long>? = null
    private var returned by mutableStateOf<NativePersonViewerReturn?>(null)
    private var applied = 0
    private var selected by mutableStateOf<Set<String>?>(null)
    private lateinit var keys: Map<String, PersonKey>
    /** How the face index names each photo. */
    private lateinit var keyOf: Map<Long, String>

    private fun boxOf(person: String) = who.indexOf(person).let { i ->
        IndexedFaceBox(0.05f + i * 0.24f, 0.2f, 0.23f + i * 0.24f, 0.6f) }

    private fun uri(id: Long) =
        "content://media/external_primary/${if (id in videos) "video" else "images"}/media/$id"

    /** Where each photo is; one album unless a test says otherwise. */
    private var folderOf: (Long) -> String = { "DCIM/Camera/" }
    private val library by lazy { (1L..16L).map { id ->
        MediaRecord(id, uri(id), "Still $id", folderOf(id), 1_000L + id, 1_760_000_000_000L - id * 3_600_000L,
            isVideo = id in videos, durationMillis = if (id in videos) 9_000L else 0L, modifiedAtSeconds = 1_700_000_000L,
            volumeName = "external_primary", widthPixels = 480, heightPixels = 480)
    } }

    // Keep the store open until Compose has torn down the page and its background reads.
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            host.pause()
            PeopleScanWorkRuntime.clear()
            store.close()
        }
    }).around(compose).around(screens)

    private fun openAda() {
        val media = library.map { FaceVisibleMedia(uri = it.uri, volumeName = "external_primary", isVideo = it.isVideo,
            id = it.id, providerVersion = "synthetic-provider", generationModified = 10 + it.id, sizeBytes = it.sizeBytes,
            modifiedAtSeconds = 1_700_000_000L, editorRevision = 0L, widthPixels = 480, heightPixels = 480,
            orientationDegrees = 0) }
        val idOf = media.associate { checkNotNull(it.durableFaceKeyOrNull()).canonicalMediaKey to it.id }
        keyOf = idOf.entries.associate { (key, id) -> id to key }
        host.start("1", media)
        val epoch = checkNotNull(store.activeEpoch())
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            val id = idOf.getValue(lease.media.key)
            val here = who.filter { id in on.getValue(it) }
            assertTrue(store.completeEmbeddings(lease, here.map(::boxOf),
                here.map { person -> FloatArray(SFaceModel.DIMENSION) { if (it == who.indexOf(person)) 1f else 0f } },
                SFaceModel.EMBEDDER_VERSION, frameMs = if (id in videos) here.map { 1_000L } else emptyList()))
        }
        assertTrue(store.materializeClusters(epoch))
        for (person in who) {
            val group = checkNotNull(host.reviewState(epoch)).clusters.unknownClusters
                .single { it.members.size == on.getValue(person).size }.id.anchor.localHex
            assertTrue(host.nameUnknownCluster(PhotoPerson.Unnamed(epoch, group, group), person))
        }
        keys = checkNotNull(store.peopleHome(epoch)).people.entries.associate { (key, person) -> person.name to key }
        readPeople()
        screens.show {
            if (open) NativePersonAlbumRoute(host, "1", request, people, library, grid, 1L, onBack = {},
                onOpen = { list, photo -> opened = list.size to photo.id },
                returnTarget = returned, onReturnApplied = { returned = null; applied++ }, search = search, hostedSelection = PersonPageHostedSelection(selected, { selected = it },
                    { list -> if (list != null) shown = list.map { it.id } }, {}))
        }
        wait("the faces of who else is on Ada's photos") { row() == listOf("Bo", "Mila", "Noor") }
    }

    private val request by lazy { NativePersonAlbumRequest(keys.getValue("Ada"), "Ada") }

    private fun readPeople() {
        val epoch = checkNotNull(store.activeEpoch())
        val home = checkNotNull(store.peopleHome(epoch))
        people = PeopleHomeSummary(epoch, "$epoch|${home.generation}", home.people.mapValues { (_, one) ->
            PeopleHomePerson(one.name, one.faceCount, one.coverFaceUid, one.mediaCount, null, null,
                one.photoCount, one.videoCount) })
    }

    private fun row(): List<String> = compose.onAllNodes(hasTestTag("atlas-people-strip-face")).fetchSemanticsNodes()
        .sortedBy { it.positionInRoot.x }
        .map { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().single() }

    private fun wait(what: String, done: () -> Boolean) = compose.waitUntil(what, 20_000) { compose.waitForIdle(); done() }

    private fun face(person: String) = compose.onNode(hasTestTag("atlas-people-strip-face") and hasContentDescription(person))

    private fun tap(person: String) { face(person).performClick() }

    private fun shows(ids: Iterable<Long>, count: String) {
        wait("$count: ${ids.toList()}, not $shown") { shown == ids.toList() }
        wait("the count $count") { compose.onAllNodes(hasTestTag("atlas-person-album-count") and hasText(count))
            .fetchSemanticsNodes().isNotEmpty() }
    }

    private fun show(kind: String) {
        compose.onNodeWithTag("atlas-person-view").performClick()
        compose.onNodeWithTag("atlas-view-show-$kind").performScrollTo().performClick()
        compose.onNodeWithTag("one2-view-close").performClick()
    }

    @Test fun everyFaceTappedLeavesThePhotosWithAllOfThem() {
        openAda()
        shows(1L..16L, "16 items")
        tap("Bo")
        shows(1L..8L, "8 items")
        face("Bo").assertIsOn()
        assertEquals("Mila and Noor are on Bo's photos too", listOf("Bo", "Mila", "Noor"), row())
        tap("Mila")
        shows(1L..4L, "4 items")
        wait("nobody without a photo is offered") { row() == listOf("Bo", "Mila") }
        tap("Bo")
        shows(listOf(1L, 2L, 3L, 4L, 9L, 10L), "6 items")
        face("Bo").assertIsOff()
        tap("Mila")
        shows(1L..16L, "16 items")
        wait("everybody is back") { row() == listOf("Bo", "Mila", "Noor") }
    }

    @Test fun theViewSheetShowsOnlyPhotosOrOnlyVideos() {
        openAda()
        show("videos")
        shows(listOf(4L, 11L, 12L), "3 videos")
        tap("Bo")
        shows(listOf(4L), "1 video")
        show("photos")
        shows(listOf(1L, 2L, 3L, 5L, 6L, 7L, 8L), "7 photos")
        show("all")
        shows(1L..8L, "8 items")
    }

    @Test fun theSearchStaysClosedAndClosingItKeepsTheFaces() {
        openAda()
        tap("Mila")
        shows(listOf(1L, 2L, 3L, 4L, 9L, 10L), "6 items")
        assertTrue("no search field opens", compose.onAllNodes(hasTestTag("atlas-scoped-search-field"))
            .fetchSemanticsNodes().isEmpty())
        // Back from another page finds it as it was.
        compose.runOnIdle { open = false }
        compose.waitForIdle()
        shown = null
        compose.runOnIdle { open = true }
        shows(listOf(1L, 2L, 3L, 4L, 9L, 10L), "6 items")
        face("Mila").assertIsOn()
    }

    // A low window with large tiles: what is left with Bo is still much longer than the screen.
    @Config(qualifiers = "+h560dp")
    @Test fun theRowStaysUnderTheFinger() {
        openAda()
        compose.onNodeWithTag("atlas-person-view").performClick()
        compose.onNodeWithText("Large").performClick()
        compose.onNodeWithTag("one2-view-close").performClick()
        compose.waitForIdle()
        compose.runOnIdle { grid.dispatchRawDelta(60 * compose.density.density) }
        compose.waitForIdle()
        fun top() = compose.onNodeWithTag("atlas-people-strip").fetchSemanticsNode().positionInRoot.y
        val before = top()
        tap("Bo")
        shows(1L..8L, "8 items")
        assertTrue("the page did not end before that", grid.canScrollForward)
        assertEquals("another face can be tapped without looking for the row", before, top(), 1f)
    }

    @Test fun somebodyMergedAwayNoLongerNarrowsThePage() {
        openAda()
        tap("Noor")
        shows(listOf(5L, 6L, 11L), "3 items")
        val state = checkNotNull(host.reviewState(checkNotNull(store.activeEpoch())))
        assertTrue(host.review(PeopleClusterReviewCommand(state,
            PeopleReviewAction.MergePeople(source = keys.getValue("Noor"), target = keys.getValue("Mila")))))
        compose.runOnIdle { readPeople() }
        shows(1L..16L, "16 items")
        assertEquals(PageFilter(), search.filter)
    }

    private val albums = mapOf("Screenshots" to setOf(3L, 12L), "Harbour weekend" to setOf(2L, 5L, 6L, 7L, 11L))
    /** #788: the face of Ada on photo [id]. */
    private fun adaOn(id: Long): String {
        val epoch = checkNotNull(store.activeEpoch())
        return checkNotNull(personPageFacts(host.reviewState(epoch), PersonPageTarget.Named(keys.getValue("Ada")))).faces
            .map { it.localHex }.single { checkNotNull(store.faceLocation(epoch, it)).media.key == keyOf.getValue(id) }
    }

    private fun largePhoto() = compose.onAllNodes(hasTestTag("atlas-person-hero")).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()

    /** #788: the large photo is the one of the cover photo, and another cover is another large photo. */
    @Test fun theLargePhotoFollowsTheCoverPhoto() {
        openAda()
        wait("a large photo") { largePhoto() != null }
        for (id in listOf(9L, 14L)) {
            assertNull(host.choosePersonCoverOrRefuse("1", keys.getValue("Ada"), adaOn(id)))
            wait("photo $id, not ${largePhoto()}") { largePhoto() == "Still $id" }
        }
        // A face from a video has no photo: it stands there itself.
        assertNull(host.choosePersonCoverOrRefuse("1", keys.getValue("Ada"), adaOn(12L)))
        wait("the face") { compose.onAllNodes(hasTestTag("atlas-person-portrait-target")).fetchSemanticsNodes().isNotEmpty() &&
            largePhoto() == null }
    }

    /** #788: the large photo opens where it is in the list; Back leads to the page as it was left. */
    @Test fun backFromTheLargePhotoStaysAtTheTop() {
        openAda()
        assertNull(host.choosePersonCoverOrRefuse("1", keys.getValue("Ada"), adaOn(16L)))
        wait("its photo") { largePhoto() == "Still 16" }
        compose.onNodeWithTag("atlas-person-hero").performClick()
        assertEquals(16 to 16L, opened)
        compose.runOnIdle { returned = NativePersonViewerReturn(uri(16), library) }
        wait("the return is done") { applied == 1 }
        compose.runOnIdle { assertEquals(0, grid.firstVisibleItemIndex) }
        // Also when a tapped face leaves it out of the photos below.
        tap("Noor")
        shows(listOf(5L, 6L, 11L), "3 items")
        compose.onNodeWithTag("atlas-person-hero").performClick()
        assertEquals(16 to 16L, opened)
    }

    private fun inAlbums() {
        folderOf = { id -> albums.entries.firstOrNull { id in it.value }?.let { "Pictures/${it.key}/" } ?: "DCIM/Camera/" }
    }

    private fun heading(folder: String) = hasTestTag("atlas-timeline-header-header:ALBUM:external_primary:$folder/")
    private fun toHeading(folder: String) {
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(heading(folder))
    }
    /** The headings on screen, as they are read. */
    private fun headings(): List<String> = compose.onAllNodes(hasText("", substring = true) and
        hasAnyAncestor(SemanticsMatcher("an album's heading") {
            it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-header-header:ALBUM:") }),
        useUnmergedTree = true).fetchSemanticsNodes()
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { it.config[SemanticsProperties.Text].single().text }.chunked(2).map { it.joinToString(" ") }

    private fun byAlbum() {
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        compose.onNodeWithTag("atlas-media-sort-album").performClick()
    }

    @Test fun theOrderAlbumPutsThemUnderTheNamesOfTheirAlbums() {
        inAlbums()
        openAda()
        byAlbum()
        val camera = (1L..16L) - albums.values.flatten().toSet()
        shows(camera + listOf(2L, 5L, 6L, 7L, 11L) + listOf(3L, 12L), "16 items")
        wait("the first heading") { headings().firstOrNull() == "Camera 9" }
        toHeading("Pictures/Harbour weekend")
        wait("and the next one") { "Harbour weekend 5" in headings() }
        compose.runOnIdle { grid.requestScrollToItem(0) }
        compose.onNodeWithTag("atlas-photos-sort-direction").performClick()
        shows(listOf(3L, 12L) + listOf(2L, 5L, 6L, 7L, 11L) + camera, "16 items")
        wait("Z to A") { headings().take(2) == listOf("Screenshots 2", "Harbour weekend 5") }
        tap("Noor")
        shows(listOf(5L, 6L, 11L), "3 items")
        wait("only albums with photos of both") { headings() == listOf("Harbour weekend 3") }
        show("videos")
        shows(listOf(11L), "1 video")
        wait("the number follows") { headings() == listOf("Harbour weekend 1") }
        // Another visit finds the order this person has.
        compose.runOnIdle { open = false }
        compose.waitForIdle()
        shown = null
        compose.runOnIdle { search.filter = PageFilter(); open = true }
        shows(listOf(3L, 12L) + listOf(2L, 5L, 6L, 7L, 11L) + camera, "16 items")
    }

    @Test fun theCircleOfAnAlbumTakesAllOfIt() {
        inAlbums()
        openAda()
        byAlbum()
        wait("the headings") { headings().firstOrNull() == "Camera 9" }
        compose.runOnIdle { selected = emptySet() }
        toHeading("Pictures/Harbour weekend")
        wait("the heading can be tapped") { compose.onAllNodes(heading("Pictures/Harbour weekend")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(heading("Pictures/Harbour weekend")).performClick()
        compose.runOnIdle { assertEquals(albums.getValue("Harbour weekend").map(::uri).toSet(), selected) }
    }

    @Test fun originalProportionsMakeWayForTheNamesOfTheAlbums() {
        inAlbums()
        openAda()
        compose.onNodeWithTag("atlas-person-view").performClick()
        compose.onNodeWithTag("atlas-view-original").performClick()
        compose.onNodeWithTag("one2-view-close").performClick()
        byAlbum()
        wait("the headings") { headings().firstOrNull() == "Camera 9" }
    }

    @Test fun albumsRenderLight() = rendersAlbums("light-100")
    @Test fun albumsRenderDarkAt200Percent() {
        RuntimeEnvironment.setFontScale(2f)
        screens.dark = true
        rendersAlbums("dark-200")
    }

    private fun rendersAlbums(look: String) {
        inAlbums()
        openAda()
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        frame("person-2530-menu-$look")
        compose.onNodeWithTag("atlas-media-sort-album").performClick()
        wait("the headings") { headings().firstOrNull() == "Camera 9" }
        frame("person-2530-albums-$look")
        tap("Noor")
        shows(listOf(5L, 6L, 11L), "3 items")
        frame("person-2530-with-noor-$look")
        tap("Noor")
        show("videos")
        shows(listOf(4L, 11L, 12L), "3 videos")
        frame("person-2530-videos-$look")
    }

    /** #181: a search by face or picture inside the page keeps to what the page showed, also in a changed library. */
    @Test fun aSearchInsideThePageKeepsToTheFacesAndTheKind() = runBlocking {
        openAda()
        val ada = PersonPageTarget.Named(keys.getValue("Ada"))
        val inside = searchInsidePerson(ada, "Ada", "", LocalSearchFacets(), MediaSort.default, 0L, null,
            filter = PageFilter(setOf(keys.getValue("Bo").value), SearchMediaKind.VIDEOS), faces = listOf("Bo"))
        assertEquals("Ada’s photos with Bo and only videos", inside.place.phrase)
        val sources = SearchInsideSources(library, library, emptyList(), ScopedNamedPeople(emptyList(), { null }), null, "1", host, emptyList())
        assertEquals(listOf(4L), checkNotNull(inside.again).invoke(sources)?.map { it.id })
    }

    @Test fun hiddenPeopleAreNotRead() {
        openAda()
        val state = checkNotNull(host.reviewState(checkNotNull(store.activeEpoch())))
        assertTrue(host.review(PeopleClusterReviewCommand(state,
            PeopleReviewAction.SetPersonHidden(keys.getValue("Bo"), true))))
        val here = checkNotNull(host.namedPeopleByPhoto("1", keys.getValue("Ada")))
        assertEquals(setOf("Ada", "Mila"), here.getValue(uri(1)).names())
        assertEquals("the whole library says the same", here, host.namedPeopleByPhoto("1"))
        assertEquals("only the photos with Noor", on.getValue("Noor").map(::uri).toSet(),
            host.namedPeopleByPhoto("1", keys.getValue("Noor"))?.keys)
        assertNull("nobody without the live photo access", host.namedPeopleByPhoto("2"))
    }

    private fun Set<String>.names() = mapTo(HashSet()) { key -> keys.entries.single { it.value.value == key }.key }

    @Test fun rendersLight() = renders("light-100")
    @Test fun rendersDarkAt200Percent() {
        RuntimeEnvironment.setFontScale(2f)
        screens.dark = true
        renders("dark-200")
    }

    private fun renders(look: String) {
        openAda()
        frame("person-2528-all-$look")
        tap("Bo")
        tap("Mila")
        shows(1L..4L, "4 items")
        frame("person-2528-two-faces-$look")
        show("videos")
        shows(listOf(4L), "1 video")
        frame("person-2528-videos-$look")
        compose.onNodeWithTag("atlas-person-view").performClick()
        compose.onNodeWithTag("atlas-view-show-videos").performScrollTo()
        frame("person-2528-sheet-$look")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        compose.mainClock.advanceTimeBy(1_000) // the last tap has faded
        compose.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        val roots = compose.onAllNodes(isRoot())
        roots[roots.fetchSemanticsNodes().lastIndex].captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    /** A drawn portrait, another one for each invented person. */
    private fun drawnFace(person: Int): Bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).also { image ->
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun color(vararg of: Long) { paint.color = of[person.coerceAtLeast(0) % of.size].toInt() }
        color(0xFFB9D3C2, 0xFFE8C9A0, 0xFFB8C7E6, 0xFFE3B7B2); canvas.drawPaint(paint)
        color(0xFF3B2A20, 0xFFB5713A, 0xFF1F1C22, 0xFF6B4A2E); canvas.drawCircle(80f, 68f, 46f, paint)
        color(0xFFE9B994, 0xFFF2CFB2, 0xFFB98058, 0xFF8A5A3C); canvas.drawCircle(80f, 80f, 36f, paint)
        color(0xFF35506B, 0xFF7A3E48, 0xFF466B4F, 0xFF5A4A7A); canvas.drawOval(26f, 122f, 134f, 210f, paint)
        paint.color = 0xFF2A2320.toInt()
        canvas.drawCircle(67f, 78f, 4f, paint); canvas.drawCircle(93f, 78f, 4f, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 4f
        canvas.drawArc(66f, 84f, 94f, 102f, 20f, 140f, false, paint)
    }
}
