package com.example.picassoeditor.model

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A layer mask in ARGB_8888 pixels. Alpha 255 shows the layer and 0 hides it. The colour channels
 * repeat the alpha, which makes the pixels valid premultiplied white.
 *
 * A mask is mutable, unlike the rest of the document, because copying it on every brush move would
 * be too slow. One worker thread writes; the render thread reads whatever [takeDirty] reports.
 */
class Mask(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height) { -1 }) {

    /** Grows on every change, so a renderer can tell whether its picture is out of date. */
    @Volatile
    var version = 0
        private set

    private var dirty: IntRect? = null

    fun alphaAt(x: Int, y: Int) = pixels[y * width + x] ushr 24

    /** Call after writing pixels, never before. */
    @Synchronized
    fun markDirty(area: IntRect) {
        dirty = dirty?.union(area) ?: area
        version++
    }

    /** Returns the area changed since the last call, or null. */
    @Synchronized
    fun takeDirty(): IntRect? = dirty.also { dirty = null }

    fun copy() = Mask(width, height, pixels.copyOf())

    fun invert() {
        for (i in pixels.indices) pixels[i] = pixels[i].inv()
        markDirty(IntRect(0, 0, width, height))
    }

    companion object {
        /** Masks are stored at up to this size and smoothly enlarged when drawn. */
        const val MAX_SIDE = 2048

        fun forContent(contentWidth: Float, contentHeight: Float): Mask {
            val scale = min(1f, MAX_SIDE / max(contentWidth, contentHeight))
            return Mask(
                max(1, (contentWidth * scale).roundToInt()),
                max(1, (contentHeight * scale).roundToInt()),
            )
        }

        fun pixel(alpha: Int) = alpha * 0x01010101
    }
}

data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    fun union(o: IntRect) =
        IntRect(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))
}

/** Before and after alpha for the tiles that one mask edit touched, compressed. */
class MaskPatch(private val mask: Mask, private val tiles: List<Tile>) {
    class Tile(val area: IntRect, val before: ByteArray, val after: ByteArray)

    val sizeBytes: Long = tiles.sumOf { (it.before.size + it.after.size).toLong() }

    fun undo() = tiles.forEach { write(it.area, it.before) }

    fun redo() = tiles.forEach { write(it.area, it.after) }

    private fun write(area: IntRect, packed: ByteArray) {
        val alpha = inflate(packed, area.width * area.height)
        var i = 0
        for (y in area.top until area.bottom) {
            for (x in area.left until area.right) {
                mask.pixels[y * mask.width + x] = Mask.pixel(alpha[i++].toInt() and 0xFF)
            }
        }
        mask.markDirty(area)
    }
}

/** Saves each tile the first time it is about to change, and builds the undo patch at the end. */
class MaskRecorder(private val mask: Mask) {
    class Saved(val area: IntRect, val before: ByteArray, val coverage: FloatArray)

    private val columns = (mask.width + TILE - 1) / TILE
    private val saved = LinkedHashMap<Int, Saved>()

    fun tile(tx: Int, ty: Int): Saved = saved.getOrPut(ty * columns + tx) {
        val area = IntRect(tx * TILE, ty * TILE, min(mask.width, (tx + 1) * TILE), min(mask.height, (ty + 1) * TILE))
        Saved(area, readAlpha(area), FloatArray(area.width * area.height))
    }

    fun finish(): MaskPatch? {
        val tiles = saved.values.mapNotNull { s ->
            val after = readAlpha(s.area)
            if (after.contentEquals(s.before)) null else MaskPatch.Tile(s.area, deflate(s.before), deflate(after))
        }
        return if (tiles.isEmpty()) null else MaskPatch(mask, tiles)
    }

    private fun readAlpha(area: IntRect): ByteArray {
        val out = ByteArray(area.width * area.height)
        var i = 0
        for (y in area.top until area.bottom) {
            for (x in area.left until area.right) out[i++] = (mask.pixels[y * mask.width + x] ushr 24).toByte()
        }
        return out
    }

    companion object {
        const val TILE = 256

        /** Sets the whole mask to one alpha value and returns the undo patch. */
        fun fill(mask: Mask, alpha: Int): MaskPatch? {
            val recorder = MaskRecorder(mask)
            for (ty in 0..(mask.height - 1) / TILE) for (tx in 0..(mask.width - 1) / TILE) recorder.tile(tx, ty)
            mask.pixels.fill(Mask.pixel(alpha))
            mask.markDirty(IntRect(0, 0, mask.width, mask.height))
            return recorder.finish()
        }
    }
}

