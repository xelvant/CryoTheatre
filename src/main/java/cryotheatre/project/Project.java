package cryotheatre.project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * An on-disk project.
 *
 * A project is identified by its folder name under the per-user projects root
 * (see {@link ProjectRoots}) — folder name == project name. Deliberately no
 * separate project-ID/UUID system: nothing needs one yet, and the folder name
 * is a stable, human-friendly identity for Save/Open/Export.
 *
 * On-disk layout (created by {@link #scaffold()}):
 *   metadata/  one .meta file per catalogued asset (see Wardrobe.AssetMetadata)
 *   actors/    one .actor placement file per scene/loaded actor (see ActorPlacement)
 *   imports/   stable, project-owned home for zip-import extractions — see
 *              AssetImport for why this is NOT the OS temp dir
 *   scripts/   empty placeholder for a future scripting subsystem
 *   audio/     empty placeholder for a future audio subsystem
 */
public final class Project {

    private final String name;
    private final Path root;

    public Project(String name, Path root) {
        this.name = name;
        this.root = root;
    }

    public String name() {
        return name;
    }

    public Path root() {
        return root;
    }

    public Path metadataDir() {
        return root.resolve("metadata");
    }

    public Path actorsDir() {
        return root.resolve("actors");
    }

    public Path importsDir() {
        return root.resolve("imports");
    }

    /**
     * Creates the project folder tree if missing. Safe to call repeatedly
     * (Save/Open re-run it so a half-deleted folder self-heals).
     */
    public void scaffold() throws IOException {
        Files.createDirectories(root);
        Files.createDirectories(metadataDir());
        Files.createDirectories(actorsDir());
        Files.createDirectories(importsDir());
        Files.createDirectories(root.resolve("scripts"));
        Files.createDirectories(root.resolve("audio"));
        // .keep files guarantee the placeholder folders survive on disk and inside
        // an exported .ctscene archive (zip has no concept of an empty directory).
        Files.writeString(root.resolve("scripts").resolve(".keep"), "");
        Files.writeString(root.resolve("audio").resolve(".keep"), "");
    }

    @Override
    public String toString() {
        return "Project{" + name + " @ " + root + "}";
    }
}
