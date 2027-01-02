package nl.atlas.gallery.featuresearch.scene

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featuresearch.searchAuthorizedSnapshot
import nl.atlas.gallery.featurevisual.nls.feedback.AndroidPrivateSceneFeedbackPersistence
import nl.atlas.gallery.featurevisual.nls.feedback.SceneFeedbackLedger
import nl.atlas.gallery.featurevisual.nls.tokenizer.GemmaTokenizerSetup
import nl.atlas.gallery.featurevisual.nls.tokenizer.TokenizerSetupState
import nl.atlas.gallery.featurevisual.search.VisualVectorSource

/**
 * FIND-1A (#2098): the app's one language file and one set of feedback notes, shared by the
 * Search tab and every person's page. The notes are kept in memory once read, so a second
 * ledger over the same file would still show, and write back, notes the user cleared or
 * turned off on the other screen. A download is the app's too: leaving the page that
 * started it does not stop it.
 */
class SceneSearchDevice internal constructor(
    internal val tokenizer: GemmaTokenizerSetup,
    internal val ledger: SceneFeedbackLedger,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    private var download: Deferred<TokenizerSetupState>? = null

    /** Starts the download, or joins the one that is running. Cancelling the caller leaves it running. */
    internal suspend fun setUpLanguageFile(): TokenizerSetupState = synchronized(this) {
        download?.takeIf { it.isActive } ?: scope.async { tokenizer.setUp() }.also { download = it }
    }.await()

    internal fun cancelLanguageFile() = synchronized(this) { download?.cancel() }

    companion object {
        private var shared: Pair<Context, SceneSearchDevice>? = null

        /** Building it checks the language file's bytes, once per app. */
        fun of(context: Context): SceneSearchDevice = synchronized(this) {
            val app = context.applicationContext
            shared?.takeIf { it.first === app }?.second ?: SceneSearchDevice(GemmaTokenizerSetup(app),
                SceneFeedbackLedger(AndroidPrivateSceneFeedbackPersistence(app))).also { shared = app to it }
        }
    }
}

/**
 * NLS-3C (#248): everything the Search tab needs for scene search, kept out of
 * MainActivity's AtlasApp (at the JVM 64 KB method limit). The host owns the
 * session, the explicit language-file download, "Not now" and the opt-in
 * feedback notes; MainActivity only submits, merges and shows [Panel].
 */
