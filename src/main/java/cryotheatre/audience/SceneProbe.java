package cryotheatre.audience;

import cryotheatre.vulkan.ReflectionProbe;

/** A manually placed reflection probe. Wraps a {@link ReflectionProbe}. */
public class SceneProbe extends Wardrobe.Roles {

    private final ReflectionProbe probe;

    public SceneProbe(ReflectionProbe probe) {
        super("Reflection Probe", Wardrobe.AssetType.PROBE);
        if (probe == null) throw new IllegalArgumentException("probe is null");
        this.probe = probe;
    }

    public ReflectionProbe probe() {
        return probe;
    }

    @Override
    public String kind() {
        return "Reflection Probe";
    }
}
