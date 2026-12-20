/*
 * hakuX HLE GPU — relighting por profundidade: a conversão do depth da
 * cena para o slot do display.
 *
 * O depth do guest vive numa superfície NV2A (D24S8, F24S8, D16 ou F16,
 * conforme o título) que o jogo reusa no frame seguinte; o presenter é
 * assíncrono, então segurar a referência seria corrida. No swap, com o
 * relighting ligado, este passe fullscreen converte o depth escolhido
 * (heurística conservadora em back.c) para uma imagem R32F do slot do
 * display, no mesmo command buffer/submit do frame de cor: o presenter
 * recebe cor e depth do mesmo frame, alinhados 1:1. Desligado, este
 * passe nunca é gravado (zero cópia extra).
 *
 * A conversão normaliza formato, recorte (a região mostrada do swap) e
 * escala de uma vez, amostrando o texel mais próximo: depth não se
 * interpola. Saída: 0 = perto, 1 = longe (convenção D3D/NV2A).
 */
#include "hw/xbox/hle/base.h"
#include "hw/xbox/hle/hle.h"
#include "hw/xbox/hle/shader/glsl_compile.h"
#include "hw/xbox/hle/vk/back_int.h"

#define T (g_hvk.t)
#define RL_SLOTS    HLE_FRAMES          /* um por command buffer em voo */
#define RL_PER_SLOT 4                   /* conversões por gravação */

static const char k_vs[] =
    "#version 450\n"
    "layout(location = 0) out vec2 uv;\n"
    "void main() {\n"
    "  vec2 p = vec2((gl_VertexIndex << 1) & 2, gl_VertexIndex & 2);\n"
    "  uv = p;\n"
    "  gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);\n"
    "}\n";

/* pc.src: xy = tamanho da região mostrada do depth, em texels do host;
 * z = minz e w = 1/(maxz-minz) da viewport da cena (back.c valida o
 * range; aqui ele é normalizado para 0..1). O destino é o slot do
 * display (mesmo tamanho da cor): cada pixel do destino lê o texel de
 * depth correspondente, sem filtrar. */
static const char k_fs[] =
    "#version 450\n"
    "layout(set = 0, binding = 0) uniform sampler2D zt;\n"
    "layout(push_constant) uniform P { vec4 src; } pc;\n"
    "layout(location = 0) in vec2 uv;\n"
    "layout(location = 0) out vec4 o;\n"
    "void main() {\n"
    "  ivec2 top = ivec2(pc.src.xy) - 1;\n"
    "  ivec2 q = clamp(ivec2(uv * pc.src.xy), ivec2(0), top);\n"
    "  float raw = texelFetch(zt, q, 0).r;\n"
    "  float d = clamp((raw - pc.src.z) * pc.src.w, 0.0, 1.0);\n"
    "  o = vec4(d, 0.0, 0.0, 1.0);\n"
    "}\n";

static struct {
    bool ready, failed;
    VkDescriptorSetLayout dsl;
    VkPipelineLayout pl;
    VkPipeline pipe;
    VkSampler smp;
    VkDescriptorPool pool;
    VkDescriptorSet set[RL_SLOTS][RL_PER_SLOT];
    unsigned slot, used;
    uint64_t rec;                       /* submits quando a gravação começou */
} g_rl;

static VkShaderModule module(HleShaderStage st, const char *src)
{
    size_t n = 0;
    uint32_t *spv = hle_glsl_compile(st, src, &n);
    if (!spv) {
        return VK_NULL_HANDLE;
    }
    VkShaderModuleCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,
                                    .codeSize = n * 4, .pCode = spv };
    VkShaderModule m = VK_NULL_HANDLE;
    T.vkCreateShaderModule(g_hvk.dev, &ci, NULL, &m);
    g_free(spv);
    return m;
}

