package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK12.*;

public final class BindlessTextureSet implements AutoCloseable {
    public static final int MAX_TEXTURES = 4096;

    private final VulkanContext ctx;
    private final List<GpuTexture> textures = new ArrayList<>();
    private final long layout;
    private final long pool;
    private final long set;

    public BindlessTextureSet(VulkanContext ctx) {
        if (!ctx.descriptorIndexingSupported()) {
            throw new IllegalStateException("Bindless textures require VK_EXT_descriptor_indexing support");
        }
        this.ctx = ctx;
        this.layout = createLayout();
        this.pool = createPool();
        this.set = allocateSet();
    }

    public int register(GpuTexture texture) {
        int index = textures.size();
        if (index >= MAX_TEXTURES) {
            throw new IllegalStateException("Bindless texture table is full: " + MAX_TEXTURES);
        }
        textures.add(texture);
        update(index, texture);
        return index;
    }

    public void update(int index, GpuTexture texture) {
        if (index < 0 || index >= MAX_TEXTURES) {
            throw new IllegalArgumentException("Bindless texture index out of range: " + index);
        }
        try (MemoryStack stack = stackPush()) {
            VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(texture.imageView())
                    .sampler(texture.sampler());

            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);
            write.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(set)
                    .dstBinding(0)
                    .dstArrayElement(index)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1)
                    .pImageInfo(imageInfo);
            vkUpdateDescriptorSets(ctx.device(), write, null);
        }
    }

    public long layout() { return layout; }
    public long set() { return set; }
    public int count() { return textures.size(); }

    private long createLayout() {
        try (MemoryStack stack = stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer binding = VkDescriptorSetLayoutBinding.calloc(1, stack);
            binding.get(0)
                    .binding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(MAX_TEXTURES)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);

            IntBuffer flags = stack.ints(
                    VK_DESCRIPTOR_BINDING_PARTIALLY_BOUND_BIT |
                            VK_DESCRIPTOR_BINDING_UPDATE_AFTER_BIND_BIT |
                            VK_DESCRIPTOR_BINDING_UPDATE_UNUSED_WHILE_PENDING_BIT
            );
            VkDescriptorSetLayoutBindingFlagsCreateInfo bindingFlags =
                    VkDescriptorSetLayoutBindingFlagsCreateInfo.calloc(stack)
                            .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_BINDING_FLAGS_CREATE_INFO)
                            .pBindingFlags(flags);

            VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                    .pNext(bindingFlags)
                    .flags(VK_DESCRIPTOR_SET_LAYOUT_CREATE_UPDATE_AFTER_BIND_POOL_BIT)
                    .pBindings(binding);

            LongBuffer out = stack.mallocLong(1);
            int result = vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, out);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to create bindless texture layout. VkResult: " + result);
            }
            return out.get(0);
        }
    }

    private long createPool() {
        try (MemoryStack stack = stackPush()) {
            VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(1, stack);
            sizes.get(0).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(MAX_TEXTURES);

            VkDescriptorPoolCreateInfo createInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .flags(VK_DESCRIPTOR_POOL_CREATE_UPDATE_AFTER_BIND_BIT)
                    .pPoolSizes(sizes)
                    .maxSets(1);

            LongBuffer out = stack.mallocLong(1);
            int result = vkCreateDescriptorPool(ctx.device(), createInfo, null, out);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to create bindless texture pool. VkResult: " + result);
            }
            return out.get(0);
        }
    }

    private long allocateSet() {
        try (MemoryStack stack = stackPush()) {
            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(pool)
                    .pSetLayouts(stack.longs(layout));

            LongBuffer out = stack.mallocLong(1);
            int result = vkAllocateDescriptorSets(ctx.device(), allocInfo, out);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to allocate bindless texture set. VkResult: " + result);
            }
            return out.get(0);
        }
    }

    @Override
    public void close() {
        vkDestroyDescriptorPool(ctx.device(), pool, null);
        vkDestroyDescriptorSetLayout(ctx.device(), layout, null);
    }
}
