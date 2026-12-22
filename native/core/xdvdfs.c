/*
 * hakuX native core — XDVDFS reader.
 *
 * Volume descriptor at sector 32 of the game partition: "MICROSOFT*XBOX*MEDIA",
 * root directory sector and size. A directory is a binary tree of entries:
 *   u16 left, u16 right   (child offsets in dwords; 0 = none: the root is
 *                          nobody's child; 0xFFFF pads a sector's end)
 *   u32 sector, u32 size
 *   u8 attributes, u8 name length, name
 */
#include "native/core/xdvdfs.h"

#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <strings.h>
#include <sys/stat.h>
#include <unistd.h>

static const char k_magic[] = "MICROSOFT*XBOX*MEDIA";

/* Game partition offsets: extracted XISO, then full XGD1/XGD2/XGD3 dumps. */
static const uint64_t k_part_offsets[] = {0, 0x18300000ull, 0xFD90000ull, 0x2080000ull};

static bool pread_all(int fd, void *buf, size_t len, uint64_t off)
{
    uint8_t *p = buf;
    while (len) {
        ssize_t n = pread(fd, p, len, (off_t)off);
        if (n <= 0) {
            return false;
        }
        p += n;
        len -= (size_t)n;
        off += (uint64_t)n;
    }
    return true;
}

/* ---- compressed disc images: CSO, CCI and CHD v5 ----
 * The scanner accepts .cso/.cci (and a .chd by its magic), so the core
 * reads them as the ISO they wrap: every disc read goes through
 * disc_read_at, which decompresses the block it lands in. Detection is
 * by magic, never by name. A block is decoded into a two-slot cache
 * under a mutex (reads come from several threads; decoding under the
 * lock serializes them, which keeps the cache trivially safe).
 *
 * CSO/CISO: 24-byte little-endian header ("CISO", header size, logical
 * size, block size, version, index shift), then a u32 index of block
 * offsets (shifted left by the index shift) with one spare entry at
 * the end, so a block's stored length is the next offset minus its
 * own. Version 1: the index's top bit marks a block stored raw, the
 * rest are deflate (raw, or zlib-wrapped by some writers). Version 2
 * (maxcso's): a block stored at full size is raw, a shorter one is
 * LZ4 when the top bit is set and deflate when it is clear.
 *
 * CCI (Cerbios): 32-byte little-endian header ("CCIM"), an index of
 * u32 sector offsets (shifted left by 2) at the header's index offset,
 * one spare entry at the end. The top bit is the opposite of CSO's:
 * set means compressed. A compressed sector is a padding-length byte
 * then a raw LZ4 block (no frame) for the 2048 bytes. A split CCI
 * (.1.cci/.2.cci) is not read: one descriptor, one file.
 *
 * CHD v5 (MAME): 124-byte big-endian header ("MComprHD", four codec
 * tags, logical size, map offset, hunk and unit sizes). With no codec
 * the map is a u32 per hunk (offset / hunk size, 0 a hole of zeros).
 * Otherwise the map is compressed: a 16-byte header (blob length,
 * first data offset, CRC-16 of the expanded map, the bit widths of
 * the length/self/parent fields), then one MSB-first bitstream
 * holding a Huffman tree (16 symbols, RLE-coded lengths), one type
 * symbol per hunk (with RLE runs) and then each hunk's fields. The
 * expanded entry is type, length, offset and the hunk's CRC-16
 * (IBM-3740: poly 0x1021, init 0xFFFF, as the map's own CRC). Hunk
 * types: 0-3 the header's codecs, 4 stored raw, 5 the same as another
 * hunk, 6 in a parent CHD (refused: there is no parent here), 7/8
 * RLE runs in the type stream, 9-13 self/parent shortcuts the map
 * decoder folds into 5/6. Of the codecs only 'zlib' is decoded (raw
 * deflate, no zlib wrapper); 'lzma', 'flac', 'huff', 'zstd' and the
 * CD codecs are named in the log and refused, never faked.
 */

#include <zlib.h>

typedef enum ImgKind { IMG_CSO, IMG_CCI, IMG_CHD } ImgKind;

typedef struct ChdEntry {
    uint64_t offset;            /* in the file; type 5: the hunk it copies;
                                   type 6: the parent unit; a hole: ~0 */
    uint32_t length;            /* stored bytes (types 0-4) */
    uint16_t crc;               /* of the decoded hunk, when has_crc */
    uint8_t type;               /* 0-3 codec, 4 raw, 5 self, 6 parent */
    bool has_crc;
} ChdEntry;

struct NcDiscImage {
    ImgKind kind;
    int fd;                     /* the disc's, not owned */
    uint64_t file_size;
    uint64_t logical_size;
    uint32_t block_size;        /* CSO block, CCI sector, CHD hunk */
    uint64_t nblocks;
    /* CSO/CCI */
    uint32_t *index;            /* nblocks + 1 entries, host order */
    uint8_t version;            /* CSO 1 or 2 */
    uint8_t shift;              /* index offset shift (CCI: 2) */
    /* CHD */
    uint32_t codecs[4];
    ChdEntry *map;              /* nblocks entries */
    uint8_t *scratch;           /* one stored block, under mu */
    size_t scratch_cap;
    unsigned logged_codecs;     /* codec slots already refused in the log */
    bool logged_parent;
    bool logged_crc;
    pthread_mutex_t mu;
    struct {
        uint64_t block;         /* ~0: empty */
        uint8_t *data;          /* block_size bytes */
        uint64_t used;
    } cache[2];
    uint64_t tick;
};

static uint16_t img_rd_le16(const uint8_t *p)
{
    return (uint16_t)(p[0] | (p[1] << 8));
}

static uint32_t img_rd_le32(const uint8_t *p)
{
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) |
           ((uint32_t)p[3] << 24);
}

static uint64_t img_rd_le64(const uint8_t *p)
{
    return (uint64_t)img_rd_le32(p) | ((uint64_t)img_rd_le32(p + 4) << 32);
}

static uint16_t img_rd_be16(const uint8_t *p)
{
    return (uint16_t)((p[0] << 8) | p[1]);
}

static uint32_t img_rd_be32(const uint8_t *p)
{
    return ((uint32_t)p[0] << 24) | ((uint32_t)p[1] << 16) | ((uint32_t)p[2] << 8) | p[3];
}

static uint64_t img_rd_be48(const uint8_t *p)
{
    uint64_t v = 0;
    for (int i = 0; i < 6; i++) {
        v = (v << 8) | p[i];
    }
    return v;
}

static uint64_t img_rd_be64(const uint8_t *p)
{
    return ((uint64_t)img_rd_be32(p) << 32) | img_rd_be32(p + 4);
}

/* CRC-16/IBM-3740, CHD's checksum for the map and for each hunk. */
static uint16_t img_crc16(const uint8_t *p, size_t len)
{
    uint16_t crc = 0xFFFF;
    for (size_t i = 0; i < len; i++) {
        crc ^= (uint16_t)p[i] << 8;
        for (int b = 0; b < 8; b++) {
            crc = crc & 0x8000 ? (uint16_t)((crc << 1) ^ 0x1021) : (uint16_t)(crc << 1);
        }
    }
    return crc;
}

/* A raw LZ4 block (no frame), decoded with every bound checked: the
 * literal and match lengths, the match offset against what has been
 * produced. Output stops at dst_cap (a block whose logical tail is
 * shorter than the block decodes to its prefix); trailing bytes after
 * a full output are padding and ignored. *out_len is what was
 * produced; false is a malformed stream. */
static bool img_lz4_block(const uint8_t *src, size_t src_len, uint8_t *dst, size_t dst_cap,
                          size_t *out_len)
{
    size_t ip = 0, op = 0;
    while (ip < src_len && op < dst_cap) {
        const uint8_t token = src[ip++];
        size_t lit = token >> 4;
        if (lit == 15) {
            uint8_t b;
            do {
                if (ip >= src_len) {
                    return false;
                }
                b = src[ip++];
                lit += b;
                if (lit > src_len) {    /* literals cannot outrun the input */
                    return false;
                }
            } while (b == 255);
        }
        if (lit > src_len - ip) {
            return false;
        }
        const size_t take = lit < dst_cap - op ? lit : dst_cap - op;
        memcpy(dst + op, src + ip, take);
        ip += lit;
        op += take;
        if (op == dst_cap || ip == src_len) {
            break;                      /* full, or the final literals */
        }
        if (src_len - ip < 2) {
            return false;
        }
        const size_t off = img_rd_le16(src + ip);
        ip += 2;
        if (!off || off > op) {
            return false;
        }
        size_t match = (token & 15) + 4;
        if ((token & 15) == 15) {
            uint8_t b;
            do {
                if (ip >= src_len) {
                    return false;
                }
                b = src[ip++];
                match += b;
                if (match > dst_cap + 19) {
                    match = dst_cap + 19;   /* saturate: only the prefix is kept */
                }
            } while (b == 255);
        }
        const size_t mtake = match < dst_cap - op ? match : dst_cap - op;
        for (size_t i = 0; i < mtake; i++) {
            dst[op] = dst[op - off];
            op++;
        }
    }
    *out_len = op;
    return true;
}

/* One deflate stream into dst_cap bytes. Success is a stream that ends
 * or fills the output (a padded block); the caller checks the length. */
