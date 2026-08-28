// VELOCITY.VERT
// Generates per-vertex motion vectors by projecting vertices through current and previous
// frame view-projection transforms. Outputs clip-space positions for the fragment shader
// to convert to screen-space velocity.

#version 450

layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inTangent;

layout(location = 0) out vec4 vCurrClip;
layout(location = 1) out vec4 vPrevClip;

layout(set = 0, binding = 0) uniform VelocityCameraUBO {
    mat4 view;
    mat4 projection;
    mat4 prevView;
    mat4 prevProjection;
    vec4 screenParams; // xy = screenSize, zw = unused
} cam;

layout(push_constant) uniform PushConstants {
    mat4 modelMatrix;
    mat4 prevModelMatrix;
} pc;

void main() {
    vec4 worldPos = pc.modelMatrix * vec4(inPos, 1.0);
    vCurrClip = cam.projection * cam.view * worldPos;

    vec4 prevWorldPos = pc.prevModelMatrix * vec4(inPos, 1.0);
    vPrevClip = cam.prevProjection * cam.prevView * prevWorldPos;

    gl_Position = vCurrClip;
}
