package cryotheatre.core;

import cryotheatre.audience.Wardrobe;
import cryotheatre.main.Iteration;
import cryotheatre.vulkan.GpuTexture;
import cryotheatre.vulkan.Texture;
import cryotheatre.vulkan.VulkanContext;
import org.lwjgl.PointerBuffer;
import org.lwjgl.assimp.*;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.Shaderc;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.IntSupplier;

import static org.lwjgl.assimp.Assimp.*;
import static org.lwjgl.stb.STBImage.*;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;

public class Loader implements AutoCloseable {

    // CLASSES ---------------------------------------------------------------------------------------------------------

    private final Iteration engine;
    public final Scene scene;

    // VARIABLES -------------------------------------------------------------------------------------------------------

    final Texture defaultTexture;
    final Texture defaultRoughnessTexture;
    final Texture defaultMetallicTexture;
    final Texture defaultNormalTexture;
    public final List<GpuTexture> textures;
    public final List<Mesh> meshes;
    private final Map<String, Texture> textureCache = new HashMap<>();
    private static final String[] DISK_IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".dds", ".tga", ".bmp", ".webp"};
    public final Queue<Runnable> loadQueue = new ConcurrentLinkedQueue<>();

    public int trisBatchSize = 10_000;

    public final Map<String, List<String>> materialNamesByActor = new HashMap<>();

    // INIT ------------------------------------------------------------------------------------------------------------

    public Loader(Iteration engine, VulkanContext vulkan) {
        this.engine = engine;
        scene = new Scene();

        defaultTexture = new Texture(engine.vulkan, "/Untitled.png");
        byte[] whitePixel = { (byte)255, (byte)255, (byte)255, (byte)255 };
        byte[] blackPixel = { 0, 0, 0, (byte)255 };
        byte[] flatNormalPixel = { (byte)128, (byte)128, (byte)255, (byte)255 };
        defaultRoughnessTexture = new Texture(engine.vulkan, 1, 1, whitePixel);
        defaultMetallicTexture = new Texture(engine.vulkan, 1, 1, blackPixel);
        defaultNormalTexture = new Texture(engine.vulkan, 1, 1, flatNormalPixel);

        this.textures = new ArrayList<>();
        this.meshes = new ArrayList<>();
    }

    // CALLER METHODS --------------------------------------------------------------------------------------------------

    public void loadActor(Path actorPath, Transform transform) {
        loadActor(actorPath, transform, true, true);
    }
    public void loadActor(Path actorPath, Transform transform, boolean noCulling, boolean shadowCaster) {
        loadActor(actorPath, transform, noCulling, shadowCaster, scene);
    }
    public void loadActor(Path actorPath, Transform transform, boolean noCulling, boolean shadowCaster, Scene targetScene) {
        loadActor(actorPath, transform, noCulling, shadowCaster, targetScene, null, -1, false);
    }
    public Wardrobe.Actor loadActor(Path objPath, Transform transform, boolean doubleSided, boolean shadowCaster,
                                    Scene targetScene, IntSupplier generationSupplier, int generation, boolean preTransformVertices) {
        return loadActor(objPath, transform, doubleSided, shadowCaster, targetScene, generationSupplier, generation, preTransformVertices, null, null);
    }
    public Wardrobe.Actor loadActor(Path objPath, Transform transform, boolean doubleSided, boolean shadowCaster,
                                    Scene targetScene, IntSupplier generationSupplier, int generation, boolean preTransformVertices,
                                    String calloutKey, java.util.function.Consumer<Wardrobe.Actor> onLoadComplete) {
        return loadActor(objPath, transform, doubleSided, shadowCaster, targetScene, generationSupplier, generation,
                preTransformVertices, calloutKey, onLoadComplete, null, null);
    }
    public Wardrobe.Actor loadActor(Path objPath, Transform transform, boolean doubleSided, boolean shadowCaster,
                                    Scene targetScene, IntSupplier generationSupplier, int generation, boolean preTransformVertices,
                                    String calloutKey, java.util.function.Consumer<Wardrobe.Actor> onLoadComplete,
                                    String existingShortId, String existingUuid) {
        return loadActor(objPath, transform, doubleSided, shadowCaster, targetScene, generationSupplier, generation,
                preTransformVertices, calloutKey, onLoadComplete, existingShortId, existingUuid, false);
    }
    /**
     * Loads a model's GPU resources WITHOUT registering it into a scene. The meshes are marked
     * offline so {@link cryotheatre.core.Renderer#syncRenderables()} skips them for world rendering.
     * The actor is intended to be previewed (editor thumbnails / property flyout) and later moved
     * into the live scene via the catalog fast-path spawn.
     */
    public Wardrobe.Actor loadActorOffline(Path objPath, Transform transform,
                                           String existingShortId, String existingUuid,
                                           java.util.function.Consumer<Wardrobe.Actor> onLoadComplete) {
        return loadActor(objPath, transform, false, true, null, null, -1, false,
                null, a -> {
                    for (Wardrobe.Actor.Part part : a.parts()) part.mesh().markOffline();
                    if (onLoadComplete != null) onLoadComplete.accept(a);
                },
                existingShortId, existingUuid, true);
    }
    public Wardrobe.Actor loadActor(Path objPath, Transform transform, boolean doubleSided, boolean shadowCaster,
                                    Scene targetScene, IntSupplier generationSupplier, int generation, boolean preTransformVertices,
                                    String calloutKey, java.util.function.Consumer<Wardrobe.Actor> onLoadComplete,
                                    String existingShortId, String existingUuid, boolean suppressSceneRegistration) {
        String modelName = objPath.getFileName().toString();
        String actorName = modelName.contains(".")
                ? modelName.substring(0, modelName.lastIndexOf('.'))
                : modelName;

        Wardrobe.Actor actor = (existingShortId != null && existingUuid != null)
                ? new Wardrobe.Actor(actorName, transform, existingShortId, existingUuid)
                : new Wardrobe.Actor(actorName, transform);
        actor.setSourcePath(objPath.toString());
        // Where the model lives on disk. Material textures are resolved relative to this
        // directory (walking up), so zip-imported per-asset folders need no classpath layout.
        final Path sourceDir = objPath.toAbsolutePath().getParent();
        if (targetScene != null && !suppressSceneRegistration) targetScene.add(actor);

        Thread.ofVirtual().start(() -> {
            try {
                String resolvedCalloutKey = calloutKey != null ? calloutKey : actorName;

                int importFlags = aiProcess_Triangulate
                        | aiProcess_JoinIdenticalVertices
                        | aiProcess_GenSmoothNormals
                        | aiProcess_CalcTangentSpace;
                if (preTransformVertices) importFlags |= aiProcess_PreTransformVertices;

                AIScene scene = aiImportFile(objPath.toString(), importFlags);
                if (scene == null) throw new IllegalStateException("Failed to load model: " + objPath);

                try {
                    PointerBuffer meshes = scene.mMeshes();
                    if (meshes == null) throw new IllegalStateException("Model has no meshes: " + objPath);

                    // This model style (glTF/Blender) can have hundreds of meshes sharing the same
                    // few embedded images. Extract each image's bytes ONCE per import and reuse the
                    // same byte[] across all meshes — otherwise the import thread allocates one
                    // fresh copy per mesh and the queued lambdas pin them all in the heap.
                    java.util.Map<String, byte[]> embeddedBytesCache = new java.util.HashMap<>();
                    // Decode each embedded image to a Texture ONCE per import and share it across
                    // every mesh that references it, instead of a fresh Texture per mesh.
                    java.util.Map<String, Texture> embeddedTextureCache = new java.util.HashMap<>();

                    java.util.Map<String, org.joml.Vector3f> materialAnchors = new java.util.LinkedHashMap<>();

                    for (int i = 0; i < scene.mNumMeshes(); i++) {
                        AIMesh mesh = AIMesh.create(meshes.get(i));
                        AIMaterial material = readMaterial(scene, mesh);
                        dumpMaterialProperties(material, mesh.mMaterialIndex());
                        TransparencyMode isTransparent = isTransparentMaterial(mesh, scene);
                        String diffuse = readFirstMaterialTexture(material, aiTextureType_BASE_COLOR);
                        if (diffuse == null) {
                            diffuse = readMaterialTexture(material, aiTextureType_DIFFUSE);
                        }
                        String alpha    = readMaterialTexture(material, aiTextureType_OPACITY);
                        String normal   = readFirstMaterialTexture(material,
                                aiTextureType_NORMALS,
                                aiTextureType_NORMAL_CAMERA,
                                aiTextureType_HEIGHT,
                                aiTextureType_DISPLACEMENT);
                        String roughnessTex = readFirstMaterialTexture(material,
                                aiTextureType_DIFFUSE_ROUGHNESS,  // glTF-style standalone roughness map
                                aiTextureType_UNKNOWN,             // fallback slot some Assimp/exporter combos use
                                aiTextureType_SHININESS);          // map_Ns legacy fallback

                        String metallicTex = readFirstMaterialTexture(material,
                                aiTextureType_METALNESS,          // glTF-style standalone metallic map
                                aiTextureType_UNKNOWN);

                        String realMaterialName = readMaterialName(material);
                        String materialKey = realMaterialName != null ? realMaterialName
                                : (diffuse != null ? diffuse : ("material_" + i));

                        Float realRoughness = readMaterialFloat(material, AI_MATKEY_ROUGHNESS_FACTOR, 0, 0);
                        Float realMetallic  = readMaterialFloat(material, AI_MATKEY_METALLIC_FACTOR, 0, 0);
                        float materialRoughness = realRoughness != null ? realRoughness : 0.8f;
                        float materialMetallic  = realMetallic != null ? realMetallic : 0.0f;

                        float[] ke = readMaterialColor(material, AI_MATKEY_COLOR_EMISSIVE, 0, 0);
                        boolean isEmissive = ke != null && (ke[0] + ke[1] + ke[2]) > 0.01f;
                        float keR = isEmissive ? ke[0] : 0f;
                        float keG = isEmissive ? ke[1] : 0f;
                        float keB = isEmissive ? ke[2] : 0f;

                        // Extract embedded textures ONCE per mesh and share across all its batches —
                        // extracting per-batch duplicated every embedded texture into N fresh byte[]s
                        // held by the lambdas, which blew up the heap on multi-batch models.
                        final byte[] embeddedDiffuse  = (diffuse != null && diffuse.startsWith("*")) ? extractEmbedded(diffuse, scene, embeddedBytesCache) : null;
                        final byte[] embeddedNormal   = (normal != null && normal.startsWith("*")) ? extractEmbedded(normal, scene, embeddedBytesCache) : null;
                        final byte[] embeddedRoughness = (roughnessTex != null && roughnessTex.startsWith("*")) ? extractEmbedded(roughnessTex, scene, embeddedBytesCache) : null;
                        final byte[] embeddedMetallic  = (metallicTex != null && metallicTex.startsWith("*")) ? extractEmbedded(metallicTex, scene, embeddedBytesCache) : null;

                        final String d = diffuse, a = alpha, n = normal;
                        final String rtex = roughnessTex;
                        final String mtex = metallicTex;
                        final String capturedMaterialKey = materialKey;

                        // Stream batches through readMeshBatched so only ONE batch's arrays are live
                        // at a time — materializing every batch of a huge mesh at once exhausted the heap.
                        org.joml.Vector3f localAnchor = readMeshBatched(mesh, trisBatchSize, (anchor, batch) -> {
                            final Mesh.MeshData capturedBatch = batch;
                            final org.joml.Vector3f capturedAnchor = anchor;
                            loadQueue.add(() -> {
                                if (generationSupplier != null && generationSupplier.getAsInt() != generation) return;

                                Texture texture = loadTextureOrDefault(embeddedDiffuse, d, a, defaultTexture, sourceDir, embeddedTextureCache);

                                Texture normalTex = loadTextureOrDefault(embeddedNormal, n, null, defaultNormalTexture, sourceDir, embeddedTextureCache);

                                Texture roughnessTex2;
                                roughnessTex2 = loadTextureOrDefault(embeddedRoughness, rtex, null, defaultRoughnessTexture, sourceDir, embeddedTextureCache);

                                Texture metallicTex2;
                                metallicTex2 = loadTextureOrDefault(embeddedMetallic, mtex, null, defaultMetallicTexture, sourceDir, embeddedTextureCache);

                                Mesh meshed = buildNewMesh(capturedBatch, actor, isTransparent, texture, normalTex, roughnessTex2, metallicTex2, materialRoughness, materialMetallic);
                                actor.addPart(meshed, texture, normalTex, roughnessTex2, metallicTex2, doubleSided, false, shadowCaster,
                                        isEmissive, keR, keG, keB, capturedMaterialKey, capturedAnchor);
                            });

                            try {
                                Thread.sleep(100);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        });
                        materialAnchors.putIfAbsent(materialKey, localAnchor);
                    }

                    loadQueue.add(() -> {
                        if (generationSupplier != null && generationSupplier.getAsInt() != generation) return;
                        materialNamesByActor.put(resolvedCalloutKey, new ArrayList<>(materialAnchors.keySet()));
                        if (onLoadComplete != null) onLoadComplete.accept(actor);
                    });

                } finally {
                    aiReleaseImport(scene);
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        });

        return actor;
    }
    private static String readMaterialName(AIMaterial material) {
        if (material == null) return null;
        try (MemoryStack stack = stackPush()) {
            AIString name = AIString.calloc(stack);
            int result = aiGetMaterialString(material, AI_MATKEY_NAME, 0, 0, name);
            if (result != aiReturn_SUCCESS) return null;
            String value = name.dataString();
            return (value == null || value.isBlank() || value.equals("*0")) ? null : value;
        }
    }
    public Mesh buildNewMesh(Mesh.MeshData data, Wardrobe.Actor actor, TransparencyMode transparent,
                             GpuTexture texture, GpuTexture normalMap, GpuTexture roughnessMap, GpuTexture metallicMap,
                             float roughness, float metallic) {
        Mesh actorMesh = new Mesh(engine.vulkan, data, actor.transform(), transparent, texture, normalMap, roughnessMap, metallicMap, roughness, metallic, true);
        actorMesh.setActor(actor);
        meshes.add(actorMesh);
        return actorMesh;
    }
    private Texture loadTextureOrDefault(byte[] embeddedBytes, String textureRef, String alphaRef, Texture fallback, Path sourceDir,
                                         java.util.Map<String, Texture> embeddedTextureCache) {
        if (embeddedBytes == null && textureRef == null) return fallback;
        try {
            Texture texture;
            if (embeddedBytes != null) {
                // One decode per unique embedded image, shared by every mesh referencing it.
                texture = embeddedTextureCache.get(textureRef);
                if (texture == null) {
                    texture = new Texture(engine.vulkan, embeddedBytes, textureRef);
                    embeddedTextureCache.put(textureRef, texture);
                    textures.add(texture);
                }
            } else {
                texture = cachedTexture(textureRef, alphaRef, sourceDir);
            }
            return texture;
        } catch (RuntimeException e) {
            System.out.println("Texture load failed, using fallback for " + textureRef + ": " + e.getMessage());
            return fallback;
        }
    }
    private static TransparencyMode isTransparentMaterial(AIMesh aiMesh, AIScene aiScene) {
        int materialIndex = aiMesh.mMaterialIndex();
        if (materialIndex < 0 || materialIndex >= aiScene.mNumMaterials()) return TransparencyMode.OPAQUE;

        AIMaterial material = AIMaterial.create(aiScene.mMaterials().get(materialIndex));

        try (MemoryStack stack = stackPush()) {
            AIString alphaMode = AIString.calloc(stack);
            if (aiGetMaterialString(material, AI_MATKEY_GLTF_ALPHAMODE, 0, 0, alphaMode) == aiReturn_SUCCESS) {
                TransparencyMode fromAlphaMode = switch (alphaMode.dataString()) {
                    case "BLEND" -> TransparencyMode.BLEND;
                    case "MASK"  -> TransparencyMode.MASK;
                    default      -> null;
                };
                if (fromAlphaMode != null) return fromAlphaMode;
            }

            FloatBuffer opacity = stack.floats(1.0f);
            if (aiGetMaterialFloatArray(material, AI_MATKEY_OPACITY, 0, 0, opacity, null) == aiReturn_SUCCESS) {
                if (opacity.get(0) < 0.99f) return TransparencyMode.BLEND;
            }

            FloatBuffer transFactor = stack.floats(0.0f);
            if (aiGetMaterialFloatArray(material, AI_MATKEY_TRANSPARENCYFACTOR, 0, 0, transFactor, null) == aiReturn_SUCCESS) {
                if (transFactor.get(0) > 0.01f) return TransparencyMode.BLEND;
            }

            IntBuffer blendMode = stack.ints(0);
            if (aiGetMaterialIntegerArray(material, AI_MATKEY_BLEND_FUNC, 0, 0, blendMode, null) == aiReturn_SUCCESS) {
                if (blendMode.get(0) != aiBlendMode_Default) return TransparencyMode.BLEND;
            }

            FloatBuffer transmission = stack.floats(0.0f);
            if (aiGetMaterialFloatArray(material, AI_MATKEY_TRANSMISSION_FACTOR, 0, 0, transmission, null) == aiReturn_SUCCESS) {
                if (transmission.get(0) > 0.01f) return TransparencyMode.BLEND;
            }
        }
        return TransparencyMode.OPAQUE;
    }
    private static void dumpMaterialProperties(AIMaterial material, int materialIndex) {
        if (material == null) return;
        int count = material.mNumProperties();
        for (int i = 0; i < count; i++) {
            AIMaterialProperty prop = AIMaterialProperty.create(material.mProperties().get(i));
            String key = prop.mKey().dataString();
            String lower = key.toLowerCase();
        }
    }
    private static org.joml.Vector3f readMeshBatched(AIMesh mesh, int batchSizeTris,
                                                     java.util.function.BiConsumer<org.joml.Vector3f, Mesh.MeshData> onBatch) {
        int totalFaces = mesh.mNumFaces();
        AIFace.Buffer faces      = mesh.mFaces();
        AIVector3D.Buffer positions  = mesh.mVertices();
        AIVector3D.Buffer normals    = mesh.mNormals();
        AIVector3D.Buffer texCoords  = mesh.mTextureCoords(0);
        AIVector3D.Buffer tangents   = mesh.mTangents();

        int stride = Mesh.MeshData.STRIDE;

        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        int vertexCount = mesh.mNumVertices();
        for (int i = 0; i < vertexCount; i++) {
            AIVector3D p = positions.get(i);
            minX = Math.min(minX, p.x()); minY = Math.min(minY, p.y()); minZ = Math.min(minZ, p.z());
            maxX = Math.max(maxX, p.x()); maxY = Math.max(maxY, p.y()); maxZ = Math.max(maxZ, p.z());
        }
        org.joml.Vector3f center = new org.joml.Vector3f(
                (minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f);

        org.joml.Vector3f localAnchor = new org.joml.Vector3f();
        if (totalFaces > 0) {
            int firstVi = faces.get(0).mIndices().get(0);
            AIVector3D fp = positions.get(firstVi);
            localAnchor.set(fp.x() - center.x, fp.y() - center.y, fp.z() - center.z);
        }

        // Allocated once for the whole mesh, reset per batch via a stamp (no per-batch clearing).
        int[] srcToNew = new int[vertexCount];
        int[] seenStamp = new int[vertexCount];
        int stamp = 1;

        for (int batchStart = 0; batchStart < totalFaces; batchStart += batchSizeTris) {
            int batchEnd = Math.min(batchStart + batchSizeTris, totalFaces);
            int batchFaceCount = batchEnd - batchStart;

            // Primitive arrays — boxed List<Float>/List<Integer> cost ~5-10x the memory of
            // a float[]/int[] and were a major contributor to heap exhaustion on large meshes.
            float[] vertexData = new float[Math.min(batchFaceCount * 3, vertexCount) * stride];
            int[] indexData = new int[batchFaceCount * 3];
            int vertexCursor = 0;
            int indexCursor = 0;

            for (int i = 0; i < batchFaceCount; i++) {
                AIFace face = faces.get(batchStart + i);
                if (face.mNumIndices() != 3)
                    throw new IllegalStateException("Non-triangle face after triangulation.");
                IntBuffer fi = face.mIndices();

                for (int corner = 0; corner < 3; corner++) {
                    int srcIndex = fi.get(corner);
                    if (seenStamp[srcIndex] == stamp) {
                        indexData[indexCursor++] = srcToNew[srcIndex];
                    } else {
                        seenStamp[srcIndex] = stamp;
                        int newIndex = vertexCursor / stride;
                        srcToNew[srcIndex] = newIndex;
                        writeVertex(vertexData, vertexCursor, srcIndex, positions, normals, texCoords, tangents);
                        vertexCursor += stride;
                        indexData[indexCursor++] = newIndex;
                    }
                }
            }

            float[] vertices = new float[vertexCursor];
            System.arraycopy(vertexData, 0, vertices, 0, vertexCursor);
            int[] indices = indexCursor == indexData.length ? indexData : java.util.Arrays.copyOf(indexData, indexCursor);

            onBatch.accept(localAnchor, new Mesh.MeshData(vertices, indices));
            stamp++;
        }

        return localAnchor;
    }
    private static void writeVertex(float[] vertexData, int cursor, int vi, AIVector3D.Buffer positions, AIVector3D.Buffer normals,
                                    AIVector3D.Buffer texCoords, AIVector3D.Buffer tangents) {
        AIVector3D pos = positions.get(vi);
        vertexData[cursor++] = pos.x(); vertexData[cursor++] = pos.y(); vertexData[cursor++] = pos.z();

        if (normals != null) {
            AIVector3D n = normals.get(vi);
            vertexData[cursor++] = n.x(); vertexData[cursor++] = n.y(); vertexData[cursor++] = n.z();
        } else {
            vertexData[cursor++] = 0f; vertexData[cursor++] = 1f; vertexData[cursor++] = 0f;
        }

        if (texCoords != null) {
            AIVector3D uv = texCoords.get(vi);
            vertexData[cursor++] = uv.x(); vertexData[cursor++] = 1.0f - uv.y();
        } else {
            vertexData[cursor++] = 0f; vertexData[cursor++] = 0f;
        }

        if (tangents != null) {
            AIVector3D tan = tangents.get(vi);
            vertexData[cursor++] = tan.x(); vertexData[cursor++] = tan.y(); vertexData[cursor++] = tan.z();
        } else {
            vertexData[cursor++] = 1f; vertexData[cursor++] = 0f; vertexData[cursor++] = 0f;
        }
    }
    private Texture cachedTexture(String diffuseRef, String alphaRef, Path sourceDir) {
        if (diffuseRef.startsWith("*")) {
            // Embedded textures are extracted to bytes by the caller and reach here through the
            // embedded-bytes path — this is a defensive fallback for refs that slipped through.
            return defaultTexture;
        }

        // 1. Disk first: resolve the ref relative to the model's folder, walking up the load tree.
        //    Zip-imported per-asset folders keep their sibling textures off the classpath, so a
        //    material texture like "textures/albedo.png" has to be found next to the model file.
        Path diskDiffuse = resolveTextureOnDisk(diffuseRef, sourceDir);
        if (diskDiffuse != null) {
            String key = "disk|" + diskDiffuse.toAbsolutePath() + "|" + (alphaRef == null ? "" : alphaRef);
            Texture cached = textureCache.get(key);
            if (cached != null) return cached;
            try {
                byte[] diffuseBytes = Files.readAllBytes(diskDiffuse);
                Texture texture = new Texture(engine.vulkan, diffuseBytes, diskDiffuse.toString());
                textureCache.put(key, texture);
                textures.add(texture);
                return texture;
            } catch (IOException e) {
                throw new RuntimeException("Failed to read texture from disk: " + diskDiffuse, e);
            }
        }

        // 2. Classpath fallback for the engine's built-in / legacy texture set.
        String classpathPath = ResourcePaths.materialTexture(diffuseRef);
        String key = "cp|" + classpathPath + "|" + (alphaRef == null ? "" : alphaRef);
        Texture cached = textureCache.get(key);
        if (cached != null) return cached;
        Texture texture = alphaRef == null
                ? new Texture(engine.vulkan, classpathPath)
                : new Texture(engine.vulkan, classpathPath, ResourcePaths.materialTexture(alphaRef));
        textureCache.put(key, texture);
        textures.add(texture);
        return texture;
    }

    /**
     * Finds a texture referenced by a model's material on disk, relative to the model's folder.
     * Tries the ref verbatim at each ancestor of the model's folder, then the ref's basename
     * (with and without image extensions). Returns null if nothing exists on disk.
     */
    private static Path resolveTextureOnDisk(String textureRef, Path sourceDir) {
        if (sourceDir == null || textureRef == null) return null;
        String normalized = textureRef.replace('\\', '/').trim();
        if (normalized.startsWith("/")) normalized = normalized.substring(1);
        if (normalized.isEmpty() || normalized.equals(".")) return null;

        String fileName = normalized.contains("/")
                ? normalized.substring(normalized.lastIndexOf('/') + 1) : normalized;
        String fileNameNoExt = fileName.contains(".")
                ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;

        Path dir = sourceDir.toAbsolutePath();
        while (dir != null) {
            Path direct = dir.resolve(normalized);
            if (Files.isRegularFile(direct)) return direct;

            Path exact = dir.resolve(fileName);
            if (Files.isRegularFile(exact)) return exact;

            for (String ext : DISK_IMAGE_EXTENSIONS) {
                Path withExt = dir.resolve(fileNameNoExt + ext);
                if (Files.isRegularFile(withExt)) return withExt;
            }
            dir = dir.getParent();
        }
        return null;
    }
    private static float[] readMaterialColor(AIMaterial material, String key, int type, int idx) {
        if (material == null) return null;
        try (MemoryStack stack = stackPush()) {
            AIColor4D color = AIColor4D.calloc(stack);
            int result = aiGetMaterialColor(material, key, type, idx, color);
            if (result == aiReturn_SUCCESS) {
                return new float[]{color.r(), color.g(), color.b(), color.a()};
            }
        }
        return null;
    }
    private byte[] extractEmbedded(String path, AIScene scene, java.util.Map<String, byte[]> cache) {
        byte[] cached = cache.get(path);
        if (cached != null) return cached;

        int index = Integer.parseInt(path.substring(1));

        AITexture tex = AITexture.create(scene.mTextures().get(index));

        ByteBuffer compressed = tex.pcDataCompressed().duplicate();

        byte[] bytes = new byte[compressed.remaining()];
        compressed.get(bytes);

        cache.put(path, bytes);
        return bytes;
    }
    public static float[] loadHdrPixels(String path, int[] outWidth, int[] outHeight) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer w = stack.mallocInt(1);
            IntBuffer h = stack.mallocInt(1);
            IntBuffer channels = stack.mallocInt(1);

            ByteBuffer fileData = ioResourceToByteBuffer(path); // read raw file bytes

            FloatBuffer pixels = stbi_loadf_from_memory(fileData, w, h, channels, 4);
            memFree(fileData);
            if (pixels == null) {
                throw new RuntimeException("Failed to load HDR: " + path + " - " + stbi_failure_reason());
            }

            outWidth[0] = w.get(0);
            outHeight[0] = h.get(0);

            float[] result = new float[pixels.remaining()];
            pixels.get(result);
            org.lwjgl.system.MemoryUtil.memFree(pixels);  // NOT stbi_image_free â€” causes heap corruption for stbi_loadf_from_memory buffers on this LWJGL version
            return result;
        }
    }
    private static ByteBuffer ioResourceToByteBuffer(String path) {
        try {
            java.nio.file.Path filePath = java.nio.file.Path.of(path);
            byte[] bytes;
            if (java.nio.file.Files.exists(filePath)) {
                bytes = java.nio.file.Files.readAllBytes(filePath);
            } else {
                try (InputStream is = Loader.class.getResourceAsStream(path)) {
                    if (is == null) throw new IllegalStateException("HDR resource not found: " + path);
                    bytes = is.readAllBytes();
                }
            }
            ByteBuffer buffer = memAlloc(bytes.length);
            buffer.put(bytes).flip();
            return buffer;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read HDR file: " + path, e);
        }
    }
    private static AIMaterial readMaterial(AIScene scene, AIMesh mesh) {
        PointerBuffer materials = scene.mMaterials();
        if (materials == null || mesh.mMaterialIndex() < 0 || mesh.mMaterialIndex() >= scene.mNumMaterials())
            return null;
        return AIMaterial.create(materials.get(mesh.mMaterialIndex()));
    }
    private static String readMaterialTexture(AIMaterial material, int textureType) {
        if (material == null) return null;
        try (AIString texturePath = AIString.calloc()) {
            int result = aiGetMaterialTexture(material, textureType, 0, texturePath,
                    (IntBuffer) null, null, null, null, null, null);
            if (result != aiReturn_SUCCESS || texturePath.length() == 0) return null;
            // Raw ref straight from the file — no classpath resolution here. Actual resolution
            // (disk first, then classpath) happens in cachedTexture(), which knows the model's folder.
            return texturePath.dataString();
        }
    }
    private static String readFirstMaterialTexture(AIMaterial material, int... textureTypes) {
        if (material == null) return null;
        for (int textureType : textureTypes) {
            String path = readMaterialTexture(material, textureType);
            if (path != null) {
                return path;
            }
        }
        return null;
    }
    private static Float readMaterialFloat(AIMaterial material, String key, int type, int idx) {
        if (material == null) return null;
        try (MemoryStack stack = stackPush()) {
            FloatBuffer out = stack.mallocFloat(1);
            IntBuffer count = stack.ints(1);
            int result = aiGetMaterialFloatArray(material, key, type, idx, out, count);
            if (result == aiReturn_SUCCESS && count.get(0) > 0) {
                return out.get(0);
            }
        }
        return null;
    }
    private static byte[] compileShader(String shaderCode, int shaderType) {
        long compiler = 0;
        long options = 0;
        byte[] compiledShader;

        try {
            compiler = Shaderc.shaderc_compiler_initialize();
            options = Shaderc.shaderc_compile_options_initialize();

            Shaderc.shaderc_compile_options_set_target_env(options,
                    Shaderc.shaderc_target_env_vulkan,
                    Shaderc.shaderc_env_version_vulkan_1_2);

            if (Boolean.parseBoolean(new Properties().getOrDefault("debugShaders", false).toString())) {
                Shaderc.shaderc_compile_options_set_generate_debug_info(options);
                Shaderc.shaderc_compile_options_set_optimization_level(options, 0);
                Shaderc.shaderc_compile_options_set_source_language(options, Shaderc.shaderc_source_language_glsl);
            }

            long result = Shaderc.shaderc_compile_into_spv(
                    compiler, shaderCode, shaderType, "shader.glsl", "main", options
            );

            if (Shaderc.shaderc_result_get_compilation_status(result) != Shaderc.shaderc_compilation_status_success) {
                throw new RuntimeException("Shader compilation failed: " + Shaderc.shaderc_result_get_error_message(result));
            }

            ByteBuffer buffer = Shaderc.shaderc_result_get_bytes(result);
            compiledShader = new byte[buffer.remaining()];
            buffer.get(compiledShader);
        } finally {
            Shaderc.shaderc_compile_options_release(options);
            Shaderc.shaderc_compiler_release(compiler);
        }

        return compiledShader;
    }
    public static void compileShaderIfChanged(String glsShaderFile, int shaderType) {
        byte[] compiledShader;
        try {
            var glslFile = new File(glsShaderFile);
            var spvFile = new File(glsShaderFile + ".spv");
            if (!spvFile.exists() || glslFile.lastModified() > spvFile.lastModified()) {
                var shaderCode = new String(Files.readAllBytes(glslFile.toPath()));

                compiledShader = compileShader(shaderCode, shaderType);
                Files.write(spvFile.toPath(), compiledShader);
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
    public Texture defaultRoughnessTexture() { return defaultRoughnessTexture; }

    @Override
    public void close() {
        for (Mesh mesh : meshes) {
            mesh.close();
        }
        meshes.clear();

        for (Texture texture : textureCache.values()) {
            texture.close();
        }
        textureCache.clear();
        textures.clear();

        defaultTexture.close();
        defaultRoughnessTexture.close();
        defaultMetallicTexture.close();
        defaultNormalTexture.close();
    }

    // CLASSES & RECORDS -----------------------------------------------------------------------------------------------

    public static final class ShaderAutoBuild {
        private ShaderAutoBuild() {}
        public static void compileAll(String shaderSourceDir) {
            File dir = new File(shaderSourceDir);
            File[] files = dir.listFiles();
            if (files == null) {
                System.out.println("ShaderAutoBuild: shader directory not found: " + shaderSourceDir);
                return;
            }
            int compiled = 0;
            for (File f : files) {
                String name = f.getName();
                int shaderType;
                if (name.endsWith(".vert")) {
                    shaderType = Shaderc.shaderc_glsl_vertex_shader;
                } else if (name.endsWith(".frag")) {
                    shaderType = Shaderc.shaderc_glsl_fragment_shader;
                } else if (name.endsWith(".comp")) {
                    shaderType = Shaderc.shaderc_glsl_compute_shader;
                } else {
                    continue;
                }
                File spv = new File(f.getPath() + ".spv");
                boolean stale = !spv.exists() || f.lastModified() > spv.lastModified();

                if (stale) {
                    System.out.println("ShaderAutoBuild: compiling " + name + "...");
                    Loader.compileShaderIfChanged(f.getPath(), shaderType);
                    compiled++;
                }
            }
            System.out.println("ShaderAutoBuild: " + compiled + " shader(s) recompiled, rest up to date.");
        }
    }

    public enum TransparencyMode { OPAQUE, MASK, BLEND }
    public static final class Scene {

        private final List<Wardrobe.Actor> actors = new ArrayList<>();

        public void add(Wardrobe.Actor actor) {
            actors.add(actor);
        }

        public void remove(Wardrobe.Actor actor) {
            actors.remove(actor);
        }

        public Wardrobe.Actor findByShortId(String shortId) {
            for (Wardrobe.Actor actor : actors) {
                if (actor.shortId().equals(shortId)) {
                    return actor;
                }
            }
            return null;
        }

        public void clear() {
            actors.clear();
        }

        public List<Wardrobe.Actor> actors() {
            return Collections.unmodifiableList(actors);
        }
    }
    public static final class ResourcePaths {
        private static final String[] IMAGE_EXTENSIONS = {".dds", ".png", ".jpg", ".jpeg"};

        private ResourcePaths() {
        }

        public static String texture(String textureName) {
            String path = normalizeTextureName(textureName);
            if (hasImageExtension(path)) {
                return require(path);
            }

            for (String extension : IMAGE_EXTENSIONS) {
                String candidate = path + extension;
                if (exists(candidate)) {
                    return candidate;
                }
            }

            if (path.startsWith("/textures/") && !path.startsWith("/textures/ui/")) {
                String uiPath = "/textures/ui/" + path.substring("/textures/".length());
                if (hasImageExtension(uiPath)) {
                    return require(uiPath);
                }
                for (String extension : IMAGE_EXTENSIONS) {
                    String candidate = uiPath + extension;
                    if (exists(candidate)) {
                        return candidate;
                    }
                }
            }

            throw new RuntimeException("Texture not found: " + path + " with dds, png, jpg, or jpeg extension.");
        }

        public static String materialTexture(String materialPath) {
            String normalized = materialPath.replace('\\', '/').trim();
            if (normalized.startsWith("src/main/resources/")) {
                normalized = "/" + normalized.substring("src/main/resources/".length());
            }
            if (normalized.startsWith("textures/")) {
                normalized = "/" + normalized;
            }
            if (normalized.startsWith("/textures/")) {
                return texture(normalized);
            }

            int slash = normalized.lastIndexOf('/');
            String fileName = slash >= 0 ? normalized.substring(slash + 1) : normalized;
            return texture(fileName);
        }

        private static String require(String path) {
            if (!exists(path)) {
                throw new RuntimeException("Texture not found: " + path);
            }
            return path;
        }

        private static boolean exists(String path) {
            return ResourcePaths.class.getResource(path) != null;
        }

        private static String normalizeTextureName(String textureName) {
            String path = textureName.replace('\\', '/').trim();
            if (path.startsWith("src/main/resources/")) {
                return "/" + path.substring("src/main/resources/".length());
            }
            if (path.startsWith("textures/")) {
                return "/" + path;
            }
            return path.startsWith("/") ? path : "/textures/" + path;
        }

        private static boolean hasImageExtension(String path) {
            String lower = path.toLowerCase();
            for (String extension : IMAGE_EXTENSIONS) {
                if (lower.endsWith(extension)) {
                    return true;
                }
            }
            return false;
        }

        private static String withoutImageExtension(String path) {
            String lower = path.toLowerCase();
            for (String extension : IMAGE_EXTENSIONS) {
                if (lower.endsWith(extension)) {
                    return path.substring(0, path.length() - extension.length());
                }
            }
            return path;
        }
    }
}
