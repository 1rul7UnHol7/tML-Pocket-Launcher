#include "vgmstream.h"
#include "base/info.h"
#include "util/string_utils.h"

static const char* fsb_formats[] = { "fsb", "snd", "ps3" };

const char** vgmstream_get_formats(size_t* size) {
    if (size) *size = sizeof(fsb_formats) / sizeof(fsb_formats[0]);
    return fsb_formats;
}

const char** vgmstream_get_common_formats(size_t* size) {
    if (size) *size = 0;
    return NULL;
}

void get_vgmstream_coding_description(VGMSTREAM* vgmstream, char* dst, size_t dst_size) {
    const char* desc = "unknown";
    if (vgmstream) {
        switch (vgmstream->coding_type) {
            case coding_PCM8_U: desc = "PCM8"; break;
            case coding_PCM16LE: desc = "PCM16LE"; break;
            case coding_PCM16BE: desc = "PCM16BE"; break;
            case coding_PCMFLOAT: desc = "PCMFLOAT"; break;
            case coding_NGC_DSP:
            case coding_NGC_DSP_subint: desc = "GCADPCM"; break;
            case coding_XBOX_IMA:
            case coding_FSB_IMA: desc = "IMA ADPCM"; break;
            case coding_PSX: desc = "PSX ADPCM"; break;
            case coding_HEVAG: desc = "HEVAG"; break;
            case coding_VORBIS_custom: desc = "FSB Vorbis"; break;
            case coding_FADPCM: desc = "FADPCM"; break;
            default: break;
        }
    }
    snprintf(dst, dst_size, "%s", desc);
}

void get_vgmstream_layout_description(VGMSTREAM* vgmstream, char* dst, size_t dst_size) {
    const char* desc = "unknown";
    if (vgmstream) {
        if (vgmstream->layout_type == layout_none) desc = "flat";
        else if (vgmstream->layout_type == layout_interleave) desc = "interleave";
    }
    snprintf(dst, dst_size, "%s", desc);
}

void get_vgmstream_meta_description(VGMSTREAM* vgmstream, char* out, size_t out_size) {
    (void)vgmstream;
    snprintf(out, out_size, "FSB5");
}

int get_vgmstream_average_bitrate(VGMSTREAM* vgmstream) {
    if (!vgmstream || vgmstream->sample_rate <= 0 || vgmstream->num_samples < 100)
        return 0;
    size_t size = vgmstream->stream_size;
    if (size == 0 && vgmstream->ch && vgmstream->ch[0].streamfile)
        size = get_streamfile_size(vgmstream->ch[0].streamfile);
    return (int)((int64_t)size * 8 * vgmstream->sample_rate / vgmstream->num_samples);
}

void describe_vgmstream(VGMSTREAM* vgmstream, char* dst, size_t dst_size) {
    if (!dst || dst_size == 0)
        return;
    if (!vgmstream) {
        snprintf(dst, dst_size, "NULL VGMSTREAM");
        return;
    }
    snprintf(dst, dst_size, "FSB5 %d Hz %d ch %d samples\n",
             vgmstream->sample_rate, vgmstream->channels, vgmstream->num_samples);
}
