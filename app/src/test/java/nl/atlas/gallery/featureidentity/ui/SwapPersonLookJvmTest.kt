package nl.atlas.gallery.featureidentity.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.Density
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

    private inner class Host(
        val count: Int = 7,
        val selection: TargetFaceSelection? = null,
        val setup: SwapSetupStatus = SwapSetupStatus.Ready,
        val tooFew: Boolean = false,
        val notReady: Boolean = false,
        val downloadOk: Boolean = true,
        val used: Int = 8,
        val media: Boolean = true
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
        override fun photosToPick() = pictures.mapIndexed { i, p ->
            val s = stock[i % stock.size]
            val id = "content://media/external_primary/images/media/${i + 1}"
            SwapPickPhoto(id, photo(s.file), boxes(s), if (!media) null else MediaRecord(id = i + 1L, uri = id, name = p.name,
                relativePath = p.folder, sizeBytes = 1_000L + i, takenAtMillis = p.takenAtMillis, isVideo = false,
                volumeName = "external_primary", widthPixels = photo(s.file).width, heightPixels = photo(s.file).height))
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

    private fun show(next: Flow, drive: Flow.() -> Unit = {}): Flow {
        if (!shown) {
            shown = true
            compose.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, font)) {
                    AtlasGalleryTheme(dark = dark) {
                        flow?.let { f -> key(f) { SwapPersonFlow(f.state, f.image, f.machine, onFinished = {}, onView = {}) } }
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
        assertFalse("Back leaves the chooser", exists("swap-choose-sheet"))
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
        act { state.pick!!.photos.filter { it.faces.size == 1 }.take(12).forEach { machine.togglePick(it); drain() } }
        assertTrue(says("swap-choose-count", "12 chosen. Remove one to choose another."))
        act { machine.togglePick(state.pick!!.photos.filter { it.faces.size == 1 }[12]) }
        assertEquals(12, flow!!.state.pick!!.chosen.size)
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
}
