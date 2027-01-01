package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos

/**
 * How far a page has been built, one step a frame up to [last]. A page of text and buttons takes longer to build than
 * a frame lasts; built whole, it makes the frame late in which a finger begins to move or a fade begins. So what
 * nobody can see yet follows in the next frames. [whole] builds everything at once: a page that comes back scrolled
 * would lose its place if it were short for a moment.
 */
@Composable
internal fun rememberBuildSteps(last: Int, whole: Boolean = false): IntState {
    val step = remember { mutableIntStateOf(if (whole) last else 0) }
    LaunchedEffect(step) { while (step.intValue < last) withFrameNanos { step.intValue++ } }
    return step
}

/** [content] from step [from] on. Only this runs again when a step is made, not the page around it. */
@Composable
internal fun BuildStep(built: IntState, from: Int, content: @Composable () -> Unit) {
    val here by remember(built, from) { derivedStateOf { built.intValue >= from } }
    if (here) content()
}
