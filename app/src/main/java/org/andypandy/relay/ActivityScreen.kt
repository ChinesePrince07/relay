package org.andypandy.relay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US)

fun hhmm(ms: Long): String = TIME.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

fun oneLine(text: String): String = text.replace(Regex("""\s+"""), " ").trim()

private fun dayLabel(ms: Long, today: LocalDate): String {
    val day = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    return when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> DAY.format(day)
    }
}

@Composable
fun ActivityScreen(
    log: List<LogEntry>,
    now: Long,
    busy: Set<Long>,
    filter: LogFilter,
    onFilter: (LogFilter) -> Unit,
    onRetry: (Long) -> Unit,
    onClear: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val failedCount = log.count { isFailed(it, now, busy) }
    var confirm by remember { mutableStateOf(false) }
    ScreenHeader("Activity", "$failedCount failed") {
        if (log.isNotEmpty()) {
            TextAction("Clear", t.fg) { confirm = true }
        }
    }
    if (confirm) {
        val done = {
            onClear()
            confirm = false
        }
        ConfirmDialog("Delete all activity?", "Delete", done) { confirm = false }
    }

    Row(
        modifier = Modifier.padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Chip("All", filter == LogFilter.ALL) { onFilter(LogFilter.ALL) }
        Chip("Sent", filter == LogFilter.SENT) { onFilter(LogFilter.SENT) }
        Chip("Failed", filter == LogFilter.FAILED) { onFilter(LogFilter.FAILED) }
    }
    Text(
        "One dot per destination. Red means it failed.",
        modifier = Modifier.padding(top = 8.dp),
        style = style(t.body, FontWeight.Normal, 13.sp, t.muted, 20.sp),
    )

    val rows = filterLog(log, filter, now, busy)
    if (rows.isEmpty()) {
        val empty = when (filter) {
            LogFilter.ALL -> "No texts yet."
            LogFilter.SENT -> "Nothing sent yet."
            LogFilter.FAILED -> "Nothing failed."
        }
        Text(
            empty,
            modifier = Modifier.padding(top = 40.dp),
            style = style(t.display, t.displayWeight, 36.sp, t.fg, 40.sp),
        )
        return
    }
    val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
    val groups = rows.groupBy { dayLabel(it.time, today) }
    for ((label, entries) in groups) {
        SectionLabel(label, 28.dp)
        Column {
            for (entry in entries) {
                ActivityRow(entry, now, busy) { onRetry(entry.id) }
            }
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val t = LocalRelayTheme.current
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics { this.selected = selected }
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(44.dp)
                .background(if (selected) t.fg else Color.Transparent, shape)
                .border(1.dp, if (selected) t.fg else t.chipBorder, shape)
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            val color = if (selected) t.bg else t.fg
            Text(text, style = style(t.body, FontWeight.Medium, 14.sp, color))
        }
    }
}

@Composable
private fun ActivityRow(entry: LogEntry, now: Long, busy: Set<Long>, onRetry: () -> Unit) {
    val t = LocalRelayTheme.current
    val emailBusy = entry.id in busy
    val deliveries = entry.deliveries.sortedBy { it.line }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .topLine(t.line)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (delivery in deliveries) {
                val status = effectiveStatus(delivery, now, emailBusy)
                val color = when (status) {
                    Status.SENT -> t.fg
                    Status.FAILED -> t.failDot
                    Status.SENDING -> t.muted
                }
                val label = deliveryLabel(delivery, status)
                Box(Modifier.semantics { contentDescription = label }) {
                    Dot(color, 8.dp)
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                entry.sender,
                style = style(t.body, FontWeight.Medium, 15.sp, t.fg),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Activity shows the whole text; Home's Latest rows stay one line.
            Text(
                entry.body,
                style = style(t.body, FontWeight.Normal, 13.sp, t.muted, 18.sp),
            )
            ReasonLine(entry, now, emailBusy)
        }
        if (retryTargets(entry, now, busy).isNotEmpty()) {
            RetryButton(onRetry)
        } else {
            Text(hhmm(entry.time), style = style(t.label, FontWeight.Normal, 12.sp, t.muted))
        }
    }
}

@Composable
private fun RetryButton(onClick: () -> Unit) {
    val t = LocalRelayTheme.current
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(44.dp)
                .border(1.dp, t.danger, shape)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("Retry", style = style(t.body, FontWeight.Medium, 13.sp, t.danger))
        }
    }
}

/** Spoken label for one dot, e.g. `Mum sent` or `a@b.com failed: Login rejected`. */
fun deliveryLabel(delivery: Delivery, status: Status): String {
    val name = deliveryName(delivery)
    val state = status.name.lowercase()
    if (status == Status.FAILED && delivery.error.isNotEmpty()) {
        return "$name $state: ${delivery.error}"
    }
    return "$name $state"
}

/** Under the body: why it failed (danger color), else the entry's note (muted). */
@Composable
fun ReasonLine(entry: LogEntry, now: Long, emailBusy: Boolean) {
    val t = LocalRelayTheme.current
    val failure = failureText(entry, now, emailBusy)
    val text = failure ?: entry.note.ifEmpty { return }
    Text(
        text,
        style = style(t.body, FontWeight.Normal, 13.sp, if (failure != null) t.danger else t.muted),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}
