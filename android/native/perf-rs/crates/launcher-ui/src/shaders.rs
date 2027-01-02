//! GLSL ES 3.00 shaders for the native Rust Launcher UI engine:
//! 1. Flowing Liquid Glass backdrop (exact 4-orb harmonic orbit model + TML/Default themes)
//! 2. Optical Liquid Glass panel shader (full GLSL ES 3.00 port of VideoGlassEffect:
//!    L4 squircle & L2 capsule SDF, Snell bevel refraction IOR 1.5, chromatic dispersion,
//!    mirror rim, 9-tap scatter, Oklab chroma highlight, Schlick Fresnel, outer contour)
//! 3. Batched 2D SDF + RGBA image + R8 text-atlas UI shader

#![cfg_attr(not(target_os = "android"), allow(dead_code))]

/// Fullscreen triangle vertex shader (3 vertices, no VBO required).
pub const FULLSCREEN_VS: &str = r#"#version 300 es
out vec2 vUv;
void main() {
    float x = float((gl_VertexID & 1) << 2) - 1.0;
    float y = float((gl_VertexID & 2) << 1) - 1.0;
    vUv = vec2(x * 0.5 + 0.5, 0.5 - y * 0.5);
    gl_Position = vec4(x, y, 0.0, 1.0);
}
"#;

/// Flowing Liquid Glass / themed backdrop fragment shader.
pub const BACKDROP_FS: &str = r#"#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform int uMode;          // 0 = liquid flowing orbs, 1 = tml gradient, 2 = solid/default, 3 = vista/aero, 4 = abyssal underwater bloom
uniform vec4 uBaseColor;
uniform vec4 uSecondaryColor;
uniform vec2 uOrbCenters[4];
uniform vec4 uOrbColors[4]; // rgb + alpha
uniform vec2 uResolution;
uniform float uPhase;       // 0..2π seamlessly looping animation phase

