package nl.atlas.gallery.featurepersistence

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import nl.atlas.gallery.GalleryViewModel
import nl.atlas.gallery.featurecollections.AndroidMediaFingerprints
import nl.atlas.gallery.featurecollections.collectionsCatalogueOf
import nl.atlas.gallery.featurecollections.mountedMediaVolumes
import nl.atlas.gallery.featurenotes.PhotoNoteBackup
import nl.atlas.gallery.featurenotes.PhotoNoteStore
import nl.atlas.gallery.featurepeople.groups.PersonGroupBackup
import nl.atlas.gallery.featurepeople.groups.PersonGroupFileStore
import nl.atlas.gallery.featureperf.ForegroundActivity
import nl.atlas.gallery.readGalleryMediaGrant
import nl.atlas.gallery.PeopleBackupPreview
import nl.atlas.gallery.PeopleRepository
import nl.atlas.gallery.PeopleRestoreComparison
import nl.atlas.gallery.PeopleDiscoveryHost

/**
 * Backup and restore use only user-chosen SAF documents. After restore the
 * gallery can verify pending photo references against its authorized scans.
 * Lane I must wire ACTION_CREATE_DOCUMENT / ACTION_OPEN_DOCUMENT and explicit
 * consent, off the UI thread and inside the existing People sync mutex.
 */
