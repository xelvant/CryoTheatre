package cryotheatre.vulkan;

import cryotheatre.main.Iteration;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.LinkedHashSet;
import java.util.Set;

import static cryotheatre.main.Iteration.engineName;
import static org.lwjgl.glfw.GLFWVulkan.glfwCreateWindowSurface;
import static org.lwjgl.glfw.GLFWVulkan.glfwGetRequiredInstanceExtensions;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.EXTDebugUtils.VK_EXT_DEBUG_UTILS_EXTENSION_NAME;
import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.KHRSurface.vkGetPhysicalDeviceSurfacePresentModesKHR;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.KHRSwapchain.vkGetSwapchainImagesKHR;
import static org.lwjgl.vulkan.VK12.*;

public class VulkanContext implements AutoCloseable {

    // STATIC CALLS ----------------------------------------------------------------------------------------------------

    private static final String VALIDATION_LAYER = "VK_LAYER_KHRONOS_validation";
    private static final boolean VALIDATION_REQUESTED = Boolean.getBoolean("cryotheatre.validation");

    // CLASSES ---------------------------------------------------------------------------------------------------------

    private final Iteration engine;
    private DepthBuffer depthBuffer;
    public final DepthBuffer gBufferDepth;
    private MsaaColorBuffer msaaColorBuffer;
    public final GBuffer gBuffer;
    public FrameBuffers frameBuffers;

    // VULKAN CALLS ----------------------------------------------------------------------------------------------------

    private final VkInstance instance;
    private final VkPhysicalDevice physicalDevice;
    private final QueueFamilyIndices queueFamilies;
    private final SwapchainSupportDetails swapchainSupport;
    private final VkDevice device;
    private final VkQueue graphicsQueue;
    private final VkQueue presentQueue;
    private boolean descriptorIndexingSupported;
    private final long swapchain;
    private final long[] swapchainImages;
    private final long[] swapchainImageViews;
    private final int swapchainImageFormat;
    private final int swapchainExtentWidth;
    private final int swapchainExtentHeight;
    private final long commandPool;

    // VARIABLES -------------------------------------------------------------------------------------------------------

    private final long surface;
    private final boolean validationEnabled;
    private boolean closed;
    private static long renderPassHandle;
    private static long transparentRenderPassHandle;
    private static long toneMapRenderPassHandle;
    private static long toneMapDirectRenderPassHandle;
    private long[] toneMapDirectFramebuffers;
    private static long cubemapConversionRenderPassHandle;
    private static long volumetricRenderPass = VK_NULL_HANDLE;

    public static final int MAX_FRAMES_IN_FLIGHT = 2;
    public int msaaSamples;
    public final long[] commandBuffers;
    private long transparentFramebuffer;

    private long[] momentImages = new long[4];
    private long[] momentImageMemories = new long[4];
    private long[] momentImageViews = new long[4];
    private long revealImage;
    private long revealImageMemory;
    private long revealImageView;
    private long colorAccumImage;
    private long colorAccumImageMemory;
    private long colorAccumImageView;
    private long hdrColorImage;
    private long hdrColorImageMemory;
    private long hdrColorImageView;
    private long volumetricOutputImage;
    private long volumetricOutputImageMemory;
    private long volumetricOutputImageView;
    private long volumetricFramebuffer;
    private long[] toneMapFramebuffers;
    private long ldrColorImage;
    private long ldrColorImageMemory;
    private long ldrColorImageView;
    private static long fxaaRenderPassHandle;
    private long[] fxaaFramebuffers;
    private static long uiRenderPassHandle;
    private long[] uiFramebuffers;

    private long objectIdImage;
    private long objectIdImageMemory;
    private long objectIdImageView;
    private long outlineColorImage;
    private long outlineColorImageMemory;
    private long outlineColorImageView;
    private static long outlineRenderPassHandle;
    private long outlineFramebuffer;

    private long histogramBuffer, histogramBufferMemory;
    private long luminanceBuffer, luminanceBufferMemory;

    // POST-PROCESSING --------------------------------------------------------------------------------------------------
    private long velocityImage, velocityImageMemory, velocityImageView;
    private long velocityDepthImage, velocityDepthMemory, velocityDepthView;
    private static long velocityRenderPassHandle;
    private long velocityFramebuffer;
    private long reconstructedVelocityImage, reconstructedVelocityMemory, reconstructedVelocityView;
    private long tileMaxVelocityImage, tileMaxVelocityMemory, tileMaxVelocityView;
    private long dilatedVelocityImage, dilatedVelocityMemory, dilatedVelocityView;
    private long ssaoImage, ssaoImageMemory, ssaoImageView;
    private long ssaoBlurImage, ssaoBlurImageMemory, ssaoBlurImageView;
    private long taaOutputImage, taaOutputImageMemory, taaOutputImageView;
    private long[][] taaHistoryImage = new long[MAX_FRAMES_IN_FLIGHT][2];
    private long[][] taaHistoryImageMemory = new long[MAX_FRAMES_IN_FLIGHT][2];
    private long[][] taaHistoryImageView = new long[MAX_FRAMES_IN_FLIGHT][2];
    private static long taaRenderPassHandle;
    private long[][] taaFramebuffers = new long[MAX_FRAMES_IN_FLIGHT][2];
    private Buffer occlusionReadbackBuffer;

    // INIT ------------------------------------------------------------------------------------------------------------

    public VulkanContext(Iteration engine) {

        this.engine = engine;

        validationEnabled = VALIDATION_REQUESTED && isValidationLayerSupported();
        if (VALIDATION_REQUESTED && !validationEnabled) {
            System.out.println("Vulkan validation layer was requested but not found; continuing without it.");
        } else if (!VALIDATION_REQUESTED) {
            System.out.println("Vulkan validation layer disabled. Enable with -Dcryotheatre.validation=true.");
        }

        instance = createInstance();
        surface = createSurface(engine.window);
        physicalDevice = pickPhysicalDevice();
        queueFamilies = findQueueFamilies(physicalDevice);
        swapchainSupport = querySwapchainSupport(physicalDevice);
        device = createLogicalDevice();
        commandPool = createCommandPool();
        graphicsQueue = getDeviceQueue(queueFamilies.graphicsFamily());
        presentQueue = getDeviceQueue(queueFamilies.presentFamily());
        SwapchainBundle swapchainBundle = createSwapchain();
        swapchain = swapchainBundle.handle();
        swapchainImages = swapchainBundle.images();
        swapchainImageFormat = swapchainBundle.imageFormat();
        swapchainExtentWidth = swapchainBundle.extentWidth();
        swapchainExtentHeight = swapchainBundle.extentHeight();
        swapchainImageViews = createSwapchainImageViews();

        msaaSamples = maxUsableSampleCount();
        gBufferDepth = new DepthBuffer(VK_SAMPLE_COUNT_1_BIT);
        createMomentBuffers();
        createVolumetricOutputBuffer();
        createVolumetricRenderPass();
        createHdrColorBuffer();
        createExposureBuffers();
        generateRenderPass(msaaSamples);
        generateTransparentRenderPass();
        generateToneMapRenderPass();
        createLdrColorBuffer();
        generateFxaaRenderPass();
        generateUiRenderPass();
        generateToneMapDirectRenderPass();
        commandBuffers = createCommandBuffers();
        this.depthBuffer = new DepthBuffer();
        msaaColorBuffer = new MsaaColorBuffer(this, msaaSamples);
        gBuffer = new GBuffer();
        frameBuffers = new FrameBuffers(msaaColorBuffer, depthBuffer, gBuffer);
        createTransparentFramebuffers();
        createToneMapFramebuffers();
        createToneMapDirectFramebuffers();
        createVolumetricFramebuffer();
        createFxaaFramebuffers();
        createUiFramebuffers();
        createOutlineColorBuffer();
        createOutlineRenderPass();
        createOutlineFramebuffer();

        createVelocityBuffer();
        createVelocityDepthBuffer();
        generateVelocityRenderPass();
        createVelocityFramebuffer();
        createReconstructedVelocityBuffer();
        createTileMaxVelocityBuffer();
        createDilatedVelocityBuffer();
        createSsaoBuffers();
        createTaaOutputBuffer();
        createTaaHistoryBuffers();
        createOcclusionReadback();
        generateTaaRenderPass();
        createTaaFramebuffers();

        printSelectedPhysicalDevice();
    }

    // CALLER METHODS --------------------------------------------------------------------------------------------------

    private long createSurface(Window window) {
        try (MemoryStack stack = stackPush()) {
            LongBuffer surfacePointer = stack.longs(0);
            glfwCreateWindowSurface(instance, window.getHandle(), null, surfacePointer);
            return surfacePointer.get(0);
        }
    }
    private static boolean isValidationLayerSupported() {
        try (MemoryStack stack = stackPush()) {
            IntBuffer layerCount = stack.ints(0);
            vkEnumerateInstanceLayerProperties(layerCount, null);
            VkLayerProperties.Buffer layers = VkLayerProperties.malloc(layerCount.get(0), stack);
            vkEnumerateInstanceLayerProperties(layerCount, layers);
            for (int i = 0; i < layers.capacity(); i++) {
                if (VALIDATION_LAYER.equals(layers.get(i).layerNameString())) {
                    return true;
                }
            }
            return false;
        }
    }
    private VkInstance createInstance() {
        try (MemoryStack stack = stackPush()) {
            VkApplicationInfo appInfo = VkApplicationInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_APPLICATION_INFO)
                    .pApplicationName(stack.UTF8(engineName))
                    .applicationVersion(VK_MAKE_VERSION(0, 1, 0))
                    .pEngineName(stack.UTF8(engineName))
                    .engineVersion(VK_MAKE_VERSION(0, 1, 0))
                    .apiVersion(VK_API_VERSION_1_2);

            PointerBuffer requiredExtensions = glfwGetRequiredInstanceExtensions();

            PointerBuffer enabledExtensions = stack.mallocPointer(requiredExtensions.remaining() + (validationEnabled ? 1 : 0));
            enabledExtensions.put(requiredExtensions);
            if (validationEnabled) {
                enabledExtensions.put(stack.UTF8(VK_EXT_DEBUG_UTILS_EXTENSION_NAME));
            }
            enabledExtensions.flip();

            VkInstanceCreateInfo createInfo = VkInstanceCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO)
                    .pApplicationInfo(appInfo)
                    .ppEnabledExtensionNames(enabledExtensions);

