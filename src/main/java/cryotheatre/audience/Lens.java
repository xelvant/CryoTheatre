package cryotheatre.audience;

import cryotheatre.core.Rect;
import cryotheatre.vulkan.Window;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static org.lwjgl.glfw.GLFW.*;

public class Lens {

    private final Window window;

    private static final float MIN_SPEED = 0.1f;
    private static final float MAX_SPEED = 50.0f;
    private static final float SCROLL_SPEED_FACTOR = 1.25f;
    private static final float ORBIT_SENSITIVITY = 0.006f;
    private static final float PAN_SENSITIVITY = 0.004f;
    private static final float ZOOM_STEP = 1.2f;

    private final float fov;
    private float yaw;
    private float pitch;
    private final float sensitivity;
    private float speed;

    private final Vector3f orbitTarget = new Vector3f();
    private float orbitDistance;

    private double lastMouseX = Double.NaN;
    private double lastMouseY = Double.NaN;
    private double lastEditorMouseX = Double.NaN;
    private double lastEditorMouseY = Double.NaN;

    private boolean viewingActive;

    private final Matrix4f projectionMatrix;

    private final Vector3f viewMatrix;

    public Lens(Window window) {
        this(window, -90.0f, 0.0f, 0.1f, 3.0f, 50.0f);
    }

    public Lens(Window window, float yawDegrees, float pitchDegrees,
                float sensitivity, float speed, float fovDegrees) {
        this.window = window;
        this.yaw = (float) Math.toRadians(yawDegrees);
        this.pitch = (float) Math.toRadians(pitchDegrees);
        this.sensitivity = sensitivity;
        this.speed = speed;
        this.fov = (float) Math.toRadians(fovDegrees);
        projectionMatrix = new Matrix4f();
        viewMatrix = new Vector3f(0, 0, 3);
        resize(window.getWidth(), window.getHeight());
    }

    private void updateMouse() {
        double[] pos = window.getCursorPos();
        double mouseX = pos[0];
        double mouseY = pos[1];

        if (Double.isNaN(lastMouseX)) {
            lastMouseX = mouseX;
            lastMouseY = mouseY;
            return;
        }

        float dx = (float) (mouseX - lastMouseX) * sensitivity * 0.01f;
        float dy = (float) (mouseY - lastMouseY) * sensitivity * 0.01f;
        lastMouseX = mouseX;
        lastMouseY = mouseY;

        yaw += dx;
        pitch -= dy;

        float limit = (float) Math.toRadians(89.0f);
        pitch = Math.max(-limit, Math.min(limit, pitch));
    }

    public void updateEditorNavigation(boolean rotate, boolean pan, Rect viewport, float scrollY) {
        window.releaseMouse();
        viewingActive = false;
        if (scrollY != 0.0f) {
            zoom(scrollY);
        }

        if (!rotate && !pan) {
            lastEditorMouseX = Double.NaN;
            lastEditorMouseY = Double.NaN;
            resetMouseDelta();
            return;
        }

        double[] pos = window.getCursorPos();
        if (Double.isNaN(lastEditorMouseX)) {
            lastEditorMouseX = pos[0];
            lastEditorMouseY = pos[1];
            return;
        }

        float dx = (float) (pos[0] - lastEditorMouseX);
        float dy = (float) (pos[1] - lastEditorMouseY);
        lastEditorMouseX = pos[0];
        lastEditorMouseY = pos[1];

        wrapCursorIfNeeded(pos, viewport);

        if (rotate) {
            yaw += dx * ORBIT_SENSITIVITY;
            pitch -= dy * ORBIT_SENSITIVITY;
            float limit = (float) Math.toRadians(89.0f);
            pitch = clamp(pitch, -limit, limit);
            syncPositionFromOrbit();
        } else {
            pan(dx, dy);
        }
    }
    private void wrapCursorIfNeeded(double[] pos, Rect viewport) {
        double x = pos[0];
        double y = pos[1];
        boolean wrapped = false;
        double left = viewport.x() + 2.0;
        double right = viewport.x() + viewport.width() - 2.0;
        double top = viewport.y() + 2.0;
        double bottom = viewport.y() + viewport.height() - 2.0;

        if (x <= left) {
            x = right;
            wrapped = true;
        } else if (x >= right) {
            x = left;
            wrapped = true;
        }
        if (y <= top) {
            y = bottom;
            wrapped = true;
        } else if (y >= bottom) {
            y = top;
            wrapped = true;
        }

        if (wrapped) {
            window.setCursorPos(x, y);
            lastEditorMouseX = x;
            lastEditorMouseY = y;
        }
    }
    private void pan(float dx, float dy) {
        Vector3f forward = getForward();
        Vector3f right = new Vector3f(forward).cross(new Vector3f(0, 1, 0)).normalize();
        Vector3f up = new Vector3f(right).cross(forward).normalize();
        float amount = orbitDistance * PAN_SENSITIVITY;
        Vector3f movement = new Vector3f(right).mul(-dx * amount).add(new Vector3f(up).mul(dy * amount));
        orbitTarget.add(movement);
        viewMatrix.add(movement);
    }

