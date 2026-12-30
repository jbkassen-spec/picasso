package com.example.picassoeditor.editor

import androidx.compose.foundation.AndroidEmbeddedExternalSurface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.picassoeditor.model.CropHandle
import com.example.picassoeditor.model.Vec2
import kotlin.math.abs
import kotlin.math.atan2

private fun Offset.toVec() = Vec2(x, y)
private fun Vec2.toOffset() = Offset(x, y)

/** The picture, drawn by the render engine, with selection and crop controls on top. */
@Composable
internal fun EditorCanvas(vm: EditorViewModel, state: EditorState, modifier: Modifier = Modifier) {
    var brushAt by remember { mutableStateOf<Offset?>(null) }
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier.clipToBounds()
            .onSizeChanged { vm.setViewport(it.width.toFloat(), it.height.toFloat()) }
            .semantics { contentDescription = "Canvas" },
    ) {
        AndroidEmbeddedExternalSurface(Modifier.fillMaxSize()) {
            onSurface { surface, width, height ->
                vm.engine.attachSurface(surface, width, height)
                surface.onChanged { w, h -> vm.engine.resizeSurface(w, h) }
                surface.onDestroyed { vm.engine.detachSurface() }
            }
        }
        val cropping = state.crop != null
        Canvas(
            Modifier.fillMaxSize().pointerInput(cropping) {
                if (cropping) cropGestures(vm) else canvasGestures(vm) { brushAt = it }
            },
        ) {
            if (cropping) drawCrop(state) else {
                if (!state.comparing && state.tool != Tool.Mask) drawSelection(state, accent)
                brushAt?.let { at ->
                    drawCircle(Color.Black, vm.brushRadius(state.brush) + 1.dp.toPx(), at, style = Stroke(1.dp.toPx()))
                    drawCircle(Color.White, vm.brushRadius(state.brush), at, style = Stroke(1.5.dp.toPx()))
                }
            }
        }
    }
}

/** Screen corners of the selected layer: top left, top right, bottom right, bottom left. */
private fun selectionCorners(state: EditorState): List<Offset>? {
    val doc = state.doc ?: return null
    val layer = state.selected ?: return null
    if (layer.isBackground || layer.isAdjustment || !layer.visible) return null
    val toScreen = layer.matrix().then(state.view.matrix(doc.width.toFloat(), doc.height.toFloat()))
    val w = layer.content.width
    val h = layer.content.height
    return listOf(toScreen.map(0f, 0f), toScreen.map(w, 0f), toScreen.map(w, h), toScreen.map(0f, h)).map { it.toOffset() }
}

