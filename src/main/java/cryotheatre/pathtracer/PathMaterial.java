package cryotheatre.pathtracer;

import org.joml.Vector3f;

public final class PathMaterial {
    public final byte[] diffuseRGBA;
    public final int texWidth, texHeight;
    public final float roughness;
    public final float metallic;
    public final Vector3f emissive;

    public PathMaterial(byte[] diffuseRGBA, int texWidth, int texHeight,
                        float roughness, float metallic, Vector3f emissive) {
        this.diffuseRGBA = diffuseRGBA;
        this.texWidth = texWidth;
        this.texHeight = texHeight;
        this.roughness = roughness;
        this.metallic = metallic;
        this.emissive = emissive;
    }

    public static PathMaterial defaultMaterial() {
        return new PathMaterial(null, 0, 0, 0.55f, 0f, new Vector3f());
    }

    /** Bilinear-filtered diffuse lookup at (u, v) in [0,1]. Returns linear RGB. */
    public Vector3f sampleDiffuse(float u, float v) {
        if (diffuseRGBA == null || texWidth <= 0 || texHeight <= 0) {
            return new Vector3f(0.8f, 0.8f, 0.8f);
        }
        u = u - (float) Math.floor(u);
        v = v - (float) Math.floor(v);
        float fu = u * texWidth - 0.5f;
        float fv = v * texHeight - 0.5f;
        int x0 = ((int) fu) % texWidth;
        int y0 = ((int) fv) % texHeight;
        if (x0 < 0) x0 += texWidth;
        if (y0 < 0) y0 += texHeight;
        int x1 = (x0 + 1) % texWidth;
        int y1 = (y0 + 1) % texHeight;
        float fx = fu - (float) Math.floor(fu);
        float fy = fv - (float) Math.floor(fv);

        int i00 = (y0 * texWidth + x0) * 4;
        int i10 = (y0 * texWidth + x1) * 4;
        int i01 = (y1 * texWidth + x0) * 4;
        int i11 = (y1 * texWidth + x1) * 4;

        float r = lerp(lerp(Byte.toUnsignedInt(diffuseRGBA[i00]),     Byte.toUnsignedInt(diffuseRGBA[i10]),     fx),
                       lerp(Byte.toUnsignedInt(diffuseRGBA[i01]),     Byte.toUnsignedInt(diffuseRGBA[i11]),     fx), fy) / 255f;
        float g = lerp(lerp(Byte.toUnsignedInt(diffuseRGBA[i00 + 1]), Byte.toUnsignedInt(diffuseRGBA[i10 + 1]), fx),
                       lerp(Byte.toUnsignedInt(diffuseRGBA[i01 + 1]), Byte.toUnsignedInt(diffuseRGBA[i11 + 1]), fx), fy) / 255f;
        float b = lerp(lerp(Byte.toUnsignedInt(diffuseRGBA[i00 + 2]), Byte.toUnsignedInt(diffuseRGBA[i10 + 2]), fx),
                       lerp(Byte.toUnsignedInt(diffuseRGBA[i01 + 2]), Byte.toUnsignedInt(diffuseRGBA[i11 + 2]), fx), fy) / 255f;

        return new Vector3f(srgbToLinear(r), srgbToLinear(g), srgbToLinear(b));
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    private static float srgbToLinear(float c) { return c <= 0.04045f ? c / 12.92f : (float) Math.pow((c + 0.055f) / 1.055f, 2.4); }
}
