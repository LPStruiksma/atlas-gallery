package nl.atlas.gallery

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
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
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * PERF-APP-2 (#119): a People scan tick must not recompose the app body or the Pictures grid.
 * Ticks are synthetic status changes through the real discovery state path (the host's change
 * counter, which every scan batch bumps); no private photo is read. People is on: while it is
 * off a tick changes nothing the app shows, and the test would measure nothing.
 * AtlasAppRecompositionJvmTest is the same measure without an emulator.
 */
@RunWith(AndroidJUnit4::class)
class AtlasAppRecompositionTest {
    private val fixture = RecompositionLibrary()
    private val people = PeopleTurnedOn()
    private val app = AtomicInteger()
    private val grid = AtomicInteger()
    private val read = AtomicReference<String?>()

    /** On before the Activity starts, so the first composition of Pictures is counted too. */
    private val probes = object : ExternalResource() {
        override fun before() {
            AtlasRecompositionProbe.onAppBody = { app.incrementAndGet() }
            AtlasRecompositionProbe.onPicturesGrid = { grid.incrementAndGet() }
            AtlasRecompositionProbe.onProgressRead = { read.set(it?.manualForegroundError) }
        }
        override fun after() {
            AtlasRecompositionProbe.onAppBody = null
            AtlasRecompositionProbe.onPicturesGrid = null
            AtlasRecompositionProbe.onProgressRead = null
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixture).around(people).around(probes).around(compose)

    /** Nothing recomposed for 1.6 s of real time: startup work is over, or a late tick has landed. */
    private fun awaitCountsAtRest(counts: List<AtomicInteger>) {
        var last = counts.map { it.get() }
        var since = SystemClock.uptimeMillis()
        compose.awaitThat("the app stops recomposing", timeoutMs = 30_000L) {
            val now = counts.map { it.get() }
            if (now != last) { last = now; since = SystemClock.uptimeMillis() }
            SystemClock.uptimeMillis() - since >= 1_600L
        }
    }

    @Test fun twentyScanTicksRecomposeNeitherAppBodyNorPicturesGrid() {
        val host = people.host
        // Initial composition and settlement are excluded from the measure.
        host.setManualForegroundDiagnostic(true, "synthetic-ready")
        compose.awaitThat("Pictures is on screen and People follows the library", timeoutMs = 30_000L) {
            grid.get() > 0 && read.get() == "synthetic-ready"
        }
        awaitCountsAtRest(listOf(app, grid))
        val baseApp = app.get()
        val baseGrid = grid.get()
        repeat(20) { i ->
            host.setManualForegroundDiagnostic(true, "synthetic-tick-$i")
            compose.awaitThat("tick $i reaches a reader of scan progress") {
                read.get() == "synthetic-tick-$i"
            }
            compose.waitForIdle()
        }
        awaitCountsAtRest(listOf(app, grid))
        Log.i("AtlasAppRecomposition",
            "appBody before=$baseApp after=${app.get()} picturesGrid before=$baseGrid after=${grid.get()}")
        assertEquals("app body recomposed on a scan tick", baseApp, app.get())
        assertEquals("Pictures grid recomposed on a scan tick", baseGrid, grid.get())
    }
}

/** The binding keeps its holder stable; each tick reaches the reader, a roster or grant change too. */
@RunWith(AndroidJUnit4::class)
class PeopleDiscoveryBindingTickTest {
    private val people = PeopleTurnedOn()
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(people).around(compose)

    @Test fun ticksReachTheReaderAndGrantChangesPropagateWithoutRecomposingTheHolder() {
        val host = people.host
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
        host.setManualForegroundDiagnostic(true, "binding-ready")
        compose.waitUntil(10_000) { seen?.manualForegroundError == "binding-ready" }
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

/** People turned on, over an index of its own: nothing is scanned and nobody is found. */
private class PeopleTurnedOn : ExternalResource() {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(target.cacheDir, "recomposition-" + UUID.randomUUID())
    private lateinit var store: FaceIndexStore
    lateinit var host: PeopleDiscoveryHost
        private set

    override fun before() {
        PeopleScanWorkRuntime.clear()
        val file = File(dir.apply { mkdirs() }, "faces.db")
        store = FaceIndexStore(object : ContextWrapper(target) {
            override fun getDatabasePath(name: String): File = file
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?
            ): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, factory)
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?
            ): SQLiteDatabase = SQLiteDatabase.openDatabase(
                file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        })
        host = PeopleDiscoveryHost(
            store = store,
            photoGrantCurrent = { true },
            inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
            readerFor = { FaceFrameReader { _, _ -> throw AssertionError("nothing is scanned") } },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            },
            optInMemory = object : PeopleOptInMemory {
                @Volatile private var value: PeopleOptIn? = PeopleOptIn(paused = false)
                override fun load() = value
                override fun save(value: PeopleOptIn?) { this.value = value }
            }
        )
        PeopleDiscoveryHost.replaceAppForTest(host)
    }

    override fun after() {
        PeopleDiscoveryHost.replaceAppForTest(null)
        PeopleScanWorkRuntime.clear()
        runCatching { store.close() }
        dir.deleteRecursively()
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
