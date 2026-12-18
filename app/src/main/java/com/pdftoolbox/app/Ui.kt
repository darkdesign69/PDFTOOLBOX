package com.pdftoolbox.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException

private val DarkColors = darkColorScheme(
    primary = Color(0xFF37D6B5), onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF16463D), onPrimaryContainer = Color(0xFFBFF5E8),
    secondaryContainer = Color(0xFF23384A), onSecondaryContainer = Color(0xFFD5E6F5),
    background = Color(0xFF0E1620), onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF16212C), onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF1E2C3A), onSurfaceVariant = Color(0xFFA7B5C2),
    outline = Color(0xFF3A4A5A), error = Color(0xFFFF8A80),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF00796B), onPrimary = Color.White,
    primaryContainer = Color(0xFFB9EFE4), onPrimaryContainer = Color(0xFF00201A),
    secondaryContainer = Color(0xFFDCE8F2), onSecondaryContainer = Color(0xFF0E1D2A),
    background = Color(0xFFF3F6F9), onBackground = Color(0xFF111A22),
    surface = Color.White, onSurface = Color(0xFF111A22),
    surfaceVariant = Color(0xFFE6EDF3), onSurfaceVariant = Color(0xFF4A5966),
    outline = Color(0xFFB8C4CF), error = Color(0xFFB3261E),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = when (Prefs.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
}

fun friendly(e: Throwable): String = when (e) {
    is InvalidPasswordException -> "This PDF is password protected and the password is missing or wrong."
    is OutOfMemoryError -> "Not enough memory for this file. Try a smaller file or fewer pages."
    else -> e.message ?: e.javaClass.simpleName
}

@Composable
fun IconTile(tool: Tool, size: Int = 44) {
    val tint = tool.cat.tint
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
    ) { Icon(tool.icon, contentDescription = null, tint = tint, modifier = Modifier.size((size * 0.55f).dp)) }
}

@Composable
fun ToolCard(tool: Tool, withDesc: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
    ) {
        Column(Modifier.padding(14.dp).heightIn(min = if (withDesc) 150.dp else 104.dp)) {
            Box(Modifier.fillMaxWidth()) { IconTile(tool) }
            Spacer(Modifier.height(10.dp))
            Text(tool.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (withDesc) {
                Spacer(Modifier.height(4.dp))
                Text(tool.desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Dim overlay with a spinner and the live status line, shown while a tool runs. */
@Composable
fun BusyDialog(title: String) {
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(24.dp).widthIn(min = 220.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text(title, fontWeight = FontWeight.SemiBold)
                if (Notice.progress.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(Notice.progress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun Chips(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, label -> FilterChip(selected = selected == i, onClick = { onSelect(i) }, label = { Text(label) }) }
    }
}

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, valueText: String, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
fun SwitchRow(label: String, help: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            if (help != null) Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, help: String? = null, number: Boolean = false, singleLine: Boolean = true, minLines: Int = 1) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = singleLine, minLines = minLines,
        modifier = Modifier.fillMaxWidth(),
        supportingText = help?.let { { Text(it) } },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = if (number) androidx.compose.ui.text.input.KeyboardType.Number else androidx.compose.ui.text.input.KeyboardType.Text,
        ),
    )
}

val PALETTE = listOf(0x000000, 0x555555, 0xD32F2F, 0x1976D2, 0x2E7D32, 0xF57C00, 0x7B1FA2, 0xFFEB3B)

@Composable
fun ColorRow(selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PALETTE.forEach { c ->
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(Color(0xFF000000 or c.toLong()))
                    .border(2.dp, if (selected == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                    .clickable { onSelect(c) },
                contentAlignment = Alignment.Center,
            ) { if (selected == c) Icon(Icons.Filled.Check, null, tint = if (c == 0xFFEB3B) Color.Black else Color.White, modifier = Modifier.size(18.dp)) }
        }
    }
}

/** 3x3 chooser for where a stamp goes. x: 0 left..2 right, y: 0 top..2 bottom */
@Composable
fun PositionGrid(x: Int, y: Int, onPick: (Int, Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in 0..2) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (col in 0..2) {
                val on = x == col && y == row
                Box(
                    Modifier.size(width = 56.dp, height = 36.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { onPick(col, row) },
                )
            }
        }
    }
}
