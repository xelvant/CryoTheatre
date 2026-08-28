package cryotheatre.pathtracer;

import cryotheatre.vulkan.*;
import org.joml.Vector3f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.nio.file.Path;
import java.util.List;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.stb.STBImageWrite.stbi_write_png;
import static org.lwjgl.vulkan.VK10.*;

public final class GpuPathTracer implements AutoCloseable, GpuTexture {

    private static final int NODE_FLOATS = 8;
    private static final int TRI_FLOATS = 28;
    private static final int MAT_FLOATS = 8;
    private static final int MAT_META_INTS = 4;
    private static final int LIGHT_FLOATS = 16;
    private static final int PUSH_BYTES = 96;

    private final VulkanContext ctx;
    private final int width, height, maxBounces;
    private final float saturation;
    private final int tonemapMode;
    private int frameCount;
    private final PathCamera camera;

    private final ComputePipeline pipeline;
    private final DescriptorSetsLayout descriptorSet;
    private final Buffer nodeBuffer;
    private final Buffer primIndexBuffer;
    private final Buffer triBuffer;
    private final Buffer matBuffer;
    private final Buffer matMetaBuffer;
    private final Buffer texelBuffer;
    private final Buffer lightBuffer;

    private long accumImage;
    private long accumMemory;
    private long accumView;
    private long accumSampler;
    private int currentImageLayout = VK_IMAGE_LAYOUT_UNDEFINED;