private fun DrawScope.drawSelection(state: EditorState, accent: Color) {
    val corners = selectionCorners(state) ?: return
    val path = Path().apply {
        moveTo(corners[0].x, corners[0].y)
        corners.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
    drawPath(path, Color.Black.copy(alpha = 0.5f), style = Stroke(3.5.dp.toPx()))
    drawPath(path, accent, style = Stroke(1.5.dp.toPx()))
    if (state.selected?.isMovable == true) {
        drawCircle(Color.Black.copy(alpha = 0.5f), 11.dp.toPx(), corners[2])
        drawCircle(accent, 9.dp.toPx(), corners[2])
    }
}

private enum class Drag { View, Layer, Handle, Brush }

/**
 * One finger paints, moves the selected layer, or pans the view, depending on the tool and on where
 * it lands. The round handle turns and resizes the layer. Two fingers always pinch, turn and drag.
 */
private suspend fun PointerInputScope.canvasGestures(vm: EditorViewModel, onBrush: (Offset?) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown()
    val start = down.position
    val current = vm.state.value
    val handle = selectionCorners(current)?.get(2)
        ?.takeIf { current.selected?.isMovable == true && current.tool.let { t -> t == null || t == Tool.Layers || t == Tool.Text } }
    var drag = when {
        current.tool == Tool.Mask -> Drag.Brush
        handle != null && (handle - start).getDistance() < 28.dp.toPx() -> Drag.Handle
        vm.isOnMovableLayer(start.toVec()) -> Drag.Layer
        else -> Drag.View
    }
    var moving = false
    var twoFingers = false

    fun begin() {
        moving = true
        when (drag) {
            Drag.Brush -> vm.beginStroke(start.toVec())
            Drag.Layer, Drag.Handle -> vm.beginLayerGesture()
            Drag.View -> Unit
        }
    }

    fun end() {
        if (!moving) return
        moving = false
        when (drag) {
            Drag.Brush -> vm.endStroke()
            Drag.Layer, Drag.Handle -> vm.endLayerGesture()
            Drag.View -> vm.endViewGesture()
        }
    }

    try {
        while (true) {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            if (pressed.size >= 2) {
                val centroid = event.calculateCentroid(useCurrent = false)
                if (!twoFingers) {
                    end()
                    onBrush(null)
                    twoFingers = true
                    val middle = pressed.fold(Offset.Zero) { sum, c -> sum + c.position } / pressed.size.toFloat()
                    drag = if (vm.isOnMovableLayer(middle.toVec())) Drag.Layer else Drag.View
                    begin()
                } else if (centroid != Offset.Unspecified) {
                    val move = if (drag == Drag.Layer) vm::gestureLayer else vm::gestureView
                    move(centroid.toVec(), event.calculatePan().toVec(), event.calculateZoom(), event.calculateRotation())
                }
            } else if (!twoFingers) {
                val change = pressed[0]
                // A brush reacts sooner, but still leaves time for a second finger to land.
                val slop = if (drag == Drag.Brush) viewConfiguration.touchSlop / 2 else viewConfiguration.touchSlop
                if (!moving && (change.position - start).getDistance() > slop) begin()
                if (moving) when (drag) {
                    Drag.Brush -> {
                        change.historical.forEach { vm.continueStroke(it.position.toVec()) }
                        vm.continueStroke(change.position.toVec())
                        onBrush(change.position)
                    }
                    Drag.Layer -> vm.gestureLayer(change.position.toVec(), (change.position - change.previousPosition).toVec(), 1f, 0f)
                    Drag.View -> vm.gestureView(change.position.toVec(), (change.position - change.previousPosition).toVec(), 1f, 0f)
                    Drag.Handle -> selectionCorners(vm.state.value)?.let { corners ->
                        val center = (corners[0] + corners[2]) / 2f
                        val a = change.previousPosition - center
                        val b = change.position - center
                        if (a.getDistance() > 4f && b.getDistance() > 4f) {
                            val turn = Math.toDegrees((atan2(b.y, b.x) - atan2(a.y, a.x)).toDouble()).toFloat()
                            vm.gestureLayer(center.toVec(), Vec2(0f, 0f), b.getDistance() / a.getDistance(), turn)
                        }
                    }
                }
            }
            event.changes.forEach { if (it.positionChanged()) it.consume() }
        }
        if (!moving && !twoFingers) {
            if (drag == Drag.Brush) begin() else vm.tap(start.toVec())
        }
    } finally {
        end()
        onBrush(null)
    }
}

private fun cropRectOnScreen(state: EditorState): androidx.compose.ui.geometry.Rect? {
    val crop = state.crop ?: return null
    val m = state.view.matrix(crop.preview.width.toFloat(), crop.preview.height.toFloat())
    return androidx.compose.ui.geometry.Rect(
        m.map(crop.rect.left, crop.rect.top).toOffset(), m.map(crop.rect.right, crop.rect.bottom).toOffset(),
    )
}

private fun DrawScope.drawCrop(state: EditorState) {
    val r = cropRectOnScreen(state) ?: return
    val shade = Color.Black.copy(alpha = 0.6f)
    drawRect(shade, Offset.Zero, Size(size.width, r.top))
    drawRect(shade, Offset(0f, r.bottom), Size(size.width, size.height - r.bottom))
    drawRect(shade, Offset(0f, r.top), Size(r.left, r.height))
    drawRect(shade, Offset(r.right, r.top), Size(size.width - r.right, r.height))
    for (i in 1..2) {
        val x = r.left + r.width * i / 3
        val y = r.top + r.height * i / 3
        val line = Color.White.copy(alpha = 0.45f)
        drawLine(line, Offset(x, r.top), Offset(x, r.bottom), 1.dp.toPx())
        drawLine(line, Offset(r.left, y), Offset(r.right, y), 1.dp.toPx())
    }
    drawRect(Color.White, r.topLeft, r.size, style = Stroke(1.5.dp.toPx()))
    val arm = 20.dp.toPx()
    val bar = 4.dp.toPx()
    for (x in listOf(r.left, r.right)) for (y in listOf(r.top, r.bottom)) {
        val dx = if (x == r.left) arm else -arm
        val dy = if (y == r.top) arm else -arm
        drawLine(Color.White, Offset(x, y), Offset(x + dx, y), bar)
        drawLine(Color.White, Offset(x, y), Offset(x, y + dy), bar)
    }
}

private suspend fun PointerInputScope.cropGestures(vm: EditorViewModel) = awaitEachGesture {
    val down = awaitFirstDown()
    val r = cropRectOnScreen(vm.state.value) ?: return@awaitEachGesture
    val reach = 28.dp.toPx()
    fun side(at: Float, low: Float, high: Float) = when {
        abs(at - low) <= reach && abs(at - low) <= abs(at - high) -> -1
        abs(at - high) <= reach -> 1
        else -> 0
    }
    val dx = side(down.position.x, r.left, r.right)
    val dy = side(down.position.y, r.top, r.bottom)
    if (dx == 0 && dy == 0 && !r.contains(down.position)) return@awaitEachGesture
    val handle = CropHandle.entries.first { it.dx == dx && it.dy == dy }
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
        if (!change.pressed) break
        val delta = (change.position - change.previousPosition) / vm.state.value.view.scale
        vm.dragCrop(handle, delta.x, delta.y)
        change.consume()
    }
}
