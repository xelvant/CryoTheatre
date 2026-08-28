// BAKE_STAGE_WIRE.VERT — wireframe dome in the particle bake stage
#version 450

layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inTangent;

layout(push_constant) uniform Push {
    mat4 mvp;
    vec4 color;
} push;

void main()
{
    gl_Position = push.mvp * vec4(inPos, 1.0);
}
