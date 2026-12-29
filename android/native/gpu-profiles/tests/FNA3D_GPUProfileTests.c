#include "FNA3D_GPUProfile.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct FakeEnvPair
{
	const char *key;
	const char *val;
} FakeEnvPair;

typedef struct FakeEnv
{
	const FakeEnvPair *pairs;
	size_t count;
} FakeEnv;

static const char *fake_env_lookup(const char *name, void *userdata)
{
	const FakeEnv *env = (const FakeEnv *) userdata;
	size_t i;
	if (env == NULL || name == NULL)
	{
		return NULL;
	}
	for (i = 0; i < env->count; i += 1)
	{
		if (env->pairs[i].key != NULL && strcmp(env->pairs[i].key, name) == 0)
		{
			return env->pairs[i].val;
		}
	}
	return NULL;
}

static int g_failures = 0;
static int g_checks = 0;

#define CHECK(expr) do { \
	g_checks += 1; \
	if (!(expr)) { \
		fprintf(stderr, "FAIL [%s:%d]: %s\n", __FILE__, __LINE__, #expr); \
		g_failures += 1; \
	} \
} while (0)

#define CHECK_STR(actual, expected) do { \
	g_checks += 1; \
	if ((actual) == NULL || strcmp((actual), (expected)) != 0) { \
		fprintf(stderr, "FAIL [%s:%d]: %s == \"%s\" (expected \"%s\")\n", \
			__FILE__, __LINE__, #actual, (actual) ? (actual) : "(null)", (expected)); \
		g_failures += 1; \
	} \
} while (0)

static void test_opengl_adreno_series(void)
{
	FNA3D_GLGPUInfo info;
	FNA3D_OpenGLProfile prof;
	const FakeEnvPair fastMode[] = {
		{ "FNA3D_OPENGL_USE_MAP_BUFFER_RANGE", "1" },
		{ "TML_GLES_TEXTURE_STORAGE", "1" },
		{ "TML_GLES_SAMPLER_OBJECTS", "1" },
		{ "TML_GLES_DISCARD_TARGETS", "1" },
		{ "TML_GLES_DISCARD_DEPTH", "1" }
	};
	FakeEnv env = { fastMode, sizeof(fastMode) / sizeof(fastMode[0]) };

	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Qualcomm", "Adreno (TM) 740", "OpenGL ES 3.2 V@0676.0", NULL, 1, &info
	);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_QUALCOMM);
	CHECK(info.arch == FNA3D_GPU_ARCH_ADRENO_7XX);
	CHECK(info.adrenoModel == 740);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_NONE);
	CHECK(info.isES == 1 && info.esMajor == 3 && info.esMinor == 2);

	FNA3D_OpenGLProfile_Resolve(&info, 1, 1, 1, 1, fake_env_lookup, &env, &prof);
	CHECK_STR(prof.profileName, "adreno");
	CHECK(prof.source == FNA3D_PROFILE_SOURCE_AUTO);
	CHECK(prof.bufferUploadMode == FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP);
	CHECK(prof.allowMapBufferRange == 1);
	CHECK(prof.allowStreamDiscard == 1);
	CHECK(prof.allowTextureStorage == 1);
	CHECK(prof.allowSamplerObjects == 1);
	CHECK(prof.allowDiscardTargets == 1);
	CHECK(prof.allowDiscardDepth == 1);

	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Qualcomm", "Adreno (TM) 618", "OpenGL ES 3.2 V@0502.0", NULL, 1, &info
	);
	CHECK(info.arch == FNA3D_GPU_ARCH_ADRENO_6XX);
	CHECK(info.adrenoModel == 618);

	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Qualcomm", "Adreno (TM) 830", "OpenGL ES 3.2 V@0800.0", NULL, 1, &info
	);
	CHECK(info.arch == FNA3D_GPU_ARCH_ADRENO_8XX);
	CHECK(info.adrenoModel == 830);
}

