package nl.atlas.gallery

import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * KEEP-2 (#2266): one search while the library changes under it three times, each time through Android
 * itself: a result becomes a favourite, another goes to the trash, and a matching photo comes in. After
 * each of them the words, the filter and the other results are still there. What the JVM tests
 * (SearchLibraryChangeJvmTest) cannot show is Android's own consent and MediaStore's own notices.
 */
@RunWith(AndroidJUnit4::class)
class SearchLibraryChangeJourneyTest : SearchSelectionJourney(dark = false, fontScale = 1f, look = "light") {
    private var added: Uri? = null

    @After fun removeTheAddedPhoto() {
        added?.let { target.contentResolver.delete(it, null, null) }
    }

    @Test fun theSearchStaysThroughAFavouriteATrashedResultAndANewPhoto() {
        assumeTrue("Android asks per photo from API 30", Build.VERSION.SDK_INT >= 30)
        val ids = search(KeyboardAfter.Hidden)
        compose.tap(PHOTOS)
        awaitTheSearch("the filter", ids)
        frame("search")

        hold(ids[1])
        awaitChosen(listOf(ids[1]))
        compose.tap(hasTestTag("atlas-selection-more"))
        compose.waitForNode(hasTestTag("atlas-selection-more-favourite"), WAIT_MS, useUnmergedTree = true)
        compose.tap(hasTestTag("atlas-selection-more-favourite"), useUnmergedTree = true)
        allowUntil("one favourite") { favourites(ids) == listOf(ids[1]) }
        awaitTheSearch("a favourite", ids)
        frame("favourite")

        hold(ids[2])
        awaitChosen(listOf(ids[2]))
        compose.tap(hasTestTag("atlas-selection-trash"))
        allowUntil("one photo in the trash") { trashed(ids) == listOf(ids[2]) }
        awaitTheSearch("a trashed result", ids - ids[2])
        frame("trashed")

        val new = addMatchingPhoto()
        awaitTheSearch("a new photo", listOf(new) + (ids - ids[2]))
        frame("new-photo")
    }

    /** The words, the filter and exactly these results, and the same once the page has come to rest. */
    private fun awaitTheSearch(after: String, ids: List<Long>) {
        fun holds() = compose.exists(FIELD and hasText(WORD)) && compose.exists(PHOTOS and CHOSEN) && results() == ids
        compose.awaitThat("after $after: the words $WORD, the Photos filter and the results $ids", WAIT_MS, ::holds)
        compose.awaitScreenStill("the search after $after")
        assertEquals("the results after $after", ids, results())
        compose.awaitThat("the words and the filter after $after", condition = ::holds)
    }

    private fun frame(state: String) {
        compose.awaitScreenStill("keep-2266-journey-$state-light")
        saveUiEvidence("keep-2266-journey-$state-light.png")
    }

    /** An invented photo in the album that is searched for, newer than the others. */
    private fun addMatchingPhoto(): Long {
        val taken = System.currentTimeMillis()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, datedPngName(taken, "KEEP_2266_NEW"))
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-$WORD/")
            put(MediaStore.MediaColumns.DATE_TAKEN, taken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(target.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
            "MediaStore took no new photo: $values"
        }
        added = uri
        val bitmap = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(0x8E, 0x44, 0x9B)) }
        requireNotNull(target.contentResolver.openOutputStream(uri)) { "no stream for $uri" }.use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "the new photo was not written" }
        }
        target.contentResolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.MediaColumns.DATE_TAKEN, taken)
        }, null, null)
        return ContentUris.parseId(uri)
    }

    private companion object {
        val PHOTOS = hasTestTag("atlas-search-kind-PHOTOS")
        val CHOSEN = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
    }
}
