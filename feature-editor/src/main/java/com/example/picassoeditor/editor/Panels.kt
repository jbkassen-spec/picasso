package com.example.picassoeditor.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.picassoeditor.model.AdjustmentKind
import com.example.picassoeditor.model.Adjustments
import com.example.picassoeditor.model.BlendMode
import com.example.picassoeditor.model.BlurType
import com.example.picassoeditor.model.BrushMode
import com.example.picassoeditor.model.FilterCategory
import com.example.picassoeditor.model.FilterPreset
import com.example.picassoeditor.model.Filters
import com.example.picassoeditor.model.Layer
import com.example.picassoeditor.model.LayerContent
import com.example.picassoeditor.model.TextAlignment
import com.example.picassoeditor.model.TextSpec
import com.example.picassoeditor.render.BitmapSource
import com.example.picassoeditor.render.TextRasterizer
import com.example.picassoeditor.render.fitWithin
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---- Layers ----

@Composable
internal fun LayersPanel(vm: EditorViewModel, state: EditorState, onAddImage: () -> Unit) {
    val doc = state.doc ?: return
    PanelHeader("Layers", null) { vm.closeTool(true) }
    Row(Modifier.padding(horizontal = 12.dp)) {
        TextButton(onAddImage) { Text("Add photo") }
        TextButton(vm::addAdjustmentLayer) { Text("Add adjustment layer") }
    }
    LazyColumn(Modifier.heightIn(max = 300.dp)) {
        items(doc.layers.asReversed(), key = { it.id }) { layer ->
            LayerRow(vm, layer, selected = layer.id == state.selectedId)
        }
    }
}

