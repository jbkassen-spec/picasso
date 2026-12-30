package com.example.picassoeditor.render

import android.content.res.AssetManager
import android.opengl.GLES30.*
import com.example.picassoeditor.model.Affine
import com.example.picassoeditor.model.BlurType
import com.example.picassoeditor.model.Document
import com.example.picassoeditor.model.Effects
import com.example.picassoeditor.model.FilterLook
import com.example.picassoeditor.model.Filters
import com.example.picassoeditor.model.Layer
import com.example.picassoeditor.model.LayerContent
import com.example.picassoeditor.model.Rect
import kotlin.math.max

internal class Programs(assets: AssetManager) {
    val copy = Program(assets, "copy.frag")
    val blur = Program(assets, "blur.frag")
    val effects = Program(assets, "effects.frag")
    val composite = Program(assets, "composite.frag")
    val present = Program(assets, "present.frag")
}

/**
 * Turns a document into one texture, bottom layer first. The same code draws the preview and the
 * export; only the size and the [LayerTextures] differ.
 */
internal class Compositor(private val programs: Programs, private val pool: TargetPool) {

    /** The caller owns the result and returns it to the pool. */
    fun render(doc: Document, width: Int, height: Int, textures: LayerTextures): Target {
        glDisable(GL_BLEND)
        var picture = pool.take(width, height)
        glBindFramebuffer(GL_FRAMEBUFFER, picture.framebuffer)
        glClearColor(0f, 0f, 0f, 0f)
        glClear(GL_COLOR_BUFFER_BIT)

        val pixelsPerCanvasPixel = width.toFloat() / doc.width
        for (layer in doc.layers) {
            if (!layer.visible || layer.opacity <= 0f) continue
            if (layer.isAdjustment && layer.effects.isNeutral) continue
            val next = pool.take(width, height)
            drawLayer(doc, layer, picture, next, pixelsPerCanvasPixel, textures)
            pool.give(picture)
            picture = next
            textures.layerDone()
        }
        Gl.check("render")
        return picture
    }

    private fun drawLayer(
        doc: Document, layer: Layer, backdrop: Target, out: Target, scale: Float, textures: LayerTextures,
    ) {
        var temporary: Target? = null
        val texture: Texture
        val crop: Rect
        when (val content = layer.content) {
            is LayerContent.Adjustment -> {
                crop = Rect.Unit
                temporary = applyEffects(backdrop.texture, layer.effects, crop)
                texture = temporary.texture
            }
            is LayerContent.Image -> {
                crop = content.crop
                val plain = textures.image(content.source as BitmapSource)
                texture = withEffects(layer, plain, crop, textures)
            }
            is LayerContent.Text -> {
                crop = Rect.Unit
                val plain = textures.text(content.spec, layer.transform.scale * scale)
                texture = withEffects(layer, plain, crop, textures)
            }
        }
        val mask = layer.mask?.let { textures.mask(it) }
        val content = layer.content
        val toLayer = Affine.scale(doc.width.toFloat(), doc.height.toFloat())
            .then(layer.matrix().inverse())
            .then(Affine.scale(1f / content.width, 1f / content.height))
        programs.composite.draw(out) {
            set("uBackdrop", backdrop.texture)
            set("uLayer", texture)
            // The sampler needs a valid texture even when the shader ignores it.
            set("uMask", mask ?: backdrop.texture)
            set("uHasMask", mask != null)
            set("uAdjustment", layer.isAdjustment)
            set("uToLayer", toLayer)
            set("uCrop", crop.left, crop.top, crop.width, crop.height)
            set("uOpacity", layer.opacity)
            set("uBlend", layer.blendMode.ordinal)
        }
        temporary?.let(pool::give)
    }

    private fun withEffects(layer: Layer, plain: Texture, crop: Rect, textures: LayerTextures): Texture =
        if (layer.effects.isNeutral) plain
        else textures.processed(layer, plain, crop) { applyEffects(plain, layer.effects, crop) }.texture

    fun applyEffects(source: Texture, effects: Effects, crop: Rect): Target {
        val blurred = if (effects.blur.isActive) blur(source, effects) else null
        val out = pool.take(source.width, source.height)
        val a = effects.adjustments
        val filter = Filters.find(effects.filterId)
        val look = filter?.look ?: FilterLook()
        val longest = max(source.width, source.height).toFloat()
        programs.effects.draw(out) {
            set("uSharp", source)
            set("uBlurred", blurred?.texture ?: source)
            set("uBlurMix", if (blurred != null) effects.blur.intensity else 0f)
            set("uCrop", crop.left, crop.top, crop.width, crop.height)
            val sharpen = max(1f, longest / DETAIL_CELLS)
            set("uSharpenStep", sharpen / source.width, sharpen / source.height)
            set("uGrainCells", DETAIL_CELLS * source.width / longest, DETAIL_CELLS * source.height / longest)
            set("uExposure", a.exposure)
            set("uContrast", a.contrast)
            set("uSaturation", a.saturation)
            set("uHighlights", a.highlights)
            set("uShadows", a.shadows)
            set("uTemperature", a.temperature)
            set("uTint", a.tint)
            set("uSharpness", a.sharpness)
            set("uFade", a.fade)
            set("uVignette", a.vignette)
            set("uGrain", a.grain)
            set("uFilterMix", if (filter != null) effects.filterIntensity else 0f)
            setRowMajor("uFilterMatrix", look.matrix)
            set("uFilterShadowTint", look.shadowTint)
            set("uFilterHighlightTint", look.highlightTint)
            set("uFilterGamma", look.gamma)
            set("uFilterContrast", look.contrast)
            set("uFilterFade", look.fade)
            set("uFilterPosterize", look.posterize)
            set("uFilterVignette", look.vignette)
            set("uFilterGrain", look.grain)
        }
        blurred?.let(pool::give)
        return out
    }

    /**
     * Shrinks the image until the blur is only a few pixels wide, blurs it there, and lets the
     * sampler enlarge it again. Cost therefore hardly depends on the radius.
     */
    private fun blur(source: Texture, effects: Effects): Target {
        val box = effects.blur.type == BlurType.Box
        // Squaring gives fine control at the low end of the slider.
        val strength = effects.blur.radius * effects.blur.radius
        var size = strength * max(source.width, source.height) * (if (box) MAX_BOX else MAX_SIGMA)
        var current: Target? = null
        var texture = source
        while (size > LARGEST_KERNEL && texture.width > 2 && texture.height > 2) {
            val half = pool.take((texture.width + 1) / 2, (texture.height + 1) / 2)
            val from = texture
            programs.copy.draw(half) { set("uTexture", from) }
            current?.let(pool::give)
            current = half
            texture = half.texture
            size /= 2f
        }
        size = max(size, 0.05f)
        val across = pool.take(texture.width, texture.height)
        val from = texture
        programs.blur.draw(across) {
            set("uTexture", from)
            set("uStep", 1f / from.width, 0f)
            set("uSize", size)
            set("uBox", box)
        }
        val out = current ?: pool.take(texture.width, texture.height)
        programs.blur.draw(out) {
            set("uTexture", across.texture)
            set("uStep", 0f, 1f / from.height)
            set("uSize", size)
            set("uBox", box)
        }
        pool.give(across)
        return out
    }

    private companion object {
        /** Grain and sharpening work on a grid this many cells long, whatever the resolution. */
        const val DETAIL_CELLS = 1600f
        const val MAX_SIGMA = 0.05f
        const val MAX_BOX = 0.09f
        const val LARGEST_KERNEL = 5f
    }
}
