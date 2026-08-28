#version 450

layout(location = 0) in vec2 fragUV;
layout(location = 1) in vec3 fragWorldPos;
layout(location = 2) in vec3 fragWorldNormal;
layout(location = 3) in vec3 fragWorldTangent;
layout(location = 4) in vec3 fragWorldBitangent;

layout(location = 0) out vec4 outAlbedo;
layout(location = 1) out vec4 outNormal;
layout(location = 2) out vec4 outPosition;
layout(location = 3) out uint outObjectId;

layout(set = 0, binding = 0) uniform sampler2D diffuseTexture;
layout(set = 0, binding = 2) uniform sampler2D roughnessTexture;
layout(set = 0, binding = 3) uniform sampler2D metallicTexture;
layout(set = 0, binding = 4) uniform sampler2D normalTexture;

layout(push_constant) uniform matrices {
    mat4 modelMatrix;
    float roughness;
    float metallic;
    uint objectId;
} push_constants;

void main()
{
    vec4 albedo = texture(diffuseTexture, fragUV);
    outAlbedo = albedo;

    float sampledRoughness = clamp(texture(roughnessTexture, fragUV).g, 0.0, 1.0);
    float sampledMetallic  = clamp(texture(metallicTexture, fragUV).b, 0.0, 1.0);

    float finalRoughness = clamp(push_constants.roughness * sampledRoughness, 0.04, 1.0);
    float finalMetallic  = clamp(push_constants.metallic  * sampledMetallic, 0.0, 1.0);

    vec3 tangentNormal = texture(normalTexture, fragUV).xyz * 2.0 - 1.0;
    mat3 TBN = mat3(normalize(fragWorldTangent), normalize(fragWorldBitangent), normalize(fragWorldNormal));
    vec3 worldNormal = normalize(TBN * tangentNormal);

    outNormal   = vec4(worldNormal, finalMetallic);
    outPosition = vec4(fragWorldPos, finalRoughness);
    outObjectId = push_constants.objectId;
}
