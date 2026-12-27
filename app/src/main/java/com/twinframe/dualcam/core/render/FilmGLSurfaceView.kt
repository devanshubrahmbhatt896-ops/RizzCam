package com.twinframe.dualcam.core.render

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import android.util.AttributeSet
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Real-time OpenGL ES 2.0 preview surface ready to attach to a CameraX `Preview` `SurfaceTexture`
 * using the shared [FilmShaderParams] uniforms.
 */
class FilmGLSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : GLSurfaceView(context, attrs) {

    private val renderer = FilmGLRenderer(onRequestRender = ::requestRender)

    var onSurfaceTextureReady: ((SurfaceTexture) -> Unit)?
        get() = renderer.onSurfaceTextureReady
        set(value) {
            renderer.onSurfaceTextureReady = value
        }

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setShaderParams(params: FilmShaderParams) {
        renderer.params = params
        requestRender()
    }

    fun release() {
        queueEvent { renderer.release() }
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    private class FilmGLRenderer(
        private val onRequestRender: () -> Unit,
    ) : Renderer {
        @Volatile
        var params: FilmShaderParams = FilmShaderParams()

        var onSurfaceTextureReady: ((SurfaceTexture) -> Unit)? = null

        private var program = 0
        private var oesTextureId = 0
        private var surfaceTexture: SurfaceTexture? = null
        private var viewportWidth = 1
        private var viewportHeight = 1
        private val texMatrix = FloatArray(16)
        private val startTimeMs = SystemClock.uptimeMillis()

        private val vertexBuffer: FloatBuffer = FilmImageProcessor.createFloatBuffer(
            floatArrayOf(
                -1f, -1f,
                1f, -1f,
                -1f, 1f,
                1f, 1f,
            ),
        )
        private val texCoordBuffer: FloatBuffer = FilmImageProcessor.createFloatBuffer(
            floatArrayOf(
                0f, 0f,
                1f, 0f,
                0f, 1f,
                1f, 1f,
            ),
        )

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            Matrix.setIdentityM(texMatrix, 0)
            program = FilmImageProcessor.createProgram(
                FilmShaders.FULLSCREEN_VERTEX_SHADER,
                FilmShaders.FRAGMENT_SHADER_OES,
            )

            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            oesTextureId = textures[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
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

            val st = SurfaceTexture(oesTextureId).apply {
                setOnFrameAvailableListener { onRequestRender() }
            }
            surfaceTexture = st
            onSurfaceTextureReady?.invoke(st)
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            viewportWidth = width.coerceAtLeast(1)
            viewportHeight = height.coerceAtLeast(1)
            GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
        }

        override fun onDrawFrame(gl: GL10?) {
            val st = surfaceTexture ?: return
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)

            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)

            val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
            val aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
            GLES20.glEnableVertexAttribArray(aTexCoord)
            GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

            GLES20.glUniformMatrix4fv(
                GLES20.glGetUniformLocation(program, "uTexMatrix"),
                1,
                false,
                texMatrix,
                0,
            )

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)

            val elapsedSec = (SystemClock.uptimeMillis() - startTimeMs) / 1000f
            FilmImageProcessor.bindParamsUniforms(
                program = program,
                params = params,
                width = viewportWidth.toFloat(),
                height = viewportHeight.toFloat(),
                time = elapsedSec,
            )

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        fun release() {
            surfaceTexture?.setOnFrameAvailableListener(null)
            surfaceTexture?.release()
            surfaceTexture = null
            if (oesTextureId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
                oesTextureId = 0
            }
            if (program != 0) {
                GLES20.glDeleteProgram(program)
                program = 0
            }
        }
    }
}
