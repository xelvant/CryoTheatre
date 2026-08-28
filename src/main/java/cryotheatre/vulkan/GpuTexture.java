package cryotheatre.vulkan;

import org.joml.Vector3f;

public interface GpuTexture extends AutoCloseable {

    default boolean hasAlpha() { return false; }

    long imageView();

    long sampler();

    default Vector3f averageColor() {
        return new Vector3f(1.0f, 1.0f, 1.0f);
    }

    @Override
    void close();
}
