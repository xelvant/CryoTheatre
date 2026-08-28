package cryotheatre.audience;

import cryotheatre.audience.panels.AssetBrowser;
import cryotheatre.audience.panels.AssetProperties;
import cryotheatre.audience.panels.FileBrowser;
import cryotheatre.audience.panels.GraphicsPanel;
import cryotheatre.audience.panels.Inspector;
import cryotheatre.audience.panels.ParticlesPanel;
import cryotheatre.audience.panels.Tabs;
import cryotheatre.audience.panels.TransformPanel;
import cryotheatre.core.*;
import cryotheatre.main.Iteration;
import cryotheatre.project.ProjectManager;
import cryotheatre.vulkan.FontAtlas;
import cryotheatre.vulkan.GpuTexture;
import cryotheatre.vulkan.Texture;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public class Stage extends EditorUiRenderer {

    // PANELS
    public final Tabs tabs;
    private final AssetBrowser assetBrowser;
    public final AssetProperties assetProperties;
    private final TransformPanel transformPanel;
    private final GraphicsPanel graphicsPanel;
    private final Inspector inspector;
    public final ParticlesPanel particlesPanel;
    private int optionsTab = 0;
    private boolean optionsClickWasDown = false;

    // FILE MENU / PROJECTS
    private final FileBrowser fileBrowser;
    private boolean fileMenuOpen = false;
    private boolean uiClickWasDown = false;

    // EXIT
    private GpuTexture exitIcon;
    private GpuTexture exitIconHovered;
    private boolean quitOpen = false;
    private boolean quitClickWasDown = false;

    public enum EditorMode {
        EDITOR,
        VIEWING
    }

    // THEMES
    public static final float[][] THEMES = {

            // PURPLE (default)
            { 0.12f, 0.10f, 0.22f,   // BG
                    0.48f, 0.42f, 0.78f,   // BORDER
                    0.82f, 0.78f, 0.96f,   // TEXT
                    0.62f, 0.30f, 0.94f,   // ACCENT
                    0.28f, 0.22f, 0.48f,   // HOVER
                    0.06f, 0.04f, 0.12f }, // SHADOW

            // MONOCHROME
            { 0.10f, 0.10f, 0.10f,   // BG
                    0.42f, 0.42f, 0.42f,   // BORDER
                    0.90f, 0.90f, 0.90f,   // TEXT
                    0.70f, 0.70f, 0.70f,   // ACCENT
                    0.22f, 0.22f, 0.22f,   // HOVER
                    0.04f, 0.04f, 0.04f }, // SHADOW

            // EMERALD
            { 0.06f, 0.16f, 0.12f,   // BG
                    0.20f, 0.72f, 0.48f,   // BORDER
                    0.74f, 0.96f, 0.82f,   // TEXT
                    0.10f, 0.90f, 0.52f,   // ACCENT
                    0.10f, 0.30f, 0.22f,   // HOVER
                    0.02f, 0.08f, 0.06f }, // SHADOW
    };
    public static final int BG = 0, BORDER = 3, TEXT = 6, ACCENT = 9, HOVER = 12, SHADOW = 15;
    public float[] t;
    public int currentTheme = 2;

    // PANELS / LAYOUT
    public Rect[] layout;

    public enum Panel {
        TOOLBAR(0, new Rect(0.0f, 0.0f, 1920.0f, 30.0f)),
        ASSETS(1, new Rect(0.0f, 34.0f, 180.0f, 500.0f)),
        INSPECTOR(2, new Rect(1580.0f, 34.0f, 340.0f, 200.0f)),
        OPTIONS(3, new Rect(1580.0f, 238.0f, 340.0f, 842.0f)),
        TERMINAL(4, new Rect(0.0f, 880.0f, 1576.0f, 200.0f)),
        TABS(5, new Rect(928.0f, 44.0f, 64.0f, 64.0f)),
        ASSET_VIEWER(6, new Rect(184.0f, 34.0f, 500.0f, 700.0f));

        public final int index;
        public final Rect rect;

        Panel(int index, Rect rect) {
            this.index = index;
            this.rect = rect;
        }
    }

    // MODE STATE
    public EditorMode editorMode = EditorMode.EDITOR;
    public boolean inputCaptured = false;
    private boolean kWasPressed;
    private boolean lWasPressed;
    private boolean rotateStartedOutsideUI = false;
    private boolean panStartedOutsideUI = false;
    public Renderer.ActorClick viewportPick = null;
    public Wardrobe.Roles selectedActor = null;
    private int pendingPickX = -1, pendingPickY = -1;
    private boolean pickPending = false;
    public SceneLight spotlightLocatorGizmoLight = null;
    public SceneCamera lastUsedCamera = null;
    public SceneCamera activeCamera = null;
    private boolean zeroWasDown = false;
    public final TransformGizmo transformGizmo = new TransformGizmo();

    // SCENE MARKERS (billboard circles for lights/probes)
    private static final float MARKER_RADIUS = 8f;

    // SHIFT+SPACE PRIMITIVES PALETTE
    private boolean paletteOpen = false;
    private boolean spaceWasPressed = false;
    private boolean paletteClickWasDown = false;

    // LIGHT COLOR PICKER (right-click a light's billboard)
    private SceneLight colorPickerLight = null;
    private float[] colorPickerOriginal = null;
    private boolean colorPickerWasDown = false;
    private boolean colorPickerHueDragging = false;
    private boolean colorPickerSatDragging = false;
    private float colorPickerHue = 0f;
    private float colorPickerSat = 1f;
    private float colorPickerVal = 1f;

    // LIGHT INTENSITY RING (drag a selected light's intensity ring)
    private SceneLight intensityScrubLight = null;
    private static final float INTENSITY_RING_BASE = 10f;
    private static final float INTENSITY_RING_SCALE = 6f;

    // SPOTLIGHT LOCATOR DRAG (drag a selected spotlight's locator ring)
    private SceneLight locatorDragLight = null;
    private Vector3f locatorDragStart = new Vector3f();
    private SceneLight locatorRadiusDragLight = null;
    private float locatorRadiusDragStartScreen = 0f;
    private float locatorRadiusDragStartWorld = 0f;
    private float[] locatorRadiusDragStartLoc = null;

    // CAMERA BODY DRAG (back side of camera frustum gizmo)
    private SceneCamera cameraBodyDrag = null;
    private Vector3f cameraBodyDragAnchor = new Vector3f();     // world-space anchor (frustum end) - fixed
    private Vector3f cameraBodyDragStartPos = new Vector3f();   // camera start position
    private float cameraBodyDragStartFov = 0f;
    private float cameraBodyDragStartYaw = 0f;
    private float cameraBodyDragStartPitch = 0f;
    private static final float CAM_GIZMO_SCALE = 0.5f;         // matches Renderer scale factor

    float scaleValue = 0f, scaleVelocity = 0f;

    // CONFIRM DIALOG
    private String confirmTitle = null;
    private String confirmMessage = null;
    private Runnable confirmAction = null;
    private boolean confirmClickWasDown = false;

    // PROMPT DIALOG
    private String promptTitle = null;
    private String promptMessage = null;
    private final StringBuilder promptBuffer = new StringBuilder();
    private Consumer<String> promptAction = null;
    private boolean promptClickWasDown = false;

    // PROJECT LIST DIALOG
    private boolean projectListOpen = false;
    private List<String> projectList = new ArrayList<>();
    private float projectListScroll = 0f;
    private boolean projectListClickWasDown = false;

    // TOOLS CONTEXT MENU (right-click an actor in the viewport)
    private boolean toolsMenuOpen = false;
    private Wardrobe.Actor toolsMenuActor = null;
    private float toolsMenuX = 0f;
    private float toolsMenuY = 0f;
    private boolean toolsMenuClickWasDown = false;

    // CLIPBOARD (Tools menu Copy / Cut / Paste)
    private String clipboardShortId = null;

    // TOOLS
    public Iteration engine;
    public InputHandler input;

    public Stage(Iteration engine) {
        super(engine);

        this.engine = engine;
        this.input = engine.input;

        tabs = new Tabs(this);
        assetBrowser = new AssetBrowser(this);
        assetProperties = new AssetProperties(this, assetBrowser);
        transformPanel = new TransformPanel(this);
        graphicsPanel = new GraphicsPanel(this);
        inspector = new Inspector(this);
        particlesPanel = new ParticlesPanel(this);
        fileBrowser = new FileBrowser(this);

        setFontAtlas(FontAtlas.bake(engine.vulkan, UiFont.vulkanDefault()));

        // Intercept OS window close (Alt+F4 etc.) so we can offer the save dialog.
        engine.window.onCloseRequest = this::requestQuit;
        exitIcon = new Texture(engine.vulkan, "/textures/ui/icons/exit.png");
        exitIconHovered = new Texture(engine.vulkan, "/textures/ui/icons/exit_hovered.png");
    }

    // UPDATE

    public void update(float deltaTime) {
        t = THEMES[currentTheme];
        this.deltaTime = deltaTime;
        updateModeKeys();

        setUiInput(input.mouseHovered, input.LEFT_CLICK);

        handleFileDrops();

        updatePaletteKey();
        syncSceneMarkerTransforms();
        handleIntensityScrub();
        handleLocatorDrag();
        handleLocatorRadiusDrag();
        handleCameraBodyDrag();

        boolean gizmoWasDragging = transformGizmo.dragging;
        transformGizmo.update(this); // gizmo owns handle clicks before viewport picking
        pickViewportActorOnClick();
        handleViewportRightClick(gizmoWasDragging);
        handleDeleteKey();

        if (editorMode == EditorMode.EDITOR) {
            if (!inputCaptured) {
                engine.window.setCursor(default_cursor);
            }
        }
    }

    /**
     * GPU-picks the actor under the cursor on a fresh left click in the viewport (EDITOR mode,
     * not over any panel, no modal open) and stores the resulting click data on {@code viewportPick},
     * updating the current selection. A click on empty space clears the selection.
     */
    private void pickViewportActorOnClick() {
        if (editorMode != EditorMode.EDITOR || anyModalOpen() || !input.consumeLeftClick()) {
            return;
        }
        if (insideAnyPanel(input.mouseHovered,
                Panel.TOOLBAR.rect, Panel.ASSETS.rect, Panel.INSPECTOR.rect,
                Panel.OPTIONS.rect, Panel.TERMINAL.rect)) {
            viewportPick = null;
            return;
        }
        if (input.mouseHovered == null || input.mouseHovered.length < 2) return;

        if (pickSceneMarker((float) input.mouseHovered[0], (float) input.mouseHovered[1])) {
            viewportPick = null;
            return;
        }

        // Defer the actual GPU readback — the G-buffer for THIS frame hasn't rendered yet.
        pendingPickX = (int) input.mouseHovered[0];
        pendingPickY = (int) input.mouseHovered[1];
        pickPending = true;
    }

    /** Resolves a click queued this frame by pickViewportActorOnClick(). Must be called
     *  after renderer.run() has submitted/fenced the frame that actually rendered the
     *  object-ID G-buffer, or the pick reads stale/in-flight GPU data. */
    public void resolvePendingPick() {
        if (!pickPending) return;
        pickPending = false;

        Renderer.ActorClick click = engine.renderer.captureClick(pendingPickX, pendingPickY);
        viewportPick = click;
        if (click != null && click.actor() != null) {
            setSelectedActor(click.actor());
            System.out.println("Viewport pick: " + click.actor().name() + " @ " + click.worldPoint());
        } else if (click == null) {
            setSelectedActor(null);
        }
    }

    public void setSelectedActor(Wardrobe.Roles roles) {
        if (selectedActor == roles) return;
        selectedActor = roles;
        if (roles instanceof SceneCamera cam) lastUsedCamera = cam;
        if (!(roles instanceof SceneLight light)
                || light.light().type != Light.Type.SPOTLIGHT
                || spotlightLocatorGizmoLight != light) {
            spotlightLocatorGizmoLight = null;
        }
        if (selectedActor != null) {
            System.out.println("Selected: " + selectedActor.kind() + " '" + selectedActor.name() + "'");
        }
    }

    private void targetSpotlightLocator(SceneLight light) {
        if (light == null || light.light().type != Light.Type.SPOTLIGHT) return;
        boolean changedSelection = selectedActor != light;
        setSelectedActor(light);
        spotlightLocatorGizmoLight = light;
        if (!changedSelection) {
            System.out.println("Selected: Spotlight locator '" + light.name() + "'");
        }
    }

    private void targetLightSource(SceneLight light) {
        spotlightLocatorGizmoLight = null;
        setSelectedActor(light);
    }

    // TOOLS CONTEXT MENU / DELETION -----------------------------------------------------------------------------------

    /**
     * Right-click in the viewport on an actor opens the Tools context menu (Copy/Cut/Paste/
     * Delete/Open in LightBulb). Right-clicking empty space or a panel just closes it.
     */
    private void handleViewportRightClick(boolean gizmoWasDragging) {
        if (gizmoWasDragging || editorMode != EditorMode.EDITOR || anyModalOpen()) return;
        if (insideAnyPanel(input.mouseHovered,
                Panel.TOOLBAR.rect, Panel.ASSETS.rect, Panel.INSPECTOR.rect,
                Panel.OPTIONS.rect, Panel.TERMINAL.rect)) {
            if (input.consumeRightClick()) toolsMenuOpen = false;
            return;
        }
        if (!input.consumeRightClick()) return;
        if (input.mouseHovered == null || input.mouseHovered.length < 2) return;

        // right-click a light billboard -> open its color picker
        SceneLight hitLight = sceneMarkerLightAt((float) input.mouseHovered[0], (float) input.mouseHovered[1]);
        if (hitLight != null) {
            toolsMenuOpen = false;
            openColorPicker(hitLight);
            return;
        }

        Renderer.ActorClick click = engine.renderer.captureClick(
                (int) input.mouseHovered[0], (int) input.mouseHovered[1]);
        if (click == null || click.actor() == null) {
            toolsMenuOpen = false;
            return;
        }
        setSelectedActor(click.actor());
        toolsMenuActor = click.actor();
        toolsMenuX = (float) input.mouseHovered[0];
        toolsMenuY = (float) input.mouseHovered[1];
        toolsMenuOpen = true;
        toolsMenuClickWasDown = input.LEFT_CLICK;
    }

    /** Delete key removes the selected actor instance (EDITOR mode, nothing modal, not typing in search). */
    private void handleDeleteKey() {
        if (editorMode != EditorMode.EDITOR || anyModalOpen() || selectedActor == null) return;
        if (transformGizmo.dragging) return;
        if (input.mouseHovered != null && insideAnyPanel(input.mouseHovered, Panel.ASSETS.rect)) return;
        if (assetBrowser.isSearchFocused()) return;
        if (!input.DELETE) return;
        deleteSelectedActorInstance();
    }

    private void deleteSelectedActorInstance() {
        if (selectedActor == null) return;
        if (selectedActor instanceof Wardrobe.Actor actor) {
            engine.wardrobe.deleteActorInstance(actor);
        } else if (selectedActor instanceof SceneLight light) {
            engine.wardrobe.deleteLight(light);
        } else if (selectedActor instanceof SceneProbe probe) {
            engine.wardrobe.deleteProbe(probe);
        } else if (selectedActor instanceof SceneCamera camera) {
            if (activeCamera == camera) { activeCamera = null; setEditorMode(EditorMode.EDITOR); }
            if (lastUsedCamera == camera) lastUsedCamera = null;
            engine.wardrobe.deleteCamera(camera);
        }
        setSelectedActor(null);
    }

    private void pasteClipboard() {
        if (clipboardShortId == null) return;
        org.joml.Vector3f pos = dropPosition();
        Wardrobe.Actor spawned = engine.wardrobe.spawnFromCatalog(
                clipboardShortId, new Transform().position(pos.x, pos.y, pos.z));
        if (spawned != null) setSelectedActor(spawned);
    }

    private void handleToolsMenuItem(String label) {
        Wardrobe.Actor actor = toolsMenuActor;
        if (actor == null) return;
        switch (label) {
            case "Copy" -> clipboardShortId = actor.shortId();
            case "Cut" -> {
                clipboardShortId = actor.shortId();
                deleteSelectedActorInstance();
            }
            case "Paste" -> pasteClipboard();
            case "Delete" -> deleteSelectedActorInstance();
            case "Open in LightBulb" -> tabs.setSelectedTabIndex(1);
        }
    }

    private void drawToolsMenu(boolean clickedNow) {
        if (!toolsMenuOpen || toolsMenuActor == null) return;
        if (!engine.wardrobe.isLive(toolsMenuActor)) {
            toolsMenuOpen = false;
            return;
        }
        if (input.ESC) {
            toolsMenuOpen = false;
            return;
        }

        String[] labels = { "Copy", "Cut", "Paste", "Delete", "Open in LightBulb" };
        boolean canPaste = clipboardShortId != null;
        float menuW = 190f;
        float itemH = 26f;
        float menuH = itemH * labels.length;
        float mx = clamp(toolsMenuX, 0f, engine.window.getWidth() - menuW);
        float my = clamp(toolsMenuY, 0f, engine.window.getHeight() - menuH);
        Rect menuRect = new Rect(mx, my, menuW, menuH);

        boolean mouseDown = input.LEFT_CLICK;
        boolean clicked = mouseDown && !toolsMenuClickWasDown;
        toolsMenuClickWasDown = mouseDown;

        withLayer(UiLayer.ALWAYS_ON_TOP, () -> {
            fillRoundRect(menuRect, 8f, t, BG, 0.97f);
            drawRoundRect(menuRect, 8f, 2f, t, BORDER, 1f);

            addText(toolsMenuActor.name(), mx + 10f, my + 6f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 0.7f, 0.55f);

            float y = my + 24f;
            for (String label : labels) {
                Rect item = new Rect(mx + 6f, y, menuW - 12f, itemH);
                boolean hovered = inside(item, input.mouseHovered);
                boolean disabled = label.equals("Paste") && !canPaste;
                if (hovered && !disabled) {
                    fillRoundRect(item, 4f, t, BG, 0.45f);
                    drawRoundRect(item, 4f, 2f, t, ACCENT, 1f);
                }
                addText(label, mx + 14f, y + 6f,
                        t[TEXT], t[TEXT + 1], t[TEXT + 2],
                        hovered && !disabled ? 1f : (disabled ? 0.35f : 0.8f), 0.62f);
                if (clicked && hovered && !disabled) {
                    toolsMenuOpen = false;
                    handleToolsMenuItem(label);
                    return;
                }
                y += itemH;
            }
        });

        if (clicked && !inside(menuRect, input.mouseHovered)) {
            toolsMenuOpen = false;
        }
    }

    // FILE DROP IMPORT ------------------------------------------------------------------------------------------------

    private void handleFileDrops() {
        java.util.List<java.nio.file.Path> drops = input.consumeDrops();
        if (drops.isEmpty()) return;
        importPaths(drops);
    }

    /** Routes file/folder/archive paths through the zip-aware import pipeline and spawns the results. */
    public void importPaths(java.util.Collection<java.nio.file.Path> paths) {
        if (paths == null || paths.isEmpty()) return;
        try {
            var imported = AssetImport.importFiles(engine.wardrobe, paths);
            for (AssetImport.ImportedAsset result : imported) {
                spawnImported(result);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void spawnImported(AssetImport.ImportedAsset result) {
        Wardrobe wardrobe = engine.wardrobe;
        org.joml.Vector3f pos = dropPosition();
        Wardrobe.Actor spawned = wardrobe.spawn(result.assetName(), result.modelPath(),
                new Transform().position(pos.x, pos.y, pos.z), true, true, false,
                this::updateCatalogCounts);
        if (spawned == null) {
            System.err.println("[import] failed to load " + result.modelPath());
            return;
        }
        wardrobe.catalog.add(new Wardrobe.AssetMetadata(
                spawned.shortId(), spawned.uuid(), result.assetName(), result.modelPath(),
                Wardrobe.AssetType.MODEL, spawned.triangleCount(), spawned.vertexCount(), true,
                result.sourceFolder() == null ? "" : result.sourceFolder().toString()));
        System.out.println("[import] spawned '" + result.assetName() + "' (" + spawned.shortId() + ") @ " + pos);
        setSelectedActor(spawned);
    }

    private void updateCatalogCounts(Wardrobe.Actor actor) {
        for (int i = 0; i < engine.wardrobe.catalog.size(); i++) {
            Wardrobe.AssetMetadata meta = engine.wardrobe.catalog.get(i);
            if (!actor.shortId().equals(meta.shortId())) continue;
            engine.wardrobe.catalog.set(i, new Wardrobe.AssetMetadata(
                    meta.shortId(), meta.uuid(), meta.name(), meta.path(), meta.type(),
                    actor.triangleCount(), actor.vertexCount(), true, meta.sourcePath()));
            return;
        }
    }

    private org.joml.Vector3f dropPosition() {
        if (input.mouseHovered != null) {
            org.joml.Vector3f pos = engine.renderer.raycastGroundPlane(input.mouseHovered[0], input.mouseHovered[1]);
            if (pos != null) return pos;
        }
        return new org.joml.Vector3f();
    }

    public void updateModeKeys() {
        boolean kPressed = input.K;
        boolean lPressed = input.L;

        if (kPressed && !kWasPressed) setEditorMode(EditorMode.EDITOR);
        if (lPressed && !lWasPressed) setEditorMode(EditorMode.VIEWING);

        kWasPressed = kPressed;
        lWasPressed = lPressed;
    }

    public void updateLens(float deltaTime) {
        if (inputCaptured) return;
        if (engine.lens != null) {
            boolean zeroDown = input.ZERO;
            if (zeroDown && !zeroWasDown) {
                java.util.List<SceneCamera> cams = engine.wardrobe.sceneCameras;
                if (activeCamera != null) {
                    // cycle to next camera, or exit if last
                    int idx = cams.indexOf(activeCamera);
                    if (idx >= 0 && idx + 1 < cams.size()) {
                        activeCamera = cams.get(idx + 1);
                        lastUsedCamera = activeCamera;
                        syncEditorLensToCamera(activeCamera);
                        setEditorMode(EditorMode.VIEWING);
                    } else {
                        activeCamera = null;
                        setEditorMode(EditorMode.EDITOR);
                    }
                } else if (selectedActor instanceof SceneCamera cam) {
                    activeCamera = cam;
                    lastUsedCamera = cam;
                    syncEditorLensToCamera(cam);
                    setEditorMode(EditorMode.VIEWING);
                } else if (lastUsedCamera != null && cams.contains(lastUsedCamera)) {
                    activeCamera = lastUsedCamera;
                    syncEditorLensToCamera(activeCamera);
                    setEditorMode(EditorMode.VIEWING);
                } else if (!cams.isEmpty()) {
                    activeCamera = cams.get(0);
                    lastUsedCamera = activeCamera;
                    syncEditorLensToCamera(activeCamera);
                    setEditorMode(EditorMode.VIEWING);
                }
            }
            zeroWasDown = zeroDown;
            boolean overUI = anyModalOpen() || insideAnyPanel(input.mouseHovered,
                    Panel.TOOLBAR.rect, Panel.ASSETS.rect, Panel.INSPECTOR.rect,
                    Panel.OPTIONS.rect, Panel.TERMINAL.rect)
                    || tabs.getSelectedTabIndex() == 1;

            boolean wantsRotate = input.MIDDLE_CLICK && !input.LEFT_SHIFT;
            boolean wantsPan = input.MIDDLE_CLICK && input.LEFT_SHIFT;

            if (!input.MIDDLE_CLICK) {
                rotateStartedOutsideUI = false;
                panStartedOutsideUI = false;
            } else {
                if (wantsRotate && !rotateStartedOutsideUI && !panStartedOutsideUI && !overUI) {
                    rotateStartedOutsideUI = true;
                }
                if (wantsPan && !rotateStartedOutsideUI && !panStartedOutsideUI && !overUI) {
                    panStartedOutsideUI = true;
                }
            }

            boolean rotate = wantsRotate && rotateStartedOutsideUI;
            boolean pan = wantsPan && panStartedOutsideUI;

            float scrollY = overUI ? 0f : (float) input.consumeScrollY();

            if (editorMode == EditorMode.VIEWING && activeCamera != null) {
                syncEditorLensToCamera(activeCamera);
                engine.lens.updateViewing(deltaTime, scrollY);
            } else {
                engine.lens.updateEditorNavigation(
                        rotate, pan,
                        new Rect(0, 0, engine.window.getWidth(), engine.window.getHeight()), scrollY);
            }
        }
    }

    // SCENE MARKERS (lights / reflection probes) ----------------------------------------------------------------------

    private static float dist(float ax, float ay, float bx, float by) {
        float dx = ax - bx, dy = ay - by;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    /** World -> window pixels (same convention as TransformGizmo.worldToScreen). Null when behind/off-screen. */
    private float[] worldToScreen(Vector3f world) {
        if (engine.lens == null) return null;
        org.joml.Matrix4f viewProj = new org.joml.Matrix4f(engine.lens.getProjectionMatrix())
                .mul(engine.lens.getViewMatrix());
        org.joml.Vector4f clip = new org.joml.Vector4f(world, 1f);
        viewProj.transform(clip);
        if (clip.w <= 1e-6f) return null;
        float nx = clip.x / clip.w;
        float ny = clip.y / clip.w;
        if (nx < -1.15f || nx > 1.15f || ny < -1.15f || ny > 1.15f) return null;
        float w = engine.window.getWidth();
        float h = engine.window.getHeight();
        return new float[] { (nx + 1f) * 0.5f * w, (1f - ny) * 0.5f * h };
    }

    /** Pushes each scene marker's Transform into its underlying light/probe so renders stay live. */
    private void syncSceneMarkerTransforms() {
        for (SceneLight sceneLight : engine.wardrobe.sceneLights) {
            Vector3f p = sceneLight.transform().position();
            sceneLight.light().position(p.x, p.y, p.z);
        }
        for (SceneProbe sceneProbe : engine.wardrobe.sceneProbes) {
            Vector3f p = sceneProbe.transform().position();
            if (sceneProbe.probe().x() != p.x || sceneProbe.probe().y() != p.y || sceneProbe.probe().z() != p.z) {
                sceneProbe.probe().setPosition(p.x, p.y, p.z);
            }
        }
        if (activeCamera != null) syncEditorLensToCamera(activeCamera);
    }

    private void syncEditorLensToCamera(SceneCamera camera) {
        if (camera == null) return;
        Vector3f p = camera.transform().position();
        Vector3f r = camera.transform().rotation();
        engine.lens.setPosition(p.x, p.y, p.z);
        engine.lens.setRotation((float) Math.toDegrees(r.y), (float) Math.toDegrees(r.x));
    }

    /** Camera-facing billboard circles for every light/probe, drawn before the panels. */
    private void drawSceneMarkers() {
        for (SceneLight light : engine.wardrobe.sceneLights) {
            if (light.light().type == Light.Type.SPOTLIGHT) {
                drawSpotlightGizmo(light);
            } else {
                drawPointLightMarker(light);
            }
        }
        for (SceneProbe probe : engine.wardrobe.sceneProbes) {
            float[] s = worldToScreen(probe.transform().position());
            if (s == null) continue;
            fillCircle(s[0], s[1], MARKER_RADIUS, 0.25f, 0.7f, 0.85f, 0.85f);
            drawRing(s[0], s[1], MARKER_RADIUS, 1.5f, t[BORDER], t[BORDER + 1], t[BORDER + 2], 0.9f);
            drawLine(s[0] - MARKER_RADIUS * 0.5f, s[1], s[0] + MARKER_RADIUS * 0.5f, s[1], 1.5f, 0.95f, 0.95f, 0.95f, 0.9f);
            drawLine(s[0], s[1] - MARKER_RADIUS * 0.5f, s[0], s[1] + MARKER_RADIUS * 0.5f, 1.5f, 0.95f, 0.95f, 0.95f, 0.9f);
            if (selectedActor == probe) {
                drawRing(s[0], s[1], MARKER_RADIUS + 4f, 2f, t[ACCENT], t[ACCENT + 1], t[ACCENT + 2], 1f);
            }
        }
        // Cameras are rendered as 3D frustum gizmos in the deferred pass (Renderer.drawCameraGizmos)
    }

    private void drawPointLightMarker(SceneLight light) {
        float[] s = worldToScreen(light.transform().position());
        if (s == null) return;
        Vector3f c = light.light().color();
        fillCircle(s[0], s[1], MARKER_RADIUS, c.x, c.y, c.z, 0.85f);
        drawRing(s[0], s[1], MARKER_RADIUS, 1.5f, t[BORDER], t[BORDER + 1], t[BORDER + 2], 0.9f);
        if (selectedActor == light) {
            drawRing(s[0], s[1], MARKER_RADIUS + 4f, 2f, t[ACCENT], t[ACCENT + 1], t[ACCENT + 2], 1f);
            float ir = intensityRingRadius(light);
            drawRing(s[0], s[1], ir, 1.5f, 0.95f, 0.8f, 0.35f, 0.75f);
            fillCircle(s[0], s[1] - ir, 3f, 0.95f, 0.8f, 0.35f, 1f);
        }
    }

    private void drawSpotlightGizmo(SceneLight light) {
        Light l = light.light();
        Vector3f c = l.color();

        // Source billboard (small filled circle)
        float[] sSrc = worldToScreen(l.position());
        if (sSrc == null) return;
        float srcR = MARKER_RADIUS;
        fillCircle(sSrc[0], sSrc[1], srcR, c.x, c.y, c.z, 0.85f);
        drawRing(sSrc[0], sSrc[1], srcR, 1.5f, t[BORDER], t[BORDER + 1], t[BORDER + 2], 0.9f);

        // Locator position
        float[] sLoc = worldToScreen(l.locatorPosition());
        if (sLoc != null) {
            // Inner: filled gizmo handle for locator position
            float innerR = MARKER_RADIUS;
            float innerAlpha = (selectedActor == light && !input.LEFT_CLICK) ? 0.9f : 0.65f;
            fillCircle(sLoc[0], sLoc[1], innerR, c.x, c.y, c.z, innerAlpha);
            drawRing(sLoc[0], sLoc[1], innerR, 1.2f, t[BORDER], t[BORDER + 1], t[BORDER + 2], 0.8f);

            // Outer: radius ring = locatorRadius in screen pixels
            float outerR = locatorRadiusScreenPx(l.locatorPosition(), l.locatorRadius());
            if (outerR > 2f) {
                drawRing(sLoc[0], sLoc[1], outerR, 1.5f, c.x, c.y, c.z, 0.7f);
            }

            // Tangent lines from source edge to outer ring edge
            float dx = sLoc[0] - sSrc[0];
            float dy = sLoc[1] - sSrc[1];
            float lineDist = (float) Math.sqrt(dx * dx + dy * dy);
            if (lineDist > 1f && outerR > 2f) {
                float nx = dx / lineDist;
                float ny = dy / lineDist;
                float px = -ny;
                float py = nx;
                drawLine(sSrc[0] + px * srcR, sSrc[1] + py * srcR,
                        sLoc[0] + px * outerR, sLoc[1] + py * outerR,
                        1.5f, c.x, c.y, c.z, 0.5f);
                drawLine(sSrc[0] - px * srcR, sSrc[1] - py * srcR,
                        sLoc[0] - px * outerR, sLoc[1] - py * outerR,
                        1.5f, c.x, c.y, c.z, 0.5f);
            }
        }

        if (selectedActor == light) {
            drawRing(sSrc[0], sSrc[1], srcR + 4f, 2f, t[ACCENT], t[ACCENT + 1], t[ACCENT + 2], 1f);
            float ir = intensityRingRadius(light);
            drawRing(sSrc[0], sSrc[1], ir, 1.5f, 0.95f, 0.8f, 0.35f, 0.75f);
            fillCircle(sSrc[0], sSrc[1] - ir, 3f, 0.95f, 0.8f, 0.35f, 1f);
        }
    }

    /** Converts a world-space radius at {@code worldCenter} to screen-space pixels. */
    private float locatorRadiusScreenPx(Vector3f worldCenter, float worldRadius) {
        // Project a point offset along the camera's right axis
        org.joml.Matrix4f view = engine.lens.getViewMatrix();
        // Camera right = first column of the view rotation (row 0)
        float rx = view.get(0, 0);
        float ry = view.get(1, 0);
        float rz = view.get(2, 0);
        float len = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (len < 1e-6f) return MARKER_RADIUS * 1.8f;
        rx /= len; ry /= len; rz /= len;
        float[] sCenter = worldToScreen(worldCenter);
        Vector3f offsetPt = new Vector3f(worldCenter.x + rx * worldRadius,
                worldCenter.y + ry * worldRadius,
                worldCenter.z + rz * worldRadius);
        float[] sOffset = worldToScreen(offsetPt);
        if (sCenter == null || sOffset == null) return MARKER_RADIUS * 1.8f;
        float dx = sOffset[0] - sCenter[0];
        float dy = sOffset[1] - sCenter[1];
        return Math.max(3f, (float) Math.sqrt(dx * dx + dy * dy));
    }

    private float intensityRingRadius(SceneLight light) {
        return INTENSITY_RING_BASE + (float) Math.sqrt(Math.max(0f, light.light().intensity())) * INTENSITY_RING_SCALE;
    }

    /** Left-click on a light/probe billboard selects it; returns true if a marker was hit. */
    private boolean pickSceneMarker(float mx, float my) {
        for (SceneLight light : engine.wardrobe.sceneLights) {
            if (light.light().type == Light.Type.SPOTLIGHT) {
                float[] sLoc = worldToScreen(light.light().locatorPosition());
                if (sLoc != null && dist(mx, my, sLoc[0], sLoc[1]) <= MARKER_RADIUS + 3f) {
                    targetSpotlightLocator(light);
                    return true;
                }
            }

            float[] s = worldToScreen(light.transform().position());
            if (s != null && dist(mx, my, s[0], s[1]) <= MARKER_RADIUS + 3f) {
                targetLightSource(light);
                return true;
            }
        }
        for (SceneProbe probe : engine.wardrobe.sceneProbes) {
            float[] s = worldToScreen(probe.transform().position());
            if (s != null && dist(mx, my, s[0], s[1]) <= MARKER_RADIUS + 3f) {
                setSelectedActor(probe);
                return true;
            }
        }
        for (SceneCamera camera : engine.wardrobe.sceneCameras) {
            float[] sBody = cameraBodyScreenPos(camera);
            if (sBody != null && dist(mx, my, sBody[0], sBody[1]) <= MARKER_RADIUS + 3f) {
                setSelectedActor(camera);
                startCameraBodyDrag(camera, mx, my);
                return true;
            }
            float[] sAnchor = cameraAnchorScreenPos(camera);
            if (sAnchor != null && dist(mx, my, sAnchor[0], sAnchor[1]) <= MARKER_RADIUS + 3f) {
                setSelectedActor(camera);
                return true;
            }
        }
        return false;
    }

    /** The light whose billboard is under the cursor, or null. */
    private SceneLight sceneMarkerLightAt(float mx, float my) {
        for (SceneLight light : engine.wardrobe.sceneLights) {
            float[] s = worldToScreen(light.transform().position());
            if (s != null && dist(mx, my, s[0], s[1]) <= MARKER_RADIUS + 3f) return light;
        }
        return null;
    }

    /** Drag a selected light's intensity ring to set its intensity (radius ~ sqrt(intensity)). */
    private void handleIntensityScrub() {
        boolean mouseDown = input.LEFT_CLICK;
        if (intensityScrubLight == null) {
            if (mouseDown && selectedActor instanceof SceneLight selected
                    && input.mouseHovered != null && input.mouseHovered.length >= 2) {
                float[] s = worldToScreen(selected.transform().position());
                if (s != null) {
                    float d = dist((float) input.mouseHovered[0], (float) input.mouseHovered[1], s[0], s[1]);
                    if (Math.abs(d - intensityRingRadius(selected)) <= 5f) {
                        intensityScrubLight = selected;
                    }
                }
            }
            return;
        }
        if (!mouseDown || input.mouseHovered == null || input.mouseHovered.length < 2) {
            intensityScrubLight = null;
            return;
        }
        float[] s = worldToScreen(intensityScrubLight.transform().position());
        if (s == null) { intensityScrubLight = null; return; }
        float d = dist((float) input.mouseHovered[0], (float) input.mouseHovered[1], s[0], s[1]);
        float intensity = (float) Math.pow(Math.max(0f, (d - INTENSITY_RING_BASE) / INTENSITY_RING_SCALE), 2f);
        intensityScrubLight.light().intensity(clamp(intensity, 0f, 500f));
    }

    /** Select a spotlight's inner locator handle so the transform gizmo can reposition the cone target. */
    private void handleLocatorDrag() {
        if (locatorRadiusDragLight != null || !input.LEFT_CLICKED) return;
        if (!(selectedActor instanceof SceneLight selected)
                || selected.light().type != Light.Type.SPOTLIGHT
                || input.mouseHovered == null
                || input.mouseHovered.length < 2) {
            return;
        }

        float[] sLoc = worldToScreen(selected.light().locatorPosition());
        if (sLoc == null) return;
        float d = dist((float) input.mouseHovered[0], (float) input.mouseHovered[1], sLoc[0], sLoc[1]);
        if (d <= MARKER_RADIUS + 3f) {
            targetSpotlightLocator(selected);
            input.consumeLeftClick();
        }
    }

    /** Drag a selected spotlight's outer radius ring to change the cone spread. */
    private void handleLocatorRadiusDrag() {
        boolean mouseDown = input.LEFT_CLICK;
        if (locatorRadiusDragLight == null) {
            if (locatorDragLight != null) return; // position drag owns the click
            if (mouseDown && selectedActor instanceof SceneLight selected
                    && selected.light().type == Light.Type.SPOTLIGHT
                    && input.mouseHovered != null && input.mouseHovered.length >= 2) {
                float[] sLoc = worldToScreen(selected.light().locatorPosition());
                if (sLoc != null) {
                    float outerR = locatorRadiusScreenPx(selected.light().locatorPosition(), selected.light().locatorRadius());
                    float d = dist((float) input.mouseHovered[0], (float) input.mouseHovered[1], sLoc[0], sLoc[1]);
                    if (outerR > 2f && Math.abs(d - outerR) <= 6f) {
                        locatorRadiusDragLight = selected;
                        locatorRadiusDragStartScreen = outerR;
                        locatorRadiusDragStartWorld = selected.light().locatorRadius();
                        locatorRadiusDragStartLoc = sLoc;
                        input.consumeLeftClick();
                    }
                }
            }
            return;
        }
        if (!mouseDown || input.mouseHovered == null || input.mouseHovered.length < 2) {
            locatorRadiusDragLight = null;
            return;
        }
        if (locatorRadiusDragStartLoc == null) { locatorRadiusDragLight = null; return; }
        float dx = (float) input.mouseHovered[0] - locatorRadiusDragStartLoc[0];
        float dy = (float) input.mouseHovered[1] - locatorRadiusDragStartLoc[1];
        float screenDist = (float) Math.sqrt(dx * dx + dy * dy);
        float scale = locatorRadiusDragStartWorld / Math.max(1f, locatorRadiusDragStartScreen);
        float newRadius = Math.max(0.1f, screenDist * scale);
        locatorRadiusDragLight.light().locatorRadius(newRadius);
    }

    // ── CAMERA BODY DRAG ──────────────────────────────────────────────────────────────────

    /** World-space position of the camera body box center (slightly in front of camera pos). */
    private float[] cameraBodyScreenPos(SceneCamera cam) {
        Vector3f pos = cam.transform().position();
        Vector3f fwd = cameraLocalForward(cam);
        Vector3f bodyWorld = new Vector3f(pos).add(new Vector3f(fwd).mul(-0.01f * CAM_GIZMO_SCALE));
        return worldToScreen(bodyWorld);
    }

    /** World-space position of the frustum end / anchor (far plane center). */
    private float[] cameraAnchorScreenPos(SceneCamera cam) {
        Vector3f pos = cam.transform().position();
        Vector3f fwd = cameraLocalForward(cam);
        Vector3f anchorWorld = new Vector3f(pos).add(new Vector3f(fwd).mul(-1.0f * CAM_GIZMO_SCALE));
        return worldToScreen(anchorWorld);
    }

    /** Forward direction derived from the camera's model-matrix rotation (Y * X * Z applied to -Z). */
    private Vector3f cameraLocalForward(SceneCamera cam) {
        Vector3f r = cam.transform().rotation();
        Matrix4f rot = new Matrix4f()
                .rotateY(r.y).rotateX(r.x).rotateZ(r.z);
        Vector4f negZ = new Vector4f(0, 0, -1, 0);
        rot.transform(negZ);
        return new Vector3f(negZ.x, negZ.y, negZ.z).normalize();
    }

    /** Begin a camera body drag: record anchor point and starting state. */
    private void startCameraBodyDrag(SceneCamera cam, float mx, float my) {
        cameraBodyDrag = cam;
        // anchor = frustum far-plane center in world space (stays fixed)
        Vector3f fwd = cameraLocalForward(cam);
        cameraBodyDragAnchor.set(cam.transform().position())
                .add(new Vector3f(fwd).mul(-1.0f * CAM_GIZMO_SCALE));
        cameraBodyDragStartPos.set(cam.transform().position());
        cameraBodyDragStartFov = cam.fovDegrees();
        cameraBodyDragStartYaw = cam.transform().rotation().y;
        cameraBodyDragStartPitch = cam.transform().rotation().x;
    }

    /**
     * Drags a camera's back side (body box):
     * - lateral mouse movement orbits the camera around the fixed anchor (changes yaw / pitch)
     * - forward / backward movement (along the anchor→body screen axis) changes FOV
     *
     * Right-click or ESC cancels and restores the original transform.
     */
    private void handleCameraBodyDrag() {
        if (cameraBodyDrag == null) return;

        if (input.RIGHT_CLICKED || input.ESC || !input.LEFT_CLICK) {
            if (input.RIGHT_CLICKED || input.ESC) {
                // restore original state
                cameraBodyDrag.transform().position(
                        cameraBodyDragStartPos.x, cameraBodyDragStartPos.y, cameraBodyDragStartPos.z);
                cameraBodyDrag.transform().rotation(
                        cameraBodyDragStartPitch, cameraBodyDragStartYaw, 0f);
                cameraBodyDrag.fovDegrees(cameraBodyDragStartFov);
            }
            cameraBodyDrag = null;
            return;
        }
        if (input.mouseHovered == null || input.mouseHovered.length < 2) return;

        float mx = (float) input.mouseHovered[0];
        float my = (float) input.mouseHovered[1];

        // Project anchor and body start to screen to get axes
        float[] anchorScr = cameraAnchorScreenPos(cameraBodyDrag);
        if (anchorScr == null) return;

        // Use the initial body screen pos from the start of the drag
        float[] bodyScr0 = worldToScreen(cameraBodyDragStartPos);
        if (bodyScr0 == null) return;

        // Screen vector: anchor → body start (defines the "depth" axis on screen)
        float adx = bodyScr0[0] - anchorScr[0];
        float ady = bodyScr0[1] - anchorScr[1];
        float aLen = (float) Math.sqrt(adx * adx + ady * ady);
        if (aLen < 0.5f) return;
        float ax = adx / aLen, ay = ady / aLen;   // unit: anchor→body direction on screen

        // Perpendicular (lateral)
        float px = -ay, py = ax;

        // Mouse delta from drag start
        float dx = mx - bodyScr0[0];
        float dy = my - bodyScr0[1];

        // Decompose into forward/back (along axis) and lateral (perp)
        float alongFwd = dx * ax + dy * ay;      // positive = away from anchor = backward
        float alongLat = dx * px + dy * py;

        // ── FOV: forward/back movement ──────────────────────────────────────
        float fovSens = 0.15f;
        float newFov = cameraBodyDragStartFov + alongFwd * fovSens;
        newFov = Math.max(10f, Math.min(150f, newFov));
        cameraBodyDrag.fovDegrees(newFov);

        // ── ORBIT: lateral movement ─────────────────────────────────────────
        float orbitSens = 0.006f;

        // Decompose lateral screen movement into yaw and pitch components.
        // Project the camera's world-space right and up vectors onto screen to find
        // how much screen-lateral movement maps to yaw vs pitch.
        Vector3f r = cameraBodyDrag.transform().rotation();
        Matrix4f rotMat = new Matrix4f().rotateY(r.y).rotateX(r.x).rotateZ(r.z);

        Vector4f localRight = new Vector4f(1, 0, 0, 0);
        rotMat.transform(localRight);
        float[] scrRight = worldToScreen(new Vector3f(
                cameraBodyDrag.transform().position()).add(new Vector3f(localRight.x, localRight.y, localRight.z)));
        float[] scrCenter = worldToScreen(cameraBodyDrag.transform().position());
        if (scrRight == null || scrCenter == null) return;

        float srx = scrRight[0] - scrCenter[0];
        float sry = scrRight[1] - scrCenter[1];
        float srLen = (float) Math.sqrt(srx * srx + sry * sry);
        if (srLen < 0.5f) return;

        // Screen "right" unit vector
        float srxU = srx / srLen, sryU = sry / srLen;
        // Screen "up" unit (perp to right on screen)
        float sux = -sryU, suy = srxU;

        float yawComponent = (dx * srxU + dy * sryU) * orbitSens;
        float pitchComponent = (dx * sux + dy * suy) * orbitSens;

        float newYaw = cameraBodyDragStartYaw + yawComponent;
        float newPitch = Math.max(-1.5f, Math.min(1.5f, cameraBodyDragStartPitch + pitchComponent));

        // New forward from updated yaw/pitch (same convention as cameraLocalForward)
        Vector3f newFwd = new Vector3f(
                (float)(-Math.cos(newPitch) * Math.sin(newYaw)),
                (float) Math.sin(newPitch),
                (float)(-Math.cos(newPitch) * Math.cos(newYaw))
        ).normalize();

        // Position = anchor + fwd * distToAnchor (body is between camera and anchor in local -Z)
        // anchor = startPos + startFwd * (-1.0 * CAM_GIZMO_SCALE)
        Vector3f startFwd = cameraLocalForward(cameraBodyDrag);
        // recompute startFwd from saved yaw/pitch to be safe
        startFwd.set(
                (float)(-Math.cos(cameraBodyDragStartPitch) * Math.sin(cameraBodyDragStartYaw)),
                (float) Math.sin(cameraBodyDragStartPitch),
                (float)(-Math.cos(cameraBodyDragStartPitch) * Math.cos(cameraBodyDragStartYaw))
        ).normalize();
        float anchorDist = Math.abs(-1.0f * CAM_GIZMO_SCALE);
        // anchor = startFwd * anchorDist + startPos
        // newPos = anchor - newFwd * anchorDist
        Vector3f newPos = new Vector3f(cameraBodyDragAnchor)
                .sub(new Vector3f(newFwd).mul(anchorDist));

        cameraBodyDrag.transform().position(newPos.x, newPos.y, newPos.z);
        cameraBodyDrag.transform().rotation(newPitch, newYaw, 0f);
    }

    /**
     * Projects a screen-space mouse point onto a plane perpendicular to the camera view
     * direction that passes through {@code planePoint}. Returns the 3-D hit, or null when
     * the ray is nearly parallel to the plane.
     */
    private Vector3f screenPlaneIntersect(float mouseX, float mouseY, Vector3f planePoint) {
        Vector3f rayDir = mouseRayDirection(mouseX, mouseY);
        if (rayDir == null) return null;
        Vector3f camPos = engine.lens.getPosition();
        Vector3f planeNormal = new Vector3f(camPos).sub(planePoint).normalize();
        float denom = planeNormal.dot(rayDir);
        if (Math.abs(denom) < 1e-6f) return null;
        float t = planeNormal.dot(new Vector3f(planePoint).sub(camPos)) / denom;
        return new Vector3f(camPos).add(new Vector3f(rayDir).mul(t));
    }

    /** Screen-space ray from the mouse position through the camera. */
    private Vector3f mouseRayDirection(float mouseX, float mouseY) {
        int width = engine.window.getWidth();
        int height = engine.window.getHeight();
        if (width <= 0 || height <= 0) return null;
        float ndcX = mouseX / width * 2f - 1f;
        float ndcY = 1f - mouseY / height * 2f;
        Matrix4f viewProj = new Matrix4f(engine.lens.getProjectionMatrix()).mul(engine.lens.getViewMatrix());
        Matrix4f invViewProj = new Matrix4f(viewProj).invert();
        Vector4f farClip = new Vector4f(ndcX, ndcY, 1f, 1f);
        invViewProj.transform(farClip);
        Vector3f farPoint = new Vector3f(farClip.x / farClip.w, farClip.y / farClip.w, farClip.z / farClip.w);
        Vector3f camPos = engine.lens.getPosition();
        return new Vector3f(farPoint).sub(camPos).normalize();
    }

    // SHIFT+SPACE PRIMITIVES PALETTE ----------------------------------------------------------------------------------

    private void updatePaletteKey() {
        boolean space = input.SPACE;
        if (input.LEFT_SHIFT && space && !spaceWasPressed
                && editorMode == EditorMode.EDITOR && !anyModalOpen()) {
            paletteOpen = !paletteOpen;
            paletteClickWasDown = input.LEFT_CLICK;
        }
        spaceWasPressed = space;
    }

    private void drawPalette(boolean clickedNow) {
        if (!paletteOpen) return;
        if (input.ESC) { paletteOpen = false; return; }

        float windowW = engine.window.getWidth();
        float windowH = engine.window.getHeight();
        float dialogW = 340f;
        float dialogH = 294f;
        float dx = (windowW - dialogW) / 2f;
        float dy = (windowH - dialogH) / 2f;
        Rect dialog = new Rect(dx, dy, dialogW, dialogH);

        withLayer(UiLayer.ALWAYS_ON_TOP, () -> {
            fillRoundRect(0f, 0f, windowW, windowH, 0f, t, BG, 0.4f);
            fillRoundRect(dialog, 10f, t, BG, 0.97f);
            drawRoundRect(dialog, 10f, 2f, t, BORDER, 1f);
            addTextCentered("PRIMITIVES", dx, dialogW, dy + 14f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 1f, 0.8f);

            String[] items = { "Plane", "Cube", "Camera", "Light", "Spotlight", "Reflection Probe" };
            float tileW = (dialogW - 48f) / 2f;
            float tileH = 60f;
            float startX = dx + 16f;
            float tileY = dy + 48f;
            for (int i = 0; i < items.length; i++) {
                float tx = startX + (i % 2) * (tileW + 16f);
                float ty = tileY + (i / 2) * (tileH + 16f);
                Rect tile = new Rect(tx, ty, tileW, tileH);
                boolean hovered = inside(tile, input.mouseHovered);
                fillRoundRect(tile, 6f, t, HOVER, hovered ? 0.75f : 0.4f);
                drawRoundRect(tile, 6f, 2f, t, hovered ? ACCENT : BORDER, 1f);
                addTextCentered(items[i], tx, tileW, ty + tileH / 2f - 4f,
                        t[TEXT], t[TEXT + 1], t[TEXT + 2], hovered ? 1f : 0.8f, 0.62f);
                if (clickedNow && hovered) {
                    spawnPaletteItem(items[i]);
                    return;
                }
            }
            addTextCentered("ESC to close", dx, dialogW, dy + dialogH - 22f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 0.4f, 0.45f);
        });
    }

    private void spawnPaletteItem(String kind) {
        switch (kind) {
            case "Plane" -> spawnPrimitive("Plane", Mesh.MeshData.plane());
            case "Cube" -> spawnPrimitive("Cube", Mesh.MeshData.cube());
            case "Camera" -> spawnSceneCamera(paletteSpawnPosition());
            case "Light" -> spawnSceneLight(paletteSpawnPosition());
            case "Spotlight" -> spawnSpotlight(paletteSpawnPosition());
            case "Reflection Probe" -> spawnSceneProbe(paletteSpawnPosition());
        }
        paletteOpen = false;
    }

    private void spawnPrimitive(String name, Mesh.MeshData data) {
        Wardrobe.Actor actor = new Wardrobe.Actor(name);
        Vector3f pos = paletteSpawnPosition();
        actor.transform().position(pos.x, pos.y, pos.z);
        Mesh mesh = new Mesh(engine.vulkan, data, actor.transform(), Loader.TransparencyMode.OPAQUE,
                null, null, null, null, 0.55f, 0.0f, false);
        mesh.setActor(actor);
        actor.addPart(mesh, null, null, null, null, false, false, false);
        engine.wardrobe.loader.meshes.add(mesh);
        engine.wardrobe.sceneTree.add(new Wardrobe.Node(actor));
        System.out.println("[palette] spawned '" + name + "' (" + actor.shortId() + ")");
        setSelectedActor(actor);
    }

    private void spawnSceneLight(Vector3f pos) {
        Light light = Light.point()
                .position(pos.x, pos.y, pos.z)
                .color(1f, 0.85f, 0.6f)
                .intensity(12f)
                .radius(10f);
        SceneLight sceneLight = engine.wardrobe.spawnLight(light);
        if (sceneLight == null) return;
        sceneLight.transform().position(pos.x, pos.y, pos.z);
        setSelectedActor(sceneLight);
    }

    private void spawnSpotlight(Vector3f pos) {
        float locatorY = pos.y - 8f;
        Light light = Light.spotlight()
                .position(pos.x, pos.y, pos.z)
                .locatorPosition(pos.x, locatorY, pos.z)
                .locatorRadius(1.5f)
                .color(1f, 0.95f, 0.9f)
                .intensity(30f)
                .radius(15f);
        light.recomputeDirectionFromLocator();
        SceneLight sceneLight = engine.wardrobe.spawnLight(light);
        if (sceneLight == null) return;
        sceneLight.transform().position(pos.x, pos.y, pos.z);
        setSelectedActor(sceneLight);
    }

    private void spawnSceneProbe(Vector3f pos) {
        cryotheatre.vulkan.ReflectionProbe probe = new cryotheatre.vulkan.ReflectionProbe(
                engine.vulkan, engine.renderer.probeCapturePipeline(), pos.x, pos.y, pos.z);
        SceneProbe sceneProbe = engine.wardrobe.spawnProbe(probe);
        if (sceneProbe == null) return;
        sceneProbe.transform().position(pos.x, pos.y, pos.z);
        setSelectedActor(sceneProbe);
    }

    private void spawnSceneCamera(Vector3f pos) {
        SceneCamera camera = engine.wardrobe.spawnCamera();
        camera.transform().position(pos.x, pos.y, pos.z);
        setSelectedActor(camera);
    }

    /** Spawn position: the ground point under the cursor ray if it hits, else 8 units in front of the camera. */
    private Vector3f paletteSpawnPosition() {
        if (input.mouseHovered != null && input.mouseHovered.length >= 2) {
            Vector3f ground = engine.renderer.raycastGroundPlane(input.mouseHovered[0], input.mouseHovered[1]);
            if (ground != null) return ground;
        }
        Vector3f forward = engine.lens.getViewMatrix().transformDirection(new Vector3f(0, 0, -1)).normalize();
        return engine.lens.getPosition().add(forward.mul(8f));
    }

    // LIGHT COLOR PICKER -----------------------------------------------------------------------------------------------

    private void openColorPicker(SceneLight light) {
        if (light == null) return;
        colorPickerLight = light;
        Vector3f c = light.light().color();
        colorPickerOriginal = new float[]{c.x, c.y, c.z};
        float[] hsv = rgbToHsv(c.x, c.y, c.z);
        colorPickerHue = hsv[0];
        colorPickerSat = hsv[1];
        colorPickerVal = hsv[2];
        colorPickerWasDown = input.LEFT_CLICK;
        colorPickerHueDragging = false;
        colorPickerSatDragging = false;
        setSelectedActor(light);
    }

    private void drawColorPicker() {
        if (colorPickerLight == null) return;

        boolean mouseDown = input.LEFT_CLICK;
        boolean releaseNow = !mouseDown && colorPickerWasDown;
        colorPickerWasDown = mouseDown;

        float windowW = engine.window.getWidth();
        float windowH = engine.window.getHeight();
        float dialogW = 340f;
        float dialogH = 360f;
        float dx = (windowW - dialogW) / 2f;
        float dy = (windowH - dialogH) / 2f;
        Rect dialog = new Rect(dx, dy, dialogW, dialogH);

        withLayer(UiLayer.ALWAYS_ON_TOP, () -> {
            fillRoundRect(0f, 0f, windowW, windowH, 0f, t, BG, 0.4f);
            fillRoundRect(dialog, 10f, t, BG, 0.97f);
            drawRoundRect(dialog, 10f, 2f, t, BORDER, 1f);
            addTextCentered("Light Color", dx, dialogW, dy + 14f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 1f, 0.8f);

            float cx = dx + dialogW / 2f;
            float hueCy = dy + 96f;
            float hueR = 58f;
            drawHueRing(cx, hueCy, hueR, 12f);
            float hueAngle = (float) Math.toRadians(colorPickerHue * 360f);
            drawRing(cx + (float) Math.cos(hueAngle) * hueR, hueCy + (float) Math.sin(hueAngle) * hueR,
                    5f, 2f, 1f, 1f, 1f, 1f);

            float sqW = 150f;
            float sqX = dx + (dialogW - sqW) / 2f;
            float sqY = dy + 176f;
            drawSatValSquare(sqX, sqY, sqW);
            drawRing(sqX + colorPickerSat * sqW, sqY + (1f - colorPickerVal) * sqW, 6f, 2f, 1f, 1f, 1f, 1f);

            float[] rgb = hsvToRgb(colorPickerHue, colorPickerSat, colorPickerVal);
            Rect swatch = new Rect(dx + 20f, dy + dialogH - 58f, 70f, 26f);
            fillRoundRect(swatch.x(), swatch.y(), swatch.width(), swatch.height(), 5f, rgb[0], rgb[1], rgb[2], 1f);
            drawRoundRect(swatch, 5f, 1.5f, t, BORDER, 1f);

            Rect okBtn = new Rect(dx + dialogW - 150f, dy + dialogH - 58f, 60f, 26f);
            Rect cancelBtn = new Rect(dx + dialogW - 82f, dy + dialogH - 58f, 62f, 26f);
            boolean okHovered = inside(okBtn, input.mouseHovered);
            boolean cancelHovered = inside(cancelBtn, input.mouseHovered);
            fillRoundRect(okBtn, 5f, t, ACCENT, okHovered ? 0.95f : 0.7f);
            drawRoundRect(okBtn, 5f, 1.5f, t, BORDER, 1f);
            addTextCentered("OK", okBtn.x(), 60f, okBtn.y() + 8f, 0.12f, 0.10f, 0.22f, 1f, 0.6f);
            fillRoundRect(cancelBtn, 5f, t, HOVER, cancelHovered ? 0.8f : 0.55f);
            drawRoundRect(cancelBtn, 5f, 1.5f, t, BORDER, 1f);
            addTextCentered("Cancel", cancelBtn.x(), 62f, cancelBtn.y() + 8f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 1f, 0.6f);

            if (input.mouseHovered != null && input.mouseHovered.length >= 2) {
                float mx = (float) input.mouseHovered[0];
                float my = (float) input.mouseHovered[1];
                if (mouseDown) {
                    if (!colorPickerHueDragging && !colorPickerSatDragging) {
                        if (Math.abs(dist(mx, my, cx, hueCy) - hueR) <= 12f) {
                            colorPickerHueDragging = true;
                        } else if (inside(new Rect(sqX, sqY, sqW, sqW), input.mouseHovered)) {
                            colorPickerSatDragging = true;
                        }
                    }
                    if (colorPickerHueDragging) {
                        float angle = (float) Math.atan2(my - hueCy, mx - cx);
                        if (angle < 0) angle += (float) Math.PI * 2f;
                        colorPickerHue = angle / (float) (Math.PI * 2f);
                    } else if (colorPickerSatDragging) {
                        colorPickerSat = clamp((mx - sqX) / sqW, 0f, 1f);
                        colorPickerVal = clamp(1f - (my - sqY) / sqW, 0f, 1f);
                    }
                    float[] live = hsvToRgb(colorPickerHue, colorPickerSat, colorPickerVal);
                    colorPickerLight.light().color(live[0], live[1], live[2]);
                } else {
                    colorPickerHueDragging = false;
                    colorPickerSatDragging = false;
                }
            }

            if (input.ESC) {
                colorPickerLight = null;
                return;
            }

            if (releaseNow) {
                if (okHovered) {
                    colorPickerLight = null;
                } else if (cancelHovered || !inside(dialog, input.mouseHovered)) {
                    Vector3f c = colorPickerLight.light().color();
                    colorPickerLight.light().color(colorPickerOriginal[0], colorPickerOriginal[1], colorPickerOriginal[2]);
                    colorPickerLight = null;
                }
            }
        });
    }

    private void drawHueRing(float cx, float cy, float radius, float thickness) {
        float inner = radius - thickness / 2f;
        float outer = radius + thickness / 2f;
        int segments = 64;
        for (int i = 0; i < segments; i++) {
            float a0 = (float) i / segments * (float) Math.PI * 2f;
            float a1 = (float) (i + 1) / segments * (float) Math.PI * 2f;
            float[] c0 = hsvToRgb((float) i / segments, 1f, 1f);
            float[] c1 = hsvToRgb((float) (i + 1) / segments, 1f, 1f);
            float o0x = cx + (float) Math.cos(a0) * outer, o0y = cy + (float) Math.sin(a0) * outer;
            float o1x = cx + (float) Math.cos(a1) * outer, o1y = cy + (float) Math.sin(a1) * outer;
            float i0x = cx + (float) Math.cos(a0) * inner, i0y = cy + (float) Math.sin(a0) * inner;
            float i1x = cx + (float) Math.cos(a1) * inner, i1y = cy + (float) Math.sin(a1) * inner;
            fillTriangle(new float[]{o0x, o0y}, c0, new float[]{o1x, o1y}, c1, new float[]{i1x, i1y}, c1);
            fillTriangle(new float[]{o0x, o0y}, c0, new float[]{i1x, i1y}, c1, new float[]{i0x, i0y}, c0);
        }
    }

    private void drawSatValSquare(float x, float y, float size) {
        int grid = 14;
        float cell = size / grid;
        for (int gy = 0; gy < grid; gy++) {
            for (int gx = 0; gx < grid; gx++) {
                float vTop = 1f - (float) gy / grid;
                float vBottom = 1f - (float) (gy + 1) / grid;
                float satL = (float) gx / grid;
                float satR = (float) (gx + 1) / grid;
                float[] cTL = hsvToRgb(colorPickerHue, satL, vTop);
                float[] cTR = hsvToRgb(colorPickerHue, satR, vTop);
                float[] cBR = hsvToRgb(colorPickerHue, satR, vBottom);
                float[] cBL = hsvToRgb(colorPickerHue, satL, vBottom);
                float x0 = x + gx * cell, y0 = y + gy * cell;
                float x1 = x + (gx + 1) * cell, y1 = y + (gy + 1) * cell;
                fillTriangle(new float[]{x0, y0}, cTL, new float[]{x1, y0}, cTR, new float[]{x1, y1}, cBR);
                fillTriangle(new float[]{x0, y0}, cTL, new float[]{x1, y1}, cBR, new float[]{x0, y1}, cBL);
            }
        }
        drawRoundRect(x, y, size, size, 2f, 1.5f, t[BORDER], t[BORDER + 1], t[BORDER + 2], 1f);
    }

    private static float[] rgbToHsv(float r, float g, float b) {
        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float delta = max - min;
        float h = 0f;
        if (delta > 1e-6f) {
            if (max == r) h = ((g - b) / delta) % 6f;
            else if (max == g) h = (b - r) / delta + 2f;
            else h = (r - g) / delta + 4f;
            h *= 60f;
            if (h < 0) h += 360f;
        }
        float s = max < 1e-6f ? 0f : delta / max;
        return new float[] { h / 360f, s, max };
    }

    private static float[] hsvToRgb(float h01, float s, float v) {
        float h = ((h01 % 1f) + 1f) % 1f * 6f;
        int i = (int) h;
        float f = h - i;
        float p = v * (1f - s);
        float q = v * (1f - s * f);
        float t = v * (1f - s * (1f - f));
        return switch (i) {
            case 0 -> new float[] { v, t, p };
            case 1 -> new float[] { q, v, p };
            case 2 -> new float[] { p, v, t };
            case 3 -> new float[] { p, q, v };
            case 4 -> new float[] { t, p, v };
            default -> new float[] { v, p, q };
        };
    }

    // DRAW

    protected void draw() {
        if (editorMode != EditorMode.EDITOR) return;

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !uiClickWasDown;
        uiClickWasDown = mouseDown;

        drawSceneMarkers();
        drawToolbar(clickedNow);
        drawFileMenu(clickedNow);
        drawToolsMenu(clickedNow);

        if (tabs.getSelectedTabIndex() == 0) {
            drawAssets();
            drawInspector();
            drawOptions();
            drawTerminal();
        }

        if (tabs.getSelectedTabIndex() == 1) {
            particlesPanel.drawBackground();
            particlesPanel.drawContent();
        }

        tabs.drawTabs();

        drawPalette(clickedNow);
        drawColorPicker();
        drawConfirmDialog();
        drawPromptDialog();
        drawProjectListDialog();
        drawQuitDialog();
        fileBrowser.draw();

        drawPathTracerOverlay();
    }

    // CONFIRM DIALOG ---------------------------------------------------------------------------------------------------

    /** Opens a modal Yes/No dialog. The action runs only if the user confirms. */
    public void showConfirm(String title, String message, Runnable onConfirm) {
        if (isConfirmOpen()) return;
        confirmTitle = title;
        confirmMessage = message;
        confirmAction = onConfirm;
        confirmClickWasDown = input.LEFT_CLICK; // swallow the click that opened it
    }

    public boolean isConfirmOpen() {
        return confirmTitle != null;
    }

    public void cancelConfirm() {
        confirmTitle = null;
        confirmMessage = null;
        confirmAction = null;
    }

    private void drawConfirmDialog() {
        if (confirmTitle == null) return;

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !confirmClickWasDown;
        confirmClickWasDown = mouseDown;

        float windowW = engine.window.getWidth();
        float windowH = engine.window.getHeight();

        withLayer(cryotheatre.core.EditorUiRenderer.UiLayer.ALWAYS_ON_TOP, () -> {
            fillRoundRect(0f, 0f, windowW, windowH, 0f, t, BG, 0.45f);

            float dialogW = 360f;
            float dialogH = 150f;
            float dx = (windowW - dialogW) / 2f;
            float dy = (windowH - dialogH) / 2f;
            Rect dialog = new Rect(dx, dy, dialogW, dialogH);

            fillRoundRect(dialog, 10f, t, BG, 0.96f);
            drawRoundRect(dialog, 10f, 2f, t, BORDER, 1f);

            addTextCentered(confirmTitle, dx, dialogW, dy + 14f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 1f, 0.85f);

            String[] lines = wrapText(confirmMessage, 44);
            float lineY = dy + 44f;
            for (String line : lines) {
                addTextCentered(line, dx, dialogW, lineY,
                        t[TEXT], t[TEXT + 1], t[TEXT + 2], 0.85f, 0.55f);
                lineY += 15f;
            }

            float btnW = 110f, btnH = 28f, gap = 16f;
            float yesX = dx + dialogW / 2f + gap / 2f;
            float noX = dx + dialogW / 2f - gap / 2f - btnW;
            float btnY = dy + dialogH - btnH - 16f;
            Rect yesRect = new Rect(yesX, btnY, btnW, btnH);
            Rect noRect = new Rect(noX, btnY, btnW, btnH);

            boolean yesHovered = inside(yesRect, input.mouseHovered);
            boolean noHovered = inside(noRect, input.mouseHovered);

            fillRoundRect(yesRect, 5f, t, ACCENT, yesHovered ? 0.95f : 0.7f);
            drawRoundRect(yesRect, 5f, 1.5f, t, BORDER, 1f);
            addTextCentered("Yes", yesX, btnW, btnY + btnH / 2f - 4f, 0.12f, 0.10f, 0.22f, 1f, 0.62f);

            fillRoundRect(noRect, 5f, t, HOVER, noHovered ? 0.8f : 0.55f);
            drawRoundRect(noRect, 5f, 1.5f, t, BORDER, 1f);
            addTextCentered("No", noX, btnW, btnY + btnH / 2f - 4f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 1f, 0.62f);

            if (clickedNow) {
                if (yesHovered) {
                    Runnable action = confirmAction;
                    cancelConfirm();
                    if (action != null) action.run();
                } else if (noHovered || !inside(dialog, input.mouseHovered)) {
                    cancelConfirm();
                }
            }
        });
    }

    private String[] wrapText(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) return new String[] { text == null ? "" : text };
        java.util.List<String> lines = new java.util.ArrayList<>();
        String rest = text;
        while (rest.length() > maxChars) {
            int cut = rest.lastIndexOf(' ', maxChars);
            if (cut <= 0) cut = maxChars;
            lines.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty()) lines.add(rest);
        return lines.toArray(new String[0]);
    }

    private void drawToolbar(boolean clickedNow) {
        fillRoundRect(Panel.TOOLBAR.rect, 9.0f, t, BG, 0.3f);
        drawRoundRect(Panel.TOOLBAR.rect, 9.0f, 2.0f, t, BORDER, 1.0f);

        float btnW = 64f, btnH = 20f;
        float btnX = Panel.TOOLBAR.rect.x() + 10f;
        float btnY = Panel.TOOLBAR.rect.y() + (Panel.TOOLBAR.rect.height() - btnH) / 2f;
        Rect fileBtn = new Rect(btnX, btnY, btnW, btnH);
        boolean hovered = inside(fileBtn, input.mouseHovered);
        boolean active = fileMenuOpen;
        fillRoundRect(fileBtn, 4f, t, BG, active ? 0.6f : (hovered ? 0.4f : 0.22f));
        drawRoundRect(fileBtn, 4f, active ? 2f : 1.5f, t, active ? ACCENT : BORDER, 1f);
        addTextCentered("File", fileBtn.x(), btnW, fileBtn.y() + 6f,
                t[TEXT], t[TEXT + 1], t[TEXT + 2], 1f, 0.6f);

        if (clickedNow && hovered) {
            if (fileMenuOpen) {
                fileMenuOpen = false;
            } else {
                fileMenuOpen = true;
            }
        }

        if (ProjectManager.instance().hasProject()) {
            addText("Project: " + ProjectManager.instance().current().name(),
                    Panel.TOOLBAR.rect.x() + 84f, Panel.TOOLBAR.rect.y() + 9f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 0.8f, 0.45f);
        }

        // Exit button (top-right) — the only way to quit; asks save / don't save / continue.
        float iconSize = 20f;
        float iconX = Panel.TOOLBAR.rect.x() + Panel.TOOLBAR.rect.width() - iconSize - 8f;
        float iconY = Panel.TOOLBAR.rect.y() + (Panel.TOOLBAR.rect.height() - iconSize) / 2f;
        Rect exitBtn = new Rect(iconX, iconY, iconSize, iconSize);
        boolean exitHovered = inside(exitBtn, input.mouseHovered);
        if (exitHovered) {
            fillRoundRect(exitBtn, 4f, t, HOVER, 0.55f);
            drawRoundRect(exitBtn, 4f, 1.5f, t, ACCENT, 1f);
        }
        drawImage(exitHovered ? exitIconHovered : exitIcon,
                iconX, iconY, iconSize, iconSize, exitHovered ? 1f : 0.65f);
        if (clickedNow && exitHovered) {
            requestQuit();
        }
    }

    // EXIT DIALOG ------------------------------------------------------------------------------------------------------

    /** Opens the save/don't-save/continue quit dialog. Also invoked by the OS close callback. */
    public void requestQuit() {
        if (quitOpen) return;
        quitOpen = true;
        quitClickWasDown = input.LEFT_CLICK; // swallow the click that opened it
    }

    private void cancelQuit() {
        quitOpen = false;
    }

    private void quitAndSave() {
        cancelQuit();
        if (!ProjectManager.instance().hasProject()) {
            engine.window.requestClose();
            return;
        }
        try {
            ProjectManager.instance().save(engine.wardrobe);
            System.out.println("[project] saved '" + ProjectManager.instance().current().name() + "'");
            capturePreviewForCurrentProject();
            engine.window.requestClose();
        } catch (IOException e) {
            e.printStackTrace();
            showConfirm("Exit", "Failed to save: " + e.getMessage(), null);
        }
    }

    private void quitWithoutSaving() {
        cancelQuit();
        engine.window.requestClose();
    }

    private void drawQuitDialog() {
        if (!quitOpen) return;

        if (input.ESC) {
            cancelQuit();
            return;
        }

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !quitClickWasDown;
        quitClickWasDown = mouseDown;

        float windowW = engine.window.getWidth();
        float windowH = engine.window.getHeight();

        withLayer(UiLayer.ALWAYS_ON_TOP, () -> {
            fillRoundRect(0f, 0f, windowW, windowH, 0f, t, BG, 0.5f);

            float dialogW = 420f;
            float dialogH = 168f;
            float dx = (windowW - dialogW) / 2f;
            float dy = (windowH - dialogH) / 2f;
            Rect dialog = new Rect(dx, dy, dialogW, dialogH);

            fillRoundRect(dialog, 10f, t, BG, 0.97f);
            drawRoundRect(dialog, 10f, 2f, t, BORDER, 1f);

            addTextCentered("Exit CryoTheatre", dx, dialogW, dy + 16f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 1f, 0.85f);
            addTextCentered("Save your project before quitting?", dx, dialogW, dy + 46f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 0.85f, 0.55f);

            float btnW = 112f, btnH = 28f, gap = 14f;
            float totalW = btnW * 3f + gap * 2f;
            float startX = dx + (dialogW - totalW) / 2f;
            float btnY = dy + dialogH - btnH - 18f;

            String[] labels = { "Save", "Don't Save", "Continue" };
            Runnable[] actions = { this::quitAndSave, this::quitWithoutSaving, this::cancelQuit };

            for (int i = 0; i < 3; i++) {
                float bx = startX + i * (btnW + gap);
                Rect btn = new Rect(bx, btnY, btnW, btnH);
                boolean hovered = inside(btn, input.mouseHovered);
                boolean primary = i == 0;
                fillRoundRect(btn, 5f, t, primary ? ACCENT : HOVER,
                        hovered ? 0.95f : (primary ? 0.7f : 0.55f));
                drawRoundRect(btn, 5f, 1.5f, t, BORDER, 1f);
                float tr, tg, tb;
                if (primary) {
                    tr = 0.12f; tg = 0.10f; tb = 0.22f;
                } else {
                    tr = t[TEXT]; tg = t[TEXT + 1]; tb = t[TEXT + 2];
                }
                addTextCentered(labels[i], bx, btnW, btnY + btnH / 2f - 4f, tr, tg, tb, 1f, 0.62f);
                if (clickedNow && hovered) {
                    actions[i].run();
                    return;
                }
            }
        });
    }

    // CURSORS ----------------------------------------------------------------------------------------------------------

    @Override
    protected void applyCursor(long cursorHandle) {
        if (cursorHandle != 0) engine.window.setCursor(cursorHandle);
    }

    /** Value-scrub fields drag up/down, so they borrow the vertical resize cursor. */
    public void cursorForValueScrub() {
        applyCursor(resize_v);
    }

    private void drawFileMenu(boolean clickedNow) {
        if (!fileMenuOpen) return;

        float[] tm = this.t;
        float menuW = 205f;
        float menuH = 290f;
        float mx = Panel.TOOLBAR.rect.x() + 10f;
        float my = Panel.TOOLBAR.rect.y() + Panel.TOOLBAR.rect.height() + 2f;
        Rect menuPanel = new Rect(mx, my, menuW, menuH);

        Rect fileBtn = new Rect(Panel.TOOLBAR.rect.x() + 10f,
                Panel.TOOLBAR.rect.y() + (Panel.TOOLBAR.rect.height() - 20f) / 2f, 64f, 20f);
        boolean overMenu = inside(menuPanel, input.mouseHovered);
        boolean overButton = inside(fileBtn, input.mouseHovered);
        if (!overMenu && !overButton) {
            fileMenuOpen = false;
            return;
        }

        withLayer(UiLayer.ALWAYS_ON_TOP, () -> {
            fillRoundRect(menuPanel, 8f, tm, BG, 0.97f);
            drawRoundRect(menuPanel, 8f, 2f, tm, BORDER, 1f);

            if (ProjectManager.instance().hasProject()) {
                addText("Project: " + ProjectManager.instance().current().name(),
                        mx + 10f, my + 8f, tm[TEXT], tm[TEXT + 1], tm[TEXT + 2], 0.8f, 0.55f);
            }

            String[] labels = {
                    "New Project...", "Open Project...", "Close Project", "Save", "Save As...",
                    "Export Scene...", "Import...", "Delete Project..."
            };
            float y = my + 30f;
            for (String label : labels) {
                Rect item = new Rect(mx + 6f, y, menuW - 12f, 28f);
                boolean hovered = inside(item, input.mouseHovered);
                fillRoundRect(item, 4f, tm, BG, hovered ? 0.45f : 0f);
                if (hovered) {
                    drawRoundRect(item, 4f, 2f, tm, ACCENT, 1f);
                }
                addText(label, mx + 14f, y + 6f,
                        tm[TEXT], tm[TEXT + 1], tm[TEXT + 2], hovered ? 1f : 0.8f, 0.62f);
                if (clickedNow && hovered) {
                    fileMenuOpen = false;
                    handleFileMenuItem(label);
                    return;
                }
                y += 32f;
            }
        });
    }

    private void handleFileMenuItem(String label) {
        switch (label) {
            case "New Project...":
                openPrompt("New Project", "Project name:", this::createProjectNamed);
                break;
            case "Open Project...":
                openProjectViaStartupPicker();
                break;
            case "Close Project":
                closeProjectAndReopen();
                break;
            case "Save":
                saveProject();
                break;
            case "Save As...":
                openPrompt("Save Project As", "Project name:", this::saveProjectAsNamed);
                break;
            case "Export Scene...":
                fileBrowser.open(FileBrowser.Mode.EXPORT);
                break;
            case "Import...":
                fileBrowser.open(FileBrowser.Mode.ALL);
                break;
            case "Delete Project...":
                if (!ProjectManager.instance().hasProject()) {
                    showConfirm("Delete Project", "No project is open.", null);
                    break;
                }
                String projectName = ProjectManager.instance().current().name();
                showConfirm("Delete Project",
                        "Delete '" + projectName + "' and all of its files from disk? This cannot be undone.",
                        () -> {
                            try {
                                engine.wardrobe.onProjectClosed();
                                ProjectManager.instance().deleteProject();
                                setSelectedActor(null);
                            } catch (IOException e) {
                                e.printStackTrace();
                                showConfirm("Delete Project", "Failed: " + e.getMessage(), null);
                            }
                        });
                break;
        }
    }

    public void importSceneFile(Path file) {
        try {
            ProjectManager.instance().importScene(engine.wardrobe, file);
            System.out.println("[project] scene imported from " + file);
        } catch (Exception e) {
            e.printStackTrace();
            showConfirm("Import Scene", "Failed: " + e.getMessage(), null);
        }
    }

    private void refreshProjectList() {
        projectList.clear();
        try {
            projectList.addAll(ProjectManager.instance().listProjects());
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void createProjectNamed(String name) {
        if (name == null || name.trim().isEmpty()) {
            showConfirm("New Project", "Name cannot be empty.", null);
            return;
        }
        try {
            ProjectManager.instance().createProject(name.trim());
            System.out.println("[project] created '" + name.trim() + "'");
        } catch (IOException e) {
            e.printStackTrace();
            showConfirm("New Project", "Failed: " + e.getMessage(), null);
        }
    }

    private void saveProject() {
        if (!ProjectManager.instance().hasProject()) {
            openPrompt("Save Project", "No project open. Name a new project:", this::saveProjectAsNamed);
            return;
        }
        try {
            ProjectManager.instance().save(engine.wardrobe);
            System.out.println("[project] saved '" + ProjectManager.instance().current().name() + "'");
            capturePreviewForCurrentProject();
        } catch (IOException e) {
            e.printStackTrace();
            showConfirm("Save", "Failed: " + e.getMessage(), null);
        }
    }

    private void saveProjectAsNamed(String name) {
        if (name == null || name.trim().isEmpty()) {
            showConfirm("Save Project As", "Name cannot be empty.", null);
            return;
        }
        try {
            ProjectManager.instance().saveProjectAs(engine.wardrobe, name.trim());
            System.out.println("[project] saved as '" + name.trim() + "'");
        } catch (IOException e) {
            e.printStackTrace();
            showConfirm("Save Project As", "Failed: " + e.getMessage(), null);
        }
    }

    private void openProjectNamed(String name) {
        if (name == null) return;
        try {
            ProjectManager.instance().openProject(name);
            System.out.println("[project] opened '" + name + "'");
        } catch (IOException e) {
            e.printStackTrace();
            showConfirm("Open Project", "Failed: " + e.getMessage(), null);
        }
    }

    /**
     * Reuses the same AWT startup picker for in-editor File > Open Project. Blocks the
     * render loop while the always-on-top overlay card is up, then switches the open project.
     */
    private void openProjectViaStartupPicker() {
        cryotheatre.startup.StartupScreen.Selection sel = engine.startup.showPicker();
        engine.startup.finish(); // fade the card out over the editor (also on cancel)
        if (sel == null) return; // cancelled
        try {
            if (sel.createNew) {
                ProjectManager.instance().createProject(sel.projectName);
            } else {
                ProjectManager.instance().openProject(sel.projectName);
            }
            engine.wardrobe.onProjectOpened();
            engine.wardrobe.markStartupPopulation();
            System.out.println("[project] opened '" + ProjectManager.instance().current().name() + "'");
        } catch (IOException e) {
            e.printStackTrace();
            showConfirm("Open Project", "Failed: " + e.getMessage(), null);
        }
    }

    /**
     * File > Close Project: saves the current project, unloads the scene, hides the editor,
     * and re-opens the startup project card. Picking (or creating) a project there loads it;
     * closing/cancelling the card just returns to the (now empty) editor.
     */
    private void closeProjectAndReopen() {
        if (ProjectManager.instance().hasProject()) {
            try {
                ProjectManager.instance().save(engine.wardrobe);
                System.out.println("[project] saved '" + ProjectManager.instance().current().name() + "'");
                capturePreviewForCurrentProject();
            } catch (IOException e) {
                e.printStackTrace();
            }
            engine.wardrobe.onProjectClosed();
        }

        engine.window.hide();
        cryotheatre.startup.StartupScreen.Selection sel = engine.startup.showPicker();
        engine.startup.finish(); // fade the card out over the editor (also on cancel)
        engine.window.show();
        if (sel == null) return; // card closed — editor stays up with the scene now empty

        try {
            if (sel.createNew) {
                ProjectManager.instance().createProject(sel.projectName);
            } else {
                ProjectManager.instance().openProject(sel.projectName);
            }
            engine.wardrobe.onProjectOpened();
            engine.wardrobe.markStartupPopulation();
            System.out.println("[project] opened '" + ProjectManager.instance().current().name() + "'");
        } catch (IOException e) {
            e.printStackTrace();
            showConfirm("Open Project", "Failed: " + e.getMessage(), null);
        }
    }

    /** Captures the current viewport as the open project's preview.png (startup picker tile art). */
    public void capturePreviewForCurrentProject() {
        if (!ProjectManager.instance().hasProject() || engine.renderer == null) return;
        try {
            engine.renderer.capturePreview(ProjectManager.instance().current().root().resolve("preview.png"));
        } catch (Exception e) {
            System.out.println("[project] preview capture failed: " + e.getMessage());
        }
    }

    public boolean anyModalOpen() {
        return isConfirmOpen() || promptTitle != null || projectListOpen
                || fileMenuOpen || toolsMenuOpen || fileBrowser.isOpen() || quitOpen
                || paletteOpen || colorPickerLight != null;
    }

    private void openPrompt(String title, String message, Consumer<String> action) {
        promptTitle = title;
        promptMessage = message;
        promptAction = action;
        promptBuffer.setLength(0);
        promptClickWasDown = input.LEFT_CLICK;
    }

    private void drawPromptDialog() {
        if (promptTitle == null) return;

        String typed = input.consumeTyped();
        for (int i = 0; i < typed.length(); i++) {
            char c = typed.charAt(i);
            if (c == '\n' || c == '\r') {
                finishPrompt();
                return;
            }
            promptBuffer.append(c);
        }
        if (input.consumeBackspace() && promptBuffer.length() > 0) {
            promptBuffer.deleteCharAt(promptBuffer.length() - 1);
        }
        if (input.consumeEnterPressed()) {
            finishPrompt();
            return;
        }

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !promptClickWasDown;
        promptClickWasDown = mouseDown;

        float windowW = engine.window.getWidth();
        float windowH = engine.window.getHeight();
        float[] tm = this.t;

        withLayer(UiLayer.ALWAYS_ON_TOP, () -> {
            fillRoundRect(0f, 0f, windowW, windowH, 0f, tm, BG, 0.5f);

            float dialogW = 400f;
            float dialogH = 120f;
            float dx = (windowW - dialogW) / 2f;
            float dy = (windowH - dialogH) / 2f;
            Rect dialog = new Rect(dx, dy, dialogW, dialogH);

            fillRoundRect(dialog, 10f, tm, BG, 0.97f);
            drawRoundRect(dialog, 10f, 2f, tm, BORDER, 1f);

            addTextCentered(promptTitle, dx, dialogW, dy + 14f,
                    tm[TEXT], tm[TEXT + 1], tm[TEXT + 2], 1f, 0.8f);
            addTextCentered(promptMessage, dx, dialogW, dy + 34f,
                    tm[TEXT], tm[TEXT + 1], tm[TEXT + 2], 0.8f, 0.5f);

            Rect inputRect = new Rect(dx + 20f, dy + 54f, dialogW - 40f, 24f);
            fillRoundRect(inputRect, 4f, tm, HOVER, 0.5f);
            drawRoundRect(inputRect, 4f, 1.5f, tm, BORDER, 1f);
            addText(promptBuffer.toString() + "_", dx + 26f, dy + 58f,
                    tm[TEXT], tm[TEXT + 1], tm[TEXT + 2], 1f, 0.5f);

            float btnW = 90f, btnH = 26f, gap = 12f;
            float okX = dx + dialogW / 2f + gap / 2f;
            float okY = dy + dialogH - btnH - 12f;
            float cancelX = dx + dialogW / 2f - gap / 2f - btnW;
            Rect okRect = new Rect(okX, okY, btnW, btnH);
            Rect cancelRect = new Rect(cancelX, okY, btnW, btnH);

            boolean okHovered = inside(okRect, input.mouseHovered);
            boolean cancelHovered = inside(cancelRect, input.mouseHovered);

            fillRoundRect(okRect, 5f, tm, ACCENT, okHovered ? 0.95f : 0.7f);
            drawRoundRect(okRect, 5f, 1.5f, tm, BORDER, 1f);
            addTextCentered("OK", okX, btnW, okY + btnH / 2f - 4f, 0.12f, 0.10f, 0.22f, 1f, 0.6f);

            fillRoundRect(cancelRect, 5f, tm, HOVER, cancelHovered ? 0.8f : 0.55f);
            drawRoundRect(cancelRect, 5f, 1.5f, tm, BORDER, 1f);
            addTextCentered("Cancel", cancelX, btnW, okY + btnH / 2f - 4f,
                    tm[TEXT], tm[TEXT + 1], tm[TEXT + 2], 1f, 0.6f);

            if (clickedNow) {
                if (okHovered) {
                    finishPrompt();
                } else if (cancelHovered || !inside(dialog, input.mouseHovered)) {
                    cancelPrompt();
                }
            }
        });
    }

    private void finishPrompt() {
        String value = promptBuffer.toString();
        Consumer<String> action = promptAction;
        promptTitle = null;
        promptMessage = null;
        promptAction = null;
        if (action != null) action.accept(value);
    }

    private void cancelPrompt() {
        promptTitle = null;
        promptMessage = null;
        promptAction = null;
    }

    private void drawProjectListDialog() {
        if (!projectListOpen) return;

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !projectListClickWasDown;
        projectListClickWasDown = mouseDown;

        float windowW = engine.window.getWidth();
        float windowH = engine.window.getHeight();
        float[] tm = this.t;

        withLayer(UiLayer.ALWAYS_ON_TOP, () -> {
            fillRoundRect(0f, 0f, windowW, windowH, 0f, tm, BG, 0.5f);

            float dialogW = 360f;
            float dialogH = 320f;
            float dx = (windowW - dialogW) / 2f;
            float dy = (windowH - dialogH) / 2f;
            Rect dialog = new Rect(dx, dy, dialogW, dialogH);

            fillRoundRect(dialog, 10f, tm, BG, 0.97f);
            drawRoundRect(dialog, 10f, 2f, tm, BORDER, 1f);

            addTextCentered("Open Project", dx, dialogW, dy + 14f,
                    tm[TEXT], tm[TEXT + 1], tm[TEXT + 2], 1f, 0.8f);
            drawLine(dx + 16f, dy + 34f, dx + dialogW - 16f, dy + 34f, 1f,
                    tm[BORDER], tm[BORDER + 1], tm[BORDER + 2], 1f);

            float listY = dy + 42f;
            float listH = dialogH - 42f - 50f;
            Rect listRect = new Rect(dx + 8f, listY, dialogW - 16f, listH);

            int total = projectList.size();
            float maxScroll = Math.max(0f, total * 24f - listH);
            if (inside(listRect, input.mouseHovered)) {
                double wheel = input.consumeScrollY();
                projectListScroll = clamp(projectListScroll + (float) (-wheel) * 24f, 0f, maxScroll);
            }
            projectListScroll = clamp(projectListScroll, 0f, maxScroll);

            float rowY = listY + 2f - projectListScroll;
            for (int i = 0; i < total; i++) {
                if (rowY + 24f < listY || rowY > listY + listH) {
                    rowY += 24f;
                    continue;
                }
                Rect rowRect = new Rect(listRect.x() + 2f, rowY, listRect.width() - 4f, 24f);
                boolean hovered = inside(rowRect, input.mouseHovered);
                if (hovered) fillRoundRect(rowRect, 4f, tm, HOVER, 0.4f);
                addText(projectList.get(i), rowRect.x() + 8f, rowY + 6f,
                        tm[TEXT], tm[TEXT + 1], tm[TEXT + 2], hovered ? 1f : 0.8f, 0.5f);
                if (clickedNow && hovered) {
                    String name = projectList.get(i);
                    projectListOpen = false;
                    openProjectNamed(name);
                    return;
                }
                rowY += 24f;
            }

            if (total == 0) {
                addTextCentered("No projects found.", dx, dialogW, listY + 20f,
                        tm[TEXT], tm[TEXT + 1], tm[TEXT + 2], 0.5f, 0.5f);
            }

            float btnW = 90f, btnH = 26f;
            float closeX = dx + dialogW - btnW - 16f;
            Rect closeBtn = new Rect(closeX, dy + dialogH - btnH - 12f, btnW, btnH);
            boolean closeHovered = inside(closeBtn, input.mouseHovered);
            fillRoundRect(closeBtn, 5f, tm, HOVER, closeHovered ? 0.8f : 0.55f);
            drawRoundRect(closeBtn, 5f, 1.5f, tm, BORDER, 1f);
            addTextCentered("Close", closeX, btnW, dy + dialogH - btnH - 12f + btnH / 2f - 4f,
                    tm[TEXT], tm[TEXT + 1], tm[TEXT + 2], 1f, 0.6f);

            if (clickedNow) {
                if (closeHovered || !inside(dialog, input.mouseHovered)) {
                    projectListOpen = false;
                }
            }
        });
    }

    private void drawAssets() {
        fillRoundRect(Panel.ASSETS.rect, 9.0f, t, BG, 0.3f);
        drawRoundRect(Panel.ASSETS.rect, 9.0f, 2.0f, t, BORDER, 1.0f);
        assetBrowser.drawAssetBrowser();
        assetProperties.drawAssetProperties();
    }

    private void drawInspector() {
        fillRoundRect(Panel.INSPECTOR.rect, 9.0f, t, BG, 0.3f);
        drawRoundRect(Panel.INSPECTOR.rect, 9.0f, 2.0f, t, BORDER, 1.0f);
        inspector.draw();
    }

    private void drawOptions() {
        fillRoundRect(Panel.OPTIONS.rect, 9.0f, t, BG, 0.3f);
        drawRoundRect(Panel.OPTIONS.rect, 9.0f, 2.0f, t, BORDER, 1.0f);

        // Blender-style header tab row: one tab per sub-panel, the active one is highlighted
        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !optionsClickWasDown;
        optionsClickWasDown = mouseDown;

        String[] tabNames = { "TRANSFORM", "GRAPHICS" };
        float contentX = Panel.OPTIONS.rect.x() + 12f;
        float contentW = Panel.OPTIONS.rect.width() - 24f;
        float tabBarY = Panel.OPTIONS.rect.y() + 10f;
        float tabGap = 6f;
        float tabW = (contentW - tabGap) / 2f;
        for (int i = 0; i < tabNames.length; i++) {
            Rect tabRect = new Rect(contentX + i * (tabW + tabGap), tabBarY, tabW, 24f);
            boolean hovered = inside(tabRect, input.mouseHovered);
            boolean active = optionsTab == i;
            fillRoundRect(tabRect, 4f, t, BG, active ? 0.55f : (hovered ? 0.4f : 0.22f));
            drawRoundRect(tabRect, 4f, active || hovered ? 2f : 1.5f, t,
                    active || hovered ? ACCENT : BORDER, 1f);
            addTextCentered(tabNames[i], tabRect.x(), tabW, tabRect.y() + 8f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], active || hovered ? 1f : 0.7f, 0.68f);
            if (clickedNow && hovered) {
                optionsTab = i;
            }
        }

        float contentY = tabBarY + 34f;
        if (optionsTab == 0) {
            transformPanel.draw(contentY);
        } else {
            graphicsPanel.draw(contentY);
        }
    }

    private void drawTerminal() {
        fillRoundRect(Panel.TERMINAL.rect, 9.0f, t, BG, 0.3f);
        drawRoundRect(Panel.TERMINAL.rect, 9.0f, 2.0f, t, BORDER, 1.0f);
    }

    public void drawUI(int frameIndex) {
        beginFrame(frameIndex);
        draw();
        drawDebugOverlay();
        endFrame();
    }

    private float debugFpsSmooth = 0f;
    private float debugFpsAccum = 0f;
    private int debugFpsFrames = 0;

    // PATH TRACING OVERLAY --------------------------------------------------------------------------------------------

    private boolean ptDialogOpen = false;
    private int ptDialogSpp = 10;
    private int ptDialogBounces = 5;
    private int ptDialogTileSize = 32;
    private float ptDialogSaturation = 1.0f;
    private int ptDialogTonemap = 2; // 0=none 1=ACES 2=AgX
    private boolean ptDialogClickWasDown = false;

    public void openPtDialog() {
        ptDialogOpen = true;
        ptDialogClickWasDown = true;
    }

    private void drawPathTracerOverlay() {
        if (ptDialogOpen) { drawPtSettingsDialog(); return; }
        if (!RendererSettings.pathTracingActive) return;

        float w = engine.window.getWidth();
        float h = engine.window.getHeight();

        withLayer(cryotheatre.core.EditorUiRenderer.UiLayer.ALWAYS_ON_TOP, () -> {
            fillRoundRect(0, 0, w, h, 0f, 0.02f, 0.02f, 0.03f, 0.95f);

            cryotheatre.vulkan.GpuTexture tex = cryotheatre.pathtracer.PathTracerEngine.gpuTracer();
            if (tex == null) tex = engine.renderer.ptPreviewTexture();
            if (tex != null) {
                float imgAspect = (float) RendererSettings.pathTracedWidth / RendererSettings.pathTracedHeight;
                float screenAspect = w / h;
                float drawW, drawH;
                if (imgAspect > screenAspect) {
                    drawW = w;
                    drawH = w / imgAspect;
                } else {
                    drawH = h;
                    drawW = h * imgAspect;
                }
                float dx = (w - drawW) / 2f;
                float dy = (h - drawH) / 2f;
                drawImage(tex, dx, dy, drawW, drawH, 1f);
            }

            int spp = RendererSettings.pathTracedSpp;
            int total = RendererSettings.pathTracedTotalSpp;
            long elapsed = RendererSettings.pathTracedElapsedMs;
            long elapsedSec = elapsed / 1000;
            String elapsedStr = String.format("%dm %02ds", elapsedSec / 60, elapsedSec % 60);

            float barY = h - 52f;
            float barX = w * 0.15f;
            float barW = w * 0.7f;
            float barH = 10f;

            fillRoundRectSolid(barX - 8f, barY - 28f, barW + 16f, 56f, 8f, 0f, 0f, 0f, 0.75f);

            addTextCentered("Path Tracing  " + spp + " / " + total + " SPP   " + elapsedStr,
                    barX - 8f, barW + 16f, barY - 22f, 0.9f, 0.85f, 1f, 0.95f, 0.58f);

            fillRoundRectSolid(barX, barY, barW, barH, 4f, 0.15f, 0.15f, 0.2f, 1f);
            if (total > 0) {
                float frac = (float) spp / total;
                fillRoundRectSolid(barX, barY, barW * frac, barH, 4f, 0.45f, 0.3f, 0.85f, 1f);
            }

            boolean done = cryotheatre.pathtracer.PathTracerEngine.gpuTracer() == null
                    || (cryotheatre.pathtracer.PathTracerEngine.gpuTracer() != null
                    && cryotheatre.pathtracer.PathTracerEngine.completedSpp() >= RendererSettings.pathTracedTotalSpp);
            String btnLabel = done ? "Dismiss" : "Cancel";
            float btnW = 90f;
            float btnH = 28f;
            float btnX = w / 2f - btnW / 2f;
            float btnY = barY + 16f;
            Rect btn = new Rect(btnX, btnY, btnW, btnH);
            boolean hovered = inside(btn, input.mouseHovered);

            fillRoundRectSolid(btnX, btnY, btnW, btnH, 5f,
                    done ? 0.15f : 0.55f, done ? 0.45f : 0.15f, done ? 0.3f : 0.15f,
                    hovered ? 0.9f : 0.6f);
            drawRoundRect(btn, 5f, 1.5f, t, BORDER, 1f);
            addTextCentered(btnLabel, btnX, btnW, btnY + 7f, 1f, 1f, 1f, 1f, 0.55f);

            boolean mouseDown = input.LEFT_CLICK;
            boolean clickedNow = mouseDown && !ptDialogClickWasDown;
            ptDialogClickWasDown = mouseDown;

            if (clickedNow && hovered) {
                if (done) {
                    cryotheatre.pathtracer.PathTracerEngine.dismiss();
                } else {
                    cryotheatre.pathtracer.PathTracerEngine.cancel();
                }
            }
        });
    }

    private void drawPtSettingsDialog() {
        float w = engine.window.getWidth();
        float h = engine.window.getHeight();

        withLayer(cryotheatre.core.EditorUiRenderer.UiLayer.ALWAYS_ON_TOP, () -> {
            fillRoundRect(0, 0, w, h, 0f, 0f, 0f, 0f, 0.55f);

            float dialogW = 340f;
            float dialogH = 380f;
            float dx = (w - dialogW) / 2f;
            float dy = (h - dialogH) / 2f;
            Rect dialog = new Rect(dx, dy, dialogW, dialogH);

            fillRoundRect(dialog, 10f, t, BG, 0.96f);
            drawRoundRect(dialog, 10f, 2f, t, BORDER, 1f);

            addTextCentered("Path Tracer Settings", dx, dialogW, dy + 14f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 1f, 0.85f);

            float contentX = dx + 20f;
            float contentW = dialogW - 40f;
            float y = dy + 48f;
            float labelH = 14f;

            y = drawPtRow("Resolution", RendererSettings.windowWidth + " x " + RendererSettings.windowHeight, y, contentX, contentW, labelH);
            y = drawPtStepper("SPP", ptDialogSpp, 1, 1024, 10, y, contentX, contentW, labelH,
                    v -> ptDialogSpp = v);
            y = drawPtStepper("Max Bounces", ptDialogBounces, 1, 16, 1, y, contentX, contentW, labelH,
                    v -> ptDialogBounces = v);
            y = drawPtStepper("Tile Size", ptDialogTileSize, 8, 128, 8, y, contentX, contentW, labelH,
                    v -> ptDialogTileSize = v);

            String[] tmLabels = {"None", "ACES", "AgX"};
            y = drawPtModeRow("Tonemap", tmLabels, ptDialogTonemap, y, contentX, contentW, labelH,
                    v -> ptDialogTonemap = v);
            y = drawPtFloatStepper("Saturation", ptDialogSaturation, 0.0f, 2.0f, 0.1f, y, contentX, contentW, labelH,
                    v -> ptDialogSaturation = (float) v);

            float btnW = 110f;
            float btnH = 30f;
            float btnGap = 16f;
            float btnY = dy + dialogH - btnH - 18f;
            float renderX = dx + dialogW / 2f + btnGap / 2f;
            float cancelX = dx + dialogW / 2f - btnGap / 2f - btnW;

            Rect renderBtn = new Rect(renderX, btnY, btnW, btnH);
            Rect cancelBtn = new Rect(cancelX, btnY, btnW, btnH);
            boolean renderHov = inside(renderBtn, input.mouseHovered);
            boolean cancelHov = inside(cancelBtn, input.mouseHovered);

            fillRoundRect(renderBtn, 5f, t, ACCENT, renderHov ? 0.95f : 0.7f);
            drawRoundRect(renderBtn, 5f, 1.5f, t, BORDER, 1f);
            addTextCentered("Render", renderX, btnW, btnY + 9f, 0.12f, 0.10f, 0.22f, 1f, 0.62f);

            fillRoundRect(cancelBtn, 5f, t, HOVER, cancelHov ? 0.8f : 0.55f);
            drawRoundRect(cancelBtn, 5f, 1.5f, t, BORDER, 1f);
            addTextCentered("Cancel", cancelX, btnW, btnY + 9f,
                    t[TEXT], t[TEXT + 1], t[TEXT + 2], 0.85f, 0.62f);

            boolean mouseDown = input.LEFT_CLICK;
            boolean clickedNow = mouseDown && !ptDialogClickWasDown;
            ptDialogClickWasDown = mouseDown;

            if (clickedNow && renderHov) {
                ptDialogOpen = false;
                cryotheatre.pathtracer.PathTracerSettings cfg = new cryotheatre.pathtracer.PathTracerSettings();
                cfg.spp = ptDialogSpp;
                cfg.maxBounces = ptDialogBounces;
                cfg.tileSize = ptDialogTileSize;
                cfg.saturation = ptDialogSaturation;
                cfg.tonemap = ptDialogTonemap;
                cfg.outputWidth = RendererSettings.windowWidth;
                cfg.outputHeight = RendererSettings.windowHeight;
                try {
                    cryotheatre.pathtracer.PathTracerEngine.startRender(engine, cfg);
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
            if (clickedNow && cancelHov) {
                ptDialogOpen = false;
            }
        });
    }

    private float drawPtRow(String label, String value, float y, float x, float w, float h) {
        addText(label, x, y, t[TEXT], t[TEXT + 1], t[TEXT + 2], 0.85f, 0.55f);
        addText(value, x + w - 80f, y, t[ACCENT], t[ACCENT + 1], t[ACCENT + 2], 0.85f, 0.55f);
        return y + h + 8f;
    }

    private float drawPtStepper(String label, int value, int min, int max, int step,
                                float y, float x, float w, float h, java.util.function.IntConsumer setter) {
        addText(label, x, y, t[TEXT], t[TEXT + 1], t[TEXT + 2], 0.85f, 0.55f);
        float stepperW = 100f;
        float stepperX = x + w - stepperW;

        float halfW = (stepperW - 4f) / 2f;
        Rect minusBtn = new Rect(stepperX, y - 2f, halfW, h + 4f);
        Rect plusBtn = new Rect(stepperX + halfW + 4f, y - 2f, halfW, h + 4f);
        boolean minusHov = inside(minusBtn, input.mouseHovered);
        boolean plusHov = inside(plusBtn, input.mouseHovered);

        fillRoundRectSolid(minusBtn.x(), minusBtn.y(), minusBtn.width(), minusBtn.height(), 4f,
                0.28f, 0.22f, 0.48f, minusHov ? 0.7f : 0.4f);
        fillRoundRectSolid(plusBtn.x(), plusBtn.y(), plusBtn.width(), plusBtn.height(), 4f,
                0.28f, 0.22f, 0.48f, plusHov ? 0.7f : 0.4f);
        addTextCentered("-", minusBtn.x(), minusBtn.width(), y + 3f, 0.82f, 0.78f, 0.96f, 1f, 0.55f);
        addTextCentered("+", plusBtn.x(), plusBtn.width(), y + 3f, 0.82f, 0.78f, 0.96f, 1f, 0.55f);
        addTextCentered(String.valueOf(value), stepperX, stepperW, y + 3f,
                t[ACCENT], t[ACCENT + 1], t[ACCENT + 2], 0.95f, 0.55f);

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !ptDialogClickWasDown;
        if (clickedNow && minusHov) setter.accept(Math.max(min, value - step));
        if (clickedNow && plusHov) setter.accept(Math.min(max, value + step));

        return y + h + 8f;
    }

    private float drawPtFloatStepper(String label, float value, float min, float max, float step,
                                     float y, float x, float w, float h, java.util.function.DoubleConsumer setter) {
        addText(label, x, y, t[TEXT], t[TEXT + 1], t[TEXT + 2], 0.85f, 0.55f);
        float stepperW = 100f;
        float stepperX = x + w - stepperW;
        float halfW = (stepperW - 4f) / 2f;
        Rect minusBtn = new Rect(stepperX, y - 2f, halfW, h + 4f);
        Rect plusBtn = new Rect(stepperX + halfW + 4f, y - 2f, halfW, h + 4f);
        boolean minusHov = inside(minusBtn, input.mouseHovered);
        boolean plusHov = inside(plusBtn, input.mouseHovered);

        fillRoundRectSolid(minusBtn.x(), minusBtn.y(), minusBtn.width(), minusBtn.height(), 4f,
                0.28f, 0.22f, 0.48f, minusHov ? 0.7f : 0.4f);
        fillRoundRectSolid(plusBtn.x(), plusBtn.y(), plusBtn.width(), plusBtn.height(), 4f,
                0.28f, 0.22f, 0.48f, plusHov ? 0.7f : 0.4f);
        addTextCentered("-", minusBtn.x(), minusBtn.width(), y + 3f, 0.82f, 0.78f, 0.96f, 1f, 0.55f);
        addTextCentered("+", plusBtn.x(), plusBtn.width(), y + 3f, 0.82f, 0.78f, 0.96f, 1f, 0.55f);
        addTextCentered(String.format("%.1f", value), stepperX, stepperW, y + 3f,
                t[ACCENT], t[ACCENT + 1], t[ACCENT + 2], 0.95f, 0.55f);

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !ptDialogClickWasDown;
        if (clickedNow && minusHov) setter.accept(Math.max(min, value - step));
        if (clickedNow && plusHov) setter.accept(Math.min(max, value + step));

        return y + h + 8f;
    }

    private float drawPtModeRow(String label, String[] labels, int index,
                                float y, float x, float w, float h, java.util.function.IntConsumer setter) {
        addText(label, x, y, t[TEXT], t[TEXT + 1], t[TEXT + 2], 0.85f, 0.55f);
        float stepperW = 100f;
        float stepperX = x + w - stepperW;
        float halfW = (stepperW - 4f) / 2f;
        Rect minusBtn = new Rect(stepperX, y - 2f, halfW, h + 4f);
        Rect plusBtn = new Rect(stepperX + halfW + 4f, y - 2f, halfW, h + 4f);
        boolean minusHov = inside(minusBtn, input.mouseHovered);
        boolean plusHov = inside(plusBtn, input.mouseHovered);

        fillRoundRectSolid(minusBtn.x(), minusBtn.y(), minusBtn.width(), minusBtn.height(), 4f,
                0.28f, 0.22f, 0.48f, minusHov ? 0.7f : 0.4f);
        fillRoundRectSolid(plusBtn.x(), plusBtn.y(), plusBtn.width(), plusBtn.height(), 4f,
                0.28f, 0.22f, 0.48f, plusHov ? 0.7f : 0.4f);
        addTextCentered("<", minusBtn.x(), minusBtn.width(), y + 3f, 0.82f, 0.78f, 0.96f, 1f, 0.55f);
        addTextCentered(">", plusBtn.x(), plusBtn.width(), y + 3f, 0.82f, 0.78f, 0.96f, 1f, 0.55f);
        addTextCentered(labels[index], stepperX, stepperW, y + 3f,
                t[ACCENT], t[ACCENT + 1], t[ACCENT + 2], 0.95f, 0.55f);

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !ptDialogClickWasDown;
        if (clickedNow && minusHov) setter.accept((index - 1 + labels.length) % labels.length);
        if (clickedNow && plusHov) setter.accept((index + 1) % labels.length);

        return y + h + 8f;
    }

    private void drawDebugOverlay() {
        if (!RendererSettings.showDebugStats) return;

        // Smooth FPS over ~0.5 seconds
        if (RendererSettings.deltaTimeMs > 0.01f) {
            debugFpsAccum += RendererSettings.deltaTimeMs;
            debugFpsFrames++;
            if (debugFpsAccum >= 500f) {
                debugFpsSmooth = 1000.0f / (debugFpsAccum / debugFpsFrames);
                debugFpsAccum = 0f;
                debugFpsFrames = 0;
            }
        }

        float x = 8f, y = 38f;
        float lineH = 13f;
        float scale = 0.58f;
        float bgPad = 6f;

        // Background panel — estimated size
        float bgW = 310f;
        float bgH = lineH * 21 + bgPad * 2 - 2f;
        fillRoundRectSolid(x - bgPad, y - bgPad, bgW, bgH, 6f, 0.0f, 0.0f, 0.0f, 0.72f);

        String[] lines = {
            String.format("FPS: %.1f  (%.2f ms)", debugFpsSmooth, RendererSettings.deltaTimeMs),
            String.format("Resolution: %d x %d", RendererSettings.windowWidth, RendererSettings.windowHeight),
            "",
            String.format("CPU frame: %.2f ms", RendererSettings.cpuFrameMs),
            String.format("CPU physics: %.3f ms", RendererSettings.physicsMs),
            String.format("GPU total: %.2f ms", RendererSettings.gpuTotalMs),
            "",
            String.format("Draw calls: %d  (+ %d trans)", RendererSettings.totalDrawCalls, RendererSettings.transparentDrawCalls),
            String.format("Triangles:  %,d", RendererSettings.totalTriangles),
            String.format("Renderables: %d", RendererSettings.visibleDraws),
            String.format("Physics Cubes: %d", engine.renderer.physicsCubeCount()),
            "",
            String.format("GPU Shadows:     %.2f ms", RendererSettings.gpuShadowsMs),
            String.format("GPU Deferred:    %.2f ms", RendererSettings.gpuDeferredMs),
            String.format("GPU Velocity:    %.2f ms", RendererSettings.gpuVelocityMs),
            String.format("GPU Transparent: %.2f ms", RendererSettings.gpuTransparentMs),
            String.format("GPU Compute:     %.2f ms", RendererSettings.gpuComputeMs),
            String.format("GPU Volumetric:  %.2f ms", RendererSettings.gpuVolumetricMs),
            String.format("GPU UI:          %.2f ms", RendererSettings.gpuUiMs),
            "",
            String.format("Debug vis: %d", RendererSettings.lightingDebugMode),
        };

        for (int i = 0; i < lines.length; i++) {
            if (lines[i].isEmpty()) continue;
            addText(lines[i], x, y + i * lineH, 0.82f, 0.78f, 0.96f, 0.95f, scale);
        }
    }

    private static String onOff(boolean v) { return v ? "ON" : "OFF"; }

    // MODE SWITCHING

    public void setEditorMode(EditorMode mode) {
        if (editorMode == mode) return;
        editorMode = mode;
        if (editorMode == EditorMode.EDITOR) {
            //engine.renderer.setDebugVisible(false);
            engine.window.releaseMouse();
        }
    }

    // THEME

    public float[] theme() {
        return t == null ? THEMES[currentTheme] : t;
    }

    // HELPERS

    public float deltaTimeSeconds() { return deltaTime; }
}
