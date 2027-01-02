package nl.atlas.gallery

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.atlas.gallery.featurecuration.CurationAsset
import nl.atlas.gallery.featurecuration.CurationByteDigest
import nl.atlas.gallery.featurecuration.CurationExactGroup
import nl.atlas.gallery.featurecuration.PhotoDnaBulkPlan
import nl.atlas.gallery.featurecuration.PhotoDnaBulkPlan.StopCause
import nl.atlas.gallery.featurecuration.PhotoDnaClearChoice
import nl.atlas.gallery.featurecuration.PhotoDnaClearEnd
import nl.atlas.gallery.featurecuration.PhotoDnaClearStep
import nl.atlas.gallery.featureorganization.sameStorageVolume
import nl.atlas.gallery.featurepersistence.CurationKeepStore
import nl.atlas.gallery.featuretrash.TrashRepository
import nl.atlas.gallery.featuretrash.TrashRowState

/**
 * DNA-B1 (#1198): "Clear all duplicates". What was reviewed is frozen at the tap on Move to Trash.
 * Before every question to Android each file that is still there is read again in full, the kept ones
 * too, and compared with what was reviewed; afterwards Trash itself is read back. Anything that does
 * not match ends it. Nothing here deletes, restores or tries again, and Android asks for each round.
 */
internal const val PHOTO_DNA_CLEAR_LOG = "ATLAS_DNA_CLEAR"

/** What the app shows of the library, and under which access. */
internal data class PhotoDnaClearScope(
    val tokens: PhotoDnaTokens, val grant: GalleryMediaGrant, val source: List<MediaRecord>)

/** What was reviewed. Nothing joins it later. */
internal class PhotoDnaClearManifest(
    val plan: PhotoDnaBulkPlan, val records: Map<String, MediaRecord>, val scope: PhotoDnaClearScope)

internal class PhotoDnaClearRow(val record: MediaRecord, val trashed: Boolean)

/** What a clear needs from the phone. Every call belongs off the main thread. */
internal interface PhotoDnaClearStore {
    /** The reviewed files as MediaStore has them at this moment, those in Trash too; a file that is gone has no row. */
    fun rows(reviewed: List<MediaRecord>): List<PhotoDnaClearRow>
    fun hash(record: MediaRecord, checkCancelled: () -> Unit): CurationByteDigest?
    /** The copy somebody chose to keep, by digest, as it is stored now. */
    fun storedKeepers(groups: List<CurationExactGroup>): Map<String, String>
    fun unchanged(reviewed: List<MediaRecord>): Boolean
    fun places(uris: List<String>): Map<String, TrashRowState>
}

internal sealed interface PhotoDnaClearCheck {
    data class Ready(val uris: List<String>) : PhotoDnaClearCheck
    data object Done : PhotoDnaClearCheck
    /** [detail] is for the log: what was compared, in full. */
    data class Stop(val cause: StopCause, val uri: String?, val detail: String) : PhotoDnaClearCheck
}

/**
 * Null while the library is the reviewed one. After a round the app publishes its library again, so
 * then the files themselves are compared: only those that Atlas saw in Trash may be missing.
 */
internal fun photoDnaClearScopeProblem(
    reviewed: PhotoDnaClearScope, now: PhotoDnaClearScope?, moved: Set<String>
): String? {
    if (now == null) return "No current library"
    if (now.grant != reviewed.grant) return "Photo access at the tap ${reviewed.grant}, now ${now.grant}"
    if (moved.isEmpty()) return if (now.tokens == reviewed.tokens) null else
        "Library at the tap ${reviewed.tokens}, now ${now.tokens}"
    if (now.source === reviewed.source) return null
    val before = reviewed.source.mapTo(HashSet(reviewed.source.size * 2)) { it.uri }
    val after = HashSet<String>(now.source.size * 2)
    for (record in now.source) {
        if (record.uri !in before) return "Joined the library: ${record.uri}"
        after += record.uri
    }
    return before.firstOrNull { it !in after && it !in moved }?.let { "Left the library: $it" }
}

