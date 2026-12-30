package com.example.picassoeditor.render

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.picassoeditor.model.Adjustments
import com.example.picassoeditor.model.BlendMode
import com.example.picassoeditor.model.Blur
import com.example.picassoeditor.model.BlurType
import com.example.picassoeditor.model.Brush
import com.example.picassoeditor.model.CanvasOps
import com.example.picassoeditor.model.Document
import com.example.picassoeditor.model.Effects
import com.example.picassoeditor.model.Filters
import com.example.picassoeditor.model.Layer
import com.example.picassoeditor.model.LayerContent
import com.example.picassoeditor.model.MaskStroke
import com.example.picassoeditor.model.Rect
import com.example.picassoeditor.model.TextSpec
import com.example.picassoeditor.model.Transform
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Renders real documents on the GPU and checks the pixels. */
@RunWith(AndroidJUnit4::class)
class RenderEngineTest {
    private val engine = RenderEngine(InstrumentationRegistry.getInstrumentation().targetContext)

    @After fun release() = engine.release()

    private fun solid(w: Int, h: Int, color: Int) =
        BitmapSource(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) })

    /** Red, green / blue, white quarters. */
    private fun quarters(w: Int, h: Int) = BitmapSource(
        Bitmap.createBitmap(
            IntArray(w * h) {
                val right = it % w >= w / 2
                val bottom = it / w >= h / 2
                if (bottom) (if (right) Color.WHITE else Color.BLUE) else (if (right) Color.GREEN else Color.RED)
            },
            w, h, Bitmap.Config.ARGB_8888,
        ),
    )

    private fun render(doc: Document, w: Int = doc.width, h: Int = doc.height) =
        runBlocking { engine.renderBitmap(doc, w, h) }

    private fun assertColor(expected: Int, actual: Int, tolerance: Int = 3, message: String = "") {
        val ok = listOf<(Int) -> Int>(Color::alpha, Color::red, Color::green, Color::blue)
            .all { abs(it(expected) - it(actual)) <= tolerance }
        assertTrue("$message expected ${Integer.toHexString(expected)} but was ${Integer.toHexString(actual)}", ok)
    }

    private fun Document.edit(change: (Layer) -> Layer) = update(layers.last().id, change)

    @Test fun plainImageComesOutUnchangedAndUpright() {
        val out = render(Document.fromImage(quarters(64, 48)))
        assertColor(Color.RED, out.getPixel(0, 0), 0)
        assertColor(Color.GREEN, out.getPixel(63, 0), 0)
        assertColor(Color.BLUE, out.getPixel(0, 47), 0)
        assertColor(Color.WHITE, out.getPixel(63, 47), 0)
    }

    @Test fun heightThatIsNotAMultipleOfTheReadBandIsComplete() {
        val out = render(Document.fromImage(quarters(40, 700)))
        assertColor(Color.RED, out.getPixel(5, 340), 0)
        assertColor(Color.BLUE, out.getPixel(5, 360), 0)
        assertColor(Color.WHITE, out.getPixel(35, 699), 0)
    }

    @Test fun rotateFlipAndCropMovePixelsTheRightWay() {
        val doc = Document.fromImage(quarters(64, 48))
        val turned = render(CanvasOps.rotateClockwise(doc))
        assertEquals(48, turned.width)
        assertColor(Color.BLUE, turned.getPixel(3, 3))
        assertColor(Color.RED, turned.getPixel(44, 3))
        assertColor(Color.GREEN, render(CanvasOps.flipHorizontal(doc)).getPixel(3, 3))
        assertColor(Color.BLUE, render(CanvasOps.flipVertical(doc)).getPixel(3, 3))
        assertColor(Color.WHITE, render(CanvasOps.crop(doc, Rect(33f, 25f, 63f, 47f))).getPixel(1, 1))
    }

    @Test fun croppedLayerShowsOnlyItsPart() {
        val doc = Document(100, 100, listOf(Layer("a", LayerContent.Image(quarters(80, 80)), Transform(50f, 50f))))
            .edit { CanvasOps.cropLayer(it, Rect(40f, 0f, 80f, 40f)) }
        val out = render(doc)
        assertColor(Color.GREEN, out.getPixel(60, 20))
        assertColor(Color.TRANSPARENT, out.getPixel(40, 20))
        assertColor(Color.TRANSPARENT, out.getPixel(60, 60))
    }

    @Test fun blendModesMatchTheirFormulas() {
        val base = Color.rgb(200, 100, 50)
        val top = Color.rgb(100, 200, 25)
        val expected = mapOf(
            BlendMode.Normal to top,
            BlendMode.Multiply to Color.rgb(78, 78, 5),
            BlendMode.Screen to Color.rgb(222, 222, 70),
            BlendMode.Overlay to Color.rgb(188, 157, 10),
            BlendMode.Darken to Color.rgb(100, 100, 25),
            BlendMode.Lighten to Color.rgb(200, 200, 50),
            BlendMode.Add to Color.rgb(255, 255, 75),
        )
        for ((mode, color) in expected) {
            val doc = Document.fromImage(solid(8, 8, base))
                .add(Layer("top", LayerContent.Image(solid(8, 8, top)), Transform(4f, 4f), blendMode = mode))
            assertColor(color, render(doc).getPixel(4, 4), message = mode.name)
        }
        val grey = Document.fromImage(solid(8, 8, base))
            .add(Layer("grey", LayerContent.Image(solid(8, 8, Color.rgb(128, 128, 128))), Transform(4f, 4f), blendMode = BlendMode.SoftLight))
        assertColor(base, render(grey).getPixel(4, 4), message = "soft light with mid grey changes nothing")
    }

    @Test fun opacityMixesAndTransparencySurvives() {
        val half = render(
            Document.fromImage(solid(8, 8, Color.BLACK))
                .add(Layer("w", LayerContent.Image(solid(8, 8, Color.WHITE)), Transform(4f, 4f), opacity = 0.5f)),
        )
        assertColor(Color.rgb(128, 128, 128), half.getPixel(4, 4))
        val alone = render(Document(8, 8, listOf(Layer("r", LayerContent.Image(solid(4, 8, Color.RED)), Transform(2f, 4f), opacity = 0.5f))))
        assertColor(Color.argb(128, 255, 0, 0), alone.getPixel(1, 4))
        assertColor(Color.TRANSPARENT, alone.getPixel(6, 4))
    }

    @Test fun maskHidesPaintedAreaWithRotationAndScale() {
        val transform = Transform(100f, 100f, scale = 2f, rotation = 90f)
        val overlay = Layer("o", LayerContent.Image(solid(60, 40, Color.GREEN)), transform)
        val mask = overlay.newMask()
        val masked = overlay.copy(mask = mask)
        val point = masked.canvasToMask(mask.width, mask.height).map(100f, 140f)
        MaskStroke(mask, Brush(hardness = 1f), 6f).apply { moveTo(point.x, point.y); finish() }
        val out = render(Document.fromImage(solid(200, 200, Color.RED)).add(masked))
        assertColor(Color.RED, out.getPixel(100, 140), message = "erased")
        assertColor(Color.GREEN, out.getPixel(100, 60), message = "kept")
        assertColor(Color.RED, out.getPixel(30, 100), message = "outside")
    }

    @Test fun blurSoftensAnEdgeAndLooksTheSameAtBothSizes() {
        for (type in BlurType.entries) {
            val doc = Document.fromImage(quarters(800, 600))
                .edit { it.copy(effects = Effects(blur = Blur(type, 0.8f))) }
            val large = render(doc)
            val small = render(doc, 200, 150)
            val nearEdge = large.getPixel(380, 100)
            assertTrue("$type ${Integer.toHexString(nearEdge)}", Color.red(nearEdge) in 80..230 && Color.green(nearEdge) in 25..175)
            assertColor(nearEdge, small.getPixel(95, 25), 12, "$type")
            assertEquals("$type keeps the picture opaque", 255, Color.alpha(large.getPixel(0, 0)))
        }
    }

    @Test fun maskedAdjustmentLayerBlursOnlyWhereShown() {
        val doc = Document.fromImage(quarters(400, 400))
        val layer = Layer(
            "blur", LayerContent.Adjustment(400f, 400f), Transform(200f, 200f),
            effects = Effects(blur = Blur(radius = 0.8f)),
        )
        val mask = layer.newMask()
        for (y in 0 until 200) for (x in 0 until 400) mask.pixels[y * 400 + x] = 0
        val out = render(doc.add(layer.copy(mask = mask)))
        assertColor(Color.RED, out.getPixel(196, 50), message = "hidden part stays sharp")
        assertTrue("shown part is blurred", Color.red(out.getPixel(196, 350)) in 60..200)
    }

    @Test fun adjustmentsAndFiltersChangeColourAndZeroIntensityDoesNot() {
        val color = Color.rgb(180, 90, 60)
        val doc = Document.fromImage(solid(32, 32, color))
        fun with(effects: Effects) = render(doc.edit { it.copy(effects = effects) }).getPixel(16, 16)
        assertColor(color, with(Effects(blur = Blur(radius = 0.5f))), 1, "blur of a flat colour")
        val grey = with(Effects(Adjustments(saturation = -1f)))
        assertColor(Color.rgb(Color.red(grey), Color.red(grey), Color.red(grey)), grey, 1, "desaturated")
        assertTrue(Color.red(with(Effects(Adjustments(exposure = 0.3f)))) > 200)
        assertTrue(Color.blue(with(Effects(Adjustments(temperature = -0.8f)))) > 65)
        for (filter in Filters.all) {
            val full = with(Effects(filterId = filter.id))
            assertTrue("${filter.id} changes the picture", full != color)
            assertColor(color, with(Effects(filterId = filter.id, filterIntensity = 0f)), 0, filter.id)
        }
    }

    @Test fun textDrawsWithStrokeShadowAndBackground() {
        val spec = TextSpec("Hi", size = 80f, color = Color.YELLOW, bold = true, strokeWidth = 0.1f, strokeColor = Color.BLUE,
            shadowOpacity = 1f, backgroundOpacity = 1f, backgroundColor = Color.RED)
        val (w, h) = TextRasterizer.measure(spec)
        val doc = Document(300, 200, listOf(Layer("t", LayerContent.Text(spec, w, h), Transform(150f, 100f))))
        val out = render(doc)
        val pixels = IntArray(300 * 200).also { out.getPixels(it, 0, 300, 0, 0, 300, 200) }.toSet()
        for (color in listOf(Color.YELLOW, Color.BLUE, Color.RED)) assertTrue(Integer.toHexString(color), color in pixels)
        val plain = TextRasterizer.draw(TextSpec("Hi", color = Color.WHITE), 1f)
        assertColor(Color.TRANSPARENT, plain.getPixel(0, 0), 0)
    }
}
