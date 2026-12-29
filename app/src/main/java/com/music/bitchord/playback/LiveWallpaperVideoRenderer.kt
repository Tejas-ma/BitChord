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
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The wallpaper's OpenGL renderer.
 *
 * The live wallpaper surface belongs to EGL for its whole life, so no Canvas is
 * ever locked on it: a Surface locked for Canvas keeps the CPU producer
 * connected and can never be handed to EGL afterwards. Everything the software
 * painter draws is drawn into an offscreen bitmap and uploaded as a texture
 * instead.
 *
 * In animated live-cover mode the clip fills the whole screen with a slight
 * tilt and no card edges. The picture is center-cropped: it covers every corner
 * on any screen shape and is never stretched. When there is no clip, the
 * decoder failed, or playback is paused, the still cover fills the screen the
 * same way. In the other live modes (live lyrics, reduce motion, battery saver
 * or heat limits) the full software frame is drawn through the same renderer.
 * Everything is owned by the engine that created it; [release] tears down the
 * EGL surface, context, textures and the [SurfaceTexture].
 */
internal class LiveWallpaperVideoRenderer(
    private val onSurfaceReady: (Surface) -> Unit,
    private val onFrameAvailable: () -> Unit,
) {

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var cropImageProgram = 0
    private var cropVideoProgram = 0
    private var fullscreenProgram = 0

    private var videoTexture = 0
    private var coverTexture = 0
    private var frameTexture = 0

    private var surfaceTexture: SurfaceTexture? = null
    private var videoSurface: Surface? = null

    private var videoWidth = 0
    private var videoHeight = 0
    private var viewWidth = 0
    private var viewHeight = 0

    private var started = false
    private var depthMode = false
    private var videoVisible = false
    private var videoFrameAvailable = false

    /** Still cover shown full screen while no video frame is drawn. */
    private var poster: Bitmap? = null
    private var posterDirty = true

    /** Kept for the engine's call site; the full-screen cover needs no wash. */
    private var backdrop: Bitmap? = null

    /** The full software frame used outside animated depth mode. */
    private var softwareFrame: Bitmap? = null
    private var softwareFrameDirty = true

    /** Tilt pose, in radians. */
    private var poseYaw = 0f
    private var posePitch = 0f
    private var poseRoll = 0f

    private val identityMatrix = FloatArray(16)

    private val fullscreenVertices = buffer(
        floatArrayOf(
            -1f, -1f, 0f, 1f,
            1f, -1f, 1f, 1f,
            -1f, 1f, 0f, 0f,
            1f, 1f, 1f, 0f,
        ),
    )

    private val coverVertices = buffer(FloatArray(16))

    /** Full-screen blurred fill behind fitted art. */
    private val backgroundVertices = buffer(FloatArray(16))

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

        fullscreenProgram = buildProgram(FULLSCREEN_VERTEX_SHADER, FULLSCREEN_FRAGMENT_SHADER)
        cropImageProgram = buildProgram(CROP_VERTEX_SHADER, CROP_IMAGE_FRAGMENT_SHADER)
        cropVideoProgram = buildProgram(CROP_VERTEX_SHADER, CROP_VIDEO_FRAGMENT_SHADER)
        if (fullscreenProgram == 0 || cropImageProgram == 0 || cropVideoProgram == 0) {
            release()
            return false
        }

        val textures = IntArray(3)
        GLES20.glGenTextures(3, textures, 0)
        videoTexture = textures[0]
        coverTexture = textures[1]
        frameTexture = textures[2]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        for (texture in intArrayOf(coverTexture, frameTexture)) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

        val texture = SurfaceTexture(videoTexture)
        texture.setDefaultBufferSize(viewWidth, viewHeight)
        texture.setOnFrameAvailableListener(
            {
                videoFrameAvailable = true
                onFrameAvailable()
            },
            Handler(Looper.getMainLooper()),
        )
        surfaceTexture = texture
        videoSurface = Surface(texture).also(onSurfaceReady)

        Matrix.setIdentityM(identityMatrix, 0)
        started = true
        return true
    }

    fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        viewWidth = width
        viewHeight = height
        surfaceTexture?.setDefaultBufferSize(width, height)
    }

    fun setDepthMode(enabled: Boolean) {
        depthMode = enabled
    }

    fun setVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        videoWidth = width
        videoHeight = height
    }

    /** Forget the decoder's old frame so the still cover shows until a new one lands. */
    fun clearVideoFrame() {
        videoWidth = 0
        videoHeight = 0
        videoFrameAvailable = false
    }

    /** Shows the decoder's picture instead of the still cover. */
    fun setVideoVisible(visible: Boolean) {
        videoVisible = visible
    }

    /** The still cover, shown full screen while no video frame is drawn. */
    fun setPoster(bitmap: Bitmap?) {
        if (poster !== bitmap) {
            poster = bitmap
            posterDirty = true
        }
    }

    /** Unused by the full-screen cover; kept for the engine's call site. */
    fun setBackdrop(bitmap: Bitmap?) {
        backdrop = bitmap
    }

    /** The complete software frame, used outside animated depth mode. */
    fun setSoftwareFrame(bitmap: Bitmap?) {
        if (softwareFrame !== bitmap) {
            softwareFrame = bitmap
        }
        softwareFrameDirty = true
    }

    /** Tilt yaw, pitch and roll in radians. */
    fun setPose(yaw: Float, pitch: Float, roll: Float) {
        poseYaw = yaw
        posePitch = pitch
        poseRoll = roll
    }

    /** Draws the current frame: the full-screen cover in animated mode, else the still frame. */
    fun draw() {
        if (!started) return
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        GLES20.glViewport(0, 0, viewWidth, viewHeight)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glClearColor(0.043f, 0.043f, 0.051f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (depthMode) drawDepthCover() else drawFullscreenFrame()

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    /** Full-screen video when a frame is ready, else the still cover, center-cropped or fitted. */
    private fun drawDepthCover() {
        val showVideo = videoVisible && videoWidth > 0 && videoHeight > 0 &&
            videoFrameAvailable && surfaceTexture != null
        if (showVideo) {
            val texture = surfaceTexture
            val texMatrix = FloatArray(16)
            runCatching { texture?.updateTexImage() }
            texture?.getTransformMatrix(texMatrix)
            val fit = fillCoverVertices(videoWidth, videoHeight, video = true)
            GLES20.glUseProgram(cropVideoProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(cropVideoProgram, "uTexture"), 0)
            GLES20.glUniformMatrix4fv(
                GLES20.glGetUniformLocation(cropVideoProgram, "uTexMatrix"),
                1,
                false,
                texMatrix,
                0,
            )
            drawCoverPass(cropVideoProgram, fit)
            return
        }
        val cover = poster
        if (cover == null || cover.isRecycled) return
        val fit = fillCoverVertices(cover.width, cover.height, video = false)
        GLES20.glUseProgram(cropImageProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, coverTexture)
        if (posterDirty) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, cover, 0)
            posterDirty = false
        }
        GLES20.glUniform1i(GLES20.glGetUniformLocation(cropImageProgram, "uTexture"), 0)
        GLES20.glUniformMatrix4fv(
            GLES20.glGetUniformLocation(cropImageProgram, "uTexMatrix"),
            1,
            false,
            identityMatrix,
            0,
        )
        drawCoverPass(cropImageProgram, fit)
    }

    /** Draws either the single cropped quad, or a blurred fill with the feathered art on top. */
    private fun drawCoverPass(program: Int, fit: Boolean) {
        if (!fit) {
            drawCoverQuad(program, coverVertices, dim = 1f, blur = 0f, feather = 0f)
            return
        }
        GLES20.glDisable(GLES20.GL_BLEND)
        drawCoverQuad(program, backgroundVertices, dim = 0.45f, blur = 1f, feather = 0f)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        drawCoverQuad(program, coverVertices, dim = 1f, blur = 0f, feather = WallpaperCoverFit.FEATHER)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawCoverQuad(program: Int, vertices: FloatBuffer, dim: Float, blur: Float, feather: Float) {
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uDim"), dim)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uBlur"), blur)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uFeather"), feather)
        val pos = GLES20.glGetAttribLocation(program, "aPosition")
        val uv = GLES20.glGetAttribLocation(program, "aTexCoord")
        bindQuad(vertices, pos, uv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        unbindQuad(pos, uv)
    }

    /**
     * Recomputes the geometry from the current view and content sizes, so a
     * rotation or surface resize is picked up on the next frame. Returns true
     * when the art is fitted over a blurred fill rather than center-cropped.
     */
    private fun fillCoverVertices(contentWidth: Int, contentHeight: Int, video: Boolean): Boolean {
        val cx = viewWidth * 0.5f
        val cy = viewHeight * 0.5f
        val camDist = max(viewWidth, viewHeight) * 1.8f

        val cosY = cos(poseYaw)
        val sinY = sin(poseYaw)
        val cosX = cos(posePitch)
        val sinX = sin(posePitch)
        val cosZ = cos(poseRoll)
        val sinZ = sin(poseRoll)

        fun project(lx: Float, ly: Float, out: FloatArray, offset: Int) {
            // Rotate around Y, then X, then Z; local z starts at zero.
            val x1 = lx * cosY
            val z1 = -lx * sinY
            val y2 = ly * cosX - z1 * sinX
            val z2 = ly * sinX + z1 * cosX
            val x3 = x1 * cosZ - y2 * sinZ
            val y3 = x1 * sinZ + y2 * cosZ
            val persp = camDist / (camDist - z2)
            val sx = cx + x3 * persp
            val sy = cy + y3 * persp
            out[offset] = sx / viewWidth * 2f - 1f
            out[offset + 1] = 1f - sy / viewHeight * 2f
        }

        val raw = FloatArray(16)
        val fit = !WallpaperCoverFit.useCrop(viewWidth, viewHeight, contentWidth, contentHeight)

        // Full-screen fill behind fitted art: same frame, center-cropped (never stretched).
        val fillUv = WallpaperCoverFit.fillCropUv(viewWidth, viewHeight, contentWidth, contentHeight)
        fun backgroundCorner(x: Float, y: Float, u: Float, v: Float, offset: Int) {
            raw[offset] = x
            raw[offset + 1] = y
            raw[offset + 2] = u
            raw[offset + 3] = if (video) 1f - v else v
        }
        backgroundCorner(-1f, -1f, fillUv.u0, fillUv.v1, 0)
        backgroundCorner(1f, -1f, fillUv.u1, fillUv.v1, 4)
        backgroundCorner(-1f, 1f, fillUv.u0, fillUv.v0, 8)
        backgroundCorner(1f, 1f, fillUv.u1, fillUv.v0, 12)
        backgroundVertices.position(0)
        backgroundVertices.put(raw)
        backgroundVertices.position(0)

        if (fit) {
            val rect = WallpaperCoverFit.fitRect(viewWidth, viewHeight, contentWidth, contentHeight)
            fun artCorner(x: Float, y: Float, u: Float, v: Float, offset: Int) {
                project(x - cx, y - cy, raw, offset)
                raw[offset + 2] = u
                raw[offset + 3] = if (video) 1f - v else v
            }
            // Bottom-left, bottom-right, top-left, top-right; UV origin is top-left.
            artCorner(rect.left, rect.bottom, 0f, 1f, 0)
            artCorner(rect.right, rect.bottom, 1f, 1f, 4)
            artCorner(rect.left, rect.top, 0f, 0f, 8)
            artCorner(rect.right, rect.top, 1f, 0f, 12)
        } else {
            val uv = WallpaperCoverFit.tiltCropUv(viewWidth, viewHeight, contentWidth, contentHeight)
            val halfW = cx * (1f + QUAD_MARGIN)
            val halfH = cy * (1f + QUAD_MARGIN)
            fun corner(lx: Float, ly: Float, offset: Int) {
                val uNorm = (cx + lx) / viewWidth
                val vNorm = (cy + ly) / viewHeight
                val u = (uv.u0 + uNorm * (uv.u1 - uv.u0)).coerceIn(0f, 1f)
                var v = (uv.v0 + vNorm * (uv.v1 - uv.v0)).coerceIn(0f, 1f)
                if (video) v = 1f - v
                project(lx, ly, raw, offset)
                raw[offset + 2] = u
                raw[offset + 3] = v
            }
            corner(-halfW, halfH, 0)
            corner(halfW, halfH, 4)
            corner(-halfW, -halfH, 8)
            corner(halfW, -halfH, 12)
        }
        coverVertices.position(0)
        coverVertices.put(raw)
        coverVertices.position(0)
        return fit
    }

    private fun drawFullscreenFrame() {
        val frame = softwareFrame
        if (frame == null || frame.isRecycled) return
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(fullscreenProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTexture)
        if (softwareFrameDirty) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, frame, 0)
            softwareFrameDirty = false
        }
        GLES20.glUniform1i(GLES20.glGetUniformLocation(fullscreenProgram, "uTexture"), 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(fullscreenProgram, "uDim"), 1f)
        drawFullscreenQuad(fullscreenProgram)
    }

    private fun drawFullscreenQuad(program: Int) {
        val pos = GLES20.glGetAttribLocation(program, "aPosition")
        val uv = GLES20.glGetAttribLocation(program, "aTexCoord")
        fullscreenVertices.position(0)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, fullscreenVertices)
        GLES20.glEnableVertexAttribArray(uv)
        fullscreenVertices.position(2)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 16, fullscreenVertices)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(pos)
        GLES20.glDisableVertexAttribArray(uv)
    }

    private fun bindQuad(vertices: FloatBuffer, pos: Int, uv: Int) {
        vertices.position(0)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, vertices)
        GLES20.glEnableVertexAttribArray(uv)
        vertices.position(2)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 16, vertices)
    }

    private fun unbindQuad(pos: Int, uv: Int) {
        GLES20.glDisableVertexAttribArray(pos)
        GLES20.glDisableVertexAttribArray(uv)
    }

    fun release() {
        started = false
        depthMode = false
        videoVisible = false
        videoFrameAvailable = false
        poster = null
        backdrop = null
        softwareFrame = null
        posterDirty = true
        softwareFrameDirty = true
        videoWidth = 0
        videoHeight = 0
        runCatching { surfaceTexture?.setOnFrameAvailableListener(null) }
        videoSurface?.let { runCatching { it.release() } }
        videoSurface = null
        surfaceTexture?.let { runCatching { it.release() } }
        surfaceTexture = null

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching { EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
        }
        if (videoTexture != 0 || coverTexture != 0 || frameTexture != 0) {
            GLES20.glDeleteTextures(
                3,
                intArrayOf(videoTexture, coverTexture, frameTexture),
                0,
            )
            videoTexture = 0
            coverTexture = 0
            frameTexture = 0
        }
        for (program in intArrayOf(cropImageProgram, cropVideoProgram, fullscreenProgram)) {
            if (program != 0) GLES20.glDeleteProgram(program)
        }
        cropImageProgram = 0
        cropVideoProgram = 0
        fullscreenProgram = 0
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

        /** How far past the screen edge the tilted quad extends. */
        private const val QUAD_MARGIN = 0.16f

        /** Extra center-crop so the tilt never reaches the content's own edge. */
        private const val TILT_ZOOM = WallpaperCoverFit.TILT_ZOOM

        private fun buffer(data: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(data.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(data)
                    position(0)
                }

        private const val FULLSCREEN_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vTexCoord = aTexCoord;
            }
        """

        private const val FULLSCREEN_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            uniform float uDim;
            void main() {
                vec4 color = texture2D(uTexture, vTexCoord);
                gl_FragColor = vec4(color.rgb * uDim, 1.0);
            }
        """

        private const val CROP_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            varying vec2 vRawCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vRawCoord = aTexCoord;
                vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """

        private const val CROP_IMAGE_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            varying vec2 vRawCoord;
            uniform sampler2D uTexture;
            uniform float uDim;
            uniform float uBlur;
            uniform float uFeather;
            vec4 blurred(vec2 uv) {
                vec2 step = vec2(0.006, 0.006);
                vec4 sum = texture2D(uTexture, uv) * 0.20;
                sum += texture2D(uTexture, uv + vec2(step.x, 0.0)) * 0.10;
                sum += texture2D(uTexture, uv - vec2(step.x, 0.0)) * 0.10;
                sum += texture2D(uTexture, uv + vec2(0.0, step.y)) * 0.10;
                sum += texture2D(uTexture, uv - vec2(0.0, step.y)) * 0.10;
                sum += texture2D(uTexture, uv + step) * 0.10;
                sum += texture2D(uTexture, uv - step) * 0.10;
                sum += texture2D(uTexture, uv + vec2(step.x, -step.y)) * 0.10;
                sum += texture2D(uTexture, uv + vec2(-step.x, step.y)) * 0.10;
                return sum;
            }
            void main() {
                vec4 color = uBlur > 0.5 ? blurred(vTexCoord) : texture2D(uTexture, vTexCoord);
                float alpha = 1.0;
                if (uFeather > 0.0) {
                    float edge = min(min(vRawCoord.x, 1.0 - vRawCoord.x), min(vRawCoord.y, 1.0 - vRawCoord.y));
                    alpha = smoothstep(0.0, uFeather, edge);
                }
                gl_FragColor = vec4(color.rgb * uDim, color.a * alpha);
            }
        """

        private const val CROP_VIDEO_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            varying vec2 vRawCoord;
            uniform samplerExternalOES uTexture;
            uniform float uDim;
            uniform float uBlur;
            uniform float uFeather;
            vec4 blurred(vec2 uv) {
                vec2 step = vec2(0.006, 0.006);
                vec4 sum = texture2D(uTexture, uv) * 0.20;
                sum += texture2D(uTexture, uv + vec2(step.x, 0.0)) * 0.10;
                sum += texture2D(uTexture, uv - vec2(step.x, 0.0)) * 0.10;
                sum += texture2D(uTexture, uv + vec2(0.0, step.y)) * 0.10;
                sum += texture2D(uTexture, uv - vec2(0.0, step.y)) * 0.10;
                sum += texture2D(uTexture, uv + step) * 0.10;
                sum += texture2D(uTexture, uv - step) * 0.10;
                sum += texture2D(uTexture, uv + vec2(step.x, -step.y)) * 0.10;
                sum += texture2D(uTexture, uv + vec2(-step.x, step.y)) * 0.10;
                return sum;
            }
            void main() {
                vec4 color = uBlur > 0.5 ? blurred(vTexCoord) : texture2D(uTexture, vTexCoord);
                float alpha = 1.0;
                if (uFeather > 0.0) {
                    float edge = min(min(vRawCoord.x, 1.0 - vRawCoord.x), min(vRawCoord.y, 1.0 - vRawCoord.y));
                    alpha = smoothstep(0.0, uFeather, edge);
                }
                gl_FragColor = vec4(color.rgb * uDim, color.a * alpha);
            }
        """
    }
}
