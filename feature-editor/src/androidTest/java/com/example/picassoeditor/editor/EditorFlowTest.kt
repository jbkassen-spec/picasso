package com.example.picassoeditor.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.picassoeditor.model.Blur
import com.example.picassoeditor.model.Brush
import com.example.picassoeditor.model.Document
import com.example.picassoeditor.model.LayerContent
import com.example.picassoeditor.model.Transform
import com.example.picassoeditor.model.Vec2
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the editor as the screen does and checks the rendered picture after each step. */
@RunWith(AndroidJUnit4::class)
class EditorFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val store = ViewModelStore()
    private lateinit var vm: EditorViewModel

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    /** Polls, because painting changes mask pixels in place without always publishing a new state. */
    private fun waitFor(what: String, condition: (EditorState) -> Boolean): EditorState {
        val end = SystemClock.elapsedRealtime() + 60_000
        while (SystemClock.elapsedRealtime() < end) {
            main { vm.state.value.takeIf(condition) }?.let { return it }
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for $what in ${vm.state.value}")
    }

    private val doc: Document get() = vm.state.value.doc!!

    private fun pixel(x: Int, y: Int): Int = runBlocking { vm.engine.renderBitmap(doc, doc.width, doc.height).getPixel(x, y) }

    private fun assertNear(expected: Int, actual: Int) = assertTrue(
        "expected ${Integer.toHexString(expected)} but was ${Integer.toHexString(actual)}",
        listOf<(Int) -> Int>(Color::alpha, Color::red, Color::green, Color::blue).all { abs(it(expected) - it(actual)) <= 3 },
    )

    private fun picture(name: String, w: Int, h: Int, color: Int): Uri {
        val folder = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(folder, name)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    @Before fun openProject() {
        val red = picture("red.png", 400, 300, Color.RED)
        main {
            vm = EditorViewModel(context.applicationContext as Application)
            store.put("editor", vm)
            vm.setViewport(1000f, 1000f)
            vm.open(red)
        }
        waitFor("the picture") { it.doc != null && !it.loading }
    }

    @After fun close() = main { store.clear() }

    private fun addOverlay(): Long {
        val green = picture("green.png", 200, 200, Color.GREEN)
        main { vm.addImage(green) }
        return waitFor("the overlay") { it.doc!!.layers.size == 2 && it.selectedId != null }.selectedId!!
    }

    @Test fun eraseRestoreUndoAndRedoAnOverlay() {
        val id = addOverlay()
        assertNear(Color.GREEN, pixel(200, 150))
        main {
            vm.openTool(Tool.Mask)
            vm.setBrush(Brush(size = 0.1f, hardness = 1f))
            // The canvas is centred in the 1000 x 1000 view.
            vm.beginStroke(Vec2(480f, 500f))
            vm.continueStroke(Vec2(520f, 500f))
            vm.endStroke()
        }
        waitFor("the stroke") { it.canUndo && it.doc!!.layer(id)!!.mask!!.alphaAt(100, 100) == 0 }
        waitFor("the stroke to be recorded") { vm.undoReady }
        assertNear(Color.RED, pixel(200, 150))
        assertNear(Color.GREEN, pixel(200, 80))

        main { vm.undo() }
        waitFor("undo") { it.canRedo && it.doc!!.layer(id)!!.mask == null }
        assertNear(Color.GREEN, pixel(200, 150))
        main { vm.redo() }
        waitFor("redo") { !it.canRedo }
        assertNear(Color.RED, pixel(200, 150))

        main {
            vm.setBrush(Brush(com.example.picassoeditor.model.BrushMode.Restore, size = 0.2f, hardness = 1f))
            vm.beginStroke(Vec2(500f, 500f))
            vm.endStroke()
        }
        waitFor("restoring") { it.doc!!.layer(id)!!.mask!!.alphaAt(100, 100) == 255 }
        assertNear(Color.GREEN, pixel(200, 150))
    }

    @Test fun sessionsApplyAsOneStepAndCancelCompletely() {
        val start = doc
        main {
            vm.openTool(Tool.Filters)
            vm.setEffects { it.copy(filterId = "mono") }
            vm.setEffects { it.copy(filterIntensity = 0.8f) }
            vm.closeTool(apply = true)
        }
        assertTrue(Color.green(pixel(10, 10)) > 20)
        main {
            vm.openTool(Tool.Blur)
            vm.setEffects { it.copy(blur = Blur(radius = 0.7f)) }
            vm.closeTool(apply = false)
        }
        assertFalse(doc.layers[0].effects.blur.isActive)
        main { vm.undo() }
        waitFor("undo") { !it.canUndo }
        assertEquals(start, doc)
        assertNear(Color.RED, pixel(10, 10))
    }

    @Test fun textIsEditedMovedAndUndoneInOneStep() {
        main {
            vm.addText("Hello")
            vm.setText { it.copy(color = Color.BLUE, strokeWidth = 0.1f, shadowOpacity = 0.5f) }
            vm.beginLayerGesture()
            vm.gestureLayer(Vec2(500f, 500f), Vec2(50f, 0f), 1.5f, 10f)
            vm.endLayerGesture()
            vm.closeTool(apply = true)
        }
        val layer = doc.layers[1]
        assertEquals(1.5f, layer.transform.scale, 0.001f)
        assertEquals(Color.BLUE, (layer.content as LayerContent.Text).spec.color)
        main { vm.undo() }
        waitFor("undo") { it.doc!!.layers.size == 1 }
        main { vm.addText("Gone"); vm.closeTool(apply = false) }
        assertEquals(1, doc.layers.size)
    }

    @Test fun layerMovesAreUndoable() {
        val id = addOverlay()
        val before = doc.layer(id)!!.transform
        main {
            vm.beginLayerGesture()
            repeat(5) { vm.gestureLayer(Vec2(500f, 500f), Vec2(10f, 5f), 1f, 0f) }
            vm.endLayerGesture()
        }
        assertTrue(doc.layer(id)!!.transform != before)
        main { vm.undo() }
        waitFor("undo") { it.doc!!.layer(id)!!.transform == before }
    }

    @Test fun cropRotatesStraightensAndUndoes() {
        main {
            vm.openTool(Tool.Crop)
            vm.rotateCanvas()
            vm.setCropAngle(12f)
            vm.setCropAspect(1f)
            vm.closeTool(apply = true)
        }
        assertEquals(300, doc.width)
        assertEquals(300, doc.height)
        for ((x, y) in listOf(0 to 0, 299 to 0, 0 to 299, 299 to 299)) assertNear(Color.RED, pixel(x, y))
        main { vm.undo() }
        waitFor("undo") { it.doc!!.width == 400 }
    }

    @Test fun lockedLayersRefuseEdits() {
        val id = addOverlay()
        main { vm.toggleLocked(id) }
        val locked = doc
        main {
            vm.openTool(Tool.Filters)
            vm.openTool(Tool.Mask)
            vm.gestureLayer(Vec2(500f, 500f), Vec2(50f, 50f), 2f, 0f)
            vm.setOpacity(id, 0.2f)
            vm.delete(id)
        }
        assertEquals(locked, doc)
        assertEquals(null, vm.state.value.tool)
    }

    @Test fun resetReturnsToTheOriginalAndCanBeUndone() {
        addOverlay()
        main { vm.reset() }
        assertEquals(1, doc.layers.size)
        main { vm.undo() }
        waitFor("undo") { it.doc!!.layers.size == 2 }
    }

    @Test fun privateFilesAreRefused() {
        val file = File(context.filesDir, "secret.png").apply { writeBytes(byteArrayOf(1)) }
        main { vm.open(Uri.fromFile(file)) }
        waitFor("the message") { it.message != null && !it.loading }
        assertEquals(400, doc.width)
        assertEquals(Transform(200f, 150f), doc.layers[0].transform)
    }
}
