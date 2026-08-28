package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.List;

import static org.lwjgl.stb.STBImage.*;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.*;

public final class TextureArray implements AutoCloseable {
    private static final int MAX_LAYER_SIZE = 1024;

    private final VulkanContext ctx;
    private final int width;
    private final int height;
    private final int layers;
    private long image;
    private long imageMemory;
    private long imageView;
    private long sampler;

    public TextureArray(VulkanContext ctx, List<String> resourcePaths) {
        if (resourcePaths.isEmpty()) throw new IllegalArgumentException("TextureArray requires at least one layer");
        this.ctx = ctx;
        this.layers = resourcePaths.size();

        DecodedLayer[] decoded = new DecodedLayer[layers];
        int targetWidth = -1;
        int targetHeight = -1;
        try {
            for (int i = 0; i < layers; i++) {
                decoded[i] = decodeLayer(resourcePaths.get(i));
                if (targetWidth < 0) {
                    targetWidth = decoded[i].width;
                    targetHeight = decoded[i].height;
                } else if (decoded[i].width != targetWidth || decoded[i].height != targetHeight) {
                    throw new IllegalArgumentException("TextureArray layers must have matching upload size");
                }
            }
            this.width = targetWidth;
            this.height = targetHeight;

            long layerSize = (long) width * height * 4;
            long totalSize = layerSize * layers;
            ByteBuffer pixels = memAlloc((int) totalSize);
            for (DecodedLayer layer : decoded) pixels.put(layer.pixels.duplicate());
            pixels.flip();

            try (MemoryStack stack = stackPush();
                 Buffer staging = new Buffer(ctx, totalSize,
                         VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                         VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
                staging.uploadRaw(pixels);
                createImage(stack);
                transitionLayout(VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
                copyBufferToArray(staging.handle(), layerSize);
                transitionLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
                imageView = createImageView(stack);
                sampler = createSampler(stack);
            } finally {
                memFree(pixels);
            }
        } finally {
            for (DecodedLayer layer : decoded) {
                if (layer != null) memFree(layer.pixels);
            }
        }
    }

    public long imageView() { return imageView; }
    public long sampler() { return sampler; }
    public int width() { return width; }
    public int height() { return height; }
    public int layers() { return layers; }

    private DecodedLayer decodeLayer(String resourcePath) {
        byte[] bytes = readResource(resourcePath);
        ByteBuffer imageData = memAlloc(bytes.length);
        imageData.put(bytes).flip();
        try (MemoryStack stack = stackPush()) {
            IntBuffer w = stack.mallocInt(1);
            IntBuffer h = stack.mallocInt(1);
            IntBuffer channels = stack.mallocInt(1);
            ByteBuffer pixels = stbi_load_from_memory(imageData, w, h, channels, STBI_rgb_alpha);
            if (pixels == null) throw new RuntimeException("stbi failed to decode " + resourcePath + ": " + stbi_failure_reason());
            int srcWidth = w.get(0);
            int srcHeight = h.get(0);
            int maxDim = Math.max(srcWidth, srcHeight);
            int dstWidth = srcWidth;
            int dstHeight = srcHeight;
            if (maxDim > MAX_LAYER_SIZE) {
                float scale = MAX_LAYER_SIZE / (float) maxDim;
                dstWidth = Math.max(1, Math.round(srcWidth * scale));
                dstHeight = Math.max(1, Math.round(srcHeight * scale));
            }
            ByteBuffer out = memAlloc(dstWidth * dstHeight * 4);
            downscaleRgba(pixels, srcWidth, srcHeight, out, dstWidth, dstHeight);
            stbi_image_free(pixels);
            return new DecodedLayer(out, dstWidth, dstHeight);
        } finally {
            memFree(imageData);
        }
    }

    private void createImage(MemoryStack stack) {
        VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                .imageType(VK_IMAGE_TYPE_2D)
                .format(VK_FORMAT_R8G8B8A8_SRGB)
                .mipLevels(1)
                .arrayLayers(layers)
                .samples(VK_SAMPLE_COUNT_1_BIT)
                .tiling(VK_IMAGE_TILING_OPTIMAL)
                .usage(VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT)
                .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
        imageInfo.extent().width(width).height(height).depth(1);

        LongBuffer pImage = stack.mallocLong(1);
        if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
            throw new RuntimeException("Failed to create texture array image");
        image = pImage.get(0);

        VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
        vkGetImageMemoryRequirements(ctx.device(), image, memReqs);
        VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                .allocationSize(memReqs.size())
                .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));
        LongBuffer pMemory = stack.mallocLong(1);
        if (vkAllocateMemory(ctx.device(), allocInfo, null, pMemory) != VK_SUCCESS) {
            vkDestroyImage(ctx.device(), image, null);
            image = VK_NULL_HANDLE;
            throw new RuntimeException("Failed to allocate texture array memory");
        }
        imageMemory = pMemory.get(0);
        vkBindImageMemory(ctx.device(), image, imageMemory, 0);
    }

