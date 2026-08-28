package cryotheatre.audience.panels;

import cryotheatre.audience.Stage;
import cryotheatre.audience.TransformGizmo;
import cryotheatre.audience.Wardrobe;
import cryotheatre.core.InputHandler;
import cryotheatre.core.Rect;
import cryotheatre.core.Transform;
import org.joml.Vector3f;

/**
 * Numeric transform panel: 9 scrub fields (position/rotation/scale X,Y,Z) bound live to the
 * selected actor's Transform. Click-and-drag a field to scrub; double-click to type a value.
 * Rotation is displayed in degrees and stored in radians. Also exposes the gizmo mode toggle.
 */
public class TransformPanel {

    Stage stage;
    InputHandler input;

    // --- field layout ---
    private static final float LABEL_COL_WIDTH = 18f;
    private static final float ROW_HEIGHT = 22f;
    private static final float GROUP_TITLE_HEIGHT = 18f;
    private static final float GROUP_GAP = 14f;
    private static final float ROW_GAP = 4f;

    // --- scrub pacing ---
    // While held, the value SLIDES over time: pulling up from the grab point increases it,
    // pulling below decreases it. The rate grows exponentially with pull distance — from
    // 0.001 units/sec near the grab point up to 10 units/sec at full pull. The cursor sets
    // the SPEED, not the value directly, so a small pull drifts slowly and a big pull sweeps fast.
    private static final float SCRUB_MAX_PULL = 150f;   // px of pull to reach max rate
    private static final float SCRUB_DEADZONE = 3f;     // px near the grab point where it pauses
    private static final float SCRUB_MIN_STEP = 0.001f;
    private static final float SCRUB_MAX_STEP = 10f;

    // --- interaction state ---
    private int activeScrub = -1;
    private double scrubStartY = 0;
    private float scrubCarry = 0f; // leftover sub-0.001 drift, so slow slides still accumulate
    private int editingField = -1;
    private final StringBuilder editingBuffer = new StringBuilder();
    private boolean clickWasDown = false;

    public TransformPanel(Stage stage) {
        this.stage = stage;
        this.input = stage.input;
    }

    /** Index -> (group: 0 pos, 1 rot, 2 scale) x (axis: 0 x, 1 y, 2 z) */
    private static int groupOf(int index) { return index / 3; }
    private static int axisOf(int index)  { return index % 3; }

    /** Draws the panel starting at {@code contentY} (top content row, below the options tab bar). */
    public void draw(float contentY) {
        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !clickWasDown;
        clickWasDown = mouseDown;

        Wardrobe.Roles actor = stage.selectedActor;
        TransformGizmo gizmo = stage.transformGizmo;
        boolean isActor = actor instanceof Wardrobe.Actor;

        float contentX = Stage.Panel.OPTIONS.rect.x() + 12f;
        float contentW = Stage.Panel.OPTIONS.rect.width() - 24f;

        stage.addText("TRANSFORM", contentX, contentY,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.9f, 0.62f);
        contentY += 20f;

        String name = actor == null ? "no selection" : actor.name();
        stage.addText(name, contentX, contentY,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.5f, 0.45f);
        contentY += 20f;

        // --- gizmo mode toggle ---
        float btnW = (contentW - GROUP_GAP * 2f) / 3f;
        String[] modes = { "G MOVE", "R ROTATE", "S SCALE" };
        TransformGizmo.Mode[] modeVals = {
                TransformGizmo.Mode.TRANSLATE, TransformGizmo.Mode.ROTATE, TransformGizmo.Mode.SCALE
        };
        for (int i = 0; i < 3; i++) {
            float bx = contentX + i * (btnW + GROUP_GAP);
            Rect btn = new Rect(bx, contentY, btnW, 24f);
            boolean hovered = stage.inside(btn, input.mouseHovered);
            boolean enabled = isActor || modeVals[i] == TransformGizmo.Mode.TRANSLATE;
            boolean active = actor != null && enabled && gizmo.mode == modeVals[i];
            stage.fillRoundRect(btn, 4f, stage.t, Stage.BG,
                    active ? 0.6f : (hovered && enabled ? 0.45f : 0.25f));
            stage.drawRoundRect(btn, 4f, active ? 2f : 1.5f, stage.t,
                    active ? Stage.ACCENT : Stage.BORDER, 1f);
            stage.addTextCentered(modes[i], bx, btnW, contentY + 8f,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2],
                    active || (hovered && enabled) ? 1f : 0.7f, 0.5f);
            if (clickedNow && actor != null && enabled && hovered) {
                gizmo.mode = modeVals[i];
            }
        }
        contentY += 34f;

