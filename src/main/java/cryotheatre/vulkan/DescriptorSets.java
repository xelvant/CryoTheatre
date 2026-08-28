package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class DescriptorSets implements AutoCloseable {
    private final VulkanContext ctx;
    private final long handle;
    private final long ownerPool;

    // INIT ------------------------------------------------------------------------------------------------------------

    public DescriptorSets(VulkanContext ctx,
                          GpuTexture texture,
                          GpuTexture normalTexture,
                          GpuTexture roughnessTexture,
                          GpuTexture metallicTexture,
                          GraphicsPipeline.CameraUniformBuffer cameraUbo) {
        this.ctx = ctx;
        this.ownerPool = SharedPool.acquire(ctx);
        long layout = SharedLayout.get(ctx);

        try (MemoryStack stack = stackPush()) {
            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(ownerPool)
                    .pSetLayouts(stack.longs(layout));

            LongBuffer setHandle = stack.mallocLong(1);
            int result = vkAllocateDescriptorSets(ctx.device(), allocInfo, setHandle);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to allocate descriptor set. VkResult: " + result);
            }
            handle = setHandle.get(0);

            VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(texture.imageView())
                    .sampler(texture.sampler());

            VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(cameraUbo.handle())
                    .offset(0)
                    .range(32 * Float.BYTES);

            VkDescriptorImageInfo.Buffer normalInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(normalTexture.imageView())
                    .sampler(normalTexture.sampler());
            VkDescriptorImageInfo.Buffer roughnessInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(roughnessTexture.imageView())
                    .sampler(roughnessTexture.sampler());

            VkDescriptorImageInfo.Buffer metallicInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(metallicTexture.imageView())
                    .sampler(metallicTexture.sampler());

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(5, stack);
            writes.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(imageInfo);
            writes.get(1)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1).pBufferInfo(bufferInfo);
            writes.get(2)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(2)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(roughnessInfo);
            writes.get(3)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(3)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(metallicInfo);
            writes.get(4)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(4)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(normalInfo);

            vkUpdateDescriptorSets(ctx.device(), writes, null);
        }
    }

    // PUBLIC METHODS --------------------------------------------------------------------------------------------------

    public long handle() {return handle;}
    public void updateTextures(GpuTexture texture, GpuTexture normalTexture, GpuTexture roughnessTexture, GpuTexture metallicTexture) {
        try (MemoryStack stack = stackPush()) {
            VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(texture.imageView())
                    .sampler(texture.sampler());
            VkDescriptorImageInfo.Buffer normalInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(normalTexture.imageView())
                    .sampler(normalTexture.sampler());

            VkDescriptorImageInfo.Buffer roughnessInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(roughnessTexture.imageView())
                    .sampler(roughnessTexture.sampler());
            VkDescriptorImageInfo.Buffer metallicInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(metallicTexture.imageView())
                    .sampler(metallicTexture.sampler());

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(4, stack);
            writes.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(imageInfo);
            writes.get(1)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(2)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(roughnessInfo);
            writes.get(2)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(3)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(metallicInfo);
            writes.get(3)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(4)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(normalInfo);

            vkUpdateDescriptorSets(ctx.device(), writes, null);
        }
    }
    public static long sharedLayoutHandle(VulkanContext ctx) {return SharedLayout.get(ctx);}
    public static void closeSharedResources(VulkanContext ctx) {
        SharedPool.closeAll(ctx);
        SharedLayout.close(ctx);
    }

    // CLASSES & RECORDS -----------------------------------------------------------------------------------------------

    private static final class SharedPool {
        private static final int CHUNK_SIZE = 256;

        private static final List<Long> pools = new ArrayList<>();
        private static int usedInCurrentPool = CHUNK_SIZE;

        static long acquire(VulkanContext ctx) {
            if (usedInCurrentPool >= CHUNK_SIZE) {
                pools.add(createPool(ctx));
                usedInCurrentPool = 0;
                System.out.println("Created descriptor pool chunk #" + pools.size() + " (capacity " + CHUNK_SIZE + ")");
            }
            usedInCurrentPool++;
            return pools.get(pools.size() - 1);
        }

        private static long createPool(VulkanContext ctx) {
            try (MemoryStack stack = stackPush()) {
                VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
                poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(CHUNK_SIZE * 4); // diffuse + roughness + metallic + normal
                poolSizes.get(1).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(CHUNK_SIZE);

                VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                        .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                        .pPoolSizes(poolSizes)
                        .maxSets(CHUNK_SIZE);

                LongBuffer poolBuf = stack.mallocLong(1);
                int result = vkCreateDescriptorPool(ctx.device(), poolInfo, null, poolBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create descriptor pool chunk. VkResult: " + result);
                }
                return poolBuf.get(0);
            }
        }

        static void closeAll(VulkanContext ctx) {
            for (long pool : pools) {
                vkDestroyDescriptorPool(ctx.device(), pool, null);
            }
            pools.clear();
            usedInCurrentPool = CHUNK_SIZE;
        }
    }

    private static final class SharedLayout {
        private static long handle = VK_NULL_HANDLE;

        static long get(VulkanContext ctx) {
            if (handle != VK_NULL_HANDLE) return handle;
            try (MemoryStack stack = stackPush()) {
                VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(5, stack);
                bindings.get(0).binding(0).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(1).binding(1).descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(1).stageFlags(VK_SHADER_STAGE_VERTEX_BIT);
                bindings.get(2).binding(2).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(3).binding(3).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(4).binding(4).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);

                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                int result = vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create shared descriptor set layout. VkResult: " + result);
                }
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
