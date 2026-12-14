#version 450

layout(set = 2, binding = 0) uniform sampler2D backbuffer;
layout(location = 0) in vec3 uvLod;
layout(location = 0) out vec4 color;

void main() {
    // Force opaque alpha so non-OPAQUE Android swapchains never bleed black through sky/screen shaders.
    color = vec4(textureLod(backbuffer, uvLod.xy, uvLod.z).rgb, 1.0);
}
