package nl.atlas.gallery.featurecollections

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages

/**
 * ORG-2 (#1568): every album change the screens make. Each one writes ledger
 * rows only, says what happened in the one message line, and offers an exact
 * Undo when something changed. No file is read, copied, moved or deleted here.
 * A failure keeps its full reason in the log and says so on screen.
 */
class AlbumActions(
    private val runtime: CollectionsRuntime,
    private val scope: CoroutineScope,
    private val messages: SelectionResultMessages,
    private val now: () -> Long = System::currentTimeMillis
) {
    /**
     * D2/D3: adds the selection to [entry]; Undo removes only what this call
     * added. [records] runs off the main thread; null means the selection went
     * stale (a new publication) and nothing is written.
     */
    fun add(entry: AlbumEntry, records: () -> List<MediaRecord>?, onDone: () -> Unit = {}) = run("add") {
        val collectionId = entry.collection.id
        val result = runtime.edit { ledger -> records()?.let { ledger.add(collectionId, it, now()) } }
        if (result == null) { stale(); return@run }
        onDone()
        show(addedMessage(result.added, entry.title),
            if (result.newMembers.isEmpty() && result.clearedExclusions.isEmpty()) null else undo {
                runtime.edit {
                    it.remove(collectionId, result.newMembers, now())
                    // ORG-LIVE: a hand add that cancelled a removal puts the removal back.
                    it.reexclude(collectionId, result.clearedExclusions)
                }
            })
    }

    /** B4: makes the album and adds [records] in one step. Undo deletes the new album. */
    fun create(title: String, records: () -> List<MediaRecord>?, onDone: (AtlasCollection) -> Unit = {}) = run("create") {
        val made = runtime.edit { ledger ->
            val chosen = records() ?: return@edit null
            val collection = ledger.createList(title, now())
            val added = if (chosen.isEmpty()) 0 else ledger.add(collection.id, chosen, now()).added
            collection to added
        }
        if (made == null) { stale(); return@run }
        val (collection, added) = made
        onDone(collection)
        val text = if (added == 0) "Made ${collection.title}" else addedMessage(added, collection.title)
        show(text, undo { runtime.edit { it.deleteCollection(collection.id) } })
    }

    /**
     * ORG-LIVE (#1788): makes a living album from [rule]. Nothing is copied;
     * the album fills itself from the rule. Undo deletes the new album.
     */
    fun createLiving(title: String, rule: LivingRule, onDone: (AtlasCollection) -> Unit = {}) = run("create living") {
        val collection = runtime.edit { it.createLiving(title, rule, now()) } ?: return@run
        onDone(collection)
        show("Made ${collection.title}", undo { runtime.edit { it.deleteCollection(collection.id) } })
    }

    /** ORG-LIVE: saves edited rules. Hand-added and removed photos stay as they are. Undo restores the old rule. */
    fun saveRule(entry: AlbumEntry, rule: LivingRule) = run("save rule") {
        val collectionId = entry.collection.id
        val previous = runtime.edit { it.setRule(collectionId, rule, now()) } ?: return@run
        show("Rules saved", undo {
            val old = LivingRuleCodec.decodeText(previous)
            runtime.edit { it.setRule(collectionId, old, now()) }
        })
    }

    /** C3/C8: removes memberships only; the photos stay. Undo puts them back with their times. */
    fun remove(entry: AlbumEntry, uris: Set<String>, onDone: () -> Unit = {}) = run("remove") {
        if (entry.isLiving) { removeFromLiving(entry, uris, onDone); return@run }
        val collectionId = entry.collection.id
        val refIds = entry.refIdsOf(uris)
        if (refIds.isEmpty()) { onDone(); return@run }
        val removed = runtime.edit { ledger ->
            val before = ledger.membershipsOf(collectionId, refIds)
            ledger.remove(collectionId, refIds, now())
            before
        } ?: return@run
        onDone()
        show(removedMessage(removed.size, entry.title), undo {
            runtime.edit { it.readd(collectionId, removed, now()) }
        })
    }

    /**
     * ORG-LIVE: Remove from a living album records a removal, so the photo stays
     * out after every rescan even though it matches; a hand-added photo stops
     * being one. The photo stays on the phone. Undo puts back exactly that.
     */
    private suspend fun removeFromLiving(entry: AlbumEntry, uris: Set<String>, onDone: () -> Unit) {
        val collectionId = entry.collection.id
        val records = entry.shown.filter { it.uri in uris }
        if (records.isEmpty()) { onDone(); return }
        val result = runtime.edit { it.exclude(collectionId, records, now()) } ?: return
        onDone()
        show(removedMessage(records.size, entry.title), undo {
            runtime.edit { it.undoExclude(collectionId, result, now()) }
        })
    }

    fun rename(entry: AlbumEntry, title: String) = run("rename") {
        val old = entry.title
        val collectionId = entry.collection.id
        runtime.edit { it.rename(collectionId, title, now()) } ?: return@run
        show("Renamed to $title", undo { runtime.edit { it.rename(collectionId, old, now()) } })
    }

    /** C7: deletes the list, never a photo. No dialog: Undo restores the album and its members. */
    fun delete(entry: AlbumEntry, onDone: () -> Unit) = run("delete") {
        val deleted = runtime.edit { it.deleteCollection(entry.collection.id) } ?: return@run
        onDone()
        show(deletedMessage(entry.title), undo { runtime.edit { it.restoreCollection(deleted) } })
    }

    private fun stale() = messages.show("Selection changed. Select again.")

    private fun show(text: String, action: SelectionResultAction?) = messages.show(text, action = action)

    private fun undo(block: suspend () -> Unit) = SelectionResultAction("Undo", "atlas-album-undo") {
        run("undo") { block() }
    }

    private fun run(what: String, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Raw record for diagnostics; the screen says plainly that nothing was saved.
                Log.w(TAG, "album $what failed", failure)
                messages.show("Couldn’t change the album. ${failure.javaClass.simpleName}: ${failure.message}")
            }
        }
    }

    private companion object { const val TAG = "AtlasAlbums" }
}
