package cryotheatre.audience.panels;

import cryotheatre.audience.Stage;
import cryotheatre.audience.Wardrobe;
import cryotheatre.core.InputHandler;
import cryotheatre.core.Rect;
import cryotheatre.vulkan.GpuTexture;

import java.util.ArrayList;
import java.util.List;

public class ParticlesPanel {

    Stage stage;
    InputHandler input;

    private static final float LIST_WIDTH_RATIO = 1f / 8f;
    private static final float TOOLBAR_H = 30f;
    private static final float ROW_HEIGHT = 28f;
    private static final float LABEL_PAD = 10f;
    private static final float ADD_BTN_SIZE = 24f;

    private static final float DETAILS_PANEL_WIDTH = 190f;
    private static final float DETAILS_SQUARE_SIZE = 180f;
    private static final float DETAILS_MARGIN = 12f;

    private boolean detailsClickWasDown = false;
    private float listScroll = 0f;
    private int selectedIndex = -1;
    private boolean listClickWasDown = false;

    private final List<ParticleType> particles = new ArrayList<>();

    // draggable bottom "SETTINGS" panel — kept for future use, not currently wired to bake controls
    private float dragX = -1, dragY = -1;
    private boolean dragging = false;
    private float dragOffY;
    private boolean panelClickWasDown = false;

    // asset-picker overlay (triggered by clicking the blank baked-preview square)
    private boolean pickerOpen = false;
    private boolean pickerClickWasDown = false;
    private final EditorUiRendererScrollGridHolder<Wardrobe.AssetMetadata> pickerGrid;

    private boolean viewportDragActive = false;
    private boolean viewportPanMode = false;
    private double viewportLastMouseX = 0, viewportLastMouseY = 0;

    public ParticlesPanel(Stage stage) {
        this.stage = stage;
        this.input = stage.input;
        this.pickerGrid = new EditorUiRendererScrollGridHolder<>(stage);
    }

    /** Called by AssetBrowser's "Open in Particle" context menu item. Creates a new particle
     *  entry pre-assigned to the given source actor and selects it. A given actor may back
     *  multiple ParticleTypes, so this never checks for an existing entry — always creates new. */
    public void createParticleFromAsset(String shortId) {
        ParticleType pt = new ParticleType(defaultNameFor(shortId));
        pt.sourceActorShortId = shortId;
        particles.add(pt);
        selectedIndex = particles.size() - 1;
        stage.engine.renderer.bakeStageSpawnActor(shortId);
    }

    private String defaultNameFor(String shortId) {
        Wardrobe.AssetMetadata meta = stage.engine.wardrobe.catalogEntry(shortId);
        return meta != null ? meta.name() : shortId;
    }

    public void drawBackground() {
        float ww = engine().window.getWidth();
        float wh = engine().window.getHeight();
        float topY = TOOLBAR_H + 2f;
        float contentH = wh - topY;
        float listW = ww * LIST_WIDTH_RATIO;

        float bgR = stage.t[Stage.BG];
        float bgG = stage.t[Stage.BG + 1];
        float bgB = stage.t[Stage.BG + 2];

        stage.fillRoundRectSolid(0,0, ww, wh, 0, bgR, bgG, bgB, 0.5f);

        stage.fillRoundRectSolid(0, topY, listW, contentH, 0f,
                bgR * 0.85f, bgG * 0.85f, bgB * 0.85f, 0.32f);
    }

    public void drawContent() {
        float ww = engine().window.getWidth();
        float wh = engine().window.getHeight();
        float topY = TOOLBAR_H + 2f;
        float contentH = wh - topY;
        float listW = ww * LIST_WIDTH_RATIO;

        drawParticleList(0, topY + 10f, listW, contentH - 12f);

        ParticleType selected = (selectedIndex >= 0 && selectedIndex < particles.size())
                ? particles.get(selectedIndex) : null;

        if (selected != null) {
            float vpX = listW + 1f;
            float vpY = topY;
            float vpW = ww - vpX - DETAILS_PANEL_WIDTH - 1f;
            float vpH = contentH;

            drawViewport(vpX, vpY, vpW, vpH, selected);
            drawBottomSettingsPanel(vpX, vpY, vpW, vpH);

            float detailsX = vpX + vpW + 1f;
            drawDetailsPanel(detailsX, vpY, DETAILS_PANEL_WIDTH, vpH, selected);
        }

        if (pickerOpen) {
            drawAssetPickerOverlay();
        }
    }

