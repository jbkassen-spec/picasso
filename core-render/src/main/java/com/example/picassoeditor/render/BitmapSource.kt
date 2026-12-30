package com.example.picassoeditor.render

import android.graphics.Bitmap
import com.example.picassoeditor.model.ImageSource
import kotlin.math.max
import kotlin.math.roundToInt

/** Image layer pixels. The bitmap must not change after this is created. */
class BitmapSource(val bitmap: Bitmap) : ImageSource {
    override val width get() = bitmap.width
    override val height get() = bitmap.height
    override val byteCount get() = bitmap.allocationByteCount.toLong()
}

/** Returns a copy no larger than [maxSide], or this bitmap if it already fits. */
fun Bitmap.fitWithin(maxSide: Int): Bitmap {
    val longest = max(width, height)
    if (longest <= maxSide) return this
    val targetW = max(1, (width * maxSide.toFloat() / longest).roundToInt())
    val targetH = max(1, (height * maxSide.toFloat() / longest).roundToInt())
    var current = this
    // Halving first keeps detail that a single large bilinear step would skip over.
    while (current.width >= targetW * 2 && current.height >= targetH * 2) {
        current = current.scaledTo(current.width / 2, current.height / 2, this)
    }
    return current.scaledTo(targetW, targetH, this)
}

private fun Bitmap.scaledTo(w: Int, h: Int, keep: Bitmap): Bitmap {
    val next = Bitmap.createScaledBitmap(this, w, h, true)
    if (next !== this && this !== keep) recycle()
    return next
}
