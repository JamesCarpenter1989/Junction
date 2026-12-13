package com.james.junction

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Rounded pill button. Filled = accent background. */
@Composable
fun Pill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 44.dp,
) {
    val accent = currentAccent
    val bg = when {
        filled -> accent.color
        selected -> J.text
        else -> Color.Transparent
    }
    val fg = when {
        filled -> accent.onColor
        selected -> Color.Black
        !enabled -> J.muted.copy(alpha = 0.5f)
        else -> J.text
    }
    Box(
        modifier
            .height(height)
            .defaultMinSize(minWidth = 44.dp)
            .clip(RoundedCornerShape(height / 2))
            .background(bg)
            .then(if (!filled && !selected) Modifier.border(1.dp, J.line, RoundedCornerShape(height / 2)) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = Type.button.copy(color = fg), maxLines = 1)
    }
}

/** Small option chip, accent-filled when selected. */
@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val accent = currentAccent
    Box(
        Modifier
            .height(38.dp)
            .defaultMinSize(minWidth = 48.dp)
            .clip(RoundedCornerShape(19.dp))
            .background(if (selected) accent.color else Color.Black)
            .border(1.dp, if (selected) accent.color else J.line, RoundedCornerShape(19.dp))
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = Type.button.copy(fontSize = Type.small.fontSize, color = if (selected) accent.onColor else J.text))
    }
}

/** On/off switch in the Junction style. */
@Composable
fun Toggle(on: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val accent = currentAccent
    Box(
        Modifier
            .size(width = 56.dp, height = 32.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (on) accent.color else J.line)
            .clickable(role = Role.Switch) { onChange(!on) }
            .semantics { contentDescription = label }
            .padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(J.text))
    }
}

/** A rounded tile with a title, a subtitle and a control on the right. */
@Composable
fun Tile(title: String, subtitle: String?, modifier: Modifier = Modifier, control: @Composable () -> Unit) {
    Row(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(J.card)
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Type.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = Type.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        control()
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(text.uppercase(), style = Type.small.copy(letterSpacing = Type.small.fontSize * 0.15f), modifier = Modifier.padding(bottom = 4.dp, top = 4.dp))
}

/** Accent swatches; tapping one recolours the whole app. */
@Composable
fun AccentPicker() {
    val current = currentAccent
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Accents.forEach { a ->
            val selected = a.name == current.name
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(a.color)
                        .border(if (selected) 3.dp else 0.dp, if (selected) J.text else Color.Transparent, CircleShape)
                        .clickable(role = Role.RadioButton) { Prefs.accent = a.name }
                        .semantics { contentDescription = "${a.name} accent" }
                )
                Text(a.name, style = Type.small.copy(color = if (selected) J.text else J.muted))
            }
        }
    }
}

@Composable
fun OpacitySlider(value: Float, onChange: (Float) -> Unit) {
    val accent = currentAccent
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = 0.2f..1f,
        modifier = Modifier.width(200.dp),
        colors = SliderDefaults.colors(thumbColor = J.text, activeTrackColor = accent.color, inactiveTrackColor = J.line)
    )
}

@Composable
fun Gap(h: Dp) = Spacer(Modifier.height(h))

@Composable
fun FullWidth(content: @Composable () -> Unit) = Box(Modifier.fillMaxWidth()) { content() }
