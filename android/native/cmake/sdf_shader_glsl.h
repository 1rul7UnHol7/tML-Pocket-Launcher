#pragma once

#include <SDL3/SDL_log.h>

/* ImproveGame loads the entire technique on the first UI draw. A rejected
 * polygon shader, for example, also prevents the close button from loading. */
static int tml_isSdfGraphics(const MOJOSHADER_effectTechnique *tech)
{
    int cross = 0, polygon = 0, curve = 0;
    for (unsigned int i = 0; i < tech->pass_count; ++i)
    {
        const char *name = tech->passes[i].name;
        if (!name) continue;
        cross |= strcmp(name, "HasBorderCross") == 0;
        polygon |= strcmp(name, "NoBorderPolygon") == 0;
        curve |= strcmp(name, "BarChainedQuadraticBezier") == 0;
    }
    return cross && polygon && curve;
}

/* The original D3D9 programs expand indexed reads into hundreds of selects.
 * ES 3 can index the packed uniform array directly. Approximate a quadratic
 * with eight edges, using the same winding and distance test as a polygon. */
static const char tml_sdfPath[] =
    "void edge(vec2 p, vec2 a, vec2 b, inout float d, inout bool inside) {\n"
    "    vec2 v = b-a, q = p-a;\n"
    "    float t = clamp(dot(q,v)/max(dot(v,v), 1e-8), 0.0, 1.0);\n"
    "    d = min(d, length(q-v*t));\n"
    "    if ((a.y>p.y) != (b.y>p.y) && q.x < v.x*q.y/v.y) inside = !inside;\n"
    "}\n"
    "float shape(vec2 p) {\n"
    "    float d = 1e6;\n"
    "    bool inside = false;\n"
    "    vec2 a = ps_uniforms_vec4[0].xy;\n"
    "#ifdef uVectors\n"
    "    int n = clamp(int(uCurrentPointCount.x), 1, 24);\n"
    "    for (int i=1; i<n; ++i) {\n"
    "        vec2 b = ps_uniforms_vec4[i].xy;\n"
    "        edge(p,a,b,d,inside); a=b;\n"
    "    }\n"
    "#else\n"
    "    int n = clamp(int(uCurrentPointCount.x), 1, 9);\n"
    "    for (int i=2; i<n; i+=2) {\n"
    "        vec2 start = a, ctrl = ps_uniforms_vec4[i-1].xy, endPt = ps_uniforms_vec4[i].xy;\n"
    "        for (int j=1; j<=8; ++j) {\n"
    "            float t = float(j)*0.125;\n"
    "            vec2 b = mix(mix(start,ctrl,t),mix(ctrl,endPt,t),t);\n"
    "            edge(p,a,b,d,inside); a=b;\n"
    "        }\n"
    "    }\n"
    "#endif\n"
    "    edge(p,a,ps_uniforms_vec4[0].xy,d,inside);\n"
    "    return inside ? -d : d;\n"
    "}\n";

static const char tml_sdfPaint[] =
    "void main() {\n"
    "    float d = shape(ps_v0.xy);\n"
    "    vec2 aa = uTransition.xy;\n"
    "#ifdef uBackgroundColor\n"
    "    vec4 color = uBackgroundColor;\n"
    "#ifdef uBorderColor\n"
    "    color = mix(color,uBorderColor,smoothstep(aa.x,aa.y,d+uBorder.x));\n"
    "#endif\n"
    "#else\n"
    "    vec4 color = texture(ps_s0,vec2(uTime.x + d*uValueScaler.x,0.0));\n"
    "#endif\n"
    "    ps_oC0 = color * (1.0-smoothstep(aa.x,aa.y,d));\n"
    "}\n";

