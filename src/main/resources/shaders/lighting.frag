// LIGHTING.FRAG

#version 450

layout(input_attachment_index = 0, set = 0, binding = 0) uniform subpassInput inAlbedo;
layout(input_attachment_index = 1, set = 0, binding = 1) uniform subpassInput inNormal;
layout(input_attachment_index = 2, set = 0, binding = 2) uniform subpassInput inPosition;
layout(input_attachment_index = 3, set = 0, binding = 5) uniform subpassInput inDepth;
layout(set = 0, binding = 6) uniform samplerCube skyboxCubemap;
layout(set = 0, binding = 7) uniform samplerCube irradianceMap;
layout(set = 0, binding = 8) uniform samplerCube prefilteredEnvMap;
layout(set = 0, binding = 9) uniform sampler2D brdfLUT;
layout(set = 0, binding = 10) uniform sampler2DArray shadowMap;

layout(push_constant) uniform pc {
    mat4 invViewProj;
    vec3 cameraPos;
    vec2 screenSize;
    int debugMode;
} push_constants;

layout(binding = 11) uniform LightViewProjUbo {
    mat4 lightViewProj[4];
    vec4 cascadeSplits;
    mat4 spLightViewProjs[4];
    vec4 spShadowLayers; // int bits stored as floats: layer index or -1
} shadowMatrix;

layout(binding = 3) uniform LightUbo {
    vec3 dirDirection;
    float _pad0;
    vec3 dirColor;
    float dirIntensity;
    int pointLightCount;
    int spotLightCount;
} light;

struct PointLight {
    vec3 position;
    float radius;
    vec3 color;
    float intensity;
    int shadowMapIndex;  // -1 = no shadow, 0-7 = cubemap slot
    float shadowBias;
};

layout(std430, binding = 4) readonly buffer PointLights {
    PointLight lights[];
};

layout(set = 0, binding = 13) uniform samplerCube plShadows[8];

struct SpotLight {
    vec3 position;
    float coneCos;
    vec3 direction;
    float radius;
    vec3 color;
    float intensity;
};

layout(std430, binding = 17) readonly buffer SpotLights {
    SpotLight spots[];
};

layout(set = 0, binding = 18) uniform sampler2DArray spotShadowMap;

const float PL_SHADOW_NEAR = 0.1;

const float PI = 3.14159265359;

float linearizeDepth(float d, float near, float far) {
    return near * far / (far - d * (far - near));
}

const vec3 sampleOffsetDirections[20] = vec3[]
(
vec3( 1,  1,  1), vec3( 1, -1,  1), vec3(-1, -1,  1), vec3(-1,  1,  1),
vec3( 1,  1, -1), vec3( 1, -1, -1), vec3(-1, -1, -1), vec3(-1,  1, -1),
vec3( 1,  1,  0), vec3( 1, -1,  0), vec3(-1, -1,  0), vec3(-1,  1,  0),
vec3( 1,  0,  1), vec3(-1,  0,  1), vec3( 1,  0, -1), vec3(-1,  0, -1),
vec3( 0,  1,  1), vec3( 0, -1,  1), vec3( 0, -1, -1), vec3( 0,  1, -1)
);

float samplePointShadow(PointLight pl, vec3 worldPos, vec3 N) {
    if (pl.shadowMapIndex < 0) return 1.0;
    vec3 fragToLight = worldPos - pl.position;
    float currentDist = length(fragToLight);
    vec3 L = fragToLight / max(currentDist, 0.0001);
    vec3 toLight = -L;

    float cosTheta = clamp(dot(N, toLight), 0.0, 1.0);
    float bias = max(0.05 * (1.0 - cosTheta), 0.005);

    // Build a basis around L so the PCF disk is uniform regardless of L's direction
    vec3 up = abs(L.y) < 0.99 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 tangent = normalize(cross(up, L));
    vec3 bitangent = cross(L, tangent);

    float diskRadius = (1.0 + (currentDist / pl.radius)) / 25.0;

    const int samples = 16;
    float shadow = 0.0;
    for (int i = 0; i < samples; i++) {
        float angle = (float(i) / float(samples)) * 2.0 * PI;
        float r = diskRadius * sqrt(fract(sin(float(i) * 12.9898) * 43758.5453)); // cheap jitter
        vec2 offset2D = vec2(cos(angle), sin(angle)) * diskRadius;
        vec3 sampleDir = normalize(L + tangent * offset2D.x + bitangent * offset2D.y);

        float closestLinear = linearizeDepth(
        texture(plShadows[pl.shadowMapIndex], sampleDir).r,
        PL_SHADOW_NEAR, pl.radius);
        shadow += (currentDist - bias > closestLinear) ? 0.0 : 1.0;
    }
    return shadow / float(samples);
}

