package nl.atlas.gallery.testkit

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import nl.atlas.gallery.featureface.work.PeopleScanWorkScheduler
import nl.atlas.gallery.featuremedia.MicroThumbnailWarmScheduler

/*
 * REAL-USE-1 (#1925): use Atlas the way the owner does. Five owner-found
 * incidents in a week (autodev#2365, #2276, #2279, #2281, #2282) passed every
 * emulator journey because those journeys ran with animations off, on a still
 * library, never left a screen and pressed Back one page at a time. These
 * helpers let an existing journey run the owner's way instead. Each failure
 * names the variant, the step and describeDevice().
 */

private const val REAL_USE_TAG = "ATLAS_REAL_USE"

// ---------------------------------------------------------------------------
// Motion on

private val MOTION_SCALES = listOf(
    "window_animation_scale", "transition_animation_scale", "animator_duration_scale")

/**
 * Runs [body] with window, transition and animator scale 1, the phone's own
 * defaults, and puts each old value back afterwards, also when [body] fails
 * (rule 7). CI emulators run at 0 (`disable-animations: true`), so without
 * this every journey shows the reduce-motion path (autodev#2365).
 */
fun <T> withRealMotion(body: () -> T): T {
    val before = MOTION_SCALES.associateWith { testShell("settings get global $it") }
    MOTION_SCALES.forEach { testShell("settings put global $it 1") }
    Log.i(REAL_USE_TAG, "real motion on (was $before)")
    try {
        return body()
    } finally {
        before.forEach { (name, value) ->
            if (value == "null" || value.isEmpty()) testShell("settings delete global $name")
            else testShell("settings put global $name $value")
        }
        Log.i(REAL_USE_TAG, "real motion restored: " +
            MOTION_SCALES.joinToString { "$it=" + testShell("settings get global $it") })
    }
}

/** The three motion scales as the device reports them now, for assertions and failure text. */
fun motionScales(): Map<String, String> =
    MOTION_SCALES.associateWith { testShell("settings get global $it") }

// ---------------------------------------------------------------------------
// Busy library

/**
 * What [busyLibrary] did, for the journey's assertions and failure text.
 * Work states are the distinct WorkManager states seen, with the ms since the
 * block started (`RUNNING@120`).
 */
class BusyLibrary internal constructor(private val started: Long) {
    internal val inserted = AtomicInteger()
    internal val churned = AtomicInteger()
    internal val batches = AtomicInteger()
    internal val writerFailure = Collections.synchronizedList(mutableListOf<String>())
    internal val states = Collections.synchronizedMap(linkedMapOf<String, MutableList<String>>())
    internal val ownIds = Collections.synchronizedMap(mutableMapOf<String, Set<java.util.UUID>>())
    internal val cleanupFailures = Collections.synchronizedList(mutableListOf<String>())

    /** MediaStore rows this block has written so far (inserts plus churn writes). */
    val mediaStoreWrites: Int get() = inserted.get() + churned.get()

    /** True once the named unique work left ENQUEUED: it ran (RUNNING seen, or already finished). */
    fun ran(work: String): Boolean = synchronized(states) {
        states[work].orEmpty().filterNot { it.startsWith("before:") }.any {
            it.startsWith("RUNNING") || it.startsWith("SUCCEEDED") || it.startsWith("FAILED")
        }
    }

    internal fun record(work: String, state: String) = synchronized(states) {
        val seen = states.getOrPut(work) { mutableListOf() }
        if (seen.lastOrNull()?.substringBefore('@') != state) {
            seen += "$state@${SystemClock.uptimeMillis() - started}"
        }
    }

    fun report(): String = synchronized(states) {
        "busy library: ${inserted.get()} synthetic rows inserted in ${batches.get()} batches, " +
            "${churned.get()} churn writes" +
            (if (writerFailure.isEmpty()) "" else ", writer failed: ${writerFailure.joinToString()}") +
            (if (cleanupFailures.isEmpty()) "" else ", cleanup failed: ${cleanupFailures.joinToString(" || ")}") +
            "; work: " + states.entries.joinToString { (name, seen) -> "$name ${seen.joinToString(" ")}" }
    }

