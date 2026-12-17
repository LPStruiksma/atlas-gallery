package nl.atlas.gallery.featurecollections

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuresearch.SearchPeopleModeSwitch
import nl.atlas.gallery.featuresearch.localSearchDateOptions
import nl.atlas.gallery.featuresearch.parseSearchDatePhrase
import java.text.NumberFormat

/** A person the rule sheet can offer: a confirmed People key, its name and photo count. */
data class LivingPersonOption(val key: String, val name: String, val photoCount: Int)

/** Which kind of album New album makes. */
enum class NewAlbumKind { ALBUM, LIVING }

/**
 * ORG-LIVE (#1788) frame 02: the one New album sheet, now with the kind
 * choice next to the name. Album makes the list at once; Living album goes on
 * to Choose a rule with the typed name. No dialog, no wizard.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewAlbumSheet(
    existing: List<AtlasCollection>,
    onCreateAlbum: (String) -> Unit,
    onChooseRules: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state,
        modifier = Modifier.testTag("atlas-album-name-sheet")) {
        NewAlbumSheetContent(existing, onCreateAlbum, onChooseRules, onDismiss)
    }
}

/** The New album sheet's content; JVM renders draw it without the window. */
@Composable
fun NewAlbumSheetContent(
    existing: List<AtlasCollection>,
    onCreateAlbum: (String) -> Unit,
    onChooseRules: (String) -> Unit,
    onCancel: () -> Unit,
    initialName: String = "",
    initialKind: NewAlbumKind = NewAlbumKind.ALBUM,
    autoFocus: Boolean = true
) {
    var typed by rememberSaveable { mutableStateOf(initialName) }
    var kind by rememberSaveable { mutableStateOf(initialKind) }
    val check = checkAlbumName(typed, existing)
    val ok = check == AlbumNameCheck.Ok
    fun confirm() {
        if (!ok) return
        if (kind == NewAlbumKind.LIVING) onChooseRules(typed.trim()) else onCreateAlbum(typed.trim())
    }
    run {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("New album", style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.semantics { heading() })
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            if (autoFocus) androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
            OutlinedTextField(
                value = typed, onValueChange = { typed = it }, singleLine = true,
                placeholder = { Text("New album") },
                isError = check is AlbumNameCheck.Problem,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { confirm() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("atlas-album-name-field")
            )
            if (check is AlbumNameCheck.Problem) Text(check.text, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("atlas-album-name-problem"))
            Column(Modifier.selectableGroup()) {
                KindRow("Album", "You add the photos", kind == NewAlbumKind.ALBUM, "atlas-new-album-kind-album") {
                    kind = NewAlbumKind.ALBUM
                }
                KindRow("Living album", "Fills itself from rules", kind == NewAlbumKind.LIVING,
                    "atlas-new-album-kind-living") { kind = NewAlbumKind.LIVING }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .testTag("atlas-new-album-cancel")) { Text("Cancel") }
                Button(onClick = { confirm() }, enabled = ok,
                    modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget).testTag("atlas-album-name-confirm")) {
                    Text(if (kind == NewAlbumKind.LIVING) "Choose rules" else "Create")
                }
            }
        }
    }
}

@Composable
private fun KindRow(label: String, sub: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * ORG-LIVE frames 03, 04, 07: the one shared rule sheet ("Choose a rule" for
 * a new living album, "Edit rules" for a saved one). Search finds a person
 * or a date in one field; People are listed by photo count with the full A
 * to Z list one tap away; two or more people get Either / Together. The
 * count is the real number of photos the rule matches now. Save is off only
 * while the rule has no condition, never because nothing matches yet.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LivingRuleSheet(
    title: String,
    saveLabel: String,
    initial: LivingRule,
    people: List<LivingPersonOption>,
    /** Real count for a draft rule, or null while it is being worked out. */
    countOf: @Composable (LivingRule) -> Int?,
    onDraftChange: (LivingRule) -> Unit,
    onSave: (LivingRule) -> Unit,
    onDismiss: () -> Unit,
    personAvatar: (@Composable (LivingPersonOption, Modifier) -> Unit)? = null,
    nowMillis: Long = System.currentTimeMillis()
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state,
        modifier = Modifier.testTag("atlas-living-rule-sheet")) {
        LivingRuleSheetContent(title, saveLabel, initial, people, countOf, onDraftChange, onSave, personAvatar, nowMillis)
    }
}

