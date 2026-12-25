#version 450

layout(set = 2, binding = 0) uniform sampler2D backbuffer;
layout(location = 0) in highp vec3 uvLod;
layout(location = 1) flat in highp vec4 srcBounds;
layout(location = 0) out mediump vec4 color;

void main() {
    highp vec2 invSize = 1.0 / vec2(max(textureSize(backbuffer, int(uvLod.z)), ivec2(1)));
    highp vec2 lo = srcBounds.xy + invSize * 0.5;
    highp vec2 hi = max(lo, srcBounds.zw - invSize * 0.5);
    highp vec2 uv = clamp(uvLod.xy, lo, hi);
    mediump vec4 center = textureLod(backbuffer, uv, uvLod.z);
    mediump vec3 e = center.rgb;
    mediump vec3 b = textureLod(backbuffer, clamp(uv + vec2(0.0, -invSize.y), lo, hi), uvLod.z).rgb;
    mediump vec3 d = textureLod(backbuffer, clamp(uv + vec2(-invSize.x, 0.0), lo, hi), uvLod.z).rgb;
    mediump vec3 f = textureLod(backbuffer, clamp(uv + vec2(invSize.x, 0.0), lo, hi), uvLod.z).rgb;
    mediump vec3 h = textureLod(backbuffer, clamp(uv + vec2(0.0, invSize.y), lo, hi), uvLod.z).rgb;

    mediump vec3 mn = min(min(min(b, d), min(f, h)), e);
    mediump vec3 mx = max(max(max(b, d), max(f, h)), e);
    mediump vec3 rcpMx = 1.0 / max(mx, vec3(1e-4));
    mediump vec3 amp = clamp(min(mn, 2.0 - mx) * rcpMx, 0.0, 1.0);
    amp = sqrt(amp);

    // Single-pass AMD FidelityFX CAS weight (sharpness ~= 0.65 for 2D pixel art + UI text).
    mediump vec3 w = amp * (-0.165);
    mediump vec3 outRgb = clamp((e + (b + d + f + h) * w) / (1.0 + 4.0 * w), 0.0, 1.0);
    // Force opaque alpha so non-OPAQUE Android swapchains never bleed black through sky/screen shaders.
    color = vec4(outRgb, 1.0);
}