static bool img_inflate(const uint8_t *src, size_t src_len, uint8_t *dst, size_t dst_cap,
                        size_t *out_len, int window_bits)
{
    if (src_len > 0xFFFFFFFFu || dst_cap > 0xFFFFFFFFu) {
        return false;
    }
    z_stream zs;
    memset(&zs, 0, sizeof(zs));
    if (inflateInit2(&zs, window_bits) != Z_OK) {
        return false;
    }
    zs.next_in = (Bytef *)src;
    zs.avail_in = (uInt)src_len;
    zs.next_out = dst;
    zs.avail_out = (uInt)dst_cap;
    int ret;
    do {
        ret = inflate(&zs, Z_NO_FLUSH);
    } while (ret == Z_OK && zs.avail_out && zs.avail_in);
    *out_len = zs.total_out;
    inflateEnd(&zs);
    return ret == Z_STREAM_END || !zs.avail_out;
}

static NcDiscImage *img_alloc(ImgKind kind, int fd, uint64_t file_size, uint64_t logical,
                              uint32_t block_size, size_t scratch_cap)
{
    NcDiscImage *im = calloc(1, sizeof(*im));
    if (!im) {
        return NULL;
    }
    im->kind = kind;
    im->fd = fd;
    im->file_size = file_size;
    im->logical_size = logical;
    im->block_size = block_size;
    im->nblocks = (logical + block_size - 1) / block_size;
    im->scratch_cap = scratch_cap;
    im->scratch = malloc(scratch_cap);
    im->cache[0].data = malloc(block_size);
    im->cache[1].data = malloc(block_size);
    im->cache[0].block = im->cache[1].block = ~0ull;
    if (!im->scratch || !im->cache[0].data || !im->cache[1].data) {
        free(im->scratch);
        free(im->cache[0].data);
        free(im->cache[1].data);
        free(im);
        return NULL;
    }
    pthread_mutex_init(&im->mu, NULL);
    return im;
}

static void img_free(NcDiscImage *im)
{
    if (!im) {
        return;
    }
    free(im->index);
    free(im->map);
    free(im->scratch);
    free(im->cache[0].data);
    free(im->cache[1].data);
    pthread_mutex_destroy(&im->mu);
    free(im);
}

/* The CSO/CCI index, read and checked: offsets (top bit masked out,
 * shifted) inside the file and never going backwards, so a truncated
 * or split image is refused at open, not mid-game. */
static bool img_read_index(NcDiscImage *im, uint64_t index_off, const char *what)
{
    if (im->nblocks > 32000000ull) {
        nc_log("hakuX-native", "disc: %s: %llu blocos, demais para o índice em memória", what,
               (unsigned long long)im->nblocks);
        return false;
    }
    const uint64_t bytes = (im->nblocks + 1) * 4;
    if (index_off > im->file_size || bytes > im->file_size - index_off) {
        nc_log("hakuX-native", "disc: %s: o índice não cabe no arquivo (imagem truncada ou "
               "dividida em partes, que não é suportada)", what);
        return false;
    }
    im->index = malloc(bytes);
    if (!im->index || !pread_all(im->fd, im->index, bytes, index_off)) {
        nc_log("hakuX-native", "disc: %s: não foi possível ler o índice", what);
        return false;
    }
    uint64_t prev = 0;
    for (uint64_t i = 0; i <= im->nblocks; i++) {
        uint8_t raw[4];
        memcpy(raw, (uint8_t *)im->index + i * 4, 4);
        im->index[i] = img_rd_le32(raw);
        const uint64_t off = (uint64_t)(im->index[i] & 0x7FFFFFFFu) << im->shift;
        if (off > im->file_size || (i && off < prev)) {
            nc_log("hakuX-native", "disc: %s: índice inválido no bloco %llu (imagem truncada "
                   "ou dividida em partes, que não é suportada)", what,
                   (unsigned long long)i);
            return false;
        }
        prev = off;
    }
    return true;
}

static NcDiscImage *img_open_cso(int fd, uint64_t file_size, const uint8_t hdr[24])
{
    const uint32_t header_size = img_rd_le32(hdr + 4);
    const uint64_t logical = img_rd_le64(hdr + 8);
    const uint32_t block_size = img_rd_le32(hdr + 16);
    const uint8_t version = hdr[20], shift = hdr[21];
    if (version != 1 && version != 2) {
        nc_log("hakuX-native", "disc: CSO versão %u não suportada (só 1 e 2)", version);
        return NULL;
    }
    if (!logical || logical > (1ull << 40) || block_size < 512 || block_size > (4u << 20) ||
        (block_size & (block_size - 1)) || shift > 16) {
        nc_log("hakuX-native", "disc: CSO inválido (tamanho %llu, bloco %u, deslocamento %u)",
               (unsigned long long)logical, block_size, shift);
        return NULL;
    }
    NcDiscImage *im = img_alloc(IMG_CSO, fd, file_size, logical, block_size,
                                block_size + block_size / 8 + (1u << shift) + 64);
    if (!im) {
        return NULL;
    }
    im->version = version;
    im->shift = shift;
    /* Some writers leave header_size unreliable; the index follows the
     * 24-byte header unless a sane larger header says otherwise. */
    const uint64_t index_off = header_size >= 24 && header_size <= 65536 ? header_size : 24;
    if (!img_read_index(im, index_off, "CSO")) {
        img_free(im);
        return NULL;
    }
    nc_log("hakuX-native", "disc: imagem CSO v%u, %llu bytes lógicos, bloco de %u bytes",
           version, (unsigned long long)logical, block_size);
    return im;
}

static NcDiscImage *img_open_cci(int fd, uint64_t file_size, const uint8_t hdr[32])
{
    const uint32_t header_size = img_rd_le32(hdr + 4);
    const uint64_t logical = img_rd_le64(hdr + 8);
    const uint64_t index_off = img_rd_le64(hdr + 16);
    const uint32_t block_size = img_rd_le32(hdr + 24);
    const uint8_t version = hdr[28], shift = hdr[29];
    if (header_size != 32 || block_size != NC_XDVDFS_SECTOR || version != 1 || shift != 2) {
        nc_log("hakuX-native", "disc: CCI variante não suportada (cabeçalho %u, bloco %u, "
               "versão %u, deslocamento %u)", header_size, block_size, version, shift);
        return NULL;
    }
    if (!logical || logical > (1ull << 40)) {
        nc_log("hakuX-native", "disc: CCI inválido (tamanho %llu)",
               (unsigned long long)logical);
        return NULL;
    }
    NcDiscImage *im = img_alloc(IMG_CCI, fd, file_size, logical, NC_XDVDFS_SECTOR, 8192);
    if (!im) {
        return NULL;
    }
    im->version = version;
    im->shift = shift;
    if (!img_read_index(im, index_off, "CCI")) {
        img_free(im);
        return NULL;
    }
    nc_log("hakuX-native", "disc: imagem CCI, %llu bytes lógicos", (unsigned long long)logical);
    return im;
}

/* The CHD map's bitstream: MSB first, zero-padded past the end with
 * the overflow remembered, so a short blob fails instead of reading
 * past it. */
typedef struct ImgBits {
    const uint8_t *p;
    size_t len;
    size_t bytepos;
    uint64_t acc;
    int accbits;
    bool overflow;
} ImgBits;

static uint32_t img_bits_read(ImgBits *b, int n)
{
    if (!n) {
        return 0;
    }
    while (b->accbits < n) {
        uint8_t byte = 0;
        if (b->bytepos < b->len) {
            byte = b->p[b->bytepos++];
        } else {
            b->overflow = true;
        }
        b->acc = (b->acc << 8) | byte;
        b->accbits += 8;
    }
    b->accbits -= n;
    const uint32_t v = (uint32_t)(b->acc >> b->accbits) &
                       (n == 32 ? 0xFFFFFFFFu : (1u << n) - 1);
    b->acc &= b->accbits ? (1ull << b->accbits) - 1 : 0;
    return v;
}

/* The map's Huffman tree: 16 type symbols, code lengths RLE-coded in
 * 4-bit entries (a 1 escapes: another 1 is a single length-1, any
 * other value repeats that many + 3 times). Codes are canonical with
 * the lowest codes on the longest lengths — the opposite of deflate's
 * order, and the one place a CHD reader silently goes wrong. */
typedef struct ImgHuff {
    uint8_t len[16];
    uint16_t code[16];
} ImgHuff;

static bool img_huff_import(ImgHuff *h, ImgBits *bits)
{
    memset(h, 0, sizeof(*h));
    int node = 0;
    while (node < 16) {
        uint32_t v = img_bits_read(bits, 4);
        if (v != 1) {
            h->len[node++] = (uint8_t)v;
            continue;
        }
        v = img_bits_read(bits, 4);
        if (v == 1) {
            h->len[node++] = 1;
            continue;
        }
        uint32_t rep = img_bits_read(bits, 4) + 3;
        if (rep > (uint32_t)(16 - node)) {
            return false;
        }
        while (rep--) {
            h->len[node++] = (uint8_t)v;
        }
    }
    if (bits->overflow) {
        return false;
    }
    uint32_t hist[9] = {0}, start[9] = {0};
    for (int i = 0; i < 16; i++) {
        if (h->len[i] > 8) {
            return false;
        }
        hist[h->len[i]]++;
    }
    if (hist[0] == 16) {
        return false;                   /* no symbol can be decoded */
    }
    uint32_t cur = 0;
    for (int len = 8; len >= 1; len--) {
        const uint32_t next = (cur + hist[len]) >> 1;
        if (len != 1 && next * 2 != cur + hist[len]) {
            return false;               /* not a tree the writer could make */
        }
        start[len] = cur;
        if (start[len] + hist[len] > (1u << len)) {
            return false;               /* oversubscribed */
        }
        cur = next;
    }
    for (int i = 0; i < 16; i++) {
        if (h->len[i]) {
            h->code[i] = (uint16_t)start[h->len[i]]++;
        }
    }
    return true;
}

