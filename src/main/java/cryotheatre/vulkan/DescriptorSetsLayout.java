package cryotheatre.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

/**
 * General-purpose singleton descriptor set: covers every "one instance for the whole renderer"
 * case (Histogram, ToneMap, BrdfLut, Prefilter, Irradiance, Lighting, Transparent, ...).
 * <p>
 * Layouts are cached process-wide by their {@link BindingSpec} list so identical binding
 * shapes share one VkDescriptorSetLayout, same as the old per-class SharedLayout pattern —
 * just keyed generically instead of copy-pasted per file.
 * <p>
 * NOT for the chunked per-object case (DescriptorSets, ProbeCaptureDescriptorSets) — those
 * pool hundreds of sets and want a different lifetime/growth story. See ChunkedDescriptorSets
 * for that.
 */
public final class DescriptorSetsLayout implements AutoCloseable {



    /** Describes one binding slot. Order in the list you construct with = binding index order,
     *  but binding() lets you also write out of order / skip around if needed. */
    public record BindingSpec(int binding, int descriptorType, int stageFlags, int count) {
        public BindingSpec(int binding, int descriptorType, int stageFlags) {
            this(binding, descriptorType, stageFlags, 1);
        }
    }

    private final VulkanContext ctx;
    private final long handle;
    private final long pool;
    private final List<BindingSpec> spec;
    private long ownedSampler = VK_NULL_HANDLE; // optional, see withOwnedSampler()

