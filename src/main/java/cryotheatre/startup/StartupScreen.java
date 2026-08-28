package cryotheatre.startup;

import cryotheatre.project.ProjectManager;
import cryotheatre.project.ProjectRoots;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.DisplayMode;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;

/**
 * UE-style startup overlay for CryoTheatre, rendered as a small undecorated JFrame so the
 * desktop stays visible behind it (per-pixel translucency on Windows).
 *
 * Phases:
 *   LOADING         600x200, real-log checker left + pulsing logo right (engine boots)
 *   PICKER          1000x600 grow, project tiles + always-present "Create New Project"
 *   PROJECT_LOADING shrink to 600x200, 16:9 preview right + IBL/model logs left
 *   closing         fade + expand to fullscreen, then dispose (editor revealed below)
 *
 * GRAYSCALE THEME ("GrayScale"): the entire overlay is black / white / grays only.
 *
 * Threading: the card and its input run on the EDT; the engine thread boots the app
 * and blocks on {@link #showPicker()} until the user picks (or cancels). The selection
 * is handed back as a {@link Selection}.
 */
public final class StartupScreen {

    // CLASSES ---------------------------------------------------------------------------------------------------------

    /** Thrown when the user closes the startup card instead of picking a project (clean quit). */
    public static class StartupCancelledException extends RuntimeException {}

    public static final class Selection {
        public final boolean createNew;
        public final String projectName;

        public Selection(boolean createNew, String projectName) {
            this.createNew = createNew;
            this.projectName = projectName;
        }
    }

    private static final class ProjectTile {
        final String name;
        BufferedImage thumb; // preview.png scaled once to cover-fit the tile box; per-frame draw is a 1:1 blit

        ProjectTile(String name) {
            this.name = name;
        }
    }

    private enum Phase {
        LOADING,
        PICKER,
        CREATING,
        PROJECT_LOADING
    }

    // CONSTANTS -------------------------------------------------------------------------------------------------------

    private static final int CARD_W = 600;
    private static final int CARD_H = 200;
    // The window is a fixed-size fully transparent frame; the card is drawn inside it.
    private static final int PICKER_W = 1200;
    private static final int PICKER_H = 1000;
    private static final double GROW_MS = 400.0;
    private static final double CLOSE_MS = 750.0;

    private static final int COLS = 3;
    private static final int TILE_W = 240;
    private static final int TILE_H = 150;
    private static final int TILE_GAP_X = 20;
    private static final int TILE_GAP_Y = 20;
    private static final int MAX_PROJECT_TILES = 5;
    private static final int MAX_LOG_LINES = 14;

    private static final int CLOSE_BTN_SIZE = 30;
    private static final int CLOSE_BTN_MARGIN = 12;

    // GRAYSCALE THEME
    private static final Color WHITE = new Color(255, 255, 255);
    private static final Color BLACK = new Color(0, 0, 0);
    private static final Color GRAY_DARK = new Color(60, 60, 60);
    private static final Color GRAY_MID = new Color(140, 140, 140);
    private static final Color GRAY_LIGHT = new Color(190, 190, 190);
    private static final Color LOG_BG = new Color(247, 247, 247);
    private static final Color HOVER = new Color(230, 230, 230);
    private static final Color FIELD_BG = new Color(240, 240, 240);

    private static final Stroke DASHED = new BasicStroke(2f, BasicStroke.CAP_BUTT,
            BasicStroke.JOIN_MITER, 10f, new float[]{6f, 4f}, 0f);
    private static final Stroke CARD_STROKE = new BasicStroke(2.5f);
    private static final Stroke TILE_STROKE = new BasicStroke(2f);
    private static final Stroke LOG_STROKE = new BasicStroke(1.8f);
    private static final Stroke CLOSE_STROKE = new BasicStroke(2f);

