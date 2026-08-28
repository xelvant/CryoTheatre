package cryotheatre.core;

import cryotheatre.vulkan.Window;
import org.lwjgl.glfw.GLFW;

public class InputHandler {
    private final Window window;

    public boolean F, K, L, F3, F5, F6, ESC, LEFT_SHIFT, RIGHT_SHIFT, BACKSPACE, ENTER, DELETE;
    public boolean F1, F2, F4, F7, F8, F9, F10;
    public boolean ZERO;
    public boolean ZERO_PRESSED;
    public boolean G, R, S;
    public boolean SPACE;
    public boolean LEFT_CLICK, MIDDLE_CLICK, RIGHT_CLICK;
    public boolean LEFT_CLICKED;
    public boolean RIGHT_CLICKED;
    public double[] mouseHovered;
    public boolean DOUBLE_CLICK;
    private boolean leftClickConsumed;
    private boolean rightClickConsumed;
    private boolean doubleClickConsumed;
    private boolean lastClickWasPressed;
    private boolean lastRightClickWasPressed;
    private long lastClickTime;
    private double scrollY;

    private final StringBuilder typedBuffer = new StringBuilder();

    private boolean backspacePressedEdge;
    private boolean backspaceWasDown;
    private boolean backspaceRepeatFired;
    private long backspaceDownSince;
    private long lastBackspaceRepeat;

    private static final long REPEAT_INITIAL_DELAY_MS = 350;
    private static final long REPEAT_INTERVAL_MS = 30;

    private boolean enterPressedEdge;
    private boolean enterWasDown;
    private boolean zeroWasDown;

    private final java.util.List<java.nio.file.Path> pendingDrops = new java.util.ArrayList<>();

    public InputHandler(Window window) {
        this.window = window;
        GLFW.glfwSetScrollCallback(window.handle(), (win, x, y) -> scrollY += y);
        GLFW.glfwSetCharCallback(window.handle(), (win, codepoint) -> {
            typedBuffer.appendCodePoint(codepoint);
        });
    }

