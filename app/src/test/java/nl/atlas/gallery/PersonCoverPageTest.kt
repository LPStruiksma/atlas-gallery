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
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        })

    @After fun cleanup() {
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

    @Test fun turningThePhoneKeepsThePageAndThePickAndAnotherOpeningStartsWithoutThem() {
        val epoch = scanOneFace()
        val review = requireNotNull(host.reviewState(epoch))
        val ada = PersonKey("synthetic-ada")
        assertTrue(host.review(PeopleClusterReviewCommand(review, PeopleReviewAction.NameCluster(
            review.clusters.unknownClusters.single().id, ada, "Ada"))))
        var request by mutableStateOf(NativePersonAlbumRequest(ada, "Ada"))
        val people = PeopleHomeSummary(epoch, "synthetic", emptyMap(), emptyList())
        fun attach() = compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                AtlasGalleryTheme(dark = true) {
                    NativePersonAlbumRoute(host, "gallery-1", request, people, emptyList(),
                        rememberLazyGridState(), 1L, onBack = {}, onOpen = { _, _ -> },
                        onRetarget = { request = it })
                }
            }
        }
        attach()
        // The header moves to the photo grid once the photos are read; a menu opened before
        // that closes with it.
        waitFor("atlas-person-portrait-edit")
        compose.waitUntil("the person's photos are read", 20_000) { !shows("atlas-person-loading") }
        waitFor("atlas-header-more")
        compose.onNodeWithTag("atlas-header-more").performClick()
        waitFor("atlas-person-change-picture")
        compose.onNodeWithTag("atlas-person-change-picture").performClick()
        waitFor("atlas-person-cover-choice-2")
        compose.onNodeWithTag("atlas-person-cover-save").assertIsNotEnabled()
        compose.onNodeWithTag("atlas-person-cover-choice-2").performClick()
        compose.onNodeWithTag("atlas-person-cover-save").assertIsEnabled()

        compose.activityRule.scenario.recreate()
        attach()
        waitFor("atlas-person-cover-choice-2")
        compose.onNodeWithTag("atlas-person-cover-save").assertIsEnabled()

        compose.runOnIdle { request = NativePersonAlbumRequest(ada, "Ada") }
        compose.waitUntil("the new opening shows no cover page", 20_000) { !shows("atlas-person-cover-grid") }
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