void main() {
    vec3 col = uBaseColor.rgb;
    if (uMode == 0) {
        // Exact match to FlowingGlassBackdrop.kt: 4 elliptical radial gradients
        // scaled by (0.86 * w, 0.78 * h), 3 stops (0.0 -> a, 0.5 -> 0.6*a, 1.0 -> 0.0).
        for (int i = 0; i < 4; ++i) {
            vec2 delta = (vUv - uOrbCenters[i]) / vec2(0.86, 0.78);
            float d = clamp(length(delta), 0.0, 1.0);
            float w = (d < 0.5)
                ? mix(1.0, 0.6, d * 2.0)
                : mix(0.6, 0.0, (d - 0.5) * 2.0);
            float a = clamp(uOrbColors[i].a * w, 0.0, 1.0);
            col = mix(col, uOrbColors[i].rgb, a);
        }
    } else if (uMode == 1) {
        // Subtle vertical TML sky/cavern gradient.
        col = mix(uBaseColor.rgb, uSecondaryColor.rgb, clamp(vUv.y, 0.0, 1.0));
    } else if (uMode == 3) {
        // Vista / Frutiger Aero procedural backdrop (Midnight Aurora dark / Bliss sky light).
        float isDark = dot(uBaseColor.rgb, vec3(0.299, 0.587, 0.114)) < 0.35 ? 1.0 : 0.0;
        float drift = (uOrbCenters[0].x - 0.5) * 2.4;
        if (isDark > 0.5) {
            vec3 topCol = vec3(0.008, 0.030, 0.095);
            vec3 midCol = vec3(0.015, 0.085, 0.200);
            vec3 botCol = vec3(0.006, 0.040, 0.120);
            col = vUv.y < 0.52
                ? mix(topCol, midCol, smoothstep(0.0, 0.52, vUv.y))
                : mix(midCol, botCol, smoothstep(0.52, 1.0, vUv.y));

            // Cobalt horizon glow
            vec2 hDelta = (vUv - vec2(0.50, 0.94)) / vec2(0.78, 0.42);
            col += vec3(0.015, 0.085, 0.16) * exp(-dot(hDelta, hDelta) * 1.6);

            // Sweeping Vista aurora ribbons (electric cyan + emerald + cobalt) with crisp cores.
            float x = vUv.x;
            float y = vUv.y;
            float drift1 = drift * 0.65;

            // Ribbon 1: electric cyan / cobalt sweep from lower-left to upper-right.
            float y1 = 0.86 - 0.56 * x + 0.085 * sin(x * 4.6 + 0.9 + drift1) + 0.025 * sin(x * 10.5 - drift1 * 1.7);
            float d1 = (y - y1) / 0.105;
            float g1 = exp(-d1 * d1);
            float c1 = (y - y1) / 0.022;
            float core1 = exp(-c1 * c1);
            float e1 = (y - y1) / 0.012;
            float edge1 = exp(-e1 * e1);
            col += vec3(0.05, 0.42, 0.88) * g1 * 0.34;
            col += vec3(0.12, 0.72, 1.00) * core1 * 0.34;
            col += vec3(0.55, 0.93, 1.00) * edge1 * 0.22;

            // Ribbon 2: emerald / teal sweep crossing the upper half.
            float y2 = 0.16 + 0.52 * x + 0.075 * sin(x * 3.9 + 1.6 - drift1 * 0.8) + 0.020 * sin(x * 9.0 + drift1);
            float d2 = (y - y2) / 0.115;
            float g2 = exp(-d2 * d2);
            float c2 = (y - y2) / 0.026;
            float core2 = exp(-c2 * c2);
            float e2 = (y - y2) / 0.013;
            float edge2 = exp(-e2 * e2);
            col += vec3(0.03, 0.48, 0.42) * g2 * 0.28;
            col += vec3(0.10, 0.88, 0.62) * core2 * 0.26;
            col += vec3(0.58, 1.00, 0.82) * edge2 * 0.16;

            // Ribbon 3: deep cobalt / violet ribbon low across the bottom.
            float y3 = 0.98 - 0.24 * x + 0.07 * sin(x * 4.2 - 0.8 - drift1 * 0.6);
            float d3 = (y - y3) / 0.13;
            float g3 = exp(-d3 * d3);
            col += vec3(0.12, 0.26, 0.78) * g3 * 0.28;

            // Crisp diagonal glass sheen beams.
            float beamCoord = y + x * 0.62;
            float b1 = (beamCoord - 0.42) / 0.030;
            float b2 = (beamCoord - 0.58) / 0.075;
            float b3 = (beamCoord - 0.95) / 0.022;
            float beam1 = exp(-b1 * b1);
            float beam2 = exp(-b2 * b2);
            float beam3 = exp(-b3 * b3);
            float beamEnv = 0.35 + 0.65 * smoothstep(0.0, 0.25, x) * (1.0 - smoothstep(0.55, 1.0, x));
            col += vec3(0.50, 0.80, 1.00) * (beam1 * 0.15 + beam3 * 0.10) * beamEnv;
            col += vec3(0.18, 0.46, 0.82) * beam2 * 0.09 * beamEnv;

            // Subtle bright motes (tiny twinkling glints).
            vec2 m1 = vUv - vec2(0.16 + 0.012 * sin(drift * 0.7), 0.24 + 0.018 * cos(drift * 0.5));
            vec2 m2 = vUv - vec2(0.82 - 0.015 * cos(drift * 0.6), 0.18 + 0.015 * sin(drift * 0.8));
            vec2 m3 = vUv - vec2(0.68 + 0.018 * sin(drift * 0.5 + 1.0), 0.34 - 0.012 * cos(drift * 0.6));
            vec2 m4 = vUv - vec2(0.34 + 0.020 * cos(drift * 0.4 + 2.0), 0.78 + 0.010 * sin(drift * 0.5));
            vec2 m5 = vUv - vec2(0.90 + 0.010 * sin(drift * 0.65 + 0.4), 0.66 + 0.016 * cos(drift * 0.45));
            float tw1 = 0.65 + 0.35 * sin(drift * 2.3);
            float tw2 = 0.65 + 0.35 * cos(drift * 1.9 + 0.8);
            float mote = exp(-dot(m1, m1) / 0.00016) * tw1
                       + exp(-dot(m2, m2) / 0.00022) * tw2
                       + exp(-dot(m3, m3) / 0.00014) * (1.0 - 0.4 * tw1)
                       + exp(-dot(m4, m4) / 0.00018) * (1.0 - 0.3 * tw2)
                       + exp(-dot(m5, m5) / 0.00012) * tw1 * tw2;
            col += vec3(0.72, 0.92, 1.00) * mote * 0.55;
        } else {
            // XP / Aero sunny Bliss daylight sky + soft clouds + rolling green meadow hills
            vec3 skyTop = vec3(0.12, 0.46, 0.88);
            vec3 skyMid = vec3(0.40, 0.76, 0.99);
            vec3 skyHor = vec3(0.84, 0.96, 1.0);
            col = vUv.y < 0.42
                ? mix(skyTop, skyMid, smoothstep(0.0, 0.42, vUv.y))
                : mix(skyMid, skyHor, smoothstep(0.42, 0.76, vUv.y));

            // Soft cloud wisps
            float c1 = exp(-dot((vUv - vec2(0.24 + 0.015 * sin(drift), 0.22)) / vec2(0.16, 0.055), (vUv - vec2(0.24 + 0.015 * sin(drift), 0.22)) / vec2(0.16, 0.055)));
            float c2 = exp(-dot((vUv - vec2(0.74 - 0.015 * sin(drift), 0.30)) / vec2(0.20, 0.06), (vUv - vec2(0.74 - 0.015 * sin(drift), 0.30)) / vec2(0.20, 0.06)));
            col = mix(col, vec3(0.97, 0.99, 1.0), clamp((c1 + c2 * 0.9) * 0.55, 0.0, 0.65));

            // Rolling meadow hills
            float hillBack = 0.68 + 0.06 * sin(vUv.x * 3.1 + 0.6);
            if (vUv.y > hillBack) {
                float t = clamp((vUv.y - hillBack) / 0.32, 0.0, 1.0);
                col = mix(vec3(0.32, 0.76, 0.26), vec3(0.14, 0.50, 0.16), t);
            }
            float hillFront = 0.77 + 0.055 * cos(vUv.x * 2.8 - 0.4);
            if (vUv.y > hillFront) {
                float t = clamp((vUv.y - hillFront) / 0.25, 0.0, 1.0);
                float rim = smoothstep(0.03, 0.0, vUv.y - hillFront);
                vec3 grass = mix(vec3(0.46, 0.85, 0.28), vec3(0.20, 0.62, 0.18), t);
                col = grass + vec3(0.22, 0.26, 0.06) * rim;
            }
        }
    } else if (uMode == 4) {
        // Abyssal calm underwater Y2K indigo/lavender bloom with aspect-corrected geometry
        // and seamless looping motion driven by uPhase (0..2π).
        float isDark = dot(uBaseColor.rgb, vec3(0.299, 0.587, 0.114)) < 0.35 ? 1.0 : 0.0;
        float x = vUv.x;
        float y = vUv.y;
        float aspect = max(uResolution.x, 1.0) / max(uResolution.y, 1.0);
        vec2 aScale = aspect >= 1.0 ? vec2(aspect, 1.0) : vec2(1.0, 1.0 / aspect);
        float pCycle = uPhase / 6.2831853; // 0..1 seamless wrap
        if (isDark > 0.5) {
            vec3 topCol = vec3(0.014, 0.016, 0.065);
            vec3 midCol = vec3(0.035, 0.042, 0.165);
            vec3 botCol = vec3(0.018, 0.022, 0.092);
            col = y < 0.55
                ? mix(topCol, midCol, smoothstep(0.0, 0.55, y))
                : mix(midCol, botCol, smoothstep(0.55, 1.0, y));

            // Aspect-correct dreamy periwinkle, lavender, and plum bloom pools breathing smoothly
            vec2 p1c = vec2(0.44 + 0.10 * sin(uPhase), 0.78 + 0.06 * cos(uPhase));
            vec2 p2c = vec2(0.26 + 0.09 * cos(uPhase + 1.2), 0.26 + 0.07 * sin(uPhase * 2.0));
            vec2 p3c = vec2(0.74 - 0.09 * sin(uPhase + 0.7), 0.46 + 0.08 * cos(uPhase));
            vec2 p1 = ((vUv - p1c) * aScale) / 0.62;
            vec2 p2 = ((vUv - p2c) * aScale) / 0.52;
            vec2 p3 = ((vUv - p3c) * aScale) / 0.44;
            float b1 = 0.90 + 0.10 * sin(uPhase * 2.0);
            float b2 = 0.90 + 0.10 * cos(uPhase * 2.0 + 1.0);
            col += vec3(0.30, 0.34, 0.92) * exp(-dot(p1, p1) * 1.35) * (0.58 * b1);
            col += vec3(0.34, 0.38, 0.96) * exp(-dot(p2, p2) * 1.65) * (0.44 * b2);
            // Warm plum-burgundy undertone echoing iris contrast
            col += vec3(0.44, 0.12, 0.28) * exp(-dot(p3, p3) * 1.75) * (0.48 * b1);

            // Flowing underwater caustic light waves (aspect-balanced frequency)
            float wx = x * (aspect >= 1.0 ? aspect : 1.0);
            float ry1 = 0.40 + 0.065 * sin(wx * 2.3 + uPhase * 2.0) + 0.025 * sin(wx * 4.7 - uPhase * 3.0);
            float rd1 = (y - ry1) / 0.026;
            float rg1 = (y - ry1) / 0.10;
            float ry2 = 0.58 - 0.055 * cos(wx * 2.1 - uPhase * 2.0 + 0.9) + 0.020 * sin(wx * 4.1 + uPhase * 3.0);
            float rd2 = (y - ry2) / 0.020;
            float rg2 = (y - ry2) / 0.085;
            float ry3 = 0.24 + 0.048 * sin(wx * 2.8 + uPhase * 3.0 + 1.4);
            float rd3 = (y - ry3) / 0.022;
            col += vec3(0.56, 0.62, 1.0) * (exp(-rd1 * rd1) * 0.24 + exp(-rg1 * rg1) * 0.15);
            col += vec3(0.68, 0.72, 1.0) * (exp(-rd2 * rd2) * 0.20 + exp(-rg2 * rg2) * 0.11);
            col += vec3(0.48, 0.54, 1.0) * exp(-rd3 * rd3) * 0.16;

            // Rising circular pearlescent underwater motes (aspect-corrected, zero stretching!)
            float moteGlow = 0.0;
            for (int i = 0; i < 7; ++i) {
                float fi = float(i);
                float baseX = fract(fi * 0.371 + 0.13);
                float baseY = fract(fi * 0.593 + 0.07);
                float my = fract(baseY - pCycle * (i < 4 ? 1.0 : 2.0));
                float mx = baseX + 0.032 * sin(uPhase * 2.0 + fi * 1.9);
                vec2 md = (vUv - vec2(mx, my)) * aScale;
                float r2 = (0.00022 + 0.00010 * mod(fi, 3.0));
                float tw = 0.55 + 0.45 * sin(uPhase * 3.0 + fi * 2.4);
                float fadeEdge = smoothstep(0.0, 0.10, my) * smoothstep(1.0, 0.90, my);
                moteGlow += exp(-dot(md, md) / r2) * tw * fadeEdge;
            }
            col += vec3(0.84, 0.88, 1.0) * moteGlow * 0.62;

            // Soft circular vignette framing the calm underwater glow
            vec2 vc = (vUv - vec2(0.5, 0.50)) * aScale;
            float vigMax = length(vec2(0.5, 0.5) * aScale);
            float vig = 1.0 - smoothstep(vigMax * 0.38, vigMax * 1.18, length(vc));
            col *= mix(0.32, 1.0, vig);

            // Delicate Y2K horizontal scanlines
            col *= 0.984 + 0.016 * sin(gl_FragCoord.y * 1.15);
        } else {
            // Calm moonlit periwinkle mist light variant (aspect-corrected + softly animated)
            vec3 topCol = vec3(0.80, 0.83, 1.0);
            vec3 midCol = vec3(0.92, 0.93, 1.0);
            vec3 botCol = vec3(0.76, 0.79, 0.98);
            col = y < 0.5
                ? mix(topCol, midCol, smoothstep(0.0, 0.5, y))
                : mix(midCol, botCol, smoothstep(0.5, 1.0, y));
            vec2 pc = vec2(0.66 + 0.08 * sin(uPhase), 0.44 + 0.05 * cos(uPhase));
            vec2 p1 = ((vUv - pc) * aScale) / 0.52;
            col = mix(col, vec3(0.90, 0.78, 0.87), exp(-dot(p1, p1) * 1.55) * 0.36);
            float wx = x * (aspect >= 1.0 ? aspect : 1.0);
            float ry = 0.46 + 0.05 * sin(wx * 2.2 + uPhase * 2.0);
            float rd = (y - ry) / 0.045;
            col += vec3(0.14, 0.14, 0.22) * exp(-rd * rd) * 0.5;
            col *= 0.988 + 0.012 * sin(gl_FragCoord.y * 1.15);
        }
    }
    fragColor = vec4(col, 1.0);
}
"#;