/** For the log: everything that is compared, without the file's name. */
private fun CurationAsset.state() = "revision=$revision bytes=$bytes sha256=$sha256 at $sha256AtRevision " +
    "favorite=$favorite kept=$userKept people=$peopleProtected folder=$protectedFolder"

/** The whole check before one question to Android. */
internal suspend fun checkPhotoDnaClear(
    manifest: PhotoDnaClearManifest,
    moved: Set<String>,
    store: PhotoDnaClearStore,
    current: suspend () -> PhotoDnaClearScope?,
    onFile: (checked: Int, of: Int) -> Unit = { _, _ -> }
): PhotoDnaClearCheck {
    val worker = currentCoroutineContext()
    val plan = manifest.plan
    suspend fun scopeStop() = photoDnaClearScopeProblem(manifest.scope, current(), moved)
        ?.let { PhotoDnaClearCheck.Stop(StopCause.SCOPE_CHANGED, null, it) }
    scopeStop()?.let { return it }

    val keeperOf = plan.groups.associate { it.digest to it.keeperUri }
    val members = plan.groups.flatMap { it.members }
    val reviewed = members.associateBy { it.uri }
    val records = members.map { manifest.records[it.uri] ?: return PhotoDnaClearCheck.Stop(
        StopCause.MEMBER_MISSING, it.uri, "No library row was kept for it at the tap") }
    val storedKeepers = store.storedKeepers(plan.groups.map {
        CurationExactGroup(it.digest, it.members, it.keeperUri, "", 0L) })

    /** Compares the rows with the review; [digests] null compares everything but the bytes. */
    fun compare(rows: List<PhotoDnaClearRow>, digests: Map<String, Pair<String, String>>?): PhotoDnaClearCheck {
        rows.firstOrNull { !it.trashed && it.record.uri in moved }?.let {
            return PhotoDnaClearCheck.Stop(StopCause.SCOPE_CHANGED, it.record.uri, "Was in Trash and is not anymore")
        }
        val live = rows.filterNot { it.trashed }.map { row ->
            val was = reviewed.getValue(row.record.uri)
            val digest = was.sha256.orEmpty()
            val now = photoDnaAsset(row.record, null)
            now.copy(sha256 = if (digests == null) digest else digests[now.uri]?.first,
                sha256AtRevision = if (digests == null) now.revision else digests[now.uri]?.second,
                // What protected it at the tap still does. A Keep stored since then adds to that.
                userKept = was.userKept || now.uri == storedKeepers[digest] && now.uri != keeperOf[digest],
                peopleProtected = was.peopleProtected, protectedFolder = was.protectedFolder)
        }
        return when (val round = plan.nextRound(moved, plan.scopeEpoch, live)) {
            PhotoDnaBulkPlan.Round.Done -> PhotoDnaClearCheck.Done
            is PhotoDnaBulkPlan.Round.Ready -> PhotoDnaClearCheck.Ready(round.uris)
            is PhotoDnaBulkPlan.Round.Stop -> PhotoDnaClearCheck.Stop(round.cause, round.uri,
                "reviewed ${reviewed[round.uri]?.state()}, now ${live.filter { it.uri == round.uri }.map { it.state() }}, " +
                    "in Trash ${rows.any { it.trashed && it.record.uri == round.uri }}")
        }
    }

    // What MediaStore already says is cheap, so a changed file ends this before gigabytes are read.
    val first = store.rows(records)
    compare(first, null).let { if (it !is PhotoDnaClearCheck.Ready) return it }
    val staying = first.filterNot { it.trashed }.associateBy { it.record.uri }
    val toRead = members.filter { it.uri !in moved }
    val digests = HashMap<String, Pair<String, String>>(toRead.size * 2)
    onFile(0, toRead.size)
    toRead.forEachIndexed { index, member ->
        worker.ensureActive()
        val record = staying.getValue(member.uri).record
        val digest = store.hash(record) { worker.ensureActive() }
        if (digest == null) return scopeStop() ?: PhotoDnaClearCheck.Stop(StopCause.UNREADABLE, member.uri,
            "The full read of ${record.sizeBytes} bytes gave no digest")
        digests[member.uri] = digest.sha256 to photoDnaRevision(record)
        onFile(index + 1, toRead.size)
    }
    // Reading took a while: what Android is asked for is what MediaStore has after it.
    val ready = when (val now = compare(store.rows(records), digests)) {
        is PhotoDnaClearCheck.Ready -> now
        else -> return now
    }
    val asked = ready.uris.toHashSet()
    val touched = plan.groups.filter { group -> group.eligibleUris.any { it in asked } }
    for ((uris, cause) in listOf(touched.map { it.keeperUri } to StopCause.KEEPER_CHANGED,
        ready.uris to StopCause.REVISION_CHANGED)) {
        for (part in uris.map { manifest.records.getValue(it) }.chunked(200)) {
            worker.ensureActive()
            if (!store.unchanged(part)) return PhotoDnaClearCheck.Stop(cause,
                part.firstOrNull { !store.unchanged(listOf(it)) }?.uri, "The last look before the question differed")
        }
    }
    return scopeStop() ?: ready
}

