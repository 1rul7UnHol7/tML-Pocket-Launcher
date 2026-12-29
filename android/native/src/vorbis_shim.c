#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>

#define TML_HIDDEN __attribute__((visibility("hidden")))

typedef size_t (*tml_vf_read_fn)(uintptr_t userdata, void *dst, size_t max_bytes);
typedef int32_t (*tml_vf_seek_fn)(uintptr_t userdata, int64_t offset, int32_t whence);
typedef int64_t (*tml_vf_tell_fn)(uintptr_t userdata);

#if defined(TML_HAS_VORBISFILE) && TML_HAS_VORBISFILE

#define OV_EXCLUDE_STATIC_CALLBACKS
#include <stdio.h>
#include <vorbis/vorbisfile.h>

typedef struct TmlVfHandle {
    OggVorbis_File vf;
    uintptr_t userdata;
    tml_vf_read_fn read_fn;
    tml_vf_seek_fn seek_fn;
    tml_vf_tell_fn tell_fn;
} TmlVfHandle;

static size_t tml_ov_read_cb(void *ptr, size_t size, size_t nmemb, void *datasource) {
    TmlVfHandle *h = (TmlVfHandle *)datasource;
    if (!h || !h->read_fn || !ptr || size == 0 || nmemb == 0) {
        return 0;
    }
    if (nmemb > SIZE_MAX / size) {
        return 0;
    }
    size_t total = size * nmemb;
    size_t got = h->read_fn(h->userdata, ptr, total);
    return got / size;
}

static int tml_ov_seek_cb(void *datasource, ogg_int64_t offset, int whence) {
    TmlVfHandle *h = (TmlVfHandle *)datasource;
    if (!h || !h->seek_fn) {
        return -1;
    }
    int32_t origin = 0;
    if (whence == SEEK_CUR) {
        origin = 1;
    } else if (whence == SEEK_END) {
        origin = 2;
    } else if (whence != SEEK_SET) {
        return -1;
    }
    return (int)h->seek_fn(h->userdata, (int64_t)offset, origin);
}

static long tml_ov_tell_cb(void *datasource) {
    TmlVfHandle *h = (TmlVfHandle *)datasource;
    if (!h || !h->tell_fn) {
        return -1L;
    }
    return (long)h->tell_fn(h->userdata);
}

TML_HIDDEN int32_t tml_vf_is_available(void) {
    return 1;
}

TML_HIDDEN void *tml_vf_open(
    uintptr_t userdata,
    tml_vf_read_fn read_cb,
    tml_vf_seek_fn seek_cb,
    tml_vf_tell_fn tell_cb,
    int32_t *out_sample_rate,
    int32_t *out_channels
) {
    if (!read_cb || !seek_cb || !tell_cb || !out_sample_rate || !out_channels) {
        return NULL;
    }
    TmlVfHandle *h = (TmlVfHandle *)calloc(1, sizeof(TmlVfHandle));
    if (!h) {
        return NULL;
    }
    h->userdata = userdata;
    h->read_fn = read_cb;
    h->seek_fn = seek_cb;
    h->tell_fn = tell_cb;

    ov_callbacks cbs;
    cbs.read_func = tml_ov_read_cb;
    cbs.seek_func = tml_ov_seek_cb;
    cbs.close_func = NULL; /* Stream lifetime is owned by managed OGGAudioTrack. */
    cbs.tell_func = tml_ov_tell_cb;

    if (ov_open_callbacks(h, &h->vf, NULL, 0, cbs) != 0) {
        free(h);
        return NULL;
    }

    vorbis_info *vi = ov_info(&h->vf, -1);
    if (!vi || vi->rate <= 0 || vi->channels <= 0) {
        ov_clear(&h->vf);
        free(h);
        return NULL;
    }

    *out_sample_rate = (int32_t)vi->rate;
    *out_channels = (int32_t)vi->channels;
    return h;
}

TML_HIDDEN int32_t tml_vf_comment_count(void *vf_handle) {
    TmlVfHandle *h = (TmlVfHandle *)vf_handle;
    if (!h) {
        return 0;
    }
    vorbis_comment *vc = ov_comment(&h->vf, -1);
    return (vc && vc->comments > 0) ? (int32_t)vc->comments : 0;
}

TML_HIDDEN const uint8_t *tml_vf_comment_at(void *vf_handle, int32_t index, int32_t *out_len) {
    TmlVfHandle *h = (TmlVfHandle *)vf_handle;
    if (!h || !out_len || index < 0) {
        return NULL;
    }
    vorbis_comment *vc = ov_comment(&h->vf, -1);
    if (!vc || index >= vc->comments || !vc->user_comments || !vc->comment_lengths) {
        return NULL;
    }
    *out_len = (int32_t)vc->comment_lengths[index];
    return (const uint8_t *)vc->user_comments[index];
}

TML_HIDDEN int32_t tml_vf_read_pcm16(void *vf_handle, uint8_t *dst, int32_t max_bytes) {
    TmlVfHandle *h = (TmlVfHandle *)vf_handle;
    if (!h || !dst || max_bytes <= 0) {
        return -1;
    }
    int bitstream = 0;
    long n = ov_read(&h->vf, (char *)dst, (int)max_bytes, 0 /* LE */, 2 /* 16-bit */, 1 /* signed */, &bitstream);
    return (int32_t)n;
}

TML_HIDDEN int64_t tml_vf_pcm_tell(void *vf_handle) {
    TmlVfHandle *h = (TmlVfHandle *)vf_handle;
    if (!h) {
        return -1;
    }
    return (int64_t)ov_pcm_tell(&h->vf);
}

TML_HIDDEN int32_t tml_vf_pcm_seek(void *vf_handle, int64_t sample_pos) {
    TmlVfHandle *h = (TmlVfHandle *)vf_handle;
    if (!h || sample_pos < 0) {
        return -1;
    }
    int rc = ov_pcm_seek(&h->vf, (ogg_int64_t)sample_pos);
    if (rc != 0 && sample_pos == 0) {
        rc = ov_raw_seek(&h->vf, 0);
    }
    return (int32_t)rc;
}

TML_HIDDEN void tml_vf_close(void *vf_handle) {
    TmlVfHandle *h = (TmlVfHandle *)vf_handle;
    if (h) {
        ov_clear(&h->vf);
        free(h);
    }
}

#else

TML_HIDDEN int32_t tml_vf_is_available(void) { return 0; }
TML_HIDDEN void *tml_vf_open(uintptr_t u, tml_vf_read_fn r, tml_vf_seek_fn s, tml_vf_tell_fn t, int32_t *sr, int32_t *ch) {
    (void)u; (void)r; (void)s; (void)t; (void)sr; (void)ch;
    return NULL;
}
TML_HIDDEN int32_t tml_vf_comment_count(void *vf) { (void)vf; return 0; }
TML_HIDDEN const uint8_t *tml_vf_comment_at(void *vf, int32_t i, int32_t *l) { (void)vf; (void)i; (void)l; return NULL; }
TML_HIDDEN int32_t tml_vf_read_pcm16(void *vf, uint8_t *d, int32_t n) { (void)vf; (void)d; (void)n; return -1; }
TML_HIDDEN int64_t tml_vf_pcm_tell(void *vf) { (void)vf; return -1; }
TML_HIDDEN int32_t tml_vf_pcm_seek(void *vf, int64_t p) { (void)vf; (void)p; return -1; }
TML_HIDDEN void tml_vf_close(void *vf) { (void)vf; }

#endif
