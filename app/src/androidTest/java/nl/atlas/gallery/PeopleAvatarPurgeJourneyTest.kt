package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceSourceSkipped
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.onnx.OnnxFaceEmbedder
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * PRIV-3 (#1238): real People publication, cover-face avatar epoch retention, People-off purge,
 * and true `adb shell pm revoke` grant-loss avatar purge through the real [MainActivity] and
 * [PeopleDiscoveryHost] lifecycle owners. Synthetic [SyntheticFace] PNGs and app-private test
 * storage only; never invokes [PrivateWorkFileSweep.run] directly.
 *
 * - Without `-e atlasPrivAvatarPhase`, [currentEpochAvatarRetainedAndStaleEpochPurgedThenPeopleOffPurgesAll]
 *   runs in the ordinary connected suite and the external grant-loss phases skip.
 * - With `-e atlasPrivAvatarPhase <seed|verify|cleanup>`, `scripts/ci/private_work_lifecycle.sh`
 *   drives the separate-process `pm revoke` phases on shard 0.
 */
@RunWith(AndroidJUnit4::class)
class PeopleAvatarPurgeJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val phase: String? =
        InstrumentationRegistry.getArguments().getString("atlasPrivAvatarPhase")
    private val run = UUID.randomUUID().toString().take(8)
    private val folder = if (phase == null) "ATLAS-PRIV3-Avatar-$run" else GRANT_FOLDER
    private val root = File(
        target.noBackupFilesDir,
        if (phase == null) "atlas-priv3-avatar-$run" else "atlas-ci-priv3-avatar-grant"
    )
    private val prefsName =
        if (phase == null) "atlas-priv3-avatar-optin-$run" else "atlas-ci-priv3-avatar-grant-optin"
    private val choices = PeopleOptInMemory.preferences(object : ContextWrapper(target) {
        override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences =
            target.getSharedPreferences(prefsName, mode)
    })
    private val specs = HashMap<Long, SyntheticFace.Spec>()
    private val disposableUris = mutableListOf<Uri>()
    private val disposableFiles = mutableListOf<File>()
    private val stores = mutableListOf<FaceIndexStore>()
    private var faces: FaceIndexStore? = null
    private var host: PeopleDiscoveryHost? = null

    private val emulatorOnly = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                assumeTrue(
                    "PRIV-3 People avatar journeys run only on isolated emulators",
                    Build.HARDWARE.contains("ranchu", true) ||
                        Build.HARDWARE.contains("goldfish", true) ||
                        Build.FINGERPRINT.contains("generic", true) ||
                        Build.FINGERPRINT.contains("emulator", true)
                )
                base.evaluate()
            }
        }
    }

    private val prepare = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val inSuite = phase == null &&
                    description.methodName == "currentEpochAvatarRetainedAndStaleEpochPurgedThenPeopleOffPurgesAll"
                val grantPhase = phase != null && description.methodName == mapOf(
                    "seed" to "grantLossAvatarSeed",
                    "verify" to "grantLossAvatarVerify",
                    "cleanup" to "grantLossAvatarCleanup"
                )[phase]
                if (!inSuite && !grantPhase) {
                    base.evaluate()
                    return
                }
                if (inSuite) {
                    listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                        .forEach { instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it) }
                    clearGalleryInventoryCacheForTest(target)
                }
                PeopleScanWorkRuntime.clear()
                try {
                    when {
                        inSuite -> {
                            root.deleteRecursively()
                            clearChoices()
                            insertFaceFixtures(folder)
                            installHost()
                        }
                        phase == "seed" -> {
                            root.deleteRecursively()
                            clearChoices()
                            insertFaceFixtures(GRANT_FOLDER)
                            installHost()
                        }
                        phase == "verify" -> installHost()
                    }
                    base.evaluate()
                } finally {
                    PeopleDiscoveryHost.replaceAppForTest(null)
                    PeopleScanWorkRuntime.clear()
                    stores.forEach { runCatching { it.close() } }
                    stores.clear()
                    if (inSuite) {
                        disposableFiles.forEach { runCatching { it.delete() } }
                        disposableUris.forEach { runCatching { target.contentResolver.delete(it, null, null) } }
                        clearChoices()
                        root.deleteRecursively()
                    }
                }
            }
        }
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(emulatorOnly)
        .around(S24DisplayRule())
        .around(prepare)
        .around(compose)

    private val vm: GalleryViewModel
        get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    private val avatarsDir: File
        get() = File(target.cacheDir, PrivateWorkFileSweep.AVATARS).also { it.mkdirs() }

    private fun spec(i: Int) = SyntheticFace.Spec(480, 480, 0.4f + 0.02f * i, 0.5f, 0.8f + 0.01f * i)

    private fun clearChoices() {
        target.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun insertFaceFixtures(targetFolder: String) {
        assertTrue("photo grant required before seeding fixtures", readGalleryMediaGrant(target).images)
        root.mkdirs()
        val now = System.currentTimeMillis()
        for (i in 1..PHOTOS) {
            val uri = requireNotNull(target.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_PRIV3_AVATAR_$i.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$targetFolder/")
                    put(MediaStore.Images.Media.DATE_TAKEN, now - i * 86_400_000L)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            )) { "Could not create synthetic face fixture $i" }
            if (phase == null) disposableUris += uri
            val bitmap = SyntheticFace.bitmap(spec(i))
            try {
                requireNotNull(target.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                bitmap.recycle()
            }
            assertEquals(1, target.contentResolver.update(
                uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null
            ))
            specs[ContentUris.parseId(uri)] = spec(i)
        }
        assertEquals(PHOTOS, specs.size)
    }

    private fun dbContext(file: File): Context = object : ContextWrapper(target) {
        override fun getDatabasePath(name: String): File = file
        override fun openOrCreateDatabase(
            name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?
        ): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, factory)

        override fun openOrCreateDatabase(
            name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
            errorHandler: DatabaseErrorHandler?
        ): SQLiteDatabase = SQLiteDatabase.openDatabase(
            file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler
        )
    }

    private fun installHost() {
        root.mkdirs()
        val faceStore = FaceIndexStore(dbContext(File(root, "faces.db"))).also { stores += it }
        faces = faceStore
        val created = PeopleDiscoveryHost(
            store = faceStore,
            optInMemory = choices,
            photoGrantCurrent = { readGalleryMediaGrant(target).images },
            photoGrantToken = { galleryPhotoGrantToken(target) },
            inferenceFactory = {
                FaceEmbeddingPipeline.forOnnx(
                    OnnxFaceDetector.fromAssets(target.assets, scoreThreshold = 0.6f),
                    OnnxFaceEmbedder.fromAssets(target.assets)
                )
            },
            readerFor = { directory ->
                FaceFrameReader { lease, _ ->
                    val id = Uri.parse(directory.authorizedUri(lease.media))
                        .lastPathSegment?.toLongOrNull()
                    val drawing = id?.let { specs[it] } ?: throw FaceSourceSkipped("NOT_A_FIXTURE")
                    AndroidBitmapFaceFrame(SyntheticFace.bitmap(drawing))
                }
            },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            },
            faceCropDecoder = MediaStoreFaceCropDecoder(target.contentResolver)
        )
        host = created
        PeopleDiscoveryHost.replaceAppForTest(created)
    }

    /** Opts into People through the real UI, drains the face scan, names the cluster, returns (epoch, coverFaceUid). */
    private fun publishNamedPerson(): Pair<String, String> {
        compose.awaitThat("Photos tab", timeoutMs = WAIT_MS) { has("atlas-nav-photos") }
        compose.runOnUiThread { vm.refresh() }
        compose.awaitThat("all $PHOTOS synthetic face fixtures published in gallery", timeoutMs = WAIT_MS) {
            vm.publishedInventory.value.items.count { it.id in specs } == PHOTOS
        }
        compose.openPeopleSection()
        compose.awaitThat("People home", timeoutMs = WAIT_MS) { has("atlas-people-home") }
        if (compose.onAllNodesWithText("Discover faces").fetchSemanticsNodes().isNotEmpty()) {
            compose.onAllNodesWithText("Discover faces").onFirst().performClick()
        } else {
            compose.tap(hasTestTag("atlas-header-more"))
            compose.awaitThat("People menu Discover faces", timeoutMs = WAIT_MS) {
                compose.exists(hasTestTag("atlas-people-start"))
            }
            compose.tap(hasTestTag("atlas-people-start"))
        }
        val epoch = drainFaceScan()
        val scanner = requireNotNull(host)
        val review = requireNotNull(scanner.reviewState(epoch)) { "reviewState null for epoch $epoch" }
        val group = review.clusters.unknownClusters.maxBy { it.members.size }
        val person = PersonKey("native-" + group.id.anchor.localHex)
        assertTrue(
            "named person persisted through real host reducer",
            scanner.review(PeopleClusterReviewCommand(review, PeopleReviewAction.NameCluster(group.id, person, NAME)))
        )
        compose.awaitThat("named People tile published", timeoutMs = WAIT_MS) {
            has("atlas-native-person-album") && scanner.liveHomePeople(epoch)?.people?.containsKey(person) == true
        }
        val home = requireNotNull(scanner.liveHomePeople(epoch)) {
            "liveHomePeople unavailable for epoch $epoch"
        }
        val summary = requireNotNull(home.people[person]) { "named person $person missing from liveHomePeople" }
        assertEquals(NAME, summary.name)
        assertTrue("cover face uid present", summary.coverFaceUid.isNotBlank())
        return epoch to summary.coverFaceUid
    }

    private fun drainFaceScan(): String {
        var settled: String? = null
        compose.awaitThat("face scan settled for all $PHOTOS synthetic fixtures", timeoutMs = 120_000L) {
            val before = PeopleScanWorkRuntime.acquire(target)?.use { it.epoch }
            val result = runBlocking { runPeopleScanBatch(target) { false } }
            if (before != null && result?.stop == FaceBatchStop.NO_PENDING &&
                PeopleScanWorkRuntime.acquire(target)?.use { it.epoch } == before
            ) {
                val progress = faces?.progress(before)
                if (progress != null && progress.processed >= PHOTOS) {
                    settled = before
                    return@awaitThat true
                }
            }
            false
        }
        return requireNotNull(settled) { "face scan did not report a settled epoch" }
    }

    private fun encodeAvatarBytes(epoch: String, coverFaceUid: String): ByteArray {
        val scanner = requireNotNull(host)
        val bitmap = requireNotNull(scanner.faceCrop(epoch, coverFaceUid)) {
            "PeopleDiscoveryHost.faceCrop returned null for live epoch=$epoch face=$coverFaceUid"
        }
        val out = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) { "JPEG compress failed" }
        val bytes = out.toByteArray()
        assertTrue("real cover crop JPEG bytes non-empty", bytes.isNotEmpty())
        return bytes
    }

    @Test
    fun currentEpochAvatarRetainedAndStaleEpochPurgedThenPeopleOffPurgesAll() {
        assumeTrue("external grant-loss phases run only their own methods", phase == null)
        val (epoch1, coverFaceUid) = publishNamedPerson()
        val currentBytes = encodeAvatarBytes(epoch1, coverFaceUid)
        val currentAvatar = File(avatarsDir, PrivateWorkFileSweep.avatarName(epoch1, coverFaceUid)).also {
            it.writeBytes(currentBytes)
            disposableFiles += it
        }
        val staleAvatar = File(avatarsDir, PrivateWorkFileSweep.avatarName("obsolete-epoch-$run", coverFaceUid)).also {
            it.writeBytes("stale-epoch-$run".toByteArray())
            disposableFiles += it
        }
        val legacyAvatar = File(avatarsDir, "0123456789abcdef0123456789abcdef.jpg").also {
            it.writeBytes("legacy-$run".toByteArray())
            disposableFiles += it
        }
        val sibling = File(target.cacheDir, "priv3-avatar-sibling-$run.bin").also {
            it.writeBytes("untouched-$run".toByteArray())
            disposableFiles += it
        }
        assertTrue("precondition: all avatar fixtures exist", currentAvatar.isFile && staleAvatar.isFile && legacyAvatar.isFile)
        assertTrue("precondition: People opt-in saved", requireNotNull(host).hasSavedScanOptIn())

        // Recreate MainActivity over a fresh host instance pointing at the same persisted DB + prefs,
        // exercising the restoring window (liveEpoch starts null while optedIn is true) and carry-over.
        PeopleScanWorkRuntime.clear()
        installHost()
        compose.activityRule.scenario.recreate()
        compose.awaitWindowSettled()

        compose.awaitThat("startup sweep removed obsolete-epoch and legacy avatars", timeoutMs = WAIT_MS) {
            !staleAvatar.exists() && !legacyAvatar.exists()
        }
        assertTrue("current-epoch avatar survived host restoration and sweep", currentAvatar.isFile)
        assertArrayEquals("current-epoch avatar bytes unchanged", currentBytes, currentAvatar.readBytes())
        assertTrue("unrelated cache sibling untouched", sibling.isFile)
        Log.i(TAG, "people_epoch_sweep epoch=$epoch1 current_kept=true stale_purged=true")

        // People off: PeopleDiscoveryHost.revoke() is the single real owner path for turning People off
        // (same path verified in PeopleFullPublicationRetentionTest.optOutAfterRestageHidesHeldReads).
        val activeHost = requireNotNull(host)
        activeHost.revoke()
        assertFalse("People opt-in cleared on revoke", activeHost.hasSavedScanOptIn())
        assertNull("stored opt-in cleared on revoke", choices.load())
        assertNull("face store active epoch invalidated on revoke", faces?.activeEpoch())

        compose.awaitThat("MainActivity purged current-epoch avatar after People turned off", timeoutMs = WAIT_MS) {
            !currentAvatar.exists()
        }
        assertTrue("unrelated cache sibling still untouched after People off", sibling.isFile)
        Log.i(TAG, "people_off_purge epoch=$epoch1 avatar_purged=true")
    }

    @Test
    fun grantLossAvatarSeed() {
        assumeTrue(phase == "seed")
        val (epoch, coverFaceUid) = publishNamedPerson()
        val currentBytes = encodeAvatarBytes(epoch, coverFaceUid)
        val avatarName = PrivateWorkFileSweep.avatarName(epoch, coverFaceUid)
        val currentAvatar = File(avatarsDir, avatarName).also { it.writeBytes(currentBytes) }
        val sibling = File(target.cacheDir, GRANT_SIBLING).also { it.writeText("priv3-grant-sibling") }
        assertTrue("precondition: seeded current-epoch avatar exists", currentAvatar.isFile)
        assertTrue("precondition: grant is active", readGalleryMediaGrant(target).images)
        assertNotNull("precondition: opt-in persisted", choices.load())
        assertNotNull("precondition: publication persisted", choices.loadPublished())
        File(root, SEED_META).writeText("${Process.myPid()}\n$epoch\n$avatarName\n")
        Log.i(TAG, "avatar_grant_seed pid=${Process.myPid()} epoch=$epoch avatar=$avatarName grant=true")
        assertTrue(sibling.isFile)
    }

    @Test
    fun grantLossAvatarVerify() {
        assumeTrue(phase == "verify")
        assertFalse("verify phase requires Android photo grant revoked", readGalleryMediaGrant(target).images)
        val meta = File(root, SEED_META).readLines()
        assertTrue("seed metadata missing or incomplete: $meta", meta.size >= 3)
        val seedPid = meta[0].toInt()
        val seedEpoch = meta[1]
        val seedAvatarName = meta[2]
        val verifyPid = Process.myPid()
        assertNotEquals("pm revoke must have started a new process", seedPid, verifyPid)
        val avatarFile = File(avatarsDir, seedAvatarName)

        compose.awaitThat(
            "MainActivity + PeopleDiscoveryHost dropped opt-in/scope and purged avatars under revoked grant",
            timeoutMs = WAIT_MS
        ) {
            choices.load() == null &&
                choices.loadPublished() == null &&
                !avatarFile.exists() &&
                avatarsDir.listFiles().orEmpty().isEmpty()
        }
        assertNull("face store active epoch cleared after revoke", faces?.activeEpoch())
        assertFalse("named person hidden after revoke", has("atlas-native-person-album"))
        assertTrue("unrelated sibling file untouched after grant-loss purge", File(target.cacheDir, GRANT_SIBLING).isFile)
        Log.i(
            TAG,
            "avatar_grant_verify pid_before=$seedPid pid_after=$verifyPid epoch=$seedEpoch grant=false purged=true"
        )
    }

    @Test
    fun grantLossAvatarCleanup() {
        assumeTrue(phase == "cleanup")
        val matches = GalleryRepository(target).load().filter {
            it.relativePath == "Pictures/$GRANT_FOLDER/" && it.name.startsWith("IMG_PRIV3_AVATAR_")
        }
        matches.forEach { row ->
            assertEquals(
                "only exact synthetic PRIV-3 avatar fixtures may be deleted",
                1,
                target.contentResolver.delete(Uri.parse(row.uri), null, null)
            )
        }
        File(target.cacheDir, GRANT_SIBLING).delete()
        clearChoices()
        root.deleteRecursively()
    }

    private fun has(tag: String): Boolean =
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val TAG = "ATLAS_PRIV3"
        const val PHOTOS = 6
        const val WAIT_MS = 60_000L
        const val NAME = "Synthetic PRIV3 Person"
        const val GRANT_FOLDER = "ATLAS-PRIV3-AvatarGrant"
        const val GRANT_SIBLING = "priv3-avatar-grant-sibling.bin"
        const val SEED_META = "seed-meta.txt"
    }
}
