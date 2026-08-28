#version 450

layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inTangent;

layout(location = 0) out vec2 fragUV;
layout(location = 1) out float fragDepth;

layout(set = 0, binding = 1) uniform CameraUBO {
    mat4 viewMatrix;
    mat4 projectionMatrix;
} camera;

layout(push_constant) uniform matrices {
    mat4 modelMatrix;
    float roughness;
    float metallic;
} push_constants;

void main() {
    vec4 viewPos = camera.viewMatrix * push_constants.modelMatrix * vec4(inPos, 1.0);
    vec4 clipPos = camera.projectionMatrix * viewPos;
    gl_Position = clipPos;
    fragUV = inUV;

    fragDepth = -viewPos.z;
}