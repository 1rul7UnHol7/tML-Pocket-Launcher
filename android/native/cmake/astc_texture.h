#ifndef TML_ASTC_TEXTURE_H
#define TML_ASTC_TEXTURE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct TmlAstcEncoder TmlAstcEncoder;
typedef struct TmlAstcOriginal TmlAstcOriginal;

TmlAstcEncoder *TmlAstc_CreateEncoder(const char *cacheDirectory, int originalsOnDisk);
void TmlAstc_DestroyEncoder(TmlAstcEncoder *encoder);

/* Builds both representations; returns NULL when keeping RGBA8 is cheaper. */
TmlAstcOriginal *TmlAstc_Encode(TmlAstcEncoder *encoder, int width, int height,
    const void *rgba, size_t rgbaSize, uint8_t **blocks, size_t *blockSize);
void TmlAstc_FreeOriginal(TmlAstcOriginal *original);
void TmlAstc_FreeBlocks(uint8_t *blocks);
int TmlAstc_Read(const TmlAstcOriginal *original, int x, int y, int width, int height,
    void *destination, size_t destinationSize);

#ifdef __cplusplus
}
#endif

#endif
