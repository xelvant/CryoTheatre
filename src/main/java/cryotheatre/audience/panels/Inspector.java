package cryotheatre.audience.panels;

import cryotheatre.audience.SceneLight;
import cryotheatre.audience.SceneProbe;
import cryotheatre.audience.Stage;
import cryotheatre.audience.Wardrobe;
import cryotheatre.core.InputHandler;
import cryotheatre.core.Light;
import cryotheatre.core.Rect;
import cryotheatre.vulkan.ReflectionProbe;
import org.joml.Vector3f;

/**
 * Selection inspector: read-only summary of the currently selected role (model actor,
 * scene light or reflection probe) — name, id, transform and kind-specific data such
 * as a light's color/intensity or a probe's influence radius. Also hosts a delete button.
 */
public class Inspector {

    Stage stage;
    InputHandler input;

    private boolean clickWasDown = false;

    public Inspector(Stage stage) {
        this.stage = stage;
        this.input = stage.input;
    }

    public void draw() {
        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !clickWasDown;
        clickWasDown = mouseDown;

        float x = Stage.Panel.INSPECTOR.rect.x();
        float y = Stage.Panel.INSPECTOR.rect.y();
        float w = Stage.Panel.INSPECTOR.rect.width();
        float h = Stage.Panel.INSPECTOR.rect.height();
        float contentX = x + 12f;
        float contentW = w - 24f;

        stage.addText("INSPECTOR", contentX, y + 10f,
                stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2], 0.9f, 0.62f);
        float cursorY = y + 32f;

        Wardrobe.Roles selected = stage.selectedActor;
        if (selected == null) {
            stage.addText("No selection", contentX, cursorY,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.5f, 0.45f);
            return;
        }

        stage.addText(selected.name(), contentX, cursorY,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.95f, 0.55f);
        cursorY += 18f;

        addRow(cursorY, contentX, contentW, "Type", selected.kind());
        cursorY += 18f;
        addRow(cursorY, contentX, contentW, "ID", selected.shortId());
        cursorY += 18f;

        Vector3f p = selected.transform().position();
        addRow(cursorY, contentX, contentW, "Position",
                String.format(java.util.Locale.ROOT, "%.2f, %.2f, %.2f", p.x, p.y, p.z));
        cursorY += 18f;

        if (selected instanceof Wardrobe.Actor actor) {
            Vector3f r = actor.transform().rotation();
            Vector3f s = actor.transform().scale();
            cursorY = addRow(cursorY, contentX, contentW, "Rotation",
                    String.format(java.util.Locale.ROOT, "%.1f, %.1f, %.1f",
                            Math.toDegrees(r.x), Math.toDegrees(r.y), Math.toDegrees(r.z)));
            cursorY = addRow(cursorY, contentX, contentW, "Scale",
                    String.format(java.util.Locale.ROOT, "%.2f, %.2f, %.2f", s.x, s.y, s.z));
            cursorY = addRow(cursorY, contentX, contentW, "Parts", String.valueOf(actor.parts().size()));
            cursorY = drawToggleRow(cursorY, contentX, contentW, clickedNow, "Visible",
                    actor.visible(), actor::setVisible);
        } else if (selected instanceof SceneLight sceneLight) {
            Vector3f c = sceneLight.light().color();
            drawColorSwatch(cursorY, contentX, c);
            cursorY += 18f;
            cursorY = addRow(cursorY, contentX, contentW, "Intensity",
                    String.format(java.util.Locale.ROOT, "%.2f", sceneLight.light().intensity()));
            cursorY = addRow(cursorY, contentX, contentW, "Radius",
                    String.format(java.util.Locale.ROOT, "%.2f", sceneLight.light().radius()));
            if (sceneLight.light().type == Light.Type.SPOTLIGHT) {
                Light sl = sceneLight.light();
                float coneDeg = (float) Math.toDegrees(Math.acos(sl.coneAngleCos())) * 2f;
                cursorY = addRow(cursorY, contentX, contentW, "Cone angle",
                        String.format(java.util.Locale.ROOT, "%.1f deg", coneDeg));
                cursorY = addRow(cursorY, contentX, contentW, "Locator radius",
                        String.format(java.util.Locale.ROOT, "%.2f", sl.locatorRadius()));
            }
            stage.addText("Right-click the billboard", contentX, cursorY,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.35f, 0.4f);
            cursorY += 16f;
            stage.addText("to edit color / intensity", contentX, cursorY,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.35f, 0.4f);
            cursorY += 16f;
        } else if (selected instanceof SceneProbe sceneProbe) {
            cursorY = addRow(cursorY, contentX, contentW, "Influence radius",
                    String.format(java.util.Locale.ROOT, "%.2f", sceneProbe.probe().influenceRadius()));
            cursorY = addRow(cursorY, contentX, contentW, "Priority",
                    String.format(java.util.Locale.ROOT, "%.2f", sceneProbe.probe().priority()));
            cursorY = addRow(cursorY, contentX, contentW, "Captured",
                    sceneProbe.probe().hasBeenCapturedOnce() ? "yes" : "no");
        }

