package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.util.Calendar
import java.util.Locale
import nl.atlas.gallery.featuredesign.AtlasDarkRoute
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuremedia.MotionPhotoDetectionResult
import nl.atlas.gallery.featuremedia.MotionPhotoLookup
import nl.atlas.gallery.featuremedia.video.VideoScrubMath
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowMediaMetadataRetriever

internal const val NARROW_LANDSCAPE = "w640dp-h360dp-land-450dpi"

/**
 * VIDEO-1 (#580) on the JVM: the real [GalleryViewer] on two videos between
 * photos, with a [FakeViewerPlayer] and the S24+ edges. The clock stands still
 * between the test's own steps, so a hold is as long as the test says. Pictures
 * are the repo's licence-clean stock copies; names and dates are invented.
 */
internal abstract class ViewerVideoStage {
    /** The v2 rule: what a worker found comes back on the main thread, as in the app (v1 stays on the worker). */
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    protected val app get() = RuntimeEnvironment.getApplication()
    protected var fake = FakeViewerPlayer(60_000L)
    protected var fontScale by mutableStateOf(1f)
    protected var phoneDark by mutableStateOf(false)
    protected var closed = 0
    /** #583: which photo has a clip in it, and every file that was read to know. */
    protected var clips: (String) -> MotionPhotoDetectionResult = { MotionPhotoDetectionResult.NotFound }
    protected val reads = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val motionLookup = MotionPhotoLookup { uri -> reads += uri; clips(uri) }
    protected var animationsOff by mutableStateOf(false)
    /** Another one is a library read again; [changedAt] is when its files were changed, 0 when nobody says. */
    protected var edition by mutableStateOf(0)
    protected var changedAt = 1_760_000_000L
    protected val asked = mutableListOf<String>()
    /** #1966: the folder picker over the viewer. */
    protected val folders = ViewerFolders()
    /** What a turned phone remembers of the video. */
    protected var turned: ViewerRotationPlayback? = null
    private val oldLocale = Locale.getDefault()

    protected val longPressMs = ViewConfiguration.getLongPressTimeout().toLong()
    protected val doubleTapMs = ViewConfiguration.getDoubleTapTimeout().toLong()

    private val photoDir = File("../docs/design/trash-1-preflight/photos")
    private val upright get() = app.resources.configuration.orientation != 2
    /** Videos fill the window as a phone's own do: 9:16 upright, 16:9 on its side. */
    private val pictures by lazy {
        listOf("s-bay.jpg", "s-hills.jpg", "s-fjord.jpg", "s-coast.jpg", "bo.jpg", "daan-lake.jpg").mapIndexed { i, name ->
            val whole = BitmapFactory.decodeFile(File(photoDir, name).path)!!
            if (i !in VIDEOS) whole else {
                val w = if (upright) whole.height * 9 / 16 else whole.width
                val h = if (upright) whole.height else whole.width * 9 / 16
                Bitmap.createBitmap(whole, (whole.width - w) / 3, 0, w, h.coerceAtMost(whole.height))
            }
        }
    }