    private static final Font TITLE_FONT = new Font("Arial", Font.BOLD, 28);
    private static final Font TEXT_FONT = new Font("Arial", Font.PLAIN, 15);
    private static final Font SMALL_FONT = new Font("Arial", Font.PLAIN, 12);
    private static final Font LOG_FONT = new Font("Consolas", Font.PLAIN, 12);
    private static final Font PLUS_FONT = new Font("Arial", Font.PLAIN, 58);

    // STATE -----------------------------------------------------------------------------------------------------------

    private JFrame window;
    private CardPanel panel;
    private Timer timer;
    private KeyEventDispatcher escHandler;

    private int screenW = CARD_W;
    private int screenH = CARD_H;

    private volatile Phase phase = Phase.LOADING;
    private volatile Selection selection;
    private volatile CountDownLatch selectionLatch = new CountDownLatch(1);

    private final Random random = new Random();

    private final ArrayDeque<String> shownLogs = new ArrayDeque<>();
    private final ArrayDeque<String> logQueue = new ArrayDeque<>();
    private long nextLogAt = 0;

    private BufferedImage logo;
    private final List<ProjectTile> projects = new ArrayList<>();
    private int hoveredIndex = -1;

    private JTextField createField;

    private String projectLoadingName = "";
    private BufferedImage projectPreview;
    private long lastPulseRepaint;

    private int targetW = CARD_W;
    private int targetH = CARD_H;
    private long animStart = -1;
    private int animFromW = CARD_W;
    private int animFromH = CARD_H;

    // The window stays fixed at PICKER size; the CARD is drawn inside it at the animated
    // size so phase transitions never touch the native window (no laggy OS resizes).
    private int cardW = CARD_W;
    private int cardH = CARD_H;

    private boolean closing = false;
    private long closeStart = 0;
    private float closeProgress = 0f;

    private boolean closeHovered = false;

    // INIT ------------------------------------------------------------------------------------------------------------

    public StartupScreen() {
        logo = loadImage("/textures/ui/logos/CryoTheatre_black_logo.png");
        escHandler = ev -> {
            if (ev.getID() == KeyEvent.KEY_PRESSED && ev.getKeyCode() == KeyEvent.VK_ESCAPE) {
                if (phase == Phase.PICKER) {
                    choose(null);
                } else if (phase == Phase.CREATING) {
                    backToPicker();
                }
            }
            return false;
        };
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(escHandler);
        rebuildWindow();
        timer = new Timer(1, e -> tick());
        timer.start();
    }