/// External decoder frames use SurfaceTexture's producer transform (crop, rotation and Y flip).
pub const WALLPAPER_FS: &str = r#"#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vUv;
out vec4 fragColor;
uniform mediump samplerExternalOES uVideo;
uniform mat4 uTransform;
uniform vec2 uCrop;
void main() {
    vec2 uv = (vec2(vUv.x, 1.0 - vUv.y) - 0.5) * uCrop + 0.5;
    vec2 source = (uTransform * vec4(uv, 0.0, 1.0)).xy;
    fragColor = vec4(texture(uVideo, source).rgb, 1.0);
}
"#;

/// Simple textured fullscreen blit shader (backdrop FBO -> default framebuffer).
pub const BLIT_FS: &str = r#"#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uTex;
void main() {
    // Backdrop FBO uses OpenGL bottom-up coordinates, matching vUv.y flipped.
    fragColor = texture(uTex, vec2(vUv.x, 1.0 - vUv.y));
}
"#;

/// Per-panel Optical Liquid Glass vertex shader.
/// Renders a tight bounding quad (panel rect expanded by outer contour pad) in pixel coords.
pub const GLASS_VS: &str = r#"#version 300 es
precision highp float;

uniform vec2 uViewport;
uniform vec4 uRect; // left, top, right, bottom in top-down pixels
uniform float uPad;

out vec2 vPixel;

void main() {
    float x = ((gl_VertexID & 1) == 0) ? (uRect.x - uPad) : (uRect.z + uPad);
    float y = ((gl_VertexID & 2) == 0) ? (uRect.y - uPad) : (uRect.w + uPad);
    vPixel = vec2(x, y);
    vec2 ndc = vec2(
        (x / max(uViewport.x, 1.0)) * 2.0 - 1.0,
        1.0 - (y / max(uViewport.y, 1.0)) * 2.0
    );
    gl_Position = vec4(ndc, 0.0, 1.0);
}
"#;

/// Per-panel Optical Liquid Glass fragment shader (GLSL ES 3.00 port of VideoGlassEffect.kt).
/// Also handles crisp flat/TML rounded panels when uSkinMode != 0.
pub const GLASS_FS: &str = r#"#version 300 es
precision highp float;

in vec2 vPixel;
out vec4 fragColor;

