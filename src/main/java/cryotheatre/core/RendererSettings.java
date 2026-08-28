package cryotheatre.core;

/**
 * Central configuration for the rendering pipeline's optional systems.
 * Every field is a plain static so it can be flipped live from the editor
 * (hotkeys in InputHandler / Iteration, or a settings panel).
 */
public final class RendererSettings {

    private RendererSettings() {}

    // GENERAL ---------------------------------------------------------------------------------------------------------

    /** Show the on-screen debug overlay (F1). */
    public static boolean showDebugOverlay = false;

    /** Master switch for all post-processing work added on top of the base pass. */
    public static boolean postProcessingEnabled = true;

    // CULLING ---------------------------------------------------------------------------------------------------------

    /** Skip geometry whose world-space bounds fall outside the camera frustum (F7). */
    public static boolean frustumCulling = true;

    /** Skip geometry the depth buffer proves is fully hidden behind other geometry (F8). */
    public static boolean occlusionCulling = true;

    /** Distance past which a renderable is eligible for depth-buffer occlusion culling. */
    public static float occlusionMinDistance = 6.0f;

    /** Extra world units added to the test sphere so near geometry is never wrongly culled. */
    public static float occlusionBias = 0.35f;

    /** How often (in frames) the CPU depth readback runs. Lower = snappier, more CPU cost. */
    public static int occlusionReadbackInterval = 8;

    // MESH LOD --------------------------------------------------------------------------------------------------------

    /** Build + use simplified mesh LOD levels for distant objects. */
    public static boolean lodEnabled = true;

    /** Distance at which LOD level 1 (50% tris) kicks in. */
    public static float lodStartDistance = 18.0f;

    /** Distance at which LOD level 2 (25% tris) kicks in. */
    public static float lodMidDistance = 60.0f;

    /** Distance at which the cheapest LOD (12.5% tris) kicks in. */
    public static float lodFarDistance = 140.0f;

    // SSAO ------------------------------------------------------------------------------------------------------------

    /** Screen-space ambient occlusion (F2). */
    public static boolean ssaoEnabled = true;

    /** Occlusion sampling radius in world units. Small = tight contact shading only. */
    public static float ssaoRadius = 0.55f;

    /** Occlusion strength. 1.0 = full effect from the AO term. */
    public static float ssaoIntensity = 1.2f;

    /** Depth-bias that keeps geometry self-intersection halos away. */
    public static float ssaoBias = 0.028f;

    /** Powers the AO term up (keeps flat surfaces bright, deepens only contact creases). */
    public static float ssaoContrast = 1.35f;

    // BLOOM -----------------------------------------------------------------------------------------------------------

    /** Bloom (F3). */
    public static boolean bloomEnabled = true;

    /** HDR luminance threshold for the bright-pass. */
    public static float bloomThreshold = 0.85f;

    /** Bloom intensity multiplier applied at composite time. */
    public static float bloomIntensity = 0.35f;

    // TAA + MOTION BLUR -----------------------------------------------------------------------------------------------

    /** Temporal anti-aliasing (F4). */
    public static boolean taaEnabled = false;

    /** History blend factor; higher = more stable, more ghosting on movement. */
    public static float taaBlend = 0.93f;

    /** Screen-space motion blur applied in the composite (F9). */
    public static boolean motionBlurEnabled = true;

    /** Motion blur sample count (max). */
    public static int motionBlurSamples = 12;

    /** Motion blur strength (velocity multiplier). */
    public static float motionBlurStrength = 0.35f;

    /** Maximum blur radius in pixels. */
    public static float motionBlurMaxRadius = 12.0f;

    /** Shutter angle (1.0 = 360 degrees, full exposure). */
    public static float motionBlurShutterAngle = 1.0f;

    /** Minimum velocity (in pixels) before blur is applied. */
    public static float motionBlurMinVelocity = 0.5f;

    /** Debug visualization mode: 0=off, 1=raw velocity, 2=velocity XY, 3=dilated velocity, 4=tile max, 5=depth. */
    public static int motionBlurDebugMode = 0;

