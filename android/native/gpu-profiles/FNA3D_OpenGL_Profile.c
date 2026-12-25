#include "FNA3D_GPUProfile.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int ascii_tolower_gl(int c)
{
	if (c >= 'A' && c <= 'Z')
	{
		return c - 'A' + 'a';
	}
	return c;
}

static int str_eq_ci(const char *a, const char *b)
{
	if (a == NULL || b == NULL)
	{
		return 0;
	}
	while (*a != '\0' && *b != '\0')
	{
		if (ascii_tolower_gl((unsigned char) *a) != ascii_tolower_gl((unsigned char) *b))
		{
			return 0;
		}
		a += 1;
		b += 1;
	}
	return (*a == '\0' && *b == '\0');
}

static const char *get_env(FNA3D_ProfileEnvFn envFn, void *userdata, const char *name)
{
	if (envFn == NULL || name == NULL)
	{
		return NULL;
	}
	return envFn(name, userdata);
}

/* Returns -1 if unset/invalid, 0 if falsey, 1 if truthy. */
static int parse_env_tribool(const char *val)
{
	if (val == NULL || val[0] == '\0' || str_eq_ci(val, "auto"))
	{
		return -1;
	}
	if (strcmp(val, "0") == 0 || str_eq_ci(val, "false") || str_eq_ci(val, "off") || str_eq_ci(val, "no"))
	{
		return 0;
	}
	if (strcmp(val, "1") == 0 || str_eq_ci(val, "true") || str_eq_ci(val, "on") || str_eq_ci(val, "yes"))
	{
		return 1;
	}
	return -1;
}

typedef enum GLPresetKind
{
	GL_PRESET_GENERIC = 0,
	GL_PRESET_ADRENO = 1,
	GL_PRESET_MALI = 2,
	GL_PRESET_POWERVR = 3,
	GL_PRESET_XCLIPSE = 4,
	GL_PRESET_MALEOON = 5,
	GL_PRESET_TRANSLATION = 6
} GLPresetKind;

static void apply_gl_preset(GLPresetKind kind, uint8_t isES3, FNA3D_OpenGLProfile *p)
{
	/* Safe baseline defaults */
	p->profileName = "generic";
	p->bufferUploadMode = FNA3D_GL_UPLOAD_MAP_ORPHAN;
	p->allowMapBufferRange = 1;
	p->allowStreamDiscard = 0;
	p->ringBufferSlots = 0;
	p->allowTextureStorage = isES3 ? 1 : 0;
	p->allowSamplerObjects = isES3 ? 1 : 0;
	p->allowDiscardTargets = isES3 ? 1 : 0;
	p->allowDiscardDepth = isES3 ? 1 : 0;

	switch (kind)
	{
		case GL_PRESET_TRANSLATION:
			/* Vulkan-translated or wrapped GL (system ANGLE, ANGLE plugin, Zink, GL4ES, MobileGL/Glues):
			 * avoid glMapBufferRange(UNSYNCHRONIZED/INVALIDATE_BUFFER) hazards & stalls. */
			p->profileName = "translation";
			p->bufferUploadMode = FNA3D_GL_UPLOAD_SUBDATA_ORPHAN;
			p->allowMapBufferRange = 0;
			p->allowStreamDiscard = 0;
			p->allowDiscardTargets = 0;
			p->allowDiscardDepth = 0;
			break;

		case GL_PRESET_ADRENO:
			/* Proven Adreno ES3 path: pack small DISCARD writes into +64 KiB stream lane. */
			p->profileName = "adreno";
			p->bufferUploadMode = isES3 ? FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP : FNA3D_GL_UPLOAD_MAP_ORPHAN;
			p->allowMapBufferRange = 1;
			p->allowStreamDiscard = isES3 ? 1 : 0;
			break;

		case GL_PRESET_MALI:
			/* Keep proven MapOrphan default until Dimensity/Mali A/B benchmarks confirm
			 * whether SubDataOrphan / BufferDataStream / RingSubData wins across generations. */
			p->profileName = "mali";
			p->bufferUploadMode = FNA3D_GL_UPLOAD_MAP_ORPHAN;
			p->allowMapBufferRange = 1;
			p->allowStreamDiscard = 0;
			break;

		case GL_PRESET_POWERVR:
			/* PowerVR TBDR drivers frequently stall on glMapBufferRange invalidation flags. */
			p->profileName = "powervr";
			p->bufferUploadMode = FNA3D_GL_UPLOAD_SUBDATA_ORPHAN;
			p->allowMapBufferRange = 0;
			p->allowStreamDiscard = 0;
			break;

		case GL_PRESET_XCLIPSE:
			/* Native Xclipse GLES (wrapped Samsung ANGLE hits GL_PRESET_TRANSLATION above). */
			p->profileName = "xclipse";
			p->bufferUploadMode = FNA3D_GL_UPLOAD_MAP_ORPHAN;
			p->allowMapBufferRange = 1;
			p->allowStreamDiscard = 0;
			break;

		case GL_PRESET_MALEOON:
			p->profileName = "maleoon";
			p->bufferUploadMode = FNA3D_GL_UPLOAD_MAP_ORPHAN;
			p->allowMapBufferRange = 1;
			p->allowStreamDiscard = 0;
			break;

		case GL_PRESET_GENERIC:
		default:
			break;
	}
}

