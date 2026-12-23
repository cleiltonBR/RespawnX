/*
 * RespawnX — DDS custom-texture decoding (header-only, included by pbres.c).
 *
 * Decodes the base level of a DDS replacement texture to the backend's
 * A8R8G8B8 byte order (B, G, R, A), exactly like the PNG loader, so the
 * preload/cache/mip-chain/upload path is shared unchanged. The DDS mip
 * chain, when present, is ignored: the caller builds its own chain from
 * the base level, as it does for PNG.
 *
 * Supported: DXT1/BC1, DXT3/BC2, DXT5/BC3 (legacy FourCC and DX10
 * BC1/BC2/BC3 UNORM/SRGB), DX10 R8G8B8A8/B8G8R8A8, and uncompressed
 * 24/32-bit RGB(A) described by channel masks (A8R8G8B8, X8R8G8B8,
 * A8B8G8R8, ... — what texture upscalers write as "uncompressed").
 */
#ifndef RESPAWNX_DDS_CUSTOM_H
#define RESPAWNX_DDS_CUSTOM_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

typedef enum {
    RESPAWN_DDS_BC1 = 1, /* DXT1 */
    RESPAWN_DDS_BC2,     /* DXT3 */
    RESPAWN_DDS_BC3,     /* DXT5 */
    RESPAWN_DDS_RAW,     /* uncompressed, channel masks below */
} RespawnDdsKind;

typedef struct {
    uint32_t w, h;
    uint32_t data_offset; /* base level starts here (128, or 148 with DX10) */
    RespawnDdsKind kind;
    /* RAW only: bytes per pixel, row pitch (0 = tightly packed) and the
     * R/G/B/A channel masks (a_mask 0 = opaque). */
    uint32_t bpp, pitch;
    uint32_t r_mask, g_mask, b_mask, a_mask;
} RespawnDdsInfo;

