package cryotheatre.vulkan;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

public final class VolumetricUniformBuffer implements AutoCloseable {
    // mat4 invViewProj(64) + vec3 cameraPos+pad(16) + vec3 lightDir+intensity(16)
    // + vec3 lightColor+fogDensity(16) + vec3 froxelDim+nearPlane(16) + farPlane+scatteringG+spotCount+pad(16)
    public static final int BYTE_SIZE = 64 + 16 + 16 + 16 + 16 + 16;

    private final VulkanContext ctx;
    private final long handle;
    private final long memory;
    private final ByteBuffer mapped;

    public VolumetricUniformBuffer(VulkanContext ctx) {
        this.ctx = ctx;
        try (MemoryStack stack = stackPush()) {
            VkBufferCreateInfo createInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(BYTE_SIZE)
                    .usage(VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateBuffer(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create volumetric UBO.");
            handle = handleBuf.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
            vkGetBufferMemoryRequirements(ctx.device(), handle, memReqs);
            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReqs.size())
                    .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT));
            LongBuffer memBuf = stack.mallocLong(1);
            if (vkAllocateMemory(ctx.device(), allocInfo, null, memBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate volumetric UBO memory.");
            memory = memBuf.get(0);
            vkBindBufferMemory(ctx.device(), handle, memory, 0);

            PointerBuffer ppData = stack.mallocPointer(1);
            vkMapMemory(ctx.device(), memory, 0, BYTE_SIZE, 0, ppData);
            mapped = ppData.getByteBuffer(0, BYTE_SIZE);
        }
    }

    public void update(Matrix4f invViewProj, Vector3f cameraPos, Vector3f lightDir, float lightIntensity,
                       Vector3f lightColor, float fogDensity, Vector3f froxelDim,
                       float nearPlane, float farPlane, float scatteringG, int spotLightCount) {
        invViewProj.get(0, mapped);
        mapped.putFloat(64, cameraPos.x);
        mapped.putFloat(68, cameraPos.y);
        mapped.putFloat(72, cameraPos.z);
        // 76 = pad
        mapped.putFloat(80, lightDir.x);
        mapped.putFloat(84, lightDir.y);
        mapped.putFloat(88, lightDir.z);
        mapped.putFloat(92, lightIntensity);
        mapped.putFloat(96, lightColor.x);
        mapped.putFloat(100, lightColor.y);
        mapped.putFloat(104, lightColor.z);
        mapped.putFloat(108, fogDensity);
        mapped.putFloat(112, froxelDim.x);
        mapped.putFloat(116, froxelDim.y);
        mapped.putFloat(120, froxelDim.z);
        mapped.putFloat(124, nearPlane);
        mapped.putFloat(128, farPlane);
        mapped.putFloat(132, scatteringG);
        mapped.putInt(136, spotLightCount);
        // 140-143 = pad
    }

    public long handle() { return handle; }

    @Override
    public void close() {
        vkUnmapMemory(ctx.device(), memory);
        vkDestroyBuffer(ctx.device(), handle, null);
        vkFreeMemory(ctx.device(), memory, null);
    }
}