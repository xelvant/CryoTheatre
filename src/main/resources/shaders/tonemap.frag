// TONEMAP.FRAG
// Final composite: SSAO, bloom, depth-aware motion blur, then ACES tonemapping.
// Motion blur uses dilated velocity, tile-max adaptive samples, depth-aware reconstruction,
// and foreground/background separation to prevent bleeding across depth discontinuities.
#version 450

layout(set = 0, binding = 0) uniform sampler2D hdrColor;
layout(std430, set = 0, binding = 1) readonly buffer LuminanceBuffer {
    float avgLuminance;
};
layout(set = 0, binding = 2) uniform sampler2D ssaoTex;
layout(set = 0, binding = 3) uniform sampler2D bloomTex;
layout(set = 0, binding = 4) uniform sampler2D velocityTex;
layout(set = 0, binding = 5) uniform sampler2D depthTex;
layout(set = 0, binding = 6) uniform sampler2D tileMaxTex;
layout(set = 0, binding = 7) uniform sampler2D rawVelocityTex;

layout(push_constant) uniform PC {
    vec2 screenSize;
    float motionEnabled;
    float motionStrength;
    int motionSamples;
    float maxBlurRadius;
    float shutterAngle;
    float minVelocityThreshold;
    int debugMode;
} pc;

layout(location = 0) out vec4 outColor;

const float NEAR = 0.1;
const float FAR = 1000.0;

float linearizeDepth(float d) {
    return (2.0 * NEAR) / (FAR + NEAR - d * (FAR - NEAR));
}

vec3 acesFilm(vec3 x) {
    float a = 2.51;
    float b = 0.03;
    float c = 2.43;
    float d = 0.59;
    float e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}

vec3 motionBlur(vec3 centerColor, vec2 uv) {
    if (pc.motionEnabled < 0.5) return centerColor;

    float centerDepth = texture(depthTex, uv).r;
    if (centerDepth >= 0.9999) return centerColor;

    vec2 vel = texture(velocityTex, uv).xy;
    float speed = length(vel);
    if (speed < pc.minVelocityThreshold) return centerColor;

    vec2 dir = vel / speed;

    ivec2 tileCoord = ivec2(uv * pc.screenSize / 16.0);
    vec2 tileMax = texture(tileMaxTex, vec2(tileCoord) / ceil(pc.screenSize / 16.0)).xy;
    float tileMaxSpeed = length(tileMax);

    float adaptiveT = clamp(tileMaxSpeed / (pc.screenSize.x * 0.5), 0.0, 1.0);
    int samples = max(2, int(float(pc.motionSamples) * adaptiveT));
    samples = min(samples, pc.motionSamples);

    float t = min(speed * pc.motionStrength * pc.shutterAngle, pc.maxBlurRadius);

    vec3 accumColor = centerColor;
    float totalWeight = 1.0;
    float centerLinDepth = linearizeDepth(centerDepth);

    for (int i = 1; i < samples; i++) {
        float offset = float(i) / float(samples - 1);
        vec2 sampleUV = uv + dir * offset * t;
        sampleUV = clamp(sampleUV, vec2(0.001), vec2(0.999));

        float sampleDepth = texture(depthTex, sampleUV).r;
        float sampleLinDepth = linearizeDepth(sampleDepth);

        vec3 sampleColor = texture(hdrColor, sampleUV).rgb;

        float depthDiff = abs(centerLinDepth - sampleLinDepth);
        float depthThreshold = centerLinDepth * 0.05;

        float depthWeight = 1.0;
        if (depthDiff > depthThreshold) {
            if (sampleLinDepth > centerLinDepth) {
                depthWeight = 0.1;
            } else {
                depthWeight = exp(-depthDiff * 10.0);
            }
        }

        vec2 sampleVel = texture(velocityTex, sampleUV).xy;
        float velDiff = length(vel - sampleVel);
        float velWeight = 1.0 / (1.0 + velDiff * 0.1);

        float weight = depthWeight * velWeight;
        accumColor += sampleColor * weight;
        totalWeight += weight;
    }

    for (int i = 1; i < samples; i++) {
        float offset = float(i) / float(samples - 1);
        vec2 sampleUV = uv - dir * offset * t;
        sampleUV = clamp(sampleUV, vec2(0.001), vec2(0.999));

        float sampleDepth = texture(depthTex, sampleUV).r;
        float sampleLinDepth = linearizeDepth(sampleDepth);

        vec3 sampleColor = texture(hdrColor, sampleUV).rgb;

        float depthDiff = abs(centerLinDepth - sampleLinDepth);
        float depthThreshold = centerLinDepth * 0.05;

        float depthWeight = 1.0;
        if (depthDiff > depthThreshold) {
            if (sampleLinDepth > centerLinDepth) {
                depthWeight = 0.1;
            } else {
                depthWeight = exp(-depthDiff * 10.0);
            }
        }

        vec2 sampleVel = texture(velocityTex, sampleUV).xy;
        float velDiff = length(vel - sampleVel);
        float velWeight = 1.0 / (1.0 + velDiff * 0.1);

        float weight = depthWeight * velWeight;
        accumColor += sampleColor * weight;
        totalWeight += weight;
    }

    return accumColor / totalWeight;
}

vec3 debugView(vec2 uv) {
    if (pc.debugMode == 1) {
        vec2 vel = texture(rawVelocityTex, uv).xy;
        float speed = length(vel);
        return vec3(speed * 5.0, speed * 2.0, speed);
    } else if (pc.debugMode == 2) {
        vec2 vel = texture(rawVelocityTex, uv).xy;
        return vec3(abs(vel.x) * 10.0, abs(vel.y) * 10.0, 0.0);
    } else if (pc.debugMode == 3) {
        vec2 vel = texture(velocityTex, uv).xy;
        float speed = length(vel);
        return vec3(speed * 5.0, speed * 2.0, speed);
    } else if (pc.debugMode == 4) {
        ivec2 tileCoord = ivec2(uv * pc.screenSize / 16.0);
        vec2 tileMax = texture(tileMaxTex, vec2(tileCoord) / ceil(pc.screenSize / 16.0)).xy;
        float speed = length(tileMax);
        return vec3(speed * 2.0, speed, speed * 3.0);
    } else if (pc.debugMode == 5) {
        float depth = texture(depthTex, uv).r;
        float lin = linearizeDepth(depth);
        return vec3(lin * 2.0, lin, lin * 0.5);
    }
    return texture(hdrColor, uv).rgb;
}

void main() {
    ivec2 texSize = textureSize(hdrColor, 0);
    vec2 uv = gl_FragCoord.xy / vec2(texSize);

    if (pc.debugMode > 0) {
        vec3 debug = debugView(uv);
        outColor = vec4(acesFilm(debug * 0.5), 1.0);
        return;
    }

    vec3 hdr = texture(hdrColor, uv).rgb;
    hdr = motionBlur(hdr, uv);

    float ao = texture(ssaoTex, uv).r;
    hdr *= mix(1.0, ao, 1.0);

    const float bloomStrength = 0.6;
    vec3 bloom = texture(bloomTex, uv).rgb;
    hdr += bloom * bloomStrength;

    const float calibration = 0.09;
    float exposure = clamp(calibration / max(avgLuminance, 1e-4), 0.0, 2.0);
    vec3 mapped = acesFilm(hdr * exposure);

    outColor = vec4(mapped, 1.0);
}
