package cryotheatre.audience;

import cryotheatre.core.Light;
import cryotheatre.main.Iteration;
import cryotheatre.vulkan.Buffer;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.vulkan.VK10.*;

public final class SpotLight implements AutoCloseable {

    private static final int FLOATS_PER_LIGHT = 12;
    private static final int POINT_LIGHT_STRIDE = FLOATS_PER_LIGHT * Float.BYTES;
    private static final int MAX_POINT_LIGHTS = 256;

    // Spotlight struct: position(3) + coneCos(1) + direction(3) + radius(1) + color(3) + intensity(1) = 12 floats
    private static final int FLOATS_PER_SPOT = 12;
    private static final int SPOT_LIGHT_STRIDE = FLOATS_PER_SPOT * Float.BYTES;
    private static final int MAX_SPOT_LIGHTS = 16;

    private final Iteration engine;
    private Buffer pointLightBuffer;
    private int pointLightCapacity;
    private Buffer spotLightBuffer;
    private int spotLightCapacity;

    private Light directionalLight;
    private final List<Light> pointLights = new ArrayList<>();
    private final List<Light> spotLights = new ArrayList<>();

    // Shadow assignment: set by Renderer before upload()
    private final int[] shadowMapIndices;
    private final float[] shadowBiases;

    // Spotlight shadow assignment
    private final int[] spotShadowMapIndices;
    private final float[] spotShadowBiases;

    // Per-spotlight lightViewProj matrices (computed by Renderer)
    private final Matrix4f[] spotLightViewProjs = new Matrix4f[MAX_SPOT_LIGHTS];

    public SpotLight(Iteration engine) {
        this.engine = engine;
        this.pointLightCapacity = 16;
        allocatePointLightBuffer(pointLightCapacity);
        this.spotLightCapacity = 4;
        allocateSpotLightBuffer(spotLightCapacity);
        this.shadowMapIndices = new int[MAX_POINT_LIGHTS];
        this.shadowBiases = new float[MAX_POINT_LIGHTS];
        for (int i = 0; i < MAX_POINT_LIGHTS; i++) {
            shadowMapIndices[i] = -1;
            shadowBiases[i] = 0.005f;
        }
        this.spotShadowMapIndices = new int[MAX_SPOT_LIGHTS];
        this.spotShadowBiases = new float[MAX_SPOT_LIGHTS];
        for (int i = 0; i < MAX_SPOT_LIGHTS; i++) {
            spotShadowMapIndices[i] = -1;
            spotShadowBiases[i] = 0.005f;
            spotLightViewProjs[i] = new Matrix4f();
        }
        directionalLight = Light.sun().intensity(0.0f);
    }

