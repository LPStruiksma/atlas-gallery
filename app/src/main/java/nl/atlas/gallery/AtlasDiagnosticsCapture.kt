package nl.atlas.gallery

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import androidx.work.WorkManager
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featureface.work.PeopleScanWorkScheduler
import nl.atlas.gallery.featureface.work.ScanRunLog
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.SharpThumbnails
import nl.atlas.gallery.featureplaces.ExifPhotoLocationReader
import nl.atlas.gallery.featureplaces.PhotoLocationRead
import nl.atlas.gallery.featureplaces.hasMediaLocationAccess
import nl.atlas.gallery.featurevisual.onnx.SiglipImageEmbedder
import nl.atlas.gallery.featurevisual.onnx.SiglipModel
import nl.atlas.gallery.featurevisual.onnx.SiglipModelFile

/**
 * Read-only system, published library and media metadata aggregates. The scan,
 * FaceIndexStore, GalleryRepository and review data are never opened or changed.
 * Missing instrumentation is represented as unavailable, never fabricated.
 * Runs on IO: reading WorkManager, large inventory distinct counts and file sizes
 * must not freeze Settings on a large library.
 */
internal suspend fun captureAtlasDiagnostics(
    context: Context,
    /** Null when this process never published the library (the daily upload's worker). */
    published: List<MediaRecord>?,
    expectedGrant: GalleryMediaGrant,
    status: PeopleDiscoveryStatus?,
    faceHost: PeopleDiscoveryHost,
    faceGrantEpoch: String?
): String = withContext(Dispatchers.IO) {
    val grantedAtStart = runCatching { readGalleryMediaGrant(context) }.getOrNull()
    val current = grantedAtStart == expectedGrant && expectedGrant.hasAny
    // No names, paths, URIs, epochs, vectors or file contents cross to the DTO.
    val authorized = if (current) published else published?.let { emptyList() }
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
    val volumeCount = authorized?.asSequence()?.map { it.volumeName }?.distinct()?.count()
    val folderCount = authorized?.asSequence()
        ?.map { it.volumeName to it.relativePath }?.distinct()?.count()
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
        "thumbnail files" to MicroThumbnails.store?.copies?.toLong(),
        "sharp" to SharpThumbnails.store?.files?.bytesUsed?.takeIf { it >= 0L },
        "inventory" to size(File(context.noBackupFilesDir, "gallery-inventory.bin"))
    )
    val exits = if (Build.VERSION.SDK_INT >= 30) {
        runCatching {
            // 0: every exit Android still keeps, so an app update cannot push out an ANR (#2324).
            activity?.getHistoricalProcessExitReasons(context.packageName, 0, 0)
                ?.map(::processExitDiagnostic) ?: emptyList()
        }.onFailure {
            android.util.Log.w("ATLAS_PERF", "event=process_exits_unreadable", it)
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
    // The daily worker has no publication. The speed test also captures diagnostics
    // for its saved report, but only the explicit export should open media.
    val sound = if (current && authorized != null && !SpeedTestSession.state.value.running) {
        val places = hasMediaLocationAccess(context)
        val reader = ExifPhotoLocationReader(context)
        val hidden = HiddenAlbums.read(HiddenAlbums.preferences(context))
        countNearbySound(authorized, hidden, places, readPhoto = { photo ->
            coroutineContext.ensureActive()
            reader.read(photo).also {
                if (it is PhotoLocationRead.Unavailable)
                    android.util.Log.w("ATLAS_SCAN", "Nearby sound photo location unavailable: ${it.reason}")
            }
        }, readVideo = { video ->
            coroutineContext.ensureActive()
            readSoundVideo(context, video, places)
        }).takeIf { places == hasMediaLocationAccess(context) }
    } else null
    val snapshot = AtlasDiagnosticsSnapshot(
        nearbySound = sound,
        version = info?.versionName ?: "unknown",
        build = info?.longVersionCode ?: 0L,
        androidApi = Build.VERSION.SDK_INT,
        deviceModel = Build.MODEL ?: "unknown",
        memoryClassMb = activity?.memoryClass ?: 0,
        heapUsedBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0),
        heapLimitBytes = runtime.maxMemory(),
        freeStorageBytes = context.filesDir.usableSpace,
        images = authorized?.count { !it.isVideo },
        videos = authorized?.count { it.isVideo },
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
        publicationWay = peopleDiagnostics?.publicationWay,
        peopleStep = faceHost.lastPeopleStep(),
        peopleReads = faceHost.readStats.snapshot(),
        tableYears = TableYearsCounts.last,
        swapTimings = PerformanceAggregates.SWAP_KEYS.associateWith { PerformanceSession.aggregate.snapshot(it) },
        visualOptIn = visual?.enabled,
        visualDone = visual?.done,
        visualTotal = visual?.total,
        visualSkipped = visual?.skipped,
        visualModelPresent = modelPresent,
        visualModelVerified = modelVerified,
        visualThroughput = if (current && (visual?.enabled ?: faceHost.isVisualOptedIn())) {
            faceHost.visualThroughput.snapshot()
        } else emptyList(),
        searchCopy = nl.atlas.gallery.featurevisual.store.VisualCodeSnapshots.stats.line(),
        batteryPercent = percent,
        charging = charging,
        thermalStatus = if (Build.VERSION.SDK_INT >= 29) power?.currentThermalStatus else null,
        powerSave = power?.isPowerSaveMode,
        batteryExempt = runCatching {
            power?.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrNull(),
        fileBytes = fileBytes,
        sharpFill = SharpThumbnails.filled?.read()?.words(),
        work = work,
        backgroundScans = ScanRunLog.of(context).lines(),
        waits = WaitsInUse.log(context)?.lines().orEmpty(),
        workingThreads = WorkingThreads.now(),
        lastCrash = LastCrashRecorder.read(context),
        exits = exits,
        scans = AtlasDiagnosticsRing.scans(),
        logLines = AtlasDiagnosticsRing.logs()
    )
    // A grant that changed while scanning aggregate metadata must not export a
    // stale permission-scoped count. In that case restart without scoped data.
    val none = if (published == null) null else 0
    val report = if (runCatching { readGalleryMediaGrant(context) }.getOrNull() != grantedAtStart) {
        formatAtlasDiagnostics(snapshot.copy(
            nearbySound = null,
            images = none, videos = none, mediaStoreImages = null, mediaStoreVideos = null,
            volumes = none, folders = none, photoAccess = "NONE",
            peoplePhase = "UNAVAILABLE", peopleEligible = null, peopleProcessed = null,
            peopleFaces = null, peopleClusters = null, peopleDirty = null,
            peoplePending = null, peopleOptIn = null, lastPublicationMs = null,
            publicationDurationMs = null, publicationWay = null, visualOptIn = null,
            visualDone = null, visualTotal = null, visualSkipped = null,
            visualThroughput = emptyList(), searchCopy = null
        ))
    } else formatAtlasDiagnostics(snapshot)
    // USAGE-2 (#2160): whether the daily upload works, with the whole record when it does not.
    report + scanNowDiagnostic(status?.manualForegroundError) + nl.atlas.gallery.usageupload.UsageUploadStore.get(context).diagnostics()
}

/** ONE-4 (#1213): the whole record behind the one line under "Scan now" in Settings. */
internal fun scanNowDiagnostic(error: String?): String =
    if (error.isNullOrBlank()) "" else "\nScan now, foreground refused:\n${withoutPrivateText(error.trim())}\n"

/** One exit; for an ANR with Android's thread dump, or the reason why there is none. */
@androidx.annotation.RequiresApi(30)
internal fun processExitDiagnostic(info: android.app.ApplicationExitInfo): AtlasProcessExitDiagnostic {
    val anr = info.reason == ANR_EXIT
    val trace = if (!anr) null else runCatching {
        info.traceInputStream?.use { it.readBytes().toString(Charsets.UTF_8) }
    }
    return AtlasProcessExitDiagnostic(info.reason, info.pss, info.rss, info.timestamp,
        info.processStateSummary?.toString(Charsets.UTF_8), info.importance,
        info.description.takeIf { anr }, trace?.getOrNull(),
        trace?.exceptionOrNull()?.let { "not readable: ${withoutPrivateText(it.toString())}" }
            ?: "Android kept no dump for this exit")
}

/** Leaves the running version with Android, which returns it with this process's exit (#2324). */
internal fun noteVersionForProcessExit(context: Context) {
    if (Build.VERSION.SDK_INT < 30) return
    runCatching {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: return
        context.getSystemService(ActivityManager::class.java).setProcessStateSummary(version.toByteArray())
    }.onFailure { android.util.Log.w("ATLAS_PERF", "event=process_version_not_noted", it) }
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

/** Container metadata only. A missing audio flag means silence only on a recognised video. */
private fun readSoundVideo(context: Context, video: MediaRecord, places: Boolean): SoundVideo? {
    return try {
        val uri = Uri.parse(video.uri)
        val source = if (places) MediaStore.setRequireOriginal(uri) else uri
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, source)
            if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes")
                return null
            val audio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val place = if (audio && places)
                videoPlace(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION))
            else null
            SoundVideo(audio, place)
        } finally {
            retriever.release()
        }
    } catch (failure: Exception) {
        android.util.Log.w("ATLAS_SCAN", "Nearby sound video metadata unavailable", failure)
        null
    }
}
