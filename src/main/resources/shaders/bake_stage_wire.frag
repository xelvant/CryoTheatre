// BAKE_STAGE_WIRE.FRAG — flat-colored wireframe dome lines
#version 450

layout(push_constant) uniform Push {
    mat4 mvp;
    vec4 color;
} push;

layout(location = 0) out vec4 outColor;

void main()
{
    outColor = vec4(1.0, 1.0, 0.0, 1.0);
}
