package cryotheatre.vulkan;

import org.joml.Matrix4f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Descriptor set for the vertex-based velocity render pass (velocity.vert / velocity.frag).
 * binding 0 = UBO: view (64) + projection (64) + prevView (64) + prevProjection (64) + screenParams vec4 (16) = 272 bytes.
 */
public final class VelocityPassDescriptorSet implements AutoCloseable {
    private final VulkanContext ctx;
    private final long handle;
    private final long pool;
    private final long uboBuffer;
    private final long uboMemory;
    private ByteBuffer uboMapped;

    /** view(64) + projection(64) + prevView(64) + prevProjection(64) + screenParams vec4(16) = 272 bytes */
    private static final int UBO_SIZE = (4 * 16 + 4) * Float.BYTES;

    public VelocityPassDescriptorSet(VulkanContext ctx) {
        this.ctx = ctx;

        try (MemoryStack stack = stackPush()) {
            long[] ubo = createUbo(ctx, UBO_SIZE);
            uboBuffer = ubo[0];
            uboMemory = ubo[1];

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(1, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(1);

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                    .pPoolSizes(poolSizes)
                    .maxSets(1);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateDescriptorPool(ctx.device(), poolInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create velocity pass descriptor pool.");
            pool = handleBuf.get(0);

            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(pool)
                    .pSetLayouts(stack.longs(sharedLayoutHandle(ctx)));

            handleBuf.clear();
            if (vkAllocateDescriptorSets(ctx.device(), allocInfo, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate velocity pass descriptor set.");
            handle = handleBuf.get(0);

            VkDescriptorBufferInfo.Buffer uboInfo = VkDescriptorBufferInfo.calloc(1, stack)
                    .buffer(uboBuffer)
                    .range(UBO_SIZE);

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(1, stack);
            writes.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(handle).dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1).pBufferInfo(uboInfo);

            vkUpdateDescriptorSets(ctx.device(), writes, null);

            PointerBuffer ppData = stack.mallocPointer(1);
            vkMapMemory(ctx.device(), uboMemory, 0, UBO_SIZE, 0, ppData);
            uboMapped = ppData.getByteBuffer(0, UBO_SIZE);
        }
    }

    /**
     * Upload camera matrices into the mapped UBO.
     * Call this each frame before recording the velocity command buffer.
     */
    public void upload(Matrix4f view, Matrix4f projection, Matrix4f prevView, Matrix4f prevProjection,
                       float screenWidth, float screenHeight) {
        uboMapped.position(0);
        view.get(uboMapped);
        projection.get(uboMapped);
        prevView.get(uboMapped);
        prevProjection.get(uboMapped);
        uboMapped.putFloat(screenWidth);
        uboMapped.putFloat(screenHeight);
        uboMapped.putFloat(0.0f);
        uboMapped.putFloat(0.0f);
        uboMapped.position(0);
    }

    public static long sharedLayoutHandle(VulkanContext ctx) {
        return SharedLayout.get(ctx);
    }

    public long handle() { return handle; }

    private static long[] createUbo(VulkanContext ctx, int size) {
        try (MemoryStack stack = stackPush()) {
            LongBuffer bufHandle = stack.mallocLong(1);
            LongBuffer memHandle = stack.mallocLong(1);

            VkBufferCreateInfo bufInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(size)
                    .usage(VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            vkCreateBuffer(ctx.device(), bufInfo, null, bufHandle);
            long buffer = bufHandle.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.calloc(stack);
            vkGetBufferMemoryRequirements(ctx.device(), buffer, memReqs);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT));
            vkAllocateMemory(ctx.device(), allocInfo, null, memHandle);
            long memory = memHandle.get(0);

            vkBindBufferMemory(ctx.device(), buffer, memory, 0);

            return new long[]{buffer, memory};
        }
    }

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
                        .stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT);

                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create velocity pass descriptor set layout.");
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
        try (MemoryStack stack = stackPush()) {
            vkFreeDescriptorSets(ctx.device(), pool, stack.longs(handle));
        }
        vkDestroyDescriptorPool(ctx.device(), pool, null);
        vkUnmapMemory(ctx.device(), uboMemory);
        vkDestroyBuffer(ctx.device(), uboBuffer, null);
        vkFreeMemory(ctx.device(), uboMemory, null);
        SharedLayout.close(ctx);
    }
}
