package cryotheatre.audience.panels;

import cryotheatre.audience.Stage;
import cryotheatre.audience.Wardrobe;
import cryotheatre.core.InputHandler;
import cryotheatre.core.Rect;
import cryotheatre.core.Renderer;
import cryotheatre.core.Transform;
import cryotheatre.vulkan.GpuTexture;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.List;
import java.util.Optional;

public class AssetProperties {

    Stage stage;
    InputHandler input;
    AssetBrowser assetBrowser;

    public AssetProperties(Stage stage, AssetBrowser assetBrowser) {
        this.stage = stage;
        this.input = stage.input;
        this.assetBrowser = assetBrowser;
    }

    public enum AnimState { CLOSED, EXPANDING, OPEN, CLOSING }

    private AnimState animState = AnimState.CLOSED;
    private String openShortId = null;

    private float openProgress = 0f;
    private float openProgressVel = 0f;
    private float contentAlpha = 0f;
    private float contentAlphaVel = 0f;

    private float hProgress = 0f;
    private float hProgressVel = 0f;
    private float vProgress = 0f;
    private float vProgressVel = 0f;

    private boolean userDraggingPreview = false;
    private double lastDragX = 0;
    private double lastDragY = 0;

    private static final float PANEL_WIDTH = 260f;
    private static final float LINE_THICKNESS = 2f;

    private static final float PREVIEW_HEIGHT_FRACTION = 0.62f;
    private static final float MATERIAL_ROW_HEIGHT = 40f;
    private static final float SPHERE_SWATCH_SIZE = 30f;

    // --- material list scroll (mirrors AssetBrowser's scrollOffset/scrollTarget) ---
    private float matScrollOffset = 0f;
    private float matScrollTarget = 0f;
    private static final float ROW_BEVEL_FRACTION = 0.12f;

    // --- hover-to-preview texture strip ---
    private static final float HOVER_DELAY_SECONDS = 1.5f;
    private static final float TEXTURE_STRIP_WIDTH = 110f;
    private static final int TEXTURE_STRIP_SLOTS = 4;
    private String hoveredMaterialKey = null;
    private float hoverTimer = 0f;
    private boolean textureStripHoverVisible = false;
    private boolean textureStripVisible = false;

    private boolean clickWasDown = false;

    private String selectedMaterialKey = null;

    // click-pin state — independent lifecycle from hover
    private String pinnedMaterialKey = null;

    // strip's own open/close spring, mirrors the main flyout's hProgress/vProgress pattern
    private enum StripAnimState { CLOSED, EXPANDING, OPEN, CLOSING }
    private StripAnimState stripAnimState = StripAnimState.CLOSED;
    private float stripProgress = 0f, stripProgressVel = 0f;
    private float stripContentAlpha = 0f, stripContentAlphaVel = 0f;
    private String stripDisplayedMaterialKey = null;
    private float stripHProgress = 0f, stripHProgressVel = 0f;
    private float stripVProgress = 0f, stripVProgressVel = 0f;

    private static final float PANEL_CLOSE_STAGGER_SECONDS = 0.22f;
    private boolean closeRequested = false;
    private float closeRequestTimer = 0f;

    private static final float TEXTURE_STRIP_HEIGHT_FRACTION = 0.8f;
    private static final float TEXTURE_STRIP_VERTICAL_MARGIN = 8f;

    public void openFor(String shortId) {
        if (animState == AnimState.OPEN && shortId.equals(openShortId)) return;
        openShortId = shortId;
        selectedMaterialKey = null;
        matScrollOffset = 0f;
        matScrollTarget = 0f;
        hoveredMaterialKey = null;
        hoverTimer = 0f;
        textureStripHoverVisible = false;
        pinnedMaterialKey = null;
        stripAnimState = StripAnimState.CLOSED;
        stripContentAlpha = 0f; stripContentAlphaVel = 0f;
        stripDisplayedMaterialKey = null;
        closeRequested = false;
        closeRequestTimer = 0f;
        animState = AnimState.EXPANDING;
        openProgress = 0f; openProgressVel = 0f;
        contentAlpha = 0f; contentAlphaVel = 0f;
        stage.engine.renderer.openAssetPreview(shortId);
    }

