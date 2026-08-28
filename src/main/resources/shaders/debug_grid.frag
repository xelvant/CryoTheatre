#version 450

layout(input_attachment_index = 3, set = 0, binding = 5) uniform subpassInput inDepth;

layout(push_constant) uniform PushConstants {
    mat4 invViewProj;
    vec3 cameraPos;
    vec2 screenSize;
} pc;

layout(binding = 3) uniform LightUbo {
    vec3 dirDirection;
    float _pad0;
    vec3 dirColor;
    float dirIntensity;
    int pointLightCount;
} light;

layout(location = 0) out vec4 outColor;

void main() {
    vec2 ndc = (gl_FragCoord.xy / pc.screenSize) * 2.0 - 1.0;
    float depth = subpassLoad(inDepth).r;

    vec4 near4 = pc.invViewProj * vec4(ndc.x, -ndc.y, 0.0, 1.0);
    vec4 far4  = pc.invViewProj * vec4(ndc.x, -ndc.y, 1.0, 1.0);
    near4 /= near4.w;
    far4  /= far4.w;

    vec3 rayOrigin = near4.xyz;
    vec3 rayDir = normalize(far4.xyz - near4.xyz);

    bool isGeometry = depth < 0.9999;

    vec3 worldPos;
    if (isGeometry) {
        vec4 clipPos = vec4(ndc.x, -ndc.y, depth, 1.0);
        vec4 wp = pc.invViewProj * clipPos;
        worldPos = wp.xyz / wp.w;
        if (abs(worldPos.y) > 0.1) discard;
    } else {
        if (abs(rayDir.y) < 0.0001) discard;
        float t = -rayOrigin.y / rayDir.y;
        if (t < 0.0) discard;
        worldPos = rayOrigin + rayDir * t;
    }

    float gx = abs(fract(worldPos.x - 0.5) - 0.5);
    float gz = abs(fract(worldPos.z - 0.5) - 0.5);

    float mgx = abs(fract(worldPos.x / 5.0 - 0.5) - 0.5) * 5.0;
    float mgz = abs(fract(worldPos.z / 5.0 - 0.5) - 0.5) * 5.0;

    float fw = max(fwidth(worldPos.x), fwidth(worldPos.z));

    float fineLine = 0.03;
    float fineX = 1.0 - smoothstep(fineLine - fw, fineLine + fw, gx);
    float fineZ = 1.0 - smoothstep(fineLine - fw, fineLine + fw, gz);
    float fine = max(fineX, fineZ);

    float majorLine = 0.06;
    float majorX = 1.0 - smoothstep(majorLine - fw * 2.0, majorLine + fw * 2.0, mgx);
    float majorZ = 1.0 - smoothstep(majorLine - fw * 2.0, majorLine + fw * 2.0, mgz);
    float major = max(majorX, majorZ);

    float axisLine = 0.1;
    float axisX = 1.0 - smoothstep(axisLine - fw, axisLine + fw, abs(worldPos.z));
    float axisZ = 1.0 - smoothstep(axisLine - fw, axisLine + fw, abs(worldPos.x));

    vec3 gridColor = vec3(0.0);
    float gridAlpha = 0.0;

    gridColor = mix(gridColor, vec3(0.35), fine);
    gridAlpha = max(gridAlpha, fine * 0.5);

    gridColor = mix(gridColor, vec3(0.45), major);
    gridAlpha = max(gridAlpha, major * 0.7);

    gridColor = mix(gridColor, vec3(0.9, 0.2, 0.2), axisX);
    gridAlpha = max(gridAlpha, axisX * 0.9);

    gridColor = mix(gridColor, vec3(0.2, 0.2, 0.9), axisZ);
    gridAlpha = max(gridAlpha, axisZ * 0.9);

    float yFade = isGeometry ? (1.0 - smoothstep(0.0, 0.1, abs(worldPos.y))) : 1.0;
    float dist = length(worldPos - pc.cameraPos);
    float distFade = 1.0 - smoothstep(30.0, 60.0, dist);

    float alpha = gridAlpha * yFade * distFade;
    if (alpha < 0.01) discard;

    outColor = vec4(gridColor, alpha);
}
