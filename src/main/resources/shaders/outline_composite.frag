// OUTLINE_COMPOSITE.FRAG — Sobel edge-detect on the selection mask and blend
// the orange selection outline over the (already volumetric-composited) HDR color.
// The mask is sampled as a texture so neighboring texels can be read (subpassLoad
// has no offset overload); it is still an input attachment of the render pass.
#version 450

layout(set = 0, binding = 0) uniform sampler2D uMask;

layout(push_constant) uniform PC {
    vec2 screenSize;
} pc;

layout(location = 0) out vec4 outColor;

const vec3 OUTLINE_COLOR = vec3(1.0, 0.549, 0.078); // Blender "ThemeSelection" orange

void main() {
    vec2 uv = gl_FragCoord.xy / pc.screenSize;
    float c  = textureOffset(uMask, uv, ivec2( 0,  0)).r;
    float tl = textureOffset(uMask, uv, ivec2(-1, -1)).r;
    float t  = textureOffset(uMask, uv, ivec2( 0, -1)).r;
    float tr = textureOffset(uMask, uv, ivec2( 1, -1)).r;
    float l  = textureOffset(uMask, uv, ivec2(-1,  0)).r;
    float r  = textureOffset(uMask, uv, ivec2( 1,  0)).r;
    float bl = textureOffset(uMask, uv, ivec2(-1,  1)).r;
    float b  = textureOffset(uMask, uv, ivec2( 0,  1)).r;
    float br = textureOffset(uMask, uv, ivec2( 1,  1)).r;

    float gx = -tl - 2.0 * l - bl + tr + 2.0 * r + br;
    float gy = -tl - 2.0 * t - tr + bl + 2.0 * b + br;
    float edge = clamp(sqrt(gx * gx + gy * gy), 0.0, 1.0);

    if (edge <= 0.01) discard;
    outColor = vec4(OUTLINE_COLOR, edge);
}