/** The rule sheet's content; JVM renders draw it without the window. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LivingRuleSheetContent(
    title: String,
    saveLabel: String,
    initial: LivingRule,
    people: List<LivingPersonOption>,
    countOf: @Composable (LivingRule) -> Int?,
    onDraftChange: (LivingRule) -> Unit,
    onSave: (LivingRule) -> Unit,
    personAvatar: (@Composable (LivingPersonOption, Modifier) -> Unit)? = null,
    nowMillis: Long = System.currentTimeMillis(),
    initialTyped: String = "",
    initialAllPeople: Boolean = false
) {
    var rule by remember { mutableStateOf(initial) }
    var typed by rememberSaveable { mutableStateOf(initialTyped) }
    var allPeople by rememberSaveable { mutableStateOf(initialAllPeople) }
    fun change(next: LivingRule) { rule = next; onDraftChange(next) }
    val nameOf: (String) -> String? = { key -> people.firstOrNull { it.key == key }?.name }
    val byCount = remember(people) { people.sortedWith(compareByDescending<LivingPersonOption> { it.photoCount }.thenBy { it.name }) }
    val alphabetical = remember(people) { people.sortedBy { it.name.lowercase() } }
    val datePhrase = remember(typed, nowMillis / 60_000L) { parseSearchDatePhrase(typed, nowMillis) }
    val typedPeople = remember(typed, people, rule) {
        val words = typed.trim()
        if (words.isEmpty()) emptyList() else people.filter {
            it.key !in rule.personKeys && it.name.contains(words, ignoreCase = true)
        }.sortedByDescending { it.photoCount }.take(8)
    }
    val count = countOf(rule)
    run {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Text(title, style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp).semantics { heading() })
            OutlinedTextField(
                value = typed, onValueChange = { typed = it.take(80) }, singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = if (typed.isEmpty()) null else ({
                    androidx.compose.material3.IconButton(onClick = { typed = "" },
                        modifier = Modifier.size(AtlasSpace.MinimumTarget)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Clear")
                    }
                }),
                placeholder = { Text("Find a person or date") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("atlas-living-rule-search")
            )
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).padding(horizontal = 20.dp)) {
                if (typed.isNotBlank()) {
                    datePhrase?.let { phrase ->
                        item(key = "typed-date") {
                            SuggestionRow(phrase.label, "Date", "atlas-living-rule-suggestion-date") {
                                change(rule.copy(dateWindow = phrase.window)); typed = ""
                            }
                        }
                    }
                    items(typedPeople, key = { "typed-" + it.key }) { person ->
                        SuggestionRow(person.name, "Person · " + photosWord(person.photoCount),
                            "atlas-living-rule-suggestion-person", avatar = personAvatar?.let { a -> { m -> a(person, m) } }) {
                            change(rule.withPerson(LivingRulePerson(person.key, person.name))); typed = ""
                        }
                    }
                    if (datePhrase == null && typedPeople.isEmpty()) item(key = "typed-none") {
                        Text("No person or date matches “${typed.trim()}”", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp).testTag("atlas-living-rule-no-suggestion"))
                    }
                } else {
                    item(key = "chosen") {
                        Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            RuleChipsRow(rule, nameOf, combinePeople = false, onRemove = { chip ->
                                change(when (chip.kind) {
                                    LivingRuleChip.Kind.DATE -> rule.copy(dateWindow = null)
                                    LivingRuleChip.Kind.PERSON -> rule.withoutPerson(chip.key!!)
                                    else -> rule
                                })
                            })
                            if (rule.people.size >= 2) SearchPeopleModeSwitch(rule.peopleMode) {
                                change(rule.copy(peopleMode = it))
                            }
                        }
                    }
                    item(key = "people-heading") { SheetLabel(if (allPeople) "People · A to Z" else "People · most photos") }
                    val shown = (if (allPeople) alphabetical else byCount.take(PEOPLE_FIRST)).filter { it.key !in rule.personKeys }
                    if (people.isEmpty()) item(key = "no-people") {
                        Text("No named people yet. Name people in People to use them here.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp).testTag("atlas-living-rule-no-people"))
                    }
                    item(key = "people") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            shown.forEach { person ->
                                OptionChip(person.name, "atlas-living-rule-person", leading = personAvatar?.let { a -> { m -> a(person, m) } }) {
                                    change(rule.withPerson(LivingRulePerson(person.key, person.name)))
                                }
                            }
                            val more = people.size - PEOPLE_FIRST
                            if (!allPeople && more > 0) OptionChip("${NumberFormat.getIntegerInstance().format(more)} more",
                                "atlas-living-rule-people-more") { allPeople = true }
                        }
                    }
                    item(key = "dates-heading") { SheetLabel("Dates") }
                    item(key = "dates") {
                        val options = remember(nowMillis / 86_400_000L) { localSearchDateOptions(nowMillis).filter { it.window != null } }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            options.forEach { option ->
                                OptionChip(option.label, "atlas-living-rule-date", leadingIcon = true) {
                                    change(rule.copy(dateWindow = option.window))
                                }
                            }
                        }
                        Text("Or type dates, like “summer 2024” or “2019 to 2021”.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
                item(key = "end") { Spacer(Modifier.height(8.dp)) }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        !rule.hasCondition -> "Choose a person or a date"
                        count == null -> "Counting photos"
                        else -> photosWord(count)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).testTag("atlas-living-rule-count")
                )
                Button(onClick = { onSave(rule) }, enabled = rule.hasCondition,
                    modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget).testTag("atlas-living-rule-save")) {
                    Text(saveLabel)
                }
            }
        }
    }
}

private const val PEOPLE_FIRST = 8

@Composable
private fun SheetLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 16.dp, bottom = 6.dp).semantics { heading() })
}

@Composable
private fun SuggestionRow(
    title: String,
    sub: String,
    tag: String,
    avatar: (@Composable (Modifier) -> Unit)? = null,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClickLabel = "Add to rule", onClick = onClick)
            .testTag(tag).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center) {
            if (avatar != null) avatar(Modifier.size(40.dp))
            else Icon(Icons.Outlined.CalendarMonth, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun OptionChip(
    label: String,
    tag: String,
    leadingIcon: Boolean = false,
    leading: (@Composable (Modifier) -> Unit)? = null,
    onClick: () -> Unit
) {
    InputChip(
        selected = false, onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        avatar = leading?.let { l -> { Box(Modifier.size(InputChipDefaults.AvatarSize).clip(RoundedCornerShape(4.dp))) { l(Modifier.size(InputChipDefaults.AvatarSize)) } } },
        leadingIcon = if (leadingIcon) ({
            Icon(Icons.Outlined.CalendarMonth, contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize))
        }) else null,
        modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget).widthIn(max = 220.dp)
            .semantics { contentDescription = "$label, add to rule" }.testTag(tag)
    )
}

/**
 * The rule as chips. On the album header ([combinePeople]) two or more
 * people read as one chip whose words carry the logic; in the sheet each
 * chip has its own remove.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RuleChipsRow(
    rule: LivingRule,
    nameOf: (String) -> String?,
    combinePeople: Boolean,
    onRemove: ((LivingRuleChip) -> Unit)? = null,
    /** Header: a chip tap opens Edit rules. */
    onOpen: (() -> Unit)? = null,
    missingPeople: List<String> = emptyList(),
    trailing: (@Composable () -> Unit)? = null
) {
    val chips = livingRuleChips(rule, nameOf, combinePeople)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.testTag("atlas-living-rule-chips")) {
        chips.forEach { chip ->
            val unavailable = chip.kind == LivingRuleChip.Kind.UNSUPPORTED ||
                (chip.kind == LivingRuleChip.Kind.PERSON && chip.label in missingPeople) ||
                (chip.kind == LivingRuleChip.Kind.PEOPLE && missingPeople.isNotEmpty())
            InputChip(
                selected = false,
                onClick = { if (onRemove != null) onRemove(chip) else onOpen?.invoke() },
                label = { Text(chip.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = when {
                    unavailable -> ({ Icon(Icons.Outlined.ErrorOutline, contentDescription = null,
                        modifier = Modifier.size(InputChipDefaults.IconSize)) })
                    chip.kind == LivingRuleChip.Kind.DATE -> ({ Icon(Icons.Outlined.CalendarMonth, contentDescription = null,
                        modifier = Modifier.size(InputChipDefaults.IconSize)) })
                    else -> null
                },
                trailingIcon = if (onRemove != null && chip.kind != LivingRuleChip.Kind.UNSUPPORTED) ({
                    Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize))
                }) else null,
                modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget).widthIn(max = 260.dp).semantics {
                    contentDescription = chip.label + (if (unavailable) ", unavailable" else "") +
                        (if (onRemove != null) ", remove from rule" else if (onOpen != null) ", edit rules" else "")
                }.testTag(if (unavailable) "atlas-living-rule-chip-unavailable" else "atlas-living-rule-chip")
            )
        }
        trailing?.invoke()
    }
}