static int img_huff_decode(const ImgHuff *h, ImgBits *bits)
{
    uint32_t code = 0;
    for (int len = 1; len <= 8; len++) {
        code = (code << 1) | img_bits_read(bits, 1);
        for (int i = 0; i < 16; i++) {
            if (h->len[i] == len && h->code[i] == code) {
                return i;
            }
        }
    }
    return -1;                          /* an incomplete tree's dead prefix */
}

static void img_codec_name(uint32_t tag, char out[8])
{
    for (int i = 0; i < 4; i++) {
        const uint8_t c = (uint8_t)(tag >> (24 - 8 * i));
        out[i] = c >= 0x20 && c < 0x7F ? (char)c : '?';
    }
    out[4] = 0;
}

static NcDiscImage *img_open_chd(int fd, uint64_t file_size, const uint8_t hdr[124])
{
    const uint32_t header_len = img_rd_be32(hdr + 8);
    const uint32_t version = img_rd_be32(hdr + 12);
    if (version != 5) {
        nc_log("hakuX-native", "disc: CHD versão %u não suportada (só a 5)", version);
        return NULL;
    }
    const uint64_t logical = img_rd_be64(hdr + 32);
    const uint64_t map_off = img_rd_be64(hdr + 40);
    const uint32_t hunk = img_rd_be32(hdr + 56);
    const uint32_t unit = img_rd_be32(hdr + 60);
    if (header_len < 124 || !logical || logical > (1ull << 40) || hunk < 512 ||
        hunk > (16u << 20) || !unit || unit > hunk) {
        nc_log("hakuX-native", "disc: CHD inválido (cabeçalho %u, tamanho %llu, hunk %u, "
               "unidade %u)", header_len, (unsigned long long)logical, hunk, unit);
        return NULL;
    }
    NcDiscImage *im = img_alloc(IMG_CHD, fd, file_size, logical, hunk,
                                hunk + hunk / 8 + 64);
    if (!im) {
        return NULL;
    }
    for (int i = 0; i < 4; i++) {
        im->codecs[i] = img_rd_be32(hdr + 16 + 4 * i);
    }
    if (im->nblocks > 8000000ull) {
        nc_log("hakuX-native", "disc: CHD com %llu hunks, demais para o mapa em memória",
               (unsigned long long)im->nblocks);
        img_free(im);
        return NULL;
    }
    im->map = calloc(im->nblocks, sizeof(*im->map));
    if (!im->map) {
        img_free(im);
        return NULL;
    }
    for (int i = 0; i < 4; i++) {
        if (im->codecs[i] && im->codecs[i] != 0x7A6C6962u /* 'zlib' */) {
            char name[8];
            img_codec_name(im->codecs[i], name);
            nc_log("hakuX-native", "disc: CHD com codec '%s' no slot %d, que não é suportado "
                   "(só 'zlib' e hunks sem compressão); hunks dele vão falhar", name, i);
        }
    }
    if (!im->codecs[0]) {
        /* Uncompressed: a u32 per hunk, its offset in hunks; 0 is a
         * hole of zeros, not the file's start. */
        const uint64_t bytes = im->nblocks * 4;
        uint8_t *raw = malloc(bytes);
        if (!raw || map_off > file_size || bytes > file_size - map_off ||
            !pread_all(fd, raw, bytes, map_off)) {
            nc_log("hakuX-native", "disc: CHD sem compressão: o mapa não cabe no arquivo");
            free(raw);
            img_free(im);
            return NULL;
        }
        for (uint64_t i = 0; i < im->nblocks; i++) {
            const uint32_t v = img_rd_be32(raw + i * 4);
            ChdEntry *e = &im->map[i];
            e->type = 4;
            e->length = hunk;
            e->offset = v ? (uint64_t)v * hunk : ~0ull;
            if (v && (e->offset > file_size || hunk > file_size - e->offset)) {
                nc_log("hakuX-native", "disc: CHD sem compressão: hunk %llu fora do arquivo",
                       (unsigned long long)i);
                free(raw);
                img_free(im);
                return NULL;
            }
        }
        free(raw);
        nc_log("hakuX-native", "disc: imagem CHD v5 sem compressão, %llu bytes lógicos, "
               "hunk de %u bytes", (unsigned long long)logical, hunk);
        return im;
    }
    uint8_t mh[16];
    if (map_off > file_size || sizeof(mh) > file_size - map_off ||
        !pread_all(fd, mh, sizeof(mh), map_off)) {
        nc_log("hakuX-native", "disc: CHD: o mapa não cabe no arquivo");
        img_free(im);
        return NULL;
    }
    const uint32_t mapbytes = img_rd_be32(mh);
    const uint64_t first_off = img_rd_be48(mh + 4);
    const uint16_t map_crc = img_rd_be16(mh + 10);
    const int lengthbits = mh[12], selfbits = mh[13], parentbits = mh[14];
    if (!mapbytes || map_off + 16 > file_size || mapbytes > file_size - (map_off + 16) ||
        first_off > file_size || lengthbits > 32 || selfbits > 32 || parentbits > 32) {
        nc_log("hakuX-native", "disc: CHD: cabeçalho do mapa inválido (%u bytes de mapa, "
               "larguras %d/%d/%d)", mapbytes, lengthbits, selfbits, parentbits);
        img_free(im);
        return NULL;
    }
    uint8_t *blob = malloc(mapbytes);
    if (!blob || !pread_all(fd, blob, mapbytes, map_off + 16)) {
        free(blob);
        img_free(im);
        return NULL;
    }
    ImgBits bits = {blob, mapbytes, 0, 0, 0, false};
    ImgHuff huff;
    bool ok = img_huff_import(&huff, &bits);
    /* Pass 1: one type per hunk. An RLE symbol repeats the previous
     * type for this hunk and 2+n (small) or 18+16*hi+lo (large) more,
     * the counts themselves Huffman symbols. */
    int lastcomp = 0;
    uint32_t repcount = 0;
    for (uint64_t i = 0; ok && i < im->nblocks; i++) {
        if (repcount) {
            im->map[i].type = (uint8_t)lastcomp;
            repcount--;
            continue;
        }
        const int v = img_huff_decode(&huff, &bits);
        if (v < 0 || v > 13) {
            ok = false;
        } else if (v == 7) {
            const int n = img_huff_decode(&huff, &bits);
            if (n < 0) {
                ok = false;
            } else {
                im->map[i].type = (uint8_t)lastcomp;
                repcount = 2 + (uint32_t)n;
            }
        } else if (v == 8) {
            const int hi = img_huff_decode(&huff, &bits);
            const int lo = hi < 0 ? -1 : img_huff_decode(&huff, &bits);
            if (lo < 0) {
                ok = false;
            } else {
                im->map[i].type = (uint8_t)lastcomp;
                repcount = 18 + ((uint32_t)hi << 4) + (uint32_t)lo;
            }
        } else {
            im->map[i].type = (uint8_t)(lastcomp = v);
        }
    }
    if (repcount) {
        ok = false;                     /* an RLE run past the last hunk */
    }
    /* Pass 2, the same bitstream: each hunk's length/offset/CRC.
     * Stored hunks (codec or raw) sit back to back from first_off;
     * self/parent hunks store a reference instead. */
    uint64_t curoff = first_off, last_parent = 0;
    uint32_t last_self = 0, parent_hunks = 0;
    uint16_t crc = 0xFFFF;
    for (uint64_t i = 0; ok && i < im->nblocks; i++) {
        ChdEntry *e = &im->map[i];
        e->offset = curoff;
        switch (e->type) {
        case 0: case 1: case 2: case 3:
            e->length = img_bits_read(&bits, lengthbits);
            e->crc = (uint16_t)img_bits_read(&bits, 16);
            e->has_crc = true;
            curoff += e->length;
            break;
        case 4:
            e->length = hunk;
            e->crc = (uint16_t)img_bits_read(&bits, 16);
            e->has_crc = true;
            curoff += e->length;
            break;
        case 5:
            last_self = img_bits_read(&bits, selfbits);
            e->offset = last_self;
            break;
        case 6:
            last_parent = img_bits_read(&bits, parentbits);
            e->offset = last_parent;
            break;
        case 10:                        /* self, one past the last */
            last_self++;
            /* fall through */
        case 9:                         /* self, the same as the last */
            e->type = 5;
            e->offset = last_self;
            break;
        case 11:                        /* the parent's same place */
            e->type = 6;
            last_parent = e->offset = i * hunk / unit;
            break;
        case 13:                        /* parent, one hunk past the last */
            last_parent += hunk / unit;
            /* fall through */
        case 12:                        /* parent, the same as the last */
            e->type = 6;
            e->offset = last_parent;
            break;
        default:
            ok = false;
            break;
        }
        if (e->type == 6) {
            parent_hunks++;
        }
        if ((e->type <= 4 && (e->offset > file_size || e->length > file_size - e->offset)) ||
            (e->type == 5 && e->offset >= im->nblocks)) {
            ok = false;
        }
        uint8_t entry[12];
        entry[0] = e->type;
        entry[1] = (uint8_t)(e->length >> 16);
        entry[2] = (uint8_t)(e->length >> 8);
        entry[3] = (uint8_t)e->length;
        for (int b = 0; b < 6; b++) {
            entry[4 + b] = (uint8_t)(e->offset >> (40 - 8 * b));
        }
        entry[10] = (uint8_t)(e->crc >> 8);
        entry[11] = (uint8_t)e->crc;
        /* CRC-16 continued over the expanded entries */
        for (int b = 0; b < 12; b++) {
            crc ^= (uint16_t)entry[b] << 8;
            for (int bit = 0; bit < 8; bit++) {
                crc = crc & 0x8000 ? (uint16_t)((crc << 1) ^ 0x1021) : (uint16_t)(crc << 1);
            }
        }
    }
    free(blob);
    if (!ok || bits.overflow || crc != map_crc) {
        nc_log("hakuX-native", "disc: CHD: mapa comprimido inválido (CRC %04x, esperado %04x)",
               crc, map_crc);
        img_free(im);
        return NULL;
    }
    if (parent_hunks) {
        nc_log("hakuX-native", "disc: CHD com %u hunks de um CHD pai, que não é suportado; "
               "eles vão falhar", parent_hunks);
    }
    nc_log("hakuX-native", "disc: imagem CHD v5, %llu bytes lógicos, hunk de %u bytes",
           (unsigned long long)logical, hunk);
    return im;
}

