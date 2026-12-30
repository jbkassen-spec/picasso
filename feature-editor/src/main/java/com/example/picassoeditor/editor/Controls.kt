package com.example.picassoeditor.editor

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun IconAction(
    @DrawableRes icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, tint: Color = LocalContentColor.current,
) {
    IconButton(onClick, modifier, enabled) {
        Icon(painterResource(icon), label, tint = if (enabled) tint else tint.copy(alpha = 0.3f))
    }
}

/** A tool button: icon above a word. */
@Composable
internal fun ToolButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    Column(
        Modifier.width(72.dp).clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(icon), null)
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** Panel title. Sessions get Cancel and Apply; other panels get Done. */
@Composable
internal fun PanelHeader(title: String, onCancel: (() -> Unit)?, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onCancel != null) IconAction(R.drawable.ic_close, "Cancel", onCancel)
        else Box(Modifier.size(48.dp))
        Text(
            title, Modifier.weight(1f), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        IconAction(
            R.drawable.ic_check, if (onCancel != null) "Apply" else "Done", onDone,
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun LabeledSlider(
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    show: (Float) -> String = { "${(it * 100).roundToInt()}" },
    onDone: () -> Unit = {},
) {
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(92.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        Slider(
            value, onChange,
            Modifier.weight(1f).height(40.dp).semantics { contentDescription = label },
            valueRange = range, onValueChangeFinished = onDone,
        )
        Text(
            show(value), Modifier.width(48.dp), textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun <T> ChipRow(items: List<T>, selected: T?, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item -> FilterChip(item == selected, { onSelect(item) }, { Text(label(item)) }) }
    }
}

private val swatches = listOf(
    0xFFFFFFFF to "White", 0xFF000000 to "Black", 0xFF8A8A8A to "Grey", 0xFFE53935 to "Red", 0xFFFB8C00 to "Orange",
    0xFFFDD835 to "Yellow", 0xFF43A047 to "Green", 0xFF00ACC1 to "Teal", 0xFF1E60D5 to "Blue", 0xFF6A3FC4 to "Purple",
    0xFFE0559A to "Pink", 0xFF7A4A2B to "Brown",
).map { (argb, name) -> argb.toInt() to name }

/** Common colours, then a button for any other colour. */
@Composable
internal fun ColorRow(color: Int, onChange: (Int) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton({ choosing = true }) { Text("Custom") }
        swatches.forEach { (argb, name) ->
            val chosen = argb == color
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable { onChange(argb) }
                    .semantics { contentDescription = name; selected = chosen }.padding(6.dp)
                    .border(
                        if (chosen) 3.dp else 1.dp,
                        if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape,
                    )
                    .padding(if (chosen) 5.dp else 1.dp).background(Color(argb), CircleShape),
            )
        }
    }
    if (choosing) ColorDialog(color, onChange) { choosing = false }
}

@Composable
private fun ColorDialog(initial: Int, onChange: (Int) -> Unit, onDismiss: () -> Unit) {
    var hsv by remember { mutableStateOf(FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) }) }
    val argb = android.graphics.Color.HSVToColor(hsv)
    fun with(i: Int, v: Float) { hsv = hsv.copyOf().also { it[i] = v } }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton({ onChange(argb); onDismiss() }) { Text("Use colour") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        title = { Text("Custom colour") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().height(48.dp).background(Color(argb), MaterialTheme.shapes.small))
                Text("Hue")
                Slider(hsv[0], { with(0, it) }, Modifier.semantics { contentDescription = "Hue" }, valueRange = 0f..359f)
                Text("Saturation")
                Slider(hsv[1], { with(1, it) }, Modifier.semantics { contentDescription = "Colour saturation" })
                Text("Brightness")
                Slider(hsv[2], { with(2, it) }, Modifier.semantics { contentDescription = "Brightness" })
            }
        },
    )
}
