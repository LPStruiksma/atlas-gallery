package nl.atlas.gallery.featureaiedit.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasHeaderVariant
import nl.atlas.gallery.featuredesign.AtlasPageHeader

/**
 * ONE-14B: the edit's lineage, all suggestions and the complete local prompt history
 * share a real secondary page. The editor remains composed beneath this surface.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiEditPromptsPage(
    trail: AiEditLineage.Trail,
    hasResult: Boolean,
    suggestions: List<String>,
    recentPrompts: List<String>,
    initialSection: Int,
    onBack: () -> Unit,
    onSelectStep: (String?) -> Unit,
    onSelectPrompt: (String) -> Unit,
    onClear: () -> Unit
) {
    val section = initialSection.coerceIn(0, 2)
    val listState = rememberLazyListState()
    val hasTrail = hasResult
    // Item indices include the optional lineage title, broken-lineage notice, steps
    // and divider. Each entry point should reveal the section it names.
    val thisEditIndex = 0
    val suggestionIndex = if (hasTrail) 2 + trail.steps.size + (if (trail.broken) 1 else 0) else 0
    val recentIndex = suggestionIndex + 3
    LaunchedEffect(section, hasTrail, trail.steps.size, trail.broken) {
        when (section) {
            1 -> listState.scrollToItem(thisEditIndex)
            2 -> listState.scrollToItem(suggestionIndex)
            else -> listState.scrollToItem(recentIndex)
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize().testTag("atlas-ai-edit-history-sheet"),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            AtlasPageHeader(title = "Prompts", variant = AtlasHeaderVariant.Page, onNavigate = onBack,
                navigateModifier = Modifier.testTag("atlas-ai-edit-prompts-back"))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (recentPrompts.isNotEmpty()) Text(
                    "${recentPrompts.size} recent",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onClear,
                    enabled = recentPrompts.isNotEmpty(),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-ai-edit-clear-history")
                ) { Text("Clear history") }
            }
            HorizontalDivider()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag("atlas-ai-edit-prompts-list"),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (hasTrail) {
                    item(key = "this-edit-title") {
                        Text("This edit", style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.testTag("atlas-ai-edit-lineage-sheet"))
                    }
                    if (trail.broken) item(key = "broken") {
                        Text("Earlier results are no longer available.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    itemsIndexed(trail.steps, key = { index, _ -> "trail-$index" }) { _, step ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .clickable { onSelectStep(step.candidateId) }
                                .testTag("atlas-ai-edit-history-${step.candidateId ?: "original"}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(step.label, modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge)
                            if (step == trail.current) Text("Shown",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    item(key = "trail-rule") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                }
                item(key = "suggestions-title") {
                    Text("Suggestions", style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.testTag("atlas-ai-edit-suggestion-sheet"))
                }
                item(key = "suggestion-chips") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        suggestions.forEachIndexed { index, suggestion ->
                            SuggestionChip(suggestion, index) { onSelectPrompt(suggestion) }
                        }
                    }
                }
                item(key = "recent-rule") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                item(key = "recent-title") {
                    Text("Recent", style = MaterialTheme.typography.titleLarge)
                }
                if (recentPrompts.isEmpty()) item(key = "recent-empty") {
                    Text("No recent prompts", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                itemsIndexed(recentPrompts, key = { index, _ -> "recent-$index" }) { index, prompt ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp)
                            .clickable { onSelectPrompt(prompt) }
                            .testTag("atlas-ai-edit-recent-$index"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(prompt, modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("›", modifier = Modifier.padding(start = 12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestionChip(text: String, index: Int, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.heightIn(min = 48.dp)
            .testTag("atlas-ai-edit-suggestion-sheet-$index"),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        onClick = onClick
    ) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
