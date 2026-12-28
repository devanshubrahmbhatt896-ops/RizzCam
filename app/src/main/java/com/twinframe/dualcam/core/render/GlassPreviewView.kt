package com.twinframe.dualcam.core.render

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import com.twinframe.dualcam.core.track.RgbaFrame
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Glass window in preview fractions; [opacity] fades it and [press] swells the rim while dragging. */
data class GlassWindow(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val opacity: Float = 1f,
    val press: Float = 0f,
)

/**
 * Camera preview drawn with OpenGL ES 2.0, so the glass window can refract the live picture on every
 * supported Android version. It also hands out small upright frames for subject tracking, which
 * avoids adding a camera stream that would lower the available recording resolution or frame rate.
 */
class GlassPreviewView(context: Context) : GLSurfaceView(context), Preview.SurfaceProvider {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command ->
        if (Looper.myLooper() == Looper.getMainLooper()) command.run() else mainHandler.post(command)
    }
    private val renderer = Renderer()
    private val density = resources.displayMetrics.density

    @Volatile
    private var attached = false

    /** Null shows the plain preview. */
    @Volatile
    var glass: GlassWindow? = null
        set(value) {
            if (field == value) return
            field = value
            requestRender()
        }

    /** How long after being filmed the visible frame was drawn, or 0 if the camera clock is unknown. */
    @Volatile
    var frameLatencyNs = 0L
        private set

    private val frameRequest = AtomicReference<((RgbaFrame) -> Unit)?>(null)

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /**
     * Delivers the next camera frame, once, on the GL thread.
     */
    fun requestFrame(onFrame: (RgbaFrame) -> Unit) = frameRequest.set(onFrame)

    fun cancelFrameRequest() = frameRequest.set(null)

    override fun onSurfaceRequested(request: SurfaceRequest) {
        queueEvent { renderer.open(request) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
    }

    override fun onDetachedFromWindow() {
        attached = false
        frameRequest.set(null)
        super.onDetachedFromWindow()
    }

    private inner class Renderer : GLSurfaceView.Renderer {
        private var ready = false
        private var waiting: SurfaceRequest? = null
        private var current: SurfaceRequest? = null
        private var texture: SurfaceTexture? = null
        private var textureId = 0
        private var hasFrame = false

        private var copyProgram = 0
        private var glassProgram = 0
        private var smallTexture = 0
        private var framebuffer = 0
        private var smallWidth = 0
        private var smallHeight = 0
        private var width = 1
        private var height = 1

        private val quad = FilmImageProcessor.createFloatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val streamMatrix = FloatArray(16)
        private val uprightMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        private val texMatrix = FloatArray(16)
        private var readBuffer: ByteBuffer? = null

        fun open(request: SurfaceRequest) {
            if (!ready) {
                waiting?.willNotProvideSurface()
                waiting = request
                return
            }
            // A new SurfaceTexture per request: the previous one may still be connected to the camera.
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            val id = ids[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
            setSampling(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
            val opened = SurfaceTexture(id)
            opened.setDefaultBufferSize(request.resolution.width, request.resolution.height)
            opened.setOnFrameAvailableListener({ if (texture === opened) requestRender() }, mainHandler)
            val surface = Surface(opened)

            Matrix.setIdentityM(uprightMatrix, 0)
            request.setTransformationInfoListener(mainExecutor) { info ->
                val matrix = uprightTransform(info)
                queueEvent { if (current === request) matrix.copyInto(uprightMatrix) }
            }
            texture = opened
            textureId = id
            current = request
            hasFrame = false
            request.provideSurface(surface, mainExecutor) {
                surface.release()
                if (attached) {
                    queueEvent {
                        if (texture === opened) {
                            texture = null
                            textureId = 0
                            current = null
                            hasFrame = false
                        }
                        opened.release()
                        GLES20.glDeleteTextures(1, intArrayOf(id), 0)
                    }
                } else {
                    // The GL thread and its context, including the texture, are already gone.
                    opened.release()
                }
            }
        }

        /** The camera normally orients the buffer itself; streams routed through a processor do not. */
        private fun uprightTransform(info: SurfaceRequest.TransformationInfo) = FloatArray(16).also { m ->
            Matrix.setIdentityM(m, 0)
            if (info.hasCameraTransform()) return@also
            Matrix.translateM(m, 0, 0.5f, 0.5f, 0f)
            Matrix.rotateM(m, 0, info.rotationDegrees.toFloat(), 0f, 0f, 1f)
            if (info.isMirroring) Matrix.scaleM(m, 0, -1f, 1f, 1f)
            Matrix.translateM(m, 0, -0.5f, -0.5f, 0f)
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            // Reached again only when Android discarded the context: every GL object is gone.
            val lost = current
            texture = null
            textureId = 0
            current = null
            hasFrame = false
            smallWidth = 0
            smallHeight = 0
            copyProgram = FilmImageProcessor.createProgram(GlassShaders.VERTEX_FLIPPED, GlassShaders.COPY)
            glassProgram = FilmImageProcessor.createProgram(GlassShaders.VERTEX, GlassShaders.GLASS)
            ready = true
            val pending = waiting
            waiting = null
            if (pending != null) open(pending) else if (lost != null) mainHandler.post { lost.invalidate() }
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            this.width = width.coerceAtLeast(1)
            this.height = height.coerceAtLeast(1)
        }

        override fun onDrawFrame(gl: GL10?) {
            val camera = texture
            if (camera != null) {
                try {
                    val before = camera.timestamp
                    camera.updateTexImage()
                    val fresh = camera.timestamp != before
                    if (camera.timestamp != 0L) hasFrame = true
                    if (fresh) measureLatency(camera.timestamp)
                    camera.getTransformMatrix(streamMatrix)
                    if (hasFrame) {
                        draw(fresh)
                        return
                    }
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Camera texture is no longer available", e)
                }
            }
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        }

        private fun measureLatency(filmedNs: Long) {
            // Depending on the device, cameras count time either with or without deep sleep.
            val latency = longArrayOf(SystemClock.elapsedRealtimeNanos() - filmedNs, System.nanoTime() - filmedNs)
                .firstOrNull { it in 0L..MAX_LATENCY_NS } ?: return
            frameLatencyNs = if (frameLatencyNs == 0L) latency else frameLatencyNs + (latency - frameLatencyNs) / 8
        }

        private fun draw(fresh: Boolean) {
            Matrix.multiplyMM(texMatrix, 0, streamMatrix, 0, uprightMatrix, 0)
            val window = glass
            val wanted = if (fresh) frameRequest.getAndSet(null) else null
            if (window != null || wanted != null) drawSmall()
            if (wanted != null) deliver(wanted)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glUseProgram(glassProgram)
            bindCamera(glassProgram)
            uniform("uGlass", window?.opacity ?: 0f)
            if (window != null) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, smallTexture)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(glassProgram, "uSmall"), 1)
                GLES20.glUniform2f(
                    GLES20.glGetUniformLocation(glassProgram, "uSize"), width.toFloat(), height.toFloat(),
                )
                GLES20.glUniform4f(
                    GLES20.glGetUniformLocation(glassProgram, "uRect"),
                    window.left * width, window.top * height, window.width * width, window.height * height,
                )
                uniform("uCorner", CORNER_DP * density)
                uniform("uRim", RIM_DP * density)
                uniform("uPress", window.press)
            }
            quad(glassProgram)
        }

        private fun uniform(name: String, value: Float) =
            GLES20.glUniform1f(GLES20.glGetUniformLocation(glassProgram, name), value)

        private fun bindCamera(program: Int) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uCamera"), 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTexMatrix"), 1, false, texMatrix, 0)
        }

        private fun quad(program: Int) {
            val position = GLES20.glGetAttribLocation(program, "aPosition")
            GLES20.glEnableVertexAttribArray(position)
            GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(position)
        }

        private fun drawSmall() {
            val targetWidth: Int
            val targetHeight: Int
            if (width <= height) {
                targetHeight = SMALL_LONG_EDGE
                targetWidth = (SMALL_LONG_EDGE * width / height).coerceAtLeast(16)
            } else {
                targetWidth = SMALL_LONG_EDGE
                targetHeight = (SMALL_LONG_EDGE * height / width).coerceAtLeast(16)
            }
            if (targetWidth != smallWidth || targetHeight != smallHeight) {
                if (smallWidth != 0) {
                    GLES20.glDeleteTextures(1, intArrayOf(smallTexture), 0)
                    GLES20.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
                }
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                smallTexture = ids[0]
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, smallTexture)
                setSampling(GLES20.GL_TEXTURE_2D)
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, targetWidth, targetHeight, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null,
                )
                GLES20.glGenFramebuffers(1, ids, 0)
                framebuffer = ids[0]
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, smallTexture, 0,
                )
                smallWidth = targetWidth
                smallHeight = targetHeight
                readBuffer = ByteBuffer.allocateDirect(targetWidth * targetHeight * 4).order(ByteOrder.nativeOrder())
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)
            GLES20.glViewport(0, 0, smallWidth, smallHeight)
            GLES20.glUseProgram(copyProgram)
            bindCamera(copyProgram)
            quad(copyProgram)
        }

        private fun deliver(onFrame: (RgbaFrame) -> Unit) {
            val buffer = readBuffer ?: return
            buffer.clear()
            GLES20.glReadPixels(
                0, 0, smallWidth, smallHeight, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer,
            )
            buffer.rewind()
            val pixels = ByteArray(smallWidth * smallHeight * 4)
            buffer.get(pixels)
            onFrame(RgbaFrame(smallWidth, smallHeight, pixels))
        }

        private fun setSampling(target: Int) {
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
    }

    private companion object {
        const val TAG = "GlassPreviewView"
        const val MAX_LATENCY_NS = 500_000_000L
        const val SMALL_LONG_EDGE = 240
        const val CORNER_DP = 12f
        const val RIM_DP = 11f
    }
}
