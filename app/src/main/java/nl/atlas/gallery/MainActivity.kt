package nl.atlas.gallery

import nl.atlas.gallery.featurecreate.CollagePage
import nl.atlas.gallery.featurecreate.CreateEligibility
import nl.atlas.gallery.featurecreate.CreateKind
import nl.atlas.gallery.featurecreate.CreateSheet
import nl.atlas.gallery.featurecreate.GifPage
import nl.atlas.gallery.featurepersistence.PeopleSafBackupIO
import nl.atlas.gallery.featurepersistence.HiddenMedia
import nl.atlas.gallery.featurepersistence.HiddenMediaStore
import nl.atlas.gallery.featurepersistence.NativePeopleNamesPreview

import android.Manifest
import android.app.Activity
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
import androidx.compose.material.icons.outlined.GridView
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
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.memory.MemoryCache
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.MicroThumbnailWarmer
import nl.atlas.gallery.featuremedia.MicroThumbnailWarmScheduler
import nl.atlas.gallery.featuremedia.microWarmForCatalog
import nl.atlas.gallery.featuremedia.microWarmCharging
import nl.atlas.gallery.featuremedia.microThumbnailDiskKey
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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
import nl.atlas.gallery.featurealbums.FavouritesEmptyPage
import nl.atlas.gallery.featurealbums.FavouritesRoute
import nl.atlas.gallery.featurealbums.favouritesLandingMember
import nl.atlas.gallery.featurealbums.favouritesScope
import nl.atlas.gallery.featurealbums.isKnownFavourite
import nl.atlas.gallery.featurealbums.rememberFavouritesCollection
import nl.atlas.gallery.featurealbums.rememberFavouritesEmpty
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasFoldWhenScrolled
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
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
import nl.atlas.gallery.featuregrid.AtlasFeatureGrid
import nl.atlas.gallery.featuregrid.awaitReadyUnlessUserDrags
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featuregrid.TimelineDisplayedSlots
import nl.atlas.gallery.featuregrid.TimelineMedia
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featuregrid.buildGridTimelineIndex
import nl.atlas.gallery.featuregrid.AtlasRatioGallery
import nl.atlas.gallery.featuregrid.isDayStop
import nl.atlas.gallery.featuregrid.GalleryZoomStop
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
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import nl.atlas.gallery.featureorganization.SelectionRotationState
import nl.atlas.gallery.featureorganization.MAX_BATCH_SHARE_ITEMS
import nl.atlas.gallery.featureorganization.MAX_BATCH_TRASH_ITEMS
import nl.atlas.gallery.featureorganization.resolveBatchSelection
import nl.atlas.gallery.featuregrid.RatioLayout
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleActionAvailability
import nl.atlas.gallery.featurepeopleui.LocalReviewDisplay
import nl.atlas.gallery.featurepeopleui.ReviewDisplay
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
import nl.atlas.gallery.featuresearch.scene.SceneSearchEffects
import nl.atlas.gallery.featuresearch.scene.SceneSearchState
import nl.atlas.gallery.featuresearch.scene.rememberSceneSearchHost
import nl.atlas.gallery.featuresearch.visual.AppFindSimilarPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarRoute
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.featuresearch.visual.FindSimilarStep
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.featuresearch.SearchStartSummary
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

/** Scope version travels with every grid, filmstrip, viewer and People preview. */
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
 * PERF-A1A debug-only witness. A drawWithContent after drawContent marks a
 * nonempty, grant-correct Photos grid in the Choreographer frame; Window
 * FrameMetrics confirms that *same vsync* completed on the renderer. Neither
 * composition, withFrameNanos nor an Activity launch is treated as a frame.
 * FrameMetrics vsync and System.nanoTime share a monotonic domain; map its
 * completion into elapsedRealtime at callback time for the process origin.
 * No media identifiers or filenames are observed or logged.
 */