@Stable
class SceneSearchHost internal constructor(
    private val scope: CoroutineScope,
    val session: SceneSearchSession,
    private val device: SceneSearchDevice
) {
    internal constructor(scope: CoroutineScope, session: SceneSearchSession,
                         tokenizer: GemmaTokenizerSetup, ledger: SceneFeedbackLedger) :
        this(scope, session, SceneSearchDevice(tokenizer, ledger, scope))

    private val ledger get() = device.ledger
    /** "Not now", kept with the search it was said in: a turned phone asks for the scenes again, not for the file. */
    internal var declinedIn: MutableState<Boolean> by mutableStateOf(mutableStateOf(false))
    val declined: Boolean get() = declinedIn.value
    var feedback by mutableStateOf<SceneFeedbackUi>(SceneFeedbackUi.Closed)
        private set
    private var search: Job? = null
    private var download: Job? = null
    private var preparing: Job? = null
    private var last: Request? = null

    /** The words of the search that was asked for last, from the Search key until [clear]. */
    val requested: String? get() = last?.text

    private class Request(
        val text: String, val facets: LocalSearchFacets, val media: List<MediaRecord>,
        val people: List<PersonEntry>, val epoch: String, val nativePersonUris: Map<String, Set<String>>,
        val locale: Locale
    )

    /**
     * The Search key: rank [text] inside the chips' set (lexical words left out). KEEP-2 (#2266):
     * [again] is the same question to a newer library. It is asked in the background: the answer
     * on screen stays, found scenes with their notes, until the new one replaces it.
     */
    fun submit(text: String, facets: LocalSearchFacets, media: List<MediaRecord>,
               people: List<PersonEntry>, epoch: String,
               nativePersonUris: Map<String, Set<String>>?, locale: Locale, again: Boolean = false) {
        if (again && session.state.value.answers(text.trim()) && last?.facets == facets && last?.locale == locale) {
            // Photos or a chosen person that are still being read hold nothing to rank yet.
            if (media.isEmpty() || nativePersonUris == null || epoch.isBlank()) return
            val request = Request(text.trim(), facets, media, people, epoch, nativePersonUris, locale)
            last = request
            run(request, keepShown = true)
            return
        }
        feedback = SceneFeedbackUi.Closed
        if (text.isBlank() || nativePersonUris == null || epoch.isBlank()) { clear(); return }
        val request = Request(text.trim(), facets, media, people, epoch, nativePersonUris, locale)
        last = request
        run(request)
    }

    private fun run(request: Request, keepShown: Boolean = false) {
        search?.cancel()
        search = scope.launch {
            val job = coroutineContext
            val allowed = withContext(Dispatchers.Default) {
                searchAuthorizedSnapshot(request.media, request.people,
                    request.facets.copy(text = ""), request.epoch,
                    mediaVolumeOf = { it.volumeName },
                    cancellationCheckpoint = { job.ensureActive() },
                    nativePersonUris = request.nativePersonUris).results
            }
            session.search(request.text, request.locale, allowed, keepShown = keepShown)
        }
    }

    /** #2322: words are being typed. The text model loads now, and not when the Search key asks for it. */
    fun prepare() {
        if (preparing?.isActive != true) preparing = scope.launch { session.prepare() }
    }

    /** Text cleared, chips changed without a new Search key, route left. */
    fun clear() {
        search?.cancel()
        last = null
        feedback = SceneFeedbackUi.Closed
        session.clear()
    }

    fun retry() { last?.let { run(it) } }

    fun download() {
        declinedIn.value = false
        if (download?.isActive == true) return
        download = scope.launch {
            if (device.setUpLanguageFile() == TokenizerSetupState.Ready) retry()
        }
    }

    fun cancelDownload() {
        device.cancelLanguageFile()
        download?.cancel()
    }

    fun notNow() { declinedIn.value = true }

    // Feedback (#231): explicit, opt-in, on-device, fenced to the current grant.
    private fun permission(granted: Boolean, epoch: Long) =
        SceneFeedbackLedger.Permission(granted, epoch.coerceAtLeast(0L))

    fun openFeedback(granted: Boolean, epoch: Long) {
        scope.launch {
            val p = permission(granted, epoch)
            feedback = withContext(Dispatchers.IO) {
                if (ledger.isOptedIn(p)) SceneFeedbackUi.Choices(ledger.feedback(p).size)
                else SceneFeedbackUi.Consent
            }
        }
    }

    fun agree(granted: Boolean, epoch: Long) {
        scope.launch {
            val p = permission(granted, epoch)
            feedback = withContext(Dispatchers.IO) {
                if (ledger.optIn(p)) SceneFeedbackUi.Choices(ledger.feedback(p).size)
                else SceneFeedbackUi.Done("Photo access is off, so Atlas can\u2019t keep notes.")
            }
        }
    }

    fun startMarking() { feedback = SceneFeedbackUi.Marking(emptySet()) }

    fun toggleMark(uri: String) {
        val marking = feedback as? SceneFeedbackUi.Marking ?: return
        feedback = marking.copy(marked = if (uri in marking.marked) marking.marked - uri else marking.marked + uri)
    }

    fun finishMarking(results: SceneSearchState.Results?, granted: Boolean, epoch: Long) {
        val marked = (feedback as? SceneFeedbackUi.Marking)?.marked.orEmpty()
        val query = results?.query
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                if (query == null) 0 else results.tiles.count { tile ->
                    tile.record.uri in marked && ledger.markIncorrectHit(query, tile.record.id, permission(granted, epoch))
                }
            }
            feedback = SceneFeedbackUi.Done(if (saved == 0) "Nothing marked" else
                "Noted $saved ${if (saved == 1) "photo" else "photos"} that didn\u2019t fit")
        }
    }

    fun missing(query: String?, granted: Boolean, epoch: Long) {
        scope.launch {
            val saved = query != null && withContext(Dispatchers.IO) {
                ledger.markMissingMoment(query, permission(granted, epoch))
            }
            feedback = SceneFeedbackUi.Done(if (saved) "Noted that a photo is missing" else "Already noted")
        }
    }

    fun clearNotes(granted: Boolean, epoch: Long) {
        scope.launch {
            withContext(Dispatchers.IO) { ledger.clearFeedback(permission(granted, epoch)) }
            feedback = SceneFeedbackUi.Done("Notes cleared")
        }
    }

    fun turnOffNotes() {
        scope.launch {
            withContext(Dispatchers.IO) { ledger.optOut() }
            feedback = SceneFeedbackUi.Done("Atlas no longer keeps search notes")
        }
    }

    fun closeFeedback() { feedback = SceneFeedbackUi.Closed }

    val languageFileState get() = device.tokenizer.state
}

/** A test of the whole app puts a made-up index and text model around the app's port; app code never sets it. */
@VisibleForTesting
@Volatile
internal var sceneSearchPortForTest: ((SceneSearchPort) -> SceneSearchPort)? = null

@Composable
fun rememberSceneSearchHost(
    context: Context,
    faces: FaceSearchPort,
    /** Where "Not now" is kept: with the page's own search, which outlives a rotation. */
    declinedIn: MutableState<Boolean>,
    visualSource: (faceEpoch: String) -> VisualVectorSource?
): SceneSearchHost {
    val scope = rememberCoroutineScope()
    val app = context.applicationContext
    val host = remember(faces) {
        val device = SceneSearchDevice.of(app)
        val port = AppSceneSearchPort(app, faces, device.tokenizer, visualSource)
        SceneSearchHost(scope, SceneSearchSession(sceneSearchPortForTest?.invoke(port) ?: port), device)
    }
    if (host.declinedIn !== declinedIn) host.declinedIn = declinedIn
    DisposableEffect(host) { onDispose { host.clear() } }
    return host
}