    companion object {
        const val PEOPLE_SCAN = PeopleScanWorkScheduler.UNIQUE_NAME
        const val THUMBNAIL_WARM = "atlas-micro-warm-charging-v1"
    }
}

/**
 * Runs [body] while the library is busy the way a phone's is after new photos
 * arrive (autodev#2279, #2281): a writer inserts [items] synthetic, flat-colour
 * PNGs into MediaStore in batches of [batch], then keeps replacing one row
 * every [churnMs] until the block ends; the People scan and the thumbnail warm
 * work are enqueued through their real schedulers, with the device reporting
 * AC charging so their constraints hold. Afterwards both works are cancelled,
 * every row is deleted and the battery state is reset (rule 7).
 *
 * The People scan worker reauthorizes on its own: without a stored opt-in it
 * ends at once. A journey that needs real face work opts in first.
 */
fun <T> busyLibrary(
    items: Int = 120, batch: Int = 20, churnMs: Long = 250L,
    folder: String = "ATLAS-Busy-Library-1925", body: (BusyLibrary) -> T
): T {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val busy = BusyLibrary(SystemClock.uptimeMillis())
    val rows = Collections.synchronizedList(mutableListOf<Uri>())
    val stop = AtomicBoolean(false)
    var bodyFailure: Throwable? = null
    testShell("dumpsys battery set ac 1")
    testShell("dumpsys battery set status 2")
    val writer = Thread({ writeBusyLibrary(context, busy, rows, stop, items, batch, churnMs, folder) },
        "atlas-busy-library-writer")
    val watcher = Thread({ watchWork(context, busy, stop) }, "atlas-busy-library-watcher")
    try {
        writer.start()
        // Work an earlier test left behind (a 5-minute hold retry, say) would make
        // KEEP a no-op; record it, cancel it, and start both now.
        val manager = WorkManager.getInstance(context.applicationContext)
        for (name in listOf(BusyLibrary.PEOPLE_SCAN, BusyLibrary.THUMBNAIL_WARM)) {
            val left = runCatching { manager.getWorkInfosForUniqueWork(name).get(2, TimeUnit.SECONDS) }
                .fold({ l -> l.map { it.state }.distinct().joinToString("+").ifEmpty { "none" } },
                    { "unreadable(${it.javaClass.simpleName}: ${it.message})" })
            busy.record(name, "before:$left")
        }
        PeopleScanWorkScheduler.cancel(context)
        MicroThumbnailWarmScheduler.cancel(context)
        PeopleScanWorkScheduler.enqueueAfterVerifiedOptIn(context)
        MicroThumbnailWarmScheduler.enqueue(context)
        // Only this block's own executions count: earlier, cancelled ones are left out by id.
        for (name in listOf(BusyLibrary.PEOPLE_SCAN, BusyLibrary.THUMBNAIL_WARM)) {
            val ids = runCatching { manager.getWorkInfosForUniqueWork(name).get(2, TimeUnit.SECONDS) }
                .getOrDefault(emptyList()).filter { !it.state.isFinished }.map { it.id }.toSet()
            busy.ownIds[name] = ids
        }
        watcher.start()
        Log.i(REAL_USE_TAG, "busy library started: $items rows in batches of $batch into $folder")
        return body(busy)
    } catch (failure: Throwable) {
        bodyFailure = failure
        throw failure
    } finally {
        stop.set(true)
        writer.join(10_000L)
        watcher.join(5_000L)
        cleanup(busy, "cancel People scan") { PeopleScanWorkScheduler.cancel(context) }
        cleanup(busy, "cancel thumbnail warm") { MicroThumbnailWarmScheduler.cancel(context) }
        synchronized(rows) { rows.toList() }.forEach { row ->
            cleanup(busy, "delete $row") {
                val deleted = context.contentResolver.delete(row, null, null)
                check(deleted == 1) { "MediaStore deleted $deleted rows for $row" }
            }
        }
        cleanup(busy, "battery reset") { testShell("dumpsys battery reset") }
        Log.i(REAL_USE_TAG, busy.report())
        if (busy.cleanupFailures.isNotEmpty()) {
            val cleanupFailure = AssertionError(
                "busy library cleanup failed: ${busy.cleanupFailures.joinToString(" || ")}")
            bodyFailure?.addSuppressed(cleanupFailure) ?: throw cleanupFailure
        }
    }
}

