package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.featureorganization.folderTrashMessage
import nl.atlas.gallery.featureorganization.folderTrashOutcome
import nl.atlas.gallery.featuretrash.TrashRowState
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #1854: the partial Delete folder result (the emulator cannot make Android
 * trash only part of a request), from the production snackbar.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class FolderTrashJvmScreenshotTest {
    private val uris = (1..42).map { "content://media/external_primary/images/media/$it" }
    private val text = folderTrashMessage("Trips", folderTrashOutcome(uris, 0, uris.withIndex()
        .associate { (i, uri) -> uri to if (i < 39) TrashRowState.TRASHED else TrashRowState.ACTIVE }, true))

    private fun shot(name: String, fontScale: Float) {
        val pair = jvmScreenshot("folder-trash-1854-$name") {
            val density = LocalDensity.current
            val messages = remember {
                SelectionResultMessages().apply {
                    show(text, action = SelectionResultAction("Undo", "undo") {},
                        secondAction = SelectionResultAction("Open Trash", "open") {})
                }
            }
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    SelectionResultSnackbarHost(messages, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
        assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
    }

    @Test fun partial() = shot("partial", 1f)
    @Test fun partialFont200() = shot("partial-font200", 2f)
}
