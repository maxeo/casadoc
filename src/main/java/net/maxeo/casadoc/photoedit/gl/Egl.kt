package net.maxeo.casadoc.photoedit.gl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import java.io.Closeable
import java.io.IOException

/** Un contesto OpenGL ES 3 per il thread che lo crea: disegna in memoria, o su una superficie dello schermo. */
class Egl : Closeable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val none: EGLSurface
    private var window: EGLSurface? = null

    init {
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) throw IOException("EGL")
        val found = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
        )
        if (!EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, count, 0) || count[0] == 0) throw IOException("EGL config")
        config = found[0]!!
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (context == EGL14.EGL_NO_CONTEXT) throw IOException("EGL context")
        none = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(display, none, none, context)
    }

    /** Da qui in poi si disegna anche su [surface] (Surface o SurfaceTexture); null: solo in memoria. */
    fun show(surface: Any?) {
        EGL14.eglMakeCurrent(display, none, none, context)
        window?.let { EGL14.eglDestroySurface(display, it) }
        window = surface?.let { EGL14.eglCreateWindowSurface(display, config, it, intArrayOf(EGL14.EGL_NONE), 0) }?.takeIf { it != EGL14.EGL_NO_SURFACE }
        window?.let { EGL14.eglMakeCurrent(display, it, it, context) }
        EGL14.eglGetError()
    }

    val visible get() = window != null

    fun swap() = window?.let { EGL14.eglSwapBuffers(display, it) } ?: false

    override fun close() {
        show(null)
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, none)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}

/** Un programma GL che riempie tutto il riquadro; le variabili si cercano una volta sola. */
internal class Program(fragment: String) {
    private val id = GLES30.glCreateProgram()
    private val places = HashMap<String, Int>()

    init {
        for ((kind, text) in listOf(GLES30.GL_VERTEX_SHADER to Shaders.VERTEX, GLES30.GL_FRAGMENT_SHADER to fragment)) {
            val s = GLES30.glCreateShader(kind)
            GLES30.glShaderSource(s, text)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw IOException("shader: " + GLES30.glGetShaderInfoLog(s))
            GLES30.glAttachShader(id, s)
            GLES30.glDeleteShader(s)
        }
        GLES30.glLinkProgram(id)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw IOException("program: " + GLES30.glGetProgramInfoLog(id))
    }

    fun use() = GLES30.glUseProgram(id)
    private fun at(name: String) = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
    fun int(name: String, v: Int) = GLES30.glUniform1i(at(name), v)
    fun ints(name: String, x: Int, y: Int) = GLES30.glUniform2i(at(name), x, y)
    fun float(name: String, v: Float) = GLES30.glUniform1f(at(name), v)
    fun floats(name: String, vararg v: Float) = when (v.size) {
        2 -> GLES30.glUniform2fv(at(name), 1, v, 0)
        3 -> GLES30.glUniform3fv(at(name), 1, v, 0)
        else -> GLES30.glUniform4fv(at(name), v.size / 4, v, 0)
    }

    fun texture(name: String, unit: Int, texture: Int, kind: Int = GLES30.GL_TEXTURE_2D) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(kind, texture)
        int(name, unit)
    }

    fun draw() = GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
}
