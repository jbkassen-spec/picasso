package com.example.picassoeditor.model

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

data class Vec2(val x: Float, val y: Float)

data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2f
    val centerY get() = (top + bottom) / 2f

    companion object {
        /** The whole of a normalised 0..1 area. */
        val Unit = Rect(0f, 0f, 1f, 1f)
    }
}

/**
 * 2D affine map:
 * ```
 * x' = a*x + c*y + tx
 * y' = b*x + d*y + ty
 * ```
 * All coordinate systems in the app have their origin at the top left with y pointing down.
 */
data class Affine(
    val a: Float, val b: Float, val c: Float, val d: Float, val tx: Float, val ty: Float,
) {
    fun map(x: Float, y: Float) = Vec2(a * x + c * y + tx, b * x + d * y + ty)

    fun map(p: Vec2) = map(p.x, p.y)

    /** The map that applies this one first and then [next]. */
    fun then(next: Affine) = Affine(
        a = next.a * a + next.c * b,
        b = next.b * a + next.d * b,
        c = next.a * c + next.c * d,
        d = next.b * c + next.d * d,
        tx = next.a * tx + next.c * ty + next.tx,
        ty = next.b * tx + next.d * ty + next.ty,
    )

    fun inverse(): Affine {
        val det = a * d - b * c
        require(abs(det) > 1e-12f) { "Transform cannot be inverted" }
        return Affine(
            a = d / det, b = -b / det, c = -c / det, d = a / det,
            tx = (c * ty - d * tx) / det,
            ty = (b * tx - a * ty) / det,
        )
    }

    /** Column-major 3x3, the layout glUniformMatrix3fv expects. */
    fun toGlMatrix() = floatArrayOf(a, b, 0f, c, d, 0f, tx, ty, 1f)

    companion object {
        val Identity = Affine(1f, 0f, 0f, 1f, 0f, 0f)
        fun scale(x: Float, y: Float) = Affine(x, 0f, 0f, y, 0f, 0f)
        fun translate(x: Float, y: Float) = Affine(1f, 0f, 0f, 1f, x, y)
        fun rotate(degrees: Float): Affine {
            val r = Math.toRadians(degrees.toDouble())
            val c = cos(r).toFloat()
            val s = sin(r).toFloat()
            return Affine(c, s, -s, c, 0f, 0f)
        }
    }
}

/**
 * Where a layer sits on the canvas. Order: flip, scale, rotate, then move the content centre to
 * ([cx], [cy]). Units are canvas pixels; positive rotation is clockwise.
 */
data class Transform(
    val cx: Float,
    val cy: Float,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
) {
    /** Maps content pixels (0..width, 0..height) to canvas pixels. */
    fun matrix(contentWidth: Float, contentHeight: Float): Affine =
        Affine.translate(-contentWidth / 2f, -contentHeight / 2f)
            .then(Affine.scale(if (flipH) -scale else scale, if (flipV) -scale else scale))
            .then(Affine.rotate(rotation))
            .then(Affine.translate(cx, cy))

    /** Applies a pinch, twist and drag around [pivot], all in canvas pixels. */
    fun gesture(pivot: Vec2, pan: Vec2, zoom: Float, rotationDelta: Float): Transform {
        val newScale = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
        val applied = newScale / scale
        val offset = Affine.rotate(rotationDelta).map((cx - pivot.x) * applied, (cy - pivot.y) * applied)
        return copy(
            cx = pivot.x + offset.x + pan.x,
            cy = pivot.y + offset.y + pan.y,
            scale = newScale,
            rotation = normalizeDegrees(rotation + rotationDelta),
        )
    }

    companion object {
        const val MIN_SCALE = 0.01f
        const val MAX_SCALE = 50f
    }
}

/** Wraps an angle into (-180, 180]. */
fun normalizeDegrees(degrees: Float): Float {
    var d = degrees % 360f
    if (d > 180f) d -= 360f
    if (d <= -180f) d += 360f
    return d
}

/** Smallest scale at which a [w] x [h] rectangle turned by [degrees] still covers its old outline. */
fun coverScale(w: Float, h: Float, degrees: Float): Float {
    val r = Math.toRadians(abs(degrees).toDouble())
    val c = cos(r).toFloat()
    val s = sin(r).toFloat()
    return max(c + h / w * s, c + w / h * s)
}
