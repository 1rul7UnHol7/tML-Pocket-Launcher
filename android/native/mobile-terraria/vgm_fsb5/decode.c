#include "vgmstream.h"
#include "coding/coding.h"
#include "util/log.h"
#include "base/decode.h"
#include "base/decode_state.h"
#include "base/codec_info.h"

void* decode_init(void) {
    return calloc(1, sizeof(decode_state_t));
}

static void decode_state_reset(VGMSTREAM* vgmstream) {
    if (vgmstream->decode_state)
        memset(vgmstream->decode_state, 0, sizeof(decode_state_t));
}

void decode_free(VGMSTREAM* vgmstream) {
    free(vgmstream->decode_state);
    if (!vgmstream->codec_data)
        return;
    const codec_info_t* codec_info = codec_get_info(vgmstream);
    if (codec_info)
        codec_info->free(vgmstream->codec_data);
}

void decode_seek(VGMSTREAM* vgmstream, int32_t sample) {
    decode_state_reset(vgmstream);
    if (!vgmstream->codec_data)
        return;
    const codec_info_t* codec_info = codec_get_info(vgmstream);
    if (codec_info)
        codec_info->seek(vgmstream, sample);
}

void decode_loop(VGMSTREAM* vgmstream) {
    decode_seek(vgmstream, vgmstream->loop_current_sample);
}

void decode_reset(VGMSTREAM* vgmstream) {
    decode_state_reset(vgmstream);
    if (!vgmstream->codec_data)
        return;
    const codec_info_t* codec_info = codec_get_info(vgmstream);
    if (codec_info)
        codec_info->reset(vgmstream->codec_data);
}

bool decode_setup_coding(VGMSTREAM* vgmstream) {
    vgmstream->codec_internal_updates = false;
    if (vgmstream->layout_type == layout_interleave &&
        vgmstream->channels == 1 &&
        vgmstream->interleave_block_size > 0) {
        switch (vgmstream->coding_type) {
            case coding_NGC_DSP:
            case coding_NGC_DSP_subint:
            case coding_PSX:
                vgmstream->interleave_block_size = 0;
                break;
            default:
                break;
        }
    }
    return true;
}

int decode_get_samples_per_frame(VGMSTREAM* vgmstream) {
    switch (vgmstream->coding_type) {
        case coding_SILENCE:        return 0;
        case coding_NGC_DSP:
        case coding_NGC_DSP_subint: return 14;
        case coding_PCM16LE:
        case coding_PCM16BE:
        case coding_PCM8_U:
        case coding_PCMFLOAT:       return 1;
        case coding_XBOX_IMA:
        case coding_FSB_IMA:        return 64;
        case coding_PSX:
        case coding_HEVAG:          return 28;
        case coding_FADPCM:         return 256;
        default:                    return 0;
    }
}

int decode_get_frame_size(VGMSTREAM* vgmstream) {
    switch (vgmstream->coding_type) {
        case coding_SILENCE:        return 0;
        case coding_NGC_DSP:        return 0x08;
        case coding_NGC_DSP_subint: return 0x08 * vgmstream->channels;
        case coding_PCM16LE:
        case coding_PCM16BE:        return 0x02;
        case coding_PCM8_U:         return 0x01;
        case coding_PCMFLOAT:       return 0x04;
        case coding_XBOX_IMA:       return 0x24;
        case coding_FSB_IMA:        return 0x24 * vgmstream->channels;
        case coding_PSX:
        case coding_HEVAG:          return 0x10;
        case coding_FADPCM:         return 0x8c;
        default:                    return 0;
    }
}

int decode_get_samples_per_shortframe(VGMSTREAM* vgmstream) {
    return decode_get_samples_per_frame(vgmstream);
}

int decode_get_shortframe_size(VGMSTREAM* vgmstream) {
    return decode_get_frame_size(vgmstream);
}