    private void rebuildWindow() {
        final JFrame[] win = new JFrame[1];
        final CardPanel[] pan = new CardPanel[1];
        onEDT(() -> {
            GraphicsDevice gd = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
            DisplayMode dm = gd.getDisplayMode();
            screenW = dm.getWidth();
            screenH = dm.getHeight();

            JFrame w = new JFrame();
            w.setUndecorated(true);
            w.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
            w.setAlwaysOnTop(true);
            w.setFocusableWindowState(true);
            BufferedImage icon;
            try {
                icon = ImageIO.read(getClass().getResourceAsStream("/textures/ui/logos/icon.png"));
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            w.setIconImage(icon);
            // Fully transparent frame — everything is drawn by the card panel inside it.
            w.setBackground(new Color(0, 0, 0, 0));
            CardPanel p = new CardPanel();
            pan[0] = p;
            w.setContentPane(p);
            // Fixed-size window (PICKER size); the card is drawn inside it at its animated size.
            w.setSize(PICKER_W, PICKER_H);
            w.setLocation((screenW - PICKER_W) / 2, (screenH - PICKER_H) / 2);

            p.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    handleClick(e.getX(), e.getY());
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    if (hoveredIndex != -1 || closeHovered) {
                        hoveredIndex = -1;
                        closeHovered = false;
                        p.repaint();
                    }
                }
            });
            p.addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseMoved(MouseEvent e) {
                    int idx = tileAt(e.getX(), e.getY());
                    boolean ch = inCloseButton(e.getX(), e.getY());
                    if (idx != hoveredIndex || ch != closeHovered) {
                        hoveredIndex = idx;
                        closeHovered = ch;
                        p.repaint();
                    }
                }
            });

            w.setVisible(true);
            win[0] = w;
        });
        window = win[0];
        panel = pan[0];
        cardW = CARD_W;
        cardH = CARD_H;
        closing = false;
        closeProgress = 0f;
        animStart = -1;
    }

    private void ensureWindow() {
        if (window == null || !window.isDisplayable()) {
            rebuildWindow();
        }
        if (timer != null && !timer.isRunning()) {
            timer.start();
        }
    }

    // CALLER METHODS --------------------------------------------------------------------------------------------------

    /** Hands a real engine log line to the card queue (called by the StartupLog tee). */
    public void pushLog(String line) {
        logQueue.addLast(line);
    }

    /**
     * Grows the card to the project picker and blocks the calling (engine) thread until the
     * user picks a project, chooses to create one, or cancels (ESC) — in which case null is
     * returned. Safe to call again after a prior {@link #finish()} (the window is rebuilt).
     */
    public Selection showPicker() {
        ensureWindow();

        List<ProjectTile> tiles = new ArrayList<>();
        try {
            Path root = ProjectRoots.projectsRoot();
            if (Files.isDirectory(root)) {
                for (String name : ProjectManager.instance().listProjects()) {
                    ProjectTile t = new ProjectTile(name);
                    Path preview = root.resolve(name).resolve("preview.png");
                    if (Files.isRegularFile(preview)) {
                        t.thumb = scaleCover(grayscale(loadImage(preview)), TILE_W - 24, 96);
                    }
                    tiles.add(t);
                }
            }
        } catch (Exception ignored) {}

        final List<ProjectTile> snapshot = tiles;
        selection = null;
        selectionLatch = new CountDownLatch(1);

        onEDT(() -> {
            projects.clear();
            projects.addAll(snapshot);
            hoveredIndex = -1;
            hideCreateField();
            phase = Phase.PICKER;
            animateTo(PICKER_W, PICKER_H);
        });

        try {
            selectionLatch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return selection;
    }

    /** Shrinks the card to the 600x200 project-load layout with the 16:9 preview on the right. */
    public void showProjectLoading(String projectName, Path previewPath) {
        projectLoadingName = projectName == null ? "" : projectName;
        BufferedImage preview = null;
        if (previewPath != null && Files.isRegularFile(previewPath)) {
            preview = scaleCover(grayscale(loadImage(previewPath)), 274, 154);
        }
        final BufferedImage p = preview;
        onEDT(() -> {
            projectPreview = p;
            shownLogs.clear();
            logQueue.clear();
            nextLogAt = 0;
            hideCreateField();
            phase = Phase.PROJECT_LOADING;
            animateTo(CARD_W, CARD_H);
        });
    }

    /** Keeps the project-load card up while the caller streams logs (IBL bake, catalog scan). */
    public void holdProjectLoading(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Fades the card out and disposes it. Does not block. */
    public void finish() {
        onEDT(() -> {
            if (window == null || !window.isDisplayable()) return;
            closing = true;
            closeStart = System.currentTimeMillis();
            animStart = -1;
        });
    }

    /** Tears the card down immediately (startup cancelled). */
    public void dispose() {
        onEDT(() -> {
            if (timer != null) timer.stop();
            if (window != null && window.isDisplayable()) window.dispose();
        });
    }

    // EDT INTERACTION -------------------------------------------------------------------------------------------------

    private void handleClick(int mx, int my) {
        if (phase != Phase.PICKER && phase != Phase.CREATING) return;
        if (inCloseButton(mx, my)) {
            choose(null); // close the card — caller decides what "cancelled" means (exit vs. stay)
            return;
        }
        if (phase != Phase.PICKER) return;
        int idx = tileAt(mx, my);
        if (idx < 0) return;
        if (idx == 0) {
            enterCreateMode();
            return;
        }
        ProjectTile tile = projects.get(idx - 1);
        choose(new Selection(false, tile.name));
    }

    /** Top-right close button, window-relative (the card fills the window in PICKER/CREATING). */
    private boolean inCloseButton(int mx, int my) {
        return mx >= PICKER_W - CLOSE_BTN_SIZE - CLOSE_BTN_MARGIN
                && mx <= PICKER_W - CLOSE_BTN_MARGIN
                && my >= CLOSE_BTN_MARGIN
                && my <= CLOSE_BTN_MARGIN + CLOSE_BTN_SIZE;
    }

    private void choose(Selection sel) {
        this.selection = sel;
        CountDownLatch latch = this.selectionLatch;
        if (latch != null) latch.countDown();
    }

    private void enterCreateMode() {
        phase = Phase.CREATING;
        hoveredIndex = -1;
        if (createField == null) {
            createField = new JTextField(16);
            createField.setBackground(FIELD_BG);
            createField.setForeground(BLACK);
            createField.setCaretColor(BLACK);
            createField.setSelectedTextColor(WHITE);
            createField.setSelectionColor(GRAY_DARK);
            createField.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(GRAY_DARK, 2),
                    BorderFactory.createEmptyBorder(4, 6, 4, 6)));
            createField.addActionListener(e -> confirmCreate());
            panel.add(createField);
        }
        createField.setFont(TEXT_FONT);
        createField.setText("");
        layoutCreateField();
        createField.setVisible(true);
        // The card's panel is not focusable, so a click alone never gives the window keyboard
        // focus on Windows — activate the frame explicitly, then hand focus to the field.
        window.toFront();
        window.requestFocus();
        createField.requestFocusInWindow();
        panel.repaint();
    }

    private void backToPicker() {
        hideCreateField();
        phase = Phase.PICKER;
        hoveredIndex = -1;
    }

    private void confirmCreate() {
        String name = createField.getText().trim();
        if (name.isEmpty()) return;
        choose(new Selection(true, name));
    }

    private void hideCreateField() {
        if (createField != null) createField.setVisible(false);
    }

    private void layoutCreateField() {
        if (createField == null) return;
        int cw = window.getWidth();
        int ch = window.getHeight();
        int fw = 360;
        int fh = 34;
        createField.setBounds((cw - fw) / 2, ch / 2 - fh / 2 + 20, fw, fh);
    }

    // TICK ------------------------------------------------------------------------------------------------------------

    private void tick() {
        long now = System.currentTimeMillis();
        boolean dirty = false;

        if (closing) {
            double t = clamp01((now - closeStart) / CLOSE_MS);
            double e = easeInOut(t);
            closeProgress = (float) e;
            dirty = true;
            if (t >= 1) {
                closing = false;
                if (timer != null) timer.stop();
                if (window != null && window.isDisplayable()) window.dispose();
            }
        } else if (animStart >= 0) {
            double t = clamp01((now - animStart) / GROW_MS);
            double e = easeInOut(t);
            cardW = (int) Math.round(animFromW + (targetW - animFromW) * e);
            cardH = (int) Math.round(animFromH + (targetH - animFromH) * e);
            dirty = true;
            if (t >= 1) {
                animStart = -1;
                cardW = targetW;
                cardH = targetH;
            }
        }

        if (consumeLogs(now)) dirty = true;
        // keep the LOADING pulse alive without forcing full 60fps repaints while idle
        if (phase == Phase.LOADING && now - lastPulseRepaint >= 33) {
            lastPulseRepaint = now;
            dirty = true;
        }
        if (dirty && panel != null) panel.repaint();
    }

    private boolean consumeLogs(long now) {
        if (now < nextLogAt) return false;
        String line = logQueue.pollFirst();
        if (line == null) {
            nextLogAt = now + 40;
            return false;
        }
        shownLogs.addLast(line);
        while (shownLogs.size() > MAX_LOG_LINES) shownLogs.removeFirst();
        long pace = phase == Phase.PROJECT_LOADING ? 200 + random.nextInt(180) : 380 + random.nextInt(420);
        nextLogAt = now + pace;
        return true;
    }

    private void animateTo(int w, int h) {
        if (window == null) return;
        animFromW = cardW;
        animFromH = cardH;
        targetW = w;
        targetH = h;
        animStart = System.currentTimeMillis();
    }

    // LAYOUT ----------------------------------------------------------------------------------------------------------

    private int tileAt(int mx, int my) {
        int total = 1 + Math.min(projects.size(), MAX_PROJECT_TILES);
        int rows = (total + COLS - 1) / COLS;
        int gridW = COLS * TILE_W + (COLS - 1) * TILE_GAP_X;
        int gridH = rows * TILE_H + (rows - 1) * TILE_GAP_Y;
        int gx = (PICKER_W - gridW) / 2;
        int gy = 104;
        for (int i = 0; i < total; i++) {
            int r = i / COLS;
            int c = i % COLS;
            int x = gx + c * (TILE_W + TILE_GAP_X);
            int y = gy + r * (TILE_H + TILE_GAP_Y);
            if (mx >= x && mx <= x + TILE_W && my >= y && my <= y + TILE_H) return i;
        }
        return -1;
    }

    // PAINTING --------------------------------------------------------------------------------------------------------

    private final class CardPanel extends JPanel {
        CardPanel() {
            setOpaque(false);
            setLayout(null);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            //g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            //g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            int cw = getWidth();
            int ch = getHeight();
            if (cw <= 0 || ch <= 0) {
                g2.dispose();
                return;
            }

            g2.setComposite(AlphaComposite.Src);
            g2.setColor(new Color(0, 0, 0, 0));
            g2.fillRect(0, 0, cw, ch);
            g2.setComposite(AlphaComposite.SrcOver);

            // The window is fixed at PICKER size; the card is drawn at its animated size.
            int cardWNow = (int) Math.round(cardW + (PICKER_W - cardW) * closeProgress);
            int cardHNow = (int) Math.round(cardH + (PICKER_H - cardH) * closeProgress);
            int cardX = (PICKER_W - cardWNow) / 2;
            int cardY = (PICKER_H - cardHNow) / 2;

            if (closeProgress > 0f) {
                g2.setComposite(AlphaComposite.SrcOver.derive(1f - closeProgress));
            }

            g2.translate(cardX, cardY);
            g2.clipRect(0, 0, cardWNow, cardHNow);

            g2.setColor(WHITE);
            g2.fillRoundRect(0, 0, cardWNow, cardHNow, 22, 22);
            g2.setStroke(CARD_STROKE);
            g2.setColor(GRAY_MID);
            g2.drawRoundRect(0, 0, cardWNow - 1, cardHNow - 1, 22, 22);

            switch (phase) {
                case LOADING -> drawLoading(g2, cardWNow, cardHNow);
                case PICKER -> drawPicker(g2, cardWNow, cardHNow);
                case CREATING -> {
                    drawPicker(g2, cardWNow, cardHNow);
                    drawCreateOverlay(g2, cardWNow, cardHNow);
                }
                case PROJECT_LOADING -> drawProjectLoading(g2, cardWNow, cardHNow);
            }
            g2.dispose();
        }
    }

    private void drawLoading(Graphics2D g, int cw, int ch) {
        int logX = 20;
        int logY = 18;
        int logW = cw - 20 - 240 - 12;
        int logH = ch - 36;
        drawLog(g, logX, logY, logW, logH);

        if (logo != null) {
            double pulse = 1.0 + 0.045 * Math.sin(System.currentTimeMillis() / 240.0);
            drawCenteredImage(g, logo, cw - 20 - 220, 18, 220, ch - 36, pulse);
        }
    }

    private void drawProjectLoading(Graphics2D g, int cw, int ch) {
        int logW = cw - 20 - 274 - 12 - 12;
        drawLog(g, 20, 18, logW, ch - 36);

        int pX = cw - 20 - 274;
        int pY = (ch - 154) / 2;
        drawPreview(g, pX, pY, 274, 154);
    }

    private void drawLog(Graphics2D g, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return;
        g.setColor(LOG_BG);
        g.fillRoundRect(x, y, w, h, 10, 10);
        g.setStroke(LOG_STROKE);
        g.setColor(GRAY_LIGHT);
        g.drawRoundRect(x, y, w, h, 10, 10);

        g.setFont(LOG_FONT);
        g.setColor(BLACK);
        FontMetrics fm = g.getFontMetrics();
        int lineH = fm.getHeight() + 2;
        int maxLines = Math.max(1, h / lineH);
        List<String> lines = new ArrayList<>(shownLogs);
        int yy = y + h - 8 - fm.getAscent();
        for (int i = lines.size() - 1; i >= Math.max(0, lines.size() - maxLines); i--) {
            if (yy < y + 8) break;
            String line = lines.get(i);
            if (fm.stringWidth(line) > w - 16) {
                while (line.length() > 1 && fm.stringWidth(line + "...") > w - 16) {
                    line = line.substring(0, line.length() - 1);
                }
                line = line + "...";
            }
            g.drawString(line, x + 8, yy);
            yy -= lineH;
        }
    }

    private void drawPicker(Graphics2D g, int cw, int ch) {
        g.setFont(TITLE_FONT);
        g.setColor(BLACK);
        drawCentered(g, "Choose a Project", cw / 2, 54);

        g.setFont(SMALL_FONT);
        g.setColor(GRAY_MID);
        drawCentered(g, "Open a recent project or create a new one", cw / 2, 78);

        // Close button (top-right of the card)
        int bx = cw - CLOSE_BTN_SIZE - CLOSE_BTN_MARGIN;
        int by = CLOSE_BTN_MARGIN;
        g.setColor(closeHovered ? GRAY_LIGHT : HOVER);
        g.fillRoundRect(bx, by, CLOSE_BTN_SIZE, CLOSE_BTN_SIZE, 8, 8);
        g.setColor(GRAY_DARK);
        g.setStroke(CLOSE_STROKE);
        g.drawLine(bx + 10, by + 10, bx + CLOSE_BTN_SIZE - 10, by + CLOSE_BTN_SIZE - 10);
        g.drawLine(bx + CLOSE_BTN_SIZE - 10, by + 10, bx + 10, by + CLOSE_BTN_SIZE - 10);
        g.setColor(GRAY_MID);
        g.drawRoundRect(bx, by, CLOSE_BTN_SIZE - 1, CLOSE_BTN_SIZE - 1, 8, 8);

        int total = 1 + Math.min(projects.size(), MAX_PROJECT_TILES);
        if (total == 1) {
            g.setFont(TEXT_FONT);
            g.setColor(GRAY_MID);
            drawCentered(g, "No projects yet — create your first one.", cw / 2, 200);
        }
        for (int i = 0; i < total; i++) {
            drawTile(g, i, cw, ch);
        }
        if (projects.size() > MAX_PROJECT_TILES) {
            g.setFont(SMALL_FONT);
            g.setColor(GRAY_MID);
            drawCentered(g, "+ " + (projects.size() - MAX_PROJECT_TILES) + " more", cw / 2, 540);
        }
    }

    private void drawTile(Graphics2D g, int i, int cw, int ch) {
        int total = 1 + Math.min(projects.size(), MAX_PROJECT_TILES);
        int rows = (total + COLS - 1) / COLS;
        int gridW = COLS * TILE_W + (COLS - 1) * TILE_GAP_X;
        int gridH = rows * TILE_H + (rows - 1) * TILE_GAP_Y;
        int gx = (cw - gridW) / 2;
        int gy = 104;
        int r = i / COLS;
        int c = i % COLS;
        int x = gx + c * (TILE_W + TILE_GAP_X);
        int y = gy + r * (TILE_H + TILE_GAP_Y);

        boolean hover = hoveredIndex == i;
        g.setColor(hover ? HOVER : WHITE);
        g.fillRoundRect(x, y, TILE_W, TILE_H, 12, 12);
        if (i == 0) {
            g.setStroke(DASHED);
            g.setColor(GRAY_MID);
            g.drawRoundRect(x, y, TILE_W - 1, TILE_H - 1, 12, 12);
        } else {
            g.setColor(hover ? GRAY_MID : GRAY_LIGHT);
            g.setStroke(TILE_STROKE);
            g.drawRoundRect(x, y, TILE_W - 1, TILE_H - 1, 12, 12);
        }

        if (i == 0) {
            g.setColor(BLACK);
            g.setFont(PLUS_FONT);
            drawCentered(g, "+", x + TILE_W / 2, y + 66);
            g.setFont(TEXT_FONT);
            drawCentered(g, "Create New Project", x + TILE_W / 2, y + 106);
        } else {
            ProjectTile tile = projects.get(i - 1);
            int px = x + 12;
            int py = y + 12;
            int pw = TILE_W - 24;
            int ph = 96;
            if (tile.thumb != null) {
                Graphics2D cg = (Graphics2D) g.create();
                cg.clip(new RoundRectangle2D.Float(px, py, pw, ph, 8, 8));
                cg.setColor(LOG_BG);
                cg.fillRect(px, py, pw, ph);
                drawCover(cg, tile.thumb, px, py, pw, ph);
                cg.dispose();
                g.setColor(GRAY_LIGHT);
                g.setStroke(LOG_STROKE);
                g.drawRoundRect(px, py, pw, ph, 8, 8);
            } else {
                g.setColor(LOG_BG);
                g.fillRoundRect(px, py, pw, ph, 8, 8);
                g.setStroke(LOG_STROKE);
                g.setColor(GRAY_LIGHT);
                g.drawRoundRect(px, py, pw, ph, 8, 8);
                g.setColor(GRAY_MID);
                g.setFont(SMALL_FONT);
                drawCentered(g, "No Preview", x + TILE_W / 2, py + ph / 2);
            }
            g.setColor(BLACK);
            g.setFont(TEXT_FONT);
            drawCentered(g, tile.name, x + TILE_W / 2, y + 132);
        }
    }

    private void drawCreateOverlay(Graphics2D g, int cw, int ch) {
        g.setFont(TITLE_FONT);
        g.setColor(BLACK);
        drawCentered(g, "Create New Project", cw / 2, ch / 2 - 46);

        g.setFont(SMALL_FONT);
        g.setColor(GRAY_MID);
        drawCentered(g, "Enter to create   ·   Esc to go back", cw / 2, ch / 2 + 78);
    }

    private void drawPreview(Graphics2D g, int x, int y, int w, int h) {
        g.setColor(LOG_BG);
        g.fillRoundRect(x, y, w, h, 10, 10);
        g.setStroke(LOG_STROKE);
        g.setColor(GRAY_LIGHT);
        g.drawRoundRect(x, y, w, h, 10, 10);

        if (projectPreview != null) {
            Graphics2D cg = (Graphics2D) g.create();
            cg.clip(new RoundRectangle2D.Float(x, y, w, h, 10, 10));
            drawCover(cg, projectPreview, x, y, w, h);
            cg.dispose();
        } else {
            g.setColor(GRAY_MID);
            g.setFont(SMALL_FONT);
            String label = projectLoadingName.isEmpty() ? "No Preview" : projectLoadingName;
            drawCentered(g, label, x + w / 2, y + h / 2);
        }
    }

    // DRAW HELPERS ----------------------------------------------------------------------------------------------------

    private static void drawCentered(Graphics2D g, String s, int cx, int cy) {
        FontMetrics fm = g.getFontMetrics();
        g.drawString(s, cx - fm.stringWidth(s) / 2, cy);
    }

    private static void drawCover(Graphics2D g, BufferedImage img, int bx, int by, int bw, int bh) {
        int iw = img.getWidth();
        int ih = img.getHeight();
        if (iw <= 0 || ih <= 0) return;
        double s = Math.max(bw / (double) iw, bh / (double) ih);
        int dw = (int) Math.round(iw * s);
        int dh = (int) Math.round(ih * s);
        g.drawImage(img, bx + (bw - dw) / 2, by + (bh - dh) / 2, dw, dh, null);
    }

    /** Scales a preview once to cover-fit a box so the per-frame draw is a cheap near-1:1 blit instead of a full-res rescale. */
    private static BufferedImage scaleCover(BufferedImage img, int bw, int bh) {
        if (img == null) return null;
        int iw = img.getWidth();
        int ih = img.getHeight();
        if (iw <= 0 || ih <= 0) return img;
        double s = Math.max(bw / (double) iw, bh / (double) ih);
        int dw = Math.max(1, (int) Math.round(iw * s));
        int dh = Math.max(1, (int) Math.round(ih * s));
        BufferedImage out = new BufferedImage(dw, dh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        //g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(img, 0, 0, dw, dh, null);
        g.dispose();
        return out;
    }

    private static void drawCenteredImage(Graphics2D g, BufferedImage img, int bx, int by, int bw, int bh, double scale) {
        int iw = img.getWidth();
        int ih = img.getHeight();
        if (iw <= 0 || ih <= 0) return;
        double s = Math.min(bw / (double) iw, bh / (double) ih) * scale;
        int w = (int) Math.round(iw * s);
        int h = (int) Math.round(ih * s);
        g.drawImage(img, bx + (bw - w) / 2, by + (bh - h) / 2, w, h, null);
    }

    // IMAGE HELPERS ---------------------------------------------------------------------------------------------------

    private static BufferedImage loadImage(String resource) {
        try (InputStream in = StartupScreen.class.getResourceAsStream(resource)) {
            if (in == null) return null;
            return ImageIO.read(in);
        } catch (IOException e) {
            return null;
        }
    }

    private static BufferedImage loadImage(Path file) {
        try {
            return ImageIO.read(file.toFile());
        } catch (IOException e) {
            return null;
        }
    }

    /** Desaturates a screenshot into the GrayScale theme (luminance only). */
    private static BufferedImage grayscale(BufferedImage src) {
        if (src == null) return null;
        int w = src.getWidth();
        int h = src.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] px = src.getRGB(0, 0, w, h, null, 0, w);
        int[] gray = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int argb = px[i];
            int r = (argb >> 16) & 0xFF;
            int g = (argb >> 8) & 0xFF;
            int b = argb & 0xFF;
            int lum = (r * 77 + g * 150 + b * 29) >> 8;
            gray[i] = 0xFF000000 | (lum << 16) | (lum << 8) | lum;
        }
        out.setRGB(0, 0, w, h, gray, 0, w);
        return out;
    }

    // UTILITIES -------------------------------------------------------------------------------------------------------

    private static void onEDT(Runnable r) {
        if (SwingUtilities.isEventDispatchThread()) {
            r.run();
        } else {
            try {
                SwingUtilities.invokeAndWait(r);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw new RuntimeException(e.getCause());
            }
        }
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1);
    }

    private static double easeInOut(double t) {
        return t * t * (3 - 2 * t);
    }
}
