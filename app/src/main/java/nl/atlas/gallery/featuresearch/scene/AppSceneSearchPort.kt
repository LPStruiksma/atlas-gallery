package nl.atlas.gallery.featuresearch.scene

import android.content.Context
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.toFaceVisibleMedia
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.ScenePhaseTimings
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaTokenizerSetup
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualMedia

/**
 * NLS-3C (#248): the app's [SceneSearchPort]. Scope and URIs come from the
 * face-search port ([faces]), as for Find similar (AppFindSimilarPort): the
 * visual index catalogues the same durable keys under the same grant. The
 * text tower opens per query inside [OfflineSceneTextEncoder] and is released
 * after it; the tokenizer is only ever read here, never downloaded.
 */
class AppSceneSearchPort(
    context: Context,
    private val faces: FaceSearchPort,
    private val tokenizer: GemmaTokenizerSetup,
    private val visualSource: (faceEpoch: String) -> VisualVectorSource?
) : SceneSearchPort {
    override val encoder: SceneTextEncoder = OfflineSceneTextEncoder(context)

    init {
        // PERF-SEARCH-1 (#2155): scene phases go to the aggregate store (numbers only).
        ScenePhaseTimings.sink = { key, ms -> nl.atlas.gallery.PerformanceSession.recordSceneMs(key, ms) }
        registerKeyRelease(context.applicationContext)
    }

    override fun liveScope(): String? = faces.liveEpoch()

    override fun scopeCurrent(scope: String): Boolean = faces.scopeCurrent(scope)

    override fun access(): Any? = faces.access()

    override fun source(scope: String): VisualVectorSource? =
        if (!faces.scopeCurrent(scope)) null else visualSource(scope)

    // Same projection as the catalogue publication (rememberPeopleDiscovery),
    // kept per record between queries (#2322).
    override fun mediaKey(record: MediaRecord): String? = KEYS.keyOf(record)

    override fun authorizedUri(scope: String, media: VisualMedia): String? =
        faces.authorizedUri(scope, IndexedMedia(media.key, media.revision))

    override fun tokenizerReady(): Boolean = tokenizer.verifiedModel() != null

    companion object {
        /** One store for the process: every scene session uses this projection. */
        internal val KEYS = SceneMediaKeys(::canonicalKey)

        private val keyReleaseRegistered = java.util.concurrent.atomic.AtomicBoolean(false)

        // The keys (about 35 MB for 272k photos) go when Android asks for memory
        // back, not merely when Atlas leaves the screen: a return to Search
        // should not pay the 4.9 s again.
        private fun registerKeyRelease(app: Context) {
            if (!keyReleaseRegistered.compareAndSet(false, true)) return
            app.registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) {
                    if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                        level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                        level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) KEYS.clear()
                }
                override fun onConfigurationChanged(newConfig: android.content.res.Configuration) = Unit
                @Deprecated("Deprecated in Java")
                override fun onLowMemory() = KEYS.clear()
            })
        }

        internal fun canonicalKey(record: MediaRecord): String? =
            try { record.toFaceVisibleMedia(editorRevision = 0L).durableFaceKeyOrNull()?.canonicalMediaKey }
            catch (_: IllegalArgumentException) { null }
            catch (_: IllegalStateException) { null }
    }
}
