package nl.atlas.gallery

import android.accessibilityservice.AccessibilityService
import android.net.Uri
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import nl.atlas.gallery.featuretrash.TrashLoad
import nl.atlas.gallery.featuretrash.TrashRowState
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.resumedInstance
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.testShell
import nl.atlas.gallery.testkit.visibilityProblem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * #1648 with Android's real permission, in the real app: the user allows Atlas on Android's own
 * screen, once. After that a delete, its Undo and a restore change the library with no window of
 * Android in between, and deleting for good is asked by Atlas. Taken back, Android asks again.
 *
 * That nothing was asked shows in the library itself: this test never presses Allow for those
 * steps, and Android changes nothing before somebody does.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 31)
class MediaManagementJourneyTest : AcceptanceJourney() {
    private val context get() = instrumentation.targetContext

    /** Off before the app starts, and as Android had it afterwards. */
    private val permission = object : ExternalResource() {
        override fun before() = askEachTime()
        override fun after() = askEachTime()
    }

    @get:Rule val chain: RuleChain = journeyRules(permission)

    @Test fun allowedOnceInAndroidNothingIsAskedButDeletingForGood() {
        try {
            pictures()
            openSettingsRow(on = false)
            saveUiEvidence("manage-media-1648-settings-off.png")
            compose.tap(hasTestTag(ROW))
            allowOnAndroidsScreen()
            awaitRow(on = true)
            saveUiEvidence("manage-media-1648-settings-on.png")
            pictures(listOf("atlas-settings-screen"))

            val photo = insertPhoto()
            trashFromTheGrid(photo)
            awaitState("the photo in the Trash", photo, TrashRowState.TRASHED)
            compose.waitForNode(UNDO)
            saveUiEvidence("manage-media-1648-trashed.png")
            compose.tap(UNDO)
            awaitState("the photo back after Undo", photo, TrashRowState.ACTIVE)
            // Atlas has looked at the photo before it goes to the Trash again.
            compose.waitForNode(hasText("Restored 1 item"))

            seedTrash(photo)
            openSeededTrash(photo)
            preview()
            compose.tap(hasTestTag("atlas-trash-preview-restore"))
            awaitState("the photo restored from the Trash", photo, TrashRowState.ACTIVE)

            pictures()
            seedTrash(photo)
            openSeededTrash(photo)
            preview()
            askForever()
            saveUiEvidence("manage-media-1648-forever.png")
            compose.tap(hasTestTag("atlas-trash-forever-cancel")) { !compose.exists(QUESTION) }
            check(stateOf(photo) == TrashRowState.TRASHED) { "Cancel kept nothing: ${stateOf(photo)}" }
            askForever()
            compose.tap(hasTestTag("atlas-trash-forever-confirm")) { !compose.exists(QUESTION) }
            awaitState("the photo gone for good", photo, TrashRowState.MISSING)

            // Android can take it back at any time; Atlas looks again when it is about to act.
            askEachTime()
            pictures()
            val other = insertPhoto()
            trashFromTheGrid(other)
            allowConsent("move to Trash")
            awaitState("the photo in the Trash after Android's question", other, TrashRowState.TRASHED)
        } finally {
            removeCreated()
        }
    }

    // ---- Atlas ----

    private fun openSettingsRow(on: Boolean) {
        compose.waitForNode(hasTestTag("atlas-header-more"))
        compose.tap(hasTestTag("atlas-header-more")) { compose.exists(hasTestTag("atlas-library-status")) }
        compose.tap(hasTestTag("atlas-library-status")) { compose.exists(hasTestTag("atlas-settings-screen")) }
        compose.onNodeWithTag(ROW).performScrollTo()
        awaitRow(on)
        compose.awaitWindowSettled()
    }

    private fun awaitRow(on: Boolean) {
        val state = if (on) ToggleableState.On else ToggleableState.Off
        compose.awaitThat("the switch to be $state", 30_000L) {
            compose.exists(hasTestTag(ROW) and SemanticsMatcher("is $state") {
                it.config.getOrNull(SemanticsProperties.ToggleableState) == state
            })
        }
    }

    private fun trashFromTheGrid(photo: Uri) {
        val tile = showPhoto(photo)
        compose.onNode(tile).performTouchInput { longClick() }
        compose.waitForNode(hasText("1 selected"))
        compose.tap(hasTestTag("atlas-selection-trash"))
    }

