package nl.atlas.gallery.featureorganization

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import java.text.NumberFormat
import java.util.Locale

/**
 * #1853 ALBUM-M1a: rename a populated physical folder.
 *
 * Android has no "rename folder" call for an app without all-files access, so
 * a folder is renamed by moving every item's RELATIVE_PATH to the new folder
 * after Android's own write consent (MediaStore.createWriteRequest). The steps:
 *  1. [plan]: fresh query of the folder, then [planAlbumRename].
 *  2. [currentBeforeConsent]: requery right before the consent request.
 *  3. [onConsent]: only after RESULT_OK, requery once more, then apply and
 *     verify every item's actual RELATIVE_PATH, DISPLAY_NAME and readability.
 * A lost plan (activity recreation) or a changed folder never applies.
 * Files move inside Android; no bytes pass through ATLAS.
 */
interface FolderRenameStore {
    /** Fresh whole-folder scope, including rows ATLAS does not show (Trash, pending). */
    fun scope(bucket: AlbumBucketKey): AlbumManageScope

    /** Fresh, complete membership of the folder (shown media only). */
    fun members(bucket: AlbumBucketKey): List<MediaRecord>

    /** Folders on the destination's volume that match [destination] ignoring case. */
    fun existingFolders(destination: AlbumBucketKey): Set<AlbumBucketKey>

    /** Every display name already in [folder] (any row state). */
    fun namesIn(folder: AlbumBucketKey): Set<String>

    /** One RELATIVE_PATH update; returns MediaStore's updated-row count or throws. */
    fun applyRelativePath(uri: String, relativePath: String): Int

    /** The row as it is now, or null when MediaStore no longer returns it. */
    fun observe(uri: String): FolderRenameObservation?
}

data class FolderRenameObservation(
    val relativePath: String?,
    val displayName: String?,
    val readable: Boolean,
    /** The provider's own reason when the row could not be opened. */
    val readFailure: String? = null
)

/** A plan waiting for Android's consent. [retry] plans move only items left behind. */
class FolderRenamePending(val plan: AlbumManagePlan, val newName: String, val retry: Boolean) {
    val destination: AlbumBucketKey get() = checkNotNull(plan.destination)
}

enum class FolderRenameItemOutcome { MOVED, NOT_MOVED, UNKNOWN }

data class FolderRenameResult(
    val source: AlbumBucketKey,
    val destination: AlbumBucketKey,
    val newName: String,
    val outcomes: Map<String, FolderRenameItemOutcome>,
    /** Raw per-item reasons for anything not MOVED (exception text, row counts, observed values). */
    val reasons: Map<String, String>
) {
    val moved: Int get() = outcomes.values.count { it == FolderRenameItemOutcome.MOVED }
    val notMoved: Int get() = outcomes.values.count { it == FolderRenameItemOutcome.NOT_MOVED }
    val unknown: Int get() = outcomes.values.count { it == FolderRenameItemOutcome.UNKNOWN }
    val complete: Boolean get() = outcomes.isNotEmpty() && moved == outcomes.size
}

sealed class FolderRenameConsentOutcome {
    data class Applied(val result: FolderRenameResult) : FolderRenameConsentOutcome()
    /** Android's dialog was denied or dismissed: nothing was written. */
    object Denied : FolderRenameConsentOutcome()
    /** The plan was lost (activity recreated): the consent is never replayed. */
    object LostPlan : FolderRenameConsentOutcome()
    /** The folder or destination changed between planning and consent: nothing was written. */
    data class Stale(val reason: String) : FolderRenameConsentOutcome()
}

