package nl.atlas.gallery.featureidentity.ui

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import nl.atlas.gallery.MediaStoreFaceCropDecoder
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.PeopleOptIn
import nl.atlas.gallery.PeopleOptInMemory
import nl.atlas.gallery.PeoplePowerState
import nl.atlas.gallery.PeopleScanScheduling
import nl.atlas.gallery.PrivateWorkFileSweep
import nl.atlas.gallery.clearGalleryInventoryCacheForTest
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceMediaSourceKey
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureidentity.profile.IdentityProfile
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.openPeopleSection
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.waitForNode
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * #1204: a library of [names] people with one photo each, for the real MainActivity and the
 * production [AtlasSwapPersonHost]: drawn heads ([SyntheticFace]) in MediaStore, published by the
 * app's own "Discover faces" and answered here, as PeopleNavJourneyTest does. Each photo has a
 * ground of its own colour, so a portrait says whose it is. Profiles made meanwhile, their files
 * and the kept portraits go afterwards. No real person or photo is involved.
 */
internal class SwapManyPeople(val names: List<String>) : TestRule {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target: Context = instrumentation.targetContext
    private val dir = File(target.cacheDir, "swap-many-1204-" + UUID.randomUUID())
    private val optIn = object : PeopleOptInMemory {
        @Volatile var value: PeopleOptIn? = null
        override fun load() = value
        override fun save(value: PeopleOptIn?) { this.value = value }
    }
    private lateinit var store: FaceIndexStore
    private lateinit var host: PeopleDiscoveryHost
    private lateinit var before: Set<String>
    private lateinit var recentsBefore: String
    /** The photo of each name, newest first. */
    val photos = ArrayList<Uri>()

    val profiles get() = AtlasSwapPersonHost.profileStore(target)
    /** What was saved since the test began. */
    fun made(): List<IdentityProfile> = profiles.profiles().filter { it.id !in before }
    /** The face crops kept for [profile]. */
    fun crops(profile: IdentityProfile): Int = File(target.noBackupFilesDir, "identity_profiles/${profile.id}").walkTopDown()
        .count { it.name == AtlasSwapPersonHost.CROP_NAME && it.length() > 0L }
    /** The portraits of People that were cut out and kept so far. */
    fun portraits(): Int = File(target.cacheDir, PrivateWorkFileSweep.AVATARS).listFiles().orEmpty().size
    /** The prepared previews of the photos being chosen. */
    fun prepared(): Set<File> = SwapSourceFiles.root(target.cacheDir).walkTopDown()
        .filter { it.isFile && it.parentFile?.name == "pick" }.toSet()

