package cryotheatre.core;

import cryotheatre.main.Iteration;
import cryotheatre.vulkan.*;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;
import java.util.*;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Library-level immediate-mode UI renderer. Knows nothing about the engine's
 * scene graph, Iteration, or any concrete panel layout — subclasses (e.g. Stage)
 * own that. This class only owns: layered vertex batching, draw primitives,
 * the resize/drag state machine, and cursor handle plumbing.
 *
 * LAYERS & ORDERING:
 * Draw calls target whichever layer is currently active (default PANELS).
 * Use withLayer(UiLayer, Runnable) to draw into a specific layer — nesting is
 * supported via a stack.
 * Layers composite in ascending ordinal order:
 * PANELS -> DROPDOWNS -> TOOLTIPS -> ALWAYS_ON_TOP (painter's algorithm).
 *
 * WITHIN a layer, true call order is preserved. Flat shapes (rects/lines/rounded
 * rects), text, and images each live in their own type-specific vertex buffer
 * (different vertex layouts can't share one buffer/pipeline), but every public
 * draw call — fillRoundRect(...), addText(...), drawImage(...), etc. — also
 * appends one DrawCommand to that layer's command list. draw(cmd) replays each
 * layer's command list in the exact order the calls were made, rebinding
 * pipelines/descriptors only when the command type or texture actually changes.
 * This means a rect drawn, then text, then another rect in the same layer will
 * render in that exact order rather than being bucketed by type.
 */
public class EditorUiRenderer implements AutoCloseable {
    private static final int MAX_VERTICES_PER_LAYER = 165_536;
    private static final int FLAT_FLOATS_PER_VERTEX = 6;   // pos(2) + color(4)
    private static final int TEXT_FLOATS_PER_VERTEX = 8;   // pos(2) + uv(2) + color(4)
    private static final int IMAGE_FLOATS_PER_VERTEX = 5;  // pos(2) + uv(2) + alpha(1)
    private static final int CORNER_SEGMENTS = 20;
    protected static float deltaTime;

    // LAYERS -----------------------------------------------------------------------------------------------------

    public enum UiLayer {
        PANELS,        // base editor UI — toolbars, panels, terminal, asset browser
        DROPDOWNS,     // dropdown menus, context menus
        TOOLTIPS,      // hover tooltips
        ALWAYS_ON_TOP  // notifications, modal overlays, anything that must beat everything else
    }

    private static final UiLayer[] LAYER_DRAW_ORDER = UiLayer.values(); // ascending ordinal = paint order

    private enum CommandType { FLAT, TEXT, IMAGE }

    /** One entry per public draw call. vertexStart/vertexCount index into the layer's
     *  type-specific buffer for this command's type. texture is only set for IMAGE commands. */
    private record DrawCommand(CommandType type, int vertexStart, int vertexCount, GpuTexture texture) {}

    /** Per-layer bundle: three type-specific vertex sub-buffers plus the ordered command
     *  list that ties them together into true call-order playback. */
    private final class LayerData {
        final float[] flatVertices = new float[MAX_VERTICES_PER_LAYER * FLAT_FLOATS_PER_VERTEX];
        final float[] textVertices = new float[MAX_VERTICES_PER_LAYER * TEXT_FLOATS_PER_VERTEX];
        final float[] imageVertices = new float[MAX_VERTICES_PER_LAYER * IMAGE_FLOATS_PER_VERTEX];
        int flatCount, textCount, imageCount;

        final Buffer flatGpuBuffer;
        final Buffer textGpuBuffer;
        final Buffer imageGpuBuffer;

        final List<DrawCommand> commands = new ArrayList<>();

        // Tracks the vertex-start offset of the command currently being built, so a public
        // draw call that emits multiple primitives (e.g. fillRoundRect's several rects +
        // corner fans) collapses into ONE command spanning all of them.
        private int pendingFlatStart = -1;
        private int pendingTextStart = -1;

        LayerData(VulkanContext ctx) {
            flatGpuBuffer = new Buffer(ctx, (long) flatVertices.length * Float.BYTES,
                    VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            textGpuBuffer = new Buffer(ctx, (long) textVertices.length * Float.BYTES,
                    VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            imageGpuBuffer = new Buffer(ctx, (long) imageVertices.length * Float.BYTES,
                    VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        }

        void reset() {
            flatCount = 0;
            textCount = 0;
            imageCount = 0;
            commands.clear();
            pendingFlatStart = -1;
            pendingTextStart = -1;
        }

        void upload() {
            flatGpuBuffer.upload(flatVertices);
            textGpuBuffer.upload(textVertices);
            imageGpuBuffer.upload(imageVertices);
        }

        // --- FLAT (rects/lines/corners) -------------------------------------------------

        /** Call before the first primitive of a public flat-shape draw call. */
        void beginFlatCommand() {
            pendingFlatStart = flatCount;
        }

        /** Call after the last primitive of that same public draw call. No-op if nothing was emitted. */
        void endFlatCommand() {
            if (pendingFlatStart < 0) return;
            int count = flatCount - pendingFlatStart;
            if (count > 0) commands.add(new DrawCommand(CommandType.FLAT, pendingFlatStart, count, null));
            pendingFlatStart = -1;
        }

        void addFlatVertex(float x, float y, float r, float g, float b, float a) {
            if (flatCount >= MAX_VERTICES_PER_LAYER) return;
            int base = flatCount++ * FLAT_FLOATS_PER_VERTEX;
            flatVertices[base] = x; flatVertices[base + 1] = y;
            flatVertices[base + 2] = r; flatVertices[base + 3] = g;
            flatVertices[base + 4] = b; flatVertices[base + 5] = a;
        }

        // --- TEXT -------------------------------------------------------------------------

        void beginTextCommand() {
            pendingTextStart = textCount;
        }

        void endTextCommand() {
            if (pendingTextStart < 0) return;
            int count = textCount - pendingTextStart;
            if (count > 0) commands.add(new DrawCommand(CommandType.TEXT, pendingTextStart, count, null));
            pendingTextStart = -1;
        }

        void addTextVertex(float x, float y, float u, float v, float r, float g, float b, float a) {
            if (textCount >= MAX_VERTICES_PER_LAYER) return;
            int base = textCount++ * TEXT_FLOATS_PER_VERTEX;
            textVertices[base] = x; textVertices[base + 1] = y;
            textVertices[base + 2] = u; textVertices[base + 3] = v;
            textVertices[base + 4] = r; textVertices[base + 5] = g;
            textVertices[base + 6] = b; textVertices[base + 7] = a;
        }

        // --- IMAGE (single call = single command, always one texture) ---------------------

        void addImageCommand(GpuTexture texture, float x, float y, float w, float h, float a) {
            if (imageCount + 6 > MAX_VERTICES_PER_LAYER) return;
            int start = imageCount;
            addImageVertex(toNdcX(x),     toNdcY(y),     0, 0, a);
            addImageVertex(toNdcX(x + w), toNdcY(y),     1, 0, a);
            addImageVertex(toNdcX(x + w), toNdcY(y + h), 1, 1, a);
            addImageVertex(toNdcX(x + w), toNdcY(y + h), 1, 1, a);
            addImageVertex(toNdcX(x),     toNdcY(y + h), 0, 1, a);
            addImageVertex(toNdcX(x),     toNdcY(y),     0, 0, a);
            commands.add(new DrawCommand(CommandType.IMAGE, start, imageCount - start, texture));
        }

        private void addImageVertex(float x, float y, float u, float v, float a) {
            int base = imageCount++ * IMAGE_FLOATS_PER_VERTEX;
            imageVertices[base] = x; imageVertices[base + 1] = y;
            imageVertices[base + 2] = u; imageVertices[base + 3] = v;
            imageVertices[base + 4] = a;
        }

        void close() {
            flatGpuBuffer.close();
            textGpuBuffer.close();
            imageGpuBuffer.close();
        }
    }
    /**
     * Reusable scrollable card grid with AssetBrowser-style edge squash/fade: cells shrink and
     * fade as they cross the top/bottom bevel bounds instead of hard-clipping. Caller owns the
     * item list and cell-draw logic; this owns only scroll position/animation and per-cell
     * layout math. One instance per grid (holds its own scroll state) — construct and keep as
     * a field on whichever panel uses it.
     */
    public final class ScrollableCardGrid<T> {

        public static final float CELL_SIZE = 72f;
        public static final float CELL_PADDING = 8f;
        private static final float BEVEL_FRACTION = 0.045f;

        private float scrollOffset = 0f;
        private float scrollTarget = 0f;

        /**
         * Lays out {@code items} inside {@code area} and calls {@code drawCell} for each
         * visible/partially-visible entry. {@code mouse} and {@code scrollY} come from the
         * caller's InputHandler (mouseHovered / consumeScrollY()) since this class has no
         * input dependency of its own.
         */
        public void draw(Rect area, java.util.List<T> items, double[] mouse, double scrollY,
                         boolean inputBlocked, CellRenderer<T> drawCell) {
            if (items.isEmpty()) return;

            float cellStride = CELL_SIZE + CELL_PADDING;
            int columns = Math.max(1, (int) ((area.width() - CELL_PADDING) / cellStride));
            int rows = (items.size() + columns - 1) / columns;

            float contentHeight = rows * cellStride;
            float bevelHeight = area.height() * BEVEL_FRACTION;
            float viewHeight = area.height() - CELL_PADDING * 2f;
            float maxScroll = Math.max(0f, contentHeight - viewHeight + bevelHeight);

            boolean hoveredGrid = !inputBlocked && inside(area, mouse);
            if (hoveredGrid && scrollY != 0) {
                scrollTarget = clamp(scrollTarget + (float) (-scrollY) * 28f, 0f, maxScroll);
            }
            scrollTarget = clamp(scrollTarget, 0f, maxScroll);
            float scrollDelta = scrollTarget - scrollOffset;
            if (Math.abs(scrollDelta) < 0.05f) {
                scrollOffset = scrollTarget;
            } else {
                scrollOffset += scrollDelta * 0.35f;
            }

            float topBound = area.y();
            float bottomBound = area.y() + area.height();
            float gridX = area.x();

            for (int i = 0; i < items.size(); i++) {
                T item = items.get(i);
                int col = i % columns;
                int row = i / columns;

                float baseCellX = gridX + CELL_PADDING + col * cellStride;
                float baseCellY = area.y() + CELL_PADDING + bevelHeight + row * cellStride - scrollOffset;

                if (baseCellY + CELL_SIZE <= topBound || baseCellY >= bottomBound) continue;

                float topIntrusion = clamp01((topBound + bevelHeight - baseCellY) / bevelHeight);
                float bottomIntrusion = clamp01((baseCellY + CELL_SIZE - (bottomBound - bevelHeight)) / bevelHeight);
                float intrusion = Math.max(topIntrusion, bottomIntrusion);
                if (intrusion >= 0.98f) continue;

                float squash = 1f - intrusion * intrusion * 0.85f;
                float alpha = 1f - intrusion;

                float cellH = CELL_SIZE * squash;
                float cellX = baseCellX;
                float topAnchoredY = topBound - (CELL_SIZE * squash - CELL_SIZE);
                float cellY = baseCellY + (topAnchoredY - baseCellY) * topIntrusion;

                Rect cellRect = new Rect(cellX, cellY, CELL_SIZE, cellH);
                Rect fullHitbox = new Rect(cellX, baseCellY, CELL_SIZE, CELL_SIZE);
                boolean hovered = !inputBlocked && intrusion < 0.6f && inside(fullHitbox, mouse);

                drawCell.render(item, cellRect, squash, alpha, hovered);
            }
        }

        public void resetScroll() {
            scrollOffset = 0f;
            scrollTarget = 0f;
        }

        private static float clamp01(float v) {
            return Math.max(0f, Math.min(1f, v));
        }

        @FunctionalInterface
        public interface CellRenderer<T> {
            /** Called per visible cell. Caller draws background/icon/label and handles its own click test against cellRect/hovered. */
            void render(T item, Rect cellRect, float squash, float alpha, boolean hovered);
        }
    }

    private final Map<UiLayer, LayerData>[] layersPerFrame;
    private Map<UiLayer, LayerData> layers() {
        return layersPerFrame[currentFrameIndex];
    }
    private int currentFrameIndex = 0;
    private final Deque<UiLayer> layerStack = new ArrayDeque<>();
    private UiLayer currentLayer = UiLayer.PANELS;

    // CORE ---------------------------------------------------------------------------------------------------------

    private final VulkanContext vulkan;
    private final FlatColorPipeline flatColorPipeline;
    private final TextPipeline textPipeline;
    private final UIImagePipeline uiImagePipeline;

    private GpuTexture fontAtlas;
    private DescriptorSetsLayout fontAtlasDescriptorSet;

    private UiFont font = UiFont.vulkanDefault();
    private float fontScale = 1.0f;
    private static final float RESIZE_HANDLE = 6f;
    private Rect draggingRect = null;
    private boolean draggingH = false;
    private boolean draggingV = false;
    private float smoothMouseX = 0f;
    private float smoothMouseY = 0f;
    private float lastMouseX = 0f;
    private float lastMouseY = 0f;

    private double[] uiMouse = null;
    private boolean uiMouseDown = false;

    protected long default_cursor;
    protected long resize_h, resize_v;

    public EditorUiRenderer(Iteration engine) {
        this.vulkan = engine.vulkan;
        this.flatColorPipeline = new FlatColorPipeline(vulkan);
        this.textPipeline = new TextPipeline(vulkan);
        this.uiImagePipeline = new UIImagePipeline(vulkan);

        layersPerFrame = new Map[VulkanContext.MAX_FRAMES_IN_FLIGHT];
        for (int f = 0; f < VulkanContext.MAX_FRAMES_IN_FLIGHT; f++) {
            Map<UiLayer, LayerData> frameLayers = new EnumMap<>(UiLayer.class);
            for (UiLayer l : UiLayer.values()) {
                frameLayers.put(l, new LayerData(this.vulkan));
            }
            layersPerFrame[f] = frameLayers;
        }

        default_cursor = engine.window.loadCursor("/textures/ui/cursors/default.png", 0, 0);
        resize_h = engine.window.loadCursor("/textures/ui/cursors/resize_h.png", 12, 12);
        resize_v = engine.window.loadCursor("/textures/ui/cursors/resize_v.png", 12, 12);
    }

    /**
     * Wires the font atlas texture in. Must be called once after construction, before any
     * addText/addChar call, or text draws will silently no-op (no descriptor set bound).
     * Building the atlas itself (rasterizing UiFont's glyph bitmaps into a GpuTexture) is
     * the caller's responsibility — this just binds whatever texture it's given.
     */
    public void setFontAtlas(GpuTexture atlas) {
        if (fontAtlasDescriptorSet != null) fontAtlasDescriptorSet.close();
        this.fontAtlas = atlas;
        this.fontAtlasDescriptorSet = textPipeline.descriptorSetFor(atlas);
    }

    // SEND TO GPU ----------------------------------------------------------------------------------------------------

    public void beginFrame(int frameIndex) {
        currentFrameIndex = frameIndex;
        for (LayerData ld : layers().values()) ld.reset();
        currentLayer = UiLayer.PANELS;
        layerStack.clear();
    }

    public void endFrame() {for (LayerData ld : layers().values()) ld.upload();}

    // LAYER TARGETING ------------------------------------------------------------------------------------------------

    /** Run draw calls targeting a specific layer, restoring the previous layer afterward. Nestable. */
    public void withLayer(UiLayer target, Runnable draw) {
        layerStack.push(currentLayer);
        currentLayer = target;
        draw.run();
        currentLayer = layerStack.pop();
    }

    /** Convenience — equivalent to withLayer(UiLayer.TOOLTIPS, draw). Matches the old withOverlay(...) call sites. */
    protected void withOverlay(Runnable draw) {
        withLayer(UiLayer.TOOLTIPS, draw);
    }

    // DRAW HELPERS ---------------------------------------------------------------------------------------------------

    public void fillRoundRect(Rect rect, float radius, float[] theme, int colorOffset, float a) {
        fillRoundRect(rect.x(), rect.y(), rect.width(), rect.height(), radius, theme[colorOffset], theme[colorOffset+1], theme[colorOffset+2], a);
    }
    public void drawRoundRect(Rect rect, float radius, float thickness, float[] theme, int colorOffset, float a) {
        drawRoundRect(rect.x(), rect.y(), rect.width(), rect.height(), radius, thickness, theme[colorOffset], theme[colorOffset+1], theme[colorOffset+2], a);
    }
    public void fillRoundRect(float x, float y, float w, float h, float radius, float[] theme, int colorOffset, float a) {
        fillRoundRect(x, y, w, h, radius, theme[colorOffset], theme[colorOffset+1], theme[colorOffset+2], a);
    }
    public void drawRoundRect(float x, float y, float w, float h, float radius, float thickness, float[] theme, int colorOffset, float a) {
        drawRoundRect(x, y, w, h, radius, thickness, theme[colorOffset], theme[colorOffset+1], theme[colorOffset+2], a);
    }

    // DRAW LOGIC -------------------------------------------------------------------------------------------------------

    public void drawRoundRect(float x, float y, float w, float h, float radius, float thickness, float r, float g, float b, float a) {
        LayerData ld = layers().get(currentLayer);
        ld.beginFlatCommand();
        drawRectRaw(x + radius, y, w - radius * 2, thickness, r, g, b, a);
        drawRectRaw(x + radius, y + h - thickness, w - radius * 2, thickness, r, g, b, a);
        drawRectRaw(x, y + radius, thickness, h - radius * 2, r, g, b, a);
        drawRectRaw(x + w - thickness, y + radius, thickness, h - radius * 2, r, g, b, a);
        addCornerBorder(x + radius,     y + radius,     radius, (float) Math.PI,        (float)(Math.PI * 1.5), thickness, r, g, b, a);
        addCornerBorder(x + w - radius, y + radius,     radius, (float)(Math.PI * 1.5), (float)(Math.PI * 2.0), thickness, r, g, b, a);
        addCornerBorder(x + w - radius, y + h - radius, radius, 0,                      (float)(Math.PI * 0.5), thickness, r, g, b, a);
        addCornerBorder(x + radius,     y + h - radius, radius, (float)(Math.PI * 0.5), (float) Math.PI,        thickness, r, g, b, a);
        ld.endFlatCommand();
    }

    public void addText(String text, float startX, float startY, float r, float g, float b, float a, float scaleFactor) {
        LayerData ld = layers().get(currentLayer);
        ld.beginTextCommand();
        float x = startX;
        float y = startY;
        float scale = font.scale() * fontScale * Math.max(0.25f, scaleFactor);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                x = startX;
                y += 9.0f * scale;
                continue;
            }
            addChar(c, x, y, scale, r, g, b, a);
            x += 6.0f * scale;
        }
        ld.endTextCommand();
    }

    public void drawLine(float x0, float y0, float x1, float y1, float thickness, float r, float g, float b, float a) {
        LayerData ld = layers().get(currentLayer);
        ld.beginFlatCommand();
        float dx = x1 - x0;
        float dy = y1 - y0;
        float length = (float) Math.sqrt(dx * dx + dy * dy);
        if (length > 0.001f) {
            float nx = -dy / length * thickness * 0.5f;
            float ny =  dx / length * thickness * 0.5f;
            addTriangle(x0 + nx, y0 + ny, x1 + nx, y1 + ny, x1 - nx, y1 - ny, r, g, b, a);
            addTriangle(x1 - nx, y1 - ny, x0 - nx, y0 - ny, x0 + nx, y0 + ny, r, g, b, a);
        }
        ld.endFlatCommand();
    }

    /** Filled circle (triangle fan), one FLAT command. */
    public void fillCircle(float cx, float cy, float radius, float r, float g, float b, float a) {
        if (radius <= 0f || a <= 0f) return;
        LayerData ld = layers().get(currentLayer);
        ld.beginFlatCommand();
        int segments = Math.max(16, (int) (radius * 2f));
        float step = (float) (Math.PI * 2.0 / segments);
        for (int i = 0; i < segments; i++) {
            float a0 = i * step;
            float a1 = (i + 1) * step;
            addTriangle(cx, cy,
                    cx + (float) Math.cos(a0) * radius, cy + (float) Math.sin(a0) * radius,
                    cx + (float) Math.cos(a1) * radius, cy + (float) Math.sin(a1) * radius,
                    r, g, b, a);
        }
        ld.endFlatCommand();
    }

    /** Outlined ring (annulus), one FLAT command. */
    public void drawRing(float cx, float cy, float radius, float thickness, float r, float g, float b, float a) {
        if (radius <= 0f || thickness <= 0f || a <= 0f) return;
        LayerData ld = layers().get(currentLayer);
        ld.beginFlatCommand();
        float inner = Math.max(0f, radius - thickness);
        int segments = Math.max(16, (int) (radius * 2f));
        float step = (float) (Math.PI * 2.0 / segments);
        for (int i = 0; i < segments; i++) {
            float a0 = i * step;
            float a1 = (i + 1) * step;
            float ox0 = cx + (float) Math.cos(a0) * radius, oy0 = cy + (float) Math.sin(a0) * radius;
            float ox1 = cx + (float) Math.cos(a1) * radius, oy1 = cy + (float) Math.sin(a1) * radius;
            float ix0 = cx + (float) Math.cos(a0) * inner,  iy0 = cy + (float) Math.sin(a0) * inner;
            float ix1 = cx + (float) Math.cos(a1) * inner,  iy1 = cy + (float) Math.sin(a1) * inner;
            addTriangle(ox0, oy0, ox1, oy1, ix1, iy1, r, g, b, a);
            addTriangle(ox0, oy0, ix1, iy1, ix0, iy0, r, g, b, a);
        }
        ld.endFlatCommand();
    }

    /** Filled triangle with per-vertex colors (Gouraud), one FLAT command.
     *  Vertices are {x, y} screen coords, colors are {r, g, b}. */
    public void fillTriangle(float[] p0, float[] c0, float[] p1, float[] c1, float[] p2, float[] c2) {
        LayerData ld = layers().get(currentLayer);
        ld.beginFlatCommand();
        addVertex(toNdcX(p0[0]), toNdcY(p0[1]), c0[0], c0[1], c0[2], 1f);
        addVertex(toNdcX(p1[0]), toNdcY(p1[1]), c1[0], c1[1], c1[2], 1f);
        addVertex(toNdcX(p2[0]), toNdcY(p2[1]), c2[0], c2[1], c2[2], 1f);
        addVertex(toNdcX(p0[0]), toNdcY(p0[1]), c0[0], c0[1], c0[2], 1f);
        addVertex(toNdcX(p2[0]), toNdcY(p2[1]), c2[0], c2[1], c2[2], 1f);
        addVertex(toNdcX(p1[0]), toNdcY(p1[1]), c1[0], c1[1], c1[2], 1f);
        ld.endFlatCommand();
    }

    public void drawImage(GpuTexture texture, float x, float y, float w, float h, float a) {
        layers().get(currentLayer).addImageCommand(texture, x, y, w, h, a);
    }

    /** Public entry point — one call = one FLAT command. For internal composite shapes
     *  (fillRoundRect etc.) use drawRectRaw so multiple rects collapse into their parent's command. */
    public void drawRect(float x, float y, float w, float h, float r, float g, float b, float a) {
        LayerData ld = layers().get(currentLayer);
        ld.beginFlatCommand();
        drawRectRaw(x, y, w, h, r, g, b, a);
        ld.endFlatCommand();
    }

    /** Emits a rect's two triangles without opening/closing a command — used by composite
     *  shapes that want all their primitives bundled into ONE command (see fillRoundRect etc.). */
    private void drawRectRaw(float x, float y, float w, float h, float r, float g, float b, float a) {
        float x0 = toNdcX(x),     y0 = toNdcY(y);
        float x1 = toNdcX(x + w), y1 = toNdcY(y + h);
        addVertex(x0, y0, r, g, b, a);
        addVertex(x1, y0, r, g, b, a);
        addVertex(x1, y1, r, g, b, a);
        addVertex(x1, y1, r, g, b, a);
        addVertex(x0, y1, r, g, b, a);
        addVertex(x0, y0, r, g, b, a);
    }

    public void fillRoundRect(float x, float y, float w, float h, float radius, float r, float g, float b, float a) {
        if (w <= 0.0f || h <= 0.0f || a <= 0.0f) return;
        LayerData ld = layers().get(currentLayer);
        ld.beginFlatCommand();
        float blur = 3.0f;
        fillRoundRectSolidRaw(x - blur,        y - blur,        w + blur * 2.0f,  h + blur * 2.0f,  radius + blur,        r, g, b, a * 0.04f);
        fillRoundRectSolidRaw(x - blur * 0.6f, y - blur * 0.6f, w + blur * 1.2f,  h + blur * 1.2f,  radius + blur * 0.6f, r, g, b, a * 0.06f);
        fillRoundRectSolidRaw(x - blur * 0.3f, y - blur * 0.3f, w + blur * 0.6f,  h + blur * 0.6f,  radius + blur * 0.3f, r, g, b, a * 0.08f);
        fillRoundRectSolidRaw(x, y, w, h, radius, r, g, b, a);
        ld.endFlatCommand();
    }

    /** Public entry — one call = one command. */
    public void fillRoundRectSolid(float x, float y, float w, float h, float radius, float r, float g, float b, float a) {
        LayerData ld = layers().get(currentLayer);
        ld.beginFlatCommand();
        fillRoundRectSolidRaw(x, y, w, h, radius, r, g, b, a);
        ld.endFlatCommand();
    }

    /** No command boundary — for use inside a caller that's already opened one (fillRoundRect). */
    private void fillRoundRectSolidRaw(float x, float y, float w, float h, float radius, float r, float g, float b, float a) {
        float cr = Math.max(0.0f, Math.min(radius, Math.min(w, h) * 0.5f));
        drawRectRaw(x + cr, y, w - cr * 2.0f, h, r, g, b, a);
        drawRectRaw(x, y + cr, cr, h - cr * 2.0f, r, g, b, a);
        drawRectRaw(x + w - cr, y + cr, cr, h - cr * 2.0f, r, g, b, a);
        addCorner(x + cr,     y + cr,     cr, (float) Math.PI,        (float)(Math.PI * 1.5), r, g, b, a);
        addCorner(x + w - cr, y + cr,     cr, (float)(Math.PI * 1.5), (float)(Math.PI * 2.0), r, g, b, a);
        addCorner(x + w - cr, y + h - cr, cr, 0.0f,                   (float)(Math.PI * 0.5), r, g, b, a);
        addCorner(x + cr,     y + h - cr, cr, (float)(Math.PI * 0.5), (float) Math.PI,        r, g, b, a);
    }

    public void drawTooltip(String text, float x, float y, float[] theme, int bgOffset, int borderOffset, int textOffset) {
        float w = text.length() * 8.8f + 16f;
        float h = 28f;
        withLayer(UiLayer.TOOLTIPS, () -> {
            fillRoundRect(x, y, w, h, 6f, theme[bgOffset], theme[bgOffset+1], theme[bgOffset+2], 0.95f);
            drawRoundRect(x, y, w, h, 6f, 1.5f, theme[borderOffset], theme[borderOffset+1], theme[borderOffset+2], 1f);
            addText(text, x + 8f, y + 8f, theme[textOffset], theme[textOffset+1], theme[textOffset+2], 1f, 0.76f);
        });
    }

    /**
     * Drag-to-resize a Rect from any combination of edges.
     * Cursor handles (default_cursor/resize_h/resize_v) must be set by the subclass before calling this
     * if you want the OS cursor to reflect hover state — see {@link #applyCursor(long)}.
     */
    protected boolean resizeRect(Rect rect,
                                 boolean left, boolean right, boolean top, boolean bottom,
                                 float minW, float minH, float maxW, float maxH) {
        if (uiMouse == null) return false;

        float mx = (float) uiMouse[0];
        float my = (float) uiMouse[1];

        if (mx != 0 || my != 0) {
            lastMouseX = mx;
            lastMouseY = my;
        }

        smoothMouseX += (lastMouseX - smoothMouseX) * 0.12f;
        smoothMouseY += (lastMouseY - smoothMouseY) * 0.12f;

        boolean isDraggingThisRect = draggingRect == rect;

        boolean hEdge = false;
        boolean vEdge = false;

        float pad = RESIZE_HANDLE;

        boolean withinY = lastMouseY >= rect.y() - pad && lastMouseY <= rect.y() + rect.height() + pad;
        boolean withinX = lastMouseX >= rect.x() - pad && lastMouseX <= rect.x() + rect.width() + pad;

        if (draggingRect == null) {
            if (right && withinY && Math.abs(lastMouseX - (rect.x() + rect.width())) <= RESIZE_HANDLE) hEdge = true;
            if (left  && withinY && Math.abs(lastMouseX - rect.x()) <= RESIZE_HANDLE)                  hEdge = true;

            if (bottom && withinX && Math.abs(lastMouseY - (rect.y() + rect.height())) <= RESIZE_HANDLE) vEdge = true;
            if (top    && withinX && Math.abs(lastMouseY - rect.y()) <= RESIZE_HANDLE)                  vEdge = true;

            if (!insidePadded(rect, uiMouse, pad)) {
                hEdge = false;
                vEdge = false;
            }
        }

        if (uiMouseDown && draggingRect == null && (hEdge || vEdge)) {
            draggingRect = rect;
            draggingH = hEdge;
            draggingV = vEdge;
            isDraggingThisRect = true;
        }

        if (!uiMouseDown && isDraggingThisRect) {
            draggingRect = null;
            draggingH = false;
            draggingV = false;
        }

        if (isDraggingThisRect) {
            float leftX = rect.x();
            float rightX = rect.x() + rect.width();
            float topY = rect.y();
            float bottomY = rect.y() + rect.height();

            if (draggingH) {
                if (right) {
                    float newWidth = smoothMouseX - leftX;
                    newWidth = Math.max(minW, Math.min(newWidth, maxW));
                    rect.set(leftX, topY, newWidth, rect.height());
                }
                if (left) {
                    float newWidth = rightX - smoothMouseX;
                    newWidth = Math.max(minW, Math.min(newWidth, maxW));
                    float newX = rightX - newWidth;
                    rect.set(newX, topY, newWidth, rect.height());
                }
            }

            if (draggingV) {
                if (bottom) {
                    float newHeight = smoothMouseY - topY;
                    newHeight = Math.max(minH, Math.min(newHeight, maxH));
                    rect.set(rect.x(), topY, rect.width(), newHeight);
                }
                if (top) {
                    float newHeight = bottomY - smoothMouseY;
                    newHeight = Math.max(minH, Math.min(newHeight, maxH));
                    float newY = bottomY - newHeight;
                    rect.set(rect.x(), newY, rect.width(), newHeight);
                }
            }
        }

        if (hEdge) applyCursor(resize_h);
        else if (vEdge) applyCursor(resize_v);

        return hEdge || vEdge;
    }

    /**
     * Called by resizeRect when it wants to set the OS cursor to a resize handle.
     * Default no-op — override in the subclass to actually call into your window system.
     */
    protected void applyCursor(long cursorHandle) {}

    protected void maintainGap(Rect a, Rect b, float gap, boolean horizontal) {
        if (horizontal) {
            float aRight = a.x() + a.width();
            float bLeft = b.x();
            float overlap = (aRight + gap) - bLeft;
            if (overlap > 0) {
                if (draggingRect == a) {
                    b.set(b.x() + overlap, b.y(), b.width() - overlap, b.height());
                } else if (draggingRect == b) {
                    a.set(a.x(), a.y(), a.width() - overlap, a.height());
                } else {
                    b.set(b.x() + overlap, b.y(), b.width() - overlap, b.height());
                }
            }
        } else {
            float aBottom = a.y() + a.height();
            float bTop = b.y();
            float overlap = (aBottom + gap) - bTop;
            if (overlap > 0) {
                if (draggingRect == a) {
                    b.set(b.x(), b.y() + overlap, b.width(), b.height() - overlap);
                } else if (draggingRect == b) {
                    a.set(a.x(), a.y(), a.width(), a.height() - overlap);
                } else {
                    b.set(b.x(), b.y() + overlap, b.width(), b.height() - overlap);
                }
            }
        }
    }

    // HELPERS ---------------------------------------------------------------------------------------------------------

    private void addCornerBorder(float cx, float cy, float radius, float start, float end, float thickness, float r, float g, float b, float a) {
        float inner = radius - thickness;
        float step = (end - start) / CORNER_SEGMENTS;
        for (int i = 0; i < CORNER_SEGMENTS; i++) {
            float a0 = start + step * i;
            float a1 = start + step * (i + 1);
            float ox0 = cx + (float)Math.cos(a0) * radius,  oy0 = cy + (float)Math.sin(a0) * radius;
            float ox1 = cx + (float)Math.cos(a1) * radius,  oy1 = cy + (float)Math.sin(a1) * radius;
            float ix0 = cx + (float)Math.cos(a0) * inner,   iy0 = cy + (float)Math.sin(a0) * inner;
            float ix1 = cx + (float)Math.cos(a1) * inner,   iy1 = cy + (float)Math.sin(a1) * inner;
            addTriangle(ox0, oy0, ox1, oy1, ix1, iy1, r, g, b, a);
            addTriangle(ox0, oy0, ix1, iy1, ix0, iy0, r, g, b, a);
        }
    }

    /** UV lookup for a glyph's atlas cell. Backed by UiFont's grid position for the char,
     *  not the raw bit pattern anymore — bit patterns are only read at atlas-bake time. */
    private void addChar(char c, float x, float y, float scale, float r, float g, float b, float a) {
        if (fontAtlas == null) return; // atlas not wired yet — no-op rather than crash
        FontAtlas.GlyphUV uv = FontAtlas.uvFor(c);
        float w = 5.0f * scale;
        float h = 7.0f * scale;
        LayerData ld = layers().get(currentLayer);
        ld.addTextVertex(toNdcX(x),     toNdcY(y),     uv.u0(), uv.v0(), r, g, b, a);
        ld.addTextVertex(toNdcX(x + w), toNdcY(y),     uv.u1(), uv.v0(), r, g, b, a);
        ld.addTextVertex(toNdcX(x + w), toNdcY(y + h), uv.u1(), uv.v1(), r, g, b, a);
        ld.addTextVertex(toNdcX(x + w), toNdcY(y + h), uv.u1(), uv.v1(), r, g, b, a);
        ld.addTextVertex(toNdcX(x),     toNdcY(y + h), uv.u0(), uv.v1(), r, g, b, a);
        ld.addTextVertex(toNdcX(x),     toNdcY(y),     uv.u0(), uv.v0(), r, g, b, a);
    }

    public void addTextCentered(String text, float containerX, float containerWidth, float y, float r, float g, float b, float a, float scaleFactor) {
        float effectiveScale = font.scale() * fontScale * Math.max(0.25f, scaleFactor);
        float charWidth = 6.0f * effectiveScale;
        float textWidth = text.length() * charWidth;
        float centeredX = containerX + (containerWidth - textWidth) / 2f;
        addText(text, centeredX, y, r, g, b, a, scaleFactor);
    }

    protected void stickRightOf(Rect anchor, Rect target, float gap) {
        target.set(anchor.x() + anchor.width() + gap, target.y(), target.width(), target.height());
    }

    protected float easeInOut(float t) {
        return t < 0.5f ? 2f * t * t : 1f - (float) Math.pow(-2f * t + 2f, 2) / 2f;
    }

    protected float expoOut(float t) {
        return t >= 1f ? 1f : 1f - (float) Math.pow(2, -10 * t);
    }

    protected float expoIn(float t) {
        return t <= 0f ? 0f : (float) Math.pow(2, 10 * (t - 1));
    }

    public void setUiInput(double[] mouse, boolean mouseDown) {
        this.uiMouse = mouse;
        this.uiMouseDown = mouseDown;
    }

    public float scroll(float current, double delta, float maxScroll) {
        return clamp(current + (float) delta * 1.5f, 0f, maxScroll);
    }

    public float maxScroll(int totalItems, float containerHeight, float itemHeight, float padding) {
        int visible = (int) Math.floor((containerHeight - padding) / itemHeight);
        return Math.max(0, totalItems - visible);
    }

    protected String truncatePath(String path, int maxChars) {
        if (path.length() <= maxChars) return path;
        return "..." + path.substring(path.length() - maxChars + 3);
    }

    public float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private boolean insidePadded(Rect r, double[] mouse, float pad) {
        double mx = mouse[0], my = mouse[1];
        return mx >= r.x() - pad && mx <= r.x() + r.width() + pad
                && my >= r.y() - pad && my <= r.y() + r.height() + pad;
    }

    public boolean inside(Rect rect, double[] mouse) {
        if (rect == null || mouse == null || mouse.length < 2) return false;
        return mouse[0] >= rect.x() && mouse[0] <= rect.x() + rect.width()
                && mouse[1] >= rect.y() && mouse[1] <= rect.y() + rect.height();
    }

    public boolean insideAnyPanel(double[] mouse, Rect... activeRects) {
        for (Rect r : activeRects) {
            if (r != null && inside(r, mouse)) return true;
        }
        return false;
    }

    /** Stateful spring — call once per frame per animated value. Pass in the current
     *  value+velocity (store these per panel/element), get back updated value+velocity.
     *  stiffness: higher = snappier (try 180-260). damping: higher = less bounce (try 12-20). */
    public static float[] springStep(float current, float velocity, float target,
                                     float stiffness, float damping) {
        float dt = Math.min(deltaTime, 0.05f);
        float force = (target - current) * stiffness;
        float dampingForce = velocity * damping;
        float acceleration = force - dampingForce;
        velocity += acceleration * dt;
        current += velocity * dt;
        return new float[]{current, velocity};
    }

    // DRAWING TO SCREEN --------------------------------------------------------------------------------------------

    /**
     * Draws all layers in ascending order (PANELS -> DROPDOWNS -> TOOLTIPS -> ALWAYS_ON_TOP).
     * Within each layer, replays that layer's command list in true call order, binding
     * pipelines/vertex buffers/descriptor sets only when the command type (or, for IMAGE,
     * the texture) actually changes from the previous command.
     */
    public void draw(VkCommandBuffer cmd, int frameIndex) {
        try (MemoryStack stack = stackPush()) {
            currentFrameIndex = frameIndex;
            for (UiLayer l : LAYER_DRAW_ORDER) {
                LayerData ld = layers().get(l);
                if (ld.commands.isEmpty()) continue;

                CommandType boundType = null;
                GpuTexture boundTexture = null;

                for (DrawCommand dc : ld.commands) {
                    switch (dc.type()) {
                        case FLAT -> {
                            if (boundType != CommandType.FLAT) {
                                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, flatColorPipeline.handle());
                                vkCmdBindVertexBuffers(cmd, 0, stack.longs(ld.flatGpuBuffer.handle()), stack.longs(0));
                                boundType = CommandType.FLAT;
                                boundTexture = null;
                            }
                            vkCmdDraw(cmd, dc.vertexCount(), 1, dc.vertexStart(), 0);
                        }
                        case TEXT -> {
                            if (boundType != CommandType.TEXT) {
                                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, textPipeline.handle());
                                vkCmdBindVertexBuffers(cmd, 0, stack.longs(ld.textGpuBuffer.handle()), stack.longs(0));
                                if (fontAtlasDescriptorSet != null) {
                                    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS,
                                            textPipeline.pipelineLayout, 0,
                                            stack.longs(fontAtlasDescriptorSet.handle()), null);
                                }
                                boundType = CommandType.TEXT;
                                boundTexture = null;
                            }
                            vkCmdDraw(cmd, dc.vertexCount(), 1, dc.vertexStart(), 0);
                        }
                        case IMAGE -> {
                            if (boundType != CommandType.IMAGE) {
                                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, uiImagePipeline.handle());
                                vkCmdBindVertexBuffers(cmd, 0, stack.longs(ld.imageGpuBuffer.handle()), stack.longs(0));
                                boundType = CommandType.IMAGE;
                                boundTexture = null; // force descriptor rebind below
                            }
                            if (boundTexture != dc.texture()) {
                                long ds = descriptorFor(dc.texture()).handle();
                                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS,
                                        uiImagePipeline.pipelineLayout, 0, stack.longs(ds), null);
                                boundTexture = dc.texture();
                            }
                            vkCmdDraw(cmd, dc.vertexCount(), 1, dc.vertexStart(), 0);
                        }
                    }
                }
            }
        }
    }

    private void addCorner(float cx, float cy, float radius, float start, float end, float r, float g, float b, float a) {
        float step = (end - start) / CORNER_SEGMENTS;
        for (int i = 0; i < CORNER_SEGMENTS; i++) {
            float a0 = start + step * i;
            float a1 = start + step * (i + 1);
            addTriangle(cx, cy,
                    cx + (float)Math.cos(a0) * radius, cy + (float)Math.sin(a0) * radius,
                    cx + (float)Math.cos(a1) * radius, cy + (float)Math.sin(a1) * radius,
                    r, g, b, a);
        }
    }

    private void addTriangle(float x0, float y0, float x1, float y1, float x2, float y2, float r, float g, float b, float a) {
        addVertex(toNdcX(x0), toNdcY(y0), r, g, b, a);
        addVertex(toNdcX(x1), toNdcY(y1), r, g, b, a);
        addVertex(toNdcX(x2), toNdcY(y2), r, g, b, a);
    }

    private void addVertex(float x, float y, float r, float g, float b, float a) {
        layers().get(currentLayer).addFlatVertex(x, y, r, g, b, a);
    }

    // HELPERS ---------------------------------------------------------------------------------------------------------

    private float toNdcX(float x) { return (x / vulkan.swapchainExtentWidth())  * 2.0f - 1.0f; }
    private float toNdcY(float y) { return 1.0f - (y / vulkan.swapchainExtentHeight()) * 2.0f; }

    // DESCRIPTORS -----------------------------------------------------------------------------------------------------

    private final Map<GpuTexture, DescriptorSetsLayout> imageDescriptorCache = new IdentityHashMap<>();

    private DescriptorSetsLayout descriptorFor(GpuTexture texture) {
        return imageDescriptorCache.computeIfAbsent(texture, uiImagePipeline::descriptorSetFor);
    }

    // FONT ------------------------------------------------------------------------------------------------------------

    public void setFont(UiFont font)           { this.font = font == null ? UiFont.vulkanDefault() : font; }
    public void setFontScale(float fontScale)  { this.fontScale = Math.max(0.25f, fontScale); }

    // CLASSES ---------------------------------------------------------------------------------------------------------

    /**
     * Plain flat-color pipeline for CPU-tessellated shapes (rects, lines, rounded-rect corner
     * fans). No texture, no descriptor set — vertex color goes straight to the fragment shader.
     * Vertex layout: vec2 pos (NDC), vec4 color — 6 floats/vertex, matches LayerData's
     * flatVertices packing exactly.
     */
    public static final class FlatColorPipeline implements AutoCloseable {
        private static final int FLOATS_PER_VERTEX = 6;

        private final VulkanContext ctx;
        private final long pipelineLayout;
        private final long handle;

        public FlatColorPipeline(VulkanContext ctx) {
            this.ctx = ctx;

            try (MemoryStack stack = stackPush();
                 ShaderManager vert = new ShaderManager(ctx, "/shaders/flat_color.vert.spv");
                 ShaderManager frag = new ShaderManager(ctx, "/shaders/flat_color.frag.spv")) {

                VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
                shaderStages.get(0)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                        .stage(VK_SHADER_STAGE_VERTEX_BIT)
                        .module(vert.handle())
                        .pName(stack.UTF8("main"));
                shaderStages.get(1)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                        .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                        .module(frag.handle())
                        .pName(stack.UTF8("main"));

                VkVertexInputBindingDescription.Buffer bindingDesc = VkVertexInputBindingDescription.calloc(1, stack)
                        .binding(0)
                        .stride(FLOATS_PER_VERTEX * Float.BYTES)
                        .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);

                // pos (loc 0, vec2) | color (loc 1, vec4)
                VkVertexInputAttributeDescription.Buffer attrDescs = VkVertexInputAttributeDescription.calloc(2, stack);
                attrDescs.get(0).binding(0).location(0).format(VK_FORMAT_R32G32_SFLOAT).offset(0);
                attrDescs.get(1).binding(0).location(1).format(VK_FORMAT_R32G32B32A32_SFLOAT).offset(2 * Float.BYTES);

                VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO)
                        .pVertexBindingDescriptions(bindingDesc)
                        .pVertexAttributeDescriptions(attrDescs);

                VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                        .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                        .primitiveRestartEnable(false);

                VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                        .x(0).y(0)
                        .width(ctx.swapchainExtentWidth())
                        .height(ctx.swapchainExtentHeight())
                        .minDepth(0.0f)
                        .maxDepth(1.0f);

                VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                        .offset(o -> o.x(0).y(0))
                        .extent(e -> e.width(ctx.swapchainExtentWidth()).height(ctx.swapchainExtentHeight()));

                VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                        .pViewports(viewport)
                        .pScissors(scissor);

                VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                        .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

                VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                        .polygonMode(VK_POLYGON_MODE_FILL)
                        .lineWidth(1.0f)
                        .cullMode(VK_CULL_MODE_NONE)
                        .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE);

                VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                        .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

                VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                        .depthTestEnable(false)
                        .depthWriteEnable(false);

                VkPipelineColorBlendAttachmentState.Buffer colorBlendAttachment = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                        .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                        .blendEnable(true)
                        .srcColorBlendFactor(VK_BLEND_FACTOR_SRC_ALPHA)
                        .dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                        .colorBlendOp(VK_BLEND_OP_ADD)
                        .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                        .dstAlphaBlendFactor(VK_BLEND_FACTOR_ZERO)
                        .alphaBlendOp(VK_BLEND_OP_ADD);

                VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                        .pAttachments(colorBlendAttachment);

                // No descriptor sets at all — plain pipeline layout, no bindings.
                VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO);

                LongBuffer layoutBuf = stack.mallocLong(1);
                int result = vkCreatePipelineLayout(ctx.device(), layoutInfo, null, layoutBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create flat color pipeline layout. VkResult: " + result);
                }
                pipelineLayout = layoutBuf.get(0);

                VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                        .pStages(shaderStages)
                        .pVertexInputState(vertexInput)
                        .pInputAssemblyState(inputAssembly)
                        .pViewportState(viewportState)
                        .pDynamicState(dynamicState)
                        .pRasterizationState(rasterizer)
                        .pMultisampleState(multisampling)
                        .pDepthStencilState(depthStencil)
                        .pColorBlendState(colorBlending)
                        .layout(pipelineLayout)
                        .renderPass(VulkanContext.uiRenderPassHandle())
                        .subpass(0);

                LongBuffer pipelineBuf = stack.mallocLong(1);
                result = vkCreateGraphicsPipelines(ctx.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create flat color pipeline. VkResult: " + result);
                }
                handle = pipelineBuf.get(0);
            }
        }

        public long handle() {
            return handle;
        }

        @Override
        public void close() {
            vkDestroyPipeline(ctx.device(), handle, null);
            vkDestroyPipelineLayout(ctx.device(), pipelineLayout, null);
        }
    }
    public static final class RoundedRectPipeline implements AutoCloseable {
        public static final int FLOATS_PER_VERTEX = 12;

        private final VulkanContext ctx;
        private final long pipelineLayout;
        private final long handle;

        public RoundedRectPipeline(VulkanContext ctx) {
            this.ctx = ctx;

            try (MemoryStack stack = stackPush();
                 ShaderManager vert = new ShaderManager(ctx, "/shaders/rounded_rect.vert.spv");
                 ShaderManager frag = new ShaderManager(ctx, "/shaders/rounded_rect.frag.spv")) {

                VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
                shaderStages.get(0)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                        .stage(VK_SHADER_STAGE_VERTEX_BIT)
                        .module(vert.handle())
                        .pName(stack.UTF8("main"));
                shaderStages.get(1)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                        .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                        .module(frag.handle())
                        .pName(stack.UTF8("main"));

                VkVertexInputBindingDescription.Buffer bindingDesc = VkVertexInputBindingDescription.calloc(1, stack)
                        .binding(0)
                        .stride(FLOATS_PER_VERTEX * Float.BYTES)
                        .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);

                VkVertexInputAttributeDescription.Buffer attrDescs = VkVertexInputAttributeDescription.calloc(6, stack);
                attrDescs.get(0).binding(0).location(0).format(VK_FORMAT_R32G32_SFLOAT).offset(0);
                attrDescs.get(1).binding(0).location(1).format(VK_FORMAT_R32G32B32A32_SFLOAT).offset(2 * Float.BYTES);
                attrDescs.get(2).binding(0).location(2).format(VK_FORMAT_R32G32_SFLOAT).offset(6 * Float.BYTES);
                attrDescs.get(3).binding(0).location(3).format(VK_FORMAT_R32G32_SFLOAT).offset(8 * Float.BYTES);
                attrDescs.get(4).binding(0).location(4).format(VK_FORMAT_R32_SFLOAT).offset(10 * Float.BYTES);
                attrDescs.get(5).binding(0).location(5).format(VK_FORMAT_R32_SFLOAT).offset(11 * Float.BYTES);

                VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO)
                        .pVertexBindingDescriptions(bindingDesc)
                        .pVertexAttributeDescriptions(attrDescs);

                VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                        .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                        .primitiveRestartEnable(false);

                VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                        .x(0).y(0)
                        .width(ctx.swapchainExtentWidth())
                        .height(ctx.swapchainExtentHeight())
                        .minDepth(0.0f)
                        .maxDepth(1.0f);

                VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                        .offset(o -> o.x(0).y(0))
                        .extent(e -> e.width(ctx.swapchainExtentWidth()).height(ctx.swapchainExtentHeight()));

                VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                        .pViewports(viewport)
                        .pScissors(scissor);

                VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                        .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

                VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                        .polygonMode(VK_POLYGON_MODE_FILL)
                        .lineWidth(1.0f)
                        .cullMode(VK_CULL_MODE_NONE)
                        .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE);

                VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                        .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

                VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                        .depthTestEnable(false)
                        .depthWriteEnable(false);

                VkPipelineColorBlendAttachmentState.Buffer colorBlendAttachment = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                        .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                        .blendEnable(true)
                        .srcColorBlendFactor(VK_BLEND_FACTOR_SRC_ALPHA)
                        .dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                        .colorBlendOp(VK_BLEND_OP_ADD)
                        .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                        .dstAlphaBlendFactor(VK_BLEND_FACTOR_ZERO)
                        .alphaBlendOp(VK_BLEND_OP_ADD);

                VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                        .pAttachments(colorBlendAttachment);

                VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO);

                LongBuffer layoutBuf = stack.mallocLong(1);
                int result = vkCreatePipelineLayout(ctx.device(), layoutInfo, null, layoutBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create rounded rect pipeline layout. VkResult: " + result);
                }
                pipelineLayout = layoutBuf.get(0);

                VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                        .pStages(shaderStages)
                        .pVertexInputState(vertexInput)
                        .pInputAssemblyState(inputAssembly)
                        .pViewportState(viewportState)
                        .pDynamicState(dynamicState)
                        .pRasterizationState(rasterizer)
                        .pMultisampleState(multisampling)
                        .pDepthStencilState(depthStencil)
                        .pColorBlendState(colorBlending)
                        .layout(pipelineLayout)
                        .renderPass(VulkanContext.uiRenderPassHandle())
                        .subpass(0);

                LongBuffer pipelineBuf = stack.mallocLong(1);
                result = vkCreateGraphicsPipelines(ctx.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create rounded rect pipeline. VkResult: " + result);
                }
                handle = pipelineBuf.get(0);
            }
        }

        public long handle() {
            return handle;
        }

        @Override
        public void close() {
            vkDestroyPipeline(ctx.device(), handle, null);
            vkDestroyPipelineLayout(ctx.device(), pipelineLayout, null);
        }
    }
    /**
     * Atlas-based text pipeline. One quad per character, UV-mapped into a font atlas texture
     * instead of one filled rect per lit pixel (the old DebugTextPipeline/TextPipeline approach).
     * Vertex layout: vec2 pos (NDC), vec2 uv, vec4 color — 8 floats/vertex.
     * <p>
     * The atlas itself (GpuTexture) is built elsewhere (grid-packed bake of UiFont's glyph
     * bitmaps at startup — not this class's concern) and bound once via descriptorSetFor(),
     * same caching pattern as UIImagePipeline: build once, reuse every frame.
     */
    public static final class TextPipeline implements AutoCloseable {
        private static final int FLOATS_PER_VERTEX = 8;

        public static final List<DescriptorSetsLayout.BindingSpec> BINDING_SPEC = List.of(
                new DescriptorSetsLayout.BindingSpec(0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_SHADER_STAGE_FRAGMENT_BIT)
        );

        private final VulkanContext ctx;
        public final long pipelineLayout;
        private final long handle;
        private final long descriptorSetLayoutHandle;

        public TextPipeline(VulkanContext ctx) {
            this.ctx = ctx;
            this.descriptorSetLayoutHandle = DescriptorSetsLayout.layoutHandle(ctx, BINDING_SPEC);

            try (MemoryStack stack = stackPush();
                 ShaderManager vert = new ShaderManager(ctx, "/shaders/text.vert.spv");
                 ShaderManager frag = new ShaderManager(ctx, "/shaders/text.frag.spv")) {

                VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
                shaderStages.get(0)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                        .stage(VK_SHADER_STAGE_VERTEX_BIT)
                        .module(vert.handle())
                        .pName(stack.UTF8("main"));
                shaderStages.get(1)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                        .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                        .module(frag.handle())
                        .pName(stack.UTF8("main"));

                VkVertexInputBindingDescription.Buffer bindingDesc = VkVertexInputBindingDescription.calloc(1, stack)
                        .binding(0)
                        .stride(FLOATS_PER_VERTEX * Float.BYTES)
                        .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);

                // pos (loc 0, vec2) | uv (loc 1, vec2) | color (loc 2, vec4)
                VkVertexInputAttributeDescription.Buffer attrDescs = VkVertexInputAttributeDescription.calloc(3, stack);
                attrDescs.get(0).binding(0).location(0).format(VK_FORMAT_R32G32_SFLOAT).offset(0);
                attrDescs.get(1).binding(0).location(1).format(VK_FORMAT_R32G32_SFLOAT).offset(2 * Float.BYTES);
                attrDescs.get(2).binding(0).location(2).format(VK_FORMAT_R32G32B32A32_SFLOAT).offset(4 * Float.BYTES);

                VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO)
                        .pVertexBindingDescriptions(bindingDesc)
                        .pVertexAttributeDescriptions(attrDescs);

                VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                        .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                        .primitiveRestartEnable(false);

                VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                        .x(0).y(0)
                        .width(ctx.swapchainExtentWidth())
                        .height(ctx.swapchainExtentHeight())
                        .minDepth(0.0f)
                        .maxDepth(1.0f);

                VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                        .offset(o -> o.x(0).y(0))
                        .extent(e -> e.width(ctx.swapchainExtentWidth()).height(ctx.swapchainExtentHeight()));

                VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                        .pViewports(viewport)
                        .pScissors(scissor);

                VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                        .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

                VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                        .polygonMode(VK_POLYGON_MODE_FILL)
                        .lineWidth(1.0f)
                        .cullMode(VK_CULL_MODE_NONE)
                        .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE);

                VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                        .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

                VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                        .depthTestEnable(false)
                        .depthWriteEnable(false);

                // Standard alpha blending — atlas coverage (text.frag's .r sample) drives alpha,
                // same blend setup as every other UI pipeline here.
                VkPipelineColorBlendAttachmentState.Buffer colorBlendAttachment = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                        .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                        .blendEnable(true)
                        .srcColorBlendFactor(VK_BLEND_FACTOR_SRC_ALPHA)
                        .dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                        .colorBlendOp(VK_BLEND_OP_ADD)
                        .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                        .dstAlphaBlendFactor(VK_BLEND_FACTOR_ZERO)
                        .alphaBlendOp(VK_BLEND_OP_ADD);

                VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                        .pAttachments(colorBlendAttachment);

                VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                        .pSetLayouts(stack.longs(descriptorSetLayoutHandle));

                LongBuffer layoutBuf = stack.mallocLong(1);
                int result = vkCreatePipelineLayout(ctx.device(), layoutInfo, null, layoutBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create text pipeline layout. VkResult: " + result);
                }
                pipelineLayout = layoutBuf.get(0);

                VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                        .pStages(shaderStages)
                        .pVertexInputState(vertexInput)
                        .pInputAssemblyState(inputAssembly)
                        .pViewportState(viewportState)
                        .pDynamicState(dynamicState)
                        .pRasterizationState(rasterizer)
                        .pMultisampleState(multisampling)
                        .pDepthStencilState(depthStencil)
                        .pColorBlendState(colorBlending)
                        .layout(pipelineLayout)
                        .renderPass(VulkanContext.uiRenderPassHandle())
                        .subpass(0);

                LongBuffer pipelineBuf = stack.mallocLong(1);
                result = vkCreateGraphicsPipelines(ctx.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create text pipeline. VkResult: " + result);
                }
                handle = pipelineBuf.get(0);
            }
        }

        public long handle() {
            return handle;
        }

        /**
         * Builds the (single, engine-lifetime) descriptor set binding the font atlas texture.
         * Unlike UIImagePipeline, there's normally only ever one of these — one atlas serves
         * every glyph — so callers should build this once and hold it, not per-string/per-frame.
         */
        public DescriptorSetsLayout descriptorSetFor(GpuTexture atlas) {
            return DescriptorSetsLayout.builder(ctx, BINDING_SPEC)
                    .image(0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                            atlas.imageView(), atlas.sampler(), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .build();
        }

        @Override
        public void close() {
            vkDestroyPipeline(ctx.device(), handle, null);
            vkDestroyPipelineLayout(ctx.device(), pipelineLayout, null);
        }
    }

    /**
     * Pipeline for textured UI quads (icons, asset thumbnails, the asset-preview render target, etc).
     * Vertex layout: vec2 pos (NDC), vec2 uv, float alpha — 5 floats/vertex, matches
     * EditorUiRenderer's imageVertices packing exactly.
     * <p>
     * Descriptor set layout is a single combined-image-sampler at binding 0, fragment stage only —
     * sourced from DescriptorSetsLayout's process-wide layout cache (see BINDING_SPEC below) rather
     * than the old standalone DescriptorSetLayout class, which no longer exists in this engine.
     */
    public static final class UIImagePipeline implements AutoCloseable {
        private static final int FLOATS_PER_VERTEX = 5;

        /** Single binding: combined-image-sampler, fragment stage. Shared by every per-image
         *  DescriptorSetsLayout instance so they all resolve to the same cached VkDescriptorSetLayout. */
        public static final List<DescriptorSetsLayout.BindingSpec> BINDING_SPEC = List.of(
                new DescriptorSetsLayout.BindingSpec(0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_SHADER_STAGE_FRAGMENT_BIT)
        );

        private final VulkanContext ctx;
        public final long pipelineLayout;
        private final long handle;
        private final long descriptorSetLayoutHandle;

        public UIImagePipeline(VulkanContext ctx) {
            this.ctx = ctx;
            this.descriptorSetLayoutHandle = DescriptorSetsLayout.layoutHandle(ctx, BINDING_SPEC);

            try (MemoryStack stack = stackPush();
                 ShaderManager vert = new ShaderManager(ctx, "/shaders/ui_image.vert.spv");
                 ShaderManager frag = new ShaderManager(ctx, "/shaders/ui_image.frag.spv")) {

                VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
                shaderStages.get(0)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                        .stage(VK_SHADER_STAGE_VERTEX_BIT)
                        .module(vert.handle())
                        .pName(stack.UTF8("main"));
                shaderStages.get(1)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                        .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                        .module(frag.handle())
                        .pName(stack.UTF8("main"));

                VkVertexInputBindingDescription.Buffer bindingDesc = VkVertexInputBindingDescription.calloc(1, stack)
                        .binding(0)
                        .stride(FLOATS_PER_VERTEX * Float.BYTES)
                        .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);

                VkVertexInputAttributeDescription.Buffer attrDescs = VkVertexInputAttributeDescription.calloc(3, stack);
                attrDescs.get(0).binding(0).location(0).format(VK_FORMAT_R32G32_SFLOAT).offset(0);
                attrDescs.get(1).binding(0).location(1).format(VK_FORMAT_R32G32_SFLOAT).offset(2 * Float.BYTES);
                attrDescs.get(2).binding(0).location(2).format(VK_FORMAT_R32_SFLOAT).offset(4 * Float.BYTES);

                VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO)
                        .pVertexBindingDescriptions(bindingDesc)
                        .pVertexAttributeDescriptions(attrDescs);

                VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                        .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                        .primitiveRestartEnable(false);

                VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                        .x(0).y(0)
                        .width(ctx.swapchainExtentWidth())
                        .height(ctx.swapchainExtentHeight())
                        .minDepth(0.0f)
                        .maxDepth(1.0f);

                VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                        .offset(o -> o.x(0).y(0))
                        .extent(e -> e.width(ctx.swapchainExtentWidth()).height(ctx.swapchainExtentHeight()));

                VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                        .pViewports(viewport)
                        .pScissors(scissor);

                VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                        .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

                VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                        .polygonMode(VK_POLYGON_MODE_FILL)
                        .lineWidth(1.0f)
                        .cullMode(VK_CULL_MODE_NONE)
                        .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE);

                VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                        .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

                VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                        .depthTestEnable(false)
                        .depthWriteEnable(false);

                VkPipelineColorBlendAttachmentState.Buffer colorBlendAttachment = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                        .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                        .blendEnable(true)
                        .srcColorBlendFactor(VK_BLEND_FACTOR_SRC_ALPHA)
                        .dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                        .colorBlendOp(VK_BLEND_OP_ADD)
                        .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                        .dstAlphaBlendFactor(VK_BLEND_FACTOR_ZERO)
                        .alphaBlendOp(VK_BLEND_OP_ADD);

                VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                        .pAttachments(colorBlendAttachment);

                VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                        .pSetLayouts(stack.longs(descriptorSetLayoutHandle));

                LongBuffer layoutBuf = stack.mallocLong(1);
                int result = vkCreatePipelineLayout(ctx.device(), layoutInfo, null, layoutBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create ui image pipeline layout. VkResult: " + result);
                }
                pipelineLayout = layoutBuf.get(0);

                VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                        .pStages(shaderStages)
                        .pVertexInputState(vertexInput)
                        .pInputAssemblyState(inputAssembly)
                        .pViewportState(viewportState)
                        .pDynamicState(dynamicState)
                        .pRasterizationState(rasterizer)
                        .pMultisampleState(multisampling)
                        .pDepthStencilState(depthStencil)
                        .pColorBlendState(colorBlending)
                        .layout(pipelineLayout)
                        .renderPass(VulkanContext.uiRenderPassHandle())
                        .subpass(0);

                LongBuffer pipelineBuf = stack.mallocLong(1);
                result = vkCreateGraphicsPipelines(ctx.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create ui image pipeline. VkResult: " + result);
                }
                handle = pipelineBuf.get(0);
            }
        }

        public long handle() {
            return handle;
        }

        /**
         * Builds a per-texture descriptor set bound to this pipeline's layout shape.
         * Call once per distinct GpuTexture and cache the result (EditorUiRenderer already
         * does this via imageDescriptorCache) — don't rebuild per frame.
         */
        public DescriptorSetsLayout descriptorSetFor(GpuTexture texture) {
            return DescriptorSetsLayout.builder(ctx, BINDING_SPEC)
                    .image(0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                            texture.imageView(), texture.sampler(), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .build();
        }

        @Override
        public void close() {
            vkDestroyPipeline(ctx.device(), handle, null);
            vkDestroyPipelineLayout(ctx.device(), pipelineLayout, null);
            // descriptorSetLayoutHandle is process-cached by DescriptorSetsLayout.LayoutCache and
            // released via each individual DescriptorSetsLayout.close() call (per-texture, not here).
        }
    }

    // CLOSE -----------------------------------------------------------------------------------------------------------

    protected void closeStage() {}

    @Override
    public void close() {
        closeStage();
        for (Map<UiLayer, LayerData> frameLayers : layersPerFrame) {
            for (LayerData ld : frameLayers.values()) ld.close();
        }
        for (DescriptorSetsLayout sets : imageDescriptorCache.values()) sets.close();
        imageDescriptorCache.clear();
        if (fontAtlasDescriptorSet != null) fontAtlasDescriptorSet.close();
        uiImagePipeline.close();
        textPipeline.close();
        flatColorPipeline.close();
    }
}