package nl.atlas.gallery.featureorganization

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurecollections.AlbumNameCheck

const val EMPTY_FOLDER_LOG = "ATLAS_EMPTY_FOLDER"

/**
 * #1855 ALBUM-M1c: a folder the user made in Atlas that has no file yet.
 * Android has no empty folders in MediaStore and Atlas writes no files of its
 * own, so the folder lives only here (volume + normalized relative path) until
 * the first real item is copied or moved into it. Then MediaStore shows the
 * physical folder and [EmptyFolderRegistry.reconcile] drops this entry, so
 * Folders never shows the same folder twice.
 */
data class EmptyFolder(val volumeName: String, val relativePath: String, val createdAtMillis: Long) {
    val key: AlbumBucketKey get() = AlbumBucketKey(volumeName, relativePath)
    val name: String get() = relativePath.trimEnd('/').substringAfterLast('/')
}

/** Where the registry keeps its one string; SharedPreferences in the app, a field in tests. */
interface EmptyFolderStore {
    fun read(): String?
    fun write(value: String)
}

sealed interface EmptyFolderChange {
    data class Created(val folder: EmptyFolder) : EmptyFolderChange
    data class Renamed(val from: EmptyFolder, val to: EmptyFolder) : EmptyFolderChange
    data class Deleted(val folder: EmptyFolder) : EmptyFolderChange
    /** Typed name refused; the registry is unchanged. */
    data class Refused(val problem: AlbumNameProblem) : EmptyFolderChange
    /** Same name as now: nothing to write. */
    data object Unchanged : EmptyFolderChange
    /** No such empty folder (already filled, deleted or never made); the registry is unchanged. */
    data object Missing : EmptyFolderChange
}

/**
 * Create, rename, delete and reconcile empty folders. Only an explicit
 * [create] adds an entry: refresh, reconcile and relaunch never bring a
 * deleted or filled folder back. Names follow the picker's Create album rules
 * ([albumNameProblem]) and new folders go under [NEW_ALBUM_PARENT], like the
 * picker's, so the first copy lands exactly where the empty folder said.
 */
class EmptyFolderRegistry(
    private val store: EmptyFolderStore,
    private val clock: () -> Long = System::currentTimeMillis
) {
    /** Newest first. */
    @Synchronized fun entries(): List<EmptyFolder> = decodeEmptyFolders(store.read())

    /** Stored lines that were not used, each with its exact reason; kept in the store, never erased. */
    @Synchronized fun rejected(): List<RejectedEmptyFolderLine> = decodeEmptyFolderStore(store.read()).rejected

    @Synchronized fun create(
        rawName: String,
        physical: Collection<AlbumBucketKey>,
        volumeName: String = PRIMARY_VOLUME
    ): EmptyFolderChange {
        val now = entries()
        albumNameProblem(rawName, physical + now.map { it.key }, volumeName)
            ?.let { return EmptyFolderChange.Refused(it) }
        val folder = EmptyFolder(volumeName, newAlbumRelativePath(rawName), clock())
        save(listOf(folder) + now)
        return EmptyFolderChange.Created(folder)
    }

    @Synchronized fun rename(
        folder: AlbumBucketKey,
        rawName: String,
        physical: Collection<AlbumBucketKey>
    ): EmptyFolderChange {
        val now = entries()
        val current = now.firstOrNull { sameFolder(it.key, folder) } ?: return EmptyFolderChange.Missing
        val parent = current.relativePath.trimEnd('/').substringBeforeLast('/', "").let {
            if (it.isEmpty()) "" else "$it/"
        }
        if (parent + rawName.trim() + "/" == current.relativePath) return EmptyFolderChange.Unchanged
        // The folder itself never blocks its own new name (a change of case only is fine).
        val others = physical + now.filter { it !== current }.map { it.key }
        albumNameProblem(rawName, others, current.volumeName)?.let { return EmptyFolderChange.Refused(it) }
        val renamed = current.copy(relativePath = parent + rawName.trim() + "/")
        save(now.map { if (it === current) renamed else it })
        return EmptyFolderChange.Renamed(current, renamed)
    }

    @Synchronized fun delete(folder: AlbumBucketKey): EmptyFolderChange {
        val now = entries()
        val current = now.firstOrNull { sameFolder(it.key, folder) } ?: return EmptyFolderChange.Missing
        save(now.filter { it !== current })
        return EmptyFolderChange.Deleted(current)
    }

    /**
     * Drops every entry MediaStore now shows as a real folder (the first copy
     * or move arrived, or the folder appeared some other way). Only positive
     * evidence removes an entry: a folder missing from a partial or filtered
     * list keeps its entry. Returns the entries dropped.
     */
    @Synchronized fun reconcile(physical: Collection<AlbumBucketKey>): List<EmptyFolder> {
        if (physical.isEmpty()) return emptyList()
        val now = entries()
        val filled = now.filter { entry -> physical.any { sameFolder(it, entry.key) } }
        if (filled.isNotEmpty()) save(now - filled.toSet())
        return filled
    }

    /** Rejected lines are written back verbatim, so their record outlives every later change. */
    private fun save(entries: List<EmptyFolder>) {
        val kept = decodeEmptyFolderStore(store.read()).rejected.map { it.line }
        store.write((listOf(encodeEmptyFolders(entries)).filter { it.isNotEmpty() } + kept).joinToString("\n"))
    }

    companion object {
        const val PRIMARY_VOLUME = "external_primary"
    }
}

