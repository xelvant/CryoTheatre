package cryotheatre.core;

import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.Map;

/**
 * Tracks camera and per-object transforms across frames for motion vector generation.
 * Call updateCamera() each frame before rendering, updateObject() per draw call,
 * and endFrame() after all rendering is complete.
 */
public final class MotionHistory {

    private final Matrix4f prevView = new Matrix4f();
    private final Matrix4f prevProjection = new Matrix4f();
    private final Matrix4f prevViewProj = new Matrix4f();
    private final Matrix4f currView = new Matrix4f();
    private final Matrix4f currProjection = new Matrix4f();
    private final Matrix4f currViewProj = new Matrix4f();

    private final Map<Integer, Matrix4f> prevModels = new HashMap<>();
    private final Map<Integer, Matrix4f> currModels = new HashMap<>();

    private int frameIndex = 0;
    private boolean initialized = false;

    /** Call once per frame, before any draw calls, with the current camera matrices. */
    public void updateCamera(Matrix4f view, Matrix4f projection) {
        currView.set(view);
        currProjection.set(projection);
        currViewProj.set(projection).mul(view);
    }

    /** Call per draw call with the object's objectId and current model matrix. */
    public void updateObject(int objectId, Matrix4f model) {
        currModels.put(objectId, new Matrix4f(model));
    }

    /** Call after all rendering for this frame. Copies current state to previous. */
    public void endFrame() {
        if (!initialized) {
            prevView.set(currView);
            prevProjection.set(currProjection);
            prevViewProj.set(currViewProj);
            for (var e : currModels.entrySet()) {
                prevModels.put(e.getKey(), new Matrix4f(e.getValue()));
            }
            initialized = true;
        } else {
            prevView.set(currView);
            prevProjection.set(currProjection);
            prevViewProj.set(currViewProj);
            prevModels.clear();
            prevModels.putAll(currModels);
        }
        currModels.clear();
        frameIndex++;
    }

    /** Force a temporal reset (camera cut, scene change, teleport). */
    public void reset() {
        initialized = false;
        prevModels.clear();
        currModels.clear();
    }

    public Matrix4f prevViewProj() { return prevViewProj; }
    public Matrix4f prevView() { return prevView; }
    public Matrix4f prevProjection() { return prevProjection; }
    public Matrix4f currViewProj() { return currViewProj; }

    public Matrix4f prevModel(int objectId) {
        return prevModels.getOrDefault(objectId, currModels.getOrDefault(objectId, new Matrix4f()));
    }

    public int frameIndex() { return frameIndex; }
    public boolean isInitialized() { return initialized; }
}