            if (validationEnabled) {
                createInfo.ppEnabledLayerNames(stack.pointers(stack.UTF8(VALIDATION_LAYER)));
            }
            PointerBuffer instancePointer = stack.mallocPointer(1);
            vkCreateInstance(createInfo, null, instancePointer);
            return new VkInstance(instancePointer.get(0), createInfo);
        }
    }
    private VkPhysicalDevice pickPhysicalDevice() {
        try (MemoryStack stack = stackPush()) {
            IntBuffer deviceCount = stack.ints(0);
            vkEnumeratePhysicalDevices(instance, deviceCount, null);
            int count = deviceCount.get(0);
            if (count == 0) {
                throw new IllegalStateException("No Vulkan-capable GPU found.");
            }
            PointerBuffer devices = stack.mallocPointer(count);
            vkEnumeratePhysicalDevices(instance, deviceCount, devices);
            for (int i = 0; i < count; i++) {
                VkPhysicalDevice device = new VkPhysicalDevice(devices.get(i), instance);
                if (isDeviceSuitable(device)) {
                    return device;
                }
            }
            throw new IllegalStateException("No Vulkan physical device supports both graphics and present queues.");
        }
    }
    private boolean isDeviceSuitable(VkPhysicalDevice device) {
        QueueFamilyIndices indices = findQueueFamilies(device);
        SwapchainSupportDetails support = querySwapchainSupport(device);
        try (MemoryStack stack = stackPush()) {
            VkPhysicalDeviceFeatures features = VkPhysicalDeviceFeatures.malloc(stack);
            vkGetPhysicalDeviceFeatures(device, features);
            return indices.isComplete() && support.isUsable() && features.fillModeNonSolid();
        }
    }
    private boolean supportsDeviceExtension(VkPhysicalDevice device, String extensionName) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer count = stack.ints(0);
            vkEnumerateDeviceExtensionProperties(device, (ByteBuffer) null, count, null);
            VkExtensionProperties.Buffer extensions = VkExtensionProperties.malloc(count.get(0), stack);
            vkEnumerateDeviceExtensionProperties(device, (ByteBuffer) null, count, extensions);
            for (int i = 0; i < extensions.capacity(); i++) {
                if (extensionName.equals(extensions.get(i).extensionNameString())) return true;
            }
            return false;
        }
    }
    private QueueFamilyIndices findQueueFamilies(VkPhysicalDevice device) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer queueFamilyCount = stack.ints(0);
            vkGetPhysicalDeviceQueueFamilyProperties(device, queueFamilyCount, null);
            VkQueueFamilyProperties.Buffer queueFamilies = VkQueueFamilyProperties.malloc(queueFamilyCount.get(0), stack);
            vkGetPhysicalDeviceQueueFamilyProperties(device, queueFamilyCount, queueFamilies);
            Integer graphicsFamily = null;
            Integer presentFamily = null;
            for (int i = 0; i < queueFamilies.capacity(); i++) {
                if (graphicsFamily == null && (queueFamilies.get(i).queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0) {
                    graphicsFamily = i;
                }
                IntBuffer presentSupported = stack.ints(0);
                vkGetPhysicalDeviceSurfaceSupportKHR(device, i, surface, presentSupported);
                if (presentFamily == null && presentSupported.get(0) == 1) {
                    presentFamily = i;
                }
                if (graphicsFamily != null && presentFamily != null) {
                    break;
                }
            }
            return new QueueFamilyIndices(graphicsFamily, presentFamily);
        }
    }
    private SwapchainSupportDetails querySwapchainSupport(VkPhysicalDevice device) {
        try (MemoryStack stack = stackPush()) {
            VkSurfaceCapabilitiesKHR capabilities = VkSurfaceCapabilitiesKHR.malloc(stack);
            vkGetPhysicalDeviceSurfaceCapabilitiesKHR(device, surface, capabilities);
            IntBuffer formatCount = stack.ints(0);
            vkGetPhysicalDeviceSurfaceFormatsKHR(device, surface, formatCount, null);
            VkSurfaceFormatKHR.Buffer formats = VkSurfaceFormatKHR.malloc(formatCount.get(0), stack);
            if (formatCount.get(0) > 0) {
                vkGetPhysicalDeviceSurfaceFormatsKHR(device, surface, formatCount, formats);
            }
            IntBuffer presentModeCount = stack.ints(0);
            vkGetPhysicalDeviceSurfacePresentModesKHR(device, surface, presentModeCount, null);
            IntBuffer presentModes = stack.mallocInt(presentModeCount.get(0));
            if (presentModeCount.get(0) > 0) {
                vkGetPhysicalDeviceSurfacePresentModesKHR(device, surface, presentModeCount, presentModes);
            }
            return new SwapchainSupportDetails(
                    capabilities.minImageCount(),
                    capabilities.maxImageCount(),
                    capabilities.currentExtent().width(),
                    capabilities.currentExtent().height(),
                    formatCount.get(0),
                    presentModeCount.get(0)
            );
        }
    }
    private VkDevice createLogicalDevice() {
        try (MemoryStack stack = stackPush()) {

            Set<Integer> uniqueQueueFamilies = new LinkedHashSet<>();
            uniqueQueueFamilies.add(queueFamilies.graphicsFamily());
            uniqueQueueFamilies.add(queueFamilies.presentFamily());

            FloatBuffer queuePriority = stack.floats(1.0f);

            VkDeviceQueueCreateInfo.Buffer queueCreateInfos =
                    VkDeviceQueueCreateInfo.calloc(uniqueQueueFamilies.size(), stack);

            int queueCreateInfoIndex = 0;

            for (int queueFamily : uniqueQueueFamilies) {
                queueCreateInfos.get(queueCreateInfoIndex)
                        .sType(VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO)
                        .queueFamilyIndex(queueFamily)
                        .pQueuePriorities(queuePriority);
                queueCreateInfoIndex++;
            }

            VkPhysicalDeviceFeatures deviceFeatures =
                    VkPhysicalDeviceFeatures.calloc(stack);

            deviceFeatures.fillModeNonSolid(true);
            deviceFeatures.independentBlend(true);

            descriptorIndexingSupported = supportsDeviceExtension(physicalDevice, "VK_EXT_descriptor_indexing");
            PointerBuffer extensions = descriptorIndexingSupported
                    ? stack.pointers(stack.UTF8(VK_KHR_SWAPCHAIN_EXTENSION_NAME), stack.UTF8("VK_EXT_descriptor_indexing"))
                    : stack.pointers(stack.UTF8(VK_KHR_SWAPCHAIN_EXTENSION_NAME));
            System.out.println("descriptor indexing supported = " + descriptorIndexingSupported);

            VkPhysicalDeviceMultiviewFeatures multiviewFeatures = VkPhysicalDeviceMultiviewFeatures.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MULTIVIEW_FEATURES)
                    .multiview(true);

            long featureChain = multiviewFeatures.address();
            if (descriptorIndexingSupported) {
                VkPhysicalDeviceDescriptorIndexingFeatures descriptorIndexingFeatures = VkPhysicalDeviceDescriptorIndexingFeatures.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DESCRIPTOR_INDEXING_FEATURES)
                        .shaderSampledImageArrayNonUniformIndexing(true)
                        .runtimeDescriptorArray(true)
                        .descriptorBindingPartiallyBound(true)
                        .descriptorBindingSampledImageUpdateAfterBind(true)
                        .pNext(featureChain);
                featureChain = descriptorIndexingFeatures.address();
            }

            VkDeviceCreateInfo createInfo = VkDeviceCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO)
                    .pNext(featureChain)
                    .pQueueCreateInfos(queueCreateInfos)
                    .pEnabledFeatures(deviceFeatures)
                    .ppEnabledExtensionNames(extensions);

            PointerBuffer devicePointer = stack.mallocPointer(1);
            int result = vkCreateDevice(physicalDevice, createInfo, null, devicePointer);

            System.out.println("vkCreateDevice result = " + result);
            System.out.println("device ptr = " + devicePointer.get(0));

            if (result != VK_SUCCESS) {
                throw new RuntimeException("vkCreateDevice failed: " + result);
            }
            return new VkDevice(
                    devicePointer.get(0),
                    physicalDevice,
                    createInfo
            );
        }
    }
    private long createCommandPool() {
        try (MemoryStack stack = stackPush()) {
            VkCommandPoolCreateInfo createInfo = VkCommandPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO)
                    .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                    .queueFamilyIndex(queueFamilies.graphicsFamily());

            LongBuffer handleBuf = stack.mallocLong(1);
            vkCreateCommandPool(device, createInfo, null, handleBuf);
            return handleBuf.get(0);
        }
    }
    private VkQueue getDeviceQueue(int queueFamily) {
        try (MemoryStack stack = stackPush()) {
            PointerBuffer queuePointer = stack.mallocPointer(1);
            org.lwjgl.vulkan.VK12.vkGetDeviceQueue(device, queueFamily, 0, queuePointer);
            return new VkQueue(queuePointer.get(0), device);
        }
    }
    private SwapchainBundle createSwapchain() {
        try (MemoryStack stack = stackPush()) {
            SwapchainChoice choice = chooseSwapchainChoice(stack);
            int imageCount = swapchainSupport.minImageCount() + 1;
            if (swapchainSupport.maxImageCount() > 0 && imageCount > swapchainSupport.maxImageCount()) {
                imageCount = swapchainSupport.maxImageCount();
            }
            VkSwapchainCreateInfoKHR createInfo = VkSwapchainCreateInfoKHR.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR)
                    .surface(surface)
                    .minImageCount(imageCount)
                    .imageFormat(choice.format())
                    .imageColorSpace(choice.colorSpace())
                    .imageExtent(extent -> extent
                            .width(choice.extentWidth())
                            .height(choice.extentHeight()))
                    .imageArrayLayers(1)
                    .imageUsage(VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT)
                    .preTransform(choice.currentTransform())
                    .compositeAlpha(VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR)
                    .presentMode(choice.presentMode())
                    .clipped(true)
                    .oldSwapchain(VK_NULL_HANDLE);

            if (!queueFamilies.graphicsFamily().equals(queueFamilies.presentFamily())) {
                createInfo.imageSharingMode(VK_SHARING_MODE_CONCURRENT)
                        .pQueueFamilyIndices(stack.ints(queueFamilies.graphicsFamily(), queueFamilies.presentFamily()));
            } else {
                createInfo.imageSharingMode(VK_SHARING_MODE_EXCLUSIVE);
            }
            LongBuffer swapchainPointer = stack.longs(VK_NULL_HANDLE);
            vkCreateSwapchainKHR(device, createInfo, null, swapchainPointer);
            long createdSwapchain = swapchainPointer.get(0);
            IntBuffer actualImageCount = stack.ints(0);
            vkGetSwapchainImagesKHR(device, createdSwapchain, actualImageCount, null);
            LongBuffer images = stack.mallocLong(actualImageCount.get(0));
            vkGetSwapchainImagesKHR(device, createdSwapchain, actualImageCount, images);
            long[] imageHandles = new long[actualImageCount.get(0)];
            for (int i = 0; i < imageHandles.length; i++) {
                imageHandles[i] = images.get(i);
            }
            return new SwapchainBundle(
                    createdSwapchain,
                    imageHandles,
                    choice.format(),
                    choice.extentWidth(),
                    choice.extentHeight()
            );
        }
    }
    private SwapchainChoice chooseSwapchainChoice(MemoryStack stack) {
        VkSurfaceCapabilitiesKHR capabilities = VkSurfaceCapabilitiesKHR.malloc(stack);
        vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physicalDevice, surface, capabilities);
        IntBuffer formatCount = stack.ints(0);
        vkGetPhysicalDeviceSurfaceFormatsKHR(physicalDevice, surface, formatCount, null);
        VkSurfaceFormatKHR.Buffer formats = VkSurfaceFormatKHR.malloc(formatCount.get(0), stack);
        vkGetPhysicalDeviceSurfaceFormatsKHR(physicalDevice, surface, formatCount, formats);
        VkSurfaceFormatKHR chosenFormat = formats.get(0);
        for (int i = 0; i < formats.capacity(); i++) {
            VkSurfaceFormatKHR candidate = formats.get(i);
            if (candidate.format() == VK_FORMAT_B8G8R8A8_SRGB
                    && candidate.colorSpace() == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
                chosenFormat = candidate;
                break;
            }
        }
        IntBuffer presentModeCount = stack.ints(0);
        vkGetPhysicalDeviceSurfacePresentModesKHR(physicalDevice, surface, presentModeCount, null);
        IntBuffer presentModes = stack.mallocInt(presentModeCount.get(0));
        vkGetPhysicalDeviceSurfacePresentModesKHR(physicalDevice, surface, presentModeCount, presentModes);
        int chosenPresentMode = VK_PRESENT_MODE_FIFO_KHR;
        for (int i = 0; i < presentModes.capacity(); i++) {
            if (presentModes.get(i) == VK_PRESENT_MODE_FIFO_KHR) {
                chosenPresentMode = VK_PRESENT_MODE_FIFO_KHR;
                break;
            }
        }
        int extentWidth = capabilities.currentExtent().width();
        int extentHeight = capabilities.currentExtent().height();
        if (extentWidth == 0xFFFFFFFF) {
            extentWidth = clamp(engine.window.getWidth(), capabilities.minImageExtent().width(), capabilities.maxImageExtent().width());
            extentHeight = clamp(engine.window.getHeight(), capabilities.minImageExtent().height(), capabilities.maxImageExtent().height());
        }
        return new SwapchainChoice(
                chosenFormat.format(),
                chosenFormat.colorSpace(),
                chosenPresentMode,
                extentWidth,
                extentHeight,
                capabilities.currentTransform()
        );
    }
    private long[] createSwapchainImageViews() {
        long[] imageViews = new long[swapchainImages.length];

        try (MemoryStack stack = stackPush()) {
            LongBuffer imageViewPointer = stack.mallocLong(1);
            for (int i = 0; i < swapchainImages.length; i++) {
                imageViewPointer.clear();
                VkImageViewCreateInfo createInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(swapchainImages[i])
                        .viewType(VK_IMAGE_VIEW_TYPE_2D)
                        .format(swapchainImageFormat)
                        .components(components -> components
                                .r(VK_COMPONENT_SWIZZLE_IDENTITY)
                                .g(VK_COMPONENT_SWIZZLE_IDENTITY)
                                .b(VK_COMPONENT_SWIZZLE_IDENTITY)
                                .a(VK_COMPONENT_SWIZZLE_IDENTITY))
                        .subresourceRange(range -> range
                                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                .baseMipLevel(0)
                                .levelCount(1)
                                .baseArrayLayer(0)
                                .layerCount(1));

                vkCreateImageView(device, createInfo, null, imageViewPointer);
                imageViews[i] = imageViewPointer.get(0);
            }
        }
        return imageViews;
    }
    public VkCommandBuffer beginSingleTimeCommands() {
        try (MemoryStack stack = stackPush()) {
            VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO)
                    .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                    .commandPool(commandPool)
                    .commandBufferCount(1);
            PointerBuffer pBuffer = stack.mallocPointer(1);
            vkAllocateCommandBuffers(device, allocInfo, pBuffer);
            VkCommandBuffer cmd = new VkCommandBuffer(pBuffer.get(0), device);
            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO)
                    .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
            vkBeginCommandBuffer(cmd, beginInfo);
            return cmd;
        }
    }
    public void endSingleTimeCommands(VkCommandBuffer cmd) {
        try (MemoryStack stack = stackPush()) {
            vkEndCommandBuffer(cmd);

            VkFenceCreateInfo fenceInfo = VkFenceCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FENCE_CREATE_INFO);
            LongBuffer pFence = stack.mallocLong(1);
            vkCreateFence(device, fenceInfo, null, pFence);
            long fence = pFence.get(0);

            VkSubmitInfo submitInfo = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .pCommandBuffers(stack.pointers(cmd));
            vkQueueSubmit(graphicsQueue, submitInfo, fence);

            vkWaitForFences(device, fence, true, Long.MAX_VALUE);
            vkDestroyFence(device, fence, null);

            vkFreeCommandBuffers(device, commandPool, cmd);
        }
    }

    /**
     * Reads the object ID and world position at a viewport pixel from the G-buffer.
     * Must be called after the frame's command buffers have been submitted (e.g. on a click,
     * between frames). Returns {objectId, worldX, worldY, worldZ}, or null when the pixel is
     * out of range. objectId == 0 means empty space.
     */
    public float[] readPickPixel(int x, int y) {
        try (MemoryStack stack = stackPush()) {
        int w = swapchainExtentWidth();
        int h = swapchainExtentHeight();
        if (x < 0 || y < 0 || x >= w || y >= h) return null;

        long posBytes = (long) w * h * 16;
        long idBytes = (long) w * h * 4;

        try (Buffer posBuffer = new Buffer(this, posBytes, VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
             Buffer idBuffer = new Buffer(this, idBytes, VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {

            VkCommandBuffer cmd = beginSingleTimeCommands();

            // POSITION ends the frame in SHADER_READ_ONLY_OPTIMAL (input to lighting/volumetric)
            transitionImageLayout(cmd, gBuffer.positionImage(), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_ASPECT_COLOR_BIT);
            copyImageToBuffer(cmd, gBuffer.positionImage(), posBuffer.handle(), w, h);
            transitionImageLayout(cmd, gBuffer.positionImage(), VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_IMAGE_ASPECT_COLOR_BIT);

            // OBJECT ID ends the frame in COLOR_ATTACHMENT_OPTIMAL
            transitionImageLayout(cmd, gBuffer.idImage(), VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_ASPECT_COLOR_BIT);
            copyImageToBuffer(cmd, gBuffer.idImage(), idBuffer.handle(), w, h);
            transitionImageLayout(cmd, gBuffer.idImage(), VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_ASPECT_COLOR_BIT);

            endSingleTimeCommands(cmd);

            long posOffset = (long) y * w * 16 + (long) x * 16;
            long idOffset = (long) y * w * 4 + (long) x * 4;

            PointerBuffer pData = stack.mallocPointer(1);

            vkMapMemory(device, posBuffer.memory(), 0, posBytes, 0, pData);
            ByteBuffer posData = pData.getByteBuffer(0, (int) posBytes);
            float px = posData.getFloat((int) posOffset);
            float py = posData.getFloat((int) posOffset + 4);
            float pz = posData.getFloat((int) posOffset + 8);
            vkUnmapMemory(device, posBuffer.memory());

            vkMapMemory(device, idBuffer.memory(), 0, idBytes, 0, pData);
            ByteBuffer idData = pData.getByteBuffer(0, (int) idBytes);
            int objectId = idData.getInt((int) idOffset);
            vkUnmapMemory(device, idBuffer.memory());

            return new float[]{ objectId, px, py, pz };
        }
        }
    }

    private void transitionImageLayout(VkCommandBuffer cmd, long image, int oldLayout, int newLayout, int aspectMask) {
        try (MemoryStack stack = stackPush()) {
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(oldLayout)
                    .newLayout(newLayout)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image)
                    .subresourceRange(r -> r
                            .aspectMask(aspectMask)
                            .baseMipLevel(0).levelCount(1)
                            .baseArrayLayer(0).layerCount(1));

            int srcStage, dstStage, srcAccess, dstAccess;
            if (oldLayout == VK_IMAGE_LAYOUT_UNDEFINED) {
                srcStage = VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT;
                srcAccess = 0;
            } else if (oldLayout == VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL) {
                srcStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
                srcAccess = VK_ACCESS_TRANSFER_READ_BIT;
            } else if (oldLayout == VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
                srcStage = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
                srcAccess = VK_ACCESS_SHADER_READ_BIT;
            } else {
                srcStage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
                srcAccess = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
            }

            if (newLayout == VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL) {
                dstStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
                dstAccess = VK_ACCESS_TRANSFER_READ_BIT;
            } else if (newLayout == VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
                dstStage = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
                dstAccess = VK_ACCESS_SHADER_READ_BIT;
            } else {
                dstStage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
                dstAccess = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
            }

            vkCmdPipelineBarrier(cmd, srcStage, dstStage, 0, null, null, barrier);
        }
    }

    private void copyImageToBuffer(VkCommandBuffer cmd, long image, long buffer, int width, int height) {
        try (MemoryStack stack = stackPush()) {
            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack)
                    .bufferOffset(0)
                    .bufferRowLength(0)
                    .bufferImageHeight(0)
                    .imageSubresource(s -> s
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .mipLevel(0)
                            .baseArrayLayer(0)
                            .layerCount(1))
                    .imageOffset(o -> o.x(0).y(0).z(0))
                    .imageExtent(e -> e.width(width).height(height).depth(1));
            vkCmdCopyImageToBuffer(cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer, region);
        }
    }
    public int findMemoryType(int typeFilter, int properties) {
        try (MemoryStack stack = stackPush()) {
            VkPhysicalDeviceMemoryProperties memProps = VkPhysicalDeviceMemoryProperties.malloc(stack);
            vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);
            for (int i = 0; i < memProps.memoryTypeCount(); i++) {
                if ((typeFilter & (1 << i)) != 0
                        && (memProps.memoryTypes(i).propertyFlags() & properties) == properties) {
                    return i;
                }
            }
            throw new RuntimeException("Failed to find suitable memory type");
        }
    }
    public long[] createCommandBuffers() {
        try (MemoryStack stack = stackPush()) {
            VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO)
                    .commandPool(commandPool())
                    .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                    .commandBufferCount(MAX_FRAMES_IN_FLIGHT);
            PointerBuffer handleBuf = stack.mallocPointer(MAX_FRAMES_IN_FLIGHT);
            if (vkAllocateCommandBuffers(device(), allocInfo, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate command buffers.");
            long[] buffers = new long[MAX_FRAMES_IN_FLIGHT];
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) buffers[i] = handleBuf.get(i);
            return buffers;
        }
    }
    public long[][] createSyncObjects() {
        long[] imageAvailable = new long[MAX_FRAMES_IN_FLIGHT];
        long[] renderFinished = new long[MAX_FRAMES_IN_FLIGHT];
        long[] fences = new long[MAX_FRAMES_IN_FLIGHT];
        try (MemoryStack stack = stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            VkFenceCreateInfo fenceInfo = VkFenceCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_FENCE_CREATE_INFO).flags(VK_FENCE_CREATE_SIGNALED_BIT);
            LongBuffer handleBuf = stack.mallocLong(1);
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                handleBuf.clear();
                if (vkCreateSemaphore(device(), semaphoreInfo, null, handleBuf) != VK_SUCCESS) throw new IllegalStateException("Failed to create semaphore.");
                imageAvailable[i] = handleBuf.get(0);
                handleBuf.clear();
                if (vkCreateSemaphore(device(), semaphoreInfo, null, handleBuf) != VK_SUCCESS) throw new IllegalStateException("Failed to create semaphore.");
                renderFinished[i] = handleBuf.get(0);
                handleBuf.clear();
                if (vkCreateFence(device(), fenceInfo, null, handleBuf) != VK_SUCCESS) throw new IllegalStateException("Failed to create fence.");
                fences[i] = handleBuf.get(0);
            }
        }
        return new long[][] { imageAvailable, renderFinished, fences };
    }
    private void createMomentBuffers() {
        try (MemoryStack stack = stackPush()) {
            for (int i = 0; i < 4; i++) {
                long[] result = createImage(this, stack,
                        swapchainExtentWidth(), swapchainExtentHeight(),
                        1, VK_SAMPLE_COUNT_1_BIT,
                        VK_FORMAT_R32G32_SFLOAT,
                        VK_IMAGE_TILING_OPTIMAL,
                        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT,
                        VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
                momentImages[i] = result[0];
                momentImageMemories[i] = result[1];
                momentImageViews[i] = createImageView(this, momentImages[i],
                        VK_FORMAT_R32G32_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
            }

            long[] reveal = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R8_UNORM,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            revealImage = reveal[0];
            revealImageMemory = reveal[1];
            revealImageView = createImageView(this, revealImage,
                    VK_FORMAT_R8_UNORM, VK_IMAGE_ASPECT_COLOR_BIT, 1);

            long[] colorAccum = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R16G16B16A16_SFLOAT,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            colorAccumImage = colorAccum[0];
            colorAccumImageMemory = colorAccum[1];
            colorAccumImageView = createImageView(this, colorAccumImage,
                    VK_FORMAT_R16G16B16A16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }
    static long[] createImage(VulkanContext ctx, MemoryStack stack,
                              int width, int height, int mipLevels, int samples,
                              int format, int tiling, int usage, int memProps) {

        VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                .imageType(VK_IMAGE_TYPE_2D)
                .format(format)
                .mipLevels(mipLevels)
                .arrayLayers(1)
                .samples(samples)
                .tiling(tiling)
                .usage(usage)
                .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
        imageInfo.extent()
                .width(width)
                .height(height)
                .depth(1);

        LongBuffer pImage = stack.mallocLong(1);
        if (vkCreateImage(ctx.device(), imageInfo, null, pImage) != VK_SUCCESS)
            throw new RuntimeException("Failed to create image");
        long image = pImage.get(0);

        VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
        vkGetImageMemoryRequirements(ctx.device(), image, memReqs);

        VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                .allocationSize(memReqs.size())
                .memoryTypeIndex(ctx.findMemoryType(memReqs.memoryTypeBits(), memProps));

        LongBuffer pMemory = stack.mallocLong(1);
        if (vkAllocateMemory(ctx.device(), allocInfo, null, pMemory) != VK_SUCCESS)
            throw new RuntimeException("Failed to allocate image memory");
        long memory = pMemory.get(0);

        vkBindImageMemory(ctx.device(), image, memory, 0);

        return new long[]{image, memory};
    }

    static long createImageView(VulkanContext ctx, long image,
                                int format, int aspectMask, int mipLevels) {

        try (MemoryStack stack = stackPush()) {
            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(image)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(format);
            viewInfo.subresourceRange()
                    .aspectMask(aspectMask)
                    .baseMipLevel(0).levelCount(mipLevels)
                    .baseArrayLayer(0).layerCount(1);

            LongBuffer pView = stack.mallocLong(1);
            if (vkCreateImageView(ctx.device(), viewInfo, null, pView) != VK_SUCCESS)
                throw new RuntimeException("Failed to create image view");
            return pView.get(0);
        }
    }
    public void generateRenderPass(int samples) {
        try (MemoryStack stack = stackPush()) {

            // 1. COLOR
            // 2. DEPTH
            // 3. IMAGE
            // 4. ALBEDO
            // 5. NORMAL
            // 6. POSITION
            // 7. DEPTH
            // 8. OBJECT ID

            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(8, stack);

            // MULTISAMPLED COLOR
            attachments.get(0)
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .samples(samples)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            // MULTISAMPLED DEPTH
            attachments.get(1)
                    .format(DepthBuffer.DEPTH_FORMAT)
                    .samples(samples)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);

            // HDR OFFSCREEN SWAPCHAIN COLOR
            attachments.get(2)
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            // GBUFFER ALBEDO
            attachments.get(3)
                    .format(VK_FORMAT_R8G8B8A8_UNORM)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            // GBUFFER NORMAL
            attachments.get(4)
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            // GBUFFER POSITION
            attachments.get(5)
                    .format(VK_FORMAT_R32G32B32A32_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            // GBUFFER DEPTH
            attachments.get(6)
                    .format(DepthBuffer.DEPTH_FORMAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);

            // GBUFFER OBJECT ID (per-object picking ID, written but never shaded)
            attachments.get(7)
                    .format(VK_FORMAT_R32_UINT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(0)
                    .layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkAttachmentReference gBufferDepthRef = VkAttachmentReference.calloc(stack)
                    .attachment(6)
                    .layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);

            // MSAA ARCHITECTURE

            VkAttachmentReference.Buffer resolveRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(2)
                    .layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(2, stack);

            // GBUFFER OUTPUT REFS (FOR SUBPASS 0)
            VkAttachmentReference.Buffer gBufferRefs = VkAttachmentReference.calloc(4, stack);
            gBufferRefs.get(0).attachment(3).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            gBufferRefs.get(1).attachment(4).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            gBufferRefs.get(2).attachment(5).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            gBufferRefs.get(3).attachment(7).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            // INPUT ATTACHMENT REFS (FOR SUBPASS 1)
            VkAttachmentReference.Buffer inputRefs = VkAttachmentReference.calloc(4, stack);
            inputRefs.get(0).attachment(3).layout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            inputRefs.get(1).attachment(4).layout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            inputRefs.get(2).attachment(5).layout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            inputRefs.get(3).attachment(6).layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);

            // SUBPASS 0: GEOMETRY
            subpass.get(0)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(4)
                    .pColorAttachments(gBufferRefs)
                    .pDepthStencilAttachment(gBufferDepthRef);

            // SUBPASS 1: LIGHTING
            if (samples > 1) {
                // MSAA: render into the multisampled color, resolve into the HDR offscreen image
                subpass.get(1)
                        .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                        .colorAttachmentCount(1)
                        .pInputAttachments(inputRefs)
                        .pColorAttachments(colorRef)
                        .pResolveAttachments(resolveRef);
            } else {
                // NO MSAA: render straight into the HDR offscreen image, no resolve step
                subpass.get(1)
                        .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                        .colorAttachmentCount(1)
                        .pInputAttachments(inputRefs)
                        .pColorAttachments(resolveRef);
            }

            VkSubpassDependency.Buffer dependencies = VkSubpassDependency.calloc(2, stack);

            // EXTERNAL → SUBPASS 0
            dependencies.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT)
                    .srcAccessMask(0)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);

            // SUBPASS 0 → SUBPASS 1
            dependencies.get(1)
                    .srcSubpass(0).dstSubpass(1)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_INPUT_ATTACHMENT_READ_BIT);

            VkRenderPassCreateInfo createInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);

            System.out.println("Subpass 0 color attachment count: " + subpass.get(0).colorAttachmentCount());
            System.out.println("Subpass 1 color attachment count: " + subpass.get(1).colorAttachmentCount());
            System.out.println("Subpass 1 input attachment count: " + subpass.get(1).inputAttachmentCount());

            LongBuffer handleBuf = stack.mallocLong(1);
            int result = vkCreateRenderPass(device(), createInfo, null, handleBuf);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to create render pass. VkResult: " + result);
            }
            renderPassHandle = handleBuf.get(0);
            System.out.println("RenderPass handle: " + renderPassHandle);
        }
    }
    public void generateTransparentRenderPass() {
        try (MemoryStack stack = stackPush()) {
            // 0-3: moments, 4: reveal, 5: colorAccum, 6: depth (read-only), 7: swapchain
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(9, stack);

            for (int i = 0; i < 4; i++) {
                attachments.get(i)
                        .format(VK_FORMAT_R32G32_SFLOAT)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                        .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                        .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                        .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                        .finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            }

            attachments.get(4) // reveal
                    .format(VK_FORMAT_R8_UNORM)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            attachments.get(5) // colorAccum — NEW
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            attachments.get(6) // depth — read-only, shared from deferred pass
                    .format(DepthBuffer.DEPTH_FORMAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL)
                    .finalLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);

            attachments.get(7) // HDR offscreen image
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            attachments.get(8) // object ID — written by moment-gen, read nowhere in this pass
                    .format(VK_FORMAT_R32_UINT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            // Subpass 0: moment + color generation — writes moments, reveal, colorAccum; reads depth for test only
            VkAttachmentReference.Buffer genColorRefs = VkAttachmentReference.calloc(7, stack);
            for (int i = 0; i < 4; i++) genColorRefs.get(i).attachment(i).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            genColorRefs.get(4).attachment(4).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL); // reveal
            genColorRefs.get(5).attachment(5).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL); // colorAccum
            genColorRefs.get(6).attachment(8).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL); // object ID

            VkAttachmentReference genDepthRef = VkAttachmentReference.calloc(stack)
                    .attachment(6)
                    .layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);

            // Subpass 1: resolve — reads moments+reveal+colorAccum+depth as inputs, writes swapchain
            VkAttachmentReference.Buffer resolveInputRefs = VkAttachmentReference.calloc(7, stack);
            for (int i = 0; i < 4; i++) resolveInputRefs.get(i).attachment(i).layout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            resolveInputRefs.get(4).attachment(4).layout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL); // reveal
            resolveInputRefs.get(5).attachment(5).layout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL); // colorAccum
            resolveInputRefs.get(6).attachment(6).layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL); // depth

            VkAttachmentReference.Buffer resolveColorRef = VkAttachmentReference.calloc(1, stack);
            resolveColorRef.get(0).attachment(7).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpasses = VkSubpassDescription.calloc(2, stack);
            subpasses.get(0)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(7)
                    .pColorAttachments(genColorRefs)
                    .pDepthStencilAttachment(genDepthRef);

            subpasses.get(1)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(resolveColorRef)
                    .pInputAttachments(resolveInputRefs);

            VkSubpassDependency.Buffer dependencies = VkSubpassDependency.calloc(3, stack);

            // External → subpass 0: opaque pass (color AND depth writes) must finish first
            dependencies.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL)
                    .dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT)
                    .dependencyFlags(VK_DEPENDENCY_BY_REGION_BIT);

            dependencies.get(1)
                    .srcSubpass(0)
                    .dstSubpass(1)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_INPUT_ATTACHMENT_READ_BIT)
                    .dependencyFlags(VK_DEPENDENCY_BY_REGION_BIT);

            dependencies.get(2)
                    .srcSubpass(1)
                    .dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(0)
                    .dependencyFlags(VK_DEPENDENCY_BY_REGION_BIT);

            VkRenderPassCreateInfo renderPassInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpasses)
                    .pDependencies(dependencies);

            LongBuffer handleBuf = stack.mallocLong(1);
            int result = vkCreateRenderPass(device, renderPassInfo, null, handleBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create transparent render pass. VkResult: " + result);
            transparentRenderPassHandle = handleBuf.get(0);
        }
    }
    public void generateToneMapRenderPass() {
        try (MemoryStack stack = stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(1, stack);

            // SWAPCHAIN PRESENT IMAGE — the only attachment in this pass
            attachments.get(0)
                    .format(VK_FORMAT_R8G8B8A8_UNORM)   // was swapchainImageFormat()
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);  // was PRESENT_SRC_KHR

            VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(0)
                    .layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack);
            subpass.get(0)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(colorRef);

            VkSubpassDependency.Buffer dependencies = VkSubpassDependency.calloc(2, stack);

            // EXTERNAL → SUBPASS 0: wait for HDR image (written by transparent pass) to be readable
            dependencies.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            // SUBPASS 0 → EXTERNAL: present must wait for this pass to finish writing
            dependencies.get(1)
                    .srcSubpass(0).dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            VkRenderPassCreateInfo createInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);

            LongBuffer handleBuf = stack.mallocLong(1);
            int result = vkCreateRenderPass(device, createInfo, null, handleBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create tone map render pass. VkResult: " + result);
            toneMapRenderPassHandle = handleBuf.get(0);
        }
    }
    public void generateToneMapDirectRenderPass() {
        try (MemoryStack stack = stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(1, stack);

            // SWAPCHAIN PRESENT IMAGE — tone map writes straight to the swapchain when FXAA is off
            attachments.get(0)
                    .format(swapchainImageFormat())
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);

            VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(0)
                    .layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack);
            subpass.get(0)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(colorRef);

            VkSubpassDependency.Buffer dependencies = VkSubpassDependency.calloc(2, stack);

            dependencies.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            dependencies.get(1)
                    .srcSubpass(0).dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            VkRenderPassCreateInfo createInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);

            LongBuffer handleBuf = stack.mallocLong(1);
            int result = vkCreateRenderPass(device, createInfo, null, handleBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create tone map direct render pass. VkResult: " + result);
            toneMapDirectRenderPassHandle = handleBuf.get(0);
        }
    }
    public void generateCubemapConversionRenderPass() {
        try (MemoryStack stack = stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(1, stack);
            attachments.get(0)
                    .format(EnvironmentCubemap.format())
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(0)
                    .layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(colorRef);

            // Multiview: this subpass covers all 6 views (bitmask 0b111111 = 63)
            IntBuffer viewMasks = stack.ints(0b111111);
            IntBuffer correlationMasks = stack.ints(0b111111);

            VkRenderPassMultiviewCreateInfo multiviewInfo = VkRenderPassMultiviewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_MULTIVIEW_CREATE_INFO)
                    .pViewMasks(viewMasks)
                    .pCorrelationMasks(correlationMasks);

            VkRenderPassCreateInfo renderPassInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pNext(multiviewInfo.address())
                    .pAttachments(attachments)
                    .pSubpasses(subpass);

            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateRenderPass(device, renderPassInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create cubemap conversion render pass");
            cubemapConversionRenderPassHandle = handleBuf.get(0);
        }
    }
    public void generateFxaaRenderPass() {
        try (MemoryStack stack = stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(1, stack);
            attachments.get(0)
                    .format(swapchainImageFormat())
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);

            VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(0).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(colorRef);

            VkSubpassDependency.Buffer dependencies = VkSubpassDependency.calloc(2, stack);
            dependencies.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);
            dependencies.get(1)
                    .srcSubpass(0).dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(0);

            VkRenderPassCreateInfo createInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);

            LongBuffer handleBuf = stack.mallocLong(1);
            int result = vkCreateRenderPass(device, createInfo, null, handleBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create FXAA render pass. VkResult: " + result);
            fxaaRenderPassHandle = handleBuf.get(0);
        }
    }
    public void generateUiRenderPass() {
        try (MemoryStack stack = stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(1, stack);
            attachments.get(0)
                    .format(swapchainImageFormat())
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR)
                    .finalLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);

            VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(0).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(colorRef);

            VkSubpassDependency.Buffer dependencies = VkSubpassDependency.calloc(2, stack);
            dependencies.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);
            dependencies.get(1)
                    .srcSubpass(0).dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(0);

            VkRenderPassCreateInfo createInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);

            LongBuffer handleBuf = stack.mallocLong(1);
            int result = vkCreateRenderPass(device, createInfo, null, handleBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create UI render pass. VkResult: " + result);
            uiRenderPassHandle = handleBuf.get(0);
        }
    }

    private void createFxaaFramebuffers() {
        fxaaFramebuffers = new long[swapchainImageViews.length];
        for (int i = 0; i < swapchainImageViews.length; i++) {
            fxaaFramebuffers[i] = createSingleAttachmentFramebuffer(fxaaRenderPassHandle, swapchainImageViews[i]);
        }
    }
    private void createUiFramebuffers() {
        uiFramebuffers = new long[swapchainImageViews.length];
        for (int i = 0; i < swapchainImageViews.length; i++) {
            uiFramebuffers[i] = createSingleAttachmentFramebuffer(uiRenderPassHandle, swapchainImageViews[i]);
        }
    }
    private void createVolumetricFramebuffer() {
        try (MemoryStack stack = stackPush()) {
            VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                    .renderPass(volumetricRenderPassHandle())
                    .pAttachments(stack.longs(volumetricOutputImageView, gBufferDepth.imageView(), gBuffer.positionView()))
                    .width(swapchainExtentWidth())
                    .height(swapchainExtentHeight())
                    .layers(1);
            LongBuffer fbHandle = stack.mallocLong(1);
            if (vkCreateFramebuffer(device, fbInfo, null, fbHandle) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create volumetric framebuffer.");
            volumetricFramebuffer = fbHandle.get(0);
        }
    }
    public static long fxaaRenderPassHandle() { return fxaaRenderPassHandle; }
    public long fxaaFramebuffer(int imageIndex) { return fxaaFramebuffers[imageIndex]; }
    public long ldrColorImageView() { return ldrColorImageView; }
    private void createTransparentFramebuffers() {
        try (MemoryStack stack = stackPush()) {
            LongBuffer attachmentViews = stack.longs(
                    momentImageViews[0],
                    momentImageViews[1],
                    momentImageViews[2],
                    momentImageViews[3],
                    revealImageView,
                    colorAccumImageView,
                    gBufferDepth.imageView(),
                    hdrColorImageView,
                    gBuffer.idView()
            );

            VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                    .renderPass(transparentRenderPassHandle)
                    .pAttachments(attachmentViews)
                    .width(swapchainExtentWidth())
                    .height(swapchainExtentHeight())
                    .layers(1);

            LongBuffer fbHandle = stack.mallocLong(1);
            int result = vkCreateFramebuffer(device, fbInfo, null, fbHandle);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Failed to create transparent framebuffer. VkResult: " + result);
            }
            transparentFramebuffer = fbHandle.get(0);
        }
        System.out.println("Transparent framebuffer created (single, HDR target)");
    }
    private void createToneMapFramebuffers() {
        toneMapFramebuffers = new long[]{ createSingleAttachmentFramebuffer(toneMapRenderPassHandle, ldrColorImageView) };
    }
    private void createToneMapDirectFramebuffers() {
        toneMapDirectFramebuffers = new long[swapchainImageViews.length];
        for (int i = 0; i < swapchainImageViews.length; i++) {
            toneMapDirectFramebuffers[i] = createSingleAttachmentFramebuffer(toneMapDirectRenderPassHandle, swapchainImageViews[i]);
        }
    }

    private long createSingleAttachmentFramebuffer(long renderPass, long attachmentView) {
        try (MemoryStack stack = stackPush()) {
            VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                    .renderPass(renderPass)
                    .pAttachments(stack.longs(attachmentView))
                    .width(swapchainExtentWidth())
                    .height(swapchainExtentHeight())
                    .layers(1);
            LongBuffer fbHandle = stack.mallocLong(1);
            if (vkCreateFramebuffer(device, fbInfo, null, fbHandle) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create framebuffer.");
            return fbHandle.get(0);
        }
    }
    private long createCubemapConversionFramebuffer(long cubemapImageView, int faceSize) {
        try (MemoryStack stack = stackPush()) {
            VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                    .renderPass(cubemapConversionRenderPassHandle)
                    .pAttachments(stack.longs(cubemapImageView)) // must be a VIEW_TYPE_2D_ARRAY view covering all 6 layers, NOT the cube view
                    .width(faceSize)
                    .height(faceSize)
                    .layers(1); // multiview handles the 6 layers internally, framebuffer layer count stays 1

            LongBuffer fbHandle = stack.mallocLong(1);
            if (vkCreateFramebuffer(device, fbInfo, null, fbHandle) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create cubemap conversion framebuffer");
            return fbHandle.get(0);
        }
    }
    public VkCommandBuffer[] createWrappedCommandBuffers() {
        long[] handles = createCommandBuffers();
        VkCommandBuffer[] wrapped = new VkCommandBuffer[handles.length];
        for (int i = 0; i < handles.length; i++) {
            wrapped[i] = new VkCommandBuffer(handles[i], device);
        }
        return wrapped;
    }
    private void createVolumetricOutputBuffer() {
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R16G16B16A16_SFLOAT,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            volumetricOutputImage = result[0];
            volumetricOutputImageMemory = result[1];
            volumetricOutputImageView = createImageView(this, volumetricOutputImage,
                    VK_FORMAT_R16G16B16A16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }
    private void createHdrColorBuffer() {
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R16G16B16A16_SFLOAT,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            hdrColorImage = result[0];
            hdrColorImageMemory = result[1];
            hdrColorImageView = createImageView(this, hdrColorImage,
                    VK_FORMAT_R16G16B16A16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }
    private void createLdrColorBuffer() {
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R8G8B8A8_UNORM,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            ldrColorImage = result[0];
            ldrColorImageMemory = result[1];
            ldrColorImageView = createImageView(this, ldrColorImage,
                    VK_FORMAT_R8G8B8A8_UNORM, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }
    private void createOutlineColorBuffer() {
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R8_UNORM,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            outlineColorImage = result[0];
            outlineColorImageMemory = result[1];
            outlineColorImageView = createImageView(this, outlineColorImage,
                    VK_FORMAT_R8_UNORM, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }
    private void createExposureBuffers() {
        try (MemoryStack stack = stackPush()) {
            // HISTOGRAM: 256 uint32 buckets
            long histSize = 256L * Integer.BYTES;
            VkBufferCreateInfo histInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(histSize)
                    .usage(VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            LongBuffer handleBuf = stack.mallocLong(1);
            if (vkCreateBuffer(device, histInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create histogram buffer.");
            histogramBuffer = handleBuf.get(0);

            VkMemoryRequirements histReqs = VkMemoryRequirements.malloc(stack);
            vkGetBufferMemoryRequirements(device, histogramBuffer, histReqs);
            VkMemoryAllocateInfo histAlloc = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(histReqs.size())
                    .memoryTypeIndex(findMemoryType(histReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));
            LongBuffer memBuf = stack.mallocLong(1);
            if (vkAllocateMemory(device, histAlloc, null, memBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate histogram buffer memory.");
            histogramBufferMemory = memBuf.get(0);
            vkBindBufferMemory(device, histogramBuffer, histogramBufferMemory, 0);

            // AVERAGE LUMINANCE: 1 float, persists across frames
            long lumSize = Float.BYTES;
            VkBufferCreateInfo lumInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(lumSize)
                    .usage(VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            handleBuf.clear();
            if (vkCreateBuffer(device, lumInfo, null, handleBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create luminance buffer.");
            luminanceBuffer = handleBuf.get(0);

            VkMemoryRequirements lumReqs = VkMemoryRequirements.malloc(stack);
            vkGetBufferMemoryRequirements(device, luminanceBuffer, lumReqs);
            VkMemoryAllocateInfo lumAlloc = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(lumReqs.size())
                    .memoryTypeIndex(findMemoryType(lumReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));
            memBuf.clear();
            if (vkAllocateMemory(device, lumAlloc, null, memBuf) != VK_SUCCESS)
                throw new IllegalStateException("Failed to allocate luminance buffer memory.");
            luminanceBufferMemory = memBuf.get(0);
            vkBindBufferMemory(device, luminanceBuffer, luminanceBufferMemory, 0);

            // Initialize luminance to a sane starting value (mid-gray, ~0.18) so first frame isn't wildly wrong
            initLuminanceBuffer();
        }
    }

    private void initLuminanceBuffer() {
        try (MemoryStack stack = stackPush()) {
            Buffer staging = new Buffer(this, Float.BYTES,
                    VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            staging.upload(new float[]{0.18f});

            VkCommandBuffer cmd = beginSingleTimeCommands();
            VkBufferCopy.Buffer copyRegion = VkBufferCopy.calloc(1, stack).size(Float.BYTES);
            vkCmdCopyBuffer(cmd, staging.handle(), luminanceBuffer, copyRegion);
            endSingleTimeCommands(cmd);

            staging.close();
        }
    }
    private void createVolumetricRenderPass() {
        try (MemoryStack stack = stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(3, stack);

            // 0: output color
            attachments.get(0)
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            // 1: depth input (gBufferDepth) — read-only, loaded from previous pass
            attachments.get(1)
                    .format(DepthBuffer.DEPTH_FORMAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL)
                    .finalLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);

            // 2: position input (gBuffer position) — read-only, loaded from previous pass
            attachments.get(2)
                    .format(VK_FORMAT_R32G32B32A32_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            VkAttachmentReference colorRef = VkAttachmentReference.calloc(stack)
                    .attachment(0)
                    .layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkAttachmentReference.Buffer inputRefs = VkAttachmentReference.calloc(2, stack);
            inputRefs.get(0).attachment(1).layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL); // matches binding 1 (inDepth)
            inputRefs.get(1).attachment(2).layout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);          // matches binding 3 (inPosition)

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(VkAttachmentReference.calloc(1, stack).put(0, colorRef))
                    .pInputAttachments(inputRefs);

            VkRenderPassCreateInfo renderPassInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass);

            LongBuffer pRenderPass = stack.mallocLong(1);
            if (vkCreateRenderPass(device(), renderPassInfo, null, pRenderPass) != VK_SUCCESS)
                throw new RuntimeException("Failed to create volumetric render pass");
            volumetricRenderPass = pRenderPass.get(0);
        }
    }

    private void createOutlineRenderPass() {
        try (MemoryStack stack = stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(3, stack);

            // 0: selection mask (R8) — cleared in subpass 0, read as input attachment in subpass 1
            attachments.get(0)
                    .format(VK_FORMAT_R8_UNORM)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            // 1: volumetric output (HDR) — the main pre-tonemap color, loaded and blended onto
            attachments.get(1)
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            // 2: gBuffer depth — read-only so occluded surfaces never get masked
            attachments.get(2)
                    .format(DepthBuffer.DEPTH_FORMAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL)
                    .finalLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);

            VkAttachmentReference.Buffer maskColorRef = VkAttachmentReference.calloc(1, stack)
                    .put(0, VkAttachmentReference.calloc(stack).attachment(0).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL));

            VkAttachmentReference depthRef = VkAttachmentReference.calloc(stack)
                    .attachment(2)
                    .layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);

            VkAttachmentReference.Buffer compositeColorRef = VkAttachmentReference.calloc(1, stack)
                    .put(0, VkAttachmentReference.calloc(stack).attachment(1).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL));

            VkAttachmentReference.Buffer maskInputRef = VkAttachmentReference.calloc(1, stack)
                    .put(0, VkAttachmentReference.calloc(stack).attachment(0).layout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));

            VkSubpassDescription.Buffer subpasses = VkSubpassDescription.calloc(2, stack);
            subpasses.get(0)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(maskColorRef)
                    .pDepthStencilAttachment(depthRef);
            subpasses.get(1)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(compositeColorRef)
                    .pInputAttachments(maskInputRef);

            VkRenderPassCreateInfo renderPassInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpasses);

            LongBuffer pRenderPass = stack.mallocLong(1);
            if (vkCreateRenderPass(device(), renderPassInfo, null, pRenderPass) != VK_SUCCESS)
                throw new RuntimeException("Failed to create outline render pass");
            outlineRenderPassHandle = pRenderPass.get(0);
        }
    }

    private void createOutlineFramebuffer() {
        try (MemoryStack stack = stackPush()) {
            VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                    .renderPass(outlineRenderPassHandle)
                    .pAttachments(stack.longs(outlineColorImageView, volumetricOutputImageView, gBufferDepth.imageView()))
                    .width(swapchainExtentWidth())
                    .height(swapchainExtentHeight())
                    .layers(1);
            LongBuffer fbHandle = stack.mallocLong(1);
            if (vkCreateFramebuffer(device, fbInfo, null, fbHandle) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create outline framebuffer.");
            outlineFramebuffer = fbHandle.get(0);
        }
    }

    // POST-PROCESSING -------------------------------------------------------------------------------------------------

    private void createVelocityBuffer() {
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R16G16_SFLOAT,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            velocityImage = result[0];
            velocityImageMemory = result[1];
            velocityImageView = createImageView(this, velocityImage,
                    VK_FORMAT_R16G16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }

    private void createVelocityDepthBuffer() {
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_D32_SFLOAT,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            velocityDepthImage = result[0];
            velocityDepthMemory = result[1];
            velocityDepthView = createImageView(this, velocityDepthImage,
                    VK_FORMAT_D32_SFLOAT, VK_IMAGE_ASPECT_DEPTH_BIT, 1);
        }
    }

    private void generateVelocityRenderPass() {
        try (MemoryStack stack = stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(2, stack);

            // COLOR — velocity (RG16F), cleared to (0,0), stored for compute reads
            attachments.get(0)
                    .format(VK_FORMAT_R16G16_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_GENERAL);

            // DEPTH — D32_SFLOAT, cleared to 1.0, not stored (depth test only)
            attachments.get(1)
                    .format(VK_FORMAT_D32_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);

            VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(0)
                    .layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkAttachmentReference depthRef = VkAttachmentReference.calloc(stack)
                    .attachment(1)
                    .layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack);
            subpass.get(0)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(colorRef)
                    .pDepthStencilAttachment(depthRef);

            VkSubpassDependency.Buffer dependencies = VkSubpassDependency.calloc(2, stack);

            // EXTERNAL → SUBPASS 0
            dependencies.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT)
                    .srcAccessMask(0)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);

            // SUBPASS 0 → EXTERNAL: velocity image ready for compute reads
            dependencies.get(1)
                    .srcSubpass(0).dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            VkRenderPassCreateInfo createInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);

            LongBuffer handleBuf = stack.mallocLong(1);
            int result = vkCreateRenderPass(device, createInfo, null, handleBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create velocity render pass. VkResult: " + result);
            velocityRenderPassHandle = handleBuf.get(0);
        }
    }

    private void createVelocityFramebuffer() {
        try (MemoryStack stack = stackPush()) {
            LongBuffer attachments = stack.longs(velocityImageView, velocityDepthView);

            VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                    .renderPass(velocityRenderPassHandle)
                    .attachmentCount(2)
                    .pAttachments(attachments)
                    .width(swapchainExtentWidth())
                    .height(swapchainExtentHeight())
                    .layers(1);

            LongBuffer fbHandle = stack.mallocLong(1);
            if (vkCreateFramebuffer(device, fbInfo, null, fbHandle) != VK_SUCCESS)
                throw new IllegalStateException("Failed to create velocity framebuffer.");
            velocityFramebuffer = fbHandle.get(0);
        }
    }

    private void createReconstructedVelocityBuffer() {
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R16G16_SFLOAT,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            reconstructedVelocityImage = result[0];
            reconstructedVelocityMemory = result[1];
            reconstructedVelocityView = createImageView(this, reconstructedVelocityImage,
                    VK_FORMAT_R16G16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }
    private void createTileMaxVelocityBuffer() {
        int w = Math.max(1, swapchainExtentWidth() / 16);
        int h = Math.max(1, swapchainExtentHeight() / 16);
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack, w, h, 1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R16G16_SFLOAT, VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            tileMaxVelocityImage = result[0];
            tileMaxVelocityMemory = result[1];
            tileMaxVelocityView = createImageView(this, tileMaxVelocityImage,
                    VK_FORMAT_R16G16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }
    private void createDilatedVelocityBuffer() {
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R16G16_SFLOAT,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            dilatedVelocityImage = result[0];
            dilatedVelocityMemory = result[1];
            dilatedVelocityView = createImageView(this, dilatedVelocityImage,
                    VK_FORMAT_R16G16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }
    private void createSsaoBuffers() {
        int w = Math.max(1, swapchainExtentWidth() / 2);
        int h = Math.max(1, swapchainExtentHeight() / 2);
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack, w, h, 1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R16_SFLOAT, VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            ssaoImage = result[0];
            ssaoImageMemory = result[1];
            ssaoImageView = createImageView(this, ssaoImage,
                    VK_FORMAT_R16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);

            long[] result2 = createImage(this, stack, w, h, 1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R16_SFLOAT, VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            ssaoBlurImage = result2[0];
            ssaoBlurImageMemory = result2[1];
            ssaoBlurImageView = createImageView(this, ssaoBlurImage,
                    VK_FORMAT_R16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }
    private void createTaaOutputBuffer() {
        try (MemoryStack stack = stackPush()) {
            long[] result = createImage(this, stack,
                    swapchainExtentWidth(), swapchainExtentHeight(),
                    1, VK_SAMPLE_COUNT_1_BIT,
                    VK_FORMAT_R16G16B16A16_SFLOAT,
                    VK_IMAGE_TILING_OPTIMAL,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            taaOutputImage = result[0];
            taaOutputImageMemory = result[1];
            taaOutputImageView = createImageView(this, taaOutputImage,
                    VK_FORMAT_R16G16B16A16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
        }
    }
    private void createTaaHistoryBuffers() {
        try (MemoryStack stack = stackPush()) {
            for (int slot = 0; slot < MAX_FRAMES_IN_FLIGHT; slot++) {
                for (int bank = 0; bank < 2; bank++) {
                    long[] result = createImage(this, stack,
                            swapchainExtentWidth(), swapchainExtentHeight(),
                            1, VK_SAMPLE_COUNT_1_BIT,
                            VK_FORMAT_R16G16B16A16_SFLOAT,
                            VK_IMAGE_TILING_OPTIMAL,
                            VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                            VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
                    taaHistoryImage[slot][bank] = result[0];
                    taaHistoryImageMemory[slot][bank] = result[1];
                    taaHistoryImageView[slot][bank] = createImageView(this, taaHistoryImage[slot][bank],
                            VK_FORMAT_R16G16B16A16_SFLOAT, VK_IMAGE_ASPECT_COLOR_BIT, 1);
                }
            }
        }
    }
    private void createOcclusionReadback() {
        long size = (long) swapchainExtentWidth() * swapchainExtentHeight() * Float.BYTES;
        occlusionReadbackBuffer = new Buffer(this, size,
                VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    }
    public void generateTaaRenderPass() {
        try (MemoryStack stack = stackPush()) {
            // 0: TAA output (HDR) — cleared, sampled by tone map afterwards
            // 1: TAA history (HDR) — cleared, sampled as history input next time this slot runs
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(2, stack);
            attachments.get(0)
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            attachments.get(1)
                    .format(VK_FORMAT_R16G16B16A16_SFLOAT)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            VkAttachmentReference.Buffer colorRefs = VkAttachmentReference.calloc(2, stack);
            colorRefs.get(0).attachment(0).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            colorRefs.get(1).attachment(1).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack);
            subpass.get(0)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(2)
                    .pColorAttachments(colorRefs);

            VkSubpassDependency.Buffer dependencies = VkSubpassDependency.calloc(2, stack);
            dependencies.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);
            dependencies.get(1)
                    .srcSubpass(0).dstSubpass(VK_SUBPASS_EXTERNAL)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);

            VkRenderPassCreateInfo createInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);

            LongBuffer handleBuf = stack.mallocLong(1);
            int result = vkCreateRenderPass(device, createInfo, null, handleBuf);
            if (result != VK_SUCCESS)
                throw new IllegalStateException("Failed to create TAA render pass. VkResult: " + result);
            taaRenderPassHandle = handleBuf.get(0);
        }
    }
    private void createTaaFramebuffers() {
        try (MemoryStack stack = stackPush()) {
            for (int slot = 0; slot < MAX_FRAMES_IN_FLIGHT; slot++) {
                for (int bank = 0; bank < 2; bank++) {
                    // attachment 1 (history written) is the OPPOSITE bank of the one sampled (bank)
                    VkFramebufferCreateInfo fbInfo = VkFramebufferCreateInfo.calloc(stack)
                            .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                            .renderPass(taaRenderPassHandle)
                            .pAttachments(stack.longs(taaOutputImageView, taaHistoryImageView[slot][1 - bank]))
                            .width(swapchainExtentWidth())
                            .height(swapchainExtentHeight())
                            .layers(1);
                    LongBuffer fbHandle = stack.mallocLong(1);
                    if (vkCreateFramebuffer(device, fbInfo, null, fbHandle) != VK_SUCCESS)
                        throw new IllegalStateException("Failed to create TAA framebuffer.");
                    taaFramebuffers[slot][bank] = fbHandle.get(0);
                }
            }
        }
    }
    public void recordOcclusionReadback(VkCommandBuffer cmd, MemoryStack stack) {
        // gBufferDepth is in SHADER_READ_ONLY_OPTIMAL (moved there by the velocity pass).
        // 1) depth: SHADER_READ_ONLY → TRANSFER_SRC
        VkImageMemoryBarrier.Buffer toTransfer = VkImageMemoryBarrier.calloc(1, stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                .oldLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                .newLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(gBufferDepth.image())
                .srcAccessMask(VK_ACCESS_SHADER_READ_BIT)
                .dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
        toTransfer.subresourceRange(r -> r
                .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1));
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                0, null, null, toTransfer);

        // 2) copy the full-res depth into the host-visible readback buffer
        VkBufferImageCopy.Buffer copyRegion = VkBufferImageCopy.calloc(1, stack)
                .bufferOffset(0)
                .bufferRowLength(0).bufferImageHeight(0);
        copyRegion.imageSubresource()
                .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                .mipLevel(0)
                .baseArrayLayer(0)
                .layerCount(1);
        copyRegion.imageOffset(o -> o.x(0).y(0).z(0));
        copyRegion.imageExtent(e -> e.width(swapchainExtentWidth()).height(swapchainExtentHeight()).depth(1));
        vkCmdCopyImageToBuffer(cmd, gBufferDepth.image(), VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                occlusionReadbackBuffer.handle(), copyRegion);

        // 3) depth: TRANSFER_SRC → SHADER_READ_ONLY (leave it sampler-ready for good)
        VkImageMemoryBarrier.Buffer toRead = VkImageMemoryBarrier.calloc(1, stack)
                .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(gBufferDepth.image())
                .srcAccessMask(VK_ACCESS_TRANSFER_READ_BIT)
                .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
        toRead.subresourceRange(r -> r
                .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1));
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                0, null, null, toRead);
    }

    // LOGGING ---------------------------------------------------------------------------------------------------------

    private void printSelectedPhysicalDevice() {
        try (MemoryStack stack = stackPush()) {
            VkPhysicalDeviceProperties properties = VkPhysicalDeviceProperties.malloc(stack);
            vkGetPhysicalDeviceProperties(physicalDevice, properties);

            System.out.println("Selected Vulkan physical device:");
            System.out.println(" - Name: " + properties.deviceNameString());
            System.out.println(" - Graphics queue family: " + queueFamilies.graphicsFamily());
            System.out.println(" - Present queue family: " + queueFamilies.presentFamily());
            System.out.println(" - Swapchain formats: " + swapchainSupport.formatCount());
            System.out.println(" - Swapchain present modes: " + swapchainSupport.presentModeCount());
            System.out.println(" - Swapchain image count range: " + swapchainSupport.minImageCount() + " to " + (swapchainSupport.maxImageCount() == 0 ? "unlimited" : swapchainSupport.maxImageCount()));
            System.out.println(" - Surface extent: " + swapchainSupport.currentExtentWidth() + "x" + swapchainSupport.currentExtentHeight());
            System.out.println(" - Logical device created");
            System.out.println(" - Swapchain created: " + swapchainImages.length + " images");
            System.out.println(" - Swapchain image views: " + swapchainImageViews.length);
            System.out.println(" - Swapchain image format: " + swapchainImageFormat);
            System.out.println(" - Swapchain extent: " + swapchainExtentWidth + "x" + swapchainExtentHeight);
        }
    }

    // PUBLIC METHODS --------------------------------------------------------------------------------------------------

    public VkInstance instance() {return instance;}
    public long surface() {return surface;}
    public VkPhysicalDevice physicalDevice() {return physicalDevice;}
    public QueueFamilyIndices queueFamilies() {return queueFamilies;}
    public VkDevice device() {return device;}
    public VkQueue graphicsQueue() {return graphicsQueue;}
    public VkQueue presentQueue() {return presentQueue;}
    public boolean descriptorIndexingSupported() { return descriptorIndexingSupported; }
    public SwapchainSupportDetails swapchainSupport() {return swapchainSupport;}
    public long swapchain() {return swapchain;}
    public long[] swapchainImages() {return swapchainImages.clone();}
    public long[] swapchainImageViews() {return swapchainImageViews.clone();}
    public int swapchainImageFormat() {return swapchainImageFormat;}
    public int swapchainExtentWidth() {return swapchainExtentWidth;}
    public int swapchainExtentHeight() {return swapchainExtentHeight;}
    public long commandPool() {return commandPool;}
    public int maxUsableSampleCount() {
        try (MemoryStack stack = stackPush()) {
            VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.malloc(stack);
            vkGetPhysicalDeviceProperties(physicalDevice, props);
            int counts = props.limits().framebufferColorSampleCounts()
                    & props.limits().framebufferDepthSampleCounts();
            if ((counts & VK_SAMPLE_COUNT_4_BIT) != 0) return VK_SAMPLE_COUNT_4_BIT;
            if ((counts & VK_SAMPLE_COUNT_2_BIT) != 0) return VK_SAMPLE_COUNT_2_BIT;
            return VK_SAMPLE_COUNT_1_BIT;
        }
    }
    public static long renderPassHandle() {return renderPassHandle;}
    public void setMsaaSamples(int samples) {
        if (samples == msaaSamples) {return;}
        if (samples != VK_SAMPLE_COUNT_1_BIT && samples != VK_SAMPLE_COUNT_2_BIT && samples != VK_SAMPLE_COUNT_4_BIT) {
            throw new IllegalArgumentException("Unsupported MSAA sample count: " + samples);
        }
        vkDeviceWaitIdle(device);
        frameBuffers.close();
        msaaColorBuffer.close();
        depthBuffer.close();
        vkDestroyRenderPass(device, renderPassHandle, null);
        msaaSamples = samples;
        generateRenderPass(samples);
        depthBuffer = new DepthBuffer();
        msaaColorBuffer = new MsaaColorBuffer(this, samples);
        frameBuffers = new FrameBuffers(msaaColorBuffer, depthBuffer, gBuffer);
    }
    public static long transparentRenderPassHandle() { return transparentRenderPassHandle; }
    public VkCommandBuffer frameCommandBuffer(int currentFrame) { return new VkCommandBuffer(commandBuffers[currentFrame], device());}
    public long[] momentImageViews() { return momentImageViews; }
    public long revealImageView() { return revealImageView; }
    public long transparentFramebuffer() { return transparentFramebuffer; }
    public long colorAccumImageView() { return colorAccumImageView; }
    public long hdrColorImageView() { return hdrColorImageView; }
    public static long toneMapRenderPassHandle() { return toneMapRenderPassHandle; }
    public long toneMapFramebuffer(int imageIndex) { return toneMapFramebuffers[0]; }
    public static long toneMapDirectRenderPassHandle() { return toneMapDirectRenderPassHandle; }
    public long toneMapDirectFramebuffer(int imageIndex) { return toneMapDirectFramebuffers[imageIndex]; }
    public long histogramBuffer() { return histogramBuffer; }
    public long luminanceBuffer() { return luminanceBuffer; }

    public static long volumetricRenderPassHandle() { return volumetricRenderPass; }
    public long volumetricOutputImageView() { return volumetricOutputImageView; }
    public long volumetricFramebuffer() { return volumetricFramebuffer; }
    public static long uiRenderPassHandle() { return uiRenderPassHandle; }
    public long uiFramebuffer(int imageIndex) { return uiFramebuffers[imageIndex]; }

    public static long outlineRenderPassHandle() { return outlineRenderPassHandle; }
    public long outlineColorImageView() { return outlineColorImageView; }
    public long outlineFramebuffer() { return outlineFramebuffer; }

    public long velocityImageView() { return velocityImageView; }
    public long velocityDepthView() { return velocityDepthView; }
    public static long velocityRenderPassHandle() { return velocityRenderPassHandle; }
    public long velocityFramebuffer() { return velocityFramebuffer; }
    public long ssaoImageView() { return ssaoImageView; }
    public long ssaoBlurImageView() { return ssaoBlurImageView; }
    public long velocityImage() { return velocityImage; }
    public long ssaoImage() { return ssaoImage; }
    public long ssaoBlurImage() { return ssaoBlurImage; }
    public long reconstructedVelocityImageView() { return reconstructedVelocityView; }
    public long reconstructedVelocityImage() { return reconstructedVelocityImage; }
    public long tileMaxVelocityImageView() { return tileMaxVelocityView; }
    public long tileMaxVelocityImage() { return tileMaxVelocityImage; }
    public long dilatedVelocityImageView() { return dilatedVelocityView; }
    public long dilatedVelocityImage() { return dilatedVelocityImage; }
    public long taaOutputImageView() { return taaOutputImageView; }
    public long[][] taaHistoryImageView() { return taaHistoryImageView; }
    public static long taaRenderPassHandle() { return taaRenderPassHandle; }
    public long taaFramebuffer(int slot, int historyBank) { return taaFramebuffers[slot][historyBank]; }
    public Buffer occlusionReadbackBuffer() { return occlusionReadbackBuffer; }

    // CLASSES & RECORDS -----------------------------------------------------------------------------------------------

    public record QueueFamilyIndices(Integer graphicsFamily, Integer presentFamily) {
        public boolean isComplete() {
            return graphicsFamily != null && presentFamily != null;
        }
    }
    public record SwapchainSupportDetails(
            int minImageCount,
            int maxImageCount,
            int currentExtentWidth,
            int currentExtentHeight,
            int formatCount,
            int presentModeCount
    ) {public boolean isUsable() {return formatCount > 0 && presentModeCount > 0;}}
    private record SwapchainBundle(
            long handle,
            long[] images,
            int imageFormat,
            int extentWidth,
            int extentHeight
    ) {}
    private record SwapchainChoice(
            int format,
            int colorSpace,
            int presentMode,
            int extentWidth,
            int extentHeight,
            int currentTransform
    ) {}
    public class FrameBuffers
    {
        private final long handle;
        public FrameBuffers (MsaaColorBuffer msaaColor, DepthBuffer depthBuffer, GBuffer gBuffer) {
            try (MemoryStack stack = stackPush()) {
                VkFramebufferCreateInfo createInfo = VkFramebufferCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                        .renderPass(renderPassHandle())
                        .pAttachments(stack.longs(msaaColor.imageView(), depthBuffer.imageView(), hdrColorImageView,
                                gBuffer.albedoView(), gBuffer.normalView(), gBuffer.positionView(),
                                gBufferDepth.imageView(), gBuffer.idView()))
                        .width(swapchainExtentWidth())
                        .height(swapchainExtentHeight())
                        .layers(1);
                LongBuffer handleBuf = stack.mallocLong(1);
                int result = vkCreateFramebuffer(device(), createInfo, null, handleBuf);
                if (result != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create framebuffer. VkResult: " + result);
                handle = handleBuf.get(0);
            }
        }
        public long get(int index) {return handle;}
        public int count() {return 1;}
        public void close() {vkDestroyFramebuffer(device(), handle, null);}
    }

    public class DepthBuffer
    {
        public static final int DEPTH_FORMAT = VK_FORMAT_D32_SFLOAT;
        private final long image;
        private final long memory;
        private final long imageView;

        public DepthBuffer() {
            this(msaaSamples);
        }

        public DepthBuffer(int samples) {
            try (MemoryStack stack = stackPush()) {
                // CREATE IMAGE
                VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                        .imageType(VK_IMAGE_TYPE_2D)
                        .format(DEPTH_FORMAT)
                        .mipLevels(1)
                        .arrayLayers(1)
                        .samples(samples)
                        .tiling(VK_IMAGE_TILING_OPTIMAL)
                        .usage(VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT
                                | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT)
                        .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);

                imageInfo.extent()
                        .width(swapchainExtentWidth())
                        .height(swapchainExtentHeight())
                        .depth(1);

                LongBuffer handleBuf = stack.mallocLong(1);
                int result = vkCreateImage(device(), imageInfo, null, handleBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create depth image. VkResult: " + result);
                }
                image = handleBuf.get(0);

                // ALLOCATE MEMORY
                VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
                vkGetImageMemoryRequirements(device(), image, memReqs);

                VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                        .allocationSize(memReqs.size())
                        .memoryTypeIndex(findMemoryType(stack, memReqs.memoryTypeBits()
                        ));

                LongBuffer memBuf = stack.mallocLong(1);
                result = vkAllocateMemory(device(), allocInfo, null, memBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to allocate depth image memory. VkResult: " + result);
                }
                memory = memBuf.get(0);

                result = vkBindImageMemory(device(), image, memory, 0);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to bind depth image memory. VkResult: " + result);
                }

                // CREATE IMAGE VIEW
                VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(image)
                        .viewType(VK_IMAGE_VIEW_TYPE_2D)
                        .format(DEPTH_FORMAT)
                        .subresourceRange(r -> r
                                .aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT)
                                .baseMipLevel(0)
                                .levelCount(1)
                                .baseArrayLayer(0)
                                .layerCount(1));

                handleBuf.clear();
                result = vkCreateImageView(device(), viewInfo, null, handleBuf);
                if (result != VK_SUCCESS) {
                    throw new IllegalStateException("Failed to create depth image view. VkResult: " + result);
                }
                imageView = handleBuf.get(0);
            }
        }
        private int findMemoryType(MemoryStack stack, int typeFilter) {
            VkPhysicalDeviceMemoryProperties memProperties = VkPhysicalDeviceMemoryProperties.malloc(stack);
            vkGetPhysicalDeviceMemoryProperties(physicalDevice(), memProperties);

            for (int i = 0; i < memProperties.memoryTypeCount(); i++) {
                boolean typeMatches = (typeFilter & (1 << i)) != 0;
                boolean propertiesMatch = (memProperties.memoryTypes(i).propertyFlags() & VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) == VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT;
                if (typeMatches && propertiesMatch) {
                    return i;
                }
            }

            throw new IllegalStateException("Failed to find suitable memory type for depth buffer.");
        }
        public long imageView() {
            return imageView;
        }
        public long image() {return image;}
        public void close() {
            vkDestroyImageView(device(), imageView, null);
            vkDestroyImage(device(), image, null);
            vkFreeMemory(device(), memory, null);
        }
    }
    public class GBuffer {
        private final long albedoImage, albedoMemory, albedoView;
        private final long normalImage, normalMemory, normalView;
        private final long positionImage, positionMemory, positionView;
        private final long idImage, idMemory, idView;

        public GBuffer() {
            long[] albedo   = createAttachment(VK_FORMAT_R8G8B8A8_UNORM,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT);
            long[] normal   = createAttachment(VK_FORMAT_R16G16B16A16_SFLOAT,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT);
            long[] position = createAttachment(VK_FORMAT_R32G32B32A32_SFLOAT,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT
                            | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT);
            long[] id       = createAttachment(VK_FORMAT_R32_UINT,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT);

            albedoImage   = albedo[0];   albedoMemory   = albedo[1];   albedoView   = albedo[2];
            normalImage   = normal[0];   normalMemory   = normal[1];   normalView   = normal[2];
            positionImage = position[0]; positionMemory = position[1]; positionView = position[2];
            idImage       = id[0];       idMemory       = id[1];       idView       = id[2];
        }

        private long[] createAttachment(int format, int usage) {
            try (MemoryStack stack = stackPush()) {
                // IMAGE
                VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                        .imageType(VK_IMAGE_TYPE_2D)
                        .format(format)
                        .mipLevels(1)
                        .arrayLayers(1)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .tiling(VK_IMAGE_TILING_OPTIMAL)
                        .usage(usage)
                        .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                        .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
                imageInfo.extent().width(swapchainExtentWidth()).height(swapchainExtentHeight()).depth(1);

                LongBuffer handleBuf = stack.mallocLong(1);
                if (vkCreateImage(device(), imageInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create GBuffer image.");
                long image = handleBuf.get(0);

                // MEMORY
                VkMemoryRequirements memReqs = VkMemoryRequirements.malloc(stack);
                vkGetImageMemoryRequirements(device(), image, memReqs);
                VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                        .allocationSize(memReqs.size())
                        .memoryTypeIndex(findMemoryType(memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));
                handleBuf.clear();
                if (vkAllocateMemory(device(), allocInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to allocate GBuffer memory.");
                long memory = handleBuf.get(0);
                vkBindImageMemory(device(), image, memory, 0);

                // VIEW
                VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(image)
                        .viewType(VK_IMAGE_VIEW_TYPE_2D)
                        .format(format)
                        .subresourceRange(r -> r
                                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                .baseMipLevel(0).levelCount(1)
                                .baseArrayLayer(0).layerCount(1));
                handleBuf.clear();
                if (vkCreateImageView(device(), viewInfo, null, handleBuf) != VK_SUCCESS)
                    throw new IllegalStateException("Failed to create GBuffer image view.");
                long view = handleBuf.get(0);

                return new long[]{image, memory, view};
            }
        }

        public long albedoView()   { return albedoView; }
        public long normalView()   { return normalView; }
        public long normalImage()  { return normalImage; }
        public long positionView() { return positionView; }
        public long positionImage() { return positionImage; }
        public long idView()       { return idView; }
        public long idImage()      { return idImage; }

        public void close() {
            vkDestroyImageView(device(), albedoView,   null);
            vkDestroyImageView(device(), normalView,   null);
            vkDestroyImageView(device(), positionView, null);
            vkDestroyImageView(device(), idView,       null);
            vkDestroyImage(device(), albedoImage,   null);
            vkDestroyImage(device(), normalImage,   null);
            vkDestroyImage(device(), positionImage, null);
            vkDestroyImage(device(), idImage,       null);
            vkFreeMemory(device(), albedoMemory,   null);
            vkFreeMemory(device(), normalMemory,   null);
            vkFreeMemory(device(), positionMemory, null);
            vkFreeMemory(device(), idMemory,       null);
        }
    }

    // HELPERS ---------------------------------------------------------------------------------------------------------

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    // CLOSING ---------------------------------------------------------------------------------------------------------

    @Override
    public void close() {
        if (closed) {return;}
        vkDeviceWaitIdle(device);

        for (int slot = 0; slot < MAX_FRAMES_IN_FLIGHT; slot++) {
            for (int bank = 0; bank < 2; bank++) {
                vkDestroyFramebuffer(device, taaFramebuffers[slot][bank], null);
            }
        }
        vkDestroyRenderPass(device, taaRenderPassHandle, null);
        occlusionReadbackBuffer.close();

        for (int slot = 0; slot < MAX_FRAMES_IN_FLIGHT; slot++) {
            for (int bank = 0; bank < 2; bank++) {
                vkDestroyImageView(device, taaHistoryImageView[slot][bank], null);
                vkDestroyImage(device, taaHistoryImage[slot][bank], null);
                vkFreeMemory(device, taaHistoryImageMemory[slot][bank], null);
            }
        }
        vkDestroyImageView(device, taaOutputImageView, null);
        vkDestroyImage(device, taaOutputImage, null);
        vkFreeMemory(device, taaOutputImageMemory, null);
        vkDestroyImageView(device, ssaoBlurImageView, null);
        vkDestroyImage(device, ssaoBlurImage, null);
        vkFreeMemory(device, ssaoBlurImageMemory, null);
        vkDestroyImageView(device, ssaoImageView, null);
        vkDestroyImage(device, ssaoImage, null);
        vkFreeMemory(device, ssaoImageMemory, null);
        vkDestroyImageView(device, velocityImageView, null);
        vkDestroyImage(device, velocityImage, null);
        vkFreeMemory(device, velocityImageMemory, null);
        vkDestroyImageView(device, velocityDepthView, null);
        vkDestroyImage(device, velocityDepthImage, null);
        vkFreeMemory(device, velocityDepthMemory, null);
        vkDestroyFramebuffer(device, velocityFramebuffer, null);
        vkDestroyRenderPass(device, velocityRenderPassHandle, null);
        vkDestroyImageView(device, reconstructedVelocityView, null);
        vkDestroyImage(device, reconstructedVelocityImage, null);
        vkFreeMemory(device, reconstructedVelocityMemory, null);
        vkDestroyImageView(device, tileMaxVelocityView, null);
        vkDestroyImage(device, tileMaxVelocityImage, null);
        vkFreeMemory(device, tileMaxVelocityMemory, null);
        vkDestroyImageView(device, dilatedVelocityView, null);
        vkDestroyImage(device, dilatedVelocityImage, null);
        vkFreeMemory(device, dilatedVelocityMemory, null);

        vkDestroyBuffer(device, histogramBuffer, null);
        vkFreeMemory(device, histogramBufferMemory, null);
        vkDestroyBuffer(device, luminanceBuffer, null);
        vkFreeMemory(device, luminanceBufferMemory, null);

        vkDestroyFramebuffer(device, volumetricFramebuffer, null);
        vkDestroyImageView(device, volumetricOutputImageView, null);
        vkDestroyImage(device, volumetricOutputImage, null);
        vkFreeMemory(device, volumetricOutputImageMemory, null);

        vkDestroyFramebuffer(device, outlineFramebuffer, null);
        vkDestroyImageView(device, outlineColorImageView, null);
        vkDestroyImage(device, outlineColorImage, null);
        vkFreeMemory(device, outlineColorImageMemory, null);

        for (long fb : uiFramebuffers) vkDestroyFramebuffer(device, fb, null);
        for (long fb : fxaaFramebuffers) vkDestroyFramebuffer(device, fb, null);
        for (long fb : toneMapDirectFramebuffers) vkDestroyFramebuffer(device, fb, null);
        vkDestroyRenderPass(device, toneMapDirectRenderPassHandle, null);
        vkDestroyImageView(device, ldrColorImageView, null);
        vkDestroyImage(device, ldrColorImage, null);
        vkFreeMemory(device, ldrColorImageMemory, null);

        vkDestroyFramebuffer(device, transparentFramebuffer, null);

        for (int i = 0; i < 4; i++) {
            vkDestroyImageView(device, momentImageViews[i], null);
            vkDestroyImage(device, momentImages[i], null);
            vkFreeMemory(device, momentImageMemories[i], null);
        }
        vkDestroyImageView(device, revealImageView, null);
        vkDestroyImage(device, revealImage, null);
        vkFreeMemory(device, revealImageMemory, null);
        vkDestroyImageView(device, colorAccumImageView, null);
        vkDestroyImage(device, colorAccumImage, null);
        vkFreeMemory(device, colorAccumImageMemory, null);

        for (long imageView : swapchainImageViews) {
            vkDestroyImageView(device, imageView, null);
        }
        gBufferDepth.close();
        depthBuffer.close();
        msaaColorBuffer.close();
        frameBuffers.close();

        vkDestroyImageView(device, hdrColorImageView, null);
        vkDestroyImage(device, hdrColorImage, null);
        vkFreeMemory(device, hdrColorImageMemory, null);
        gBuffer.close();
        vkDestroySwapchainKHR(device, swapchain, null);
        vkDestroyCommandPool(device, commandPool, null);
        vkDestroyDevice(device, null);
        vkDestroySurfaceKHR(instance, surface, null);
        vkDestroyInstance(instance, null);

        closed = true;
    }
}
