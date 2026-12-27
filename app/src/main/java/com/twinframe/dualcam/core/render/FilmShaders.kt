package com.twinframe.dualcam.core.render

/**
 * Shared OpenGL ES 2.0 shaders for real-time OES preview and offscreen 2D bitmap grading.
 */
internal object FilmShaders {
    const val FULLSCREEN_VERTEX_SHADER = """
        attribute vec4 aPosition;
        attribute vec2 aTexCoord;
        uniform mat4 uTexMatrix;
        varying vec2 vTexCoord;

        void main() {
            gl_Position = aPosition;
            vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
        }
    """

    private fun fragmentShaderBody(samplerDeclaration: String): String = """
        precision highp float;

        $samplerDeclaration
        varying vec2 vTexCoord;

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
        uniform float uChromaticAberration;
        uniform vec2 uResolution;
        uniform float uTime;

        float luma(vec3 c) {
            return dot(c, vec3(0.2126, 0.7152, 0.0722));
        }

        // High-frequency hash for fine analog monochrome grain
        float hash12(vec2 p) {
            vec3 p3 = fract(vec3(p.xyx) * 0.1031);
            p3 += dot(p3, p3.yzx + 33.33);
            return fract((p3.x + p3.y) * p3.z);
        }

        vec3 sampleScene(vec2 uv) {
            return texture2D(uTexture, clamp(uv, 0.0, 1.0)).rgb;
        }

        void main() {
            vec2 centered = vTexCoord - 0.5;
            float dist = length(centered);

            // Subtle radial chromatic aberration near edges
            vec3 color;
            if (uChromaticAberration > 0.0001) {
                vec2 caOffset = centered * dist * (uChromaticAberration * 0.025);
                float r = sampleScene(vTexCoord + caOffset).r;
                float g = sampleScene(vTexCoord).g;
                float b = sampleScene(vTexCoord - caOffset).b;
                color = vec3(r, g, b);
            } else {
                color = sampleScene(vTexCoord);
            }

            // Soft halation glow around bright highlights
            if (uHalation > 0.001) {
                vec2 texel = (1.0 / max(uResolution, vec2(1.0))) * 4.5;
                vec3 bloom = vec3(0.0);
                bloom += max(sampleScene(vTexCoord + vec2( texel.x,  0.0)) - 0.72, 0.0);
                bloom += max(sampleScene(vTexCoord + vec2(-texel.x,  0.0)) - 0.72, 0.0);
                bloom += max(sampleScene(vTexCoord + vec2( 0.0,  texel.y)) - 0.72, 0.0);
                bloom += max(sampleScene(vTexCoord + vec2( 0.0, -texel.y)) - 0.72, 0.0);
                bloom += max(sampleScene(vTexCoord + vec2( texel.x,  texel.y) * 1.4) - 0.76, 0.0);
                bloom += max(sampleScene(vTexCoord + vec2(-texel.x,  texel.y) * 1.4) - 0.76, 0.0);
                bloom += max(sampleScene(vTexCoord + vec2( texel.x, -texel.y) * 1.4) - 0.76, 0.0);
                bloom += max(sampleScene(vTexCoord + vec2(-texel.x, -texel.y) * 1.4) - 0.76, 0.0);
                bloom *= 0.125;
                vec3 halationTint = vec3(1.0, 0.36, 0.14);
                vec3 glow = bloom * halationTint * (uHalation * 1.8);
                // Screen blend
                color = 1.0 - (1.0 - color) * (1.0 - clamp(glow, 0.0, 1.0));
            }

            // Exposure
            color *= exp2(uExposure);

            // Soft analog highlight roll-off
            if (uHighlightRolloff > 0.001) {
                float k = uHighlightRolloff * 1.1;
                color = (color * (1.0 + k)) / (1.0 + color * k);
            }

            // Contrast around mid-grey
            color = (color - 0.5) * uContrast + 0.5;
            color = max(color, 0.0);

            // Shadow lift for faded film blacks
            float y = clamp(luma(color), 0.0, 1.0);
            float shadowWeight = (1.0 - y) * (1.0 - y);
            color += vec3(uShadowLift) * shadowWeight;

            // Warmth (red/blue balance) and tint (green/magenta shift)
            color.r += uWarmth * 0.075 - uTint * 0.025;
            color.g += uTint * 0.055;
            color.b -= uWarmth * 0.075 + uTint * 0.025;

            // Saturation
            float finalY = luma(color);
            color = mix(vec3(finalY), color, uSaturation);

            // Radial lens vignette
            if (uVignette > 0.001) {
                float vig = smoothstep(0.42, 1.05, dist * 1.35);
                color *= mix(1.0, 1.0 - uVignette * 0.72, vig);
            }

            // Fine resolution-scaled monochrome analog film grain
            if (uGrain > 0.001) {
                float scale = max(1.0, min(uResolution.x, uResolution.y) / 960.0);
                vec2 grainCoord = floor(vTexCoord * uResolution / scale) + vec2(uTime * 13.37, uTime * 7.91);
                float n = (hash12(grainCoord) + hash12(grainCoord + 17.31)) - 1.0;
                float midWeight = 0.55 + 0.45 * (1.0 - abs(finalY * 2.0 - 1.0));
                color += vec3(n * uGrain * 0.11 * midWeight);
            }

            gl_FragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
        }
    """

    val FRAGMENT_SHADER_2D: String = fragmentShaderBody("uniform sampler2D uTexture;")

    val FRAGMENT_SHADER_OES: String = """
        #extension GL_OES_EGL_image_external : require
    """.trimIndent() + "\n" + fragmentShaderBody("uniform samplerExternalOES uTexture;")
}
