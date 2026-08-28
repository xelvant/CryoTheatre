package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Manages a pool of cubemap shadow maps for point lights.
 * 8 slots across 3 resolution tiers (256/64/32), assigned by distance to camera.
 * Each cubemap is a 2D image with 6 array layers (cube-compatible),
 * rendered with the same depth-only render pass used for directional shadows.
 */
public final class PointLightShadows implements AutoCloseable {

    public static final int MAX_SHADOW_MAPS = 8;
    public static final int FACES_PER_CUBE = 6;
    private static final int FORMAT = VK_FORMAT_D32_SFLOAT;

    // Tier layout: slots [0,1] = 256, [2,3,4] = 64, [5,6,7] = 32
    private static final int[] RESOLUTIONS = {256, 256, 64, 64, 64, 32, 32, 32};

    private final VulkanContext ctx;
    private final long renderPass;
    private final long sampler;

    // Per-slot resources
    private final long[] cubemapImages   = new long[MAX_SHADOW_MAPS];
    private final long[] cubemapMemory   = new long[MAX_SHADOW_MAPS];
    private final long[] cubeViews       = new long[MAX_SHADOW_MAPS]; // samplerCube views
    private final long[][] faceViews     = new long[MAX_SHADOW_MAPS][FACES_PER_CUBE];
    private final long[][] framebuffers  = new long[MAX_SHADOW_MAPS][FACES_PER_CUBE];

    // Cached per-slot resolution for push-constant viewport setup
    private final int[] resolutions = RESOLUTIONS;

    // Face directions and up vectors for cubemap rendering
    private static final float[][] FACE_DIRS = {
        { 1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0,-1, 0}, {0, 0, 1}, {0, 0,-1}
    };
    private static final float[][] FACE_UPS = {
        {0,-1, 0}, {0,-1, 0}, {0, 0, 1}, {0, 0,-1}, {0,-1, 0}, {0,-1, 0}
    };

    public PointLightShadows(VulkanContext ctx) {
        this.ctx = ctx;
        this.renderPass = createRenderPass();
        this.sampler = createSampler();
        createAllCubemaps();
        transitionAllToShaderRead();
    }

    // ── Public accessors ──────────────────────────────────────────────

    public long renderPass() { return renderPass; }
    public long sampler() { return sampler; }
    public int resolution(int slot) { return resolutions[slot]; }
    public long cubeView(int slot) { return cubeViews[slot]; }
    public long framebuffer(int slot, int face) { return framebuffers[slot][face]; }

    // Face view-projection matrices for a given light position and radius
    public org.joml.Matrix4f[] faceViewProjs(org.joml.Vector3f lightPos, float radius) {
        org.joml.Matrix4f[] result = new org.joml.Matrix4f[FACES_PER_CUBE];
        org.joml.Matrix4f proj = new org.joml.Matrix4f().perspective(
                (float) Math.toRadians(90.0), 1.0f, 0.1f, radius * 1.05f, true);
        for (int f = 0; f < FACES_PER_CUBE; f++) {
            org.joml.Vector3f dir = new org.joml.Vector3f(FACE_DIRS[f][0], FACE_DIRS[f][1], FACE_DIRS[f][2]);
            org.joml.Vector3f up  = new org.joml.Vector3f(FACE_UPS[f][0],  FACE_UPS[f][1],  FACE_UPS[f][2]);
            org.joml.Vector3f target = new org.joml.Vector3f(lightPos).add(dir);
            org.joml.Matrix4f view = new org.joml.Matrix4f().lookAt(lightPos, target, up);
            result[f] = new org.joml.Matrix4f(proj).mul(view);
        }
        return result;
    }

    // ── Render pass (depth-only, same format as directional shadow) ──

    private long createRenderPass() {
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

            VkRenderPassCreateInfo rpInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);

