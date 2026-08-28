package cryotheatre.pathtracer;

import org.joml.Vector3f;

public final class PathLight {

    public enum Type { DIRECTIONAL, POINT, SPOT }

    public final Type type;
    public final Vector3f position;
    public final Vector3f direction;
    public final Vector3f color;
    public final float intensity;
    public final float radius;
    public final float coneAngleCos;
    public final float areaPdf;

    private PathLight(Type type, Vector3f position, Vector3f direction, Vector3f color,
                      float intensity, float radius, float coneAngleCos) {
        this.type = type;
        this.position = position;
        this.direction = direction;
        this.color = color;
        this.intensity = intensity;
        this.radius = radius;
        this.coneAngleCos = coneAngleCos;
        this.areaPdf = 1f;
    }

    public static PathLight directional(Vector3f direction, Vector3f color, float intensity) {
        return new PathLight(Type.DIRECTIONAL, new Vector3f(), new Vector3f(direction).normalize(),
                color, intensity, Float.POSITIVE_INFINITY, -1f);
    }

    public static PathLight point(Vector3f position, Vector3f color, float intensity, float radius) {
        return new PathLight(Type.POINT, new Vector3f(position), new Vector3f(), color, intensity, radius, -1f);
    }

    public static PathLight spot(Vector3f position, Vector3f direction, Vector3f color,
                                 float intensity, float radius, float coneAngleCos) {
        return new PathLight(Type.SPOT, new Vector3f(position), new Vector3f(direction).normalize(),
                color, intensity, radius, coneAngleCos);
    }

    /** Returns emission toward shading point. Sets shadow ray origin/direction/distance. */
    public Vector3f evaluate(Vector3f shadingPoint, Vector3f shadingNormal,
                             float[] sox, float[] soy, float[] soz,
                             float[] sdx, float[] sdy, float[] sdz,
                             float[] shadowDist) {
        return switch (type) {
            case DIRECTIONAL -> {
                float nDotL = -shadingNormal.dot(direction);
                if (nDotL <= 0f) { yield null; }
                sox[0] = shadingPoint.x + shadingNormal.x * 0.001f;
                soy[0] = shadingPoint.y + shadingNormal.y * 0.001f;
                soz[0] = shadingPoint.z + shadingNormal.z * 0.001f;
                sdx[0] = -direction.x; sdy[0] = -direction.y; sdz[0] = -direction.z;
                shadowDist[0] = Float.POSITIVE_INFINITY;
                yield new Vector3f(color).mul(intensity * nDotL);
            }
            case POINT -> {
                Vector3f toLight = new Vector3f(position).sub(shadingPoint);
                float dist = toLight.length();
                if (dist < 1e-4f) { yield null; }
                toLight.div(dist);
                float nDotL = shadingNormal.dot(toLight);
                if (nDotL <= 0f) { yield null; }
                float att = energyPreservingAttenuation(dist, radius);
                sox[0] = shadingPoint.x + shadingNormal.x * 0.001f;
                soy[0] = shadingPoint.y + shadingNormal.y * 0.001f;
                soz[0] = shadingPoint.z + shadingNormal.z * 0.001f;
                sdx[0] = toLight.x; sdy[0] = toLight.y; sdz[0] = toLight.z;
                shadowDist[0] = dist - 0.001f;
                yield new Vector3f(color).mul(intensity * att * nDotL);
            }
            case SPOT -> {
                Vector3f toLight = new Vector3f(position).sub(shadingPoint);
                float dist = toLight.length();
                if (dist < 1e-4f) { yield null; }
                toLight.div(dist);
                float cosAngle = -toLight.dot(direction);
                float coneAtten = smoothstep(coneAngleCos - 0.04f, coneAngleCos, cosAngle);
                if (coneAtten <= 0f) { yield null; }
                float nDotL = shadingNormal.dot(toLight);
                if (nDotL <= 0f) { yield null; }
                float att = energyPreservingAttenuation(dist, radius);
                sox[0] = shadingPoint.x + shadingNormal.x * 0.001f;
                soy[0] = shadingPoint.y + shadingNormal.y * 0.001f;
                soz[0] = shadingPoint.z + shadingNormal.z * 0.001f;
                sdx[0] = toLight.x; sdy[0] = toLight.y; sdz[0] = toLight.z;
                shadowDist[0] = dist - 0.001f;
                yield new Vector3f(color).mul(intensity * att * coneAtten * nDotL);
            }
        };
    }

    private static float energyPreservingAttenuation(float dist, float maxDist) {
        float r2 = dist * dist;
        return 1f / (1f + r2);
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }
}
