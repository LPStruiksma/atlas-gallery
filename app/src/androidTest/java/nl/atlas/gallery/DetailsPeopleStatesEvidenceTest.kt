package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.sampleOnFrames
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * DETAILS-PEOPLE (#1802) brief states, rendered on the real Details surface
 * (no player, so a video's Details render like the app's): a photo with two
 * named people, a photo with one unnamed group, a video with one person, an
 * unscanned photo, and People off. Light 100 %, dark 100 %, dark 200 %.
 * Invented faces drawn in code; no real person or photo.
 */
@RunWith(AndroidJUnit4::class)
class DetailsPeopleStatesLightEvidenceTest : DetailsPeopleStatesEvidence(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class DetailsPeopleStatesDarkEvidenceTest : DetailsPeopleStatesEvidence(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class DetailsPeopleStatesDark200EvidenceTest : DetailsPeopleStatesEvidence(dark = true, fontScale = 2f)

abstract class DetailsPeopleStatesEvidence(private val dark: Boolean, private val fontScale: Float) {
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(rule)
    private val suffix = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    private fun uid(n: Int) = n.toString(16).padStart(32, '0')
    private fun face(skin: Int, hair: Int) = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(0xFF5C6B7A.toInt())
        paint.color = hair; canvas.drawCircle(80f, 70f, 58f, paint)
        paint.color = skin; canvas.drawOval(34f, 40f, 126f, 150f, paint)
        paint.color = 0xFF222222.toInt()
        canvas.drawCircle(62f, 88f, 6f, paint); canvas.drawCircle(98f, 88f, 6f, paint)
    }.asImageBitmap()

    private val ada = PhotoPerson.Named("e", uid(1), PersonKey("native-ada"), "Ada")
    private val bram = PhotoPerson.Named("e", uid(2), PersonKey("native-bram"), "Bram")
    private val unknown = PhotoPerson.Unnamed("e", uid(3), uid(3))
    private val crops by lazy { mapOf(
        uid(1) to face(0xFFE8C4A0.toInt(), 0xFF3B2A20.toInt()),
        uid(2) to face(0xFFC69C72.toInt(), 0xFF111111.toInt()),
        uid(3) to face(0xFFF1D3B5.toInt(), 0xFFB8862F.toInt())) }

    private fun record(id: Long, name: String, video: Boolean = false) = MediaRecord(
        id = id, uri = "content://media/external_primary/${if (video) "video" else "images"}/media/$id",
        name = name, relativePath = "DCIM/Camera/", sizeBytes = 2_400_000L,
        takenAtMillis = 1_733_486_400_000L, isVideo = video, durationMillis = if (video) 12_000L else 0L,
        widthPixels = 4000, heightPixels = 3000)

    /** One medium's Details with [people] (null = People off) and its scan state. */
    private fun show(media: MediaRecord, people: List<PhotoPerson>?, checked: Boolean = true) {
        val port = ViewerPhotoPeople(
            changes = MutableStateFlow(0L), load = { people },
            crop = { crops[it.face] }, onOpen = {}, onName = { _, _ -> false },
            checked = { checked })
        val reader = ViewerDimensionsReader { _, _ -> ViewerDimensions(4000, 3000) }
        rule.setContent {
            CompositionLocalProvider(LocalViewerDimensionsReader provides reader) {
                AtlasEvidenceHarness(edgeToEdge = true, dark = dark) {
                    ViewerDetailsSurface(media, Modifier.fillMaxSize(), photoPeople = port,
                        fullScreen = true)
                }
            }
        }
        rule.waitForIdle()
        sampleOnFrames(frames = 3) { }
    }

    private fun awaitTag(tag: String) = rule.awaitThat(tag, 8_000) { rule.exists(hasTestTag(tag)) }

    @Test fun photoWithTwoNamedPeople() {
        show(record(11, "Fictional-picnic.jpg"), listOf(ada, bram))
        awaitTag("atlas-details-people")
        rule.onNodeWithTag("atlas-details-people").performScrollTo()
        rule.onNodeWithText("Ada").assertExists()
        rule.onNodeWithText("Bram").assertExists()
        saveUiEvidence("details-people-1802-$suffix-two-named.png")
    }

    @Test fun photoWithOneUnnamedGroup() {
        show(record(12, "Fictional-street.jpg"), listOf(unknown))
        awaitTag("atlas-details-people")
        rule.onNodeWithTag("atlas-details-people").performScrollTo()
        rule.onAllNodesWithTag("atlas-details-person-add", useUnmergedTree = true).assertCountEquals(1)
        saveUiEvidence("details-people-1802-$suffix-one-unnamed.png")
    }

    @Test fun videoWithOnePerson() {
        show(record(13, "Fictional-birthday.mp4", video = true), listOf(ada))
        awaitTag("atlas-details-people")
        rule.onNodeWithTag("atlas-details-people").performScrollTo()
        rule.onNodeWithText("Ada").assertExists()
        saveUiEvidence("details-people-1802-$suffix-video-one.png")
    }

    @Test fun unscannedPhotoSaysNotCheckedYet() {
        show(record(14, "Fictional-new.jpg"), emptyList(), checked = false)
        awaitTag("atlas-details-people-not-checked")
        rule.onNodeWithTag("atlas-details-people-not-checked").performScrollTo()
        saveUiEvidence("details-people-1802-$suffix-not-checked.png")
    }

    @Test fun peopleOffShowsNoPeopleRow() {
        show(record(15, "Fictional-off.jpg"), null, checked = false)
        rule.waitForIdle()
        assertFalse(rule.exists(hasTestTag("atlas-details-people")) ||
            rule.exists(hasTestTag("atlas-details-people-not-checked")))
        saveUiEvidence("details-people-1802-$suffix-people-off.png")
    }
}
