package nl.atlas.gallery.featurevisual.nls.tokenizer

import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class GemmaTokenizerSetupTest {
    private val root = Files.createTempDirectory("gemma-tokenizer").toFile()
    private val bytes = "synthetic model".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private val model = File(root, GemmaTokenizerSetup.MODEL_FILE_NAME)
    private val part = File(root, "${GemmaTokenizerSetup.MODEL_FILE_NAME}.part")

    @After fun cleanUp() { root.deleteRecursively() }

    private fun setup(fetch: suspend (File, (Long) -> Unit) -> Unit) =
        GemmaTokenizerSetup(root, bytes.size.toLong(), digest, fetch)

    @Test fun explicitSetupAndRestartReuseVerifiedCache() = runBlocking {
        var calls = 0
        val installer = setup { file, progress ->
            calls++
            file.writeBytes(bytes)
            progress(bytes.size.toLong())
        }
        assertEquals(TokenizerSetupState.Absent, installer.state.value)
        assertNull(installer.verifiedModel())
        assertEquals(0, calls)
        assertEquals(TokenizerSetupState.Ready, installer.setUp())
        assertArrayEquals(bytes, installer.verifiedModel()!!.readBytes())
        assertFalse(part.exists())
        val restarted = setup { _, _ -> error("unexpected network") }
        assertEquals(TokenizerSetupState.Ready, restarted.state.value)
        assertEquals(TokenizerSetupState.Ready, restarted.setUp())
        assertEquals(1, calls)
    }

    @Test fun corruptCacheIsDiscardedOnLoadAndExplicitSetupRepairsIt() = runBlocking {
        val installer = setup { file, _ -> file.writeBytes(bytes) }
        assertEquals(TokenizerSetupState.Ready, installer.setUp())
        model.writeBytes(ByteArray(bytes.size))
        assertNull(installer.verifiedModel())
        assertFalse(model.exists())
        assertTrue(installer.state.value is TokenizerSetupState.Failed)
        assertEquals(TokenizerSetupState.Ready, installer.setUp())
    }

    @Test fun wrongDigestAndShortBodyNeverPromote() = runBlocking {
        for (invalid in listOf(ByteArray(bytes.size), byteArrayOf(1))) {
            val installer = setup { file, _ -> file.writeBytes(invalid) }
            val result = installer.setUp()
            assertTrue(result is TokenizerSetupState.Failed)
            assertFalse(model.exists())
            assertFalse(part.exists())
        }
    }

    @Test fun rawTimeoutAndProgressSurviveFailure() = runBlocking {
        val failure = SocketTimeoutException("synthetic read timeout")
        lateinit var installer: GemmaTokenizerSetup
        installer = setup { file, progress ->
            file.writeByteArrayForTest()
            progress(1)
            assertEquals(TokenizerSetupState.Downloading(1), installer.state.value)
            throw failure
        }
        val state = installer.setUp() as TokenizerSetupState.Failed
        assertSame(failure, state.cause)
        assertFalse(part.exists())
        assertFalse(model.exists())
    }

    @Test fun cancellationDiscardsPartialAndPropagates() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        val installer = setup { file, progress ->
            file.writeByteArrayForTest()
            progress(1)
            entered.complete(Unit)
            never.await()
        }
        val job = launch { installer.setUp() }
        entered.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertTrue((installer.state.value as TokenizerSetupState.Failed).cause is CancellationException)
        assertFalse(part.exists())
        assertFalse(model.exists())
    }

    @Test fun stalePartialIsDiscardedEvenWithValidCache() = runBlocking {
        model.writeBytes(bytes)
        part.writeText("interrupted previous process")
        val installer = setup { _, _ -> throw IOException("unexpected fetch") }
        assertEquals(TokenizerSetupState.Ready, installer.setUp())
        assertFalse(part.exists())
    }

    private fun File.writeByteArrayForTest() = writeBytes(byteArrayOf(1))
}