    private DescriptorSetsLayout(VulkanContext ctx, List<BindingSpec> spec) {
        this.ctx = ctx;
        this.spec = spec;

        try (MemoryStack stack = stackPush()) {
            // POOL SIZES — collapse duplicate descriptor types (a spec can list the same
            // type on multiple bindings; Vulkan pool sizes should sum them).
            Map<Integer, Integer> countsByType = new HashMap<>();
            for (BindingSpec b : spec) {
                countsByType.merge(b.descriptorType(), b.count(), Integer::sum);
            }

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(countsByType.size(), stack);
            int i = 0;
            for (Map.Entry<Integer, Integer> e : countsByType.entrySet()) {
                poolSizes.get(i).type(e.getKey()).descriptorCount(e.getValue());
                i++;
            }

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT)
                    .pPoolSizes(poolSizes)
                    .maxSets(1);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateDescriptorPool(ctx.device(), poolInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create descriptor pool.");
            pool = handleBuf.get(0);

            long layout = LayoutCache.get(ctx, spec);

            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(pool)
                    .pSetLayouts(stack.longs(layout));

            handleBuf.clear();
            if (vkAllocateDescriptorSets(ctx.device(), allocInfo, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate descriptor set.");
            handle = handleBuf.get(0);
        }
    }

    /** Start building a descriptor set with the given binding layout. */
    public static Writer builder(VulkanContext ctx, List<BindingSpec> spec) {
        return new Writer(new DescriptorSetsLayout(ctx, spec));
    }

    /** Fluent write API — chain .image()/.buffer() calls per binding, then .build(). */
    public static final class Writer {
        private final DescriptorSetsLayout target;
        private final java.util.List<Runnable> pendingWrites = new java.util.ArrayList<>();
        // We defer actual VkWriteDescriptorSet construction to build() so all writes share one stack frame/array.
        private final java.util.List<WriteEntry> entries = new java.util.ArrayList<>();

        private record WriteEntry(int binding, int type, Long imageView, Long sampler, Integer imageLayout,
                                  Long buffer, Long offset, Long range) {}

        private Writer(DescriptorSetsLayout target) { this.target = target; }

        public Writer image(int binding, int descriptorType, long imageView, long sampler, int imageLayout) {
            entries.add(new WriteEntry(binding, descriptorType, imageView, sampler, imageLayout, null, null, null));
            return this;
        }

        /** Storage image / input attachment with no sampler. */
        public Writer image(int binding, int descriptorType, long imageView, int imageLayout) {
            entries.add(new WriteEntry(binding, descriptorType, imageView, null, imageLayout, null, null, null));
            return this;
        }

        public Writer buffer(int binding, int descriptorType, long buffer, long offset, long range) {
            entries.add(new WriteEntry(binding, descriptorType, null, null, null, buffer, offset, range));
            return this;
        }

        /** Attach a sampler this descriptor set should own and destroy on close() (e.g. Histogram/ToneMap's private nearest sampler). */
        public Writer withOwnedSampler(long sampler) {
            target.ownedSampler = sampler;
            return this;
        }

        public DescriptorSetsLayout build() {
            try (MemoryStack stack = stackPush()) {
                VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(entries.size(), stack);
                for (int i = 0; i < entries.size(); i++) {
                    WriteEntry e = entries.get(i);
                    VkWriteDescriptorSet w = writes.get(i)
                            .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                            .dstSet(target.handle).dstBinding(e.binding())
                            .descriptorType(e.type())
                            .descriptorCount(1);
                    if (e.buffer() != null) {
                        VkDescriptorBufferInfo.Buffer bufInfo = VkDescriptorBufferInfo.calloc(1, stack)
                                .buffer(e.buffer()).offset(e.offset()).range(e.range());
                        w.pBufferInfo(bufInfo);
                    } else {
                        VkDescriptorImageInfo.Buffer imgInfo = VkDescriptorImageInfo.calloc(1, stack)
                                .imageView(e.imageView())
                                .imageLayout(e.imageLayout());
                        if (e.sampler() != null) imgInfo.sampler(e.sampler());
                        w.pImageInfo(imgInfo);
                    }
                }
                vkUpdateDescriptorSets(target.ctx.device(), writes, null);
            }
            return target;
        }
    }

    public long handle() { return handle; }
    public static long layoutHandle(VulkanContext ctx, List<BindingSpec> spec) { return LayoutCache.get(ctx, spec); }

    /** Process-wide layout cache keyed by binding spec — replaces the old per-class SharedLayout. */
    private static final class LayoutCache {
        private static final Map<List<BindingSpec>, Long> cache = new HashMap<>();
        private static final Map<List<BindingSpec>, Integer> refCounts = new HashMap<>();

        static long get(VulkanContext ctx, List<BindingSpec> spec) {
            Long existing = cache.get(spec);
            if (existing != null) {
                refCounts.merge(spec, 1, Integer::sum);
                return existing;
            }
            try (MemoryStack stack = stackPush()) {
                VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(spec.size(), stack);
                for (int i = 0; i < spec.size(); i++) {
                    BindingSpec b = spec.get(i);
                    bindings.get(i)
                            .binding(b.binding())
                            .descriptorType(b.descriptorType())
                            .descriptorCount(b.count())
                            .stageFlags(b.stageFlags());
                }
                VkDescriptorSetLayoutCreateInfo createInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                        .pBindings(bindings);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateDescriptorSetLayout(ctx.device(), createInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create descriptor set layout.");
                long handle = handleBuf.get(0);
                cache.put(spec, handle);
                refCounts.put(spec, 1);
                return handle;
            }
        }

        static void release(VulkanContext ctx, List<BindingSpec> spec) {
            Integer count = refCounts.get(spec);
            if (count == null) return;
            if (count <= 1) {
                Long handle = cache.remove(spec);
                refCounts.remove(spec);
                if (handle != null) vkDestroyDescriptorSetLayout(ctx.device(), handle, null);
            } else {
                refCounts.put(spec, count - 1);
            }
        }
    }

    @Override
    public void close() {
        try (MemoryStack stack = stackPush()) {
            vkFreeDescriptorSets(ctx.device(), pool, stack.longs(handle));
        }
        vkDestroyDescriptorPool(ctx.device(), pool, null);
        if (ownedSampler != VK_NULL_HANDLE) {
            vkDestroySampler(ctx.device(), ownedSampler, null);
        }
        LayoutCache.release(ctx, spec);
    }
}