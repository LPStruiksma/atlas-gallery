package nl.atlas.gallery

import nl.atlas.gallery.featurenotes.PhotoMemoryMessages
import nl.atlas.gallery.featurenotes.and
import nl.atlas.gallery.featuresearch.PhotoMemoriesOrPhotos
import nl.atlas.gallery.featuresearch.PhotoMemoryChooser
import nl.atlas.gallery.featuresearch.PhotoMemoryQuestion
import nl.atlas.gallery.featuresearch.PhotoMemoryResults
import nl.atlas.gallery.featurecreate.CollagePage
import nl.atlas.gallery.featurecreate.CreateEligibility
import nl.atlas.gallery.featurecreate.CreateKind
import nl.atlas.gallery.featurecreate.CreateSheet
import nl.atlas.gallery.featurecreate.GifPage
import nl.atlas.gallery.featurepersistence.PeopleSafBackupIO
import nl.atlas.gallery.featurepersistence.HiddenMedia
import nl.atlas.gallery.featurepersistence.HiddenMediaStore
import nl.atlas.gallery.featurepersistence.HiddenLiveSet
import nl.atlas.gallery.featurepersistence.NativePeopleNamesPreview

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import androidx.activity.result.IntentSenderRequest
import android.content.pm.PackageManager
import android.os.Build
import nl.atlas.gallery.featuretrash.TrashOp
import nl.atlas.gallery.featuretrash.TrashPlan
import nl.atlas.gallery.featuretrash.TrashRepository
import nl.atlas.gallery.featuretrash.TrashRowState
import nl.atlas.gallery.featuretrash.TrashScreen
import nl.atlas.gallery.featuretrash.asPreviewRecord
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import nl.atlas.gallery.featureintents.ExternalEntry
import nl.atlas.gallery.featureintents.ExternalPickerHost
import nl.atlas.gallery.featureintents.PickResultPlan
import nl.atlas.gallery.featureintents.pickResultIntent
import nl.atlas.gallery.featureintents.ExternalIntentParser
import nl.atlas.gallery.featureintents.ExternalIntentReader
import nl.atlas.gallery.featureintents.ExternalViewerHost
import nl.atlas.gallery.featureintents.SecureReviewRule
import nl.atlas.gallery.featureintents.ReviewUnlock
import nl.atlas.gallery.featureintents.readSecureReviewItem
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import nl.atlas.gallery.featuredesign.GalleryNavigationCodec
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.AtlasSpace
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.memory.MemoryCache
import nl.atlas.gallery.featuremedia.FileMarkStore
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.SharpThumbnails
import nl.atlas.gallery.featuremedia.microThumbnailsAllowed
import nl.atlas.gallery.featuremedia.MicroThumbnailWarmer
import nl.atlas.gallery.featuremedia.MicroThumbnailWarmScheduler
import nl.atlas.gallery.featuremedia.microWarmForCatalog
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.gridReadProbe
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.NumberFormat
import java.util.Locale
import androidx.compose.ui.window.Dialog
import java.time.ZoneId
import java.util.UUID
import nl.atlas.gallery.featureaiedit.ui.AiEditScreen
import nl.atlas.gallery.featureaiedit.ui.AiEditWorkingStore
import nl.atlas.gallery.featureidentity.ui.SwapPersonEntry
import nl.atlas.gallery.featureidentity.ui.SwapPersonEntryPorts
import nl.atlas.gallery.featureidentity.ui.SwapPersonMediaCheck
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumShortcuts
import nl.atlas.gallery.featureinsights.InsightsRow
import nl.atlas.gallery.featureinsights.InsightsScope
import nl.atlas.gallery.featureinsights.InsightsUiState
import nl.atlas.gallery.featureinsights.LibraryInsights
import nl.atlas.gallery.featureinsights.LibraryInsightsScreen
import nl.atlas.gallery.featureinsights.computeLibraryInsights
import nl.atlas.gallery.featureinsights.insightsScopeTitle
import nl.atlas.gallery.featureinsights.matches as insightsMatches
import nl.atlas.gallery.featurealbums.AlbumCoverPageSession
import nl.atlas.gallery.featurealbums.AlbumCoverPageCursor
import nl.atlas.gallery.featurealbums.AlbumCoverChoiceProjection
import nl.atlas.gallery.featurealbums.AlbumCoverPreferences
import nl.atlas.gallery.featurealbums.AtlasAlbumCoverChooser
import nl.atlas.gallery.featurealbums.buildAlbumCoverChoices
import nl.atlas.gallery.featurealbums.currentAlbumCoverChoicesOrNull
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.AlbumLoadIssue
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumProjectionSnapshot
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurealbums.customAlbumOrder
import nl.atlas.gallery.featurealbums.albumDisplayName
import nl.atlas.gallery.featurealbums.currentAlbumProjectionOrNull
import nl.atlas.gallery.featurealbums.rememberCollectionsScrollStates
import nl.atlas.gallery.featurealbums.currentCollectionsGrant
import nl.atlas.gallery.featurealbums.collectionsActionCurrent
import nl.atlas.gallery.featurealbums.collectionsActionCheck
import nl.atlas.gallery.featurealbums.AtlasAlbumsScreen
import nl.atlas.gallery.featurealbums.AlbumPickerScreen
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featurealbums.HideAlbumsScreen
import nl.atlas.gallery.featurealbums.HiddenMediaScreen
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.rememberStoryPlaybackState
import nl.atlas.gallery.featurecuration.CurationReviewRequest
import nl.atlas.gallery.featurealbums.buildAlbumSummaries
import nl.atlas.gallery.featurealbums.FilledEmptyPage
import nl.atlas.gallery.featurealbums.FavouritesRoute
import nl.atlas.gallery.featurealbums.favouritesLandingMember
import nl.atlas.gallery.featurealbums.favouritesScope
import nl.atlas.gallery.featurealbums.isKnownFavourite
import nl.atlas.gallery.featurealbums.filledPageTitle
import nl.atlas.gallery.featurealbums.mediaOfType
import nl.atlas.gallery.featurealbums.mediaTypeOf
import nl.atlas.gallery.featurealbums.rememberFilledCollections
import nl.atlas.gallery.featurealbums.showsMediaTypes
import nl.atlas.gallery.featurealbums.rememberFavouritesEmpty
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasFoldWhenScrolled
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuresearch.MediaTypeFacts
import nl.atlas.gallery.featuresearch.AtlasBottomSearchPanel
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import nl.atlas.gallery.featuredesign.AtlasCollectionsSection
import nl.atlas.gallery.featuredesign.AtlasCollectionsSections
import nl.atlas.gallery.featuredesign.CollectionsLanding
import nl.atlas.gallery.featuredesign.CollectionSourceState
import nl.atlas.gallery.featuredesign.atlasShortWindow
import nl.atlas.gallery.featuredesign.collectionsLoadView
import nl.atlas.gallery.featuredesign.nativePeopleSourceState
import nl.atlas.gallery.featurepeopleui.sameRosterGeneration
import nl.atlas.gallery.featurepeopleui.NativePersonCollectionRow
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.recentCollectionMembers
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.LocalAtlasResultClearance
import nl.atlas.gallery.featuredesign.LocalAtlasScaffoldBottomPadding
import nl.atlas.gallery.featuredesign.atlasImePadding
import nl.atlas.gallery.featuredesign.holdsResultRoom
import nl.atlas.gallery.featuredesign.rememberAtlasResultClearance
import nl.atlas.gallery.featuredesign.reportsResultCards
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasDarkRoute
import nl.atlas.gallery.featuredesign.AtlasPhoneThemeLayer
import nl.atlas.gallery.featuredesign.AtlasDayLede
import nl.atlas.gallery.featuredesign.AtlasPageColor
import nl.atlas.gallery.featuredesign.AtlasSystemBarIcons
import nl.atlas.gallery.featuredesign.LocalAtlasDark
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.ReadOnlyComposable
import nl.atlas.gallery.featuregrid.HoldLeavingScreen
import nl.atlas.gallery.featuregrid.PicturesKeeper
import nl.atlas.gallery.featuregrid.anchorOn
import nl.atlas.gallery.featuregrid.dateMillisOf
import nl.atlas.gallery.featuregrid.keepPicturesFor
import nl.atlas.gallery.featuregrid.selectionHere
import nl.atlas.gallery.featuregrid.viewerPhotosFor
import nl.atlas.gallery.featuregrid.AtlasFeatureGrid
import nl.atlas.gallery.featuregrid.awaitReadyUnlessUserDrags
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featuregrid.TimelineDisplayedSlots
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featuregrid.buildGridTimelineIndex
import nl.atlas.gallery.featuregrid.AtlasRatioGallery
import nl.atlas.gallery.featuregrid.isDayStop
import nl.atlas.gallery.featuregrid.GalleryZoomStop
import nl.atlas.gallery.featuregrid.PicturesStartupPreferences
import nl.atlas.gallery.featureperf.LocalPerfA1PhotoDraw
import nl.atlas.gallery.featureperf.PicturesPhotoWitness
import nl.atlas.gallery.featureperf.StartStep
import nl.atlas.gallery.featureperf.photoDrawModifier
import nl.atlas.gallery.featureperf.startSteps
import nl.atlas.gallery.featuregrid.isCurrentFor
import nl.atlas.gallery.featureorganization.SamsungSelectionBottomBar
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featureorganization.BatchTransferGate
import nl.atlas.gallery.featureorganization.gateBatchTransfer
import nl.atlas.gallery.featureorganization.AlbumTransferPlan
import nl.atlas.gallery.featureorganization.AlbumTransferResult
import nl.atlas.gallery.featureorganization.AlbumTransferTarget
import nl.atlas.gallery.featureorganization.MediaStoreAlbumTransfer
import nl.atlas.gallery.featureorganization.AlbumKeyedPreferences
import nl.atlas.gallery.featureorganization.FolderRenameSheet
import nl.atlas.gallery.featureorganization.EmptyFolderChange
import nl.atlas.gallery.featureorganization.emptyFolderNameCheck
import nl.atlas.gallery.featureorganization.physicalFolderKeys
import nl.atlas.gallery.featureorganization.rememberEmptyFolders
import nl.atlas.gallery.featureorganization.withEmptyFolders
import nl.atlas.gallery.featurecollections.NameSheet
import nl.atlas.gallery.featurecollections.AlbumNameCheck
import nl.atlas.gallery.featureorganization.rekeyAlbumPreferences
import nl.atlas.gallery.featureorganization.rememberFolderRenameAvailability
import nl.atlas.gallery.featureorganization.rememberFolderRenameFlow
import nl.atlas.gallery.featureorganization.rememberFolderTrash
import nl.atlas.gallery.featureorganization.rememberFolderTrashOffer
import nl.atlas.gallery.featureorganization.SelectionMoreAction
import nl.atlas.gallery.featureorganization.HiddenUndoMessages
import nl.atlas.gallery.featureorganization.HiddenUndoSnackbarHost
import nl.atlas.gallery.featureorganization.OneMessageLane
import nl.atlas.gallery.featureorganization.ResultsGiveWayToTheirRows
import nl.atlas.gallery.featureorganization.SELECTION_ADD_TO_ALBUM_TAG
import nl.atlas.gallery.featureorganization.SELECTION_REMOVE_FROM_PERSON_TAG
import nl.atlas.gallery.featureorganization.SELECTION_REMOVE_FROM_ALBUM_TAG
import nl.atlas.gallery.featurecollections.AddToAlbumSheet
import nl.atlas.gallery.featurecollections.AlbumActions
import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featurecollections.AlbumNameSheet
import nl.atlas.gallery.featurecollections.AtlasCollection
import nl.atlas.gallery.featurecollections.LivingAlbumRuleBlock
import nl.atlas.gallery.featurecollections.LivingPersonOption
import nl.atlas.gallery.featurecollections.LivingRule
import nl.atlas.gallery.featurecollections.LivingRuleSheet
import nl.atlas.gallery.featurecollections.LivingRuleCodec
import nl.atlas.gallery.featurecollections.LivingFolderOption
import nl.atlas.gallery.featurecollections.livingFolderOptions
import nl.atlas.gallery.featurecollections.livingCategoryOptions
import nl.atlas.gallery.featurecollections.livingAlbumNameFor
import nl.atlas.gallery.featurecollections.livingRuleFromSearch
import nl.atlas.gallery.featurecollections.LivingRulePerson
import nl.atlas.gallery.featurecollections.NewAlbumSheet
import nl.atlas.gallery.featurecollections.livingAlbumSubtitle
import nl.atlas.gallery.featurecollections.rememberLivingAlbumEntries
import nl.atlas.gallery.featurecollections.rememberLivingRuleCount
import nl.atlas.gallery.featurecollections.COLLECTION_ROUTE_PREFIX
import nl.atlas.gallery.featurecollections.COLLECTION_ROUTE_VOLUME
import nl.atlas.gallery.featurecollections.MediaKey
import nl.atlas.gallery.featurecollections.heldFor
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featurecollections.albumEntries
import nl.atlas.gallery.featurecollections.albumNotHereLine
import nl.atlas.gallery.featurecollections.albumsHomeColumnsMinSize
import nl.atlas.gallery.featurecollections.albumsHomeLeadingCount
import nl.atlas.gallery.featurecollections.albumsHomeLeadingItems
import nl.atlas.gallery.featurecollections.collectionRoutePath
import nl.atlas.gallery.featurecollections.collectionUidOfRoute
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultDuration
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.featureorganization.albumNameProblem
import nl.atlas.gallery.featureorganization.albumNameProblemText
import nl.atlas.gallery.featureorganization.albumTransferMessage
import nl.atlas.gallery.featureorganization.newAlbumRelativePath
import nl.atlas.gallery.featureorganization.planAlbumTransfer
import nl.atlas.gallery.featureorganization.MediaLocationConsentDialog
import nl.atlas.gallery.featureorganization.MediaLocationRetryDialog
import nl.atlas.gallery.featureorganization.MediaLocationSettingsDialog
import nl.atlas.gallery.featureorganization.shouldOfferMediaLocation
import nl.atlas.gallery.featureorganization.shouldOpenMediaLocationSettings
import nl.atlas.gallery.featureorganization.SamsungSelectionTopBar
import nl.atlas.gallery.featureorganization.toggleAll
import nl.atlas.gallery.featureorganization.BATCH_LOG
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import nl.atlas.gallery.featureorganization.SelectionRotationState
import nl.atlas.gallery.featureorganization.BatchOperationHost
import nl.atlas.gallery.featureorganization.BatchOperationPanelHost
import nl.atlas.gallery.featureorganization.BatchOperations
import nl.atlas.gallery.featureorganization.BatchRoundAction
import nl.atlas.gallery.featureorganization.BatchScreen
import nl.atlas.gallery.featureorganization.batchShareFailureText
import nl.atlas.gallery.featureorganization.batchShareIntent
import nl.atlas.gallery.featureorganization.batchShareLimit
import nl.atlas.gallery.featureorganization.batchShareLimitText
import nl.atlas.gallery.featureorganization.rememberBatchBusy
import nl.atlas.gallery.featureorganization.resolveBatchSelection
import nl.atlas.gallery.featuregrid.RatioLayout
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleActionAvailability
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHelpQueues
import nl.atlas.gallery.featurepeopleui.PeopleSortChoice
import nl.atlas.gallery.featurepeopleui.PeopleSortKey
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.featurepeopleui.ReviewedPeopleProjection
import nl.atlas.gallery.featurepeopleui.buildReviewedPeopleProjection
import nl.atlas.gallery.featurepeopleui.currentReviewedPeopleProjectionOrNull
import nl.atlas.gallery.featurepeopleui.currentReviewedPeopleCollectionRowsOrNull
import nl.atlas.gallery.featurepeopleui.NativePeopleCollectionProjection
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.LocalSearchControls
import nl.atlas.gallery.featuresearch.personSearchLabel
import nl.atlas.gallery.featuresearch.face.FaceSearchRoute
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.face.FaceSearchStep
import nl.atlas.gallery.featuresearch.scene.Panel
import nl.atlas.gallery.featuresearch.scene.SceneFeedbackUi
import nl.atlas.gallery.featuresearch.scene.rememberSceneSearchHost
import nl.atlas.gallery.featuresearch.visual.AppFindSimilarPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarRoute
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.featuresearch.visual.FindSimilarStep
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.PageFilter
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.featuresearch.SearchStartSummary
import nl.atlas.gallery.featuresearch.favouritesOn
import nl.atlas.gallery.featuresearch.planSearchStart
import nl.atlas.gallery.featuresearch.rememberFavouriteShown
import nl.atlas.gallery.featuresearch.searchedLibrary
import nl.atlas.gallery.featuresearch.withFavouriteShown
import nl.atlas.gallery.featuresearch.LocalSearchHistory
import nl.atlas.gallery.featuresearch.SearchHistoryController
import nl.atlas.gallery.featuresearch.SearchHistoryScope
import nl.atlas.gallery.featuresearch.searchGrantLevel
import nl.atlas.gallery.featuresearch.searchHistoryStoreFor
import nl.atlas.gallery.featuresearch.FacetedSearchSnapshot
import nl.atlas.gallery.featuresearch.currentFacetedSearchOrNull
import nl.atlas.gallery.featuresearch.searchAuthorizedSnapshot
import nl.atlas.gallery.featuresearch.SearchSuggestionKind
import nl.atlas.gallery.featuresearch.SearchSuggestionSource
import nl.atlas.gallery.featuresearch.planLocalSearchSuggestions
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.rememberPeopleListPlaces
import nl.atlas.gallery.featurepeopleui.needsSplittingLists
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeopleui.peopleHomeAlbumsForGrant
import nl.atlas.gallery.featurepeopleui.ReviewReferenceKey
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurestories.rememberStoryScenes

/**
 * The app root background (status bar, Photos, People, person page): the
 * theme's page colour, #0B0D10 in dark and white in light (#662).
 */
internal val DeepBg: Color
    @Composable @ReadOnlyComposable get() = AtlasPageColor
private val Surface: Color
    // #662: unchanged #171B21 in dark; the theme's container colour in light.
    @Composable @ReadOnlyComposable get() =
        if (LocalAtlasDark.current) AtlasTokens.Colors.Shell.DarkSurface else MaterialTheme.colorScheme.surfaceContainer
private val Mint: Color
    @Composable @ReadOnlyComposable get() =
        if (LocalAtlasDark.current) AtlasTokens.Colors.Shell.DarkAccent else MaterialTheme.colorScheme.primary

/**
 * VS-S2b (#468): the published visual index of the live face scope
 * [faceEpoch], for Find similar; null while the "Visual search index" opt-in
 * is off or not yet published.
 */
internal fun visualSearchSource(host: PeopleDiscoveryHost, faceEpoch: String): VisualVectorSource? =
    host.visualSearchSource(faceEpoch)

/**
 * Scope version that travels with every grid, filmstrip, viewer and People
 * preview, and goes into the key of their decoded pictures. It is the grant
 * generation of [DecodedImageFence] (#1209), not the catalogue's own epoch: a
 * new photo must not throw away the pictures already decoded.
 */
internal val LocalGalleryPublicationEpoch = compositionLocalOf { -1L }

/** #555: the micro-thumbnail warmer starts this long after a catalogue is published. */
private const val MICRO_WARM_START_DELAY_MS = 2_000L

/**
 * A freshly emitted gallery/People list is an inventory generation. Compose's
 * default collectAsState uses structural equality and can scan 150k media
 * records on the UI thread. StateFlow already handles its own conflation;
 * only avoid repeating that O(N) list comparison during UI publication.
 */
@Composable
internal fun <T : Any> StateFlow<T>.collectAsIdentityState(): State<T> {
    val flow = this
    val state = remember(flow) {
        mutableStateOf(flow.value, referentialEqualityPolicy())
    }
    LaunchedEffect(flow) {
        flow.collect { next -> state.value = next }
    }
    return state
}

internal enum class PeopleCsvMode { IMPORT_ONCE, LINK_LIVE }
internal data class PendingPeopleCsv(val documentUri: String, val mode: PeopleCsvMode)

/** Explicit consent gate: SAF selection is not a destructive import approval. */
internal data class PeopleCsvReviewState(val pending: PendingPeopleCsv? = null) {
    fun selected(documentUri: String, mode: PeopleCsvMode): PeopleCsvReviewState {
        require(documentUri.startsWith("content://") && documentUri.length > "content://".length) {
            "Choose a content document using Android's document picker"
        }
        return copy(pending = PendingPeopleCsv(documentUri, mode))
    }
    /** Caller MUST install the returned cleared state before executing the approval. */
    fun decide(approved: Boolean): Pair<PeopleCsvReviewState, PendingPeopleCsv?> =
        PeopleCsvReviewState() to pending.takeIf { approved }
}

/**
 * Isolated production Compose consent surface, independently testable without
 * a People database, SAF provider, MediaStore or real private photos.
 */
@Composable
internal fun PeopleCsvApprovalDialog(
    pending: PendingPeopleCsv,
    existingProfiles: Int,
    onCancel: () -> Unit,
    onApprove: () -> Unit
) {
    val linking = pending.mode == PeopleCsvMode.LINK_LIVE
    // A double-tap delivered before recomposition must never approve twice.
    var consumed by remember(pending) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = {
            if (!consumed) {
                consumed = true
                onCancel()
            }
        },
        shape = LapisDialogShape,
        title = { Text("Replace ATLAS People assignments?") },
        text = {
            LapisDialogBody("atlas-people-csv-body") {
                Text(
                    "This replaces every locally saved confirmed face assignment " +
                        "in ATLAS (currently ${existingProfiles} named People profiles) with " +
                        "the selected V4 CSV. Previously imported assignments are not " +
                        "automatically recoverable. Verify your People/settings backup first. " +
                        "The original V4 database and photos will not be changed.\n\n" +
                        if (linking)
                            "Live link: future app resumes may replace ATLAS assignments " +
                                "again when the linked CSV changes."
                        else
                            "One-time import: the existing automatic V4 link will be disabled."
                )
            }
        },
        confirmButton = {
            LapisDialogAction(
                enabled = !consumed,
                onClick = {
                    if (!consumed) {
                        consumed = true
                        onApprove()
                    }
                },
                modifier = Modifier.testTag("atlas-people-csv-confirm")
            ) { Text(if (linking) "Replace and link live" else "Replace once") }
        },
        dismissButton = {
            TextButton(
                enabled = !consumed,
                onClick = {
                    if (!consumed) {
                        consumed = true
                        onCancel()
                    }
                },
                modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .testTag("atlas-people-csv-cancel")
            ) { Text("Cancel, keep People") }
        }
    )
}

/**
 * BRAND-V16 (#802, Quiet Frame v3): app-level dialogs sit on the 22 dp mist
 * secondary surface (the theme's surfaceContainerHigh is mist in both modes),
 * not Material's 28 dp default.
 */
internal val LapisDialogShape = RoundedCornerShape(22.dp)

/**
 * CSV-200 (#1889): a dialog body that scrolls when it does not fit (200% font,
 * landscape) so the text is never cut off and the action slab stays visible.
 */
@Composable
internal fun LapisDialogBody(tag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).testTag(tag),
        content = content
    )
}

/**
 * BRAND-V16 (#802): a dialog's one next step on the lapis action slab (brand
 * fill, white label, 24 dp radius, 48 dp tall), like the shared quiet-state
 * action; Cancel stays a quiet text button beside it.
 */
@Composable
internal fun LapisDialogAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = AtlasSpace.MinimumTarget),
        shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        content = content
    )
}

/**
 * The app's system bars: the page colour behind them with icons that read on
 * it (#584, #662: light icons on dark, dark icons on light). Shared with
 * emulator evidence so a route rendered on its own shows the same legible
 * status bar as in the app.
 */
internal fun applyAtlasSystemBars(window: android.view.Window, dark: Boolean = true) {
    val page = if (dark) android.graphics.Color.rgb(11, 13, 16) else android.graphics.Color.WHITE
    window.statusBarColor = page
    window.navigationBarColor = page
    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = !dark
        isAppearanceLightNavigationBars = !dark
    }
}

/** Whether the phone is set to dark (#662: ATLAS follows it). */
internal fun android.content.res.Configuration.isNightMode(): Boolean =
    (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES

/**
 * PERF-A1A witness for a marked emulator. A drawWithContent after drawContent marks a
 * decoded photo layer in the grant-correct Pictures grid in the Choreographer frame; Window
 * FrameMetrics confirms that *same vsync* completed on the renderer. Neither
 * composition, withFrameNanos nor an Activity launch is treated as a frame.
 * FrameMetrics vsync and System.nanoTime share a monotonic domain; map its
 * completion into elapsedRealtime at callback time for the process origin.
 * No media identifiers or filenames are observed or logged.
 */
internal class PerfA1FrameProbe(
    private val window: android.view.Window,
    /** Synthetic CI witness: logs and the startup matrix. Off in normal builds. */
    val debugWitness: Boolean
) {
    // Snapshot state invalidates a retained Photos draw layer on actual return.
    var drawGeneration by mutableIntStateOf(0)
        private set
    private var photosActive = false
    fun photosActive(active: Boolean) { photosActive = active }
    private var registered = false
    private var mode = "cold"
    private var reported = false
    private var stopped = false
    private var closed = false
    // Each candidate is the exact Choreographer frame which drew the eligible
    // Photos subtree. No guessed nearest-vsync match is accepted.
    private val witnessedFrames = java.util.LinkedHashMap<Long, Boolean>()
    private val choreographer = android.view.Choreographer.getInstance()
    private val diagnosticHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var currentFrameVsyncNs = -1L
    private var matrixPhotoVsyncNs = -1L
    private var matrixPhotoFrameMatched = false
    internal var matrixPhotoDrawObserved = false
        private set

    // Separate from cached-only timing: a first decoded matrix photo can
    // belong to either the cache or fresh inventory. FrameMetrics correlation
    // proves a completed app frame, not the display capture's pixel identity.
    fun noteMatrixPhotoDraw(surface: String, stop: String) {
        if (matrixPhotoDrawObserved) return
        matrixPhotoDrawObserved = true
        matrixPhotoVsyncNs = currentFrameVsyncNs
        Log.i("ATLAS_PICTURES_FRAME",
            "event=decoded_draw pid=${android.os.Process.myPid()} surface=$surface stop=$stop vsync_ns=$matrixPhotoVsyncNs")
    }
    private var diagnosticGeneration = 0
    private var diagnosticsScheduled = false
    private var eligibleDraws = 0
    private var cachedDraws = 0
    private var choreographerCallbacks = 0
    private var metricsCallbacks = 0
    private var exactMatches = 0
    private var evictions = 0
    private var droppedMetrics = 0L
    private var maxLedger = 0
    private var invalidCompletions = 0
    private var nearestMismatchAbsNs = Long.MAX_VALUE
    private var nearestMismatchSignedNs = 0L
    private var originElapsedNs =
        android.os.Process.getStartElapsedRealtime() * 1_000_000L
    private var refreshReported = false
    private var cachedDrawLogged = false
    private var cachedMatchLogged = false

    // At most four numeric snapshots for a PID that has an eligible draw but
    // no completed-frame proof. Retain evidence even when FrameMetrics arrives
    // late; never print an image name, URI or path, or emit per-frame spam.
    private fun scheduleDiagnostics() {
        if (!debugWitness || diagnosticsScheduled) return
        diagnosticsScheduled = true
        val generation = diagnosticGeneration
        for (delayMs in listOf(1_500L, 6_000L, 20_000L, 65_000L)) {
            diagnosticHandler.postDelayed({
                if (generation == diagnosticGeneration && !closed && !stopped && !reported) {
                    val deltaSeen = nearestMismatchAbsNs != Long.MAX_VALUE
                    Log.i("ATLAS_PERF_A1",
                        "event=frame_diag pid=${android.os.Process.myPid()} mode=$mode " +
                        "eligible_draws=$eligibleDraws cached_draws=$cachedDraws " +
                        "choreo_cb=$choreographerCallbacks metric_cb=$metricsCallbacks " +
                        "ledger=${witnessedFrames.size} max_ledger=$maxLedger evicted=$evictions " +
                        "exact=$exactMatches metric_dropped=$droppedMetrics " +
                        "delta_seen=${if (deltaSeen) 1 else 0} " +
                        "nearest_delta_ns=${if (deltaSeen) nearestMismatchSignedNs else 0L} " +
                        "invalid_completion=$invalidCompletions")
                }
            }, delayMs)
        }
    }

    private val frameCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (closed || stopped || reported) return
            choreographerCallbacks++
            currentFrameVsyncNs = frameTimeNanos
            choreographer.postFrameCallback(this)
        }
    }
    private val listener = android.view.Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
        if (!closed && !stopped && matrixPhotoDrawObserved && !matrixPhotoFrameMatched) {
            val actualVsyncNs = frame.getMetric(android.view.FrameMetrics.VSYNC_TIMESTAMP)
            val totalNs = frame.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
            val intendedNs = frame.getMetric(android.view.FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            if (matrixPhotoVsyncNs > 0L && actualVsyncNs == matrixPhotoVsyncNs &&
                totalNs > 0L && intendedNs > 0L) {
                matrixPhotoFrameMatched = true
                Log.i("ATLAS_PICTURES_FRAME",
                    "event=completed pid=${android.os.Process.myPid()} vsync_ns=$actualVsyncNs intended_ns=$intendedNs total_ns=$totalNs dropped=$dropped")
            }
        }
        if (!closed && !stopped && !reported) {
            metricsCallbacks++
            if (dropped > 0) droppedMetrics += dropped.toLong()
            val actualVsyncNs = frame.getMetric(android.view.FrameMetrics.VSYNC_TIMESTAMP)
            val cached = witnessedFrames.remove(actualVsyncNs)
            if (cached != null) {
                exactMatches++
                if (cached && !cachedMatchLogged) {
                    cachedMatchLogged = true
                    if (debugWitness) Log.i("ATLAS_PERF_A1",
                        "event=vsync_match pid=${android.os.Process.myPid()}")
                }
            } else {
                // Diagnostic only. A close timestamp is NEVER accepted as a
                // completed grid frame. Compare against all bounded outstanding
                // draws to distinguish clock mismatch from absent callbacks.
                for (drawVsyncNs in witnessedFrames.keys) {
                    val signed = drawVsyncNs - actualVsyncNs
                    val absolute = if (signed == Long.MIN_VALUE) Long.MAX_VALUE
                        else kotlin.math.abs(signed)
                    if (absolute < nearestMismatchAbsNs) {
                        nearestMismatchAbsNs = absolute
                        nearestMismatchSignedNs = signed
                    }
                }
            }
            if (cached != null) {
                val totalNs = frame.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
                val intendedNs = frame.getMetric(
                    android.view.FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
                val completedNs = intendedNs + totalNs
                val nowNs = System.nanoTime()
                val nowElapsedNs = android.os.SystemClock.elapsedRealtimeNanos()
                val elapsedNs = nowElapsedNs - (nowNs - completedNs) - originElapsedNs
                if (totalNs > 0L && intendedNs > 0L && acceptable(elapsedNs, cached)) {
                    if (debugWitness && mode == "cold") {
                        startupTrace?.mark(StartupPhase.COMPLETE, actualVsyncNs, originElapsedNs + elapsedNs)
                    }
                    report(elapsedNs, cached)
                } else {
                    invalidCompletions++
                }
            }
        }
    }

    private fun acceptable(elapsedNs: Long, cached: Boolean): Boolean =
        elapsedNs > 0L && elapsedNs < 15_000_000_000L && (mode == "warm" || cached)

    private fun report(elapsedNs: Long, cached: Boolean) {
        reported = true
        witnessedFrames.clear()
        choreographer.removeFrameCallback(frameCallback)
        diagnosticHandler.removeCallbacksAndMessages(null)
        unregister()
        val elapsedMs = elapsedNs / 1_000_000.0
        val accepted = if (mode == "cold") PerformanceSession.firstGridFrame(elapsedMs)
            else PerformanceSession.warmGridFrame(elapsedMs)
        if (debugWitness && accepted) Log.i("ATLAS_PERF_A1",
            "mode=$mode pid=${android.os.Process.myPid()} " +
            "elapsed_ms=${String.format(Locale.US, "%.3f", elapsedMs)} " +
            "cached=${if (cached) 1 else 0} draw=grid frame=completed")
    }

    // #1742, #1051: on the emulator Android can lose the FrameMetrics of a finished frame.
    // CanvasContext::draw files a frame for its completion report only after eglSwapBuffers
    // returns, and the emulator's eglSwapBuffers hands the frame over and then waits for the next
    // buffer. When the screen shows the frame during that wait, the report finds nothing filed and
    // is dropped; on a still screen no later frame follows. The commit callback comes from that
    // same draw call, after the same swap, so it proves the same frame. Its time also holds the
    // trip to the main thread, so it only counts when FrameMetrics stays silent for a second.
    // Emulator witness only: normal builds never register it.
    private val commitWatch = android.view.ViewTreeObserver.OnPreDrawListener {
        val vsync = currentFrameVsyncNs
        if (!closed && !stopped && !reported && photosActive && vsync > 0L) {
            window.decorView.viewTreeObserver.registerFrameCommitCallback { committed(vsync) }
        }
        true
    }

    private fun committed(vsync: Long) {
        if (closed || stopped || reported || !witnessedFrames.containsKey(vsync)) return
        val elapsedNs = android.os.SystemClock.elapsedRealtimeNanos() - originElapsedNs
        val generation = diagnosticGeneration
        diagnosticHandler.postDelayed({
            if (generation == diagnosticGeneration && !closed && !stopped && !reported) {
                val cached = witnessedFrames.remove(vsync)
                if (cached != null && acceptable(elapsedNs, cached)) {
                    Log.i("ATLAS_PERF_A1",
                        "event=metrics_lost pid=${android.os.Process.myPid()} mode=$mode " +
                        "metric_cb=$metricsCallbacks completed_by=commit")
                    report(elapsedNs, cached)
                }
            }
        }, 1_000L)
    }
    init { register() }

    private fun register() {
        if (registered) return
        registered = true
        choreographer.postFrameCallback(frameCallback)
        window.addOnFrameMetricsAvailableListener(
            listener, android.os.Handler(android.os.Looper.getMainLooper()))
        if (debugWitness) window.decorView.viewTreeObserver.addOnPreDrawListener(commitWatch)
        // Bound ordinary app sampling when there is no eligible grid.
        if (!debugWitness) diagnosticHandler.postDelayed({
            reported = true
            witnessedFrames.clear()
            unregister()
        }, 15_000L)
    }

    private fun unregister() {
        choreographer.removeFrameCallback(frameCallback)
        if (registered) {
            window.removeOnFrameMetricsAvailableListener(listener)
            if (debugWitness) window.decorView.viewTreeObserver.removeOnPreDrawListener(commitWatch)
            registered = false
        }
    }

    val isWarm: Boolean get() = mode == "warm"
    /** False once this process has nothing left to measure: tile draw
     * callbacks then skip the grant and plan checks entirely. */
    val wantsDraws: Boolean get() = !reported && !stopped && !closed && photosActive
    fun noteDraw(cached: Boolean, confirmedByTicket: Long? = null, publication: GalleryPublishedInventory? = null) {
        if (reported || stopped || closed || !photosActive || (mode == "cold" && !cached)) return
        eligibleDraws++
        if (cached) cachedDraws++
        val vsync = currentFrameVsyncNs
        if (vsync > 0L && !witnessedFrames.containsKey(vsync)) {
            if (debugWitness && mode == "cold" && publication != null) {
                startupTrace?.inventory(StartupPhase.DRAW, publication, vsync)
            }
            if (cached && !cachedDrawLogged) {
                cachedDrawLogged = true
                if (debugWitness) Log.i("ATLAS_PERF_A1",
                    "event=cached_draw pid=${android.os.Process.myPid()} confirmed_by_ticket=${confirmedByTicket ?: "none"}")
            }
            scheduleDiagnostics()
            // Only evict when needed. Diagnostics record whether a delayed
            // FrameMetrics callback lost its witness from this bounded ledger.
            if (witnessedFrames.size >= 120) {
                val oldest = witnessedFrames.keys.iterator()
                if (oldest.hasNext()) {
                    oldest.next()
                    oldest.remove()
                    evictions++
                }
            }
            witnessedFrames[vsync] = cached
            if (witnessedFrames.size > maxLedger) maxLedger = witnessedFrames.size
        }
    }
    fun refreshed(publication: GalleryPublishedInventory) {
        if (debugWitness && !refreshReported) {
            if (mode == "cold") startupTrace?.inventory(StartupPhase.REFRESH, publication)
            refreshReported = true
            Log.i("ATLAS_PERF_A1", "event=refreshed pid=${android.os.Process.myPid()} grant=1")
        }
    }
    fun onStopped() {
        stopped = true
        diagnosticGeneration++
        diagnosticHandler.removeCallbacksAndMessages(null)
        diagnosticsScheduled = false
        witnessedFrames.clear()
        unregister()
        if (debugWitness) Log.i("ATLAS_PERF_A1", "event=stopped pid=${android.os.Process.myPid()}")
    }
    fun onStarted() {
        if (!stopped) return
        stopped = false
        if (!photosActive) {
            reported = true
            return
        }
        mode = "warm"
        originElapsedNs = android.os.SystemClock.elapsedRealtimeNanos()
        witnessedFrames.clear()
        currentFrameVsyncNs = -1L
        reported = false
        cachedDrawLogged = false
        cachedMatchLogged = false
        eligibleDraws = 0
        cachedDraws = 0
        choreographerCallbacks = 0
        metricsCallbacks = 0
        exactMatches = 0
        evictions = 0
        droppedMetrics = 0L
        maxLedger = 0
        invalidCompletions = 0
        nearestMismatchAbsNs = Long.MAX_VALUE
        nearestMismatchSignedNs = 0L
        diagnosticsScheduled = false
        register()
        drawGeneration++
    }
    fun close() {
        closed = true
        diagnosticGeneration++
        diagnosticHandler.removeCallbacksAndMessages(null)
        witnessedFrames.clear()
        unregister()
    }
}
class MainActivity : ComponentActivity() {
    // BENCH-2 (#573): what the starting (or newest) intent asks for. Re-read from
    // getIntent() on every recreation; the caller's URI is never saved anywhere.
    private var externalEntry by mutableStateOf<ExternalEntry?>(null)
    private var secureReviewJob: kotlinx.coroutines.Job? = null
    private var reviewUnlockJob: kotlinx.coroutines.Job? = null
    internal var reviewNowSeconds: () -> Long = { System.currentTimeMillis() / 1000L }

    /** The last value passed to setShowWhenLocked (the platform has no getter); read by tests. */
    @Volatile internal var showWhenLockedApplied: Boolean = false
        private set

    /**
     * Which pick request is current. A new GET_CONTENT / PICK delivered to this
     * Activity (onNewIntent) starts a new session, so nothing chosen for the
     * previous caller carries over; recreation (rotation) keeps the session.
     */
    private var pickSession by mutableIntStateOf(0)

    internal var perfA1Probe: PerfA1FrameProbe? = null

    // Background work gives way while someone is using Atlas ([AtlasInUse]).
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        AtlasInUse.touched()
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        AtlasInUse.touched()
        return super.dispatchKeyEvent(event)
    }

    /** A dialog or sheet is a window of its own: its touches do not come here, its coming and going does. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        AtlasInUse.touched()
        super.onWindowFocusChanged(hasFocus)
    }

    override fun onStart() {
        AtlasInUse.touched()
        super.onStart()
        perfA1Probe?.onStarted()
    }

    override fun onStop() {
        AtlasInUse.left()
        perfA1Probe?.onStopped()
        super.onStop()
    }

    override fun onDestroy() {
        perfA1Probe?.close()
        perfA1Probe = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        startupTrace?.mark(StartupPhase.ACTIVITY)
        startSteps.reached(StartStep.SCREEN)
        super.onCreate(savedInstanceState)
        pickSession = savedInstanceState?.getInt(PICK_SESSION_KEY, 0) ?: 0
        pendingShortcut = AlbumShortcuts.routeFrom(intent)
        if (!acceptExternalIntent(intent)) return
        // Local numeric measurements in all builds; logs only for synthetic CI.
        // Release builds and normal debug sessions never install a listener.
        val debugWitness = perfA1Enabled()
        perfA1Probe = PerfA1FrameProbe(window, debugWitness)
        applyAtlasSystemBars(window, resources.configuration.isNightMode())
        // FLOW-6 (#1938): before the first frame, so the first video never relayouts the window.
        prepareViewerVideoWindow(window)
        android.os.Trace.beginSection("atlas_activity_content")
        try {
            startupTrace?.mark(StartupPhase.CONTENT)
            setContent {
                if (startupTrace != null) {
                    startupTrace?.mark(StartupPhase.COMPOSE)
                    SideEffect { startupTrace?.mark(StartupPhase.COMMIT) }
                }
                val entry = externalEntry ?: return@setContent
                if (entry.opensExternalViewer()) {
                    // Open with / camera review: one item, no catalogue, no scan,
                    // no permission prompt. Back finishes straight to the caller.
                    ExternalViewerHost(entry, onClose = ::finish)
                    return@setContent
                }
                val galleryVm: GalleryViewModel = viewModel()
                val imageScope by decodedImageFence.generation.collectAsState()
            CompositionLocalProvider(LocalGalleryPublicationEpoch provides imageScope,
                LocalUserEdits provides (application as AtlasApplication).userEdits) {
                val dark = isSystemInDarkTheme()
                AtlasSystemBarIcons(dark)
                AtlasGalleryTheme(dark = dark) {
                    // Root background + readable content colour for EVERY route,
                    // including full-screen ones drawn outside the Scaffold
                    // (viewer, cover chooser, Declutter, loading text).
                    Surface(Modifier.fillMaxSize().testTagsAsResourceIdWhenDebuggable(this@MainActivity), color = DeepBg,
                        contentColor = MaterialTheme.colorScheme.onBackground) { CompositionLocalProvider(
                        LocalListsAhead provides galleryVm.listsAhead) {
                        if (entry is ExternalEntry.Pick) {
                            // GET_CONTENT / PICK: the grid in pick mode, nothing else
                            // of the library; the result is answered exactly once.
                            val session = pickSession
                            key(session) {
                                ExternalPickerHost(entry, session, galleryVm, onFinish = ::answerPick)
                            }
                        } else {
                            remember { AtlasAppState(MediaManagement.of(applicationContext)) }.run {
                                WithMediaManagement(mediaManagement) { AtlasApp(galleryVm) }
                            }
                        }
                    } }
                }
            }
        }
            startupTrace?.mark(StartupPhase.REGISTERED)
        } finally {
            android.os.Trace.endSection()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingShortcut = AlbumShortcuts.routeFrom(intent)
        shortcutGeneration++
        acceptExternalIntent(intent, newRequest = true)
    }

    internal var pendingShortcut by mutableStateOf<AlbumBucketKey?>(null)
        private set
    internal var shortcutGeneration by mutableIntStateOf(0)
        private set
    internal fun consumeShortcut(expected: AlbumBucketKey) {
        if (pendingShortcut == expected) pendingShortcut = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(PICK_SESSION_KEY, pickSession)
    }

    /**
     * Parses [intent] and applies its window policy. Only
     * `MediaStore.ACTION_REVIEW_SECURE` may show over the lock screen, and only
     * for as long as that entry is current: any other intent clears it again.
     * A pick for something that is not a photo or video is answered at once
     * with RESULT_CANCELED. Returns false when the Activity is finishing.
     */
    private fun acceptExternalIntent(intent: Intent?, newRequest: Boolean = false): Boolean {
        secureReviewJob?.cancel()
        secureReviewJob = null
        reviewUnlockJob?.cancel()
        reviewUnlockJob = null
        setShowWhenLocked(false)
        showWhenLockedApplied = false
        val entry = ExternalIntentReader.entry(intent)
        if (entry is ExternalEntry.Viewer && entry.kind.secure) {
            // The Activity can be stopped behind the keyguard, with Compose paused.
            // Check independently of frames. Cancellation drops a previous intent's IO result.
            externalEntry = null
            secureReviewJob = lifecycleScope.launch {
                val item = withContext(Dispatchers.IO) {
                    readSecureReviewItem(contentResolver, entry.uri)
                }
                if (isFinishing) return@launch
                val decision = SecureReviewRule.decide(item, reviewNowSeconds())
                if (ExternalIntentParser.showWhenLocked(entry, decision)) {
                    setShowWhenLocked(true)
                    showWhenLockedApplied = true
                } else {
                    requestReviewUnlock(decision.name)
                }
                externalEntry = entry
            }
            return true
        }
        if (entry is ExternalEntry.Rejected && entry.secure) requestReviewUnlock(entry.reason.name)
        if (entry is ExternalEntry.Rejected && entry.pick) {
            setResult(RESULT_CANCELED)
            finish()
            return false
        }
        // A new pick request starts unanswered; RESULT_CANCELED stays the default
        // until Done, so a caller killed or backed out of gets nothing.
        if (entry is ExternalEntry.Pick) {
            pickAnswered = false
            if (newRequest) pickSession++
        }
        externalEntry = entry
        return true
    }

    private fun requestReviewUnlock(reason: String) {
        Log.i("AtlasSecureReview", "Review behind keyguard: $reason")
        val keyguard = getSystemService(KeyguardManager::class.java) ?: return
        val power = getSystemService(PowerManager::class.java)
        reviewUnlockJob = lifecycleScope.launch {
            ReviewUnlock.ask(
                locked = { keyguard.isKeyguardLocked },
                needsCredential = { keyguard.isKeyguardSecure },
                screenOn = { power?.isInteractive != false }
            ) { attempt ->
                Log.i("AtlasSecureReview", "Asking Android to unlock, request $attempt")
                keyguard.requestDismissKeyguard(this@MainActivity, null)
            }
        }
    }

    private companion object {
        const val PICK_SESSION_KEY = "atlas.external.pickSession"
    }

    /** True once a pick was answered; a second Done or Cancel is ignored. */
    private var pickAnswered = false

    /**
     * Answers the caller once: the chosen items with a read grant, or cancelled.
     * [plan] has been checked by [PickResultPlanner] and the provider already.
     */
    private fun answerPick(plan: PickResultPlan?) {
        if (pickAnswered || isFinishing) return
        pickAnswered = true
        if (plan == null) setResult(RESULT_CANCELED) else setResult(RESULT_OK, pickResultIntent(plan))
        finish()
    }
}

/** View/review entries (and their refusals) use the single-item external viewer. */
internal fun ExternalEntry.opensExternalViewer(): Boolean =
    this is ExternalEntry.Viewer || (this is ExternalEntry.Rejected && !pick)

internal fun necessaryPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO
    )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

internal fun readGalleryMediaGrant(context: android.content.Context): GalleryMediaGrant {
    fun granted(name: String) =
        ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED
    val grant = when {
        Build.VERSION.SDK_INT >= 34 -> GalleryMediaGrant(
            granted(Manifest.permission.READ_MEDIA_IMAGES),
            granted(Manifest.permission.READ_MEDIA_VIDEO),
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        )
        Build.VERSION.SDK_INT >= 33 -> GalleryMediaGrant(
            granted(Manifest.permission.READ_MEDIA_IMAGES),
            granted(Manifest.permission.READ_MEDIA_VIDEO),
            false
        )
        else -> {
            val storage = granted(Manifest.permission.READ_EXTERNAL_STORAGE)
            GalleryMediaGrant(storage, storage, false)
        }
    }
    // #1209: whoever sees access shrink first, decoded pictures stop being reusable there and then.
    decodedImageFence.observe(grant)
    return grant
}

/**
 * Large-library sorting happens on Dispatchers.Default, never while Compose
 * draws a frame. The producer's coroutine is cancelled when MediaStore's
 * source generation, sort mode or random seed changes. Consumers must still
 * validate the snapshot to avoid one frame of stale results during relaunch.
 */
@Composable
internal fun rememberAsyncSortedCatalog(
    media: List<MediaRecord>, order: SortOrder, seed: Long
): CatalogSortSnapshot? {
    val result by produceState<CatalogSortSnapshot?>(
        initialValue = null, key1 = CatalogSourceKey(media), key2 = order, key3 = seed
    ) {
        value = null
        value = withContext(Dispatchers.Default) {
            val sortContext = currentCoroutineContext()
            CatalogSortSnapshot(media, order, seed,
                sortMedia(media, order, seed) { sortContext.ensureActive() })
        }
    }
    return result
}

/** The common sort pipeline is keyed by source identity, sort and shuffle seed. */
@Composable
internal fun rememberAsyncSortedCatalog(
    media: List<MediaRecord>, sort: MediaSort, seed: Long,
    opens: ((OpeningLists) -> ListsAhead.Outcome)? = null
): MediaSortSnapshot? {
    val ahead = rememberListAhead(opens)
    val ready = (ahead.ready() as? MediaSortSnapshot)
        ?.takeIf { currentSortedCatalogOrNull(it, media, sort, seed) != null }
    val result by produceState<MediaSortSnapshot?>(
        initialValue = null, key1 = CatalogSourceKey(media), key2 = sort, key3 = seed
    ) {
        value = ready
        if (ready == null) value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            MediaSortSnapshot(media, sort, seed,
                startupStage("sort", { it.size }) {
                    sortMedia(media, sort, seed,
                        cancellationCheckpoint = { worker.ensureActive() })
                })
        }
    }
    val shown = ready ?: result
    ahead.KeepAhead(shown?.sorted) {
        nextOf(media)?.let { next ->
            val sorted = sortMedia(next, sort, seed, cancellationCheckpoint = checkActive)
            ListsAhead.Outcome(MediaSortSnapshot(next, sort, seed, sorted), sorted)
        }
    }
    return shown
}

/** Logcat tag for #568 Copy/Move: stages and exception class names, never paths. */
internal const val TRANSFER_LOG = "ATLAS_TRANSFER"

/** #783: one decision of the batch-selection rebase after a catalogue republication. */
internal data class SelectionRebase(
    val epoch: Long,
    val before: Int,
    val after: Int,
    /** True while the republished list is still an unsettled async placeholder. */
    val deferred: Boolean
)

/**
 * #783 test seam: how a catalogue republication reaches the batch selection.
 * Production never sets [observer]. Instrumented tests use it to wait for one
 * exact republication (a MediaStore change they made, or [GalleryViewModel.refresh])
 * at a chosen moment, e.g. while the Move picker is open, and to prove that no
 * rebase dropped selected items onto a placeholder list. Main thread only;
 * it carries counts and epochs, never media identity.
 */
internal object SelectionRepublicationSeam {
    @Volatile var observer: ((SelectionRebase) -> Unit)? = null
}

/**
 * #568: Photos without hidden albums. Nothing hidden is the same list at
 * zero cost; otherwise one cancellable pass on the Default pool, published
 * only for this exact source list and hidden set (null while it runs).
 */
internal class HiddenAlbumFilterSnapshot(
    private val source: List<MediaRecord>,
    private val hidden: Set<AlbumBucketKey>,
    private val filtered: List<MediaRecord>,
    checkpoint: () -> Unit = {}
) {
    // The filter preserves input order and references. Index only excluded
    // rows, once per membership change, not the whole visible inventory.
    private val excluded = if (filtered === source) null else
        java.util.Collections.newSetFromMap(java.util.IdentityHashMap<MediaRecord, Boolean>()).apply {
            var next = 0
            source.forEachIndexed { index, record ->
                if ((index and 1023) == 0) checkpoint()
                if (next < filtered.size && filtered[next] === record) next++
                else add(record)
            }
        }

    fun currentOrNull(source: List<MediaRecord>, hidden: Set<AlbumBucketKey>): List<MediaRecord>? =
        filtered.takeIf { matches(source, hidden) }

    fun matches(source: List<MediaRecord>, hidden: Set<AlbumBucketKey>): Boolean =
        this.source === source && this.hidden == hidden

    val unfiltered: Boolean get() = excluded == null

    // Sorting is independent of membership. Keep the existing full sort for
    // opened albums/People/Search, and derive Photos in that same order.
    fun orderedPhotos(sorted: List<MediaRecord>, checkpoint: () -> Unit = {}): List<MediaRecord> {
        val drop = excluded ?: return sorted
        val out = ArrayList<MediaRecord>(filtered.size)
        sorted.forEachIndexed { index, record ->
            if ((index and 1023) == 0) checkpoint()
            if (record !in drop) out.add(record)
        }
        return out
    }
}

@Composable
internal fun rememberAsyncHiddenAlbumProjection(
    source: List<MediaRecord>, hidden: Set<AlbumBucketKey>
): HiddenAlbumFilterSnapshot? {
    if (hidden.isEmpty()) return remember(CatalogSourceKey(source)) {
        HiddenAlbumFilterSnapshot(source, hidden, source)
    }
    val ahead = rememberListAhead()
    val ready = (ahead.ready() as? HiddenAlbumFilterSnapshot)?.takeIf { it.matches(source, hidden) }
    val result by produceState<HiddenAlbumFilterSnapshot?>(
        initialValue = null, key1 = CatalogSourceKey(source), key2 = hidden
    ) {
        value = ready
        if (ready == null) value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            val filtered = HiddenAlbums.filterPhotos(source, hidden) { worker.ensureActive() }
            HiddenAlbumFilterSnapshot(source, hidden, filtered) { worker.ensureActive() }
        }
    }
    val shown = ready ?: result?.takeIf { it.matches(source, hidden) }
    ahead.KeepAhead(shown) {
        nextOf(source)?.let { next ->
            ListsAhead.Outcome(HiddenAlbumFilterSnapshot(next, hidden,
                HiddenAlbums.filterPhotos(next, hidden, checkActive), checkActive))
        }
    }
    return shown
}

private class OrderedVisiblePhotosSnapshot(
    val projection: HiddenAlbumFilterSnapshot,
    val sorted: List<MediaRecord>,
    val photos: List<MediaRecord>
)

@Composable
private fun rememberAsyncOrderedVisiblePhotos(
    projection: HiddenAlbumFilterSnapshot?, sorted: List<MediaRecord>?
): List<MediaRecord>? {
    if (projection == null || sorted == null) return null
    if (projection.unfiltered) return sorted
    val ahead = rememberListAhead()
    val ready = (ahead.ready() as? OrderedVisiblePhotosSnapshot)
        ?.takeIf { it.projection === projection && it.sorted === sorted }
    val result by produceState<OrderedVisiblePhotosSnapshot?>(
        initialValue = null, key1 = projection, key2 = CatalogSourceKey(sorted)
    ) {
        value = ready
        if (ready == null) value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            OrderedVisiblePhotosSnapshot(projection, sorted,
                projection.orderedPhotos(sorted) { worker.ensureActive() })
        }
    }
    val shown = (ready ?: result?.takeIf { it.projection === projection && it.sorted === sorted })?.photos
    ahead.KeepAhead(shown) {
        val nextProjection = nextOf(projection)
        val next = nextOf(sorted)
        if (nextProjection == null || next == null) null
        else nextProjection.orderedPhotos(next, checkActive).let {
            ListsAhead.Outcome(OrderedVisiblePhotosSnapshot(nextProjection, next, it), it)
        }
    }
    return shown
}

/**
 * Large MediaStore inventories can include 150k+ rows. Do not scan and sort
 * album paths inside Compose's frame/recomposition; always publish a complete
 * sorted snapshot from Dispatchers.Default, keyed by source reference identity.
 */
@Composable
internal fun rememberAsyncAlbumCatalog(media: List<MediaRecord>): AlbumCatalogSnapshot? {
    val result by produceState<AlbumCatalogSnapshot?>(
        initialValue = null, key1 = CatalogSourceKey(media)
    ) {
        value = null
        value = withContext(Dispatchers.Default) {
            val context = currentCoroutineContext()
            AlbumCatalogSnapshot(media, albumPaths(media) { context.ensureActive() })
        }
    }
    return result
}

/**
 * Selecting a physical album previously filtered all 150k media records
 * synchronously on the Compose UI thread. Keep All at zero-copy latency, but
 * evaluate exact selected-folder membership on the cancellable Default pool.
 */
@Composable
internal fun rememberAsyncAlbumSelection(
    sorted: List<MediaRecord>, album: String?
): AlbumSelectionSnapshot? {
    val result by produceState<AlbumSelectionSnapshot?>(
        initialValue = null, key1 = CatalogSourceKey(sorted), key2 = album
    ) {
        value = null
        value = withContext(Dispatchers.Default) {
            val context = currentCoroutineContext()
            AlbumSelectionSnapshot(sorted, album,
                selectAlbum(sorted, album) { context.ensureActive() })
        }
    }
    return result
}

private data class PersonAlbumRequest(
    val personId: Long?, val blackAndWhiteFolderOnly: Boolean
)

/**
 * Confirmed People virtual albums are exact read-only MediaStore projections.
 * Filtering up to 150k names/paths never blocks Compose touch animations,
 * and generation/request guards reject obsolete People imports or B&W toggles.
 */
@Composable
internal fun rememberAsyncPersonAlbum(
    sorted: List<MediaRecord>, people: List<PersonEntry>,
    personId: Long?, blackAndWhiteFolderOnly: Boolean
): PersonAlbumSnapshot? {
    val result by produceState<PersonAlbumSnapshot?>(
        initialValue = null,
        key1 = CatalogSourceKey(sorted),
        key2 = CatalogSourceKey(people),
        key3 = PersonAlbumRequest(personId, blackAndWhiteFolderOnly)
    ) {
        value = null
        if (personId != null) {
            value = withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                val paths = people.find { it.id == personId }?.imagePaths.orEmpty()
                context.ensureActive()
                val verified = selectAuthorizedReviewedPersonAlbum(
                    sorted, paths, blackAndWhiteFolderOnly,
                    cancellationCheckpoint = { context.ensureActive() })
                PersonAlbumSnapshot(sorted, people, personId, blackAndWhiteFolderOnly, verified)
            }
        }
    }
    return result
}

/**
 * Compute named-People covers and exact accessible-photo counts off main.
 * The worker stores ONLY explicitly confirmed paths rather than indexing
 * every MediaStore record. Source reference identity prevents stale covers
 * after photo permission or imported People changes.
 */
@Composable
internal fun rememberAsyncPeopleCovers(
    media: List<MediaRecord>, people: List<PersonEntry>
): PeopleCoversSnapshot? {
    val state by produceState<PeopleCoversSnapshot?>(
        initialValue = null,
        key1 = CatalogSourceKey(media),
        key2 = CatalogSourceKey(people)
    ) {
        value = null
        if (people.isNotEmpty()) {
            value = withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                buildPeopleCovers(media, people) { context.ensureActive() }
            }
        }
    }
    return state
}

private class SafeReviewedPeopleCards(
    val projection: ReviewedPeopleProjection,
    val authorizedCoversByUri: Map<String, MediaRecord>
)

/**
 * [cards] may be null, and is asked for its projection here and not where the rows are used. #2420: in
 * AtlasApp's largest lambda D8 checked another value for null than [cards], only in the release app, and
 * 0.48.9 crashed when Collections opened. scripts/ci_release_app_opens.sh opens the release app.
 */
private fun currentRowsOf(
    cards: SafeReviewedPeopleCards?, media: List<MediaRecord>, people: List<PersonEntry>,
    permissionEpoch: String?, hiddenAlbums: Set<AlbumBucketKey>
) = currentReviewedPeopleCollectionRowsOrNull(cards?.projection, media, people, permissionEpoch, hiddenAlbums)

@Composable
private fun rememberAsyncReviewedPeopleCards(
    media: List<MediaRecord>, people: List<PersonEntry>,
    permissionEpoch: String, active: Boolean,
    collectionHiddenAlbums: Set<AlbumBucketKey> = emptySet()
): SafeReviewedPeopleCards? {
    var completed by remember {
        mutableStateOf<SafeReviewedPeopleCards?>(null, referentialEqualityPolicy())
    }
    LaunchedEffect(CatalogSourceKey(media), CatalogSourceKey(people), permissionEpoch, active,
        collectionHiddenAlbums) {
        // COLL-LOAD-1 rev 2 (#1798): leaving and reopening People or Collections
        // keeps an exactly current result instead of rebuilding it from nothing.
        if (people.isEmpty()) completed = null
        if (!active || people.isEmpty()) return@LaunchedEffect
        if (completed?.takeIf { it.projection.collectionHiddenAlbums == collectionHiddenAlbums }
                ?.let { currentReviewedPeopleProjectionOrNull(it.projection, media, people,
                    permissionEpoch) } != null) return@LaunchedEffect
        completed = null
        val job = currentCoroutineContext()
        val safe = withContext(Dispatchers.Default) {
            val projection = buildReviewedPeopleProjection(media, people, permissionEpoch,
                isAuthorizedPrimaryImage = ::isAuthorizedReviewedPrimaryImage,
                collectionHiddenAlbums = collectionHiddenAlbums,
                cancellationCheckpoint = { job.ensureActive() })
            val wanted = projection.profiles.mapNotNull { it.coverUri }.toSet()
            val covers = HashMap<String, MediaRecord>(wanted.size)
            media.forEachIndexed { i, record ->
                if ((i and 511) == 0) job.ensureActive()
                if (record.uri in wanted && isAuthorizedReviewedPrimaryImage(record)) {
                    covers[record.uri] = record
                }
            }
            job.ensureActive()
            SafeReviewedPeopleCards(projection, covers)
        }
        job.ensureActive()
        completed = safe
    }
    return completed?.takeIf { active &&
        currentReviewedPeopleProjectionOrNull(it.projection, media, people,
            permissionEpoch) != null
    }
}

private data class SearchRequest(val query: String, val enabled: Boolean)

/**
 * Search 150k metadata rows without blocking touch/keyboard frames.
 * Source and confirmed-People generation keys use reference identity:
 * a fresh MediaStore/People list with equal values still triggers a new scan.
 * The caller validates result provenance before displaying anything.
 */
@Composable
internal fun rememberAsyncGallerySearch(
    media: List<MediaRecord>, people: List<PersonEntry>,
    query: String, enabled: Boolean
): CatalogSearchSnapshot? {
    val snapshot by produceState<CatalogSearchSnapshot?>(
        initialValue = null,
        key1 = CatalogSourceKey(media),
        key2 = CatalogSourceKey(people),
        key3 = SearchRequest(query, enabled)
    ) {
        value = null
        if (enabled && query.isNotBlank()) {
            value = withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                CatalogSearchSnapshot(media, people, query,
                    searchCatalog(media, people, query) { context.ensureActive() })
            }
        }
    }
    return snapshot
}

/**
 * A complete current grant, not Compose's UI thread, drives suggestions. Favourites is offered only
 * when [picturesShown] (what Pictures shows, null while pending) holds one (#1189).
 */
@Composable
internal fun rememberSearchStartSummary(
    media: List<MediaRecord>, picturesShown: List<MediaRecord>?, permissionEpoch: String, allowed: Boolean
): SearchStartSummary? {
    var result by remember {
        mutableStateOf<Pair<List<MediaRecord>, SearchStartSummary>?>(null,
            referentialEqualityPolicy())
    }
    LaunchedEffect(CatalogSourceKey(media), permissionEpoch, allowed) {
        result = null
        if (allowed) {
            val worker = currentCoroutineContext()
            val summary = withContext(Dispatchers.Default) {
                planSearchStart(media, System.currentTimeMillis(),
                    checkpoint = { worker.ensureActive() })
            }
            worker.ensureActive()
            result = media to summary
        }
    }
    val favouriteShown = rememberFavouriteShown(picturesShown)
    return if (allowed && result?.first === media) result?.second?.withFavouriteShown(favouriteShown) else null
}

/** Searches never publish results from an older Android grant or People list. */
@Composable
private fun rememberAsyncFacetedSearch(
    media: List<MediaRecord>, people: List<PersonEntry>,
    filters: LocalSearchFacets, permissionEpoch: String, active: Boolean,
    /** #554: picked native people's URIs; null while they are still resolving. */
    nativePersonUris: Map<String, Set<String>>? = emptyMap(),
    largestFileFloorBytes: Long? = null
): FacetedSearchSnapshot? {
    var current by remember {
        mutableStateOf<FacetedSearchSnapshot?>(null, referentialEqualityPolicy())
    }
    LaunchedEffect(CatalogSourceKey(media), CatalogSourceKey(people),
        filters, permissionEpoch, active, nativePersonUris?.let(::CatalogSourceKey), largestFileFloorBytes) {
        current = null
        if (active && nativePersonUris != null) {
            val job = currentCoroutineContext()
            val result = withContext(Dispatchers.Default) {
                searchAuthorizedSnapshot(media, people, filters, permissionEpoch,
                    faceIndexGeneration = null,
                    mediaVolumeOf = { it.volumeName },
                    cancellationCheckpoint = { job.ensureActive() },
                    nativePersonUris = nativePersonUris,
                    largestFileFloorBytes = largestFileFloorBytes)
            }
            job.ensureActive()
            current = result
        }
    }
    return current?.takeIf {
        it.nativePersonUris === nativePersonUris &&
        it.largestFileFloorBytes == largestFileFloorBytes &&
        currentFacetedSearchOrNull(it, media, people, filters,
            permissionEpoch, faceIndexGeneration = null) != null
    }
}

/**
 * #554: each picked native person's photo URIs under the live grant, read on
 * IO. Empty map when nobody is picked; null while resolving. A person whose
 * album cannot be read (scope gone) is left out, so the search fails closed.
 */
@Composable
private fun rememberNativePersonUris(
    host: PeopleDiscoveryHost, galleryGrant: String?, keys: Set<String>,
    people: PeopleHomeSummary?
): Map<String, Set<String>>? {
    if (keys.isEmpty()) return remember { emptyMap() }
    val resolved by produceState<Pair<Set<String>, Map<String, Set<String>>>?>(
        null, galleryGrant, keys, ReviewReferenceKey(people)
    ) {
        value = null
        value = keys to withContext(Dispatchers.IO) {
            host.awaitServed(galleryGrant)
            buildMap {
                keys.forEach { key ->
                    host.personAlbumUris(galleryGrant, PersonKey(key))?.let { put(key, it) }
                }
            }
        }
    }
    return resolved?.takeIf { it.first == keys }?.second
}

/** ORG-LIVE (#1788): what the screens need to show living albums. Kept out of AtlasApp (JVM method size). */
private class LivingAlbumsWiring(
    val albums: List<AlbumEntry>,
    val people: List<LivingPersonOption>,
    val catalogue: List<MediaRecord>?,
    val personUris: Map<String, Set<String>>?,
    val nameOf: (String) -> String?,
    val setDraftKeys: (Set<String>) -> Unit,
    val retry: () -> Unit
)

/**
 * ORG-LIVE: evaluates every living album over the publication on screen. A
 * picked person's photos are read under the current grant only; until People
 * has loaded a person is not treated as gone (the album says Updating).
 */
@Composable
private fun rememberLivingAlbumsWiring(
    vm: GalleryViewModel,
    stored: List<AlbumEntry>,
    /** Only the roster and its epoch: this gives a value back, so what it reads recomposes its caller. */
    summary: PeopleHomeSummary?,
    epoch: String?,
    discoveryHost: PeopleDiscoveryHost,
    searchGrant: String?,
    published: GalleryPublishedInventory
): LivingAlbumsWiring {
    var draftKeys by remember { mutableStateOf(emptySet<String>()) }
    var retry by remember { mutableStateOf(0) }
    val people = remember(summary, epoch) {
        peopleHomeAlbumsForGrant(summary, epoch, summary?.sourceGeneration)
            .filter { it.name.isNotBlank() }
            .map { LivingPersonOption(it.person.value, it.name, summary?.people?.get(it.person)?.photoCount ?: 0) }
    }
    val keys = remember(stored, draftKeys) {
        stored.flatMapTo(HashSet()) { it.living?.rule?.personKeys.orEmpty() } + draftKeys
    }
    val read = rememberNativePersonUris(discoveryHost, searchGrant, keys, summary)
    val personUris = if (keys.isNotEmpty() && (summary == null || searchGrant == null)) null else read
    val grant = published.scanBoundGrant
    val catalogue = published.items.takeIf { grant?.hasAny == true }
    val nameOf: (String) -> String? = remember(people) { { key -> people.firstOrNull { it.key == key }?.name } }
    val albums = rememberLivingAlbumEntries(stored, catalogue, personUris,
        fullAccess = grant?.let { it.images && it.videos } == true,
        runtime = vm.collections, nameOf = nameOf, retryToken = retry)
    return LivingAlbumsWiring(albums, people, catalogue, personUris, nameOf,
        setDraftKeys = { draftKeys = it }, retry = { retry++ })
}

/** ORG-LIVE frames 03-07: Choose a rule (new living album) or Edit rules (saved one). */
@Composable
private fun LivingRuleSheetHost(
    sheet: String,
    living: LivingAlbumsWiring,
    albumActions: AlbumActions,
    discoveryHost: PeopleDiscoveryHost,
    discovery: PeopleDiscoveryBinding,
    onClose: () -> Unit,
    onOpenAlbum: (AtlasCollection) -> Unit
) {
    val editing = sheet.removePrefix("edit:").takeIf { sheet.startsWith("edit:") }
        ?.let { uid -> living.albums.firstOrNull { it.uid == uid } }
    // ORG-LIVE slice 3: "search:<rule>" comes from Save as living album. The name
    // comes first (New album, living only), then the same rule sheet, filled in.
    val fromSearch = remember(sheet) {
        sheet.removePrefix(LIVING_FROM_SEARCH).takeIf { sheet.startsWith(LIVING_FROM_SEARCH) }
            ?.let { runCatching { LivingRuleCodec.decodeText(it) }.getOrNull() }
    }
    var searchName by rememberSaveable(sheet) { mutableStateOf<String?>(null) }
    val newName = sheet.removePrefix("new:").takeIf { sheet.startsWith("new:") } ?: searchName
    // The album went away meanwhile (Undo of its create, deleted elsewhere): close the sheet.
    if (editing == null && newName == null && fromSearch == null) { LaunchedEffect(sheet) { onClose() }; return }
    val summary = discovery.status?.people
    fun close() { living.setDraftKeys(emptySet()); onClose() }
    // The names were left out of the saved sheet state; fill them in from People.
    val searchRule = fromSearch?.let { rule ->
        rule.copy(people = rule.people.map { it.copy(nameWhenPicked = living.nameOf(it.key) ?: it.nameWhenPicked) })
    }
    if (searchRule != null && newName == null) {
        LaunchedEffect(searchRule) { living.setDraftKeys(searchRule.personKeys) }
        NewAlbumSheet(existing = living.albums.map { it.collection },
            onCreateAlbum = {}, onChooseRules = { searchName = it }, onDismiss = { close() },
            initialName = livingAlbumNameFor(searchRule, living.nameOf), livingOnly = true)
        return
    }
    val options by produceState<Pair<List<LivingFolderOption>, List<SearchQuickFacet>>?>(null, living.catalogue) {
        val records = living.catalogue ?: return@produceState
        val worker = currentCoroutineContext()
        value = withContext(Dispatchers.Default) {
            livingFolderOptions(records) { worker.ensureActive() } to
                livingCategoryOptions(records, System.currentTimeMillis()) { worker.ensureActive() }
        }
    }
    LivingRuleSheet(
        title = if (editing != null) "Edit rules" else "Choose a rule",
        saveLabel = if (editing != null) "Save rules" else "Save",
        initial = editing?.living?.rule ?: searchRule ?: LivingRule(),
        people = living.people,
        countOf = { draft -> rememberLivingRuleCount(draft, living.catalogue, living.personUris) },
        onDraftChange = { draft -> living.setDraftKeys(draft.personKeys) },
        onSave = { rule ->
            close()
            if (editing != null) albumActions.saveRule(editing, rule)
            else if (newName != null) albumActions.createLiving(newName, rule, onOpenAlbum)
        },
        onDismiss = { close() },
        folders = options?.first.orEmpty(),
        categories = options?.second.orEmpty(),
        personAvatar = { person, modifier ->
            val face = summary?.people?.entries?.firstOrNull { it.key.value == person.key }
                ?.value?.coverFaceUid?.let { uid -> runCatching { NativeFaceObservationId(uid) }.getOrNull() }
            if (face != null) FaceCropPreview(discoveryHost, discovery.status?.displayEpoch, face.localHex,
                person.name, imageModifier = modifier, fallback = {
                    Icon(Icons.Filled.Person, null, modifier.padding(6.dp))
                })
            else Icon(Icons.Filled.Person, null, modifier.padding(6.dp))
        }
    )
}

/** livingRuleSheet value prefix for Save as living album: the rule JSON follows, without names. */
internal const val LIVING_FROM_SEARCH = "search:"

/**
 * ORG-LIVE slice 3: the sheet value that opens Save as living album for
 * [rule], or null when there is no rule. People's names are left out: the
 * value lives in saved state, and names come back from People when shown.
 */
internal fun livingFromSearchSheet(rule: LivingRule?): String? = rule?.let { r ->
    LIVING_FROM_SEARCH + LivingRuleCodec.encodeText(r.copy(people = r.people.map { it.copy(nameWhenPicked = "") }))
}

/**
 * ORG-LIVE slice 3: the Save as living album action for a search with
 * [facets] (inside [scope]'s person page, if any), or null when the search
 * holds something a living rule cannot mean exactly. Kept out of AtlasApp.
 */
internal fun livingSaveAction(
    facets: LocalSearchFacets,
    scope: LivingRulePerson? = null,
    open: (String) -> Unit
): (() -> Unit)? = livingFromSearchSheet(livingRuleFromSearch(facets, { null }, scope))?.let { sheet -> { open(sheet) } }

/** Exact, testable route matching; never substitute a filename or folder display name. */
internal fun matchesAlbumRoute(record: MediaRecord, route: AlbumRoute): Boolean {
    // ORG-2 (#1568): a list album is matched by membership, never by path.
    if (route.volumeName == COLLECTION_ROUTE_VOLUME) return false
    // FAV-1 (#1189): Android's own flag decides, never a folder called "Favourites".
    if (route.volumeName == FavouritesRoute.VOLUME) return record.isKnownFavourite()
    // INSIGHT-1 (#587): a Library insights type/year row reuses this route with a
    // scope in the path. One definition of the scope counts and filters.
    if (route.relativePath.startsWith(INSIGHTS_ROUTE_PREFIX)) {
        val scope = InsightsScope.decode(route.relativePath.removePrefix(INSIGHTS_ROUTE_PREFIX))
            ?: return false
        return scope.insightsMatches(record, java.time.ZoneId.systemDefault())
    }
    return record.volumeName == route.volumeName &&
        record.relativePath == route.relativePath &&
        route.mediaFilter.accepts(record)
}

/** Not a MediaStore path (NUL cannot occur in one), so it never equals a real folder. */
internal const val INSIGHTS_ROUTE_PREFIX = "\u0000insights:"
internal const val INSIGHTS_ROUTE_VOLUME = "\u0000insights"

internal class InsightsHolder(val source: List<MediaRecord>, val insights: LibraryInsights)

/**
 * #2303: how far the photos of an open folder may stay on screen while the library changes: the same
 * access, hidden photos and order. When only picked photos are allowed, no further than this publication.
 */
private fun folderPhotosScope(route: AlbumRoute?, grants: GalleryMediaGrant, hiddenKeys: Set<String>?,
    sort: MediaSort, own: GridSortState?, published: GalleryPublishedInventory): List<Any?> =
    listOf(route, grants, hiddenKeys, sort, own?.sourceSort, own?.seed, published.epoch.takeIf { grants.selectionScoped })

/** Explicit scope prevents a same-named folder on another volume from leaking into Albums. */
private class RoutedAlbumSnapshot(
    val source: List<MediaRecord>, val route: AlbumRoute, val selected: List<MediaRecord>,
    val listMembers: Set<MediaKey>?, val facts: MediaTypeFacts?
)

/**
 * The items of [route] in the order of [source], or in the order a type's page opens in (#576). Null while
 * a list album's members or a type's [facts] are not known; [before] itself when these are the same photos.
 */
private fun routedAlbum(
    source: List<MediaRecord>, route: AlbumRoute, listMembers: Set<MediaKey>?, facts: MediaTypeFacts?,
    before: List<MediaRecord>? = null, checkActive: () -> Unit
): RoutedAlbumSnapshot? {
    val isList = route.volumeName == COLLECTION_ROUTE_VOLUME
    val type = mediaTypeOf(route)
    if (isList && listMembers == null || type != null && facts == null) return null
    val selected = if (type != null && facts != null) mediaOfType(source, type, facts, checkActive)
    else source.filterIndexed { index, item ->
        if ((index and 511) == 0) checkActive()
        if (isList) MediaKey(item.volumeName, item.id) in listMembers!! &&
            route.mediaFilter.accepts(item)
        else matchesAlbumRoute(item, route)
    }
    checkActive()
    val same = before != null && before.size == selected.size && before.indices.all { before[it] === selected[it] }
    return RoutedAlbumSnapshot(source, route, if (same) before else selected, listMembers, facts)
}

@Composable
private fun rememberAsyncRoutedAlbumSelection(
    library: List<MediaRecord>, openRoute: AlbumRoute?,
    /** ORG-2: members of the open list album (null while it resolves or for a folder). */
    listMembers: Set<MediaKey>? = null,
    /** FAV-1 (#1189): what Pictures shows (null while pending). Favourites and the types follow its hidden albums. */
    picturesShown: List<MediaRecord>? = null,
    /** COLLECT-1 (#576): what a type's page is filled by; null while it is not known. */
    typeFacts: MediaTypeFacts? = null
): RoutedAlbumSnapshot? {
    val type = mediaTypeOf(openRoute)
    val facts = typeFacts.takeIf { type != null }
    val filled = filledPageTitle(openRoute) != null
    val source = if (filled) picturesShown.orEmpty() else library
    val route = openRoute.takeUnless { filled && picturesShown == null || type != null && facts == null }
    var completed by remember {
        mutableStateOf<RoutedAlbumSnapshot?>(null, referentialEqualityPolicy())
    }
    val ahead = rememberListAhead()
    val ready = (ahead.ready() as? RoutedAlbumSnapshot)?.takeIf {
        it.source === source && it.route == route && it.listMembers == listMembers && it.facts === facts
    }
    LaunchedEffect(CatalogSourceKey(source), route, listMembers, facts) {
        // Only the members of an open list album or the facts of a type changed: its photos stay until the
        // new ones are known, and are the same list when they are the same photos.
        completed = ready ?: completed?.takeIf { it.source === source && it.route == route }
        if (ready == null) {
            val before = completed?.selected
            val job = currentCoroutineContext()
            val made = withContext(Dispatchers.Default) {
                route?.let { routedAlbum(source, it, listMembers, facts, before) { job.ensureActive() } }
            }
            job.ensureActive()
            completed = made
        }
    }
    val shown = ready ?: completed?.takeIf { it.source === source && it.route == route }
    ahead.KeepAhead(shown?.selected) {
        nextOf(source)?.let { next -> route?.let { routedAlbum(next, it, listMembers, facts, checkActive = checkActive) } }
            ?.let { ListsAhead.Outcome(it, it.selected) }
    }
    return shown
}

/** A small, completed Search display derived from exact authorized Album summaries. */
private class SearchChoicesSnapshot(
    val albums: List<AlbumSummary>, val people: List<PersonEntry>,
    val text: String, val accessEpoch: Long,
    val choices: List<SearchSuggestionSource>
)

/**
 * Reuse the off-thread Albums projection, and never perform 150k grouping or
 * name matching on a Compose frame or every IME keystroke.
 */
@Composable
private fun rememberAsyncSearchChoices(
    albums: List<AlbumSummary>, people: List<PersonEntry>,
    text: String, accessEpoch: Long, active: Boolean
): SearchChoicesSnapshot? {
    var completed by remember {
        mutableStateOf<SearchChoicesSnapshot?>(null, referentialEqualityPolicy())
    }
    LaunchedEffect(CatalogSourceKey(albums), CatalogSourceKey(people),
        text, accessEpoch, active) {
        completed = null
        if (!active || text.isBlank()) return@LaunchedEffect
        val job = currentCoroutineContext()
        val choices = withContext(Dispatchers.Default) {
            buildAuthorizedSearchChoiceSources(albums, people, text) {
                job.ensureActive()
            }
        }
        job.ensureActive()
        completed = SearchChoicesSnapshot(albums, people, text, accessEpoch, choices)
    }
    return completed?.takeIf {
        active && it.albums === albums && it.people === people &&
            it.text == text && it.accessEpoch == accessEpoch
    }
}

/** Off-main Albums projection; source *and* grant publication epoch are authority. */
@Composable
private fun rememberAsyncAlbumCards(
    source: List<MediaRecord>, sort: AlbumSort, mediaFilter: AlbumMediaFilter,
    accessEpoch: Long, enabled: Boolean,
    retryEpoch: Int = 0, failureState: MutableState<Boolean>? = null,
    coverPreferences: AlbumCoverPreferences? = null,
    customOrder: List<AlbumBucketKey> = emptyList(),
    customOrderRevision: Long = 0L
): AlbumProjectionSnapshot? {
    val validPreferences = coverPreferences?.currentOrNull(source, accessEpoch)
    val coverRevision = validPreferences?.revision ?: 0L
    val preferredCoverByBucket = validPreferences?.preferredCoverByBucket.orEmpty()
    var completed by remember {
        mutableStateOf<AlbumProjectionSnapshot?>(null, referentialEqualityPolicy())
    }
    val ahead = rememberListAhead()
    // Made from the very list that is published now, so it belongs to this publication.
    val made = (ahead.ready() as? AlbumProjectionSnapshot)
    val ready = remember(made, CatalogSourceKey(source), sort, mediaFilter, coverRevision, accessEpoch,
        customOrderRevision) {
        made?.let {
            AlbumProjectionSnapshot(it.source, it.sort, it.mediaFilter, it.coverRevision, it.albums,
                accessEpoch, it.customOrderRevision)
        }?.takeIf {
            currentAlbumProjectionOrNull(it, source, sort, mediaFilter, coverRevision, accessEpoch,
                customOrderRevision) != null
        }
    }
    LaunchedEffect(CatalogSourceKey(source), sort, mediaFilter,
        accessEpoch, enabled, retryEpoch, coverRevision, customOrderRevision) {
        failureState?.value = false
        val reusable = completed?.takeIf {
            currentAlbumProjectionOrNull(it, source, sort, mediaFilter,
                coverRevision = coverRevision, accessEpoch = accessEpoch,
                customOrderRevision = customOrderRevision) != null
        } ?: ready?.also { completed = it }
        if (!enabled) {
            // Back from a selected album can reuse its exact, unchanged source;
            // revocation changes accessEpoch and discards the old projection.
            if (reusable == null) completed = null
            return@LaunchedEffect
        }
        if (reusable != null) return@LaunchedEffect
        completed = null
        val job = currentCoroutineContext()
        try {
            val cards = withContext(Dispatchers.Default) {
                buildAlbumSummaries(source, sort, checkActive = { job.ensureActive() },
                    mediaFilter = mediaFilter, volumeOf = { it.volumeName },
                    preferredCoverByBucket = preferredCoverByBucket,
                    customOrder = customOrder)
            }
            job.ensureActive()
            completed = AlbumProjectionSnapshot(source, sort, mediaFilter,
                coverRevision = coverRevision, albums = cards, accessEpoch = accessEpoch,
                customOrderRevision = customOrderRevision)
        } catch (cancelled: java.util.concurrent.CancellationException) {
            throw cancelled // A superseding grant never publishes an old result.
        } catch (failure: Exception) {
            // Do not leave a spinner forever on an unexpected catalogue failure.
            // UI exposes an explicit retry, not an invented empty archive.
            // Raw diagnostics (#1798): keep the full exception (type, message, trace).
            Log.w("AtlasCollections", "album cards load failed (" + source.size +
                " items, sort " + sort + ", filter " + mediaFilter + ")", failure)
            job.ensureActive()
            failureState?.value = true
        }
    }
    val current = (ready ?: completed)?.takeIf {
        currentAlbumProjectionOrNull(it, source, sort, mediaFilter,
            coverRevision = coverRevision, accessEpoch = accessEpoch,
            customOrderRevision = customOrderRevision) != null
    }
    // A cover the user chose lasts as long as the publication it was chosen in, so the next has none.
    ahead.KeepAhead(current?.albums, if (!enabled) null else ({
        nextOf(source)?.let { next ->
            val cards = buildAlbumSummaries(next, sort, checkActive = checkActive,
                mediaFilter = mediaFilter, volumeOf = { it.volumeName }, customOrder = customOrder)
            ListsAhead.Outcome(AlbumProjectionSnapshot(next, sort, mediaFilter, coverRevision = 0L,
                albums = cards, customOrderRevision = customOrderRevision), cards)
        }
    }))
    return current?.takeIf { enabled }
}

/**
 * Explicit picker work stays off the UI thread and is cancelled on every
 * source/permission epoch/route/page change. Previously completed pages are
 * never admitted for a different source or cursor.
 */
private class AlbumCoverPageAttempt(
    val source: List<MediaRecord>,
    val epoch: Long,
    val route: AlbumRoute,
    val cursor: AlbumCoverPageCursor?,
    val projection: AlbumCoverChoiceProjection?,
    val failed: Boolean
)

/** An actual provider failure must never look like an endless loading spinner. */
@Composable
private fun rememberAsyncAlbumCoverPage(
    source: List<MediaRecord>, epoch: Long, route: AlbumRoute?,
    cursor: AlbumCoverPageCursor?
): AlbumCoverPageAttempt? {
    var completed by remember {
        mutableStateOf<AlbumCoverPageAttempt?>(null, referentialEqualityPolicy())
    }
    LaunchedEffect(CatalogSourceKey(source), epoch, route, cursor) {
        completed = null
        if (route != null && epoch >= 0L) {
            val worker = currentCoroutineContext()
            try {
                val ready = withContext(Dispatchers.Default) {
                    buildAlbumCoverChoices(source, route, epoch,
                        checkActive = { worker.ensureActive() }, olderThan = cursor)
                }
                worker.ensureActive()
                completed = AlbumCoverPageAttempt(
                    source, epoch, route, cursor, ready, failed = false)
            } catch (cancelled: java.util.concurrent.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                worker.ensureActive()
                completed = AlbumCoverPageAttempt(
                    source, epoch, route, cursor, null, failed = true)
            }
        }
    }
    return if (route == null) null else completed?.takeIf {
        it.source === source && it.epoch == epoch &&
            it.route == route && it.cursor == cursor &&
            (it.failed || currentAlbumCoverChoicesOrNull(
                it.projection, source, epoch, route, cursor) != null)
    }
}

/** NAV-1 (#1808): process-death copy of the one back stack, and its settling. */
@Composable
private fun NavStackHost(vm: GalleryViewModel) {
    val navHost = remember { Any() }
    rememberSaveable(saver = Saver<Unit, List<String>>(
        save = { GalleryNavigationCodec.encode(vm.navView.value) },
        restore = { saved ->
            if (!vm.navRestoreChecked) restoredNavigation(saved)
                .onSuccess { vm.navBase.value = it }
                .onFailure { cause ->
                    // Raw diagnostics: the decoder's own reason and trace, then Pictures.
                    android.util.Log.w("AtlasNav", "NAV-1 saved back stack not restored (" +
                        saved.size + " routes); starting at Pictures", cause)
                }
            Unit
        })) { }
    vm.adoptNavHost(navHost)
    LaunchedEffect(vm) { snapshotFlow { vm.navDraft.value to vm.navHow.value }.collect { vm.settleNav() } }
}

/** A new People roster clears every entry's person filter, not just the shown one. */
@Composable
private fun NavRosterReset(vm: GalleryViewModel, peopleGeneration: String) {
    LaunchedEffect(peopleGeneration) {
        val seen = vm.rotation.personPagesOf
        if (seen != null && seen != peopleGeneration) {
            vm.settleNav()
            vm.navBase.value = vm.navBase.value.mapEntries { it.copy(personFilter = null) }
            vm.rotation.personBwFolderOnly.value = false
        }
        vm.rotation.personPagesOf = peopleGeneration
    }
}

/** A search session is released once no stack entry can return to its results. */
@Composable
private fun NavSessionRelease(
    navigation: nl.atlas.gallery.featuredesign.GalleryNavigation,
    clearFace: () -> Unit,
    clearSimilar: () -> Unit
) {
    val faceKept = navigation.pages.any { it.pageState.faceStep != null }
    val similarKept = navigation.pages.any { it.pageState.similarStep != null }
    LaunchedEffect(faceKept) { if (!faceKept) clearFace() }
    LaunchedEffect(similarKept) { if (!similarKept) clearSimilar() }
}

/**
 * Routes app-owned edit results to the live result host. Kept out of [AtlasApp]
 * so that composable stays under the JVM 64 KB method limit.
 */
@Composable
private fun UserEditFeedbackBinding(selectionResults: SelectionResultMessages) {
    val context = LocalContext.current
    val feedback = remember(context) { (context.applicationContext as AtlasApplication).editFeedback }
    DisposableEffect(selectionResults, feedback) {
        feedback.attach(selectionResults)
        onDispose { feedback.detach(selectionResults) }
    }
}

// Display only. Keep the bounded strips across navigation and rotation, never the
// inventory or action callbacks. An observer publication changes the gallery
// ticket even when the photo permission and the face epoch are unchanged.
internal class PeopleDisplayModel : androidx.lifecycle.ViewModel() {
    class Frame(
        val grant: GalleryMediaGrant,
        val hidden: Set<String>,
        val albums: Set<AlbumBucketKey>,
        val roster: PeopleHomeSummary,
        val strips: Map<PersonKey, List<MediaRecord>>
    )
    var frame: Frame? = null

    /**
     * The last frame, shown again only under the same full-library grant,
     * Hidden set and hidden albums while the host still holds the opt-in.
     * Every library publication restages the face catalogue under a new random
     * epoch, so the face epoch is not part of this check: under an unchanged
     * full grant the same people and photos stay permitted. An authoritative
     * roster always replaces the frame (see [keep]).
     */
    fun held(grant: GalleryMediaGrant, hidden: Set<String>?, albums: Set<AlbumBucketKey>,
             hostRetains: () -> Boolean): Frame? = frame?.takeIf {
        retainable(grant) && hidden != null && it.grant == grant && it.hidden == hidden &&
            it.albums == albums && hostRetains()
    }

    /**
     * Store what People showed. A transient gap (no roster, no gallery ticket,
     * Hidden keys re-read) keeps the last frame instead of wiping it; a lost or
     * narrowed grant, or a turned-off opt-in, drops it at once.
     */
    fun keep(grant: GalleryMediaGrant, hidden: Set<String>?, albums: Set<AlbumBucketKey>,
             roster: PeopleHomeSummary?, strips: Map<PersonKey, List<MediaRecord>>,
             optedIn: Boolean) {
        if (!retainable(grant) || !optedIn) { frame = null; landingRows = null }
        else if (hidden != null && roster != null) frame = Frame(grant, hidden, albums, roster, strips)
    }

    /** The last People rows the Collections landing showed. */
    private var landingRows: List<NativePersonCollectionRow>? = null

    /**
     * Collections landing rows: the current [rows], or while those wait for a
     * reload under a restaged face epoch, the last shown rows for people still
     * in [roster], under their current names. Only while [held] gave a frame,
     * so the same grant, Hidden set, hidden albums and opt-in still hold.
     */
    fun landing(rows: List<NativePersonCollectionRow>?, held: Frame?,
                roster: PeopleHomeSummary?): List<NativePersonCollectionRow>? {
        if (rows != null) { landingRows = rows; return rows }
        if (held == null || roster == null) return null
        return landingRows?.mapNotNull { row ->
            roster.people[row.person]?.let { row.copy(name = it.name) }
        }
    }

    private fun retainable(grant: GalleryMediaGrant) = grant.images && !grant.selectionScoped
}

/** Test-only recomposition counters (AtlasAppRecompositionTest); null, so free, in production. */
internal object AtlasRecompositionProbe {
    @Volatile var onAppBody: (() -> Unit)? = null
    @Volatile var onPicturesGrid: (() -> Unit)? = null
    /** Each status that reached a reader of scan progress. */
    @Volatile var onProgressRead: ((PeopleDiscoveryStatus?) -> Unit)? = null
}

/**
 * A restart scope of its own for the part of the app that reads scan progress. A scan tick
 * restarts this block only, not the app body or the Pictures grid around it.
 */
@Composable
private fun DiscoveryReadScope(content: @Composable () -> Unit) = content()

private class PendingEditor(
    val photo: MediaRecord, val swap: Boolean, val grant: GalleryMediaGrant, val viewer: Any?
)

private sealed interface EditorSource {
    data object Pending : EditorSource
    data object Unavailable : EditorSource
    class Approved(val photo: MediaRecord, val session: String) : EditorSource
}

// Keep one keyed effect per live list, even when a selection retains the previous library.
// Leaving the group cancels the build and releases its table. A new group starts unresolved.
@Composable
private fun rememberMemberships(library: List<MediaRecord>, selection: List<MediaRecord>?)
    : Map<CatalogSourceKey, State<MediaMembershipIndex?>> {
    val indexes = mutableMapOf<CatalogSourceKey, State<MediaMembershipIndex?>>()
    for (source in membershipSources(library, selection)) {
        val identity = CatalogSourceKey(source)
        indexes[identity] = key(identity) {
            produceState<MediaMembershipIndex?>(null) { value = buildMediaMembership(source) }
        }
    }
    return indexes
}

/** HIDE-1 (#585): brings the Hidden set to [keys], from the early read or from disk, until it is known. */
@Composable
private fun ReadHiddenKeys(
    keys: MutableState<Set<String>?>, prefetched: Set<String>?, store: HiddenMediaStore, live: HiddenLiveSet
) {
    val context = LocalContext.current
    LaunchedEffect(prefetched) {
        if (keys.value == null && prefetched != null) keys.value = prefetched
    }
    LaunchedEffect(store) {
        var attempt = 0
        while (keys.value == null) {
            val read = withContext(Dispatchers.IO) { store.readOrNull() }
            live.seedFromDisk(read)
            if (keys.value == null) keys.value = live.keys.value
            if (keys.value == null) {
                if (attempt++ == 0) Toast.makeText(context,
                    "Couldn't load hidden items. Try again.", Toast.LENGTH_SHORT).show()
                delay(2_000L)
            }
        }
    }
}

@Composable
private fun AtlasAppState.AtlasApp(vm: GalleryViewModel = viewModel()) {
    SideEffect { AtlasRecompositionProbe.onAppBody?.invoke() }
    val context = LocalContext.current
    // VIDEO-AUTO (#1652): read per activation, so a Settings change applies to the next video.
    val viewerVideoAutoplay = remember(context) { ViewerVideoAutoplay.fromPrefs(context) }
    val perfA1Probe = (context as? MainActivity)?.perfA1Probe
    // The source list and successful grant epoch MUST be collected together.
    // Collecting two StateFlows separately can expose an obsolete album for
    // a frame after the grant-completion signal arrives ahead of its list.
    // VIEW-R4 (#2310): news waits while the open photo is on its way back to the grid.
    val shownInventory = rememberShownInventory(vm.publishedInventory)
    val publishedGallery by shownInventory
    startupTrace?.inventory(StartupPhase.OBSERVED, publishedGallery)
    val people by vm.people.collectAsIdentityState()
    val v4SyncState by vm.v4SyncState.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    var grants by remember { mutableStateOf(readGalleryMediaGrant(context)) }
    val access = grants.hasAny
    // Activity recreation can reuse a ViewModel with a broader prior album.
    // Start restricted scopes gated even BEFORE ON_RESUME is delivered.
    var awaitingScopedRefresh by remember {
        mutableLongStateOf(initialRestrictedMediaRefreshTicket(grants))
    }
    // Never equate "a query is pending" with "the query belongs to the
    // latest Android grant." A retained ViewModel may be scanning scope A
    // while an Activity recreated from Settings already has scope B.
    fun requestScopedRefresh(grant: GalleryMediaGrant) {
        // Pair ticket and grant in one main-thread callback without suspend.
        val ticket = vm.refreshForAccessChange()
        pendingScopedGrant = grant
        awaitingScopedRefresh = ticket
    }
    fun adoptScopedRefresh(ticket: Long?, grant: GalleryMediaGrant) {
        if (ticket != null) {
            pendingScopedGrant = grant
            awaitingScopedRefresh = ticket
        }
    }
    // This is the ONLY catalog passed to async sorts/search/album/People-cover
    // preparation. #505: the last published (or cached) catalogue stays on
    // screen while a background scan refreshes it; only full access loss
    // empties it. Android enforces what can actually be read.
    val allMedia = publishedGallery.displayItems(grants)
    // HIDE-1 (#585): the Hidden set is read BEFORE any ordinary list is
    // published. Unread or unreadable means "unknown", which shows nothing
    // rather than revealing hidden media; the read is retried, never guessed.
    val hiddenStore = remember { HiddenMediaStore(context.applicationContext) }
    // Starts from the ViewModel's live set, so recreation (rotation, theme) keeps
    // every committed hide/unhide instead of re-reading a stale snapshot.
    val hiddenHeld = remember { mutableStateOf(vm.hiddenLive.keys.value) }
    var hiddenKeys by hiddenHeld
    // Read alongside the cached catalogue (GalleryViewModel), so a cold start's
    // cached first frame is not held back by a separate Hidden read.
    val prefetchedHidden by vm.hiddenPrefetch.collectAsState()
    ReadHiddenKeys(hiddenHeld, prefetchedHidden, hiddenStore, vm.hiddenLive)
    // This is the ONLY catalogue every ordinary surface derives from (timeline,
    // albums, all search, People covers, Stories, Photo DNA, Declutter), so the
    // one shared filter is applied exactly here. Identity is preserved when
    // nothing is hidden (callers compare catalogue references).
    val ahead = rememberListAhead { it.visible }
    val library = CatalogSourceKey(allMedia)
    val media = remember(library, hiddenKeys, prefetchedHidden) {
        val hidden = hiddenKeys ?: prefetchedHidden
        if (hidden == null) emptyList()
        else ahead.visibleOrNull(library, hidden) ?: HiddenMedia.visible(allMedia, hidden)
    }
    if (startupTrace != null && media.isNotEmpty()) startupTrace?.inventory(StartupPhase.VISIBLE, publishedGallery)
    ahead.KeepVisibleAhead(hiddenKeys ?: prefetchedHidden, media)
    if (perfA1Probe != null) {
        // Hidden readiness can arrive after the fresh inventory publication. Recheck
        // when visible rows appear without a new inventory epoch or grant.
        LaunchedEffect(publishedGallery.epoch, publishedGallery.fromCache, grants, media.isNotEmpty()) {
            if (!publishedGallery.fromCache && media.isNotEmpty() &&
                publishedGallery.showable(grants)) {
                perfA1Probe.refreshed(publishedGallery)
            }
        }
    }
    // #555: ATLAS keeps its own micro thumbnails only under full media access
    // (they are deleted otherwise), and fills them newest-first in the
    // background for the current authorized catalogue, never a cached one.
    LaunchedEffect(publishedGallery.epoch, grants) {
        MicroThumbnails.applyGrant(grants.images, grants.videos, grants.selected)
        FileMarkStore.forApp(context).applyGrant(microThumbnailsAllowed(grants.images, grants.videos, grants.selected))
        if (ThumbnailPipeline.autoWarm && media.isNotEmpty() && !publishedGallery.fromCache &&
            MicroThumbnails.active
        ) {
            delay(MICRO_WARM_START_DELAY_MS) // first screen and its tiles first
            val store = MicroThumbnails.store ?: return@LaunchedEffect
            // The scan, including every disk existence check, happens off the UI thread.
            // LaunchedEffect cancels stale epochs; the live grant is checked again after
            // the scan and after any warm, before changing deferred work.
            val authorized = {
                MicroThumbnails.active && ThumbnailPipeline.autoWarm &&
                    readGalleryMediaGrant(context) == grants
            }
            microWarmForCatalog(
                items = media,
                prepare = { store.prepareCatalog(media.size) { authorized() } },
                isMissing = { store.verifiedSize(it) == 0L },
                authorized = authorized,
                warm = { plan ->
                    MicroThumbnailWarmer.warm(context.contentResolver, media,
                        limit = plan.immediateLimit, makeLimit = plan.makeLimit, library = allMedia,
                        complete = grants.images && grants.videos &&
                            publishedGallery.matchesGrantedScope(grants), gate = authorized)
                },
                deferRemainder = { MicroThumbnailWarmScheduler.enqueue(context) },
                cancelDeferred = { MicroThumbnailWarmScheduler.smallCopiesDone(context) }
            )
        }
    }

    val failedInventoryEpoch by vm.failedInventoryEpoch.collectAsState()
    // Primary destinations: Photos=0, Albums=1, People=2, Search=3.
    // NAV-1 (#1808): ONE back stack for the whole app (NavPageState.kt). The
    // page flags below are views of its current entry: an open pushes, a
    // close pops back to the entry under it exactly as it was, a slab tap
    // starts over at that root. The ViewModel keeps it across rotation; this
    // saved copy brings back its route flags after process death (a person,
    // results or a deck are in memory only and never saved).
    NavStackHost(vm)
    // FLOW-7A (#1592): every stack push and pop moves; the slab never does.
    val pageMotion = rememberPageMotion(vm)
    val navFlags = remember(vm) { NavFlags(vm) }
    val navigation = vm.navView.value
    var tab by navFlags.tab

    // Host-owned scroll state survives category and member detail navigation.
    var collectionsLandingOpen by navFlags.collectionsLandingOpen
    val collectionsScrollStates = rememberCollectionsScrollStates()
    var statusOpen by navFlags.statusOpen
    var settingsOpen by navFlags.settingsOpen
    var gesturesOpen by rememberSaveable { mutableStateOf(false) }
    val tipSession = rememberGestureTipSession()
    fun completeGesture(kind: GestureTips.Kind) = tipSession.complete(kind)
    LaunchedEffect(settingsOpen) { if (!settingsOpen) gesturesOpen = false }
    // ONE-14B (#1899): AI Edit settings replace the Settings page and draw their own header.
    val aiEditSettings = rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settingsOpen) { if (!settingsOpen) aiEditSettings.value = false }
    BackHandler(enabled = statusOpen) { statusOpen = false }
    // INSIGHT-1 (#587): Library insights opens over Settings; Back returns to Settings.
    var insightsOpen by navFlags.insightsOpen
    // A row's grid was opened from Insights: Back returns there, scroll position kept.
    var insightsReturn by navFlags.insightsReturn
    val insightsListState = rememberLazyListState()
    BackHandler(enabled = insightsOpen && !statusOpen) { insightsOpen = false }
    BackHandler(enabled = settingsOpen && !statusOpen && !insightsOpen && !gesturesOpen) { settingsOpen = false }
    LaunchedEffect(settingsOpen) { if (!settingsOpen) insightsOpen = false }
    var albumReturnToAlbums by navFlags.albumReturnToAlbums
    val host = context as? MainActivity
    val requestedShortcut = host?.pendingShortcut
    val shortcutGeneration = host?.shortcutGeneration ?: 0
    // E2a (#439): Stories open over the Albums tab; no new primary destination.
    var storiesOpen by navFlags.storiesOpen
    // E2b (#442): Photo DNA also opens over the Albums tab.
    var photoDnaOpen by navFlags.photoDnaOpen
    // Keep the list position while the full-screen viewer temporarily replaces it.
    val photoDnaListState = key(photoDnaOpen) { rememberLazyListState() }
    // Exact local folder paths remain in app-private preferences; never put them
    // in a saved-instance Bundle (which Android can hand to other components).
    val albumOrderStore = remember(context) {
        // #435: application context, so the warmed-up file is reused without disk access.
        HiddenAlbums.preferences(context)
    }
    var albumCustomOrder by remember {
        mutableStateOf(
            albumOrderStore.getString("order", null)?.split("\n")
                ?.mapNotNull { entry ->
                    val separator = entry.indexOf('\u0001')
                    if (separator <= 0 || separator == entry.lastIndex) null else
                        AlbumBucketKey(entry.substring(0, separator), entry.substring(separator + 1))
                }?.distinct() ?: emptyList()
        )
    }
    fun persistAlbumCustomOrder(order: List<AlbumBucketKey>) {
        // SharedPreferences is private to this installation. Neither the
        // album paths nor the sort inventory are copied off-device.
        albumOrderStore.edit().putString("order", order.joinToString("\n") {
            it.volumeName + '\u0001' + it.relativePath
        }).apply()
    }
    // The chosen album sort survives restarts, as in Samsung Gallery.
    var albumSort by remember {
        mutableStateOf(albumOrderStore.getString("sort", null)
            ?.let { saved -> AlbumSort.entries.firstOrNull { it.name == saved } }
            ?: AlbumSort.RECENT)
    }
    fun persistAlbumSort(sort: AlbumSort) {
        albumOrderStore.edit().putString("sort", sort.name).apply()
    }
    // Only a key and direction live in preferences: never a person identity.
    var peopleSortChoice by remember {
        mutableStateOf(albumOrderStore.getString("people_sort", null)
            ?.split(':')?.takeIf { it.size == 2 }?.let { parts ->
                val key = PeopleSortKey.entries.firstOrNull { it.name == parts[0] }
                val direction = when (parts[1]) {
                    "desc" -> true
                    "asc" -> false
                    else -> null
                }
                if (key != null && direction != null) PeopleSortChoice(key, direction)
                else null
            } ?: PeopleSortChoice())
    }
    fun persistPeopleSort(choice: PeopleSortChoice) {
        albumOrderStore.edit().putString("people_sort",
            choice.key.name + if (choice.descending) ":desc" else ":asc").apply()
    }
    // #568 Samsung hidden albums (GRID:A7): app-private, like the album order.
    var hiddenAlbums by remember {
        mutableStateOf(HiddenAlbums.read(albumOrderStore))
    }
    val latestHiddenAlbums = rememberUpdatedState(hiddenAlbums)
    var hideAlbumsOpen by navFlags.hideAlbumsOpen
    // HIDE-1 (#585): the Hidden collection route, and whether the open viewer
    // belongs to it (More then offers Unhide instead of Hide).
    var hiddenOpen by navFlags.hiddenOpen
    // TRASH-1 (#1188): Android's Trash screen (API 30+ only).
    var trashOpen by rememberSaveable { mutableStateOf(false) }
    val trashSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    // The viewer's result host is created later; Undo from the viewer reports there.
    val viewerAlbumResultsHolder = remember { mutableStateOf<SelectionResultMessages?>(null) }
    // ROT-1 (#1192): a recreated Activity (rotation) reopens the viewer it had, only on
    // the grant that opened it and, after a library change, while its photo still exists.
    // Nothing is restored after process death.
    val restoredViewer = remember(vm) {
        val route = vm.rotation.restorableViewer(
            grants, publishedGallery.epoch, publishedGallery.showable(grants)) { uri ->
            publishedGallery.items.holdsUri(uri)
        }
        if (route != null) vm.rotation.playback.armAutoPlay() else vm.rotation.playback.clear()
        route
    }
    var hiddenViewer by remember { mutableStateOf(restoredViewer?.hidden ?: false) }
    val hiddenItems: List<MediaRecord>? = remember(CatalogSourceKey(allMedia), hiddenKeys, hiddenOpen) {
        val hidden = hiddenKeys
        if (!hiddenOpen || hidden == null) null
        else HiddenMedia.hiddenOnly(allMedia, hidden).sortedByDescending { it.takenAtMillis }
    }
    val hiddenGrid = rememberHiddenGrid(vm.rotation, tab == 1 && hiddenOpen)
    fun toggleHiddenAlbum(album: AlbumBucketKey) {
        hiddenAlbums = HiddenAlbums.toggled(hiddenAlbums, album)
        HiddenAlbums.write(albumOrderStore, hiddenAlbums)
    }
    // #1855 ALBUM-M1c: folders made in Atlas that hold no file yet. The real
    // folders come from the inventory off the main thread; once MediaStore
    // shows a folder (first copy or move), its empty entry is dropped.
    val emptyFolders = rememberEmptyFolders()
    var newFolderOpen by rememberSaveable { mutableStateOf(false) }
    var renameEmptyFolderOpen by rememberSaveable { mutableStateOf(false) }
    var physicalFolders by remember { mutableStateOf<Set<AlbumBucketKey>?>(null) }
    LaunchedEffect(CatalogSourceKey(allMedia)) {
        val source = allMedia
        val keys = withContext(Dispatchers.Default) { physicalFolderKeys(source) }
        physicalFolders = keys
        emptyFolders.reconcile(keys)
    }
    // Never serialize media URIs or replay a lost transfer plan.
    var pendingCopy by remember {
        mutableStateOf<AlbumTransferPlan?>(null, referentialEqualityPolicy())
    }
    var copyAwaitingChoice by rememberSaveable { mutableStateOf(false) }
    var copyRequestInFlight by rememberSaveable { mutableStateOf(false) }
    var retryLocationChoice by rememberSaveable { mutableStateOf(false) }
    var retryLocationRequestInFlight by rememberSaveable { mutableStateOf(false) }
    var retryLocationSettingsChoice by rememberSaveable { mutableStateOf(false) }
    var albumMediaFilter by rememberSaveable { mutableStateOf(AlbumMediaFilter.ALL) }
    var album by navFlags.album
    var albumVolume by navFlags.albumVolume
    var albumSelectedFilter by navFlags.albumSelectedFilter
    val albumRoute = if (album != null && albumVolume != null)
        AlbumRoute(album!!, albumSelectedFilter, albumVolume!!) else null
    // User-selected covers are ephemeral and conservatively scoped to one
    // completed catalogue publication. Never infer grant continuity from
    // matching permission bits or a MediaStore inventory refresh.
    val coverPreferencesState = remember {
        mutableStateOf<AlbumCoverPreferences?>(null, referentialEqualityPolicy())
    }
    var coverPreferences by coverPreferencesState
    val coverSessionState = remember {
        mutableStateOf<AlbumCoverPageSession?>(null, referentialEqualityPolicy())
    }
    var coverSession by coverSessionState
    val activeCoverPreferences =
        coverPreferences?.currentOrNull(media, publishedGallery.epoch)
    LaunchedEffect(CatalogSourceKey(media), publishedGallery.epoch) {
        if (coverPreferences?.currentOrNull(media, publishedGallery.epoch) == null)
            coverPreferences = null
        if (coverSession?.let {
                it.currentOrNull(media, publishedGallery.epoch, it.route)
            } == null) coverSession = null
    }
    val currentCoverSession = coverSession?.let {
        it.currentOrNull(media, publishedGallery.epoch, it.route)
    }
    val coverPageAttempt = rememberAsyncAlbumCoverPage(
        media, publishedGallery.epoch,
        currentCoverSession?.route, currentCoverSession?.cursor
    )
    val coverPage = coverPageAttempt?.projection
    val coverPageFailed = coverPageAttempt?.failed == true
    // Each click checks the synchronous Android grant and the authoritative
    // ViewModel publication, not only the last Compose frame's remembered flags.
    fun currentCoverSourceOrNull(): List<MediaRecord>? {
        val actual = readGalleryMediaGrant(context)
        if (!actual.hasAny || actual != grants) return null
        val publishedNow = vm.publishedInventory.value
        if (publishedNow.epoch != publishedGallery.epoch ||
            !publishedNow.showable(actual)) return null
        // HIDE-1: [media] is the filtered view of the published list, so compare
        // the unfiltered source identity, then hand back the filtered [media].
        return media.takeIf { publishedNow.displayItems(actual) === allMedia }
    }
    // Pictures' order and the order of every page that shows a part of the library (PageSort.kt).
    val pageSorts = rememberPageSorts()
    // Resolve the versioned Pictures stop before mounting either gallery.
    // Album navigation has its own saveable surface state and never writes it.
    val picturesStartupPrefs = remember(context) { PicturesStartupPreferences(context) }
    val picturesStartupStop = remember(picturesStartupPrefs) { picturesStartupPrefs.migrate() }
    val picturesSurface = rememberGridSurface(picturesStartupStop)
    val albumSurface = rememberGridSurface()
    val gridSurface = if (albumRoute == null) picturesSurface else albumSurface
    var originalProportions by gridSurface.original
    val albumFailed = remember { mutableStateOf(false) }
    var albumRetryEpoch by remember { mutableIntStateOf(0) }
    var timelineEnabled by gridSurface.timeline
    // Runtime square density can differ from the saved day stop while the
    // user temporarily uses the legacy plain/timeline toggle.
    var picturesTimelineDensity by rememberSaveable {
        mutableStateOf(if (picturesStartupStop.isDayStop()) GridDensity.SMALL
            else checkNotNull(picturesStartupStop.squareDensityOrNull()))
    }
    // #641: Photos and an album each keep their own timeline scroll. Sharing
    // one state carried an album's end-of-scroll position into Photos after
    // Back, where the pinned header then folds its count line.
    val photosTimelineGridState = rememberLazyGridState()
    val albumTimelineGridState = rememberLazyGridState()
    val timelineGridState = if (albumRoute != null) albumTimelineGridState else photosTimelineGridState
    // Exact slots G's timeline currently displays. Its lazy keys are positional
    // (no private URIs), so layout-switch anchors resolve visible slot indices here.
    var timelineDisplayed by remember {
        mutableStateOf<TimelineDisplayedSlots?>(null, referentialEqualityPolicy())
    }
    val ratioListState = gridSurface.rows
    var ratioCatalog by remember {
        mutableStateOf<List<MediaRecord>?>(null, referentialEqualityPolicy())
    }
    var ratioLayout by remember { mutableStateOf<RatioLayout?>(null, referentialEqualityPolicy()) }
    var ratioEpoch by remember { mutableLongStateOf(-1L) }
    // The catalogue epoch the current Pictures ratio plan was made for (#1641).
    var ratioCatalogueEpoch by remember { mutableLongStateOf(-1L) }
    // #1836: the mounted original-ratio rows have a layout to draw (reset when they leave).
    var ratioArrived by remember { mutableStateOf(false) }
    LaunchedEffect(originalProportions) { if (!originalProportions) ratioArrived = false }
    // G zoom ladder: a pinch in from original rows enters the timeline at the
    // adjacent large stop once; it is cleared after the timeline adopted it so
    // a later remount restores the user's own remembered density instead.
    var timelineEntryDensity by gridSurface.entryDensity
    // Return from original rows to the layout the user entered from, including recreation.
    var ratioReturnToTimeline by gridSurface.returnToTimeline
    var ratioDayStop by gridSurface.dayStop
    LaunchedEffect(timelineEntryDensity) {
        if (timelineEntryDensity == null) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        timelineEntryDensity = null
    }
    // Save only bounded keys, never a MediaRecord list or actionable selection.
    // A pending snapshot stays non-actionable until the current grant,
    // publication and destination have been reconciled.
    // The restored snapshot remains non-actionable until the publication,
    // current grant and exact album scope have all been verified.
    // Unlike rememberSaveable, this pending selection is never written to a Bundle:
    // it survives Activity recreation through vm, but not process death.
    var pendingSelectionRestore by remember(vm) { vm.pendingSelectionRotationState }
    var batchSelection by remember {
        mutableStateOf<GalleryBatchSelection?>(null, referentialEqualityPolicy())
    }
    val selectionSource by remember {
        derivedStateOf(referentialEqualityPolicy()) { batchSelection?.source }
    }
    val memberships = rememberMemberships(media, selectionSource)
    val libraryMembership by memberships.getValue(CatalogSourceKey(media))
    // #1196: the one running Trash, Favourite, Copy or Move of a selection (MediaStoreBatchRounds.kt).
    val batchOps: BatchOperations = viewModel()
    var batchOperating by rememberBatchBusy(batchOps)
    // The album, person page (SELECT-P1 #1747) or result list (SELECT-2 #1187) the selection was
    // made on: it is fenced to that place. One value (SelectionHome): this function is near its limits.
    var selectionHome by remember { mutableStateOf(SelectionHome()) }
    // A person page reports the exact list it shows and its "Remove from this person".
    var personPageShown by remember {
        mutableStateOf<List<MediaRecord>?>(null, referentialEqualityPolicy())
    }
    var personPageRemover by remember {
        mutableStateOf<PersonPageRemover?>(null, referentialEqualityPolicy())
    }
    // SELECT-2 (#1187): so does a page with face or similar results (ResultsSelection.kt).
    var resultsShown by remember {
        mutableStateOf<List<MediaRecord>?>(null, referentialEqualityPolicy())
    }
    val selectionGrantBits = "${grants.images}:${grants.videos}:${grants.selected}"
    // A live selection is mirrored for Activity recreation. A restored
    // snapshot is only a pending request until reconciled with the publication.
    SideEffect {
        val live = batchSelection
        if (live != null) {
            val snapshot = SelectionRotationState.capture(live, selectionHome.scopePath,
                selectionHome.album?.volumeName, selectionHome.album?.mediaFilter?.name, selectionGrantBits)
            if (pendingSelectionRestore != snapshot) pendingSelectionRestore = snapshot
        }
    }
    // What reads the library for a search: ONE publication, on a showable grant. The search
    // itself (words, filters, recents) belongs to the grant alone (SearchTab.kt, KEEP-2 #2266).
    val searchGrant = if (access &&
        publishedGallery.showable(grants) &&
        publishedGallery.epoch >= 0L
    ) publishedGallery.epoch.toString() else null
    val catalogSort = rememberAsyncSortedCatalog(media, pageSorts.pictures, pageSorts.seed) { it.pictures }
    val matchingSort = currentSortedCatalogOrNull(catalogSort, media, pageSorts.pictures, pageSorts.seed)
    val sortPending = media.isNotEmpty() && matchingSort == null
    val sorted = matchingSort.orEmpty()
    // #1186: membership is keyed only by publication source and hidden set.
    // Pictures sort/shuffle cannot invalidate Stories or Photo DNA tokens.
    val hiddenProjection = rememberAsyncHiddenAlbumProjection(media, hiddenAlbums)
    val curationSource = hiddenProjection?.currentOrNull(media, hiddenAlbums)
    val curationRecords = curationSource.orEmpty()
    val photosShown = rememberAsyncOrderedVisiblePhotos(hiddenProjection, matchingSort)
    // Stories (#439) plan only while Albums is shown, once per grant/catalogue/day.
    // Minted in remember(): no plain field is written during composition (#451).
    val storyRevision = rememberStoryCatalogRevision(curationRecords)
    // HIDE-1 (#585): until the Hidden set is read the catalogue is empty, so a
    // live-token deck would be empty and settleRestored would drop a story
    // restored after an Activity recreate. No tokens means nothing is planned
    // and the pending restore waits for the filtered catalogue.
    val storyTokens = storyPlanTokensOrNull(grants, publishedGallery.epoch,
        authorized = searchGrant != null && hiddenKeys != null && curationSource != null,
        catalogRevision = storyRevision,
        epochDay = java.time.LocalDate.now().toEpochDay())
    val plannedStories = rememberStoryDeck(curationRecords, storyTokens, enabled = tab == 1)
    // Photo DNA (#442) hashes same-size files only while it is open, once per
    // grant/catalogue publication; a grant change mid-read yields Unknown.
    val photoDnaTokens = photoDnaTokensOrNull(grants, publishedGallery.epoch,
        authorized = searchGrant != null && hiddenKeys != null && curationSource != null,
        source = curationRecords,
        catalogRevision = storyRevision)
    val latestPhotoDnaTokens = rememberUpdatedState(photoDnaTokens)
    val photoDnaGrant = grants
    val photoDnaPlanning = rememberPhotoDna(curationRecords, photoDnaTokens,
        enabled = tab == 1 && photoDnaOpen,
        // #604: an on-disk inventory shown before the first real scan is NOT
        // authorization to restore hashes, even if its grant bits still match.
        freshScan = photoDnaPersistentPublicationAllowed(grants, publishedGallery)) { record, check ->
        hashAuthorizedMedia(context.contentResolver, record,
            stillAuthorized = { readGalleryMediaGrant(context) == photoDnaGrant },
            checkCancelled = check)
    }
    val photoDna = photoDnaPlanning.result
    // O(1) reference-identity generation: even replacing confirmed People with
    // an equal-count/different-label roster creates a new anonymous token.
    val peopleGeneration = remember(CatalogSourceKey(people)) {
        vm.rotation.peopleGeneration(people)
    }
    // Native face discovery (#433): one process-scoped host. It is bound
    // outside the People tab so that a revoked or changed grant reaches a
    // running scan even while another tab is shown. Nothing starts here.
    val discoveryHost = remember(context) { PeopleDiscoveryHost.forApp(context) }
    // The face index prunes media missing from its inventory, so it must see the
    // UNFILTERED catalogue: hiding must never delete face data. Hidden photos are
    // filtered from every People surface that derives from [media].
    val discoveryRaw = rememberPeopleDiscovery(discoveryHost, searchGrant, allMedia)
    // HIDE-1 (#585): People home, counts, covers and Search suggestions are read
    // through the CURRENT hidden set in the same composition as the filtered
    // catalogue, so a stale or not-yet-applied host set reads as "not ready".
    val peopleHiddenInput = PeopleHiddenInput(CatalogSourceKey(allMedia), hiddenKeys, searchGrant)
    val peopleHiddenGeneration = remember(peopleHiddenInput) {
        peopleHiddenInput.hidden?.let { Any() }
    }
    val latestPeopleHiddenGeneration = rememberUpdatedState(peopleHiddenGeneration)
    val discovery = discoveryRaw.rememberGatedForHidden(peopleHiddenGeneration)
    // Scan ticks change only the progress fields of the status. These narrow states change only
    // with the roster, the epoch or the pending flag, so reading them here does not recompose this
    // body on a tick; progress readers read discovery.status inside their own restartable scope.
    val discoveryPeopleState = remember(discovery) { derivedStateOf { discovery.status?.people } }
    val discoveryEpochState = remember(discovery) { derivedStateOf { discovery.status?.displayEpoch } }
    val discoveryPeoplePendingState = remember(discovery) { derivedStateOf { discovery.status?.peoplePending } }
    val discoveryPeople by discoveryPeopleState
    val discoveryEpoch by discoveryEpochState
    val discoveryPeoplePending by discoveryPeoplePendingState
    // What Search's named-people roster reads of the status: no scan progress.
    val discoveryRosterStatus by remember(discovery) {
        derivedStateOf {
            discovery.status?.let {
                PeopleDiscoveryStatus(FaceDiscoveryUiState(phase = it.ui.phase), it.displayEpoch,
                    PeopleActionAvailability(), people = it.people, peoplePending = it.peoplePending)
            }
        }
    }
    // YEARS-1 (#586): with the cards of people through the years.
    val storyDeck = years.deck(plannedStories, discoveryHost, searchGrant, curationRecords, storyTokens,
        discoveryPeople, navigation, overview = tab == 1)
    // The open slideshow lives above the viewer route (#444): Back from a
    // photo opened in a story returns to that story at the same moment, and
    // it is saved across rotation and process death (#451).
    val storyPlayback = rememberStoryPlaybackState(storyDeck)
    // #457: Stories closed by any route never resumes a pending restore later.
    ClearStoryPlaybackWhenHidden(shown = tab == 1 && storiesOpen, playback = storyPlayback)
    SideEffect { years.playback = storyPlayback }
    // A delayed action can precede recomposition after a membership or catalogue
    // change. Check the live inputs as well as the latest composed token.
    fun peopleHiddenCurrent(): Boolean =
        peopleHiddenGeneration != null && searchGrant != null &&
            latestPeopleHiddenGeneration.value === peopleHiddenGeneration &&
            peopleHiddenInput.hidden == hiddenKeys &&
            peopleHiddenInput.catalogue == CatalogSourceKey(publishedGallery.displayItems(grants)) &&
            grants.hasAny && publishedGallery.showable(grants) &&
            searchGrant == publishedGallery.epoch.toString()
    // Project the persisted keys, not only rows currently present in a cached
    // or partial catalogue. The face index keeps its full inventory.
    LaunchedEffect(discoveryHost, peopleHiddenGeneration) {
        val hidden = peopleHiddenInput.hidden
        discoveryHost.setHiddenMedia(if (hidden == null) null else withContext(Dispatchers.Default) {
            hiddenFaceMediaKeys(hidden)
        }, peopleHiddenGeneration)
    }
    // Retain the in-memory, grant-fenced projections above all transient routes.
    // Start work on the first Collections visit, not at app startup. Staying
    // active across member/category Back avoids a loading-only list remount.
    var collectionsVisited by remember { mutableStateOf(false) }
    SideEffect {
        if (collectionsLandingOpen && !collectionsVisited) collectionsVisited = true
    }
    // Pictures may retain an old display snapshot during a grant refresh (#505).
    // Collections names and strips must wait for the fresh grant-bound publication.
    val collectionsGrant = currentCollectionsGrant(publishedGallery, grants, awaitingScopedRefresh)
    val collectionProjectionActive = (collectionsLandingOpen || collectionsVisited || tab == 2) && collectionsGrant != null
    val collectionCards = rememberAsyncReviewedPeopleCards(
        media, people, collectionsGrant.orEmpty(),
        active = collectionProjectionActive,
        collectionHiddenAlbums = hiddenAlbums)
    // HABIT-1: one host clock pulse keeps relative-date labels current (RelativeDayClock.kt).
    val relativeDayRevision = rememberRelativeDayRevision(context)
    val roster = discoveryPeople
    var nativeProjection by remember(grants, hiddenKeys) {
        mutableStateOf<NativePeopleCollectionProjection?>(null,
            referentialEqualityPolicy())
    }
    val nativeLoadOwner = remember { arrayOfNulls<Any>(1) }
    // COLL-LOAD-1 (#1798): key on the roster's review generation, not its object.
    // A home cache rebuilt for the same generation (quality backfill evicts it
    // during scans) must not restart a whole-library load that then reports the
    // old object as a failure. A moved-on roster keeps People loading instead.
    LaunchedEffect(CatalogSourceKey(media),
        roster?.let { it.permissionEpoch to it.sourceGeneration },
        collectionsGrant, hiddenAlbums, albumRetryEpoch, collectionProjectionActive) {
        // Rev 2: keep the last good projection on screen (leaving People or
        // Collections, a roster tick); only a newer complete one replaces it.
        // The display guard drops it when the grant, hidden albums or epoch change.
        nativeFailed = false
        if (!collectionProjectionActive) return@LaunchedEffect
        val grant = collectionsGrant ?: return@LaunchedEffect
        val currentRoster = roster ?: return@LaunchedEffect
        val kept = nativeProjection
        if (kept != null && kept.complete && kept.source === media && kept.galleryGrant == grant &&
            kept.hiddenAlbums == hiddenAlbums && sameRosterGeneration(kept.roster, currentRoster))
            return@LaunchedEffect
        val worker = currentCoroutineContext()
        // PEOPLE-OPEN-1 (#1805): with nothing on screen yet, show the largest
        // people's strips as they resolve; never replace shown complete rows
        // with a partial set.
        val showPartials = kept == null || !kept.complete ||
            discoveryHost.displayedNativeCollectionsRows(kept, currentRoster, grant,
                hiddenAlbums) == null
        val startedNs = android.os.SystemClock.elapsedRealtimeNanos()
        var firstPartialMs = -1L
        val loadToken = Any()
        nativeLoadOwner[0] = loadToken
        try {
            val outcome = withContext(Dispatchers.IO) {
                discoveryHost.loadNativePeopleCollections(
                    media, currentRoster, grant, hiddenAlbums,
                    cancellationCheckpoint = { worker.ensureActive() },
                    onPartial = if (!showPartials) null else { partial ->
                        // Only the load that owns the flag may publish (a cancelled one never
                        // puts an older partial back on screen).
                        if (worker[kotlinx.coroutines.Job]?.isActive == true &&
                            nativeLoadOwner[0] === loadToken) {
                            if (firstPartialMs < 0) firstPartialMs =
                                (android.os.SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000
                            androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                                nativeProjection = partial
                            }
                        }
                    })
            }
            worker.ensureActive()
            // Raw timing for PEOPLE-OPEN-1 budgets (first rows, complete rows).
            Log.i("AtlasPerf", "people.nativeStrips people=" + currentRoster.people.size +
                " media=" + media.size + " firstPartialMs=" + firstPartialMs +
                " totalMs=" + (android.os.SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000 +
                " outcome=" + outcome.javaClass.simpleName)
            when (outcome) {
                is NativePeopleCollectionsLoad.Ready -> nativeProjection = outcome.projection
                is NativePeopleCollectionsLoad.Stale ->
                    // Not a failure: the next roster or scope arrives through the
                    // People status and restarts this load.
                    Log.i("AtlasCollections", "native People collections result dropped: " +
                        outcome.reason + " (epoch " + currentRoster.permissionEpoch +
                        ", generation " + currentRoster.sourceGeneration + ")")
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Raw diagnostics: keep the full exception (type, message, trace) in logcat.
            Log.w("AtlasCollections", "native People collections load failed", failure)
            worker.ensureActive()
            nativeFailed = true
        }
    }
    val peopleDisplay: PeopleDisplayModel = viewModel()
    val reviewDisplay = remember(discoveryHost, grants, hiddenKeys, hiddenAlbums) { ReviewDisplay() }
    val previousFrame = peopleDisplay.held(grants, hiddenKeys, hiddenAlbums,
        discoveryHost::retainsPeopleDisplay)
    // Hidden keys are reapplied asynchronously on every publication. Bridge
    // only that pending read, never an authoritative empty or removed person.
    val shownRoster = roster ?: previousFrame?.roster?.takeIf {
        discoveryPeoplePending != false
    }
    val shownStrips = remember(nativeProjection, shownRoster, collectionsGrant, hiddenAlbums,
        previousFrame?.strips, previousFrame?.roster?.permissionEpoch) {
        val rows = discoveryHost.displayedNativeCollectionsRows(
            nativeProjection, shownRoster, collectionsGrant, hiddenAlbums)
        val fresh = rows.orEmpty().associate { it.person to it.photos }
        if (previousFrame == null || shownRoster == null ||
            (rows != null && nativeProjection?.complete == true)) fresh
        else previousFrame.strips.filterKeys { it in shownRoster.people } + fresh
    }
    SideEffect {
        peopleDisplay.keep(grants, hiddenKeys, hiddenAlbums, shownRoster, shownStrips,
            discoveryHost.discoveryOptedIn())
    }
    DiscoveryReadScope {
        val progress = discovery.status
        SideEffect { AtlasRecompositionProbe.onProgressRead?.invoke(progress) }
        val diagnosticPeople = progress?.ui
        LaunchedEffect(diagnosticPeople?.phase, diagnosticPeople?.processed,
            diagnosticPeople?.eligible) {
            if (diagnosticPeople != null) {
                AtlasDiagnosticsRing.people(diagnosticPeople.phase.name,
                    diagnosticPeople.processed, diagnosticPeople.eligible)
            }
        }
    }
    var peopleReviewOpen by navFlags.peopleReviewOpen
    BackHandler(enabled = tab == 2 && peopleReviewOpen) { peopleReviewOpen = false }
    // #584: People ⋮ → Hidden (Samsung). A person opened from it returns here.
    var hiddenPeopleOpen by navFlags.hiddenPeopleOpen
    // PEOPLE-NAV (#1646): a page opened over these lists gives their place back. One object with the
    // person page's own place: the app's Scaffold body takes nearly all the values one method can.
    val peoplePlaces = rememberPeopleListPlaces()
    var needsSplittingOpen by navFlags.needsSplittingOpen
    var hiddenNeedsSplittingOpen by navFlags.hiddenNeedsSplittingOpen
    // #643: People maintenance tools live in Settings.
    var peopleNumbersOpen by navFlags.peopleNumbersOpen
    // A retained ViewModel owns the person route across Activity rotation.
    // Its key and name never enter saved instance state; process death drops it.
    var nativePersonAlbum by navFlags.nativePersonAlbum
    // An old render must NEVER expose the words or Person IDs of another grant or People list.
    val searchTab = rememberSearchTabSession(vm.rotation, selectionGrantBits.takeIf { access }, peopleGeneration)
    val searchFacets = searchTab.facets
    val latestSearchGrant = rememberUpdatedState(searchGrant)
    // The speed test outlives the frame that started it: it reads these live.
    val latestMedia = remember { mutableStateOf(media, referentialEqualityPolicy()) }
    latestMedia.value = media
    val latestGrants = rememberUpdatedState(grants)
    val latestDiscoveryStatus = discovery.statusState
    // Search by face (VS-F2b, #468): in memory only, scoped to the live face
    // epoch AND the current gallery grant (read at every port call).
    var faceStep by navFlags.faceStep
    // The viewer list and photo "Find this person" started from; Back returns there.
    var faceOrigin by navFlags.faceOrigin
    // Every batch bumps this: it is read only inside the consumers that need it.
    val faceHostVersionState = discoveryHost.changes.collectAsState()
    // ROT-1b (#1944): the ports and sessions live in the ViewModel (SearchRetention.kt),
    // so a running search and its results outlive a rotation.
    val retainedSearch = remember(vm, discoveryHost) { vm.retainedSearch(discoveryHost) }
    val facePort = retainedSearch.facePort
    val faceSession = retainedSearch.face
    val faceState by faceSession.state.collectAsState()
    val faceResults = (faceState as? FaceSearchState.Results)
        ?.takeIf { faceStep == FaceSearchStep.Results }
    // A revoke or a new grant drops results at once; a newer library updates them.
    DiscoveryReadScope {
        SearchRetentionFence(vm, retainedSearch, grants, publishedGallery, searchGrant,
            faceHostVersionState.value)
    }
    fun closeFaceSearch() {
        faceStep = null
        faceOrigin = null
        faceSession.clear()
    }
    // Find similar (VS-S2b, #468): same scope rules as face search; the
    // visual index rides on the live face epoch and the current grant.
    var similarStep by navFlags.similarStep
    var similarOrigin by navFlags.similarOrigin
    // FIND-2 (#181): the open search stays inside one screen's photos (SearchInsideHost).
    var searchInside by navFlags.searchInside
    val similarSession = retainedSearch.similar
    val similarState by similarSession.state.collectAsState()
    val similarResults = (similarState as? FindSimilarState.Results)
        ?.takeIf { similarStep == FindSimilarStep.Results }
    fun closeFindSimilar() {
        similarStep = null
        similarOrigin = null
        similarSession.clear()
    }
    /** NAV-1: go somewhere else from results, keeping them for Back. */
    fun leaveFaceResults() {
        vm.jumpNav()
        faceStep = null
        faceOrigin = null
    }
    fun leaveSimilarResults() {
        vm.jumpNav()
        similarStep = null
        similarOrigin = null
    }
    NavSessionRelease(navigation, faceSession::clear, similarSession::clear)
    // NLS-3C (#248): scene search in the Search tab, on the same visual index and scope.
    val sceneHost = rememberSceneSearchHost(context, facePort, vm.rotation.sceneFileDeclined) { visualSearchSource(discoveryHost, it) }
    // Back from Find similar returns to the photo it started from, once the
    // browsing list is shown again (SearchOriginReturn).
    var searchReturn by remember {
        mutableStateOf<Pair<List<MediaRecord>, String>?>(null, referentialEqualityPolicy())
    }
    // A V4 CSV replacement may reuse numeric Person IDs for different names.
    // Never restore an old selected Person into a newly confirmed roster.
    // In-memory per-roster state intentionally does not survive process death.
    var personFilter by navFlags.personFilter
    NavRosterReset(vm, peopleGeneration)
    var personBwFolderOnly by vm.rotation.personBwFolderOnly
    // These are immutable gallery generations, NOT value-equal collections.
    // A newly refreshed but equal-content list must replace its predecessor
    // without 150k-item List.equals work on Compose's UI thread.
    var viewerItems by remember {
        mutableStateOf<List<MediaRecord>?>(restoredViewer?.items, referentialEqualityPolicy())
    }
    // A restored viewer starts on the item that was focused, so the pager lands there.
    var viewerUri by remember { mutableStateOf<String?>(restoredViewer?.focusedUri) }
    // A distinct token for each opened route, even when list and URI repeat.
    var viewerRoute by remember { mutableStateOf<Any?>(if (restoredViewer != null) Any() else null) }
    var viewerFocusedUri by remember { mutableStateOf<String?>(restoredViewer?.focusedUri) }
    var viewerStartPositions by remember { mutableStateOf(restoredViewer?.startPositions) }
    // DETAILS-TAPS (#1653 rev 2) + DETAILS-PEOPLE (#1802): places opened from
    // the viewer's Details (folder, album, day, person, a photo opened there)
    // as ONE typed stack of layers above the still-mounted viewer. Back pops
    // one layer, so it always returns to where the user came from, ending on
    // the same photo with Details as it was; it never jumps to a tab.
    val restoredDetails = remember(vm) {
        vm.rotation.restorableDetailsLayers(
            grants, publishedGallery.epoch, publishedGallery.showable(grants)) { uri ->
            publishedGallery.items.holdsUri(uri)
        }
    }
    var detailsLayers by remember { mutableStateOf(restoredDetails?.layers ?: emptyList()) }
    var viewerDetailsOpen by remember { mutableStateOf(restoredDetails?.detailsOpen == true) }
    // #2303: false when AI Edit or Swap person took over from a photo without its sheet; Back shows it so again.
    var viewerSheetFirst by rememberSaveable { mutableStateOf(true) }
    // ALBUM-M1e (#1966): the viewer's folder picker and what was moved from this viewer.
    val viewerFolders = vm.rotation.viewerFolders
    // Each nested photo viewer has its own sheet; store its open state beside the
    // typed layer stack so Activity recreation restores the whole Back journey.
    var nestedDetailsOpen by remember {
        mutableStateOf(restoredDetails?.nestedDetailsOpen ?: emptyMap<Int, Boolean>())
    }
    // KEEP-1 (#2181): layers whose place is gone (a deleted photo, person or album).
    // Each one steps back when it is on top; a covered one never closes the page above it.
    var endedDetailsLayers by remember { mutableStateOf(emptyList<DetailsLayer>()) }
    // AIE-3: persist only an explicit single-photo edit route and its private session token.
    // No gallery URI is submitted to a provider from state restoration or background scanning.
    var aiEditSourceUri by rememberSaveable { mutableStateOf<String?>(null) }
    var aiEditSession by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingAiSavedUri by rememberSaveable { mutableStateOf<String?>(null) }
    // IDS-11 (#478): the same explicit single-photo route for "Swap person".
    var swapPersonSourceUri by rememberSaveable { mutableStateOf<String?>(null) }
    var swapPersonSession by rememberSaveable { mutableStateOf<String?>(null) }
    // PRIV-3 (#1238): once the first frame is out and restored routes have supplied their saved
    // session ids, remove abandoned private working files. Re-runs when the People epoch changes
    // (turned off, permission lost, new publication). While an opted-in People catalogue is still
    // restoring under an active photo grant, keep avatars untouched until the published epoch lands.
    val peopleOptedInForSweep by remember(discoveryHost) {
        derivedStateOf { faceHostVersionState.value; discoveryHost.hasSavedScanOptIn() }
    }
    val publishedAvatarEpoch by remember(discoveryHost, searchGrant) {
        derivedStateOf {
            faceHostVersionState.value; discoveryEpochState.value
            discoveryHost.publishedAvatarEpoch(searchGrant)
        }
    }
    val sweepAvatarsNow = !access || !peopleOptedInForSweep || publishedAvatarEpoch != null
    val sweepPeopleEpoch = if (access && peopleOptedInForSweep) publishedAvatarEpoch else null
    LaunchedEffect(sweepAvatarsNow, sweepPeopleEpoch) {
        val live = aiEditSession
        val swap = swapPersonSession
        withFrameNanos { }
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val report = PrivateWorkFileSweep.run(
                context.cacheDir,
                PrivateWorkFileSweep.Keep(
                    setOfNotNull(live),
                    setOfNotNull(swap),
                    sweepPeopleEpoch,
                    sweepAvatars = sweepAvatarsNow
                )
            )
            android.util.Log.i("ATLAS_PRIV3", "sweep deleted=${report.deleted} retained=${report.retained} failures=${report.failures}")
        }
    }
    // CREATE-1 (#1596): Create sheet over the live selection, then one Collage or GIF page.
    // The page keeps only the chosen kind and the picked photo keys (in pick order).
    var createKind by rememberSaveable { mutableStateOf<String?>(null) }
    var createUris by rememberSaveable { mutableStateOf<String?>(null) }
    // "Free up space" opens Storage over the page; Back from Settings returns to it.
    var createStorageDetour by rememberSaveable { mutableStateOf(false) }
    // Keeps the Create page's own state (photo order, layout, speed) while it is left
    // for the Free up space detour, so returning shows the same arrangement.
    val createPageState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    // A type's page that is open after a rotation needs its facts before Collections was seen again.
    // Until the hidden photos are known the library is not known either: that is not an empty one.
    val filled = rememberFilledCollections(curationSource.takeIf { (hiddenKeys ?: prefetchedHidden) != null },
        publishedGallery.epoch, albumRetryEpoch, relativeDayRevision,
        enabled = collectionProjectionActive, typesEnabled = collectionProjectionActive ||
            mediaTypeOf(albumRoute) != null && collectionsGrant != null,
        scope = favouritesScope(grants, hiddenKeys, hiddenAlbums),
        typesOnScreen = navigation.state.showsMediaTypes && !(tab == 1 && trashOpen) && createKind == null,
        viewerOpen = viewerUri != null)
    var viewerReturnStartNs by remember { mutableLongStateOf(0L) }
    // USAGE-0 (#173): which screen ID is showing. Dwell seconds per ID only; the tracker
    // stops while the app is in the background. Nothing here is recorded unless the opt-in is on.
    val usageScreen = when {
        settingsOpen -> UsageScreen.D17
        viewerUri != null -> UsageScreen.D2
        storiesOpen -> UsageScreen.D15
        photoDnaOpen -> UsageScreen.D18
        navigation.state.personKey != null -> UsageScreen.D8
        else -> when (tab) {
            1 -> UsageScreen.D5
            2 -> UsageScreen.D6
            3 -> UsageScreen.D7
            else -> UsageScreen.D1
        }
    }
    val usageLifecycle = LocalLifecycleOwner.current
    LaunchedEffect(usageScreen) {
        if (usageScreen == UsageScreen.D17) UsageRecorder.count(UsageAction.A22)
        UsageRecorder.dwell.enter(usageScreen, android.os.SystemClock.elapsedRealtime())
    }
    DisposableEffect(usageLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            val now = android.os.SystemClock.elapsedRealtime()
            when (event) {
                Lifecycle.Event.ON_START -> UsageRecorder.dwell.resume(now)
                Lifecycle.Event.ON_STOP -> {
                    UsageRecorder.dwell.pause(now)
                    UsageRecorder.log()?.flush()
                }
                else -> Unit
            }
        }
        usageLifecycle.lifecycle.addObserver(observer)
        onDispose { usageLifecycle.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(tab, peopleTabStartNs, settingsOpen, viewerUri) {
        val started = peopleTabStartNs
        if (!settingsOpen && viewerUri == null && tab == 2 && started > 0L) {
            withFrameNanos { }
            PerformanceSession.recordActionElapsedNs(9, started)
            peopleTabStartNs = 0L
        }
    }
    ObservePageEntries(vm.pageEntries, person = navigation.state.personKey,
        searching = navigation.state.showsSearch, covered = settingsOpen || viewerUri != null)
    LaunchedEffect(viewerUri, viewerReturnStartNs) {
        val started = viewerReturnStartNs
        if (viewerUri == null && started > 0L && grants.hasAny) {
            withFrameNanos { }
            PerformanceSession.recordActionElapsedNs(7, started)
            viewerReturnStartNs = 0L
        }
    }
    var viewerAccessEpoch by remember { mutableLongStateOf(restoredViewer?.epoch ?: -1L) }
    // KEEP-1 (#2181): the photo grant the viewer was opened on. With the opening epoch it
    // admits the viewer's Details layers; a library change alone never rejects them.
    // VIEW-R1 (#1840): with the semantic route scope, it also admits the viewer's return.
    var viewerGrantAtOpen by remember { mutableStateOf(restoredViewer?.grants) }
    val viewerReturn = remember { ViewerReturnMemory() }
    // ROT-1: keep the open viewer route in the Activity-retained ViewModel.
    fun keepViewerOverRotation() {
        val items = viewerItems
        val focused = viewerFocusedUri ?: viewerUri
        val kept = vm.rotation.viewer
        val openedOn = viewerGrantAtOpen
        if (viewerUri == null || items == null || focused == null || viewerAccessEpoch < 0L || openedOn == null) {
            if (kept != null) vm.rotation.viewer = null
        } else if (kept == null || kept.items !== items || kept.focusedUri != focused ||
            kept.hidden != hiddenViewer || kept.grants != openedOn || kept.epoch != viewerAccessEpoch ||
            kept.startPositions !== viewerStartPositions) {
            vm.rotation.viewer = RotationRoutes.ViewerRoute(
                items, focused, hiddenViewer, openedOn, viewerAccessEpoch, viewerStartPositions)
        }
        // Mirror the same typed stack after every composition, including the last Back pop.
        // On a fresh opening the old retained overlay is explicitly cleared below.
        val parent = vm.rotation.viewer
        if (parent == null || !detailsAccessHolds(parent.grants, parent.epoch, grants,
                publishedGallery.epoch, publishedGallery.showable(grants))) {
            vm.rotation.clearDetailsLayers()
        } else {
            // Viewer focus can settle after the initial restore. Preserve the layer
            // parent as that settled route moves; clear only on explicit close/open.
            vm.rotation.captureDetailsLayers(parent, detailsLayers, viewerDetailsOpen, nestedDetailsOpen)
        }
    }
    SideEffect { keepViewerOverRotation() }
    // #23 ephemeral, grant-scoped visual handoff only. No thumbnail bitmap or URI
    // survives a route close, permission transition or Activity recreation.
    var returnPreparation by remember(viewerUri) { mutableStateOf<MeasuredViewerReturn?>(null) }
    var returnCommitted by remember(viewerUri) { mutableStateOf(false) }
    var measuredReturnOrigin by remember(viewerUri) { mutableStateOf<SharedPhotoOrigin?>(null) }
    var committedGestureFrame by remember(viewerUri) { mutableStateOf<Pair<String, androidx.compose.ui.geometry.Rect?>?>(null) }
    // VIEW-R1 (review on #1840): a return into a native person album's own grid.
    var nativePersonReturn by remember { mutableStateOf<NativePersonViewerReturn?>(null) }
    val selectionResults = rememberSaveable(saver = SelectionResultMessages.Saver) { SelectionResultMessages() }
    SearchEndedMessage(vm.rotation, selectionResults)
    UserEditFeedbackBinding(selectionResults)
    // Transient SAF consent only; neither URI nor intent is persisted.
    var peopleCsvReview by remember { mutableStateOf(PeopleCsvReviewState()) }
    // #62: no SAF URI, person names or review payload survives process death.
    val peopleNamesIO = remember(context) { PeopleSafBackupIO(context.contentResolver) }

    // Only a transient deck, never persisted as an unattended delete job.
    // NAV-1: the deck is part of its stack entry, so Back from a jump returns to it.
    var declutterFolder by navFlags.declutterFolder
    var declutterSource by navFlags.declutterSource
    var declutterItems by navFlags.declutterItems
    var declutterSourceKind by navFlags.declutterSourceKind
    var declutterSourceId by navFlags.declutterSourceId
    var declutterSourceFilter by navFlags.declutterSourceFilter
    var declutterSourceSort by navFlags.declutterSourceSort
    var declutterPersistentScope by navFlags.declutterPersistentScope
    var declutterTrashError by remember { mutableStateOf<String?>(null) }
    // The owner deck and exact submitted rows survive until the OS result.
    // A forced exit never transfers that result to a new review.
    var pendingDeclutterTrash by remember {
        mutableStateOf<DeclutterTrashOwner?>(null, referentialEqualityPolicy())
    }
    var completedDeclutterBatch by remember { mutableStateOf<List<MediaRecord>?>(null) }
    val atlasScope = rememberCoroutineScope()
    // TIDY-1C (#944): filing the current deck card into a folder (Move or Copy).
    val declutterFiling = rememberDeclutterFilingFlow(atlasScope, vm::refresh) { declutterFolder != null }
    // ORG-2 (#1568): albums are lists in the ledger; folders stay files. The
    // snapshot is fenced to the publication on screen before any record is shown.
    val collectionsSnapshot by vm.collections.snapshot.collectAsState()
    val storedListAlbums = remember(collectionsSnapshot) { albumEntries(collectionsSnapshot) }
    // ORG-LIVE (#1788): living albums fill themselves from their rule (Search's engine).
    val living = rememberLivingAlbumsWiring(vm, storedListAlbums, discoveryPeople, discoveryEpoch,
        discoveryHost, searchGrant, publishedGallery)
    val listAlbums = living.albums
    val livingNameOf = living.nameOf
    val currentListAlbums = remember(listAlbums, collectionsSnapshot, publishedGallery) {
        if (collectionsSnapshot?.takeIfFor(publishedGallery) != null ||
            collectionsSnapshot.heldFor(publishedGallery)) listAlbums else emptyList()
    }
    // "new:" + typed name, or "edit:" + album uid. Saved, so rotation keeps the sheet.
    var livingRuleSheet by rememberSaveable { mutableStateOf<String?>(null) }
    val albumActions = remember(vm, selectionResults) { AlbumActions(vm.collections, atlasScope, selectionResults) }
    var addToAlbumOpen by rememberSaveable { mutableStateOf(false) }
    var newAlbumOpen by rememberSaveable { mutableStateOf(false) }
    var renameAlbumOpen by rememberSaveable { mutableStateOf(false) }
    fun closeDeclutter() {
        declutterFolder = null
        declutterItems = null
        declutterSource = null
        declutterSourceKind = null
        declutterSourceId = null
        declutterSourceFilter = ""
        declutterSourceSort = "source-order"
        declutterPersistentScope = null
        trashPreflightPending = false
        declutterTrashError = null
        completedDeclutterBatch = null
        declutterFiling.reset()
        vm.rotation.declutterReview.clear()
    }
    // ROT-1 (#1192): the deck rides the nav stack through a rotation, only on the grant and
    // publication it was opened on. Judged once, on the first composition of an Activity.
    val declutterGateHeldAtStart = remember(vm) {
        declutterFolder == null || vm.rotation.declutterGateHolds(
            grants, publishedGallery.epoch, publishedGallery.showable(grants))
    }
    val declutterOpenNow = declutterFolder != null
    SideEffect {
        if (!declutterOpenNow) {
            if (vm.rotation.declutterGate != null) vm.rotation.declutterGate = null
        } else if (vm.rotation.declutterGate == null || !declutterGateHeldAtStart) {
            vm.rotation.declutterGate = RotationRoutes.DeclutterGate(grants, publishedGallery.epoch)
        }
    }
    LaunchedEffect(Unit) {
        if (!declutterGateHeldAtStart) {
            vm.rotation.declutterReview.clear()
            closeDeclutter()
        }
    }
    fun openDeclutter(
        label: String,
        source: List<MediaRecord>,
        kind: String,
        id: String,
        filter: String = "",
        sourceSort: String = "source-order"
    ) {
        if (source.isEmpty() || !grants.hasAny ||
            !publishedGallery.showable(grants) || publishedGallery.epoch < 0L) return
        declutterItems = null
        declutterPersistentScope = null
        declutterSource = source
        declutterSourceKind = kind
        declutterSourceId = id
        declutterSourceFilter = filter
        declutterSourceSort = sourceSort
        vm.rotation.declutterReview.clear()
        declutterFolder = label
    }
    // Freeze every entry source without re-sorting it. Fingerprinting is bounded
    // and runs on Dispatchers.Default, keyed by full membership + revision + order.
    LaunchedEffect(declutterFolder, declutterSource?.let(::CatalogSourceKey),
        declutterSourceKind, declutterSourceId, declutterSourceFilter, declutterSourceSort) {
        val label = declutterFolder
        val frozenCatalog = declutterSource
        val kind = declutterSourceKind
        val id = declutterSourceId
        val filter = declutterSourceFilter
        val sourceSort = declutterSourceSort
        // A restored review already holds its frozen deck; never rebuild (and so reset) it.
        if (declutterItems != null && declutterPersistentScope != null) return@LaunchedEffect
        if (label != null && frozenCatalog != null && kind != null && id != null) {
            val built = withContext(Dispatchers.Default) {
                val deck = sourceDeclutterDeck(frozenCatalog)
                val fingerprint = declutterSourceFingerprint(deck)
                deck to declutterScopeKey(kind, id, filter, sourceSort,
                    snapshot = fingerprint)
            }
            if (declutterFolder == label && declutterSource === frozenCatalog) {
                declutterItems = built.first
                declutterPersistentScope = built.second
            }
        }
    }
    // Each browsing context owns its scroll state: Back restores the exact prior location.
    val photosGridState = gridSurface.plainGrid
    val searchGridState = rememberLazyGridState()
    val personGridState = rememberLazyGridState()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val previousGrants = grants
        val currentGrants = readGalleryMediaGrant(context)
        grants = currentGrants
        if (invalidatesGallerySnapshotOnResume(previousGrants, currentGrants)) {
            viewerUri = null
            viewerItems = null
            closeDeclutter()
        }
        if (!currentGrants.hasAny) {
            // Hiding pixels alone leaves the old catalog and IO scan alive.
            pendingScopedGrant = null
            vm.revokeMediaAccess()
        } else if (requiresGalleryRescanOnResume(previousGrants, currentGrants) ||
            needsNewGrantBoundScan(
                currentGrants, vm.publishedInventory.value.scanBoundGrant, pendingScopedGrant
            )) {
            requestScopedRefresh(currentGrants)
        } else {
            // A recreated Activity may already see restored full grants,
            // while its retained ViewModel is still paused from total loss.
            val recoveryTicket = vm.restoreRevokedMediaAccessIfGranted(currentGrants)
            adoptScopedRefresh(recoveryTicket, currentGrants)
            if (recoveryTicket == null) vm.refresh()
        }
    }
    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val owner = pendingDeclutterTrash
        pendingDeclutterTrash = null
        if (result.resultCode == Activity.RESULT_OK) {
            if (owner != null &&
                owner.isCurrent(declutterItems, grants, readGalleryMediaGrant(context))) {
                completedDeclutterBatch = owner.batch
            }
            // Refresh inventory after each successful bounded request; the
            // live review owns its frozen deck until the final round.
            vm.refresh()
            mediaManagement.answeredYes()
            // #1648: said once, after the last of the rounds that follow each other by themselves.
            if (completedDeclutterBatch == null || !declutterRounds.goOn) Toast.makeText(context,
                "Moved selected items to Android Trash", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(context, (mediaManagement.refusal(result.resultCode)?.let { "Not moved to Trash. $it" }
                ?: "Trash canceled") + " · " + declutterRounds.soFar("your photos are unchanged"),
                Toast.LENGTH_SHORT).show()
        }
    }
    // Keep diagnostics separate from the user-facing result. A SAF document URI
    // can contain a private filename; omit that exact reference from the trace.
    fun logNamesFailure(operation: String, document: Uri, failure: Throwable) {
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        val trace = failure.stackTraceToString()
            .replace(document.toString(), "[selected document]")
            .replace(Uri.decode(document.toString()), "[selected document]")
        Log.w("ATLAS_PEOPLE_NAMES", "$operation failed\n$trace")
    }
    // #62: Android owns destination and source selection. The old path-bearing
    // V4 export format is NOT used here; only the native names codec may leave.
    val exportNamesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(PeopleSafBackupIO.MIME_TYPE)
    ) { uri ->
        if (uri != null) atlasScope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    peopleNamesIO.exportNamesToSelectedDocument(
                        uri, discoveryHost, searchGrant, destinationRiskAcknowledged = true)
                }
            }
            selectionResults.show(outcome.fold(
                onSuccess = { "Exported ${it.names} People names and ${it.reviewDecisions} reviews" },
                onFailure = {
                    logNamesFailure("Export", uri, it)
                    "Couldn’t export People names"
                }
            ))
        }
    }
    val importNamesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) atlasScope.launch {
            val preview = runCatching {
                withContext(Dispatchers.IO) { peopleNamesIO.previewNamesImport(uri) }
            }
            preview.onSuccess { pendingNamesImport = uri to it }
                .onFailure {
                    logNamesFailure("Preview", uri, it)
                    selectionResults.show(
                        if (it is IllegalArgumentException) "That file is not a People names backup"
                        else "Couldn’t open the People names backup"
                    )
                }
        }
    }
    if (confirmNamesExport) {
        AlertDialog(
            onDismissRequest = { confirmNamesExport = false },
            shape = LapisDialogShape,
            title = { Text("Export People names?") },
            text = { LapisDialogBody("atlas-names-export-body") { Text(PeopleSafBackupIO.NAMES_EXPORT_WARNING) } },
            confirmButton = {
                LapisDialogAction(onClick = {
                    confirmNamesExport = false
                    exportNamesLauncher.launch(PeopleSafBackupIO.NAMES_SUGGESTED_NAME)
                }) { Text("Choose file") }
            },
            dismissButton = {
                TextButton(onClick = { confirmNamesExport = false },
                    modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)) { Text("Cancel") }
            }
        )
    }
    pendingNamesImport?.let { selected ->
        AlertDialog(
            onDismissRequest = { pendingNamesImport = null },
            shape = LapisDialogShape,
            title = { Text("Import People names?") },
            text = {
                LapisDialogBody("atlas-names-import-body") {
                    Text("${selected.second.names} names and " +
                        "${selected.second.reviewDecisions} review decisions. " +
                        "SHA-256: ${selected.second.checksum}\n\n" +
                        PeopleSafBackupIO.NAMES_IMPORT_WARNING)
                }
            },
            confirmButton = {
                LapisDialogAction(onClick = {
                    // Consume the selection before launching IO: no replay.
                    pendingNamesImport = null
                    atlasScope.launch {
                        val outcome = runCatching {
                            withContext(Dispatchers.IO) {
                                peopleNamesIO.importNamesFromSelectedDocument(
                                    selected.first, discoveryHost, searchGrant,
                                    approvedChecksum = selected.second.checksum,
                                    explicitlyApproved = true
                                )
                            }
                        }
                        selectionResults.show(outcome.fold(
                            onSuccess = { "Names import: ${it.applied} applied, ${it.skipped} skipped" },
                            onFailure = {
                                logNamesFailure("Import", selected.first, it)
                                "Couldn’t import People names"
                            }
                        ))
                    }
                }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { pendingNamesImport = null },
                    modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)) { Text("Cancel") }
            }
        )
    }

    // Choosing a document NEVER starts a replacement. Explicit confirmation follows.
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) peopleCsvReview = peopleCsvReview.selected(
            uri.toString(), PeopleCsvMode.IMPORT_ONCE)
    }
    val linkV4Launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) peopleCsvReview = peopleCsvReview.selected(
            uri.toString(), PeopleCsvMode.LINK_LIVE)
    }
    peopleCsvReview.pending?.let { pending ->
        PeopleCsvApprovalDialog(
            pending = pending,
            existingProfiles = people.size,
            onCancel = { peopleCsvReview = peopleCsvReview.decide(false).first },
            onApprove = {
                // Transient approval is consumed FIRST so no second callback
                // or stale dialog interaction can replay the import.
                val (cleared, approved) = peopleCsvReview.decide(true)
                peopleCsvReview = cleared
                if (approved == pending) {
                    val selectedUri = Uri.parse(approved.documentUri)
                    if (approved.mode == PeopleCsvMode.LINK_LIVE)
                        vm.linkV4LiveCsv(selectedUri) { selectionResults.show(it) }
                    else
                        vm.importV4Csv(selectedUri) { selectionResults.show(it) }
                }
            }
        )
    }
    val lifecycle = LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshLinkedV4Csv()
                val previousGrants = grants
                val currentGrants = readGalleryMediaGrant(context)
                grants = currentGrants
                if (invalidatesGallerySnapshotOnResume(previousGrants, currentGrants)) {
                    // MediaStore has not yet returned the newly authorized set.
                    // Never show cached viewer/deck items from the prior grant,
                    // especially when Android 14+ selective photos are re-picked.
                    viewerUri = null
                    viewerItems = null
                    detailsLayers = emptyList()
                    nestedDetailsOpen = emptyMap()
                    vm.rotation.clearDetailsLayers()
                    viewerDetailsOpen = false
                    closeDeclutter()
                }
                if (!currentGrants.hasAny) {
                    // Also covers retained ViewModels after Activity recreation.
                    pendingScopedGrant = null
                    vm.revokeMediaAccess()
                } else if (requiresGalleryRescanOnResume(previousGrants, currentGrants) ||
                    awaitingScopedRefresh == Long.MAX_VALUE ||
                    needsNewGrantBoundScan(
                        currentGrants, vm.publishedInventory.value.scanBoundGrant, pendingScopedGrant
                    )) {
                    requestScopedRefresh(currentGrants)
                } else {
                    val recoveryTicket = vm.restoreRevokedMediaAccessIfGranted(currentGrants)
                    adoptScopedRefresh(recoveryTicket, currentGrants)
                    if (recoveryTicket == null) vm.refreshIfChanged()
                }
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    // Compose can attach its lifecycle observer AFTER the first resume.
    // Resolve the initial restricted-scope sentinel in that case rather than
    // displaying stale content or waiting for another app backgrounding.
    LaunchedEffect(lifecycle, vm) {
        if (lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            if (!grants.hasAny) {
                // A recreated Activity may miss its very first ON_RESUME.
                pendingScopedGrant = null
                vm.revokeMediaAccess()
            } else if (awaitingScopedRefresh == Long.MAX_VALUE ||
                needsNewGrantBoundScan(
                    grants, vm.publishedInventory.value.scanBoundGrant, pendingScopedGrant
                )) {
                // A pending old-scope ticket is NOT evidence that the current
                // full/reselected scope has been queried after recreation.
                requestScopedRefresh(grants)
            } else {
                // Compose may attach AFTER the initial ON_RESUME and the
                // Activity's initial grant flags may already be fully restored.
                adoptScopedRefresh(vm.restoreRevokedMediaAccessIfGranted(grants), grants)
            }
        }
    }

    // INSIGHT-1 (#587): one off-main-thread pass over the catalogue already in memory,
    // only while Insights (or a grid it opened) needs it. The last good result stays
    // on screen while a newer snapshot is read; a failure keeps it as "last known".
    LaunchedEffect(CatalogSourceKey(media), insightsOpen, insightsReturn, insightsRetry) {
        if (!insightsOpen && !insightsReturn) {
            insightsResult = null
            insightsFailed = false
            return@LaunchedEffect
        }
        if (insightsResult?.source === media) return@LaunchedEffect
        insightsFailed = false
        val worker = currentCoroutineContext()
        try {
            val computed = withContext(Dispatchers.Default) {
                computeLibraryInsights(media, java.time.ZoneId.systemDefault()) { worker.ensureActive() }
            }
            worker.ensureActive()
            insightsResult = InsightsHolder(media, computed)
        } catch (cancelled: java.util.concurrent.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            insightsFailed = true
        }
    }

    val openListUid = collectionUidOfRoute(album, albumVolume)
    val openListAlbum: AlbumEntry? = openListUid?.let { uid -> currentListAlbums.firstOrNull { it.uid == uid } }
    val albumSelection = rememberAsyncRoutedAlbumSelection(sorted, albumRoute, openListAlbum?.memberKeys, photosShown, filled.types.facts)
    // Legacy saved folder without a volume is intentionally not selected:
    // guessing a primary volume can expose a different removable volume.
    // SORT-1S (#177): an album or folder keeps an order of its own once it has one (PageSort.kt).
    val albumOrder = pageSorts.album(albumRoute, insightsReturn)
    /** The order of the grid on screen: the open album's, or Pictures'. */
    val sort = albumOrder?.shownSort ?: pageSorts.pictures
    // #2303: while photos are imported the open folder keeps the ones it has until its new list is there.
    val folderScope = folderPhotosScope(albumRoute, grants, hiddenKeys, sort, albumOrder, publishedGallery)
    // A library that is still being sorted is no list of photos: its empty folder is not a new one either.
    val selectedAlbum = rememberLastLoaded(folderScope,
        (if (albumOrder == null) albumSelection?.selected else albumOrder.orderAlbum(albumSelection?.selected))
            .takeUnless { sortPending })
    val albumItems = if (albumRoute == null) photosShown.orEmpty() else selectedAlbum.orEmpty()
    val albumSelectionPending =
        (albumRoute != null && sorted.isNotEmpty() && selectedAlbum == null) ||
            (albumRoute == null && sorted.isNotEmpty() && photosShown == null)
    val searchActive = personFilter == null && tab == 3 && (
        searchFacets.text.isNotBlank() ||
        searchFacets.confirmedPersonIds.isNotEmpty() ||
        searchFacets.kind != SearchMediaKind.ALL ||
        searchFacets.albumPaths.isNotEmpty() ||
        searchFacets.albumLocations.isNotEmpty() ||
        searchFacets.onlyTheseIndexedFaces ||
        searchFacets.dateWindow != null ||
        searchFacets.nativePersonKeys.isNotEmpty() ||
        searchFacets.quickFacet != null || searchFacets.favouritesOnly
    )
    // #554: named native People for Search's name suggestions and chips.
    val nativeSearchPeople = remember(discoveryPeople, discoveryEpoch) {
        val summary = discoveryPeople
        peopleHomeAlbumsForGrant(summary, discoveryEpoch, summary?.sourceGeneration)
            .map { entry ->
                val cover = summary?.people?.get(entry.person)?.coverFaceUid
                    ?.let { uid -> runCatching { NativeFaceObservationId(uid) }.getOrNull() }
                SearchPerson(entry.person.value, entry.name) to cover
            }
    }
    val namedSearchPeople = remember(nativeSearchPeople) { nativeSearchPeople.map { it.first } }
    val searchPeopleCounts = remember(discoveryPeople, discoveryEpoch) {
        discoveryPeople?.people?.mapKeys { it.key.value }
            ?.mapValues { it.value.photoCount } ?: emptyMap()
    }
    // FIND-3a (#182): recent searches on this phone only (app-private file,
    // allowBackup=false). Loaded and written off the main thread; cleared
    // for every scope when photo access is reduced. Query text is never
    // logged, exported, or put in saved state.
    val searchHistoryStore = remember(context) { searchHistoryStoreFor(context) }
    val searchHistoryState = searchHistoryStore.state.collectAsState()
    val searchHistorySnackbar = remember { androidx.compose.material3.SnackbarHostState() }
    val searchHistoryCoroutines = rememberCoroutineScope()
    val latestNamedSearchKeys = rememberUpdatedState(
        remember(namedSearchPeople) { namedSearchPeople.mapTo(HashSet()) { it.key } })
    val searchHistory = remember(searchHistoryStore) {
        SearchHistoryController(searchHistoryStore, searchHistoryState,
            searchHistoryCoroutines, searchHistorySnackbar) { latestNamedSearchKeys.value }
    }
    LaunchedEffect(searchHistoryStore) {
        withContext(Dispatchers.IO) {
            searchHistoryStore.load()
            searchHistoryStore.flush()
        }
    }
    LaunchedEffect(grants) {
        searchHistory.onGrant(searchGrantLevel(grants.images, grants.videos, grants.selected))
    }
    val nativeSearchUris = rememberNativePersonUris(discoveryHost, searchGrant,
        searchFacets.nativePersonKeys, discoveryPeople)
    // This cached grant-scoped summary is populated off the Compose path below.
    val searchQuickSummary = rememberLastLoaded(searchTab.access to hiddenKeys, rememberSearchStartSummary(
        media, curationSource, publishedGallery.epoch.toString(), searchGrant != null))
    val searchSource = searchFacets.searchedLibrary(sorted, photosShown)
    val searchSnapshot = rememberAsyncFacetedSearch(searchSource.orEmpty(), people, searchFacets,
        permissionEpoch = publishedGallery.epoch.toString(), active = searchActive && searchSource != null,
        nativePersonUris = nativeSearchUris,
        largestFileFloorBytes = searchQuickSummary?.largestFileFloorBytes)
    val searchScenes = rememberSearchTabScenes(sceneHost, searchTab, searchGridState, tab == 3 && personFilter == null,
        searchSource.takeUnless { sortPending }, people, publishedGallery.epoch.toString(), nativeSearchUris,
        selected = pendingSelectionRestore)
    val sceneResults = searchScenes.results
    // NOTE-1 (#2414): the same words and chips are asked of the memories.
    val memoryQuestion = PhotoMemoryQuestion(searchFacets, searchActive, media, hiddenKeys, people,
        nativeSearchUris, publishedGallery.epoch.toString(), searchQuickSummary?.largestFileFloorBytes)
    val searchOrder = pageSorts.search(searchTab.searchId)
    val searchResults = rememberSearchTabResults(searchActive, searchFacets to searchTab.access,
        searchOrder.orderSearch(
            searchSnapshot?.results.takeUnless { sortPending }
                ?.takeUnless { searchScenes.awaitedBy(it, scenesLast = searchOrder.mediaSort == null) },
            sceneResults?.tiles.orEmpty(), pageSorts.pictures, library = sorted) { searchGridState.requestScrollToItem(0) },
        hiddenKeys)
    val searchPending = searchResults.pending
    val personAlbumSnapshot = rememberAsyncPersonAlbum(
        sorted, people, personFilter, personBwFolderOnly)
    val selectedPersonPhotos = pageSorts.importedPerson(personFilter).orderPage(currentPersonAlbumOrNull(
        personAlbumSnapshot, sorted, people, personFilter, personBwFolderOnly)) { personGridState.requestScrollToItem(0) }
    val personAlbumPending = personFilter != null && sorted.isNotEmpty() &&
        selectedPersonPhotos == null
    // Selecting an already-built list is O(1). Do not use List-valued
    // Compose remember keys here: their structural equals() can compare
    // 150,000 MediaRecords on the UI thread after a catalogue refresh.
    val overviewRoute = "$tab:$album:$albumVolume:$personFilter:${nativePersonAlbum?.opening}:$storiesOpen:$photoDnaOpen:$hiddenPeopleOpen"
    // #1920: each page on the back stack has its own search. Back and a rotation (ROT-1 #1192)
    // find it as it was; it lives in the ViewModel only, never in Android saved instance state.
    val overviewSearch = remember(vm, navigation.depth, overviewRoute, grants) {
        vm.rotation.searchAt(navigation.depth, overviewRoute, grants,
            if (tab == 3) AtlasSearchScope.LIBRARY else AtlasSearchScope.THIS_SCREEN)
    }
    // BRAND-L7 (#660): above every early return below, so the open bar outlives them.
    val bottomSearch = rememberBottomSearch(vm.rotation,
        "$overviewRoute:${navigation.depth}:${navigation.current.page}:$trashOpen:${storyPlayback.openPage}",
        grants, photoOpen = viewerUri != null)
    // SELECT-2 (#1187): the result list on screen, and none while a page covers it.
    val resultsPlace = ResultsPlace.of(faceStep != null, faceResults != null,
        similarStep != null, similarResults != null, personFilter, searchActive)
    // SELECT-P1 (#1747): an open person page selects over the list it shows.
    val personPageOpening = nativePersonAlbum?.opening?.takeIf {
        tab == 2 && !peopleReviewOpen && personFilter == null
    }
    // A result list covers the person page it was opened from.
    val selectionHere = remember(albumRoute, personPageOpening, resultsPlace) {
        SelectionHome(albumRoute, personPageOpening.takeIf { resultsPlace == null }, resultsPlace)
    }
    val overviewBase = when {
        personFilter != null -> selectedPersonPhotos.orEmpty()
        personPageOpening != null -> personPageShown.orEmpty()
        tab == 3 -> if (!searchActive) sorted else searchResults.list
        else -> albumItems
    }
    val scopedActive = overviewSearch.active &&
        (tab == 0 || personFilter != null)
    val scopedPeople = rememberScopedNamedPeople(discoveryHost, searchGrant, namedSearchPeople, discoveryRosterStatus)
    // FIND-1 (#180): the page's photos, its words, chips and described scenes in one value.
    val pageSearch = rememberPageSearch(overviewSearch, scopedActive, overviewBase, sorted, people,
        publishedGallery.epoch, searchGrant, scopedPeople, discoveryPeople, discoveryHost,
        inAlbum = tab == 0 && albumRoute != null) {
        // The one on screen; the others are not laid out, and open at their top.
        listOf(timelineGridState, photosGridState, personGridState).forEach { it.requestScrollToItem(0) }
        ratioListState.requestScrollToItem(0)
    }
    val scopedPending = pageSearch.pending
    // #2303, #576: so does a search in an open album, folder or type: its matches stay until those in the changed library are known.
    // A tapped face (#2529) is no key here: the photos before the tap stay until the next are known.
    val folderSearch = if (albumRoute == null) null
        else listOf(folderScope, overviewSearch, overviewSearch.query, overviewSearch.scope, overviewSearch.facets)
    val scopedVisible = rememberLastLoaded(folderSearch,
        pageSearch.shown.takeUnless { folderSearch != null && scopedPending }).orEmpty()
    val browsingPending = sortPending || albumSelectionPending || scopedPending || personAlbumPending
    val visible = when {
        // Face search results are the viewer's list while that route is open.
        faceStep == FaceSearchStep.Results -> faceResults?.let { resultsShown ?: it.records }.orEmpty()
        similarStep == FindSimilarStep.Results -> similarResults?.let { resultsShown ?: it.records }.orEmpty()
        else -> scopedVisible
    }
    // #1681: the photos on the Pictures page, changed only once their successors are ready and never under
    // a pinch; within the same access, order and hidden photos. #2303: and those of an open album, folder or type (#576).
    val pictures = remember { PicturesKeeper() }.show(visible, publishedGallery.catalogueEpoch, publishedGallery.epoch,
        keepFor = when {
            tab != 0 || personFilter != null || visible !== scopedVisible -> null
            // Another order picked for the scenes among the photos (#180) is another list; their arrival is not.
            // So is what other faces, or photos or videos, leave of it (#2529).
            albumRoute != null -> listOf(folderScope, pageSearch.pickedOrder(sort), pageSearch.album?.shown)
                .takeIf { publishedGallery.showable(grants) }
            scopedActive -> null
            else -> keepPicturesFor(publishedGallery, grants, pageSorts.pictures, pageSorts.seed,
                hiddenAlbums, hiddenKeys)
        }, pending = browsingPending && !scopedActive, order = pageSearch.sortOf(sort)) { batchSelection }
    if (startupTrace != null && pictures.items.isNotEmpty() && pictures.publicationEpoch == publishedGallery.epoch) {
        startupTrace?.inventory(StartupPhase.PICTURES, publishedGallery)
    }
    // VIEW-R1: stable route/scope identity, intentionally without publication epoch
    // or list identity. A fresh catalogue within this same scope stays eligible.
    val viewerReturnScope =
        "$overviewRoute|$albumRoute|${overviewSearch.query}|${overviewSearch.scope}|${overviewSearch.facets}|${overviewSearch.filter}|$searchFacets"
    // ROT-1 restored viewer: its scope is the recreated screen's scope.
    LaunchedEffect(Unit) {
        if (viewerUri != null && viewerReturnScopeAtOpen == null) viewerReturnScopeAtOpen = viewerReturnScope
    }
    fun viewerReturnGrantLive(live: GalleryMediaGrant): Boolean = live == grants &&
        publishedGallery.matchesGrantedScope(live) &&
        publishedGallery.satisfies(awaitingScopedRefresh) &&
        (pendingScopedGrant == null || pendingScopedGrant == live)
    // A6 and A2/A10 (#119, #1018): PerformanceObservers.kt.
    ObserveCatalogPublication(vm.publicationFrames, publishedGallery.epoch, publishedGallery.fromCache,
        grants.hasAny, "$viewerReturnScope|$faceStep|$similarStep", visible.isNotEmpty())
    val nativePersonShown = tab == 2 && nativePersonAlbum != null && personFilter == null
    ObserveGridScrollFrames(
        grid = when {
            settingsOpen || viewerUri != null || !grants.hasAny -> null
            personFilter != null -> personGridState
            nativePersonShown -> peoplePlaces.person
            tab == 3 -> searchGridState
            tab != 0 -> null
            originalProportions -> ratioListState
            timelineEnabled -> timelineGridState
            else -> photosGridState
        },
        usage = usageScrollAction(tab, personFilter != null || nativePersonShown, album != null))
    // Revoke/reselect invalidates the ratio index synchronously by identity
    // before any previous image positions can be reused in a different scope.
    // A selection never survives a new tab, album, layout or lost access: the
    // user selects again rather than acting on items from another scope. A
    // library reload of the same view keeps it (Samsung GRID:S4): the URIs
    // still in the newly published list stay selected, the rest drop out.
    LaunchedEffect(CatalogSourceKey(visible), publishedGallery.epoch, tab,
        originalProportions, timelineEnabled, personFilter, albumRoute,
        pendingSelectionRestore, grants, busy, sortPending, albumSelectionPending,
        scopedPending, searchPending, personAlbumPending, personPageShown == null, selectionHere,
        batchSelection?.takeIf { it.source !== visible || it.epoch != publishedGallery.epoch }) {
        val personOpening = selectionHere.personOpening
        // Every Photos layout (timeline, plain grid, original rows) selects,
        // and so do an open person page (SELECT-P1 #1747) and search results (SELECT-2 #1187).
        val invalidScope = (resultsPlace == null && (tab != 0 && personOpening == null ||
            personFilter != null || faceStep != null || similarStep != null)) || !grants.hasAny ||
            !publishedGallery.showable(grants) || publishedGallery.epoch < 0L
        if (invalidScope) {
            batchSelection = null
            pendingSelectionRestore = null
            return@LaunchedEffect
        }
        // The person page is still resolving its list: keep the selection on
        // its own list until the page shows one again (like sortPending below).
        val personPagePending = personOpening != null && personPageShown == null
        // Only these lists sort, narrow or merge on a worker; face and similar results arrive whole.
        val listPending = sortPending || albumSelectionPending || scopedPending || searchPending ||
            personAlbumPending
        val selection = batchSelection
        if (selection != null) {
            if (selectionHome != selectionHere) {
                batchSelection = null
                pendingSelectionRestore = null
            } else if (personPagePending) {
                return@LaunchedEffect
            } else if (selection.source !== visible ||
                selection.epoch != publishedGallery.epoch) {
                // #783: right after a republication the async sort, hidden-album
                // filter or scoped search shows an EMPTY placeholder for a frame
                // or more. Rebasing onto it kept no URI, so a reload while the
                // Move picker was up left "Select items" (0) and the target tap
                // did nothing. Keep the selection on its own list until the new
                // scope has settled; this effect runs again when it has.
                if (listPending) {
                    SelectionRepublicationSeam.observer?.invoke(SelectionRebase(
                        publishedGallery.epoch, selection.count, selection.count, deferred = true))
                    return@LaunchedEffect
                }
                // #1681: a drag still selects on the photos on screen: one pass when it rests, not per step.
                if (selection.source === pictures.items) delay(50)
                val rebased = withContext(Dispatchers.Default) {
                    val worker = currentCoroutineContext()
                    selection.rebasedOnto(visible, publishedGallery.epoch) {
                        worker.ensureActive()
                    }
                }
                if (batchSelection === selection) {
                    batchSelection = rebased
                    SelectionRepublicationSeam.observer?.invoke(SelectionRebase(
                        publishedGallery.epoch, selection.count, rebased.count, deferred = false))
                }
            }
        } else {
            val saved = pendingSelectionRestore ?: return@LaunchedEffect
            // Async sorting and album filtering may publish empty placeholders.
            // Do not consume a pending save until the exact scope has loaded.
            if (busy || listPending || personPagePending || visible.isEmpty()) return@LaunchedEffect
            val restored = withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                saved.restore(visible, publishedGallery.epoch, selectionGrantBits,
                    selectionHere.scopePath, albumRoute?.volumeName,
                    albumRoute?.mediaFilter?.name,
                    authorized = readGalleryMediaGrant(context) == grants &&
                        publishedGallery.matchesGrantedScope(grants)
                ) { worker.ensureActive() }
            }
            if (pendingSelectionRestore === saved && batchSelection == null &&
                readGalleryMediaGrant(context) == grants &&
                vm.publishedInventory.value.epoch == publishedGallery.epoch &&
                publishedGallery.matchesGrantedScope(grants)) {
                pendingSelectionRestore = null
                if (restored != null) {
                    selectionHome = selectionHere
                    batchSelection = restored
                }
            }
        }
    }
    LaunchedEffect(CatalogSourceKey(pictures.items), pictures.publicationEpoch) {
        if (ratioLayout != null && ratioCatalog === pictures.items &&
            ratioEpoch != pictures.publicationEpoch && ratioCatalogueEpoch >= 0L &&
            ratioCatalogueEpoch == pictures.catalogueEpoch) {
            // #1641: an unchanged, grant-identical scan bumps the publication
            // epoch but keeps catalogueEpoch (same items, same grant), and the
            // Pictures ratio plan is keyed on catalogueEpoch, so it never calls
            // onLayoutReady again. Re-stamp the still-valid plan instead of
            // clearing it; clearing left ratioEpoch at -1 and silently refused
            // every Square grid / pinch request after a rescan.
            ratioEpoch = pictures.publicationEpoch
        } else if (ratioCatalog !== pictures.items || ratioEpoch != pictures.publicationEpoch) {
            ratioLayout = null
            ratioCatalog = null
            ratioEpoch = -1L
            ratioCatalogueEpoch = -1L
            val anchor = pendingRatioAnchor
            pendingRatioAnchor = null
            // #1681: rows that were about to open on a photo open on it in the newer list too.
            if (anchor != null) pictures.anchorOn(anchor.second)?.let { pendingRatioAnchor = pendingRatioAnchor ?: it }
        }
    }
    val albumCards = rememberAsyncAlbumCards(media, albumSort, albumMediaFilter,
        accessEpoch = publishedGallery.epoch, enabled = tab == 1,
        retryEpoch = albumRetryEpoch, failureState = albumFailed,
        coverPreferences = activeCoverPreferences, customOrder = albumCustomOrder,
        customOrderRevision = albumOrderRevision)
    val allAlbums = albumCards?.albums
    val albums = remember(allAlbums, hiddenAlbums) {
        HiddenAlbums.visibleAlbums(allAlbums.orEmpty(), hiddenAlbums)
    }
    // Shortcut identity must not depend on the user's current Albums media filter.
    // Rebuild using ALL media from the same grant-bound publication.
    val shortcutAlbumCards = rememberAsyncAlbumCards(media, albumSort, AlbumMediaFilter.ALL,
        accessEpoch = publishedGallery.epoch, enabled = requestedShortcut != null)
    val shortcutAlbums = remember(shortcutAlbumCards?.albums, hiddenAlbums) {
        HiddenAlbums.visibleAlbums(shortcutAlbumCards?.albums.orEmpty(), hiddenAlbums)
    }
    // Resolve only against the current permission-scoped album publication.
    // A missing or no-longer-accessible folder falls back to Collections.
    LaunchedEffect(requestedShortcut, shortcutGeneration, shortcutAlbumCards, grants,
        hiddenAlbums, busy, awaitingScopedRefresh, publishedGallery.epoch) {
        val key = requestedShortcut ?: return@LaunchedEffect
        // Never consume the deep link against a stale/cached publication, an
        // in-flight access refresh, or an unfinished async album projection.
        // In particular an empty interim catalogue is not a deleted album.
        if (!AlbumShortcuts.publicationIsFreshForShortcut(
                publishedGallery.epoch, awaitingScopedRefresh) ||
            busy || shortcutAlbumCards == null || publishedGallery.fromCache ||
            !grants.hasAny || !publishedGallery.showable(grants) ||
            readGalleryMediaGrant(context) != grants ||
            vm.publishedInventory.value.epoch != publishedGallery.epoch ||
            !vm.publishedInventory.value.matchesGrantedScope(grants))
            return@LaunchedEffect
        val found = shortcutAlbums.firstOrNull {
            it.volumeName == key.volumeName && it.relativePath == key.relativePath
        }
        if (found != null) {
            album = key.relativePath
            albumVolume = key.volumeName
            albumSelectedFilter = AlbumMediaFilter.ALL
            albumReturnToAlbums = true
            tab = 0
        } else {
            album = null
            albumVolume = null
            tab = 1
            selectionResults.show("Album is no longer available", SelectionResultDuration.SHORT)
        }
        host?.consumeShortcut(key)
    }
    val pickerAlbumCards = rememberAsyncAlbumCards(media, albumSort, AlbumMediaFilter.ALL,
        accessEpoch = publishedGallery.epoch,
        enabled = albumPicker != null || declutterFolder != null || viewerFolders.picking != null,
        customOrder = albumCustomOrder, customOrderRevision = albumOrderRevision)
    val albumsPending = shouldWaitForAlbumProjection(
        albumsVisible = tab == 1,
        inventoryCount = media.size,
        hasProjection = albumCards != null,
        projectionFailed = albumFailed.value
    )
    // #676: a background scan keeps the cards on screen; only no catalogue spins.
    val albumsLoading = albumsShowLoading(busy, media.size, albumsPending)
    val searchChoicesEnabled = tab == 3 && personFilter == null &&
        searchFacets.text.isNotBlank()
    val searchableAlbumCards = rememberAsyncAlbumCards(
        media, AlbumSort.NAME, AlbumMediaFilter.ALL,
        accessEpoch = publishedGallery.epoch, enabled = searchChoicesEnabled)
    val searchableAlbums = searchableAlbumCards?.albums.orEmpty()
    val searchChoices = rememberLastLoaded(
        Triple(searchTab.access to searchChoicesEnabled, CatalogSourceKey(people), searchFacets.text),
        rememberAsyncSearchChoices(searchableAlbums, people, searchFacets.text,
            publishedGallery.epoch, active = searchChoicesEnabled && searchableAlbumCards != null))
    // #2592: where the viewer goes back to is read in here. Every photo it comes to rest on has its own way
    // back, and read in AtlasApp() itself each of them ran the whole app again.
    RunsAlone {
    // For original proportions, the URI lookup is also off-main; the
    // GalleryViewer callback must never linearly scan 150k photos on touch.
    LaunchedEffect(pendingRatioReturn, viewerUri, returnPreparation, CatalogSourceKey(visible),
        originalProportions, grants, awaitingScopedRefresh, publishedGallery.epoch,
        viewerReturnScope, busy, sortPending, scopedPending, albumSelectionPending) {
        val request = pendingRatioReturn ?: return@LaunchedEffect
        if (viewerUri != null && returnPreparation?.request !== request) return@LaunchedEffect
        if (busy || sortPending || scopedPending || albumSelectionPending)
            return@LaunchedEffect
        val liveGrant = readGalleryMediaGrant(context)
        val returnAuthorized = viewerReturnGrantLive(liveGrant)
        if (!originalProportions ||
            !viewerReturnMatchesCurrentRoute(request, 0, liveGrant,
                returnAuthorized, viewerReturnScope)) {
            pendingRatioReturn = null
            return@LaunchedEffect
        }
        // VIEW-R1: resolve the ended-on URI (or its nearest surviving neighbour)
        // in the CURRENT published list, off-main.
        val found = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            resolveViewerReturnIndexOrNull(
                request, visible, 0, liveGrant, returnAuthorized, viewerReturnScope
            ) { worker.ensureActive() }
        }
        if (viewerReturn.lacksTile(request, visible, found, returnPreparation)) return@LaunchedEffect
        // VIEW-R2 (#2241): as on the timeline, only seek when the photo the user
        // ended on is off screen; otherwise the rows stay where they were.
        if (pendingRatioReturn === request && found != null &&
            !ratioListState.showsMediaOnceLaidOut(found, opened = visible[found].uri == viewerReturn.openedUri) {
                ratioLayout.takeIf { ratioCatalog === visible && ratioEpoch == publishedGallery.epoch }
            } && pendingRatioReturn === request &&
            viewerReturnGrantLive(readGalleryMediaGrant(context)) &&
            viewerReturnScope == request.scope) {
            pendingRatioAnchor = found to visible[found].uri
        }
        if (pendingRatioReturn === request) pendingRatioReturn = null
    }

    // The plan callback can finish before the deferred URI lookup, or after.
    // Keep both immutable prerequisites until they match the current grant.
    LaunchedEffect(pendingRatioAnchor, ratioLayout, CatalogSourceKey(visible),
        originalProportions, viewerUri, returnPreparation, grants, awaitingScopedRefresh,
        publishedGallery.epoch, pictures, ratioEpoch) {
        val anchor = pendingRatioAnchor ?: return@LaunchedEffect
        if (viewerUri != null && returnPreparation?.request?.uri != anchor.second) return@LaunchedEffect
        if (!originalProportions || !grants.hasAny ||
            !publishedGallery.showable(grants)) {
            pendingRatioAnchor = null
            return@LaunchedEffect
        }
        val ready = ratioLayout?.takeIf {
            ratioCatalog === pictures.items && ratioEpoch == pictures.publicationEpoch
        } ?: return@LaunchedEffect
        if (ready.rows.isEmpty() || pictures.items.getOrNull(anchor.first)?.uri != anchor.second) {
            // #1681: one for the newest photos waits while the rows still show the ones before.
            if (pictures.items === visible) pendingRatioAnchor = null
            return@LaunchedEffect
        }
        // A startup prefix cannot resolve a deep focus; retain the pending URI
        // until the full plan arrives for this same publication.
        if (ready.mediaCount != pictures.items.size) return@LaunchedEffect
        withFrameNanos { }
        // The rows start below the header drawn over them: count from there.
        val target = ready.scrollTarget(anchor.first, .5f, ready.options.viewportHeightPx / 2f +
            ratioListState.layoutInfo.viewportStartOffset)
        if (pendingRatioAnchor == anchor &&
            ratioLayout === ready && ratioCatalog === pictures.items &&
            ratioEpoch == pictures.publicationEpoch &&
            (viewerUri == null || returnPreparation?.request?.uri == anchor.second) && grants.hasAny &&
            publishedGallery.showable(grants)) {
            ratioListState.scrollToItem(target.firstRowIndex,
                target.firstRowScrollOffsetPx)
        }
        if (pendingRatioAnchor == anchor) pendingRatioAnchor = null
    }

    // Mount the destination under the still-opaque viewer before seeking.
    // Non-viewer anchors continue to use the same route/epoch checks.
    LaunchedEffect(pendingViewerReturn, viewerUri, returnPreparation, CatalogSourceKey(visible),
        tab, personFilter, originalProportions, timelineEnabled, sort,
        grants, awaitingScopedRefresh, publishedGallery.epoch, viewerReturnScope,
        busy, sortPending, scopedPending, albumSelectionPending,
        searchPending, personAlbumPending) {
        val request = pendingViewerReturn ?: return@LaunchedEffect
        if (viewerUri != null && returnPreparation?.request !== request) return@LaunchedEffect
        // Search and reviewed People rebuild their authorized projections
        // asynchronously. An empty intermediate list is not a missing URI.
        if (busy || sortPending || scopedPending || albumSelectionPending ||
            searchPending || personAlbumPending)
            return@LaunchedEffect
        val route = when {
            personFilter != null -> 2
            tab == 3 -> 1
            else -> 0
        }
        val liveGrant = readGalleryMediaGrant(context)
        val returnAuthorized = viewerReturnGrantLive(liveGrant)
        // #2301: a return that ends without its photo says why.
        fun end(outcome: String) {
            logViewerReturn(outcome, request, route, viewerReturnScope, returnAuthorized, visible,
                publishedGallery.epoch, timelineDisplayed, timelineGridState.layoutInfo.totalItemsCount)
            if (pendingViewerReturn === request) pendingViewerReturn = null
        }
        if ((route == 0 && originalProportions) ||
            !viewerReturnMatchesCurrentRoute(
                request, route, liveGrant, returnAuthorized, viewerReturnScope)
        ) {
            end("other_place")
            return@LaunchedEffect
        }
        val index = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            resolveViewerReturnIndexOrNull(
                request, visible, route, liveGrant, returnAuthorized, viewerReturnScope
            ) { worker.ensureActive() }
        }
        if (viewerReturn.lacksTile(request, visible, index, returnPreparation)) return@LaunchedEffect
        if (index == null) {
            // No target or surviving neighbour: preserve the grid's prior position.
            end("photo_gone")
            return@LaunchedEffect
        }
        val returnUri = visible[index].uri
        var outcome = "not_ready"
        if (route == 0 && timelineEnabled) {
            // G's dated LazyGrid has additional full-span HEADER slots.
            // Resolve the photo's slot using G's exact pure index off-main;
            // never scroll to the raw MediaRecord index after a dated group.
            val shared = context.applicationContext.getSharedPreferences(
                "atlas_featuregrid_density", android.content.Context.MODE_PRIVATE)
            val density = if (albumRoute == null) picturesTimelineDensity else
                GridDensity.fromColumns(shared.getInt("photos", GridDensity.MEDIUM.columns))
            val timelineSort = when (sort.key) {
                MediaSortKey.DATE_CREATED, MediaSortKey.DATE_MODIFIED ->
                    if (sort.direction == SortDirection.DESCENDING) TimelineSort.NEWEST else TimelineSort.OLDEST
                MediaSortKey.SIZE ->
                    if (sort.direction == SortDirection.DESCENDING) TimelineSort.LARGEST else TimelineSort.SMALLEST
                MediaSortKey.FILE_NAME, MediaSortKey.RANDOM, MediaSortKey.ALBUM -> TimelineSort.RANDOM
            }
            // #2592: the grid on screen has the slots of this very list. Worked out again they were a hundred
            // megabytes of new objects at 270,000 photos, after every swipe in the viewer.
            val timeline = timelineDisplayed.slotsOf(visible, publishedGallery.epoch, density, timelineSort)
                ?: withContext(Dispatchers.Default) {
                    val worker = currentCoroutineContext()
                    buildGridTimelineIndex(visible.size, { i ->
                        val item = visible[i]
                        if (sort.key == MediaSortKey.DATE_MODIFIED && item.modifiedAtSeconds > 0L && item.modifiedAtSeconds <= Long.MAX_VALUE / 1000L) item.modifiedAtSeconds * 1000L else item.takenAtMillis
                    }, { i -> visible[i].uri }, timelineSort, density,
                        ZoneId.systemDefault(), Locale.getDefault()) {
                        worker.ensureActive()
                    }
                }
            val slot = timeline.entryForMedia(index)
            // The mounted count is measured from the ACTUAL G grid; the
            // model's matching count alone is never a permission check.
            // After a republication a matching item count can belong to the
            // previous timeline while the new one is still being mounted, so wait
            // for the displayed plan of this list. On the same list (pinch, view
            // switch) seek as soon as the count matches, inside the handover.
            val republished = request.source !== visible
            fun shown() = timelineDisplayed.standsOn(visible, publishedGallery.epoch)
            val ready = awaitReturnGrid(shown = ::shown) {
                val mounted = timelineGridState.layoutInfo.totalItemsCount
                (!republished || shown()) && mounted == timeline.slots.size && mounted > slot
            }
            // VIEW-R2 (#2241): a changed library opens on the photos that were on
            // screen; judge "off screen" once that position has been measured.
            if (ready && request.source !== visible) withFrameNanos { }
            val applyGrant = readGalleryMediaGrant(context)
            val applyAuthorized = viewerReturnGrantLive(applyGrant)
            if (ready && pendingViewerReturn === request &&
                (viewerUri == null || returnPreparation?.request === request) &&
                admittedTimelineReturnSlotOrNull(
                    request, visible, route, applyAuthorized, applyGrant, viewerReturnScope,
                    returnUri, index, timeline, timelineGridState.layoutInfo.totalItemsCount
                ) == slot
            ) {
                // Keep the exact pre-open offset; only seek when the photo the
                // user ended on is offscreen.
                outcome = if (timelineGridState.isItemOnScreen(slot)) "on_screen" else "scrolled"
                if (outcome == "scrolled") timelineGridState.scrollToItem(slot)
            } else if (ready) outcome = "not_admitted"
        } else {
            val destination = when (route) {
                2 -> personGridState
                1 -> searchGridState
                else -> photosGridState
            }
            // A grid can be temporarily empty while a new permission-bound
            // projection finishes; never seek into a not-yet-mounted old list.
            val ready = withTimeoutOrNull(5000L) {
                snapshotFlow { destination.layoutInfo.totalItemsCount }
                    .first { it > index }
            } != null
            val applyGrant = readGalleryMediaGrant(context)
            if (ready && pendingViewerReturn === request &&
                (viewerUri == null || returnPreparation?.request === request) &&
                viewerReturnMatchesCurrentRoute(request, route, applyGrant,
                    viewerReturnGrantLive(applyGrant), viewerReturnScope) &&
                visible.getOrNull(index)?.uri == returnUri &&
                destination.layoutInfo.totalItemsCount > index
            ) {
                outcome = if (destination.isItemOnScreen(index)) "on_screen" else "scrolled"
                if (outcome == "scrolled") destination.scrollToItem(index)
                if (route == 1) vm.rotation.searchFold.show(destination, index)
            } else if (ready) outcome = "not_admitted"
        }
        end(outcome)
    }
    }

    // Reset only when the CONTENT of a context intentionally changes, not on Back/tab switches.
    // #641: a new order (sort, seed) starts both timelines at the top; opening
    // an album starts the album's at the top; leaving it keeps Photos where it
    // was. Saved keys: a rotation or process restore keeps the positions.
    var timelineOrderKey by rememberSaveable { mutableStateOf("") }
    var timelineAlbumKey by rememberSaveable { mutableStateOf("") }
    val latestVisible by rememberUpdatedState(visible)
    // The album is still open under this page (Search): Back returns to it, at its place.
    val albumWaits = albumRoute == null && navigation.albumBelow
    LaunchedEffect(albumRoute, sort, albumOrder?.seed, pageSorts.pictures, pageSorts.seed, albumWaits) {
        val orderKey = "${pageSorts.pictures}|${pageSorts.seed}"
        // #177: another order of the open album starts that album at the top, and leaves Pictures.
        val albumKey = albumRoute?.let { "$it|$sort|${albumOrder?.seed}" }.orEmpty()
        val orderChanged = timelineOrderKey.isNotEmpty() && timelineOrderKey != orderKey
        val pageChanged = !albumWaits && timelineAlbumKey != albumKey
        val albumOpened = albumRoute != null && pageChanged
        timelineOrderKey = orderKey
        if (pageChanged) timelineAlbumKey = albumKey
        // One plain grid for Pictures and albums, so the place of one is nothing to the other.
        // Not scrollToItem: that waits until the plain grid is first shown, which with the timeline
        // on is never, and an opened album kept the place of the last one (#1189).
        if (orderChanged || pageChanged) photosGridState.requestScrollToItem(0)
        // One list for Pictures and albums. An album that was open a moment ago is back at once,
        // without the empty moment that takes the rows to their top.
        if (albumOpened) ratioListState.requestScrollToItem(0)
        val reset = buildList {
            if (orderChanged) add(photosTimelineGridState)
            if (orderChanged || albumOpened) add(albumTimelineGridState)
        }
        // #1439: the real-shape rows too; they mount anew for the new list.
        if (orderChanged) picturesSurface.rows.requestScrollToItem(0)
        if (orderChanged || albumOpened) albumSurface.rows.requestScrollToItem(0)
        if (reset.isEmpty()) return@LaunchedEffect
        // Requested, as above: the album's timeline may never have been shown.
        reset.forEach { it.requestScrollToItem(0) }
        // The new order (async sort, album selection) and its timeline plan
        // arrive later and mount a fresh grid; settle on the top again once
        // that plan is displayed for the new catalogue.
        // #698: but never after the user has moved on: a drag on either
        // timeline, an opened photo or another layout before the new plan is
        // shown cancels this reset. The way back from a photo or a layout goes
        // to the photo, not to the top.
        val shown = awaitReadyUnlessUserDrags(
            reset.map { it.interactionSource.interactions },
            snapshotFlow { viewerUri != null || originalProportions || !timelineEnabled }, 15_000L
        ) {
            snapshotFlow { timelineDisplayed?.source?.takeIf { it === latestVisible } }
                .filterNotNull().first()
            withFrameNanos { }
        }
        if (shown) reset.forEach { it.requestScrollToItem(0) }
    }
    vm.rotation.TopOfEachPlace("search", searchGridState, searchFacets)
    // #2303: other words or chips are another list: the photos' own shapes start at its top too.
    // Not for a search on People: Pictures keeps its place behind it.
    if (tab == 0 && personFilter == null) LaunchedEffect(overviewSearch) {
        snapshotFlow { overviewSearch.query to overviewSearch.facets }.drop(1)
            .collect { ratioListState.requestScrollToItem(0) }
    }
    vm.rotation.TopOfEachPlace("person", personGridState, personFilter to personBwFolderOnly)

    fun openViewer(items: List<MediaRecord>, uri: String, hiddenMode: Boolean = false,
        startPositions: Map<String, Long>? = null, membership: MediaMembershipIndex? = null) {
        // #2303: a photo that has just left the page can still be on screen. Another one is not opened for it.
        if (items === visible) {
            val present = if (membership == null) selectionIndex(items, uri) >= 0
                else membership.currentOrNull(items)?.holdsUri(uri) == true
            if (!present) return
        }
        // A click can be delivered while a scoped-grant refresh is pending.
        // Do not animate its decoded thumbnail across an access boundary.
        val actual = readGalleryMediaGrant(context)
        sharedPhotoOrigin = SharedPhotoOrigins.take(uri, publishedGallery.epoch)
            ?.takeIf {
                actual == grants && grants.hasAny &&
                    publishedGallery.showable(grants)
            }
        lastSettledViewerUri = null
        viewerExitShared = false
        returnPreparation = null
        nativePersonReturn = null
        returnCommitted = false
        measuredReturnOrigin = null
        committedGestureFrame = null
        PerformanceSession.viewerOpened()
        vm.rotation.playback.clear()
        vm.rotation.clearDetailsLayers()
        vm.rotation.viewerFolders.reset()
        detailsLayers = emptyList()
        nestedDetailsOpen = emptyMap()
        viewerDetailsOpen = false
        viewerSheetFirst = true
        viewerRoute = Any()
        viewerFocusedUri = uri
        viewerStartPositions = startPositions
        viewerReturn.opened(uri, fromGrid = items === visible || items === pictures.items)
        hiddenViewer = hiddenMode
        viewerItems = items
        viewerAccessEpoch = publishedGallery.epoch
        viewerGrantAtOpen = grants
        viewerReturnScopeAtOpen = viewerReturnScope
        viewerUri = uri
    }
    fun closeViewer(keepReturnAnchor: Boolean = false) {
        if (viewerUri != null) {
            PerformanceSession.updateViewer()
            if (grants.hasAny && publishedGallery.showable(grants)) {
                viewerReturnStartNs = android.os.SystemClock.elapsedRealtimeNanos()
            }
        }
        viewerUri = null
        detailsLayers = emptyList()
        nestedDetailsOpen = emptyMap()
        vm.rotation.clearDetailsLayers()
        viewerDetailsOpen = false
        viewerItems = null
        viewerRoute = null
        viewerFocusedUri = null
        viewerStartPositions = null
        hiddenViewer = false
        vm.rotation.playback.clear()
        viewerAccessEpoch = -1L
        viewerGrantAtOpen = null
        viewerReturnScopeAtOpen = null
        shownInventory.release()
        sharedPhotoOrigin = null
        lastSettledViewerUri = null
        viewerExitShared = false
        if (returnPreparation != null && !keepReturnAnchor) {
            if (pendingViewerReturn != null) android.util.Log.i("ATLAS_RETURN",
                "outcome=dropped_on_close epoch=${pendingViewerReturn?.accessEpoch}/${publishedGallery.epoch}")
            pendingViewerReturn = null
            pendingRatioReturn = null
            pendingRatioAnchor = null
        }
        returnPreparation = null
        returnCommitted = false
        measuredReturnOrigin = null
        committedGestureFrame = null
        SharedPhotoOrigins.clear()
    }
    // Called on the main thread with the committed membership. Never restore a
    // captured action list or reopen a closed route; a replacement route is
    // projected only against its own current list and focus.
    fun reconcileHiddenViewer() {
        val current = viewerItems ?: return
        val entry = viewerUri ?: return
        val projected = HiddenMedia.viewerSnapshot(
            current, viewerFocusedUri ?: entry, hiddenKeys, hiddenViewer)
        if (projected == null) {
            closeViewer()
        } else if (projected.first !== current) {
            viewerItems = projected.first
            viewerUri = projected.second
            viewerFocusedUri = projected.second
            sharedPhotoOrigin = null
            viewerExitShared = false
        }
    }
    fun galleryAccessCurrent(): Boolean = grants.hasAny &&
        publishedGallery.showable(grants) && publishedGallery.epoch >= 0L
    fun shownSelection(): GalleryBatchSelection? =
        pictures.selectionHere(batchSelection, visible, publishedGallery.epoch, galleryAccessCurrent(),
            selectionHome == selectionHere)
    // VIEW-KEEP (#2032): AI Edit and Swap person replace the viewer while they are open, so on
    // ✕ or Back the viewer mounts again and its pager starts at viewerUri. Move that entry to the
    // photo the user was on, or they land on the photo they first opened, not the one they swiped to.
    fun keepViewerPlace() {
        val focused = viewerFocusedUri
        if (viewerUri != null && focused != null) viewerUri = focused
        viewerSheetFirst = viewerDetailsOpen
    }
    val publication = publishedGallery
    val visibility = hiddenKeys ?: prefetchedHidden
    fun membershipCurrent() = publishedGallery === publication && (hiddenKeys ?: prefetchedHidden) === visibility
    var pendingEditor by remember { mutableStateOf<PendingEditor?>(null) }
    fun openEditor(request: PendingEditor) {
        pendingEditor = null
        val photo = request.photo
        if (photo.isVideo || Uri.parse(photo.uri).authority != MediaStore.AUTHORITY ||
            request.viewer !== viewerRoute || request.grant != grants || readGalleryMediaGrant(context) != grants ||
            !galleryAccessCurrent() || aiEditSourceUri != null || swapPersonSourceUri != null) return
        val index = libraryMembership?.currentOrNull(media)
        if (index == null || !membershipCurrent()) {
            pendingEditor = request
            return
        }
        if (!index.holdsUri(photo.uri)) return
        keepViewerPlace()
        if (request.swap) {
            swapPersonSession = UUID.randomUUID().toString()
            swapPersonSourceUri = photo.uri
        } else {
            aiEditSession = UUID.randomUUID().toString()
            aiEditSourceUri = photo.uri
        }
    }
    // A selection rebase can finish after the tap's composition has been replaced.
    val latestEditor = rememberUpdatedState<(PendingEditor) -> Unit> { openEditor(it) }
    fun openAiEdit(photo: MediaRecord) = latestEditor.value(PendingEditor(photo, false, grants, viewerRoute))
    fun openSwapPerson(photo: MediaRecord) = latestEditor.value(PendingEditor(photo, true, grants, viewerRoute))
    @Composable fun PendingEditorEffect() {
        val request = pendingEditor ?: return
        LaunchedEffect(request, libraryMembership, grants, viewerRoute, CatalogSourceKey(publication)) {
            if (pendingEditor === request) latestEditor.value(request)
        }
    }
    PendingEditorEffect()
    val swapPersonPorts = remember(discoveryHost) {
        SwapPersonEntryPorts(
            discovery = discoveryHost,
            galleryGrant = { latestSearchGrant.value },
            media = { latestMedia.value },
            onRefresh = { vm.refresh() }
        )
    }
    // Stable across recompositions, so the viewer's off-main check runs once per photo.
    val latestOpenSwap = rememberUpdatedState<(MediaRecord) -> Unit> { photo -> openSwapPerson(photo) }
    val viewerSwapPerson = remember(context) {
        ViewerSwapPerson(
            eligible = { photo -> withContext(Dispatchers.IO) { SwapPersonMediaCheck.eligible(context, photo) } },
            open = { photo -> latestOpenSwap.value(photo) }
        )
    }
    // Focus only once the new MediaStore copy has appeared in the refreshed catalogue.
    @Composable fun SavedCopyFocusEffect() {
        val focus = pendingAiSavedUri ?: return
        LaunchedEffect(focus, aiEditSourceUri, swapPersonSourceUri, libraryMembership, CatalogSourceKey(publication), grants) {
            val index = libraryMembership?.currentOrNull(media) ?: return@LaunchedEffect
            if (pendingAiSavedUri == focus && aiEditSourceUri == null && swapPersonSourceUri == null &&
                membershipCurrent() && galleryAccessCurrent() && readGalleryMediaGrant(context) == grants &&
                index.holdsUri(focus)) {
                openViewer(media, focus, membership = index)
                pendingAiSavedUri = null
            }
        }
    }
    SavedCopyFocusEffect()
    // #365: selection batch results appear as one snackbar above the visible
    // pill (Scaffold snackbarHost). A new result replaces the old; no Undo.
    // Batch Trash is always a request to Android (createTrashRequest), which asks first
    // unless it lets Atlas manage media (#1648). ATLAS never deletes directly. Only
    // RESULT_OK means anything changed. TRASH-1 (#1188): Undo restores exactly the items
    // the provider confirms are still trashed from that action, by the same kind of request.
    var pendingUndoUris by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var undoInViewer by rememberSaveable { mutableStateOf(false) }
    val undoTrashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uris = pendingUndoUris
        pendingUndoUris = emptyList()
        if (result.resultCode == Activity.RESULT_OK) mediaManagement.answeredYes()
        val host = if (undoInViewer) viewerAlbumResultsHolder.value else selectionResults
        atlasScope.launch {
            val restored = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) withContext(Dispatchers.IO) {
                TrashPlan.succeeded(TrashOp.RESTORE, uris, TrashRepository(context).states(uris)).size
            } else 0
            vm.refresh()
            host?.show(when {
                restored > 0 -> if (restored == 1) "Restored 1 item" else "Restored $restored items"
                result.resultCode != Activity.RESULT_OK -> mediaManagement.refusal(result.resultCode)
                    ?.let { "Nothing was restored. The items are in Trash. $it." }
                    ?: "Undo cancelled. The items are in Trash."
                else -> "Nothing was restored. The items are in Trash."
            }, SelectionResultDuration.SHORT)
            if (restored > 0) mediaManagement.offer.succeeded()
        }
    }
    fun undoTrash(uris: List<String>, inViewer: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || pendingUndoUris.isNotEmpty()) return
        mediaManagement.offer.withdraw()
        val host = if (inViewer) viewerAlbumResultsHolder.value else selectionResults
        atlasScope.launch {
            try {
                val repo = TrashRepository(context)
                val valid = withContext(Dispatchers.IO) { TrashPlan.submittable(uris, repo.states(uris)) }
                if (valid.isEmpty()) {
                    host?.show("Nothing to undo. These items are no longer in Trash.")
                    return@launch
                }
                pendingUndoUris = valid
                undoInViewer = inViewer
                undoTrashLauncher.launch(IntentSenderRequest.Builder(repo.request(TrashOp.RESTORE, valid).intentSender).build())
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: Exception) {
                Log.w("AtlasTrash", "undo restore request failed for ${uris.size} items", e)
                pendingUndoUris = emptyList()
                host?.show("Couldn't ask Android to restore the items ($e). They are in Trash.")
            }
        }
    }
    /** Shows the moved-to-Trash result with Undo for the confirmed trashed survivors. */
    fun showTrashedWithUndo(uris: List<String>, inViewer: Boolean, text: String) {
        val host = if (inViewer) viewerAlbumResultsHolder.value else selectionResults
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uris.isEmpty()) { host?.show(text); return }
        atlasScope.launch {
            val trashed = withContext(Dispatchers.IO) {
                TrashRepository(context).states(uris).filterValues { it == TrashRowState.TRASHED }.keys.toList()
            }
            host?.show(text, movedToTrash = true, action = if (trashed.isEmpty()) null else
                SelectionResultAction("Undo", "atlas-trash-undo") { undoTrash(trashed, inViewer) })
            if (trashed.isNotEmpty()) mediaManagement.offer.succeeded()
        }
    }
    // Partial photo access: Android refuses ACCESS_MEDIA_LOCATION without asking twice (#1460 probe).
    fun fullPhotoAccessNow(): Boolean = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
    /** #1966: the message line on screen: the viewer's own while a photo is open, else the grid's. */
    fun messagesOnScreen(): SelectionResultMessages =
        viewerAlbumResultsHolder.value?.takeIf { viewerUri != null } ?: selectionResults
    /**
     * #1966: the open list without what was moved out of it. It then shows the next item, else the
     * one before it, else the grid. Under a place opened from Details it waits until that closes.
     */
    fun leaveMovedItems() {
        val current = viewerItems
        val focused = viewerFocusedUri ?: viewerUri
        if (current == null || focused == null || detailsLayers.isNotEmpty()) return
        // Hidden and the results of a search by picture do not go by folder; words may have found what a photo shows.
        val byPicture = hiddenViewer || faceStep != null || similarStep != null
        val ofSearch = !byPicture && tab == 3 && personFilter == null
        val ofAlbums = !byPicture && tab != 3 && personFilter == null && personPageOpening == null
        // Favourites follows Pictures, on its page and as a filter in Search (#1189).
        val asPictures = if (ofSearch) searchFacets.favouritesOn
            else ofAlbums && (albumRoute == null || albumRoute == FavouritesRoute.album)
        val left = viewerFolders.remaining(current, focused, ViewerPage(
            route = albumRoute?.takeIf { ofAlbums && openListUid == null },
            hiddenFolders = if (asPictures) hiddenAlbums else emptySet(),
            living = openListAlbum?.living?.takeIf { ofAlbums },
            searches = listOfNotNull(
                searchFacets.takeIf { ofSearch }?.let { if (sceneResults == null) it else it.copy(text = "") },
                overviewSearch.facets.takeIf { !byPicture && scopedActive }
                    ?.copy(text = if (pageSearch.byScenes) "" else overviewSearch.query))))
        if (left == null) closeViewer()
        else if (left.first !== current) {
            viewerItems = left.first
            viewerUri = left.second
            viewerFocusedUri = left.second
            reconcileHiddenViewer()
        }
    }
    // #568 Copy/Move to album: BatchOperations runs it; [stopped] says how far a stopped one came.
    fun finishAlbumTransfer(plan: AlbumTransferPlan, result: AlbumTransferResult, stopped: String? = null) {
        Log.i(TRANSFER_LOG, "done ${plan.mode.name} ok=${result.done} failed=${result.failed} " +
            "skipped=${result.skipped}")
        declutterFiling.rememberFolder(plan, result)
        if (plan.fromViewer && plan.mode == AlbumTransferMode.MOVE && result.done > 0) {
            viewerFolders.onMoved(plan)
            leaveMovedItems()
        }
        // #1966: the one item of the Hidden viewer; its copy is a new file that Atlas does not hide.
        val shownCopy = plan.fromViewer && plan.mode == AlbumTransferMode.COPY && result.done > 0 &&
            plan.steps.any { HiddenMedia.keyOf(it.source) in hiddenKeys.orEmpty() }
        val results = if (plan.fromViewer) messagesOnScreen() else selectionResults
        results.show(stopped ?: (albumTransferMessage(plan.mode, plan.target.title, result) +
            if (shownCopy) ". The copy is not hidden." else ""),
            retryMediaLocation = plan.mode == AlbumTransferMode.COPY && result.locationUnavailable > 0 &&
                fullPhotoAccessNow())
    }
    fun recordMediaLocationChoice() {
        albumOrderStore.edit().putBoolean("mediaLocationAsked", true).apply()
    }
    fun finishPendingCopy() {
        val plan = pendingCopy
        pendingCopy = null
        copyAwaitingChoice = false
        if (plan == null) {
            batchOperating = false
            messagesOnScreen().show("Selection changed · select again")
            return
        }
        // MediaStoreAlbumTransfer rechecks the live location grant at each original read.
        batchOps.transfer(plan, grants)
        batchOperating = false
    }
    fun locationGrantedNow(): Boolean = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun locationRationaleNow(): Boolean = (context as? Activity)?.let {
        androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(
            it, Manifest.permission.ACCESS_MEDIA_LOCATION)
    } ?: false
    fun retryNeedsSettings(): Boolean = shouldOpenMediaLocationSettings(
        albumOrderStore.getBoolean("mediaLocationRequestDenied", false),
        locationRationaleNow(), locationGrantedNow())
    fun openLocationSettings() {
        try {
            context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)))
        } catch (failure: Exception) {
            Log.w(TRANSFER_LOG, "original location Settings failed", failure)
            messagesOnScreen().show("Couldn't open Android Settings")
        }
    }
    val mediaLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (retryLocationRequestInFlight && !copyRequestInFlight) {
            retryLocationRequestInFlight = false
            albumOrderStore.edit().putBoolean("mediaLocationRequestDenied", !granted).apply()
            Log.i(TRANSFER_LOG, "original location retry result=$granted")
            if (!granted && retryNeedsSettings()) {
                retryLocationSettingsChoice = true
            } else {
                messagesOnScreen().show(if (granted) "Photo location access enabled for future copies"
                    else "Location access not granted · future copies may omit location")
            }
        } else if (copyRequestInFlight && !retryLocationRequestInFlight) {
            copyRequestInFlight = false
            albumOrderStore.edit().putBoolean("mediaLocationRequestDenied", !granted).apply()
            Log.i(TRANSFER_LOG, "original location request result=$granted")
            finishPendingCopy()
        }
    }
    fun answerCopyLocation(allow: Boolean) {
        if (!copyAwaitingChoice) return
        if (retryLocationRequestInFlight || copyRequestInFlight) return
        copyAwaitingChoice = false
        recordMediaLocationChoice()
        if (allow && pendingCopy != null) {
            copyRequestInFlight = true
            try {
                mediaLocationLauncher.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
            } catch (failure: Exception) {
                Log.w(TRANSFER_LOG, "original location request failed", failure)
                copyRequestInFlight = false
                finishPendingCopy()
            }
        } else {
            finishPendingCopy()
        }
    }
    LaunchedEffect(copyAwaitingChoice) {
        // Recreation can retain the fact of a prompt, but not its plan.
        if (copyAwaitingChoice && pendingCopy == null) answerCopyLocation(false)
    }
    if (copyAwaitingChoice && pendingCopy != null) {
        @Composable fun CopyConsentDialog() {
            MediaLocationConsentDialog(onAllow = { answerCopyLocation(true) },
                onNotNow = { answerCopyLocation(false) })
        }
        CopyConsentDialog()
    }
    // A completed copy is never replayed by retry: no transfer plan is created here.
    if (retryLocationChoice) {
        @Composable fun RetryLocationDialog() {
            MediaLocationRetryDialog(settings = retryNeedsSettings(), onAllow = {
                if (!copyRequestInFlight && !retryLocationRequestInFlight) {
                    retryLocationChoice = false
                    recordMediaLocationChoice()
                    if (locationGrantedNow()) {
                        messagesOnScreen().show("Photo location access enabled for future copies")
                    } else if (retryNeedsSettings()) {
                        openLocationSettings()
                    } else {
                        retryLocationRequestInFlight = true
                        try {
                            mediaLocationLauncher.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
                        } catch (failure: Exception) {
                            Log.w(TRANSFER_LOG, "original location retry request failed", failure)
                            retryLocationRequestInFlight = false
                            retryLocationSettingsChoice = true
                        }
                    }
                }
            }, onNotNow = { retryLocationChoice = false })
        }
        RetryLocationDialog()
    }
    if (retryLocationSettingsChoice) {
        @Composable fun RetryLocationSettingsDialog() {
            MediaLocationSettingsDialog(onOpenSettings = {
                retryLocationSettingsChoice = false
                openLocationSettings()
            }, onNotNow = { retryLocationSettingsChoice = false })
        }
        RetryLocationSettingsDialog()
    }
    // Photo DNA Trash is also only a request to Android (#442), after its own counted review.
    val photoDnaTrashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        photoDnaVerifying = false
        if (result.resultCode == Activity.RESULT_OK) {
            vm.refresh()
            mediaManagement.answeredYes()
            Toast.makeText(context, "Moved selected copies to Android Trash",
                Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(context, (mediaManagement.refusal(result.resultCode)?.let { "Not moved to Trash. $it" }
                ?: "Trash canceled") + " · your photos are unchanged",
                Toast.LENGTH_SHORT).show()
        }
    }
    fun photoDnaLiveTokensOrNull(): PhotoDnaTokens? = latestPhotoDnaTokens.value.takeIf {
        readGalleryMediaGrant(context) == grants &&
            vm.publishedInventory.value.epoch == publishedGallery.epoch &&
            galleryAccessCurrent()
    }
    fun requestPhotoDnaTrash(request: CurationReviewRequest) {
        val held = currentPhotoDna(photoDna, photoDnaLiveTokensOrNull()) ?: run {
            Toast.makeText(context, "Your library changed. Review again; nothing was trashed.",
                Toast.LENGTH_LONG).show()
            return
        }
        if (photoDnaVerifying) return
        if (Build.VERSION.SDK_INT < 30) {
            Toast.makeText(context, "Android Trash requires Android 11 or newer",
                Toast.LENGTH_LONG).show()
            return
        }
        val liveTokens = held.tokens
        val liveSource = curationRecords
        val grantAtStart = grants
        photoDnaVerifying = true
        atlasScope.launch {
            var launched = false
            try {
                // Fresh full-byte read of every copy, then the plan's own
                // recheck, then the MediaStore metadata preflight: all off main.
                val check = withContext(Dispatchers.IO) {
                    val worker = currentCoroutineContext()
                    val recheck = recheckPhotoDnaTrash(held, request, liveTokens, liveSource,
                        hash = { record ->
                            hashAuthorizedMedia(context.contentResolver, record,
                                stillAuthorized = {
                                    readGalleryMediaGrant(context) == grantAtStart
                                },
                                checkCancelled = { worker.ensureActive() })
                        },
                        checkpoint = { worker.ensureActive() })
                    if (recheck is PhotoDnaTrashCheck.Ready &&
                        !(DeclutterTrashPreflight.unchanged(context.contentResolver,
                            listOf(recheck.keeper)) &&
                            DeclutterTrashPreflight.unchanged(context.contentResolver,
                                recheck.selected))) {
                        PhotoDnaTrashCheck.Refused(
                            "Selected files changed or became inaccessible. Nothing was trashed.")
                    } else recheck
                }
                // The user may have navigated or the grant changed while reading.
                if (photoDnaLiveTokensOrNull() != liveTokens || !photoDnaOpen) {
                    Toast.makeText(context, "Your library changed. Review again; nothing was trashed.",
                        Toast.LENGTH_LONG).show()
                    return@launch
                }
                when (check) {
                    is PhotoDnaTrashCheck.Refused ->
                        Toast.makeText(context, check.reason, Toast.LENGTH_LONG).show()
                    is PhotoDnaTrashCheck.Ready -> {
                        val trash = MediaStore.createTrashRequest(context.contentResolver,
                            check.selected.map { Uri.parse(it.uri) }, true)
                        photoDnaTrashLauncher.launch(
                            IntentSenderRequest.Builder(trash.intentSender).build())
                        launched = true
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(context, "Couldn't verify selected files. Nothing was trashed.",
                    Toast.LENGTH_LONG).show()
            } finally {
                if (!launched) photoDnaVerifying = false
            }
        }
    }
    /**
     * #2317: one tap on an action of the selection. The library may have been published again since the
     * photos were chosen, and the page then needs a moment to bring its selection over. [act] gets the
     * same choice on the newest library, without the photos that are gone: never an older library's, and
     * the tap is never lost. When it can't act, a message and [BATCH_LOG] say why.
     */
    fun onSelectionTap(action: String, act: (GalleryBatchSelection) -> Unit) {
        val selection = batchSelection
        fun refuse(why: String, said: String?) {
            Log.i(BATCH_LOG, "$action refused: $why; selected=${selection?.count} from epoch=${selection?.epoch}, " +
                "library epoch=${publishedGallery.epoch}")
            said?.let(selectionResults::show)
        }
        when {
            selection == null -> refuse("nothing is being selected", null)
            batchOperating -> refuse("another action is running", null)
            !galleryAccessCurrent() -> refuse("photo access changed", "Photo access changed · select again")
            selection.isCurrentFor(visible, publishedGallery.epoch, true) -> act(selection)
            else -> {
                batchOperating = true
                atlasScope.launch {
                    val now = try {
                        selection.onNewest { publishedGallery.items to publishedGallery.epoch }
                    } finally {
                        batchOperating = false
                    }
                    when {
                        batchSelection == null -> refuse("the selection was closed", null)
                        !galleryAccessCurrent() ->
                            refuse("photo access changed", "Photo access changed · select again")
                        now.count == 0 && selection.count > 0 ->
                            refuse("none of them is in the library now", "Selection changed · select again")
                        else -> {
                            Log.i(BATCH_LOG, "$action on ${now.count} of ${selection.count}: the library went from " +
                                "epoch ${selection.epoch} to ${now.epoch}")
                            act(now)
                        }
                    }
                }
            }
        }
    }
    fun shareBatch() = onSelectionTap("SHARE") { selection ->
        batchShareLimitText(batchShareLimit(selection.uris))?.let { limit ->
            selectionResults.show(limit)
            return@onSelectionTap
        }
        batchOperating = true
        atlasScope.launch {
            try {
                val records = withContext(Dispatchers.Default) {
                    val worker = currentCoroutineContext()
                    resolveBatchSelection(selection, selection.source) { worker.ensureActive() }
                }
                if (records.isNullOrEmpty() || batchSelection == null) {
                    selectionResults.show("Selection changed · select again to share")
                    return@launch
                }
                val send = batchShareIntent(records.map { it.uri },
                    anyVideo = records.any { it.isVideo }, anyPhoto = records.any { !it.isVideo })
                context.startActivity(Intent.createChooser(send, null)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (_: ActivityNotFoundException) {
                selectionResults.show("No app can share these items")
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Log.w("ATLAS_BATCH", "share of ${selection.count} items failed", failure)
                selectionResults.show(batchShareFailureText(failure))
            } finally {
                batchOperating = false
            }
        }
    }
    fun trashBatch() = onSelectionTap("TRASH") { selection ->
        batchOps.start(BatchRoundAction.TRASH, selection, grants)
    }
    // HIDE-1 (#585): one atomic, serialized write of a key set. Nothing on disk
    // changes. [onResult] runs on the main thread after the durable write.
    val hiddenResults = remember { HiddenUndoMessages() }
    // ONE-2 (#1210): selection and Hide results share one lane; the newer replaces the older.
    OneMessageLane(selectionResults, hiddenResults)
    val hiddenWriteLock = remember { kotlinx.coroutines.sync.Mutex() }
    // Membership, durable write, publication and result run under one lock, so a
    // repeated or rapid operation always sees the committed state. Results and
    // Undo cover only the keys that really changed, and Undo is fenced: it only
    // reverts keys still in the state this operation produced.
    suspend fun commitHidden(records: List<MediaRecord>, hide: Boolean): Boolean =
        hiddenWriteLock.withLock {
            val current = hiddenKeys
            if (records.isEmpty() || current == null) return@withLock false
            val byKey = records.associateBy { HiddenMedia.keyOf(it) }
            val changed = HiddenMedia.delta(current, byKey.keys, hide)
            if (changed.isEmpty()) return@withLock true // already in that state: no write, Undo untouched
            val ok = withContext(Dispatchers.IO) {
                if (hide) hiddenStore.hide(changed) else hiddenStore.unhide(changed)
            }
            if (!ok) {
                // Whole operation rolled back; the in-memory set is unchanged.
                hiddenResults.showError(
                    if (hide) "Couldn't hide items. Try again." else "Couldn't unhide items. Try again.")
                return@withLock false
            }
            hiddenKeys = if (hide) HiddenMedia.withHidden(current, changed)
                else HiddenMedia.withoutHidden(current, changed)
            // The ViewModel's live set survives recreation; keep it equal to this one.
            hiddenKeys?.let { vm.hiddenLive.committed(it) }
            reconcileHiddenViewer()
            // Open face and similar results follow the Hidden set (SearchRetentionFence, KEEP-2 #2266).
            // Only a page that asks about the faces on a photo hidden just now closes.
            if (hide) vm.closeFacePickersOf(changed)
            val changedRecords = changed.mapNotNull { byKey[it] }
            val what = if (changed.size == 1) (if (changedRecords.first().isVideo) "Video" else "Photo")
                else "${changed.size} items"
            hiddenResults.show(what + if (hide) " hidden" else " unhidden", hidItems = hide) {
                atlasScope.launch {
                    val now = hiddenKeys ?: return@launch
                    val keep = HiddenMedia.stillUndoable(now, changed, hide).toSet()
                    if (keep.isEmpty()) {
                        hiddenResults.showError("Can't undo: these items changed since.")
                    } else {
                        commitHidden(changedRecords.filter { HiddenMedia.keyOf(it) in keep }, !hide)
                    }
                }
            }
            true
        }
    fun changeHidden(
        records: List<MediaRecord>, hide: Boolean, onResult: (Boolean) -> Unit = {}
    ) {
        atlasScope.launch { onResult(commitHidden(records, hide)) }
    }
    fun hideBatch() = onSelectionTap("HIDE") { selection ->
        batchOperating = true
        atlasScope.launch {
            try {
                val records = withContext(Dispatchers.Default) {
                    val worker = currentCoroutineContext()
                    resolveBatchSelection(selection, selection.source) { worker.ensureActive() }
                }
                if (records == null || batchSelection == null) {
                    selectionResults.show("Selected files changed. Select again; nothing was hidden.")
                } else if (commitHidden(records, hide = true)) {
                    // A failed write keeps the selection so the user can retry.
                    batchSelection = null; pendingSelectionRestore = null
                }
            } finally {
                // Released only after the durable write and result finished.
                batchOperating = false
            }
        }
    }
    fun favouriteBatch() = onSelectionTap("FAVOURITE") { selection ->
        if (selection.uris.isNotEmpty()) batchOps.start(BatchRoundAction.FAVOURITE, selection, grants)
    }
    /** #1966: where the item on screen is found: Hidden for a hidden one, which the library leaves out. */
    val viewerLibrary = if (hiddenViewer && detailsLayers.isEmpty()) hiddenItems.orEmpty() else media
    /** Copies or moves the selection, or with [viewed] exactly that one item, open in the viewer (#1966). */
    fun transferBatch(mode: AlbumTransferMode, target: AlbumTransferTarget, viewed: String?) {
        fun results() = if (viewed == null) selectionResults else messagesOnScreen()
        // #783: the target tap must never be a silent no-op. A catalogue reload
        // while the picker was up can leave no selection (or one rebased to
        // zero items); say so with the existing snackbar and do nothing else.
        val selection = if (viewed == null) batchSelection
            else viewerFolders.selectionOf(viewed, viewerLibrary, publishedGallery.epoch)
        when (gateBatchTransfer(selection, batchOperating || copyRequestInFlight || retryLocationRequestInFlight || copyAwaitingChoice, galleryAccessCurrent(),
            Build.VERSION.SDK_INT >= 30)) {
            BatchTransferGate.IGNORE -> return
            BatchTransferGate.SELECTION_CHANGED -> {
                results().show("Selection changed · select again")
                return
            }
            BatchTransferGate.ACCESS_CHANGED -> {
                results().show("Photo access changed · select again")
                return
            }
            BatchTransferGate.PROCEED -> Unit
        }
        if (selection == null) return
        batchOperating = true
        Log.i(TRANSFER_LOG, "start ${mode.name} items=${selection.count}")
        atlasScope.launch {
            Log.i(TRANSFER_LOG, "running")
            var handedOff = false
            try {
                // IO, not Default: right after a copy the new photos start
                // CPU-bound indexing on the small Default pool, and a move must
                // not queue behind it. The pass itself is one cheap scan.
                val records = withContext(Dispatchers.IO) {
                    val worker = currentCoroutineContext()
                    // The picker is a separate screen: the library may have been published again while it
                    // was open (e.g. after a previous copy). The photos that are gone stay out (#2317);
                    // MediaStore still checks every other one (byte count for a copy, consent for a move).
                    val chosen = if (viewed != null) selection
                        else selection.onNewest { publishedGallery.items to publishedGallery.epoch }
                    resolveBatchSelection(chosen, chosen.source) { worker.ensureActive() }
                }
                if (records.isNullOrEmpty() ||
                    records.any { !viewerCanChangeInMediaStore(it.uri, Build.VERSION.SDK_INT) }) {
                    Log.i(TRANSFER_LOG, "stale selection")
                    results().show("Selection changed · select again")
                    return@launch
                }
                Log.i(TRANSFER_LOG, "resolved ${records.size}")
                val plan = withContext(Dispatchers.IO) {
                    planAlbumTransfer(mode, target, records,
                        MediaStoreAlbumTransfer.takenNames(context.contentResolver, target))
                        .copy(fromViewer = viewed != null)
                }
                Log.i(TRANSFER_LOG, "plan steps=${plan.steps.size} there=${plan.alreadyThere.size} " +
                    "otherVolume=${plan.otherVolume.size}")
                if (plan.steps.isEmpty()) {
                    finishAlbumTransfer(plan, AlbumTransferResult(0, plan.otherVolume.size,
                        plan.alreadyThere.size))
                } else if (mode == AlbumTransferMode.COPY) {
                    // Ordinary copy never requires a grant. Ask only for optional original GPS.
                    val granted = ContextCompat.checkSelfPermission(context,
                        Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
                    if (shouldOfferMediaLocation(mode, plan.steps.any { !it.source.isVideo },
                            albumOrderStore.getBoolean("mediaLocationAsked", false), granted,
                            fullPhotoAccessNow())) {
                        pendingCopy = plan
                        copyAwaitingChoice = true
                        handedOff = true
                    } else {
                        batchOps.transfer(plan, grants)
                    }
                } else {
                    // Move rewrites rows ATLAS may not own: each round waits for Android's write consent.
                    batchOps.transfer(plan, grants)
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                Log.i(TRANSFER_LOG, "cancelled")
                throw cancel
            } catch (failure: Exception) {
                Log.w(TRANSFER_LOG, "transfer failed: ${failure.javaClass.simpleName}", failure)
                results().show(if (mode == AlbumTransferMode.COPY)
                    "Couldn't copy the selection" else "Couldn't move the selection")
            } finally {
                if (!handedOff) batchOperating = false
            }
        }.invokeOnCompletion { cause ->
            // A job cancelled before its body ran never reaches its finally.
            if (cause != null) {
                Log.i(TRANSFER_LOG, "ended ${cause.javaClass.simpleName}")
                if (pendingCopy == null) batchOperating = false
            }
        }
    }
    // #1853 Rename folder: Android's write consent, then every item verified.
    // A completed rename carries the folder's order and hidden flag to the
    // new name and keeps the folder page open on it.
    val folderRename = rememberFolderRenameFlow(selectionResults, hiddenKeys) { result ->
        vm.refresh()
        if (result.complete) {
            val moved = rekeyAlbumPreferences(
                AlbumKeyedPreferences(albumCustomOrder, hiddenAlbums), result.source, result.destination)
            if (moved.order != albumCustomOrder) {
                albumCustomOrder = moved.order
                persistAlbumCustomOrder(moved.order)
                albumOrderRevision++
            }
            if (moved.hidden != hiddenAlbums) {
                hiddenAlbums = moved.hidden
                HiddenAlbums.write(albumOrderStore, moved.hidden)
            }
            if (album == result.source.relativePath && albumVolume == result.source.volumeName) {
                album = result.destination.relativePath
                albumVolume = result.destination.volumeName
            }
        }
    }
    folderRename?.let { FolderRenameSheet(it) }
    // #1855: the open folder page is an empty folder made in Atlas.
    val openEmptyFolder = albumRoute?.let { emptyFolders.find(AlbumBucketKey(it.volumeName, it.relativePath)) }
    if (newFolderOpen) {
        @Composable fun NewFolderRoute() {
            val real = physicalFolders
            NameSheet(
                title = "New folder", initial = "", confirmLabel = "Create", placeholder = "Folder name",
                check = { typed ->
                    if (real == null) AlbumNameCheck.Blank
                    else emptyFolderNameCheck(typed, real + emptyFolders.entries.map { it.key })
                },
                onConfirm = { name ->
                    if (real != null && emptyFolders.create(name, real) is EmptyFolderChange.Created) {
                        newFolderOpen = false
                        selectionResults.show("Folder created. Copy or move photos into it")
                    }
                },
                onDismiss = { newFolderOpen = false }
            )
        }
        NewFolderRoute()
    }
    val renamingEmptyFolder = openEmptyFolder
    if (renameEmptyFolderOpen && renamingEmptyFolder != null) {
        @Composable fun RenameFolderRoute() {
            val real = physicalFolders.orEmpty()
            NameSheet(
                title = "Rename folder", initial = renamingEmptyFolder.name, confirmLabel = "Save",
                placeholder = "Folder name",
                check = { typed ->
                    emptyFolderNameCheck(typed, real + emptyFolders.entries
                        .filter { it != renamingEmptyFolder }.map { it.key },
                        current = renamingEmptyFolder.name, volumeName = renamingEmptyFolder.volumeName)
                },
                onConfirm = { name ->
                    when (val change = emptyFolders.rename(renamingEmptyFolder.key, name, real)) {
                        is EmptyFolderChange.Refused -> Unit
                        is EmptyFolderChange.Renamed -> {
                            renameEmptyFolderOpen = false
                            album = change.to.relativePath
                            albumVolume = change.to.volumeName
                            selectionResults.show("Renamed to ${change.to.name}")
                        }
                        else -> renameEmptyFolderOpen = false
                    }
                },
                onDismiss = { renameEmptyFolderOpen = false }
            )
        }
        RenameFolderRoute()
    }
    // Samsung "Unfavourite": every selected item is already a favourite.
    val selectionForFavourite = batchSelection
    val selectionAllFavourite by produceState(false, selectionForFavourite) {
        val selected = selectionForFavourite
        value = false
        if (selected == null || selected.count == 0) return@produceState
        value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            resolveBatchSelection(selected, selected.source) { worker.ensureActive() }
                ?.let { records -> records.isNotEmpty() && records.all { it.isFavorite } } == true
        }
    }
    // A picker never outlives its selection (Back, a new scope or lost access).
    LaunchedEffect(batchSelection == null) {
        if (batchSelection == null) albumPicker = null
    }
    // Leaving an album route: back to Insights when a row opened it, else Albums.
    fun closeAlbumRoute() {
        val toInsights = insightsReturn
        album = null
        albumVolume = null
        if (albumReturnToAlbums) tab = 1
        albumReturnToAlbums = false
        if (toInsights) {
            settingsOpen = true
            insightsOpen = true
        }
    }
    fun openTrashPage() {
        // SELECT-2 (#1187): from a result list that lies over the other pages; Back returns to it.
        if (faceStep != null) leaveFaceResults() else if (similarStep != null) leaveSimilarResults()
        personFilter = null
        if (album != null) closeAlbumRoute()
        settingsOpen = false
        tab = 1
        trashOpen = true
    }
    // A function of its own keeps AtlasApp under its size limit (AtlasAppSizeGuardTest).
    @Composable fun SelectionBatches() {
        BatchOperationHost(batchOps, BatchScreen(
            results = selectionResults,
            selection = { batchSelection },
            select = {
                batchSelection = it
                if (it == null) pendingSelectionRestore = null
            },
            shown = {
                if (selectionHere.results != null || tab == 0 && personFilter == null && personPageOpening == null)
                    visible to publishedGallery.epoch else null
            },
            listReady = {
                tab != 0 && selectionHere.results == null || !(browsingPending || searchPending ||
                    (visible.isEmpty() && (busy || hiddenKeys == null)))
            },
            reselect = {
                selectionHome = selectionHere
                pendingSelectionRestore = null
                batchSelection = it
            },
            onTransferred = ::finishAlbumTransfer,
            onLibraryChanged = vm::refresh,
            onUndo = { uris -> undoTrash(uris, inViewer = false) },
            onTrashedBeforeRestart = { showTrashedWithUndo(it, inViewer = false, text = "Moved selected items to Trash") },
            onOpenTrash = ::openTrashPage,
            viewerResults = ::messagesOnScreen))
    }
    SelectionBatches()
    // #1854 Delete folder: Android's Trash request, then what the provider confirms.
    val deleteFolder = rememberFolderTrash(selectionResults, hiddenKeys,
        onResult = { folder, allTrashed ->
            vm.refresh()
            if (allTrashed && album == folder.relativePath && albumVolume == folder.volumeName) {
                closeAlbumRoute()
            }
        },
        onUndo = { uris -> undoTrash(uris, inViewer = false) },
        onOpenTrash = ::openTrashPage)
    // A row opens the existing grid scoped to exactly what the row counted, largest first.
    fun openInsightsRow(row: InsightsRow) {
        // NAV-1: a row's grid replaces Settings → Insights on screen, but it is
        // a page on top of them: Back returns to Insights.
        vm.jumpNav()
        pageSorts.openInsights()
        when (val scope = row.scope) {
            is InsightsScope.Folder -> {
                album = scope.relativePath
                albumVolume = scope.volumeName
            }
            else -> {
                album = INSIGHTS_ROUTE_PREFIX + scope.encode()
                albumVolume = INSIGHTS_ROUTE_VOLUME
            }
        }
        albumSelectedFilter = AlbumMediaFilter.ALL
        albumReturnToAlbums = false
        insightsReturn = true
        // Close both in this event, so a later effect can't read as a close.
        insightsOpen = false
        settingsOpen = false
        tab = 0
    }
    // What opens after a row's grid is not one: its order and its Back are for that grid only.
    LaunchedEffect(album) { if (album == null) insightsReturn = false }
    // This later, general BackHandler takes precedence over the earlier
    // Settings handler. Close the visible Settings (or Diagnostics) route
    // before modifying any of the originating tab's background state.
    PageBackHandler(enabled = settingsOpen || coverSession != null || declutterFolder != null ||
        viewerUri != null || batchSelection != null || statusOpen ||
        personFilter != null || album != null || tab != 0 || navigation.depth > 0, motion = pageMotion,
        preview = navigation.depth > 0 && coverSession == null && viewerUri == null && batchSelection == null) {
        when {
            statusOpen -> statusOpen = false
            insightsOpen -> insightsOpen = false
            settingsOpen -> settingsOpen = false
            coverSession != null -> coverSession = null
            declutterFolder != null -> closeDeclutter()
            viewerUri != null -> closeViewer()
            batchSelection != null -> {
                batchSelection = null
                pendingSelectionRestore = null
            }
            // NAV-1: back to the entry under this one, exactly as it was.
            vm.popNav() -> Unit
            personFilter != null -> personFilter = null
            tab == 0 && album != null && insightsReturn -> closeAlbumRoute()
            tab == 0 && album != null -> {
                album = null
                albumVolume = null
                if (albumReturnToAlbums) tab = 1
                albumReturnToAlbums = false
            }
            tab == 1 && hideAlbumsOpen -> hideAlbumsOpen = false
            tab == 1 && photoDnaOpen -> photoDnaOpen = false
            tab == 1 && storiesOpen -> storiesOpen = false
            tab == 1 && !collectionsLandingOpen -> collectionsLandingOpen = true
            // People is a Collections category, not a slab place: its Back is
            // the landing (a People opened from the landing pops there anyway).
            tab == 2 -> { tab = 1; collectionsLandingOpen = true }
            else -> tab = 0
        }
    }

    // #505: no blocking "Updating your allowed photos" screen. The last
    // published or cached catalogue is shown at once and refreshed in the
    // background. Only a first-ever scan with nothing to show yet lands here.
    if (access && !publishedGallery.showable(grants)) {
        @Composable fun FirstScanRoute() {
            Column(Modifier.fillMaxSize().padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (awaitedReadFailed(failedInventoryEpoch, awaitingScopedRefresh)) {
                    Text("Couldn't load your photos.",
                        color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        requestScopedRefresh(grants)
                    }) { Text("Retry") }
                } else {
                    nl.atlas.gallery.featuredesign.AtlasFirstScanLoading()
                }
            }
        }
        FirstScanRoute()
        return
    }

    // Cover chooser is a separate, nonpersisted route. Re-authorize every
    // candidate/page action and keep the ordinary album list unmounted while
    // choosing. No MediaStore mutation or raw URI preference ever occurs.
    if (coverSession != null) {
        AtlasCoverChooserRoute(
            coverSessionState, coverPreferencesState, currentCoverSession,
            ::currentCoverSourceOrNull, media, publishedGallery.epoch,
            activeCoverPreferences, coverPage, coverPageFailed)
        return
    }

    val folderForReview = declutterFolder
    if (folderForReview != null) {
      // Declutter is a regular themed page, not a forced-dark media viewer.
      // APP-SIZE (#2025): a local composable keeps this route body out of AtlasApp().
      @Composable fun DeclutterPage() {
      Box(Modifier.fillMaxSize().background(AtlasPageColor).pageLayer(pageMotion)) {
        val itemsForReview = declutterItems
        val lifecycle = LocalLifecycleOwner.current.lifecycle
            DeclutterRouteBody(
                folder = folderForReview,
                items = itemsForReview,
                scopeKey = declutterPersistentScope,
                validationError = declutterTrashError,
                verifying = trashPreflightPending || pendingDeclutterTrash != null || completedDeclutterBatch != null,
                completedBatch = completedDeclutterBatch,
                onBatchConsumed = { finished ->
                    completedDeclutterBatch = null
                    if (finished) closeDeclutter()
                },
                retention = vm.rotation.declutterReview,
                compareSimilar = declutterSourceKind == "photo-dna",
                filing = declutterFiling,
                albums = pickerAlbumCards?.albums,
                emptyFolders = emptyFolders.entries,
                onFile = { item, mode, target ->
                    if (!trashPreflightPending && pendingDeclutterTrash == null)
                        declutterFiling.file(item, mode, target, galleryAccessCurrent())
                },
                onExit = ::closeDeclutter,
                onSwipePerformed = { completeGesture(GestureTips.Kind.CLEAN_UP) },
                onSearchWholeLibrary = {
                    // Leave the transient review route without submitting Trash.
                    // The global Search destination starts with its own query.
                    // NAV-1: Back from Search returns to this deck.
                    vm.jumpNav()
                    closeDeclutter()
                    tab = 3
                },
                trashSupported = Build.VERSION.SDK_INT >= 30,
                onTrashRequest = { selected ->
                    val ownerDeck = itemsForReview ?: return@DeclutterRouteBody
                    declutterTrashError = null
                    // A left swipe NEVER deletes. Counted Delete only asks Android for Trash.
                    if (Build.VERSION.SDK_INT < 30) {
                        Toast.makeText(context,
                            "Android Trash requires Android 11 or newer",
                            Toast.LENGTH_LONG).show()
                    } else if (selected.isEmpty() || selected.size > DECLUTTER_TRASH_BATCH_SIZE ||
                        selected.distinctBy { it.uri }.size != selected.size ||
                        selected.any { Uri.parse(it.uri).authority != MediaStore.AUTHORITY }) {
                        Toast.makeText(context,
                            "Cannot prepare a bounded, valid MediaStore Trash request",
                            Toast.LENGTH_LONG).show()
                    } else if (!trashPreflightPending && pendingDeclutterTrash == null &&
                        completedDeclutterBatch == null && galleryAccessCurrent()) {
                        // A photo can change AFTER it was reviewed. Validate
                        // only the staged MediaStore entries off main thread.
                        trashPreflightPending = true
                        val grantAtStart = grants
                        val batch = selected.toList()
                        val owner = DeclutterTrashOwner(ownerDeck, batch, grantAtStart)
                        atlasScope.launch {
                            try {
                                // TIDY-1C: a card Moved from the deck is checked where it now is.
                                val filedAtStart = declutterFiling.filedMoves
                                val unchanged = DeclutterTrashPreflight.inFront(lifecycle) {
                                    withContext(Dispatchers.IO) {
                                        DeclutterTrashPreflight.unchanged(context.contentResolver,
                                            batch.map { it.atFiledLocation(filedAtStart) })
                                    }
                                }
                                if (declutterFolder != folderForReview ||
                                    !owner.isCurrent(declutterItems, grants, readGalleryMediaGrant(context)) ||
                                    !galleryAccessCurrent()) {
                                    // Prevent an old async review from launching
                                    // OS Trash after navigation to a new deck.
                                    return@launch
                                }
                                if (!unchanged) {
                                    val reason = "Selected files changed or became inaccessible. " +
                                        "Start this review again; ${declutterRounds.soFar("nothing was trashed")}."
                                    declutterTrashError = reason
                                    Log.w("ATLAS_DECLUTTER", reason)
                                    Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                                    return@launch
                                }
                                val request = MediaStore.createTrashRequest(
                                    context.contentResolver,
                                    batch.map { Uri.parse(it.uri) },
                                    true
                                )
                                pendingDeclutterTrash = owner
                                trashLauncher.launch(
                                    IntentSenderRequest.Builder(request.intentSender).build()
                                )
                            } catch (cancel: kotlinx.coroutines.CancellationException) {
                                throw cancel
                            } catch (failure: Exception) {
                                if (pendingDeclutterTrash === owner) pendingDeclutterTrash = null
                                Log.w("ATLAS_DECLUTTER", "Trash validation or launch failed", failure)
                                Toast.makeText(context, "Couldn't verify selected files. " +
                                    declutterRounds.soFar("Nothing was trashed") + ".",
                                    Toast.LENGTH_LONG).show()
                            } finally {
                                if (declutterItems === ownerDeck) {
                                    trashPreflightPending = false
                                }
                            }
                        }
                    }
                },
                rounds = declutterRounds
            )
        // TIPS-1 (#1650): the Clean up route returns before the Pictures scaffold, so it hosts its own tip.
        GestureTipHost(
            tipSession,
            candidates = { if (declutterItems != null) listOf(GestureTips.Kind.CLEAN_UP) else emptyList() },
            blocked = { trashPreflightPending || pendingDeclutterTrash != null || completedDeclutterBatch != null },
            messages = remember { SelectionResultMessages() },
            modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing)
        )
      } // End Declutter route.
      }
      DeclutterPage()
        return
    }

    LaunchedEffect(settingsOpen) { if (!settingsOpen) createStorageDetour = false }
    val createRequestKind = createKind
    val createRequestUris = createUris?.split('\n')?.filter { it.isNotBlank() }
    if (createRequestKind != null && createRequestUris != null && !createStorageDetour) {
        @Composable fun CreateRoute() {
            // Same fail-closed rule as AI Edit: every picked photo must still be in this publication.
            val accessOk = galleryAccessCurrent() && readGalleryMediaGrant(context) == grants
            val createRecords = remember(media, createRequestUris, accessOk) {
                if (!accessOk) null else {
                    val wanted = createRequestUris.toHashSet()
                    val found = media.filter { it.uri in wanted && !it.isVideo }.associateBy { it.uri }
                    createRequestUris.mapNotNull { found[it] }.takeIf { it.size == createRequestUris.size }
                }
            }
            val createStateKey = createRequestKind + "\n" + createUris
            val closeCreate = { createPageState.removeState(createStateKey); createKind = null; createUris = null }
            if (createRecords != null) {
                val back: () -> Unit = {
                    closeCreate()
                    // Back returns to the Create sheet over the same, intact selection.
                    if (batchSelection != null) createSheetUris = createRequestUris
                }
                val saved: (Uri) -> Unit = { uri ->
                    vm.refresh()
                    // Existing pending-focus path: the viewer opens the new file once it is listed.
                    pendingAiSavedUri = uri.toString()
                    closeCreate()
                    batchSelection = null
                    pendingSelectionRestore = null
                    closeViewer()
                }
                val freeUpSpace: () -> Unit = {
                    createStorageDetour = true
                    settingsOpen = true
                    // NAV-1: two pages, two steps: Back closes Insights, then Settings.
                    vm.settleNav()
                    insightsOpen = true
                }
                createPageState.SaveableStateProvider(createStateKey) {
                    if (createRequestKind == "gif") GifPage(createRecords, back, saved, freeUpSpace)
                    else CollagePage(createRecords, back, saved, freeUpSpace)
                }
            } else {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(24.dp), verticalArrangement = Arrangement.Center) {
                    Text("These photos can no longer be opened. They may have been moved or deleted.")
                    TextButton(onClick = closeCreate) { Text("Back to gallery") }
                }
            }
        }
        CreateRoute()
        return
    }

    // Keep only an already displayed still across a rebuild. A restored session must qualify
    // afresh, and a completed lookup (including a miss) always replaces the previous answer.
    @Composable fun displayedEditorSource(uri: String, session: String?): EditorSource {
        if (session == null || !galleryAccessCurrent() || readGalleryMediaGrant(context) != grants) {
            return EditorSource.Unavailable
        }
        val displayed = remember(uri, session, grants) {
            mutableStateOf<MediaRecord?>(null, referentialEqualityPolicy())
        }
        val index = libraryMembership?.currentOrNull(media)
        val source = if (index == null) {
            displayed.value ?: return EditorSource.Pending
        } else {
            val match = index.firstWithUri(uri, stillOnly = true)
            SideEffect { displayed.value = match }
            match ?: return EditorSource.Unavailable
        }
        return EditorSource.Approved(source, session)
    }

    @Composable fun AiEditPage(selectedForAiEdit: String) {
        val draft = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        @Composable fun AiEditRoute() {
            val source = displayedEditorSource(selectedForAiEdit, aiEditSession)
            if (source == EditorSource.Pending) return
            if (source is EditorSource.Approved) {
                AiEditScreen(
                    sourceUri = Uri.parse(selectedForAiEdit),
                    sessionId = source.session,
                    onRefresh = { vm.refresh() },
                    // Only View focuses the new copy; Done returns without moving focus (AIE-21 E).
                    onView = { newUri -> pendingAiSavedUri = newUri.toString() },
                    onExit = {
                        aiEditSourceUri = null
                        aiEditSession = null
                        if (pendingAiSavedUri != null) closeViewer()
                    }
                )
            } else {
                // Process-death restore may precede a fresh scan/grant. Do not decode while
                // permission or membership is unresolved, and do not silently drop the draft.
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(24.dp), verticalArrangement = Arrangement.Center) {
                    Text("The selected photo is not currently accessible.")
                    TextButton(onClick = {
                        // PRIV-3: nulling the id alone would orphan the working folder.
                        aiEditSession?.let { id ->
                            try { AiEditWorkingStore(context, id).cleanUp() }
                            catch (e: Exception) { android.util.Log.w("ATLAS_PRIV3", "AI Edit cleanup failed for $id", e) }
                        }
                        aiEditSourceUri = null; aiEditSession = null
                    }) {
                        Text("Back to gallery")
                    }
                }
            }
        }
        draft.SaveableStateProvider(aiEditSession ?: "unavailable") { AiEditRoute() }
    }
    val selectedForAiEdit = aiEditSourceUri
    if (selectedForAiEdit != null) {
        AiEditPage(selectedForAiEdit)
        return
    }

    @Composable fun SwapPersonPage(selectedForSwap: String) {
        val draft = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        @Composable fun SwapPersonRoute() {
            val swapSource = displayedEditorSource(selectedForSwap, swapPersonSession)
            if (swapSource == EditorSource.Pending) return
            if (swapSource is EditorSource.Approved) {
                SwapPersonEntry(
                    source = swapSource.photo,
                    sessionId = swapSource.session,
                    ports = swapPersonPorts,
                    onClose = {
                        swapPersonSourceUri = null
                        swapPersonSession = null
                    },
                    onView = { saved ->
                        // Existing pending-focus path: the viewer opens the copy once it is listed.
                        pendingAiSavedUri = saved
                        swapPersonSourceUri = null
                        swapPersonSession = null
                        closeViewer()
                    }
                )
            } else {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(24.dp), verticalArrangement = Arrangement.Center) {
                    Text("The selected photo is not currently accessible.")
                    TextButton(onClick = { swapPersonSourceUri = null; swapPersonSession = null }) {
                        Text("Back to gallery")
                    }
                }
            }
        }
        draft.SaveableStateProvider(swapPersonSession ?: "unavailable") { SwapPersonRoute() }
    }
    val selectedForSwap = swapPersonSourceUri
    if (selectedForSwap != null) {
        SwapPersonPage(selectedForSwap)
        return
    }

    val rawViewerItems = viewerItems
    val renderedRoute = viewerRoute
    val renderedHiddenMode = hiddenViewer
    // Filter synchronously as well as at write publication: stale list/return
    // routes and unreadable membership must never mount a hidden bitmap.
    val viewerSnapshot = remember(rawViewerItems?.let(::CatalogSourceKey), viewerUri,
        hiddenKeys, hiddenViewer) {
        HiddenMedia.viewerSnapshot(rawViewerItems, viewerUri, hiddenKeys, hiddenViewer)
    }
    val authorizedViewer = canDisplayAuthorizedViewer(
        viewerItems, viewerUri, viewerAccessEpoch, grants.hasAny)
    val viewerAllowed = authorizedViewer && viewerSnapshot != null
    if (viewerUri != null && !viewerAllowed) {
        LaunchedEffect(renderedRoute, viewerUri, viewerAccessEpoch, grants, hiddenKeys) {
            if (viewerRoute === renderedRoute) {
                closeViewer()
                pendingViewerReturn = null
                pendingRatioReturn = null
                pendingRatioAnchor = null
            }
        }
    }
    val contextItems = viewerSnapshot?.first
    val currentUri = viewerSnapshot?.second?.takeIf { viewerAllowed }
    val returnRoute = when {
        personFilter != null -> 2
        tab == 3 -> 1
        else -> 0
    }
    // #2592: every photo the viewer comes to rest on has its own preparation, and under it this stays true.
    val returnAuthorized by rememberAnswer {
        val preparation = returnPreparation
        preparation != null && viewerAllowed && !preparation.lacksTile && tab != 1 &&
            faceStep == null && similarStep == null &&
            viewerReturnMatchesSamePublication(preparation.request, visible, returnRoute, grants,
                grants.hasAny && publishedGallery.showable(grants), viewerReturnScope, publishedGallery.epoch)
    }
    // VIEW-R4 (#2310): the grid of the library as it is now can stand under the open photo.
    val returnGridReady = tab == 0 && viewerReturnGrantLive(grants) &&
        !(busy || sortPending || scopedPending || albumSelectionPending)
    // A speculative preparation is never a close. Reuse it only for the same
    // settled URI, source reference, route and epoch; a new settled item gets
    // its own measured target and cancels the old seek.
    fun prepareViewerReturn(uri: String) {
        if (returnCommitted || viewerExitShared) return
        viewerReturn.settledUri = uri
        val existing = returnPreparation?.request
        if (existing != null && existing.uri == uri &&
            viewerReturnMatchesSamePublication(existing, visible, returnRoute, grants,
                grants.hasAny && publishedGallery.showable(grants), viewerReturnScope,
                publishedGallery.epoch) &&
            viewerAllowed && tab != 1 && faceStep == null && similarStep == null) return
        pendingViewerReturn = null
        pendingRatioReturn = null
        pendingRatioAnchor = null
        returnPreparation = null
        if (!viewerAllowed || contextItems == null || tab == 1 ||
            faceStep != null || similarStep != null) return
        val grantAtOpen = viewerGrantAtOpen ?: return
        val scopeAtOpen = viewerReturnScopeAtOpen ?: return
        if (grantAtOpen != grants || scopeAtOpen != viewerReturnScope ||
            !viewerReturnGrantLive(readGalleryMediaGrant(context))) return
        // A native person album pages its own list: never a Photos route.
        if (nativePersonAlbum != null && contextItems !== visible) {
            nativePersonReturn = NativePersonViewerReturn(uri, contextItems)
            return
        }
        val plain = PendingViewerReturn(contextItems, uri, returnRoute, grantAtOpen, scopeAtOpen)
        if (!grants.hasAny || !publishedGallery.showable(grants) ||
            (viewerAccessEpoch != publishedGallery.epoch || contextItems !== visible) &&
            !viewerReturn.follows(plain, visible, returnGridReady, returnRoute, grants, true, viewerReturnScope)) {
            // VIEW-R1: the catalogue was republished under the viewer, or this is not a
            // grid's own list. No measured tile animation; the plain URI return runs once
            // the viewer closes and falls back to the nearest surviving neighbour.
            if (tab == 0 && originalProportions) pendingRatioReturn = plain
            else pendingViewerReturn = plain
            return
        }
        val request = PendingViewerReturn(contextItems, uri, returnRoute, grantAtOpen, scopeAtOpen,
            publishedGallery.epoch).on(visible)
        if (tab == 0 && originalProportions) pendingRatioReturn = request
        else pendingViewerReturn = request
        returnPreparation = MeasuredViewerReturn(request)
    }
    // VIEW-R1: a committed measured return whose publication changed under the
    // viewer closes plainly, then restores by URI/neighbour on the same grant and scope.
    fun closeViewerWithPlainReturn(request: PendingViewerReturn) {
        closeViewer()
        if (!viewerReturnGrantLive(readGalleryMediaGrant(context)) ||
            request.grant != grants || request.scope != viewerReturnScope) return
        val plain = PendingViewerReturn(request.source, request.uri, request.route,
            request.grant, request.scope)
        if (request.route == 0 && originalProportions) pendingRatioReturn = plain
        else pendingViewerReturn = plain
    }
    fun canKeepReturnAnchor(): Boolean {
        val request = returnPreparation?.request ?: return false
        return request.uri == lastSettledViewerUri && viewerAllowed &&
            tab != 1 && faceStep == null && similarStep == null &&
            readGalleryMediaGrant(context) == grants &&
            vm.publishedInventory.value.epoch == request.accessEpoch &&
            viewerReturnMatchesSamePublication(request, visible, returnRoute, grants,
                grants.hasAny && publishedGallery.showable(grants), viewerReturnScope,
                publishedGallery.epoch)
    }
    /** Back that shows Pictures at once but has no return to it says why (#2301). */
    fun logNoReturn() {
        if (pendingViewerReturn == null && pendingRatioReturn == null)
            android.util.Log.i("ATLAS_RETURN", "outcome=no_return settled=${lastSettledViewerUri != null} " +
                "allowed=$viewerAllowed tab=$tab grant_same=${viewerGrantAtOpen == grants} " +
                "scope_same=${viewerReturnScopeAtOpen == viewerReturnScope} " +
                "epoch=$viewerAccessEpoch/${publishedGallery.epoch} busy=$busy sortPending=$sortPending " +
                "same_list=${contextItems === visible}")
    }
    // Animations are off: cut. A seek already running under the viewer goes on after it closes.
    // If the library has moved on since that seek was prepared (a heart, and Back in the same
    // moment), the photo is looked up in the new list instead (#2301).
    fun cutToGallery() {
        val request = returnPreparation?.request
        if (request == null) logNoReturn()
        if (request == null || canKeepReturnAnchor()) closeViewer(keepReturnAnchor = true)
        else closeViewerWithPlainReturn(request)
    }
    fun finishViewerReturn() {
        val request = returnPreparation?.request
        if (request != null && viewerReturnPlaceIsOpen(request, shownInventory.behind, measuredReturnOrigin != null))
            closeViewerWithPlainReturn(request)
        else closeViewer()
    }
    SideEffect { shownInventory.returning = returnCommitted }
    // The library was published again under the open photo: once its grid can stand there, the
    // return of the photo on screen is prepared on it. The viewer asks only when the photo changes.
    LaunchedEffect(CatalogSourceKey(visible), publishedGallery.epoch, returnGridReady) {
        val uri = viewerReturn.settledUri
        if (returnGridReady && viewerUri != null && uri != null && uri == viewerFocusedUri) prepareViewerReturn(uri)
    }
    // Await both the existing URI seek and the actual requested tile layout.
    // One overall deadline bounds missing tiles and slow projection/measurement.
    RunsAlone {
    val preparation = returnPreparation
    LaunchedEffect(preparation, returnAuthorized, returnCommitted, viewerExitShared) {
        // #2301: Back may have replaced the preparation since this was composed; its return stands.
        if (preparation == null || returnPreparation !== preparation) return@LaunchedEffect
        // VIEW-R4 (#2310): once Back is committed a newer library waits for the travel to end.
        if (!returnAuthorized || readGalleryMediaGrant(context) != grants || !returnCommitted &&
            vm.publishedInventory.value.epoch != preparation.request.accessEpoch) {
            pendingViewerReturn = null
            pendingRatioReturn = null
            pendingRatioAnchor = null
            if (returnCommitted) closeViewerWithPlainReturn(preparation.request)
            else returnPreparation = null
            return@LaunchedEffect
        }
        if (!returnCommitted) return@LaunchedEffect
        if (viewerExitShared) return@LaunchedEffect
        if (sharedPhotoAnimationDisabled(context)) {
            cutToGallery()
            return@LaunchedEffect
        }
        val target = awaitMeasuredViewerReturn(snapshotFlow {
            preparation.measured?.takeIf {
                pendingViewerReturn == null && pendingRatioReturn == null &&
                    pendingRatioAnchor == null
            }
        })
        if (returnPreparation === preparation && !viewerExitShared) {
            pendingViewerReturn = null
            pendingRatioReturn = null
            pendingRatioAnchor = null
            if (readGalleryMediaGrant(context) != grants) {
                closeViewerWithPlainReturn(preparation.request)
            } else {
                measuredReturnOrigin = target
                viewerExitShared = true
            }
        }
    }
    }
    // Do not expose a speculative grid until its seek and actual tile
    // measurement are complete. The viewer also checks its current settled URI.
    fun revealTargetUri(): String? = returnPreparation?.measured?.media?.uri?.takeIf {
        returnAuthorized && pendingViewerReturn == null && pendingRatioReturn == null &&
            pendingRatioAnchor == null
    }
    // DETAILS-TAPS rev 2 / DETAILS-PEOPLE: opening a place from Details, and keeping it
    // open. Each check reads the live grant and publication. KEEP-1 (#2181): a newer
    // library on the same grant keeps the layers; a changed or lost grant does not.
    fun detailsLayerAllowed(): Boolean {
        val active = vm.publishedInventory.value
        return viewerUri != null && readGalleryMediaGrant(context) == grants &&
            detailsAccessHolds(viewerGrantAtOpen, viewerAccessEpoch, grants,
                active.epoch, active.showable(grants))
    }
    // Activity recreation may follow a Back/tap before Compose's next SideEffect.
    // Mirror route changes immediately; the SideEffect above also handles focus changes.
    fun retainDetailsNow() {
        val parent = vm.rotation.viewer
        if (parent != null && detailsAccessHolds(parent.grants, parent.epoch, grants,
                publishedGallery.epoch, publishedGallery.showable(grants))) {
            vm.rotation.captureDetailsLayers(parent, detailsLayers, viewerDetailsOpen, nestedDetailsOpen)
        } else {
            vm.rotation.clearDetailsLayers()
        }
    }
    fun popDetailsLayerNow() {
        val next = detailsLayers.popDetailsLayer()
        nestedDetailsOpen = nestedDetailsOpen.filterKeys { it < next.size }
        detailsLayers = next
        endedDetailsLayers = endedDetailsLayers.filter { ended -> next.any { it === ended } }
        retainDetailsNow()
    }
    /** KEEP-1: [layer]'s place is gone. On top it steps back now, else when it is reached. */
    fun endDetailsLayer(layer: DetailsLayer) {
        if (detailsLayers.lastOrNull() === layer) popDetailsLayerNow()
        else if (detailsLayers.any { it === layer } && endedDetailsLayers.none { it === layer })
            endedDetailsLayers = endedDetailsLayers + layer
    }
    // The last complete sorted library, kept while the next publication is sorted, so an
    // open Details page refreshes in place. A changed grant or Hidden set never keeps it.
    val detailsSorted = rememberLastLoaded(Triple(grants, hiddenKeys,
        if (grants.selectionScoped) publishedGallery.epoch else null), matchingSort).orEmpty()
    /** False when the page may no longer be opened. */
    fun openDetailsLayer(layer: DetailsLayer): Boolean {
        if (!detailsLayerAllowed()) return false
        val next = detailsLayers.pushDetailsLayer(layer)
        nestedDetailsOpen = nestedDetailsOpen.filterKeys { it < next.size }
        detailsLayers = next
        retainDetailsNow()
        return true
    }
    fun openDetailsFolder(photo: MediaRecord) {
        if (photo.relativePath.isNotBlank() &&
            media.holdsUri(photo.uri) { it.volumeName == photo.volumeName &&
                it.relativePath == photo.relativePath }) {
            openDetailsLayer(DetailsLayer.Folder(
                AlbumRoute(photo.relativePath, AlbumMediaFilter.ALL, photo.volumeName)))
        }
    }
    fun openDetailsDay(photo: MediaRecord) {
        val day = detailsCaptureDay(photo) ?: return
        if (media.holdsUri(photo.uri)) openDetailsLayer(DetailsLayer.Day(day))
    }
    // #553 People row, wired to the layer stack: a tap opens the person above
    // the viewer it was tapped in, so Back returns to that photo.
    val detailsPhotoPeople = remember(discoveryHost) {
        viewerPhotoPeople(discoveryHost, { latestSearchGrant.value }) { person ->
            val tapped = android.os.SystemClock.elapsedRealtimeNanos()
            // A refused layer opens nothing, so it starts nothing.
            if (openDetailsLayer(DetailsLayer.Person(NativePersonAlbumRequest(person.person, person.name))))
                vm.pageEntries.personStartNs = tapped
        }
    }
    // ORG-2 (#1568): viewer More → Add to album and Details "In albums". The
    // same ledger actions as the selection pill: list rows only, files stay put.
    // Its message line is drawn above the viewer, like Hide's (HIDE-1).
    val viewerAlbumResults = remember { SelectionResultMessages() }
    viewerAlbumResultsHolder.value = viewerAlbumResults
    PhotoMemoryMessages(vm.memories) { messagesOnScreen() }
    val viewerMessages = remember { ViewerMessageArea() }
    val viewerAlbumActions = remember(vm) { AlbumActions(vm.collections, atlasScope, viewerAlbumResults) }
    val latestViewerLibrary = rememberUpdatedState(media)
    val viewerAlbums = remember(currentListAlbums) {
        ViewerAlbums(
            inAlbums = { record -> viewerAlbumLinks(currentListAlbums, record) },
            onAddToAlbum = { record -> viewerFolders.sheetUri = record.uri },
            onOpenAlbum = { link -> openDetailsLayer(DetailsLayer.ListAlbum(link.uid)) },
            folders = viewerFolders,
            ownWrites = vm.collections.and(vm.memories), memories = vm.memories)
    }
    // Leaving the viewer closes its Add sheet and its folder picker with no change.
    LaunchedEffect(viewerUri == null) { if (viewerUri == null) viewerFolders.reset() }
    LaunchedEffect(CatalogSourceKey(viewerLibrary)) { viewerFolders.follow(viewerLibrary) }
    // #1966: back from a place opened from Details, where an item can have moved out of this viewer's list.
    LaunchedEffect(detailsLayers.isEmpty()) { leaveMovedItems() }
    /** The one item the viewer's Add sheet is for, from the library now; null when it is gone. */
    fun viewerAlbumRecords(uri: String): () -> List<MediaRecord>? =
        { latestViewerLibrary.value.firstWithUri(uri)?.let(::listOf) }
    // SAME-SPOT (#1774): "You stood here before". Photo positions are read on
    // this phone (ACCESS_MEDIA_LOCATION, #1460) and a visit opens as a layer
    // above the viewer, so Back returns to the photo as it was.
    val sameSpotService = remember { nl.atlas.gallery.featureplaces.SameSpotService.create(context) }
    val latestSameSpotLibrary = rememberUpdatedState(media)
    LaunchedEffect(viewerUri != null, media) {
        if (viewerUri != null) sameSpotService.prepare(media)
    }
    val viewerSameSpot = remember(sameSpotService) {
        ViewerSameSpot(sameSpotService.revision,
            find = { photo -> sameSpotService.find(photo, latestSameSpotLibrary.value) },
            openVisit = { result, visit ->
                val here = latestSameSpotLibrary.value.firstWithUri(result.currentUri)
                openDetailsLayer(DetailsLayer.Photo(result.visits + listOfNotNull(here),
                    visit.uri, sameSpot = true))
            })
    }
    val detailsPersonResults = remember { SelectionResultMessages() }
    /** One layer of [detailsLayers]: an album-style page or a viewer. */
    @Composable
    fun DetailsLayerPage(layer: DetailsLayer, phoneDark: Boolean, barsDark: Boolean) {
        fun openPhoto(items: List<MediaRecord>, item: MediaRecord) {
            if (items.holdsUri(item.uri) { it.volumeName == item.volumeName })
                openDetailsLayer(DetailsLayer.Photo(items, item.uri))
        }
        when (layer) {
            is DetailsLayer.Photo -> Box(Modifier.fillMaxSize()
                .testTag("atlas-details-layer-photo")) {
                // KEEP-1: photos that left the library leave this viewer too.
                val live = rememberLiveDetailsPhotos(layer, media,
                    checkFirst = restoredDetails?.layers.orEmpty().any { it === layer },
                    onGone = { endDetailsLayer(layer) })
                val livePhotos = live.shown
                // #1966: a photo moved out of the folder page below leaves this viewer too.
                val page = detailsLayers.getOrNull(detailsLayers.indexOfFirst { it === layer } - 1)
                if (page is DetailsLayer.Folder) LaunchedEffect(viewerFolders.moved, livePhotos) {
                    if (!live.gone && live.leave(viewerFolders.remaining(live.items, live.focusedUri,
                            ViewerPage(page.route)))) endDetailsLayer(layer)
                }
                if (livePhotos == null && !live.gone)
                    Box(Modifier.fillMaxSize().background(Color.Black))
                // A photo opened from a layer gets the same Details places, so
                // the stack can go on (a person, then one of their photos, ...).
                if (livePhotos != null) GalleryViewer(
                    livePhotos.items, livePhotos.startUri,
                    onFocusedUriChanged = { live.focusedUri = it },
                    videoAutoplay = viewerVideoAutoplay,
                    photoPeople = detailsPhotoPeople,
                    albums = viewerAlbums,
                    onOpenDetailsFolder = ::openDetailsFolder,
                    onOpenDetailsDay = ::openDetailsDay,
            onFileRenamed = { _, _ -> vm.refresh() },
                    // A same-spot viewer never chains to a further same-spot set.
                    sameSpot = if (layer.sameSpot) null else viewerSameSpot,
                    topLabel = if (!layer.sameSpot) null else { photo ->
                        "Same spot" to sameSpotMonthLabel(photo.takenAtMillis)
                    },
                    sheetFirst = true, messageArea = viewerMessages,
                    restoredDetailsOpen = nestedDetailsOpen[detailsLayers.indexOfFirst { it === layer }] == true,
                    onDetailsOpenChanged = { open ->
                        val position = detailsLayers.indexOfFirst { it === layer }
                        if (position >= 0) {
                            nestedDetailsOpen = if (open) nestedDetailsOpen + (position to true)
                                else nestedDetailsOpen - position
                            retainDetailsNow()
                        }
                    },
                    onBack = {
                        // #1966: a viewer that just changed its list is asked before the picker above it.
                        if (!viewerFolders.closePicker()) popDetailsLayerNow()
                    })
            }
            is DetailsLayer.Person -> AtlasPhoneThemeLayer(phoneDark, darkBars = barsDark) {
                Box(Modifier.fillMaxSize().background(DeepBg)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .testTag("atlas-details-layer-person")) {
                    val gridState = rememberLazyGridState()
                    ObserveGridScrollFrames(gridState, UsageAction.A10)
                    ObservePageEntries(vm.pageEntries, layer.request.opening, searching = false, covered = false)
                    NativePersonAlbumRoute(
                        host = discoveryHost,
                        galleryGrant = searchGrant,
                        request = layer.request,
                        people = discoveryPeople,
                        sorted = detailsSorted,
                        gridState = gridState,
                        catalogueEpoch = publishedGallery.epoch,
                        // KEEP-1: the layer host above owns the grant check.
                        keepWhileRefreshing = true,
                        gridEpoch = viewerAccessEpoch,
                        onBack = { popDetailsLayerNow() },
                        onGone = { endDetailsLayer(layer) },
                        onOpen = { items, record -> openPhoto(items, record) },
                        onRetarget = { detailsLayers = detailsLayers.retargetTopPerson(it) },
                        // #1649: drawn above the layer stack, so Hide's line and
                        // Undo stay up after the person layer closes.
                        messages = detailsPersonResults,
                        search = vm.rotation.rememberPersonSearch(layer.request.opening, grants)
                    )
                }
            }
            is DetailsLayer.Day -> {
                // #1653 Done 5 (Strategy amendment issuecomment-7571586613): the
                // Editorial day page. Month headline, EDITORIAL §2 day lede, then
                // the day in the same real-shape justified rows as Pictures.
                val day = layer.epochDay
                val dayItems by key(hiddenKeys) {
                    produceState<List<MediaRecord>?>(null, CatalogSourceKey(detailsSorted), day) {
                        val shown = value
                        value = withContext(Dispatchers.Default) {
                            val job = currentCoroutineContext()
                            mediaOnDay(detailsSorted, day) { job.ensureActive() }.sameOr(shown)
                        }
                    }
                }
                val parts = remember(day) { detailsDayParts(day) }
                val rows = rememberLazyListState()
                val daySort = pageSorts.of(DAY_PAGE)
                val ordered = rememberSteadyPageItems(hiddenKeys to day,
                    daySort.orderPage(dayItems) { rows.requestScrollToItem(0) })
                val items = ordered.orEmpty()
                ObserveGridScrollFrames(rows, usage = null)
                AtlasPhoneThemeLayer(phoneDark, darkBars = barsDark) {
                    Column(Modifier.fillMaxSize().background(DeepBg)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .testTag("atlas-details-layer-day")) {
                        AtlasGalleryHeader(
                            title = parts.month, subtitle = parts.year,
                            onBack = { popDetailsLayerNow() },
                            backDescription = "Back")
                        AtlasDayLede(parts.number, parts.weekday,
                            if (ordered == null) "Loading…" else detailsDayCountLine(items),
                            Modifier.testTag("atlas-details-day-lede"))
                        PhotosOrderLine(daySort)
                        if (ordered != null) {
                            AtlasRatioGallery(
                                items = items,
                                aspectRatioOf = { it.displayAspectRatioOrNull() },
                                onOpen = { item -> openPhoto(items, item) },
                                state = rows, catalogueEpoch = viewerAccessEpoch,
                                modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            is DetailsLayer.ListAlbum -> {
                // ORG-2 (#1568): the album opened from "In albums". A deleted
                // album leaves the stack; a snapshot being recomputed shows busy.
                if (listAlbums.none { it.uid == layer.uid }) {
                    LaunchedEffect(layer) { endDetailsLayer(layer) }
                } else {
                    val entry = rememberLastLoaded(hiddenKeys,
                        currentListAlbums.firstOrNull { it.uid == layer.uid })
                    val gridState = rememberLazyGridState()
                    // As on the album's own page: its photos in the page's order, not as they were added.
                    val route = AlbumRoute(collectionRoutePath(layer.uid), AlbumMediaFilter.ALL, COLLECTION_ROUTE_VOLUME)
                    val listSort = pageSorts.of(albumPage(route.volumeName, route.relativePath))
                    val members = rememberAsyncRoutedAlbumSelection(detailsSorted, route, entry?.memberKeys)
                    val loaded = rememberSteadyPageItems(hiddenKeys, listSort.orderPage(members?.selected) {
                        gridState.requestScrollToItem(0) })
                    val items = loaded.orEmpty()
                    ObserveGridScrollFrames(gridState, usage = null)
                    AtlasPhoneThemeLayer(phoneDark, darkBars = barsDark) {
                        Column(Modifier.fillMaxSize().background(DeepBg)
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .testTag("atlas-details-list-album")) {
                            AtlasGalleryHeader(
                                title = entry?.title ?: listAlbums.first { it.uid == layer.uid }.title,
                                subtitle = if (entry == null) "Loading…"
                                    else albumCountWords(entry.photoCount, entry.videoCount),
                                orderLine = { PhotosOrderLine(listSort) },
                                headline = AtlasHeadline.Page,
                                onBack = { popDetailsLayerNow() },
                                backDescription = "Back")
                            AtlasFeatureGrid(
                                items = items, state = gridState, busy = loaded == null,
                                onOpen = { item -> openPhoto(items, item) },
                                viewKey = "photos", catalogueEpoch = viewerAccessEpoch)
                        }
                    }
                }
            }
            is DetailsLayer.Folder -> {
                val folder = layer.route
                val folderSelection = rememberAsyncRoutedAlbumSelection(detailsSorted, folder)
                val gridState = rememberLazyGridState()
                val folderSort = pageSorts.of(albumPage(folder.volumeName, folder.relativePath))
                val loaded = rememberSteadyPageItems(hiddenKeys, folderSort.orderPage(folderSelection?.selected) {
                    gridState.requestScrollToItem(0) })
                val items = loaded.orEmpty()
                ObserveGridScrollFrames(gridState, usage = null)
                // An album page follows the phone's theme, not the viewer's dark.
                AtlasPhoneThemeLayer(phoneDark, darkBars = barsDark) {
                    Column(Modifier.fillMaxSize().background(DeepBg)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .testTag("atlas-details-folder-album")) {
                        AtlasGalleryHeader(
                            title = folder.relativePath.trimEnd('/').substringAfterLast('/'),
                            subtitle = if (loaded == null) "Loading…" else
                                NumberFormat.getIntegerInstance().format(items.size) +
                                    (if (items.size == 1) " item" else " items"),
                            orderLine = { PhotosOrderLine(folderSort) },
                            headline = AtlasHeadline.Page,
                            onBack = { popDetailsLayerNow() },
                            backDescription = "Back")
                        AtlasFeatureGrid(
                            items = items, state = gridState, busy = loaded == null,
                            onOpen = { item -> openPhoto(items, item) },
                            viewKey = "photos", catalogueEpoch = viewerAccessEpoch)
                    }
                }
            }
        }
    }
    fun scaffoldTipBlocked(): Boolean =
        confirmNamesExport || pendingNamesImport != null ||
            addToAlbumOpen || newAlbumOpen || renameAlbumOpen || batchOperating ||
            albumPicker != null || vm.rotation.viewerFolders.picking != null ||
            hideAlbumsOpen || storiesOpen || photoDnaOpen ||
            insightsOpen || collectionsLandingOpen || visualIndexOpen ||
            provenanceDetailsOpen || peopleNumbersOpen || peopleReviewOpen ||
            hiddenPeopleOpen || needsSplittingOpen || hiddenNeedsSplittingOpen || bottomSearch.open ||
            trashPreflightPending || aiEditSourceUri != null || swapPersonSourceUri != null
    // The hosts read these from a long-lived flow, so plain values computed in this
    // composition would be frozen at the first one (an empty library): read them as state.
    val tipAccess by rememberUpdatedState(access)
    val tipHasPictures by rememberUpdatedState(visible.isNotEmpty())
    val tipCurrentUri by rememberUpdatedState(currentUri)
    fun viewerTipCandidates(): List<GestureTips.Kind> = when {
        settingsOpen || statusOpen || !tipAccess || busy || error != null -> emptyList()
        viewerUri != null && viewerItems != null ->
            viewerTipKinds((viewerFocusedUri ?: viewerUri)?.let { viewerItems?.firstWithUri(it) }?.isVideo)
        else -> emptyList()
    }
    /** The one folder picker: for the grid's selection, and above the viewer for the open item (#1966). */
    @Composable fun FolderPicker(mode: AlbumTransferMode, onClose: () -> Unit, onTarget: (AlbumTransferTarget) -> Unit) {
        AlbumPickerScreen(
            title = if (mode == AlbumTransferMode.COPY) "Copy to folder" else "Move to folder",
            // #1855: empty folders made in Atlas are destinations too, first.
            albums = pickerAlbumCards?.albums?.let { withEmptyFolders(it, emptyFolders.entries) },
            onPick = { picked -> onTarget(AlbumTransferTarget(picked.volumeName, picked.relativePath, picked.title)) },
            onCreate = { name -> onTarget(AlbumTransferTarget(
                MediaStore.VOLUME_EXTERNAL_PRIMARY, newAlbumRelativePath(name), name)) },
            nameProblem = { typed ->
                val existing = pickerAlbumCards?.albums.orEmpty()
                    .map { AlbumBucketKey(it.volumeName, it.relativePath) } + emptyFolders.entries.map { it.key }
                albumNameProblem(typed, existing, MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    ?.let(::albumNameProblemText)
            },
            onClose = onClose,
            coverRenderer = { record, modifier ->
                MediaPreview(record, modifier, ContentScale.Crop, 512)
            }
        )
    }
    val renderViewer: @Composable () -> Unit = {
    if (contextItems != null && currentUri != null) {
      // DETAILS-TAPS: the phone's theme, for the folder page opened from Details.
      val phoneDark = LocalAtlasDark.current
      // HIDE-1 (#585): the viewer covers the Scaffold, so its Hide/Unhide
      // result and Undo are drawn here, above the filmstrip.
      Box(Modifier.fillMaxSize()) {
      // #662: the viewer stays dark whatever the phone's setting, as on Samsung.
      // Its ground is drawn by SharedPhotoMotionLayer (opaque until a measured
      // return target exists) and GalleryViewer (recedes with the exit pose),
      // never by the route page, which would hide the grid underneath (#593).
      AtlasDarkRoute(pageColor = Color.Transparent) {
        SharedPhotoMotionLayer(
            origin = sharedPhotoOrigin?.takeIf {
                viewerAllowed && viewerAccessEpoch == publishedGallery.epoch &&
                    it.epoch == publishedGallery.epoch &&
                    it.media.uri == currentUri
            },
            exiting = viewerExitShared,
            allowUnderlay = { revealTargetUri() != null },
            exitWithoutUnderlay = returnCommitted && returnPreparation == null,
            returnOrigin = measuredReturnOrigin?.takeIf {
                returnAuthorized && returnPreparation?.measured?.bounds == it.bounds &&
                    (committedGestureFrame == null ||
                        (committedGestureFrame?.first == it.media.uri && committedGestureFrame?.second != null))
            },
            gestureFrame = committedGestureFrame?.second,
            onExitFinished = { if (viewerRoute === renderedRoute && viewerUri != null) finishViewerReturn() }
        ) {
        Box(Modifier.fillMaxSize()) {
        GalleryViewer(
            contextItems, currentUri,
            timingProbe = PerformanceSession.viewerProbe(),
            onViewerTimingUpdated = PerformanceSession::updateViewer,
            onOpenDetailsFolder = ::openDetailsFolder,
            onOpenDetailsDay = ::openDetailsDay,
            onFileRenamed = { _, _ -> vm.refresh() },
            sameSpot = viewerSameSpot,
            albums = viewerAlbums,
            onGesturePerformed = ::completeGesture,
            tipOverlay = { slotModifier ->
                GestureTipHost(
                    tipSession,
                    candidates = { viewerTipCandidates() }, blocked = { scaffoldTipBlocked() },
                    messages = remember { SelectionResultMessages() }, modifier = slotModifier
                )
            },
            // Android moved it to Trash; only RESULT_OK lands here.
            // Drop the photo from this viewer and show its neighbour, like Samsung does.
            onTrashed = { gone ->
                if (viewerRoute === renderedRoute && viewerUri != null) {
                    val current = viewerItems.orEmpty()
                    val index = current.indexOfUri(gone.uri)
                    val address = MediaAddress(gone.uri)
                    val rest = current.filterNot { it.hasUri(address) }
                    if (rest.isEmpty()) {
                        closeViewer()
                    } else {
                        viewerItems = rest
                        viewerUri = rest[index.coerceIn(0, rest.lastIndex)].uri
                        viewerFocusedUri = viewerUri
                        reconcileHiddenViewer()
                    }
                }
                vm.refresh()
                mediaManagement.answeredYes()
                showTrashedWithUndo(listOf(gone.uri), inViewer = viewerUri != null,
                    text = "Moved to Trash")
            },
            onAiEdit = { photo -> openAiEdit(photo) },
            onHideToggle = { photo ->
                // Accept only a command from the still-current viewer route.
                // Its durable write may finish after Back/navigation, but no
                // per-command completion owns or can restore viewer state.
                val membership = hiddenKeys
                if (viewerRoute === renderedRoute && viewerUri != null &&
                    !viewerExitShared && hiddenViewer == renderedHiddenMode &&
                    membership != null &&
                    (HiddenMedia.keyOf(photo) in membership) == renderedHiddenMode &&
                    galleryAccessCurrent() && readGalleryMediaGrant(context) == grants) {
                    viewerFocusedUri = photo.uri
                    changeHidden(listOf(photo), hide = !renderedHiddenMode)
                }
            },
            onFocusedUriChanged = { uri ->
                // #2592: a swipe does not run the app, so the SideEffect above would not see it.
                if (viewerRoute === renderedRoute && viewerUri != null) {
                    viewerFocusedUri = uri
                    keepViewerOverRotation()
                }
            },
            hiddenMode = renderedHiddenMode,
            onPrint = { photo ->
                val result = ViewerPrintHandoff.print(context, photo)
                if (result != ViewerPrintHandoff.Result.STARTED)
                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
            },
            swapPerson = viewerSwapPerson,
            rotationPlayback = vm.rotation.playback,
            sheetFirst = viewerSheetFirst, messageArea = viewerMessages,
            restoredDetailsOpen = viewerDetailsOpen,
            onDetailsOpenChanged = {
                viewerDetailsOpen = it
                retainDetailsNow()
            },
            // VIDEO-AUTO (#1652): Settings → "Play videos automatically".
            videoAutoplay = viewerVideoAutoplay,
            // EDIT-4 (#634): Atlas Editor saved a copy or changed this photo.
            onLibraryChanged = { vm.refresh() },
            // The viewer's More > "Open in Samsung editor" (the pencil opens Atlas Editor).
            onEdit = { photo ->
                val launchResult = PhotoEditorHandoff.launch(context, photo)
                when (launchResult) {
                    PhotoEditorHandoff.Result.SAMSUNG_EDITOR -> Unit
                    PhotoEditorHandoff.Result.SAMSUNG_GALLERY ->
                        Toast.makeText(context, "Tap the pencil in Samsung Gallery to edit",
                            Toast.LENGTH_LONG).show()
                    PhotoEditorHandoff.Result.SYSTEM_EDITOR ->
                        Toast.makeText(context, "Opened an available photo editor",
                            Toast.LENGTH_SHORT).show()
                    PhotoEditorHandoff.Result.UNAVAILABLE ->
                        Toast.makeText(context, "No supported editor could open this photo",
                            Toast.LENGTH_LONG).show()
                }
                launchResult != PhotoEditorHandoff.Result.UNAVAILABLE
            },
            onPrepareSettledUri = { uri -> prepareViewerReturn(uri) },
            returnRevealUri = { revealTargetUri() },
            onCommitGestureFrame = { uri, frame ->
                if (!returnCommitted && !viewerExitShared) committedGestureFrame = uri to frame
            },
            onExitDrag = { shownInventory.dragged = it },
            onExitSettledUri = { lastViewedUri ->
                if (!returnCommitted && !viewerExitShared) {
                    // Back during an unsettled scrub still uses the last settled item.
                    lastSettledViewerUri = lastViewedUri
                    prepareViewerReturn(lastViewedUri)
                }
            },
            // "Find this person" only from gallery browsing, not from results.
            faceSearch = if (faceStep != null) null else ViewerFaceSearch(
                hasFaces = { photo ->
                    withContext(Dispatchers.IO) {
                        facePort.liveEpoch()?.let { facePort.indexedFaceCount(it, photo) > 0 } == true
                    }
                },
                onFindPerson = { photo ->
                    faceSession.clear()
                    faceOrigin = contextItems to photo.uri
                    closeViewer()
                    faceStep = FaceSearchStep.PickFace(photo, fromChooser = false)
                }
            ),
            faceHighlights = rememberFaceHighlights(faceResults, contextItems, visible),
            // "Find similar" from gallery browsing (any photo or video frame),
            // not from inside another search's results.
            findSimilar = if (faceStep != null || similarStep != null) null else
                ViewerFindSimilar { record, frameMs ->
                    similarSession.clear()
                    similarOrigin = contextItems to record.uri
                    closeViewer()
                    similarStep = FindSimilarStep.Results
                    vm.viewModelScope.launch { similarSession.search(FindSimilarReference(record, frameMs)) }
                },
            videoStartPositions = (viewerStartPositions
                ?: sceneResults?.takeIf { tab == 3 }?.startPositions).orEmpty(),
            // #553: People in swipe-up Details; a tap opens that person.
            // Back-nav fix (owner report 12-10): the person opens ABOVE this
            // viewer (detailsLayers), so Back returns to this photo, not Collections.
            photoPeople = detailsPhotoPeople,
            onBack = {
                if (!returnCommitted && !viewerExitShared) {
                    if (sharedPhotoAnimationDisabled(context)) {
                        // Cut synchronously; the existing URI seek effects may finish
                        // after the viewer is gone, with their own route/epoch checks.
                        cutToGallery()
                    } else if (returnPreparation?.request?.uri == lastSettledViewerUri &&
                        returnPreparation != null) {
                        returnCommitted = true
                    } else if (lastSettledViewerUri?.let { uri ->
                            // #1605: Back before the sharp-gated preparation landed.
                            // Prepare now; the committed effect waits up to its
                            // measured deadline and fades only if no tile arrives
                            // or the route is not authorized.
                            prepareViewerReturn(uri)
                            returnPreparation?.request?.uri == uri
                        } == true) {
                        returnCommitted = true
                    } else {
                        // Non-grid sources have no mounted destination or safe
                        // tile. Fade the viewer to its black ground, then restore
                        // the original route; never animate toward the entry tile.
                        // Revoked access must cut immediately, not retain pixels.
                        if (readGalleryMediaGrant(context) != grants ||
                            vm.publishedInventory.value.epoch != viewerAccessEpoch) {
                            closeViewer()
                        } else {
                            pendingViewerReturn = null
                            pendingRatioReturn = null
                            pendingRatioAnchor = null
                            returnPreparation = null
                            measuredReturnOrigin = null
                            returnCommitted = true
                            viewerExitShared = true
                        }
                    }
                }
            }
        )
        // DETAILS-TAPS rev 2 / DETAILS-PEOPLE: every place opened from Details is
        // a layer above this viewer, which stays mounted with its Details state.
        val layers = detailsLayers
        if (layers.isNotEmpty()) {
            if (!detailsLayerAllowed()) {
                LaunchedEffect(layers, grants) {
                    detailsLayers = emptyList()
                    nestedDetailsOpen = emptyMap()
                    vm.rotation.clearDetailsLayers()
                }
            } else {
                // Registered after the viewer below and BEFORE the layers, so
                // a layer's own Back (a viewer's Details, a person page's
                // selection) still wins while it is active.
                BackHandler {
                    popDetailsLayerNow()
                }
                val top = layers.last()
                if (endedDetailsLayers.any { it === top })
                    LaunchedEffect(top) { endDetailsLayer(top) }
                val barsDark = layers.detailsBarsDark(phoneDark)
                layers.forEachIndexed { index, layer ->
                    key(index, layer.stableKey) {
                        DetailsLayerPage(layer, phoneDark, barsDark)
                    }
                }
            }
        }
        }
        }
      }
      HiddenUndoSnackbarHost(hiddenResults,
          Modifier.align(Alignment.BottomCenter).padding(viewerMessages))
      // ORG-2 (#1568): "Added 1 to Honeymoon" with Undo, clear of the viewer's actions.
      SelectionResultSnackbarHost(viewerAlbumResults,
          Modifier.align(Alignment.BottomCenter).padding(viewerMessages),
          onRetryLocation = { retryLocationChoice = true })
      MediaManagementOfferHost(viewerAlbumResults, hiddenResults) { scaffoldTipBlocked() }
      // #1966: a long copy, and a result Android could not confirm, as above the selection bar.
      if (batchOps.fromViewer)
          BatchOperationPanelHost(batchOps, Modifier.align(Alignment.BottomCenter).padding(viewerMessages))
      viewerFolders.sheetUri?.let { uri ->
          AddToAlbumSheet(
              albums = currentListAlbums,
              existing = currentListAlbums.map { it.collection },
              onAdd = { entry ->
                  viewerFolders.sheetUri = null
                  viewerAlbumActions.add(entry, viewerAlbumRecords(uri))
              },
              onCreate = { name ->
                  viewerFolders.sheetUri = null
                  viewerAlbumActions.create(name, viewerAlbumRecords(uri))
              },
              // #1966: hidden too while another copy or move runs, which would ignore the tap.
              onMoveToFolder = if (folderRowsShown() && !batchOperating) ({
                  viewerFolders.pick(AlbumTransferMode.MOVE, uri)
              }) else null,
              onCopyToFolder = if (folderRowsShown() && !batchOperating) ({
                  viewerFolders.pick(AlbumTransferMode.COPY, uri)
              }) else null,
              copyNote = if (hiddenViewer && detailsLayers.isEmpty()) "Makes a second file that is not hidden"
                  else "Makes a second file",
              onDismiss = { viewerFolders.sheetUri = null }
          )
      }
      LateTapShield(viewerFolders)
      viewerFolders.picking?.let { picking ->
          AtlasPhoneThemeLayer(phoneDark) {
              FolderPicker(picking.mode, onClose = { viewerFolders.closePicker() }) { target ->
                  viewerFolders.closePicker()
                  transferBatch(picking.mode, target, viewed = picking.uri)
              }
          }
      }
      // #1649: person-page lines from a Details layer, above every layer.
      SelectionResultSnackbarHost(detailsPersonResults,
          Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
      }
    }
    }

    // #556: Photos' selection actions, for every place that selects (SELECT-2 #1187). A local
    // composable, so a page outside the scaffold can show the very same pill.
    @Composable fun SelectionActionsPill(photosSelection: GalleryBatchSelection) {
        // SELECT-P1 (#1747): on a person page the same pill adds one action,
        // "Remove from this person", offered only when the chosen photos can
        // leave the person (not none, not every one).
        val personRemover = personPageRemover?.takeIf { selectionHere.personOpening != null }
        val personRemovable = remember(personRemover, photosSelection.uris) {
            val chosen = photosSelection.uris
            personRemover != null && chosen.isNotEmpty() && personRemover.canRemove(chosen)
        }
        val live = photosSelection.isCurrentFor(visible, publishedGallery.epoch,
            galleryAccessCurrent())
        // #2317: More's list goes by the selection's own photos, not by the newest library: a row that
        // left for a moment would put another one under the finger.
        val singleSelectedPhoto = photosSelection.uris.singleOrNull()
            ?.let { uri ->
                memberships[CatalogSourceKey(photosSelection.source)]?.value
                    ?.currentOrNull(photosSelection.source)?.firstWithUri(uri, stillOnly = true)
            }
        // Hidden (never greyed out) until the type check says it is a supported still.
        val swapPersonSelectable by produceState(false, singleSelectedPhoto?.uri) {
            value = false
            val photo = singleSelectedPhoto ?: return@produceState
            value = withContext(Dispatchers.IO) { SwapPersonMediaCheck.eligible(context, photo) }
        }
        // CREATE-1 (#1596): 2 to 50 still photos, in pick order; otherwise no Create item at all.
        val createCandidates = remember(photosSelection) {
            if (!CreateEligibility.offersCreate(photosSelection.count, false)) null else {
                val byUri = HashMap<String, MediaRecord>(photosSelection.count * 2)
                for (record in photosSelection.source) if (photosSelection.contains(record)) byUri[record.uri] = record
                val picked = photosSelection.uris.mapNotNull { byUri[it] }
                picked.takeIf { it.size == photosSelection.count && it.none { r -> r.isVideo } }
            }
        }
        createSheetUris?.let { uris ->
            val sheetPhotos = remember(uris, visible) {
                val wanted = uris.toHashSet()
                val byUri = visible.filter { it.uri in wanted }.associateBy { it.uri }
                uris.mapNotNull { byUri[it] }
            }
            if (live && sheetPhotos.size == uris.size) {
                CreateSheet(sheetPhotos,
                    onPick = { kind ->
                        createSheetUris = null
                        createUris = uris.joinToString("\n")
                        createKind = if (kind == CreateKind.GIF) "gif" else "collage"
                    },
                    onDismiss = { createSheetUris = null })
            } else if (live || !galleryAccessCurrent()) { // else the page is still bringing the selection over
                LaunchedEffect(uris) { createSheetUris = null }
            }
        }
        SamsungSelectionBottomBar(
            count = photosSelection.count,
            // #2317: also while the page brings the selection to a new library: a tap then waits for that.
            enabled = !batchOperating,
            allFavourite = selectionAllFavourite,
            shareLimit = remember(photosSelection) {
                batchShareLimitText(batchShareLimit(photosSelection.uris))
            },
            onShare = { shareBatch() },
            // Android 10 has no consent-mediated trash or favourite request.
            onTrash = if (Build.VERSION.SDK_INT >= 30) ({ trashBatch() }) else null,
            onFavourite = if (Build.VERSION.SDK_INT >= 30) ({ favouriteBatch() }) else null,
            // AIE-3 is only offered for ONE selected image, inside More. The
            // Samsung copy/move actions remain unchanged, including on Android 10.
            moreActions = (
                // CREATE-1 (#1596): first in More's list, so it sits right after Favourite.
                createCandidates?.let { picked ->
                    listOf(SelectionMoreAction("Create", "atlas-selection-create") {
                        onSelectionTap("CREATE") { now ->
                            val left = picked.map { it.uri }.filter { it in now.uris }
                            if (CreateEligibility.offersCreate(left.size, false)) createSheetUris = left
                            else selectionResults.show("Selection changed · select again")
                        }
                    })
                } ?: emptyList()
            ) + (if (personRemover != null && personRemovable) listOf(
                // SELECT-P1 (#1747): the person page's own action.
                SelectionMoreAction("Remove from this person",
                    SELECTION_REMOVE_FROM_PERSON_TAG) {
                    val selection = batchSelection
                    if (selection != null && !batchOperating) {
                        personRemover.remove(selection.uris) {
                            if (batchSelection === selection) {
                                batchSelection = null
                                pendingSelectionRestore = null
                            }
                        }
                    }
                }) else emptyList()) + (
                singleSelectedPhoto?.let { photo ->
                    listOf(SelectionMoreAction("AI Edit", "atlas-selection-ai-edit") {
                        onSelectionTap("AI EDIT") {
                            openAiEdit(photo)
                            batchSelection = null
                            pendingSelectionRestore = null
                        }
                    }) + (if (swapPersonSelectable) listOf(
                        // IDS-11 (#478): directly after AI Edit, one supported still photo only.
                        SelectionMoreAction("Swap person", "atlas-selection-swap-person") {
                            onSelectionTap("SWAP PERSON") {
                                openSwapPerson(photo)
                                batchSelection = null
                                pendingSelectionRestore = null
                            }
                        }) else emptyList())
                } ?: emptyList()
            ) + listOf(
                // ORG-2 (#1568): the pill's direct list action, never in More.
                if (selectionHere.results == null && openListAlbum != null) SelectionMoreAction("Remove from album",
                    SELECTION_REMOVE_FROM_ALBUM_TAG) {
                    val selection = batchSelection
                    if (selection != null) albumActions.remove(openListAlbum, selection.uris) {
                        batchSelection = null
                        pendingSelectionRestore = null
                    }
                } else SelectionMoreAction("Add to album", SELECTION_ADD_TO_ALBUM_TAG) {
                    addToAlbumOpen = true
                }
            ) + (if (Build.VERSION.SDK_INT >= 30) listOf(
                SelectionMoreAction("Copy to folder", "atlas-selection-copy-to-album") {
                    albumPicker = AlbumTransferMode.COPY
                },
                SelectionMoreAction("Move to folder", "atlas-selection-move-to-album") {
                    albumPicker = AlbumTransferMode.MOVE
                }
            ) else emptyList()) + listOf(
                // HIDE-1 (#585): hide from every ordinary surface; files stay put.
                SelectionMoreAction("Hide", "atlas-selection-hide") { hideBatch() }
            )
        )
    }
    // SELECT-2 (#1187): the app's selection for the result list in [place], over what it shows now.
    fun resultsSelection(place: String, onShown: (List<MediaRecord>?) -> Unit = {}) = ResultsSelection(
        visible, publishedGallery.epoch,
        current = { batchSelection?.takeIf { selectionHome.results == place } },
        allowed = { !batchOperating && galleryAccessCurrent() },
        onChange = { next ->
            if (next == null) pendingSelectionRestore = null
            else selectionHome = SelectionHome(albumRoute, results = place)
            batchSelection = next
        }, onShown)
    @Composable fun ResultsPage(selection: ResultsSelection, page: @Composable () -> Unit) {
        ResultsSelectionLayer(selection.selecting, selectionResults, { retryLocationChoice = true },
            lines = {
                BatchOperationPanelHost(batchOps)
                HiddenUndoSnackbarHost(hiddenResults)
            },
            pill = { batchSelection?.let { SelectionActionsPill(it) } }, content = page)
    }
    // Special routes do not have a measurable grid destination. Preserve their
    // existing return path; never mount them as a shared-element underlay.
    if (currentUri == null) {
    // #1944: after a rotation the lists are new objects, so this goes by photo, not
    // by list identity, on the current grant and publication only.
    searchReturn?.takeIf { similarStep == null && faceStep == null }?.let {
        SearchOriginReturn(it, visible, ::currentCoverSourceOrNull, hiddenKeys,
            onHandled = { searchReturn = null }, onOpen = { items, uri -> openViewer(items, uri) })
    }
    // ORG-2 (#1568): the album sheets. Each writes list rows only; the files stay put.
    fun selectedRecordsOrNull(): (() -> List<MediaRecord>?) {
        val selection = batchSelection
        return { selection?.let { resolveBatchSelection(it, it.source) } }
    }
    fun endSelection() {
        batchSelection = null
        pendingSelectionRestore = null
    }
    if (addToAlbumOpen) {
        @Composable fun AddToAlbumRoute() {
            AddToAlbumSheet(
                albums = currentListAlbums,
                existing = currentListAlbums.map { it.collection },
                onAdd = { entry ->
                    addToAlbumOpen = false
                    albumActions.add(entry, selectedRecordsOrNull()) { endSelection() }
                },
                onCreate = { name ->
                    addToAlbumOpen = false
                    albumActions.create(name, selectedRecordsOrNull()) { endSelection() }
                },
                onMoveToFolder = if (Build.VERSION.SDK_INT >= 30) ({
                    addToAlbumOpen = false
                    albumPicker = AlbumTransferMode.MOVE
                }) else null,
                onCopyToFolder = if (Build.VERSION.SDK_INT >= 30) ({
                    addToAlbumOpen = false
                    albumPicker = AlbumTransferMode.COPY
                }) else null,
                onDismiss = { addToAlbumOpen = false }
            )
        }
        AddToAlbumRoute()
    }
    LaunchedEffect(batchSelection == null) { if (batchSelection == null) addToAlbumOpen = false }
    val pickerMode = albumPicker
    if (pickerMode != null) {
        @Composable fun AlbumPickerRoute() {
            FolderPicker(pickerMode, onClose = { albumPicker = null }) { target ->
                albumPicker = null
                transferBatch(pickerMode, target, viewed = null)
            }
        }
        AlbumPickerRoute()
        return
    }

    fun openPeopleList() {
        tab = 2
        personFilter = null
        nativePersonAlbum = null
        hiddenPeopleOpen = false
        needsSplittingOpen = false
        hiddenNeedsSplittingOpen = false
    }
    searchInside?.takeIf { faceStep != null || similarStep != null }?.let { place ->
        val forFace = faceStep != null
        PageLayer(pageMotion) {
            val selection = resultsSelection(if (forFace) ResultsPlace.FACE else ResultsPlace.SIMILAR) { resultsShown = it }
            ResultsPage(selection) { SearchInsideHost(vm, place, retainedSearch, faceHostVersionState.value,
                from = SearchInsideSources(matchingSort, photosShown, people, scopedPeople,
                    discoveryPeople?.sourceGeneration, searchGrant, discoveryHost,
                    albumsOf(collectionsSnapshot, publishedGallery, currentListAlbums)),
                route = overviewRoute, routePhotos = scopedVisible.takeUnless { browsingPending },
                people = nativeSearchPeople, faceEpoch = discoveryEpoch,
                forFace = forFace,
                results = faceStep == FaceSearchStep.Results || similarStep == FindSimilarStep.Results,
                onResults = { on ->
                    if (forFace) faceStep = if (on) FaceSearchStep.Results else FaceSearchStep.ChooseReference
                    else similarStep = if (on) FindSimilarStep.Results else FindSimilarStep.ChooseReference
                },
                selection = selection,
                onOpen = { items, record, startPositions ->
                    val hidden = hiddenKeys
                    val current = faceResults?.holds(items) ?: similarResults?.holds(items)
                    if (current == true && hidden != null && galleryAccessCurrent() &&
                        items.all { HiddenMedia.isVisibleToAtlas(it, hidden) })
                        openViewer(items, record.uri, startPositions = startPositions)
                },
                onPeople = {
                    if (forFace) leaveFaceResults() else leaveSimilarResults()
                    openPeopleList()
                },
                onSettings = { if (forFace) closeFaceSearch() else closeFindSimilar(); settingsOpen = true },
                onLibrary = { searchInside = null },
                onClose = { if (forFace) closeFaceSearch() else closeFindSimilar() }) }
        }
        return
    }
    vm.memories.choosing?.let { memory ->
        PageLayer(pageMotion) { PhotoMemoryChooser(vm.memories, memory, sorted) }
        return
    }
    val similarRoute = similarStep
    if (similarRoute != null) {
        PageLayer(pageMotion) {
            val selection = resultsSelection(ResultsPlace.SIMILAR) { resultsShown = it }
            ResultsPage(selection) { FindSimilarRoute(
                selection = selection,
                session = similarSession,
                portVersion = faceHostVersionState.value,
                searchScope = vm.viewModelScope,
                step = similarRoute,
                photos = sorted,
                onStep = { similarStep = it },
                onOpen = { items, record, startPositions ->
                    val current = similarResults
                    val hidden = hiddenKeys
                    if (current != null && hidden != null && galleryAccessCurrent() &&
                        mayOpenResults(items, record, hidden, current::holds)) {
                        openViewer(items, record.uri, startPositions = startPositions)
                    }
                },
                // #643: the Visual search index switch lives in Settings.
                onOpenSettings = {
                    closeFindSimilar()
                    settingsOpen = true
                },
                onClose = {
                    // `visible` is still the results list in this frame: reopen the
                    // origin photo once the gallery list is shown again (below).
                    searchReturn = similarOrigin
                    closeFindSimilar()
                },
                facetPeople = people,
                onSearchWholeLibrary = { leaveSimilarResults(); tab = 3 },
                thumbnail = { record ->
                    withContext(Dispatchers.IO) {
                        AppFindSimilarPort.thumbnail(context, record.uri)?.asImageBitmap()
                    }
                }
            ) }
        }
        return
    }

    val faceRoute = faceStep
    if (faceRoute != null) {
        PageLayer(pageMotion) {
            val selection = resultsSelection(ResultsPlace.FACE) { resultsShown = it }
            ResultsPage(selection) { FaceSearchRoute(
                selection = selection,
                port = facePort,
                portVersion = faceHostVersionState.value,
                searchScope = vm.viewModelScope,
                session = faceSession,
                step = faceRoute,
                photos = sorted,
                onStep = { faceStep = it },
                onOpen = { items, record ->
                    val current = faceResults
                    val hidden = hiddenKeys
                    if (current != null && hidden != null && galleryAccessCurrent() &&
                        mayOpenResults(items, record, hidden, current::holds)) {
                        openViewer(items, record.uri, startPositions = current.startPositions)
                    }
                },
                onOpenAlbum = { person, name ->
                    leaveFaceResults()
                    tab = 2
                    personFilter = null
                    nativePersonAlbum = NativePersonAlbumRequest(person, name)
                },
                onOpenPeople = {
                    leaveFaceResults()
                    openPeopleList()
                },
                onClose = {
                    // The visible list while this route is open is face *results*,
                    // never the browsing list that held the starting photo (#1935).
                    // Reconcile by URI with that live browsing source, only while
                    // its grant, publication and projections are current.
                    val returnTo = resolveFaceOriginReturn(
                        faceOrigin, scopedVisible, hiddenKeys,
                        authorized = currentCoverSourceOrNull() != null &&
                            galleryAccessCurrent() && !browsingPending
                    )
                    // #1944: just after a rotation that list is still being sorted.
                    if (browsingPending) searchReturn = faceOrigin
                    closeFaceSearch()
                    if (returnTo != null) openViewer(returnTo.first, returnTo.second)
                },
                facetPeople = people,
                onSearchWholeLibrary = { leaveFaceResults(); tab = 3 }
            ) }
        }
        return
    }

    if (newAlbumOpen) {
        // ORG-LIVE (#1788) frame 02: the one New album sheet with the kind choice.
        @Composable fun NewAlbumRoute() {
            NewAlbumSheet(
                existing = listAlbums.map { it.collection },
                onCreateAlbum = { name ->
                    newAlbumOpen = false
                    albumActions.create(name, { emptyList() })
                },
                onChooseRules = { name ->
                    newAlbumOpen = false
                    livingRuleSheet = "new:$name"
                },
                onDismiss = { newAlbumOpen = false }
            )
        }
        NewAlbumRoute()
    }
    livingRuleSheet?.let { sheet ->
        LivingRuleSheetHost(sheet, living, albumActions, discoveryHost, discovery,
            onClose = { livingRuleSheet = null },
            onOpenAlbum = { made ->
                album = collectionRoutePath(made.uid)
                albumVolume = COLLECTION_ROUTE_VOLUME
                albumSelectedFilter = AlbumMediaFilter.ALL
                albumReturnToAlbums = true
                tab = 0
            })
    }
    val renaming = openListAlbum
    if (renameAlbumOpen && renaming != null) {
        @Composable fun RenameAlbumRoute() {
            AlbumNameSheet(
                title = "Rename album", initial = renaming.title, confirmLabel = "Save",
                existing = listAlbums.map { it.collection }, renaming = renaming.collection,
                onConfirm = { name ->
                    renameAlbumOpen = false
                    if (name != renaming.title) albumActions.rename(renaming, name)
                },
                onDismiss = { renameAlbumOpen = false }
            )
        }
        RenameAlbumRoute()
    }

    }

    // BRAND-L5: categories retain their existing screens.
    val onSelectCollectionsSection: (AtlasCollectionsSection) -> Unit = { section ->
        UsageRecorder.count(UsageAction.A15)
        // NAV-1: a category opened from the Collections landing (People too)
        // is a page on it, so Back returns to the landing.
        vm.jumpNav()
        if (section != AtlasCollectionsSection.STORIES) collectionsLandingOpen = false
        when (section) {
            AtlasCollectionsSection.ALBUMS -> { tab = 1; storiesOpen = false }
            AtlasCollectionsSection.PEOPLE -> {
                peopleTabStartNs = android.os.SystemClock.elapsedRealtimeNanos()
                tab = 2
            }
            AtlasCollectionsSection.STORIES -> { tab = 1; storiesOpen = true }
        }
        photoDnaOpen = false
        hideAlbumsOpen = false
        personFilter = null
        nativePersonAlbum = null
        hiddenPeopleOpen = false
        needsSplittingOpen = false
        hiddenNeedsSplittingOpen = false
    }

    // BRAND-L7 (#660): the bar's Details entry asks the Search tab to open its filters.
    var searchFiltersRequested by remember { mutableStateOf(false) }
    // One value each for the Search tab below too: AtlasApp's largest lambda is at the JVM's
    // limit of 255 captured values, and these stand for three each.
    val chooseFace: (SearchInside?) -> Unit = { page ->
        faceSession.clear()
        faceOrigin = null
        searchInside = page
        faceStep = FaceSearchStep.ChooseReference
    }
    val choosePicture: (SearchInside?) -> Unit = { page ->
        similarSession.clear()
        similarOrigin = null
        searchInside = page
        similarStep = FindSimilarStep.ChooseReference
    }
    BottomSearchEntryActions(bottomSearch,
        onFaces = chooseFace,
        onPicture = choosePicture,
        onDetails = {
            // Same handoff as Whole library; the Search tab opens its filters.
            vm.jumpNav()
            searchFiltersRequested = true
            storiesOpen = false
            hideAlbumsOpen = false
            personFilter = null
            nativePersonAlbum = null
            hiddenPeopleOpen = false
            album = null
            albumVolume = null
            albumReturnToAlbums = false
            overviewSearch.query = ""
            tab = 3
        })
    // Entering Pictures is a user-visible navigation, not a composition pass.
    // Not keyed on viewerUri: closing a photo returns to the same Pictures page, not a new entry.
    LaunchedEffect(tab, settingsOpen, albumRoute) {
        if (tab == 0 && !settingsOpen && viewerUri == null &&
            albumRoute == null && access && media.isNotEmpty()) {
            tipSession.entries++
        }
    }
    // Rotate eligible candidates rather than permanently hiding other documented
    // gestures behind the first one. The local store still enforces one per session
    // and excludes both completed and previously shown gestures.
    // Local functions, not lambda values: a lambda capturing this many states is memoized
    // inline, and AtlasApp is already at the JVM 64 KB method limit (TIPS-1 #1650).
    // Pictures and Albums only: the photo viewer and Clean up mount their own hosts above themselves.
    fun scaffoldTipCandidates(): List<GestureTips.Kind> = when {
        settingsOpen || statusOpen || !tipAccess || busy || error != null -> emptyList()
        tipCurrentUri != null || viewerUri != null || declutterFolder != null -> emptyList()
        // ALBUM_REORDER stays reference-only: dragging has no button twin yet (brief rev 2 item 3).
        tab == 0 && batchSelection != null -> listOf(
            GestureTips.Kind.RANGE_SELECT, GestureTips.Kind.DAY_SELECT)
        // The day rows already show original shapes (#1439).
        tab == 0 && tipHasPictures && tipSession.entries >= 3 -> listOfNotNull(GestureTips.Kind.GRID_SIZE,
            GestureTips.Kind.ORIGINAL_PROPORTIONS.takeUnless { originalProportions })
        else -> emptyList()
    }
    Box(Modifier.fillMaxSize()) {
    if (currentUri == null || returnAuthorized) {
    MeasuresViewerReturn({ returnPreparation }) {
    Box(Modifier.fillMaxSize().then(if (currentUri != null)
        Modifier.clearAndSetSemantics {} else Modifier)) {
    CompositionLocalProvider(LocalSearchHistory provides searchHistory,
        LocalAtlasBottomSearch provides bottomSearch) {
    Box(Modifier.fillMaxSize()) {
    // #2200: the last row of a page scrolls clear of the result cards above the bar.
    val resultClearance = rememberAtlasResultClearance()
    Scaffold(
        containerColor = DeepBg,
        // DeepBg is not a colorScheme colour, so contentColorFor(DeepBg) fell
        // back to the root LocalContentColor (black): every heading, title and
        // icon without an explicit colour rendered black-on-black (seen on the
        // API 35 emulator: "Photos", the empty-state heading, Settings icon).
        contentColor = MaterialTheme.colorScheme.onBackground,
        // #365: Scaffold puts this slot on top of the measured bottom bar, so the
        // result follows whichever pill is visible (selection or nav) and stays
        // above the system navigation bar when neither is shown.
        snackbarHost = {
            Column(Modifier.reportsResultCards(resultClearance)) {
                GestureTipHost(
                    tipSession,
                    candidates = { scaffoldTipCandidates() }, blocked = { scaffoldTipBlocked() },
                    messages = selectionResults, onRetryLocation = { retryLocationChoice = true }
                )
                BatchOperationPanelHost(batchOps)
                MediaManagementOfferHost(selectionResults, hiddenResults) {
                    // Collections and Albums end in the Trash row, which a card would lie on (#2198).
                    scaffoldTipBlocked() || trashOwnBar || settingsOpen || tab == 1 && !trashOpen ||
                        tipCurrentUri != null || viewerUri != null
                }
                HiddenUndoSnackbarHost(hiddenResults)
            }
        },
        bottomBar = {
            // #1826: Only the active Story player is full-screen. Closing it
            // clears the playback position, restoring the slab on the Stories grid.
            // Use the live/restored position so rotation doesn't flash the slab.
            if (!settingsOpen && !statusOpen &&
                !(tab == 1 && storiesOpen && (storyOfPersonPage(navigation) != null ||
                    storyPlayback.resolvedOrNull(storyDeck,
                        storyTokens?.grantEpoch, storyTokens?.catalogRevision) != null))) {
            val photosSelection = batchSelection?.takeIf {
                ((tab == 0 && personFilter == null) ||
                    (selectionHere.hosted && selectionHome == selectionHere)) && !statusOpen
            }
            // #556: Samsung swaps the tab bar for the selection actions.
            if (photosSelection != null) {
                SelectionActionsPill(photosSelection)
            } else if (!(trashOpen && trashOwnBar && tab == 1)) {
                // TRASH-1 (#1188): Trash's own Restore / Delete forever bar (selection, preview) takes the slab's place.
                AtlasGalleryNavigation(
                // BRAND-L7 (#660): this screen's search, right above the slab.
                searchOpen = bottomSearch.open,
                searchBar = { AtlasBottomSearchPanel(bottomSearch) },
                // NAV-1: the place the shown entry belongs to (a Collections
                // album lights Collections, not Pictures).
                selected = when (navigation.state.slabTab) {
                    1 -> AtlasDestination.ALBUMS
                    2 -> AtlasDestination.PEOPLE
                    3 -> AtlasDestination.SEARCH
                    else -> AtlasDestination.PHOTOS
                },
                onSelect = { destination ->
                    // BRAND-L7 (#660): the sphere grows into this screen's own search;
                    // only a screen without one (the Collections landing, the Search
                    // tab itself) still opens the tab.
                    if (destination == AtlasDestination.SEARCH && bottomSearch.requestOpen()) {
                        return@AtlasGalleryNavigation
                    }
                    // Start only an anonymous monotonic tab-entry timer.
                    val entryNs = android.os.SystemClock.elapsedRealtimeNanos()
                    UsageRecorder.count(UsageAction.A15)
                    if (destination == AtlasDestination.PEOPLE) peopleTabStartNs = entryNs
                    // HABIT-1: re-tapping Pictures keeps an album open and moves the
                    // active grid to its first item; other destinations still navigate.
                    // The selected place decides (slabTab): a Collections album also
                    // has tab 0, and Pictures from there must navigate to Pictures.
                    if (destination == AtlasDestination.PHOTOS && navigation.state.slabTab == 0 &&
                        !statusOpen && !settingsOpen && !storiesOpen &&
                        !photoDnaOpen && !hideAlbumsOpen && !hiddenOpen && !trashOpen &&
                        personFilter == null && nativePersonAlbum == null && !hiddenPeopleOpen &&
                        !needsSplittingOpen && !hiddenNeedsSplittingOpen) {
                        atlasScope.launch {
                            scrollPicturesToTop(context, originalProportions, ratioListState,
                                timelineEnabled, timelineGridState, photosGridState)
                        }
                    } else {
                        // NAV-1: a slab tap starts over at that place's root.
                        vm.resetNav()
                        // The slab opens the L5 landing, not the Albums category.
                        collectionsLandingOpen = destination == AtlasDestination.ALBUMS
                        tab = when (destination) {
                            AtlasDestination.PHOTOS -> 0
                            AtlasDestination.ALBUMS -> 1
                            AtlasDestination.PEOPLE -> 2
                            AtlasDestination.SEARCH -> 3
                        }
                        statusOpen = false
                        settingsOpen = false
                        storiesOpen = false
                        storyPlayback.position = null
                        photoDnaOpen = false
                        hideAlbumsOpen = false
                        hiddenOpen = false
                        trashOpen = false
                        trashOwnBar = false
                        personFilter = null
                        nativePersonAlbum = null
                        hiddenPeopleOpen = false
                        needsSplittingOpen = false
                        hiddenNeedsSplittingOpen = false
                        album = null
                        albumVolume = null
                        albumReturnToAlbums = false
                    }
                }
                )
            }
            }
        }
    ) { insets ->
        // #652: on the Photos timeline/grid, album detail and the Albums grid,
        // content draws under the floating tab pill; the grids add the bar's
        // height as bottom content padding so their last row stays reachable.
        // Every other screen stays above it. Photos selection draws under its
        // opaque action bar too: the grid's height must not change when the
        // bars swap, or the 150k-row layout re-plans, the grid blanks and the
        // long-press drag under the finger is cancelled after one photo.
        val drawUnderBar = access && !statusOpen && !settingsOpen && personFilter == null &&
            (tab == 0 || (tab == 1 && !storiesOpen && !photoDnaOpen))
        val layoutDirection = LocalLayoutDirection.current
        // #448: consume the exact scaffold bottom padding before the IME inset.
        val appliedBottom = if (drawUnderBar) 0.dp else insets.calculateBottomPadding()
        CompositionLocalProvider(LocalAtlasBottomChrome provides
            (if (drawUnderBar) insets.calculateBottomPadding() else 0.dp),
            LocalAtlasScaffoldBottomPadding provides appliedBottom,
            LocalAtlasResultClearance provides resultClearance) {
        // BRAND-L4: the lapis slab is opaque, so no backdrop is captured or blurred.
        val contentModifier = Modifier.fillMaxSize().holdsResultRoom(resultClearance).pageLayer(pageMotion)
        Column(contentModifier.padding(
            start = insets.calculateStartPadding(layoutDirection),
            top = insets.calculateTopPadding(),
            end = insets.calculateEndPadding(layoutDirection),
            bottom = appliedBottom)) {
            // #492: one slim Samsung-style bar. Photos' sort, view toggles and
            // Declutter moved from two extra rows into its icon + overflow menu;
            // the toggles keep their exact former handlers and test tags.
            val photosControls = access && tab == 0 && personFilter == null && !statusOpen
            val toggleTimeline: () -> Unit = {
                // A selection never survives a layout switch.
                batchSelection = null
                pendingSelectionRestore = null
                // The two layouts cannot share raw grid slots;
                // a switch back starts in its own remembered grid.
                if (originalProportions) {
                    // Leaving the uncropped list should not jump to
                    // the timeline's old slot, which can precede
                    // thousands of date headers. Capture the live
                    // first visible ratio media; the existing
                    // grant-scoped, off-main return resolver maps
                    // that URI to the correct timeline slot.
                    val sourceMatches = ratioCatalog === pictures.items &&
                        ratioEpoch == pictures.publicationEpoch
                    val mediaIndex = if (sourceMatches) {
                        ratioLayout?.rows?.getOrNull(
                            ratioListState.firstVisibleItemIndex)
                            ?.firstMediaIndex
                    } else null
                    pendingViewerReturn = mediaIndex?.let { index ->
                        pictures.items.getOrNull(index)?.let { item ->
                            PendingViewerReturn(visible, item.uri, 0,
                                grants, viewerReturnScope)
                        }
                    }
                    originalProportions = false
                    timelineEnabled = true
                } else if (timelineEnabled) {
                    // The dated grid includes header slots. Use
                    // its LIVE media key rather than the inactive
                    // plain grid's previous item index.
                    val timelineInfo = timelineGridState.layoutInfo
                    val uri = firstTimelineVisibleMediaUri(
                        timelineInfo.visibleItemsInfo.map { it.index },
                        timelineInfo.totalItemsCount,
                        timelineDisplayed, pictures.items,
                        pictures.publicationEpoch)
                    pendingViewerReturn = uri?.let {
                        PendingViewerReturn(visible, it, 0,
                            grants, viewerReturnScope)
                    }
                    timelineEnabled = false
                } else {
                    // In the plain grid every slot is media.
                    // G's timeline remount will resolve this
                    // intent to a date-header-aware slot.
                    val index = photosGridState.firstVisibleItemIndex
                    pendingViewerReturn = pictures.items.getOrNull(index)?.let {
                        PendingViewerReturn(visible, it.uri, 0,
                            grants, viewerReturnScope)
                    }
                    timelineEnabled = true
                }
            }
            // ONE-2 (#1210): Pictures' one View sheet. Each choice reuses a pinch
            // transition: same grant/epoch checks, a selection never survives a
            // layout switch, and the first visible photo stays in view.
            var picturesViewOpen by rememberSaveable { mutableStateOf(false) }
            var picturesViewSquare by remember { mutableStateOf<GridDensity?>(null) }
            fun picturesSquareNow(): GridDensity = picturesViewSquare
                ?: if (albumRoute == null && timelineEnabled) picturesTimelineDensity
                else picturesSquareDensity(context)
            val applyPicturesView: (PicturesViewMove) -> Unit = applyView@{ move ->
                if (!galleryAccessCurrent()) return@applyView
                batchSelection = null
                pendingSelectionRestore = null
                val focusUri: String? = when {
                    originalProportions -> if (ratioCatalog === pictures.items &&
                        ratioEpoch == pictures.publicationEpoch) ratioLayout?.rows
                        ?.getOrNull(ratioListState.firstVisibleItemIndex)?.firstMediaIndex
                        ?.let { pictures.items.getOrNull(it)?.uri } else null
                    timelineEnabled -> timelineGridState.layoutInfo.let { info ->
                        firstTimelineVisibleMediaUri(info.visibleItemsInfo.map { it.index },
                            info.totalItemsCount, timelineDisplayed, pictures.items, pictures.publicationEpoch)
                    }
                    else -> pictures.items.getOrNull(photosGridState.firstVisibleItemIndex)?.uri
                }
                when (move) {
                    is PicturesViewMove.RatioRows -> {
                        pendingRatioReturn = null
                        // Also between two day-row sizes: the rows hold different photos, so
                        // wait for the new plan (layout cleared) and keep the same photo in view.
                        if (move.fromTimeline && ratioDayStop != move.stop) ratioLayout = null
                        pendingRatioAnchor = focusUri?.let { uri ->
                            pictures.items.indexOfUri(uri).takeIf { it >= 0 }?.let { it to uri }
                        }
                        ratioReturnToTimeline = move.fromTimeline
                        if (move.fromTimeline) ratioDayStop = move.stop
                        if (move.fromTimeline && albumRoute == null) picturesStartupPrefs.save(move.stop)
                        originalProportions = true
                    }
                    is PicturesViewMove.Square -> {
                        if (originalProportions || timelineEnabled != move.timeline) {
                            pendingRatioAnchor = null
                            pendingRatioReturn = null
                            pendingViewerReturn = focusUri?.let {
                                PendingViewerReturn(visible, it, 0, grants, viewerReturnScope)
                            }
                        }
                        picturesViewSquare = move.density
                        timelineEntryDensity = move.density
                        if (move.timeline && albumRoute == null) {
                            picturesTimelineDensity = move.density
                            picturesStartupPrefs.save(GalleryZoomStop.forDensity(move.density))
                        }
                        timelineEnabled = move.timeline
                        originalProportions = false
                    }
                }
            }
            val picturesViewOffered = photosControls && !settingsOpen && !statusOpen
            if (picturesViewOpen && picturesViewOffered) PicturesViewSheet(
                state = PicturesViewState(
                    ratioRows = originalProportions, ratioFromTimeline = ratioReturnToTimeline,
                    ratioDayStop = ratioDayStop, timelineEnabled = timelineEnabled,
                    squareDensity = picturesSquareNow(),
                    dateSort = sort.key == MediaSortKey.DATE_CREATED || sort.key == MediaSortKey.DATE_MODIFIED),
                onMove = applyPicturesView,
                onToggleTimeline = {
                    // The plain grid has no month or year overview and stores Small instead,
                    // so either way the square grid that shows next is at most Small.
                    // Pictures' dated squares keep their own saved stop (#1439).
                    picturesViewSquare = minOf(picturesSquareNow(), GridDensity.SMALL)
                    if (albumRoute == null) {
                        if (timelineEnabled) timelineEntryDensity = picturesViewSquare
                        else picturesViewSquare = null
                    }
                    toggleTimeline()
                },
                show = pageSearch.album?.section(),
                onDismiss = { picturesViewOpen = false })
            val canDeclutter = albumRoute != null && openEmptyFolder == null &&
                albumRoute.relativePath.isNotBlank() &&
                albumRoute.relativePath.endsWith('/') &&
                selectedAlbum != null && !busy &&
                !sortPending && !albumSelectionPending
            // Albums supplies its own photographic heading; other routes share one shell.
            val albumDetailOpen = photosControls && album != null && albumReturnToAlbums
            // Favourites or a type (#576): these pages differ in what fills them, and in nothing else.
            val filledPage = if (tab == 0) filledPageTitle(albumRoute) else null
            // Settled on none: the last heart went. A library still being read is not empty yet.
            val filledEmpty = rememberFavouritesEmpty(filledPage != null, selectedAlbum,
                settled = media.isNotEmpty() || !busy, filled.scope)
            // The last heart can go in another app while photos are selected: nothing is left to select.
            LaunchedEffect(filledEmpty) {
                if (filledEmpty) {
                    batchSelection = null
                    pendingSelectionRestore = null
                }
            }
            // Read from the route again: this body already takes nearly all the values one method can.
            val listUid = collectionUidOfRoute(album, albumVolume)
            // BRAND-V16 (#802): one pass over the album per published list, not two
            // full scans of a 150k folder on every header recomposition.
            val albumCountSource = visible.takeIf { album != null || listUid != null }
            val albumDetailFilter = pageSearch.album?.shown ?: PageFilter()
            val albumDetailCount = remember(albumCountSource?.let { CatalogSourceKey(it) }, albumDetailFilter) {
                albumCountSource?.let { albumCountWords(it, albumDetailFilter) }
            }

            // #1853: a physical folder page (not a list album or an Insights scope).
            val renameFolderKey = albumRoute?.takeIf {
                photosControls && openListAlbum == null && folderRename != null && openEmptyFolder == null &&
                    !it.relativePath.startsWith(INSIGHTS_ROUTE_PREFIX) && it.relativePath.endsWith('/')
            }?.let { AlbumBucketKey(it.volumeName, it.relativePath) }
            val renameFolderAvailability = rememberFolderRenameAvailability(renameFolderKey, hiddenKeys, publishedGallery.epoch)
            val canDeleteFolder = rememberFolderTrashOffer(renameFolderKey, hiddenKeys, publishedGallery.epoch)
            val galleryHeader: @Composable () -> Unit = {
                val pageTitle = when {
                        statusOpen -> "Library status"
                        insightsOpen -> "Library insights"
                        settingsOpen -> "Settings"
                        personFilter != null -> people.firstOrNull { it.id == personFilter }?.name ?: "Person"
                        tab == 0 && listUid != null ->
                            (openListAlbum ?: listAlbums.firstOrNull { it.uid == listUid })?.title ?: "Album"
                        tab == 0 && album != null && album!!.startsWith(INSIGHTS_ROUTE_PREFIX) ->
                            insightsScopeTitle(album!!.removePrefix(INSIGHTS_ROUTE_PREFIX))
                        filledPage != null -> filledPage
                        tab == 0 && album != null -> album!!.trimEnd('/').substringAfterLast('/')
                        tab == 2 -> "People"
                        tab == 3 -> "Search"
                        else -> "Pictures"
                    }
                // #180: the scene line or card of this page's own search goes under its header.
                pageSearch.Header(discoveryHost, searchGrant, publishedGallery.epoch,
                    shown = (photosControls || personFilter != null) && !settingsOpen && !statusOpen,
                    grid = timelineGridState.takeIf {
                        photosControls && timelineEnabled && !originalProportions && visible.isNotEmpty()
                    },
                    onOpenLibraryStatus = { settingsOpen = true }) {
                AtlasGalleryHeader(
                    title = pageTitle,
                    // EDITORIAL-0B (#2044): places, albums, people and Settings take
                    // the 52 sp headline; Library status and insights are sub-screens.
                    headline = if (statusOpen || insightsOpen) AtlasHeadline.Sub else AtlasHeadline.Page,
                    // Album detail swaps only the final count wording: Settings still
                    // hides the subtitle and pending sort/filter still say so.
                    subtitle = if (photosControls && !settingsOpen && !statusOpen) {
                        if (filledEmpty) null
                        else if (openListAlbum?.living != null && !sortPending && !albumDetailFilter.active)
                            // ORG-LIVE: "Living album · 38 photos"; the added line sits in the rule block.
                            livingAlbumSubtitle(openListAlbum)
                        else if (openListAlbum != null && !sortPending && !albumSelectionPending)
                            // C1/C5: count in words, then one quiet note for members not on this phone.
                            listOfNotNull(albumDetailCount,
                                albumNotHereLine(openListAlbum.notHere)).joinToString(". ")
                        else if (albumDetailOpen && !sortPending && !albumSelectionPending)
                            // BRAND-V16 (#802, Quiet Frame v3 Type): folder albums say the
                            // same plain count as list albums, "12,305 photos and 45 videos".
                            filled.types.countWords(albumRoute, albumDetailCount)
                        else photosHeaderStatus(sortPending && pictures.items.isEmpty(),
                            albumSelectionPending && pictures.items.isEmpty(), pictures.items.size)
                    } else null,
                    onBack = when {
                        statusOpen -> ({ statusOpen = false })
                        insightsOpen -> ({ insightsOpen = false })
                        settingsOpen -> ({ settingsOpen = false })
                        photosControls && album != null -> ({ closeAlbumRoute() })
                        else -> null
                    },
                    backDescription = when {
                        statusOpen -> "Back to Settings"
                        insightsOpen -> "Back to Settings"
                        settingsOpen -> "Close Settings"
                        insightsReturn -> "Library insights"
                        filledPage != null -> "Collections"
                        else -> "All albums"
                    },
                    onOpenLibraryStatus = if (statusOpen || settingsOpen) null else ({ settingsOpen = true }),
                    menuItems = if (photosControls && !settingsOpen && !statusOpen && openListAlbum != null) listOf<AtlasHeaderMenuItem>(
                        // C2: Select, Rename album, Delete album (photos stay on the phone; Undo, no dialog).
                        // ORG-LIVE: a living album adds Edit rules first.
                    ) + (if (openListAlbum.living != null) listOf(AtlasHeaderMenuItem("Edit rules",
                        "atlas-living-edit-rules", onClick = { livingRuleSheet = "edit:" + openListAlbum.uid }))
                        else emptyList()) + listOf(
                        AtlasHeaderMenuItem("Select", "atlas-list-album-select", onClick = {
                            if (visible.isNotEmpty() && !batchOperating) {
                                selectionHome = selectionHere
                                batchSelection = GalleryBatchSelection.empty(visible, publishedGallery.epoch)
                            }
                        }),
                        AtlasHeaderMenuItem("Rename album", "atlas-list-album-rename",
                            onClick = { renameAlbumOpen = true }),
                        AtlasHeaderMenuItem("Delete album", "atlas-list-album-delete",
                            subtitle = "Photos stay on your phone",
                            onClick = { albumActions.delete(openListAlbum) { closeAlbumRoute() } })
                    ) else if (photosControls && !settingsOpen && !statusOpen) photosHeaderMenu(
                        canDeclutter = canDeclutter,
                        onDeclutter = {
                            val route = albumRoute
                            val selected = selectedAlbum
                            if (route != null && route.relativePath.isNotBlank() &&
                                route.relativePath.endsWith('/') && selected != null) {
                                openDeclutter(
                                    label = route.relativePath,
                                    source = selected,
                                    kind = "album",
                                    id = "${route.volumeName}:${route.relativePath}",
                                    filter = albumSelectedFilter.name,
                                    sourceSort = "${sort.key.name}:${sort.direction.name}"
                                )
                            }
                        },
                        folderRename = renameFolderAvailability,
                        onRenameFolder = { renameFolderKey?.let { folderRename?.open(it) } },
                        emptyFolder = openEmptyFolder != null && openListAlbum == null,
                        onRenameEmptyFolder = { renameEmptyFolderOpen = true },
                        onDeleteEmptyFolder = {
                            // Atlas's own list only: there is no file to delete.
                            openEmptyFolder?.let { emptyFolders.delete(it.key) }
                            closeAlbumRoute()
                            selectionResults.show("Folder deleted")
                        },
                        canDeleteFolder = canDeleteFolder,
                        onDeleteFolder = { renameFolderKey?.let(deleteFolder) }
                    ) else emptyList(),
                    actions = {
                        // ONE-2 (#1210): one icon opens the one View sheet.
                        if (picturesViewOffered) PageViewButton(pageSearch.album?.kind ?: SearchMediaKind.ALL,
                            "atlas-photos-view") { picturesViewSquare = null; picturesViewOpen = true }
                        if ((photosControls || personFilter != null) && !settingsOpen && !statusOpen) AtlasSearch(
                            query = overviewSearch.query,
                            onQueryChange = { overviewSearch.query = it },
                            selectedScope = overviewSearch.scope,
                            barNoMatchText = pageSearch.barNoMatchText(),
                            // #1920: the page's own search, its fixed scope chip and the shared chips.
                            kept = overviewSearch,
                            onClosed = { overviewSearch.clear() },
                            // #180: the Search key looks for the described scene too, best at the top.
                            onSubmitted = {
                                overviewSearch.submit()
                                listOf(timelineGridState, photosGridState, personGridState)
                                    .forEach { it.requestScrollToItem(0) }
                                ratioListState.requestScrollToItem(0)
                            },
                            inside = {
                                searchInsideGrid(pageTitle, album != null, personFilter != null, overviewRoute, overviewSearch,
                                    albumRoute?.mediaFilter ?: AlbumMediaFilter.ALL)
                            },
                            scopeChip = rememberOverviewScopeChip(pageTitle,
                                overviewBase.firstOrNull().takeIf { album != null || personFilter != null }),
                            suggestionsTool = {
                                OverviewFacetPanel(overviewSearch, pageTitle, pageSearch.base, people, scopedPeople,
                                    overviewOwn(albumRoute, personFilter))
                            },
                            historyScope = when {
                                personFilter != null -> SearchHistoryScope.PERSON
                                album != null -> SearchHistoryScope.ALBUM
                                else -> SearchHistoryScope.PHOTOS
                            },
                            onScopeChange = { requested ->
                                if (requested == AtlasSearchScope.LIBRARY) {
                                    // A folder/person header cannot silently turn into a library viewer.
                                    // The existing Search tab owns library-wide facets and suggestions.
                                    vm.jumpNav()
                                    personFilter = null
                                    album = null
                                    albumVolume = null
                                    albumReturnToAlbums = false
                                    overviewSearch.query = ""
                                    tab = 3
                                } else {
                                    overviewSearch.scope = AtlasSearchScope.THIS_SCREEN
                                }
                            }
                        )
                    },
                    // SORT-UI #1797: sort is the order line under the title, not a sheet.
                    orderLine = if (photosControls && !settingsOpen && !filledEmpty) ({
                        val livingAlbum = openListAlbum?.takeIf { it.living != null }
                        if (livingAlbum != null) Column {
                            // ORG-LIVE frames 06-17: the rule under the title, then the order line.
                            LivingAlbumRuleBlock(livingAlbum, livingNameOf,
                                onEditRules = { livingRuleSheet = "edit:" + livingAlbum.uid },
                                onRetry = living.retry)
                            pageSearch.OrderLine { PhotosOrderLine(pageSorts, albumRoute, insightsReturn) }
                        } else pageSearch.OrderLine { PhotosOrderLine(pageSorts, albumRoute, insightsReturn) }
                    }) else null,
                    searchOrderLine = if (photosControls && !settingsOpen) ({
                        pageSearch.OrderLine { PhotosOrderLine(pageSorts, albumRoute, insightsReturn) }
                    }) else null
                )
                }
            }
            // #514/#506: on the Photos grid the header is drawn over the grid and
            // scrolls away with it (Samsung); the grid then uses the full height.
            val headerScrollsWithGrid = photosControls && timelineEnabled && !originalProportions &&
                !settingsOpen && !statusOpen && !filledEmpty
            // #1439: Pictures opens on the real-shape rows, under the same header.
            // #1912: albums too, so a pinch between rows and squares moves only photos.
            // Empty pages and the plain grid's rows keep the one above; not under a search, whose
            // field is in it and must not be rebuilt with every letter (#1920).
            val ratioHeaderScrollsWithGrid = photosControls && originalProportions &&
                ratioReturnToTimeline && (pictures.items.isNotEmpty() || pageSearch.narrowed) && !settingsOpen && !statusOpen && !filledEmpty
            val scrollingPhotosHeader: @Composable () -> Unit = {
                Box(Modifier.fillMaxWidth().background(DeepBg)) {
                    val selecting = batchSelection
                    // #556: the selection top bar takes the header's place.
                    if (selecting != null) {
                        SamsungSelectionTopBar(
                            count = selecting.count,
                            allSelected = pictures.items.isNotEmpty() &&
                                selecting.count >= pictures.items.size,
                            enabled = !batchOperating,
                            onToggleAll = {
                                if (!batchOperating) shownSelection()?.let { now ->
                                    batchSelection = now.replaced(toggleAll(
                                        pictures.items.size, now.uris
                                    ) { pictures.items.getOrNull(it)?.uri })
                                }
                            }
                        )
                    } else galleryHeader()
                }
            }
            // #644: Search is one field with its own ⋮ (Samsung), no title bar.
            val searchOwnsTop = tab == 3 && personFilter == null && !statusOpen && !settingsOpen
            if (((tab != 1 && tab != 2) || personFilter != null || statusOpen || settingsOpen) &&
                !headerScrollsWithGrid && !ratioHeaderScrollsWithGrid && !searchOwnsTop &&
                !(settingsOpen && aiEditSettings.value)) {
                val ratioSelection = batchSelection?.takeIf {
                    (photosControls || personFilter != null) && !settingsOpen
                }
                // Original rows and the plain grid: the selection top bar takes
                // the header's place (the timeline draws its own in the grid).
                if (ratioSelection != null) {
                    SamsungSelectionTopBar(
                        count = ratioSelection.count,
                        allSelected = pictures.items.isNotEmpty() && ratioSelection.count >= pictures.items.size,
                        enabled = !batchOperating,
                        onToggleAll = {
                            if (!batchOperating) shownSelection()?.let { now ->
                                batchSelection = now.replaced(toggleAll(
                                    pictures.items.size, now.uris
                                ) { pictures.items.getOrNull(it)?.uri })
                            }
                        }
                    )
                // FAV-1 (#1189): no rows under it to fold for.
                } else if (filledEmpty) galleryHeader()
                // EDITORIAL-0B (#2044): above the original-proportion rows the
                // headline folds while the rows are scrolled.
                else AtlasFoldWhenScrolled(
                    if (photosControls && originalProportions) ratioListState else null, galleryHeader)
            }
            if (!access && !settingsOpen && !statusOpen &&
                !(tab == 1 && collectionsLandingOpen && personFilter == null &&
                    !storiesOpen && !photoDnaOpen && !hideAlbumsOpen)) {
                AtlasEmptyState(
                    title = "Photos need access",
                    actionLabel = "Allow access",
                    onAction = { permissionLauncher.launch(necessaryPermissions()) },
                    modifier = Modifier.testTag("atlas-photos-permission")
                )
            } else {
                when {
                    statusOpen -> {
                        // Advanced > Diagnostics: same read-only library facts.
                        ActivityScreen(media.size, people.size, busy, error, vm::refreshEverything)
                    }
                    insightsOpen -> {
                        val holder = insightsResult
                        LibraryInsightsScreen(
                            state = when {
                                insightsFailed -> InsightsUiState.Failed(holder?.insights)
                                holder == null -> InsightsUiState.Checking
                                else -> InsightsUiState.Ready(holder.insights,
                                    updating = holder.source !== media || busy)
                            },
                            listState = insightsListState,
                            onRetry = { insightsRetry++ },
                            onOpenRow = { row ->
                                openInsightsRow(row)
                            }
                        )
                    }
                    settingsOpen && gesturesOpen -> {
                        AtlasGesturesScreen(
                            onBack = { gesturesOpen = false },
                            onResetTips = { tipSession.tips.resetShown() }
                        )
                    }
                    settingsOpen -> {
                        DiscoveryReadScope {
                        val visualStatus = discovery.status?.visual
                        var usageVersion by remember { mutableIntStateOf(0) }
                        // Reading readyVersion makes Settings recompose when the log finishes loading.
                        val usageReady = UsageRecorder.readyVersion
                        val usageLog = remember(usageReady) { UsageRecorder.log() }
                        val usageEnabledNow = remember(usageVersion, usageLog) { usageLog?.isEnabled() == true }
                        val usageHasDataNow = remember(usageVersion, usageLog) { usageLog?.hasData() == true }
                        val provenance = discovery.status?.provenance
                        val manualUi = discovery.status?.ui
                        val manualLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                        AtlasSettingsScreen(
                            aiEditOpen = aiEditSettings, hostPadding = insets,
                            onShowGestureHelp = { gesturesOpen = true },
                            onLibraryInsights = { insightsOpen = true },
                            scanPhase = manualUi?.phase,
                            scanStatusNote = manualUi?.statusNote,
                            onScanNow = discovery.onScanNow.takeIf { access },
                            manualScanActive = discovery.status?.manualScanActive == true,
                            manualScanStopping = discovery.status?.manualScanStopping == true,
                            manualScanProgress = manualUi?.let {
                                nl.atlas.gallery.featureface.work.manualScanProgressLine(
                                    it.processed, it.eligible, manualLocale
                                )
                            },
                            manualNotificationDenied = discovery.status?.manualNotificationDenied == true,
                            onStopManualScan = discovery.onStopManualScan,
                            scanLoading = access && discovery.status == null,
                            scanHasSavedOptIn = discoveryHost.hasSavedScanOptIn(),
                            scanPhotoAccess = access,
                            visualStatus = visualStatus,
                            onPauseScan = discovery.onPause.takeIf {
                                discovery.status?.actions?.mayPauseScan == true
                            },
                            onResumeScan = discovery.onResume.takeIf {
                                discovery.status?.actions?.mayResumeScan == true
                            },
                            visualIndexOn = visualStatus?.enabled ?:
                                discoveryHost.hasSavedVisualOptIn().takeIf { it },
                            showPhotoDetails = provenance != null &&
                                (provenance.missingPhotoFields.isNotEmpty() ||
                                    provenance.ignoredPhotoRows > 0),
                            versionName = remember(context) {
                                runCatching {
                                    context.packageManager.getPackageInfo(
                                        context.packageName, 0).versionName
                                }.getOrNull() ?: "Unknown"
                            },
                            onVisualIndex = { visualIndexOpen = true },
                            onPeopleNumbers = { peopleNumbersOpen = true },
                            onExportNames = { confirmNamesExport = true },
                            onImportNames = {
                                importNamesLauncher.launch(arrayOf("*/*"))
                            },
                            onPhotoDetails = { provenanceDetailsOpen = true },
                            onImportV4 = {
                                importLauncher.launch(arrayOf("text/*", "text/csv", "application/csv", "*/*"))
                            },
                            onLinkV4 = {
                                linkV4Launcher.launch(arrayOf("text/*", "text/csv", "application/csv", "*/*"))
                            },
                            onDiagnostics = { statusOpen = true },
                            searchHistoryOn = searchHistoryState.value.enabled,
                            onSearchHistoryOn = { searchHistory.setEnabled(it) },
                            onClearSearchHistory = { searchHistory.clearAll() },
                            usageEnabled = usageLog?.let { usageEnabledNow },
                            usageHasData = usageHasDataNow,
                            onUsageEnabled = { usageLog?.setEnabled(it); usageVersion++ },
                            onExportUsage = {
                                usageLog?.let { UsageExportFile.share(context, it) }
                                    ?: UsageExportFile.Result.NOTHING_RECORDED
                            },
                            onClearUsage = { usageLog?.clear(); usageVersion++ },
                            usageSharing = nl.atlas.gallery.usageupload.UsageSharing.forApp(context),
                            onReadDiagnostics = {
                                captureAtlasDiagnostics(context, media, grants,
                                    discovery.status, discoveryHost, searchGrant)
                            },
                            onCopyDiagnostics = { report ->
                                Toast.makeText(context, copyReport(context, "Diagnostics", report, "Use Share text file."),
                                    Toast.LENGTH_SHORT).show()
                            },
                            onShareDiagnostics = { report ->
                                try {
                                    // FileProvider serves only this cache subdirectory.
                                    val folder = File(context.cacheDir, "diagnostics")
                                    if (!folder.isDirectory && !folder.mkdirs()) {
                                        throw java.io.IOException("Cannot prepare report")
                                    }
                                    val reportFile = File(folder, "atlas-diagnostics.txt")
                                    reportFile.writeText(report, Charsets.UTF_8)
                                    val uri = FileProvider.getUriForFile(context,
                                        context.packageName + ".diagnostics", reportFile)
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        clipData = ClipData.newRawUri(null, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(send, "Share diagnostics")
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                } catch (_: Exception) {
                                    Toast.makeText(context, "Could not share diagnostics",
                                        Toast.LENGTH_LONG).show()
                                }
                            },
                            onRunSpeedTest = { progress, stop ->
                                val report = SpeedTestRunner(context.applicationContext, media,
                                    { latestSearchGrant.value }, discoveryHost).run(progress, stop)
                                // Capture once, after the test. Hashing the model and counting the
                                // catalogue up front delays the on-screen gestures and warms caches.
                                val after = runCatching {
                                    captureAtlasDiagnostics(context, latestMedia.value,
                                        latestGrants.value, latestDiscoveryStatus.value,
                                        discoveryHost, latestSearchGrant.value)
                                }
                                val block = after.getOrNull() ?: buildString {
                                    append("Diagnostics after the run failed:\n")
                                    append(after.exceptionOrNull()?.stackTraceToString()?.trimEnd())
                                    append('\n')
                                }
                                report + "\n" + block
                            },
                            onCopySpeedTest = { report ->
                                Toast.makeText(context, copyReport(context, "Speed test", report),
                                    Toast.LENGTH_SHORT).show()
                            },
                            onReadLastCrash = { LastCrashRecorder.read(context) },
                            onCopyLastCrash = { report ->
                                Toast.makeText(context, copyReport(context, "Last crash", report, "Use Share."),
                                    Toast.LENGTH_SHORT).show()
                            },
                            onShareLastCrash = { report ->
                                try {
                                    context.startActivity(Intent.createChooser(
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, report)
                                        }, "Share last crash"))
                                } catch (_: ActivityNotFoundException) {
                                    Toast.makeText(context, "No app can share the crash report",
                                        Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                        if (peopleNumbersOpen) PeopleNumbersRoute(discoveryHost, searchGrant) {
                            peopleNumbersOpen = false
                        }
                        if (visualIndexOpen && visualStatus != null) {
                            Dialog(onDismissRequest = { visualIndexOpen = false }) {
                                VisualSearchIndexPanel(
                                    status = visualStatus,
                                    onToggle = discovery.onVisualIndex,
                                    onDelete = discovery.onDeleteVisualIndex
                                )
                            }
                        }
                        if (provenanceDetailsOpen && provenance != null) {
                            PhotoDetailsDialog(
                                content = photoDetailsContent(
                                    checked = provenance.observedPhotoRows,
                                    partial = provenance.weakPhotoRows,
                                    skipped = provenance.ignoredPhotoRows,
                                    missing = provenance.missingPhotoFields,
                                    locale = Locale.getDefault()
                                ),
                                onClose = { provenanceDetailsOpen = false }
                            )
                        }
                        }
                    }
                    personFilter != null -> {
                        PeopleAlbumContent(
                            visible = visible,
                            sort = pageSorts.importedPerson(personFilter),
                            gridState = personGridState,
                            busy = busy || sortPending || personAlbumPending || pageSearch.searching || pageSearch.barSays(),
                            catalogueEpoch = publishedGallery.epoch,
                            blackAndWhiteFolderOnly = personBwFolderOnly,
                            onBack = { personFilter = null },
                            onToggleBlackAndWhite = {
                                personBwFolderOnly = !personBwFolderOnly
                            },
                            emptyText = pageSearch.emptyTitle ?: "No photos yet",
                            page = pageSearch,
                            keepPlaceFor = pageSorts.importedPerson(personFilter).let {
                                pageSearch.placeIn(grants, it.shownSort, it.seed, visit = true)
                            },
                            selection = selectionHere.results?.let { resultsSelection(it) },
                            onOpen = { openViewer(visible, it.uri, startPositions = pageSearch.startPositions) }
                        )
                    }
                    filledEmpty -> FilledEmptyPage(albumRoute, filled.types) { albumRetryEpoch++ }
                    tab == 0 -> {
                        DisposableEffect(perfA1Probe, albumRoute == null) {
                            perfA1Probe?.photosActive(albumRoute == null)
                            onDispose { perfA1Probe?.photosActive(false) }
                        }
                        // Scope the debug witness to actual photo layers in Pictures.
                        // FrameMetrics must later match their drawing vsync.
                        val perfA1PhotosContent: @Composable () -> Unit = {
                        val photosSelecting = batchSelection != null && !originalProportions &&
                            timelineEnabled
                        // VIEW-R2 (#2241): Pictures keeps the photos on screen across a changed
                        // library, under the same access and order. An album starts at its top.
                        // FAV-1 (#1189), KEEP-2 (#2266), #576: every album, folder and type keeps them too, and so does
                        // a search on any page, in every layout, within one visit, one search and one order (PageSort.kt).
                        val openOrder = pageSorts.album(albumRoute, insightsReturn)
                        val keepPlaceFor = pageSearch.placeIn(grants, openOrder?.sourceSort ?: sort,
                            openOrder?.seed ?: pageSorts.seed, visit = albumRoute != null)
                        // #180: null for best first.
                        val pageOrder = pictures.order
                        val selectedOnPage = pageSearch.marked ?: shownSelection()?.uris
                        val openTapped = { tapped: MediaRecord ->
                            pictures.viewerPhotosFor(tapped.uri, visible, media)?.let {
                                openViewer(it, tapped.uri, startPositions = pageSearch.startPositions)
                            } ?: Unit
                        }
                        // #1836: the leaving layout stays drawn until the arriving one can draw.
                        // Pictures and an album are different pages: neither holds the other's screen.
                        key(albumRoute == null) { HoldLeavingScreen(
                            screen = if (originalProportions) 0 else if (timelineEnabled) 1 else 2,
                            arrived = if (originalProportions) ratioArrived || pictures.items.isEmpty()
                                else if (timelineEnabled) timelineDisplayed != null else true,
                            pictures = pictures
                        ) { shownScreen, leaving ->
                        SideEffect { AtlasRecompositionProbe.onPicturesGrid?.invoke() }
                        // #1920: an emptied page says the search did it, not "No photos yet".
                        val noMatch = pageSearch.emptyTitle
                        val barSays = pageSearch.barSays()
                        if (shownScreen == 0 && albumRoute == null && pictures.items.isEmpty() && !scopedActive) {
                            // The same quiet empty state as the square timeline; an
                            // outstanding sort or projection is not an empty library.
                            if (!busy && !browsingPending)
                                AtlasEmptyState(title = "No photos yet", titleTag = "atlas-pictures-empty")
                        } else if (shownScreen == 0) {
                            // Source-reference key avoids Compose's 150k List.equals
                            // inside G's remember(items)/LaunchedEffect(items).
                            // The header with the search is in it too: one page, as the squares below.
                            key(if (filledPage != null) grants else albumRoute ?: "photos-rows") {
                                AtlasRatioGallery(
                                    items = pictures.items,
                                    relativeDayRevision = relativeDayRevision,
                                    aspectRatioOf = { it.displayAspectRatioOrNull() },
                                    onOpen = openTapped,
                                    state = ratioListState,
                                    catalogueEpoch = pictures.catalogueEpoch,
                                    publicationEpoch = pictures.publicationEpoch,
                                    // BRAND-L8: from the timeline, the 1 / ~3 / ~4 real-shape day stops.
                                    dayStop = if (ratioReturnToTimeline) ratioDayStop else null,
                                    allowFirstViewportPrefix = albumRoute == null,
                                    // Held under the arriving squares, the rows keep their header (#1836).
                                    header = if (ratioHeaderScrollsWithGrid || leaving && ratioReturnToTimeline)
                                        scrollingPhotosHeader else null,
                                    pinHeader = batchSelection != null,
                                    emptyTitle = noMatch.takeUnless { barSays },
                                    squareStopSort = pageOrder ?: MediaSort(MediaSortKey.RANDOM, sort.direction),
                                    onDayStopChange = { next ->
                                        if (originalProportions && ratioReturnToTimeline &&
                                            next.isDayStop() && galleryAccessCurrent()) {
                                            ratioDayStop = next
                                            if (albumRoute == null) picturesStartupPrefs.save(next)
                                        }
                                    },
                                    dateMillisOf = pageOrder?.dateMillisOf(),
                                    // G zoom ladder: pinch in from original rows to the
                                    // adjacent large square stop, focused on the pinched
                                    // photo once its URI is re-proven for this epoch.
                                    onCompactGridRequested = { request ->
                                        if (originalProportions && galleryAccessCurrent() &&
                                            ratioCatalog === pictures.items &&
                                            ratioEpoch == pictures.publicationEpoch &&
                                            request.isCurrentFor(pictures.publicationEpoch,
                                                pictures.items.size) { pictures.items.getOrNull(it)?.uri }) {
                                            pendingRatioAnchor = null
                                            pendingRatioReturn = null
                                            // A pinch keeps the selection at every stop (#1912);
                                            // any other layout switch ends it.
                                            if (!request.fromPinch) {
                                                batchSelection = null
                                                pendingSelectionRestore = null
                                            }
                                            pendingViewerReturn = request.focal?.takeUnless { request.landed }?.let {
                                                PendingViewerReturn(visible, it.mediaKey, 0,
                                                    grants, viewerReturnScope)
                                            }
                                            timelineEntryDensity =
                                                request.destination?.squareDensityOrNull()
                                                    ?: if (ratioReturnToTimeline) GridDensity.SMALL
                                                    else GridDensity.LARGE
                                            if (albumRoute == null && ratioReturnToTimeline) {
                                                val next = request.destination
                                                if (next != null && !next.isDayStop()) {
                                                    picturesTimelineDensity = checkNotNull(next.squareDensityOrNull())
                                                    picturesStartupPrefs.save(next)
                                                }
                                            }
                                            timelineEnabled = ratioReturnToTimeline
                                            completeGesture(GestureTips.Kind.GRID_SIZE)
                                            originalProportions = false
                                        }
                                    },
                                    selectedMediaUris = selectedOnPage,
                                    onSelectionChange = { uris ->
                                        val selection = batchSelection
                                        if (!batchOperating && pageSearch.marked == null && galleryAccessCurrent()) {
                                            if (selection == null) {
                                                selectionHome = selectionHere
                                                batchSelection = GalleryBatchSelection.of(
                                                    pictures.items, pictures.publicationEpoch, uris)
                                            } else shownSelection()?.let { batchSelection = it.replaced(uris) }
                                        }
                                    },
                                    onMediaToggle = { media ->
                                        // Samsung: unchecking the last item keeps selection open.
                                        if (!pageSearch.mark(media) && !batchOperating) shownSelection()?.let {
                                            batchSelection = it.toggledKeepingMode(media)
                                        }
                                    },
                                    keepPlaceFor = keepPlaceFor,
                                    onLayoutReady = { ready ->
                                        // No I/O or scrolling in G's callback.
                                        // The separate effect matches both the
                                        // plan and deferred media URI to this epoch.
                                        ratioLayout = ready
                                        ratioCatalog = pictures.items
                                        ratioEpoch = pictures.publicationEpoch
                                        ratioCatalogueEpoch = pictures.catalogueEpoch
                                        ratioArrived = true
                                    }
                                )
                            }
                        } else if (shownScreen == 1) {
                            // #1836: a held timeline keeps the header it was drawn with.
                            val hostHeaderScrolls = headerScrollsWithGrid
                            @Suppress("NAME_SHADOWING")
                            val headerScrollsWithGrid = hostHeaderScrolls || leaving
                            // The timeline's own publication key fences stale
                            // plans. Keep this composable mounted across deltas
                            // so it can preserve the visible media scroll anchor.
                            // FAV-1 (#1189): Favourites stays mounted too, until the photo grant changes,
                            // so the rest keeps its place when a photo leaves the page. #1920: a folder's
                            // search narrows the same page, as on Pictures: its header holds the field,
                            // so it must not be rebuilt per letter. #2303: nor per import.
                            key(if (filledPage != null) grants else albumRoute ?: "photos-timeline") {
                                val atlasEpoch = pictures.publicationEpoch
                                AtlasTimelineGallery(
                                    items = pictures.items,
                                    // #180: best first is no date order, so it has no date headers.
                                    sort = pageOrder?.timelineSort() ?: TimelineSort.RANDOM,
                                    gridState = timelineGridState,
                                    relativeDayRevision = relativeDayRevision,
                                    onOpen = openTapped,
                                    viewKey = "photos",
                                    emptyTitle = noMatch,
                                    mediaSort = pageOrder,
                                    onDeclutterMonth = if (albumRoute == null) ({ monthHeader, monthItems ->
                                        openDeclutter(
                                            label = "Pictures · ${monthHeader.label}",
                                            source = monthItems,
                                            kind = "month",
                                            id = monthHeader.stableKey,
                                            filter = "pictures",
                                            sourceSort = "${sort.key.name}:${sort.direction.name}"
                                        )
                                    }) else null,
                                    busy = busy || sortPending || albumSelectionPending || pageSearch.searching || barSays,
                                    catalogueEpoch = pictures.publicationEpoch,
                                    preserveScrollOnIncremental = if (albumRoute != null)
                                        pageSorts.album(albumRoute)?.shuffled?.not() ?: (sort.key != MediaSortKey.RANDOM)
                                        else publishedGallery.incremental && albumRoute == null,
                                    keepPlaceFor = keepPlaceFor,
                                    picturesAtlasAccess = if (albumRoute == null && !pageSearch.active) ({
                                        galleryAccessCurrent() && publishedGallery.epoch == atlasEpoch &&
                                            readGalleryMediaGrant(context) == grants
                                    }) else null,
                                    onDisplayedSlots = { timelineDisplayed = it },
                                    header = if (headerScrollsWithGrid) scrollingPhotosHeader else null,
                                    pinHeader = photosSelecting,
                                    // G zoom ladder (#494): pinch out past three columns
                                    // enters uncropped justified rows; there is no button.
                                    realShapeDayStops = true,
                                    onOriginalProportionsRequested = { request ->
                                        val dayStop = request.destination
                                        if (!originalProportions && galleryAccessCurrent() &&
                                            dayStop != null && dayStop.isDayStop() &&
                                            request.isCurrentFor(pictures.publicationEpoch,
                                                pictures.items.size) { pictures.items.getOrNull(it)?.uri }) {
                                            if (!request.fromPinch) {
                                                batchSelection = null
                                                pendingSelectionRestore = null
                                            }
                                            pendingRatioReturn = null
                                            // The existing deferred effect re-checks grant,
                                            // route and URI before scrolling the ratio list.
                                            // A finished pinch (#1912) brings its own scroll.
                                            pendingRatioAnchor = request.focal?.takeUnless { request.landed }
                                                ?.let { it.itemIndex to it.mediaKey }
                                            ratioReturnToTimeline = true
                                            completeGesture(GestureTips.Kind.ORIGINAL_PROPORTIONS)
                                            // The last plan was made for another size: wait for this one's.
                                            if (ratioDayStop != dayStop) ratioLayout = null
                                            ratioDayStop = dayStop
                                            if (albumRoute == null) picturesStartupPrefs.save(dayStop)
                                            originalProportions = true
                                        }
                                    },
                                    entryDensity = if (albumRoute == null) picturesTimelineDensity else timelineEntryDensity,
                                    onExplicitDensityChange = if (albumRoute == null) ({ chosen ->
                                        val next = GalleryZoomStop.forDensity(chosen)
                                        if (galleryAccessCurrent() && !next.isDayStop()) {
                                            picturesTimelineDensity = chosen
                                            picturesStartupPrefs.save(next)
                                        }
                                    }) else null,
                                    selectedMediaUris = selectedOnPage,
                                    onSelectionChange = { uris ->
                                        val selection = batchSelection
                                        if (!batchOperating && pageSearch.marked == null && galleryAccessCurrent()) {
                                            if (selection == null) {
                                                selectionHome = selectionHere
                                                batchSelection = GalleryBatchSelection.of(
                                                    pictures.items, pictures.publicationEpoch, uris)
                                            } else shownSelection()?.let { batchSelection = it.replaced(uris) }
                                        }
                                    },
                                    onRangeDragSelection = { dragUris ->
                                        if (!batchOperating && shownSelection()?.uris == dragUris) {
                                            completeGesture(GestureTips.Kind.RANGE_SELECT)
                                        }
                                    },
                                    onSquareResizePerformed = { completeGesture(GestureTips.Kind.GRID_SIZE) },
                                    onDayGroupSelection = {
                                        if (!batchOperating && shownSelection() != null) {
                                            completeGesture(GestureTips.Kind.DAY_SELECT)
                                        }
                                    },
                                    onMediaToggle = { media ->
                                        // Samsung: unchecking the last item keeps selection open.
                                        if (!pageSearch.mark(media) && !batchOperating) shownSelection()?.let {
                                            batchSelection = it.toggledKeepingMode(media)
                                        }
                                    }
                                )
                            }
                        } else {
                            // Key by identity, not Compose's structural List.equals over 150k rows.
                            key(albumRoute ?: CatalogSourceKey(pictures.items)) {
                                AtlasFeatureGrid(
                                    items = pictures.items, state = photosGridState,
                                    busy = busy || sortPending || albumSelectionPending || pageSearch.searching || barSays,
                                    onOpen = openTapped,
                                    viewKey = "photos",
                                    emptyText = noMatch ?: "No photos yet",
                                    catalogueEpoch = pictures.publicationEpoch,
                                    keepPlaceFor = keepPlaceFor,
                                    onOriginalProportionsRequested = { request ->
                                        if (!originalProportions && !timelineEnabled &&
                                            galleryAccessCurrent() &&
                                            request.destination == GalleryZoomStop.ORIGINAL &&
                                            request.isCurrentFor(pictures.publicationEpoch,
                                                pictures.items.size) { pictures.items.getOrNull(it)?.uri }) {
                                            batchSelection = null
                                            pendingSelectionRestore = null
                                            pendingRatioReturn = null
                                            pendingRatioAnchor = request.focal?.let {
                                                it.itemIndex to it.mediaKey
                                            }
                                            ratioReturnToTimeline = false
                                            completeGesture(GestureTips.Kind.ORIGINAL_PROPORTIONS)
                                            originalProportions = true
                                        }
                                    },
                                    entryDensity = timelineEntryDensity,
                                    // The plain grid selects like the timeline (Lukas 2026-11-22).
                                    selectedMediaUris = selectedOnPage,
                                    onSelectionChange = { uris ->
                                        val selection = batchSelection
                                        if (!batchOperating && pageSearch.marked == null && galleryAccessCurrent()) {
                                            if (selection == null) {
                                                selectionHome = selectionHere
                                                batchSelection = GalleryBatchSelection.of(
                                                    pictures.items, pictures.publicationEpoch, uris)
                                            } else shownSelection()?.let { batchSelection = it.replaced(uris) }
                                        }
                                    },
                                    onMediaToggle = { media ->
                                        if (!pageSearch.mark(media) && !batchOperating) shownSelection()?.let {
                                            batchSelection = it.toggledKeepingMode(media)
                                        }
                                    }
                                )
                            }
                        }
                        } } // HoldLeavingScreen
                        } // Photos subtree
                        if (perfA1Probe != null && perfA1Probe.debugWitness && albumRoute == null) {
                            // Synthetic CI witness: actual decoded photo tiles.
                            PicturesPhotoWitness(perfA1Probe, publishedGallery, pictures.publicationEpoch, grants,
                                surface = if (originalProportions && ratioReturnToTimeline) "day"
                                    else if (!originalProportions && timelineEnabled) "square" else "plain",
                                stop = (if (originalProportions && ratioReturnToTimeline) ratioDayStop
                                    else GalleryZoomStop.forDensity(picturesTimelineDensity)).name,
                                cachedOrder = {
                                    publishedGallery.items === media && visible.isNotEmpty() &&
                                        visible === sorted && sorted === photosShown &&
                                        !scopedActive && hiddenAlbums.isEmpty()
                                }, content = perfA1PhotosContent)
                        } else if (perfA1Probe != null) {
                            // Observe the *drawn* Photos subtree, not its Compose
                            // publication. FrameMetrics must later match this vsync.
                            Box(Modifier.fillMaxSize().drawWithContent {
                                drawContent()
                                // #1439: the day rows draw nothing until their first rows are planned.
                                if (perfA1Probe.drawGeneration >= 0 &&
                                    albumRoute == null && visible.isNotEmpty() &&
                                    (!originalProportions || ratioArrived) &&
                                    publishedGallery.epoch >= 0L &&
                                    publishedGallery.showable(grants)) {
                                    val cached = publishedGallery.fromCache ||
                                        publishedGallery.catalogueEpoch != publishedGallery.epoch
                                    if (cached || perfA1Probe.isWarm) perfA1Probe.noteDraw(cached)
                                }
                            }) { perfA1PhotosContent() }
                        } else {
                            perfA1PhotosContent() // Hosts without an Activity witness
                        }
                    }
                    tab == 1 && trashOpen && trashSupported -> {
                        TrashScreen(
                            onClose = { trashOpen = false; trashOwnBar = false },
                            onOwnBarChange = { trashOwnBar = it },
                            onChanged = { vm.refresh() },
                            onChooseMore = { permissionLauncher.launch(necessaryPermissions()) },
                            refreshSignal = grants,
                            tileRenderer = { item, modifier ->
                                MediaPreview(item.asPreviewRecord(), modifier, ContentScale.Crop, 256)
                            },
                            previewRenderer = { item, modifier ->
                                MediaPreview(item.asPreviewRecord(), modifier, ContentScale.Fit, 1600)
                            }
                        )
                    }
                    tab == 1 && hiddenOpen -> {
                        HiddenMediaScreen(
                            items = hiddenItems,
                            onOpen = { record ->
                                // The viewer opens the Hidden list itself; More offers Unhide.
                                openViewer(hiddenItems.orEmpty(), record.uri, hiddenMode = true)
                            },
                            onOpenIn = { shown, record -> openViewer(shown, record.uri, hiddenMode = true) },
                            onUnhide = { records, onDone -> changeHidden(records, hide = false, onResult = onDone) },
                            onClose = { hiddenOpen = false },
                            gridState = hiddenGrid,
                            tileRenderer = { record, modifier ->
                                MediaPreview(record, modifier, ContentScale.Crop, 256)
                            }
                        )
                    }
                    tab == 1 && hideAlbumsOpen -> {
                        HideAlbumsScreen(
                            albums = if (albumsLoading) null else allAlbums,
                            hidden = hiddenAlbums,
                            onToggle = ::toggleHiddenAlbum,
                            onClose = { hideAlbumsOpen = false },
                            onSearchWholeLibrary = { vm.jumpNav(); hideAlbumsOpen = false; tab = 3 },
                            coverRenderer = { record, modifier ->
                                MediaPreview(record, modifier, ContentScale.Crop, 512)
                            }
                        )
                    }
                    tab == 1 && storiesOpen -> {
                        // #180: also finds the described scene among the stories' moments.
                        val storyScenes = rememberStoryScenes(overviewSearch, storyDeck, curationRecords,
                            searchGrant, discoveryHost)
                        AtlasStoriesScreen(
                            search = overviewSearch,
                            scenes = storyScenes,
                            sceneHeader = { found, header ->
                                HeaderWithScenes(storyScenes, discoveryHost, searchGrant, publishedGallery.epoch,
                                    onOpenLibraryStatus = { settingsOpen = true }, found = found, header = header)
                            },
                            deck = storyDeck,
                            currentGrantEpoch = storyTokens?.grantEpoch,
                            currentCatalogRevision = storyTokens?.catalogRevision,
                            onBack = { if (storyOfPersonPage(navigation) != null) vm.popNav() else storiesOpen = false },
                            playback = storyPlayback,
                            alone = storyOfPersonPage(navigation) != null,
                            // #824 B5: Stories leaves for the blank Search tab.
                            onSearchWholeLibrary = {
                                vm.jumpNav()
                                storiesOpen = false
                                overviewSearch.query = ""
                                // Blank also after an earlier search in that tab (#804).
                                searchTab.change(LocalSearchFacets())
                                tab = 3
                            },
                            onOpenMedia = { uri ->
                                // Re-check the live Android grant and publication at
                                // click time, not only the last composed frame.
                                val live = storyTokens.takeIf {
                                    readGalleryMediaGrant(context) == grants &&
                                        vm.publishedInventory.value.epoch ==
                                            publishedGallery.epoch &&
                                        galleryAccessCurrent()
                                }
                                val target = authorizedStoryViewerUriOrNull(
                                    uri, storyDeck, live, curationRecords)
                                if (target != null) openViewer(curationRecords, target)
                                else Toast.makeText(context,
                                    "This moment is no longer available",
                                    Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                    tab == 1 && photoDnaOpen -> {
                        PhotoDnaRoute(
                            result = currentPhotoDna(photoDna, photoDnaTokens),
                            verifying = photoDnaVerifying,
                            onBack = { photoDnaOpen = false },
                            onDeclutterSource = { sourceId, sourceItems ->
                                openDeclutter("Photo DNA", sourceItems, "photo-dna",
                                    sourceId, filter = "current Photo DNA grant",
                                    sourceSort = "source-order")
                            },
                            onOpenPhoto = { uri ->
                                // Re-check the live grant and publication at click
                                // time; the viewer only opens the current list.
                                val live = currentPhotoDna(photoDna, photoDnaLiveTokensOrNull())
                                if (live != null && uri in live.records &&
                                    curationRecords.holdsUri(uri)) openViewer(curationRecords, uri)
                                else Toast.makeText(context,
                                    "This photo is no longer available",
                                    Toast.LENGTH_SHORT).show()
                            },
                            onComparePhotos = { left, right ->
                                val live = currentPhotoDna(photoDna, photoDnaLiveTokensOrNull())
                                val pair = if (live != null && left != right &&
                                    left in live.records && right in live.records) {
                                    listOfNotNull(curationRecords.firstWithUri(left),
                                        curationRecords.firstWithUri(right))
                                } else emptyList()
                                if (pair.size == 2) openViewer(pair, left)
                                else Toast.makeText(context,
                                    "These photos are no longer available",
                                    Toast.LENGTH_SHORT).show()
                            },
                            listState = photoDnaListState,
                            onReviewRequested = ::requestPhotoDnaTrash,
                            // No tokens: a no-access message, never an endless spinner (#445).
                            accessible = photoDnaTokens != null,
                            // #42: a planning error is a Retry, not a quit.
                            failed = photoDnaPlanning.failed,
                            onRetry = photoDnaPlanning::retry
                        )
                    }
                    tab == 1 && collectionsLandingOpen -> {
                        ResultsGiveWayToTheirRows(selectionResults, hiddenResults)
                        val renderedPeople = people
                        val renderedPublication = publishedGallery
                        val renderedGrant = grants
                        val renderedHidden = hiddenAlbums
                        val renderedAlbumFilter = albumMediaFilter
                        val reviewedRows = currentRowsOf(
                            collectionCards, media, renderedPeople,
                            collectionsGrant, renderedHidden)
                        // PEOPLE-OPEN-1 (#1805): a busy library restages faces under a
                        // new epoch on every publication; keep the named people's rows.
                        val nativeRows = peopleDisplay.landing(
                            discoveryHost.displayedNativeCollectionsRows(
                                nativeProjection, roster, collectionsGrant, renderedHidden),
                            previousFrame, shownRoster)
                        val refuse: (String) -> Unit = { reason ->
                            Log.w("AtlasCollections", "Collections member open refused: $reason")
                        }
                        fun actionCurrent(): Boolean {
                            val actual = readGalleryMediaGrant(context)
                            val currentPublication = vm.publishedInventory.value
                            return collectionsActionCurrent(collectionsGrant, renderedGrant, actual,
                                renderedPublication, currentPublication, awaitingScopedRefresh,
                                latestHiddenAlbums.value == renderedHidden, refuse)
                        }
                        fun dateLabel(millis: Long?): String? =
                            millis?.takeIf { it > 0L }?.let {
                                java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                                    .format(java.util.Date(it))
                            }
                        fun countLabel(count: Int, singular: String, plural: String) =
                            NumberFormat.getIntegerInstance().format(count) + " " +
                                (if (count == 1) singular else plural)
                        // Select recent members by real dates, independent of category sort.
                        // Bound the combined People preview across both membership sources.
                        val albumMembers = if (collectionsGrant == null) emptyList() else
                            recentCollectionMembers(albums, 2) { it.latestAtMillis }.map { row ->
                                CollectionLandingMember(
                                    row.locationLabel?.let { "${row.title} · $it" } ?: row.title, "Album", countLabel(row.mediaCount, "item", "items"),
                                    dateLabel(row.latestAtMillis), row.recentPhotos,
                                    onOpen = {
                                        if (actionCurrent() &&
                                            collectionsActionCheck("albumVisible",
                                                AlbumBucketKey(row.volumeName, row.relativePath) !in
                                                    latestHiddenAlbums.value, refuse)) {
                                            album = row.relativePath
                                            albumVolume = row.volumeName
                                            albumSelectedFilter = renderedAlbumFilter
                                            albumReturnToAlbums = true
                                            tab = 0
                                        }
                                    })
                            }
                        val importedMembers = recentCollectionMembers(reviewedRows.orEmpty(), 4) { it.latestAtMillis }.map { row ->
                            row.latestAtMillis to CollectionLandingMember(
                                row.name, "Person", countLabel(row.accessiblePhotos, "photo", "photos"),
                                dateLabel(row.latestAtMillis), row.photos,
                                onOpen = {
                                    if (actionCurrent() &&
                                        collectionsActionCheck("peopleIdentical",
                                            vm.people.value === renderedPeople, refuse) &&
                                        collectionsActionCheck("reviewedMemberPresent",
                                            currentRowsOf(
                                                collectionCards, media, renderedPeople,
                                                collectionsGrant, latestHiddenAlbums.value)?.any {
                                                    it.personId == row.personId
                                                } == true, refuse)) {
                                        personBwFolderOnly = false
                                        personFilter = row.personId
                                    }
                                })
                        }
                        val nativeMembers = recentCollectionMembers(nativeRows.orEmpty(), 4) { it.latestAtMillis }.map { row ->
                            row.latestAtMillis to CollectionLandingMember(
                                row.name, "Person", countLabel(row.accessiblePhotos, "photo", "photos"),
                                dateLabel(row.latestAtMillis), row.photos,
                                onOpen = {
                                    if (actionCurrent() &&
                                        collectionsActionCheck("nativeMemberPresent",
                                            peopleDisplay.landing(
                                                discoveryHost.displayedNativeCollectionsRows(
                                                    nativeProjection, roster, collectionsGrant,
                                                    latestHiddenAlbums.value),
                                                previousFrame, shownRoster
                                            )?.any { it.person == row.person } == true,
                                            refuse)) {
                                        nativePersonAlbum = NativePersonAlbumRequest(row.person, row.name)
                                        tab = 2
                                    }
                                })
                        }
                        val collectionAccess = when {
                            !grants.hasAny -> CollectionAccess.OFF
                            grants.selected && !grants.images -> CollectionAccess.PARTIAL
                            else -> CollectionAccess.FULL
                        }
                        // COLL-LOAD-1 (#1798): one source failing or still loading never
                        // turns the whole page into "Could not load collections".
                        val nativeRowsShown = nativeRows != null && nativeProjection?.complete != false
                        val collectionsLoad = collectionsLoadView(
                            inventory = when {
                                collectionsGrant == null && awaitedReadFailed(failedInventoryEpoch, awaitingScopedRefresh) &&
                                    failedInventoryEpoch >= renderedPublication.epoch -> CollectionLoad.FAILED
                                collectionsGrant == null -> CollectionLoad.LOADING
                                else -> CollectionLoad.READY
                            },
                            albums = when {
                                albumFailed.value -> CollectionSourceState.FAILED
                                albumsLoading -> CollectionSourceState.LOADING
                                else -> CollectionSourceState.READY
                            },
                            reviewedPeople = if (renderedPeople.isNotEmpty() && reviewedRows == null)
                                CollectionSourceState.LOADING else CollectionSourceState.READY,
                            // #1805: a progressive partial still shows, but People is loading.
                            // A failed reload stays FAILED (with Retry) even over retained rows.
                            nativePeople = nativePeopleSourceState(
                                rosterPresent = roster != null,
                                failed = nativeFailed,
                                rowsShown = nativeRowsShown))
                        // HIDE-1: until the hidden set is read, members come from an empty
                        // visible list; showing that would clamp the saved list anchor.
                        val collectionLoad = if (hiddenKeys == null) CollectionLoad.LOADING
                            else collectionsLoad.page
                        fun openFilled(page: AlbumRoute) {
                            if (actionCurrent()) {
                                album = page.relativePath
                                albumVolume = page.volumeName
                                albumSelectedFilter = AlbumMediaFilter.ALL
                                albumReturnToAlbums = true
                                tab = 0
                            }
                        }
                        CollectionsLanding(
                            members = recentCollectionMembers(importedMembers + nativeMembers, 4) { it.first }
                                .map { it.second } + albumMembers,
                            access = collectionAccess,
                            load = collectionLoad,
                            // The saved anchor binds to the full list only: a partial page
                            // (one source still loading) is shorter, and restoring into it
                            // would clamp the anchor to the top for good.
                            listState = collectionsScrollStates.forContent(
                                collectionAccess != CollectionAccess.OFF &&
                                    collectionLoad == CollectionLoad.READY &&
                                    filled.counted &&
                                    collectionsLoad.albums == CollectionSourceState.READY &&
                                    (collectionsLoad.people == CollectionSourceState.READY ||
                                        // Retained rows under a failed reload: same full list.
                                        collectionsLoad.people == CollectionSourceState.FAILED &&
                                        nativeRowsShown)),
                            onCategory = onSelectCollectionsSection,
                            onSettings = { settingsOpen = true },
                            onPhotoDna = { photoDnaOpen = true },
                            onHideAlbums = { hideAlbumsOpen = true },
                            hiddenCount = hiddenKeys?.let { allMedia.size - media.size },
                            onOpenHidden = { hiddenOpen = true },
                            onOpenTrash = if (trashSupported) ({ trashOpen = true }) else null,
                            onRetry = {
                                if (collectionsGrant == null) requestScopedRefresh(grants)
                                else albumRetryEpoch++
                            },
                            onRequestAccess = { permissionLauncher.launch(necessaryPermissions()) },
                            albumsState = collectionsLoad.albums,
                            peopleState = collectionsLoad.people,
                            favourites = favouritesLandingMember(filled.favourites.projection, ::dateLabel) {
                                openFilled(FavouritesRoute.album)
                            },
                            favouritesState = filled.favourites.state,
                            favouritesFailure = filled.favourites.failure,
                            types = filled.types.band(::dateLabel, ::openFilled)
                        ) { record, modifier ->
                            Box(modifier.clearAndSetSemantics {}) {
                                MediaPreview(record, Modifier.fillMaxSize(), ContentScale.Fit, 512)
                            }
                        }
                    }
                    tab == 1 -> Column(Modifier.fillMaxSize()) {
                        ResultsGiveWayToTheirRows(selectionResults, hiddenResults)
                        AtlasCollectionsSections(AtlasCollectionsSection.ALBUMS, onSelectCollectionsSection)
                        // #1855: empty folders have no photos or videos, so only All lists them.
                        val albums = if (albumMediaFilter == AlbumMediaFilter.ALL)
                            withEmptyFolders(albums, emptyFolders.entries) else albums
                        AtlasAlbumsScreen(
                            modifier = Modifier.weight(1f),
                            albums = albums,
                            sort = albumSort,
                            onSort = { choice ->
                                if (choice == AlbumSort.CUSTOM && albumCustomOrder.isEmpty()) {
                                    albumCustomOrder = customAlbumOrder(albums)
                                    persistAlbumCustomOrder(albumCustomOrder)
                                    albumOrderRevision++
                                }
                                albumSort = choice
                                persistAlbumSort(choice)
                            },
                            onReorderAlbums = { reordered ->
                                completeGesture(GestureTips.Kind.ALBUM_REORDER)
                                // A drag in any sort switches to Custom, like Samsung.
                                albumCustomOrder = customAlbumOrder(reordered)
                                persistAlbumCustomOrder(albumCustomOrder)
                                albumOrderRevision++
                                albumSort = AlbumSort.CUSTOM
                                persistAlbumSort(AlbumSort.CUSTOM)
                            },
                            onOpenStories = { storiesOpen = true },
                            onOpenPhotoDna = { photoDnaOpen = true },
                            onOpenHideAlbums = { hideAlbumsOpen = true },
                            onOpenHidden = { hiddenOpen = true },
                            hiddenCount = hiddenKeys?.let { allMedia.size - media.size },
                            onOpenTrash = if (trashSupported) ({ trashOpen = true }) else null,
                            onSearchWholeLibrary = { vm.jumpNav(); tab = 3 },
                            search = overviewSearch,
                            inside = { shown, words -> searchInsideAlbums(shown, words, albumMediaFilter) },
                            onOpenAlbum = { route ->
                                album = route.relativePath
                                albumVolume = route.volumeName
                                albumSelectedFilter = route.mediaFilter
                                albumReturnToAlbums = true
                                tab = 0
                            },
                            mediaFilter = albumMediaFilter,
                            onMediaFilterChange = { albumMediaFilter = it },
                            coverRenderer = { record, modifier ->
                                // D only passes the current authorized coverMedia reference,
                                // while MediaPreview adds M's revision/permission cache key.
                                MediaPreview(record, modifier, ContentScale.Crop, 512)
                            },
                            isLoading = albumsLoading,
                            onOpenLibraryStatus = { settingsOpen = true },
                            loadIssue = if (albumFailed.value && !busy)
                                AlbumLoadIssue.READ_FAILED else null,
                            onRetry = { albumRetryEpoch++ },
                            onPinAlbum = { selected ->
                                // The OS owns approval; a returned request is not confirmation.
                                if (emptyFolders.find(AlbumBucketKey(selected.volumeName, selected.relativePath)) != null)
                                    selectionResults.show("Add a photo to this folder first")
                                else if (!AlbumShortcuts.requestPin(context, selected))
                                    Toast.makeText(context, "Home screen shortcut unavailable",
                                        Toast.LENGTH_SHORT).show()
                            },
                            onChooseCover = { route ->
                                if (emptyFolders.find(AlbumBucketKey(route.volumeName, route.relativePath)) != null) {
                                    selectionResults.show("Add a photo to this folder first")
                                } else if (!busy && !albumsPending &&
                                    currentCoverSourceOrNull() === media) {
                                    coverSession = AlbumCoverPageSession.start(
                                        media, publishedGallery.epoch, route)
                                }
                            },
                            // ORG-2 (#1568): Albums (lists) first, then the Folders heading.
                            leadingCount = albumsHomeLeadingCount(listAlbums),
                            leadingItems = {
                                albumsHomeLeadingItems(
                                    albums = listAlbums,
                                    onOpen = { entry ->
                                        album = collectionRoutePath(entry.uid)
                                        albumVolume = COLLECTION_ROUTE_VOLUME
                                        albumSelectedFilter = AlbumMediaFilter.ALL
                                        albumReturnToAlbums = true
                                        tab = 0
                                    },
                                    onNewAlbum = { newAlbumOpen = true },
                                    // Covers only from the snapshot fenced to this publication, or from the
                                    // one before it under the same full access until this one's is there.
                                    coverRenderer = { record, modifier ->
                                        if (currentListAlbums.isNotEmpty()) MediaPreview(record, modifier, ContentScale.Crop, 512)
                                    }
                                )
                            },
                            onNewAlbum = { newAlbumOpen = true },
                            onNewFolder = if (Build.VERSION.SDK_INT >= 30) ({ newFolderOpen = true }) else null,
                            columnsMinSize = albumsHomeColumnsMinSize(),
                            tileDensity = nl.atlas.gallery.featurealbums.rememberAlbumsTileDensity()
                        )
                    }
                    tab == 3 -> {
                        val selection = resultsSelection(ResultsPlace.SEARCH)
                        // SORT-1S (#177): the order line is there as long as a search is, so the page never
                        // jumps while typing.
                        val searchSettled = !busy && !searchPending && !pageSearch.pending
                        SearchTabLayout(vm.rotation.searchFold, searchGridState, search = searchFacets,
                            photoCount = if (searchActive) visible.size else null, selection = selection,
                            marking = sceneHost.feedback is SceneFeedbackUi.Marking, controls = {
                        AtlasSearch(
                            query = overviewSearch.query,
                            onQueryChange = { overviewSearch.query = it },
                            initialExpanded = true,
                            persistentInline = true,
                            initialScope = AtlasSearchScope.LIBRARY,
                            selectedScope = overviewSearch.scope,
                            showQueryField = false,
                            showScopeChips = false,
                            onScopeChange = { overviewSearch.scope = it },
                            textTool = {
                                LocalSearchControls(
                            openFiltersRequested = searchFiltersRequested,
                            onFiltersRequestHandled = { searchFiltersRequested = false },
                            // #654: no title bar above Search (#644), so the field
                            // keeps a little air under the status bar.
                            modifier = Modifier.padding(top = 12.dp).atlasImePadding(),
                            filters = searchFacets,
                            people = people,
                            history = searchTab.recent,
                            recentSearches = if (searchTab.access != null)
                                searchHistory.visible(SearchHistoryScope.GLOBAL) else emptyList(),
                            onRemoveRecent = { searchHistory.remove(SearchHistoryScope.GLOBAL, it) },
                            onSubmittedSearch = { entry ->
                                if (searchTab.access != null) {
                                    searchHistory.remember(SearchHistoryScope.GLOBAL, entry)
                                }
                            },
                            onlyTheseFacesAvailable = false,
                            suggestionSources = searchChoices?.choices.orEmpty(),
                            currentPermissionEpoch = searchTab.access,
                            hasResults = searchActive,
                            onOpenLibraryStatus = { settingsOpen = true },
                            onSaveAsLivingAlbum = livingSaveAction(searchFacets) { livingRuleSheet = it },
                            onFiltersChange = filters@{ incoming ->
                                val addedNative = incoming.nativePersonKeys - searchFacets.nativePersonKeys
                                if (addedNative.isNotEmpty()) {
                                    val live = if (peopleHiddenCurrent())
                                        discoveryHost.liveHomePeopleForHidden(discoveryEpoch,
                                            peopleHiddenGeneration) else null
                                    if (live == null || addedNative.any { key ->
                                            live.people.keys.none { it.value == key }
                                        }) return@filters
                                }
                                searchTab.change(incoming)
                            },
                            onSubmittedQuery = searchTab::submit,
                            onClearHistory = {
                                searchTab.clearRecents()
                                searchHistory.clear(SearchHistoryScope.GLOBAL)
                            },
                            onSearchByFace = { chooseFace(null) },
                            onFindSimilar = { choosePicture(null) },
                            namedPeople = namedSearchPeople,
                            personPhotoCounts = searchPeopleCounts,
                            quickMedia = searchQuickSummary?.available.orEmpty(),
                            onAllPeople = {
                                vm.jumpNav()
                                tab = 2
                                personFilter = null
                                nativePersonAlbum = null
                            },
                            personAvatar = { person ->
                                val face = nativeSearchPeople
                                    .firstOrNull { it.first.key == person.key }?.second
                                if (face != null) {
                                    FaceCropPreview(discoveryHost,
                                        discoveryEpoch, face.localHex,
                                        person.name,
                                        imageModifier = Modifier.fillMaxSize(),
                                        fallback = {
                                            Icon(Icons.Filled.Person, null,
                                                Modifier.fillMaxSize().padding(6.dp))
                                        })
                                } else {
                                    Icon(Icons.Filled.Person, null,
                                        Modifier.fillMaxSize().padding(6.dp))
                                }
                            }
                                )
                            }
                        )
                        // Preserve direct reviewed-People album navigation alongside
                        // the richer multi-person AND filter, not automatic identity inference.
                        PeopleSearchShortcuts(people, searchFacets.text, media) { selectedPerson ->
                            // Reuse the existing Person album, B&W folder filter,
                            // original media ordering and filmstrip viewer.
                            personBwFolderOnly = false
                            personFilter = selectedPerson
                        }
                        PhotoMemoryResults(vm.memories, memoryQuestion, visible.isNotEmpty()) { items, uri ->
                            openViewer(items, uri)
                        }
                        }, panel = {
                                sceneHost.Panel(
                                    granted = searchGrant != null, epoch = publishedGallery.epoch,
                                    indexProgress = discovery.status?.visual?.let { v ->
                                        val done = v.done; val total = v.total
                                        if (done != null && total != null && done < total) done to total else null
                                    },
                                    onOpenLibraryStatus = { settingsOpen = true },
                                    ranked = pageSorts.search(searchTab.searchId).mediaSort == null,
                                    matches = visible.isNotEmpty())
                        }, orderLine = { panel, bar -> PhotosOrderLine(
                            sort = pageSorts.search(searchTab.searchId),
                            panel = panel,
                            declutter = if (rememberWhileSettled(searchSettled, visible.isNotEmpty())) ({ modifier ->
                                OutlinedButton(
                                    enabled = searchSettled,
                                    onClick = {
                                        openDeclutter(
                                            label = "Search results",
                                            source = visible,
                                            kind = "search",
                                            id = "${overviewSearch.scope.name}:${overviewSearch.query}:${searchFacets}",
                                            filter = "library-search",
                                            sourceSort = pageSorts.search(searchTab.searchId).sourceSort
                                        )
                                    },
                                    modifier = modifier.testTag("atlas-search-declutter")
                                ) { Text("Review these results with Declutter") }
                            }) else null,
                            selection = bar) }) {
                        // #644: at rest Search shows only the field, recents and
                        // suggestions; results appear once there is a query.
                        // Key by identity, not Compose's structural List.equals over 150k rows.
                        PhotoMemoriesOrPhotos(vm.memories, memoryQuestion, visible.isNotEmpty(),
                            onOpen = { items, uri -> openViewer(items, uri) }) { key(CatalogSourceKey(visible)) {
                        AtlasFeatureGrid(
                            items = visible,
                            state = searchGridState,
                            // KEEP-2 (#2266): the photos on screen stay there in a changed library.
                            keepPlaceFor = Triple(searchFacets, searchTab.access, searchResults.order),
                            busy = busy || sortPending || searchPending || pageSearch.pending,
                            onOpen = { tapped ->
                                searchResults.listFor(tapped, media)?.let { openViewer(it, tapped.uri) }
                            },
                            // NLS-3C feedback: tiles marked as "doesn't fit", else the selection.
                            selectedMediaUris = (sceneHost.feedback as? SceneFeedbackUi.Marking)?.marked
                                ?: selection.uris,
                            onSelectionChange = if (sceneHost.feedback is SceneFeedbackUi.Marking) null
                                else selection::select,
                            onMediaToggle = if (sceneHost.feedback is SceneFeedbackUi.Marking)
                                ({ sceneHost.toggleMark(it.uri) }) else selection::toggle,
                            viewKey = "search",
                            catalogueEpoch = publishedGallery.epoch,
                            // Pinch-only, as on Samsung's grids: no View as row.
                            showViewAs = false,
                            // #134: name what found nothing, plus one neutral line.
                            emptyText = personSearchLabel(namedSearchPeople, searchFacets)
                                .let { if (it.isEmpty()) "No results" else "No results for \u201C$it\u201D" },
                            emptyDetail = "Try another word or name.",
                            cover = vm.rotation.searchFold
                        )
                        } }
                        }
                    }
                    tab == 2 -> {
                        DiscoveryReadScope {
                        // People portraits are derived from the already permission-gated
                        // inventory. The async cover projection is the sole 150k scan;
                        // Compose never builds an all-media lookup here.
                        val peopleEpoch = publishedGallery.epoch.toString()
                        val permittedCovers = collectionCards?.takeIf { collectionsGrant == peopleEpoch }
                        val nativeAlbum = nativePersonAlbum
                        if (peopleReviewOpen) {
                            CompositionLocalProvider(LocalReviewDisplay provides reviewDisplay) {
                                PeopleReviewRoute(discoveryHost, searchGrant,
                                    onClose = { peopleReviewOpen = false },
                                    scanState = discovery.status?.ui)
                            }
                        } else if (nativeAlbum != null) {
                            fun closeNativeAlbum() {
                                nativePersonAlbum = null
                                nativePersonReturn = null
                                if (collectionsLandingOpen) tab = 1
                            }
                            PageBackHandler(pageMotion, enabled = true, preview = true) { closeNativeAlbum() }
                            NativePersonAlbumRoute(
                                host = discoveryHost,
                                galleryGrant = searchGrant,
                                request = nativeAlbum,
                                people = discoveryPeople,
                                sorted = sorted,
                                gridState = peoplePlaces.person,
                                catalogueEpoch = publishedGallery.epoch,
                                returnTarget = nativePersonReturn.takeIf { viewerUri == null },
                                onReturnApplied = { if (nativePersonReturn === it) nativePersonReturn = null },
                                selectionRotationState = vm.pendingPersonSelectionRotationState,
                                onBack = ::closeNativeAlbum,
                                onOpen = { items, record -> openViewer(items, record.uri) },
                                facetPeople = people,
                                onSaveAsLivingAlbum = { livingRuleSheet = it },
                                onSearchWholeLibrary = { vm.jumpNav(); nativePersonAlbum = null; tab = 3 },
                                // #551: a merge or first name follows the surviving person.
                                onRetarget = { nativePersonAlbum = it },
                                years = years.of(nativeAlbum.person),
                                onOpenYears = { vm.openYears(storyPlayback, it) },
                                // SELECT-P1 (#1747): the same selection, bar and actions as Photos.
                                hostedSelection = PersonPageHostedSelection(
                                    selectedUris = batchSelection?.takeIf {
                                        selectionHome.personOpening == nativeAlbum.opening
                                    }?.uris,
                                    onSelectionChange = { uris ->
                                        val selection = batchSelection
                                        val source = visible
                                        if (uris == null) {
                                            batchSelection = null
                                            pendingSelectionRestore = null
                                        } else if (!batchOperating && galleryAccessCurrent()) {
                                            if (selection == null ||
                                                selectionHome.personOpening != nativeAlbum.opening) {
                                                // Bind to the exact list the page shows.
                                                if (selectionHere.personOpening == nativeAlbum.opening &&
                                                    source === personPageShown && source.isNotEmpty()) {
                                                    selectionHome = selectionHere
                                                    batchSelection = if (uris.isEmpty())
                                                        GalleryBatchSelection.empty(source,
                                                            publishedGallery.epoch)
                                                    else GalleryBatchSelection.of(source,
                                                        publishedGallery.epoch, uris)
                                                }
                                            } else if (selection.isCurrentFor(source,
                                                    publishedGallery.epoch, true)) {
                                                batchSelection = selection.replaced(uris)
                                            }
                                        }
                                    },
                                    onShownMedia = { personPageShown = it },
                                    onRemover = { personPageRemover = it }
                                ),
                                // PERSON-FEEDBACK (#1649): the app's one message line,
                                // so "Ada is hidden" + Undo stays up on People.
                                messages = selectionResults,
                                search = vm.rotation.rememberPersonSearch(nativeAlbum.opening, grants)
                            )
                            // Registered after the page's Back, so Back ends selection first.
                            BackHandler(enabled = batchSelection != null &&
                                selectionHome.personOpening == nativeAlbum.opening) {
                                batchSelection = null
                                pendingSelectionRestore = null
                            }
                        } else if (needsSplittingOpen || hiddenNeedsSplittingOpen) {
                            val hiddenOnly = hiddenNeedsSplittingOpen
                            BackHandler {
                                needsSplittingOpen = false
                                hiddenNeedsSplittingOpen = false
                            }
                            NeedsSplittingRoute(
                                host = discoveryHost,
                                people = discoveryPeople,
                                hiddenOnly = hiddenOnly,
                                listState = peoplePlaces.mixedUp(hiddenOnly),
                                onBack = {
                                    needsSplittingOpen = false
                                    hiddenNeedsSplittingOpen = false
                                },
                                onOpen = { target ->
                                    val epoch = discoveryPeople?.permissionEpoch
                                    val live = discoveryHost.liveReview(epoch)
                                    val latest = needsSplittingLists(live)
                                    val authorized = if (hiddenOnly) latest.hidden else latest.visible
                                    if (live != null && discoveryHost.scopeCurrent(live.permissionEpoch) &&
                                        authorized.any { it.target == target }) {
                                        when (target) {
                                            is PersonPageTarget.Named -> live.names[target.person]?.let {
                                                nativePersonAlbum = NativePersonAlbumRequest(target, it)
                                            }
                                            is PersonPageTarget.Unnamed ->
                                                nativePersonAlbum = NativePersonAlbumRequest(
                                                    target, "Unnamed group")
                                        }
                                    }
                                    // #212 v3: keep the filtered list underneath the
                                    // group page, so Back returns to it and it
                                    // revalidates its rows and count from the live
                                    // review snapshot.
                                }
                            )
                        } else if (hiddenPeopleOpen) {
                            PageBackHandler(pageMotion, enabled = true, preview = true) { hiddenPeopleOpen = false }
                            HiddenPeopleRoute(
                                host = discoveryHost,
                                people = discoveryPeople,
                                listState = peoplePlaces.hidden,
                                search = overviewSearch,
                                onBack = { hiddenPeopleOpen = false },
                                onOpen = { nativePersonAlbum = it },
                                onSearchWholeLibrary = { vm.jumpNav(); hiddenPeopleOpen = false; tab = 3 },
                                onOpenNeedsSplitting = { hiddenNeedsSplittingOpen = true },
                                ignored = navigation.state.ignoredPeople
                            )
                        } else if (people.isNotEmpty() && permittedCovers == null && shownRoster == null) {
                            Text("Matching your reviewed People to accessible photos…",
                                Modifier.padding(24.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            // U returns only reviewed names and covers from the
                            // same authorized, primary-volume publication.
                            val profiles = permittedCovers?.projection?.profiles.orEmpty()
                            // #516/#643: People is the plain Samsung grid. ⋮ holds
                            // People actions only; the visual index, People numbers,
                            // photo details and the V4 import sit in Settings.
                            var samePersonQueueOpen by remember { mutableStateOf(false) }
                            val splitVersion by discoveryHost.changes.collectAsState()
                            val splitState = rememberReviewState(
                                discoveryHost, splitVersion, discoveryPeople)
                            val visibleSplits = remember(splitState) {
                                needsSplittingLists(splitState?.takeIf {
                                    discoveryHost.scopeCurrent(it.permissionEpoch)
                                }).visible.size
                            }
                            // ONE-6A (#1806): ⋮ holds actions only; Scan now is
                            // added by the screen. Hidden stays until ONE-5 gives
                            // it a home in Collections (no destination loses its
                            // only entry, ONE_ATLAS §4).
                            val peopleMenu = listOf(
                                // #584: Samsung's People ⋮ → Hidden; Show this person
                                // on a hidden person's page brings it back.
                                AtlasHeaderMenuItem("Hidden", "atlas-people-hidden-open",
                                    onClick = { hiddenPeopleOpen = true }),
                                AtlasHeaderMenuItem("Ignored people", "atlas-people-ignored-open",
                                    onClick = { vm.openIgnoredPeople() }))
                            // The review queues are the help card's rows (#580
                            // Same person?, #212 Mixed-up groups, #579 New faces
                            // to name). Same person? is scored only when it opens,
                            // so the card shows it without a number while unnamed
                            // groups exist; Show skipped lives inside its queue.
                            val currentSplitState = splitState?.takeIf {
                                discoveryHost.scopeCurrent(it.permissionEpoch)
                            }
                            val peopleHelp = PeopleHelpQueues(
                                samePersonCount = if (currentSplitState?.clusters
                                        ?.unknownClusters.isNullOrEmpty()) 0 else null,
                                onSamePerson = { samePersonQueueOpen = true },
                                mixedUpGroups = visibleSplits,
                                onMixedUpGroups = { needsSplittingOpen = true })
                            if (samePersonQueueOpen) SamePersonQueueRoute(
                                discoveryHost, discoveryPeople) {
                                samePersonQueueOpen = false
                            }
                            Column(Modifier.fillMaxSize()) {
                            AtlasCollectionsSections(AtlasCollectionsSection.PEOPLE, onSelectCollectionsSection)
                            val currentImportedRows = currentRowsOf(
                                collectionCards, media, people,
                                collectionsGrant, hiddenAlbums)
                            PeopleHomeScreen(
                                gridState = peoplePlaces.home,
                                tileDensity = nl.atlas.gallery.featurepeopleui.rememberPeopleTileDensity(),
                                compactCover = { photo, coverModifier ->
                                    MediaPreview(photo, coverModifier, ContentScale.Crop, 400)
                                },
                                search = overviewSearch,
                                albumSearch = rememberPeopleAlbumSearch(overviewSearch.active, curationSource,
                                    people, scopedPeople, discoveryPeople, grants, discoveryHost.changes),
                                inside = { searchInsidePeople(overviewSearch.query, overviewSearch.facets) },
                                importedPhotoRows = currentImportedRows.orEmpty()
                                    .associate { it.personId to it.photos },
                                nativePhotoRows = shownStrips,
                                photoPreview = { photo, previewModifier ->
                                    MediaPreview(photo, previewModifier, ContentScale.Fit, 400)
                                },
                                sortChoice = peopleSortChoice,
                                onSortChoice = { choice ->
                                    peopleSortChoice = choice
                                    persistPeopleSort(choice)
                                },
                                state = PeopleHomeUiState(
                                    discovery = discovery.status?.ui ?: FaceDiscoveryUiState(),
                                    profiles = profiles,
                                    v4SyncSummary = v4SyncState
                                ),
                                actions = discovery.status?.actions ?: PeopleActionAvailability(),
                                restoring = peopleHomeRestoring(access,
                                    discoveryHost.discoveryOptedIn(), discovery.status),
                                onOpenProfile = { id ->
                                    personBwFolderOnly = false
                                    personFilter = id
                                },
                                // The host's own single-use face epoch, never the gallery
                                // refresh: a refresh is not face discovery.
                                currentPermissionEpoch = shownRoster?.permissionEpoch ?: discoveryEpoch,
                                onStartDiscovery = discovery.onStart,
                                onScanNow = discovery.onScanNow.takeIf { access },
                                manualScanActive = discovery.status?.manualScanActive == true,
                                manualScanStopping = discovery.status?.manualScanStopping == true,
                                manualNotificationDenied = discovery.status?.manualNotificationDenied == true,
                                onStopManualScan = discovery.onStopManualScan,
                                onPauseDiscovery = discovery.onPause,
                                onResumeDiscovery = discovery.onResume,
                                onOpenReview = { peopleReviewOpen = true },
                                onOpenUnnamedGroup = {
                                    nativePersonAlbum = NativePersonAlbumRequest(
                                        PersonPageTarget.Unnamed(it), "Unnamed group")
                                },
                                // Native reviewed people (#434): the host's snapshot of
                                // names that still hold a confirmed face, opened as a
                                // grant-resolved person album.
                                nativePeopleReview = shownRoster,
                                nativePeopleSourceGeneration = shownRoster?.sourceGeneration,
                                onOpenNativePersonAlbum = { person ->
                                    if (peopleHiddenCurrent()) {
                                        discoveryHost.liveHomePeopleForHidden(discoveryEpoch,
                                            peopleHiddenGeneration)?.people?.get(person)?.name?.let { name ->
                                            nativePersonAlbum = NativePersonAlbumRequest(person, name)
                                        }
                                    }
                                },
                                liveNativePeopleAtAction = {
                                    if (discoveryPeople == null || !peopleHiddenCurrent()) null
                                    else discoveryHost.liveHomePeopleForHidden(discoveryEpoch,
                                        peopleHiddenGeneration)
                                },
                                menuItems = peopleMenu,
                                helpQueues = peopleHelp,
                                onOpenLibraryStatus = { settingsOpen = true },
                                onSearchWholeLibrary = { vm.jumpNav(); tab = 3 },
                                portrait = { profile ->
                                    val record = profile.coverUri?.let {
                                        permittedCovers?.authorizedCoversByUri?.get(it)
                                    }
                                    if (record != null && isAuthorizedReviewedPrimaryImage(record) &&
                                        record.uri == profile.coverUri) {
                                        MediaPreview(record, Modifier.fillMaxSize(), ContentScale.Crop, 400)
                                    } else {
                                        Icon(Icons.Filled.Person, "No verified portrait",
                                            Modifier.fillMaxSize().padding(28.dp))
                                    }
                                },
                                nativePortrait = { face ->
                                    FaceCropPreview(discoveryHost,
                                        discoveryEpoch, face.localHex,
                                        "No verified portrait",
                                        imageModifier = Modifier.fillMaxSize(),
                                        fallback = {
                                            Icon(Icons.Filled.Person, "No verified portrait",
                                                Modifier.fillMaxSize().padding(28.dp))
                                        })
                                }
                            )
                            }
                        }
                        }
                    }
                    else -> Unit
                }
            }
        }
        }
    }
    // FIND-3a (#182): Undo for history actions. Above the nav pill when the
    // keyboard is closed, and right above the keyboard when it is open.
    BottomSearchHistorySnackbar(searchHistory, bottomSearch,
        slabShown = !settingsOpen && !statusOpen, Modifier.align(Alignment.BottomCenter))
    }
    }
    }
    }
    }
    renderViewer()
    if (currentUri != null && returnCommitted) {
        // Freeze further viewer interaction until this one close completes.
        BackHandler { }
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { it.consume() }
            }
        })
    }
    }
}

@Composable
private fun AlbumStrip(
    albums: List<String>, selected: String?, indexing: Boolean,
    onSelect: (String?) -> Unit
) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { FilterChip(selected == null, onClick = { onSelect(null) }, label = { Text("All") }) }
        if (indexing) item {
            Text("Indexing albums locally…",
                modifier = Modifier.padding(vertical = 11.dp)
                    .testTag("atlas-albums-indexing"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium)
        }
        items(albums, key = { it }) { path ->
            val label = path.trimEnd('/').substringAfterLast('/').ifBlank { "Root" }
            FilterChip(selected == path, onClick = { onSelect(path) },
                label = { Text(label, maxLines = 1) })
        }
    }
}

/**
 * The same native reviewed-People album content is used after Search and
 * from the People tab. Keep the B&W location filter, per-album grid state,
 * media viewer and Back behavior as one testable navigation surface.
 */
@Composable
internal fun PeopleAlbumContent(
    visible: List<MediaRecord>,
    /** The page's order; [visible] already stands in it, as the viewer pages through it too. */
    sort: GridSortState,
    gridState: LazyGridState,
    busy: Boolean,
    blackAndWhiteFolderOnly: Boolean,
    onBack: () -> Unit,
    onToggleBlackAndWhite: () -> Unit,
    catalogueEpoch: Long = 0L,
    emptyText: String = "No photos yet",
    /** SELECT-2 (#1187): the app's selection on this person's photos; null turns selecting off. */
    selection: ResultsSelection? = null,
    /** FIND-1 (#180): the page's own search; "Not right?" marks photos in the grid. */
    page: PageSearch? = null,
    /** KEEP-2 (#2266): what the photos on screen stay in place for ([PageSearch.placeIn]). */
    keepPlaceFor: Any? = null,
    onOpen: (MediaRecord) -> Unit
) {
    val marked = page?.marked
    // Explicitly own vertical layout. Previously the component relied on the
    // enclosing screen's Column; in an isolated route its filter, count and
    // grid could overlap and misroute a tap to an image beneath the filter.
    Column(Modifier.fillMaxSize()) {
        // #177: beside these controls in a short window, so the line takes no height from the photos.
        val short = atlasShortWindow(LocalConfiguration.current.screenHeightDp)
        // The scenes among the photos have an order of their own (#180). It rests while photos are selected (#1187).
        val order = page?.order ?: sort
        val resting = Modifier.restsWhileSelecting(selection?.selecting == true, "Order")
        if (!short) PhotosOrderLine(order, resting)
        Row(
            Modifier.fillMaxWidth().restsWhileSelecting(selection?.selecting == true, "B&W folder")
                .padding(start = if (short) 0.dp else 12.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (short) PhotosOrderLine(order, Modifier.weight(1f))
            TextButton(
                onClick = onBack,
                modifier = Modifier.testTag("atlas-person-album-back")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                Text("All people")
            }
            FilterChip(
                selected = blackAndWhiteFolderOnly,
                onClick = onToggleBlackAndWhite,
                label = { Text("B&W folder") },
                modifier = Modifier.testTag("atlas-person-album-bw")
            )
        }
        Text(
            "${visible.size} linked " +
                if (blackAndWhiteFolderOnly) "B&W-folder photos" else "photos and videos",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                .testTag("atlas-person-album-count")
        )
        // #527: a person album pinches into the same bar-free real-ratio rows
        // as Photos and albums, and pinches back to the square grid. The Back
        // and B&W controls above stay in place at every zoom stop.
        var originalProportions by rememberSaveable { mutableStateOf(false) }
        var returnDensity by remember { mutableStateOf<GridDensity?>(null) }
        // Key by identity, not Compose's structural List.equals over 150k rows.
        key(CatalogSourceKey(visible)) {
        if (originalProportions) {
            AtlasRatioGallery(
                items = visible,
                aspectRatioOf = { it.displayAspectRatioOrNull() },
                onOpen = onOpen,
                state = rememberLazyListState().also { ObserveGridScrollFrames(it, UsageAction.A10) },
                catalogueEpoch = catalogueEpoch,
                selectedMediaUris = marked ?: selection?.uris,
                onSelectionChange = selection?.takeIf { marked == null }?.let { it::select },
                onMediaToggle = if (marked != null) ({ page.mark(it); Unit }) else selection?.let { it::toggle },
                onCompactGridRequested = { request ->
                    if (request.catalogueEpoch == catalogueEpoch) {
                        returnDensity = request.destination?.squareDensityOrNull()
                            ?: GridDensity.LARGE
                        originalProportions = false
                    }
                }
            )
        } else {
        AtlasFeatureGrid(
            items = visible,
            state = gridState,
            busy = busy,
            onOpen = onOpen,
            viewKey = "people",
            emptyText = emptyText,
            catalogueEpoch = catalogueEpoch,
            selectedMediaUris = marked ?: selection?.uris,
            onSelectionChange = selection?.takeIf { marked == null }?.let { it::select },
            onMediaToggle = if (marked != null) ({ page.mark(it); Unit }) else selection?.let { it::toggle },
            keepPlaceFor = keepPlaceFor,
            onOriginalProportionsRequested = { request ->
                if (request.catalogueEpoch == catalogueEpoch &&
                    request.destination == GalleryZoomStop.ORIGINAL) {
                    originalProportions = true
                }
            },
            entryDensity = returnDensity
        )
        }
        }
    }
}

@Composable
private fun GalleryGrid(
    items: List<MediaRecord>, state: LazyGridState, busy: Boolean,
    onOpen: (MediaRecord) -> Unit
) {
    if (items.isEmpty()) {
        // DESIGN-6 #136: shared quiet state; nothing while busy (state 7).
        if (!busy) AtlasEmptyState(title = "No photos yet")
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp), state = state,
        contentPadding = PaddingValues(horizontal = 3.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(items, key = { it.uri }) { media ->
            Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(3.dp))
                .background(Surface)
                .testTag("atlas-grid-media-${media.id}-${if (media.isVideo) "video" else "photo"}")
                .clickable { onOpen(media) }) {
                MediaPreview(media, Modifier.fillMaxSize(), ContentScale.Crop, 400)
                if (media.isVideo) Icon(Icons.Filled.PlayCircle, "Video",
                    Modifier.align(Alignment.BottomEnd).padding(6.dp), tint = Color.White)
            }
        }
    }
}

@Composable
fun MediaPreview(
    media: MediaRecord, modifier: Modifier, scale: ContentScale, pixels: Int,
    onLoaded: (() -> Unit)? = null, observeLoaded: Boolean = false,
    forceFresh: Boolean = false, refreshRevision: Long = 0L,
    /**
     * #527: called with the decoded image's oriented pixel size. Only the
     * real-ratio grid passes it, and only for media whose MediaStore WIDTH or
     * HEIGHT is missing, so normal cells keep the callback-free path below.
     */
    onImageSize: ((width: Int, height: Int) -> Unit)? = null,
    /**
     * #555: a Photos/album grid tile. It draws the photo's micro thumbnail
     * under the sharp tile, so a tile that is still decoding during a fling
     * shows the photo instead of a grey cell (Samsung T8: small first, sharp
     * later). With [sharp] false (fast-scroll handle dragged) only the micro
     * thumbnail is requested, like Samsung's scrub thumbnails.
     */
    gridTile: Boolean = false,
    sharp: Boolean = true,
    /** The cell is so small that the micro thumbnail is all it can show; the photo is decoded only without one. */
    copyOnly: Boolean = false,
    /**
     * #1216: pre-read URI from the enclosing tile so a single tile composition
     * does not reconstruct [MediaRecord.uri] multiple times.
     */
    mediaUri: String? = null,
    startupCell: Long = 0
) {
    val path = if (gridTile && startupTrace != null) nl.atlas.gallery.featureperf.LocalStartupPath.current else null
    val entry = path?.step(PathStage.MEDIA, parent = if (startupCell == 0L) path.id else startupCell)
    val context = LocalContext.current
    val publicationEpoch = LocalGalleryPublicationEpoch.current
    val imageRevision = if (forceFresh) refreshRevision else 0L
    val resolvedUri = mediaUri ?: remember(media) { media.uri }
    val cacheKeyPrefix = remember(media, resolvedUri, publicationEpoch, imageRevision) {
        media.presentationCacheKeyPrefixOrNull(publicationEpoch, imageRevision, resolvedUri)
    }
    val request = remember(media, resolvedUri, pixels, publicationEpoch, forceFresh, imageRevision) {
        mediaPreviewRequest(
            context, media, pixels, publicationEpoch, forceFresh, imageRevision,
            mediaUri = resolvedUri, cacheKeyPrefix = cacheKeyPrefix
        )
    }
    if (gridTile && !observeLoaded && !forceFresh) {
        GridTilePreview(
            media, resolvedUri, cacheKeyPrefix, request, modifier, scale, pixels,
            publicationEpoch, onImageSize, sharp, copyOnly, entry
        )
    } else if (onImageSize != null && !observeLoaded) {
        val currentOnImageSize by rememberUpdatedState(onImageSize)
        AsyncImage(model = request, contentDescription = media.name,
            contentScale = scale, modifier = modifier,
            onSuccess = { success ->
                val image = success.result.image
                if (image.width > 0 && image.height > 0) currentOnImageSize(image.width, image.height)
            })
    } else if (!observeLoaded) {
        // Normal gallery path stays identical to the original: no extra
        // state/effects or image callbacks in a 150,000-photo catalogue.
        AsyncImage(model = request, contentDescription = media.name,
            contentScale = scale, modifier = modifier)
    } else {
        // A neighboring page may finish decoding while still offscreen.
        // Instrumented viewing can observe that existing loaded state
        // when the page gets focused without counting a second decode.
        var previewLoaded by remember(request) { mutableStateOf(false) }
        val currentOnLoaded by rememberUpdatedState(onLoaded)
        LaunchedEffect(previewLoaded, onLoaded != null) {
            if (previewLoaded) currentOnLoaded?.invoke()
        }
        AsyncImage(model = request, contentDescription = media.name,
            contentScale = scale, modifier = modifier,
            onSuccess = { previewLoaded = true },
            onError = { previewLoaded = false })
    }
}

/**
 * Test-only recomposition counter for PERF-GRID-3 (#1216) paired before/after
 * measurements. Null in production; [staticCompositionLocalOf] adds no per-frame
 * snapshot observation when unset.
 */
internal class GridTileRecompositionProbe(
    val legacyFastScrollRead: Boolean = false,
    val onGridTilePreviewComposed: (mediaId: Long) -> Unit
)

internal val LocalGridTileRecompositionProbe =
    androidx.compose.runtime.staticCompositionLocalOf<GridTileRecompositionProbe?> { null }

/**
 * Isolated observer of [ThumbnailPipeline.fastScroll] mounted only for tiles
 * that have not yet requested their sharp layer (#1216). Once fast scroll ends,
 * the tile requests its sharp layer and unmounts this waiter, so subsequent
 * fast-scroll starts and ends cause zero tile recompositions.
 */
@Composable
private fun FastScrollSharpWaiter(onFastScrollEnded: () -> Unit) {
    if (!ThumbnailPipeline.fastScroll.value) {
        SideEffect { onFastScrollEnded() }
    }
}

/**
 * Derives the micro key from the same canonical prefix as the sharp request
 * and pinch fallback, including when the requested sharp size is invalid (#1216).
 */
internal fun gridTileMicroMemoryKey(cacheKeyPrefix: String?): String? =
    cacheKeyPrefix?.let { "atlas-micro|$it${ThumbnailPipeline.MICRO_PIXELS}" }

/**
 * #555 grid tile: micro thumbnail underneath, sharp tile on top. The micro
 * layer comes from ATLAS's own cache, checked synchronously here, so a tile
 * the prefetcher warmed shows its photo on its first frame. It is skipped
 * when the sharp tile is already in memory, and when the micro tier is off
 * (partial media access, unknown revision). While the grid flings fast (or
 * the fast-scroll handle is dragged) the sharp request waits, so it does not
 * compete with the micro thumbnails (Samsung T8). No layout change: both
 * layers fill the cell.
 */
@Composable
private fun GridTilePreview(
    media: MediaRecord, mediaUri: String, cacheKeyPrefix: String?, request: ImageRequest, modifier: Modifier, scale: ContentScale,
    pixels: Int, publicationEpoch: Long,
    onImageSize: ((width: Int, height: Int) -> Unit)?, sharp: Boolean, copyOnly: Boolean, entry: StartupPath?
) {
    val recomposeProbe = LocalGridTileRecompositionProbe.current
    recomposeProbe?.onGridTilePreviewComposed?.invoke(media.id)
    if (recomposeProbe?.legacyFastScrollRead == true) {
        // Test-only baseline arm reproducing the pre-#1216 unconditional fastScroll read.
        ThumbnailPipeline.fastScroll.value
    }
    val context = LocalContext.current
    val probe = ThumbnailPipeline.probe
    val photoDraw = LocalPerfA1PhotoDraw.current
    val ticket = if (photoDraw != null) nl.atlas.gallery.featureperf.LocalStartupPath.current else null
    val tile = if (ticket != null) remember(request, publicationEpoch, ticket.catalogue) {
        startupTrace?.tile(ticket.ticket, ticket.catalogue, entry?.id ?: 0)
    } else null
    if (tile != null) {
        DisposableEffect(tile) { onDispose { tile.event(TileStage.DISPOSE) } }
        SideEffect { tile.event(TileStage.APPLY) }
    }
    val sharpLoaded = if (photoDraw != null) remember(request) { mutableStateOf(false) } else null
    val sharpCached = remember(request) {
        request.memoryCacheKey?.let { key ->
            SingletonImageLoader.get(context).memoryCache?.get(MemoryCache.Key(key)) != null
        } == true
    }
    // FLOW-1 (#711): while this level's own size decodes, show a copy the
    // other pinch level already decoded, so a level change never blinks grey.
    val fallbackPixels = nl.atlas.gallery.featuregrid.LocalGridTileFallbackPixels.current
    val fallback = remember(cacheKeyPrefix, pixels, sharpCached, fallbackPixels) {
        if (sharpCached || fallbackPixels == null ||
            (copyOnly && gridTileMicroMemoryKey(cacheKeyPrefix)?.let(MicroThumbnails::cached) != null)) null
        else nl.atlas.gallery.featuregrid.cachedSharpTileBitmap(context, cacheKeyPrefix,
            fallbackPixels.filter { it != pixels }.toIntArray())
    }
    val microKey = remember(request, media, publicationEpoch, sharpCached, fallback) {
        if (sharpCached || fallback != null || !MicroThumbnails.active) null
        else gridTileMicroMemoryKey(cacheKeyPrefix)
    }
    // The micro state may survive a change of sharp request. Never attribute a
    // retained bitmap to a load on the replacement tile.
    val microSource = if (tile != null) remember(microKey) { MicroSource() } else null
    var micro by remember(microKey) {
        mutableStateOf(microKey?.let { key ->
            MicroThumbnails.cached(key).also {
                if (it == null) tile?.event(TileStage.MISS, StartupTile.MICRO)
                else if (tile != null && microSource != null) {
                    microSource.tileId = tile.id
                    tile.available(StartupTile.MICRO)
                }
                (if (it != null) ThumbnailPipeline.stats.tilesReady else ThumbnailPipeline.stats.tilesWaited).incrementAndGet()
            }
        })
    }
    // Once asked for, a tile keeps its sharp layer: a fling starting again
    // must never swap a sharp photo back to its micro thumbnail. Reading the
    // initial fastScroll state outside snapshot observation prevents already-
    // sharp tiles from recomposing when a fling starts or ends (#1216).
    var sharpUnlocked by remember(request) { mutableStateOf(false) }
    val sharpRequested = remember(request) { BooleanArray(1) }
    val calm = sharp && (sharpUnlocked || !androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
        ThumbnailPipeline.fastScroll.value
    })
    // With [copyOnly] the photo itself is only decoded when there is no copy to show.
    var noCopy by remember(microKey) { mutableStateOf(false) }
    val pictured = fallback != null || micro != null
    val copyWillDo = copyOnly && (pictured || (microKey != null && !noCopy))
    if (!sharpRequested[0] && (sharpCached || (!copyWillDo && (microKey == null || calm)))) {
        sharpRequested[0] = true
    }
    val showSharp = sharpRequested[0]
    if (tile != null) {
        tile.composed(fallback != null, sharpCached, showSharp)
    }
    if (!showSharp && sharp && !calm && !(copyOnly && pictured)) {
        FastScrollSharpWaiter {
            sharpUnlocked = true
        }
    }
    if (microKey != null && !noCopy && !MicroThumbnails.fits(micro, pixels)) {
        // A stored micro copy is a cheap first frame. Making a new one is only
        // worth it while the sharp tile waits (fast fling, scrub); otherwise
        // it would decode the photo twice and take CPU from layout work.
        val make = !showSharp && !calm
        LaunchedEffect(microKey, make) {
            val generation = tile?.loading(StartupTile.MICRO)
            val loaded = runCatching { MicroThumbnails.loadFor(media, publicationEpoch, pixels, generate = make) }
                .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else null }
            if (loaded == null && copyOnly) noCopy = true
            if (loaded != null && generation != null && tile != null && microSource != null) {
                microSource.tileId = tile.id
                microSource.generation = generation
                tile.event(TileStage.SUCCESS, StartupTile.MICRO, generation)
            }
            micro = loaded ?: micro
        }
    }
    val currentOnImageSize by rememberUpdatedState(onImageSize)
    if (probe != null) {
        SideEffect {
            probe.record(mediaUri, isMicroLayer = true, hasImage = micro != null)
            probe.recordFallback(mediaUri, hasImage = fallback != null)
        }
    }
    val drawSignal = nl.atlas.gallery.featuregrid.LocalPhotoDrawSignal.current
    Box(modifier) {
        val shown = fallback ?: micro
        if (shown != null) {
            // Once per tile instance when its picture first exists (not per recomposition).
            LaunchedEffect(shown) {
                startSteps.reached(StartStep.PICTURE)
                drawSignal?.drawn()
            }
            val image = remember(shown) { shown.asImageBitmap() }
            Image(image, contentDescription = if (copyOnly && !showSharp) media.name else null, contentScale = scale,
                modifier = Modifier.matchParentSize().photoDrawModifier(photoDraw, publicationEpoch, tile,
                    if (fallback != null) StartupTile.FALLBACK else StartupTile.MICRO,
                    if (fallback != null || microSource == null) 0
                    else if (microSource.tileId == tile?.id) microSource.generation else -1))
        }
        if (showSharp) {
            AsyncImage(model = request, contentDescription = media.name,
                contentScale = scale, modifier = Modifier.matchParentSize()
                    .photoDrawModifier(photoDraw, publicationEpoch, tile, StartupTile.SHARP) { sharpLoaded?.value == true },
                onState = { state ->
                    if (tile != null && state is AsyncImagePainter.State.Loading) tile.loading(StartupTile.SHARP)
                    sharpLoaded?.value = state is AsyncImagePainter.State.Success
                    probe?.record(mediaUri, isMicroLayer = false, hasImage = state.painter != null)
                    probe?.recordSharpOutcome(mediaUri, when (state) {
                        is AsyncImagePainter.State.Success -> nl.atlas.gallery.featuremedia.SharpOutcome.SUCCESS
                        is AsyncImagePainter.State.Error -> nl.atlas.gallery.featuremedia.SharpOutcome.FAILED
                        else -> nl.atlas.gallery.featuremedia.SharpOutcome.PENDING
                    })
                    if (state is AsyncImagePainter.State.Success) {
                        tile?.sharpSucceeded()
                        gridReadProbe?.invoke("visible", media.id, state.result.dataSource)
                        startSteps.reached(StartStep.PICTURE)
                        drawSignal?.drawn()
                        val image = state.result.image
                        if (image.width > 0 && image.height > 0) currentOnImageSize?.invoke(image.width, image.height)
                    }
                })
        } else if (probe != null) {
            SideEffect {
                probe.record(mediaUri, isMicroLayer = false, hasImage = false)
                probe.recordSharpOutcome(mediaUri, nl.atlas.gallery.featuremedia.SharpOutcome.PENDING)
            }
        }
    }
}

/**
 * The one image request behind every [MediaPreview], shared with the grid
 * prefetcher (#555) so a warmed tile hits the exact same memory-cache key.
 */
internal fun mediaPreviewRequest(
    context: android.content.Context, media: MediaRecord, pixels: Int,
    publicationEpoch: Long, forceFresh: Boolean = false, imageRevision: Long = 0L,
    mediaUri: String = media.uri,
    cacheKeyPrefix: String? = media.presentationCacheKeyPrefixOrNull(publicationEpoch, imageRevision, mediaUri)
): ImageRequest {
    // An unknown provider revision cannot justify reusing a URI-only decoded
    // bitmap. Never use thumbnail keys as authorization; the caller's published
    // inventory and permission barrier remain the source of truth.
    val cacheKey = if (pixels in 1..8192) cacheKeyPrefix?.let { it + pixels } else null
    return ImageRequest.Builder(context).data(mediaUri).size(pixels, pixels)
        .apply {
            if (cacheKey != null) {
                memoryCacheKey(cacheKey)
                diskCacheKey(cacheKey)
            } else {
                memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
                diskCachePolicy(coil3.request.CachePolicy.DISABLED)
            }
            // The external editor can update content before MediaStore's
            // generation catches up. Bypass disk on its first return.
            if (forceFresh) diskCachePolicy(coil3.request.CachePolicy.DISABLED)
            // #1229: Atlas's own sharp copy may serve the photo as the library knows it, nothing else.
            else if (cacheKey != null && imageRevision == 0L && mediaUri == media.uri)
                SharpThumbnails.copyFor(media, pixels)?.let { extras[SharpThumbnails.extra] = it }
        }
        .crossfade(false).build()
}

@Composable
private fun PeopleScreen(
    people: List<PersonEntry>, media: List<MediaRecord>,
    onImport: () -> Unit, onLink: () -> Unit,
    syncStatus: String, onSelect: (Long) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            Text("${people.size} named people", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onImport) { Icon(Icons.Filled.FileUpload, null); Text("Import once") }
                TextButton(onClick = onLink) { Icon(Icons.Filled.Sync, null); Text("Link live V4") }
            }
            Text(syncStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
        if (people.isEmpty()) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Bring your existing names into ATLAS", style = MaterialTheme.typography.titleLarge)
                Text("Export confirmed labels from Monochrome Studio V4 as CSV, then import that file here. This keeps V4 untouched.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onImport) { Text("Select V4 CSV") }
            }
        } else {
            val snapshot = rememberAsyncPeopleCovers(media, people)
            val covers = currentPeopleCoversOrNull(snapshot, media, people)
            val matched = covers?.accessibleCounts.orEmpty()
            Text(
                "Only photos accessible at their exported V4 paths appear in this gallery.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)
            )
            LazyColumn(contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(people, key = { it.id }) { person ->
                    val cover = covers?.coversByPersonId?.get(person.id)
                    val linked = matched[person.id] ?: 0
                    val unmatched = person.count - linked
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(Surface).clickable { onSelect(person.id) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).background(DeepBg),
                            contentAlignment = Alignment.Center) {
                            if (cover != null) MediaPreview(cover, Modifier.fillMaxSize(), ContentScale.Crop, 180)
                            else Icon(Icons.Filled.Person, null, tint = Mint)
                        }
                        Column {
                            Text(person.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (covers == null) "Matching confirmed photos locally…" else
                                    "${linked} accessible" +
                                        if (unmatched > 0) " · ${unmatched} unmatched" else " photos",
                                color = if (covers != null && unmatched > 0) Mint else MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityScreen(
    total: Int, people: Int, busy: Boolean, error: String?, refresh: () -> Unit,
    peopleTools: @Composable () -> Unit = {}
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)) {
        Text("On-device library", style = MaterialTheme.typography.titleLarge)
        Text("$total accessible media · $people imported people profiles", color = Mint)
        Text(if (busy) "Refreshing the gallery index…" else "Ready to browse",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
        Button(onClick = refresh) { Text("Refresh photos") }
        HorizontalDivider()
        HorizontalDivider()
        peopleTools()
    }
}
