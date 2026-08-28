package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Minimal forward pipeline for rendering a single actor in isolation into a small
 * offscreen color+depth target, used to bake asset-browser thumbnails. Mirrors
 * ProbeCapturePipeline's shape (own render pass, own framebuffer per target) but
 * with a single 2D color attachment instead of a cubemap, and reuses the existing
 * actor.vert/actor.frag shader pair + DescriptorSets' shared layout rather than a
 * bespoke shader, since thumbnails don't need probe/light-aware shading.
 */
public final class ThumbnailPipeline implements AutoCloseable {
    private final VulkanContext vulkan;
    private final long renderPass;
    private final long pipelineLayout;
    private final long handle;

    public static final int SIZE = 384;
    public static final int COLOR_FORMAT = VK_FORMAT_R8G8B8A8_UNORM;

    public ThumbnailPipeline(VulkanContext vulkan) {
        this.vulkan = vulkan;

        try (MemoryStack stack = stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(2, stack);
            attachments.get(0)
                    .format(COLOR_FORMAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            attachments.get(1)
                    .format(VK_FORMAT_D32_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);

            VkAttachmentReference.Buffer colorRefs = VkAttachmentReference.calloc(1, stack);
            colorRefs.get(0).attachment(0).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            VkAttachmentReference depthRef = VkAttachmentReference.calloc(stack)
                    .attachment(1).layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(colorRefs)
                    .pDepthStencilAttachment(depthRef);

            VkSubpassDependency.Buffer dependencies = VkSubpassDependency.calloc(2, stack);
            dependencies.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT)
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
            dependencies.get(1)
                    .srcSubpass(0).dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            VkRenderPassCreateInfo renderPassInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);

            LongBuffer rpHandle = stack.mallocLong(1);
            if (vkCreateRenderPass(vulkan.device(), renderPassInfo, null, rpHandle) != VK_SUCCESS)
                throw new RuntimeException("Failed to create thumbnail render pass");
            renderPass = rpHandle.get(0);

            try (ShaderManager vert = new ShaderManager(vulkan, "/shaders/actor.vert.spv");
                 ShaderManager frag = new ShaderManager(vulkan, "/shaders/actor.frag.spv")) {

                VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
                shaderStages.get(0).sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO).stage(VK_SHADER_STAGE_VERTEX_BIT).module(vert.handle()).pName(stack.UTF8("main"));
                shaderStages.get(1).sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO).stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(frag.handle()).pName(stack.UTF8("main"));

                VkVertexInputBindingDescription.Buffer bindingDesc = VkVertexInputBindingDescription.calloc(1, stack)
                        .binding(0).stride(11 * Float.BYTES).inputRate(VK_VERTEX_INPUT_RATE_VERTEX);
                VkVertexInputAttributeDescription.Buffer attrDescs = VkVertexInputAttributeDescription.calloc(4, stack);
                attrDescs.get(0).binding(0).location(0).format(VK_FORMAT_R32G32B32_SFLOAT).offset(0);
                attrDescs.get(1).binding(0).location(1).format(VK_FORMAT_R32G32B32_SFLOAT).offset(3 * Float.BYTES);
                attrDescs.get(2).binding(0).location(2).format(VK_FORMAT_R32G32_SFLOAT).offset(6 * Float.BYTES);
                attrDescs.get(3).binding(0).location(3).format(VK_FORMAT_R32G32B32_SFLOAT).offset(8 * Float.BYTES);

                VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO)
                        .pVertexBindingDescriptions(bindingDesc).pVertexAttributeDescriptions(attrDescs);

                VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                        .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);

                VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                        .x(0).y(SIZE).width(SIZE).height(-SIZE).minDepth(0).maxDepth(1);
                VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack).offset(o -> o.x(0).y(0)).extent(e -> e.width(SIZE).height(SIZE));
                VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO).pViewports(viewport).pScissors(scissor);

                VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                        .polygonMode(VK_POLYGON_MODE_FILL).cullMode(VK_CULL_MODE_NONE)
                        .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE).lineWidth(1.0f);

                VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO).rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

                VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                        .depthTestEnable(true).depthWriteEnable(true).depthCompareOp(VK_COMPARE_OP_LESS_OR_EQUAL);

                VkPipelineColorBlendAttachmentState.Buffer colorBlend = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                        .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                        .blendEnable(false);
                VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO).pAttachments(colorBlend);

                // matches DescriptorSets' shared layout (set 0) exactly — same push constant
                // shape as GraphicsPipeline's default actor pipeline: mat4 model (64) + roughness/metallic (8) = 72 bytes
                VkPushConstantRange.Buffer pushRange = VkPushConstantRange.calloc(1, stack)
                        .stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT)
                        .offset(0).size(18 * Float.BYTES);

                VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                        .pSetLayouts(stack.longs(DescriptorSets.sharedLayoutHandle(vulkan)))
                        .pPushConstantRanges(pushRange);
                LongBuffer plHandle = stack.mallocLong(1);
                if (vkCreatePipelineLayout(vulkan.device(), layoutInfo, null, plHandle) != VK_SUCCESS)
                    throw new RuntimeException("Failed to create thumbnail pipeline layout");
                pipelineLayout = plHandle.get(0);

                VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                        .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                        .pStages(shaderStages).pVertexInputState(vertexInput).pInputAssemblyState(inputAssembly)
                        .pViewportState(viewportState).pRasterizationState(rasterizer).pMultisampleState(multisampling)
                        .pDepthStencilState(depthStencil).pColorBlendState(colorBlending)
                        .layout(pipelineLayout).renderPass(renderPass).subpass(0)
                        .basePipelineHandle(VK_NULL_HANDLE).basePipelineIndex(-1);

                LongBuffer pHandle = stack.mallocLong(1);
                if (vkCreateGraphicsPipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pHandle) != VK_SUCCESS)
                    throw new RuntimeException("Failed to create thumbnail pipeline");
                handle = pHandle.get(0);
            }
        }
    }

    public long renderPass() { return renderPass; }
    public long handle() { return handle; }
    public long pipelineLayout() { return pipelineLayout; }

    @Override
    public void close() {
        vkDestroyPipeline(vulkan.device(), handle, null);
        vkDestroyPipelineLayout(vulkan.device(), pipelineLayout, null);
        vkDestroyRenderPass(vulkan.device(), renderPass, null);
    }
}