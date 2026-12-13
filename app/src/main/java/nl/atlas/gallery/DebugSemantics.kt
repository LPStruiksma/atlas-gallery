package nl.atlas.gallery

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId

/**
 * PRIV-3 seam (#1238, Strategy amendment 2): in a debuggable build only, expose every `testTag`
 * as a UIAutomator resource id, so an external emulator driver can drive real routes without
 * instrumentation and without ending in a force-stop. A release build is unchanged.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.testTagsAsResourceIdWhenDebuggable(context: Context): Modifier =
    if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        semantics { testTagsAsResourceId = true } else this