internal class PerfA1FrameProbe(
    private val window: android.view.Window,
    private val debugWitness: Boolean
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
    fun noteDraw(cached: Boolean) {
        if (reported || stopped || closed || !photosActive || (mode == "cold" && !cached)) return
        eligibleDraws++
        if (cached) cachedDraws++
        val vsync = currentFrameVsyncNs
        if (vsync > 0L && !witnessedFrames.containsKey(vsync)) {
            if (cached && !cachedDrawLogged) {
                cachedDrawLogged = true
                if (debugWitness) Log.i("ATLAS_PERF_A1",
                    "event=cached_draw pid=${android.os.Process.myPid()}")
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
    fun refreshed() {
        if (debugWitness && !refreshReported) {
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
    private var externalEntry by mutableStateOf<ExternalEntry>(ExternalEntry.Library)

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

    override fun onStart() {
        super.onStart()
        perfA1Probe?.onStarted()
    }

    override fun onStop() {
        perfA1Probe?.onStopped()
        super.onStop()
    }

    override fun onDestroy() {
        perfA1Probe?.close()
        perfA1Probe = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pickSession = savedInstanceState?.getInt(PICK_SESSION_KEY, 0) ?: 0
        pendingShortcut = AlbumShortcuts.routeFrom(intent)
        if (!acceptExternalIntent(intent)) return
        // Local numeric measurements in all builds; logs only for synthetic CI.
        // Release builds and normal debug sessions never install a listener.
        val debugWitness = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
            (android.os.Build.HARDWARE in setOf("ranchu", "goldfish") ||
                android.os.Build.FINGERPRINT.contains("emulator")) &&
            File(noBackupFilesDir, "atlas-perf-a1-enabled").isFile
        perfA1Probe = PerfA1FrameProbe(window, debugWitness)
        applyAtlasSystemBars(window, resources.configuration.isNightMode())
        // FLOW-6 (#1938): before the first frame, so the first video never relayouts the window.
        prepareViewerVideoWindow(window)
        android.os.Trace.beginSection("atlas_activity_content")
        try {
            setContent {
                val entry = externalEntry
                if (entry.opensExternalViewer()) {
                    // Open with / camera review: one item, no catalogue, no scan,
                    // no permission prompt. Back finishes straight to the caller.
                    ExternalViewerHost(entry, onClose = ::finish)
                    return@setContent
                }
                val galleryVm: GalleryViewModel = viewModel()
                val inventory by galleryVm.publishedInventory.collectAsIdentityState()
            CompositionLocalProvider(LocalGalleryPublicationEpoch provides inventory.epoch,
                LocalUserEdits provides (application as AtlasApplication).userEdits) {
                val dark = isSystemInDarkTheme()
                AtlasSystemBarIcons(dark)
                AtlasGalleryTheme(dark = dark) {
                    // Root background + readable content colour for EVERY route,
                    // including full-screen ones drawn outside the Scaffold
                    // (viewer, cover chooser, Declutter, loading text).
                    Surface(Modifier.fillMaxSize().testTagsAsResourceIdWhenDebuggable(this@MainActivity), color = DeepBg,
                        contentColor = MaterialTheme.colorScheme.onBackground) {
                        if (entry is ExternalEntry.Pick) {
                            // GET_CONTENT / PICK: the grid in pick mode, nothing else
                            // of the library; the result is answered exactly once.
                            val session = pickSession
                            key(session) {
                                ExternalPickerHost(entry, session, galleryVm, onFinish = ::answerPick)
                            }
                        } else {
                            AtlasApp(galleryVm)
                        }
                    }
                }
            }
        }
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
        val entry = ExternalIntentReader.entry(intent)
        showWhenLockedApplied = ExternalIntentParser.showWhenLocked(entry)
        setShowWhenLocked(showWhenLockedApplied)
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
    return when {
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
    media: List<MediaRecord>, sort: MediaSort, seed: Long
): MediaSortSnapshot? {
    val result by produceState<MediaSortSnapshot?>(
        initialValue = null, key1 = CatalogSourceKey(media), key2 = sort, key3 = seed
    ) {
        value = null
        value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            MediaSortSnapshot(media, sort, seed,
                sortMedia(media, sort, seed,
                    cancellationCheckpoint = { worker.ensureActive() }))
        }
    }
    return result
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
    val result by produceState<HiddenAlbumFilterSnapshot?>(
        initialValue = null, key1 = CatalogSourceKey(source), key2 = hidden
    ) {
        value = null
        value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            val filtered = HiddenAlbums.filterPhotos(source, hidden) { worker.ensureActive() }
            HiddenAlbumFilterSnapshot(source, hidden, filtered) { worker.ensureActive() }
        }
    }
    return result?.takeIf { it.matches(source, hidden) }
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
    val result by produceState<OrderedVisiblePhotosSnapshot?>(
        initialValue = null, key1 = projection, key2 = CatalogSourceKey(sorted)
    ) {
        value = null
        value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            OrderedVisiblePhotosSnapshot(projection, sorted,
                projection.orderedPhotos(sorted) { worker.ensureActive() })
        }
    }
    return result?.takeIf { it.projection === projection && it.sorted === sorted }?.photos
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
    discovery: PeopleDiscoveryBinding,
    discoveryHost: PeopleDiscoveryHost,
    searchGrant: String?,
    published: GalleryPublishedInventory
): LivingAlbumsWiring {
    var draftKeys by remember { mutableStateOf(emptySet<String>()) }
    var retry by remember { mutableStateOf(0) }
    val summary = discovery.status?.people
    val epoch = discovery.status?.displayEpoch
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

private class InsightsHolder(val source: List<MediaRecord>, val insights: LibraryInsights)

/** Explicit scope prevents a same-named folder on another volume from leaking into Albums. */
private class RoutedAlbumSnapshot(
    val source: List<MediaRecord>, val route: AlbumRoute, val selected: List<MediaRecord>
)

@Composable
private fun rememberAsyncRoutedAlbumSelection(
    library: List<MediaRecord>, openRoute: AlbumRoute?,
    /** ORG-2: members of the open list album (null while it resolves or for a folder). */
    listMembers: Set<MediaKey>? = null,
    /** FAV-1 (#1189): what Pictures shows (null while pending). Favourites follows its hidden albums. */
    picturesShown: List<MediaRecord>? = null
): RoutedAlbumSnapshot? {
    val favourites = openRoute?.volumeName == FavouritesRoute.VOLUME
    val source = if (favourites) picturesShown.orEmpty() else library
    val route = openRoute.takeUnless { favourites && picturesShown == null }
    var completed by remember {
        mutableStateOf<RoutedAlbumSnapshot?>(null, referentialEqualityPolicy())
    }
    LaunchedEffect(CatalogSourceKey(source), route, listMembers) {
        completed = null
        val isList = route?.volumeName == COLLECTION_ROUTE_VOLUME
        if (route != null && (!isList || listMembers != null)) {
            val job = currentCoroutineContext()
            val selected = withContext(Dispatchers.Default) {
                source.filterIndexed { index, item ->
                    if ((index and 511) == 0) job.ensureActive()
                    if (isList) MediaKey(item.volumeName, item.id) in listMembers!! &&
                        route.mediaFilter.accepts(item)
                    else matchesAlbumRoute(item, route)
                }.also { job.ensureActive() }
            }
            job.ensureActive()
            completed = RoutedAlbumSnapshot(source, route, selected)
        }
    }
    return completed?.takeIf { it.source === source && it.route == route }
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
    LaunchedEffect(CatalogSourceKey(source), sort, mediaFilter,
        accessEpoch, enabled, retryEpoch, coverRevision, customOrderRevision) {
        failureState?.value = false
        val reusable = completed?.takeIf {
            currentAlbumProjectionOrNull(it, source, sort, mediaFilter,
                coverRevision = coverRevision, accessEpoch = accessEpoch,
                customOrderRevision = customOrderRevision) != null
        }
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
    return completed?.takeIf { enabled &&
        currentAlbumProjectionOrNull(it, source, sort, mediaFilter,
            coverRevision = coverRevision, accessEpoch = accessEpoch,
            customOrderRevision = customOrderRevision) != null
    }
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
private fun NavRosterReset(vm: GalleryViewModel, peopleGeneration: Any?) {
    val seen = remember { arrayOfNulls<Any>(1) }
    LaunchedEffect(peopleGeneration) {
        if (seen[0] != null && seen[0] != peopleGeneration) {
            vm.settleNav()
            vm.navBase.value = vm.navBase.value.mapEntries { it.copy(personFilter = null) }
        }
        seen[0] = peopleGeneration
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

@Composable
private fun AtlasApp(vm: GalleryViewModel = viewModel()) {
    val context = LocalContext.current
    // VIDEO-AUTO (#1652): read per activation, so a Settings change applies to the next video.
    val viewerVideoAutoplay = remember(context) { ViewerVideoAutoplay.fromPrefs(context) }
    val perfA1Probe = (context as? MainActivity)?.perfA1Probe
    // The source list and successful grant epoch MUST be collected together.
    // Collecting two StateFlows separately can expose an obsolete album for
    // a frame after the grant-completion signal arrives ahead of its list.
    val publishedGallery by vm.publishedInventory.collectAsIdentityState()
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
    var pendingScopedGrant by remember { mutableStateOf<GalleryMediaGrant?>(null) }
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
    var hiddenKeys by remember { mutableStateOf<Set<String>?>(vm.hiddenLive.keys.value) }
    // Read alongside the cached catalogue (GalleryViewModel), so a cold start's
    // cached first frame is not held back by a separate Hidden read.
    val prefetchedHidden by vm.hiddenPrefetch.collectAsState()
    LaunchedEffect(prefetchedHidden) {
        val prefetched = prefetchedHidden
        if (hiddenKeys == null && prefetched != null) hiddenKeys = prefetched
    }
    LaunchedEffect(hiddenStore) {
        var attempt = 0
        while (hiddenKeys == null) {
            val read = withContext(Dispatchers.IO) { hiddenStore.readOrNull() }
            vm.hiddenLive.seedFromDisk(read)
            if (hiddenKeys == null) hiddenKeys = vm.hiddenLive.keys.value
            if (hiddenKeys == null) {
                if (attempt++ == 0) Toast.makeText(context,
                    "Couldn't load hidden items. Try again.", Toast.LENGTH_SHORT).show()
                delay(2_000L)
            }
        }
    }
    // This is the ONLY catalogue every ordinary surface derives from (timeline,
    // albums, all search, People covers, Stories, Photo DNA, Declutter), so the
    // one shared filter is applied exactly here. Identity is preserved when
    // nothing is hidden (callers compare catalogue references).
    val media = remember(CatalogSourceKey(allMedia), hiddenKeys, prefetchedHidden) {
        val hidden = hiddenKeys ?: prefetchedHidden
        if (hidden == null) emptyList() else HiddenMedia.visible(allMedia, hidden)
    }
    if (perfA1Probe != null) {
        // Hidden readiness can arrive after the fresh inventory publication. Recheck
        // when visible rows appear without a new inventory epoch or grant.
        LaunchedEffect(publishedGallery.epoch, publishedGallery.fromCache, grants, media.isNotEmpty()) {
            if (!publishedGallery.fromCache && media.isNotEmpty() &&
                publishedGallery.showable(grants)) {
                perfA1Probe.refreshed()
            }
        }
    }
    // #555: ATLAS keeps its own micro thumbnails only under full media access
    // (they are deleted otherwise), and fills them newest-first in the
    // background for the current authorized catalogue, never a cached one.
    LaunchedEffect(publishedGallery.epoch, grants) {
        MicroThumbnails.applyGrant(grants.images, grants.videos, grants.selected)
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
                charging = microWarmCharging(context),
                isMissing = { item ->
                    microThumbnailDiskKey(item)?.let { !store.contains(it) } ?: false
                },
                authorized = authorized,
                warm = { limit ->
                    MicroThumbnailWarmer.warm(context.contentResolver, media,
                        limit = limit, gate = authorized)
                },
                deferRemainder = { MicroThumbnailWarmScheduler.enqueue(context) },
                cancelDeferred = { MicroThumbnailWarmScheduler.cancel(context) }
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
    // Only monotonic start ticks are retained, never query text or identities.
    var peopleTabStartNs by remember { mutableLongStateOf(0L) }
    var searchTabStartNs by remember { mutableLongStateOf(0L) }
    var statusOpen by navFlags.statusOpen
    var settingsOpen by navFlags.settingsOpen
    var gesturesOpen by rememberSaveable { mutableStateOf(false) }
    val tipSession = rememberGestureTipSession()
    fun completeGesture(kind: GestureTips.Kind) = tipSession.complete(kind)
    LaunchedEffect(settingsOpen) { if (!settingsOpen) gesturesOpen = false }
    BackHandler(enabled = statusOpen) { statusOpen = false }
    // INSIGHT-1 (#587): Library insights opens over Settings; Back returns to Settings.
    var insightsOpen by navFlags.insightsOpen
    // A row's grid was opened from Insights: Back returns there, scroll position kept.
    var insightsReturn by navFlags.insightsReturn
    var insightsSortBefore by rememberSaveable { mutableStateOf<String?>(null) }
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
    var photoDnaVerifying by remember { mutableStateOf(false) }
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
    var albumOrderRevision by remember { mutableLongStateOf(0L) }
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
    var trashOwnBar by remember { mutableStateOf(false) }
    val trashSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    // The viewer's result host is created later; Undo from the viewer reports there.
    val viewerAlbumResultsHolder = remember { mutableStateOf<SelectionResultMessages?>(null) }
    // ROT-1 (#1192): a recreated Activity (rotation) reopens the viewer it had, only on
    // the grant that opened it and, after a library change, while its photo still exists.
    // Nothing is restored after process death.
    val restoredViewer = remember(vm) {
        val route = vm.rotation.restorableViewer(
            grants, publishedGallery.epoch, publishedGallery.showable(grants)) { uri ->
            publishedGallery.items.any { it.uri == uri }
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
    // #568 selection More: which picker is open, and a move waiting for consent.
    var albumPicker by remember { mutableStateOf<AlbumTransferMode?>(null) }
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
    var pendingMove by remember {
        mutableStateOf<AlbumTransferPlan?>(null, referentialEqualityPolicy())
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
    var originalProportions by rememberSaveable { mutableStateOf(false) }
    val albumFailed = remember { mutableStateOf(false) }
    var albumRetryEpoch by remember { mutableIntStateOf(0) }
    var timelineEnabled by rememberSaveable { mutableStateOf(true) }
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
    val ratioListState = rememberLazyListState()
    var ratioCatalog by remember {
        mutableStateOf<List<MediaRecord>?>(null, referentialEqualityPolicy())
    }
    var ratioLayout by remember { mutableStateOf<RatioLayout?>(null, referentialEqualityPolicy()) }
    var ratioEpoch by remember { mutableLongStateOf(-1L) }
    // #1836: the mounted original-ratio rows have a layout to draw (reset when they leave).
    var ratioArrived by remember { mutableStateOf(false) }
    LaunchedEffect(originalProportions) { if (!originalProportions) ratioArrived = false }
    var pendingRatioAnchor by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var pendingRatioReturn by remember {
        mutableStateOf<PendingViewerReturn?>(null, referentialEqualityPolicy())
    }
    // G zoom ladder: a pinch in from original rows enters the timeline at the
    // adjacent large stop once; it is cleared after the timeline adopted it so
    // a later remount restores the user's own remembered density instead.
    var timelineEntryDensity by remember { mutableStateOf<GridDensity?>(null) }
    // Return from original rows to the layout the user entered from.
    var ratioReturnToTimeline by remember { mutableStateOf(true) }
    // BRAND-L8 (#661): which real-shape day stop Pictures shows (ORIGINAL, LARGE, MEDIUM).
    var ratioDayStop by rememberSaveable { mutableStateOf(GalleryZoomStop.ORIGINAL) }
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
    var batchOperating by remember { mutableStateOf(false) }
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
    val catalogSort = rememberAsyncSortedCatalog(media, pageSorts.pictures, pageSorts.seed)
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
    val storyDeck = rememberStoryDeck(curationRecords, storyTokens, enabled = tab == 1)
    // The open slideshow lives above the viewer route (#444): Back from a
    // photo opened in a story returns to that story at the same moment, and
    // it is saved across rotation and process death (#451).
    val storyPlayback = rememberStoryPlaybackState(storyDeck)
    // #457: Stories closed by any route never resumes a pending restore later.
    ClearStoryPlaybackWhenHidden(shown = tab == 1 && storiesOpen, playback = storyPlayback)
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
    val discovery = discoveryRaw.gatedForHidden(peopleHiddenGeneration)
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
    val favourites = rememberFavouritesCollection(curationSource, publishedGallery.epoch, albumRetryEpoch,
        enabled = collectionProjectionActive, scope = favouritesScope(grants, hiddenKeys, hiddenAlbums))
    val roster = discovery.status?.people
    var nativeProjection by remember(grants, hiddenKeys) {
        mutableStateOf<NativePeopleCollectionProjection?>(null,
            referentialEqualityPolicy())
    }
    var nativeFailed by remember { mutableStateOf(false) }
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
    val reviewDisplay = remember(discoveryHost, collectionsGrant, grants, hiddenKeys, hiddenAlbums) {
        ReviewDisplay(discoveryHost::scopeCurrent)
    }
    val previousFrame = peopleDisplay.held(grants, hiddenKeys, hiddenAlbums,
        discoveryHost::retainsPeopleDisplay)
    // Hidden keys are reapplied asynchronously on every publication. Bridge
    // only that pending read, never an authoritative empty or removed person.
    val shownRoster = roster ?: previousFrame?.roster?.takeIf {
        discovery.status?.peoplePending != false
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
    val diagnosticPeople = discovery.status?.ui
    LaunchedEffect(diagnosticPeople?.phase, diagnosticPeople?.processed,
        diagnosticPeople?.eligible) {
        if (diagnosticPeople != null) {
            AtlasDiagnosticsRing.people(diagnosticPeople.phase.name,
                diagnosticPeople.processed, diagnosticPeople.eligible)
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
    var visualIndexOpen by remember { mutableStateOf(false) }
    var provenanceDetailsOpen by remember { mutableStateOf(false) }
    var peopleNumbersOpen by navFlags.peopleNumbersOpen
    // A retained ViewModel owns the person route across Activity rotation.
    // Its key and name never enter saved instance state; process death drops it.
    var nativePersonAlbum by navFlags.nativePersonAlbum
    // An old render must NEVER expose the words or Person IDs of another grant or People list.
    val searchTab = rememberSearchTabSession(vm.rotation, selectionGrantBits.takeIf { access }, peopleGeneration)
    val searchFacets = searchTab.facets
    val latestSearchGrant = rememberUpdatedState(searchGrant)
    // The speed test outlives the frame that started it: it reads these live.
    val latestMedia = rememberUpdatedState(media)
    val latestGrants = rememberUpdatedState(grants)
    val latestDiscoveryStatus = rememberUpdatedState(discovery.status)
    // Search by face (VS-F2b, #468): in memory only, scoped to the live face
    // epoch AND the current gallery grant (read at every port call).
    var faceStep by navFlags.faceStep
    // The viewer list and photo "Find this person" started from; Back returns there.
    var faceOrigin by navFlags.faceOrigin
    val faceHostVersion by discoveryHost.changes.collectAsState()
    // ROT-1b (#1944): the ports and sessions live in the ViewModel (SearchRetention.kt),
    // so a running search and its results outlive a rotation.
    val retainedSearch = remember(vm, discoveryHost) { vm.retainedSearch(discoveryHost) }
    val facePort = retainedSearch.facePort
    val faceSession = retainedSearch.face
    val faceState by faceSession.state.collectAsState()
    val faceResults = (faceState as? FaceSearchState.Results)
        ?.takeIf { faceStep == FaceSearchStep.Results }
    // A revoke or a new grant drops results at once; a newer library updates them.
    SearchRetentionFence(vm, retainedSearch, grants, publishedGallery, searchGrant, faceHostVersion)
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
    val sceneHost = rememberSceneSearchHost(context, facePort) { visualSearchSource(discoveryHost, it) }
    val sceneState by sceneHost.session.state.collectAsState()
    var sceneSubmits by remember { mutableIntStateOf(0) }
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
    var personEntryStartNs by remember { mutableLongStateOf(0L) }
    var personBwFolderOnly by remember(peopleGeneration) { mutableStateOf(false) }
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
            publishedGallery.items.any { it.uri == uri }
        }
    }
    var detailsLayers by remember { mutableStateOf(restoredDetails?.layers ?: emptyList()) }
    var viewerDetailsOpen by remember { mutableStateOf(restoredDetails?.detailsOpen == true) }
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
    val peopleOptedInForSweep = remember(faceHostVersion) { discoveryHost.hasSavedScanOptIn() }
    val publishedAvatarEpoch = remember(faceHostVersion, searchGrant, discovery.status?.displayEpoch) {
        discoveryHost.publishedAvatarEpoch(searchGrant)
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
    var createSheetUris by remember { mutableStateOf<List<String>?>(null) }
    var createKind by rememberSaveable { mutableStateOf<String?>(null) }
    var createUris by rememberSaveable { mutableStateOf<String?>(null) }
    // "Free up space" opens Storage over the page; Back from Settings returns to it.
    var createStorageDetour by rememberSaveable { mutableStateOf(false) }
    // Keeps the Create page's own state (photo order, layout, speed) while it is left
    // for the Free up space detour, so returning shows the same arrangement.
    val createPageState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var viewerReturnStartNs by remember { mutableLongStateOf(0L) }
    // USAGE-0 (#173): which screen ID is showing. Dwell seconds per ID only; the tracker
    // stops while the app is in the background. Nothing here is recorded unless the opt-in is on.
    val usageScreen = when {
        settingsOpen -> UsageScreen.D17
        viewerUri != null -> UsageScreen.D2
        storiesOpen -> UsageScreen.D15
        photoDnaOpen -> UsageScreen.D18
        personFilter != null -> UsageScreen.D8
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
    LaunchedEffect(tab, peopleTabStartNs, searchTabStartNs, settingsOpen, viewerUri) {
        if (!settingsOpen && viewerUri == null) {
            val started = when (tab) {
                2 -> peopleTabStartNs
                3 -> searchTabStartNs
                else -> 0L
            }
            if (started > 0L) {
                withFrameNanos { }
                PerformanceSession.recordActionElapsedNs(if (tab == 2) 9 else 11, started)
                if (tab == 2) peopleTabStartNs = 0L else searchTabStartNs = 0L
            }
        }
    }
    LaunchedEffect(personFilter, personEntryStartNs, viewerUri) {
        val started = personEntryStartNs
        if (personFilter != null && viewerUri == null && started > 0L) {
            withFrameNanos { }
            PerformanceSession.recordActionElapsedNs(10, started)
            personEntryStartNs = 0L
        }
    }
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
    var viewerReturnScopeAtOpen by remember { mutableStateOf<String?>(null) }
    // VIEW-R2 (#2241): the photo that was tapped, unlike one swiped to, was on screen.
    val viewerOpenedUri = remember { arrayOfNulls<String>(1) }
    // ROT-1: keep the open viewer route in the Activity-retained ViewModel.
    SideEffect {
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
    // #23 ephemeral, grant-scoped visual handoff only. No thumbnail bitmap or URI
    // survives a route close, permission transition or Activity recreation.
    var sharedPhotoOrigin by remember { mutableStateOf<SharedPhotoOrigin?>(null) }
    var lastSettledViewerUri by remember { mutableStateOf<String?>(null) }
    var viewerExitShared by remember { mutableStateOf(false) }
    var returnPreparation by remember(viewerUri) { mutableStateOf<MeasuredViewerReturn?>(null) }
    var returnCommitted by remember(viewerUri) { mutableStateOf(false) }
    var measuredReturnOrigin by remember(viewerUri) { mutableStateOf<SharedPhotoOrigin?>(null) }
    var committedGestureFrame by remember(viewerUri) { mutableStateOf<Pair<String, androidx.compose.ui.geometry.Rect?>?>(null) }
    var pendingViewerReturn by remember {
        mutableStateOf<PendingViewerReturn?>(null, referentialEqualityPolicy())
    }
    // VIEW-R1 (review on #1840): a return into a native person album's own grid.
    var nativePersonReturn by remember { mutableStateOf<NativePersonViewerReturn?>(null) }
    val selectionResults = rememberSaveable(saver = SelectionResultMessages.Saver) { SelectionResultMessages() }
    SearchEndedMessage(vm.rotation, selectionResults)
    UserEditFeedbackBinding(selectionResults)
    // Transient SAF consent only; neither URI nor intent is persisted.
    var peopleCsvReview by remember { mutableStateOf(PeopleCsvReviewState()) }
    // #62: no SAF URI, person names or review payload survives process death.
    val peopleNamesIO = remember(context) { PeopleSafBackupIO(context.contentResolver) }
    var confirmNamesExport by remember { mutableStateOf(false) }
    var pendingNamesImport by remember {
        mutableStateOf<Pair<Uri, NativePeopleNamesPreview>?>(null)
    }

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
    var trashPreflightPending by remember { mutableStateOf(false) }
    var declutterTrashError by remember { mutableStateOf<String?>(null) }
    // The owner deck and exact submitted rows survive until the OS result.
    // A forced exit never transfers that result to a new review.
    var pendingDeclutterTrash by remember {
        mutableStateOf<DeclutterTrashOwner?>(null, referentialEqualityPolicy())
    }
    var completedDeclutterBatch by remember { mutableStateOf<List<MediaRecord>?>(null) }
    val atlasScope = rememberCoroutineScope()
    // HABIT-1: one host clock pulse keeps relative-date labels current (RelativeDayClock.kt).
    val relativeDayRevision = rememberRelativeDayRevision(context)
    // TIDY-1C (#944): filing the current deck card into a folder (Move or Copy).
    val declutterFiling = rememberDeclutterFilingFlow(atlasScope, vm::refresh) { declutterFolder != null }
    // ORG-2 (#1568): albums are lists in the ledger; folders stay files. The
    // snapshot is fenced to the publication on screen before any record is shown.
    val collectionsSnapshot by vm.collections.snapshot.collectAsState()
    val storedListAlbums = remember(collectionsSnapshot) { albumEntries(collectionsSnapshot) }
    // ORG-LIVE (#1788): living albums fill themselves from their rule (Search's engine).
    val living = rememberLivingAlbumsWiring(vm, storedListAlbums, discovery, discoveryHost, searchGrant, publishedGallery)
    val listAlbums = living.albums
    val livingNameOf = living.nameOf
    val currentListAlbums = remember(listAlbums, collectionsSnapshot, publishedGallery) {
        if (collectionsSnapshot?.takeIfFor(publishedGallery) != null) listAlbums else emptyList()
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
    val photosGridState = rememberLazyGridState()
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
            Toast.makeText(context, "Moved selected items to Android Trash",
                Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(context, "Trash canceled · your photos are unchanged",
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
    var insightsResult by remember { mutableStateOf<InsightsHolder?>(null, referentialEqualityPolicy()) }
    var insightsFailed by remember { mutableStateOf(false) }
    var insightsRetry by remember { mutableIntStateOf(0) }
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
    val albumSelection = rememberAsyncRoutedAlbumSelection(sorted, albumRoute, openListAlbum?.memberKeys, photosShown)
    // Legacy saved folder without a volume is intentionally not selected:
    // guessing a primary volume can expose a different removable volume.
    // SORT-1S (#177): an album or folder keeps an order of its own once it has one (PageSort.kt).
    val albumOrder = pageSorts.album(albumRoute, insightsReturn)
    /** The order of the grid on screen: the open album's, or Pictures'. */
    val sort = albumOrder?.shownSort ?: pageSorts.pictures
    val selectedAlbum = if (albumOrder == null) albumSelection?.selected else albumOrder.orderAlbum(albumSelection?.selected)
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
    val nativeSearchPeople = remember(discovery.status?.people, discovery.status?.displayEpoch) {
        val status = discovery.status
        val summary = status?.people
        peopleHomeAlbumsForGrant(summary, status?.displayEpoch, summary?.sourceGeneration)
            .map { entry ->
                val cover = summary?.people?.get(entry.person)?.coverFaceUid
                    ?.let { uid -> runCatching { NativeFaceObservationId(uid) }.getOrNull() }
                SearchPerson(entry.person.value, entry.name) to cover
            }
    }
    val namedSearchPeople = remember(nativeSearchPeople) { nativeSearchPeople.map { it.first } }
    val searchPeopleCounts = remember(discovery.status?.people, discovery.status?.displayEpoch) {
        discovery.status?.people?.people?.mapKeys { it.key.value }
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
        searchFacets.nativePersonKeys, discovery.status?.people)
    // This cached grant-scoped summary is populated off the Compose path below.
    val searchQuickSummary = rememberLastLoaded(searchTab.access to hiddenKeys, rememberSearchStartSummary(
        media, curationSource, publishedGallery.epoch.toString(), searchGrant != null))
    val searchSource = searchFacets.searchedLibrary(sorted, photosShown)
    val searchSnapshot = rememberAsyncFacetedSearch(searchSource.orEmpty(), people, searchFacets,
        permissionEpoch = publishedGallery.epoch.toString(), active = searchActive && searchSource != null,
        nativePersonUris = nativeSearchUris,
        largestFileFloorBytes = searchQuickSummary?.largestFileFloorBytes)
    val sceneResults = (sceneState as? SceneSearchState.Results)
        ?.takeIf { tab == 3 && it.query == searchFacets.text.trim() }
    SceneSearchEffects(sceneHost, sceneSubmits, tab == 3 && personFilter == null, searchFacets,
        searchSource.orEmpty(), people, publishedGallery.epoch.toString(),
        nativeSearchUris.takeIf { searchSource != null })
    val searchResults = rememberSearchTabResults(searchActive, searchFacets to searchTab.access,
        pageSorts.search(searchTab.searchId).orderSearch(searchSnapshot?.results.takeUnless { sortPending },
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
        "$overviewRoute:${navigation.depth}:${navigation.current.page}:$trashOpen:${storyPlayback.route?.storyKey}",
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
    val scopedPeople = rememberScopedNamedPeople(discoveryHost, searchGrant, namedSearchPeople, discovery.status)
    // FIND-1 (#180): the page's photos, its words, chips and described scenes in one value.
    val pageSearch = rememberPageSearch(overviewSearch, scopedActive, overviewBase, sorted, people,
        publishedGallery.epoch, searchGrant, scopedPeople, discovery.status?.people, discoveryHost) {
        // The one on screen; the others are not laid out, and open at their top.
        listOf(timelineGridState, photosGridState, personGridState).forEach { it.requestScrollToItem(0) }
        ratioListState.requestScrollToItem(0)
    }
    val scopedVisible = pageSearch.shown
    val scopedPending = pageSearch.pending
    val browsingPending = sortPending || albumSelectionPending || scopedPending || personAlbumPending
    val visible = when {
        // Face search results are the viewer's list while that route is open.
        faceStep == FaceSearchStep.Results -> faceResults?.let { resultsShown ?: it.records }.orEmpty()
        similarStep == FindSimilarStep.Results -> similarResults?.let { resultsShown ?: it.records }.orEmpty()
        else -> scopedVisible
    }
    // VIEW-R1: stable route/scope identity, intentionally without publication epoch
    // or list identity. A fresh catalogue within this same scope stays eligible.
    val viewerReturnScope =
        "$overviewRoute|$albumRoute|${overviewSearch.query}|${overviewSearch.scope}|${overviewSearch.facets}|$searchFacets"
    // ROT-1 restored viewer: its scope is the recreated screen's scope.
    LaunchedEffect(Unit) {
        if (viewerUri != null && viewerReturnScopeAtOpen == null) viewerReturnScopeAtOpen = viewerReturnScope
    }
    fun viewerReturnGrantLive(live: GalleryMediaGrant): Boolean = live == grants &&
        publishedGallery.matchesGrantedScope(live) &&
        publishedGallery.satisfies(awaitingScopedRefresh) &&
        (pendingScopedGrant == null || pendingScopedGrant == live)
    // A6 measures publication-to-next-Compose-frame, not MediaStore scan time.
    LaunchedEffect(publishedGallery.epoch, publishedGallery.fromCache) {
        if (grants.hasAny && publishedGallery.epoch >= 0L &&
            !publishedGallery.fromCache && visible.isNotEmpty()) {
            val started = android.os.SystemClock.elapsedRealtimeNanos()
            withFrameNanos { }
            PerformanceSession.recordActionElapsedNs(6, started)
        }
    }
    // Observe frames only while a grid is actively scrolling. No idle frame
    // polling, URI retention, or per-frame Compose state/recomposition.
    val scrollView = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(scrollView, tab, personFilter, viewerUri, settingsOpen,
        originalProportions, timelineEnabled, albumRoute) {
        if (settingsOpen || viewerUri != null || !grants.hasAny ||
            (tab != 0 && tab != 3 && personFilter == null)) return@LaunchedEffect
        snapshotFlow {
            when {
                personFilter != null -> personGridState.isScrollInProgress
                tab == 3 -> searchGridState.isScrollInProgress
                originalProportions -> ratioListState.isScrollInProgress
                timelineEnabled -> timelineGridState.isScrollInProgress
                else -> photosGridState.isScrollInProgress
            }
        }.collectLatest { scrolling ->
            if (!scrolling) return@collectLatest
            // PERF-FLING-2 (#2158): each interval is judged against the app's own
            // vsync period (frame timelines), not the panel's top rate; the
            // scroll's blocking GC and named frame-path parts are kept too.
            val usageAction = usageScrollAction(tab, personFilter != null, album != null)
            val counter = nl.atlas.gallery.featureperf.GridScrollFrameCounter({ scrollView.display }) { frameMs, budgetMs ->
                // Usage counts only the grid actually scrolled (#119: A2 Pictures, A10 person).
                PerformanceSession.recordGridFrame(frameMs, budgetMs,
                    usageA2 = usageAction == UsageAction.A2, person = usageAction == UsageAction.A10)
                if (usageAction == UsageAction.A10) {
                    UsageRecorder.scrollFrame(10, frameMs, gridFrameOverBudget(frameMs, budgetMs))
                }
            }
            android.os.Trace.beginSection("atlas_grid_scroll")
            try {
                counter.start()
                kotlinx.coroutines.awaitCancellation()
            } finally {
                PerformanceSession.recordGridScrollCost(counter.stop())
                android.os.Trace.endSection()
                PerformanceSession.scrollEnded()
            }
        }
    }
    // Revoke/reselect invalidates the ratio index synchronously by identity
    // before any previous image positions can be reused in a different scope.
    // A selection never survives a new tab, album, layout or lost access: the
    // user selects again rather than acting on items from another scope. A
    // library reload of the same view keeps it (Samsung GRID:S4): the URIs
    // still in the newly published list stay selected, the rest drop out.
    LaunchedEffect(CatalogSourceKey(visible), publishedGallery.epoch, tab,
        originalProportions, timelineEnabled, personFilter, albumRoute,
        pendingSelectionRestore, grants, busy, sortPending, albumSelectionPending,
        scopedPending, searchPending, personAlbumPending, personPageShown == null, selectionHere) {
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
    LaunchedEffect(CatalogSourceKey(visible), publishedGallery.epoch) {
        if (ratioCatalog !== visible || ratioEpoch != publishedGallery.epoch) {
            ratioLayout = null
            ratioCatalog = null
            ratioEpoch = -1L
            pendingRatioAnchor = null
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
        accessEpoch = publishedGallery.epoch, enabled = albumPicker != null || declutterFolder != null,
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
        // VIEW-R2 (#2241): as on the timeline, only seek when the photo the user
        // ended on is off screen; otherwise the rows stay where they were.
        if (pendingRatioReturn === request && found != null &&
            !ratioListState.showsMediaOnceLaidOut(found, opened = visible[found].uri == viewerOpenedUri[0]) {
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
        publishedGallery.epoch) {
        val anchor = pendingRatioAnchor ?: return@LaunchedEffect
        if (viewerUri != null && returnPreparation?.request?.uri != anchor.second) return@LaunchedEffect
        if (!originalProportions || !grants.hasAny ||
            !publishedGallery.showable(grants)) {
            pendingRatioAnchor = null
            return@LaunchedEffect
        }
        val ready = ratioLayout?.takeIf {
            ratioCatalog === visible && ratioEpoch == publishedGallery.epoch
        } ?: return@LaunchedEffect
        if (ready.rows.isEmpty() || visible.getOrNull(anchor.first)?.uri != anchor.second) {
            pendingRatioAnchor = null
            return@LaunchedEffect
        }
        val target = ready.scrollTarget(anchor.first, .5f,
            ready.options.viewportHeightPx / 2f)
        withFrameNanos { }
        if (pendingRatioAnchor == anchor &&
            ratioLayout === ready && ratioCatalog === visible &&
            ratioEpoch == publishedGallery.epoch &&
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
        if ((route == 0 && originalProportions) ||
            !viewerReturnMatchesCurrentRoute(
                request, route, liveGrant, returnAuthorized, viewerReturnScope)
        ) {
            pendingViewerReturn = null
            return@LaunchedEffect
        }
        val index = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            resolveViewerReturnIndexOrNull(
                request, visible, route, liveGrant, returnAuthorized, viewerReturnScope
            ) { worker.ensureActive() }
        }
        if (index == null) {
            // No target or surviving neighbour: preserve the grid's prior position.
            pendingViewerReturn = null
            return@LaunchedEffect
        }
        val returnUri = visible[index].uri
        if (route == 0 && timelineEnabled) {
            // G's dated LazyGrid has additional full-span HEADER slots.
            // Resolve the photo's slot using G's exact pure index off-main;
            // never scroll to the raw MediaRecord index after a dated group.
            val shared = context.applicationContext.getSharedPreferences(
                "atlas_featuregrid_density", android.content.Context.MODE_PRIVATE)
            val density = GridDensity.fromColumns(
                shared.getInt("photos", GridDensity.MEDIUM.columns))
            val timelineSort = when (sort.key) {
                MediaSortKey.DATE_CREATED, MediaSortKey.DATE_MODIFIED ->
                    if (sort.direction == SortDirection.DESCENDING) TimelineSort.NEWEST else TimelineSort.OLDEST
                MediaSortKey.SIZE ->
                    if (sort.direction == SortDirection.DESCENDING) TimelineSort.LARGEST else TimelineSort.SMALLEST
                MediaSortKey.FILE_NAME, MediaSortKey.RANDOM -> TimelineSort.RANDOM
            }
            val timeline = withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                val projection = ArrayList<TimelineMedia>(visible.size)
                visible.forEachIndexed { i, item ->
                    if ((i and 511) == 0) worker.ensureActive()
                    projection.add(TimelineMedia(item.uri, if (sort.key == MediaSortKey.DATE_MODIFIED && item.modifiedAtSeconds > 0L && item.modifiedAtSeconds <= Long.MAX_VALUE / 1000L) item.modifiedAtSeconds * 1000L else item.takenAtMillis))
                }
                buildGridTimelineIndex(projection, timelineSort, density,
                    ZoneId.systemDefault(), Locale.getDefault()) {
                    worker.ensureActive()
                }
            }
            val slot = timeline.entryForMedia(index)
            // The mounted count is measured from the ACTUAL G grid; the
            // model's matching count alone is never a permission check.
            val ready = withTimeoutOrNull(5000L) {
                // After a republication a matching item count can belong to the
                // previous timeline while the new one is still being mounted, so wait
                // for the displayed plan of this list. On the same list (pinch, view
                // switch) seek as soon as the count matches, inside the handover.
                val republished = request.source !== visible
                snapshotFlow {
                    val displayed = timelineDisplayed
                    val mounted = timelineGridState.layoutInfo.totalItemsCount
                    (!republished || (displayed?.source === visible &&
                        displayed.catalogueEpoch == publishedGallery.epoch)) &&
                        mounted == timeline.slots.size && mounted > slot
                }.first { it }
            } != null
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
                if (!timelineGridState.isItemOnScreen(slot)) timelineGridState.scrollToItem(slot)
            }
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
                if (!destination.isItemOnScreen(index)) destination.scrollToItem(index)
            }
        }
        if (pendingViewerReturn === request) pendingViewerReturn = null
    }

    // Reset only when the CONTENT of a context intentionally changes, not on Back/tab switches.
    // #641: a new order (sort, seed) starts both timelines at the top; opening
    // an album starts the album's at the top; leaving it keeps Photos where it
    // was. Saved keys: a rotation or process restore keeps the positions.
    var timelineOrderKey by rememberSaveable { mutableStateOf("") }
    var timelineAlbumKey by rememberSaveable { mutableStateOf("") }
    val latestVisible by rememberUpdatedState(visible)
    LaunchedEffect(albumRoute, sort, albumOrder?.seed, pageSorts.pictures, pageSorts.seed) {
        // Not scrollToItem: that waits until the plain grid is first shown, which with the timeline
        // on is never, and an opened album kept the place of the last one (#1189).
        photosGridState.requestScrollToItem(0)
        val orderKey = "${pageSorts.pictures}|${pageSorts.seed}"
        // #177: another order of the open album starts that album at the top, and leaves Pictures.
        val albumKey = albumRoute?.let { "$it|$sort|${albumOrder?.seed}" }.orEmpty()
        val orderChanged = timelineOrderKey.isNotEmpty() && timelineOrderKey != orderKey
        val albumOpened = albumRoute != null && timelineAlbumKey != albumKey
        timelineOrderKey = orderKey
        timelineAlbumKey = albumKey
        // One list for Pictures and albums. An album that was open a moment ago is back at once,
        // without the empty moment that takes the rows to their top.
        if (albumOpened) ratioListState.requestScrollToItem(0)
        val reset = buildList {
            if (orderChanged) add(photosTimelineGridState)
            if (orderChanged || albumOpened) add(albumTimelineGridState)
        }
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
    vm.rotation.TopOfEachPlace("person", personGridState, personFilter to personBwFolderOnly)

    fun openViewer(items: List<MediaRecord>, uri: String, hiddenMode: Boolean = false,
        startPositions: Map<String, Long>? = null) {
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
        detailsLayers = emptyList()
        nestedDetailsOpen = emptyMap()
        viewerDetailsOpen = false
        viewerRoute = Any()
        viewerFocusedUri = uri
        viewerStartPositions = startPositions
        viewerOpenedUri[0] = uri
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
        sharedPhotoOrigin = null
        lastSettledViewerUri = null
        viewerExitShared = false
        if (returnPreparation != null && !keepReturnAnchor) {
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
    // VIEW-KEEP (#2032): AI Edit and Swap person replace the viewer while they are open, so on
    // ✕ or Back the viewer mounts again and its pager starts at viewerUri. Move that entry to the
    // photo the user was on, or they land on the photo they first opened, not the one they swiped to.
    fun keepViewerPlace() {
        val focused = viewerFocusedUri
        if (viewerUri != null && focused != null) viewerUri = focused
    }
    fun openAiEdit(photo: MediaRecord) {
        // The exact media item must still belong to this authorized publication.
        val actual = readGalleryMediaGrant(context)
        if (photo.isVideo || Uri.parse(photo.uri).authority != MediaStore.AUTHORITY ||
            actual != grants || !galleryAccessCurrent() ||
            media.none { it.uri == photo.uri }) return
        keepViewerPlace()
        aiEditSession = UUID.randomUUID().toString()
        aiEditSourceUri = photo.uri
    }
    fun openSwapPerson(photo: MediaRecord) {
        // Same guard as AI Edit: the exact item must still belong to this authorized publication.
        val actual = readGalleryMediaGrant(context)
        if (photo.isVideo || Uri.parse(photo.uri).authority != MediaStore.AUTHORITY ||
            actual != grants || !galleryAccessCurrent() ||
            media.none { it.uri == photo.uri }) return
        keepViewerPlace()
        swapPersonSession = UUID.randomUUID().toString()
        swapPersonSourceUri = photo.uri
    }
    val latestSwapMedia = rememberUpdatedState(media)
    val swapPersonPorts = remember(discoveryHost) {
        SwapPersonEntryPorts(
            discovery = discoveryHost,
            galleryGrant = { latestSearchGrant.value },
            media = { latestSwapMedia.value },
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
    LaunchedEffect(pendingAiSavedUri, CatalogSourceKey(media), publishedGallery.epoch) {
        val focus = pendingAiSavedUri
        if (focus != null && aiEditSourceUri == null && swapPersonSourceUri == null && galleryAccessCurrent() &&
            media.any { it.uri == focus }) {
            openViewer(media, focus)
            pendingAiSavedUri = null
        }
    }
    // #365: selection batch results appear as one snackbar above the visible
    // pill (Scaffold snackbarHost). A new result replaces the old; no Undo.
    // Batch Trash is always Android's own consent dialog (createTrashRequest);
    // ATLAS never deletes directly. Only RESULT_OK means anything changed.
    // TRASH-1 (#1188): Undo restores exactly the items the provider confirms are
    // still trashed from that action, through Android's own consent dialog.
    var pendingUndoUris by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var undoInViewer by rememberSaveable { mutableStateOf(false) }
    var pendingBatchTrashUris by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val undoTrashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uris = pendingUndoUris
        pendingUndoUris = emptyList()
        val host = if (undoInViewer) viewerAlbumResultsHolder.value else selectionResults
        atlasScope.launch {
            val restored = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) withContext(Dispatchers.IO) {
                TrashPlan.succeeded(TrashOp.RESTORE, uris, TrashRepository(context).states(uris)).size
            } else 0
            vm.refresh()
            host?.show(when {
                restored > 0 -> if (restored == 1) "Restored 1 item" else "Restored $restored items"
                result.resultCode != Activity.RESULT_OK -> "Undo cancelled. The items are in Trash."
                else -> "Nothing was restored. The items are in Trash."
            }, SelectionResultDuration.SHORT)
        }
    }
    fun undoTrash(uris: List<String>, inViewer: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || pendingUndoUris.isNotEmpty()) return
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
                host?.show("Couldn't open Android's restore dialog. The items are in Trash.")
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
        }
    }
    val batchTrashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        batchOperating = false
        val trashedUris = pendingBatchTrashUris
        pendingBatchTrashUris = emptyList()
        if (result.resultCode == Activity.RESULT_OK) {
            batchSelection = null
            pendingSelectionRestore = null
            vm.refresh()
            showTrashedWithUndo(trashedUris, inViewer = false, text = "Moved selected items to Android Trash")
        } else {
            selectionResults.show("Trash canceled · your photos are unchanged",
                SelectionResultDuration.SHORT)
        }
    }
    // Batch favourite is Android's own consent dialog (createFavoriteRequest).
    val batchFavouriteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        batchOperating = false
        if (result.resultCode == Activity.RESULT_OK) {
            batchSelection = null
            pendingSelectionRestore = null
            vm.refresh()
        }
    }
    // #568 Copy/Move to album (runner shared with Declutter filing, TIDY-1C #944).
    suspend fun runAlbumTransfer(plan: AlbumTransferPlan): AlbumTransferResult =
        runAlbumTransferSteps(context, plan)
    // Partial photo access: Android refuses ACCESS_MEDIA_LOCATION without asking twice (#1460 probe).
    fun fullPhotoAccessNow(): Boolean = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
        context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
    fun finishAlbumTransfer(plan: AlbumTransferPlan, result: AlbumTransferResult) {
        Log.i(TRANSFER_LOG, "done ${plan.mode.name} ok=${result.done} failed=${result.failed} " +
            "skipped=${result.skipped}")
        declutterFiling.rememberFolder(plan, result)
        selectionResults.show(albumTransferMessage(plan.mode, plan.target.title, result),
            retryMediaLocation = plan.mode == AlbumTransferMode.COPY && result.locationUnavailable > 0 &&
                fullPhotoAccessNow())
        if (result.done > 0) {
            batchSelection = null
            pendingSelectionRestore = null
            vm.refresh()
        }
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
            selectionResults.show("Selection changed · select again")
            return
        }
        atlasScope.launch {
            try {
                // MediaStoreAlbumTransfer rechecks the live location grant at each original read.
                finishAlbumTransfer(plan, runAlbumTransfer(plan))
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Log.w(TRANSFER_LOG, "copy after location consent failed", failure)
                selectionResults.show("Couldn't copy the selection")
            } finally {
                batchOperating = false
            }
        }.invokeOnCompletion { cause ->
            if (cause != null) batchOperating = false
        }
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
            selectionResults.show("Couldn't open Android Settings")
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
                selectionResults.show(if (granted) "Photo location access enabled for future copies"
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
                        selectionResults.show("Photo location access enabled for future copies")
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
    // Move rewrites rows ATLAS may not own: only after Android's write consent.
    val batchMoveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val plan = pendingMove
        pendingMove = null
        Log.i(TRANSFER_LOG, "consent result=${result.resultCode} plan=${plan != null}")
        if (plan == null || result.resultCode != Activity.RESULT_OK) {
            batchOperating = false
            selectionResults.show("Move canceled · your photos are unchanged",
                SelectionResultDuration.SHORT)
        } else {
            atlasScope.launch {
                try {
                    finishAlbumTransfer(plan, runAlbumTransfer(plan))
                } finally {
                    batchOperating = false
                }
            }
        }
    }
    // Photo DNA Trash is also only Android's own consent dialog (#442).
    val photoDnaTrashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        photoDnaVerifying = false
        if (result.resultCode == Activity.RESULT_OK) {
            vm.refresh()
            Toast.makeText(context, "Moved selected copies to Android Trash",
                Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(context, "Trash canceled · your photos are unchanged",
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
    fun shareBatch() {
        val selection = batchSelection ?: return
        if (batchOperating ||
            !selection.isCurrentFor(visible, publishedGallery.epoch, galleryAccessCurrent())) return
        if (selection.count > MAX_BATCH_SHARE_ITEMS) {
            selectionResults.show("Share up to $MAX_BATCH_SHARE_ITEMS items at a time")
            return
        }
        val source = visible
        batchOperating = true
        atlasScope.launch {
            try {
                val records = withContext(Dispatchers.Default) {
                    val worker = currentCoroutineContext()
                    resolveBatchSelection(selection, source) { worker.ensureActive() }
                }
                if (records.isNullOrEmpty() || batchSelection !== selection) {
                    selectionResults.show("Selection changed · select again to share")
                    return@launch
                }
                val uris = ArrayList(records.map { Uri.parse(it.uri) })
                val send = if (uris.size == 1) {
                    Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                } else {
                    Intent(Intent.ACTION_SEND_MULTIPLE)
                        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
                send.type = when {
                    records.all { it.isVideo } -> "video/*"
                    records.none { it.isVideo } -> "image/*"
                    else -> "*/*"
                }
                // Read-only, per-URI grants for the chosen target app only.
                send.clipData = ClipData.newRawUri(null, uris[0]).also { clip ->
                    for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
                }
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(send, null)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (_: ActivityNotFoundException) {
                selectionResults.show("No app can share these items")
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                selectionResults.show("Couldn't share the selection")
            } finally {
                batchOperating = false
            }
        }
    }
    fun trashBatch() {
        val selection = batchSelection ?: return
        if (Build.VERSION.SDK_INT < 30 || batchOperating ||
            !selection.isCurrentFor(visible, publishedGallery.epoch, galleryAccessCurrent())) return
        if (selection.count > MAX_BATCH_TRASH_ITEMS) {
            selectionResults.show("Move up to $MAX_BATCH_TRASH_ITEMS items to Trash at a time")
            return
        }
        val source = visible
        batchOperating = true
        atlasScope.launch {
            var launched = false
            try {
                val records = withContext(Dispatchers.Default) {
                    val worker = currentCoroutineContext()
                    resolveBatchSelection(selection, source) { worker.ensureActive() }
                }
                // A photo can change after it was selected: revalidate the
                // exact MediaStore rows off the main thread, then re-check
                // that the user is still looking at this same selection.
                val unchanged = records != null && withContext(Dispatchers.IO) {
                    DeclutterTrashPreflight.unchanged(context.contentResolver, records)
                }
                if (records == null || !unchanged || batchSelection !== selection ||
                    !selection.isCurrentFor(visible, publishedGallery.epoch,
                        galleryAccessCurrent())) {
                    selectionResults.show("Selected files changed or became inaccessible. " +
                            "Select again; nothing was trashed.")
                    return@launch
                }
                val request = MediaStore.createTrashRequest(
                    context.contentResolver, records.map { Uri.parse(it.uri) }, true)
                pendingBatchTrashUris = records.map { it.uri }
                batchTrashLauncher.launch(
                    IntentSenderRequest.Builder(request.intentSender).build())
                launched = true
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                selectionResults.show("Couldn't verify selected files. Nothing was trashed.")
            } finally {
                if (!launched) batchOperating = false
            }
        }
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
    fun hideBatch() {
        val selection = batchSelection ?: return
        if (batchOperating ||
            !selection.isCurrentFor(visible, publishedGallery.epoch, galleryAccessCurrent())) return
        val source = visible
        batchOperating = true
        atlasScope.launch {
            try {
                val records = withContext(Dispatchers.Default) {
                    val worker = currentCoroutineContext()
                    resolveBatchSelection(selection, source) { worker.ensureActive() }
                }
                if (records == null || batchSelection !== selection) {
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
    fun favouriteBatch() {
        val selection = batchSelection ?: return
        if (Build.VERSION.SDK_INT < 30 || batchOperating || selection.count == 0 ||
            !selection.isCurrentFor(visible, publishedGallery.epoch, galleryAccessCurrent())) return
        if (selection.count > MAX_BATCH_SHARE_ITEMS) {
            selectionResults.show("Favourite up to $MAX_BATCH_SHARE_ITEMS items at a time")
            return
        }
        val source = visible
        batchOperating = true
        atlasScope.launch {
            var launched = false
            try {
                val records = withContext(Dispatchers.Default) {
                    val worker = currentCoroutineContext()
                    resolveBatchSelection(selection, source) { worker.ensureActive() }
                }
                if (records.isNullOrEmpty() || batchSelection !== selection ||
                    records.any { !viewerCanChangeInMediaStore(it.uri, Build.VERSION.SDK_INT) }) {
                    selectionResults.show("Selection changed · select again")
                    return@launch
                }
                // Samsung: favourite all, unless every selected item already is one.
                val value = !records.all { it.isFavorite }
                val request = MediaStore.createFavoriteRequest(
                    context.contentResolver, records.map { Uri.parse(it.uri) }, value)
                batchFavouriteLauncher.launch(
                    IntentSenderRequest.Builder(request.intentSender).build())
                launched = true
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                selectionResults.show("Couldn't change favourites")
            } finally {
                if (!launched) batchOperating = false
            }
        }
    }
    fun transferBatch(mode: AlbumTransferMode, target: AlbumTransferTarget) {
        // #783: the target tap must never be a silent no-op. A catalogue reload
        // while the picker was up can leave no selection (or one rebased to
        // zero items); say so with the existing snackbar and do nothing else.
        val selection = batchSelection
        when (gateBatchTransfer(selection, batchOperating || copyRequestInFlight || retryLocationRequestInFlight || copyAwaitingChoice, galleryAccessCurrent(),
            Build.VERSION.SDK_INT >= 30)) {
            BatchTransferGate.IGNORE -> return
            BatchTransferGate.SELECTION_CHANGED -> {
                selectionResults.show("Selection changed · select again")
                return
            }
            BatchTransferGate.ACCESS_CHANGED -> {
                selectionResults.show("Photo access changed · select again")
                return
            }
            BatchTransferGate.TOO_MANY -> {
                selectionResults.show((if (mode == AlbumTransferMode.COPY) "Copy" else "Move") +
                    " up to $MAX_BATCH_SHARE_ITEMS items at a time")
                return
            }
            BatchTransferGate.PROCEED -> Unit
        }
        if (selection == null) return
        // The picker is a separate screen: a library reload while it was open
        // (e.g. after a previous copy) re-publishes the list and rebases the
        // selection a moment later. Resolve against the selection's own list;
        // every URI is still checked by MediaStore (byte count for a copy,
        // Android's consent for a move).
        val source = selection.source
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
                    resolveBatchSelection(selection, source) { worker.ensureActive() }
                }
                if (records.isNullOrEmpty() ||
                    records.any { !viewerCanChangeInMediaStore(it.uri, Build.VERSION.SDK_INT) }) {
                    Log.i(TRANSFER_LOG, "stale selection")
                    selectionResults.show("Selection changed · select again")
                    return@launch
                }
                Log.i(TRANSFER_LOG, "resolved ${records.size}")
                val plan = withContext(Dispatchers.IO) {
                    planAlbumTransfer(mode, target, records,
                        MediaStoreAlbumTransfer.takenNames(context.contentResolver, target))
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
                        finishAlbumTransfer(plan, runAlbumTransfer(plan))
                    }
                } else {
                    val request = MediaStore.createWriteRequest(context.contentResolver,
                        plan.steps.map { Uri.parse(it.source.uri) })
                    pendingMove = plan
                    Log.i(TRANSFER_LOG, "consent requested steps=${plan.steps.size}")
                    batchMoveLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                    handedOff = true
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                Log.i(TRANSFER_LOG, "cancelled")
                throw cancel
            } catch (failure: Exception) {
                pendingMove = null
                Log.w(TRANSFER_LOG, "transfer failed: ${failure.javaClass.simpleName}", failure)
                selectionResults.show(if (mode == AlbumTransferMode.COPY)
                    "Couldn't copy the selection" else "Couldn't move the selection")
            } finally {
                if (!handedOff) batchOperating = false
            }
        }.invokeOnCompletion { cause ->
            // A job cancelled before its body ran never reaches its finally.
            if (cause != null) {
                Log.i(TRANSFER_LOG, "ended ${cause.javaClass.simpleName}")
                if (pendingMove == null && pendingCopy == null) batchOperating = false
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
    // #1854 Delete folder: Android's Trash dialog, then what the provider confirms.
    val deleteFolder = rememberFolderTrash(selectionResults, hiddenKeys,
        onResult = { folder, allTrashed ->
            vm.refresh()
            if (allTrashed && album == folder.relativePath && albumVolume == folder.volumeName) {
                closeAlbumRoute()
            }
        },
        onUndo = { uris -> undoTrash(uris, inViewer = false) },
        onOpenTrash = {
            if (album != null) closeAlbumRoute()
            settingsOpen = false
            tab = 1
            trashOpen = true
        })
    // A row opens the existing grid scoped to exactly what the row counted, largest first.
    fun openInsightsRow(row: InsightsRow) {
        // NAV-1: a row's grid replaces Settings → Insights on screen, but it is
        // a page on top of them: Back returns to Insights.
        vm.jumpNav()
        if (insightsSortBefore == null) insightsSortBefore = "${pageSorts.pictures.key.name}|${pageSorts.pictures.direction.name}"
        pageSorts.pictures = MediaSort(MediaSortKey.SIZE, SortDirection.DESCENDING)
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
    // The size order a row asks for is for that grid only: restore on any exit.
    LaunchedEffect(album) {
        if (album == null) {
            insightsReturn = false
            insightsSortBefore?.let { saved ->
                val parts = saved.split('|')
                val key = MediaSortKey.entries.firstOrNull { it.name == parts.getOrNull(0) }
                val direction = SortDirection.entries.firstOrNull { it.name == parts.getOrNull(1) }
                if (key != null && direction != null) pageSorts.pictures = MediaSort(key, direction)
                insightsSortBefore = null
            }
        }
    }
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
                if (failedInventoryEpoch >= awaitingScopedRefresh) {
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
                onTrashRequest = { selected ->
                    val ownerDeck = itemsForReview ?: return@DeclutterRouteBody
                    declutterTrashError = null
                    // A left swipe NEVER deletes. Counted Delete requests only Android's approval.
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
                                val unchanged = withContext(Dispatchers.IO) {
                                    DeclutterTrashPreflight.unchanged(context.contentResolver,
                                        batch.map { it.atFiledLocation(filedAtStart) })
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
                                        "Restart the folder review; nothing was trashed."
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
                                Toast.makeText(context,
                                    "Couldn't verify selected files. Nothing was trashed.",
                                    Toast.LENGTH_LONG).show()
                            } finally {
                                if (declutterItems === ownerDeck) {
                                    trashPreflightPending = false
                                }
                            }
                        }
                    }
                }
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

    val selectedForAiEdit = aiEditSourceUri
    if (selectedForAiEdit != null) {
        @Composable fun AiEditRoute() {
            val approved = galleryAccessCurrent() && readGalleryMediaGrant(context) == grants &&
                media.any { it.uri == selectedForAiEdit && !it.isVideo }
            if (approved && aiEditSession != null) {
                AiEditScreen(
                    sourceUri = Uri.parse(selectedForAiEdit),
                    sessionId = aiEditSession!!,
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
        AiEditRoute()
        return
    }

    val selectedForSwap = swapPersonSourceUri
    if (selectedForSwap != null) {
        @Composable fun SwapPersonRoute() {
            val swapSource = if (galleryAccessCurrent() && readGalleryMediaGrant(context) == grants)
                media.firstOrNull { it.uri == selectedForSwap && !it.isVideo } else null
            val session = swapPersonSession
            if (swapSource != null && session != null) {
                SwapPersonEntry(
                    source = swapSource,
                    sessionId = session,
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
                // Same fail-closed screen as AI Edit while a grant or membership is unresolved.
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(24.dp), verticalArrangement = Arrangement.Center) {
                    Text("The selected photo is not currently accessible.")
                    TextButton(onClick = { swapPersonSourceUri = null; swapPersonSession = null }) {
                        Text("Back to gallery")
                    }
                }
            }
        }
        SwapPersonRoute()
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
    val preparation = returnPreparation
    val returnRoute = when {
        personFilter != null -> 2
        tab == 3 -> 1
        else -> 0
    }
    val returnAuthorized = preparation != null && viewerAllowed &&
        viewerAccessEpoch == publishedGallery.epoch && tab != 1 &&
        faceStep == null && similarStep == null &&
        viewerReturnMatchesSamePublication(preparation.request, visible, returnRoute, grants,
            grants.hasAny && publishedGallery.showable(grants), viewerReturnScope, publishedGallery.epoch)
    // A speculative preparation is never a close. Reuse it only for the same
    // settled URI, source reference, route and epoch; a new settled item gets
    // its own measured target and cancels the old seek.
    fun prepareViewerReturn(uri: String) {
        if (returnCommitted || viewerExitShared) return
        val existing = returnPreparation?.request
        if (existing != null && existing.uri == uri &&
            viewerReturnMatchesSamePublication(existing, visible, returnRoute, grants,
                grants.hasAny && publishedGallery.showable(grants), viewerReturnScope,
                publishedGallery.epoch) &&
            viewerAllowed && viewerAccessEpoch == publishedGallery.epoch &&
            contextItems === visible && tab != 1 && faceStep == null && similarStep == null) return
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
        if (viewerAccessEpoch != publishedGallery.epoch ||
            !grants.hasAny || !publishedGallery.showable(grants) || contextItems !== visible) {
            // VIEW-R1: the catalogue was republished under the viewer. No measured
            // tile animation; the plain URI return runs once the viewer closes and
            // falls back to the nearest surviving neighbour.
            val plain = PendingViewerReturn(contextItems, uri, returnRoute, grantAtOpen, scopeAtOpen)
            if (tab == 0 && originalProportions) pendingRatioReturn = plain
            else pendingViewerReturn = plain
            return
        }
        val request = PendingViewerReturn(contextItems, uri, returnRoute, grantAtOpen, scopeAtOpen,
            publishedGallery.epoch)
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
            viewerAccessEpoch == publishedGallery.epoch && contextItems === visible &&
            tab != 1 && faceStep == null && similarStep == null &&
            readGalleryMediaGrant(context) == grants &&
            vm.publishedInventory.value.epoch == request.accessEpoch &&
            viewerReturnMatchesSamePublication(request, visible, returnRoute, grants,
                grants.hasAny && publishedGallery.showable(grants), viewerReturnScope,
                publishedGallery.epoch)
    }
    // Await both the existing URI seek and the actual requested tile layout.
    // One overall deadline bounds missing tiles and slow projection/measurement.
    LaunchedEffect(preparation, returnAuthorized, returnCommitted, viewerExitShared) {
        if (preparation == null) return@LaunchedEffect
        if (!returnAuthorized || readGalleryMediaGrant(context) != grants ||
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
            closeViewer(keepReturnAnchor = canKeepReturnAnchor())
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
            if (readGalleryMediaGrant(context) != grants ||
                vm.publishedInventory.value.epoch != preparation.request.accessEpoch) {
                closeViewerWithPlainReturn(preparation.request)
            } else {
                measuredReturnOrigin = target
                viewerExitShared = true
            }
        }
    }
    // Do not expose a speculative grid until its seek and actual tile
    // measurement are complete. The viewer also checks its current settled URI.
    val revealTargetUri = preparation?.measured?.media?.uri?.takeIf {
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
    fun openDetailsLayer(layer: DetailsLayer) {
        if (detailsLayerAllowed()) {
            val next = detailsLayers.pushDetailsLayer(layer)
            nestedDetailsOpen = nestedDetailsOpen.filterKeys { it < next.size }
            detailsLayers = next
            retainDetailsNow()
        }
    }
    fun openDetailsFolder(photo: MediaRecord) {
        if (photo.relativePath.isNotBlank() &&
            media.any { it.uri == photo.uri && it.volumeName == photo.volumeName &&
                it.relativePath == photo.relativePath }) {
            openDetailsLayer(DetailsLayer.Folder(
                AlbumRoute(photo.relativePath, AlbumMediaFilter.ALL, photo.volumeName)))
        }
    }
    fun openDetailsDay(photo: MediaRecord) {
        val day = detailsCaptureDay(photo) ?: return
        if (media.any { it.uri == photo.uri }) openDetailsLayer(DetailsLayer.Day(day))
    }
    // #553 People row, wired to the layer stack: a tap opens the person above
    // the viewer it was tapped in, so Back returns to that photo.
    val detailsPhotoPeople = remember(discoveryHost) {
        viewerPhotoPeople(discoveryHost, { latestSearchGrant.value }) { person ->
            openDetailsLayer(DetailsLayer.Person(
                NativePersonAlbumRequest(person.person, person.name)))
        }
    }
    // ORG-2 (#1568): viewer More → Add to album and Details "In albums". The
    // same ledger actions as the selection pill: list rows only, files stay put.
    // Its message line is drawn above the viewer, like Hide's (HIDE-1).
    var viewerAlbumUri by rememberSaveable { mutableStateOf<String?>(null) }
    val viewerAlbumResults = remember { SelectionResultMessages() }
    viewerAlbumResultsHolder.value = viewerAlbumResults
    val viewerAlbumActions = remember(vm) { AlbumActions(vm.collections, atlasScope, viewerAlbumResults) }
    val latestViewerLibrary = rememberUpdatedState(media)
    val viewerAlbums = remember(currentListAlbums) {
        ViewerAlbums(
            inAlbums = { record -> viewerAlbumLinks(currentListAlbums, record) },
            onAddToAlbum = { record -> viewerAlbumUri = record.uri },
            onOpenAlbum = { link -> openDetailsLayer(DetailsLayer.ListAlbum(link.uid)) })
    }
    // Leaving the viewer closes its Add sheet with no change.
    LaunchedEffect(viewerUri == null) { if (viewerUri == null) viewerAlbumUri = null }
    /** The one item the viewer's Add sheet is for, from the library now; null when it is gone. */
    fun viewerAlbumRecords(uri: String): () -> List<MediaRecord>? =
        { latestViewerLibrary.value.firstOrNull { it.uri == uri }?.let(::listOf) }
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
                val here = latestSameSpotLibrary.value.firstOrNull { it.uri == result.currentUri }
                openDetailsLayer(DetailsLayer.Photo(result.visits + listOfNotNull(here),
                    visit.uri, sameSpot = true))
            })
    }
    val detailsPersonResults = remember { SelectionResultMessages() }
    /** One layer of [detailsLayers]: an album-style page or a viewer. */
    @Composable
    fun DetailsLayerPage(layer: DetailsLayer, phoneDark: Boolean, barsDark: Boolean) {
        fun openPhoto(items: List<MediaRecord>, item: MediaRecord) {
            if (items.any { it.uri == item.uri && it.volumeName == item.volumeName })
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
                        popDetailsLayerNow()
                    })
            }
            is DetailsLayer.Person -> AtlasPhoneThemeLayer(phoneDark, darkBars = barsDark) {
                Box(Modifier.fillMaxSize().background(DeepBg)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .testTag("atlas-details-layer-person")) {
                    NativePersonAlbumRoute(
                        host = discoveryHost,
                        galleryGrant = searchGrant,
                        request = layer.request,
                        people = discovery.status?.people,
                        sorted = detailsSorted,
                        gridState = rememberLazyGridState(),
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
            albumPicker != null || hideAlbumsOpen || storiesOpen || photoDnaOpen ||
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
            viewerTipKinds(viewerItems?.firstOrNull { it.uri == (viewerFocusedUri ?: viewerUri) }?.isVideo)
        else -> emptyList()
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
            allowUnderlay = revealTargetUri != null,
            exitWithoutUnderlay = returnCommitted && preparation == null,
            returnOrigin = measuredReturnOrigin?.takeIf {
                returnAuthorized && preparation?.measured?.bounds == it.bounds &&
                    (committedGestureFrame == null ||
                        (committedGestureFrame?.first == it.media.uri && committedGestureFrame?.second != null))
            },
            gestureFrame = committedGestureFrame?.second,
            onExitFinished = { if (viewerRoute === renderedRoute && viewerUri != null) closeViewer() }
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
            // Trash went through Android's own consent dialog; only RESULT_OK lands here.
            // Drop the photo from this viewer and show its neighbour, like Samsung does.
            onTrashed = { gone ->
                if (viewerRoute === renderedRoute && viewerUri != null) {
                    val current = viewerItems.orEmpty()
                    val index = current.indexOfFirst { it.uri == gone.uri }
                    val rest = current.filterNot { it.uri == gone.uri }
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
                if (viewerRoute === renderedRoute && viewerUri != null) viewerFocusedUri = uri
            },
            hiddenMode = renderedHiddenMode,
            onPrint = { photo ->
                val result = ViewerPrintHandoff.print(context, photo)
                if (result != ViewerPrintHandoff.Result.STARTED)
                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
            },
            swapPerson = viewerSwapPerson,
            rotationPlayback = vm.rotation.playback,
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
            returnRevealUri = revealTargetUri,
            onCommitGestureFrame = { uri, frame ->
                if (!returnCommitted && !viewerExitShared) committedGestureFrame = uri to frame
            },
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
                        closeViewer(keepReturnAnchor = canKeepReturnAnchor())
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
          Modifier.align(Alignment.BottomCenter).padding(bottom = 188.dp))
      // ORG-2 (#1568): "Added 1 to Honeymoon" with Undo, above the filmstrip.
      SelectionResultSnackbarHost(viewerAlbumResults,
          Modifier.align(Alignment.BottomCenter).padding(bottom = 188.dp))
      viewerAlbumUri?.let { uri ->
          AddToAlbumSheet(
              albums = currentListAlbums,
              existing = currentListAlbums.map { it.collection },
              onAdd = { entry ->
                  viewerAlbumUri = null
                  viewerAlbumActions.add(entry, viewerAlbumRecords(uri))
              },
              onCreate = { name ->
                  viewerAlbumUri = null
                  viewerAlbumActions.create(name, viewerAlbumRecords(uri))
              },
              // Move and Copy to folder stay on the selection's own picker for now.
              onMoveToFolder = null, onCopyToFolder = null,
              onDismiss = { viewerAlbumUri = null }
          )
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
        val singleSelectedPhoto = photosSelection.uris.singleOrNull()
            ?.takeIf { live }
            ?.let { uri -> visible.firstOrNull { it.uri == uri && !it.isVideo } }
        // Hidden (never greyed out) until the type check says it is a supported still.
        val swapPersonSelectable by produceState(false, singleSelectedPhoto?.uri) {
            value = false
            val photo = singleSelectedPhoto ?: return@produceState
            value = withContext(Dispatchers.IO) { SwapPersonMediaCheck.eligible(context, photo) }
        }
        // CREATE-1 (#1596): 2 to 50 still photos, in pick order; otherwise no Create item at all.
        val createCandidates = remember(photosSelection, visible, live) {
            if (!live || !CreateEligibility.offersCreate(photosSelection.count, false)) null else {
                val byUri = HashMap<String, MediaRecord>(photosSelection.count * 2)
                for (record in visible) if (photosSelection.contains(record)) byUri[record.uri] = record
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
            } else {
                LaunchedEffect(uris) { createSheetUris = null }
            }
        }
        SamsungSelectionBottomBar(
            count = photosSelection.count,
            enabled = live && !batchOperating,
            allFavourite = selectionAllFavourite,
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
                        createSheetUris = picked.map { it.uri }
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
                        openAiEdit(photo)
                        batchSelection = null
                        pendingSelectionRestore = null
                    }) + (if (swapPersonSelectable) listOf(
                        // IDS-11 (#478): directly after AI Edit, one supported still photo only.
                        SelectionMoreAction("Swap person", "atlas-selection-swap-person") {
                            openSwapPerson(photo)
                            batchSelection = null
                            pendingSelectionRestore = null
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
            undo = { HiddenUndoSnackbarHost(hiddenResults) },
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
            AlbumPickerScreen(
                title = if (pickerMode == AlbumTransferMode.COPY) "Copy to folder" else "Move to folder",
                // #1855: empty folders made in Atlas are destinations too, first.
                albums = pickerAlbumCards?.albums?.let { withEmptyFolders(it, emptyFolders.entries) },
                onPick = { picked ->
                    albumPicker = null
                    transferBatch(pickerMode,
                        AlbumTransferTarget(picked.volumeName, picked.relativePath, picked.title))
                },
                onCreate = { name ->
                    albumPicker = null
                    transferBatch(pickerMode, AlbumTransferTarget(
                        MediaStore.VOLUME_EXTERNAL_PRIMARY, newAlbumRelativePath(name), name))
                },
                nameProblem = { typed ->
                    val existing = pickerAlbumCards?.albums.orEmpty()
                        .map { AlbumBucketKey(it.volumeName, it.relativePath) } + emptyFolders.entries.map { it.key }
                    albumNameProblem(typed, existing, MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        ?.let(::albumNameProblemText)
                },
                onClose = { albumPicker = null },
                coverRenderer = { record, modifier ->
                    MediaPreview(record, modifier, ContentScale.Crop, 512)
                }
            )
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
            ResultsPage(selection) { SearchInsideHost(vm, place, retainedSearch, faceHostVersion,
                from = SearchInsideSources(matchingSort, photosShown, people, scopedPeople,
                    discovery.status?.people?.sourceGeneration, searchGrant, discoveryHost,
                    albumsOf(collectionsSnapshot, publishedGallery, currentListAlbums)),
                route = overviewRoute, routePhotos = scopedVisible.takeUnless { browsingPending },
                people = nativeSearchPeople, faceEpoch = discovery.status?.displayEpoch,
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
    val similarRoute = similarStep
    if (similarRoute != null) {
        PageLayer(pageMotion) {
            val selection = resultsSelection(ResultsPlace.SIMILAR) { resultsShown = it }
            ResultsPage(selection) { FindSimilarRoute(
                selection = selection,
                session = similarSession,
                portVersion = faceHostVersion,
                searchScope = vm.viewModelScope,
                step = similarRoute,
                photos = sorted,
                onStep = { similarStep = it },
                onOpen = { items, record, startPositions ->
                    val current = similarResults
                    val hidden = hiddenKeys
                    if (current != null && hidden != null && galleryAccessCurrent() &&
                        items.all { HiddenMedia.isVisibleToAtlas(it, hidden) } &&
                        items.any { it.uri == record.uri } && current.holds(items)) {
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
                portVersion = faceHostVersion,
                searchScope = vm.viewModelScope,
                session = faceSession,
                step = faceRoute,
                photos = sorted,
                onStep = { faceStep = it },
                onOpen = { items, record ->
                    val current = faceResults
                    val hidden = hiddenKeys
                    if (current != null && hidden != null && galleryAccessCurrent() &&
                        items.all { HiddenMedia.isVisibleToAtlas(it, hidden) } &&
                        items.any { it.uri == record.uri } && current.holds(items)) {
                        openViewer(items, record.uri)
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
            searchTabStartNs = android.os.SystemClock.elapsedRealtimeNanos()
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
        tab == 0 && tipHasPictures && tipSession.entries >= 3 -> listOf(
            GestureTips.Kind.GRID_SIZE, GestureTips.Kind.ORIGINAL_PROPORTIONS)
        else -> emptyList()
    }
    Box(Modifier.fillMaxSize()) {
    if (currentUri == null || returnAuthorized) {
    CompositionLocalProvider(LocalMeasuredViewerReturn provides preparation) {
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
                HiddenUndoSnackbarHost(hiddenResults)
            }
        },
        bottomBar = {
            // #1826: Only the active Story player is full-screen. Closing it
            // clears the playback position, restoring the slab on the Stories grid.
            // Use the live/restored position so rotation doesn't flash the slab.
            if (!settingsOpen && !statusOpen &&
                !(tab == 1 && storiesOpen &&
                    storyPlayback.resolvedOrNull(storyDeck,
                        storyTokens?.grantEpoch, storyTokens?.catalogRevision) != null)) {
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
                    if (destination == AtlasDestination.SEARCH) searchTabStartNs = entryNs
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
                    val sourceMatches = ratioCatalog === visible &&
                        ratioEpoch == publishedGallery.epoch
                    val mediaIndex = if (sourceMatches) {
                        ratioLayout?.rows?.getOrNull(
                            ratioListState.firstVisibleItemIndex)
                            ?.firstMediaIndex
                    } else null
                    pendingViewerReturn = mediaIndex?.let { index ->
                        visible.getOrNull(index)?.let { item ->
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
                        timelineDisplayed, visible,
                        publishedGallery.epoch)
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
                    pendingViewerReturn = visible.getOrNull(index)?.let {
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
            val applyPicturesView: (PicturesViewMove) -> Unit = applyView@{ move ->
                if (!galleryAccessCurrent()) return@applyView
                batchSelection = null
                pendingSelectionRestore = null
                val focusUri: String? = when {
                    originalProportions -> if (ratioCatalog === visible &&
                        ratioEpoch == publishedGallery.epoch) ratioLayout?.rows
                        ?.getOrNull(ratioListState.firstVisibleItemIndex)?.firstMediaIndex
                        ?.let { visible.getOrNull(it)?.uri } else null
                    timelineEnabled -> timelineGridState.layoutInfo.let { info ->
                        firstTimelineVisibleMediaUri(info.visibleItemsInfo.map { it.index },
                            info.totalItemsCount, timelineDisplayed, visible, publishedGallery.epoch)
                    }
                    else -> visible.getOrNull(photosGridState.firstVisibleItemIndex)?.uri
                }
                when (move) {
                    is PicturesViewMove.RatioRows -> {
                        pendingRatioReturn = null
                        // Also between two day-row sizes: the rows hold different photos, so
                        // wait for the new plan (layout cleared) and keep the same photo in view.
                        if (originalProportions && move.fromTimeline && ratioDayStop != move.stop) ratioLayout = null
                        pendingRatioAnchor = focusUri?.let { uri ->
                            visible.indexOfFirst { it.uri == uri }.takeIf { it >= 0 }?.let { it to uri }
                        }
                        ratioReturnToTimeline = move.fromTimeline
                        if (move.fromTimeline) ratioDayStop = move.stop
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
                        timelineEnabled = move.timeline
                        originalProportions = false
                    }
                }
            }
            val picturesViewOffered = photosControls && !settingsOpen && !statusOpen && openListAlbum == null
            if (picturesViewOpen && picturesViewOffered) PicturesViewSheet(
                state = PicturesViewState(
                    ratioRows = originalProportions, ratioFromTimeline = ratioReturnToTimeline,
                    ratioDayStop = ratioDayStop, timelineEnabled = timelineEnabled,
                    squareDensity = picturesViewSquare ?: picturesSquareDensity(context),
                    dateSort = sort.key == MediaSortKey.DATE_CREATED || sort.key == MediaSortKey.DATE_MODIFIED),
                onMove = applyPicturesView,
                onToggleTimeline = {
                    // The plain grid has no month or year overview and stores Small instead,
                    // so either way the square grid that shows next is at most Small.
                    picturesViewSquare = minOf(picturesViewSquare ?: picturesSquareDensity(context),
                        GridDensity.SMALL)
                    toggleTimeline()
                },
                onDismiss = { picturesViewOpen = false })
            val canDeclutter = albumRoute != null && openEmptyFolder == null &&
                albumRoute.relativePath.isNotBlank() &&
                albumRoute.relativePath.endsWith('/') &&
                selectedAlbum != null && !busy &&
                !sortPending && !albumSelectionPending
            // Albums supplies its own photographic heading; other routes share one shell.
            val albumDetailOpen = photosControls && album != null && albumReturnToAlbums
            val favouritesOpen = tab == 0 && albumRoute == FavouritesRoute.album
            // Settled on none: the last heart went. A library still being read is not empty yet.
            val favouritesEmpty = rememberFavouritesEmpty(favouritesOpen, selectedAlbum,
                settled = media.isNotEmpty() || !busy, favourites.scope)
            // Read from the route again: this body already takes nearly all the values one method can.
            val listUid = collectionUidOfRoute(album, albumVolume)
            // BRAND-V16 (#802): one pass over the album per published list, not two
            // full scans of a 150k folder on every header recomposition.
            val albumCountSource = visible.takeIf { album != null || listUid != null }
            val albumDetailCount = remember(albumCountSource?.let { CatalogSourceKey(it) }) {
                albumCountSource?.let { items ->
                    val videos = items.count { it.isVideo }
                    albumCountWords(items.size - videos, videos)
                }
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
                        favouritesOpen -> "Favourites"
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
                        if (favouritesEmpty) null
                        else if (openListAlbum?.living != null && !sortPending)
                            // ORG-LIVE: "Living album · 38 photos"; the added line sits in the rule block.
                            livingAlbumSubtitle(openListAlbum)
                        else if (openListAlbum != null && !sortPending && !albumSelectionPending)
                            // C1/C5: count in words, then one quiet note for members not on this phone.
                            listOfNotNull(albumDetailCount,
                                albumNotHereLine(openListAlbum.notHere)).joinToString(". ")
                        else if (albumDetailOpen && !sortPending && !albumSelectionPending)
                            // BRAND-V16 (#802, Quiet Frame v3 Type): folder albums say the
                            // same plain count as list albums, "12,305 photos and 45 videos".
                            albumDetailCount
                        else photosHeaderStatus(sortPending, albumSelectionPending, visible.size)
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
                        favouritesOpen -> "Collections"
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
                        if (picturesViewOffered) IconButton(
                            onClick = { picturesViewSquare = null; picturesViewOpen = true },
                            modifier = Modifier.size(48.dp).testTag("atlas-photos-view")
                        ) { Icon(Icons.Outlined.GridView, contentDescription = "View") }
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
                                OverviewFacetPanel(overviewSearch, pageTitle, overviewBase, people, scopedPeople,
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
                    orderLine = if (photosControls && !settingsOpen && !favouritesEmpty) ({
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
                !settingsOpen && !statusOpen && !favouritesEmpty
            // #644: Search is one field with its own ⋮ (Samsung), no title bar.
            val searchOwnsTop = tab == 3 && personFilter == null && !statusOpen && !settingsOpen
            if (((tab != 1 && tab != 2) || personFilter != null || statusOpen || settingsOpen) &&
                !headerScrollsWithGrid && !searchOwnsTop) {
                val ratioSelection = batchSelection?.takeIf {
                    (photosControls || personFilter != null) && !settingsOpen
                }
                // Original rows and the plain grid: the selection top bar takes
                // the header's place (the timeline draws its own in the grid).
                if (ratioSelection != null) {
                    SamsungSelectionTopBar(
                        count = ratioSelection.count,
                        allSelected = visible.isNotEmpty() && ratioSelection.count >= visible.size,
                        enabled = !batchOperating,
                        onToggleAll = {
                            val now = batchSelection
                            if (now != null && !batchOperating &&
                                now.isCurrentFor(visible, publishedGallery.epoch,
                                    galleryAccessCurrent())) {
                                batchSelection = now.replaced(toggleAll(
                                    visible.size, now.uris
                                ) { visible.getOrNull(it)?.uri })
                            }
                        }
                    )
                // FAV-1 (#1189): no rows under it to fold for.
                } else if (favouritesEmpty) galleryHeader()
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
                        ActivityScreen(media.size, people.size, busy, error, vm::refresh)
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
                                val clipboard = context.getSystemService(
                                    android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("ATLAS diagnostics", report))
                                Toast.makeText(context, "Diagnostics copied", Toast.LENGTH_SHORT).show()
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
                                val clipboard = context.getSystemService(
                                    android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("ATLAS speed test", report))
                                Toast.makeText(context, "Speed test copied", Toast.LENGTH_SHORT).show()
                            },
                            onReadLastCrash = { LastCrashRecorder.read(context) },
                            onCopyLastCrash = { report ->
                                val clipboard = context.getSystemService(
                                    android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("ATLAS last crash", report))
                                Toast.makeText(context, "Last crash copied", Toast.LENGTH_SHORT).show()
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
                    personFilter != null -> {
                        PeopleAlbumContent(
                            visible = visible,
                            sort = pageSorts.importedPerson(personFilter),
                            gridState = personGridState,
                            busy = busy || sortPending || personAlbumPending || pageSearch.searching,
                            catalogueEpoch = publishedGallery.epoch,
                            blackAndWhiteFolderOnly = personBwFolderOnly,
                            onBack = { personFilter = null },
                            onToggleBlackAndWhite = {
                                personBwFolderOnly = !personBwFolderOnly
                            },
                            emptyText = pageSearch.emptyTitle ?: "No photos yet",
                            page = pageSearch,
                            keepPlaceFor = pageSorts.importedPerson(personFilter).let {
                                pageSearch.placeIn(grants, it.shownSort, it.seed, album = true, visit = true)
                            },
                            selection = selectionHere.results?.let { resultsSelection(it) },
                            onOpen = { openViewer(visible, it.uri, startPositions = pageSearch.startPositions) }
                        )
                    }
                    favouritesEmpty -> FavouritesEmptyPage()
                    tab == 0 -> {
                        DisposableEffect(perfA1Probe, albumRoute == null) {
                            perfA1Probe?.photosActive(albumRoute == null)
                            onDispose { perfA1Probe?.photosActive(false) }
                        }
                        // Observe the *drawn* Photos subtree, not its Compose
                        // publication. FrameMetrics must later match this vsync.
                        val perfA1PhotosContent: @Composable () -> Unit = {
                        val photosSelecting = batchSelection != null && !originalProportions &&
                            timelineEnabled
                        // VIEW-R2 (#2241): Pictures keeps the photos on screen across a changed
                        // library, under the same access and order. An album starts at its top.
                        // FAV-1 (#1189), KEEP-2 (#2266): Favourites and a search on any page keep them too,
                        // in every layout, within one visit, one search and one order (PageSort.kt).
                        val keepPlaceFor = pageSearch.placeIn(grants, sort,
                            (pageSorts.album(albumRoute, insightsReturn)?.seed ?: pageSorts.seed),
                            album = albumRoute != null, visit = favouritesOpen)
                        // #1836: the leaving layout stays drawn until the arriving one can draw.
                        HoldLeavingScreen(
                            screen = if (originalProportions) 0 else if (timelineEnabled) 1 else 2,
                            arrived = if (originalProportions) ratioArrived
                                else if (timelineEnabled) timelineDisplayed != null else true
                        ) { shownScreen, leaving ->
                        // #1920: an emptied page says the search did it, not "No photos yet".
                        val noMatch = pageSearch.emptyTitle
                        if (shownScreen == 0) {
                            if (noMatch != null && visible.isEmpty()) AtlasEmptyState(title = noMatch,
                                titleTag = "atlas-timeline-empty")
                            // Source-reference key avoids Compose's 150k List.equals
                            // inside G's remember(items)/LaunchedEffect(items).
                            key(CatalogSourceKey(visible)) {
                                AtlasRatioGallery(
                                    items = visible,
                                    relativeDayRevision = relativeDayRevision,
                                    aspectRatioOf = { it.displayAspectRatioOrNull() },
                                    onOpen = { openViewer(visible, it.uri, startPositions = pageSearch.startPositions) },
                                    state = ratioListState,
                                    catalogueEpoch = publishedGallery.epoch,
                                    // BRAND-L8: from the timeline, the 1 / ~3 / ~4 real-shape day stops.
                                    dayStop = if (ratioReturnToTimeline) ratioDayStop else null,
                                    onDayStopChange = { next ->
                                        if (originalProportions && ratioReturnToTimeline &&
                                            next.isDayStop()) ratioDayStop = next
                                    },
                                    dateMillisOf = when (pageSearch.sortOf(sort)?.key) {
                                        MediaSortKey.DATE_CREATED -> { media -> media.takenAtMillis }
                                        MediaSortKey.DATE_MODIFIED -> { media ->
                                            if (media.modifiedAtSeconds > 0L &&
                                                media.modifiedAtSeconds <= Long.MAX_VALUE / 1000L)
                                                media.modifiedAtSeconds * 1000L else media.takenAtMillis
                                        }
                                        else -> null
                                    },
                                    // G zoom ladder: pinch in from original rows to the
                                    // adjacent large square stop, focused on the pinched
                                    // photo once its URI is re-proven for this epoch.
                                    onCompactGridRequested = { request ->
                                        if (originalProportions && galleryAccessCurrent() &&
                                            ratioCatalog === visible &&
                                            ratioEpoch == publishedGallery.epoch &&
                                            request.isCurrentFor(publishedGallery.epoch,
                                                visible.size) { visible.getOrNull(it)?.uri }) {
                                            pendingRatioAnchor = null
                                            pendingRatioReturn = null
                                            // A selection never survives a layout switch.
                                            batchSelection = null
                                            pendingSelectionRestore = null
                                            pendingViewerReturn = request.focal?.let {
                                                PendingViewerReturn(visible, it.mediaKey, 0,
                                                    grants, viewerReturnScope)
                                            }
                                            timelineEntryDensity =
                                                request.destination?.squareDensityOrNull()
                                                    ?: if (ratioReturnToTimeline) GridDensity.SMALL
                                                    else GridDensity.LARGE
                                            timelineEnabled = ratioReturnToTimeline
                                            completeGesture(GestureTips.Kind.GRID_SIZE)
                                            originalProportions = false
                                        }
                                    },
                                    selectedMediaUris = pageSearch.marked ?: batchSelection?.takeIf {
                                        it.isCurrentFor(visible, publishedGallery.epoch,
                                            galleryAccessCurrent())
                                    }?.uris,
                                    onSelectionChange = { uris ->
                                        val selection = batchSelection
                                        if (!batchOperating && pageSearch.marked == null && galleryAccessCurrent()) {
                                            if (selection == null) {
                                                selectionHome = selectionHere
                                                batchSelection = GalleryBatchSelection.of(
                                                    visible, publishedGallery.epoch, uris)
                                            } else if (selection.isCurrentFor(visible,
                                                    publishedGallery.epoch, true)) {
                                                batchSelection = selection.replaced(uris)
                                            }
                                        }
                                    },
                                    onMediaToggle = { media ->
                                        val selection = batchSelection
                                        if (!pageSearch.mark(media) && selection != null && !batchOperating &&
                                            selection.isCurrentFor(visible,
                                                publishedGallery.epoch, galleryAccessCurrent())) {
                                            // Samsung: unchecking the last item keeps selection open.
                                            batchSelection = selection.toggledKeepingMode(media)
                                        }
                                    },
                                    keepPlaceFor = keepPlaceFor,
                                    onLayoutReady = { ready ->
                                        // No I/O or scrolling in G's callback.
                                        // The separate effect matches both the
                                        // plan and deferred media URI to this epoch.
                                        ratioLayout = ready
                                        ratioCatalog = visible
                                        ratioEpoch = publishedGallery.epoch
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
                            // so it must not be rebuilt per letter.
                            key(if (albumRoute == null) "photos-timeline" else if (favouritesOpen) grants
                                else CatalogSourceKey(overviewBase)) {
                                val atlasEpoch = publishedGallery.epoch
                                AtlasTimelineGallery(
                                    items = visible,
                                    // #180: best first is no date order, so it has no date headers.
                                    sort = pageSearch.sortOf(sort)?.timelineSort() ?: TimelineSort.RANDOM,
                                    gridState = timelineGridState,
                                    relativeDayRevision = relativeDayRevision,
                                    onOpen = { openViewer(visible, it.uri, startPositions = pageSearch.startPositions) },
                                    viewKey = "photos",
                                    emptyTitle = noMatch,
                                    mediaSort = pageSearch.sortOf(sort),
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
                                    busy = busy || sortPending || albumSelectionPending || pageSearch.searching,
                                    catalogueEpoch = publishedGallery.epoch,
                                    preserveScrollOnIncremental = if (favouritesOpen) sort.key != MediaSortKey.RANDOM
                                        else publishedGallery.incremental && albumRoute == null,
                                    keepPlaceFor = keepPlaceFor,
                                    picturesAtlasAccess = if (albumRoute == null && !pageSearch.active) ({
                                        galleryAccessCurrent() && publishedGallery.epoch == atlasEpoch &&
                                            readGalleryMediaGrant(context) == grants
                                    }) else null,
                                    onDisplayedSlots = { timelineDisplayed = it },
                                    header = if (headerScrollsWithGrid) ({
                                        Box(Modifier.fillMaxWidth().background(DeepBg)) {
                                            val selecting = batchSelection
                                            // #556: the selection top bar takes the header's place.
                                            if (selecting != null && photosSelecting) {
                                                SamsungSelectionTopBar(
                                                    count = selecting.count,
                                                    allSelected = visible.isNotEmpty() &&
                                                        selecting.count >= visible.size,
                                                    enabled = !batchOperating,
                                                    onToggleAll = {
                                                        val now = batchSelection
                                                        if (now != null && !batchOperating &&
                                                            now.isCurrentFor(visible,
                                                                publishedGallery.epoch,
                                                                galleryAccessCurrent())) {
                                                            batchSelection = now.replaced(toggleAll(
                                                                visible.size, now.uris
                                                            ) { visible.getOrNull(it)?.uri })
                                                        }
                                                    }
                                                )
                                            } else galleryHeader()
                                        }
                                    }) else null,
                                    pinHeader = photosSelecting,
                                    // G zoom ladder (#494): pinch out past three columns
                                    // enters uncropped justified rows; there is no button.
                                    realShapeDayStops = true,
                                    onOriginalProportionsRequested = { request ->
                                        val dayStop = request.destination
                                        if (!originalProportions && galleryAccessCurrent() &&
                                            dayStop != null && dayStop.isDayStop() &&
                                            request.isCurrentFor(publishedGallery.epoch,
                                                visible.size) { visible.getOrNull(it)?.uri }) {
                                            batchSelection = null
                                            pendingSelectionRestore = null
                                            pendingRatioReturn = null
                                            // The existing deferred effect re-checks grant,
                                            // route and URI before scrolling the ratio list.
                                            pendingRatioAnchor = request.focal?.let {
                                                it.itemIndex to it.mediaKey
                                            }
                                            ratioReturnToTimeline = true
                                            completeGesture(GestureTips.Kind.ORIGINAL_PROPORTIONS)
                                            ratioDayStop = dayStop
                                            originalProportions = true
                                        }
                                    },
                                    entryDensity = timelineEntryDensity,
                                    selectedMediaUris = pageSearch.marked ?: batchSelection?.takeIf {
                                        it.isCurrentFor(visible, publishedGallery.epoch,
                                            galleryAccessCurrent())
                                    }?.uris,
                                    onSelectionChange = { uris ->
                                        val selection = batchSelection
                                        if (!batchOperating && pageSearch.marked == null && galleryAccessCurrent()) {
                                            if (selection == null) {
                                                selectionHome = selectionHere
                                                batchSelection = GalleryBatchSelection.of(
                                                    visible, publishedGallery.epoch, uris)
                                            } else if (selection.isCurrentFor(visible,
                                                    publishedGallery.epoch, true)) {
                                                batchSelection = selection.replaced(uris)
                                            }
                                        }
                                    },
                                    onRangeDragSelection = { dragUris ->
                                        val accepted = batchSelection
                                        if (!batchOperating && galleryAccessCurrent() &&
                                            accepted != null &&
                                            accepted.isCurrentFor(visible, publishedGallery.epoch, true) &&
                                            accepted.uris == dragUris) {
                                            completeGesture(GestureTips.Kind.RANGE_SELECT)
                                        }
                                    },
                                    onSquareResizePerformed = { completeGesture(GestureTips.Kind.GRID_SIZE) },
                                    onDayGroupSelection = {
                                        val accepted = batchSelection
                                        if (!batchOperating && galleryAccessCurrent() &&
                                            accepted != null &&
                                            accepted.isCurrentFor(visible, publishedGallery.epoch, true)) {
                                            completeGesture(GestureTips.Kind.DAY_SELECT)
                                        }
                                    },
                                    onMediaToggle = { media ->
                                        val selection = batchSelection
                                        if (!pageSearch.mark(media) && selection != null && !batchOperating &&
                                            selection.isCurrentFor(visible,
                                                publishedGallery.epoch, galleryAccessCurrent())) {
                                            // Samsung: unchecking the last item keeps selection open.
                                            batchSelection = selection.toggledKeepingMode(media)
                                        }
                                    }
                                )
                            }
                        } else {
                            // Key by identity, not Compose's structural List.equals over 150k rows.
                            key(CatalogSourceKey(visible)) {
                                AtlasFeatureGrid(
                                    items = visible, state = photosGridState,
                                    busy = busy || sortPending || albumSelectionPending || pageSearch.searching,
                                    onOpen = { openViewer(visible, it.uri, startPositions = pageSearch.startPositions) },
                                    viewKey = "photos",
                                    emptyText = noMatch ?: "No photos yet",
                                    catalogueEpoch = publishedGallery.epoch,
                                    keepPlaceFor = keepPlaceFor,
                                    onOriginalProportionsRequested = { request ->
                                        if (!originalProportions && !timelineEnabled &&
                                            galleryAccessCurrent() &&
                                            request.destination == GalleryZoomStop.ORIGINAL &&
                                            request.isCurrentFor(publishedGallery.epoch,
                                                visible.size) { visible.getOrNull(it)?.uri }) {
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
                                    selectedMediaUris = pageSearch.marked ?: batchSelection?.takeIf {
                                        it.isCurrentFor(visible, publishedGallery.epoch,
                                            galleryAccessCurrent())
                                    }?.uris,
                                    onSelectionChange = { uris ->
                                        val selection = batchSelection
                                        if (!batchOperating && pageSearch.marked == null && galleryAccessCurrent()) {
                                            if (selection == null) {
                                                selectionHome = selectionHere
                                                batchSelection = GalleryBatchSelection.of(
                                                    visible, publishedGallery.epoch, uris)
                                            } else if (selection.isCurrentFor(visible,
                                                    publishedGallery.epoch, true)) {
                                                batchSelection = selection.replaced(uris)
                                            }
                                        }
                                    },
                                    onMediaToggle = { media ->
                                        val selection = batchSelection
                                        if (!pageSearch.mark(media) && selection != null && !batchOperating &&
                                            selection.isCurrentFor(visible,
                                                publishedGallery.epoch, galleryAccessCurrent())) {
                                            batchSelection = selection.toggledKeepingMode(media)
                                        }
                                    }
                                )
                            }
                        }
                        } // HoldLeavingScreen
                        } // Photos subtree
                        if (perfA1Probe != null) {
                            Box(Modifier.fillMaxSize().drawWithContent {
                                drawContent()
                                if (perfA1Probe.drawGeneration >= 0 &&
                                    albumRoute == null && visible.isNotEmpty() &&
                                    publishedGallery.epoch >= 0L &&
                                    publishedGallery.showable(grants) &&
                                    (publishedGallery.fromCache || perfA1Probe.isWarm)) {
                                    perfA1Probe.noteDraw(publishedGallery.fromCache)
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
                            onBack = { storiesOpen = false },
                            playback = storyPlayback,
                            // #824 B5: Stories leaves for the blank Search tab.
                            onSearchWholeLibrary = {
                                vm.jumpNav()
                                storiesOpen = false
                                overviewSearch.query = ""
                                searchTabStartNs = android.os.SystemClock.elapsedRealtimeNanos()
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
                                    curationRecords.any { it.uri == uri }) openViewer(curationRecords, uri)
                                else Toast.makeText(context,
                                    "This photo is no longer available",
                                    Toast.LENGTH_SHORT).show()
                            },
                            onComparePhotos = { left, right ->
                                val live = currentPhotoDna(photoDna, photoDnaLiveTokensOrNull())
                                val pair = if (live != null && left != right &&
                                    left in live.records && right in live.records) {
                                    listOfNotNull(curationRecords.firstOrNull { it.uri == left },
                                        curationRecords.firstOrNull { it.uri == right })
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
                        val reviewedRows = currentReviewedPeopleCollectionRowsOrNull(
                            collectionCards?.projection, media, renderedPeople,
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
                                            currentReviewedPeopleCollectionRowsOrNull(
                                                collectionCards?.projection, media, renderedPeople,
                                                collectionsGrant, latestHiddenAlbums.value)?.any {
                                                    it.personId == row.personId
                                                } == true, refuse)) {
                                        personBwFolderOnly = false
                                        personEntryStartNs = android.os.SystemClock.elapsedRealtimeNanos()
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
                                collectionsGrant == null && failedInventoryEpoch >= awaitingScopedRefresh &&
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
                                    favourites.state != CollectionSourceState.LOADING &&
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
                            favourites = favouritesLandingMember(favourites.projection, ::dateLabel) {
                                if (actionCurrent()) {
                                    album = FavouritesRoute.PATH
                                    albumVolume = FavouritesRoute.VOLUME
                                    albumSelectedFilter = AlbumMediaFilter.ALL
                                    albumReturnToAlbums = true
                                    tab = 0
                                }
                            },
                            favouritesState = favourites.state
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
                                    // Covers only from the snapshot fenced to this publication.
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
                        KeyboardLeavesForSelection(selection.selecting)
                        // SELECT-2 (#1187): the query stays readable, and at rest, while selecting.
                        Column(Modifier.restsWhileSelecting(selection.selecting)) {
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
                                        discoveryHost.liveHomePeopleForHidden(discovery.status?.displayEpoch,
                                            peopleHiddenGeneration) else null
                                    if (live == null || addedNative.any { key ->
                                            live.people.keys.none { it.value == key }
                                        }) return@filters
                                }
                                searchTab.change(incoming)
                            },
                            onSubmittedQuery = { term ->
                                sceneSubmits++
                                searchTab.submit(term)
                            },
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
                                        discovery.status?.displayEpoch, face.localHex,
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
                            personEntryStartNs = android.os.SystemClock.elapsedRealtimeNanos()
                            personFilter = selectedPerson
                        }
                        }
                        // SORT-1S (#177): there as long as a search is, so the page never jumps while typing.
                        val searchSettled = !busy && !searchPending && !pageSearch.pending
                        if (searchActive) PhotosOrderLine(
                            sort = pageSorts.search(searchTab.searchId),
                            panel = {
                                sceneHost.Panel(
                                    granted = searchGrant != null, epoch = publishedGallery.epoch,
                                    indexProgress = discovery.status?.visual?.let { v ->
                                        val done = v.done; val total = v.total
                                        if (done != null && total != null && done < total) done to total else null
                                    },
                                    onOpenLibraryStatus = { settingsOpen = true },
                                    ranked = pageSorts.search(searchTab.searchId).mediaSort == null,
                                    matches = visible.isNotEmpty())
                            },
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
                            selection = selection)
                        // #644: at rest Search shows only the field, recents and
                        // suggestions; results appear once there is a query.
                        // Key by identity, not Compose's structural List.equals over 150k rows.
                        if (searchActive) key(CatalogSourceKey(visible)) {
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
                            emptyDetail = "Try another word or name."
                        )
                        }
                    }
                    tab == 2 -> {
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
                                people = discovery.status?.people,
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
                                people = discovery.status?.people,
                                hiddenOnly = hiddenOnly,
                                listState = peoplePlaces.mixedUp(hiddenOnly),
                                onBack = {
                                    needsSplittingOpen = false
                                    hiddenNeedsSplittingOpen = false
                                },
                                onOpen = { target ->
                                    val epoch = discovery.status?.people?.permissionEpoch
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
                                people = discovery.status?.people,
                                listState = peoplePlaces.hidden,
                                search = overviewSearch,
                                onBack = { hiddenPeopleOpen = false },
                                onOpen = { nativePersonAlbum = it },
                                onSearchWholeLibrary = { vm.jumpNav(); hiddenPeopleOpen = false; tab = 3 },
                                onOpenNeedsSplitting = { hiddenNeedsSplittingOpen = true }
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
                                discoveryHost, splitVersion, discovery.status?.people)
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
                                    onClick = { hiddenPeopleOpen = true }))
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
                                discoveryHost, discovery.status?.people) {
                                samePersonQueueOpen = false
                            }
                            Column(Modifier.fillMaxSize()) {
                            AtlasCollectionsSections(AtlasCollectionsSection.PEOPLE, onSelectCollectionsSection)
                            val currentImportedRows = currentReviewedPeopleCollectionRowsOrNull(
                                collectionCards?.projection, media, people,
                                collectionsGrant, hiddenAlbums)
                            PeopleHomeScreen(
                                gridState = peoplePlaces.home,
                                tileDensity = nl.atlas.gallery.featurepeopleui.rememberPeopleTileDensity(),
                                compactCover = { photo, coverModifier ->
                                    MediaPreview(photo, coverModifier, ContentScale.Crop, 400)
                                },
                                search = overviewSearch,
                                albumSearch = rememberPeopleAlbumSearch(overviewSearch.active, curationSource,
                                    people, scopedPeople, discovery.status?.people, grants, discoveryHost.changes),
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
                                    personEntryStartNs = android.os.SystemClock.elapsedRealtimeNanos()
                                    personFilter = id
                                },
                                // The host's own single-use face epoch, never the gallery
                                // refresh: a refresh is not face discovery.
                                currentPermissionEpoch = shownRoster?.permissionEpoch ?: discovery.status?.displayEpoch,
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
                                        discoveryHost.liveHomePeopleForHidden(discovery.status?.displayEpoch,
                                            peopleHiddenGeneration)?.people?.get(person)?.name?.let { name ->
                                            nativePersonAlbum = NativePersonAlbumRequest(person, name)
                                        }
                                    }
                                },
                                liveNativePeopleAtAction = {
                                    if (discovery.status?.people == null || !peopleHiddenCurrent()) null
                                    else discoveryHost.liveHomePeopleForHidden(discovery.status?.displayEpoch,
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
                                        discovery.status?.displayEpoch, face.localHex,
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
    /**
     * #1216: pre-read URI from the enclosing tile so a single tile composition
     * does not reconstruct [MediaRecord.uri] multiple times.
     */
    mediaUri: String? = null
) {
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
            publicationEpoch, onImageSize, sharp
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
    onImageSize: ((width: Int, height: Int) -> Unit)?, sharp: Boolean
) {
    val recomposeProbe = LocalGridTileRecompositionProbe.current
    recomposeProbe?.onGridTilePreviewComposed?.invoke(media.id)
    if (recomposeProbe?.legacyFastScrollRead == true) {
        // Test-only baseline arm reproducing the pre-#1216 unconditional fastScroll read.
        ThumbnailPipeline.fastScroll.value
    }
    val context = LocalContext.current
    val probe = ThumbnailPipeline.probe
    val sharpCached = remember(request) {
        request.memoryCacheKey?.let { key ->
            SingletonImageLoader.get(context).memoryCache?.get(MemoryCache.Key(key)) != null
        } == true
    }
    // FLOW-1 (#711): while this level's own size decodes, show a copy the
    // other pinch level already decoded, so a level change never blinks grey.
    val fallbackPixels = nl.atlas.gallery.featuregrid.LocalGridTileFallbackPixels.current
    val fallback = remember(cacheKeyPrefix, pixels, sharpCached, fallbackPixels) {
        if (sharpCached || fallbackPixels == null) null
        else nl.atlas.gallery.featuregrid.cachedGridTileBitmap(context, cacheKeyPrefix,
            fallbackPixels.filter { it != pixels }.toIntArray())
    }
    val microKey = remember(request, media, publicationEpoch, sharpCached, fallback) {
        if (sharpCached || fallback != null || !MicroThumbnails.active) null
        else gridTileMicroMemoryKey(cacheKeyPrefix)
    }
    var micro by remember(microKey) { mutableStateOf(microKey?.let { MicroThumbnails.cached(it) }) }
    // Once asked for, a tile keeps its sharp layer: a fling starting again
    // must never swap a sharp photo back to its micro thumbnail. Reading the
    // initial fastScroll state outside snapshot observation prevents already-
    // sharp tiles from recomposing when a fling starts or ends (#1216).
    var sharpUnlocked by remember(request) { mutableStateOf(false) }
    val sharpRequested = remember(request) { BooleanArray(1) }
    if (!sharpRequested[0] && (sharpCached || microKey == null ||
            (sharp && (sharpUnlocked || !androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
                ThumbnailPipeline.fastScroll.value
            })))) {
        sharpRequested[0] = true
    }
    val showSharp = sharpRequested[0]
    if (!showSharp && sharp) {
        FastScrollSharpWaiter {
            sharpUnlocked = true
        }
    }
    if (microKey != null && micro == null) {
        // A stored micro copy is a cheap first frame. Making a new one is only
        // worth it while the sharp tile waits (fast fling, scrub); otherwise
        // it would decode the photo twice and take CPU from layout work.
        LaunchedEffect(microKey, showSharp) {
            micro = runCatching { MicroThumbnails.load(media, publicationEpoch, generate = !showSharp) }
                .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else null }
        }
    }
    val currentOnImageSize by rememberUpdatedState(onImageSize)
    if (probe != null) {
        SideEffect { probe.record(mediaUri, isMicroLayer = true, hasImage = micro != null) }
    }
    Box(modifier) {
        val shown = fallback ?: micro
        if (shown != null) {
            // Once per tile instance when its picture first exists (not per recomposition).
            LaunchedEffect(shown) { nl.atlas.gallery.featuregrid.PhotoDrawSignal.drawn() }
            val image = remember(shown) { shown.asImageBitmap() }
            Image(image, contentDescription = null, contentScale = scale,
                modifier = Modifier.matchParentSize())
        }
        if (showSharp) {
            AsyncImage(model = request, contentDescription = media.name,
                contentScale = scale, modifier = Modifier.matchParentSize(),
                onState = { state ->
                    probe?.record(mediaUri, isMicroLayer = false, hasImage = state.painter != null)
                    if (state is AsyncImagePainter.State.Success) {
                        nl.atlas.gallery.featuregrid.PhotoDrawSignal.drawn()
                        val image = state.result.image
                        if (image.width > 0 && image.height > 0) currentOnImageSize?.invoke(image.width, image.height)
                    }
                })
        } else if (probe != null) {
            SideEffect { probe.record(mediaUri, isMicroLayer = false, hasImage = false) }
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
