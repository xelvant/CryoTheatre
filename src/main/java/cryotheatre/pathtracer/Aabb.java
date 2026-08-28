package cryotheatre.pathtracer;

import org.joml.Vector3f;

public final class Aabb {
    public float minX, minY, minZ, maxX, maxY, maxZ;

    public Aabb() {
        minX = minY = minZ = Float.POSITIVE_INFINITY;
        maxX = maxY = maxZ = Float.NEGATIVE_INFINITY;
    }

    public Aabb(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        this.minX = minX; this.minY = minY; this.minZ = minZ;
        this.maxX = maxX; this.maxY = maxY; this.maxZ = maxZ;
    }

    public void expandToInclude(float x, float y, float z) {
        if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z;
        if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z;
    }

    public void expandToInclude(Aabb other) {
        if (other.minX < minX) minX = other.minX; if (other.minY < minY) minY = other.minY; if (other.minZ < minZ) minZ = other.minZ;
        if (other.maxX > maxX) maxX = other.maxX; if (other.maxY > maxY) maxY = other.maxY; if (other.maxZ > maxZ) maxZ = other.maxZ;
    }

    public float surfaceArea() {
        float dx = maxX - minX, dy = maxY - minY, dz = maxZ - minZ;
        return 2f * (dx * dy + dy * dz + dz * dx);
    }

    public Vector3f centroid() {
        return new Vector3f((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f);
    }

    public int maximumExtent() {
        float dx = maxX - minX, dy = maxY - minY, dz = maxZ - minZ;
        if (dx > dy && dx > dz) return 0;
        if (dy > dz) return 1;
        return 2;
    }

    /** Classic slab test. Returns t_hit or -1 if the ray misses. */
    public float intersect(float ox, float oy, float oz, float invDx, float invDy, float invDz) {
        float tmin, tmax, t1, t2;

        if (Float.isInfinite(invDx)) {
            if (ox < minX || ox > maxX) return -1f;
            tmin = Float.NEGATIVE_INFINITY;
            tmax = Float.POSITIVE_INFINITY;
        } else {
            t1 = (minX - ox) * invDx;
            t2 = (maxX - ox) * invDx;
            tmin = Math.min(t1, t2);
            tmax = Math.max(t1, t2);
        }

        if (Float.isInfinite(invDy)) {
            if (oy < minY || oy > maxY) return -1f;
        } else {
            t1 = (minY - oy) * invDy;
            t2 = (maxY - oy) * invDy;
            tmin = Math.max(tmin, Math.min(t1, t2));
            tmax = Math.min(tmax, Math.max(t1, t2));
            if (tmin > tmax) return -1f;
        }

        if (Float.isInfinite(invDz)) {
            if (oz < minZ || oz > maxZ) return -1f;
        } else {
            t1 = (minZ - oz) * invDz;
            t2 = (maxZ - oz) * invDz;
            tmin = Math.max(tmin, Math.min(t1, t2));
            tmax = Math.min(tmax, Math.max(t1, t2));
            if (tmin > tmax) return -1f;
        }

        if (tmax < 0f || tmin > tmax) return -1f;
        return tmin;
    }
}