uniform sampler2D uBackdrop;
uniform vec2 uViewport;
uniform vec4 uRect;           // left, top, right, bottom (px)
uniform float uRadius;        // corner radius (px)
uniform float uPower;         // 4.0 = squircle, 2.0 = capsule/roundrect
uniform float uBlurFactor;    // per-role blur multiplier
uniform float uDensity;
uniform float uIsClear;       // 1.0 = Clear (Snell bevel), 0.0 = Regular
uniform float uIsDark;        // 1.0 = dark theme, 0.0 = light theme
uniform float uBlurScale;
uniform float uHighlightScale;
uniform float uReduceTransparency;
uniform float uTintAmount;
uniform vec4 uTintOverride;   // rgb + alpha (> 0 adds subtle accent tint, e.g. selected/highlighted)
uniform vec3 uPointer;        // xy = touch in px, z = smooth slow glow intensity (0..1)
uniform float uPressBoost;    // 0..1 localized press lift
uniform int uSkinMode;        // 0 = liquid optical glass, 1 = solid/border (tml/default), 2 = vista aero
uniform int uGlassStyle;      // Aero: 0 = jewel panel, 1 = compact Aqua control, 2 = smoked taskbar
uniform vec4 uFlatFill;
uniform vec4 uFlatBorder;
uniform float uFlatBorderWidth;

const float CLEAR_MAX_SNELL = 0.9884704;

vec2 lightDir() { return vec2(-0.35, -0.94); }

vec4 sampleBackdrop(vec2 p) {
    vec2 clamped = clamp(p, vec2(0.5), uViewport - vec2(0.5));
    // FBO texture origin is bottom-left; top-down pixel y maps to 1.0 - y/h.
    vec2 uv = vec2(clamped.x / max(uViewport.x, 1.0), 1.0 - clamped.y / max(uViewport.y, 1.0));
    return texture(uBackdrop, uv);
}

float lnNorm(vec2 v, float n) {
    if (n <= 2.001) return length(v);
    return pow(pow(v.x, n) + pow(v.y, n), 1.0 / n);
}

float sdRoundRect(vec2 p, vec2 halfSize, float radius, float power) {
    float r = min(radius, min(halfSize.x, halfSize.y));
    vec2 q = abs(p) - halfSize + r;
    return min(max(q.x, q.y), 0.0) + lnNorm(max(q, vec2(0.0)), power) - r;
}

vec2 gradRoundRect(vec2 p, vec2 halfSize, float radius, float power, float widen) {
    float r = min(radius, min(halfSize.x, halfSize.y));
    float gradR = min(r * widen, min(halfSize.x, halfSize.y));
    vec2 q = abs(p) - halfSize + gradR;
    vec2 s = vec2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
    if (q.x > 0.0 && q.y > 0.0) {
        float L = lnNorm(q, power);
        if (L <= 1e-5) return s * vec2(0.70710678, 0.70710678);
        if (power <= 2.001) return s * (q / L);
        vec2 w = vec2(pow(q.x / L, power - 1.0), pow(q.y / L, power - 1.0));
        float wl = length(w);
        return (wl <= 1e-5) ? s * vec2(0.70710678, 0.70710678) : s * (w / wl);
    }
    float ax = step(q.y, q.x);
    return s * vec2(ax, 1.0 - ax);
}

float cornerWeight(vec2 p, vec2 halfSize, float radius) {
    float r = min(radius, min(halfSize.x, halfSize.y));
    vec2 q = abs(p) - halfSize + r;
    float soft = max(r * 0.2, 1.0);
    float c = smoothstep(-soft, 0.0, min(q.x, q.y));
    float shortHalf = max(min(halfSize.x, halfSize.y), 1e-4);
    return mix(c, 1.0, smoothstep(0.9, 1.0, r / shortHalf));
}

float restSourceLegacy(float u) {
    if (u >= 0.76) return u;
    if (u >= 0.62) return 0.64 + 0.857 * (u - 0.62);
    if (u >= 0.38) return 0.55 + 0.375 * (u - 0.38);
    if (u >= 0.14) return 0.55;
    return 0.55 + 0.93 * (0.14 - u);
}

float bevelSlope(float e, float p) {
    float u = 1.0 - clamp(e, 0.002, 0.998);
    float up = pow(u, p);
    return pow(u, p - 1.0) / pow(max(1.0 - up, 1e-4), 1.0 - 1.0 / p);
}

float snellShift(float slope, float ior) {
    float inv = inversesqrt(1.0 + slope * slope);
    float si = slope * inv;
    float ci = inv;
    float st = si / max(ior, 1.0001);
    float ct = sqrt(max(1.0 - st * st, 0.0));
    return (si * ct - ci * st) / max(ci * ct + si * st, 1e-4);
}

vec3 linearToOklab(vec3 c) {
    float l = 0.4122214708 * c.r + 0.5363325363 * c.g + 0.0514459929 * c.b;
    float m = 0.2119034982 * c.r + 0.6806995451 * c.g + 0.1073969566 * c.b;
    float s = 0.0883024619 * c.r + 0.2817188376 * c.g + 0.6299787005 * c.b;
    float l_ = pow(max(l, 0.0), 0.3333333333);
    float m_ = pow(max(m, 0.0), 0.3333333333);
    float s_ = pow(max(s, 0.0), 0.3333333333);
    return vec3(
        0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_,
        1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_,
        0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_);
}

vec3 oklabToLinear(vec3 lab) {
    float l_ = lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z;
    float m_ = lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z;
    float s_ = lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z;
    float l = l_ * l_ * l_;
    float m = m_ * m_ * m_;
    float s = s_ * s_ * s_;
    return vec3(
         4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s);
}

vec3 applyHighlight(vec3 col, float amount, float chroma) {
    if (amount <= 0.001) return col;
    vec3 additive = col + vec3(amount);
    if (chroma <= 0.0) return additive;
    vec3 lab = linearToOklab(col * col);
    lab.x = lab.x + amount * 0.90;
    lab.yz = lab.yz * (1.0 + amount * 1.20);
    vec3 lifted = sqrt(max(clamp(oklabToLinear(lab), vec3(0.0), vec3(1.0)), vec3(0.0)));
    return mix(additive, lifted, clamp(chroma, 0.0, 1.0));
}

vec3 scatter9(vec2 center, float r) {
    if (r < 0.35) return sampleBackdrop(center).rgb;
    vec2 a = vec2(r, 0.0);
    vec2 b = vec2(0.0, r);
    vec3 sum = sampleBackdrop(center).rgb * 0.25;
    sum += (sampleBackdrop(center + a).rgb + sampleBackdrop(center - a).rgb
          + sampleBackdrop(center + b).rgb + sampleBackdrop(center - b).rgb) * 0.125;
    vec2 d1 = vec2(r, r) * 0.68;
    vec2 d2 = vec2(d1.x, -d1.y);
    sum += (sampleBackdrop(center + d1).rgb + sampleBackdrop(center - d1).rgb
          + sampleBackdrop(center + d2).rgb + sampleBackdrop(center - d2).rgb) * 0.0625;
    return sum;
}

float outerContourAlpha(vec2 n, float band, float strength, float floorShare) {
    float side = pow(max(1.0 - abs(dot(n, lightDir())), 0.0), 0.75);
    return clamp(band * strength * mix(floorShare, 1.0, side), 0.0, 1.0);
}