layout(location = 0) out vec4 outColor;

const float MAX_REFLECTION_LOD = 4.0;

float distributionGGX(vec3 N, vec3 H, float roughness) {
    float a = roughness * roughness;
    float a2 = a * a;
    float NdotH = max(dot(N, H), 0.0);
    float NdotH2 = NdotH * NdotH;
    float denom = (NdotH2 * (a2 - 1.0) + 1.0);
    return a2 / (PI * denom * denom);
}

float geometrySchlickGGX(float NdotV, float roughness) {
    float r = roughness + 1.0;
    float k = (r * r) / 8.0;
    return NdotV / (NdotV * (1.0 - k) + k);
}

float geometrySmith(vec3 N, vec3 V, vec3 L, float roughness) {
    float NdotV = max(dot(N, V), 0.0);
    float NdotL = max(dot(N, L), 0.0);
    return geometrySchlickGGX(NdotV, roughness) * geometrySchlickGGX(NdotL, roughness);
}

vec3 fresnelSchlick(float cosTheta, vec3 F0) {
    return F0 + (1.0 - F0) * pow(clamp(1.0 - cosTheta, 0.0, 1.0), 5.0);
}

vec3 shade(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 albedo, float roughness, float metallic, vec3 F0) {
    vec3 H = normalize(V + L);

    float NDF = distributionGGX(N, H, roughness);
    float G = geometrySmith(N, V, L, roughness);
    vec3 F = fresnelSchlick(max(dot(H, V), 0.0), F0);

    vec3 numerator = NDF * G * F;
    float denom = 4.0 * max(dot(N, V), 0.0) * max(dot(N, L), 0.0) + 0.0001;
    vec3 specular = numerator / denom;

    vec3 kS = F;
    vec3 kD = (vec3(1.0) - kS) * (1.0 - metallic);

    float NdotL = max(dot(N, L), 0.0);
    return (kD * albedo / PI + specular) * radiance * NdotL;
}

float wrapDiffuse(float NdotL) {
    return NdotL * 0.5 + 0.5;
}

vec3 shadeTwoSided(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 albedo, float roughness, float metallic, vec3 F0) {
    float rawNdotL = dot(N, L);
    float diffuseTerm = wrapDiffuse(rawNdotL);
    float specNdotL = max(rawNdotL, 0.0);

    vec3 H = normalize(V + L);
    float NDF = distributionGGX(N, H, roughness);
    float G = geometrySmith(N, V, L, roughness);
    vec3 F = fresnelSchlick(max(dot(H, V), 0.0), F0);

    vec3 numerator = NDF * G * F;
    float denom = 4.0 * max(dot(N, V), 0.0) * specNdotL + 0.0001;
    vec3 specular = numerator / denom;

    vec3 kS = F;
    vec3 kD = (vec3(1.0) - kS) * (1.0 - metallic);

    return (kD * albedo / PI) * radiance * diffuseTerm + specular * radiance * specNdotL;
}

int chooseCascade(vec3 worldPos) {
    float cameraDistance = length(push_constants.cameraPos - worldPos);
    if (cameraDistance <= shadowMatrix.cascadeSplits.x) return 0;
    if (cameraDistance <= shadowMatrix.cascadeSplits.y) return 1;
    if (cameraDistance <= shadowMatrix.cascadeSplits.z) return 2;
    return 3;
}

float computeShadow(vec3 worldPos, vec3 N, vec3 L) {
    int cascade = chooseCascade(worldPos);
    vec4 lightSpacePos = shadowMatrix.lightViewProj[cascade] * vec4(worldPos, 1.0);
    vec3 projCoords = lightSpacePos.xyz / lightSpacePos.w;
    projCoords.xy = projCoords.xy * 0.5 + 0.5;

    if (projCoords.z > 1.0 || projCoords.z < 0.0 || projCoords.x < 0.0 || projCoords.x > 1.0
    || projCoords.y < 0.0 || projCoords.y > 1.0) {
        return 1.0;
    }

    float currentDepth = projCoords.z;
    float cascadeBiasScale = 1.0 + float(cascade) * 0.35;
    float bias = max(0.0025 * cascadeBiasScale * (1.0 - dot(N, L)), 0.0008 * cascadeBiasScale);

    float shadow = 0.0;
    vec2 texelSize = 1.0 / vec2(textureSize(shadowMap, 0).xy);
    for (int x = -1; x <= 1; x++) {
        for (int y = -1; y <= 1; y++) {
            vec3 uv = vec3(projCoords.xy + vec2(x, y) * texelSize, float(cascade));
            float pcfDepth = texture(shadowMap, uv).r;
            shadow += currentDepth - bias > pcfDepth ? 0.0 : 1.0;
        }
    }
    return shadow / 9.0;
}

