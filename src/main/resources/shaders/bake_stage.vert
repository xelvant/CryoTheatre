// BAKE_STAGE.VERT — solid geometry in the particle bake stage (plate disc + actor)
#version 450

layout(location = 0) in vec3 inPos;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inTangent;

layout(location = 0) out vec3 fragWorldPos;
layout(location = 1) out vec3 fragWorldNormal;
layout(location = 2) out vec2 fragUV;

layout(set = 0, binding = 1) uniform CameraUBO {
    mat4 viewMatrix;
    mat4 projectionMatrix;
} camera;

layout(push_constant) uniform Push {
    mat4 model;
    vec4 lightPos;
    vec4 lightColorIntensity;
    vec4 baseColor;
} push;

void main()
{
    vec4 worldPos = push.model * vec4(inPos, 1.0);
    gl_Position = camera.projectionMatrix * camera.viewMatrix * worldPos;

    fragWorldPos = worldPos.xyz;

    mat3 normalMatrix = mat3(transpose(inverse(push.model)));
    fragWorldNormal = normalize(normalMatrix * inNormal);
    fragUV = inUV;
}
