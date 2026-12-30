package com.example.picassoeditor.model

enum class FilterCategory(val label: String) {
    Basic("Basic"), BlackWhite("B&W"), Vintage("Vintage"), Warm("Warm"), Cool("Cool"),
    Film("Film"), Portrait("Portrait"), Landscape("Landscape"), Artistic("Artistic"),
}

/**
 * The colour recipe of a filter, applied by effects.frag in this order: matrix, gamma, contrast,
 * shadow and highlight tint, fade, posterize, vignette, grain.
 */
class FilterLook(
    /** Row-major 3x3 RGB matrix. */
    val matrix: FloatArray = ColorMatrices.identity,
    /** Above 1 brightens the midtones. */
    val gamma: Float = 1f,
    val contrast: Float = 0f,
    val shadowTint: FloatArray = NONE,
    val highlightTint: FloatArray = NONE,
    val fade: Float = 0f,
    /** Number of tones per channel; 0 is off. */
    val posterize: Float = 0f,
    val vignette: Float = 0f,
    val grain: Float = 0f,
) {
    private companion object {
        val NONE = floatArrayOf(0f, 0f, 0f)
    }
}

class FilterPreset(val id: String, val name: String, val category: FilterCategory, val look: FilterLook)

object ColorMatrices {
    val identity = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    fun saturation(s: Float): FloatArray {
        val r = 0.2126f * (1 - s)
        val g = 0.7152f * (1 - s)
        val b = 0.0722f * (1 - s)
        return floatArrayOf(r + s, g, b, r, g + s, b, r, g, b + s)
    }

    /** Grey made from the given share of each channel. */
    fun mono(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b, r, g, b, r, g, b)

    fun gain(r: Float, g: Float, b: Float) = floatArrayOf(r, 0f, 0f, 0f, g, 0f, 0f, 0f, b)

    /** Applies [first], then [second]. */
    fun chain(first: FloatArray, second: FloatArray) = FloatArray(9) { i ->
        val row = i / 3
        val col = i % 3
        (0..2).sumOf { (second[row * 3 + it] * first[it * 3 + col]).toDouble() }.toFloat()
    }

    fun mix(a: FloatArray, b: FloatArray, amount: Float) = FloatArray(9) { a[it] + (b[it] - a[it]) * amount }

    val sepia = floatArrayOf(0.393f, 0.769f, 0.189f, 0.349f, 0.686f, 0.168f, 0.272f, 0.534f, 0.131f)
}

object Filters {
    private fun rgb(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b)
    private fun sat(s: Float) = ColorMatrices.saturation(s)
    private fun satGain(s: Float, r: Float, g: Float, b: Float) =
        ColorMatrices.chain(ColorMatrices.saturation(s), ColorMatrices.gain(r, g, b))

    private fun MutableList<FilterPreset>.add(id: String, name: String, category: FilterCategory, look: FilterLook) {
        add(FilterPreset(id, name, category, look))
    }

