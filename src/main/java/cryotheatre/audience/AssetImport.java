package cryotheatre.audience;

import cryotheatre.project.ProjectManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Zip-aware model import. Every model that arrives here — a loose .glb/.gltf/.obj, a whole
 * folder, or a .zip/.ctscene archive — ends up in its own per-asset folder inside the
 * project's model root (imports/ with a project open, the legacy models/ folder before one).
 *
 * WHY THE PROJECT'S imports/ HOME AND NOT THE OS TEMP DIR: the extracted per-asset folders
 * must persist so the Loader can resolve sibling textures from disk relative to the model
 * later (spawns after the initial import, project reopen, catalog restore...). OS temp dirs
 * are cleared on reboot, which would silently orphan every imported model. The project owns
 * its imports; the legacy pre-project location is only used until the first project exists.
 *
 * Archive handling: the zip is unpacked to a scratch dir, every model inside is moved into
 * its own per-asset folder, and the archive-relative structure (texture subfolders, .bin
 * files, .mtl) is preserved relative to each model. Models are deduped by asset name — the
 * first model named "foo" claims the folder, later collisions become "foo (2)".
 */
public final class AssetImport {

    /** One successfully imported model: its catalog name, spawnable path, and on-disk location. */
    public record ImportedAsset(String assetName, String modelPath, Path sourceFolder, Path modelFile) {}

    private static final String[] MODEL_EXTENSIONS = {".glb", ".gltf", ".obj"};

    private AssetImport() {}

    /** Imports every path (files, folders, archives); returns every model that came in. */
    public static List<ImportedAsset> importFiles(Wardrobe wardrobe, Collection<Path> files) throws IOException {
        List<ImportedAsset> out = new ArrayList<>();
        if (files == null) return out;
        for (Path file : files) {
            importOne(wardrobe, file, out);
        }
        return out;
    }

    /** Imports a single file (or folder/archive); returns every model that came in. */
    public static List<ImportedAsset> importFile(Wardrobe wardrobe, Path file) throws IOException {
        List<ImportedAsset> out = new ArrayList<>();
        importOne(wardrobe, file, out);
        return out;
    }

    private static void importOne(Wardrobe wardrobe, Path file, List<ImportedAsset> out) throws IOException {
        if (file == null || !Files.exists(file)) {
            System.out.println("[import] skipped missing path: " + file);
            return;
        }
        if (Files.isDirectory(file)) {
            List<Path> models = discoverModels(file);
            for (Path model : models) importOne(wardrobe, model, out);
            return;
        }

        String lower = file.getFileName().toString().toLowerCase();
        if (lower.endsWith(".zip") || lower.endsWith(".ctscene")) {
            importArchive(wardrobe, file, out);
        } else if (isModelFile(file)) {
            out.add(importSingleModel(wardrobe, file));
        } else {
            System.out.println("[import] ignored non-model file: " + file);
        }
    }

    /** Unpacks an archive, then adopts every model inside as its own per-asset folder. */
    private static void importArchive(Wardrobe wardrobe, Path archive, List<ImportedAsset> out) throws IOException {
        Path staging = Files.createTempDirectory("ct-import");
        try {
            extractZip(archive, staging);
            List<Path> models = discoverModels(staging);
            if (models.isEmpty()) {
                System.out.println("[import] no models found inside " + archive.getFileName());
                return;
            }
            for (Path model : models) {
                out.add(importModelFolder(wardrobe, model, staging, staging.relativize(model)));
            }
        } finally {
            deleteRecursively(staging);
        }
    }

    /** Copies a loose model + its sibling resources into a fresh per-asset folder. */
    private static ImportedAsset importSingleModel(Wardrobe wardrobe, Path model) throws IOException {
        String fileName = model.getFileName().toString();
        String assetName = uniqueAssetName(wardrobe, sanitizeName(stripExtension(fileName)));
        Path targetDir = wardrobe.modelRoot().resolve(assetName);
        Files.createDirectories(targetDir);

        Files.copy(model, targetDir.resolve(fileName), StandardCopyOption.REPLACE_EXISTING);
        if (isSidecarFormat(fileName)) copySiblingResources(model, targetDir);

        Path modelFile = targetDir.resolve(fileName);
        return new ImportedAsset(assetName, relativeModelPath(wardrobe, assetName, fileName), targetDir, modelFile);
    }

