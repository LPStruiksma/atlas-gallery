package nl.atlas.gallery

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * PERF-APP-2 (#119): a People scan tick must not recompose the app body or the Pictures grid.
 * Ticks are synthetic status changes through the real discovery state path (the host's change
 * counter, which every scan batch bumps); no private photo is read.
 */
@RunWith(AndroidJUnit4::class)
class AtlasAppRecompositionTest {
    private val fixture = RecompositionLibrary()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixture).around(compose)

    private fun settle(counts: List<AtomicInteger>) {
        var last = counts.map { it.get() }
        var stable = 0
        val deadline = System.currentTimeMillis() + 30_000
        while (stable < 4) {
            check(System.currentTimeMillis() < deadline) { "app never settled: $last" }
            compose.waitForIdle()
            Thread.sleep(400)
            val now = counts.map { it.get() }
            if (now == last) stable++ else { stable = 0; last = now }
        }
    }

    @Test fun twentyScanTicksRecomposeNeitherAppBodyNorPicturesGrid() {
        val host = PeopleDiscoveryHost.forApp(compose.activity)
        val app = AtomicInteger()
        val grid = AtomicInteger()
        AtlasRecompositionProbe.onAppBody = { app.incrementAndGet() }
        AtlasRecompositionProbe.onPicturesGrid = { grid.incrementAndGet() }
        try {
            compose.runOnIdle { }
            // Initial composition and settlement are excluded from the measure.
            compose.waitUntil(30_000) { grid.get() > 0 }
            settle(listOf(app, grid))
            val baseApp = app.get()
            val baseGrid = grid.get()
            repeat(20) { i ->
                val before = host.changes.value
                host.setManualForegroundDiagnostic(true, "synthetic-tick-$i")
                compose.waitUntil(10_000) { host.changes.value > before }
                compose.waitForIdle()
                Thread.sleep(150)
                compose.waitForIdle()
            }
            settle(listOf(app, grid))
            Log.i("AtlasAppRecomposition",
                "appBody before=$baseApp after=${app.get()} picturesGrid before=$baseGrid after=${grid.get()}")
            assertEquals("app body recomposed on a scan tick", baseApp, app.get())
            assertEquals("Pictures grid recomposed on a scan tick", baseGrid, grid.get())
        } finally {
            AtlasRecompositionProbe.onAppBody = null
            AtlasRecompositionProbe.onPicturesGrid = null
        }
    }
}

/** The binding keeps its holder stable; each tick reaches the reader, a roster or grant change too. */
@RunWith(AndroidJUnit4::class)
class PeopleDiscoveryBindingTickTest {
    private val compose = createComposeRule()
    @get:Rule val rule: TestRule = compose

    @Test fun ticksReachTheReaderAndGrantChangesPropagateWithoutRecomposingTheHolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val host = PeopleDiscoveryHost.forApp(context)
        val holder = AtomicInteger()
        val reader = AtomicInteger()
        var grant by mutableStateOf<String?>("gallery-recomposition")
        var seen: PeopleDiscoveryStatus? = null
        var binding: PeopleDiscoveryBinding? = null
        compose.setContent {
            val discovery = rememberPeopleDiscoveryOf(host, grant, emptyList<FaceVisibleMedia>()) { it }
            binding = discovery
            androidx.compose.runtime.SideEffect { holder.incrementAndGet() }
            Reader(discovery, reader) { seen = it }
        }
        compose.waitUntil(10_000) { seen != null }
        compose.waitForIdle()
        val first = binding
        val holderBase = holder.get()
        repeat(20) { i ->
            val before = host.changes.value
            host.setManualForegroundDiagnostic(true, "binding-tick-$i")
            compose.waitUntil(10_000) { host.changes.value > before }
            compose.waitUntil(10_000) { seen?.manualForegroundError == "binding-tick-$i" }
        }
        compose.waitForIdle()
        assertEquals("the holder of the binding recomposed on a tick", holderBase, holder.get())
        assertTrue("every tick restarts the reader", reader.get() >= 20)
        assertTrue("the binding is stable across ticks", first === binding)
        // A revoked grant reaches the reader at once; a new grant brings a status back.
        compose.runOnIdle { grant = null }
        compose.waitUntil(10_000) { seen == null }
        compose.runOnIdle { grant = "gallery-recomposition-2" }
        compose.waitUntil(10_000) { seen != null }
        assertNotNull(seen)
    }

    @Composable private fun Reader(
        discovery: PeopleDiscoveryBinding, count: AtomicInteger, onStatus: (PeopleDiscoveryStatus?) -> Unit
    ) {
        val status = discovery.status
        androidx.compose.runtime.SideEffect { count.incrementAndGet(); onStatus(status) }
        Text(status?.manualForegroundError ?: "none")
    }
}

/** A few synthetic images, so the app has a readable library and shows Pictures. */
private class RecompositionLibrary : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val target = instrumentation.targetContext
                listOf(Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it)
                }
                clearGalleryInventoryCacheForTest(target)
                val inserted = mutableListOf<Uri>()
                try {
                    repeat(6) { index ->
                        val values = ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME, "ATLAS_FAKE_RECOMP_$index.png")
                            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                            put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera/")
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                        val uri = requireNotNull(target.contentResolver.insert(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
                        inserted += uri
                        val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(0xFF000000.toInt() or (index * 40 shl 8))
                        try {
                            requireNotNull(target.contentResolver.openOutputStream(uri)).use {
                                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                            }
                        } finally {
                            bitmap.recycle()
                        }
                        target.contentResolver.update(uri, ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        }, null, null)
                    }
                    base.evaluate()
                } finally {
                    inserted.forEach {
                        runCatching { target.contentResolver.delete(it, null, null) }
                    }
                }
            }
        }
}
