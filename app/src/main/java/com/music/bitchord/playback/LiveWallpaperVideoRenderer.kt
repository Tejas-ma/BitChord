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
import kotlin.math.min

/**
 * The wallpaper's OpenGL renderer.
 *
 * The live wallpaper surface belongs to EGL for its whole life, so no Canvas is
 * ever locked on it: a Surface locked for Canvas keeps the CPU producer
 * connected and can never be handed to EGL afterwards. Everything the software
 * painter draws is drawn into an offscreen bitmap and uploaded as a texture
 * instead.
 *
 * In animated live-cover mode the clip plays on a rounded card in perspective.
 * Behind the card the same cover is drawn blurred and dimmed. The card has a
 * soft shadow, a slow idle sway and a small tilt from the gravity sensor. The
 * card sits between the lock-screen clock at the top and the lyrics area at
 * the bottom, so both stay clear.
 *
 * When there is no clip, the decoder failed, or playback is paused, the card
 * shows the still cover instead. In the other live modes (live lyrics, reduce
 * motion, battery saver or heat limits) the full software frame is drawn
 * through the same renderer. Everything is owned by the engine that created
 * it; [release] tears down the EGL surface, context, textures and the
 * [SurfaceTexture].
 */
internal class LiveWallpaperVideoRenderer(
    private val onSurfaceReady: (Surface) -> Unit,
    private val onFrameAvailable: () -> Unit,
) {

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var depthProgram = 0
    private var imageCardProgram = 0
    private var videoCardProgram = 0
    private var fullscreenProgram = 0
    private var shadowProgram = 0

    private var videoTexture = 0
    private var coverTexture = 0
    private var frameTexture = 0
    private var backdropTexture = 0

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

    /** Still cover shown on the card while no video frame is drawn. */
    private var poster: Bitmap? = null
    private var posterDirty = true

    /** Blurred, dimmed copy of the cover behind the card. */
    private var backdrop: Bitmap? = null
    private var backdropDirty = true

    /** The full software frame used outside animated depth mode. */
    private var softwareFrame: Bitmap? = null
    private var softwareFrameDirty = true

    /** Card pose, in radians. */
    private var poseYaw = 0f
    private var posePitch = 0f
    private var poseRoll = 0f

    private val poseMatrix = FloatArray(16)
    private val identityMatrix = FloatArray(16)

    private val fullscreenVertices = buffer(
        floatArrayOf(
            -1f, -1f, 0f, 1f,
            1f, -1f, 1f, 1f,
            -1f, 1f, 0f, 0f,
            1f, 1f, 1f, 0f,
        ),
    )

    private val cardVertices = buffer(FloatArray(16))
    private val shadowVertices = buffer(FloatArray(16))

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
        imageCardProgram = buildProgram(CARD_VERTEX_SHADER, CARD_IMAGE_FRAGMENT_SHADER)
        videoCardProgram = buildProgram(CARD_VIDEO_VERTEX_SHADER, CARD_VIDEO_FRAGMENT_SHADER)
        shadowProgram = buildProgram(SHADOW_VERTEX_SHADER, SHADOW_FRAGMENT_SHADER)
        if (fullscreenProgram == 0 || imageCardProgram == 0 ||
            videoCardProgram == 0 || shadowProgram == 0
        ) {
            release()
            return false
        }

        val textures = IntArray(4)
        GLES20.glGenTextures(4, textures, 0)
        videoTexture = textures[0]
        coverTexture = textures[1]
        frameTexture = textures[2]
        backdropTexture = textures[3]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        for (texture in intArrayOf(coverTexture, frameTexture, backdropTexture)) {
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

    /** Shows the decoder's picture on the card instead of the still cover. */
    fun setVideoVisible(visible: Boolean) {
        videoVisible = visible
    }

    /** The still cover, shown on the card while no video frame is drawn. */
    fun setPoster(bitmap: Bitmap?) {
        if (poster !== bitmap) {
            poster = bitmap
            posterDirty = true
        }
    }

    /** The blurred, dimmed cover behind the card. */
    fun setBackdrop(bitmap: Bitmap?) {
        if (backdrop !== bitmap) {
            backdrop = bitmap
            backdropDirty = true
        }
    }

    /** The complete software frame, used outside animated depth mode. */
    fun setSoftwareFrame(bitmap: Bitmap?) {
        if (softwareFrame !== bitmap) {
            softwareFrame = bitmap
        }
        softwareFrameDirty = true
    }

    /** Card yaw, pitch and roll in radians. */
    fun setPose(yaw: Float, pitch: Float, roll: Float) {
        poseYaw = yaw
        posePitch = pitch
        poseRoll = roll
    }

    /** Draws the current frame: a depth card in animated mode, else the still frame. */
    fun draw() {
        if (!started) return
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        GLES20.glViewport(0, 0, viewWidth, viewHeight)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glClearColor(0.043f, 0.043f, 0.051f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (depthMode) drawDepthCard() else drawFullscreenFrame()

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun drawDepthCard() {
        // Blurred, dimmed static cover fills the panel behind the card.
        val wash = backdrop
        if (wash != null && !wash.isRecycled) {
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glUseProgram(fullscreenProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, backdropTexture)
            if (backdropDirty) {
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, wash, 0)
                backdropDirty = false
            }
            GLES20.glUniform1i(GLES20.glGetUniformLocation(fullscreenProgram, "uTexture"), 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(fullscreenProgram, "uDim"), 0.46f)
            drawFullscreenQuad(fullscreenProgram)
        }

        val side = cardSide()
        // Soft shadow behind the card.
        projectCard(shadowVertices, side, scale = 1.10f, offsetX = 0.015f, offsetY = 0.075f)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUseProgram(shadowProgram)
        val shadowPos = GLES20.glGetAttribLocation(shadowProgram, "aPosition")
        val shadowUv = GLES20.glGetAttribLocation(shadowProgram, "aTexCoord")
        bindQuad(shadowProgram, shadowVertices, shadowPos, shadowUv)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(shadowProgram, "uStrength"), 0.52f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        unbindQuad(shadowProgram, shadowPos, shadowUv)

        // The card itself: video when a frame is available, else the still cover.
        projectCard(cardVertices, side, scale = 1f, offsetX = 0f, offsetY = 0f)
        val showVideo = videoVisible && videoWidth > 0 && videoHeight > 0 &&
            videoFrameAvailable && surfaceTexture != null
        if (showVideo) {
            val texture = surfaceTexture
            val texMatrix = FloatArray(16)
            runCatching { texture?.updateTexImage() }
            texture?.getTransformMatrix(texMatrix)
            val viewAspect = 1f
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
            GLES20.glUseProgram(videoCardProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexture)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(videoCardProgram, "uTexture"), 0)
            GLES20.glUniformMatrix4fv(
                GLES20.glGetUniformLocation(videoCardProgram, "uTexMatrix"),
                1,
                false,
                texMatrix,
                0,
            )
            GLES20.glUniform2f(GLES20.glGetUniformLocation(videoCardProgram, "uCrop"), cropX, cropY)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoCardProgram, "uRadius"), CARD_RADIUS)
            val pos = GLES20.glGetAttribLocation(videoCardProgram, "aPosition")
            val uv = GLES20.glGetAttribLocation(videoCardProgram, "aTexCoord")
            bindQuad(videoCardProgram, cardVertices, pos, uv)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            unbindQuad(videoCardProgram, pos, uv)
        } else {
            val cover = poster
            if (cover != null && !cover.isRecycled) {
                val texMatrix = FloatArray(16)
                Matrix.setIdentityM(texMatrix, 0)
                val coverAspect = cover.width.toFloat() / cover.height.toFloat()
                val cropX = if (coverAspect > 1f) 1f / coverAspect else 1f
                val cropY = if (coverAspect < 1f) coverAspect else 1f
                GLES20.glUseProgram(imageCardProgram)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, coverTexture)
                if (posterDirty) {
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, cover, 0)
                    posterDirty = false
                }
                GLES20.glUniform1i(GLES20.glGetUniformLocation(imageCardProgram, "uTexture"), 0)
                GLES20.glUniformMatrix4fv(
                    GLES20.glGetUniformLocation(imageCardProgram, "uTexMatrix"),
                    1,
                    false,
                    texMatrix,
                    0,
                )
                GLES20.glUniform2f(GLES20.glGetUniformLocation(imageCardProgram, "uCrop"), cropX, cropY)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(imageCardProgram, "uRadius"), CARD_RADIUS)
                val pos = GLES20.glGetAttribLocation(imageCardProgram, "aPosition")
                val uv = GLES20.glGetAttribLocation(imageCardProgram, "aTexCoord")
                bindQuad(imageCardProgram, cardVertices, pos, uv)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                unbindQuad(imageCardProgram, pos, uv)
            }
        }
        GLES20.glDisable(GLES20.GL_BLEND)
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

    private fun bindQuad(program: Int, vertices: FloatBuffer, pos: Int, uv: Int) {
        vertices.position(0)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, vertices)
        GLES20.glEnableVertexAttribArray(uv)
        vertices.position(2)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 16, vertices)
    }

    private fun unbindQuad(@Suppress("UNUSED_PARAMETER") program: Int, pos: Int, uv: Int) {
        GLES20.glDisableVertexAttribArray(pos)
        GLES20.glDisableVertexAttribArray(uv)
    }

    /**
     * Size of the floating card. It stays below the lock-screen clock and above
     * the lyrics area, never filling either band.
     */
    private fun cardSide(): Float = min(viewWidth * 0.64f, viewHeight * 0.46f)

    /**
     * Projects the card's four corners into clip space after the idle sway and
     * gravity tilt. The perspective camera sits behind the card, so the nearer
     * edge grows slightly as the card turns.
     */
    private fun projectCard(
        out: FloatBuffer,
        side: Float,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
    ) {
        val half = side * 0.5f * scale
        val cx = viewWidth * 0.5f + offsetX * side
        val cy = viewHeight * 0.56f + offsetY * side
        val camDist = side * 3.2f

        val cosY = kotlin.math.cos(poseYaw)
        val sinY = kotlin.math.sin(poseYaw)
        val cosX = kotlin.math.cos(posePitch)
        val sinX = kotlin.math.sin(posePitch)
        val cosZ = kotlin.math.cos(poseRoll)
        val sinZ = kotlin.math.sin(poseRoll)

        fun projectCorner(lx: Float, ly: Float): Pair<Float, Float> {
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
            return (sx / viewWidth * 2f - 1f) to (1f - sy / viewHeight * 2f)
        }

        // Bottom-left, bottom-right, top-left, top-right; UV origin is top-left.
        val bl = projectCorner(-half, half)
        val br = projectCorner(half, half)
        val tl = projectCorner(-half, -half)
        val tr = projectCorner(half, -half)

        out.position(0)
        out.put(bl.first); out.put(bl.second); out.put(0f); out.put(1f)
        out.put(br.first); out.put(br.second); out.put(1f); out.put(1f)
        out.put(tl.first); out.put(tl.second); out.put(0f); out.put(0f)
        out.put(tr.first); out.put(tr.second); out.put(1f); out.put(0f)
        out.position(0)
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
        backdropDirty = true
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
        if (videoTexture != 0 || coverTexture != 0 || frameTexture != 0 || backdropTexture != 0) {
            GLES20.glDeleteTextures(
                4,
                intArrayOf(videoTexture, coverTexture, frameTexture, backdropTexture),
                0,
            )
            videoTexture = 0
            coverTexture = 0
            frameTexture = 0
            backdropTexture = 0
        }
        for (program in intArrayOf(depthProgram, imageCardProgram, videoCardProgram, fullscreenProgram, shadowProgram)) {
            if (program != 0) GLES20.glDeleteProgram(program)
        }
        depthProgram = 0
        imageCardProgram = 0
        videoCardProgram = 0
        fullscreenProgram = 0
        shadowProgram = 0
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

        /** Corner radius of the floating card, in half-card units. */
        private const val CARD_RADIUS = 0.17f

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

        private const val SHADOW_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vUv;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vUv = aTexCoord;
            }
        """

        private const val SHADOW_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vUv;
            uniform float uStrength;
            void main() {
                vec2 p = abs(vUv - 0.5) * 2.0;
                float radius = 0.17;
                vec2 q = p - (1.0 - radius);
                float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
                float alpha = (1.0 - smoothstep(-0.35, 0.55, d)) * uStrength;
                gl_FragColor = vec4(0.0, 0.0, 0.0, alpha);
            }
        """

        private const val CARD_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            uniform vec2 uCrop;
            varying vec2 vUv;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vUv = aTexCoord;
                vec2 cropped = (aTexCoord - 0.5) * uCrop + 0.5;
                vTexCoord = (uTexMatrix * vec4(cropped, 0.0, 1.0)).xy;
            }
        """

        private const val CARD_IMAGE_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vUv;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            uniform float uRadius;
            void main() {
                vec2 p = abs(vUv - 0.5) * 2.0;
                vec2 q = p - (1.0 - uRadius);
                float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uRadius;
                float alpha = 1.0 - smoothstep(-0.012, 0.012, d);
                if (alpha <= 0.001) discard;
                vec4 color = texture2D(uTexture, vTexCoord);
                gl_FragColor = vec4(color.rgb, color.a * alpha);
            }
        """

        private const val CARD_VIDEO_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            uniform vec2 uCrop;
            varying vec2 vUv;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vUv = aTexCoord;
                vec2 cropped = (aTexCoord - 0.5) * uCrop + 0.5;
                vTexCoord = (uTexMatrix * vec4(cropped, 0.0, 1.0)).xy;
            }
        """

        private const val CARD_VIDEO_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vUv;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexture;
            uniform float uRadius;
            void main() {
                vec2 p = abs(vUv - 0.5) * 2.0;
                vec2 q = p - (1.0 - uRadius);
                float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uRadius;
                float alpha = 1.0 - smoothstep(-0.012, 0.012, d);
                if (alpha <= 0.001) discard;
                vec4 color = texture2D(uTexture, vTexCoord);
                gl_FragColor = vec4(color.rgb, color.a * alpha);
            }
        """
    }
}
