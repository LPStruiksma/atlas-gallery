package nl.atlas.gallery.featurecollections

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.GalleryProviderSnapshotChanged
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.GalleryRepository
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.necessaryPermissions
import nl.atlas.gallery.readGalleryMediaGrant
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** #2619. Only the upgrade host supplies a phase. Never adopt shell identity for a gallery read. */
@RunWith(AndroidJUnit4::class)
class CollectionsAccessLifecycleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val phase = args.getString("atlasCollectionsPhase").orEmpty()
    private val volume = args.getString("atlasCollectionsVolume") ?: "none"
    private val marker = context.getSharedPreferences("org2619", 0)
    private val names = listOf("org2619-red.png", "org2619-blue.png", "org2619-green.png")
    private val paths = names.mapIndexed { i, name ->
        val root = if (i == 2) "/storage/$volume" else "/sdcard"
        "$root/Pictures/$name"
    }

    @Test fun albumAcrossProcesses() {
        assumeTrue(phase.isNotEmpty())
        check(volume == "none" || volume.matches(Regex("[0-9a-fA-F]{4}-[0-9a-fA-F]{4}")))
        val count = if (volume == "none") 2 else 3
        if (phase == "cleanup") {
            CollectionLedger(context, DB).use { evidence(it) }
            paths.take(count).forEach { shell("rm -f $it") }
            scan(paths.take(2), deleting = true)
            context.deleteDatabase(DB)
            check(marker.edit().clear().commit())
            return
        }
        val adding = when (phase) {
            "seed" -> listOf(0, 1)
            "mounted" -> listOf(2)
            else -> emptyList()
        }
        for (i in adding) {
            // Shell owns these files. App-owned media would bypass the partial grant.
            val path = paths[i]
            shell("mkdir -p ${path.substringBeforeLast('/')}")
            shell("echo ${Base64.encodeToString(photo(i), Base64.NO_WRAP)} | base64 -d > $path")
        }
        if (adding.isNotEmpty()) scan(adding.map { paths[it] })
        if (phase == "selected") selectOne()
        if (phase == "reset" || phase == "remounted") scan(paths.reversed())

        val grant = readGalleryMediaGrant(context)
        val volumes = mountedMediaVolumes(context)
        val rows = load()
        val visible = rows.filter { it.name in names }
        Log.i(TAG, "phase=$phase grant=$grant volumes=$volumes rows=${visible.map { it.name to locator(it) }}")
        check(grant == readGalleryMediaGrant(context))
        if (phase == "selected") {
            check(grant.selected && !grant.images && !grant.videos && visible.size == 1)
        } else {
            check(grant.images && grant.videos)
            check(visible.map { it.name }.sorted() == names.take(if (phase == "unmounted") 2 else count).sorted())
        }
        if (count == 3) {
            check((volume.lowercase() in volumes) == (phase != "unmounted"))
            if (phase != "unmounted") check(visible.single { it.name == names[2] }.volumeName == volume.lowercase())
        }
        val catalogue = checkNotNull(collectionsCatalogueOf(GalleryPublishedInventory(1, rows, grant)) { volumes })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val runtime = CollectionsRuntime(AndroidCollectionsEnvironment(context, DB), scope, pauseMillis = 0)
        try {
            runBlocking {
                if (adding.isNotEmpty()) runtime.edit { ledger ->
                    val album = if (phase == "seed") ledger.createList("ORG-2619", 1) else ledger.collections().single()
                    if (phase == "seed") check(marker.edit().putString("album", album.uid).commit())
                    for (i in adding) {
                        val row = visible.single { it.name == names[i] }
                        checkBytes(i, row)
                        val id = ledger.add(album.id, listOf(row), 2).newMembers.single()
                        val uid = ledger.refs().single { it.id == id }.ref.uid
                        check(marker.edit().putLong("id$i", id).putString("uid$i", uid).commit())
                    }
                }
                CollectionLedger(context, DB).use { ledger ->
                    if (phase == "reset") {
                        val before = ledger.refs().associate { it.ref.path.displayName to it.ref.row }
                        Log.i(TAG, "phase=reset before=$before")
                        check(visible.any { it.id != before.getValue(it.name).mediaId }) { "No row renumbered" }
                        for (row in visible) {
                            val old = checkNotNull(before.getValue(row.name).providerVersion)
                            check(checkNotNull(row.providerVersion) != old) { "Unchanged version for ${row.name}" }
                        }
                    }
                    runtime.refresh(catalogue)
                    verify(ledger, runtime, count, visible)
                    runtime.awaitBackground()
                    verify(ledger, runtime, count, visible)
                }
            }
        } finally {
            runtime.close()
            scope.cancel()
        }
    }

    private fun locator(row: MediaRecord) = MediaRowLocator(row.volumeName, row.id, row.providerVersion)

    private fun evidence(ledger: CollectionLedger) {
        Log.i(TAG, "phase=$phase counts=${ledger.counts()} reasons=" +
            ledger.refs().joinToString { "${it.id}=${it.state}/${it.reason}" })
    }

    private fun verify(ledger: CollectionLedger, runtime: CollectionsRuntime, count: Int, visible: List<MediaRecord>) {
        evidence(ledger)
        val album = ledger.collections().single()
        check(album.uid == marker.getString("album", null))
        val members = ledger.members(album.id).map { it.stored }
        val view = checkNotNull(runtime.snapshot.value).views.getValue(album.id)
        check(members.size == count && view.total == count && view.refIds.size == view.records.size)
        check(view.refIds.distinct().size == view.refIds.size && members.map { it.id }.containsAll(view.refIds))
        check(view.inaccessible == if (phase == "selected" || phase == "unmounted") 1 else 0)
        for (i in 0 until count) {
            val id = marker.getLong("id$i", -1)
            val stored = members.single { it.id == id }
            check(stored.ref.uid == marker.getString("uid$i", null))
            val shown = view.refIds.indexOf(id)
            val expected = visible.singleOrNull { it.name == names[i] }
            if (expected == null) {
                val reason = if (phase == "selected") MediaRefReason.ACCESS_LIMITED else MediaRefReason.VOLUME_NOT_MOUNTED
                check(shown < 0 && stored.state == MediaRefState.INACCESSIBLE && stored.reason == reason)
            } else if (shown < 0) {
                check(phase == "reset" && stored.reason != null &&
                    (stored.state == MediaRefState.AMBIGUOUS || stored.state == MediaRefState.MISSING))
            } else {
                val row = view.records[shown]
                check(stored.state == MediaRefState.LIVE && stored.ref.row == locator(row))
                check(locator(expected) == locator(row))
                checkBytes(i, row)
            }
        }
    }

    private fun checkBytes(i: Int, row: MediaRecord) {
        val actual = checkNotNull(context.contentResolver.openInputStream(Uri.parse(row.uri))).use { it.readBytes() }
        check(photo(i).contentEquals(actual)) { "Wrong photo for ${names[i]} at ${row.uri}" }
    }

    private fun photo(i: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(listOf(Color.RED, Color.BLUE, Color.GREEN)[i])
        return ByteArrayOutputStream().also {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            bitmap.recycle()
        }.toByteArray()
    }

    private fun shell(command: String) {
        val pipes = instrumentation.uiAutomation.executeShellCommandRwe("sh")
        ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use { it.write("$command && echo OK\n".toByteArray()) }
        fun read(i: Int) = ParcelFileDescriptor.AutoCloseInputStream(pipes[i]).use { it.bufferedReader().readText() }
        val out = read(0)
        val err = read(2)
        Log.i(TAG, "$command stdout=$out stderr=$err")
        check(err.isBlank() && out.trim() == "OK") { "$command: stdout=$out stderr=$err" }
    }

    private fun scan(files: List<String>, deleting: Boolean = false) {
        val done = CountDownLatch(files.size)
        val found = java.util.concurrent.atomic.AtomicInteger()
        MediaScannerConnection.scanFile(context, files.toTypedArray(), null) { path, uri ->
            Log.i(TAG, "phase=$phase scan=$path uri=$uri")
            if (uri != null) found.incrementAndGet()
            done.countDown()
        }
        check(done.await(45, TimeUnit.SECONDS) && (deleting || found.get() == files.size)) { "Scan failed for $files" }
    }

    private fun load(): List<MediaRecord> {
        val repository = GalleryRepository(context)
        repeat(8) {
            try {
                return repository.load()
            } catch (changed: GalleryProviderSnapshotChanged) {
                Log.i(TAG, "phase=$phase scan refused", changed)
            }
        }
        return repository.load()
    }

    // Use Android's picker as in MediaLocationPermissionProbeTest. Either generated
    // photo may be first. The subsequent fresh query determines which one won.
    private fun selectOne() {
        val done = CountDownLatch(1)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.activityResultRegistry.register(
                    "org2619", ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    Log.i(TAG, "picker result=$it")
                    done.countDown()
                }.launch(necessaryPermissions())
            }
            click("selected photos") { it.viewIdResourceName.orEmpty().endsWith(":id/permission_allow_selected_button") }
            click("thumbnail") { it.viewIdResourceName.orEmpty().endsWith(":id/icon_thumbnail") }
            click("confirm selection") {
                val id = it.viewIdResourceName.orEmpty()
                val label = it.text?.toString().orEmpty()
                id.endsWith(":id/button_add") || id.endsWith(":id/button_apply") ||
                    label == "Done" || label.startsWith("Add (") || label.startsWith("Allow (")
            }
            check(done.await(30, TimeUnit.SECONDS)) { "No permission result" }
        }
    }

    private fun click(step: String, matches: (AccessibilityNodeInfo) -> Boolean) {
        fun nodes(root: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> =
            if (root == null) emptyList() else listOf(root) + (0 until root.childCount).flatMap { nodes(root.getChild(it)) }
        val automation = instrumentation.uiAutomation
        val changes = java.util.concurrent.Semaphore(0)
        automation.setOnAccessibilityEventListener { changes.release() }
        try {
            val deadline = android.os.SystemClock.elapsedRealtime() + 30_000
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                changes.drainPermits()
                var target = nodes(automation.rootInActiveWindow).firstOrNull(matches)
                while (target != null) {
                    if (target.isClickable && target.isEnabled &&
                        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                    target = target.parent
                }
                changes.tryAcquire(250, TimeUnit.MILLISECONDS)
            }
            error("Picker failed at $step: " + nodes(automation.rootInActiveWindow).joinToString("\n"))
        } finally {
            automation.setOnAccessibilityEventListener(null)
        }
    }

    private companion object {
        const val TAG = "ATLAS_COLLECTIONS"
        const val DB = "org2619.db"
    }
}
