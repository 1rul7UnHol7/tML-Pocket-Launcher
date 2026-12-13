#include "base/codec_info.h"

const codec_info_t* codec_get_info(VGMSTREAM* v) {
    switch (v->coding_type) {
#ifdef VGM_USE_VORBIS
        case coding_VORBIS_custom: {
            extern const codec_info_t vorbis_custom_decoder;
            return &vorbis_custom_decoder;
        }
#endif
        case coding_PCMFLOAT: {
            extern const codec_info_t pcmfloat_decoder;
            return &pcmfloat_decoder;
        }
        default:
            return NULL;
    }
}
