package nl.atlas.gallery

import android.database.SQLException
import android.util.Log
import java.time.ZoneId
import java.util.concurrent.CancellationException
import nl.atlas.gallery.featureface.FaceAuthorizedMediaDirectory
import nl.atlas.gallery.featureface.FaceDiscoveryContract
import nl.atlas.gallery.featureface.FaceEyesLook
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceMediaKey
import nl.atlas.gallery.featureface.FaceScanLease
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.UnknownFaceBox
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.StoredYearsFace

/** One step of [StoryEyesWalk]: how many faces it looked at, and whether there is more to do right away. */
data class StoryEyesStep(val looked: Int, val more: Boolean)

/** What [StoryEyesWalk] asks of People. Every call is for the grant and the scan it runs in. */
internal interface StoryEyesSource {
    /** What [people] and [storyFaces] come from, equal for as long as they stay the same; null while People cannot answer. */
    fun basis(): Any?

    /** Who may have a Story, those with the most photos first. */
    fun people(): List<PersonKey>

    /** The faces that the Story of [person] shows ([yearsStoryFaces]); none when they have no Story. */
    fun storyFaces(person: PersonKey, checkpoint: () -> Unit): List<StoredYearsFace>

    /** One photo read, and a closer look at [face] in it. */
    fun look(face: StoredYearsFace, canContinue: () -> Boolean): FaceEyesLook

    /** False when the face is no longer what it was. */
    fun store(person: PersonKey, face: StoredYearsFace, look: FaceEyesLook?): Boolean
}

/**
 * #2344: the eyes in the photos that "Through the years" shows. A scan stores where it saw the eyes
 * of every new face, which says little about a tilted head ([nl.atlas.gallery.featureface.onnx.FaceEyesFinder]),
 * and photos that were indexed before have none. So the few photos that a Story really shows are
 * read once more: one face in each batch of the scan that runs while the phone charges and is not
 * used, once all faces are found. Nobody without a Story is looked at, and no other photo of theirs.
 *
 * Where it is, is only in memory: what was found is in the index, so a new process, a new photo or
 * a new name begins again and skips what is done.
 */
internal class StoryEyesWalk(private val clockMs: () -> Long) {
    private class Stopped : CancellationException()

    private var basis: Any? = null
    private val people = ArrayDeque<PersonKey>()
    private val faces = ArrayDeque<Pair<PersonKey, StoredYearsFace>>()

    /** Counts what was written since this process started: a Story that was planned before is planned again when it opens. */
    @Volatile var found = 0
        private set

    fun step(source: StoryEyesSource, canContinue: () -> Boolean): StoryEyesStep {
        if (!canContinue()) return NOTHING
        val now = source.basis() ?: return NOTHING
        if (now != basis) {
            basis = now
            faces.clear()
            people.clear()
            people += source.people()
        }
        val until = clockMs() + PLAN_MS
        while (faces.isEmpty()) {
            val person = people.firstOrNull() ?: return NOTHING
            try {
                source.storyFaces(person) { if (!canContinue()) throw Stopped() }
                    .filter { !it.eyesSettled }.mapTo(faces) { person to it }
            } catch (_: Stopped) {
                return NOTHING
            } catch (e: SecurityException) {
                return notNow("story photos not read", e)
            } catch (e: SQLException) {
                return notNow("story photos not read", e)
            }
            people.removeFirst()
            if (faces.isEmpty() && clockMs() >= until) return StoryEyesStep(0, more = people.isNotEmpty())
        }
        val (person, face) = faces.first()
        val look = try {
            source.look(face, canContinue)
        } catch (stop: CancellationException) {
            throw stop
        } catch (stop: InterruptedException) {
            Thread.currentThread().interrupt()
            throw stop
        } catch (e: SecurityException) {
            // The grant may have changed: the next scan, under a grant it checked, begins here.
            return notNow("photo not allowed", e)
        } catch (e: Exception) {
            // Unreadable now: that uses one of its tries, and is not a look that found nothing.
            Log.w(LOG, "story eyes: photo not read", e)
            null
        }
        if (!canContinue()) return NOTHING
        // Somebody searches for a face with the same face finder: a moment later it is free.
        if (look == FaceEyesLook.Stopped) return StoryEyesStep(0, more = true)
        faces.removeFirst()
        // Whoever was hidden, ignored or changed meanwhile: the walk begins again with who is there now.
        if (source.basis() == basis) {
            val stored = try {
                source.store(person, face, look)
            } catch (e: SQLException) {
                Log.w(LOG, "story eyes: not stored", e)
                false
            }
            if (stored && look is FaceEyesLook.Found) found++
        }
        return StoryEyesStep(1, more = faces.isNotEmpty() || people.isNotEmpty())
    }