/* One block decoded into dst (block_size bytes, zeroed first so a
 * short logical tail and a CHD hole read as zeros). Under im->mu. */
static bool img_block_load(NcDiscImage *im, uint64_t block, uint8_t *dst)
{
    const uint64_t logical_off = block * im->block_size;
    const size_t expected = im->logical_size - logical_off < im->block_size
                                ? (size_t)(im->logical_size - logical_off)
                                : im->block_size;
    memset(dst, 0, im->block_size);
    if (im->kind == IMG_CHD) {
        const ChdEntry *e = &im->map[block];
        uint64_t steps = 0;
        while (e->type == 5) {          /* the same as another hunk */
            if (++steps > im->nblocks) {
                return false;           /* a cycle of references */
            }
            e = &im->map[e->offset];
        }
        if (e->type == 6) {
            if (!im->logged_parent) {
                im->logged_parent = true;
                nc_log("hakuX-native", "disc: CHD: hunk de um CHD pai não é suportado "
                       "(não há arquivo pai)");
            }
            return false;
        }
        if (e->offset == ~0ull) {
            return true;                /* a hole of zeros */
        }
        if (e->length > im->scratch_cap || !pread_all(im->fd, im->scratch, e->length, e->offset)) {
            return false;
        }
        size_t out = 0;
        if (e->type == 4) {
            if (e->length < expected) {
                return false;
            }
            memcpy(dst, im->scratch, im->block_size < e->length ? im->block_size : e->length);
            out = im->block_size;
        } else if (im->codecs[e->type] == 0x7A6C6962u /* 'zlib': raw deflate */) {
            if (!img_inflate(im->scratch, e->length, dst, im->block_size, &out, -15) ||
                out != im->block_size) {
                return false;
            }
        } else {
            if (!(im->logged_codecs & (1u << e->type))) {
                im->logged_codecs |= 1u << e->type;
                char name[8];
                img_codec_name(im->codecs[e->type], name);
                nc_log("hakuX-native", "disc: CHD: codec '%s' não é suportado (só 'zlib' e "
                       "hunks sem compressão)", name);
            }
            return false;
        }
        if (e->has_crc && img_crc16(dst, im->block_size) != e->crc) {
            if (!im->logged_crc) {
                im->logged_crc = true;
                nc_log("hakuX-native", "disc: CHD: CRC de um hunk não confere (arquivo "
                       "corrompido)");
            }
            return false;
        }
        return true;
    }
    const uint32_t idx = im->index[block], next = im->index[block + 1];
    const uint64_t off = (uint64_t)(idx & 0x7FFFFFFFu) << im->shift;
    const uint64_t stored = ((uint64_t)(next & 0x7FFFFFFFu) << im->shift) - off;
    if (stored > im->scratch_cap || !pread_all(im->fd, im->scratch, stored, off)) {
        return false;
    }
    const bool top = (idx & 0x80000000u) != 0;
    size_t out = 0;
    if (im->kind == IMG_CCI) {
        if (!top) {                     /* stored raw (CSO's bit, inverted) */
            if (stored < expected) {
                return false;
            }
            memcpy(dst, im->scratch, expected);
            return true;
        }
        if (!stored) {
            return false;
        }
        const size_t pad = im->scratch[0];
        if (pad + 1 > stored) {
            return false;
        }
        return img_lz4_block(im->scratch + 1, stored - 1 - pad, dst, im->block_size, &out) &&
               out >= expected;
    }
    /* CSO */
    if (im->version == 1 && top) {      /* stored raw */
        if (stored < expected) {
            return false;
        }
        memcpy(dst, im->scratch, expected);
        return true;
    }
    if (im->version == 2 && stored >= im->block_size) {
        memcpy(dst, im->scratch, expected);   /* full-size: stored raw */
        return true;
    }
    bool ok;
    if (im->version == 2 && top) {      /* LZ4 */
        ok = img_lz4_block(im->scratch, stored, dst, im->block_size, &out);
    } else {                            /* deflate, raw or zlib-wrapped */
        const bool wrapped = stored >= 2 && (im->scratch[0] & 0x0F) == 8 &&
                             ((im->scratch[0] << 8) | im->scratch[1]) % 31 == 0;
        ok = img_inflate(im->scratch, stored, dst, im->block_size, &out, wrapped ? 15 : -15);
        if (!ok || out < expected) {
            ok = img_inflate(im->scratch, stored, dst, im->block_size, &out, wrapped ? -15 : 15);
        }
    }
    if ((!ok || out < expected) && im->version == 2 && stored >= expected) {
        memcpy(dst, im->scratch, expected);   /* a short raw tail block */
        return true;
    }
    return ok && out >= expected;
}

static bool img_read(NcDiscImage *im, void *buf, size_t len, uint64_t off)
{
    if (!len) {
        return true;
    }
    if (off > im->logical_size || len > im->logical_size - off) {
        return false;
    }
    uint8_t *p = buf;
    pthread_mutex_lock(&im->mu);
    while (len) {
        const uint64_t block = off / im->block_size;
        const size_t within = (size_t)(off % im->block_size);
        size_t chunk = im->block_size - within;
        if (chunk > len) {
            chunk = len;
        }
        int slot = im->cache[0].block == block ? 0 : im->cache[1].block == block ? 1 : -1;
        if (slot < 0) {
            slot = im->cache[0].used <= im->cache[1].used ? 0 : 1;
            if (!img_block_load(im, block, im->cache[slot].data)) {
                im->cache[slot].block = ~0ull;
                pthread_mutex_unlock(&im->mu);
                return false;
            }
            im->cache[slot].block = block;
        }
        im->cache[slot].used = ++im->tick;
        memcpy(p, im->cache[slot].data + within, chunk);
        p += chunk;
        off += chunk;
        len -= chunk;
    }
    pthread_mutex_unlock(&im->mu);
    return true;
}

/* By magic: a compressed image, a raw one (*out NULL), or a recognized
 * image that cannot be read (false, already logged). */
static bool img_probe(int fd, NcDiscImage **out)
{
    *out = NULL;
    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size < 8) {
        return true;                    /* as before: raw, pread decides */
    }
    const uint64_t file_size = (uint64_t)st.st_size;
    uint8_t hdr[124];
    const size_t want = file_size < sizeof(hdr) ? (size_t)file_size : sizeof(hdr);
    if (!pread_all(fd, hdr, want, 0)) {
        return true;
    }
    if (!memcmp(hdr, "CISO", 4)) {
        if (want < 24) {
            nc_log("hakuX-native", "disc: CSO truncado no cabeçalho");
            return false;
        }
        *out = img_open_cso(fd, file_size, hdr);
        return *out != NULL;
    }
    if (!memcmp(hdr, "CCIM", 4)) {
        if (want < 32) {
            nc_log("hakuX-native", "disc: CCI truncado no cabeçalho");
            return false;
        }
        *out = img_open_cci(fd, file_size, hdr);
        return *out != NULL;
    }
    if (!memcmp(hdr, "MComprHD", 8)) {
        if (want < 124) {
            nc_log("hakuX-native", "disc: CHD truncado no cabeçalho");
            return false;
        }
        *out = img_open_chd(fd, file_size, hdr);
        return *out != NULL;
    }
    return true;
}

/* The disc's own bytes at a logical offset: through the compressed
 * image when there is one, the raw file otherwise. */
static bool disc_read_at(const NcDisc *d, uint64_t off, void *buf, size_t len)
{
    if (d->img) {
        return img_read(d->img, buf, len, off);
    }
    return d->fd >= 0 && pread_all(d->fd, buf, len, off);
}

bool nc_disc_read_at(const NcDisc *d, uint64_t off, void *buf, size_t len)
{
    return disc_read_at(d, off, buf, len);
}

uint64_t nc_disc_logical_size(const NcDisc *d)
{
    if (d->img) {
        return d->img->logical_size;
    }
    struct stat st;
    return d->fd >= 0 && fstat(d->fd, &st) == 0 ? (uint64_t)st.st_size : 0;
}


bool nc_disc_open(NcDisc *d, int fd)
{
    memset(d, 0, sizeof(*d));
    d->fd = fd;
    if (!img_probe(fd, &d->img)) {
        return false;                   /* a recognized image we cannot read */
    }
    for (size_t i = 0; i < sizeof(k_part_offsets) / sizeof(k_part_offsets[0]); i++) {
        uint8_t vd[NC_XDVDFS_SECTOR];
        uint64_t off = k_part_offsets[i];
        if (!disc_read_at(d, off + 32ull * NC_XDVDFS_SECTOR, vd, sizeof(vd))) {
            continue;
        }
        if (memcmp(vd, k_magic, 20) == 0 && memcmp(vd + 0x7EC, k_magic, 20) == 0) {
            d->part_off = off;
            d->root_sector = nc_rd32(vd + 20);
            d->root_size = nc_rd32(vd + 24);
            nc_log("hakuX-native", "disc: XDVDFS at +0x%llx, root sector %u (%u bytes)",
                   (unsigned long long)off, d->root_sector, d->root_size);
            return true;
        }
    }
    nc_log("hakuX-native", "disc: no XDVDFS volume found");
    img_free(d->img);
    d->img = NULL;
    return false;
}

