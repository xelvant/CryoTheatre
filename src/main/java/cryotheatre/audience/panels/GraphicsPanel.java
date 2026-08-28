package cryotheatre.audience.panels;

import cryotheatre.audience.Stage;
import cryotheatre.core.InputHandler;
import cryotheatre.core.Rect;
import cryotheatre.core.RendererSettings;

/**
 * Graphics settings panel: runtime toggles for the antialiasing stack.
 * Each row is a labelled on/off pill that flips the matching {@link RendererSettings}
 * flag live. MSAA takes effect on the next frame (render-pass rebuild) and FXAA
 * is applied immediately.
 */
public class GraphicsPanel {

    Stage stage;
    InputHandler input;

    private boolean clickWasDown = false;

    public GraphicsPanel(Stage stage) {
        this.stage = stage;
        this.input = stage.input;
    }

    public void draw(float contentY) {
        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !clickWasDown;
        clickWasDown = mouseDown;

        float contentX = Stage.Panel.OPTIONS.rect.x() + 12f;
        float contentW = Stage.Panel.OPTIONS.rect.width() - 24f;

        stage.addText("ANTIALIASING", contentX, contentY,
                stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2], 0.9f, 0.62f);
        contentY += 26f;

        contentY = drawToggleRow(contentY, contentX, contentW, clickedNow, "Multisample AA (MSAA)",
                RendererSettings.msaaEnabled, value -> RendererSettings.msaaEnabled = value);
        contentY = drawToggleRow(contentY, contentX, contentW, clickedNow, "Fast Approx. AA (FXAA)",
                RendererSettings.fxaaEnabled, value -> RendererSettings.fxaaEnabled = value);

