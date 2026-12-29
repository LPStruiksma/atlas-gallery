package nl.atlas.gallery.testkit

import kotlin.math.sqrt
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor

/**
 * Find similar without a model: photo 1 looks like the photos in [similar], best first, and like no
 * other of [photos]. Scope and photo access are those of the app's own [faces].
 */
internal class InventedVisualIndex(
    private val faces: FaceSearchPort, private val photos: List<MediaRecord>, similar: List<Long>
) : FindSimilarPort, VisualVectorSource {
    override val modelVersion = "invented:1"
    private fun media(id: Long) = VisualMedia("atlas-face-media-v1:%064x".format(id), "1")
    private fun at(likeness: Float, axis: Int) = FloatArray(16).also {
        it[0] = likeness
        it[axis] = sqrt(1f - likeness * likeness)
    }
    /** Of a few the next one is clearly less alike; of very many just a little. */
    private val step = minOf(0.03f, 0.15f / similar.size.coerceAtLeast(1))
    private val rows = (listOf(1L to at(1f, 1)) + similar.mapIndexed { index, id -> id to at(0.92f - index * step, 2 + index % 14) })
        .map { (id, vector) -> media(id) to vector }.sortedBy { it.first.key }
    private val vectors = rows.associate { (media, vector) -> media.key to vector }
    private val uris = photos.associate { media(it.id).key to it.uri }

    override fun liveScope() = faces.liveEpoch()
    override fun scopeCurrent(scope: String) = faces.scopeCurrent(scope)
    override fun access() = faces.access()
    override fun source(scope: String) = this
    override fun media(scope: String, record: MediaRecord) = media(record.id)
    override fun mediaKey(record: MediaRecord) = media(record.id).key
    override fun authorizedUri(scope: String, media: VisualMedia) =
        uris.getValue(media.key)
    override fun embed(reference: FindSimilarReference) = lookup(media(reference.record.id))
    override fun referencePose(reference: FindSimilarReference): FloatArray? = null
    override fun candidatePose(media: VisualMedia, uri: String): FloatArray? = null
    override fun page(after: VisualVectorCursor?, limit: Int) = rows
        .filter { after == null || it.first.key > after.mediaKey }.take(limit)
        .map { (media, vector) -> VisualIndexedVector(media, modelVersion, vector,
            VisualVectorCursor("e1", modelVersion, media.key, null)) }
    override fun lookup(media: VisualMedia) = vectors[media.key]
}