        // --- text editing (before hit-testing so Enter/ESC win over clicks) ---
        if (editingField >= 0 && actor != null && !stage.anyModalOpen()) {
            String typed = input.consumeTyped();
            if (!typed.isEmpty()) {
                for (int i = 0; i < typed.length(); i++) {
                    char c = typed.charAt(i);
                    if (Character.isDigit(c) || c == '-' || c == '.') editingBuffer.append(c);
                }
            }
            if (input.consumeBackspace() && editingBuffer.length() > 0) {
                editingBuffer.deleteCharAt(editingBuffer.length() - 1);
            }
            if (input.consumeEnterPressed()) {
                commitEdit(actor);
            }
            if (input.ESC) {
                editingField = -1;
            }
        }

        // --- scrub sliding (vertical): up increases, down decreases. The pull distance picks
        // a RATE (0.001/s .. 10/s) and the value accumulates over time, so holding still drifts
        // slowly and big pulls sweep fast — the cursor steers speed, not the value directly.
        if (activeScrub >= 0 && actor != null) {
            if (mouseDown && input.mouseHovered != null) {
                double pullY = scrubStartY - input.mouseHovered[1]; // pull up -> positive
                float dist = (float) Math.abs(input.mouseHovered[1] - scrubStartY);
                if (dist > SCRUB_DEADZONE) {
                    float t = Math.min(1f, dist / SCRUB_MAX_PULL);
                    float rate = SCRUB_MIN_STEP * (float) Math.pow(SCRUB_MAX_STEP / SCRUB_MIN_STEP, t); // 0.001/s -> 10/s
                    float current = getDisplayValue(actor, activeScrub);
                    scrubCarry += (float) pullY * rate * stage.deltaTimeSeconds();
                    float quantum = 0.001f;
                    float units = Math.round(scrubCarry / quantum);
                    if (units != 0f) {
                        scrubCarry -= units * quantum;
                        setDisplayValue(actor, activeScrub, current + units * quantum);
                    }
                }
            } else {
                activeScrub = -1;
            }
        }

        // --- rows ---
        contentY += 6f;
        String[] groupTitles = { "POSITION", "ROTATION", "SCALE" };
        String[] axisLabels = { "X", "Y", "Z" };
        int groupLimit = isActor ? 3 : 1; // lights/probes expose position only
        for (int g = 0; g < groupLimit; g++) {
            stage.addText(groupTitles[g], contentX, contentY,
                    stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2], 0.85f, 0.5f);
            contentY += GROUP_TITLE_HEIGHT;

            for (int a = 0; a < 3; a++) {
                int index = g * 3 + a;
                float labelX = contentX;
                float fieldX = contentX + LABEL_COL_WIDTH + 6f;
                float fieldW = contentW - LABEL_COL_WIDTH - 6f;
                Rect fieldRect = new Rect(fieldX, contentY, fieldW, ROW_HEIGHT);

                stage.addText(axisLabels[a], labelX, contentY + ROW_HEIGHT / 2f - 4f,
                        stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.8f, 0.55f);

                boolean editing = editingField == index && actor != null;
                boolean hovered = stage.inside(fieldRect, input.mouseHovered);
                boolean scrubbing = activeScrub == index;

                if (actor != null && !editing && (scrubbing || hovered)) {
                    stage.cursorForValueScrub();
                }

                stage.fillRoundRect(fieldRect, 4f, stage.t, Stage.BG,
                        editing || scrubbing ? 0.55f : (hovered ? 0.4f : 0.25f));
                stage.drawRoundRect(fieldRect, 4f, 1.5f, stage.t,
                        editing ? Stage.ACCENT : Stage.BORDER, editing ? 1f : 0.9f);

                String value;
                float textAlpha;
                if (editing) {
                    value = editingBuffer.toString() + "|";
                    textAlpha = 1f;
                } else if (actor != null) {
                    value = formatValue(index, getField(actor, index));
                    textAlpha = 0.9f;
                } else {
                    value = "—";
                    textAlpha = 0.4f;
                }
                stage.addText(value, fieldX + 6f, contentY + ROW_HEIGHT / 2f - 4f,
                        stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], textAlpha, 0.55f);

