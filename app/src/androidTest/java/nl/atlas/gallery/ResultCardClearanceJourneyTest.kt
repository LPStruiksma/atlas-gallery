package nl.atlas.gallery

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.LocalAtlasResultClearance
import nl.atlas.gallery.featuredesign.holdsResultRoom
import nl.atlas.gallery.featuredesign.rememberAtlasResultClearance
import nl.atlas.gallery.featuredesign.reportsResultCards
import nl.atlas.gallery.featureorganization.EmptyFolderRegistry
import nl.atlas.gallery.featureorganization.PreferencesEmptyFolderStore
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #2200 in the real Activity at the S24+ size: "Folder deleted" lies above the pill for eight
 * seconds, and while it is there the last row of Albums, Collections and Pictures scrolls clear
 * of it and opens on the first tap. The card comes from deleting an empty folder, which is a line
 * in Atlas's own list: no photo and no Android dialog is involved. Invented PNGs only.
 * Manifest: scripts/ui-evidence.d/2200-result-card-clearance.txt.
 */
@RunWith(AndroidJUnit4::class)
class ResultCardClearanceJourneyTest : ResultCardClearanceJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class ResultCardClearanceDark200JourneyTest : ResultCardClearanceJourney(dark = true, fontScale = 2f)

abstract class ResultCardClearanceJourney(dark: Boolean, fontScale: Float) {
    private val fixtures = ClearanceFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val look = if (dark) "dark200" else "light"

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    @Test fun lastRowsStayReachableWhileTheResultIsUp() {
        // 1. Albums, where the delete lands: header and pill stay free, the last folder opens.
        deleteEmptyFolder(FOLDERS[0])
        val card = compose.boundsOf(CARD)
        compose.onAllNodes(hasTestTag("atlas-scrolling-header")).fetchSemanticsNodes().firstOrNull()?.let {
            assertTrue("header ${it.boundsInRoot} card $card", it.boundsInRoot.bottom <= card.top)
        }
        assertTrue(card.bottom <= compose.boundsOf("atlas-nav-pill").top)
        compose.swipeToEnd("atlas-album-grid")
        compose.assertClearOfTheCard("atlas-album-card", "result-card-2200-$look-albums.png")
        compose.assertCardIsUp()
        compose.onAllNodesWithTag("atlas-album-card").onLast().performClick()
        compose.awaitThat("the last folder's page") { !compose.exists(hasTestTag("atlas-album-grid")) }
        back()
        compose.awaitThat("Albums again") { compose.exists(hasTestTag("atlas-album-grid")) }

        // 2. The same card carried to the Collections landing.
        deleteEmptyFolder(FOLDERS[1])
        compose.tap(hasTestTag("atlas-nav-albums")) { compose.exists(hasTestTag("atlas-collections-landing")) }
        compose.swipeToEnd("atlas-collections-list")
        compose.assertClearOfTheCard("atlas-collections-trash-row", "result-card-2200-$look-collections.png")
        compose.assertCardIsUp()
        compose.tap(hasTestTag("atlas-collections-trash-row")) { compose.exists(hasTestTag("atlas-trash")) }
        back()

        // 3. Pictures. The way down is made first, so the card's eight seconds go to its last row.
        openPictures()
        compose.swipeToEnd("atlas-timeline-grid")
        deleteEmptyFolder(FOLDERS[2])
        openPictures()
        compose.swipeToEnd("atlas-timeline-grid")
        val oldest = compose.lastTile()
        compose.assertClearOfTheCard(oldest, "result-card-2200-$look-pictures.png")
        compose.assertCardIsUp()
        compose.tap(hasTestTag(oldest)) { compose.exists(hasTestTag("atlas-viewer")) }
    }

