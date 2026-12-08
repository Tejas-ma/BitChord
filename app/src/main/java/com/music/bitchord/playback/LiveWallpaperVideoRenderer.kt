package com.music.bitchord.playback

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * The wallpaper's video path: one external texture, one textured quad.
 *
 * Animated live cover is a full-bleed clip — no square card over the top — so
 * the wallpaper surface belongs to GL rather than to a locked [android.graphics.Canvas].
 * The clip is sampled straight from the decoder through a [SurfaceTexture]
 * (`samplerExternalOES`) and drawn aspect-fill, so any clip shape covers the
 * panel without letterboxing.
 *
 * Until the decoder has produced a frame, a blurred still is drawn full-bleed
 * in its place: the wallpaper never shows black, and the hand-off is invisible
 * because the still is the same wash the static painter would have drawn.
 *
 * The lyric strip is a bitmap the caller paints (the same words the software
 * path draws) uploaded as an ordinary 2D texture and composited over the video
 * at the bottom of the panel. It is the only overlay video mode has: the 1:1
 * cover deliberately does not exist here.
 *
 * Everything is owned by the engine that created it. [release] tears down the
 * EGL surface, context, textures and the [SurfaceTexture]; nothing here holds a
 * reference to the player, which attaches and detaches its own video surface.
 */
