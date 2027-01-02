package nl.atlas.gallery

import android.content.Context
import android.app.Activity
import android.content.ContextWrapper
import android.view.WindowManager
import android.content.Intent
import android.content.IntentFilter
import android.database.SQLException
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.BatteryManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import java.io.IOException
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicLong
import kotlin.reflect.KProperty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.restoreSoftInputMode
import nl.atlas.gallery.featureface.FaceInventoryDelta
import nl.atlas.gallery.featureface.MediaRecordFaceView
import nl.atlas.gallery.featureface.CatalogueChanges
import nl.atlas.gallery.featureface.CatalogueDeltaResult
import nl.atlas.gallery.featureface.StoredCatalogueRow
import nl.atlas.gallery.featureface.StoredComparison
import nl.atlas.gallery.featureface.FaceAuthorizedMediaDirectory
import nl.atlas.gallery.featureface.FaceBatchResult
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceCatalogPublisher
import nl.atlas.gallery.featureface.FaceCatalogPublication
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceQualityBackfillRunner
import nl.atlas.gallery.featureface.FaceQualityBackfillResult
import nl.atlas.gallery.featureface.FaceMediaKey
import nl.atlas.gallery.featureface.GalleryRowsByKey
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.FaceScanConditions
import nl.atlas.gallery.featureface.ManualFaceScanGuard
import nl.atlas.gallery.featureface.currentManualWait
import nl.atlas.gallery.featureface.FaceScanEngine
import nl.atlas.gallery.featureface.FaceScanPhase
import nl.atlas.gallery.featureface.FaceUnknownInboxBridge
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.AndroidMediaFaceFrameReader
import nl.atlas.gallery.featureface.AuthorizedVideoFrames
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.embed.PersistedFaceEmbeddingIndexPort
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.onnx.OnnxFaceEmbedder
import nl.atlas.gallery.featureface.onnx.YuNetModel
import nl.atlas.gallery.featureface.FaceMediaSourceKey
import nl.atlas.gallery.featureface.toDurableFaceKey
import nl.atlas.gallery.featureface.toFaceVisibleMedia
import nl.atlas.gallery.featuremedia.video.VideoKeyframeResult
import nl.atlas.gallery.featureface.search.FaceSearchCorpus
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featuresearch.face.QueryFaceCapture
import nl.atlas.gallery.featuresearch.face.QueryFaceSource
import nl.atlas.gallery.featuremedia.video.VideoKeyframeSampler
import nl.atlas.gallery.featuremedia.video.VideoMediaRevision
import nl.atlas.gallery.featuremedia.video.VideoSkipReason
import nl.atlas.gallery.featureface.work.ManualPeopleScanScheduler
import nl.atlas.gallery.featureface.work.ManualPeopleScanWorker
import nl.atlas.gallery.featureface.work.ManualScanNotificationState
import nl.atlas.gallery.featureface.work.PeopleScanRuntimeProvider
import nl.atlas.gallery.featureface.work.PeopleScanSession
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.PeopleScanWorkScheduler
import nl.atlas.gallery.featureface.work.PeopleVisualScanStep
import nl.atlas.gallery.featureface.work.PeopleQualityBackfillStep
import nl.atlas.gallery.featureface.work.PeopleStoryEyesStep
import nl.atlas.gallery.featurevisual.ImageEmbedder
import nl.atlas.gallery.featurevisual.SceneModelThreads
import nl.atlas.gallery.featurevisual.TunedImageEmbedder
import nl.atlas.gallery.featurevisual.VisualEmbedOutcome
import nl.atlas.gallery.featurevisual.VisualKeyframe
import nl.atlas.gallery.featurevisual.VisualQueue
import nl.atlas.gallery.featurevisual.VisualScanResult
import nl.atlas.gallery.featurevisual.VisualScanStage
import nl.atlas.gallery.featurevisual.tags.store.VisualTagHook
import nl.atlas.gallery.featurevisual.VisualScanStop
import nl.atlas.gallery.featurevisual.VisualVideoBudget
import nl.atlas.gallery.featurevisual.VisualVideoFrames
import nl.atlas.gallery.featurevisual.onnx.SiglipImageEmbedder
import nl.atlas.gallery.featurevisual.onnx.SiglipModel
import nl.atlas.gallery.featurevisual.search.StoreVisualVectorSource
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexProgress
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurepeopleui.DetectedFaceReviewCandidate
import nl.atlas.gallery.featurepeopleui.DetectedFaceReviewKey
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.NativeFaceReviewCommand
import nl.atlas.gallery.featurepeopleui.NativeFaceReviewQueue
import nl.atlas.gallery.featurepeopleui.NativeFaceScanDisplayEvidence
import nl.atlas.gallery.featurepeopleui.NativeReviewActionSnapshot
import nl.atlas.gallery.featurepeopleui.NativeReviewScope
import nl.atlas.gallery.featurepeopleui.UnknownFacesReviewScreen
import nl.atlas.gallery.featurepeopleui.KeptNewFaces
import nl.atlas.gallery.featurepeopleui.PeopleActionAvailability
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.groups.DeclinedAssociations
import nl.atlas.gallery.featurepeople.groups.PersonGroupChange
import nl.atlas.gallery.featurepeople.groups.PersonGroupFileStore
import nl.atlas.gallery.featurepeople.groups.PersonGroupHolder
import nl.atlas.gallery.featurepeople.groups.PersonGroupLifecycle
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepeople.groups.PersonGroupsEdit
import nl.atlas.gallery.featurepeople.groups.PersonGroupsRead
import nl.atlas.gallery.featurepeople.groups.groupLabelKey
import nl.atlas.gallery.featurepeople.social.AssociationSuggestion
import nl.atlas.gallery.featurepeople.social.AssociationSuggestions
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleHomeGroup
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PeopleReviewRefusal
import nl.atlas.gallery.featurepeopleui.peopleReviewRefusal
import nl.atlas.gallery.featurepeopleui.REVIEW_LOG_TAG
import nl.atlas.gallery.featurepeopleui.ReviewReferenceKey
import nl.atlas.gallery.featurepeopleui.applyCurrentPeopleReviewCommand
import nl.atlas.gallery.featurepeopleui.prepareSplit
import nl.atlas.gallery.featurepeopleui.presentNativeFaceScan
import nl.atlas.gallery.featurepeopleui.reviewRefusedLine
import nl.atlas.gallery.featurepeopleui.reviewTally
import nl.atlas.gallery.featurepeople.identity.ReviewTap
import nl.atlas.gallery.featurepeople.identity.ReviewTally
import nl.atlas.gallery.featurepersistence.PendingPeopleUndo
import nl.atlas.gallery.featurepersistence.PeopleUndoJournal
import nl.atlas.gallery.featurepersistence.PeopleUndoToken
import nl.atlas.gallery.featurepeople.identity.PeopleNumbers
import nl.atlas.gallery.featureidentity.profile.FaceIndexStorePeopleReads
import nl.atlas.gallery.featureidentity.profile.PeopleFaceReads
import nl.atlas.gallery.featurepersistence.EarlierPeopleReview
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IgnoredGroupMedia
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedFacePageCursor
import nl.atlas.gallery.featuregrid.HeroFace
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featurepersistence.PublishedPeopleCounts
import nl.atlas.gallery.featurepersistence.ReviewCopy
import nl.atlas.gallery.featurepersistence.StoredPersonEdit
import nl.atlas.gallery.featurepersistence.StoredYearsFace
import nl.atlas.gallery.featurepeople.splitcommit.SplitCommitResult
import nl.atlas.gallery.featurepeople.social.CoOccurrenceFailure
import nl.atlas.gallery.featurepeople.social.CoOccurrenceGraph
import nl.atlas.gallery.featurepeople.social.CoOccurrenceResult
import nl.atlas.gallery.featurepeople.social.CoOccurrenceStoreAdapter
import nl.atlas.gallery.featurepeople.social.CoOccurrenceToken
import nl.atlas.gallery.featurepeople.social.CompanyDays
import nl.atlas.gallery.featurepersistence.CoOccurrenceStoreProjection
import nl.atlas.gallery.featurestories.StoryChoicesFile
import nl.atlas.gallery.featurestories.StoryChoicesHolder

/**
 * The complete operation outcome for a single People message. An inverse is
 * advertised only when a durable, generation-bound token was committed.
 * [Refused.error] retains the original throwable and its full stack/cause;
 * UI callers should show an appropriate explanation without losing the log.
 */
sealed interface PeopleReviewOutcome {
    data class Accepted(
        val generation: String, val undo: PeopleUndoToken?
    ) : PeopleReviewOutcome
    data class Refused(
        val code: String, val detail: String, val error: Throwable? = null
    ) : PeopleReviewOutcome
}

/** Battery and storage facts for [FaceScanConditions]; injectable for tests. */
internal data class PeoplePowerState(
    val charging: Boolean,
    val batteryNotLow: Boolean,
    val storageNotLow: Boolean,
    val batteryPercent: Int? = null,
    val thermalStatus: Int? = null
)

/** Where the worker's bounded batches go; WorkManager in the app, a fake in tests. */
internal interface PeopleScanScheduling {
    /** Starts the chain, and (#43) keeps a periodic re-arm while opted in. */
    fun start()
    fun next()
    /** The next batch after a hold, with an initial delay. */
    fun later()
    fun cancel()
    /** #43: the user stopped (off, pause) or access is gone: no re-arm either. */
    fun disarm() = Unit
    /** LIFE-2 (#1794): user-initiated expedited foreground Scan now worker. */
    fun enqueueManual() = Unit
    fun cancelManual() = Unit
}

/** Everything People's discovery panel needs from one consistent read. */
internal data class PeopleDiscoveryStatus(
    val ui: FaceDiscoveryUiState,
    /** The token PeopleHomeScreen compares with [FaceDiscoveryUiState.observedPermissionEpoch]. */
    val displayEpoch: String?,
    val actions: PeopleActionAvailability,
    /**
     * Native reviewed people for People home (#434): only names that still
     * hold a confirmed face in the published clusters. Null while there is no
     * clean, current review snapshot (not opted in, revoked, or mid-publication).
     */
    val people: PeopleHomeSummary? = null,
    /** The separate "Visual search index" opt-in (VS-S1c); null when unavailable. */
    val visual: VisualIndexStatus? = null,
    /** Non-identifying diagnostics for the active face catalogue. */
    val provenance: FaceCatalogPublication? = null,
    /**
     * #75: served, with published face groups, but [people] is not readable
     * yet (a regroup or the #580 refill runs). Not an empty result: People
     * must keep what it showed, or its restoring screen, never "No people".
     */
    val peoplePending: Boolean = false,
    /**
     * HIDE-1 (#585): the hidden-set generation [people] was computed under. A
     * consumer shows [people] only while this is the generation it currently
     * holds (see [gatedForHidden]); anything else is stale or unknown.
     */
    val hiddenGeneration: Any? = null,
    /** LIFE-2 (#1794): user-initiated foreground Scan now state, shared by UI and notification. */
    val manualScanActive: Boolean = false,
    val manualScanStopping: Boolean = false,
    val manualNotificationDenied: Boolean = false,
    val manualForegroundError: String? = null,
    /**
     * #2676: false when the numbers of the scan could not be read at this moment (the faces are being
     * grouped, or the catalogue is being replaced). [ui] and [actions] then say nothing about the faces.
     */
    val counted: Boolean = ui.eligible > 0,
    /** The [PeopleDiscoveryHost.photoAccess] of a status People shows; null: nothing may be kept from it. */
    val photoAccess: String? = null
)

/**
 * HIDE-1 (#585): fail-closed consumption boundary for People home counts,
 * covers and Search person suggestions. [people] survives only when it was
 * computed under exactly [current]; unknown (null) or stale generations read as
 * "not readable yet" (never an unfiltered home), so a hidden photo's face can
 * not flash while the host's async hidden-key set catches up.
 */
internal fun PeopleDiscoveryStatus.gatedForHidden(current: Any?): PeopleDiscoveryStatus =
    if (people == null || (current != null && hiddenGeneration === current)) this
    else copy(people = null, peoplePending = true)

/** The scope-gated, identity-free fields allowed in diagnostic export. */
internal data class PeopleAggregateDiagnostics(
    val optedIn: Boolean?,
    val dirty: Boolean? = null,
    val pending: Int? = null,
    val lastPublicationMs: Long? = null,
    val publicationDurationMs: Long? = null,
    val publicationWay: String? = null
)

/**
 * #75: People shows its blank restoring screen, not "No people", while an
 * opted-in catalogue is not served yet or its people are pending.
 */
internal fun peopleHomeRestoring(
    access: Boolean, optedIn: Boolean, status: PeopleDiscoveryStatus?
): Boolean = access && optedIn && (status == null || status.peoplePending)

/**
 * #75: while [next]'s people are pending, keep the summary [previous] showed
 * for the same epoch instead of dropping to nothing.
 * #684: [readGap] means [next] was read for a catalogue a staged-behind
 * restage keeps readable (or has just replaced), so its missing people are
 * the store already serving the new epoch, not an empty People: pending
 * too. Never across a lost photo grant or a failure.
 */
internal fun holdPendingPeople(
    previous: PeopleDiscoveryStatus?, next: PeopleDiscoveryStatus?,
    readGap: Boolean = false
): PeopleDiscoveryStatus? {
    if (next == null || next.people != null) return next
    if (readGap && !next.peoplePending && next.ui.phase != FaceDiscoveryPhase.PERMISSION_REQUIRED &&
        next.ui.phase != FaceDiscoveryPhase.FAILED) {
        return holdPendingPeople(previous, next.copy(peoplePending = true))
    }
    if (!next.peoplePending) return next
    // Never hold People computed under another hidden-set generation (#585).
    val held = previous?.people?.takeIf { it.permissionEpoch == next.displayEpoch }
        ?.takeIf { previous.hiddenGeneration === next.hiddenGeneration }
        ?: return next
    return next.copy(people = held, peoplePending = false)
}

/**
 * What People shows after [previous] when the host reports [next] for [galleryGrant]: the one
 * hold rule [rememberPeopleDiscoveryOf] applies to every status read.
 */
internal fun shownPeopleStatus(
    host: PeopleDiscoveryHost, previous: PeopleDiscoveryStatus?, next: PeopleDiscoveryStatus?,
    galleryGrant: String?
): PeopleDiscoveryStatus? {
    val access = if (host.retainsPeopleDisplay()) host.photoAccess(galleryGrant) else null
    return holdFacesToName(previous, holdPendingPeople(previous, next,
        readGap = next != null && host.restageReadGap(next.displayEpoch))?.copy(photoAccess = access))
}

/**
 * #2571: after every step of a scan the faces are grouped, and a status made in that moment has no
 * counts ([PeopleDiscoveryHost.status] does not wait for the database then). The faces that wait for a
 * name are still there, so People keeps their number. Without it the row "New faces to name" went away
 * and came back, and everything below it moved up and down each time.
 * The same happened at every change of the library (#2676): then no number of the scan can be read, so the
 * page keeps the whole scan line too. Each change is a new epoch, so this goes by the photo access.
 */
internal fun holdFacesToName(
    previous: PeopleDiscoveryStatus?, next: PeopleDiscoveryStatus?
): PeopleDiscoveryStatus? {
    if (previous == null || next == null || next.counted ||
        next.photoAccess == null || next.photoAccess != previous.photoAccess) return next
    return when (next.ui.phase) {
        FaceDiscoveryPhase.GROUPING -> next.copy(
            ui = next.ui.copy(unknownObservations = previous.ui.unknownObservations),
            actions = next.actions.copy(mayOpenReview = previous.actions.mayOpenReview))
        FaceDiscoveryPhase.QUEUED -> next.copy(
            ui = previous.ui.copy(observedPermissionEpoch = next.ui.observedPermissionEpoch),
            actions = previous.actions,
            manualScanActive = previous.manualScanActive, manualScanStopping = previous.manualScanStopping,
            manualNotificationDenied = previous.manualNotificationDenied,
            manualForegroundError = previous.manualForegroundError)
        else -> next
    }
}

/**
 * The visual search index panel's facts. It rides on the face discovery run
 * (same worker, guards and grant), so [mayEnable] needs a started run.
 */
internal data class VisualIndexStatus(
    val enabled: Boolean,
    val mayEnable: Boolean,
    /** Photos and videos indexed or skipped as unreadable, of [total]; null before publication. */
    val done: Int? = null,
    val total: Int? = null,
    val skipped: Int = 0,
    /**
     * #631: photos left out of this publication because MediaStore gives them
     * no fixed volume and ID (face discovery omits the same photos).
     */
    val leftOut: Int = 0,
    /** Index rows or the joined model copy may still be on the device. */
    val mayDelete: Boolean = false,
    val failure: String? = null
)

/**
 * YEARS-1 (#586): the faces of one person in photos, each with the photo's URI under the current
 * grant ([uris], in the order of [faces]; null for a photo that is not in it).
 */
internal class PersonYearsFaces(val born: LocalDate?, val faces: List<StoredYearsFace>, val uris: List<String?>)

/** One page of the unknown-face review route, read in one host call. */
internal class PeopleReviewPage(
    val queue: NativeFaceReviewQueue,
    /** Published unknown groups with the durable identity review (#434). */
    val clusters: PeopleClusterReviewState?,
    val nextCursor: IndexedFacePageCursor?
)

/**
 * People home lists a reviewed name only while that person still has a
 * confirmed face in the published clusters. A confirmation lives on a face,
 * so a rescan or edit of its photo drops it; the bare name is then hidden
 * rather than shown as an empty album (#435 review note).
 */
internal fun peopleWithPresentFaces(
    state: PeopleClusterReviewState
): PeopleClusterReviewState {
    val present = state.clusters.reviews.confirmed
        .filterKeys { it in state.clusters }.values.toHashSet()
    val names = state.names.filterKeys { it in present }
    return if (names.size == state.names.size) state
    else PeopleClusterReviewState(state.permissionEpoch, state.sourceGeneration,
        state.clusters, names, hidden = state.hidden.filterTo(HashSet()) { it in names },
        ignored = state.ignored, birthDates = state.birthDates, ignoredFaces = state.ignoredFaces)
}

/**
 * #551: group face UIDs by the authorized URI of their medium, resolving each
 * medium once; [resolve] returns null for a medium outside the grant.
 */
internal inline fun facesByAuthorizedUri(
    faceMedia: Map<String, IndexedMedia>,
    resolve: (IndexedMedia) -> String?
): Map<String, Set<NativeFaceObservationId>> {
    val uris = HashMap<IndexedMedia, String?>()
    val out = HashMap<String, MutableSet<NativeFaceObservationId>>()
    for ((face, media) in faceMedia) {
        val uri = if (media in uris) uris[media] else resolve(media).also { uris[media] = it }
        if (uri != null) out.getOrPut(uri) { HashSet() } += NativeFaceObservationId(face)
    }
    return out
}

/**
 * #551 person page: the permission-gated gallery records that hold the
 * person's faces, photos and videos alike, newest first like Photos.
 */
internal fun selectPersonPageMedia(
    sorted: List<MediaRecord>,
    authorizedUris: Set<String>,
    cancellationCheckpoint: () -> Unit = {}
): List<MediaRecord> {
    if (authorizedUris.isEmpty()) return emptyList()
    return sorted.filterIndexed { index, record ->
        if ((index and 511) == 0) cancellationCheckpoint()
        record.uri in authorizedUris
    }.sortedWith(compareByDescending<MediaRecord> { it.takenAtMillis }
        .thenByDescending { it.id }.thenBy { it.uri })
        .also { cancellationCheckpoint() }
}

/** #543: a kept "Discover faces" choice; absent = off. */
internal data class PeopleOptIn(val paused: Boolean)

/**
 * #31: the last face catalogue publication. [grant] is the photo grant it was
 * published under (null grants are never stored), [inventory] a digest of the
 * media list it staged. Opaque tokens and a hash only: no URI, ID or name.
 */
/**
 * #31: the full-library photo grant as a token for [PeopleDiscoveryHost];
 * null without image access or with selected-photos access only.
 */
internal fun galleryPhotoGrantToken(context: Context): String? =
    readGalleryMediaGrant(context).let { g ->
        if (!g.images || g.selectionScoped) null
        else "images" + (if (g.videos) "+videos" else "")
    }

internal data class PublishedFaceScope(
    val epoch: String, val grant: String, val inventory: String,
    /**
     * #1546: a restage behind [epoch] under the same [grant], recorded before
     * it commits. A process death between that commit and the save of the
     * new scope leaves [stagedEpoch] dormant in the store: it was built from
     * [stagedInventory] under this same full grant, so the next launch
     * carries it instead of restaging all over again, blind.
     */
    val stagedEpoch: String? = null,
    val stagedInventory: String? = null
)

/**
 * #1546: the last long People step (catalogue restage, regroup, a part of a
 * split publication), kept across process death so diagnostics can say which
 * step a low-memory kill interrupted. [failure] is the raw exception class and
 * message (standing rule: never a generic label); steps and states are codes.
 * A restage that is DONE keeps in it why the changes alone were refused first.
 */
internal data class PeopleStepRecord(
    val step: String, val state: String, val atMs: Long,
    val durationMs: Long? = null, val failure: String? = null
) {
    companion object {
        const val STARTED = "STARTED"
        const val DONE = "DONE"
        const val FAILED = "FAILED"
        val STEPS = setOf("restage", "update", "regroup", "count_people", "publication_part")
        val STATES = setOf(STARTED, DONE, FAILED)
        fun failureOf(e: Throwable): String = e.javaClass.name + (e.message?.let { ": $it" } ?: "")
    }
}

/** Visual publication is bound to its face epoch, full grant and inventory. */
internal data class PublishedVisualScope(
    val faceEpoch: String, val epoch: String, val grant: String,
    val inventory: String, val leftOutPhotos: Int
)

/**
 * #31: a stable digest of what a publication would stage. Equal digests mean
 * the same media, revisions and order, so the catalogue needs no restage.
 */