/**
 * The scene line or card plus the feedback panel, under the Search chips.
 * [granted]/[epoch] fence feedback notes to the current photo grant.
 */
@Composable
fun SceneSearchHost.Panel(
    granted: Boolean,
    epoch: Long,
    indexProgress: Pair<Int, Int>?,
    onOpenLibraryStatus: () -> Unit,
    modifier: Modifier = Modifier,
    ranked: Boolean = true,
    /** FIND-1 (#180): what the line says instead of the number of scenes, for a page that shows no photos (Stories). */
    found: ((Int) -> String)? = null,
    /** Photos the words found themselves stand under the panel. */
    matches: Boolean = false
) {
    val state by session.state.collectAsState()
    val file by languageFileState.collectAsState()
    // Another photo access drops results at once (same rule as Find similar).
    LaunchedEffect(granted, epoch) { withContext(Dispatchers.IO) { session.revalidate() } }
    val host = this
    // The language file can arrive through another page, or one the user left meanwhile.
    val waitsForFile = (state as? SceneSearchState.Unavailable)?.problem == SceneSearchProblem.NEEDS_LANGUAGE_FILE
    LaunchedEffect(host, waitsForFile, file == TokenizerSetupState.Ready) {
        if (waitsForFile && file == TokenizerSetupState.Ready) host.retry()
    }
    // Back while photos are marked ends the marking as Done does, and nothing else: the search stays.
    // It is there for that time only, so it comes before the Back of the page.
    (feedback as? SceneFeedbackUi.Marking)?.let { marking ->
        BackHandler {
            if (marking.marked.isEmpty()) host.closeFeedback()
            else host.finishMarking(state as? SceneSearchState.Results, granted, epoch)
        }
    }
    Column(modifier) {
        if (feedback !is SceneFeedbackUi.Marking) SceneSearchPanel(state,
            SceneLanguageFile(file, GemmaTokenizerSetup.MODEL_SIZE_BYTES),
            SceneSearchActions(
                onDownload = host::download,
                onCancelDownload = host::cancelDownload,
                onNotNow = host::notNow,
                onOpenLibraryStatus = onOpenLibraryStatus,
                onRetry = host::retry,
                onFeedback = { host.openFeedback(granted, epoch) }
            ),
            indexProgress = indexProgress, setupDeclined = declined, ranked = ranked, found = found,
            matches = matches)
        SceneFeedbackPanel(feedback, SceneFeedbackActions(
            onAgree = { host.agree(granted, epoch) },
            onClose = host::closeFeedback,
            onMarkWrong = host::startMarking,
            onMissing = { host.missing(state.queryOrNull, granted, epoch) },
            onClearNotes = { host.clearNotes(granted, epoch) },
            onTurnOff = host::turnOffNotes,
            onMarkingDone = { host.finishMarking(state as? SceneSearchState.Results, granted, epoch) }
        ))
    }
}

/** #2322: from this many letters, and after a pause this long, the words are likely to become a search. */
private const val PREPARE_LETTERS = 3
private const val PREPARE_PAUSE_MS = 250L

/**
 * Runs the scene query after each Search key ([submits]), again when the chips
 * or the library change under the same words, and clears it when the words change
 * or Search closes. Declared before the submit effect so a Search key that also
 * turns a name into a chip clears first, then searches with the new words.
 */
@Composable
fun SceneSearchEffects(
    host: SceneSearchHost,
    submits: Int,
    active: Boolean,
    facets: LocalSearchFacets,
    media: List<MediaRecord>,
    people: List<PersonEntry>,
    epoch: String,
    nativePersonUris: Map<String, Set<String>>?,
    /** KEEP-2 (#2266): People still reads this library, so its scenes are asked in a moment; found ones stay. */
    waiting: Boolean = false
) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0] ?: Locale.ROOT
    val text = facets.text.trim()
    val asked = remember(host) { intArrayOf(0) }
    LaunchedEffect(host, text, active) {
        // Also a search that was asked for and shows nothing yet.
        val shown = host.session.state.value.queryOrNull ?: host.requested
        if (!active || (shown != null && shown != text)) host.clear()
    }
    // Not for words that were there already when the page opened: nobody is typing those.
    val opened = remember(host, active) { text }
    LaunchedEffect(host, text, active) {
        if (!active || text == opened || text.length < PREPARE_LETTERS) return@LaunchedEffect
        delay(PREPARE_PAUSE_MS)
        host.prepare()
    }
    LaunchedEffect(host, submits, active, waiting, facets.copy(text = ""), epoch,
        nativePersonUris?.let { nl.atlas.gallery.CatalogSourceKey(it) }, nl.atlas.gallery.CatalogSourceKey(media)) {
        if (submits == 0 || !active || waiting || text.isEmpty()) return@LaunchedEffect
        val again = submits == asked[0]
        asked[0] = submits
        host.submit(text, facets, media, people, epoch, nativePersonUris, locale, again)
    }
}
