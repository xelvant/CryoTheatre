package cryotheatre.audience.panels;

import cryotheatre.audience.Stage;
import cryotheatre.core.EditorUiRenderer.UiLayer;
import cryotheatre.core.Rect;
import cryotheatre.project.ProjectManager;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class FileBrowser {

    public enum Mode {
        ALL,
        EXPORT
    }

    private static final float ROW_H = 24f;
    private static final float DIALOG_W = 820f;
    private static final float DIALOG_H = 580f;

    private final Stage stage;

    private Mode mode = Mode.ALL;
    private boolean open = false;

    private final List<Path> roots = new ArrayList<>();
    private final List<Path> dirs = new ArrayList<>();
    private final List<Path> files = new ArrayList<>();
    private final List<Path> others = new ArrayList<>();

    private final StringBuilder nameBuffer = new StringBuilder();

    private Path currentDir;
    private Path selected;
    private float scroll;
    private boolean clickWasDown;
    private Path lastClickTarget;
    private long lastClickTime;

    public FileBrowser(Stage stage) {
        this.stage = stage;
    }

    public void open(Mode mode) {
        this.mode = mode;
        open = true;
        selected = null;
        scroll = 0f;
        lastClickTarget = null;
        nameBuffer.setLength(0);
        clickWasDown = stage.input.LEFT_CLICK;
        roots.clear();
        for (Path r : FileSystems.getDefault().getRootDirectories()) {
            roots.add(r);
        }
        navigateTo(Paths.get(System.getProperty("user.home")));
    }

    public void openAt(Mode mode, Path dir) {
        open(mode);
        navigateTo(dir);
    }

    public void close() {
        open = false;
    }

    public boolean isOpen() {
        return open;
    }

    public static boolean isImportable(Path path) {
        String n = path.getFileName().toString().toLowerCase();
        return n.endsWith(".glb") || n.endsWith(".gltf") || n.endsWith(".obj")
                || n.endsWith(".zip") || n.endsWith(".ctscene");
    }

    private void navigateTo(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return;
        currentDir = dir;
        dirs.clear();
        files.clear();
        others.clear();
        try (var stream = Files.list(dir)) {
            stream.forEach(p -> {
                try {
                    if (Files.isDirectory(p)) dirs.add(p);
                    else if (mode == Mode.EXPORT || !isImportable(p)) others.add(p);
                    else files.add(p);
                } catch (Exception ignored) { }
            });
        } catch (IOException e) {
            e.printStackTrace();
        }
        Comparator<Path> byName = (a, b) -> a.getFileName().toString()
                .compareToIgnoreCase(b.getFileName().toString());
        dirs.sort(byName);
        files.sort(byName);
        others.sort(byName);
        scroll = 0f;
        selected = null;
    }

    private void up() {
        Path parent = currentDir == null ? null : currentDir.getParent();
        if (parent != null && Files.isDirectory(parent)) {
            navigateTo(parent);
        } else {
            Path home = Paths.get(System.getProperty("user.home"));
            if (Files.isDirectory(home)) navigateTo(home);
        }
    }

    private void confirmImport(Path file) {
        if (file == null) return;
        String n = file.getFileName().toString().toLowerCase();
        if (n.endsWith(".ctscene")) {
            stage.importSceneFile(file);
        } else {
            stage.importPaths(List.of(file));
        }
        close();
    }

    private void exportCurrent() {
        if (currentDir == null) return;
        String name = nameBuffer.toString().trim();
        if (name.isEmpty()) return;
        String base = name.toLowerCase(Locale.ROOT).endsWith(".ctscene") ? name : name + ".ctscene";
        try {
            ProjectManager.instance().exportScene(currentDir.resolve(base));
            stage.capturePreviewForCurrentProject();
            close();
        } catch (Exception e) {
            e.printStackTrace();
            stage.showConfirm("Export Scene", "Failed: " + e.getMessage(), null);
        }
    }

    private static boolean isNameChar(char c) {
        if (c < 32) return false;
        return "\\/:*?\"<>|".indexOf(c) < 0;
    }

    private String nameOf(Path p) {
        Path fn = p.getFileName();
        return fn == null ? p.toString() : fn.toString();
    }

    private String truncate(String s, int max) {
        if (s.length() <= max) return s;
        return s.substring(0, Math.max(0, max - 3)) + "...";
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : Math.min(v, hi);
    }

    public void draw() {
        if (!open) return;

        boolean mouseDown = stage.input.LEFT_CLICK;
        boolean clickedNow = mouseDown && !clickWasDown;
        clickWasDown = mouseDown;

        if (mode == Mode.EXPORT) {
            String typed = stage.input.consumeTyped();
            for (int i = 0; i < typed.length(); i++) {
                char c = typed.charAt(i);
                if (c == '\n' || c == '\r') {
                    exportCurrent();
                    return;
                }
                if (isNameChar(c)) nameBuffer.append(c);
            }
            if (stage.input.consumeBackspace() && nameBuffer.length() > 0) {
                nameBuffer.deleteCharAt(nameBuffer.length() - 1);
            }
            if (stage.input.consumeEnterPressed()) {
                exportCurrent();
                return;
            }
        }

        float w = stage.engine.window.getWidth();
        float h = stage.engine.window.getHeight();
        float[] t = stage.t;
        float dx = (w - DIALOG_W) / 2f;
        float dy = (h - DIALOG_H) / 2f;
        Rect dialog = new Rect(dx, dy, DIALOG_W, DIALOG_H);

        stage.withLayer(UiLayer.ALWAYS_ON_TOP, () -> {
            stage.fillRoundRect(0f, 0f, w, h, 0f, t, Stage.BG, 0.5f);
            stage.fillRoundRect(dialog, 10f, t, Stage.BG, 0.97f);
            stage.drawRoundRect(dialog, 10f, 2f, t, Stage.BORDER, 1f);

            float cx = dx + 16f;

            stage.addText(mode == Mode.EXPORT ? "EXPORT SCENE" : "IMPORT", cx, dy + 10f,
                    t[Stage.TEXT], t[Stage.TEXT + 1], t[Stage.TEXT + 2], 1f, 0.8f);
            stage.drawLine(cx, dy + 32f, dx + DIALOG_W - 16f, dy + 32f, 1f,
                    t[Stage.BORDER], t[Stage.BORDER + 1], t[Stage.BORDER + 2], 1f);

            float y = dy + 40f;
            for (Path r : roots) {
                String label = truncate(nameOf(r), 8);
                float bw = 64f;
                Rect btn = new Rect(cx, y, bw, 20f);
                boolean hovered = stage.inside(btn, stage.input.mouseHovered);
                stage.fillRoundRect(btn, 4f, t, Stage.BG, hovered ? 0.45f : 0.25f);
                stage.drawRoundRect(btn, 4f, 1.5f, t, Stage.BORDER, 1f);
                stage.addTextCentered(label, cx, bw, y + 6f,
                        t[Stage.TEXT], t[Stage.TEXT + 1], t[Stage.TEXT + 2], 1f, 0.5f);
                if (clickedNow && hovered) navigateTo(r);
                cx += bw + 6f;
            }

            String[] shortcuts = { "Desktop", "Documents", "Downloads" };
            for (String s : shortcuts) {
                float bw = 80f;
                Rect btn = new Rect(cx, y, bw, 20f);
                boolean hovered = stage.inside(btn, stage.input.mouseHovered);
                stage.fillRoundRect(btn, 4f, t, Stage.BG, hovered ? 0.45f : 0.25f);
                stage.drawRoundRect(btn, 4f, 1.5f, t, Stage.BORDER, 1f);
                stage.addTextCentered(s, cx, bw, y + 6f,
                        t[Stage.TEXT], t[Stage.TEXT + 1], t[Stage.TEXT + 2], 1f, 0.5f);
                if (clickedNow && hovered) {
                    Path target = Paths.get(System.getProperty("user.home"), s);
                    if (Files.isDirectory(target)) navigateTo(target);
                }
                cx += bw + 6f;
            }
            cx = dx + 16f;

            float navY = y + 26f;
            Rect upBtn = new Rect(cx, navY, 40f, 22f);
            boolean upHovered = stage.inside(upBtn, stage.input.mouseHovered);
            stage.fillRoundRect(upBtn, 4f, t, Stage.BG, upHovered ? 0.45f : 0.25f);
            stage.drawRoundRect(upBtn, 4f, 1.5f, t, Stage.BORDER, 1f);
            stage.addTextCentered("..", cx, 40f, navY + 6f,
                    t[Stage.TEXT], t[Stage.TEXT + 1], t[Stage.TEXT + 2], 1f, 0.5f);
            if (clickedNow && upHovered) up();

            String pathText = truncate(currentDir == null ? "" : currentDir.toString().replace('\\', '/'), 70);
            stage.addText(pathText, cx + 48f, navY + 6f,
                    t[Stage.TEXT], t[Stage.TEXT + 1], t[Stage.TEXT + 2], 0.85f, 0.5f);

            float listY = navY + 30f;
            float listH = dy + DIALOG_H - 62f - listY;
            Rect listRect = new Rect(dx + 8f, listY, DIALOG_W - 16f, listH);

            int totalRows = dirs.size() + files.size() + others.size();
            float maxScroll = Math.max(0f, totalRows * ROW_H - listH);
            if (stage.inside(listRect, stage.input.mouseHovered)) {
                double wheel = stage.input.consumeScrollY();
                scroll = clamp(scroll + (float) (-wheel) * 24f, 0f, maxScroll);
            }
            scroll = clamp(scroll, 0f, maxScroll);

            float rowY = listY + 2f - scroll;
            rowY = drawRows(dirs, false, clickedNow, listRect, rowY, listY, listH);
            rowY = drawRows(files, false, clickedNow, listRect, rowY, listY, listH);
            drawRows(others, true, clickedNow, listRect, rowY, listY, listH);

            float barY = dy + DIALOG_H - 54f;
            stage.drawLine(dx + 16f, barY, dx + DIALOG_W - 16f, barY, 1f,
                    t[Stage.BORDER], t[Stage.BORDER + 1], t[Stage.BORDER + 2], 1f);

            float btnW = 110f, btnH = 28f, gap = 14f;
            float actionX = dx + DIALOG_W - 16f - btnW;
            float cancelX = actionX - gap - btnW;
            Rect actionBtn = new Rect(actionX, barY + 6f, btnW, btnH);
            Rect cancelBtn = new Rect(cancelX, barY + 6f, btnW, btnH);
            boolean cancelHovered = stage.inside(cancelBtn, stage.input.mouseHovered);

            if (mode == Mode.EXPORT) {
                Rect nameRect = new Rect(dx + 16f, barY + 6f, 340f, 28f);
                stage.fillRoundRect(nameRect, 4f, t, Stage.HOVER, 0.5f);
                stage.drawRoundRect(nameRect, 4f, 1.5f, t, Stage.BORDER, 1f);
                boolean emptyName = nameBuffer.length() == 0;
                String shown = emptyName ? "name.ctscene" : nameBuffer.toString() + "_";
                stage.addText(shown, nameRect.x() + 8f, barY + 10f,
                        t[Stage.TEXT], t[Stage.TEXT + 1], t[Stage.TEXT + 2], emptyName ? 0.4f : 1f, 0.5f);

                boolean exportHovered = stage.inside(actionBtn, stage.input.mouseHovered);
                boolean exportEnabled = nameBuffer.length() > 0;
                stage.fillRoundRect(actionBtn, 5f, t, Stage.ACCENT,
                        exportEnabled ? (exportHovered ? 0.95f : 0.7f) : 0.35f);
                stage.drawRoundRect(actionBtn, 5f, 1.5f, t, Stage.BORDER, 1f);
                stage.addTextCentered("Export", actionX, btnW, barY + 6f + btnH / 2f - 4f,
                        0.12f, 0.10f, 0.22f, exportEnabled ? 1f : 0.5f, 0.6f);

                stage.fillRoundRect(cancelBtn, 5f, t, Stage.HOVER, cancelHovered ? 0.8f : 0.55f);
                stage.drawRoundRect(cancelBtn, 5f, 1.5f, t, Stage.BORDER, 1f);
                stage.addTextCentered("Cancel", cancelX, btnW, barY + 6f + btnH / 2f - 4f,
                        t[Stage.TEXT], t[Stage.TEXT + 1], t[Stage.TEXT + 2], 1f, 0.6f);

                if (clickedNow) {
                    if (exportHovered && exportEnabled) {
                        exportCurrent();
                    } else if (cancelHovered || !stage.inside(dialog, stage.input.mouseHovered)) {
                        close();
                    }
                }
            } else {
                String selName = selected == null ? "" : nameOf(selected);
                stage.addText(truncate(selName, 48), dx + 16f, barY + 12f,
                        t[Stage.TEXT], t[Stage.TEXT + 1], t[Stage.TEXT + 2], 0.85f, 0.5f);

                boolean importHovered = stage.inside(actionBtn, stage.input.mouseHovered);
                boolean importEnabled = selected != null;
                stage.fillRoundRect(actionBtn, 5f, t, Stage.ACCENT,
                        importEnabled ? (importHovered ? 0.95f : 0.7f) : 0.35f);
                stage.drawRoundRect(actionBtn, 5f, 1.5f, t, Stage.BORDER, 1f);
                stage.addTextCentered("Import", actionX, btnW, barY + 6f + btnH / 2f - 4f,
                        0.12f, 0.10f, 0.22f, importEnabled ? 1f : 0.5f, 0.6f);

                stage.fillRoundRect(cancelBtn, 5f, t, Stage.HOVER, cancelHovered ? 0.8f : 0.55f);
                stage.drawRoundRect(cancelBtn, 5f, 1.5f, t, Stage.BORDER, 1f);
                stage.addTextCentered("Cancel", cancelX, btnW, barY + 6f + btnH / 2f - 4f,
                        t[Stage.TEXT], t[Stage.TEXT + 1], t[Stage.TEXT + 2], 1f, 0.6f);

                if (clickedNow) {
                    if (importHovered && importEnabled) {
                        confirmImport(selected);
                    } else if (cancelHovered || !stage.inside(dialog, stage.input.mouseHovered)) {
                        close();
                    }
                }

                if (selected != null && stage.input.consumeEnterPressed()) {
                    confirmImport(selected);
                }
            }
        });
    }

    private float drawRows(List<Path> entries, boolean dim, boolean clickedNow, Rect listRect,
                           float rowY, float listY, float listH) {
        float[] t = stage.t;
        List<Path> snapshot = new ArrayList<>(entries);
        for (Path p : snapshot) {
            if (rowY + ROW_H < listY || rowY > listY + listH) {
                rowY += ROW_H;
                continue;
            }
            Rect rowRect = new Rect(listRect.x() + 2f, rowY, listRect.width() - 4f, ROW_H);
            boolean hovered = stage.inside(rowRect, stage.input.mouseHovered);
            boolean isSelected = p.equals(selected);
            float alpha = dim ? 0.45f : 1f;

            if (hovered) {
                stage.fillRoundRect(rowRect, 4f, t, Stage.HOVER, 0.4f);
            }
            if (isSelected) {
                stage.fillRoundRect(rowRect, 4f, t, Stage.ACCENT, 0.3f);
            }

            String marker = Files.isDirectory(p) ? "+ " : "  ";
            stage.addText(marker + nameOf(p), rowRect.x() + 8f, rowY + 6f,
                    t[Stage.TEXT], t[Stage.TEXT + 1], t[Stage.TEXT + 2], alpha, 0.5f);

            if (clickedNow && hovered) {
                if (Files.isDirectory(p)) {
                    navigateTo(p);
                    return rowY;
                } else if (isImportable(p)) {
                    long now = System.currentTimeMillis();
                    if (p.equals(lastClickTarget) && now - lastClickTime < 350) {
                        confirmImport(p);
                        return rowY;
                    }
                    lastClickTarget = p;
                    lastClickTime = now;
                    selected = p;
                }
            }
            rowY += ROW_H;
        }
        return rowY;
    }
}
