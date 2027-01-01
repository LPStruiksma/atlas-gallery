package nl.atlas.gallery

import android.app.Application
import android.os.Trace
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.video.VideoFrameDecoder
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.SharpThumbnailFetcher
import nl.atlas.gallery.featuremedia.SharpThumbnailInterceptor
import nl.atlas.gallery.featuremedia.SharpThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.runningUnderInstrumentation
import nl.atlas.gallery.featuremedia.thumbnailMemoryCacheBytes
import nl.atlas.gallery.featureperf.StartStep
import nl.atlas.gallery.featureperf.startSteps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import nl.atlas.gallery.featureaiedit.save.AiEditSaver
import nl.atlas.gallery.featureidentity.install.IdentityModelInstaller

class AtlasApplication : Application() {
    internal val editFeedback = UserEditFeedback()
    internal val userEdits = UserEditScope(report = editFeedback::show)

    override fun onTerminate() {
        userEdits.close()
        LastCrashRecorder.uninstall()
        super.onTerminate()
    }

    override fun onCreate() {
        startStartupTrace(this)
        startSteps.reached(StartStep.ATLAS)
        super.onCreate()
        // #603: first of all, so that the photos are there when the screen is. A test makes its library itself.
        if (!runningUnderInstrumentation()) EarlyLibrary.start(this)
        Trace.beginSection("atlas.startup.critical")
        try {
            // Keep performance samples for this app version across restarts (numbers only).
            PerformanceSession.install(this)
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { PerformanceSession.restoreSaved() }
            }
            // LIFE-2: restore the last completed speed-test report without starting a run.
            SpeedTestSession.install(this)
            // FEEL-1-PHONE (#1861): the Speed test's smoothness journeys need the Activity on screen.
            nl.atlas.gallery.featureperf.ForegroundActivity.install(this)
            registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
                override fun onActivityPaused(activity: android.app.Activity) = PerformanceSession.flushOnPause()
                override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) = Unit
                override fun onActivityStarted(activity: android.app.Activity) = Unit
                override fun onActivityResumed(activity: android.app.Activity) = SharpThumbnails.sweepWhenDue()
                override fun onActivityStopped(activity: android.app.Activity) = Unit
                override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
                override fun onActivityDestroyed(activity: android.app.Activity) = Unit
            })
            // #435: load the preference files the first Photos grid reads, off Main.
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { StartupPreferenceWarmup.warm(this@AtlasApplication) }
            }
            // USAGE-0 (#173): opt-in, on-device, off until Lukas turns it on; no network.
            UsageRecorder.install(this)
            // Persist one privacy-redacted trace before Android's original crash handler runs.
            LastCrashRecorder.install(this)
            // #2324: an ANR in Export diagnostics names the version that froze.
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { noteVersionForProcessExit(this@AtlasApplication) }
            // Finish interrupted AI-copy cleanup after process death. No gallery
            // scanning or upload is triggered; pending writes remain unpublished.
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { AiEditSaver(this@AtlasApplication).recoverOnStartup() }
                    .onFailure { android.util.Log.w("ATLAS_AI_SAVE", "Pending edit recovery deferred") }
            }
            // #619: a Cancel tapped on the "Swap person" download notification runs no app code; the
            // installer frees the unfinished download when it sees the cancelled work. No download starts here.
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { IdentityModelInstaller.watch(this@AtlasApplication) }
            }
            // #555: ATLAS's micro-thumbnail store; only used under full media access.
            startupTrace?.mark(StartupPhase.THUMBNAILS)
            MicroThumbnails.install(this)
            ThumbnailPipeline.autoWarm = !runningUnderInstrumentation()
            SharpThumbnails.making = ThumbnailPipeline.autoWarm
            startupTrace?.mark(StartupPhase.GRANT)
            readGalleryMediaGrant(this).let { MicroThumbnails.applyGrant(it.images, it.videos, it.selected) }
            startupTrace?.mark(StartupPhase.GRANTED)
            SingletonImageLoader.setSafe { context ->
                ImageLoader.Builder(context)
                    .components {
                        add(VideoFrameDecoder.Factory())
                        // #1229: a tile's photo from Atlas's own sharp copy, before the original.
                        add(SharpThumbnailInterceptor)
                        add(SharpThumbnailFetcher)
                    }
                    // #555: hold several screens of tiles, sized to the device class (Samsung T1).
                    .memoryCache {
                        MemoryCache.Builder().maxSizeBytes(thumbnailMemoryCacheBytes(context)).build()
                    }
                    // Run Coil's interceptor chain on Main, so every caller resumes
                    // on Main after fetch/decode (which stay on Dispatchers.IO).
                    // In the app every execute() caller and every AsyncImage job is
                    // already on Main, so nothing changes there. Under Compose UI
                    // tests, the composition's interceptor is not a
                    // CoroutineDispatcher, so coil-compose launches AsyncImagePainter
                    // jobs on Dispatchers.Unconfined. Without this, they resumed on an
                    // IO worker and updated painter/Compose state there, racing
                    // SnapshotStateObserver on Main (#530: "null cannot be cast to
                    // DerivedState" in recordInvalidation).
                    .interceptorCoroutineContext(Dispatchers.Main.immediate)
                    .build()
                    // #1209: no decoded photo outlives the access it was read under.
                    .also { loader -> decodedImageFence.emptyOnLoss { loader.memoryCache?.clear() } }
            }
            startupTrace?.mark(StartupPhase.INSTALLED)
        } finally {
            Trace.endSection()
        }
        startupTrace?.mark(StartupPhase.EXIT)
    }
}
