package com.example.picassoeditor.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.opengl.GLES30.*
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.example.picassoeditor.model.Affine
import com.example.picassoeditor.model.Document
import com.example.picassoeditor.model.Effects
import com.example.picassoeditor.model.MAX_IMAGE_SIDE
import com.example.picassoeditor.model.Rect
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Owns the GPU. Every OpenGL call runs on one private thread; all public functions may be called
 * from any thread.
 */
class RenderEngine(context: Context) {
    private val assets = context.applicationContext.assets
    private val thread = HandlerThread("picasso-gl").apply { start() }
    private val handler = Handler(thread.looper)
    private val dispatcher = handler.asCoroutineDispatcher("picasso-gl")

    /** What the screen should show. [canvasToView] maps canvas pixels to view pixels. */
    private class Frame(val doc: Document, val canvasToView: Affine)

    private class State(val egl: Egl, val programs: Programs, val pool: TargetPool) {
        val compositor = Compositor(programs, pool)
        val textures = PreviewTextures(pool, PREVIEW_SOURCE_SIDE)
        var picture: Target? = null
        var drawnDoc: Document? = null
        var drawnMasks: List<Int> = emptyList()
    }

    @Volatile private var frame: Frame? = null
    private val scheduled = AtomicBoolean(false)

    // Used on the GL thread only.
    private var state: State? = null
    private var surface: Surface? = null
    private var viewWidth = 0
    private var viewHeight = 0

    private fun state(): State = state ?: run {
        val egl = Egl()
        State(egl, Programs(assets), TargetPool()).also { created ->
            surface?.let(egl::attach)
            state = created
        }
    }

    fun attachSurface(target: Surface, width: Int, height: Int) {
        handler.post {
            surface = target
            viewWidth = width
            viewHeight = height
            guarded { state().egl.attach(target) }
            drawFrame()
        }
    }

    fun resizeSurface(width: Int, height: Int) {
        handler.post {
            viewWidth = width
            viewHeight = height
            drawFrame()
        }
    }

    /**
     * Waits until the surface is no longer in use. A long export can hold the GL thread, so the wait
     * is limited: drawing to a surface that is already gone only fails, while blocking the main
     * thread would make Android close the app.
     */
    fun detachSurface() {
        val done = CountDownLatch(1)
        val posted = handler.post {
            surface = null
            guarded { state?.egl?.detach() }
            done.countDown()
        }
        if (posted) done.await(2, TimeUnit.SECONDS)
    }

    /** Shows [doc]. Calls that arrive faster than the screen can draw replace one another. */
    fun show(doc: Document, canvasToView: Affine) {
        frame = Frame(doc, canvasToView)
        requestDraw()
    }

    /** Draws again after mask pixels changed. */
    fun requestDraw() {
        if (scheduled.compareAndSet(false, true)) {
            handler.post {
                scheduled.set(false)
                drawFrame()
            }
        }
    }

    private fun drawFrame() = guarded {
        val f = frame ?: return@guarded
        if (surface == null || viewWidth <= 0 || viewHeight <= 0) return@guarded
        val s = state()
        if (!s.egl.hasWindow) return@guarded
        val masks = f.doc.layers.map { it.mask?.version ?: -1 }
        if (s.picture == null || s.drawnDoc != f.doc || s.drawnMasks != masks) {
            s.egl.useOffscreen()
            val scale = min(1f, PREVIEW_SIDE.toFloat() / max(f.doc.width, f.doc.height))
            val picture = s.compositor.render(
                f.doc, max(1, (f.doc.width * scale).roundToInt()), max(1, (f.doc.height * scale).roundToInt()), s.textures,
            )
            s.textures.frameDone()
            val old = s.picture
            if (old != null) {
                if (old.width == picture.width && old.height == picture.height) s.pool.give(old)
                else {
                    old.delete()
                    s.pool.trim()
                }
            }
            s.picture = picture
            s.drawnDoc = f.doc
            s.drawnMasks = masks
        }
        if (!s.egl.useWindow()) return@guarded
        val toCanvas = Affine.scale(viewWidth.toFloat(), viewHeight.toFloat())
            .then(f.canvasToView.inverse())
            .then(Affine.scale(1f / f.doc.width, 1f / f.doc.height))
        s.programs.present.draw(null, viewWidth, viewHeight) {
            set("uTexture", s.picture!!.texture)
            set("uToCanvas", toCanvas)
            set("uViewSize", viewWidth.toFloat(), viewHeight.toFloat())
            set("uCheckSize", 24f)
            set("uSurround", SURROUND)
        }
        if (!s.egl.swap()) {
            reset()
            requestDraw()
        }
    }

