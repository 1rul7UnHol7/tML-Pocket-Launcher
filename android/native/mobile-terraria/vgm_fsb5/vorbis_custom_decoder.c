#include "base/decode_state.h"
#include "base/sbuf.h"
#include "base/codec_info.h"
#include "base/seek_table.h"
#include "coding/coding.h"
#include "coding/vorbis_custom_decoder.h"

#ifdef VGM_USE_VORBIS

#define VORBIS_CALL_SAMPLES 1024
#define VORBIS_DEFAULT_BUFFER_SIZE 0x8000

void free_vorbis_custom(void* priv_data) {
    vorbis_custom_codec_data* data = priv_data;
    if (!data)
        return;

    vorbis_block_clear(&data->vb);
    vorbis_dsp_clear(&data->vd);
    vorbis_comment_clear(&data->vc);
    vorbis_info_clear(&data->vi);

    free(data->buffer);
    free(data->fbuf);
    free(data);
}

vorbis_custom_codec_data* init_vorbis_custom(
    STREAMFILE* sf, off_t start_offset, vorbis_custom_t type, vorbis_custom_config* config) {
    vorbis_custom_codec_data* data = calloc(1, sizeof(vorbis_custom_codec_data));
    if (!data)
        goto fail;

    data->buffer_size = VORBIS_DEFAULT_BUFFER_SIZE;
    data->buffer = calloc(data->buffer_size, sizeof(uint8_t));
    if (!data->buffer)
        goto fail;

    data->type = type;
    memcpy(&data->config, config, sizeof(vorbis_custom_config));

    vorbis_info_init(&data->vi);
    vorbis_comment_init(&data->vc);

    data->op.packet = data->buffer;
    data->op.b_o_s = 1;

    int ok = (data->type == VORBIS_FSB) ? vorbis_custom_setup_init_fsb(sf, start_offset, data) : 0;
    if (!ok)
        goto fail;

    data->op.b_o_s = 0;

    if (vorbis_synthesis_init(&data->vd, &data->vi) != 0)
        goto fail;
    if (vorbis_block_init(&data->vd, &data->vb) != 0)
        goto fail;

    config->channels = data->config.channels;
    config->sample_rate = data->config.sample_rate;
    config->last_granule = data->config.last_granule;
    config->data_start_offset = data->config.data_start_offset;

    if (!data->config.stream_end)
        data->config.stream_end = get_streamfile_size(sf);

    return data;

fail:
    free_vorbis_custom(data);
    return NULL;
}

static bool read_packet(VGMSTREAM* v) {
    VGMSTREAMCHANNEL* stream = &v->ch[0];
    vorbis_custom_codec_data* data = v->codec_data;
    if (stream->offset >= data->config.stream_end)
        return false;
    return (data->type == VORBIS_FSB) ? vorbis_custom_parse_packet_fsb(stream, data) : false;
}

static bool decode_frame(VGMSTREAM* v) {
    decode_state_t* ds = v->decode_state;
    vorbis_custom_codec_data* data = v->codec_data;

    int rc = vorbis_synthesis(&data->vb, &data->op);
    if (rc == OV_ENOTAUDIO) {
        ds->sbuf.filled = 0;
        return true;
    }
    if (rc != 0)
        return false;

    if (vorbis_synthesis_blockin(&data->vd, &data->vb) != 0)
        return false;

    data->op.packetno++;
    return true;
}

static int copy_samples(VGMSTREAM* v) {
    decode_state_t* ds = v->decode_state;
    vorbis_custom_codec_data* data = v->codec_data;

    if (data->fbuf == NULL) {
        data->fbuf = malloc(VORBIS_CALL_SAMPLES * sizeof(float) * v->channels);
        if (!data->fbuf)
            return -1;
    }

    float** pcm = NULL;
    int samples = vorbis_synthesis_pcmout(&data->vd, &pcm);
    if (samples > VORBIS_CALL_SAMPLES)
        samples = VORBIS_CALL_SAMPLES;
    if (samples == 0)
        return 0;

    sbuf_init_flt(&ds->sbuf, data->fbuf, samples, v->channels);
    ds->sbuf.filled = samples;
    sbuf_interleave(&ds->sbuf, pcm);
    vorbis_synthesis_read(&data->vd, samples);

    if (data->current_discard) {
        ds->discard += data->current_discard;
        data->current_discard = 0;
    }
    return samples;
}

static bool decode_frame_vorbis_custom(VGMSTREAM* v) {
    int ret = copy_samples(v);
    if (ret < 0) return false;
    if (ret > 0) return true;
    if (!read_packet(v)) return false;
    return decode_frame(v);
}

static void reset_vorbis_custom(void* priv_data) {
    vorbis_custom_codec_data* data = priv_data;
    if (!data)
        return;
    vorbis_synthesis_restart(&data->vd);
    data->current_discard = 0;
    data->current_packet = 0;
    data->packet_count = 0;
    data->flags = 0;
}

static void seek_vorbis_custom(VGMSTREAM* v, int32_t num_sample) {
    vorbis_custom_codec_data* data = v->codec_data;
    if (!data)
        return;

    seek_entry_t seek = {0};
    int skip_samples = seek_table_get_entry(v, num_sample, &seek);
    if (skip_samples >= 0) {
        bool reset = seek_table_get_reset_decoder(v) || seek.sample == 0;
        if (reset)
            reset_vorbis_custom(data);
        data->current_discard = skip_samples;
        v->ch[0].offset = seek.offset;
        if (v->loop_ch)
            v->loop_ch[0].offset = seek.offset;
    } else {
        reset_vorbis_custom(data);
        data->current_discard = num_sample;
        v->ch[0].offset = seek.offset;
        if (v->loop_ch)
            v->loop_ch[0].offset = v->loop_ch[0].channel_start_offset;
    }
}

static bool seekable_vorbis_custom(VGMSTREAM* v) {
    (void)v;
    return false;
}

const codec_info_t vorbis_custom_decoder = {
    .sample_type = SFMT_FLT,
    .decode_frame = decode_frame_vorbis_custom,
    .free = free_vorbis_custom,
    .reset = reset_vorbis_custom,
    .seek = seek_vorbis_custom,
    .seekable = seekable_vorbis_custom,
};

#endif
