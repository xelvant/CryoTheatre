package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Descriptor set for the final composite pass (tonemap.frag).
 * binding 0 = HDR color, 1 = average luminance (SSBO), 2 = blurred SSAO,
 * 3 = bloom, 4 = dilated velocity, 5 = depth, 6 = tile max velocity, 7 = raw velocity.
 */
public final class ToneMapDescriptorSet implements AutoCloseable {
    private final VulkanContext ctx;
    private final long handle;
    private final long pool;
    private final long sampler;
    private final VkDescriptorImageInfo.Buffer hdrInfo;

    public ToneMapDescriptorSet(VulkanContext ctx, long bloomMip0ImageView) {
        this.ctx = ctx;

        try (MemoryStack stack = stackPush()) {
            // LINEAR so SSAO (blurred), bloom (upsampled) and velocity read back softly
            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_LINEAR)
                    .minFilter(VK_FILTER_LINEAR)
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
                throw new IllegalStateException("Failed to create tone map sampler.");
            sampler = samplerBuf.get(0);

            // POOL — 4 combined-image-samplers + 1 storage buffer
            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(7);
            poolSizes.get(1).type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(1);

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                    .pPoolSizes(poolSizes)
                    .maxSets(1);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateDescriptorPool(ctx.device(), poolInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create tone map descriptor pool.");
            pool = handleBuf.get(0);

            // SET
            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(pool)
                    .pSetLayouts(stack.longs(sharedLayoutHandle(ctx)));

            handleBuf.clear();
            if (vkAllocateDescriptorSets(ctx.device(), allocInfo, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate tone map descriptor set.");
            handle = handleBuf.get(0);

            // WRITES
            hdrInfo = VkDescriptorImageInfo.calloc(1)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(ctx.taaOutputImageView())
                    .sampler(sampler);
            VkDescriptorImageInfo.Buffer ssaoInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .imageView(ctx.ssaoBlurImageView())
                    .sampler(sampler);
            VkDescriptorImageInfo.Buffer bloomInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .imageView(bloomMip0ImageView)
                    .sampler(sampler);
            VkDescriptorImageInfo.Buffer velocityInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(ctx.dilatedVelocityImageView())
                    .sampler(sampler);
            VkDescriptorImageInfo.Buffer depthInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(ctx.gBufferDepth.imageView())
                    .sampler(sampler);
            VkDescriptorImageInfo.Buffer tileMaxInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(ctx.tileMaxVelocityImageView())
                    .sampler(sampler);
            VkDescriptorImageInfo.Buffer rawVelInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(ctx.reconstructedVelocityImageView())
                    .sampler(sampler);

            VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(ctx.luminanceBuffer())
                    .offset(0)
                    .range(Float.BYTES);

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(8, stack);
            writes.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(hdrInfo);
            writes.get(1)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(1).pBufferInfo(bufferInfo);
            writes.get(2)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(2)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(ssaoInfo);
            writes.get(3)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(3)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(bloomInfo);
            writes.get(4)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(4)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(velocityInfo);
            writes.get(5)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(5)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(depthInfo);
            writes.get(6)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(6)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(tileMaxInfo);
            writes.get(7)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(7)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(rawVelInfo);

            vkUpdateDescriptorSets(ctx.device(), writes, null);
        }
    }

    public static long sharedLayoutHandle(VulkanContext ctx) {
        return SharedLayout.get(ctx);
    }

    public long handle() { return handle; }

    /** Re-points binding 0 (the HDR color input) at another image view. Used when TAA is off. */
    public void updateHdrInput(long imageView) {
        hdrInfo.imageView(imageView);
        try (MemoryStack stack = stackPush()) {
            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(hdrInfo);
            vkUpdateDescriptorSets(ctx.device(), write, null);
        }
    }

    private static final class SharedLayout {
        private static long handle = VK_NULL_HANDLE;

        static long get(VulkanContext ctx) {
            if (handle != VK_NULL_HANDLE) return handle;
            try (MemoryStack stack = stackPush()) {
                VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(8, stack);
                bindings.get(0)
                        .binding(0)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(1)
                        .binding(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(2)
                        .binding(2)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(3)
                        .binding(3)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(4)
                        .binding(4)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
                bindings.get(5)
                        .binding(5)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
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

                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create tone map descriptor set layout.");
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
        hdrInfo.free();
        SharedLayout.close(ctx);
    }
}