    private void zoom(float scroll) {
        orbitDistance = Math.max(0.2f, orbitDistance - scroll * ZOOM_STEP);
        syncPositionFromOrbit();
    }

    private void syncPositionFromOrbit() {
        Vector3f forward = getForward();
        viewMatrix.set(new Vector3f(orbitTarget).sub(forward.mul(orbitDistance)));
    }
    private void resetMouseDelta() {
        double[] pos = window.getCursorPos();
        lastMouseX = pos[0];
        lastMouseY = pos[1];
    }

    private void updateKeyboard(float deltaTime) {
        Vector3f forward = getForward();
        Vector3f right = new Vector3f(forward).cross(new Vector3f(0, 1, 0)).normalize();
        Vector3f up = new Vector3f(0, 1, 0);

        float dist = speed * deltaTime;

        if (window.isKeyPressed(GLFW_KEY_W)) viewMatrix.add(new Vector3f(forward).mul(dist));
        if (window.isKeyPressed(GLFW_KEY_S)) viewMatrix.sub(new Vector3f(forward).mul(dist));
        if (window.isKeyPressed(GLFW_KEY_A)) viewMatrix.sub(new Vector3f(right).mul(dist));
        if (window.isKeyPressed(GLFW_KEY_D)) viewMatrix.add(new Vector3f(right).mul(dist));
        if (window.isKeyPressed(GLFW_KEY_SPACE)) viewMatrix.add(new Vector3f(up).mul(dist));
        if (window.isKeyPressed(GLFW_KEY_LEFT_SHIFT)) viewMatrix.sub(new Vector3f(up).mul(dist));
    }

    public void updateViewing(float deltaTime, float scrollY) {
        window.captureMouse();
        updateMouse();
        updateSpeed(scrollY);
        updateKeyboard(deltaTime);
    }

    private void updateSpeed(float scroll) {
        if (scroll == 0.0f) return;
        speed = clamp((float) (speed * Math.pow(SCROLL_SPEED_FACTOR, scroll)), MIN_SPEED, MAX_SPEED);
    }

    public float getFov() {
        return fov;
    }

    public Vector3f getPosition() {return new Vector3f(viewMatrix);}

    public void setPosition(float x, float y, float z) {
        viewMatrix.set(x, y, z);
    }

    public void setRotation(float yawDegrees, float pitchDegrees) {
        this.yaw = (float) Math.toRadians(yawDegrees);
        this.pitch = (float) Math.toRadians(pitchDegrees);
    }

    public Matrix4f getProjectionMatrix() {
        return projectionMatrix;
    }

    public Vector3f getForward() {
        return new Vector3f(
                (float) (Math.cos(pitch) * Math.cos(yaw)),
                (float) Math.sin(pitch),
                (float) (Math.cos(pitch) * Math.sin(yaw))
        ).normalize();
    }

    public Matrix4f getViewMatrix() {
        Vector3f forward = getForward();
        Vector3f target = new Vector3f(viewMatrix).add(forward);
        return new Matrix4f().lookAt(viewMatrix, target, new Vector3f(0, 1, 0));
    }

    public void resize(int width, int height) {
        projectionMatrix.identity();
        projectionMatrix.perspective(fov, (float) width / (float) height, 0.1f, 1000.0f, true);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
