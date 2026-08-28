package cryotheatre.project;

import cryotheatre.audience.Wardrobe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Owns the currently-open project and all project-level operations: create,
 * open, close, list, save, export to .ctscene, import from .ctscene.
 *
 * Singleton because subsystems that predate the project system (Wardrobe,
 * Stage, panels) do not all carry an engine reference to reach a passed-in
 * manager — a static accessor is the least invasive way to give them project
 * context without re-plumbing every constructor.
 */
public final class ProjectManager {

    private static ProjectManager instance;

    public static ProjectManager instance() {
        if (instance == null) instance = new ProjectManager();
        return instance;
    }

    private Project current;
    private List<ActorPlacement> restoredPlacements = List.of();

    private ProjectManager() {}

    public Project current() {
        return current;
    }

    public boolean hasProject() {
        return current != null;
    }

    public Path projectsRoot() throws IOException {
        Path root = ProjectRoots.projectsRoot();
        Files.createDirectories(root);
        return root;
    }

    /** Lists existing project names under the per-user Projects root. */
    public List<String> listProjects() throws IOException {
        Path root = ProjectRoots.projectsRoot();
        if (!Files.isDirectory(root)) return List.of();
        try (Stream<Path> dirs = Files.list(root)) {
            return dirs.filter(Files::isDirectory)
                    .map(p -> p.getFileName().toString())
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList();
        }
    }

    /** Creates a brand-new project folder and makes it the current project. */
    public Project createProject(String name) throws IOException {
        String sanitized = sanitizeProjectName(name);
        Project project = new Project(sanitized, ProjectRoots.projectsRoot().resolve(sanitized));
        project.scaffold();
        this.current = project;
        restoredPlacements = List.of();
        System.out.println("[project] created '" + project.name() + "' at " + project.root());
        return project;
    }

    /** Opens an existing project folder (by name) and makes it current. */
    public Project openProject(String name) throws IOException {
        String sanitized = sanitizeProjectName(name);
        Path root = ProjectRoots.projectsRoot().resolve(sanitized);
        if (!Files.isDirectory(root)) throw new IOException("Project not found: " + sanitized);
        Project project = new Project(sanitized, root);
        project.scaffold();
        this.current = project;
        restoredPlacements = loadPlacements(project);
        System.out.println("[project] opened '" + project.name() + "' (" + restoredPlacements.size() + " saved actor placement(s))");
        return project;
    }

    public void closeProject() {
        this.current = null;
        restoredPlacements = List.of();
    }

    /** Deletes the current project folder from disk entirely and clears it from memory. */
    public void deleteProject() throws IOException {
        if (current == null) throw new IOException("No project to delete.");
        String name = current.name();
        Path root = current.root();
        this.current = null;
        restoredPlacements = List.of();
        deleteRecursively(root);
        System.out.println("[project] deleted '" + name + "'");
    }

    /**
     * Writes the full project state to disk. Catalog entries are persisted per-asset by
     * Wardrobe (metadata/), so this re-persists the whole catalog (belt and suspenders)
     * and snapshots the live scene placement (actors/) from the current Wardrobe state.
     */
    public void save(Wardrobe wardrobe) throws IOException {
        if (current == null) throw new IOException("No project is open to save.");
        current.scaffold();
        wardrobe.persistCatalog();

        // Stale placement files first so removed actors don't linger on disk.
        if (Files.isDirectory(current.actorsDir())) {
            try (Stream<Path> files = Files.list(current.actorsDir())) {
                files.forEach(f -> {
                    try {
                        Files.deleteIfExists(f);
                    } catch (IOException ignored) {}
                });
            }
        }

        int placed = 0;
        for (Wardrobe.Node node : wardrobe.sceneTree) {
            if (node.actor == null) continue;
            ActorPlacement placement = ActorPlacement.fromActor(node.actor, Wardrobe.Lifecycle.IN_SCENE);
            placement.save(current.actorsDir().resolve(node.actor.shortId() + ".actor"));
            placed++;
        }
        for (var entry : wardrobe.gpuResidentActors.entrySet()) {
            Wardrobe.Actor actor = entry.getValue();
            if (wardrobe.findLiveActor(actor.shortId()) != null) continue;
            ActorPlacement placement = ActorPlacement.fromActor(actor, Wardrobe.Lifecycle.LOADED);
            placement.save(current.actorsDir().resolve(actor.shortId() + ".actor"));
            placed++;
        }
        System.out.println("[project] saved '" + current.name() + "': " + placed + " actor placement(s), "
                + wardrobe.catalog.size() + " catalog entr" + (wardrobe.catalog.size() == 1 ? "y" : "ies"));
    }

    /**
     * Re-roots the current project under a new name (Save As): creates the new folder,
     * copies everything over, and makes it current. The original project folder is left
     * untouched.
     */
    public Project saveProjectAs(Wardrobe wardrobe, String name) throws IOException {
        if (current == null) throw new IOException("No project is open to save as.");
        save(wardrobe);
        String sanitized = sanitizeProjectName(name);
        Path newRoot = ProjectRoots.projectsRoot().resolve(sanitized);
        if (current.root().toAbsolutePath().equals(newRoot.toAbsolutePath())) {
            return current; // same folder, nothing to do
        }
        if (Files.exists(newRoot)) {
            throw new IOException("A project named '" + sanitized + "' already exists.");
        }
        copyTree(current.root(), newRoot);
        this.current = new Project(sanitized, newRoot);
        restoredPlacements = loadPlacements(current);
        System.out.println("[project] saved as '" + current.name() + "' at " + current.root());
        return current;
    }