/** Runs one cleanup step; a failure is kept whole and the remaining steps still run. */
private fun cleanup(busy: BusyLibrary, step: String, action: () -> Unit) {
    try {
        action()
    } catch (failure: Throwable) {
        Log.e(REAL_USE_TAG, "busy library cleanup '$step' failed", failure)
        busy.cleanupFailures += "$step: ${Log.getStackTraceString(failure)}"
    }
}

private fun writeBusyLibrary(
    context: Context, busy: BusyLibrary, rows: MutableList<Uri>, stop: AtomicBoolean,
    items: Int, batch: Int, churnMs: Long, folder: String
) {
    var step = 0
    try {
        while (!stop.get() && step < items) {
            repeat(minOf(batch, items - step)) { rows += insertBusyRow(context, folder, ++step) }
            busy.inserted.set(step)
            busy.batches.incrementAndGet()
            pause(stop, churnMs)
        }
        // Keep the library moving until the block ends: drop the oldest row, add a new one.
        while (!stop.get()) {
            val oldest = synchronized(rows) { rows.removeFirstOrNull() }
            oldest?.let { context.contentResolver.delete(it, null, null) }
            rows += insertBusyRow(context, folder, ++step)
            busy.churned.incrementAndGet()
            pause(stop, churnMs)
        }
    } catch (failure: Throwable) {
        busy.writerFailure += "at row $step: ${Log.getStackTraceString(failure)}"
        Log.e(REAL_USE_TAG, "busy library writer failed at row $step", failure)
    }
}

private fun insertBusyRow(context: Context, folder: String, step: Int): Uri {
    val taken = System.currentTimeMillis() - step * 3_600_000L
    val uri = requireNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_BUSY_1925_$step.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$folder/")
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })) { "MediaStore refused busy-library row $step" }
    val bitmap = Bitmap.createBitmap(96, 72, Bitmap.Config.ARGB_8888)
    try {
        bitmap.eraseColor(Color.HSVToColor(floatArrayOf((step * 37f) % 360f, 0.5f, 0.8f)))
        requireNotNull(context.contentResolver.openOutputStream(uri)) {
            "no output stream for busy-library row $step"
        }.use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    } finally {
        bitmap.recycle()
    }
    context.contentResolver.update(uri, ContentValues().apply {
        put(MediaStore.MediaColumns.IS_PENDING, 0)
    }, null, null)
    return uri
}

private fun watchWork(context: Context, busy: BusyLibrary, stop: AtomicBoolean) {
    val manager = WorkManager.getInstance(context.applicationContext)
    while (!stop.get()) {
        for (name in listOf(BusyLibrary.PEOPLE_SCAN, BusyLibrary.THUMBNAIL_WARM)) {
            val own = busy.ownIds[name].orEmpty()
            val infos = runCatching { manager.getWorkInfosForUniqueWork(name).get(2, TimeUnit.SECONDS) }
            val state = infos.fold({ list ->
                list.filter { it.id in own }.map { it.state }.distinct().joinToString("+")
                    .ifEmpty { if (own.isEmpty()) "none-enqueued" else "none" }
            }, { "unreadable(${Log.getStackTraceString(it)})" })
            busy.record(name, state)
        }
        pause(stop, 40L)
    }
}

