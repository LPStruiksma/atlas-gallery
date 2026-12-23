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
    private val rows = (listOf(1L to at(1f, 1)) + similar.mapIndexed { index, id -> id to at(0.92f - index * 0.03f, index + 2) })
        .sortedBy { media(it.first).key }

    override fun liveScope() = faces.liveEpoch()
    override fun scopeCurrent(scope: String) = faces.scopeCurrent(scope)
    override fun access() = faces.access()
    override fun source(scope: String) = this
    override fun media(scope: String, record: MediaRecord) = media(record.id)
    override fun mediaKey(record: MediaRecord) = media(record.id).key
    override fun authorizedUri(scope: String, media: VisualMedia) =
        photos.single { it.id == media.key.takeLast(16).toLong(16) }.uri
    override fun embed(reference: FindSimilarReference) = lookup(media(reference.record.id))
    override fun referencePose(reference: FindSimilarReference): FloatArray? = null
    override fun candidatePose(media: VisualMedia, uri: String): FloatArray? = null
    override fun page(after: VisualVectorCursor?, limit: Int) = rows
        .filter { after == null || media(it.first).key > after.mediaKey }.take(limit)
        .map { (id, vector) -> VisualIndexedVector(media(id), modelVersion, vector,
            VisualVectorCursor("e1", modelVersion, media(id).key, null)) }
    override fun lookup(media: VisualMedia) = rows.firstOrNull { media(it.first) == media }?.second
}
