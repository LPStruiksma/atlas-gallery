package nl.atlas.gallery.featurepeopleui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.NameFieldFocus
import nl.atlas.gallery.featuredesign.rememberNameFieldText
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepeople.groups.PersonRoleWords
import nl.atlas.gallery.featurepeople.groups.associationsOffered
import nl.atlas.gallery.featurepeople.groups.groupLabelKey
import nl.atlas.gallery.featurepeople.groups.rolesOffered
import nl.atlas.gallery.featurepeople.groups.unionLabels

/** PEOPLE-GROUPS-2 (#2548): an association that may fit, and what makes Atlas think so. */
internal data class SuggestedAssociation(val label: String, val why: String)

/** "With Ann, Bo and 2 others on 14 of 17 days"; [names] are those who have it, the most seen first. */
internal fun suggestionReason(names: List<String>, days: Int, ofDays: Int): String {
    val who = if (names.size <= 3) names.dropLast(1).joinToString() + " and " + names.last()
        else names.take(2).joinToString() + " and ${names.size - 2} others"
    return "With $who on " + if (days == ofDays) "all $days days" else "$days of $ofDays days"
}

/**
 * What is chosen and typed in an open [PersonGroupsSheet]: one role and any number of associations.
 * The person's page holds it, so it stays when the phone turns; it never enters saved state.
 */
@Stable
internal class PersonGroupsDraft(val opened: PersonGroups, known: PersonGroupState) {
    var roles by mutableStateOf(unionLabels(listOfNotNull(opened.relationship)
        .filter { own -> PersonRoleWords.ROLES.none { groupLabelKey(it) == groupLabelKey(own) } }, known.rolesOffered()).toList())
        private set
    var associations by mutableStateOf(unionLabels(opened.groups, known.associationsOffered()).toList())
        private set
    var role by mutableStateOf(opened.relationship)
        private set
    var chosen by mutableStateOf(opened.groups)
        private set
    /** The words being typed, or null while that field is closed. One of the two is open at a time. */
    var ownRole by mutableStateOf<String?>(null)
        private set
    var ownAssociation by mutableStateOf<String?>(null)
        private set
    /** What Atlas offers, which may arrive after the sheet opened. A chosen one is a choice like the others. */
    var suggested by mutableStateOf<List<SuggestedAssociation>>(emptyList())
    val offered: List<SuggestedAssociation> get() = suggested.filter { !isChosen(it.label) }
    /** Why it could not be saved; the sheet covers the app's own message line. */
    var problem by mutableStateOf<String?>(null)
    /** "Family" was filled in because of the role, not by a tap. */
    private var familyFromRole = false

    fun isRole(label: String) = role?.let(::groupLabelKey) == groupLabelKey(label)
    fun isChosen(label: String) = chosen.any { groupLabelKey(it) == groupLabelKey(label) }

    /** A second tap takes the role away again. A word still being typed is offered too, but the tap decides. */
    fun tapRole(label: String) {
        problem = null
        ownRole?.let { typed ->
            ownRole = null
            tidy(typed)?.let { roles = unionLabels(roles, listOf(it)).toList() }
        }
        role = if (isRole(label)) null else label
        // A mother is family: filled in where everybody sees it, and one tap takes it out again.
        if (PersonRoleWords.isFamily(role)) {
            if (chosen.isEmpty()) { chosen = setOf(associations.first { groupLabelKey(it) == FAMILY_KEY }); familyFromRole = true }
        } else if (familyFromRole) {
            chosen = chosen.filterTo(LinkedHashSet()) { groupLabelKey(it) != FAMILY_KEY }
            familyFromRole = false
        }
    }

    fun tapAssociation(label: String) {
        problem = null
        familyFromRole = false
        chosen = if (isChosen(label)) chosen.filterTo(LinkedHashSet()) { groupLabelKey(it) != groupLabelKey(label) }
            else chosen + label
    }

    fun typeRole(words: String?) { finishTyping(role = false); ownRole = words?.let(::typable); problem = null }
    fun typeAssociation(words: String?) { finishTyping(association = false); ownAssociation = words?.let(::typable); problem = null }

    /** Typed words become a choice like the others; a word that is there already is chosen, not repeated. */
    fun finishTyping(role: Boolean = true, association: Boolean = true) {
        if (role) ownRole?.let { typed ->
            ownRole = null
            tidy(typed)?.let { words ->
                roles = unionLabels(roles.filter { groupLabelKey(it) == groupLabelKey(words) }, listOf(words), roles).toList()
                if (!isRole(words)) tapRole(roles.first())
            }
        }
        if (association) ownAssociation?.let { typed ->
            ownAssociation = null
            tidy(typed)?.let { words ->
                associations = unionLabels(associations, listOf(words)).toList()
                if (!isChosen(words)) tapAssociation(associations.first { groupLabelKey(it) == groupLabelKey(words) })
            }
        }
    }

    /** What Save writes: what is still in an open field counts too. */
    fun result(): PersonGroups {
        finishTyping()
        return PersonGroups(role, chosen)
    }