    val all: List<FilterPreset> = buildList {
        with(FilterCategory.Basic) {
            add("vivid", "Vivid", this, FilterLook(sat(1.35f), contrast = 0.12f))
            add("punch", "Punch", this, FilterLook(sat(1.15f), contrast = 0.3f))
            add("soft", "Soft", this, FilterLook(sat(0.92f), gamma = 1.12f, contrast = -0.12f))
            add("bright", "Bright", this, FilterLook(sat(1.05f), gamma = 1.3f))
        }
        with(FilterCategory.BlackWhite) {
            add("mono", "Mono", this, FilterLook(ColorMatrices.mono(0.2126f, 0.7152f, 0.0722f)))
            add("noir", "Noir", this, FilterLook(ColorMatrices.mono(0.4f, 0.5f, 0.1f), 0.88f, 0.45f, vignette = 0.45f))
            add("silver", "Silver", this, FilterLook(ColorMatrices.mono(0.3f, 0.5f, 0.2f), 1.18f, 0.08f, rgb(0f, 0.01f, 0.03f)))
            add("ink", "Ink", this, FilterLook(ColorMatrices.mono(0.6f, 0.4f, 0f), 1f, 0.75f, grain = 0.15f))
        }
        with(FilterCategory.Vintage) {
            add("sepia", "Sepia", this, FilterLook(ColorMatrices.sepia, contrast = -0.05f, vignette = 0.2f))
            add("faded", "Faded", this, FilterLook(sat(0.7f), 1.05f, -0.1f, rgb(0.05f, 0.02f, 0.05f), rgb(0.04f, 0.02f, -0.06f), fade = 0.55f))
            add("postcard", "Postcard", this, FilterLook(satGain(0.85f, 1.08f, 1f, 0.84f), contrast = 0.05f, fade = 0.35f, vignette = 0.25f, grain = 0.12f))
            add("attic", "Attic", this, FilterLook(ColorMatrices.mix(ColorMatrices.identity, ColorMatrices.sepia, 0.5f), 0.95f, 0.1f, fade = 0.3f, vignette = 0.4f, grain = 0.25f))
        }
        with(FilterCategory.Warm) {
            add("golden", "Golden", this, FilterLook(satGain(1.1f, 1.12f, 1.02f, 0.82f), 1.05f, highlightTint = rgb(0.05f, 0.03f, -0.04f)))
            add("amber", "Amber", this, FilterLook(satGain(0.95f, 1.18f, 0.98f, 0.7f), contrast = 0.08f))
            add("sunset", "Sunset", this, FilterLook(satGain(1.2f, 1.15f, 0.94f, 0.92f), contrast = 0.08f, shadowTint = rgb(0.06f, -0.01f, 0.05f), highlightTint = rgb(0.06f, 0.01f, -0.06f)))
            add("honey", "Honey", this, FilterLook(satGain(0.9f, 1.08f, 1.02f, 0.86f), 1.15f, -0.06f, fade = 0.15f))
        }
        with(FilterCategory.Cool) {
            add("arctic", "Arctic", this, FilterLook(satGain(0.85f, 0.9f, 1.01f, 1.15f), 1.1f))
            add("harbour", "Harbour", this, FilterLook(satGain(0.9f, 0.88f, 1f, 1.08f), contrast = 0.12f, shadowTint = rgb(-0.02f, 0.02f, 0.06f)))
            add("moonlit", "Moonlit", this, FilterLook(satGain(0.6f, 0.82f, 0.94f, 1.2f), 0.85f, 0.1f, vignette = 0.3f))
            add("mint", "Mint", this, FilterLook(satGain(0.95f, 0.93f, 1.07f, 1.02f), 1.12f, -0.05f, fade = 0.12f))
        }
        with(FilterCategory.Film) {
            add("tealorange", "Teal & Orange", this, FilterLook(sat(1.08f), contrast = 0.15f, shadowTint = rgb(-0.06f, 0.02f, 0.07f), highlightTint = rgb(0.08f, 0.02f, -0.07f)))
            add("matinee", "Matinee", this, FilterLook(satGain(0.88f, 1.05f, 1f, 0.94f), contrast = 0.18f, fade = 0.25f, grain = 0.18f))
            add("slide", "Slide", this, FilterLook(sat(1.3f), 0.95f, 0.22f, shadowTint = rgb(0f, 0f, 0.03f)))
            add("greenroom", "Green Room", this, FilterLook(satGain(0.85f, 0.96f, 1.05f, 0.92f), contrast = 0.1f, shadowTint = rgb(-0.02f, 0.04f, 0f), fade = 0.15f, grain = 0.12f))
        }
        with(FilterCategory.Portrait) {
            add("glow", "Glow", this, FilterLook(satGain(0.96f, 1.04f, 1.01f, 0.97f), 1.2f, -0.1f))
            add("porcelain", "Porcelain", this, FilterLook(satGain(0.8f, 1.02f, 1f, 1.02f), 1.28f, -0.05f))
            add("blush", "Blush", this, FilterLook(satGain(1f, 1.07f, 0.98f, 1f), 1.12f, highlightTint = rgb(0.03f, 0f, 0.01f)))
            add("studio", "Studio", this, FilterLook(sat(0.95f), 1.06f, 0.14f, vignette = 0.25f))
        }
        with(FilterCategory.Landscape) {
            add("meadow", "Meadow", this, FilterLook(satGain(1.25f, 0.98f, 1.06f, 0.95f), 1.05f, 0.1f))
            add("bigsky", "Big Sky", this, FilterLook(satGain(1.2f, 0.95f, 1f, 1.1f), contrast = 0.12f))
            add("canyon", "Canyon", this, FilterLook(satGain(1.2f, 1.12f, 1f, 0.9f), contrast = 0.18f))
            add("mist", "Mist", this, FilterLook(satGain(0.75f, 0.98f, 1.01f, 1.05f), 1.15f, -0.2f, fade = 0.3f))
        }
        with(FilterCategory.Artistic) {
            add("poster", "Poster", this, FilterLook(sat(1.3f), contrast = 0.15f, posterize = 5f))
            add("blueperiod", "Blue Period", this, FilterLook(ColorMatrices.mix(sat(0.35f), ColorMatrices.mono(0.3f, 0.6f, 0.1f), 0.4f), 1f, 0.1f, rgb(-0.03f, 0.03f, 0.2f), rgb(-0.12f, -0.03f, 0.08f)))
            add("roseperiod", "Rose Period", this, FilterLook(satGain(0.65f, 1.1f, 0.95f, 0.93f), 1.08f, shadowTint = rgb(0.1f, 0.01f, 0.04f), highlightTint = rgb(0.05f, -0.01f, -0.03f)))
            add("infrared", "Infrared", this, FilterLook(floatArrayOf(-0.3f, 1.5f, -0.2f, 0.4f, 0.4f, 0.2f, 0.5f, 0.1f, 0.4f), contrast = 0.12f))
        }
    }

    private val byId = all.associateBy { it.id }

    fun find(id: String?): FilterPreset? = byId[id]
}
