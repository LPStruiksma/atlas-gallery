package nl.atlas.gallery

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featurepersistence.NativePeopleNamesPreview

/**
 * State of `AtlasApp()` that starts empty and goes away with the screen (not saved, not kept over
 * a rotation). One object on purpose: `AtlasApp()` runs with it as its receiver, so its lambdas
 * capture this object and not every state by itself. A lambda becomes a JVM method with one
 * parameter for each value it captures; past 255 the app does not start, and the compiler does
 * not say so.
 *
 * Put a new `var x by remember { mutableStateOf(...) }` of `AtlasApp()` here when its first value
 * needs nothing from the screen. It is read and written by the same plain name.
 */
internal class AtlasAppState(
    /** #1648: whether Android asks before a delete, restore or move, and the one offer to end that. */
    val mediaManagement: MediaManagement
) {
    var pendingScopedGrant by mutableStateOf<GalleryMediaGrant?>(null)
    var photoDnaVerifying by mutableStateOf(false)
    var albumOrderRevision by mutableLongStateOf(0L)
    var trashOwnBar by mutableStateOf(false)
    var trashPreflightPending by mutableStateOf(false)
    val declutterRounds = DeclutterRounds()
    var nativeFailed by mutableStateOf(false)
    /** CREATE-1 (#1596): the photos the Create sheet is open for. */
    var createSheetUris by mutableStateOf<List<String>?>(null)
    /** YEARS-1 (#586): "Through the years" on a person's page and in Stories. */
    val years = YearsStories()
    /** #568 selection More: which picker is open. */
    var albumPicker by mutableStateOf<AlbumTransferMode?>(null)

    // Only monotonic start ticks are retained, never query text or identities.
    var peopleTabStartNs by mutableLongStateOf(0L)

    // People tools in Settings.
    var confirmNamesExport by mutableStateOf(false)
    var pendingNamesImport by mutableStateOf<Pair<Uri, NativePeopleNamesPreview>?>(null)

    // INSIGHT-1 (#587): the last good result, whether the newest read failed, and Retry.
    var insightsResult by mutableStateOf<InsightsHolder?>(null, referentialEqualityPolicy())
    var insightsFailed by mutableStateOf(false)
    /** False while [insightsResult] is that of an earlier library. */
    var insightsCurrent by mutableStateOf(false)
    var insightsRetry by mutableIntStateOf(0)

    // The way from an open photo back to its place in the grid (#23, VIEW-R1 #1840).
    var viewerReturnScopeAtOpen by mutableStateOf<String?>(null)
    var sharedPhotoOrigin by mutableStateOf<SharedPhotoOrigin?>(null)
    var lastSettledViewerUri by mutableStateOf<String?>(null)
    var viewerExitShared by mutableStateOf(false)
    var pendingViewerReturn by mutableStateOf<PendingViewerReturn?>(null, referentialEqualityPolicy())
    var pendingRatioReturn by mutableStateOf<PendingViewerReturn?>(null, referentialEqualityPolicy())
    var pendingRatioAnchor by mutableStateOf<Pair<Int, String>?>(null)
}
