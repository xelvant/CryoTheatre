package cryotheatre.pathtracer;

import cryotheatre.core.RendererSettings;
import cryotheatre.main.Iteration;
import org.lwjgl.system.MemoryUtil;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.*;

public final class PathTracerEngine {
    private static PathTracerResult result;
    private static SceneSnapshot snapshot;
    private static Bvh bvh;
    private static PathTracerSettings settings;
    private static GpuPathTracer gpuTracer;
    private static volatile boolean rendering = false;
    private static volatile boolean previewDirty = false;
    private static long startTimeMs;
    private static Iteration engineRef;

    public static boolean isRendering() { return rendering; }
    public static boolean isPreviewDirty() { boolean d = previewDirty; previewDirty = false; return d; }
    public static PathTracerResult result() { return result; }
    public static GpuPathTracer gpuTracer() { return gpuTracer; }
    public static int completedSpp() { return gpuTracer != null ? gpuTracer.frameCount() : 0; }

    public static void startRender(Iteration iter, PathTracerSettings cfg) {
        if (rendering) return;
        settings = cfg;
        rendering = true;
        startTimeMs = System.currentTimeMillis();
        engineRef = iter;

        RendererSettings.pathTracingActive = true;
        RendererSettings.pathTracedTotalSpp = cfg.spp;
        RendererSettings.pathTracedWidth = cfg.outputWidth;
        RendererSettings.pathTracedHeight = cfg.outputHeight;
        System.out.println("[GPU-PT] Starting render...");

        System.out.println("[GPU-PT] Extracting scene snapshot...");
        snapshot = SceneSnapshot.extract(iter, cfg.outputWidth, cfg.outputHeight);
        System.out.println("[GPU-PT] Triangles: " + snapshot.triangles.length
                + " | Materials: " + snapshot.materials.length
                + " | Lights: " + snapshot.lights.length);

        System.out.println("[GPU-PT] Building BVH...");
        long t0 = System.currentTimeMillis();
        bvh = new Bvh();
        bvh.build(snapshot.triangles);
        System.out.println("[GPU-PT] BVH built in " + (System.currentTimeMillis() - t0) + "ms"
                + " (" + bvh.nodes().length + " nodes)");

        System.out.println("[GPU-PT] Creating GPU compute path tracer...");
        gpuTracer = new GpuPathTracer(iter.vulkan, snapshot, bvh,
                cfg.maxBounces, cfg.outputWidth, cfg.outputHeight,
                iter.renderer.envCubemap(),
                cfg.saturation, cfg.tonemap);
        System.out.println("[GPU-PT] GPU path tracer ready. Dispatching per-frame.");

        previewDirty = true;
    }

    public static void advanceFrame() {
        if (gpuTracer == null) return;
        RendererSettings.pathTracedSpp = gpuTracer.frameCount();
        RendererSettings.pathTracedElapsedMs = System.currentTimeMillis() - startTimeMs;
        previewDirty = true;
        if (RendererSettings.pathTracedSpp >= RendererSettings.pathTracedTotalSpp) {
            rendering = false;
            exportResult();
            cleanupGpuResources();
            RendererSettings.pathTracingActive = false;
        }
    }

    private static void exportResult() {
        if (gpuTracer == null || settings == null) return;
        try {
            String timestamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").format(LocalDateTime.now());
            String filename = "pathtrace_" + timestamp + ".png";
            Path output = Paths.get(settings.outputPath, filename);
            gpuTracer.exportToFile(output);
        } catch (Exception e) {
            System.err.println("[GPU-PT] export failed: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private static void cleanupGpuResources() {
        if (gpuTracer != null) {
            gpuTracer.close();
            gpuTracer = null;
        }
    }

    public static void cancel() {
        rendering = false;
        cleanupGpuResources();
        RendererSettings.pathTracingActive = false;
    }

    public static void dismiss() {
        cancel();
        result = null;
        snapshot = null;
        bvh = null;
        RendererSettings.pathTracingActive = false;
        RendererSettings.pathTracedSpp = 0;
        RendererSettings.pathTracedTotalSpp = 0;
    }
}