    private fun recents() = target.getSharedPreferences("atlas_swap_person_recents", Context.MODE_PRIVATE)

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                .forEach { instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it) }
            clearGalleryInventoryCacheForTest(target)
            PeopleScanWorkRuntime.clear()
            PrivateWorkFileSweep.purgeAvatars(target.cacheDir)
            before = profiles.profiles().mapTo(HashSet()) { it.id }
            recentsBefore = recents().getString("recents", null).orEmpty()
            try {
                insertPhotos()
                installHost()
                base.evaluate()
            } finally {
                runCatching { refuseReferences(null) }
                made().forEach { profiles.deleteProfile(it.id) }
                recents().edit().putString("recents", recentsBefore).commit()
                PeopleDiscoveryHost.replaceAppForTest(null)
                PeopleScanWorkRuntime.clear()
                PrivateWorkFileSweep.purgeAvatars(target.cacheDir)
                runCatching { store.close() }
                dir.deleteRecursively()
                photos.forEach { runCatching { target.contentResolver.delete(it, null, null) } }
            }
        }
    }

    /** From now on the profile store refuses every new reference photo with [words]; null ends that. */
    fun refuseReferences(words: String?) {
        profiles.writableDatabase.execSQL("DROP TRIGGER IF EXISTS refuse_1204")
        if (words != null) profiles.writableDatabase.execSQL("CREATE TRIGGER refuse_1204 BEFORE INSERT ON profile_references " +
            "BEGIN SELECT RAISE(ABORT, '$words'); END")
    }

    // ---- whose portrait ----

    private fun spec(i: Int) = SyntheticFace.Spec(480, 480, 0.44f + i % 7 * 0.02f, 0.5f, 0.82f + i % 5 * 0.04f)

    /** Far apart for neighbours in the list. */
    private fun ground(i: Int): Int = Color.HSVToColor(floatArrayOf(i * 137.5f % 360f, .55f + i % 3 * .15f, .85f - i % 2 * .25f))

    /** Whose ground is drawn in the lower left corner of the portrait in [tile], or null for nobody's. */
    fun portraitIn(compose: ComposeTestRule, tile: SemanticsMatcher): String? {
        val shot = compose.onNode(tile).captureWhole().asAndroidBitmap()
        val side = shot.width
        if (shot.height < side) return null
        val pixel = shot.getPixel(side * 6 / 100, side * 94 / 100)
        fun far(a: Int, b: Int) = listOf(Color.red(a) - Color.red(b), Color.green(a) - Color.green(b), Color.blue(a) - Color.blue(b))
            .sumOf { it * it }
        val nearest = names.indices.minBy { far(ground(it), pixel) }
        return names[nearest].takeIf { far(ground(nearest), pixel) < 15 * 15 }
    }

    // ---- the library ----

    private fun insertPhotos() {
        val now = System.currentTimeMillis() + 4 * 86_400_000L
        names.indices.forEach { i ->
            val taken = now - i * 60_000L
            val uri = requireNotNull(target.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_SWAP1204_$i.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$FOLDER/")
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })) { "Could not create synthetic photo $i" }
            photos += uri
            val drawn = SyntheticFace.argb(spec(i))
            val ground = ground(i)
            for (p in drawn.indices) if (drawn[p] == PLAIN) drawn[p] = ground
            val bitmap = Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888).apply { setPixels(drawn, 0, 480, 0, 0, 480, 480) }
            try {
                requireNotNull(target.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it))
                }
            } finally { bitmap.recycle() }
            target.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null)
        }
    }

    private fun installHost() {
        val file = File(dir.apply { mkdirs() }, "faces.db")
        val context: Context = object : ContextWrapper(target) {
            override fun getDatabasePath(name: String): File = file
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
                SQLiteDatabase.openOrCreateDatabase(file, factory)
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
                SQLiteDatabase.openDatabase(file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        }
        store = FaceIndexStore(context)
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
            optInMemory = optIn,
            faceCropDecoder = MediaStoreFaceCropDecoder(target.contentResolver)
        )
        PeopleDiscoveryHost.replaceAppForTest(host)
    }

    private fun box(i: Int) = spec(i).run {
        IndexedFaceBox((cx - faceA) / width, (cy - faceB) / height, (cx + faceA) / width, (cy + faceB) / height)
    }

    /** Publishes through "Discover faces", answers the scan with one person for each photo and names them. */
    fun discover(compose: ComposeTestRule) {
        compose.openPeopleSection(WAIT_MS)
        compose.waitForNode(hasTestTag("atlas-people-home"), WAIT_MS, useUnmergedTree = true)
        compose.tap(hasText("Discover faces"), timeoutMs = WAIT_MS) {
            PeopleScanWorkRuntime.acquire(target)?.use { true } == true ||
                compose.exists(hasTestTag("atlas-people-progress-line"), useUnmergedTree = true)
        }
        compose.awaitThat("a published catalogue", WAIT_MS) { PeopleScanWorkRuntime.acquire(target)?.use { true } == true }
        val epoch = requireNotNull(store.activeEpoch())
        val places = photos.withIndex().flatMap { (i, uri) ->
            FaceMediaSourceKey.canonicalKeysForMediaStoreRow(MediaStore.VOLUME_EXTERNAL_PRIMARY,
                requireNotNull(uri.lastPathSegment).toLong()).map { it to i }
        }.toMap()
        fun review() = requireNotNull(host.reviewState(epoch))
        var seen = 0
        while (true) {
            val lease = store.claim(epoch, 60_000) ?: break
            val i = places[lease.media.key]
            check(store.completeEmbeddings(lease, listOfNotNull(i?.let(::box)),
                listOfNotNull(i?.let { own -> FloatArray(SFaceModel.DIMENSION) { if (it == own) 1f else 0f } }),
                SFaceModel.EMBEDDER_VERSION)) { "${lease.media.key} was not stored" }
            if (i != null) seen++
        }
        check(seen == names.size) { "expected ${names.size} published photos, found $seen" }
        check(store.materializeClusters(epoch))
        for (group in review().clusters.unknownClusters) {
            val uid = group.id.anchor.localHex
            val key = requireNotNull(host.identityFaceSource(epoch, uid)) { "no photo for the face $uid" }.first
            val i = photos.indexOfFirst { it.lastPathSegment == Uri.parse(key).lastPathSegment }
            check(i >= 0) { "the face $uid is in $key, which is not of this library" }
            check(host.review(PeopleClusterReviewCommand(review(),
                PeopleReviewAction.NameCluster(group.id, PersonKey("native-$uid"), names[i])))) { "${names[i]} was not named" }
        }
        // The host re-reads on its change counter: pause and resume only bump it.
        host.pause()
        host.resume()
        compose.awaitThat("the people are listed", WAIT_MS) {
            compose.exists(hasTestTag("atlas-native-person-album"), useUnmergedTree = true)
        }
    }

    /** Opens the newest photo from Pictures and, from its menu, the list of people to swap in. */
    fun openSwapPerson(compose: ComposeTestRule) {
        compose.tap(hasTestTag("atlas-nav-photos"), timeoutMs = WAIT_MS) { compose.exists(photo(0)) }
        compose.tap(photo(0), timeoutMs = WAIT_MS) { compose.exists(hasTestTag("atlas-viewer-more")) }
        compose.tap(hasTestTag("atlas-viewer-more"), timeoutMs = WAIT_MS) { compose.exists(hasTestTag("atlas-viewer-swap-person")) }
        compose.tap(hasTestTag("atlas-viewer-swap-person"), timeoutMs = WAIT_MS) { compose.exists(hasTestTag("swap-person-sheet")) }
        compose.waitForNode(hasTestTag("swap-person-tile"), WAIT_MS)
    }

    fun photo(i: Int) = hasTestTag("atlas-timeline-media-${photos[i].lastPathSegment}")
    fun tile(name: String) = hasTestTag("swap-person-tile") and hasContentDescription(name)

    private companion object {
        const val FOLDER = "ATLAS-SwapManage-1204"
        const val WAIT_MS = 60_000L
        /** What [SyntheticFace] draws around a head. */
        val PLAIN = Color.rgb(70, 90, 120)
    }
}
