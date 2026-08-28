package cryotheatre.core;

import cryotheatre.audience.Stage;
import cryotheatre.audience.TransformGizmo;
import cryotheatre.audience.Wardrobe;
import cryotheatre.audience.SpotLight;
import cryotheatre.main.Iteration;
import cryotheatre.vulkan.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static cryotheatre.core.Loader.TransparencyMode.BLEND;
import static cryotheatre.vulkan.VulkanContext.MAX_FRAMES_IN_FLIGHT;
import static org.lwjgl.stb.STBImageWrite.stbi_write_png;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

public class Renderer implements AutoCloseable {

    // CLASSES ---------------------------------------------------------------------------------------------------------

    private final Iteration engine;
    private final VulkanContext vulkan;

    private GraphicsPipeline pipeline;
    private final GraphicsPipeline.CameraUniformBuffer cameraUbo;
    private GraphicsPipeline lightingPipeline;
    private GraphicsPipeline debugGridPipeline;
    private final GraphicsPipeline toneMapPipeline;
    private final GraphicsPipeline toneMapDirectPipeline;
    private final GraphicsPipeline momentGenPipeline;
    private final GraphicsPipeline momentResolvePipeline;
    private final GraphicsPipeline fxaaPipeline;
    private final GraphicsPipeline volumetricCompositePipeline;
    private final GraphicsPipeline outlineMaskPipeline;
    private final GraphicsPipeline outlineCompositePipeline;
    private final GraphicsPipeline gizmoPipeline;
    private final Mesh gizmoArrowMesh;
    private final Mesh gizmoCubeMesh;
    private final Mesh gizmoRingMesh;
    private final Mesh gizmoCameraMesh;
    private final GraphicsPipeline ghostPipeline;
    private final OutlineDescriptorSet outlineDescriptorSet;
    private final ComputePipeline histogramPipeline;
    private final ComputePipeline reducePipeline;
    private ComputePipeline irradiancePipeline;
    private ComputePipeline prefilterPipeline;
    private ComputePipeline brdfLutPipeline;
    private ComputePipeline froxelInjectPipeline;

    private final ShadowPipeline shadowPipeline;
    private final PointLightShadows pointLightShadows;
    private final ProbeCapturePipeline probeCapturePipeline;

    private LightingDescriptorSets lightingDescriptorSets;
    private final TransparentDescriptorSets transparentDescriptorSets;
    private final ToneMapDescriptorSet toneMapDescriptorSet;
    private final HistogramDescriptorSet histogramDescriptorSet;
    private final ReduceDescriptorSet reduceDescriptorSet;
    private EnvironmentCubemap envCubemap;

    private IrradianceDescriptorSet irradianceDescriptorSet;
    private PrefilterDescriptorSet prefilterDescriptorSet;
    private BrdfLutDescriptorSet brdfLutDescriptorSet;
    private final ProbeViewProjDescriptorSet probeViewProjDescriptorSet;
    private final FxaaDescriptorSet fxaaDescriptorSet;
    private final VolumetricCompositeDescriptorSet volumetricCompositeDescriptorSet;

    private final ShadowMap shadowMap;
    private final SpotShadowMap spotShadowMap;
    private EnvironmentCubemap.IrradianceMap irradianceMap;
    private EnvironmentCubemap.PrefilteredEnvMap prefilteredEnvMap;
    private EnvironmentCubemap.BrdfLutMap brdfLutMap;

    private final Texture3D froxelVolume;
    private final VolumetricUniformBuffer volumetricUbo;
    private VolumetricDescriptorSet volumetricDescriptorSet;

    private final ReconstructDescriptorSet reconstructDescriptorSet;
    private final ComputePipeline reconstructPipeline;
    private final ComputePipeline tileMaxPipeline;
    private final TileMaxDescriptorSet tileMaxDescriptorSet;
    private final ComputePipeline dilatePipeline;
    private final DilateDescriptorSet dilateDescriptorSet;
    private final MotionHistory motionHistory;
    private final GraphicsPipeline velocityPipeline;
    private final VelocityPassDescriptorSet velocityPassDescriptorSet;
    private final VkCommandBuffer[] velocityCommandBuffers;
    public  final long[] velocityFinishedSemaphores;
    private final SsaoDescriptorSet ssaoDescriptorSet;
    private final ComputePipeline ssaoPipeline;
    private final SsaoBlurDescriptorSet ssaoBlurDescriptorSet;
    private final ComputePipeline ssaoBlurPipeline;
    private final Bloom bloom;
    private final ComputePipeline bloomBrightpassPipeline;
    private final ComputePipeline bloomDownPipeline;
    private final ComputePipeline bloomUpPipeline;
    private final TaaDescriptorSet[] taaDescriptorSets;
    private final GraphicsPipeline taaPipeline;
    private final VkCommandBuffer[] taaCommandBuffers;
    private final long[] taaFinishedSemaphores;


    // VARIABLES -------------------------------------------------------------------------------------------------------

    private int currentFrame = 0;
    private int lastPresentedImageIndex = 0;
    private final long[] inFlightFences;
    private final long[] imageAvailableSemaphores;
    private final long[] renderFinishedSemaphores;
    public  final long[] deferredFinishedSemaphores;
    public  final long[] transparentFinishedSemaphores;
    public  final long[] computeFinishedSemaphores;
    public  final long[] shadowFinishedSemaphores;
    public  final long[] fxaaFinishedSemaphores;
    public  final long[] volumetricCompositeFinishedSemaphores;
    public  final long[] outlineFinishedSemaphores;
    public  final long[] uiFinishedSemaphores;
    public  final long[] previewFinishedSemaphores;


    private final VkCommandBuffer[] transparentCommandBuffers;
    private final VkCommandBuffer[] toneMapCommandBuffers;
    private final VkCommandBuffer[] computeCommandBuffers;
    private final VkCommandBuffer[] shadowCommandBuffers;
    private final VkCommandBuffer[] fxaaCommandBuffers;
    private final VkCommandBuffer[] volumetricCompositeCommandBuffers;
    private final VkCommandBuffer[] outlineCommandBuffers;
    private final VkCommandBuffer[] uiCommandBuffers;
    private final VkCommandBuffer[] previewCommandBuffers;

    private final ReflectionProbe[] boundProbeSlots = new ReflectionProbe[LightingDescriptorSets.MAX_PROBES];
    private Mesh floorMesh;
    private final List<Renderable> renderables = new ArrayList<>();
    private final List<Renderable> transparentRenderables = new ArrayList<>();
    private final java.util.Map<Integer, Renderable> renderablesById = new java.util.HashMap<>();
    private int nextObjectId = 1;

    private final ThumbnailPipeline thumbnailPipeline;
    private final java.util.Map<String, ThumbnailTexture> thumbnailCache = new java.util.HashMap<>();
    private final java.util.Set<String> thumbnailQueue = new java.util.LinkedHashSet<>();
    private final GraphicsPipeline.CameraUniformBuffer thumbnailCameraUbo;

    private final SpherePipeline spherePipeline;
    private final Mesh sphereMesh;
    private final GraphicsPipeline.CameraUniformBuffer sphereCameraUbo;
    private final java.util.Map<String, ThumbnailTexture> materialSphereCache = new java.util.HashMap<>();
    private final java.util.Map<String, DescriptorSets> sphereDescriptorCache = new java.util.HashMap<>();

    private final java.util.Map<String, ThumbnailCameraInfo> thumbnailCameraCache = new java.util.HashMap<>();
    private final java.util.Map<Wardrobe.Actor.Part, DescriptorSets> previewDescriptorCache = new java.util.HashMap<>();

    private final BakeStagePipeline bakeStagePipeline;
    private final GraphicsPipeline.CameraUniformBuffer bakeStageCameraUbo;
    private ThumbnailTexture bakeStageTexture;
    private Mesh bakeStagePlateMesh;
    private Mesh bakeStageDomeMesh;
    private final Light bakeStageLight = Light.spotlight()
            .position(0, 2.5f, 0)
            .direction(0, -1, 0)
            .color(1.0f, 0.98f, 0.92f)
            .intensity(2.5f);
    private String bakeStageActorShortId = null;
    private Wardrobe.Actor bakeStageActor = null;
    private final java.util.List<Renderable> bakeStageRenderables = new ArrayList<>();
    private final java.util.Map<Renderable, DescriptorSets> bakeStageDescriptorCache = new java.util.HashMap<>();
    private float bakeStageRadius = 1f;

    // Orbit-camera state for the interactive bake stage viewport (mirrors previewYaw/Pitch/Distance).
    private float bakeStageYaw = (float) Math.toRadians(45.0);
    private float bakeStagePitch = (float) Math.toRadians(28.0);
    private float bakeStageDistance = -1f; // -1 = not framed yet, auto-frames on next capture
    private final Vector3f bakeStagePanOffset = new Vector3f();
    private boolean bakeStageDirty = true; // set whenever orbit/pan/zoom changes; consumed once per frame

    private static final int MAX_VERTICES = 262_144;
    private static final int FLOATS_PER_VERTEX = 6;

    private static final int FROXEL_WIDTH = 240;
    private static final int FROXEL_HEIGHT = 140;
    private static final int FROXEL_DEPTH = 64;

    private String previewShortId = null;
    private float previewYaw = 0f;
    private float previewPitch = 0.35f;
    private float previewDistance = -1f;
    private float previewSpinVelocity = 0.35f;
    private float previewCurrentSpin = 0.35f;

    private String dragGhostShortId = null;
    private Vector3f dragGhostPosition = null;
    private final Vector3f previewPanOffset = new Vector3f();

    private final java.util.Map<Renderable, ProbeCaptureDescriptorSets> probeCaptureDescriptors = new java.util.HashMap<>();
    private final float[] vertices = new float[MAX_VERTICES * FLOATS_PER_VERTEX];
    private final Buffer vertexBuffer;
    private int meshesProcessed = 0;
    private final java.util.Set<Mesh> syncedMeshes = new java.util.HashSet<>();

    private final float[] currentJitter = new float[2];
    private final int[] taaHistoryBank = new int[MAX_FRAMES_IN_FLIGHT];
    private int taaFrame = 0;
    private boolean taaHdrInputOnVolumetric = false;

    private int[] plSortedByDistance;   // listIndex sorted by distance to camera
    private int[] plShadowSlot;        // listIndex -> shadow slot (-1 = none)

    public boolean loadHdri = true;
    private boolean environmentBaked = false;

    // PHYSICS CUBES ---------------------------------------------------------------------------------------------------

    private Mesh physicsCubeMeshTemplate;
    private final List<PhysicsCube> physicsCubes = new ArrayList<>();
    private final java.util.Set<PhysicsCube> syncedPhysicsCubes = new java.util.HashSet<>();

    // PATH TRACING PREVIEW --------------------------------------------------------------------------------------------

    private Texture ptPreviewTexture;

    // GPU TIMESTAMP QUERIES ------------------------------------------------------------------------------------------

    private static final int TSQ_SHADOWS = 0;
    private static final int TSQ_DEFERRED = 2;
    private static final int TSQ_VELOCITY = 4;
    private static final int TSQ_TRANSPARENT = 6;
    private static final int TSQ_COMPUTE = 8;
    private static final int TSQ_VOLUMETRIC = 10;
    private static final int TSQ_UI = 12;
    private static final int TSQ_COUNT = 14;
    private long queryPool;
    private float timestampPeriodNs;
    private long[][] timestampResults; // [MAX_FRAMES_IN_FLIGHT][TSQ_COUNT]

    // CPU TIMING
    private long cpuFrameStartNs;

    // INIT ------------------------------------------------------------------------------------------------------------

    public Renderer(Iteration engine, VulkanContext vulkan) {
        this.engine = engine;
        this.vulkan = vulkan;

        long[][] sync = vulkan.createSyncObjects();
        this.imageAvailableSemaphores = sync[0];
        this.renderFinishedSemaphores = sync[1];
        deferredFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create deferred finished semaphore");
                deferredFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }

        this.reconstructDescriptorSet = new ReconstructDescriptorSet(vulkan);
        this.reconstructPipeline = new ComputePipeline(vulkan, "neighbourhood_reconstruct.comp",
                ReconstructDescriptorSet.sharedLayoutHandle(vulkan), 8); // vec2 screenSize

        this.tileMaxPipeline = new ComputePipeline(vulkan, "velocity_tile.comp",
                TileMaxDescriptorSet.sharedLayoutHandle(vulkan), 0);
        this.tileMaxDescriptorSet = new TileMaxDescriptorSet(vulkan);

        this.dilatePipeline = new ComputePipeline(vulkan, "velocity_dilate.comp",
                DilateDescriptorSet.sharedLayoutHandle(vulkan), 8); // vec2 screenSize
        this.dilateDescriptorSet = new DilateDescriptorSet(vulkan);

        this.motionHistory = new MotionHistory();

