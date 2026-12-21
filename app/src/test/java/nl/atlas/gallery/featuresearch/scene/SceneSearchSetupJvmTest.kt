package nl.atlas.gallery.featuresearch.scene

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.feedback.SceneFeedbackLedger
import nl.atlas.gallery.featurevisual.nls.feedback.SceneFeedbackPersistence
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaTokenizerSetup
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Preflight review ask (#248): Search shows the language-file card without
 * starting the download; only the Download tap calls the network fetcher.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class SceneSearchSetupJvmTest {
    @get:Rule val compose = createComposeRule()

    private class NoVectors : VisualVectorSource {
        override val modelVersion = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
        override fun page(after: VisualVectorCursor?, limit: Int) = emptyList<VisualIndexedVector>()
        override fun lookup(media: VisualMedia): FloatArray? = null
    }

    private class MemoryPersistence : SceneFeedbackPersistence {
        var bytes: ByteArray? = null
        override fun read() = bytes
        override fun write(bytes: ByteArray) { this.bytes = bytes }
        override fun erase() { bytes = null }
    }

    @Test fun cardShowsWithoutDownloadingAndOnlyDownloadFetches() {
        val fetches = AtomicInteger()
        val encodes = AtomicInteger()
        val dir = Files.createTempDirectory("tok").toFile()
        val tokenizer = GemmaTokenizerSetup(dir, 10L, "0".repeat(64)) { _: File, _: (Long) -> Unit ->
            fetches.incrementAndGet()
            throw java.io.IOException("synthetic offline")
        }
        val port = object : SceneSearchPort {
            override fun liveScope() = "s"
            override fun scopeCurrent(scope: String) = scope == "s"
            override fun source(scope: String) = NoVectors()
            override fun mediaKey(record: MediaRecord) = record.uri
            override fun authorizedUri(scope: String, media: VisualMedia) = media.key
            override fun tokenizerReady() = tokenizer.verifiedModel() != null
            override val encoder = SceneTextEncoder { _, _ -> encodes.incrementAndGet(); FloatArray(768) }
        }
        val session = SceneSearchSession(port, Dispatchers.Unconfined)
        val host = SceneSearchHost(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), session,
            tokenizer, SceneFeedbackLedger(MemoryPersistence()))
        runBlocking { session.search("dog on the beach", Locale.ENGLISH, emptyList()) }

        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                host.Panel(granted = true, epoch = 1L, indexProgress = null, onOpenLibraryStatus = {})
            }
        }
        compose.onNodeWithTag("atlas-scene-language-file").assertIsDisplayed()
        compose.waitForIdle()
        assertEquals("Showing the card must not download", 0, fetches.get())
        assertEquals("No text inference without the tokenizer", 0, encodes.get())

        compose.onNodeWithText("Download").performClick()
        compose.waitUntil(5_000) { fetches.get() == 1 }
        // The failure keeps its raw reason on the card.
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTagExists("atlas-scene-language-failed")
        }
        compose.onNodeWithText("java.io.IOException: synthetic offline", substring = true).assertIsDisplayed()
        assertEquals(1, fetches.get())
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagExists(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
}
