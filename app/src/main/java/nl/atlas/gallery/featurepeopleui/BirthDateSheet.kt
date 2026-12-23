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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import nl.atlas.gallery.featurestories.YearsStoryPlanner

/** YEARS-1 (#586): the owner types a person's birth date. Atlas never fills one in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BirthDateSheet(name: String, saved: LocalDate?, today: LocalDate, onDismiss: () -> Unit,
                            onSave: (LocalDate?) -> Unit) {
    val density = LocalDensity.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 600.dp, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        containerColor = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onSurface) {
        CompositionLocalProvider(LocalDensity provides density) {
            BirthDateSheetContent(name, saved, today, onDismiss, onSave, focus = true,
                modifier = Modifier.imePadding())
        }
    }
}

/** The sheet's body without its window. Day, month and year stand in the phone's own order. */
@Composable
internal fun BirthDateSheetContent(name: String, saved: LocalDate?, today: LocalDate, onDismiss: () -> Unit,
                                   onSave: (LocalDate?) -> Unit, focus: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val order = remember(context) {
        DateFormat.getDateFormatOrder(context).toList().filter { it in "dMy" }.takeIf { it.size == 3 } ?: "dMy".toList()
    }
    var day by rememberSaveable { mutableStateOf(saved?.dayOfMonth?.toString().orEmpty()) }
    var month by rememberSaveable { mutableStateOf(saved?.monthValue?.toString().orEmpty()) }
    var year by rememberSaveable { mutableStateOf(saved?.year?.toString().orEmpty()) }
    var tried by rememberSaveable { mutableStateOf(false) }
    val typed = birthDateOf(day, month, year)
    val valid = YearsStoryPlanner.validBirthDate(typed, today)
    val full = day.isNotEmpty() && month.isNotEmpty() && year.length == 4
    val wrong = !valid && (tried || full)
    val save = { tried = true; if (valid) onSave(typed) }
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
                  OutlinedTextField(
                    value = when (part) { 'd' -> day; 'M' -> month; else -> year },
                    onValueChange = { raw ->
                        val digits = raw.filter(Char::isDigit).take(length)
                        when (part) { 'd' -> day = digits; 'M' -> month = digits; else -> year = digits }
                        if (digits.length == length && at < 2) focuses[at + 1].requestFocus()
                    },
                    singleLine = true, isError = wrong,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number,
                        imeAction = if (at < 2) ImeAction.Next else ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focuses[at])
                        .semantics { contentDescription = label }.testTag("atlas-birth-date-" + label.lowercase()))
                }
            }
        }
        Text(if (wrong) "Enter a valid date." else if (valid) fullDate(requireNotNull(typed)) else "",
            Modifier.heightIn(min = 30.dp).padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("atlas-birth-date-note"),
            style = MaterialTheme.typography.bodyMedium,
            color = if (wrong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (saved != null) TextButton(onClick = { onSave(null) }, modifier = Modifier.heightIn(min = 52.dp)
                .testTag("atlas-birth-date-clear")) { Text("Clear") }
            Button(onClick = save, enabled = typed != null, shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
                modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("atlas-birth-date-save")) {
                Text("Save", style = MaterialTheme.typography.titleMedium,
                    color = LocalContentColor.current)
            }
        }
    }
    if (focus) NameFieldFocus(focuses[0])
}

private fun birthDateOf(day: String, month: String, year: String): LocalDate? =
    if (year.length != 4) null else try {
        LocalDate.of(year.toInt(), month.toIntOrNull() ?: return null, day.toIntOrNull() ?: return null)
    } catch (e: DateTimeException) { null }

private fun fullDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Locale.getDefault()))
