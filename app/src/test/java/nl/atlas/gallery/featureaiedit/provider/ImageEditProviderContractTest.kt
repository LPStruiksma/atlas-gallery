package nl.atlas.gallery.featureaiedit.provider

import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Adapter authors extend this with a deterministic fixture; no network or credentials in the suite. */
abstract class ImageEditProviderContract {
    enum class Fixture { SUCCESS, REFUSAL, FAILURE, SLOW_ASYNC, CANCELLABLE_ASYNC }

    /** The adapter over [fixture], with its worker on [executor], or on its own thread when that is null. */
    protected abstract fun providerFor(fixture: Fixture, executor: Executor? = null): ImageEditProvider

    /** What the newest fixture's loopback server was asked so far; empty without a server. */
    protected open fun requestsSeen(): List<String> = emptyList()

    protected fun request(candidates: Int = 1) = ImageEditRequest(
        source = EditImage("synthetic-source", 8, 8, ImageFormat.PNG, List(64) { 0xff446688.toInt() }),
        instruction = "Tint the synthetic pixels",
        output = OutputSpec(8, 8, ImageFormat.PNG, candidates)
    )

    @Test fun successHonorsOutputAndProvenance() {
        val provider = providerFor(Fixture.SUCCESS)
        val outcome = provider.submit(request()).await() as EditOutcome.Success
        assertEquals(1, outcome.images.size)
        assertEquals(8, outcome.images.single().width)
        assertEquals(8, outcome.images.single().height)
        assertEquals(ImageFormat.PNG, outcome.images.single().format)
        assertTrue(outcome.providerModel.isNotBlank())
        assertTrue(outcome.providerVersion.isNotBlank())
    }

    @Test fun providerRefusalIsNotTransportFailure() {
        val result = providerFor(Fixture.REFUSAL).submit(request()).await()
        assertTrue(result is EditOutcome.Refused)
        assertTrue((result as EditOutcome.Refused).providerCode.isNotEmpty())
    }

    @Test fun failuresKeepTypedKindAndRetryability() {
        val result = providerFor(Fixture.FAILURE).submit(request()).await()
        assertTrue(result is EditOutcome.Failed)
        val failure = result as EditOutcome.Failed
        assertEquals(FailureKind.NETWORK, failure.kind)
        assertTrue(failure.retryable)
    }

    @Test fun cancellationIsIdempotentAndTerminal() {
        val provider = providerFor(Fixture.CANCELLABLE_ASYNC)
        assertTrue(provider.capabilities().supportsAsync)
        val job = provider.submit(request())
        assertTrue(job.poll() is JobSnapshot.Pending)
        job.cancel()
        job.cancel()
        assertEquals(EditOutcome.Cancelled, (job.poll() as JobSnapshot.Completed).outcome)
    }

    @Test fun awaitingPastBoundReportsTimeoutAndCancelsUnderlyingWork() {
        val job = providerFor(Fixture.SLOW_ASYNC).submit(request())
        val outcome = job.await(maxPolls = 2)
        assertEquals(FailureKind.TIMEOUT, (outcome as EditOutcome.Failed).kind)
        assertTrue(outcome.retryable)
        assertEquals(EditOutcome.Cancelled, (job.poll() as JobSnapshot.Completed).outcome)
    }

    /** One streamed CANCELLABLE_ASYNC job. Its toString is the trace in every failure message. */
    protected data class Streamed(
        val maxPolls: Int, val startAfterPending: Int, val result: EditOutcome, val events: List<JobSnapshot>,
        val hasWorker: Boolean, val workerStarted: Boolean,
        val requestsBeforeWorker: List<String>, val requests: List<String>
    )

    /**
     * Streams the fixture and starts its worker only once [startAfterPending] Pending events were
     * seen, so neither the caller's nor the worker's scheduling decides the result.
     *
     * For the mock a poll is a step; for every other adapter it is a short real wait, which makes
     * [maxPolls] a time budget. Six polls of 50 ms ran out on a loaded runner before a 120 ms reply
     * was in (#1313 for fal, PR #2265 for Gemini); 200 is still a bound, not a wait.
     */
    protected fun stream(maxPolls: Int = 200, startAfterPending: Int = 1): Streamed {
        val events = mutableListOf<JobSnapshot>()
        var worker: Runnable? = null
        var pending = 0
        var started = false
        val job = providerFor(Fixture.CANCELLABLE_ASYNC, Executor { worker = it }).submit(request())
        val held = worker
        val before = requestsSeen()
        val result = job.stream(maxPolls) { event ->
            events.add(event)
            if (event is JobSnapshot.Pending && ++pending == startAfterPending && held != null) {
                started = true
                Thread(held, "contract-deferred-worker").apply { isDaemon = true; start() }
            }
        }
        return Streamed(maxPolls, startAfterPending, result, events, held != null, started, before, requestsSeen())
    }

