#version 450
#extension GL_EXT_nonuniform_qualifier : require

layout(location = 0) in vec2 fragUV;
layout(location = 1) in float fragDepth;

layout(location = 0) out vec2 outMoment0;
layout(location = 1) out vec2 outMoment1;
layout(location = 2) out vec2 outMoment2;
layout(location = 3) out vec2 outMoment3;
layout(location = 4) out float outReveal;
layout(location = 5) out vec4 outColorAccum;

layout(set = 1, binding = 0) uniform sampler2D bindlessTextures[];

layout(push_constant) uniform material {
    mat4 modelMatrix;
    float roughness;
    float metallic;
    int diffuseIndex;
} push_constants;

const float DEPTH_NEAR = 0.1;
const float DEPTH_FAR  = 100.0;

float warpDepth(float linearDepth) {
    return clamp((linearDepth - DEPTH_NEAR) / (DEPTH_FAR - DEPTH_NEAR), 0.0, 1.0);
}

void computeMoments(float depth, out float b[8]) {
    float d = warpDepth(depth);
    float d2 = d * d;
    float d3 = d2 * d;
    float d4 = d3 * d;
    float d5 = d4 * d;
    float d6 = d5 * d;
    float d7 = d6 * d;
    b[0] = d;  b[1] = d2; b[2] = d3; b[3] = d4;
    b[4] = d5; b[5] = d6; b[6] = d7; b[7] = d4 * d4;
}

void main() {
    vec4 color = texture(bindlessTextures[nonuniformEXT(push_constants.diffuseIndex)], fragUV);
    if (color.a < 0.01) discard;

    float alpha = color.a;
    float weight = alpha;

    float b[8];
    computeMoments(fragDepth, b);

    outMoment0 = vec2(b[0], b[1]) * alpha;
    outMoment1 = vec2(b[2], b[3]) * alpha;
    outMoment2 = vec2(b[4], b[5]) * alpha;
    outMoment3 = vec2(b[6], b[7]) * alpha;
    outReveal = alpha;
    outColorAccum = vec4(color.rgb * alpha * weight, alpha * weight);
}
