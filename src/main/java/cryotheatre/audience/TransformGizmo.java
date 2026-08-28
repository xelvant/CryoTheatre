package cryotheatre.audience;

import cryotheatre.core.InputHandler;
import cryotheatre.core.Transform;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Blender-style transform gizmo. Host-side only: computes hover/drag state against the viewport
 * mouse and applies position/rotation/scale edits directly to the selected actor's Transform.
 * The Renderer reads {@link #origin}, {@link #size}, {@link #mode} and {@link #hoveredAxis} to
 * draw the handles inside the outline pass.
 *
 * <p>Hotkeys: G = translate, R = rotate, S = scale. Drag a handle with the left mouse button;
 * right-click or ESC cancels a drag and restores the transform it started from.
 */
public class TransformGizmo {

    public enum Mode { TRANSLATE, ROTATE, SCALE }
    public enum Axis { X, Y, Z }

    public Mode mode = Mode.TRANSLATE;
    public Axis hoveredAxis = null;
    public Axis activeAxis = null;
    public boolean dragging = false;

    /** World-space gizmo placement, computed every update for the renderer and hit-testing. */
    public Vector3f origin = new Vector3f();
    public float size = 1f;

    private boolean gWasPressed, rWasPressed, sWasPressed;
    private Transform dragStart = null;
    private Vector3f locatorDragStart = null;
    private Vector3f axisWorld = new Vector3f(1, 0, 0);
    private Vector3f dragStartOrigin = new Vector3f();
    private float dragStartAxisOffset = 0f;
    private float dragStartAngle = 0f;

    private static final float HANDLE_SCREEN_RADIUS = 12f;
    private static final float RING_RADIUS = 0.82f;

    public void update(Stage stage) {
        InputHandler input = stage.input;
        boolean active = stage.editorMode == Stage.EditorMode.EDITOR && !stage.anyModalOpen();

        Wardrobe.Roles actor = stage.selectedActor;
        if (!active || actor == null || actor instanceof SceneCamera) {
            dragging = false;
            hoveredAxis = null;
            activeAxis = null;
            gWasPressed = input.G; rWasPressed = input.R; sWasPressed = input.S;
            return;
        }

        // lights/probes can only be translated — rotation/scale are meaningless for them
        boolean locatorTargetActive = isSpotlightLocatorTarget(stage, actor);
        boolean isActor = actor instanceof Wardrobe.Actor;
        if ((!isActor || locatorTargetActive) && mode != Mode.TRANSLATE) mode = Mode.TRANSLATE;

        boolean overUI = stage.insideAnyPanel(input.mouseHovered,
                Stage.Panel.TOOLBAR.rect, Stage.Panel.ASSETS.rect, Stage.Panel.INSPECTOR.rect,
                Stage.Panel.OPTIONS.rect, Stage.Panel.TERMINAL.rect);

        if (!dragging) {
            if (input.G && !gWasPressed) mode = Mode.TRANSLATE;
            if (isActor && !locatorTargetActive && input.R && !rWasPressed) mode = Mode.ROTATE;
            if (isActor && !locatorTargetActive && input.S && !sWasPressed) mode = Mode.SCALE;
        }
        gWasPressed = input.G; rWasPressed = input.R; sWasPressed = input.S;

        Transform transform = actor.transform();
        origin.set(locatorTargetActive
                ? stage.spotlightLocatorGizmoLight.light().locatorPosition()
                : transform.position());
        size = gizmoSize(stage);

        if (dragging) {
            if (input.RIGHT_CLICKED || input.ESC || !input.LEFT_CLICK) {
                if ((input.RIGHT_CLICKED || input.ESC) && locatorTargetActive && locatorDragStart != null) {
                    stage.spotlightLocatorGizmoLight.light().locatorPosition(
                            locatorDragStart.x, locatorDragStart.y, locatorDragStart.z);
                    stage.spotlightLocatorGizmoLight.light().recomputeDirectionFromLocator();
                } else if ((input.RIGHT_CLICKED || input.ESC) && dragStart != null) {
                    transform.set(dragStart);
                }
                dragging = false;
                activeAxis = null;
                dragStart = null;
                locatorDragStart = null;
            } else {
                applyDrag(stage, transform, locatorTargetActive);
            }
            return;
        }

        if (overUI || input.mouseHovered == null || input.mouseHovered.length < 2) {
            hoveredAxis = null;
            return;
        }

        hoveredAxis = pickHandle(stage, (float) input.mouseHovered[0], (float) input.mouseHovered[1]);

        if (input.LEFT_CLICKED && hoveredAxis != null) {
            input.consumeLeftClick(); // the gizmo owns this click — viewport picking must not fire
            dragging = true;
            activeAxis = hoveredAxis;
            dragStart = new Transform().set(transform);
            locatorDragStart = locatorTargetActive
                    ? new Vector3f(stage.spotlightLocatorGizmoLight.light().locatorPosition())
                    : null;
            dragStartOrigin.set(origin);
            axisWorld.set(axisVector(activeAxis));
            dragStartAxisOffset = axisIntersectionOffset(stage, input.mouseHovered[0], input.mouseHovered[1], axisWorld);
            if (mode == Mode.ROTATE) {
                float[] gs = worldToScreen(stage, origin);
                dragStartAngle = gs == null ? 0f
                        : (float) Math.atan2(input.mouseHovered[1] - gs[1], input.mouseHovered[0] - gs[0]);
            }
        }
    }

    /** Screen-space handle the mouse is over, or null. */
    private Axis pickHandle(Stage stage, float mouseX, float mouseY) {
        float best = HANDLE_SCREEN_RADIUS;
        Axis bestAxis = null;
        for (Axis axis : Axis.values()) {
            Vector3f tip = handleTipWorld(stage, axis);
            if (tip == null) continue;
            float[] s = worldToScreen(stage, tip);
            if (s == null) continue;
            float d = distance(mouseX, mouseY, s[0], s[1]);
            if (d < best) {
                best = d;
                bestAxis = axis;
            }
        }
        return bestAxis;
    }

    private Vector3f handleTipWorld(Stage stage, Axis axis) {
        Vector3f axisDir = axisVector(axis);
        if (mode == Mode.ROTATE) {
            // hit-test against a few points on the ring
            Vector3f best = null;
            float bestD = Float.POSITIVE_INFINITY;
            for (int i = 0; i < 8; i++) {
                float angle = (float) (i * Math.PI / 4.0);
                Vector3f p = ringPoint(stage, axisDir, angle);
                float[] s = worldToScreen(stage, p);
                if (s == null) continue;
                float d = distance(s[0], s[1], (float) stage.input.mouseHovered[0], (float) stage.input.mouseHovered[1]);
                if (d < bestD) { bestD = d; best = p; }
            }
            return best;
        }
        return new Vector3f(axisDir).mul(size).add(origin);
    }

    private Vector3f ringPoint(Stage stage, Vector3f axis, float angle) {
        Vector3f tangent = new Vector3f(1, 0, 0);
        Vector3f normal = new Vector3f(axis).normalize();
        if (Math.abs(normal.dot(tangent)) > 0.9f) tangent.set(0, 1, 0);
        Vector3f u = new Vector3f(tangent).cross(normal).normalize();
        if (u.lengthSquared() < 1e-6f) u.set(0, 1, 0).cross(normal).normalize();
        Vector3f v = new Vector3f(normal).cross(u).normalize();
        float r = size * RING_RADIUS;
        Vector3f p = new Vector3f(u).mul((float) Math.cos(angle) * r).add(new Vector3f(v).mul((float) Math.sin(angle) * r));
        p.add(origin);
        return p;
    }

    private void applyDrag(Stage stage, Transform transform, boolean locatorTargetActive) {
        double[] mouse = stage.input.mouseHovered;
        if (mouse == null || mouse.length < 2) return;

        switch (mode) {
            case TRANSLATE -> {
                float newOffset = axisIntersectionOffset(stage, mouse[0], mouse[1], axisWorld);
                if (Float.isNaN(newOffset)) return;
                float delta = newOffset - dragStartAxisOffset;
                Vector3f startPos = locatorTargetActive ? locatorDragStart : dragStart.position();
                Vector3f pos = new Vector3f(axisWorld).mul(delta).add(startPos);
                if (locatorTargetActive) {
                    stage.spotlightLocatorGizmoLight.light().locatorPosition(pos.x, pos.y, pos.z);
                    stage.spotlightLocatorGizmoLight.light().recomputeDirectionFromLocator();
                    origin.set(pos);
                } else {
                    transform.position(pos.x, pos.y, pos.z);
                }
            }
            case SCALE -> {
                float newOffset = axisIntersectionOffset(stage, mouse[0], mouse[1], axisWorld);
                if (Float.isNaN(newOffset)) return;
                float delta = newOffset - dragStartAxisOffset;
                Vector3f startScale = dragStart.scale();
                float factor = Math.max(0.01f, 1f + delta / size);
                Vector3f s = new Vector3f(startScale);
                switch (activeAxis) {
                    case X -> s.x *= factor;
                    case Y -> s.y *= factor;
                    case Z -> s.z *= factor;
                }
                transform.scale(s.x, s.y, s.z);
            }
            case ROTATE -> {
                float[] gs = worldToScreen(stage, origin);
                if (gs == null) return;
                float angle = (float) Math.atan2(mouse[1] - gs[1], mouse[0] - gs[0]);
                float delta = angle - dragStartAngle;
                Vector3f startRot = dragStart.rotation();
                Vector3f rot = new Vector3f(startRot);
                switch (activeAxis) {
                    case X -> rot.x += delta;
                    case Y -> rot.y += delta;
                    case Z -> rot.z += delta;
                }
                transform.rotation(rot.x, rot.y, rot.z);
            }
        }
    }

    /**
     * Returns the offset of the point on the drag axis closest to the mouse ray, measured
     * along the axis from the gizmo origin. Uses line-line closest approach between the
     * mouse ray and the axis line. This is robust at the handle grab point: the old
     * camera-through-axis plane intersection degenerated to NaN exactly when the cursor
     * sat on the axis line, which is where every handle drag starts. Returns NaN only
     * when the ray is parallel to the axis (camera looking straight down it).
     */
    private float axisIntersectionOffset(Stage stage, double mouseX, double mouseY, Vector3f axis) {
        Vector3f rayDir = mouseRayDirection(stage, (float) mouseX, (float) mouseY);
        if (rayDir == null) return Float.NaN;
        Vector3f camPos = stage.engine.lens.getPosition();
        Vector3f axisDir = new Vector3f(axis).normalize();
        // Measure against the drag-start origin (frozen), NOT the live actor position — the
        // actor is being moved by this very drag, so using its live position would shift the
        // axis line each frame and feed back into the offset (violent shaking).
        Vector3f w0 = new Vector3f(camPos).sub(dragStartOrigin);

        float a = rayDir.dot(rayDir);
        float b = rayDir.dot(axisDir);
        float c = axisDir.dot(axisDir);
        float d = rayDir.dot(w0);
        float e = axisDir.dot(w0);
        float denom = a * c - b * b;
        if (Math.abs(denom) < 1e-8f) return Float.NaN;
        return (a * e - b * d) / denom;
    }

    private Vector3f mouseRayDirection(Stage stage, float mouseX, float mouseY) {
        int width = stage.engine.window.getWidth();
        int height = stage.engine.window.getHeight();
        if (width <= 0 || height <= 0) return null;
        float ndcX = mouseX / width * 2f - 1f;
        float ndcY = 1f - mouseY / height * 2f;
        Matrix4f viewProj = new Matrix4f(stage.engine.lens.getProjectionMatrix()).mul(stage.engine.lens.getViewMatrix());
        Matrix4f invViewProj = new Matrix4f(viewProj).invert();
        Vector4f farClip = new Vector4f(ndcX, ndcY, 1f, 1f);
        invViewProj.transform(farClip);
        Vector3f farPoint = new Vector3f(farClip.x / farClip.w, farClip.y / farClip.w, farClip.z / farClip.w);
        Vector3f camPos = stage.engine.lens.getPosition();
        return new Vector3f(farPoint).sub(camPos).normalize();
    }

    private float[] worldToScreen(Stage stage, Vector3f world) {
        Matrix4f viewProj = new Matrix4f(stage.engine.lens.getProjectionMatrix()).mul(stage.engine.lens.getViewMatrix());
        Vector4f clip = new Vector4f(world, 1f);
        viewProj.transform(clip);
        if (clip.w <= 1e-6f) return null;
        float ndcX = clip.x / clip.w;
        float ndcY = clip.y / clip.w;
        if (ndcX < -1.05f || ndcX > 1.05f || ndcY < -1.05f || ndcY > 1.05f) return null;
        float w = stage.engine.window.getWidth();
        float h = stage.engine.window.getHeight();
        return new float[] { (ndcX * 0.5f + 0.5f) * w, (1f - (ndcY * 0.5f + 0.5f)) * h };
    }

    private float gizmoSize(Stage stage) {
        float dist = origin.distance(stage.engine.lens.getPosition());
        return Math.max(0.5f, dist * 0.14f);
    }

    private boolean isSpotlightLocatorTarget(Stage stage, Wardrobe.Roles actor) {
        return stage.spotlightLocatorGizmoLight != null
                && actor == stage.spotlightLocatorGizmoLight;
    }

    public static Vector3f axisVector(Axis axis) {
        return switch (axis) {
            case X -> new Vector3f(1, 0, 0);
            case Y -> new Vector3f(0, 1, 0);
            case Z -> new Vector3f(0, 0, 1);
        };
    }

    private static float distance(float ax, float ay, float bx, float by) {
        float dx = ax - bx, dy = ay - by;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}