    @Test fun streamingReportsPendingAndOneTerminalEvent() {
        val s = stream()
        assertTrue("expected streaming success: $s", s.result is EditOutcome.Success)
        assertTrue("expected pending event: $s", s.events.any { it is JobSnapshot.Pending })
        assertEquals("expected exactly one terminal event: $s", 1, s.events.count { it is JobSnapshot.Completed })
        assertEquals("expected matching terminal event last: $s", JobSnapshot.Completed(s.result), s.events.last())
    }

    @Test fun streamingBudgetSurvivesControlledWorkerSchedulingDelay() {
        // The worker is held until seven Pending events were seen. The former six-poll budget must
        // then time out before any edit is sent, however fast or slow this machine is.
        val short = stream(maxPolls = 6, startAfterPending = 7)
        assumeTrue("this adapter steps per poll and has no worker to hold back", short.hasWorker)
        assertEquals("$short", EditOutcome.Failed(FailureKind.TIMEOUT, retryable = true), short.result)
        assertEquals("$short", 7, short.events.size)
        assertTrue("$short", short.events.take(6).all { it is JobSnapshot.Pending && it == short.events.first() })
        assertEquals("$short", JobSnapshot.Completed(short.result), short.events.last())
        assertFalse("$short", short.workerStarted)
        assertEquals("$short", short.requestsBeforeWorker, short.requests)

        // The same delay and the adapter's real work, now with the success budget.
        val long = stream(startAfterPending = 7)
        assertTrue("$long", long.result is EditOutcome.Success)
        assertTrue("$long", long.events.take(7).all { it is JobSnapshot.Pending })
        assertEquals("$long", 1, long.events.count { it is JobSnapshot.Completed })
        assertEquals("$long", JobSnapshot.Completed(long.result), long.events.last())
        assertTrue("$long", long.workerStarted)
    }

    @Test fun oversizedOrTooManyCandidatesNeverReachProviderEngine() {
        val provider = providerFor(Fixture.SUCCESS)
        val max = provider.capabilities().maxCandidates
        val extra = provider.submit(request(candidates = max + 1)).await()
        assertEquals(FailureKind.INVALID_REQUEST, (extra as EditOutcome.Failed).kind)
        val huge = request().copy(output = OutputSpec(Int.MAX_VALUE, Int.MAX_VALUE, ImageFormat.PNG))
        val overflow = provider.submit(huge).await()
        assertEquals(FailureKind.INVALID_REQUEST, (overflow as EditOutcome.Failed).kind)
    }
}

class MockImageEditProviderContractTest : ImageEditProviderContract() {
    override fun providerFor(fixture: Fixture, executor: Executor?): ImageEditProvider {
        val config = when (fixture) {
            Fixture.SUCCESS -> MockProviderConfig()
            Fixture.REFUSAL -> MockProviderConfig(forcedOutcome = EditOutcome.Refused("SYNTHETIC_REFUSAL", "declined"))
            Fixture.FAILURE -> MockProviderConfig(forcedOutcome = EditOutcome.Failed(FailureKind.NETWORK, true))
            Fixture.SLOW_ASYNC -> MockProviderConfig(pendingPolls = 100)
            Fixture.CANCELLABLE_ASYNC -> MockProviderConfig(pendingPolls = 2)
        }
        return MockImageEditProvider(config)
    }
}

class ImageEditRequestValidatorTest {
    private val caps = MockImageEditProvider().capabilities()
    private val source = EditImage("synthetic-large", 128, 128, ImageFormat.PNG)
    private fun req(image: EditImage = source) = ImageEditRequest(
        source = image, instruction = "Edit", output = OutputSpec(8, 8, ImageFormat.PNG)
    )

