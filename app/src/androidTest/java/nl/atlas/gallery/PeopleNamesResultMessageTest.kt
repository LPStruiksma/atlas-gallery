package nl.atlas.gallery

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.typeText
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceSourceSkipped
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.onnx.OnnxFaceEmbedder
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.NativePeopleNamesBackupCodec
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.advanceVirtualTime
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

@RunWith(AndroidJUnit4::class)
class PeopleNamesResultMessageTest : PeopleNamesResultJourney(false, 1f, "light")

@RunWith(AndroidJUnit4::class)
class PeopleNamesResultLargeDarkTest : PeopleNamesResultJourney(true, 2f, "dark-large")

class LostTapProbeOnce : PeopleNamesResultJourney(true, 2f, "probe") {
    @Test fun opensPeople() {
        android.util.Log.i("ATLAS_TOUCH1", "PROBE ---- round")
        journey.openPeopleSection(20_000L)
    }
}

/** Throwaway (#2340): one step of the earlier test at a time, each before the same tap. */
abstract class BeforeTheTap {
    protected val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(KeyboardRule(nl.atlas.gallery.testkit.TestKeyboard.None)).around(compose)
}

class BeforeEmpty : BeforeTheTap() {
    @Test fun showsAText() {
        compose.setContent { androidx.compose.material3.MaterialTheme { androidx.compose.material3.Text("Synthetic") } }
        compose.waitForIdle()
    }
}

class BeforeTyping : BeforeTheTap() {
    @Test fun typesAText() {
        compose.setContent { androidx.compose.material3.MaterialTheme {
            var text by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
            androidx.compose.material3.TextField(text, { text = it }, androidx.compose.ui.Modifier.testTag("probe-field"))
        } }
        with(nl.atlas.gallery.testkit.TouchPathProbe) { say("typing") }
        compose.typeText(hasTestTag("probe-field"), "Synthetic Ada")
    }
}

private fun only(type: Class<*>, method: String?) = org.junit.runners.BlockJUnit4ClassRunner(type).apply {
    if (method != null) filter(object : org.junit.runner.manipulation.Filter() {
        override fun shouldRun(description: Description) = description.isSuite || description.methodName == method
        override fun describe() = "only $method"
    })
}

private fun taps(before: Class<*>, method: String? = null) = listOf<org.junit.runner.Runner>(
    only(before, method), only(LostTapProbeOnce::class.java, null), only(LostTapProbeOnce::class.java, null))

class AsInShard0(type: Class<*>) : org.junit.runners.Suite(type,
    taps(PeopleDiscoveryHostTest::class.java, "aRefusedReviewTapIsLoggedAndTheReloadedPageSavesTheNextOne"))
class AfterAnotherScan(type: Class<*>) : org.junit.runners.Suite(type,
    taps(PeopleDiscoveryHostTest::class.java, "manualUnpluggedScanRearmsChargingOnlyWorkAndHonorsStops"))
class AfterEmpty(type: Class<*>) : org.junit.runners.Suite(type, taps(BeforeEmpty::class.java))
class AfterTyping(type: Class<*>) : org.junit.runners.Suite(type, taps(BeforeTyping::class.java))

@RunWith(AsInShard0::class) class LostTapAsInShard0Test
@RunWith(AfterAnotherScan::class) class LostTapAfterAnotherScanTest
@RunWith(AfterEmpty::class) class LostTapAfterEmptyTest
@RunWith(AfterTyping::class) class LostTapAfterTypingTest

/** Real MainActivity callbacks, isolated synthetic People store and a canned
 * SAF result. No system picker UI, real owner data, or production test hook. */
