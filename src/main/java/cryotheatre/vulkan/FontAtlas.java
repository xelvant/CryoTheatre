package cryotheatre.vulkan;

import cryotheatre.core.UiFont;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;

/**
 * Bakes UiFont's hand-authored 5x7 bitmap glyphs into a single grid-packed R8 texture
 * ("Option B" — runtime bake, no external tooling, no asset pipeline). Call
 * FontAtlas.bake(vulkan) once at startup, hand the result to
 * EditorUiRenderer.setFontAtlas(...), and use FontAtlas.uvFor(char) wherever a UV
 * lookup is needed (EditorUiRenderer.addChar uses this internally).
 * <p>
 * Grid layout: fixed CHAR_SET order below, laid out left-to-right/top-to-bottom in a
 * square-ish grid sized to fit every glyph with 1px padding between cells (avoids
 * bilinear bleed from adjacent glyphs at small render scales).
 */
public final class FontAtlas {
    private static final int GLYPH_W = 5;
    private static final int GLYPH_H = 7;
    private static final int PADDING = 1; // px border per cell, prevents sampler bleed between glyphs

    // Fixed character set + order — must match what UiFont.vulkanDefault() actually defines
    // glyphs for. Anything not in this string falls back to a blank cell (see uvFor()).
    private static final String CHAR_SET =
            " .,:/-\\+*()[]|0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private static final int COLS = 10; // grid width in cells — CHAR_SET.length() / COLS rows, rounded up
    private static final int ROWS = (CHAR_SET.length() + COLS - 1) / COLS;

    private static final int CELL_W = GLYPH_W + PADDING * 2;
    private static final int CELL_H = GLYPH_H + PADDING * 2;
    private static final int ATLAS_W = COLS * CELL_W;
    private static final int ATLAS_H = ROWS * CELL_H;

    private static final Map<Character, Integer> CHAR_INDEX = new HashMap<>();
    static {
        for (int i = 0; i < CHAR_SET.length(); i++) {
            CHAR_INDEX.put(Character.toUpperCase(CHAR_SET.charAt(i)), i);
        }
    }

    private FontAtlas() {}

    /** UV rect for one glyph's cell (excluding its padding border). */
    public record GlyphUV(float u0, float v0, float u1, float v1) {}

    /**
     * Bakes the atlas texture from the given font's glyph bitmaps and uploads it as a
     * GpuTexture (R8_UNORM, coverage-only — 1.0 where a glyph pixel is set, 0.0 elsewhere).
     * Call once at startup; the result is engine-lifetime, not per-frame.
     */
    public static GpuTexture bake(VulkanContext vulkan, UiFont font) {
        byte[] pixels = new byte[ATLAS_W * ATLAS_H]; // zero-initialized = all transparent

        for (int i = 0; i < CHAR_SET.length(); i++) {
            char c = CHAR_SET.charAt(i);
            String[] glyph = font.glyph(c);
            int col = i % COLS;
            int row = i / COLS;
            int originX = col * CELL_W + PADDING;
            int originY = row * CELL_H + PADDING;

            for (int gy = 0; gy < glyph.length && gy < GLYPH_H; gy++) {
                String line = glyph[gy];
                for (int gx = 0; gx < line.length() && gx < GLYPH_W; gx++) {
                    if (line.charAt(gx) == '1') {
                        int px = originX + gx;
                        int py = originY + gy;
                        pixels[py * ATLAS_W + px] = (byte) 0xFF;
                    }
                }
            }
        }

        ByteBuffer buffer = memAlloc(pixels.length);
        try {
            buffer.put(pixels).flip();
            return Texture.fromR8Bytes(vulkan, ATLAS_W, ATLAS_H, buffer);
        } finally {
            memFree(buffer);
        }
    }

    /**
     * UV rect for a character's glyph cell. Falls back to the blank/space cell for any
     * character not present in CHAR_SET (rather than throwing — keeps text rendering
     * resilient to the occasional unsupported symbol).
     */
    public static GlyphUV uvFor(char c) {
        Integer index = CHAR_INDEX.get(Character.toUpperCase(c));
        if (index == null) index = CHAR_INDEX.get(' ');

        int col = index % COLS;
        int row = index / COLS;
        float u0 = (col * CELL_W + PADDING) / (float) ATLAS_W;
        float v0 = (row * CELL_H + PADDING) / (float) ATLAS_H;
        float u1 = u0 + GLYPH_W / (float) ATLAS_W;
        float v1 = v0 + GLYPH_H / (float) ATLAS_H;
        return new GlyphUV(u0, v0, u1, v1);
    }
}