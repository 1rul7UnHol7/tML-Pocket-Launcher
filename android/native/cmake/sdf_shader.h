#pragma once

/* Private bridge between the Android copies of MojoShader's effect reader and GL backend. */
MOJOSHADER_glShader *tml_glRetrySdfShader(const MOJOSHADER_effectTechnique *tech, unsigned int pass,
    const unsigned char *buf, unsigned int len, const MOJOSHADER_swizzle *swiz, unsigned int swizcount,
    const MOJOSHADER_samplerMap *smap, unsigned int smapcount);
