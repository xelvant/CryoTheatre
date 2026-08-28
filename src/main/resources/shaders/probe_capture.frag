#version 450

layout(location = 0) in vec2 fragUV;
layout(location = 1) in vec3 fragWorldPos;
layout(location = 2) in vec3 fragWorldNormal;

layout(location = 0) out vec4 outColor;

layout(set = 1, binding = 0) uniform sampler2D diffuseTexture;

layout(set = 1, binding = 1) uniform LightUbo {
    vec3 dirDirection;
    float _pad0;
    vec3 dirColor;
    float dirIntensity;
} light;

layout(set = 1, binding = 2) uniform samplerCube irradianceMap; // reuse the global HDRI irradiance for ambient fill

void main() {
    vec3 albedo = texture(diffuseTexture, fragUV).rgb;
    vec3 N = normalize(fragWorldNormal);

    vec3 L = normalize(-light.dirDirection);
    float NdotL = max(dot(N, L), 0.0);
    vec3 direct = albedo * light.dirColor * light.dirIntensity * NdotL;

    vec3 ambient = albedo * texture(irradianceMap, N).rgb;

    outColor = vec4(direct + ambient, 1.0);
}