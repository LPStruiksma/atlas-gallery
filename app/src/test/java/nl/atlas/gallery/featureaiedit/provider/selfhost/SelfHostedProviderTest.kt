package nl.atlas.gallery.featureaiedit.provider.selfhost

import nl.atlas.gallery.featureaiedit.network.EditHttpAuth
import nl.atlas.gallery.featureaiedit.network.EditHttpConfig
import nl.atlas.gallery.featureaiedit.provider.*
import nl.atlas.gallery.featureaiedit.provider.hosted.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** Both adapters use real hosted jobs and loopback HTTP, with a fixture-only streaming budget. */
abstract class SelfHostedProviderContract : ImageEditProviderContract() {
    protected val servers = mutableListOf<FakeProviderServer>()
    protected val folders = mutableListOf<File>()
    @After fun clean() { servers.forEach { it.close() }; folders.forEach { it.deleteRecursively() } }

    protected abstract fun providerFor(fixture: Fixture, executor: Executor?): ImageEditProvider
    override fun providerFor(fixture: Fixture): ImageEditProvider = providerFor(fixture, null)

    private var streamingServer: FakeProviderServer? = null
    private var streamingBudget = 0
    private var streamingStartAfter = 0
    private var streamingPending = 0
    private var streamingStarted = false
    private var requestsBeforeWorker = emptyList<String>()

    private fun requests(server: FakeProviderServer): List<String> = synchronized(server.requests) {
        server.requests.map { "${it.method} ${it.host}${it.path}" }
    }

    // As in the fal fixture, observe Pending before releasing the real worker. Keep the
    // normal 30 ms poll wait, but allow a bounded success budget (200 x 30 ms) for socket I/O.
    override fun streamCancellableFixture(onEvent: (JobSnapshot) -> Unit): EditOutcome =
        streamWithDeferredWorker(maxPolls = 200, startAfterPending = 1, onEvent = onEvent)

    private fun streamWithDeferredWorker(
        maxPolls: Int,
        startAfterPending: Int,
        onEvent: (JobSnapshot) -> Unit
    ): EditOutcome {
        streamingBudget = maxPolls
        streamingStartAfter = startAfterPending
        streamingPending = 0
        streamingStarted = false
        var task: Runnable? = null
        val provider = providerFor(Fixture.CANCELLABLE_ASYNC, Executor { task = it })
        val server = servers.last()
        streamingServer = server
        val job = provider.submit(request())
        // AtlasProtocol negotiates capabilities synchronously before scheduling the worker.
        requestsBeforeWorker = requests(server)
        return job.stream(maxPolls = maxPolls) { event ->
            onEvent(event)
            if (event is JobSnapshot.Pending && ++streamingPending == startAfterPending) {
                val worker = checkNotNull(task)
                task = null
                streamingStarted = true
                Thread(worker, "selfhost-contract-deferred-worker").apply { isDaemon = true; start() }
            }
        }
    }

    override fun streamingFixtureTrace(): String =
        "maxPolls=$streamingBudget startAfterPending=$streamingStartAfter " +
            "pending=$streamingPending workerStarted=$streamingStarted " +
            "beforeWorker=$requestsBeforeWorker requests=${requests(checkNotNull(streamingServer))}"

    @Test fun streamingBudgetSurvivesControlledWorkerSchedulingDelay() {
        // Withhold the worker until seven Pending observations. The former six-poll
        // budget must time out without starting the edit, regardless of runner speed.
        val shortEvents = mutableListOf<JobSnapshot>()
        val short = streamWithDeferredWorker(maxPolls = 6, startAfterPending = 7) { shortEvents.add(it) }
        val shortTrace = "outcome=$short events=$shortEvents ${streamingFixtureTrace()}"
        assertEquals(shortTrace, EditOutcome.Failed(FailureKind.TIMEOUT, retryable = true), short)
        assertEquals(shortTrace, List(6) { JobSnapshot.Pending() } + JobSnapshot.Completed(short), shortEvents)
        assertFalse(shortTrace, streamingStarted)
        assertEquals(shortTrace, requestsBeforeWorker, requests(checkNotNull(streamingServer)))
        assertTrue(shortTrace, requestsBeforeWorker.all { it.endsWith("/v1/capabilities") })

        // Identical scheduling delay and real provider I/O, now with the success budget.
        val events = mutableListOf<JobSnapshot>()
        val result = streamWithDeferredWorker(maxPolls = 200, startAfterPending = 7) { events.add(it) }
        val trace = "outcome=$result events=$events ${streamingFixtureTrace()}"
        assertTrue(trace, result is EditOutcome.Success)
        assertEquals(trace, List(7) { JobSnapshot.Pending() }, events.take(7))
        assertEquals(trace, 1, events.count { it is JobSnapshot.Completed })
        assertEquals(trace, JobSnapshot.Completed(result), events.last())
        assertTrue(trace, streamingStarted)
    }
}