static void decode_frames(sbuf_t* sdst, VGMSTREAM* vgmstream, int samples_to_do) {
    const int max_empty = 1000;
    int num_empty = 0;
    decode_state_t* ds = vgmstream->decode_state;
    sbuf_t* ssrc = &ds->sbuf;

    const codec_info_t* codec_info = codec_get_info(vgmstream);
    ds->samples_left = samples_to_do;

    if (codec_info && codec_info->decode_buf) {
        ds->samples_into = vgmstream->samples_into_block;
        if (!codec_info->decode_buf(vgmstream, sdst))
            goto decode_fail;
        sdst->filled += ds->samples_left;
        return;
    }

    while (sdst->filled < sdst->samples) {
        if (ssrc->filled == 0) {
            if (!codec_info || !codec_info->decode_frame(vgmstream))
                goto decode_fail;
        }
        if (ssrc->filled == 0) {
            if (++num_empty > max_empty)
                goto decode_fail;
        } else {
            num_empty = 0;
        }
        if (ds->discard) {
            int samples_discard = ds->discard;
            if (samples_discard > ssrc->filled)
                samples_discard = ssrc->filled;
            sbuf_consume(ssrc, samples_discard);
            ds->discard -= samples_discard;
        } else {
            int samples_copy = sbuf_get_copy_max(sdst, ssrc);
            sbuf_copy_segments(sdst, ssrc, samples_copy);
            sbuf_consume(ssrc, samples_copy);
            ds->samples_left -= samples_copy;
        }
    }
    return;

decode_fail:
    sbuf_silence_rest(sdst);
}

void decode_vgmstream(sbuf_t* sdst, VGMSTREAM* vgmstream, int samples_to_do) {
    int ch;
    int16_t* buffer = (int16_t*)sdst->buf + sdst->filled * vgmstream->channels;
    bool is_decode_new = false;

    switch (vgmstream->coding_type) {
        case coding_SILENCE:
            sbuf_silence_rest(sdst);
            return;

        case coding_PCM8_U:
            for (ch = 0; ch < vgmstream->channels; ch++) {
                decode_pcm8_unsigned(&vgmstream->ch[ch], buffer + ch,
                    vgmstream->channels, vgmstream->samples_into_block, samples_to_do);
            }
            break;

        case coding_PCM16LE:
            for (ch = 0; ch < vgmstream->channels; ch++) {
                decode_pcm16le(&vgmstream->ch[ch], buffer + ch,
                    vgmstream->channels, vgmstream->samples_into_block, samples_to_do);
            }
            break;

        case coding_PCM16BE:
            for (ch = 0; ch < vgmstream->channels; ch++) {
                decode_pcm16be(&vgmstream->ch[ch], buffer + ch,
                    vgmstream->channels, vgmstream->samples_into_block, samples_to_do);
            }
            break;

        case coding_NGC_DSP:
            for (ch = 0; ch < vgmstream->channels; ch++) {
                decode_ngc_dsp(&vgmstream->ch[ch], buffer + ch,
                    vgmstream->channels, vgmstream->samples_into_block, samples_to_do);
            }
            break;

        case coding_NGC_DSP_subint:
            for (ch = 0; ch < vgmstream->channels; ch++) {
                decode_ngc_dsp_subint(&vgmstream->ch[ch], buffer + ch,
                    vgmstream->channels, vgmstream->samples_into_block, samples_to_do, ch,
                    vgmstream->interleave_block_size);
            }
            break;

        case coding_XBOX_IMA: {
            int is_stereo = (vgmstream->channels > 1);
            for (ch = 0; ch < vgmstream->channels; ch++) {
                decode_xbox_ima(&vgmstream->ch[ch], buffer + ch,
                    vgmstream->channels, vgmstream->samples_into_block, samples_to_do, ch, is_stereo);
            }
            break;
        }

        case coding_FSB_IMA:
            for (ch = 0; ch < vgmstream->channels; ch++) {
                decode_fsb_ima(vgmstream, &vgmstream->ch[ch], buffer + ch,
                    vgmstream->channels, vgmstream->samples_into_block, samples_to_do, ch);
            }
            break;

        case coding_PSX:
            for (ch = 0; ch < vgmstream->channels; ch++) {
                decode_psx(&vgmstream->ch[ch], buffer + ch,
                    vgmstream->channels, vgmstream->samples_into_block, samples_to_do,
                    0, vgmstream->codec_config);
            }
            break;

        case coding_HEVAG:
            for (ch = 0; ch < vgmstream->channels; ch++) {
                decode_hevag(&vgmstream->ch[ch], buffer + ch,
                    vgmstream->channels, vgmstream->samples_into_block, samples_to_do);
            }
            break;

        case coding_FADPCM:
            for (ch = 0; ch < vgmstream->channels; ch++) {
                decode_fadpcm(&vgmstream->ch[ch], buffer + ch,
                    vgmstream->channels, vgmstream->samples_into_block, samples_to_do);
            }
            break;

        default:
            is_decode_new = true;
            break;
    }

    if (is_decode_new) {
        sbuf_t stmp = *sdst;
        stmp.samples = stmp.filled + samples_to_do;
        decode_frames(&stmp, vgmstream, samples_to_do);
        stmp.samples = sdst->samples;
        *sdst = stmp;
    } else {
        sdst->filled += samples_to_do;
    }
}