/** A writer's pacing, not a test wait: returns early when the block ends. */
private fun pause(stop: AtomicBoolean, ms: Long) {
    val until = SystemClock.uptimeMillis() + ms
    while (!stop.get() && SystemClock.uptimeMillis() < until) SystemClock.sleep(10L)
}

/**
 * [awaitThat] for a journey inside [busyLibrary]: a timeout also says what the
 * busy library had done by then, so a red run shows whether the work ran.
 */
fun ComposeTestRule.awaitThat(
    busy: BusyLibrary, label: String, timeoutMs: Long = 15_000L, condition: () -> Boolean
) {
    try {
        awaitThat(label, timeoutMs, condition)
    } catch (timeout: AssertionError) {
        throw AssertionError("${timeout.message}; ${busy.report()}", timeout)
    }
}

/**
 * A busy library republishes the catalogue, and a list can replace the row
 * under the pointer (#1407; PR #1930 run 48894037823: "tap(): the node
 * disappeared" on the People tile). Before tapping a row on a busy screen,
 * wait until the node matched by [matcher] is the same node at the same place
 * for [quietMs] of real time. Logs how long it took; a timeout names the node.
 */
fun ComposeTestRule.awaitSteady(matcher: SemanticsMatcher, quietMs: Long = 1_000L,
    timeoutMs: Long = 30_000L) {
    val start = SystemClock.uptimeMillis()
    var last: Pair<Int, androidx.compose.ui.geometry.Rect>? = null
    var since = start
    var changes = 0
    awaitThat("${matcher.description} to hold still for $quietMs ms", timeoutMs) {
        val node = onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).singleOrNull()
        val now = SystemClock.uptimeMillis()
        val seen = node?.let { it.id to it.boundsInRoot }
        if (seen == null || seen != last) {
            if (last != null) changes++
            last = seen
            since = now
            false
        } else now - since >= quietMs
    }
    Log.i(REAL_USE_TAG, "steady ${matcher.description} after ${SystemClock.uptimeMillis() - start} ms " +
        "($changes replacement(s) or moves)")
}

// ---------------------------------------------------------------------------
// Leave and return, recreate

/** The lifecycle the kit saw for the app's activities during one variant. */
class LifecycleTrace internal constructor(val variant: String) {
    internal val events = Collections.synchronizedList(mutableListOf<String>())
    var before: Int = 0; internal set
    var after: Int = 0; internal set

    /** Whether the activity the journey had came back as the same instance. */
    val sameInstance: Boolean get() = before == after

    fun saw(stage: Stage, instance: Int = before): Boolean =
        synchronized(events) { events.any { it == "${instance.toString(16)} $stage" } }

    override fun toString(): String =
        "$variant: activity ${before.toString(16)} -> ${after.toString(16)}; " +
            synchronized(events) { events.joinToString() }
}

/** How [recreateMidTask] recreates the activity. */
enum class Recreate {
    /** Rotate to landscape and back with the device's own rotation, on the real activity. */
    ROTATION,
    /** "Don't keep activities": leave with Home, the system destroys it, return from the launcher. */
    DONT_KEEP_ACTIVITIES
}

/**
 * Leaves the app the way the owner does, mid-task: system Home (a real key
 * event), [awayMs] in the background, then back from the launcher (the same
 * MAIN/LAUNCHER intent a launcher sends), then [awaitWindowSettled]. Fails,
 * naming each lifecycle step it saw, unless the activity was stopped and then
 * started again (autodev#2276, #2281).
 */
fun ComposeTestRule.leaveAndReturn(awayMs: Long = 1_500L): LifecycleTrace =
    traced("leave and return (Home, ${awayMs} ms away, launcher)") { trace ->
        pressHome(trace)
        awayFor(trace, awayMs)
        launchFromLauncher(trace)
        awaitResumed(trace, sameInstance = true)
        assertStep(trace, "stopped while away") { trace.saw(Stage.STOPPED) }
        assertStep(trace, "started again on return") { trace.saw(Stage.STARTED) }
    }