internal fun faceInventoryDigest(newestFirst: List<FaceVisibleMedia>, salt: String = ""): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    digest.update(salt.toByteArray(Charsets.UTF_8))
    digest.update(0)
    val longs = java.nio.ByteBuffer.allocate(8 * 8)
    for (m in newestFirst) {
        digest.update(m.uri.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(m.volumeName.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update((m.providerVersion ?: "").toByteArray(Charsets.UTF_8))
        digest.update(0)
        longs.clear()
        longs.putLong(m.id).putLong(m.generationModified).putLong(m.sizeBytes)
            .putLong(m.modifiedAtSeconds).putLong(m.editorRevision).putLong(m.durationMs)
            .putLong(m.takenAtMillis)
            .putInt(m.widthPixels).putInt(m.heightPixels)
        digest.update(longs.array(), 0, longs.position())
        digest.update(byteArrayOf(if (m.isVideo) 1 else 0, (m.orientationDegrees / 90).toByte()))
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** #543: where the host keeps [PeopleOptIn] across process restarts. */
internal interface PeopleOptInMemory {
    fun load(): PeopleOptIn?
    fun save(value: PeopleOptIn?)
    /** Separate user choice; still fenced by the current Android photo grant. */
    fun loadVisual(): Boolean = false
    fun saveVisual(enabled: Boolean) = Unit
    /** #31: which epoch was last published, under which grant, for which inventory. */
    fun loadPublished(): PublishedFaceScope? = null
    fun savePublished(value: PublishedFaceScope?) = Unit
    fun loadPublishedVisual(): PublishedVisualScope? = null
    fun savePublishedVisual(value: PublishedVisualScope?) = Unit
    /** #1546: see [PeopleStepRecord]. */
    fun loadStep(): PeopleStepRecord? = null
    fun saveStep(value: PeopleStepRecord) = Unit

    companion object {
        /** Forget on process death (tests, and the pre-#543 behaviour). */
        val NONE = object : PeopleOptInMemory {
            override fun load(): PeopleOptIn? = null
            override fun save(value: PeopleOptIn?) = Unit
        }

        /** App-private SharedPreferences; holds two booleans, no media or identity. */
        fun preferences(context: Context): PeopleOptInMemory = object : PeopleOptInMemory {
            private val prefs = context.getSharedPreferences("atlas_people_discovery",
                Context.MODE_PRIVATE)
            override fun load(): PeopleOptIn? =
                if (prefs.getBoolean("opted_in", false))
                    PeopleOptIn(prefs.getBoolean("paused", false)) else null
            override fun save(value: PeopleOptIn?) {
                prefs.edit().putBoolean("opted_in", value != null)
                    .putBoolean("paused", value?.paused == true).commit()
            }
            override fun loadVisual(): Boolean = prefs.getBoolean("visual_index_opted_in", false)
            override fun saveVisual(enabled: Boolean) {
                prefs.edit().putBoolean("visual_index_opted_in", enabled).commit()
            }
            override fun loadPublished(): PublishedFaceScope? {
                val epoch = prefs.getString("published_epoch", null) ?: return null
                val grant = prefs.getString("published_grant", null) ?: return null
                val inventory = prefs.getString("published_inventory", null) ?: return null
                return PublishedFaceScope(epoch, grant, inventory,
                    prefs.getString("published_staged_epoch", null),
                    prefs.getString("published_staged_inventory", null))
            }
            override fun savePublished(value: PublishedFaceScope?) {
                prefs.edit().putString("published_epoch", value?.epoch)
                    .putString("published_grant", value?.grant)
                    .putString("published_inventory", value?.inventory)
                    .putString("published_staged_epoch", value?.stagedEpoch)
                    .putString("published_staged_inventory", value?.stagedInventory).commit()
            }
            override fun loadStep(): PeopleStepRecord? {
                val step = prefs.getString("people_step", null) ?: return null
                val state = prefs.getString("people_step_state", null) ?: return null
                return PeopleStepRecord(step, state, prefs.getLong("people_step_at_ms", 0L),
                    prefs.getLong("people_step_ms", -1L).takeIf { it >= 0L },
                    prefs.getString("people_step_failure", null))
            }
            override fun saveStep(value: PeopleStepRecord) {
                // commit(): a STARTED record must be on disk before a long step
                // that a low-memory kill may interrupt.
                prefs.edit().putString("people_step", value.step)
                    .putString("people_step_state", value.state)
                    .putLong("people_step_at_ms", value.atMs)
                    .putLong("people_step_ms", value.durationMs ?: -1L)
                    .putString("people_step_failure", value.failure).commit()
            }
            override fun loadPublishedVisual(): PublishedVisualScope? {
                val face = prefs.getString("published_visual_face", null) ?: return null
                val epoch = prefs.getString("published_visual_epoch", null) ?: return null
                val grant = prefs.getString("published_visual_grant", null) ?: return null
                val inventory = prefs.getString("published_visual_inventory", null) ?: return null
                val leftOut = prefs.getInt("published_visual_left_out", 0)
                return PublishedVisualScope(face, epoch, grant, inventory, leftOut)
            }
            override fun savePublishedVisual(value: PublishedVisualScope?) {
                prefs.edit().putString("published_visual_face", value?.faceEpoch)
                    .putString("published_visual_epoch", value?.epoch)
                    .putString("published_visual_grant", value?.grant)
                    .putString("published_visual_inventory", value?.inventory)
                    .putInt("published_visual_left_out", value?.leftOutPhotos ?: 0).commit()
            }
        }
    }
}

/** #1802: Details People reads log their full exception under this tag (R-SAFE-05). */
private const val PEOPLE_DETAILS_TAG = "AtlasPeople"

/**
 * The native person album: the permission-gated gallery list, in its own
 * order, narrowed to [authorizedUris] (photos the host resolved through the
 * current grant).
 */
internal fun selectNativePersonAlbum(
    sorted: List<MediaRecord>,
    authorizedUris: Set<String>,
    cancellationCheckpoint: () -> Unit = {}
): List<MediaRecord> {
    if (authorizedUris.isEmpty()) return emptyList()
    return sorted.filterIndexed { index, record ->
        if ((index and 511) == 0) cancellationCheckpoint()
        !record.isVideo && record.uri in authorizedUris
    }.also { cancellationCheckpoint() }
}

/**
 * Pure phase choice for a started run, separated for JVM tests. A user pause
 * wins; only a worker's actual batch (or an in-flight DB row) is RUNNING.
 * A pending queue without an active batch is QUEUED, not a fictitious scan;
 * a drained catalog shows REVIEW_AVAILABLE or COMPLETE.
 */
internal fun startedScanPhase(
    pausedByUser: Boolean, pending: Int, running: Int,
    awaitingReview: Int, hold: FaceScanPhase?, grouping: Boolean = false,
    activeBatch: Boolean = false
): FaceScanPhase = when {
    pausedByUser -> FaceScanPhase.PAUSED
    hold == FaceScanPhase.PERMISSION_REQUIRED -> FaceScanPhase.PERMISSION_REQUIRED
    grouping && hold == null -> FaceScanPhase.GROUPING
    pending + running > 0 -> hold ?: if (activeBatch || running > 0)
        FaceScanPhase.RUNNING else FaceScanPhase.QUEUED
    awaitingReview > 0 -> FaceScanPhase.REVIEW_AVAILABLE
    else -> FaceScanPhase.COMPLETE
}

/**
 * #114: the worker still holds a stale epoch, but Settings only reports a
 * permission problem when Android photo access is actually absent. Keep
 * in-flight publication counters out of both Settings rows.
 */
internal fun publicationStatusPhase(
    photoGrantCurrent: Boolean, scopedEpochReadable: Boolean,
    workerHold: FaceScanPhase?
): FaceDiscoveryPhase {
    require(!scopedEpochReadable || workerHold == FaceScanPhase.PERMISSION_REQUIRED)
    return if (!photoGrantCurrent) FaceDiscoveryPhase.PERMISSION_REQUIRED
        else FaceDiscoveryPhase.QUEUED
}

/**
 * #508: the face catalogue's order, newest capture first (then the newest
 * MediaStore id). Stable, so equal rows keep the gallery's order.
 */
internal fun newestFirst(inventory: List<FaceVisibleMedia>): List<FaceVisibleMedia> =
    if (inventory is MediaRecordFaceView) inventory.newestFirstView()
    else inventory.sortedWith(compareByDescending<FaceVisibleMedia> { it.takenAtMillis }
        .thenByDescending { it.id })

/** Batches that ended on a budget or one failed photo are followed by another. */
internal enum class NextBatch { NOW, LATER, NONE }

/**
 * What follows a batch of a still opted-in, unpaused, granted run. A budget
 * stop or one failed photo continues at once. A hold (thermal, unplugged,
 * battery, detector busy or stalled) retries after a delay, so the run never
 * ends silently while People still says it is scanning (#436 review F1).
 * A drained queue or a stale scope queues nothing. A batch that gave way to
 * the user is followed at once by one that first waits until Atlas is quiet.
 */
internal fun nextBatchAfter(stop: FaceBatchStop): NextBatch = when (stop) {
    FaceBatchStop.PHOTO_LIMIT, FaceBatchStop.TIME_LIMIT, FaceBatchStop.PHOTO_FAILED,
    FaceBatchStop.IN_USE -> NextBatch.NOW
    FaceBatchStop.HELD, FaceBatchStop.DETECTOR_PENDING, FaceBatchStop.DETECTOR_STALLED -> NextBatch.LATER
    FaceBatchStop.NO_PENDING, FaceBatchStop.PERMISSION_STALE -> NextBatch.NONE
}

/**
 * The visual stage's own next batch (VS-S1c). Progress continues at once; a
 * guard or held step waits; nothing claimed ends the stage unless queued items
 * remain (then it retries later instead of spinning). Null: the stage did not run.
 */
internal fun nextVisualBatchAfter(result: VisualScanResult?, stillQueued: Boolean): NextBatch =
    when (result?.stop) {
        null -> NextBatch.NONE
        VisualScanStop.COMPLETED -> NextBatch.NOW
        VisualScanStop.BUDGET_OR_GUARD ->
            if (result.indexed + result.skipped + result.tagged > 0) NextBatch.NOW else NextBatch.LATER
        VisualScanStop.HELD -> NextBatch.LATER
        VisualScanStop.NOTHING_CLAIMED -> if (stillQueued) NextBatch.LATER else NextBatch.NONE
    }

/** Faces and visual vectors progress independently; the more urgent one wins. */
internal fun combineNextBatch(faces: NextBatch, visual: NextBatch): NextBatch = when {
    faces == NextBatch.NOW || visual == NextBatch.NOW -> NextBatch.NOW
    faces == NextBatch.LATER || visual == NextBatch.LATER -> NextBatch.LATER
    else -> NextBatch.NONE
}

/**
 * The app-side owner (lane I) of native face discovery, #433. Holds the only
 * opt-in, which lives in this process and is never persisted: after a restart
 * or a total photo-access loss the user must press "Discover faces" again, and
 * nothing scans on boot or app launch. Each catalogue publication gets a fresh,
 * single-use permission epoch; the store hides every older one.
 *
 * Batches: the worker scans at most 8 photos or 2 s, then [Session.afterBatch]
 * publishes clusters on [nl.atlas.gallery.featurepersistence.ClusterPublicationCadence]
 * (scanFinished when the queue drains) and queues the next batch while the run
 * is still opted in, unpaused and granted. The catalogue is published newest
 * first and the scan claims newest first (#508); a library above
 * [maxCatalogPhotos] scans its newest [maxCatalogPhotos] photos.
 *
 * Every blocking method runs on an IO thread, never on main.
 */
internal class PeopleDiscoveryHost(
    private val store: FaceIndexStore,
    private val photoGrantCurrent: () -> Boolean,
    private val inferenceFactory: () -> OnDeviceFaceLocator,
    private val readerFor: (FaceAuthorizedMediaDirectory<FaceVisibleMedia>) -> FaceFrameReader,
    private val power: () -> PeoplePowerState,
    private val scheduler: PeopleScanScheduling,
    private val detectorVersion: String = YuNetModel.DETECTOR_VERSION,
    private val maxCatalogPhotos: Int = MAX_CATALOG_PHOTOS,
    /** Review face crops (#438); none (neutral icons) unless the app supplies a decoder. */
    private val faceCropDecoder: FaceCropDecoder = FaceCropDecoder { _, _ -> null },
    /** VS-S1c visual search index; null leaves the opt-in unavailable. */
    private val visualStore: VisualIndexStore? = null,
    /** Opened on the worker thread, once per scan run (open re-hashes 103 MB). */
    private val visualEmbedderFactory: () -> ImageEmbedder = {
        throw IllegalStateException("No image embedder installed")
    },
    /** Decodes an authorised image; throws SecurityException when it is not. */
    private val visualDecoderFor:
        (FaceAuthorizedMediaDirectory<FaceVisibleMedia>) -> (VisualMedia) -> Bitmap? =
        { { null } },
    /**
     * VS-V2: samples an authorised video's VS-V1a keyframes; throws
     * SecurityException when it is not authorised. Null: videos stay out of
     * the visual index (photos only, as in VS-S1c).
     */
    private val visualVideoFramesFor:
        ((FaceAuthorizedMediaDirectory<FaceVisibleMedia>) -> (VisualMedia) ->
            VisualVideoFrames<Bitmap>)? = null,
    private val visualVideoBudget: VisualVideoBudget = VisualVideoBudget(),
    /** TAGS-1 (#732): automatic tags from the stored vectors; null leaves tagging off. */
    private val visualTags: VisualTagHook? = null,
    private val visualModelVersion: String = SiglipModel.MODEL_VERSION,
    private val visualDimension: Int = SiglipModel.DIMENSION,
    /** Deletes the joined model copy in no-backup storage; true when gone. */
    private val deleteVisualModelCopy: () -> Boolean = { true },
    private val visualModelCopyExists: () -> Boolean = { false },
    private val clockElapsedMs: () -> Long = { SystemClock.elapsedRealtime() },
    /** Cluster publication hook (#508 review): the store's; tests inject failures. */
    private val publishClusters: (epoch: String, scanFinished: Boolean) -> Boolean =
        store::publishClustersIfDue,
    /**
     * #543: the user's "Discover faces" choice (and pause), kept across
     * process restarts in app-private storage. Never a permission: a restored
     * choice still waits for the first current gallery publication and a
     * fresh epoch. In memory only unless the app supplies storage.
     */
    private val optInMemory: PeopleOptInMemory = PeopleOptInMemory.NONE,
    /**
     * #31: the live Android photo grant as a token, or null when it may not
     * carry a published catalogue across a publication: no access, or
     * selected-photos access, whose set can change without the token
     * changing. Equal non-null tokens let the last catalogue stay readable
     * (also after a process restart) while the next one stages. Null (the
     * default) keeps the strict behaviour: every publication restages blind.
     */
    private val photoGrantToken: () -> String? = { null },
    /**
     * #75 test seam: runs right after a publication made a carried catalogue
     * served and before its people are regrouped, so a test can read status
     * in exactly that window. The app passes nothing.
     */
    private val onCarried: () -> Unit = {},
    /** PRIV-3 (#1238): invoked when [revoke] clears People (opt-out or photo-grant loss). */
    private val onRevoked: () -> Unit = {},
    /** #1756: the role and associations of each named person. In memory only unless the app supplies its file. */
    val personGroups: PersonGroupHolder = PersonGroupHolder(null),
    /** PEOPLE-GROUPS-2 (#2548): the suggested associations the owner said no to. */
    private val declinedAssociations: DeclinedAssociations = DeclinedAssociations(null),
    /** STORY-4 (#2555): who, among other things, is left out of Stories; it follows a merge as the roles do. */
    val storyChoices: StoryChoicesHolder = StoryChoicesHolder(null)
) {
    companion object {
        /**
         * #508: newest photos face discovery covers. Measured at 300k photos
         * in FaceIndexStoreScaleAndroidTest; 400k photos plus the video
         * budget fit the store's 500k catalogue.
         */
        const val MAX_CATALOG_PHOTOS = 400_000
        /** Queued visual items a step offers the store, which claims at most eight (#482). */
        const val VISUAL_WINDOW = 64
        /**
         * #508 review: delayed retries of a failed publication after the photo
         * queue drained, in a row. Past it the run stops retrying; the next
         * gallery publication or start runs it again.
         */
        const val MAX_PUBLICATION_RETRIES = 3
        /** #580: parts of [FaceIndexStore.MAX_PUBLICATION_FACES] one regroup runs at once. */
        const val MAX_REGROUP_PARTS = 64
        /**
         * #1546: how long a gallery publication itself keeps placing parts of
         * a regroup. Each part commits on its own and People serves the last
         * one, so the rest can follow in the scan worker's bounded runs
         * instead of holding the publication (and Settings, Swap person and
         * the 10-minute WorkManager window) for a whole 263k-face regroup.
         */
        const val REGROUP_BUDGET_MS = 45_000L
        private const val COMPANY_GOOD_MS = 10 * 60_000L
        /** #703: scope moves one read may follow (each is a committed successor). */
        const val VISUAL_READ_ATTEMPTS = 4

        @Volatile private var app: PeopleDiscoveryHost? = null

        fun forApp(context: Context): PeopleDiscoveryHost = app ?: synchronized(this) {
            app ?: create(context.applicationContext).also { app = it }
        }

        /**
         * #600: an instrumented test installs a host over synthetic media
         * before MainActivity starts, so the real Activity drives it; null
         * lets the next [forApp] build the app's own again. App code never calls it.
         */
        @androidx.annotation.VisibleForTesting
        internal fun replaceAppForTest(host: PeopleDiscoveryHost?) {
            synchronized(this) { app = host }
        }

        private fun create(context: Context): PeopleDiscoveryHost = PeopleDiscoveryHost(
            optInMemory = PeopleOptInMemory.preferences(context),
            photoGrantToken = { galleryPhotoGrantToken(context) },
            personGroups = PersonGroupHolder(PersonGroupFileStore.inFilesDir(context.filesDir)) { what, error ->
                Log.e("PeopleDiscoveryHost", what, error) },
            declinedAssociations = DeclinedAssociations.inFilesDir(context.filesDir) { what, error ->
                Log.w("PeopleDiscoveryHost", what, error) },
            storyChoices = StoryChoicesHolder(StoryChoicesFile.inFilesDir(context.filesDir)) { what, error ->
                Log.e("PeopleDiscoveryHost", what, error) },
            store = FaceIndexStore(context),
            photoGrantCurrent = { readGalleryMediaGrant(context).let { it.images || it.selected } },
            inferenceFactory = {
                FaceEmbeddingPipeline.forOnnx(
                    OnnxFaceDetector.fromAssets(context.assets),
                    OnnxFaceEmbedder.fromAssets(context.assets))
            },
            readerFor = { directory ->
                // VS-V1b: videos are scanned through bounded VS-V1a keyframes.
                AndroidMediaFaceFrameReader(context.contentResolver,
                    { android.net.Uri.parse(directory.authorizedUri(it)) },
                    videos = AuthorizedVideoFrames(VideoKeyframeSampler(context),
                        directory::authorizedSource))
            },
            power = { devicePower(context) },
            faceCropDecoder = MediaStoreFaceCropDecoder(context.contentResolver),
            visualStore = VisualIndexStore(context),
            visualTags = VisualTagHook.forApp(context),
            visualEmbedderFactory = {
                // #2613: verified once, then opened again when another number of threads is tried.
                val file = SiglipImageEmbedder.modelFile(context)
                TunedImageEmbedder(SceneModelThreads.shared) { threads, ran ->
                    SiglipImageEmbedder.fromModelFile(file, threads, ran) }
            },
            visualDecoderFor = { directory ->
                { media ->
                    // Same gate as faces: only a URI the live grant resolves.
                    val uri = directory.authorizedUri(FaceMediaKey(media.key, media.revision))
                    SiglipImageEmbedder.decodeOriented(ImageDecoder.createSource(
                        context.contentResolver, android.net.Uri.parse(uri)))
                }
            },
            visualVideoFramesFor = { directory ->
                val sampler = VideoKeyframeSampler(context)
                val sample: (VisualMedia) -> VisualVideoFrames<Bitmap> =
                    { media -> sampleVisualVideo(sampler, directory::authorizedSource, media) }
                sample
            },
            deleteVisualModelCopy = { SiglipImageEmbedder.deleteModelCopy(context) },
            visualModelCopyExists = {
                java.io.File(context.noBackupFilesDir, SiglipImageEmbedder.MODEL_DIR).exists()
            },
            scheduler = object : PeopleScanScheduling {
                override fun start() {
                    PeopleScanWorkScheduler.enqueueAfterVerifiedOptIn(context)
                    PeopleScanWorkScheduler.enqueueRearm(context)
                }
                override fun disarm() = PeopleScanWorkScheduler.cancelRearm(context)
                override fun next() = PeopleScanWorkScheduler.enqueueNextBatch(context)
                override fun later() = PeopleScanWorkScheduler.enqueueNextBatch(context, delayed = true)
                override fun cancel() = PeopleScanWorkScheduler.cancel(context)
                override fun enqueueManual() = ManualPeopleScanScheduler.enqueue(context)
                override fun cancelManual() {
                    ManualPeopleScanScheduler.cancel(context)
                    ManualPeopleScanWorker.clearNotification(context)
                }
            },
            onRevoked = {
                val report = PrivateWorkFileSweep.purgeAvatars(context.cacheDir)
                Log.i("ATLAS_PRIV3", "revoke avatar purge deleted=${report.deleted} retained=${report.retained} failures=${report.failures}")
            }
        )

        private fun devicePower(context: Context): PeoplePowerState {
            val battery = context.registerReceiver(null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            val percent = if (level >= 0 && scale > 0) level * 100 / scale else 0
            return PeoplePowerState(
                charging = plugged,
                batteryNotLow = plugged || percent > 15,
                storageNotLow = context.filesDir.usableSpace > 512L * 1024 * 1024,
                batteryPercent = if (level >= 0 && scale > 0) percent else null,
                thermalStatus = (context.getSystemService(Context.POWER_SERVICE)
                    as? android.os.PowerManager)?.currentThermalStatus
            )
        }
    }

    private class Scope(
        val epoch: String,
        val galleryGrant: String,
        val directory: FaceAuthorizedMediaDirectory<FaceVisibleMedia>,
        /** The same list the directory holds, for a later visual publication. */
        val inventory: List<FaceVisibleMedia>,
        val provenance: FaceCatalogPublication?
    )

    /**
     * #1211: the media list a catalogue in one of the stores was made from,
     * while this process knows it, so the next publication can write only what
     * changed since. A hint, never authority: the store compares [epoch] with
     * its own readable epoch, and refuses when anything else happened to it.
     * Set and cleared under [lock] with the scope it belongs to, so opting out
     * lets go of the list at once.
     */
    private class Catalogued(
        val epoch: String,
        val inventory: List<FaceVisibleMedia>,
        /** The face directory of [inventory]; null for the visual catalogue. */
        val directory: FaceAuthorizedMediaDirectory<FaceVisibleMedia>? = null
    )
    @Volatile private var catalogued: Catalogued? = null
    @Volatile private var visualCatalogued: Catalogued? = null

    /**
     * A visual catalogue published for one face scope, under its own epoch.
     * [queue] is what its steps still have to do (#2608); a revived scope
     * reads it from the store again.
     * Staging behind the readable face catalogue holds the worker.
     */
    private class VisualScope(
        val faceEpoch: String,
        val epoch: String,
        /** #631: photos left out because Android gives them no fixed ID. */
        val leftOutPhotos: Int = 0,
        val staging: Boolean = false
    ) {
        val queue = VisualQueue()
    }

    private data class Snapshot(
        val optedIn: Boolean, val paused: Boolean, val scope: Scope?, val failure: String?
    )

    private data class PeoplePublicationObservation(
        val epoch: String, val timestampMs: Long, val durationMs: Long, val way: String?
    )
    @Volatile private var lastPublicationObservation: PeoplePublicationObservation? = null

    /** Failed publications in a row after a drained queue (#508 review). */
    private val publicationFailures = java.util.concurrent.atomic.AtomicInteger()
    private val lock = Any()
    private var optedIn = false
    private var pausedByUser = false
    @Volatile private var manualForegroundActive = false
    @Volatile private var manualStopping = false
    @Volatile private var manualNotificationDenied = false
    @Volatile private var manualForegroundError: String? = null
    @Volatile private var foregroundVisible = false
    private var manualGeneration = 0L
    @Volatile private var lastManualWait: String? = null
    private var scope: Scope? = null
    private var failure: String? = null
    private var failedGrant: String? = null
    init {
        // #543: re-arm a choice the user made before this process started.
        optInMemory.load()?.let { optedIn = true; pausedByUser = it.paused }
    }
    /** Epoch the store may serve right now; any change holds old engines. */
    @Volatile private var liveEpoch: String? = null
    /**
     * #31: a publication staging behind a still-readable [liveEpoch]. The scan
     * worker holds while it is set; reads keep serving [liveEpoch].
     */
    @Volatile private var stagingEpoch: String? = null
    /**
     * #684: the epoch the last staged-behind publication replaced. A status
     * read that took its scope just before that swap reads this epoch after
     * the store moved on; see [restageReadGap].
     */
    @Volatile private var restagedFrom: String? = null
    /**
     * #699: the identity-review snapshot last served for the live epoch, and
     * the one a staged-behind swap kept for [restagedFrom]. Reads only: a
     * command built on it fails the store's own epoch check.
     */
    private val keptServed = KeptReview()
    private var servedReview: LiveReview? by keptServed
    private val keptRestaged = KeptReview()
    private var restagedReview: LiveReview? by keptRestaged
    /** True only while a scan batch is actually publishing groups for this epoch. */
    @Volatile private var groupingEpoch: String? = null
    /** Real granted worker-session window, never inferred from queued rows. */
    @Volatile private var scanBatchEpoch: String? = null
    private var inference: OnDeviceFaceLocator? = null
    private val reviewGeneration = AtomicLong()

    // The user's separate opt-in survives host/process recreation. Stored choice
    // is never authorization: every read and publication still checks live grant.
    private var visualOptedIn = optedIn && optInMemory.loadVisual()
    private var visualFailure: String? = null
    /** Rows or the model copy may remain after an opt-out without delete. */
    private var visualDataKept = false
    @Volatile private var visualScope: VisualScope? = null
    /**
     * #699: the visual catalogue [publishVisual] is committing. The store
     * serves it from its commit on, [visualScope] follows a moment later;
     * a read in between finds the old epoch already gone.
     */
    @Volatile private var committingVisual: VisualScope? = null
    private val embedderLock = Any()
    private var visualEmbedder: ImageEmbedder? = null
    // PERF (#119): room for a People screen of portraits plus the Same person?
    // pair on screen and the next one (crops are at most 192 px, ~150 KB).
    private val faceCrops = FaceCropCache<Bitmap>(FACE_CROP_CACHE_ENTRIES)
    private val largeFaceCrops = FaceCropCache<Bitmap>(LARGE_FACE_CROP_CACHE_ENTRIES)
    private val largeFaceCropLock = Any()
    /** #170: which faces stand for a group where only a few fit. */
    internal val shownFaces = PeopleShownFaces(store, ::scopeCurrent) { hiddenInput.keys }
    /** #1221: the number at Same person? on People; kept while another page is open. */
    internal val samePersonCount = SamePersonCount()

    private class LiveHome(
        val state: PeopleHomeSummary, val storeGeneration: String,
        val hidden: HiddenInput
    )

    /** What People was told about hidden media, in one piece; [generation] is what [keys] was computed from. */
    private class HiddenInput(val keys: Set<String>?, val generation: Any?)
    @Volatile private var liveHome: LiveHome? = null
    /** #2157: set by a quality-only write after [liveHome] was built; guarded by [reviewLock]. */
    private var homeCoversStaleSinceMs: Long? = null
    /** #2157: aggregate counts and times of People reads (numbers only). */
    internal val readStats = PeopleReadStats()
    /** #2192: per-model visual indexing throughput for diagnostics v2 (aggregate numbers only). */
    internal val visualThroughput = VisualIndexThroughput()
    /** #2192: live visual opt-in state for diagnostics capture when UI status is absent. */
    internal fun isVisualOptedIn(): Boolean = synchronized(lock) { visualOptedIn }
    /**
     * HIDE-1 (#585): canonical face-index keys of hidden media. People home
     * counts and covers skip them; the index itself keeps its full inventory.
     * Null means "not read yet": People home stays unreadable rather than
     * showing a hidden photo's face.
     */
    @Volatile private var hiddenInput = HiddenInput(emptySet(), null)

    /**
     * [generation] identifies what [keys] was computed from; statuses carry it back.
     * Called on the main thread for every published library, so it takes no lock: reads of the
     * index hold [reviewLock] for seconds, and Atlas stopped responding while it waited (#2350).
     * A home read under a replaced input is not shown: every reader compares [LiveHome.hidden].
     */
    fun setHiddenMedia(keys: Set<String>?, generation: Any? = null) {
        val now = hiddenInput
        if (generation === now.generation && keys == now.keys) return
        hiddenInput = HiddenInput(keys, generation)
        changed()
    }
    private val reviewLock = Any()
    private val keptLive = KeptReview()
    private var liveReview: LiveReview? by keptLive
    private val reviews = listOf(keptLive, keptServed, keptRestaged)
    /** True while this host keeps a review in memory; [reviewUsedAt] is when something last asked for it. */
    private val reviewHeld = MutableStateFlow(false)
    @Volatile private var reviewUsedAt = 0L
    private operator fun KeptReview.getValue(host: Any?, property: KProperty<*>): LiveReview? = review
    private operator fun KeptReview.setValue(host: Any?, property: KProperty<*>, value: LiveReview?) {
        review = value
        if (value != null) reviewUsedAt = clockElapsedMs()
        notePeopleHeld()
    }
    /** #2349: for a crash record, after every change of a review this host holds. */
    private fun notePeopleHeld() = reviews.firstNotNullOfOrNull { it.held }?.state.let {
        reviewHeld.value = it != null
        PeopleHeld.note(it?.clusters?.faceCount ?: 0, it?.undoHistory?.size ?: 0)
    }
    /** #447: [changes] when [currentReview] last served [liveReview] as current. Under [reviewLock]. */
    private var reviewServedAt = -1L
    private val _changes = MutableStateFlow(0L)

    /** Bumped after every state change and every batch; Compose rereads [status]. */
    val changes: StateFlow<Long> get() = _changes
    private fun changed() = _changes.update { it + 1 }

    private val provider = PeopleScanRuntimeProvider { acquire() }

    /**
     * #658: one catalogue publication at a time. Each publication starts its
     * own store snapshot, which wipes any other one still staging; two at once
     * (an Activity recreate, "Discover faces" racing the next refresh) made
     * the earlier one fail its next stage write and turned discovery off.
     */
    private val publishLock = Any()

    /** The grant of the gallery list asked for last ([onGalleryPublication]). */
    @Volatile private var askedGrant: String? = null

    /** A stored choice is safe to expose as status, not as permission to read faces. */
    fun hasSavedScanOptIn(): Boolean = synchronized(lock) { optedIn }
    fun hasSavedVisualOptIn(): Boolean = synchronized(lock) { visualOptedIn }

    /** The token to pass as PeopleHomeScreen's currentPermissionEpoch. */
    fun displayEpoch(galleryGrant: String?): String? = synchronized(lock) {
        scope?.takeIf { it.galleryGrant == galleryGrant && optedIn }?.epoch
            ?: galleryGrant?.let { "atlas-people-gallery:$it" }
    }

    /**
     * PRIV-3 (#1238): current live People epoch for avatar cache retention, or null when People
     * is off, revoked, or no face publication is live for [galleryGrant]. Never returns the
     * placeholder gallery-grant token from [displayEpoch].
     */
    fun publishedAvatarEpoch(galleryGrant: String?): String? =
        if (galleryGrant == null) null else synchronized(lock) {
            scope?.takeIf { optedIn && it.galleryGrant == galleryGrant && liveEpoch == it.epoch }?.epoch
        }

    /** #31: true while a readable catalogue already serves [galleryGrant]. */
    fun serves(galleryGrant: String?): Boolean = galleryGrant != null && synchronized(lock) {
        scope?.let { it.galleryGrant == galleryGrant && liveEpoch == it.epoch } == true
    }

    /**
     * #684: true when [displayEpoch] is the catalogue a staged-behind restage
     * keeps readable, or the one it has just replaced. A People read for it
     * that finds no people met the store already serving the new epoch (the
     * commit lands before the host swaps), so the screen keeps what it shows.
     * Only for an opted-in run with no failure and the photo grant current.
     */
    fun restageReadGap(displayEpoch: String?): Boolean {
        if (displayEpoch == null) return false
        val live = liveEpoch ?: return false
        val gap = (stagingEpoch != null && displayEpoch == live) || displayEpoch == restagedFrom
        return gap && synchronized(lock) { optedIn && failure == null } && photoGrantCurrent()
    }

    /**
     * #699: [epoch] is the catalogue a staged-behind restage has committed in
     * the store while the host still builds its directory (the store commits
     * before the swap). Its People reads are already authorized by that
     * publication's inventory under the unchanged full grant, so they are
     * served instead of reading as empty for that one step.
     */
    private fun committedBehind(epoch: String): Boolean =
        stagingEpoch == epoch && liveEpoch != null && restageReadGap(liveEpoch) &&
            try { store.activeEpoch() == epoch } catch (_: SQLException) { false }

    /**
     * PEOPLE-OPEN-1 (#1805): People may show its last frame again while a
     * restage publishes. Only for an opted-in run with no failure and the
     * photo grant current; the face epoch itself changes with every publication.
     */
    fun retainsPeopleDisplay(): Boolean =
        synchronized(lock) { optedIn && failure == null } && photoGrantCurrent()

    /** Moves when photo access is lost or People is turned off. */
    private val accessEnded = AtomicLong()

    /**
     * What an open page may keep, such as a typed name, belongs to this: the same value as long
     * as the photo access is the same, and null without it. [galleryGrant] is not that value: it
     * counts library publications, so one new photo moves it. With hand-picked photos Android
     * reports the same access after another choice, so there every publication is its own
     * (as [detailsAccessHolds] decides). Never permission to read or write: that stays [scopeCurrent].
     */
    fun photoAccess(galleryGrant: String?): String? =
        if (galleryGrant == null || !photoGrantCurrent()) null
        else "${accessEnded.get()}|" + (photoGrantToken()?.let { "full:$it" } ?: "picked:$galleryGrant")

    /** True while [epoch] is the live, granted scope of an opted-in run. */
    fun scopeCurrent(epoch: String): Boolean =
        liveEpoch == epoch && synchronized(lock) { optedIn } && photoGrantCurrent()

    /**
     * HUB-1C: a Skip key must outlive a random face-publication epoch.
     * Full-library grants have a stable, permission-derived token across
     * publications and relaunches. Selected-photos grants have no equally
     * trustworthy stable token: keep their Skip suppression epoch-local
     * rather than risk carrying it into a changed, narrower selection.
     * Never return a scope for a stale or unauthorized publication.
     */
    fun stableSamePersonSkipScope(epoch: String): String? {
        if (!scopeCurrent(epoch) || synchronized(lock) { scope?.epoch != epoch }) return null
        return photoGrantToken()?.let { "full-photo-grant:$it" } ?: epoch
    }

    @Volatile private var manualWorkerRunningToken: Long? = null

    /**
     * LIFE-2 (#1794): tracks whether Atlas's Activity is currently RESUMED.
     * Leaving Atlas (ON_PAUSE/ON_STOP, share sheet, trash prompt, Home) no
     * longer cancels a user-started foreground Scan now worker.
     */
    fun setForegroundVisible(visible: Boolean) {
        if (foregroundVisible == visible) return
        foregroundVisible = visible
    }

    fun beginManualForeground(galleryGrant: String, inventory: List<FaceVisibleMedia>): Long? {
        if (!photoGrantCurrent()) return null
        val existing = synchronized(lock) {
            optedIn && scope?.galleryGrant == galleryGrant && liveEpoch == scope?.epoch
        }
        if (!existing) start(galleryGrant, inventory)
        else if (synchronized(lock) { pausedByUser }) resume()
        if (!photoGrantCurrent()) return null
        val sensorState = power()
        val initialWait = ManualFaceScanGuard(sensorState.batteryPercent,
            sensorState.thermalStatus, foreground = true).holdReason()
        if (initialWait != null) {
            lastManualWait = initialWait
            changed()
            return null
        }
        val token = synchronized(lock) {
            if (!optedIn || pausedByUser || scope?.galleryGrant != galleryGrant ||
                liveEpoch != scope?.epoch) null
            else {
                manualGeneration++
                manualForegroundActive = true
                manualStopping = false
                manualWorkerRunningToken = null
                manualForegroundError = null
                lastManualWait = null
                manualGeneration
            }
        }
        if (token != null) {
            // Existing charging-only work must not race manual batches.
            scheduler.cancel()
            PeopleScanWorkRuntime.installForOptedInHost(provider)
            changed()
        }
        return token
    }

    /** Starts manual foreground scanning and schedules its expedited WorkManager worker. */
    fun startManualForegroundScan(
        galleryGrant: String,
        inventory: List<FaceVisibleMedia>,
        notificationsEnabled: Boolean
    ): Long? {
        val token = beginManualForeground(galleryGrant, inventory) ?: return null
        manualNotificationDenied = !notificationsEnabled
        scheduler.enqueueManual()
        changed()
        return token
    }

    internal fun activeManualToken(): Long? = synchronized(lock) {
        if (manualForegroundActive && !manualStopping) manualGeneration else null
    }

    internal fun markManualWorkerRunning(token: Long) {
        synchronized(lock) {
            if (manualForegroundActive && manualGeneration == token) {
                manualWorkerRunningToken = token
            }
        }
    }

    /**
     * Ordinary process death recovery for [ManualPeopleScanWorker]: only resumes
     * after live opt-in, photo grant, scope, battery and thermal checks all pass.
     */
    internal fun resumeManualAfterProcessDeath(): Long? {
        if (!photoGrantCurrent()) return null
        val sensorState = power()
        val wait = ManualFaceScanGuard(sensorState.batteryPercent,
            sensorState.thermalStatus, foreground = true).holdReason()
        if (wait != null) {
            lastManualWait = wait
            changed()
            return null
        }
        val token = synchronized(lock) {
            if (!optedIn || pausedByUser || scope == null || liveEpoch != scope?.epoch || stagingEpoch != null) null
            else {
                manualGeneration++
                manualForegroundActive = true
                manualStopping = false
                manualWorkerRunningToken = manualGeneration
                manualForegroundError = null
                lastManualWait = null
                manualGeneration
            }
        }
        if (token != null) {
            scheduler.cancel()
            PeopleScanWorkRuntime.installForOptedInHost(provider)
            changed()
        }
        return token
    }

    fun manualScanActive(token: Long): Boolean = synchronized(lock) {
        manualForegroundActive && manualGeneration == token
    }

    internal fun isManualStopRequested(token: Long): Boolean = synchronized(lock) {
        manualStopping || !manualForegroundActive || manualGeneration != token
    }

    fun requestStopManualScan() {
        val workerRunning = synchronized(lock) {
            if (!manualForegroundActive) return
            manualStopping = true
            manualWorkerRunningToken == manualGeneration
        }
        changed()
        scheduler.cancelManual()
        if (!workerRunning) {
            // Cancelled before WorkManager entered doWork(): finalize immediately.
            stopManualForeground(note = null)
        }
    }

    internal fun setManualForegroundDiagnostic(notificationsEnabled: Boolean, foregroundError: String?) {
        val updated = synchronized(lock) {
            val nextDenied = !notificationsEnabled
            val nextError = foregroundError ?: manualForegroundError
            val changed = manualNotificationDenied != nextDenied || manualForegroundError != nextError
            manualNotificationDenied = nextDenied
            manualForegroundError = nextError
            changed
        }
        if (updated) changed()
    }

    internal fun manualScanProgress(): ManualScanNotificationState {
        val stopping = manualStopping
        val scoped = synchronized(lock) { scope } ?: return ManualScanNotificationState(
            preparing = !stopping, stopping = stopping
        )
        if (liveEpoch != scoped.epoch) {
            return ManualScanNotificationState(preparing = !stopping, stopping = stopping)
        }
        val progress = try {
            store.progress(scoped.epoch)
        } catch (error: SQLException) {
            Log.w(PEOPLE_DETAILS_TAG, "Manual scan progress query failed", error)
            null
        }
            ?: return ManualScanNotificationState(preparing = !stopping, stopping = stopping)
        val total = progress.pending + progress.running + progress.processed + progress.failed
        val done = progress.processed + progress.failed
        return ManualScanNotificationState(
            processed = done,
            total = total,
            preparing = total <= 0 && !stopping,
            stopping = stopping
        )
    }

    fun manualHoldReason(token: Long): String? {
        if (!manualScanActive(token)) return null
        if (!photoGrantCurrent()) return "Waiting for access to your photos"
        val state = power()
        return ManualFaceScanGuard(state.batteryPercent, state.thermalStatus,
            foreground = true).holdReason()
    }

    fun stopManualForeground(token: Long? = null, note: String? = null) {
        val cancelWorker = token == null
        val stopped = synchronized(lock) {
            if (token != null && token != manualGeneration) return@synchronized false
            if (!manualForegroundActive) return@synchronized false
            manualForegroundActive = false
            manualStopping = false
            manualWorkerRunningToken = null
            manualNotificationDenied = false
            manualForegroundError = null
            if (note != null) lastManualWait = note
            true
        }
        if (cancelWorker) scheduler.cancelManual()
        if (!stopped) return
        // Only current opt-in and scope can re-arm the charging-constrained job.
        val resumeBackground = synchronized(lock) {
            optedIn && !pausedByUser && scope != null &&
                liveEpoch == scope?.epoch && stagingEpoch == null
        }
        if (resumeBackground && photoGrantCurrent()) {
            PeopleScanWorkRuntime.installForOptedInHost(provider)
            scheduler.start()
        }
        changed()
    }

    /** The user's explicit "Discover faces". Blocking; IO only. */
    fun start(galleryGrant: String, inventory: List<FaceVisibleMedia>) {
        if (!photoGrantCurrent()) return
        synchronized(lock) {
            optedIn = true
            pausedByUser = false
            failure = null
        }
        optInMemory.save(PeopleOptIn(paused = false))
        try {
            if (synchronized(lock) { inference } == null) {
                val built = inferenceFactory()
                synchronized(lock) { inference = built }
            }
        } catch (e: RuntimeException) {
            Log.e("ATLAS_FACE", "Face model not loaded", e)
            fail("Atlas couldn't load what it needs to find faces.",
                galleryGrant)
            return
        }
        if (synchronized(publishLock) { publish(galleryGrant, inventory) }) {
            PeopleScanWorkRuntime.installForOptedInHost(provider)
            scheduler.start()
        }
        changed()
    }

    fun pause() {
        synchronized(lock) { pausedByUser = true }
        stopManualForeground()
        synchronized(lock) { if (!optedIn) return; pausedByUser = true }
        optInMemory.save(PeopleOptIn(paused = true))
        scheduler.cancel()
        scheduler.disarm()
        changed()
    }

    fun resume() {
        val ok = synchronized(lock) {
            (optedIn && scope != null && liveEpoch == scope?.epoch).also {
                if (it) pausedByUser = false
            }
        }
        if (ok) optInMemory.save(PeopleOptIn(paused = false))
        if (ok && photoGrantCurrent()) {
            PeopleScanWorkRuntime.installForOptedInHost(provider)
            scheduler.start()
        }
        changed()
    }

    /**
     * Photo access lost or the user turned discovery off: stop the worker,
     * refuse new sessions and hide every observation in the same store call.
     * Keeps the private index for reconciliation; never touches imported People.
     */
    fun revoke() {
        accessEnded.incrementAndGet()
        synchronized(lock) { optedIn = false }
        stopManualForeground()
        synchronized(lock) {
            catalogued = null
            optedIn = false
            pausedByUser = false
            scope = null
            liveEpoch = null
            stagingEpoch = null
            restagedFrom = null
            restagedReview = null
            servedReview = null
        }
        // Explicit off or real loss of photo access: the next start is a new opt-in.
        optInMemory.save(null)
        optInMemory.savePublished(null)
        optInMemory.savePublishedVisual(null)
        liveReview = null
        liveHome = null
        faceCrops.clear()
        largeFaceCrops.clear()
        shownFaces.clear()
        PeopleScanWorkRuntime.clear()
        scheduler.cancel()
        scheduler.disarm()
        store.invalidatePermissionScope()
        stopVisual(keepOptIn = false)
        try { onRevoked() } catch (e: Exception) {
            Log.w("ATLAS_PRIV3", "onRevoked avatar purge failed", e)
        }
        changed()
    }

    /**
     * Stops the visual stage now: hides the visual scope, fences every lease
     * (store invalidation) and closes the run's embedder. A running step then
     * holds; nothing it computed can be published.
     */
    private fun stopVisual(keepOptIn: Boolean) {
        synchronized(lock) {
            if (!keepOptIn) {
                if (visualOptedIn) visualDataKept = true
                visualOptedIn = false
            }
        }
        if (!keepOptIn) optInMemory.saveVisual(false)
        optInMemory.savePublishedVisual(null)
        visualScope = null
        synchronized(lock) { visualCatalogued = null }
        try { visualStore?.invalidatePermissionScope() } catch (_: SQLException) { }
        closeEmbedder()
    }

    private fun closeEmbedder() {
        val open = synchronized(embedderLock) { visualEmbedder.also { visualEmbedder = null } }
        try { open?.close() } catch (_: RuntimeException) { }
    }

    /**
     * The user's "Visual search index" switch. On: publishes the visual
     * catalogue for the live face scope and starts the worker if the run is
     * not paused; refused (false) without a started face run. Off: stops the
     * stage at once; [deleteData] also deletes the visual index and the
     * joined model copy (about 103 MB). Blocking; IO only.
     */
    fun setVisualIndex(enabled: Boolean, deleteData: Boolean = false): Boolean {
        val store = visualStore ?: return false
        if (!enabled) {
            stopVisual(keepOptIn = false)
            if (deleteData) deleteVisualData(store)
            changed()
            return true
        }
        val s = synchronized(lock) {
            if (!optedIn) return false
            visualOptedIn = true
            visualFailure = null
            scope?.takeIf { liveEpoch == it.epoch }
        }
        // Commit before the potentially long catalogue stage. If it cannot
        // run now, the next authorised publication can recover the choice.
        optInMemory.saveVisual(true)
        val published = s != null && photoGrantCurrent() &&
            (visualScope?.faceEpoch == s.epoch || publishVisual(s.epoch, s.inventory))
        if (published && !synchronized(lock) { pausedByUser }) {
            PeopleScanWorkRuntime.installForOptedInHost(provider)
            scheduler.start()
        }
        changed()
        return true
    }

    /** Opt-out cleanup: the index rows and the joined model copy. Blocking; IO only. */
    fun deleteVisualIndex() {
        val store = visualStore ?: return
        if (synchronized(lock) { visualOptedIn }) return
        deleteVisualData(store)
        changed()
    }

    private fun deleteVisualData(store: VisualIndexStore) {
        closeEmbedder()
        val rows = try { store.deleteIndex(); true } catch (_: SQLException) { false }
        visualTags?.deleteAll()
        val model = try { deleteVisualModelCopy() } catch (_: RuntimeException) { false }
        synchronized(lock) { visualDataKept = !(rows && model) }
    }

    /**
     * Publishes the visual catalogue (the face keys and revisions of photos
     * and, with a video sampler, of up to [VisualVideoBudget.MAX_CATALOG_VIDEOS]
     * complete videos in inventory order; later videos are deferred) under a
     * fresh single-use epoch for [faceEpoch]. Unchanged items keep their
     * vectors, moments and skips; changed ones are queued again.
     *
     * #631: a photo without a fixed MediaStore volume and ID is left out and
     * counted, exactly as face discovery omits it ([FaceCatalogAdmission]);
     * it never switches the index off for every other photo.
     */
    private fun visualCatalogueSalt(): String =
        "${visualModelVersion}|${visualDimension}|${visualVideoFramesFor != null}|" +
            VisualVideoBudget.MAX_CATALOG_VIDEOS.toString()

    /** Only a carried face scope under the same full grant can revive visual reads. */
    private fun reviveVisual(faceEpoch: String, token: String,
                             inventory: List<FaceVisibleMedia>): Boolean {
        val store = visualStore ?: return false
        if (!synchronized(lock) { visualOptedIn } || !scopeCurrent(faceEpoch) ||
            photoGrantToken() != token) return false
        val saved = optInMemory.loadPublishedVisual() ?: return false
        if (saved.faceEpoch != faceEpoch || saved.grant != token ||
            saved.inventory != faceInventoryDigest(inventory, visualCatalogueSalt())) return false
        val revived = visualScope?.takeIf {
            it.faceEpoch == faceEpoch && it.epoch == saved.epoch && !it.staging
        }?.epoch ?: try { store.reviveDormantEpoch(visualModelVersion, visualDimension) }
            catch (_: SQLException) { null }
        if (revived != saved.epoch || !scopeCurrent(faceEpoch) || photoGrantToken() != token) {
            if (revived != null) try { store.invalidateSnapshotIfCurrent(revived) }
                catch (_: SQLException) { }
            optInMemory.savePublishedVisual(null)
            return false
        }
        visualScope = VisualScope(faceEpoch, revived, saved.leftOutPhotos)
        rememberVisual(Catalogued(revived, inventory))
        return true
    }

    /** Not after an opt-out: [stopVisual] already let go of the list. */
    private fun rememberVisual(value: Catalogued) = synchronized(lock) {
        if (optedIn && visualOptedIn) visualCatalogued = value
    }

    /**
     * The visual catalogue of an earlier face scope under the same full grant,
     * readable behind [faceEpoch]'s own directory until [publishVisual] has
     * brought it up to date. The scan worker holds meanwhile.
     */
    private fun keepVisualBehind(faceEpoch: String, token: String) {
        val saved = optInMemory.loadPublishedVisual() ?: return
        if (saved.grant != token || !synchronized(lock) { visualOptedIn } || !scopeCurrent(faceEpoch)) return
        val current = visualScope?.takeIf { it.epoch == saved.epoch }?.epoch
            ?: try { visualStore?.reviveDormantEpoch(visualModelVersion, visualDimension) }
            catch (_: SQLException) { null }
        if (current == saved.epoch && photoGrantCurrent() && photoGrantToken() == token)
            visualScope = VisualScope(faceEpoch, current, saved.leftOutPhotos, staging = true)
        else if (current != null) try { visualStore?.invalidateSnapshotIfCurrent(current) }
            catch (_: SQLException) { }
    }

    /**
     * Over a visual catalogue that stayed readable, only what changed is
     * written: [delta] when that catalogue was made from its old list (#1211),
     * else what differs between the stored rows and [directory] (#2375), whose
     * inventory [admitted] counts.
     */
    private fun publishVisual(faceEpoch: String, inventory: List<FaceVisibleMedia>,
                              keepReadable: Boolean = false, delta: FaceInventoryDelta? = null,
                              directory: FaceAuthorizedMediaDirectory<FaceVisibleMedia>? = null,
                              admitted: FaceCatalogPublication? = null): Boolean {
        val store = visualStore ?: return false
        if (!synchronized(lock) { visualOptedIn }) return false
        val epoch = "atlas-visual-" + UUID.randomUUID()
        val started = clockElapsedMs()
        val base = visualCatalogued
        visualCatalogued = null
        val current = {
            liveEpoch == faceEpoch && synchronized(lock) { optedIn && visualOptedIn } &&
                photoGrantCurrent()
        }
        // Only of the same rows as the face catalogue: every photo, every complete video.
        val behind = visualScope?.takeIf {
            keepReadable && it.staging && it.faceEpoch == faceEpoch &&
                visualVideoFramesFor != null && admitted?.deferredPhotoRows == 0 &&
                admitted.sourceVideoRows <= VisualVideoBudget.MAX_CATALOG_VIDEOS
        }
        var done = false
        try {
            var leftOutPhotos = 0
            val changes: CatalogueChanges? = when {
                behind == null || directory == null -> null
                delta != null && behind.epoch == base?.epoch && delta.before === base.inventory &&
                    delta.mostVideos <= VisualVideoBudget.MAX_CATALOG_VIDEOS -> delta
                else -> when (val found = storedChanges(directory, current) { row ->
                    store.storedCatalogue(behind.epoch, row)
                }) {
                    is StoredComparison.Changes -> found
                    is StoredComparison.Unknown -> {
                        Log.w("ATLAS_VISUAL", "visual_update refused reason=${found.reason}")
                        null
                    }
                }
            }
            val changedOnly = changes != null && run {
                check(current()) { "Visual catalogue scope changed" }
                leftOutPhotos = admitted!!.ignoredPhotoRows
                committingVisual = VisualScope(faceEpoch, epoch, leftOutPhotos)
                val result = store.commitChanges(behind!!.epoch, epoch, visualModelVersion,
                    visualDimension, changes.changedMedia.map { VisualMedia(it.key, it.revision) },
                    changes.goneKeys, directory!!.mediaCount)
                if (result is CatalogueDeltaResult.Refused)
                    Log.w("ATLAS_VISUAL", "visual_update refused reason=${result.reason}")
                result is CatalogueDeltaResult.Committed
            }
            if (!changedOnly) leftOutPhotos = stageVisual(store, epoch, faceEpoch, inventory,
                keepReadable, current)
            // #684: the committed catalogue is the only readable one now, so
            // the scope follows it at once (a lost race clears it below).
            visualScope = VisualScope(faceEpoch, epoch, leftOutPhotos)
            check(current()) { "Visual catalogue scope changed" }
            rememberVisual(Catalogued(epoch, inventory))
            Log.i("ATLAS_VISUAL", "visual_published mode=${if (changedOnly) "update" else "restage"} " +
                "items=${inventory.size} rows=${if (changedOnly) changes!!.changedRows else inventory.size} " +
                "ms=${clockElapsedMs() - started}")
            val token = photoGrantToken()
            optInMemory.savePublishedVisual(
                if (token != null && current()) PublishedVisualScope(faceEpoch, epoch, token,
                    faceInventoryDigest(inventory, visualCatalogueSalt()), leftOutPhotos)
                else null)
            // Opted out while this was saved: the opt-out's own clearing may have come first.
            if (!synchronized(lock) { optedIn && visualOptedIn }) optInMemory.savePublishedVisual(null)
            if (leftOutPhotos > 0) {
                Log.i("ATLAS_VISUAL", "Visual catalogue left out $leftOutPhotos photos without a fixed ID")
            }
            synchronized(lock) { visualDataKept = true }
            done = true
            return true
        } catch (_: IllegalStateException) {
            return false // a newer publication, pause or revoke won the race
        } catch (e: IllegalArgumentException) {
            // The photo list contradicted itself (one photo listed twice with
            // different versions) or outgrew the index. Retrying re-reads it.
            Log.w("ATLAS_VISUAL", "visual_catalogue_failed cause=no_consistent_list type=${e.javaClass.simpleName}")
            failVisual("Your photos kept changing while Atlas looked at them. " +
                "Turn it off and on to try again.")
            return false
        } catch (e: SQLException) {
            Log.w("ATLAS_VISUAL", "visual_catalogue_failed cause=not_saved", e)
            failVisual("Atlas couldn't save what it saw in your photos (the storage may be " +
                "full). Turn it off and on to try again.")
            return false
        } catch (e: RuntimeException) {
            // A malformed provider/staging response must not crash Settings.
            // Only an exception class is logged; never source URIs or images.
            Log.w("ATLAS_VISUAL", "visual_catalogue_failed type=${e.javaClass.simpleName}")
            failVisual("Something went wrong while Atlas looked at your photos. Turn it off and on to try again.")
            return false
        } finally {
            committingVisual = null
            if (!done) {
                // A scope that is in doubt leaves nothing readable, the catalogue
                // the changes would have gone into (#1211) included.
                try {
                    if (!store.invalidateSnapshotIfCurrent(epoch))
                        (behind?.epoch ?: base?.epoch)?.let(store::invalidateSnapshotIfCurrent)
                } catch (_: SQLException) { }
            }
            // #684: a failed or superseded staging leaves no stale scope.
            if (!done && visualScope?.let {
                    it.faceEpoch == faceEpoch && (it.staging || it.epoch == epoch)
                } == true) visualScope = null
        }
    }

    /** Stages and commits the whole visual catalogue; returns the photos it left out. */
    private fun stageVisual(store: VisualIndexStore, epoch: String, faceEpoch: String,
                            inventory: List<FaceVisibleMedia>, keepReadable: Boolean,
                            current: () -> Boolean): Int {
        store.beginSnapshot(epoch, keepActiveReadable = keepReadable)
        val batch = ArrayList<VisualMedia>(VisualIndexStore.MAX_BATCH)
        val withVideos = visualVideoFramesFor != null
        var videos = 0
        var leftOutPhotos = 0
        for (row in inventory) {
            // VS-V2: videos spend their own budget and never fail the photos.
            // #631: neither does a photo without a fixed ID; it is counted.
            val key = if (!row.isVideo) {
                val photo = row.durableFaceKeyOrNull()
                if (photo == null) { leftOutPhotos++; continue }
                photo
            } else if (!withVideos || videos >= VisualVideoBudget.MAX_CATALOG_VIDEOS) continue
                else row.durableFaceKeyOrNull()?.also { videos++ } ?: continue
            batch += VisualMedia(key.canonicalMediaKey, key.sourceRevision)
            if (batch.size == VisualIndexStore.MAX_BATCH) {
                check(current()) { "Visual catalogue scope changed" }
                store.stageBatch(epoch, batch)
                batch.clear()
            }
        }
        check(current()) { "Visual catalogue scope changed" }
        if (batch.isNotEmpty()) store.stageBatch(epoch, batch)
        committingVisual = VisualScope(faceEpoch, epoch, leftOutPhotos)
        store.commitSnapshot(epoch, visualModelVersion, visualDimension)
        return leftOutPhotos
    }

    private fun failVisual(message: String) {
        // A failed write/model stage is not user opt-out. Fence every lease,
        // keep the durable choice and surface the error until retry.
        stopVisual(keepOptIn = true)
        synchronized(lock) { visualFailure = message }
        changed()
    }

    /** The run's embedder, opened on first use on the worker thread. */
    private fun embedderForRun(): ImageEmbedder? {
        synchronized(embedderLock) { visualEmbedder?.let { return it } }
        val opened = try {
            visualEmbedderFactory()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // a missing or bad model, including a checked OrtException
        } ?: run {
            Log.w("ATLAS_VISUAL", "visual_model_failed cause=not_loaded")
            failVisual("Atlas couldn't load what it needs to look at your photos. Turn it off and on to try again.")
            return null
        }
        if (opened.modelVersion != visualModelVersion || opened.dimension != visualDimension) {
            Log.w("ATLAS_VISUAL", "visual_model_failed cause=not_of_this_index model=${opened.modelVersion}/" +
                "${opened.dimension} index=$visualModelVersion/$visualDimension")
            opened.close()
            failVisual("Atlas needs a fresh look at your photos. Turn it off and on to start.")
            return null
        }
        val kept = synchronized(embedderLock) {
            when {
                !synchronized(lock) { visualOptedIn } -> null
                visualEmbedder != null -> visualEmbedder
                else -> opened.also { visualEmbedder = it }
            }
        }
        if (kept !== opened) opened.close()
        return kept
    }

    /**
     * A new gallery publication (MediaStore refresh or a changed grant). While
     * a run is opted in, republish under a fresh epoch. A null gallery grant
     * means publication is pending only while Android still grants access.
     * An Android permission loss revokes even on a fresh process with no
     * in-memory scope. Blocking; IO only.
     *
     * One at a time: a list that waits while a newer one is asked for is not
     * published at all. It would take the newest photos and their faces away
     * again, for as long as the next publication takes to bring them back.
     */
    fun onGalleryPublication(galleryGrant: String?, inventory: () -> List<FaceVisibleMedia>) {
        askedGrant = galleryGrant
        publishGallery(galleryGrant, inventory) { askedGrant == galleryGrant }
    }

    /** [wanted] is asked once more when it is this one's turn. */
    private fun publishGallery(
        galleryGrant: String?, inventory: () -> List<FaceVisibleMedia>, wanted: () -> Boolean
    ) {
        val (active, current, paused) = synchronized(lock) {
            Triple(optedIn, scope?.galleryGrant, pausedByUser)
        }
        if (!active) {
            // A failed start is retryable from the next publication (receipt optional 3).
            val cleared = synchronized(lock) {
                (failure != null && failedGrant != galleryGrant).also { if (it) failure = null }
            }
            if (cleared) changed()
            return
        }
        // An OS permission check is authoritative across process death:
        // scope == null is also true after a real revoke while ATLAS was stopped.
        // Keeping a stored opt-in in that case would silently restart discovery
        // when access is granted again. The pending gallery-publication signal
        // below is distinct from the Android permission decision.
        if (!photoGrantCurrent()) {
            Log.i("ATLAS_FACE", "publication_revoke cause=android_grant_lost")
            revoke()
            return
        }
        if (galleryGrant == null) {
            Log.i("ATLAS_FACE", "publication_hold cause=gallery_pending")
            hold()
            return
        }
        if (current == galleryGrant && liveEpoch != null &&
            liveEpoch == synchronized(lock) { scope?.epoch }) return
        val started = clockElapsedMs()
        var mode = "restage"
        var items = 0
        val published = synchronized(publishLock) { run turn@{
            // Re-check inside the lock: a publication that just finished may
            // already serve this grant, or the user may have turned it off.
            val (stillActive, nowCurrent) = synchronized(lock) { optedIn to scope?.galleryGrant }
            if (!stillActive) return@turn false
            if (nowCurrent == galleryGrant && liveEpoch != null &&
                liveEpoch == synchronized(lock) { scope?.epoch }) return@turn false
            if (!wanted()) { mode = "superseded"; return@turn false }
            val sorted = newestFirst(inventory())
            items = sorted.size
            val token = photoGrantToken()
            // #1211: what changed since the catalogue this process published.
            // Nothing: its saved digest is this inventory's, so no row is hashed.
            val base = catalogued
            val saved = if (base == null) null else optInMemory.loadPublished()
                ?.takeIf { it.epoch == base.epoch && it.grant == token }
            val delta = if (base == null || saved == null) null
                else FaceInventoryDelta.between(base.inventory, sorted, maxCatalogPhotos)
            val digest = token?.let {
                if (delta?.unchanged == true) saved?.inventory
                else faceInventoryDigest(sorted, catalogueSalt())
            }
            val carry = if (token != null && digest != null)
                carryOver(galleryGrant, token, digest, sorted, delta) else Carry.NONE
            when (carry) {
                Carry.UNCHANGED -> {
                    mode = "carried"
                    onCarried()
                    // #676: the carried people are readable now; show them
                    // before the visual revive and any regroup below.
                    changed()
                    // The catalogue is exactly what this inventory would stage.
                    val epoch = synchronized(lock) { scope }!!.epoch
                    if (synchronized(lock) { visualOptedIn } && visualScope?.faceEpoch != epoch) {
                        // Restore visual progress before the potentially long face regroup.
                        if (token == null || !reviveVisual(epoch, token, sorted)) {
                            // #2375: of an earlier list when the app died before it followed.
                            if (token != null) keepVisualBehind(epoch, token)
                            val now = synchronized(lock) { scope }
                            publishVisual(epoch, sorted,
                                keepReadable = visualScope?.faceEpoch == epoch,
                                directory = now?.directory, admitted = now?.provenance)
                        }
                    }
                    regroupIfRulesChanged(epoch)
                    true
                }
                Carry.STAGE_BEHIND -> {
                    mode = "staged-behind"
                    onCarried()
                    changed() // #676: as above, before the visual and restage work
                    // The previous visual catalogue may remain readable only
                    // behind this still-authorized face inventory; worker holds.
                    val carriedEpoch = synchronized(lock) { scope?.epoch }
                    if (token != null && carriedEpoch != null) keepVisualBehind(carriedEpoch, token)
                    changed() // the carried catalogue shows now; the restage follows
                    publish(galleryGrant, sorted, keepReadable = true,
                        known = token!! to digest!!, delta = delta)
                }
                Carry.NONE -> publish(galleryGrant, sorted,
                    known = if (token != null && digest != null) token to digest else null)
            }
        }.also {
            // Before the next one's turn: the last of these lines is what People serves.
            Log.i("ATLAS_FACE", "publication_done mode=$mode items=$items " +
                "published=$it ms=${clockElapsedMs() - started}")
        } }
        if (published && !paused && !manualForegroundActive) {
            PeopleScanWorkRuntime.installForOptedInHost(provider)
            scheduler.start()
        }
        changed()
    }

    /**
     * #43: a background worker in a process without the Activity. Rebuilds the
     * scope from stored state only: the kept opt-in (not paused), a stored
     * publication, a full-library grant token and [inventory], the gallery's
     * own grant-checked cache. Goes through [onGalleryPublication], so a real
     * grant loss revokes exactly as in the app. True when a run is armed.
     * Blocking; IO only.
     */
    fun restoreForBackgroundWork(inventory: () -> List<FaceVisibleMedia>?): Boolean {
        val (wanted, served) = synchronized(lock) {
            (optedIn && !pausedByUser) to (scope != null && liveEpoch == scope?.epoch)
        }
        if (!wanted) return restoreRefused("not_opted_in")
        if (!served) {
            if (!photoGrantCurrent()) {
                // Same rule as a publication: real loss of access revokes.
                onGalleryPublication(null) { emptyList() }
                return restoreRefused("grant_lost")
            }
            // Selected-photos access, nothing published yet or no trusted
            // inventory: this cannot run in the background. Drop the periodic
            // re-arm; the next foreground publication arms it again (#71 S2).
            if (photoGrantToken() == null) { scheduler.disarm(); return restoreRefused("no_token") }
            if (optInMemory.loadPublished() == null) {
                scheduler.disarm(); return restoreRefused("no_publication")
            }
            val items = inventory() ?: run { scheduler.disarm(); return restoreRefused("no_inventory") }
            // The app may have opened meanwhile: its own list is newer than the kept one.
            publishGallery("background-" + UUID.randomUUID(), { items }) {
                synchronized(lock) { scope == null || liveEpoch != scope?.epoch }
            }
        }
        val armed = synchronized(lock) {
            optedIn && !pausedByUser && scope != null && liveEpoch == scope?.epoch
        }
        Log.i("ATLAS_FACE", "background_restore armed=$armed reused=$served")
        if (armed) PeopleScanWorkRuntime.installForOptedInHost(provider)
        return armed
    }

    /** #82: say which stored-state check refused a background restore. Fixed reason codes only. */
    private fun restoreRefused(reason: String): Boolean {
        Log.i("ATLAS_FACE", "background_restore armed=false reason=$reason")
        return false
    }

    private enum class Carry { NONE, UNCHANGED, STAGE_BEHIND }

    /**
     * Versions a stored catalogue was built with; any change forces a restage.
     * #1211: with the row format, because changed rows are only written over a
     * catalogue whose other rows are the ones this build would write. One from
     * before the content signature (#1765) would lose the faces and names of
     * the next photo that is made a favourite.
     */
    private fun catalogueSalt(): String =
        "$detectorVersion|${nl.atlas.gallery.featureface.onnx.SFaceModel.EMBEDDER_VERSION}|" +
            "$maxCatalogPhotos|${FaceMediaSourceKey.ROW_FORMAT}"

    /**
     * #31: serve [galleryGrant] from the catalogue already published under the
     * same full photo grant [token], in this process or (dormant) the last one,
     * so People and Settings read it at once instead of after a full restage.
     * Authorization still comes only from this publication: the directory is
     * built from [sorted], the inventory the live grant shows now, so media
     * that are gone resolve to nothing. Never for selected-photos access (no
     * token), after a revoke or a failure (no stored publication), or when the
     * token changed. Caller holds [publishLock].
     */
    private fun carryOver(
        galleryGrant: String, token: String, digest: String, sorted: List<FaceVisibleMedia>,
        delta: FaceInventoryDelta?
    ): Carry {
        var saved = optInMemory.loadPublished() ?: return Carry.NONE
        if (saved.grant != token || stagingEpoch != null) return Carry.NONE
        val existing = synchronized(lock) { scope }
        var revived = false
        val epoch = if (existing != null) {
            // This process published it; it may only be held (pending refresh),
            // but a failed publication may also have hidden it in the store.
            if (existing.epoch != saved.epoch) return Carry.NONE
            val active = try { store.activeEpoch() } catch (_: SQLException) { null }
            if (active != existing.epoch) return Carry.NONE
            existing.epoch
        } else {
            val dormant = try { store.reviveDormantEpoch() } catch (_: SQLException) { null }
                ?: return Carry.NONE
            revived = true
            if (dormant != saved.epoch) {
                // #1546: the restage behind [saved] committed, then the process
                // died before it saved the new scope. Same full grant, same
                // inventory it was staged from: carry it, never restage blind.
                val staged = saved.stagedInventory
                if (dormant == saved.stagedEpoch && staged != null) {
                    Log.i("ATLAS_FACE", "publication_carry staged_commit_recovered=true")
                    saved = PublishedFaceScope(dormant, saved.grant, staged)
                    optInMemory.savePublished(saved)
                } else {
                    try { store.invalidateSnapshotIfCurrent(dormant) } catch (_: SQLException) { }
                    return Carry.NONE
                }
            }
            dormant
        }
        // The directory validates its epoch while it builds, before this
        // carry-over makes it live; afterwards it follows liveEpoch as usual.
        var building = true
        val live = { if (building) epoch else liveEpoch }
        val base = catalogued?.takeIf { it.epoch == epoch }
        val unchanged = digest == saved.inventory
        val directory = (if (delta == null) null else base?.directory?.let {
            FaceAuthorizedMediaDirectory.update(it, delta, epoch, live, photoGrantCurrent)
        }) ?: FaceAuthorizedMediaDirectory.build(epoch, sorted, { it },
            activeEpoch = live,
            providerSnapshotCurrent = photoGrantCurrent,
            maxPhotoRows = maxCatalogPhotos, toCompare = !unchanged && base == null)
        building = false
        // After a relaunch the counts come from the directory just built (#1211):
        // the changes published after this one only adjust them.
        val provenance = existing?.provenance ?: directory.publication(detectorVersion)
        val carried = photoGrantCurrent() && photoGrantToken() == token && synchronized(lock) {
            if (!optedIn) return@synchronized false
            scope = Scope(epoch, galleryGrant, directory, sorted, provenance)
            liveEpoch = epoch
            if (unchanged) {
                // The catalogue is exactly what [sorted] would stage. Compare the next
                // publication with this list, and let go of the one before it.
                visualCatalogued = visualCatalogued?.let {
                    if (delta != null && it.inventory === delta.before) Catalogued(it.epoch, sorted) else it
                }
                catalogued = Catalogued(epoch, sorted, directory)
            }
            true
        }
        if (!carried) {
            if (revived) try { store.invalidateSnapshotIfCurrent(epoch) } catch (_: SQLException) { }
            return Carry.NONE
        }
        Log.i("ATLAS_FACE", "publication_carry revived=$revived unchanged=$unchanged")
        return if (unchanged) Carry.UNCHANGED else Carry.STAGE_BEHIND
    }

    /** Stop the worker and make every engine hold, keeping the opt-in and pause. */
    private fun hold() {
        if (liveEpoch == null) return
        stopManualForeground()
        liveEpoch = null
        scheduler.cancel()
        changed()
    }

    private fun fail(message: String, grant: String? = null) {
        synchronized(lock) { optedIn = false }
        stopManualForeground()
        synchronized(lock) {
            failure = message
            failedGrant = grant
            catalogued = null
            optedIn = false
            scope = null
            liveEpoch = null
            stagingEpoch = null
            restagedFrom = null
            restagedReview = null
            servedReview = null
        }
        optInMemory.savePublished(null)
        optInMemory.savePublishedVisual(null)
        faceCrops.clear()
        largeFaceCrops.clear()
        shownFaces.clear()
        PeopleScanWorkRuntime.clear()
        scheduler.cancel()
        scheduler.disarm()
        stopVisual(keepOptIn = false)
        changed()
    }

    /**
     * [keepReadable] (#31): the caller has just carried the current catalogue
     * over under an unchanged full grant, so it stays readable (and
     * [liveEpoch] stays) until this one commits; the worker holds meanwhile.
     * [known] is the grant token and inventory digest the caller computed.
     * [delta] (#1211) is what changed since [catalogued]: then only those rows
     * are written, unless the store finds that its catalogue is another one.
     * A process that has published nothing yet has no such list, and compares
     * with the rows the store holds (#2375).
     */
    private fun publish(
        galleryGrant: String,
        unordered: List<FaceVisibleMedia>,
        keepReadable: Boolean = false,
        known: Pair<String, String>? = null,
        delta: FaceInventoryDelta? = null
    ): Boolean {
        // The directory just carried over for this same list, if any: it serves
        // the new epoch too, instead of being built from every row again.
        val carriedScope = synchronized(lock) { scope }
            ?.takeIf { keepReadable && it.inventory === unordered }
        val carried = carriedScope?.directory
        // #508: newest first, so the photo cap keeps the newest photos and
        // the publisher, directory and visual catalogue all see one order.
        val inventory = if (carried != null) unordered else newestFirst(unordered)
        val base = catalogued
        catalogued = null
        val epoch = "atlas-face-" + UUID.randomUUID()
        val token = known?.first ?: photoGrantToken()
        val digest = known?.second ?: token?.let { faceInventoryDigest(inventory, catalogueSalt()) }
        // From here on, engines of the previous scope hold: their epoch is
        // stale, or (keepReadable) a newer one is staging.
        if (keepReadable) stagingEpoch = epoch else liveEpoch = epoch
        val owns = { e: String -> if (keepReadable) stagingEpoch == e else liveEpoch == e }
        val stillWanted = { e: String -> owns(e) && synchronized(lock) { optedIn } }
        // #1546: record the restage behind the carried catalogue before it
        // can commit, so a kill between commit and the save below is carried.
        if (keepReadable && token != null && digest != null) {
            optInMemory.loadPublished()?.takeIf { it.grant == token }?.let {
                optInMemory.savePublished(it.copy(stagedEpoch = epoch, stagedInventory = digest))
                // As after the publication below: an opt-out in between has cleared it already.
                if (!synchronized(lock) { optedIn }) optInMemory.savePublished(null)
            }
        }
        val known = delta?.takeIf {
            keepReadable && carried != null && carried.repeatedRows == 0 &&
                base?.directory?.repeatedRows == 0 && it.before === base.inventory
        }
        val counted = if (base == null && carried != null) carried.publication(detectorVersion) else null
        var step = if (known == null && counted == null) "restage" else "update"
        var stepAt = stepStarted(step)
        val restageStarted = clockElapsedMs()
        return try {
            val publisher = FaceCatalogPublisher(store,
                scopeCurrent = {
                    stillWanted(it) && photoGrantCurrent() &&
                        (!keepReadable || photoGrantToken() == token)
                },
                providerSnapshotCurrent = { true },
                maxPhotoRows = maxCatalogPhotos,
                keepActiveReadable = keepReadable
            )
            val found = if (counted == null) null
                else storedChanges(carried!!, { stillWanted(epoch) && photoGrantCurrent() }) { row ->
                    store.storedCatalogue(carriedScope!!.epoch, row)
                }
            val changes: CatalogueChanges? = known ?: found as? StoredComparison.Changes
            val refused = (found as? StoredComparison.Unknown)?.reason ?: (changes?.let {
                publisher.publishChanges(carriedScope!!.epoch, epoch, detectorVersion, it, carried!!.mediaCount)
            } as? CatalogueDeltaResult.Refused)?.reason
            val refusal = refused?.let { IllegalStateException("refused: $it") }
            if (refusal != null) {
                // Nothing was written: the whole catalogue is staged instead.
                Log.w("ATLAS_FACE", "publication_update refused reason=$refused")
                stepEnded(step, stepAt, refusal)
                step = "restage"
                stepAt = stepStarted(step)
            }
            val updated = changes != null && refused == null
            val publication = when {
                !updated -> publisher.publish(epoch, detectorVersion, inventory.asSequence())
                counted != null -> counted.copy(permissionEpoch = epoch)
                else -> carriedScope?.provenance?.let { known!!.publicationAfter(epoch, it) }
            }
            publication?.let(::logPhotoProvenance)
            // Staged behind (#31), the new epoch is committed in the store but
            // not yet live here: validate against it until the swap below.
            var building = keepReadable
            val live = { if (building) epoch else liveEpoch }
            val directory = carried?.forEpoch(epoch, live, photoGrantCurrent)
                ?: FaceAuthorizedMediaDirectory.build(epoch, inventory, { it },
                    activeEpoch = live,
                    providerSnapshotCurrent = photoGrantCurrent,
                    maxPhotoRows = maxCatalogPhotos)
            building = false
            val published = synchronized(lock) {
                if (!owns(epoch) || !optedIn) return@synchronized false
                restagedFrom = if (keepReadable) liveEpoch else null
                restagedReview = if (keepReadable)
                    servedReview?.takeIf { it.state.permissionEpoch == restagedFrom } else null
                // #684: staged behind, the previous visual catalogue keeps its
                // counts readable for the new face scope until its successor
                // commits (from this swap on, not after the regroup below);
                // the worker holds on a staging scope meanwhile.
                if (keepReadable) visualScope = visualScope?.takeIf {
                    it.faceEpoch == restagedFrom
                }?.let { VisualScope(epoch, it.epoch, it.leftOutPhotos, staging = true) }
                liveEpoch = epoch
                stagingEpoch = null
                scope = Scope(epoch, galleryGrant, directory, inventory, publication)
                catalogued = Catalogued(epoch, inventory, directory)
                true
            }
            if (published) {
                optInMemory.savePublished(
                    if (token != null && digest != null) PublishedFaceScope(epoch, token, digest)
                    else null)
                // Opted out meanwhile: the opt-out's own clearing may have come first.
                if (!synchronized(lock) { optedIn }) optInMemory.savePublished(null)
            }
            stepEnded(step, stepAt, refusedBefore = refusal)
            Log.i("ATLAS_FACE", "publication_$step items=${inventory.size} " +
                "rows=${if (updated) changes!!.changedRows else inventory.size} " +
                "readable=$keepReadable ms=${clockElapsedMs() - restageStarted}")
            // The visual catalogue follows every face publication, so both
            // stages always share one grant snapshot (and resume together).
            if (published) {
                Log.i("ATLAS_FACE", "publication_ready items=${inventory.size} " +
                    "paused=${synchronized(lock) { pausedByUser }}")
                regroupIfRulesChanged(epoch)
                val keptVisual = keepReadable &&
                    visualScope?.let { it.staging && it.faceEpoch == epoch } == true
                if (!keptVisual) visualScope = null
                if (synchronized(lock) { visualOptedIn })
                    publishVisual(epoch, inventory, keepReadable = keptVisual,
                        delta = known, directory = carried ?: directory, admitted = publication)
                else visualScope = null
            }
            published
        } catch (e: IllegalStateException) {
            // A failed staged-behind publication also hid the carried catalogue
            // (the store fails closed), so nothing stays readable.
            if (owns(epoch)) { liveEpoch = null; stagingEpoch = null }
            stepEnded(step, stepAt, e)
            false // permission or newer publication won the race; no failure to show
        } catch (e: IllegalArgumentException) {
            // A newer publication or a revoke replaced this epoch mid-stage:
            // the store refuses the stale snapshot. That is a lost race, not
            // a broken index (#658).
            stepEnded(step, stepAt, e)
            if (!owns(epoch)) return false
            Log.e("ATLAS_FACE", "Face catalogue invariant failed", e)
            fail("Atlas couldn't open the faces it found earlier.",
                galleryGrant)
            false
        } catch (e: SQLException) {
            // Raw reason (#1546 work item 4): a full disk is SQLiteFullException.
            Log.e("ATLAS_FACE", "Face catalogue write failed", e)
            stepEnded(step, stepAt, e)
            fail("Atlas couldn't save the faces it found. The storage may be full.",
                galleryGrant)
            false
        }
    }

    /**
     * #2375: what differs between [directory]'s media and the rows [page] reads
     * from a store. A comparison that fails is no reason to fail the publication:
     * staging the whole library needs none, and reports what is really wrong.
     */
    private fun storedChanges(
        directory: FaceAuthorizedMediaDirectory<FaceVisibleMedia>, wanted: () -> Boolean,
        page: (Long) -> List<StoredCatalogueRow>?
    ): StoredComparison {
        val started = clockElapsedMs()
        return try {
            directory.changesFrom { row -> if (wanted()) page(row) else null }.also {
                Log.i("ATLAS_FACE", "publication_compared items=${directory.mediaCount} " +
                    "differ=${(it as? StoredComparison.Changes)?.changedRows} ms=${clockElapsedMs() - started}")
            }
        } catch (e: RuntimeException) {
            Log.w("ATLAS_FACE", "publication_compared failed ms=${clockElapsedMs() - started}", e)
            StoredComparison.Unknown("the comparison failed: $e")
        }
    }

    /**
     * #580: the grouping rules changed since the stored membership was
     * published. Regrouping needs no photo and no model, only the stored
     * vectors, so it runs here, with the first gallery publication after the
     * update, instead of leaving People blank until the next charging scan.
     * Bounded parts (#508). A failure keeps the membership marked, and the
     * scan worker's next publication regroups it.
     */
    private fun regroupIfRulesChanged(epoch: String) {
        val started = clockElapsedMs()
        var parts = 0
        var stepAt: Long? = null
        try {
            if (!store.regroupPending(epoch)) return fillPeopleFaces(epoch)
            stepAt = stepStarted("regroup")
            do {
                if (!store.materializeClusters(epoch)) return
                parts++
            } while (liveEpoch == epoch && parts < MAX_REGROUP_PARTS &&
                clockElapsedMs() - started < REGROUP_BUDGET_MS &&
                store.clusterPublicationContinues(epoch))
            val more = store.clusterPublicationContinues(epoch)
            Log.i("ATLAS_FACE", "people_regroup parts=$parts more=$more " +
                "ms=${clockElapsedMs() - started}")
            stepEnded("regroup", stepAt)
        } catch (e: RuntimeException) {
            // Raw reason (standing rule): class and message, never a row.
            Log.w("ATLAS_FACE", "people_regroup failed parts=$parts " +
                "ms=${clockElapsedMs() - started}", e)
            stepEnded("regroup", stepAt ?: System.currentTimeMillis(), e)
        }
    }

    /**
     * #1805: People home counts from rows a catalogue from before it lacks.
     * Written once, with the first gallery publication after the update, so
     * every later start is quick. After a failure home counts live as before,
     * and the next publication tries again.
     */
    private fun fillPeopleFaces(epoch: String) {
        if (!store.peopleFacesPending(epoch)) return
        val stepAt = stepStarted("count_people")
        val started = clockElapsedMs()
        try {
            val filled = store.fillPeopleFaces(epoch)
            Log.i("ATLAS_FACE", "people_faces filled=$filled ms=${clockElapsedMs() - started}")
            stepEnded("count_people", stepAt)
        } catch (e: RuntimeException) {
            // Raw reason (standing rule): class and message, never a row.
            Log.w("ATLAS_FACE", "people_faces failed ms=${clockElapsedMs() - started}", e)
            stepEnded("count_people", stepAt, e)
        }
    }

    /**
     * #2389: brings the packed copy that a whole read of the review is quick with up to date: all of it once
     * after the update, and later what changed. In small steps with pauses three times as long, so an answer, a
     * scan or the page on screen hardly notices. What is not there yet is read from the tables. Not while the
     * phone is short of storage.
     */
    suspend fun keepReviewCopy() = withContext(Dispatchers.IO) {
        val epoch = synchronized(lock) { scope }?.epoch ?: return@withContext
        if (!power().storageNotLow) return@withContext
        var place: ReviewCopy.Place? = ReviewCopy.Place()
        var steps = 0
        var worked = 0L
        try {
            while (place != null && scopeCurrent(epoch)) {
                val started = clockElapsedMs()
                place = store.fillReviewCopy(epoch, place)
                val took = clockElapsedMs() - started
                readStats.copyKept(took)
                worked += took
                if (place != null) { steps++; delay((3 * took).coerceIn(5L, 500L)) }
            }
        } catch (e: RuntimeException) {
            if (e is CancellationException) throw e
            // Raw reason (standing rule): class and message, never a row.
            Log.w("ATLAS_FACE", "review_copy failed steps=$steps ms=$worked", e)
        } finally {
            if (steps > 0) Log.i("ATLAS_FACE", "review_copy steps=$steps ms=$worked complete=${place == null}")
        }
    }

    /**
     * #2580: lets go of the review [REVIEW_KEPT_MS] after something last asked for it. A page that still shows it
     * goes on as it was ([KeptReview]); the next one that needs it reads it again, from its packed copy.
     */
    suspend fun letGoOfUnusedReview() = reviewHeld.collectLatest { held ->
        // Once more when a review was stored while this one went: that changes nothing in [reviewHeld].
        while (held && reviewHeld.value) {
            val left = reviewUsedAt + REVIEW_KEPT_MS - clockElapsedMs()
            if (left > 0) { delay(left); continue }
            if (reviews.count { it.letGo() } > 0) readStats.reviewLetGo()
            notePeopleHeld()
        }
    }

    /** #1546: persist the start of a long step; returns its start time. */
    private fun stepStarted(step: String): Long {
        val now = System.currentTimeMillis().coerceAtLeast(0L)
        runCatching { optInMemory.saveStep(PeopleStepRecord(step, PeopleStepRecord.STARTED, now)) }
        return now
    }

    private fun stepEnded(step: String, startedAtMs: Long, failure: Throwable? = null,
                          refusedBefore: Throwable? = null) {
        val now = System.currentTimeMillis().coerceAtLeast(0L)
        runCatching {
            optInMemory.saveStep(PeopleStepRecord(step,
                if (failure == null) PeopleStepRecord.DONE else PeopleStepRecord.FAILED,
                now, (now - startedAtMs).coerceAtLeast(0L),
                (failure ?: refusedBefore)?.let(PeopleStepRecord::failureOf)))
        }
    }

    /** Field names and aggregate counts only: no MediaStore URI, ID or filename. */
    private fun logPhotoProvenance(publication: FaceCatalogPublication) {
        val total = publication.observedPhotoRows
        val fields = publication.missingPhotoFields.toSortedMap()
        val histogram = fields.entries.joinToString(", ") { (field, count) ->
            "$field=$count (${if (total == 0) "0.00" else "%.2f".format(java.util.Locale.US, count * 100.0 / total)}%)"
        }
        Log.i("ATLAS_FACE", "Photo provenance: checked=$total, weak=${publication.weakPhotoRows}, " +
            "missingIdentity=${publication.ignoredPhotoRows}; fields=[$histogram]")
    }

    private fun conditions(epoch: String, p: PeoplePowerState = power()): FaceScanConditions {
        val (opted, paused) = synchronized(lock) { optedIn to pausedByUser }
        return FaceScanConditions(
            optedIn = opted,
            photosPermissionGranted = photoGrantCurrent(),
            permissionSnapshotCurrent = liveEpoch == epoch,
            batteryNotLow = p.batteryNotLow &&
                (!manualForegroundActive || p.batteryPercent?.let { it >= 30 } == true),
            storageNotLow = p.storageNotLow,
            charging = p.charging,
            pausedByUser = paused,
            backgroundMaintenance = !manualForegroundActive
        )
    }

    private fun acquire(): PeopleScanSession? {
        val wanted = synchronized(lock) {
            optedIn && !pausedByUser && scope != null && liveEpoch == scope?.epoch &&
                inference == null
        }
        if (wanted) {
            // #543: a restored opt-in loads the model on the worker, not at app start.
            val built = try { inferenceFactory() } catch (e: RuntimeException) {
                Log.e("ATLAS_FACE", "Face model not loaded", e)
                fail("Atlas couldn't load what it needs to find faces.",
                    synchronized(lock) { scope?.galleryGrant })
                return null
            }
            synchronized(lock) { if (inference == null) inference = built }
        }
        val (s, locator) = synchronized(lock) {
            if (!optedIn || pausedByUser) return null
            val s = scope ?: return null
            if (liveEpoch != s.epoch || stagingEpoch != null) return null
            s to (inference ?: return null)
        }
        if (!photoGrantCurrent()) return null
        return Session(s, locator).also {
            scanBatchEpoch = s.epoch
            changed()
        }
    }

    /** Keyset cursor is only in memory: restart/re-arm retries skipped NULL rows. */
    private var qualityCursor: Pair<String, String>? = null

    /** #2344: how far the scan is with the eyes in the photos of "Through the years". */
    private val storyEyesWalk = StoryEyesWalk(clockElapsedMs)
    internal val storyEyesFound: Int get() = storyEyesWalk.found

    private inner class Session(
        private val owned: Scope, locator: OnDeviceFaceLocator
    ) : PeopleScanSession {
        override val epoch: String get() = owned.epoch
        private val scanReader = readerFor(owned.directory)
        override val engine = FaceScanEngine(
            scopeEpoch = { if (stagingEpoch == null) liveEpoch else null },
            currentConditions = { conditions(owned.epoch) },
            sourceRevisionCurrent = owned.directory::sourceRevisionCurrent,
            index = PersistedFaceEmbeddingIndexPort(store),
            reader = scanReader,
            locator = locator
        )

        private var lastQualityBackfill: FaceQualityBackfillResult? = null
        override val qualityBackfill: PeopleQualityBackfillStep? =
            (locator as? FaceEmbeddingPipeline)?.takeIf { it.supportsQualityOnly }?.let { pipeline ->
                PeopleQualityBackfillStep { guard ->
                    val after = synchronized(lock) {
                        qualityCursor?.takeIf { it.first == owned.epoch }?.second
                    }
                    FaceQualityBackfillRunner(
                        epoch = owned.epoch,
                        next = { key -> store.pendingQualitySource(owned.epoch, key)
                            ?.takeIf { it.detectorVersion == pipeline.detectorVersion &&
                                it.embedderVersion == pipeline.embedderVersion } },
                        store = { source, scores ->
                            store.backfillQualityIfNull(owned.epoch, source, scores).also { written ->
                                // The review revision does not change for quality-only writes.
                                // #2157: one write per photo used to evict the whole home, so
                                // every People read while the backfill ran rebuilt the
                                // whole-library summary (seconds at 300k faces). The home
                                // now keeps its covers and refreshes them at most every
                                // HOME_COVER_REFRESH_MS.
                                if (written > 0) markHomeCoversStale()
                            }
                        },
                        reader = scanReader,
                        scoreOnly = pipeline::scoreWithoutEmbeddings,
                        canContinue = guard
                    ).run(after)
                }
            }

        override fun afterQualityBackfill(result: FaceQualityBackfillResult) {
            lastQualityBackfill = result
        }

        private var moreStoryEyes = false
        override val storyEyes: PeopleStoryEyesStep? =
            (locator as? FaceEmbeddingPipeline)?.takeIf { it.supportsEyesOnly }?.let { pipeline ->
                val source = StoryEyesOfPeople(owned.epoch, store, owned.directory, scanReader, pipeline) {
                    currentHome(owned.epoch)?.let { home -> home.hidden.keys?.let { StoryEyesHome(home.state, it) } }
                }
                PeopleStoryEyesStep { guard ->
                    storyEyesWalk.step(source, guard).also { moreStoryEyes = it.more }.looked
                }
            }

        override fun currentConditions(): FaceScanConditions = conditions(owned.epoch)
        override fun scopeCurrent(): Boolean = stagingEpoch == null && scopeCurrent(owned.epoch)

        override val visualStage: PeopleVisualScanStep?
            get() {
                if (visualStore == null || !synchronized(lock) { visualOptedIn }) return null
                if (visualScope?.faceEpoch != owned.epoch || visualScope?.staging == true) return null
                return PeopleVisualScanStep { canContinue ->
                    withTagSweep(runVisualStep(canContinue), canContinue)
                }
            }

        /**
         * One bounded visual step: the next queued items of the visual epoch
         * ([VisualQueue]: the newest photos, or one video when no photo waits),
         * resolved through this scope's authorized directory first, then
         * decoded (a video: sampled, VS-V2) and embedded with the run's
         * embedder. Unreadable items are recorded skips (#480); a grant change
         * holds the whole step.
         */
        private fun runVisualStep(canContinue: () -> Boolean): VisualScanResult? {
            val store = visualStore ?: return null
            val visual = visualScope?.takeIf { it.faceEpoch == owned.epoch } ?: return null
            // A guard that fails before any work still asks for a later batch.
            if (visual.staging || stagingEpoch != null || !canContinue()) {
                return VisualScanResult(0, 0, held = true, stop = VisualScanStop.BUDGET_OR_GUARD)
            }
            val read = try {
                visual.queue.read(canContinue,
                    page = { after -> store.queuedCandidates(visual.epoch, VisualIndexStore.MAX_BATCH, after) },
                    placeOf = { owned.directory.placeOf(it.key) })
            } catch (_: SQLException) { null }
            when (read) {
                null, VisualQueue.Read.GONE -> return null
                VisualQueue.Read.STOPPED ->
                    return VisualScanResult(0, 0, held = true, stop = VisualScanStop.BUDGET_OR_GUARD)
                VisualQueue.Read.READY -> Unit
            }
            val places = visual.queue.next(VISUAL_WINDOW, owned.directory::isVideoAt)
            val offered = try { owned.directory.keysAt(places) }
                catch (_: SecurityException) { emptyList() }
                .map { VisualMedia(it.canonicalMediaKey, it.sourceRevision) }
            if (offered.isEmpty()) {
                // #2726: also when nothing was left to index after a whole new catalogue.
                keepSearchCopy(store, visual.epoch, visualModelVersion, canContinue)
                return VisualScanResult(0, 0, held = false)
            }
            val isVideo = owned.directory.isVideoAt(places.first())
            val tried = ArrayList<Int>()
            val embedder = embedderForRun() ?: return null
            // #2610: how much of an item is the picture, and how much the model.
            var pictureMs = 0L
            var modelMs = 0L
            val decoder = visualDecoderFor(owned.directory)
            val sampler = visualVideoFramesFor?.invoke(owned.directory)
            val decode = { media: VisualMedia ->
                val from = clockElapsedMs()
                try { decoder(media) } finally { pictureMs += clockElapsedMs() - from }
            }
            val sample = sampler?.let { sampled ->
                { media: VisualMedia ->
                    val from = clockElapsedMs()
                    try { sampled(media) } finally { pictureMs += clockElapsedMs() - from }
                }
            }
            val embed = { picture: Bitmap ->
                val from = clockElapsedMs()
                try { embedder.embed(picture) } finally { modelMs += clockElapsedMs() - from }
            }
            val stage = VisualScanStage(visualTags?.wrap(store) ?: store,
                embedder.modelVersion, embedder.dimension,
                { media ->
                    tried += places[offered.indexOf(media)]
                    if (!isVideo) {
                        VisualScanStage.decodeAndEmbedWith(media, decode, embed,
                            Bitmap::recycle)
                    } else if (sample == null) {
                        VisualEmbedOutcome.Unreadable("VIDEO_UNSUPPORTED")
                    } else {
                        VisualScanStage.embedVideoWith(media, sample, embed,
                            Bitmap::recycle, visualVideoBudget, clockElapsedMs, canContinue)
                    }
                }, clockElapsedMs)
            val batchStartMs = clockElapsedMs()
            val result = try {
                stage.runBatch(visual.epoch, offered, canContinue = canContinue)
            } catch (e: CancellationException) {
                visualThroughput.recordInterrupted(embedder.modelVersion)
                throw e
            } catch (_: Exception) {
                // An SQLite error or an unexpected stage failure: the stage already
                // released its leases. Hold and retry later, and never let it skip
                // afterBatch, which keeps faces on their own cadence.
                VisualScanResult(0, 0, held = true, stop = VisualScanStop.HELD)
            }
            val batchEndMs = clockElapsedMs()
            visualThroughput.recordBatch(embedder.modelVersion, result, batchStartMs, batchEndMs,
                pictureMs, modelMs)
            keepSearchCopy(store, visual.epoch, embedder.modelVersion, canContinue)
            visual.queue.remove(when (result.stop) {
                // None of them is queued any more: look past them next time.
                VisualScanStop.NOTHING_CLAIMED -> places
                // Nothing of this step was kept. The item it ended on steps
                // aside, so the same one cannot hold every step.
                VisualScanStop.HELD -> tried.takeLast(1)
                VisualScanStop.COMPLETED, VisualScanStop.BUDGET_OR_GUARD -> tried
            })
            return result
        }

        /** #2322, #2726: what is indexed is in the copy a scene search reads, before anybody searches. */
        private fun keepSearchCopy(store: VisualIndexStore, epoch: String, model: String, canContinue: () -> Boolean) {
            if (canContinue()) store.codeSnapshots.keepUp(epoch, model, canContinue)
        }

        /**
         * TAGS-1 (#732): when the visual step found nothing to claim, one
         * bounded tag sweep step over the stored vectors of the same epoch
         * (backfill and reconcile; no image decode). While the sweep has more
         * to do the step reports [VisualScanResult.tagged], so the worker
         * comes back under its usual guards (charging, thermal, grant).
         */
        private fun withTagSweep(
            result: VisualScanResult?, canContinue: () -> Boolean
        ): VisualScanResult? {
            val tags = visualTags ?: return result
            if (result?.stop != VisualScanStop.NOTHING_CLAIMED) return result
            val store = visualStore ?: return result
            val visual = visualScope?.takeIf { it.faceEpoch == owned.epoch && !it.staging }
                ?: return result
            val sweep = tags.sweepStep(visual.epoch, visualModelVersion,
                { after, limit -> store.loadActiveVectors(visual.epoch, visualModelVersion, after, limit) },
                canContinue) ?: return result
            if (!sweep.moreWork) return result
            return result.copy(held = true, stop = VisualScanStop.BUDGET_OR_GUARD,
                tagged = sweep.examined)
        }

        override fun afterBatch(result: FaceBatchResult, visual: VisualScanResult?) {
            // #508: a split publication continues in the next run, also after
            // the photo queue drained, until every pending face is placed.
            val drained = result.stop == FaceBatchStop.NO_PENDING
            var publicationContinues = false
            var publicationFailed = false
            var partAt: Long? = null
            // The user is using Atlas: grouping waits too, with the batch that comes after.
            val gaveWay = result.stop == FaceBatchStop.IN_USE
            if (!gaveWay) try {
                // This is a real grouping stage, not a queued scan; clear the marker
                // in finally even when publication is cancelled or fails.
                groupingEpoch = owned.epoch
                changed()
                val publicationStarted = clockElapsedMs()
                // #1546: a part of a split publication can take minutes at
                // library scale; record it so a kill mid-part is visible.
                if (store.clusterPublicationContinues(owned.epoch))
                    partAt = stepStarted("publication_part")
                val didPublish = publishClusters(owned.epoch, drained)
                partAt?.let { stepEnded("publication_part", it) }
                if (didPublish && scopeCurrent()) {
                    lastPublicationObservation = PeoplePublicationObservation(owned.epoch,
                        System.currentTimeMillis().coerceAtLeast(0L),
                        (clockElapsedMs() - publicationStarted).coerceAtLeast(0L), store.lastPublicationWay)
                }
                publicationContinues = drained && store.clusterPublicationContinues(owned.epoch)
                publicationFailures.set(0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                // An SQLite error or a failed consistency check: the transaction
                // rolled back, membership stays dirty and unreadable. A pending
                // photo retries with the next batch; a drained queue has none,
                // so it retries later, a bounded number of times (#508 review).
                // #1546: keep the raw reason (class and message, never a row).
                Log.w("ATLAS_FACE", "people_publication failed", e)
                stepEnded("publication_part", partAt ?: System.currentTimeMillis(), e)
                publicationFailed = true
            } finally {
                if (groupingEpoch == owned.epoch) groupingEpoch = null
                changed()
            }
            val retryPublication = publicationFailed && drained &&
                publicationFailures.incrementAndGet() <= MAX_PUBLICATION_RETRIES
            val visualNext = nextVisualBatchAfter(visual, stillQueued = visualStillQueued())
            // Move the quality cursor only after attempting a single source.
            // No immediate retry of an unreadable/unmatched source: the kept
            // charging re-arm starts again from the beginning later.
            // Consume this batch's result so a later scan-only batch cannot
            // reuse a stale attempted key to advance the cursor or schedule work.
            val qualityResult = lastQualityBackfill.also { lastQualityBackfill = null }
            val attempted = qualityResult?.attemptedMediaKey
            val qualityNext = attempted != null && qualityResult?.held == false &&
                try { store.pendingQualitySource(owned.epoch, attempted) != null }
                catch (_: SQLException) { false }
            if (attempted != null || qualityResult?.held == false) synchronized(lock) {
                qualityCursor = if (qualityNext) owned.epoch to attempted!! else null
            }
            // A drained (or absent) visual queue frees the ~100 MB embedder; the
            // next run that has visual work opens it again. So does a wait for the
            // user, whose photos have more use for that memory.
            if (visualNext == NextBatch.NONE || gaveWay) closeEmbedder()
            val paused = synchronized(lock) { pausedByUser }
            if (!manualForegroundActive && !paused && scopeCurrent()) when (
                combineNextBatch(when {
                    publicationContinues -> NextBatch.NOW
                    retryPublication -> NextBatch.LATER
                    drained && (qualityNext || moreStoryEyes) -> NextBatch.NOW
                    else -> nextBatchAfter(result.stop)
                }, visualNext)) {
                NextBatch.NOW -> scheduler.next()
                NextBatch.LATER -> scheduler.later()
                NextBatch.NONE -> Unit
            }
            changed()
        }

        private fun visualStillQueued(): Boolean {
            val visual = visualScope?.takeIf { it.faceEpoch == owned.epoch && !it.staging } ?: return false
            if (!synchronized(lock) { visualOptedIn }) return false
            val progress = try { visualStore?.progress(visual.epoch) }
                catch (_: SQLException) { null } ?: return false
            return progress.queued + progress.running > 0
        }

        override fun afterBatch(result: FaceBatchResult) = afterBatch(result, null)

        override fun close() {
            if (scanBatchEpoch == owned.epoch) scanBatchEpoch = null
            changed()
        }
    }

    /**
     * Read-only aggregate snapshot. The current epoch and Android grant fence
     * both the SQLite generation read and the in-process timing observation.
     * This method never publishes, scans or exposes epoch/identity strings.
     */
    fun aggregateDiagnostics(galleryGrant: String?): PeopleAggregateDiagnostics {
        if (galleryGrant == null || !photoGrantCurrent())
            return PeopleAggregateDiagnostics(null)
        val (active, epoch) = synchronized(lock) {
            optedIn to scope?.takeIf { optedIn && it.galleryGrant == galleryGrant }?.epoch
        }
        val current = epoch?.takeIf { scopeCurrent(it) }
        val generation = current?.let {
            runCatching { store.clusterGenerationDiagnostics(it) }.getOrNull()
        }
        val observation = lastPublicationObservation?.takeIf {
            current != null && it.epoch == current && generation != null
        }
        return PeopleAggregateDiagnostics(active, generation?.first,
            generation?.second, observation?.timestampMs, observation?.durationMs, observation?.way)
    }

    /**
     * #1546: the last long People step, also one an earlier process started
     * and never finished (a low-memory kill). Codes, times and the raw failure
     * only; no media, face or person data, so it needs no grant check.
     */
    fun lastPeopleStep(): PeopleStepRecord? = runCatching { optInMemory.loadStep() }.getOrNull()

    /**
     * #676: a kept opt-in whose saved catalogue is not served yet (cold start
     * after an app update, before or during the carry-over). Its people exist;
     * they are only not readable yet, so People shows its restoring page, never
     * "No people". A failure, a revoke or a first-ever run is not restoring.
     */
    private fun keptCatalogueRestoring(snap: Snapshot): Boolean =
        snap.optedIn && snap.failure == null && photoGrantCurrent() &&
            optInMemory.loadPublished() != null

    /** One consistent read for the People panel. Blocking; IO only. */
    fun status(galleryGrant: String?): PeopleDiscoveryStatus {
        val display = displayEpoch(galleryGrant)
        val snap = synchronized(lock) { Snapshot(optedIn, pausedByUser, scope, failure) }
        if (galleryGrant == null || display == null) {
            return PeopleDiscoveryStatus(FaceDiscoveryUiState(), null, PeopleActionAvailability(),
                peoplePending = keptCatalogueRestoring(snap))
        }
        if (snap.failure != null) {
            return PeopleDiscoveryStatus(
                FaceDiscoveryUiState(FaceDiscoveryPhase.FAILED, errorMessage = snap.failure,
                    observedPermissionEpoch = display),
                display, PeopleActionAvailability())
        }
        val scoped = snap.scope?.takeIf { snap.optedIn && it.galleryGrant == galleryGrant }
        if (scoped == null) {
            // #543: a kept opt-in is being re-armed by the gallery publication;
            // show it queued, not a second "Discover faces".
            val restoring = snap.optedIn && photoGrantCurrent()
            val ui = presentNativeFaceScan(NativeFaceScanDisplayEvidence(
                (if (restoring) FaceScanPhase.QUEUED else FaceScanPhase.NEVER_STARTED).name,
                display, 0, 0, 0,
                nativeDetectorInstalled = true, realStartActionAvailable = photoGrantCurrent()
            ), display)
            // #703: the host's current face scope (another gallery grant
            // until this publication carries it over) keeps its visual counts.
            return PeopleDiscoveryStatus(ui, display,
                PeopleActionAvailability(mayStartScan = ui.phase == FaceDiscoveryPhase.READY),
                visual = visualStatus(snap.scope?.takeIf { snap.optedIn }?.epoch,
                    mayEnableHere = false),
                peoplePending = keptCatalogueRestoring(snap))
        }
        // The cluster writer may hold SQLite for a long publication part.
        // Report its actual live stage without waiting for a DB read or
        // inventing new permission-scoped counters. Old home tiles are served
        // only through the same current-grant check as an ordinary home read.
        if (!snap.paused && groupingEpoch == scoped.epoch && photoGrantCurrent()) {
            val ui = FaceDiscoveryUiState(FaceDiscoveryPhase.GROUPING,
                observedPermissionEpoch = display)
            val heldHome = currentCachedHome(scoped.epoch)
            return PeopleDiscoveryStatus(ui, display, PeopleActionAvailability(),
                people = heldHome?.state,
                // #703: store counts of the authorized visual epoch (a separate
                // database from the cluster writer's), never offering the switch.
                visual = visualStatus(scoped.epoch, mayEnableHere = false),
                provenance = scoped.provenance, peoplePending = heldHome == null,
                hiddenGeneration = heldHome?.hidden?.generation)
        }
        // If the worker has already held the old scope for a new publication,
        // avoid querying stale epoch counters entirely.
        if (liveEpoch != scoped.epoch) {
            val ui = FaceDiscoveryUiState(publicationStatusPhase(photoGrantCurrent(),
                scopedEpochReadable = false, workerHold = null),
                observedPermissionEpoch = display)
            return PeopleDiscoveryStatus(ui, display, PeopleActionAvailability(),
                visual = visualStatus(scoped.epoch, mayEnableHere = false),
                peoplePending = keptCatalogueRestoring(snap))
        }
        val progress = store.progress(scoped.epoch)
        val counts = store.reviewCounts(scoped.epoch)
        // An epoch swap invalidates counters but not the Android photo grant.
        // Hide stale counts and show Starting while the worker remains held.
        val grantCurrent = photoGrantCurrent()
        if (progress == null || counts == null) {
            val ui = FaceDiscoveryUiState(publicationStatusPhase(grantCurrent,
                scopedEpochReadable = false, workerHold = null),
                observedPermissionEpoch = display)
            return PeopleDiscoveryStatus(ui, display, PeopleActionAvailability(),
                visual = visualStatus(scoped.epoch, mayEnableHere = false),
                peoplePending = keptCatalogueRestoring(snap))
        }
        val p = power()
        val hold = conditions(scoped.epoch, p).holdReason()
        if (hold == FaceScanPhase.PERMISSION_REQUIRED) {
            val ui = FaceDiscoveryUiState(publicationStatusPhase(grantCurrent,
                scopedEpochReadable = true, workerHold = hold),
                observedPermissionEpoch = display)
            return PeopleDiscoveryStatus(ui, display, PeopleActionAvailability(),
                visual = visualStatus(null))
        }
        val manualWait = if (manualForegroundActive) {
            ManualFaceScanGuard(p.batteryPercent, p.thermalStatus,
                foreground = true).holdReason()
        } else null
        // A wait remembered from an earlier Scan now is re-checked against live
        // sensors, so a cleared hold (e.g. the phone cooled) stops showing.
        val remembered = lastManualWait
        val rememberedWait = if (manualForegroundActive || remembered == null) null else {
            currentManualWait(remembered, ManualFaceScanGuard(p.batteryPercent,
                p.thermalStatus, foreground = true)).also { if (it == null) lastManualWait = null }
        }
        val pending = progress.pending + progress.running > 0
        val note = if (!pending || snap.paused) null else when {
            manualWait != null -> manualWait
            manualForegroundActive -> null
            // ONE-6A (#1806): one short line; Scan now in People ⋮ still runs unplugged.
            !p.charging -> rememberedWait ?: PEOPLE_SCAN_WAITING_FOR_CHARGER
            else -> rememberedWait
        }
        val active = manualForegroundActive || scanBatchEpoch == scoped.epoch
        val phase = startedScanPhase(snap.paused, progress.pending, progress.running,
            counts.awaitingReview, if (manualWait != null) FaceScanPhase.BATTERY_LOW else
                if (manualForegroundActive && hold == FaceScanPhase.CHARGER_REQUIRED) null else hold,
            grouping = groupingEpoch == scoped.epoch, activeBatch = active)
        val total = progress.pending + progress.running + progress.processed + progress.failed
        val ui = presentNativeFaceScan(NativeFaceScanDisplayEvidence(
            phase.name, scoped.epoch, total, progress.processed + progress.failed,
            counts.awaitingReview, nativeDetectorInstalled = true, realStartActionAvailable = true
        ), scoped.epoch).copy(statusNote = note)
        val home = currentHome(scoped.epoch)
        // The hidden media may have changed during that read (#2350): then it is not shown, and
        // [setHiddenMedia] has asked for the next one.
        val hidden = hiddenInput
        val people = home?.takeIf { it.hidden === hidden }?.state
        // #75: null people with published groups is "not readable yet", not empty.
        val peoplePending = people == null && (home != null ||
            try { store.hasPublishedMembership(scoped.epoch) } catch (_: android.database.SQLException) { false })
        return PeopleDiscoveryStatus(ui, display, PeopleActionAvailability(
            mayPauseScan = ui.phase == FaceDiscoveryPhase.SCANNING,
            mayResumeScan = ui.phase == FaceDiscoveryPhase.PAUSED,
            mayOpenReview = counts.awaitingReview > 0
        ), people, visualStatus(scoped.epoch), scoped.provenance, peoplePending = peoplePending,
            hiddenGeneration = hidden.generation,
            manualScanActive = manualForegroundActive,
            manualScanStopping = manualStopping,
            manualNotificationDenied = manualNotificationDenied,
            manualForegroundError = manualForegroundError, counted = true)
    }

    /**
     * VS-S2b: read-only vectors of the published visual index for the live
     * face scope [faceEpoch], for Find similar; null while the opt-in is off,
     * the catalogue is unpublished or [faceEpoch] is not the live, granted
     * scope. The source is bound to that one visual epoch.
     */
    fun visualSearchSource(faceEpoch: String): VisualVectorSource? {
        val store = visualStore ?: return null
        if (!synchronized(lock) { visualOptedIn } || !scopeCurrent(faceEpoch)) return null
        val visual = visualScope?.takeIf { it.faceEpoch == faceEpoch } ?: return null
        return StoreVisualVectorSource(store, visual.epoch, visualModelVersion)
    }

    /**
     * The visual index panel's facts for the live face scope [faceEpoch].
     * [mayEnableHere] false: a People status branch that never offers the
     * switch (restoring, swap window, grouping) but still shows the counts.
     */
    fun visualStatus(faceEpoch: String?, mayEnableHere: Boolean = true): VisualIndexStatus? {
        val store = visualStore ?: return null
        val enabled: Boolean
        val failure: String?
        val kept: Boolean
        val running: Boolean
        synchronized(lock) {
            enabled = visualOptedIn
            failure = visualFailure
            kept = visualDataKept
            running = optedIn && faceEpoch != null && scope?.epoch == faceEpoch
        }
        val read = if (enabled && failure == null && faceEpoch != null) {
            val started = clockElapsedMs()
            authorizedVisualProgress(store, faceEpoch).also { readStats.visualCounts(clockElapsedMs() - started) }
        } else null
        val mayDelete = !enabled && (kept || try { visualModelCopyExists() }
            catch (_: RuntimeException) { false })
        return VisualIndexStatus(
            enabled = enabled,
            mayEnable = mayEnableHere && running && faceEpoch != null && scopeCurrent(faceEpoch),
            done = read?.second?.done, total = read?.second?.total,
            skipped = read?.second?.skipped ?: 0,
            leftOut = read?.first?.leftOutPhotos ?: 0,
            mayDelete = mayDelete, failure = failure
        )
    }

    /** The visual scope that may serve counts to a read bound to [faceEpoch], or null. */
    private fun authorizedVisualScope(faceEpoch: String): VisualScope? =
        visualScope?.takeIf {
            it.faceEpoch == faceEpoch ||
                // #684: the store committed the staged face epoch; the host
                // swaps to it next and keeps this visual scope's counts.
                (faceEpoch == stagingEpoch && it.faceEpoch == liveEpoch) ||
                // #699: a read still bound to the face epoch the swap just
                // replaced keeps the counts that now serve its successor.
                (faceEpoch == restagedFrom && it.faceEpoch == liveEpoch &&
                    restageReadGap(faceEpoch))
        }

    /** Live photo grant, visual opt-in and no visual failure: counts may show. */
    private fun visualCountsAuthorized(): Boolean =
        synchronized(lock) { visualOptedIn && visualFailure == null } && photoGrantCurrent()

    /**
     * #703: the visual counts for [faceEpoch], always a store read made now
     * of a visual epoch the host authorizes now (its [visualScope], or the
     * [committingVisual] successor for the same face scope), under the live
     * grant, opt-in and no-failure checks before and after the read. Nothing
     * is cached here. When the store no longer serves the scope that was
     * read but the host has moved to its successor in between (the successor
     * committed, became [visualScope] and cleared [committingVisual] between
     * this read's scope and store reads), the read follows it; a scope that
     * did not move means the store holds no counts, a legitimate not-ready
     * state (a first-ever catalogue, a concurrent full restage).
     */
    private fun authorizedVisualProgress(
        store: VisualIndexStore, faceEpoch: String
    ): Pair<VisualScope, VisualIndexProgress>? {
        var previous: VisualScope? = null
        repeat(VISUAL_READ_ATTEMPTS) {
            val visual = authorizedVisualScope(faceEpoch) ?: return null
            if (visual === previous) return null // nothing moved: no counts in the store
            previous = visual
            if (!visualCountsAuthorized()) return null
            val read = try {
                store.progress(visual.epoch)?.let { visual to it }
                    // #699: the successor for the same face scope committed
                    // between these two reads; its counts are the readable ones.
                    ?: committingVisual?.takeIf { next -> next.faceEpoch == visual.faceEpoch }
                        ?.let { next -> store.progress(next.epoch)?.let { next to it } }
            } catch (_: SQLException) { return null }
            if (read == null) return@repeat // the scope may have moved on; re-read it
            // The authorization must still hold after the read: a revoke,
            // opt-out or failure that landed during it shows nothing, and a
            // successor that replaced the read epoch meanwhile is read instead.
            val stillServed = visualScope?.epoch == read.first.epoch ||
                committingVisual?.epoch == read.first.epoch
            if (!stillServed) return@repeat
            return if (visualCountsAuthorized()) read else null
        }
        return null
    }

    /**
     * #2157: a quality-only write landed after the home was built. Its covers
     * may improve; nothing else in it changed.
     */
    private fun markHomeCoversStale() {
        val now = clockElapsedMs()
        synchronized(reviewLock) { if (homeCoversStaleSinceMs == null) homeCoversStaleSinceMs = now }
    }

    /** True when the held home's covers have waited for a refresh long enough. Caller holds [reviewLock]. */
    private fun homeCoversDue(): Boolean = !heldHomeCoversCurrent(homeCoversStaleSinceMs, clockElapsedMs())

    /**
     * No vector decode or full clustering on the People home path. The answer belongs to its own
     * [LiveHome.hidden], which can be replaced while it is read.
     */
    private fun currentHome(epoch: String): LiveHome? = synchronized(reviewLock) {
        if (!scopeCurrent(epoch)) return null
        val generation = store.peopleReviewGeneration(epoch) ?: run {
            liveHome = null
            return null
        }
        val hidden = hiddenInput
        val hiddenKeys = hidden.keys ?: return null
        liveHome?.takeIf {
            it.state.permissionEpoch == epoch && it.storeGeneration == generation &&
                it.hidden === hidden && !homeCoversDue()
        }?.let { readStats.homeServed(); return it }
        val buildStarted = clockElapsedMs()
        homeCoversStaleSinceMs = null
        val stored = store.peopleHome(epoch, hiddenKeys) ?: run {
            liveHome = null
            return null
        }
        readStats.homeBuilt(clockElapsedMs() - buildStarted)
        val state = PeopleHomeSummary(epoch, "$epoch|${stored.generation}",
            stored.people.mapValues { (_, person) ->
                PeopleHomePerson(person.name, person.faceCount, person.coverFaceUid,
                    person.mediaCount, person.firstAppearanceMs, person.mostRecentAppearanceMs,
                    person.photoCount, person.videoCount)
            }, stored.unnamed.map { PeopleHomeGroup(it.anchorUid, it.faceCount) })
        LiveHome(state, stored.generation, hidden).also { liveHome = it }
    }

    /**
     * The current identity-review snapshot of [epoch], reusing the cached
     * object while the store generation is unchanged (one cheap read). Null
     * while the scope is gone or clusters are mid-publication. Blocking; IO only.
     */
    private fun currentReview(epoch: String): LiveReview? = synchronized(reviewLock) {
        val live = scopeCurrent(epoch)
        // #699: a staged-behind restage moves the store before the host. The
        // replaced epoch keeps the snapshot it last served, the committed one
        // reads as soon as the store serves it; never across a lost grant,
        // an opt-out or a failure (restageReadGap checks all three).
        val held = !live && restageReadGap(epoch)
        if (!live && !held && !committedBehind(epoch)) return null
        val signalled = _changes.value
        val generation = store.peopleReviewGeneration(epoch)
            ?: return if (live || held) heldReview(epoch) else null
        liveReview?.takeIf {
            it.state.permissionEpoch == epoch && it.storeGeneration == generation
        }?.let { reviewServedAt = signalled; if (live) servedReview = it; return it }
        // OOM fix (264k faces): a reload after a publication never holds two full copies. The new
        // snapshot is made of the stale one's faces (#2389), which is let go of here.
        // The served one stays only while a restage may still need it.
        val earlier = liveReview?.let { EarlierPeopleReview(it.storeGeneration, it.state.clusters) }
        liveReview?.let { stale ->
            liveReview = null
            if (live && servedReview?.state === stale.state && !restageReadGap(epoch)) servedReview = null
            // #447: a page still holds the object dropped here, and each tap on it would be
            // refused. Whoever moved the generation normally signals; if nobody has since the
            // object was last served (a batch still running, say), tell the pages to reload.
            if (stale.state.permissionEpoch == epoch && reviewServedAt == signalled) changed()
        }
        val started = clockElapsedMs()
        // #2349: until the read ends, the faces of the stale one are still in memory; its Undo is not.
        if (earlier != null && servedReview == null) PeopleHeld.note(earlier.clusters.faceCount, 0)
        val stored = try { store.peopleReview(epoch, earlier) } finally { notePeopleHeld() }
            ?: return if (live || held) heldReview(epoch) else null
        readStats.reviewRead(clockElapsedMs() - started, stored.followed,
            copied = !stored.followed && store.libraryReadCopied)
        LiveReview(PeopleClusterReviewState(epoch, "$epoch|${stored.generation}",
            stored.clusters, stored.names, hidden = stored.hidden,
            ignored = stored.ignored, birthDates = stored.birthDates,
            ignoredFaces = stored.ignoredFaces), stored.generation)
            .also { liveReview = it; reviewServedAt = signalled; if (live) servedReview = it }
            // #1756, #2555: a change in People that the labels and what is left out of Stories did not follow before Atlas was closed.
            .also { if (live) it.state.names.keyValues().let { names -> personGroups.settle(names); storyChoices.settle(names) } }
    }

    /** #699: the kept snapshot of [epoch] while a restage replaces it, else null. */
    private fun heldReview(epoch: String): LiveReview? {
        if (!restageReadGap(epoch)) return null
        return (if (epoch == restagedFrom) restagedReview else servedReview)
            ?.takeIf { it.state.permissionEpoch == epoch }
    }

    /**
     * The full identity-review snapshot of [epoch] (clusters, names, hidden),
     * loading it when the cache is cold. For the person page and Hidden
     * people (#551), which need more than the People home summary (#532).
     * Blocking; IO only.
     */
    fun reviewState(epoch: String): PeopleClusterReviewState? = currentReview(epoch)?.state

    /**
     * The live snapshot for an action-time identity check (button taps read
     * it on main). Never null-safe across scopes: a revoked or replaced epoch
     * returns null, so a stale button sends nothing.
     */
    fun liveReview(epoch: String?): PeopleClusterReviewState? =
        liveReview?.state?.takeIf { epoch != null && it.permissionEpoch == epoch &&
            liveEpoch == epoch }?.also { reviewUsedAt = clockElapsedMs() }

    /**
     * COLL-LOAD-1 (#1798): true while [roster]'s review generation is still the
     * live one. Unlike [liveHomePeople] this rebuilds an evicted home cache (one
     * cheap read): a quality-only backfill write evicts it without a change
     * signal, and that eviction is not a roster change. Names, hidden people and
     * published membership all move the review generation. Blocking; IO only.
     */
    fun homeGenerationCurrent(roster: PeopleHomeSummary): Boolean =
        scopeCurrent(roster.permissionEpoch) &&
            currentHome(roster.permissionEpoch)?.state?.sourceGeneration == roster.sourceGeneration

    /** #2349: how many faces the review in memory holds; 0 without one. A number for diagnostics only. */
    fun reviewFacesHeld(): Int = reviews.firstNotNullOfOrNull { it.held }?.state?.clusters?.faceCount ?: 0

    /** As [liveReview], for the People home snapshot (names with present faces). */
    private fun currentCachedHome(epoch: String?): LiveHome? =
        liveHome?.takeIf { epoch != null && it.state.permissionEpoch == epoch &&
            liveEpoch == epoch && photoGrantCurrent() &&
            it.hidden === hiddenInput && it.hidden.keys != null }

    fun liveHomePeople(epoch: String?): PeopleHomeSummary? = currentCachedHome(epoch)?.state

    /** UI action must still belong to the same catalogue/Hidden generation. */
    fun liveHomePeopleForHidden(epoch: String?, expected: Any?): PeopleHomeSummary? =
        currentCachedHome(epoch)?.takeIf { expected != null && it.hidden.generation === expected }?.state

    /** Existing Boolean compatibility API; new feedback uses [reviewWithResult]. */
    fun review(command: PeopleClusterReviewCommand): Boolean =
        reviewWithResult(command) is PeopleReviewOutcome.Accepted

    /**
     * One typed, durable review result. The host checks object identity; SQLite
     * independently fences the permission epoch and generation at write time.
     * The same transaction replaces any earlier inverse (one message/action).
     * Unsupported operations succeed with undo=null, never an inert button.
     */
    fun reviewWithResult(command: PeopleClusterReviewCommand): PeopleReviewOutcome {
        val before = liveReview?.state
        return answered { commitReview(command) }.also { if (it is PeopleReviewOutcome.Refused) logReviewRefused(
            command.action.javaClass.simpleName, hostRefusalReason(command.expectedState, before, it.code), it) }
    }

    /** #2392: how long the person who answered waited. */
    private inline fun answered(answer: () -> PeopleReviewOutcome): PeopleReviewOutcome {
        val started = clockElapsedMs()
        return answer().also { if (it is PeopleReviewOutcome.Accepted) readStats.answered(clockElapsedMs() - started) }
    }

    private fun commitReview(command: PeopleClusterReviewCommand): PeopleReviewOutcome {
        val epoch = command.expectedState.permissionEpoch
        scopeRefusal(epoch)?.let { return it.also { refused -> logSplit(command, refused) } }
        val result = synchronized(reviewLock) {
            val live = liveReview?.takeIf { it.state === command.expectedState }
                ?: return@synchronized PeopleReviewOutcome.Refused(
                    "STALE_SNAPSHOT", "People review snapshot was replaced before the action")
            val next = try { applyCurrentPeopleReviewCommand(live.state, command) }
                catch (error: Exception) {
                    Log.e("PeopleDiscoveryHost", "People review reducer failed", error)
                    return@synchronized PeopleReviewOutcome.Refused(
                        "REDUCER_EXCEPTION", error.toString(), error)
                } ?: return@synchronized reducerRefusal(command, live)
            val originalTally = reviewTally(live.state, command.action)
            val delta = PeopleUndoJournal.capture(live.state, next, command.action)
            val pending = delta?.let {
                PendingPeopleUndo(UUID.randomUUID().toString(),
                    command.action.javaClass.simpleName, it, originalTally)
            }
            // Planning a large split takes a while; access may be gone by now.
            scopeRefusal(epoch)?.let { return@synchronized it }
            val merged = command.action as? PeopleReviewAction.MergePeople
            personGroups.beforeReview(live.state.names.keyValues(), next.names.keyValues(),
                merged?.let { PersonGroupLifecycle.Merge(it.source.value, it.target.value) }, pending?.id)
                ?.let { return@synchronized PeopleReviewOutcome.Refused(it.code, it.detail, it.error) }
            storyChoices.beforeReview(live.state.names.keyValues(), next.names.keyValues(),
                merged?.source?.value, merged?.target?.value, pending?.id)
            val generation = try {
                store.commitPeopleReview(epoch, live.storeGeneration, next.clusters,
                    next.names, next.hidden, originalTally, pendingUndo = pending, from = live.state.clusters,
                    restoredIgnored = ignoredAgain(live.state, next))
            } catch (error: Exception) {
                Log.e("PeopleDiscoveryHost", "People review commit failed", error)
                return@synchronized PeopleReviewOutcome.Refused(
                    "COMMIT_EXCEPTION", error.toString(), error)
            }
            if (generation == null) {
                val now = try { store.peopleReviewGeneration(epoch) ?: "nothing readable in this epoch" }
                    catch (error: SQLException) { error.toString() }
                liveReview = null
                liveHome = null
                PeopleReviewOutcome.Refused("COMMIT_STALE",
                    "Store rejected changed People epoch, model, publication or review generation: " +
                        "expected ${live.storeGeneration}, the store has $now")
            } else {
                // #2193: a restage may start before anything reads the review again. Its
                // kept snapshot must already hold this change, or a person named a moment
                // ago reads as gone and their page closes.
                liveReview = LiveReview(
                    next.copy(sourceGeneration = epoch + "|" + generation), generation)
                    .also { servedReview = it }
                liveHome = null
                personGroups.settle(next.names.keyValues())
                val was = live.state.names.keyValues()
                val now = next.names.keyValues()
                declinedAssociations.follow(was - now, now - was,
                    (command.action as? PeopleReviewAction.MergePeople)?.let {
                        PersonGroupLifecycle.Merge(it.source.value, it.target.value) }, pending?.id)
                peopleEdits.incrementAndGet()
                storyChoices.settle(next.names.keyValues())
                PeopleReviewOutcome.Accepted(generation,
                    pending?.let { PeopleUndoToken(epoch, generation, it.id) })
            }
        }
        logSplit(command, result)
        changed()
        return result
    }

    /** #2343: the faces that an Undo takes back from somebody with a name, and that were ignored before. */
    private fun ignoredAgain(before: PeopleClusterReviewState, after: PeopleClusterReviewState): Set<String> =
        (after.ignoredFaces - before.ignoredFaces).mapTo(HashSet()) { it.localHex }

    /** Null while [scopeCurrent]; otherwise the refusal with the part that is missing. */
    private fun scopeRefusal(epoch: String): PeopleReviewOutcome.Refused? {
        val missing = when {
            !photoGrantCurrent() -> "photo access is not granted now"
            !synchronized(lock) { optedIn } -> "People is turned off"
            liveEpoch != epoch -> "another photo list replaced the one this was decided on"
            else -> return null
        }
        return PeopleReviewOutcome.Refused("SCOPE_REPLACED",
            "People permission or repository scope is no longer current: $missing")
    }

    /** A refused split names its own reason; other actions have none to give (#233). */
    private fun reducerRefusal(
        command: PeopleClusterReviewCommand, live: LiveReview
    ): PeopleReviewOutcome.Refused {
        val split = (command.action as? PeopleReviewAction.AcceptSplit)
            ?.let { prepareSplit(live.state, it) }
        return if (split is SplitCommitResult.Refused) PeopleReviewOutcome.Refused(split.code, split.detail)
            else PeopleReviewOutcome.Refused("INVALID_ACTION", "Review reducer refused " +
                command.action.javaClass.name + " at " + live.storeGeneration)
    }

    /** #233: one line per accepted or refused split: codes, counts and generations only. */
    private fun logSplit(command: PeopleClusterReviewCommand, outcome: PeopleReviewOutcome) {
        val action = command.action as? PeopleReviewAction.AcceptSplit ?: return
        val shape = "groups=${action.approval.groups.map { it.members.size }} " +
            "unsure=${action.approval.unsure.size} named=${action.approval.sourcePerson != null}"
        when (outcome) {
            is PeopleReviewOutcome.Accepted -> Log.i("ATLAS_SPLIT_COMMIT",
                "accepted $shape generation=${outcome.generation} undo=${outcome.undo != null}")
            is PeopleReviewOutcome.Refused -> Log.w("ATLAS_SPLIT_COMMIT",
                "refused $shape code=${outcome.code} detail=${outcome.detail}", outcome.error)
        }
    }

    /**
     * Cold-cache reconstruction can still retrieve the exact inverse from the
     * private store. No token is exposed after a later write or permission
     * change; the message host owns the one displayed token, not a closure.
     */
    fun availableReviewUndo(epoch: String): PeopleUndoToken? {
        if (!scopeCurrent(epoch)) return null
        return try { store.peopleUndo(epoch)?.token }
        catch (error: Exception) {
            Log.e("PeopleDiscoveryHost", "People Undo token lookup failed", error)
            null
        }
    }

    /** Undo only the operation identified by [token]; repeated taps refuse. */
    fun undoReview(token: PeopleUndoToken): PeopleReviewOutcome = answered { undoCommitted(token) }

    private fun undoCommitted(token: PeopleUndoToken): PeopleReviewOutcome {
        if (!scopeCurrent(token.epoch)) return PeopleReviewOutcome.Refused(
            "SCOPE_REPLACED", "People permission or repository scope changed before Undo")
        val result = synchronized(reviewLock) {
            val live = try { currentReview(token.epoch) }
                catch (error: Exception) {
                    Log.e("PeopleDiscoveryHost", "People Undo snapshot reload failed", error)
                    return@synchronized PeopleReviewOutcome.Refused(
                        "RELOAD_EXCEPTION", error.toString(), error)
                } ?: return@synchronized PeopleReviewOutcome.Refused(
                    "REVIEW_UNAVAILABLE", "Current People review is not available")
            val saved = try { store.peopleUndo(token.epoch) }
                catch (error: Exception) {
                    Log.e("PeopleDiscoveryHost", "People Undo journal read failed", error)
                    return@synchronized PeopleReviewOutcome.Refused(
                        "JOURNAL_EXCEPTION", error.toString(), error)
                } ?: return@synchronized PeopleReviewOutcome.Refused(
                    "UNDO_EXPIRED", "No current committed Undo operation remains")
            if (saved.token != token || live.storeGeneration != token.generation)
                return@synchronized PeopleReviewOutcome.Refused(
                    "UNDO_REPLACED", "Undo token no longer identifies the current write")
            val restored = try { PeopleUndoJournal.restore(live.state, saved.delta) }
                catch (error: Exception) {
                    Log.e("PeopleDiscoveryHost", "People Undo inverse rejected", error)
                    return@synchronized PeopleReviewOutcome.Refused(
                        "INVERSE_EXCEPTION", error.toString(), error)
                } ?: return@synchronized PeopleReviewOutcome.Refused(
                    "INVERSE_MISMATCH", "Committed People facts differ from Undo journal")
            personGroups.beforeReviewUndo(token.id, live.state.names.keyValues(), restored.names.keyValues())
                ?.let { return@synchronized PeopleReviewOutcome.Refused(it.code, it.detail, it.error) }
            storyChoices.beforeReviewUndo(token.id, live.state.names.keyValues(), restored.names.keyValues())
            val tally = ReviewTally(ReviewTap.UNDONE, 0, undoes = saved.tally)
            val generation = try {
                store.commitPeopleReview(token.epoch, live.storeGeneration,
                    restored.clusters, restored.names, restored.hidden, tally,
                    requiredUndoId = token.id, restoredCovers = saved.delta.covers, from = live.state.clusters,
                    restoredIgnored = ignoredAgain(live.state, restored))
            } catch (error: Exception) {
                Log.e("PeopleDiscoveryHost", "People Undo commit failed", error)
                return@synchronized PeopleReviewOutcome.Refused(
                    "UNDO_COMMIT_EXCEPTION", error.toString(), error)
            }
            if (generation == null) {
                liveReview = null
                liveHome = null
                PeopleReviewOutcome.Refused("UNDO_STALE",
                    "People revision or operation token changed before Undo committed")
            } else {
                liveReview = LiveReview(restored.copy(
                    sourceGeneration = token.epoch + "|" + generation), generation)
                    .also { servedReview = it }
                liveHome = null
                personGroups.settle(restored.names.keyValues())
                declinedAssociations.undo(token.id, restored.names.keyValues())
                peopleEdits.incrementAndGet()
                storyChoices.settle(restored.names.keyValues())
                PeopleReviewOutcome.Accepted(generation, undo = null)
            }
        }
        changed()
        return result
    }

    /**
     * COVER-3: one permission-scoped, person-checked cover edit.
     * Called on IO; a stale chooser may not mutate People or a newer grant.
     */
    fun choosePersonCover(galleryGrant: String?, person: PersonKey, selectedFaceUid: String?): Boolean =
        choosePersonCoverOrRefuse(galleryGrant, person, selectedFaceUid) == null

    /** As [choosePersonCover]: null when the cover is saved, else why it was not. */
    fun choosePersonCoverOrRefuse(galleryGrant: String?, person: PersonKey,
                                  selectedFaceUid: String?): PeopleReviewOutcome.Refused? {
        val epoch = displayEpoch(galleryGrant)
        val refused = synchronized(reviewLock) {
            when {
                epoch == null || !scopeCurrent(epoch) ->
                    if (epoch != null && retainsPeopleDisplay()) PeopleReviewOutcome.Refused(
                        "NOT_LOADED", "People still follows a newer library: no live scope for epoch $epoch")
                    else PeopleReviewOutcome.Refused(
                        "SCOPE_REPLACED", "People permission or repository scope is no longer current")
                else -> try {
                    if (store.setPersonCoverOverride(epoch, person, selectedFaceUid)) null
                    else PeopleReviewOutcome.Refused("STALE_SNAPSHOT",
                        "Store rejected the cover: changed People epoch or model, or not this person's face")
                } catch (error: SQLException) {
                    PeopleReviewOutcome.Refused("COMMIT_EXCEPTION", error.toString(), error)
                } catch (error: IllegalArgumentException) {
                    PeopleReviewOutcome.Refused("COMMIT_EXCEPTION", error.toString(), error)
                }
            }.also {
                if (it == null) {
                    // The cover edit advances the People review generation.
                    liveReview = null
                    liveHome = null
                }
            }
        }
        if (refused == null) changed()
        else Log.w("PeopleDiscoveryHost", "Person cover refused ${refused.code}: ${refused.detail}", refused.error)
        return refused
    }

    /** YEARS-1 (#586): "Ignore this person", or no longer. Null when saved, else why it was not. IO only. */
    fun setPersonIgnored(person: PersonKey, ignored: Boolean): PeopleReviewOutcome.Refused? =
        editPerson("Ignore", { store.setPersonIgnored(it, person, ignored) }) {
            it.copy(ignored = if (ignored) it.ignored + person else it.ignored - person)
        }

    /**
     * #2343: "Ignore this person" for a group without a name, or no longer. [faces] are its faces as the page
     * shows them, and [FacesIgnored.faces] the ones that changed: an Undo is this again with those. IO only.
     */
    internal fun setFacesIgnored(faces: Set<NativeFaceObservationId>, ignored: Boolean): FacesIgnored {
        var changed = emptySet<NativeFaceObservationId>()
        val refused = editPerson("Ignore group", { epoch ->
            store.setFacesIgnored(epoch, faces, ignored)?.also { changed = it.faces }?.edit
        }) { it.copy(ignoredFaces = if (ignored) it.ignoredFaces + changed else it.ignoredFaces - changed) }
        return FacesIgnored(changed, refused)
    }

    /** #2343: in how many photos and videos each ignored group is, by its anchor; null while that cannot be read. IO only. */
    internal fun ignoredGroupMedia(epoch: String): Map<String, IgnoredGroupMedia>? = synchronized(reviewLock) {
        val hidden = hiddenInput.keys
        if (hidden == null || !scopeCurrent(epoch) || !photoGrantCurrent()) null
        else store.ignoredGroupMedia(epoch, hidden)
    }

    /** What [setFacesIgnored] did; [refused] says why it did nothing. */
    internal class FacesIgnored(val faces: Set<NativeFaceObservationId>, val refused: PeopleReviewOutcome.Refused?)

    /** YEARS-1 (#586): the birth date the owner typed, or null to clear it. As [setPersonIgnored]. */
    fun setPersonBirthDate(person: PersonKey, born: LocalDate?): PeopleReviewOutcome.Refused? =
        editPerson("Birth date", { store.setPersonBirthDate(it, person, born) }) {
            it.copy(birthDates = if (born != null) it.birthDates + (person to born) else it.birthDates - person)
        }

    /**
     * #1756: the role and associations the owner chose for [person], in place of [opened]. They do
     * not depend on the photo list, so a library that is being read again does not stop it. IO only.
     */
    fun setPersonGroups(person: PersonKey, opened: PersonGroups, chosen: PersonGroups): PersonGroupsEdit =
        editGroups { personGroups.edit(person.value, opened, chosen, it) }.also { outcome ->
            // Taken away by hand: that is a no to offering it again.
            if (outcome is PersonGroupsEdit.Saved) declinedAssociations.add(person.value,
                opened.groups.filter { own -> chosen.groups.none { groupLabelKey(it) == groupLabelKey(own) } })
        }

    /** Undo of one accepted [setPersonGroups]. IO only. */
    fun undoPersonGroups(change: PersonGroupChange): PersonGroupsEdit = editGroups { personGroups.undo(change, it) }

    /** PEOPLE-GROUPS-2 (#2548): [label] is not what [person] belongs to. IO only. */
    fun declineAssociation(person: PersonKey, label: String) = declinedAssociations.add(person.value, listOf(label))

    /** Moves with everything the owner changes in People (who is hidden, ignored, merged, on a photo), not with a scan. */
    private val peopleEdits = AtomicLong()

    /** Who was with whom, and what that was read from. */
    private class Company(val token: CoOccurrenceToken, val edits: Long, val hidden: HiddenInput,
                          val days: CompanyDays, val readAtMs: Long)
    private var company: Company? = null
    private val companyLock = Any()

    /**
     * PEOPLE-GROUPS-2 (#2548): the associations [person] may have, going by whom they are photographed with;
     * none while People cannot say. Blocking, IO only: it reads who is on every photo. A scan changes
     * People every few seconds and hardly ever this, so what was read stays good for a while. It is
     * read again after every change the owner makes: somebody hidden or ignored, or a hidden photo, says nothing.
     */
    fun associationSuggestions(galleryGrant: String?, person: PersonKey): List<AssociationSuggestion> {
        val known = (personGroups.state.value as? PersonGroupsRead.Ready)?.groups ?: return emptyList()
        if (!AssociationSuggestions.possible(known)) return emptyList()
        val days = synchronized(companyLock) {
            // Both before the read: a change during it makes what was read old at once.
            val edits = peopleEdits.get()
            val hidden = hiddenInput
            val token = coOccurrenceToken(galleryGrant).orLog()
            if (token == null || hidden.keys == null) { company = null; return emptyList() }
            company?.takeIf { it.edits == edits && it.hidden === hidden && (it.token == token ||
                it.token.authorizationEpoch == token.authorizationEpoch && it.token.modelVersion == token.modelVersion &&
                clockElapsedMs() - it.readAtMs < COMPANY_GOOD_MS) }?.days
                ?: readCompany(token.authorizationEpoch, hidden.keys)
                    ?.also { company = Company(token, edits, hidden, it, clockElapsedMs()) } ?: return emptyList()
        }
        return AssociationSuggestions.of(person.value, known, days, declinedAssociations.of(person.value))
    }

    /** Who was with whom in the photos and videos that Atlas may show now and the owner did not hide. */
    private fun readCompany(epoch: String, hidden: Set<String>): CompanyDays? {
        val directory = synchronized(lock) { scope?.takeIf { it.epoch == epoch } }?.directory ?: return null
        val started = clockElapsedMs()
        val shared = store.peopleTogether(epoch)
        readStats.togetherRead(clockElapsedMs() - started)
        if (shared == null) {
            Log.i(PEOPLE_DETAILS_TAG, "Who is on a photo together is not known yet: " +
                if (store.peopleFacesPending(epoch)) "the faces of each person are still being written down" else "no readable People")
            return null
        }
        val shown = shared.filter { it.mediaKey !in hidden && directory.placeOf(it.mediaKey) >= 0 }
        if (!scopeCurrent(epoch) || !directory.isCurrent()) return null
        return CompanyDays.of(shown, ZoneId.systemDefault())
    }

    private fun <T> CoOccurrenceResult<T>.orLog(): T? = when (this) {
        is CoOccurrenceResult.Available -> value
        is CoOccurrenceResult.Unavailable -> null.also {
            Log.i("PeopleDiscoveryHost", "No suggested associations now: ${failure.code} at ${failure.stage}: ${failure.detail}")
        }
    }

    private fun editGroups(edit: (named: Set<String>) -> PersonGroupsEdit): PersonGroupsEdit {
        val outcome = synchronized(reviewLock) {
            val named = if (!synchronized(lock) { optedIn } || !photoGrantCurrent()) null
                else ((liveReview ?: servedReview)?.state ?: liveEpoch?.let { currentReview(it)?.state })?.names
            if (named == null) PersonGroupsEdit.Refused("NOT_LOADED", "No review state to check the person against: " +
                "${scopeRefusal(liveEpoch.orEmpty())?.detail ?: "People is between two photo lists"}")
            else edit(named.keyValues())
        }
        if (outcome is PersonGroupsEdit.Refused) Log.w("PeopleDiscoveryHost",
            "Role and association refused ${outcome.code}: ${outcome.detail}", outcome.error)
        return outcome
    }

    private fun Map<PersonKey, String>.keyValues(): Set<String> = keys.mapTo(HashSet()) { it.value }

    /**
     * One edit to a person beside the review facts. It is about the person, not about the photo
     * list it was made on, so it (and its Undo) still counts after a new photo arrived: it goes to
     * the catalogue People serves now. The review snapshot in memory gets the same [change], so
     * nothing reads the whole library's faces again for it.
     */
    private fun editPerson(
        what: String, write: (epoch: String) -> StoredPersonEdit?,
        change: (PeopleClusterReviewState) -> PeopleClusterReviewState
    ): PeopleReviewOutcome.Refused? {
        val refused = synchronized(reviewLock) {
            val epoch = liveEpoch?.takeIf(::scopeCurrent)
                ?: return@synchronized if (retainsPeopleDisplay()) PeopleReviewOutcome.Refused(
                    "NOT_LOADED", "People still follows a newer library: no live epoch")
                else PeopleReviewOutcome.Refused("SCOPE_REPLACED", "People is off, or photo access is not granted now")
            try {
                val edit = write(epoch) ?: stagingEpoch?.takeIf(::committedBehind)?.let(write)
                    ?: return@synchronized PeopleReviewOutcome.Refused("STALE_SNAPSHOT",
                        "Store refused at epoch $epoch: a replaced catalogue, no readable groups, or nobody it is about")
                liveReview = liveReview?.takeIf {
                    it.state.permissionEpoch == epoch && it.storeGeneration == edit.previous
                }?.let {
                    LiveReview(change(it.state).copy(sourceGeneration = "$epoch|${edit.generation}"), edit.generation)
                }?.also { servedReview = it }
                liveHome = null
                null
            } catch (error: SQLException) {
                PeopleReviewOutcome.Refused("COMMIT_EXCEPTION", error.toString(), error)
            } catch (error: IllegalArgumentException) {
                PeopleReviewOutcome.Refused("COMMIT_EXCEPTION", error.toString(), error)
            }
        }
        if (refused == null) { peopleEdits.incrementAndGet(); changed() }
        else Log.w("PeopleDiscoveryHost", "$what refused ${refused.code}: ${refused.detail}", refused.error)
        return refused
    }

    /**
     * YEARS-1 (#586): where [person] is in the photos of the current grant, and the birth date the
     * owner typed. A photo outside the grant or at another revision is left out. Null while People
     * cannot answer ([readServed]). Blocking; IO only.
     */
    internal fun personYears(galleryGrant: String?, person: PersonKey): PersonYearsFaces? =
        readServed(galleryGrant) { s, storeEpoch ->
            store.servedPersonYears(storeEpoch, person)?.let { stored ->
                try { s.directory.authorizedUris(stored.faces.map { FaceMediaKey(it.media.key, it.media.revision) }) }
                catch (_: SecurityException) { null }
                    ?.let { uris -> PersonYearsFaces(stored.born, stored.faces, uris) }
            }
        }

    /**
     * #2028: the faces on [photos], which the caller shows under the current grant: where they are and
     * how good their picture is, not whose they are. A photo at another revision is left out. Null
     * while People cannot answer ([readServed]). Blocking; IO only.
     */
    internal fun photoFaces(galleryGrant: String?, photos: Collection<IndexedMedia>): Map<IndexedMedia, List<HeroFace>>? =
        readServed(galleryGrant) { _, storeEpoch ->
            store.servedPhotoFaces(storeEpoch, photos)?.mapValues { (_, faces) ->
                faces.map { HeroFace(it.box.top, it.box.bottom, it.quality) }
            }
        }

    /**
     * STORY-3 (#2533): the photos and videos of the current grant with each of [tags], from the tags
     * the visual index already has; nothing while that index is off. An item outside the grant or at
     * another revision is left out. Null while People cannot answer ([readServed]). Blocking; IO only.
     */
    internal fun taggedUris(galleryGrant: String?, tags: Collection<String>): Map<String, Set<String>>? {
        if (visualTags == null || !synchronized(lock) { visualOptedIn }) return emptyMap()
        return readServed(galleryGrant) { s, _ ->
            val tagged = visualTags.taggedMedia(tags) ?: return@readServed emptyMap()
            try {
                tagged.mapValues { (_, media) ->
                    s.directory.authorizedUris(media.map { (key, revision) -> FaceMediaKey(key, revision) }).filterNotNullTo(HashSet())
                }
            } catch (e: SecurityException) {
                Log.w("ATLAS_VISUAL", "Story tags outside the live grant", e)
                null
            }
        }
    }

    /** Read through the same active permission and model fence as face crops. IO only. */
    fun currentPersonCover(galleryGrant: String?, person: PersonKey): String? {
        val epoch = displayEpoch(galleryGrant) ?: return null
        return synchronized(reviewLock) {
            if (!scopeCurrent(epoch)) null else store.personCoverOverride(epoch, person)
        }
    }

    /**
     * COVER-2: read a named person's effective best shot, even when hidden
     * from the People-home projection. Both the live Android grant and store
     * epoch must still match; never cache a face UID beyond that scope.
     * Blocking; IO only.
     */
    fun currentPersonDisplayCover(galleryGrant: String?, person: PersonKey): String? {
        val epoch = displayEpoch(galleryGrant) ?: return null
        return synchronized(reviewLock) {
            if (!scopeCurrent(epoch) || !photoGrantCurrent()) null
            else store.personDisplayCover(epoch, person)
        }
    }

    /** One authorized batch of effective portraits for the Hidden or the Ignored people list. IO only. */
    fun currentLeftOutPersonCovers(epoch: String?, ignored: Boolean): Map<PersonKey, String> {
        if (epoch == null) return emptyMap()
        return synchronized(reviewLock) {
            if (!scopeCurrent(epoch) || !photoGrantCurrent()) emptyMap()
            else if (ignored) store.ignoredPersonCovers(epoch)
            else store.hiddenPersonCovers(epoch)
        }
    }

    /**
     * #62: scoped native names backup, distinct from the old path-bearing
     * format. Both calls are blocking and must run on Dispatchers.IO.
     */
    fun exportNamesBackup(galleryGrant: String?): ByteArray {
        val epoch = displayEpoch(galleryGrant)
            ?: error("People is unavailable; grant photo access and open People first")
        return synchronized(reviewLock) {
            require(scopeCurrent(epoch)) { "People permission changed" }
            val snapshot = store.exportNativeNamesSnapshot(epoch)
                ?: error("People groups are updating; retry after publication")
            require(scopeCurrent(epoch)) { "People permission changed" }
            nl.atlas.gallery.featurepersistence.NativePeopleNamesBackupCodec.encode(snapshot)
        }
    }

    fun importNamesBackup(
        galleryGrant: String?, bytes: ByteArray, approvedChecksum: String
    ): nl.atlas.gallery.featurepersistence.NativePeopleNamesImportResult {
        val codec = nl.atlas.gallery.featurepersistence.NativePeopleNamesBackupCodec
        require(codec.checksum(bytes) == approvedChecksum) {
            "Selected names backup changed after the preview"
        }
        val snapshot = codec.decode(bytes)
        val epoch = displayEpoch(galleryGrant)
            ?: error("People is unavailable; grant photo access and open People first")
        val result = try { synchronized(reviewLock) {
            require(scopeCurrent(epoch)) { "People permission changed" }
            val merged = store.importNativeNamesSnapshot(epoch, snapshot)
            liveReview = null
            liveHome = null
            if (merged.applied > 0 && store.regroupPending(epoch)) {
                var parts = 0
                do {
                    require(scopeCurrent(epoch)) { "People permission changed during restore" }
                    check(store.materializeClusters(epoch)) { "People grouping cannot finish" }
                    parts++
                } while (store.clusterPublicationContinues(epoch) &&
                    parts < MAX_REGROUP_PARTS)
            }
            merged
        } } finally {
            // #447: also when the regrouping fails: the names are in and the live review is gone.
            peopleEdits.incrementAndGet()
            changed()
        }
        return result
    }

    /** A restage can replace the active epoch while a diagnostic read is in progress. */
    private inline fun <T> readCurrentPublication(galleryGrant: String?, read: (String) -> T?): T? {
        val epoch = publishedAvatarEpoch(galleryGrant) ?: return null
        if (!scopeCurrent(epoch)) return null
        return read(epoch)?.takeIf {
            publishedAvatarEpoch(galleryGrant) == epoch && scopeCurrent(epoch)
        }
    }

    /** A live catalogue can still be waiting for its first servable publication. */
    fun publicationReadable(galleryGrant: String?): Boolean =
        readCurrentPublication(galleryGrant, store::peopleReviewGeneration) != null

    /** Aggregate diagnostics and speed tests need no review snapshot or face similarity work. */
    fun publishedPeopleCounts(galleryGrant: String?): PublishedPeopleCounts? =
        readCurrentPublication(galleryGrant, store::publishedPeopleCounts)

    /** A restage may evict the cached home while the committed catalogue is already readable. */
    fun benchmarkHome(galleryGrant: String?): PeopleHomeSummary? =
        readCurrentPublication(galleryGrant) { currentHome(it)?.state }

    /**
     * #580: the People numbers of the current scope (see [PeopleNumbers]):
     * counts of faces, groups and review taps, nothing that names a face or a
     * person. Null while the scope is gone or groups are mid-publication.
     * Blocking and CPU-heavy on a large library; never on the main thread.
     */
    fun peopleNumbers(galleryGrant: String?): PeopleNumbers? {
        val epoch = displayEpoch(galleryGrant) ?: return null
        val state = currentReview(epoch)?.state ?: return null
        val taps = store.peopleReviewTally(epoch) ?: return null
        return PeopleNumbers.of(state.clusters, taps)
    }

    /**
     * PEOPLE-CO-2: build a fresh graph from the current authorized published People
     * snapshot. Blocking; IO only. No cached graph survives this call or a token change.
     */
    fun coOccurrenceGraph(galleryGrant: String?): CoOccurrenceResult<CoOccurrenceGraph> {
        val scoped = synchronized(lock) {
            scope?.takeIf { optedIn && it.galleryGrant == galleryGrant }
        } ?: return CoOccurrenceResult.Unavailable(CoOccurrenceFailure(
            "SCOPE_PROVIDER_CHANGED", "host-scope",
            "There is no current opted-in People scope for the requested gallery grant."
        ))
        if (!scopeCurrent(scoped.epoch) || !scoped.directory.isCurrent()) {
            return CoOccurrenceResult.Unavailable(CoOccurrenceFailure(
                "SCOPE_PROVIDER_CHANGED", "host-scope",
                "The live People permission or media-provider snapshot is no longer current."
            ))
        }
        return CoOccurrenceStoreAdapter(
            store, scoped.epoch, scoped.directory,
            scopeCurrent = { scopeCurrent(scoped.epoch) }
        ).build()
    }

    /**
     * Fresh, cheap token for every graph query. A caller must obtain this again
     * for each pairs/exact request; retaining a token with a graph would defeat
     * stale-snapshot detection. Blocking; IO only.
     */
    fun coOccurrenceToken(galleryGrant: String?): CoOccurrenceResult<CoOccurrenceToken> {
        fun unavailable(code: String, stage: String, detail: String) =
            CoOccurrenceResult.Unavailable(CoOccurrenceFailure(code, stage, detail))
        val scoped = synchronized(lock) {
            scope?.takeIf { optedIn && it.galleryGrant == galleryGrant }
        } ?: return unavailable(
            "SCOPE_PROVIDER_CHANGED", "host-scope",
            "There is no current opted-in People scope for the requested gallery grant."
        )
        if (!scopeCurrent(scoped.epoch) || !scoped.directory.isCurrent()) {
            return unavailable(
                "SCOPE_PROVIDER_CHANGED", "host-scope",
                "The live People permission or media-provider snapshot is no longer current."
            )
        }
        val projection = store.coOccurrenceProjection(scoped.epoch, includeRows = false)
        if (projection is CoOccurrenceStoreProjection.Unavailable) {
            return CoOccurrenceResult.Unavailable(CoOccurrenceFailure(
                projection.failure.code, projection.failure.stage, projection.failure.detail,
                projection.failure.membershipRows, projection.failure.moments
            ))
        }
        projection as CoOccurrenceStoreProjection.Available
        if (!projection.token.publicationServable) return unavailable(
            "PUBLICATION_NOT_SERVABLE", "store-publication",
            "The published People membership is not servable for graph queries."
        )
        if (!scopeCurrent(scoped.epoch) || !scoped.directory.isCurrent()) {
            return unavailable(
                "SCOPE_PROVIDER_CHANGED", "post-token-scope",
                "The live People permission or media-provider snapshot changed during token validation."
            )
        }
        return CoOccurrenceResult.Available(CoOccurrenceToken(
            projection.token.permissionEpoch, projection.token.modelVersion,
            projection.token.reviewGeneration
        ))
    }

    /**
     * #2193: one store read for the live scope of [galleryGrant]. A staged-behind
     * restage commits its epoch in the store before the host swaps to it; in between
     * the store no longer serves the scope's epoch, and [read] (null when its epoch is
     * not served) must not pass for "nothing there". The committed catalogue was built
     * from the same inventory as the scope's directory, so it answers instead
     * ([committedBehind]). A swap during the read starts over on the new scope. Null
     * when People cannot answer yet or the scope is gone; [changes] moves when it can.
     */
    private inline fun <T : Any> readServed(
        galleryGrant: String?, read: (scope: Scope, storeEpoch: String) -> T?
    ): T? {
        repeat(3) {
            val s = synchronized(lock) {
                scope?.takeIf { optedIn && it.galleryGrant == galleryGrant }
            } ?: return null
            if (!scopeCurrent(s.epoch)) return null
            read(s, s.epoch)?.let { return it }
            stagingEpoch?.takeIf(::committedBehind)?.let { staged ->
                read(s, staged)?.let { return it }
            }
        }
        return null
    }

    /**
     * URIs of [person]'s photos under the current grant: confirmed faces and
     * the ones grouping added on its own (#580, stored with membership, so no
     * review snapshot is needed), each resolved through the scope's
     * authorized directory (a photo outside the grant or at another revision
     * is left out). Null while the scope is gone or not readable yet ([readServed]).
     * Blocking; IO only.
     */
    fun personAlbumUris(galleryGrant: String?, person: PersonKey): Set<String>? =
        readServed(galleryGrant) { s, storeEpoch ->
            store.servedPersonMedia(storeEpoch, person)?.let { media ->
                // #2157: one grant window for the whole album, not two checks per photo.
                try { s.directory.authorizedUris(media.map { FaceMediaKey(it.key, it.revision) }) }
                catch (_: SecurityException) { null }
            }?.filterNotNullTo(HashSet())
        }

    /**
     * PEOPLE-FILTER-1 (#2528): the named people on each photo, by URI under the current grant, for
     * the row of faces on a page. [on]: only the photos that also hold this person, which is a
     * small read. Null while the scope is gone or not readable yet ([readServed]). Blocking; IO only.
     */
    fun namedPeopleByPhoto(galleryGrant: String?, on: PersonKey? = null): Map<String, Set<String>>? =
        readServed(galleryGrant) { s, storeEpoch ->
            store.servedNamedPeople(storeEpoch, on)?.let { members ->
                val media = members.keys.toList()
                try { s.directory.authorizedUris(media.map { FaceMediaKey(it.key, it.revision) }) }
                catch (_: SecurityException) { null }?.let { uris ->
                    // Few different groups of people stand on very many photos: one set for each.
                    val groups = HashMap<Set<String>, Set<String>>()
                    HashMap<String, Set<String>>(media.size * 2).also { out ->
                        media.forEachIndexed { i, one -> uris[i]?.let {
                            val here = members.getValue(one)
                            out[it] = groups.getOrPut(here) { here }
                        } }
                    }
                }
            }
        }

    /**
     * #551 person page: the URIs, under the current grant, of the photos and
     * videos that hold [faces] (a person's confirmed faces or one unknown
     * group), each with the faces it holds, so "Remove from this person" can
     * turn selected photos into exact faces. A medium outside the grant or at
     * another revision is left out. Null while the scope is gone or not readable
     * yet ([readServed]). Blocking; IO only.
     */
    fun personPageFaces(
        galleryGrant: String?, faces: Collection<NativeFaceObservationId>
    ): Map<String, Set<NativeFaceObservationId>>? {
        val uids = faces.map { it.localHex }
        return readServed(galleryGrant) { s, storeEpoch ->
            store.servedFaceMedia(storeEpoch, uids)?.let { media ->
                // #2157: resolve each medium once, under one grant window.
                val distinct = media.values.distinct()
                try { s.directory.authorizedUris(distinct.map { FaceMediaKey(it.key, it.revision) }) }
                catch (_: SecurityException) { null }?.let { resolved ->
                    val byMedia = HashMap<IndexedMedia, String?>(distinct.size * 2)
                    for ((i, m) in distinct.withIndex()) byMedia[m] = resolved[i]
                    facesByAuthorizedUri(media) { byMedia[it] }
                }
            }
        }
    }

    /**
     * #553: who is in [photo], for the viewer's details sheet. One cheap
     * per-photo read ([FaceIndexStore.photoFaces]) under the live scope of
     * [galleryGrant]; it never starts a scan or rebuilds clusters. The photo
     * must resolve through the scope's authorized directory to the same URI
     * at the same revision, else nothing is shown. Null while the scope is
     * gone. Blocking; IO only.
     */
    fun photoPeople(galleryGrant: String?, photo: MediaRecord): List<PhotoPerson>? =
        readServed(galleryGrant) { s, storeEpoch -> photoPeople(s, storeEpoch, photo) }

    private fun photoPeople(s: Scope, storeEpoch: String, photo: MediaRecord): List<PhotoPerson>? {
        // #1802: videos too. Their faces are stored per keyframe; the store
        // folds them into one circle per person or group.
        val key = detailsFaceKey(s, photo) ?: return emptyList()
        val faces = try {
            store.servedPhotoFaces(storeEpoch, key.canonicalMediaKey, key.sourceRevision,
                includeVideoFrames = photo.isVideo) ?: return null
        } catch (failure: SQLException) {
            Log.w(PEOPLE_DETAILS_TAG, "Details People read failed for one medium", failure)
            return emptyList()
        }
        // #580: a face grouping added to a named person already reads as that
        // person here (the store keeps the match with its membership row).
        return photoPeopleOf(s.epoch, faces).takeIf { scopeCurrent(s.epoch) }
    }

    /**
     * #1802: whether the face scan has looked at [photo] yet. True when it
     * cannot tell (scope gone, People off, a medium the scan never takes), so
     * Details shows "People not checked yet" only for a medium still waiting
     * in the scan. Blocking; IO only.
     */
    fun photoPeopleChecked(galleryGrant: String?, photo: MediaRecord): Boolean {
        val s = synchronized(lock) {
            scope?.takeIf { optedIn && it.galleryGrant == galleryGrant }
        } ?: return true
        if (!scopeCurrent(s.epoch)) return true
        val key = detailsFaceKey(s, photo) ?: return true
        return try {
            store.mediaChecked(s.epoch, key.canonicalMediaKey, key.sourceRevision) ?: true
        } catch (failure: SQLException) {
            Log.w(PEOPLE_DETAILS_TAG, "Details People scan-state read failed", failure)
            true
        }
    }

    /** The medium's face key, only when it resolves to the same URI under the live scope. */
    private fun detailsFaceKey(s: Scope, photo: MediaRecord): FaceMediaKey? {
        // Same projection as the catalogue publication (rememberPeopleDiscovery).
        val key = try { photo.toFaceVisibleMedia(editorRevision = 0L).toDurableFaceKey() }
            catch (failure: IllegalArgumentException) {
                Log.w(PEOPLE_DETAILS_TAG, "No durable face key for this medium", failure); return null
            } catch (failure: IllegalStateException) {
                Log.w(PEOPLE_DETAILS_TAG, "No durable face key for this medium", failure); return null
            }
        val uri = try { s.directory.authorizedUri(key) } catch (failure: SecurityException) {
            Log.w(PEOPLE_DETAILS_TAG, "Medium not resolvable under the live People scope", failure)
            null
        }
        return key.takeIf { uri == photo.uri }
    }

    /**
     * #553: name the unknown group behind a "+" in the viewer, as the review
     * screen's "Name this group" does (same person key, same reducer and
     * atomic commit through [review]). False when the scope, the group or
     * the name is no longer valid. Blocking; IO only.
     */
    fun nameUnknownCluster(target: PhotoPerson.Unnamed, rawName: String): Boolean {
        val name = photoPersonNameOrNull(rawName) ?: return false
        val anchor = try { NativeFaceObservationId(target.clusterAnchor) }
            catch (_: IllegalArgumentException) { return false }
        val live = currentReview(target.epoch)?.state ?: return false
        val cluster = FaceClusterId(anchor)
        if (live.clusters.unknownClusters.none { it.id == cluster }) return false
        val person = PersonKey("native-" + anchor.localHex)
        if (person in live.names) return false
        return review(PeopleClusterReviewCommand(live,
            PeopleReviewAction.NameCluster(cluster, person, name)))
    }

    /**
     * Unknown-face review page plus the published unknown groups and reviewed
     * people, editable through [review].
     * Null when the run's scope is gone. Blocking; IO only.
     */
    fun reviewPage(galleryGrant: String?, after: IndexedFacePageCursor? = null): PeopleReviewPage? {
        val s = synchronized(lock) {
            scope?.takeIf { optedIn && it.galleryGrant == galleryGrant }
        } ?: return null
        if (!scopeCurrent(s.epoch)) return null
        val bridge = FaceUnknownInboxBridge(store::pendingFaceReviewPage,
            s.directory::authorizedUri, ::scopeCurrent)
        // [after] is only a place in the media order, and stays one in the next catalogue; the
        // page drops it itself when the photo access changes.
        val page = try { bridge.page(s.epoch, after?.copy(permissionEpoch = s.epoch), limit = 50) }
            catch (_: SecurityException) { return null }
        val counts = store.reviewCounts(s.epoch) ?: return null
        val clusters = currentReview(s.epoch)?.state
        // The queue shares the identity snapshot's generation so the screen
        // admits both; pages are still compared by reference.
        val generation = clusters?.sourceGeneration
            ?: "${s.epoch}#${reviewGeneration.incrementAndGet()}"
        val candidates = page.items.mapIndexed { i, face ->
            DetectedFaceReviewCandidate(
                key = DetectedFaceReviewKey(face.nativeFaceUid, face.media.canonicalMediaKey,
                    face.media.sourceRevision, face.detectorVersion, s.epoch, face.ordinal),
                title = "Face ${i + 1}",
                explanation = "Has no name yet."
            )
        }
        val queue = NativeFaceReviewQueue(s.epoch, generation, candidates,
            totalVisibleObservations = maxOf(counts.awaitingReview, candidates.size),
            hasMore = page.nextCursor != null)
        return PeopleReviewPage(queue, clusters, page.nextCursor)
    }

    /** True while the saved user opt-in remains active in this host (a pending refresh keeps it). */
    fun discoveryOptedIn(): Boolean = synchronized(lock) { optedIn }

    /**
     * A small crop of one observation for the review screen (#438), or null.
     * The face's source is resolved through the live scope's authorized
     * directory (grant, key and revision) before any pixel is read, and the
     * scope is checked again after the decode, so a revoked or changed source
     * never yields a crop. Crops live only in a bounded in-memory cache that other
     * photo access or a revoke empties. [large] is the one big face on a page (#1898).
     * Blocking; IO only.
     */
    fun faceCrop(epoch: String?, nativeFaceUid: String, large: Boolean = false): Bitmap? {
        if (epoch == null) return null
        val s = synchronized(lock) { scope?.takeIf { optedIn && it.epoch == epoch } }
            ?: return null
        if (!scopeCurrent(epoch)) return null
        val access = photoAccess(s.galleryGrant) ?: return null
        val location = try { store.faceLocation(epoch, nativeFaceUid) }
            catch (_: SQLException) { null } ?: return null
        val media = FaceMediaKey(location.media.key, location.media.revision)
        val uri = try { s.directory.authorizedUri(media) }
            catch (_: SecurityException) { return null }
        val key = FaceCropKey(access, nativeFaceUid, media.canonicalMediaKey, media.sourceRevision)
        val crop = if (large) largeFaceCrop(key, uri, location.box, location.frameMs) ?: return null
        else faceCrops.get(key) ?: decodeCrop(uri, location.box, location.frameMs)
            ?.also { faceCrops.put(key, it) } ?: return null
        // A revoke may have raced the decode; never hand out a crop past it.
        return crop.takeIf { scopeCurrent(epoch) }
    }

    /**
     * #2486: the crop [faceCrop] gave last for this face, when it is still in memory and [epoch] may
     * still be read: for the first frame of a page that opens again. Reads no disk, so Main may ask.
     * Whether the face is still there, and its photo unchanged, [faceCrop] answers right after.
     */
    fun heldFaceCrop(epoch: String?, nativeFaceUid: String, large: Boolean = false): Bitmap? {
        if (epoch == null) return null
        val s = synchronized(lock) { scope?.takeIf { optedIn && it.epoch == epoch } } ?: return null
        if (!scopeCurrent(epoch)) return null
        val access = photoAccess(s.galleryGrant) ?: return null
        return (if (large) largeFaceCrops else faceCrops).last(access, nativeFaceUid)
    }

    /**
     * IDS-11 (#478): People's face facts for Swap person references, through
     * FaceIndexStore's existing read APIs only (no new People query, no write).
     * Null unless People serves [galleryGrant] now; the returned reads answer
     * no epoch once that scope is revoked or replaced. Blocking; IO only.
     */
    internal fun identityPeopleReads(galleryGrant: String?): PeopleFaceReads? {
        val s = synchronized(lock) { scope?.takeIf { optedIn && it.galleryGrant == galleryGrant } }
            ?: return null
        if (!scopeCurrent(s.epoch)) return null
        val base = FaceIndexStorePeopleReads(store)
        return object : PeopleFaceReads by base {
            override fun activeEpoch(): String? =
                base.activeEpoch()?.takeIf { it == s.epoch && scopeCurrent(it) }
        }
    }

    /**
     * IDS-11 (#478): the authorized photo URI and box of one People face, with
     * the same scope and directory checks as [faceCrop]; null for a video face,
     * a stale epoch or a source outside the grant. Blocking; IO only.
     */
    internal fun identityFaceSource(epoch: String?, nativeFaceUid: String): Pair<String, IndexedFaceBox>? {
        if (epoch == null) return null
        val s = synchronized(lock) { scope?.takeIf { optedIn && it.epoch == epoch } } ?: return null
        if (!scopeCurrent(epoch)) return null
        val location = try { store.faceLocation(epoch, nativeFaceUid) }
            catch (_: SQLException) { null } ?: return null
        if (location.frameMs != null) return null
        val uri = try { s.directory.authorizedUri(FaceMediaKey(location.media.key, location.media.revision)) }
            catch (_: SecurityException) { return null }
        return (uri to location.box).takeIf { scopeCurrent(epoch) }
    }

    /** One at a time: each reads much of a photo into memory before the cut. */
    private fun largeFaceCrop(key: FaceCropKey, uri: String, box: IndexedFaceBox, frameMs: Long?): Bitmap? =
        synchronized(largeFaceCropLock) {
            largeFaceCrops.get(key) ?: try {
                decodeCrop(uri, box, frameMs, large = true)
            } catch (full: OutOfMemoryError) {
                // The page keeps showing the small crop.
                Log.w("PeopleDiscoveryHost", "Large face crop not decoded", full)
                null
            }?.also { largeFaceCrops.put(key, it) }
        }

    // VS-V1c: a video face is cropped from its keyframe at frame_ms.
    private fun decodeCrop(
        uri: String, box: IndexedFaceBox, frameMs: Long?, large: Boolean = false
    ): Bitmap? = try {
        if (large) faceCropDecoder.decodeLarge(uri, box, frameMs) else faceCropDecoder.decodeAt(uri, box, frameMs)
    } catch (stopped: CancellationException) {
        throw stopped
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // A source that vanished or a decoder refusal: the neutral icon.
        null
    }

    /**
     * VS-F2b (#468): search by face over this run's scope, for the gallery
     * publication [galleryGrant]. Read-only: the store's epoch-gated corpus,
     * the scope's authorized directory for every URI, and the scan's own
     * detector/embedder for the query face (never a second model). Every
     * answer is null or empty once the scope is revoked, held or replaced,
     * or once [galleryGrant] (read at every call) names another publication.
     */
    fun faceSearchPort(galleryGrant: () -> String?): FaceSearchPort = SearchPort(null, galleryGrant)

    /**
     * KEEP-2 (#2266): the same port for results that stay on screen while the library changes. They
     * go by [photoAccess], what Android lets ATLAS read now or null, not by their epoch.
     */
    fun faceSearchPort(photoAccess: () -> Any?, galleryGrant: () -> String?): FaceSearchPort =
        SearchPort(photoAccess, galleryGrant)

    private inner class SearchPort(
        private val photoAccess: (() -> Any?)?, private val galleryGrant: () -> String?
    ) : FaceSearchPort {
        override fun access(): Any? {
            val read = photoAccess ?: return liveEpoch()
            return read()?.takeIf { synchronized(lock) { optedIn } && photoGrantCurrent() }
        }

        private fun scope(epoch: String): Scope? {
            val grant = galleryGrant() ?: return null
            return synchronized(lock) {
                scope?.takeIf { optedIn && it.epoch == epoch && it.galleryGrant == grant }
            }?.takeIf { hostScopeCurrent(epoch) }
        }

        // Explicit receiver: inside this class an unqualified scopeCurrent is
        // the override below, which calls scope() again (unbounded recursion).
        private fun hostScopeCurrent(epoch: String) = this@PeopleDiscoveryHost.scopeCurrent(epoch)

        override fun liveEpoch(): String? {
            val grant = galleryGrant() ?: return null
            return synchronized(lock) {
                scope?.takeIf { optedIn && it.galleryGrant == grant }?.epoch
            }?.takeIf(::hostScopeCurrent)
        }

        override fun scopeCurrent(epoch: String): Boolean = scope(epoch) != null

        override fun corpus(epoch: String): FaceSearchCorpus? =
            if (scope(epoch) == null) null else store.faceSearchCorpus(epoch)

        override fun authorizedUri(epoch: String, media: IndexedMedia): String? {
            val s = scope(epoch) ?: return null
            return try { s.directory.authorizedUri(FaceMediaKey(media.key, media.revision)) }
            catch (_: SecurityException) { null }
            catch (_: IllegalArgumentException) { null }
        }

        override fun galleryRows(epoch: String): GalleryRowsByKey? = scope(epoch)?.directory?.galleryRows()

        override fun personName(epoch: String, person: PersonKey): String? =
            // A name only: never load the whole People snapshot for it (OOM fix).
            if (scope(epoch) == null) null else store.personName(epoch, person)

        override fun queryCapture(epoch: String): QueryFaceCapture? {
            val s = scope(epoch) ?: return null
            val locator = synchronized(lock) { inference } ?: return null
            return QueryFaceCapture(readerFor(s.directory), locator, sourceCurrent = { source ->
                source.permissionEpoch == epoch && scope(epoch) != null &&
                    s.directory.sourceRevisionCurrent(source.media)
            })
        }

        private fun key(s: Scope, photo: MediaRecord): FaceMediaKey? {
            if (photo.isVideo) return null
            // Same projection as the catalogue publication (rememberPeopleDiscovery).
            val key = try { photo.toFaceVisibleMedia(editorRevision = 0L).toDurableFaceKey() }
                catch (_: IllegalArgumentException) { return null }
                catch (_: IllegalStateException) { return null }
            val uri = try { s.directory.authorizedUri(key) } catch (_: SecurityException) { null }
            return key.takeIf { uri == photo.uri }
        }

        override fun querySource(epoch: String, photo: MediaRecord): QueryFaceSource? {
            val s = scope(epoch) ?: return null
            return key(s, photo)?.let { QueryFaceSource(it, epoch) }
        }

        override fun indexedFaceCount(epoch: String, photo: MediaRecord): Int {
            val s = scope(epoch) ?: return 0
            val key = key(s, photo) ?: return 0
            return try {
                store.embeddingCount(epoch, key.canonicalMediaKey, key.sourceRevision)
            } catch (failure: SQLException) {
                Log.w("ATLAS_FACE", "indexedFaceCount failed", failure)
                0
            }
        }
    }

    /** Durable LATER / NOT_A_FACE / Undo; the store rechecks epoch and UID. Blocking; IO only. */
    fun decide(command: NativeFaceReviewCommand): Boolean = decideOrRefuse(command) == null

    /** As [decide]: null when the decision is stored, else why it was not (#447). */
    fun decideOrRefuse(command: NativeFaceReviewCommand): PeopleReviewOutcome.Refused? {
        val refused = when {
            !scopeCurrent(command.permissionEpoch) -> PeopleReviewOutcome.Refused(
                "SCOPE_REPLACED", "People permission or repository scope is no longer current")
            !store.reviewObservation(command.permissionEpoch, command.nativeFaceUid,
                command.decision.name) -> PeopleReviewOutcome.Refused("STALE_SNAPSHOT",
                "Store has no such processed face in the active epoch, or no decision to undo")
            else -> null
        }
        if (refused == null) { peopleEdits.incrementAndGet(); changed() }
        else logReviewRefused(command.decision.name, hostRefusalReason(null, null, refused.code), refused)
        return refused
    }
}

/** #447: [reviewRefusedLine] for a refusal in the host, with its full reason. */
private fun logReviewRefused(action: String, reason: String, refused: PeopleReviewOutcome.Refused) {
    Log.w(REVIEW_LOG_TAG, reviewRefusedLine(action, reason, "host") +
        " code=${refused.code} detail=${refused.detail}")
}

/** The log line's reason for a host refusal [code]; [live] is what the host held before the write. */
internal fun hostRefusalReason(
    expected: PeopleClusterReviewState?, live: PeopleClusterReviewState?, code: String
): String = when (code) {
    "SCOPE_REPLACED" -> PeopleReviewRefusal.EPOCH.reason
    "COMMIT_STALE" -> PeopleReviewRefusal.GENERATION.reason
    "STALE_SNAPSHOT" -> (expected?.let {
        peopleReviewRefusal(it, it.permissionEpoch, it.sourceGeneration, live)
    } ?: PeopleReviewRefusal.STALE_SNAPSHOT).reason
    else -> code.lowercase(java.util.Locale.ROOT).replace('_', '-')
}

private const val REVIEW_COPY_WAIT_MS = 5_000L
/** Long enough to look at a few photos and come back to a person; reading it again takes about a second. */
private const val REVIEW_KEPT_MS = 5 * 60_000L

/** Process-owned IO scope so starting or stopping Scan now never dies with a screen composition. */
private val manualScanCommandScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

/**
 * Compose binding shared by MainActivity and the API35 host test. The binding is stable for its
 * host and scope: [status] is read from [statusState] at the point of use, so a status change
 * restarts only the consumer that reads it, never the composable that holds the binding.
 */
internal class PeopleDiscoveryBinding(
    /** Read inside the consumer that needs it; reading it in a shared parent recomposes that parent. */
    val statusState: State<PeopleDiscoveryStatus?>,
    val onStart: () -> Unit,
    val onScanNow: () -> Unit,
    val onPause: () -> Unit,
    val onResume: () -> Unit,
    /** The "Visual search index" switch; off can also delete its data. */
    val onVisualIndex: (enabled: Boolean) -> Unit = {},
    val onDeleteVisualIndex: () -> Unit = {},
    /** LIFE-2 (#1794): stops the active user-initiated foreground Scan now worker. */
    val onStopManualScan: () -> Unit = {}
) {
    val status: PeopleDiscoveryStatus? get() = statusState.value

    /** The same actions over the same status; People data only while it matches the hidden set (#585). */
    @Composable
    fun rememberGatedForHidden(current: Any?): PeopleDiscoveryBinding =
        remember(this, current) {
            PeopleDiscoveryBinding(
                derivedStateOf { statusState.value?.gatedForHidden(current) },
                onStart, onScanNow, onPause, onResume, onVisualIndex, onDeleteVisualIndex,
                onStopManualScan)
        }
}

/**
 * Status follows [PeopleDiscoveryHost.changes] and [galleryGrant]; a new
 * gallery publication is handed to the host off main. [inventory] is the same
 * permission-gated list the gallery shows; face rows are projected lazily on IO.
 */
@Composable
internal fun rememberPeopleDiscovery(
    host: PeopleDiscoveryHost,
    galleryGrant: String?,
    inventory: List<MediaRecord>
): PeopleDiscoveryBinding = rememberPeopleDiscoveryOf(host, galleryGrant, inventory) { list ->
    MediaRecordFaceView(list)
}

@Composable
internal fun <T> rememberPeopleDiscoveryOf(
    host: PeopleDiscoveryHost,
    galleryGrant: String?,
    inventory: List<T>,
    project: (List<T>) -> List<FaceVisibleMedia>
): PeopleDiscoveryBinding {
    val source = CatalogSourceKey(inventory)
    // The host's change counter is collected here, in the producer, not read in composition: a
    // batch tick restarts the read (collectLatest) without recomposing the caller.
    val produced = produceState<PeopleDiscoveryStatus?>(null, host, galleryGrant, source) {
        host.changes.collectLatest {
            // #31: show what the host can serve now first. A publication can take
            // a full restage; its result arrives as a later change.
            // While an opted-in catalogue is still being restored, keep the last
            // value (or "Restoring…") instead of flashing a not-started state.
            // A batch tick normally has the same live publication. The publication handler
            // is then a no-op, so only read status once. Keep the early read for a transition.
            if (!host.serves(galleryGrant)) {
                withContext(Dispatchers.IO) {
                    host.status(galleryGrant).takeIf { host.serves(galleryGrant) || !host.discoveryOptedIn() }
                }?.let { value = shownPeopleStatus(host, value, it, galleryGrant) }
            }
            val published = withContext(Dispatchers.IO) {
                host.onGalleryPublication(galleryGrant) { project(inventory) }
                host.status(galleryGrant)
            }
            value = shownPeopleStatus(host, value, published, galleryGrant)
        }
    }
    // #2389: not beside the start of the app, and at most this often while a scan or answers go on.
    LaunchedEffect(host) { host.changes.collect { delay(REVIEW_COPY_WAIT_MS); host.keepReviewCopy() } }
    LaunchedEffect(host) { host.letGoOfUnusedReview() }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val appContext = LocalContext.current.applicationContext
    DisposableEffect(host, lifecycleOwner) {
        host.setForegroundVisible(
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> host.setForegroundVisible(true)
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP ->
                    host.setForegroundVisible(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            host.setForegroundVisible(false)
        }
    }
    // The actions read the current grant, inventory and projection when they run, so one binding
    // serves every recomposition and a stale closure can never start a scan for an old library.
    val grant = rememberUpdatedState(galleryGrant)
    val items = rememberUpdatedState(inventory)
    val projection = rememberUpdatedState(project)
    return remember(host, scope, appContext) {
        PeopleDiscoveryBinding(
            statusState = derivedStateOf { produced.value?.takeIf { grant.value != null } },
            onStart = {
                val g = grant.value
                val list = items.value
                val projector = projection.value
                if (g != null) scope.launch(Dispatchers.IO) { host.start(g, projector(list)) }
            },
            onScanNow = {
                val g = grant.value
                if (g != null) {
                    val projected = projection.value(items.value)
                    manualScanCommandScope.launch {
                        host.startManualForegroundScan(
                            g,
                            projected,
                            notificationsEnabled = ForegroundWorkSupport.areNotificationsEnabled(appContext)
                        )
                    }
                }
            },
            onPause = { scope.launch(Dispatchers.IO) { host.pause() } },
            onResume = { scope.launch(Dispatchers.IO) { host.resume() } },
            onVisualIndex = { on -> scope.launch(Dispatchers.IO) { host.setVisualIndex(on) } },
            onDeleteVisualIndex = { scope.launch(Dispatchers.IO) { host.deleteVisualIndex() } },
            onStopManualScan = { manualScanCommandScope.launch { host.requestStopManualScan() } }
        )
    }
}

/**
 * #631: why some photos are not in the index, in plain words. MediaStore
 * lists these without a specific volume and positive ID, so no durable key
 * can find them again later; face discovery leaves out the same photos.
 */
internal fun visualIndexLeftOutText(leftOut: Int): String = when {
    leftOut <= 0 -> ""
    leftOut == 1 -> ". 1 photo left out: Android gives it no fixed ID, so Atlas can't find it again"
    else -> ". %,d photos left out: Android gives them no fixed ID, so Atlas can't find them again"
        .format(leftOut)
}

/**
 * What the page of unknown faces shows, for when it is opened again: then that is there in its first
 * frame, to look at, while the page is read anew. Owned above the page, never saved in a Bundle.
 */
internal class ReviewDisplay {
    private var shown: PeopleReviewPage? = null
    private var review: WeakReference<PeopleClusterReviewState>? = null
    private var access: String? = null

    fun keep(page: PeopleReviewPage?, photoAccess: String?) {
        shown = page?.let { PeopleReviewPage(it.queue, null, it.nextCursor) }
        review = page?.clusters?.let(::WeakReference)
        access = photoAccess
    }

    /**
     * Only under the same [photoAccess] ([PeopleDiscoveryHost.photoAccess]), which a new photo does not
     * change. #2580: and only as long as the People host keeps its review, which takes 100 MB.
     */
    fun page(photoAccess: String?): PeopleReviewPage? {
        val page = shown?.takeIf { photoAccess != null && photoAccess == access } ?: return null
        val groups = review ?: return page
        return groups.get()?.let { PeopleReviewPage(page.queue, it, page.nextCursor) }
    }
}

internal val LocalReviewDisplay = staticCompositionLocalOf<ReviewDisplay?> { null }

/**
 * The unknown-face review route: detection decisions are durable (store
 * `face_reviews`), and so is identity review (#434): naming, assigning,
 * splitting, merging and Undo go through [PeopleDiscoveryHost.review], which
 * rechecks the live snapshot and commits names and facts in one transaction.
 */
@Composable
internal fun PeopleReviewRoute(
    host: PeopleDiscoveryHost,
    galleryGrant: String?,
    onClose: () -> Unit,
    /** ONE-6A (#1806): the scan's grant-checked state, for the loading line. */
    scanState: FaceDiscoveryUiState? = null
) {
    // #448/#1536: edge-to-edge Compose already handles the IME; Android's
    // unspecified mode may pan the whole window for an oversized suggestion
    // bringIntoView request, leaving a physical gap above the keyboard.
    // Match AI Edit's scoped resize policy and restore on leaving review.
    val reviewWindow = (LocalContext.current as? Activity)?.window
    DisposableEffect(reviewWindow) {
        if (reviewWindow == null) {
            onDispose { }
        } else {
            val previous = reviewWindow.attributes.softInputMode
            val resize = (previous and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST.inv()) or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            reviewWindow.setSoftInputMode(resize)
            onDispose { reviewWindow.restoreSoftInputMode(previous) }
        }
    }
    val version by host.changes.collectAsState()
    val liveEpoch = remember(version, galleryGrant) { host.displayEpoch(galleryGrant) }
    // [galleryGrant] moves with every new photo; what the person sees and typed stays with this.
    val access = remember(version, galleryGrant) { host.photoAccess(galleryGrant) }
    val keptReview = keptWhileThePhoneTurns()
    val kept = remember(keptReview, access) { keptReview.of(access) }
    val after = kept.after
    var reload by remember { mutableIntStateOf(0) }
    val lastVisit = LocalReviewDisplay.current
    var page by remember(access) { mutableStateOf(lastVisit?.page(access), referentialEqualityPolicy()) }
    // A batch can publish observations/groups without changing the permission
    // epoch. Refresh on the host change signal too, or an initially empty (or
    // temporarily missing) page stays on screen for the entire review visit.
    // Do not expose an old page in the composition before the IO reload starts.
    var loadedVersion by remember { mutableStateOf<Long?>(null) }
    // One tap, one change: from a tap until the page that shows its result is loaded, a second
    // one (Done pressed twice) would only be refused, and say that nothing was changed.
    var sending by remember { mutableStateOf(false) }
    var loadedReload by remember { mutableIntStateOf(0) }
    // PEOPLE-OPEN-1 (#1805): keep the last page of this grant on screen while
    // a newer one loads (a scan signals a change after every batch, so nulling
    // it made the screen fall back to "not ready" most of the time).
    LaunchedEffect(galleryGrant, liveEpoch, after, reload, version) {
        loadedVersion = null
        val asked = reload
        val startedNs = android.os.SystemClock.elapsedRealtimeNanos()
        val fresh = withContext(Dispatchers.IO) { host.reviewPage(galleryGrant, after) }
        Log.i("AtlasPerf", "people.reviewPage ms=" +
            (android.os.SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000 +
            " shown=" + (page != null))
        // None while People still follows a newer library: the page on screen stays, to look at.
        if (fresh != null || !host.retainsPeopleDisplay()) page = fresh
        loadedVersion = version.takeIf { fresh != null }
        loadedReload = asked
    }
    val userEdits = LocalUserEdits.current
    val editFeedback = (LocalContext.current.applicationContext as? AtlasApplication)?.editFeedback
    // #2526: a scan signals several times per batch. The groups on screen can be answered for as long
    // as they are the live ones, so the buttons do not go grey each time the page is read again; they
    // do when the groups were replaced, until the new ones are here.
    fun isLive(shown: PeopleReviewPage, signal: Long): Boolean =
        shown.queue.permissionEpoch == liveEpoch && (loadedVersion == signal ||
            shown.clusters != null && host.liveReview(liveEpoch) === shown.clusters)
    val current = page?.takeIf { isLive(it, version) }
    val displayed = page?.takeIf { access != null && host.retainsPeopleDisplay() }
    SideEffect { lastVisit?.keep(displayed, access) }
    // A face keeps its id in the next catalogue, so its picture comes from the one that is live.
    val cropEpoch = host.publishedAvatarEpoch(galleryGrant) ?: displayed?.queue?.permissionEpoch
    // #447: a refused tap wrote nothing. Say why, in the person page's words, and load the page
    // again: until it holds the live snapshot, every next tap would be refused too.
    fun refused(code: String) {
        editFeedback?.show(personRefusalText(code))
        reload++
    }
    fun settled(refusal: PeopleReviewOutcome.Refused?) {
        sending = false
        if (refusal == null) reload++ else refused(refusal.code)
    }
    // Display hints are only valid for this exact published review generation.
    // Never use a stale home cover after a grant or membership change.
    val coverHints = host.liveHomePeople(liveEpoch)
        ?.takeIf { it.sourceGeneration == displayed?.clusters?.sourceGeneration }
        ?.people?.mapNotNull { (person, data) ->
            runCatching { NativeFaceObservationId(data.coverFaceUid) }.getOrNull()
                ?.let { person to it }
        }?.toMap().orEmpty()
    UnknownFacesReviewScreen(
        queue = displayed?.queue,
        currentPermissionEpoch = displayed?.queue?.permissionEpoch ?: liveEpoch,
        photoAccess = access,
        currentSourceGeneration = displayed?.queue?.sourceGeneration,
        liveReviewStateAtAction = {
            // A tap captured before a same-epoch batch update is stale even
            // before Compose receives the change signal and recomposes.
            page?.takeIf {
                isLive(it, host.changes.value) && host.scopeCurrent(it.queue.permissionEpoch)
            }?.let {
                NativeReviewActionSnapshot(
                    NativeReviewScope(it.queue.permissionEpoch, it.queue.sourceGeneration),
                    it.queue)
            }
        },
        reviewBackendReady = current != null,
        busy = { sending || loadedReload != reload },
        onDecide = { command ->
            sending = true
            userEdits.submit("People decision", { host.decideOrRefuse(command) },
                completed = ::settled, failed = { settled(null) })
        },
        onClose = onClose,
        onNextPage = current?.nextCursor?.let { next -> { kept.after = next } },
        clusterReview = displayed?.clusters,
        refreshing = current == null,
        coverByPerson = coverHints,
        liveClusterReviewAtAction = { host.liveReview(liveEpoch) },
        onClusterReviewCommand = { command ->
            sending = true
            userEdits.submit("People cluster review", { host.reviewWithResult(command) },
                completed = { settled(it as? PeopleReviewOutcome.Refused) }, failed = { settled(null) })
        },
        onRefused = { why -> refused(why.code) },
        clusterFacePreview = { face ->
            FaceCropPreview(host, cropEpoch, face.localHex, "Face preview unavailable")
        },
        clusterFaceLarge = { face ->
            // The small crop until the sharp one is there, or when there is none.
            FaceCropPreview(host, cropEpoch, face.localHex, "Face preview unavailable",
                Modifier.fillMaxSize(), large = true) {
                FaceCropPreview(host, cropEpoch, face.localHex, "Face preview unavailable")
            }
        },
        sourcePreview = { candidate ->
            FaceCropPreview(host, cropEpoch, candidate.key.nativeFaceUid,
                "Photo preview unavailable")
        },
        scanState = scanState?.restrictedToGrant(liveEpoch),
        clearFaces = { group -> rememberClearFaces(host, cropEpoch, group.id, group.members, HEADER_FACES) },
        allFaces = { group -> rememberAllFaces(host, cropEpoch, group.id, group.members) },
        keptReview = keptReview
    )
}

/** ONE-14A (#1898): holds [KeptNewFaces] while the phone turns. In memory only: a restarted app starts anew. */
internal class PeopleReviewModel : ViewModel() {
    var kept = KeptNewFaces()
}

/** Only a turn of the phone opens New faces again as it was; who leaves the page starts anew. */
@Composable
internal fun keptWhileThePhoneTurns(): KeptNewFaces {
    val activity = LocalContext.current as? Activity
    val model: PeopleReviewModel = viewModel()
    DisposableEffect(model) {
        onDispose { if (activity?.isChangingConfigurations != true) model.kept = KeptNewFaces() }
    }
    return model.kept
}

/** The most faces a group's header has room for, in the widest window. */
private const val HEADER_FACES = 17

/**
 * VS-V2: an authorised video's VS-V1a keyframes for the visual index, through
 * the live grant only ([source] is the directory's gated lookup and throws
 * SecurityException once the video is gone). A revoke during sampling throws
 * SecurityException (the step holds); a corrupt, DRM or undecodable video is a
 * typed skip. The returned bitmaps belong to the caller.
 */
internal fun sampleVisualVideo(
    sampler: VideoKeyframeSampler,
    source: (FaceMediaKey) -> FaceVisibleMedia,
    media: VisualMedia
): VisualVideoFrames<Bitmap> {
    val key = FaceMediaKey(media.key, media.revision)
    val row = source(key)
    if (!row.isVideo) throw SecurityException("Not an authorised video")
    val sampled = sampler.sample(
        android.net.Uri.parse(row.uri), row.durationMs,
        VideoMediaRevision(row.providerVersion.orEmpty(), row.generationModified),
        isStillAuthorized = { stillAuthorized(source, key, row) },
        checkActive = { if (Thread.currentThread().isInterrupted) throw InterruptedException() }
    )
    return when (sampled) {
        is VideoKeyframeResult.Skipped ->
            if (sampled.reason != VideoSkipReason.STALE_OR_REVOKED) {
                VisualVideoFrames.Skipped(sampled.reason.name)
            } else if (stillAuthorized(source, key, row)) {
                // The grant still resolves this video, yet the provider refused it
                // (review #486 note 3): the item's failure, counted, never a hold
                // that would stall the video lane for ever.
                VisualVideoFrames.Failed("PROVIDER_REFUSED")
            } else throw SecurityException("Video source revoked while sampling")
        is VideoKeyframeResult.Sampled ->
            VisualVideoFrames.Sampled(sampled.batch.frames.map { VisualKeyframe(it.frameMs, it.bitmap) })
    }
}

private fun stillAuthorized(
    source: (FaceMediaKey) -> FaceVisibleMedia, key: FaceMediaKey, row: FaceVisibleMedia
): Boolean = try { source(key).uri == row.uri } catch (_: SecurityException) { false }

/** Compose keys for one People exclusion generation, including catalogue identity. */
internal data class PeopleHiddenInput(
    val catalogue: CatalogSourceKey, val hidden: Set<String>?, val grant: String?
)

/**
 * Project the persisted volume/row keys directly, including both media kinds.
 * A cached/partial catalogue may not yet contain a hidden row. The persisted
 * key must still exclude its old indexed faces, independently of catalogue
 * publication; this projection is not a permission grant.
 */
internal fun hiddenFaceMediaKeys(hidden: Set<String>): Set<String> {
    val keys = HashSet<String>()
    for (key in hidden) {
        val split = key.lastIndexOf('/')
        if (split <= 0) continue
        val id = key.substring(split + 1).toLongOrNull() ?: continue
        try { keys += FaceMediaSourceKey.canonicalKeysForMediaStoreRow(key.substring(0, split), id) }
        catch (_: IllegalArgumentException) {}
    }
    return keys
}
