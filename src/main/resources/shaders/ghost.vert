#version 450

layout(location = 0) in vec3 inPos;
layout(location = 2) in vec2 inUV;

layout(push_constant) uniform PushConstants {
    mat4 viewProj;
    float opacity;
} pc;

layout(location = 0) out vec2 fragUV;

void main()
{
    gl_Position = pc.viewProj * vec4(inPos, 1.0);
    fragUV = inUV;
}