/** What Android's window, or the person, said to one round. */
internal sealed interface PhotoDnaClearAnswer {
    /** [refusal]: Android did not ask anybody, and this is what it returned. */
    data class Android(val yes: Boolean, val refusal: String?) : PhotoDnaClearAnswer
    data object Stopped : PhotoDnaClearAnswer
}

/** Where every file of the review is, as Trash itself says. */
internal class PhotoDnaClearOutcome(
    val moved: Set<String>, val uncertain: Set<String>, val end: PhotoDnaClearEnd,
    /** Atlas saw every chosen file outside Trash after it ended. */
    val allInPictures: Boolean = false)

/**
 * Round after round, until everything is in Trash or something does not match. [ask] is called at
 * most once per check, and never again after a No, a partial move or a file whose place is unknown.
 */
internal suspend fun runPhotoDnaClear(
    manifest: PhotoDnaClearManifest,
    store: PhotoDnaClearStore,
    check: suspend (moved: Set<String>) -> PhotoDnaClearCheck,
    ask: suspend (uris: List<String>) -> PhotoDnaClearAnswer,
    onRound: (number: Int, moved: Set<String>) -> Unit,
    log: (String, Throwable?) -> Unit
): PhotoDnaClearOutcome {
    val all = manifest.plan.groups.flatMap { it.eligibleUris }
    val moved = LinkedHashSet<String>()
    var asked = emptyList<String>()
    suspend fun places(uris: List<String>): Map<String, TrashRowState> = try {
        withContext(Dispatchers.IO) { store.places(uris) }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        log("reading back ${uris.size} files failed", failure)
        emptyMap()
    }
    suspend fun ended(end: PhotoDnaClearEnd, uncertain: Set<String> = emptySet()): PhotoDnaClearOutcome {
        log("ended $end moved=${moved.size} uncertain=${uncertain.size} of=${all.size}", null)
        val there = moved.isEmpty() && uncertain.isEmpty() &&
            places(all).let { now -> all.all { now[it] == TrashRowState.ACTIVE } }
        return PhotoDnaClearOutcome(moved, uncertain, end, there)
    }
    var number = 0
    try {
        while (true) {
            number++
            onRound(number, moved.toSet())
            val round = when (val checked = check(moved.toSet())) {
                PhotoDnaClearCheck.Done -> return ended(PhotoDnaClearEnd.Complete)
                is PhotoDnaClearCheck.Stop -> {
                    log("round $number stopped ${checked.cause} ${checked.uri}: ${checked.detail}", null)
                    return ended(PhotoDnaClearEnd.Check(checked.cause, checked.uri))
                }
                is PhotoDnaClearCheck.Ready -> checked.uris
            }
            asked = round
            val answer = ask(round)
            // Whatever the answer was: Trash says what happened.
            val now = places(round)
            asked = emptyList()
            val trashed = round.filter { now[it] == TrashRowState.TRASHED }
            val stayed = round.count { now[it] == TrashRowState.ACTIVE }
            val uncertain = round.filterTo(LinkedHashSet()) {
                now[it] != TrashRowState.TRASHED && now[it] != TrashRowState.ACTIVE }
            moved += trashed
            log("round $number answer=$answer asked=${round.size} trashed=${trashed.size} stayed=$stayed " +
                "uncertain=${uncertain.associateWith { now[it] }}", null)
            val no = answer as? PhotoDnaClearAnswer.Android
            when {
                moved.size == all.size -> return ended(PhotoDnaClearEnd.Complete)
                answer == PhotoDnaClearAnswer.Stopped -> return ended(PhotoDnaClearEnd.Stopped(asking = true), uncertain)
                uncertain.isNotEmpty() -> return ended(PhotoDnaClearEnd.Uncertain, uncertain)
                no?.yes == false && trashed.isEmpty() -> return ended(PhotoDnaClearEnd.No(number, no.refusal))
                stayed > 0 -> return ended(PhotoDnaClearEnd.LeftInPictures)
                no?.yes == false -> return ended(PhotoDnaClearEnd.Mismatch)
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Throwable) {
        log("round $number failed", failure)
        // A question may be out: those files are then not known to be anywhere.
        val now = places(asked)
        moved += asked.filter { now[it] == TrashRowState.TRASHED }
        return ended(PhotoDnaClearEnd.Failed(failure.toString()), asked.filterTo(LinkedHashSet()) {
            now[it] != TrashRowState.TRASHED && now[it] != TrashRowState.ACTIVE })
    }
}

/** MediaStore, the files and the stored Keep choices of this phone. */
@RequiresApi(Build.VERSION_CODES.R)
internal class MediaStorePhotoDnaClearStore(
    private val context: Context,
    private val grant: GalleryMediaGrant,
    private val keepStore: () -> CurationKeepStore
) : PhotoDnaClearStore {
    private val resolver: ContentResolver get() = context.contentResolver

    override fun rows(reviewed: List<MediaRecord>): List<PhotoDnaClearRow> = buildList {
        for (part in reviewed.chunked(500)) {
            val wanted = part.associateBy { it.id }
            val args = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                    wanted.keys.joinToString(",", "${MediaStore.MediaColumns._ID} IN (", ")"))
            }
            val cursor = checkNotNull(resolver.query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), COLUMNS, args, null)) {
                "MediaStore returned no cursor for ${part.size} reviewed files"
            }
            cursor.use { c ->
                val at = COLUMNS.associateWith(c::getColumnIndexOrThrow)
                fun long(column: String) = c.getLong(at.getValue(column))
                fun text(column: String) = c.getString(at.getValue(column))
                while (c.moveToNext()) {
                    val was = wanted[long(MediaStore.MediaColumns._ID)] ?: continue
                    val isVideo = long(MediaStore.Files.FileColumns.MEDIA_TYPE) ==
                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toLong()
                    val volume = text(MediaStore.MediaColumns.VOLUME_NAME) ?: MediaStore.VOLUME_EXTERNAL
                    // Another item under that number: the reviewed file has no row.
                    if (isVideo != was.isVideo || !sameStorageVolume(volume, was.volumeName)) continue
                    add(PhotoDnaClearRow(was.copy(
                        name = text(MediaStore.MediaColumns.DISPLAY_NAME).orEmpty(),
                        relativePath = text(MediaStore.MediaColumns.RELATIVE_PATH).orEmpty(),
                        sizeBytes = long(MediaStore.MediaColumns.SIZE),
                        modifiedAtSeconds = long(MediaStore.MediaColumns.DATE_MODIFIED),
                        generationModified = long(MediaStore.MediaColumns.GENERATION_MODIFIED),
                        isFavorite = long(MediaStore.MediaColumns.IS_FAVORITE) != 0L, favoriteKnown = true),
                        trashed = long(MediaStore.MediaColumns.IS_TRASHED) != 0L))
                }
            }
        }
    }

    override fun hash(record: MediaRecord, checkCancelled: () -> Unit) = hashAuthorizedMedia(resolver, record,
        stillAuthorized = { readGalleryMediaGrant(context) == grant }, checkCancelled = checkCancelled)

    override fun storedKeepers(groups: List<CurationExactGroup>) =
        photoDnaStoredKeepers(groups) { keepStore().resolveCurrentlyValid(it) }

    override fun unchanged(reviewed: List<MediaRecord>) = DeclutterTrashPreflight.unchanged(resolver, reviewed)

    override fun places(uris: List<String>) = TrashRepository(context).states(uris)

    private companion object {
        val COLUMNS = arrayOf(MediaStore.MediaColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.VOLUME_NAME, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.GENERATION_MODIFIED,
            MediaStore.MediaColumns.IS_FAVORITE, MediaStore.MediaColumns.IS_TRASHED)
    }
}