    private fun openPictures() =
        compose.tap(hasTestTag("atlas-nav-photos")) { compose.exists(hasTestTag("atlas-timeline-grid")) }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun deleteEmptyFolder(name: String) {
        // The previous result says "Folder deleted" too, and covers the lowest rows while it is up.
        compose.awaitThat("the previous result to leave", 60_000L) { !compose.exists(hasTestTag(CARD)) }
        compose.openAlbumsSection()
        val folder = hasTestTag("atlas-album-card") and hasText(name, substring = true)
        compose.awaitThat("folder card $name", 60_000L) {
            runCatching { compose.onNodeWithTag("atlas-album-grid").performScrollToNode(folder) }.isSuccess
        }
        // The card's own click action: a scrolled card can sit under the floating slab.
        compose.onNode(folder).performSemanticsAction(SemanticsActions.OnClick)
        compose.awaitThat("folder page $name", 60_000L) {
            compose.exists(hasTestTag("atlas-header-title") and hasText(name))
        }
        compose.tap(hasTestTag("atlas-header-more")) { compose.exists(hasTestTag("atlas-empty-folder-delete")) }
        compose.tap(hasTestTag("atlas-empty-folder-delete")) {
            compose.exists(hasTestTag("atlas-selection-result-text") and hasText("Folder deleted")) &&
                compose.exists(hasTestTag("atlas-album-grid"))
        }
        compose.waitForIdle()
    }

    private companion object {
        val FOLDERS = listOf("ATLAS-Room-One", "ATLAS-Room-Two", "ATLAS-Room-Three")
    }

    /**
     * Three empty folders in Atlas's own list, and enough invented squares from 2001 to scroll
     * Pictures and to be its last row. Everything made here is removed afterwards.
     */
    private class ClearanceFixtures : TestRule {
        private lateinit var context: Context
        private val made = mutableListOf<Uri>()

        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                context = instrumentation.targetContext
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
                }
                clearGalleryInventoryCacheForTest(context)
                clearFolders()
                try {
                    val registry = EmptyFolderRegistry(PreferencesEmptyFolderStore.of(context))
                    FOLDERS.forEach { registry.create(it, emptyList()) }
                    check(registry.entries().size == FOLDERS.size) { "folders kept: ${registry.entries()}" }
                    repeat(PHOTOS) { insert(it) }
                    base.evaluate()
                } finally {
                    made.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
                    clearFolders()
                }
            }
        }

        private fun clearFolders() {
            context.getSharedPreferences(PreferencesEmptyFolderStore.FILE, Context.MODE_PRIVATE)
                .edit().clear().commit()
        }

        private fun insert(index: Int) {
            val taken = 991_396_800_000L - index * 60_000L // 1 June 2001, noon UTC
            val uri = requireNotNull(context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "atlas-2200-${System.nanoTime()}-$index.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ATLAS-Room-Photos/")
                    put(MediaStore.Images.Media.DATE_TAKEN, taken)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })) { "Could not create fixture $index" }
            made += uri
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.HSVToColor(floatArrayOf(index * 47f % 360f, .35f, .85f)))
            try {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                bitmap.recycle()
            }
            context.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null)
        }

        private companion object {
            const val PHOTOS = 45
        }
    }
}

/**
 * #2200 People: its page is padded above the bar by the host, so it only adds the card's room.
 * The emulator's library has no people, so this mounts the real page, card and pill with invented
 * names and painted stills.
 */
