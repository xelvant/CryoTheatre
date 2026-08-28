// BAKE_STAGE.FRAG — forward Lambertian shading for the particle bake stage
#version 450

layout(location = 0) in vec3 fragWorldPos;
layout(location = 1) in vec3 fragWorldNormal;
layout(location = 2) in vec2 fragUV;

layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 0) uniform sampler2D diffuseTexture;

layout(push_constant) uniform Push {
    mat4 model;
    vec4 lightPos;
    vec4 lightColorIntensity;
    vec4 baseColor;
} push;

void main()
{

    vec3 N = normalize(fragWorldNormal);

    vec3 Ldir = push.lightPos.xyz - fragWorldPos;
    float dist = length(Ldir);
    vec3 L = Ldir / dist;

    float atten = push.lightColorIntensity.w / (1.0 + dist * dist);
    float ndotl = max(dot(N, L), 0.0);

    vec3 albedo;
    float alpha = 1.0;
    if (push.baseColor.a > 0.0) {
        albedo = push.baseColor.rgb;
    } else {
        vec4 tex = texture(diffuseTexture, fragUV);
        albedo = tex.rgb;
        alpha = tex.a;
    }

    if (alpha < 0.5) discard; // alpha cutout — punches through grass card padding

    vec3 diffuse = albedo * push.lightColorIntensity.rgb * ndotl * atten;
    vec3 ambient = albedo * 0.22;

    outColor = vec4(ambient + diffuse, 1.0);
}