/**
 * The pages behind "Clear all duplicates", and the one clear that can run. Main thread only. It goes
 * away with the page and with the activity: a later answer of Android then changes nothing here.
 */
@Stable
internal class PhotoDnaClear {
    /** Null while Exact copies itself is shown. */
    var step: PhotoDnaClearStep? by mutableStateOf(null)
        private set
    val open: Boolean get() = step != null
    /** Files are being checked, or Android is asking. */
    val working: Boolean get() = step is PhotoDnaClearStep.Checking

    /** Of the files that this check reads again. Counted off the main thread, so not a part of [step]. */
    var checkedFiles: Int by mutableIntStateOf(0)
        private set

    /** What the review shows; the newest library while nothing is confirmed. */
    var held: PhotoDnaResult? by mutableStateOf(null, referentialEqualityPolicy())
        private set
    val choice = PhotoDnaClearChoice()
    /** Where Exact copies stood: item and offset. */
    var returnTo: Pair<Int, Int>? = null

    internal var manifest: PhotoDnaClearManifest? by mutableStateOf(null, referentialEqualityPolicy())
        private set
    internal var current: () -> PhotoDnaClearScope? = { null }
    internal var silent: () -> Boolean = { false }
    /** Files are in Trash: the app reads its library again. */
    internal var changed: () -> Unit = {}

