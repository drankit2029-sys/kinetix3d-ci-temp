/*
 * Kinetix3D Studio — engine-render
 * Minimal EGL 3.x core for the RenderThread. The default display is a
 * process-wide singleton: never call eglTerminate on it.
 *
 * Phase 6B adds headless offscreen support: exposed [eglDisplay] /
 * [eglContext], the [isEs32] GLES-version gate, and
 * [createPbufferSurface] for export / 3D passes with no window.
 */

package com.kinetix3d.render

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.util.Log
import android.view.Surface

class EglCore {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var config: EGLConfig? = null

    /** True when the chosen config is ES 3.x (ES 3.0 / 3.1 / 3.2). */
    var isEs3: Boolean = false
        private set

    /**
     * True only on an actual GLES 3.2 context. Callers gate
     * `GLES32.glBlendFuncSeparatei` on this (plus the device profile).
     */
    var isEs32: Boolean = false
        private set

    /** EGL display handle (EGL_NO_DISPLAY before [initialize]). */
    val eglDisplay: EGLDisplay get() = display

    /** EGL context handle (EGL_NO_CONTEXT before [initialize]). */
    val eglContext: EGLContext get() = context

    /** EGL surface handle (EGL_NO_SURFACE before a surface is created). */
    val eglSurface: EGLSurface get() = surface

    /** Chosen EGL config, or null. */
    val eglConfig: EGLConfig? get() = config

    fun initialize(): Boolean {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false

        val es3Config = chooseConfig(EGL_OPENGL_ES3_BIT_KHR)
        val chosen = es3Config ?: chooseConfig(EGL_OPENGL_ES2_BIT) ?: return false
        val clientVersion = if (es3Config != null) 3 else 2
        val contextAttributes =
            intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION,
                clientVersion,
                EGL14.EGL_NONE,
            )
        context = EGL14.eglCreateContext(display, chosen, EGL14.EGL_NO_CONTEXT, contextAttributes, 0)
        if (context == EGL14.EGL_NO_CONTEXT) return false
        config = chosen
        isEs3 = es3Config != null
        // Exact ES minor version is only known once the context is current.
        isEs32 = false
        return true
    }

    /**
     * Refresh [isEs32] from the current context's `GL_VERSION` string.
     * Call after [makeCurrent]. Never creates a context just to read it.
     */
    fun refreshGlVersion(): Boolean {
        if (!isEs3) return false
        val version =
            runCatching {
                android.opengl.GLES20
                    .glGetString(android.opengl.GLES20.GL_VERSION)
                    .orEmpty()
            }.getOrDefault("")
        // e.g. "OpenGL ES 3.2 V@..." -> major 3 minor 2.
        val match = Regex("""OpenGL ES (\d+)\.(\d+)""").find(version)
        if (match != null) {
            val major = match.groupValues[1].toIntOrNull() ?: 3
            val minor = match.groupValues[2].toIntOrNull() ?: 0
            isEs32 = major > 3 || (major == 3 && minor >= 2)
        }
        return isEs32
    }

    fun createWindowSurface(window: Surface): Boolean {
        val chosen = config ?: return false
        if (display == EGL14.EGL_NO_DISPLAY) return false
        releaseSurface()
        val attributes = intArrayOf(EGL14.EGL_NONE)
        surface = EGL14.eglCreateWindowSurface(display, chosen, window, attributes, 0)
        return surface != EGL14.EGL_NO_SURFACE
    }

    /**
     * Create a headless pbuffer surface [width]×[height] (offscreen export /
     * 3D passes with no window). Replaces any current surface.
     */
    fun createPbufferSurface(
        width: Int,
        height: Int,
    ): Boolean {
        val chosen = config ?: return false
        if (display == EGL14.EGL_NO_DISPLAY) return false
        if (width <= 0 || height <= 0) return false
        releaseSurface()
        val attributes =
            intArrayOf(
                EGL14.EGL_WIDTH,
                width,
                EGL14.EGL_HEIGHT,
                height,
                EGL14.EGL_NONE,
            )
        surface = EGL14.eglCreatePbufferSurface(display, chosen, attributes, 0)
        return surface != EGL14.EGL_NO_SURFACE
    }

    fun makeCurrent(): Boolean {
        if (display == EGL14.EGL_NO_DISPLAY || surface == EGL14.EGL_NO_SURFACE) return false
        if (context == EGL14.EGL_NO_CONTEXT) return false
        return EGL14.eglMakeCurrent(display, surface, surface, context)
    }

    fun swapBuffers(): Boolean {
        if (surface == EGL14.EGL_NO_SURFACE) return false
        return EGL14.eglSwapBuffers(display, surface)
    }

    fun querySurfaceSize(): Pair<Int, Int>? {
        if (display == EGL14.EGL_NO_DISPLAY || surface == EGL14.EGL_NO_SURFACE) return null
        val out = IntArray(1)
        val wOk = EGL14.eglQuerySurface(display, surface, EGL14.EGL_WIDTH, out, 0)
        val w = out[0]
        val hOk = EGL14.eglQuerySurface(display, surface, EGL14.EGL_HEIGHT, out, 0)
        val h = out[0]
        if (!wOk || !hOk || w <= 0 || h <= 0) return null
        return w to h
    }

    /** Stamps the next swap with the encoder presentation timestamp (nanoseconds). */
    fun setPresentationTime(nanos: Long) {
        if (display == EGL14.EGL_NO_DISPLAY || surface == EGL14.EGL_NO_SURFACE) return
        EGLExt.eglPresentationTimeANDROID(display, surface, nanos)
    }

    fun releaseSurface() {
        if (surface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(
                display,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
            EGL14.eglDestroySurface(display, surface)
            surface = EGL14.EGL_NO_SURFACE
        }
    }

    fun destroy() {
        releaseSurface()
        if (context != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglDestroyContext(display, context)
            context = EGL14.EGL_NO_CONTEXT
        }
        isEs3 = false
        isEs32 = false
        // Never eglTerminate(display): EGL_DEFAULT_DISPLAY is shared with Compose
        // and any other EGL consumer in the process.
    }

    private fun chooseConfig(renderableType: Int): EGLConfig? =
        chooseConfigWithSurfaceType(renderableType, EGL14.EGL_WINDOW_BIT or EGL_PBUFFER_BIT)
            ?: chooseConfigWithSurfaceType(renderableType, EGL14.EGL_WINDOW_BIT)
            ?: chooseConfigWithSurfaceType(renderableType, EGL_PBUFFER_BIT)

    private fun chooseConfigWithSurfaceType(
        renderableType: Int,
        surfaceType: Int,
    ): EGLConfig? {
        val attributes =
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE,
                renderableType,
                EGL14.EGL_SURFACE_TYPE,
                surfaceType,
                EGL14.EGL_RED_SIZE,
                8,
                EGL14.EGL_GREEN_SIZE,
                8,
                EGL14.EGL_BLUE_SIZE,
                8,
                EGL14.EGL_ALPHA_SIZE,
                8,
                EGL14.EGL_NONE,
            )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val ok =
            EGL14.eglChooseConfig(
                display,
                attributes,
                0,
                configs,
                0,
                1,
                count,
                0,
            )
        return if (ok && count[0] > 0) configs[0] else null
    }

    companion object {
        private const val TAG = "KinetixEglCore"
        private const val EGL_OPENGL_ES3_BIT_KHR = 0x0040
        private const val EGL_OPENGL_ES2_BIT = 0x0004
        private const val EGL_PBUFFER_BIT = 0x0001
    }
}