void main() {
    vec2 halfBox = (uRect.zw - uRect.xy) * 0.5;
    if (halfBox.x < 1.0 || halfBox.y < 1.0) discard;
    vec2 p = vPixel;
    vec2 local = p - (uRect.xy + halfBox);
    float radius = min(uRadius, min(halfBox.x, halfBox.y));
    if (uSkinMode == 2) {
        // Vista / XP crisp rectangular bevels: cap bubbly card radii at ~6.5dp.
        radius = min(radius, 6.5 * max(uDensity, 0.5));
    } else if (uSkinMode == 3) {
        // Abyssal calm underwater cards: soft rounded bloomed glass (cap at ~12dp).
        radius = min(radius, 12.0 * max(uDensity, 0.5));
    }
    float d = sdRoundRect(local, halfBox, radius, uPower);
    float coverage = clamp(0.5 - d, 0.0, 1.0);

    // Non-liquid flat skin (TML / Default): clean anti-aliased rounded panel + crisp border.
    if (uSkinMode == 1) {
        if (coverage <= 0.001) discard;
        vec4 col = uFlatFill;
        if (uFlatBorderWidth > 0.01 && uFlatBorder.a > 0.001) {
            float borderMask = smoothstep(-uFlatBorderWidth - 0.5, -uFlatBorderWidth + 0.5, d);
            col = mix(col, uFlatBorder, borderMask * uFlatBorder.a);
        }
        if (uPointer.z > 0.002 && uPressBoost > 0.001) {
            float glowR = 54.0 * uDensity;
            float dPx = length(p - uPointer.xy);
            float localGlow = exp(-(dPx * dPx) / (2.0 * glowR * glowR));
            col.rgb = mix(col.rgb, vec3(1.0), localGlow * uPointer.z * uPressBoost * 0.14);
        }
        fragColor = vec4(col.rgb, col.a * coverage);
        return;
    }

    // Vista / Frutiger Aero glossy beveled glass skin (uSkinMode == 2).
    if (uSkinMode == 2) {
        float dens = max(uDensity, 1.0);
        vec3 shadowRgb = vec3(0.0, 0.015, 0.04);
        float outerHalo = clamp(1.0 - max(d, 0.0) / max(1.7 * dens, 1.0), 0.0, 1.0);
        if (coverage <= 0.001) {
            if (outerHalo <= 0.002) discard;
            fragColor = vec4(shadowRgb, outerHalo * (uIsDark > 0.5 ? 0.22 : 0.14));
            return;
        }
        vec2 boxSize = max(uRect.zw - uRect.xy, vec2(1.0));
        vec2 panelDp = boxSize / dens;
        vec2 uvPanel = clamp((p - uRect.xy) / boxSize, vec2(0.0), vec2(1.0));
        float maxSideDp = max(panelDp.x, panelDp.y);
        bool isSmoked = uGlassStyle == 2;
        bool isCompact = uGlassStyle == 1;
        bool dark = uIsDark > 0.5;
        bool hasTint = uTintOverride.a > 0.01;

        // Deep jewel-glass body: light scatter only, saturated backdrop, low milkiness.
        vec3 bgBlur = scatter9(p, 4.0 * dens);
        float bgLum = dot(bgBlur, vec3(0.299, 0.587, 0.114));
        bgBlur = clamp(mix(vec3(bgLum), bgBlur, 1.18), vec3(0.0), vec3(1.0));

        vec3 col;
        float topWeight = 1.0;

        if (isSmoked) {
            // Smoked obsidian Vista taskbar glass for the rail and launch dock (both themes).
            vec3 smokedBase = dark ? vec3(0.030, 0.062, 0.108) : vec3(0.048, 0.080, 0.130);
            col = mix(bgBlur * 0.32, smokedBase, 0.88);
            col *= mix(1.10, 0.82, smoothstep(0.0, 1.0, uvPanel.y));
            float dg = uvPanel.x * 0.72 + uvPanel.y;
            float sk = (dg - 0.42) / 0.11;
            float streak = exp(-sk * sk);
            col += vec3(0.30, 0.58, 0.88) * streak * 0.08;
            // Crisp white glass horizon line near the top edge.
            float topDp = (p.y - uRect.y) / dens;
            float hz = (topDp - 2.1) / 0.75;
            float horizon = exp(-hz * hz);
            col = mix(col, vec3(0.86, 0.96, 1.00), horizon * 0.58);
            col += vec3(0.10, 0.42, 0.72) * smoothstep(0.70, 1.0, uvPanel.y) * 0.10;
            topWeight = mix(0.95, 0.40, smoothstep(0.0, 1.0, uvPanel.y));
        } else {
            vec3 baseTint = hasTint
                ? uTintOverride.rgb
                : (dark ? vec3(0.020, 0.075, 0.165) : vec3(0.86, 0.94, 1.0));
            float tintAlpha = hasTint
                ? clamp(uTintOverride.a * 0.94 + 0.05, 0.24, 0.95)
                : (dark ? 0.66 : 0.56);
            col = mix(bgBlur * 0.92, baseTint, tintAlpha);
            col *= mix(1.10, 0.88, uvPanel.y);
            // Enrich saturation slightly for jewel-like depth.
            float lum = dot(col, vec3(0.299, 0.587, 0.114));
            col = clamp(mix(vec3(lum), col, 1.12), vec3(0.0), vec3(1.0));
            // Bottom inner aqua glow.
            float botGlow = smoothstep(0.68, 1.0, uvPanel.y);
            vec3 botCol = hasTint
                ? mix(uTintOverride.rgb, vec3(1.0), 0.38)
                : (dark ? vec3(0.16, 0.62, 0.96) : vec3(0.28, 0.66, 1.0));
            col = mix(col, botCol, botGlow * (isCompact ? 0.16 : 0.10));

            if (isCompact) {
                // Punchy two-tone horizontal Aqua/Aero sheen, reserved for controls, tabs, chips & bars.
                float glossCut = 0.48 + uPressBoost * 0.025;
                float topMask = 1.0 - smoothstep(glossCut - 0.018, glossCut + 0.018, uvPanel.y);
                float topSheen = dark ? 0.38 : 0.46;
                float sheenGrad = mix(topSheen, 0.08, smoothstep(0.0, glossCut, uvPanel.y));
                col = mix(col, vec3(1.0), topMask * sheenGrad * (hasTint ? 0.86 : 1.0));
                // Deeper saturated lower half.
                col *= mix(1.0, 0.86, smoothstep(glossCut, 1.0, uvPanel.y));
                // Crisp specular cut line + tactile press shine.
                float cl = (uvPanel.y - glossCut) / 0.016;
                float cutLine = exp(-cl * cl);
                col += vec3(0.68, 0.91, 1.0) * cutLine * (dark ? 0.10 : 0.12);
                col += vec3(0.70, 0.92, 1.0) * uPressBoost * topMask * 0.10;
            } else {
                // Large/jewel panels: no milky half-screen fog; subtle top reflection
                // plus diagonal Vista glass reflection streaks.
                float largePanel = smoothstep(110.0, 220.0, maxSideDp);
                float topFade = exp(-(p.y - uRect.y) / (26.0 * dens));
                col = mix(col, vec3(1.0), topFade * largePanel * (dark ? 0.055 : 0.10));
                float dg = uvPanel.x * 0.88 + uvPanel.y;
                float q1 = (dg - 0.56) / 0.050;
                float q2 = (dg - 0.88) / 0.135;
                float q3 = (dg - 1.28) / 0.032;
                float s1 = exp(-q1 * q1);
                float s2 = exp(-q2 * q2);
                float s3 = exp(-q3 * q3);
                float streakEnv = mix(1.0, 0.45, smoothstep(0.0, 1.0, uvPanel.y));
                float streakAmt = (s1 * 0.075 + s2 * 0.045 + s3 * 0.050) * largePanel * streakEnv;
                col += vec3(0.52, 0.80, 1.0) * streakAmt * (hasTint ? 0.65 : 1.0);
                float smallGloss = (1.0 - largePanel) * exp(-uvPanel.y / 0.10) * (dark ? 0.10 : 0.16);
                col = mix(col, vec3(1.0), smallGloss);
            }
            topWeight = mix(0.95, 0.40, uvPanel.y);
        }

        // 3-layer Vista window chrome:
        //   outer dark obsidian hairline -> bright inner ice-white specular bevel -> deep jewel body.
        float bw = max(uFlatBorderWidth * dens, 1.5);
        float borderBand = smoothstep(-0.5, 0.5, -d) * (1.0 - smoothstep(bw - 0.5, bw + 0.5, -d));
        float innerDist = -d - bw;
        float bevelW = 1.7 * dens;
        float innerMask = smoothstep(0.0, 0.4 * dens, innerDist)
            * (1.0 - smoothstep(bevelW, bevelW + 0.6 * dens, innerDist));
        vec3 innerSpec = dark ? vec3(0.84, 0.95, 1.0) : vec3(1.0);
        col = mix(col, innerSpec, innerMask * (dark ? 0.58 : 0.76) * topWeight);
        if (uFlatBorder.a > 0.001) {
            vec3 hairline = isSmoked
                ? mix(vec3(0.26, 0.52, 0.82), uFlatBorder.rgb, 0.35)
                : uFlatBorder.rgb;
            float hairA = isSmoked ? min(uFlatBorder.a, 0.55) : uFlatBorder.a;
            col = mix(col, hairline, borderBand * hairA);
        }
        // Subtle bottom edge shading for glass thickness.
        col *= 1.0 - 0.06 * smoothstep(0.86, 1.0, uvPanel.y);

        // Tactile press glow (tighter, glossier).
        if (uPointer.z > 0.002 && uPressBoost > 0.001) {
            float glowR = 54.0 * dens;
            float dPx = length(p - uPointer.xy);
            float localGlow = exp(-(dPx * dPx) / (2.0 * glowR * glowR));
            col = mix(col, vec3(0.86, 0.97, 1.0), localGlow * uPointer.z * uPressBoost * 0.20);
        }
        fragColor = vec4(clamp(col, 0.0, 1.0), coverage);
        return;
    }

    // Abyssal calm underwater Y2K indigo/periwinkle bloomed glass skin (uSkinMode == 3).
    if (uSkinMode == 3) {
        float dens = max(uDensity, 1.0);
        bool dark = uIsDark > 0.5;
        bool isSmoked = uGlassStyle == 2;
        bool isCompact = uGlassStyle == 1;
        bool hasTint = uTintOverride.a > 0.01;

        float outerHalo = clamp(1.0 - max(d, 0.0) / max(1.9 * dens, 1.0), 0.0, 1.0);
        if (coverage <= 0.001) {
            if (outerHalo <= 0.002) discard;
            vec3 haloRgb = dark ? vec3(0.42, 0.46, 0.96) : vec3(0.32, 0.36, 0.80);
            fragColor = vec4(haloRgb, outerHalo * outerHalo * (dark ? 0.24 : 0.14));
            return;
        }

        vec2 boxSize = max(uRect.zw - uRect.xy, vec2(1.0));
        vec2 uvPanel = clamp((p - uRect.xy) / boxSize, vec2(0.0), vec2(1.0));
        vec3 bgBlur = scatter9(p, 5.8 * dens);

        vec3 baseTint;
        float tintAlpha;
        if (isSmoked) {
            baseTint = dark ? vec3(0.024, 0.028, 0.095) : vec3(0.14, 0.16, 0.38);
            tintAlpha = dark ? 0.84 : 0.78;
        } else if (hasTint) {
            baseTint = uTintOverride.rgb;
            tintAlpha = clamp(uTintOverride.a * 0.90 + 0.08, 0.28, 0.92);
        } else {
            baseTint = dark ? vec3(0.032, 0.038, 0.135) : vec3(0.92, 0.93, 1.0);
            tintAlpha = dark ? 0.66 : 0.70;
        }

        vec3 col = mix(bgBlur * (dark ? 0.88 : 0.96), baseTint, tintAlpha);

        // Calm vertical underwater depth gradient + soft top-left moonlit glow
        col *= mix(1.09, 0.86, uvPanel.y);
        float topGlow = exp(-uvPanel.y / 0.24);
        float botGlow = smoothstep(0.68, 1.0, uvPanel.y);
        vec3 glowCol = hasTint ? mix(uTintOverride.rgb, vec3(0.95, 0.92, 1.0), 0.45) : vec3(0.56, 0.62, 1.0);
        col = mix(col, glowCol, topGlow * (isCompact ? 0.22 : (dark ? 0.08 : 0.14)));
        col = mix(col, vec3(0.58, 0.64, 1.0), botGlow * (isCompact ? 0.16 : (dark ? 0.09 : 0.12)));

        // Subtle Y2K scanline texture inside the glass
        col *= 0.986 + 0.014 * sin(gl_FragCoord.y * 1.15);

        // Soft inner bloomed lavender edge + delicate crisp rim (no harsh Aero chrome)
        float innerDist = max(-d, 0.0);
        float rimGlow = exp(-innerDist / (3.4 * dens));
        float fineRim = 1.0 - smoothstep(0.6 * dens, 1.45 * dens, innerDist);
        vec3 rimCol = hasTint && isCompact
            ? mix(uTintOverride.rgb, vec3(0.94, 0.92, 1.0), 0.55)
            : (dark ? vec3(0.66, 0.71, 1.0) : vec3(0.42, 0.48, 0.88));
        col = mix(col, rimCol, rimGlow * (dark ? 0.14 : 0.10));
        col = mix(col, rimCol, fineRim * (dark ? 0.44 : 0.36));

        // Gentle press bloom
        if (uPointer.z > 0.002 && uPressBoost > 0.001) {
            float glowR = 56.0 * dens;
            float dPx = length(p - uPointer.xy);
            float localGlow = exp(-(dPx * dPx) / (2.0 * glowR * glowR));
            col = mix(col, vec3(0.84, 0.78, 1.0), localGlow * uPointer.z * uPressBoost * 0.24);
        }

        fragColor = vec4(clamp(col, 0.0, 1.0), coverage);
        return;
    }

    // Outer contour outside panel edge (unlit-side separation)
    float contourStrength = mix(0.22, 0.42, uIsDark);
    float contourFloor = mix(0.22, 0.0, uIsDark);
    float outerBand = clamp(1.0 - abs(d - 0.25 * uDensity) / max(0.75 * uDensity, 1.0), 0.0, 1.0);
    if (coverage <= 0.001) {
        if (outerBand <= 0.001) discard;
        vec2 on = gradRoundRect(local, halfBox, radius, uPower, 1.0);
        float ca = outerContourAlpha(on, outerBand, contourStrength, contourFloor);
        if (ca <= 0.002) discard;
        fragColor = vec4(0.0, 0.0, 0.0, ca);
        return;
    }

    float depth = max(-d, 0.0);
    float inradius = min(halfBox.x, halfBox.y);
    float sizeFactor = clamp((min(uRect.z - uRect.x, uRect.w - uRect.y) / max(uDensity, 0.5) - 56.0) / 264.0, 0.0, 1.0);

    vec3 col;
    float hlAmount = 0.0;
    float hlChroma = 0.0;
    float innerShade = 0.0;

    if (uIsClear > 0.5) {
        float band = min(28.0 * uDensity, inradius);
        float e = clamp(depth / max(band, 0.001), 0.0, 1.0);
        vec2 n = gradRoundRect(local, halfBox, radius, uPower, 1.5);
        float slope = bevelSlope(e, 2.0);
        float bend = (snellShift(slope, 1.5) / CLEAR_MAX_SNELL)
            * smoothstep(1.0, 0.75, e) * smoothstep(0.0, 1.5, depth);
        float lens = 16.0 * uDensity * mix(0.85, 1.25, sizeFactor);
        vec2 push = n * clamp(bend, 0.0, 1.0) * lens;
        vec2 samplePos = p + push;

        float crisp = (1.0 - e) * (1.0 - e);
        float scatterR = 4.0 * 0.6 * uDensity * uBlurScale * uBlurFactor * (1.0 - crisp);
        vec3 refracted = scatter9(samplePos, scatterR);

        if (length(push) > 0.25) {
            vec2 split = push * 0.030;
            refracted.r = mix(refracted.r, sampleBackdrop(samplePos + split).r, 0.65);
            refracted.b = mix(refracted.b, sampleBackdrop(samplePos - split).b, 0.65);
        }

        float mirrorAmt = 0.22 * (1.0 - smoothstep(0.0, 0.25, e));
        if (mirrorAmt > 0.005) {
            vec3 mir = sampleBackdrop(p - n * depth * 1.4).rgb;
            refracted = mix(refracted, mir, mirrorAmt);
        }

        float sizeTerm = mix(0.9, 1.25, sizeFactor);
        float s = clamp(0.04 * sizeTerm + uReduceTransparency * 0.35, 0.0, 0.95);
        vec3 baseTint = (uIsDark > 0.5) ? vec3(0.88, 0.92, 1.0) : vec3(1.0);
        col = mix(refracted, baseTint, s);

        float bevel = 4.0 * uDensity;
        float bevelBand = smoothstep(bevel, 0.0, depth);
        float facing = dot(n, lightDir());
        float key = pow(max(facing, 0.0), 6.0) * bevelBand;
        float counter = pow(max(-facing, 0.0), 9.6) * bevelBand * 0.35;
        float edgeLine = smoothstep(2.0 * uDensity, 0.0, depth) * 0.5
            * (max(facing, 0.0) + 0.35 * max(-facing, 0.0));
        float cosI = inversesqrt(1.0 + slope * slope);
        float fresnel = (0.04 + 0.96 * pow(max(1.0 - cosI, 0.0), 5.0)) * 0.14 * bevelBand;
        hlAmount = ((key + counter) * 0.70 + edgeLine * 0.70 + fresnel) * uHighlightScale;
        hlChroma = 0.70;
        innerShade = smoothstep(2.6 * uDensity, 1.2 * uDensity, depth)
            * smoothstep(0.2 * uDensity, 1.0 * uDensity, depth) * 0.05;
    } else {
        float band = max(0.6 * radius, 1.0);
        float u = clamp(depth / band, 0.0, 1.0);
        vec2 n = gradRoundRect(local, halfBox, radius, uPower, 1.0);
        float corner = cornerWeight(local, halfBox, radius);
        float v = 1.0 - u;
        float straight = u + 0.06 * v * v;
        float src = mix(straight, restSourceLegacy(u), corner);
        float shift = max(depth < band ? (src * band - depth) : 0.0, 0.0) * smoothstep(0.0, 1.5, depth);
        vec2 samplePos = p - n * shift;

        float tNorm = clamp(uTintAmount / 100.0, 0.0, 1.0);
        float fineShare = mix(0.664, 0.0, tNorm);
        float wideR = 10.0 * uDensity * uBlurScale * uBlurFactor;
        vec3 B = scatter9(samplePos, wideR);
        vec3 D = scatter9(samplePos, max(0.5 * uDensity, 1.0));
        float detailLift = mix(0.335, 0.0, tNorm) * mix(1.0, -1.0, uIsDark);
        vec3 backdrop = clamp(B + fineShare * (D - B) + detailLift * abs(D - B), vec3(0.0), vec3(1.0));

        float baseOpacity = (uIsDark > 0.5) ? mix(0.401, 0.703, tNorm) : mix(0.382, 0.682, tNorm);
        float s = clamp(baseOpacity + uReduceTransparency * 0.35, 0.0, 0.95);
        vec3 tintRgb = (uIsDark > 0.5) ? vec3(0.0) : vec3(1.0);
        col = mix(backdrop, tintRgb, s);
        if (uIsDark > 0.5) {
            float bow = mix(101.6 / 255.0, 49.8 / 255.0, tNorm);
            col += vec3(bow) * col * (vec3(1.0) - col);
            col += vec3(31.72 / 255.0);
        } else {
            col += vec3(5.5 / 255.0);
        }
        col = clamp(col, vec3(0.0), vec3(1.0));

        float bevel = 1.33 * uDensity;
        float peakAt = 0.25 * bevel;
        float bevelBand = smoothstep(0.0, max(peakAt, 0.5), depth)
            * smoothstep(bevel, max(peakAt, 0.5), depth);
        float facing = dot(n, lightDir());
        float key = pow(max(facing, 0.0), 6.0) * bevelBand;
        float counter = pow(max(-facing, 0.0), 6.0) * bevelBand;
        float lit = max(facing, 0.0) + max(-facing, 0.0);
        float glow = 0.05 * exp(-max(depth - 0.67 * bevel, 0.0) / max(bevel, 1.0)) * lit;
        hlAmount = ((key + counter) * 0.25 + glow) * uHighlightScale;
        hlChroma = 0.0;
    }

    if (uTintOverride.a > 0.001) {
        col = mix(col, uTintOverride.rgb, clamp(uTintOverride.a, 0.0, 0.92));
    }

    // Localized, smooth, slow press illumination centered strictly around the touch area
    if (uPointer.z > 0.002) {
        float glowR = 54.0 * uDensity;
        float dPx = length(p - uPointer.xy);
        float localGlow = exp(-(dPx * dPx) / (2.0 * glowR * glowR));
        float strength = uPointer.z * (0.075 + uPressBoost * 0.075);
        hlAmount += localGlow * strength * max(uHighlightScale, 0.55);
    }

    col = applyHighlight(col, hlAmount, hlChroma);
    col = max(col - vec3(innerShade), vec3(0.0));

    fragColor = vec4(col, coverage);
}
"#;

