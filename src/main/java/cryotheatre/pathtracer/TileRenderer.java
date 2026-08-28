package cryotheatre.pathtracer;

import org.joml.Vector3f;

public final class TileRenderer {
    private static final HaltonSampler halton = new HaltonSampler();
    private static final ThreadLocal<float[]> ORIGIN = ThreadLocal.withInitial(() -> new float[3]);
    private static final ThreadLocal<float[]> DIR = ThreadLocal.withInitial(() -> new float[3]);

    public static void traceTile(PathTracerResult result, SceneSnapshot scene, Bvh bvh,
                                  int tileX, int tileY, int tileSize, int sppSoFar, int maxBounces) {
        int w = result.width, h = result.height;
        int x0 = tileX, y0 = tileY;
        int x1 = Math.min(x0 + tileSize, w);
        int y1 = Math.min(y0 + tileSize, h);

        int sampleIndex = sppSoFar;

        for (int py = y0; py < y1; py++) {
            for (int px = x0; px < x1; px++) {
                float[] origin = ORIGIN.get();
                float[] dir = DIR.get();
                float jx = halton.sample(sampleIndex, 0);
                float jy = halton.sample(sampleIndex, 1);
                scene.camera.generateRay(px, py, jx, jy, origin, dir);

                Vector3f L = Integrator.trace(origin[0], origin[1], origin[2],
                        dir[0], dir[1], dir[2], scene, maxBounces, bvh);

                result.addSample(px, py, L.x, L.y, L.z);
            }
        }
    }

    private static final class HaltonSampler {
        private float halton(int index, int base) {
            float f = 1f, result = 0f;
            int i = index + 1;
            while (i > 0) {
                f /= base;
                result += f * (i % base);
                i /= base;
            }
            return result;
        }

        float sample(int index, int dimension) {
            return halton(index, dimension == 0 ? 2 : 3) - 0.5f;
        }
    }
}