static bool init(void)
{
    if (g_rl.ready || g_rl.failed) {
        return g_rl.ready;
    }
    g_rl.failed = true;                 /* até tudo abaixo dar certo */
    VkDescriptorSetLayoutBinding b = {
        0, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_FRAGMENT_BIT, NULL };
    VkDescriptorSetLayoutCreateInfo dci = {
        .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO,
        .bindingCount = 1, .pBindings = &b };
    VkPushConstantRange pr = { VK_SHADER_STAGE_FRAGMENT_BIT, 0, 16 };
    VkPipelineLayoutCreateInfo pli = { .sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO,
                                       .setLayoutCount = 1, .pSetLayouts = &g_rl.dsl,
                                       .pushConstantRangeCount = 1, .pPushConstantRanges = &pr };
    VkSamplerCreateInfo sci = {
        .sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO,
        .magFilter = VK_FILTER_NEAREST, .minFilter = VK_FILTER_NEAREST,
        .mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST,
        .addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
        .addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
        .addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, .maxLod = 0.0f };
    VkDescriptorPoolSize ps = { VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                                RL_SLOTS * RL_PER_SLOT };
    VkDescriptorPoolCreateInfo dpi = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO,
                                       .maxSets = RL_SLOTS * RL_PER_SLOT, .poolSizeCount = 1,
                                       .pPoolSizes = &ps };
    if (T.vkCreateDescriptorSetLayout(g_hvk.dev, &dci, NULL, &g_rl.dsl) != VK_SUCCESS ||
        T.vkCreatePipelineLayout(g_hvk.dev, &pli, NULL, &g_rl.pl) != VK_SUCCESS ||
        T.vkCreateSampler(g_hvk.dev, &sci, NULL, &g_rl.smp) != VK_SUCCESS ||
        T.vkCreateDescriptorPool(g_hvk.dev, &dpi, NULL, &g_rl.pool) != VK_SUCCESS) {
        hle_log("hakuX-hle-back", "relighting: preparação da conversão de depth falhou; efeito não atua");
        return false;
    }
    VkDescriptorSetLayout ls[RL_SLOTS * RL_PER_SLOT];
    for (unsigned i = 0; i < ARRAY_SIZE(ls); i++) {
        ls[i] = g_rl.dsl;
    }
    VkDescriptorSetAllocateInfo dai = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,
                                        .descriptorPool = g_rl.pool,
                                        .descriptorSetCount = ARRAY_SIZE(ls), .pSetLayouts = ls };
    VkShaderModule vm = module(HLE_SHADER_VERTEX, k_vs);
    VkShaderModule fm = module(HLE_SHADER_FRAGMENT, k_fs);
    if (vm && fm) {
        VkPipelineShaderStageCreateInfo st[2] = {
            { .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
              .stage = VK_SHADER_STAGE_VERTEX_BIT, .module = vm, .pName = "main" },
            { .sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
              .stage = VK_SHADER_STAGE_FRAGMENT_BIT, .module = fm, .pName = "main" },
        };
        VkPipelineVertexInputStateCreateInfo vi = {
            .sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO };
        VkPipelineInputAssemblyStateCreateInfo ia = {
            .sType = VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO,
            .topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST };
        VkPipelineViewportStateCreateInfo vp = {
            .sType = VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO,
            .viewportCount = 1, .scissorCount = 1 };
        VkPipelineRasterizationStateCreateInfo rs = {
            .sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO,
            .polygonMode = VK_POLYGON_MODE_FILL, .cullMode = VK_CULL_MODE_NONE, .lineWidth = 1.0f };
        VkPipelineMultisampleStateCreateInfo ms = {
            .sType = VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO,
            .rasterizationSamples = VK_SAMPLE_COUNT_1_BIT };
        VkPipelineColorBlendAttachmentState cba = { .colorWriteMask = 0xF };
        VkPipelineColorBlendStateCreateInfo cb = {
            .sType = VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO,
            .attachmentCount = 1, .pAttachments = &cba };
        VkDynamicState dyn[2] = { VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR };
        VkPipelineDynamicStateCreateInfo dy = {
            .sType = VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO,
            .dynamicStateCount = 2, .pDynamicStates = dyn };
        VkFormat cf = VK_FORMAT_R32_SFLOAT;
        VkPipelineRenderingCreateInfo ri = {
            .sType = VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO,
            .colorAttachmentCount = 1, .pColorAttachmentFormats = &cf };
        VkGraphicsPipelineCreateInfo gci = {
            .sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO, .pNext = &ri,
            .stageCount = 2, .pStages = st, .pVertexInputState = &vi, .pInputAssemblyState = &ia,
            .pViewportState = &vp, .pRasterizationState = &rs, .pMultisampleState = &ms,
            .pColorBlendState = &cb, .pDynamicState = &dy, .layout = g_rl.pl };
        T.vkCreateGraphicsPipelines(g_hvk.dev, VK_NULL_HANDLE, 1, &gci, NULL, &g_rl.pipe);
    }
    if (vm) {
        T.vkDestroyShaderModule(g_hvk.dev, vm, NULL);
    }
    if (fm) {
        T.vkDestroyShaderModule(g_hvk.dev, fm, NULL);
    }
    if (T.vkAllocateDescriptorSets(g_hvk.dev, &dai, &g_rl.set[0][0]) != VK_SUCCESS ||
        !g_rl.pipe) {
        hle_log("hakuX-hle-back", "relighting: pipeline da conversão de depth falhou; efeito não atua");
        return false;
    }
    g_rl.failed = false;
    g_rl.ready = true;
    hle_log("hakuX-hle-back", "relighting: conversão de depth para R32F pronta");
    return true;
}