        // --- action buttons, pinned to the bottom of the panel ---
        float btnH = 24f;
        float btnY = y + h - btnH - 10f;
        if (selected instanceof SceneProbe sceneProbe) {
            float btnW = (contentW - 8f) / 2f;
            float calcX = contentX;
            float deleteX = contentX + btnW + 8f;

            Rect calcBtn = new Rect(calcX, btnY, btnW, btnH);
            boolean calcHovered = stage.inside(calcBtn, input.mouseHovered);
            stage.fillRoundRect(calcBtn.x(), calcBtn.y(), calcBtn.width(), calcBtn.height(), 5f,
                    0.15f, 0.55f, 0.32f, calcHovered ? 0.9f : 0.6f);
            stage.drawRoundRect(calcBtn.x(), calcBtn.y(), calcBtn.width(), calcBtn.height(), 5f, 1.5f,
                    0.3f, 0.75f, 0.5f, 1f);
            stage.addTextCentered("Calculate", calcX, btnW, btnY + 8f, 1f, 1f, 1f, 1f, 0.5f);
            if (clickedNow && calcHovered) {
                ReflectionProbe probe = sceneProbe.probe();
                Vector3f pos = selected.transform().position();
                float r = probe.influenceRadius();
                probe.setInfluenceBox(pos.x - r, pos.y - r, pos.z - r, pos.x + r, pos.y + r, pos.z + r);
                stage.engine.renderer.recalculateLighting(probe);
            }

            Rect deleteBtn = new Rect(deleteX, btnY, btnW, btnH);
            boolean hovered = stage.inside(deleteBtn, input.mouseHovered);
            stage.fillRoundRect(deleteBtn.x(), deleteBtn.y(), deleteBtn.width(), deleteBtn.height(), 5f,
                    0.72f, 0.22f, 0.22f, hovered ? 0.9f : 0.6f);
            stage.drawRoundRect(deleteBtn.x(), deleteBtn.y(), deleteBtn.width(), deleteBtn.height(), 5f, 1.5f,
                    0.85f, 0.35f, 0.35f, 1f);
            stage.addTextCentered("Delete", deleteX, btnW, btnY + 8f, 1f, 1f, 1f, 1f, 0.5f);
            if (clickedNow && hovered) {
                deleteSelected();
            }
        } else {
            float btnW = 100f;
            float btnX = x + (w - btnW) / 2f;
            Rect deleteBtn = new Rect(btnX, btnY, btnW, btnH);
            boolean hovered = stage.inside(deleteBtn, input.mouseHovered);
            stage.fillRoundRect(deleteBtn.x(), deleteBtn.y(), deleteBtn.width(), deleteBtn.height(), 5f,
                    0.72f, 0.22f, 0.22f, hovered ? 0.9f : 0.6f);
            stage.drawRoundRect(deleteBtn.x(), deleteBtn.y(), deleteBtn.width(), deleteBtn.height(), 5f, 1.5f,
                    0.85f, 0.35f, 0.35f, 1f);
            stage.addTextCentered("Delete", btnX, btnW, btnY + 8f, 1f, 1f, 1f, 1f, 0.55f);
            if (clickedNow && hovered) {
                deleteSelected();
            }
        }
    }

    private float addRow(float y, float contentX, float contentW, String label, String value) {
        stage.addText(label, contentX, y,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.55f, 0.45f);
        stage.addText(value, contentX + contentW / 2f, y,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.85f, 0.45f);
        return y + 18f;
    }

    private void drawColorSwatch(float y, float contentX, Vector3f c) {
        stage.addText("Color", contentX, y,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.55f, 0.45f);
        Rect swatch = new Rect(contentX + 100f, y - 1f, 60f, 14f);
        stage.fillRoundRect(swatch.x(), swatch.y(), swatch.width(), swatch.height(), 3f, c.x, c.y, c.z, 1f);
        stage.drawRoundRect(swatch.x(), swatch.y(), swatch.width(), swatch.height(), 3f, 1.5f,
                stage.t[Stage.BORDER], stage.t[Stage.BORDER + 1], stage.t[Stage.BORDER + 2], 1f);
    }

    private float drawToggleRow(float y, float contentX, float contentW, boolean clickedNow,
                                String label, boolean value, java.util.function.Consumer<Boolean> setter) {
        float rowHeight = 18f;
        float pillW = 48f;
        float pillX = contentX + contentW - pillW;

        stage.addText(label, contentX, y + rowHeight / 2f - 4f,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2],
                value ? 0.95f : 0.55f, 0.45f);

        Rect pill = new Rect(pillX, y, pillW, rowHeight);
        boolean hovered = stage.inside(pill, input.mouseHovered);
        stage.fillRoundRect(pill, 4f, stage.t, Stage.BG, hovered ? 0.5f : 0.3f);
        stage.drawRoundRect(pill, 4f, value ? 1.5f : 1f, stage.t,
                value ? Stage.ACCENT : Stage.BORDER, 1f);
        stage.addTextCentered(value ? "ON" : "OFF", pillX, pillW, y + rowHeight / 2f - 4f,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2],
                value ? 1f : 0.6f, 0.42f);

        if (clickedNow && hovered) {
            setter.accept(!value);
        }

        return y + rowHeight;
    }

    private void deleteSelected() {
        Wardrobe.Roles selected = stage.selectedActor;
        if (selected == null) return;
        if (selected instanceof Wardrobe.Actor actor) {
            stage.engine.wardrobe.deleteActorInstance(actor);
        } else if (selected instanceof SceneLight light) {
            stage.engine.wardrobe.deleteLight(light);
        } else if (selected instanceof SceneProbe probe) {
            stage.engine.wardrobe.deleteProbe(probe);
        }
        stage.setSelectedActor(null);
    }
}