    private fun notNow(what: String, e: Exception): StoryEyesStep {
        Log.w(LOG, "story eyes: $what", e)
        return NOTHING
    }

    private companion object {
        val NOTHING = StoryEyesStep(0, more = false)
        /** Reading which photos somebody's Story shows takes a moment each: a batch ends after this. */
        const val PLAN_MS = 1_000L
        const val LOG = "ATLAS_FACE"
    }
}

/** People as [StoryEyesOfPeople] reads it: who is shown, and the media that may not be. */
internal class StoryEyesHome(val summary: PeopleHomeSummary, val hidden: Set<String>)

/** [StoryEyesSource] on the face index and the photos of one scan. */
internal class StoryEyesOfPeople(
    private val epoch: String,
    private val store: FaceIndexStore,
    private val directory: FaceAuthorizedMediaDirectory<FaceVisibleMedia>,
    private val reader: FaceFrameReader,
    private val pipeline: FaceEmbeddingPipeline,
    private val home: () -> StoryEyesHome?
) : StoryEyesSource {
    override fun basis(): Any? = home()?.let { it.summary.sourceGeneration to it.hidden }

    override fun people(): List<PersonKey> {
        val zone = ZoneId.systemDefault()
        return home()?.summary?.people.orEmpty().entries.filter { mayHaveYears(it.value, zone) }
            .sortedWith(compareByDescending<Map.Entry<PersonKey, PeopleHomePerson>> { it.value.photoCount }.thenBy { it.key.value })
            .map { it.key }
    }

    override fun storyFaces(person: PersonKey, checkpoint: () -> Unit): List<StoredYearsFace> {
        val hidden = home()?.hidden ?: return emptyList()
        val photos = directory.galleryRows() ?: return emptyList()
        val faces = store.servedPersonYears(epoch, person, uids = true)?.faces.orEmpty()
        // The URI says that the photo may be read and is still the one the face was found in.
        val uris = directory.authorizedUris(faces.map { FaceMediaKey(it.media.key, it.media.revision) })
        return yearsStoryFaces(faces, ZoneId.systemDefault(), System.currentTimeMillis(), checkpoint) { at ->
            faces[at].media.key.takeIf { uris[at] != null && it !in hidden }?.let(photos::row)
        }
    }

    override fun look(face: StoredYearsFace, canContinue: () -> Boolean): FaceEyesLook {
        val lease = FaceScanLease(FaceMediaKey(face.media.key, face.media.revision), pipeline.detectorVersion, epoch, "story-eyes")
        val box = face.box.let { UnknownFaceBox(it.left, it.top, it.right, it.bottom) }
        return reader.openFrames(lease, FaceDiscoveryContract.DEFAULT_DECODE_LONG_EDGE_PX).use { photo ->
            pipeline.lookAtEyes(photo.frames.single().frame, box, canContinue)
        }
    }

    override fun store(person: PersonKey, face: StoredYearsFace, look: FaceEyesLook?): Boolean =
        store.storeStoryEyes(epoch, person, face, (look as? FaceEyesLook.Found)?.eyes, settled = look != null)
}