    private fun typable(words: String) = words.filterNot(Character::isISOControl).take(MAX_WORDS)
    /** Only words with a letter or a digit can be found again. */
    private fun tidy(words: String): String? =
        words.trim().replace(Regex("\\s+"), " ").takeIf { it.any(Char::isLetterOrDigit) && groupLabelKey(it).isNotBlank() }

    companion object {
        const val MAX_WORDS = 60
        private val FAMILY_KEY = groupLabelKey(PersonRoleWords.FAMILY)
    }
}

/** What stands under a person's name: the role first, then what they belong to. */
internal fun personGroupsLine(groups: PersonGroups): String =
    unionLabels(listOfNotNull(groups.relationship), groups.groups).joinToString(", ")

/** PEOPLE-GROUPS (#1756): who somebody is to the owner. Atlas only offers words; the owner chooses. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonGroupsSheet(name: String, draft: PersonGroupsDraft, onDismiss: () -> Unit, onSave: (PersonGroups) -> Unit,
                               onDecline: (String) -> Unit = {}) {
    val density = LocalDensity.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 600.dp, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        containerColor = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onSurface) {
        CompositionLocalProvider(LocalDensity provides density) {
            PersonGroupsSheetContent(name, draft, onDismiss, onSave, Modifier.imePadding(), onDecline)
        }
    }
}

/** The sheet's body without its window. Save stays in view; the choices above it scroll. */
@Composable
internal fun PersonGroupsSheetContent(name: String, draft: PersonGroupsDraft, onDismiss: () -> Unit,
                                      onSave: (PersonGroups) -> Unit, modifier: Modifier = Modifier,
                                      onDecline: (String) -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter).padding(bottom = 16.dp).testTag("atlas-person-groups-sheet")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = onDismiss, modifier = Modifier.size(AtlasSpace.MinimumTarget)
                .testTag("atlas-person-groups-close")) { Icon(Icons.Filled.Close, "Close") }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Choices("Role", "Your own word", "role", draft.roles, draft::isRole, draft::tapRole,
                draft.ownRole, draft::typeRole, { draft.finishTyping() })
            Choices("Association", "New association", "association", draft.associations, draft::isChosen, draft::tapAssociation,
                draft.ownAssociation, draft::typeAssociation, { draft.finishTyping() }) {
                for (offer in draft.offered) Suggestion(offer, { draft.tapAssociation(offer.label) }) {
                    draft.suggested -= offer
                    onDecline(offer.label)
                }
            }
        }
        draft.problem?.let {
            Text(it, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("atlas-person-groups-note"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Button(onClick = { onSave(draft.result()) }, shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp).testTag("atlas-person-groups-save")) {
            Text("Save", style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** An offer with its reason: a tap on the word takes it, the cross says no for good. */
@Composable
private fun Suggestion(offer: SuggestedAssociation, onAdd: () -> Unit, onDecline: () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag("atlas-person-suggestion"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text("Perhaps ${offer.label}?", style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(offer.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onAdd, modifier = Modifier.semantics { contentDescription = "Add ${offer.label}" }
            .testTag("atlas-person-suggestion-add")) { Text("Add") }
        IconButton(onClick = onDecline, modifier = Modifier.size(AtlasSpace.MinimumTarget).testTag("atlas-person-suggestion-no")) {
            Icon(Icons.Filled.Close, "Not ${offer.label}", Modifier.size(18.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(title: String, ownWord: String, tag: String, labels: List<String>, selected: (String) -> Boolean,
                    onTap: (String) -> Unit, typed: String?, onTyped: (String?) -> Unit, onDone: () -> Unit,
                    offers: @Composable () -> Unit = {}) {
    Text(title, Modifier.padding(top = 14.dp, bottom = 2.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    offers()
    // What is chosen has to stand out among twenty words: ink on paper, as in the Editorial frame of groups.
    val colours = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.onBackground,
        selectedLabelColor = MaterialTheme.colorScheme.background)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (label in labels) FilterChip(selected = selected(label), onClick = { onTap(label) },
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, shape = RoundedCornerShape(50),
            colors = colours, modifier = Modifier.testTag("atlas-person-$tag-" + groupLabelKey(label)))
        if (typed == null) FilterChip(selected = false, onClick = { onTyped("") }, label = { Text(ownWord, maxLines = 1) },
            leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)) }, shape = RoundedCornerShape(50),
            modifier = Modifier.testTag("atlas-person-$tag-own"))
    }
    if (typed != null) {
        val field = rememberNameFieldText(typed, selected = false)
        val focus = remember { FocusRequester() }
        OutlinedTextField(value = field.value, onValueChange = { next -> field.edit(next) { onTyped(it) } },
            singleLine = true, shape = RoundedCornerShape(14.dp),
            placeholder = { Text(ownWord) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).focusRequester(focus)
                .semantics { contentDescription = ownWord }.testTag("atlas-person-$tag-field"))
        NameFieldFocus(focus)
    }
}
