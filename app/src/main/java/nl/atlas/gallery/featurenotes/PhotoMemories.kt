package nl.atlas.gallery.featurenotes

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.AndroidMediaFingerprints
import nl.atlas.gallery.featurecollections.CollectionsCatalogue
import nl.atlas.gallery.featurecollections.MediaByteView
import nl.atlas.gallery.featurecollections.MediaFingerprint
import nl.atlas.gallery.featurecollections.MediaFingerprinter
import nl.atlas.gallery.featurecollections.MediaKey
import nl.atlas.gallery.featurecollections.OwnPhotoWrites
import nl.atlas.gallery.featurecollections.collectionsCatalogueOf
import nl.atlas.gallery.featurecollections.mountedMediaVolumes
import nl.atlas.gallery.featurepersistence.HiddenMedia
import nl.atlas.gallery.featuresearch.PhotoMemorySearch
import nl.atlas.gallery.featuresearch.plainSearchText

/** One memory as Details shows it. Its row in the store is only known once it is written. */
internal class PhotoMemory(val text: String, @Volatile var noteId: Long? = null) {
    override fun toString() = "PhotoMemory(noteId=$noteId, textLength=${text.length})"
}

/** The memory being typed. It lives with the view model, so turning the phone keeps it; it is in no Bundle. */
@Stable
internal class PhotoMemoryDraft(
    val record: MediaRecord,
    /** Which of the viewers on top of each other it is typed in, as the same photo can be open in two; null is any. */
    val place: Int?,
    @Volatile var noteId: Long?,
    text: String
) {
    val field = TextFieldState(text)
    /** What the store holds for it. */
    @Volatile var saved: String = text
    /** The memory it changes, when that has no row yet: it was typed a moment ago. */
    internal var before: PhotoMemory? = null
    /** Fields on screen that show it: for a moment two, when the viewer is built again for a changed library. */
    internal var fields = 0
    fun isOf(record: MediaRecord, place: Int) = (this.place == null || this.place == place) &&
        this.record.id == record.id && this.record.volumeName == record.volumeName
    override fun toString() = "PhotoMemoryDraft(noteId=$noteId, textLength=${field.text.length})"
}

/** What the message line says about a memory; [undo] puts it back. */
internal class PhotoMemoryMessage(val text: String, val undo: (() -> Unit)? = null)

/** The memories that hold the words of a search. */
internal class PhotoMemoryHits(
    /** Each with the photo it belongs to, the memory changed last first. */
    val found: List<ResolvedPhotoNote>,
    /** Memories whose photo is unknown; the person can choose it. */
    val unknown: List<ResolvedPhotoNote>
) {
    val size: Int get() = found.size + unknown.size

    /** Without the memories of [hidden] photos, and those that may be one's. */
    fun without(hidden: Set<String>): PhotoMemoryHits = if (hidden.isEmpty() || size == 0) this else PhotoMemoryHits(
        found.filter { one -> one.record?.let { HiddenMedia.isVisibleToAtlas(it, hidden) } == true },
        unknown.filter { one -> one.candidates.all { HiddenMedia.isVisibleToAtlas(it, hidden) } &&
            "${one.note.ref.row.volumeName}/${one.note.ref.row.mediaId}" !in hidden })

    /** The photos to page through, each once. */
    val photos: List<MediaRecord> = found.mapNotNull { it.record }.distinctBy { it.uri }

    companion object { val NONE = PhotoMemoryHits(emptyList(), emptyList()) }
}

/**
 * NOTE-1 (#2414): writes, shows and finds the memories of [PhotoNoteStore] while Atlas runs.
 *
 * The store alone says which photo a memory belongs to; this class asks it, and never decides it.
 * A photo that moved is only looked up again when Details or Search asks for a memory, once for each library:
 * nothing runs in the background, and without a memory no database is made or opened.
 * No text of a memory reaches a log, a message or a [toString].
 */
