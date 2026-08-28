package cryotheatre.pathtracer;

import org.joml.Vector3f;

public final class PathTriangle {
    private static final float EPS = 1e-5f;
    public static final int STRIDE = 11;
    public final float v0x, v0y, v0z;
    public final float v1x, v1y, v1z;
    public final float v2x, v2y, v2z;
    public final float n0x, n0y, n0z;
    public final float n1x, n1y, n1z;
    public final float n2x, n2y, n2z;
    public final float u0, v0u, u1, v1v, u2, v2w;
    public final int materialIndex;
    public final Aabb aabb;

    public PathTriangle(float[] verts, int i0, int i1, int i2, int materialIndex) {
        int s = STRIDE;
        this.v0x = verts[i0 * s];     this.v0y = verts[i0 * s + 1]; this.v0z = verts[i0 * s + 2];
        this.n0x = verts[i0 * s + 3]; this.n0y = verts[i0 * s + 4]; this.n0z = verts[i0 * s + 5];
        this.u0  = verts[i0 * s + 6]; this.v0u = verts[i0 * s + 7];
        this.v1x = verts[i1 * s];     this.v1y = verts[i1 * s + 1]; this.v1z = verts[i1 * s + 2];
        this.n1x = verts[i1 * s + 3]; this.n1y = verts[i1 * s + 4]; this.n1z = verts[i1 * s + 5];
        this.u1  = verts[i1 * s + 6]; this.v1v = verts[i1 * s + 7];
        this.v2x = verts[i2 * s];     this.v2y = verts[i2 * s + 1]; this.v2z = verts[i2 * s + 2];
        this.n2x = verts[i2 * s + 3]; this.n2y = verts[i2 * s + 4]; this.n2z = verts[i2 * s + 5];
        this.u2  = verts[i2 * s + 6]; this.v2w = verts[i2 * s + 7];
        this.materialIndex = materialIndex;

        this.aabb = new Aabb();
        aabb.expandToInclude(v0x, v0y, v0z);
        aabb.expandToInclude(v1x, v1y, v1z);
        aabb.expandToInclude(v2x, v2y, v2z);
    }

    /** Moller-Trumbore intersection. Returns t or -1 if miss. Sets barycentrics if hit. */
    public float intersect(float ox, float oy, float oz, float dx, float dy, float dz,
                           float[] baryOut) {
        float ex1 = v1x - v0x, ey1 = v1y - v0y, ez1 = v1z - v0z;
        float ex2 = v2x - v0x, ey2 = v2y - v0y, ez2 = v2z - v0z;
        float px = dy * ez2 - dz * ey2;
        float py = dz * ex2 - dx * ez2;
        float pz = dx * ey2 - dy * ex2;
        float det = ex1 * px + ey1 * py + ez1 * pz;
        if (det > -EPS && det < EPS) return -1f;
        float invDet = 1f / det;
        float tx = ox - v0x, ty = oy - v0y, tz = oz - v0z;
        float u = (tx * px + ty * py + tz * pz) * invDet;
        if (u < -EPS || u > 1f + EPS) return -1f;
        float qx = ty * ez1 - tz * ey1;
        float qy = tz * ex1 - tx * ez1;
        float qz = tx * ey1 - ty * ex1;
        float v = (dx * qx + dy * qy + dz * qz) * invDet;
        if (v < -EPS || u + v > 1f + EPS) return -1f;
        float t = (ex2 * qx + ey2 * qy + ez2 * qz) * invDet;
        if (t < EPS) return -1f;
        baryOut[0] = u;
        baryOut[1] = v;
        baryOut[2] = 1f - u - v;
        return t;
    }

    public Vector3f normalAt(float bary0, float bary1, float bary2) {
        return new Vector3f(
                n0x * bary0 + n1x * bary1 + n2x * bary2,
                n0y * bary0 + n1y * bary1 + n2y * bary2,
                n0z * bary0 + n1z * bary1 + n2z * bary2).normalize();
    }

    public float uvU(float bary0, float bary1, float bary2) {
        return u0 * bary0 + u1 * bary1 + u2 * bary2;
    }

    public float uvV(float bary0, float bary1, float bary2) {
        return v0u * bary0 + v1v * bary1 + v2w * bary2;
    }

    public Vector3f centroid() {
        return new Vector3f((v0x + v1x + v2x) / 3f, (v0y + v1y + v2y) / 3f, (v0z + v1z + v2z) / 3f);
    }

    public float area() {
        float ex1 = v1x - v0x, ey1 = v1y - v0y, ez1 = v1z - v0z;
        float ex2 = v2x - v0x, ey2 = v2y - v0y, ez2 = v2z - v0z;
        float cx = ey1 * ez2 - ez1 * ey2;
        float cy = ez1 * ex2 - ex1 * ez2;
        float cz = ex1 * ey2 - ey1 * ex2;
        return 0.5f * (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
    }
}