float sampleSpotShadow(SpotLight sp, int spotIndex, vec3 worldPos, vec3 N) {
    int layer = int(shadowMatrix.spShadowLayers[spotIndex]);
    if (layer < 0) return 1.0;
    mat4 lvp = shadowMatrix.spLightViewProjs[spotIndex];
    vec4 lightSpacePos = lvp * vec4(worldPos, 1.0);
    vec3 proj = lightSpacePos.xyz / lightSpacePos.w;
    proj.xy = proj.xy * 0.5 + 0.5;

    if (proj.z > 1.0 || proj.z < 0.0 || proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0)
        return 1.0;

    vec3 L = normalize(sp.position - worldPos);
    float bias = max(0.005 * (1.0 - max(dot(N, L), 0.0)), 0.001);

    float shad = 0.0;
    vec2 texelSize = 1.0 / vec2(textureSize(spotShadowMap, 0).xy);
    for (int x = -1; x <= 1; x++) {
        for (int y = -1; y <= 1; y++) {
            vec3 uv = vec3(proj.xy + vec2(x, y) * texelSize, float(layer));
            float pcfDepth = texture(spotShadowMap, uv).r;
            shad += proj.z - bias > pcfDepth ? 0.0 : 1.0;
        }
    }
    return shad / 9.0;
}

struct ProbeData {
    vec3 position;
    float isActive;
    vec3 boxMin;
    float _pad0;
    vec3 boxMax;
    float _pad1;
};

layout(set = 0, binding = 16) readonly buffer ProbeMeta {
    ProbeData probes[4];
};
layout(set = 0, binding = 12) uniform samplerCube probeMaps[4];

// Box-projected parallax correction: bends R so it appears to reflect off the probe's box surface
// instead of infinity, making reflections track the shaded point's actual position within the room.
vec3 parallaxCorrect(vec3 worldPos, vec3 R, vec3 boxMin, vec3 boxMax, vec3 probePos) {
    vec3 invR = 1.0 / R;
    vec3 t1 = (boxMax - worldPos) * invR;
    vec3 t0 = (boxMin - worldPos) * invR;
    vec3 tmax = max(t0, t1);
    float dist = min(min(tmax.x, tmax.y), tmax.z);

    vec3 intersection = worldPos + R * dist;
    return normalize(intersection - probePos);
}

// Smooth falloff weight based on how deep inside the box the point is (0 at edge, 1 at center-ish),
// used to blend between overlapping probes rather than hard-switching.
float boxInfluenceWeight(vec3 worldPos, vec3 boxMin, vec3 boxMax) {
    if (any(lessThan(worldPos, boxMin)) || any(greaterThan(worldPos, boxMax))) return 0.0;

    vec3 center = (boxMin + boxMax) * 0.5;
    vec3 halfSize = (boxMax - boxMin) * 0.5;
    vec3 normalizedDist = abs(worldPos - center) / max(halfSize, vec3(0.0001));
    float edgeDist = 1.0 - max(max(normalizedDist.x, normalizedDist.y), normalizedDist.z);
    return clamp(edgeDist * 20.0, 0.0, 1.0); // ramps over only the outer 5% of the box, not 25%
}

vec3 sampleSpecularIBL(vec3 worldPos, vec3 N, vec3 V, float roughness) {
    vec3 R = reflect(-V, N);

    vec3 accumulated = vec3(0.0);
    float totalWeight = 0.0;

    for (int i = 0; i < 4; i++) {
        if (probes[i].isActive < 0.0) continue;

        float weight = boxInfluenceWeight(worldPos, probes[i].boxMin, probes[i].boxMax);
        if (weight <= 0.0) continue;

        vec3 correctedR = parallaxCorrect(worldPos, R, probes[i].boxMin, probes[i].boxMax, probes[i].position);
        vec3 sampled = textureLod(probeMaps[i], correctedR, roughness * MAX_REFLECTION_LOD).rgb;

        accumulated += sampled * weight;
        totalWeight += weight;
    }

    vec3 globalFallback = textureLod(prefilteredEnvMap, R, roughness * MAX_REFLECTION_LOD).rgb;

    // remaining weight (1.0 - totalWeight, clamped) goes to the global HDRI Ã¢â‚¬â€ smooth transition
    // out of a room into open sky, rather than an abrupt cut
    float remainingWeight = clamp(1.0 - totalWeight, 0.0, 1.0);
    accumulated += globalFallback * remainingWeight;
    totalWeight += remainingWeight;

    return totalWeight > 0.0 ? accumulated / totalWeight : globalFallback;
}

