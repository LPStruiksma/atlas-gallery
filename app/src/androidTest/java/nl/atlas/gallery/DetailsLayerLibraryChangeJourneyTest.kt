package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.onMainThread
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * KEEP-1 (#2181), real MainActivity on invented PNGs: a place opened from Details
 * stays open while the photo library changes underneath it, the next place still
 * opens, and a changed or lost photo permission still closes every place at once.
 */
@RunWith(AndroidJUnit4::class)
class DetailsLayerLibraryChangeJourneyTest {
    private val target: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fixtures = DetailsFolderFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixtures).around(compose)

    private val day = hasTestTag("atlas-details-layer-day")
    private val folder = hasTestTag("atlas-details-folder-album")
    private val nested = hasTestTag("atlas-details-layer-photo")

    @After fun unfreezeRotation() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0)
        automation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
    }

    @Test fun aNewPhotoKeepsTheOpenPlaceAndTheNextOneStillOpens() {
        val original = fixtures.folderIds[0]
        openDetailsOf(original)

        // The day page takes the new photo in without ever closing.
        openFromDetails("atlas-details-open-day", day)
        shown("day item", hasTestTag("atlas-ratio-media-$original-photo") and hasAnyAncestor(day))
        val first = insertKeepOnePhoto(target, DetailsFolderFixtures.OTHER_PATH, order = 10)
        compose.awaitWhileOpen("new photo on the open day page", day) {
            compose.exists(hasTestTag("atlas-ratio-media-$first-photo") and hasAnyAncestor(day))
        }
        back()
        gone("day page", day)
        detailsOf(original)

        // The second place opens after that change (it used to do nothing), and
        // stays open for the next change and for both rotations after it.
        openFromDetails("atlas-details-open-folder", folder)
        val second = insertKeepOnePhoto(target, DetailsFolderFixtures.FOLDER_PATH, order = 11)
        val inFolder = hasTestTag("atlas-grid-media-$second-photo") and hasAnyAncestor(folder)
        compose.awaitWhileOpen("new photo in the open folder", folder) { compose.exists(inFolder) }
        rotateTo(landscape = true)
        shown("folder in landscape", folder)
        rotateTo(landscape = false)
        shown("folder back in portrait", folder)
        shown("folder content after rotation", inFolder)

        // A deletion elsewhere keeps it too; then Back returns to the same photo.
        deletePhoto(first)
        compose.awaitWhileOpen("deletion published", folder) { !published(first) }
        compose.waitForIdle()
        shown("folder after an unrelated deletion", folder)
        back()
        gone("folder", folder)
        detailsOf(original)
    }

    @Test fun aNewPhotoKeepsTheScrollPositionOfTheOpenFolder() {
        val more = (0 until 48).map { insertKeepOnePhoto(target, DetailsFolderFixtures.FOLDER_PATH, order = 20 + it) }
        val original = fixtures.folderIds[0]
        compose.awaitThat("the whole folder is in the library", 60_000L) { more.all(::published) }
        openDetailsOf(original)
        openFromDetails("atlas-details-open-folder", folder)
        val middle = hasTestTag("atlas-grid-media-${more[30]}-photo")
        shown("folder grid", hasTestTag("atlas-feature-grid") and hasAnyAncestor(folder))
        compose.onNode(hasTestTag("atlas-feature-grid") and hasAnyAncestor(folder))
            .performScrollToNode(middle)
        compose.waitForIdle()
        fun top() = compose.onNode(middle and hasAnyAncestor(folder)).fetchSemanticsNode().positionInRoot
        val before = top()
        assertFalse("the folder is scrolled away from its first photo",
            compose.exists(hasTestTag("atlas-grid-media-$original-photo") and hasAnyAncestor(folder)))

        val added = insertKeepOnePhoto(target, DetailsFolderFixtures.FOLDER_PATH, order = 90)
        compose.awaitWhileOpen("the folder counts the new photo", folder) {
            published(added) && compose.exists(hasText("52 items") and hasAnyAncestor(folder))
        }
        compose.waitForIdle()
        assertEquals("same photo at the same place", before, top())
    }

    @Test fun deletingThePhotoOnScreenStepsBackOnePlaceOnly() {
        val original = fixtures.folderIds[0]
        val sibling = fixtures.folderIds[1]
        openDetailsOf(original)
        openFromDetails("atlas-details-open-folder", folder)
        val tile = hasTestTag("atlas-grid-media-$sibling-photo") and hasAnyAncestor(folder)
        shown("sibling in the folder", tile)
        compose.tap(tile)
        shown("sibling opened from the folder", nested)

        // An unrelated photo leaves the nested viewer alone.
        val added = insertKeepOnePhoto(target, DetailsFolderFixtures.OTHER_PATH, order = 12)
        compose.awaitWhileOpen("unrelated photo published", nested) { published(added) }
        compose.waitForIdle()
        shown("nested photo after an unrelated change", nested)

        deletePhoto(sibling)
        compose.awaitThat("the deleted photo's viewer steps back", 60_000L) { !compose.exists(nested) }
        shown("the folder below it", folder)
        gone("deleted photo in the folder", tile)
        back()
        gone("folder", folder)
        detailsOf(original)
    }

    @Test fun aChangedPhotoPermissionClosesEveryPlaceAtOnce() =
        permissionChangeCloses(setOf(Manifest.permission.READ_MEDIA_VIDEO))

    @Test fun aRevokedPhotoPermissionClosesEveryPlaceAtOnce() = permissionChangeCloses(setOf(
        Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))

    /**
     * Android kills the process on a real revoke, test included, so the app's own
     * permission check is answered as if [denied] had been taken away.
     */
    private fun permissionChangeCloses(denied: Set<String>) {
        openDetailsOf(fixtures.folderIds[0])
        openFromDetails("atlas-details-open-folder", folder)
        val tile = hasTestTag("atlas-grid-media-${fixtures.folderIds[1]}-photo") and hasAnyAncestor(folder)
        shown("sibling in the folder", tile)
        compose.tap(tile)
        shown("nested photo", nested)

        // Leaving and returning with the same permission closes nothing.
        leaveAndReturn()
        shown("nested photo after leaving and returning", nested)

        // #1209: the pictures decoded so far go with the permission, every size of them.
        val scope = decodedImageFence.generation.value
        val pictures = onMainThread {
            ViewModelProvider(compose.activity)[GalleryViewModel::class.java].publishedInventory.value.items
        }.mapNotNull { it.presentationCacheKeyPrefixOrNull(scope) }
        fun kept() = coil3.SingletonImageLoader.get(target).memoryCache!!.keys
            .filter { key -> pictures.any { key.key.startsWith(it) } }
        // A decode still running would store its picture, out of reach, after the caches were emptied.
        var seen = emptySet<Any>()
        var since = android.os.SystemClock.uptimeMillis()
        compose.awaitThat("the pictures of these pages are decoded", 30_000L) {
            val now = kept().toSet<Any>()
            if (now != seen) { seen = now; since = android.os.SystemClock.uptimeMillis() }
            now.isNotEmpty() && android.os.SystemClock.uptimeMillis() - since > 1_500L
        }

        withDeniedPermissions(denied) {
            leaveAndReturn()
            compose.awaitThat("every place is closed", 30_000L) {
                !compose.exists(nested) && !compose.exists(folder)
            }
            assertTrue("no later screen can ask for them", decodedImageFence.generation.value > scope)
            assertEquals("decoded under the old permission", emptyList<Any>(), kept())
        }
    }

    private fun leaveAndReturn() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    private fun withDeniedPermissions(denied: Set<String>, block: () -> Unit) {
        val base = ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }
        val hosts = listOf<ContextWrapper>(compose.activity, compose.activity.application)
        val real = hosts.map { base.get(it) as Context }
        onMainThread { hosts.zip(real).forEach { (host, context) -> base.set(host, DeniedContext(context, denied)) } }
        try {
            assertFalse("the app sees the permission as taken away",
                readGalleryMediaGrant(compose.activity).videos)
            block()
        } finally {
            onMainThread { hosts.zip(real).forEach { (host, context) -> base.set(host, context) } }
        }
    }

    private class DeniedContext(base: Context, private val denied: Set<String>) : ContextWrapper(base) {
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
            if (permission in denied) PackageManager.PERMISSION_DENIED
            else super.checkPermission(permission, pid, uid)
        override fun checkSelfPermission(permission: String): Int =
            if (permission in denied) PackageManager.PERMISSION_DENIED
            else super.checkSelfPermission(permission)
    }

    private fun openDetailsOf(id: Long) {
        shown("Photos", hasTestTag("atlas-nav-photos"))
        shown("fixture in Pictures", hasTestTag("atlas-timeline-media-$id"))
        compose.onNodeWithTag("atlas-timeline-grid")
            .performScrollToNode(hasTestTag("atlas-timeline-media-$id"))
        compose.tap(hasTestTag("atlas-timeline-media-$id"))
        shown("viewer", hasTestTag("atlas-viewer-details-open"))
        compose.tap(hasTestTag("atlas-viewer-details-open"))
        shown("Details", hasTestTag("atlas-viewer-details"))
    }

    private fun openFromDetails(tag: String, place: SemanticsMatcher) {
        shown(tag, hasTestTag(tag))
        compose.tap(hasTestTag(tag))
        shown("place opened by $tag", place)
    }

    private fun detailsOf(id: Long) {
        shown("Details after Back", hasTestTag("atlas-viewer-details"))
        shown("Details of the same photo",
            hasTestTag("atlas-details-value-Name") and hasText(fixtures.nameOf(id)))
    }

    private fun published(id: Long): Boolean = compose.activity.hasPublished(id)

    private fun deletePhoto(id: Long) {
        assertEquals("deleted fixture $id", 1, target.contentResolver.delete(
            ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), null, null))
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun rotateTo(landscape: Boolean) {
        val before = System.identityHashCode(compose.activity)
        InstrumentationRegistry.getInstrumentation().uiAutomation.setRotation(
            if (landscape) android.app.UiAutomation.ROTATION_FREEZE_90
            else android.app.UiAutomation.ROTATION_FREEZE_0)
        compose.waitUntil(30_000L) {
            compose.activityRule.scenario.state == Lifecycle.State.RESUMED &&
                System.identityHashCode(compose.activity) != before
        }
        compose.waitUntil(30_000L) {
            val root = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
                .maxByOrNull { it.boundsInRoot.width * it.boundsInRoot.height }?.boundsInRoot
            root != null && (root.width > root.height) == landscape
        }
        compose.awaitWindowSettled()
        compose.waitForIdle()
    }

    private fun shown(what: String, matcher: SemanticsMatcher) =
        compose.awaitThat(what, 60_000L) { compose.exists(matcher, useUnmergedTree = true) }

    private fun gone(what: String, matcher: SemanticsMatcher) =
        compose.awaitThat("$what gone", 30_000L) { !compose.exists(matcher, useUnmergedTree = true) }
}