        this.velocityPipeline = GraphicsPipeline.velocity(vulkan);
        this.velocityPassDescriptorSet = new VelocityPassDescriptorSet(vulkan);
        this.velocityCommandBuffers = vulkan.createWrappedCommandBuffers();
        velocityFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create velocity finished semaphore");
                velocityFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }

        this.ssaoDescriptorSet = new SsaoDescriptorSet(vulkan);
        this.ssaoPipeline = new ComputePipeline(vulkan, "ssao.comp",
                SsaoDescriptorSet.sharedLayoutHandle(vulkan), 96); // viewMatrix + projParams + aoParams

        this.ssaoBlurDescriptorSet = new SsaoBlurDescriptorSet(vulkan);
        this.ssaoBlurPipeline = new ComputePipeline(vulkan, "ssao_blur.comp",
                SsaoBlurDescriptorSet.sharedLayoutHandle(vulkan), 64 + 16); // viewMatrix + direction/radius/pad

        this.bloom = new Bloom(vulkan);
        this.bloomBrightpassPipeline = new ComputePipeline(vulkan, "bloom_brightpass.comp",
                Bloom.sharedLayoutHandle(vulkan), 16); // texelSize + threshold + softKnee
        this.bloomDownPipeline = new ComputePipeline(vulkan, "bloom_down.comp",
                Bloom.sharedLayoutHandle(vulkan), 16); // texelSize + pad
        this.bloomUpPipeline = new ComputePipeline(vulkan, "bloom_up.comp",
                Bloom.sharedLayoutHandle(vulkan), 16); // uvScale + intensity + pad

        this.toneMapPipeline = GraphicsPipeline.toneMap(vulkan);
        this.toneMapDirectPipeline = GraphicsPipeline.toneMapDirect(vulkan);
        this.toneMapDescriptorSet = new ToneMapDescriptorSet(vulkan, bloom.levelImageView(0));
        this.toneMapCommandBuffers = vulkan.createWrappedCommandBuffers();
        transparentFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create transparent finished semaphore");
                transparentFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }

        this.shadowCommandBuffers = vulkan.createWrappedCommandBuffers();
        shadowFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create shadow finished semaphore");
                shadowFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }

        this.fxaaPipeline = GraphicsPipeline.fxaa(vulkan);
        this.ghostPipeline = GraphicsPipeline.ghost(vulkan);
        this.fxaaDescriptorSet = new FxaaDescriptorSet(vulkan);
        this.fxaaCommandBuffers = vulkan.createWrappedCommandBuffers();
        fxaaFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create FXAA finished semaphore");
                fxaaFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }

        this.histogramDescriptorSet = new HistogramDescriptorSet(vulkan);
        this.reduceDescriptorSet = new ReduceDescriptorSet(vulkan);

        // push constants: histogram = 2 ints (width, height), reduce = 1 int + 1 float
        this.histogramPipeline = new ComputePipeline(vulkan, "luminance_histogram.comp",
                HistogramDescriptorSet.sharedLayoutHandle(vulkan), 2 * Integer.BYTES);
        this.reducePipeline = new ComputePipeline(vulkan, "luminance_reduce.comp",
                ReduceDescriptorSet.sharedLayoutHandle(vulkan), Integer.BYTES + Float.BYTES);

        this.computeCommandBuffers = vulkan.createWrappedCommandBuffers();
        computeFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create compute finished semaphore");
                computeFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }
        this.inFlightFences = sync[2];

        this.vertexBuffer = new Buffer(vulkan, (long) vertices.length * Float.BYTES,
                VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);

        this.pipeline = new GraphicsPipeline(vulkan);
        this.cameraUbo = new GraphicsPipeline.CameraUniformBuffer(vulkan);
        this.lightingPipeline = new GraphicsPipeline(vulkan, true);
        this.debugGridPipeline = GraphicsPipeline.debugGrid(vulkan);

        float floorSize = 250f;
        float[] floorVerts = {
             -floorSize, 0f,  floorSize,    0f,1f,0f,   0f,0f,    1f,0f,0f,
              floorSize, 0f,  floorSize,    0f,1f,0f,   1f,0f,    1f,0f,0f,
              floorSize, 0f, -floorSize,    0f,1f,0f,   1f,1f,    1f,0f,0f,
             -floorSize, 0f, -floorSize,    0f,1f,0f,   0f,1f,    1f,0f,0f,
        };
        int[] floorIndices = { 0, 2, 1, 3, 2, 0 };
        Mesh.MeshData floorData = new Mesh.MeshData(floorVerts, floorIndices);
        Texture floorDiffuse   = new Texture(vulkan, 180, 180, 180, 255);
        Texture floorNormal    = new Texture(vulkan, 128, 128, 255, 255);
        Texture floorRoughness = new Texture(vulkan, 204, 204, 204, 255);
        Texture floorMetallic  = new Texture(vulkan, 0, 0, 0, 255);
        Mesh mesh = new Mesh(vulkan, floorData, new Transform(),
                Loader.TransparencyMode.OPAQUE,
                floorDiffuse, floorNormal, floorRoughness, floorMetallic,
                0.8f, 0.0f, false);
        this.floorMesh = mesh;
        engine.wardrobe.loader.meshes.add(mesh);

        this.probeCapturePipeline = new ProbeCapturePipeline(vulkan, ReflectionProbe.captureSize());
        this.probeViewProjDescriptorSet = new ProbeViewProjDescriptorSet(vulkan);

        this.thumbnailPipeline = new ThumbnailPipeline(vulkan);
        this.thumbnailCameraUbo = new GraphicsPipeline.CameraUniformBuffer(vulkan);

        this.spherePipeline = new SpherePipeline(vulkan);
        this.sphereMesh = new Mesh(vulkan, Mesh.SphereMesh.get());
        this.sphereCameraUbo = new GraphicsPipeline.CameraUniformBuffer(vulkan);

        this.bakeStagePipeline = new BakeStagePipeline(vulkan);
        this.bakeStageCameraUbo = new GraphicsPipeline.CameraUniformBuffer(vulkan);

        this.shadowMap = new ShadowMap(vulkan);
        this.shadowPipeline = new ShadowPipeline(vulkan, shadowMap.renderPass(), ShadowMap.size());
        this.spotShadowMap = new SpotShadowMap(vulkan);
        this.pointLightShadows = new PointLightShadows(vulkan);

        this.froxelVolume = new Texture3D(vulkan, FROXEL_WIDTH, FROXEL_HEIGHT, FROXEL_DEPTH, VK_FORMAT_R16G16B16A16_SFLOAT);
        this.volumetricUbo = new VolumetricUniformBuffer(vulkan);

        this.volumetricCompositeCommandBuffers = vulkan.createWrappedCommandBuffers();
        volumetricCompositeFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create volumetric composite finished semaphore");
                volumetricCompositeFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }

        this.uiCommandBuffers = vulkan.createWrappedCommandBuffers();
        uiFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create UI finished semaphore");
                uiFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }

        this.previewCommandBuffers = vulkan.createWrappedCommandBuffers();
        previewFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create preview finished semaphore");
                previewFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }

        this.volumetricCompositePipeline = GraphicsPipeline.volumetricComposite(vulkan);
        this.volumetricCompositeDescriptorSet = new VolumetricCompositeDescriptorSet(vulkan,
                vulkan.gBufferDepth, vulkan.gBuffer.positionView(),
                froxelVolume.imageView(), froxelVolume.sampler());

        this.outlineMaskPipeline = GraphicsPipeline.outlineMask(vulkan);
        this.outlineCompositePipeline = GraphicsPipeline.outlineComposite(vulkan);
        this.outlineDescriptorSet = new OutlineDescriptorSet(vulkan, vulkan.outlineColorImageView());
        this.outlineCommandBuffers = vulkan.createWrappedCommandBuffers();
        this.gizmoPipeline = GraphicsPipeline.gizmo(vulkan);
        this.gizmoArrowMesh = new Mesh(vulkan, Mesh.GizmoMeshes.arrow());
        this.gizmoCubeMesh = new Mesh(vulkan, Mesh.GizmoMeshes.cubeTip());
        this.gizmoRingMesh = new Mesh(vulkan, Mesh.GizmoMeshes.ring());
        this.gizmoCameraMesh = new Mesh(vulkan, Mesh.GizmoMeshes.camera());
        outlineFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create outline finished semaphore");
                outlineFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }

        this.transparentDescriptorSets = new TransparentDescriptorSets(vulkan);

        this.taaPipeline = GraphicsPipeline.taa(vulkan);
        this.taaDescriptorSets = new TaaDescriptorSet[MAX_FRAMES_IN_FLIGHT];
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            this.taaDescriptorSets[i] = new TaaDescriptorSet(vulkan);
        }
        this.taaCommandBuffers = vulkan.createWrappedCommandBuffers();
        taaFinishedSemaphores = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer pSemaphore = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                if (vkCreateSemaphore(vulkan.device(), semaphoreInfo, null, pSemaphore) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create TAA finished semaphore");
                taaFinishedSemaphores[i] = pSemaphore.get(0);
            }
        }

        this.momentGenPipeline = GraphicsPipeline.momentGeneration(vulkan);
        this.momentResolvePipeline = GraphicsPipeline.momentResolve(vulkan);
        this.transparentCommandBuffers = vulkan.createWrappedCommandBuffers();

        // Timestamp query pool for GPU timing
        try (MemoryStack stack = stackPush()) {
            VkQueryPoolCreateInfo queryPoolInfo = VkQueryPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO)
                    .queryType(VK_QUERY_TYPE_TIMESTAMP)
                    .queryCount(TSQ_COUNT);
            LongBuffer pQueryPool = stack.mallocLong(1);
            vkCreateQueryPool(vulkan.device(), queryPoolInfo, null, pQueryPool);
            queryPool = pQueryPool.get(0);
            VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.calloc(stack);
            vkGetPhysicalDeviceProperties(vulkan.physicalDevice(), props);
            timestampPeriodNs = props.limits().timestampPeriod();
            timestampResults = new long[MAX_FRAMES_IN_FLIGHT][TSQ_COUNT];
        }
    }

    /**
     * Deferred environment-light baking: HDRI load + irradiance / prefilter / BRDF-LUT bakes,
     * then the lighting + volumetric descriptor sets that consume them. Split out of the
     * constructor so the startup card can display these logs on the project-load screen.
     * Must be called once, after construction and before the first frame.
     */
    public void createEnvironmentLighting(String name) {
        this.envCubemap = new EnvironmentCubemap(vulkan);
        if (loadHdri) envCubemap.loadAndConvert("/hdri/" + name + ".hdr");
        else envCubemap.clearToBlack();

        this.irradianceMap = new EnvironmentCubemap.IrradianceMap(vulkan);
        this.irradianceDescriptorSet = new IrradianceDescriptorSet(vulkan, envCubemap, irradianceMap);
        this.irradiancePipeline = new ComputePipeline(vulkan, "irradiance_convolve.comp",
                IrradianceDescriptorSet.sharedLayoutHandle(vulkan), Integer.BYTES);
        runIrradianceConvolution();

        this.prefilteredEnvMap = new EnvironmentCubemap.PrefilteredEnvMap(vulkan);
        this.prefilterDescriptorSet = new PrefilterDescriptorSet(vulkan, envCubemap.imageView(), envCubemap.sampler());
        this.prefilterPipeline = new ComputePipeline(vulkan, "prefilter_specular.comp",
                PrefilterDescriptorSet.sharedLayoutHandle(vulkan), 2 * Float.BYTES + Integer.BYTES);
        runPrefilterConvolution();

        this.brdfLutMap = new EnvironmentCubemap.BrdfLutMap(vulkan);
        this.brdfLutDescriptorSet = new BrdfLutDescriptorSet(vulkan, brdfLutMap);
        this.brdfLutPipeline = new ComputePipeline(vulkan, "brdf_lut.comp",
                BrdfLutDescriptorSet.sharedLayoutHandle(vulkan), 0);
        runBrdfLutBake();
        environmentBaked = true;

        this.lightingDescriptorSets = new LightingDescriptorSets(vulkan, vulkan.gBuffer, vulkan.gBufferDepth,
                envCubemap, irradianceMap, prefilteredEnvMap, brdfLutMap, shadowMap, engine.spotlight, spotShadowMap);
        lightingDescriptorSets.updatePointLightShadows(pointLightShadows,
                prefilteredEnvMap.imageView(), prefilteredEnvMap.sampler());

        this.volumetricDescriptorSet = new VolumetricDescriptorSet(vulkan, shadowMap,
                lightingDescriptorSets.lightViewProjUboHandleForVolumetrics(),
                LightingDescriptorSets.LIGHT_VIEW_PROJ_UBO_SIZE_PUBLIC,
                froxelVolume.imageView(),
                volumetricUbo.handle(), VolumetricUniformBuffer.BYTE_SIZE,
                spotShadowMap, engine.spotlight.spotLightBufferHandle(), engine.spotlight.spotLightBufferRange());

        this.froxelInjectPipeline = new ComputePipeline(vulkan, "froxel_inject.comp",
                VolumetricDescriptorSet.sharedLayoutHandle(vulkan), 0);
    }

    /**
     * Synchronously reads the last presented (tonemapped, UI-composited) swapchain image back
     * to the CPU and writes it as a PNG (the project's auto-captured preview). Call only while
     * the engine is idle-ish (Save/Export actions) — it waits for the device.
     */
    public void capturePreview(Path output) {
        try (MemoryStack stack = stackPush()) {
            vkDeviceWaitIdle(vulkan.device());

            int w = vulkan.swapchainExtentWidth();
            int h = vulkan.swapchainExtentHeight();
            if (w <= 0 || h <= 0) return;

            long image = vulkan.swapchainImages()[lastPresentedImageIndex];
            long bytes = (long) w * h * 4;

            Buffer staging = new Buffer(vulkan, bytes,
                    VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            try {
                VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();

                // PRESENT_SRC -> TRANSFER_SRC so the copy can read it
                VkImageMemoryBarrier.Buffer toTransfer = VkImageMemoryBarrier.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                        .oldLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR)
                        .newLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                        .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .image(image)
                        .srcAccessMask(0)
                        .dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
                toTransfer.subresourceRange(r -> r
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(0).layerCount(1));
                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                        0, null, null, toTransfer);

                VkBufferImageCopy.Buffer copyRegion = VkBufferImageCopy.calloc(1, stack)
                        .bufferOffset(0)
                        .bufferRowLength(0).bufferImageHeight(0);
                copyRegion.imageSubresource()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .mipLevel(0)
                        .baseArrayLayer(0)
                        .layerCount(1);
                copyRegion.imageOffset(o -> o.x(0).y(0).z(0));
                copyRegion.imageExtent(e -> e.width(w).height(h).depth(1));
                vkCmdCopyImageToBuffer(cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        staging.handle(), copyRegion);

                // back to PRESENT_SRC so the swapchain stays presentable
                VkImageMemoryBarrier.Buffer toPresent = VkImageMemoryBarrier.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                        .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                        .newLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR)
                        .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .image(image)
                        .srcAccessMask(VK_ACCESS_TRANSFER_READ_BIT)
                        .dstAccessMask(0);
                toPresent.subresourceRange(r -> r
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(0).layerCount(1));
                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                        0, null, null, toPresent);

                vulkan.endSingleTimeCommands(cmd);

                PointerBuffer ppData = stack.mallocPointer(1);
                if (vkMapMemory(vulkan.device(), staging.memory(), 0, bytes, 0, ppData) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to map preview buffer");
                ByteBuffer bgra = ppData.getByteBuffer(0, (int) bytes);
                // w*h*4 for a fullscreen window is multi-megabyte — far past the LWJGL
                // MemoryStack cap (1MB), so this must live off-heap, not on the stack.
                ByteBuffer rgba = org.lwjgl.system.MemoryUtil.memAlloc((int) bytes);
                try {
                    for (int i = 0; i < (int) bytes; i += 4) {
                        byte b = bgra.get(i);
                        byte g = bgra.get(i + 1);
                        byte r = bgra.get(i + 2);
                        byte a = bgra.get(i + 3);
                        rgba.put(i, r);
                        rgba.put(i + 1, g);
                        rgba.put(i + 2, b);
                        rgba.put(i + 3, a);
                    }
                    vkUnmapMemory(vulkan.device(), staging.memory());

                    Path abs = output.toAbsolutePath();
                    Path parent = abs.getParent();
                    if (parent != null) {
                        try {
                            java.nio.file.Files.createDirectories(parent);
                        } catch (java.io.IOException ignored) {}
                    }
                    int written = stbi_write_png(abs.toString(), w, h, 4, rgba, w * 4) ? 1 : 0;
                    if (written == 0) throw new IllegalStateException("STB failed to write " + abs);
                    System.out.println("[renderer] preview captured -> " + abs);
                } finally {
                    org.lwjgl.system.MemoryUtil.memFree(rgba);
                }
            } finally {
                staging.close();
            }
        }
    }

    // CALLER METHODS --------------------------------------------------------------------------------------------------

    public void run(float deltaTime) {
        drawFrame(deltaTime);
    }

    public void drawFrame(float deltaTime) {
        cpuFrameStartNs = System.nanoTime();

        // Reset per-frame debug stats
        RendererSettings.totalDrawCalls = 0;
        RendererSettings.transparentDrawCalls = 0;
        RendererSettings.totalTriangles = 0;
        RendererSettings.visibleDraws = renderables.size() + transparentRenderables.size();

        // Update physics cubes
        long physStart = System.nanoTime();
        updatePhysicsCubes(deltaTime);
        RendererSettings.physicsMs = (System.nanoTime() - physStart) / 1_000_000.0f;

        try (MemoryStack stack = stackPush()) {
            vkWaitForFences(vulkan.device(), inFlightFences[currentFrame], true, Long.MAX_VALUE);

            // Read GPU timestamps from the frame whose fence we just waited on (guarantees completion)
            readTimestamps(currentFrame);

            Texture.collectDeferred(vulkan);

            // MSAA toggle → rebuild render pass, MSAA/depth buffers, framebuffers and the base-render-pass pipelines
            int targetMsaa = RendererSettings.msaaEnabled ? vulkan.maxUsableSampleCount() : VK_SAMPLE_COUNT_1_BIT;
            if (vulkan.msaaSamples != targetMsaa) {
                vulkan.setMsaaSamples(targetMsaa);
                pipeline.close();
                lightingPipeline.close();
                debugGridPipeline.close();
                pipeline = new GraphicsPipeline(vulkan);
                lightingPipeline = new GraphicsPipeline(vulkan, true);
                debugGridPipeline = GraphicsPipeline.debugGrid(vulkan);
            }

            IntBuffer imageIndexBuf = stack.ints(0);
            int result = vkAcquireNextImageKHR(vulkan.device(), vulkan.swapchain(), Long.MAX_VALUE,
                    imageAvailableSemaphores[currentFrame], VK_NULL_HANDLE, imageIndexBuf);
            if (result == VK_ERROR_OUT_OF_DATE_KHR) return;
            if (result != VK_SUCCESS && result != VK_SUBOPTIMAL_KHR)
                throw new IllegalStateException("Failed to acquire swapchain image. VkResult: " + result);

            int imageIndex = imageIndexBuf.get(0);
            lastPresentedImageIndex = imageIndex;
            vkResetFences(vulkan.device(), inFlightFences[currentFrame]);

            // per-frame TAA sub-pixel jitter; the base projection stays unjittered for motion vectors
            if (RendererSettings.taaEnabled) {
                float[] jitter = taaJitter(taaFrame);
                currentJitter[0] = jitter[0];
                currentJitter[1] = jitter[1];
                taaFrame++;
            } else {
                currentJitter[0] = 0f;
                currentJitter[1] = 0f;
            }

            // Update MotionHistory with current camera matrices (unjittered for velocity)
            motionHistory.updateCamera(engine.lens.getViewMatrix(), engine.lens.getProjectionMatrix());

            // UPDATE METHODS

            vkResetCommandBuffer(vulkan.frameCommandBuffer(currentFrame), 0);
            vkResetCommandBuffer(transparentCommandBuffers[currentFrame], 0);
            vkResetCommandBuffer(computeCommandBuffers[currentFrame], 0);
            vkResetCommandBuffer(toneMapCommandBuffers[currentFrame], 0);
            vkResetCommandBuffer(shadowCommandBuffers[currentFrame], 0);
            vkResetCommandBuffer(fxaaCommandBuffers[currentFrame], 0);
            vkResetCommandBuffer(volumetricCompositeCommandBuffers[currentFrame], 0);
            vkResetCommandBuffer(uiCommandBuffers[currentFrame], 0);
            vkResetCommandBuffer(previewCommandBuffers[currentFrame], 0);
            vkResetCommandBuffer(taaCommandBuffers[currentFrame], 0);
            vkResetCommandBuffer(velocityCommandBuffers[currentFrame], 0);

            // --- PATH TRACING BYPASS: skip all heavy GPU passes, just show PT preview via UI ---
            if (RendererSettings.pathTracingActive) {

                vkResetCommandBuffer(uiCommandBuffers[currentFrame], 0);
                recordUiCommandBuffer(uiCommandBuffers[currentFrame], imageIndex, stack);

                VkSubmitInfo uiSubmit = VkSubmitInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                        .waitSemaphoreCount(1)
                        .pWaitSemaphores(stack.longs(imageAvailableSemaphores[currentFrame]))
                        .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT))
                        .pCommandBuffers(stack.pointers(uiCommandBuffers[currentFrame]))
                        .pSignalSemaphores(stack.longs(uiFinishedSemaphores[currentFrame]));

                result = vkQueueSubmit(vulkan.graphicsQueue(), uiSubmit, inFlightFences[currentFrame]);
                if (result != VK_SUCCESS)
                    throw new IllegalStateException("Failed to submit PT UI command buffer. VkResult: " + result);

                VkPresentInfoKHR presentInfo = VkPresentInfoKHR.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PRESENT_INFO_KHR)
                        .pWaitSemaphores(stack.longs(uiFinishedSemaphores[currentFrame]))
                        .swapchainCount(1)
                        .pSwapchains(stack.longs(vulkan.swapchain()))
                        .pImageIndices(imageIndexBuf);

                result = vkQueuePresentKHR(vulkan.presentQueue(), presentInfo);
                if (result == VK_ERROR_OUT_OF_DATE_KHR || result == VK_SUBOPTIMAL_KHR) {
                    currentFrame = (currentFrame + 1) % MAX_FRAMES_IN_FLIGHT;
                    return;
                }
                if (result != VK_SUCCESS)
                    throw new IllegalStateException("Failed to present PT frame. VkResult: " + result);

                motionHistory.endFrame();
                RendererSettings.cpuFrameMs = (System.nanoTime() - cpuFrameStartNs) / 1_000_000.0f;
                currentFrame = (currentFrame + 1) % MAX_FRAMES_IN_FLIGHT;
                return;
            }
            // --- END PATH TRACING BYPASS ---

            processLoadQueue();
            syncRenderables();
            updateTextureStreaming();
            processThumbnailQueue();
            updateBakeStageIfDirty();
            renderAssetPreviewIfOpen(deltaTime, stack, previewCommandBuffers[currentFrame]);

            updateActiveProbes(engine.probeManager.selectActiveProbes(cameraWorldPosition()));

            updateVolumetricUbo();
            ShadowCascades shadowCascades = computeShadowCascades();

            // Sort point lights by distance, assign shadow map slots
            if (RendererSettings.pointLightShadowsEnabled) {
                assignPointLightShadowSlots();
            } else {
                plShadowSlot = null;
            }
            // Assign spot shadow map slots: first 4 spotlights get layers 0-3
            for (int i = 0; i < Math.min(engine.spotlight.spotLightCount(), SpotShadowMap.maxLayers()); i++) {
                engine.spotlight.setSpotShadowMapIndex(i, i);
            }
            engine.spotlight.upload();
            recordShadowCommandBuffer(shadowCommandBuffers[currentFrame], stack, shadowCascades);

            VkSubmitInfo shadowSubmit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .pCommandBuffers(stack.pointers(shadowCommandBuffers[currentFrame]))
                    .pSignalSemaphores(stack.longs(shadowFinishedSemaphores[currentFrame]));

            result = vkQueueSubmit(vulkan.graphicsQueue(), shadowSubmit, VK_NULL_HANDLE);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to submit shadow command buffer. VkResult: " + result);

            recordCommandBuffer(vulkan.frameCommandBuffer(currentFrame), imageIndex, stack, deltaTime, shadowCascades);

            VkSubmitInfo deferredSubmit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .waitSemaphoreCount(2)
                    .pWaitSemaphores(stack.longs(imageAvailableSemaphores[currentFrame], shadowFinishedSemaphores[currentFrame]))
                    .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT))
                    .pCommandBuffers(stack.pointers(vulkan.frameCommandBuffer(currentFrame)))
                    .pSignalSemaphores(stack.longs(deferredFinishedSemaphores[currentFrame]));

            result = vkQueueSubmit(vulkan.graphicsQueue(), deferredSubmit, VK_NULL_HANDLE);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to submit deferred command buffer. VkResult: " + result);

            recordVelocityCommandBuffer(velocityCommandBuffers[currentFrame], stack);

            VkSubmitInfo velocitySubmit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .waitSemaphoreCount(1)
                    .pWaitSemaphores(stack.longs(deferredFinishedSemaphores[currentFrame]))
                    .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_VERTEX_INPUT_BIT))
                    .pCommandBuffers(stack.pointers(velocityCommandBuffers[currentFrame]))
                    .pSignalSemaphores(stack.longs(velocityFinishedSemaphores[currentFrame]));

            result = vkQueueSubmit(vulkan.graphicsQueue(), velocitySubmit, VK_NULL_HANDLE);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to submit velocity command buffer. VkResult: " + result);

            recordTransparentCommandBuffer(transparentCommandBuffers[currentFrame], imageIndex, stack);

            VkSubmitInfo transparentSubmit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .waitSemaphoreCount(1)
                    .pWaitSemaphores(stack.longs(velocityFinishedSemaphores[currentFrame]))
                    .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT))
                    .pCommandBuffers(stack.pointers(transparentCommandBuffers[currentFrame]))
                    .pSignalSemaphores(stack.longs(transparentFinishedSemaphores[currentFrame]));

            result = vkQueueSubmit(vulkan.graphicsQueue(), transparentSubmit, VK_NULL_HANDLE);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to submit transparent command buffer. VkResult: " + result);

            recordComputeCommandBuffer(computeCommandBuffers[currentFrame], stack, deltaTime);

            VkSubmitInfo computeSubmit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .waitSemaphoreCount(1)
                    .pWaitSemaphores(stack.longs(transparentFinishedSemaphores[currentFrame]))
                    .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT))
                    .pCommandBuffers(stack.pointers(computeCommandBuffers[currentFrame]))
                    .pSignalSemaphores(stack.longs(computeFinishedSemaphores[currentFrame]));

            result = vkQueueSubmit(vulkan.graphicsQueue(), computeSubmit, VK_NULL_HANDLE);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to submit compute command buffer. VkResult: " + result);

            vkResetCommandBuffer(volumetricCompositeCommandBuffers[currentFrame], 0);
            recordVolumetricCompositeCommandBuffer(volumetricCompositeCommandBuffers[currentFrame], stack);

            VkSubmitInfo volumetricSubmit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .waitSemaphoreCount(1)
                    .pWaitSemaphores(stack.longs(computeFinishedSemaphores[currentFrame]))
                    .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT))
                    .pCommandBuffers(stack.pointers(volumetricCompositeCommandBuffers[currentFrame]))
                    .pSignalSemaphores(stack.longs(volumetricCompositeFinishedSemaphores[currentFrame]));

            result = vkQueueSubmit(vulkan.graphicsQueue(), volumetricSubmit, VK_NULL_HANDLE);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to submit volumetric composite command buffer. VkResult: " + result);

            VkSubmitInfo previewSubmit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .pCommandBuffers(stack.pointers(previewCommandBuffers[currentFrame]))
                    .pSignalSemaphores(stack.longs(previewFinishedSemaphores[currentFrame]));

            result = vkQueueSubmit(vulkan.graphicsQueue(), previewSubmit, VK_NULL_HANDLE);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to submit preview command buffer. VkResult: " + result);

            vkResetCommandBuffer(outlineCommandBuffers[currentFrame], 0);
            recordOutlineCommandBuffer(outlineCommandBuffers[currentFrame], stack);

            VkSubmitInfo outlineSubmit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .waitSemaphoreCount(1)
                    .pWaitSemaphores(stack.longs(volumetricCompositeFinishedSemaphores[currentFrame]))
                    .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT))
                    .pCommandBuffers(stack.pointers(outlineCommandBuffers[currentFrame]))
                    .pSignalSemaphores(stack.longs(outlineFinishedSemaphores[currentFrame]));

            result = vkQueueSubmit(vulkan.graphicsQueue(), outlineSubmit, VK_NULL_HANDLE);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to submit outline command buffer. VkResult: " + result);

            boolean taaOn = RendererSettings.taaEnabled;
            boolean fxaaOn = RendererSettings.fxaaEnabled;

            if (taaOn && taaHdrInputOnVolumetric) {
                toneMapDescriptorSet.updateHdrInput(vulkan.taaOutputImageView());
                taaHdrInputOnVolumetric = false;
            } else if (!taaOn && !taaHdrInputOnVolumetric) {
                toneMapDescriptorSet.updateHdrInput(vulkan.volumetricOutputImageView());
                taaHdrInputOnVolumetric = true;
            }

            vkResetCommandBuffer(taaCommandBuffers[currentFrame], 0);
            if (taaOn) {
                recordTaaCommandBuffer(taaCommandBuffers[currentFrame], stack);

                VkSubmitInfo taaSubmit = VkSubmitInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                        .waitSemaphoreCount(1)
                        .pWaitSemaphores(stack.longs(outlineFinishedSemaphores[currentFrame]))
                        .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT))
                        .pCommandBuffers(stack.pointers(taaCommandBuffers[currentFrame]))
                        .pSignalSemaphores(stack.longs(taaFinishedSemaphores[currentFrame]));

                result = vkQueueSubmit(vulkan.graphicsQueue(), taaSubmit, VK_NULL_HANDLE);
                if (result != VK_SUCCESS)
                    throw new IllegalStateException("Failed to submit TAA command buffer. VkResult: " + result);
            }

            recordToneMapCommandBuffer(toneMapCommandBuffers[currentFrame], imageIndex, stack);

            // tone map waits on whatever produced its HDR input: the TAA pass, or the outline pass when TAA is off;
            // it signals either FXAA (FXAA on) or the render-finished semaphore (FXAA off, straight to swapchain)
            long toneMapWait = taaOn ? taaFinishedSemaphores[currentFrame] : outlineFinishedSemaphores[currentFrame];
            long toneMapSignal = fxaaOn ? fxaaFinishedSemaphores[currentFrame] : renderFinishedSemaphores[currentFrame];

            VkSubmitInfo toneMapSubmit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .waitSemaphoreCount(1)
                    .pWaitSemaphores(stack.longs(toneMapWait))
                    .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT))
                    .pCommandBuffers(stack.pointers(toneMapCommandBuffers[currentFrame]))
                    .pSignalSemaphores(stack.longs(toneMapSignal));

            result = vkQueueSubmit(vulkan.graphicsQueue(), toneMapSubmit, VK_NULL_HANDLE);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to submit tone map command buffer. VkResult: " + result);

            if (fxaaOn) {
                recordFxaaCommandBuffer(fxaaCommandBuffers[currentFrame], imageIndex, stack);

                VkSubmitInfo fxaaSubmit = VkSubmitInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                        .waitSemaphoreCount(1)
                        .pWaitSemaphores(stack.longs(fxaaFinishedSemaphores[currentFrame]))
                        .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT))
                        .pCommandBuffers(stack.pointers(fxaaCommandBuffers[currentFrame]))
                        .pSignalSemaphores(stack.longs(renderFinishedSemaphores[currentFrame]));

                result = vkQueueSubmit(vulkan.graphicsQueue(), fxaaSubmit, VK_NULL_HANDLE);
                if (result != VK_SUCCESS)
                    throw new IllegalStateException("Failed to submit FXAA command buffer. VkResult: " + result);
            }

            recordUiCommandBuffer(uiCommandBuffers[currentFrame], imageIndex, stack);

            VkSubmitInfo uiSubmit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .waitSemaphoreCount(2)
                    .pWaitSemaphores(stack.longs(renderFinishedSemaphores[currentFrame], previewFinishedSemaphores[currentFrame]))
                    .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT))
                    .pCommandBuffers(stack.pointers(uiCommandBuffers[currentFrame]))
                    .pSignalSemaphores(stack.longs(uiFinishedSemaphores[currentFrame]));

            result = vkQueueSubmit(vulkan.graphicsQueue(), uiSubmit, inFlightFences[currentFrame]);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to submit UI command buffer. VkResult: " + result);

            VkPresentInfoKHR presentInfo = VkPresentInfoKHR.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PRESENT_INFO_KHR)
                    .pWaitSemaphores(stack.longs(uiFinishedSemaphores[currentFrame]))
                    .swapchainCount(1)
                    .pSwapchains(stack.longs(vulkan.swapchain()))
                    .pImageIndices(imageIndexBuf);

            result = vkQueuePresentKHR(vulkan.presentQueue(), presentInfo);
            if (result == VK_ERROR_OUT_OF_DATE_KHR || result == VK_SUBOPTIMAL_KHR) {
                currentFrame = (currentFrame + 1) % MAX_FRAMES_IN_FLIGHT;
                return;
            }
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to present swapchain image. VkResult: " + result);

            motionHistory.endFrame();

            RendererSettings.cpuFrameMs = (System.nanoTime() - cpuFrameStartNs) / 1_000_000.0f;
            currentFrame = (currentFrame + 1) % MAX_FRAMES_IN_FLIGHT;
        }
    }

    private void readTimestamps(int frame) {
        try (MemoryStack stack = stackPush()) {
            LongBuffer pResult = stack.mallocLong(TSQ_COUNT);
            int flags = VK_QUERY_RESULT_64_BIT;
            int result = vkGetQueryPoolResults(vulkan.device(), queryPool, 0, TSQ_COUNT,
                    pResult, 8L, flags);
            if (result != VK_SUCCESS) return;

            float nsToMs = timestampPeriodNs / 1_000_000.0f;
            for (int i = 0; i < TSQ_COUNT; i++) {
                timestampResults[frame][i] = pResult.get(i);
            }

            long[][] r = timestampResults;
            RendererSettings.gpuShadowsMs    = Math.max(0, (r[frame][1] - r[frame][0])) * nsToMs;
            RendererSettings.gpuDeferredMs   = Math.max(0, (r[frame][3] - r[frame][2])) * nsToMs;
            RendererSettings.gpuVelocityMs   = Math.max(0, (r[frame][5] - r[frame][4])) * nsToMs;
            RendererSettings.gpuTransparentMs= Math.max(0, (r[frame][7] - r[frame][6])) * nsToMs;
            RendererSettings.gpuComputeMs    = Math.max(0, (r[frame][9] - r[frame][8])) * nsToMs;
            RendererSettings.gpuVolumetricMs = Math.max(0, (r[frame][11] - r[frame][10])) * nsToMs;
            RendererSettings.gpuUiMs         = Math.max(0, (r[frame][13] - r[frame][12])) * nsToMs;
            RendererSettings.gpuTotalMs = RendererSettings.gpuShadowsMs + RendererSettings.gpuDeferredMs
                    + RendererSettings.gpuVelocityMs + RendererSettings.gpuTransparentMs
                    + RendererSettings.gpuComputeMs + RendererSettings.gpuVolumetricMs
                    + RendererSettings.gpuUiMs;
        }
    }

    private void recordVelocityCommandBuffer(VkCommandBuffer cmd, MemoryStack stack) {
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queryPool, TSQ_VELOCITY);

        VkClearValue.Buffer clearValues = VkClearValue.calloc(2, stack);
        clearValues.get(0).color(c -> c.float32(stack.floats(0.0f, 0.0f, 0.0f, 0.0f))); // velocity
        clearValues.get(1).depthStencil(d -> d.depth(1.0f).stencil(0));                    // depth

        VkRenderPassBeginInfo rpInfo = VkRenderPassBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                .renderPass(VulkanContext.velocityRenderPassHandle())
                .framebuffer(vulkan.velocityFramebuffer())
                .renderArea(r -> r.offset(o -> o.x(0).y(0))
                        .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight())))
                .pClearValues(clearValues);

        vkCmdBeginRenderPass(cmd, rpInfo, VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, velocityPipeline.handle());
        setViewport(cmd, stack);

        // Upload velocity camera UBO (view, projection, prevView, prevProjection, screenSize)
        Matrix4f baseProj = engine.lens.getProjectionMatrix();
        Matrix4f viewMatrix = engine.lens.getViewMatrix();
        velocityPassDescriptorSet.upload(
                viewMatrix, baseProj,
                motionHistory.prevView(), motionHistory.prevProjection(),
                vulkan.swapchainExtentWidth(), vulkan.swapchainExtentHeight());

        drawMeshesVelocity(cmd, stack);

        vkCmdEndRenderPass(cmd);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queryPool, TSQ_VELOCITY + 1);

        if (vkEndCommandBuffer(cmd) != VK_SUCCESS)
            throw new IllegalStateException("Failed to record velocity command buffer");
    }

    private void recordTransparentCommandBuffer(VkCommandBuffer cmd, int imageIndex, MemoryStack stack) {
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queryPool, TSQ_TRANSPARENT);

        // Clear values: 4 moment attachments (0,0), 1 reveal (1.0 = fully revealed initially), depth (load, no clear), swapchain (load)
        VkClearValue.Buffer clearValues = VkClearValue.calloc(8, stack);  // was 7, now 8
        for (int i = 0; i < 4; i++) {
            clearValues.get(i).color(c -> c.float32(stack.floats(0f, 0f, 0f, 0f)));
        }
        clearValues.get(4).color(c -> c.float32(stack.floats(1f, 0f, 0f, 0f)));        // reveal
        clearValues.get(5).color(c -> c.float32(stack.floats(0f, 0f, 0f, 0f)));        // colorAccum
        clearValues.get(6).depthStencil(d -> d.depth(1.0f).stencil(0));           // depth
        clearValues.get(7).color(c -> c.float32(stack.floats(0f, 0f, 0f, 1f)));        // swapchain

        VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                .renderPass(VulkanContext.transparentRenderPassHandle())
                .framebuffer(vulkan.transparentFramebuffer())
                .pClearValues(clearValues);
        renderPassInfo.renderArea()
                .offset(o -> o.x(0).y(0))
                .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

        vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);

        // Subpass 0: moment generation
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, momentGenPipeline.handle());
        setViewport(cmd, stack);
        drawMeshes(cmd, stack, true); // transparent renderables only

        vkCmdNextSubpass(cmd, VK_SUBPASS_CONTENTS_INLINE);

        // Subpass 1: moment resolve
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, momentResolvePipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, momentResolvePipeline.pipelineLayout(), 0, stack.longs(transparentDescriptorSets.handle()), null);
        vkCmdDraw(cmd, 3, 1, 0, 0);

        vkCmdEndRenderPass(cmd);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queryPool, TSQ_TRANSPARENT + 1);
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS) {
            throw new IllegalStateException("Failed to record transparent command buffer");
        }
    }
    private void recordVolumetricCompositeCommandBuffer(VkCommandBuffer cmd, MemoryStack stack) {
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queryPool, TSQ_VOLUMETRIC);

        VkClearValue.Buffer clearValues = VkClearValue.calloc(1, stack);
        clearValues.get(0).color(c -> c.float32(stack.floats(0f, 0f, 0f, 1f)));

        VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                .renderPass(VulkanContext.volumetricRenderPassHandle())
                .framebuffer(vulkan.volumetricFramebuffer())
                .pClearValues(clearValues);
        renderPassInfo.renderArea()
                .offset(o -> o.x(0).y(0))
                .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

        vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, volumetricCompositePipeline.handle());
        setViewport(cmd, stack);
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, volumetricCompositePipeline.pipelineLayout(),
                0, stack.longs(volumetricCompositeDescriptorSet.handle()), null);

        Matrix4f viewProj = new Matrix4f(engine.lens.getProjectionMatrix()).mul(engine.lens.getViewMatrix());
        Matrix4f invViewProj = new Matrix4f(viewProj).invert();
        Vector3f cameraPos = cameraWorldPosition();

        ByteBuffer push = stack.malloc(96);
        invViewProj.get(0, push);
        push.putFloat(64, cameraPos.x);
        push.putFloat(68, cameraPos.y);
        push.putFloat(72, cameraPos.z);
        push.putFloat(76, 0.1f);    // nearPlane — match volumetricUbo
        push.putFloat(80, 250.0f);  // farPlane — match volumetricUbo
        push.putInt(92, RendererSettings.lightingDebugMode);
        vkCmdPushConstants(cmd, volumetricCompositePipeline.pipelineLayout(), VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);

        vkCmdDraw(cmd, 3, 1, 0, 0);
        vkCmdEndRenderPass(cmd);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queryPool, TSQ_VOLUMETRIC + 1);
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS)
            throw new IllegalStateException("Failed to record volumetric composite command buffer");
    }
    private void recordOutlineCommandBuffer(VkCommandBuffer cmd, MemoryStack stack) {
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);

        Wardrobe.Roles selectedRoles = engine.stage != null ? engine.stage.selectedActor : null;
        if (selectedRoles != null) {
            VkClearValue.Buffer clearValues = VkClearValue.calloc(1, stack);
            clearValues.get(0).color(c -> c.float32(stack.floats(0f, 0f, 0f, 1f)));

            VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                    .renderPass(VulkanContext.outlineRenderPassHandle())
                    .framebuffer(vulkan.outlineFramebuffer())
                    .pClearValues(clearValues);
            renderPassInfo.renderArea()
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

            vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);

            // SUBPASS 0 — render the selected actor's meshes into the R8 mask (actor selections only)
            Matrix4f viewProj = new Matrix4f(engine.lens.getProjectionMatrix());
            viewProj.m02(viewProj.m02() + 2.0f * currentJitter[0] / vulkan.swapchainExtentWidth());
            viewProj.m12(viewProj.m12() + 2.0f * currentJitter[1] / vulkan.swapchainExtentHeight());
            viewProj.mul(engine.lens.getViewMatrix());
            if (selectedRoles instanceof Wardrobe.Actor selected && selected.visible()) {
                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, outlineMaskPipeline.handle());
                setViewport(cmd, stack);
                drawSelectionMask(cmd, stack, selected, viewProj, renderables);
                drawSelectionMask(cmd, stack, selected, viewProj, transparentRenderables);
            }

            vkCmdNextSubpass(cmd, VK_SUBPASS_CONTENTS_INLINE);

            // SUBPASS 1 — edge-detect the mask and blend the outline onto the HDR color
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, outlineCompositePipeline.handle());
            setViewport(cmd, stack);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, outlineCompositePipeline.pipelineLayout(),
                    0, stack.longs(outlineDescriptorSet.handle()), null);

            ByteBuffer push = stack.malloc(8);
            push.putFloat(0, vulkan.swapchainExtentWidth());
            push.putFloat(4, vulkan.swapchainExtentHeight());
            vkCmdPushConstants(cmd, outlineCompositePipeline.pipelineLayout(), VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);
            vkCmdDraw(cmd, 3, 1, 0, 0);

            drawGizmo(cmd, stack, viewProj);

            vkCmdEndRenderPass(cmd);
        }
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS)
            throw new IllegalStateException("Failed to record outline command buffer");
    }
    private void drawSelectionMask(VkCommandBuffer cmd, MemoryStack stack, Wardrobe.Actor selected,
                                   Matrix4f viewProj, List<Renderable> targets) {
        if (targets.isEmpty()) return;
        for (Renderable r : targets) {
            if (r.mesh().actor() != selected) continue;
            try (MemoryStack drawStack = stackPush()) {
                ByteBuffer pushData = drawStack.malloc(128);
                r.transform().toMatrix().get(0, pushData);
                viewProj.get(64, pushData);
                vkCmdPushConstants(cmd, outlineMaskPipeline.pipelineLayout(), VK_SHADER_STAGE_VERTEX_BIT, 0, pushData);
                vkCmdBindVertexBuffers(cmd, 0, drawStack.longs(r.mesh().vertexBuffer()), drawStack.longs(0));
                vkCmdBindIndexBuffer(cmd, r.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(cmd, r.mesh().indexCount(), 1, 0, 0, 0);
            }
        }
    }
    /** Draws the transform gizmo handles on top of the selection outline (outline subpass 1). */
    private void drawGizmo(VkCommandBuffer cmd, MemoryStack stack, Matrix4f viewProj) {
        Stage stage = engine.stage;
        if (stage == null || stage.editorMode != Stage.EditorMode.EDITOR || stage.isConfirmOpen()) return;
        if (stage.selectedActor instanceof cryotheatre.audience.SceneCamera) return;
        TransformGizmo gizmo = stage.transformGizmo;

        Mesh mesh = switch (gizmo.mode) {
            case TRANSLATE -> gizmoArrowMesh;
            case SCALE -> gizmoCubeMesh;
            case ROTATE -> gizmoRingMesh;
        };

        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, gizmoPipeline.handle());

        for (TransformGizmo.Axis axis : TransformGizmo.Axis.values()) {
            boolean highlight = gizmo.hoveredAxis == axis || gizmo.activeAxis == axis;
            boolean dimmed = gizmo.dragging && gizmo.activeAxis != axis;
            float[] color = axisColor(axis);
            float intensity = highlight ? 1f : (dimmed ? 0.12f : 0.55f);

            Matrix4f model = new Matrix4f()
                    .translate(gizmo.origin)
                    .scale(gizmo.size)
                    .mul(axisAlignment(axis));

            try (MemoryStack drawStack = stackPush()) {
                ByteBuffer pushData = drawStack.malloc(80);
                new Matrix4f(viewProj).mul(model).get(0, pushData);
                pushData.putFloat(64, color[0] * intensity);
                pushData.putFloat(68, color[1] * intensity);
                pushData.putFloat(72, color[2] * intensity);
                pushData.putFloat(76, 1f);
                vkCmdPushConstants(cmd, gizmoPipeline.pipelineLayout(),
                        VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, pushData);
                vkCmdBindVertexBuffers(cmd, 0, drawStack.longs(mesh.vertexBuffer()), drawStack.longs(0));
                vkCmdBindIndexBuffer(cmd, mesh.indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(cmd, mesh.indexCount(), 1, 0, 0, 0);
            }
        }
        drawCameraGizmos(cmd, stack, viewProj);
    }
    /** Draws 3D camera frustum gizmos for all SceneCameras. */
    private void drawCameraGizmos(VkCommandBuffer cmd, MemoryStack stack, Matrix4f viewProj) {
        Stage stage = engine.stage;
        if (stage == null) return;
        for (cryotheatre.audience.SceneCamera cam : engine.wardrobe.sceneCameras) {
            boolean selected = stage.selectedActor == cam;
            boolean isActive = stage.activeCamera == cam;
            float cr = 0.92f, cg = 0.85f, cb = 0.25f;
            float intensity = selected ? 1f : (isActive ? 0.9f : 0.6f);
            if (isActive && selected) { cr = 0.3f; cg = 0.85f; cb = 0.3f; }

            Matrix4f model = new Matrix4f()
                    .translate(cam.transform().position())
                    .rotateY(cam.transform().rotation().y)
                    .rotateX(cam.transform().rotation().x)
                    .rotateZ(cam.transform().rotation().z)
                    .scale(0.5f);

            try (MemoryStack drawStack = stackPush()) {
                ByteBuffer pushData = drawStack.malloc(80);
                new Matrix4f(viewProj).mul(model).get(0, pushData);
                pushData.putFloat(64, cr * intensity);
                pushData.putFloat(68, cg * intensity);
                pushData.putFloat(72, cb * intensity);
                pushData.putFloat(76, 1f);
                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, gizmoPipeline.handle());
                vkCmdPushConstants(cmd, gizmoPipeline.pipelineLayout(),
                        VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, pushData);
                vkCmdBindVertexBuffers(cmd, 0, drawStack.longs(gizmoCameraMesh.vertexBuffer()), drawStack.longs(0));
                vkCmdBindIndexBuffer(cmd, gizmoCameraMesh.indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(cmd, gizmoCameraMesh.indexCount(), 1, 0, 0, 0);
            }
        }
    }
    /** Rotates the +X-aligned handle meshes onto their axis: +X, +Y (rotateZ +90°), +Z (rotateY -90°). */
    private static Matrix4f axisAlignment(TransformGizmo.Axis axis) {
        return switch (axis) {
            case X -> new Matrix4f();
            case Y -> new Matrix4f().rotateZ((float) Math.PI / 2f);
            case Z -> new Matrix4f().rotateY(-(float) Math.PI / 2f);
        };
    }
    private static float[] axisColor(TransformGizmo.Axis axis) {
        return switch (axis) {
            case X -> new float[] { 1f, 0.2f, 0.2f };
            case Y -> new float[] { 0.2f, 1f, 0.2f };
            case Z -> new float[] { 0.2f, 0.45f, 1f };
        };
    }
    private void recordTaaCommandBuffer(VkCommandBuffer cmd, MemoryStack stack) {
        int bank = taaHistoryBank[currentFrame];
        taaDescriptorSets[currentFrame].updateHistory(vulkan.taaHistoryImageView()[currentFrame][bank]);
        taaHistoryBank[currentFrame] ^= 1;

        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);

        VkClearValue.Buffer clearValues = VkClearValue.calloc(2, stack);
        clearValues.get(0).color(c -> c.float32(stack.floats(0f, 0f, 0f, 0f)));
        clearValues.get(1).color(c -> c.float32(stack.floats(0f, 0f, 0f, 0f)));

        VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                .renderPass(VulkanContext.taaRenderPassHandle())
                .framebuffer(vulkan.taaFramebuffer(currentFrame, bank))
                .pClearValues(clearValues);
        renderPassInfo.renderArea()
                .offset(o -> o.x(0).y(0))
                .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

        vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, taaPipeline.handle());
        setViewport(cmd, stack);
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, taaPipeline.pipelineLayout(),
                0, stack.longs(taaDescriptorSets[currentFrame].handle()), null);

        ByteBuffer push = stack.malloc(32);
        push.putFloat(0, 1.0f / vulkan.swapchainExtentWidth());
        push.putFloat(4, 1.0f / vulkan.swapchainExtentHeight());
        push.putFloat(8, currentJitter[0]);
        push.putFloat(12, currentJitter[1]);
        push.putFloat(16, 0.8f);  // blend (history weight for static pixels)
        push.putFloat(20, 0.7f);  // sharpen
        push.putFloat(24, 1.0f);  // sharpen clamp
        push.putFloat(28, 0.0f);  // pad
        vkCmdPushConstants(cmd, taaPipeline.pipelineLayout(), VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);

        vkCmdDraw(cmd, 3, 1, 0, 0);
        vkCmdEndRenderPass(cmd);
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS)
            throw new IllegalStateException("Failed to record TAA command buffer");
    }
    private void recordToneMapCommandBuffer(VkCommandBuffer cmd, int imageIndex, MemoryStack stack) {
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);

        boolean fxaaOn = RendererSettings.fxaaEnabled;

        VkClearValue.Buffer clearValues = VkClearValue.calloc(1, stack);
        clearValues.get(0).color(c -> c.float32(stack.floats(0f, 0f, 0f, 1f)));

        VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                .renderPass(fxaaOn ? VulkanContext.toneMapRenderPassHandle() : VulkanContext.toneMapDirectRenderPassHandle())
                .framebuffer(fxaaOn ? vulkan.toneMapFramebuffer(imageIndex) : vulkan.toneMapDirectFramebuffer(imageIndex))
                .pClearValues(clearValues);
        renderPassInfo.renderArea()
                .offset(o -> o.x(0).y(0))
                .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

        vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);

        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS,
                fxaaOn ? toneMapPipeline.handle() : toneMapDirectPipeline.handle());
        setViewport(cmd, stack);
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, toneMapPipeline.pipelineLayout(),
                0, stack.longs(toneMapDescriptorSet.handle()), null);

        ByteBuffer tmPush = stack.malloc(36);
        tmPush.putFloat(0, vulkan.swapchainExtentWidth());
        tmPush.putFloat(4, vulkan.swapchainExtentHeight());
        tmPush.putFloat(8, RendererSettings.motionBlurEnabled ? 1.0f : 0.0f);
        tmPush.putFloat(12, RendererSettings.motionBlurStrength);
        tmPush.putInt(16, RendererSettings.motionBlurSamples);
        tmPush.putFloat(20, RendererSettings.motionBlurMaxRadius);
        tmPush.putFloat(24, RendererSettings.motionBlurShutterAngle);
        tmPush.putFloat(28, RendererSettings.motionBlurMinVelocity);
        tmPush.putInt(32, RendererSettings.motionBlurDebugMode);
        vkCmdPushConstants(cmd, toneMapPipeline.pipelineLayout(),
                VK_SHADER_STAGE_FRAGMENT_BIT, 0, tmPush);

        vkCmdDraw(cmd, 3, 1, 0, 0);

        vkCmdEndRenderPass(cmd);
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS)
            throw new IllegalStateException("Failed to record tone map command buffer");
    }
    private void recordComputeCommandBuffer(VkCommandBuffer cmd, MemoryStack stack, float deltaTime) {
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queryPool, TSQ_COMPUTE);

        // --- HISTOGRAM BUILD ---
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, histogramPipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, histogramPipeline.pipelineLayout(),
                0, stack.longs(histogramDescriptorSet.handle()), null);

        ByteBuffer histPush = stack.malloc(2 * Integer.BYTES);
        histPush.putInt(0, vulkan.swapchainExtentWidth());
        histPush.putInt(4, vulkan.swapchainExtentHeight());
        vkCmdPushConstants(cmd, histogramPipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, histPush);

        int groupsX = (vulkan.swapchainExtentWidth() + 15) / 16;
        int groupsY = (vulkan.swapchainExtentHeight() + 15) / 16;
        vkCmdDispatch(cmd, groupsX, groupsY, 1);

        // BARRIER: histogram writes must finish before reduce reads
        VkMemoryBarrier.Buffer histBarrier = VkMemoryBarrier.calloc(1, stack)
                .sType(VK_STRUCTURE_TYPE_MEMORY_BARRIER)
                .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
        vkCmdPipelineBarrier(cmd,
                VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                0, histBarrier, null, null);

        // --- HISTOGRAM REDUCE ---
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, reducePipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, reducePipeline.pipelineLayout(),
                0, stack.longs(reduceDescriptorSet.handle()), null);

        int totalPixels = vulkan.swapchainExtentWidth() * vulkan.swapchainExtentHeight();
        ByteBuffer reducePush = stack.malloc(Integer.BYTES + Float.BYTES);
        reducePush.putInt(0, totalPixels);
        reducePush.putFloat(4, deltaTime);
        vkCmdPushConstants(cmd, reducePipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, reducePush);

        vkCmdDispatch(cmd, 1, 1, 1); // single workgroup, 256 threads (thread 0 does the work)

        // BARRIER: reduce write to luminance buffer must finish before tone map fragment shader reads it
        VkMemoryBarrier.Buffer reduceBarrier = VkMemoryBarrier.calloc(1, stack)
                .sType(VK_STRUCTURE_TYPE_MEMORY_BARRIER)
                .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
        vkCmdPipelineBarrier(cmd,
                VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                0, reduceBarrier, null, null);

        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, froxelInjectPipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, froxelInjectPipeline.pipelineLayout(),
                0, stack.longs(volumetricDescriptorSet.handle()), null);

        int froxelGroupsX = (FROXEL_WIDTH + 7) / 8;
        int froxelGroupsY = (FROXEL_HEIGHT + 7) / 8;
        if (RendererSettings.volumetricLightingEnabled) {
            vkCmdDispatch(cmd, froxelGroupsX, froxelGroupsY, 1);
        } else {
            // Clear the froxel volume to black so the composite pass reads zero scatter/transmittance
            VkClearColorValue clearColor = VkClearColorValue.calloc(stack).float32(stack.floats(0f, 0f, 0f, 0f));
            VkImageSubresourceRange clearRange = VkImageSubresourceRange.calloc(stack)
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(1);
            vkCmdClearColorImage(cmd, froxelVolume.image(), VK_IMAGE_LAYOUT_GENERAL, clearColor, clearRange);
        }

        VkImageMemoryBarrier.Buffer froxelBarrier = VkImageMemoryBarrier.calloc(1, stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(froxelVolume.image())
                .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
        froxelBarrier.subresourceRange(r -> r
                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1));
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                0, null, null, froxelBarrier);

        // --- MOTION VECTORS ---
        // Vertex-based velocity is rendered in recordVelocityCommandBuffer (separate command buffer).
        // Barrier: velocity render pass output → compute read
        VkImageMemoryBarrier.Buffer velBarrier = VkImageMemoryBarrier.calloc(1, stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(vulkan.velocityImage())
                .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
        velBarrier.subresourceRange(r -> r
                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1));
        vkCmdPipelineBarrier(cmd,
                VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                0, null, null, velBarrier);

        // --- NEIGHBOURHOOD RECONSTRUCTION ---
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, reconstructPipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, reconstructPipeline.pipelineLayout(),
                0, stack.longs(reconstructDescriptorSet.handle()), null);
        ByteBuffer reconPush = stack.malloc(8);
        reconPush.putFloat(0, (float) vulkan.swapchainExtentWidth());
        reconPush.putFloat(4, (float) vulkan.swapchainExtentHeight());
        vkCmdPushConstants(cmd, reconstructPipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, reconPush);
        vkCmdDispatch(cmd, (vulkan.swapchainExtentWidth() + 7) / 8, (vulkan.swapchainExtentHeight() + 7) / 8, 1);

        // Barrier: reconstruction write → tile max / dilate read
        VkImageMemoryBarrier.Buffer reconBarrier = VkImageMemoryBarrier.calloc(1, stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(vulkan.reconstructedVelocityImage())
                .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
        reconBarrier.subresourceRange(r -> r
                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1));
        vkCmdPipelineBarrier(cmd,
                VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                0, null, null, reconBarrier);

        // --- TILE MAX VELOCITY ---
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, tileMaxPipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, tileMaxPipeline.pipelineLayout(),
                0, stack.longs(tileMaxDescriptorSet.handle()), null);
        int tileMaxW = Math.max(1, vulkan.swapchainExtentWidth() / 16);
        int tileMaxH = Math.max(1, vulkan.swapchainExtentHeight() / 16);
        vkCmdDispatch(cmd, (tileMaxW + 7) / 8, (tileMaxH + 7) / 8, 1);

        // Barrier: tile max write → dilate read
        VkImageMemoryBarrier.Buffer tileMaxBarrier = VkImageMemoryBarrier.calloc(1, stack);
        // tile max image: GENERAL write → GENERAL read
        tileMaxBarrier.get(0)
                .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(vulkan.tileMaxVelocityImage())
                .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
        tileMaxBarrier.get(0).subresourceRange(r -> r
                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1));
        vkCmdPipelineBarrier(cmd,
                VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                0, null, null, tileMaxBarrier);

        // --- VELOCITY DILATION ---
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, dilatePipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, dilatePipeline.pipelineLayout(),
                0, stack.longs(dilateDescriptorSet.handle()), null);
        ByteBuffer dilatePush = stack.malloc(8);
        dilatePush.putFloat(0, (float) vulkan.swapchainExtentWidth());
        dilatePush.putFloat(4, (float) vulkan.swapchainExtentHeight());
        vkCmdPushConstants(cmd, dilatePipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, dilatePush);
        vkCmdDispatch(cmd, (vulkan.swapchainExtentWidth() + 7) / 8, (vulkan.swapchainExtentHeight() + 7) / 8, 1);

        // Barrier: dilated velocity compute write → fragment read in tonemap
        VkImageMemoryBarrier.Buffer dilatedPostBarrier = VkImageMemoryBarrier.calloc(1, stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(vulkan.dilatedVelocityImage())
                .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
        dilatedPostBarrier.subresourceRange(r -> r
                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1));
        vkCmdPipelineBarrier(cmd,
                VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                0, null, null, dilatedPostBarrier);

        // --- SSAO ---
        Matrix4f viewMatrix = engine.lens.getViewMatrix();
        int ssaoW = Math.max(1, vulkan.swapchainExtentWidth() / 2);
        int ssaoH = Math.max(1, vulkan.swapchainExtentHeight() / 2);
        float tanHalfFovY = (float) Math.tan(engine.lens.getFov() * 0.5f);
        float aspect = (float) vulkan.swapchainExtentWidth() / (float) vulkan.swapchainExtentHeight();

        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, ssaoPipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, ssaoPipeline.pipelineLayout(),
                0, stack.longs(ssaoDescriptorSet.handle()), null);

        ByteBuffer ssaoPush = stack.malloc(96);
        viewMatrix.get(ssaoPush);
        ssaoPush.putFloat(64, tanHalfFovY);
        ssaoPush.putFloat(68, aspect);
        ssaoPush.putFloat(72, 0.1f);   // near
        ssaoPush.putFloat(76, 0.5f);   // radius
        ssaoPush.putFloat(80, 0.03f);  // bias
        ssaoPush.putFloat(84, 1.0f);   // intensity
        ssaoPush.putFloat(88, 1.6f);   // contrast
        ssaoPush.putFloat(92, 0.0f);   // pad
        ssaoPush.position(0);
        vkCmdPushConstants(cmd, ssaoPipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, ssaoPush);

        vkCmdDispatch(cmd, (ssaoW + 7) / 8, (ssaoH + 7) / 8, 1);

        // --- SSAO bilateral blur (horizontal then vertical) ---
        imageBarrier(cmd, stack, vulkan.ssaoImage(), VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);

        ByteBuffer blurPush = stack.malloc(80);
        viewMatrix.get(blurPush);
        blurPush.putFloat(64, 1.0f);  // direction x
        blurPush.putFloat(68, 0.0f);  // direction y
        blurPush.putFloat(72, 4.0f);  // radius
        blurPush.putFloat(76, 0.0f);  // pad
        blurPush.position(0);

        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, ssaoBlurPipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, ssaoBlurPipeline.pipelineLayout(),
                0, stack.longs(ssaoBlurDescriptorSet.handle()), null);
        vkCmdPushConstants(cmd, ssaoBlurPipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, blurPush);
        vkCmdDispatch(cmd, (ssaoW + 7) / 8, (ssaoH + 7) / 8, 1);

        imageBarrier(cmd, stack, vulkan.ssaoBlurImage(), VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);

        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, ssaoBlurPipeline.pipelineLayout(),
                0, stack.longs(ssaoBlurDescriptorSet.verticalHandle()), null);
        blurPush.putFloat(64, 0.0f);
        blurPush.putFloat(68, 1.0f);
        vkCmdPushConstants(cmd, ssaoBlurPipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, blurPush);
        vkCmdDispatch(cmd, (ssaoW + 7) / 8, (ssaoH + 7) / 8, 1);

        // --- BLOOM ---
        float threshold = 2.0f;
        float softKnee = 0.3f;
        ByteBuffer brightPush = stack.malloc(16);
        brightPush.putFloat(0, 1.0f / vulkan.swapchainExtentWidth());
        brightPush.putFloat(4, 1.0f / vulkan.swapchainExtentHeight());
        brightPush.putFloat(8, threshold);
        brightPush.putFloat(12, softKnee);

        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, bloomBrightpassPipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, bloomBrightpassPipeline.pipelineLayout(),
                0, stack.longs(bloom.brightpassSet()), null);
        vkCmdPushConstants(cmd, bloomBrightpassPipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, brightPush);
        vkCmdDispatch(cmd, (bloom.levelWidth(0) + 7) / 8, (bloom.levelHeight(0) + 7) / 8, 1);

        imageBarrier(cmd, stack, bloom.levelImage(0), VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);

        ByteBuffer levelPush = stack.malloc(16);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, bloomDownPipeline.handle());
        for (int i = 0; i < Bloom.LEVELS - 1; i++) {
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, bloomDownPipeline.pipelineLayout(),
                    0, stack.longs(bloom.downSet(i)), null);
            levelPush.putFloat(0, 1.0f / bloom.levelWidth(i));
            levelPush.putFloat(4, 1.0f / bloom.levelHeight(i));
            levelPush.putFloat(8, 0.0f);
            levelPush.putFloat(12, 0.0f);
            vkCmdPushConstants(cmd, bloomDownPipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, levelPush);
            vkCmdDispatch(cmd, (bloom.levelWidth(i + 1) + 7) / 8, (bloom.levelHeight(i + 1) + 7) / 8, 1);
            imageBarrier(cmd, stack, bloom.levelImage(i + 1), VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);
        }

        ByteBuffer upPush = stack.malloc(16);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, bloomUpPipeline.handle());
        for (int i = Bloom.LEVELS - 2; i >= 0; i--) {
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, bloomUpPipeline.pipelineLayout(),
                    0, stack.longs(bloom.upSet(i)), null);
            upPush.putFloat(0, 0.5f);  // uvScale x (input/output)
            upPush.putFloat(4, 0.5f);  // uvScale y
            upPush.putFloat(8, 0.25f);  // intensity
            upPush.putFloat(12, 0.0f);
            vkCmdPushConstants(cmd, bloomUpPipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, upPush);
            vkCmdDispatch(cmd, (bloom.levelWidth(i) + 7) / 8, (bloom.levelHeight(i) + 7) / 8, 1);
            if (i > 0) {
                imageBarrier(cmd, stack, bloom.levelImage(i), VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT);
            }
        }

        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queryPool, TSQ_COMPUTE + 1);
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS)
            throw new IllegalStateException("Failed to record compute command buffer");
    }
    /** General→general image memory barrier (compute-written images stay in GENERAL the whole frame). */
    private void imageBarrier(VkCommandBuffer cmd, MemoryStack stack, long image,
                              int srcAccess, int dstAccess) {
        VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(image)
                .srcAccessMask(srcAccess)
                .dstAccessMask(dstAccess);
        barrier.subresourceRange(r -> r
                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1));
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                0, null, null, barrier);
    }
    private static final float JITTER_SCALE = 0.03f;
    private static float[] taaJitter(int frame) {
        int cycle = frame % 8;
        return new float[]{
                (halton(cycle, 2) - 0.5f) * JITTER_SCALE,
                (halton(cycle, 3) - 0.5f) * JITTER_SCALE
        };
    }
    private static float halton(int index, int base) {
        float result = 0f;
        float f = 1f;
        int i = index + 1;
        while (i > 0) {
            f /= base;
            result += f * (i % base);
            i /= base;
        }
        return result;
    }
    private void recordShadowCommandBuffer(VkCommandBuffer cmd, MemoryStack stack, ShadowCascades cascades) {
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);
        vkCmdResetQueryPool(cmd, queryPool, 0, TSQ_COUNT);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queryPool, TSQ_SHADOWS);

        // ── Directional shadow cascades ────────────────────────────────
        VkClearValue.Buffer clearValues = VkClearValue.calloc(1, stack);
        clearValues.get(0).depthStencil(d -> d.depth(1.0f).stencil(0));

        VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                .renderPass(shadowMap.renderPass())
                .pClearValues(clearValues);
        renderPassInfo.renderArea()
                .offset(o -> o.x(0).y(0))
                .extent(e -> e.width(ShadowMap.size()).height(ShadowMap.size()));

        for (int cascade = 0; cascade < ShadowMap.cascades(); cascade++) {
            renderPassInfo.framebuffer(shadowMap.framebuffer(cascade));
            vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, shadowPipeline.handle());

            VkViewport.Buffer vp = VkViewport.calloc(1, stack)
                    .x(0).y(0).width(ShadowMap.size()).height(ShadowMap.size()).minDepth(0).maxDepth(1);
            vkCmdSetViewport(cmd, 0, vp);
            VkRect2D.Buffer sc = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0)).extent(e -> e.width(ShadowMap.size()).height(ShadowMap.size()));
            vkCmdSetScissor(cmd, 0, sc);

            for (Renderable r : renderables) {
                try (MemoryStack drawStack = stackPush()) {
                    ByteBuffer push = drawStack.malloc(2 * 16 * Float.BYTES);
                    cascades.matrices()[cascade].get(0, push);
                    r.transform().toMatrix().get(64, push);
                    vkCmdPushConstants(cmd, shadowPipeline.pipelineLayout(), VK_SHADER_STAGE_VERTEX_BIT, 0, push);

                    vkCmdBindVertexBuffers(cmd, 0, drawStack.longs(r.mesh().vertexBuffer()), drawStack.longs(0));
                    vkCmdBindIndexBuffer(cmd, r.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                    vkCmdDrawIndexed(cmd, r.mesh().indexCount(), 1, 0, 0, 0);
                }
            }

            vkCmdEndRenderPass(cmd);
        }

        // ── Point light cubemap shadows ────────────────────────────────
        int plCount = engine.spotlight.pointLightCount();
        if (plCount > 0 && plShadowSlot != null) {
            VkClearValue.Buffer plClear = VkClearValue.calloc(1, stack);
            plClear.get(0).depthStencil(d -> d.depth(1.0f).stencil(0));

            VkRenderPassBeginInfo plRenderPass = VkRenderPassBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                    .renderPass(pointLightShadows.renderPass())
                    .pClearValues(plClear);

            for (int i = 0; i < plCount; i++) {
                if (plShadowSlot[i] < 0) continue;
                int slot = plShadowSlot[i];
                Light l = engine.spotlight.pointLight(i);
                if (l.radius() <= 0) continue;

                int res = pointLightShadows.resolution(slot);
                plRenderPass.renderArea()
                        .offset(o -> o.x(0).y(0))
                        .extent(e -> e.width(res).height(res));

                Matrix4f[] faceViewProjs = pointLightShadows.faceViewProjs(l.position(), l.radius());

                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, shadowPipeline.handle());

                VkViewport.Buffer plVp = VkViewport.calloc(1, stack)
                        .x(0).y(0).width(res).height(res).minDepth(0).maxDepth(1);
                vkCmdSetViewport(cmd, 0, plVp);
                VkRect2D.Buffer plSc = VkRect2D.calloc(1, stack)
                        .offset(o -> o.x(0).y(0)).extent(e -> e.width(res).height(res));
                vkCmdSetScissor(cmd, 0, plSc);

                for (int face = 0; face < PointLightShadows.FACES_PER_CUBE; face++) {
                    plRenderPass.framebuffer(pointLightShadows.framebuffer(slot, face));
                    vkCmdBeginRenderPass(cmd, plRenderPass, VK_SUBPASS_CONTENTS_INLINE);

                    for (Renderable r : renderables) {
                        try (MemoryStack drawStack = stackPush()) {
                            ByteBuffer push = drawStack.malloc(2 * 16 * Float.BYTES);
                            faceViewProjs[face].get(0, push);
                            r.transform().toMatrix().get(64, push);
                            vkCmdPushConstants(cmd, shadowPipeline.pipelineLayout(),
                                    VK_SHADER_STAGE_VERTEX_BIT, 0, push);

                            vkCmdBindVertexBuffers(cmd, 0,
                                    drawStack.longs(r.mesh().vertexBuffer()), drawStack.longs(0));
                            vkCmdBindIndexBuffer(cmd, r.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                            vkCmdDrawIndexed(cmd, r.mesh().indexCount(), 1, 0, 0, 0);
                        }
                    }
                    vkCmdEndRenderPass(cmd);
                }
            }
        }

        // ── Spotlight 2D shadow maps (sun-style perspective) ─────────────
        int slCount = engine.spotlight.spotLightCount();
        if (slCount > 0) {
            VkClearValue.Buffer slClear = VkClearValue.calloc(1, stack);
            slClear.get(0).depthStencil(d -> d.depth(1.0f).stencil(0));

            VkRenderPassBeginInfo slRenderPass = VkRenderPassBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                    .renderPass(spotShadowMap.renderPass())
                    .pClearValues(slClear);
            slRenderPass.renderArea()
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(SpotShadowMap.size()).height(SpotShadowMap.size()));

            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, shadowPipeline.handle());

            VkViewport.Buffer slVp = VkViewport.calloc(1, stack)
                    .x(0).y(0).width(SpotShadowMap.size()).height(SpotShadowMap.size()).minDepth(0).maxDepth(1);
            vkCmdSetViewport(cmd, 0, slVp);
            VkRect2D.Buffer slSc = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0)).extent(e -> e.width(SpotShadowMap.size()).height(SpotShadowMap.size()));
            vkCmdSetScissor(cmd, 0, slSc);

            for (int i = 0; i < Math.min(slCount, SpotShadowMap.maxLayers()); i++) {
                Light spot = engine.spotlight.spotLight(i);
                Vector3f spotPos = spot.position();
                Vector3f spotDir = spot.direction();
                float range = spot.radius();

                // Build view matrix: lookAt(source, source+direction, up)
                Vector3f target = new Vector3f(spotPos).add(spotDir);
                Vector3f up = Math.abs(spotDir.y) < 0.99f
                        ? new Vector3f(0, 1, 0) : new Vector3f(1, 0, 0);
                Matrix4f lightView = new Matrix4f().lookAt(spotPos, target, up);

                float fovRad = 2.0f * (float) Math.acos(spot.coneAngleCos());
                Matrix4f lightProj = new Matrix4f().perspective(fovRad, 1.0f, 0.1f, range);

                Matrix4f lightViewProj = new Matrix4f();
                lightProj.mul(lightView, lightViewProj);
                engine.spotlight.spotLightViewProj(i).set(lightViewProj);

                slRenderPass.framebuffer(spotShadowMap.framebuffer(i));
                vkCmdBeginRenderPass(cmd, slRenderPass, VK_SUBPASS_CONTENTS_INLINE);

                for (Renderable r : renderables) {
                    try (MemoryStack drawStack = stackPush()) {
                        ByteBuffer push = drawStack.malloc(2 * 16 * Float.BYTES);
                        lightViewProj.get(0, push);
                        r.transform().toMatrix().get(64, push);
                        vkCmdPushConstants(cmd, shadowPipeline.pipelineLayout(),
                                VK_SHADER_STAGE_VERTEX_BIT, 0, push);

                        vkCmdBindVertexBuffers(cmd, 0,
                                drawStack.longs(r.mesh().vertexBuffer()), drawStack.longs(0));
                        vkCmdBindIndexBuffer(cmd, r.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                        vkCmdDrawIndexed(cmd, r.mesh().indexCount(), 1, 0, 0, 0);
                    }
                }

                vkCmdEndRenderPass(cmd);
            }
        }

        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queryPool, TSQ_SHADOWS + 1);
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS)
            throw new IllegalStateException("Failed to record shadow command buffer.");
    }
    private void recordFxaaCommandBuffer(VkCommandBuffer cmd, int imageIndex, MemoryStack stack) {
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);

        VkClearValue.Buffer clearValues = VkClearValue.calloc(1, stack);
        clearValues.get(0).color(c -> c.float32(stack.floats(0f, 0f, 0f, 1f)));

        VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                .renderPass(VulkanContext.fxaaRenderPassHandle())
                .framebuffer(vulkan.fxaaFramebuffer(imageIndex))
                .pClearValues(clearValues);
        renderPassInfo.renderArea()
                .offset(o -> o.x(0).y(0))
                .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

        vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, fxaaPipeline.handle());
        setViewport(cmd, stack);
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, fxaaPipeline.pipelineLayout(),
                0, stack.longs(fxaaDescriptorSet.handle()), null);

        ByteBuffer push = stack.malloc(2 * Float.BYTES);
        push.putFloat(0, 1.0f / vulkan.swapchainExtentWidth());
        push.putFloat(4, 1.0f / vulkan.swapchainExtentHeight());
        vkCmdPushConstants(cmd, fxaaPipeline.pipelineLayout(), VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);

        vkCmdDraw(cmd, 3, 1, 0, 0);
        vkCmdEndRenderPass(cmd);
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS)
            throw new IllegalStateException("Failed to record FXAA command buffer");
    }
    private void recordUiCommandBuffer(VkCommandBuffer cmd, int imageIndex, MemoryStack stack) {
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);
        if (RendererSettings.pathTracingActive) {
            vkCmdResetQueryPool(cmd, queryPool, 0, TSQ_COUNT);

            // GPU PT compute dispatch (before render pass)
            cryotheatre.pathtracer.GpuPathTracer gpuTracer = cryotheatre.pathtracer.PathTracerEngine.gpuTracer();
            if (gpuTracer != null && cryotheatre.pathtracer.PathTracerEngine.isRendering()) {
                gpuTracer.recordDispatch(cmd, stack);
                cryotheatre.pathtracer.PathTracerEngine.advanceFrame();
            }
        }
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queryPool, TSQ_UI);

        VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                .renderPass(VulkanContext.uiRenderPassHandle())
                .framebuffer(vulkan.uiFramebuffer(imageIndex));
        // no pClearValues — LOAD_OP_LOAD means no clear values needed
        renderPassInfo.renderArea()
                .offset(o -> o.x(0).y(0))
                .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

        vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
        setViewport(cmd, stack);
        drawDragGhost(cmd, stack);
        engine.stage.draw(cmd, currentFrame);

        vkCmdEndRenderPass(cmd);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queryPool, TSQ_UI + 1);
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS)
            throw new IllegalStateException("Failed to record UI command buffer");
    }

    // DRAG GHOST (asset placement preview) ----------------------------------------------------------------------------

    public void setDragGhost(String shortId, Vector3f worldPosition) {
        dragGhostShortId = shortId;
        dragGhostPosition = worldPosition;
    }
    public void clearDragGhost() {
        dragGhostShortId = null;
        dragGhostPosition = null;
    }
    public boolean isDragGhostActive() {
        return dragGhostShortId != null && dragGhostPosition != null;
    }
    public Vector3f ghostWorldPosition() {
        return dragGhostPosition == null ? null : new Vector3f(dragGhostPosition);
    }

    private void drawDragGhost(VkCommandBuffer cmd, MemoryStack stack) {
        if (dragGhostShortId == null || dragGhostPosition == null) return;
        Wardrobe.Actor actor = engine.wardrobe.findPreviewActor(dragGhostShortId);
        if (actor == null || actor.isEmpty()) return;

        Matrix4f viewProj = new Matrix4f(engine.lens.getProjectionMatrix()).mul(engine.lens.getViewMatrix());
        Matrix4f combined = new Matrix4f(viewProj).mul(new Matrix4f().translation(dragGhostPosition));

        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, ghostPipeline.handle());

        for (Wardrobe.Actor.Part part : actor.parts()) {
            DescriptorSets partDescriptors = previewDescriptors(part);

            ByteBuffer push = stack.malloc(18 * Float.BYTES);
            combined.get(0, push);
            push.putFloat(64, 0.35f);
            vkCmdPushConstants(cmd, ghostPipeline.pipelineLayout(),
                    VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);

            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, ghostPipeline.pipelineLayout(),
                    0, stack.longs(partDescriptors.handle()), null);

            vkCmdBindVertexBuffers(cmd, 0, stack.longs(part.mesh().vertexBuffer()), stack.longs(0));
            vkCmdBindIndexBuffer(cmd, part.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
            vkCmdDrawIndexed(cmd, part.mesh().indexCount(), 1, 0, 0, 0);
        }
    }

    /**
     * Unprojects a window-space cursor position into a world point on the y=0 ground plane,
     * matching the editor's own camera matrices. Falls back to a point 10 units along the
     * view ray when the ray is parallel to the plane or points away from it.
     */
    public Vector3f raycastGroundPlane(double mouseX, double mouseY) {
        int width = engine.window.getWidth();
        int height = engine.window.getHeight();
        if (width <= 0 || height <= 0) return null;

        float ndcX = (float) (mouseX / width) * 2f - 1f;
        float ndcY = 1f - (float) (mouseY / height) * 2f;

        Matrix4f viewProj = new Matrix4f(engine.lens.getProjectionMatrix()).mul(engine.lens.getViewMatrix());
        Matrix4f invViewProj = new Matrix4f(viewProj).invert();

        Vector4f farClip = new Vector4f(ndcX, ndcY, 1f, 1f);
        invViewProj.transform(farClip);
        Vector3f farPoint = new Vector3f(farClip.x / farClip.w, farClip.y / farClip.w, farClip.z / farClip.w);

        Vector3f camPos = engine.lens.getPosition();
        Vector3f dir = new Vector3f(farPoint).sub(camPos).normalize();

        if (Math.abs(dir.y) < 1e-5f || dir.y >= -1e-5f) {
            return new Vector3f(camPos).fma(10f, dir);
        }
        float t = -camPos.y / dir.y;
        t = Math.max(0f, Math.min(t, 500f));
        return new Vector3f(camPos).fma(t, dir);
    }

    /**
     * GPU picking: reads the per-pixel object ID + world position from the G-buffer and
     * resolves the hit renderable. Returns null when the pixel is empty or out of range.
     * Call after the frame that should be picked has been presented (e.g. on a click).
     */
    public PickResult pickActor(int x, int y) {
        float[] pick = vulkan.readPickPixel(x, y);
        if (pick == null) return null;
        int objectId = (int) pick[0];
        if (objectId <= 0) return null;
        Renderable hit = renderablesById.get(objectId);
        if (hit == null) return null;
        return new PickResult(hit, new Vector3f(pick[1], pick[2], pick[3]));
    }

    /**
     * Snapshot of a viewport click used to drive the animation controller: the hit renderable,
     * the exact world point clicked, a deep copy of the actor's transform at click time, and
     * which channels (position/rotation/scale) are captured. The controller bakes this into
     * the actor's timeline track and auto-pops to it.
     */
    public ActorClick captureClick(int x, int y) {
        PickResult hit = pickActor(x, y);
        if (hit == null) return null;
        Transform snapshot = new Transform().set(hit.renderable().transform());
        Wardrobe.Actor actor = hit.renderable().mesh().actor();
        return new ActorClick(hit.renderable(), actor, hit.worldPoint(), snapshot, System.currentTimeMillis());
    }

    public void prefilterProbe(ReflectionProbe probe) {
        try (MemoryStack stack = stackPush()) {

            VkCommandBuffer transitionCmd = vulkan.beginSingleTimeCommands();
            VkImageMemoryBarrier.Buffer transitionBarrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(probe.prefilteredImage())
                    .srcAccessMask(0)
                    .dstAccessMask(VK_ACCESS_SHADER_WRITE_BIT);
            transitionBarrier.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(ReflectionProbe.mipLevels())
                    .baseArrayLayer(0).layerCount(6));
            vkCmdPipelineBarrier(transitionCmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    0, null, null, transitionBarrier);
            vulkan.endSingleTimeCommands(transitionCmd);

            PrefilterDescriptorSet probePrefilterSet = new PrefilterDescriptorSet(vulkan, probe.captureImageView(), probe.captureSampler());

            int mipLevels = ReflectionProbe.mipLevels();
            int baseSize = ReflectionProbe.prefilteredSize();

            for (int mip = 0; mip < mipLevels; mip++) {
                float roughness = (float) mip / (float) (mipLevels - 1);
                int mipSize = Math.max(1, baseSize >> mip);
                int groups = Math.max(1, mipSize / 8);

                probePrefilterSet.bindMipTarget(probe.prefilteredMipView(mip));

                for (int face = 0; face < 6; face++) {
                    VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();
                    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, prefilterPipeline.handle());
                    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, prefilterPipeline.pipelineLayout(),
                            0, stack.longs(probePrefilterSet.handle()), null);

                    ByteBuffer push = stack.malloc(2 * Float.BYTES + Integer.BYTES);
                    push.putFloat(0, roughness);
                    push.putFloat(4, ReflectionProbe.captureSize());
                    push.putInt(8, face);
                    vkCmdPushConstants(cmd, prefilterPipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, push);

                    vkCmdDispatch(cmd, groups, groups, 1);
                    vulkan.endSingleTimeCommands(cmd);
                }
            }

            // final layout transition: GENERAL -> SHADER_READ_ONLY_OPTIMAL
            VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(probe.prefilteredImage())
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            barrier.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(mipLevels)
                    .baseArrayLayer(0).layerCount(6));
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, null, null, barrier);
            vulkan.endSingleTimeCommands(cmd);

            probePrefilterSet.close();
        }
        System.out.println("Probe prefiltered.");
    }
    /** Transitions an already-baked compute target back to GENERAL so a re-bake can write it again. */
    private void transitionToGeneralForCompute(long image, int baseMip, int mipCount, int layerCount) {
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image)
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_WRITE_BIT);
            barrier.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(baseMip).levelCount(mipCount)
                    .baseArrayLayer(0).layerCount(layerCount));
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    0, null, null, barrier);
            vulkan.endSingleTimeCommands(cmd);
        }
    }

    private void runIrradianceConvolution() {
        if (environmentBaked) transitionToGeneralForCompute(irradianceMap.image(), 0, 1, 6);
        for (int face = 0; face < 6; face++) {
            try (MemoryStack stack = stackPush()) {
                VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();
                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, irradiancePipeline.handle());
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, irradiancePipeline.pipelineLayout(),
                        0, stack.longs(irradianceDescriptorSet.handle()), null);

                ByteBuffer push = stack.malloc(Integer.BYTES);
                push.putInt(0, face);
                vkCmdPushConstants(cmd, irradiancePipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, push);

                vkCmdDispatch(cmd, EnvironmentCubemap.IrradianceMap.faceSize() / 8,
                        EnvironmentCubemap.IrradianceMap.faceSize() / 8, 1);
                vulkan.endSingleTimeCommands(cmd);
            }
        }

        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(irradianceMap.image())
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            barrier.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(6));

            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, null, null, barrier);
            vulkan.endSingleTimeCommands(cmd);
        }
        System.out.println("Irradiance convolution complete.");
    }
    private void runPrefilterConvolution() {
        int mipLevels = EnvironmentCubemap.PrefilteredEnvMap.mipLevels();
        if (environmentBaked) transitionToGeneralForCompute(prefilteredEnvMap.image(), 0, mipLevels, 6);
        int baseSize = EnvironmentCubemap.PrefilteredEnvMap.faceSize();

        for (int mip = 0; mip < mipLevels; mip++) {
            float roughness = (float) mip / (float) (mipLevels - 1);
            int mipSize = Math.max(1, baseSize >> mip);
            int groups = Math.max(1, mipSize / 8);

            prefilterDescriptorSet.bindMipTarget(prefilteredEnvMap.mipView(mip));

            for (int face = 0; face < 6; face++) {
                try (MemoryStack stack = stackPush()) {
                    VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();
                    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, prefilterPipeline.handle());
                    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, prefilterPipeline.pipelineLayout(),
                            0, stack.longs(prefilterDescriptorSet.handle()), null);

                    ByteBuffer push = stack.malloc(2 * Float.BYTES + Integer.BYTES);
                    push.putFloat(0, roughness);
                    push.putFloat(4, EnvironmentCubemap.faceSize());
                    push.putInt(8, face);
                    vkCmdPushConstants(cmd, prefilterPipeline.pipelineLayout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, push);

                    vkCmdDispatch(cmd, groups, groups, 1);
                    vulkan.endSingleTimeCommands(cmd);
                }
            }
        }

        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(prefilteredEnvMap.image())
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            barrier.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(mipLevels)
                    .baseArrayLayer(0).layerCount(6));

            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, null, null, barrier);
            vulkan.endSingleTimeCommands(cmd);
        }
        System.out.println("Specular prefilter convolution complete.");
    }
    private void runBrdfLutBake() {
        if (environmentBaked) transitionToGeneralForCompute(brdfLutMap.image(), 0, 1, 1);
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, brdfLutPipeline.handle());
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, brdfLutPipeline.pipelineLayout(),
                    0, stack.longs(brdfLutDescriptorSet.handle()), null);

            int groups = EnvironmentCubemap.BrdfLutMap.size() / 8;
            vkCmdDispatch(cmd, groups, groups, 1);

            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(brdfLutMap.image())
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            barrier.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(1));

            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, null, null, barrier);

            vulkan.endSingleTimeCommands(cmd);
        }
        System.out.println("BRDF LUT bake complete.");
    }
    /**
     * Re-bakes the lighting pipeline after scene edits: the global irradiance, specular
     * prefilter and BRDF-LUT maps (derived from the current environment cubemap) plus an
     * immediate re-capture and prefilter of the given probe. Shadow maps are regenerated
     * every frame already, so they need no explicit re-bake. Idempotent — safe to re-run.
     */
    public void recalculateLighting(ReflectionProbe probe) {
        runIrradianceConvolution();
        runPrefilterConvolution();
        runBrdfLutBake();
        probe.markDirty();
        captureProbe(probe);
        prefilterProbe(probe);
        System.out.println("Lighting recalculated.");
    }
    public void captureProbe(ReflectionProbe probe) {
        Matrix4f[] views = probe.captureViewMatrices();
        Matrix4f proj = ReflectionProbe.captureProjection();

        for (int face = 0; face < 6; face++) {
            try (MemoryStack stack = stackPush()) {
                VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();

                VkClearValue.Buffer clearValues = VkClearValue.calloc(2, stack);
                clearValues.get(0).color(c -> c.float32(stack.floats(0.0f, 0.0f, 0.0f, 1.0f))); // black clear: probe captures see only real geometry lighting
                clearValues.get(1).depthStencil(d -> d.depth(1.0f).stencil(0));

                VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                        .renderPass(probeCapturePipeline.renderPass())
                        .framebuffer(probe.captureFramebuffer(face))
                        .pClearValues(clearValues);
                renderPassInfo.renderArea()
                        .offset(o -> o.x(0).y(0))
                        .extent(e -> e.width(ReflectionProbe.captureSize()).height(ReflectionProbe.captureSize()));

                vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, probeCapturePipeline.handle());

                Matrix4f viewProj = new Matrix4f(proj).mul(views[face]);
                probeViewProjDescriptorSet.update(viewProj); // once per face, not per mesh

                LongBuffer pViewProjSet = stack.mallocLong(1);
                pViewProjSet.put(0, probeViewProjDescriptorSet.handle());

                vkCmdBindDescriptorSets(
                        cmd,
                        VK_PIPELINE_BIND_POINT_GRAPHICS,
                        probeCapturePipeline.pipelineLayout(),
                        0,
                        pViewProjSet,
                        null
                );

                LongBuffer pDescriptorSet = stack.mallocLong(1);
                LongBuffer pVertexBuffer = stack.mallocLong(1);
                LongBuffer pOffsets      = stack.mallocLong(1);
                ByteBuffer push          = stack.malloc(72);

                for (Renderable r : renderables) {

                    push.clear();
                    r.transform().toMatrix().get(0, push);
                    push.putFloat(64, r.mesh().roughness());
                    push.putFloat(68, r.mesh().metallic());

                    vkCmdPushConstants(
                            cmd,
                            probeCapturePipeline.pipelineLayout(),
                            VK_SHADER_STAGE_VERTEX_BIT,
                            0,
                            push
                    );

                    pDescriptorSet.put(0, probeCaptureDescriptors.get(r).handle());

                    vkCmdBindDescriptorSets(
                            cmd,
                            VK_PIPELINE_BIND_POINT_GRAPHICS,
                            probeCapturePipeline.pipelineLayout(),
                            1,
                            pDescriptorSet,
                            null
                    );

                    pVertexBuffer.put(0, r.mesh().vertexBuffer());
                    pOffsets.put(0, 0);

                    vkCmdBindVertexBuffers(
                            cmd,
                            0,
                            pVertexBuffer,
                            pOffsets
                    );

                    vkCmdBindIndexBuffer(cmd, r.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                    vkCmdDrawIndexed(cmd, r.mesh().indexCount(), 1, 0, 0, 0);
                }

                vkCmdEndRenderPass(cmd);
                vulkan.endSingleTimeCommands(cmd);
            }
        }

        probe.generateCaptureMipmaps();

        probe.markClean();
        System.out.println("Probe captured at (" + probe.x() + ", " + probe.y() + ", " + probe.z() + ")");
    }
    private void updateVolumetricUbo() {
        Matrix4f viewNoTranslation = new Matrix4f(engine.lens.getViewMatrix());
        viewNoTranslation.m30(0).m31(0).m32(0);
        Matrix4f viewProj = new Matrix4f(engine.lens.getProjectionMatrix()).mul(engine.lens.getViewMatrix());
        Matrix4f invViewProj = new Matrix4f(viewProj).invert();

        Light dir = engine.spotlight.directionalLight();

        volumetricUbo.update(
                invViewProj,
                cameraWorldPosition(),
                dir.direction(),
                dir.intensity(),
                dir.color(),
                0.20f,   // fogDensity — increased for visible godrays
                new Vector3f(FROXEL_WIDTH, FROXEL_HEIGHT, FROXEL_DEPTH),
                0.1f,    // nearPlane
                250.0f,  // farPlane — match shadow far cascade
                0.6f,    // scatteringG — forward scattering, 0.6-0.8 for shafts
                engine.spotlight.spotLightCount()
        );
    }
    private ShadowCascades computeShadowCascades() {
        int cascadeCount = ShadowMap.cascades();
        Matrix4f[] matrices = new Matrix4f[cascadeCount];
        float[] splits = new float[] { 8.0f, 25.0f, 80.0f, 250.0f };
        float nearPlane = 0.1f;

        Matrix4f invView = new Matrix4f(engine.lens.getViewMatrix()).invert();
        Vector3f cameraPos = engine.lens.getPosition();
        Vector3f forward = new Vector3f(0, 0, -1).mulDirection(invView).normalize();
        Vector3f right = new Vector3f(1, 0, 0).mulDirection(invView).normalize();
        Vector3f up = new Vector3f(0, 1, 0).mulDirection(invView).normalize();

        Vector3f lightDir = new Vector3f(engine.spotlight.directionalLight().direction()).normalize();
        Vector3f lightUp = Math.abs(lightDir.y) > 0.95f ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0);
        float aspect = (float) vulkan.swapchainExtentWidth() / Math.max(1.0f, (float) vulkan.swapchainExtentHeight());
        float tanHalfFov = (float) Math.tan(engine.lens.getFov() * 0.5f);

        float previousSplit = nearPlane;
        for (int i = 0; i < cascadeCount; i++) {
            float split = splits[i];
            Vector3f[] corners = frustumCorners(cameraPos, forward, right, up, previousSplit, split, tanHalfFov, aspect);

            Vector3f center = new Vector3f();
            for (Vector3f corner : corners) center.add(corner);
            center.div(corners.length);

            float lightDistance = split + 120.0f;
            Vector3f eye = new Vector3f(center).sub(new Vector3f(lightDir).mul(lightDistance));
            Matrix4f lightView = new Matrix4f().lookAt(eye, center, lightUp);

            Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
            Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
            for (Vector3f corner : corners) {
                Vector3f lightCorner = lightView.transformPosition(new Vector3f(corner));
                min.min(lightCorner);
                max.max(lightCorner);
            }

            float zPadding = 80.0f;
            min.z -= zPadding;
            max.z += zPadding;
            matrices[i] = new Matrix4f().ortho(min.x, max.x, min.y, max.y, -max.z, -min.z, true).mul(lightView);
            previousSplit = split;
        }

        return new ShadowCascades(matrices, splits);
    }

    private Vector3f[] frustumCorners(Vector3f cameraPos, Vector3f forward, Vector3f right, Vector3f up,
                                      float nearDistance, float farDistance, float tanHalfFov, float aspect) {
        Vector3f nearCenter = new Vector3f(cameraPos).add(new Vector3f(forward).mul(nearDistance));
        Vector3f farCenter = new Vector3f(cameraPos).add(new Vector3f(forward).mul(farDistance));
        float nearHalfHeight = tanHalfFov * nearDistance;
        float nearHalfWidth = nearHalfHeight * aspect;
        float farHalfHeight = tanHalfFov * farDistance;
        float farHalfWidth = farHalfHeight * aspect;

        return new Vector3f[] {
                corner(nearCenter, right, up, -nearHalfWidth, -nearHalfHeight),
                corner(nearCenter, right, up,  nearHalfWidth, -nearHalfHeight),
                corner(nearCenter, right, up,  nearHalfWidth,  nearHalfHeight),
                corner(nearCenter, right, up, -nearHalfWidth,  nearHalfHeight),
                corner(farCenter, right, up, -farHalfWidth, -farHalfHeight),
                corner(farCenter, right, up,  farHalfWidth, -farHalfHeight),
                corner(farCenter, right, up,  farHalfWidth,  farHalfHeight),
                corner(farCenter, right, up, -farHalfWidth,  farHalfHeight)
        };
    }

    private Vector3f corner(Vector3f center, Vector3f right, Vector3f up, float x, float y) {
        return new Vector3f(center).add(new Vector3f(right).mul(x)).add(new Vector3f(up).mul(y));
    }
    public void drawMeshes(VkCommandBuffer cmd, MemoryStack stack, boolean transparent) {
        List<Renderable> targets = transparent ? transparentRenderables : renderables;
        if (targets.isEmpty()) return;

        for (Renderable r : targets) {
            try (MemoryStack drawStack = stackPush()) {
                ByteBuffer pushData = drawStack.malloc(76); // both now carry objectId
                r.transform().toMatrix().get(0, pushData);
                pushData.putFloat(64, r.mesh().roughness());
                pushData.putFloat(68, r.mesh().metallic());
                pushData.putInt(72, r.objectId());  // now written for BOTH branches

                if (!transparent) {
                    vkCmdPushConstants(cmd, pipeline.pipelineLayout(), VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, pushData);
                    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline.pipelineLayout(), 0, drawStack.longs(r.descriptorSets().handle()), null);
                } else {
                    vkCmdPushConstants(cmd, momentGenPipeline.pipelineLayout(), VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, pushData);
                    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, momentGenPipeline.pipelineLayout(), 0, drawStack.longs(r.descriptorSets().handle()), null);
                }

                vkCmdBindVertexBuffers(cmd, 0, drawStack.longs(r.mesh().vertexBuffer()), drawStack.longs(0));
                vkCmdBindIndexBuffer(cmd, r.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(cmd, r.mesh().indexCount(), 1, 0, 0, 0);

                if (transparent) {
                    RendererSettings.transparentDrawCalls++;
                    RendererSettings.totalTriangles += r.mesh().triangleCount();
                } else {
                    RendererSettings.totalDrawCalls++;
                    RendererSettings.totalTriangles += r.mesh().triangleCount();
                }
            }
        }
    }

    public void drawMeshesVelocity(VkCommandBuffer cmd, MemoryStack stack) {
        if (renderables.isEmpty()) return;

        for (Renderable r : renderables) {
            try (MemoryStack drawStack = stackPush()) {
                Matrix4f model = r.transform().toMatrix();
                ByteBuffer pushData = drawStack.malloc(128); // mat4 model (64) + mat4 prevModel (64)
                model.get(0, pushData);
                motionHistory.prevModel(r.objectId()).get(64, pushData);

                motionHistory.updateObject(r.objectId(), model);

                vkCmdPushConstants(cmd, velocityPipeline.pipelineLayout(),
                        VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, pushData);
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, velocityPipeline.pipelineLayout(),
                        0, drawStack.longs(velocityPassDescriptorSet.handle()), null);

                vkCmdBindVertexBuffers(cmd, 0, drawStack.longs(r.mesh().vertexBuffer()), drawStack.longs(0));
                vkCmdBindIndexBuffer(cmd, r.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(cmd, r.mesh().indexCount(), 1, 0, 0, 0);
            }
        }
    }

    // PHYSICS CUBES ---------------------------------------------------------------------------------------------------

    public void spawnPhysicsCube(float x, float y, float z, float vx, float vy, float vz) {
        Mesh.MeshData data = Mesh.MeshData.cube();
        Transform t = new Transform();
        t.position(x, y, z);
        Mesh mesh = new Mesh(vulkan, data, t, Loader.TransparencyMode.OPAQUE,
                null, null, null, null, 0.55f, 0.0f);
        Loader loader = engine.wardrobe.loader;
        DescriptorSets ds = new DescriptorSets(vulkan,
                loader.defaultTexture, loader.defaultNormalTexture,
                loader.defaultRoughnessTexture, loader.defaultMetallicTexture, cameraUbo);
        Renderable r = new Renderable(mesh, t, ds, nextObjectId++);
        renderablesById.put(r.objectId(), r);
        renderables.add(r);
        PhysicsCube cube = new PhysicsCube(t, vx, vy, vz);
        physicsCubes.add(cube);
    }

    public void updatePhysicsCubes(float dt) {
        // Integrate positions
        for (PhysicsCube cube : physicsCubes) {
            cube.integrate(dt);
        }

        // Cube-cube AABB collision (O(n^2), fine for <500 cubes)
        float he = PhysicsCube.HALF_EXTENT;
        float minOverlap;
        for (int i = 0; i < physicsCubes.size(); i++) {
            PhysicsCube a = physicsCubes.get(i);
            Vector3f pa = a.position();
            Vector3f va = a.velocity();
            for (int j = i + 1; j < physicsCubes.size(); j++) {
                PhysicsCube b = physicsCubes.get(j);
                Vector3f pb = b.position();
                Vector3f vb = b.velocity();

                float dx = pa.x - pb.x;
                float dy = pa.y - pb.y;
                float dz = pa.z - pb.z;
                float overlapX = (he + he) - Math.abs(dx);
                float overlapY = (he + he) - Math.abs(dy);
                float overlapZ = (he + he) - Math.abs(dz);

                if (overlapX > 0 && overlapY > 0 && overlapZ > 0) {
                    // Find axis of minimum penetration
                    float nx = 0, ny = 0, nz = 0;
                    minOverlap = overlapX;
                    nx = dx > 0 ? 1 : -1;
                    if (overlapY < minOverlap) {
                        minOverlap = overlapY;
                        nx = 0; ny = dy > 0 ? 1 : -1;
                    }
                    if (overlapZ < minOverlap) {
                        nx = 0; ny = 0; nz = dz > 0 ? 1 : -1;
                    }

                    // Separate by half each
                    float push = minOverlap * 0.5f + 0.001f;
                    pa.x += nx * push;
                    pa.y += ny * push;
                    pa.z += nz * push;
                    pb.x -= nx * push;
                    pb.y -= ny * push;
                    pb.z -= nz * push;

                    // Relative velocity along collision normal
                    float rvn = (va.x - vb.x) * nx + (va.y - vb.y) * ny + (va.z - vb.z) * nz;
                    if (rvn > 0) continue; // separating already

                    float restitution = 0.4f;
                    float jv = -(1.0f + restitution) * rvn * 0.5f;
                    va.x += jv * nx;
                    va.y += jv * ny;
                    va.z += jv * nz;
                    vb.x -= jv * nx;
                    vb.y -= jv * ny;
                    vb.z -= jv * nz;
                }
            }
        }

        // Clamp to ground
        for (PhysicsCube cube : physicsCubes) {
            cube.clampGround();
        }
    }

    public void clearPhysicsCubes() {
        for (PhysicsCube cube : physicsCubes) {
            for (Renderable r : renderables) {
                if (r.transform() == cube.transform()) {
                    renderables.remove(r);
                    r.descriptorSets().close();
                    r.mesh().close();
                    renderablesById.remove(r.objectId());
                    break;
                }
            }
        }
        physicsCubes.clear();
    }

    public int physicsCubeCount() { return physicsCubes.size(); }

    // PATH TRACING PREVIEW --------------------------------------------------------------------------------------------

    /** Returns the current PT preview texture, or null if none. */
    public Texture ptPreviewTexture() { return ptPreviewTexture; }
    public EnvironmentCubemap envCubemap() { return envCubemap; }

    public void processLoadQueue() {
        java.util.Queue<Runnable> queue = engine.wardrobe.loader.loadQueue;
        Runnable task;
        while ((task = queue.poll()) != null) {
            task.run();
        }
    }
    public void syncRenderables() {
        List<Mesh> allMeshes = engine.wardrobe.loader.meshes;
        while (meshesProcessed < allMeshes.size()) {
            Mesh m = allMeshes.get(meshesProcessed);
            meshesProcessed++;
            if (m == floorMesh && !RendererSettings.showFloor) continue;
            addRenderable(m);
        }
    }

    public void setFloorVisible(boolean visible) {
        RendererSettings.showFloor = visible;
        if (floorMesh == null) return;
        if (visible) {
            if (syncedMeshes.add(floorMesh)) {
                addRenderable(floorMesh);
            }
        } else {
            Renderable target = null;
            for (Renderable r : renderables) {
                if (r.mesh() == floorMesh) { target = r; break; }
            }
            if (target == null) {
                for (Renderable r : transparentRenderables) {
                    if (r.mesh() == floorMesh) { target = r; break; }
                }
            }
            if (target != null) {
                renderables.remove(target);
                transparentRenderables.remove(target);
                renderablesById.remove(target.objectId());
                probeCaptureDescriptors.remove(target);
                syncedMeshes.remove(floorMesh);
            }
        }
    }

    /**
     * Registers a mesh into world rendering if it has not been registered yet. Offline
     * meshes (GPU-resident previews, loaded but not in scene) are skipped here; they get
     * registered later via {@link #bringActorOnline(Wardrobe.Actor)} once the actor is
     * actually placed into the scene.
     */
    private boolean addRenderable(Mesh m) {
        if (m.isOffline() || !syncedMeshes.add(m)) return false;
        DescriptorSets ds = new DescriptorSets(vulkan, m.texture(), m.normalMap(), m.roughnessMap(), m.metallicMap(), cameraUbo);
        ProbeCaptureDescriptorSets pcds = new ProbeCaptureDescriptorSets(vulkan, m.texture(),
                lightingDescriptorSets.lightUboHandleForCapture(), LightingDescriptorSets.LIGHT_UBO_SIZE_PUBLIC,
                irradianceMap);
        Renderable r = new Renderable(m, m.transform(), ds, nextObjectId++);
        renderablesById.put(r.objectId(), r);
        probeCaptureDescriptors.put(r, pcds);
        if (m.isTransparent() == BLEND) {
            transparentRenderables.add(r);
        } else {
            renderables.add(r);
        }
        return true;
    }

    /**
     * Brings every mesh of a GPU-resident preview actor into world rendering. Called when
     * the actor is moved from the loaded-but-not-in-scene catalog state into the live scene.
     */
    public void bringActorOnline(Wardrobe.Actor actor) {
        if (actor == null) return;
        for (Wardrobe.Actor.Part part : actor.parts()) {
            Mesh m = part.mesh();
            if (m == null || !m.isOffline()) continue;
            m.markOnline();
            addRenderable(m);
        }
    }

    /**
     * Removes every renderable belonging to a live actor from world rendering. Called when
     * an actor instance is deleted (viewport Delete, context menu, or asset deletion).
     * The meshes stay GPU-resident — re-spawning the asset builds fresh meshes — and the
     * renderable's descriptor sets are left for shutdown cleanup (they are CPU-side and
     * could still be referenced by in-flight frames).
     */
    public void removeActor(Wardrobe.Actor actor) {
        if (actor == null) return;
        removeRenderablesMatching(renderables, actor);
        removeRenderablesMatching(transparentRenderables, actor);
    }

    private void removeRenderablesMatching(List<Renderable> targets, Wardrobe.Actor actor) {
        for (java.util.Iterator<Renderable> it = targets.iterator(); it.hasNext();) {
            Renderable r = it.next();
            if (r.mesh().actor() != actor) continue;
            renderablesById.remove(r.objectId());
            probeCaptureDescriptors.remove(r);
            it.remove();
        }
    }

    /** Removes every renderable from world rendering (project close / project delete). */
    public void clearScene() {
        renderables.clear();
        transparentRenderables.clear();
        renderablesById.clear();
        probeCaptureDescriptors.clear();
    }

    /**
     * Drops cached thumbnail/preview GPU state for an asset. Called when the asset is
     * deleted so stale entries don't linger in the browser grid or the preview flyout.
     */
    public void forgetAsset(String shortId) {
        ThumbnailTexture tex = thumbnailCache.remove(shortId);
        if (tex != null) tex.close();
        thumbnailCameraCache.remove(shortId);
        if (shortId.equals(previewShortId)) previewShortId = null;
    }
    private void updateTextureStreaming() {
        Vector3f cameraPos = cameraWorldPosition();
        int upgradesThisFrame = 0;
        for (Renderable r : renderables) {
            if (upgradesThisFrame >= 1) return;
            if (streamRenderableTextures(r, cameraPos)) upgradesThisFrame++;
        }
        for (Renderable r : transparentRenderables) {
            if (upgradesThisFrame >= 1) return;
            if (streamRenderableTextures(r, cameraPos)) upgradesThisFrame++;
        }
    }

    private boolean streamRenderableTextures(Renderable r, Vector3f cameraPos) {
        float distance = meshDistance(r.mesh(), r.transform(), cameraPos);
        if (!r.mesh().streamTextures(distance)) return false;
        refreshTextureDescriptors();
        return true;
    }

    private void refreshTextureDescriptors() {
        refreshTextureDescriptors(renderables);
        refreshTextureDescriptors(transparentRenderables);
    }

    private void refreshTextureDescriptors(List<Renderable> targets) {
        for (Renderable r : targets) {
            r.descriptorSets().updateTextures(r.mesh().texture(), r.mesh().normalMap(), r.mesh().roughnessMap(), r.mesh().metallicMap());
            ProbeCaptureDescriptorSets probeSets = probeCaptureDescriptors.get(r);
            if (probeSets != null) probeSets.updateDiffuse(r.mesh().texture());
        }
    }

    private float meshDistance(Mesh mesh, Transform transform, Vector3f cameraPos) {
        Vector3f center = new Vector3f(
                (mesh.minX() + mesh.maxX()) * 0.5f,
                (mesh.minY() + mesh.maxY()) * 0.5f,
                (mesh.minZ() + mesh.maxZ()) * 0.5f
        );
        transform.toMatrix().transformPosition(center);
        return center.distance(cameraPos);
    }
    public void updateActiveProbes(List<ReflectionProbe> activeProbes) {
        lightingDescriptorSets.updateProbes(activeProbes);

        int count = Math.min(activeProbes.size(), LightingDescriptorSets.MAX_PROBES);
        for (int slot = 0; slot < LightingDescriptorSets.MAX_PROBES; slot++) {
            ReflectionProbe wanted = slot < count ? activeProbes.get(slot) : null;
            if (boundProbeSlots[slot] == wanted) continue;

            if (wanted != null) {
                lightingDescriptorSets.bindProbeCubemap(slot, prefilteredEnvMap,
                        wanted.prefilteredImageView(), wanted.prefilteredSampler());
            } else {
                lightingDescriptorSets.clearProbeSlot(slot, prefilteredEnvMap);
            }
            boundProbeSlots[slot] = wanted;
        }
    }
    private void recordCommandBuffer(VkCommandBuffer cmd, int imageIndex, MemoryStack stack, float deltaTime, ShadowCascades shadowCascades) {
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        if (vkBeginCommandBuffer(cmd, beginInfo) != VK_SUCCESS) {
            throw new IllegalStateException("Failed to begin command buffer.");
        }
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queryPool, TSQ_DEFERRED);

        VkClearValue.Buffer clearValues = VkClearValue.calloc(8, stack);
        clearValues.get(0).color(c -> c.float32(stack.floats(0.1f, 0.1f, 0.3f, 1.0f)));    // MSAA color
        clearValues.get(1).depthStencil(d -> d.depth(1.0f).stencil(0));               // depth
        clearValues.get(2).color(c -> c.float32(stack.floats(0.0f, 0.0f, 0.0f, 1.0f)));    // swapchain
        clearValues.get(3).color(c -> c.float32(stack.floats(0.0f, 0.0f, 0.0f, 1.0f)));    // albedo
        clearValues.get(4).color(c -> c.float32(stack.floats(0.0f, 0.0f, 0.0f, 1.0f)));    // normal
        clearValues.get(5).color(c -> c.float32(stack.floats(0.0f, 0.0f, 0.0f, 1.0f)));    // position
        clearValues.get(6).depthStencil(d -> d.depth(1.0f).stencil(0));               // gbuffer depth
        clearValues.get(7).color(c -> c.uint32(0, 0));                                 // object id

        VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                .renderPass(VulkanContext.renderPassHandle())
                .framebuffer(vulkan.frameBuffers.get(imageIndex))
                .pClearValues(clearValues);
        renderPassInfo.renderArea()
                .offset(o -> o.x(0).y(0))
                .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

        vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline.handle());

        setViewport(cmd, stack);

        // DRAW METHODS ------------------------------------------------------------------------------------------------

        Matrix4f baseProj = engine.lens.getProjectionMatrix();
        Matrix4f viewMatrix = engine.lens.getViewMatrix();
        Matrix4f jitteredProj = new Matrix4f(baseProj);
        jitteredProj.m02(jitteredProj.m02() + 2.0f * currentJitter[0] / vulkan.swapchainExtentWidth());
        jitteredProj.m12(jitteredProj.m12() + 2.0f * currentJitter[1] / vulkan.swapchainExtentHeight());
        cameraUbo.update(viewMatrix, jitteredProj);
        drawMeshes(cmd, stack, false);

        vkCmdNextSubpass(cmd, VK_SUBPASS_CONTENTS_INLINE);

        lightingDescriptorSets.update(engine.spotlight);

        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, lightingPipeline.handle());
        setViewport(cmd, stack);
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, lightingPipeline.pipelineLayout(),
                0, stack.longs(lightingDescriptorSets.handle()), null);

        Matrix4f viewNoTranslation = new Matrix4f(engine.lens.getViewMatrix());
        viewNoTranslation.m30(0).m31(0).m32(0);

        Matrix4f viewProj = new Matrix4f(jitteredProj).mul(viewNoTranslation);
        Matrix4f invViewProj = new Matrix4f(viewProj).invert();

        lightingDescriptorSets.updateShadowCascades(shadowCascades.matrices(), shadowCascades.splits());
        lightingDescriptorSets.updateSpotShadowData(engine.spotlight);

        ByteBuffer skyboxPush = stack.malloc(92);
        invViewProj.get(0, skyboxPush);
        Vector3f camPos = cameraWorldPosition();
        skyboxPush.putFloat(64, camPos.x);
        skyboxPush.putFloat(68, camPos.y);
        skyboxPush.putFloat(72, camPos.z);
        skyboxPush.putFloat(80, vulkan.swapchainExtentWidth());
        skyboxPush.putFloat(84, vulkan.swapchainExtentHeight());
        skyboxPush.putInt(88, RendererSettings.lightingDebugMode);
        vkCmdPushConstants(cmd, lightingPipeline.pipelineLayout(), VK_SHADER_STAGE_FRAGMENT_BIT, 0, skyboxPush);

        vkCmdDraw(cmd, 3, 1, 0, 0);

        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, debugGridPipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, debugGridPipeline.pipelineLayout(),
                0, stack.longs(lightingDescriptorSets.handle()), null);
        ByteBuffer gridPush = stack.malloc(88);
        invViewProj.get(0, gridPush);
        gridPush.putFloat(64, camPos.x);
        gridPush.putFloat(68, camPos.y);
        gridPush.putFloat(72, camPos.z);
        gridPush.putFloat(80, vulkan.swapchainExtentWidth());
        gridPush.putFloat(84, vulkan.swapchainExtentHeight());
        vkCmdPushConstants(cmd, debugGridPipeline.pipelineLayout(), VK_SHADER_STAGE_FRAGMENT_BIT, 0, gridPush);
        vkCmdDraw(cmd, 3, 1, 0, 0);

        vkCmdEndRenderPass(cmd);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queryPool, TSQ_DEFERRED + 1);

        if (vkEndCommandBuffer(cmd) != VK_SUCCESS) throw new IllegalStateException("Failed to record command buffer.");
    }
    private void renderAssetPreviewIfOpen(float deltaTime, MemoryStack stack, VkCommandBuffer cmd) {
        if (previewShortId == null) {
            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
            vkBeginCommandBuffer(cmd, beginInfo);
            vkEndCommandBuffer(cmd);
            return;
        }
        Wardrobe.Actor actor = findLiveActor(previewShortId);
        if (actor == null || actor.isEmpty()) {
            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
            vkBeginCommandBuffer(cmd, beginInfo);
            vkEndCommandBuffer(cmd);
            return;
        }

        ThumbnailTexture tex = thumbnailCache.computeIfAbsent(previewShortId,
                id -> new ThumbnailTexture(vulkan, thumbnailPipeline.renderPass()));

        Vector3f[] bounds = actor.worldBounds();
        Vector3f min = bounds[0], max = bounds[1];
        Vector3f center = new Vector3f((min.x + max.x) * 0.5f, (min.y + max.y) * 0.5f, (min.z + max.z) * 0.5f)
                .add(previewPanOffset);
        float radius = Math.max(0.01f, center.distance(max));

        if (previewDistance < 0f) previewDistance = radius * 2.5f; // first frame for this target — frame it

        previewCurrentSpin += (previewSpinVelocity - previewCurrentSpin) * 0.04f;
        previewYaw += previewCurrentSpin * deltaTime;

        Vector3f eye = new Vector3f(
                center.x + previewDistance * (float) (Math.cos(previewPitch) * Math.sin(previewYaw)),
                center.y + previewDistance * (float) Math.sin(previewPitch),
                center.z + previewDistance * (float) (Math.cos(previewPitch) * Math.cos(previewYaw))
        );

        Matrix4f view = new Matrix4f().lookAt(eye, center, new Vector3f(0, 1, 0));
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(45.0), 1.0f,
                Math.max(0.05f, radius * 0.05f), radius * 8f, true);
        thumbnailCameraCache.put(previewShortId, new ThumbnailCameraInfo(new Matrix4f(view), new Matrix4f(proj)));

        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        vkBeginCommandBuffer(cmd, beginInfo);

        VkClearValue.Buffer clearValues = VkClearValue.calloc(2, stack);
        clearValues.get(0).color(c -> c.float32(stack.floats(0f, 0f, 0f, 0f)));
        clearValues.get(1).depthStencil(d -> d.depth(1.0f).stencil(0));

        VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                .renderPass(thumbnailPipeline.renderPass())
                .framebuffer(tex.framebuffer())
                .pClearValues(clearValues);
        renderPassInfo.renderArea()
                .offset(o -> o.x(0).y(0))
                .extent(e -> e.width(ThumbnailPipeline.SIZE).height(ThumbnailPipeline.SIZE));

        vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, thumbnailPipeline.handle());

        for (Wardrobe.Actor.Part part : actor.parts()) {
            thumbnailCameraUbo.update(view, proj);
            DescriptorSets partDescriptors = previewDescriptors(part);

            ByteBuffer push = stack.malloc(72);
            actor.transform().toMatrix().get(0, push);
            push.putFloat(64, part.roughness());
            push.putFloat(68, part.metallic());
            vkCmdPushConstants(cmd, thumbnailPipeline.pipelineLayout(),
                    VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);

            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, thumbnailPipeline.pipelineLayout(),
                    0, stack.longs(partDescriptors.handle()), null);

            vkCmdBindVertexBuffers(cmd, 0, stack.longs(part.mesh().vertexBuffer()), stack.longs(0));
            vkCmdBindIndexBuffer(cmd, part.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
            vkCmdDrawIndexed(cmd, part.mesh().indexCount(), 1, 0, 0, 0);
        }

        vkCmdEndRenderPass(cmd);
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS)
            throw new IllegalStateException("Failed to record asset preview command buffer");

        tex.markCaptured();
    }

    // CALLER METHODS --------------------------------------------------------------------------------------------------

    private void setViewport(VkCommandBuffer cmd, MemoryStack stack) {
        VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                .x(0)
                .y(vulkan.swapchainExtentHeight())
                .width(vulkan.swapchainExtentWidth())
                .height(-vulkan.swapchainExtentHeight())
                .minDepth(0.0f)
                .maxDepth(1.0f);
        vkCmdSetViewport(cmd, 0, viewport);

        VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                .offset(o -> o.x(0).y(0))
                .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));
        vkCmdSetScissor(cmd, 0, scissor);
    }
    public GpuTexture getOrQueueThumbnail(String shortId) {
        if (shortId.equals(previewShortId)) {
            ThumbnailTexture tex = thumbnailCache.get(shortId);
            return (tex != null && tex.isCaptured()) ? tex : null;
        }
        ThumbnailTexture tex = thumbnailCache.get(shortId);
        if (tex != null && tex.isCaptured()) return tex;
        thumbnailQueue.add(shortId);
        return null;
    }

    private void processThumbnailQueue() {
        if (thumbnailQueue.isEmpty()) return;
        java.util.Iterator<String> it = thumbnailQueue.iterator();
        String shortId = it.next();
        it.remove();

        if (shortId.equals(previewShortId)) return;

        Wardrobe.Actor actor = findLiveActor(shortId);
        if (actor == null || actor.isEmpty()) return;

        ThumbnailTexture tex = thumbnailCache.computeIfAbsent(shortId,
                id -> new ThumbnailTexture(vulkan, thumbnailPipeline.renderPass()));
        if (tex.isCaptured()) return;

        try {
            captureThumbnail(tex, actor);
            tex.markCaptured();
        } catch (Exception e) {
            System.err.println("Thumbnail capture failed for " + shortId + ": " + e.getMessage());
        }
    }
    private void captureThumbnail(ThumbnailTexture tex, Wardrobe.Actor actor) {
        Vector3f[] bounds = actor.worldBounds();
        Vector3f min = bounds[0], max = bounds[1];
        Vector3f center = new Vector3f((min.x + max.x) * 0.5f, (min.y + max.y) * 0.5f, (min.z + max.z) * 0.5f);
        float radius = Math.max(0.01f, center.distance(max));

        Vector3f eye = new Vector3f(
                center.x + radius * 2.0f,
                center.y + radius * 1.2f,
                center.z + radius * 2.0f);
        Matrix4f view = new Matrix4f().lookAt(eye, center, new Vector3f(0, 1, 0));
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(45.0), 1.0f,
                Math.max(0.05f, radius * 0.05f), radius * 8f, true);

        thumbnailCameraUbo.update(view, proj);

        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();

            VkClearValue.Buffer clearValues = VkClearValue.calloc(2, stack);
            clearValues.get(0).color(c -> c.float32(stack.floats(0f, 0f, 0f, 0f)));
            clearValues.get(1).depthStencil(d -> d.depth(1.0f).stencil(0));

            VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                    .renderPass(thumbnailPipeline.renderPass())
                    .framebuffer(tex.framebuffer())
                    .pClearValues(clearValues);
            renderPassInfo.renderArea()
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(ThumbnailPipeline.SIZE).height(ThumbnailPipeline.SIZE));

            vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, thumbnailPipeline.handle());

            for (Wardrobe.Actor.Part part : actor.parts()) {
                DescriptorSets partDescriptors = previewDescriptors(part);

                ByteBuffer push = stack.malloc(72);
                actor.transform().toMatrix().get(0, push);
                push.putFloat(64, part.roughness());
                push.putFloat(68, part.metallic());
                vkCmdPushConstants(cmd, thumbnailPipeline.pipelineLayout(),
                        VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);

                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, thumbnailPipeline.pipelineLayout(),
                        0, stack.longs(partDescriptors.handle()), null);

                vkCmdBindVertexBuffers(cmd, 0, stack.longs(part.mesh().vertexBuffer()), stack.longs(0));
                vkCmdBindIndexBuffer(cmd, part.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(cmd, part.mesh().indexCount(), 1, 0, 0, 0);
            }

            vkCmdEndRenderPass(cmd);
            vulkan.endSingleTimeCommands(cmd);
        }
    }
    /**
     * Bakes (once, cached forever by materialKey) a lit sphere swatch showing this material's
     * diffuse/normal/roughness/metallic maps, using SpherePipeline's fixed key light. Textures
     * are assumed static post-bake (no streaming re-render), matching ThumbnailTexture's cache
     * lifecycle for actor thumbnails.
     */
    public GpuTexture getOrBakeMaterialSphere(String materialKey, Wardrobe.Actor.Part representative) {
        ThumbnailTexture tex = materialSphereCache.get(materialKey);
        if (tex != null && tex.isCaptured()) return tex;

        tex = materialSphereCache.computeIfAbsent(materialKey,
                k -> new ThumbnailTexture(vulkan, spherePipeline.renderPass(), SpherePipeline.SIZE, SpherePipeline.COLOR_FORMAT));
        if (tex.isCaptured()) return tex;

        bakeMaterialSphere(tex, materialKey, representative);
        tex.markCaptured();
        return tex;
    }

    private void bakeMaterialSphere(ThumbnailTexture tex, String materialKey, Wardrobe.Actor.Part part) {
        Vector3f eye = new Vector3f(0f, 0f, 1.6f);
        Matrix4f view = new Matrix4f().lookAt(eye, new Vector3f(0, 0, 0), new Vector3f(0, 1, 0));
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(35.0), 1.0f, 0.05f, 10f, true);
        sphereCameraUbo.update(view, proj);

        DescriptorSets ds = sphereDescriptorCache.computeIfAbsent(materialKey,
                k -> new DescriptorSets(vulkan, part.texture(), part.normalMap(),
                        part.roughnessTexture(), part.metallicTexture(), sphereCameraUbo));

        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();

            VkClearValue.Buffer clearValues = VkClearValue.calloc(2, stack);
            clearValues.get(0).color(c -> c.float32(stack.floats(0f, 0f, 0f, 0f)));
            clearValues.get(1).depthStencil(d -> d.depth(1.0f).stencil(0));

            VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                    .renderPass(spherePipeline.renderPass())
                    .framebuffer(tex.framebuffer())
                    .pClearValues(clearValues);
            renderPassInfo.renderArea()
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(SpherePipeline.SIZE).height(SpherePipeline.SIZE));

            vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, spherePipeline.handle());

            ByteBuffer push = stack.malloc(72);
            new Matrix4f().identity().get(0, push);
            push.putFloat(64, part.roughness());
            push.putFloat(68, part.metallic());
            vkCmdPushConstants(cmd, spherePipeline.pipelineLayout(),
                    VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);

            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, spherePipeline.pipelineLayout(),
                    0, stack.longs(ds.handle()), null);

            vkCmdBindVertexBuffers(cmd, 0, stack.longs(sphereMesh.vertexBuffer()), stack.longs(0));
            vkCmdBindIndexBuffer(cmd, sphereMesh.indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
            vkCmdDrawIndexed(cmd, sphereMesh.indexCount(), 1, 0, 0, 0);

            vkCmdEndRenderPass(cmd);
            vulkan.endSingleTimeCommands(cmd);
        }
    }

    private DescriptorSets previewDescriptors(Wardrobe.Actor.Part part) {
        DescriptorSets ds = previewDescriptorCache.computeIfAbsent(part,
                p -> new DescriptorSets(vulkan, p.texture(), p.normalMap(),
                        p.roughnessTexture(), p.metallicTexture(), thumbnailCameraUbo));
        // Textures stream-upgrade in place (new imageView/sampler, old ones destroyed
        // deferred), so re-point this set at the part's current handles every draw.
        ds.updateTextures(part.texture(), part.normalMap(), part.roughnessTexture(), part.metallicTexture());
        return ds;
    }

    private Wardrobe.Actor findLiveActor(String shortId) {
        return engine.wardrobe.findPreviewActor(shortId);
    }
    private Vector3f cameraWorldPosition() {return engine.lens.getPosition();}

    private void assignPointLightShadowSlots() {
        SpotLight spotLight = engine.spotlight;
        int count = spotLight.pointLightCount();
        if (count == 0) {
            plSortedByDistance = new int[0];
            plShadowSlot = new int[0];
            return;
        }

        Vector3f camPos = cameraWorldPosition();
        plShadowSlot = new int[count];
        for (int i = 0; i < count; i++) plShadowSlot[i] = -1;

        Integer[] indices = new Integer[count];
        for (int i = 0; i < count; i++) indices[i] = i;

        java.util.Arrays.sort(indices, (a, b) -> {
            float da = spotLight.pointLight(a).position().distanceSquared(camPos);
            float db = spotLight.pointLight(b).position().distanceSquared(camPos);
            return Float.compare(da, db);
        });

        plSortedByDistance = new int[count];
        for (int i = 0; i < count; i++) plSortedByDistance[i] = indices[i];

        int slot = 0;
        for (int i = 0; i < count && slot < PointLightShadows.MAX_SHADOW_MAPS; i++) {
            int listIdx = plSortedByDistance[i];
            if (spotLight.pointLight(listIdx).radius() <= 0) continue;
            plShadowSlot[listIdx] = slot;
            spotLight.setShadowMapIndex(listIdx, slot);
            slot++;
        }

        for (int i = 0; i < count; i++) {
            if (plShadowSlot[i] == -1) spotLight.setShadowMapIndex(i, -1);
        }
    }
    public void openAssetPreview(String shortId) {
        if (shortId.equals(previewShortId)) return;
        previewShortId = shortId;
        previewYaw = 0f;
        previewPitch = 0.35f;
        previewDistance = -1f;
        previewCurrentSpin = previewSpinVelocity;
        previewPanOffset.set(0f, 0f, 0f);
    }
    public void closeAssetPreview() {
        previewShortId = null;
    }
    public boolean isPreviewOpen() {
        return previewShortId != null;
    }
    public void orbitAssetPreview(float dYawPixels, float dPitchPixels) {
        previewYaw -= dYawPixels * 0.006f;
        previewPitch = clampFloat(previewPitch + dPitchPixels * 0.006f,
                (float) -Math.toRadians(85), (float) Math.toRadians(85));
        previewCurrentSpin = -dYawPixels * 0.3f;
    }
    public void panAssetPreview(float dxPixels, float dyPixels) {
        if (previewShortId == null) return;
        // pan in camera-right/up screen space, scaled by current orbit distance so it feels
        // consistent regardless of zoom level — same scaling idea as Lens.pan()
        float amount = Math.max(0.001f, previewDistance) * 0.0025f;
        Vector3f right = new Vector3f(
                (float) Math.sin(previewYaw), 0f, (float) -Math.cos(previewYaw));
        Vector3f up = new Vector3f(0f, 1f, 0f);
        previewPanOffset.add(new Vector3f(right).mul(-dxPixels * amount))
                .add(new Vector3f(up).mul(dyPixels * amount));
    }
    public void zoomAssetPreview(float scrollDelta) {
        if (previewDistance < 0f) return; // not framed yet this session
        previewDistance = Math.max(0.05f, previewDistance - scrollDelta * previewDistance * 0.12f);
    }
    public GpuTexture assetPreviewTexture() {
        if (previewShortId == null) return null;
        ThumbnailTexture tex = thumbnailCache.get(previewShortId);
        return (tex != null && tex.isCaptured()) ? tex : null;
    }
    public org.joml.Vector3f projectAssetPreviewPoint(Vector3f localOffset) {
        if (previewShortId == null) return null;
        ThumbnailCameraInfo cam = thumbnailCameraCache.get(previewShortId);
        if (cam == null) return null;
        Wardrobe.Actor actor = findLiveActor(previewShortId);
        if (actor == null) return null;

        Vector3f world = actor.transform().toMatrix().transformPosition(new Vector3f(localOffset));
        org.joml.Vector4f clip = new org.joml.Vector4f(world.x, world.y, world.z, 1f);
        new Matrix4f(cam.proj()).mul(cam.view()).transform(clip);
        if (clip.w <= 0.0001f) return null;

        float ndcX = clip.x / clip.w;
        float ndcY = clip.y / clip.w;
        float u = ndcX * 0.5f + 0.5f;
        float v = 1f - (ndcY * 0.5f + 0.5f);
        return new Vector3f(u, v, 0f);
    }

    // BAKE STAGE (particle billboard bake preview) -----------------------------------------------------------------------------------

    /** Spawns the given source actor into the isolated bake stage and captures the stage
     *  offscreen. Called by ParticlesPanel when the selected ParticleType changes. */
    public void bakeStageSpawnActor(String shortId) {
        if (shortId != null && shortId.equals(bakeStageActorShortId)) return;
        bakeStageClearActor();

        Wardrobe.Actor actor = findLiveActor(shortId);
        if (actor == null || actor.isEmpty()) return;

        bakeStageActorShortId = shortId;
        bakeStageActor = actor;

        // Compute bounding sphere to scale the plate and dome
        Vector3f[] bounds = actor.worldBounds();
        Vector3f min = bounds[0], max = bounds[1];
        Vector3f center = new Vector3f((min.x + max.x) * 0.5f, (min.y + max.y) * 0.5f, (min.z + max.z) * 0.5f);
        float actorRadius = center.distance(max);
        // worldBounds() can come back degenerate (zero-extent) for some meshes — e.g. a flat
        // billboard quad with a coincident min/max on one axis, or an actor still mid-load.
        // Falling back to a sane minimum keeps the plate/dome from baking invisibly small.
        if (!Float.isFinite(actorRadius) || actorRadius < 0.05f) {
            actorRadius = 1.0f;
        }
        float stageRadius = actorRadius * 1.5f;
        bakeStageRadius = stageRadius;

        bakeStagePlateMesh = new Mesh(vulkan, Mesh.BakeStageMeshes.plate(stageRadius));
        bakeStageDomeMesh = new Mesh(vulkan, Mesh.BakeStageMeshes.domeWireframe(stageRadius));

        // Bring actor meshes online for the bake capture (they were offline / GPU-resident preview)
        for (Wardrobe.Actor.Part part : actor.parts()) {
            Mesh m = part.mesh();
            if (m == null) continue;
            m.markOnline();
            DescriptorSets ds = new DescriptorSets(vulkan, m.texture(), m.normalMap(),
                    m.roughnessMap(), m.metallicMap(), bakeStageCameraUbo);
            bakeStageDescriptorCache.put(new Renderable(m, m.transform(), ds, 0), ds);
            bakeStageRenderables.add(new Renderable(m, m.transform(), ds, 0));
        }

        // New actor -> reframe the camera fresh (distance is derived from the new radius),
        // but keep whatever yaw/pitch the user already had set so switching particles doesn't
        // reset their orbit angle.
        bakeStageDistance = -1f;
        bakeStagePanOffset.set(0f, 0f, 0f);
        bakeStageDirty = true;
        captureBakeStage();
    }

    /** Clears the bake stage — removes the actor, closes descriptor sets, marks meshes offline. */
    public void bakeStageClearActor() {
        if (bakeStageActor != null) {
            for (Wardrobe.Actor.Part part : bakeStageActor.parts()) {
                Mesh m = part.mesh();
                if (m != null) m.markOffline();
            }
        }
        for (Renderable r : bakeStageRenderables) {
            DescriptorSets ds = bakeStageDescriptorCache.get(r);
            if (ds != null) ds.close();
        }
        bakeStageRenderables.clear();
        bakeStageDescriptorCache.clear();
        if (bakeStagePlateMesh != null) { bakeStagePlateMesh.close(); bakeStagePlateMesh = null; }
        if (bakeStageDomeMesh != null)  { bakeStageDomeMesh.close();  bakeStageDomeMesh = null;  }
        bakeStageActor = null;
        bakeStageActorShortId = null;
        if (bakeStageTexture != null) bakeStageTexture.markUncaptured();
    }

    /** Returns the bake stage offscreen texture for ParticlesPanel to draw, or null if not yet captured. */
    public GpuTexture bakeStageTexture() {
        if (bakeStageTexture == null) return null;
        return bakeStageTexture.isCaptured() ? bakeStageTexture : null;
    }

    /** Synchronous one-shot capture of the bake stage into the offscreen texture, using the
     *  current orbit/pan/zoom state. Call whenever that state changes, or after spawning a
     *  new actor. Cheap enough (single small offscreen pass) to call every frame while the
     *  user is actively dragging the viewport. */
    private void captureBakeStage() {
        if (bakeStageActor == null) return;
        if (bakeStageTexture == null) {
            bakeStageTexture = new ThumbnailTexture(vulkan, bakeStagePipeline.renderPass(),
                    BakeStagePipeline.SIZE, BakeStagePipeline.COLOR_FORMAT);
        }

        float stageRadius = bakeStageRadius;
        if (bakeStageDistance < 0f) bakeStageDistance = stageRadius * 3.2f; // first frame — auto-frame

        Vector3f target = new Vector3f(0, stageRadius * 0.3f, 0).add(bakeStagePanOffset);
        Vector3f eye = new Vector3f(
                target.x + bakeStageDistance * (float) (Math.cos(bakeStagePitch) * Math.sin(bakeStageYaw)),
                target.y + bakeStageDistance * (float) Math.sin(bakeStagePitch),
                target.z + bakeStageDistance * (float) (Math.cos(bakeStagePitch) * Math.cos(bakeStageYaw))
        );
        Matrix4f view = new Matrix4f().lookAt(eye, target, new Vector3f(0, 1, 0));
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(40.0), 1.0f,
                Math.max(0.05f, bakeStageDistance * 0.05f), bakeStageDistance * 4f + stageRadius * 4f, true);
        bakeStageCameraUbo.update(view, proj);

        Matrix4f viewProj = new Matrix4f(proj).mul(view);

        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = vulkan.beginSingleTimeCommands();

            VkClearValue.Buffer clearValues = VkClearValue.calloc(2, stack);
            clearValues.get(0).color(c -> c.float32(stack.floats(0f, 0f, 0f, 0f)));
            clearValues.get(1).depthStencil(d -> d.depth(1.0f).stencil(0));

            VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                    .renderPass(bakeStagePipeline.renderPass())
                    .framebuffer(bakeStageTexture.framebuffer())
                    .pClearValues(clearValues);
            renderPassInfo.renderArea()
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(BakeStagePipeline.SIZE).height(BakeStagePipeline.SIZE));

            vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);

            VkViewport.Buffer vp = VkViewport.calloc(1, stack)
                    .x(0).y(BakeStagePipeline.SIZE).width(BakeStagePipeline.SIZE).height(-BakeStagePipeline.SIZE)
                    .minDepth(0).maxDepth(1);
            vkCmdSetViewport(cmd, 0, vp);
            VkRect2D.Buffer sc = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(BakeStagePipeline.SIZE).height(BakeStagePipeline.SIZE));
            vkCmdSetScissor(cmd, 0, sc);

            // ── Solid pass (plate disc + actor) ─────────────────────────
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, bakeStagePipeline.solidHandle());

            // Draw plate disc (procedural white, lit)
            if (bakeStagePlateMesh != null && !bakeStageRenderables.isEmpty()) {
                DescriptorSets anyDs = bakeStageDescriptorCache.get(bakeStageRenderables.get(0));
                if (anyDs != null) {
                    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, bakeStagePipeline.solidPipelineLayout(),
                            0, stack.longs(anyDs.handle()), null);
                }

                ByteBuffer push = stack.malloc(28 * Float.BYTES);
                new Matrix4f().identity().get(0, push);
                bakeStageLight.position().get(64, push);
                push.putFloat(76, 0f);
                bakeStageLight.color().get(80, push);
                push.putFloat(92, bakeStageLight.intensity());
                push.putFloat(96, 0.92f); push.putFloat(100, 0.92f); push.putFloat(104, 0.94f);
                push.putFloat(108, 1.0f);
                vkCmdPushConstants(cmd, bakeStagePipeline.solidPipelineLayout(),
                        VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);

                vkCmdBindVertexBuffers(cmd, 0, stack.longs(bakeStagePlateMesh.vertexBuffer()), stack.longs(0));
                vkCmdBindIndexBuffer(cmd, bakeStagePlateMesh.indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(cmd, bakeStagePlateMesh.indexCount(), 1, 0, 0, 0);
            }

            // Draw actor parts (textured, lit)
            for (Renderable r : bakeStageRenderables) {
                DescriptorSets ds = bakeStageDescriptorCache.get(r);
                if (ds == null) continue;

                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, bakeStagePipeline.solidPipelineLayout(),
                        0, stack.longs(ds.handle()), null);

                ByteBuffer push = stack.malloc(28 * Float.BYTES);
                r.transform().toMatrix().get(0, push);
                bakeStageLight.position().get(64, push);
                push.putFloat(76, 0f);
                bakeStageLight.color().get(80, push);
                push.putFloat(92, bakeStageLight.intensity());
                push.putFloat(96, 0f); push.putFloat(100, 0f); push.putFloat(104, 0f);
                push.putFloat(108, 0f);
                vkCmdPushConstants(cmd, bakeStagePipeline.solidPipelineLayout(),
                        VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);

                vkCmdBindVertexBuffers(cmd, 0, stack.longs(r.mesh().vertexBuffer()), stack.longs(0));
                vkCmdBindIndexBuffer(cmd, r.mesh().indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(cmd, r.mesh().indexCount(), 1, 0, 0, 0);
            }

            // ── Wireframe pass (hemisphere dome) ────────────────────────
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, bakeStagePipeline.wireHandle());

            {
                ByteBuffer push = stack.malloc(20 * Float.BYTES);
                viewProj.get(0, push);
                push.putFloat(64, 0.45f); push.putFloat(68, 0.6f); push.putFloat(72, 1.0f); push.putFloat(76, 0.65f);
                vkCmdPushConstants(cmd, bakeStagePipeline.wirePipelineLayout(),
                        VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);

                vkCmdBindVertexBuffers(cmd, 0, stack.longs(bakeStageDomeMesh.vertexBuffer()), stack.longs(0));
                vkCmdBindIndexBuffer(cmd, bakeStageDomeMesh.indexBuffer(), 0, VK_INDEX_TYPE_UINT32);
                vkCmdDrawIndexed(cmd, bakeStageDomeMesh.indexCount(), 1, 0, 0, 0);
            }

            vkCmdEndRenderPass(cmd);
            vulkan.endSingleTimeCommands(cmd);
        }

        bakeStageTexture.markCaptured();
        bakeStageDirty = false;
    }

    /** Called once per frame by drawFrame; re-captures the bake stage only if the orbit
     *  camera actually moved since the last capture, so idle frames don't re-render it. */
    public void updateBakeStageIfDirty() {
        if (bakeStageActor != null && bakeStageDirty) {
            captureBakeStage();
        }
    }

    /** Orbit the bake stage camera (left-drag). Mirrors orbitAssetPreview's convention. */
    public void orbitBakeStage(float dYawPixels, float dPitchPixels) {
        if (bakeStageActor == null) return;
        bakeStageYaw -= dYawPixels * 0.006f;
        bakeStagePitch = clampFloat(bakeStagePitch + dPitchPixels * 0.006f,
                (float) -Math.toRadians(85), (float) Math.toRadians(85));
        bakeStageDirty = true;
    }

    /** Pan the bake stage camera target (shift+left-drag or middle-drag). */
    public void panBakeStage(float dxPixels, float dyPixels) {
        if (bakeStageActor == null || bakeStageDistance < 0f) return;
        float amount = Math.max(0.001f, bakeStageDistance) * 0.0025f;
        Vector3f right = new Vector3f(
                (float) Math.sin(bakeStageYaw), 0f, (float) -Math.cos(bakeStageYaw));
        Vector3f up = new Vector3f(0f, 1f, 0f);
        bakeStagePanOffset.add(new Vector3f(right).mul(-dxPixels * amount))
                .add(new Vector3f(up).mul(dyPixels * amount));
        bakeStageDirty = true;
    }

    /** Zoom the bake stage camera (scroll wheel). */
    public void zoomBakeStage(float scrollDelta) {
        if (bakeStageActor == null || bakeStageDistance < 0f) return;
        bakeStageDistance = Math.max(0.05f, bakeStageDistance - scrollDelta * bakeStageDistance * 0.12f);
        bakeStageDirty = true;
    }

    private float clampFloat(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    // PUBLIC METHODS --------------------------------------------------------------------------------------------------

    public ProbeCapturePipeline probeCapturePipeline() {return probeCapturePipeline;}
    public int currentFrame() { return currentFrame; }
    public ThumbnailCameraInfo thumbnailCameraInfo(String shortId) {
        return thumbnailCameraCache.get(shortId);
    }

    // CLASSES & RECORDS -----------------------------------------------------------------------------------------------

    public record Renderable(Mesh mesh, Transform transform, DescriptorSets descriptorSets, int objectId) {}

    public record PickResult(Renderable renderable, Vector3f worldPoint) {}

    public record ActorClick(Renderable renderable, Wardrobe.Actor actor, Vector3f worldPoint,
                             Transform snapshot, long capturedAtMillis) {}

    private record ShadowCascades(Matrix4f[] matrices, float[] splits) {}

    public record ThumbnailCameraInfo(Matrix4f view, Matrix4f proj) {}

    // CLOSING ---------------------------------------------------------------------------------------------------------

    @Override
    public void close() {
        vkDeviceWaitIdle(vulkan.device());
        if (ptPreviewTexture != null) ptPreviewTexture.close();
        Texture.flushDeferred(vulkan);

        volumetricCompositePipeline.close();
        volumetricCompositeDescriptorSet.close();
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(vulkan.device(), volumetricCompositeFinishedSemaphores[i], null);
        }

        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(vulkan.device(), taaFinishedSemaphores[i], null);
        }
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            taaDescriptorSets[i].close();
        }
        taaPipeline.close();

        reconstructPipeline.close();
        reconstructDescriptorSet.close();
        tileMaxPipeline.close();
        tileMaxDescriptorSet.close();
        dilatePipeline.close();
        dilateDescriptorSet.close();
        ssaoPipeline.close();
        ssaoDescriptorSet.close();
        ssaoBlurPipeline.close();
        ssaoBlurDescriptorSet.close();
        bloomBrightpassPipeline.close();
        bloomDownPipeline.close();
        bloomUpPipeline.close();
        bloom.close();

        outlineMaskPipeline.close();
        outlineCompositePipeline.close();
        outlineDescriptorSet.close();
        gizmoPipeline.close();
        gizmoArrowMesh.close();
        gizmoCubeMesh.close();
        gizmoRingMesh.close();
        gizmoCameraMesh.close();
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(vulkan.device(), outlineFinishedSemaphores[i], null);
        }

        froxelInjectPipeline.close();
        volumetricDescriptorSet.close();
        volumetricUbo.close();
        froxelVolume.close();

        spherePipeline.close();
        sphereMesh.close();
        sphereCameraUbo.close();
        for (ThumbnailTexture tex : materialSphereCache.values()) tex.close();
        materialSphereCache.clear();
        for (DescriptorSets ds : sphereDescriptorCache.values()) ds.close();
        sphereDescriptorCache.clear();

        thumbnailCameraUbo.close();
        for (ThumbnailTexture tex : thumbnailCache.values()) tex.close();
        thumbnailCache.clear();
        thumbnailPipeline.close();

        bakeStageClearActor();
        if (bakeStageTexture != null) { bakeStageTexture.close(); bakeStageTexture = null; }
        bakeStageCameraUbo.close();
        bakeStagePipeline.close();

        for (ProbeCaptureDescriptorSets pcds : probeCaptureDescriptors.values()) pcds.close();
        probeCaptureDescriptors.clear();
        ProbeCaptureDescriptorSets.closeSharedResources(vulkan);
        probeCapturePipeline.close();
        shadowPipeline.close();
        pointLightShadows.close();
        shadowMap.close();
        spotShadowMap.close();
        brdfLutMap.close();
        brdfLutDescriptorSet.close();
        brdfLutPipeline.close();
        prefilteredEnvMap.close();
        prefilterDescriptorSet.close();
        prefilterPipeline.close();
        irradianceMap.close();
        irradianceDescriptorSet.close();
        irradiancePipeline.close();
        envCubemap.close();
        histogramPipeline.close();
        reducePipeline.close();
        histogramDescriptorSet.close();
        reduceDescriptorSet.close();
        for (DescriptorSets ds : previewDescriptorCache.values()) ds.close();
        previewDescriptorCache.clear();
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(vulkan.device(), previewFinishedSemaphores[i], null);
        }
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(vulkan.device(), computeFinishedSemaphores[i], null);
        }
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(vulkan.device(), uiFinishedSemaphores[i], null);
        }
        fxaaPipeline.close();
        ghostPipeline.close();
        fxaaDescriptorSet.close();
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(vulkan.device(), fxaaFinishedSemaphores[i], null);
        }
        toneMapPipeline.close();
        toneMapDirectPipeline.close();
        toneMapDescriptorSet.close();
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(vulkan.device(), transparentFinishedSemaphores[i], null);
        }
        momentGenPipeline.close();
        momentResolvePipeline.close();
        transparentDescriptorSets.close();
        lightingDescriptorSets.close();
        lightingPipeline.close();
        debugGridPipeline.close();
        for (Renderable r : renderables) {
            r.descriptorSets().close();
        }
        renderables.clear();
        transparentRenderables.clear();
        DescriptorSets.closeSharedResources(vulkan);
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(vulkan.device(), deferredFinishedSemaphores[i], null);
            vkDestroySemaphore(vulkan.device(), imageAvailableSemaphores[i], null);
            vkDestroySemaphore(vulkan.device(), renderFinishedSemaphores[i], null);
            vkDestroyFence(vulkan.device(), inFlightFences[i], null);
        }
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(vulkan.device(), shadowFinishedSemaphores[i], null);
        }
        vertexBuffer.close();
        vkDestroyQueryPool(vulkan.device(), queryPool, null);
        pipeline.close();
    }
}
