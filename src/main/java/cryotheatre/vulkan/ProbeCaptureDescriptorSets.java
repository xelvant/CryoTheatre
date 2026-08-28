package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class ProbeCaptureDescriptorSets implements AutoCloseable {
    private final VulkanContext ctx;
    private final long handle;
    private final long ownerPool;

    public ProbeCaptureDescriptorSets(VulkanContext ctx, GpuTexture diffuseTexture,
                                      long lightUboHandle, long lightUboRange,
                                      EnvironmentCubemap.IrradianceMap irradianceMap) {
        this.ctx = ctx;
        this.ownerPool = SharedPool.acquire(ctx);
        long layout = SharedLayout.get(ctx);

        try (MemoryStack stack = stackPush()) {
            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(ownerPool)
                    .pSetLayouts(stack.longs(layout));

            LongBuffer setHandle = stack.mallocLong(1);
            if (vkAllocateDescriptorSets(ctx.device(), allocInfo, setHandle) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate probe capture descriptor set.");
            handle = setHandle.get(0);

            VkDescriptorImageInfo.Buffer diffuseInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(diffuseTexture.imageView())
                    .sampler(diffuseTexture.sampler());

            VkDescriptorBufferInfo.Buffer lightInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(lightUboHandle).offset(0).range(lightUboRange);

            VkDescriptorImageInfo.Buffer irradianceInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(irradianceMap.imageView())
                    .sampler(irradianceMap.sampler());

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(3, stack);
            writes.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(diffuseInfo);
            writes.get(1)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1).pBufferInfo(lightInfo);
            writes.get(2)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(2)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(irradianceInfo);

            vkUpdateDescriptorSets(ctx.device(), writes, null);
        }
    }

    public long handle() { return handle; }
    public void updateDiffuse(GpuTexture diffuseTexture) {
        try (MemoryStack stack = stackPush()) {
            VkDescriptorImageInfo.Buffer diffuseInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(diffuseTexture.imageView())
                    .sampler(diffuseTexture.sampler());

            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);
            write.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(diffuseInfo);

            vkUpdateDescriptorSets(ctx.device(), write, null);
        }
    }
    public static long sharedLayoutHandle(VulkanContext ctx) { return SharedLayout.get(ctx); }
    public static void closeSharedResources(VulkanContext ctx) {
        SharedPool.closeAll(ctx);
        SharedLayout.close(ctx);
    }

    private static final class SharedPool {
        private static final int CHUNK_SIZE = 256;
        private static final List<Long> pools = new ArrayList<>();
        private static int usedInCurrentPool = CHUNK_SIZE;

        static long acquire(VulkanContext ctx) {
            if (usedInCurrentPool >= CHUNK_SIZE) {
                pools.add(createPool(ctx));
                usedInCurrentPool = 0;
            }
            usedInCurrentPool++;
            return pools.get(pools.size() - 1);
        }

        private static long createPool(VulkanContext ctx) {
            try (MemoryStack stack = stackPush()) {
                VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
                poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(CHUNK_SIZE * 2); // diffuse + irradiance
                poolSizes.get(1).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(CHUNK_SIZE);

                VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                        .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                        .pPoolSizes(poolSizes)
                        .maxSets(CHUNK_SIZE);

                LongBuffer poolBuf = stack.mallocLong(1);
                if (vkCreateDescriptorPool(ctx.device(), poolInfo, null, poolBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create probe capture descriptor pool chunk.");
                return poolBuf.get(0);
            }
        }

        static void closeAll(VulkanContext ctx) {
            for (long pool : pools) vkDestroyDescriptorPool(ctx.device(), pool, null);
            pools.clear();
            usedInCurrentPool = CHUNK_SIZE;
        }
    }

    private static final class SharedLayout {
        private static long handle = VK_NULL_HANDLE;

        static long get(VulkanContext ctx) {
            if (handle != VK_NULL_HANDLE) return handle;
            try (MemoryStack stack = stackPush()) {
                VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(3, stack);
                bindings.get(0).binding(0).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(1).binding(1).descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(2).binding(2).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);

                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create probe capture descriptor set layout.");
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
        try (MemoryStack stack = stackPush()) {
            vkFreeDescriptorSets(ctx.device(), ownerPool, stack.longs(handle));
        }
    }
}
