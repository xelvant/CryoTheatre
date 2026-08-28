// VOLUMETRIC_COMPOSITE.FRAG
#version 450

layout(set = 0, binding = 0) uniform sampler2D litColor;
layout(input_attachment_index = 0, set = 0, binding = 1) uniform subpassInput inDepth;
layout(set = 0, binding = 2) uniform sampler3D froxelVolume;
layout(input_attachment_index = 1, set = 0, binding = 3) uniform subpassInput inPosition;

layout(push_constant) uniform PC {
    mat4 invViewProj;
    vec3 cameraPos;
    float nearPlane;
    float farPlane;
    float _pad0;
    float _pad1;
    int debugMode;
} pc;

layout(location = 0) out vec4 outColor;

float linearizeDepth(float ndcZ) {
    // reconstruct world-space distance from stored NDC depth via invViewProj + cameraPos
    vec2 uv = gl_FragCoord.xy; // unused directly, kept for clarity
    return ndcZ; // placeholder, actual distance computed in main() via world pos
}

// maps a linear camera-space distance to a froxel Z slice index (matches sliceToDepth in froxel_inject.comp)
float depthToSliceT(float dist) {
    float t = log(dist / pc.nearPlane) / log(pc.farPlane / pc.nearPlane);
    return clamp(t, 0.0, 1.0);
}

void main() {
    vec2 screenUV = gl_FragCoord.xy / textureSize(litColor, 0);
    vec3 base = texture(litColor, screenUV).rgb;

    float depth = subpassLoad(inDepth).r;
    if (depth >= 0.999) {  // was 0.9999 — loosen so any near-far-plane pixel skips fog entirely
        outColor = vec4(base, 1.0);
        return;
    }

    vec3 worldPos = subpassLoad(inPosition).xyz;
    float distance = length(worldPos - pc.cameraPos);
    float edgeFade = 1.0 - smoothstep(pc.farPlane * 0.85, pc.farPlane, distance);
    distance = min(distance, pc.farPlane);  // NEW — hard clamp, no Inf/NaN can propagate past this
    float sliceT = depthToSliceT(distance);

    vec3 accumulatedScatter = vec3(0.0);
    float accumulatedTransmittance = 1.0;

    const int STEPS = 20; // tune for cost vs quality
    float stepDist = distance / float(STEPS);

    for (int i = 0; i < STEPS; i++) {
        float t = (float(i) + 0.5) / float(STEPS);
        float sampleDist = t * distance;
        float sliceT = depthToSliceT(sampleDist);

        vec4 froxel = texture(froxelVolume, vec3(screenUV, sliceT));
        vec3 stepScatter = froxel.rgb;
        float stepExtinction = froxel.a;

        float stepTransmittance = exp(-stepExtinction * stepDist * 0.1);
        accumulatedScatter += accumulatedTransmittance * stepScatter * (1.0 - stepTransmittance);
        accumulatedTransmittance *= stepTransmittance;
    }

    vec3 result = base * mix(1.0, max(accumulatedTransmittance, 0.15), edgeFade) + accumulatedScatter * edgeFade;

    if (pc.debugMode == 6) { outColor = vec4(accumulatedScatter, 1.0); return; }

    outColor = vec4(result, 1.0);
}