/** The same for a person page, over a synthetic People index with full photo access. */
@RunWith(AndroidJUnit4::class)
class DetailsPersonLibraryChangeJourneyTest :
    SyntheticPersonDetailsJourney(dark = false, fontScale = 1f, photoGrantToken = "synthetic-full-grant") {

    @Test fun aNewPhotoKeepsThePersonPageAndTheNextPlaceStillOpens() {
        scanAndNameOnePerson()
        val first = ids.first()
        val person = hasTestTag("atlas-details-layer-person")
        compose.tap(hasTestTag("atlas-nav-photos"))
        shown("fixture in Pictures", hasTestTag("atlas-timeline-media-$first"))
        compose.onNodeWithTag("atlas-timeline-grid")
            .performScrollToNode(hasTestTag("atlas-timeline-media-$first"))
        compose.tap(hasTestTag("atlas-timeline-media-$first"))
        shown("viewer", hasTestTag("atlas-viewer-details-open"))
        compose.tap(hasTestTag("atlas-viewer-details-open"))
        shown("the named person in Details", hasText(PERSON_NAME))
        tapThePerson()
        shown("person page", person)
        val photo = hasTestTag("atlas-timeline-media-$first") and hasAnyAncestor(person)
        shown("the person's photo", photo)

        // Two unrelated photos arrive: the page and its photos never leave the screen.
        for (order in 1..2) {
            val added = insertKeepOnePhoto(target, FOLDER, order)
            compose.awaitWhileOpen("unrelated photo $order published", person) {
                assertTrue("the person's photos stay on the page", compose.exists(photo))
                compose.activity.hasPublished(added)
            }
            compose.waitForIdle()
            shown("person page after unrelated photo $order", person)
        }

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        gone("person page", person)
        shown("Details of the same photo",
            hasTestTag("atlas-details-value-Name") and hasText(names.getValue(first)))

        // The second tap from the same Details used to do nothing.
        shown("day target", hasTestTag("atlas-details-open-day"))
        compose.tap(hasTestTag("atlas-details-open-day"))
        shown("day page", hasTestTag("atlas-details-layer-day"))
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        gone("day page", hasTestTag("atlas-details-layer-day"))
        shown("the person is still in Details", hasTestTag("atlas-details-person-1"))
        tapThePerson()
        shown("person page again", person)
    }

    /** The people row scrolls sideways inside the Details sheet, so bring the row itself up first. */
    private fun tapThePerson() {
        compose.onNodeWithTag("atlas-details-people").performScrollTo()
        compose.tap(hasTestTag("atlas-details-person-1"))
    }
}

