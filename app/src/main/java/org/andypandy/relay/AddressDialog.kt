package org.andypandy.relay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * One email address: the field with its check, Remove, Save and a test email to this address
 * only. [current] is null for a new address. With [relay] the address is fixed: it only shows.
 */
@Composable
fun AddressDialog(
    current: Recipient?,
    others: List<Recipient>,
    relay: Boolean,
    canTest: Boolean,
    onSave: (String) -> Unit,
    onRemove: () -> Unit,
    onTest: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val saved = current?.address.orEmpty()
    var text by remember { mutableStateOf(saved) }
    var tested by remember { mutableStateOf(false) }
    val valid = isEmailAddress(text)
    val duplicate = isDuplicateAddress(others, text, null)
    val error = when {
        duplicate -> ALREADY_LISTED
        text.isNotBlank() && !valid -> ADDRESS_HINT
        else -> null
    }
    val unchanged = text.trim() == saved
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(t.bg, RoundedCornerShape(28.dp))
                .border(1.dp, t.cardBorder, RoundedCornerShape(28.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (current == null) "Add email" else "Email",
                style = style(t.display, t.displayWeight, 24.sp, t.fg),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (relay) {
                Note(saved, t.fg, 15.sp)
                Note(RELAY_ONE_ADDRESS, t.muted)
            } else {
                Field("Address", text, "name@example.com", KeyboardType.Email, error != null) {
                    text = it
                }
            }
            if (error != null) {
                Note(error, t.danger)
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (current != null && !relay) {
                    TextAction("Remove", t.danger, onClick = onRemove)
                }
                Spacer(Modifier.weight(1f))
                TextAction(if (relay) "Close" else "Cancel", t.fg, onClick = onDismiss)
                if (!relay) {
                    val ok = valid && !duplicate
                    PillButton("Save", t.accent, t.onAccent, t.accent, enabled = ok) {
                        if (ok) {
                            onSave(text.trim())
                        }
                    }
                }
            }
            if (current != null) {
                val label = if (tested) "Test email queued" else "Send a test email"
                val enabled = canTest && unchanged && !tested
                TextAction(label, t.fg, enabled = enabled) {
                    tested = true
                    onTest()
                }
            }
        }
    }
}
