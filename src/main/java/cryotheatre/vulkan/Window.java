package cryotheatre.vulkan;

import org.lwjgl.glfw.GLFWImage;
import org.lwjgl.glfw.GLFWDropCallback;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.system.MemoryUtil;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static cryotheatre.main.Iteration.engineName;
import static org.lwjgl.glfw.Callbacks.glfwFreeCallbacks;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.glfw.GLFWVulkan.glfwVulkanSupported;

public class Window implements AutoCloseable {

    // VARIABLES -------------------------------------------------------------------------------------------------------

    private final long handle;
    private final int height;
    private final int width;

    /** Invoked on the main thread when the OS delivers dropped file/folder paths onto the window. */
    public java.util.function.Consumer<java.util.List<Path>> onFileDrop = null;

    /** Invoked on the main thread when the OS requests the window close (Alt+F4, session end).
     *  If null the window just closes (default GLFW behavior). Set it to intercept and show a
     *  save dialog instead. */
    public Runnable onCloseRequest = null;

    // INIT ------------------------------------------------------------------------------------------------------------

    public Window() {
        if (!glfwInit()) {
            throw new IllegalStateException("GLFW failed to initialize");
        }

        if (!glfwVulkanSupported()) {
            throw new IllegalStateException("Unable to find compatible Vulkan for GLFW");
        }

        long monitor = glfwGetPrimaryMonitor();
        GLFWVidMode screen = glfwGetVideoMode(monitor);
        if (screen == null) {
            throw new IllegalStateException("Unable to get screen info");
        }
        width = screen.width();
        height = screen.height() - 1;
        // Hear me out, if it's not broken, don't fix it
        // Basically, for some goddamn reason, GLFW decides that NAH
        // I am making it Fullscreen instead of the thing I want, which is borderless fullscreen
        // Fullscreen makes it a PAIN for any recording software, so the 1 thing which worked on the first try
        // Jus lower the window by 1px, it works, I'm happy, I will probably fix it, but not now lmao XD

        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_CLIENT_API, GLFW_NO_API);
        glfwWindowHint(GLFW_DECORATED, GLFW_FALSE);
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);

        handle = glfwCreateWindow(width, height, engineName, MemoryUtil.NULL, MemoryUtil.NULL);
        if (handle == MemoryUtil.NULL) {
            throw new IllegalStateException("Failed to create GLFW window");
        }

        glfwSetDropCallback(handle, (win, count, names) -> {
            if (onFileDrop == null || count <= 0) return;
            List<Path> dropped = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                String name = GLFWDropCallback.getName(names, i);
                if (name != null && !name.isEmpty()) {
                    dropped.add(Path.of(name));
                }
            }
            if (!dropped.isEmpty()) {
                onFileDrop.accept(dropped);
            }
        });

        glfwSetWindowCloseCallback(handle, (win) -> {
            if (onCloseRequest != null) {
                onCloseRequest.run();
            } else {
                glfwSetWindowShouldClose(win, true);
            }
        });
    }

    // HELPERS ---------------------------------------------------------------------------------------------------------

    public double[] getCursorPos() {
        double[] x = new double[1];
        double[] y = new double[1];
        glfwGetCursorPos(handle, x, y);
        return new double[]{x[0], y[0]};
    }
    public void setCursorPos(double x, double y) {
        glfwSetCursorPos(handle, x, y);
    }

    public boolean isKeyPressed(int key) {
        return glfwGetKey(handle, key) == GLFW_PRESS;
    }

    public void pollEvents() {
        glfwPollEvents();
    }

    public long getHandle() {return handle;}

    public int getHeight() {return height;}

    public int getWidth() {return width;}

    public boolean shouldClose() {return glfwWindowShouldClose(handle);}

    /** Programmatic close — flags the window so the render loop exits and resources shut down. */
    public void requestClose() {
        glfwSetWindowShouldClose(handle, true);
    }

    /** Makes the hidden window visible (called once a project is open and the startup card hands off). */
    public void show() {
        glfwShowWindow(handle);
        glfwFocusWindow(handle);
    }

    /** Hides the window (used when the project card takes over for File > Close Project). */
    public void hide() {
        glfwHideWindow(handle);
    }

    public void releaseMouse() {
        glfwSetInputMode(handle, GLFW_CURSOR, GLFW_CURSOR_NORMAL);
    }
    public void captureMouse() {
        glfwSetInputMode(handle, GLFW_CURSOR, GLFW_CURSOR_DISABLED);
    }
    public boolean isMouseButtonPressed(int button) {
        return glfwGetMouseButton(handle, button) == GLFW_PRESS;
    }

    public void setDefaultCursor() {
        glfwSetCursor(handle, 0);
    }
    public long loadCursor(String resourcePath, int hotX, int hotY) {
        try {
            byte[] bytes = Window.class.getResourceAsStream(resourcePath).readAllBytes();
            java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            int w = img.getWidth();
            int h = img.getHeight();
            int[] pixels = img.getRGB(0, 0, w, h, null, 0, w);
            java.nio.ByteBuffer buffer = org.lwjgl.BufferUtils.createByteBuffer(w * h * 4);
            for (int pixel : pixels) {
                buffer.put((byte)((pixel >> 16) & 0xFF)); // R
                buffer.put((byte)((pixel >> 8)  & 0xFF)); // G
                buffer.put((byte)( pixel        & 0xFF)); // B
                buffer.put((byte)((pixel >> 24) & 0xFF)); // A
            }
            buffer.flip();
            GLFWImage image = GLFWImage.malloc();
            image.set(w, h, buffer);
            long cursor = glfwCreateCursor(image, hotX, hotY);
            image.free();
            return cursor;
        } catch (Exception e) {
            System.err.println("Failed to load cursor: " + resourcePath + " — " + e.getMessage());
            return 0L;
        }
    }
    public void setCursor(long cursor) {
        glfwSetCursor(handle, cursor);
    }

    public long handle() {return handle;}

    // CLOSING ---------------------------------------------------------------------------------------------------------

    @Override
    public void close() {
        glfwFreeCallbacks(handle);
        glfwDestroyWindow(handle);
        glfwTerminate();
    }
}