    private class Question(val manifest: PhotoDnaClearManifest) {
        val answer = CompletableDeferred<PhotoDnaClearAnswer>()
    }

    /** Android's window is out. It stays so after its clear ended, until Android answers: never two at once. */
    private var question: Question? by mutableStateOf(null, referentialEqualityPolicy())
    val busy: Boolean get() = working || question != null

    fun review(result: PhotoDnaResult, place: Pair<Int, Int>) {
        if (open || question != null) return
        returnTo = place
        held = result
        choice.start(result.plan, result.choices.keepers)
        step = PhotoDnaClearStep.Review
    }

    /** The library changed while nothing is confirmed yet: the review shows the new one. */
    fun follow(result: PhotoDnaResult) {
        if (step != PhotoDnaClearStep.Review || result === held) return
        held = result
        choice.follow(result.plan)
    }

    /** The one tap after which nothing can be chosen anymore. */
    fun move() {
        val result = held ?: return
        if (step != PhotoDnaClearStep.Review || question != null) return
        val scope = current()?.takeIf { it.tokens == result.tokens } ?: return
        val plan = PhotoDnaBulkPlan.freeze(result.plan, choice.keepers.toMap(), choice.leftOut)
        if (plan.totalCount == 0) return
        val frozen = PhotoDnaClearManifest(plan, result.records, scope)
        step = checking(frozen, emptySet())
        manifest = frozen
    }