/**
 * Recreates the real activity mid-task. [Recreate.ROTATION] turns the device
 * to landscape and back (two recreations; MainActivity declares no
 * configChanges, unlike the debug test host). [Recreate.DONT_KEEP_ACTIVITIES]
 * leaves with Home while "Don't keep activities" is on, so the system destroys
 * the activity, then returns from the launcher. Every setting is put back.
 * Fails unless a new activity instance is resumed (rule 6 settle included).
 */
fun ComposeTestRule.recreateMidTask(how: Recreate = Recreate.ROTATION): LifecycleTrace =
    traced("recreate mid-task (${how.name.lowercase()})") { trace ->
        when (how) {
            Recreate.ROTATION -> {
                val auto = testShell("settings get system accelerometer_rotation")
                val user = testShell("settings get system user_rotation")
                try {
                    testShell("settings put system accelerometer_rotation 0")
                    testShell("settings put system user_rotation 1")
                    awaitResumed(trace, sameInstance = false)
                    val landscape = trace.after
                    testShell("settings put system user_rotation 0")
                    awaitThat("${trace.variant}: a second new activity after turning back") {
                        resumedInstance()?.let { it != landscape && it != trace.before } == true
                    }
                    trace.after = resumedInstance() ?: 0
                } finally {
                    // Auto-rotate first. The other way round a saved user_rotation of 1 turns the
                    // screen to landscape and back: two more activities while the test goes on.
                    restoreSystem("accelerometer_rotation", auto)
                    restoreSystem("user_rotation", user)
                }
                awaitWindowSettled()
            }
            Recreate.DONT_KEEP_ACTIVITIES -> {
                // The setting alone does not reach the running system (run 48887254449,
                // shard 1: Home stopped the activity but never destroyed it). Developer
                // options call IActivityManager.setAlwaysFinish, which also updates the
                // live flag; the kit does the same under the shell's permission.
                val keep = testShell("settings get global always_finish_activities")
                try {
                    setAlwaysFinish(true)
                    pressHome(trace)
                    awaitThat("${trace.variant}: the system destroyed the activity") {
                        trace.saw(Stage.DESTROYED)
                    }
                } finally {
                    setAlwaysFinish(keep == "1")
                    if (keep == "null" || keep.isEmpty()) testShell("settings delete global always_finish_activities")
                }
                launchFromLauncher(trace)
                awaitResumed(trace, sameInstance = false)
            }
        }
        assertStep(trace, "the old activity was destroyed") { trace.saw(Stage.DESTROYED) }
    }

/** "Don't keep activities" on or off, as Developer options sets it (setting and live flag). */
private fun setAlwaysFinish(on: Boolean) {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    automation.adoptShellPermissionIdentity("android.permission.SET_ALWAYS_FINISH")
    try {
        val service = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
        Class.forName("android.app.IActivityManager")
            .getMethod("setAlwaysFinish", Boolean::class.javaPrimitiveType).invoke(service, on)
    } catch (failure: Throwable) {
        throw AssertionError("could not set Don't keep activities to $on: " +
            Log.getStackTraceString(failure), failure)
    } finally {
        automation.dropShellPermissionIdentity()
    }
    Log.i(REAL_USE_TAG, "always_finish_activities=$on (setting now " +
        testShell("settings get global always_finish_activities") + ")")
}

private fun restoreSystem(name: String, value: String) {
    if (value == "null" || value.isEmpty()) testShell("settings delete system $name")
    else testShell("settings put system $name $value")
}