    public boolean isOpen() {
        return animState != AnimState.CLOSED;
    }

    public void drawAssetProperties() {
        if (animState == AnimState.CLOSED) return;

        if (openShortId != null && stage.engine.wardrobe.catalogEntry(openShortId) == null) {
            closeRequested = true;
            closeRequestTimer = 0f;
            requestStripClose();
        }

        Rect assetsRect = Stage.Panel.ASSETS.rect;
        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !clickWasDown;
        clickWasDown = mouseDown;

        float anchorX = assetsRect.x() + assetsRect.width();
        float anchorY = assetsRect.y() + assetsRect.height() / 2f;
        float fullHeight = assetsRect.height();

        if (closeRequested && animState == AnimState.OPEN) {
            closeRequestTimer += stage.deltaTimeSeconds();
            if (closeRequestTimer >= PANEL_CLOSE_STAGGER_SECONDS) {
                animState = AnimState.CLOSING;
            }
        }

        switch (animState) {
            case EXPANDING -> {
                float[] r = stage.springStep(openProgress, openProgressVel, 1f, 300f, 35f);
                openProgress = r[0]; openProgressVel = r[1];
                float[] ca = stage.springStep(contentAlpha, contentAlphaVel, openProgress > 0.6f ? 1f : 0f, 220f, 20f);
                contentAlpha = ca[0]; contentAlphaVel = ca[1];
                if (openProgress > 0.98f) {
                    openProgress = 1f;
                    animState = AnimState.OPEN;
                }
            }
            case OPEN -> {
                float[] ca = stage.springStep(contentAlpha, contentAlphaVel, 1f, 220f, 20f);
                contentAlpha = ca[0]; contentAlphaVel = ca[1];

                Rect panelRect = new Rect(anchorX, anchorY - fullHeight / 2f, PANEL_WIDTH, fullHeight);
                boolean insidePanel = stage.inside(panelRect, input.mouseHovered);
                boolean insideAssets = stage.inside(assetsRect, input.mouseHovered);
                boolean insideStrip = isInsideTextureStrip(panelRect);
                if (clickedNow && !stage.isConfirmOpen() && !insidePanel && !insideAssets && !insideStrip && !closeRequested) {
                    closeRequested = true;
                    closeRequestTimer = 0f;
                    requestStripClose();
                }
            }
            case CLOSING -> {
                float[] ca = stage.springStep(contentAlpha, contentAlphaVel, 0f, 300f, 24f);
                contentAlpha = ca[0]; contentAlphaVel = ca[1];
                float[] r = stage.springStep(openProgress, openProgressVel, 0f, 300f, 35f);
                openProgress = r[0]; openProgressVel = r[1];
                if (openProgress < 0.02f) {
                    openProgress = 0f;
                    animState = AnimState.CLOSED;
                    stage.engine.renderer.closeAssetPreview();
                    hoveredMaterialKey = null;
                    hoverTimer = 0f;
                    textureStripHoverVisible = false;
                    pinnedMaterialKey = null;
                    stripAnimState = StripAnimState.CLOSED;
                    closeRequested = false;
                    closeRequestTimer = 0f;
                    return;
                }
            }
            default -> {}
        }

        stage.withLayer(cryotheatre.core.EditorUiRenderer.UiLayer.ALWAYS_ON_TOP, () -> {
            drawFlyout(anchorX, anchorY, fullHeight, clickedNow);
        });
    }

    private boolean isInsideTextureStrip(Rect panelRect) {
        if (stripAnimState == StripAnimState.CLOSED) return false;
        Rect stripRect = computeStripRect(panelRect);
        return stripRect != null && stage.inside(stripRect, input.mouseHovered);
    }

