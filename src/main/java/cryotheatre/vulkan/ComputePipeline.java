package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class ComputePipeline implements AutoCloseable {
    private final VulkanContext vulkan;
    private final long pipelineLayout;
    private final long handle;

    public ComputePipeline(VulkanContext vulkan, String shaderFile, long descriptorSetLayout, int pushConstantBytes) {
        this.vulkan = vulkan;

        try (MemoryStack stack = stackPush();
             ShaderManager comp = new ShaderManager(vulkan, "/shaders/" + shaderFile + ".spv")) {

            VkPipelineShaderStageCreateInfo stageInfo = VkPipelineShaderStageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_COMPUTE_BIT)
                    .module(comp.handle())
                    .pName(stack.UTF8("main"));

            VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pSetLayouts(stack.longs(descriptorSetLayout));

            if (pushConstantBytes > 0) {
                VkPushConstantRange.Buffer pushRange = VkPushConstantRange.calloc(1, stack)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT)
                        .offset(0)
                        .size(pushConstantBytes);
                layoutInfo.pPushConstantRanges(pushRange);
            }

            LongBuffer layoutBuf = stack.mallocLong(1);
            int result = vkCreatePipelineLayout(vulkan.device(), layoutInfo, null, layoutBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create compute pipeline layout. VkResult: " + result);
            pipelineLayout = layoutBuf.get(0);

            VkComputePipelineCreateInfo.Buffer pipelineInfo = VkComputePipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO)
                    .stage(stageInfo)
                    .layout(pipelineLayout)
                    .basePipelineHandle(VK_NULL_HANDLE)
                    .basePipelineIndex(-1);

            LongBuffer pipelineBuf = stack.mallocLong(1);
            result = vkCreateComputePipelines(vulkan.device(), VK_NULL_HANDLE, pipelineInfo, null, pipelineBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create compute pipeline. VkResult: " + result);

            handle = pipelineBuf.get(0);
        }
    }

    public long handle() { return handle; }
    public long pipelineLayout() { return pipelineLayout; }

    @Override
    public void close() {
        vkDestroyPipeline(vulkan.device(), handle, null);
        vkDestroyPipelineLayout(vulkan.device(), pipelineLayout, null);
    }
}