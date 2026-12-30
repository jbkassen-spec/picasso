package com.example.picassoeditor.model

import java.util.concurrent.atomic.AtomicLong

/** Largest canvas, import and export side in pixels. */
const val MAX_IMAGE_SIDE = 5000

/** Pixels for an image layer. The render module supplies the bitmap-backed implementation. */
interface ImageSource {
    val width: Int
    val height: Int
    val byteCount: Long
}

enum class BlendMode(val label: String) {
    // The shader switches on the ordinal, so keep the order in step with composite.frag.
    Normal("Normal"), Multiply("Multiply"), Screen("Screen"), Overlay("Overlay"),
    Darken("Darken"), Lighten("Lighten"), Add("Add"), SoftLight("Soft light"),
}

enum class TextAlignment { Left, Center, Right }

/** Styling for a text layer. Lengths are canvas pixels at layer scale 1; colours are ARGB. */
data class TextSpec(
    val text: String,
    val fontFamily: String = "sans-serif",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val size: Float = 96f,
    val color: Int = 0xFFFFFFFF.toInt(),
    val align: TextAlignment = TextAlignment.Center,
    /** Line height multiplier. */
    val lineSpacing: Float = 1f,
    /** Extra space between letters, in ems. */
    val letterSpacing: Float = 0f,
    /** Stroke width as a fraction of [size]; 0 turns the stroke off. */
    val strokeWidth: Float = 0f,
    val strokeColor: Int = 0xFF000000.toInt(),
    /** Shadow blur as a fraction of [size]. */
    val shadowBlur: Float = 0.08f,
    /** Shadow offset, down and right, as a fraction of [size]. */
    val shadowOffset: Float = 0.05f,
    /** 0 turns the shadow off. */
    val shadowOpacity: Float = 0f,
    val shadowColor: Int = 0xFF000000.toInt(),
    /** 0 turns the background off. */
    val backgroundOpacity: Float = 0f,
    val backgroundColor: Int = 0xFF000000.toInt(),
)

sealed interface LayerContent {
    val width: Float
    val height: Float

    /** [crop] is the visible part of [source], in 0..1 coordinates. */
    data class Image(val source: ImageSource, val crop: Rect = Rect.Unit) : LayerContent {
        override val width get() = source.width * crop.width
        override val height get() = source.height * crop.height
    }

    /** [width] and [height] are the measured size of the drawn text. */
    data class Text(val spec: TextSpec, override val width: Float, override val height: Float) : LayerContent

    /**
     * Applies the layer's effects to everything below it. The size and transform only place the
     * mask, so that it stays on its subject when the canvas is cropped or rotated.
     */
    data class Adjustment(override val width: Float, override val height: Float) : LayerContent
}

data class Layer(
    val name: String,
    val content: LayerContent,
    val transform: Transform,
    val id: Long = nextId(),
    val opacity: Float = 1f,
    val blendMode: BlendMode = BlendMode.Normal,
    val mask: Mask? = null,
    val effects: Effects = Effects(),
    val visible: Boolean = true,
    /** A locked layer cannot be moved, edited or deleted. */
    val locked: Boolean = false,
    /** Dragging over the background moves the view instead of the layer. */
    val isBackground: Boolean = false,
) {
    val isAdjustment get() = content is LayerContent.Adjustment
    val isMovable get() = !locked && !isBackground && !isAdjustment

    /** Content pixels to canvas pixels. */
    fun matrix(): Affine = transform.matrix(content.width, content.height)

    fun contains(canvasPoint: Vec2): Boolean {
        val p = matrix().inverse().map(canvasPoint)
        return p.x in 0f..content.width && p.y in 0f..content.height
    }

    /** Canvas pixels to mask pixels. A mask covers the whole image, including any cropped part. */
    fun canvasToMask(maskWidth: Int, maskHeight: Int): Affine {
        val crop = (content as? LayerContent.Image)?.crop ?: Rect.Unit
        return matrix().inverse()
            .then(Affine.scale(crop.width / content.width, crop.height / content.height))
            .then(Affine.translate(crop.left, crop.top))
            .then(Affine.scale(maskWidth.toFloat(), maskHeight.toFloat()))
    }

    /** A new all-visible mask of the right shape for this layer. */
    fun newMask(): Mask {
        val image = (content as? LayerContent.Image)?.source
        return Mask.forContent(image?.width?.toFloat() ?: content.width, image?.height?.toFloat() ?: content.height)
    }

    companion object {
        private val ids = AtomicLong(1)
        fun nextId() = ids.getAndIncrement()
    }
}

/** An immutable picture: a canvas size and its layers, bottom first. */
data class Document(val width: Int, val height: Int, val layers: List<Layer>) {

    fun layer(id: Long?): Layer? = layers.firstOrNull { it.id == id }

    fun update(id: Long, change: (Layer) -> Layer) =
        copy(layers = layers.map { if (it.id == id) change(it) else it })

    fun add(layer: Layer) = copy(layers = layers + layer)

    fun remove(id: Long) = copy(layers = layers.filterNot { it.id == id })

    /** Moves a layer up (+1) or down (-1) the stack, stopping at the ends. */
    fun move(id: Long, by: Int): Document {
        val from = layers.indexOfFirst { it.id == id }
        if (from < 0) return this
        val to = (from + by).coerceIn(layers.indices)
        if (to == from) return this
        return copy(layers = layers.toMutableList().apply { add(to, removeAt(from)) })
    }

    /** Copies a layer and places the copy directly above it. The copy gets its own mask. */
    fun duplicate(id: Long, newId: Long = Layer.nextId()): Document {
        val index = layers.indexOfFirst { it.id == id }
        if (index < 0) return this
        val original = layers[index]
        val shift = if (original.isAdjustment) 0f else minOf(width, height) * 0.04f
        val copy = original.copy(
            id = newId,
            name = original.name + " copy",
            mask = original.mask?.copy(),
            isBackground = false,
            locked = false,
            transform = original.transform.copy(cx = original.transform.cx + shift, cy = original.transform.cy + shift),
        )
        return copy(layers = layers.toMutableList().apply { add(index + 1, copy) })
    }

    /** Topmost visible layer under a canvas point that a tap may select. */
    fun hitTest(point: Vec2): Layer? =
        layers.lastOrNull { it.visible && !it.isBackground && !it.isAdjustment && it.contains(point) }

    /** The bottom layer without edits, for the before/after comparison. */
    fun before(): Document {
        val base = layers.firstOrNull() ?: return this
        return copy(
            layers = listOf(
                base.copy(effects = Effects(), mask = null, opacity = 1f, visible = true, blendMode = BlendMode.Normal),
            ),
        )
    }

    companion object {
        /** A document the size of [source], with the image as its background. */
        fun fromImage(source: ImageSource) = Document(
            source.width, source.height,
            listOf(
                Layer(
                    name = "Background",
                    content = LayerContent.Image(source),
                    transform = Transform(source.width / 2f, source.height / 2f),
                    isBackground = true,
                ),
            ),
        )
    }
}
