// Vulkan 计算着色器加速模块（动态加载 libvulkan.so，设备不支持时安全回退）。
// 负责：初始化 GPU 计算设备，并把一批模组文件名的「小写化 + 后缀/特征分类」
// 通过 SPIR-V 计算着色器并行完成。全部失败路径返回错误码，不抛出异常。
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>

#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>

#define OUT_WORDS_PER_ITEM 64u

typedef struct {
    int inited;
    int ok;
    char err[256];
    char name[256];
    int dev_type;
    void *lib;

    VkInstance instance;
    VkPhysicalDevice phys;
    VkDevice device;
    VkQueue queue;
    uint32_t family;

    VkCommandPool cmd_pool;
    VkCommandBuffer cmd;

    VkShaderModule shader;
    VkDescriptorSetLayout dsl;
    VkPipelineLayout layout;
    VkPipeline pipeline;

    VkDescriptorPool desc_pool;
    VkDescriptorSet desc_set;
    VkFence fence;

    PFN_vkCreateInstance vkCreateInstance;
    PFN_vkDestroyInstance vkDestroyInstance;
    PFN_vkEnumeratePhysicalDevices vkEnumeratePhysicalDevices;
    PFN_vkGetPhysicalDeviceQueueFamilyProperties vkGetPhysicalDeviceQueueFamilyProperties;
    PFN_vkGetPhysicalDeviceMemoryProperties vkGetPhysicalDeviceMemoryProperties;
    PFN_vkGetPhysicalDeviceProperties vkGetPhysicalDeviceProperties;
    PFN_vkCreateDevice vkCreateDevice;
    PFN_vkDestroyDevice vkDestroyDevice;
    PFN_vkGetDeviceQueue vkGetDeviceQueue;
    PFN_vkCreateCommandPool vkCreateCommandPool;
    PFN_vkDestroyCommandPool vkDestroyCommandPool;
    PFN_vkAllocateCommandBuffers vkAllocateCommandBuffers;
    PFN_vkFreeCommandBuffers vkFreeCommandBuffers;
    PFN_vkResetCommandBuffer vkResetCommandBuffer;
    PFN_vkBeginCommandBuffer vkBeginCommandBuffer;
    PFN_vkEndCommandBuffer vkEndCommandBuffer;
    PFN_vkCmdBindPipeline vkCmdBindPipeline;
    PFN_vkCmdBindDescriptorSets vkCmdBindDescriptorSets;
    PFN_vkCmdPushConstants vkCmdPushConstants;
    PFN_vkCmdDispatch vkCmdDispatch;
    PFN_vkCreateBuffer vkCreateBuffer;
    PFN_vkDestroyBuffer vkDestroyBuffer;
    PFN_vkGetBufferMemoryRequirements vkGetBufferMemoryRequirements;
    PFN_vkAllocateMemory vkAllocateMemory;
    PFN_vkFreeMemory vkFreeMemory;
    PFN_vkBindBufferMemory vkBindBufferMemory;
    PFN_vkMapMemory vkMapMemory;
    PFN_vkUnmapMemory vkUnmapMemory;
    PFN_vkCreateShaderModule vkCreateShaderModule;
    PFN_vkDestroyShaderModule vkDestroyShaderModule;
    PFN_vkCreateDescriptorSetLayout vkCreateDescriptorSetLayout;
    PFN_vkDestroyDescriptorSetLayout vkDestroyDescriptorSetLayout;
    PFN_vkCreatePipelineLayout vkCreatePipelineLayout;
    PFN_vkDestroyPipelineLayout vkDestroyPipelineLayout;
    PFN_vkCreateComputePipelines vkCreateComputePipelines;
    PFN_vkDestroyPipeline vkDestroyPipeline;
    PFN_vkCreateDescriptorPool vkCreateDescriptorPool;
    PFN_vkDestroyDescriptorPool vkDestroyDescriptorPool;
    PFN_vkAllocateDescriptorSets vkAllocateDescriptorSets;
    PFN_vkUpdateDescriptorSets vkUpdateDescriptorSets;
    PFN_vkCreateFence vkCreateFence;
    PFN_vkDestroyFence vkDestroyFence;
    PFN_vkResetFences vkResetFences;
    PFN_vkQueueSubmit vkQueueSubmit;
    PFN_vkWaitForFences vkWaitForFences;
} GpuState;

