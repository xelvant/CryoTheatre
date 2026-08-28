package cryotheatre.vulkan;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class ProbeViewProjDescriptorSet implements AutoCloseable {
    private static final int UBO_SIZE = 16 * Float.BYTES;

    private final VulkanContext ctx;
    private final long handle;
    private final long pool;
    private final long uboHandle;
    private final long uboMemory;
    private final ByteBuffer uboMapped;

    public ProbeViewProjDescriptorSet(VulkanContext ctx) {
        this.ctx = ctx;

        try (MemoryStack stack = stackPush()) {
            VkBufferCreateInfo uboInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(UBO_SIZE)
                    .usage(VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            LongBuffer uboHandleBuf = stack.mallocLong(1);
            if (vkCreateBuffer(ctx.device(), uboInfo, null, uboHandleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create probe view-proj UBO.");
            uboHandle = uboHandleBuf.get(0);

            VkMemoryRequirements reqs = VkMemoryRequirements.malloc(stack);
            vkGetBufferMemoryRequirements(ctx.device(), uboHandle, reqs);
            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(reqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(reqs.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT));
            LongBuffer memBuf = stack.mallocLong(1);
            if (vkAllocateMemory(ctx.device(), allocInfo, null, memBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate probe view-proj UBO memory.");
            uboMemory = memBuf.get(0);
            vkBindBufferMemory(ctx.device(), uboHandle, uboMemory, 0);

            PointerBuffer ppData = stack.mallocPointer(1);
            vkMapMemory(ctx.device(), uboMemory, 0, UBO_SIZE, 0, ppData);
            uboMapped = ppData.getByteBuffer(0, UBO_SIZE);

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(1, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(1);

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                    .pPoolSizes(poolSizes)
                    .maxSets(1);
            LongBuffer poolHandleBuf = stack.mallocLong(1);
            if (vkCreateDescriptorPool(ctx.device(), poolInfo, null, poolHandleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create probe view-proj descriptor pool.");
            pool = poolHandleBuf.get(0);

            VkDescriptorSetAllocateInfo dsAllocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(pool)
                    .pSetLayouts(stack.longs(sharedLayoutHandle(ctx)));
            LongBuffer setHandleBuf = stack.mallocLong(1);
            if (vkAllocateDescriptorSets(ctx.device(), dsAllocInfo, setHandleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate probe view-proj descriptor set.");
            handle = setHandleBuf.get(0);

            VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(uboHandle).offset(0).range(UBO_SIZE);
            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);
            write.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1).pBufferInfo(bufferInfo);
            vkUpdateDescriptorSets(ctx.device(), write, null);
        }
    }

    /** Call once before recording each face's draws in captureProbe(). */
    public void update(org.joml.Matrix4f viewProj) {
        viewProj.get(0, uboMapped);
    }

    public long handle() { return handle; }
    public static long sharedLayoutHandle(VulkanContext ctx) { return SharedLayout.get(ctx); }

    private static final class SharedLayout {
        private static long handle = VK_NULL_HANDLE;

        static long get(VulkanContext ctx) {
            if (handle != VK_NULL_HANDLE) return handle;
            try (MemoryStack stack = stackPush()) {
                VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(1, stack);
                bindings.get(0)
                        .binding(0)
                        .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_VERTEX_BIT);

                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create probe view-proj descriptor set layout.");
                handle = handleBuf.get(0);
                return handle;
            }
        }

        static void close(VulkanContext ctx) {
            if (handle != VK_NULL_HANDLE) {
                vkDestroyDescriptorSetLayout(ctx.device(), handle, null);
                handle = VK_NULL_HANDLE;
            }
        }
    }

    @Override
    public void close() {
        vkUnmapMemory(ctx.device(), uboMemory);
        vkDestroyBuffer(ctx.device(), uboHandle, null);
        vkFreeMemory(ctx.device(), uboMemory, null);
        try (MemoryStack stack = stackPush()) {
            vkFreeDescriptorSets(ctx.device(), pool, stack.longs(handle));
        }
        vkDestroyDescriptorPool(ctx.device(), pool, null);
        SharedLayout.close(ctx);
    }
}