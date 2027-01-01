package nl.atlas.gallery.testkit

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuresearch.scene.HashedAllowedScenes
import nl.atlas.gallery.featuresearch.scene.SceneSearchPort
import nl.atlas.gallery.featuresearch.scene.sceneSearchPortForTest
import nl.atlas.gallery.featurevisual.nls.OfflineSceneTextEncoder
import nl.atlas.gallery.featurevisual.nls.SceneTextEncoder
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import org.junit.rules.ExternalResource

/**
 * Scene search in the real MainActivity without its text model: any description looks most like the
 * photos of [ranking], best first, and no other photo is in the visual index. The search itself,
 * its scope and the photo access are the app's own. A rule around the Activity, as [FakePeople].
 */
internal class InventedScenes(private val ranking: List<Long>) : ExternalResource() {
    /** The language file is on the phone. */
    @Volatile var languageFile = true
    /** What the text model fails with. */
    @Volatile var failure: RuntimeException? = null
    /** A slow phone: no search answers before this opens. */
    @Volatile var held: CountDownLatch? = null
    /** The descriptions looked for, oldest first. */
    val asked = CopyOnWriteArrayList<String>()

    override fun before() { sceneSearchPortForTest = ::Port }
    override fun after() {
        held?.countDown()
        sceneSearchPortForTest = null
    }

    private fun key(id: Long) = "atlas-face-media-v1:%064x".format(id)

    private inner class Port(app: SceneSearchPort) : SceneSearchPort by app, VisualVectorSource {
        private val uris = ConcurrentHashMap<String, String>()
        private val rows = ranking.mapIndexed { place, id ->
            val likeness = 0.95f - place * 0.03f
            val vector = FloatArray(768).also { it[0] = likeness; it[place + 1] = sqrt(1f - likeness * likeness) }
            VisualIndexedVector(VisualMedia(key(id), "1"), modelVersion, vector,
                VisualVectorCursor("e1", modelVersion, key(id), null))
        }.sortedBy { it.media.key }

        override val modelVersion get() = OfflineSceneTextEncoder.IMAGE_MODEL_VERSION
        override fun source(scope: String) = this
        override fun mediaKey(record: MediaRecord) = key(record.id).also { uris[it] = record.uri }
        // The app asks its own index, which knows nothing of the invented keys.
        override fun allowed(scope: String, records: List<MediaRecord>, checkpoint: () -> Unit) =
            HashedAllowedScenes(records, checkpoint, ::mediaKey)
        override fun authorizedUri(scope: String, media: VisualMedia) = uris[media.key]
        override fun tokenizerReady() = languageFile
        override val encoder = SceneTextEncoder { text, _ ->
            asked += text
            held?.await(60, TimeUnit.SECONDS)
            failure?.let { throw it }
            FloatArray(768).also { it[0] = 1f }
        }
        override fun page(after: VisualVectorCursor?, limit: Int) =
            rows.filter { after == null || it.media.key > after.mediaKey }.take(limit)
        override fun lookup(media: VisualMedia) = rows.firstOrNull { it.media == media }?.vector
    }
}
