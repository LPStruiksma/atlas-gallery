package nl.atlas.gallery.featureaiedit.provider.selfhost

import nl.atlas.gallery.featureaiedit.provider.*
import nl.atlas.gallery.featureaiedit.provider.hosted.*
import nl.atlas.gallery.featureaiedit.settings.KeyCheckOutcome
import nl.atlas.gallery.featureaiedit.settings.ProviderAuthType
import nl.atlas.gallery.featureaiedit.settings.ProviderKeyChecker
import nl.atlas.gallery.featureaiedit.settings.ProviderKind
import nl.atlas.gallery.featureaiedit.settings.ProviderProfile
import nl.atlas.gallery.featureaiedit.settings.ProviderRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * AIE-MULTI-4 (#1847) fake-server JVM tests: full RunPod serverless lifecycle against a loopback
 * HTTP server. Zero external network, zero credentials, synthetic 8x8 PNGs only.
 */
class RunPodProviderTest {
    private val servers = mutableListOf<FakeProviderServer>()
    private val folders = mutableListOf<File>()

    @After fun cleanUp() {
        servers.forEach { it.close() }
        folders.forEach { it.deleteRecursively() }
    }

    private val basicWorkflow = """{
      "1": {"class_type": "LoadImage", "inputs": {"image": "{{image}}"}},
      "2": {"class_type": "CLIPTextEncode", "inputs": {"text": "{{prompt}}"}},
      "3": {"class_type": "KSampler", "inputs": {"seed": "{{seed}}", "steps": "{{steps}}", "cfg": "{{guidance}}"}},
      "9": {"class_type": "SaveImage", "inputs": {"filename_prefix": "atlas"}}
    }"""

    private val simpleWorkflow = """{
      "1": {"class_type": "LoadImage", "inputs": {"image": "{{image}}"}},
      "2": {"class_type": "CLIPTextEncode", "inputs": {"text": "{{prompt}}"}},
      "3": {"class_type": "KSampler", "inputs": {"seed": "{{seed}}"}},
      "9": {"class_type": "SaveImage", "inputs": {"filename_prefix": "atlas"}}
    }"""

    private val syntheticKey = listOf("synthetic", "runpod", "key", "1847").joinToString("-")

    private fun tempDir(): File = Files.createTempDirectory("atlas-runpod-test").toFile().also { folders += it }

    private fun editRequest(options: Map<CapabilityKey, OptionValue> = emptyMap()): ImageEditRequest =
        ImageEditRequest(
            source = EditImage("synthetic://source", 8, 8, ImageFormat.PNG),
            instruction = "Make the sky golden",
            output = OutputSpec(8, 8, ImageFormat.PNG, candidates = 1),
            options = options
        )

    @Test fun fullLifecycleQueueToProgressToCompletedBase64() {
        val outPng = SyntheticPng.encode(8, 8)
        val outB64 = Base64.getEncoder().encodeToString(outPng)
        val polls = AtomicInteger(0)
        val server = FakeProviderServer { req ->
            when {
                req.method == "POST" && req.path == "/v2/ep_abc123/run" ->
                    FakeResponse.json("""{"id":"job-9001","status":"IN_QUEUE"}""")
                req.method == "GET" && req.path == "/v2/ep_abc123/status/job-9001" -> {
                    when (polls.incrementAndGet()) {
                        1 -> FakeResponse.json("""{"id":"job-9001","status":"IN_QUEUE"}""", delayMs = 40)
                        2 -> FakeResponse.json("""{"id":"job-9001","status":"IN_PROGRESS"}""", delayMs = 40)
                        else -> FakeResponse.json(
                            """{"id":"job-9001","status":"COMPLETED","output":{"images":[{"filename":"out.png","type":"base64","data":"$outB64"}]}}"""
                        )
                    }
                }
                else -> FakeResponse.json("{}", 404)
            }
        }.also { servers += it }

        val dir = tempDir()
        val provider = RunPodProvider(
            endpointId = "ep_abc123",
            apiKey = { syntheticKey },
            workflowJson = simpleWorkflow,
            images = SyntheticImageLoader(SyntheticPng.encode(8, 8)),
            outputDirectory = dir,
            transport = server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 20,
            modelId = "qwen-image-edit-2511"
        )

        val acceptedHandle = AtomicReference<RemoteHandle?>()
        val beforeSendCount = AtomicInteger(0)
        val journal = object : SubmitJournal {
            override fun beforeSend(): Boolean { beforeSendCount.incrementAndGet(); return true }
            override fun remoteAccepted(handle: RemoteHandle) { acceptedHandle.set(handle) }
        }

        val snapshots = mutableListOf<JobSnapshot>()
        val outcome = provider.submit(editRequest(), journal).stream(maxPolls = 200) { snapshots += it }

        assertTrue("expected Success, got $outcome", outcome is EditOutcome.Success)
        val success = outcome as EditOutcome.Success
        assertEquals("qwen-image-edit-2511", success.providerModel)
        assertEquals("worker-comfyui-v5", success.providerVersion)
        assertEquals(1, success.images.size)
        val file = File(success.images[0].handle)
        assertTrue(file.isFile)
        assertArrayEquals(outPng, file.readBytes())
        assertEquals(1, beforeSendCount.get())
        assertEquals(RemoteHandle("runpod:ep_abc123", "ep_abc123", "job-9001"), acceptedHandle.get())

        val pending = snapshots.filterIsInstance<JobSnapshot.Pending>()
        assertTrue("IN_QUEUE must report startingGpu=true; saw $pending", pending.any { it.startingGpu })
        assertTrue("IN_PROGRESS must clear startingGpu; saw $pending", pending.any { !it.startingGpu && (it.progress ?: 0.0) >= 0.5 })

        val posts = server.requests.filter { it.method == "POST" && it.path == "/v2/ep_abc123/run" }
        assertEquals(1, posts.size)
        assertEquals(RunPodWire.HOST, posts[0].host)
        assertEquals("Bearer $syntheticKey", posts[0].headers["authorization"])
        assertTrue(posts[0].text.contains("Make the sky golden"))
        assertTrue(posts[0].text.contains("source.png"))
    }

    @Test fun failedStatusRetainsRawRunPodErrorAndMarksAnswered() {
        val rawReason = "CUDA out of memory while loading qwen_image_edit_2511_bf16.safetensors"
        val server = FakeProviderServer { req ->
            when {
                req.method == "POST" && req.path == "/v2/ep_fail/run" ->
                    FakeResponse.json("""{"id":"job-fail-1","status":"IN_QUEUE"}""")
                req.method == "GET" && req.path == "/v2/ep_fail/status/job-fail-1" ->
                    FakeResponse.json("""{"id":"job-fail-1","status":"FAILED","error":"$rawReason"}""")
                else -> FakeResponse.json("{}", 404)
            }
        }.also { servers += it }

        val provider = RunPodProvider(
            endpointId = "ep_fail",
            apiKey = { syntheticKey },
            workflowJson = simpleWorkflow,
            images = SyntheticImageLoader(SyntheticPng.encode(8, 8)),
            outputDirectory = tempDir(),
            transport = server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5
        )
        val outcome = provider.submit(editRequest()).await(200)
        assertTrue("expected Failed, got $outcome", outcome is EditOutcome.Failed)
        val failed = outcome as EditOutcome.Failed
        assertEquals(FailureKind.SERVER, failed.kind)
        assertEquals(Delivery.ANSWERED, failed.delivery)
        assertTrue("raw error must be retained verbatim: ${failed.message}", failed.message.contains(rawReason))
        assertFalse(failed.message.contains(syntheticKey))
    }

    @Test fun timedOutStatusRetainsRawReasonWithTimeoutKind() {
        val server = FakeProviderServer { req ->
            when {
                req.method == "POST" && req.path == "/v2/ep_to/run" ->
                    FakeResponse.json("""{"id":"job-to-1","status":"IN_QUEUE"}""")
                req.method == "GET" && req.path == "/v2/ep_to/status/job-to-1" ->
                    FakeResponse.json("""{"id":"job-to-1","status":"TIMED_OUT","error":"Worker execution exceeded 300s"}""")
                else -> FakeResponse.json("{}", 404)
            }
        }.also { servers += it }

        val provider = RunPodProvider(
            endpointId = "ep_to",
            apiKey = { syntheticKey },
            workflowJson = simpleWorkflow,
            images = SyntheticImageLoader(SyntheticPng.encode(8, 8)),
            outputDirectory = tempDir(),
            transport = server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5
        )
        val outcome = provider.submit(editRequest()).await(200) as EditOutcome.Failed
        assertEquals(FailureKind.TIMEOUT, outcome.kind)
        assertEquals(Delivery.ANSWERED, outcome.delivery)
        assertTrue(outcome.message.contains("Worker execution exceeded 300s"))
    }

    @Test fun cancelWhileQueuedCallsRemoteCancelEndpoint() {
        val queued = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val server = FakeProviderServer { req ->
            when {
                req.method == "POST" && req.path == "/v2/ep_cancel/run" ->
                    FakeResponse.json("""{"id":"job-c-7","status":"IN_QUEUE"}""")
                req.method == "GET" && req.path == "/v2/ep_cancel/status/job-c-7" -> {
                    queued.countDown()
                    FakeResponse.json("""{"id":"job-c-7","status":"IN_QUEUE"}""")
                }
                req.method == "POST" && req.path == "/v2/ep_cancel/cancel/job-c-7" -> {
                    cancelled.countDown()
                    FakeResponse.json("""{"id":"job-c-7","status":"CANCELLED"}""")
                }
                else -> FakeResponse.json("{}", 404)
            }
        }.also { servers += it }

        val provider = RunPodProvider(
            endpointId = "ep_cancel",
            apiKey = { syntheticKey },
            workflowJson = simpleWorkflow,
            images = SyntheticImageLoader(SyntheticPng.encode(8, 8)),
            outputDirectory = tempDir(),
            transport = server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 50
        )
        val job = provider.submit(editRequest())
        assertTrue("worker must enter IN_QUEUE", queued.await(5, TimeUnit.SECONDS))
        job.cancel()
        assertEquals(JobSnapshot.Completed(EditOutcome.Cancelled), job.poll())
        assertTrue("remote /cancel must be called", cancelled.await(5, TimeUnit.SECONDS))
    }

    @Test fun malformedS3LegacyAndNonImageOutputsAreRefusedAndCleaned() {
        val invalidPayloads = listOf(
            // s3_url must be refused
            """{"id":"j1","status":"COMPLETED","output":{"images":[{"filename":"x.png","type":"s3_url","data":"https://evil.example/x.png"}]}}""",
            // legacy v4 output.message must be refused
            """{"id":"j1","status":"COMPLETED","output":{"message":"${Base64.getEncoder().encodeToString(SyntheticPng.encode(8, 8))}"}}""",
            // invalid base64
            """{"id":"j1","status":"COMPLETED","output":{"images":[{"filename":"x.png","type":"base64","data":"%%%not-base64%%%"}]}}""",
            // valid base64 of non-image bytes (must delete downloaded candidate)
            """{"id":"j1","status":"COMPLETED","output":{"images":[{"filename":"x.png","type":"base64","data":"${Base64.getEncoder().encodeToString("not-a-png".toByteArray())}"}]}}"""
        )
        for ((index, replyBody) in invalidPayloads.withIndex()) {
            val server = FakeProviderServer { req ->
                when {
                    req.method == "POST" -> FakeResponse.json("""{"id":"j1","status":"IN_QUEUE"}""")
                    req.method == "GET" -> FakeResponse.json(replyBody)
                    else -> FakeResponse.json("{}", 404)
                }
            }.also { servers += it }
            val dir = tempDir()
            val provider = RunPodProvider(
                endpointId = "ep_bad$index",
                apiKey = { syntheticKey },
                workflowJson = simpleWorkflow,
                images = SyntheticImageLoader(SyntheticPng.encode(8, 8)),
                outputDirectory = dir,
                transport = server.transport(),
                pollWaitMs = 20,
                pollIntervalMs = 5
            )
            val outcome = provider.submit(editRequest()).await(200)
            assertTrue("case $index must fail; got $outcome", outcome is EditOutcome.Failed)
            assertEquals("case $index must leave no orphaned output files", 0, dir.listFiles().orEmpty().size)
        }
    }

    @Test fun largeBase64DataUriStreamsThroughFileWithoutHeapJson() {
        // Generate an image > 65 KB so HostedJsonFile produces a LargeJsonString, wrapped in data URI.
        val largePng = SyntheticPng.encode(220, 220)
        val b64 = Base64.getEncoder().encodeToString(largePng)
        assertTrue("expected >65536 base64 chars, got ${b64.length}", b64.length > 65_536)
        val server = FakeProviderServer { req ->
            when {
                req.method == "POST" -> FakeResponse.json("""{"id":"job-large","status":"IN_QUEUE"}""")
                req.method == "GET" -> FakeResponse.json(
                    """{"id":"job-large","status":"COMPLETED","output":{"images":[{"filename":"big.png","type":"base64","data":"data:image/png;base64,$b64"}]}}"""
                )
                else -> FakeResponse.json("{}", 404)
            }
        }.also { servers += it }

        val provider = RunPodProvider(
            endpointId = "ep_large",
            apiKey = { syntheticKey },
            workflowJson = simpleWorkflow,
            images = SyntheticImageLoader(SyntheticPng.encode(8, 8)),
            outputDirectory = tempDir(),
            transport = server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5
        )
        val outcome = provider.submit(editRequest()).await(200)
        assertTrue("expected Success for streamed data-URI base64, got $outcome", outcome is EditOutcome.Success)
        val saved = File((outcome as EditOutcome.Success).images.single().handle)
        assertArrayEquals(largePng, saved.readBytes())
    }

    @Test fun resumePollsExistingJobWithoutSendingDuplicateRunPost() {
        val outPng = SyntheticPng.encode(8, 8)
        val outB64 = Base64.getEncoder().encodeToString(outPng)
        val server = FakeProviderServer { req ->
            when {
                req.method == "GET" && req.path == "/v2/ep_res/status/job-prev-42" ->
                    FakeResponse.json(
                        """{"id":"job-prev-42","status":"COMPLETED","output":{"images":[{"filename":"r.png","type":"base64","data":"$outB64"}]}}"""
                    )
                else -> FakeResponse.json("{}", 404)
            }
        }.also { servers += it }

        val provider = RunPodProvider(
            endpointId = "ep_res",
            apiKey = { syntheticKey },
            workflowJson = simpleWorkflow,
            images = SyntheticImageLoader(outPng),
            outputDirectory = tempDir(),
            transport = server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5
        )
        // Foreign provider/endpoint handles are refused.
        assertNull(provider.resume(RemoteHandle("runpod:other", "ep_res", "job-prev-42")))
        assertNull(provider.resume(RemoteHandle("runpod:ep_res", "other", "job-prev-42")))
        assertNull(provider.resume(RemoteHandle("runpod:ep_res", "ep_res", "../evil")))

        val resumed = requireNotNull(provider.resume(RemoteHandle("runpod:ep_res", "ep_res", "job-prev-42")))
        val outcome = resumed.await(200)
        assertTrue("expected resumed Success, got $outcome", outcome is EditOutcome.Success)
        assertFalse("resume must never POST /run", server.requests.any { it.method == "POST" })
    }

    @Test fun sidecarOptionsBindCustomAndDefaultValuesAndRejectOutOfRange() {
        val outPng = SyntheticPng.encode(8, 8)
        val outB64 = Base64.getEncoder().encodeToString(outPng)
        val server = FakeProviderServer { req ->
            when {
                req.method == "POST" -> FakeResponse.json("""{"id":"job-opt","status":"IN_QUEUE"}""")
                req.method == "GET" -> FakeResponse.json(
                    """{"id":"job-opt","status":"COMPLETED","output":{"images":[{"filename":"o.png","type":"base64","data":"$outB64"}]}}"""
                )
                else -> FakeResponse.json("{}", 404)
            }
        }.also { servers += it }

        val schema = requireNotNull(RunPodWorkflowCatalog.parseSchema("""{
          "schema_version": 1,
          "id": "test-wf",
          "display_name": "Test WF",
          "workflow_asset": "test.json",
          "license": "Apache-2.0",
          "source": "https://docs.comfy.org/test",
          "verified_on": "2026-12-13",
          "required_models": ["m.safetensors"],
          "options": {
            "steps": {"type": "integer", "label": "Steps", "placeholder": "{{steps}}", "min": 1, "max": 50, "default": 20},
            "guidance": {"type": "decimal", "label": "Guidance", "placeholder": "{{guidance}}", "min": 0.5, "max": 20.0, "default": 2.5}
          }
        }"""))

        val provider = RunPodProvider(
            endpointId = "ep_opt",
            apiKey = { syntheticKey },
            workflowJson = basicWorkflow,
            images = SyntheticImageLoader(outPng),
            outputDirectory = tempDir(),
            transport = server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5,
            modelId = "test-wf",
            sidecar = schema
        )

        // Out-of-range steps rejected locally with NOT_SENT.
        val bad = provider.submit(editRequest(mapOf(CapabilityKey("steps") to OptionValue.IntegerValue(99)))).await(50)
        assertTrue(bad is EditOutcome.Failed)
        assertEquals(FailureKind.INVALID_REQUEST, (bad as EditOutcome.Failed).kind)
        assertEquals(Delivery.NOT_SENT, bad.delivery)
        assertEquals(0, server.requests.size)

        // Valid custom steps + default guidance bound as JSON numbers.
        val ok = provider.submit(editRequest(mapOf(
            CapabilityKey("steps") to OptionValue.IntegerValue(12),
            CapabilityKey("seed") to OptionValue.IntegerValue(77)
        ))).await(200)
        assertTrue("expected Success, got $ok", ok is EditOutcome.Success)
        val postBody = server.requests.first { it.method == "POST" }.text
        assertTrue(postBody.contains("\"steps\":12"))
        assertTrue(postBody.contains("\"cfg\":2.5"))
        assertTrue(postBody.contains("\"seed\":77"))
    }

    @Test fun keyCheckUsesDocumentedFreeHealthEndpointWithBearerAuth() {
        val preset = ProviderRegistry.RUNPOD_PRESET
        val profile = ProviderProfile(
            id = "rp-1",
            name = preset.title,
            baseUrl = RunPodWire.baseUrl("ep_health_1")!!,
            authType = preset.authType,
            headerName = preset.headerName,
            kind = ProviderKind.RUNPOD
        )
        fun checkStatus(httpStatus: Int, body: String = "{}"): Pair<KeyCheckOutcome, List<FakeRequest>> {
            val server = FakeProviderServer { FakeResponse.json(body, httpStatus) }.also { servers += it }
            val checker = ProviderKeyChecker(server.transport())
            return checker.check(profile, syntheticKey, preset.keyCheck) to server.requests.toList()
        }

        val (okOutcome, okReqs) = checkStatus(200, """{"jobs":{"inQueue":0},"workers":{"idle":0}}""")
        assertEquals(KeyCheckOutcome.WORKS, okOutcome)
        assertEquals(1, okReqs.size)
        assertEquals("GET", okReqs[0].method)
        assertEquals("/v2/ep_health_1/health", okReqs[0].path)
        assertEquals(RunPodWire.HOST, okReqs[0].host)
        assertEquals("Bearer $syntheticKey", okReqs[0].headers["authorization"])

        assertEquals(KeyCheckOutcome.REJECTED, checkStatus(401).first)
        assertEquals(KeyCheckOutcome.REJECTED, checkStatus(403).first)
        assertEquals(KeyCheckOutcome.REJECTED, checkStatus(404).first)
        assertEquals(KeyCheckOutcome.NOT_RESPONDING, checkStatus(500).first)
    }

    @Test fun non2xxRunAndStatusFailuresPreserveStatusCodePhaseAndRawErrorBody() {
        val run404Body = """{"error":"Endpoint ep_missing not found"}"""
        val run404Server = FakeProviderServer {
            FakeResponse.json(run404Body, status = 404)
        }.also { servers += it }
        val run404Provider = RunPodProvider(
            endpointId = "ep_missing",
            apiKey = { syntheticKey },
            workflowJson = simpleWorkflow,
            images = SyntheticImageLoader(SyntheticPng.encode(8, 8)),
            outputDirectory = tempDir(),
            transport = run404Server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5
        )
        val run404 = run404Provider.submit(editRequest()).await(100) as EditOutcome.Failed
        assertEquals(FailureKind.INVALID_REQUEST, run404.kind)
        assertFalse(run404.retryable)
        assertEquals(Delivery.ANSWERED, run404.delivery)
        assertTrue("expected status=404 in ${run404.message}", run404.message.contains("status=404"))
        assertTrue("expected code=INVALID_REQUEST in ${run404.message}", run404.message.contains("code=INVALID_REQUEST"))
        assertTrue("expected phase= in ${run404.message}", run404.message.contains("phase="))
        assertTrue("expected raw body in ${run404.message}", run404.message.contains("Endpoint ep_missing not found"))
        assertFalse(run404.message.contains(syntheticKey))

        val run500Body = """{"error":"Worker failed to initialize ComfyUI: missing checkpoint"}"""
        val run500Server = FakeProviderServer {
            FakeResponse.json(run500Body, status = 500)
        }.also { servers += it }
        val run500Provider = RunPodProvider(
            endpointId = "ep_err500",
            apiKey = { syntheticKey },
            workflowJson = simpleWorkflow,
            images = SyntheticImageLoader(SyntheticPng.encode(8, 8)),
            outputDirectory = tempDir(),
            transport = run500Server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5
        )
        val run500 = run500Provider.submit(editRequest()).await(100) as EditOutcome.Failed
        assertEquals(FailureKind.SERVER, run500.kind)
        assertTrue(run500.retryable)
        assertEquals(Delivery.UNCERTAIN, run500.delivery)
        assertTrue("expected status=500 in ${run500.message}", run500.message.contains("status=500"))
        assertTrue("expected raw body in ${run500.message}", run500.message.contains("missing checkpoint"))

        val status502Body = """{"error":"Upstream queue gateway timeout"}"""
        val status502Server = FakeProviderServer { req ->
            when {
                req.method == "POST" -> FakeResponse.json("""{"id":"job-s502","status":"IN_QUEUE"}""")
                req.method == "GET" -> FakeResponse.json(status502Body, status = 502)
                else -> FakeResponse.json("{}", 404)
            }
        }.also { servers += it }
        val status502Provider = RunPodProvider(
            endpointId = "ep_s502",
            apiKey = { syntheticKey },
            workflowJson = simpleWorkflow,
            images = SyntheticImageLoader(SyntheticPng.encode(8, 8)),
            outputDirectory = tempDir(),
            transport = status502Server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5
        )
        val status502 = status502Provider.submit(editRequest()).await(100) as EditOutcome.Failed
        assertEquals(FailureKind.SERVER, status502.kind)
        assertTrue(status502.retryable)
        assertEquals(Delivery.UNCERTAIN, status502.delivery)
        assertTrue("expected status=502 in ${status502.message}", status502.message.contains("status=502"))
        assertTrue("expected raw body in ${status502.message}", status502.message.contains("Upstream queue gateway timeout"))

        val resume404Body = """{"error":"Job expired after 30 minutes"}"""
        val resume404Server = FakeProviderServer {
            FakeResponse.json(resume404Body, status = 404)
        }.also { servers += it }
        val resume404Provider = RunPodProvider(
            endpointId = "ep_r404",
            apiKey = { syntheticKey },
            workflowJson = simpleWorkflow,
            images = SyntheticImageLoader(SyntheticPng.encode(8, 8)),
            outputDirectory = tempDir(),
            transport = resume404Server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5
        )
        val resume404 = requireNotNull(
            resume404Provider.resume(RemoteHandle("runpod:ep_r404", "ep_r404", "job-expired"))
        ).await(100) as EditOutcome.Failed
        assertEquals(FailureKind.CANNOT_CHECK, resume404.kind)
        assertTrue("expected LOOKUP_REFUSED in ${resume404.message}", resume404.message.contains("LOOKUP_REFUSED"))
        assertTrue("expected status=404 in ${resume404.message}", resume404.message.contains("status=404"))
        assertTrue("expected raw body in ${resume404.message}", resume404.message.contains("Job expired after 30 minutes"))
    }

    @Test fun sizeOptionDownscalesSourceBeforeUploadAndGuardsMaskResize() {
        val outPng = SyntheticPng.encode(8, 8)
        val outB64 = Base64.getEncoder().encodeToString(outPng)
        val server = FakeProviderServer { req ->
            when {
                req.method == "POST" -> FakeResponse.json("""{"id":"job-sz","status":"IN_QUEUE"}""")
                req.method == "GET" -> FakeResponse.json(
                    """{"id":"job-sz","status":"COMPLETED","output":{"images":[{"filename":"o.png","type":"base64","data":"$outB64"}]}}"""
                )
                else -> FakeResponse.json("{}", 404)
            }
        }.also { servers += it }

        val schema = requireNotNull(RunPodWorkflowCatalog.parseSchema("""{
          "schema_version": 1,
          "id": "size-wf",
          "display_name": "Size WF",
          "workflow_asset": "size.json",
          "license": "Apache-2.0",
          "source": "https://docs.comfy.org/test",
          "verified_on": "2026-12-13",
          "required_models": ["m.safetensors"],
          "options": {
            "steps": {"type": "integer", "label": "Steps", "placeholder": "{{steps}}", "min": 1, "max": 50, "default": 20},
            "guidance": {"type": "decimal", "label": "Guidance", "placeholder": "{{guidance}}", "min": 0.5, "max": 20.0, "default": 2.5},
            "size": {"type": "choices", "label": "Max input size", "values": ["original", "1024", "1328"], "default": "original"}
          }
        }"""))

        val observedPlans = mutableListOf<ResizePlan>()
        val dynamicLoader = SourceImageLoader { image, plan ->
            observedPlans += plan
            val (w, h) = when (plan) {
                ResizePlan.Keep -> image.width to image.height
                is ResizePlan.Downscale -> plan.width to plan.height
            }
            EncodedImage(SyntheticPng.encode(w, h), ImageFormat.PNG)
        }

        val provider = RunPodProvider(
            endpointId = "ep_size",
            apiKey = { syntheticKey },
            workflowJson = basicWorkflow,
            images = dynamicLoader,
            outputDirectory = tempDir(),
            transport = server.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5,
            modelId = "size-wf",
            sidecar = schema
        )

        // 2048x1024 with size="1024" must downscale to 1024x512 before encoding and upload.
        val downscaleReq = ImageEditRequest(
            source = EditImage("synthetic://large", 2048, 1024, ImageFormat.PNG),
            instruction = "Warm light",
            output = OutputSpec(1024, 512, ImageFormat.PNG, candidates = 1),
            options = mapOf(CapabilityKey("size") to OptionValue.TextValue("1024"))
        )
        val downscaleOutcome = provider.submit(downscaleReq).await(200)
        assertTrue("expected Success, got $downscaleOutcome", downscaleOutcome is EditOutcome.Success)
        assertEquals(ResizePlan.Downscale(1024, 512), observedPlans.last())

        val postJson = SelfHostedWire.objectReply(server.requests.last { it.method == "POST" }.body)!!
        val uploadedImages = SelfHostedWire.list(SelfHostedWire.map(postJson["input"])?.get("images"))!!
        val uploadedB64 = SelfHostedWire.map(uploadedImages.single())?.get("image") as String
        val uploadedProbe = requireNotNull(ImageProbe.probe(Base64.getDecoder().decode(uploadedB64)))
        assertEquals(1024, uploadedProbe.width)
        assertEquals(512, uploadedProbe.height)

        // Already smaller than 1024 (640x480) must keep original dimensions (no upscaling).
        val smallReq = ImageEditRequest(
            source = EditImage("synthetic://small", 640, 480, ImageFormat.PNG),
            instruction = "Warm light",
            output = OutputSpec(640, 480, ImageFormat.PNG, candidates = 1),
            options = mapOf(CapabilityKey("size") to OptionValue.TextValue("1024"))
        )
        val smallOutcome = provider.submit(smallReq).await(200)
        assertTrue("expected Success, got $smallOutcome", smallOutcome is EditOutcome.Success)
        assertEquals(ResizePlan.Keep, observedPlans.last())

        // Mask + downscale from size option must fail closed before sending (mask cannot be misaligned).
        val maskWorkflow = """{
          "1": {"class_type": "LoadImage", "inputs": {"image": "{{image}}"}},
          "2": {"class_type": "LoadImage", "inputs": {"image": "{{mask}}"}},
          "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "{{prompt}}"}},
          "4": {"class_type": "KSampler", "inputs": {"seed": "{{seed}}", "steps": "{{steps}}", "cfg": "{{guidance}}"}}
        }"""
        val maskServer = FakeProviderServer { FakeResponse.json("{}", 500) }.also { servers += it }
        val maskProvider = RunPodProvider(
            endpointId = "ep_mask_sz",
            apiKey = { syntheticKey },
            workflowJson = maskWorkflow,
            images = dynamicLoader,
            outputDirectory = tempDir(),
            transport = maskServer.transport(),
            pollWaitMs = 20,
            pollIntervalMs = 5,
            modelId = "size-wf",
            sidecar = schema
        )
        val maskReq = ImageEditRequest(
            source = EditImage("synthetic://masked", 2048, 1024, ImageFormat.PNG),
            mask = EditImage("synthetic://mask", 2048, 1024, ImageFormat.PNG),
            instruction = "Fill masked area",
            output = OutputSpec(2048, 1024, ImageFormat.PNG, candidates = 1),
            options = mapOf(CapabilityKey("size") to OptionValue.TextValue("1024"))
        )
        val maskOutcome = maskProvider.submit(maskReq).await(100) as EditOutcome.Failed
        assertEquals(FailureKind.INVALID_REQUEST, maskOutcome.kind)
        assertEquals(Delivery.NOT_SENT, maskOutcome.delivery)
        assertEquals(RejectionReason.UNSAFE_MASK_RESIZE.name, maskOutcome.message)
        assertEquals(0, maskServer.requests.size)
    }
}
