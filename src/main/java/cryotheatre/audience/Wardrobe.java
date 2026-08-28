package cryotheatre.audience;

import cryotheatre.core.Loader;
import cryotheatre.core.Mesh;
import cryotheatre.core.Transform;
import cryotheatre.main.Iteration;
import cryotheatre.project.Project;
import cryotheatre.project.ProjectManager;
import cryotheatre.vulkan.GpuTexture;
import cryotheatre.vulkan.VulkanContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class Wardrobe implements AutoCloseable {

    // CLASSES ---------------------------------------------------------------------------------------------------------

    public final Loader loader;
    public final Iteration engine;

    // VARIABLES -------------------------------------------------------------------------------------------------------

    public final List<Node> sceneTree;
    public final List<AssetMetadata> catalog;
    public final Map<String, Actor> gpuResidentActors = new LinkedHashMap<>();
    public final List<SceneLight> sceneLights = new ArrayList<>();
    public final List<SceneProbe> sceneProbes = new ArrayList<>();
    public final List<SceneCamera> sceneCameras = new ArrayList<>();

    public enum Lifecycle { UNLOADED, LOADED, IN_SCENE }

    // INIT ------------------------------------------------------------------------------------------------------------

    public Wardrobe(Iteration engine, VulkanContext vulkan) {
        this.engine = engine;
        loader = new Loader(engine, vulkan);

        sceneTree = new ArrayList<>();
        catalog = new ArrayList<>();
    }

    // CALLER METHODS --------------------------------------------------------------------------------------------------

    public Actor spawn(String assetName, String modelPath) {
        return spawn(assetName, modelPath, new Transform());
    }
    public Actor spawn(String assetName, String modelPath, Transform transform) {
        return spawn(assetName, modelPath, transform, true, true, false, null);
    }
    public Actor spawn(String assetName, String modelPath, Transform transform, boolean noCulling, boolean shadowCaster, boolean preTransformVertices, java.util.function.Consumer<Actor> onReady) {
        try {
            Path source = resolveModelPath(assetName, modelPath);

            // reuse the existing shortId/uuid from a prior run's .meta file, if one exists,
            // so catalog entries scanned at startup stay in sync with the live Actor's id
            Path metaPath = metadataRoot().resolve(assetName).resolve(assetName + ".meta");
            AssetMetadata existing = Files.exists(metaPath) ? AssetMetadata.load(metaPath) : null;

            Actor actor = loader.loadActor(source, transform, noCulling, shadowCaster, loader.scene,
                    null, -1, preTransformVertices, null,
                    a -> {
                        var wb = a.worldBounds();
                        System.out.println("[" + a.name() + "] world bounds: min=" + wb[0] + " max=" + wb[1]);
                        if (onReady != null) onReady.accept(a);
                    },
                    existing != null ? existing.shortId() : null,
                    existing != null ? existing.uuid() : null);

            String sourceFolder = source.toAbsolutePath().getParent() == null
                    ? "" : source.toAbsolutePath().getParent().toString();
            AssetMetadata meta = new AssetMetadata(
                    actor.shortId(), actor.uuid(), assetName,
                    modelPath, AssetType.MODEL,
                    actor.triangleCount(), actor.vertexCount(),
                    existing != null && existing.populatedAtScan(),
                    existing != null && existing.sourcePath() != null && !existing.sourcePath().isBlank()
                            ? existing.sourcePath() : sourceFolder
            );
            meta.save(metaPath);

            Node node = new Node(actor);
            sceneTree.add(node);
            return actor;
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
    private Path resolveModelPath(String assetName, String modelPath) throws IOException {
        String normalized = modelPath.contains(".") ? modelPath : modelPath + ".obj";
        normalized = normalized.replace('\\', '/');

        Path direct = Path.of("src/main/resources", normalized);
        if (Files.exists(direct)) {
            return direct;
        }

        Path directModel = Path.of("src/main/resources/models", normalized);
        if (Files.exists(directModel)) {
            return directModel;
        }

        Path metaRoot = metadataRoot();
        Path byName = findModelInTree(metaRoot.resolve(assetName));
        if (byName != null) return byName;

        Path byFileName = findModelInTree(metaRoot);
        if (byFileName != null) return byFileName;

        Path byNameInRoot = findModelInTree(modelRoot().resolve(assetName));
        if (byNameInRoot != null) return byNameInRoot;

        Path byFileNameInRoot = findModelInTree(modelRoot());
        if (byFileNameInRoot != null) return byFileNameInRoot;

        throw new IOException("Asset model not found for " + assetName + " / " + modelPath);
    }
    private Path findModelInTree(Path root) throws IOException {
        if (!Files.exists(root)) return null;
        try (var stream = Files.walk(root)) {
            return stream
                    .filter(p -> Files.isRegularFile(p))
                    .filter(p -> {
                        String name = p.getFileName().toString().toLowerCase();
                        return name.endsWith(".glb") || name.endsWith(".gltf") || name.endsWith(".obj");
                    })
                    .filter(p -> !p.getFileName().toString().endsWith(".meta"))
                    .sorted(Comparator.comparingInt(Path::getNameCount))
                    .findFirst()
                    .orElse(null);
        }
    }
    public void scanCatalog() {
        catalog.clear();
        try {
            Path metaRoot = metadataRoot();
            Files.walk(metaRoot)
                    .filter(p -> p.toString().endsWith(".meta"))
                    .forEach(p -> {
                        try {
                            AssetMetadata meta = AssetMetadata.load(p);
                            if (meta != null) catalog.add(meta);
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    });
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    public Path metadataRoot() throws IOException {
        Project project = ProjectManager.instance().current();
        if (project != null) return project.metadataDir();
        Path root = Path.of("src/main/resources/cryometadata");
        Files.createDirectories(root);
        return root;
    }

    /** Where imported model folders live: the project's imports/ home, or the legacy models folder pre-project. */
    public Path modelRoot() throws IOException {
        Project project = ProjectManager.instance().current();
        if (project != null) return project.importsDir();
        Path root = Path.of("src/main/resources", "models");
        Files.createDirectories(root);
        return root;
    }

    // CATALOG LIFECYCLE ------------------------------------------------------------------------------------------------

    public AssetMetadata catalogEntry(String shortId) {
        for (AssetMetadata meta : catalog) {
            if (shortId.equals(meta.shortId())) return meta;
        }
        return null;
    }

    public Actor findLiveActor(String shortId) {
        for (Node node : sceneTree) {
            if (node.actor != null && shortId.equals(node.actor.shortId())) return node.actor;
        }
        return null;
    }

    /** Returns the actor that best represents this asset right now: the live scene actor if present, otherwise the GPU-resident (loaded, not in scene) one. */
    public Actor findPreviewActor(String shortId) {
        Actor live = findLiveActor(shortId);
        if (live != null) return live;
        return gpuResidentActors.get(shortId);
    }

    public Lifecycle lifecycleOf(String shortId) {
        if (findLiveActor(shortId) != null) return Lifecycle.IN_SCENE;
        AssetMetadata meta = catalogEntry(shortId);
        if (meta != null && meta.populatedAtScan()) return Lifecycle.IN_SCENE;
        if (gpuResidentActors.containsKey(shortId)) return Lifecycle.LOADED;
        return Lifecycle.UNLOADED;
    }

    /**
     * Loads GPU resources for a cataloged asset WITHOUT adding it to the scene tree.
     * The asset becomes previewable (thumbnail, property flyout) but stays out of world rendering.
     */
    public Actor loadToGpu(String shortId) {
        Actor existing = gpuResidentActors.get(shortId);
        if (existing != null) return existing;

        AssetMetadata meta = catalogEntry(shortId);
        if (meta == null) return null;

        try {
            Path source = resolveModelPath(meta.name(), meta.path());
            Actor actor = loader.loadActorOffline(source, new Transform(), meta.shortId(), meta.uuid(),
                    a -> {
                        // loadActorOffline marks every part mesh offline; if the user already
                        // spawned this actor while the async load was still finishing, its meshes
                        // must be brought online instead so they actually render in the scene.
                        if (!gpuResidentActors.containsKey(meta.shortId())) {
                            engine.renderer.bringActorOnline(a);
                        }
                        updateCatalogEntry(meta.shortId(), a.triangleCount(), a.vertexCount(), meta.populatedAtScan());
                    });
            gpuResidentActors.put(shortId, actor);
            return actor;
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    /**
     * Places a cataloged asset into the live scene. If the asset was already GPU-resident
     * (loaded but not in scene) this is a fast data-pointer shuffle; otherwise it does a full load.
     */
    public Actor spawnFromCatalog(String shortId, Transform transform) {
        AssetMetadata meta = catalogEntry(shortId);
        if (meta == null) return null;

        Actor resident = gpuResidentActors.remove(shortId);
        if (resident != null) {
            resident.transform().set(transform);
            sceneTree.add(new Node(resident));
            engine.renderer.bringActorOnline(resident);
            updateCatalogEntry(shortId, resident.triangleCount(), resident.vertexCount(), true);
            return resident;
        }

        Actor spawned = spawn(meta.name(), meta.path(), transform);
        if (spawned != null) {
            updateCatalogEntry(shortId, spawned.triangleCount(), spawned.vertexCount(), true);
        }
        return spawned;
    }

    /** Marks every catalog entry that is a live scene actor right now as populatedAtScan. Called once after the project's initial population spawns. */
    public void markStartupPopulation() {
        for (Node node : sceneTree) {
            if (node.actor == null) continue;
            updateCatalogEntry(node.actor.shortId(), node.actor.triangleCount(), node.actor.vertexCount(), true);
        }
    }

    /** True while the given actor instance is still part of the live scene tree. */
    public boolean isLive(Actor actor) {
        for (Node node : sceneTree) {
            if (node.actor == actor) return true;
        }
        return false;
    }

    /**
     * Removes a single live actor instance from the scene tree and world rendering.
     * Other instances of the same asset (and its catalog entry) are untouched.
     */
    public void deleteActorInstance(Actor actor) {
        if (actor == null) return;
        sceneTree.removeIf(node -> node.actor == actor);
        engine.renderer.removeActor(actor);
        System.out.println("[actor] deleted '" + actor.name() + "' (" + actor.shortId() + ")");
    }

    /**
     * Adds a manually placed scene light. The light becomes part of the editor scene and is
     * uploaded to the point-light buffer by the renderer every frame. Returns the new wrapper.
     */
    public SceneLight spawnLight(cryotheatre.core.Light light) {
        if (light == null) return null;
        if (light.type != cryotheatre.core.Light.Type.POINT && light.type != cryotheatre.core.Light.Type.SPOTLIGHT) return null;
        SceneLight sceneLight = new SceneLight(light);
        sceneLights.add(sceneLight);
        if (light.type == cryotheatre.core.Light.Type.POINT) {
            engine.spotlight.addPointLight(light);
        } else {
            engine.spotlight.addSpotLight(light);
        }
        System.out.println("[light] spawned '" + sceneLight.name() + "' (" + sceneLight.shortId() + ")");
        return sceneLight;
    }

    /** Removes a manually placed scene light from the editor scene and the light list. */
    public void deleteLight(SceneLight sceneLight) {
        if (sceneLight == null) return;
        sceneLights.remove(sceneLight);
        if (sceneLight.light().type == cryotheatre.core.Light.Type.POINT) {
            engine.spotlight.removePointLight(sceneLight.light());
        } else {
            engine.spotlight.removeSpotLight(sceneLight.light());
        }
        System.out.println("[light] deleted '" + sceneLight.name() + "' (" + sceneLight.shortId() + ")");
    }

    /** Adds a manually placed reflection probe and registers it with the probe manager. */
    public SceneProbe spawnProbe(cryotheatre.vulkan.ReflectionProbe probe) {
        if (probe == null) return null;
        SceneProbe sceneProbe = new SceneProbe(probe);
        sceneProbes.add(sceneProbe);
        org.joml.Vector3f pos = sceneProbe.transform().position();
        float r = probe.influenceRadius();
        probe.setInfluenceBox(pos.x - r, pos.y - r, pos.z - r, pos.x + r, pos.y + r, pos.z + r);
        engine.probeManager.register(probe);
        System.out.println("[probe] spawned '" + sceneProbe.name() + "' (" + sceneProbe.shortId() + ")");
        return sceneProbe;
    }

    public SceneCamera spawnCamera() {
        SceneCamera camera = new SceneCamera();
        sceneCameras.add(camera);
        System.out.println("[camera] spawned '" + camera.name() + "' (" + camera.shortId() + ")");
        return camera;
    }

    public void deleteCamera(SceneCamera camera) {
        if (camera == null) return;
        sceneCameras.remove(camera);
        System.out.println("[camera] deleted '" + camera.name() + "' (" + camera.shortId() + ")");
    }

    /** Removes a manually placed reflection probe and frees its GPU resources. */
    public void deleteProbe(SceneProbe sceneProbe) {
        if (sceneProbe == null) return;
        sceneProbes.remove(sceneProbe);
        engine.probeManager.unregister(sceneProbe.probe());
        sceneProbe.probe().close();
        System.out.println("[probe] deleted '" + sceneProbe.name() + "' (" + sceneProbe.shortId() + ")");
    }

    /**
     * Deletes an asset from the project entirely: every live instance, the GPU-resident
     * preview copy, cached thumbnails, the catalog entry, its on-disk metadata folder,
     * and any saved placement files. Assets not in the catalog are ignored.
     */
    public void deleteAsset(String shortId) {
        AssetMetadata meta = catalogEntry(shortId);
        if (meta == null) return;

        List<Actor> live = new ArrayList<>();
        for (Node node : sceneTree) {
            if (node.actor != null && shortId.equals(node.actor.shortId())) live.add(node.actor);
        }
        for (Actor actor : live) {
            sceneTree.removeIf(node -> node.actor == actor);
            engine.renderer.removeActor(actor);
        }

        Actor resident = gpuResidentActors.remove(shortId);
        if (resident != null) engine.renderer.removeActor(resident);

        engine.renderer.forgetAsset(shortId);
        catalog.removeIf(m -> shortId.equals(m.shortId()));

        // drop the on-disk metadata folder for this asset
        try {
            deleteRecursively(metadataRoot().resolve(meta.name()));
        } catch (IOException e) {
            e.printStackTrace();
        }

        // drop saved placement files for this asset
        try {
            Project project = ProjectManager.instance().current();
            Path actorsDir = project != null ? project.actorsDir() : null;
            if (actorsDir != null && Files.isDirectory(actorsDir)) {
                try (var stream = Files.list(actorsDir)) {
                    stream.filter(f -> f.getFileName().toString().startsWith(shortId + "."))
                            .forEach(f -> {
                                try { Files.deleteIfExists(f); } catch (IOException ignored) {}
                            });
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        System.out.println("[asset] deleted '" + meta.name() + "' (" + shortId + ")");
    }

    private static void deleteRecursively(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (var stream = Files.walk(root)) {
            for (Path p : stream.sorted(Comparator.reverseOrder()).toList()) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {}
            }
        } catch (IOException ignored) {}
    }

    /** Re-persists every catalog entry as a .meta file. Called by ProjectManager.save so project metadata/ stays current. */
    public void persistCatalog() {
        try {
            Path root = metadataRoot();
            for (AssetMetadata meta : catalog) {
                meta.save(root.resolve(meta.name()).resolve(meta.name() + ".meta"));
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    /** Project lifecycle hook: bind the catalog to the open project and restore its saved scene. */
    public void onProjectOpened() {
        scanCatalog();
        restoreSceneFromPlacements();
    }

    /** Project lifecycle hook: unload the current scene when a project is closed/switched. */
    public void onProjectClosed() {
        markAllUnpopulated();
        sceneTree.clear();
        gpuResidentActors.clear();
        loader.materialNamesByActor.clear();
        engine.renderer.clearScene();
        clearSceneMarkers();
    }

    /** Drops every manually placed light/probe (without keeping them around for project reopen). */
    public void clearSceneMarkers() {
        for (SceneLight sceneLight : sceneLights) {
            if (sceneLight.light().type == cryotheatre.core.Light.Type.POINT)
                engine.spotlight.removePointLight(sceneLight.light());
            else
                engine.spotlight.removeSpotLight(sceneLight.light());
        }
        sceneLights.clear();
        for (SceneProbe sceneProbe : sceneProbes) engine.probeManager.unregister(sceneProbe.probe());
        sceneProbes.clear();
        sceneCameras.clear();
    }

    /**
     * Flips every catalog entry back to "not loaded" (populated=false) so the models are
     * loadable again the next time this project is opened — they keep their saved position
     * data, only the loaded flag is reset.
     */
    private void markAllUnpopulated() {
        for (AssetMetadata meta : catalog) {
            if (!meta.populatedAtScan()) continue;
            try {
                meta.withPopulation(false).save(
                        metadataRoot().resolve(meta.name()).resolve(meta.name() + ".meta"));
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        catalog.clear();
    }

    /**
     * OPEN-PROJECT DECISION (Section 6 — explicitly chosen, not silently picked):
     * Opening a project restores the CATALOG (metadata/) and the PLACEMENT DATA (actors/)
     * but does NOT auto-spawn or auto-load any actor. This keeps the explicit-load design
     * intact: turning placement files into live sceneTree actors on open would pull every
     * actor onto the GPU the moment a project opens — exactly the implicit-loading the
     * catalog lifecycle was designed to avoid. Actors come back only when the user
     * explicitly loads them from the catalog. The saved placement data stays available
     * via ProjectManager.restoredPlacements() for anything that needs the scene layout
     * without materializing it.
     */
    public void restoreSceneFromPlacements() {
        int placements = ProjectManager.instance().restoredPlacements().size();
        int inScene = 0;
        for (cryotheatre.project.ActorPlacement placement : ProjectManager.instance().restoredPlacements()) {
            if ("IN_SCENE".equals(placement.lifecycle())) inScene++;
        }
        System.out.println("[restore] " + placements + " saved placement(s) on disk ("
                + inScene + " in-scene); all left UNLOADED until explicitly loaded");
    }

    private void updateCatalogEntry(String shortId, int triangles, int vertices, boolean populated) {
        for (int i = 0; i < catalog.size(); i++) {
            AssetMetadata meta = catalog.get(i);
            if (!shortId.equals(meta.shortId())) continue;
            AssetMetadata updated = new AssetMetadata(meta.shortId(), meta.uuid(), meta.name(), meta.path(),
                    meta.type(), triangles, vertices, populated, meta.sourcePath());
            catalog.set(i, updated);
            try {
                updated.save(metadataRoot().resolve(meta.name()).resolve(meta.name() + ".meta"));
            } catch (IOException ignored) {}
            return;
        }
    }

    public int objectCount() {
        return sceneTree.size();
    }
    public java.util.List<String> materialNamesFor(String actorName) {
        return loader.materialNamesByActor.getOrDefault(actorName, java.util.Collections.emptyList());
    }

    @Override
    public void close() {
        markAllUnpopulated();
        loader.close();
        sceneTree.clear();
        catalog.clear();
        clearSceneMarkers();
    }

    // CLASSES & RECORDS -----------------------------------------------------------------------------------------------

    public static class Node {
        public final Actor actor;
        public final List<Node> children = new ArrayList<>();
        public boolean expanded = true;

        public Node(Actor actor) {this.actor = actor;}
    }
    public static final class Actor extends Roles {

        public record Part(
                Mesh mesh,
                GpuTexture texture,
                GpuTexture normalMap,
                GpuTexture roughnessTexture,
                GpuTexture metallicTexture,
                boolean doubleSided,
                boolean unlit,
                boolean shadowCaster,
                boolean emissive,
                float keR,
                float keG,
                float keB,
                String materialKey,
                org.joml.Vector3f localAnchor
        ) {
            public float roughness() {
                return mesh.roughness();
            }

            public float metallic() {
                return mesh.metallic();
            }
        }

        private final List<Part> parts = new ArrayList<>();
        private String sourcePath;

        public Actor(String name) {
            super(name, AssetType.MODEL);
        }

        public Actor(String name, Transform transform) {
            super(name, AssetType.MODEL, transform);
        }

        public Actor(String name, Transform transform, String existingShortId, String existingUuid) {
            super(name, transform, existingShortId, existingUuid);
        }

        @Override
        public String kind() {
            return "Model";
        }

        public void addPart(Part part) {
            parts.add(part);
        }

        public void addPart(Mesh mesh, GpuTexture texture, GpuTexture normalMap, GpuTexture roughnessTexture,
                            GpuTexture metallicTexture, boolean doubleSided, boolean unlit, boolean shadowCaster) {
            parts.add(new Part(mesh, texture, normalMap, roughnessTexture, metallicTexture, doubleSided, unlit, shadowCaster, false, 0f, 0f, 0f, null, null));
        }

        public void addPart(Mesh mesh, GpuTexture texture, GpuTexture normalMap, GpuTexture roughnessTexture,
                            GpuTexture metallicTexture, boolean doubleSided, boolean unlit, boolean shadowCaster,
                            boolean emissive, float keR, float keG, float keB,
                            String materialKey, org.joml.Vector3f localAnchor) {
            parts.add(new Part(mesh, texture, normalMap, roughnessTexture, metallicTexture, doubleSided, unlit, shadowCaster,
                    emissive, keR, keG, keB, materialKey, localAnchor));
        }

        public org.joml.Vector3f[] localBounds() {
            float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
            for (Part part : parts) {
                Mesh m = part.mesh();
                minX = Math.min(minX, m.minX()); maxX = Math.max(maxX, m.maxX());
                minY = Math.min(minY, m.minY()); maxY = Math.max(maxY, m.maxY());
                minZ = Math.min(minZ, m.minZ()); maxZ = Math.max(maxZ, m.maxZ());
            }
            return new org.joml.Vector3f[]{
                    new org.joml.Vector3f(minX, minY, minZ),
                    new org.joml.Vector3f(maxX, maxY, maxZ)
            };
        }

        public org.joml.Vector3f[] worldBounds() {
            org.joml.Vector3f[] local = localBounds();
            org.joml.Vector3f localMin = local[0], localMax = local[1];
            org.joml.Matrix4f m = transform().toMatrix();

            org.joml.Vector3f worldMin = new org.joml.Vector3f(Float.POSITIVE_INFINITY);
            org.joml.Vector3f worldMax = new org.joml.Vector3f(Float.NEGATIVE_INFINITY);

            for (int xi = 0; xi < 2; xi++)
                for (int yi = 0; yi < 2; yi++)
                    for (int zi = 0; zi < 2; zi++) {
                        float x = xi == 0 ? localMin.x : localMax.x;
                        float y = yi == 0 ? localMin.y : localMax.y;
                        float z = zi == 0 ? localMin.z : localMax.z;
                        org.joml.Vector3f corner = m.transformPosition(new org.joml.Vector3f(x, y, z));
                        worldMin.min(corner);
                        worldMax.max(corner);
                    }

            return new org.joml.Vector3f[]{worldMin, worldMax};
        }

        public List<Part> parts() {
            return Collections.unmodifiableList(parts);
        }

        public int partCount() {
            return parts.size();
        }

        public boolean isEmpty() {
            return parts.isEmpty();
        }

        public String sourcePath() {
            return sourcePath;
        }

        public void setSourcePath(String sourcePath) {
            this.sourcePath = sourcePath;
        }

        public int triangleCount() {
            int total = 0;
            for (Part part : parts) {
                total += part.mesh().triangleCount();
            }
            return total;
        }

        public int vertexCount() {
            int total = 0;
            for (Part part : parts) {
                total += part.mesh().vertexCount();
            }
            return total;
        }

        public java.util.List<MaterialGroup> materialGroups() {
            java.util.LinkedHashMap<String, java.util.List<Part>> byKey = new java.util.LinkedHashMap<>();
            for (Part p : parts) {
                String key = p.materialKey() != null ? p.materialKey() : "material_" + byKey.size();
                byKey.computeIfAbsent(key, k -> new java.util.ArrayList<>()).add(p);
            }
            java.util.List<MaterialGroup> groups = new java.util.ArrayList<>();
            for (var entry : byKey.entrySet()) {
                org.joml.Vector3f anchor = null;
                for (Part p : entry.getValue()) {
                    if (p.localAnchor() != null) { anchor = p.localAnchor(); break; }
                }
                groups.add(new MaterialGroup(entry.getKey(), anchor, entry.getValue()));
            }
            return groups;
        }

        public record MaterialGroup(String key, org.joml.Vector3f localAnchor, List<Part> parts) {}
    }
    public abstract static class Roles {
        private final String shortId;
        private final String uuid;
        private String name;
        private final Transform transform;
        private boolean visible = true;
        private boolean locked = false;

        protected Roles(String name, AssetType type) {
            AssetID.GeneratedID id = AssetID.generate(type);
            this.shortId = id.shortId();
            this.uuid = id.uuid();
            this.name = name;
            this.transform = new Transform();
        }

        protected Roles(String name, AssetType type, Transform transform) {
            AssetID.GeneratedID id = AssetID.generate(type);
            this.shortId = id.shortId();
            this.uuid = id.uuid();
            this.name = name;
            this.transform = transform == null ? new Transform() : transform;
        }

        protected Roles(String name, Transform transform, String existingShortId, String existingUuid) {
            this.shortId = existingShortId;
            this.uuid = existingUuid;
            this.name = name;
            this.transform = transform == null ? new Transform() : transform;
        }

        public String shortId() {
            return shortId;
        }

        public String uuid() {
            return uuid;
        }

        public String name() {
            return name;
        }

        public void rename(String name) {
            this.name = name;
        }

        public Transform transform() {
            return transform;
        }

        public boolean visible() {
            return visible;
        }

        public void setVisible(boolean visible) {
            this.visible = visible;
        }

        public boolean locked() {
            return locked;
        }

        public void setLocked(boolean locked) {
            this.locked = locked;
        }

        public abstract String kind();
    }
    public static class AssetID {
        public static GeneratedID generate(AssetType type) {
            UUID uuid = UUID.randomUUID();
            String raw = uuid.toString().replace("-", "").toUpperCase();
            String shortId = type.getPrefix() + "-" + raw.substring(raw.length() - 12);
            return new GeneratedID(uuid.toString(), shortId);
        }

        public record GeneratedID(String uuid, String shortId) {}
    }
    public enum AssetType {
        MODEL('A'),
        TEXTURE('B'),
        MATERIAL('C'),
        LIGHT('D'),
        AUDIO('E'),
        SCRIPT('F'),
        STAGE('G'),
        PROBE('P');

        private final char prefix;

        AssetType(char prefix)
        {
            this.prefix = prefix;
        }

        public char getPrefix()
        {
            return prefix;
        }
    }
    public record AssetMetadata(
            String shortId,
            String uuid,
            String name,
            String path,
            AssetType type,
            int triangles,
            int vertices,
            boolean populatedAtScan,
            String sourcePath)
    {
        public AssetMetadata withCounts(int triangles, int vertices) {
            return new AssetMetadata(shortId, uuid, name, path, type, triangles, vertices, populatedAtScan, sourcePath);
        }

        public AssetMetadata withPopulation(boolean populatedAtScan) {
            return new AssetMetadata(shortId, uuid, name, path, type, triangles, vertices, populatedAtScan, sourcePath);
        }

        public void save(java.nio.file.Path path) {
            try {
                java.nio.file.Files.createDirectories(path.getParent());
                java.util.List<String> lines = java.util.List.of(
                        shortId,
                        uuid,
                        name,
                        this.path,
                        type.name(),
                        String.valueOf(triangles),
                        String.valueOf(vertices),
                        String.valueOf(populatedAtScan),
                        sourcePath == null ? "" : sourcePath
                );
                java.nio.file.Files.write(path, lines);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        public static AssetMetadata load(java.nio.file.Path path) {
            try {
                java.util.List<String> lines = java.nio.file.Files.readAllLines(path);
                if (lines.size() < 5) return null;
                boolean populated = lines.size() > 7 && Boolean.parseBoolean(lines.get(7).trim());
                return new AssetMetadata(
                        lines.get(0).trim(),
                        lines.get(1).trim(),
                        lines.get(2).trim(),
                        lines.get(3).trim(),
                        AssetType.valueOf(lines.get(4).trim()),
                        lines.size() > 5 ? Integer.parseInt(lines.get(5).trim()) : 0,
                        lines.size() > 6 ? Integer.parseInt(lines.get(6).trim()) : 0,
                        populated,
                        lines.size() > 8 ? lines.get(8).trim() : ""
                );
            } catch (Exception e) {
                return null;
            }
        }
    }
}