            LongBuffer h = stack.mallocLong(1);
            if (vkCreateRenderPass(ctx.device(), rpInfo, null, h) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create point light shadow render pass.");
            return h.get(0);
        }
    }

    private long createSampler() {
        try (MemoryStack stack = stackPush()) {
            VkSamplerCreateInfo sci = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_LINEAR)
                    .minFilter(VK_FILTER_LINEAR)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .unnormalizedCoordinates(false)
                    .compareEnable(false)
                    .minLod(0).maxLod(0);
            LongBuffer h = stack.mallocLong(1);
            if (vkCreateSampler(ctx.device(), sci, null, h) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create point light shadow sampler.");
            return h.get(0);
        }
    }

    // ── Cubemap creation ──────────────────────────────────────────────

    private void createAllCubemaps() {
        try (MemoryStack stack = stackPush()) {
            LongBuffer imgHandle = stack.mallocLong(1);
            LongBuffer memHandle = stack.mallocLong(1);
            LongBuffer viewHandle = stack.mallocLong(1);

            for (int slot = 0; slot < MAX_SHADOW_MAPS; slot++) {
                int res = resolutions[slot];

                // Create cubemap image (2D, 6 layers, cube-compatible)
                VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                        .imageType(VK_IMAGE_TYPE_2D)
                        .format(FORMAT)
                        .extent(e -> e.width(res).height(res).depth(1))
                        .mipLevels(1)
                        .arrayLayers(FACES_PER_CUBE)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .tiling(VK_IMAGE_TILING_OPTIMAL)
                        .usage(VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT)
                        .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                        .flags(VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT);

                imgHandle.clear();
                if (vkCreateImage(ctx.device(), imageInfo, null, imgHandle) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create point shadow cubemap image slot " + slot);
                cubemapImages[slot] = imgHandle.get(0);

                // Allocate memory
                VkMemoryRequirements imgMemReqs = VkMemoryRequirements.calloc(stack);
                vkGetImageMemoryRequirements(ctx.device(), cubemapImages[slot], imgMemReqs);

                VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                        .allocationSize(imgMemReqs.size())
                        .memoryTypeIndex(ctx.findMemoryType(imgMemReqs.memoryTypeBits(),
                                VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));
                memHandle.clear();
                if (vkAllocateMemory(ctx.device(), allocInfo, null, memHandle) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to allocate point shadow cubemap memory slot " + slot);
                cubemapMemory[slot] = memHandle.get(0);
                vkBindImageMemory(ctx.device(), cubemapImages[slot], cubemapMemory[slot], 0);

                // Cube view (for sampling in lighting shader)
                VkImageViewCreateInfo cubeViewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(cubemapImages[slot])
                        .viewType(VK_IMAGE_VIEW_TYPE_CUBE)
                        .format(FORMAT)
                        .subresourceRange(r -> r
                                .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                                .baseMipLevel(0).levelCount(1)
                                .baseArrayLayer(0).layerCount(FACES_PER_CUBE));
                viewHandle.clear();
                if (vkCreateImageView(ctx.device(), cubeViewInfo, null, viewHandle) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create point shadow cube view slot " + slot);
                cubeViews[slot] = viewHandle.get(0);

                // Per-face views and framebuffers
                for (int face = 0; face < FACES_PER_CUBE; face++) {
                    int f = face;
                    VkImageViewCreateInfo faceViewInfo = VkImageViewCreateInfo.calloc(stack)
                            .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                            .image(cubemapImages[slot])
                            .viewType(VK_IMAGE_VIEW_TYPE_2D)
                            .format(FORMAT)
                            .subresourceRange(r -> r
                                    .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                                    .baseMipLevel(0).levelCount(1)
                                    .baseArrayLayer(f).layerCount(1));
                    viewHandle.clear();
                    if (vkCreateImageView(ctx.device(), faceViewInfo, null, viewHandle) != VK_SUCCESS)
                        throw new IllegalStateException("Failed to create point shadow face view slot " + slot + " face " + face);
                    faceViews[slot][face] = viewHandle.get(0);

                    VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                            .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                            .renderPass(renderPass)
                            .pAttachments(stack.longs(faceViews[slot][face]))
                            .width(res).height(res).layers(1);
                    viewHandle.clear();
                    if (vkCreateFramebuffer(ctx.device(), fbInfo, null, viewHandle) != VK_SUCCESS)
                        throw new IllegalStateException("Failed to create point shadow framebuffer slot " + slot + " face " + face);
                    framebuffers[slot][face] = viewHandle.get(0);
                }
            }
        }
    }

    // ── Initial layout transition ─────────────────────────────────────
    // Cubemaps start in UNDEFINED; the descriptors reference them as SHADER_READ_ONLY_OPTIMAL.
    // Transition all images so descriptors are valid before any render pass runs.

    private void transitionAllToShaderRead() {
        VkCommandBuffer cmd = ctx.beginSingleTimeCommands();
        try (MemoryStack stack = stackPush()) {
            for (int slot = 0; slot < MAX_SHADOW_MAPS; slot++) {
                VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                        .srcAccessMask(0)
                        .dstAccessMask(VK_ACCESS_SHADER_READ_BIT)
                        .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                        .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                        .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .image(cubemapImages[slot]);

                barrier.subresourceRange()
                        .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(0).layerCount(FACES_PER_CUBE);

                vkCmdPipelineBarrier(cmd,
                        VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                        VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                        0, null, null, barrier);
            }
        }
        ctx.endSingleTimeCommands(cmd);
    }

    // ── Cleanup ───────────────────────────────────────────────────────

    @Override
    public void close() {
        for (int slot = 0; slot < MAX_SHADOW_MAPS; slot++) {
            for (int face = 0; face < FACES_PER_CUBE; face++) {
                if (framebuffers[slot][face] != 0)
                    vkDestroyFramebuffer(ctx.device(), framebuffers[slot][face], null);
                if (faceViews[slot][face] != 0)
                    vkDestroyImageView(ctx.device(), faceViews[slot][face], null);
            }
            if (cubeViews[slot] != 0)
                vkDestroyImageView(ctx.device(), cubeViews[slot], null);
            if (cubemapImages[slot] != 0)
                vkDestroyImage(ctx.device(), cubemapImages[slot], null);
            if (cubemapMemory[slot] != 0)
                vkFreeMemory(ctx.device(), cubemapMemory[slot], null);
        }
        vkDestroySampler(ctx.device(), sampler, null);
        vkDestroyRenderPass(ctx.device(), renderPass, null);
    }
}