/// Batched 2D UI vertex shader (SDF rounded shapes, RGBA textures/icons, R8 text atlas, gradients).
pub const UI_VS: &str = r#"#version 300 es
precision highp float;

layout(location = 0) in vec2 aPos;      // pixel coordinates (top-down)
layout(location = 1) in vec2 aUv;       // texture UV or local normalized coord [0..1]
layout(location = 2) in vec4 aColor;    // primary RGBA color
layout(location = 3) in vec4 aRect;     // shape rect (cx, cy, halfW, halfH) in px
layout(location = 4) in vec4 aParams;   // x = mode (0=sdf, 1=rgbaTex, 2=alphaText, 3=grad3), y = radius, z = borderW, w = power

uniform vec2 uViewport;

out vec2 vPos;
out vec2 vUv;
out vec4 vColor;
out vec4 vRect;
out vec4 vParams;

void main() {
    vPos = aPos;
    vUv = aUv;
    vColor = aColor;
    vRect = aRect;
    vParams = aParams;
    vec2 ndc = vec2(
        (aPos.x / max(uViewport.x, 1.0)) * 2.0 - 1.0,
        1.0 - (aPos.y / max(uViewport.y, 1.0)) * 2.0
    );
    gl_Position = vec4(ndc, 0.0, 1.0);
}
"#;

