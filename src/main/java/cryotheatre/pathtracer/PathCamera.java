package cryotheatre.pathtracer;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

public final class PathCamera {
    public final Vector3f position;
    public final float fovY;
    public final int width, height;
    private final Vector3f forward;
    private final Vector3f right;
    private final Vector3f up;

    public PathCamera(Vector3f position, Vector3f forward, Vector3f up, float fovY, int width, int height) {
        this.position = new Vector3f(position);
        this.fovY = fovY;
        this.width = width;
        this.height = height;
        this.forward = new Vector3f(forward).normalize();
        this.right = new Vector3f(this.forward).cross(new Vector3f(up)).normalize();
        this.up = new Vector3f(this.right).cross(this.forward).normalize();
    }

    public Vector3f forward() { return forward; }
    public Vector3f right() { return right; }
    public Vector3f up() { return up; }

    /** Generates a camera ray for pixel (px, py) with jittered sub-pixel offset. */
    public void generateRay(float px, float py, float jitterX, float jitterY,
                            float[] originOut, float[] dirOut) {
        float aspect = (float) width / (float) height;
        float tanHalfFov = (float) Math.tan(fovY * 0.5f);
        float u = ((px + jitterX) / (float) width) * 2f - 1f;
        float v = 1f - ((py + jitterY) / (float) height) * 2f;
        Vector3f dir = new Vector3f(forward)
                .add(new Vector3f(right).mul(u * aspect * tanHalfFov))
                .add(new Vector3f(up).mul(v * tanHalfFov))
                .normalize();
        originOut[0] = position.x;
        originOut[1] = position.y;
        originOut[2] = position.z;
        dirOut[0] = dir.x;
        dirOut[1] = dir.y;
        dirOut[2] = dir.z;
    }
}
