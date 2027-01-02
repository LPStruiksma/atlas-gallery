package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasResultClearance
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.LocalAtlasResultClearance
import nl.atlas.gallery.featuredesign.reportsResultCards
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.NativePersonAlbum
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.OpenWindows
import nl.atlas.gallery.testkit.awaitStoreReaders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val STOCK = File("../docs/design/org-live/photos")

@Composable
private fun Stock(name: String) = Image(BitmapFactory.decodeFile(File(STOCK, "$name.jpg").path).asImageBitmap(),
    null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)

private fun person(key: String, name: String) = NativePersonAlbum(PersonKey(key), name, emptyList(), emptyList())

/** ONE-14A (#1898): how the two pages look, and that their buttons are always in sight. Stock photos, invented names. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonNamePageJvmTest {
    @get:Rule val compose = createComposeRule()

    @Composable
    private fun Name(original: String = "Mila", typed: String = original, people: List<NativePersonAlbum> =
        listOf(person("milan", "Milan"), person("camila", "Camila Jansen"))) = PersonNamePage(
        draft = PersonNameDraft(original).apply { text = typed },
        face = { Stock("mila-sun") }, suggestions = { people }, portrait = { Stock("sanne") },
        onDismiss = {}, onSave = {}, onPick = {}, count = { if (it.name == "Milan") "40 photos" else "1,208 photos" })

    @Composable
    private fun SameName(here: String? = "Mila", typed: Boolean = true, other: String = "Sanne") = PersonSameNamePage(
        here = PersonSide(here ?: "Unnamed group", "128 photos") { Stock("mila-sun") }, named = here != null,
        other = PersonSide(other, "1,204 photos") { Stock("sanne") },
        onBack = {}, onMerge = {}, onCancel = {}, onKeepBoth = if (typed) ({}) else null)

    /** The cursor of a focused field never rests here, so the clock is moved by hand. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun render(name: String, vararg inSight: String, scales: List<Float> = listOf(1f, 2f), slab: Int = 88,
        content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        var look by mutableStateOf(false to scales.first())
        compose.setContent {
            val (dark, scale) = look
            AtlasGalleryTheme(dark = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale),
                    LocalAtlasBottomChrome provides slab.dp, content = content)
            }
        }
        for (scale in scales) for (dark in listOf(false, true)) {
            compose.runOnUiThread { look = dark to scale; Snapshot.sendApplyNotifications() }
            compose.mainClock.advanceTimeBy(400)
            val window = compose.onRoot().getBoundsInRoot()
            for (tag in inSight) {
                compose.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                assertTrue("$tag at $scale stands above the slab",
                    compose.onNodeWithTag(tag).getBoundsInRoot().bottom <= window.bottom - slab.dp)
            }
            val file = File(JVM_SCREENSHOT_DIR, "person-1898-$name-${(scale * 100).toInt()}-${if (dark) "dark" else "light"}.png")
            check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
            captureScreenRoboImage(file.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
            assertTrue("${file.name} written", file.length() > 0)
        }
    }

    private val naming = arrayOf("atlas-person-name-save", "atlas-person-name-cancel")
    private val question = arrayOf("atlas-person-merge-confirm", "atlas-person-merge-cancel")

    /** As high as a keyboard of the S24+: the page must keep its buttons above it. */
    @Test fun aNameAboveTheKeyboard() = render("name", *naming, slab = 310) { Name() }
    @Test fun aLongNameAboveTheKeyboard() =
        render("long-name", *naming, slab = 310) { Name("Anne Marie van den Berg-Jansen") }
    @Test fun aNewName() = render("new-name", *naming, scales = listOf(1f)) { Name("", people = emptyList()) }
    @Test fun aNameSomebodyHas() = render("same-name", *question, "atlas-person-keep-both") { SameName() }
    @Test fun aNewNameSomebodyHas() =
        render("same-name-new", *question, "atlas-person-keep-both", scales = listOf(1f)) { SameName(here = null) }
    @Test fun aLongNameSomebodyHas() = render("same-name-long", *question, "atlas-person-keep-both", scales = listOf(2f)) {
        SameName("Anne Marie van den Berg", other = "Wilhelmina-Alexandra van der Linden")
    }
    @Test fun aPersonPickedToMergeWith() = render("merge-with", *question, scales = listOf(1f)) { SameName(typed = false) }

    @Config(sdk = [35], qualifiers = "w780dp-h360dp-land-480dpi")
    @Test fun aNameOnItsSide() = render("name-side", *naming, scales = listOf(1f), slab = 190) { Name() }
    @Config(sdk = [35], qualifiers = "w780dp-h360dp-land-480dpi")
    @Test fun aNameSomebodyHasOnItsSide() =
        render("same-name-side", *question, "atlas-person-keep-both", scales = listOf(1f, 2f)) { SameName() }

    /** "No longer named Mila" is still up when the name is tapped again: it lay on Save and took its tap. */
    @Test fun aResultCardDoesNotLieOnTheButtons() {
        val clearance = AtlasResultClearance()
        var saved = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            AtlasGalleryTheme { CompositionLocalProvider(LocalAtlasResultClearance provides clearance) {
                Box(Modifier.fillMaxSize()) {
                    PersonNamePage(PersonNameDraft("Mila").apply { text = "Milla" }, {}, { emptyList() }, {}, {}, { saved++ }, {})
                    Box(Modifier.align(Alignment.BottomCenter).reportsResultCards(clearance)) {
                        Box(Modifier.fillMaxWidth().height(64.dp).testTag("card").clickable {})
                    }
                }
            } }
        }
        compose.mainClock.advanceTimeBy(400)
        val card = compose.onNodeWithTag("card").getBoundsInRoot()
        naming.forEach { assertTrue(it, compose.onNodeWithTag(it).getBoundsInRoot().bottom <= card.top) }
        compose.onNodeWithTag("atlas-person-name-save").performClick()
        compose.mainClock.advanceTimeBy(100)
        assertEquals(1, saved)
    }

    @Test fun theQuestionSaysWhatEachAnswerDoes() {
        var look by mutableStateOf(0)
        compose.setContent {
            AtlasGalleryTheme {
                when (look) { 0 -> SameName(); 1 -> SameName(here = null); 2 -> SameName(typed = false); else -> SameName(here = null, typed = false) }
            }
        }
        for ((at, words) in listOf(
            listOf("There’s already a person called Sanne", "Merge with Sanne", "Rename and keep both"),
            listOf("There’s already a person called Sanne", "Add to Sanne", "Create another Sanne"),
            listOf("Merge with Sanne?", "Merge with Sanne", "Mila and Sanne will become one person."),
            listOf("Add to Sanne?", "Add to Sanne", "These photos will be added to Sanne.")
        ).withIndex()) {
            compose.runOnIdle { look = at }
            words.forEach { compose.onNodeWithText(it).assertExists() }
        }
    }
}

