package nl.atlas.gallery

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** ONE-4 (#1213, ONE_ATLAS §7): Settings → Viewing → Theme. The phone decides until someone chooses. */
internal enum class AtlasTheme(val label: String) {
    PHONE("Same as phone"), LIGHT("Light"), DARK("Dark");

    /** Whether Atlas is dark while the phone's own setting is [phoneDark]. */
    fun dark(phoneDark: Boolean): Boolean = when (this) {
        PHONE -> phoneDark
        LIGHT -> false
        DARK -> true
    }
}

/**
 * The one theme choice of the app. [choice] is Compose state: the root theme and the system bar icons
 * read it, so a new choice shows at once and on every screen.
 */
internal class AtlasThemePreference private constructor(context: Context) {
    private val store = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var choice: AtlasTheme by mutableStateOf(read(store.getString(KEY, null)))
        private set

    fun choose(theme: AtlasTheme) {
        choice = theme
        store.edit().putString(KEY, theme.name).apply()
    }

    companion object {
        /** Read on Main for the first frame; warmed off Main by [StartupPreferenceWarmup]. */
        const val PREFS = "atlas_theme"
        const val KEY = "theme"

        @Volatile private var instance: AtlasThemePreference? = null

        fun of(context: Context): AtlasThemePreference = instance ?: synchronized(this) {
            instance ?: AtlasThemePreference(context.applicationContext).also { instance = it }
        }

        /** A name this version does not know follows the phone. */
        fun read(saved: String?): AtlasTheme =
            AtlasTheme.entries.firstOrNull { it.name == saved } ?: AtlasTheme.PHONE

        @androidx.annotation.VisibleForTesting
        fun forget() { instance = null }
    }
}

/** Whether Atlas is dark now: the user's choice, or the phone's setting while there is none. */
@Composable
internal fun atlasDark(): Boolean =
    AtlasThemePreference.of(LocalContext.current).choice.dark(isSystemInDarkTheme())