                if (clickedNow && actor != null) {
                    if (hovered) {
                        if (input.consumeDoubleClick() && editingField != index) {
                            editingField = index;
                            editingBuffer.setLength(0);
                            editingBuffer.append(formatValue(index, getField(actor, index)));
                        } else if (editingField != index) {
                            editingField = -1;
                            activeScrub = index;
                            scrubStartY = input.mouseHovered[1];
                            scrubCarry = 0f;
                        }
                    } else if (editingField == index) {
                        commitEdit(actor); // click elsewhere commits
                    }
                }

                contentY += ROW_HEIGHT + ROW_GAP;
            }
            contentY += GROUP_GAP;
        }

        if (actor != null) {
            stage.addText("drag to scrub \u00B7 double-click to type", contentX, contentY,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.35f, 0.4f);
        }
    }

    private float getField(Wardrobe.Roles actor, int index) {
        Transform t = actor.transform();
        switch (groupOf(index)) {
            case 0 -> { return t.position().get(axisOf(index)); }
            case 1 -> { return t.rotation().get(axisOf(index)); }
            default -> { return t.scale().get(axisOf(index)); }
        }
    }

    private void setField(Wardrobe.Roles actor, int index, float value) {
        Transform t = actor.transform();
        switch (groupOf(index)) {
            case 0 -> {
                Vector3f p = t.position();
                switch (axisOf(index)) {
                    case 0 -> t.position(value, p.y, p.z);
                    case 1 -> t.position(p.x, value, p.z);
                    default -> t.position(p.x, p.y, value);
                }
            }
            case 1 -> {
                Vector3f r = t.rotation();
                switch (axisOf(index)) {
                    case 0 -> t.rotation(value, r.y, r.z);
                    case 1 -> t.rotation(r.x, value, r.z);
                    default -> t.rotation(r.x, r.y, value);
                }
            }
            default -> {
                Vector3f s = t.scale();
                switch (axisOf(index)) {
                    case 0 -> t.scale(value, s.y, s.z);
                    case 1 -> t.scale(s.x, value, s.z);
                    default -> t.scale(s.x, s.y, value);
                }
            }
        }
    }

    private void commitEdit(Wardrobe.Roles actor) {
        if (editingField < 0) return;
        try {
            float parsed = Float.parseFloat(editingBuffer.toString());
            setDisplayValue(actor, editingField, parsed);
        } catch (NumberFormatException ignored) {
            // invalid input — leave the value untouched
        }
        editingField = -1;
    }

    /** Current value in display units (degrees for rotation). */
    private float getDisplayValue(Wardrobe.Roles actor, int index) {
        float v = getField(actor, index);
        return groupOf(index) == 1 ? (float) Math.toDegrees(v) : v;
    }

    /** Applies a value given in display units, rounded to 0.001 (rotation converts degrees to radians). */
    private void setDisplayValue(Wardrobe.Roles actor, int index, float display) {
        display = Math.round(display * 1000f) / 1000f; // never finer than a thousandth
        if (groupOf(index) == 1) display = (float) Math.toRadians(display);
        setField(actor, index, display);
    }

    private static String formatValue(int index, float value) {
        if (groupOf(index) == 1) value = (float) Math.toDegrees(value);
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }
}
