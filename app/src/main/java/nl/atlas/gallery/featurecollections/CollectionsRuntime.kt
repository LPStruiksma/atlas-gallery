package nl.atlas.gallery.featurecollections

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import nl.atlas.gallery.MediaRecord
import kotlin.coroutines.coroutineContext

/**
 * One catalogue the runtime may resolve against. [source] is the exact
 * published object; a snapshot is only ever shown for that same object, so a
 * stale result never appears for a newer catalogue or a narrower grant.
 */
class CollectionsCatalogue(
    val source: Any,
    val epoch: Long,
    val records: List<MediaRecord>,
    val scope: MediaCatalogueScope
)

/** What albums show for one catalogue. Immutable. */
class CollectionsSnapshot(
    val source: Any,
    val epoch: Long,
    val collections: List<AtlasCollection>,
    val views: Map<Long, CollectionView>,
    val counts: LedgerCounts,
    val resolveMillis: Long,
    val catalogueSize: Int,
    /** ORG-LIVE (#1788): rule and removed photos of each living album, by collection id. */
    val living: Map<Long, LivingSnapshot> = emptyMap()
) {
    /** The snapshot for exactly [current], or null while a newer one is being computed. */
    fun takeIfFor(current: Any?): CollectionsSnapshot? = takeIf { current != null && source === current }
}

/**
 * What the ledger holds for one living album. Its pins are the album's
 * [CollectionView] in [CollectionsSnapshot.views]; [excluded] resolves the
 * removed photos the same way, so a removal follows its photo like a pin.
 */
class LivingSnapshot(val rule: LivingRuleRecord?, val excluded: CollectionView)

/** Aggregate counts only: no names, paths, rows or uids. */
data class CollectionsDiagnostics(
    val collections: Int = 0,
    val refs: Int = 0,
    val memberships: Int = 0,
    val unresolved: Map<String, Int> = emptyMap(),
    val withoutFingerprint: Int = 0,
    val fingerprintsTaken: Int = 0,
    val fingerprintFailures: Int = 0,
    val replacedFound: Int = 0,
    val lastResolveMillis: Long? = null,
    val lastCatalogueSize: Int? = null,
    val resolves: Int = 0
)

/** Platform edges, so the runtime itself runs on the JVM in tests. */
interface CollectionsEnvironment {
    /** True when a ledger file exists. No album ever made: nothing to do, nothing opened. */
    fun ledgerExists(): Boolean
    fun openLedger(): CollectionLedger
    /** Byte view this process reads in right now. */
    fun currentView(): MediaByteView
    /** Bounded sample read; null when unreadable now (reason logged by the implementation). */
    fun fingerprint(record: MediaRecord, view: MediaByteView, checkActive: () -> Unit): MediaFingerprint?
    /** The same sample for a photo no catalogue record describes yet; null when unreadable (reason logged). */
    fun fingerprint(uri: String, view: MediaByteView): MediaFingerprint?
    /** Background byte reads are allowed: app in the foreground, or charging. */
    fun mayReadInBackground(): Boolean
    fun elapsedMillis(): Long
}

/**
 * ORG-1 (#1567): keeps albums following their photos while Atlas runs.
 *
 * - Does nothing, and opens nothing, until an album exists.
 * - On each published catalogue: resolve every reference off the main
 *   thread, store what was proven, publish an immutable snapshot tied to that
 *   catalogue. A newer catalogue cancels the work for an older one.
 * - A reference with a stored fingerprint whose local binding no longer matches
 *   exactly has its bytes checked before anything is published. A mismatch
 *   turns the reference into a choice, never a silent keep. An unchanged row
 *   is not read again.
 * - A photo that is newly added without other lasting proof is sampled as part
 *   of the add, while the person has just pointed at it (see [sampleWhenAdded]).
 * - Afterwards, in small batches: take the bounded fingerprint of references
 *   that have none, or one from before the media-location permission changed.
 * No whole-library hashing: only album members are ever read.
 */