abstract class PeopleNamesResultJourney(dark: Boolean, fontScale: Float, private val variant: String) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val fixtures = SyntheticHeaderFixtures(sizes = listOf(120 to 90))
    private lateinit var store: FaceIndexStore
    private lateinit var host: PeopleDiscoveryHost
    private val isolatedHost = object : TestRule {
        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                val dir = File(target.cacheDir, "msg-1183-" + UUID.randomUUID()).apply { mkdirs() }
                val file = File(dir, "faces.db")
                val context = object : ContextWrapper(target) {
                    override fun getDatabasePath(name: String): File = file
                    override fun openOrCreateDatabase(name: String, mode: Int,
                        factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
                        SQLiteDatabase.openOrCreateDatabase(file, factory)
                    override fun openOrCreateDatabase(name: String, mode: Int,
                        factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
                        SQLiteDatabase.openDatabase(file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
                }
                PeopleScanWorkRuntime.clear()
                store = FaceIndexStore(context)
                host = PeopleDiscoveryHost(
                    store = store,
                    photoGrantCurrent = { true },
                    inferenceFactory = {
                        FaceEmbeddingPipeline.forOnnx(OnnxFaceDetector.fromAssets(target.assets),
                            OnnxFaceEmbedder.fromAssets(target.assets))
                    },
                    // No face or other photo is decoded: a successful empty names backup is valid.
                    readerFor = { FaceFrameReader { _, _ -> throw FaceSourceSkipped("MSG1_NO_FACES") } },
                    power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
                    scheduler = object : PeopleScanScheduling {
                        override fun start() = Unit
                        override fun next() = Unit
                        override fun later() = Unit
                        override fun cancel() = Unit
                    }
                )
                PeopleDiscoveryHost.replaceAppForTest(host)
                try { base.evaluate() } finally {
                    PeopleDiscoveryHost.replaceAppForTest(null)
                    PeopleScanWorkRuntime.clear()
                    store.close()
                    dir.deleteRecursively()
                }
            }
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()
    protected val journey get() = compose
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule())
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark, fontScale))
        .around(fixtures).around(isolatedHost).around(compose)

    private val result = hasTestTag("atlas-selection-result")
    private fun capture(state: String) = saveUiEvidence("people-result-1183-$variant-$state.png")

    fun notexportAndInvalidPreviewExpireAcrossGalleryHomes() {
        compose.openPeopleSection()
        compose.waitForNode(hasTestTag("atlas-people-home"))
        if (compose.exists(hasText("Discover faces"))) {
            compose.tap(hasText("Discover faces"))
        } else {
            compose.tap(hasTestTag("atlas-header-more"))
            compose.waitForNode(hasTestTag("atlas-people-start"))
            compose.tap(hasTestTag("atlas-people-start"))
        }
        compose.awaitThat("People scan session", 60_000L) { liveEpoch() != null }
        // Run the same worker batches as the other synthetic People journeys.
        var done = false
        for (batch in 0 until 600) {
            val epoch = liveEpoch()
            val outcome = epoch?.let { runBlocking { runPeopleScanBatch(target) { false } } }
            if (outcome?.stop == FaceBatchStop.NO_PENDING && liveEpoch() == epoch &&
                store.exportNativeNamesSnapshot(requireNotNull(epoch)) != null) {
                done = true
                break
            }
            if (outcome == null) compose.awaitThat("published People scan", 60_000L) { liveEpoch() != null }
        }
        check(done) { "Synthetic People scan did not publish an exportable snapshot" }

        openSettings()
        val document = requireNotNull(target.contentResolver.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "msg1-${UUID.randomUUID()}.atlasnames")
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            }))
        try {
            withDocumentResult(Intent.ACTION_CREATE_DOCUMENT, document) {
                compose.tap(hasTestTag("atlas-people-names-export"))
                compose.waitForNode(hasText("Choose file"))
                compose.tap(hasText("Choose file"))
                compose.awaitWindowSettled()
                awaitMessage("Exported 0 People names and 0 reviews")
            }
            val bytes = requireNotNull(target.contentResolver.openInputStream(document)).use { it.readBytes() }
            assertEquals(0, NativePeopleNamesBackupCodec.preview(bytes).names)
            compose.onNodeWithTag("atlas-nav-pill").assertDoesNotExist()
            capture("settings-success")
            compose.tap(hasTestTag("atlas-header-back"))
            compose.waitForNode(hasTestTag("atlas-nav-pill"))
            awaitMessage("Exported 0 People names and 0 reviews")
            val pill = compose.onNodeWithTag("atlas-nav-pill").getUnclippedBoundsInRoot()
            val message = compose.onNodeWithTag("atlas-selection-result").getUnclippedBoundsInRoot()
            check(message.bottom <= pill.top) { "Message $message overlaps pill $pill" }
            capture("gallery-success")
            compose.advanceVirtualTime(8_500L)
            assertGone("Exported 0 People names and 0 reviews")
            capture("expired")
            compose.tap(hasTestTag("atlas-nav-photos"))
            assertGone("Exported 0 People names and 0 reviews")
            compose.tap(hasTestTag("atlas-nav-albums"))
            assertGone("Exported 0 People names and 0 reviews")
            compose.openPeopleSection()
            assertGone("Exported 0 People names and 0 reviews")
            compose.openGlobalSearch()
            compose.waitForNode(hasTestTag("atlas-search-field"))
            assertGone("Exported 0 People names and 0 reviews")
            compose.activityRule.scenario.recreate()
            compose.awaitWindowSettled()
            compose.waitForNode(hasTestTag("atlas-search-field"))
            assertGone("Exported 0 People names and 0 reviews")

            compose.openPeopleSection()
            openSettings()
            // Valid preview + explicit consent exercises the third native producer.
            withDocumentResult(Intent.ACTION_OPEN_DOCUMENT, document) {
                compose.tap(hasTestTag("atlas-people-names-import"))
                compose.awaitWindowSettled()
                compose.waitForNode(hasText("Import People names?"))
                compose.tap(hasText("Import"))
                awaitMessage("Names import: 0 applied, 0 skipped")
            }
            requireNotNull(target.contentResolver.openOutputStream(document, "wt")).use {
                it.write("not an atlas names backup".encodeToByteArray())
            }
            withDocumentResult(Intent.ACTION_OPEN_DOCUMENT, document) {
                compose.tap(hasTestTag("atlas-people-names-import"))
                compose.awaitWindowSettled()
                awaitMessage("That file is not a People names backup")
            }
            compose.onAllNodes(hasText("Names import: 0 applied, 0 skipped")).assertCountEquals(0)
            capture("failure")
            compose.advanceVirtualTime(8_500L)
            assertGone("That file is not a People names backup")
        } finally {
            target.contentResolver.delete(document, null, null)
        }
    }

    private fun liveEpoch(): String? = PeopleScanWorkRuntime.acquire(target)?.use { it.epoch }

    private fun openSettings() {
        compose.tap(hasTestTag("atlas-header-more"))
        compose.waitForNode(hasTestTag("atlas-library-status"))
        compose.tap(hasTestTag("atlas-library-status"))
        compose.waitForNode(hasTestTag("atlas-settings-screen"))
    }

    private fun awaitMessage(text: String) {
        compose.awaitThat("one transient result: $text", 60_000L) {
            compose.exists(hasTestTag("atlas-selection-result-text") and hasText(text))
        }
        compose.onAllNodes(result).assertCountEquals(1)
        compose.onAllNodes(hasText(text)).assertCountEquals(1)
    }

    private fun assertGone(text: String) {
        compose.onAllNodes(result).assertCountEquals(0)
        compose.onAllNodes(hasText(text)).assertCountEquals(0)
    }

    private fun withDocumentResult(action: String, uri: Uri, block: () -> Unit) {
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? =
                if (intent.action == action) Instrumentation.ActivityResult(
                    Activity.RESULT_OK, Intent().setData(uri)) else null
        }
        instrumentation.addMonitor(monitor)
        try { block() } finally { instrumentation.removeMonitor(monitor) }
    }
}