@RunWith(AndroidJUnit4::class)
class ResultCardClearancePeopleJourneyTest {
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun lastPersonStaysReachableWhileTheResultIsUp() {
        val messages = SelectionResultMessages()
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var opened = 0L
        val people = List(12) { i ->
            PeopleProfileUi(i + 1L, "Synthetic person ${i + 1}", accessiblePhotos = 400 - i,
                confirmedPhotoReferences = 400 - i)
        }
        val stills = people.associate { person ->
            person.personId to List(3) { i ->
                val id = person.personId * 10 + i
                MediaRecord(id, "content://synthetic/2200/$id", "Synthetic still", "DCIM/ATLAS-SYNTHETIC/", 1L, 0L,
                    false, widthPixels = 400, heightPixels = 300 + 100 * i)
            }
        }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    key(dark, fontScale) {
                        val clearance = rememberAtlasResultClearance()
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            snackbarHost = {
                                Column(Modifier.reportsResultCards(clearance)) { SelectionResultSnackbarHost(messages) }
                            },
                            bottomBar = { AtlasGalleryNavigation(AtlasDestination.ALBUMS, onSelect = {}) }
                        ) { insets ->
                            CompositionLocalProvider(LocalAtlasResultClearance provides clearance) {
                                PeopleHomeScreen(
                                    state = PeopleHomeUiState(
                                        discovery = FaceDiscoveryUiState(FaceDiscoveryPhase.FINISHED,
                                            processed = 120, eligible = 120,
                                            observedPermissionEpoch = "synthetic-grant"),
                                        profiles = people),
                                    onOpenProfile = { opened = it },
                                    currentPermissionEpoch = "synthetic-grant",
                                    importedPhotoRows = stills,
                                    photoPreview = { photo, modifier ->
                                        Box(modifier.background(androidx.compose.ui.graphics.Color.hsv(
                                            (photo.id * 47 % 360).toFloat(), .35f, .85f)))
                                    },
                                    modifier = Modifier.fillMaxSize().holdsResultRoom(clearance).padding(insets)
                                )
                            }
                        }
                    }
                }
            }
        }
        for ((inDark, scale) in listOf(false to 1f, true to 2f)) {
            compose.runOnIdle { dark = inDark; fontScale = scale; opened = 0L }
            compose.awaitThat("People") { compose.exists(hasTestTag("atlas-people-home")) }
            compose.runOnIdle { messages.show("Copied 2 items to Trips") }
            compose.awaitThat("the result card") { compose.exists(hasTestTag(CARD)) }
            compose.swipeToEnd("atlas-people-home")
            compose.assertClearOfTheCard("atlas-people-profile-12",
                "result-card-2200-${if (inDark) "dark200" else "light"}-people.png")
            compose.assertCardIsUp()
            compose.tap(hasTestTag("atlas-people-profile-12")) { opened == 12L }
        }
    }
}

private const val CARD = "atlas-selection-result"

private fun ComposeTestRule.boundsOf(tag: String): Rect =
    onNodeWithTag(tag).fetchSemanticsNode("$tag is not on screen").boundsInRoot

/** Real swipes that start and end above the card and the pill. */
private fun ComposeTestRule.swipeToEnd(list: String) {
    var swipes = 0
    while (onNodeWithTag(list).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            .let { it.value() < it.maxValue() }) {
        check(swipes++ < 80) { "$list never reached its end" }
        onNodeWithTag(list).performTouchInput {
            swipe(Offset(width * .5f, height * .55f), Offset(width * .5f, height * .15f), 120L)
        }
        waitForIdle()
    }
}

/** The card is up, the row ends above it, and the picture of that goes to the evidence. */
private fun ComposeTestRule.assertClearOfTheCard(row: String, shot: String) {
    assertTrue("the result left before $row was checked", exists(hasTestTag(CARD)))
    awaitScreenStill(shot)
    val card = boundsOf(CARD)
    val last = onAllNodesWithTag(row).onLast().fetchSemanticsNode("$row is not on screen").boundsInRoot
    assertTrue("$row $last lies under the card $card", last.bottom <= card.top)
    saveUiEvidence(shot)
}

/** Just before a tap, so a card that already left cannot pass for one the tap got around. */
private fun ComposeTestRule.assertCardIsUp() =
    assertTrue("the result left before the tap", exists(hasTestTag(CARD)))

/** The oldest photo: the lowest tile, and the last one in its row. */
private fun ComposeTestRule.lastTile(): String =
    onAllNodes(SemanticsMatcher("a Pictures tile") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("atlas-timeline-media-") == true
    }).fetchSemanticsNodes()
        .maxWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .config[SemanticsProperties.TestTag]
