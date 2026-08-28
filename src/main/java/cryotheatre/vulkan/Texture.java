package cryotheatre.vulkan;

import com.github.luben.zstd.Zstd;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import static org.lwjgl.stb.STBImage.*;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.*;

public final class Texture implements GpuTexture {
    private static final int INITIAL_UPLOAD_MAX_SIZE = 1024;
    private static final int STREAM_UPLOAD_MAX_SIZE = 2048;
    private static final int DEFERRED_DESTROY_FRAMES = 8;
    private static final List<DeferredDestroy> deferredDestroys = new ArrayList<>();

    private final VulkanContext ctx;
    private long image;
    private long imageMemory;
    private long imageView;
    private long sampler;
    private boolean hasAlpha;
    private final Vector3f averageColor = new Vector3f(1.0f, 1.0f, 1.0f);
    private int mipLevels;
    private byte[] sourceBytes;
    private byte[] alphaSourceBytes;
    private String label = "<raw>";
    private int originalWidth;
    private int originalHeight;
    private int uploadedWidth;
    private int uploadedHeight;
    private int format = VK_FORMAT_R8G8B8A8_SRGB;
    private boolean compressed;
    private boolean streamUpgradeDisabled;
    private String streamUpgradeFailureReason;

    private final Object streamLock = new Object();

    public Texture(VulkanContext ctx, String resourcePath) {
        this.ctx = ctx;
        byte[] bytes = readResource(resourcePath);
        rememberSource(bytes, null, resourcePath);
        loadTextureBytes(bytes, resourcePath, INITIAL_UPLOAD_MAX_SIZE);
    }

    public Texture(VulkanContext ctx, String diffuseResourcePath, String alphaResourcePath) {
        this.ctx = ctx;
        byte[] diffuseBytes = readResource(diffuseResourcePath);
        byte[] alphaBytes = readResource(alphaResourcePath);
        rememberSource(diffuseBytes, alphaBytes, diffuseResourcePath + "|" + alphaResourcePath);
        loadDiffuseWithAlpha(diffuseBytes, alphaBytes, diffuseResourcePath, alphaResourcePath, INITIAL_UPLOAD_MAX_SIZE);
    }

