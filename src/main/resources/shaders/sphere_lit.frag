#version 450

layout(location = 0) in vec2 fragUV;
layout(location = 1) in vec3 fragWorldPos;
layout(location = 2) in vec3 fragWorldNormal;
layout(location = 3) in vec3 fragWorldTangent;
layout(location = 4) in vec3 fragWorldBitangent;

layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 0) uniform sampler2D diffuseTexture;
layout(set = 0, binding = 2) uniform sampler2D roughnessTexture;
layout(set = 0, binding = 3) uniform sampler2D metallicTexture;
layout(set = 0, binding = 4) uniform sampler2D normalTexture;

layout(push_constant) uniform matrices {
    mat4 modelMatrix;
    float roughness;
    float metallic;
} push_constants;

// fixed key light — no scene lighting system involved, purely local to this pipeline
const vec3 LIGHT_DIR = normalize(vec3(0.5, 0.8, 0.4));
const vec3 LIGHT_COLOR = vec3(1.0, 0.98, 0.92);
const float AMBIENT = 0.28;

void main()
{
    vec4 albedo = texture(diffuseTexture, fragUV);

    vec3 tangentNormal = texture(normalTexture, fragUV).xyz * 2.0 - 1.0;
    mat3 TBN = mat3(normalize(fragWorldTangent), normalize(fragWorldBitangent), normalize(fragWorldNormal));
    vec3 N = normalize(TBN * tangentNormal);

    float ndotl = max(dot(N, LIGHT_DIR), 0.0);
    vec3 diffuse = albedo.rgb * LIGHT_COLOR * ndotl;
    vec3 ambient = albedo.rgb * AMBIENT;

    outColor = vec4(ambient + diffuse, albedo.a);
}