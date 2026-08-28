package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK10.vkDestroyShaderModule;

public class ShaderManager implements AutoCloseable {

    private final VulkanContext ctx;
    private final long handle;

    public ShaderManager(VulkanContext ctx, String classpathResource) {
        this.ctx = ctx;

        ByteBuffer code = readResource(classpathResource);

        try (MemoryStack stack = stackPush()) {
            VkShaderModuleCreateInfo createInfo = VkShaderModuleCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO)
                    .pCode(code);

            LongBuffer handleBuf = stack.mallocLong(1);
            int result = vkCreateShaderModule(ctx.device(), createInfo, null, handleBuf);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to create shader module: " + classpathResource + ". VkResult: " + result);
            }

            handle = handleBuf.get(0);
        }
    }

    private static ByteBuffer readResource(String path) {
        try {
            java.nio.file.Path diskPath = java.nio.file.Path.of("src/main/resources" + path);
            byte[] bytes;
            if (java.nio.file.Files.exists(diskPath)) {
                bytes = java.nio.file.Files.readAllBytes(diskPath);
            } else {
                try (InputStream is = ShaderManager.class.getResourceAsStream(path)) {
                    if (is == null) throw new IllegalStateException("Shader not found: " + path);
                    bytes = is.readAllBytes();
                }
            }
            ByteBuffer buf = ByteBuffer.allocateDirect(bytes.length);
            buf.put(bytes).flip();
            return buf;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read shader: " + path, e);
        }
    }

    public long handle() {
        return handle;
    }

    @Override
    public void close() {
        vkDestroyShaderModule(ctx.device(), handle, null);
    }
}
