package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class TransparentDescriptorSets implements AutoCloseable {
    private final VulkanContext ctx;
    private final long handle;
    private final long pool;

    public TransparentDescriptorSets(VulkanContext ctx) {
        this.ctx = ctx;

        try (MemoryStack stack = stackPush()) {
            VkDescriptorPoolSize.Buffer poolSize = VkDescriptorPoolSize.calloc(1, stack)
                    .type(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                    .descriptorCount(7); // was 5

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                    .pPoolSizes(poolSize)
                    .maxSets(1);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateDescriptorPool(ctx.device(), poolInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create transparent descriptor pool.");
            pool = handleBuf.get(0);

            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(pool)
                    .pSetLayouts(stack.longs(sharedLayoutHandle(ctx)));

            handleBuf.clear();
            if (vkAllocateDescriptorSets(ctx.device(), allocInfo, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate transparent descriptor set.");
            handle = handleBuf.get(0);

            long[] momentViews = ctx.momentImageViews();
            long revealView = ctx.revealImageView();
            long colorAccumView = ctx.colorAccumImageView();
            long depthView = ctx.gBufferDepth.imageView();

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(7, stack);
            for (int i = 0; i < 4; i++) {
                VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1, stack)
                        .imageView(momentViews[i])
                        .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
                writes.get(i)
                        .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                        .dstSet(handle).dstBinding(i)
                        .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                        .descriptorCount(1).pImageInfo(imageInfo);
            }

            writes.get(4)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(4)
                    .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                    .descriptorCount(1)
                    .pImageInfo(VkDescriptorImageInfo.calloc(1, stack)
                            .imageView(revealView).imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));

            writes.get(5)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(5)
                    .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                    .descriptorCount(1)
                    .pImageInfo(VkDescriptorImageInfo.calloc(1, stack)
                            .imageView(colorAccumView).imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));

            writes.get(6)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(6)
                    .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                    .descriptorCount(1)
                    .pImageInfo(VkDescriptorImageInfo.calloc(1, stack)
                            .imageView(depthView).imageLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL));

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
                VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(7, stack);
                for (int i = 0; i < 7; i++) {
                    bindings.get(i)
                            .binding(i)
                            .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                            .descriptorCount(1)
                            .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                }

                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create transparent descriptor set layout.");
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