class FolderRenameRunner(
    private val store: FolderRenameStore,
    private val maxConsentItems: Int = MAX_FOLDER_RENAME_ITEMS,
    private val log: (String) -> Unit = {}
) {
    /** First rename of [source] to [newName]: a fresh query, then the shared planner. */
    fun plan(source: AlbumBucketKey, newName: String): AlbumManageDecision {
        val scope = store.scope(source)
        val members = store.members(source)
        val candidate = AlbumBucketKey(source.volumeName,
            source.relativePath.dropLast(1).substringBeforeLast('/', "").let {
                if (it.isEmpty()) "" else "$it/"
            } + newName.trim() + "/")
        val decision = planAlbumRename(scope, members, newName,
            store.existingFolders(candidate), store.namesIn(candidate), maxConsentItems)
        log("plan items=${members.size} decision=${decision.describe()}")
        return decision
    }

    /** Retry after a partial rename: only the items still in [source], into [destination]. */
    fun planRetry(source: AlbumBucketKey, destination: AlbumBucketKey): AlbumManageDecision {
        val decision = planAlbumRenameRetry(store.scope(source), store.members(source), destination,
            store.namesIn(destination), maxConsentItems)
        log("retry plan decision=${decision.describe()}")
        return decision
    }

    /** Requery immediately before Android's consent request. */
    fun currentBeforeConsent(pending: FolderRenamePending): String? = staleReason(pending)
        .also { log("before consent stale=${it ?: "no"}") }

    /**
     * Android's consent came back. Applies only with RESULT_OK, a plan that
     * survived (never a recreated activity's) and a folder that is unchanged.
     */
    fun onConsent(pending: FolderRenamePending?, resultOk: Boolean): FolderRenameConsentOutcome {
        if (pending == null) {
            log("consent result ok=$resultOk plan=lost")
            return FolderRenameConsentOutcome.LostPlan
        }
        if (!resultOk) {
            log("consent denied")
            return FolderRenameConsentOutcome.Denied
        }
        staleReason(pending)?.let {
            log("after consent stale=$it")
            return FolderRenameConsentOutcome.Stale(it)
        }
        return FolderRenameConsentOutcome.Applied(apply(pending))
    }

    private fun staleReason(pending: FolderRenamePending): String? {
        val plan = pending.plan
        val scope = store.scope(plan.source)
        val members = store.members(plan.source)
        if (!albumManageScopeCurrent(plan, scope, members)) {
            return "folder changed: scope=${albumManageScopeRefusal(scope)?.name ?: "ok"} " +
                "bucketSame=${scope.bucket == plan.source} planned=${plan.uris.size} now=${members.size}"
        }
        val destination = pending.destination
        val names = store.namesIn(destination)
        if (pending.retry) {
            val taken = names.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
            val clash = plan.expectedNames.values.count { it.lowercase(Locale.ROOT) in taken }
            if (clash > 0) return "destination now holds $clash planned names"
        } else {
            if (names.isNotEmpty()) return "destination now holds ${names.size} items"
            if (store.existingFolders(destination).isNotEmpty()) {
                return "destination folder now exists"
            }
        }
        return null
    }

    private fun apply(pending: FolderRenamePending): FolderRenameResult {
        val plan = pending.plan
        val destination = pending.destination
        val updateNotes = HashMap<String, String>()
        for (uri in plan.uris) {
            try {
                val rows = store.applyRelativePath(uri, destination.relativePath)
                if (rows != 1) updateNotes[uri] = "update rows=$rows"
            } catch (failure: Exception) {
                updateNotes[uri] = "update threw ${failure.javaClass.name}: ${failure.message}"
            }
        }
        val outcomes = LinkedHashMap<String, FolderRenameItemOutcome>()
        val reasons = LinkedHashMap<String, String>()
        for (uri in plan.uris) {
            val observed = try {
                store.observe(uri)
            } catch (failure: Exception) {
                reasons[uri] = listOfNotNull(updateNotes[uri],
                    "verify threw ${failure.javaClass.name}: ${failure.message}").joinToString("; ")
                outcomes[uri] = FolderRenameItemOutcome.UNKNOWN
                continue
            }
            val expectedName = plan.expectedNames[uri]
            val outcome = when {
                observed == null -> FolderRenameItemOutcome.UNKNOWN
                observed.relativePath == destination.relativePath &&
                    observed.displayName == expectedName && observed.readable ->
                    FolderRenameItemOutcome.MOVED
                observed.relativePath == plan.source.relativePath &&
                    observed.displayName == expectedName -> FolderRenameItemOutcome.NOT_MOVED
                else -> FolderRenameItemOutcome.UNKNOWN
            }
            outcomes[uri] = outcome
            if (outcome != FolderRenameItemOutcome.MOVED) {
                reasons[uri] = listOfNotNull(updateNotes[uri],
                    if (observed == null) "row not returned after update"
                    else "observed pathIsSource=${observed.relativePath == plan.source.relativePath} " +
                        "pathIsDestination=${observed.relativePath == destination.relativePath} " +
                        "nameSame=${observed.displayName == expectedName} readable=${observed.readable}" +
                        (observed.readFailure?.let { " readFailure=$it" } ?: "")
                ).joinToString("; ")
            }
        }
        val result = FolderRenameResult(plan.source, destination, pending.newName, outcomes, reasons)
        log("applied retry=${pending.retry} moved=${result.moved} notMoved=${result.notMoved} " +
            "unknown=${result.unknown}")
        reasons.values.forEach { log("item: $it") }
        return result
    }
}

const val MAX_FOLDER_RENAME_ITEMS = 2_000

private fun AlbumManageDecision.describe(): String = when (this) {
    is AlbumManageDecision.Accepted -> "accepted items=${plan.uris.size}"
    is AlbumManageDecision.Refused -> "refused ${reason.name}"
}