static void ov_free_all(NcDisc *d);

void nc_disc_close(NcDisc *d)
{
    if (d->fd >= 0) {
        close(d->fd);
    }
    img_free(d->img);
    ov_free_all(d);
    memset(d, 0, sizeof(*d));
    d->fd = -1;
}

static bool name_eq(const uint8_t *a, size_t alen, const char *b, size_t blen)
{
    if (alen != blen) {
        return false;
    }
    for (size_t i = 0; i < alen; i++) {
        if (toupper(a[i]) != toupper((unsigned char)b[i])) {
            return false;
        }
    }
    return true;
}

/* Iterative depth-first walk over the whole tree: robust against any
 * ordering differences. No depth cap: some images build degenerate
 * (sorted-chain) directory trees, where depth == entry index and a depth
 * limit makes every entry past it invisible ("not on the disc" for files
 * that are there — Rainbow Six, Brothers in Arms, 2026-12-11). Bounded
 * instead by the directory itself: child offsets must land inside it,
 * each offset is visited at most once (cycles and shared children cannot
 * loop), and the entry count cannot exceed what the bytes can hold.
 * fn returns false to stop early. Pre-order: node, left, right. */
typedef bool (*DirEntryFn)(void *ctx, const uint8_t *e);

static void dir_for_each(const uint8_t *dir, uint32_t size, DirEntryFn fn, void *ctx)
{
    if (size < 14) {
        return;
    }
    const uint32_t max_entries = size / 14 + 1;
    /* Visited offsets, one bit per byte offset in the directory. */
    uint8_t *visited = calloc(size / 8 + 1, 1);
    uint32_t *stack = NULL;
    size_t sp = 0, cap = 0;
    if (!visited) {
        return;
    }
#define DIR_PUSH(off)                                                                              \
    do {                                                                                           \
        const uint32_t o_ = (off);                                                                 \
        if (o_ + 14 <= size && !(visited[o_ / 8] & (1u << (o_ % 8)))) {                            \
            visited[o_ / 8] |= (uint8_t)(1u << (o_ % 8));                                          \
            if (sp == cap) {                                                                      \
                const size_t ncap = cap ? cap * 2 : 64;                                            \
                uint32_t *ns = realloc(stack, ncap * sizeof(*ns));                                 \
                if (!ns) {                                                                         \
                    free(stack);                                                                   \
                    free(visited);                                                                 \
                    return;                                                                        \
                }                                                                                  \
                stack = ns;                                                                        \
                cap = ncap;                                                                        \
            }                                                                                      \
            stack[sp++] = o_;                                                                      \
        }                                                                                          \
    } while (0)
    DIR_PUSH(0);
    uint32_t seen = 0;
    while (sp) {
        const uint32_t off = stack[--sp];
        if (++seen > max_entries) {
            break;
        }
        const uint8_t *e = dir + off;
        const uint16_t left = nc_rd16(e), right = nc_rd16(e + 2);
        if (left == 0xFFFF && right == 0xFFFF && e[12] == 0xFF) {
            continue; /* padding */
        }
        if (!fn(ctx, e)) {
            break;
        }
        /* Right first, so left pops first (pre-order as before). */
        if (right && right != 0xFFFF) {
            DIR_PUSH(right * 4u);
        }
        if (left && left != 0xFFFF) {
            DIR_PUSH(left * 4u);
        }
    }
#undef DIR_PUSH
    free(stack);
    free(visited);
}

struct DirSearch {
    const uint8_t *dir;
    uint32_t size;
    const char *name;
    size_t namelen;
    NcDiscFile *out;
    bool found;
};

static bool dir_search_entry(void *ctx, const uint8_t *e)
{
    struct DirSearch *s = ctx;
    const uint8_t nlen = e[13];
    if ((uint32_t)(e - s->dir) + 14 + nlen <= s->size && name_eq(e + 14, nlen, s->name, s->namelen)) {
        s->out->sector = nc_rd32(e + 4);
        s->out->size = nc_rd32(e + 8);
        s->out->attr = e[12];
        s->found = true;
        return false;
    }
    return true;
}

static bool dir_search(const uint8_t *dir, uint32_t size, const char *name, size_t namelen,
                       NcDiscFile *out)
{
    struct DirSearch s = {dir, size, name, namelen, out, false};
    dir_for_each(dir, size, dir_search_entry, &s);
    return s.found;
}

/* the disc's own files */
static bool disc_find(const NcDisc *d, const char *path, NcDiscFile *out)
{
    NcDiscFile cur = {d->root_sector, d->root_size, 0x10};
    const char *p = path;
    while (*p) {
        while (*p == '\\' || *p == '/') {
            p++;
        }
        if (!*p) {
            break;
        }
        const char *end = p;
        while (*end && *end != '\\' && *end != '/') {
            end++;
        }
        if (!(cur.attr & 0x10) || !cur.size) {
            return false;
        }
        uint8_t *dir = malloc(cur.size);
        if (!dir) {
            return false;
        }
        bool ok = disc_read_at(d, d->part_off + (uint64_t)cur.sector * NC_XDVDFS_SECTOR,
                               dir, cur.size) &&
                  dir_search(dir, cur.size, p, (size_t)(end - p), &cur);
        free(dir);
        if (!ok) {
            return false;
        }
        p = end;
    }
    *out = cur;
    return true;
}

/* Walks a whole directory tree, reporting every entry (no entry cap: the
 * count a listing reports must be the folder's true total). */
struct DirWalk {
    const uint8_t *dir;
    uint32_t size;
    void (*fn)(void *ctx, const char *name, uint32_t size, bool is_dir);
    void *ctx;
};

static bool dir_walk_entry(void *ctx, const uint8_t *e)
{
    struct DirWalk *w = ctx;
    const uint8_t nlen = e[13];
    if ((uint32_t)(e - w->dir) + 14 + nlen <= w->size && nlen) {
        char name[256];
        const size_t n = nlen < sizeof(name) - 1 ? nlen : sizeof(name) - 1;
        memcpy(name, e + 14, n);
        name[n] = 0;
        w->fn(w->ctx, name, nc_rd32(e + 8), (e[12] & 0x10) != 0);
    }
    return true;
}

static void dir_walk(const uint8_t *dir, uint32_t size,
                     void (*fn)(void *ctx, const char *name, uint32_t size, bool is_dir), void *ctx)
{
    struct DirWalk w = {dir, size, fn, ctx};
    dir_for_each(dir, size, dir_walk_entry, &w);
}

/* The overlay's children of a folder, collected so the disc's own listing
 * can leave the replaced ones to them (nc_disc_list). */
struct OvChildren {
    struct {
        char *name;
        uint32_t size;
        bool is_dir;
    } *e;
    unsigned n, cap;
};

static void ov_child_collect(void *ctx, const char *name, uint32_t size, bool is_dir)
{
    struct OvChildren *c = ctx;
    if (c->n == c->cap) {
        const unsigned cap = c->cap ? c->cap * 2 : 16;
        void *e = realloc(c->e, cap * sizeof(*c->e));
        if (!e) {
            return;
        }
        c->e = e;
        c->cap = cap;
    }
    c->e[c->n].name = strdup(name);
    if (!c->e[c->n].name) {
        return;
    }
    c->e[c->n].size = size;
    c->e[c->n].is_dir = is_dir;
    c->n++;
}

struct ListSkip {
    const struct OvChildren *skip;   /* names the overlay holds instead */
    void (*fn)(void *ctx, const char *name, uint32_t size, bool is_dir);
    void *ctx;
};

static void list_skip_entry(void *ctx, const char *name, uint32_t size, bool is_dir)
{
    struct ListSkip *l = ctx;
    for (unsigned i = 0; i < l->skip->n; i++) {
        if (!strcasecmp(l->skip->e[i].name, name)) {
            return;
        }
    }
    l->fn(l->ctx, name, size, is_dir);
}

bool nc_disc_list(const NcDisc *d, const char *dir,
                  void (*fn)(void *ctx, const char *name, uint32_t size, bool is_dir), void *ctx)
{
    NcDiscFile cur;
    const bool have = nc_disc_find(d, dir, &cur);
    if (have && !(cur.attr & 0x10)) {
        return false;           /* a file, not a folder */
    }
    struct OvChildren children = {0};
    if (d->ov) {
        nc_disc_overlay_list(d, dir, ov_child_collect, &children);
    }
    bool disc_ok = false;
    if (d->fd >= 0 && disc_find(d, dir, &cur) && (cur.attr & 0x10)) {
        disc_ok = true;
        if (cur.size) {
            uint8_t *buf = malloc(cur.size);
            if (!buf) {
                disc_ok = false;
            } else {
                if (disc_read_at(d, d->part_off + (uint64_t)cur.sector * NC_XDVDFS_SECTOR,
                                 buf, cur.size)) {
                    struct ListSkip l = {&children, fn, ctx};
                    dir_walk(buf, cur.size, list_skip_entry, &l);
                } else {
                    disc_ok = false;
                }
                free(buf);
            }
        }
    }
    for (unsigned i = 0; i < children.n; i++) {
        fn(ctx, children.e[i].name, children.e[i].size, children.e[i].is_dir);
        free(children.e[i].name);
    }
    free(children.e);
    return have || disc_ok;
}

