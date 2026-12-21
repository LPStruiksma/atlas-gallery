package nl.atlas.gallery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.Collections
import java.util.Locale
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.usageupload.UploadItem
import nl.atlas.gallery.usageupload.UploadOutcome
import nl.atlas.gallery.usageupload.UploadRunResult
import nl.atlas.gallery.usageupload.UsageUploadClient
import nl.atlas.gallery.usageupload.UsageUploadPrivacy
import nl.atlas.gallery.usageupload.UsageUploadState
import nl.atlas.gallery.usageupload.UsageUploadStore
import nl.atlas.gallery.usageupload.UsageUploadWorker
import nl.atlas.gallery.usageupload.runUsageUpload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** USAGE-2 (#2160): what the daily upload sends, where to, and what it keeps when that fails. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UsageUploadWorkerTest {
    private val key = "github_pat_SYNTHETIC0000000000_test"
    private val now = LocalDateTime.of(2026, 12, 21, 3, 12, 4)

    private class Request(val line: String, val headers: Map<String, String>, val body: String)

    /** Answers every request with [status] and [reply]; the client still builds the real address. */
    private class FakeGitHub(val status: String, val reply: String, val extra: String = "") : AutoCloseable {
        private val socket = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val asked: MutableList<URL> = Collections.synchronizedList(mutableListOf())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        val client = UsageUploadClient { url ->
            asked += url
            URL("http://127.0.0.1:${socket.localPort}${url.path}").openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection
        }
        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val c = try { socket.accept() } catch (_: java.io.IOException) { return@thread }
                    c.use {
                        val input = BufferedInputStream(it.getInputStream())
                        fun line() = buildString { while (true) { val b = input.read(); if (b < 0 || b == 10) break; if (b != 13) append(b.toChar()) } }
                        val first = line()
                        val headers = generateSequence { line().ifEmpty { null } }
                            .associate { h -> h.substringBefore(':').lowercase() to h.substringAfter(": ") }
                        val body = ByteArray(headers["content-length"]?.toInt() ?: 0)
                        var n = 0; while (n < body.size) { val r = input.read(body, n, body.size - n); if (r < 0) break; n += r }
                        requests += Request(first, headers, String(body))
                        it.getOutputStream().write(("HTTP/1.1 $status\r\n${extra}Content-Length: ${reply.length}\r\nConnection: close\r\n\r\n$reply").toByteArray())
                    }
                }
            }
        }
        override fun close() = socket.close()
    }

    private fun assertNoKey(text: String) = assertFalse("the upload key leaked: $text", text.contains(key))

    // -- where it goes ------------------------------------------------------------------------

    @Test fun oneFileGoesToThePrivateUsageFolderAsBase64() {
        // Every padding length: the declared body size must match for all of them.
        for (content in listOf("{}", "{} ", "{}  ", "").map { it.toByteArray() }) FakeGitHub("201 Created", "{}").use { g ->
            assertEquals(UploadOutcome.Done, g.client.put("2026-12-21", "usage-031204.json", content, key))
            assertEquals("https://api.github.com/repos/LPStruiksma/autodev-private/contents/atlas/usage/2026-12-21/usage-031204.json",
                g.asked.single().toString())
            val r = g.requests.single()
            assertTrue(r.line, r.line.startsWith("PUT "))
            assertEquals("Bearer $key", r.headers["authorization"])
            assertNoKey(r.line + r.body)
            assertEquals("""{"message":"atlas usage 2026-12-21: usage-031204.json","content":"${Base64.getEncoder().encodeToString(content)}"}""", r.body)
        }
    }

    @Test fun aNameThatIsNotAnUploadFileIsRefusedBeforeConnecting() {
        FakeGitHub("201 Created", "{}").use { g ->
            for ((day, name) in listOf("2026-12-21" to "../../README.md", ".." to "usage-031204.json",
                "2026-12-21" to "IMG_1.jpg")) {
                assertTrue(runCatching { g.client.put(day, name, ByteArray(1), key) }.isFailure)
            }
            assertTrue(g.asked.isEmpty())
        }
    }

    // -- failures -------------------------------------------------------------------------------

    @Test fun aRefusalKeepsStatusAndWholeReplyButNeverTheKey() {
        val reply = """{"message":"Bad credentials","documentation_url":"https://docs.github.com/rest","echo":"$key","status":"401"}"""
        FakeGitHub("401 Unauthorized", reply).use { g ->
            val f = g.client.put("2026-12-21", "usage-031204.json", ByteArray(3), key) as UploadOutcome.Failed
            assertEquals("HTTP 401 Bad credentials", f.summary)
            assertFalse("a wrong key is not worth a retry", f.retry)
            assertTrue(f.record, f.record.contains("HTTP 401 Unauthorized"))
            assertTrue(f.record, f.record.contains(reply.replace(key, "[upload key]")))
            assertNoKey(f.summary + f.record)
        }
    }

    @Test fun serverRateLimitAndNetworkFailuresAreRetried() {
        fun outcome(status: String, extra: String = "") = FakeGitHub(status, "{}", extra).use {
            it.client.put("2026-12-21", "usage-031204.json", ByteArray(3), key) as UploadOutcome.Failed }
        assertTrue(outcome("502 Bad Gateway").retry)
        assertTrue(outcome("409 Conflict").retry)
        assertTrue(outcome("403 Forbidden", "Retry-After: 60\r\n").retry)
        assertFalse(outcome("403 Forbidden").retry)
        assertFalse(outcome("404 Not Found").retry)
        // A redirect is a failure: the key never follows it.
        assertFalse(outcome("307 Temporary Redirect", "Location: https://example.invalid/\r\n").retry)

        val offline = UsageUploadClient { throw java.net.UnknownHostException("api.github.com") }
            .put("2026-12-21", "usage-031204.json", ByteArray(3), key) as UploadOutcome.Failed
        assertEquals("UnknownHostException: api.github.com", offline.summary)
        assertTrue(offline.retry)
        assertTrue("whole trace kept", offline.record.contains("\tat "))
    }

    private fun run(items: List<UploadItem>, put: (String, String) -> UploadOutcome,
                    failures: MutableList<String> = mutableListOf()) = runBlocking {
        runUsageUpload(now, items, { d, n, _ -> put(d, n) }, { s, r -> failures += "$s|$r" })
    }

    @Test fun filesAreMarkedSentOnlyOnceUploadedAndARefusalStopsTheRun() {
        val sent = mutableListOf<String>(); val names = mutableListOf<String>(); val failures = mutableListOf<String>()
        fun item(kind: String, content: ByteArray?) = UploadItem(kind, "txt", { content }, { sent += kind })
        val items = listOf(item("a", ByteArray(1)), item("nothing-new", null), item("b", ByteArray(1)), item("c", ByteArray(1)))
        assertEquals(UploadRunResult.RETRY, run(items, { d, n ->
            names += "$d/$n"
            if (n.startsWith("b")) UploadOutcome.Failed("HTTP 502 Bad Gateway", "whole reply", true) else UploadOutcome.Done
        }, failures))
        assertEquals(listOf("2026-12-21/a-031204.txt", "2026-12-21/b-031204.txt"), names)
        assertEquals(listOf("a"), sent)
        assertEquals(listOf("HTTP 502 Bad Gateway|whole reply"), failures)
    }

    @Test fun aFileThatCannotBeMadeIsRecordedAndTheRestStillGoes() {
        val sent = mutableListOf<String>(); val failures = mutableListOf<String>()
        val items = listOf(
            UploadItem("a", "txt", { throw java.io.IOException("disk full") }, { sent += "a" }),
            UploadItem("b", "txt", { ByteArray(1) }, { sent += "b" }))
        assertEquals(UploadRunResult.FAILED, run(items, { _, _ -> UploadOutcome.Done }, failures))
        assertEquals(listOf("b"), sent)
        assertTrue(failures.single(), failures.single().startsWith("a: IOException: disk full|java.io.IOException: disk full\n\tat "))
    }

    // -- opt-in -----------------------------------------------------------------------------------

    @Test fun offByDefaultAndTurningOffDropsQueuedTraces() {
        val store = UsageUploadStore.get(ApplicationProvider.getApplicationContext())
        assertEquals(UsageUploadState(on = false, keySet = false, lastOkMs = null, lastFailure = null), store.state.value)
        store.setOn(true)
        store.queueTrace("trace-031204.perfetto-trace.gz", ByteArray(4))
        assertEquals(1, store.queuedTraces().size)
        store.setOn(false)
        assertTrue(store.queuedTraces().isEmpty())
    }

    @Test fun failureRecordsStayInDiagnosticsUntilAnUploadSucceeds() {
        val store = UsageUploadStore.get(ApplicationProvider.getApplicationContext())
        store.setOn(true)
        store.failed("HTTP 401 Bad credentials", "HTTP 401\n{\"message\":\"Bad credentials\"}", 1_000)
        store.failed("HTTP 502 Bad Gateway", "HTTP 502\nwhole reply", 2_000)
        assertEquals("HTTP 502 Bad Gateway", store.state.value.lastFailure)
        val text = store.diagnostics()
        assertTrue(text, text.contains("{\"message\":\"Bad credentials\"}") && text.contains("whole reply"))
        store.uploaded(3_000)
        assertNull(store.state.value.lastFailure)
        assertFalse(store.diagnostics().contains("HTTP"))
        store.setOn(false)
    }

    @Test fun pastedKeyIsTrimmedAndAWrongPasteIsRefused() {
        assertEquals(key, UsageUploadStore.normalizeKey("  $key\n"))
        for (bad in listOf("", "short", "two words that are long enough", "https://github.com/settings/tokens", "$key\r\nX: y"))
            assertNull(bad, UsageUploadStore.normalizeKey(bad))
    }

    // -- what is in it ------------------------------------------------------------------------------

    @Test fun theFilesHoldOnlyFixedWordsAndNumbers() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = UsageUploadStore.get(context)
        val log = UsageRecorder.logBlocking(context)
        log.setEnabled(true); log.count(UsageAction.A1)
        SpeedTestReportStore(context).write(SpeedTestReport.format(listOf("App" to "0.37.10"),
            listOf(SpeedTestReport.Result(SpeedTestSteps.THUMBS, "Make 30 thumbnails", listOf(1.0),
                failed = java.io.FileNotFoundException("/storage/emulated/0/DCIM/Oma Annie.jpg: ENOENT").stackTraceToString())),
            false, 1.0), 5_000)
        PerformanceSession.aggregate.restore(emptyMap())
        val files = UsageUploadWorker.items(context, store).associate { it.kind to it.content()?.decodeToString() }
        assertEquals(setOf("usage", "speed-test", "diagnostics"), files.keys)
        assertTrue(files["usage"]!!.startsWith("{\"schema_version\":1,\"days\":["))
        val all = files.values.joinToString("\n")
        for (private in listOf("Annie", ".jpg", "/storage", "content://", "DCIM")) assertFalse(private, all.contains(private))
        assertTrue(files["speed-test"]!!.contains("java.io.FileNotFoundException: [withheld: contains a path, URI or file name"))
        assertTrue("stack frames stay", files["speed-test"]!!.contains("\tat nl.atlas.gallery.UsageUploadWorkerTest"))
        // A background run has no published library; it must say so, not report an empty one.
        assertTrue(files["diagnostics"]!!, files["diagnostics"]!!.contains("Published library items: unavailable"))
        assertTrue(files["diagnostics"]!!.contains("Recorded while using the app"))
        // The next run repeats only the last, possibly partial, day and no speed test already sent.
        UsageUploadWorker.items(context, store).onEach { it.content() }.forEach { it.onUploaded() }
        assertNull(UsageUploadWorker.items(context, store).single { it.kind == "speed-test" }.content())
        log.clear(); log.setEnabled(false)
    }

    @Test fun nothingLogsTheKey() {
        FakeGitHub("401 Unauthorized", "{\"message\":\"$key\"}").use { g ->
            val store = UsageUploadStore.get(ApplicationProvider.getApplicationContext())
            val f = g.client.put("2026-12-21", "usage-031204.json", ByteArray(3), key) as UploadOutcome.Failed
            store.failed(f.summary, f.record, 1)
            assertNoKey(store.diagnostics() + store.state.value)
            store.uploaded(2)
        }
        ShadowLog.getLogs().forEach { assertNoKey("${it.msg}") }
    }

    @Test fun aRealSpeedTestReportPassesUnchanged() {
        val report = """
            ATLAS speed test v3 (numbers only)
            Device: samsung SM-S926B, Android 17
            Published vs full scan: 271980 published / 271980 scanned (difference 0)
            feel_grid_fling · Smoothness: fling the Pictures grid: 256 frames · 11.7 % janky (30 over the 16.6 ms deadline) · p50 5.6 ms · over the 5 % budget
            people_ready · People ready to read (wait for the current catalogue): skipped (no scope; phase=GROUPING; last_step=restage/DONE age=95 s)
            Java heap / maximum: Peak 73% of maximum · 13 samples
            Face scanning: p50 890 photos/min · p90 1088 photos/min · 4 samples
            Crash time: 2026-11-22T10:10:07.560Z
            java.lang.IllegalStateException: MediaStore returned null inventory cursor
            	at nl.atlas.gallery.SpeedTestRunner${'$'}run${'$'}2.invokeSuspend(SpeedTestRunner.kt:144)
            	... 12 more
        """.trimIndent()
        assertEquals(report, UsageUploadPrivacy.text(report))
    }

    @Test fun privateTextInAnErrorIsWithheldAndSaysSo() {
        for (private in listOf(
            "java.io.IOException: content://media/external/images/media/4711 failed",
            "java.io.FileNotFoundException: /storage/emulated/0/DCIM/Camera/20261221_1.jpg: open failed",
            "java.io.IOException: cannot decode Verjaardag Oma.HEIC",
            "java.lang.IllegalStateException: Pictures/Familie is missing",
            "java.lang.IllegalStateException: album Zoë is missing",
            "thumbnails · Make 30 thumbnails: median 1 ms · stopped: java.io.IOException: open Familie dag.mp4 (see Problems)"
        )) {
            val out = UsageUploadPrivacy.text(private)
            assertTrue(out, out.contains("Exception: [withheld: "))
            for (word in listOf("4711", "2026", "Oma", "Familie", "Zo", "Verjaardag")) assertFalse(out, out.contains(word))
        }
    }

    @Test fun aTraceWithAPhotoLocationIsFoundAndAnOrdinaryOneIsNot() {
        val noise = kotlin.random.Random(7).nextBytes(4_000_000)
        val ordinary = noise + "atlas_grid_scroll Choreographer#doFrame /data/app/base.apk libhwui.so".toByteArray()
        assertNull(UsageUploadPrivacy.traceFinding(ordinary))
        for (private in listOf("content://media/external/images/media/1", "/storage/emulated/0/x", "Strand 2024.jpg"))
            assertTrue(private, UsageUploadPrivacy.traceFinding(ordinary + byteArrayOf(0) + private.toByteArray() + byteArrayOf(0)) != null)
    }

    @Test fun statusLineNamesTheRealReason() {
        fun line(s: UsageUploadState) = usageUploadStatus(s, ZoneOffset.UTC, Locale.UK)
        val on = UsageUploadState(on = true, keySet = true)
        assertEquals("Waiting for Wi-Fi and charging", line(on))
        assertEquals("Waiting for an upload key", line(on.copy(keySet = false)))
        assertEquals("Last upload: 21 Dec, 03:12", line(on.copy(lastOkMs = now.toInstant(ZoneOffset.UTC).toEpochMilli())))
        assertEquals("Upload failed: HTTP 401 Bad credentials", line(on.copy(lastOkMs = 1, lastFailure = "HTTP 401 Bad credentials")))
    }
}
