package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class VolumetricCompositeDescriptorSet implements AutoCloseable {
    private final VulkanContext ctx;
    private final long handle;
    private final long pool;
    private final long sampler; // NEW — for reading hdrColorImageView

    public VolumetricCompositeDescriptorSet(VulkanContext ctx, VulkanContext.DepthBuffer gBufferDepth,
                                            long gBufferPositionView,
                                            long froxelImageView, long froxelSampler) {
        this.ctx = ctx;

        try (MemoryStack stack = stackPush()) {
            // SAMPLER for the HDR lit color image — same pattern as ToneMapDescriptorSet
            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_NEAREST)
                    .minFilter(VK_FILTER_NEAREST)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .anisotropyEnable(false)
                    .borderColor(VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                    .unnormalizedCoordinates(false)
                    .compareEnable(false)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .minLod(0.0f).maxLod(0.0f).mipLodBias(0.0f);
            LongBuffer samplerBuf = stack.mallocLong(1);
            if (vkCreateSampler(ctx.device(), samplerInfo, null, samplerBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create volumetric composite sampler.");
            sampler = samplerBuf.get(0);

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(2);
            poolSizes.get(1).type(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT).descriptorCount(2);

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                    .pPoolSizes(poolSizes)
                    .maxSets(1);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateDescriptorPool(ctx.device(), poolInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create volumetric composite descriptor pool.");
            pool = handleBuf.get(0);

            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(pool)
                    .pSetLayouts(stack.longs(sharedLayoutHandle(ctx)));

            handleBuf.clear();
            if (vkAllocateDescriptorSets(ctx.device(), allocInfo, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate volumetric composite descriptor set.");
            handle = handleBuf.get(0);

            VkDescriptorImageInfo.Buffer litColorInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(ctx.hdrColorImageView())
                    .sampler(sampler);

            VkDescriptorImageInfo.Buffer depthInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(gBufferDepth.imageView())
                    .imageLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);

            VkDescriptorImageInfo.Buffer positionInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(gBufferPositionView)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            VkDescriptorImageInfo.Buffer froxelInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .imageView(froxelImageView)
                    .sampler(froxelSampler);

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(4, stack);
            writes.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(litColorInfo);
            writes.get(1)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                    .descriptorCount(1).pImageInfo(depthInfo);
            writes.get(2)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(2)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(froxelInfo);
            writes.get(3)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(3)
                    .descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                    .descriptorCount(1).pImageInfo(positionInfo);

            vkUpdateDescriptorSets(ctx.device(), writes, null);
        }
    }

    public long handle() { return handle; }

    public static long sharedLayoutHandle(VulkanContext ctx) { return SharedLayout.get(ctx); }

    private static final class SharedLayout {
        private static long handle = VK_NULL_HANDLE;

        static long get(VulkanContext ctx) {
            if (handle != VK_NULL_HANDLE) return handle;
            try (MemoryStack stack = stackPush()) {
                VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(4, stack);
                bindings.get(0).binding(0).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(1).binding(1).descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                        .descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(2).binding(2).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(3).binding(3).descriptorType(VK_DESCRIPTOR_TYPE_INPUT_ATTACHMENT)
                        .descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);

                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create volumetric composite descriptor set layout.");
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
        vkDestroySampler(ctx.device(), sampler, null);
        SharedLayout.close(ctx);
    }
}