    /**
     * Packages the current project folder (metadata/, actors/, imports/, scripts/.keep,
     * audio/.keep) into a single .zip renamed to .ctscene. The caller picks the
     * destination with a native save dialog — this step is output, not browsing.
     */
    public Path exportScene(Path destination) throws IOException {
        if (current == null) throw new IOException("No project is open to export.");
        current.scaffold();
        String dest = destination.toString();
        if (!dest.toLowerCase().endsWith(".ctscene")) dest = dest + ".ctscene";
        Path out = Path.of(dest);
        Files.deleteIfExists(out);
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(out))) {
            zipFolder(current.root(), current.root(), zos);
        }
        System.out.println("[project] exported '" + current.name() + "' -> " + out.toAbsolutePath());
        return out;
    }

    /**
     * Imports a .ctscene (a renamed zip of a project folder) back onto disk.
     *
     * MERGE-VS-REPLACE DECISION: if a project is already open we MERGE into it —
     * metadata entries whose shortId is not already present are added (the current
     * project stays authoritative for assets it already knows; conflicts are skipped,
     * not overwritten) and actor placement files are copied in. If no project is open
     * we create a brand-new project named after the scene file and fully restore it
     * there (no conflicts possible).
     *
     * @return the project the scene was folded into (may be newly created)
     */
    public Project importScene(Wardrobe wardrobe, Path sceneFile) throws IOException {
        if (!Files.isRegularFile(sceneFile)) throw new IOException("Scene file not found: " + sceneFile);
        Path temp = Files.createTempDirectory("ctscene-unpack");
        try {
            extractZip(sceneFile, temp);
            if (current == null) {
                String name = stripExtension(sceneFile.getFileName().toString());
                Project project = createProject(name);
                copyTree(temp, project.root());
                restoredPlacements = loadPlacements(project);
                System.out.println("[project] imported scene as new project '" + project.name() + "'");
                return project;
            } else {
                Set<String> existingShortIds = new HashSet<>();
                for (Wardrobe.AssetMetadata meta : wardrobe.catalog) existingShortIds.add(meta.shortId());
                int merged = mergeTree(temp, current.root(), existingShortIds);
                restoredPlacements = loadPlacements(current);
                System.out.println("[project] merged scene into '" + current.name() + "' (" + merged + " files copied)");
                return current;
            }
        } finally {
            deleteRecursively(temp);
        }
    }

    /** The actor placements restored from the last open/import (not applied to the scene). */
    public List<ActorPlacement> restoredPlacements() {
        return restoredPlacements;
    }

    private List<ActorPlacement> loadPlacements(Project project) {
        List<ActorPlacement> out = new ArrayList<>();
        Path dir = project.actorsDir();
        if (!Files.isDirectory(dir)) return out;
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(f -> f.getFileName().toString().endsWith(".actor")).forEach(f -> {
                ActorPlacement placement = ActorPlacement.load(f);
                if (placement != null) out.add(placement);
            });
        } catch (IOException ignored) {}
        out.sort(Comparator.comparing(ActorPlacement::name, String.CASE_INSENSITIVE_ORDER));
        return out;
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
            throw new IOException("Corrupt .ctscene archive: " + zipFile, e);
        }
    }

    private static void zipFolder(Path root, Path dir, ZipOutputStream zos) throws IOException {
        List<Path> children;
        try (Stream<Path> stream = Files.list(dir)) {
            children = stream.toList();
        }
        for (Path child : children) {
            if (Files.isDirectory(child)) {
                zipFolder(root, child, zos);
            } else if (Files.isRegularFile(child)) {
                String name = root.relativize(child).toString().replace('\\', '/');
                zos.putNextEntry(new ZipEntry(name));
                zos.write(Files.readAllBytes(child));
                zos.closeEntry();
            }
        }
    }

    /** Copies metadata .meta files whose shortId isn't taken; copies everything else verbatim. */
    private static int mergeTree(Path from, Path to, Set<String> existingShortIds) throws IOException {
        int copied = 0;
        try (Stream<Path> stream = Files.walk(from)) {
            for (Path source : stream.filter(Files::isRegularFile).toList()) {
                Path rel = from.relativize(source);
                if (rel.getNameCount() > 1
                        && rel.getName(0).toString().equals("metadata")
                        && source.getFileName().toString().endsWith(".meta")) {
                    Wardrobe.AssetMetadata meta = Wardrobe.AssetMetadata.load(source);
                    if (meta != null && existingShortIds.contains(meta.shortId())) {
                        continue; // merge decision: current project wins conflicts
                    }
                }
                Path target = to.resolve(rel);
                Files.createDirectories(target.getParent());
                Files.copy(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                copied++;
            }
        }
        return copied;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> stream = Files.walk(from)) {
            for (Path source : stream.filter(Files::isRegularFile).toList()) {
                Path rel = from.relativize(source);
                Path target = to.resolve(rel);
                Files.createDirectories(target.getParent());
                Files.copy(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static void deleteRecursively(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> stream = Files.walk(root)) {
            for (Path p : stream.sorted(Comparator.reverseOrder()).toList()) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {}
            }
        } catch (IOException ignored) {}
    }

    private static String sanitizeProjectName(String name) {
        String cleaned = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return cleaned.isEmpty() ? "UntitledProject" : cleaned;
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }
}
