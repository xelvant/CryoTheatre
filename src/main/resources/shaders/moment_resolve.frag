#version 450

layout(input_attachment_index = 0, set = 0, binding = 0) uniform subpassInput inMoment0;
layout(input_attachment_index = 1, set = 0, binding = 1) uniform subpassInput inMoment1;
layout(input_attachment_index = 2, set = 0, binding = 2) uniform subpassInput inMoment2;
layout(input_attachment_index = 3, set = 0, binding = 3) uniform subpassInput inMoment3;
layout(input_attachment_index = 4, set = 0, binding = 4) uniform subpassInput inReveal;
layout(input_attachment_index = 5, set = 0, binding = 5) uniform subpassInput inColorAccum;
layout(input_attachment_index = 6, set = 0, binding = 6) uniform subpassInput inDepth;

layout(location = 0) out vec4 outColor;

// MUST match the actual camera's near/far planes (see Lens.java: 0.1, 1000.0)
const float CAMERA_NEAR = 0.1;
const float CAMERA_FAR  = 1000.0;

// MUST match moment_gen.frag's warpDepth range exactly
const float DEPTH_NEAR = 0.1;
const float DEPTH_FAR  = 100.0;

// Converts Vulkan's nonlinear hardware depth [0,1] (zZeroToOne) back to
// linear view-space distance from the camera.
float linearizeDepth(float hardwareDepth) {
    // For a zZeroToOne perspective projection:
    // hardwareDepth = far / (far - near) - (far * near) / ((far - near) * viewZ)
    // Solving for viewZ (linear distance):
    return (CAMERA_NEAR * CAMERA_FAR) / (CAMERA_FAR - hardwareDepth * (CAMERA_FAR - CAMERA_NEAR));
}

float warpDepth(float linearDepth) {
    return clamp((linearDepth - DEPTH_NEAR) / (DEPTH_FAR - DEPTH_NEAR), 0.0, 1.0);
}

float reconstructTransmittance(float b[4], float d) {
    float b0 = 1.0;
    float b1 = b[0];
    float b2 = b[1];
    float b3 = b[2];
    float b4 = b[3];

    float d21 = b1 - b0 * b1 / b0;
    float d31 = b2 - b0 * b2 / b0;
    float d22 = b2 - b1 * b1 / b0;
    float d32 = b3 - b1 * b2 / b0;
    float d33 = b4 - b2 * b2 / b0;

    float l32 = d32 / max(d22, 1e-8);
    float d33_ = d33 - l32 * d32;

    float c2 = -(d21 / max(d22, 1e-8));
    float c3 = -(d31 / max(d33_, 1e-8) + l32 * c2);

    float c1_ = c2 - c3 * b2;
    float c0_ = -c2 * b1 - c3 * b3;

    float discriminant = max(c1_ * c1_ - 4.0 * c3 * c0_, 0.0);
    float sqrtDisc = sqrt(discriminant);
    float z1 = (-c1_ - sqrtDisc) / (2.0 * c3);
    float z2 = (-c1_ + sqrtDisc) / (2.0 * c3);
    if (z1 > z2) { float tmp = z1; z1 = z2; z2 = tmp; }

    float transmittance;
    if (d <= z1) {
        transmittance = 1.0;
    } else if (d <= z2) {
        transmittance = (d * z2 - b[0] * (d + z2) + b[1]) / ((z2 - z1) * (d - z1));
        transmittance = clamp(transmittance, 0.0, 1.0);
    } else {
        transmittance = (b[1] - b[0] * (z1 + z2) + z1 * z2) / ((d - z1) * (d - z2));
        transmittance = clamp(transmittance, 0.0, 1.0);
    }
    return transmittance;
}

void main() {
    float totalReveal = subpassLoad(inReveal).r;
    if (totalReveal > 0.999) discard;

    vec4 colorAccum = subpassLoad(inColorAccum);
    float weightSum = colorAccum.a;
    if (weightSum < 1e-4) discard;

    vec3 avgColor = colorAccum.rgb / weightSum;

    vec2 m0 = subpassLoad(inMoment0).rg;
    vec2 m1 = subpassLoad(inMoment1).rg;

    float b[4];
    b[0] = m0.x / weightSum;
    b[1] = m0.y / weightSum;
    b[2] = m1.x / weightSum;
    b[3] = m1.y / weightSum;

    float rawDepth = subpassLoad(inDepth).r;
    float linearDepth = linearizeDepth(rawDepth);
    float d = warpDepth(linearDepth);

    float transmittance = reconstructTransmittance(b, d);
    float alpha = clamp(1.0 - transmittance, 0.0, 1.0);

    outColor = vec4(avgColor, 0.1);
}