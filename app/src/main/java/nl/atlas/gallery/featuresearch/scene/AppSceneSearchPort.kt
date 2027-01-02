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
    }

    override fun liveScope(): String? = faces.liveEpoch()

    override fun scopeCurrent(scope: String): Boolean = faces.scopeCurrent(scope)

    override fun access(): Any? = faces.access()

    override fun source(scope: String): VisualVectorSource? =
        if (!faces.scopeCurrent(scope)) null else visualSource(scope)

    // Same projection as the catalogue publication (rememberPeopleDiscovery).
    override fun mediaKey(record: MediaRecord): String? =
        try { record.toFaceVisibleMedia(editorRevision = 0L).durableFaceKeyOrNull()?.canonicalMediaKey }
        catch (_: IllegalArgumentException) { null }
        catch (_: IllegalStateException) { null }

    // #2322: no key is made for the whole library; the scope's own directory tells the rows.
    override fun allowed(scope: String, records: List<MediaRecord>, checkpoint: () -> Unit): AllowedScenes =
        faces.galleryRows(scope)?.let { IndexedAllowedScenes(records, it, checkpoint, ::mediaKey) }
            ?: super.allowed(scope, records, checkpoint)

    override fun authorizedUri(scope: String, media: VisualMedia): String? =
        faces.authorizedUri(scope, IndexedMedia(media.key, media.revision))

    override fun tokenizerReady(): Boolean = tokenizer.verifiedModel() != null
}
