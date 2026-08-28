// ACTOR.VERT

#version 450

layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inTangent;

layout(location = 0) out vec2 fragUV;
layout(location = 1) out vec3 fragWorldPos;
layout(location = 2) out vec3 fragWorldNormal;
layout(location = 3) out vec3 fragWorldTangent;
layout(location = 4) out vec3 fragWorldBitangent;

layout(set = 0, binding = 1) uniform CameraUBO {
    mat4 viewMatrix;
    mat4 projectionMatrix;
} camera;

layout(push_constant) uniform matrices {
    mat4 modelMatrix;
    float roughness;
    float metallic;
} push_constants;

void main()
{
    vec4 worldPos = push_constants.modelMatrix * vec4(inPos, 1.0);
    gl_Position = camera.projectionMatrix * camera.viewMatrix * worldPos;

    fragUV = inUV;
    fragWorldPos = worldPos.xyz;

    mat3 normalMatrix = mat3(transpose(inverse(push_constants.modelMatrix)));
    vec3 N = normalize(normalMatrix * inNormal);
    vec3 T = normalize(mat3(push_constants.modelMatrix) * inTangent);
    T = normalize(T - N * dot(N, T));
    vec3 B = normalize(cross(N, T));

    fragWorldNormal = N;
    fragWorldTangent = T;
    fragWorldBitangent = B;
}