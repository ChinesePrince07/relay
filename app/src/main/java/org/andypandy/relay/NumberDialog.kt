package org.andypandy.relay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale

/**
 * The phone-number dialog: a country button and the national number, one live line with the
 * number as it will be saved (or why it is not valid), an optional name, Save, Remove, Cancel
 * and a test text. [current] is empty for a new number; [others] are the rest of the list.
 */
@Composable
fun NumberDialog(
    title: String,
    current: String,
    currentName: String,
    others: List<Phone>,
    hints: CountryHints,
    canSend: Boolean,
    onSave: (number: String, name: String) -> Unit,
    onRemove: () -> Unit,
    onTest: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val locale = LocalConfiguration.current.locales[0]
    val start = remember { prefill(current, defaultCountry(hints)) }
    var iso by remember { mutableStateOf(start.iso) }
    var text by remember { mutableStateOf(start.national) }
    var name by remember { mutableStateOf(currentName) }
    var picking by remember { mutableStateOf(false) }
    var tested by remember { mutableStateOf(false) }
    val check = checkNumber(text, iso, locale)
    val e164 = check.e164
    val duplicate = e164 != null && isDuplicateNumber(others, e164, null)
    val country = countryOf(iso, locale)
    val unchanged = text == start.national && iso == start.iso
    val canTest = canSend && current.isNotEmpty() && unchanged && e164 != null && !tested
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(t.bg, RoundedCornerShape(28.dp))
                .border(1.dp, t.cardBorder, RoundedCornerShape(28.dp))
                .padding(24.dp),
        ) {
            Text(
                title,
                style = style(t.display, t.displayWeight, 24.sp, t.fg),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CountryButton(country) { picking = true }
                BasicTextField(
                    value = text,
                    onValueChange = {
                        val split = splitInternational(it)
                        if (split != null) {
                            iso = split.iso
                            text = split.national
                        } else {
                            text = it
                        }
                    },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    textStyle = style(t.body, FontWeight.Normal, 17.sp, t.fg),
                    cursorBrush = SolidColor(t.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    decorationBox = { inner ->
                        FieldFrame(check.error != null) {
                            if (text.isEmpty()) {
                                val hint = style(t.body, FontWeight.Normal, 17.sp, t.muted)
                                Text("Number", style = hint)
                            }
                            inner()
                        }
                    },
                )
            }
            val error = if (duplicate) ALREADY_LISTED else check.error
            val live = error ?: check.display
            if (live.isNotEmpty()) {
                val color = if (error != null) t.danger else t.fg
                Text(
                    live,
                    modifier = Modifier.padding(top = 8.dp),
                    style = style(t.body, FontWeight.Normal, 13.sp, color, 18.sp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Field("Name", name, "Optional", KeyboardType.Text) { name = it.take(NAME_MAX) }
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (current.isNotEmpty()) {
                    TextAction("Remove", t.danger, onClick = onRemove)
                }
                Spacer(Modifier.weight(1f))
                TextAction("Cancel", t.fg, onClick = onDismiss)
                val valid = e164 != null && !duplicate
                val save = { if (e164 != null && valid) onSave(e164, name.trim()) }
                PillButton("Save", t.accent, t.onAccent, t.accent, enabled = valid, onClick = save)
            }
            val testLabel = if (tested) "Test text sent" else "Send a test text"
            TextAction(testLabel, t.fg, enabled = canTest) {
                tested = true
                onTest()
            }
        }
    }
    if (picking) {
        val pick = { picked: String ->
            iso = picked
            picking = false
        }
        CountryPicker(hints, locale, pick) { picking = false }
    }
}

@Composable
private fun CountryButton(country: Country, onClick: () -> Unit) {
    val t = LocalRelayTheme.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .heightIn(min = 56.dp)
            .background(t.card, shape)
            .border(1.dp, t.cardBorder, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Country: ${country.name}, ${country.plusCode}" }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(country.plusCode, style = style(t.body, FontWeight.Medium, 17.sp, t.fg))
        Chevron(t.muted)
    }
}

/** Full-height country list: search on top, up to three suggestions, then every country. */
@Composable
private fun CountryPicker(
    hints: CountryHints,
    locale: Locale,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val all = remember(locale) { allCountries(locale) }
    val suggested = remember(locale) { suggestedCountries(hints).map { countryOf(it, locale) } }
    var query by remember { mutableStateOf("") }
    val hits = searchCountries(all, query)
    val properties = DialogProperties(
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
    )
    Dialog(onDismissRequest = onDismiss, properties = properties) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(t.bg)
                .systemBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Country",
                    modifier = Modifier.weight(1f),
                    style = style(t.display, t.displayWeight, 24.sp, t.fg),
                )
                TextAction("Close", t.fg, onClick = onDismiss)
            }
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = style(t.body, FontWeight.Normal, 17.sp, t.fg),
                cursorBrush = SolidColor(t.accent),
                decorationBox = { inner ->
                    FieldFrame(false) {
                        if (query.isEmpty()) {
                            val hint = style(t.body, FontWeight.Normal, 17.sp, t.muted)
                            Text("Search country or code", style = hint)
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.height(8.dp))
            LazyColumn(modifier = Modifier.weight(1f)) {
                if (query.isBlank() && suggested.isNotEmpty()) {
                    item { SectionLabel("Suggested") }
                    items(suggested) { CountryRow(it, onPick) }
                    item { SectionLabel("All countries") }
                }
                items(hits) { CountryRow(it, onPick) }
                if (hits.isEmpty()) {
                    item {
                        val empty = style(t.body, FontWeight.Normal, 14.sp, t.muted)
                        Text("No country matches.", Modifier.padding(top = 16.dp), style = empty)
                    }
                }
            }
        }
    }
}

@Composable
private fun CountryRow(country: Country, onPick: (String) -> Unit) {
    val t = LocalRelayTheme.current
    ListRow(56.dp, { onPick(country.iso) }, Role.Button) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                country.name,
                modifier = Modifier.weight(1f),
                style = style(t.body, FontWeight.Medium, 15.sp, t.fg),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(country.plusCode, style = style(t.label, FontWeight.Normal, 13.sp, t.muted))
        }
    }
}