/* ---- the overlay (mods, and a game in a folder) ----
 * Entries keyed by their path, normalized: no leading slash, backslashes,
 * lower case. Added in the order given, then sealed: sorted by path, the
 * later of two at a path stays (a file over a folder either way). A mod's
 * entry is a host file; a folder game's are its own files, opened through
 * the front end's document opener (or host paths in a desktop manifest),
 * and stay recorded as the entry's base when a mod replaces them, so
 * nc_disc_find_orig still sees the game's own bytes. A file's descriptor
 * opens at its first read and is cached, bounded (ov_read). */
#define NC_DISC_PATH_MAX 1024u   /* a longer path is refused, never truncated */
#define OV_FD_CACHE_MAX 128u     /* cached descriptors; the rest reopen */
#define OV_ENTRIES_MAX 1000000u

typedef enum OvKind { OV_DIR, OV_HOST, OV_DOC } OvKind;

typedef struct OvEntry {
    char *path;                 /* normalized: the key */
    char *shown;                /* as given (listings), the same length */
    char *src;                  /* host path or document URI; NULL: a folder */
    char *base_src;             /* the folder game's own source, when a mod
                                   replaced it (or it is the game's own) */
    uint32_t size;
    uint32_t base_size;
    unsigned seq;               /* the order added: the later wins */
    OvKind kind;
    OvKind base_kind;           /* OV_DIR: no base file */
    bool base;                  /* a folder game's entry (or replaced one) */
    bool open_logged;           /* an open failure was logged for it */
    bool opening;               /* a thread is opening it (ov_read) */
    int fd;                     /* cached descriptor, -1: none */
    unsigned refs;              /* reads using fd now: it must not close */
    uint64_t used;              /* last use, for eviction */
} OvEntry;

typedef struct OvPatch {
    uint32_t sector;            /* the file it patches (its NcDiscFile) */
    uint64_t off;
    uint32_t len;
    uint8_t *bytes;
} OvPatch;

struct NcDiscOverlay {
    OvEntry *e;
    unsigned n, cap;
    bool sealed;
    bool reopenable;            /* sealed by a folder open: mods may add */
    unsigned dupes;             /* entries dropped at a path already held */
    OvPatch *p;
    unsigned np, pcap;
    pthread_mutex_t mu;         /* the fd cache: fd/refs/used/opening */
    unsigned open_fds;
    uint64_t tick;
};

/* The front end's document opener (nc_disc_set_document_opener). */
static int (*g_doc_opener)(const char *uri);

void nc_disc_set_document_opener(int (*opener)(const char *uri))
{
    __atomic_store_n(&g_doc_opener, opener, __ATOMIC_RELEASE);
}

/* A path normalized (see above), malloc'd; NULL when it is longer than
 * NC_DISC_PATH_MAX, which no entry can be either. */
static char *norm_dup(const char *in, bool lower)
{
    char *out = malloc(strlen(in) + 1);
    if (!out) {
        return NULL;
    }
    size_t n = 0;
    while (*in == '\\' || *in == '/') {
        in++;
    }
    for (; *in; in++) {
        char c = *in == '/' ? '\\' : lower ? (char)tolower((unsigned char)*in) : *in;
        if (c == '\\' && n && out[n - 1] == '\\') {
            continue;
        }
        out[n++] = c;
    }
    while (n && out[n - 1] == '\\') {
        n--;
    }
    out[n] = 0;
    if (n > NC_DISC_PATH_MAX) {
        free(out);
        return NULL;
    }
    return out;
}

static NcDiscOverlay *ov_of(NcDisc *d)
{
    if (!d->ov) {
        d->ov = calloc(1, sizeof(*d->ov));
        if (d->ov) {
            pthread_mutex_init(&d->ov->mu, NULL);
        }
    }
    return d->ov;
}

static void ov_entry_free(OvEntry *e)
{
    free(e->path);
    free(e->shown);
    free(e->src);
    free(e->base_src);
    if (e->fd >= 0) {
        close(e->fd);
    }
    memset(e, 0, sizeof(*e));
    e->fd = -1;
}

static void ov_free_all(NcDisc *d)
{
    NcDiscOverlay *o = d->ov;
    if (!o) {
        return;
    }
    for (unsigned i = 0; i < o->n; i++) {
        ov_entry_free(&o->e[i]);   /* its cached descriptor too */
    }
    free(o->e);
    for (unsigned i = 0; i < o->np; i++) {
        free(o->p[i].bytes);
    }
    free(o->p);
    pthread_mutex_destroy(&o->mu);
    free(o);
    d->ov = NULL;
}

/* path/shown normalized (shown keeps its case); the entry is a folder
 * until the caller gives it a source. */
static OvEntry *ov_push(NcDiscOverlay *o, const char *path, const char *shown)
{
    if (o->n == o->cap) {
        unsigned cap = o->cap ? o->cap * 2 : 64;
        OvEntry *e = realloc(o->e, cap * sizeof(*e));
        if (!e) {
            return NULL;
        }
        o->e = e;
        o->cap = cap;
    }
    OvEntry *e = &o->e[o->n];
    memset(e, 0, sizeof(*e));
    e->path = strdup(path);
    e->shown = strdup(shown);
    if (!e->path || !e->shown) {
        ov_entry_free(e);
        return NULL;
    }
    e->seq = o->n++;
    e->fd = -1;
    return e;
}

static int ov_cmp(const void *a, const void *b)
{
    const OvEntry *x = a, *y = b;
    const int c = strcmp(x->path, y->path);
    return c ? c : (x->seq > y->seq) - (x->seq < y->seq);
}

/* Sorted by path, one entry a path: the later added stays, except that a
 * folder never takes a file's place. A replaced folder entry's base (the
 * game's own file) moves to the entry that replaced it. Boot-time only:
 * no read may run while the entries move. */
static void ov_sort_dedup(NcDiscOverlay *o)
{
    qsort(o->e, o->n, sizeof(*o->e), ov_cmp);
    unsigned n = 0;
    for (unsigned i = 0; i < o->n; i++) {
        if (n && !strcmp(o->e[n - 1].path, o->e[i].path)) {
            o->dupes++;
            if (o->e[i].kind == OV_DIR && o->e[n - 1].kind != OV_DIR) {
                ov_entry_free(&o->e[i]);
                continue;
            }
            if (o->e[n - 1].base && !o->e[i].base) {
                o->e[i].base = true;
                o->e[i].base_kind = o->e[n - 1].base_kind;
                o->e[i].base_size = o->e[n - 1].base_size;
                o->e[i].base_src = o->e[n - 1].base_src;
                o->e[n - 1].base_src = NULL;
            }
            ov_entry_free(&o->e[n - 1]);
            o->e[n - 1] = o->e[i];
            continue;
        }
        o->e[n++] = o->e[i];
    }
    o->n = n;
}

void nc_disc_overlay_seal(NcDisc *d)
{
    NcDiscOverlay *o = d->ov;
    if (!o || o->sealed) {
        return;
    }
    ov_sort_dedup(o);
    o->sealed = true;
    o->reopenable = false;
}

/* In the first n entries, sorted and deduped (a sealed overlay's, or a
 * folder manifest's before its parents are added). */
static const OvEntry *ov_find_in(const NcDiscOverlay *o, unsigned n, const char *norm)
{
    unsigned lo = 0, hi = n;
    while (lo < hi) {
        const unsigned mid = (lo + hi) / 2;
        const int c = strcmp(o->e[mid].path, norm);
        if (!c) {
            return &o->e[mid];
        }
        if (c < 0) {
            lo = mid + 1;
        } else {
            hi = mid;
        }
    }
    return NULL;
}

static const OvEntry *ov_find(const NcDiscOverlay *o, const char *norm)
{
    return o && o->sealed ? ov_find_in(o, o->n, norm) : NULL;
}

bool nc_disc_overlay_file(NcDisc *d, const char *path, const char *host)
{
    NcDiscOverlay *o = ov_of(d);
    char *p = norm_dup(path, true);
    char *shown = norm_dup(path, false);   /* the same length: only the case differs */
    struct stat st;
    if (!o || !p || !shown || !*p || stat(host, &st) != 0 || !S_ISREG(st.st_mode)) {
        free(p);
        free(shown);
        return false;
    }
    if (st.st_size > 0xFFFFFFFFll) {
        nc_log("hakuX-native-mods", "%s: %lld bytes is over the disc's 4 GiB file limit, not used",
               path, (long long)st.st_size);
        free(p);
        free(shown);
        return false;
    }
    if (o->sealed && o->reopenable) {
        o->sealed = false;      /* mods over a folder game: seal again after */
    }
    if (o->sealed) {
        free(p);
        free(shown);
        return false;
    }
    OvEntry *e = ov_push(o, p, shown);
    if (!e || !(e->src = strdup(host))) {
        free(p);
        free(shown);
        return false;
    }
    e->kind = OV_HOST;
    e->size = (uint32_t)st.st_size;
    /* the folders on its way the disc doesn't have */
    for (char *s = strchr(p, '\\'); s; s = strchr(s + 1, '\\')) {
        const size_t at = (size_t)(s - p);
        *s = 0;
        shown[at] = 0;
        NcDiscFile f;
        if (!disc_find(d, p, &f)) {
            ov_push(o, p, shown);
        } else if (!(f.attr & 0x10)) {
            nc_log("hakuX-native-mods", "%s: %s is a file on the disc", path, p);
        }
        *s = '\\';
        shown[at] = '\\';
    }
    free(p);
    free(shown);
    return true;
}

/* ---- a game in a folder (its manifest) ---- */

/* A manifest relative path: no leading or trailing slash, no empty, "."
 * or ".." component, no backslash or control character. */
