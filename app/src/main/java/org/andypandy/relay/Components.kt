package org.andypandy.relay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** A text style from tokens. [lineHeight] null keeps the font's own line height. */
fun style(
    family: FontFamily,
    weight: FontWeight,
    size: TextUnit,
    color: Color,
    lineHeight: TextUnit = TextUnit.Unspecified,
    letterSpacing: TextUnit = TextUnit.Unspecified,
): TextStyle {
    return TextStyle(
        fontFamily = family,
        fontWeight = weight,
        fontSize = size,
        color = color,
        lineHeight = lineHeight,
        letterSpacing = letterSpacing,
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.Both,
        ),
    )
}

/** Draws a 1dp line along the top edge, like the prototype's border-top rows. */
fun Modifier.topLine(color: Color): Modifier = drawBehind {
    val y = 0.5.dp.toPx()
    drawLine(color, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
}

@Composable
fun ScreenHeader(
    title: String,
    right: String? = null,
    rightColor: Color? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val t = LocalRelayTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, style = style(t.display, t.displayWeight, 30.sp, t.fg, 30.sp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (right != null) {
                Text(right, style = style(t.label, t.labelWeight, 13.sp, rightColor ?: t.muted))
            }
            action?.invoke()
        }
    }
}

/** Small `!` beside a saved number that has no country code. */
@Composable
fun WarnMark(color: Color = LocalRelayTheme.current.danger) {
    val t = LocalRelayTheme.current
    Text(
        "!",
        modifier = Modifier.semantics { contentDescription = "No country code" },
        style = style(t.label, FontWeight.Bold, 13.sp, color),
    )
}

/** A yes / no question: [confirm] runs the action, Cancel closes. */
@Composable
fun ConfirmDialog(
    question: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalRelayTheme.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(t.bg, RoundedCornerShape(28.dp))
                .border(1.dp, t.cardBorder, RoundedCornerShape(28.dp))
                .padding(24.dp),
        ) {
            Text(question, style = style(t.display, t.displayWeight, 22.sp, t.fg, 28.sp))
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextAction("Cancel", t.fg, onClick = onDismiss)
                PillButton(confirm, t.danger, t.bg, t.danger, onClick = onConfirm)
            }
        }
    }
}

@Composable
fun SectionLabel(text: String, height: Dp = 32.dp) {
    val t = LocalRelayTheme.current
    Box(
        modifier = Modifier
            .padding(top = 12.dp)
            .height(height),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, style = style(t.label, t.labelWeight, 13.sp, t.muted))
    }
}

/** Round radio-style dot: accent when selected, muted ring when not. */
@Composable
fun RingDot(selected: Boolean, size: Dp) {
    val t = LocalRelayTheme.current
    val ring = if (selected) t.accent else t.muted
    val fill = if (selected) t.accent else Color.Transparent
    Box(
        modifier = Modifier
            .requiredSize(size)
            .border(2.dp, ring, CircleShape)
            .background(fill, CircleShape),
    )
}

@Composable
fun Dot(color: Color, size: Dp) {
    Box(
        modifier = Modifier
            .requiredSize(size)
            .background(color, CircleShape),
    )
}

private val CheckPath = PathParser().parsePathString("M5 12.5l4.5 4.5L19 7.5").toPath()

