package nl.atlas.gallery.featuresearch.scene

import android.content.ContextWrapper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuresearch.LocalSearchFacets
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    private fun session() = SceneSearchSession(object : SceneSearchPort {
        override fun liveScope() = "s"
        override fun scopeCurrent(scope: String) = scope == "s"
        override fun source(scope: String) = NoVectors()
        override fun mediaKey(record: MediaRecord) = record.uri
        override fun authorizedUri(scope: String, media: VisualMedia) = media.key
        override fun tokenizerReady() = false
        override val encoder = SceneTextEncoder { _, _ -> FloatArray(768) }
    }, Dispatchers.Unconfined)

    private fun pageScope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test fun theSearchTabAndAPersonsPageShareOneLanguageFileAndOneSetOfNotes() {
        val app = RuntimeEnvironment.getApplication()
        val device = SceneSearchDevice.of(app)
        assertSame(device, SceneSearchDevice.of(ContextWrapper(app)))

        val searchTab = SceneSearchHost(pageScope(), session(), device)
        val personPage = SceneSearchHost(pageScope(), session(), device)
        fun SceneSearchHost.awaitFeedback(kind: Class<out SceneFeedbackUi>) = compose.waitUntil(5_000) {
            kind.isInstance(feedback)
        }
        searchTab.agree(granted = true, epoch = 1L)
        searchTab.awaitFeedback(SceneFeedbackUi.Choices::class.java)
        personPage.openFeedback(granted = true, epoch = 1L)
        personPage.awaitFeedback(SceneFeedbackUi.Choices::class.java)
        personPage.turnOffNotes()
        personPage.awaitFeedback(SceneFeedbackUi.Done::class.java)
        searchTab.openFeedback(granted = true, epoch = 1L)
        searchTab.awaitFeedback(SceneFeedbackUi.Consent::class.java)
    }

    @Test fun leavingThePageThatStartedTheDownloadDoesNotStopIt() {
        val fetches = AtomicInteger()
        val arrive = CompletableDeferred<Unit>()
        val bytes = ByteArray(10) { it.toByte() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val device = SceneSearchDevice(GemmaTokenizerSetup(Files.createTempDirectory("tok").toFile(), 10L, digest) {
                part: File, _: (Long) -> Unit ->
            fetches.incrementAndGet()
            arrive.await()
            part.writeBytes(bytes)
        }, SceneFeedbackLedger(MemoryPersistence()))
        val scope = pageScope()
        SceneSearchHost(scope, session(), device).download()
        compose.waitUntil(5_000) { fetches.get() == 1 }
        scope.cancel()
        val other = SceneSearchHost(pageScope(), session(), device)
        other.download() // joins it
        arrive.complete(Unit)
        compose.waitUntil(5_000) { other.languageFileState.value == TokenizerSetupState.Ready }
        assertEquals(1, fetches.get())
    }

    @Test fun aSearchClearedBeforeItStartedNeverShows() {
        val waiting = ArrayDeque<Runnable>()
        val held = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { waiting += block }
        }
        val host = SceneSearchHost(CoroutineScope(SupervisorJob() + held), session(),
            GemmaTokenizerSetup(Files.createTempDirectory("tok").toFile(), 10L, "0".repeat(64)) { _: File, _: (Long) -> Unit -> },
            SceneFeedbackLedger(MemoryPersistence()))
        var words by mutableStateOf("dog on the beach")
        compose.setContent {
            SceneSearchEffects(host, submits = 1, active = true, facets = LocalSearchFacets(text = words),
                media = emptyList(), people = emptyList(), epoch = "1", nativePersonUris = emptyMap())
        }
        compose.runOnIdle { assertEquals("dog on the beach", host.requested) }
        compose.runOnIdle { words = "" }
        compose.runOnIdle { assertEquals(null, host.requested) }
        while (true) (waiting.removeFirstOrNull() ?: break).run()
        assertEquals(SceneSearchState.Idle, host.session.state.value)
    }

    /** #2322: the model takes two seconds to load; most of a sentence is still to be typed then. */
    @Test fun typingLoadsTheTextModelBeforeTheSearchKey() {
        val loads = AtomicInteger()
        val finish = CompletableDeferred<Unit>()
        val port = object : SceneSearchPort {
            override fun liveScope() = "s"
            override fun scopeCurrent(scope: String) = scope == "s"
            override fun source(scope: String) = NoVectors()
            override fun mediaKey(record: MediaRecord) = record.uri
            override fun authorizedUri(scope: String, media: VisualMedia) = media.key
            override fun tokenizerReady() = true
            override val encoder = object : SceneTextEncoder {
                override fun encode(normalized: String, isCancelled: () -> Boolean) = FloatArray(768)
                override fun prepare(isCancelled: () -> Boolean) { loads.incrementAndGet(); runBlocking { finish.await() } }
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val host = SceneSearchHost(scope, SceneSearchSession(port),
            GemmaTokenizerSetup(Files.createTempDirectory("tok").toFile(), 10L, "0".repeat(64)) { _: File, _: (Long) -> Unit -> },
            SceneFeedbackLedger(MemoryPersistence()))
        var words by mutableStateOf("cat")
        var active by mutableStateOf(true)
        compose.setContent {
            SceneSearchEffects(host, submits = 0, active = active, facets = LocalSearchFacets(text = words),
                media = emptyList(), people = emptyList(), epoch = "1", nativePersonUris = emptyMap())
        }
        fun type(text: String) {
            compose.runOnIdle { words = text }
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
        }
        fun nothingLoads(why: String) { Thread.sleep(200); assertEquals(why, 0, loads.get()) }
        compose.mainClock.advanceTimeBy(1_000)
        nothingLoads("words that were there already")
        type("do")
        nothingLoads("two letters")
        compose.runOnIdle { active = false }
        type("dog")
        nothingLoads("a page behind another one")
        compose.runOnIdle { active = true }
        type("dog on")
        compose.waitUntil(5_000) { loads.get() == 1 }
        type("dog on the beach")
        Thread.sleep(200)
        assertEquals("one load at a time", 1, loads.get())
        assertEquals("nothing on screen changes", SceneSearchState.Idle, host.session.state.value)
        finish.complete(Unit)
        scope.cancel()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagExists(tag: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
}
