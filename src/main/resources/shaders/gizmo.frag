// GIZMO.FRAG — flat-colored gizmo handles; alpha drives the outline-composite blend.
#version 450

layout(push_constant) uniform matrices {
    mat4 mvp;
    vec4 tintColor;
} push_constants;

layout(location = 0) out vec4 outColor;

void main()
{
    outColor = push_constants.tintColor;
}
