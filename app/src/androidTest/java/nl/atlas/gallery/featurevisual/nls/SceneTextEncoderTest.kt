package nl.atlas.gallery.featurevisual.nls

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuresearch.scene.SceneSearchPort
import nl.atlas.gallery.featuresearch.scene.SceneSearchSession
import nl.atlas.gallery.featuresearch.scene.SceneSearchState
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaTokenizerSetup
import nl.atlas.gallery.featurevisual.nls.tokenizer.TokenizerSetupState
import nl.atlas.gallery.featurevisual.onnx.SiglipImageEmbedder
import nl.atlas.gallery.featurevisual.onnx.SiglipModelFile
import nl.atlas.gallery.featurevisual.search.StoreVisualVectorSource
import nl.atlas.gallery.featurevisual.search.VisualQueryEngine
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.*
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SceneTextEncoderTest {
    @Test fun pinnedAssetRunsOnAndroidAndReopensAfterRelease() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val encoder = OfflineSceneTextEncoder(context)
        // Exact token IDs from tools/visual_search_bench/data/nls1_tokenizer_goldens.json.
        // No network or redistributed tokenizer: production cache setup is separately tested.
        val en = intArrayOf(235250, 3118, 34334, 23357, 573, 20644, 1).copyOf(64)
        val nl = intArrayOf(39409, 29774, 107903, 140605, 581, 1488, 3241, 1).copyOf(64)
        val start = SystemClock.elapsedRealtime()
        val first = encoder.encodeGoldenTokens(en)
        val firstMs = SystemClock.elapsedRealtime() - start
        val next = SystemClock.elapsedRealtime()
        val second = encoder.encodeGoldenTokens(nl)
        val secondMs = SystemClock.elapsedRealtime() - next
        for (vector in listOf(first, second)) {
            assertEquals(768, vector.size)
            assertTrue(vector.all { it.isFinite() })
            assertEquals(1.0, vector.sumOf { it.toDouble() * it }, 1e-3)
        }
        assertFalse(first.contentEquals(second))
        Log.i("SceneTextEncoderTest", "Synthetic asset verification+session+inference elapsedMs: first=$firstMs reopen=$secondMs (emulator, not device baseline)")
        try {
            encoder.encodeGoldenTokens(en) { true }
            fail("cancelled query must not load a session")
        } catch (_: CancellationException) {
            // Expected; no embedding may escape.
        }
    }

    /** #2322: what is loaded while the words are typed is what the search then uses. */
    @Test fun theModelLoadedAheadServesTheSearch() {
        val encoder = OfflineSceneTextEncoder(InstrumentationRegistry.getInstrumentation().targetContext)
        OfflineSceneTextEncoder.releaseWarm()
        val before = OfflineSceneTextEncoder.sessionsCreated
        encoder.prepare { false }
        encoder.prepare { false }
        assertEquals(before + 1, OfflineSceneTextEncoder.sessionsCreated)
        assertEquals(768, encoder.encodeGoldenTokens(intArrayOf(235250, 3118, 34334, 1).copyOf(64)).size)
        assertEquals("the search opened a session of its own", before + 1, OfflineSceneTextEncoder.sessionsCreated)
        OfflineSceneTextEncoder.releaseWarm()
    }

    private val tag = "SceneTextEncoderTest"
    private val epoch = "synthetic-grant-1"
    private val version = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
    private val photo = VisualMedia("photo", "p7")
    private val video = VisualMedia("video", "v3")
    private val denied = VisualMedia("excluded", "x2")
    private val greenFrame = video.copy(frameMs = 1_203L)
    private val blueFrame = video.copy(frameMs = 42_137L)

    /** Separate runner invocations so setup cannot provide network access to the search. */
    @Test fun installedCacheSceneSearch() {
        val phase = InstrumentationRegistry.getArguments().getString("nlsLive")
        assumeTrue("Explicit disposable emulator run only", phase != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        Log.i(tag, "phase=$phase device=${Build.MODEL} API=${Build.VERSION.SDK_INT} text=${OfflineSceneTextEncoder.TEXT_MODEL_VERSION}")
        try {
            val setup = GemmaTokenizerSetup(context)
            checkSetup(setup.state.value)
            when (phase) {
                "setup" -> {
                    assertEquals(TokenizerSetupState.Absent, setup.state.value)
                    checkSetup(runBlocking { setup.setUp() })
                    verifyCache(context, setup)
                }
                "offline" -> {
                    assertOffline(context)
                    verifyCache(context, setup)
                    val db = File(context.cacheDir, "nls-239.db")
                    val isolated = object : ContextWrapper(context) {
                        override fun getDatabasePath(name: String) = db
                    }
                    VisualIndexStore(isolated).use { store ->
                        seed(context, store)
                        runBlocking { verifySearch(context, store, setup) }
                    }
                    assertOffline(context)
                    verifyCache(context, setup)
                }
                else -> error("Unexpected nlsLive phase $phase")
            }
            Log.i(tag, "PASS phase=$phase")
        } catch (failure: Throwable) {
            // Runner status bundles and logcat can cut long transport errors.
            try {
                File(context.noBackupFilesDir, "nls-239-failure.txt").writeText(failure.stackTraceToString())
            } catch (writeFailure: Exception) {
                failure.addSuppressed(writeFailure)
            }
            throw failure
        }
    }

    private fun assertOffline(context: Context) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.adoptShellPermissionIdentity(android.Manifest.permission.ACCESS_NETWORK_STATE)
        try {
            val network = context.getSystemService(ConnectivityManager::class.java)!!.activeNetwork
            assertNull("Default network still active", network)
            Log.i(tag, "Offline activeNetwork=$network")
        } finally {
            automation.dropShellPermissionIdentity()
        }
    }

    private fun checkSetup(state: TokenizerSetupState) {
        if (state is TokenizerSetupState.Failed) throw state.cause
    }

    private fun verifyCache(context: Context, setup: GemmaTokenizerSetup) {
        val file = setup.verifiedModel()
        checkSetup(setup.state.value)
        checkNotNull(file) { "Missing installed tokenizer: ${setup.state.value}" }
        assertEquals(File(context.noBackupFilesDir, "nls-tokenizer/gemma_tokenizer.model"), file)
        val digest = SiglipModelFile.sha256Hex(file)
        Log.i(tag, "cache=$file bytes=${file.length()} sha256=$digest")
        assertEquals(GemmaTokenizerSetup.MODEL_SIZE_BYTES, file.length())
        assertEquals(GemmaTokenizerSetup.MODEL_SHA256, digest)
    }

    private fun seed(context: Context, store: VisualIndexStore) {
        val rows = listOf(photo, video, denied)
        store.beginSnapshot(epoch)
        store.stageBatch(epoch, rows)
        store.commitSnapshot(epoch, version)
        val leases = store.claimAuthorized(epoch, version, rows, rows.size).associateBy { it.media }
        // Real image tower, closed before the first text query. No media or vectors shipped.
        SiglipImageEmbedder.open(context).use { image ->
            fun solid(color: Int) = image.embedArgb(IntArray(224 * 224) { color }, 224, 224)
            val red = solid(Color.RED)
            val frames = listOf(VisualMoment(checkNotNull(greenFrame.frameMs), solid(Color.GREEN)),
                VisualMoment(checkNotNull(blueFrame.frameMs), solid(Color.BLUE)))
            assertTrue(store.completeBatch(
                listOf(VisualVectorWrite(leases.getValue(photo), red),
                    VisualVectorWrite(leases.getValue(denied), red)),
                emptyList(), listOf(VisualMomentsWrite(leases.getValue(video), frames))))
        }
    }

    private suspend fun verifySearch(context: Context, store: VisualIndexStore, setup: GemmaTokenizerSetup) {
        val source = StoreVisualVectorSource(store, epoch, version)
        assertNotNull(source.lookup(denied))
        val records = mapOf(
            photo to MediaRecord(1L, "content://synthetic/1", "red.jpg", "DCIM/", 100, 1L, false),
            video to MediaRecord(2L, "content://synthetic/2", "colors.mp4", "DCIM/", 200, 2L, true, 60_000L)
        )
        val resolved = mutableListOf<VisualMedia>()
        var grant: String? = epoch
        var afterRead = {}
        val observed = object : VisualVectorSource by source {
            override fun page(after: VisualVectorCursor?, limit: Int) =
                source.page(after, limit).also { rows ->
                    assertEquals(4, rows.size)
                    afterRead()
                }
        }
        val offline = OfflineSceneTextEncoder(context)
        val inputs = mutableListOf<String>()
        val port = object : SceneSearchPort {
            override fun liveScope() = grant
            override fun scopeCurrent(scope: String) = scope == grant
            override fun source(scope: String) = observed.takeIf { scopeCurrent(scope) }
            override fun mediaKey(record: MediaRecord) = records.entries.single { it.value == record }.key.key
            override fun authorizedUri(scope: String, media: VisualMedia): String? {
                resolved += media
                return records[media.copy(frameMs = null)]?.uri?.takeIf { scopeCurrent(scope) }
            }
            override fun tokenizerReady(): Boolean {
                val file = setup.verifiedModel()
                checkSetup(setup.state.value)
                return file != null
            }
            override val encoder = SceneTextEncoder { normalized, cancelled ->
                offline.encode(normalized, cancelled).also {
                    inputs += normalized
                    Log.i(tag, "Text inference #${inputs.size} returned after session.use normalized=$normalized")
                }
            }
        }
        val session = SceneSearchSession(port)
        val allowed = records.values.toList()
        fun SceneSearchSession.outcome(): SceneSearchState = state.value.also {
            if (it is SceneSearchState.Failed) throw it.cause
        }
        val en = "  A solid   red background "
        val nl = "een effen  blauwe achtergrond"
        suspend fun ranked(query: String, locale: Locale, first: VisualMedia) {
            resolved.clear()
            val start = SystemClock.elapsedRealtime()
            session.search(query, locale, allowed)
            val elapsed = SystemClock.elapsedRealtime() - start
            val result = session.outcome()
            check(result is SceneSearchState.Results) { "Search returned $result" }
            Log.i(tag, "locale=$locale query=$query elapsedMs=$elapsed scanned=${result.scanned} " +
                "ranked=$resolved scores=${result.tiles.map { it.cosine }} starts=${result.startPositions}")
            assertEquals(3, result.scanned)
            assertEquals(first, resolved.first())
            val moment = resolved.single { it.key == video.key }
            assertTrue(moment == greenFrame || moment == blueFrame)
            assertEquals(setOf(photo, moment), resolved.toSet())
            assertEquals(2, resolved.size)
            assertEquals(resolved.map { records.getValue(it.copy(frameMs = null)) }, result.tiles.map { it.record })
            assertEquals(mapOf(records.getValue(video).uri to moment.frameMs), result.startPositions)
            assertTrue(result.tiles.first().cosine > result.tiles.last().cosine)
        }
        val modelDir = File(context.noBackupFilesDir, OfflineSceneTextEncoder.MODEL_DIR)
        assertTrue("Cold run requires fresh app data", modelDir.listFiles().isNullOrEmpty())
        ranked(en, Locale.ENGLISH, photo)
        assertTrue(modelDir.listFiles().orEmpty().any { it.isFile })
        ranked(nl, Locale.forLanguageTag("nl-NL"), blueFrame)
        assertEquals(listOf("A solid red background", "een effen blauwe achtergrond"), inputs)

        // Keep the published NL result while another session loses its grant mid-scan.
        val pending = SceneSearchSession(port)
        resolved.clear()
        afterRead = { pending.clear() }
        try {
            pending.search(en, Locale.ENGLISH, allowed)
            fail("Superseded search returned")
        } catch (cancelled: CancellationException) {
            if (cancelled.message != "Scene search superseded") throw cancelled
            assertEquals(SceneSearchState.Idle, pending.outcome())
            Log.i(tag, "Cancelled after page read", cancelled)
        }
        afterRead = { grant = null }
        pending.search(en, Locale.ENGLISH, allowed)
        assertEquals(SceneSearchState.Stopped(en, "REVOKED"), pending.outcome())
        assertTrue(resolved.isEmpty())
        assertFalse(session.revalidate())
        assertEquals(SceneSearchState.Stopped(nl, "REVOKED"), session.outcome())

        // Isolate snapshot replacement from the grant check on a separate engine.
        afterRead = { assertTrue(store.invalidateSnapshotIfCurrent(epoch)) }
        val stale = VisualQueryEngine(observed).searchScene(en, Locale.ENGLISH, port.encoder,
            observedCounts = port::observedCounts, allowedMediaKeys = records.keys.map { it.key }.toSet())
        assertEquals(SceneSearchResult.Stopped("STALE"), stale)
        assertFalse(source.isCurrent())
        Log.i(tag, "Revalidation and in-flight revoke=REVOKED epoch=$stale no stale publication")
    }
}