static void test_opengl_mali_and_immortalis(void)
{
	FNA3D_GLGPUInfo info;
	FNA3D_OpenGLProfile prof;

	/* Infinix Zero 5G (MediaTek Dimensity Mali-G68 MC4) */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"ARM", "Mali-G68 MC4", "OpenGL ES 3.2 v1.r38p1", NULL, 1, &info
	);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_ARM);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALI_VALHALL);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_NONE);
	FNA3D_OpenGLProfile_Resolve(&info, 1, 1, 1, 1, NULL, NULL, &prof);
	CHECK_STR(prof.profileName, "mali");
	CHECK(prof.bufferUploadMode == FNA3D_GL_UPLOAD_MAP_ORPHAN);
	CHECK(prof.allowMapBufferRange == 1);
	CHECK(prof.allowStreamDiscard == 0);
	CHECK(prof.allowDiscardDepth == 1);

	/* Dimensity 9400 Immortalis-G925 */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"ARM", "Immortalis-G925 MC12", "OpenGL ES 3.2 v1.r49p0", NULL, 1, &info
	);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_ARM);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALI_5TH_GEN);

	/* Immortalis-G715 is Valhall (both prefix and Mali-G715-Immortalis spellings) */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"ARM", "Immortalis-G715 MC11", "OpenGL ES 3.2 v1.r43p0", NULL, 1, &info
	);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALI_VALHALL);

	FNA3D_GPUIdentification_IdentifyOpenGL(
		"ARM", "Mali-G715-Immortalis MC11", "OpenGL ES 3.2 v1.r43p0", NULL, 1, &info
	);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALI_VALHALL);

	FNA3D_GPUIdentification_IdentifyOpenGL(
		"ARM", "Mali-G720-Immortalis MC12", "OpenGL ES 3.2 v1.r49p0", NULL, 1, &info
	);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALI_5TH_GEN);

	FNA3D_GPUIdentification_IdentifyOpenGL(
		"ARM", "Immortalis MC12", "OpenGL ES 3.2 v1.r49p0", NULL, 1, &info
	);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALI_5TH_GEN);

	/* Bifrost & Midgard */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"ARM", "Mali-G52 MC2", "OpenGL ES 3.2 v1.r32p1", NULL, 1, &info
	);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALI_BIFROST);

	FNA3D_GPUIdentification_IdentifyOpenGL(
		"ARM", "Mali-T880", "OpenGL ES 3.2 v1.r22p0", NULL, 1, &info
	);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALI_MIDGARD);
}

static void test_opengl_powervr_xclipse_maleoon(void)
{
	FNA3D_GLGPUInfo info;
	FNA3D_OpenGLProfile prof;
	const FakeEnvPair fastMode[] = {
		{ "FNA3D_OPENGL_USE_MAP_BUFFER_RANGE", "1" }
	};
	FakeEnv env = { fastMode, 1 };

	/* PowerVR Rogue -> safe SubDataOrphan even when launcher fast mode passes =1 */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Imagination Technologies", "PowerVR Rogue GE8320", "OpenGL ES 3.2 build 1.15", NULL, 1, &info
	);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_POWERVR);
	CHECK(info.arch == FNA3D_GPU_ARCH_POWERVR_ROGUE);
	FNA3D_OpenGLProfile_Resolve(&info, 1, 1, 1, 1, fake_env_lookup, &env, &prof);
	CHECK_STR(prof.profileName, "powervr");
	CHECK(prof.bufferUploadMode == FNA3D_GL_UPLOAD_SUBDATA_ORPHAN);
	CHECK(prof.allowMapBufferRange == 0);
	CHECK(prof.allowStreamDiscard == 0);

	/* PowerVR B-Series and D-Series */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Imagination Technologies", "PowerVR B-Series BXM-8-256", "OpenGL ES 3.2", NULL, 1, &info
	);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_POWERVR);
	CHECK(info.arch == FNA3D_GPU_ARCH_POWERVR_B_SERIES);

	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Imagination Technologies", "IMG DXT-48-1536", "OpenGL ES 3.2", NULL, 1, &info
	);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_POWERVR);
	CHECK(info.arch == FNA3D_GPU_ARCH_POWERVR_D_SERIES);

	/* Native Samsung Xclipse */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Samsung Electronics Co., Ltd.", "Samsung Xclipse 940", "OpenGL ES 3.2", NULL, 1, &info
	);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_SAMSUNG_AMD);
	CHECK(info.arch == FNA3D_GPU_ARCH_XCLIPSE_940);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_NONE);
	FNA3D_OpenGLProfile_Resolve(&info, 1, 1, 1, 1, NULL, NULL, &prof);
	CHECK_STR(prof.profileName, "xclipse");
	CHECK(prof.bufferUploadMode == FNA3D_GL_UPLOAD_MAP_ORPHAN);

	/* Huawei Maleoon */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Huawei", "Maleoon 920", "OpenGL ES 3.2", NULL, 1, &info
	);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_HUAWEI);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALEOON_920);
	FNA3D_OpenGLProfile_Resolve(&info, 1, 1, 1, 1, NULL, NULL, &prof);
	CHECK_STR(prof.profileName, "maleoon");
}

