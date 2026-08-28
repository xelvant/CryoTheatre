package cryotheatre.core;

import cryotheatre.audience.SpotLight;
import cryotheatre.vulkan.Window;
import org.joml.Vector3f;

import static org.lwjgl.glfw.GLFW.*;

public final class LightDebugControls {

    private static final float MOVE_SPEED = 1.2f;      // units/sec, applied to direction components
    private static final float INTENSITY_SPEED = 12.0f; // units/sec

    private final Window window;
    private final SpotLight spotLight;

    // raw direction components, nudged directly instead of via yaw/pitch
    private float dirX;
    private float dirY;
    private float dirZ;

    public LightDebugControls(Window window, SpotLight spotLight) {
        this.window = window;
        this.spotLight = spotLight;

        // seed from whatever the current directional light is set to, so behavior is continuous on startup
        Vector3f initial = spotLight.directionalLight().direction();
        dirX = initial.x;
        dirY = initial.y;
        dirZ = initial.z;
    }

    public void update(float deltaTime) {
        boolean changed = false;
        float step = MOVE_SPEED * deltaTime;

        if (window.isKeyPressed(GLFW_KEY_1)) { dirX -= step; changed = true; } // X-
        if (window.isKeyPressed(GLFW_KEY_2)) { dirX += step; changed = true; } // X+
        if (window.isKeyPressed(GLFW_KEY_3)) { dirY -= step; changed = true; } // Y-
        if (window.isKeyPressed(GLFW_KEY_4)) { dirY += step; changed = true; } // Y+
        if (window.isKeyPressed(GLFW_KEY_5)) { dirZ -= step; changed = true; } // Z-
        if (window.isKeyPressed(GLFW_KEY_6)) { dirZ += step; changed = true; } // Z+

        Light dir = spotLight.directionalLight();
        float intensity = dir.intensity();
        if (window.isKeyPressed(GLFW_KEY_PERIOD)) { intensity += INTENSITY_SPEED * deltaTime; changed = true; }
        if (window.isKeyPressed(GLFW_KEY_COMMA))  { intensity = Math.max(0.0f, intensity - INTENSITY_SPEED * deltaTime); changed = true; }

        if (!changed) return;

        Vector3f direction = new Vector3f(dirX, dirY, dirZ).normalize();

        Light updated = Light.directional()
                .direction(direction.x, direction.y, direction.z)
                .color(dir.color().x, dir.color().y, dir.color().z)
                .intensity(intensity);

        spotLight.setDirectionalLight(updated);
    }
}