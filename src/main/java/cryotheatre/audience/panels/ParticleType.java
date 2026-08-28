package cryotheatre.audience.panels;

import cryotheatre.vulkan.GpuTexture;

/**
 * A baked particle type asset: a source Actor converted into an octahedral-billboard atlas.
 * Not an Actor itself and carries no AssetMetadata — sourceActorShortId is a plain string
 * reference to the Wardrobe catalog entry it was baked from, resolved at use-time rather
 * than held live, since the source can be deleted/changed independently of this asset.
 * Multiple ParticleTypes may reference the same source Actor.
 * <p>
 * Fields are kept flat and serialization-friendly (no engine handles beyond the optional
 * baked GpuTexture) so this can be persisted by ProjectManager later without redesign.
 */
public class ParticleType {

    public String displayName;
    public String sourceActorShortId; // null until an actor is assigned

    // BAKE SETTINGS (user-tunable, power-of-2 angle count)
    public int angleCount = 4;
    public int bakeResolution = 128;

    // BAKE OUTPUT — null until baked
    public GpuTexture atlasTexture;
    public int bakedAngleCount = 0;
    public int bakedResolution = 0;
    public float[] hemisphereDirections; // flattened vec3s, length = bakedAngleCount * 3
    public float[] atlasUvBounds;        // flattened vec4s (u0,v0,u1,v1) per angle, length = bakedAngleCount * 4

    public ParticleType(String displayName) {
        this.displayName = displayName;
    }

    public boolean hasSourceActor() {
        return sourceActorShortId != null;
    }

    public boolean isBaked() {
        return atlasTexture != null;
    }
}