static inline uint32_t respawn_dds_le32(const uint8_t *p)
{
    return (uint32_t)p[0] | (uint32_t)p[1] << 8 |
           (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24;
}

static inline bool respawn_dds_is(const uint8_t *hdr, size_t len)
{
    return len >= 4 && !memcmp(hdr, "DDS ", 4);
}

/* Parse and validate a DDS header (the first 148 bytes are enough).
 * False for anything unsupported or malformed. */
static inline bool respawn_dds_parse(const uint8_t *hdr, size_t len, RespawnDdsInfo *out)
{
    if (!hdr || !out || len < 128 || !respawn_dds_is(hdr, len)) return false;
    if (respawn_dds_le32(hdr + 4) != 124) return false;      /* dwSize */
    uint32_t flags = respawn_dds_le32(hdr + 8);
    if (!(flags & 0x2u) || !(flags & 0x4u)) return false;    /* HEIGHT|WIDTH */
    uint32_t h = respawn_dds_le32(hdr + 12);
    uint32_t w = respawn_dds_le32(hdr + 16);
    if (!w || !h) return false;
    const uint8_t *pf = hdr + 76;                            /* DDS_PIXELFORMAT */
    if (respawn_dds_le32(pf) != 32) return false;            /* pf.dwSize */
    uint32_t pf_flags = respawn_dds_le32(pf + 4);

    memset(out, 0, sizeof(*out));
    out->w = w;
    out->h = h;
    out->data_offset = 128;

    if (pf_flags & 0x4u) {                                   /* DDPF_FOURCC */
        const uint8_t *fcc = pf + 8;
        if (!memcmp(fcc, "DXT1", 4)) out->kind = RESPAWN_DDS_BC1;
        else if (!memcmp(fcc, "DXT3", 4)) out->kind = RESPAWN_DDS_BC2;
        else if (!memcmp(fcc, "DXT5", 4)) out->kind = RESPAWN_DDS_BC3;
        else if (!memcmp(fcc, "DX10", 4)) {
            if (len < 148) return false;
            out->data_offset = 148;
            switch (respawn_dds_le32(hdr + 128)) {           /* dxgiFormat */
            case 71: case 72: out->kind = RESPAWN_DDS_BC1; break;  /* BC1 */
            case 74: case 75: out->kind = RESPAWN_DDS_BC2; break;  /* BC2 */
            case 77: case 78: out->kind = RESPAWN_DDS_BC3; break;  /* BC3 */
            case 28: case 29:                                /* R8G8B8A8 */
                out->kind = RESPAWN_DDS_RAW; out->bpp = 4;
                out->r_mask = 0x000000ffu; out->g_mask = 0x0000ff00u;
                out->b_mask = 0x00ff0000u; out->a_mask = 0xff000000u;
                break;
            case 87: case 91:                                /* B8G8R8A8 */
                out->kind = RESPAWN_DDS_RAW; out->bpp = 4;
                out->b_mask = 0x000000ffu; out->g_mask = 0x0000ff00u;
                out->r_mask = 0x00ff0000u; out->a_mask = 0xff000000u;
                break;
            default: return false;
            }
            if (respawn_dds_le32(hdr + 132) != 3) return false; /* TEXTURE2D */
        } else {
            return false;
        }
        return true;
    }

    if (!(pf_flags & 0x40u)) return false;                   /* DDPF_RGB */
    uint32_t bits = respawn_dds_le32(pf + 12);
    if (bits != 24 && bits != 32) return false;
    out->kind = RESPAWN_DDS_RAW;
    out->bpp = bits / 8;
    out->r_mask = respawn_dds_le32(pf + 16);
    out->g_mask = respawn_dds_le32(pf + 20);
    out->b_mask = respawn_dds_le32(pf + 24);
    out->a_mask = (pf_flags & 0x1u) ? respawn_dds_le32(pf + 28) : 0;
    if (!out->r_mask || !out->g_mask || !out->b_mask) return false;
    if (flags & 0x8u) {                                      /* DDSD_PITCH */
        out->pitch = respawn_dds_le32(hdr + 20);
        if (out->pitch < w * out->bpp) return false;
    }
    return true;
}

/* Bytes the base level occupies in the file. */
static inline uint64_t respawn_dds_base_bytes(const RespawnDdsInfo *info)
{
    if (info->kind == RESPAWN_DDS_RAW) {
        uint64_t pitch = info->pitch ? info->pitch : (uint64_t)info->w * info->bpp;
        return pitch * info->h;
    }
    uint64_t blocks_x = (info->w + 3u) / 4u, blocks_y = (info->h + 3u) / 4u;
    return blocks_x * blocks_y * (info->kind == RESPAWN_DDS_BC1 ? 8u : 16u);
}

static inline void respawn_dds_bc_color(uint16_t c, uint8_t rgb[3])
{
    uint32_t r = (c >> 11) & 31u, g = (c >> 5) & 63u, b = c & 31u;
    rgb[0] = (uint8_t)((r << 3) | (r >> 2));
    rgb[1] = (uint8_t)((g << 2) | (g >> 4));
    rgb[2] = (uint8_t)((b << 3) | (b >> 2));
}

/* One BC1 colour block (also the colour half of BC2/BC3) into 16 BGRA
 * pixels; alpha is written only for BC1 (opaque, or 0 for the punch-
 * through index when c0 <= c1). */
static inline void respawn_dds_bc1_block(const uint8_t *blk, bool write_alpha,
                                         uint8_t px[16][4])
{
    uint16_t c0 = (uint16_t)(blk[0] | blk[1] << 8);
    uint16_t c1 = (uint16_t)(blk[2] | blk[3] << 8);
    uint8_t col[4][3];
    respawn_dds_bc_color(c0, col[0]);
    respawn_dds_bc_color(c1, col[1]);
    bool punch = write_alpha && c0 <= c1;
    if (punch) {
        for (int i = 0; i < 3; i++) col[2][i] = (uint8_t)((col[0][i] + col[1][i]) / 2);
        col[3][0] = col[3][1] = col[3][2] = 0;
    } else {
        for (int i = 0; i < 3; i++) {
            col[2][i] = (uint8_t)((2 * col[0][i] + col[1][i]) / 3);
            col[3][i] = (uint8_t)((col[0][i] + 2 * col[1][i]) / 3);
        }
    }
    uint32_t idx = respawn_dds_le32(blk + 4);
    for (int i = 0; i < 16; i++, idx >>= 2) {
        unsigned sel = idx & 3u;
        px[i][0] = col[sel][2];
        px[i][1] = col[sel][1];
        px[i][2] = col[sel][0];
        if (write_alpha) px[i][3] = punch && sel == 3 ? 0 : 255;
    }
}

static inline uint8_t respawn_dds_channel(uint32_t pixel, uint32_t mask)
{
    if (!mask) return 255;
    unsigned shift = 0;
    while (!((mask >> shift) & 1u)) shift++;
    uint32_t max = mask >> shift;
    uint32_t v = (pixel & mask) >> shift;
    return max ? (uint8_t)((v * 255u + max / 2) / max) : 255;
}

/* Decode the base level of a whole DDS file held in memory to BGRA.
 * w/h must match the header (the caller validated them). */
static inline bool respawn_dds_decode_base(const uint8_t *data, size_t len,
                                           uint32_t w, uint32_t h, uint8_t *dst)
{
    RespawnDdsInfo info;
    if (!data || !dst || !respawn_dds_parse(data, len, &info)) return false;
    if (info.w != w || info.h != h) return false;
    uint64_t need = (uint64_t)info.data_offset + respawn_dds_base_bytes(&info);
    if (need > len) return false;
    const uint8_t *src = data + info.data_offset;

    if (info.kind == RESPAWN_DDS_RAW) {
        uint32_t pitch = info.pitch ? info.pitch : w * info.bpp;
        for (uint32_t y = 0; y < h; y++) {
            const uint8_t *row = src + (size_t)y * pitch;
            uint8_t *out = dst + (size_t)y * w * 4;
            for (uint32_t x = 0; x < w; x++) {
                uint32_t pixel = 0;
                memcpy(&pixel, row + (size_t)x * info.bpp, info.bpp);
                out[x * 4 + 0] = respawn_dds_channel(pixel, info.b_mask);
                out[x * 4 + 1] = respawn_dds_channel(pixel, info.g_mask);
                out[x * 4 + 2] = respawn_dds_channel(pixel, info.r_mask);
                out[x * 4 + 3] = respawn_dds_channel(pixel, info.a_mask);
            }
        }
        return true;
    }

    uint32_t block_bytes = info.kind == RESPAWN_DDS_BC1 ? 8 : 16;
    uint32_t blocks_x = (w + 3u) / 4u, blocks_y = (h + 3u) / 4u;
    for (uint32_t by = 0; by < blocks_y; by++) {
        for (uint32_t bx = 0; bx < blocks_x; bx++) {
            const uint8_t *blk = src + ((size_t)by * blocks_x + bx) * block_bytes;
            uint8_t px[16][4];
            if (info.kind == RESPAWN_DDS_BC1) {
                respawn_dds_bc1_block(blk, true, px);
            } else if (info.kind == RESPAWN_DDS_BC2) {
                respawn_dds_bc1_block(blk + 8, false, px);
                for (int i = 0; i < 16; i++) {
                    uint8_t nib = (blk[i / 2] >> (4 * (i & 1))) & 0xfu;
                    px[i][3] = (uint8_t)(nib * 17u);
                }
            } else { /* BC3: interpolated alpha block, then colour */
                respawn_dds_bc1_block(blk + 8, false, px);
                uint8_t a[8];
                a[0] = blk[0];
                a[1] = blk[1];
                if (a[0] > a[1]) {
                    for (int i = 1; i <= 6; i++)
                        a[i + 1] = (uint8_t)(((7 - i) * a[0] + i * a[1]) / 7);
                } else {
                    for (int i = 1; i <= 4; i++)
                        a[i + 1] = (uint8_t)(((5 - i) * a[0] + i * a[1]) / 5);
                    a[6] = 0;
                    a[7] = 255;
                }
                uint64_t idx = 0;
                for (int i = 0; i < 6; i++) idx |= (uint64_t)blk[2 + i] << (8 * i);
                for (int i = 0; i < 16; i++, idx >>= 3) px[i][3] = a[idx & 7u];
            }
            for (uint32_t y = 0; y < 4; y++) {
                uint32_t gy = by * 4 + y;
                if (gy >= h) break;
                for (uint32_t x = 0; x < 4; x++) {
                    uint32_t gx = bx * 4 + x;
                    if (gx >= w) break;
                    memcpy(dst + ((size_t)gy * w + gx) * 4, px[y * 4 + x], 4);
                }
            }
        }
    }
    return true;
}

#endif /* RESPAWNX_DDS_CUSTOM_H */
