package cryotheatre.vulkan;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class ReflectionProbe implements AutoCloseable {
    private static final int CAPTURE_SIZE = 256; // per-face capture resolution — small, since this feeds a blurry prefilter chain
    private static final int CAPTURE_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT; // HDR capture, matches your other render targets
    private static final int PREFILTERED_SIZE = 128;
    private static final int PREFILTERED_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;
    private static final int MIP_LEVELS = 5;
    private static final int CAPTURE_MIP_LEVELS = mipLevelsFor(CAPTURE_SIZE);
    private long[] captureFramebuffers = new long[6];
    private float influenceRadius = 15.0f;
    private float boxMinX, boxMinY, boxMinZ;
    private float boxMaxX, boxMaxY, boxMaxZ;

    private boolean capturedOnce = false;

    private final VulkanContext ctx;

    // RAW CAPTURE CUBEMAP — written to by the 6-face capture pass
    private long captureImage, captureImageMemory, captureImageView;
    private long[] captureFaceViews = new long[6]; // per-face 2D views, used as color attachments during capture
    private long captureSampler;

    // capture-pass depth (reused across all 6 faces, transient)
    private long captureDepthImage, captureDepthImageMemory, captureDepthImageView;

    // PREFILTERED OUTPUT CUBEMAP — same shape as EnvironmentCubemap.PrefilteredEnvMap
    private long prefilteredImage, prefilteredImageMemory, prefilteredImageView;
    private long[] prefilteredMipViews = new long[MIP_LEVELS];
    private long prefilteredSampler;

    private float posX, posY, posZ;
    private boolean dirty = true; // starts dirty — needs an initial capture
    private float priority = 0f;  // higher = more eager to recapture; hero objects set this high

    public ReflectionProbe(VulkanContext ctx, ProbeCapturePipeline capturePipeline, float x, float y, float z) {
        this.ctx = ctx;
        this.posX = x; this.posY = y; this.posZ = z;
        createCaptureCubemap();
        createCaptureDepth();
        createCaptureFramebuffers(capturePipeline.renderPass());
        createPrefilteredCubemap();
    }
    private static int mipLevelsFor(int size) {
        return (int) Math.floor(Math.log(size) / Math.log(2)) + 1;
    }
    private void createCaptureCubemap() {
        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .flags(VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(CAPTURE_FORMAT)
                    .mipLevels(CAPTURE_MIP_LEVELS)
                    .arrayLayers(6)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT
                            | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(CAPTURE_SIZE).height(CAPTURE_SIZE).depth(1);

            LongBuffer pImage = stack.mallocLong(1);
            if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
                throw new RuntimeException("Failed to create probe capture cubemap");
            captureImage = pImage.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetImageMemoryRequirements(ctx.device(), captureImage, memReqs);
            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));
            LongBuffer pMemory = stack.mallocLong(1);
            vkAllocateMemory(ctx.device(), allocInfo, null, pMemory);
            captureImageMemory = pMemory.get(0);
            vkBindImageMemory(ctx.device(), captureImage, captureImageMemory, 0);

            // full cube view, ALL mips — used for SAMPLING (prefilter source)
            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(captureImage).viewType(VK_IMAGE_VIEW_TYPE_CUBE).format(CAPTURE_FORMAT);
            viewInfo.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(CAPTURE_MIP_LEVELS)
                    .baseArrayLayer(0).layerCount(6));
            LongBuffer pView = stack.mallocLong(1);
            vkCreateImageView(ctx.device(), viewInfo, null, pView);
            captureImageView = pView.get(0);

            // per-face 2D views, MIP 0 ONLY — used as color attachments during the 6-pass capture (rendering only ever writes mip 0)
            for (int face = 0; face < 6; face++) {
                final int f = face;
                VkImageViewCreateInfo faceViewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(captureImage).viewType(VK_IMAGE_VIEW_TYPE_2D).format(CAPTURE_FORMAT);
                faceViewInfo.subresourceRange(r -> r
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(f).layerCount(1));
                LongBuffer pFaceView = stack.mallocLong(1);
                vkCreateImageView(ctx.device(), faceViewInfo, null, pFaceView);
                captureFaceViews[face] = pFaceView.get(0);
            }

            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .borderColor(VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                    .minLod(0).maxLod(CAPTURE_MIP_LEVELS).mipLodBias(0);
            LongBuffer pSampler = stack.mallocLong(1);
            vkCreateSampler(ctx.device(), samplerInfo, null, pSampler);
            captureSampler = pSampler.get(0);
        }
    }
    public void generateCaptureMipmaps() {
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();

            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(captureImage);

            int mipWidth = CAPTURE_SIZE, mipHeight = CAPTURE_SIZE;

            // mip 0: SHADER_READ_ONLY_OPTIMAL (from capture render pass finalLayout) -> TRANSFER_SRC
            barrier.subresourceRange(r -> r
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseArrayLayer(0).layerCount(6)
                            .baseMipLevel(0).levelCount(1))
                    .oldLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT)
                    .dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    0, null, null, barrier);

            for (int i = 1; i < CAPTURE_MIP_LEVELS; i++) {
                final int dstMip = i;
                final int srcMip = i - 1;
                int dstWidth = Math.max(1, mipWidth / 2);
                int dstHeight = Math.max(1, mipHeight / 2);

                barrier.subresourceRange(r -> r
                                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                .baseArrayLayer(0).layerCount(6)
                                .baseMipLevel(dstMip).levelCount(1))
                        .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                        .newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                        .srcAccessMask(0)
                        .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                        0, null, null, barrier);

                VkImageBlit.Buffer blit = VkImageBlit.calloc(1, stack);
                blit.srcSubresource(s -> s.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(srcMip).baseArrayLayer(0).layerCount(6));
                blit.srcOffsets(0).set(0, 0, 0);
                blit.srcOffsets(1).set(mipWidth, mipHeight, 1);
                blit.dstSubresource(s -> s.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(dstMip).baseArrayLayer(0).layerCount(6));
                blit.dstOffsets(0).set(0, 0, 0);
                blit.dstOffsets(1).set(dstWidth, dstHeight, 1);

                vkCmdBlitImage(cmd,
                        captureImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        captureImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        blit, VK_FILTER_LINEAR);

                barrier.subresourceRange(r -> r
                                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                .baseArrayLayer(0).layerCount(6)
                                .baseMipLevel(dstMip).levelCount(1))
                        .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                        .newLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                        .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                        .dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                        0, null, null, barrier);

                mipWidth = dstWidth;
                mipHeight = dstHeight;
            }

            // whole chain: TRANSFER_SRC_OPTIMAL -> SHADER_READ_ONLY_OPTIMAL
            barrier.subresourceRange(r -> r
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseArrayLayer(0).layerCount(6)
                            .baseMipLevel(0).levelCount(CAPTURE_MIP_LEVELS))
                    .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcAccessMask(VK_ACCESS_TRANSFER_READ_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, null, null, barrier);

            ctx.endSingleTimeCommands(cmd);
        }
    }

    public static int captureMipLevels() { return CAPTURE_MIP_LEVELS; }

    private void createCaptureDepth() {
        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(VK_FORMAT_D32_SFLOAT)
                    .mipLevels(1).arrayLayers(1)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(CAPTURE_SIZE).height(CAPTURE_SIZE).depth(1);

            LongBuffer pImage = stack.mallocLong(1);
            vkCreateImage(ctx.device(), imageInfo, null, pImage);
            captureDepthImage = pImage.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetImageMemoryRequirements(ctx.device(), captureDepthImage, memReqs);
            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));
            LongBuffer pMemory = stack.mallocLong(1);
            vkAllocateMemory(ctx.device(), allocInfo, null, pMemory);
            captureDepthImageMemory = pMemory.get(0);
            vkBindImageMemory(ctx.device(), captureDepthImage, captureDepthImageMemory, 0);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(captureDepthImage).viewType(VK_IMAGE_VIEW_TYPE_2D).format(VK_FORMAT_D32_SFLOAT);
            viewInfo.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(1));
            LongBuffer pView = stack.mallocLong(1);
            vkCreateImageView(ctx.device(), viewInfo, null, pView);
            captureDepthImageView = pView.get(0);
        }
    }
    private void createCaptureFramebuffers(long renderPass) {
        try (MemoryStack stack = stackPush()) {
            for (int face = 0; face < 6; face++) {
                VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                        .renderPass(renderPass)
                        .pAttachments(stack.longs(captureFaceViews[face], captureDepthImageView))
                        .width(CAPTURE_SIZE).height(CAPTURE_SIZE).layers(1);
                LongBuffer fbHandle = stack.mallocLong(1);
                if (vkCreateFramebuffer(ctx.device(), fbInfo, null, fbHandle) != VK_SUCCESS)
                    throw new RuntimeException("Failed to create probe capture framebuffer for face " + face);
                captureFramebuffers[face] = fbHandle.get(0);
            }
        }
    }
    private void createPrefilteredCubemap() {
        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .flags(VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(PREFILTERED_FORMAT)
                    .mipLevels(MIP_LEVELS)
                    .arrayLayers(6)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(PREFILTERED_SIZE).height(PREFILTERED_SIZE).depth(1);

            LongBuffer pImage = stack.mallocLong(1);
            vkCreateImage(ctx.device(), imageInfo, null, pImage);
            prefilteredImage = pImage.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetImageMemoryRequirements(ctx.device(), prefilteredImage, memReqs);
            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));
            LongBuffer pMemory = stack.mallocLong(1);
            vkAllocateMemory(ctx.device(), allocInfo, null, pMemory);
            prefilteredImageMemory = pMemory.get(0);
            vkBindImageMemory(ctx.device(), prefilteredImage, prefilteredImageMemory, 0);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(prefilteredImage).viewType(VK_IMAGE_VIEW_TYPE_CUBE).format(PREFILTERED_FORMAT);
            viewInfo.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(MIP_LEVELS)
                    .baseArrayLayer(0).layerCount(6));
            LongBuffer pView = stack.mallocLong(1);
            vkCreateImageView(ctx.device(), viewInfo, null, pView);
            prefilteredImageView = pView.get(0);

            for (int mip = 0; mip < MIP_LEVELS; mip++) {
                final int m = mip;
                VkImageViewCreateInfo mipViewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(prefilteredImage).viewType(VK_IMAGE_VIEW_TYPE_CUBE).format(PREFILTERED_FORMAT);
                mipViewInfo.subresourceRange(r -> r
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(m).levelCount(1)
                        .baseArrayLayer(0).layerCount(6));
                LongBuffer pMipView = stack.mallocLong(1);
                vkCreateImageView(ctx.device(), mipViewInfo, null, pMipView);
                prefilteredMipViews[mip] = pMipView.get(0);
            }

            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .borderColor(VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                    .minLod(0).maxLod(MIP_LEVELS).mipLodBias(0);
            LongBuffer pSampler = stack.mallocLong(1);
            vkCreateSampler(ctx.device(), samplerInfo, null, pSampler);
            prefilteredSampler = pSampler.get(0);
        }
    }
    public Matrix4f[] captureViewMatrices() {
        Vector3f eye = new Vector3f(posX, posY, posZ);
        Vector3f[] targets = {
                new Vector3f(posX + 1, posY, posZ), new Vector3f(posX - 1, posY, posZ),
                new Vector3f(posX, posY + 1, posZ), new Vector3f(posX, posY - 1, posZ),  // swapped
                new Vector3f(posX, posY, posZ + 1), new Vector3f(posX, posY, posZ - 1)
        };
        Vector3f[] ups = {
                new Vector3f(0, -1, 0), new Vector3f(0, -1, 0),
                new Vector3f(0, 0, 1), new Vector3f(0, 0, -1),  // swapped
                new Vector3f(0, -1, 0), new Vector3f(0, -1, 0)
        };
        Matrix4f[] views = new Matrix4f[6];
        for (int i = 0; i < 6; i++) {
            views[i] = new Matrix4f().lookAt(eye, targets[i], ups[i]);
        }
        return views;
    }

    public static Matrix4f captureProjection() {
        return new Matrix4f().perspective((float) Math.toRadians(90.0), 1.0f, 0.1f, 500.0f, true);
    }

    // ACCESSORS -----------------------------------------------------------------------------------------------------

    public long captureImage() { return captureImage; }
    public long captureImageView() { return captureImageView; }
    public long captureFaceView(int face) { return captureFaceViews[face]; }
    public long captureSampler() { return captureSampler; }
    public long captureDepthImageView() { return captureDepthImageView; }

    public long prefilteredImage() { return prefilteredImage; }
    public long prefilteredImageView() { return prefilteredImageView; }
    public long prefilteredMipView(int mip) { return prefilteredMipViews[mip]; }
    public long prefilteredSampler() { return prefilteredSampler; }

    public long captureFramebuffer(int face) { return captureFramebuffers[face]; }

    public static int captureSize() { return CAPTURE_SIZE; }
    public static int prefilteredSize() { return PREFILTERED_SIZE; }
    public static int mipLevels() { return MIP_LEVELS; }

    public float x() { return posX; } public float y() { return posY; } public float z() { return posZ; }
    public void setPosition(float x, float y, float z) { posX = x; posY = y; posZ = z; markDirty(); }

    public boolean isDirty() { return dirty; }
    public void markDirty() { dirty = true; }
    public void markClean() {
        dirty = false;
        capturedOnce = true;
    }    public float priority() { return priority; }
    public void setPriority(float p) { priority = p; }
    public float influenceRadius() { return influenceRadius; }
    public void setInfluenceRadius(float r) { influenceRadius = r; }
    public void setInfluenceBox(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        boxMinX = minX; boxMinY = minY; boxMinZ = minZ;
        boxMaxX = maxX; boxMaxY = maxY; boxMaxZ = maxZ;
    }
    public float boxMinX() { return boxMinX; } public float boxMinY() { return boxMinY; } public float boxMinZ() { return boxMinZ; }
    public float boxMaxX() { return boxMaxX; } public float boxMaxY() { return boxMaxY; } public float boxMaxZ() { return boxMaxZ; }
    public boolean hasBeenCapturedOnce() { return capturedOnce; }


    @Override
    public void close() {
        for (long fb : captureFramebuffers) vkDestroyFramebuffer(ctx.device(), fb, null);
        vkDestroySampler(ctx.device(), prefilteredSampler, null);
        for (long v : prefilteredMipViews) vkDestroyImageView(ctx.device(), v, null);
        vkDestroyImageView(ctx.device(), prefilteredImageView, null);
        vkDestroyImage(ctx.device(), prefilteredImage, null);
        vkFreeMemory(ctx.device(), prefilteredImageMemory, null);

        vkDestroyImageView(ctx.device(), captureDepthImageView, null);
        vkDestroyImage(ctx.device(), captureDepthImage, null);
        vkFreeMemory(ctx.device(), captureDepthImageMemory, null);

        vkDestroySampler(ctx.device(), captureSampler, null);
        for (long v : captureFaceViews) vkDestroyImageView(ctx.device(), v, null);
        vkDestroyImageView(ctx.device(), captureImageView, null);
        vkDestroyImage(ctx.device(), captureImage, null);
        vkFreeMemory(ctx.device(), captureImageMemory, null);
    }
}