int decode_get_samples_to_do(int samples_this_block, int samples_per_frame, VGMSTREAM* vgmstream) {
    int samples_left_this_block = samples_this_block - vgmstream->samples_into_block;
    int samples_to_do = samples_left_this_block;

    if (vgmstream->loop_flag) {
        int samples_after_decode = vgmstream->current_sample + samples_left_this_block;
        if (samples_after_decode > vgmstream->loop_end_sample)
            samples_to_do = vgmstream->loop_end_sample - vgmstream->current_sample;
        if (samples_after_decode > vgmstream->loop_start_sample && !vgmstream->hit_loop)
            samples_to_do = vgmstream->loop_start_sample - vgmstream->current_sample;
    }

    if (samples_per_frame > 1 && (vgmstream->samples_into_block % samples_per_frame) + samples_to_do > samples_per_frame)
        samples_to_do = samples_per_frame - (vgmstream->samples_into_block % samples_per_frame);

    return samples_to_do;
}

bool decode_do_loop(VGMSTREAM* vgmstream) {
    if (vgmstream->current_sample == vgmstream->loop_end_sample) {
        vgmstream->loop_count++;
        if (vgmstream->loop_target && vgmstream->loop_target == vgmstream->loop_count) {
            vgmstream->loop_flag = false;
            return false;
        }
        if (vgmstream->coding_type == coding_PSX) {
            for (int ch = 0; ch < vgmstream->channels; ch++) {
                vgmstream->loop_ch[ch].adpcm_history1_16 = vgmstream->ch[ch].adpcm_history1_16;
                vgmstream->loop_ch[ch].adpcm_history2_16 = vgmstream->ch[ch].adpcm_history2_16;
                vgmstream->loop_ch[ch].adpcm_history1_32 = vgmstream->ch[ch].adpcm_history1_32;
                vgmstream->loop_ch[ch].adpcm_history2_32 = vgmstream->ch[ch].adpcm_history2_32;
            }
        }
        decode_loop(vgmstream);
        memcpy(vgmstream->ch, vgmstream->loop_ch, sizeof(VGMSTREAMCHANNEL) * vgmstream->channels);
        vgmstream->current_sample = vgmstream->loop_current_sample;
        vgmstream->samples_into_block = vgmstream->loop_samples_into_block;
        vgmstream->current_block_size = vgmstream->loop_block_size;
        vgmstream->current_block_samples = vgmstream->loop_block_samples;
        vgmstream->current_block_offset = vgmstream->loop_block_offset;
        vgmstream->next_block_offset = vgmstream->loop_next_block_offset;
        vgmstream->full_block_size = vgmstream->loop_full_block_size;
        return true;
    }

    if (!vgmstream->hit_loop && vgmstream->current_sample == vgmstream->loop_start_sample) {
        memcpy(vgmstream->loop_ch, vgmstream->ch, sizeof(VGMSTREAMCHANNEL) * vgmstream->channels);
        vgmstream->loop_current_sample = vgmstream->current_sample;
        vgmstream->loop_samples_into_block = vgmstream->samples_into_block;
        vgmstream->loop_block_size = vgmstream->current_block_size;
        vgmstream->loop_block_samples = vgmstream->current_block_samples;
        vgmstream->loop_block_offset = vgmstream->current_block_offset;
        vgmstream->loop_next_block_offset = vgmstream->next_block_offset;
        vgmstream->loop_full_block_size = vgmstream->full_block_size;
        vgmstream->hit_loop = true;
        return false;
    }

    return false;
}
