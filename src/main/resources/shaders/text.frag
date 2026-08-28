// text.frag

#version 450

layout(location = 0) in vec2 fragUV;
layout(location = 1) in vec4 fragColor;

layout(location = 0) out vec4 outColor;

layout(binding = 0) uniform sampler2D fontAtlas;

void main() {
    // Atlas stores coverage in a single channel (glyph pixel = opaque, background = transparent).
    // Sampling .r as coverage keeps this working whether the atlas is baked R8 or RGBA8 with
    // color already baked white — either way coverage lives in .r/.a consistently if we bake it as such.
    float coverage = texture(fontAtlas, fragUV).r;
    outColor = vec4(fragColor.rgb, fragColor.a * coverage);
}