static bool manifest_rel_ok(const char *rel)
{
    const size_t len = strlen(rel);
    if (!len || len > NC_DISC_PATH_MAX || rel[0] == '/' || rel[len - 1] == '/') {
        return false;
    }
    const char *p = rel;
    for (;;) {
        const char *slash = strchr(p, '/');
        const size_t n = slash ? (size_t)(slash - p) : strlen(p);
        if (!n || (n == 1 && p[0] == '.') || (n == 2 && p[0] == '.' && p[1] == '.')) {
            return false;
        }
        for (size_t i = 0; i < n; i++) {
            const unsigned char c = (unsigned char)p[i];
            if (c == '\\' || c < 0x20 || c == 0x7F) {
                return false;
            }
        }
        if (!slash) {
            return true;
        }
        p = slash + 1;
    }
}

static bool manifest_size(const char *s, uint64_t *out)
{
    if (!*s || *s == '-' || *s == '+' || *s == ' ') {
        return false;
    }
    errno = 0;
    char *end;
    const unsigned long long v = strtoull(s, &end, 10);
    if (errno || *end) {
        return false;
    }
    *out = v;
    return true;
}

bool nc_disc_open_folder_manifest(NcDisc *d, const char *manifest_path)
{
    memset(d, 0, sizeof(*d));
    d->fd = -1;
    FILE *fp = fopen(manifest_path, "r");
    if (!fp) {
        nc_log("hakuX-native", "disc: folder game's manifest %s can't be opened (%s)",
               manifest_path, strerror(errno));
        return false;
    }
    NcDiscOverlay *o = ov_of(d);
    if (!o) {
        fclose(fp);
        return false;
    }
    char *line = NULL;
    size_t line_cap = 0;
    ssize_t got;
    unsigned lineno = 0, bad = 0, too_big = 0;
    bool fatal = false;
    while (!fatal && (got = getline(&line, &line_cap, fp)) >= 0) {
        lineno++;
        while (got && (line[got - 1] == '\n' || line[got - 1] == '\r')) {
            line[--got] = 0;
        }
        char *s = line;
        if (lineno == 1 && !strncmp(s, "\xEF\xBB\xBF", 3)) {
            s += 3;             /* a UTF-8 BOM */
        }
        if (!*s) {
            continue;
        }
        /* kind \t relative path \t size \t source (the rest of the line) */
        char *f[4] = {s, NULL, NULL, ""};
        for (int i = 1; i < 4; i++) {
            char *tab = strchr(f[i - 1], '\t');
            if (!tab) {
                break;
            }
            *tab = 0;
            f[i] = tab + 1;
        }
        const bool is_file = !strcmp(f[0], "F") || !strcmp(f[0], "H");
        const bool is_dir = !strcmp(f[0], "D");
        uint64_t size = 0;
        if ((!is_file && !is_dir) || !f[1] || !f[2] || !manifest_rel_ok(f[1]) ||
            !manifest_size(f[2], &size) || (is_dir && (size || *f[3])) || (is_file && !*f[3])) {
            if (bad < 8) {
                nc_log("hakuX-native", "disc: folder manifest line %u ignored (not F/D/H, path, size, source)",
                       lineno);
            }
            bad++;
            continue;
        }
        if (size > 0xFFFFFFFFull) {
            if (too_big < 8) {
                nc_log("hakuX-native", "disc: folder game %s is %llu bytes, over the disc's 4 GiB file "
                       "limit, ignored", f[1], (unsigned long long)size);
            }
            too_big++;
            continue;
        }
        if (o->n >= OV_ENTRIES_MAX) {
            nc_log("hakuX-native", "disc: folder manifest has over %u entries, not opened", OV_ENTRIES_MAX);
            fatal = true;
            break;
        }
        char *p = norm_dup(f[1], true);
        char *shown = norm_dup(f[1], false);
        OvEntry *e = p && shown ? ov_push(o, p, shown) : NULL;
        free(p);
        free(shown);
        if (!e) {
            fatal = true;
            break;
        }
        e->base = true;
        e->size = e->base_size = (uint32_t)size;
        if (is_file) {
            e->kind = e->base_kind = f[0][0] == 'F' ? OV_DOC : OV_HOST;
            e->src = strdup(f[3]);
            e->base_src = strdup(f[3]);
            if (!e->src || !e->base_src) {
                fatal = true;
            }
        }
    }
    free(line);
    fclose(fp);
    if (!fatal) {
        ov_sort_dedup(o);
        const unsigned dupes = o->dupes;
        /* Nothing lives under a file: entries there are dropped. */
        unsigned dropped = 0;
        {
            bool *drop = calloc(o->n ? o->n : 1, sizeof(bool));
            if (!drop) {
                fatal = true;
            } else {
                for (unsigned i = 0; i < o->n; i++) {
                    const char *path = o->e[i].path;
                    for (const char *s = strchr(path, '\\'); s; s = strchr(s + 1, '\\')) {
                        char *ancestor = strndup(path, (size_t)(s - path));
                        const OvEntry *a = ancestor ? ov_find_in(o, o->n, ancestor) : NULL;
                        free(ancestor);
                        if (a && a->kind != OV_DIR) {
                            drop[i] = true;
                            dropped++;
                            break;
                        }
                    }
                }
                unsigned n = 0;
                for (unsigned i = 0; i < o->n; i++) {
                    if (drop[i]) {
                        ov_entry_free(&o->e[i]);
                    } else {
                        o->e[n++] = o->e[i];
                    }
                }
                o->n = n;
                free(drop);
            }
        }
        const OvEntry *xbe = ov_find_in(o, o->n, "default.xbe");
        if (!fatal && (!xbe || xbe->kind == OV_DIR)) {
            nc_log("hakuX-native", "disc: folder game has no default.xbe at its root, not opened");
            fatal = true;
        }
        if (!fatal) {
            /* the folders on the entries' way the manifest didn't list
             * (duplicates among them seal away) */
            const unsigned listed = o->n;
            for (unsigned i = 0; i < listed && !fatal; i++) {
                char *p = strdup(o->e[i].path);
                char *shown = strdup(o->e[i].shown);
                if (!p || !shown) {
                    free(p);
                    free(shown);
                    fatal = true;
                    break;
                }
                for (char *s = strchr(p, '\\'); s && !fatal; s = strchr(s + 1, '\\')) {
                    const size_t at = (size_t)(s - p);
                    *s = 0;
                    shown[at] = 0;
                    if (!ov_find_in(o, listed, p)) {
                        OvEntry *e = ov_push(o, p, shown);
                        if (!e) {
                            fatal = true;
                        } else {
                            e->base = true;
                        }
                    }
                    *s = '\\';
                    shown[at] = '\\';
                }
                free(p);
                free(shown);
            }
        }
        if (!fatal) {
            nc_disc_overlay_seal(d);
            o->reopenable = true;   /* the mods install over it next */
            d->folder = true;
            unsigned files = 0;
            uint64_t bytes = 0, hash = 1469598103934665603ull;   /* FNV-1a */
            for (unsigned i = 0; i < o->n; i++) {
                const OvEntry *e = &o->e[i];
                if (!e->base) {
                    continue;
                }
                files += e->base_kind != OV_DIR;
                bytes += e->base_kind != OV_DIR ? e->base_size : 0;
                for (const char *s = e->path; *s; s++) {
                    hash = (hash ^ (uint8_t)*s) * 1099511628211ull;
                }
                const uint32_t v = e->base_size;
                for (int b = 0; b < 4; b++) {
                    hash = (hash ^ (uint8_t)(v >> (8 * b))) * 1099511628211ull;
                }
                hash = (hash ^ (uint8_t)e->base_kind) * 1099511628211ull;
            }
            d->folder_bytes = bytes;
            d->folder_hash = (uint32_t)(hash ^ (hash >> 32));
            nc_log("hakuX-native", "disc: folder game, %u entries (%u files, %llu bytes)%s%s%s",
                   o->n, files, (unsigned long long)bytes,
                   dupes ? ", paths repeated or differing only in case: the later kept" : "",
                   bad ? ", manifest lines ignored" : "", too_big ? ", files over 4 GiB ignored" : "");
            if (dupes || bad || too_big || dropped) {
                nc_log("hakuX-native", "disc: folder manifest: %u repeated paths, %u bad lines, "
                       "%u files over 4 GiB, %u entries under a file dropped",
                       dupes, bad, too_big, dropped);
            }
            return true;
        }
    }
    nc_disc_close(d);
    return false;
}

bool nc_disc_find(const NcDisc *d, const char *path, NcDiscFile *out)
{
    if (d->ov) {
        char *p = norm_dup(path, true);
        const OvEntry *e = p ? ov_find(d->ov, p) : NULL;
        free(p);
        if (e) {
            out->sector = NC_DISC_OVERLAY + (uint32_t)(e - d->ov->e);
            out->size = e->size;
            out->attr = e->kind == OV_DIR ? 0x10 : 0x01;   /* a folder, or read-only */
            return true;
        }
    }
    return disc_find(d, path, out);
}

bool nc_disc_overlay_patch(NcDisc *d, const char *path, uint64_t off, const uint8_t *bytes, uint32_t len)
{
    NcDiscOverlay *o = ov_of(d);
    NcDiscFile f;
    if (!o || !len || !nc_disc_find(d, path, &f) || (f.attr & 0x10) || off + len > f.size) {
        return false;
    }
    if (o->np == o->pcap) {
        unsigned cap = o->pcap ? o->pcap * 2 : 16;
        OvPatch *p = realloc(o->p, cap * sizeof(*p));
        if (!p) {
            return false;
        }
        o->p = p;
        o->pcap = cap;
    }
    OvPatch *p = &o->p[o->np];
    if (!(p->bytes = malloc(len))) {
        return false;
    }
    memcpy(p->bytes, bytes, len);
    p->sector = f.sector;
    p->off = off;
    p->len = len;
    o->np++;
    return true;
}