        contentY += 8f;
        stage.addText("POST-PROCESSING", contentX, contentY,
                stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2], 0.9f, 0.62f);
        contentY += 26f;

        contentY = drawToggleRow(contentY, contentX, contentW, clickedNow, "Motion Blur",
                RendererSettings.motionBlurEnabled, value -> RendererSettings.motionBlurEnabled = value);
        contentY = drawToggleRow(contentY, contentX, contentW, clickedNow, "MB Debug View",
                RendererSettings.motionBlurDebugMode > 0,
                value -> RendererSettings.motionBlurDebugMode = value ? 1 : 0);

        contentY += 8f;
        stage.addText("SHADOWS", contentX, contentY,
                stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2], 0.9f, 0.62f);
        contentY += 26f;

        contentY = drawToggleRow(contentY, contentX, contentW, clickedNow, "Point Light Shadows",
                RendererSettings.pointLightShadowsEnabled, value -> RendererSettings.pointLightShadowsEnabled = value);

        contentY += 8f;
        stage.addText("LIGHTING", contentX, contentY,
                stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2], 0.9f, 0.62f);
        contentY += 26f;

        contentY = drawToggleRow(contentY, contentX, contentW, clickedNow, "Volumetric Lighting",
                RendererSettings.volumetricLightingEnabled, value -> RendererSettings.volumetricLightingEnabled = value);

        contentY += 4f;
        stage.addText("AA: MSAA rebuilds render pass; FXAA instant.", contentX, contentY,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.35f, 0.4f);
        contentY += 16f;
        stage.addText("MB: Depth-aware blur with velocity dilation.", contentX, contentY,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.35f, 0.4f);

        contentY += 16f;
        stage.addText("PHYSICS CUBES", contentX, contentY,
                stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2], 0.9f, 0.62f);
        contentY += 26f;

        stage.addText("Count: " + RendererSettings.physicsCubeSpawnCount, contentX, contentY,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.9f, 0.55f);
        float countBtnW = 36f;
        Rect minusBtn = new Rect(contentX + contentW - countBtnW * 2 - 4f, contentY - 2f, countBtnW, 20f);
        Rect plusBtn = new Rect(contentX + contentW - countBtnW, contentY - 2f, countBtnW, 20f);
        boolean minusHovered = stage.inside(minusBtn, input.mouseHovered);
        boolean plusHovered = stage.inside(plusBtn, input.mouseHovered);
        stage.fillRoundRectSolid(minusBtn.x(), minusBtn.y(), minusBtn.width(), minusBtn.height(), 4f,
                0.28f, 0.22f, 0.48f, minusHovered ? 0.7f : 0.4f);
        stage.fillRoundRectSolid(plusBtn.x(), plusBtn.y(), plusBtn.width(), plusBtn.height(), 4f,
                0.28f, 0.22f, 0.48f, plusHovered ? 0.7f : 0.4f);
        stage.addTextCentered("-", minusBtn.x(), minusBtn.width(), contentY + 3f, 0.82f, 0.78f, 0.96f, 1f, 0.55f);
        stage.addTextCentered("+", plusBtn.x(), plusBtn.width(), contentY + 3f, 0.82f, 0.78f, 0.96f, 1f, 0.55f);
        if (clickedNow && minusHovered) RendererSettings.physicsCubeSpawnCount = Math.max(1, RendererSettings.physicsCubeSpawnCount - 10);
        if (clickedNow && plusHovered) RendererSettings.physicsCubeSpawnCount = Math.min(500, RendererSettings.physicsCubeSpawnCount + 10);
        contentY += 24f;

        float spawnBtnW = (contentW - 4f) / 2f;
        Rect spawnBtn = new Rect(contentX, contentY, spawnBtnW, 24f);
        Rect clearBtn = new Rect(contentX + spawnBtnW + 4f, contentY, spawnBtnW, 24f);
        boolean spawnHovered = stage.inside(spawnBtn, input.mouseHovered);
        boolean clearHovered = stage.inside(clearBtn, input.mouseHovered);

        stage.fillRoundRectSolid(spawnBtn.x(), spawnBtn.y(), spawnBtn.width(), spawnBtn.height(), 5f,
                0.15f, 0.55f, 0.32f, spawnHovered ? 0.9f : 0.6f);
        stage.drawRoundRect(spawnBtn.x(), spawnBtn.y(), spawnBtn.width(), spawnBtn.height(), 5f, 1.5f,
                0.3f, 0.75f, 0.5f, 1f);
        stage.addTextCentered("Spawn", spawnBtn.x(), spawnBtn.width(), contentY + 8f, 1f, 1f, 1f, 1f, 0.5f);

        stage.fillRoundRectSolid(clearBtn.x(), clearBtn.y(), clearBtn.width(), clearBtn.height(), 5f,
                0.55f, 0.15f, 0.15f, clearHovered ? 0.9f : 0.6f);
        stage.drawRoundRect(clearBtn.x(), clearBtn.y(), clearBtn.width(), clearBtn.height(), 5f, 1.5f,
                0.75f, 0.3f, 0.3f, 1f);
        stage.addTextCentered("Clear", clearBtn.x(), clearBtn.width(), contentY + 8f, 1f, 1f, 1f, 1f, 0.5f);

        if (clickedNow && spawnHovered) {
            int count = RendererSettings.physicsCubeSpawnCount;
            float spawnX = (float)(Math.random() * 6 - 3);
            float spawnZ = (float)(Math.random() * 6 - 3);
            for (int i = 0; i < count; i++) {
                float x = spawnX + (float)(Math.random() * 3 - 1.5f);
                float y = 8f + (float)(Math.random() * 6);
                float z = spawnZ + (float)(Math.random() * 3 - 1.5f);
                float vx = (float)(Math.random() * 6 - 3);
                float vy = (float)(Math.random() * 8 + 2);
                float vz = (float)(Math.random() * 6 - 3);
                stage.engine.renderer.spawnPhysicsCube(x, y, z, vx, vy, vz);
            }
        }
        if (clickedNow && clearHovered) {
            stage.engine.renderer.clearPhysicsCubes();
        }
        contentY += 28f;

        int cubeCount = stage.engine.renderer.physicsCubeCount();
        if (cubeCount > 0) {
            stage.addText("Active: " + cubeCount, contentX, contentY,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.55f, 0.45f);
        }

        contentY += 20f;
        stage.addText("PATH TRACING", contentX, contentY,
                stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2], 0.9f, 0.62f);
        contentY += 26f;

        float renderBtnW = contentW;
        Rect renderBtn = new Rect(contentX, contentY, renderBtnW, 28f);
        boolean renderHovered = stage.inside(renderBtn, input.mouseHovered);
        boolean ptActive = RendererSettings.pathTracingActive;

        stage.fillRoundRectSolid(renderBtn.x(), renderBtn.y(), renderBtn.width(), renderBtn.height(), 5f,
                0.45f, 0.3f, 0.85f, ptActive ? 0.45f : (renderHovered ? 0.9f : 0.6f));
        stage.drawRoundRect(renderBtn.x(), renderBtn.y(), renderBtn.width(), renderBtn.height(), 5f, 1.5f,
                0.6f, 0.45f, 1f, 1f);
        stage.addTextCentered(ptActive ? "Rendering..." : "Render",
                renderBtn.x(), renderBtn.width(), contentY + 8f,
                1f, 1f, 1f, 1f, 0.5f);

        if (clickedNow && renderHovered && !ptActive) {
            stage.openPtDialog();
        }
    }

    private float drawToggleRow(float y, float contentX, float contentW, boolean clickedNow,
                                String label, boolean value, java.util.function.Consumer<Boolean> setter) {
        float rowHeight = 26f;
        float gap = 8f;
        float pillW = 60f;
        float pillX = contentX + contentW - pillW;

        stage.addText(label, contentX, y + rowHeight / 2f - 4f,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2],
                value ? 0.95f : 0.55f, 0.55f);

        Rect pill = new Rect(pillX, y, pillW, rowHeight);
        boolean hovered = stage.inside(pill, input.mouseHovered);
        stage.fillRoundRect(pill, 5f, stage.t, Stage.BG, hovered ? 0.5f : 0.3f);
        stage.drawRoundRect(pill, 5f, value ? 2f : 1.5f, stage.t,
                value ? Stage.ACCENT : Stage.BORDER, 1f);
        stage.addTextCentered(value ? "ON" : "OFF", pillX, pillW, y + rowHeight / 2f - 4f,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2],
                value ? 1f : 0.6f, 0.5f);

        if (clickedNow && hovered) {
            setter.accept(!value);
        }

        return y + rowHeight + gap;
    }
}
