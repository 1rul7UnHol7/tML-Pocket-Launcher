#ifndef TML_ASTC_TEXTURE_H
#define TML_ASTC_TEXTURE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct TmlAstcEncoder TmlAstcEncoder;
typedef struct TmlAstcOriginal TmlAstcOriginal;

#define TML_ASTC_BLOCK_4x4 (1u << 0)
#define TML_ASTC_BLOCK_6x6 (1u << 1)
#define TML_ASTC_BLOCK_8x8 (1u << 2)
#define TML_ASTC_BLOCK_ALL (TML_ASTC_BLOCK_4x4 | TML_ASTC_BLOCK_6x6 | TML_ASTC_BLOCK_8x8)

TmlAstcEncoder *TmlAstc_CreateEncoder(const char *cacheDirectory, int originalsOnDisk);
void TmlAstc_DestroyEncoder(TmlAstcEncoder *encoder);

/* Builds both representations; returns NULL when keeping RGBA8 is cheaper. */
TmlAstcOriginal *TmlAstc_Encode(TmlAstcEncoder *encoder, int width, int height,
    const void *rgba, size_t rgbaSize, uint8_t **blocks, size_t *blockSize);
/* Adaptive multi-block ASTC (4x4 sprites/UI, 6x6 sheets/effects, 8x8 backdrops). */
TmlAstcOriginal *TmlAstc_EncodeAdaptive(TmlAstcEncoder *encoder, int width, int height,
    const void *rgba, size_t rgbaSize, uint32_t allowedBlocksMask,
    uint8_t **blocks, size_t *blockSize, int *outBlockDim);
void TmlAstc_FreeOriginal(TmlAstcOriginal *original);
void TmlAstc_FreeBlocks(uint8_t *blocks);
int TmlAstc_Read(const TmlAstcOriginal *original, int x, int y, int width, int height,
    void *destination, size_t destinationSize);

#ifdef __cplusplus
}
#endif

#endif
