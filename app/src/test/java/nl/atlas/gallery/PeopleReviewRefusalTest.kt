package nl.atlas.gallery

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.DetectionReviewChoice
import nl.atlas.gallery.featurepeopleui.NativeFaceReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.awaitStoreReaders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * #447: a refused tap on "New faces" is one log line and one message, writes nothing, and loads
 * the page again so the next tap is saved. The page, the host and the store are the real ones;
 * the rows are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PeopleReviewRefusalTest {
    @get:Rule val compose = createComposeRule()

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
        store = store,
        photoGrantCurrent = { true },
        photoGrantToken = { "synthetic-full-grant" },
        optInMemory = memory,
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        },
        // A plain picture; which face was asked for the large one is kept.
        faceCropDecoder = object : FaceCropDecoder {
            override fun decode(authorizedUri: String, box: IndexedFaceBox) = crop(192)
            override fun decodeLarge(authorizedUri: String, box: IndexedFaceBox, frameMs: Long?) =
                crop(640).also { synchronized(large) { large += authorizedUri } }
        })
    private val large = mutableListOf<String>()
    private fun crop(edge: Int) = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
    private val messages = SelectionResultMessages()
    private val feedback = (RuntimeEnvironment.getApplication() as AtlasApplication).editFeedback

    private var shown by mutableStateOf(true)

    @After fun cleanup() {
        shown = false
        compose.waitForIdle()
        awaitStoreReaders()
        feedback.detach(messages)
        host.pause()
        PeopleScanWorkRuntime.clear()
        store.close()
    }

    private fun photo(id: Long) = FaceVisibleMedia(
        uri = "content://media/external_primary/images/media/$id",
        volumeName = "external_primary", isVideo = false, id = id,
        providerVersion = "synthetic-provider", generationModified = 10 + id,
        sizeBytes = 1_000L + id, modifiedAtSeconds = 1_700_000_000L + id, editorRevision = 0L,
        widthPixels = 480, heightPixels = 480, orientationDegrees = 0)

    /**
     * Three photos of one synthetic face, scanned and grouped, with New faces open on them.
     * [bea]: also three photos of a second face, already named Bea.
     */
    private fun openPage(bea: Boolean = false): String {
        host.start("gallery-1", (1L..(if (bea) 6L else 3L)).map(::photo))
        val epoch = requireNotNull(store.activeEpoch())
        var scanned = 0
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            val face = if (scanned++ < 3) 0 else 1
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == face) 1f else 0f }),
                SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        if (bea) {
            val review = checkNotNull(host.reviewState(epoch))
            assertTrue(host.review(PeopleClusterReviewCommand(review, PeopleReviewAction.NameCluster(
                review.clusters.unknownClusters.first().id, PersonKey("synthetic-bea"), "Bea"))))
        }
        feedback.attach(messages)
        compose.setContent {
            AtlasGalleryTheme(dark = true) { if (shown) PeopleReviewRoute(host, "gallery-1", onClose = {}) }
        }
        wait("the group can be named") { ready() }
        ShadowLog.clear()
        return epoch
    }

    /** The newest page is here: its buttons work. */
    private fun ready() = compose.onAllNodes(hasTestTag("atlas-group-1-destination-toggle-search") and isEnabled())
        .fetchSemanticsNodes().isNotEmpty()

    private fun wait(what: String, done: () -> Boolean) = compose.waitUntil(what, 20_000) {
        compose.waitForIdle()
        done()
    }

    /** The page is read again, shows the named person, and can be used: nothing still reads the store. */
    private fun waitForPerson() = wait("the page shows the person") {
        compose.onAllNodes(hasTestTag("atlas-album-1-destination-face-1") and isEnabled())
            .fetchSemanticsNodes().isNotEmpty() &&
            compose.onAllNodes(hasTestTag("atlas-face-crop-unavailable"), useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
    }

    /** Names the group; [first] runs on the main thread right before the tap, as a late change would. */
    private fun create(name: String, first: () -> Unit = {}) {
        compose.onNode(hasTestTag("atlas-group-name"))
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(name)) }
        compose.waitForIdle()
        tap("atlas-group-create-person", first)
    }

    private fun tap(tag: String, first: () -> Unit = {}) {
        val tap = checkNotNull(compose.onNode(hasTestTag(tag)).fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action)
        compose.runOnUiThread { first(); tap() }
        compose.waitForIdle()
    }

    /** A write this host does not hear about: the review generation moves, nothing signals. */
    private fun moveGeneration(epoch: String) {
        val stored = checkNotNull(store.peopleReview(epoch))
        checkNotNull(store.commitPeopleReview(epoch, stored.generation, stored.clusters, stored.names, stored.hidden))
    }

    private fun refusals() = ShadowLog.getLogsForTag("ATLAS_REVIEW").map { it.msg }
        .filter { it.startsWith("ATLAS_REVIEW refused ") }

    private fun names(epoch: String) = checkNotNull(store.peopleReview(epoch)).names.values.toList()

    private fun aRefusedNameIsSavedOnTheNextTap(epoch: String, line: String, name: String = "Ada") {
        wait("a message") { messages.current != null }
        assertEquals("People was updating. Nothing was changed. Try again.", messages.current!!.text)
        assertEquals("nothing was written", emptyList<String>(), names(epoch))
        assertEquals("one line, without the name", 1, refusals().size)
        assertTrue(refusals().single(), refusals().single().startsWith(line))
        assertTrue(refusals().single(), name !in refusals().single())
        wait("the page is live again") { ready() }
        assertEquals("the name does not have to be typed again", name,
            compose.onNode(hasTestTag("atlas-group-name")).fetchSemanticsNode()
                .config[SemanticsProperties.EditableText].text)
        tap("atlas-group-create-person")
        waitForPerson()
        assertEquals(listOf(name), names(epoch))
        assertEquals("no other refusal", 1, refusals().size)
    }

    @Test fun aTapOnAReplacedSnapshotSaysWhyAndReloads() {
        val epoch = openPage()
        create("Ada") {
            moveGeneration(epoch)
            host.reviewState(epoch) // another screen reads the new one just before the tap lands
        }
        aRefusedNameIsSavedOnTheNextTap(epoch,
            "ATLAS_REVIEW refused action=NameCluster reason=generation where=screen")
    }

    /** Done pressed twice: the second press is the same wish, not a refusal. */
    @Test fun aSecondDoneSendsNothingAndSaysNothing() {
        val epoch = openPage()
        compose.onNode(hasTestTag("atlas-group-name"))
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Ada")) }
        compose.waitForIdle()
        val done = checkNotNull(compose.onNode(hasTestTag("atlas-group-name")).fetchSemanticsNode()
            .config[SemanticsActions.OnImeAction].action)
        compose.runOnUiThread { done(); done() }
        waitForPerson()
        assertEquals(listOf("Ada"), names(epoch))
        assertEquals("nothing was refused", emptyList<String>(), refusals())
        assertEquals("and nothing says so", null, messages.current)
    }

    /** A running scan changes People after every batch; naming the group elsewhere takes it away. */
    @Test fun theFacesPageStaysOpenWhilePeopleChangesAndClosesWithItsGroup() {
        val epoch = openPage()
        fun open() = compose.onAllNodes(hasTestTag("atlas-all-faces-page")).fetchSemanticsNodes().isNotEmpty()
        fun reload(what: String, change: () -> Unit) {
            val before = host.changes.value
            change()
            assertTrue(host.changes.value > before)
            wait(what) { !open() || ready() }
        }
        compose.onNode(hasText("See all faces")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNode(hasTestTag("atlas-all-faces-tile-1")).performSemanticsAction(SemanticsActions.OnClick)
        wait("the large picture of both faces is asked for") { synchronized(large) { large.size } == 2 }
        reload("a change elsewhere") { host.setHiddenMedia(setOf("synthetic/1")) }
        assertTrue(open())
        compose.onNode(hasTestTag("atlas-all-faces-tile-1")).assertIsSelected()
        assertEquals("the large pictures are kept", 2, synchronized(large) { large.size })

        val review = checkNotNull(host.reviewState(epoch))
        reload("the group gets a name") {
            assertTrue(host.review(PeopleClusterReviewCommand(review, PeopleReviewAction.NameCluster(
                review.clusters.unknownClusters.single().id, PersonKey("synthetic-ada"), "Ada"))))
        }
        wait("its page closes") { !open() }
        waitForPerson()
    }

    /** "Add to Bea" compares the page with the live one before it even knows whom to add to. */
    @Test fun addingToSomeoneOnAReplacedSnapshotSaysWhyAndReloads() {
        val epoch = openPage(bea = true)
        fun add(first: () -> Unit = {}) {
            val tag = "atlas-group-1-destination"
            tap("$tag-toggle-search")
            compose.onNode(hasTestTag("$tag-search"))
                .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Bea")) }
            compose.waitForIdle()
            tap("$tag-option-1")
            tap("$tag-assign")
            tap("$tag-confirm", first)
        }
        add { moveGeneration(epoch); host.reviewState(epoch) }
        wait("a message") { messages.current != null }
        assertEquals(listOf("ATLAS_REVIEW refused action=ChooseDestination reason=generation where=screen"),
            refusals())
        wait("the page is live again") { ready() }
        add()
        wait("the next one is saved") {
            checkNotNull(store.peopleReview(epoch)).clusters.unknownClusters.isEmpty()
        }
        assertEquals(1, refusals().size)
    }

    @Test fun aWriteTheStoreRefusesSaysWhyAndReloads() {
        val epoch = openPage()
        create("Ada") { moveGeneration(epoch) }
        aRefusedNameIsSavedOnTheNextTap(epoch, "ATLAS_REVIEW refused action=NameCluster " +
            "reason=generation where=host code=COMMIT_STALE detail=Store rejected")
    }

    /** Every drop of the live snapshot reaches an open page, also when only a reader noticed. */
    @Test fun aSnapshotReplacedByAnotherReaderReloadsThePage() {
        val epoch = openPage()
        val first = host.reviewState(epoch)
        val signals = host.changes.value
        assertSame("reading the current one again is silent", first, host.reviewState(epoch))
        assertEquals(signals, host.changes.value)

        moveGeneration(epoch)
        assertEquals("the store does not signal", signals, host.changes.value)
        assertNotSame(first, host.reviewState(epoch))
        assertEquals("one signal", signals + 1, host.changes.value)
        wait("the page is live again") { ready() }
        create("Ada")
        wait("the first tap is saved") { names(epoch) == listOf("Ada") }
        assertEquals(emptyList<String>(), refusals())
    }

    /** A signalled change is not signalled a second time by its first reader. */
    @Test fun aSignalledChangeIsNotRepeated() {
        val epoch = openPage()
        val signals = host.changes.value
        moveGeneration(epoch)
        host.setHiddenMedia(setOf("synthetic/1")) // any signal: the open page loads again by itself
        wait("the page read the new snapshot") {
            host.liveReview(epoch)?.sourceGeneration == "$epoch|" + store.peopleReviewGeneration(epoch)
        }
        assertEquals(signals + 1, host.changes.value)
    }

    @Test fun aRefusedFaceDecisionSaysWhy() {
        val epoch = openPage()
        val gone = NativeFaceReviewCommand(epoch, "0".repeat(32), DetectionReviewChoice.NOT_A_FACE)
        val refused = checkNotNull(host.decideOrRefuse(gone))
        assertEquals("STALE_SNAPSHOT", refused.code)
        assertEquals("SCOPE_REPLACED",
            host.decideOrRefuse(gone.copy(permissionEpoch = "another-epoch"))!!.code)
        assertEquals(listOf("stale-snapshot", "epoch"),
            refusals().map { it.substringAfter("reason=").substringBefore(' ') })
        assertTrue("no face ID in the log", refusals().none { "0".repeat(32) in it })
        val face = host.reviewPage("gallery-1")!!.queue.candidates.first().key.nativeFaceUid
        assertTrue(host.decide(NativeFaceReviewCommand(epoch, face, DetectionReviewChoice.LATER)))
        assertEquals(2, refusals().size)
    }
}