/** All wire responses, images and credentials here are synthetic. No external network. */
class AtlasProtocolProviderContractTest : SelfHostedProviderContract() {
    override fun providerFor(fixture: Fixture, executor: Executor?): ImageEditProvider {
        val polls = AtomicInteger()
        val png = SyntheticPng.encode(8, 8)
        val server = FakeProviderServer { req ->
            when {
                req.method == "GET" && req.path == "/v1/capabilities" ->
                    FakeResponse.json(CAPS)
                req.method == "POST" && req.path == "/v1/edits" ->
                    if (fixture == Fixture.FAILURE) FakeResponse(200, dropConnection = true)
                    else FakeResponse.json("""{"id":"0123456789abcdef0123456789abcdef","status":"queued"}""", 202)
                req.method == "GET" && req.path.endsWith("/result") ->
                    FakeResponse(200, png, contentType = "image/png")
                req.method == "GET" && req.path == "/v1/edits/0123456789abcdef0123456789abcdef" -> {
                    val count = polls.incrementAndGet()
                    val status = when (fixture) {
                        Fixture.REFUSAL -> "refused"
                        Fixture.SLOW_ASYNC -> "running"
                        Fixture.CANCELLABLE_ASYNC -> if (count <= 2) "running" else "succeeded"
                        else -> "succeeded"
                    }
                    FakeResponse.json("""{"status":"$status","progress":40,"refusal":{"code":"SYNTHETIC_REFUSAL","message":"never echo"}}""", delayMs = if (fixture == Fixture.CANCELLABLE_ASYNC && count <= 2) 50 else 0)
                }
                req.method == "DELETE" -> FakeResponse.json("""{"status":"cancelled"}""")
                else -> FakeResponse.json("{}", 404)
            }
        }
        servers.add(server)
        val folder = Files.createTempDirectory("atlas-protocol-test").toFile()
        folders.add(folder)
        return AtlasProtocolProvider(
            EditHttpConfig("https://atlas.test/v1/", setOf("atlas.test"), maxAttempts = 1),
            auth = { EditHttpAuth.Bearer("synthetic-key") },
            images = SyntheticImageLoader(png),
            outputDirectory = folder,
            transport = server.transport(),
            pollWaitMs = 30,
            pollIntervalMs = 1,
            executor = executor
        )
    }

