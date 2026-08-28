package cryotheatre.vulkan;

import cryotheatre.core.Loader;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.VK_STRUCTURE_TYPE_RENDER_PASS_MULTIVIEW_CREATE_INFO;

public class EnvironmentCubemap implements AutoCloseable {
    private static final int FACE_SIZE = 2048;
    private static final int FORMAT = VK_FORMAT_R32G32B32A32_SFLOAT;
    private static final int MIP_LEVELS = mipLevelsFor(FACE_SIZE);

    private final VulkanContext ctx;
    private long image;
    private long imageMemory;
    private long imageView; // VK_IMAGE_VIEW_TYPE_CUBE, 6 layers
    private long renderTargetView;
    private long sampler;

    private long conversionRenderPass;
    private long conversionPipeline;
    private long conversionPipelineLayout;
    private long conversionDescriptorPool;
    private long conversionDescriptorSetLayout;
    private long conversionDescriptorSet;
    private long conversionFramebuffer;
    private long viewMatrixBuffer;
    private long viewMatrixBufferMemory;

    public EnvironmentCubemap(VulkanContext ctx) {
        this.ctx = ctx;
        createCubeImage();
        createCubeImageView();
        createRenderTargetView();
        createSampler();
    }

    private static int mipLevelsFor(int size) {
        return (int) Math.floor(Math.log(size) / Math.log(2)) + 1;
    }

    public void loadAndConvert(String hdrPath) {
        int[] w = new int[1];
        int[] h = new int[1];
        float[] pixels = Loader.loadHdrPixels(hdrPath, w, h);

        try (EquirectSource source = new EquirectSource(ctx, pixels, w[0], h[0])) {
            createViewMatrixBuffer();
            createConversionRenderPass();
            createConversionFramebuffer();
            createConversionDescriptorSetLayout();
            createConversionDescriptorPool();
            createConversionDescriptorSet(source);
            createConversionPipeline();

            transitionToColorAttachment();
            runConversionDrawCall();
            generateMipmaps();
            cleanupConversionResources();
        }
    }

