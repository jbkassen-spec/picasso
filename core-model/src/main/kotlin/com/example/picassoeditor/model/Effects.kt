package com.example.picassoeditor.model

/** Slider values. Everything runs from -1 to 1 with 0 as neutral, except where noted as 0 to 1. */
data class Adjustments(
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    /** 0 to 1. */
    val sharpness: Float = 0f,
    /** 0 to 1. */
    val fade: Float = 0f,
    val vignette: Float = 0f,
    /** 0 to 1. */
    val grain: Float = 0f,
)

/** Describes one adjustment slider, so the panel needs no code per slider. */
enum class AdjustmentKind(
    val label: String,
    val min: Float,
    val get: (Adjustments) -> Float,
    val set: (Adjustments, Float) -> Adjustments,
) {
    Exposure("Exposure", -1f, { it.exposure }, { a, v -> a.copy(exposure = v) }),
    Contrast("Contrast", -1f, { it.contrast }, { a, v -> a.copy(contrast = v) }),
    Saturation("Saturation", -1f, { it.saturation }, { a, v -> a.copy(saturation = v) }),
    Highlights("Highlights", -1f, { it.highlights }, { a, v -> a.copy(highlights = v) }),
    Shadows("Shadows", -1f, { it.shadows }, { a, v -> a.copy(shadows = v) }),
    Temperature("Temperature", -1f, { it.temperature }, { a, v -> a.copy(temperature = v) }),
    Tint("Tint", -1f, { it.tint }, { a, v -> a.copy(tint = v) }),
    Sharpness("Sharpness", 0f, { it.sharpness }, { a, v -> a.copy(sharpness = v) }),
    Fade("Fade", 0f, { it.fade }, { a, v -> a.copy(fade = v) }),
    Vignette("Vignette", -1f, { it.vignette }, { a, v -> a.copy(vignette = v) }),
    Grain("Grain", 0f, { it.grain }, { a, v -> a.copy(grain = v) }),
}

enum class BlurType(val label: String) { Gaussian("Gaussian"), Box("Box") }

/** [radius] is 0 to 1 and relative to the image size, so preview and export look alike. */
data class Blur(val type: BlurType = BlurType.Gaussian, val radius: Float = 0f, val intensity: Float = 1f) {
    val isActive get() = radius > 0f && intensity > 0f
}

data class Effects(
    val adjustments: Adjustments = Adjustments(),
    val filterId: String? = null,
    val filterIntensity: Float = 1f,
    val blur: Blur = Blur(),
) {
    val isNeutral
        get() = !blur.isActive && adjustments == Adjustments() && (filterId == null || filterIntensity <= 0f)
}
