package com.example.picassoeditor.render

import com.example.picassoeditor.model.Effects
import com.example.picassoeditor.model.Layer
import com.example.picassoeditor.model.Mask
import com.example.picassoeditor.model.Rect
import com.example.picassoeditor.model.TextSpec
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow

/** Supplies the textures for each layer. */
internal interface LayerTextures {
    fun image(source: BitmapSource): Texture

    /** [scale] is output pixels per text pixel. */
    fun text(spec: TextSpec, scale: Float): Texture
    fun mask(mask: Mask): Texture
    fun processed(layer: Layer, plain: Texture, crop: Rect, render: () -> Target): Target
    fun layerDone()
}

/** Highest scale up to [wanted] at which the text still fits in [maxSide] pixels. */
private fun textScale(spec: TextSpec, wanted: Float, maxSide: Int): Float {
    val (w, h) = TextRasterizer.measure(spec)
    return wanted.coerceAtMost((maxSide - 2) / max(w, h)).coerceAtLeast(0.01f)
}

/** Reduced-size textures that stay on the GPU while the layer is in use. */
internal class PreviewTextures(private val pool: TargetPool, private val maxSide: Int) : LayerTextures {
    private data class TextKey(val spec: TextSpec, val scale: Float)
    private class ProcessedEntry(val plain: Texture, val effects: Effects, val crop: Rect, val target: Target)

    private val images = HashMap<BitmapSource, Texture>()
    private val texts = HashMap<TextKey, Texture>()
    private val masks = HashMap<Mask, Texture>()
    private val processed = HashMap<Long, ProcessedEntry>()
    private val used = HashSet<Any>()

    override fun image(source: BitmapSource): Texture {
        used += source
        return images.getOrPut(source) {
            val small = source.bitmap.fitWithin(maxSide)
            try {
                Gl.upload(small)
            } finally {
                if (small !== source.bitmap) small.recycle()
            }
        }
    }

    override fun text(spec: TextSpec, scale: Float): Texture {
        // Whole powers of two avoid redrawing the text on every step of a pinch.
        val rounded = 2f.pow(ceil(log2(max(scale, 0.01f))))
        val key = TextKey(spec, textScale(spec, rounded, maxSide))
        used += key
        return texts.getOrPut(key) {
            val bitmap = TextRasterizer.draw(spec, key.scale)
            try {
                Gl.upload(bitmap)
            } finally {
                bitmap.recycle()
            }
        }
    }

    override fun mask(mask: Mask): Texture {
        used += mask
        val existing = masks[mask]
        val dirty = mask.takeDirty()
        if (existing != null) {
            if (dirty != null) Gl.update(existing, mask, dirty)
            return existing
        }
        return Gl.upload(mask).also { masks[mask] = it }
    }

    override fun processed(layer: Layer, plain: Texture, crop: Rect, render: () -> Target): Target {
        used += layer.id
        val old = processed[layer.id]
        if (old != null) {
            if (old.plain === plain && old.effects == layer.effects && old.crop == crop) return old.target
            processed.remove(layer.id)
            pool.give(old.target)
        }
        return render().also { processed[layer.id] = ProcessedEntry(plain, layer.effects, crop, it) }
    }

    override fun layerDone() = Unit

    /** Frees everything the frame did not use. */
    fun frameDone() {
        images.dropUnused { it.delete() }
        texts.dropUnused { it.delete() }
        masks.dropUnused { it.delete() }
        processed.dropUnused { it.target.delete() }
        used.clear()
    }

    private fun <K : Any, V> HashMap<K, V>.dropUnused(free: (V) -> Unit) {
        val entries = entries.iterator()
        while (entries.hasNext()) {
            val entry = entries.next()
            if (entry.key !in used) {
                free(entry.value)
                entries.remove()
            }
        }
    }
}

/** Full-size textures, freed as soon as their layer is drawn so that large exports fit in memory. */
internal class ExportTextures(private val pool: TargetPool, private val maxSide: Int) : LayerTextures {
    private val live = ArrayList<Texture>()
    private val targets = ArrayList<Target>()

    override fun image(source: BitmapSource): Texture {
        val fitted = source.bitmap.fitWithin(maxSide)
        try {
            return Gl.upload(fitted).also { live += it }
        } finally {
            if (fitted !== source.bitmap) fitted.recycle()
        }
    }

    override fun text(spec: TextSpec, scale: Float): Texture {
        val bitmap = TextRasterizer.draw(spec, textScale(spec, scale, maxSide))
        try {
            return Gl.upload(bitmap).also { live += it }
        } finally {
            bitmap.recycle()
        }
    }

    override fun mask(mask: Mask) = Gl.upload(mask).also { live += it }

    override fun processed(layer: Layer, plain: Texture, crop: Rect, render: () -> Target) =
        render().also { targets += it }

    override fun layerDone() {
        live.forEach { it.delete() }
        live.clear()
        targets.forEach { it.delete() }
        targets.clear()
    }
}