    /**
     * Fills every face and mip of the cubemap with opaque black without loading an HDRI.
     * Used when image-based lighting is disabled so the cubemap carries no uninitialized
     * VRAM garbage that would otherwise leak as bogus ambient light.
     */
    public void clearToBlack() {
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();

            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image)
                    .srcAccessMask(0)
                    .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
            barrier.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(MIP_LEVELS)
                    .baseArrayLayer(0).layerCount(6));
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    0, null, null, barrier);

            VkClearColorValue clearColor = VkClearColorValue.calloc(stack).float32(stack.floats(0f, 0f, 0f, 1f));
            VkImageSubresourceRange.Buffer range = VkImageSubresourceRange.calloc(1, stack)
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(MIP_LEVELS)
                    .baseArrayLayer(0).layerCount(6);
            vkCmdClearColorImage(cmd, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, clearColor, range);

            VkImageMemoryBarrier.Buffer finalBarrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image)
                    .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            finalBarrier.subresourceRange(r -> r
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(MIP_LEVELS)
                    .baseArrayLayer(0).layerCount(6));
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, null, null, finalBarrier);

            ctx.endSingleTimeCommands(cmd);
        }
    }

    private void transitionToColorAttachment() {
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .newLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image)
                    .srcAccessMask(0)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);
            barrier.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(6);

            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
                    0, null, null, barrier);
            ctx.endSingleTimeCommands(cmd);
        }
    }

    private void generateMipmaps() {
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();

            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image);

            int mipWidth = FACE_SIZE, mipHeight = FACE_SIZE;

            // mip 0: SHADER_READ_ONLY_OPTIMAL (from render pass finalLayout) -> TRANSFER_SRC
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

            for (int i = 1; i < MIP_LEVELS; i++) {
                final int dstMip = i;
                final int srcMip = i - 1;
                int dstWidth = Math.max(1, mipWidth / 2);
                int dstHeight = Math.max(1, mipHeight / 2);

                // dst mip: UNDEFINED -> TRANSFER_DST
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
                        image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        blit, VK_FILTER_LINEAR);

                // this mip becomes the src for the next iteration: TRANSFER_DST -> TRANSFER_SRC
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

            // all mips now TRANSFER_SRC_OPTIMAL -> SHADER_READ_ONLY_OPTIMAL, whole chain at once
            barrier.subresourceRange(r -> r
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseArrayLayer(0).layerCount(6)
                            .baseMipLevel(0).levelCount(MIP_LEVELS))
                    .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcAccessMask(VK_ACCESS_TRANSFER_READ_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, null, null, barrier);

            ctx.endSingleTimeCommands(cmd);
        }
    }

    private void createViewMatrixBuffer() {
        Matrix4f[] views = cubeFaceViews();
        try (MemoryStack stack = stackPush()) {
            long bufferSize = 6L * 16 * Float.BYTES; // 6 mat4s

            VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(bufferSize)
                    .usage(VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);

            LongBuffer pBuffer = stack.mallocLong(1);
            vkCreateBuffer(ctx.device(), bufferInfo, null, pBuffer);
            viewMatrixBuffer = pBuffer.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetBufferMemoryRequirements(ctx.device(), viewMatrixBuffer, memReqs);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT));

            LongBuffer pMemory = stack.mallocLong(1);
            vkAllocateMemory(ctx.device(), allocInfo, null, pMemory);
            viewMatrixBufferMemory = pMemory.get(0);
            vkBindBufferMemory(ctx.device(), viewMatrixBuffer, viewMatrixBufferMemory, 0);

            PointerBuffer data = stack.mallocPointer(1);
            vkMapMemory(ctx.device(), viewMatrixBufferMemory, 0, bufferSize, 0, data);
            ByteBuffer mapped = data.getByteBuffer(0, (int) bufferSize);
            for (int i = 0; i < 6; i++) {
                // invert each view matrix since the shader reconstructs world dir from inverse
                Matrix4f inv = new Matrix4f(views[i]).invert();
                inv.get(i * 16 * Float.BYTES, mapped);
            }
            vkUnmapMemory(ctx.device(), viewMatrixBufferMemory);
        }
    }

    private void createConversionRenderPass() {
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

            VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(0).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(colorRef);

            IntBuffer viewMasks = stack.ints(0b111111);
            IntBuffer correlationMasks = stack.ints(0b111111);

            VkRenderPassMultiviewCreateInfo multiviewInfo = VkRenderPassMultiviewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_MULTIVIEW_CREATE_INFO)
                    .pViewMasks(viewMasks)
                    .pCorrelationMasks(correlationMasks);

            VkRenderPassCreateInfo renderPassInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pNext(multiviewInfo)
                    .pAttachments(attachments)
                    .pSubpasses(subpass);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateRenderPass(ctx.device(), renderPassInfo, null, handleBuf) != VK_SUCCESS)
                throw new RuntimeException("Failed to create conversion render pass");
            conversionRenderPass = handleBuf.get(0);
        }
    }

    private void createConversionFramebuffer() {
        try (MemoryStack stack = stackPush()) {
            VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                    .renderPass(conversionRenderPass)
                    .pAttachments(stack.longs(renderTargetView))
                    .width(FACE_SIZE)
                    .height(FACE_SIZE)
                    .layers(1);

            LongBuffer fbHandle = stack.mallocLong(1);
            if (vkCreateFramebuffer(ctx.device(), fbInfo, null, fbHandle) != VK_SUCCESS)
                throw new RuntimeException("Failed to create conversion framebuffer");
            conversionFramebuffer = fbHandle.get(0);
        }
    }

    private void createConversionDescriptorSetLayout() {
        try (MemoryStack stack = stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(2, stack);
            bindings.get(0)
                    .binding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT);
            bindings.get(1)
                    .binding(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);

            VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                    .pBindings(bindings);

            LongBuffer handleBuf = stack.mallocLong(1);
            vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf);
            conversionDescriptorSetLayout = handleBuf.get(0);
        }
    }

    private void createConversionDescriptorPool() {
        try (MemoryStack stack = stackPush()) {
            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(1);
            poolSizes.get(1).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1);

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .pPoolSizes(poolSizes)
                    .maxSets(1);

            LongBuffer handleBuf = stack.mallocLong(1);
            vkCreateDescriptorPool(ctx.device(), poolInfo, null, handleBuf);
            conversionDescriptorPool = handleBuf.get(0);
        }
    }

    private void createConversionDescriptorSet(EquirectSource source) {
        try (MemoryStack stack = stackPush()) {
            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(conversionDescriptorPool)
                    .pSetLayouts(stack.longs(conversionDescriptorSetLayout));

            LongBuffer handleBuf = stack.mallocLong(1);
            vkAllocateDescriptorSets(ctx.device(), allocInfo, handleBuf);
            conversionDescriptorSet = handleBuf.get(0);

            VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(viewMatrixBuffer).offset(0).range(6L * 16 * Float.BYTES);

            VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageView(source.imageView())
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .sampler(source.sampler());

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(2, stack);
            writes.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(conversionDescriptorSet).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1).pBufferInfo(bufferInfo);
            writes.get(1)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(conversionDescriptorSet).dstBinding(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).pImageInfo(imageInfo);

            vkUpdateDescriptorSets(ctx.device(), writes, null);
        }
    }

    private void createConversionPipeline() {
        try (MemoryStack stack = stackPush()) {
            ShaderManager vertShader = new ShaderManager(ctx, "/shaders/equirect_to_cube.vert.spv");
            ShaderManager fragShader = new ShaderManager(ctx, "/shaders/equirect_to_cube.frag.spv");

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vertShader.handle())
                    .pName(stack.UTF8("main"));
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(fragShader.handle())
                    .pName(stack.UTF8("main"));

            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                    .x(0).y(0).width(FACE_SIZE).height(FACE_SIZE).minDepth(0).maxDepth(1);
            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
            scissor.get(0).offset(o -> o.x(0).y(0)).extent(e -> e.width(FACE_SIZE).height(FACE_SIZE));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .pViewports(viewport).pScissors(scissor)
                    .viewportCount(1).scissorCount(1);

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    .cullMode(VK_CULL_MODE_NONE)
                    .frontFace(VK_FRONT_FACE_CLOCKWISE)
                    .lineWidth(1.0f);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            VkPipelineColorBlendAttachmentState.Buffer colorBlendAttachment =
                    VkPipelineColorBlendAttachmentState.calloc(1, stack)
                            .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                    | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                            .blendEnable(false);

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .pAttachments(colorBlendAttachment);

            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pSetLayouts(stack.longs(conversionDescriptorSetLayout));

            LongBuffer layoutHandle = stack.mallocLong(1);
            vkCreatePipelineLayout(ctx.device(), pipelineLayoutInfo, null, layoutHandle);
            conversionPipelineLayout = layoutHandle.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack);
            pipelineInfo.get(0)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(shaderStages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pRasterizationState(rasterizer)
                    .pMultisampleState(multisampling)
                    .pColorBlendState(colorBlending)
                    .layout(conversionPipelineLayout)
                    .renderPass(conversionRenderPass)
                    .subpass(0);

            LongBuffer pipelineHandle = stack.mallocLong(1);
            if (vkCreateGraphicsPipelines(ctx.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineHandle) != VK_SUCCESS)
                throw new RuntimeException("Failed to create conversion pipeline");
            conversionPipeline = pipelineHandle.get(0);

            vertShader.close();
            fragShader.close();
        }
    }

    private void runConversionDrawCall() {
        try (MemoryStack stack = stackPush()) {
            VkCommandBuffer cmd = ctx.beginSingleTimeCommands();
            System.out.println("Conversion: command buffer began");

            VkClearValue.Buffer clearValues = VkClearValue.calloc(1, stack);
            clearValues.get(0).color(c -> c.float32(stack.floats(0, 0, 0, 1)));

            VkRenderPassBeginInfo renderPassInfo = VkRenderPassBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                    .renderPass(conversionRenderPass)
                    .framebuffer(conversionFramebuffer)
                    .pClearValues(clearValues);
            renderPassInfo.renderArea().offset(o -> o.x(0).y(0)).extent(e -> e.width(FACE_SIZE).height(FACE_SIZE));

            vkCmdBeginRenderPass(cmd, renderPassInfo, VK_SUBPASS_CONTENTS_INLINE);
            System.out.println("Render pass began, pipeline handle=" + conversionPipeline);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, conversionPipeline);
            System.out.println("Pipeline bound");
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, conversionPipelineLayout,
                    0, stack.longs(conversionDescriptorSet), null);
            System.out.println("Descriptor set bound: " + conversionDescriptorSet);
            vkCmdDraw(cmd, 3, 1, 0, 0);
            System.out.println("Draw called");
            vkCmdEndRenderPass(cmd);
            System.out.println("Render pass ended");

            ctx.endSingleTimeCommands(cmd);
            System.out.println("Conversion: command submitted and waited");
        }
        System.out.println("Cubemap conversion complete.");
    }

    private void cleanupConversionResources() {
        vkDestroyPipeline(ctx.device(), conversionPipeline, null);
        vkDestroyPipelineLayout(ctx.device(), conversionPipelineLayout, null);
        vkDestroyFramebuffer(ctx.device(), conversionFramebuffer, null);
        vkDestroyRenderPass(ctx.device(), conversionRenderPass, null);
        vkDestroyDescriptorPool(ctx.device(), conversionDescriptorPool, null);
        vkDestroyDescriptorSetLayout(ctx.device(), conversionDescriptorSetLayout, null);
        vkDestroyBuffer(ctx.device(), viewMatrixBuffer, null);
        vkFreeMemory(ctx.device(), viewMatrixBufferMemory, null);
    }

    private static Matrix4f[] cubeFaceViews() {
        Vector3f[] targets = {
                new Vector3f( -1, 0, 0), new Vector3f(1, 0, 0),
                new Vector3f( 0,-1, 0), new Vector3f( 0, 1, 0),
                new Vector3f( 0, 0, 1), new Vector3f( 0, 0,-1)
        };
        Vector3f[] ups = {
                new Vector3f(0, 1,0), // +X  (was 0,-1,0)
                new Vector3f(0, 1,0), // -X  (was 0,-1,0)
                new Vector3f(0, 0, 1), // +Y  (unchanged)
                new Vector3f(0, 0,-1), // -Y  (unchanged)
                new Vector3f(0, 1,0), // +Z  (was 0,-1,0)
                new Vector3f(0, 1,0)  // -Z  (was 0,-1,0)
        };
        Matrix4f[] views = new Matrix4f[6];
        for (int i = 0; i < 6; i++) {
            views[i] = new Matrix4f().lookAt(new Vector3f(0,0,0), targets[i], ups[i]);
        }
        return views;
    }

    private void createCubeImage() {
        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .flags(VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(FORMAT)
                    .mipLevels(MIP_LEVELS)
                    .arrayLayers(6)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT
                            | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(FACE_SIZE).height(FACE_SIZE).depth(1);

            LongBuffer pImage = stack.mallocLong(1);
            if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
                throw new RuntimeException("Failed to create cubemap image");
            image = pImage.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetImageMemoryRequirements(ctx.device(), image, memReqs);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

            LongBuffer pMemory = stack.mallocLong(1);
            if (vkAllocateMemory(ctx.device(), allocInfo, null, pMemory) != VK_SUCCESS)
                throw new RuntimeException("Failed to allocate cubemap memory");
            imageMemory = pMemory.get(0);

            vkBindImageMemory(ctx.device(), image, imageMemory, 0);
        }
    }

    private void createCubeImageView() {
        try (MemoryStack stack = stackPush()) {
            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(image)
                    .viewType(VK_IMAGE_VIEW_TYPE_CUBE)
                    .format(FORMAT);
            viewInfo.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(MIP_LEVELS)
                    .baseArrayLayer(0).layerCount(6);

            LongBuffer pView = stack.mallocLong(1);
            if (vkCreateImageView(ctx.device(), viewInfo, null, pView) != VK_SUCCESS)
                throw new RuntimeException("Failed to create cubemap image view");
            imageView = pView.get(0);
        }
    }

    private void createSampler() {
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
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                    .minLod(0).maxLod(MIP_LEVELS).mipLodBias(0);

            LongBuffer pSampler = stack.mallocLong(1);
            if (vkCreateSampler(ctx.device(), samplerInfo, null, pSampler) != VK_SUCCESS)
                throw new RuntimeException("Failed to create cubemap sampler");
            sampler = pSampler.get(0);
        }
    }

    private void createRenderTargetView() {
        try (MemoryStack stack = stackPush()) {
            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(image)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D_ARRAY) // not CUBE
                    .format(FORMAT);
            viewInfo.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(6);

            LongBuffer pView = stack.mallocLong(1);
            vkCreateImageView(ctx.device(), viewInfo, null, pView);
            renderTargetView = pView.get(0);
        }
    }

    public long imageView() { return imageView; }
    public long sampler() { return sampler; }
    public long image() { return image; }
    public long renderTargetView() { return renderTargetView; }
    public static int faceSize() { return FACE_SIZE; }
    public static int format() { return FORMAT; }

    @Override
    public void close() {
        vkDestroySampler(ctx.device(), sampler, null);
        vkDestroyImageView(ctx.device(), imageView, null);
        vkDestroyImage(ctx.device(), image, null);
        vkFreeMemory(ctx.device(), imageMemory, null);
    }

    public static class EquirectSource implements AutoCloseable {
        private final VulkanContext ctx;
        private long image, imageMemory, imageView, sampler;

        public EquirectSource(VulkanContext ctx, float[] pixels, int width, int height) {
            this.ctx = ctx;
            try (MemoryStack stack = stackPush()) {
                long imageSize = (long) pixels.length * Float.BYTES;

                ByteBuffer pixelBuffer = memAlloc((int) imageSize);
                FloatBuffer floatView = pixelBuffer.asFloatBuffer();
                floatView.put(pixels);

                Buffer staging = new Buffer(ctx, imageSize,
                        VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                        VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
                staging.uploadRaw(pixelBuffer);
                memFree(pixelBuffer);

                createImage(width, height, stack);
                transitionImageLayout(VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
                copyBufferToImage(staging.handle(), width, height);
                transitionImageLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

                staging.close();
                imageView = createImageView();
                sampler = createSampler();
            }
        }

        private void createImage(int width, int height, MemoryStack stack) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(VK_FORMAT_R32G32B32A32_SFLOAT)
                    .mipLevels(1).arrayLayers(1)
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
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

            LongBuffer pMemory = stack.mallocLong(1);
            vkAllocateMemory(ctx.device(), allocInfo, null, pMemory);
            imageMemory = pMemory.get(0);
            vkBindImageMemory(ctx.device(), image, imageMemory, 0);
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
                if (oldLayout == VK_IMAGE_LAYOUT_UNDEFINED && newLayout == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL) {
                    barrier.srcAccessMask(0).dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
                    srcStage = VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT;
                    dstStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
                } else if (oldLayout == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL && newLayout == VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
                    barrier.srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
                    srcStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
                    dstStage = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
                } else {
                    throw new RuntimeException("Unsupported layout transition");
                }

                vkCmdPipelineBarrier(cmd, srcStage, dstStage, 0, null, null, barrier);
                ctx.endSingleTimeCommands(cmd);
            }
        }

        private void copyBufferToImage(long buffer, int width, int height) {
            try (MemoryStack stack = stackPush()) {
                VkCommandBuffer cmd = ctx.beginSingleTimeCommands();

                VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack)
                        .bufferOffset(0).bufferRowLength(0).bufferImageHeight(0);
                region.imageSubresource()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .mipLevel(0).baseArrayLayer(0).layerCount(1);
                region.imageOffset().set(0, 0, 0);
                region.imageExtent().set(width, height, 1);

                vkCmdCopyBufferToImage(cmd, buffer, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
                ctx.endSingleTimeCommands(cmd);
            }
        }

        private long createImageView() {
            try (MemoryStack stack = stackPush()) {
                VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(image).viewType(VK_IMAGE_VIEW_TYPE_2D)
                        .format(VK_FORMAT_R32G32B32A32_SFLOAT);
                viewInfo.subresourceRange()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
                LongBuffer pView = stack.mallocLong(1);
                vkCreateImageView(ctx.device(), viewInfo, null, pView);
                return pView.get(0);
            }
        }

        private long createSampler() {
            try (MemoryStack stack = stackPush()) {
                VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                        .magFilter(VK_FILTER_LINEAR)
                        .minFilter(VK_FILTER_LINEAR)
                        .addressModeU(VK_SAMPLER_ADDRESS_MODE_REPEAT)      // equirect wraps horizontally
                        .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE) // poles shouldn't wrap
                        .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .anisotropyEnable(false)
                        .borderColor(VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                        .unnormalizedCoordinates(false)
                        .compareEnable(false)
                        .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                        .minLod(0).maxLod(0).mipLodBias(0);

                LongBuffer pSampler = stack.mallocLong(1);
                if (vkCreateSampler(ctx.device(), samplerInfo, null, pSampler) != VK_SUCCESS)
                    throw new RuntimeException("Failed to create equirect sampler");
                return pSampler.get(0);
            }
        }

        public long imageView() { return imageView; }
        public long sampler() { return sampler; }

        @Override
        public void close() {
            vkDestroySampler(ctx.device(), sampler, null);
            vkDestroyImageView(ctx.device(), imageView, null);
            vkDestroyImage(ctx.device(), image, null);
            vkFreeMemory(ctx.device(), imageMemory, null);
        }
    }

    public static class IrradianceMap implements AutoCloseable {
        private static final int FACE_SIZE = 64; // irradiance is low-frequency, doesn't need resolution
        private static final int FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;
        private final VulkanContext ctx;
        private long image, imageMemory, imageView, sampler;

        public IrradianceMap(VulkanContext ctx) {
            this.ctx = ctx;
            createImage();
            createImageView();
            createSampler();
            transitionToGeneral();
        }

        private void transitionToGeneral() {
            try (MemoryStack stack = stackPush()) {
                VkCommandBuffer cmd = ctx.beginSingleTimeCommands();

                VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                        .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                        .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                        .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .image(image)
                        .srcAccessMask(0)
                        .dstAccessMask(VK_ACCESS_SHADER_WRITE_BIT);
                barrier.subresourceRange()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(0).layerCount(6);

                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        0, null, null, barrier);

                ctx.endSingleTimeCommands(cmd);
            }
        }

        private void createImage() {
            try (MemoryStack stack = stackPush()) {
                VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                        .flags(VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT)
                        .imageType(VK_IMAGE_TYPE_2D)
                        .format(FORMAT)
                        .mipLevels(1)
                        .arrayLayers(6)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .tiling(VK_IMAGE_TILING_OPTIMAL)
                        .usage(VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT) // STORAGE, not COLOR_ATTACHMENT — compute writes via storage image
                        .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
                imageInfo.extent().width(FACE_SIZE).height(FACE_SIZE).depth(1);

                LongBuffer pImage = stack.mallocLong(1);
                if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
                    throw new RuntimeException("Failed to create irradiance image");
                image = pImage.get(0);

                VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
                vkGetImageMemoryRequirements(ctx.device(), image, memReqs);

                VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                        .allocationSize(memReqs.size())
                        .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

                LongBuffer pMemory = stack.mallocLong(1);
                vkAllocateMemory(ctx.device(), allocInfo, null, pMemory);
                imageMemory = pMemory.get(0);
                vkBindImageMemory(ctx.device(), image, imageMemory, 0);
            }
        }

        private void createImageView() {
            try (MemoryStack stack = stackPush()) {
                VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(image).viewType(VK_IMAGE_VIEW_TYPE_CUBE).format(FORMAT);
                viewInfo.subresourceRange()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(6);
                LongBuffer pView = stack.mallocLong(1);
                vkCreateImageView(ctx.device(), viewInfo, null, pView);
                imageView = pView.get(0);
            }
        }

        private void createSampler() {
            try (MemoryStack stack = stackPush()) {
                VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                        .magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                        .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .borderColor(VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                        .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                        .minLod(0).maxLod(0).mipLodBias(0);
                LongBuffer pSampler = stack.mallocLong(1);
                vkCreateSampler(ctx.device(), samplerInfo, null, pSampler);
                sampler = pSampler.get(0);
            }
        }

        public long imageView() { return imageView; }
        public long sampler() { return sampler; }
        public long image() { return image; }
        public static int faceSize() { return FACE_SIZE; }

        @Override
        public void close() {
            vkDestroySampler(ctx.device(), sampler, null);
            vkDestroyImageView(ctx.device(), imageView, null);
            vkDestroyImage(ctx.device(), image, null);
            vkFreeMemory(ctx.device(), imageMemory, null);
        }
    }
    public static class PrefilteredEnvMap implements AutoCloseable {
        private static final int FACE_SIZE = 128;
        private static final int FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;
        private static final int MIP_LEVELS = 5; // roughness 0.0 -> 1.0 across 5 mips (0,0.25,0.5,0.75,1.0)

        private final VulkanContext ctx;
        private long image, imageMemory, imageView, sampler;
        private long[] mipViews = new long[MIP_LEVELS]; // per-mip views, needed for storage-image writes during convolution

        public PrefilteredEnvMap(VulkanContext ctx) {
            this.ctx = ctx;
            createImage();
            createFullImageView();
            createMipViews();
            createSampler();
            transitionToGeneral();
        }

        private void transitionToGeneral() {
            try (MemoryStack stack = stackPush()) {
                VkCommandBuffer cmd = ctx.beginSingleTimeCommands();
                VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                        .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                        .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                        .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .image(image)
                        .srcAccessMask(0)
                        .dstAccessMask(VK_ACCESS_SHADER_WRITE_BIT);
                barrier.subresourceRange(r -> r
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(MIP_LEVELS)
                        .baseArrayLayer(0).layerCount(6));

                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        0, null, null, barrier);
                ctx.endSingleTimeCommands(cmd);
            }
        }

        private void createImage() {
            try (MemoryStack stack = stackPush()) {
                VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                        .flags(VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT)
                        .imageType(VK_IMAGE_TYPE_2D)
                        .format(FORMAT)
                        .mipLevels(MIP_LEVELS)
                        .arrayLayers(6)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .tiling(VK_IMAGE_TILING_OPTIMAL)
                        .usage(VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT)
                        .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
                imageInfo.extent().width(FACE_SIZE).height(FACE_SIZE).depth(1);

                LongBuffer pImage = stack.mallocLong(1);
                if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
                    throw new RuntimeException("Failed to create prefiltered env image");
                image = pImage.get(0);

                VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
                vkGetImageMemoryRequirements(ctx.device(), image, memReqs);

                VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                        .allocationSize(memReqs.size())
                        .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

                LongBuffer pMemory = stack.mallocLong(1);
                vkAllocateMemory(ctx.device(), allocInfo, null, pMemory);
                imageMemory = pMemory.get(0);
                vkBindImageMemory(ctx.device(), image, imageMemory, 0);
            }
        }

        // full view: all mips, used for SAMPLING (samplerCube in lighting.frag)
        private void createFullImageView() {
            try (MemoryStack stack = stackPush()) {
                VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(image).viewType(VK_IMAGE_VIEW_TYPE_CUBE).format(FORMAT);
                viewInfo.subresourceRange(r -> r
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(MIP_LEVELS)
                        .baseArrayLayer(0).layerCount(6));
                LongBuffer pView = stack.mallocLong(1);
                vkCreateImageView(ctx.device(), viewInfo, null, pView);
                imageView = pView.get(0);
            }
        }

        // per-mip views: each covers ONE mip level, all 6 layers, needed because the convolution
        // compute shader writes each roughness level as a separate storage-image dispatch
        private void createMipViews() {
            try (MemoryStack stack = stackPush()) {
                for (int mip = 0; mip < MIP_LEVELS; mip++) {
                    final int m = mip;
                    VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                            .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                            .image(image).viewType(VK_IMAGE_VIEW_TYPE_CUBE).format(FORMAT);
                    viewInfo.subresourceRange(r -> r
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseMipLevel(m).levelCount(1)
                            .baseArrayLayer(0).layerCount(6));
                    LongBuffer pView = stack.mallocLong(1);
                    vkCreateImageView(ctx.device(), viewInfo, null, pView);
                    mipViews[mip] = pView.get(0);
                }
            }
        }

        private void createSampler() {
            try (MemoryStack stack = stackPush()) {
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
                sampler = pSampler.get(0);
            }
        }

        public long imageView() { return imageView; }
        public long mipView(int mip) { return mipViews[mip]; }
        public long sampler() { return sampler; }
        public long image() { return image; }
        public static int faceSize() { return FACE_SIZE; }
        public static int mipLevels() { return MIP_LEVELS; }

        @Override
        public void close() {
            vkDestroySampler(ctx.device(), sampler, null);
            for (long v : mipViews) vkDestroyImageView(ctx.device(), v, null);
            vkDestroyImageView(ctx.device(), imageView, null);
            vkDestroyImage(ctx.device(), image, null);
            vkFreeMemory(ctx.device(), imageMemory, null);
        }
    }

    public static final class BrdfLutMap implements AutoCloseable {
        private static final int SIZE = 256;
        private static final int FORMAT = VK_FORMAT_R16G16_SFLOAT;

        private final VulkanContext ctx;
        private long image, imageMemory, imageView, sampler;

        public BrdfLutMap(VulkanContext ctx) {
            this.ctx = ctx;
            createImage();
            createImageView();
            createSampler();
            transitionToGeneral();
        }

        private void transitionToGeneral() {
            try (MemoryStack stack = stackPush()) {
                VkCommandBuffer cmd = ctx.beginSingleTimeCommands();
                VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                        .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                        .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                        .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .image(image)
                        .srcAccessMask(0)
                        .dstAccessMask(VK_ACCESS_SHADER_WRITE_BIT);
                barrier.subresourceRange(r -> r
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(0).layerCount(1));

                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        0, null, null, barrier);
                ctx.endSingleTimeCommands(cmd);
            }
        }

        private void createImage() {
            try (MemoryStack stack = stackPush()) {
                VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                        .imageType(VK_IMAGE_TYPE_2D)
                        .format(FORMAT)
                        .mipLevels(1)
                        .arrayLayers(1)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .tiling(VK_IMAGE_TILING_OPTIMAL)
                        .usage(VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT)
                        .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
                imageInfo.extent().width(SIZE).height(SIZE).depth(1);

                LongBuffer pImage = stack.mallocLong(1);
                if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
                    throw new RuntimeException("Failed to create BRDF LUT image");
                image = pImage.get(0);

                VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
                vkGetImageMemoryRequirements(ctx.device(), image, memReqs);

                VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                        .allocationSize(memReqs.size())
                        .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

                LongBuffer pMemory = stack.mallocLong(1);
                vkAllocateMemory(ctx.device(), allocInfo, null, pMemory);
                imageMemory = pMemory.get(0);
                vkBindImageMemory(ctx.device(), image, imageMemory, 0);
            }
        }

        private void createImageView() {
            try (MemoryStack stack = stackPush()) {
                VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(image).viewType(VK_IMAGE_VIEW_TYPE_2D).format(FORMAT);
                viewInfo.subresourceRange(r -> r
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(0).layerCount(1));
                LongBuffer pView = stack.mallocLong(1);
                vkCreateImageView(ctx.device(), viewInfo, null, pView);
                imageView = pView.get(0);
            }
        }

        private void createSampler() {
            try (MemoryStack stack = stackPush()) {
                VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                        .magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                        .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                        .borderColor(VK_BORDER_COLOR_INT_OPAQUE_BLACK)
                        .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                        .minLod(0).maxLod(0).mipLodBias(0);
                LongBuffer pSampler = stack.mallocLong(1);
                vkCreateSampler(ctx.device(), samplerInfo, null, pSampler);
                sampler = pSampler.get(0);
            }
        }

        public long imageView() { return imageView; }
        public long sampler() { return sampler; }
        public static int size() { return SIZE; }
        public long image() {return image; }

        @Override
        public void close() {
            vkDestroySampler(ctx.device(), sampler, null);
            vkDestroyImageView(ctx.device(), imageView, null);
            vkDestroyImage(ctx.device(), image, null);
            vkFreeMemory(ctx.device(), imageMemory, null);
        }
    }
}