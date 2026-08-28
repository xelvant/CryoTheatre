package cryotheatre.vulkan;

import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.vulkan.VK10.*;

public final class PreviewTexture implements GpuTexture {

    private final VulkanContext ctx;
    private long image, imageMemory, imageView, sampler;
    private int curWidth, curHeight;
    private Buffer stagingBuffer;

    public PreviewTexture(VulkanContext ctx, int initialWidth, int initialHeight) {
        this.ctx = ctx;
        this.curWidth = initialWidth;
        this.curHeight = initialHeight;
        createImage(initialWidth, initialHeight);
        createSampler();
    }

    public void update(int width, int height, int[] rgbaPixels) {
        if (width != curWidth || height != curHeight) {
            destroyImage();
            createImage(width, height);
            curWidth = width;
            curHeight = height;
        }

        long imageSize = (long) width * height * 4;
        if (stagingBuffer == null || stagingBuffer.size() < imageSize) {
            if (stagingBuffer != null) stagingBuffer.close();
            stagingBuffer = new Buffer(ctx, imageSize,
                    VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        }

        ByteBuffer pixels = memAlloc((int) imageSize);
        pixels.asIntBuffer().put(rgbaPixels);
        pixels.flip();
        stagingBuffer.uploadRaw(pixels);
        memFree(pixels);

        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();

            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image);
            barrier.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(1);

            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    VK_PIPELINE_STAGE_TRANSFER_BIT,
                    0, null, null, barrier);

            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack)
                    .bufferOffset(0)
                    .bufferRowLength(0)
                    .bufferImageHeight(0);
            region.imageSubresource()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .mipLevel(0)
                    .baseArrayLayer(0)
                    .layerCount(1);
            region.imageOffset().set(0, 0, 0);
            region.imageExtent().set(width, height, 1);

            vkCmdCopyBufferToImage(cmd, stagingBuffer.handle(), image,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);

            barrier.oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_TRANSFER_BIT,
                    VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, null, null, barrier);

            ctx.endSingleTimeCommands(cmd);
        }
    }

    @Override
    public long imageView() { return imageView; }

    @Override
    public long sampler() { return sampler; }

    @Override
    public Vector3f averageColor() { return new Vector3f(1, 1, 1); }

    @Override
    public void close() {
        if (stagingBuffer != null) stagingBuffer.close();
        destroyImage();
        vkDestroySampler(ctx.device(), sampler, null);
    }

    private void createImage(int width, int height) {
        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(VK_FORMAT_R8G8B8A8_UNORM)
                    .mipLevels(1)
                    .arrayLayers(1)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(width).height(height).depth(1);

            LongBuffer pImage = stack.mallocLong(1);
            vkCreateImage(ctx.device(), imageInfo, null, pImage);
            image = pImage.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetImageMemoryRequirements(ctx.device(), image, memReqs);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

            LongBuffer pMemory = stack.mallocLong(1);
            vkAllocateMemory(ctx.device(), allocInfo, null, pMemory);
            imageMemory = pMemory.get(0);
            vkBindImageMemory(ctx.device(), image, imageMemory, 0);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(image)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(VK_FORMAT_R8G8B8A8_UNORM);
            viewInfo.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(1);

            LongBuffer pView = stack.mallocLong(1);
            vkCreateImageView(ctx.device(), viewInfo, null, pView);
            imageView = pView.get(0);
        }
    }

    private void destroyImage() {
        if (imageView != 0) { vkDestroyImageView(ctx.device(), imageView, null); imageView = 0; }
        if (image != 0) { vkDestroyImage(ctx.device(), image, null); image = 0; }
        if (imageMemory != 0) { vkFreeMemory(ctx.device(), imageMemory, null); imageMemory = 0; }
    }

    private void createSampler() {
        try (MemoryStack stack = stackPush()) {
            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_NEAREST)
                    .minFilter(VK_FILTER_NEAREST)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .borderColor(VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                    .unnormalizedCoordinates(false)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .minLod(0).maxLod(0).mipLodBias(0);

            LongBuffer pSampler = stack.mallocLong(1);
            vkCreateSampler(ctx.device(), samplerInfo, null, pSampler);
            sampler = pSampler.get(0);
        }
    }
}