/**
 * ORG-LIVE frames 06-17: what a living album page shows under its title:
 * the rule as chips with "+ Rule" (the page's one lapis action), and a state
 * line only when there is something to say (updating, nothing yet,
 * unavailable, failed). Counts live in the title's count line.
 */
@Composable
fun LivingAlbumRuleBlock(
    entry: AlbumEntry,
    nameOf: (String) -> String?,
    onEditRules: () -> Unit,
    onRetry: () -> Unit
) {
    val living = entry.living ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter).padding(bottom = 8.dp)
        .testTag("atlas-living-rule-block"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val rule = living.rule
        if (rule != null) RuleChipsRow(rule, nameOf, combinePeople = true, onOpen = onEditRules,
            missingPeople = living.missingPeople) {
            TextButton(onClick = onEditRules,
                modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget).testTag("atlas-living-add-rule")) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Rule")
            }
        }
        // "3 added this week" sits under the chips, not in the one-line count
        // line, so it is never cut off at 200 % text.
        addedThisWeekWords(living.addedThisWeek)?.let { added ->
            Text(added, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("atlas-living-added"))
        }
        when (living.phase) {
            LivingAlbumState.Phase.UPDATING -> Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.testTag("atlas-living-updating")) {
                Icon(Icons.Outlined.Autorenew, contentDescription = null, modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text("Updating album", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LivingAlbumState.Phase.READY -> if (entry.shown.isEmpty()) StateText(
                "No matching photos yet", null, "atlas-living-no-matches") {
                OutlinedButton(onClick = onEditRules, modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .testTag("atlas-living-edit-rules-empty")) { Text("Edit rules") }
            }
            LivingAlbumState.Phase.UNAVAILABLE -> StateText("This rule is unavailable",
                (living.reason ?: "") + ". Photos you added stay in the album.", "atlas-living-unavailable") {
                Button(onClick = onRetry, modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .testTag("atlas-living-retry")) { Text("Retry") }
                OutlinedButton(onClick = onEditRules, modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .testTag("atlas-living-edit-rules-unavailable")) { Text("Edit rules") }
            }
            LivingAlbumState.Phase.FAILED -> StateText("Couldn’t update this album",
                (living.reason ?: "") + ". Showing the last result.", "atlas-living-failed") {
                Button(onClick = onRetry, modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .testTag("atlas-living-retry")) { Text("Retry") }
            }
        }
    }
}

