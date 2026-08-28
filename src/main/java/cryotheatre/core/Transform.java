package cryotheatre.core;

import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class Transform {
    private final Vector3f position;
    private final Vector3f rotation;
    private final Vector3f scale;

    public Transform() {
        this.position = new Vector3f(0, 0, 0);
        this.rotation = new Vector3f(0, 0, 0);
        this.scale = new Vector3f(1, 1, 1);
    }

    public Transform(float x, float y, float z) {
        this.position = new Vector3f(x, y, z);
        this.rotation = new Vector3f(0, 0, 0);
        this.scale = new Vector3f(1, 1, 1);
    }

    public Transform position(float x, float y, float z) {
        position.set(x, y, z);
        return this;
    }

    public Transform position(float uniform) {
        position.set(uniform, uniform, uniform);
        return this;
    }

    public Transform rotation(float x, float y, float z) {
        rotation.set(x, y, z);
        return this;
    }
    public Transform rotation(float uniform) {
        rotation.set(uniform, uniform, uniform);
        return this;
    }

    public Transform scale(float x, float y, float z) {
        scale.set(x, y, z);
        return this;
    }

    public Transform scale(float uniform) {
        scale.set(uniform, uniform, uniform);
        return this;
    }

    public Transform set(Transform other) {
        position.set(other.position);
        rotation.set(other.rotation);
        scale.set(other.scale);
        return this;
    }

    public Transform translate(float x, float y, float z) {
        position.add(x, y, z);
        return this;
    }

    public Matrix4f toMatrix() {
        return new Matrix4f()
                .translate(position)
                .rotateY(rotation.y)
                .rotateX(rotation.x)
                .rotateZ(rotation.z)
                .scale(scale);  // STANDARD TRS(TRANSFORM * ROTY * ROTX * ROTZ * SCALE)
    }

    public Vector3f position() {
        return position;
    }

    public Vector3f rotation() {
        return rotation;
    }

    public Vector3f scale() {
        return scale;
    }
}