    public Texture(VulkanContext ctx, int red, int green, int blue, int alpha) {
        this.ctx = ctx;
        averageColor.set(red / 255.0f, green / 255.0f, blue / 255.0f);
        ByteBuffer pixels = memAlloc(4);
        pixels.put((byte) red)
                .put((byte) green)
                .put((byte) blue)
                .put((byte) alpha)
                .flip();

        try (MemoryStack stack = stackPush()) {
            Buffer staging = new Buffer(ctx, 4,
                    VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            staging.uploadRaw(pixels);
            createImage(1, 1, stack);
            transitionImageLayout(VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
            copyBufferToImage(staging.handle(), 1, 1);
            transitionImageLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            staging.close();
            imageView = createImageView();
            sampler = createSampler();
        } finally {
            memFree(pixels);
        }
    }
    public Texture(VulkanContext ctx, int width, int height, byte[] rawRgbaPixels) {
        this.ctx = ctx;
        this.hasAlpha = false;
        this.averageColor.set(1, 1, 1);

        try (MemoryStack stack = stackPush()) {
            ByteBuffer pixels = memAlloc(rawRgbaPixels.length);
            pixels.put(rawRgbaPixels).flip();

            long imageSize = (long) width * height * 4;
            Buffer staging = new Buffer(ctx, imageSize,
                    VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            staging.uploadRaw(pixels);
            memFree(pixels);

            createImage(width, height, stack);
            transitionImageLayout(VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
            copyBufferToImage(staging.handle(), width, height);
            generateMipmaps(width, height);

            staging.close();
            imageView = createImageView();
            sampler = createSampler();
        }
    }

    public Texture(VulkanContext ctx, byte[] bytes, String label) {
        this.ctx = ctx;
        rememberSource(bytes, null, label);
        loadTextureBytes(bytes, label, INITIAL_UPLOAD_MAX_SIZE);
    }

    private void rememberSource(byte[] bytes, byte[] alphaBytes, String label) {
        this.sourceBytes = bytes.clone();
        this.alphaSourceBytes = alphaBytes == null ? null : alphaBytes.clone();
        this.label = label;
    }

    private void loadTextureBytes(byte[] bytes, String label, int maxUploadSize) {
        if (isDds(bytes)) {
            loadDds(bytes, label, maxUploadSize);
        } else {
            loadFromBytes(bytes, label, maxUploadSize);
        }
    }

    private static byte[] readResource(String resourcePath) {
        boolean explicitZstd = resourcePath.endsWith(".zst");
        String zstdPath = explicitZstd ? resourcePath : resourcePath + ".zst";
        try (InputStream compressed = Texture.class.getResourceAsStream(zstdPath)) {
            if (compressed != null) {
                byte[] compressedBytes = compressed.readAllBytes();
                long size = Zstd.decompressedSize(compressedBytes);
                if (size <= 0 || size > Integer.MAX_VALUE) {
                    throw new RuntimeException("Invalid Zstd decompressed size for texture: " + zstdPath + " size=" + size);
                }
                byte[] decompressed = Zstd.decompress(compressedBytes, (int) size);
                if (Zstd.isError(decompressed.length)) {
                    throw new RuntimeException("Failed to decompress texture: " + zstdPath + " error=" + Zstd.getErrorName(decompressed.length));
                }
                System.out.println("Zstd texture decoded: " + zstdPath + " -> " + decompressed.length + " bytes");
                return decompressed;
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to read compressed texture: " + zstdPath, e);
        }
        if (explicitZstd) {
            throw new RuntimeException("Texture not found: " + resourcePath);
        }

        try (InputStream is = Texture.class.getResourceAsStream(resourcePath)) {
            if (is == null)
                throw new RuntimeException("Texture not found: " + resourcePath);
            return is.readAllBytes();
        } catch (IOException e) {
            throw new RuntimeException("Failed to read texture: " + resourcePath, e);
        }
    }

    private void loadFromBytes(byte[] bytes, String label, int maxUploadSize) {
        ByteBuffer imageData = memAlloc(bytes.length);
        imageData.put(bytes).flip();

        try (MemoryStack stack = stackPush()) {
            IntBuffer w = stack.mallocInt(1);
            IntBuffer h = stack.mallocInt(1);
            IntBuffer channels = stack.mallocInt(1);

            ByteBuffer pixels = stbi_load_from_memory(imageData, w, h, channels, STBI_rgb_alpha);
            if (pixels == null) {
                System.out.println("stbi FAILED to decode bytes - " + stbi_failure_reason());
            }
            this.hasAlpha = channels.get(0) == 4;
            memFree(imageData);

            if (pixels == null)
                throw new RuntimeException("stbi failed to decode " + label + ": " + stbi_failure_reason());

            int width  = w.get(0);
            int height = h.get(0);
            originalWidth = Math.max(originalWidth, width);
            originalHeight = Math.max(originalHeight, height);

            computeAverageColor(pixels, width, height);
            UploadPixels upload = prepareUploadPixels(pixels, width, height, maxUploadSize);
            stbi_image_free(pixels);
            uploadPreparedPixels(upload, stack);
        }
    }

    private void loadDiffuseWithAlpha(byte[] diffuseBytes, byte[] alphaBytes, String diffuseResourcePath,
                                      String alphaResourcePath, int maxUploadSize) {
        ByteBuffer diffuseData = bytesToBuffer(diffuseBytes);
        ByteBuffer alphaData = bytesToBuffer(alphaBytes);

        try (MemoryStack stack = stackPush()) {
            IntBuffer diffuseW = stack.mallocInt(1);
            IntBuffer diffuseH = stack.mallocInt(1);
            IntBuffer diffuseChannels = stack.mallocInt(1);
            IntBuffer alphaW = stack.mallocInt(1);
            IntBuffer alphaH = stack.mallocInt(1);
            IntBuffer alphaChannels = stack.mallocInt(1);

            ByteBuffer diffusePixels = stbi_load_from_memory(diffuseData, diffuseW, diffuseH, diffuseChannels, STBI_rgb_alpha);
            ByteBuffer alphaPixels = stbi_load_from_memory(alphaData, alphaW, alphaH, alphaChannels, STBI_rgb_alpha);
            memFree(diffuseData);
            memFree(alphaData);

            if (diffusePixels == null) {
                throw new RuntimeException("stbi failed to decode " + diffuseResourcePath + ": " + stbi_failure_reason());
            }
            if (alphaPixels == null) {
                stbi_image_free(diffusePixels);
                throw new RuntimeException("stbi failed to decode " + alphaResourcePath + ": " + stbi_failure_reason());
            }
            int width = diffuseW.get(0);
            int height = diffuseH.get(0);
            originalWidth = Math.max(originalWidth, width);
            originalHeight = Math.max(originalHeight, height);
            int alphaWidth = alphaW.get(0);
            int alphaHeight = alphaH.get(0);
            int pixelCount = width * height;
            for (int i = 0; i < pixelCount; i++) {
                int x = i % width;
                int y = i / width;
                int alphaX = x * alphaWidth / width;
                int alphaY = y * alphaHeight / height;
                int base = i * 4;
                int alphaBase = (alphaY * alphaWidth + alphaX) * 4;
                diffusePixels.put(base + 3, alphaPixels.get(alphaBase));
            }

            computeAverageColor(diffusePixels, width, height);
            UploadPixels upload = prepareUploadPixels(diffusePixels, width, height, maxUploadSize);
            stbi_image_free(diffusePixels);
            stbi_image_free(alphaPixels);
            uploadPreparedPixels(upload, stack);
        }
    }

    private UploadPixels prepareUploadPixels(ByteBuffer sourcePixels, int sourceWidth, int sourceHeight, int maxUploadSize) {
        int uploadWidth = sourceWidth;
        int uploadHeight = sourceHeight;
        int maxDim = Math.max(sourceWidth, sourceHeight);
        if (maxDim > maxUploadSize) {
            float scale = maxUploadSize / (float) maxDim;
            uploadWidth = Math.max(1, Math.round(sourceWidth * scale));
            uploadHeight = Math.max(1, Math.round(sourceHeight * scale));
        }

        ByteBuffer uploadPixels = memAlloc(uploadWidth * uploadHeight * 4);
        if (uploadWidth == sourceWidth && uploadHeight == sourceHeight) {
            ByteBuffer copy = sourcePixels.duplicate();
            copy.clear();
            uploadPixels.put(copy);
            uploadPixels.flip();
        } else {
            downscaleRgba(sourcePixels, sourceWidth, sourceHeight, uploadPixels, uploadWidth, uploadHeight);
        }
        return new UploadPixels(uploadPixels, uploadWidth, uploadHeight);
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

    private void uploadPreparedPixels(UploadPixels upload, MemoryStack stack) {
        long imageSize = (long) upload.width * upload.height * 4;
        Buffer staging = new Buffer(ctx, imageSize,
                VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        try {
            staging.uploadRaw(upload.pixels);
            memFree(upload.pixels);

            createImage(upload.width, upload.height, stack);
            transitionImageLayout(VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
            copyBufferToImage(staging.handle(), upload.width, upload.height);
            generateMipmaps(upload.width, upload.height);
            uploadedWidth = upload.width;
            uploadedHeight = upload.height;
        } finally {
            staging.close();
        }
        imageView = createImageView();
        sampler = createSampler();
    }

    private void computeAverageColor(ByteBuffer pixels, int width, int height) {
        long count = (long) width * height;
        if (count <= 0) {
            averageColor.set(1.0f, 1.0f, 1.0f);
            return;
        }
        double r = 0.0, g = 0.0, b = 0.0;
        for (int i = 0; i < count; i++) {
            int base = i * 4;
            r += srgbToLinear(Byte.toUnsignedInt(pixels.get(base)) / 255.0f);
            g += srgbToLinear(Byte.toUnsignedInt(pixels.get(base + 1)) / 255.0f);
            b += srgbToLinear(Byte.toUnsignedInt(pixels.get(base + 2)) / 255.0f);
        }
        float inv = (float) (1.0 / count);
        averageColor.set((float) r * inv, (float) g * inv, (float) b * inv);
    }

    private static float srgbToLinear(float c) {
        return c <= 0.04045f ? c / 12.92f : (float) Math.pow((c + 0.055f) / 1.055f, 2.4);
    }

    private static ByteBuffer bytesToBuffer(byte[] bytes) {
        ByteBuffer data = memAlloc(bytes.length);
        data.put(bytes).flip();
        return data;
    }

    private int streamTargetMaxDimension() {
        int sourceMax = Math.max(originalWidth, originalHeight);
        if (sourceMax <= 0) return 0;
        return Math.min(sourceMax, STREAM_UPLOAD_MAX_SIZE);
    }

    public boolean shouldStreamUpgrade(float distance) {
        return !streamUpgradeDisabled
                && sourceBytes != null
                && streamTargetMaxDimension() > Math.max(uploadedWidth, uploadedHeight)
                && distance < 10.0f;
    }

    public boolean streamUpgradeToMax() {
        synchronized (streamLock) {
            if (sourceBytes == null || streamUpgradeDisabled) return false;
            int beforeWidth = uploadedWidth;
            int beforeHeight = uploadedHeight;
            int targetMax = streamTargetMaxDimension();
            if (targetMax <= Math.max(beforeWidth, beforeHeight)) {
                streamUpgradeDisabled = true;
                streamUpgradeFailureReason = "stream cap already reached";
                return false;
            }

            long oldImage = image;
            long oldMemory = imageMemory;
            long oldView = imageView;
            long oldSampler = sampler;

            image = VK_NULL_HANDLE;
            imageMemory = VK_NULL_HANDLE;
            imageView = VK_NULL_HANDLE;
            sampler = VK_NULL_HANDLE;

            try {
                if (alphaSourceBytes == null) {
                    loadTextureBytes(sourceBytes, label, STREAM_UPLOAD_MAX_SIZE);
                } else {
                    loadDiffuseWithAlpha(sourceBytes, alphaSourceBytes, label, label, STREAM_UPLOAD_MAX_SIZE);
                }
                deferDestroy(oldSampler, oldView, oldImage, oldMemory);
                boolean improved = uploadedWidth > beforeWidth || uploadedHeight > beforeHeight;
                if (!improved || Math.max(uploadedWidth, uploadedHeight) >= streamTargetMaxDimension()) {
                    streamUpgradeDisabled = true;
                    streamUpgradeFailureReason = improved ? "stream cap reached" : "stream produced no larger upload";
                }
                return improved;
            } catch (RuntimeException e) {
                destroyHandles(sampler, imageView, image, imageMemory);
                image = oldImage;
                imageMemory = oldMemory;
                imageView = oldView;
                sampler = oldSampler;
                uploadedWidth = beforeWidth;
                uploadedHeight = beforeHeight;
                streamUpgradeDisabled = true;
                streamUpgradeFailureReason = e.getMessage();
                System.out.println("Texture stream upgrade disabled for " + label + ": " + streamUpgradeFailureReason);
                return false;
            }
        }
    }

    private void createImage(int width, int height, MemoryStack stack) {
        mipLevels = (int) Math.floor(Math.log(Math.max(width, height)) / Math.log(2)) + 1;
        createImage(width, height, mipLevels, format, stack);
    }

    private void createImage(int width, int height, int mipLevels, int imageFormat, MemoryStack stack) {
        this.mipLevels = mipLevels;
        this.format = imageFormat;
        VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                .imageType(VK_IMAGE_TYPE_2D)
                .format(imageFormat)
                .mipLevels(mipLevels)
                .arrayLayers(1)
                .samples(VK_SAMPLE_COUNT_1_BIT)
                .tiling(VK_IMAGE_TILING_OPTIMAL)
                .usage(VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT)
                .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
        imageInfo.extent().width(width).height(height).depth(1);

        LongBuffer pImage = stack.mallocLong(1);
        if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
            throw new RuntimeException("Failed to create VkImage");
        image = pImage.get(0);

        VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
        vkGetImageMemoryRequirements(ctx.device(), image, memReqs);

        VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                .allocationSize(memReqs.size())
                .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(),
                        VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

        LongBuffer pMemory = stack.mallocLong(1);
        int result = vkAllocateMemory(ctx.device(), allocInfo, null, pMemory);

        if (result != VK_SUCCESS) {
            vkDestroyImage(ctx.device(), image, null);
            image = VK_NULL_HANDLE;
            throw new RuntimeException(
                    "Failed to allocate image memory.\n" +
                            "VkResult: " + result + "\n" +
                            "Size: " + memReqs.size() + " bytes\n" +
                            "Format: " + imageInfo.format() + "\n" +
                            "Extent: " + imageInfo.extent().width() + "x" + imageInfo.extent().height()
            );
        }
        imageMemory = pMemory.get(0);

        vkBindImageMemory(ctx.device(), image, imageMemory, 0);
    }

    private void loadDds(byte[] bytes, String label, int maxUploadSize) {
        DdsTexture dds = parseDds(bytes, label);
        compressed = true;
        hasAlpha = dds.hasAlpha;
        format = dds.format;
        originalWidth = dds.width;
        originalHeight = dds.height;

        int firstMip = 0;
        while (firstMip < dds.mips.size() - 1
                && Math.max(dds.mips.get(firstMip).width, dds.mips.get(firstMip).height) > maxUploadSize) {
            firstMip++;
        }

        List<DdsMip> uploadMips = dds.mips.subList(firstMip, dds.mips.size());
        int width = uploadMips.get(0).width;
        int height = uploadMips.get(0).height;
        long uploadSize = 0;
        for (DdsMip mip : uploadMips) uploadSize += mip.data.length;

        if (uploadSize > Integer.MAX_VALUE) {
            throw new RuntimeException("DDS upload too large: " + label + " bytes=" + uploadSize);
        }

        ByteBuffer upload = memAlloc((int) uploadSize);
        for (DdsMip mip : uploadMips) upload.put(mip.data);
        upload.flip();

        Buffer staging = new Buffer(ctx, uploadSize,
                VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        try (MemoryStack stack = stackPush()) {
            staging.uploadRaw(upload);
            memFree(upload);

            createImage(width, height, uploadMips.size(), dds.format, stack);
            transitionAllMips(VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
            copyCompressedMipsToImage(staging.handle(), uploadMips);
            transitionAllMips(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            uploadedWidth = width;
            uploadedHeight = height;
            imageView = createImageView();
            sampler = createSampler();
            System.out.println("DDS texture loaded: " + label + " " + dds.width + "x" + dds.height +
                    " -> " + width + "x" + height + " mips=" + uploadMips.size());
        } finally {
            staging.close();
        }
    }

    private void transitionAllMips(int oldLayout, int newLayout) {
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
                    .baseMipLevel(0).levelCount(mipLevels)
                    .baseArrayLayer(0).layerCount(1);

            int srcStage, dstStage;
            if (oldLayout == VK_IMAGE_LAYOUT_UNDEFINED && newLayout == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL) {
                barrier.srcAccessMask(0).dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
                srcStage = VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT;
                dstStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
            } else if (oldLayout == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL && newLayout == VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
                barrier.srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
                srcStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
                dstStage = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
            } else {
                throw new RuntimeException("Unsupported full mip layout transition");
            }

            vkCmdPipelineBarrier(cmd, srcStage, dstStage, 0, null, null, barrier);
            ctx.endSingleTimeCommands(cmd);
        }
    }

    private void copyCompressedMipsToImage(long buffer, List<DdsMip> mips) {
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();
            VkBufferImageCopy.Buffer regions = VkBufferImageCopy.calloc(mips.size(), stack);
            long offset = 0;
            for (int i = 0; i < mips.size(); i++) {
                DdsMip mip = mips.get(i);
                VkBufferImageCopy region = regions.get(i);
                region.bufferOffset(offset).bufferRowLength(0).bufferImageHeight(0);
                region.imageSubresource()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .mipLevel(i)
                        .baseArrayLayer(0)
                        .layerCount(1);
                region.imageOffset().set(0, 0, 0);
                region.imageExtent().set(mip.width, mip.height, 1);
                offset += mip.data.length;
            }

            vkCmdCopyBufferToImage(cmd, buffer, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, regions);
            ctx.endSingleTimeCommands(cmd);
        }
    }

    private static boolean isDds(byte[] bytes) {
        return bytes.length >= 128 && bytes[0] == 'D' && bytes[1] == 'D' && bytes[2] == 'S' && bytes[3] == ' ';
    }

    private static DdsTexture parseDds(byte[] bytes, String label) {
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (buf.getInt(0) != 0x20534444) throw new RuntimeException("Invalid DDS magic: " + label);
        int height = buf.getInt(12);
        int width = buf.getInt(16);
        int mipCount = Math.max(1, buf.getInt(28));
        int fourCc = buf.getInt(84);
        int dataOffset = 128;
        int ddsFormat;
        int blockBytes;
        boolean alpha;

        if (fourCc == fourCc("DXT1")) {
            ddsFormat = VK_FORMAT_BC1_RGBA_SRGB_BLOCK;
            blockBytes = 8;
            alpha = false;
        } else if (fourCc == fourCc("DXT3")) {
            ddsFormat = VK_FORMAT_BC2_SRGB_BLOCK;
            blockBytes = 16;
            alpha = true;
        } else if (fourCc == fourCc("DXT5")) {
            ddsFormat = VK_FORMAT_BC3_SRGB_BLOCK;
            blockBytes = 16;
            alpha = true;
        } else if (fourCc == fourCc("DX10")) {
            int dxgiFormat = buf.getInt(128);
            dataOffset = 148;
            if (dxgiFormat == 71 || dxgiFormat == 72) {
                ddsFormat = VK_FORMAT_BC1_RGBA_SRGB_BLOCK;
                blockBytes = 8;
                alpha = false;
            } else if (dxgiFormat == 74 || dxgiFormat == 75) {
                ddsFormat = VK_FORMAT_BC2_SRGB_BLOCK;
                blockBytes = 16;
                alpha = true;
            } else if (dxgiFormat == 77 || dxgiFormat == 78) {
                ddsFormat = VK_FORMAT_BC3_SRGB_BLOCK;
                blockBytes = 16;
                alpha = true;
            } else if (dxgiFormat == 83) {
                ddsFormat = VK_FORMAT_BC5_UNORM_BLOCK;
                blockBytes = 16;
                alpha = false;
            } else if (dxgiFormat == 98 || dxgiFormat == 99) {
                ddsFormat = VK_FORMAT_BC7_SRGB_BLOCK;
                blockBytes = 16;
                alpha = true;
            } else {
                throw new RuntimeException("Unsupported DDS DXGI format " + dxgiFormat + " for " + label);
            }
        } else {
            throw new RuntimeException("Unsupported DDS FourCC " + fourCcString(fourCc) + " for " + label);
        }

        List<DdsMip> mips = new ArrayList<>();
        int offset = dataOffset;
        int mipWidth = width;
        int mipHeight = height;
        for (int i = 0; i < mipCount && offset < bytes.length; i++) {
            int size = Math.max(1, (mipWidth + 3) / 4) * Math.max(1, (mipHeight + 3) / 4) * blockBytes;
            if (offset + size > bytes.length) break;
            byte[] data = new byte[size];
            System.arraycopy(bytes, offset, data, 0, size);
            mips.add(new DdsMip(mipWidth, mipHeight, data));
            offset += size;
            mipWidth = Math.max(1, mipWidth / 2);
            mipHeight = Math.max(1, mipHeight / 2);
        }
        if (mips.isEmpty()) throw new RuntimeException("DDS has no mip data: " + label);
        return new DdsTexture(width, height, ddsFormat, alpha, mips);
    }

    public static Texture fromR8Bytes(VulkanContext ctx, int width, int height, ByteBuffer r8Pixels) {
        return new Texture(ctx, width, height, r8Pixels);
    }

    /** Private R8, single-mip constructor — used only by fromR8Bytes. */
    private Texture(VulkanContext ctx, int width, int height, ByteBuffer r8Pixels) {
        this.ctx = ctx;
        this.hasAlpha = false;
        this.averageColor.set(1, 1, 1);
        this.originalWidth = width;
        this.originalHeight = height;
        this.uploadedWidth = width;
        this.uploadedHeight = height;

        try (MemoryStack stack = stackPush()) {
            long imageSize = (long) width * height; // 1 byte/pixel, R8_UNORM
            Buffer staging = new Buffer(ctx, imageSize,
                    VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            staging.uploadRaw(r8Pixels);

            // Single mip level, R8_UNORM format — no mip chain, no blit-based downsampling.
            createImage(width, height, 1, VK_FORMAT_R8_UNORM, stack);
            transitionImageLayout(VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
            copyBufferToImage(staging.handle(), width, height);
            transitionImageLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            staging.close();
            imageView = createImageView();
            sampler = createR8Sampler();
        }
    }

    private static int fourCc(String value) {
        return value.charAt(0) | (value.charAt(1) << 8) | (value.charAt(2) << 16) | (value.charAt(3) << 24);
    }

    private static String fourCcString(int value) {
        return "" + (char) (value & 0xff) + (char) ((value >> 8) & 0xff) +
                (char) ((value >> 16) & 0xff) + (char) ((value >> 24) & 0xff);
    }

    private void transitionImageLayout(int oldLayout, int newLayout) {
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
                    .baseArrayLayer(0).layerCount(1);

            int srcStage, dstStage;

            if (oldLayout == VK_IMAGE_LAYOUT_UNDEFINED
                    && newLayout == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL) {
                barrier.srcAccessMask(0)
                        .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
                srcStage = VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT;
                dstStage = VK_PIPELINE_STAGE_TRANSFER_BIT;

            } else if (oldLayout == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL
                    && newLayout == VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
                barrier.srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                        .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
                srcStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
                dstStage = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;

            } else {
                throw new RuntimeException("Unsupported layout transition");
            }

            vkCmdPipelineBarrier(cmd, srcStage, dstStage, 0,
                    null, null, barrier);

            ctx.endSingleTimeCommands(cmd);
        }
    }

    private void generateMipmaps(int width, int height) {
        VkCommandBuffer cmd = ctx.beginSingleTimeCommands();

        try (MemoryStack stack = stackPush()) {
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .image(image)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED);
            barrier.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseArrayLayer(0).layerCount(1).levelCount(1);

            int mipWidth = width;
            int mipHeight = height;

            for (int i = 1; i < mipLevels; i++) {
                // NEW: transition destination mip i from UNDEFINED to TRANSFER_DST_OPTIMAL
                barrier.subresourceRange().baseMipLevel(i);
                barrier.oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                        .newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                        .srcAccessMask(0)
                        .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
                vkCmdPipelineBarrier(cmd,
                        VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                        0, null, null, barrier);

                // existing: transition source mip i-1 from DST to SRC
                barrier.subresourceRange().baseMipLevel(i - 1);
                barrier.oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                        .newLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                        .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                        .dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
                vkCmdPipelineBarrier(cmd,
                        VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                        0, null, null, barrier);

                int nextWidth  = Math.max(1, mipWidth / 2);
                int nextHeight = Math.max(1, mipHeight / 2);

                // blit mip i-1 Ã¢â€ â€™ mip i
                VkImageBlit.Buffer blit = VkImageBlit.calloc(1, stack);
                blit.srcOffsets(0).set(0, 0, 0);
                blit.srcOffsets(1).set(mipWidth, mipHeight, 1);
                blit.srcSubresource()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .mipLevel(i - 1).baseArrayLayer(0).layerCount(1);
                blit.dstOffsets(0).set(0, 0, 0);
                blit.dstOffsets(1).set(nextWidth, nextHeight, 1);
                blit.dstSubresource()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .mipLevel(i).baseArrayLayer(0).layerCount(1);

                vkCmdBlitImage(cmd,
                        image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        blit, VK_FILTER_LINEAR);

                // transition mip i-1 to SHADER_READ_ONLY
                barrier.oldLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                        .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                        .srcAccessMask(VK_ACCESS_TRANSFER_READ_BIT)
                        .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
                vkCmdPipelineBarrier(cmd,
                        VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                        0, null, null, barrier);

                mipWidth  = nextWidth;
                mipHeight = nextHeight;
            }

            // transition last mip level to SHADER_READ_ONLY
            barrier.subresourceRange().baseMipLevel(mipLevels - 1);
            barrier.oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, null, null, barrier);
        }

        ctx.endSingleTimeCommands(cmd);
    }

    private void copyBufferToImage(long buffer, int width, int height) {
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();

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

            vkCmdCopyBufferToImage(cmd, buffer, image,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);

            ctx.endSingleTimeCommands(cmd);
        }
    }

    private long createImageView() {
        try (MemoryStack stack = stackPush()) {
            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(image)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(format);
            viewInfo.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(mipLevels)
                    .baseArrayLayer(0).layerCount(1);
            LongBuffer pView = stack.mallocLong(1);
            if (vkCreateImageView(ctx.device(), viewInfo, null, pView) != VK_SUCCESS)
                throw new RuntimeException("Failed to create texture image view");
            return pView.get(0);
        }
    }

    private long createSampler() {
        try (MemoryStack stack = stackPush()) {
            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_LINEAR)
                    .minFilter(VK_FILTER_LINEAR)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .anisotropyEnable(false)
                    .borderColor(VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                    .unnormalizedCoordinates(false)
                    .compareEnable(false)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                    .minLod(0.0f)
                    .maxLod(mipLevels)
                    .mipLodBias(0.0f);

            LongBuffer pSampler = stack.mallocLong(1);
            if (vkCreateSampler(ctx.device(), samplerInfo, null, pSampler) != VK_SUCCESS)
                throw new RuntimeException("Failed to create sampler");
            return pSampler.get(0);
        }
    }

    private long createR8Sampler() {
        try (MemoryStack stack = stackPush()) {
            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_NEAREST)
                    .minFilter(VK_FILTER_NEAREST)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .anisotropyEnable(false)
                    .borderColor(VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                    .unnormalizedCoordinates(false)
                    .compareEnable(false)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .minLod(0.0f)
                    .maxLod(0.0f)
                    .mipLodBias(0.0f);

            LongBuffer pSampler = stack.mallocLong(1);
            if (vkCreateSampler(ctx.device(), samplerInfo, null, pSampler) != VK_SUCCESS)
                throw new RuntimeException("Failed to create R8 atlas sampler");
            return pSampler.get(0);
        }
    }

    public static void collectDeferred(VulkanContext ctx) {
        Iterator<DeferredDestroy> it = deferredDestroys.iterator();
        while (it.hasNext()) {
            DeferredDestroy destroy = it.next();
            if (destroy.tick()) {
                destroy.destroy(ctx);
                it.remove();
            }
        }
    }

    public static void flushDeferred(VulkanContext ctx) {
        for (DeferredDestroy destroy : deferredDestroys) {
            destroy.destroy(ctx);
        }
        deferredDestroys.clear();
    }

    private static void deferDestroy(long sampler, long imageView, long image, long imageMemory) {
        if (sampler == VK_NULL_HANDLE && imageView == VK_NULL_HANDLE && image == VK_NULL_HANDLE && imageMemory == VK_NULL_HANDLE) return;
        deferredDestroys.add(new DeferredDestroy(sampler, imageView, image, imageMemory));
    }

    @Override
    public boolean hasAlpha() { return hasAlpha; }
    @Override
    public long imageView() { return imageView; }
    @Override
    public long sampler()   { return sampler; }
    @Override
    public Vector3f averageColor() {
        return new Vector3f(averageColor);
    }
    public int uploadedWidth()  { return uploadedWidth; }
    public int uploadedHeight() { return uploadedHeight; }
    public int originalWidth()  { return originalWidth; }
    public int originalHeight() { return originalHeight; }

    /** Decodes the retained source bytes into RGBA8 pixel data. Returns null if no source data. */
    public byte[] decodePixels() {
        synchronized (streamLock) {
            if (sourceBytes == null || compressed) return null;
            ByteBuffer imageData = MemoryUtil.memAlloc(sourceBytes.length);
            imageData.put(sourceBytes).flip();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer w = stack.mallocInt(1);
                IntBuffer h = stack.mallocInt(1);
                IntBuffer channels = stack.mallocInt(1);
                ByteBuffer pixels = stbi_load_from_memory(imageData, w, h, channels, STBI_rgb_alpha);
                MemoryUtil.memFree(imageData);
                if (pixels == null) return null;
                int width = w.get(0);
                int height = h.get(0);
                byte[] rgba = new byte[width * height * 4];
                pixels.get(rgba);
                stbi_image_free(pixels);
                return rgba;
            }
        }
    }

    @Override
    public void close() {
        destroyHandles(sampler, imageView, image, imageMemory);
        sampler = VK_NULL_HANDLE;
        imageView = VK_NULL_HANDLE;
        image = VK_NULL_HANDLE;
        imageMemory = VK_NULL_HANDLE;
    }

    private void destroyHandles(long sampler, long imageView, long image, long imageMemory) {
        if (sampler != VK_NULL_HANDLE) vkDestroySampler(ctx.device(), sampler, null);
        if (imageView != VK_NULL_HANDLE) vkDestroyImageView(ctx.device(), imageView, null);
        if (image != VK_NULL_HANDLE) vkDestroyImage(ctx.device(), image, null);
        if (imageMemory != VK_NULL_HANDLE) vkFreeMemory(ctx.device(), imageMemory, null);
    }

    private record UploadPixels(ByteBuffer pixels, int width, int height) {}
    private static final class DeferredDestroy {
        private final long sampler, imageView, image, imageMemory;
        private int framesLeft = DEFERRED_DESTROY_FRAMES;
        private DeferredDestroy(long sampler, long imageView, long image, long imageMemory) {
            this.sampler = sampler;
            this.imageView = imageView;
            this.image = image;
            this.imageMemory = imageMemory;
        }
        private boolean tick() {
            return --framesLeft <= 0;
        }
        private void destroy(VulkanContext ctx) {
            if (sampler != VK_NULL_HANDLE) vkDestroySampler(ctx.device(), sampler, null);
            if (imageView != VK_NULL_HANDLE) vkDestroyImageView(ctx.device(), imageView, null);
            if (image != VK_NULL_HANDLE) vkDestroyImage(ctx.device(), image, null);
            if (imageMemory != VK_NULL_HANDLE) vkFreeMemory(ctx.device(), imageMemory, null);
        }
    }
    private record DdsMip(int width, int height, byte[] data) {}
    private record DdsTexture(int width, int height, int format, boolean hasAlpha, List<DdsMip> mips) {}
}