void nc_disc_overlay_list(const NcDisc *d, const char *dir,
                          void (*fn)(void *ctx, const char *name, uint32_t size, bool is_dir), void *ctx)
{
    const NcDiscOverlay *o = d->ov;
    if (!o || !o->sealed) {
        return;
    }
    char *p = norm_dup(dir, true);
    if (!p) {
        return;
    }
    const size_t n = strlen(p);
    const size_t at = n ? n + 1 : 0;    /* children start this far in */
    /* The children sort together under the "dir\" prefix: start there. */
    char *prefix = malloc(at + 1);
    if (!prefix) {
        free(p);
        return;
    }
    memcpy(prefix, p, n);
    if (n) {
        prefix[n] = '\\';
    }
    prefix[at] = 0;
    unsigned lo = 0, hi = o->n;
    while (lo < hi) {
        const unsigned mid = (lo + hi) / 2;
        if (strcmp(o->e[mid].path, prefix) < 0) {
            lo = mid + 1;
        } else {
            hi = mid;
        }
    }
    for (unsigned i = lo; i < o->n && !strncmp(o->e[i].path, prefix, at); i++) {
        if (o->e[i].path[at] && !strchr(o->e[i].path + at, '\\')) {
            fn(ctx, o->e[i].shown + at, o->e[i].size, o->e[i].kind == OV_DIR);
        }
    }
    free(prefix);
    free(p);
}

/* One source opened: a host path, or a document through the front end's
 * opener. -1 with errno set (ENOSYS: no opener registered). */
static int ov_open_src(OvKind kind, const char *src)
{
    if (kind == OV_HOST) {
        return open(src, O_RDONLY | O_CLOEXEC);
    }
    int (*opener)(const char *) = __atomic_load_n(&g_doc_opener, __ATOMIC_ACQUIRE);
    if (!opener) {
        errno = ENOSYS;
        return -1;
    }
    const int fd = opener(src);
    if (fd < 0) {
        errno = EIO;
    }
    return fd;
}

static void ov_open_failed(OvEntry *e, int err)
{
    if (e->open_logged) {
        return;
    }
    e->open_logged = true;
    if (e->kind == OV_HOST && !e->base) {
        nc_log("hakuX-native-mods", "%s: can't open %s", e->path, e->src);
    } else if (err == ENOSYS) {
        nc_log("hakuX-native", "disc: folder game %s can't open: no document opener registered", e->shown);
    } else {
        /* the relative path only: a document URI is the user's storage */
        nc_log("hakuX-native", "disc: %s can't open (%s)", e->shown, strerror(err));
    }
}

/* The least recently used cached descriptor nobody is reading, closed.
 * Under o->mu. False when every cached one is in use. */
static bool ov_evict_one(NcDiscOverlay *o)
{
    OvEntry *victim = NULL;
    for (unsigned i = 0; i < o->n; i++) {
        OvEntry *e = &o->e[i];
        if (e->fd >= 0 && !e->refs && (!victim || e->used < victim->used)) {
            victim = e;
        }
    }
    if (!victim) {
        return false;
    }
    close(victim->fd);
    victim->fd = -1;
    o->open_fds--;
    return true;
}

static bool ov_read(const NcDisc *d, const NcDiscFile *f, uint64_t off, void *buf, size_t len)
{
    NcDiscOverlay *o = d->ov;
    const uint32_t i = f->sector & ~(NC_DISC_OVERLAY | NC_DISC_ORIG);
    if (!o || (f->sector & NC_DISC_ORIG) || i >= o->n) {
        return false;
    }
    pthread_mutex_lock(&o->mu);
    OvEntry *e = &o->e[i];
    if (e->kind == OV_DIR) {
        pthread_mutex_unlock(&o->mu);
        return false;
    }
    if (e->fd >= 0) {
        const int fd = e->fd;
        e->refs++;
        e->used = ++o->tick;
        pthread_mutex_unlock(&o->mu);
        errno = 0;
        const bool ok = pread_all(fd, buf, len, off);
        const int err = errno;
        pthread_mutex_lock(&o->mu);
        o->e[i].refs--;
        if (!ok && !o->e[i].open_logged) {
            /* e.g. a document descriptor that can't seek, or a file
             * shorter than the manifest said */
            o->e[i].open_logged = true;
            nc_log("hakuX-native", "disc: %s can't be read at %llu (%s)", o->e[i].shown,
                   (unsigned long long)off, err ? strerror(err) : "short read");
        }
        pthread_mutex_unlock(&o->mu);
        return ok;
    }
    if (e->opening) {
        /* Another thread is opening it (a document open can take a
         * while): read through a descriptor of our own, uncached. */
        const OvKind kind = e->kind;
        char *src = strdup(e->src);
        pthread_mutex_unlock(&o->mu);
        const int fd = src ? ov_open_src(kind, src) : -1;
        free(src);
        if (fd < 0) {
            return false;
        }
        const bool ok = pread_all(fd, buf, len, off);
        close(fd);
        return ok;
    }
    e->opening = true;
    const OvKind kind = e->kind;
    char *src = strdup(e->src);
    pthread_mutex_unlock(&o->mu);
    int fd = src ? ov_open_src(kind, src) : -1;
    int err = errno;
    if (fd < 0 && (err == EMFILE || err == ENFILE)) {
        /* The cache is the pressure: drop what nobody reads, try again. */
        pthread_mutex_lock(&o->mu);
        while (ov_evict_one(o)) {
        }
        pthread_mutex_unlock(&o->mu);
        fd = src ? ov_open_src(kind, src) : -1;
        err = errno;
    }
    free(src);
    pthread_mutex_lock(&o->mu);
    e = &o->e[i];
    e->opening = false;
    if (fd < 0) {
        ov_open_failed(e, err);
        pthread_mutex_unlock(&o->mu);
        return false;
    }
    e->open_logged = false;
    if (o->open_fds >= OV_FD_CACHE_MAX && !ov_evict_one(o)) {
        pthread_mutex_unlock(&o->mu);   /* every cached one in use: uncached */
        const bool ok = pread_all(fd, buf, len, off);
        close(fd);
        return ok;
    }
    e->fd = fd;
    o->open_fds++;
    e->refs = 1;
    e->used = ++o->tick;
    pthread_mutex_unlock(&o->mu);
    const bool ok = pread_all(fd, buf, len, off);
    pthread_mutex_lock(&o->mu);
    o->e[i].refs--;
    pthread_mutex_unlock(&o->mu);
    return ok;
}

bool nc_disc_find_orig(const NcDisc *d, const char *path, NcDiscFile *out)
{
    if (d->folder) {
        /* The folder game's own entry, past a mod that replaced it. */
        char *p = norm_dup(path, true);
        const OvEntry *e = p ? ov_find(d->ov, p) : NULL;
        free(p);
        if (!e || !e->base) {
            return false;
        }
        out->sector = NC_DISC_OVERLAY | NC_DISC_ORIG | (uint32_t)(e - d->ov->e);
        out->size = e->base_kind == OV_DIR ? 0 : e->base_size;
        out->attr = e->base_kind == OV_DIR ? 0x10 : 0x01;
        return true;
    }
    return disc_find(d, path, out);
}

bool nc_disc_read_orig(const NcDisc *d, const NcDiscFile *f, uint64_t off, void *buf, size_t len)
{
    if (f->sector & NC_DISC_ORIG) {
        NcDiscOverlay *o = d->ov;
        const uint32_t i = f->sector & ~(NC_DISC_OVERLAY | NC_DISC_ORIG);
        if (!o || i >= o->n || off + len > f->size) {
            return false;
        }
        OvEntry *e = &o->e[i];
        if (!e->base || e->base_kind == OV_DIR) {
            return false;
        }
        const int fd = ov_open_src(e->base_kind, e->base_src);
        if (fd < 0) {
            const int err = errno;
            pthread_mutex_lock(&o->mu);
            ov_open_failed(e, err);
            pthread_mutex_unlock(&o->mu);
            return false;
        }
        const bool ok = pread_all(fd, buf, len, off);
        close(fd);
        return ok;
    }
    return f->sector < NC_DISC_OVERLAY && off + len <= f->size &&
           disc_read_at(d, d->part_off + (uint64_t)f->sector * NC_XDVDFS_SECTOR + off, buf, len);
}

bool nc_disc_read_file(const NcDisc *d, const NcDiscFile *f, uint64_t off, void *buf, size_t len)
{
    if (off + len > f->size) {
        return false;
    }
    return f->sector >= NC_DISC_OVERLAY
               ? ov_read(d, f, off, buf, len)
               : disc_read_at(d, d->part_off + (uint64_t)f->sector * NC_XDVDFS_SECTOR + off, buf, len);
}

bool nc_disc_read(const NcDisc *d, const NcDiscFile *f, uint64_t off, void *buf, size_t len)
{
    const bool ok = nc_disc_read_file(d, f, off, buf, len);
    if (ok && d->ov) {
        for (unsigned i = 0; i < d->ov->np; i++) {
            const OvPatch *p = &d->ov->p[i];
            if (p->sector != f->sector || p->off >= off + len || p->off + p->len <= off) {
                continue;
            }
            const uint64_t a = p->off > off ? p->off : off;
            const uint64_t b = p->off + p->len < off + len ? p->off + p->len : off + len;
            memcpy((uint8_t *)buf + (a - off), p->bytes + (a - p->off), (size_t)(b - a));
        }
    }
    return ok;
}