    private void allocatePointLightBuffer(int capacity) {
        long size = (long) capacity * POINT_LIGHT_STRIDE;
        pointLightBuffer = new Buffer(engine.vulkan, size,
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    }

    private void allocateSpotLightBuffer(int capacity) {
        long size = (long) capacity * SPOT_LIGHT_STRIDE;
        spotLightBuffer = new Buffer(engine.vulkan, size,
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    }

    public void setDirectionalLight(Light light) {
        if (light.type != Light.Type.DIRECTIONAL)
            throw new IllegalArgumentException("Expected DIRECTIONAL light");
        this.directionalLight = light;
    }

    public Light directionalLight() { return directionalLight; }

    public void addPointLight(Light light) {
        if (light.type != Light.Type.POINT)
            throw new IllegalArgumentException("Expected POINT light");
        pointLights.add(light);
    }

    public void removePointLight(Light light) {
        pointLights.remove(light);
    }

    public void clearPointLights() {
        pointLights.clear();
    }

    public int pointLightCount() { return pointLights.size(); }
    public Light pointLight(int index) { return pointLights.get(index); }
    public List<Light> pointLightList() { return pointLights; }

    public void addSpotLight(Light light) {
        if (light.type != Light.Type.SPOTLIGHT)
            throw new IllegalArgumentException("Expected SPOTLIGHT");
        spotLights.add(light);
    }

    public void removeSpotLight(Light light) {
        spotLights.remove(light);
    }

    public void clearSpotLights() {
        spotLights.clear();
    }

    public int spotLightCount() { return spotLights.size(); }
    public Light spotLight(int index) { return spotLights.get(index); }
    public List<Light> spotLightList() { return spotLights; }

    public void setShadowMapIndex(int listIndex, int shadowIndex) {
        shadowMapIndices[listIndex] = shadowIndex;
    }

    public void setShadowBias(int listIndex, float bias) {
        shadowBiases[listIndex] = bias;
    }

    public void setSpotShadowMapIndex(int listIndex, int shadowIndex) {
        spotShadowMapIndices[listIndex] = shadowIndex;
    }

    public void setSpotShadowBias(int listIndex, float bias) {
        spotShadowBiases[listIndex] = bias;
    }

    public Matrix4f spotLightViewProj(int index) { return spotLightViewProjs[index]; }
    public int spotShadowMapIndex(int index) { return spotShadowMapIndices[index]; }

    public void upload() {
        // Point lights
        int plCount = pointLights.size();
        if (plCount > 0) {
            if (plCount > pointLightCapacity) {
                pointLightCapacity = Math.max(plCount, pointLightCapacity * 2);
                pointLightBuffer.close();
                allocatePointLightBuffer(pointLightCapacity);
            }
            float[] data = new float[plCount * FLOATS_PER_LIGHT];
            for (int i = 0; i < plCount; i++) {
                Light l = pointLights.get(i);
                int base = i * FLOATS_PER_LIGHT;
                Vector3f pos = l.position();
                Vector3f col = l.color();
                data[base]     = pos.x;
                data[base + 1] = pos.y;
                data[base + 2] = pos.z;
                data[base + 3] = l.radius();
                data[base + 4] = col.x;
                data[base + 5] = col.y;
                data[base + 6] = col.z;
                data[base + 7] = l.intensity();
                data[base + 8] = Float.intBitsToFloat(shadowMapIndices[i]);
                data[base + 9] = shadowBiases[i];
                data[base + 10] = 0f;
                data[base + 11] = 0f;
            }
            try (Buffer staging = new Buffer(engine.vulkan, (long) data.length * Float.BYTES,
                    VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
                staging.upload(data);
                pointLightBuffer.copyFrom(staging);
            }
        }

        // Spotlights
        int slCount = spotLights.size();
        if (slCount > 0) {
            if (slCount > spotLightCapacity) {
                spotLightCapacity = Math.max(slCount, spotLightCapacity * 2);
                spotLightBuffer.close();
                allocateSpotLightBuffer(spotLightCapacity);
            }
            float[] data = new float[slCount * FLOATS_PER_SPOT];
            for (int i = 0; i < slCount; i++) {
                Light l = spotLights.get(i);
                l.recomputeDirectionFromLocator();
                int base = i * FLOATS_PER_SPOT;
                Vector3f pos = l.position();
                Vector3f dir = l.direction();
                Vector3f col = l.color();
                data[base]     = pos.x;
                data[base + 1] = pos.y;
                data[base + 2] = pos.z;
                data[base + 3] = l.coneAngleCos();
                data[base + 4] = dir.x;
                data[base + 5] = dir.y;
                data[base + 6] = dir.z;
                data[base + 7] = l.radius();
                data[base + 8] = col.x;
                data[base + 9] = col.y;
                data[base + 10] = col.z;
                data[base + 11] = l.intensity();
            }
            try (Buffer staging = new Buffer(engine.vulkan, (long) data.length * Float.BYTES,
                    VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
                staging.upload(data);
                spotLightBuffer.copyFrom(staging);
            }
        }
    }

    public long pointLightBufferHandle() { return pointLightBuffer.handle(); }
    public long pointLightBufferRange() { return (long) pointLightCapacity * POINT_LIGHT_STRIDE; }
    public long spotLightBufferHandle() { return spotLightBuffer.handle(); }
    public long spotLightBufferRange() { return (long) spotLightCapacity * SPOT_LIGHT_STRIDE; }

    @Override
    public void close() {
        pointLightBuffer.close();
        spotLightBuffer.close();
    }
}