internal class LiveWallpaperVideoRenderer(
    private val onSurfaceReady: (Surface) -> Unit,
    private val onFrameAvailable: () -> Unit,
) {

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var videoProgram = 0
    private var overlayProgram = 0
    private var videoTexture = 0
    private var overlayTexture = 0

    private var surfaceTexture: SurfaceTexture? = null
    private var videoSurface: Surface? = null

    private var videoWidth = 0
    private var videoHeight = 0
    private var viewWidth = 0
    private var viewHeight = 0

    /** At least one decoder frame has been latched, so the still can go. */
    private var frameRendered = false
    private var started = false

    private var poster: Bitmap? = null
    private var overlayUploaded: Bitmap? = null

    private var videoPosition = 0
    private var videoTexCoord = 0
    private var videoTexMatrix = 0
    private var videoCrop = 0
    private var videoSampler = 0

    private var overlayPosition = 0
    private var overlayTexCoord = 0
    private var overlaySampler = 0

    private val texMatrix = FloatArray(16)

    private val quad = buffer(
        floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f,
        ),
    )

    /** Upright still: screen top is texture row zero, which is the bitmap's first row. */
    private val stillQuad = buffer(
        floatArrayOf(
            -1f, 1f,
            1f, 1f,
            -1f, -1f,
            1f, -1f,
        ),
    )
    private val stillTex = buffer(
        floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f,
        ),
    )
    private val overlayQuad = buffer(FloatArray(8))
    private val overlayTex = buffer(
        floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f,
        ),
    )

    /** How much of the panel the strip occupies, and where its centre sits. */
    private val overlayWidthFraction = 0.86f
    private val overlayCenterY = 0.84f

    fun start(holder: SurfaceHolder, width: Int, height: Int): Boolean {
        if (started) return true
        if (width <= 0 || height <= 0) return false
        viewWidth = width
        viewHeight = height

        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return false
        eglDisplay = display
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            eglDisplay = EGL14.EGL_NO_DISPLAY
            return false
        }

        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) ||
            count[0] == 0 || configs[0] == null
        ) {
            release()
            return false
        }
        val config = configs[0]!!
        eglContext = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
            0,
        )
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            release()
            return false
        }
        // Ask for the panel's previous contents to survive a swap. Without it
        // a frame that covers only part of the surface — or one the compositor
        // reads late — shows whatever was in the buffer, which several Samsung
        // panels render as a black flash. Not every driver accepts the hint,
        // so a plain surface is the fallback rather than a failure.
        eglSurface = EGL14.eglCreateWindowSurface(
            display,
            config,
            holder.surface,
            intArrayOf(EGL_SWAP_BEHAVIOR, EGL_BUFFER_PRESERVED, EGL14.EGL_NONE),
            0,
        )
        if (eglSurface == EGL14.EGL_NO_SURFACE) {
            eglSurface = EGL14.eglCreateWindowSurface(
                display,
                config,
                holder.surface,
                intArrayOf(EGL14.EGL_NONE),
                0,
            )
        }
        if (eglSurface == EGL14.EGL_NO_SURFACE ||
            !EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)
        ) {
            release()
            return false
        }

        videoProgram = buildProgram(VIDEO_VERTEX_SHADER, VIDEO_FRAGMENT_SHADER)
        overlayProgram = buildProgram(OVERLAY_VERTEX_SHADER, OVERLAY_FRAGMENT_SHADER)
        if (videoProgram == 0 || overlayProgram == 0) {
            release()
            return false
        }

        videoPosition = GLES20.glGetAttribLocation(videoProgram, "aPosition")
        videoTexCoord = GLES20.glGetAttribLocation(videoProgram, "aTexCoord")
        videoTexMatrix = GLES20.glGetUniformLocation(videoProgram, "uTexMatrix")
        videoCrop = GLES20.glGetUniformLocation(videoProgram, "uCrop")
        videoSampler = GLES20.glGetUniformLocation(videoProgram, "uTexture")

        overlayPosition = GLES20.glGetAttribLocation(overlayProgram, "aPosition")
        overlayTexCoord = GLES20.glGetAttribLocation(overlayProgram, "aTexCoord")
        overlaySampler = GLES20.glGetUniformLocation(overlayProgram, "uTexture")

        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        videoTexture = textures[0]
        overlayTexture = textures[1]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture)
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MIN_FILTER,
            GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MAG_FILTER,
            GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_S,
            GLES20.GL_CLAMP_TO_EDGE,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_T,
            GLES20.GL_CLAMP_TO_EDGE,
        )
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

        val texture = SurfaceTexture(videoTexture)
        texture.setDefaultBufferSize(viewWidth, viewHeight)
        texture.setOnFrameAvailableListener({ onFrameAvailable() }, Handler(Looper.getMainLooper()))
        surfaceTexture = texture
        videoSurface = Surface(texture).also(onSurfaceReady)

        started = true
        frameRendered = false
        return true
    }

    fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        viewWidth = width
        viewHeight = height
        surfaceTexture?.setDefaultBufferSize(width, height)
        if (started) draw(null)
    }

    fun setVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        videoWidth = width
        videoHeight = height
    }

    /** The blurred still drawn until the decoder's first frame arrives. */
    fun setPoster(bitmap: Bitmap?) {
        poster = bitmap
    }

    /** Draws the current decoder frame full-bleed, plus [overlay] if given. */
    fun draw(overlay: Bitmap?) {
        if (!started) return
        // Nothing has arrived to draw — no decoder frame and no still to stand
        // in for it. Clearing and swapping here paints the panel black, which
        // is the one thing this path exists to avoid; leaving the last frame
        // alone is what the preserved swap above makes possible.
        if (videoWidth <= 0 && poster == null) return
        val texture = surfaceTexture ?: return
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

        runCatching { texture.updateTexImage() }
        texture.getTransformMatrix(texMatrix)

        GLES20.glViewport(0, 0, viewWidth, viewHeight)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (videoWidth > 0 && videoHeight > 0) {
            drawVideo()
            frameRendered = true
        } else {
            // No decoder frame yet: the still stands in, never black.
            poster?.let(::drawStill)
        }

        if (frameRendered && overlay != null) drawOverlay(overlay)

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun drawVideo() {
        GLES20.glUseProgram(videoProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture)
        GLES20.glUniform1i(videoSampler, 0)
        GLES20.glUniformMatrix4fv(videoTexMatrix, 1, false, texMatrix, 0)

        // Aspect-fill: crop the longer dimension so the clip covers the panel.
        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
        val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val cropX: Float
        val cropY: Float
        if (videoAspect > viewAspect) {
            cropX = viewAspect / videoAspect
            cropY = 1f
        } else {
            cropX = 1f
            cropY = videoAspect / viewAspect
        }
        GLES20.glUniform2f(videoCrop, cropX, cropY)

        GLES20.glEnableVertexAttribArray(videoPosition)
        GLES20.glVertexAttribPointer(videoPosition, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glEnableVertexAttribArray(videoTexCoord)
        GLES20.glVertexAttribPointer(videoTexCoord, 2, GLES20.GL_FLOAT, false, 0, QUAD_TEX)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(videoPosition)
        GLES20.glDisableVertexAttribArray(videoTexCoord)
    }

    private fun drawStill(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        GLES20.glUseProgram(overlayProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexture)
        if (overlayUploaded !== bitmap) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            overlayUploaded = bitmap
        }
        GLES20.glUniform1i(overlaySampler, 0)
        GLES20.glEnableVertexAttribArray(overlayPosition)
        GLES20.glVertexAttribPointer(overlayPosition, 2, GLES20.GL_FLOAT, false, 0, stillQuad)
        GLES20.glEnableVertexAttribArray(overlayTexCoord)
        GLES20.glVertexAttribPointer(overlayTexCoord, 2, GLES20.GL_FLOAT, false, 0, stillTex)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(overlayPosition)
        GLES20.glDisableVertexAttribArray(overlayTexCoord)
    }

    /**
     * The lyric strip, bottom-centre, with alpha over the video. The bitmap the
     * caller paints is uploaded once per line rather than per frame.
     */
    private fun drawOverlay(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        val widthPx = viewWidth * overlayWidthFraction
        val heightPx = widthPx * bitmap.height / bitmap.width
        val left = (viewWidth - widthPx) / 2f
        val right = left + widthPx
        val centerY = viewHeight * overlayCenterY
        val top = centerY - heightPx / 2f
        val bottom = top + heightPx

        val x0 = left / viewWidth * 2f - 1f
        val x1 = right / viewWidth * 2f - 1f
        val yTop = 1f - top / viewHeight * 2f
        val yBottom = 1f - bottom / viewHeight * 2f
        overlayQuad.position(0)
        overlayQuad.put(x0)
        overlayQuad.put(yTop)
        overlayQuad.put(x1)
        overlayQuad.put(yTop)
        overlayQuad.put(x0)
        overlayQuad.put(yBottom)
        overlayQuad.put(x1)
        overlayQuad.put(yBottom)
        overlayQuad.position(0)

        GLES20.glUseProgram(overlayProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexture)
        if (overlayUploaded !== bitmap) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            overlayUploaded = bitmap
        }
        GLES20.glUniform1i(overlaySampler, 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glEnableVertexAttribArray(overlayPosition)
        GLES20.glVertexAttribPointer(overlayPosition, 2, GLES20.GL_FLOAT, false, 0, overlayQuad)
        GLES20.glEnableVertexAttribArray(overlayTexCoord)
        GLES20.glVertexAttribPointer(overlayTexCoord, 2, GLES20.GL_FLOAT, false, 0, overlayTex)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(overlayPosition)
        GLES20.glDisableVertexAttribArray(overlayTexCoord)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    fun release() {
        started = false
        frameRendered = false
        overlayUploaded = null
        poster = null
        runCatching { surfaceTexture?.setOnFrameAvailableListener(null) }
        videoSurface?.let { runCatching { it.release() } }
        videoSurface = null
        surfaceTexture?.let { runCatching { it.release() } }
        surfaceTexture = null

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching { EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
        }
        if (videoTexture != 0 || overlayTexture != 0) {
            GLES20.glDeleteTextures(2, intArrayOf(videoTexture, overlayTexture), 0)
            videoTexture = 0
            overlayTexture = 0
        }
        if (videoProgram != 0) {
            GLES20.glDeleteProgram(videoProgram)
            videoProgram = 0
        }
        if (overlayProgram != 0) {
            GLES20.glDeleteProgram(overlayProgram)
            overlayProgram = 0
        }
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglDestroyContext(eglDisplay, eglContext)
        }
        eglContext = EGL14.EGL_NO_CONTEXT
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
    }

    private fun buildProgram(vertexSource: String, fragmentSource: String): Int {
        val vertex = compile(GLES20.GL_VERTEX_SHADER, vertexSource) ?: return 0
        val fragment = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSource) ?: run {
            GLES20.glDeleteShader(vertex)
            return 0
        }
        val program = GLES20.glCreateProgram()
        if (program == 0) return 0
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        if (status[0] == 0) {
            Log.w(TAG, "link failed: ${GLES20.glGetProgramInfoLog(program)}")
            GLES20.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun compile(type: Int, source: String): Int? {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return null
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.w(TAG, "compile failed: ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return null
        }
        return shader
    }

    private companion object {
        private const val TAG = "LiveWallpaperVideo"

        /** EGL 1.4's `EGL_SWAP_BEHAVIOR` and `EGL_BUFFER_PRESERVED`. */
        private const val EGL_SWAP_BEHAVIOR = 0x3093
        private const val EGL_BUFFER_PRESERVED = 0x3094

        private val QUAD_TEX = buffer(
            floatArrayOf(
                0f, 0f,
                1f, 0f,
                0f, 1f,
                1f, 1f,
            ),
        )

        private fun buffer(data: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(data.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(data)
                    position(0)
                }

        private const val VIDEO_VERTEX_SHADER = """
            uniform mat4 uTexMatrix;
            uniform vec2 uCrop;
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vec2 cropped = (aTexCoord.xy - 0.5) * uCrop + 0.5;
                vTexCoord = (uTexMatrix * vec4(cropped, 0.0, 1.0)).xy;
            }
        """

        private const val VIDEO_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """

        private const val OVERLAY_VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord.xy;
            }
        """

        private const val OVERLAY_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """
    }
}