    private boolean updateStripAnimation(String targetMaterialKey, boolean wantsOpen) {
        switch (stripAnimState) {
            case CLOSED -> {
                if (wantsOpen) {
                    stripDisplayedMaterialKey = targetMaterialKey;
                    stripAnimState = StripAnimState.EXPANDING;
                    stripProgress = 0f; stripProgressVel = 0f;
                    stripContentAlpha = 0f; stripContentAlphaVel = 0f;
                }
            }
            case EXPANDING -> {
                float[] r = stage.springStep(stripProgress, stripProgressVel, 1f, 340f, 38f);
                stripProgress = r[0]; stripProgressVel = r[1];
                float[] ca = stage.springStep(stripContentAlpha, stripContentAlphaVel, stripProgress > 0.6f ? 1f : 0f, 260f, 22f);
                stripContentAlpha = ca[0]; stripContentAlphaVel = ca[1];
                if (stripProgress > 0.98f) {
                    stripProgress = 1f;
                    stripAnimState = StripAnimState.OPEN;
                }
                if (!wantsOpen) stripAnimState = StripAnimState.CLOSING;
            }
            case OPEN -> {
                float[] ca = stage.springStep(stripContentAlpha, stripContentAlphaVel, 1f, 260f, 22f);
                stripContentAlpha = ca[0]; stripContentAlphaVel = ca[1];
                if (!targetMaterialKey.equals(stripDisplayedMaterialKey) && wantsOpen) {
                    stripDisplayedMaterialKey = targetMaterialKey;
                }
                if (!wantsOpen) stripAnimState = StripAnimState.CLOSING;
            }
            case CLOSING -> {
                float[] ca = stage.springStep(stripContentAlpha, stripContentAlphaVel, 0f, 340f, 26f);
                stripContentAlpha = ca[0]; stripContentAlphaVel = ca[1];
                float[] r = stage.springStep(stripProgress, stripProgressVel, 0f, 340f, 38f);
                stripProgress = r[0]; stripProgressVel = r[1];
                if (stripProgress < 0.02f) {
                    stripProgress = 0f;
                    stripAnimState = StripAnimState.CLOSED;
                    stripDisplayedMaterialKey = null;
                }
                if (wantsOpen) stripAnimState = StripAnimState.EXPANDING;
            }
        }
        return stripAnimState != StripAnimState.CLOSED;
    }

    private void requestStripClose() {
        pinnedMaterialKey = null;
        hoveredMaterialKey = null;
        hoverTimer = 0f;
        textureStripHoverVisible = false;
    }

    private void drawFlyout(float anchorX, float anchorY, float fullHeight, boolean clickedNow) {
        if (openProgress <= 0.001f) return;

        float currentWidth = PANEL_WIDTH * openProgress;
        float currentHeight = fullHeight * openProgress;

        float panelX = anchorX;
        float panelY = anchorY - currentHeight / 2f;
        Rect panelRect = new Rect(panelX, panelY, currentWidth, currentHeight);

        stage.fillRoundRect(panelRect, 9f, stage.t, Stage.BG, 0.6f);
        stage.drawRoundRect(panelRect, 9f, 2f, stage.t, Stage.BORDER, 1f);

        if (contentAlpha > 0.05f && openProgress > 0.6f) {
            drawContent(panelRect, contentAlpha, clickedNow);
        }
    }

    private void drawContent(Rect panel, float alpha, boolean clickedNow) {
        Optional<Wardrobe.AssetMetadata> metaOpt = stage.engine.wardrobe.catalog.stream()
                .filter(m -> openShortId.equals(m.shortId()))
                .findFirst();
        if (metaOpt.isEmpty()) return;
        Wardrobe.AssetMetadata meta = metaOpt.get();

        Wardrobe wardrobe = stage.engine.wardrobe;
        Wardrobe.Lifecycle lifecycle = wardrobe.lifecycleOf(openShortId);
        boolean clicksBlocked = stage.isConfirmOpen();

        float contentTop = panel.y() + 6f;
        float contentBottom = panel.y() + panel.height() - 6f;
        if (contentBottom - contentTop < 40f) return;

        float y = contentTop;

        stage.addTextCentered(meta.name().toUpperCase(), panel.x(), panel.width(), y,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], alpha, 0.8f);
        y += 20f;
        if (y > contentBottom) return;

        // --- VIEWPORT ---
        float previewHeight = panel.height() * PREVIEW_HEIGHT_FRACTION;
        float previewSize = Math.min(panel.width() - 16f, previewHeight);
        float previewX = panel.x() + (panel.width() - previewSize) / 2f;
        Rect previewRect = new Rect(previewX, y, previewSize, previewSize);

