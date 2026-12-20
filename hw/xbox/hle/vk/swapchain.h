/*
 * hakuX HLE GPU — the window's presenter (vk/swapchain.c): the front frame
 * drawn into an Android window through a Vulkan swapchain.
 */
#ifndef HW_XBOX_HLE_VK_SWAPCHAIN_H
#define HW_XBOX_HLE_VK_SWAPCHAIN_H

#include <stdbool.h>
#include <stdint.h>

struct ANativeWindow;

/* A frame smaller than its place in the window: scaled up bilinearly, or by
 * Snapdragon Game Super Resolution or FidelityFX FSR (a larger one is always averaged down). */
enum { HLE_UPSCALE_BILINEAR, HLE_UPSCALE_SGSR, HLE_UPSCALE_FSR };

/* This refresh would put up what win already shows (the same front frame,
 * gamma ramp, window and swapchain, and key: the caller's placement and
 * filters, as at the last present that went through): the caller may skip
 * it, the panel keeping the image. A 30 fps title on a 120 Hz panel drew,
 * submitted and presented each frame four times. */
bool hle_present_unchanged(struct ANativeWindow *win, uint64_t key);
/* LSFG runtime options shared with the Vulkan frame-generation chain. */
void hle_present_set_lsfg(int multiplier, bool performance, int flow_scale);

/* ReShade-style post-processing (color-only, no depth): runs in the present
 * stage after the final filter pass, as a chain of fullscreen passes over a
 * window-sized intermediate. The official shader collection (ReShade
 * "Standard effects" + SweetFX + legacy packs) is downloaded and installed
 * automatically by the app on first use (see ReshadeShaders.kt); v1 runs
 * native GLSL equivalents of the curated color effects below — the .fx
 * files themselves are not compiled yet (a real FX compiler is future
 * work). Depth-buffer effects (MXAO, depth of field) are out of scope
 * here: the depth reaches the present stage only for the relighting
 * pass below (HleRelight), not for this chain or the ReShade runtime. */
typedef struct HlePostFx {
    bool enabled;           /* master switch */
    bool bloom;             /* bloom: bright-pass + blur + add, one pass */
    float bloom_threshold;  /* 0..1, default 0.75 */
    float bloom_strength;   /* 0..2, default 0.6 */
    float bloom_radius;     /* blur radius in px, default 2 */
    bool vibrance;          /* vibrance: saturation up where it is low */
    float vibrance_strength; /* 0..2, default 0.5 */
    bool color;             /* color grading + vignette */
    float saturation;       /* 0..2, default 1 */
    float contrast;         /* 0..2, default 1 */
    float temperature;      /* -1..1, default 0 (negative = cool, positive = warm) */
    float vignette;         /* 0..1, default 0 */
} HlePostFx;
void hle_present_set_postfx(const HlePostFx *postfx);

/* Relighting por profundidade (protótipo, espaço de tela): sombras de
 * contato, oclusão ambiente e bloom seletivo a partir do depth real da
 * cena (convertido para R32F no slot do display no swap, vk/relight.c),
 * com normais reconstruídas do depth. Não é ray tracing: nenhum raio é
 * traçado. Roda na resolução do frame, antes de FXAA/LSFG, para o depth
 * ficar 1:1 com a cor; desligado, nenhum passe ou cópia extra existe.
 * Se o custo médio do passe passar do teto, o presenter recua sozinho
 * (menos amostras, depois desliga) e nomeia o recuo no log em PT-BR. */
typedef struct HleRelight {
    bool enabled;           /* liga/desliga (padrão: desligado) */
    float intensity;        /* 0..1, padrão 0.5; 0 = identidade */
} HleRelight;
void hle_present_set_relight(const HleRelight *relight);
/* Reaplicação pelos args de lançamento (jogo novo no mesmo processo):
 * esquece o recuo por custo da sessão anterior mesmo se as opções forem
 * idênticas — qualidade cheia, custo medido de novo, log se havia recuo.
 * Sem efeito com o relighting desligado. */
void hle_present_relight_reset_cost(void);
/* Estado para diagnóstico: ligado, recuado por custo, qualidade atual
 * (2/1/0 amostras), custo médio do passe em ms (-1: ainda sem medição)
 * e se o último frame tinha depth válido. Qualquer ponteiro pode ser
 * NULL. */
void hle_present_relight_status(bool *enabled, bool *cost_off, int *quality,
                                float *avg_ms, bool *depth_valid);
/* Measured rates: real input frames and total successfully presented output frames. */
void hle_present_lsfg_stats(float *input_fps, float *output_fps);

/* Each display refresh, on the window's thread, these three in order.
 * begin: an image of win's swapchain (made or remade as the window comes,
 * goes or changes size), waiting for one: the panel's pace. *w, *h: the
 * window's size. false: nothing to draw into (the HLE GPU not up yet, no
 * window): skip this refresh, no frame or end. */
bool hle_present_begin(struct ANativeWindow *win, uint32_t *w, uint32_t *h);
/* frame: the front frame, held until a newer one is taken; its size, false
 * when there is none yet. */
bool hle_present_frame(uint32_t *w, uint32_t *h);
/* end: the frame drawn into the window's middle (sx, sy: its half size in
 * clip space, 1 the whole window), the rest black, through the display's
 * gamma ramp, and presented. fxaa: FXAA over each new frame first; average:
 * false samples a frame larger than its place bilinearly too.
 * key: what hle_present_unchanged compares next. */
void hle_present_end(float sx, float sy, bool fxaa, int upscale, bool average, bool cas, float cas_sharpness, bool nis, float nis_sharpness, uint64_t key);
/* GPU overlay: ready, NIS enabled/executed, failure, input/output dimensions,
 * selected path, CAS enabled/strength, and whether RCAS actually ran. */
void hle_present_nis_status(int status[14]);

#endif