enum class BrushMode { Erase, Restore }

/**
 * [size] is the diameter as a fraction of the screen's shorter side, so a brush looks the same at any zoom.
 * [opacity] limits what one stroke can do; [flow] is how much each dab adds towards that limit.
 */
data class Brush(
    val mode: BrushMode = BrushMode.Erase,
    val size: Float = 0.12f,
    val hardness: Float = 0.7f,
    val opacity: Float = 1f,
    val flow: Float = 1f,
)

/** One brush stroke. Points and [radius] are in mask pixels. */
class MaskStroke(private val mask: Mask, private val brush: Brush, radius: Float) {
    private val radius = max(0.75f, radius)
    private val solid = min(this.radius * brush.hardness, this.radius - 0.75f)
    private val recorder = MaskRecorder(mask)
    private var last: Vec2? = null
    private var untilNext = 0f

    fun moveTo(x: Float, y: Float) {
        val from = last
        last = Vec2(x, y)
        if (from == null) {
            dab(x, y)
            untilNext = spacing
            return
        }
        val length = hypot(x - from.x, y - from.y)
        var at = untilNext
        while (at <= length) {
            val t = at / length
            dab(from.x + (x - from.x) * t, from.y + (y - from.y) * t)
            at += spacing
        }
        untilNext = at - length
    }

    /** Ends the stroke. Returns null if it changed nothing. */
    fun finish(): MaskPatch? = recorder.finish()

    private val spacing get() = max(0.5f, radius * 0.2f)

    private fun dab(cx: Float, cy: Float) {
        val l = floor(cx - radius).toInt().coerceAtLeast(0)
        val t = floor(cy - radius).toInt().coerceAtLeast(0)
        val r = ceil(cx + radius).toInt().coerceAtMost(mask.width)
        val b = ceil(cy + radius).toInt().coerceAtMost(mask.height)
        if (l >= r || t >= b) return
        val target = if (brush.mode == BrushMode.Erase) 0f else 255f
        for (ty in t / MaskRecorder.TILE..(b - 1) / MaskRecorder.TILE) {
            for (tx in l / MaskRecorder.TILE..(r - 1) / MaskRecorder.TILE) {
                val tile = recorder.tile(tx, ty)
                val a = tile.area
                for (y in max(t, a.top) until min(b, a.bottom)) {
                    val dy = y + 0.5f - cy
                    for (x in max(l, a.left) until min(r, a.right)) {
                        val dx = x + 0.5f - cx
                        val strength = falloff(dx * dx + dy * dy) * brush.flow
                        if (strength <= 0f) continue
                        val i = (y - a.top) * a.width + (x - a.left)
                        val coverage = tile.coverage[i] + (1f - tile.coverage[i]) * strength
                        tile.coverage[i] = coverage
                        val before = (tile.before[i].toInt() and 0xFF).toFloat()
                        val alpha = before + (target - before) * coverage * brush.opacity
                        mask.pixels[y * mask.width + x] = Mask.pixel(alpha.roundToInt())
                    }
                }
            }
        }
        mask.markDirty(IntRect(l, t, r, b))
    }

    private fun falloff(distanceSquared: Float): Float {
        if (distanceSquared >= radius * radius) return 0f
        if (solid > 0f && distanceSquared <= solid * solid) return 1f
        val edge = max(0f, solid)
        val t = (radius - kotlin.math.sqrt(distanceSquared)) / (radius - edge)
        return (t * t * (3f - 2f * t)).coerceIn(0f, 1f)
    }
}

private fun deflate(data: ByteArray): ByteArray {
    val deflater = Deflater(Deflater.BEST_SPEED)
    try {
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        return out.toByteArray()
    } finally {
        deflater.end()
    }
}

private fun inflate(data: ByteArray, size: Int): ByteArray {
    val inflater = Inflater()
    try {
        inflater.setInput(data)
        val out = ByteArray(size)
        var at = 0
        while (at < size) {
            val n = inflater.inflate(out, at, size - at)
            check(n > 0) { "Mask history is damaged" }
            at += n
        }
        return out
    } finally {
        inflater.end()
    }
}
