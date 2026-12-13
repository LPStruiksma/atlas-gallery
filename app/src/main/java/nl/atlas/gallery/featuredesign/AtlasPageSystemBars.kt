package nl.atlas.gallery.featuredesign

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * In-composition secondary pages use the Atlas theme rather than the black
 * AI Edit canvas. Restore the host's exact icon appearance and bar colours
 * when the secondary page closes, without changing unrelated window flags.
 */
@Suppress("DEPRECATION")
@Composable
fun AtlasPageSystemBars() {
    val view = LocalView.current
    val dark = LocalAtlasDark.current
    val window = generateSequence(view.context as Context?) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>().firstOrNull()?.window
    DisposableEffect(window, view, dark) {
        if (window == null) {
            onDispose { }
        } else {
            val controller = WindowCompat.getInsetsController(window, view)
            val previousStatus = controller.isAppearanceLightStatusBars
            val previousNavigation = controller.isAppearanceLightNavigationBars
            val previousStatusColor = window.statusBarColor
            val previousNavigationColor = window.navigationBarColor
            val color = if (dark) android.graphics.Color.rgb(11, 13, 16)
                else android.graphics.Color.WHITE
            window.statusBarColor = color
            window.navigationBarColor = color
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
            onDispose {
                controller.isAppearanceLightStatusBars = previousStatus
                controller.isAppearanceLightNavigationBars = previousNavigation
                window.statusBarColor = previousStatusColor
                window.navigationBarColor = previousNavigationColor
            }
        }
    }
}
