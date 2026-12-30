// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.SharedPreferences
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlin.math.roundToInt

@Composable
internal fun Segment(items: List<String>, selected: Int, onChange: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(colors.onSurface.copy(alpha = .07f), CircleShape).padding(4.dp)) {
        items.forEachIndexed { i, name ->
            val on = selected == i
            Box(Modifier.weight(1f).background(if (on) colors.surface else Color.Transparent, CircleShape)
                .selectable(on, role = Role.Tab) { if (!on) onChange(i) }
                .heightIn(min = 44.dp).padding(horizontal = 2.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center) {
                Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) colors.onSurface else colors.onSurfaceVariant)
            }
        }
    }
}

private val palette = linkedMapOf("Black" to 0x000000, "White" to 0xFFFFFF, "Moss" to 0x23664D,
    "Ocean" to 0x2353AC, "Iris" to 0x7349BA, "Rose" to 0xAE355D)

@Composable
internal fun Appearance(prefs: SharedPreferences, tick: () -> Unit, feedback: @Composable () -> Unit) {
    var controls by rememberSaveable { mutableStateOf(false) }
    var size by remember { mutableIntStateOf(prefs.getInt(FloatingBubble.SIZE, 52)) }
    var sideGap by remember { mutableIntStateOf(prefs.getInt(FloatingBubble.SIDE_GAP, FloatingBubble.DEFAULT_GAP)) }
    val right = prefs.getFloat("screenX", if (prefs.getBoolean("right", true)) .97f else .03f) >= .5f
    var idle by remember { mutableIntStateOf(prefs.getInt(BubbleStyle.BUBBLE, android.graphics.Color.BLACK)) }
    var live by remember { mutableIntStateOf(prefs.getInt(BubbleStyle.CONTROLS, android.graphics.Color.BLACK)) }
    var opacity by remember { mutableIntStateOf(BubbleStyle.opacity(prefs, false)) }
    var recordingOpacity by remember { mutableIntStateOf(BubbleStyle.opacity(prefs, true)) }
    var custom by remember { mutableStateOf(false) }
    val current = if (controls) live else idle
    val colors = MaterialTheme.colorScheme
    fun choose(rgb: Int) {
        val argb = rgb or android.graphics.Color.BLACK
        if (controls) live = argb else idle = argb
        prefs.edit { putInt(if (controls) BubbleStyle.CONTROLS else BubbleStyle.BUBBLE, argb) }
        tick()
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Live preview", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = {
                idle = android.graphics.Color.BLACK
                live = idle
                opacity = 72
                recordingOpacity = 72
                size = 52
                sideGap = FloatingBubble.DEFAULT_GAP
                prefs.edit {
                    remove(BubbleStyle.BUBBLE)
                    remove(BubbleStyle.CONTROLS)
                    remove(BubbleStyle.ALPHA)
                    remove(BubbleStyle.CONTROL_ALPHA)
                    remove(FloatingBubble.OPACITY)
                    remove(FloatingBubble.SIZE)
                    remove(FloatingBubble.SIDE_GAP)
                }
                tick()
            }) { Text("Reset look") }
        }
        Preview(size, idle, opacity, live, recordingOpacity, right)
        Segment(listOf("Bubble", "Recording"), if (controls) 1 else 0) { controls = it == 1; tick() }
        Surface(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(18.dp)) {
                if (!controls) {
                    Text("Placement", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(10.dp))
                    PlacementPreview(sideGap, FloatingBubble.KEYBOARD_GAP, right, size, idle, opacity)
                    Spacer(Modifier.height(12.dp))
                    Adjust("Side gap", sideGap, " dp", 0..FloatingBubble.MAX_GAP, 0, tick) {
                        sideGap = it
                        prefs.edit { putInt(FloatingBubble.SIDE_GAP, it) }
                    }
                    Text("Drag over the keys anytime. Next time the keyboard opens, an overlapping bubble moves up and keeps its new position.",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (controls) "Control color" else "Bubble color", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = { custom = true; tick() }) {
                        Text("#%06X".format(current and 0xffffff))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    palette.forEach { (name, rgb) ->
                        val selected = rgb == (current and 0xffffff)
                        val color = rgb or android.graphics.Color.BLACK
                        Box(Modifier.weight(1f).height(48.dp).selectable(selected, role = Role.RadioButton) {
                            choose(rgb)
                        }.semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(36.dp).background(Color(color), CircleShape)
                                .border(1.dp, colors.onSurface.copy(alpha = .25f), CircleShape),
                                contentAlignment = Alignment.Center) {
                                if (selected) Icon(painterResource(R.drawable.ic_done), null,
                                    Modifier.size(20.dp), tint = Color(BubbleStyle.ink(color)))
                            }
                        }
                    }
                }
                val alpha = if (controls) recordingOpacity else opacity
                Adjust("Opacity", alpha, "%", 20..100, 0, tick) {
                    if (controls) recordingOpacity = it else opacity = it
                    prefs.edit { putInt(if (controls) BubbleStyle.CONTROL_ALPHA else BubbleStyle.ALPHA, it) }
                }
                if (!controls) Adjust("Size", size, " dp", 40..72, 7, tick) {
                    size = it
                    prefs.edit { putInt(FloatingBubble.SIZE, it) }
                }
                Text("Tap the hex code for a custom color. Opacity changes only the background.",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        feedback()
        Spacer(Modifier.height(20.dp))
    }
    if (custom) {
        var hex by remember { mutableStateOf("%06X".format(current and 0xffffff)) }
        val rgb = hex.toIntOrNull(16)
        AlertDialog(onDismissRequest = { custom = false }, title = { Text("Custom color") },
            text = { OutlinedTextField(value = hex, onValueChange = { value ->
                val digits = value.removePrefix("#")
                if (digits.length <= 6 && digits.all { it.digitToIntOrNull(16) != null }) hex = digits.uppercase()
            }, singleLine = true, label = { Text("Hex color") }, prefix = { Text("#") },
                trailingIcon = { if (rgb != null && hex.length == 6) Box(Modifier.size(26.dp)
                    .background(Color(rgb or android.graphics.Color.BLACK), CircleShape)) }) },
            confirmButton = { TextButton(enabled = rgb != null && hex.length == 6,
                onClick = { choose(hex.toInt(16)); custom = false }) { Text("Apply") } },
            dismissButton = { TextButton(onClick = { custom = false }) { Text("Cancel") } })
    }
}