/** 22dp checkbox from the Rule screen's "Send to" rows. */
@Composable
fun CheckBox(checked: Boolean) {
    val t = LocalRelayTheme.current
    val ring = if (checked) t.fg else t.muted
    val fill = if (checked) t.fg else Color.Transparent
    Box(
        modifier = Modifier
            .requiredSize(22.dp)
            .border(2.dp, ring, RoundedCornerShape(6.dp))
            .background(fill, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .drawBehind {
                        scale(size.width / 24f, pivot = Offset.Zero) {
                            drawPath(
                                CheckPath,
                                color = t.bg,
                                style = Stroke(
                                    width = 3.5f,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                        }
                    },
            )
        }
    }
}

/** Colors for a pill switch, from theme tokens. */
data class SwitchColors(
    val trackOn: Color,
    val trackOff: Color,
    val border: Color,
    val knobOn: Color,
    val knobOff: Color,
)

/**
 * A pill track with a round knob. The track keeps its size whatever the parent offers; the knob
 * is centered by alignment (never a fixed offset) and slides between the ends in 150 ms.
 * [modifier] goes inside the size, so a click area covers the whole track.
 */
@Composable
fun SwitchTrack(
    on: Boolean,
    width: Dp,
    height: Dp,
    knob: Dp,
    colors: SwitchColors,
    modifier: Modifier = Modifier,
) {
    val bias by animateFloatAsState(if (on) 1f else -1f, tween(150), label = "knob")
    val shape = RoundedCornerShape(height / 2)
    Box(
        modifier = Modifier
            .requiredSize(width, height)
            .then(modifier)
            .background(if (on) colors.trackOn else colors.trackOff, shape)
            .border(1.dp, colors.border, shape)
            .padding(horizontal = (height - knob) / 2),
    ) {
        Box(
            modifier = Modifier
                .align(BiasAlignment(bias, 0f))
                .requiredSize(knob)
                .background(if (on) colors.knobOn else colors.knobOff, CircleShape),
        )
    }
}

/** 60x34 switch from "Missed calls too"; [compact] is 48x28 for the Home tiles. */
@Composable
fun SmallSwitch(on: Boolean, compact: Boolean = false) {
    val t = LocalRelayTheme.current
    val colors = SwitchColors(t.swOn, t.swOff, t.swBorder, t.swKnobOn, t.swKnobOff)
    if (compact) {
        SwitchTrack(on, 48.dp, 28.dp, 20.dp, colors)
    } else {
        SwitchTrack(on, 60.dp, 34.dp, 24.dp, colors)
    }
}

/** A small down chevron drawn as a stroke, for buttons that open a list. */
@Composable
fun Chevron(color: Color) {
    Box(
        modifier = Modifier
            .requiredSize(14.dp)
            .drawBehind {
                scale(size.width / 24f, pivot = Offset.Zero) {
                    drawPath(
                        ChevronPath,
                        color = color,
                        style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            },
    )
}

private val ChevronPath = PathParser().parsePathString("M6 9l6 6 6-6").toPath()

/** A list row with a top line, at least 56dp tall, tappable when [onClick] is set. */
@Composable
fun ListRow(
    height: Dp,
    onClick: (() -> Unit)?,
    role: Role? = null,
    content: @Composable () -> Unit,
) {
    val t = LocalRelayTheme.current
    var modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = height)
        .topLine(t.line)
    if (onClick != null) {
        modifier = modifier.clickable(role = role, onClick = onClick)
    }
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        content()
    }
}

/** A row with title, subtitle and a small switch; the whole row toggles. */
@Composable
fun SwitchRow(title: String, subtitle: String, on: Boolean, onClick: () -> Unit) {
    ListRow(60.dp, onClick, Role.Switch) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TwoLines(title, subtitle, Modifier.weight(1f))
            SmallSwitch(on)
        }
    }
}

/** Title and muted subtitle, as used in Rule rows. */
@Composable
fun TwoLines(title: String, subtitle: String, modifier: Modifier = Modifier) {
    val t = LocalRelayTheme.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = style(t.body, FontWeight.Medium, 15.sp, t.fg))
        Text(
            subtitle,
            style = style(t.body, FontWeight.Normal, 13.sp, t.muted),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun PillButton(
    text: String,
    background: Color,
    color: Color,
    border: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val t = LocalRelayTheme.current
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .background(if (enabled) background else t.card, shape)
            .border(1.dp, if (enabled) border else t.cardBorder, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = style(t.body, FontWeight.Medium, 15.sp, if (enabled) color else t.muted))
    }
}

@Composable
fun FieldFrame(error: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val t = LocalRelayTheme.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(t.card, shape)
            .border(1.dp, if (error) t.danger else t.cardBorder, shape)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

@Composable
fun TextAction(text: String, color: Color, enabled: Boolean = true, onClick: () -> Unit) {
    val t = LocalRelayTheme.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        val shown = if (enabled) color else t.muted
        Text(text, style = style(t.body, FontWeight.Medium, 15.sp, shown))
    }
}
