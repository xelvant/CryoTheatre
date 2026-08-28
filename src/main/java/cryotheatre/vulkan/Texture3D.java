package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class Texture3D implements AutoCloseable {
    private final VulkanContext ctx;
    private final long image;
    private final long sampler;
    private final long imageMemory;
    private final long imageView;
    private final int width, height, depth;

    public Texture3D(VulkanContext ctx, int width, int height, int depth, int format) {
        this.ctx = ctx;
        this.width = width;
        this.height = height;
        this.depth = depth;

        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK_IMAGE_TYPE_3D)
                    .format(format)
                    .mipLevels(1)
                    .arrayLayers(1)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(width).height(height).depth(depth);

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

            LongBuffer pSampler = stack.mallocLong(1);
            if (vkCreateSampler(ctx.device(), samplerInfo, null, pSampler) != VK_SUCCESS)
                throw new RuntimeException("Failed to create 3D texture sampler");
            sampler = pSampler.get(0);

            LongBuffer pImage = stack.mallocLong(1);
            if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
                throw new RuntimeException("Failed to create 3D image (froxel volume)");
            image = pImage.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetImageMemoryRequirements(ctx.device(), image, memReqs);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

            LongBuffer pMemory = stack.mallocLong(1);
            if (vkAllocateMemory(ctx.device(), allocInfo, null, pMemory) != VK_SUCCESS)
                throw new RuntimeException("Failed to allocate 3D image memory");
            imageMemory = pMemory.get(0);
            vkBindImageMemory(ctx.device(), image, imageMemory, 0);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(image)
                    .viewType(VK_IMAGE_VIEW_TYPE_3D)
                    .format(format);
            viewInfo.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(1);
            LongBuffer pView = stack.mallocLong(1);
            if (vkCreateImageView(ctx.device(), viewInfo, null, pView) != VK_SUCCESS)
                throw new RuntimeException("Failed to create 3D image view");
            imageView = pView.get(0);

            // UNDEFINED -> GENERAL, since compute writes via imageStore and fragment reads via sampler both need GENERAL
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image)
                    .srcAccessMask(0)
                    .dstAccessMask(VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_SHADER_READ_BIT);
            barrier.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(1));
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    0, null, null, barrier);
            ctx.endSingleTimeCommands(cmd);
        }
    }

    public long image() { return image; }
    public long imageView() { return imageView; }
    public long sampler() { return sampler; }
    public int width() { return width; }
    public int height() { return height; }
    public int depth() { return depth; }

    @Override
    public void close() {
        vkDestroySampler(ctx.device(), sampler, null);
        vkDestroyImageView(ctx.device(), imageView, null);
        vkDestroyImage(ctx.device(), image, null);
        vkFreeMemory(ctx.device(), imageMemory, null);
    }
}