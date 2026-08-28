package cryotheatre.core;

import cryotheatre.audience.Wardrobe;
import cryotheatre.vulkan.Buffer;
import cryotheatre.vulkan.GpuTexture;
import cryotheatre.vulkan.Texture;
import cryotheatre.vulkan.VulkanContext;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.vulkan.VK10.*;

public class Mesh implements AutoCloseable {

    // VARIABLES -------------------------------------------------------------------------------------------------------

    private final Buffer vertexBuffer;
    private final Buffer indexBuffer;
    private final int vertexCount;
    private final int indexCount;
    private final float roughness, metallic;
    private final float minX, maxX, minY, maxY, minZ, maxZ;
    private final GpuTexture texture, normalMap, roughnessMap;
    private final float[] positions;
    private final Transform transform;
    private final Loader.TransparencyMode transparent;
    private final GpuTexture metallicMap;
    private boolean offline = false;
    private Wardrobe.Actor actor;
    private final LodLevel[] lods;
    private final float[] cpuVertices;
    private final int[] cpuIndices;

    // INIT ------------------------------------------------------------------------------------------------------------

    public Mesh(VulkanContext vulkan, MeshData data) {
        this(vulkan, data, null);
    }
    public Mesh(VulkanContext vulkan, MeshData data, GpuTexture texture) {
        this(vulkan, data, texture, null);
    }
    public Mesh(VulkanContext vulkan, MeshData data, GpuTexture texture, GpuTexture normalMap) {
        this(vulkan, data, texture, normalMap, 0.55f, 0.0f);
    }
    public Mesh(VulkanContext vulkan, MeshData data, GpuTexture texture, GpuTexture normalMap, float roughness, float metallic) {
        this(vulkan, data, new Transform(), Loader.TransparencyMode.OPAQUE, texture, normalMap, null, null, roughness, metallic);
    }
    public Mesh(VulkanContext vulkan, MeshData data, Transform transform, Loader.TransparencyMode transparent, GpuTexture texture, GpuTexture normalMap,
                GpuTexture roughnessMap, GpuTexture metallicMap, float roughness, float metallic) {
        this(vulkan, data, transform, transparent, texture, normalMap, roughnessMap, metallicMap, roughness, metallic, false);
    }
    public Mesh(VulkanContext vulkan, MeshData data, Transform transform, Loader.TransparencyMode transparent, GpuTexture texture, GpuTexture normalMap,
                GpuTexture roughnessMap, GpuTexture metallicMap, float roughness, float metallic, boolean buildLods) {
        this.texture = texture;
        this.normalMap = normalMap;
        this.roughnessMap = roughnessMap;
        this.metallicMap = metallicMap;
        this.roughness = roughness;
        this.metallic = metallic;
        float[] vertices = data.vertices();
        int[] indices = data.indices();
        vertexCount = vertices.length / MeshData.STRIDE;
        indexCount = indices.length;
        positions = extractPositions(vertices);
        Bounds bounds = computeBounds(vertices);
        minX = bounds.minX;
        maxX = bounds.maxX;
        minY = bounds.minY;
        maxY = bounds.maxY;
        minZ = bounds.minZ;
        maxZ = bounds.maxZ;
        this.transform = transform;
        this.transparent = transparent;
        this.cpuVertices = vertices.clone();
        this.cpuIndices = indices.clone();

        long vertexSize = (long) vertices.length * Float.BYTES;
        try (Buffer staging = new Buffer(vulkan, vertexSize,
                VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
            staging.upload(vertices);
            vertexBuffer = new Buffer(vulkan, vertexSize,
                    VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            vertexBuffer.copyFrom(staging);
        }

        long indexSize = (long) indices.length * Integer.BYTES;
        try (Buffer staging = new Buffer(vulkan, indexSize,
                VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
            staging.upload(indices);
            indexBuffer = new Buffer(vulkan, indexSize,
                    VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            indexBuffer.copyFrom(staging);
        }

        this.lods = buildLods ? buildLodLevels(vulkan, data) : new LodLevel[0];
    }

    private static LodLevel[] buildLodLevels(VulkanContext vulkan, MeshData data) {
        if (!RendererSettings.lodEnabled) return new LodLevel[0];
        int sourceTris = data.indices().length / 3;
        if (sourceTris < 1500) return new LodLevel[0];

        float[] ratios = {0.5f, 0.25f, 0.125f};
        int minTris = 200;
        LodLevel[] result = new LodLevel[ratios.length];
        Mesh.MeshData current = data;
        for (int i = 0; i < ratios.length; i++) {
            int target = Math.max(minTris, (int) (sourceTris * ratios[i]));
            if (target >= current.indices().length / 3) {
                result[i] = null;
                continue;
            }
            Mesh.MeshData simplified = MeshSimplifier.simplify(current, target);
            if (simplified == null || simplified.indices().length < 3) {
                result[i] = null;
                continue;
            }
            result[i] = uploadLodLevel(vulkan, simplified);
            current = simplified;
        }
        return result;
    }

    private static LodLevel uploadLodLevel(VulkanContext vulkan, MeshData data) {
        float[] v = data.vertices();
        int[] i = data.indices();
        long vSize = (long) v.length * Float.BYTES;
        long iSize = (long) i.length * Integer.BYTES;
        Buffer vertexBuffer;
        Buffer indexBuffer;
        try (Buffer staging = new Buffer(vulkan, vSize,
                VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
            staging.upload(v);
            vertexBuffer = new Buffer(vulkan, vSize,
                    VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            vertexBuffer.copyFrom(staging);
        }
        try (Buffer staging = new Buffer(vulkan, iSize,
                VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
            staging.upload(i);
            indexBuffer = new Buffer(vulkan, iSize,
                    VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            indexBuffer.copyFrom(staging);
        }
        return new LodLevel(vertexBuffer, indexBuffer, v.length / MeshData.STRIDE, i.length);
    }

    // CALLER METHODS --------------------------------------------------------------------------------------------------

    private static float[] extractPositions(float[] vertices) {
        int s = MeshData.STRIDE;
        float[] positions = new float[(vertices.length / s) * 3];
        int out = 0;
        for (int i = 0; i < vertices.length; i += s) {
            positions[out++] = vertices[i];
            positions[out++] = vertices[i + 1];
            positions[out++] = vertices[i + 2];
        }
        return positions;
    }

    private static Bounds computeBounds(float[] vertices) {
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        int s = MeshData.STRIDE;
        for (int i = 0; i < vertices.length; i += s) {
            float x = vertices[i], y = vertices[i+1], z = vertices[i+2];
            minX = Math.min(minX, x); minY = Math.min(minY, y); minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x); maxY = Math.max(maxY, y); maxZ = Math.max(maxZ, z);
        }
        return new Bounds(minX, maxX, minY, maxY, minZ, maxZ);
    }

    // PUBLIC METHODS --------------------------------------------------------------------------------------------------

    public long vertexBuffer()      { return vertexBuffer.handle(); }
    public long indexBuffer()       { return indexBuffer.handle(); }
    public Buffer vertexBufferObject() { return vertexBuffer; }
    public Buffer indexBufferObject()  { return indexBuffer; }
    public int indexCount()         { return indexCount; }
    public int triangleCount()      { return indexCount / 3; }
    public int vertexCount()        { return vertexCount; }
    public int lodCount()           { return lods.length; }
    public LodLevel lod(int level)  { return lods[level]; }
    public float roughness()        { return roughness; }
    public GpuTexture roughnessMap() { return roughnessMap; }
    public float metallic()         { return metallic; }
    public GpuTexture metallicMap() { return metallicMap; }
    public float minX()             { return minX; }
    public float maxX()             { return maxX; }
    public float minY()             { return minY; }
    public float maxY()             { return maxY; }
    public float minZ()             { return minZ; }
    public float maxZ()             { return maxZ; }
    public Transform transform() { return transform; }
    public GpuTexture texture()     { return texture; }
    public GpuTexture normalMap()   { return normalMap; }
    public Loader.TransparencyMode isTransparent() { return transparent; }
    public float[] cpuVertices() { return cpuVertices; }
    public int[] cpuIndices() { return cpuIndices; }

    public Wardrobe.Actor actor() { return actor; }
    public void setActor(Wardrobe.Actor actor) { this.actor = actor; }
    public void markOffline() { offline = true; }
    public void markOnline() { offline = false; }
    public boolean isOffline() { return offline; }
    public boolean streamTextures(float distance) {
        boolean changed = false;
        changed |= streamTexture(texture, distance);
        changed |= streamTexture(normalMap, distance);
        changed |= streamTexture(roughnessMap, distance);
        changed |= streamTexture(metallicMap, distance);
        return changed;
    }

    private static boolean streamTexture(GpuTexture texture, float distance) {
        if (texture instanceof Texture streamable && streamable.shouldStreamUpgrade(distance)) {
            return streamable.streamUpgradeToMax();
        }
        return false;
    }

    // CLASSES AND RECORDS ---------------------------------------------------------------------------------------------

    public record LodLevel(Buffer vertexBuffer, Buffer indexBuffer, int vertexCount, int indexCount) {
        public long vertexBufferHandle() { return vertexBuffer.handle(); }
        public long indexBufferHandle()  { return indexBuffer.handle(); }
        public int indexCount()    { return indexCount; }
    }

    private record Bounds(float minX, float maxX, float minY, float maxY, float minZ, float maxZ) {}

    public record MeshData(float[] vertices, int[] indices) {
            public static final int STRIDE = 11; // pos(3) + uv(2)

        public MeshData(float[] vertices, int[] indices) {
                this.vertices = vertices;
                this.indices = indices;
        }
        public float[] vertices() {
            return vertices;
        }
        public int[] indices() {
            return indices;
        }

        public static MeshData cube() {
            float[] vertices = {
                    // x      y      z      nx     ny     nz     u     v     tx     ty     tz
                       // FRONT (+Z)
                      -0.5f, -0.5f,  0.5f,  0f,   0f,   1f,   0f, 1f,   1f,   0f,   0f,
                       0.5f, -0.5f,  0.5f,  0f,   0f,   1f,   1f, 1f,   1f,   0f,   0f,
                       0.5f,  0.5f,  0.5f,  0f,   0f,   1f,   1f, 0f,   1f,   0f,   0f,
                      -0.5f,  0.5f,  0.5f,  0f,   0f,   1f,   0f, 0f,   1f,   0f,   0f,

                       // BACK (-Z)
                       0.5f, -0.5f, -0.5f,  0f,   0f,  -1f,   0f, 1f,  -1f,   0f,   0f,
                      -0.5f, -0.5f, -0.5f,  0f,   0f,  -1f,   1f, 1f,  -1f,   0f,   0f,
                      -0.5f,  0.5f, -0.5f,  0f,   0f,  -1f,   1f, 0f,  -1f,   0f,   0f,
                       0.5f,  0.5f, -0.5f,  0f,   0f,  -1f,   0f, 0f,  -1f,   0f,   0f,

                       // LEFT (-X)
                      -0.5f, -0.5f, -0.5f, -1f,   0f,   0f,   0f, 1f,   0f,   0f,  -1f,
                      -0.5f, -0.5f,  0.5f, -1f,   0f,   0f,   1f, 1f,   0f,   0f,  -1f,
                      -0.5f,  0.5f,  0.5f, -1f,   0f,   0f,   1f, 0f,   0f,   0f,  -1f,
                      -0.5f,  0.5f, -0.5f, -1f,   0f,   0f,   0f, 0f,   0f,   0f,  -1f,

                       // RIGHT (+X)
                       0.5f, -0.5f,  0.5f,  1f,   0f,   0f,   0f, 1f,   0f,   0f,   1f,
                       0.5f, -0.5f, -0.5f,  1f,   0f,   0f,   1f, 1f,   0f,   0f,   1f,
                       0.5f,  0.5f, -0.5f,  1f,   0f,   0f,   1f, 0f,   0f,   0f,   1f,
                       0.5f,  0.5f,  0.5f,  1f,   0f,   0f,   0f, 0f,   0f,   0f,   1f,

                       // TOP (+Y)
                      -0.5f,  0.5f,  0.5f,  0f,   1f,   0f,   0f, 1f,   1f,   0f,   0f,
                       0.5f,  0.5f,  0.5f,  0f,   1f,   0f,   1f, 1f,   1f,   0f,   0f,
                       0.5f,  0.5f, -0.5f,  0f,   1f,   0f,   1f, 0f,   1f,   0f,   0f,
                      -0.5f,  0.5f, -0.5f,  0f,   1f,   0f,   0f, 0f,   1f,   0f,   0f,

                       // BOTTOM (-Y)
                      -0.5f, -0.5f, -0.5f,  0f,  -1f,   0f,   0f, 1f,   1f,   0f,   0f,
                       0.5f, -0.5f, -0.5f,  0f,  -1f,   0f,   1f, 1f,   1f,   0f,   0f,
                       0.5f, -0.5f,  0.5f,  0f,  -1f,   0f,   1f, 0f,   1f,   0f,   0f,
                      -0.5f, -0.5f,  0.5f,  0f,  -1f,   0f,   0f, 0f,   1f,   0f,   0f,
            };

            int[] indices = {
                    0,  1,  2,  0,  2,  3,     // FRONT  — CCW from +Z
                    4,  5,  6,  4,  6,  7,     // BACK   — CCW from -Z
                    8,  9, 10,  8, 10, 11,     // LEFT   — CCW from -X
                    12, 13, 14, 12, 14, 15,    // RIGHT  — CCW from +X
                    16, 17, 18, 16, 18, 19,    // TOP    — CCW from +Y
                    20, 21, 22, 20, 22, 23,    // BOTTOM — CCW from -Y
            };

            return new MeshData(vertices, indices);
        }

        public static MeshData plane() {
            float[] vertices = {
                    // x      y      z      nx  ny  nz   u     v    tx  ty  tz
                   -0.5f,  0f,  0.5f,  0f, 1f, 0f,  0f, 0f,  1f, 0f, 0f,   // 0: bottom-left
                    0.5f,  0f,  0.5f,  0f, 1f, 0f,  1f, 0f,  1f, 0f, 0f,   // 1: bottom-right
                    0.5f,  0f, -0.5f,  0f, 1f, 0f,  1f, 1f,  1f, 0f, 0f,   // 2: top-right
                   -0.5f,  0f, -0.5f,  0f, 1f, 0f,  0f, 1f,  1f, 0f, 0f,   // 3: top-left
            };

            int[] indices = {
                    0, 1, 2, 0, 2, 3,   // CCW from +Y
            };

            return new MeshData(vertices, indices);
        }
    }
    public static final class SphereMesh {
        private SphereMesh() {}

        private static Mesh.MeshData cached;

        public static Mesh.MeshData get() {
            if (cached == null) cached = build(24, 16);
            return cached;
        }

        private static Mesh.MeshData build(int longitudeSegments, int latitudeSegments) {
            List<Float> vertexList = new ArrayList<>();
            List<Integer> indexList = new ArrayList<>();

            for (int lat = 0; lat <= latitudeSegments; lat++) {
                float v = (float) lat / latitudeSegments;
                float theta = v * (float) Math.PI;
                float sinTheta = (float) Math.sin(theta);
                float cosTheta = (float) Math.cos(theta);

                for (int lon = 0; lon <= longitudeSegments; lon++) {
                    float u = (float) lon / longitudeSegments;
                    float phi = u * (float) Math.PI * 2f;
                    float sinPhi = (float) Math.sin(phi);
                    float cosPhi = (float) Math.cos(phi);

                    float x = cosPhi * sinTheta;
                    float y = cosTheta;
                    float z = sinPhi * sinTheta;

                    Vector3f normal = new Vector3f(x, y, z);
                    Vector3f tangent = new Vector3f(-sinPhi, 0f, cosPhi);

                    vertexList.add(x * 0.5f); vertexList.add(y * 0.5f); vertexList.add(z * 0.5f); // pos, radius 0.5
                    vertexList.add(normal.x); vertexList.add(normal.y); vertexList.add(normal.z);
                    vertexList.add(u); vertexList.add(v);
                    vertexList.add(tangent.x); vertexList.add(tangent.y); vertexList.add(tangent.z);
                }
            }

            int ringVertCount = longitudeSegments + 1;
            for (int lat = 0; lat < latitudeSegments; lat++) {
                for (int lon = 0; lon < longitudeSegments; lon++) {
                    int a = lat * ringVertCount + lon;
                    int b = a + ringVertCount;

                    indexList.add(a); indexList.add(a + 1); indexList.add(b);
                    indexList.add(a + 1); indexList.add(b + 1); indexList.add(b);
                }
            }

            float[] vertices = new float[vertexList.size()];
            for (int i = 0; i < vertices.length; i++) vertices[i] = vertexList.get(i);
            int[] indices = new int[indexList.size()];
            for (int i = 0; i < indices.length; i++) indices[i] = indexList.get(i);

            return new Mesh.MeshData(vertices, indices);
        }
    }

    public static final class GizmoMeshes {
        private GizmoMeshes() {}

        private static Mesh.MeshData arrow;
        private static Mesh.MeshData cubeTip;
        private static Mesh.MeshData ring;
        private static Mesh.MeshData camera;

        /** Translate handle: shaft + cone tip, built along +X. */
        public static Mesh.MeshData arrow() {
            if (arrow == null) arrow = buildArrow();
            return arrow;
        }

        /** Scale handle: shaft + cube tip, built along +X. */
        public static Mesh.MeshData cubeTip() {
            if (cubeTip == null) cubeTip = buildCubeTip();
            return cubeTip;
        }

        /** Rotate handle: flat annulus in the XY plane (normal +Z). */
        public static Mesh.MeshData ring() {
            if (ring == null) ring = buildRing();
            return ring;
        }

        /** Camera frustum: body box + wireframe pyramid extending along -Z. */
        public static Mesh.MeshData camera() {
            if (camera == null) camera = buildCamera();
            return camera;
        }

        private static Mesh.MeshData buildArrow() {
            List<Float> v = new ArrayList<>();
            List<Integer> idx = new ArrayList<>();
            int base = 0;
            base = box(v, idx, base, 0.03f, 0.80f, -0.03f, 0.03f, -0.03f, 0.03f);
            base = cone(v, idx, base, 8, 0.80f, 0.085f, 1.0f);
            return toData(v, idx);
        }

        private static Mesh.MeshData buildCubeTip() {
            List<Float> v = new ArrayList<>();
            List<Integer> idx = new ArrayList<>();
            int base = 0;
            base = box(v, idx, base, 0.03f, 0.60f, -0.03f, 0.03f, -0.03f, 0.03f);
            box(v, idx, base, 0.60f, 1.0f, -0.12f, 0.12f, -0.12f, 0.12f);
            return toData(v, idx);
        }

        private static Mesh.MeshData buildRing() {
            List<Float> v = new ArrayList<>();
            List<Integer> idx = new ArrayList<>();
            annulus(v, idx, 0, 48, 0.62f, 0.90f);
            return toData(v, idx);
        }

        /**
         * Builds a Blender-style 3D camera frustum gizmo along -Z:
         * - Small body box at origin
         * - 4 wireframe edges from body front to far-plane corners (frustum pyramid)
         * - Far-plane rectangle (film gate)
         * - 2 crosshair lines on the far plane
         * - Small handle triangle behind the body
         *
         * The body is at z=0, far plane at z=-1.0. FOV baked at ~50°.
         */
        private static Mesh.MeshData buildCamera() {
            List<Float> v = new ArrayList<>();
            List<Integer> idx = new ArrayList<>();
            int base = 0;
            float e = 0.012f; // wireframe edge thickness (half-extent)

            // ---- body box: x in [-0.06, 0.06], y in [-0.04, 0.04], z in [0.02, -0.06] ----
            base = box(v, idx, base, -0.06f, 0.06f, -0.04f, 0.04f, -0.06f, 0.02f);

            // ---- handle: small triangle pointing behind the body ----
            // a thin flat quad from (0, 0.07, 0.02) to (-0.04, -0.01, 0.02) and mirror
            base = quad(v, idx, base,
                    0f, 0.06f, 0.02f,
                    -0.04f, -0.01f, 0.02f,
                    0.04f, -0.01f, 0.02f,
                    0f, 0.06f, 0.02f,   // degenerate last pt
                    0f, 0f, 1f);

            // ---- far-plane corners at z=-1.0 ----
            // FOV=50°, half_fov=25°, tan(25°)=0.4663; aspect~1.5 for the gizmo
            float farZ = -1.0f;
            float halfW = 0.466f;   // half-width at far plane
            float halfH = 0.311f;   // half-height at far plane (1.5:1 aspect)

            // 4 wireframe edges: body-front corners → far-plane corners
            // body front face: z=-0.06, x in [-0.06,0.06], y in [-0.04,0.04]
            float[][] nearCorners = {
                    {-0.06f, -0.04f}, {-0.06f, 0.04f},
                    {0.06f,  0.04f},  {0.06f, -0.04f}
            };
            float[][] farCorners = {
                    {-halfW, -halfH}, {-halfW, halfH},
                    {halfW,  halfH},  {halfW, -halfH}
            };
            float nearZ = -0.06f;

            for (int i = 0; i < 4; i++) {
                int ni = (i + 1) % 4;
                // edge from near[i] to far[i]  (thin box along the edge direction)
                float nx0 = nearCorners[i][0], ny0 = nearCorners[i][1];
                float fx0 = farCorners[i][0],  fy0 = farCorners[i][1];
                // use quad: near[i], far[i], far[ni], near[ni] as one face of the wireframe strip
                // instead, emit a thin quad between each edge pair
                base = wireEdge(v, idx, base,
                        nx0, ny0, nearZ, fx0, fy0, farZ, e);
            }

            // ---- far-plane rectangle (4 edges) ----
            for (int i = 0; i < 4; i++) {
                int ni = (i + 1) % 4;
                base = wireEdge(v, idx, base,
                        farCorners[i][0], farCorners[i][1], farZ,
                        farCorners[ni][0], farCorners[ni][1], farZ, e);
            }

            // ---- crosshair on the far plane ----
            float chLen = 0.06f;
            float chThick = 0.008f;
            // horizontal
            base = box(v, idx, base,
                    -chLen, chLen, -chThick, chThick, farZ - e, farZ + e);
            // vertical
            base = box(v, idx, base,
                    -chThick, chThick, -chLen, chLen, farZ - e, farZ + e);

            return toData(v, idx);
        }

        /** Builds a thin quad strip along an edge from A to B with half-thickness e. */
        private static int wireEdge(List<Float> v, List<Integer> idx, int base,
                                    float ax, float ay, float az,
                                    float bx, float by, float bz, float e) {
            // Direction A→B
            float dx = bx - ax, dy = by - ay, dz = bz - az;
            float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1e-6f) return base;
            dx /= len; dy /= len; dz /= len;

            // Pick an up vector that isn't parallel to the edge
            float ux = 0, uy = 1, uz = 0;
            float dot = Math.abs(dx * ux + dy * uy + dz * uz);
            if (dot > 0.9f) { ux = 1; uy = 0; uz = 0; }

            // right = dir × up, then up2 = right × dir (both unit)
            float rx = dy * uz - dz * uy;
            float ry = dz * ux - dx * uz;
            float rz = dx * uy - dy * ux;
            float rlen = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
            rx /= rlen; ry /= rlen; rz /= rlen;

            ux = ry * dz - rz * dy;
            uy = rz * dx - rx * dz;
            uz = rx * dy - ry * dx;
            float ulen = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
            ux /= ulen; uy /= ulen; uz /= ulen;

            // 4 corners of the thin quad
            float[] p0 = {ax + rx * e + ux * e, ay + ry * e + uy * e, az + rz * e + uz * e};
            float[] p1 = {bx + rx * e + ux * e, by + ry * e + uy * e, bz + rz * e + uz * e};
            float[] p2 = {bx - rx * e - ux * e, by - ry * e - uy * e, bz - rz * e - uz * e};
            float[] p3 = {ax - rx * e - ux * e, ay - ry * e - uy * e, az - rz * e - uz * e};

            base = quad(v, idx, base,
                    p0[0], p0[1], p0[2], p1[0], p1[1], p1[2],
                    p2[0], p2[1], p2[2], p3[0], p3[1], p3[2],
                    rx, ry, rz);
            return base;
        }

        private static Mesh.MeshData toData(List<Float> v, List<Integer> idx) {
            float[] vertices = new float[v.size()];
            for (int i = 0; i < vertices.length; i++) vertices[i] = v.get(i);
            int[] indices = new int[idx.size()];
            for (int i = 0; i < indices.length; i++) indices[i] = idx.get(i);
            return new Mesh.MeshData(vertices, indices);
        }

        private static void emitVertex(List<Float> v, float x, float y, float z,
                                       float nx, float ny, float nz,
                                       float u, float uv,
                                       float tx, float ty, float tz) {
            v.add(x); v.add(y); v.add(z);
            v.add(nx); v.add(ny); v.add(nz);
            v.add(u); v.add(uv);
            v.add(tx); v.add(ty); v.add(tz);
        }

        /** Adds a quad (2 triangles) and returns the new base index. Winding is irrelevant: cull is off. */
        private static int quad(List<Float> v, List<Integer> idx, int base,
                                float ax, float ay, float az, float bx, float by, float bz,
                                float cx, float cy, float cz, float dx, float dy, float dz,
                                float nx, float ny, float nz) {
            emitVertex(v, ax, ay, az, nx, ny, nz, 0f, 0f, 0f, 0f, 0f);
            emitVertex(v, bx, by, bz, nx, ny, nz, 0f, 0f, 0f, 0f, 0f);
            emitVertex(v, cx, cy, cz, nx, ny, nz, 0f, 0f, 0f, 0f, 0f);
            emitVertex(v, dx, dy, dz, nx, ny, nz, 0f, 0f, 0f, 0f, 0f);
            idx.add(base); idx.add(base + 2); idx.add(base + 1);
            idx.add(base); idx.add(base + 3); idx.add(base + 2);
            return base + 4;
        }

        private static int box(List<Float> v, List<Integer> idx, int base,
                               float x0, float x1, float y0, float y1, float z0, float z1) {
            base = quad(v, idx, base, x1,y0,z1, x1,y1,z1, x1,y1,z0, x1,y0,z0,  1f,0f,0f);
            base = quad(v, idx, base, x0,y0,z0, x0,y1,z0, x0,y1,z1, x0,y0,z1, -1f,0f,0f);
            base = quad(v, idx, base, x0,y1,z1, x1,y1,z1, x1,y1,z0, x0,y1,z0,  0f,1f,0f);
            base = quad(v, idx, base, x0,y0,z0, x1,y0,z0, x1,y0,z1, x0,y0,z1,  0f,-1f,0f);
            base = quad(v, idx, base, x0,y0,z1, x1,y0,z1, x1,y1,z1, x0,y1,z1,  0f,0f,1f);
            base = quad(v, idx, base, x0,y0,z0, x0,y1,z0, x1,y1,z0, x1,y0,z0,  0f,0f,-1f);
            return base;
        }

        /** Cone along +X: apex at tipX, base ring at baseX with the given radius. Returns the new base index. */
        private static int cone(List<Float> v, List<Integer> idx, int base, int segments,
                                float baseX, float radius, float tipX) {
            for (int i = 0; i < segments; i++) {
                float a0 = (float) i / segments * 2f * (float) Math.PI;
                float a1 = (float) (i + 1) / segments * 2f * (float) Math.PI;
                float y0 = (float) Math.cos(a0) * radius, z0 = (float) Math.sin(a0) * radius;
                float y1 = (float) Math.cos(a1) * radius, z1 = (float) Math.sin(a1) * radius;
                emitVertex(v, tipX, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
                emitVertex(v, baseX, y0, z0, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
                emitVertex(v, baseX, y1, z1, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
                idx.add(base); idx.add(base + 1); idx.add(base + 2);
                base += 3;
            }
            return base;
        }

        /** Flat annulus in the XY plane. Returns the new base index. */
        private static int annulus(List<Float> v, List<Integer> idx, int base, int segments,
                                   float rInner, float rOuter) {
            for (int i = 0; i < segments; i++) {
                float a0 = (float) i / segments * 2f * (float) Math.PI;
                float a1 = (float) (i + 1) / segments * 2f * (float) Math.PI;
                float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
                emitVertex(v, c0 * rInner, s0 * rInner, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f);
                emitVertex(v, c0 * rOuter, s0 * rOuter, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f);
                emitVertex(v, c1 * rInner, s1 * rInner, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f);
                emitVertex(v, c1 * rOuter, s1 * rOuter, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f);
                idx.add(base);     idx.add(base + 1); idx.add(base + 2);
                idx.add(base + 1); idx.add(base + 3); idx.add(base + 2);
                base += 4;
            }
            return base;
        }
    }

    public static final class BakeStageMeshes {
        private BakeStageMeshes() {}

        /** Procedural disc on the XZ plane (Y=0), facing up. The radius is passed in
         *  so the plate can be scaled to the source actor's bounds. Cached per radius
         *  (quantised to 0.01 steps to avoid degenerate caches). */
        public static Mesh.MeshData plate(float radius) {
            int key = Math.round(radius * 100f);
            Mesh.MeshData cached = plateCache.get(key);
            if (cached != null) return cached;
            Mesh.MeshData data = buildPlate(radius);
            plateCache.put(key, data);
            return data;
        }
        private static final java.util.Map<Integer, Mesh.MeshData> plateCache = new java.util.HashMap<>();

        /** Wireframe hemisphere dome (Y≥0 half-sphere). Latitude rings at
         *  15°, 30°, 45°, 60°, 75° and longitude lines every 60°.
         *  Topology is triangle-list (the BakeStagePipeline sets LINE_LIST
         *  via VkPipelineInputAssemblyStateCreateInfo). Cached per radius. */
        public static Mesh.MeshData domeWireframe(float radius) {
            int key = Math.round(radius * 100f);
            Mesh.MeshData cached = domeCache.get(key);
            if (cached != null) return cached;
            Mesh.MeshData data = buildDomeWireframe(radius);
            domeCache.put(key, data);
            return data;
        }
        private static final java.util.Map<Integer, Mesh.MeshData> domeCache = new java.util.HashMap<>();

        // ---- builders --------------------------------------------------------

        private static Mesh.MeshData buildPlate(float radius) {
            List<Float> v = new ArrayList<>();
            List<Integer> idx = new ArrayList<>();
            int segments = 48;
            int base = 0;

            // center vertex
            GizmoMeshes.emitVertex(v, 0f, 0f, 0f, 0f, 1f, 0f, 0.5f, 0.5f, 1f, 0f, 0f);
            base++;
            // ring vertices
            for (int i = 0; i <= segments; i++) {
                float a = (float) i / segments * 2f * (float) Math.PI;
                float x = (float) Math.cos(a) * radius;
                float z = (float) Math.sin(a) * radius;
                float u = 0.5f + (float) Math.cos(a) * 0.5f;
                float uv = 0.5f + (float) Math.sin(a) * 0.5f;
                GizmoMeshes.emitVertex(v, x, 0f, z, 0f, 1f, 0f, u, uv, 1f, 0f, 0f);
            }
            // fan indices (CCW from +Y)
            for (int i = 0; i < segments; i++) {
                idx.add(0);
                idx.add(i + 1);
                idx.add(i + 2);
            }

            return GizmoMeshes.toData(v, idx);
        }

        private static Mesh.MeshData buildDomeWireframe(float radius) {
            List<Float> v = new ArrayList<>();
            List<Integer> idx = new ArrayList<>();
            int base = 0;

            // latitude rings at phi = 15, 30, 45, 60, 75 degrees from the pole
            float[] phiDegs = {10f, 20f, 30f, 40f, 50f, 60f, 70f, 80f};
            int lonSegments = 36;

            for (float phiDeg : phiDegs) {
                float phi = (float) Math.toRadians(phiDeg);
                float ringR = radius * (float) Math.sin(phi);
                float ringY = radius * (float) Math.cos(phi);

                for (int i = 0; i <= lonSegments; i++) {
                    float a = (float) i / lonSegments * 2f * (float) Math.PI;
                    float x = ringR * (float) Math.cos(a);
                    float z = ringR * (float) Math.sin(a);
                    float nx = x / radius, ny = ringY / radius, nz = z / radius;
                    GizmoMeshes.emitVertex(v, x, ringY, z, nx, ny, nz, 0f, 0f, 0f, 0f, 0f);
                }
                // close the ring: indices for line segments (pairs)
                int ringBase = base;
                for (int i = 0; i < lonSegments; i++) {
                    idx.add(ringBase + i);
                    idx.add(ringBase + i + 1);
                }
                base += lonSegments + 1;
            }

            // longitude arcs (meridians): one every 60 degrees
            int meridianCount = 10;
            for (int m = 0; m < meridianCount; m++) {
                float a = (float) m / meridianCount * 2f * (float) Math.PI;
                float cosA = (float) Math.cos(a);
                float sinA = (float) Math.sin(a);

                int meridianBase = base;
                // pole vertex
                GizmoMeshes.emitVertex(v, 0f, radius, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f);
                base++;

                // vertices along the meridian from pole down to the lowest ring
                for (float phiDeg : phiDegs) {
                    float phi = (float) Math.toRadians(phiDeg);
                    float ringR = radius * (float) Math.sin(phi);
                    float ringY = radius * (float) Math.cos(phi);
                    float x = ringR * cosA;
                    float z = ringR * sinA;
                    float nx = x / radius, ny = ringY / radius, nz = z / radius;
                    GizmoMeshes.emitVertex(v, x, ringY, z, nx, ny, nz, 0f, 0f, 0f, 0f, 0f);
                    base++;
                }
                // line segments along the meridian
                for (int i = 0; i < phiDegs.length; i++) {
                    idx.add(meridianBase + i);
                    idx.add(meridianBase + i + 1);
                }
            }

            return GizmoMeshes.toData(v, idx);
        }
    }

    // CLOSING ---------------------------------------------------------------------------------------------------------

    @Override
    public void close() {
        vertexBuffer.close();
        indexBuffer.close();
        for (LodLevel lod : lods) {
            if (lod != null) {
                lod.vertexBuffer().close();
                lod.indexBuffer().close();
            }
        }    }
}