void main() {
    float depth = subpassLoad(inDepth).r;
    if (depth >= 0.9999) {
        vec2 ndc = (gl_FragCoord.xy / push_constants.screenSize) * 2.0 - 1.0;
        vec4 worldDir = push_constants.invViewProj * vec4(ndc.x, -ndc.y, 1.0, 1.0);
        worldDir /= worldDir.w;
        vec3 dir = normalize(worldDir.xyz);
        vec4 sky = textureLod(skyboxCubemap, dir, 0.0);
        outColor = vec4(sky.rgb, 1.0);
        return;
    }
    vec4 albedoSample = subpassLoad(inAlbedo);
    vec4 normalSample = subpassLoad(inNormal);
    vec4 positionSample = subpassLoad(inPosition);

    vec3 albedo = albedoSample.rgb;
    vec3 N = normalize(normalSample.xyz);
    vec3 worldPos = positionSample.xyz;

    float roughness = clamp(positionSample.w, 0.04, 1.0);
    float metallic = clamp(normalSample.w, 0.0, 1.0);

    vec3 V = normalize(push_constants.cameraPos - worldPos);
    vec3 F0 = mix(vec3(0.04), albedo, metallic);

    // ── Debug visualization modes (F10 cycles) ──────────────────────────
    if (push_constants.debugMode == 1) { outColor = vec4(N * 0.5 + 0.5, 1.0); return; }
    if (push_constants.debugMode == 2) { outColor = vec4(fract(worldPos * 0.1), 1.0); return; }
    if (push_constants.debugMode == 7) {
        vec3 toLight = lights[0].position - worldPos;
        float dist = length(toLight);
        vec3 L = toLight / max(dist, 0.0001);
        outColor = vec4(vec3(max(dot(N, L), 0.0)), 1.0);
        return;
    }
    if (push_constants.debugMode >= 3 && push_constants.debugMode <= 5) {
        PointLight pl = lights[0];
        vec3 fragToLight = worldPos - pl.position;
        float currentDist = length(fragToLight);
        vec3 L = fragToLight / max(currentDist, 0.0001);
        if (push_constants.debugMode == 3) {
            outColor = vec4(vec3(samplePointShadow(pl, worldPos, N)), 1.0);
            return;
        }
        if (push_constants.debugMode == 4) {
            vec3 absL = abs(L);
            float maxC = max(absL.x, max(absL.y, absL.z));
            int face;
            if (maxC == absL.x) face = L.x > 0.0 ? 0 : 1;
            else if (maxC == absL.y) face = L.y > 0.0 ? 2 : 3;
            else face = L.z > 0.0 ? 4 : 5;
            vec3 faceColors[6];
            faceColors[0] = vec3(1.0, 0.0, 0.0);  // +X red
            faceColors[1] = vec3(0.4, 0.0, 0.0);  // -X dark red
            faceColors[2] = vec3(0.0, 1.0, 0.0);  // +Y green
            faceColors[3] = vec3(0.0, 0.4, 0.0);  // -Y dark green
            faceColors[4] = vec3(0.0, 0.0, 1.0);  // +Z blue
            faceColors[5] = vec3(0.0, 0.0, 0.4);  // -Z dark blue
            outColor = vec4(faceColors[face], 1.0);
            return;
        }
        if (push_constants.debugMode == 5) {
            if (pl.shadowMapIndex < 0) { outColor = vec4(1.0); return; }
            outColor = vec4(vec3(texture(plShadows[pl.shadowMapIndex], L).r), 1.0);
            return;
        }
    }

    vec3 result = vec3(0.0);

    // DIRECTIONAL LIGHT
    {
        vec3 L = normalize(-light.dirDirection);
        vec3 radiance = light.dirColor * light.dirIntensity;
        float shadow = computeShadow(worldPos, N, L);
        result += shade(N, V, L, radiance, albedo, roughness, metallic, F0) * shadow;
    }

    // POINT LIGHTS
    for (int i = 0; i < light.pointLightCount; i++) {
        PointLight pl = lights[i];
        vec3 toLight = pl.position - worldPos;
        float dist = length(toLight);
        if (dist > pl.radius) continue;
        vec3 L = toLight / max(dist, 0.0001);

        float distSq  = dist * dist;
        float radiusSq = pl.radius * pl.radius;
        float windowing = clamp(1.0 - (distSq * distSq) / (radiusSq * radiusSq), 0.0, 1.0);
        float falloff   = (windowing * windowing) / (distSq + 1.0);

        vec3 radiance = pl.color * pl.intensity * falloff;
        float shadow = samplePointShadow(pl, worldPos, N);

        result += shade(N, V, L, radiance, albedo, roughness, metallic, F0) * shadow;
    }

    // SPOTLIGHTS
    for (int i = 0; i < light.spotLightCount; i++) {
        SpotLight sp = spots[i];
        vec3 toLight = sp.position - worldPos;
        float dist = length(toLight);
        if (dist > sp.radius) continue;
        vec3 L = toLight / max(dist, 0.0001);

        // Cone test: dot from light dir toward fragment vs cone axis direction
        float cosAngle = dot(-L, sp.direction);
        if (cosAngle < sp.coneCos) continue;

        // Soft cone edge
        float coneAttenuation = smoothstep(sp.coneCos, sp.coneCos + 0.02, cosAngle);

        // Distance falloff (same windowing as point lights)
        float distSq  = dist * dist;
        float radiusSq = sp.radius * sp.radius;
        float windowing = clamp(1.0 - (distSq * distSq) / (radiusSq * radiusSq), 0.0, 1.0);
        float falloff   = (windowing * windowing) / (distSq + 1.0);

        // Energy-conserving: total energy stays constant as cone widens, so intensity is
        // divided by solid angle. Narrower cone = more concentrated brightness.
        float coneSolidAngle = 2.0 * PI * (1.0 - sp.coneCos);
        float concentrationFactor = max(coneSolidAngle, 0.01);

        vec3 radiance = sp.color * sp.intensity * falloff * coneAttenuation / concentrationFactor;
        float shadow = sampleSpotShadow(sp, i, worldPos, N);

        result += shade(N, V, L, radiance, albedo, roughness, metallic, F0) * shadow;
    }

    // AMBIENT — always 5% of each light source's intensity, blended (never summed) across
    // lights so multiple sources tint the shadows without stacking into a blowout. Purely
    // light-derived: no irradiance map, no IBL, no ambient when there are no lights.
    vec3 ambientLight = vec3(0.0);
    ambientLight = max(ambientLight, light.dirColor * light.dirIntensity * 0.05);
    for (int i = 0; i < light.pointLightCount; i++) {
        PointLight pl = lights[i];
        vec3 toLight = pl.position - worldPos;
        float dist = length(toLight);
        float distSq = dist * dist;
        float radiusSq = pl.radius * pl.radius;
        float windowing = clamp(1.0 - (distSq * distSq) / (radiusSq * radiusSq), 0.0, 1.0);
        float falloff = (windowing * windowing) / (distSq + 1.0);
        ambientLight = max(ambientLight, pl.color * pl.intensity * falloff * 0.05);
    }
    for (int i = 0; i < light.spotLightCount; i++) {
        SpotLight sp = spots[i];
        vec3 toLight = sp.position - worldPos;
        float dist = length(toLight);
        float distSq = dist * dist;
        float radiusSq = sp.radius * sp.radius;
        float windowing = clamp(1.0 - (distSq * distSq) / (radiusSq * radiusSq), 0.0, 1.0);
        float falloff = (windowing * windowing) / (distSq + 1.0);
        vec3 L = toLight / max(dist, 0.0001);
        float coneAtten = smoothstep(sp.coneCos, sp.coneCos + 0.02, dot(-L, sp.direction));
        ambientLight = max(ambientLight, sp.color * sp.intensity * falloff * coneAtten * 0.05);
    }

    vec3 kS = fresnelSchlick(max(dot(N, V), 0.0), F0);
    vec3 kD = (1.0 - kS) * (1.0 - metallic);

    vec3 ambient = kD * albedo * ambientLight;
    result += ambient;

    // SPECULAR IBL — environment reflections only. The prefiltered map is black when no HDRI
    // is loaded, so IBL can never leak garbage into a lightless scene.
    vec3 prefilteredColor = sampleSpecularIBL(worldPos, N, V, roughness);
    vec2 envBRDF = texture(brdfLUT, vec2(max(dot(N, V), 0.0), roughness)).rg;
    vec3 specularIBL = prefilteredColor * (F0 * envBRDF.x + vec3(envBRDF.y));
    result += specularIBL;

    outColor = vec4(result, 1.0);
}