static void test_opengl_translation_layer_priority(void)
{
	FNA3D_GLGPUInfo info;
	FNA3D_OpenGLProfile prof;
	const FakeEnvPair fastMode[] = {
		{ "FNA3D_OPENGL_USE_MAP_BUFFER_RANGE", "1" },
		{ "TML_GLES_DISCARD_TARGETS", "1" },
		{ "TML_GLES_DISCARD_DEPTH", "1" }
	};
	FakeEnv env = { fastMode, 3 };

	/* Android 15 system ANGLE wrapping Adreno 740 MUST hit translation safety, not Adreno StreamDiscard! */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Google Inc. (Qualcomm)",
		"ANGLE (Qualcomm, Adreno (TM) 740, OpenGL ES 3.2 Vulkan 1.3)",
		"OpenGL ES 3.2.0 (ANGLE 2.1.22000)",
		NULL,
		1,
		&info
	);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_ANGLE);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_QUALCOMM);
	CHECK(info.arch == FNA3D_GPU_ARCH_ADRENO_7XX);
	FNA3D_OpenGLProfile_Resolve(&info, 1, 1, 1, 1, fake_env_lookup, &env, &prof);
	CHECK_STR(prof.profileName, "translation");
	CHECK(prof.bufferUploadMode == FNA3D_GL_UPLOAD_SUBDATA_ORPHAN);
	CHECK(prof.allowMapBufferRange == 0);
	CHECK(prof.allowStreamDiscard == 0);
	CHECK(prof.allowDiscardTargets == 0);
	CHECK(prof.allowDiscardDepth == 0);

	/* ANGLE wrapping Immortalis-G925: must not get tricked by 'G' in "ANGLE" */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Google Inc. (ARM)",
		"ANGLE (ARM, Immortalis-G925, Vulkan 1.3)",
		"OpenGL ES 3.2.0 (ANGLE)",
		NULL,
		1,
		&info
	);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_ANGLE);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_ARM);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALI_5TH_GEN);

	/* ANGLE wrapping Samsung Xclipse 940 */
	FNA3D_GPUIdentification_IdentifyOpenGL(
		"Samsung Electronics",
		"ANGLE (Samsung Xclipse 940, Vulkan 1.3)",
		"OpenGL ES 3.2.0 (ANGLE)",
		NULL,
		1,
		&info
	);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_ANGLE);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_SAMSUNG_AMD);
	CHECK(info.arch == FNA3D_GPU_ARCH_XCLIPSE_940);
	FNA3D_OpenGLProfile_Resolve(&info, 1, 1, 1, 1, fake_env_lookup, &env, &prof);
	CHECK_STR(prof.profileName, "translation");
	CHECK(prof.allowMapBufferRange == 0);

	/* Zink, GL4ES, MobileGL, MobileGlues, SwiftShader */
	FNA3D_GPUIdentification_IdentifyOpenGL("Mesa", "zink Vulkan 1.3(Adreno (TM) 740)", "4.6 (Core Profile)", NULL, 0, &info);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_ZINK);
	FNA3D_OpenGLProfile_Resolve(&info, 1, 1, 1, 1, fake_env_lookup, &env, &prof);
	CHECK(prof.allowMapBufferRange == 0);

	FNA3D_GPUIdentification_IdentifyOpenGL("ptitSeb", "GL4ES wrapper", "2.1 gl4es wrapper 1.1.6", "gl4es", 0, &info);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_GL4ES);
	FNA3D_OpenGLProfile_Resolve(&info, 1, 1, 1, 1, fake_env_lookup, &env, &prof);
	CHECK(prof.allowMapBufferRange == 0);
	CHECK(prof.allowTextureStorage == 0);

	FNA3D_GPUIdentification_IdentifyOpenGL("MobileGL", "MobileGL DirectGLES", "4.6 MobileGL", "mobilegl", 0, &info);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_MOBILEGL);

	FNA3D_GPUIdentification_IdentifyOpenGL("Swappy", "MobileGlues (Adreno 740)", "4.6 MobileGlues", "mobileglues", 0, &info);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_MOBILEGLUES);

	FNA3D_GPUIdentification_IdentifyOpenGL("Google Inc.", "Google SwiftShader", "OpenGL ES 3.0 SwiftShader", NULL, 1, &info);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_SOFTWARE);
	CHECK(info.translationLayer == FNA3D_GL_LAYER_SOFTWARE);
}

