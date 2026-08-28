#version 450

layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inTangent;

layout(location = 0) out vec2 fragUV;
layout(location = 1) out vec3 fragWorldPos;
layout(location = 2) out vec3 fragWorldNormal;

layout(set = 0, binding = 0) uniform ViewProjUbo {
    mat4 viewProj;
} vp;

layout(push_constant) uniform matrices {
    mat4 modelMatrix;
    float roughness;
    float metallic;
} push_constants;

void main() {
    vec4 worldPos = push_constants.modelMatrix * vec4(inPos, 1.0);
    gl_Position = vp.viewProj * worldPos;

    fragUV = inUV;
    fragWorldPos = worldPos.xyz;

    mat3 normalMatrix = mat3(transpose(inverse(push_constants.modelMatrix)));
    fragWorldNormal = normalize(normalMatrix * inNormal);
}