static GpuState g;

static void set_err(const char *msg) {
    if (!msg) msg = "未知错误";
    snprintf(g.err, sizeof(g.err), "%s", msg);
}

#define LOAD_FN(fn)                                                            \
    do {                                                                       \
        g.fn = (PFN_##fn)dlsym(g.lib, #fn);                                    \
        if (!g.fn) {                                                           \
            set_err("加载 Vulkan 函数失败: " #fn);                             \
            return -1;                                                         \
        }                                                                      \
    } while (0)

typedef struct {
    VkBuffer buf;
    VkDeviceMemory mem;
    void *mapped;
    VkDeviceSize size;
} GpuBuf;

static int find_mem_type(uint32_t type_bits, VkMemoryPropertyFlags want) {
    VkPhysicalDeviceMemoryProperties mp;
    memset(&mp, 0, sizeof(mp));
    g.vkGetPhysicalDeviceMemoryProperties(g.phys, &mp);
    for (uint32_t i = 0; i < mp.memoryTypeCount; i++) {
        if ((type_bits & (1u << i)) &&
            (mp.memoryTypes[i].propertyFlags & want) == want) {
            return (int)i;
        }
    }
    return -1;
}

static int make_buf(VkDeviceSize size, VkBufferUsageFlags usage, GpuBuf *out) {
    memset(out, 0, sizeof(*out));
    if (size < 4) size = 4;
    VkBufferCreateInfo bci;
    memset(&bci, 0, sizeof(bci));
    bci.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
    bci.size = size;
    bci.usage = usage;
    bci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    VkResult r = g.vkCreateBuffer(g.device, &bci, NULL, &out->buf);
    if (r != VK_SUCCESS) {
        set_err("vkCreateBuffer 失败");
        return -1;
    }
    VkMemoryRequirements req;
    memset(&req, 0, sizeof(req));
    g.vkGetBufferMemoryRequirements(g.device, out->buf, &req);
    int mt = find_mem_type(req.memoryTypeBits,
                           VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT |
                           VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    if (mt < 0) {
        set_err("未找到可用的 host-visible 显存类型");
        g.vkDestroyBuffer(g.device, out->buf, NULL);
        out->buf = VK_NULL_HANDLE;
        return -1;
    }
    VkMemoryAllocateInfo mai;
    memset(&mai, 0, sizeof(mai));
    mai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    mai.allocationSize = req.size;
    mai.memoryTypeIndex = (uint32_t)mt;
    r = g.vkAllocateMemory(g.device, &mai, NULL, &out->mem);
    if (r != VK_SUCCESS) {
        set_err("vkAllocateMemory 失败");
        g.vkDestroyBuffer(g.device, out->buf, NULL);
        out->buf = VK_NULL_HANDLE;
        return -1;
    }
    r = g.vkBindBufferMemory(g.device, out->buf, out->mem, 0);
    if (r != VK_SUCCESS) {
        set_err("vkBindBufferMemory 失败");
        g.vkFreeMemory(g.device, out->mem, NULL);
        g.vkDestroyBuffer(g.device, out->buf, NULL);
        memset(out, 0, sizeof(*out));
        return -1;
    }
    out->size = size;
    r = g.vkMapMemory(g.device, out->mem, 0, size, 0, &out->mapped);
    if (r != VK_SUCCESS) {
        set_err("vkMapMemory 失败");
        g.vkFreeMemory(g.device, out->mem, NULL);
        g.vkDestroyBuffer(g.device, out->buf, NULL);
        memset(out, 0, sizeof(*out));
        return -1;
    }
    return 0;
}

static void free_buf(GpuBuf *b) {
    if (b->mapped && b->mem) {
        g.vkUnmapMemory(g.device, b->mem);
        b->mapped = NULL;
    }
    if (b->buf) {
        g.vkDestroyBuffer(g.device, b->buf, NULL);
        b->buf = VK_NULL_HANDLE;
    }
    if (b->mem) {
        g.vkFreeMemory(g.device, b->mem, NULL);
        b->mem = VK_NULL_HANDLE;
    }
    b->size = 0;
}

static int create_device_and_pipeline(const uint32_t *spv, uint32_t spv_bytes) {
    VkApplicationInfo app;
    memset(&app, 0, sizeof(app));
    app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app.pApplicationName = "PackOptimizer";
    app.applicationVersion = 1;
    app.pEngineName = "packscanner";
    app.engineVersion = 1;
    app.apiVersion = VK_API_VERSION_1_0;

    VkInstanceCreateInfo ici;
    memset(&ici, 0, sizeof(ici));
    ici.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    ici.pApplicationInfo = &app;
    VkResult r = g.vkCreateInstance(&ici, NULL, &g.instance);
    if (r != VK_SUCCESS) {
        set_err("vkCreateInstance 失败（设备不支持 Vulkan）");
        return -1;
    }

    uint32_t pc = 0;
    r = g.vkEnumeratePhysicalDevices(g.instance, &pc, NULL);
    if (r != VK_SUCCESS || pc == 0) {
        set_err("未发现 Vulkan 设备");
        return -1;
    }
    if (pc > 16) pc = 16;
    VkPhysicalDevice devs[16];
    r = g.vkEnumeratePhysicalDevices(g.instance, &pc, devs);
    if (r != VK_SUCCESS || pc == 0) {
        set_err("枚举 Vulkan 设备失败");
        return -1;
    }

    int best = -1;
    int best_score = -1;
    VkPhysicalDeviceProperties best_props;
    memset(&best_props, 0, sizeof(best_props));
    for (uint32_t i = 0; i < pc; i++) {
        VkPhysicalDeviceProperties p;
        memset(&p, 0, sizeof(p));
        g.vkGetPhysicalDeviceProperties(devs[i], &p);
        int score;
        switch (p.deviceType) {
            case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU: score = 40; break;
            case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU: score = 30; break;
            case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU: score = 20; break;
            case VK_PHYSICAL_DEVICE_TYPE_CPU: score = 5; break;
            default: score = 10; break;
        }
        if (score > best_score) {
            best_score = score;
            best = (int)i;
            best_props = p;
        }
    }
    if (best < 0) {
        set_err("没有可用的 Vulkan 设备");
        return -1;
    }
    g.phys = devs[best];
    g.dev_type = (int)best_props.deviceType;
    snprintf(g.name, sizeof(g.name), "%s", best_props.deviceName);

    uint32_t qf_count = 0;
    g.vkGetPhysicalDeviceQueueFamilyProperties(g.phys, &qf_count, NULL);
    if (qf_count == 0 || qf_count > 64) {
        set_err("未获取到 Vulkan 队列族");
        return -1;
    }
    VkQueueFamilyProperties qfp[64];
    memset(qfp, 0, sizeof(qfp));
    g.vkGetPhysicalDeviceQueueFamilyProperties(g.phys, &qf_count, qfp);
    int fam = -1;
    for (uint32_t i = 0; i < qf_count; i++) {
        if ((qfp[i].queueFlags & VK_QUEUE_COMPUTE_BIT) && qfp[i].queueCount > 0) {
            fam = (int)i;
            break;
        }
    }
    if (fam < 0) {
        set_err("Vulkan 设备不支持计算队列");
        return -1;
    }
    g.family = (uint32_t)fam;
    float prio = 1.0f;
    VkDeviceQueueCreateInfo qci;
    memset(&qci, 0, sizeof(qci));
    qci.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
    qci.queueFamilyIndex = g.family;
    qci.queueCount = 1;
    qci.pQueuePriorities = &prio;
    VkDeviceCreateInfo dci;
    memset(&dci, 0, sizeof(dci));
    dci.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
    dci.queueCreateInfoCount = 1;
    dci.pQueueCreateInfos = &qci;
    r = g.vkCreateDevice(g.phys, &dci, NULL, &g.device);
    if (r != VK_SUCCESS) {
        set_err("vkCreateDevice 失败");
        return -1;
    }
    g.vkGetDeviceQueue(g.device, g.family, 0, &g.queue);

    VkCommandPoolCreateInfo cpci;
    memset(&cpci, 0, sizeof(cpci));
    cpci.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    cpci.queueFamilyIndex = g.family;
    cpci.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    r = g.vkCreateCommandPool(g.device, &cpci, NULL, &g.cmd_pool);
    if (r != VK_SUCCESS) {
        set_err("vkCreateCommandPool 失败");
        return -1;
    }
    VkCommandBufferAllocateInfo cbai;
    memset(&cbai, 0, sizeof(cbai));
    cbai.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    cbai.commandPool = g.cmd_pool;
    cbai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cbai.commandBufferCount = 1;
    r = g.vkAllocateCommandBuffers(g.device, &cbai, &g.cmd);
    if (r != VK_SUCCESS) {
        set_err("vkAllocateCommandBuffers 失败");
        return -1;
    }

    VkShaderModuleCreateInfo smci;
    memset(&smci, 0, sizeof(smci));
    smci.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    smci.codeSize = spv_bytes;
    smci.pCode = spv;
    r = g.vkCreateShaderModule(g.device, &smci, NULL, &g.shader);
    if (r != VK_SUCCESS) {
        set_err("创建计算着色器模块失败");
        return -1;
    }

    VkDescriptorSetLayoutBinding binds[3];
    memset(binds, 0, sizeof(binds));
    for (int i = 0; i < 3; i++) {
        binds[i].binding = (uint32_t)i;
        binds[i].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
        binds[i].descriptorCount = 1;
        binds[i].stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;
    }
    VkDescriptorSetLayoutCreateInfo dslci;
    memset(&dslci, 0, sizeof(dslci));
    dslci.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
    dslci.bindingCount = 3;
    dslci.pBindings = binds;
    r = g.vkCreateDescriptorSetLayout(g.device, &dslci, NULL, &g.dsl);
    if (r != VK_SUCCESS) {
        set_err("vkCreateDescriptorSetLayout 失败");
        return -1;
    }

    VkPushConstantRange pcr;
    memset(&pcr, 0, sizeof(pcr));
    pcr.stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;
    pcr.offset = 0;
    pcr.size = 8;
    VkPipelineLayoutCreateInfo plci;
    memset(&plci, 0, sizeof(plci));
    plci.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
    plci.setLayoutCount = 1;
    plci.pSetLayouts = &g.dsl;
    plci.pushConstantRangeCount = 1;
    plci.pPushConstantRanges = &pcr;
    r = g.vkCreatePipelineLayout(g.device, &plci, NULL, &g.layout);
    if (r != VK_SUCCESS) {
        set_err("vkCreatePipelineLayout 失败");
        return -1;
    }

    VkComputePipelineCreateInfo pipe_ci;
    memset(&pipe_ci, 0, sizeof(pipe_ci));
    pipe_ci.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO;
    pipe_ci.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    pipe_ci.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
    pipe_ci.stage.module = g.shader;
    pipe_ci.stage.pName = "main";
    pipe_ci.layout = g.layout;
    r = g.vkCreateComputePipelines(g.device, VK_NULL_HANDLE, 1, &pipe_ci, NULL, &g.pipeline);
    if (r != VK_SUCCESS) {
        set_err("vkCreateComputePipelines 失败");
        return -1;
    }

    VkDescriptorPoolSize ps;
    memset(&ps, 0, sizeof(ps));
    ps.type = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
    ps.descriptorCount = 3;
    VkDescriptorPoolCreateInfo dpci;
    memset(&dpci, 0, sizeof(dpci));
    dpci.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
    dpci.maxSets = 1;
    dpci.poolSizeCount = 1;
    dpci.pPoolSizes = &ps;
    r = g.vkCreateDescriptorPool(g.device, &dpci, NULL, &g.desc_pool);
    if (r != VK_SUCCESS) {
        set_err("vkCreateDescriptorPool 失败");
        return -1;
    }
    VkDescriptorSetAllocateInfo dsai;
    memset(&dsai, 0, sizeof(dsai));
    dsai.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsai.descriptorPool = g.desc_pool;
    dsai.descriptorSetCount = 1;
    dsai.pSetLayouts = &g.dsl;
    r = g.vkAllocateDescriptorSets(g.device, &dsai, &g.desc_set);
    if (r != VK_SUCCESS) {
        set_err("vkAllocateDescriptorSets 失败");
        return -1;
    }

    VkFenceCreateInfo fci;
    memset(&fci, 0, sizeof(fci));
    fci.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
    r = g.vkCreateFence(g.device, &fci, NULL, &g.fence);
    if (r != VK_SUCCESS) {
        set_err("vkCreateFence 失败");
        return -1;
    }
    return 0;
}

// 对外接口 -----------------------------------------------------------------

int po_gpu_init(const uint32_t *spv, uint32_t spv_bytes) {
    if (g.inited) return g.ok ? 0 : -1;
    g.inited = 1;
    memset(g.err, 0, sizeof(g.err));
    if (!spv || spv_bytes == 0) {
        set_err("缺少计算着色器");
        return -1;
    }
    g.lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!g.lib) g.lib = dlopen("libvulkan.so.1", RTLD_NOW | RTLD_LOCAL);
    if (!g.lib) {
        set_err("设备没有 Vulkan 运行库");
        return -1;
    }
    LOAD_FN(vkCreateInstance);
    LOAD_FN(vkDestroyInstance);
    LOAD_FN(vkEnumeratePhysicalDevices);
    LOAD_FN(vkGetPhysicalDeviceQueueFamilyProperties);
    LOAD_FN(vkGetPhysicalDeviceMemoryProperties);
    LOAD_FN(vkGetPhysicalDeviceProperties);
    LOAD_FN(vkCreateDevice);
    LOAD_FN(vkDestroyDevice);
    LOAD_FN(vkGetDeviceQueue);
    LOAD_FN(vkCreateCommandPool);
    LOAD_FN(vkDestroyCommandPool);
    LOAD_FN(vkAllocateCommandBuffers);
    LOAD_FN(vkFreeCommandBuffers);
    LOAD_FN(vkResetCommandBuffer);
    LOAD_FN(vkBeginCommandBuffer);
    LOAD_FN(vkEndCommandBuffer);
    LOAD_FN(vkCmdBindPipeline);
    LOAD_FN(vkCmdBindDescriptorSets);
    LOAD_FN(vkCmdPushConstants);
    LOAD_FN(vkCmdDispatch);
    LOAD_FN(vkCreateBuffer);
    LOAD_FN(vkDestroyBuffer);
    LOAD_FN(vkGetBufferMemoryRequirements);
    LOAD_FN(vkAllocateMemory);
    LOAD_FN(vkFreeMemory);
    LOAD_FN(vkBindBufferMemory);
    LOAD_FN(vkMapMemory);
    LOAD_FN(vkUnmapMemory);
    LOAD_FN(vkCreateShaderModule);
    LOAD_FN(vkDestroyShaderModule);
    LOAD_FN(vkCreateDescriptorSetLayout);
    LOAD_FN(vkDestroyDescriptorSetLayout);
    LOAD_FN(vkCreatePipelineLayout);
    LOAD_FN(vkDestroyPipelineLayout);
    LOAD_FN(vkCreateComputePipelines);
    LOAD_FN(vkDestroyPipeline);
    LOAD_FN(vkCreateDescriptorPool);
    LOAD_FN(vkDestroyDescriptorPool);
    LOAD_FN(vkAllocateDescriptorSets);
    LOAD_FN(vkUpdateDescriptorSets);
    LOAD_FN(vkCreateFence);
    LOAD_FN(vkDestroyFence);
    LOAD_FN(vkResetFences);
    LOAD_FN(vkQueueSubmit);
    LOAD_FN(vkWaitForFences);

    if (create_device_and_pipeline(spv, spv_bytes) != 0) {
        g.ok = 0;
        return -1;
    }
    g.ok = 1;
    return 0;
}

int po_gpu_available(void) { return g.ok; }
const char *po_gpu_name(void) { return g.name; }
const char *po_gpu_error(void) { return g.err; }

const char *po_gpu_kind(void) {
    switch (g.dev_type) {
        case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU: return "discrete";
        case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU: return "integrated";
        case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU: return "virtual";
        case VK_PHYSICAL_DEVICE_TYPE_CPU: return "cpu";
        default: return "other";
    }
}

// text_words: 文件名文本的小端打包 u32（至少 (text_bytes+3)/4 个）
// offsets: count+1 个 u32，每个文件名的起止字节偏移
// out_words: count*64 个 u32 输出
int po_gpu_modsearch(const uint32_t *text_words, uint32_t text_bytes,
                     const uint32_t *offsets, uint32_t count,
                     uint32_t *out_words) {
    if (!g.ok) return -1;
    if (count == 0) return 0;
    if (!text_words || !offsets || !out_words) {
        set_err("GPU 搜索参数为空");
        return -2;
    }
    uint32_t text_word_count = (text_bytes + 3u) / 4u;
    if (text_word_count == 0) text_word_count = 1;

    GpuBuf b_off, b_txt, b_out;
    memset(&b_off, 0, sizeof(b_off));
    memset(&b_txt, 0, sizeof(b_txt));
    memset(&b_out, 0, sizeof(b_out));
    int ret = -3;
    if (make_buf((VkDeviceSize)(count + 1u) * 4u, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, &b_off) != 0) goto done;
    if (make_buf((VkDeviceSize)text_word_count * 4u, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, &b_txt) != 0) goto done;
    if (make_buf((VkDeviceSize)count * OUT_WORDS_PER_ITEM * 4u, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, &b_out) != 0) goto done;

    memcpy(b_off.mapped, offsets, (size_t)(count + 1u) * 4u);
    memcpy(b_txt.mapped, text_words, (size_t)text_word_count * 4u);
    memset(b_out.mapped, 0, (size_t)count * OUT_WORDS_PER_ITEM * 4u);

    VkDescriptorBufferInfo bi[3];
    memset(bi, 0, sizeof(bi));
    bi[0].buffer = b_off.buf; bi[0].offset = 0; bi[0].range = VK_WHOLE_SIZE;
    bi[1].buffer = b_txt.buf; bi[1].offset = 0; bi[1].range = VK_WHOLE_SIZE;
    bi[2].buffer = b_out.buf; bi[2].offset = 0; bi[2].range = VK_WHOLE_SIZE;
    VkWriteDescriptorSet writes[3];
    memset(writes, 0, sizeof(writes));
    for (int i = 0; i < 3; i++) {
        writes[i].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
        writes[i].dstSet = g.desc_set;
        writes[i].dstBinding = (uint32_t)i;
        writes[i].descriptorCount = 1;
        writes[i].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
        writes[i].pBufferInfo = &bi[i];
    }
    g.vkUpdateDescriptorSets(g.device, 3, writes, 0, NULL);

    VkResult r = g.vkResetCommandBuffer(g.cmd, 0);
    if (r != VK_SUCCESS) { set_err("vkResetCommandBuffer 失败"); goto done; }
    VkCommandBufferBeginInfo cbbi;
    memset(&cbbi, 0, sizeof(cbbi));
    cbbi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    cbbi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    r = g.vkBeginCommandBuffer(g.cmd, &cbbi);
    if (r != VK_SUCCESS) { set_err("vkBeginCommandBuffer 失败"); goto done; }

    g.vkCmdBindPipeline(g.cmd, VK_PIPELINE_BIND_POINT_COMPUTE, g.pipeline);
    g.vkCmdBindDescriptorSets(g.cmd, VK_PIPELINE_BIND_POINT_COMPUTE, g.layout,
                              0, 1, &g.desc_set, 0, NULL);
    struct { uint32_t count; uint32_t text_word_count; } pc;
    pc.count = count;
    pc.text_word_count = text_word_count;
    g.vkCmdPushConstants(g.cmd, g.layout, VK_SHADER_STAGE_COMPUTE_BIT, 0, 8, &pc);
    uint32_t groups = (count + 63u) / 64u;
    g.vkCmdDispatch(g.cmd, groups, 1, 1);
    r = g.vkEndCommandBuffer(g.cmd);
    if (r != VK_SUCCESS) { set_err("vkEndCommandBuffer 失败"); goto done; }

    r = g.vkResetFences(g.device, 1, &g.fence);
    if (r != VK_SUCCESS) { set_err("vkResetFences 失败"); goto done; }
    VkSubmitInfo si;
    memset(&si, 0, sizeof(si));
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &g.cmd;
    r = g.vkQueueSubmit(g.queue, 1, &si, g.fence);
    if (r != VK_SUCCESS) { set_err("vkQueueSubmit 失败"); goto done; }
    r = g.vkWaitForFences(g.device, 1, &g.fence, VK_TRUE, 5000000000ULL);
    if (r != VK_SUCCESS) {
        set_err(r == VK_TIMEOUT ? "等待 GPU 计算超时" : "等待 GPU 计算失败");
        goto done;
    }
    memcpy(out_words, b_out.mapped, (size_t)count * OUT_WORDS_PER_ITEM * 4u);
    ret = 0;

done:
    free_buf(&b_out);
    free_buf(&b_txt);
    free_buf(&b_off);
    if (ret != 0) g.ok = 0; // 发生运行时错误后停用 GPU 路径，后续直接回退 CPU
    return ret;
}
