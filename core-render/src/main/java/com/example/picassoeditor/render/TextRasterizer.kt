package com.example.picassoeditor.render

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.picassoeditor.model.TextAlignment
import com.example.picassoeditor.model.TextSpec
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Draws text layers with the Android canvas; the GPU then treats the result as an image. */
object TextRasterizer {

    /** Font families that ship with Android. A phone that lacks one falls back to its default font. */
    val systemFonts = listOf(
        "sans-serif" to "Sans", "sans-serif-light" to "Light", "sans-serif-medium" to "Medium",
        "sans-serif-black" to "Black", "sans-serif-condensed" to "Condensed",
        "sans-serif-smallcaps" to "Small caps", "serif" to "Serif", "monospace" to "Mono",
        "serif-monospace" to "Typewriter", "casual" to "Casual", "cursive" to "Cursive",
    )

    /** Size of the drawn text in canvas pixels, including room for its stroke, shadow and background. */
    fun measure(spec: TextSpec): Pair<Float, Float> = with(Plan(spec, 1f)) { width to height }

    fun draw(spec: TextSpec, scale: Float): Bitmap {
        val plan = Plan(spec, scale)
        val bitmap = Bitmap.createBitmap(
            max(1, ceil(plan.width).toInt()), max(1, ceil(plan.height).toInt()), Bitmap.Config.ARGB_8888,
        )
        plan.draw(Canvas(bitmap))
        return bitmap
    }

    fun typeface(spec: TextSpec): Typeface {
        val style = when {
            spec.bold && spec.italic -> Typeface.BOLD_ITALIC
            spec.bold -> Typeface.BOLD
            spec.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        return Typeface.create(spec.fontFamily, style)
    }

    private class Plan(private val spec: TextSpec, scale: Float) {
        private val size = spec.size * scale
        private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            textSize = size
            typeface = typeface(spec)
            letterSpacing = spec.letterSpacing
        }
        private val stroke = spec.strokeWidth * size
        private val shadowBlur = if (spec.shadowOpacity > 0f) spec.shadowBlur * size else 0f
        private val shadowOffset = if (spec.shadowOpacity > 0f) spec.shadowOffset * size else 0f

        // The same padding on every side keeps the text in place when an effect is switched on.
        private val padding = stroke / 2f + max(size * 0.25f, shadowBlur * 2f + shadowOffset)
        private val text = spec.text.ifEmpty { " " }

        // Lines break only where the user pressed Enter.
        private val textWidth = ceil(text.lines().maxOf { Layout.getDesiredWidth(it, paint) }) + 1f
        private val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, textWidth.toInt())
            .setAlignment(
                when (spec.align) {
                    TextAlignment.Left -> Layout.Alignment.ALIGN_NORMAL
                    TextAlignment.Center -> Layout.Alignment.ALIGN_CENTER
                    TextAlignment.Right -> Layout.Alignment.ALIGN_OPPOSITE
                },
            )
            .setLineSpacing(0f, spec.lineSpacing)
            .setIncludePad(true)
            .build()

        val width = textWidth + padding * 2f
        val height = layout.height + padding * 2f

        fun draw(canvas: Canvas) {
            if (spec.backgroundOpacity > 0f) {
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withOpacity(spec.backgroundColor, spec.backgroundOpacity)
                }
                val inset = padding - size * 0.2f
                canvas.drawRoundRect(
                    inset, inset, width - inset, height - inset, size * 0.15f, size * 0.15f, fill,
                )
            }
            canvas.translate(padding, padding)
            if (spec.shadowOpacity > 0f) {
                canvas.save()
                canvas.translate(shadowOffset, shadowOffset)
                if (shadowBlur > 0.5f) paint.maskFilter = BlurMaskFilter(shadowBlur, BlurMaskFilter.Blur.NORMAL)
                pass(canvas, withOpacity(spec.shadowColor, spec.shadowOpacity), outline = stroke > 0f)
                paint.maskFilter = null
                canvas.restore()
            }
            if (stroke > 0f) pass(canvas, spec.strokeColor, outline = true)
            pass(canvas, spec.color, outline = false)
        }

        private fun pass(canvas: Canvas, color: Int, outline: Boolean) {
            paint.color = color
            paint.style = if (outline) Paint.Style.FILL_AND_STROKE else Paint.Style.FILL
            paint.strokeWidth = stroke
            paint.strokeJoin = Paint.Join.ROUND
            layout.draw(canvas)
        }

        private fun withOpacity(color: Int, opacity: Float) =
            Color.argb((Color.alpha(color) * opacity).roundToInt(), Color.red(color), Color.green(color), Color.blue(color))
    }
}