/* Um descriptor set desta gravação (NULL: acabaram). */
static VkDescriptorSet slot_set(unsigned slot)
{
    slot %= RL_SLOTS;
    uint64_t rec = hle_back_submits();
    if (slot != g_rl.slot || rec != g_rl.rec) {
        g_rl.slot = slot;
        g_rl.rec = rec;
        g_rl.used = 0;
    }
    return g_rl.used < RL_PER_SLOT ? g_rl.set[slot][g_rl.used++] : VK_NULL_HANDLE;
}

bool hle_relight_depth_convert(VkCommandBuffer cb, unsigned frame_slot,
                               HleVkSurf *ds, uint32_t sw, uint32_t sh,
                               VkImage dst, VkImageView dst_view,
                               uint32_t dw, uint32_t dh,
                               float minz, float inv_range)
{
    if (!init() || !ds || ds->d.parent || !dst || !dst_view || !sw || !sh ||
        !dw || !dh || !isfinite(minz) || !isfinite(inv_range) ||
        inv_range <= 0.0f) {
        return false;
    }
    VkImageView zv = hle_zread_depth_view(ds);
    if (!zv) {
        static bool s_warned;
        if (!s_warned) {
            s_warned = true;
            hle_log("hakuX-hle-back",
                    "relighting: sem view de depth da superfície %u; efeito não atua neste frame",
                    ds->id);
        }
        return false;
    }
    VkDescriptorSet set = slot_set(frame_slot);
    if (!set) {
        return false;
    }
    hle_surf_transition(cb, ds, VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL);
    VkDescriptorImageInfo ii = { g_rl.smp, zv, ds->layout };
    VkWriteDescriptorSet w = { .sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, .dstSet = set,
                               .dstBinding = 0, .descriptorCount = 1,
                               .descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                               .pImageInfo = &ii };
    T.vkUpdateDescriptorSets(g_hvk.dev, 1, &w, 0, NULL);
    hle_img_barrier(cb, dst, VK_IMAGE_ASPECT_COLOR_BIT, VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
    VkRenderingAttachmentInfo ca = {
        .sType = VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO, .imageView = dst_view,
        .imageLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
        .loadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE, .storeOp = VK_ATTACHMENT_STORE_OP_STORE };
    VkRenderingInfo ri = { .sType = VK_STRUCTURE_TYPE_RENDERING_INFO,
                           .renderArea = { { 0, 0 }, { dw, dh } }, .layerCount = 1,
                           .colorAttachmentCount = 1, .pColorAttachments = &ca };
    T.vkCmdBeginRendering(cb, &ri);
    VkViewport vp = { 0, 0, (float)dw, (float)dh, 0.0f, 1.0f };
    VkRect2D sc = { { 0, 0 }, { dw, dh } };
    const float pc[4] = { (float)sw, (float)sh, minz, inv_range };
    T.vkCmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, g_rl.pipe);
    hle_draw_state_lost();
    T.vkCmdSetViewport(cb, 0, 1, &vp);
    T.vkCmdSetScissor(cb, 0, 1, &sc);
    T.vkCmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, g_rl.pl, 0, 1, &set, 0, NULL);
    T.vkCmdPushConstants(cb, g_rl.pl, VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(pc), pc);
    T.vkCmdDraw(cb, 3, 1, 0, 0);
    T.vkCmdEndRendering(cb);
    hle_img_barrier(cb, dst, VK_IMAGE_ASPECT_COLOR_BIT,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    return true;
}