    private fun openSeededTrash(photo: Uri) {
        compose.tap(hasTestTag("atlas-nav-albums")) { compose.exists(hasTestTag("atlas-collections-landing")) }
        // A refresh can add albums and types above Trash after the lazy list first found it.
        awaitLibraryStill()
        val row = hasTestTag("atlas-collections-trash-row")
        val list = "atlas-collections-list"
        compose.awaitThat("Trash to stay in view as Collections settles") {
            compose.onNodeWithTag(list).performScrollToNode(row)
            compose.liftAboveNavPill(row, list)
            compose.awaitWindowSettled()
            compose.onAllNodes(row).fetchSemanticsNodes().singleOrNull()?.let {
                it.layoutInfo.isPlaced && it.visibilityProblem() == null
            } == true
        }
        compose.tap(row) { compose.exists(hasTestTag("atlas-trash")) }
        compose.waitForNode(hasTestTag("atlas-trash-tile"))
        val load = trash.load()
        check(photo in created && load is TrashLoad.Items && !load.limited &&
            load.items.singleOrNull()?.uri == photo.toString()) { "Expected only $photo in Trash, got $load" }
    }

    private fun preview() =
        compose.tap(hasTestTag("atlas-trash-tile")) { compose.exists(hasTestTag("atlas-trash-preview")) }

    private fun askForever() {
        compose.tap(hasTestTag("atlas-trash-preview-delete")) { compose.exists(QUESTION) }
        compose.waitForNode(hasText("Delete 1 item forever?"))
    }

    private fun awaitState(what: String, photo: Uri, state: TrashRowState) =
        compose.awaitThat("$what, with no question from Android", 30_000L) { stateOf(photo) == state }

    // ---- Android ----

    /** Android's own screen writes its answer for the app's uid, and that one goes before the package's. */
    private fun askEachTime() {
        testShell("appops set --uid ${context.packageName} MANAGE_MEDIA default")
        testShell("appops set ${context.packageName} MANAGE_MEDIA default")
        check(!MediaStore.canManageMedia(context)) {
            "still allowed: ${testShell("appops get ${context.packageName} MANAGE_MEDIA")}"
        }
    }

    /** Presses the switch on the screen that Atlas opened, as a user does, and goes back. */
    private fun allowOnAndroidsScreen() {
        fun switch() = settingsRoot()?.let { root -> node(root) { it.isCheckable } }
        awaitAndroid("Android's switch for Atlas") { switch() != null }
        saveUiEvidence("manage-media-1648-android-screen.png")
        val pressed = generateSequence(switch()) { it.parent }.firstOrNull { it.isClickable }
            ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        check(pressed == true) { "Android's switch took no press ($pressed): ${androidsScreen()}" }
        awaitAndroid("Android to allow it") { MediaStore.canManageMedia(context) }
        interactiveUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        awaitAndroid("Atlas in front again") { settingsRoot() == null && resumedInstance() != null }
        compose.awaitWindowSettled()
    }

    private fun awaitAndroid(what: String, reached: () -> Boolean) = try {
        compose.awaitThat(what, 30_000L) { clearSystemAnrDialogs(); reached() }
    } catch (timeout: AssertionError) {
        throw AssertionError("${timeout.message}; Android's screen: ${androidsScreen()}", timeout)
    }

    private fun settingsRoot(): AccessibilityNodeInfo? {
        val ui = interactiveUiAutomation()
        return (ui.windows.mapNotNull { it.root } + listOfNotNull(ui.rootInActiveWindow))
            .firstOrNull { it.packageName?.toString() == "com.android.settings" }
    }

    private fun node(from: AccessibilityNodeInfo?, accept: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        if (from == null) null else if (accept(from)) from
        else (0 until from.childCount).firstNotNullOfOrNull { node(from.getChild(it), accept) }

    private fun androidsScreen(): String {
        val root = settingsRoot() ?: return "not there"
        val lines = mutableListOf<String>()
        node(root) { n ->
            listOfNotNull(n.text, n.contentDescription).filter { it.isNotBlank() }.forEach { lines += "${n.className}: $it" }
            if (n.isCheckable) lines += "${n.className}: checkable, checked=${n.isChecked}"
            false
        }
        return lines.joinToString(" | ")
    }

    private companion object {
        const val ROW = "atlas-settings-media-management"
        val QUESTION = hasTestTag("atlas-trash-forever-question")
        val UNDO = hasTestTag("atlas-trash-undo")
    }
}
