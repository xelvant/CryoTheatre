package cryotheatre.audience;

import cryotheatre.core.Light;

/** A manually placed scene light. Wraps a core POINT or SPOTLIGHT {@link Light}. */
public class SceneLight extends Wardrobe.Roles {

    private final Light light;

    public SceneLight(Light light) {
        super(light.type == Light.Type.SPOTLIGHT ? "Spotlight" : "Light", Wardrobe.AssetType.LIGHT);
        if (light == null) throw new IllegalArgumentException("light is null");
        if (light.type != Light.Type.POINT && light.type != Light.Type.SPOTLIGHT)
            throw new IllegalArgumentException("SceneLight requires POINT or SPOTLIGHT");
        this.light = light;
    }

    public Light light() {
        return light;
    }

    @Override
    public String kind() {
        return light.type == Light.Type.SPOTLIGHT ? "Spotlight" : "Light";
    }
}
