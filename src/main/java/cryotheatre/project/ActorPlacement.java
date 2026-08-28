package cryotheatre.project;

import cryotheatre.audience.Wardrobe;
import cryotheatre.core.Transform;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Persistent scene-placement record for one actor, saved as one file in the
 * project's actors/ folder.
 *
 * Stores: which asset it refers to (shortId/uuid — NOT re-derived from the
 * catalog so placement survives metadata changes), the actor's name, its full
 * Transform (position/rotation/scale), and the lifecycle the actor had at save
 * time (IN_SCENE for live scene-tree actors, LOADED for GPU-resident-but-not-
 * placed ones).
 *
 * DESIGN DECISION (Section 2 invariant): the stored lifecycle is informational
 * ONLY. GPU load state does not persist, so on project open every catalog entry
 * is restored as UNLOADED regardless of what this file says (see
 * ProjectManager.openProject). The field is kept so the file tells you what the
 * scene looked like at save time.
 */
public record ActorPlacement(
        String shortId,
        String uuid,
        String name,
        float posX, float posY, float posZ,
        float rotX, float rotY, float rotZ,
        float sclX, float sclY, float sclZ,
        String lifecycle) {

    public Transform toTransform() {
        return new Transform()
                .position(posX, posY, posZ)
                .rotation(rotX, rotY, rotZ)
                .scale(sclX, sclY, sclZ);
    }

    public static ActorPlacement fromActor(Wardrobe.Actor actor, Wardrobe.Lifecycle lifecycle) {
        Transform t = actor.transform();
        Vector3f p = t.position();
        Vector3f r = t.rotation();
        Vector3f s = t.scale();
        return new ActorPlacement(
                actor.shortId(), actor.uuid(), actor.name(),
                p.x, p.y, p.z,
                r.x, r.y, r.z,
                s.x, s.y, s.z,
                lifecycle.name());
    }

    public void save(Path file) throws IOException {
        List<String> lines = List.of(
                shortId, uuid, name,
                String.valueOf(posX), String.valueOf(posY), String.valueOf(posZ),
                String.valueOf(rotX), String.valueOf(rotY), String.valueOf(rotZ),
                String.valueOf(sclX), String.valueOf(sclY), String.valueOf(sclZ),
                lifecycle == null ? "" : lifecycle);
        Files.write(file, lines);
    }

    public static ActorPlacement load(Path file) {
        try {
            List<String> lines = Files.readAllLines(file);
            if (lines.size() < 10) return null;
            return new ActorPlacement(
                    lines.get(0).trim(), lines.get(1).trim(), lines.get(2).trim(),
                    Float.parseFloat(lines.get(3).trim()),
                    Float.parseFloat(lines.get(4).trim()),
                    Float.parseFloat(lines.get(5).trim()),
                    Float.parseFloat(lines.get(6).trim()),
                    Float.parseFloat(lines.get(7).trim()),
                    Float.parseFloat(lines.get(8).trim()),
                    Float.parseFloat(lines.get(9).trim()),
                    Float.parseFloat(lines.get(10).trim()),
                    Float.parseFloat(lines.get(11).trim()),
                    lines.size() > 12 ? lines.get(12).trim() : "");
        } catch (Exception e) {
            return null;
        }
    }
}