    private fun checking(frozen: PhotoDnaClearManifest, moved: Set<String>) = PhotoDnaClearStep.Checking(
        total = frozen.plan.totalCount, moved = moved.size,
        photos = photos(frozen.plan, moved.ifEmpty { frozen.plan.groups.flatMapTo(HashSet()) { it.eligibleUris } }),
        next = minOf(200, frozen.plan.totalCount - moved.size),
        of = frozen.plan.groups.sumOf { it.members.size } - moved.size, asks = !silent())

    /** The kept copy of up to three groups: the same photo as what left, and it is still in Pictures. */
    private fun photos(plan: PhotoDnaBulkPlan, uris: Set<String>, not: List<CurationAsset> = emptyList()) =
        plan.groups.asSequence().filter { group -> group.eligibleUris.any { it in uris } }
            .map { group -> group.members.first { it.uri == group.keeperUri } }.filter { it !in not }.take(3).toList()

    /** Cancel before anything moved is the review again; later it says what moved. */
    fun stop() {
        val now = step as? PhotoDnaClearStep.Checking ?: return
        val frozen = manifest ?: return
        question?.takeIf { it.manifest === frozen }?.let { it.answer.complete(PhotoDnaClearAnswer.Stopped); return }
        manifest = null
        if (now.moved > 0) changed()
        step = if (now.moved == 0) PhotoDnaClearStep.Review
            else outcome(frozen, PhotoDnaClearOutcome(movedSoFar, emptySet(), PhotoDnaClearEnd.Stopped(asking = false)))
    }

    private var movedSoFar = emptySet<String>()

    private fun outcome(frozen: PhotoDnaClearManifest, done: PhotoDnaClearOutcome): PhotoDnaClearStep.Outcome {
        val plan = frozen.plan
        val left = plan.groups.flatMapTo(LinkedHashSet()) { it.eligibleUris } - done.moved - done.uncertain
        val check = done.end as? PhotoDnaClearEnd.Check
        val movedPhotos = photos(plan, done.moved)
        return PhotoDnaClearStep.Outcome(plan.totalCount, done.moved.size, done.uncertain.size, done.end,
            file = check?.uri?.let { uri -> plan.groups.firstNotNullOfOrNull { g -> g.members.find { it.uri == uri } } },
            allInPictures = done.allInPictures, photos = if (done.moved.isEmpty()) photos(plan, left + done.uncertain) else movedPhotos,
            uncertainPhotos = photos(plan, done.uncertain, movedPhotos), leftPhotos = photos(plan, left, movedPhotos))
    }

    /** Cancel on the review, Done on the outcome, and Back on both. */
    fun close() {
        if (working) return stop()
        step = null
        held = null
        choice.clear()
    }

    /** The page was left for another place in the app, or the library is not readable anymore. */
    fun left() {
        // An open question answers for itself; what earlier rounds moved is said here.
        if (manifest != null && movedSoFar.isNotEmpty()) changed()
        manifest = null
        returnTo = null
        step = null
        held = null
        choice.clear()
    }