        Wardrobe.Actor liveActor = wardrobe.findPreviewActor(openShortId);

        if (y + previewSize <= contentBottom) {
            GpuTexture preview = stage.engine.renderer.assetPreviewTexture();
            stage.fillRoundRect(previewRect, 6f, stage.t, Stage.BG, 0.25f * alpha);
            if (preview != null) {
                float pad = 6f;
                stage.drawImage(preview, previewX + pad, y + pad, previewSize - pad * 2f, previewSize - pad * 2f, alpha);
                handlePreviewInteraction(previewRect);
            } else {
                userDraggingPreview = false;
                float phx = previewX + 6f;
                float phy = y + 6f;
                float phs = previewSize - 12f;
                stage.fillRoundRect(phx, phy, phs, phs, 5f, stage.t, Stage.BG, 0.35f * alpha);
                stage.drawRoundRect(phx, phy, phs, phs, 5f, 1.5f, stage.t, Stage.BORDER, 0.5f * alpha);
                String placeholder = lifecycle == Wardrobe.Lifecycle.UNLOADED ? "NOT LOADED" : "LOADING...";
                stage.addTextCentered(placeholder, phx, phs, phy + phs / 2f - 5f,
                        stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.5f * alpha, 0.55f);
            }

            if (selectedMaterialKey != null && liveActor != null && preview != null) {
                drawHighlightMarker(liveActor, previewRect, alpha);
            }

            y += previewSize + 12f;
        } else {
            return;
        }

        // --- LIFECYCLE STATE BUTTON ---
        if (lifecycle == Wardrobe.Lifecycle.UNLOADED) {
            if (y + 32f <= contentBottom) {
                boolean pressed = drawStateButton(panel, y, alpha, clickedNow && !clicksBlocked, "Load Actor");
                if (pressed) {
                    stage.showConfirm("Load Actor",
                            "Load '" + meta.name() + "' into the editor for preview? It is not yet in the scene.",
                            () -> wardrobe.loadToGpu(openShortId));
                }
                y += 32f;
            }
        } else {
            // "Load to Scene" stays available in every loaded state so the user can always
            // spawn the model — even multiple copies of the same asset.
            if (y + 32f <= contentBottom) {
                boolean pressed = drawStateButton(panel, y, alpha, clickedNow && !clicksBlocked, "Load to Scene");
                if (pressed) {
                    String message = lifecycle == Wardrobe.Lifecycle.IN_SCENE
                            ? "'" + meta.name() + "' is already in the scene. Spawn another copy at the world origin?"
                            : "'" + meta.name() + "' is loaded. Add it to the scene at the world origin?";
                    stage.showConfirm("Load to Scene", message,
                            () -> {
                                Wardrobe.Actor spawned = wardrobe.spawnFromCatalog(openShortId, new Transform());
                                if (spawned != null) stage.setSelectedActor(spawned);
                            });
                }
                y += 32f;
            }
        }

        int triangles = liveActor != null ? liveActor.triangleCount() : meta.triangles();
        int vertices = liveActor != null ? liveActor.vertexCount() : meta.vertices();
        List<Wardrobe.Actor.MaterialGroup> materialGroups = liveActor != null
                ? liveActor.materialGroups()
                : java.util.Collections.emptyList();

        if (y <= contentBottom) {
            stage.addText("Triangles: " + triangles, panel.x() + 8f, y,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.85f * alpha, 0.6f);
            y += 16f;
        }
        if (y <= contentBottom) {
            stage.addText("Vertices: " + vertices, panel.x() + 8f, y,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.85f * alpha, 0.6f);
            y += 16f;
        }
        if (y <= contentBottom) {
            stage.addText("Materials: " + materialGroups.size(), panel.x() + 8f, y,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.85f * alpha, 0.6f);
            y += 18f;
        }

        // --- MATERIAL LIST (scrollable, AssetBrowser-style edge squash/fade) ---
        float metaBlockHeight = 6 * 14f;
        float materialListTop = y;
        float materialListBottom = contentBottom - metaBlockHeight - 8f;

        Rect materialListArea = new Rect(panel.x(), materialListTop, panel.width(), Math.max(0f, materialListBottom - materialListTop));
        if (clickedNow && !clicksBlocked && !stage.inside(materialListArea, input.mouseHovered) && pinnedMaterialKey != null) {
            pinnedMaterialKey = null;
        }