/** MediaStore paths are case-insensitive on shared storage; "external" is the primary volume. */
fun sameFolder(a: AlbumBucketKey, b: AlbumBucketKey): Boolean =
    sameStorageVolume(a.volumeName, b.volumeName) &&
        a.relativePath.lowercase(Locale.ROOT) == b.relativePath.lowercase(Locale.ROOT)

private const val FIELD = '\u0001'

fun encodeEmptyFolders(entries: List<EmptyFolder>): String =
    entries.joinToString("\n") { "${it.volumeName}$FIELD${it.relativePath}$FIELD${it.createdAtMillis}" }

/** A stored line that is not used as an empty folder, verbatim, with the exact reason. */
data class RejectedEmptyFolderLine(val line: String, val reason: String)

data class EmptyFolderStoreContents(val entries: List<EmptyFolder>, val rejected: List<RejectedEmptyFolderLine>)

/** Usable entries, newest first. Rejected lines are in [decodeEmptyFolderStore]. */
fun decodeEmptyFolders(stored: String?): List<EmptyFolder> = decodeEmptyFolderStore(stored).entries

/**
 * Malformed or unsafe lines are never guessed into another folder, and never
 * silently lost: each one comes back in [EmptyFolderStoreContents.rejected]
 * with its exact reason, and the registry writes it back unchanged.
 */
fun decodeEmptyFolderStore(stored: String?): EmptyFolderStoreContents {
    if (stored.isNullOrEmpty()) return EmptyFolderStoreContents(emptyList(), emptyList())
    val kept = ArrayList<EmptyFolder>()
    val rejected = ArrayList<RejectedEmptyFolderLine>()
    for (line in stored.split('\n')) {
        if (line.isEmpty()) continue
        val parts = line.split(FIELD)
        if (parts.size != 3) {
            rejected += RejectedEmptyFolderLine(line, "field-count=${parts.size} expected=3")
            continue
        }
        val (volume, path, created) = parts
        val at = created.toLongOrNull()
        val reason = when {
            at == null -> "created-at-not-a-number value=\"$created\""
            volume.isBlank() -> "blank-volume"
            else -> unsafeFolderPathReason(path)
        }
        if (reason != null) {
            rejected += RejectedEmptyFolderLine(line, reason)
            continue
        }
        val folder = EmptyFolder(volume, path, at!!)
        val earlier = kept.firstOrNull { sameFolder(it.key, folder.key) }
        if (earlier != null) {
            rejected += RejectedEmptyFolderLine(line,
                "same-folder-as volume=${earlier.volumeName} path=${earlier.relativePath}")
            continue
        }
        kept += folder
    }
    return EmptyFolderStoreContents(kept.sortedByDescending { it.createdAtMillis }, rejected)
}

/** Null when [path] is a safe relative folder path; else the exact rule it breaks. */
private fun unsafeFolderPathReason(path: String): String? {
    if (!path.endsWith('/')) return "path-without-trailing-slash"
    if (path.startsWith('/')) return "absolute-path"
    if (path.contains('\\')) return "backslash-in-path"
    val parts = path.split('/').dropLast(1)
    if (parts.isEmpty()) return "empty-path"
    parts.forEachIndexed { index, part ->
        when {
            part.isBlank() -> return "blank-component index=$index"
            part.startsWith('.') -> return "dot-component index=$index"
            part.any { it.isISOControl() } -> return "control-character index=$index"
        }
    }
    return null
}