@Stable
internal class PhotoMemories(
    context: Context,
    private val inventory: StateFlow<GalleryPublishedInventory>,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis
) : OwnPhotoWrites {
    private val app = context.applicationContext
    /** Not the view model's own: what was typed is still written when Atlas closes. */
    private val writing = CoroutineScope(SupervisorJob() + dispatcher)
    private val writes = Mutex()
    private val settling = Mutex()
    private val lock = Any()
    /** Writes that are not in the store yet; main thread only. */
    private var underway = 0
    private val main = Handler(Looper.getMainLooper())
    private var opened: PhotoNoteStore? = null

    private class Settled(val source: Any, val notes: List<StoredPhotoNote>, val resolved: List<ResolvedPhotoNote>)
    @Volatile private var settled: Settled? = null

    /** What Details shows for the photos it asked for; a photo without an entry is not known yet. */
    private val known = mutableStateMapOf<MediaKey, List<PhotoMemory>>()
    /** Another number after every change of a memory. */
    var revision by mutableIntStateOf(0)
        private set
    var draft by mutableStateOf<PhotoMemoryDraft?>(null)
        private set
    var message by mutableStateOf<PhotoMemoryMessage?>(null)
        private set
    /** The memory a photo is being chosen for. */
    var choosing by mutableStateOf<ResolvedPhotoNote?>(null)

    fun messageShown(shown: PhotoMemoryMessage) { if (message === shown) message = null }

    // Details

    /** The memories of [record]; null while that is not known. */
    fun of(record: MediaRecord): List<PhotoMemory>? = known[keyOf(record)]

    /** Keeps what is known of [record], the one photo on screen, as the library is read again. */
    suspend fun follow(record: MediaRecord) = inventory.collectLatest { read(record) }

    /** Asks the store for the memories of [record]. */
    suspend fun read(record: MediaRecord) {
        val asked = revision
        val found = try {
            withContext(dispatcher) { memoriesOf(record) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return logged("Memories of a photo could not be read", failure)
        }
        // What is on its way to the store is newer than what was read from it, and so is what came into it
        // meanwhile: [revision] is another one then, and Details asks again.
        if (found == null || underway > 0 || revision != asked) return
        show(record, found.map { PhotoMemory(it.note.text, it.note.id) })
    }

    private suspend fun memoriesOf(record: MediaRecord): List<ResolvedPhotoNote>? {
        // Before the first real scan nothing is proven, so nothing is said.
        val catalogue = catalogue() ?: return null
        val current = catalogue.current(record) ?: return null
        val store = storeOrNull() ?: return emptyList()
        val context = currentCoroutineContext()
        val view = AndroidMediaFingerprints.currentView(app)
        val own = store.readAllForPhoto(current, catalogue.scope, sampler(view) { context.ensureActive() }, view)
        if (own.isNotEmpty() || settled?.source === catalogue.source) return own
        return settle(store, catalogue).filter { it.record?.uri == current.uri }
    }

    private fun show(record: MediaRecord, memories: List<PhotoMemory>) {
        if (known.size >= MOST_KNOWN) known.clear()
        known[keyOf(record)] = memories
    }

    // Writing

    fun write(record: MediaRecord, place: Int, memory: PhotoMemory? = null) {
        draft?.let(::finish)
        draft = PhotoMemoryDraft(record, place, memory?.noteId, memory?.text.orEmpty()).also { it.before = memory }
    }

    fun fieldShown(draft: PhotoMemoryDraft) { draft.fields++ }

    /** A field that comes back at once shows the same words: the phone is turned, or the library was read again. */
    fun fieldGone(draft: PhotoMemoryDraft, turning: Boolean) {
        draft.fields--
        if (!turning) main.post { if (draft.fields == 0) finish(draft) }
    }

    /** The person is done with [ending]: what was typed is kept, and a memory without text is removed. */
    fun finish(ending: PhotoMemoryDraft) {
        if (draft !== ending) return
        draft = null
        val text = ending.field.text.toString().trim()
        val before = of(ending.record).orEmpty()
        val at = before.indexOfFirst { it === ending.before || it.noteId != null && it.noteId == ending.noteId }
        val memory = PhotoMemory(text, ending.noteId)
        // On screen at once; the store follows.
        show(ending.record, when {
            text.isEmpty() -> before.filterIndexed { index, _ -> index != at }
            at >= 0 -> before.mapIndexed { index, one -> if (index == at) memory else one }
            else -> before + memory
        })
        save(ending, text, memory)
    }

    /** Atlas is left while typing: the words so far are stored, and the field stays as it is. */
    fun keep() {
        val typing = draft ?: return
        val text = typing.field.text.toString().trim()
        // An empty field may be the start of another sentence: only leaving it removes the memory.
        if (text.isNotEmpty()) save(typing, text, memory = null)
    }

    private fun save(from: PhotoMemoryDraft, text: String, memory: PhotoMemory?) {
        underway++
        writing.launch {
            val removed = try {
                writes.withLock { store(from, text, memory) }
            } catch (failure: Exception) {
                logged("A memory could not be saved", failure)
                withContext(Dispatchers.Main.immediate) {
                    underway--
                    // Never lost with the message: the words are back in the field.
                    if (memory != null && draft == null) draft = from.anywhere()
                    message = PhotoMemoryMessage("Memory not saved")
                }
                return@launch
            }
            withContext(Dispatchers.Main.immediate) {
                underway--
                revision++
                if (removed != null) message = PhotoMemoryMessage("Memory removed") { putBack(removed) }
            }
        }
    }

    /** The viewer it was typed in may be gone: the next one that shows its photo has the words. */
    private fun PhotoMemoryDraft.anywhere() = PhotoMemoryDraft(record, null, noteId, field.text.toString()).also {
        it.saved = saved
        it.before = before
    }

    private fun store(from: PhotoMemoryDraft, text: String, memory: PhotoMemory?): ClearedPhotoNote? {
        val row = from.noteId ?: from.before?.noteId
        var removed: ClearedPhotoNote? = null
        if (text.isEmpty()) {
            if (row != null) removed = storeOrNull()?.clear(row)
            from.noteId = null
        } else if (text != from.saved || row == null) {
            from.noteId = (row?.let { storeForWrite().change(it, text, now()) } ?: attach(from.record, text)).id
        }
        from.saved = text
        memory?.noteId = from.noteId
        return removed
    }

    /** One small record, with a sample of the bytes of this one photo as its lasting proof. */
    private fun attach(record: MediaRecord, text: String): StoredPhotoNote {
        val current = catalogue()?.current(record) ?: record
        return storeForWrite().write(current, text, now(),
            AndroidMediaFingerprints.of(app, current, AndroidMediaFingerprints.currentView(app)))
    }

    private fun putBack(removed: ClearedPhotoNote) = change("A memory could not be put back") {
        storeForWrite().undoClear(removed)
    }

    /** The person says which photo an unknown memory belongs to. */
    fun choose(note: ResolvedPhotoNote, photo: MediaRecord) {
        choosing = null
        change("A memory could not be given to a photo") {
            val current = catalogue()?.current(photo) ?: photo
            storeForWrite().assignToPhoto(note.note.id, current,
                AndroidMediaFingerprints.of(app, current, AndroidMediaFingerprints.currentView(app)))
        }
    }

    private fun change(failed: String, block: () -> Unit) {
        underway++
        writing.launch {
            val done = runCatching { writes.withLock { block() } }.onFailure { logged(failed, it) }.isSuccess
            withContext(Dispatchers.Main.immediate) {
                underway--
                // What Details knew may be of before; the photo on screen is read again.
                revision++
                if (!done) message = PhotoMemoryMessage("Memory not saved")
            }
        }
    }

    // Search

    /** What the Search page shows of the memories; it stays while the phone is turned. */
    val search = PhotoMemorySearch(this)

    /** The memories with all [words] in them. A hidden photo's memory is not found, nor one that may be its. */
    suspend fun find(words: List<String>, hidden: Set<String>): PhotoMemoryHits = withContext(dispatcher) {
        if (words.isEmpty()) return@withContext PhotoMemoryHits.NONE
        val catalogue = catalogue() ?: return@withContext PhotoMemoryHits.NONE
        val store = storeOrNull() ?: return@withContext PhotoMemoryHits.NONE
        val all = settled?.takeIf { it.source === catalogue.source && it.notes == store.notes() }?.resolved
            ?: settle(store, catalogue)
        val context = currentCoroutineContext()
        val matching = all.filter { one ->
            context.ensureActive()
            val text = plainSearchText(one.note.text)
            words.all { it in text }
        }.sortedByDescending { it.note.updatedAtMillis }
        PhotoMemoryHits(
            found = matching.filter { it.record != null },
            unknown = matching.filter { it.isPhotoUnknown }).without(hidden)
    }

    fun searchFailed(failure: Exception) = logged("Memories could not be searched", failure)

    // The store

    private suspend fun settle(store: PhotoNoteStore, catalogue: CollectionsCatalogue): List<ResolvedPhotoNote> =
        settling.withLock {
            val notes = store.notes()
            settled?.takeIf { it.source === catalogue.source && it.notes == notes }?.let { return it.resolved }
            val context = currentCoroutineContext()
            val view = AndroidMediaFingerprints.currentView(app)
            val resolved = if (notes.isEmpty()) emptyList() else store.resolveAll(catalogue.records, catalogue.scope,
                sampler(view) { context.ensureActive() }, view) { context.ensureActive() }
            settled = Settled(catalogue.source, store.notes(), resolved)
            resolved
        }

    private fun sampler(view: MediaByteView, checkActive: () -> Unit): (MediaRecord, MediaByteView) -> MediaFingerprint? =
        { record, wanted -> if (wanted == view) AndroidMediaFingerprints.of(app, record, wanted, checkActive) else null }

    private fun catalogue(): CollectionsCatalogue? = collectionsCatalogueOf(inventory.value) { mountedMediaVolumes(app) }

    /** The viewer's list can be older than the library: a heart or a new name changes the record. */
    private fun CollectionsCatalogue.current(record: MediaRecord): MediaRecord? =
        records.firstOrNull { it.id == record.id && it.volumeName == record.volumeName }

    private fun storeOrNull(): PhotoNoteStore? = synchronized(lock) {
        opened ?: if (app.getDatabasePath(PhotoNoteStore.DATABASE_NAME).exists()) storeForWrite() else null
    }

    private fun storeForWrite(): PhotoNoteStore = synchronized(lock) {
        opened ?: PhotoNoteStore(app).also { opened = it }
    }

    fun close() {
        writing.launch { writes.withLock { settling.withLock { synchronized(lock) { opened?.close(); opened = null } } } }
    }

    // Atlas's own editor replaces the bytes of a photo: its memory stays with it, as its albums do (#1584).

    override fun beforeWrite(volumeName: String, mediaId: Long, uri: String, current: ByteArray, next: ByteArray) {
        val store = storeOrNull() ?: return
        if (store.notesAt(volumeName, mediaId).isEmpty()) return
        val original = MediaFingerprinter.of(current, MediaByteView.ORIGINAL)
        val view = AndroidMediaFingerprints.currentView(app)
        val readable = if (view == MediaByteView.ORIGINAL) original else AndroidMediaFingerprints.ofUri(app, uri, view)
        store.expectOwnWrite(volumeName, mediaId, listOfNotNull(readable, original),
            MediaFingerprinter.of(next, MediaByteView.ORIGINAL) ?: return)
    }

    override fun afterWrite(volumeName: String, mediaId: Long, uri: String, written: ByteArray) {
        val store = storeOrNull() ?: return
        val view = AndroidMediaFingerprints.currentView(app)
        if (view == MediaByteView.ORIGINAL || store.notesAt(volumeName, mediaId).none { it.ref.ownWrite != null }) return
        val original = MediaFingerprinter.of(written, MediaByteView.ORIGINAL) ?: return
        AndroidMediaFingerprints.ofUri(app, uri, view)?.let { store.replaceOwnWrite(volumeName, mediaId, original, it) }
    }

    /** The store's own errors never hold a memory's text ([PhotoNoteStore]); the reason is logged as it is. */
    private fun logged(what: String, failure: Throwable) { Log.w(PhotoNoteStore.LOG_TAG, what, failure) }

    companion object {
        private const val MOST_KNOWN = 256
        fun keyOf(record: MediaRecord) = MediaKey(record.volumeName, record.id)
    }
}

/** Both hear of the editor's write; when one of them fails, the other still does, and the reason comes out after it. */
internal fun OwnPhotoWrites.and(other: OwnPhotoWrites): OwnPhotoWrites = object : OwnPhotoWrites {
    private fun both(tell: OwnPhotoWrites.() -> Unit) = try { this@and.tell() } finally { other.tell() }
    override fun beforeWrite(volumeName: String, mediaId: Long, uri: String, current: ByteArray, next: ByteArray) =
        both { beforeWrite(volumeName, mediaId, uri, current, next) }
    override fun afterWrite(volumeName: String, mediaId: Long, uri: String, written: ByteArray) =
        both { afterWrite(volumeName, mediaId, uri, written) }
}