/** Waits for [condition] and fails at the first look at which [place] is not open. */
private fun ComposeTestRule.awaitWhileOpen(what: String, place: SemanticsMatcher, condition: () -> Boolean) =
    awaitThat(what, 60_000L) {
        assertTrue("$what: the open place closed", exists(place))
        condition()
    }

/** The library publication the real screen is drawing from. */
private fun MainActivity.hasPublished(id: Long): Boolean = onMainThread {
    ViewModelProvider(this)[GalleryViewModel::class.java].publishedInventory.value.items
        .any { ContentUris.parseId(Uri.parse(it.uri)) == id && !it.isVideo }
}

/**
 * One plain drawn photo, on the fixtures' day and older than them by [order] minutes.
 * The folder is one of the fixtures' own, so their rule deletes it again.
 */
private fun insertKeepOnePhoto(context: Context, folder: String, order: Int): Long {
    val days = if (folder == SyntheticPersonDetailsJourney.FOLDER) 4L else 3L
    val taken = java.time.LocalDate.now().plusDays(days).atTime(11, 0)
        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() - order * 60_000L
    // The scanner can drop DATE_TAKEN on a PNG; a camera-style name keeps the day and order.
    val name = "IMG_" + java.time.Instant.ofEpochMilli(taken).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".png"
    val resolver = context.contentResolver
    val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, folder)
        put(MediaStore.Images.Media.DATE_TAKEN, taken)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    })) { "Could not create photo $order" }
    val bitmap = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.rgb(60 + order * 2 % 180, 90, 160))
    try {
        requireNotNull(resolver.openOutputStream(uri)).use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    } finally { bitmap.recycle() }
    resolver.update(uri, ContentValues().apply {
        put(MediaStore.MediaColumns.IS_PENDING, 0)
        put(MediaStore.Images.Media.DATE_TAKEN, taken)
    }, null, null)
    return ContentUris.parseId(uri)
}
