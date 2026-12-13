package org.andypandy.relay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val DISCLOSURE = listOf(
    "Relay reads the texts that arrive on this phone.",
    "It sends them only to the phone numbers and the email address you choose.",
    "With Use another email, each text passes through Relay's server to be emailed. " +
        "It is not stored.",
)

/** The prominent disclosure, shown once before anything else and before any permission. */
@Composable
fun ConsentScreen(onPrivacy: () -> Unit, onAgree: () -> Unit, onDecline: () -> Unit) {
    val t = LocalRelayTheme.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(t.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            "Relay forwards your texts",
            style = style(t.display, t.displayWeight, 28.sp, t.fg, 34.sp),
        )
        for (line in DISCLOSURE) {
            Text(line, style = style(t.body, FontWeight.Normal, 16.sp, t.fg, 23.sp))
        }
        TextAction("Privacy policy", t.accent, onClick = onPrivacy)
        Spacer(Modifier.heightIn(min = 16.dp))
        val wide = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
        PillButton("Agree and continue", t.accent, t.onAccent, t.accent, wide, onClick = onAgree)
        TextAction("Not now", t.fg, onClick = onDecline)
    }
}