static const char *tml_sdfShape(const char *shape)
{
    if (!strcmp(shape, "Polygon") || !strcmp(shape, "ChainedQuadraticBezier"))
        return tml_sdfPath;
    if (!strcmp(shape, "Cross"))
        return "float shape(vec2 p) { vec2 q=abs(p-uSizeOver2.xy);"
               " return length(q-0.5*min(q.x+q.y,uRound.y))-uRound.x+uInnerShrinkage.x; }\n";
    if (!strcmp(shape, "Round"))
        return "float shape(vec2 p) { return length(p-uSizeOver2.xy)-uSizeOver2.x+uInnerShrinkage.x; }\n";
    /* Use a simple silhouette for other rejected decorations. */
    return "float shape(vec2 p) {\n"
           "#ifdef uSizeOver2\n"
           "    vec2 q = abs(p-uSizeOver2.xy)-uSizeOver2.xy;\n"
           "    return max(q.x,q.y);\n"
           "#else\n"
           "    return -1.0;\n"
           "#endif\n"
           "}\n";
}

static int tml_buildSdfShader(MOJOSHADER_parseData *pd, const char *pass)
{
    /* Keep MojoShader's declarations, bindings and metadata. Store the actual
     * replacement source in the parse data so GL binary cache keys stay valid. */
    const char *mainfn = strstr(pd->output, "void main()");
    if (!mainfn || mainfn - pd->output > 16384) return 0;
    const int prefix = (int) (mainfn - pd->output);
    const char *body, *paint = "";
    char aliases[768] = { 0 };
    if (pd->shader_type == MOJOSHADER_TYPE_VERTEX)
    {
        body = "void main() {\n"
               "    vec4 p = vec4(vs_v0.xy,0.0,1.0);\n"
               "    gl_Position = vec4(dot(p,vs_c0),dot(p,vs_c1)*vpFlip,dot(p,vs_c2),dot(p,vs_c3));\n"
               "    gl_Position.z = 2.0*gl_Position.z-gl_Position.w;\n"
               "    vs_oT0 = vec4(vs_v1.xy,0.0,1.0);\n"
               "}\n";
    }
    else if (pd->shader_type == MOJOSHADER_TYPE_PIXEL)
    {
        const char *shape;
        if (!strncmp(pass, "HasBorder", 9)) shape = pass + 9;
        else if (!strncmp(pass, "NoBorder", 8)) shape = pass + 8;
        else if (!strncmp(pass, "Bar", 3)) shape = pass + 3;
        else return 0;
        body = tml_sdfShape(shape);
        paint = tml_sdfPaint;
        int used = 0;
        static const char *const names[] = {
            "uSizeOver2", "uTransition", "uBorder", "uBorderColor", "uBackgroundColor",
            "uRound", "uInnerShrinkage", "uCurrentPointCount", "uVectors", "uBVectors",
            "uTime", "uValueScaler"
        };
        for (int i = 0; i < pd->symbol_count; ++i)
        {
            const MOJOSHADER_symbol *sym = &pd->symbols[i];
            if (sym->register_set != MOJOSHADER_SYMREGSET_FLOAT4 || !sym->name) continue;
            for (unsigned int j = 0; j < sizeof(names)/sizeof(names[0]); ++j)
            {
                if (strcmp(names[j], sym->name)) continue;
                if ((!strcmp(sym->name, "uVectors") && (sym->register_index || sym->register_count != 24)) ||
                    (!strcmp(sym->name, "uBVectors") && (sym->register_index || sym->register_count != 9)))
                    return 0;
                int n = snprintf(aliases + used, sizeof(aliases) - used, "#define %s ps_c%u\n",
                                 names[j], sym->register_index);
                if (n < 0 || n >= (int) sizeof(aliases) - used) return 0;
                used += n;
                break;
            }
        }
    }
    else return 0;

    const size_t len = prefix + strlen(aliases) + strlen(body) + strlen(paint);
    char *src = (char *) Malloc(len + 1);
    if (!src) return 0;
    memcpy(src, pd->output, prefix);
    snprintf(src + prefix, len + 1 - prefix, "%s%s%s", aliases, body, paint);
    Free((void *) pd->output);
    pd->output = src;
    pd->output_len = (int) len;
    return 1;
}
