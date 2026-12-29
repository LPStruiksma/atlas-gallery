package nl.atlas.gallery.featurenotes

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.CollectionManifest
import nl.atlas.gallery.featurecollections.CollectionManifestCodec
import nl.atlas.gallery.featurecollections.CollectionManifestException
import nl.atlas.gallery.featurecollections.MediaByteView
import nl.atlas.gallery.featurecollections.MediaCatalogueScope
import nl.atlas.gallery.featurecollections.MediaFingerprint
import nl.atlas.gallery.featurecollections.MediaRefResolver
import nl.atlas.gallery.featurecollections.MediaRefReason
import nl.atlas.gallery.featurecollections.MediaRefState
import nl.atlas.gallery.featurepersistence.NativePeopleNamesBackupCodec
import nl.atlas.gallery.featurepersistence.NativePeopleNamesSnapshot
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.Base64
import java.util.UUID

/** NOTE-1C. The names format rejects both new versions and trailing bytes.
 * Older importers skip rejected pairs with unknown face and person keys. Reserve
 * one sentinel face and a person-key namespace for ordered base64url chunks.
 * Strip them before counting decisions or handing the snapshot to People.
 */
internal object PhotoNoteBackup {
    private const val FACE = "00000000000000000000000000000000"
    private const val PREFIX = "_atlas_notes_1_"
    private const val CHUNK = 104 // prefix + six digits + chunk fits the 128-character person key

    fun include(document: ByteArray, notes: List<StoredPhotoNote>): ByteArray {
        if (notes.isEmpty()) return document
        val people = NativePeopleNamesBackupCodec.decode(document)
        // The shared manifest codec exports only portable reference evidence.
        val refs = CollectionManifestCodec.encode(CollectionManifest(0L, emptyList(), notes.map { it.ref }))
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            fun field(value: String) {
                val bytes = value.encodeToByteArray(throwOnInvalidSequence = true)
                out.writeInt(bytes.size)
                out.write(bytes)
            }
            field(refs)
            for (note in notes) {
                out.writeLong(note.createdAtMillis)
                out.writeLong(note.updatedAtMillis)
                field(note.text)
            }
        }
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString(buffer.toByteArray())
        val pairs = people.rejected.toMutableSet()
        payload.chunkedSequence(CHUNK).forEachIndexed { index, chunk ->
            require(pairs.add(FACE to (key(index) + chunk))) { "Duplicate photo memory chunk" }
        }
        return NativePeopleNamesBackupCodec.encode(people.copy(rejected = pairs))
    }

    private fun key(index: Int) = PREFIX + index.toString().padStart(6, '0')

    fun extract(snapshot: NativePeopleNamesSnapshot): Pair<NativePeopleNamesSnapshot, List<StoredPhotoNote>> {
        val chunks = snapshot.rejected.filter { it.first == FACE && it.second.startsWith(PREFIX) }
        if (chunks.isEmpty()) return snapshot to emptyList()
        val payload = buildString {
            chunks.sortedBy { it.second }.forEachIndexed { index, (_, value) ->
                val key = key(index)
                require(value.startsWith(key)) { "Missing or duplicate photo memory chunk" }
                append(value, key.length, value.length)
            }
        }
        val notes = try {
            DataInputStream(Base64.getUrlDecoder().decode(payload).inputStream()).use { input ->
                fun field(): String {
                    val size = input.readInt()
                    require(size in 0..input.available()) { "Invalid photo memory field length" }
                    return ByteArray(size).also { input.readFully(it) }.decodeToString(throwOnInvalidSequence = true)
                }
                val manifest = CollectionManifestCodec.decode(field())
                require(manifest.collections.isEmpty() && manifest.refs.isNotEmpty()) { "Invalid photo memory references" }
                val rows = manifest.refs.map { ref ->
                    val created = input.readLong()
                    val updated = input.readLong()
                    val text = field()
                    require(text.isNotBlank()) { "Blank photo memory" }
                    StoredPhotoNote(0L, ref.uid, text, created, updated, ref,
                        MediaRefState.AMBIGUOUS, MediaRefReason.NO_CANDIDATE)
                }
                require(input.available() == 0) { "Trailing photo memory data" }
                rows
            }
        } catch (failure: IOException) {
            throw IllegalArgumentException("Invalid photo memory data", failure)
        } catch (failure: CollectionManifestException) {
            throw IllegalArgumentException("Invalid photo memory references", failure)
        }
        return snapshot.copy(rejected = snapshot.rejected - chunks.toSet()) to notes
    }

    /** An absent photo stays unknown until a current catalogue proves a match. */
    fun relink(
        store: PhotoNoteStore,
        catalogue: List<MediaRecord>,
        scope: MediaCatalogueScope,
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint?,
        currentView: MediaByteView,
        checkActive: () -> Unit = {}
    ) {
        val waiting = store.unknownNotes().filter { it.reason == MediaRefReason.NO_CANDIDATE }
        if (waiting.isEmpty()) return
        val results = MediaRefResolver.resolve(waiting.map { it.ref }, catalogue, scope,
            fingerprintOf, checkActive, currentView)
        val matches = results.indices.filter { results[it].isResolved }
        checkActive()
        if (matches.isNotEmpty()) store.applyResolutions(matches.map { waiting[it] }, matches.map { results[it] })
    }

    /** Keep a divergent edit under a stable uid so replaying the backup is additive only once. */
    fun restore(store: PhotoNoteStore, notes: List<StoredPhotoNote>) {
        if (notes.isEmpty()) return
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            for (note in notes) {
                var candidate = note
                while (true) {
                    val saved = store.undoClear(ClearedPhotoNote(candidate))
                    if (saved.text == note.text) break
                    val uid = UUID.nameUUIDFromBytes(
                        (candidate.uid + "\u0000" + note.text).toByteArray()
                    ).toString()
                    candidate = note.copy(uid = uid, ref = note.ref.copy(uid = uid))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