static GLPresetKind select_auto_gl_preset(const FNA3D_GLGPUInfo *info)
{
	if (info == NULL)
	{
		return GL_PRESET_GENERIC;
	}
	/* Translation/wrapper layers ALWAYS take priority over underlying GPU vendor. */
	if (info->translationLayer != FNA3D_GL_LAYER_NONE)
	{
		return GL_PRESET_TRANSLATION;
	}
	switch (info->vendor)
	{
		case FNA3D_GPU_VENDOR_QUALCOMM: return GL_PRESET_ADRENO;
		case FNA3D_GPU_VENDOR_ARM: return GL_PRESET_MALI;
		case FNA3D_GPU_VENDOR_POWERVR: return GL_PRESET_POWERVR;
		case FNA3D_GPU_VENDOR_SAMSUNG_AMD: return GL_PRESET_XCLIPSE;
		case FNA3D_GPU_VENDOR_HUAWEI: return GL_PRESET_MALEOON;
		case FNA3D_GPU_VENDOR_SOFTWARE: return GL_PRESET_TRANSLATION;
		default: return GL_PRESET_GENERIC;
	}
}

static int parse_profile_override(const char *str, GLPresetKind *outKind)
{
	if (str == NULL || str[0] == '\0' || str_eq_ci(str, "auto"))
	{
		return 0;
	}
	if (str_eq_ci(str, "adreno") || str_eq_ci(str, "qualcomm"))
	{
		*outKind = GL_PRESET_ADRENO;
		return 1;
	}
	if (str_eq_ci(str, "mali") || str_eq_ci(str, "arm") || str_eq_ci(str, "immortalis") || str_eq_ci(str, "dimensity"))
	{
		*outKind = GL_PRESET_MALI;
		return 1;
	}
	if (str_eq_ci(str, "powervr") || str_eq_ci(str, "img"))
	{
		*outKind = GL_PRESET_POWERVR;
		return 1;
	}
	if (str_eq_ci(str, "xclipse") || str_eq_ci(str, "samsung"))
	{
		*outKind = GL_PRESET_XCLIPSE;
		return 1;
	}
	if (str_eq_ci(str, "maleoon") || str_eq_ci(str, "huawei"))
	{
		*outKind = GL_PRESET_MALEOON;
		return 1;
	}
	if (str_eq_ci(str, "translation") || str_eq_ci(str, "angle") || str_eq_ci(str, "safe"))
	{
		*outKind = GL_PRESET_TRANSLATION;
		return 1;
	}
	if (str_eq_ci(str, "generic"))
	{
		*outKind = GL_PRESET_GENERIC;
		return 1;
	}
	return 0;
}

static int parse_upload_mode_override(const char *str, FNA3D_GLBufferUploadMode *outMode)
{
	if (str == NULL || str[0] == '\0' || str_eq_ci(str, "auto"))
	{
		return 0;
	}
	if (str_eq_ci(str, "map_orphan") || str_eq_ci(str, "map"))
	{
		*outMode = FNA3D_GL_UPLOAD_MAP_ORPHAN;
		return 1;
	}
	if (str_eq_ci(str, "stream_discard") || str_eq_ci(str, "stream_discard_map"))
	{
		*outMode = FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP;
		return 1;
	}
	if (str_eq_ci(str, "subdata_orphan") || str_eq_ci(str, "subdata"))
	{
		*outMode = FNA3D_GL_UPLOAD_SUBDATA_ORPHAN;
		return 1;
	}
	if (str_eq_ci(str, "buffer_data") || str_eq_ci(str, "buffer_data_stream"))
	{
		*outMode = FNA3D_GL_UPLOAD_BUFFER_DATA_STREAM;
		return 1;
	}
	if (str_eq_ci(str, "ring_subdata") || str_eq_ci(str, "ring"))
	{
		*outMode = FNA3D_GL_UPLOAD_RING_SUBDATA;
		return 1;
	}
	return 0;
}

