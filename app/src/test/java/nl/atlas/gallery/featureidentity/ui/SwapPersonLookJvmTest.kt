package nl.atlas.gallery.featureidentity.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureaiedit.provider.EditImage
import nl.atlas.gallery.featureidentity.engine.FaceBox
import nl.atlas.gallery.featureidentity.engine.FacePoint
import nl.atlas.gallery.featureidentity.engine.FakeIdentityEditEngine
import nl.atlas.gallery.featureidentity.engine.FakeIdentityEngineConfig
import nl.atlas.gallery.featureidentity.engine.IdentityCandidate
import nl.atlas.gallery.featureidentity.engine.IdentityFailureKind
import nl.atlas.gallery.featureidentity.engine.IdentityReferenceSet
import nl.atlas.gallery.featureaiedit.provider.ImageFormat
import nl.atlas.gallery.featureidentity.engine.TargetFace
import nl.atlas.gallery.featureidentity.target.TargetFaceSelection
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.parseSearchDatePhrase
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #796: every page and state of Swap person in the Editorial look, and the walks between them.
 * Stock photos, invented names, [FakeIdentityEditEngine].
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SwapPersonLookJvmTest {
    /** A stock photo and where its faces are, as parts of its width and height. */
    private class Stock(val file: String, vararg val faces: List<Double>)

    private val stock = listOf(
        Stock("noor", listOf(.32, .15, .78, .72)), Stock("mila", listOf(.38, .20, .76, .56)),
        Stock("daan", listOf(.36, .24, .68, .50)), Stock("lotte", listOf(.36, .30, .60, .48)),
        Stock("camera", listOf(.38, .10, .68, .62)), Stock("sanne", listOf(.05, .15, .60, .60)),
        Stock("mumdad", listOf(.50, .35, .68, .50), listOf(.82, .33, .98, .47)))

    private fun bytes(name: String) = javaClass.getResourceAsStream("/people/$name.jpg")!!.use { it.readBytes() }

    /** 60 photos over some days; photos 1 to 7 are the stock people, again and again. */
    private val pictures = List(60) { i ->
        val folder = listOf("DCIM/Camera/", "Pictures/Lisbon/", "Pictures/Garden/")[i % 3]
        FakePicture("IMG_796_$i.jpg", folder, 1_790_000_000_000L - i / 9 * 86_400_000L - i * 60_000L,
            file = { bytes(stock[i % stock.size].file) })
    }
    private val library = FakeMediaLibrary(pictures)
    private val folder = TemporaryFolder()
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(folder).around(compose)

    private val photos = HashMap<String, EditImage>()
    private fun photo(name: String) = photos.getOrPut(name) {
        val file = folder.newFile("$name.jpg").apply { writeBytes(bytes(name)) }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        EditImage(file.path, size.outWidth, size.outHeight, ImageFormat.JPEG)
    }
    private fun boxes(s: Stock, image: EditImage = photo(s.file)) = s.faces.map { (l, t, r, b) ->
        FaceBox((l * image.width).toInt(), (t * image.height).toInt(), (r * image.width).toInt(), (b * image.height).toInt())
    }
    private fun target(box: FaceBox) = TargetFace(box, listOf(.32f to .42f, .68f to .42f, .5f to .55f, .38f to .68f, .62f to .68f)
        .map { (x, y) -> FacePoint(box.left + box.width * x, box.top + box.height * y) })

    /** The photo being changed has its pixels with it: the fake engine draws its versions from them. */
    private fun source(name: String): EditImage {
        val full = bytes(name).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        val small = Bitmap.createScaledBitmap(full, 390, 390 * full.height / full.width, true)
        val pixels = IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }
        return EditImage("synthetic://796/$name", small.width, small.height, ImageFormat.PNG, pixels.toList())
    }

    private val names = listOf("Noor", "Mila", "Daan", "Lotte", "Ada", "Sanne", "Joris", "Femke", "Grace", "Ilse", "Kim",
        "Maarten Alexander", "Hanna", "Eli")

    private val records by lazy { pictures.mapIndexed { i, p ->
        val image = photo(stock[i % stock.size].file)
        MediaRecord(id = i + 1L, uri = "content://media/external_primary/images/media/${i + 1}", name = p.name,
            relativePath = p.folder, sizeBytes = 1_000L + i * 7 % 60, takenAtMillis = p.takenAtMillis, isVideo = false,
            volumeName = "external_primary", widthPixels = image.width, heightPixels = image.height)
    } }

    private inner class Host(
        val count: Int = 7,
        val selection: TargetFaceSelection? = null,
        val setup: SwapSetupStatus = SwapSetupStatus.Ready,
        val tooFew: Boolean = false,
        val notReady: Boolean = false,
        val downloadOk: Boolean = true,
        val used: Int = 8,
        /** The library cannot be read until this is taken away. */
        var unreadable: Exception? = null,
        /** How many of the photos there are now. */
        var photos: Int = 60
    ) : SwapPersonHost {
        lateinit var faces: List<TargetFace>
        val added = ArrayList<Int>()
        val forgotten = ArrayList<String>()
        private fun face(i: Int) = stock[i % stock.size].let { SwapFace(photo(it.file), boxes(it)[0]) }
        private val everyone = List(count) { i ->
            val looks = listOf(SwapLook("cur", "Current")) + if (i == 2) listOf(SwapLook("gl", "Glasses")) else emptyList()
            SwapPersonChoice("%032x".format(i + 1), names[i], 200 - i * 9, null, looks, if (i == 6) null else face(i))
        }
        override fun people() = everyone
        override fun references(profileId: String, lookId: String?) =
            if (tooFew) SwapReferences.TooFew(2) else if (notReady) SwapReferences.PeopleNotReady
            else SwapReferences.Ready(IdentityReferenceSet(profileId, lookId, List(4) {
                EditImage("synthetic://796/$profileId/$lookId/$it", 64, 64, ImageFormat.PNG) }))
        override fun findFaces() = selection ?: TargetFaceSelection.Auto(faces[0])
        override fun usableFaces() = faces
        override fun setupStatus() = setup
        override fun download(onProgress: (Float) -> Unit): Boolean { onProgress(.45f); return downloadOk }
        override fun photosToPick(): SwapPhotoCatalogue {
            unreadable?.let { throw it }
            return SwapPhotoCatalogue(records.take(photos)) { record ->
                stock[(record.id.toInt() - 1) % stock.size].let { SwapPickPhoto(record.uri, photo(it.file), boxes(it), record) }
            }
        }
        override fun personPhotoUris(profileId: String) =
            (1..60 step stock.size).mapTo(HashSet()) { "content://media/external_primary/images/media/$it" }
        override fun matchFace(photo: SwapPickPhoto, chosen: List<Pair<SwapPickPhoto, FaceBox>>): Int? = null
        override fun createProfile(faces: List<Pair<SwapPickPhoto, FaceBox>>, name: String?) =
            SwapPersonChoice("%032x".format(99), name, faces.size, 0, listOf(SwapLook("cur", "Current")), face(0))
        override fun addReferences(profileId: String, faces: List<Pair<SwapPickPhoto, FaceBox>>) { added += faces.size }
        override fun referencePhotos(profileId: String) = List(used) { SwapReferencePhoto("ref$it", face(it)) }
        override fun removeReference(profileId: String, referenceId: String) {}
        override fun forget(profileId: String) { forgotten += profileId }
        override fun markUsed(profileId: String) {}
    }

    private class Saver(val outcome: SwapSaveOutcome?) : SwapPersonSaver {
        override fun save(candidate: IdentityCandidate, profileId: String, variantId: String?, refinementParent: String?,
                          acknowledgement: nl.atlas.gallery.featureaiedit.save.AiEditSaveChallenge?,
                          done: (SwapSaveOutcome) -> Unit) { outcome?.let(done) }
    }

    /** One flow with its work in a queue that the test runs by hand. */
    private inner class Flow(val host: Host, photo: String = "mila", config: FakeIdentityEngineConfig = FakeIdentityEngineConfig(),
                             save: SwapSaveOutcome? = SwapSaveOutcome.Saved("content://synthetic/796")) {
        val image = source(photo)
        var state by mutableStateOf(SwapPersonUiState())
        val queue = ArrayDeque<Runnable>()
        val machine: SwapPersonMachine
        init {
            host.faces = boxes(stock.first { it.file == photo }, image).map(::target)
            machine = SwapPersonMachine(host, FakeIdentityEditEngine(config), image, folder.newFolder(), Saver(save),
                FolderVersionKeeper(folder.newFolder()), worker = { queue.addLast(it) }, main = { it.run() },
                onState = { state = it }, sessionSeed = { 7L })
            machine.start()
            drain()
        }
        fun drain(until: () -> Boolean = { false }) { while (queue.isNotEmpty() && !until()) queue.removeFirst().run() }
        fun pick(person: Int = 0) { machine.pickPerson(state.listedPeople[person]); drain() }
    }

    private var flow by mutableStateOf<Flow?>(null)
    private var dark by mutableStateOf(false)
    private var font by mutableStateOf(1f)
    private var shown = false
    private var search by mutableStateOf(SwapChooserSearch.None)
    /** How much of the page's height something else has, in dp, as the keyboard takes it. */
    private var taken by mutableStateOf(0)

    private fun show(next: Flow, drive: Flow.() -> Unit = {}): Flow {
        if (!shown) {
            shown = true
            compose.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, font)) {
                    AtlasGalleryTheme(dark = dark) {
                        CompositionLocalProvider(LocalSwapChooserSearch provides search) {
                            Box(Modifier.padding(bottom = taken.dp)) {
                                flow?.let { f -> key(f) { SwapPersonFlow(f.state, f.image, f.machine, onFinished = {}, onView = {}) } }
                            }
                        }
                    }
                }
            }
        }
        compose.runOnIdle { next.drive(); flow = next }
        frames(3)
        return next
    }

    private fun act(block: Flow.() -> Unit) { compose.runOnIdle { flow!!.block(); flow!!.drain() }; frames(3) }
    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }
    private fun exists(what: SemanticsMatcher) = compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()
    private fun exists(tag: String) = exists(hasTestTag(tag))
    private fun waitFor(what: String, reached: () -> Boolean) {
        val until = System.nanoTime() + 30_000_000_000L
        while (!reached()) {
            if (System.nanoTime() > until)
                throw AssertionError("not reached: $what\n" + compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE))
            frames(1)
        }
    }
    private fun tap(tag: String) {
        waitFor(tag) { exists(tag) }
        compose.onNodeWithTag(tag).performClick()
        act { }
    }

    private fun back() { compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }; act { } }

    private fun shot(name: String) {
        frames(40)
        val file = File(JVM_SCREENSHOT_DIR, "swap796-$name.png")
        file.delete()
        compose.onAllNodes(isRoot()).onLast()
            .captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.path, file.exists())
    }

    private fun everyLook(name: String) {
        for ((label, night, size) in listOf(Triple("dark", true, 1f), Triple("large", false, 2f), Triple("light", false, 1f))) {
            compose.runOnIdle { dark = night; font = size }
            shot("$name-$label")
        }
    }

    @Test fun choosingThePerson() {
        show(Flow(Host(count = 14)))
        everyLook("people")
        show(Flow(Host())) { machine.pickPerson(state.listedPeople[1]) }
        everyLook("people-busy")
        show(Flow(Host(tooFew = true))) { pick() }
        everyLook("people-too-few")
        show(Flow(Host(notReady = true))) { pick() }
        everyLook("people-not-ready")
        show(Flow(Host(count = 0)))
        everyLook("people-none")
    }

    @Test fun gettingReady() {
        show(Flow(Host(setup = SwapSetupStatus.Needed(120)))) { pick() }
        everyLook("setup")
        show(Flow(Host(setup = SwapSetupStatus.Needed(120), downloadOk = false))) { pick(); machine.download(); drain() }
        everyLook("setup-failed")
    }

    @Test fun whichFaceIsChanged() {
        val ask = Flow(Host(selection = TargetFaceSelection.Ask(boxes(stock.last(), source("mumdad")).map(::target))), "mumdad")
        show(ask) { pick() }
        everyLook("target")
        show(Flow(Host(selection = TargetFaceSelection.NoFace))) { pick() }
        everyLook("target-none")
        val small = boxes(stock.last(), source("mumdad")).map(::target)[1]
        show(Flow(Host(selection = TargetFaceSelection.TooSmall(small)), "mumdad")) { pick() }
        everyLook("target-small")
    }

    @Test fun theStudio() {
        show(Flow(Host())) { pick(2) }
        everyLook("studio")
        tap("swap-menu")
        everyLook("studio-more")
        back()
        assertFalse("Back closes the sheet", exists("swap-menu-sheet"))
        assertTrue("and stays in the studio", exists("swap-studio"))
        tap("swap-menu")
        tap("swap-change-person")
        assertFalse(exists("swap-menu-sheet"))
        assertTrue("a choice closes the sheet", exists("swap-person-sheet"))
        act { machine.close(); machine.openCompareAll() }
        everyLook("compare")
        act { machine.closeOverlay(); machine.split(state.versions[1].key) }
        everyLook("split")
        act { machine.closeOverlay(); machine.close() }
        everyLook("discard")
        show(Flow(Host(), config = FakeIdentityEngineConfig(failOnCall = (0..3).associateWith { IdentityFailureKind.UNKNOWN }))) { pick() }
        everyLook("studio-failed")
        show(Flow(Host())) { pick(); machine.save(); drain() }
        everyLook("studio-saved")
    }

    @Test fun thePhotosOfAPerson() {
        show(Flow(Host())) { pick(); machine.openPhotosUsed(); drain() }
        everyLook("used")
        act { machine.askForget() }
        everyLook("forget")
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        everyLook("choose-none")
        show(Flow(Host())) { pick(); machine.openPhotosUsed(); machine.choosePhotos(state.person!!.profileId); drain() }
        act { listOf(0, 1, 7, 8).forEach { machine.togglePick(state.pick!!.photos[it]); drain() } }
        everyLook("choose")
        act { machine.togglePick(state.pick!!.photos[6]) }
        everyLook("which-face")
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        act { listOf(0, 1, 7, 8).forEach { machine.togglePick(state.pick!!.photos[it]); drain() }; machine.pickNext(); machine.nameChanged("Noor") }
        everyLook("name")
    }

    private fun mediaTile(number: Int) = hasTestTag("atlas-timeline-media-$number") and hasAnyAncestor(hasTestTag("swap-choose-grid"))
    private fun tapOn(what: SemanticsMatcher) {
        waitFor(what.description) { exists(what) }
        compose.onAllNodes(what).onFirst().performClick()
        act { }
    }
    private fun numberOn(tile: SemanticsMatcher): String? {
        waitFor(tile.description) { exists(tile) }
        val sphere = compose.onAllNodes(hasText("", substring = true) and hasAnyAncestor(hasTestTag("atlas-selection-sphere")) and
            hasAnyAncestor(tile), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
        return sphere?.config?.get(SemanticsProperties.Text)?.single()?.text
    }
    private fun says(tag: String, words: String) = exists(hasTestTag(tag) and hasText(words, substring = true))

    /** Choosing from an album: Back goes album, albums, out; the places keep what is chosen. */
    @Test fun anAlbumInTheChooser() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        assertTrue(says("swap-choose-count", "0 chosen, at least 3"))
        tapOn(mediaTile(1))
        assertTrue(says("swap-choose-count", "1 chosen"))
        tap("swap-choose-albums-tab")
        everyLook("choose-albums")
        tapOn(hasText("Lisbon"))
        waitFor("the album") { exists(mediaTile(2)) }
        assertFalse("only this album", exists(mediaTile(1)))
        everyLook("choose-album")
        tapOn(mediaTile(2))
        assertTrue(says("swap-choose-count", "2 chosen"))
        back()
        waitFor("the albums") { exists(hasText("Garden")) }
        assertFalse(exists("swap-choose-grid"))
        tap("swap-choose-photos-tab")
        waitFor("all photos") { exists(mediaTile(1)) }
        back()
        assertTrue("Back asks first: two are chosen", exists(hasText("Discard 2 chosen photos?")))
        everyLook("choose-leave")
        tap("swap-choose-keep")
        assertFalse(exists("swap-choose-leave-dialog"))
        assertTrue(says("swap-choose-count", "2 chosen"))
        back()
        tap("swap-choose-discard")
        assertFalse("and leaves the chooser", exists("swap-choose-sheet"))
        assertTrue(exists("swap-person-sheet"))
    }

    /** "Which one is …?" and the name lie over the chooser: an open album is still open afterwards. */
    @Test fun theChooserWaitsUnderAQuestion() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        tap("swap-choose-albums-tab")
        tapOn(hasText("Camera"))
        waitFor("the album") { exists(mediaTile(7)) }
        tapOn(mediaTile(7)) // Two faces.
        assertTrue(exists("swap-which-face"))
        assertFalse("the chooser is not read out under the question", exists("swap-choose-sheet"))
        back()
        assertFalse(exists("swap-which-face"))
        assertTrue("the album is still open", exists("swap-choose-album-back"))
        listOf(1, 4, 10).forEach { tapOn(mediaTile(it)) }
        tap("swap-choose-next")
        assertTrue(exists("swap-name-field"))
        back()
        assertTrue("and after the name", exists("swap-choose-album-back"))
        assertTrue(says("swap-choose-count", "3 chosen, up to 12"))
    }

    /** At twelve the line says what to do, and a thirteenth is not taken. */
    @Test fun twelveIsTheMost() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        act { records.map(state.pick!!.photos::pick).filter { it.faces.size == 1 }.take(12).forEach { machine.togglePick(it); drain() } }
        assertTrue(says("swap-choose-count", "12 chosen. Remove one to choose another."))
        act { machine.togglePick(records.map(state.pick!!.photos::pick).filter { it.faces.size == 1 }[12]) }
        assertEquals(12, flow!!.state.pick!!.chosen.size)
        // Every chosen photo says which one it was: 1 to 12, and nothing on photo 7, which has two faces.
        assertEquals((1..6).map { "$it" }, (1..6).map { numberOn(mediaTile(it)) })
        assertEquals(listOf(null, "7"), listOf(numberOn(mediaTile(7)), numberOn(mediaTile(8))))
        everyLook("choose-twelve")
    }

    @Test fun forgettingAsksFirst() {
        val host = Host()
        show(Flow(host)) { pick(); machine.openPhotosUsed(); drain() }
        tap("swap-forget")
        assertTrue(exists(hasText("Your saved photos stay.")))
        assertTrue(host.forgotten.isEmpty())
        tap("swap-forget-confirm")
        assertEquals(1, host.forgotten.size)
        assertFalse(exists("swap-forget-dialog"))
    }

    /** The numbers follow the order of choosing, and close up when one goes. */
    @Test fun theNumbersFollowTheOrderOfChoosing() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        listOf(4, 1, 3).forEach { tapOn(mediaTile(it)) }
        assertEquals(listOf("2", null, "3", "1"), (1..4).map { numberOn(mediaTile(it)) })
        everyLook("choose-order")
        tapOn(mediaTile(4))
        assertEquals(listOf("1", null, "2", null), (1..4).map { numberOn(mediaTile(it)) })
    }

    /** "This face is small" waits for its answer: neither a finger nor TalkBack can choose the face past it. */
    @Test fun aSmallFaceWaitsForItsAnswer() {
        val both = boxes(stock.last(), source("mumdad")).map(::target)
        show(Flow(Host(selection = TargetFaceSelection.Ask(both)), "mumdad")) { pick() }
        val face = compose.onNodeWithTag("swap-target-face-1").fetchSemanticsNode().boundsInRoot.center
        show(Flow(Host(selection = TargetFaceSelection.TooSmall(both[1])), "mumdad")) { pick() }
        assertFalse("no face to choose for TalkBack", exists("swap-target-face-0"))
        // The photo stands higher here, without a headline: try the whole column above and below the face.
        for (up in listOf(0f, 40f, 80f, 120f, 160f)) {
            compose.onNodeWithTag("swap-target-screen").performTouchInput { click(Offset(face.x, face.y - up)) }
            act { }
        }
        assertTrue(exists("swap-face-small"))
        assertEquals(SwapStage.TARGET, flow!!.state.stage)
        assertTrue(flow!!.state.versions.isEmpty())
        tap("swap-face-small-primary")
        assertEquals(4, flow!!.state.ready.size)
    }

    /** Words that find nobody say so, and one tap brings everybody back. */
    @Test fun aPersonSearchThatFindsNobody() {
        show(Flow(Host(count = 14)))
        compose.onNodeWithTag("swap-person-search").performTextInput("zz")
        act { }
        assertTrue(says("swap-person-no-match", "No people match “zz”"))
        assertFalse(exists("swap-person-tile"))
        everyLook("people-no-match")
        tap("swap-person-search-clear")
        assertFalse(exists("swap-person-no-match"))
        assertTrue(exists("swap-person-tile"))
    }

    /** A search for photos that finds nothing keeps what is chosen, and gives the photos back when it is cleared. */
    @Test fun aPhotoSearchThatFindsNothing() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        listOf(4, 1).forEach { tapOn(mediaTile(it)) }
        tap("atlas-search-expand")
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("zzz")
        waitFor("the line that says so") { exists("atlas-search-no-match") }
        assertTrue(exists(hasText("No photos match “zzz”")))
        assertFalse("said once", exists("atlas-timeline-empty"))
        assertTrue(says("swap-choose-count", "2 chosen"))
        everyLook("choose-no-match")
        tap("atlas-search-clear")
        waitFor("the photos") { exists(mediaTile(1)) }
        assertEquals("2", numberOn(mediaTile(1)))
        assertTrue("the field waits for other words", exists("atlas-scoped-search-field"))
    }

    private fun type(words: String) {
        if (!exists("atlas-scoped-search-field")) tap("atlas-search-expand")
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput(words)
    }
    private val theirs = (2..60 step stock.size).mapTo(HashSet()) { "content://media/external_primary/images/media/$it" }
    private fun withMila() = SwapChooserSearch(emptyList(), ScopedNamedPeople(listOf(SearchPerson("mila", "Mila")),
        { key -> theirs.takeIf { key == "mila" } }), null, 1L, "synthetic")

    /** #1202: somebody else than the person whose photos these will be, found by name as everywhere in Atlas. */
    @Test fun aSearchForSomebodyElse() {
        search = withMila()
        show(Flow(Host())) { pick(); machine.choosePhotos(state.person!!.profileId); drain() }
        waitFor("the person's own photos first") { exists("swap-choose-person-strip") }
        tapOn(mediaTile(4))
        type("Mi")
        tapOn(hasTestTag("atlas-scoped-suggestion") and hasText("Mila", substring = true))
        waitFor("only Mila's photos") { exists(mediaTile(2)) && exists(mediaTile(9)) && !exists(mediaTile(1)) }
        assertFalse("not the other person's photos above them", exists("swap-choose-person-strip"))
        everyLook("choose-somebody-else")
        tapOn(mediaTile(9))
        assertTrue("the choice went along", says("swap-choose-count", "2 chosen"))
        assertEquals("2", numberOn(mediaTile(9)))
    }

    /** #1202: the Search key reads a name among the words as that person. */
    @Test fun theSearchKeyKnowsTheName() {
        search = withMila()
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        type("Mila")
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        waitFor("only Mila's photos") { exists(mediaTile(2)) && exists(mediaTile(9)) && !exists(mediaTile(1)) }
    }

    /** #1202: words and dates find what the shared search of Atlas finds, in the order of the page. */
    @Test fun wordsAndDatesAsEverywhere() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        fun finds(what: String, expected: List<MediaRecord>) {
            val ids = expected.map { it.id.toInt() }
            assertTrue("$what finds some: $ids", ids.size in 1 until records.size)
            waitFor("$what: $ids") { firstTiles(4) == ids.take(4) }
            if (ids.size < 12) assertEquals(what, ids, firstTiles(records.size))
        }
        for (words in listOf("garden", "IMG_796_1")) {
            if (exists("atlas-scoped-search-field")) compose.onNodeWithTag("atlas-scoped-search-field").performTextClearance()
            type(words)
            finds(words, scopedMediaMatches(records, records, emptyList(), words))
        }
        // A day becomes a chip, and words narrow it further.
        val day = java.time.Instant.ofEpochMilli(records[20].takenAtMillis).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        val onThatDay = LocalSearchFacets(dateWindow = parseSearchDatePhrase(day, System.currentTimeMillis())!!.window)
        compose.onNodeWithTag("atlas-scoped-search-field").performTextClearance()
        type(day)
        tapOn(hasTestTag("atlas-scoped-date-suggestion"))
        finds(day, scopedMediaMatches(records, records, emptyList(), "", facets = onThatDay))
        everyLook("choose-date")
        type("garden")
        finds("garden on $day", scopedMediaMatches(records, records, emptyList(), "garden", facets = onThatDay))
    }

    /** #1202: a search that is opened far down shows what it found right under the field. */
    @Test fun aSearchFromFarDown() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        repeat(8) {
            compose.onNodeWithTag("swap-choose-grid").performTouchInput {
                swipe(Offset(centerX, bottom - 200f), Offset(centerX, bottom - 1100f), 300)
            }
            act { }
        }
        assertFalse(exists(mediaTile(1)))
        val there = firstTiles(1)
        type("IMG_796_17")
        waitFor("only that photo") { firstTiles(9) == listOf(18) }
        everyLook("choose-search-far-down")
        val field = compose.onNodeWithTag("atlas-scoped-search-field").fetchSemanticsNode().boundsInRoot
        val tile = compose.onNode(mediaTile(18)).fetchSemanticsNode().boundsInRoot
        assertTrue("right under the field: $field $tile", tile.top - field.bottom < 330f)
        assertTrue("as wide as before: $tile", tile.width > 250f)
        back()
        waitFor("the photos where they were") { !exists("atlas-scoped-search-field") && firstTiles(1) == there }
    }

    /** How many photos the page puts side by side, by its own words, and how wide photo [number] is. */
    private fun columnsAndWidth(number: Int): Pair<String, Int> {
        val grid = compose.onNode(hasTestTag("atlas-timeline-grid") and hasAnyAncestor(hasTestTag("swap-choose-grid"))).fetchSemanticsNode()
        return grid.config[SemanticsProperties.StateDescription] to compose.onNode(mediaTile(number)).fetchSemanticsNode().size.width
    }

    /** #2722: the keyboard leaves a box that is wider than high. The window still stands, so the photos stay as they are. */
    @Test fun theKeyboardLeavesThePhotosAsTheyAre() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        tapOn(mediaTile(1))
        type("IMG_796_1")
        waitFor("what was found") { firstTiles(2) == listOf(2, 11) }
        val before = columnsAndWidth(2)
        assertEquals("4 columns", before.first)
        val keyboard = 340
        for (height in listOf(60, 180, 300, keyboard, 200, 0)) {
            compose.runOnIdle { taken = height }
            waitFor("the photos with $height dp taken") { exists(mediaTile(2)) }
            assertEquals("with $height dp taken", before, columnsAndWidth(2))
            if (height == keyboard) {
                val page = compose.onNodeWithTag("swap-choose-grid").fetchSemanticsNode().size
                assertTrue("not wider than high: $page", page.width > page.height)
                everyLook("choose-keyboard")
            }
        }
    }

    /** #1202: a search in an open album stays in that album, and the album list and Pictures have their own. */
    @Test fun aSearchInsideAnAlbum() {
        search = withMila()
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        tap("swap-choose-albums-tab")
        tapOn(hasText("Lisbon"))
        waitFor("the album") { exists(mediaTile(2)) && exists(mediaTile(5)) }
        type("Mil")
        tapOn(hasTestTag("atlas-scoped-suggestion") and hasText("Mila", substring = true))
        // Photos 2, 5, 8 … are in Lisbon; 2, 9, 16, 23 … are Mila's.
        waitFor("Mila in Lisbon") { exists(mediaTile(2)) && exists(mediaTile(23)) && !exists(mediaTile(5)) }
        assertFalse(exists(mediaTile(9)))
        everyLook("choose-album-search")
        tap("swap-choose-photos-tab")
        waitFor("all photos") { exists(mediaTile(1)) && exists(mediaTile(5)) }
    }

    private fun firstTiles(count: Int) = compose.onAllNodes(SemanticsMatcher("photos") {
        it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
    } and hasAnyAncestor(hasTestTag("swap-choose-grid"))).fetchSemanticsNodes()
        .sortedWith(compareBy({ it.boundsInRoot.top }, { it.boundsInRoot.left })).take(count)
        .map { it.config[SemanticsProperties.TestTag].substringAfterLast('-').toInt() }

    /** #1202: the order line orders the photos themselves, and the choice keeps its numbers. */
    @Test fun anotherOrder() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        listOf(3, 1).forEach { tapOn(mediaTile(it)) }
        assertEquals(listOf(1, 2, 3), firstTiles(3))
        tap("atlas-photos-sort-direction")
        waitFor("oldest first") { firstTiles(3) == listOf(60, 59, 58) }
        tap("atlas-photos-sort")
        everyLook("choose-order-menu")
        tap("atlas-media-sort-file_name")
        // Numbers in names count as numbers: IMG_796_0, _1, _2, as in every other list of Atlas.
        waitFor("by name") { firstTiles(3) == listOf(1, 2, 3) }
        assertTrue(says("swap-choose-count", "2 chosen"))
    }

    /** #1202: loading, a library that cannot be read, and trying again. */
    @Test fun theLibraryCannotBeRead() {
        val host = Host(unreadable = IllegalStateException("Synthetic library failure"))
        show(Flow(host)) { machine.choosePhotos() }
        everyLook("choose-loading")
        act { }
        assertTrue(exists(hasText("Your photos couldn't be loaded")))
        assertTrue("with the whole record", says("swap-choose-message", "java.lang.IllegalStateException: Synthetic library failure"))
        everyLook("choose-failed")
        host.unreadable = null
        tapOn(hasText("Try again"))
        waitFor("the photos") { exists(mediaTile(1)) }
        assertFalse(exists("swap-choose-message"))
    }

    @Test fun nothingToChooseFrom() {
        show(Flow(Host(photos = 0))) { machine.choosePhotos(); drain() }
        assertTrue(exists(hasText("No photos to choose from")))
        everyLook("choose-empty")
    }

    @Test fun aPhotoWithoutAFace() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        tapOn(mediaTile(1))
        act { machine.togglePick(state.pick!!.photos[1].copy(faces = emptyList())) }
        assertTrue(says("swap-choose-message", "No clear face in this photo. Try another one."))
        assertTrue(says("swap-choose-count", "1 chosen"))
        assertEquals(null, numberOn(mediaTile(2)))
        everyLook("choose-no-face")
    }

    /** #1202: the library changes under an open chooser: the search, the words and the choice stay. */
    @Test fun theLibraryChangesMeanwhile() {
        val host = Host()
        show(Flow(host)) { machine.libraryIs(1, 1, 1); machine.choosePhotos(); drain() }
        listOf(1, 3).forEach { tapOn(mediaTile(it)) }
        type("Garden")
        waitFor("only the garden") { exists(mediaTile(3)) && !exists(mediaTile(1)) }
        host.photos = 30
        act { machine.libraryIs(2, 1, 1) }
        waitFor("the garden of now") { exists(mediaTile(3)) && !exists(mediaTile(60)) }
        assertTrue(exists(hasTestTag("atlas-scoped-search-field") and hasText("Garden")))
        assertTrue(says("swap-choose-count", "2 chosen"))
        host.photos = 2
        act { machine.libraryIs(3, 2, 1) }
        waitFor("no garden any more") { !exists(mediaTile(3)) && exists("atlas-search-no-match") }
        assertTrue("photo 3 is not there to choose", says("swap-choose-count", "1 chosen"))
    }

    /** A question about one photo comes back to the same words and the same place in the photos. */
    @Test fun theSearchAndThePlaceWaitUnderAQuestion() {
        show(Flow(Host())) { machine.choosePhotos(); drain() }
        tap("atlas-search-expand")
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput("Camera")
        waitFor("only the camera's photos") { !exists(mediaTile(2)) && exists(mediaTile(1)) }
        // Photo 49 has two faces and lies far down.
        var drags = 0
        while (!exists(mediaTile(49)) && drags++ < 10) {
            compose.onNodeWithTag("swap-choose-grid").performTouchInput {
                swipe(Offset(centerX, bottom - 200f), Offset(centerX, bottom - 900f), 400)
            }
            act { }
        }
        val before = compose.onAllNodes(mediaTile(49)).onFirst().fetchSemanticsNode().boundsInRoot
        tapOn(mediaTile(49))
        assertTrue(exists("swap-which-face"))
        everyLook("which-face-from-search")
        back()
        assertFalse(exists("swap-which-face"))
        assertEquals("the same place", before, compose.onAllNodes(mediaTile(49)).onFirst().fetchSemanticsNode().boundsInRoot)
        assertTrue("the same words", exists(hasTestTag("atlas-scoped-search-field") and hasText("Camera")))
        assertFalse(exists(mediaTile(2)))
    }

    /** While versions are made one arc climbs; with animations removed it rests, and a choice is made at once. */
    @Test fun workInHand() {
        val resolver = compose.activity.contentResolver
        fun animations(scale: Float) = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
        val before = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        animations(1f)
        fun making() = show(Flow(Host(), save = null)) { machine.pickPerson(state.listedPeople[2]); drain { state.ready.size == 1 } }
        // With its own clock: a test that advances by itself stops everything that goes round.
        compose.mainClock.autoAdvance = false
        making()
        assertTrue(says("swap-making", "Making 4 versions…"))
        assertTrue(exists("swap-making-arc"))
        assertTrue("the arc climbs", picture("swap-making-arc").let { first -> frames(20); !first.sameAs(picture("swap-making-arc")) })
        compose.mainClock.autoAdvance = true
        everyLook("making")
        try {
            animations(0f)
            compose.mainClock.autoAdvance = false
            making()
            assertTrue("the arc rests", picture("swap-making-arc").let { first -> frames(20); first.sameAs(picture("swap-making-arc")) })
            compose.mainClock.autoAdvance = true
            act { }
            compose.onNodeWithTag("swap-tile-3").performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            val lifted = compose.onNodeWithTag("swap-tile-3").fetchSemanticsNode().boundsInRoot.width
            frames(20)
            assertEquals("no growing", lifted, compose.onNodeWithTag("swap-tile-3").fetchSemanticsNode().boundsInRoot.width)
            assertEquals("one sphere, on the chosen version", 1, compose.onAllNodes(hasTestTag("atlas-selection-sphere") and
                hasAnyAncestor(hasTestTag("swap-tile-3")), useUnmergedTree = true).fetchSemanticsNodes().size)
        } finally {
            animations(before)
        }
    }

    private fun picture(tag: String): Bitmap {
        val file = File(folder.newFolder(), "picture.png")
        compose.onNodeWithTag(tag, useUnmergedTree = true)
            .captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        return BitmapFactory.decodeFile(file.path)
    }
}
