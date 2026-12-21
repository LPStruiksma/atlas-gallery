package nl.atlas.gallery

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import androidx.work.WorkManager
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureface.work.PeopleScanWorkScheduler
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featurepeople.attire.Whole1DiagnosticsRunner
import nl.atlas.gallery.featurepeople.attire.Whole1Metrics
import nl.atlas.gallery.featurevisual.onnx.SiglipImageEmbedder
import nl.atlas.gallery.featurevisual.onnx.SiglipModel
import nl.atlas.gallery.featurevisual.onnx.SiglipModelFile

/**
 * Strictly read-only system and already-published ATLAS aggregates. The scan,
 * FaceIndexStore, GalleryRepository and review data are never opened or changed.
 * Missing instrumentation is represented as unavailable, never fabricated.
 * Runs on IO: reading WorkManager, large inventory distinct counts and file sizes
 * must not freeze Settings on a large library.
 */
internal suspend fun captureAtlasDiagnostics(
    context: Context,
    published: List<MediaRecord>,
    expectedGrant: GalleryMediaGrant,
    status: PeopleDiscoveryStatus?,
    faceHost: PeopleDiscoveryHost,
    faceGrantEpoch: String?
): String = withContext(Dispatchers.IO) {
    val grantedAtStart = runCatching { readGalleryMediaGrant(context) }.getOrNull()
    val current = grantedAtStart == expectedGrant && expectedGrant.hasAny
    // No names, paths, URIs, epochs, vectors or file contents cross to the DTO.
    val authorized = if (current) published else emptyList()
    // Aggregate-only read, no rows or identifiers. Both queries run in IO.
    // Restricted grants can expose a subset, so report unavailable instead of
    // pretending the provider's global total is the visible catalogue total.
    val providerCounts = if (current && expectedGrant.images && expectedGrant.videos) {
        try {
            fun countRows(uri: android.net.Uri): Int {
                val cursor = context.contentResolver.query(
                    uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)
                    ?: throw IllegalStateException("MediaStore returned null inventory cursor")
                return cursor.use { it.count }
            }
            countRows(MediaStore.Images.Media.EXTERNAL_CONTENT_URI) to
                countRows(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        } catch (e: Exception) {
            android.util.Log.w("ATLAS_SCAN", "event=diagnostics_provider_count_failed", e)
            null
        }
    } else null
    val volumeCount = authorized.asSequence().map { it.volumeName }.distinct().count()
    val folderCount = authorized.asSequence()
        .map { it.volumeName to it.relativePath }.distinct().count()
    val people = if (current && faceGrantEpoch != null) {
        try {
            faceHost.publishedPeopleCounts(faceGrantEpoch)
        } catch (failure: android.database.SQLException) {
            android.util.Log.w("ATLAS_FACE", "diagnostics published membership read failed", failure)
            null
        }
    } else null
    val info = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0)
    }.getOrNull()
    val runtime = Runtime.getRuntime()
    val activity = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val battery = runCatching {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }.getOrNull()
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else null
    val charging = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
        ?.takeIf { it >= 0 }?.let { it != 0 }
    val work = buildMap {
        peopleWorkDiagnostic(context)?.let { put("people", it) }
        queryUniqueWork(context, "atlas-micro-warm-charging-v1")?.let { put("thumbnail", it) }
        // Visual shares People's single worker; there is no third unique job.
    }
    fun size(file: File): Long? = if (file.isFile) runCatching { file.length() }.getOrNull()
        else 0L
    val fileBytes = mapOf(
        "people" to size(context.getDatabasePath("atlas_native_people.db")),
        "face" to size(context.getDatabasePath("atlas_face_discovery.db")),
        "visual" to size(context.getDatabasePath("atlas_visual_index.db")),
        "curation" to size(context.getDatabasePath("atlas_curation_keep.db")),
        "thumbnail" to MicroThumbnails.store?.bytesUsed?.takeIf { it >= 0L },
        "inventory" to size(File(context.noBackupFilesDir, "gallery-inventory.bin"))
    )
    val exits = if (Build.VERSION.SDK_INT >= 30) {
        runCatching {
            activity?.getHistoricalProcessExitReasons(context.packageName, 0, 5)
                ?.map {
                    AtlasProcessExitDiagnostic(it.reason, it.pss, it.rss)
                } ?: emptyList()
        }.getOrDefault(emptyList())
    } else emptyList()
    val peopleDiagnostics = if (current && faceGrantEpoch != null) {
        runCatching { faceHost.aggregateDiagnostics(faceGrantEpoch) }.getOrNull()
    } else null
    // The folder's existence alone is not evidence of a valid model.
    // Verify the joined model's pinned size and hash on this explicit IO export.
    val modelFile = File(File(context.noBackupFilesDir, SiglipImageEmbedder.MODEL_DIR),
        SiglipModel.FILE_NAME)
    val modelPresent = modelFile.isFile
    val modelVerified = if (!modelPresent) false else runCatching {
        modelFile.length() == SiglipModel.SIZE_BYTES &&
            SiglipModelFile.sha256Hex(modelFile) == SiglipModel.SHA256
    }.getOrNull()
    val ui = status?.ui?.takeIf { current }
    val visual = status?.visual?.takeIf { current }
    val snapshot = AtlasDiagnosticsSnapshot(
        version = info?.versionName ?: "unknown",
        build = info?.longVersionCode ?: 0L,
        androidApi = Build.VERSION.SDK_INT,
        deviceModel = Build.MODEL ?: "unknown",
        memoryClassMb = activity?.memoryClass ?: 0,
        heapUsedBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0),
        heapLimitBytes = runtime.maxMemory(),
        freeStorageBytes = context.filesDir.usableSpace,
        images = authorized.count { !it.isVideo },
        videos = authorized.count { it.isVideo },
        mediaStoreImages = providerCounts?.first,
        mediaStoreVideos = providerCounts?.second,
        volumes = volumeCount,
        folders = folderCount,
        photoAccess = when {
            !current -> "NONE"
            expectedGrant.images && expectedGrant.videos -> "FULL"
            expectedGrant.selected -> "SELECTED"
            else -> "PARTIAL"
        },
        peoplePhase = ui?.phase?.name ?: "UNAVAILABLE",
        peopleEligible = ui?.eligible,
        peopleProcessed = ui?.processed,
        peopleFaces = people?.faces,
        peopleClusters = people?.clusters,
        peopleDirty = peopleDiagnostics?.dirty,
        peoplePending = peopleDiagnostics?.pending,
        peopleOptIn = peopleDiagnostics?.optedIn,
        lastPublicationMs = peopleDiagnostics?.lastPublicationMs,
        publicationDurationMs = peopleDiagnostics?.publicationDurationMs,
        peopleStep = faceHost.lastPeopleStep(),
        swapTimings = PerformanceAggregates.SWAP_KEYS.associateWith { PerformanceSession.aggregate.snapshot(it) },
        visualOptIn = visual?.enabled,
        visualDone = visual?.done,
        visualTotal = visual?.total,
        visualSkipped = visual?.skipped,
        visualModelPresent = modelPresent,
        visualModelVerified = modelVerified,
        batteryPercent = percent,
        charging = charging,
        thermalStatus = if (Build.VERSION.SDK_INT >= 29) power?.currentThermalStatus else null,
        powerSave = power?.isPowerSaveMode,
        batteryExempt = runCatching {
            power?.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrNull(),
        fileBytes = fileBytes,
        work = work,
        lastCrash = LastCrashRecorder.read(context),
        exits = exits,
        scans = AtlasDiagnosticsRing.scans(),
        logLines = AtlasDiagnosticsRing.logs()
    )
    // A grant that changed while scanning aggregate metadata must not export a
    // stale permission-scoped count. In that case restart without scoped data.
    val grantStillValid = {
        runCatching { readGalleryMediaGrant(context) }.getOrNull() == grantedAtStart
    }
    if (!grantStillValid()) {
        return@withContext formatAtlasDiagnostics(snapshot.copy(
            images = 0, videos = 0, mediaStoreImages = null, mediaStoreVideos = null,
            volumes = 0, folders = 0, photoAccess = "NONE",
            peoplePhase = "UNAVAILABLE", peopleEligible = null, peopleProcessed = null,
            peopleFaces = null, peopleClusters = null, peopleDirty = null,
            peoplePending = null, peopleOptIn = null, lastPublicationMs = null,
            publicationDurationMs = null, visualOptIn = null,
            visualDone = null, visualTotal = null, visualSkipped = null
        )) + Whole1Metrics.formatLine(Whole1Metrics.empty("grant_changed")) + "\n"
    }
    // WHOLE-1 (#735): aggregate-only same-session attire measurement on confirmed faces.
    val whole1 = try {
        Whole1DiagnosticsRunner.measure(
            context = context,
            authorized = authorized,
            grantCurrent = current,
            peopleOptedIn = peopleDiagnostics?.optedIn,
            grantStillCurrent = grantStillValid
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Whole1DiagnosticsRunner.recordUnexpectedFailure(
            context = context,
            error = error,
            state = mapOf(
                "grant_current" to current,
                "authorized_count" to authorized.size,
                "people_opted_in" to peopleDiagnostics?.optedIn
            )
        )
    }
    if (!grantStillValid()) {
        formatAtlasDiagnostics(snapshot.copy(
            images = 0, videos = 0, mediaStoreImages = null, mediaStoreVideos = null,
            volumes = 0, folders = 0, photoAccess = "NONE",
            peoplePhase = "UNAVAILABLE", peopleEligible = null, peopleProcessed = null,
            peopleFaces = null, peopleClusters = null, peopleDirty = null,
            peoplePending = null, peopleOptIn = null, lastPublicationMs = null,
            publicationDurationMs = null, visualOptIn = null,
            visualDone = null, visualTotal = null, visualSkipped = null
        )) + Whole1Metrics.formatLine(Whole1Metrics.empty("grant_changed")) + "\n"
    } else formatAtlasDiagnostics(snapshot) + Whole1Metrics.formatLine(whole1) + "\n"
}

internal fun peopleWorkDiagnostic(context: Context): AtlasWorkDiagnostic? =
    queryUniqueWork(context, PeopleScanWorkScheduler.UNIQUE_NAME)

private fun queryUniqueWork(context: Context, name: String): AtlasWorkDiagnostic? =
    runCatching {
        val jobs = WorkManager.getInstance(context).getWorkInfosForUniqueWork(name)
            .get(2, TimeUnit.SECONDS)
        jobs.lastOrNull()?.let {
            AtlasWorkDiagnostic(it.state.name, it.runAttemptCount, it.stopReason)
        }
    }.onFailure {
        android.util.Log.w("ATLAS_PERF", "WorkManager diagnostic failed for $name", it)
    }.getOrNull()
