// GIZMO.VERT — transform-gizmo handles, drawn on top of the selection outline (subpass 1).
#version 450

layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inTangent;

layout(push_constant) uniform matrices {
    mat4 mvp;
    vec4 tintColor;
} push_constants;

void main()
{
    gl_Position = push_constants.mvp * vec4(inPos, 1.0);
}