static void test_opengl_overrides_and_killswitches(void)
{
	FNA3D_GLGPUInfo adrenoInfo, maliInfo;
	FNA3D_OpenGLProfile prof;
	char logBuf[512];

	FNA3D_GPUIdentification_IdentifyOpenGL("Qualcomm", "Adreno (TM) 740", "OpenGL ES 3.2", NULL, 1, &adrenoInfo);
	FNA3D_GPUIdentification_IdentifyOpenGL("ARM", "Mali-G68 MC4", "OpenGL ES 3.2", NULL, 1, &maliInfo);

	/* Compatible Mode kill switches ALWAYS downgrade Adreno */
	{
		const FakeEnvPair compat[] = {
			{ "FNA3D_OPENGL_USE_MAP_BUFFER_RANGE", "0" },
			{ "TML_GLES_TEXTURE_STORAGE", "0" },
			{ "TML_GLES_SAMPLER_OBJECTS", "0" },
			{ "TML_GLES_DISCARD_TARGETS", "0" },
			{ "TML_GLES_DISCARD_DEPTH", "0" }
		};
		FakeEnv env = { compat, 5 };
		FNA3D_OpenGLProfile_Resolve(&adrenoInfo, 1, 1, 1, 1, fake_env_lookup, &env, &prof);
		CHECK(prof.source == FNA3D_PROFILE_SOURCE_COMPAT_KILLSWITCH);
		CHECK(prof.bufferUploadMode == FNA3D_GL_UPLOAD_SUBDATA_ORPHAN);
		CHECK(prof.allowMapBufferRange == 0);
		CHECK(prof.allowStreamDiscard == 0);
		CHECK(prof.allowTextureStorage == 0);
		CHECK(prof.allowSamplerObjects == 0);
		CHECK(prof.allowDiscardTargets == 0);
		CHECK(prof.allowDiscardDepth == 0);
	}

	/* A/B testing RingSubData on Mali with custom ring slots */
	{
		const FakeEnvPair abRing[] = {
			{ "FNA3D_GL_BUFFER_UPLOAD", "ring_subdata" },
			{ "FNA3D_GL_RING_SLOTS", "4" }
		};
		FakeEnv env = { abRing, 2 };
		FNA3D_OpenGLProfile_Resolve(&maliInfo, 1, 1, 1, 1, fake_env_lookup, &env, &prof);
		CHECK(prof.source == FNA3D_PROFILE_SOURCE_ENV_OVERRIDE);
		CHECK(prof.bufferUploadMode == FNA3D_GL_UPLOAD_RING_SUBDATA);
		CHECK(prof.allowMapBufferRange == 0);
		CHECK(prof.ringBufferSlots == 4);
	}

	/* A/B testing BufferDataStream on Mali */
	{
		const FakeEnvPair abBuf[] = { { "FNA3D_GL_BUFFER_UPLOAD", "buffer_data" } };
		FakeEnv env = { abBuf, 1 };
		FNA3D_OpenGLProfile_Resolve(&maliInfo, 1, 1, 1, 1, fake_env_lookup, &env, &prof);
		CHECK(prof.bufferUploadMode == FNA3D_GL_UPLOAD_BUFFER_DATA_STREAM);
		CHECK(prof.allowMapBufferRange == 0);
	}

	/* Profile override: force Adreno preset on Mali */
	{
		const FakeEnvPair ovProf[] = { { "FNA3D_GPU_PROFILE", "adreno" } };
		FakeEnv env = { ovProf, 1 };
		FNA3D_OpenGLProfile_Resolve(&maliInfo, 1, 1, 1, 1, fake_env_lookup, &env, &prof);
		CHECK(prof.source == FNA3D_PROFILE_SOURCE_PROFILE_OVERRIDE);
		CHECK_STR(prof.profileName, "adreno");
		CHECK(prof.bufferUploadMode == FNA3D_GL_UPLOAD_STREAM_DISCARD_MAP);
	}

	/* Invalid overrides and NULL inputs never crash */
	{
		const FakeEnvPair bad[] = {
			{ "FNA3D_GPU_PROFILE", "bogus" },
			{ "FNA3D_GL_BUFFER_UPLOAD", "invalid_mode" },
			{ "FNA3D_GL_RING_SLOTS", "999" }
		};
		FakeEnv env = { bad, 3 };
		FNA3D_GLGPUInfo emptyInfo;
		FNA3D_GPUIdentification_IdentifyOpenGL(NULL, NULL, NULL, NULL, 0, &emptyInfo);
		FNA3D_OpenGLProfile_Resolve(&emptyInfo, 0, 0, 0, 0, fake_env_lookup, &env, &prof);
		CHECK_STR(prof.profileName, "generic");
		CHECK(prof.bufferUploadMode == FNA3D_GL_UPLOAD_SUBDATA_ORPHAN);
		CHECK(prof.allowMapBufferRange == 0);
	}

	FNA3D_OpenGLProfile_Resolve(&adrenoInfo, 1, 1, 1, 1, NULL, NULL, &prof);
	FNA3D_OpenGLProfile_FormatLog(&adrenoInfo, &prof, logBuf, sizeof(logBuf));
	CHECK(strstr(logBuf, "FNA3D GLProfile:") != NULL);
	CHECK(strstr(logBuf, "profile=adreno") != NULL);
	CHECK(strstr(logBuf, "upload=StreamDiscardMap") != NULL);
}

