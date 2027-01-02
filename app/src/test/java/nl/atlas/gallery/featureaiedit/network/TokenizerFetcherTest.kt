package nl.atlas.gallery.featureaiedit.network

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class TokenizerFetcherTest {
    private val root = Files.createTempDirectory("tokenizer-fetch").toFile()
    private val part = File(root, "model.part")
    @After fun cleanUp() { root.deleteRecursively() }

    @Test fun exactGetAndStreamingProgress() = runBlocking {
        val body = ByteArray(150_000) { 7 }
        val connection = FakeConnection(200, ByteArrayInputStream(body), body.size.toLong())
        val progress = mutableListOf<Long>()
        val fetcher = TokenizerFetcher(connectionFactory = {
            assertEquals(TokenizerFetcher.MODEL_URL, it.toString())
            connection
        })
        fetcher.fetch(part) { progress.add(it) }
        assertEquals("GET", connection.requestMethod)
        assertFalse(connection.instanceFollowRedirects)
        assertFalse(connection.useCaches)
        assertArrayEquals(body, part.readBytes())
        assertEquals(body.size.toLong(), progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> b > a })
        assertTrue(connection.disconnected)
    }

    @Test fun redirectsAndHttpErrorsKeepStatusReasonAndErrorBodyWithoutOpeningDataStream() = runBlocking {
        for (status in listOf(302, 503)) {
            var opens = 0
            val connection = FakeConnection(status, ByteArrayInputStream(byteArrayOf()), 0)
            val fetcher = TokenizerFetcher(connectionFactory = { opens++; connection })
            val error = runCatching { fetcher.fetch(part) {} }.exceptionOrNull() as TokenizerHttpException
            assertEquals(status, error.status)
            assertEquals("reason-$status", error.reason)
            assertEquals("server said no $status", error.errorBody)
            assertFalse(error.truncated)
            assertTrue(error.message!!.contains("server said no $status"))
            assertEquals(1, opens)
            assertEquals(0, connection.bodyReads)
            assertFalse(connection.instanceFollowRedirects)
            assertTrue(connection.disconnected)
        }
    }

    @Test fun declaredAndStreamedOversizeAreRefused() = runBlocking {
        val over = TokenizerFetcher.MAX_BYTES + 1
        val declared = FakeConnection(200, ByteArrayInputStream(byteArrayOf()), over)
        val unknown = FakeConnection(200, ByteArrayInputStream(ByteArray(over.toInt())), -1)
        for (connection in listOf(declared, unknown)) {
            val failure = runCatching {
                TokenizerFetcher(connectionFactory = { connection }).fetch(part) {}
            }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertTrue(connection.disconnected)
            assertTrue(!part.exists() || part.length() <= TokenizerFetcher.MAX_BYTES)
        }
        assertEquals(0, declared.bodyReads)
    }

    @Test fun readTimeoutIsNotSwallowed() = runBlocking {
        val failure = SocketTimeoutException("read timed out")
        val connection = FakeConnection(200, object : InputStream() {
            override fun read(): Int = throw failure
        }, -1)
        val actual = runCatching {
            TokenizerFetcher(connectionFactory = { connection }).fetch(part) {}
        }.exceptionOrNull()
        assertSame(failure, actual)
        assertTrue(connection.disconnected)
    }

    @Test fun cancellationDisconnectsBlockedRead() = runBlocking {
        val entered = CountDownLatch(1)
        val released = CountDownLatch(1)
        val connection = FakeConnection(200, object : InputStream() {
            override fun read(): Int {
                entered.countDown()
                check(released.await(5, TimeUnit.SECONDS)) { "disconnect did not release read" }
                return -1
            }
        }, -1, onDisconnect = { released.countDown() })
        val job = launch(Dispatchers.IO) {
            TokenizerFetcher(connectionFactory = { connection }).fetch(part) {}
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertTrue(connection.disconnected)
            assertEquals(0L, released.count)
        } finally {
            released.countDown()
            job.cancelAndJoin()
        }
    }

    @Test fun errorBodyReadFailureKeepsPartialBytesAndOriginalException() = runBlocking {
        val failure = IOException("stream reset")
        val connection = object : HttpURLConnection(URL(TokenizerFetcher.MODEL_URL)) {
            override fun getResponseCode() = 500
            override fun getResponseMessage(): String = throw IOException("no reason")
            override fun getErrorStream(): InputStream = object : InputStream() {
                var i = 0
                override fun read(): Int = if (i < 4) "boom".toByteArray()[i++].toInt() else throw failure
            }
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun connect() = Unit
        }
        val error = runCatching { TokenizerFetcher(connectionFactory = { connection }).fetch(part) {} }
            .exceptionOrNull() as TokenizerHttpException
        assertEquals(500, error.status)
        assertEquals("boom", error.errorBody)
        assertTrue(error.diagnosticFailures.contains(failure))
        assertTrue(error.diagnosticFailures.any { it.message == "no reason" })
        assertTrue(error.suppressed.contains(failure))
        assertTrue(error.message!!.contains("stream reset"))
    }

    @Test fun largeErrorBodyIsKeptInFullUpToTheDownloadBound() = runBlocking {
        val big = ByteArray(300_000) { 'x'.code.toByte() }
        val connection = object : HttpURLConnection(URL(TokenizerFetcher.MODEL_URL)) {
            override fun getResponseCode() = 500
            override fun getErrorStream(): InputStream = ByteArrayInputStream(big)
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun connect() = Unit
        }
        val error = runCatching { TokenizerFetcher(connectionFactory = { connection }).fetch(part) {} }
            .exceptionOrNull() as TokenizerHttpException
        assertFalse(error.truncated)
        assertEquals(big.size, error.errorBody.length)
    }

    private class FakeConnection(
        status: Int,
        private val body: InputStream,
        private val length: Long,
        private val onDisconnect: () -> Unit = {}
    ) : HttpURLConnection(URL("https://storage.googleapis.com/big_vision/gemma_tokenizer.model")) {
        private val code = status
        @Volatile var disconnected = false
        var bodyReads = 0
        override fun getResponseCode(): Int = code
        override fun getHeaderFieldLong(name: String?, default: Long): Long =
            if (name.equals("Content-Length", true)) length else default
        override fun getHeaderField(name: String?): String? =
            if (name.equals("Location", true)) "https://example.invalid/other" else null
        override fun getInputStream(): InputStream = body.also { bodyReads++ }
        override fun getErrorStream(): InputStream? =
            ByteArrayInputStream("server said no $code".toByteArray())
        override fun getResponseMessage(): String = "reason-$code"
        override fun disconnect() { disconnected = true; onDisconnect() }
        override fun usingProxy() = false
        override fun connect() = Unit
    }
}
