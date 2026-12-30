package com.example.picassoeditor.model

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Whole-canvas edits. Each one moves the layers and keeps their pixels, so cropping never throws
 * image data away and undo only has to restore the previous document.
 */
object CanvasOps {

    private inline fun Document.mapTransforms(change: (Transform) -> Transform) =
        copy(layers = layers.map { it.copy(transform = change(it.transform)) })

    fun flipHorizontal(doc: Document) = doc.mapTransforms {
        it.copy(cx = doc.width - it.cx, rotation = normalizeDegrees(-it.rotation), flipH = !it.flipH)
    }

    fun flipVertical(doc: Document) = doc.mapTransforms {
        it.copy(cy = doc.height - it.cy, rotation = normalizeDegrees(-it.rotation), flipV = !it.flipV)
    }

    fun rotateClockwise(doc: Document) = doc.mapTransforms {
        it.copy(cx = doc.height - it.cy, cy = it.cx, rotation = normalizeDegrees(it.rotation + 90f))
    }.copy(width = doc.height, height = doc.width)

    /** Turns the picture around its centre and enlarges it just enough to leave no empty corners. */
    fun straighten(doc: Document, degrees: Float): Document {
        if (degrees == 0f) return doc
        val zoom = coverScale(doc.width.toFloat(), doc.height.toFloat(), degrees)
        val center = Vec2(doc.width / 2f, doc.height / 2f)
        return doc.mapTransforms { it.gesture(center, Vec2(0f, 0f), zoom, degrees) }
    }

    fun crop(doc: Document, rect: Rect): Document {
        val left = rect.left.roundToInt().coerceIn(0, doc.width - 1)
        val top = rect.top.roundToInt().coerceIn(0, doc.height - 1)
        val width = rect.width.roundToInt().coerceIn(1, doc.width - left)
        val height = rect.height.roundToInt().coerceIn(1, doc.height - top)
        return doc.mapTransforms { it.copy(cx = it.cx - left, cy = it.cy - top) }.copy(width = width, height = height)
    }

    /** Crops one image layer to [rect], in pixels of its full image, without moving what remains. */
    fun cropLayer(layer: Layer, rect: Rect): Layer {
        val image = layer.content as? LayerContent.Image ?: return layer
        val w = image.source.width.toFloat()
        val h = image.source.height.toFloat()
        val center = layer.matrix().map(rect.centerX - image.crop.left * w, rect.centerY - image.crop.top * h)
        return layer.copy(
            content = image.copy(crop = Rect(rect.left / w, rect.top / h, rect.right / w, rect.bottom / h)),
            transform = layer.transform.copy(cx = center.x, cy = center.y),
        )
    }
}

enum class CropHandle(val dx: Int, val dy: Int) {
    TopLeft(-1, -1), Top(0, -1), TopRight(1, -1),
    Left(-1, 0), Move(0, 0), Right(1, 0),
    BottomLeft(-1, 1), Bottom(0, 1), BottomRight(1, 1),
}

/** Crop rectangle arithmetic, in pixels, inside a [boundsW] x [boundsH] area. */
class CropBounds(private val boundsW: Float, private val boundsH: Float) {
    private val minSide = min(MIN_SIDE, min(boundsW, boundsH))

    /** Largest centred rectangle with the given width/height [aspect], or everything if null. */
    fun largest(aspect: Float?): Rect {
        if (aspect == null) return Rect(0f, 0f, boundsW, boundsH)
        val w = min(boundsW, boundsH * aspect)
        val h = w / aspect
        val l = (boundsW - w) / 2f
        val t = (boundsH - h) / 2f
        return Rect(l, t, l + w, t + h)
    }

    fun drag(rect: Rect, handle: CropHandle, dx: Float, dy: Float, aspect: Float?): Rect {
        if (handle == CropHandle.Move) {
            val l = (rect.left + dx).coerceIn(0f, max(0f, boundsW - rect.width))
            val t = (rect.top + dy).coerceIn(0f, max(0f, boundsH - rect.height))
            return Rect(l, t, l + rect.width, t + rect.height)
        }
        if (aspect == null) {
            return Rect(
                left = if (handle.dx < 0) (rect.left + dx).coerceIn(0f, rect.right - minSide) else rect.left,
                top = if (handle.dy < 0) (rect.top + dy).coerceIn(0f, rect.bottom - minSide) else rect.top,
                right = if (handle.dx > 0) (rect.right + dx).coerceIn(rect.left + minSide, boundsW) else rect.right,
                bottom = if (handle.dy > 0) (rect.bottom + dy).coerceIn(rect.top + minSide, boundsH) else rect.bottom,
            )
        }
        // The side or corner opposite the handle stays put. An edge handle grows evenly about its centre line.
        val roomX = when {
            handle.dx < 0 -> rect.right
            handle.dx > 0 -> boundsW - rect.left
            else -> 2f * min(rect.centerX, boundsW - rect.centerX)
        }
        val roomY = when {
            handle.dy < 0 -> rect.bottom
            handle.dy > 0 -> boundsH - rect.top
            else -> 2f * min(rect.centerY, boundsH - rect.centerY)
        }
        val fromX = rect.width + dx * handle.dx
        val fromY = (rect.height + dy * handle.dy) * aspect
        val wanted = when {
            handle.dx == 0 -> fromY
            handle.dy == 0 -> fromX
            else -> max(fromX, fromY)
        }
        val maxW = min(roomX, roomY * aspect)
        val w = wanted.coerceIn(min(minSide * max(1f, aspect), maxW), maxW)
        val h = w / aspect
        val l = when { handle.dx < 0 -> rect.right - w; handle.dx > 0 -> rect.left; else -> rect.centerX - w / 2f }
        val t = when { handle.dy < 0 -> rect.bottom - h; handle.dy > 0 -> rect.top; else -> rect.centerY - h / 2f }
        return Rect(l, t, l + w, t + h)
    }

    private companion object {
        const val MIN_SIDE = 16f
    }
}
