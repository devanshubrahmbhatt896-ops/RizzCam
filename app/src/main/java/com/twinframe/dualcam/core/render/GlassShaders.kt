package com.twinframe.dualcam.core.render

/** Shaders for [GlassPreviewView]: a plain copy and a refractive glass window over the live camera. */
internal object GlassShaders {
    const val VERTEX = """
        attribute vec4 aPosition;
        varying highp vec2 vUv;
        void main() {
            gl_Position = aPosition;
            // Origin at the top-left, matching Compose and crop coordinates.
            vUv = vec2(aPosition.x * 0.5 + 0.5, 0.5 - aPosition.y * 0.5);
        }
    """

    /** Writes rows bottom-up so that glReadPixels returns the top row first. */
    const val VERTEX_FLIPPED = """
        attribute vec4 aPosition;
        varying highp vec2 vUv;
        void main() {
            gl_Position = aPosition;
            vUv = vec2(aPosition.x * 0.5 + 0.5, aPosition.y * 0.5 + 0.5);
        }
    """

    private const val SCENE = """
        #extension GL_OES_EGL_image_external : require
        precision highp float;
        varying highp vec2 vUv;
        uniform samplerExternalOES uCamera;
        uniform mat4 uTexMatrix;
        vec3 scene(vec2 uv) {
            vec2 c = clamp(uv, 0.0, 1.0);
            return texture2D(uCamera, (uTexMatrix * vec4(c.x, 1.0 - c.y, 0.0, 1.0)).xy).rgb;
        }
    """

    val COPY = SCENE.trimIndent() + "\n" + """
        void main() { gl_FragColor = vec4(scene(vUv), 1.0); }
    """.trimIndent()

    /**
     * The picture inside the window is untouched, so what is seen is exactly what is recorded. The
     * glass is a bevelled rim around the outside, and everything beyond it is frosted and dimmed.
     */
    val GLASS = SCENE.trimIndent() + "\n" + """
        uniform sampler2D uSmall;
        uniform vec2 uSize;
        uniform vec4 uRect;
        uniform float uCorner;
        uniform float uRim;
        uniform float uGlass;
        uniform float uPress;

        float roundedBox(vec2 q, vec2 halfSize, float r) {
            vec2 w = abs(q) - (halfSize - r);
            return length(max(w, 0.0)) + min(max(w.x, w.y), 0.0) - r;
        }

        vec2 outwardNormal(vec2 q, vec2 halfSize, float r) {
            vec2 w = abs(q) - (halfSize - r);
            vec2 side = vec2(q.x < 0.0 ? -1.0 : 1.0, q.y < 0.0 ? -1.0 : 1.0);
            if (w.x > 0.0 && w.y > 0.0) return normalize(w) * side;
            return w.x > w.y ? vec2(side.x, 0.0) : vec2(0.0, side.y);
        }

        vec3 frosted(vec2 uv) {
            vec2 s = vec2(9.0) / uSize * (uSize.x / 360.0);
            vec3 c = texture2D(uSmall, uv).rgb * 2.0;
            c += texture2D(uSmall, uv + vec2(s.x, 0.0)).rgb + texture2D(uSmall, uv - vec2(s.x, 0.0)).rgb;
            c += texture2D(uSmall, uv + vec2(0.0, s.y)).rgb + texture2D(uSmall, uv - vec2(0.0, s.y)).rgb;
            vec2 k = s * 0.7;
            c += texture2D(uSmall, uv + k).rgb + texture2D(uSmall, uv - k).rgb;
            c += texture2D(uSmall, uv + vec2(k.x, -k.y)).rgb + texture2D(uSmall, uv + vec2(-k.x, k.y)).rgb;
            return c * 0.1;
        }

        void main() {
            vec3 clear = scene(vUv);
            if (uGlass < 0.001) {
                gl_FragColor = vec4(clear, 1.0);
                return;
            }
            vec2 p = vUv * uSize;
            vec2 halfSize = uRect.zw * 0.5;
            vec2 q = p - uRect.xy - halfSize;
            float d = roundedBox(q, halfSize, uCorner);
            float rim = uRim * (1.0 + 0.25 * uPress);

            float shadow = 1.0 - 0.35 * exp(-max(d - rim, 0.0) / (rim * 1.2));
            vec3 outside = mix(clear, frosted(vUv), 0.7) * 0.5 * shadow;

            float t = clamp(d / rim, 0.0, 1.0);
            float s = 2.0 * t - 1.0;
            float slope = s / sqrt(max(1.0 - s * s, 0.12));
            vec2 n = outwardNormal(q, halfSize, uCorner);
            vec2 bend = -n * slope * rim * 0.7 / uSize;
            vec3 glass = vec3(scene(vUv + bend * 0.88).r, scene(vUv + bend).g, scene(vUv + bend * 1.12).b);
            float facing = abs(dot(n, vec2(0.55, 0.835)));
            float edge = pow(abs(s), 6.0);
            glass = glass * (0.94 + 0.1 * uPress) + 0.05 + edge * (0.12 + 0.6 * facing * facing * facing);

            vec3 color = mix(glass, outside, smoothstep(rim - 0.75, rim + 0.75, d));
            color = mix(clear, color, smoothstep(-0.75, 0.75, d));
            gl_FragColor = vec4(mix(clear, color, uGlass), 1.0);
        }
    """.trimIndent()
}