@Composable
private fun LayerRow(vm: EditorViewModel, layer: Layer, selected: Boolean) {
    Column(Modifier.background(if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer)) {
        Row(
            Modifier.fillMaxWidth().clickable { vm.select(if (selected) null else layer.id) }.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(
                if (layer.visible) R.drawable.ic_visible else R.drawable.ic_hidden,
                if (layer.visible) "Hide ${layer.name}" else "Show ${layer.name}", { vm.toggleVisible(layer.id) },
            )
            LayerThumbnail(layer)
            Text(layer.name, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconAction(
                if (layer.locked) R.drawable.ic_lock else R.drawable.ic_unlock,
                if (layer.locked) "Unlock ${layer.name}" else "Lock ${layer.name}", { vm.toggleLocked(layer.id) },
            )
        }
        if (!selected) return@Column
        if (layer.locked) {
            Text(
                "Unlock this layer to change it.", Modifier.padding(start = 16.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            return@Column
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_up, "Move layer up", { vm.moveLayer(layer.id, 1) })
            IconAction(R.drawable.ic_down, "Move layer down", { vm.moveLayer(layer.id, -1) })
            IconAction(R.drawable.ic_duplicate, "Duplicate layer", { vm.duplicate(layer.id) })
            IconAction(R.drawable.ic_delete, "Delete layer", { vm.delete(layer.id) })
            if (!layer.isAdjustment) {
                IconAction(R.drawable.ic_flip, "Flip layer horizontally", { vm.flip(layer.id, true) })
                TextButton({ vm.flip(layer.id, false) }) { Text("Flip vertically") }
            }
            if (layer.content is LayerContent.Image) {
                TextButton({ vm.openCrop(layer.id) }) { Text("Crop layer") }
                TextButton({ vm.toggleBackground(layer.id) }) {
                    Text(if (layer.isBackground) "Make movable" else "Make background")
                }
            }
        }
        LabeledSlider("Opacity", layer.opacity, { vm.setOpacity(layer.id, it) }, onDone = vm::endOpacity)
        ChipRow(BlendMode.entries, layer.blendMode, { it.label }, { vm.setBlendMode(layer.id, it) })
    }
}

@Composable
private fun LayerThumbnail(layer: Layer) {
    Box(
        Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        when (val content = layer.content) {
            is LayerContent.Image -> {
                val small by produceState<Bitmap?>(null, content.source) {
                    value = withContext(Dispatchers.Default) { (content.source as BitmapSource).bitmap.fitWithin(128) }
                }
                small?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            is LayerContent.Text -> Icon(painterResource(R.drawable.ic_text), null)
            is LayerContent.Adjustment -> Icon(painterResource(R.drawable.ic_adjust), null)
        }
    }
}

// ---- Filters ----

@Composable
internal fun FiltersPanel(vm: EditorViewModel, state: EditorState) {
    val effects = state.effectsTarget?.effects ?: return
    val thumbnails by vm.thumbnails.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    var category by rememberSaveable { mutableStateOf<FilterCategory?>(null) }
    var onlyFavorites by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    val shown = remember(category, onlyFavorites, query, favorites) {
        Filters.all.filter {
            (category == null || it.category == category) && (!onlyFavorites || it.id in favorites) &&
                (query.isBlank() || it.name.contains(query.trim(), true) || it.category.label.contains(query.trim(), true))
        }
    }

    PanelHeader("Filters: ${state.effectsTarget?.name}", { vm.closeTool(false) }) { vm.closeTool(true) }
    if (searching) {
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
            label = { Text("Search filters") },
            trailingIcon = { IconAction(R.drawable.ic_close, "Close search", { searching = false; query = "" }) },
        )
    } else {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(end = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(R.drawable.ic_search, "Search filters", { searching = true })
            FilterChip(category == null && !onlyFavorites, { category = null; onlyFavorites = false }, { Text("All") })
            FilterChip(onlyFavorites, { onlyFavorites = true; category = null }, { Text("Favorites") })
            FilterCategory.entries.forEach { c ->
                FilterChip(category == c, { category = c; onlyFavorites = false }, { Text(c.label) })
            }
        }
    }
    if (shown.isEmpty()) {
        Text(
            if (onlyFavorites) "No favorites yet. Choose a filter, then tap the star." else "No filters match.",
            Modifier.padding(horizontal = 16.dp, vertical = 36.dp),
        )
    } else {
        LazyRow(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                FilterTile("None", thumbnail = null, selected = effects.filterId == null) {
                    vm.setEffects { it.copy(filterId = null) }
                }
            }
            items(shown, key = FilterPreset::id) { filter ->
                FilterTile(filter.name, thumbnails[filter.id], effects.filterId == filter.id) {
                    vm.setEffects { it.copy(filterId = filter.id) }
                }
            }
        }
    }
    val chosen = Filters.find(effects.filterId)
    if (chosen != null) Row(verticalAlignment = Alignment.CenterVertically) {
        LabeledSlider(
            "Intensity", effects.filterIntensity, { v -> vm.setEffects { it.copy(filterIntensity = v) } }, Modifier.weight(1f),
        )
        val starred = chosen.id in favorites
        IconAction(
            R.drawable.ic_star, if (starred) "Remove from favorites" else "Add to favorites", { vm.toggleFavorite(chosen.id) },
            tint = if (starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FilterTile(name: String, thumbnail: Bitmap?, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(76.dp).clip(MaterialTheme.shapes.small).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(76.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant)
                .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small) else Modifier),
        ) {
            if (thumbnail != null) Image(
                thumbnail.asImageBitmap(), null, Modifier.fillMaxSize().padding(if (selected) 3.dp else 0.dp),
                contentScale = ContentScale.Crop,
            )
        }
        Text(
            name, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

// ---- Adjust and blur ----

@Composable
internal fun AdjustPanel(vm: EditorViewModel, state: EditorState) {
    val values = state.effectsTarget?.effects?.adjustments ?: return
    PanelHeader("Adjust: ${state.effectsTarget?.name}", { vm.closeTool(false) }) { vm.closeTool(true) }
    Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
        AdjustmentKind.entries.forEach { kind ->
            LabeledSlider(
                kind.label, kind.get(values),
                { v -> vm.setEffects { it.copy(adjustments = kind.set(it.adjustments, v)) } },
                range = kind.min..1f,
            )
        }
        TextButton(
            { vm.setEffects { it.copy(adjustments = Adjustments()) } }, Modifier.align(Alignment.CenterHorizontally),
            enabled = values != Adjustments(),
        ) { Text("Set all to zero") }
    }
}

@Composable
internal fun BlurPanel(vm: EditorViewModel, state: EditorState) {
    val blur = state.effectsTarget?.effects?.blur ?: return
    PanelHeader("Blur: ${state.effectsTarget?.name}", { vm.closeTool(false) }) { vm.closeTool(true) }
    ChipRow(BlurType.entries, blur.type, { it.label }, { t -> vm.setEffects { it.copy(blur = it.blur.copy(type = t)) } })
    LabeledSlider("Radius", blur.radius, { v -> vm.setEffects { it.copy(blur = it.blur.copy(radius = v)) } })
    LabeledSlider("Intensity", blur.intensity, { v -> vm.setEffects { it.copy(blur = it.blur.copy(intensity = v)) } })
    TextButton(vm::startBlurBrush, Modifier.padding(horizontal = 12.dp)) { Text("Paint the blur on with a brush") }
}

// ---- Mask ----

@Composable
internal fun MaskPanel(vm: EditorViewModel, state: EditorState) {
    val brush = state.brush
    PanelHeader("Erase and restore: ${state.maskTarget?.name}", null) { vm.closeTool(true) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        BrushMode.entries.forEach { mode ->
            FilterChip(brush.mode == mode, { vm.setBrush(brush.copy(mode = mode)) }, { Text(mode.name) })
        }
        TextButton(vm::invertMask) { Text("Invert") }
        TextButton(vm::clearMask) { Text("Hide all") }
        TextButton(vm::resetMask) { Text("Show all") }
    }
    LabeledSlider("Size", brush.size, { vm.setBrush(brush.copy(size = it)) }, range = 0.01f..0.6f)
    LabeledSlider("Hardness", brush.hardness, { vm.setBrush(brush.copy(hardness = it)) })
    LabeledSlider("Opacity", brush.opacity, { vm.setBrush(brush.copy(opacity = it)) }, range = 0.01f..1f)
    LabeledSlider("Flow", brush.flow, { vm.setBrush(brush.copy(flow = it)) }, range = 0.01f..1f)
}

// ---- Text ----

private enum class TextTab(val label: String) {
    Font("Font"), Color("Colour"), Stroke("Stroke"), Shadow("Shadow"), Background("Background"), Spacing("Spacing"),
}

@Composable
internal fun TextPanel(vm: EditorViewModel, state: EditorState) {
    val layer = state.selected ?: return
    val spec = (layer.content as? LayerContent.Text)?.spec ?: return
    val doc = state.doc ?: return
    var tab by rememberSaveable { mutableStateOf(TextTab.Font) }
    var typing by remember { mutableStateOf(false) }
    PanelHeader("Text", { vm.closeTool(false) }) { vm.closeTool(true) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_edit, "Edit the words", { typing = true }, Modifier.padding(start = 4.dp))
        ChipRow(TextTab.entries, tab, { it.label }, { tab = it }, Modifier.weight(1f))
    }
    Column(Modifier.height(172.dp).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
        when (tab) {
            TextTab.Font -> {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextRasterizer.systemFonts.forEach { (family, name) ->
                        FilterChip(spec.fontFamily == family, { vm.setText { it.copy(fontFamily = family) } }, {
                            Text(name, fontFamily = remember(family) { FontFamily(android.graphics.Typeface.create(family, android.graphics.Typeface.NORMAL)) })
                        })
                    }
                }
                val longest = min(doc.width, doc.height)
                LabeledSlider("Size", spec.size / longest, { v -> vm.setText { it.copy(size = v * longest) } }, range = 0.02f..0.6f)
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(spec.bold, { vm.setText { it.copy(bold = !it.bold) } }, { Text("Bold") })
                    FilterChip(spec.italic, { vm.setText { it.copy(italic = !it.italic) } }, { Text("Italic") })
                }
            }
            TextTab.Color -> {
                ColorRow(spec.color) { c -> vm.setText { it.copy(color = c) } }
                LabeledSlider("Opacity", layer.opacity, { vm.setOpacity(layer.id, it) }, onDone = vm::endOpacity)
            }
            TextTab.Stroke -> {
                LabeledSlider("Width", spec.strokeWidth, { v -> vm.setText { it.copy(strokeWidth = v) } }, range = 0f..0.4f)
                ColorRow(spec.strokeColor) { c -> vm.setText { it.copy(strokeColor = c, strokeWidth = it.strokeWidth.orElse(0.08f)) } }
            }
            TextTab.Shadow -> {
                LabeledSlider("Strength", spec.shadowOpacity, { v -> vm.setText { it.copy(shadowOpacity = v) } })
                LabeledSlider("Blur", spec.shadowBlur, { v -> vm.setText { it.copy(shadowBlur = v) } }, range = 0f..0.4f)
                LabeledSlider("Distance", spec.shadowOffset, { v -> vm.setText { it.copy(shadowOffset = v) } }, range = 0f..0.4f)
                ColorRow(spec.shadowColor) { c -> vm.setText { it.copy(shadowColor = c, shadowOpacity = it.shadowOpacity.orElse(0.7f)) } }
            }
            TextTab.Background -> {
                LabeledSlider("Strength", spec.backgroundOpacity, { v -> vm.setText { it.copy(backgroundOpacity = v) } })
                ColorRow(spec.backgroundColor) { c ->
                    vm.setText { it.copy(backgroundColor = c, backgroundOpacity = it.backgroundOpacity.orElse(1f)) }
                }
            }
            TextTab.Spacing -> {
                LabeledSlider("Letters", spec.letterSpacing, { v -> vm.setText { it.copy(letterSpacing = v) } }, range = -0.1f..0.6f)
                LabeledSlider("Lines", spec.lineSpacing, { v -> vm.setText { it.copy(lineSpacing = v) } }, range = 0.6f..2.5f)
                ChipRow(TextAlignment.entries, spec.align, { it.name }, { a -> vm.setText { it.copy(align = a) } })
            }
        }
    }
    if (typing) TextDialog(spec.text, { typing = false }) { words -> vm.setText { it.copy(text = words) } }
}

