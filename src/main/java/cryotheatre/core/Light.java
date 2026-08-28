package cryotheatre.core;

import org.joml.Vector3f;

public final class Light {

    public enum Type { DIRECTIONAL, POINT, SPOTLIGHT }

    public final Type type;
    private final Vector3f direction = new Vector3f(0, -1, 0);
    private final Vector3f position = new Vector3f(0, 0, 0);
    private final Vector3f color = new Vector3f(1, 1, 1);
    private float intensity = 1.0f;
    private float radius = 10.0f;

    // Spotlight-specific
    private final Vector3f locatorPosition = new Vector3f(0, -5, 0);
    private float locatorRadius = 1.5f;

    private Light(Type type) {
        this.type = type;
    }

    public static Light directional() {
        return new Light(Type.DIRECTIONAL);
    }

    public static Light sun() {
        return directional()
                .direction(-0.45f, -1.0f, -0.25f)
                .color(1.0f, 0.96f, 0.46f)
                .intensity(3.0f);
    }

    public static Light point() {
        return new Light(Type.POINT);
    }

    public static Light spotlight() {
        return new Light(Type.SPOTLIGHT);
    }

    public Light position(float x, float y, float z) {
        position.set(x, y, z);
        return this;
    }

    public Light direction(float x, float y, float z) {
        direction.set(x, y, z).normalize();
        return this;
    }

    public Light color(float r, float g, float b) {
        color.set(r, g, b);
        return this;
    }

    public Light intensity(float intensity) {
        this.intensity = Math.max(0.0f, intensity);
        return this;
    }

    public Light radius(float radius) {
        if (radius <= 0.0f)
            throw new IllegalArgumentException("radius must be positive");
        this.radius = radius;
        return this;
    }

    public Light locatorPosition(float x, float y, float z) {
        locatorPosition.set(x, y, z);
        return this;
    }

    public Light locatorRadius(float r) {
        this.locatorRadius = Math.max(0.1f, r);
        return this;
    }

    public Light recomputeDirectionFromLocator() {
        Vector3f dir = new Vector3f();
        locatorPosition.sub(position, dir);
        float len = dir.length();
        if (len > 0.001f) {
            dir.div(len);
            direction.set(dir);
        }
        return this;
    }

    public Vector3f position() { return position; }
    public Vector3f direction() { return direction; }
    public Vector3f color() { return color; }
    public float intensity() { return intensity; }
    public float radius() { return radius; }
    public Vector3f locatorPosition() { return locatorPosition; }
    public float locatorRadius() { return locatorRadius; }

    public float coneAngleCos() {
        float dist = position.distance(locatorPosition);
        if (dist < 0.001f) return 1.0f;
        float halfAngle = (float) Math.atan2(locatorRadius, dist);
        return (float) Math.cos(halfAngle);
    }
}