@Composable
private fun Adjust(name: String, value: Int, unit: String, range: IntRange, steps: Int,
                   tick: () -> Unit, change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, style = MaterialTheme.typography.titleSmall)
        Text("$value$unit", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Slider(value.toFloat(), { change(it.roundToInt()) }, valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = steps, onValueChangeFinished = tick, modifier = Modifier.semantics { contentDescription = name })
}

@Composable
internal fun Preview(diameter: Int, idle: Int, opacity: Int, live: Int, recordingOpacity: Int, right: Boolean, mode: Int? = null) {
    val fill = Color(BubbleStyle.fill(live, recordingOpacity))
    val ink = Color(BubbleStyle.ink(live))
    Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xffb8d5c9),
        Color(0xff8997aa), Color(0xff394556))), RoundedCornerShape(24.dp)).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (mode == null || mode == 0) Box(Modifier.height(72.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(diameter.dp).background(Color(BubbleStyle.fill(idle, opacity)), RoundedCornerShape(28))
                .border(1.dp, Color(0x44ffffff), RoundedCornerShape(28)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_bubble), null, Modifier.size((diameter / 2).dp),
                    tint = if (BubbleStyle.ink(idle) == android.graphics.Color.BLACK) Color.Black else Color.Unspecified)
            }
        }
        if (mode == null || mode == 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_cancel), null, Modifier.size(52.dp).background(fill, CircleShape)
                .padding(14.dp), tint = ink)
            Canvas(Modifier.size(98.dp, 52.dp).background(fill, CircleShape)) {
                listOf(2,5,10,6,13,9,4,8,4,2).forEachIndexed { i, h ->
                    val x = 14.dp.toPx() + (i + 1) * (size.width - 28.dp.toPx()) / 11f
                    drawLine(ink, Offset(x, center.y - h.dp.toPx()), Offset(x, center.y + h.dp.toPx()),
                        strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                }
            }
            Icon(painterResource(R.drawable.ic_done), null, Modifier.size(52.dp).background(fill, CircleShape)
                .padding(14.dp), tint = ink)
        }

        if (mode == null || mode == 2) Canvas(Modifier.size(214.dp, 52.dp).background(fill, CircleShape)
            .semantics { contentDescription = "Hold to record" }) {
            fun x(n: Float) = (if (right) n else 214f - n).dp.toPx()
            val cy = center.y
            val dot = Offset(x(188f), cy)
            drawCircle(ink, 11.dp.toPx(), dot, style = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx()))
            drawCircle(ink, 5.dp.toPx(), dot)
            for (tip in listOf(15f, 21f)) for (sign in listOf(-1, 1)) {
                drawLine(ink, Offset(x(tip), cy), Offset(x(tip + 5), cy + sign * 5.dp.toPx()),
                    strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            }
            listOf(1,3,6,4,8,12,7,4,2,5,10,13,8,5,7,4,2,1).forEachIndexed { i, h ->
                val px = x(36f + i * 7.2f)
                drawLine(ink, Offset(px, cy - h.dp.toPx()), Offset(px, cy + h.dp.toPx()),
                    strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun PlacementPreview(side: Int, above: Int, right: Boolean, diameter: Int, color: Int, opacity: Int) {
    val keys = MaterialTheme.colorScheme.onSurface
    Box(Modifier.fillMaxWidth().height(118.dp).background(keys.copy(alpha = .08f), RoundedCornerShape(14.dp))) {
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(38.dp)
            .background(keys.copy(alpha = .12f), RoundedCornerShape(10.dp)).padding(5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(2) {
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(10) {
                        Box(Modifier.weight(1f).fillMaxHeight().background(keys.copy(alpha = .28f), RoundedCornerShape(3.dp)))
                    }
                }
            }
        }
        Box(Modifier.align(if (right) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft)
            .padding(horizontal = (side / 2f).dp).padding(bottom = (38 + above / 2f).dp)
            .size((diameter / 2f).dp).background(Color(BubbleStyle.fill(color, opacity)), RoundedCornerShape(28)),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_bubble), null, Modifier.size((diameter / 4f).dp),
                tint = if (BubbleStyle.ink(color) == android.graphics.Color.BLACK) Color.Black else Color.Unspecified)
        }
    }
}
