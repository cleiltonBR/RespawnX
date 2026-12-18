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

bool nc_disc_open(NcDisc *d, int fd)
{
    memset(d, 0, sizeof(*d));
    d->fd = fd;
    for (size_t i = 0; i < sizeof(k_part_offsets) / sizeof(k_part_offsets[0]); i++) {
        uint8_t vd[NC_XDVDFS_SECTOR];
        uint64_t off = k_part_offsets[i];
        if (!pread_all(fd, vd, sizeof(vd), off + 32ull * NC_XDVDFS_SECTOR)) {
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
    return false;
}

static void ov_free_all(NcDisc *d);

void nc_disc_close(NcDisc *d)
{
    if (d->fd >= 0) {
        close(d->fd);
    }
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
        bool ok = pread_all(d->fd, dir, cur.size,
                            d->part_off + (uint64_t)cur.sector * NC_XDVDFS_SECTOR) &&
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
                if (pread_all(d->fd, buf, cur.size,
                              d->part_off + (uint64_t)cur.sector * NC_XDVDFS_SECTOR)) {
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
           pread_all(d->fd, buf, len, d->part_off + (uint64_t)f->sector * NC_XDVDFS_SECTOR + off);
}

bool nc_disc_read_file(const NcDisc *d, const NcDiscFile *f, uint64_t off, void *buf, size_t len)
{
    if (off + len > f->size) {
        return false;
    }
    return f->sector >= NC_DISC_OVERLAY
               ? ov_read(d, f, off, buf, len)
               : pread_all(d->fd, buf, len, d->part_off + (uint64_t)f->sector * NC_XDVDFS_SECTOR + off);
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
