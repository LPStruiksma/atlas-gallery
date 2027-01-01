package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/**
 * [answer] with the values of the last run of the screen that asks. The states it reads run a reader again only
 * when they change the answer (#2592).
 */
@Composable
internal fun <T> rememberAnswer(answer: () -> T): State<T> {
    val latest = rememberUpdatedState(answer)
    return remember { derivedStateOf { latest.value() } }
}

/**
 * A state that changes and is read in [content] runs [content] again and not the screen around it (#2592).
 * A composable function inside another function does not do that: its reads count for the outer one.
 */
@Composable
internal fun RunsAlone(content: @Composable () -> Unit) = content()