        drawMaterialList(panel, materialListTop, materialListBottom, materialGroups, alpha, clickedNow && !clicksBlocked);

        // --- METADATA BLOCK ---
        if (contentBottom - metaBlockHeight >= contentTop) {
            float metaY = contentBottom - metaBlockHeight;
            drawMetaLine("STATE:", lifecycle.name(), panel, metaY, alpha); metaY += 14f;
            drawMetaLine("PATH:", truncatePath(meta.path(), 26), panel, metaY, alpha); metaY += 14f;
            drawMetaLine("NAME:", meta.name(), panel, metaY, alpha); metaY += 14f;
            drawMetaLine("ID:", meta.shortId(), panel, metaY, alpha); metaY += 14f;
            drawMetaLine("UUID:", meta.uuid(), panel, metaY, alpha); metaY += 14f;
            drawMetaLine("TYPE:", meta.type().name(), panel, metaY, alpha);
        }

        // --- HOVER TEXTURE STRIP (drawn last, on top, positioned relative to full panel) ---
        updateAndDrawTextureStrip(panel, materialGroups, alpha);
    }

    private void drawMaterialList(Rect panel, float listTop, float listBottom,
                                  List<Wardrobe.Actor.MaterialGroup> materialGroups,
                                  float alpha, boolean clickedNow) {
        if (listBottom <= listTop) return;

        Rect listArea = new Rect(panel.x(), listTop, panel.width(), listBottom - listTop);
        boolean hoveredList = stage.inside(listArea, input.mouseHovered);

        float contentHeight = materialGroups.size() * MATERIAL_ROW_HEIGHT;
        float viewHeight = listArea.height();
        float maxScroll = Math.max(0f, contentHeight - viewHeight);

        if (hoveredList) {
            double wheel = input.consumeScrollY();
            matScrollTarget = stage.clamp(matScrollTarget + (float) (-wheel) * 28f, 0f, maxScroll);
        }
        matScrollTarget = stage.clamp(matScrollTarget, 0f, maxScroll);
        float scrollDelta = matScrollTarget - matScrollOffset;
        if (Math.abs(scrollDelta) < 0.05f) {
            matScrollOffset = matScrollTarget;
        } else {
            matScrollOffset += scrollDelta * 0.35f;
        }

        float topBound = listArea.y();
        float bottomBound = listArea.y() + listArea.height();
        float bevelHeight = Math.max(4f, listArea.height() * ROW_BEVEL_FRACTION);

        boolean anyRowHoveredThisFrame = false;

        for (int i = 0; i < materialGroups.size(); i++) {
            Wardrobe.Actor.MaterialGroup group = materialGroups.get(i);

            float baseRowY = listArea.y() + i * MATERIAL_ROW_HEIGHT - matScrollOffset;
            if (baseRowY + MATERIAL_ROW_HEIGHT < listArea.y() || baseRowY > bottomBound) continue;

            float topIntrusion = clamp01((topBound + bevelHeight - baseRowY) / bevelHeight);
            float bottomIntrusion = clamp01((baseRowY + MATERIAL_ROW_HEIGHT - (bottomBound - bevelHeight)) / bevelHeight);
            float intrusion = Math.max(topIntrusion, bottomIntrusion);
            if (intrusion >= 0.9f) continue;

            float squash = 1f - intrusion * intrusion * 0.85f;
            float rowAlpha = (1f - intrusion) * alpha;

            float rowH = MATERIAL_ROW_HEIGHT * squash;
            float topAnchoredY = topBound - (MATERIAL_ROW_HEIGHT * squash - MATERIAL_ROW_HEIGHT);
            float rowY = baseRowY + (topAnchoredY - baseRowY) * topIntrusion;

            Rect rowRect = new Rect(panel.x() + 4f, rowY, panel.width() - 8f, rowH);
            Rect fullRowHitbox = new Rect(panel.x() + 4f, baseRowY, panel.width() - 8f, MATERIAL_ROW_HEIGHT);

            boolean hovered = intrusion < 0.3f && stage.inside(fullRowHitbox, input.mouseHovered);
            boolean selected = group.key().equals(selectedMaterialKey);

            if (hovered || selected) {
                stage.fillRoundRect(rowRect, 4f, stage.t, selected ? Stage.ACCENT : Stage.HOVER,
                        selected ? 0.3f * rowAlpha : 0.4f * rowAlpha);
            }

            float swatchSize = SPHERE_SWATCH_SIZE * squash;
            float swatchX = panel.x() + 10f;
            float swatchY = rowY + (rowH - swatchSize) / 2f;

            Wardrobe.Actor.Part representative = group.parts().isEmpty() ? null : group.parts().get(0);
            if (representative != null) {
                GpuTexture sphere = stage.engine.renderer.getOrBakeMaterialSphere(group.key(), representative);
                if (sphere != null) {
                    stage.drawImage(sphere, swatchX, swatchY, swatchSize, swatchSize, 0.95f * rowAlpha);
                }
            }

            stage.addText(shortMaterialName(group.key()), panel.x() + 10f + SPHERE_SWATCH_SIZE + 8f, rowY + rowH / 2f - 4f * squash,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.8f * rowAlpha, 0.55f * Math.max(0.4f, squash));

            if (clickedNow && hovered) {
                boolean wasSelected = selected;
                selectedMaterialKey = wasSelected ? null : group.key();
                if (!wasSelected) {
                    pinnedMaterialKey = group.key();
                } else {
                    pinnedMaterialKey = null;
                }
            }

            if (hovered) {
                anyRowHoveredThisFrame = true;
                if (!group.key().equals(hoveredMaterialKey)) {
                    hoveredMaterialKey = group.key();
                    hoverTimer = 0f;
                    textureStripHoverVisible = false;
                } else {
                    hoverTimer += stage.deltaTimeSeconds();
                    if (hoverTimer >= HOVER_DELAY_SECONDS) {
                        textureStripHoverVisible = true;
                    }
                }
            }
        }

        if (!anyRowHoveredThisFrame) {
            hoveredMaterialKey = null;
            hoverTimer = 0f;
            textureStripHoverVisible = false;
            // pinnedMaterialKey deliberately NOT cleared here — pin survives leaving the list
        }
    }

    private void updateAndDrawTextureStrip(Rect panel, List<Wardrobe.Actor.MaterialGroup> materialGroups, float alpha) {
        String targetKey = pinnedMaterialKey != null ? pinnedMaterialKey
                : (textureStripHoverVisible ? hoveredMaterialKey : null);
        boolean wantsOpen = targetKey != null;

        boolean shouldDraw = updateStripAnimation(targetKey != null ? targetKey : stripDisplayedMaterialKey, wantsOpen);
        if (!shouldDraw || stripDisplayedMaterialKey == null) return;

        Wardrobe.Actor.MaterialGroup group = materialGroups.stream()
                .filter(g -> g.key().equals(stripDisplayedMaterialKey))
                .findFirst().orElse(null);
        if (group == null || group.parts().isEmpty()) return;

        Wardrobe.Actor.Part part = group.parts().get(0);

        Rect stripRect = computeStripRect(panel);
        if (stripRect == null || stripProgress <= 0.001f) return;

        float centerX = stripRect.x() + stripRect.width() / 2f;
        float centerY = stripRect.y() + stripRect.height() / 2f;
        float currentWidth = stripRect.width() * stripProgress;
        float currentHeight = stripRect.height() * stripProgress;
        float drawX = centerX - currentWidth / 2f;
        float drawY = centerY - currentHeight / 2f;

        float bgAlpha = alpha * 0.92f;
        Rect bgRect = new Rect(drawX, drawY, currentWidth, currentHeight);

        int slots = TEXTURE_STRIP_SLOTS;
        float gap = 10f;
        float fullSlotHeight = (stripRect.height() - gap * (slots - 1)) / slots;

        stage.withLayer(cryotheatre.core.EditorUiRenderer.UiLayer.TOOLTIPS, () -> {
            stage.fillRoundRect(bgRect, 8f, stage.t, Stage.BG, bgAlpha);
            stage.drawRoundRect(bgRect, 8f, 2f, stage.t, Stage.BORDER, alpha);

            if (stripContentAlpha <= 0.03f) return;

            GpuTexture[] textures = {
                    part.texture(), part.normalMap(), part.roughnessTexture(), part.metallicTexture()
            };
            String[] labels = { "DIFFUSE", "NORMAL", "ROUGH", "METAL" };

            for (int i = 0; i < slots; i++) {
                float fullSlotY = centerY - stripRect.height() / 2f + i * (fullSlotHeight + gap);
                float slotCenterY = fullSlotY + fullSlotHeight / 2f;
                float slotHeight = fullSlotHeight * stripProgress;
                float slotY = centerY + (slotCenterY - centerY) * stripProgress - slotHeight / 2f;

                if (slotHeight < 2f) continue;

                Rect slotRect = new Rect(drawX + 6f, slotY, currentWidth - 12f, slotHeight);
                float a = stripContentAlpha * alpha;

                stage.fillRoundRect(slotRect, 5f, stage.t, Stage.BG, 0.95f * a);
                stage.drawRoundRect(slotRect, 5f, 1.5f, stage.t, Stage.BORDER, a);

                GpuTexture tex = textures[i];
                if (tex != null) {
                    float pad = 5f;
                    stage.drawImage(tex, slotRect.x() + pad, slotRect.y() + pad,
                            slotRect.width() - pad * 2f, slotRect.height() - pad * 2f, a);

                    String resLabel = textureResolutionLabel(tex);
                    if (resLabel != null && slotHeight > 24f) {
                        stage.addText(resLabel, slotRect.x() + slotRect.width() - resLabel.length() * 5.6f - 5f,
                                slotRect.y() + slotRect.height() - 13f,
                                1f, 1f, 1f, 0.9f * a, 0.44f);
                    }
                } else {
                    stage.fillRoundRect(slotRect.x() + 2f, slotRect.y() + 2f, slotRect.width() - 4f, slotRect.height() - 4f, 3f,
                            0.18f, 0.18f, 0.18f, 0.9f * a);
                    stage.addTextCentered("NULL", slotRect.x(), slotRect.width(), slotRect.y() + slotRect.height() / 2f - 4f,
                            0.6f, 0.6f, 0.6f, a, 0.5f);
                }

                if (slotHeight > 18f) {
                    stage.addText(labels[i], slotRect.x() + 4f, slotRect.y() + 4f,
                            stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.85f * a, 0.44f);
                }
            }
        });
    }

    private Rect computeStripRect(Rect panel) {
        float stripHeight = panel.height() * TEXTURE_STRIP_HEIGHT_FRACTION - TEXTURE_STRIP_VERTICAL_MARGIN * 2f;
        float stripX = panel.x() + panel.width() + 10f;
        float stripY = panel.y() + (panel.height() - panel.height() * TEXTURE_STRIP_HEIGHT_FRACTION) / 2f + TEXTURE_STRIP_VERTICAL_MARGIN;
        return new Rect(stripX, stripY, TEXTURE_STRIP_WIDTH, stripHeight);
    }

    private String textureResolutionLabel(GpuTexture tex) {
        if (tex instanceof cryotheatre.vulkan.Texture t) {
            return t.uploadedWidth() + "x" + t.uploadedHeight();
        }
        return null;
    }

    private void handlePreviewInteraction(Rect previewRect) {
        boolean overPreview = stage.inside(previewRect, input.mouseHovered);

        if (overPreview) {
            double scrollDelta = input.consumeScrollY();
            if (scrollDelta != 0) {
                stage.engine.renderer.zoomAssetPreview((float) scrollDelta);
            }
        }

        if (overPreview && input.LEFT_CLICK) {
            if (!userDraggingPreview) {
                userDraggingPreview = true;
                lastDragX = input.mouseHovered[0];
                lastDragY = input.mouseHovered[1];
            } else {
                double dx = input.mouseHovered[0] - lastDragX;
                double dy = input.mouseHovered[1] - lastDragY;
                lastDragX = input.mouseHovered[0];
                lastDragY = input.mouseHovered[1];
                stage.engine.renderer.orbitAssetPreview((float) dx, (float) dy);
            }
        } else {
            userDraggingPreview = false;
        }
    }

    private void drawHighlightMarker(Wardrobe.Actor actor, Rect previewRect, float alpha) {
        Wardrobe.Actor.MaterialGroup match = actor.materialGroups().stream()
                .filter(g -> g.key().equals(selectedMaterialKey))
                .findFirst().orElse(null);
        if (match == null || match.localAnchor() == null) return;

        Renderer.ThumbnailCameraInfo camInfo = stage.engine.renderer.thumbnailCameraInfo(openShortId);
        if (camInfo == null) return;

        Vector3f worldAnchor = actor.transform().toMatrix().transformPosition(new Vector3f(match.localAnchor()));
        Vector4f clip = new Vector4f(worldAnchor.x, worldAnchor.y, worldAnchor.z, 1f);
        new Matrix4f(camInfo.proj()).mul(camInfo.view()).transform(clip);
        if (clip.w <= 0.0001f) return;

        float ndcX = clip.x / clip.w;
        float ndcY = clip.y / clip.w;
        float anchorX = previewRect.x() + (ndcX * 0.5f + 0.5f) * previewRect.width();
        float anchorY = previewRect.y() + (1f - (ndcY * 0.5f + 0.5f)) * previewRect.height();

        float clampedAnchorX = stage.clamp(anchorX, previewRect.x(), previewRect.x() + previewRect.width());
        float clampedAnchorY = stage.clamp(anchorY, previewRect.y(), previewRect.y() + previewRect.height());

        float armLength = 45f;
        float homeAngle = (float) Math.toRadians(-45);
        float circleX = clampedAnchorX + (float) Math.cos(homeAngle) * armLength;
        float circleY = clampedAnchorY + (float) Math.sin(homeAngle) * armLength;

        circleX = stage.clamp(circleX, previewRect.x() + 12f, previewRect.x() + previewRect.width() - 12f);
        circleY = stage.clamp(circleY, previewRect.y() + 12f, previewRect.y() + previewRect.height() - 12f);

        float anchorDotRadius = 3f;
        stage.fillRoundRect(clampedAnchorX - anchorDotRadius, clampedAnchorY - anchorDotRadius,
                anchorDotRadius * 2f, anchorDotRadius * 2f, anchorDotRadius,
                stage.t, Stage.TEXT, alpha);

        stage.drawLine(clampedAnchorX, clampedAnchorY, circleX, circleY, 1.5f,
                stage.t[Stage.BORDER], stage.t[Stage.BORDER + 1], stage.t[Stage.BORDER + 2], 0.85f * alpha);

        float dotRadius = 9f;
        stage.fillRoundRect(circleX - dotRadius, circleY - dotRadius, dotRadius * 2f, dotRadius * 2f, dotRadius,
                stage.t, Stage.ACCENT, alpha);
        stage.drawRoundRect(circleX - dotRadius, circleY - dotRadius, dotRadius * 2f, dotRadius * 2f, dotRadius, 1.5f,
                stage.t, Stage.TEXT, alpha);
    }

    private void drawMetaLine(String label, String value, Rect panel, float y, float alpha) {
        stage.addText(label + " " + value, panel.x() + 8f, y,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.6f * alpha, 0.5f);
    }

    private boolean drawStateButton(Rect panel, float y, float alpha, boolean clickedNow, String label) {
        float btnH = 26f;
        Rect btn = new Rect(panel.x() + 8f, y, panel.width() - 16f, btnH);
        boolean hovered = stage.inside(btn, input.mouseHovered);
        stage.fillRoundRect(btn, 5f, stage.t, Stage.ACCENT, (hovered ? 0.9f : 0.6f) * alpha);
        stage.drawRoundRect(btn, 5f, 1.5f, stage.t, Stage.BORDER, alpha);
        stage.addTextCentered(label, btn.x(), btn.width(), btn.y() + btnH / 2f - 4f,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], alpha, 0.62f);
        return clickedNow && hovered;
    }

    private String shortMaterialName(String materialKey) {
        String name = materialKey;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) name = name.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return name.isEmpty() ? materialKey : name;
    }

    private String truncatePath(String path, int maxChars) {
        if (path.length() <= maxChars) return path;
        return "..." + path.substring(path.length() - maxChars + 3);
    }

    private float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}