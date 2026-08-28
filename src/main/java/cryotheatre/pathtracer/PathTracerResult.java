package cryotheatre.pathtracer;

import java.util.concurrent.atomic.AtomicInteger;

public final class PathTracerResult {
    public final int width, height;
    public final float[] pixels;
    public final AtomicInteger completedTiles = new AtomicInteger(0);
    public volatile int totalTiles;
    public volatile int completedSpp = 0;
    public volatile boolean done = false;
    public volatile boolean cancelled = false;

    public PathTracerResult(int width, int height) {
        this.width = width;
        this.height = height;
        this.pixels = new float[width * height * 3];
    }

    public void addSample(int x, int y, float r, float g, float b) {
        int idx = (y * width + x) * 3;
        pixels[idx] += r;
        pixels[idx + 1] += g;
        pixels[idx + 2] += b;
    }

    public void setPixel(int x, int y, float r, float g, float b) {
        int idx = (y * width + x) * 3;
        pixels[idx] = r;
        pixels[idx + 1] = g;
        pixels[idx + 2] = b;
    }

    public float[] getPixel(int x, int y, int spp) {
        int idx = (y * width + x) * 3;
        float inv = 1f / Math.max(1, spp);
        return new float[]{ pixels[idx] * inv, pixels[idx + 1] * inv, pixels[idx + 2] * inv };
    }

    public float progress() {
        return totalTiles > 0 ? (float) completedTiles.get() / totalTiles : 0f;
    }
}