    @Test fun oversizeIsRejectedUnlessCallerExplicitlyOptsIntoDownscaling() {
        val denied = ImageEditRequestValidator.validate(req(), caps)
        assertEquals(RejectionReason.INPUT_PIXELS, (denied as Admission.Rejected).reason)
        val planned = ImageEditRequestValidator.validate(
            req().copy(oversizePolicy = OversizePolicy.DOWNSCALE), caps
        ) as Admission.Accepted
        assertTrue(planned.plan.source is ResizePlan.Downscale)
        val size = planned.plan.source as ResizePlan.Downscale
        assertTrue(size.width.toLong() * size.height <= caps.maxInputPixels)
        assertEquals(size.width, size.height)
    }

    @Test fun maskCannotBeSilentlyResizedOrAcceptedWhenUnsupported() {
        val mask = EditImage("synthetic-mask", 128, 128, ImageFormat.PNG)
        val result = ImageEditRequestValidator.validate(req().copy(mask = mask), caps)
        assertEquals(RejectionReason.MASK_UNSUPPORTED, (result as Admission.Rejected).reason)
    }

    @Test fun referenceLimitsAndMultiTurnAreHonest() {
        val reference = EditImage("synthetic-ref", 8, 8, ImageFormat.PNG)
        assertEquals(RejectionReason.REFERENCES_UNSUPPORTED,
            (ImageEditRequestValidator.validate(req(reference).copy(references = listOf(reference)), caps)
                as Admission.Rejected).reason)
        assertEquals(RejectionReason.MULTI_TURN_UNSUPPORTED,
            (ImageEditRequestValidator.validate(req(reference).copy(parentEditId = "previous"), caps)
                as Admission.Rejected).reason)
    }

    @Test fun advancedParameterRequiresTypedSchemaAndValidRange() {
        val key = CapabilityKey("strength")
        val supported = caps.copy(advancedParameters = mapOf(key to OptionSchema.DecimalRange(0.0, 1.0)))
        assertEquals(RejectionReason.UNKNOWN_OPTION,
            (ImageEditRequestValidator.validate(req(EditImage("s", 8, 8, ImageFormat.PNG))
                .copy(options = mapOf(key to OptionValue.DecimalValue(0.5))), caps)
                as Admission.Rejected).reason)
        assertEquals(RejectionReason.INVALID_OPTION,
            (ImageEditRequestValidator.validate(req(EditImage("s", 8, 8, ImageFormat.PNG))
                .copy(options = mapOf(key to OptionValue.TextValue("bad"))), supported)
                as Admission.Rejected).reason)
        assertTrue(ImageEditRequestValidator.validate(req(EditImage("s", 8, 8, ImageFormat.PNG))
            .copy(options = mapOf(key to OptionValue.DecimalValue(0.5))), supported) is Admission.Accepted)
    }

    @Test fun aspectAndMalformedDimensionsRejectWithoutOverflow() {
        val constrained = caps.copy(aspectRange = AspectRange(0.9, 1.1))
        assertEquals(RejectionReason.OUTPUT_ASPECT,
            (ImageEditRequestValidator.validate(
                req(EditImage("s", 8, 8, ImageFormat.PNG))
                    .copy(output = OutputSpec(100, 10, ImageFormat.PNG)), constrained
            ) as Admission.Rejected).reason)
        assertEquals(RejectionReason.INVALID_DIMENSIONS,
            (ImageEditRequestValidator.validate(req(EditImage("s", 0, 8, ImageFormat.PNG)), caps)
                as Admission.Rejected).reason)
    }

    @Test fun syntheticMockModesRenderDeterministicallyWithoutAndroidOrNetwork() {
        val input = EditImage("only-synthetic", 8, 8, ImageFormat.PNG, List(64) { 0xff446688.toInt() + it * 137 })
        for (mode in MockMode.values()) {
            val mock = MockImageEditProvider(MockProviderConfig(mode = mode))
            val request = req(input)
            val first = mock.submit(request).await() as EditOutcome.Success
            val second = mock.submit(request).await() as EditOutcome.Success
            assertEquals(first.images.single().pixels, second.images.single().pixels)
            assertEquals(64, first.images.single().pixels.size)
            assertNotEquals(input.pixels, first.images.single().pixels)
        }
    }
}
