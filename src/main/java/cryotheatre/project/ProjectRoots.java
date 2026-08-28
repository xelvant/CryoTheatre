package cryotheatre.project;

import java.nio.file.Path;

/**
 * Resolves where per-user CryoTheatre projects live, cross-platform.
 *
 * Windows: %LOCALAPPDATA%\CryoTheatre\Projects  (falls back to ~\AppData\Local if the env var is unset)
 * macOS:   ~/Library/Application Support/CryoTheatre/Projects
 * Linux:   $XDG_DATA_HOME/CryoTheatre/Projects or ~/.local/share/CryoTheatre/Projects
 * anything else: ~/.cryotheatre/Projects
 *
 * These are the standard per-user data locations for each platform; the Java properties
 * (os.name / user.home) are used instead of guessing from the OS name alone.
 */
public final class ProjectRoots {

    private ProjectRoots() {}

    public static Path projectsRoot() {
        String os = System.getProperty("os.name", "").toLowerCase();
        String userHome = System.getProperty("user.home", ".");
        if (os.contains("win")) {
            String localAppData = System.getenv("LOCALAPPDATA");
            Path base = (localAppData != null && !localAppData.isBlank())
                    ? Path.of(localAppData)
                    : Path.of(userHome, "AppData", "Local");
            return base.resolve("CryoTheatre").resolve("Projects");
        }
        if (os.contains("mac")) {
            return Path.of(userHome, "Library", "Application Support", "CryoTheatre", "Projects");
        }
        if (os.contains("nix") || os.contains("nux") || os.contains("aix")) {
            String xdgDataHome = System.getenv("XDG_DATA_HOME");
            Path base = (xdgDataHome != null && !xdgDataHome.isBlank())
                    ? Path.of(xdgDataHome)
                    : Path.of(userHome, ".local", "share");
            return base.resolve("CryoTheatre").resolve("Projects");
        }
        return Path.of(userHome, ".cryotheatre", "Projects");
    }
}