class CollectionsRuntime(
    private val environment: CollectionsEnvironment,
    /** Owner lifetime (the gallery view model). Cancelling it stops all work. */
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val batchSize: Int = FINGERPRINT_BATCH,
    private val pauseMillis: Long = FINGERPRINT_PAUSE_MS
) : OwnPhotoWrites {
    private val _snapshot = MutableStateFlow<CollectionsSnapshot?>(null)
    val snapshot: StateFlow<CollectionsSnapshot?> = _snapshot.asStateFlow()

    private val _noneFor = MutableStateFlow<Any?>(null)
    /**
     * The catalogue source for which it was found that no album was ever made. There is no snapshot then,
     * as there is none while the albums are still to be read; this tells the two apart.
     */
    val noneFor: StateFlow<Any?> = _noneFor.asStateFlow()

    @Volatile private var diagnostics = CollectionsDiagnostics()
    fun diagnostics(): CollectionsDiagnostics = diagnostics

    private val lock = Any()
    private var ledger: CollectionLedger? = null
    @Volatile private var latest: CollectionsCatalogue? = null
    @Volatile private var background: Job? = null
    @Volatile private var following: Job? = null
    @Volatile private var closed = false
    /** Bound photos without a camera date the running [edit] may still sample; used under [refreshing]. */
    private var weakSamplesLeft = 0
    /** One refresh at a time: a resolution from an older catalogue is never applied after a newer one. */
    private val refreshing = Mutex()

    /** Follows [catalogues]; null items (nothing showable) are skipped. A newer item cancels older work. */
    fun follow(catalogues: Flow<CollectionsCatalogue?>): Job = scope.launch(dispatcher) {
        catalogues.collectLatest { catalogue -> if (catalogue != null) refresh(catalogue) }
    }.also { following = it }

    /** Resolves against [catalogue] and publishes its snapshot. Also the entry point after an album change. */
    suspend fun refresh(catalogue: CollectionsCatalogue) = withContext(dispatcher) {
        latest = catalogue
        refreshing.withLock { refreshLocked(catalogue) }
    }

    private suspend fun refreshLocked(catalogue: CollectionsCatalogue) {
        // A newer catalogue arrived while this one waited for the lock.
        if (latest !== catalogue || closed) return
        background?.cancelAndJoinQuietly()
        val ledger = ledgerOrNull() ?: run {
            if (!closed) _noneFor.value = catalogue.source
            return
        }
        val context = coroutineContext
        val started = environment.elapsedMillis()
        val stored = ledger.refs()
        val view = environment.currentView()
        val resolutions = MediaRefResolver.resolve(
            refs = stored.map { it.ref },
            catalogue = catalogue.records,
            scope = catalogue.scope,
            fingerprintOf = { record, wanted ->
                if (wanted != view) null else environment.fingerprint(record, wanted) { context.ensureActive() }
            },
            checkActive = { context.ensureActive() },
            currentView = view,
            lastLive = stored.mapNotNullTo(HashSet()) { s -> s.ref.uid.takeIf { s.wasLive } }
        )
        context.ensureActive()
        ledger.applyResolutions(stored, resolutions)
        val byRef = HashMap<Long, MediaRefResolution>(stored.size * 2)
        var replaced = 0
        for (index in stored.indices) {
            val resolution = resolutions[index]
            byRef[stored[index].id] = resolution
            if (resolution.reason == MediaRefReason.REPLACED_AT_PATH && !stored[index].isSetAsideAsReplaced) replaced++
        }
        val resolveMillis = environment.elapsedMillis() - started
        diagnostics = diagnostics.copy(resolves = diagnostics.resolves + 1,
            replacedFound = diagnostics.replacedFound + replaced,
            lastResolveMillis = resolveMillis, lastCatalogueSize = catalogue.records.size)
        publish(ledger, catalogue, byRef, resolveMillis)
        background = scope.launch(dispatcher) { backgroundPass(ledger, catalogue, byRef) }
    }

    /**
     * ORG-2 (#1568): one album change. Opens the ledger (creating it on the
     * first album), runs [change], then republishes against the latest
     * catalogue so every screen sees the change. Writes rows only: no file is
     * copied, moved or deleted, and only newly added photos that need it are
     * read ([sampleWhenAdded]). Null when the runtime is closed.
     */
    suspend fun <T> edit(change: (CollectionLedger) -> T): T? = withContext(dispatcher) {
        refreshing.withLock {
            val ledger = ledgerForWrite() ?: return@withLock null
            weakSamplesLeft = batchSize
            val result = change(ledger)
            latest?.let { refreshLocked(it) }
            result
        }
    }

    /**
     * ORG-LIVE: bookkeeping writes ("first seen" rows) that change nothing a
     * screen shows from the snapshot, so nothing is republished. Null when the
     * runtime is closed or no album exists.
     */
    suspend fun <T> write(change: (CollectionLedger) -> T): T? = withContext(dispatcher) {
        refreshing.withLock { ledgerOrNull()?.let(change) }
    }

    /**
     * Stores what the editor will write, before it writes, next to the old
     * proof. A crash or a failed write leaves both, and the bytes decide.
     */
    override fun beforeWrite(volumeName: String, mediaId: Long, uri: String, current: ByteArray, next: ByteArray) {
        val ledger = ledgerOrNull() ?: return
        if (ledger.refsAt(volumeName, mediaId).isEmpty()) return
        val original = MediaFingerprinter.of(current, MediaByteView.ORIGINAL)
        val view = environment.currentView()
        val readable = if (view == MediaByteView.ORIGINAL) original else environment.fingerprint(uri, view)
        ledger.expectOwnWrite(volumeName, mediaId, listOfNotNull(readable, original),
            MediaFingerprinter.of(next, MediaByteView.ORIGINAL) ?: return)
    }

    /**
     * Later checks read in this process's view, which can blank location tags,
     * so the stored bytes are sampled again in that view. An album that was
     * refreshed while the write ran is resolved once more.
     */
    override fun afterWrite(volumeName: String, mediaId: Long, uri: String, written: ByteArray) {
        val ledger = ledgerOrNull() ?: return
        val view = environment.currentView()
        val original = MediaFingerprinter.of(written, MediaByteView.ORIGINAL) ?: return
        if (ledger.refsAt(volumeName, mediaId).none { it.ref.ownWrite != null }) return
        if (view != MediaByteView.ORIGINAL)
            environment.fingerprint(uri, view)?.let { ledger.replaceOwnWrite(volumeName, mediaId, original, it) }
        scope.launch(dispatcher) {
            refreshing.withLock {
                val open = ledgerOrNull()?.refsAt(volumeName, mediaId).orEmpty()
                if (open.any { it.ref.ownWrite != null && it.state != MediaRefState.LIVE }) latest?.let { refreshLocked(it) }
            }
        }
    }

    /**
     * Without a row binding (Android 10 has no row generation) the bytes are the
     * only proof of a photo without a camera date, and the first resolve comes
     * before any background pass: such a photo is always sampled. With a binding,
     * a photo without a camera date would be lost to a heart or rename made
     * before its background sample, so the first [batchSize] of an edit are
     * sampled too; the rest wait for the background.
     */
    private fun sampleWhenAdded(record: MediaRecord): MediaFingerprint? {
        if (LocalRowBinding.of(record)?.provesRow == true) {
            if (MediaSignature.of(record).isDiscriminating || weakSamplesLeft <= 0) return null
            weakSamplesLeft--
        }
        val taken = environment.fingerprint(record, environment.currentView()) {}
        if (taken == null) countFailure()
        else diagnostics = diagnostics.copy(fingerprintsTaken = diagnostics.fingerprintsTaken + 1)
        return taken
    }

    private fun openLedger(): CollectionLedger =
        environment.openLedger().also { it.sampleNewRef = ::sampleWhenAdded; ledger = it }

    private fun ledgerForWrite(): CollectionLedger? = synchronized(lock) {
        if (closed) return null
        ledger ?: openLedger()
    }

    private suspend fun Job.cancelAndJoinQuietly() { cancel(); join() }

    private fun ledgerOrNull(): CollectionLedger? = synchronized(lock) {
        if (closed) return null
        ledger ?: if (environment.ledgerExists()) openLedger() else null
    }

    /**
     * Builds every album's view from the one resolve pass in [byRef]. A
     * reference added after that pass is resolved on its row only (no reads).
     */
    private suspend fun publish(
        ledger: CollectionLedger,
        catalogue: CollectionsCatalogue,
        byRef: Map<Long, MediaRefResolution>,
        resolveMillis: Long
    ) {
        val context = coroutineContext
        val collections = ledger.collections()
        val views = HashMap<Long, CollectionView>(collections.size * 2)
        val living = HashMap<Long, LivingSnapshot>()
        val rules = if (collections.any { it.kind == CollectionKind.LIVING }) ledger.livingRules() else emptyMap()
        fun viewOf(members: List<CollectionMember>): CollectionView {
            val unknown = members.filter { it.stored.id !in byRef }
            val late = if (unknown.isEmpty()) emptyMap() else {
                val found = MediaRefResolver.resolve(unknown.map { it.stored.ref }, catalogue.records, catalogue.scope)
                unknown.indices.associate { unknown[it].stored.id to found[it] }
            }
            val resolutions = members.map { member ->
                if (member.stored.isSetAsideAsReplaced)
                    MediaRefResolution(member.stored.ref, MediaRefState.AMBIGUOUS, reason = MediaRefReason.REPLACED_AT_PATH)
                else byRef[member.stored.id] ?: late.getValue(member.stored.id)
            }
            return CollectionView.of(members, resolutions)
        }
        for (collection in collections) {
            context.ensureActive()
            views[collection.id] = viewOf(ledger.members(collection.id))
            if (collection.kind == CollectionKind.LIVING)
                living[collection.id] = LivingSnapshot(rules[collection.id], viewOf(ledger.exclusions(collection.id)))
        }
        val counts = ledger.counts()
        val refs = ledger.refs()
        context.ensureActive()
        _snapshot.value = CollectionsSnapshot(catalogue.source, catalogue.epoch, collections, views, counts,
            resolveMillis, catalogue.records.size, living)
        diagnostics = diagnostics.copy(
            collections = counts.collections, refs = counts.refs, memberships = counts.memberships,
            unresolved = refs.filter { it.state != MediaRefState.LIVE }
                .groupingBy { it.state.name + "/" + (it.reason?.name ?: "NONE") }.eachCount(),
            withoutFingerprint = refs.count { it.ref.fingerprint == null && it.state == MediaRefState.LIVE }
        )
    }

    /**
     * Takes missing fingerprints, and new ones for samples from the other byte
     * view (the media-location permission changed), a small batch at a time. Stops
     * when reads are not allowed (background on battery) or a newer catalogue
     * arrives; the next publication starts it again.
     */
    internal suspend fun backgroundPass(
        ledger: CollectionLedger,
        catalogue: CollectionsCatalogue,
        byRef: Map<Long, MediaRefResolution>
    ) {
        val context = coroutineContext
        val view = environment.currentView()
        val tried = HashSet<Long>()
        while (true) {
            if (!stillCurrent(catalogue)) return
            val batch = ledger.refsToSample(view, batchSize + tried.size)
                .filter { it.id !in tried }.take(batchSize)
            if (batch.isEmpty()) break
            for (stored in batch) {
                context.ensureActive()
                tried.add(stored.id)
                // Only a photo this pass proved is read: never a guess.
                val record = byRef[stored.id]?.record ?: continue
                val taken = environment.fingerprint(record, view) { context.ensureActive() }
                if (taken != null && ledger.setFingerprint(stored.id, taken))
                    diagnostics = diagnostics.copy(fingerprintsTaken = diagnostics.fingerprintsTaken + 1)
                else countFailure()
            }
            pause()
        }
        diagnostics = diagnostics.copy(
            withoutFingerprint = ledger.refs().count { it.ref.fingerprint == null && it.state == MediaRefState.LIVE })
    }

    private fun countFailure() {
        diagnostics = diagnostics.copy(fingerprintFailures = diagnostics.fingerprintFailures + 1)
    }

    private fun stillCurrent(catalogue: CollectionsCatalogue): Boolean =
        latest === catalogue && environment.mayReadInBackground()

    private suspend fun pause() { if (pauseMillis > 0) delay(pauseMillis) else yield() }

    /** Waits for the current background pass (tests and diagnostics export). */
    suspend fun awaitBackground() { background?.join() }

    /**
     * Stops all work. The ledger is closed only once the running refresh and
     * background pass have finished, so no query meets a closed database.
     */
    fun close() {
        closed = true
        val jobs = listOfNotNull(following, background).filter { !it.isCompleted }
        jobs.forEach { it.cancel() }
        if (jobs.isEmpty()) { closeLedger(); return }
        val remaining = java.util.concurrent.atomic.AtomicInteger(jobs.size)
        jobs.forEach { job -> job.invokeOnCompletion { if (remaining.decrementAndGet() == 0) closeLedger() } }
    }

    private fun closeLedger() = synchronized(lock) { ledger?.close(); ledger = null }

    companion object {
        const val FINGERPRINT_BATCH = 16
        const val FINGERPRINT_PAUSE_MS = 250L
    }
}

private val StoredMediaRef.isSetAsideAsReplaced: Boolean
    get() = state == MediaRefState.AMBIGUOUS && reason == MediaRefReason.REPLACED_AT_PATH
