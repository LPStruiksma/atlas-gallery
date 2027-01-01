package nl.atlas.gallery

import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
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
import nl.atlas.gallery.featurepeopleui.PEOPLE_MIN_GROUP_FACES
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedFacePageCursor
import nl.atlas.gallery.testkit.awaitStoreReaders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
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
        photoGrantCurrent = {
            if (Looper.myLooper() != Looper.getMainLooper()) reading.get().await()
            granted
        },
        photoGrantToken = { token },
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

    @Volatile private var granted = true

    /** Everything the page reads off the main thread waits for this one. */
    private val reading = AtomicReference(CountDownLatch(0))

    /** Names full access; null: hand-picked photos. */
    @Volatile private var token: String? = "synthetic-full-grant"

    /** The library publication the app shows. Every new photo makes another. */
    private var gallery by mutableStateOf("gallery-1")

    private var shown by mutableStateOf(true)
    private val lastVisit = ReviewDisplay()

    @After fun cleanup() {
        reading.get().countDown()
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
     * [group] photos of one synthetic face, scanned and grouped, with New faces open on them.
     * [bea]: also three photos of a second face, already named Bea.
     */
    private fun openPage(bea: Boolean = false, group: Int = 3): String {
        host.start("gallery-1", (1L..(if (bea) group + 3L else group.toLong())).map(::photo))
        val epoch = requireNotNull(store.activeEpoch())
        var scanned = 0
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            val face = if (scanned++ < group) 0 else 1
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
            AtlasGalleryTheme(dark = true) {
                CompositionLocalProvider(LocalReviewDisplay provides lastVisit) {
                    if (shown) PeopleReviewRoute(host, gallery, onClose = {})
                }
            }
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
        // A tap on another face takes back a picture that was not asked for yet: first the first one.
        wait("the large picture of the first face is asked for") { synchronized(large) { large.size } == 1 }
        wait("the faces are there") {
            compose.onAllNodes(hasTestTag("atlas-all-faces-tile-1")).fetchSemanticsNodes().isNotEmpty()
        }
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

    /** #2526: a running scan signals several times per batch, mostly about nothing on this page. */
    @Test fun theButtonsStayAsTheyAreWhileTheGroupsOnThePageAreTheLiveOnes() {
        val epoch = openPage()
        compose.onNode(hasTestTag("atlas-group-name"))
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Ada")) }
        compose.waitForIdle()
        fun signal() {
            val before = host.changes.value
            compose.runOnUiThread { host.resume() }
            compose.waitForIdle()
            assertTrue(host.changes.value > before)
        }
        repeat(3) {
            reading.set(CountDownLatch(1))
            signal()
            assertTrue("grey while the page is read again", ready())
            compose.onNode(hasTestTag("atlas-group-create-person")).assertIsEnabled()
            reading.get().countDown()
            compose.waitForIdle()
        }
        // And a tap in the middle of it counts.
        reading.set(CountDownLatch(1))
        signal()
        tap("atlas-group-create-person")
        reading.get().countDown()
        waitForPerson()
        assertEquals(listOf("Ada"), names(epoch))
        assertEquals("nothing was refused", emptyList<String>(), refusals())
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

    /** #2349: a crash record never says that a review is held which a failed reload let go of. */
    @Test fun aReloadThatFailsLeavesNoCountOfTheReviewItDropped() {
        val epoch = openPage(bea = true)
        val named = checkNotNull(host.reviewState(epoch))
        assertEquals("the faces and the one answer", listOf(6, 1), listOf(PeopleHeld.faces, PeopleHeld.undoSteps))
        assertEquals(listOf(6, 1), listOf(named.clusters.faceCount, named.undoHistory.size))
        shown = false
        compose.waitForIdle()
        awaitStoreReaders()

        moveGeneration(epoch)
        store.writableDatabase.execSQL("ALTER TABLE people_birth_dates RENAME TO birth_dates_away")
        assertThrows(SQLiteException::class.java) { host.reviewState(epoch) }
        assertEquals("nothing is held", listOf(0, 0), listOf(PeopleHeld.faces, PeopleHeld.undoSteps))

        store.writableDatabase.execSQL("ALTER TABLE birth_dates_away RENAME TO people_birth_dates")
        checkNotNull(host.reviewState(epoch))
        assertEquals("read again, without Undo", listOf(6, 0), listOf(PeopleHeld.faces, PeopleHeld.undoSteps))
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

    // What the person typed (#1898).

    private val page get() = compose.onNodeWithTag("atlas-unknown-face-review-screen")

    /** The name field highest on screen: that of the group the list stands at. */
    private fun field() = compose.onAllNodesWithTag("atlas-group-name").let { all ->
        all[all.fetchSemanticsNodes().withIndex().minBy { it.value.positionInRoot.y }.index]
    }

    private fun typed(field: SemanticsNodeInteraction = field()) =
        field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun type(name: String) {
        field().performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(name)) }
        compose.waitForIdle()
    }

    private fun click(words: String) {
        compose.onNode(hasText(words)).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun unnamed(epoch: String) = checkNotNull(host.reviewState(epoch)).clusters.unknownClusters

    /**
     * "Sam" typed for eight faces, then the faces at [tiles] (from 1) are someone else: Sam stays
     * with the others, and Create gives the name to exactly those.
     */
    private fun assertTheNameStaysWithTheOthers(vararg tiles: Int) {
        val epoch = openPage(group = 8)
        val all = unnamed(epoch).single().members
        val apart = tiles.map { all[it - 1] }.toSet()
        type("Sam")
        click("Some faces are different")
        for (tile in tiles) tap("atlas-group-1-destination-face-$tile")
        click("Separate selected faces")
        wait("two groups") { unnamed(epoch).size == 2 && ready() }
        if (apart.size < PEOPLE_MIN_GROUP_FACES) page.performScrollToNode(hasTestTag("atlas-people-show-small-groups"))
            .also { tap("atlas-people-show-small-groups") }
        val groups = unnamed(epoch)
        val names = groups.mapIndexed { i, group ->
            page.performScrollToIndex(2 * i + 1)
            compose.waitForIdle()
            val card = hasTestTag("atlas-unknown-identity-group") and
                hasAnyDescendant(hasTestTag("atlas-group-${i + 1}-destination-toggle-search"))
            (group.members.toSet() == apart) to typed(
                compose.onNode(hasTestTag("atlas-group-name") and hasAnyAncestor(card)))
        }
        assertEquals("faces ${tiles.toList()} of eight taken out", mapOf(true to "", false to "Sam"), names.toMap())

        page.performScrollToIndex(2 * groups.indexOfFirst { it.members.toSet() != apart } + 1)
        compose.waitForIdle()
        compose.onAllNodes(hasTestTag("atlas-group-create-person") and isEnabled())
            .assertCountEquals(1)[0].performSemanticsAction(SemanticsActions.OnClick)
        wait("the person is there") { names(epoch) == listOf("Sam") && ready() }
        assertEquals("only the separated faces have no name", apart, unnamed(epoch).single().members.toSet())
    }

    @Test fun aNameStaysWithTheOthersWhenTheFirstFaceIsSomeoneElse() = assertTheNameStaysWithTheOthers(1)
    @Test fun aNameStaysWithTheOthersWhenAnotherFaceIsSomeoneElse() = assertTheNameStaysWithTheOthers(5)
    @Test fun aNameStaysWithTheOthersWhenThreeFacesAreSomeoneElse() = assertTheNameStaysWithTheOthers(1, 2, 3)
    @Test fun aNameStaysWithTheOthersWhenMostFacesAreSomeoneElse() = assertTheNameStaysWithTheOthers(1, 2, 3, 4, 6)

    /** The app shows [to] at once; People follows it a moment later. [check] holds at every step. */
    private fun publish(to: String, photos: Int, check: () -> Unit) {
        compose.runOnIdle { gallery = to }
        compose.waitForIdle()
        check()
        host.onGalleryPublication(to) { (1L..photos).map(::photo) }
        compose.waitForIdle()
        check()
        wait("People follows $to") { ready() }
        check()
    }

    /** Every photo that arrives is another library and another catalogue of faces. */
    @Test fun aNewPhotoKeepsTheTypedNameThePlaceAndTheFacesPage() {
        val first = openPage()
        type("Ada")
        page.performScrollToIndex(1)
        compose.waitForIdle()
        val field = field().fetchSemanticsNode()
        val group = unnamed(first).single().members
        val stays = {
            val now = field().fetchSemanticsNode()
            assertEquals("Ada", typed())
            assertEquals("the same field, so the cursor and the keyboard stay", field.id, now.id)
            assertEquals("the page stays where it was", field.positionInRoot.y, now.positionInRoot.y, 1f)
        }
        publish("gallery-2", photos = 4, stays)
        val second = checkNotNull(host.publishedAvatarEpoch("gallery-2"))
        assertNotEquals("another catalogue", first, second)
        assertEquals(group, unnamed(second).single().members)

        page.performScrollToIndex(0)
        click("See all faces")
        tap("atlas-all-faces-tile-1")
        publish("gallery-3", photos = 5) { compose.onNodeWithTag("atlas-all-faces-tile-1").assertIsSelected() }
        tap("atlas-all-faces-back")
        assertEquals("Ada", typed())
        tap("atlas-group-create-person")
        waitForPerson()
        assertEquals(listOf("Ada"), names(checkNotNull(host.publishedAvatarEpoch("gallery-3"))))
        assertEquals("no tap was refused", emptyList<String>(), refusals())
    }

    /** "More unknown faces" and then a new photo: the place in the list is one in the next catalogue too. */
    @Test fun theNextPageIsFoundInTheNextCatalogue() {
        val first = openPage()
        val all = host.reviewPage("gallery-1")!!.queue.candidates
        val after = IndexedFacePageCursor(first, all[0].key.canonicalMediaKey, all[0].key.ordinal)
        assertEquals(all.drop(1).map { it.key.nativeFaceUid },
            host.reviewPage("gallery-1", after)!!.queue.candidates.map { it.key.nativeFaceUid })
        publish("gallery-2", photos = 4) {}
        assertEquals(all.drop(1).map { it.key.nativeFaceUid },
            host.reviewPage("gallery-2", after)!!.queue.candidates.map { it.key.nativeFaceUid })
    }

    /** [change] is another photo access: New faces starts with nothing of the last one. */
    private fun assertStartsWithNothing(change: () -> Unit) {
        openPage()
        type("Ada")
        click("See all faces")
        change()
        wait("New faces is there again") { ready() }
        compose.onAllNodesWithTag("atlas-all-faces-page").assertCountEquals(0)
        assertEquals("", typed())
        assertEquals("at the top", 0f, page.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value(), 0f)
    }

    @Test fun anotherPhotoAccessStartsWithNothing() = assertStartsWithNothing {
        token = "synthetic-other-grant"
        publish("gallery-2", photos = 4) {}
    }

    /** Taken away and given back, it is the same access to Android, but not to the person. */
    @Test fun photoAccessGivenBackStartsWithNothing() = assertStartsWithNothing {
        granted = false
        host.onGalleryPublication("gallery-2") { error("no photos without access") }
        compose.waitForIdle()
        compose.onAllNodesWithTag("atlas-group-name").assertCountEquals(0)
        granted = true
        host.start("gallery-1", (1L..3L).map(::photo))
    }

    /** The same with ATLAS in the background: nothing was drawn while the access was gone. */
    @Test fun photoAccessGivenBackUnseenStartsWithNothing() = assertStartsWithNothing {
        compose.runOnUiThread {
            granted = false
            host.onGalleryPublication("gallery-2") { error("no photos without access") }
            granted = true
            host.start("gallery-1", (1L..3L).map(::photo))
        }
    }

    /** With hand-picked photos nothing tells another choice from a new photo, so nothing is kept. */
    @Test fun anotherChoiceOfPhotosStartsWithNothing() {
        token = null
        assertStartsWithNothing { publish("gallery-2", photos = 4) {} }
    }

    // The page opened again (#2486).

    private fun faces(tag: String = "atlas-face-crop") =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size
    private var drawn = 0

    /** As [publish], with the page closed. */
    private fun publishUnseen(to: String) {
        compose.runOnIdle { gallery = to }
        host.onGalleryPublication(to) { (1L..4L).map(::photo) }
        wait("People follows $to") { host.publishedAvatarEpoch(to) != null }
    }

    /** Closes the page with its faces drawn, and opens it again while nothing can be read from disk. */
    private fun openAgain(between: () -> Unit = {}) {
        openPage()
        wait("the faces are drawn") { faces() >= 3 && faces("atlas-face-crop-unavailable") == 0 }
        drawn = faces()
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        assertEquals(0, faces())
        between()
        reading.set(CountDownLatch(1))
        compose.runOnIdle { shown = true }
        compose.waitForIdle()
    }

    @Test fun thePageOpensAgainWithItsFacesDrawn() {
        openAgain()
        assertEquals("faces before anything was read", drawn, faces())
        reading.get().countDown()
        wait("it can be used") { ready() }
        assertEquals(drawn, faces())
    }

    @Test fun aNewPhotoMeanwhileDoesNotTakeTheFacesAway() {
        openAgain { publishUnseen("gallery-2") }
        assertEquals("faces before anything was read", drawn, faces())
        assertFalse("only to look at until it was read again", ready())
        reading.get().countDown()
        wait("it can be used") { ready() }
        assertEquals(drawn, faces())
    }

    private fun assertOpensWithout(change: () -> Unit) {
        openAgain(change)
        assertEquals("faces of the old photo access", 0, faces())
        assertEquals("groups of the old photo access", 0,
            compose.onAllNodesWithTag("atlas-group-name").fetchSemanticsNodes().size)
    }

    @Test fun anotherPhotoAccessMeanwhileTakesThemAway() = assertOpensWithout {
        token = "synthetic-narrower-grant"
        publishUnseen("gallery-2")
    }

    @Test fun lostPhotoAccessTakesThemAway() = assertOpensWithout { granted = false }

    @Test fun peopleTurnedOffTakesThemAway() = assertOpensWithout { host.revoke() }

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
