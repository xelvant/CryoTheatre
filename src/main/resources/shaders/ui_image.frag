// ui_image.frag

#version 450
layout(location = 0) in vec2 fragUV;
layout(location = 1) in float fragAlpha;
layout(location = 0) out vec4 outColor;

layout(binding = 0) uniform sampler2D texSampler;

void main() {
    vec4 color = texture(texSampler, fragUV);
    outColor = vec4(color.rgb, color.a * fragAlpha);
}