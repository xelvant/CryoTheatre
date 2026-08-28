package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class ReduceDescriptorSet implements AutoCloseable {
    private final VulkanContext ctx;
    private final long handle;
    private final long pool;

    public ReduceDescriptorSet(VulkanContext ctx) {
        this.ctx = ctx;

        try (MemoryStack stack = stackPush()) {
            VkDescriptorPoolSize.Buffer poolSize = VkDescriptorPoolSize.calloc(1, stack)
                    .type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(2);

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                    .pPoolSizes(poolSize)
                    .maxSets(1);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateDescriptorPool(ctx.device(), poolInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create reduce descriptor pool.");
            pool = handleBuf.get(0);

            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(pool)
                    .pSetLayouts(stack.longs(sharedLayoutHandle(ctx)));

            handleBuf.clear();
            if (vkAllocateDescriptorSets(ctx.device(), allocInfo, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate reduce descriptor set.");
            handle = handleBuf.get(0);

            VkDescriptorBufferInfo.Buffer histInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(ctx.histogramBuffer())
                    .offset(0)
                    .range(256L * Integer.BYTES);

            VkDescriptorBufferInfo.Buffer lumInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(ctx.luminanceBuffer())
                    .offset(0)
                    .range(Float.BYTES);

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(2, stack);
            writes.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1).pBufferInfo(histInfo);
            writes.get(1)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1).pBufferInfo(lumInfo);

            vkUpdateDescriptorSets(ctx.device(), writes, null);
        }
    }

    public static long sharedLayoutHandle(VulkanContext ctx) {
        return SharedLayout.get(ctx);
    }

    public long handle() { return handle; }

    private static final class SharedLayout {
        private static long handle = VK_NULL_HANDLE;

        static long get(VulkanContext ctx) {
            if (handle != VK_NULL_HANDLE) return handle;
            try (MemoryStack stack = stackPush()) {
                VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(2, stack);
                bindings.get(0)
                        .binding(0)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
                bindings.get(1)
                        .binding(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);

                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create reduce descriptor set layout.");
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
            vkFreeDescriptorSets(ctx.device(), pool, stack.longs(handle));
        }
        vkDestroyDescriptorPool(ctx.device(), pool, null);
        SharedLayout.close(ctx);
    }
}