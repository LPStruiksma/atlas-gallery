package nl.atlas.gallery.featureaiedit.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasSpace

/**
 * ONE-14B (#1899): the steps of this edit, every suggestion and every recent prompt on one page
 * over the editor. It replaces the Edit history, Suggestions and Recent prompts pop-ups.
 *
 * [trail] is null while the edit has no result; a tap on a step answers its candidate id, or null
 * for the original photo.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiEditPromptsPage(
    trail: AiEditLineage.Trail?,
    suggestions: List<String>,
    recentPrompts: List<String>,
    startAtSuggestions: Boolean,
    onBack: () -> Unit,
    onSelectStep: (String?) -> Unit,
    onSelectPrompt: (String) -> Unit,
    onClear: () -> Unit
) {
    // The items before "Suggestions": the heading and rule of "This edit", its note and its steps.
    val beforeSuggestions = if (trail == null) 0 else 2 + trail.steps.size + (if (trail.broken) 1 else 0)
    // Only where the page starts: rotation keeps where the user scrolled to.
    val listState = rememberLazyListState(if (startAtSuggestions) beforeSuggestions else 0)
    Surface(
        modifier = Modifier.fillMaxSize().testTag("atlas-ai-edit-history-sheet"),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            AtlasGalleryHeader(
                title = "Prompts",
                headline = AtlasHeadline.Sub,
                secondary = if (recentPrompts.isEmpty()) null else "${recentPrompts.size} recent",
                onBack = onBack,
                backTag = "atlas-ai-edit-prompts-back",
                actions = {
                    TextButton(onClick = onClear, enabled = recentPrompts.isNotEmpty(),
                        modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                            .testTag("atlas-ai-edit-clear-history")) { Text("Clear history") }
                }
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag("atlas-ai-edit-prompts-list"),
                contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter, vertical = 16.dp)
            ) {
                if (trail != null) {
                    sectionTitle("This edit", "atlas-ai-edit-lineage-sheet")
                    if (trail.broken) item { Quiet("Earlier results are no longer available.") }
                    itemsIndexed(trail.steps) { _, step ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .clickable { onSelectStep(step.candidateId) }
                                .testTag("atlas-ai-edit-history-${step.candidateId ?: "original"}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(step.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            if (step == trail.current) Quiet("Shown")
                        }
                    }
                    rule()
                }
                sectionTitle("Suggestions", "atlas-ai-edit-suggestion-sheet")
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        suggestions.forEachIndexed { index, suggestion ->
                            Surface(
                                onClick = { onSelectPrompt(suggestion) },
                                modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                                    .testTag("atlas-ai-edit-suggestion-sheet-$index"),
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer
                            ) {
                                Box(Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center) {
                                    Text(suggestion, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                rule()
                sectionTitle("Recent", "atlas-ai-edit-recent-section")
                if (recentPrompts.isEmpty()) item { Quiet("No recent prompts") }
                itemsIndexed(recentPrompts) { index, prompt ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp)
                            .clickable { onSelectPrompt(prompt) }
                            .testTag("atlas-ai-edit-recent-$index"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(prompt, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun LazyListScope.sectionTitle(text: String, tag: String) = item {
    Text(text, Modifier.padding(bottom = 8.dp).semantics { heading() }.testTag(tag),
        style = MaterialTheme.typography.titleLarge)
}

private fun LazyListScope.rule() = item { HorizontalDivider(Modifier.padding(vertical = 16.dp)) }

@Composable
private fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * A page over the editor. It comes and goes as the app's own pages do (FLOW-7A, #1592), and cuts
 * when the phone's animations are off.
 */
@Composable
internal fun AiEditPageOver(shown: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val still = remember(context) { AtlasMotion.animationsDisabled(context) }
    fun <T> move(ms: Int) = AtlasMotion.orCut(AtlasMotion.rigid<T>(ms, AtlasMotion.PageEase), still)
    val aside = { width: Int -> (width * AtlasMotion.PAGE_OVER_SHIFT).toInt() }
    AnimatedVisibility(
        visible = shown,
        enter = slideInHorizontally(move(AtlasMotion.PAGE_PUSH_MS), aside) + fadeIn(move(AtlasMotion.PAGE_PUSH_MS)),
        exit = slideOutHorizontally(move(AtlasMotion.PAGE_POP_MS), aside) + fadeOut(move(AtlasMotion.PAGE_POP_MS))
    ) { content() }
}
