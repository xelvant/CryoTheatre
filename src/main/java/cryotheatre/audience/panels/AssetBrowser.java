package cryotheatre.audience.panels;

import cryotheatre.audience.Stage;
import cryotheatre.audience.Wardrobe;
import cryotheatre.core.InputHandler;
import cryotheatre.core.Rect;
import cryotheatre.core.Transform;
import org.joml.Vector3f;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class AssetBrowser {

    Stage stage;
    InputHandler input;

    public AssetBrowser(Stage stage) {
        this.stage = stage;
        this.input = stage.input;
    }

    private static final float CELL_SIZE = 72f;
    private static final float CELL_PADDING = 8f;
    private static final float ICON_SIZE = 40f;
    private static final float BEVEL_FRACTION = 0.045f;

    private static final float TOP_BAR_HEIGHT = 28f;
    private static final float SEARCH_CLEAR_WIDTH = 24f;
    private static final float LETTER_RAIL_WIDTH = 14f;

    public enum SortKey { NAME, ADDED, SIZE }

    private SortKey sortKey = SortKey.NAME;
    private boolean ascending = true;
    private boolean sortMenuOpen = false;

    private String searchQuery = "";
    private boolean searchFocused = false;

    private String selectedShortId = null;

    private boolean clickWasDown = false;

    // drag & drop: press is armed on a cell click-down; becomes a drag past a small movement
    // threshold, otherwise resolves into a plain click (open the property flyout) on release.
    private String pressShortId = null;
    private double pressX = 0;
    private double pressY = 0;
    private boolean dragArmed = false;
    private boolean dragging = false;
    private String dragShortId = null;

    // right-click context menu on an asset card
    private boolean cardMenuOpen = false;
    private String cardMenuShortId = null;
    private float cardMenuX = 0f;
    private float cardMenuY = 0f;
    private boolean cardMenuClickWasDown = false;

    private float scrollOffset = 0f;
    private float scrollTarget = 0f;

    // shortId -> filesystem-derived "added" timestamp, since AssetMetadata has no field for this
    private final Map<String, Long> addedTimeCache = new HashMap<>();

    public void drawAssetBrowser() {
        Rect panel = Stage.Panel.ASSETS.rect;

        boolean mouseDown = input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !clickWasDown;
        boolean releasedNow = !mouseDown && clickWasDown;
        clickWasDown = mouseDown;

        boolean confirmOpen = stage.isConfirmOpen();
        boolean blocked = stage.anyModalOpen() || cardMenuOpen;

        if (selectedShortId != null && stage.engine.wardrobe.catalogEntry(selectedShortId) == null) {
            selectedShortId = null;
        }

        List<Wardrobe.AssetMetadata> catalog = new ArrayList<>(stage.engine.wardrobe.catalog);

        // --- SEARCH FILTER ---
        if (!searchQuery.isEmpty()) {
            String q = searchQuery.toLowerCase();
            catalog.removeIf(m -> !m.name().toLowerCase().contains(q));
        }

        // --- SORT ---
        catalog.sort((a, b) -> {
            int cmp = switch (sortKey) {
                case NAME -> a.name().compareToIgnoreCase(b.name());
                case ADDED -> Long.compare(addedTime(a), addedTime(b));
                case SIZE -> Integer.compare(a.triangles(), b.triangles());
            };
            return ascending ? cmp : -cmp;
        });

        drawTopBar(panel, clickedNow, blocked);

        float gridTop = panel.y() + TOP_BAR_HEIGHT;
        Rect gridArea = new Rect(panel.x(), gridTop, panel.width(), panel.height() - TOP_BAR_HEIGHT);

        boolean showLetterRail = sortKey == SortKey.NAME && !catalog.isEmpty() && searchQuery.isEmpty();
        float gridX = gridArea.x();
        float gridWidth = gridArea.width();

        if (catalog.isEmpty()) {
            stage.addText(searchQuery.isEmpty() ? "No assets found" : "No matches",
                    gridArea.x() + 8f, gridArea.y() + gridArea.height() / 2f - 4f,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.5f, 0.76f);
            return;
        }

        float cellStride = CELL_SIZE + CELL_PADDING;
        int columns = Math.max(1, (int) ((gridWidth - CELL_PADDING) / cellStride));
        int rows = (catalog.size() + columns - 1) / columns;

        float contentHeight = rows * cellStride;
        float viewHeight = gridArea.height() - CELL_PADDING * 2f;
        float bevelHeight = gridArea.height() * BEVEL_FRACTION;
        float maxScrollActual = Math.max(0f, contentHeight - viewHeight + bevelHeight);

        boolean hoveredGrid = stage.inside(gridArea, input.mouseHovered);
        if (hoveredGrid && !sortMenuOpen && !blocked) {
            double wheel = input.consumeScrollY();
            scrollTarget = stage.clamp(scrollTarget + (float) (-wheel) * 28f, 0f, maxScrollActual);
        }
        scrollTarget = stage.clamp(scrollTarget, 0f, maxScrollActual);
        float scrollDelta = scrollTarget - scrollOffset;
        if (Math.abs(scrollDelta) < 0.05f) {
            scrollOffset = scrollTarget;
        } else {
            scrollOffset += scrollDelta * 0.35f;
        }

        float topBound = gridArea.y();
        float bottomBound = gridArea.y() + gridArea.height();

        // tracks, per visible row, the first cell's letter + its on-screen Y — feeds the rail
        Map<Character, Float> letterMarkers = new LinkedHashMap<>();

        for (int i = 0; i < catalog.size(); i++) {
            Wardrobe.AssetMetadata meta = catalog.get(i);

            int col = i % columns;
            int row = i / columns;

            float baseCellX = gridX + CELL_PADDING + col * cellStride;
            float baseCellY = gridArea.y() + CELL_PADDING + bevelHeight + row * cellStride - scrollOffset;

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

            boolean hovered = intrusion < 0.6f && !sortMenuOpen
                    && stage.inside(new Rect(cellX, baseCellY, CELL_SIZE, CELL_SIZE), input.mouseHovered);
            boolean selected = meta.shortId().equals(selectedShortId);

            if (clickedNow && hovered && !confirmOpen && !blocked && !sortMenuOpen) {
                dragArmed = true;
                pressShortId = meta.shortId();
                pressX = input.mouseHovered[0];
                pressY = input.mouseHovered[1];
                selectedShortId = meta.shortId();
            }

            if (input.consumeRightClick() && !confirmOpen && !blocked && hovered) {
                cardMenuOpen = true;
                cardMenuShortId = meta.shortId();
                cardMenuX = (float) input.mouseHovered[0];
                cardMenuY = (float) input.mouseHovered[1];
                cardMenuClickWasDown = input.LEFT_CLICK;
            }

            float bgAlpha = (selected ? 0.5f : (hovered ? 0.35f : 0.2f)) * alpha;
            stage.fillRoundRect(cellRect, 6f, stage.t, Stage.BG, bgAlpha);
            stage.drawRoundRect(cellRect, 6f, selected ? 2.0f : 1.0f, stage.t,
                    selected ? Stage.ACCENT : Stage.BORDER, (selected ? 1.0f : 0.6f) * alpha);

            float iconSize = ICON_SIZE * squash;
            float iconX = cellX + (CELL_SIZE - iconSize) / 2f;
            float iconY = cellY + 6f * squash;

            cryotheatre.vulkan.GpuTexture thumb = stage.engine.renderer.getOrQueueThumbnail(meta.shortId());
            if (thumb != null) {
                stage.drawImage(thumb, iconX, iconY, iconSize, iconSize, 0.95f * alpha);
            } else {
                float typeR, typeG, typeB;
                switch (meta.type()) {
                    case MODEL -> { typeR = 0.55f; typeG = 0.35f; typeB = 0.85f; }
                    case TEXTURE -> { typeR = 0.35f; typeG = 0.65f; typeB = 0.85f; }
                    case MATERIAL -> { typeR = 0.85f; typeG = 0.55f; typeB = 0.30f; }
                    case LIGHT -> { typeR = 0.95f; typeG = 0.85f; typeB = 0.30f; }
                    case AUDIO -> { typeR = 0.35f; typeG = 0.85f; typeB = 0.55f; }
                    case SCRIPT -> { typeR = 0.85f; typeG = 0.35f; typeB = 0.55f; }
                    default -> { typeR = 0.6f; typeG = 0.6f; typeB = 0.6f; }
                }
                stage.fillRoundRect(iconX, iconY, iconSize, iconSize, 4f * squash, typeR, typeG, typeB, 0.85f * alpha);
            }

            if (alpha > 0.35f) {
                String label = truncateLabel(meta.name(), 10);
                float textScale = 0.6f * Math.max(0.4f, squash);
                stage.addText(label, cellX + 4f, cellY + cellH - 12f * squash,
                        stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], alpha, textScale);
            }
        }

        if (showLetterRail) {
            drawLetterRail(gridArea, letterMarkers);
        }

        handleDragAndDrop(mouseDown, releasedNow, confirmOpen || blocked);

        if (sortMenuOpen) {
            drawSortMenu(panel, clickedNow);
        }
        if (cardMenuOpen) {
            drawCardContextMenu(clickedNow);
        }
    }

    // --- DRAG & DROP: ghost placement preview ---

    private void handleDragAndDrop(boolean mouseDown, boolean releasedNow, boolean confirmOpen) {
        if (confirmOpen) {
            if (releasedNow) {
                dragArmed = false;
                pressShortId = null;
            }
            if (dragging) {
                dragging = false;
                dragShortId = null;
                stage.engine.renderer.clearDragGhost();
            }
            return;
        }

        if (dragging && releasedNow) {
            doDrop(dragShortId);
            dragging = false;
            dragShortId = null;
            stage.engine.renderer.clearDragGhost();
            return;
        }

        if (dragArmed && !dragging && mouseDown
                && stage.engine.wardrobe.lifecycleOf(pressShortId) != Wardrobe.Lifecycle.UNLOADED) {
            double dx = input.mouseHovered[0] - pressX;
            double dy = input.mouseHovered[1] - pressY;
            if (dx * dx + dy * dy > 36.0) {
                dragging = true;
                dragShortId = pressShortId;
                dragArmed = false;
            }
        }

        if (dragging && dragShortId != null) {
            if (isOverViewport()) {
                Vector3f pos = stage.engine.renderer.raycastGroundPlane(input.mouseHovered[0], input.mouseHovered[1]);
                if (pos != null) {
                    stage.engine.renderer.setDragGhost(dragShortId, pos);
                } else {
                    stage.engine.renderer.clearDragGhost();
                }
            } else {
                stage.engine.renderer.clearDragGhost();
            }
        }

        if (!dragging && dragArmed && releasedNow) {
            stage.assetProperties.openFor(pressShortId);
            dragArmed = false;
            pressShortId = null;
        }
    }

    private boolean isOverViewport() {
        for (Stage.Panel panel : new Stage.Panel[] {
                Stage.Panel.TOOLBAR, Stage.Panel.ASSETS, Stage.Panel.INSPECTOR,
                Stage.Panel.OPTIONS, Stage.Panel.TERMINAL }) {
            if (stage.inside(panel.rect, input.mouseHovered)) return false;
        }
        return true;
    }

    private void doDrop(String shortId) {
        if (shortId == null) return;
        Wardrobe wardrobe = stage.engine.wardrobe;
        Vector3f pos = stage.engine.renderer.ghostWorldPosition();
        if (pos == null) return;

        Wardrobe.Lifecycle lifecycle = wardrobe.lifecycleOf(shortId);
        if (lifecycle == Wardrobe.Lifecycle.IN_SCENE) {
            Wardrobe.AssetMetadata meta = wardrobe.catalogEntry(shortId);
            String name = meta != null ? meta.name() : shortId;
            stage.showConfirm("Spawn Duplicate",
                    "'" + name + "' is already in the scene. Spawn another copy here?",
                    () -> selectAfterSpawn(wardrobe.spawnFromCatalog(shortId, new Transform().position(pos.x, pos.y, pos.z))));
        } else {
            selectAfterSpawn(wardrobe.spawnFromCatalog(shortId, new Transform().position(pos.x, pos.y, pos.z)));
        }
    }

    private void selectAfterSpawn(Wardrobe.Actor spawned) {
        if (spawned != null) stage.setSelectedActor(spawned);
    }

    // --- TOP BAR: search field + delete X + sort button ---

    private static final float SORT_BUTTON_SIZE = TOP_BAR_HEIGHT - 4f;
    private static final float DELETE_BUTTON_SIZE = TOP_BAR_HEIGHT - 4f;
    private static final float TOP_BAR_SIDE_MARGIN = 10f;
    private static final float TOP_BAR_ELEMENT_GAP = 6f;
    private Rect sortButtonRect;

    private void drawTopBar(Rect panel, boolean clickedNow, boolean blocked) {
        float barY = panel.y() + 8f;
        float barHeight = TOP_BAR_HEIGHT - 4f;

        float searchFieldWidth = 130f;
        float groupWidth = searchFieldWidth + 2f + SEARCH_CLEAR_WIDTH + TOP_BAR_ELEMENT_GAP
                + DELETE_BUTTON_SIZE + TOP_BAR_ELEMENT_GAP + SORT_BUTTON_SIZE;
        float availableWidth = panel.width() - TOP_BAR_SIDE_MARGIN * 2f;
        if (groupWidth > availableWidth) {
            searchFieldWidth = Math.max(20f, availableWidth - (2f + SEARCH_CLEAR_WIDTH + TOP_BAR_ELEMENT_GAP
                    + DELETE_BUTTON_SIZE + TOP_BAR_ELEMENT_GAP + SORT_BUTTON_SIZE));
            groupWidth = availableWidth;
        }

        float groupX = panel.x() + (panel.width() - groupWidth) / 2f;

        Rect searchRect = new Rect(groupX, barY, searchFieldWidth, barHeight);
        Rect clearRect = new Rect(groupX + searchFieldWidth + 2f, barY, SEARCH_CLEAR_WIDTH, barHeight);
        Rect deleteRect = new Rect(clearRect.x() + SEARCH_CLEAR_WIDTH + TOP_BAR_ELEMENT_GAP, barY, DELETE_BUTTON_SIZE, barHeight);
        float sortBtnX = deleteRect.x() + DELETE_BUTTON_SIZE + TOP_BAR_ELEMENT_GAP;
        sortButtonRect = new Rect(sortBtnX, barY, SORT_BUTTON_SIZE, barHeight);

        boolean searchHovered = stage.inside(searchRect, input.mouseHovered);
        if (clickedNow && !blocked) {
            searchFocused = searchHovered;
        }

        stage.fillRoundRect(searchRect, 4f, stage.t, Stage.BG, searchFocused ? 0.5f : 0.3f);
        stage.drawRoundRect(searchRect, 4f, searchFocused ? 2.2f : 1.8f, stage.t,
                searchFocused ? Stage.ACCENT : Stage.BORDER, searchFocused ? 1.0f : 0.9f);

        if (searchFocused && !stage.anyModalOpen()) {
            String typed = input.consumeTyped();
            if (!typed.isEmpty()) {
                searchQuery += typed;
            }
            if (input.consumeBackspace() && !searchQuery.isEmpty()) {
                searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
            }
            if (input.consumeEnterPressed()) {
                searchFocused = false;
            }
        }

        String displayText = searchQuery.isEmpty() && !searchFocused ? "Search..." : searchQuery;
        float textAlpha = searchQuery.isEmpty() && !searchFocused ? 0.4f : 1.0f;
        stage.addText(displayText, searchRect.x() + 6f, searchRect.y() + barHeight / 2f - 4f,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], textAlpha, 0.65f);

        boolean clearHovered = !searchQuery.isEmpty() && stage.inside(clearRect, input.mouseHovered);
        if (!searchQuery.isEmpty()) {
            stage.fillRoundRect(clearRect, 4f, stage.t, Stage.BG, clearHovered ? 0.5f : 0.25f);
            stage.drawRoundRect(clearRect, 4f, 1.8f, stage.t, Stage.BORDER, 0.9f);
            stage.addText("x", clearRect.x() + clearRect.width() / 2f - 4f, clearRect.y() + barHeight / 2f - 4f,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.8f, 0.65f);
            if (clickedNow && clearHovered) {
                searchQuery = "";
            }
        }

        boolean sortHovered = stage.inside(sortButtonRect, input.mouseHovered);
        stage.fillRoundRect(sortButtonRect, 4f, stage.t, Stage.BG, sortMenuOpen ? 0.6f : (sortHovered ? 0.45f : 0.3f));
        stage.drawRoundRect(sortButtonRect, 4f, sortMenuOpen ? 2.2f : 1.8f, stage.t,
                sortMenuOpen ? Stage.ACCENT : Stage.BORDER, sortMenuOpen ? 1.0f : 0.9f);
        stage.addText("S", sortButtonRect.x() + sortButtonRect.width() / 2f - 4f, sortButtonRect.y() + barHeight / 2f - 4f,
                stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 1f, 0.65f);

        if (clickedNow && sortHovered) {
            sortMenuOpen = !sortMenuOpen;
        } else if (clickedNow && sortMenuOpen && !sortHovered) {}

        // delete X: single card-selection delete. Glows when a card is selected.
        boolean deleteSelected = selectedShortId != null;
        boolean deleteHovered = deleteSelected && stage.inside(deleteRect, input.mouseHovered);
        stage.fillRoundRect(deleteRect, 4f, stage.t, Stage.BG, deleteSelected ? 0.55f : 0.25f);
        stage.drawRoundRect(deleteRect, 4f, deleteSelected ? 2.2f : 1.5f, stage.t,
                deleteSelected ? Stage.ACCENT : Stage.BORDER, deleteSelected ? 1.0f : 0.7f);
        float xr = deleteSelected ? stage.t[Stage.ACCENT] : stage.t[Stage.TEXT];
        float xg = deleteSelected ? stage.t[Stage.ACCENT + 1] : stage.t[Stage.TEXT + 1];
        float xb = deleteSelected ? stage.t[Stage.ACCENT + 2] : stage.t[Stage.TEXT + 2];
        stage.addText("X", deleteRect.x() + deleteRect.width() / 2f - 4f, deleteRect.y() + barHeight / 2f - 4f,
                xr, xg, xb, deleteSelected ? 1f : 0.5f, 0.65f);

        if (clickedNow && deleteHovered && !blocked) {
            Wardrobe.AssetMetadata meta = stage.engine.wardrobe.catalogEntry(selectedShortId);
            String name = meta != null ? meta.name() : selectedShortId;
            stage.showConfirm("Delete Asset",
                    "'" + name + "' and every instance of it will be deleted from this project. This cannot be undone.",
                    () -> {
                        stage.engine.wardrobe.deleteAsset(selectedShortId);
                        if (stage.selectedActor != null
                                && selectedShortId.equals(stage.selectedActor.shortId())) {
                            stage.setSelectedActor(null);
                        }
                        selectedShortId = null;
                    });
        }
    }

    // --- SORT DROPDOWN ---

    private void drawSortMenu(Rect panel, boolean clickedNow) {
        float menuW = 130f;
        float rowH = 22f;
        int rowCount = SortKey.values().length;
        float menuH = rowH * rowCount;

        float menuX = sortButtonRect.x() + sortButtonRect.width() - menuW;
        float menuY = sortButtonRect.y() + sortButtonRect.height() + 2f;
        Rect menuRect = new Rect(menuX, menuY, menuW, menuH);

        stage.withLayer(cryotheatre.core.EditorUiRenderer.UiLayer.DROPDOWNS, () -> {
            stage.fillRoundRect(menuRect, 6f, stage.t, Stage.BG, 0.95f);
            stage.drawRoundRect(menuRect, 6f, 1.5f, stage.t, Stage.BORDER, 1.0f);

            SortKey[] keys = SortKey.values();
            for (int i = 0; i < keys.length; i++) {
                SortKey key = keys[i];
                float rowY = menuY + i * rowH;
                Rect rowRect = new Rect(menuX, rowY, menuW - 20f, rowH);
                Rect arrowRect = new Rect(menuX + menuW - 20f, rowY, 20f, rowH);

                boolean rowHovered = stage.inside(rowRect, input.mouseHovered);
                boolean arrowHovered = stage.inside(arrowRect, input.mouseHovered);
                boolean isCurrent = sortKey == key;

                if (rowHovered) {
                    stage.fillRoundRect(rowRect.x(), rowRect.y(), rowRect.width() + 20f, rowH, 0f,
                            stage.t, Stage.HOVER, 0.4f);
                }

                String label = switch (key) {
                    case NAME -> "Name";
                    case ADDED -> "Added";
                    case SIZE -> "Size";
                };
                stage.addText(label, rowRect.x() + 8f, rowRect.y() + rowH / 2f - 4f,
                        stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2],
                        isCurrent ? 1.0f : 0.75f, 0.65f);

                if (isCurrent) {
                    String arrow = ascending ? ">" : "<";
                    stage.addText(arrow, arrowRect.x() + 6f, arrowRect.y() + rowH / 2f - 4f,
                            stage.t[Stage.ACCENT], stage.t[Stage.ACCENT + 1], stage.t[Stage.ACCENT + 2], 1.0f, 0.65f);
                }

                if (clickedNow && arrowHovered && isCurrent) {
                    ascending = !ascending;
                } else if (clickedNow && rowHovered) {
                    sortKey = key;
                }
            }
        });

        boolean insideMenu = stage.inside(menuRect, input.mouseHovered);
        boolean insideButton = sortButtonRect != null && stage.inside(sortButtonRect, input.mouseHovered);
        if (clickedNow && !insideMenu && !insideButton) {
            sortMenuOpen = false;
        }
    }

    // --- LETTER RAIL ---

    private void drawLetterRail(Rect gridArea, Map<Character, Float> letterMarkers) {
        for (Map.Entry<Character, Float> entry : letterMarkers.entrySet()) {
            float y = entry.getValue();
            if (y < gridArea.y() || y > gridArea.y() + gridArea.height()) continue;
            stage.addText(String.valueOf(entry.getKey()), gridArea.x() + 2f, y + 4f,
                    stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2], 0.6f, 0.55f);
        }
    }

    // --- HELPERS ---

    private long addedTime(Wardrobe.AssetMetadata meta) {
        return addedTimeCache.computeIfAbsent(meta.shortId(), id -> {
            try {
                Path metaPath = Path.of("src/main/resources/cryometadata", meta.name(), meta.name() + ".meta");
                if (Files.exists(metaPath)) {
                    return Files.getLastModifiedTime(metaPath).toMillis();
                }
            } catch (Exception ignored) {}
            return 0L;
        });
    }

    private void drawCardContextMenu(boolean clickedNow) {
        if (cardMenuShortId == null || stage.engine.wardrobe.catalogEntry(cardMenuShortId) == null) {
            cardMenuOpen = false;
            return;
        }
        if (input.ESC) {
            cardMenuOpen = false;
            return;
        }

        String[] labels = { "Open in Particle" };
        float menuW = 170f;
        float itemH = 26f;
        float menuH = itemH * labels.length;
        float mx = stage.clamp(cardMenuX, 0f, stage.engine.window.getWidth() - menuW);
        float my = stage.clamp(cardMenuY, 0f, stage.engine.window.getHeight() - menuH);
        Rect menuRect = new Rect(mx, my, menuW, menuH);

        boolean mouseDown = input.LEFT_CLICK;
        boolean clicked = mouseDown && !cardMenuClickWasDown;
        cardMenuClickWasDown = mouseDown;

        stage.withLayer(cryotheatre.core.EditorUiRenderer.UiLayer.ALWAYS_ON_TOP, () -> {
            stage.fillRoundRect(menuRect, 8f, stage.t, Stage.BG, 0.97f);
            stage.drawRoundRect(menuRect, 8f, 2f, stage.t, Stage.BORDER, 1f);

            float y = my;
            for (String label : labels) {
                Rect item = new Rect(mx + 6f, y, menuW - 12f, itemH);
                boolean hovered = stage.inside(item, input.mouseHovered);
                if (hovered) {
                    stage.fillRoundRect(item, 4f, stage.t, Stage.BG, 0.45f);
                    stage.drawRoundRect(item, 4f, 2f, stage.t, Stage.ACCENT, 1f);
                }
                stage.addText(label, mx + 14f, y + 6f,
                        stage.t[Stage.TEXT], stage.t[Stage.TEXT + 1], stage.t[Stage.TEXT + 2],
                        hovered ? 1f : 0.8f, 0.62f);
                if (clicked && hovered) {
                    cardMenuOpen = false;
                    handleCardMenuItem(label, cardMenuShortId);
                    return;
                }
                y += itemH;
            }
        });

        if (clicked && !stage.inside(menuRect, input.mouseHovered)) {
            cardMenuOpen = false;
        }
    }

    private void handleCardMenuItem(String label, String shortId) {
        if (label.equals("Open in Particle")) {
            openInParticle(shortId);
        }
    }

    private void openInParticle(String shortId) {
        Wardrobe.AssetMetadata meta = stage.engine.wardrobe.catalogEntry(shortId);
        String name = meta != null ? meta.name() : shortId;
        Wardrobe.Lifecycle lifecycle = stage.engine.wardrobe.lifecycleOf(shortId);

        if (lifecycle == Wardrobe.Lifecycle.UNLOADED) {
            stage.showConfirm("Open in Particle",
                    "'" + name + "' is not loaded. Load it and pull it into Particles?",
                    () -> {
                        stage.engine.wardrobe.loadToGpu(shortId);
                        stage.particlesPanel.createParticleFromAsset(shortId);
                        stage.tabs.setSelectedTabIndex(1);
                    });
        } else {
            stage.particlesPanel.createParticleFromAsset(shortId);
            stage.tabs.setSelectedTabIndex(1);
        }
    }

    private float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private String truncateLabel(String name, int maxChars) {
        if (name.length() <= maxChars) return name;
        return name.substring(0, maxChars - 1) + "...";
    }

    public String getSelectedShortId() {
        return selectedShortId;
    }

    public void clearSelection() {
        selectedShortId = null;
    }

    public boolean isSearchFocused() {
        return searchFocused;
    }
}