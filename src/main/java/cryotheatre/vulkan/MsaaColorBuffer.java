package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class MsaaColorBuffer implements AutoCloseable {

    // CLASSES ---------------------------------------------------------------------------------------------------------

    private final VulkanContext vulkan;

    // VARIABLES -------------------------------------------------------------------------------------------------------

    private final long image;
    private final long memory;
    private final long imageView;

    // INIT ------------------------------------------------------------------------------------------------------------

    public MsaaColorBuffer(VulkanContext vulkan, int sampleCount) {
        this.vulkan = vulkan;

        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .mipLevels(1)
                    .arrayLayers(1)
                    .samples(sampleCount)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_TRANSIENT_ATTACHMENT_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent()
                    .width(vulkan.swapchainExtentWidth())
                    .height(vulkan.swapchainExtentHeight())
                    .depth(1);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateImage(vulkan.device(), imageInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create MSAA color image.");
            image = handleBuf.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetImageMemoryRequirements(vulkan.device(), image, memReqs);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(vulkan.findMemoryType(
                            memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

            LongBuffer memBuf = stack.mallocLong(1);
            if (vkAllocateMemory(vulkan.device(), allocInfo, null, memBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate MSAA color image memory.");
            memory = memBuf.get(0);
            vkBindImageMemory(vulkan.device(), image, memory, 0);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(image)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .subresourceRange(r -> r
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseMipLevel(0)
                            .levelCount(1)
                            .baseArrayLayer(0)
                            .layerCount(1));

            handleBuf.clear();
            if (vkCreateImageView(vulkan.device(), viewInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create MSAA color image view.");
            imageView = handleBuf.get(0);
        }
    }

    // HELPERS ---------------------------------------------------------------------------------------------------------

    public long imageView() { return imageView; }

    // CLOSING ---------------------------------------------------------------------------------------------------------

    @Override
    public void close() {
        vkDestroyImageView(vulkan.device(), imageView, null);
        vkDestroyImage(vulkan.device(), image, null);
        vkFreeMemory(vulkan.device(), memory, null);
    }
}