static void sync_upload_flags(FNA3D_OpenGLProfile *p, uint8_t isES3, uint8_t hasMapExt)
{
	if (!hasMapExt &&
		(p->bufferUploadMode == FNA3D_GL_UPLOAD_MAP_ORPHAN ||
		 p->bufferUploadMode == FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP))
	{
		p->bufferUploadMode = FNA3D_GL_UPLOAD_SUBDATA_ORPHAN;
	}
	if (!isES3 && p->bufferUploadMode == FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP)
	{
		p->bufferUploadMode = hasMapExt ? FNA3D_GL_UPLOAD_MAP_ORPHAN : FNA3D_GL_UPLOAD_SUBDATA_ORPHAN;
	}

	switch (p->bufferUploadMode)
	{
		case FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP:
			p->allowMapBufferRange = 1;
			p->allowStreamDiscard = 1;
			p->ringBufferSlots = 0;
			break;
		case FNA3D_GL_UPLOAD_MAP_ORPHAN:
			p->allowMapBufferRange = 1;
			p->allowStreamDiscard = 0;
			p->ringBufferSlots = 0;
			break;
		case FNA3D_GL_UPLOAD_RING_SUBDATA:
			p->allowMapBufferRange = 0;
			p->allowStreamDiscard = 0;
			if (p->ringBufferSlots < 2 || p->ringBufferSlots > FNA3D_GL_BUFFER_RING_MAX)
			{
				p->ringBufferSlots = 3;
			}
			break;
		case FNA3D_GL_UPLOAD_BUFFER_DATA_STREAM:
		case FNA3D_GL_UPLOAD_SUBDATA_ORPHAN:
		default:
			p->allowMapBufferRange = 0;
			p->allowStreamDiscard = 0;
			p->ringBufferSlots = 0;
			break;
	}
}