static void test_vulkan_identification_and_profiles(void)
{
	FNA3D_VulkanGPUInfo info;
	FNA3D_VulkanProfile prof;
	char logBuf[512];

	/* Adreno 740 Stock Qualcomm vs Mesa Turnip on same hardware */
	FNA3D_GPUIdentification_IdentifyVulkan(0x5143u, 0x07040001u, 8u, 1u, 0x00403000u,
		"Adreno (TM) 740", "qualcomm", "512.746.0", 1, &info);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_QUALCOMM);
	CHECK(info.arch == FNA3D_GPU_ARCH_ADRENO_7XX);
	CHECK(info.driverClass == FNA3D_VK_DRIVER_QUALCOMM_PROPRIETARY);
	FNA3D_VulkanProfile_Resolve(&info, NULL, NULL, &prof);
	CHECK_STR(prof.profileName, "vk-qualcomm");
	CHECK(prof.allowUmaDirectUpload == 1);
	CHECK(prof.allowColorDontCareLoadOp == 0);

	FNA3D_GPUIdentification_IdentifyVulkan(0x5143u, 0x07040001u, 18u, 1u, 0x00403000u,
		"Turnip Adreno (TM) 740", "turnip", "Mesa 27.0.0", 1, &info);
	CHECK(info.driverClass == FNA3D_VK_DRIVER_MESA_TURNIP);
	FNA3D_VulkanProfile_Resolve(&info, NULL, NULL, &prof);
	CHECK_STR(prof.profileName, "vk-turnip");
	CHECK(prof.allowUmaDirectUpload == 1);

	/* Adreno 830 Stock Qualcomm blocks color DONT_CARE even under FNA3D_VK_COLOR_DONT_CARE=1 */
	{
		const FakeEnvPair wantDontCare[] = { { "FNA3D_VK_COLOR_DONT_CARE", "1" } };
		FakeEnv env = { wantDontCare, 1 };
		FNA3D_GPUIdentification_IdentifyVulkan(0x5143u, 0x08030000u, 8u, 1u, 0x00403000u,
			"Adreno (TM) 830", "qualcomm", "800.1", 1, &info);
		CHECK(info.arch == FNA3D_GPU_ARCH_ADRENO_8XX);
		FNA3D_VulkanProfile_Resolve(&info, fake_env_lookup, &env, &prof);
		CHECK_STR(prof.profileName, "vk-adreno8-prop");
		CHECK(prof.allowColorDontCareLoadOp == 0);

		/* Whereas Mesa Turnip allows A/B testing FNA3D_VK_COLOR_DONT_CARE=1 */
		FNA3D_GPUIdentification_IdentifyVulkan(0x5143u, 0x08030000u, 18u, 1u, 0x00403000u,
			"Turnip Adreno (TM) 830", "turnip", "Mesa", 1, &info);
		FNA3D_VulkanProfile_Resolve(&info, fake_env_lookup, &env, &prof);
		CHECK_STR(prof.profileName, "vk-turnip");
		CHECK(prof.allowColorDontCareLoadOp == 1);
	}

	/* ARM proprietary vs PanVK */
	FNA3D_GPUIdentification_IdentifyVulkan(0x13B5u, 0x1000u, 9u, 1u, 0x00403000u,
		"Immortalis-G925 MC12", "ARM", "r49p0", 1, &info);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_ARM);
	CHECK(info.arch == FNA3D_GPU_ARCH_MALI_5TH_GEN);
	CHECK(info.driverClass == FNA3D_VK_DRIVER_ARM_PROPRIETARY);
	FNA3D_VulkanProfile_Resolve(&info, NULL, NULL, &prof);
	CHECK_STR(prof.profileName, "vk-arm");
	CHECK(prof.allowUmaDirectUpload == 1);

	FNA3D_GPUIdentification_IdentifyVulkan(0x13B5u, 0x1000u, 20u, 1u, 0x00403000u,
		"Mali-G610 (Panfrost)", "panvk", "Mesa", 1, &info);
	CHECK(info.driverClass == FNA3D_VK_DRIVER_MESA_PANVK);
	FNA3D_VulkanProfile_Resolve(&info, NULL, NULL, &prof);
	CHECK_STR(prof.profileName, "vk-panvk");

	/* driverID=20 matches PanVK even without name hint; driverID=27 (Vulkan SC) must not */
	FNA3D_GPUIdentification_IdentifyVulkan(0x13B5u, 0x1000u, 20u, 1u, 0x00403000u,
		"Mali-G610", "Mesa", "25.0", 1, &info);
	CHECK(info.driverClass == FNA3D_VK_DRIVER_MESA_PANVK);

	FNA3D_GPUIdentification_IdentifyVulkan(0x13B5u, 0x1000u, 27u, 1u, 0x00403000u,
		"Mali-G610", "VulkanSC", "1.0", 1, &info);
	CHECK(info.driverClass != FNA3D_VK_DRIVER_MESA_PANVK);

	/* Unknown fallback with hasUmaCoherentMemory=0 must not enable UMA direct upload */
	FNA3D_GPUIdentification_IdentifyVulkan(0, 0, 0, 0, 0, NULL, NULL, NULL, 0, &info);
	CHECK(info.hasUmaCoherentMemory == 0);
	FNA3D_VulkanProfile_Resolve(&info, NULL, NULL, &prof);
	CHECK(prof.allowUmaDirectUpload == 0);

	/* PowerVR disables UMA direct upload by default */
	FNA3D_GPUIdentification_IdentifyVulkan(0x1010u, 0x100u, 7u, 1u, 0x00403000u,
		"PowerVR B-Series BXM-8-256", "Imagination", "1.18", 1, &info);
	CHECK(info.vendor == FNA3D_GPU_VENDOR_POWERVR);
	FNA3D_VulkanProfile_Resolve(&info, NULL, NULL, &prof);
	CHECK_STR(prof.profileName, "vk-powervr");
	CHECK(prof.allowUmaDirectUpload == 0);

	/* Samsung Xclipse, Huawei Maleoon, Software SwiftShader */
	FNA3D_GPUIdentification_IdentifyVulkan(0x144Du, 0x100u, 21u, 1u, 0x00403000u,
		"Samsung Xclipse 940", "Samsung", "1.0", 1, &info);
	CHECK(info.driverClass == FNA3D_VK_DRIVER_SAMSUNG_XCLIPSE);
	FNA3D_VulkanProfile_Resolve(&info, NULL, NULL, &prof);
	CHECK_STR(prof.profileName, "vk-xclipse");

	FNA3D_GPUIdentification_IdentifyVulkan(0x19E5u, 0x100u, 0u, 1u, 0x00403000u,
		"Maleoon 920", NULL, NULL, 1, &info);
	CHECK(info.driverClass == FNA3D_VK_DRIVER_HUAWEI_MALEOON);

	FNA3D_GPUIdentification_IdentifyVulkan(0x1AE0u, 0xC0DEu, 10u, 1u, 0x00403000u,
		"SwiftShader Device", "SwiftShader driver", "5.0", 1, &info);
	CHECK(info.driverClass == FNA3D_VK_DRIVER_SOFTWARE);
	FNA3D_VulkanProfile_Resolve(&info, NULL, NULL, &prof);
	CHECK_STR(prof.profileName, "vk-software");
	CHECK(prof.allowUmaDirectUpload == 0);
	CHECK(prof.allowSingleSubmit == 0);
	CHECK(prof.allowPrerotate == 0);

	/* Compatible Mode kill switches beat FNA3D_VK_* overrides, and missing UMA heap disables UMA */
	{
		const FakeEnvPair compat[] = {
			{ "FNA3D_VK_UMA_BUFFERS", "1" },
			{ "TML_VULKAN_UMA_BUFFERS", "0" },
			{ "TML_VULKAN_SINGLE_SUBMIT", "0" },
			{ "TML_VULKAN_BATCH_INIT_BARRIERS", "0" },
			{ "TML_VULKAN_PREROTATE", "0" }
		};
		FakeEnv env = { compat, 5 };
		FNA3D_GPUIdentification_IdentifyVulkan(0x5143u, 0x07040001u, 18u, 1u, 0x00403000u,
			"Turnip Adreno (TM) 740", "turnip", "Mesa", 1, &info);
		FNA3D_VulkanProfile_Resolve(&info, fake_env_lookup, &env, &prof);
		CHECK(prof.source == FNA3D_PROFILE_SOURCE_COMPAT_KILLSWITCH);
		CHECK(prof.allowUmaDirectUpload == 0);
		CHECK(prof.allowSingleSubmit == 0);
		CHECK(prof.allowBatchInitBarriers == 0);
		CHECK(prof.allowPrerotate == 0);

		/* Hardware UMA heap missing always disables UMA direct upload */
		info.hasUmaCoherentMemory = 0;
		{
			const FakeEnvPair forceUma[] = { { "FNA3D_VK_UMA_BUFFERS", "1" } };
			FakeEnv envUma = { forceUma, 1 };
			FNA3D_VulkanProfile_Resolve(&info, fake_env_lookup, &envUma, &prof);
			CHECK(prof.allowUmaDirectUpload == 0);
		}
	}

	FNA3D_VulkanProfile_FormatLog(&info, &prof, logBuf, sizeof(logBuf));
	CHECK(strstr(logBuf, "FNA3D VulkanProfile:") != NULL);
	CHECK(strstr(logBuf, "driver=Turnip") != NULL);
}

int main(void)
{
	test_opengl_adreno_series();
	test_opengl_mali_and_immortalis();
	test_opengl_powervr_xclipse_maleoon();
	test_opengl_translation_layer_priority();
	test_opengl_overrides_and_killswitches();
	test_vulkan_identification_and_profiles();

	if (g_failures != 0)
	{
		fprintf(stderr, "FNA3D_GPUProfileTests: %d FAILED (%d checks)\n", g_failures, g_checks);
		return 1;
	}
	printf("FNA3D_GPUProfileTests: ALL %d CHECKS PASSED\n", g_checks);
	return 0;
}
