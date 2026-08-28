package cryotheatre.audience;

import cryotheatre.core.Light;
import org.joml.Vector3f;

/** A manually placed scene camera. Wraps a world-space transform and camera FOV. */
public class SceneCamera extends Wardrobe.Roles {

    private float fovDegrees = 50f;

    public SceneCamera() {
        super("Camera", Wardrobe.AssetType.STAGE);
    }

    @Override
    public String kind() {
        return "Camera";
    }

    public float fovDegrees() {
        return fovDegrees;
    }

    public SceneCamera fovDegrees(float fovDegrees) {
        this.fovDegrees = Math.max(10f, Math.min(150f, fovDegrees));
        return this;
    }

    public Vector3f forward() {
        Vector3f r = transform().rotation();
        return new Vector3f(
                (float) (Math.cos(r.y) * Math.cos(r.x)),
                (float) Math.sin(r.x),
                (float) (Math.cos(r.y) * Math.sin(r.x))
        ).normalize();
    }
}
