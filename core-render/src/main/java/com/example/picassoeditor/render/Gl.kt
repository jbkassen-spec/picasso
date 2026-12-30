package com.example.picassoeditor.render

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.opengl.GLES30.*
import android.opengl.GLUtils
import com.example.picassoeditor.model.Affine
import com.example.picassoeditor.model.IntRect
import com.example.picassoeditor.model.Mask
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Rendering failed, for example because the phone ran out of graphics memory. */
class RenderException(message: String) : RuntimeException(message)

internal class Texture(val id: Int, val width: Int, val height: Int) {
    fun delete() = glDeleteTextures(1, intArrayOf(id), 0)
}

/** A texture that can be drawn into. */
internal class Target(val texture: Texture, val framebuffer: Int) {
    val width get() = texture.width
    val height get() = texture.height

    fun delete() {
        glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        texture.delete()
    }
}

internal object Gl {
    private fun newTexture(mipmapped: Boolean): Int {
        val ids = IntArray(1)
        glGenTextures(1, ids, 0)
        glBindTexture(GL_TEXTURE_2D, ids[0])
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, if (mipmapped) GL_LINEAR_MIPMAP_LINEAR else GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    /** Uploads a bitmap. Android keeps bitmap pixels premultiplied, and so do our shaders. */
    fun upload(bitmap: Bitmap): Texture {
        val id = newTexture(mipmapped = true)
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, bitmap, 0)
        glGenerateMipmap(GL_TEXTURE_2D)
        val texture = Texture(id, bitmap.width, bitmap.height)
        checkOrDelete("upload image") { texture.delete() }
        return texture
    }

    fun upload(mask: Mask): Texture {
        val id = newTexture(mipmapped = false)
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, mask.width, mask.height)
        val texture = Texture(id, mask.width, mask.height)
        update(texture, mask, IntRect(0, 0, mask.width, mask.height))
        checkOrDelete("upload mask") { texture.delete() }
        return texture
    }

    fun update(texture: Texture, mask: Mask, area: IntRect) {
        glBindTexture(GL_TEXTURE_2D, texture.id)
        // Bands keep the temporary buffer small.
        val rows = minOf(area.height, 256)
        val buffer = ByteBuffer.allocateDirect(area.width * rows * 4).order(ByteOrder.nativeOrder())
        val ints = buffer.asIntBuffer()
        var y = area.top
        while (y < area.bottom) {
            val n = minOf(rows, area.bottom - y)
            ints.clear()
            for (row in y until y + n) ints.put(mask.pixels, row * mask.width + area.left, area.width)
            glTexSubImage2D(GL_TEXTURE_2D, 0, area.left, y, area.width, n, GL_RGBA, GL_UNSIGNED_BYTE, buffer)
            y += n
        }
    }

    fun target(width: Int, height: Int): Target {
        val id = newTexture(mipmapped = false)
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, width, height)
        val fbo = IntArray(1)
        glGenFramebuffers(1, fbo, 0)
        glBindFramebuffer(GL_FRAMEBUFFER, fbo[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, id, 0)
        val target = Target(Texture(id, width, height), fbo[0])
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
            target.delete()
            throw RenderException("Not enough graphics memory for ${width}x$height")
        }
        checkOrDelete("create ${width}x$height target") { target.delete() }
        return target
    }

    fun check(step: String) = checkOrDelete(step) {}

    private inline fun checkOrDelete(step: String, cleanUp: () -> Unit) {
        val first = glGetError()
        if (first == GL_NO_ERROR) return
        while (glGetError() != GL_NO_ERROR) Unit
        cleanUp()
        throw RenderException("Could not $step (GL error 0x${Integer.toHexString(first)})")
    }

    fun maxTextureSize(): Int = IntArray(1).also { glGetIntegerv(GL_MAX_TEXTURE_SIZE, it, 0) }[0]
}

/** Reuses render targets between passes. */
internal class TargetPool {
    private val free = ArrayList<Target>()

    fun take(width: Int, height: Int): Target {
        val i = free.indexOfFirst { it.width == width && it.height == height }
        return if (i >= 0) free.removeAt(i) else Gl.target(width, height)
    }

    fun give(target: Target) {
        free += target
    }

    fun trim() {
        free.forEach { it.delete() }
        free.clear()
    }
}

internal class Program(assets: AssetManager, fragmentFile: String) {
    private val id: Int
    private val locations = HashMap<String, Int>()
    private var unit = 0

    init {
        val vertex = compile(GL_VERTEX_SHADER, assets, "fullscreen.vert")
        val fragment = compile(GL_FRAGMENT_SHADER, assets, fragmentFile)
        id = glCreateProgram()
        glAttachShader(id, vertex)
        glAttachShader(id, fragment)
        glLinkProgram(id)
        glDeleteShader(vertex)
        glDeleteShader(fragment)
        val ok = IntArray(1)
        glGetProgramiv(id, GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RenderException("$fragmentFile did not link: ${glGetProgramInfoLog(id)}")
    }

    private fun compile(type: Int, assets: AssetManager, file: String): Int {
        val source = assets.open("shaders/$file").bufferedReader().use { it.readText() }
        val shader = glCreateShader(type)
        glShaderSource(shader, source)
        glCompileShader(shader)
        val ok = IntArray(1)
        glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw RenderException("$file did not compile: ${glGetShaderInfoLog(shader)}")
        return shader
    }

    /** Draws into [target], or into the window when it is null. Set every uniform in [uniforms]. */
    fun draw(target: Target?, width: Int, height: Int, uniforms: Program.() -> Unit) {
        glBindFramebuffer(GL_FRAMEBUFFER, target?.framebuffer ?: 0)
        glViewport(0, 0, width, height)
        glUseProgram(id)
        unit = 0
        set("uFlipY", target == null)
        uniforms()
        glDrawArrays(GL_TRIANGLES, 0, 3)
    }

    fun draw(target: Target, uniforms: Program.() -> Unit) = draw(target, target.width, target.height, uniforms)

    private fun at(name: String) = locations.getOrPut(name) { glGetUniformLocation(id, name) }

    fun set(name: String, texture: Texture) {
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(GL_TEXTURE_2D, texture.id)
        glUniform1i(at(name), unit++)
    }

    fun set(name: String, v: Boolean) = glUniform1i(at(name), if (v) 1 else 0)
    fun set(name: String, v: Int) = glUniform1i(at(name), v)
    fun set(name: String, v: Float) = glUniform1f(at(name), v)
    fun set(name: String, x: Float, y: Float) = glUniform2f(at(name), x, y)
    fun set(name: String, v: FloatArray) = glUniform3fv(at(name), 1, v, 0)
    fun set(name: String, x: Float, y: Float, z: Float, w: Float) = glUniform4f(at(name), x, y, z, w)
    fun set(name: String, v: Affine) = glUniformMatrix3fv(at(name), 1, false, v.toGlMatrix(), 0)
    fun setRowMajor(name: String, v: FloatArray) = glUniformMatrix3fv(at(name), 1, true, v, 0)
}
