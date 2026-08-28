package cryotheatre.vulkan;

import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class ThumbnailTexture implements GpuTexture {
    private final VulkanContext ctx;

    private long colorImage, colorImageMemory, colorImageView;
    private long depthImage, depthImageMemory, depthImageView;
    private long sampler;
    private long framebuffer;

    private boolean captured = false;

    public ThumbnailTexture(VulkanContext ctx, long renderPass) {
        this(ctx, renderPass, ThumbnailPipeline.SIZE, ThumbnailPipeline.COLOR_FORMAT);
    }

    public ThumbnailTexture(VulkanContext ctx, long renderPass, int size, int colorFormat) {
        this.ctx = ctx;

        try (MemoryStack stack = stackPush()) {
            long[] color = VulkanContext.createImage(ctx, stack, size, size, 1, VK_SAMPLE_COUNT_1_BIT,
                    colorFormat, VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            colorImage = color[0];
            colorImageMemory = color[1];
            colorImageView = VulkanContext.createImageView(ctx, colorImage, colorFormat, VK_IMAGE_ASPECT_COLOR_BIT, 1);

            long[] depth = VulkanContext.createImage(ctx, stack, size, size, 1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_D32_SFLOAT, VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            depthImage = depth[0];
            depthImageMemory = depth[1];
            depthImageView = VulkanContext.createImageView(ctx, depthImage, VK_FORMAT_D32_SFLOAT, VK_IMAGE_ASPECT_DEPTH_BIT, 1);

            VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                    .renderPass(renderPass)
                    .pAttachments(stack.longs(colorImageView, depthImageView))
                    .width(size).height(size).layers(1);
            LongBuffer fbHandle = stack.mallocLong(1);
            if (vkCreateFramebuffer(ctx.device(), fbInfo, null, fbHandle) != VK_SUCCESS)
                throw new RuntimeException("Failed to create thumbnail framebuffer");
            framebuffer = fbHandle.get(0);

            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .borderColor(VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                    .minLod(0).maxLod(1).mipLodBias(0);
            LongBuffer pSampler = stack.mallocLong(1);
            if (vkCreateSampler(ctx.device(), samplerInfo, null, pSampler) != VK_SUCCESS)
                throw new RuntimeException("Failed to create thumbnail sampler");
            sampler = pSampler.get(0);
        }
    }

    public long framebuffer() { return framebuffer; }
    public long colorImage() { return colorImage; }

    public boolean isCaptured() { return captured; }
    public void markCaptured() { captured = true; }
    public void markUncaptured() { captured = false; }

    @Override
    public long imageView() { return colorImageView; }

    @Override
    public long sampler() { return sampler; }

    @Override
    public Vector3f averageColor() { return new Vector3f(1f, 1f, 1f); }

    @Override
    public void close() {
        vkDestroyFramebuffer(ctx.device(), framebuffer, null);
        vkDestroySampler(ctx.device(), sampler, null);
        vkDestroyImageView(ctx.device(), depthImageView, null);
        vkDestroyImage(ctx.device(), depthImage, null);
        vkFreeMemory(ctx.device(), depthImageMemory, null);
        vkDestroyImageView(ctx.device(), colorImageView, null);
        vkDestroyImage(ctx.device(), colorImage, null);
        vkFreeMemory(ctx.device(), colorImageMemory, null);
    }
}