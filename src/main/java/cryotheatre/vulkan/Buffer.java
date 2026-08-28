package cryotheatre.vulkan;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.memAddress;
import static org.lwjgl.system.MemoryUtil.memCopy;
import static org.lwjgl.vulkan.KHRBufferDeviceAddress.VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT_KHR;
import static org.lwjgl.vulkan.KHRBufferDeviceAddress.VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT_KHR;
import static org.lwjgl.vulkan.KHRBufferDeviceAddress.vkGetBufferDeviceAddressKHR;
import static org.lwjgl.vulkan.VK10.*;

public final class Buffer implements AutoCloseable {

    // CLASSES ---------------------------------------------------------------------------------------------------------

    private final VulkanContext vulkan;

    // VARIABLES -------------------------------------------------------------------------------------------------------

    private final long handle;
    private final long memory;
    private final long size;
    private final int usage;

    // INIT ------------------------------------------------------------------------------------------------------------

    public Buffer(VulkanContext vulkan, long size, int usage, int memoryProperties) {
        this.vulkan = vulkan;
        this.size = size;
        this.usage = usage;

        try (MemoryStack stack = stackPush()) {

            // CREATE BUFFER

            VkBufferCreateInfo createInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(size)
                    .usage(usage)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);

            LongBuffer handleBuf = stack.mallocLong(1);
            int result = vkCreateBuffer(vulkan.device(), createInfo, null, handleBuf);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to create buffer. VkResult: " + result);
            }
            handle = handleBuf.get(0);

            // Query memory requirements
            VkMemoryRequirements memRequirements = VkMemoryRequirements.malloc(stack);
            vkGetBufferMemoryRequirements(vulkan.device(), handle, memRequirements);

            // Allocate memory
            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memRequirements.size())
                    .memoryTypeIndex(findMemoryType(stack, memRequirements.memoryTypeBits(), memoryProperties));
            VkMemoryAllocateFlagsInfo addressFlags = null;
            if ((usage & VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT_KHR) != 0) {
                addressFlags = VkMemoryAllocateFlagsInfo.calloc(stack)
                        .sType$Default()
                        .flags(VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT_KHR);
                allocInfo.pNext(addressFlags.address());
            }

            LongBuffer memoryBuf = stack.mallocLong(1);
            result = vkAllocateMemory(vulkan.device(), allocInfo, null, memoryBuf);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to allocate buffer memory. VkResult: " + result);
            }
            memory = memoryBuf.get(0);

            // BIND BUFFER TO MEMORY
            result = vkBindBufferMemory(vulkan.device(), handle, memory, 0);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to bind buffer memory. VkResult: " + result);
            }
        }
    }
    public Buffer(VulkanContext vulkan, long size, int usage, int memoryProperties, boolean captureDeviceAddress) {
        this(vulkan, size, usage | (captureDeviceAddress ? VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT_KHR : 0), memoryProperties);
    }

    // CALLER METHODS --------------------------------------------------------------------------------------------------

    private int findMemoryType(MemoryStack stack, int typeFilter, int requiredProperties) {
        VkPhysicalDeviceMemoryProperties memProperties = VkPhysicalDeviceMemoryProperties.malloc(stack);
        vkGetPhysicalDeviceMemoryProperties(vulkan.physicalDevice(), memProperties);

        for (int i = 0; i < memProperties.memoryTypeCount(); i++) {
            boolean typeMatches = (typeFilter & (1 << i)) != 0;
            boolean propertiesMatch = (memProperties.memoryTypes(i).propertyFlags() & requiredProperties) == requiredProperties;
            if (typeMatches && propertiesMatch) {
                return i;
            }
        }

        throw new IllegalStateException("Failed to find a suitable memory type.");
    }
    public void upload(float[] data) {
        try (MemoryStack stack = stackPush()) {
            PointerBuffer ppData = stack.mallocPointer(1);
            int result = vkMapMemory(vulkan.device(), memory, 0, size, 0, ppData);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to map float buffer memory. VkResult: " + result);
            }
            ppData.getByteBuffer(0, (int) size).asFloatBuffer().put(data);
            vkUnmapMemory(vulkan.device(), memory);
        }
    }
    public void upload(int[] data) {
        try (MemoryStack stack = stackPush()) {
            PointerBuffer ppData = stack.mallocPointer(1);
            int result = vkMapMemory(vulkan.device(), memory, 0, size, 0, ppData);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to map int buffer memory. VkResult: " + result);
            }
            ppData.getByteBuffer(0, (int) size).asIntBuffer().put(data);
            vkUnmapMemory(vulkan.device(), memory);
        }
    }
    public void uploadRaw(java.nio.ByteBuffer data) {
        uploadRaw(data, 0);
    }
    public void uploadRaw(java.nio.ByteBuffer data, long dstOffset) {
        try (MemoryStack stack = stackPush()) {
            PointerBuffer ppData = stack.mallocPointer(1);
            int result = vkMapMemory(vulkan.device(), memory, dstOffset, size - dstOffset, 0, ppData);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to map raw buffer memory. VkResult: " + result);
            }

            long copySize = Math.min(size - dstOffset, data.remaining());
            memCopy(memAddress(data) + data.position(), ppData.get(0), copySize);
            vkUnmapMemory(vulkan.device(), memory);
        }
    }
    public void copyFrom(Buffer src) {
        try (MemoryStack stack = stackPush()) {
            VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO)
                    .commandPool(vulkan.commandPool())
                    .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                    .commandBufferCount(1);

            PointerBuffer cmdBuf = stack.mallocPointer(1);
            vkAllocateCommandBuffers(vulkan.device(), allocInfo, cmdBuf);
            VkCommandBuffer cmd = new VkCommandBuffer(cmdBuf.get(0), vulkan.device());

            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO)
                    .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
            vkBeginCommandBuffer(cmd, beginInfo);

            VkBufferCopy.Buffer copyRegion = VkBufferCopy.calloc(1, stack)
                    .srcOffset(0)
                    .dstOffset(0)
                    .size(src.size);
            vkCmdCopyBuffer(cmd, src.handle, handle, copyRegion);

            vkEndCommandBuffer(cmd);

            VkSubmitInfo submitInfo = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .pCommandBuffers(cmdBuf);
            vkQueueSubmit(vulkan.graphicsQueue(), submitInfo, VK_NULL_HANDLE);
            vkQueueWaitIdle(vulkan.graphicsQueue());

            vkFreeCommandBuffers(vulkan.device(), vulkan.commandPool(), cmdBuf);
        }
    }

    // HELPERS ---------------------------------------------------------------------------------------------------------

    public long deviceAddress() {

        try (MemoryStack stack = stackPush()) {
            VkBufferDeviceAddressInfo info =
                    VkBufferDeviceAddressInfo.calloc(stack)
                            .sType$Default()
                            .buffer(handle);

            return vkGetBufferDeviceAddressKHR(vulkan.device(), info);
        }
    }
    public long size() {return size;}
    public long handle() {
        return handle;
    }
    public long memory() {return memory; }

    // CLOSING ---------------------------------------------------------------------------------------------------------

    @Override
    public void close() {
        vkDestroyBuffer(vulkan.device(), handle, null);
        vkFreeMemory(vulkan.device(), memory, null);
    }
}