/** Every real folder in the inventory (volume + relative path), for name checks and reconcile. */
fun physicalFolderKeys(media: List<MediaRecord>): Set<AlbumBucketKey> {
    val keys = HashSet<AlbumBucketKey>()
    for (record in media) if (record.relativePath.isNotEmpty()) keys += AlbumBucketKey(record.volumeName, record.relativePath)
    return keys
}

/** An empty folder as a Folders card: no cover, count 0. */
fun EmptyFolder.toAlbumSummary(): AlbumSummary = AlbumSummary(
    relativePath = relativePath, title = name, mediaCount = 0, photoCount = 0, videoCount = 0,
    coverUri = null, coverIsVideo = false, latestAtMillis = createdAtMillis, volumeName = volumeName
)

/**
 * Folders (or picker) cards with the empty folders first, newest first, so a
 * new folder is in view at once. An entry MediaStore already shows is left
 * out even before reconcile has run, so no folder is listed twice.
 */
fun withEmptyFolders(albums: List<AlbumSummary>, empty: List<EmptyFolder>): List<AlbumSummary> {
    if (empty.isEmpty()) return albums
    val shown = empty.filter { entry ->
        albums.none { sameFolder(AlbumBucketKey(it.volumeName, it.relativePath), entry.key) }
    }
    return if (shown.isEmpty()) albums else shown.map { it.toAlbumSummary() } + albums
}

fun emptyFolderProblemText(problem: AlbumNameProblem): String =
    if (problem == AlbumNameProblem.EXISTS) "A folder with this name already exists"
    else albumNameProblemText(problem)

/** Live check for the New folder / Rename folder sheet; the registry has the last word. */
fun emptyFolderNameCheck(
    typed: String,
    existing: Collection<AlbumBucketKey>,
    current: String? = null,
    volumeName: String = EmptyFolderRegistry.PRIMARY_VOLUME
): AlbumNameCheck {
    val name = typed.trim()
    if (name.isEmpty() || name == current) return AlbumNameCheck.Blank
    return albumNameProblem(name, existing, volumeName)
        ?.let { AlbumNameCheck.Problem(emptyFolderProblemText(it)) } ?: AlbumNameCheck.Ok
}

/** The registry in Atlas's own private preferences, next to hidden albums and the album order. */
class PreferencesEmptyFolderStore(private val preferences: SharedPreferences) : EmptyFolderStore {
    override fun read(): String? = preferences.getString(KEY, null)
    override fun write(value: String) {
        preferences.edit().putString(KEY, value).apply()
    }

    companion object {
        const val FILE = "atlas_empty_folders"
        const val KEY = "folders"
        fun of(context: Context) = PreferencesEmptyFolderStore(
            context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE))
    }
}

/** Compose holder: [entries] follows every change so Folders and the picker redraw. */
@Stable
class EmptyFolders(private val registry: EmptyFolderRegistry) {
    var entries by mutableStateOf(registry.entries())
        private set

    init {
        // Unused stored lines keep their full record: the line itself and why it was not used.
        registry.rejected().forEach { Log.w(EMPTY_FOLDER_LOG, "stored line not used: ${it.reason} line=${it.line.replace(FIELD, '|')}") }
    }

    fun create(name: String, physical: Collection<AlbumBucketKey>) = apply(registry.create(name, physical))
    fun rename(folder: AlbumBucketKey, name: String, physical: Collection<AlbumBucketKey>) =
        apply(registry.rename(folder, name, physical))
    fun delete(folder: AlbumBucketKey) = apply(registry.delete(folder))

    fun reconcile(physical: Collection<AlbumBucketKey>) {
        val dropped = registry.reconcile(physical)
        if (dropped.isNotEmpty()) {
            Log.i(EMPTY_FOLDER_LOG, "reconciled ${dropped.size} now real: ${dropped.joinToString { it.relativePath }}")
            entries = registry.entries()
        }
    }

    fun find(folder: AlbumBucketKey?): EmptyFolder? =
        folder?.let { key -> entries.firstOrNull { sameFolder(it.key, key) } }

    private fun apply(change: EmptyFolderChange): EmptyFolderChange {
        Log.i(EMPTY_FOLDER_LOG, change.toString())
        entries = registry.entries()
        return change
    }
}

@Composable
fun rememberEmptyFolders(): EmptyFolders {
    val context = LocalContext.current
    return remember(context.applicationContext) {
        EmptyFolders(EmptyFolderRegistry(PreferencesEmptyFolderStore.of(context)))
    }
}
