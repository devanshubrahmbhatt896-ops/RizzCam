package com.twinframe.dualcam.core.render

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.twinframe.dualcam.core.model.CameraProfiles
import java.io.IOException

enum class RetroVideoMode {
    FILM_8MM,
    VHS_DCR,
}

/**
 * Custom Media3 [GlEffect] applying time-varying analog retro video shaders
 * (`8mm Film` and `VHS / DCR`) using `presentationTimeUs` during Transformer export.
 */
@UnstableApi
class RetroVideoGlEffect(
    private val mode: RetroVideoMode,
    private val params: FilmShaderParams,
) : GlEffect {

    override fun toGlShaderProgram(
        context: Context,
        useHdr: Boolean,
    ): GlShaderProgram {
        return RetroVideoShaderProgram(useHdr = useHdr, mode = mode, params = params)
    }

    companion object {
        fun forProfileId(profileId: String, params: FilmShaderParams): RetroVideoGlEffect {
            val mode = when (profileId) {
                CameraProfiles.VHS_DCR.id -> RetroVideoMode.VHS_DCR
                else -> RetroVideoMode.FILM_8MM
            }
            return RetroVideoGlEffect(mode = mode, params = params)
        }
    }
}

@UnstableApi
private class RetroVideoShaderProgram(
    useHdr: Boolean,
    private val mode: RetroVideoMode,
    private val params: FilmShaderParams,
) : BaseGlShaderProgram(useHdr, /* inputTexturePoolCapacity= */ 1) {

    private var glProgram: GlProgram? = null
    private var outputWidth: Int = 1
    private var outputHeight: Int = 1

    private fun ensureProgram(): GlProgram {
        glProgram?.let { return it }
        try {
            val program = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            program.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
            glProgram = program
            return program
        } catch (e: IOException) {
            throw VideoFrameProcessingException(e)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        outputWidth = inputWidth.coerceAtLeast(1)
        outputHeight = inputHeight.coerceAtLeast(1)
        return Size(outputWidth, outputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val program = ensureProgram()
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)

            val timeSec = (presentationTimeUs.toDouble() / 1_000_000.0).toFloat()
            program.setFloatUniform("uTime", timeSec)
            program.setFloatsUniform(
                "uResolution",
                floatArrayOf(outputWidth.toFloat(), outputHeight.toFloat()),
            )
            program.setIntUniform("uMode", if (mode == RetroVideoMode.VHS_DCR) 1 else 0)
            program.setFloatUniform("uExposure", params.exposureOffset)
            program.setFloatUniform("uContrast", params.contrast)
            program.setFloatUniform("uSaturation", params.saturation)
            program.setFloatUniform("uWarmth", params.warmth)
            program.setFloatUniform("uTint", params.tint)
            program.setFloatUniform("uShadowLift", params.shadowLift)
            program.setFloatUniform("uHighlightRolloff", params.highlightRolloff)
            program.setFloatUniform("uGrain", params.grainStrength)
            program.setFloatUniform("uHalation", params.halationStrength)
            program.setFloatUniform("uVignette", params.vignetteStrength)
            program.setFloatUniform("uChroma", params.chromaticAberration)

            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            glProgram?.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        } finally {
            glProgram = null
        }
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aFramePosition;
                vTexCoord = (aFramePosition.xy + 1.0) * 0.5;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform float uTime;
            uniform vec2 uResolution;
            uniform int uMode;
            uniform float uExposure;
            uniform float uContrast;
            uniform float uSaturation;
            uniform float uWarmth;
            uniform float uTint;
            uniform float uShadowLift;
            uniform float uHighlightRolloff;
            uniform float uGrain;
            uniform float uHalation;
            uniform float uVignette;
            uniform float uChroma;
            varying vec2 vTexCoord;

            float hash12(vec2 p) {
                vec3 p3 = fract(vec3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            vec3 sampleWithChroma(vec2 uv, float shift) {
                vec2 offset = vec2(shift, 0.0);
                float r = texture2D(uTexSampler, clamp(uv + offset, 0.0, 1.0)).r;
                float g = texture2D(uTexSampler, clamp(uv, 0.0, 1.0)).g;
                float b = texture2D(uTexSampler, clamp(uv - offset, 0.0, 1.0)).b;
                return vec3(r, g, b);
            }

            void main() {
                vec2 uv = vTexCoord;
                float chromaShift = (uMode == 1) ? (uChroma * 0.012) : 0.0;
                vec3 color = (chromaShift > 0.0001)
                    ? sampleWithChroma(uv, chromaShift)
                    : texture2D(uTexSampler, uv).rgb;

                // Soft highlight halation (simple 4-tap bloom around bright pixels)
                if (uHalation > 0.001) {
                    vec2 px = (1.0 / max(uResolution, vec2(1.0))) * 4.0;
                    vec3 h1 = texture2D(uTexSampler, clamp(uv + vec2(px.x, 0.0), 0.0, 1.0)).rgb;
                    vec3 h2 = texture2D(uTexSampler, clamp(uv - vec2(px.x, 0.0), 0.0, 1.0)).rgb;
                    vec3 h3 = texture2D(uTexSampler, clamp(uv + vec2(0.0, px.y), 0.0, 1.0)).rgb;
                    vec3 h4 = texture2D(uTexSampler, clamp(uv - vec2(0.0, px.y), 0.0, 1.0)).rgb;
                    vec3 blur = (h1 + h2 + h3 + h4) * 0.25;
                    float lumB = dot(blur, vec3(0.299, 0.587, 0.114));
                    float mask = smoothstep(0.68, 1.0, lumB);
                    vec3 warmGlow = blur * vec3(1.12, 0.92, 0.78) * mask * uHalation * 0.55;
                    color = clamp(color + warmGlow, 0.0, 1.0);
                }

                // Exposure
                color *= pow(2.0, uExposure);

                // Warmth & Tint
                color.r += uWarmth * 0.20;
                color.b -= uWarmth * 0.20;
                color.g += uTint * 0.14;

                // Contrast around mid-grey
                color = (color - 0.5) * uContrast + 0.5;

                // Shadow lift
                color = mix(vec3(uShadowLift * 0.55), vec3(1.0), clamp(color, 0.0, 1.0));

                // Highlight roll-off
                float luma = dot(color, vec3(0.299, 0.587, 0.114));
                color = mix(color, color / (1.0 + color * uHighlightRolloff * 0.55), smoothstep(0.55, 1.0, luma));

                // Saturation
                float gray = dot(color, vec3(0.299, 0.587, 0.114));
                color = mix(vec3(gray), color, uSaturation);

                // 8mm subtle brightness flicker
                if (uMode == 0) {
                    float flicker = 1.0 + sin(uTime * 19.0) * 0.018 + (hash12(vec2(floor(uTime * 18.0), 3.7)) - 0.5) * 0.025;
                    color *= flicker;
                }

                // VHS subtle horizontal CRT scanlines
                if (uMode == 1) {
                    float scan = sin(uv.y * uResolution.y * 1.15) * 0.045;
                    color -= scan;
                }

                // Animated film/video grain
                if (uGrain > 0.001) {
                    vec2 grainCoord = floor(uv * uResolution * 0.75) + vec2(uTime * 61.3, uTime * 37.9);
                    float n = (hash12(grainCoord) - 0.5) * uGrain * 0.22;
                    color += vec3(n);
                }

                // Smooth radial vignette
                vec2 centered = uv - 0.5;
                float dist = length(centered * vec2(1.05, 1.0));
                float vig = 1.0 - smoothstep(0.38, 0.86, dist) * uVignette;
                color *= vig;

                gl_FragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
            }
        """
    }
}