void FNA3D_OpenGLProfile_Resolve(
	const FNA3D_GLGPUInfo *info,
	uint8_t hasMapBufferRangeExt,
	uint8_t hasTextureStorageExt,
	uint8_t hasSamplerObjectsExt,
	uint8_t hasInvalidateExt,
	FNA3D_ProfileEnvFn envFn,
	void *envUserdata,
	FNA3D_OpenGLProfile *outProfile
) {
	uint8_t isES3;
	GLPresetKind preset;
	FNA3D_GLBufferUploadMode overrideMode;
	int killMap, killTexStore, killSamplers, killDiscardTargets, killDiscardDepth;
	int ovStream;
	const char *ringSlotsStr;

	if (outProfile == NULL)
	{
		return;
	}
	memset(outProfile, 0, sizeof(*outProfile));

	isES3 = (info != NULL && info->isES && info->esMajor >= 3) ? 1u : 0u;
	preset = select_auto_gl_preset(info);
	outProfile->source = FNA3D_PROFILE_SOURCE_AUTO;

	if (parse_profile_override(get_env(envFn, envUserdata, "FNA3D_GPU_PROFILE"), &preset))
	{
		outProfile->source = FNA3D_PROFILE_SOURCE_PROFILE_OVERRIDE;
	}

	apply_gl_preset(preset, isES3, outProfile);

	/* Explicit A/B upload overrides (higher priority than auto preset, lower than =0 kill switches). */
	if (parse_upload_mode_override(get_env(envFn, envUserdata, "FNA3D_GL_BUFFER_UPLOAD"), &overrideMode))
	{
		outProfile->bufferUploadMode = overrideMode;
		outProfile->source = FNA3D_PROFILE_SOURCE_ENV_OVERRIDE;
	}

	ovStream = parse_env_tribool(get_env(envFn, envUserdata, "FNA3D_GL_STREAM_DISCARD"));
	if (ovStream == 1 && outProfile->bufferUploadMode == FNA3D_GL_UPLOAD_MAP_ORPHAN)
	{
		outProfile->bufferUploadMode = FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP;
		outProfile->source = FNA3D_PROFILE_SOURCE_ENV_OVERRIDE;
	}
	else if (ovStream == 0 && outProfile->bufferUploadMode == FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP)
	{
		outProfile->bufferUploadMode = FNA3D_GL_UPLOAD_MAP_ORPHAN;
		outProfile->source = FNA3D_PROFILE_SOURCE_ENV_OVERRIDE;
	}

	ringSlotsStr = get_env(envFn, envUserdata, "FNA3D_GL_RING_SLOTS");
	if (ringSlotsStr != NULL && ringSlotsStr[0] != '\0')
	{
		int slots = atoi(ringSlotsStr);
		if (slots >= 2 && slots <= (int) FNA3D_GL_BUFFER_RING_MAX)
		{
			outProfile->ringBufferSlots = (uint8_t) slots;
		}
	}

	/* Existing launcher kill switches (=0 from Compatible Mode / ANGLE plugin) ALWAYS force OFF.
	 * When unset or "1" (launcher fast mode), the GPU profile keeps authority. */
	killMap = parse_env_tribool(get_env(envFn, envUserdata, "FNA3D_OPENGL_USE_MAP_BUFFER_RANGE"));
	if (killMap == 0)
	{
		if (outProfile->bufferUploadMode == FNA3D_GL_UPLOAD_MAP_ORPHAN ||
			outProfile->bufferUploadMode == FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP)
		{
			outProfile->bufferUploadMode = FNA3D_GL_UPLOAD_SUBDATA_ORPHAN;
			outProfile->source = FNA3D_PROFILE_SOURCE_COMPAT_KILLSWITCH;
		}
		else if (outProfile->source == FNA3D_PROFILE_SOURCE_AUTO)
		{
			outProfile->source = FNA3D_PROFILE_SOURCE_COMPAT_KILLSWITCH;
		}
		outProfile->allowMapBufferRange = 0;
		outProfile->allowStreamDiscard = 0;
	}

	killTexStore = parse_env_tribool(get_env(envFn, envUserdata, "TML_GLES_TEXTURE_STORAGE"));
	if (killTexStore == 0)
	{
		outProfile->allowTextureStorage = 0;
	}

	killSamplers = parse_env_tribool(get_env(envFn, envUserdata, "TML_GLES_SAMPLER_OBJECTS"));
	if (killSamplers == 0)
	{
		outProfile->allowSamplerObjects = 0;
	}

	/* TML_GLES_DISCARD_TARGETS defaults OFF unless enabled by launcher (preserves existing contract). */
	killDiscardTargets = parse_env_tribool(get_env(envFn, envUserdata, "TML_GLES_DISCARD_TARGETS"));
	if (killDiscardTargets != 1)
	{
		outProfile->allowDiscardTargets = 0;
	}

	killDiscardDepth = parse_env_tribool(get_env(envFn, envUserdata, "TML_GLES_DISCARD_DEPTH"));
	if (killDiscardDepth == 0)
	{
		outProfile->allowDiscardDepth = 0;
	}

	/* Clamp against actual GL extension support. */
	outProfile->allowTextureStorage &= (isES3 && hasTextureStorageExt) ? 1u : 0u;
	outProfile->allowSamplerObjects &= (isES3 && hasSamplerObjectsExt) ? 1u : 0u;
	outProfile->allowDiscardTargets &= (isES3 && hasInvalidateExt) ? 1u : 0u;
	outProfile->allowDiscardDepth &= (isES3 && hasInvalidateExt) ? 1u : 0u;
	sync_upload_flags(outProfile, isES3, hasMapBufferRangeExt);
}

void FNA3D_OpenGLProfile_FormatLog(
	const FNA3D_GLGPUInfo *info,
	const FNA3D_OpenGLProfile *profile,
	char *outBuf,
	size_t outSize
) {
	if (outBuf == NULL || outSize == 0)
	{
		return;
	}
	snprintf(
		outBuf,
		outSize,
		"FNA3D GLProfile: profile=%s vendor=%s arch=%s layer=%s es=%u.%u upload=%s mapRange=%u streamDiscard=%u ring=%u texStore=%u samplers=%u discardRT=%u discardDepth=%u source=%s",
		profile ? profile->profileName : "unknown",
		info ? FNA3D_GPUVendor_Name(info->vendor) : "Unknown",
		info ? FNA3D_GPUArch_Name(info->arch) : "Generic",
		info ? FNA3D_GLTranslationLayer_Name(info->translationLayer) : "Unknown",
		info ? (unsigned) info->esMajor : 0u,
		info ? (unsigned) info->esMinor : 0u,
		profile ? FNA3D_GLBufferUploadMode_Name(profile->bufferUploadMode) : "Unknown",
		profile ? (unsigned) profile->allowMapBufferRange : 0u,
		profile ? (unsigned) profile->allowStreamDiscard : 0u,
		profile ? (unsigned) profile->ringBufferSlots : 0u,
		profile ? (unsigned) profile->allowTextureStorage : 0u,
		profile ? (unsigned) profile->allowSamplerObjects : 0u,
		profile ? (unsigned) profile->allowDiscardTargets : 0u,
		profile ? (unsigned) profile->allowDiscardDepth : 0u,
		profile ? FNA3D_ProfileSource_Name(profile->source) : "unknown"
	);
}
