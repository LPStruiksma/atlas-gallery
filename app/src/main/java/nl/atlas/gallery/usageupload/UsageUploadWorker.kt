package nl.atlas.gallery.usageupload

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.PerformanceReport
import nl.atlas.gallery.PerformanceSession
import nl.atlas.gallery.SpeedTestReportStore
import nl.atlas.gallery.UsageRecorder
import nl.atlas.gallery.captureAtlasDiagnostics
import nl.atlas.gallery.readGalleryMediaGrant

/** One file of a day's upload. [content] is null when there is nothing new to send. */
internal class UploadItem(
    val kind: String,
    val extension: String,
    val content: suspend () -> ByteArray?,
    val onUploaded: () -> Unit = {},
    /** Fixed name for a file made earlier (a trace); null names it by the time of the run. */
    val name: String? = null
)

/** Ends of one run: everything sent, a failure worth another try, or one that needs the owner. */
internal enum class UploadRunResult { DONE, RETRY, FAILED }

/**
 * Sends [items] in order. An item that cannot be built is recorded and skipped; a refused upload
 * stops the run, since the next file would meet the same refusal.
 */
internal suspend fun runUsageUpload(
    now: LocalDateTime,
    items: List<UploadItem>,
    put: suspend (day: String, name: String, content: ByteArray) -> UploadOutcome,
    onFailure: (summary: String, record: String) -> Unit
): UploadRunResult {
    val day = now.toLocalDate().toString()
    // A time in every name, so a second upload on one day never replaces the first.
    val time = now.format(DateTimeFormatter.ofPattern("HHmmss", Locale.ROOT))
    var result = UploadRunResult.DONE
    for (item in items) {
        val content = try {
            item.content() ?: continue
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure("${item.kind}: ${e.javaClass.simpleName}: ${e.message}", e.stackTraceToString())
            result = UploadRunResult.FAILED
            continue
        }
        when (val outcome = put(day, item.name ?: "${item.kind}-$time.${item.extension}", content)) {
            UploadOutcome.Done -> item.onUploaded()
            is UploadOutcome.Failed -> {
                // Turning the upload off closes the socket; that is not a failure.
                currentCoroutineContext().ensureActive()
                onFailure(outcome.summary, outcome.record)
                return if (outcome.retry) UploadRunResult.RETRY else UploadRunResult.FAILED
            }
        }
    }
    return result
}

/** USAGE-2 (#2160): the once-a-day upload. Scheduled only while the owner's switch is on. */
internal class UsageUploadWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = UsageUploadStore.get(applicationContext)
        if (!store.state.value.on) return@withContext Result.success()
        val key = store.key()
        if (key == null) {
            store.failed("Upload key missing or unreadable. Paste it again.",
                "The Android Keystore returned no upload key.", System.currentTimeMillis())
            return@withContext Result.failure()
        }
        val client = UsageUploadClient()
        val result = coroutineScope {
            val closer = launch { try { awaitCancellation() } finally { client.abort() } }
            try {
                runUsageUpload(LocalDateTime.now(), items(applicationContext, store),
                    put = { day, name, content -> client.put(day, name, content, key) },
                    onFailure = { summary, record ->
                        store.failed(summary, record, System.currentTimeMillis())
                    })
            } finally { closer.cancel() }
        }
        when (result) {
            UploadRunResult.DONE -> { store.uploaded(System.currentTimeMillis()); Result.success() }
            UploadRunResult.RETRY -> if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
            // Periodic work stays scheduled: tomorrow tries again.
            UploadRunResult.FAILED -> Result.failure()
        }
    }

    companion object {
        const val UNIQUE_NAME = "atlas-usage-upload-v1"
        private const val MAX_RETRIES = 4

        internal fun request(): PeriodicWorkRequest =
            PeriodicWorkRequest.Builder(UsageUploadWorker::class.java, 24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresCharging(true)
                    .build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                .build()

        /** Starts afresh, so a new key is tried at the next chance and not a day later. */
        fun schedule(context: Context) {
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UNIQUE_NAME, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request())
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_NAME)
        }

        /** Exactly what one upload may hold; docs/perf/USAGE_EXPORT.md lists the same four. */
        internal fun items(context: Context, store: UsageUploadStore): List<UploadItem> {
            val today = nl.atlas.gallery.SystemUsageClock.todayYmd()
            var speedTestAt = 0L
            return listOf(
                UploadItem("usage", "json", {
                    val log = UsageRecorder.logBlocking(context)
                    log.flush()
                    log.exportJson(store.usageFrom)?.toByteArray()
                }, { store.usageFrom = today }),
                UploadItem("speed-test", "txt", {
                    SpeedTestReportStore(context).read()
                        ?.takeIf { it.completedAtMs > store.speedTestSentMs }
                        ?.let { speedTestAt = it.completedAtMs; UsageUploadPrivacy.text(it.report).toByteArray() }
                }, { store.speedTestSentMs = speedTestAt }),
                UploadItem("diagnostics", "txt", {
                    val diagnostics = captureAtlasDiagnostics(context, published = null,
                        expectedGrant = readGalleryMediaGrant(context), status = null,
                        faceHost = PeopleDiscoveryHost.forApp(context), faceGrantEpoch = null)
                    (diagnostics + "\n" + performanceText()).toByteArray()
                })
            ) + store.queuedTraces().map { file ->
                UploadItem("trace", "perfetto-trace.gz", { file.readBytes() }, { file.delete() }, file.name)
            }
        }

        /** The Performance rows of Settings: fixed labels and numbers. */
        private suspend fun performanceText(): String = with(PerformanceSession.aggregate) {
            // Application restores the saved samples on another thread at process start.
            kotlinx.coroutines.withTimeoutOrNull(10_000) {
                while (!hasRestored()) kotlinx.coroutines.delay(50)
            } ?: return "Recorded while using the app: saved samples were not loaded after 10 s\n"
            (PerformanceReport.overview(this) + PerformanceReport.start(this) + PerformanceReport.actions(this) +
                PerformanceReport.swap(this) + PerformanceReport.gridScroll(this) +
                PerformanceReport.scene(this))
                .joinToString("\n", "Recorded while using the app\n", "\n") { "${it.label}: ${it.value}" }
        }
    }
}
