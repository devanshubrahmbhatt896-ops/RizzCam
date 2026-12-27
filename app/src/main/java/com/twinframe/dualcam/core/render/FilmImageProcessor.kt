package com.twinframe.dualcam.core.render

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import com.twinframe.dualcam.core.model.CameraProfiles
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Offscreen full-resolution analog film processor using EGL14 pbuffer + OpenGL ES 2.0.
 * Safely handles `4096x3072` `ARGB_8888` bitmaps and guarantees EGL/GL cleanup in `finally`.
 */
object FilmImageProcessor {
    private const val TAG = "FilmImageProcessor"

    private val QUAD_VERTICES = floatArrayOf(
        -1f, -1f,
        1f, -1f,
        -1f, 1f,
        1f, 1f,
    )

    // Standard top-left bitmap orientation mapped directly to GL viewport
    private val QUAD_TEX_COORDS = floatArrayOf(
        0f, 0f,
        1f, 0f,
        0f, 1f,
        1f, 1f,
    )

    /**
     * Processes [source] on [Dispatchers.Default] using [params] and returns a new `ARGB_8888`
     * bitmap. Does not recycle [source].
     */
    suspend fun processBitmap(
        source: Bitmap,
        params: FilmShaderParams,
        seed: Float = 0f,
    ): Bitmap = withContext(Dispatchers.Default) {
        require(!source.isRecycled) { "Source bitmap is recycled." }
        val startMs = System.nanoTime()

        val inputArgb = if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val ownsInputCopy = inputArgb !== source

        val width = inputArgb.width
        val height = inputArgb.height

        var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        var program = 0
        var textureId = 0

        try {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display." }

            val version = IntArray(2)
            check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
                "Unable to initialize EGL14."
            }

            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            check(
                EGL14.eglChooseConfig(
                    eglDisplay,
                    configAttribs,
                    0,
                    configs,
                    0,
                    1,
                    numConfigs,
                    0,
                ) && numConfigs[0] > 0 && configs[0] != null,
            ) {
                "No suitable EGL14 pbuffer config found."
            }
            val config = configs[0]!!

            val contextAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
                EGL14.EGL_NONE,
            )
            eglContext = EGL14.eglCreateContext(
                eglDisplay,
                config,
                EGL14.EGL_NO_CONTEXT,
                contextAttribs,
                0,
            )
            check(eglContext != EGL14.EGL_NO_CONTEXT) { "Unable to create EGL14 context." }

            val surfaceAttribs = intArrayOf(
                EGL14.EGL_WIDTH, width,
                EGL14.EGL_HEIGHT, height,
                EGL14.EGL_NONE,
            )
            eglSurface = EGL14.eglCreatePbufferSurface(eglDisplay, config, surfaceAttribs, 0)
            check(eglSurface != EGL14.EGL_NO_SURFACE) {
                "Unable to create EGL14 pbuffer surface (${width}x$height)."
            }

            check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                "eglMakeCurrent failed."
            }

            GLES20.glViewport(0, 0, width, height)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            program = createProgram(
                FilmShaders.FULLSCREEN_VERTEX_SHADER,
                FilmShaders.FRAGMENT_SHADER_2D,
            )
            GLES20.glUseProgram(program)

            textureId = uploadBitmapTexture(inputArgb)

            val vertexBuffer = createFloatBuffer(QUAD_VERTICES)
            val texCoordBuffer = createFloatBuffer(QUAD_TEX_COORDS)

            val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
            val aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
            GLES20.glEnableVertexAttribArray(aTexCoord)
            GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

            val identity = FloatArray(16)
            Matrix.setIdentityM(identity, 0)
            GLES20.glUniformMatrix4fv(
                GLES20.glGetUniformLocation(program, "uTexMatrix"),
                1,
                false,
                identity,
                0,
            )

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)

            bindParamsUniforms(program, params, width.toFloat(), height.toFloat(), seed)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glFinish()

            val pixelBuffer = ByteBuffer.allocateDirect(width * height * 4)
                .order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(
                0,
                0,
                width,
                height,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                pixelBuffer,
            )
            pixelBuffer.rewind()

            val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            output.copyPixelsFromBuffer(pixelBuffer)

            val elapsedMs = (System.nanoTime() - startMs) / 1_000_000.0
            Log.i(
                TAG,
                "Processed ${width}x$height frame in ${"%.1f".format(elapsedMs)} ms " +
                    "(grain=${params.grainStrength}, halation=${params.halationStrength}, vignette=${params.vignetteStrength})",
            )
            output
        } finally {
            if (textureId != 0 && eglContext != EGL14.EGL_NO_CONTEXT) {
                GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
            }
            if (program != 0 && eglContext != EGL14.EGL_NO_CONTEXT) {
                GLES20.glDeleteProgram(program)
            }
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface)
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(eglDisplay, eglContext)
                }
                EGL14.eglReleaseThread()
                EGL14.eglTerminate(eglDisplay)
            }
            if (ownsInputCopy && !inputArgb.isRecycled) {
                inputArgb.recycle()
            }
        }
    }

    /**
     * Lightweight debug smoke check verifying [RC_35], [CCD_02], and [F_1600] render cleanly
     * through the EGL14/GLES2 pipeline without leaking bitmaps.
     */
    suspend fun runSmokeCheck() {
        val sample = Bitmap.createBitmap(256, 192, Bitmap.Config.ARGB_8888)
        sample.eraseColor(0xFF7A8899.toInt())
        val profiles = listOf(
            CameraProfiles.RC_35,
            CameraProfiles.CCD_02,
            CameraProfiles.F_1600,
        )
        try {
            profiles.forEachIndexed { idx, profile ->
                val out = processBitmap(sample, profile.toShaderParams(), seed = idx + 1f)
                Log.i(TAG, "SmokeCheck PASS profile=${profile.id} out=${out.width}x${out.height}")
                out.recycle()
            }
        } catch (e: Exception) {
            Log.e(TAG, "SmokeCheck FAIL", e)
        } finally {
            if (!sample.isRecycled) {
                sample.recycle()
            }
        }
    }

    internal fun bindParamsUniforms(
        program: Int,
        params: FilmShaderParams,
        width: Float,
        height: Float,
        time: Float,
    ) {
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uExposure"), params.exposureOffset)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uContrast"), params.contrast)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uSaturation"), params.saturation)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uWarmth"), params.warmth)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uTint"), params.tint)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uShadowLift"), params.shadowLift)
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uHighlightRolloff"),
            params.highlightRolloff,
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uGrain"), params.grainStrength)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uHalation"), params.halationStrength)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uVignette"), params.vignetteStrength)
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uChromaticAberration"),
            params.chromaticAberration,
        )
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uResolution"), width, height)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uTime"), time)
    }

    internal fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        check(program != 0) { "glCreateProgram failed." }
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)
        if (linkStatus[0] == 0) {
            val infoLog = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw IllegalStateException("Program link failed: $infoLog")
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        check(shader != 0) { "glCreateShader($type) failed." }
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val infoLog = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("Shader compile failed ($type): $infoLog")
        }
        return shader
    }

    private fun uploadBitmapTexture(bitmap: Bitmap): Int {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        val texId = textures[0]
        check(texId != 0) { "glGenTextures failed." }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        return texId
    }

    internal fun createFloatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }
}
