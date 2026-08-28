package cryotheatre.core;

import org.joml.Vector3f;

/**
 * Lightweight physics entity for stress-testing the renderer.
 * Each cube has its own Transform (position/rotation) so it can move independently.
 * The Renderer owns the list and drives the simulation; GraphicsPanel triggers spawning.
 */
public class PhysicsCube {

    private final Transform transform;
    private final Vector3f velocity;
    private float age;

    static final float HALF_EXTENT = 0.5f;
    private static final float GRAVITY = -20.0f;
    private static final float GROUND_Y = 0.0f;
    private static final float BOUNCE_RESTITUTION = 0.45f;

    public PhysicsCube(Transform transform, float vx, float vy, float vz) {
        this.transform = transform;
        this.velocity = new Vector3f(vx, vy, vz);
        this.age = 0f;
    }

    public void integrate(float dt) {
        age += dt;
        velocity.y += GRAVITY * dt;
        transform.position(
                transform.position().x + velocity.x * dt,
                transform.position().y + velocity.y * dt,
                transform.position().z + velocity.z * dt
        );
    }

    public void clampGround() {
        float bottom = transform.position().y - HALF_EXTENT;
        if (bottom < GROUND_Y && velocity.y < 0) {
            transform.position(transform.position().x, GROUND_Y + HALF_EXTENT, transform.position().z);
            velocity.y = -velocity.y * BOUNCE_RESTITUTION;
            velocity.x *= 0.85f;
            velocity.z *= 0.85f;
            if (Math.abs(velocity.y) < 0.4f) {
                velocity.y = 0;
                velocity.x *= 0.95f;
                velocity.z *= 0.95f;
            }
        }
    }

    public Vector3f position() { return transform.position(); }
    public Transform transform() { return transform; }
    public Vector3f velocity() { return velocity; }
    public float age()         { return age; }
}