/** Choosing a colour for an effect that is off should also turn it on. */
private fun Float.orElse(other: Float) = if (this > 0f) this else other

@Composable
internal fun TextDialog(initial: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.isEmpty()) "Add text" else "Edit text") },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Your text") }, maxLines = 6) },
        confirmButton = { TextButton({ onDone(text); onDismiss() }, enabled = text.isNotBlank()) { Text("Done") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

// ---- Crop ----

private val aspects = listOf(
    "Free" to null, "1:1" to 1f, "4:3" to 4f / 3f, "3:4" to 3f / 4f, "16:9" to 16f / 9f, "9:16" to 9f / 16f,
    "3:2" to 3f / 2f, "2:3" to 2f / 3f,
)

@Composable
internal fun CropPanel(vm: EditorViewModel, state: EditorState) {
    val crop = state.crop ?: return
    var custom by remember { mutableStateOf(false) }
    val size = "${crop.rect.width.roundToInt()} × ${crop.rect.height.roundToInt()}"
    PanelHeader(if (crop.layerId == null) "Crop: $size" else "Crop layer: $size", { vm.closeTool(false) }) { vm.closeTool(true) }
    val current = aspects.firstOrNull { it.second == crop.aspect }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        aspects.forEach { a -> FilterChip(a == current, { vm.setCropAspect(a.second) }, { Text(a.first) }) }
        FilterChip(current == null, { custom = true }, { Text("Custom") })
    }
    if (crop.layerId == null) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_rotate, "Rotate 90 degrees", vm::rotateCanvas)
            IconAction(R.drawable.ic_flip, "Flip horizontally", { vm.flipCanvas(true) })
            TextButton({ vm.flipCanvas(false) }) { Text("Flip vertically") }
        }
        LabeledSlider("Straighten", crop.angle, vm::setCropAngle, range = -45f..45f, show = { "%.1f°".format(it) })
    }
    if (custom) RatioDialog({ custom = false }, vm::setCropAspect)
}

@Composable
private fun RatioDialog(onDismiss: () -> Unit, onDone: (Float) -> Unit) {
    var w by rememberSaveable { mutableStateOf("5") }
    var h by rememberSaveable { mutableStateOf("4") }
    val ratio = (w.toFloatOrNull() ?: 0f) / (h.toFloatOrNull() ?: 0f)
    val valid = ratio.isFinite() && ratio in 0.05f..20f
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom ratio") },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                OutlinedTextField(w, { w = it }, Modifier.weight(1f), label = { Text("Width") }, singleLine = true, keyboardOptions = keyboard)
                OutlinedTextField(h, { h = it }, Modifier.weight(1f), label = { Text("Height") }, singleLine = true, keyboardOptions = keyboard)
            }
        },
        confirmButton = { TextButton({ onDone(ratio); onDismiss() }, enabled = valid) { Text("Use ratio") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
