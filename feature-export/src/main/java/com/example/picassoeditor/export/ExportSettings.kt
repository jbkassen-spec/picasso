package com.example.picassoeditor.export

import com.example.picassoeditor.model.MAX_IMAGE_SIDE
import kotlin.math.max
import kotlin.math.roundToInt

enum class ExportFormat(val label: String, val mimeType: String, val extension: String, val hasQuality: Boolean) {
    Png("PNG", "image/png", "png", false),
    Jpeg("JPEG", "image/jpeg", "jpg", true),
    WebP("WebP", "image/webp", "webp", true),
}

/** [longSide] is null for the picture's own size and for a custom size. */
enum class ExportSize(val label: String, val longSide: Int?) {
    Original("Original", null), FullHd("1080p", 1920), UltraHd("4K", 3840), Custom("Custom", null),
}

data class ExportSettings(
    val format: ExportFormat = ExportFormat.Png,
    val quality: Int = 92,
    val size: ExportSize = ExportSize.Original,
    val customLongSide: Int = 2048,
) {
    /** Output size in pixels. Keeps the shape and never exceeds [maxSide]. */
    fun resolve(width: Int, height: Int, maxSide: Int = MAX_IMAGE_SIDE): Pair<Int, Int> {
        val longest = max(width, height)
        val wanted = when (size) {
            ExportSize.Original -> longest
            ExportSize.Custom -> customLongSide
            else -> size.longSide!!
        }.coerceIn(1, maxSide)
        if (wanted == longest) return width to height
        val scale = wanted.toFloat() / longest
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }
}
