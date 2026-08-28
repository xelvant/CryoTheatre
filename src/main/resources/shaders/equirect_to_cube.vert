#version 450
#extension GL_EXT_multiview : enable

layout(location = 0) out vec3 outDir;

layout(set = 0, binding = 0) uniform ViewMatrices {
    mat4 invViews[6];
} views;

void main() {
    vec2 positions[3] = vec2[](
            vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0)
    );
    gl_Position = vec4(positions[gl_VertexIndex], 0.0, 1.0);

    vec4 dir4 = views.invViews[gl_ViewIndex] * vec4(positions[gl_VertexIndex].x, positions[gl_VertexIndex].y, -1.0, 0.0);
    outDir = dir4.xyz;
}