    @Test fun rejectsUnknownProtocolVersionsAndNeverUploads() {
        val server = FakeProviderServer {
            FakeResponse.json(CAPS.replace(""""protocol_version":"1.0"""", """"protocol_version":"2.0""""))
        }
        servers.add(server)
        val folder = Files.createTempDirectory("atlas-protocol-bad").toFile()
        folders.add(folder)
        val provider = AtlasProtocolProvider(
            EditHttpConfig("https://atlas.test/v1/", setOf("atlas.test")),
            { EditHttpAuth.Bearer("synthetic") }, SyntheticImageLoader(), folder, server.transport(), 10, 1
        )
        assertFalse(provider.capabilities().supportsInstructionEdit)
        assertEquals(FailureKind.INVALID_REQUEST,
            (provider.submit(request()).await() as EditOutcome.Failed).kind)
        assertFalse(server.requests.any { it.method == "POST" })
    }

    companion object {
        private const val CAPS = """{"schema_version":1,"protocol_version":"1.0",
"provider_id":"fake","display_name":"Fake",
"features":{"instruction_edit":true,"mask_edit":false,"reference_images":{"max_count":0},
"candidates":{"max_count":1},"multi_turn":false,"seed":false,"async_jobs":true,
"streaming":false,"input_formats":["image/png"],"output_formats":["image/png"],
"max_input_pixels":16777216,"max_output_pixels":16777216,"aspect_constraints":null,
"cost_estimate":null},"advanced_parameters":[]}"""
    }
}

class ComfyUiProviderContractTest : SelfHostedProviderContract() {
    override fun providerFor(fixture: Fixture, executor: Executor?): ImageEditProvider {
        val polls = AtomicInteger()
        val image = SyntheticPng.encode(8, 8)
        val server = FakeProviderServer { req ->
            when {
                req.path == "/upload/image" && req.method == "POST" ->
                    FakeResponse.json("""{"name":"upload.png"}""")
                req.path == "/prompt" && req.method == "POST" ->
                    if (fixture == Fixture.FAILURE) FakeResponse(200, dropConnection = true)
                    else FakeResponse.json("""{"prompt_id":"abcdef0123456789abcdef0123456789"}""")
                req.path == "/history/abcdef0123456789abcdef0123456789" -> {
                    val n = polls.incrementAndGet()
                    val entry = when {
                        fixture == Fixture.REFUSAL -> """"atlas_status":"refused","atlas_code":"SYNTHETIC_REFUSAL""""
                        fixture == Fixture.SLOW_ASYNC || (fixture == Fixture.CANCELLABLE_ASYNC && n <= 2) -> ""
                        else -> """"outputs":{"9":{"images":[{"filename":"synthetic.png","subfolder":"","type":"output"}]}}"""
                    }
                    if (entry.isEmpty()) FakeResponse.json("{}", delayMs = if (fixture == Fixture.CANCELLABLE_ASYNC && n <= 2) 50 else 0)
                    else FakeResponse.json("""{"abcdef0123456789abcdef0123456789":{$entry}}""")
                }
                req.path.startsWith("/view?") -> FakeResponse(200, image, contentType = "image/png")
                req.path == "/queue" -> FakeResponse.json("{}")
                else -> FakeResponse.json("{}", 404)
            }
        }
        servers.add(server)
        val folder = Files.createTempDirectory("atlas-comfy-test").toFile()
        folders.add(folder)
        return ComfyUiProvider(
            config = EditHttpConfig("https://comfy.test/", setOf("comfy.test"), maxAttempts = 1),
            auth = { EditHttpAuth.None },
            workflowJson = """{"1":{"class_type":"LoadImage","inputs":{"image":"{{image}}"}},
"2":{"class_type":"CLIPTextEncode","inputs":{"text":"{{prompt}}"}},
"9":{"class_type":"SaveImage","inputs":{"filename_prefix":"atlas"}}}""",
            images = SyntheticImageLoader(image),
            outputDirectory = folder,
            transport = server.transport(),
            viewConnectionFactory = { url: URL ->
                URL("http://127.0.0.1:${server.port}${url.file}").openConnection() as HttpURLConnection
            },
            pollWaitMs = 30,
            pollIntervalMs = 1,
            executor = executor
        )
    }

    @Test fun placeholderBindingDoesNotSubstituteArbitrarySubstrings() {
        val workflow = """{"1":{"class_type":"Test","inputs":{"image":"{{image}}",
"prompt":"{{prompt}}","untouched":"prefix-{{prompt}}","seed":"{{seed}}"}}}"""
        val parsed = ComfyUiProvider.bindWorkflow(workflow, mapOf(
            "{{image}}" to "uploaded.png", "{{prompt}}" to "synthetic instruction", "{{seed}}" to 19L
        ))
        val inputs = ((parsed["1"] as Map<*, *>)["inputs"] as Map<*, *>)
        assertEquals("prefix-{{prompt}}", inputs["untouched"])
        assertEquals("synthetic instruction", inputs["prompt"])
        assertEquals(19L, inputs["seed"])
    }
}
