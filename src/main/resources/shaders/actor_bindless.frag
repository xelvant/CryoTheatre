#version 450
#extension GL_EXT_nonuniform_qualifier : require

layout(location = 0) in vec2 fragUV;
layout(location = 1) in vec3 fragWorldPos;
layout(location = 2) in vec3 fragWorldNormal;

layout(location = 0) out vec4 outAlbedo;
layout(location = 1) out vec4 outNormal;
layout(location = 2) out vec4 outPosition;

layout(set = 1, binding = 0) uniform sampler2D bindlessTextures[];

layout(push_constant) uniform matrices {
    mat4 modelMatrix;
    float roughness;
    float metallic;
    int diffuseIndex;
    int roughnessIndex;
    int metallicIndex;
} push_constants;

void main()
{
    vec4 albedo = texture(bindlessTextures[nonuniformEXT(push_constants.diffuseIndex)], fragUV);
    outAlbedo = albedo;

    float sampledRoughness = clamp(texture(bindlessTextures[nonuniformEXT(push_constants.roughnessIndex)], fragUV).g, 0.0, 1.0);
    float sampledMetallic  = clamp(texture(bindlessTextures[nonuniformEXT(push_constants.metallicIndex)], fragUV).b, 0.0, 1.0);

    float finalRoughness = clamp(push_constants.roughness * sampledRoughness, 0.04, 1.0);
    float finalMetallic  = clamp(push_constants.metallic  * sampledMetallic, 0.0, 1.0);

    outNormal   = vec4(normalize(fragWorldNormal), finalMetallic);
    outPosition = vec4(fragWorldPos, finalRoughness);
}
