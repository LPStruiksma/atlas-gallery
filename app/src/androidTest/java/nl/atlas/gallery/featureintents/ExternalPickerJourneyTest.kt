package nl.atlas.gallery.featureintents

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.view.WindowManager
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.sampleOnFrames
import nl.atlas.gallery.testkit.visibilityProblem
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * BENCH-2 (#573) A2b: another app asks ATLAS for photos with GET_CONTENT or PICK
 * and gets back exactly what was chosen. Media are two generated PNGs in their
 * own folder; the result is read the way the calling app reads it.
 */
@RunWith(Parameterized::class)
class ExternalPickerJourneyTest(private val dark: Boolean) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    private val compose = createEmptyComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark = dark)).around(compose)
    private val media = PickerMedia()
    private val theme get() = if (dark) "dark" else "light"

    @Before fun setUp() {
        // The S24/display and night-mode rules issue shell commands before this test,
        // but Android applies their configurations asynchronously. Launching the picker
        // first can recreate its Compose root after awaitTileSteady() but before tap().
        // Wait for the requested *observed* device state, not for a fixed delay.
        compose.awaitThat("S24 display and $theme theme before picker launch", timeoutMs = 30_000L) {
            val appContext = InstrumentationRegistry.getInstrumentation().targetContext
            val configuration = appContext.resources.configuration
            val expectedNight = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            @Suppress("DEPRECATION")
            val display = (appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
            val displaySize = Point().also { display.getRealSize(it) }
            (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == expectedNight &&
                configuration.densityDpi == 450 &&
                displaySize.x == 1080 && displaySize.y == 2340
        }
        media.create()
    }
    @After fun tearDown() = media.delete()

    @Test fun singlePickReturnsTheOneChosenPhotoWithAReadGrant() {
        val scenario = media.launch(Intent.ACTION_GET_CONTENT, "image/*", multiple = false)
        compose.awaitPicker("Choose a photo")
        compose.onNodeWithTag(ExternalPickerTags.DONE).assertIsNotEnabled()
        compose.tapTile(media.first)
        compose.tapTile(media.second) // single pick: the second tap replaces the first
        compose.onNodeWithTag(ExternalPickerTags.DONE).assertIsEnabled()
        compose.capture("picker-573-single-$theme")
        compose.tap(hasTestTag(ExternalPickerTags.DONE))
        val result = compose.awaitAnswer(scenario)
        assertEquals(Activity.RESULT_OK, result.resultCode)
        val data = requireNotNull(result.resultData)
        assertSameItem(media.second, data.data)
        assertEquals(1, data.clipData!!.itemCount)
        assertSameItem(media.second, data.clipData!!.getItemAt(0).uri)
        assertTrue(data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test fun multiplePickReturnsEveryChosenItemInPickOrder() {
        val scenario = media.launch(Intent.ACTION_GET_CONTENT, "image/*", multiple = true)
        compose.awaitPicker("Choose photos")
        compose.tapTile(media.second)
        compose.tapTile(media.first)
        compose.onNodeWithTag(ExternalPickerTags.DONE).assertTextEquals("Done (2)")
        compose.capture("picker-573-multiple-$theme")
        compose.tap(hasTestTag(ExternalPickerTags.DONE))
        val result = compose.awaitAnswer(scenario)
        assertEquals(Activity.RESULT_OK, result.resultCode)
        val data = requireNotNull(result.resultData)
        assertSameItem(media.second, data.data)
        val clip = data.clipData!!
        assertEquals(2, clip.itemCount)
        assertSameItem(media.second, clip.getItemAt(0).uri)
        assertSameItem(media.first, clip.getItemAt(1).uri)
    }

    @Test fun legacyPickOfTheImagesCollectionBrowsesAlbums() {
        val scenario = media.launch(Intent.ACTION_PICK, null, multiple = false,
            data = MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        compose.awaitPicker("Choose a photo")
        compose.tap(hasTestTag(ExternalPickerTags.TAB_ALBUMS))
        compose.awaitThat("the picker's album card") {
            compose.exists(hasContentDescription(PickerMedia.ALBUM, substring = true))
        }
        compose.capture("picker-573-albums-$theme")
        compose.tap(hasContentDescription(PickerMedia.ALBUM, substring = true))
        compose.awaitThat("the album grid") { compose.exists(hasTestTag(ExternalPickerTags.ALBUM_BACK)) }
        compose.tapTile(media.first)
        compose.tap(hasTestTag(ExternalPickerTags.DONE))
        val result = compose.awaitAnswer(scenario)
        assertEquals(Activity.RESULT_OK, result.resultCode)
        assertSameItem(media.first, result.resultData!!.data)
    }

    @Test fun legacyPickOfTheImagesDirectoryTypeReturnsOneImage() {
        media.launch(Intent.ACTION_PICK, MediaStore.Images.Media.CONTENT_TYPE, multiple = false).use { scenario ->
            compose.awaitPicker("Choose a photo")
            compose.tapTile(media.first)
            compose.tap(hasTestTag(ExternalPickerTags.DONE))
            val result = compose.awaitAnswer(scenario)
            assertEquals(Activity.RESULT_OK, result.resultCode)
            val data = requireNotNull(result.resultData)
            assertSameItem(media.first, data.data)
            assertEquals(1, data.clipData!!.itemCount)
            assertSameItem(media.first, data.clipData!!.getItemAt(0).uri)
            assertTrue(data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        }
    }

    @Test fun hiddenAlbumIsAbsentFromBothTabsAndLosesItsSelection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = HiddenAlbums.preferences(context)
        val before = HiddenAlbums.read(store)
        val bucket = AlbumBucketKey("external_primary", "Pictures/${PickerMedia.ALBUM}/")
        val visible = media.visiblePhoto()
        try {
            HiddenAlbums.write(store, before + bucket)
            media.launch(Intent.ACTION_GET_CONTENT, "image/*", multiple = true).use { scenario ->
                compose.awaitPicker("Choose photos")
                compose.awaitThat("visible control and no hidden photos") {
                    compose.exists(hasTestTag(media.tileTag(visible))) &&
                        !compose.exists(hasTestTag(media.tileTag(media.first))) &&
                        !compose.exists(hasTestTag(media.tileTag(media.second)))
                }
                compose.tap(hasTestTag(ExternalPickerTags.TAB_ALBUMS))
                compose.awaitThat("visible album but no hidden album") {
                    compose.exists(hasContentDescription(PickerMedia.VISIBLE_ALBUM, substring = true)) &&
                        !compose.exists(hasContentDescription(PickerMedia.ALBUM, substring = true))
                }
                HiddenAlbums.write(store, before - bucket)
                compose.awaitThat("unhidden album can be opened") {
                    compose.exists(hasContentDescription(PickerMedia.ALBUM, substring = true))
                }
                compose.tap(hasContentDescription(PickerMedia.ALBUM, substring = true))
                compose.awaitThat("opened album header") {
                    compose.exists(hasTestTag(ExternalPickerTags.ALBUM_BACK)) &&
                        compose.exists(hasText(PickerMedia.ALBUM))
                }
                compose.tapTile(media.first)
                compose.onNodeWithTag(ExternalPickerTags.DONE).assertTextEquals("Done (1)")
                HiddenAlbums.write(store, before + bucket)
                compose.awaitThat("hidden album route and choice revoked; visible album list restored") {
                    compose.exists(hasContentDescription(PickerMedia.VISIBLE_ALBUM, substring = true)) &&
                        !compose.exists(hasContentDescription(PickerMedia.ALBUM, substring = true)) &&
                        !compose.exists(hasText(PickerMedia.ALBUM)) &&
                        !compose.exists(hasTestTag(ExternalPickerTags.ALBUM_BACK)) &&
                        !compose.exists(hasTestTag(media.tileTag(media.first))) &&
                        compose.exists(hasTestTag(ExternalPickerTags.DONE) and hasText("Done"))
                }
                compose.onNodeWithTag(ExternalPickerTags.DONE).assertIsNotEnabled()
                // Unhiding must not resurrect the revoked route.
                HiddenAlbums.write(store, before - bucket)
                compose.awaitThat("unhidden album returns as a card, not an open route") {
                    compose.exists(hasContentDescription(PickerMedia.ALBUM, substring = true)) &&
                        !compose.exists(hasTestTag(ExternalPickerTags.ALBUM_BACK))
                }
                HiddenAlbums.write(store, before + bucket)
                compose.tap(hasTestTag(ExternalPickerTags.TAB_PICTURES))
                compose.awaitThat("visible control and no newly hidden photos") {
                    compose.exists(hasTestTag(media.tileTag(visible))) &&
                        !compose.exists(hasTestTag(media.tileTag(media.first))) &&
                        !compose.exists(hasTestTag(media.tileTag(media.second)))
                }
                compose.tapTile(visible)
                compose.tap(hasTestTag(ExternalPickerTags.DONE))
                val result = compose.awaitAnswer(scenario)
                assertEquals(Activity.RESULT_OK, result.resultCode)
                assertSameItem(visible, result.resultData!!.data)
                assertEquals(1, result.resultData!!.clipData!!.itemCount)
            }
        } finally {
            HiddenAlbums.write(store, before)
        }
    }

    @Test fun cancelAndBackReturnNothing() {
        val cancelled = media.launch(Intent.ACTION_GET_CONTENT, "image/*", multiple = true)
        compose.awaitPicker("Choose photos")
        compose.tapTile(media.first)
        compose.tap(hasTestTag(ExternalPickerTags.CANCEL))
        compose.awaitAnswer(cancelled)
        assertEquals(Activity.RESULT_CANCELED, cancelled.result.resultCode)
        assertNull(cancelled.result.resultData)

        val backed = media.launch(Intent.ACTION_GET_CONTENT, "image/*", multiple = false)
        compose.awaitPicker("Choose a photo")
        compose.tapTile(media.first)
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.awaitAnswer(backed)
        assertEquals(Activity.RESULT_CANCELED, backed.result.resultCode)
        assertNull(backed.result.resultData)
    }

    @Test fun aNewPickIntentStartsWithNothingChosen() {
        // The first caller chooses an item but never presses Done.
        val scenario = ActivityScenario.launch<MainActivity>(media.intent(Intent.ACTION_GET_CONTENT, "image/*", multiple = false))
        compose.awaitPicker("Choose a photo")
        var first: MainActivity? = null
        scenario.onActivity { first = it }
        compose.tapTile(media.first)
        compose.onNodeWithTag(ExternalPickerTags.DONE).assertIsEnabled()
        compose.onNodeWithTag(media.tileTag(media.first)).assertIsSelected()
        // A second caller sends the identical request to the same Activity (single top).
        media.deliverNewIntent(Intent.ACTION_GET_CONTENT, "image/*", multiple = false)
        compose.awaitThat("the new request to reach the same Activity") {
            var same = false
            scenario.onActivity { same = it === first && it.intent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0 }
            same
        }
        compose.awaitPicker("Choose a photo")
        compose.awaitThat("the old choice to be gone") {
            !compose.exists(hasTestTag(media.tileTag(media.first)) and isSelected())
        }
        // Nothing of the first caller's choice can be returned: Done is off until a new tap.
        compose.onNodeWithTag(ExternalPickerTags.DONE).assertIsNotEnabled()
        compose.onNodeWithTag(media.tileTag(media.first)).assertIsNotSelected()
        compose.tapTile(media.second)
        compose.onNodeWithTag(media.tileTag(media.second)).assertIsSelected()
        compose.onNodeWithTag(media.tileTag(media.first)).assertIsNotSelected()
        // ActivityScenario does not track the onNewIntent pause/resume, so finish
        // through the lifecycle monitor (as ExternalIntentJourneyTest does).
        media.finishMainActivities()
        compose.awaitThat("every MainActivity to be destroyed") { !media.anyMainActivityAlive() }
    }

    @Test fun anItemTheProviderRefusesIsDroppedAndAnotherCanBeChosen() {
        // The caller asks for JPEG only; the folder holds two PNGs and one JPEG.
        val jpeg = media.jpeg()
        val scenario = media.launch(Intent.ACTION_GET_CONTENT, "image/jpeg", multiple = false)
        compose.awaitPicker("Choose a photo")
        compose.tapTile(media.second) // a PNG: the provider's own type is image/png
        compose.tap(hasTestTag(ExternalPickerTags.DONE))
        compose.awaitThat("the unusable-item message") { compose.exists(hasTestTag(ExternalPickerTags.ERROR)) }
        compose.onNodeWithTag(ExternalPickerTags.ERROR).assertTextEquals(PickCopy.SOME_UNAVAILABLE)
        compose.onNodeWithTag(ExternalPickerTags.DONE).assertIsNotEnabled()
        compose.onNodeWithTag(media.tileTag(media.second)).assertIsNotSelected()
        compose.capture("picker-573-unusable-$theme")
        // Recovery: choosing the JPEG clears the message and returns it.
        compose.tapTile(jpeg)
        assertFalse(compose.exists(hasTestTag(ExternalPickerTags.ERROR)))
        compose.tap(hasTestTag(ExternalPickerTags.DONE))
        val result = compose.awaitAnswer(scenario)
        assertEquals(Activity.RESULT_OK, result.resultCode)
        val data = requireNotNull(result.resultData)
        assertSameItem(jpeg, data.data)
        assertEquals(1, data.clipData!!.itemCount)
    }

    @Test fun recreationKeepsTheChoice() {
        val scenario = media.launch(Intent.ACTION_GET_CONTENT, "image/*", multiple = true)
        compose.awaitPicker("Choose photos")
        compose.tapTile(media.second)
        compose.tapTile(media.first)
        compose.onNodeWithTag(ExternalPickerTags.DONE).assertTextEquals("Done (2)")
        // A configuration change (rotation, theme, font) recreates the Activity.
        scenario.recreate()
        compose.awaitPicker("Choose photos")
        compose.awaitThat("the choice to survive recreation") {
            compose.exists(hasTestTag(ExternalPickerTags.DONE) and hasText("Done (2)"))
        }
        compose.onNodeWithTag(media.tileTag(media.second)).assertIsSelected()
        compose.capture("picker-573-recreated-$theme")
        compose.tap(hasTestTag(ExternalPickerTags.DONE))
        val result = compose.awaitAnswer(scenario)
        assertEquals(Activity.RESULT_OK, result.resultCode)
        val clip = requireNotNull(result.resultData).clipData!!
        assertEquals(2, clip.itemCount)
        assertSameItem(media.second, clip.getItemAt(0).uri)
        assertSameItem(media.first, clip.getItemAt(1).uri)
    }

    @Test fun aPickForSomethingThatIsNotMediaIsCancelledAtOnce() {
        val scenario = media.launch(Intent.ACTION_GET_CONTENT, "text/plain", multiple = false)
        assertEquals(Activity.RESULT_CANCELED, scenario.result.resultCode)
    }
}

/**
 * The same MediaStore row: ATLAS returns the volume-specific item URI
 * (`external_primary`), while the test inserted through the `external` union.
 */
internal fun assertSameItem(expected: Uri, actual: Uri?) {
    requireNotNull(actual) { "no URI returned" }
    assertEquals("content", actual.scheme)
    assertEquals("media", actual.authority)
    assertEquals(expected.pathSegments.drop(1), actual.pathSegments.drop(1))
}

internal fun androidx.compose.ui.test.junit4.ComposeTestRule.awaitPicker(title: String) {
    awaitThat("the picker titled $title") { exists(hasTestTag(ExternalPickerTags.TITLE) and hasText(title)) }
    // A launch or recreate attaches a new window; touches sent before it has focus and a
    // steady size fail with "Failed to inject touch input" (#897, rule 6).
    awaitWindowSettled()
}

/**
 * The answer the calling app gets, once the picker has closed (#1933, #1679).
 *
 * Done checks the chosen items with the provider in a coroutine of the composition. Under
 * the Compose test rule such a coroutine only goes on while the test thread is in a Compose
 * wait. `scenario.result` is a plain 45 s block: called straight after the tap, it stopped
 * the picker halfway through that check whenever the provider was slower than the tap.
 * After the picker is destroyed the result is there, and close() has nothing left to wait for.
 */
internal fun androidx.compose.ui.test.junit4.ComposeTestRule.awaitAnswer(
    scenario: ActivityScenario<MainActivity>
): Instrumentation.ActivityResult {
    awaitThat("the picker to answer its caller and close", timeoutMs = 30_000L) {
        scenario.state == Lifecycle.State.DESTROYED
    }
    return scenario.result
}

internal fun androidx.compose.ui.test.junit4.ComposeTestRule.tapTile(uri: Uri) {
    val tag = "atlas-timeline-media-${ContentUris.parseId(uri)}"
    awaitThat("grid tile $tag", timeoutMs = 30_000L) { exists(hasTestTag(tag)) }
    awaitTileSteady(tag)
    tap(hasTestTag(tag))
}

/**
 * The picker grid is rebuilt when MediaStore reports the test's freshly inserted rows, so a
 * tile can exist, then vanish or move once (#897: "the node disappeared", a tile cut to
 * 0,0..0,0). Wait until this tile has stayed whole at one place for [FRAMES] display frames in
 * a row; a grid that keeps reloading fails here with the positions it saw, never later in tap().
 */
private fun androidx.compose.ui.test.junit4.ComposeTestRule.awaitTileSteady(tag: String) {
    val matcher = hasTestTag(tag)
    var seen = "never present"
    awaitThat("grid tile $tag to stay whole at one place for $FRAMES frames", timeoutMs = 15_000L) {
        var first: String? = null
        repeat(FRAMES) {
            sampleOnFrames(1) { }
            val node = onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).singleOrNull()
            val now = node?.let { "${it.positionInRoot} ${it.size} cut=${it.visibilityProblem() != null}" } ?: "absent"
            seen = now
            if (first == null) first = now
            if (now != first || node == null || node.visibilityProblem() != null) return@awaitThat false
        }
        true
    }.also { Log.i("ATLAS_897", "tile $tag steady at $seen") }
}

private const val FRAMES = 40

/** Two generated PNGs in their own folder; the second is the newer. */
internal class PickerMedia {
    companion object {
        const val ALBUM = "ATLAS-573-Picker"
        const val VISIBLE_ALBUM = "ATLAS-1236-Visible"
    }

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val created = mutableListOf<Uri>()
    val first: Uri get() = created[0]
    val second: Uri get() = created[1]

    fun create() {
        for (permission in listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
        }
        // Taken "now", so newest-first puts both at the top of any emulator library.
        val now = System.currentTimeMillis()
        png("ATLAS_573_PICK_1.png", AndroidColor.rgb(46, 104, 170), now - 60_000L)
        png("ATLAS_573_PICK_2.png", AndroidColor.rgb(176, 112, 48), now)
    }

    fun delete() {
        created.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
        created.clear()
    }

    fun tileTag(uri: Uri) = "atlas-timeline-media-${ContentUris.parseId(uri)}"

    fun intent(action: String, type: String?, multiple: Boolean, data: Uri? = null): Intent = Intent(action).apply {
        component = ComponentName(context, MainActivity::class.java)
        when {
            data != null && type != null -> setDataAndType(data, type)
            data != null -> this.data = data
            type != null -> this.type = type
        }
        if (multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
    }

    fun launch(action: String, type: String?, multiple: Boolean, data: Uri? = null): ActivityScenario<MainActivity> =
        ActivityScenario.launchActivityForResult(intent(action, type, multiple, data))

    /** Delivers a request to the running MainActivity through onNewIntent (single top). */
    fun deliverNewIntent(action: String, type: String?, multiple: Boolean) {
        context.startActivity(intent(action, type, multiple)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    fun anyMainActivityAlive(): Boolean {
        var alive = false
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            alive = Stage.values().filter { it != Stage.DESTROYED }
                .any { stage -> monitor.getActivitiesInStage(stage).any { it is MainActivity } }
        }
        return alive
    }

    fun finishMainActivities() {
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            Stage.values().filter { it != Stage.DESTROYED }.forEach { stage ->
                monitor.getActivitiesInStage(stage).filterIsInstance<MainActivity>()
                    .forEach { if (!it.isFinishing) it.finish() }
            }
        }
    }

    /** A third item, a JPEG, between the two PNGs in time. */
    fun jpeg(): Uri = image("ATLAS_573_PICK_3.jpg", AndroidColor.rgb(64, 140, 92),
        System.currentTimeMillis() - 30_000L, Bitmap.CompressFormat.JPEG, "image/jpeg")

    fun visiblePhoto(): Uri = image("ATLAS_1236_VISIBLE.png", AndroidColor.BLUE,
        System.currentTimeMillis() + 1_000L, Bitmap.CompressFormat.PNG, "image/png", VISIBLE_ALBUM)

    private fun png(name: String, colour: Int, takenAt: Long) {
        image(name, colour, takenAt, Bitmap.CompressFormat.PNG, "image/png")
    }

    private fun image(name: String, colour: Int, takenAt: Long, format: Bitmap.CompressFormat, mime: String, album: String = ALBUM): Uri {
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$album/")
                put(MediaStore.Images.Media.DATE_TAKEN, takenAt)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })).also { created += it }
        resolver.openOutputStream(uri)!!.use { out ->
            val bitmap = Bitmap.createBitmap(960, 720, Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(bitmap)
                canvas.drawColor(colour)
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                paint.color = AndroidColor.WHITE
                canvas.drawCircle(480f, 360f, 140f, paint)
                check(bitmap.compress(format, 95, out))
            } finally {
                bitmap.recycle()
            }
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }
}