    /** Runs until [manifest] is cleared, which cancels it, or until it ended. */
    internal suspend fun run(
        frozen: PhotoDnaClearManifest, store: PhotoDnaClearStore,
        /** Runs the check with Atlas in front from before it until after it. */
        inFront: suspend (suspend () -> Boolean) -> Boolean,
        launch: (List<String>) -> Unit,
        /** An error, not a file that changed: kept where it can be read later. */
        onError: suspend (Throwable) -> Unit = {}
    ) {
        movedSoFar = emptySet()
        var error: Throwable? = null
        val done = runPhotoDnaClear(frozen, store,
            check = { moved ->
                var checked: PhotoDnaClearCheck = PhotoDnaClearCheck.Done
                inFront {
                    checked = withContext(Dispatchers.IO) {
                        checkPhotoDnaClear(frozen, moved, store,
                            current = { withContext(Dispatchers.Main) { awaitScope() } },
                            onFile = { at, _ -> checkedFiles = at })
                    }
                    checked is PhotoDnaClearCheck.Ready
                }
                checked
            },
            ask = { uris ->
                // Stopped or left in the meantime: this clear has no more to ask.
                currentCoroutineContext().ensureActive()
                if (manifest !== frozen) throw CancellationException("The clear ended")
                check(question == null) { "Android is still asking about an earlier round" }
                val now = Question(frozen)
                question = now
                try { launch(uris) } catch (failure: Exception) { question = null; throw failure }
                now.answer.await()
            },
            onRound = { _, moved ->
                movedSoFar = moved
                checkedFiles = 0
                if (manifest === frozen) step = checking(frozen, moved)
            },
            log = { line, failure ->
                if (failure == null) Log.i(PHOTO_DNA_CLEAR_LOG, line) else {
                    Log.w(PHOTO_DNA_CLEAR_LOG, line, failure)
                    error = failure
                }
            })
        if (done.moved.isNotEmpty() || done.uncertain.isNotEmpty()) changed()
        error?.let { onError(it) }
        if (manifest !== frozen) return
        step = outcome(frozen, done)
        manifest = null
    }

    /** The app publishes its library again after a round, and for a moment there is no current one. */
    private suspend fun awaitScope(): PhotoDnaClearScope? = withTimeoutOrNull(SCOPE_WAIT_MILLIS) {
        var now = current()
        while (now == null) { delay(50); now = current() }
        now
    }

    /** Android's answer, to the one question that is out. An answer without a question changes nothing. */
    internal fun answered(answer: PhotoDnaClearAnswer.Android) {
        val asked = question
        question = null
        if (asked == null || asked.manifest !== manifest)
            Log.i(PHOTO_DNA_CLEAR_LOG, "an answer for a clear that ended: $answer")
        asked?.answer?.complete(answer)
    }

    private companion object { const val SCOPE_WAIT_MILLIS = 30_000L }
}

/**
 * Android's side of "Clear all duplicates": its question for each round, and its answer. It stands
 * where the app's other Trash questions stand, so an answer arrives whatever page is shown.
 */
@Composable
internal fun PhotoDnaClearHost(
    clear: PhotoDnaClear,
    media: MediaManagement,
    /** The library on screen, or null while it is not a current one. */
    current: () -> PhotoDnaClearScope?,
    /** Files are in Trash: the app reads its library again. */
    onChanged: () -> Unit,
    /** Tests only. */
    stores: ((GalleryMediaGrant) -> PhotoDnaClearStore)? = null
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    SideEffect {
        clear.current = current
        clear.silent = media::silent
        clear.changed = onChanged
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        val yes = it.resultCode == Activity.RESULT_OK
        if (yes) media.answeredYes()
        if (yes && !clear.working) onChanged()
        clear.answered(PhotoDnaClearAnswer.Android(yes, media.refusal(it.resultCode)))
    }
    val manifest = clear.manifest
    LaunchedEffect(manifest) {
        if (manifest == null) return@LaunchedEffect
        val store = stores?.invoke(manifest.scope.grant)
            ?: MediaStorePhotoDnaClearStore(context.applicationContext, manifest.scope.grant) { photoDnaKeepStore(context) }
        clear.run(manifest, store, inFront = { DeclutterTrashPreflight.inFront(lifecycle, it) },
            launch = { uris ->
                val trash = MediaStore.createTrashRequest(context.contentResolver, uris.map(Uri::parse), true)
                launcher.launch(IntentSenderRequest.Builder(trash.intentSender).build())
            }, onError = { failure ->
                withContext(Dispatchers.IO) { LastCrashRecorder.recordHandled(context, failure) }
            })
    }
}