    private void transitionLayout(int oldLayout, int newLayout) {
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(oldLayout)
                    .newLayout(newLayout)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image);
            barrier.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(layers);
            int srcStage = oldLayout == VK_IMAGE_LAYOUT_UNDEFINED ? VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT : VK_PIPELINE_STAGE_TRANSFER_BIT;
            int dstStage = newLayout == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL ? VK_PIPELINE_STAGE_TRANSFER_BIT : VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
            barrier.srcAccessMask(0);
            barrier.dstAccessMask(newLayout == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL ? VK_ACCESS_TRANSFER_WRITE_BIT : VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(cmd, srcStage, dstStage, 0, null, null, barrier);
            ctx.endSingleTimeCommands(cmd);
        }
    }

    private void copyBufferToArray(long buffer, long layerSize) {
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();
            VkBufferImageCopy.Buffer regions = VkBufferImageCopy.calloc(layers, stack);
            for (int i = 0; i < layers; i++) {
                VkBufferImageCopy region = regions.get(i);
                region.bufferOffset(layerSize * i).bufferRowLength(0).bufferImageHeight(0);
                region.imageSubresource()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .mipLevel(0)
                        .baseArrayLayer(i)
                        .layerCount(1);
                region.imageOffset().set(0, 0, 0);
                region.imageExtent().set(width, height, 1);
            }
            vkCmdCopyBufferToImage(cmd, buffer, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, regions);
            ctx.endSingleTimeCommands(cmd);
        }
    }

    private long createImageView(MemoryStack stack) {
        VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                .image(image)
                .viewType(VK_IMAGE_VIEW_TYPE_2D_ARRAY)
                .format(VK_FORMAT_R8G8B8A8_SRGB);
        viewInfo.subresourceRange()
                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(layers);
        LongBuffer pView = stack.mallocLong(1);
        if (vkCreateImageView(ctx.device(), viewInfo, null, pView) != VK_SUCCESS)
            throw new RuntimeException("Failed to create texture array view");
        return pView.get(0);
    }

    private long createSampler(MemoryStack stack) {
        VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                .magFilter(VK_FILTER_LINEAR)
                .minFilter(VK_FILTER_LINEAR)
                .addressModeU(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                .addressModeV(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                .addressModeW(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                .maxLod(0.0f);
        LongBuffer pSampler = stack.mallocLong(1);
        if (vkCreateSampler(ctx.device(), samplerInfo, null, pSampler) != VK_SUCCESS)
            throw new RuntimeException("Failed to create texture array sampler");
        return pSampler.get(0);
    }

    private static void downscaleRgba(ByteBuffer src, int srcWidth, int srcHeight, ByteBuffer dst, int dstWidth, int dstHeight) {
        for (int y = 0; y < dstHeight; y++) {
            int srcY = Math.min(srcHeight - 1, y * srcHeight / dstHeight);
            for (int x = 0; x < dstWidth; x++) {
                int srcX = Math.min(srcWidth - 1, x * srcWidth / dstWidth);
                int srcBase = (srcY * srcWidth + srcX) * 4;
                dst.put(src.get(srcBase));
                dst.put(src.get(srcBase + 1));
                dst.put(src.get(srcBase + 2));
                dst.put(src.get(srcBase + 3));
            }
        }
        dst.flip();
    }

    private static byte[] readResource(String resourcePath) {
        try (InputStream is = TextureArray.class.getResourceAsStream(resourcePath)) {
            if (is == null) throw new RuntimeException("Texture not found: " + resourcePath);
            return is.readAllBytes();
        } catch (IOException e) {
            throw new RuntimeException("Failed to read texture: " + resourcePath, e);
        }
    }

    @Override
    public void close() {
        if (sampler != VK_NULL_HANDLE) vkDestroySampler(ctx.device(), sampler, null);
        if (imageView != VK_NULL_HANDLE) vkDestroyImageView(ctx.device(), imageView, null);
        if (image != VK_NULL_HANDLE) vkDestroyImage(ctx.device(), image, null);
        if (imageMemory != VK_NULL_HANDLE) vkFreeMemory(ctx.device(), imageMemory, null);
    }

    private record DecodedLayer(ByteBuffer pixels, int width, int height) {}
}