/// Batched 2D UI fragment shader.
pub const UI_FS: &str = r#"#version 300 es
precision highp float;

in vec2 vPos;
in vec2 vUv;
in vec4 vColor;
in vec4 vRect;
in vec4 vParams;

out vec4 fragColor;

uniform sampler2D uTex;
uniform vec4 uBorderColor;
uniform vec4 uGradC0;
uniform vec4 uGradC1;
uniform vec4 uGradC2;

float sdBoxRounded(vec2 p, vec2 b, float r, float power) {
    float rr = min(r, min(b.x, b.y));
    vec2 q = abs(p) - b + rr;
    vec2 m = max(q, vec2(0.0));
    float d = (power <= 2.001) ? length(m) : pow(pow(m.x, power) + pow(m.y, power), 1.0 / power);
    return min(max(q.x, q.y), 0.0) + d - rr;
}

void main() {
    int mode = int(vParams.x + 0.5);
    if (mode == 2) {
        // R8 alpha-only text atlas glyph, tinted by vColor
        float a = texture(uTex, vUv).r;
        if (a <= 0.003) discard;
        fragColor = vec4(vColor.rgb, vColor.a * a);
        return;
    }

    float radius = vParams.y;
    float borderW = vParams.z;
    float power = max(vParams.w, 2.0);
    float cov = 1.0;
    float d = -10.0;
    if (vRect.z > 0.5 && vRect.w > 0.5 && (radius > 0.01 || borderW > 0.01)) {
        d = sdBoxRounded(vPos - vRect.xy, vRect.zw, radius, power);
        cov = clamp(0.5 - d, 0.0, 1.0);
        if (cov <= 0.001) discard;
    }

    if (mode == 1) {
        // RGBA image or icon texture (multiplied by vColor for icon tinting)
        vec4 tex = texture(uTex, vUv);
        vec4 outCol = tex * vColor;
        if (outCol.a * cov <= 0.002) discard;
        fragColor = vec4(outCol.rgb, outCol.a * cov);
        return;
    }

    if (mode == 3) {
        // 3-stop horizontal gradient (for .NET download progress bar)
        float t = clamp(vUv.x, 0.0, 1.0);
        vec4 g = (t < 0.5) ? mix(uGradC0, uGradC1, t * 2.0) : mix(uGradC1, uGradC2, (t - 0.5) * 2.0);
        fragColor = vec4(g.rgb, g.a * vColor.a * cov);
        return;
    }

    if (mode == 5) {
        // One rounded surface with a diagonal gradient in the introduction pane.
        vec2 p = vPos - uBorderColor.xy;
        vec2 size = uBorderColor.zw;
        float t = clamp(dot(p, size) / max(dot(size, size), 1.0), 0.0, 1.0);
        vec4 g = all(lessThanEqual(p, size)) ? mix(uGradC0, uGradC1, t) : uGradC2;
        fragColor = vec4(g.rgb, g.a * cov);
        return;
    }

    if (mode == 4) {
        // Vertical 2-stop gradient (scrim overlay on forest banner)
        float t = clamp(vUv.y, 0.0, 1.0);
        vec4 g = mix(uGradC0, uGradC1, t);
        fragColor = vec4(g.rgb, g.a * cov);
        return;
    }

    // Mode 0: Solid SDF rounded rect / squircle / circle with optional border
    vec4 col = vColor;
    if (borderW > 0.01) {
        float borderMask = smoothstep(-borderW - 0.5, -borderW + 0.5, d);
        if (col.a <= 0.001) {
            // Stroke-only ring/outline (e.g. radio button ring)
            fragColor = vec4(uBorderColor.rgb, uBorderColor.a * borderMask * cov);
            return;
        }
        col = mix(col, uBorderColor, borderMask * uBorderColor.a);
    }
    if (col.a * cov <= 0.001) discard;
    fragColor = vec4(col.rgb, col.a * cov);
}
"#;
