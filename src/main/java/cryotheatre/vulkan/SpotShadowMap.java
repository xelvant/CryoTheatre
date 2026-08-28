package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Dedicated 2D shadow map for spotlights.
 * Uses a 2D array texture (1024×1024 × MAX_LAYERS) — each layer is one spotlight's shadow.
 * Rendered from the spotlight's perspective (perspective projection), sampled in lighting.frag.
 */
public final class SpotShadowMap implements AutoCloseable {
    public static final int SIZE = 1024;
    public static final int MAX_LAYERS = 4;
    private static final int FORMAT = VK_FORMAT_D32_SFLOAT;

    private final VulkanContext ctx;
    private long image, imageMemory, imageView, sampler;
    private final long[] layerViews = new long[MAX_LAYERS];
    private final long[] framebuffers = new long[MAX_LAYERS];
    private long renderPass;

    public SpotShadowMap(VulkanContext ctx) {
        this.ctx = ctx;
        createImage();
        createImageViews();
        createSampler();
        createRenderPass();
        createFramebuffers();
    }

    private void createImage() {
        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(FORMAT)
                    .mipLevels(1)
                    .arrayLayers(MAX_LAYERS)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(SIZE).height(SIZE).depth(1);

            LongBuffer pImage = stack.mallocLong(1);
            if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
                throw new RuntimeException("Failed to create spot shadow map image");
            image = pImage.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetImageMemoryRequirements(ctx.device(), image, memReqs);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

            LongBuffer pMemory = stack.mallocLong(1);
            if (vkAllocateMemory(ctx.device(), allocInfo, null, pMemory) != VK_SUCCESS)
                throw new RuntimeException("Failed to allocate spot shadow map memory");
            imageMemory = pMemory.get(0);
            vkBindImageMemory(ctx.device(), image, imageMemory, 0);
        }
    }

    private void createImageViews() {
        try (MemoryStack stack = stackPush()) {
            VkImageViewCreateInfo fullViewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(image)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D_ARRAY)
                    .format(FORMAT);
            fullViewInfo.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(MAX_LAYERS));
            LongBuffer pView = stack.mallocLong(1);
            if (vkCreateImageView(ctx.device(), fullViewInfo, null, pView) != VK_SUCCESS)
                throw new RuntimeException("Failed to create spot shadow array view");
            imageView = pView.get(0);

            for (int i = 0; i < MAX_LAYERS; i++) {
                final int layer = i;
                VkImageViewCreateInfo layerViewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(image)
                        .viewType(VK_IMAGE_VIEW_TYPE_2D)
                        .format(FORMAT);
                layerViewInfo.subresourceRange(r -> r
                        .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(layer).layerCount(1));
                pView.clear();
                if (vkCreateImageView(ctx.device(), layerViewInfo, null, pView) != VK_SUCCESS)
                    throw new RuntimeException("Failed to create spot shadow layer view");
                layerViews[i] = pView.get(0);
            }
        }
    }

    private void createSampler() {
        try (MemoryStack stack = stackPush()) {
            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER)
                    .borderColor(VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .minLod(0).maxLod(0).mipLodBias(0)
                    .compareEnable(false)
                    .unnormalizedCoordinates(false);
            LongBuffer pSampler = stack.mallocLong(1);
            if (vkCreateSampler(ctx.device(), samplerInfo, null, pSampler) != VK_SUCCESS)
                throw new RuntimeException("Failed to create spot shadow sampler");
            sampler = pSampler.get(0);
        }
    }

    private void createRenderPass() {
        try (MemoryStack stack = stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(1, stack);
            attachments.get(0)
                    .format(FORMAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            VkAttachmentReference depthRef = VkAttachmentReference.calloc(stack)
                    .attachment(0)
                    .layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .pDepthStencilAttachment(depthRef);

            VkSubpassDependency.Buffer dependencies = VkSubpassDependency.calloc(2, stack);
            dependencies.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT)
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT)
                    .dstAccessMask(VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
            dependencies.get(1)
                    .srcSubpass(0).dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            VkRenderPassCreateInfo renderPassInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateRenderPass(ctx.device(), renderPassInfo, null, handleBuf) != VK_SUCCESS)
                throw new RuntimeException("Failed to create spot shadow render pass");
            renderPass = handleBuf.get(0);
        }
    }

    private void createFramebuffers() {
        try (MemoryStack stack = stackPush()) {
            LongBuffer fbHandle = stack.mallocLong(1);
            for (int i = 0; i < MAX_LAYERS; i++) {
                VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                        .renderPass(renderPass)
                        .pAttachments(stack.longs(layerViews[i]))
                        .width(SIZE).height(SIZE).layers(1);

                fbHandle.clear();
                if (vkCreateFramebuffer(ctx.device(), fbInfo, null, fbHandle) != VK_SUCCESS)
                    throw new RuntimeException("Failed to create spot shadow framebuffer");
                framebuffers[i] = fbHandle.get(0);
            }
        }
    }

    public long imageView() { return imageView; }
    public long sampler() { return sampler; }
    public long renderPass() { return renderPass; }
    public long framebuffer(int layer) { return framebuffers[layer]; }
    public static int size() { return SIZE; }
    public static int maxLayers() { return MAX_LAYERS; }

    @Override
    public void close() {
        for (long framebuffer : framebuffers) vkDestroyFramebuffer(ctx.device(), framebuffer, null);
        vkDestroyRenderPass(ctx.device(), renderPass, null);
        vkDestroySampler(ctx.device(), sampler, null);
        for (long view : layerViews) vkDestroyImageView(ctx.device(), view, null);
        vkDestroyImageView(ctx.device(), imageView, null);
        vkDestroyImage(ctx.device(), image, null);
        vkFreeMemory(ctx.device(), imageMemory, null);
    }
}