    public void update() {

        F            = window.isKeyPressed(GLFW.GLFW_KEY_F);
        K            = window.isKeyPressed(GLFW.GLFW_KEY_K);
        L            = window.isKeyPressed(GLFW.GLFW_KEY_L);
        G            = window.isKeyPressed(GLFW.GLFW_KEY_G);
        R            = window.isKeyPressed(GLFW.GLFW_KEY_R);
        S            = window.isKeyPressed(GLFW.GLFW_KEY_S);
        F3           = window.isKeyPressed(GLFW.GLFW_KEY_F3);
        F1           = window.isKeyPressed(GLFW.GLFW_KEY_F1);
        F2           = window.isKeyPressed(GLFW.GLFW_KEY_F2);
        F4           = window.isKeyPressed(GLFW.GLFW_KEY_F4);
        F7           = window.isKeyPressed(GLFW.GLFW_KEY_F7);
        F8           = window.isKeyPressed(GLFW.GLFW_KEY_F8);
        F9           = window.isKeyPressed(GLFW.GLFW_KEY_F9);
        F10          = window.isKeyPressed(GLFW.GLFW_KEY_F10);
        ZERO         = window.isKeyPressed(GLFW.GLFW_KEY_0) || window.isKeyPressed(GLFW.GLFW_KEY_KP_0);
        ZERO_PRESSED = ZERO && !zeroWasDown;
        F5           = window.isKeyPressed(GLFW.GLFW_KEY_F5);
        F6           = window.isKeyPressed(GLFW.GLFW_KEY_F6);
        ESC          = window.isKeyPressed(GLFW.GLFW_KEY_ESCAPE);
        LEFT_SHIFT   = window.isKeyPressed(GLFW.GLFW_KEY_LEFT_SHIFT);
        RIGHT_SHIFT  = window.isKeyPressed(GLFW.GLFW_KEY_RIGHT_SHIFT);
        BACKSPACE    = window.isKeyPressed(GLFW.GLFW_KEY_BACKSPACE);
        ENTER        = window.isKeyPressed(GLFW.GLFW_KEY_ENTER) || window.isKeyPressed(GLFW.GLFW_KEY_KP_ENTER);
        DELETE       = window.isKeyPressed(GLFW.GLFW_KEY_DELETE);
        SPACE        = window.isKeyPressed(GLFW.GLFW_KEY_SPACE);


        LEFT_CLICK   = window.isMouseButtonPressed(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        MIDDLE_CLICK = window.isMouseButtonPressed(GLFW.GLFW_MOUSE_BUTTON_MIDDLE);
        RIGHT_CLICK  = window.isMouseButtonPressed(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        LEFT_CLICKED = LEFT_CLICK && !lastClickWasPressed;
        RIGHT_CLICKED = RIGHT_CLICK && !lastRightClickWasPressed;
        leftClickConsumed = false;
        rightClickConsumed = false;
        doubleClickConsumed = false;
        mouseHovered = window.getCursorPos();
        long now = System.currentTimeMillis();
        DOUBLE_CLICK = false;
        if (LEFT_CLICK && !lastClickWasPressed) {
            if (now - lastClickTime < 300) {
                DOUBLE_CLICK = true;
            }
            lastClickTime = now;
        }
        lastClickWasPressed = LEFT_CLICK;
        lastRightClickWasPressed = RIGHT_CLICK;

        boolean backspaceDown = window.isKeyPressed(GLFW.GLFW_KEY_BACKSPACE);
        now = System.currentTimeMillis();

        backspacePressedEdge = backspaceDown && !backspaceWasDown;
        if (backspacePressedEdge) {
            backspaceDownSince = now;
            lastBackspaceRepeat = now;
            backspaceRepeatFired = false;
        }

        backspaceRepeatFired = false; // reset each frame — consumeBackspace() re-derives this below
        if (backspaceDown && !backspacePressedEdge) {
            long heldFor = now - backspaceDownSince;
            if (heldFor >= REPEAT_INITIAL_DELAY_MS && now - lastBackspaceRepeat >= REPEAT_INTERVAL_MS) {
                backspaceRepeatFired = true;
                lastBackspaceRepeat = now;
            }
        }

        backspaceWasDown = backspaceDown;

        boolean enterDown = window.isKeyPressed(GLFW.GLFW_KEY_ENTER) || window.isKeyPressed(GLFW.GLFW_KEY_KP_ENTER);
        enterPressedEdge = enterDown && !enterWasDown;
        enterWasDown = enterDown;
        zeroWasDown = ZERO;
    }

    public boolean consumeLeftClick() {
        if (!LEFT_CLICKED || leftClickConsumed) {
            return false;
        }
        leftClickConsumed = true;
        return true;
    }

    public boolean consumeRightClick() {
        if (!RIGHT_CLICKED || rightClickConsumed) {
            return false;
        }
        rightClickConsumed = true;
        return true;
    }

    public boolean consumeDoubleClick() {
        if (!DOUBLE_CLICK || doubleClickConsumed) {
            return false;
        }
        doubleClickConsumed = true;
        return true;
    }

    public double consumeScrollY() {
        double val = scrollY;
        scrollY = 0;
        return val;
    }

    /** Drains and returns any characters typed since the last call — empty string if none. */
    public String consumeTyped() {
        if (typedBuffer.isEmpty()) return "";
        String result = typedBuffer.toString();
        typedBuffer.setLength(0);
        return result;
    }

    /** Edge-triggered — true only on the frame backspace was first pressed. */
    public boolean consumeBackspace() {
        return backspacePressedEdge || backspaceRepeatFired;
    }

    /** Edge-triggered — true only on the frame enter was first pressed. */
    public boolean consumeEnterPressed() {
        return enterPressedEdge;
    }

    /** Queues OS file/folder drop paths; drained each frame by {@link #consumeDrops()}. */
    public void queueDrops(java.util.List<java.nio.file.Path> paths) {
        if (paths != null && !paths.isEmpty()) {
            pendingDrops.addAll(paths);
        }
    }

    /** Drains and returns any OS file/folder drops since the last call. */
    public java.util.List<java.nio.file.Path> consumeDrops() {
        if (pendingDrops.isEmpty()) return java.util.List.of();
        java.util.List<java.nio.file.Path> result = new java.util.ArrayList<>(pendingDrops);
        pendingDrops.clear();
        return result;
    }
}
