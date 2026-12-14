#include "vgmstream_init.h"

/* FSB5-only metadata parser table for Terraria Mobile audio conversion. */
static init_vgmstream_t init_vgmstream_functions[] = {
    init_vgmstream_fsb5,
};

static const int init_vgmstream_count =
    (int)(sizeof(init_vgmstream_functions) / sizeof(init_vgmstream_functions[0]));

VGMSTREAM* detect_vgmstream_format(STREAMFILE* sf) {
    if (!sf)
        return NULL;

    for (int i = 0; i < init_vgmstream_count; i++) {
        VGMSTREAM* vgmstream = init_vgmstream_functions[i](sf);
        if (!vgmstream)
            continue;
        vgmstream->format_id = i + 1;
        if (!prepare_vgmstream(vgmstream, sf)) {
            close_vgmstream(vgmstream);
            continue;
        }
        return vgmstream;
    }
    return NULL;
}

init_vgmstream_t get_vgmstream_format_init(int format_id) {
    if (format_id <= 0 || format_id > init_vgmstream_count)
        return NULL;
    return init_vgmstream_functions[format_id - 1];
}
