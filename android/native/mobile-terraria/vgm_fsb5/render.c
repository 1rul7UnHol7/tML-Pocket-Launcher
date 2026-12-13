#include "vgmstream.h"
#include "layout/layout.h"
#include "base/render.h"
#include "base/decode.h"
#include "base/mixing.h"
#include "base/codec_info.h"

/* Unused layout/codec hooks referenced by upstream vgmstream.c & static fsb5 helpers. */
void block_update(off_t block_offset, VGMSTREAM* vgmstream) {
    (void)block_offset;
    (void)vgmstream;
}
void flush_ea_mt(VGMSTREAM* vgmstream) { (void)vgmstream; }
layered_layout_data* init_layout_layered(int layer_count) { (void)layer_count; return NULL; }
bool setup_layout_layered(layered_layout_data* data) { (void)data; return false; }
void free_layout_layered(layered_layout_data* data) { (void)data; }

void render_free(VGMSTREAM* vgmstream) { (void)vgmstream; }
void render_reset(VGMSTREAM* vgmstream) { (void)vgmstream; }

rc_t render_layout(sbuf_t* sbuf, VGMSTREAM* vgmstream) {
    int sample_count = sbuf->samples - sbuf->filled;
    if (sample_count == 0)
        return RC_RENDER_OK;

    if (vgmstream->current_sample > vgmstream->num_samples) {
        sbuf_silence_rest(sbuf);
        return RC_RENDER_OK;
    }

    rc_t rc;
    switch (vgmstream->layout_type) {
        case layout_none:
            rc = render_layout_flat(sbuf, vgmstream);
            break;
        case layout_interleave:
            rc = render_layout_interleave(sbuf, vgmstream);
            break;
        default:
            rc = RC_LAYOUT_ERROR;
            break;
    }

    if (rc < 0) {
        sbuf_silence_rest(sbuf);
        return RC_RENDER_OK;
    }

    if (vgmstream->current_sample > vgmstream->num_samples) {
        int32_t excess = vgmstream->current_sample - vgmstream->num_samples;
        if (excess > sample_count)
            excess = sample_count;
        int32_t decoded = sample_count - excess;
        sbuf_silence_part(sbuf, decoded, sample_count - decoded);
    }

    return RC_RENDER_OK;
}

static void play_op_trim(VGMSTREAM* vgmstream, sbuf_t* sbuf) {
    if (!vgmstream->config_enabled) return;
    play_state_t* ps = &vgmstream->pstate;
    if (!ps->trim_begin_left || sbuf->samples <= 0) return;

    sbuf_t sbuf_tmp = *sbuf;
    int buf_samples = sbuf->samples;
    while (ps->trim_begin_left) {
        int to_do = ps->trim_begin_left > buf_samples ? buf_samples : ps->trim_begin_left;
        sbuf_tmp.filled = 0;
        sbuf_tmp.samples = to_do;
        int rc = render_layout(&sbuf_tmp, vgmstream);
        if (rc < 0 || rc == RC_RENDER_EOR) break;
        ps->trim_begin_left -= sbuf_tmp.filled;
    }
}

static void play_op_pad_begin(VGMSTREAM* vgmstream, sbuf_t* sbuf) {
    if (!vgmstream->config_enabled) return;
    play_state_t* ps = &vgmstream->pstate;
    if (!ps->pad_begin_left) return;
    int to_do = ps->pad_begin_left > sbuf->samples ? sbuf->samples : ps->pad_begin_left;
    sbuf_silence_part(sbuf, 0, to_do);
    ps->pad_begin_left -= to_do;
    sbuf->filled += to_do;
}

static void play_op_fade(VGMSTREAM* vgmstream, sbuf_t* sbuf) {
    if (!vgmstream->config_enabled) return;
    play_config_t* pc = &vgmstream->config;
    play_state_t* ps = &vgmstream->pstate;
    if (pc->play_forever || !ps->fade_left) return;
    if (ps->play_position + sbuf->filled < ps->fade_start) return;

    int start, fade_pos;
    int32_t to_do = ps->fade_left;
    if (ps->play_position < ps->fade_start) {
        start = sbuf->filled - (ps->play_position + sbuf->filled - ps->fade_start);
        fade_pos = 0;
    } else {
        start = 0;
        fade_pos = ps->play_position - ps->fade_start;
    }
    if (to_do > sbuf->filled - start)
        to_do = sbuf->filled - start;
    sbuf_fadeout(sbuf, start, to_do, fade_pos, ps->fade_duration);
    ps->fade_left -= to_do;
}

static void play_op_pad_end(VGMSTREAM* vgmstream, sbuf_t* sbuf) {
    if (!vgmstream->config_enabled) return;
    play_config_t* pc = &vgmstream->config;
    play_state_t* ps = &vgmstream->pstate;
    if (pc->play_forever) return;
    if (ps->play_position + sbuf->filled < ps->pad_end_start) return;

    int start, to_do;
    if (ps->play_position < ps->pad_end_start) {
        start = ps->pad_end_start - ps->play_position;
        to_do = ps->pad_end_duration;
    } else {
        start = 0;
        to_do = (ps->pad_end_start + ps->pad_end_duration) - ps->play_position;
    }
    if (to_do > sbuf->filled - start)
        to_do = sbuf->filled - start;
    sbuf_silence_part(sbuf, start, to_do);
}

static void play_adjust_totals(VGMSTREAM* vgmstream, sbuf_t* sbuf) {
    if (!vgmstream->config_enabled) return;
    play_state_t* ps = &vgmstream->pstate;
    ps->play_position += sbuf->filled;
    if (vgmstream->config.play_forever || ps->play_position <= ps->play_duration) return;
    int excess = ps->play_position - ps->play_duration;
    if (excess > sbuf->samples) excess = sbuf->samples;
    sbuf->filled = sbuf->samples - excess;
    ps->play_position = ps->play_duration;
}

static rc_t get_result_code(VGMSTREAM* vgmstream) {
    if (!vgmstream->config_enabled)
        return vgmstream->current_sample > vgmstream->num_samples ? RC_RENDER_EOR : RC_RENDER_OK;
    if (vgmstream->config.play_forever)
        return RC_RENDER_OK;
    return vgmstream->pstate.play_position < vgmstream->pstate.play_duration ? RC_RENDER_OK : RC_RENDER_EOR;
}

rc_t render_main(sbuf_t* sbuf, VGMSTREAM* vgmstream) {
    play_op_trim(vgmstream, sbuf);
    play_op_pad_begin(vgmstream, sbuf);
    render_layout(sbuf, vgmstream);
    mix_vgmstream(sbuf, vgmstream);
    play_op_fade(vgmstream, sbuf);
    play_op_pad_end(vgmstream, sbuf);
    play_adjust_totals(vgmstream, sbuf);
    rc_t rc = get_result_code(vgmstream);
    resample_vgmstream(sbuf, vgmstream, rc == RC_RENDER_EOR);
    return rc;
}