/** What the folder page More shows: null = offer Rename folder. */
sealed class FolderRenameAvailability {
    object Offer : FolderRenameAvailability()
    /** Listed but dimmed, with one line saying why. */
    data class Unavailable(val reason: String) : FolderRenameAvailability()
    /** Not listed at all (system folder, not a folder, Android 10). */
    object Absent : FolderRenameAvailability()
}

/** Menu availability from the fresh folder scope and item count. */
fun folderRenameAvailability(
    sdkInt: Int,
    scope: AlbumManageScope?,
    itemCount: Int,
    maxItems: Int = MAX_FOLDER_RENAME_ITEMS
): FolderRenameAvailability {
    if (sdkInt < 30 || scope == null) return FolderRenameAvailability.Absent
    return when (albumManageScopeRefusal(scope)) {
        null -> when {
            itemCount <= 0 -> FolderRenameAvailability.Absent
            itemCount > maxItems -> FolderRenameAvailability.Unavailable(
                "Folders over ${NumberFormat.getIntegerInstance().format(maxItems)} items can't be renamed yet")
            else -> FolderRenameAvailability.Offer
        }
        AlbumManageRefusal.INCOMPLETE_SCOPE ->
            FolderRenameAvailability.Unavailable("Allow access to all photos to rename this folder")
        AlbumManageRefusal.HIDDEN_MEMBERS ->
            FolderRenameAvailability.Unavailable("Some items here are hidden, in Trash or still saving")
        else -> FolderRenameAvailability.Absent
    }
}

/** Plain copy for a refusal at Save; null means the name field shows nothing. */
fun folderRenameRefusalText(reason: AlbumManageRefusal): String = when (reason) {
    AlbumManageRefusal.DESTINATION_EXISTS -> "A folder with this name already exists"
    AlbumManageRefusal.INVALID_NAME -> "Names can't start with a dot or contain / \\ : * ? \" < > |"
    AlbumManageRefusal.TOO_MANY_ITEMS ->
        "Folders over ${NumberFormat.getIntegerInstance().format(MAX_FOLDER_RENAME_ITEMS)} items can't be renamed yet"
    AlbumManageRefusal.HIDDEN_MEMBERS -> "Some items here are hidden, in Trash or still saving"
    AlbumManageRefusal.INCOMPLETE_SCOPE -> "Allow access to all photos to rename this folder"
    AlbumManageRefusal.SOURCE_COLLISION -> "Two items here differ only in upper and lower case"
    AlbumManageRefusal.NO_MEMBERS -> "This folder has nothing in it"
    AlbumManageRefusal.STALE_MEMBERSHIP, AlbumManageRefusal.DUPLICATE_ITEM ->
        "The folder changed. Try again"
    AlbumManageRefusal.SYSTEM_FOLDER, AlbumManageRefusal.NOT_PHYSICAL -> "This folder can't be renamed"
}

/** The one snackbar line after Android's consent came back. */
fun folderRenameMessage(outcome: FolderRenameConsentOutcome): String = when (outcome) {
    FolderRenameConsentOutcome.Denied -> "Rename canceled · your folder is unchanged"
    FolderRenameConsentOutcome.LostPlan, is FolderRenameConsentOutcome.Stale ->
        "Folder changed · nothing was renamed. Try again"
    is FolderRenameConsentOutcome.Applied -> folderRenameResultText(outcome.result)
}

fun folderRenameResultText(result: FolderRenameResult): String {
    val number = NumberFormat.getIntegerInstance()
    if (result.complete) return "Renamed to ${result.newName}"
    val parts = mutableListOf(
        "Moved ${number.format(result.moved)} of ${number.format(result.outcomes.size)} to ${result.newName}")
    if (result.notMoved > 0) parts += "${number.format(result.notMoved)} not moved"
    if (result.unknown > 0) parts += "${number.format(result.unknown)} not confirmed"
    return parts.joinToString(" · ")
}

/** A Retry is offered only while something may still be in the old folder. */
fun folderRenameOffersRetry(outcome: FolderRenameConsentOutcome): Boolean =
    outcome is FolderRenameConsentOutcome.Applied && !outcome.result.complete

/**
 * Album-keyed preferences follow a completed rename: the custom order keeps
 * the folder's place and the hidden flag stays on. A partial rename leaves
 * both folders, so nothing is rekeyed until the folder is fully renamed.
 */
data class AlbumKeyedPreferences(val order: List<AlbumBucketKey>, val hidden: Set<AlbumBucketKey>)

fun rekeyAlbumPreferences(
    prefs: AlbumKeyedPreferences,
    from: AlbumBucketKey,
    to: AlbumBucketKey
): AlbumKeyedPreferences = AlbumKeyedPreferences(
    order = prefs.order.map { if (it == from) to else it }.distinct(),
    hidden = if (from in prefs.hidden) prefs.hidden - from + to else prefs.hidden
)
