package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.CoroutineScope

/**
 * A [LaunchedEffect] that reads the [states] it depends on itself: a new value starts [block] again, and the
 * screen around it does not run for it (#2592). [keys] are what that screen reads anyway.
 *
 * As in a LaunchedEffect, [block] holds the values of the screen's last run, so [keys] name those that must
 * start it again.
 */
@Composable
internal fun LaunchedOn(states: () -> List<Any?>, vararg keys: Any?, block: suspend CoroutineScope.() -> Unit) {
    LaunchedEffect(*keys, *states().toTypedArray(), block = block)
}

/**
 * [answer] with the values of the last run of the screen that asks. The states it reads run a reader again only
 * when they change the answer.
 */
@Composable
internal fun <T> rememberAnswer(answer: () -> T): State<T> {
    val latest = rememberUpdatedState(answer)
    return remember { derivedStateOf { latest.value() } }
}
