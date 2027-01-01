package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumCoverChoiceProjection
import nl.atlas.gallery.featurealbums.AlbumCoverPageSession
import nl.atlas.gallery.featurealbums.AlbumCoverPreferences
import nl.atlas.gallery.featurealbums.AtlasAlbumCoverChooser
import nl.atlas.gallery.featuresearch.PhotoMemoryChooser

/*
 * APP-SIZE (#2025): call sites lifted out of `AtlasApp()` in MainActivity.kt.
 * AtlasApp() is one JVM method with a hard 64 KB bytecode ceiling, so every
 * large route body lives here as a top-level composable. The `remember` /
 * `rememberSaveable` state owners stay in AtlasApp; a route receives the
 * current values plus the owning MutableState where it must write back, so
 * saved-state keys and lifetimes are unchanged.
 * Guard: test/additive-regressions/app-size-2025.mjs and AtlasAppSizeGuardTest.
 */

/** The pages that have the screen to themselves and need little of AtlasApp; false when none is open. */
@Composable
internal fun shownAlone(
    vm: GalleryViewModel, motion: PageMotion, photos: List<MediaRecord>,
    host: PeopleDiscoveryHost, discovery: PeopleDiscoveryBinding, access: Boolean
): Boolean {
    val memory = vm.memories.choosing
    if (memory != null) PageLayer(motion) { PhotoMemoryChooser(vm.memories, memory, photos) }
    // ONE-14A (#1898): People → Same person?
    else if (vm.navView.value.state.samePersonOpen) PageLayer(motion) {
        // Read here: a scan tick is no business of AtlasApp.
        val status = discovery.status
        SamePersonQueueRoute(host, status?.people, vm.rotation.samePerson,
            restoring = peopleHomeRestoring(access, host.discoveryOptedIn(), status), onClose = vm::closeSamePerson)
    } else return false
    return true
}

/** Full-screen album cover chooser route (outside the Scaffold). */
@Composable
internal fun AtlasCoverChooserRoute(
    coverSessionState: MutableState<AlbumCoverPageSession?>,
    coverPreferencesState: MutableState<AlbumCoverPreferences?>,
    currentSession: AlbumCoverPageSession?,
    currentSource: () -> List<MediaRecord>?,
    media: List<MediaRecord>,
    epoch: Long,
    activePreferences: AlbumCoverPreferences?,
    coverPage: AlbumCoverChoiceProjection?,
    coverPageFailed: Boolean,
) {
    // Full-screen route outside the Scaffold: keep it clear of the status
    // bar, cutout and navigation bar under Android 15+ edge-to-edge.
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val session = currentSession
        if (session == null || currentSource() == null) {
            LaunchedEffect(coverSessionState.value) { coverSessionState.value = null }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Album access changed", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val bucket = AlbumBucketKey(session.route.volumeName,
                session.route.relativePath)
            val selectedCover = activePreferences
                ?.preferredCoverByBucket?.get(bucket)
            if (coverPageFailed) {
                Column(Modifier.fillMaxSize().padding(28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't load album cover choices",
                        style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(12.dp))
                    Text("Your photos haven't been changed.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { coverSessionState.value = null }) {
                        Text("Back to Albums")
                    }
                }
            } else AtlasAlbumCoverChooser(
                projection = coverPage,
                authorizedSource = media,
                accessEpoch = epoch,
                route = session.route,
                pageCursor = session.cursor,
                selectedCoverUri = selectedCover,
                isLoading = coverPage == null,
                coverRenderer = { record, modifier ->
                    MediaPreview(record, modifier, ContentScale.Crop, 400)
                },
                onDismiss = { coverSessionState.value = null },
                onChoose = { choice ->
                    if (coverSessionState.value === session && currentSource() === media) {
                        val existing = activePreferences
                            ?: AlbumCoverPreferences.start(media, epoch)
                        val chosen = existing.chooseOrNull(
                            coverPage, choice, media, epoch, session.route)
                        if (chosen != null) {
                            coverPreferencesState.value = chosen
                            coverSessionState.value = null
                        }
                    }
                },
                onRestoreAutomatic = if (selectedCover != null) ({
                    if (coverSessionState.value === session && currentSource() === media) {
                        val updated = activePreferences?.clearOrNull(bucket, media, epoch)
                        if (updated != null) {
                            coverPreferencesState.value = updated
                            coverSessionState.value = null
                        }
                    }
                }) else null,
                onOlderPage = { requested ->
                    if (coverSessionState.value === session && currentSource() === media) {
                        val next = session.olderOrNull(coverPage, media, epoch, session.route)
                        if (next?.cursor == requested) coverSessionState.value = next
                    }
                },
                onPreviousPage = {
                    if (coverSessionState.value === session && currentSource() === media) {
                        session.newerOrNull(media, epoch, session.route)
                            ?.let { coverSessionState.value = it }
                    }
                }
            )
        }
    }
}