    /**
     * Adopts one model from an unpacked archive into its own per-asset folder, preserving the
     * model's archive-relative location and copying its sibling resources (textures, .bin, .mtl)
     * along so the Loader can resolve them from disk.
     */
    private static ImportedAsset importModelFolder(Wardrobe wardrobe, Path modelInStaging,
                                                   Path stagingRoot, Path relativeInArchive) throws IOException {
        String fileName = modelInStaging.getFileName().toString();
        String assetName = uniqueAssetName(wardrobe, sanitizeName(stripExtension(fileName)));
        Path targetDir = wardrobe.modelRoot().resolve(assetName);
        Files.createDirectories(targetDir);

        Path relParent = relativeInArchive.getParent();
        Path modelParent = relParent == null ? targetDir : targetDir.resolve(relParent.toString());
        Files.createDirectories(modelParent);
        Files.copy(modelInStaging, modelParent.resolve(fileName), StandardCopyOption.REPLACE_EXISTING);

        Path stagingParent = modelInStaging.getParent();
        if (stagingParent != null) {
            try (var stream = Files.walk(stagingParent)) {
                for (Path source : stream.filter(Files::isRegularFile).toList()) {
                    if (source.equals(modelInStaging) || isModelFile(source)) continue;
                    String name = source.getFileName().toString();
                    if (name.endsWith(".meta")) continue;
                    Path dest = targetDir.resolve(stagingParent.relativize(source).toString());
                    Files.createDirectories(dest.getParent());
                    Files.copy(source, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        copyExternalTextureFolders(stagingRoot, stagingParent, targetDir);

        String modelRel = stagingParent.relativize(modelInStaging).toString().replace('\\', '/');
        return new ImportedAsset(assetName, relativeModelPath(wardrobe, assetName, modelRel),
                targetDir, modelParent.resolve(fileName));
    }

    /**
     * Finds the model files under {@code root} and keeps only the best variant of each
     * (same folder + basename): .glb first, then .gltf, then .obj + .mtl.
     */
    private static List<Path> discoverModels(Path root) throws IOException {
        List<Path> models = new ArrayList<>();
        try (var stream = Files.walk(root)) {
            stream.filter(Files::isRegularFile).filter(AssetImport::isModelFile).forEach(models::add);
        }
        Map<String, Path> best = new LinkedHashMap<>();
        for (Path m : models) {
            String base = stripExtension(m.getFileName().toString()).toLowerCase();
            String key = (m.getParent() == null ? "" : m.getParent().toString()) + "|" + base;
            Path existing = best.get(key);
            if (existing == null || modelPriority(m) > modelPriority(existing)) {
                best.put(key, m);
            }
        }
        List<Path> result = new ArrayList<>(best.values());
        result.sort(Comparator.comparing(p -> p.getFileName().toString().toLowerCase()));
        return result;
    }

    private static int modelPriority(Path path) {
        String lower = path.getFileName().toString().toLowerCase();
        if (lower.endsWith(".glb")) return 3;
        if (lower.endsWith(".gltf")) return 2;
        return 1;
    }

    /** Copies texture subfolders that live OUTSIDE the model's own parent subtree (e.g. a
     *  textures/ folder at the archive root beside models/, or beside the model's folder),
     *  preserving archive-relative paths so .gltf/.mtl references still resolve. */
    private static void copyExternalTextureFolders(Path stagingRoot, Path modelParent, Path targetDir) throws IOException {
        Set<Path> scanRoots = new LinkedHashSet<>();
        if (stagingRoot != null) scanRoots.add(stagingRoot);
        if (modelParent != null) scanRoots.add(modelParent);
        Path grand = modelParent == null ? null : modelParent.getParent();
        if (grand != null) scanRoots.add(grand);
        for (Path root : scanRoots) {
            if (!Files.isDirectory(root)) continue;
            try (var stream = Files.list(root)) {
                for (Path dir : stream.filter(Files::isDirectory).toList()) {
                    String name = dir.getFileName().toString().toLowerCase();
                    if (!name.contains("texture")) continue;
                    Path rel = stagingRoot.relativize(dir);
                    Path dest = targetDir.resolve(rel.toString());
                    if (Files.exists(dest)) continue;
                    copyTree(dir, dest);
                }
            }
        }
    }

    private static void copyTree(Path src, Path dest) throws IOException {
        try (var stream = Files.walk(src)) {
            for (Path source : stream.filter(Files::isRegularFile).toList()) {
                Path rel = src.relativize(source);
                Path target = dest.resolve(rel.toString());
                Files.createDirectories(target.getParent());
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /** Copies non-model siblings of {@code model} (textures, .bin, .mtl, subfolders) into {@code targetDir}. */
    private static void copySiblingResources(Path model, Path targetDir) throws IOException {
        Path parent = model.getParent();
        if (parent == null) return;
        try (var stream = Files.walk(parent)) {
            for (Path source : stream.filter(Files::isRegularFile).toList()) {
                if (source.equals(model)) continue;
                String name = source.getFileName().toString();
                if (name.endsWith(".meta") || isModelFile(source)) continue;
                Path dest = targetDir.resolve(parent.relativize(source).toString());
                Files.createDirectories(dest.getParent());
                Files.copy(source, dest, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /** The spawnable model path for a just-imported asset (resolved by Wardrobe.resolveModelPath). */
    private static String relativeModelPath(Wardrobe wardrobe, String assetName, String modelRel) {
        String rel = modelRel.replace('\\', '/');
        if (ProjectManager.instance().current() != null) {
            return "imports/" + assetName + "/" + rel;
        }
        return "models/" + assetName + "/" + rel;
    }

    /** Uniquifies an asset folder name against the catalog's metadata tree. */
    private static String uniqueAssetName(Wardrobe wardrobe, String base) throws IOException {
        String name = base;
        int n = 2;
        while (Files.exists(wardrobe.metadataRoot().resolve(name))) {
            name = base + " (" + n + ")";
            n++;
        }
        return name;
    }

    private static boolean isModelFile(Path path) {
        String lower = path.getFileName().toString().toLowerCase();
        for (String ext : MODEL_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    private static boolean isSidecarFormat(String fileName) {
        String lower = fileName.toLowerCase();
        return lower.endsWith(".gltf") || lower.endsWith(".obj");
    }

    private static String sanitizeName(String base) {
        String name = base.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        name = name.replaceAll("[.\\s]+$", "");
        return name.isEmpty() ? "ImportedModel" : name;
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static void extractZip(Path zipFile, Path dest) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path target = dest.resolve(entry.getName()).normalize();
                if (!target.startsWith(dest)) throw new IOException("Illegal path in archive: " + entry.getName());
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.write(target, zis.readAllBytes());
                }
                zis.closeEntry();
            }
        } catch (java.util.zip.ZipException e) {
            throw new IOException("Corrupt archive: " + zipFile, e);
        }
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
}