@Composable
private fun StateText(title: String, body: String?, tag: String, actions: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        if (!body.isNullOrBlank()) Text(body, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }
}

/** The count line of a living album page: "Living album · 38 photos" (the added line sits in the rule block). */
fun livingAlbumSubtitle(entry: AlbumEntry): String {
    val living = entry.living ?: return albumCountWords(entry.photoCount, entry.videoCount)
    val parts = mutableListOf("Living album")
    if (living.phase != LivingAlbumState.Phase.UPDATING || entry.shown.isNotEmpty())
        parts.add(albumCountWords(entry.photoCount, entry.videoCount))
    albumNotHereLine(entry.notHere)?.let(parts::add)
    return parts.joinToString(" · ")
}

/** "3 added this week"; null when none or not known, so nothing is invented. */
fun addedThisWeekWords(added: Int?): String? =
    if (added == null || added <= 0) null else NumberFormat.getIntegerInstance().format(added) + " added this week"

/** The Albums card's quiet second line for a living album: "Living", "Living, 3 new". */
fun livingCardWords(living: LivingAlbumState): String {
    val added = living.addedThisWeek
    return if (added != null && added > 0) "Living, ${NumberFormat.getIntegerInstance().format(added)} new" else "Living"
}

fun photosWord(n: Int): String = if (n == 1) "1 photo" else NumberFormat.getIntegerInstance().format(n) + " photos"

/**
 * The real count of photos [rule] matches in [catalogue] (pins and removals
 * aside), worked out off the main thread. Null while counting or while the
 * picked people's photos are still being read.
 */
@Composable
fun rememberLivingRuleCount(
    rule: LivingRule,
    catalogue: List<MediaRecord>?,
    personUris: Map<String, Set<String>>?
): Int? {
    val count by produceState<Int?>(null, rule, catalogue, personUris) {
        value = null
        val records = catalogue ?: return@produceState
        val uris = personUris ?: return@produceState
        if (!rule.hasCondition || rule.personKeys.any { it !in uris }) return@produceState
        val worker = currentCoroutineContext()
        value = withContext(Dispatchers.Default) {
            LivingAlbumEvaluator.evaluate(records, rule, uris, emptyList(), emptyList(),
                checkpoint = { worker.ensureActive() }).matchCount
        }
    }
    return count
}
