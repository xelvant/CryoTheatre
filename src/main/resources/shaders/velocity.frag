// VELOCITY.FRAG
// Converts per-vertex clip-space positions to screen-space velocity in pixels.
// Matches the convention used by velocity.comp: (currNDC - prevNDC) * 0.5 * screenSize.

#version 450

layout(location = 0) in vec4 vCurrClip;
layout(location = 1) in vec4 vPrevClip;

layout(location = 0) out vec2 outVelocity;

layout(set = 0, binding = 0) uniform VelocityCameraUBO {
    mat4 view;
    mat4 projection;
    mat4 prevView;
    mat4 prevProjection;
    vec4 screenParams;
} cam;

void main() {
    if (vCurrClip.w < 1e-6 || vPrevClip.w < 1e-6) {
        outVelocity = vec2(0.0);
        return;
    }

    vec2 currNDC = vCurrClip.xy / vCurrClip.w;
    vec2 prevNDC = vPrevClip.xy / vPrevClip.w;

    outVelocity = (currNDC - prevNDC) * 0.5 * cam.screenParams.xy;
}
