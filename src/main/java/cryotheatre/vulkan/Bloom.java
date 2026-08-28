package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Owns the bloom pyramid and the descriptor sets for the bright-pass / down-sample /
 * up-sample chain. Level 0 is half-res, each further level is half of the previous.
 * All levels stay in VK_IMAGE_LAYOUT_GENERAL for the whole frame (compute-written,
 * read back by the tone map pass as a sampler).
 */
public final class Bloom implements AutoCloseable {
    public static final int LEVELS = 5;

    private final VulkanContext ctx;
    private final long sampler;
    private final long pool;
    private final long[] images = new long[LEVELS];
    private final long[] imageMemory = new long[LEVELS];
    private final long[] imageViews = new long[LEVELS];
    private final int[] widths = new int[LEVELS];
    private final int[] heights = new int[LEVELS];

    private final long brightpassSet;
    private final long[] downSets = new long[LEVELS - 1];
    private final long[] upSets = new long[LEVELS - 1];

    public Bloom(VulkanContext ctx) {
        this.ctx = ctx;

        try (MemoryStack stack = stackPush()) {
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
                throw new IllegalStateException("Failed to create bloom sampler.");
            sampler = samplerBuf.get(0);

            for (int i = 0; i < LEVELS; i++) {
                int w = Math.max(1, ctx.swapchainExtentWidth() >> (i + 1));
                int h = Math.max(1, ctx.swapchainExtentHeight() >> (i + 1));
                widths[i] = w;
                heights[i] = h;
                long[] result = VulkanContext.createImage(ctx, stack, w, h, 1, VK_SAMPLE_COUNT_1_BIT,
                        VK_FORMAT_R16G16B16A16_SFLOAT, VK_IMAGE_TILING_OPTIMAL,
                        VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                        VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
                images[i] = result[0];
                imageMemory[i] = result[1];
                imageViews[i] = VulkanContext.createImageView(ctx, images[i],
                        VK_FORMAT_R16G16B16A16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
            }

            // 9 sets: 1 bright-pass + 4 down + 4 up, each 1 storage image + 1 sampler
            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(9);
            poolSizes.get(1).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(9);

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                    .pPoolSizes(poolSizes)
                    .maxSets(9);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateDescriptorPool(ctx.device(), poolInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create bloom descriptor pool.");
            pool = handleBuf.get(0);

            brightpassSet = allocate(stack);
            for (int i = 0; i < LEVELS - 1; i++) {
                downSets[i] = allocate(stack);
                upSets[i] = allocate(stack);
            }

            // bright-pass: out = level 0, in = full-res lit HDR
            writeSet(stack, brightpassSet,
                    VK_IMAGE_LAYOUT_GENERAL, imageViews[0],
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, ctx.hdrColorImageView());

            for (int i = 0; i < LEVELS - 1; i++) {
                // down: out = level i+1, in = level i
                writeSet(stack, downSets[i],
                        VK_IMAGE_LAYOUT_GENERAL, imageViews[i + 1],
                        VK_IMAGE_LAYOUT_GENERAL, imageViews[i]);
                // up: out = level i, in = level i+1
                writeSet(stack, upSets[i],
                        VK_IMAGE_LAYOUT_GENERAL, imageViews[i],
                        VK_IMAGE_LAYOUT_GENERAL, imageViews[i + 1]);
            }
        }
    }

    private long allocate(MemoryStack stack) {
        VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                .descriptorPool(pool)
                .pSetLayouts(stack.longs(sharedLayoutHandle(ctx)));
        LongBuffer handleBuf = stack.mallocLong(1);
        if (vkAllocateDescriptorSets(ctx.device(), allocInfo, handleBuf) != VK_SUCCESS)
            throw new IllegalStateException("Failed to allocate bloom descriptor set.");
        return handleBuf.get(0);
    }

    private void writeSet(MemoryStack stack, long set, int outLayout, long outView, int inLayout, long inView) {
        VkDescriptorImageInfo.Buffer outInfo = VkDescriptorImageInfo.calloc(1, stack)
                .imageLayout(outLayout)
                .imageView(outView);
        VkDescriptorImageInfo.Buffer inInfo = VkDescriptorImageInfo.calloc(1, stack)
                .imageLayout(inLayout)
                .imageView(inView)
                .sampler(sampler);

        VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(2, stack);
        writes.get(0)
                .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                .dstSet(set).dstBinding(0)
                .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                .descriptorCount(1).pImageInfo(outInfo);
        writes.get(1)
                .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                .dstSet(set).dstBinding(1)
                .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                .descriptorCount(1).pImageInfo(inInfo);
        vkUpdateDescriptorSets(ctx.device(), writes, null);
    }

    public static long sharedLayoutHandle(VulkanContext ctx) {
        return SharedLayout.get(ctx);
    }

    public long brightpassSet() { return brightpassSet; }
    public long downSet(int level) { return downSets[level]; }
    public long upSet(int level) { return upSets[level]; }
    public int levelWidth(int level) { return widths[level]; }
    public int levelHeight(int level) { return heights[level]; }
    public long levelImageView(int level) { return imageViews[level]; }
    public long levelImage(int level) { return images[level]; }

    private static final class SharedLayout {
        private static long handle = VK_NULL_HANDLE;

        static long get(VulkanContext ctx) {
            if (handle != VK_NULL_HANDLE) return handle;
            try (MemoryStack stack = stackPush()) {
                VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(2, stack);
                bindings.get(0)
                        .binding(0)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
                bindings.get(1)
                        .binding(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);

                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create bloom descriptor set layout.");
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
            long[] sets = new long[1 + (LEVELS - 1) * 2];
            sets[0] = brightpassSet;
            for (int i = 0; i < LEVELS - 1; i++) {
                sets[1 + i] = downSets[i];
                sets[1 + (LEVELS - 1) + i] = upSets[i];
            }
            LongBuffer setBuf = stack.mallocLong(sets.length).put(sets).flip();
            vkFreeDescriptorSets(ctx.device(), pool, setBuf);
        }
        vkDestroyDescriptorPool(ctx.device(), pool, null);
        vkDestroySampler(ctx.device(), sampler, null);
        for (int i = 0; i < LEVELS; i++) {
            vkDestroyImageView(ctx.device(), imageViews[i], null);
            vkDestroyImage(ctx.device(), images[i], null);
            vkFreeMemory(ctx.device(), imageMemory[i], null);
        }
        SharedLayout.close(ctx);
    }
}