    @Before fun pictures() {
        Locale.setDefault(Locale.UK)
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).components {
            add(coil3.intercept.Interceptor { chain ->
                val id = Uri.parse(chain.request.data.toString()).lastPathSegment!!.toInt()
                SuccessResult(pictures[id % pictures.size].asImage(), chain.request, DataSource.MEMORY)
            })
        }.build())
    }

    @After fun restore() {
        Locale.setDefault(oldLocale)
        SingletonImageLoader.reset()
        ShadowMediaMetadataRetriever.reset()
    }

    protected fun library() = List(8) { i ->
        val video = i in VIDEOS
        MediaRecord(i.toLong(), "content://media/external/${if (video) "video" else "images"}/media/$i",
            if (video) "VID_2026112$i.mp4" else "IMG_2026112$i.jpg", "DCIM/ATLAS-SYNTHETIC/", 4_200_000L,
            Calendar.getInstance().apply { clear(); set(2026, Calendar.NOVEMBER, 20, 16, 50 - i * 6) }.timeInMillis,
            isVideo = video, durationMillis = if (video) fake.durationMs else 0L,
            widthPixels = pictures[i % pictures.size].width * 2, heightPixels = pictures[i % pictures.size].height * 2,
            modifiedAtSeconds = changedAt)
    }

    /** Pictures for the frame strip, each a little further along the same scene. */
    protected fun frames(item: Int) {
        val uri = Uri.parse(library()[item].uri)
        val whole = pictures[item]
        val times = VideoScrubMath.frameTimesMs(fake.durationMs)
        times.forEachIndexed { i, at ->
            val w = whole.width * 5 / 6
            val picture = Bitmap.createBitmap(whole, (whole.width - w) * i / times.size, 0, w, whole.height)
            ShadowMediaMetadataRetriever.addScaledFrame(
                org.robolectric.shadows.util.DataSource.toDataSource(app, uri), at * 1_000L, 112, 134, picture)
        }
    }

    protected fun show(start: Int = 2, playing: Boolean = true, at: Long = 30_000L,
        access: ViewerAccess = ViewerAccess.LIBRARY, restoration: StateRestorationTester? = null,
        /** A photo opens with its details under it, as on a phone. */
        sheetFirst: Boolean = true, tip: (@Composable (Modifier) -> Unit)? = null,
        /** What the app draws over the viewer, such as a message. */
        over: @Composable BoxScope.(ViewerMessageArea) -> Unit = {}) {
        insets()
        val content: @Composable () -> Unit = {
            val items = remember(edition) { library() }
            val messageArea = remember { ViewerMessageArea() }
            AtlasGalleryTheme(dark = phoneDark) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale),
                    LocalViewerExoPlayerFactory provides { fake.player },
                    LocalViewerMotionLookup provides motionLookup,
                    LocalViewerAnimationsDisabled provides { animationsOff || sharedPhotoAnimationDisabled(it) },
                    LocalViewerDimensionsReader provides ViewerDimensionsReader { _, _ -> null },
                    LocalAiEditDetailsReader provides AiEditDetailsReader { _, _ -> null },
                    LocalViewerMetadataReader provides ViewerMetadataReader { _, _ -> null }) {
                    AtlasDarkRoute(pageColor = Color.Transparent) {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            GalleryViewer(items, items[start].uri, onTrashed = {}, access = access,
                                findSimilar = ViewerFindSimilar { _, _ -> asked += "find similar" },
                                albums = ViewerAlbums({ emptyList() }, { asked += "album ${it.id}" }, {}, folders),
                                rotationPlayback = turned,
                                // Only photos print, so only a photo's More has this row.
                                onPrint = { asked += "print" },
                                sheetFirst = sheetFirst, tipOverlay = tip, messageArea = messageArea,
                                onBack = { closed++ })
                            over(messageArea)
                        }
                    }
                }
            }
        }
        if (restoration == null) rule.setContent(content) else restoration.setContent(content)
        rule.waitForIdle()
        if (start in VIDEOS) loaded(playing, at) else after(700)
    }

    /** The video on screen has settled and its player stands at [at]. */
    protected fun loaded(playing: Boolean = true, at: Long = 30_000L) {
        after(700)
        rule.runOnIdle { fake.position = at; if (playing) fake.play(true) }
        after(400)
    }

    /** Gesture navigation on the S24+, measured in viewer-142-target/gesture-833-input.json (as ViewerSheetJvmTest). */
    private fun insets() = rule.runOnUiThread {
        val d = rule.activity.resources.displayMetrics.density
        val land = !upright
        fun px(dp: Float) = (dp * d).toInt()
        val status = Insets.of(0, px(if (land) 24.2f else 47.8f), 0, 0)
        val nav = Insets.of(0, 0, 0, px(24.2f))
        val cutout = if (land) Insets.of(px(44.4f), 0, 0, 0) else status
        val swipes = if (land) Insets.of(px(44.4f), px(24.2f), px(29.9f), px(32f))
            else Insets.of(px(29.9f), px(55.8f), px(29.9f), px(32f))
        val all = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), status)
            .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars(), status)
            .setInsets(WindowInsetsCompat.Type.navigationBars(), nav)
            .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars(), nav)
            .setInsets(WindowInsetsCompat.Type.systemGestures(), swipes)
            .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemGestures(), swipes)
            .setInsets(WindowInsetsCompat.Type.displayCutout(), cutout)
            .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout(), cutout).build()
        ViewCompat.setOnApplyWindowInsetsListener(rule.activity.window.decorView) { view, _ ->
            ViewCompat.onApplyWindowInsets(view, all) }
        rule.activity.window.decorView.requestApplyInsets()
    }

    // ---- fingers -------------------------------------------------------------------

    protected fun after(ms: Long) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }
    protected fun touch(tag: String = "atlas-viewer", block: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag(tag).performTouchInput(block)
        rule.waitForIdle()
    }
    /** A place on the video, as shares of the window. */
    protected fun TouchInjectionScope.at(x: Float, y: Float = .45f) = Offset(width * x, height * y)
    protected fun tap(x: Float) = touch { down(at(x)); advanceEventTime(40); up() }
    protected fun doubleTap(x: Float) = touch {
        repeat(2) { down(at(x)); advanceEventTime(40); up(); advanceEventTime(80) } }
    /** Down and still down after the phone's own touch-and-hold time. */
    protected fun hold(x: Float = .5f) {
        touch { down(at(x)) }
        after(longPressMs + 50)
    }

    // ---- what is on screen ---------------------------------------------------------

    protected fun there(tag: String) =
        rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    protected fun bounds(tag: String): Rect =
        rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    protected fun counter() = rule.onNodeWithTag("atlas-photo-counter").fetchSemanticsNode()
        .config[SemanticsProperties.Text].joinToString()
    /** The neighbours of the video on screen carry its tag too, without a word. */
    protected fun state(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes()
        .firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.StateDescription) }
    protected fun said() = rule.onNodeWithTag("atlas-video-said").fetchSemanticsNode()
        .config[SemanticsProperties.ContentDescription].joinToString()
    /** What TalkBack offers on the video, without the viewer's own Details action. */
    protected fun videoActions() = rule.onAllNodesWithTag("atlas-video-surface").fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsActions.CustomActions) }.maxByOrNull { it.size }.orEmpty()
        .filterNot { it.label.endsWith(" details") }
    protected fun act(label: String) {
        val action = videoActions().single { it.label == label }
        rule.runOnIdle { action.action() }
        rule.waitForIdle()
    }
    protected fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; after(500) }
    /** The frame strip opens by itself (#961) and takes the first tap beside it; Back folds it. */
    protected fun fold() { if (there("atlas-video-frame-strip")) back(); assertTrue(!there("atlas-video-frame-strip")) }
    protected fun more() { rule.onNodeWithTag("atlas-viewer-more").performClick(); after(600) }
    protected val dp get() = rule.activity.resources.displayMetrics.density

    protected fun shot(name: String, unit: String = "video-580") {
        rule.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "$unit-$name.png")
        rule.onNode(isRoot()).captureRoboImage(file.path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.path, file.length() > 0)
    }

    protected companion object { val VIDEOS = 2..3 }
}
