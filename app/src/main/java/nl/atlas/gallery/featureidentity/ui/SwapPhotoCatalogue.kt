package nl.atlas.gallery.featureidentity.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import java.io.File
import java.security.MessageDigest
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaAddress
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.Same
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featureaiedit.provider.EditImage
import nl.atlas.gallery.featureaiedit.provider.ImageFormat
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
import nl.atlas.gallery.sortMedia

/**
 * #1202: every photo "Choose photos" can offer: the gallery's own records, without a copy or a
 * wrapper for each. The grid lays out and decodes only what is near the screen, and a
 * [SwapPickPhoto] is made for the one photo that is tapped.
 *
 * Compared by identity: this can be 150,000 photos, and the flow's state is compared on the main thread.
 */
class SwapPhotoCatalogue(
    /** Newest first, each photo once. */
    val records: List<MediaRecord>,
    private val pickOf: (MediaRecord) -> SwapPickPhoto = ::unprepared
) {
    val size: Int get() = records.size
    fun isEmpty(): Boolean = records.isEmpty()
    operator fun get(index: Int): SwapPickPhoto = pickOf(records[index])
    fun pick(record: MediaRecord): SwapPickPhoto = pickOf(record)

    /** Which of [uris] are not here any more; one pass, and no address is built for a photo. */
    fun missing(uris: Collection<String>): Set<String> {
        if (uris.isEmpty()) return emptySet()
        val left = uris.mapTo(ArrayList()) { MediaAddress(it) }
        for (record in records) {
            if (left.isEmpty()) break
            left.removeAll { record.hasUri(it) }
        }
        return left.mapTo(HashSet()) { it.uri }
    }

    companion object {
        val Empty = SwapPhotoCatalogue(emptyList())

        /** The photos of the authorized gallery list [media], without videos. Not for the main thread. */
        fun of(media: List<MediaRecord>): SwapPhotoCatalogue {
            val stills = sortMedia(media.filter { !it.isVideo }, MediaSort.default, seed = 0L)
            // Ids repeat between storage volumes, so an equal id only says where to look closer.
            val first = HashMap<Long, MediaRecord>(stills.size * 2)
            val others = HashSet<String>()
            return SwapPhotoCatalogue(stills.filter { record ->
                val same = first.putIfAbsent(record.id, record)
                same == null || !same.hasSameUri(record) && others.add(record.uri)
            })
        }

        private fun unprepared(record: MediaRecord) = record.uri.let { uri ->
            SwapPickPhoto(uri, EditImage(uri, 1, 1, ImageFormat.JPEG), emptyList(), record)
        }
    }
}

/** [records], which are newest first, in the order of [sort]. Not for the main thread. */
internal fun swapChooserOrder(records: List<MediaRecord>, sort: MediaSort, checkpoint: () -> Unit = {}): List<MediaRecord> =
    if (sort == MediaSort.default) records else sortMedia(records, sort, seed = 0L, cancellationCheckpoint = checkpoint)

/** The photos of one folder on one volume, in the order they had. Not for the main thread. */
internal fun swapAlbumPhotos(records: List<MediaRecord>, album: AlbumRoute, checkpoint: () -> Unit = {}): List<MediaRecord> {
    var seen = 0
    return records.filter {
        if ((seen++ and 1023) == 0) checkpoint()
        it.volumeName == album.volumeName && it.relativePath == album.relativePath
    }
}

/** Why a tapped photo cannot be used, in the words for the page; anything else keeps its full record. */
class SwapPickRefused(message: String) : Exception(message)

/**
 * The prepared photos of one choice and their files in [dir]. [clear] starts a new round: a photo
 * that was still being prepared for the last one is not kept, and its file goes.
 */
internal class SwapPickFiles<T : Any>(private val dir: File) {
    private val kept = HashMap<String, Pair<File, T>>()
    private var current = 0

    val round: Int get() = synchronized(kept) { current }
    operator fun get(id: String): T? = synchronized(kept) { kept[id]?.second }

    fun file(id: String): File = File(dir, MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).take(16)
        .joinToString("") { "%02x".format(it) } + ".jpg")

    /** False when the choice [round] belongs to is over: nothing of it stays. */
    fun keep(id: String, round: Int, value: T): Boolean = synchronized(kept) {
        if (round == current) kept[id] = file(id) to value else abandon(file(id))
        round == current
    }

    /** Writing for [id] ended without a photo to keep. */
    fun abandon(id: String) = synchronized(kept) { if (id !in kept) abandon(file(id)) }

    private fun abandon(file: File) {
        file.delete()
        File(file.path + PART).delete()
        // Only folders that are empty by now: the flow's own folder may have been removed meanwhile.
        if (dir.delete()) dir.parentFile?.delete()
    }

    fun remove(id: String) { synchronized(kept) { kept.remove(id)?.first?.delete() } }

    fun clear() = synchronized(kept) {
        current++
        kept.clear()
        dir.deleteRecursively()
        Unit
    }

    companion object { const val PART = ".part" }
}

/** What the shared ATLAS search needs to answer in the chooser as it does on the other pages. */
internal class SwapChooserSearch(
    val people: List<PersonEntry>,
    val named: ScopedNamedPeople,
    /** The People publication: a new one may have other photos of the same person. */
    val roster: PeopleHomeSummary?,
    val epoch: Long,
    val galleryGrant: String?
) {
    companion object { val None = SwapChooserSearch(emptyList(), ScopedNamedPeople.None, null, 0L, "") }
}

internal val LocalSwapChooserSearch = compositionLocalOf { SwapChooserSearch.None }

/** One object for as long as nothing in it is published anew. */
@Composable
internal fun rememberSwapChooserSearch(
    people: List<PersonEntry>, named: ScopedNamedPeople, roster: PeopleHomeSummary?, epoch: Long, galleryGrant: String?
): State<SwapChooserSearch> = rememberUpdatedState(
    remember(CatalogSourceKey(people), named, Same(roster), epoch, galleryGrant) {
        SwapChooserSearch(people, named, roster, epoch, galleryGrant)
    })
