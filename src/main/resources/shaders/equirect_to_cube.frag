#version 450
#extension GL_EXT_multiview : enable

layout(location = 0) in vec3 outDir;
layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 1) uniform sampler2D equirectMap;

const float PI = 3.14159265359;

vec2 sampleSphericalMap(vec3 dir) {
    vec2 uv = vec2(atan(dir.z, dir.x), asin(dir.y));
    uv *= vec2(1.0 / (2.0 * PI), 1.0 / PI);
    uv += 0.5;
    return uv;
}

void main() {
    vec3 dir = normalize(outDir);
    vec2 uv = sampleSphericalMap(dir);
    outColor = texture(equirectMap, uv);
}