/** ONE-14A (#1898): naming on a real person page, from tap to store. Synthetic rows only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonNamingJvmTest {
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
        store = store, photoGrantCurrent = { true }, photoGrantToken = { "synthetic-full-grant" }, optInMemory = memory,
        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
        readerFor = { FaceFrameReader { _, _ -> error("no scan in this test") } },
        power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
        scheduler = object : PeopleScanScheduling {
            override fun start() = Unit
            override fun next() = Unit
            override fun later() = Unit
            override fun cancel() = Unit
        })
    private val sanne = PersonKey("synthetic-sanne")
    private var request by mutableStateOf<NativePersonAlbumRequest?>(null)
    private lateinit var people: PeopleHomeSummary
    private lateinit var epoch: String
    private lateinit var screen: OpenWindows

    @After fun cleanup() {
        request = null
        if (::screen.isInitialized) { screen.settle(); screen.close() }
        awaitStoreReaders()
        host.pause()
        PeopleScanWorkRuntime.clear()
        store.close()
    }

    private fun photo(id: Long) = FaceVisibleMedia(
        uri = "content://media/external_primary/images/media/$id", volumeName = "external_primary", isVideo = false,
        id = id, providerVersion = "synthetic-provider", generationModified = 10 + id, sizeBytes = 1_000L + id,
        modifiedAtSeconds = 1_700_000_000L + id, editorRevision = 0L, widthPixels = 480, heightPixels = 480,
        orientationDegrees = 0)

    private fun review() = requireNotNull(host.reviewState(epoch))
    private fun names() = review().names.values.sorted()

    /** Two faces on three photos each: one is Sanne, the page opens on the other. */
    private fun open(name: String?) {
        host.start("gallery-1", (1L..6L).map(::photo))
        epoch = requireNotNull(store.activeEpoch())
        var photo = 0
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            val side = photo++ / 3
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == side) 1f else 0f }), SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        val groups = review().clusters.unknownClusters
        assertEquals(2, groups.size)
        assertTrue(host.review(PeopleClusterReviewCommand(review(), PeopleReviewAction.NameCluster(groups[0].id, sanne, "Sanne"))))
        val key = PersonKey("synthetic-here")
        if (name != null) assertTrue(host.review(PeopleClusterReviewCommand(review(),
            PeopleReviewAction.NameCluster(groups[1].id, key, name))))
        request = NativePersonAlbumRequest(
            if (name == null) PersonPageTarget.Unnamed(groups[1].id) else PersonPageTarget.Named(key), name.orEmpty())
        people = PeopleHomeSummary(epoch, "synthetic", mapOf(sanne to PeopleHomePerson("Sanne", 3,
            groups[0].members.first().localHex, mediaCount = 3)), emptyList())
        screen = OpenWindows(page)
        wait("the page") { screen.find("atlas-person-name") != null && host.liveReview(epoch) != null }
    }

    private val page: @Composable () -> Unit = {
        AtlasGalleryTheme(dark = true) {
            request?.let { opened ->
                NativePersonAlbumRoute(host, "gallery-1", opened, people, emptyList(), rememberLazyGridState(), 1L,
                    onBack = { request = null }, onOpen = { _, _ -> }, onRetarget = { request = it })
            }
        }
    }

    private fun wait(what: String, done: () -> Boolean) {
        repeat(200) {
            screen.settle(100)
            if (done()) return
            Thread.sleep(25)
        }
        throw AssertionError("still waiting for $what; on screen: ${screen.nodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }}")
    }

    private fun says(words: String) = screen.nodes().any { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == words } == true
    }

    @Test fun theHeadlineItselfIsTheFieldAndSaveRenames() {
        open("Mila")
        screen.click("atlas-person-name")
        assertEquals("Mila", screen.text(FIELD))
        assertEquals(TextRange(0, 4), screen.selection(FIELD))
        assertTrue(screen.focused(FIELD))
        assertNull("the page under it is out of reach", screen.find("atlas-person-page"))
        screen.type(FIELD, "Zoë")
        screen.done(FIELD)
        wait("the new name") { names() == listOf("Sanne", "Zoë") && says("Zoë") }
        assertNull(screen.find(FIELD))
    }

    @Test fun cancelAndBackLeaveTheNameAlone() {
        open("Mila")
        for (way in listOf("atlas-person-name-cancel", "atlas-person-task-back")) {
            screen.click("atlas-person-name")
            assertEquals("nothing is left of the last time", "Mila", screen.text(FIELD))
            screen.type(FIELD, "Zoë")
            screen.click(way)
            assertNull(screen.find(FIELD))
        }
        assertEquals(listOf("Mila", "Sanne"), names())
    }

    @Test fun aTurnedPhoneKeepsWhatWasTyped() {
        open("Mila")
        screen.click("atlas-person-name")
        screen.type(FIELD, "Zoëtje")
        screen.select(FIELD, TextRange(3))
        screen.recreate(page)
        wait("the field") { screen.find(FIELD) != null }
        assertEquals("Zoëtje", screen.text(FIELD))
        assertEquals(TextRange(3), screen.selection(FIELD))
    }

    @Test fun aNameSomebodyHasAsksAndBackKeepsIt() {
        open("Mila")
        screen.click("atlas-person-name")
        screen.type(FIELD, "sanne")
        screen.done(FIELD)
        wait("the question") { screen.find(QUESTION) != null }
        assertEquals("nothing happened by itself", listOf("Mila", "Sanne"), names())
        assertTrue(says("There’s already a person called Sanne"))
        assertTrue(says("3 photos"))
        screen.recreate(page)
        wait("the question after a turn") { screen.find(QUESTION) != null }
        screen.click("atlas-person-task-back")
        assertEquals("sanne", screen.text(FIELD))
        screen.done(FIELD)
        screen.click("atlas-person-merge-cancel")
        assertNull(screen.find(QUESTION))
        assertNull(screen.find(FIELD))
        assertEquals(listOf("Mila", "Sanne"), names())
    }

    @Test fun renameAndKeepBothLeavesTwoPeopleWithOneName() {
        open("Mila")
        screen.click("atlas-person-name")
        screen.type(FIELD, "Sanne")
        screen.done(FIELD)
        screen.click("atlas-person-keep-both")
        wait("two of them") { names() == listOf("Sanne", "Sanne") }
        assertEquals(2, review().clusters.reviews.confirmed.values.toSet().size)
    }

    @Test fun mergeMakesThemOne() {
        open("Mila")
        screen.click("atlas-person-name")
        screen.type(FIELD, "San")
        screen.click("atlas-person-name-suggestion")
        screen.click("atlas-person-merge-confirm")
        wait("one person") { names() == listOf("Sanne") }
        wait("their page") { request?.person == sanne && says("Sanne") }
    }

    /** "Named Mila" with its Undo is still up when the question comes: it lay on Cancel and took its tap. */
    @Test fun theResultOfTheFirstNameDoesNotLieOnTheQuestion() {
        open(null)
        screen.click("atlas-person-name")
        screen.type(FIELD, "Mila")
        screen.done(FIELD)
        wait("the result") { request?.person != null && screen.find("atlas-selection-result") != null }
        screen.click("atlas-person-name")
        screen.type(FIELD, "Sanne")
        screen.done(FIELD)
        val card = screen.node("atlas-selection-result").boundsInRoot
        val cancel = screen.node("atlas-person-merge-cancel").boundsInRoot
        assertTrue("Cancel $cancel stands above the result $card", cancel.bottom <= card.top)
        screen.click("atlas-person-merge-cancel")
        assertNull(screen.find(QUESTION))
    }

    @Test fun anUnnamedGroupIsAddedOrGetsItsOwnPerson() {
        open(null)
        screen.click("atlas-person-name")
        assertEquals("", screen.text(FIELD))
        screen.type(FIELD, "Sanne")
        screen.done(FIELD)
        assertTrue(says("Add to Sanne"))
        screen.click("atlas-person-keep-both")
        wait("another Sanne") { names() == listOf("Sanne", "Sanne") }
        wait("their page") { request?.person != null && request?.person != sanne }
    }

    /** What the question says about the other person is never old. */
    @Test fun theQuestionGoesBackToTheNameWhenTheOtherPersonIsRenamed() {
        open("Mila")
        screen.click("atlas-person-name")
        screen.type(FIELD, "Sanne")
        screen.done(FIELD)
        assertNotNull(screen.find(QUESTION))
        assertTrue(host.review(PeopleClusterReviewCommand(review(), PeopleReviewAction.RenamePerson(sanne, "Else"))))
        wait("the name again") { screen.find(QUESTION) == null && screen.find(FIELD) != null }
        assertEquals("Sanne", screen.text(FIELD))
        screen.done(FIELD)
        wait("a free name") { names() == listOf("Else", "Sanne") }
    }

    private companion object {
        const val FIELD = "atlas-person-name-field"
        const val QUESTION = "atlas-person-merge-dialog"
    }
}
