#version 450

layout(set = 1, binding = 0, std140) uniform Blit {
    vec4 source;
    vec4 destination;
    uint transform;
    float mipLevel;
} blit;

layout(location = 0) out vec3 uvLod;
layout(location = 1) flat out vec4 srcBounds;

void main() {
    // Keep UVs attached to the four logical corners, including for cropped blits.
    vec2 corner = vec2(gl_VertexIndex & 1, gl_VertexIndex >> 1);
    uvLod = vec3(blit.source.xy + corner * blit.source.zw, blit.mipLevel);
    vec2 srcEnd = blit.source.xy + blit.source.zw;
    srcBounds = vec4(min(blit.source.xy, srcEnd), max(blit.source.xy, srcEnd));

    vec2 p = blit.destination.xy + corner * blit.destination.zw;
    // VkSurfaceTransformFlagBitsKHR, clockwise in top-left image coordinates.
    if (blit.transform == 2u) {         // ROTATE_90
        p = vec2(1.0 - p.y, p.x);
    } else if (blit.transform == 4u) {  // ROTATE_180
        p = 1.0 - p;
    } else if (blit.transform == 8u) {  // ROTATE_270
        p = vec2(p.y, 1.0 - p.x);
    }
    // SDL's Vulkan backend installs a negative-height viewport.
    gl_Position = vec4(2.0 * p.x - 1.0, 1.0 - 2.0 * p.y, 0.0, 1.0);
}
