package nl.atlas.gallery

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** ONE-4 (#1213): the pages of Settings. Back goes to [parent]; from [MAIN] it leaves Settings. */
internal enum class SettingsPlace(val parent: SettingsPlace?) {
    MAIN(null),
    BACK_UP_NAMES(MAIN), GESTURES(MAIN), AI_EDIT(MAIN), SWAP_PERSON(MAIN), WHATS_NEW(MAIN), HELP(MAIN),
    REPORT(HELP), LAST_CRASH(HELP), SPEED(HELP), UPLOAD_KEY(HELP), PEOPLE_NUMBERS(HELP), MISSING_DETAILS(HELP)
}

/**
 * Which page of Settings is open and how far the two long ones are scrolled. The app holds it, so
 * Settings is where it was after Library insights, Hidden, a rotation or a new process.
 */
@Stable
internal class AtlasSettingsState(place: SettingsPlace = SettingsPlace.MAIN, main: Int = 0, help: Int = 0) {
    var place by mutableStateOf(place)
        private set
    var mainScroll by mutableStateOf(ScrollState(main))
        private set
    var helpScroll by mutableStateOf(ScrollState(help))
        private set

    fun open(place: SettingsPlace) {
        if (place == SettingsPlace.HELP && this.place == SettingsPlace.MAIN) helpScroll = ScrollState(0)
        this.place = place
    }

    fun back() { place = place.parent ?: SettingsPlace.MAIN }

    /** Settings was closed: the next visit starts at the top, or at the speed test that is still going on. */
    fun reset(speedTestRuns: Boolean = false) {
        place = if (speedTestRuns) SettingsPlace.SPEED else SettingsPlace.MAIN
        mainScroll = ScrollState(0)
        helpScroll = ScrollState(0)
    }

    companion object {
        val Saver = listSaver<AtlasSettingsState, Any>(
            save = { listOf(it.place.name, it.mainScroll.value, it.helpScroll.value) },
            restore = { (place, main, help) ->
                AtlasSettingsState(SettingsPlace.valueOf(place as String), main as Int, help as Int)
            })
    }
}

/** [open]: Settings is on screen or under the page on screen, so Back can still return to it. */
@Composable
internal fun rememberAtlasSettingsState(open: Boolean = true): AtlasSettingsState {
    val state = rememberSaveable(saver = AtlasSettingsState.Saver) { AtlasSettingsState() }
    LaunchedEffect(open) { if (!open) state.reset(SpeedTestSession.state.value.running) }
    return state
}
