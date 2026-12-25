package nl.atlas.gallery.featurepeopleui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.DateTimeException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.NameFieldFocus
import nl.atlas.gallery.featuredesign.rememberNameFieldText
import nl.atlas.gallery.featurestories.YearsStoryPlanner

/**
 * What is typed in an open [BirthDateSheet]. The person's page holds it, so the sheet and its text
 * stay when the phone turns. In memory only: a birth date never enters saved state.
 */
@Stable
internal class BirthDateDraft(val saved: LocalDate?) {
    var day by mutableStateOf(saved?.dayOfMonth?.toString().orEmpty())
    var month by mutableStateOf(saved?.monthValue?.toString().orEmpty())
    var year by mutableStateOf(saved?.year?.toString().orEmpty())
    /** Save was tapped on something that is not a birth date. */
    var tried by mutableStateOf(false)
    /** Why a real date could not be saved; the sheet covers the app's own message line. */
    var problem by mutableStateOf<String?>(null)
    /** The field the owner is in. */
    var field by mutableIntStateOf(0)

    val typed: LocalDate? get() = birthDateOf(day, month, year)
    /** All three are filled in, so a date that does not exist may be called wrong. */
    val full: Boolean get() = day.isNotEmpty() && month.isNotEmpty() && year.length == 4
}

/** YEARS-1 (#586): the owner types a person's birth date. Atlas never fills one in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BirthDateSheet(name: String, draft: BirthDateDraft, today: LocalDate, onDismiss: () -> Unit,
                            onSave: (LocalDate?) -> Unit) {
    val density = LocalDensity.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 600.dp, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        containerColor = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onSurface) {
        CompositionLocalProvider(LocalDensity provides density) {
            BirthDateSheetContent(name, draft, today, onDismiss, onSave, modifier = Modifier.imePadding())
        }
    }
}

/** The sheet's body without its window. Day, month and year stand in the phone's own order. */
@Composable
internal fun BirthDateSheetContent(name: String, draft: BirthDateDraft, today: LocalDate, onDismiss: () -> Unit,
                                   onSave: (LocalDate?) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val order = remember(context) {
        DateFormat.getDateFormatOrder(context).toList().filter { it in "dMy" }.takeIf { it.size == 3 } ?: "dMy".toList()
    }
    val typed = draft.typed
    val valid = YearsStoryPlanner.validBirthDate(typed, today)
    val wrong = !valid && (draft.tried || draft.full)
    val save = { draft.tried = true; if (valid) onSave(typed) }
    val focuses = remember { List(3) { FocusRequester() } }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        .padding(horizontal = AtlasSpace.Gutter).padding(bottom = 16.dp).testTag("atlas-birth-date")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Birth date", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(AtlasSpace.MinimumTarget)
                .testTag("atlas-birth-date-close")) { Icon(Icons.Filled.Close, "Close") }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            order.forEachIndexed { at, part ->
                val length = if (part == 'y') 4 else 2
                val label = when (part) { 'd' -> "Day"; 'M' -> "Month"; else -> "Year" }
                Column(Modifier.weight(if (part == 'y') 1.35f else 1f)) {
                  // Above the field, not in its frame: "Month" has to fit at 200 % text.
                  Text(label, Modifier.padding(start = 2.dp, bottom = 4.dp).clearAndSetSemantics { }, maxLines = 1,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  // Opens with a saved number selected, so typing replaces it. Drawn so only where you type.
                  val field = rememberNameFieldText(when (part) { 'd' -> draft.day; 'M' -> draft.month; else -> draft.year })
                  OutlinedTextField(
                    value = field.value.let { if (at == draft.field) it else it.copy(selection = TextRange(it.text.length)) },
                    onValueChange = { next -> field.edit(next) { raw ->
                        val digits = raw.filter(Char::isDigit).take(length)
                        when (part) { 'd' -> draft.day = digits; 'M' -> draft.month = digits; else -> draft.year = digits }
                        draft.problem = null
                        if (digits.length == length && at < 2) focuses[at + 1].requestFocus()
                    } },
                    singleLine = true, isError = wrong,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number,
                        imeAction = if (at < 2) ImeAction.Next else ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focuses[at])
                        .onFocusChanged { if (it.isFocused) draft.field = at }
                        .semantics { contentDescription = label }.testTag("atlas-birth-date-" + label.lowercase()))
                }
            }
        }
        Text(draft.problem ?: if (wrong) "Enter a valid date." else if (valid) fullDate(requireNotNull(typed)) else "",
            Modifier.heightIn(min = 30.dp).padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("atlas-birth-date-note"),
            style = MaterialTheme.typography.bodyMedium,
            color = if (wrong || draft.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (draft.saved != null) TextButton(onClick = { onSave(null) }, modifier = Modifier.heightIn(min = 52.dp)
                .testTag("atlas-birth-date-clear")) { Text("Clear") }
            // Always on: tapped too early, it says why nothing was saved.
            Button(onClick = save, shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
                modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("atlas-birth-date-save")) {
                Text("Save", style = MaterialTheme.typography.titleMedium,
                    color = LocalContentColor.current)
            }
        }
    }
    NameFieldFocus(remember { focuses[draft.field] })
}

private fun birthDateOf(day: String, month: String, year: String): LocalDate? =
    if (year.length != 4) null else try {
        LocalDate.of(year.toInt(), month.toIntOrNull() ?: return null, day.toIntOrNull() ?: return null)
    } catch (e: DateTimeException) { null }

private fun fullDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Locale.getDefault()))
