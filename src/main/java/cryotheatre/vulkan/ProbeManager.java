package cryotheatre.vulkan;

import cryotheatre.core.Renderer;
import org.joml.Vector3f;

import java.util.*;

public final class ProbeManager {
    private final List<ReflectionProbe> probes = new ArrayList<>();
    private int recapturesPerTick = 2; // budget: how many probes get recaptured per tick, tune as needed
    private float maxRecaptureDistance = 200.0f; // probes farther than this from the camera are skipped regardless of dirty state

    public ReflectionProbe register(ReflectionProbe probe) {
        probes.add(probe);
        return probe;
    }

    public void unregister(ReflectionProbe probe) {
        probes.remove(probe);
    }

    public List<ReflectionProbe> probes() {
        return Collections.unmodifiableList(probes);
    }

    /**
     * Call once per tick/frame. Cameras/frustum info is used purely for gating recapture cost,
     * not for anything rendering-critical — a probe simply not being visible this tick just
     * means its recapture is deferred, not skipped forever.
     */
    public void tick(Renderer renderer, Vector3f cameraPos, boolean[] visibilityByIndex) {
        List<ReflectionProbe> candidates = new ArrayList<>();
        for (ReflectionProbe probe : probes) {
            if (!probe.isDirty()) continue;

            float dist = distance(probe, cameraPos);
            if (dist > maxRecaptureDistance) continue; // range cap — too far to bother

            candidates.add(probe);
        }

        // sort by priority descending, then by distance ascending (closer = more urgent among equal priority)
        candidates.sort((a, b) -> {
            int priorityCompare = Float.compare(b.priority(), a.priority());
            if (priorityCompare != 0) return priorityCompare;
            return Float.compare(distance(a, cameraPos), distance(b, cameraPos));
        });

        int processed = 0;
        for (ReflectionProbe probe : candidates) {
            if (processed >= recapturesPerTick) break;

            renderer.captureProbe(probe);
            renderer.prefilterProbe(probe);
            processed++;
        }
    }

    public List<ReflectionProbe> selectActiveProbes(Vector3f cameraPos) {
        List<ReflectionProbe> eligible = new ArrayList<>();
        for (ReflectionProbe probe : probes) {
            if (probe.hasBeenCapturedOnce()) eligible.add(probe);
        }

        eligible.sort(Comparator.comparingDouble(p -> distance(p, cameraPos)));

        int limit = Math.min(eligible.size(), cryotheatre.vulkan.LightingDescriptorSets.MAX_PROBES);
        return eligible.subList(0, limit);
    }

    private float distance(ReflectionProbe probe, Vector3f cameraPos) {
        float dx = probe.x() - cameraPos.x;
        float dy = probe.y() - cameraPos.y;
        float dz = probe.z() - cameraPos.z;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public void setRecapturesPerTick(int n) { recapturesPerTick = n; }
    public void setMaxRecaptureDistance(float d) { maxRecaptureDistance = d; }

    public void close() {
        for (ReflectionProbe probe : probes) probe.close();
        probes.clear();
    }
}