class PeopleSafBackupIO(private val resolver: ContentResolver) {
    // The existing SAF entry point receives only a resolver. Capture the application
    // while the gallery is composing, before the document picker takes focus.
    private val imports = MutableStateFlow(0L)
    private val app = ForegroundActivity.current?.also { activity ->
        if (activity is ComponentActivity) {
            val app = activity.applicationContext
            val gallery = ViewModelProvider(activity)[GalleryViewModel::class.java]
            activity.lifecycleScope.launch(Dispatchers.IO) {
                gallery.publishedInventory.combine(imports) { inventory, _ -> inventory }
                    .collectLatest { inventory ->
                        try {
                            if (!app.getDatabasePath(PhotoNoteStore.DATABASE_NAME).exists()) return@collectLatest
                            val catalogue = collectionsCatalogueOf(inventory) { mountedMediaVolumes(app) }
                                ?: return@collectLatest
                            if (inventory.scanBoundGrant != readGalleryMediaGrant(app)) return@collectLatest
                            val context = currentCoroutineContext()
                            PhotoNoteStore(app).use { store ->
                                PhotoNoteBackup.relink(store, catalogue.records, catalogue.scope,
                                    { record, view -> AndroidMediaFingerprints.of(app, record, view) },
                                    AndroidMediaFingerprints.currentView(app)) {
                                    context.ensureActive()
                                    if (gallery.publishedInventory.value !== inventory)
                                        throw CancellationException("Photo catalogue changed")
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            android.util.Log.w(PhotoNoteStore.LOG_TAG, "Cannot relink restored memories", failure)
                        }
                    }
            }
        }
    }?.applicationContext

    private fun noteContext() = checkNotNull(app) { "Reopen Atlas to back up memories" }

    companion object {
        const val MIME_TYPE = "application/octet-stream"
        const val SUGGESTED_NAME = "atlas-people.atlaspeople"
        const val NAMES_SUGGESTED_NAME = "atlas-people-names.atlasnames"

        /** What a backup of names holds: "1 name and 12 answers"; an answer is one given about a face or a group. */
        fun namesAndAnswers(names: Int, answers: Int): String =
            (if (names == 1) "1 name" else "%,d names".format(names)) + " and " +
                if (answers == 1) "1 answer" else "%,d answers".format(answers)

        const val NAMES_EXPORT_WARNING =
            "This file holds private names, birth dates, relationships, groups, your answers about faces, and memories of photos " +
            "with their text, file names and folders. It holds no photos and nothing a face can be recognised by. " +
            "The file is not encrypted, and the app you save it to may copy it to a cloud. " +
            "Choose this phone to keep it offline."
        const val NAMES_IMPORT_WARNING =
            "Restoring adds groups and memories, and keeps the relationships and memories you have. " +
            "People that Atlas found again on this phone get their name, birth date and your answers back, " +
            "and are hidden or ignored again. The names they have now may change. What belongs to nobody here, " +
            "or goes against an answer you gave, is left out. Your photos do not change."
    }

    // Separate from the path-bearing backup; both retain independent formats.
    /** Runs only after a fresh, affirmative destination warning and SAF choice. */
    internal fun exportNamesToSelectedDocument(
        uri: Uri, host: PeopleDiscoveryHost, galleryGrant: String?,
        destinationRiskAcknowledged: Boolean
    ): NativePeopleNamesPreview {
        require(destinationRiskAcknowledged) { "Accept the document-provider warning first" }
        validateDocumentUri(uri)
        val names = host.exportNamesBackup(galleryGrant)
        val context = noteContext()
        val withNotes = if (context.getDatabasePath(PhotoNoteStore.DATABASE_NAME).exists()) {
            PhotoNoteStore(context).use { PhotoNoteBackup.include(names, it.notes()) }
        } else names
        val bytes = PersonGroupBackup.include(withNotes, PersonGroupFileStore.inFilesDir(context.filesDir).read())
        val preview = NativePeopleNamesBackupCodec.preview(bytes)
        PeopleDocumentTransport.writeAndReadBack(
            bytes, openOutput = { resolver.openOutputStream(uri, "w") },
            openInput = { resolver.openInputStream(uri) }
        )
        return preview
    }

    internal fun previewNamesImport(uri: Uri): NativePeopleNamesPreview {
        validateDocumentUri(uri)
        return NativePeopleNamesBackupCodec.preview(
            PeopleDocumentTransport.readBounded(
                resolver.openInputStream(uri) ?: error("Selected names backup is unreadable"),
                NativePeopleNamesBackupCodec.MAX_BYTES
            )
        )
    }

    /** Reopen document at approval. An edited or swapped provider file is refused. */
    internal fun importNamesFromSelectedDocument(
        uri: Uri, host: PeopleDiscoveryHost, galleryGrant: String?,
        approvedChecksum: String, explicitlyApproved: Boolean
    ): NativePeopleNamesImportResult {
        require(explicitlyApproved) { "Names import needs explicit approval" }
        validateDocumentUri(uri)
        val bytes = PeopleDocumentTransport.readBounded(
            resolver.openInputStream(uri) ?: error("Selected names backup is unreadable"),
            NativePeopleNamesBackupCodec.MAX_BYTES
        )
        require(NativePeopleNamesBackupCodec.checksum(bytes) == approvedChecksum) {
            "Names backup changed after preview"
        }
        val backup = NativePeopleNamesBackupCodec.decodeWithExtras(bytes)
        if (backup.notes.isEmpty() && backup.groups.members.isEmpty()) {
            return host.importNamesBackup(galleryGrant, bytes, approvedChecksum)
        }
        val context = noteContext()
        val result = host.importNamesBackup(galleryGrant, bytes, approvedChecksum)
        if (backup.notes.isNotEmpty()) {
            PhotoNoteStore(context).use { PhotoNoteBackup.restore(it, backup.notes) }
            imports.value++
        }
        if (backup.groups.members.isEmpty()) return result
        val groups = PersonGroupBackup.restore(PersonGroupFileStore.inFilesDir(context.filesDir),
            backup.groups, backup.people.names.keys)
        host.personGroups.reload()
        return NativePeopleNamesImportResult(result.applied + groups.applied, result.skipped + groups.skipped)
    }

    data class ExportReceipt(val rowCount: Int, val byteCount: Int, val sha256: String)

    fun exportToSelectedDocument(
        uri: Uri,
        repository: PeopleRepository,
        destinationRiskAcknowledged: Boolean
    ): ExportReceipt {
        require(destinationRiskAcknowledged) { "Review the SAF destination privacy warning first" }
        validateDocumentUri(uri)
        val prepared = repository.preparePeopleBackupExport()
        val data = prepared.bytes
        val preview = prepared.preview
        // Provider-controlled (not guaranteed filesystem-atomic): fail closed if
        // an independently reopened document does not match every saved byte.
        PeopleDocumentTransport.writeAndReadBack(
            data,
            openOutput = { resolver.openOutputStream(uri, "w") },
            openInput = { resolver.openInputStream(uri) }
        )
        return ExportReceipt(preview.rowCount, data.size, preview.sha256)
    }

    /** Pure read/verify. The UI displays this before enabling the import action. */
    fun previewSelectedImport(uri: Uri, repository: PeopleRepository): PeopleBackupPreview {
        validateDocumentUri(uri)
        return repository.previewPeopleBackup(PeopleDocumentTransport.readBounded(
            resolver.openInputStream(uri) ?: error("Selected backup cannot be read")
        ))
    }

    /**
     * Optional, more useful additive restore preview for U's explicit consent UI.
     * It does not mutate confirmed labels, document provider
     * data or SAF grants. Still reopen the chosen URI upon final approval.
     */
    fun compareSelectedImport(uri: Uri, repository: PeopleRepository): PeopleRestoreComparison {
        validateDocumentUri(uri)
        val bytes = PeopleDocumentTransport.readBounded(
            resolver.openInputStream(uri) ?: error("Selected backup cannot be read")
        )
        return repository.compareNativeBackupWithCurrentPeople(bytes)
    }

    /** Re-read on approval so a changed provider document cannot bypass preview. */
    fun importSelectedDocument(
        uri: Uri,
        repository: PeopleRepository,
        approvedPreviewSha256: String,
        explicitlyApproved: Boolean
    ): Int {
        require(explicitlyApproved) { "People restore requires separate affirmative approval" }
        validateDocumentUri(uri)
        // The repository checks approval SHA and decodes the original bytes
        // BEFORE it starts its SQLite write transaction. Re-decoding here
        // first would allocate a second potentially huge People row graph.
        val bytes = PeopleDocumentTransport.readBounded(
            resolver.openInputStream(uri) ?: error("Selected backup is no longer readable")
        )
        return repository.mergeNativeBackup(bytes, approvedPreviewSha256)
    }

    private fun validateDocumentUri(uri: Uri) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank()) {
            "Choose a document with Android's Storage Access Framework"
        }
    }

}
