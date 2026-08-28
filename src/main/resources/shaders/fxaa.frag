// FXAA.FRAG

#version 450

layout(set = 0, binding = 0) uniform sampler2D inputColor;

layout(push_constant) uniform pc {
    vec2 texelSize; // 1.0 / vec2(width, height)
} push;

layout(location = 0) in vec2 fragUV; // if you don't already pass UV, see vert shader below
layout(location = 0) out vec4 outColor;

float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }

void main() {
    vec2 uv = fragUV;
    vec3 rgbCenter = texture(inputColor, uv).rgb;

    vec3 rgbNW = texture(inputColor, uv + vec2(-1.0, -1.0) * push.texelSize).rgb;
    vec3 rgbNE = texture(inputColor, uv + vec2( 1.0, -1.0) * push.texelSize).rgb;
    vec3 rgbSW = texture(inputColor, uv + vec2(-1.0,  1.0) * push.texelSize).rgb;
    vec3 rgbSE = texture(inputColor, uv + vec2( 1.0,  1.0) * push.texelSize).rgb;

    float lumaCenter = luma(rgbCenter);
    float lumaNW = luma(rgbNW), lumaNE = luma(rgbNE), lumaSW = luma(rgbSW), lumaSE = luma(rgbSE);

    float lumaMin = min(lumaCenter, min(min(lumaNW, lumaNE), min(lumaSW, lumaSE)));
    float lumaMax = max(lumaCenter, max(max(lumaNW, lumaNE), max(lumaSW, lumaSE)));

    // low contrast area, skip AA entirely (big perf win, most pixels hit this)
    if (lumaMax - lumaMin < max(0.0312, lumaMax * 0.125)) {
        outColor = vec4(rgbCenter, 1.0);
        return;
    }

    vec2 dir;
    dir.x = -((lumaNW + lumaNE) - (lumaSW + lumaSE));
    dir.y =  ((lumaNW + lumaSW) - (lumaNE + lumaSE));

    float dirReduce = max((lumaNW + lumaNE + lumaSW + lumaSE) * 0.03125, 1.0 / 128.0);
    float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);

    dir = clamp(dir * rcpDirMin, vec2(-8.0), vec2(8.0)) * push.texelSize;

    vec3 rgbA = 0.5 * (
    texture(inputColor, uv + dir * (1.0/3.0 - 0.5)).rgb +
    texture(inputColor, uv + dir * (2.0/3.0 - 0.5)).rgb
    );
    vec3 rgbB = rgbA * 0.5 + 0.25 * (
    texture(inputColor, uv + dir * -0.5).rgb +
    texture(inputColor, uv + dir *  0.5).rgb
    );

    float lumaB = luma(rgbB);
    outColor = (lumaB < lumaMin || lumaB > lumaMax) ? vec4(rgbA, 1.0) : vec4(rgbB, 1.0);
}