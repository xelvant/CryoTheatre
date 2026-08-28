package cryotheatre.vulkan;

import org.joml.Vector3f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import org.joml.Matrix4f;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class GraphicsPipeline implements AutoCloseable {
    private final VulkanContext vulkan;
    private final long pipelineLayout;
    private final long handle;

    public GraphicsPipeline(VulkanContext vulkan) {
        this(vulkan, VK_CULL_MODE_NONE, true, VK_COMPARE_OP_LESS_OR_EQUAL,
                VK_POLYGON_MODE_FILL, false,
                "actor.vert", "actor_id.frag", false,
                VulkanContext.renderPassHandle(), 0, 4, 19);
    }
    public static GraphicsPipeline momentGeneration(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan,
                VK_CULL_MODE_NONE,          // no culling — transparent geometry visible from both sides
                false,                       // no depth write
                VK_COMPARE_OP_LESS_OR_EQUAL,
                VK_POLYGON_MODE_FILL,
                true,                        // alpha blend enabled
                 "moment_gen.vert",
                 "moment_gen.frag",
                 false,
                 VulkanContext.transparentRenderPassHandle(),
                 0,                           // subpass 0
                 7,                           // 6 color attachments (4 moments + reveal + colorAccum)
                 19);                         // mat4 + roughness + metallic
    }
    public static GraphicsPipeline momentResolve(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan,
                VK_CULL_MODE_NONE,
                false,
                VK_COMPARE_OP_ALWAYS,
                VK_POLYGON_MODE_FILL,
                true,
                 "moment_resolve.vert",
                 "moment_resolve.frag",
                 true,
                 VulkanContext.transparentRenderPassHandle(),
                 1,                           // subpass 1
                 1,                           // 1 color attachment (swapchain)
                 18);
    }
    public static GraphicsPipeline toneMap(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan, "tonemap.vert", "tonemap.frag",
                VulkanContext.toneMapRenderPassHandle(), ToneMapDescriptorSet.sharedLayoutHandle(vulkan),
                36, 1); // PostComposite: vec2 screenSize + ao/bloom/motion blur params + debug
    }

    /** Tone map straight onto the swapchain — used when FXAA is disabled (no intermediate LDR buffer). */
    public static GraphicsPipeline toneMapDirect(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan, "tonemap.vert", "tonemap.frag",
                VulkanContext.toneMapDirectRenderPassHandle(), ToneMapDescriptorSet.sharedLayoutHandle(vulkan),
                36, 1);
    }

    /**
     * Vertex-based velocity pipeline: renders opaque meshes with velocity.vert / velocity.frag
     * to generate per-vertex screen-space motion vectors. Push constants: mat4 model + mat4 prevModel = 128 bytes.
     * Uses its own descriptor set (velocity camera UBO) and its own render pass (velocityImage + velocityDepth).
     */
    public static GraphicsPipeline velocity(VulkanContext vulkan) {
        try (MemoryStack stack = stackPush();
             ShaderManager vert = new ShaderManager(vulkan, "/shaders/velocity.vert.spv");
             ShaderManager frag = new ShaderManager(vulkan, "/shaders/velocity.frag.spv")) {

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vert.handle())
                    .pName(stack.UTF8("main"));
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(frag.handle())
                    .pName(stack.UTF8("main"));

            VkVertexInputBindingDescription.Buffer bindingDesc = VkVertexInputBindingDescription.calloc(1, stack)
                    .binding(0)
                    .stride(11 * Float.BYTES)
                    .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);

            VkVertexInputAttributeDescription.Buffer attrDescs = VkVertexInputAttributeDescription.calloc(4, stack);
            attrDescs.get(0).binding(0).location(0).format(VK_FORMAT_R32G32B32_SFLOAT).offset(0);
            attrDescs.get(1).binding(0).location(1).format(VK_FORMAT_R32G32B32_SFLOAT).offset(3 * Float.BYTES);
            attrDescs.get(2).binding(0).location(2).format(VK_FORMAT_R32G32_SFLOAT).offset(6 * Float.BYTES);
            attrDescs.get(3).binding(0).location(3).format(VK_FORMAT_R32G32B32_SFLOAT).offset(8 * Float.BYTES);

            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO)
                    .pVertexBindingDescriptions(bindingDesc)
                    .pVertexAttributeDescriptions(attrDescs);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                    .primitiveRestartEnable(false);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                    .x(0).y(0)
                    .width(vulkan.swapchainExtentWidth())
                    .height(vulkan.swapchainExtentHeight())
                    .minDepth(0.0f).maxDepth(1.0f);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .pViewports(viewport)
                    .pScissors(scissor);

            VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .depthClampEnable(false)
                    .rasterizerDiscardEnable(false)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    .lineWidth(1.0f)
                    .cullMode(VK_CULL_MODE_NONE)
                    .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                    .depthBiasEnable(false);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .sampleShadingEnable(false)
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                    .depthTestEnable(true)
                    .depthWriteEnable(true)
                    .depthCompareOp(VK_COMPARE_OP_LESS_OR_EQUAL)
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(false);

            VkPipelineColorBlendAttachmentState.Buffer colorBlend = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                    .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                            | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                    .blendEnable(false);

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .logicOpEnable(false)
                    .pAttachments(colorBlend);

            VkPushConstantRange.Buffer pushConstantRange = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(32 * Float.BYTES); // mat4 model (16f) + mat4 prevModel (16f) = 32 floats = 128 bytes

            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pSetLayouts(stack.longs(VelocityPassDescriptorSet.sharedLayoutHandle(vulkan)))
                    .pPushConstantRanges(pushConstantRange);

            LongBuffer layoutBuf = stack.mallocLong(1);
            int result = vkCreatePipelineLayout(vulkan.device(), pipelineLayoutInfo, null, layoutBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create velocity pipeline layout. VkResult: " + result);
            long pipelineLayout = layoutBuf.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(shaderStages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pDynamicState(dynamicState)
                    .pRasterizationState(rasterizer)
                    .pMultisampleState(multisampling)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(colorBlending)
                    .layout(pipelineLayout)
                    .renderPass(VulkanContext.velocityRenderPassHandle())
                    .subpass(0)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pipelineBuf = stack.mallocLong(1);
            result = vkCreateGraphicsPipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create velocity pipeline. VkResult: " + result);

            return new GraphicsPipeline(vulkan, pipelineLayout, pipelineBuf.get(0));
        } catch (Exception e) {
            throw new RuntimeException("Failed to create velocity pipeline", e);
        }
    }

    public static GraphicsPipeline taa(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan, "taa.vert", "taa.frag",
                VulkanContext.taaRenderPassHandle(), TaaDescriptorSet.sharedLayoutHandle(vulkan),
                32, 2); // vec2 texelSize + vec2 jitter + vec4 params; 2 color attachments (output + history)
    }

    public static GraphicsPipeline fxaa(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan, "fxaa.vert", "fxaa.frag",
                VulkanContext.fxaaRenderPassHandle(), FxaaDescriptorSet.sharedLayoutHandle(vulkan), true);
    }

    /**
     * Translucent placement preview ("ghost") that renders a mesh's diffuse onto the swapchain
     * inside the UI render pass. No depth attachment exists there, so depth testing is off and
     * the ghost paints over whatever is behind it — acceptable for a cursor-following preview.
     */
    public static GraphicsPipeline ghost(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan,
                VK_CULL_MODE_NONE,
                false,                        // no depth write
                VK_COMPARE_OP_ALWAYS,         // no depth test (UI pass has no depth attachment)
                VK_POLYGON_MODE_FILL,
                true,                         // alpha blend SRC_ALPHA / ONE_MINUS_SRC_ALPHA
                 "ghost.vert",
                 "ghost.frag",
                 false,                        // shared (non-transparent) descriptor layout: binding 0 diffuse
                 VulkanContext.uiRenderPassHandle(),
                 0,                            // subpass 0
                 1,                            // 1 color attachment (swapchain)
                 18);
    }

    public static GraphicsPipeline volumetricComposite(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan, "tonemap.vert", "volumetric_composite.frag",
                VulkanContext.volumetricRenderPassHandle(),
                VolumetricCompositeDescriptorSet.sharedLayoutHandle(vulkan), 96, 1);
    }

    /**
     * Selection-outline mask: renders the selected actor's meshes solid white into an R8 mask,
     * depth-tested against the (read-only) gBuffer depth so occluded surfaces are never masked.
     */
    public static GraphicsPipeline outlineMask(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan,
                VK_CULL_MODE_NONE,
                true,                        // depth test enabled (read-only depth)
                false,                       // no depth write
                VK_COMPARE_OP_LESS_OR_EQUAL,
                false,                       // no blend
                 "outline_mask.vert",
                 "outline_mask.frag",
                 VulkanContext.outlineRenderPassHandle(),
                 0,                           // subpass 0
                 1,                           // 1 color attachment (R8 mask)
                 32);                         // mat4 model + mat4 viewProj
    }

    /** Selection-outline composite: Sobel edge-detect on the mask and blend the outline onto the HDR color. */
    public static GraphicsPipeline outlineComposite(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan, "outline_composite.vert", "outline_composite.frag",
                VulkanContext.outlineRenderPassHandle(),
                1,                            // subpass 1
                true,                         // alpha blend SRC_ALPHA / ONE_MINUS_SRC_ALPHA
                OutlineDescriptorSet.sharedLayoutHandle(vulkan),
                8);                           // vec2 screenSize
    }

    /**
     * Transform-gizmo handles, drawn into outline subpass 1 on top of the composite so they always
     * face the camera with a constant screen size (the Renderer scales the model by the gizmo size).
     */
    public static GraphicsPipeline gizmo(VulkanContext vulkan) {
        return new GraphicsPipeline(vulkan,
                VK_CULL_MODE_NONE,
                false,                       // no depth test — draw on top of the scene
                false,                       // no depth write
                VK_COMPARE_OP_ALWAYS,
                true,                        // alpha blend SRC_ALPHA / ONE_MINUS_SRC_ALPHA
                 "gizmo.vert",
                 "gizmo.frag",
                 VulkanContext.outlineRenderPassHandle(),
                 1,                           // subpass 1
                 1,                           // 1 color attachment (HDR color)
                 20);                         // mat4 mvp + vec4 color (80B, under the 128B device limit)
    }

    private GraphicsPipeline(
            VulkanContext vulkan, int cullMode, boolean depthTestEnable, boolean depthWrite,
            int depthCompareOp, boolean alphaBlend,
            String vertexShader, String fragmentShader,
            long renderPass, int subpass,
            int colorAttachmentCount, int pushConstantFloats)
    {
        this.vulkan = vulkan;

        try (MemoryStack stack = stackPush();
             ShaderManager vert = new ShaderManager(vulkan, "/shaders/" + vertexShader + ".spv");
             ShaderManager frag = new ShaderManager(vulkan, "/shaders/" + fragmentShader + ".spv")) {

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vert.handle())
                    .pName(stack.UTF8("main"));
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(frag.handle())
                    .pName(stack.UTF8("main"));

            VkVertexInputBindingDescription.Buffer bindingDesc = VkVertexInputBindingDescription.calloc(1, stack)
                    .binding(0)
                    .stride(11 * Float.BYTES)
                    .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);

            VkVertexInputAttributeDescription.Buffer attrDescs = VkVertexInputAttributeDescription.calloc(4, stack);
            attrDescs.get(0)
                    .binding(0)
                    .location(0)
                    .format(VK_FORMAT_R32G32B32_SFLOAT)
                    .offset(0);
            attrDescs.get(1)
                    .binding(0)
                    .location(1)
                    .format(VK_FORMAT_R32G32B32_SFLOAT)
                    .offset(3 * Float.BYTES);
            attrDescs.get(2)
                    .binding(0)
                    .location(2)
                    .format(VK_FORMAT_R32G32_SFLOAT)
                    .offset(6 * Float.BYTES);
            attrDescs.get(3)
                    .binding(0)
                    .location(3)
                    .format(VK_FORMAT_R32G32B32_SFLOAT)
                    .offset(8 * Float.BYTES);

            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO)
                    .pVertexBindingDescriptions(bindingDesc)
                    .pVertexAttributeDescriptions(attrDescs);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                    .primitiveRestartEnable(false);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                    .x(0).y(0)
                    .width(vulkan.swapchainExtentWidth())
                    .height(vulkan.swapchainExtentHeight())
                    .minDepth(0.0f)
                    .maxDepth(1.0f);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .pViewports(viewport)
                    .pScissors(scissor);

            VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .depthClampEnable(false)
                    .rasterizerDiscardEnable(false)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    .lineWidth(1.0f)
                    .cullMode(cullMode)
                    .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                    .depthBiasEnable(false);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .sampleShadingEnable(false)
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                    .depthTestEnable(depthTestEnable)
                    .depthWriteEnable(depthWrite)
                    .depthCompareOp(depthCompareOp)
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(false);

            VkPipelineColorBlendAttachmentState.Buffer colorBlendAttachments = VkPipelineColorBlendAttachmentState.calloc(colorAttachmentCount, stack);
            for (int i = 0; i < colorAttachmentCount; i++) {
                colorBlendAttachments.get(i)
                        .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                        .blendEnable(alphaBlend)
                        .srcColorBlendFactor(VK_BLEND_FACTOR_SRC_ALPHA)
                        .dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                        .colorBlendOp(VK_BLEND_OP_ADD)
                        .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                        .dstAlphaBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                        .alphaBlendOp(VK_BLEND_OP_ADD);
            }

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .logicOpEnable(false)
                    .pAttachments(colorBlendAttachments);

            VkPushConstantRange.Buffer pushConstantRange = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(pushConstantFloats * Float.BYTES);

            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pPushConstantRanges(pushConstantRange);

            LongBuffer layoutBuf = stack.mallocLong(1);
            int result = vkCreatePipelineLayout(vulkan.device(), pipelineLayoutInfo, null, layoutBuf);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to create pipeline layout. VkResult: " + result);
            }
            pipelineLayout = layoutBuf.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(shaderStages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pDynamicState(dynamicState)
                    .pRasterizationState(rasterizer)
                    .pMultisampleState(multisampling)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(colorBlending)
                    .layout(pipelineLayout)
                    .renderPass(renderPass)
                    .subpass(subpass)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pipelineBuf = stack.mallocLong(1);
            result = vkCreateGraphicsPipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to create graphics pipeline. VkResult: " + result);
            }

            handle = pipelineBuf.get(0);
        }
    }

    private GraphicsPipeline(VulkanContext vulkan, String vertexShader, String fragmentShader,
                             long renderPass, int subpass, boolean alphaBlend,
                             long descriptorSetLayout, int pushConstantBytes) {
        this.vulkan = vulkan;

        try (MemoryStack stack = stackPush();
             ShaderManager vert = new ShaderManager(vulkan, "/shaders/" + vertexShader + ".spv");
             ShaderManager frag = new ShaderManager(vulkan, "/shaders/" + fragmentShader + ".spv")) {

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vert.handle())
                    .pName(stack.UTF8("main"));
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(frag.handle())
                    .pName(stack.UTF8("main"));

            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                    .primitiveRestartEnable(false);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                    .x(0).y(0)
                    .width(vulkan.swapchainExtentWidth())
                    .height(vulkan.swapchainExtentHeight())
                    .minDepth(0.0f).maxDepth(1.0f);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .pViewports(viewport)
                    .pScissors(scissor);

            VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .depthClampEnable(false)
                    .rasterizerDiscardEnable(false)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    .lineWidth(1.0f)
                    .cullMode(VK_CULL_MODE_NONE)
                    .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                    .depthBiasEnable(false);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .sampleShadingEnable(false)
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                    .depthTestEnable(false)
                    .depthWriteEnable(false)
                    .depthCompareOp(VK_COMPARE_OP_ALWAYS)
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(false);

            VkPipelineColorBlendAttachmentState.Buffer colorBlend = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                    .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                            | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                    .blendEnable(alphaBlend)
                    .srcColorBlendFactor(VK_BLEND_FACTOR_SRC_ALPHA)
                    .dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                    .colorBlendOp(VK_BLEND_OP_ADD)
                    .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                    .dstAlphaBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                    .alphaBlendOp(VK_BLEND_OP_ADD);

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .logicOpEnable(false)
                    .pAttachments(colorBlend);

            VkPushConstantRange.Buffer pushConstantRange = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(pushConstantBytes);

            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pSetLayouts(stack.longs(descriptorSetLayout))
                    .pPushConstantRanges(pushConstantRange);

            LongBuffer layoutBuf = stack.mallocLong(1);
            int result = vkCreatePipelineLayout(vulkan.device(), pipelineLayoutInfo, null, layoutBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create pipeline layout. VkResult: " + result);
            pipelineLayout = layoutBuf.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(shaderStages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pDynamicState(dynamicState)
                    .pRasterizationState(rasterizer)
                    .pMultisampleState(multisampling)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(colorBlending)
                    .layout(pipelineLayout)
                    .renderPass(renderPass)
                    .subpass(subpass)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pipelineBuf = stack.mallocLong(1);
            result = vkCreateGraphicsPipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create graphics pipeline. VkResult: " + result);

            handle = pipelineBuf.get(0);
        }
    }

    private GraphicsPipeline(
            VulkanContext vulkan, int cullMode, boolean depthWrite,
            int depthCompareOp, int polygonMode, boolean alphaBlend,
            String vertexShader, String fragmentShader,
            boolean transparency,
            long renderPass,
            int subpass,
            int colorAttachmentCount,
            int pushConstantFloats)
    {
        this.vulkan = vulkan;
        System.out.println("Using Graphics Pipeline 2");

        try (MemoryStack stack = stackPush();
             ShaderManager vert = new ShaderManager(vulkan, "/shaders/" + vertexShader + ".spv");
             ShaderManager frag = new ShaderManager(vulkan, "/shaders/" + fragmentShader + ".spv")) {

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vert.handle())
                    .pName(stack.UTF8("main"));
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(frag.handle())
                    .pName(stack.UTF8("main"));

            VkVertexInputBindingDescription.Buffer bindingDesc = VkVertexInputBindingDescription.calloc(1, stack)
                    .binding(0)
                    .stride(11 * Float.BYTES)
                    .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);

            VkVertexInputAttributeDescription.Buffer attrDescs = VkVertexInputAttributeDescription.calloc(4, stack);
            attrDescs.get(0)
                    .binding(0)
                    .location(0)
                    .format(VK_FORMAT_R32G32B32_SFLOAT)
                    .offset(0);
            attrDescs.get(1)
                    .binding(0)
                    .location(1)
                    .format(VK_FORMAT_R32G32B32_SFLOAT)
                    .offset(3 * Float.BYTES);
            attrDescs.get(2)
                    .binding(0)
                    .location(2)
                    .format(VK_FORMAT_R32G32_SFLOAT)
                    .offset(6 * Float.BYTES);
            attrDescs.get(3)
                    .binding(0)
                    .location(3)
                    .format(VK_FORMAT_R32G32B32_SFLOAT)
                    .offset(8 * Float.BYTES);

            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO)
                    .pVertexBindingDescriptions(bindingDesc)
                    .pVertexAttributeDescriptions(attrDescs);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                    .primitiveRestartEnable(false);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                    .x(0).y(0)
                    .width(vulkan.swapchainExtentWidth())
                    .height(vulkan.swapchainExtentHeight())
                    .minDepth(0.0f)
                    .maxDepth(1.0f);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .pViewports(viewport)
                    .pScissors(scissor);

            VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .depthClampEnable(false)
                    .rasterizerDiscardEnable(false)
                    .polygonMode(polygonMode)
                    .lineWidth(1.0f)
                    .cullMode(cullMode)
                    .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                    .depthBiasEnable(false);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .sampleShadingEnable(false)
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                    .depthTestEnable(colorAttachmentCount != 1)
                    .depthWriteEnable(depthWrite)
                    .depthCompareOp(depthCompareOp)
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(false);

            VkPipelineColorBlendAttachmentState.Buffer colorBlendAttachments = VkPipelineColorBlendAttachmentState.calloc(colorAttachmentCount, stack);
            for (int i = 0; i < colorAttachmentCount; i++) {
                boolean isMomentGenPass = (colorAttachmentCount == 7);
                if (!isMomentGenPass) {
                    // resolve pass, single swapchain attachment — real alpha blending
                    colorBlendAttachments.get(i)
                            .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                    | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                            .blendEnable(alphaBlend)
                            .srcColorBlendFactor(VK_BLEND_FACTOR_SRC_ALPHA)
                            .dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                            .colorBlendOp(VK_BLEND_OP_ADD)
                            .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                            .dstAlphaBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                            .alphaBlendOp(VK_BLEND_OP_ADD);
                } else if (i < 4) {
                    // moments 0-3: additive
                    colorBlendAttachments.get(i)
                            .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                    | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                            .blendEnable(true)
                            .srcColorBlendFactor(VK_BLEND_FACTOR_ONE)
                            .dstColorBlendFactor(VK_BLEND_FACTOR_ONE)
                            .colorBlendOp(VK_BLEND_OP_ADD)
                            .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                            .dstAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                            .alphaBlendOp(VK_BLEND_OP_ADD);
                } else if (i == 4) {
                    // reveal: multiplicative transmittance accumulation
                    colorBlendAttachments.get(i)
                            .colorWriteMask(VK_COLOR_COMPONENT_R_BIT)
                            .blendEnable(true)
                            .srcColorBlendFactor(VK_BLEND_FACTOR_ZERO)
                            .dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR)
                            .colorBlendOp(VK_BLEND_OP_ADD)
                            .srcAlphaBlendFactor(VK_BLEND_FACTOR_ZERO)
                            .dstAlphaBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                            .alphaBlendOp(VK_BLEND_OP_ADD);
                } else if (i == 5) {
                    // colorAccum: additive, both RGB (color*alpha*weight) and A (weight sum)
                    colorBlendAttachments.get(i)
                            .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                    | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                            .blendEnable(true)
                            .srcColorBlendFactor(VK_BLEND_FACTOR_ONE)
                            .dstColorBlendFactor(VK_BLEND_FACTOR_ONE)
                            .colorBlendOp(VK_BLEND_OP_ADD)
                            .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                            .dstAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                            .alphaBlendOp(VK_BLEND_OP_ADD);
                } else {
                    // i == 6: object ID — no blending, straight overwrite
                    colorBlendAttachments.get(i)
                            .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                    | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                            .blendEnable(false);
                }
            }

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .logicOpEnable(false)
                    .pAttachments(colorBlendAttachments);

            VkPushConstantRange.Buffer pushConstantRange = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(pushConstantFloats * Float.BYTES);

            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack);
            if (!transparency) {
                pipelineLayoutInfo
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                        .pSetLayouts(stack.longs(DescriptorSets.sharedLayoutHandle(vulkan)))
                        .pPushConstantRanges(pushConstantRange);
            } else {
                pipelineLayoutInfo
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                        .pSetLayouts(stack.longs(TransparentDescriptorSets.sharedLayoutHandle(vulkan)))
                        .pPushConstantRanges(pushConstantRange);
            }

            LongBuffer layoutBuf = stack.mallocLong(1);
            int result = vkCreatePipelineLayout(vulkan.device(), pipelineLayoutInfo, null, layoutBuf);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to create pipeline layout. VkResult: " + result);
            }
            pipelineLayout = layoutBuf.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(shaderStages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pDynamicState(dynamicState)
                    .pRasterizationState(rasterizer)
                    .pMultisampleState(multisampling)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(colorBlending)
                    .layout(pipelineLayout)
                    .renderPass(renderPass)
                    .subpass(subpass)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pipelineBuf = stack.mallocLong(1);
            result = vkCreateGraphicsPipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to create graphics pipeline. VkResult: " + result);
            }

            handle = pipelineBuf.get(0);
        }
    }

    public GraphicsPipeline(VulkanContext vulkan, boolean lighting) {
        this.vulkan = vulkan;
        System.out.println("Using Lighting Pipeline");

        try (MemoryStack stack = stackPush();
             ShaderManager vert = new ShaderManager(vulkan, "/shaders/lighting.vert.spv");
             ShaderManager frag = new ShaderManager(vulkan, "/shaders/lighting.frag.spv")) {

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vert.handle())
                    .pName(stack.UTF8("main"));
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(frag.handle())
                    .pName(stack.UTF8("main"));

            // NO VERTEX INPUT — fullscreen triangle generated in shader
            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                    .primitiveRestartEnable(false);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                    .x(0).y(0)
                    .width(vulkan.swapchainExtentWidth())
                    .height(vulkan.swapchainExtentHeight())
                    .minDepth(0.0f)
                    .maxDepth(1.0f);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .pViewports(viewport)
                    .pScissors(scissor);

            VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .depthClampEnable(false)
                    .rasterizerDiscardEnable(false)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    .lineWidth(1.0f)
                    .cullMode(VK_CULL_MODE_NONE)
                    .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                    .depthBiasEnable(false);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .sampleShadingEnable(false)
                    .rasterizationSamples(vulkan.msaaSamples);

            // NO DEPTH TEST — fullscreen pass
            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                    .depthTestEnable(false)
                    .depthWriteEnable(false)
                    .depthCompareOp(VK_COMPARE_OP_ALWAYS)
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(false);

            // ONE output — MSAA color attachment
            VkPipelineColorBlendAttachmentState.Buffer colorBlend = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                    .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                            | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                    .blendEnable(false);

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .logicOpEnable(false)
                    .pAttachments(colorBlend);

            // LAYOUT — needs input attachment descriptor set
            VkPushConstantRange.Buffer pushConstantRange = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(92); // mat4 invViewProj (64) + vec3 cameraPos (12+4pad) + vec2 screenSize (8) + int debugMode (4)

            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pSetLayouts(stack.longs(LightingDescriptorSets.sharedLayoutHandle(vulkan)))
                    .pPushConstantRanges(pushConstantRange);

            LongBuffer layoutBuf = stack.mallocLong(1);
            int result = vkCreatePipelineLayout(vulkan.device(), pipelineLayoutInfo, null, layoutBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create lighting pipeline layout. VkResult: " + result);
            pipelineLayout = layoutBuf.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(shaderStages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pDynamicState(dynamicState)
                    .pRasterizationState(rasterizer)
                    .pMultisampleState(multisampling)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(colorBlending)
                    .layout(pipelineLayout)
                    .renderPass(VulkanContext.renderPassHandle())
                    .subpass(1) // SUBPASS 1
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pipelineBuf = stack.mallocLong(1);
            result = vkCreateGraphicsPipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create lighting pipeline. VkResult: " + result);

            handle = pipelineBuf.get(0);
        }
    }

    public static GraphicsPipeline debugGrid(VulkanContext vulkan) {
        try (MemoryStack stack = stackPush();
             ShaderManager vert = new ShaderManager(vulkan, "/shaders/debug_grid.vert.spv");
             ShaderManager frag = new ShaderManager(vulkan, "/shaders/debug_grid.frag.spv")) {

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vert.handle())
                    .pName(stack.UTF8("main"));
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(frag.handle())
                    .pName(stack.UTF8("main"));

            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                    .primitiveRestartEnable(false);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                    .x(0).y(0)
                    .width(vulkan.swapchainExtentWidth())
                    .height(vulkan.swapchainExtentHeight())
                    .minDepth(0.0f).maxDepth(1.0f);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .pViewports(viewport)
                    .pScissors(scissor);

            VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .depthClampEnable(false)
                    .rasterizerDiscardEnable(false)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    .lineWidth(1.0f)
                    .cullMode(VK_CULL_MODE_NONE)
                    .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                    .depthBiasEnable(false);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .sampleShadingEnable(false)
                    .rasterizationSamples(vulkan.msaaSamples);

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                    .depthTestEnable(false)
                    .depthWriteEnable(false)
                    .depthCompareOp(VK_COMPARE_OP_ALWAYS)
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(false);

            VkPipelineColorBlendAttachmentState.Buffer colorBlend = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                    .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                            | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                    .blendEnable(true)
                    .srcColorBlendFactor(VK_BLEND_FACTOR_SRC_ALPHA)
                    .dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                    .colorBlendOp(VK_BLEND_OP_ADD)
                    .srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                    .dstAlphaBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                    .alphaBlendOp(VK_BLEND_OP_ADD);

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .logicOpEnable(false)
                    .pAttachments(colorBlend);

            VkPushConstantRange.Buffer pushConstantRange = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(88); // mat4 invViewProj (64) + vec3 cameraPos (12+4pad) + vec2 screenSize (8)

            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pSetLayouts(stack.longs(LightingDescriptorSets.sharedLayoutHandle(vulkan)))
                    .pPushConstantRanges(pushConstantRange);

            LongBuffer layoutBuf = stack.mallocLong(1);
            int result = vkCreatePipelineLayout(vulkan.device(), pipelineLayoutInfo, null, layoutBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create debug grid pipeline layout. VkResult: " + result);
            long pipelineLayout = layoutBuf.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(shaderStages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pDynamicState(dynamicState)
                    .pRasterizationState(rasterizer)
                    .pMultisampleState(multisampling)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(colorBlending)
                    .layout(pipelineLayout)
                    .renderPass(VulkanContext.renderPassHandle())
                    .subpass(1)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pipelineBuf = stack.mallocLong(1);
            result = vkCreateGraphicsPipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create debug grid pipeline. VkResult: " + result);

            return new GraphicsPipeline(vulkan, pipelineLayout, pipelineBuf.get(0));
        } catch (Exception e) {
            throw new RuntimeException("Failed to create debug grid pipeline", e);
        }
    }

    private GraphicsPipeline(VulkanContext vulkan, long pipelineLayout, long handle) {
        this.vulkan = vulkan;
        this.pipelineLayout = pipelineLayout;
        this.handle = handle;
    }

    private GraphicsPipeline(VulkanContext vulkan, String vertexShader, String fragmentShader, long renderPass) {
        this.vulkan = vulkan;

        try (MemoryStack stack = stackPush();
             ShaderManager vert = new ShaderManager(vulkan, "/shaders/" + vertexShader + ".spv");
             ShaderManager frag = new ShaderManager(vulkan, "/shaders/" + fragmentShader + ".spv")) {

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vert.handle())
                    .pName(stack.UTF8("main"));
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(frag.handle())
                    .pName(stack.UTF8("main"));

            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                    .primitiveRestartEnable(false);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                    .x(0).y(0)
                    .width(vulkan.swapchainExtentWidth())
                    .height(vulkan.swapchainExtentHeight())
                    .minDepth(0.0f).maxDepth(1.0f);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .pViewports(viewport)
                    .pScissors(scissor);

            VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .depthClampEnable(false)
                    .rasterizerDiscardEnable(false)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    .lineWidth(1.0f)
                    .cullMode(VK_CULL_MODE_NONE)
                    .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                    .depthBiasEnable(false);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .sampleShadingEnable(false)
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                    .depthTestEnable(false)
                    .depthWriteEnable(false)
                    .depthCompareOp(VK_COMPARE_OP_ALWAYS)
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(false);

            VkPipelineColorBlendAttachmentState.Buffer colorBlend = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                    .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                            | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                    .blendEnable(false);

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .logicOpEnable(false)
                    .pAttachments(colorBlend);

            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pSetLayouts(stack.longs(ToneMapDescriptorSet.sharedLayoutHandle(vulkan)));

            LongBuffer layoutBuf = stack.mallocLong(1);
            int result = vkCreatePipelineLayout(vulkan.device(), pipelineLayoutInfo, null, layoutBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create tone map pipeline layout. VkResult: " + result);
            pipelineLayout = layoutBuf.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(shaderStages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pDynamicState(dynamicState)
                    .pRasterizationState(rasterizer)
                    .pMultisampleState(multisampling)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(colorBlending)
                    .layout(pipelineLayout)
                    .renderPass(renderPass)
                    .subpass(0)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pipelineBuf = stack.mallocLong(1);
            result = vkCreateGraphicsPipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create tone map pipeline. VkResult: " + result);

            handle = pipelineBuf.get(0);
        }
    }

    private GraphicsPipeline(VulkanContext vulkan, String vertexShader, String fragmentShader,
                             long renderPass, long descriptorSetLayout, boolean hasPushConstant) {
        this.vulkan = vulkan;

        try (MemoryStack stack = stackPush();
             ShaderManager vert = new ShaderManager(vulkan, "/shaders/" + vertexShader + ".spv");
             ShaderManager frag = new ShaderManager(vulkan, "/shaders/" + fragmentShader + ".spv")) {

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vert.handle())
                    .pName(stack.UTF8("main"));
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(frag.handle())
                    .pName(stack.UTF8("main"));

            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                    .primitiveRestartEnable(false);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                    .x(0).y(0)
                    .width(vulkan.swapchainExtentWidth())
                    .height(vulkan.swapchainExtentHeight())
                    .minDepth(0.0f).maxDepth(1.0f);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .pViewports(viewport)
                    .pScissors(scissor);

            VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .depthClampEnable(false)
                    .rasterizerDiscardEnable(false)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    .lineWidth(1.0f)
                    .cullMode(VK_CULL_MODE_NONE)
                    .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                    .depthBiasEnable(false);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .sampleShadingEnable(false)
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                    .depthTestEnable(false)
                    .depthWriteEnable(false)
                    .depthCompareOp(VK_COMPARE_OP_ALWAYS)
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(false);

            VkPipelineColorBlendAttachmentState.Buffer colorBlend = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                    .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                            | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                    .blendEnable(false);

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .logicOpEnable(false)
                    .pAttachments(colorBlend);

            VkPipelineLayoutCreateInfo pipelineLayoutInfo;
            if (hasPushConstant) {
                VkPushConstantRange.Buffer pushConstantRange = VkPushConstantRange.calloc(1, stack)
                        .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                        .offset(0)
                        .size(2 * Float.BYTES);
                pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                        .pSetLayouts(stack.longs(descriptorSetLayout))
                        .pPushConstantRanges(pushConstantRange);
            } else {
                pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                        .pSetLayouts(stack.longs(descriptorSetLayout));
            }

            LongBuffer layoutBuf = stack.mallocLong(1);
            int result = vkCreatePipelineLayout(vulkan.device(), pipelineLayoutInfo, null, layoutBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create FXAA pipeline layout. VkResult: " + result);
            pipelineLayout = layoutBuf.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(shaderStages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pDynamicState(dynamicState)
                    .pRasterizationState(rasterizer)
                    .pMultisampleState(multisampling)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(colorBlending)
                    .layout(pipelineLayout)
                    .renderPass(renderPass)
                    .subpass(0)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pipelineBuf = stack.mallocLong(1);
            result = vkCreateGraphicsPipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create FXAA pipeline. VkResult: " + result);

            handle = pipelineBuf.get(0);
        }
    }

    private GraphicsPipeline(VulkanContext vulkan, String vertexShader, String fragmentShader,
                             long renderPass, long descriptorSetLayout, int pushConstantBytes,
                             int colorAttachmentCount) {
        this.vulkan = vulkan;

        try (MemoryStack stack = stackPush();
             ShaderManager vert = new ShaderManager(vulkan, "/shaders/" + vertexShader + ".spv");
             ShaderManager frag = new ShaderManager(vulkan, "/shaders/" + fragmentShader + ".spv")) {

            VkPipelineShaderStageCreateInfo.Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            shaderStages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vert.handle())
                    .pName(stack.UTF8("main"));
            shaderStages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(frag.handle())
                    .pName(stack.UTF8("main"));

            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST)
                    .primitiveRestartEnable(false);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                    .x(0).y(0)
                    .width(vulkan.swapchainExtentWidth())
                    .height(vulkan.swapchainExtentHeight())
                    .minDepth(0.0f).maxDepth(1.0f);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack)
                    .offset(o -> o.x(0).y(0))
                    .extent(e -> e.width(vulkan.swapchainExtentWidth()).height(vulkan.swapchainExtentHeight()));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .pViewports(viewport)
                    .pScissors(scissor);

            VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));

            VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .depthClampEnable(false)
                    .rasterizerDiscardEnable(false)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    .lineWidth(1.0f)
                    .cullMode(VK_CULL_MODE_NONE)
                    .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                    .depthBiasEnable(false);

            VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .sampleShadingEnable(false)
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO)
                    .depthTestEnable(false)
                    .depthWriteEnable(false)
                    .depthCompareOp(VK_COMPARE_OP_ALWAYS)
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(false);

            VkPipelineColorBlendAttachmentState.Buffer colorBlend = VkPipelineColorBlendAttachmentState.calloc(colorAttachmentCount, stack);
            for (int i = 0; i < colorAttachmentCount; i++) {
                colorBlend.get(i)
                        .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                                | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT)
                        .blendEnable(false);
            }

            VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .logicOpEnable(false)
                    .pAttachments(colorBlend);

            VkPushConstantRange.Buffer pushConstantRange = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .offset(0)
                    .size(pushConstantBytes);

            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pSetLayouts(stack.longs(descriptorSetLayout))
                    .pPushConstantRanges(pushConstantRange);

            LongBuffer layoutBuf = stack.mallocLong(1);
            int result = vkCreatePipelineLayout(vulkan.device(), pipelineLayoutInfo, null, layoutBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create volumetric composite pipeline layout. VkResult: " + result);
            pipelineLayout = layoutBuf.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(shaderStages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pDynamicState(dynamicState)
                    .pRasterizationState(rasterizer)
                    .pMultisampleState(multisampling)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(colorBlending)
                    .layout(pipelineLayout)
                    .renderPass(renderPass)
                    .subpass(0)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pipelineBuf = stack.mallocLong(1);
            result = vkCreateGraphicsPipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create volumetric composite pipeline. VkResult: " + result);

            handle = pipelineBuf.get(0);
        }
    }

    // CALLER METHODS --------------------------------------------------------------------------------------------------

    public long handle() {
        return handle;
    }

    public long pipelineLayout() {
        return pipelineLayout;
    }

    // RECORDS AND CLASSES ---------------------------------------------------------------------------------------------

    public static final class UniformBuffer implements AutoCloseable {
        private static final int MAT4_SIZE = 16 * Float.BYTES;
        private static final int LIGHT_VIEW_PROJ_OFFSET = MAT4_SIZE;
        private static final int CAMERA_POSITION_OFFSET = LIGHT_VIEW_PROJ_OFFSET + MAT4_SIZE;
        public static final int BYTE_SIZE = MAT4_SIZE;

        private final VulkanContext ctx;
        private final long handle;
        private final long memory;
        private final ByteBuffer mapped;

        public UniformBuffer(VulkanContext ctx) {
            this.ctx = ctx;

            try (MemoryStack stack = stackPush()) {
                // Create buffer
                org.lwjgl.vulkan.VkBufferCreateInfo createInfo = org.lwjgl.vulkan.VkBufferCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                        .size(BYTE_SIZE)
                        .usage(VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT)
                        .sharingMode(VK_SHARING_MODE_EXCLUSIVE);

                LongBuffer handleBuf = stack.mallocLong(1);
                int result = vkCreateBuffer(ctx.device(), createInfo, null, handleBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create uniform buffer. VkResult: " + result);
                }
                handle = handleBuf.get(0);

                // Allocate memory
                org.lwjgl.vulkan.VkMemoryRequirements memReqs = org.lwjgl.vulkan.VkMemoryRequirements.malloc(stack);
                vkGetBufferMemoryRequirements(ctx.device(), handle, memReqs);

                org.lwjgl.vulkan.VkMemoryAllocateInfo allocInfo = org.lwjgl.vulkan.VkMemoryAllocateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                        .allocationSize(memReqs.size())
                        .memoryTypeIndex(findMemoryType(stack, memReqs.memoryTypeBits(),
                                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT));

                LongBuffer memBuf = stack.mallocLong(1);
                result = vkAllocateMemory(ctx.device(), allocInfo, null, memBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to allocate uniform buffer memory. VkResult: " + result);
                }
                memory = memBuf.get(0);

                vkBindBufferMemory(ctx.device(), handle, memory, 0);

                // Persistently map
                PointerBuffer ppData = stack.mallocPointer(1);
                vkMapMemory(ctx.device(), memory, 0, BYTE_SIZE, 0, ppData);
                mapped = ppData.getByteBuffer(0, BYTE_SIZE);
            }
        }

        public void update(Matrix4f mvp, Matrix4f lightViewProj, Vector3f cameraPosition) {
            mvp.get(mapped);
            lightViewProj.get(LIGHT_VIEW_PROJ_OFFSET, mapped);
            mapped.putFloat(CAMERA_POSITION_OFFSET, cameraPosition.x);
            mapped.putFloat(CAMERA_POSITION_OFFSET + 4, cameraPosition.y);
            mapped.putFloat(CAMERA_POSITION_OFFSET + 8, cameraPosition.z);
            mapped.putFloat(CAMERA_POSITION_OFFSET + 12, 1.0f);
        }

        private int findMemoryType(MemoryStack stack, int typeFilter, int requiredProperties) {
            org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties memProperties =
                    org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties.malloc(stack);
            vkGetPhysicalDeviceMemoryProperties(ctx.physicalDevice(), memProperties);

            for (int i = 0; i < memProperties.memoryTypeCount(); i++) {
                boolean typeMatches = (typeFilter & (1 << i)) != 0;
                boolean propertiesMatch = (memProperties.memoryTypes(i).propertyFlags() & requiredProperties) == requiredProperties;
                if (typeMatches && propertiesMatch) {
                    return i;
                }
            }

            throw new IllegalStateException("Failed to find suitable memory type for uniform buffer.");
        }

        public long handle() {
            return handle;
        }

        @Override
        public void close() {
            vkUnmapMemory(ctx.device(), memory);
            vkDestroyBuffer(ctx.device(), handle, null);
            vkFreeMemory(ctx.device(), memory, null);
        }
    }

    public static final class CameraUniformBuffer implements AutoCloseable {
        public static final int BYTE_SIZE = 32 * Float.BYTES;

        private final VulkanContext ctx;
        private final long handle;
        private final long memory;
        private final ByteBuffer mapped;

        public CameraUniformBuffer(VulkanContext ctx) {
            this.ctx = ctx;

            try (MemoryStack stack = stackPush()) {
                VkBufferCreateInfo createInfo = VkBufferCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                        .size(BYTE_SIZE)
                        .usage(VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT)
                        .sharingMode(VK_SHARING_MODE_EXCLUSIVE);

                LongBuffer handleBuf = stack.mallocLong(1);
                int result = vkCreateBuffer(ctx.device(), createInfo, null, handleBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create camera uniform buffer. VkResult: " + result);
                }
                handle = handleBuf.get(0);

                VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
                vkGetBufferMemoryRequirements(ctx.device(), handle, memReqs);

                VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                        .allocationSize(memReqs.size())
                        .memoryTypeIndex(findMemoryType(stack, memReqs.memoryTypeBits(),
                                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT));

                LongBuffer memBuf = stack.mallocLong(1);
                result = vkAllocateMemory(ctx.device(), allocInfo, null, memBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to allocate camera uniform buffer memory. VkResult: " + result);
                }
                memory = memBuf.get(0);

                vkBindBufferMemory(ctx.device(), handle, memory, 0);

                PointerBuffer ppData = stack.mallocPointer(1);
                vkMapMemory(ctx.device(), memory, 0, BYTE_SIZE, 0, ppData);
                mapped = ppData.getByteBuffer(0, BYTE_SIZE);
            }
        }

        public void update(Matrix4f viewMatrix, Matrix4f projectionMatrix) {
            viewMatrix.get(0, mapped);
            projectionMatrix.get(64, mapped);
        }

        private int findMemoryType(MemoryStack stack, int typeFilter, int requiredProperties) {
            VkPhysicalDeviceMemoryProperties memProperties = VkPhysicalDeviceMemoryProperties.malloc(stack);
            vkGetPhysicalDeviceMemoryProperties(ctx.physicalDevice(), memProperties);

            for (int i = 0; i < memProperties.memoryTypeCount(); i++) {
                boolean typeMatches = (typeFilter & (1 << i)) != 0;
                boolean propertiesMatch = (memProperties.memoryTypes(i).propertyFlags() & requiredProperties) == requiredProperties;
                if (typeMatches && propertiesMatch) {
                    return i;
                }
            }

            throw new IllegalStateException("Failed to find suitable memory type for camera uniform buffer.");
        }

        public long handle() {
            return handle;
        }

        @Override
        public void close() {
            vkUnmapMemory(ctx.device(), memory);
            vkDestroyBuffer(ctx.device(), handle, null);
            vkFreeMemory(ctx.device(), memory, null);
        }
    }

    // CLOSING ---------------------------------------------------------------------------------------------------------

    @Override
    public void close() {
        vkDestroyPipeline(vulkan.device(), handle, null);
        vkDestroyPipelineLayout(vulkan.device(), pipelineLayout, null);
    }
}
