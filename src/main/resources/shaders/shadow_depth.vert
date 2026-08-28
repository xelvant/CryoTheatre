// SHADOW_DEPTH.VERT

#version 450

layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inTangent;

layout(push_constant) uniform matrices {
    mat4 lightViewProj;
    mat4 modelMatrix;
} push_constants;

void main() {
    gl_Position = push_constants.lightViewProj * push_constants.modelMatrix * vec4(inPos, 1.0);
}