    // LIGHTING DEBUG (F10 cycles) -------------------------------------------------------------------------------------

    /** Lighting debug visualization: 0=off, 1=world normal, 2=world position, 3=point shadow term,
     *  4=cubemap face index, 5=raw cubemap depth, 6=froxel scatter, 7=NdotL. */
    public static int lightingDebugMode = 0;

    // ANTIALIASING ----------------------------------------------------------------------------------------------------

    /** Multisample anti-aliasing on the lighting pass. Requires a render-pass rebuild on toggle. */
    public static boolean msaaEnabled = true;

    /** Fast approximate anti-aliasing over the tonemapped image before present. */
    public static boolean fxaaEnabled = true;

    // SHADOWS ---------------------------------------------------------------------------------------------------------

    /** Render cubemap shadow maps for point lights. */
    public static boolean pointLightShadowsEnabled = true;

    /** Volumetric fog / god-ray scattering. */
    public static boolean volumetricLightingEnabled = true;

    // DEBUG OVERLAY (F3) -----------------------------------------------------------------------------------------------

    /** Show the F3 debug stats overlay. */
    public static boolean showDebugStats = false;

    // STATS (populated by Renderer each frame, read by the overlay) ---------------------------------------------------

    public static int visibleDraws = 0;
    public static int totalDrawCalls = 0;
    public static int transparentDrawCalls = 0;
    public static int totalTriangles = 0;
    public static int frustumCulled = 0;
    public static int occlusionCulled = 0;
    public static int lodSwitches = 0;
    public static long frameTimeMicros = 0;
    public static float deltaTimeMs = 0f;
    public static int windowWidth = 0;
    public static int windowHeight = 0;

    // GPU TIMING (populated by Renderer via timestamp queries) ---------------------------------------------------------

    /** GPU time for shadow pass in milliseconds. */
    public static float gpuShadowsMs = 0f;
    /** GPU time for deferred pass (G-buffer + lighting) in milliseconds. */
    public static float gpuDeferredMs = 0f;
    /** GPU time for velocity pass in milliseconds. */
    public static float gpuVelocityMs = 0f;
    /** GPU time for transparent pass in milliseconds. */
    public static float gpuTransparentMs = 0f;
    /** GPU time for compute pass (velocity reconstruction) in milliseconds. */
    public static float gpuComputeMs = 0f;
    /** GPU time for post-processing (volumetric+outline+TAA+tonemap+FXAA) in milliseconds. */
    public static float gpuPostMs = 0f;
    /** GPU time for volumetric composite in milliseconds. */
    public static float gpuVolumetricMs = 0f;
    /** GPU time for UI pass in milliseconds. */
    public static float gpuUiMs = 0f;
    /** Total GPU frame time in milliseconds. */
    public static float gpuTotalMs = 0f;

    // CPU TIMING (populated by Renderer) ------------------------------------------------------------------------------

    /** Total CPU time for the frame (from start of drawFrame to end) in milliseconds. */
    public static float cpuFrameMs = 0f;
    /** CPU time for physics cube updates in milliseconds. */
    public static float physicsMs = 0f;

    // PHYSICS CUBES ---------------------------------------------------------------------------------------------------

    /** How many cubes to spawn per click. Adjusted via +/- buttons in GraphicsPanel. */
    public static int physicsCubeSpawnCount = 10;

    /** Show the floor grid in the viewport. */
    public static boolean showFloor = false;

    // PATH TRACING -----------------------------------------------------------------------------------------------------

    /** True while the offline path tracer is running — main Vulkan pipeline enters minimal mode. */
    public static boolean pathTracingActive = false;
    /** Current SPP completed by the path tracer (updated each full pass). */
    public static int pathTracedSpp = 0;
    /** Target SPP for the current render. */
    public static int pathTracedTotalSpp = 0;
    /** Elapsed time in ms since the path tracer started. */
    public static long pathTracedElapsedMs = 0;
    /** Width of the path-traced output. */
    public static int pathTracedWidth = 0;
    /** Height of the path-traced output. */
    public static int pathTracedHeight = 0;
}
