#version 450

layout(location = 0) in vec4 fragColor;
layout(location = 1) in vec2 fragLocalPos;
layout(location = 2) in vec2 fragHalfSize;
layout(location = 3) in float fragRadius;
layout(location = 4) in float fragBlur;

layout(location = 0) out vec4 outColor;

// Signed distance from p to a box of half-size b with rounded corners of radius r.
// Negative inside, positive outside, 0 exactly on the edge.
float roundedBoxSDF(vec2 p, vec2 halfSize, float radius) {
    vec2 q = abs(p) - halfSize + radius;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}

void main() {
    float dist = roundedBoxSDF(fragLocalPos, fragHalfSize, fragRadius);
    float edgeSoftness = max(fragBlur, 0.75); // floor so edges never look aliased even with blur=0
    float alpha = 1.0 - smoothstep(-edgeSoftness, edgeSoftness, dist);
    outColor = vec4(fragColor.rgb, fragColor.a * alpha);
}