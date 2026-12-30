package com.example.picassoeditor.editor

import com.example.picassoeditor.model.Brush
import com.example.picassoeditor.model.CanvasOps
import com.example.picassoeditor.model.Document
import com.example.picassoeditor.model.Layer
import com.example.picassoeditor.model.LayerContent
import com.example.picassoeditor.model.Rect
import com.example.picassoeditor.model.Transform

/**
 * The open tool. Tools with [isSession] preview their changes live and end with Apply or Cancel;
 * everything done in between is one undo step.
 */
enum class Tool(val title: String, val isSession: Boolean) {
    Layers("Layers", false),
    Text("Text", true),
    Filters("Filters", true),
    Adjust("Adjust", true),
    Blur("Blur", true),
    Mask("Erase and restore", false),
    Crop("Crop", true),
}

/** [layerId] is null when the whole canvas is being cropped. [rect] is in pixels of [preview]. */
data class CropSession(
    val layerId: Long?,
    val base: Document,
    val angle: Float = 0f,
    val aspect: Float? = null,
    val rect: Rect,
) {
    val preview: Document = CanvasOps.straighten(base, angle)
}

data class EditorState(
    val doc: Document? = null,
    val selectedId: Long? = null,
    val tool: Tool? = null,
    val brush: Brush = Brush(),
    val crop: CropSession? = null,
    val comparing: Boolean = false,
    /** Places the canvas on the screen, in screen pixels. */
    val view: Transform = Transform(0f, 0f),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val hasEdits: Boolean = false,
    val loading: Boolean = false,
    val message: String? = null,
) {
    val selected: Layer? get() = doc?.layer(selectedId)

    /** What the canvas shows right now. */
    val displayed: Document?
        get() = when {
            comparing -> doc?.before()
            crop != null -> crop.preview
            else -> doc
        }

    /** Filters, adjustments and blur go to the selected picture or adjustment layer, or else the bottom picture. */
    val effectsTarget: Layer?
        get() = selected?.takeIf { it.content !is LayerContent.Text }
            ?: doc?.layers?.firstOrNull { it.content is LayerContent.Image }

    val maskTarget: Layer? get() = selected ?: doc?.layers?.firstOrNull()
}
