// OUTLINE_MASK.VERT — renders the selected actor's meshes into the R8 selection mask.
#version 450

layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inTangent;

layout(push_constant) uniform matrices {
    mat4 modelMatrix;
    mat4 viewProjMatrix;
} push_constants;

void main()
{
    vec4 worldPos = push_constants.modelMatrix * vec4(inPos, 1.0);
    gl_Position = push_constants.viewProjMatrix * worldPos;
}