    /** Preview problems must not close the app, so they are logged and the next frame starts clean. */
    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: RenderException) {
            Log.e(TAG, "Preview failed", e)
            reset()
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "Preview ran out of memory", e)
            reset()
        }
    }

    private fun reset() {
        runCatching { state?.egl?.release() }
        state = null
    }

    /** Longest side this phone's GPU can export. */
    suspend fun maxExportSide(): Int = withContext(dispatcher) {
        state().egl.useOffscreen()
        min(MAX_IMAGE_SIDE, Gl.maxTextureSize())
    }

    /**
     * Renders the document at full quality.
     * @throws RenderException if the GPU cannot do it, usually for lack of memory.
     */
    suspend fun renderBitmap(doc: Document, width: Int, height: Int): Bitmap = withContext(dispatcher) {
        val s = state()
        s.egl.useOffscreen()
        val pool = TargetPool()
        val textures = ExportTextures(pool, min(MAX_IMAGE_SIDE, Gl.maxTextureSize()))
        try {
            // Preview targets that are not in use right now would only take memory away from the export.
            s.pool.trim()
            val target = Compositor(s.programs, pool).render(doc, width, height, textures)
            pool.trim()
            try {
                readPixels(target)
            } finally {
                target.delete()
            }
        } catch (e: RenderException) {
            // Starting over frees whatever the failed render left on the GPU.
            reset()
            requestDraw()
            throw e
        } catch (e: OutOfMemoryError) {
            reset()
            requestDraw()
            throw RenderException("Not enough memory for ${width}x$height")
        } finally {
            textures.layerDone()
            pool.trim()
        }
    }

    /** Applies each set of effects to a small image, for the filter list. */
    suspend fun renderThumbnail(source: Bitmap, effects: Effects): Bitmap = withContext(dispatcher) {
        val s = state()
        s.egl.useOffscreen()
        val texture = Gl.upload(source)
        try {
            val target = s.compositor.applyEffects(texture, effects, Rect.Unit)
            try {
                readPixels(target)
            } finally {
                target.delete()
            }
        } finally {
            texture.delete()
        }
    }

    /** Reads in bands, so a 5000x5000 export needs one full-size copy in memory and not two. */
    private fun readPixels(target: Target): Bitmap {
        val out = Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888)
        val rows = min(target.height, 256)
        val buffer = ByteBuffer.allocateDirect(target.width * rows * 4)
        val band = Bitmap.createBitmap(target.width, rows, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val replace = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
        glBindFramebuffer(GL_FRAMEBUFFER, target.framebuffer)
        // The first and last bands may overlap when the height is not a multiple of the band size.
        var y = 0
        while (y < target.height) {
            val top = min(y, target.height - rows)
            buffer.clear()
            glReadPixels(0, top, target.width, rows, GL_RGBA, GL_UNSIGNED_BYTE, buffer)
            band.copyPixelsFromBuffer(buffer)
            canvas.drawBitmap(band, 0f, top.toFloat(), replace)
            y += rows
        }
        band.recycle()
        Gl.check("read the picture")
        return out
    }

    fun release() {
        handler.post {
            surface = null
            frame = null
            reset()
        }
        thread.quitSafely()
    }

    private companion object {
        const val TAG = "PicassoRender"
        const val PREVIEW_SIDE = 1600
        const val PREVIEW_SOURCE_SIDE = 2048
        val SURROUND = floatArrayOf(0.078f, 0.078f, 0.086f)
    }
}