    // --- PARTICLE LIST (left column) ---

    private void drawParticleList(float x, float y, float w, float h) {
        float textR = stage.t[Stage.TEXT];
        float textG = stage.t[Stage.TEXT + 1];
        float textB = stage.t[Stage.TEXT + 2];
        float accentR = stage.t[Stage.ACCENT];
        float accentG = stage.t[Stage.ACCENT + 1];
        float accentB = stage.t[Stage.ACCENT + 2];

        stage.fillRoundRectSolid(w, y-12, 2f, h+16, 0f,
                stage.t[Stage.BORDER], stage.t[Stage.BORDER + 1], stage.t[Stage.BORDER + 2], 0.6f);

        float scrollWheel = (float) input.consumeScrollY();
        if (scrollWheel != 0f && input.mouseHovered != null) {
            double mx = input.mouseHovered[0];
            double my = input.mouseHovered[1];
            if (mx >= x && mx <= x + w && my >= y && my <= y + h) {
                float totalH = particles.size() * ROW_HEIGHT + ADD_BTN_SIZE + 8f;
                float maxScroll = Math.max(0f, totalH - h);
                listScroll = clamp(listScroll - scrollWheel * 20f, 0f, maxScroll);
            }
        }

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !listClickWasDown;
        listClickWasDown = mouseDown;

        for (int i = 0; i < particles.size(); i++) {
            float rowY = y + i * ROW_HEIGHT - listScroll;
            if (rowY + ROW_HEIGHT < y || rowY > y + h) continue;

            boolean selected = (i == selectedIndex);
            boolean hovered = false;
            if (input.mouseHovered != null) {
                double mx = input.mouseHovered[0];
                double my = input.mouseHovered[1];
                hovered = mx >= x && mx <= x + w && my >= rowY && my <= rowY + ROW_HEIGHT;
            }

            if (selected) {
                stage.fillRoundRectSolid(x + 2f, rowY, w - 4f, ROW_HEIGHT, 4f,
                        accentR, accentG, accentB, 0.2f);
            } else if (hovered) {
                stage.fillRoundRectSolid(x + 2f, rowY, w - 4f, ROW_HEIGHT, 4f,
                        textR, textG, textB, 0.08f);
            }

            float labelAlpha = selected ? 0.95f : (hovered ? 0.85f : 0.65f);
            stage.addText(particles.get(i).displayName, x + LABEL_PAD, rowY + 8f,
                    textR, textG, textB, labelAlpha, 0.5f);

            if (clickedNow && hovered) {
                selectedIndex = i;
                ParticleType pt = particles.get(i);
                if (pt.hasSourceActor()) {
                    stage.engine.renderer.bakeStageSpawnActor(pt.sourceActorShortId);
                }
            }
        }

        float addBtnY = y + particles.size() * ROW_HEIGHT + 4f - listScroll;
        if (addBtnY + ADD_BTN_SIZE >= y && addBtnY <= y + h) {
            Rect addBtn = new Rect(x + (w - ADD_BTN_SIZE) / 2f, addBtnY, ADD_BTN_SIZE, ADD_BTN_SIZE);
            boolean addHovered = stage.inside(addBtn, input.mouseHovered);

            stage.fillRoundRect(addBtn, 5f, stage.t, Stage.BG, addHovered ? 0.5f : 0.3f);
            stage.drawRoundRect(addBtn, 5f, 1.5f, stage.t, Stage.ACCENT, addHovered ? 0.9f : 0.5f);
            stage.addTextCentered("+", addBtn.x(), ADD_BTN_SIZE, addBtnY + 5f,
                    stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2],
                    addHovered ? 1f : 0.7f, 0.55f);

            if (clickedNow && addHovered) {
                particles.add(new ParticleType("Untitled " + particles.size()));
                selectedIndex = particles.size() - 1;
            }
        }
    }

    // --- MIDDLE VIEWPORT (bake stage capture of source actor) ---

    private void drawViewport(float x, float y, float w, float h, ParticleType particle) {
        if (!particle.hasSourceActor()) {
            stage.addText("PREVIEW", x + 8f, y + 6f,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.5f, 0.5f);
            return;
        }

        GpuTexture preview = stage.engine.renderer.bakeStageTexture();
        if (preview != null) {
            stage.drawImage(preview, x, y, w, h, 1f);
        }

        stage.addText("PREVIEW", x + 8f, y + 6f,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.5f, 0.5f);

        handleViewportOrbitInput(x, y, w, h);
    }

    // --- VIEWPORT ORBIT/PAN/ZOOM INPUT ---

    private void handleViewportOrbitInput(float x, float y, float w, float h) {
        Rect viewportRect = new Rect(x, y, w, h);
        boolean hovered = stage.inside(viewportRect, input.mouseHovered);

        // Only steal scroll if the drag/orbit is actually relevant right now — and consume it
        // ourselves rather than relying on updateLens() to have already drained it (or vice versa).
        // Stage.updateLens() zeroes scroll whenever overUI/anyModalOpen is true, but it does NOT
        // know about the particles tab's viewport rect, so on this tab it will still try to consume
        // scroll for camera speed. We only want ONE consumer per frame — see note below.
        if (hovered) {
            double scroll = input.consumeScrollY();
            if (scroll != 0.0) {
                stage.engine.renderer.zoomBakeStage((float) scroll);
            }
        }

        boolean middleDown = input.MIDDLE_CLICK;

        // Self-healing: if we're not hovered AND not currently the ones who started this drag
        // (e.g. tab was switched away mid-drag), don't let the flag survive — but also don't
        // clear it just because hover was momentarily lost while still dragging.
        if (viewportDragActive && !middleDown) {
            viewportDragActive = false;
            return;
        }

        if (!viewportDragActive) {
            if (middleDown && hovered) {
                viewportDragActive = true;
                viewportPanMode = input.LEFT_SHIFT;
                if (input.mouseHovered != null) {
                    viewportLastMouseX = input.mouseHovered[0];
                    viewportLastMouseY = input.mouseHovered[1];
                }
            }
            return;
        }

        if (input.mouseHovered == null) return;
        double mx = input.mouseHovered[0];
        double my = input.mouseHovered[1];
        float dx = (float) (mx - viewportLastMouseX);
        float dy = (float) (my - viewportLastMouseY);
        viewportLastMouseX = mx;
        viewportLastMouseY = my;

        if (viewportPanMode) {
            stage.engine.renderer.panBakeStage(dx, dy);
        } else {
            stage.engine.renderer.orbitBakeStage(dx, dy);
        }
    }

    // --- BOTTOM "SETTINGS" PANEL (kept from earlier work, not yet wired to bake controls) ---

    private void drawBottomSettingsPanel(float vpX, float vpY, float vpW, float vpH) {
        float panelH = vpH * 0.25f;
        float grabZoneH = 10f;

        if (dragY < 0) {
            dragY = vpY + vpH - panelH;
        }
        float thisDragX = vpX;

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !panelClickWasDown;

        if (input.mouseHovered != null && clickedNow) {
            Rect grabZone = new Rect(thisDragX, dragY, vpW, grabZoneH);
            if (stage.inside(grabZone, input.mouseHovered)) {
                dragging = true;
                dragOffY = (float) input.mouseHovered[1] - dragY;
            }
        }
        if (dragging) {
            if (mouseDown && input.mouseHovered != null) {
                dragY = (float) input.mouseHovered[1] - dragOffY;
            } else {
                dragging = false;
            }
        }

        dragY = Math.max(vpY, Math.min(dragY, vpY + vpH - panelH));
        panelH = (vpY + vpH) - dragY;

        Rect panel = new Rect(thisDragX, dragY, vpW, panelH);
        stage.fillRoundRectSolid(thisDragX, dragY, vpW, panelH, 0f,
                stage.t[Stage.BG], stage.t[Stage.BG + 1], stage.t[Stage.BG + 2], 0.3f);
        stage.fillRoundRectSolid(thisDragX, dragY, vpW, 2f, 0f,
                stage.t[Stage.BORDER], stage.t[Stage.BORDER + 1], stage.t[Stage.BORDER + 2], 0.6f);

        stage.addText("SETTINGS", thisDragX + 8f, dragY + 6f,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.5f, 0.5f);

        if (input.mouseHovered != null && stage.inside(panel, input.mouseHovered)) {
            float beadW = 30f;
            float beadH = 3f;
            float beadX = thisDragX + (vpW - beadW) / 2f;
            float beadY = dragY + 1f;
            stage.fillRoundRectSolid(beadX, beadY, beadW, beadH, 1.5f, 1f, 1f, 1f, 0.7f);
        }

        panelClickWasDown = mouseDown;
    }

    // --- RIGHT DETAILS / BAKE PANEL ---

    private void drawDetailsPanel(float x, float y, float w, float h, ParticleType particle) {
        float bgR = stage.t[Stage.BG];
        float bgG = stage.t[Stage.BG + 1];
        float bgB = stage.t[Stage.BG + 2];
        stage.fillRoundRectSolid(x, y, w, h, 0f, bgR * 0.7f, bgG * 0.7f, bgB * 0.7f, 0.35f);

        stage.fillRoundRectSolid(x, y-4, 2f, h, 0f,
                stage.t[Stage.BORDER], stage.t[Stage.BORDER + 1], stage.t[Stage.BORDER + 2], 0.6f);

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !detailsClickWasDown;
        detailsClickWasDown = mouseDown;

        float squareX = x + (w - DETAILS_SQUARE_SIZE) / 2f;
        float squareY = y + DETAILS_MARGIN;
        Rect square = new Rect(squareX, squareY, DETAILS_SQUARE_SIZE, DETAILS_SQUARE_SIZE);

        boolean hovered = stage.inside(square, input.mouseHovered);
        stage.fillRoundRect(square, 6f, stage.t, Stage.BG, hovered ? 0.5f : 0.3f);
        stage.drawRoundRect(square, 6f, 1.5f, stage.t, Stage.BORDER, hovered ? 0.9f : 0.6f);

        if (particle.isBaked()) {
            float pad = 4f;
            stage.drawImage(particle.atlasTexture, squareX + pad, squareY + pad,
                    DETAILS_SQUARE_SIZE - pad * 2f, DETAILS_SQUARE_SIZE - pad * 2f, 1f);
        } else {
            stage.addTextCentered(particle.hasSourceActor() ? "NOT BAKED" : "CLICK TO\nPICK ACTOR",
                    squareX, DETAILS_SQUARE_SIZE, squareY + DETAILS_SQUARE_SIZE / 2f - 8f,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.5f, 0.5f);
        }

        if (clickedNow && hovered && !particle.hasSourceActor()) {
            openAssetPicker();
        }

        float fieldsY = squareY + DETAILS_SQUARE_SIZE + 16f;

        if (particle.hasSourceActor()) {
            stage.addText("Source: " + defaultNameFor(particle.sourceActorShortId),
                    x + 10f, fieldsY, stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.7f, 0.5f);
            fieldsY += 20f;
        }

        fieldsY = drawBakeStepper("Angles", particle.angleCount, 1, 32, x, w, fieldsY, clickedNow,
                inc -> particle.angleCount = inc
                        ? Math.min(32, particle.angleCount * 2)
                        : Math.max(1, particle.angleCount / 2));
        fieldsY = drawBakeStepper("Resolution", particle.bakeResolution, 16, 1024, x, w, fieldsY, clickedNow,
                inc -> particle.bakeResolution = inc
                        ? Math.min(1024, particle.bakeResolution * 2)
                        : Math.max(16, particle.bakeResolution / 2));

        fieldsY += 8f;
        boolean bakeReady = particle.hasSourceActor();
        Rect bakeBtn = new Rect(x + 10f, fieldsY, w - 20f, 28f);
        boolean bakeHovered = bakeReady && stage.inside(bakeBtn, input.mouseHovered);
        stage.fillRoundRect(bakeBtn, 5f, stage.t, Stage.ACCENT, bakeReady ? (bakeHovered ? 0.95f : 0.7f) : 0.25f);
        stage.drawRoundRect(bakeBtn, 5f, 1.5f, stage.t, Stage.BORDER, bakeReady ? 1f : 0.4f);
        stage.addTextCentered("Bake", bakeBtn.x(), bakeBtn.width(), bakeBtn.y() + 8f,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], bakeReady ? 1f : 0.4f, 0.6f);

        if (bakeReady && clickedNow && bakeHovered) {
            runBake(particle);
        }
    }

    private float drawBakeStepper(String label, int value, int min, int max,
                                  float panelX, float panelW, float y, boolean clickedNow,
                                  java.util.function.Consumer<Boolean> onStep) {
        stage.addText(label, panelX + 10f, y, stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.85f, 0.55f);
        float stepperW = 90f;
        float stepperX = panelX + panelW - stepperW - 10f;
        float h = 16f;
        float halfW = (stepperW - 4f) / 2f;
        Rect minusBtn = new Rect(stepperX, y - 2f, halfW, h + 4f);
        Rect plusBtn = new Rect(stepperX + halfW + 4f, y - 2f, halfW, h + 4f);
        boolean minusHov = stage.inside(minusBtn, input.mouseHovered);
        boolean plusHov = stage.inside(plusBtn, input.mouseHovered);

        stage.fillRoundRectSolid(minusBtn.x(), minusBtn.y(), minusBtn.width(), minusBtn.height(), 4f,
                stage.t[Stage.HOVER], stage.t[Stage.HOVER + 1], stage.t[Stage.HOVER + 2], minusHov ? 0.7f : 0.4f);
        stage.fillRoundRectSolid(plusBtn.x(), plusBtn.y(), plusBtn.width(), plusBtn.height(), 4f,
                stage.t[Stage.HOVER], stage.t[Stage.HOVER + 1], stage.t[Stage.HOVER + 2], plusHov ? 0.7f : 0.4f);
        stage.addTextCentered("-", minusBtn.x(), minusBtn.width(), y + 1f, stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 1f, 0.55f);
        stage.addTextCentered("+", plusBtn.x(), plusBtn.width(), y + 1f, stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 1f, 0.55f);
        stage.addTextCentered(String.valueOf(value), stepperX, stepperW, y + 1f,
                stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2], 0.95f, 0.55f);

        if (clickedNow) {
            if (minusHov) onStep.accept(false);
            if (plusHov) onStep.accept(true);
        }

        return y + h + 10f;
    }

    private int nearestPowerOfTwo(int v) {
        v = Math.max(1, v);
        int p = 1;
        while (p < v) p <<= 1;
        return p;
    }

    private void runBake(ParticleType particle) {
        // Bake pipeline itself is a separate task — this just marks intent for now.
        System.out.println("[particles] bake requested for '" + particle.displayName
                + "' angles=" + particle.angleCount + " res=" + particle.bakeResolution);
    }

    // --- ASSET PICKER OVERLAY (blank baked-preview square -> choose source actor) ---

    private void openAssetPicker() {
        pickerOpen = true;
        pickerClickWasDown = input.LEFT_CLICK;
        pickerGrid.grid.resetScroll();
    }

    private void drawAssetPickerOverlay() {
        if (input.ESC) {
            pickerOpen = false;
            return;
        }

        float ww = engine().window.getWidth();
        float wh = engine().window.getHeight();
        float dialogW = Math.min(520f, ww * 0.6f);
        float dialogH = Math.min(420f, wh * 0.6f);
        float dx = (ww - dialogW) / 2f;
        float dy = (wh - dialogH) / 2f;
        Rect dialog = new Rect(dx, dy, dialogW, dialogH);

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !pickerClickWasDown;
        pickerClickWasDown = mouseDown;

        List<Wardrobe.AssetMetadata> candidates = new ArrayList<>();
        for (Wardrobe.AssetMetadata meta : stage.engine.wardrobe.catalog) {
            if (meta.type() != Wardrobe.AssetType.MODEL) continue;
            if (stage.engine.wardrobe.lifecycleOf(meta.shortId()) == Wardrobe.Lifecycle.UNLOADED) continue;
            candidates.add(meta);
        }

        stage.withLayer(cryotheatre.core.EditorUiRenderer.UiLayer.ALWAYS_ON_TOP, () -> {
            stage.fillRoundRect(0f, 0f, ww, wh, 0f, stage.t, Stage.BG, 0.45f);
            stage.fillRoundRect(dialog, 10f, stage.t, Stage.BG, 0.97f);
            stage.drawRoundRect(dialog, 10f, 2f, stage.t, Stage.BORDER, 1f);

            stage.addTextCentered("CHOOSE SOURCE ACTOR", dx, dialogW, dy + 14f,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 1f, 0.7f);

            Rect gridArea = new Rect(dx + 10f, dy + 40f, dialogW - 20f, dialogH - 60f);

            if (candidates.isEmpty()) {
                stage.addTextCentered("No loaded models found.", dx, dialogW, dy + dialogH / 2f - 6f,
                        stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.6f, 0.6f);
            } else {
                pickerGrid.grid.draw(gridArea, candidates, input.mouseHovered, input.consumeScrollY(),
                        stage.isConfirmOpen(), (meta, cellRect, squash, alpha, hovered) -> {
                            stage.fillRoundRect(cellRect, 6f, stage.t, Stage.BG, (hovered ? 0.5f : 0.3f) * alpha);
                            stage.drawRoundRect(cellRect, 6f, 1f, stage.t, hovered ? Stage.ACCENT : Stage.BORDER, alpha);

                            cryotheatre.vulkan.GpuTexture thumb = stage.engine.renderer.getOrQueueThumbnail(meta.shortId());
                            float iconSize = 40f * squash;
                            float iconX = cellRect.x() + (cellRect.width() - iconSize) / 2f;
                            float iconY = cellRect.y() + 6f * squash;
                            if (thumb != null) {
                                stage.drawImage(thumb, iconX, iconY, iconSize, iconSize, 0.95f * alpha);
                            } else {
                                stage.fillRoundRect(iconX, iconY, iconSize, iconSize, 4f, 0.55f, 0.35f, 0.85f, 0.85f * alpha);
                            }
                            if (alpha > 0.35f) {
                                String label = meta.name().length() > 10 ? meta.name().substring(0, 9) + "..." : meta.name();
                                stage.addText(label, cellRect.x() + 4f, cellRect.y() + cellRect.height() - 12f * squash,
                                        stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], alpha, 0.55f);
                            }

                            if (clickedNow && hovered) {
                                assignSourceActor(meta.shortId());
                            }
                        });
            }

            if (clickedNow && !stage.inside(dialog, input.mouseHovered)) {
                pickerOpen = false;
            }
        });
    }

    private void assignSourceActor(String shortId) {
        if (selectedIndex < 0 || selectedIndex >= particles.size()) {
            pickerOpen = false;
            return;
        }
        ParticleType pt = particles.get(selectedIndex);
        pt.sourceActorShortId = shortId;
        if (pt.displayName == null || pt.displayName.startsWith("Untitled")) {
            pt.displayName = defaultNameFor(shortId);
        }
        stage.engine.renderer.bakeStageSpawnActor(shortId);
        pickerOpen = false;
    }

    private cryotheatre.main.Iteration engine() { return stage.engine; }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Thin holder so ParticlesPanel can own a Stage-scoped inner-class grid without
     *  awkward generic-instantiation syntax at the field declaration site. */
    private static final class EditorUiRendererScrollGridHolder<T> {
        final cryotheatre.core.EditorUiRenderer.ScrollableCardGrid<T> grid;
        EditorUiRendererScrollGridHolder(Stage stage) {
            this.grid = stage.new ScrollableCardGrid<>();
        }
    }
}