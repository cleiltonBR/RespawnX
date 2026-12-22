/*
 * hakuX native core — XDVDFS (Xbox game disc filesystem) reader.
 *
 * Reads files from an Xbox disc image: an extracted XISO or a full disc dump
 * (the game partition at one of the XGD1/2/3 offsets).
 */
#ifndef NATIVE_CORE_XDVDFS_H
#define NATIVE_CORE_XDVDFS_H

#include "native/core/nc.h"

#ifdef __cplusplus
extern "C" {
#endif

#define NC_XDVDFS_SECTOR 2048u

/* Mods (native/core/mods.c): host files over the disc's and byte patches of
 * its files. An overlay file or folder's sector is NC_DISC_OVERLAY plus its
 * index in the overlay, sorted by path (the same whatever the mods' order).
 * A game in a folder (nc_disc_open_folder_manifest) is the overlay itself
 * with no image under it: its entries are the disc's own (the "base" a mod
 * replaces, nc_disc_find_orig), the mods' go over them as over an image.
 * NC_DISC_ORIG marks such a base entry's sector in a find_orig result. */
#define NC_DISC_OVERLAY 0xF0000000u
#define NC_DISC_ORIG    0x08000000u

typedef struct NcDiscOverlay NcDiscOverlay;
typedef struct NcDiscImage NcDiscImage;  /* CSO/CCI/CHD decompression (xdvdfs.c) */

typedef struct NcDisc {
    int fd;                /* the image's; -1: a folder game, or no disc */
    uint64_t part_off;     /* byte offset of the game partition in the image */
    uint32_t root_sector;
    uint32_t root_size;
    NcDiscOverlay *ov;     /* NULL: the disc as it is */
    NcDiscImage *img;      /* NULL: a raw image; else CSO/CCI/CHD */
    bool folder;           /* opened from a folder manifest, not an image */
    uint64_t folder_bytes; /* the folder's files' total size (identity) */
    uint32_t folder_hash;  /* of its paths and sizes (identity) */
} NcDisc;

typedef struct NcDiscFile {
    uint32_t sector;
    uint32_t size;
    uint8_t attr;          /* 0x10: directory */
} NcDiscFile;

bool nc_disc_open(NcDisc *d, int fd);
/* A game extracted to a folder, read through a manifest the front end wrote
 * (UTF-8 TSV, one entry a line):
 *   F\t<relative path, '/' separators>\t<size bytes>\t<document URI>
 *   D\t<relative path>\t0\t
 *   H\t<relative path>\t<size bytes>\t<host path>   (desktop tests only)
 * Relative paths have no leading slash and no "." or ".." component;
 * default.xbe (any case) must be a file at the root, or the open fails.
 * Matching is case-insensitive as the overlay's; of two entries at one path
 * the later wins. The entries are sealed on return, but mods may still be
 * installed over them (nc_disc_overlay_file, then seal again). */
bool nc_disc_open_folder_manifest(NcDisc *d, const char *manifest_path);
/* How a folder game's F entries open: the front end's document opener (the
 * app's SAF bridge), returning a detached fd or -1. Without one, opening
 * such a file fails (logged), it does not crash. */
void nc_disc_set_document_opener(int (*opener)(const char *uri));
/* Closes the image and every cached overlay descriptor, frees the overlay. */
void nc_disc_close(NcDisc *d);
/* The disc image's own bytes at a logical offset (through CSO/CCI/CHD
 * decompression when present) and its logical size: the same for the
 * ISO and any compressed wrapping of it, so identity checks agree. */
bool nc_disc_read_at(const NcDisc *d, uint64_t off, void *buf, size_t len);
uint64_t nc_disc_logical_size(const NcDisc *d);

/* Finds a path such as "\\default.xbe" or "media/x.bin" (either slash,
 * case-insensitive). */
bool nc_disc_find(const NcDisc *d, const char *path, NcDiscFile *out);
/* Lists a folder's entries ("" or "\\" is the root): the disc's own in
 * directory-tree order, the overlay's (a folder game's, a mod's) in its
 * place — a replaced entry once, with the overlay's size. False when the
 * folder is not there. Used to prove whether a missing file's folder
 * exists and what it holds. */
bool nc_disc_list(const NcDisc *d, const char *dir,
                  void (*fn)(void *ctx, const char *name, uint32_t size, bool is_dir), void *ctx);

/* Reads len bytes at offset off of a file. */
bool nc_disc_read(const NcDisc *d, const NcDiscFile *f, uint64_t off, void *buf, size_t len);
/* ... as the title's file I/O sees it: the overlay's files, but not the XBE
 * patches. Those patch the image the core boots, and a title reading an XBE
 * as a file gets the disc's bytes: a title update's patch, built against the
 * disc's XBE and applied by the title's updater, came out damaged over a mod's
 * byte (PGR2, Forza with their 60 fps mods). */
bool nc_disc_read_file(const NcDisc *d, const NcDiscFile *f, uint64_t off, void *buf, size_t len);

/* The overlay, before the title boots: a host file at a disc path (either
 * slash); a later one at the same path takes its place. Folders the disc
 * doesn't have come with it. Then seal (sorted; nc_disc_find sees it), then
 * patches: bytes over a file's content at off (the overlay's file if it
 * replaced it). */
bool nc_disc_overlay_file(NcDisc *d, const char *path, const char *host);
void nc_disc_overlay_seal(NcDisc *d);
bool nc_disc_overlay_patch(NcDisc *d, const char *path, uint64_t off, const uint8_t *bytes, uint32_t len);
/* The disc's own file and bytes, past the overlay and its patches (what
 * identifies the game for savestates, the bytes a patch replaced). */
bool nc_disc_find_orig(const NcDisc *d, const char *path, NcDiscFile *out);
bool nc_disc_read_orig(const NcDisc *d, const NcDiscFile *f, uint64_t off, void *buf, size_t len);
/* The overlay's files and folders in the disc folder dir: replaced ones
 * with their new size, added ones (directory listings). */
void nc_disc_overlay_list(const NcDisc *d, const char *dir,
                          void (*fn)(void *ctx, const char *name, uint32_t size, bool is_dir), void *ctx);

#ifdef __cplusplus
}
#endif

#endif
