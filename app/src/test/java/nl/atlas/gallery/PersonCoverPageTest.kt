package nl.atlas.gallery

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.personPageFacts
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.awaitStoreReaders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

/** ONE-14A (#1898): what a pick on the Cover photo page does and keeps. Synthetic faces only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PersonCoverPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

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
    @Volatile private var granted = true
    @Volatile private var token = "synthetic-full-grant"
    private val store = FaceIndexStore(RuntimeEnvironment.getApplication())
    private val host = PeopleDiscoveryHost(
        store = store,
        photoGrantCurrent = { granted },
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
        })

    @After fun cleanup() {
        compose.activityRule.scenario.onActivity { it.setContent { } }
        compose.waitForIdle()
        awaitStoreReaders()
        host.pause()
        PeopleScanWorkRuntime.clear()
        store.close()
    }

    private val faces = List(6) { NativeFaceObservationId("%032x".format(0xabc000 + it)) }

    @Test fun aPickIsOnlyAChoiceUntilUseAsCoverPhoto() {
        val saved = mutableListOf<NativeFaceObservationId>()
        var dismissed = 0
        compose.setContent {
            PersonCoverPage(faces, faces[1].localHex, { Box(Modifier.fillMaxSize()) },
                onChoose = { saved += it }, onAutomatic = null, onDismiss = { dismissed++ })
        }
        compose.onNodeWithTag("atlas-person-cover-save").assertIsNotEnabled()
        compose.onNodeWithTag("atlas-person-cover-choice-3").performClick()
        compose.onNodeWithTag("atlas-person-cover-save").assertIsEnabled()
        compose.onNodeWithTag("atlas-person-cover-cancel").performClick()
        compose.runOnIdle {
            assertEquals("Cancel saves nothing", emptyList<NativeFaceObservationId>(), saved)
            assertEquals(1, dismissed)
        }
        compose.onNodeWithTag("atlas-person-cover-save").performClick()
        compose.runOnIdle { assertEquals(listOf(faces[3]), saved) }
    }

    /** TalkBack hears which face a tile is and whether it is the chosen one. */
    @Test fun everyTileSaysItsNumberAndWhetherItIsChosen() {
        compose.setContent {
            PersonCoverPage(faces, faces[1].localHex, { Box(Modifier.fillMaxSize()) }, {}, null, {})
        }
        for (i in faces.indices) compose.onNodeWithTag("atlas-person-cover-choice-$i")
            .assertContentDescriptionEquals("Face ${i + 1} of 6")
            .let { if (i == 1) it.assertIsSelected() else it.assertIsNotSelected() }
        compose.onNodeWithTag("atlas-person-cover-choice-3").performClick()
        compose.onNodeWithTag("atlas-person-cover-choice-3").assertIsSelected()
        compose.onNodeWithTag("atlas-person-cover-choice-1").assertIsNotSelected()
    }

    /** The saved cover is read again after a rotation, so it is not there yet at first. */
    @Test fun aPickIsRestoredByPlaceAndOnlyOnTheSameFaces() {
        var registry by mutableStateOf(SaveableStateRegistry(null) { true })
        var shown by mutableStateOf(faces)
        var cover by mutableStateOf<String?>(faces[1].localHex)
        var visible by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                if (visible) PersonCoverPage(shown, cover, { Box(Modifier.fillMaxSize()) }, {}, null, {})
            }
        }
        compose.onNodeWithTag("atlas-person-cover-choice-3").performClick()
        val saved = compose.runOnIdle { registry.performSave() }
        for (face in faces) assertFalse("no face id in the saved state: $saved", face.localHex in saved.toString())

        fun restoreOn(list: List<NativeFaceObservationId>) {
            compose.runOnIdle { visible = false }
            compose.runOnIdle {
                registry = SaveableStateRegistry(saved) { true }; shown = list; cover = null; visible = true
            }
        }
        restoreOn(faces)
        compose.onNodeWithTag("atlas-person-cover-save").assertIsEnabled()
        compose.runOnIdle { cover = faces[1].localHex }
        compose.onNodeWithTag("atlas-person-cover-save").assertIsEnabled()
        restoreOn(faces.drop(1))
        compose.onNodeWithTag("atlas-person-cover-save").assertIsNotEnabled()
    }

    private val ada = PersonKey("synthetic-ada")
    private var request by mutableStateOf(NativePersonAlbumRequest(ada, "Ada"))
    private var closed = false
    private var people by mutableStateOf<PeopleHomeSummary?>(null)

    /** The library publication the app shows. Every new photo makes another. */
    private var gallery by mutableStateOf("gallery-1")

    private fun attach() = compose.activityRule.scenario.onActivity { activity ->
        activity.setContent {
            AtlasGalleryTheme(dark = true) {
                NativePersonAlbumRoute(host, gallery, request, people, emptyList(),
                    rememberLazyGridState(), 1L, onBack = {}, onOpen = { _, _ -> },
                    onRetarget = { request = it }, keepWhileRefreshing = true, onGone = { closed = true })
            }
        }
    }

    /** The header moves to the photo grid once the photos are read; a menu opened before that closes with it. */
    private fun openCoverPage() {
        waitFor("atlas-person-portrait-edit")
        compose.waitUntil("the person's photos are read", 20_000) { !shows("atlas-person-loading") }
        assertFalse("the page does not open by itself", shows("atlas-person-cover-grid"))
        waitFor("atlas-header-more")
        compose.onNodeWithTag("atlas-header-more").performClick()
        waitFor("atlas-person-change-picture")
        compose.onNodeWithTag("atlas-person-change-picture").performClick()
        waitFor("atlas-person-cover-choice-2")
        compose.onNodeWithTag("atlas-person-cover-save").assertIsNotEnabled()
    }

    private fun nameAda(): String {
        val epoch = scanOneFace()
        val review = requireNotNull(host.reviewState(epoch))
        assertTrue(host.review(PeopleClusterReviewCommand(review, PeopleReviewAction.NameCluster(
            review.clusters.unknownClusters.single().id, ada, "Ada"))))
        people = summary(epoch)
        return epoch
    }

    @Test fun turningThePhoneKeepsThePageAndThePickAndAnotherOpeningStartsWithoutThem() {
        nameAda()
        attach()
        openCoverPage()
        compose.onNodeWithTag("atlas-person-cover-choice-2").performClick()
        compose.onNodeWithTag("atlas-person-cover-save").assertIsEnabled()

        compose.activityRule.scenario.recreate()
        attach()
        waitFor("atlas-person-cover-choice-2")
        compose.onNodeWithTag("atlas-person-cover-save").assertIsEnabled()

        compose.runOnIdle { request = NativePersonAlbumRequest(ada, "Ada") }
        compose.waitUntil("the new opening shows no cover page", 20_000) { !shows("atlas-person-cover-grid") }
    }

    /** Android hands a restarted app the saved state of the page it had killed. */
    @Test fun aPickOfAnEarlierOpeningDoesNotComeBackInTheNextOne() {
        nameAda()
        attach()
        openCoverPage()
        compose.onNodeWithTag("atlas-person-cover-choice-2").performClick()
        compose.onNodeWithTag("atlas-person-cover-save").assertIsEnabled()

        compose.activityRule.scenario.recreate()
        request = NativePersonAlbumRequest(ada, "Ada")
        attach()
        openCoverPage()
    }

    private fun summary(epoch: String) = PeopleHomeSummary(epoch, "synthetic", emptyMap(), emptyList())

    /** The app shows library [to] with one more photo at once; People follows it a moment later. */
    private fun publish(to: String, check: () -> Unit) {
        compose.runOnIdle { gallery = to }
        compose.waitForIdle()
        check()
        host.onGalleryPublication(to) { (1L..4L).map(::photo) }
        compose.waitForIdle()
        check()
        compose.waitUntil("People follows $to", 20_000) { host.publishedAvatarEpoch(to) != null }
        for (now in listOf(null, summary(checkNotNull(host.publishedAvatarEpoch(to))))) {
            compose.runOnIdle { people = now }
            compose.waitForIdle()
            check()
        }
    }

    @Test fun aNewPhotoKeepsThePageAndThePick() {
        val first = nameAda()
        attach()
        openCoverPage()
        compose.onNodeWithTag("atlas-person-cover-choice-2").performClick()
        val grid = compose.onNodeWithTag("atlas-person-cover-grid").fetchSemanticsNode().id
        publish("gallery-2") {
            compose.onNodeWithTag("atlas-person-cover-choice-2").assertIsSelected()
            compose.onNodeWithTag("atlas-person-cover-save").assertIsEnabled()
            assertEquals("the page did not close in between", grid,
                compose.onNodeWithTag("atlas-person-cover-grid").fetchSemanticsNode().id)
        }
        val second = requireNotNull(host.publishedAvatarEpoch("gallery-2"))
        assertNotEquals("another catalogue", first, second)
        val picked = requireNotNull(personPageFacts(host.reviewState(second), PersonPageTarget.Named(ada))).faces[2].localHex
        compose.onNodeWithTag("atlas-person-cover-save").performClick()
        compose.waitUntil("the saved cover closes the page", 20_000) { !shows("atlas-person-cover-grid") }
        assertEquals(picked, store.personCoverOverride(second, ada))
    }

    /** The library is there before People: the photo access is still the same, and the page says so. */
    @Test fun aCoverChosenBeforePeopleFollowsSaysThatItIsStillLoading() {
        nameAda()
        attach()
        openCoverPage()
        compose.onNodeWithTag("atlas-person-cover-choice-2").performClick()
        compose.runOnIdle { gallery = "gallery-2" }
        compose.onNodeWithTag("atlas-person-cover-save").performClick()
        waitFor("atlas-person-cover-problem")
        compose.onNodeWithTag("atlas-person-cover-problem")
            .assertTextEquals("People is still loading. Nothing was changed. Try again in a moment.")
        publish("gallery-2") { compose.onNodeWithTag("atlas-person-cover-choice-2").assertIsSelected() }
        compose.onNodeWithTag("atlas-person-cover-save").performClick()
        compose.waitUntil("the saved cover closes the page", 20_000) { !shows("atlas-person-cover-grid") }
        assertNotNull(store.personCoverOverride(checkNotNull(host.publishedAvatarEpoch("gallery-2")), ada))
    }

    @Test fun anotherPhotoAccessClosesThePageAndThePick() {
        nameAda()
        attach()
        openCoverPage()
        compose.onNodeWithTag("atlas-person-cover-choice-2").performClick()
        token = "synthetic-other-grant"
        publish("gallery-2") { assertFalse(shows("atlas-person-cover-grid")) }
        openCoverPage()
    }

    /** The person can leave while the page is open: nothing of the page stays. */
    @Test fun aPersonWhoIsGoneClosesThePage() {
        nameAda()
        attach()
        openCoverPage()
        compose.onNodeWithTag("atlas-person-cover-choice-2").performClick()
        publish("gallery-2") { assertTrue(shows("atlas-person-cover-grid")) }
        val epoch = requireNotNull(host.publishedAvatarEpoch("gallery-2"))
        for (face in requireNotNull(personPageFacts(host.reviewState(epoch), PersonPageTarget.Named(ada))).faces)
            assertTrue(host.review(PeopleClusterReviewCommand(requireNotNull(host.reviewState(epoch)),
                PeopleReviewAction.UnassignFace(face))))
        compose.waitUntil("the person's page closes", 20_000) { closed }
        compose.waitUntil("and the cover page with it", 20_000) { !shows("atlas-person-cover-grid") }
    }

    /** The page covers the app's message line, so it says itself why a cover was not saved. */
    @Test fun aCoverThatIsNotSavedSaysWhyOnThePageAndCanBeTriedAgain() {
        val epoch = nameAda()
        attach()
        openCoverPage()
        compose.onNodeWithTag("atlas-person-cover-choice-2").performClick()
        granted = false
        compose.onNodeWithTag("atlas-person-cover-save").performClick()
        waitFor("atlas-person-cover-problem")
        compose.onNodeWithTag("atlas-person-cover-problem").assertIsDisplayed()
            .assertTextEquals("Photo access changed. Nothing was changed.")
        assertNull(store.personCoverOverride(epoch, ada))
        granted = true
        compose.onNodeWithTag("atlas-person-cover-save").assertIsEnabled().performClick()
        compose.waitUntil("the saved cover closes the page", 20_000) { !shows("atlas-person-cover-grid") }
        assertNotNull(store.personCoverOverride(epoch, ada))
    }

    private fun shows(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(tag: String) = compose.waitUntil(tag, 20_000) {
        compose.waitForIdle()
        shows(tag)
    }

    /** People on, three photos of one synthetic face, scanned and grouped, not named. */
    private fun scanOneFace(): String {
        host.start("gallery-1", (1L..3L).map(::photo))
        val epoch = requireNotNull(store.activeEpoch())
        while (true) {
            val lease = store.claim(epoch, 1_000) ?: break
            assertTrue(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0f, 0f, 1f, 1f)),
                listOf(FloatArray(SFaceModel.DIMENSION) { if (it == 0) 1f else 0f }),
                SFaceModel.EMBEDDER_VERSION))
        }
        assertTrue(store.materializeClusters(epoch))
        return epoch
    }

    private fun photo(id: Long) = FaceVisibleMedia(
        uri = "content://media/external_primary/images/media/$id",
        volumeName = "external_primary", isVideo = false, id = id,
        providerVersion = "synthetic-provider", generationModified = 10 + id,
        sizeBytes = 1_000L + id, modifiedAtSeconds = 1_700_000_000L + id, editorRevision = 0L,
        widthPixels = 480, heightPixels = 480, orientationDegrees = 0)
}