    public GpuPathTracer(VulkanContext ctx, SceneSnapshot snapshot, Bvh bvh,
                         int maxBounces, int width, int height,
                         EnvironmentCubemap envCubemap,
                         float saturation, int tonemapMode) {
        this.ctx = ctx;
        this.width = width;
        this.height = height;
        this.maxBounces = maxBounces;
        this.saturation = saturation;
        this.tonemapMode = tonemapMode;
        this.frameCount = 0;
        this.camera = snapshot.camera;

        float[] nodeData = packNodes(bvh);
        int[] primIdxData = bvh.primIndices();
        float[] triData = packTriangles(snapshot.triangles);
        float[] matData = packMaterials(snapshot.materials);
        int[] matMetaData = packMaterialMeta(snapshot.materials);
        int[] texelData = packMaterialTexels(snapshot.materials);
        float[] lightData = packLights(snapshot.lights);

        nodeBuffer = new Buffer(ctx, (long) nodeData.length * Float.BYTES,
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        nodeBuffer.upload(nodeData);

        primIndexBuffer = new Buffer(ctx, (long) primIdxData.length * Integer.BYTES,
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        primIndexBuffer.upload(primIdxData);

        triBuffer = new Buffer(ctx, (long) triData.length * Float.BYTES,
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        triBuffer.upload(triData);

        matBuffer = new Buffer(ctx, (long) matData.length * Float.BYTES,
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        matBuffer.upload(matData);

        matMetaBuffer = new Buffer(ctx, (long) matMetaData.length * Integer.BYTES,
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        matMetaBuffer.upload(matMetaData);

        texelBuffer = new Buffer(ctx, (long) texelData.length * Integer.BYTES,
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        texelBuffer.upload(texelData);

        lightBuffer = new Buffer(ctx, (long) lightData.length * Float.BYTES,
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        lightBuffer.upload(lightData);

        createAccumImage();

        List<DescriptorSetsLayout.BindingSpec> bindings = List.of(
                new DescriptorSetsLayout.BindingSpec(0, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        VK_SHADER_STAGE_COMPUTE_BIT),
                new DescriptorSetsLayout.BindingSpec(1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        VK_SHADER_STAGE_COMPUTE_BIT),
                new DescriptorSetsLayout.BindingSpec(2, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        VK_SHADER_STAGE_COMPUTE_BIT),
                new DescriptorSetsLayout.BindingSpec(3, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        VK_SHADER_STAGE_COMPUTE_BIT),
                new DescriptorSetsLayout.BindingSpec(4, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        VK_SHADER_STAGE_COMPUTE_BIT),
                new DescriptorSetsLayout.BindingSpec(5, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,
                        VK_SHADER_STAGE_COMPUTE_BIT),
                new DescriptorSetsLayout.BindingSpec(6, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        VK_SHADER_STAGE_COMPUTE_BIT),
                new DescriptorSetsLayout.BindingSpec(7, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        VK_SHADER_STAGE_COMPUTE_BIT),
                new DescriptorSetsLayout.BindingSpec(8, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                        VK_SHADER_STAGE_COMPUTE_BIT)
        );

        long layoutHandle = DescriptorSetsLayout.layoutHandle(ctx, bindings);

        pipeline = new ComputePipeline(ctx, "pathtrace.comp",
                layoutHandle, PUSH_BYTES);

        descriptorSet = DescriptorSetsLayout.builder(ctx, bindings)
                .buffer(0, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        nodeBuffer.handle(), 0, nodeBuffer.size())
                .buffer(1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        primIndexBuffer.handle(), 0, primIndexBuffer.size())
                .buffer(2, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        triBuffer.handle(), 0, triBuffer.size())
                .buffer(3, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        matBuffer.handle(), 0, matBuffer.size())
                .buffer(4, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        lightBuffer.handle(), 0, lightBuffer.size())
                .image(5, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,
                        accumView, VK_IMAGE_LAYOUT_GENERAL)
                .buffer(6, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        matMetaBuffer.handle(), 0, matMetaBuffer.size())
                .buffer(7, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,
                        texelBuffer.handle(), 0, texelBuffer.size())
                .image(8, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                        envCubemap.imageView(), envCubemap.sampler(),
                        VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                .build();
    }

    public void recordDispatch(VkCommandBuffer cmd, MemoryStack stack) {
        if (currentImageLayout != VK_IMAGE_LAYOUT_GENERAL) {
            transitionImage(cmd, stack, currentImageLayout, VK_IMAGE_LAYOUT_GENERAL);
        }

        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline.handle());
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline.pipelineLayout(),
                0, stack.longs(descriptorSet.handle()), null);

        ByteBuffer push = stack.malloc(PUSH_BYTES);
        push.putFloat(0, camera.position.x);
        push.putFloat(4, camera.position.y);
        push.putFloat(8, camera.position.z);
        push.putFloat(12, 0f);
        push.putFloat(16, camera.forward().x);
        push.putFloat(20, camera.forward().y);
        push.putFloat(24, camera.forward().z);
        push.putFloat(28, 0f);
        push.putFloat(32, camera.right().x);
        push.putFloat(36, camera.right().y);
        push.putFloat(40, camera.right().z);
        push.putFloat(44, 0f);
        push.putFloat(48, camera.up().x);
        push.putFloat(52, camera.up().y);
        push.putFloat(56, camera.up().z);
        push.putFloat(60, 0f);
        push.putInt(64, width);
        push.putInt(68, height);
        push.putInt(72, frameCount);
        push.putInt(76, maxBounces);
        push.putFloat(80, (float) Math.toRadians(camera.fovY));
        push.putFloat(84, (float) width / height);
        push.putFloat(88, saturation);
        push.putFloat(92, (float) tonemapMode);
        vkCmdPushConstants(cmd, pipeline.pipelineLayout(),
                VK_SHADER_STAGE_COMPUTE_BIT, 0, push);

        int groupsX = (width + 7) / 8;
        int groupsY = (height + 7) / 8;
        vkCmdDispatch(cmd, groupsX, groupsY, 1);

        transitionImage(cmd, stack,
                VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

        frameCount++;
    }

    public int frameCount() { return frameCount; }

    public boolean isDone() { return false; }

    @Override
    public long imageView() { return accumView; }

    @Override
    public long sampler() { return accumSampler; }

    public void exportToFile(Path output) {
        vkDeviceWaitIdle(ctx.device());
        try (MemoryStack stack = stackPush()) {
            long bytesPerPx = 16; // R32G32B32A32_SFLOAT = 4 floats
            long bytes = (long) width * height * bytesPerPx;
            Buffer staging = new Buffer(ctx, bytes,
                    VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            try {
                VkCommandBuffer cmd = ctx.beginSingleTimeCommands();

                VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                        .oldLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                        .newLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                        .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .image(accumImage);
                barrier.subresourceRange()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(0).layerCount(1);
                barrier.srcAccessMask(VK_ACCESS_SHADER_READ_BIT)
                        .dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
                vkCmdPipelineBarrier(cmd,
                        VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                        VK_PIPELINE_STAGE_TRANSFER_BIT,
                        0, null, null, barrier);

                VkBufferImageCopy.Buffer copyRegion = VkBufferImageCopy.calloc(1, stack)
                        .bufferOffset(0)
                        .bufferRowLength(0).bufferImageHeight(0);
                copyRegion.imageSubresource()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .mipLevel(0)
                        .baseArrayLayer(0)
                        .layerCount(1);
                copyRegion.imageOffset(o -> o.x(0).y(0).z(0));
                copyRegion.imageExtent(e -> e.width(width).height(height).depth(1));
                vkCmdCopyImageToBuffer(cmd, accumImage,
                        VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        staging.handle(), copyRegion);

                VkImageMemoryBarrier.Buffer backBarrier = VkImageMemoryBarrier.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                        .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                        .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                        .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .image(accumImage);
                backBarrier.subresourceRange()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(0).layerCount(1);
                backBarrier.srcAccessMask(VK_ACCESS_TRANSFER_READ_BIT)
                        .dstAccessMask(0);
                vkCmdPipelineBarrier(cmd,
                        VK_PIPELINE_STAGE_TRANSFER_BIT,
                        VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                        0, null, null, backBarrier);

                ctx.endSingleTimeCommands(cmd);

                PointerBuffer ppData = stack.mallocPointer(1);
                if (vkMapMemory(ctx.device(), staging.memory(), 0, bytes, 0, ppData) != VK_SUCCESS)
                    throw new RuntimeException("Failed to map staging buffer for export");
                ByteBuffer floatRgba = ppData.getByteBuffer(0, (int) bytes);

                int totalPx = width * height;
                ByteBuffer pngRgba = memAlloc(totalPx * 4);
                try {
                    for (int px = 0; px < totalPx; px++) {
                        int srcOff = px * 16;
                        int dstOff = px * 4;
                        float r = (float)Math.pow(Math.max(0f, Math.min(1f, floatRgba.getFloat(srcOff))), 1.0/2.2);
                        float g = (float)Math.pow(Math.max(0f, Math.min(1f, floatRgba.getFloat(srcOff + 4))), 1.0/2.2);
                        float b = (float)Math.pow(Math.max(0f, Math.min(1f, floatRgba.getFloat(srcOff + 8))), 1.0/2.2);
                        int ri = Math.min(255, Math.max(0, (int)(r * 255.0f)));
                        int gi = Math.min(255, Math.max(0, (int)(g * 255.0f)));
                        int bi = Math.min(255, Math.max(0, (int)(b * 255.0f)));
                        pngRgba.put(dstOff,     (byte) ri);
                        pngRgba.put(dstOff + 1, (byte) gi);
                        pngRgba.put(dstOff + 2, (byte) bi);
                        pngRgba.put(dstOff + 3, (byte) 255);
                    }
                    vkUnmapMemory(ctx.device(), staging.memory());

                    Path abs = output.toAbsolutePath();
                    Path parent = abs.getParent();
                    if (parent != null) {
                        try { java.nio.file.Files.createDirectories(parent); }
                        catch (java.io.IOException ignored) {}
                    }
                    if (!stbi_write_png(abs.toString(), width, height, 4, pngRgba, width * 4))
                        throw new RuntimeException("STB failed to write " + abs);
                    System.out.println("[GPU-PT] exported -> " + abs);
                } finally {
                    memFree(pngRgba);
                }
            } finally {
                staging.close();
            }
        }
        currentImageLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    }

    private static float acesTonemap(float x) {
        float a = 2.51f, b = 0.03f, c = 2.43f, d = 0.59f, e = 0.14f;
        return Math.max(0f, Math.min(1f, (x * (a * x + b)) / (x * (c * x + d) + e)));
    }

    private static float agxTonemap(float x) {
        float ai = 0.842479062253094f, bi = 0.0423508496788928f;
        float ci = 0.0784335999999992f, di = 0.878468636469772f;
        float ao = 0.842479062253094f, bo = 0.0423508496788928f;
        float co = 0.0784335999999992f, dd = 0.878468636469772f;
        x = Math.max(0f, x);
        float x2 = x * x;
        return Math.max(0f, Math.min(1f, (ai * x2 + bi * x) / (x2 + co * x + dd)));
    }

    private float[] applyTonemap(float r, float g, float b) {
        switch (tonemapMode) {
            case 1: return new float[]{ acesTonemap(r), acesTonemap(g), acesTonemap(b) };
            case 2: return new float[]{ agxTonemap(r), agxTonemap(g), agxTonemap(b) };
            default: return new float[]{ Math.max(0f, Math.min(1f, r)),
                                         Math.max(0f, Math.min(1f, g)),
                                         Math.max(0f, Math.min(1f, b)) };
        }
    }

    private static float[] adjustSaturation(float r, float g, float b, float s) {
        float luma = 0.2126f * r + 0.7152f * g + 0.0722f * b;
        return new float[]{ luma + s * (r - luma), luma + s * (g - luma), luma + s * (b - luma) };
    }

    private void transitionImage(VkCommandBuffer cmd, MemoryStack stack,
                                 int oldLayout, int newLayout) {
        int srcAccess, dstAccess, srcStage, dstStage;

        if (oldLayout == VK_IMAGE_LAYOUT_UNDEFINED) {
            srcAccess = 0;
            srcStage = VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT;
        } else {
            srcAccess = VK_ACCESS_SHADER_WRITE_BIT;
            srcStage = VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT;
        }

        if (newLayout == VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
            dstAccess = VK_ACCESS_SHADER_READ_BIT;
            dstStage = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
        } else {
            dstAccess = VK_ACCESS_SHADER_WRITE_BIT;
            dstStage = VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT;
        }

        VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                .oldLayout(oldLayout)
                .newLayout(newLayout)
                .srcAccessMask(srcAccess)
                .dstAccessMask(dstAccess)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(accumImage);
        barrier.subresourceRange()
                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1);

        vkCmdPipelineBarrier(cmd, srcStage, dstStage,
                0, null, null, barrier);

        currentImageLayout = newLayout;
    }

    private void createAccumImage() {
        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(VK_FORMAT_R32G32B32A32_SFLOAT)
                    .mipLevels(1)
                    .arrayLayers(1)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(width).height(height).depth(1);

            LongBuffer pImage = stack.mallocLong(1);
            if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
                throw new RuntimeException("Failed to create accum image");
            accumImage = pImage.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetImageMemoryRequirements(ctx.device(), accumImage, memReqs);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

            LongBuffer pMemory = stack.mallocLong(1);
            if (vkAllocateMemory(ctx.device(), allocInfo, null, pMemory) != VK_SUCCESS)
                throw new RuntimeException("Failed to allocate accum image memory");
            accumMemory = pMemory.get(0);
            vkBindImageMemory(ctx.device(), accumImage, accumMemory, 0);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(accumImage)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(VK_FORMAT_R32G32B32A32_SFLOAT);
            viewInfo.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(1);

            LongBuffer pView = stack.mallocLong(1);
            if (vkCreateImageView(ctx.device(), viewInfo, null, pView) != VK_SUCCESS)
                throw new RuntimeException("Failed to create accum image view");
            accumView = pView.get(0);

            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_LINEAR)
                    .minFilter(VK_FILTER_LINEAR)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .anisotropyEnable(false)
                    .maxAnisotropy(1f)
                    .unnormalizedCoordinates(false)
                    .compareEnable(false)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .minLod(0f)
                    .maxLod(0f);

            LongBuffer pSampler = stack.mallocLong(1);
            if (vkCreateSampler(ctx.device(), samplerInfo, null, pSampler) != VK_SUCCESS)
                throw new RuntimeException("Failed to create accum sampler");
            accumSampler = pSampler.get(0);
        }
    }

    private static float[] packNodes(Bvh bvh) {
        BvhNode[] nodes = bvh.nodes();
        int count = bvh.nodeCount();
        int rootIndex = bvh.rootIndex();

        int[] remap = new int[count];
        java.util.Arrays.fill(remap, -1);
        int next = 0;
        int[] stack = new int[count];
        int sp = 0;
        stack[sp++] = rootIndex;
        while (sp > 0) {
            int idx = stack[--sp];
            if (remap[idx] >= 0) continue;
            remap[idx] = next++;
            BvhNode n = nodes[idx];
            if (!n.isLeaf) {
                stack[sp++] = n.leftFirst;
                stack[sp++] = n.count;
            }
        }

        float[] out = new float[count * NODE_FLOATS];
        for (int i = 0; i < count; i++) {
            BvhNode n = nodes[i];
            int newIdx = remap[i];
            int off = newIdx * NODE_FLOATS;
            out[off]     = n.aabb.minX;
            out[off + 1] = n.aabb.minY;
            out[off + 2] = n.aabb.minZ;
            if (n.isLeaf) {
                out[off + 3] = Float.intBitsToFloat(n.leftFirst);
                out[off + 7] = Float.intBitsToFloat(n.count);
            } else {
                out[off + 3] = Float.intBitsToFloat(remap[n.leftFirst]);
                out[off + 7] = Float.intBitsToFloat(-(remap[n.count] + 1));
            }
            out[off + 4] = n.aabb.maxX;
            out[off + 5] = n.aabb.maxY;
            out[off + 6] = n.aabb.maxZ;
        }
        return out;
    }

    private static float[] packTriangles(PathTriangle[] tris) {
        int count = tris.length;
        float[] out = new float[count * TRI_FLOATS];
        for (int i = 0; i < count; i++) {
            PathTriangle t = tris[i];
            int off = i * TRI_FLOATS;
            out[off]      = t.v0x; out[off + 1]  = t.v0y; out[off + 2]  = t.v0z;
            out[off + 3]  = t.n0x; out[off + 4]  = t.n0y; out[off + 5]  = t.n0z;
            out[off + 6]  = t.u0;  out[off + 7]  = t.v0u;
            out[off + 8]  = t.v1x; out[off + 9]  = t.v1y; out[off + 10] = t.v1z;
            out[off + 11] = t.n1x; out[off + 12] = t.n1y; out[off + 13] = t.n1z;
            out[off + 14] = t.u1;  out[off + 15] = t.v1v;
            out[off + 16] = t.v2x; out[off + 17] = t.v2y; out[off + 18] = t.v2z;
            out[off + 19] = t.n2x; out[off + 20] = t.n2y; out[off + 21] = t.n2z;
            out[off + 22] = t.u2;  out[off + 23] = t.v2w;
            out[off + 24] = Float.intBitsToFloat(t.materialIndex);
        }
        return out;
    }

    private static float[] packMaterials(PathMaterial[] mats) {
        int count = mats.length;
        float[] out = new float[count * MAT_FLOATS];
        for (int i = 0; i < count; i++) {
            PathMaterial m = mats[i];
            int off = i * MAT_FLOATS;
            Vector3f alb = m.sampleDiffuse(0.5f, 0.5f);
            out[off]     = alb.x; out[off + 1] = alb.y; out[off + 2] = alb.z;
            out[off + 3] = m.roughness;
            out[off + 4] = m.metallic;
            out[off + 5] = m.emissive.x; out[off + 6] = m.emissive.y; out[off + 7] = m.emissive.z;
        }
        return out;
    }

    private static int[] packMaterialMeta(PathMaterial[] mats) {
        int[] out = new int[mats.length * MAT_META_INTS];
        int texelCursor = 0;
        for (int i = 0; i < mats.length; i++) {
            PathMaterial m = mats[i];
            int off = i * MAT_META_INTS;
            int texelCount = Math.max(1, m.texWidth * m.texHeight);
            out[off] = texelCursor;
            out[off + 1] = Math.max(1, m.texWidth);
            out[off + 2] = Math.max(1, m.texHeight);
            out[off + 3] = 0;
            texelCursor += texelCount;
        }
        return out;
    }

    private static int[] packMaterialTexels(PathMaterial[] mats) {
        int total = 0;
        for (PathMaterial m : mats) total += Math.max(1, m.texWidth * m.texHeight);
        int[] out = new int[total];
        int cursor = 0;
        for (PathMaterial m : mats) {
            int w = Math.max(1, m.texWidth);
            int h = Math.max(1, m.texHeight);
            byte[] rgba = m.diffuseRGBA;
            if (rgba == null || rgba.length < w * h * 4) {
                out[cursor++] = 0xffffffff;
                continue;
            }
            for (int i = 0; i < w * h; i++) {
                int base = i * 4;
                int r = Byte.toUnsignedInt(rgba[base]);
                int g = Byte.toUnsignedInt(rgba[base + 1]);
                int b = Byte.toUnsignedInt(rgba[base + 2]);
                int a = Byte.toUnsignedInt(rgba[base + 3]);
                out[cursor++] = (a << 24) | (b << 16) | (g << 8) | r;
            }
        }
        return out;
    }

    private static float[] packLights(PathLight[] lights) {
        int count = lights.length;
        float[] out = new float[count * LIGHT_FLOATS];
        for (int i = 0; i < count; i++) {
            PathLight l = lights[i];
            int off = i * LIGHT_FLOATS;
            out[off]      = Float.intBitsToFloat(l.type.ordinal());
            out[off + 1]  = l.intensity;
            out[off + 2]  = l.radius;
            out[off + 3]  = l.coneAngleCos;
            out[off + 4]  = l.position.x; out[off + 5]  = l.position.y; out[off + 6]  = l.position.z;
            out[off + 7]  = 0f;
            out[off + 8]  = l.direction.x; out[off + 9]  = l.direction.y; out[off + 10] = l.direction.z;
            out[off + 11] = 0f;
            out[off + 12] = l.color.x; out[off + 13] = l.color.y; out[off + 14] = l.color.z;
            out[off + 15] = 0f;
        }
        return out;
    }

    @Override
    public void close() {
        vkDeviceWaitIdle(ctx.device());
        if (accumSampler != VK_NULL_HANDLE) {
            vkDestroySampler(ctx.device(), accumSampler, null);
            accumSampler = VK_NULL_HANDLE;
        }
        if (accumView != VK_NULL_HANDLE) {
            vkDestroyImageView(ctx.device(), accumView, null);
            accumView = VK_NULL_HANDLE;
        }
        if (accumImage != VK_NULL_HANDLE) {
            vkDestroyImage(ctx.device(), accumImage, null);
            accumImage = VK_NULL_HANDLE;
        }
        if (accumMemory != VK_NULL_HANDLE) {
            vkFreeMemory(ctx.device(), accumMemory, null);
            accumMemory = VK_NULL_HANDLE;
        }
        nodeBuffer.close();
        primIndexBuffer.close();
        triBuffer.close();
        matBuffer.close();
        matMetaBuffer.close();
        texelBuffer.close();
        lightBuffer.close();
        descriptorSet.close();
        pipeline.close();
    }
}
