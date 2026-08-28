#version 450

layout(location = 0) in vec2 fragUV;

layout(set = 0, binding = 0) uniform sampler2D diffuseTexture;

layout(push_constant) uniform PushConstants {
    mat4 viewProj;
    float opacity;
} pc;

layout(location = 0) out vec4 outColor;

void main()
{
    vec4 texel = texture(diffuseTexture, fragUV);
    outColor = vec4(texel.rgb, texel.a * pc.opacity);
}
