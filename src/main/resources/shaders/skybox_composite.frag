// SKYBOX_COMPOSITE.FRAG

#version 450

layout(input_attachment_index = 0, set = 0, binding = 0) uniform subpassInput inAlbedo;
layout(input_attachment_index = 1, set = 0, binding = 1) uniform subpassInput inNormal;
layout(input_attachment_index = 2, set = 0, binding = 2) uniform subpassInput inPosition;
layout(input_attachment_index = 3, set = 0, binding = 5) uniform subpassInput inDepth;
layout(set = 0, binding = 6) uniform samplerCube skyboxCubemap;

layout(push_constant) uniform pc {
    mat4 invViewProj;
    vec2 screenSize;
} push_constants;

layout(location = 0) out vec4 outColor;

void main() {
    float depth = subpassLoad(inDepth).r;

    // With LESS_OR_EQUAL + clear-to-1.0 convention: depth == 1.0 means nothing was drawn here.
    if (depth >= 0.9999) {
        vec2 ndc = (gl_FragCoord.xy / push_constants.screenSize) * 2.0 - 1.0;
        vec4 worldDir = push_constants.invViewProj * vec4(ndc.x, -ndc.y, 1.0, 1.0);
        worldDir /= worldDir.w;
        vec3 dir = normalize(worldDir.xyz);
        outColor = texture(skyboxCubemap, dir);
    } else {
        outColor = subpassLoad(inAlbedo);
    }
}