private fun ComposeTestRule.traced(variant: String, steps: (LifecycleTrace) -> Unit): LifecycleTrace {
    val trace = LifecycleTrace(variant)
    val packageName = InstrumentationRegistry.getInstrumentation().targetContext.packageName
    val callback = ActivityLifecycleCallback { activity, stage ->
        if (activity.packageName == packageName) {
            trace.events += "${System.identityHashCode(activity).toString(16)} $stage"
        }
    }
    val monitor = ActivityLifecycleMonitorRegistry.getInstance()
    trace.before = requireNotNull(resumedInstance()) {
        "$variant at ${testLine()}: no app activity is resumed to start from; device: ${describeDevice()}"
    }
    onMainThread { monitor.addLifecycleCallback(callback) }
    try {
        steps(trace)
    } catch (failure: AssertionError) {
        throw AssertionError("$trace | ${failure.message}", failure)
    } finally {
        onMainThread { monitor.removeLifecycleCallback(callback) }
    }
    Log.i(REAL_USE_TAG, trace.toString())
    return trace
}

/** The identity of the app's resumed activity, or null when none is resumed. */
internal fun resumedInstance(): Int? = onMainThread {
    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        .firstOrNull { it.packageName == InstrumentationRegistry.getInstrumentation().targetContext.packageName }
        ?.let { System.identityHashCode(it) }
}

private fun ComposeTestRule.pressHome(trace: LifecycleTrace) {
    testShell("input keyevent KEYCODE_HOME")
    awaitThat("${trace.variant}: the app left the screen after Home") {
        trace.saw(Stage.STOPPED) || trace.saw(Stage.DESTROYED)
    }
}

private fun ComposeTestRule.awayFor(trace: LifecycleTrace, awayMs: Long) {
    val start = SystemClock.uptimeMillis()
    awaitThat("${trace.variant}: away for $awayMs ms", awayMs + 15_000L) {
        SystemClock.uptimeMillis() - start >= awayMs
    }
}

private fun launchFromLauncher(trace: LifecycleTrace) {
    val target = InstrumentationRegistry.getInstrumentation().targetContext
    val component = requireNotNull(target.packageManager.getLaunchIntentForPackage(target.packageName)
        ?.component) { "${trace.variant}: the app has no launcher activity" }
    // What a launcher sends: MAIN/LAUNCHER, NEW_TASK | RESET_TASK_IF_NEEDED.
    val out = testShell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
        "-f 0x10200000 -n ${component.flattenToShortString()}")
    Log.i(REAL_USE_TAG, "${trace.variant}: launcher start: ${out.replace('\n', ' ')}")
}

private fun ComposeTestRule.awaitResumed(trace: LifecycleTrace, sameInstance: Boolean) {
    awaitThat("${trace.variant}: the app resumed " +
        if (sameInstance) "(same activity)" else "(a new activity)", 30_000L) {
        val now = resumedInstance()
        now != null && (now == trace.before) == sameInstance
    }
    trace.after = resumedInstance() ?: 0
    awaitWindowSettled()
}

private fun ComposeTestRule.assertStep(trace: LifecycleTrace, step: String, ok: () -> Boolean) {
    if (!ok()) throw AssertionError("${trace.variant} at ${testLine()}: expected '$step'; " +
        "device: ${describeDevice()}")
}

// ---------------------------------------------------------------------------
// Back chains

/** One expected stop of a [backChain]: the page, and optionally the first item it must show. */
class BackStop(val label: String, val page: SemanticsMatcher, val firstItem: SemanticsMatcher? = null)

/**
 * Presses system Back (a real key event to the focused window, so a popup or
 * sheet gets it first, as on a phone) once per [stops] entry and after each
 * press waits for that stop's page and first item. A wrong page fails with the
 * step number, the whole chain and what is on screen (autodev#2282).
 */
fun ComposeTestRule.backChain(vararg stops: BackStop, timeoutMs: Long = 15_000L) {
    val chain = stops.joinToString(" → ") { it.label }
    stops.forEachIndexed { index, stop ->
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        val expected = stop.firstItem?.let { "${stop.label} showing ${it.description}" } ?: stop.label
        awaitThat("Back ${index + 1} of ${stops.size} lands on $expected (chain: $chain)", timeoutMs) {
            exists(stop.page) && (stop.firstItem == null || exists(stop.firstItem))
        }
        Log.i(REAL_USE_TAG, "back ${index + 1}/${stops.size}: ${stop.label}")
    }
}
