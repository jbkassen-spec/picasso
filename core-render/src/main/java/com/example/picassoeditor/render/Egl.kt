package com.example.picassoeditor.render

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLSurface
import android.view.Surface

/** An OpenGL ES 3 context that can draw off screen and, when a surface is attached, on screen. */
internal class Egl {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: android.opengl.EGLContext
    private val offscreen: EGLSurface
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE

    val hasWindow get() = window != EGL14.EGL_NO_SURFACE

    init {
        val version = IntArray(2)
        require(EGL14.eglInitialize(display, version, 0, version, 1), "start graphics")
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        require(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0, "find a display format")
        config = configs[0]!!
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        require(context != EGL14.EGL_NO_CONTEXT, "create an OpenGL ES 3 context")
        offscreen = EGL14.eglCreatePbufferSurface(
            display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        useOffscreen()
    }

    fun attach(surface: Surface) {
        detach()
        window = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
    }

    fun detach() {
        if (!hasWindow) return
        useOffscreen()
        EGL14.eglDestroySurface(display, window)
        window = EGL14.EGL_NO_SURFACE
    }

    fun useOffscreen() = require(EGL14.eglMakeCurrent(display, offscreen, offscreen, context), "select the off-screen surface")

    fun useWindow(): Boolean = EGL14.eglMakeCurrent(display, window, window, context)

    /** Returns false when the system took the context away and everything must be created again. */
    fun swap(): Boolean =
        EGL14.eglSwapBuffers(display, window) || EGL14.eglGetError() != EGL14.EGL_CONTEXT_LOST

    fun release() {
        detach()
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, offscreen)
        EGL14.eglDestroyContext(display, context)
        // The display is shared with the rest of the app, so it is not terminated here.
        EGL14.eglReleaseThread()
    }

    private fun require(ok: Boolean, step: String) {
        if (!ok) throw RenderException("Could not $step (EGL error 0x${Integer.toHexString(EGL14.eglGetError())})")
    }

    private companion object {
        const val EGL_OPENGL_ES3_BIT = 0x40
    }
}
