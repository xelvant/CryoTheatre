package cryotheatre.vulkan;

import cryotheatre.audience.SpotLight;
import cryotheatre.core.Light;
import org.joml.Matrix4f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.List;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class LightingDescriptorSets implements AutoCloseable {
    private final VulkanContext ctx;
    private final long handle;
    private final long pool;

    private static final int LIGHT_UBO_SIZE = 10 * Float.BYTES;
    private final long lightUboHandle;
    private final long lightUboMemory;
    private final ByteBuffer lightUboMapped;

    private static final int LIGHT_VIEW_PROJ_UBO_SIZE = (16 * ShadowMap.cascades() + 4 + 16 * SpotShadowMap.MAX_LAYERS + 4) * Float.BYTES;
    private final long lightViewProjUboHandle;
    private final long lightViewProjUboMemory;
    private final ByteBuffer lightViewProjUboMapped;

    public static final int MAX_PROBES = 4;

    private final long[] probeSamplerImageViews = new long[MAX_PROBES];
    private final long[] probeSamplers = new long[MAX_PROBES];
    private long fallbackProbeImageView;
    private long fallbackProbeSampler;
    private static final int PROBE_META_SIZE = MAX_PROBES * 12 * Float.BYTES;
    private long probeMetaBufferHandle;
    private long probeMetaBufferMemory;
    private ByteBuffer probeMetaMapped;
    private int activeProbeCount = 0;

    public LightingDescriptorSets(VulkanContext ctx, VulkanContext.GBuffer gBuffer,
                                  VulkanContext.DepthBuffer gBufferDepth,
                                  EnvironmentCubemap envCubemap, EnvironmentCubemap.IrradianceMap irradianceMap,
                                  EnvironmentCubemap.PrefilteredEnvMap prefilteredEnvMap,
                                  EnvironmentCubemap.BrdfLutMap brdfLutMap,
                                  ShadowMap shadowMap,
                                  SpotLight spotLight,
                                  SpotShadowMap spotShadowMap) {
        this.ctx = ctx;

        try (MemoryStack stack = stackPush()) {
            // LIGHT UBO
            VkBufferCreateInfo uboInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(LIGHT_UBO_SIZE)
                    .usage(VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            LongBuffer uboHandleBuf = stack.mallocLong(1);
            if (vkCreateBuffer(ctx.device(), uboInfo, null, uboHandleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create light UBO.");
            lightUboHandle = uboHandleBuf.get(0);

            // LIGHT VIEW-PROJ UBO
            VkBufferCreateInfo lvpInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(LIGHT_VIEW_PROJ_UBO_SIZE)
                    .usage(VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            LongBuffer lvpHandleBuf = stack.mallocLong(1);
            if (vkCreateBuffer(ctx.device(), lvpInfo, null, lvpHandleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create light view-proj UBO.");
            lightViewProjUboHandle = lvpHandleBuf.get(0);

            VkBufferCreateInfo probeMetaInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(PROBE_META_SIZE)
                    .usage(VK_BUFFER_USAGE_STORAGE_BUFFER_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            LongBuffer pmHandleBuf = stack.mallocLong(1);
            if (vkCreateBuffer(ctx.device(), probeMetaInfo, null, pmHandleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create probe metadata buffer.");
            probeMetaBufferHandle = pmHandleBuf.get(0);

            VkMemoryRequirements lvpReqs = VkMemoryRequirements.malloc(stack);
            vkGetBufferMemoryRequirements(ctx.device(), lightViewProjUboHandle, lvpReqs);
            VkMemoryAllocateInfo lvpAlloc = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(lvpReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(lvpReqs.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT));
            LongBuffer lvpMemBuf = stack.mallocLong(1);
            if (vkAllocateMemory(ctx.device(), lvpAlloc, null, lvpMemBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate light view-proj UBO memory.");
            lightViewProjUboMemory = lvpMemBuf.get(0);
            vkBindBufferMemory(ctx.device(), lightViewProjUboHandle, lightViewProjUboMemory, 0);

            PointerBuffer lvpPpData = stack.mallocPointer(1);
            vkMapMemory(ctx.device(), lightViewProjUboMemory, 0, LIGHT_VIEW_PROJ_UBO_SIZE, 0, lvpPpData);
            lightViewProjUboMapped = lvpPpData.getByteBuffer(0, LIGHT_VIEW_PROJ_UBO_SIZE);

            VkMemoryRequirements uboReqs = VkMemoryRequirements.malloc(stack);
            vkGetBufferMemoryRequirements(ctx.device(), lightUboHandle, uboReqs);
            VkMemoryAllocateInfo uboAlloc = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(uboReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(uboReqs.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT));
            LongBuffer uboMemBuf = stack.mallocLong(1);
            if (vkAllocateMemory(ctx.device(), uboAlloc, null, uboMemBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate light UBO memory.");
            lightUboMemory = uboMemBuf.get(0);
            vkBindBufferMemory(ctx.device(), lightUboHandle, lightUboMemory, 0);

            PointerBuffer ppData = stack.mallocPointer(1);
            vkMapMemory(ctx.device(), lightUboMemory, 0, LIGHT_UBO_SIZE, 0, ppData);
            lightUboMapped = ppData.getByteBuffer(0, LIGHT_UBO_SIZE);

            VkMemoryRequirements pmReqs = VkMemoryRequirements.malloc(stack);
            vkGetBufferMemoryRequirements(ctx.device(), probeMetaBufferHandle, pmReqs);
            VkMemoryAllocateInfo pmAlloc = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(pmReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(pmReqs.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT));
            LongBuffer pmMemBuf = stack.mallocLong(1);
            if (vkAllocateMemory(ctx.device(), pmAlloc, null, pmMemBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate probe metadata memory.");
            probeMetaBufferMemory = pmMemBuf.get(0);
            vkBindBufferMemory(ctx.device(), probeMetaBufferHandle, probeMetaBufferMemory, 0);

            PointerBuffer pmPpData = stack.mallocPointer(1);
            vkMapMemory(ctx.device(), probeMetaBufferMemory, 0, PROBE_META_SIZE, 0, pmPpData);
            probeMetaMapped = pmPpData.getByteBuffer(0, PROBE_META_SIZE);

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(4, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT).descriptorCount(4);
            poolSizes.get(1).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(2);
            poolSizes.get(2).type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(3);
            poolSizes.get(3).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(21);

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                    .pPoolSizes(poolSizes)
                    .maxSets(1);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateDescriptorPool(ctx.device(), poolInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create lighting descriptor pool.");
            pool = handleBuf.get(0);

            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(pool)
                    .pSetLayouts(stack.longs(sharedLayoutHandle(ctx)));

            handleBuf.clear();
            if (vkAllocateDescriptorSets(ctx.device(), allocInfo, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate lighting descriptor set.");
            handle = handleBuf.get(0);

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(13, stack);

            long[] gbufferViews = { gBuffer.albedoView(), gBuffer.normalView(), gBuffer.positionView() };
            for (int i = 0; i < 3; i++) {
                VkDescriptorImageInfo.Buffer imgInfo = VkDescriptorImageInfo.calloc(1, stack)
                        .imageView(gbufferViews[i])
                        .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
                writes.get(i)
                        .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                        .dstSet(handle).dstBinding(i)
                        .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                        .descriptorCount(1).pImageInfo(imgInfo);
            }

            VkDescriptorBufferInfo.Buffer uboBufferInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(lightUboHandle).offset(0).range(LIGHT_UBO_SIZE);

            writes.get(3)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(3)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1).pBufferInfo(uboBufferInfo);

            VkDescriptorBufferInfo.Buffer ssboBufferInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(spotLight.pointLightBufferHandle()).offset(0).range(spotLight.pointLightBufferRange());

            writes.get(4)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(4)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1).pBufferInfo(ssboBufferInfo);

            VkDescriptorImageInfo.Buffer depthInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(gBufferDepth.imageView())
                    .imageLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);

            writes.get(5)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(5)
                    .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                    .descriptorCount(1).pImageInfo(depthInfo);

            VkDescriptorImageInfo.Buffer skyboxInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(envCubemap.imageView())
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .sampler(envCubemap.sampler());
            writes.get(6)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(6)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(skyboxInfo);

            VkDescriptorImageInfo.Buffer irradianceInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(irradianceMap.imageView())
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .sampler(irradianceMap.sampler());
            writes.get(7)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(7)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(irradianceInfo);

            VkDescriptorImageInfo.Buffer prefilteredInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(prefilteredEnvMap.imageView())
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .sampler(prefilteredEnvMap.sampler());
            writes.get(8)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(8)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(prefilteredInfo);

            VkDescriptorImageInfo.Buffer brdfLutInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(brdfLutMap.imageView())
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .sampler(brdfLutMap.sampler());
            writes.get(9)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(9)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(brdfLutInfo);

            VkDescriptorImageInfo.Buffer shadowMapInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(shadowMap.imageView())
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .sampler(shadowMap.sampler());
            writes.get(10)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(10)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(shadowMapInfo);

            VkDescriptorBufferInfo.Buffer lvpBufferInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(lightViewProjUboHandle).offset(0).range(LIGHT_VIEW_PROJ_UBO_SIZE);
            writes.get(11)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(11)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1).pBufferInfo(lvpBufferInfo);

            // Binding 12: reflection probe cubemaps (4 array elements)
            VkDescriptorImageInfo.Buffer probeInfo = VkDescriptorImageInfo.calloc(MAX_PROBES, stack);
            for (int i = 0; i < MAX_PROBES; i++) {
                probeInfo.get(i)
                        .imageView(prefilteredEnvMap.imageView())
                        .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                        .sampler(prefilteredEnvMap.sampler());
            }
            writes.get(12)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(12)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(MAX_PROBES).pImageInfo(probeInfo);

            vkUpdateDescriptorSets(ctx.device(), writes, null);

            // Binding 16: probe metadata SSBO (separate write, non-contiguous binding)
            VkWriteDescriptorSet.Buffer metaWrites = VkWriteDescriptorSet.calloc(1, stack);
            VkDescriptorBufferInfo.Buffer probeMetaInfo2 = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(probeMetaBufferHandle).offset(0).range(PROBE_META_SIZE);
            metaWrites.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(16)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1).pBufferInfo(probeMetaInfo2);
            vkUpdateDescriptorSets(ctx.device(), metaWrites, null);

            // Binding 17: spotlight SSBO
            VkWriteDescriptorSet.Buffer spotWrites = VkWriteDescriptorSet.calloc(2, stack);
            VkDescriptorBufferInfo.Buffer spotSsboInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(spotLight.spotLightBufferHandle()).offset(0).range(spotLight.spotLightBufferRange());
            spotWrites.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(17)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1).pBufferInfo(spotSsboInfo);

            // Binding 18: spot shadow map (2D array sampler)
            VkDescriptorImageInfo.Buffer spotShadowInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(spotShadowMap.imageView())
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .sampler(spotShadowMap.sampler());
            spotWrites.get(1)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(18)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(spotShadowInfo);

            vkUpdateDescriptorSets(ctx.device(), spotWrites, null);
        }
    }

    public void update(SpotLight spotLight) {
        Light dir = spotLight.directionalLight();
        lightUboMapped.putFloat(0, dir.direction().x);
        lightUboMapped.putFloat(4, dir.direction().y);
        lightUboMapped.putFloat(8, dir.direction().z);
        lightUboMapped.putFloat(12, 0f);
        lightUboMapped.putFloat(16, dir.color().x);
        lightUboMapped.putFloat(20, dir.color().y);
        lightUboMapped.putFloat(24, dir.color().z);
        lightUboMapped.putFloat(28, dir.intensity());
        lightUboMapped.putInt(32, spotLight.pointLightCount());
        lightUboMapped.putInt(36, spotLight.spotLightCount());
    }

    public void updatePointLightShadows(PointLightShadows pls, long fallbackImageView, long fallbackSampler) {
        try (MemoryStack stack = stackPush()) {
            VkDescriptorImageInfo.Buffer info = VkDescriptorImageInfo.calloc(8, stack);
            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);

            for (int i = 0; i < PointLightShadows.MAX_SHADOW_MAPS; i++) {
                info.get(i)
                        .imageView(pls.cubeView(i))
                        .sampler(pls.sampler())
                        .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            }

            write.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(13)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(PointLightShadows.MAX_SHADOW_MAPS)
                    .pImageInfo(info);

            vkUpdateDescriptorSets(ctx.device(), write, null);
        }
    }

    public void updateProbes(List<ReflectionProbe> activeProbes) {
        activeProbeCount = Math.min(activeProbes.size(), MAX_PROBES);
        for (int i = 0; i < MAX_PROBES; i++) {
            int base = i * 48; // 12 floats * 4 bytes
            if (i < activeProbeCount) {
                ReflectionProbe p = activeProbes.get(i);
                probeMetaMapped.putFloat(base, p.x());
                probeMetaMapped.putFloat(base + 4, p.y());
                probeMetaMapped.putFloat(base + 8, p.z());
                probeMetaMapped.putFloat(base + 12, 1.0f);
                probeMetaMapped.putFloat(base + 16, p.boxMinX());
                probeMetaMapped.putFloat(base + 20, p.boxMinY());
                probeMetaMapped.putFloat(base + 24, p.boxMinZ());
                probeMetaMapped.putFloat(base + 28, 0);
                probeMetaMapped.putFloat(base + 32, p.boxMaxX());
                probeMetaMapped.putFloat(base + 36, p.boxMaxY());
                probeMetaMapped.putFloat(base + 40, p.boxMaxZ());
                probeMetaMapped.putFloat(base + 44, 0);
            } else {
                probeMetaMapped.putFloat(base + 12, -1.0f);
            }
        }
    }

    public void bindProbeCubemap(int slot, EnvironmentCubemap.PrefilteredEnvMap fallback,
                                 long imageView, long sampler) {
        if (slot < 0 || slot >= MAX_PROBES) return;
        try (MemoryStack stack = stackPush()) {
            VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(imageView)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .sampler(sampler);

            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);
            write.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(12).dstArrayElement(slot)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(imageInfo);

            vkUpdateDescriptorSets(ctx.device(), write, null);
        }
    }

    public void clearProbeSlot(int slot, EnvironmentCubemap.PrefilteredEnvMap globalFallback) {
        bindProbeCubemap(slot, globalFallback, globalFallback.imageView(), globalFallback.sampler());
    }

    public void updateLightViewProj(Matrix4f lightViewProj) {
        Matrix4f[] matrices = { lightViewProj, lightViewProj, lightViewProj, lightViewProj };
        float[] splits = { 250.0f, 250.0f, 250.0f, 250.0f };
        updateShadowCascades(matrices, splits);
    }

    public void updateShadowCascades(Matrix4f[] lightViewProj, float[] cascadeSplits) {
        int cascades = Math.min(ShadowMap.cascades(), lightViewProj.length);
        for (int i = 0; i < cascades; i++) {
            lightViewProj[i].get(i * 16 * Float.BYTES, lightViewProjUboMapped);
        }
        int splitOffset = 16 * ShadowMap.cascades() * Float.BYTES;
        for (int i = 0; i < ShadowMap.cascades(); i++) {
            float split = i < cascadeSplits.length ? cascadeSplits[i] : cascadeSplits[cascadeSplits.length - 1];
            lightViewProjUboMapped.putFloat(splitOffset + i * Float.BYTES, split);
        }
    }

    public void updateSpotShadowData(SpotLight spotLight) {
        int matrixOffset = (16 * ShadowMap.cascades() + 4) * Float.BYTES;
        int layerOffset = matrixOffset + 16 * SpotShadowMap.MAX_LAYERS * Float.BYTES;
        for (int i = 0; i < SpotShadowMap.MAX_LAYERS; i++) {
            if (i < spotLight.spotLightCount()) {
                spotLight.spotLightViewProj(i).get(matrixOffset + i * 16 * Float.BYTES, lightViewProjUboMapped);
                lightViewProjUboMapped.putFloat(layerOffset + i * Float.BYTES,
                        Float.intBitsToFloat(spotLight.spotShadowMapIndex(i)));
            } else {
                lightViewProjUboMapped.putFloat(layerOffset + i * Float.BYTES, Float.intBitsToFloat(-1));
            }
        }
    }

    public static long sharedLayoutHandle(VulkanContext ctx) {
        return SharedLayout.get(ctx);
    }
    public long lightUboHandleForCapture() { return lightUboHandle; }
    public static final int LIGHT_UBO_SIZE_PUBLIC = LIGHT_UBO_SIZE;
    public long lightViewProjUboHandleForVolumetrics() { return lightViewProjUboHandle; }
    public static final int LIGHT_VIEW_PROJ_UBO_SIZE_PUBLIC = LIGHT_VIEW_PROJ_UBO_SIZE;

    public long handle() { return handle; }

    private static final class SharedLayout {
        private static long handle = VK_NULL_HANDLE;

        static long get(VulkanContext ctx) {
            if (handle != VK_NULL_HANDLE) return handle;
            try (MemoryStack stack = stackPush()) {
                VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(19, stack);
                for (int i = 0; i < 3; i++) {
                    bindings.get(i)
                            .binding(i)
                            .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                            .descriptorCount(1)
                            .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                }
                bindings.get(3)
                        .binding(3)
                        .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(4)
                        .binding(4)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(5)
                        .binding(5)
                        .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(6)
                        .binding(6)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(7)
                        .binding(7)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(8)
                        .binding(8)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(9)
                        .binding(9)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(10)
                        .binding(10)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(11)
                        .binding(11)
                        .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(12)
                        .binding(12)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(4)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(13)
                        .binding(13)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(8)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(14)
                        .binding(14)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(15)
                        .binding(15)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(16)
                        .binding(16)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(17)
                        .binding(17)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(18)
                        .binding(18)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);

                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create lighting descriptor set layout.");
                handle = handleBuf.get(0);
                return handle;
            }
        }

        static void close(VulkanContext ctx) {
            if (handle != VK_NULL_HANDLE) {
                vkDestroyDescriptorSetLayout(ctx.device(), handle, null);
                handle = VK_NULL_HANDLE;
            }
        }
    }

    @Override
    public void close() {
        vkUnmapMemory(ctx.device(), lightViewProjUboMemory);
        vkDestroyBuffer(ctx.device(), lightViewProjUboHandle, null);
        vkFreeMemory(ctx.device(), lightViewProjUboMemory, null);
        vkUnmapMemory(ctx.device(), lightUboMemory);
        vkDestroyBuffer(ctx.device(), lightUboHandle, null);
        vkFreeMemory(ctx.device(), lightUboMemory, null);
        vkUnmapMemory(ctx.device(), probeMetaBufferMemory);
        vkDestroyBuffer(ctx.device(), probeMetaBufferHandle, null);
        vkFreeMemory(ctx.device(), probeMetaBufferMemory, null);
        try (MemoryStack stack = stackPush()) {
            vkFreeDescriptorSets(ctx.device(), pool, stack.longs(handle));
        }
        vkDestroyDescriptorPool(ctx.device(), pool, null);
        SharedLayout.close(ctx);
    }
}
