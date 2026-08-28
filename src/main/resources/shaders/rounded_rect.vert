#version 450

layout(location = 0) in vec2 inPosition;   // NDC screen position
layout(location = 1) in vec4 inColor;
layout(location = 2) in vec2 inLocalPos;   // fragment offset from rect center, in pixels
layout(location = 3) in vec2 inHalfSize;   // half-width/half-height of the rect, in pixels
layout(location = 4) in float inRadius;    // corner radius, in pixels
layout(location = 5) in float inBlur;      // edge softness, in pixels

layout(location = 0) out vec4 fragColor;
layout(location = 1) out vec2 fragLocalPos;
layout(location = 2) out vec2 fragHalfSize;
layout(location = 3) out float fragRadius;
layout(location = 4) out float fragBlur;

void main() {
    gl_Position = vec4(inPosition, 0.0, 1.0);
    fragColor = inColor;
    fragLocalPos = inLocalPos;
    fragHalfSize = inHalfSize;
    fragRadius = inRadius;
    fragBlur = inBlur;
}