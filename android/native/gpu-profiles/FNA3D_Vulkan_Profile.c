#include "FNA3D_GPUProfile.h"

#include <stdio.h>
#include <string.h>

static int ascii_tolower_vk(int c)
{
	if (c >= 'A' && c <= 'Z')
	{
		return c - 'A' + 'a';
	}
	return c;
}

static int str_eq_ci_vk(const char *a, const char *b)
{
	if (a == NULL || b == NULL)
	{
		return 0;
	}
	while (*a != '\0' && *b != '\0')
	{
		if (ascii_tolower_vk((unsigned char) *a) != ascii_tolower_vk((unsigned char) *b))
		{
			return 0;
		}
		a += 1;
		b += 1;
	}
	return (*a == '\0' && *b == '\0');
}

static const char *get_env_vk(FNA3D_ProfileEnvFn envFn, void *userdata, const char *name)
{
	if (envFn == NULL || name == NULL)
	{
		return NULL;
	}
	return envFn(name, userdata);
}

static int parse_env_tribool_vk(const char *val)
{
	if (val == NULL || val[0] == '\0' || str_eq_ci_vk(val, "auto"))
	{
		return -1;
	}
	if (strcmp(val, "0") == 0 || str_eq_ci_vk(val, "false") || str_eq_ci_vk(val, "off") || str_eq_ci_vk(val, "no"))
	{
		return 0;
	}
	if (strcmp(val, "1") == 0 || str_eq_ci_vk(val, "true") || str_eq_ci_vk(val, "on") || str_eq_ci_vk(val, "yes"))
	{
		return 1;
	}
	return -1;
}

typedef enum VKPresetKind
{
	VK_PRESET_GENERIC = 0,
	VK_PRESET_QUALCOMM_PROP = 1,
	VK_PRESET_QUALCOMM_ADRENO8_PROP = 2,
	VK_PRESET_TURNIP = 3,
	VK_PRESET_ARM_PROP = 4,
	VK_PRESET_PANVK = 5,
	VK_PRESET_POWERVR = 6,
	VK_PRESET_XCLIPSE = 7,
	VK_PRESET_MALEOON = 8,
	VK_PRESET_SOFTWARE = 9
} VKPresetKind;

static void apply_vk_preset(VKPresetKind kind, FNA3D_VulkanProfile *p)
{
	/* Conservative proven defaults across mobile Vulkan drivers.
	 * Color LOADOP_DONT_CARE stays 0 by default in v1 to prevent uninitialized TBDR tile leaks;
	 * testers can A/B it via FNA3D_VK_COLOR_DONT_CARE=1 (still guarded on Adreno 8xx proprietary). */
	p->profileName = "vk-generic";
	p->allowUmaDirectUpload = 1;
	p->allowColorDontCareLoadOp = 0;
	p->allowSingleSubmit = 1;
	p->allowBatchInitBarriers = 1;
	p->allowPrerotate = 1;

	switch (kind)
	{
		case VK_PRESET_QUALCOMM_PROP:
			p->profileName = "vk-qualcomm";
			break;
		case VK_PRESET_QUALCOMM_ADRENO8_PROP:
			/* Adreno 8xx proprietary drivers expose uninitialized GMEM tile memory on
			 * non-cleared LOADOP_DONT_CARE color passes. */
			p->profileName = "vk-adreno8-prop";
			p->allowColorDontCareLoadOp = 0;
			break;
		case VK_PRESET_TURNIP:
			p->profileName = "vk-turnip";
			break;
		case VK_PRESET_ARM_PROP:
			p->profileName = "vk-arm";
			break;
		case VK_PRESET_PANVK:
			p->profileName = "vk-panvk";
			break;
		case VK_PRESET_POWERVR:
			/* Keep PowerVR on staging copy-pass uploads until hardware-verified. */
			p->profileName = "vk-powervr";
			p->allowUmaDirectUpload = 0;
			break;
		case VK_PRESET_XCLIPSE:
			p->profileName = "vk-xclipse";
			break;
		case VK_PRESET_MALEOON:
			p->profileName = "vk-maleoon";
			break;
		case VK_PRESET_SOFTWARE:
			p->profileName = "vk-software";
			p->allowUmaDirectUpload = 0;
			p->allowSingleSubmit = 0;
			p->allowBatchInitBarriers = 0;
			p->allowPrerotate = 0;
			break;
		case VK_PRESET_GENERIC:
		default:
			break;
	}
}

static VKPresetKind select_auto_vk_preset(const FNA3D_VulkanGPUInfo *info)
{
	if (info == NULL)
	{
		return VK_PRESET_GENERIC;
	}
	switch (info->driverClass)
	{
		case FNA3D_VK_DRIVER_MESA_TURNIP: return VK_PRESET_TURNIP;
		case FNA3D_VK_DRIVER_QUALCOMM_PROPRIETARY:
			return (info->arch == FNA3D_GPU_ARCH_ADRENO_8XX)
				? VK_PRESET_QUALCOMM_ADRENO8_PROP
				: VK_PRESET_QUALCOMM_PROP;
		case FNA3D_VK_DRIVER_MESA_PANVK: return VK_PRESET_PANVK;
		case FNA3D_VK_DRIVER_ARM_PROPRIETARY: return VK_PRESET_ARM_PROP;
		case FNA3D_VK_DRIVER_POWERVR_PROPRIETARY: return VK_PRESET_POWERVR;
		case FNA3D_VK_DRIVER_SAMSUNG_XCLIPSE: return VK_PRESET_XCLIPSE;
		case FNA3D_VK_DRIVER_HUAWEI_MALEOON: return VK_PRESET_MALEOON;
		case FNA3D_VK_DRIVER_SOFTWARE: return VK_PRESET_SOFTWARE;
		default: return VK_PRESET_GENERIC;
	}
}

static int parse_vk_profile_override(const char *str, VKPresetKind *outKind)
{
	if (str == NULL || str[0] == '\0' || str_eq_ci_vk(str, "auto"))
	{
		return 0;
	}
	if (str_eq_ci_vk(str, "turnip"))
	{
		*outKind = VK_PRESET_TURNIP;
		return 1;
	}
	if (str_eq_ci_vk(str, "adreno8"))
	{
		*outKind = VK_PRESET_QUALCOMM_ADRENO8_PROP;
		return 1;
	}
	if (str_eq_ci_vk(str, "adreno") || str_eq_ci_vk(str, "qualcomm"))
	{
		*outKind = VK_PRESET_QUALCOMM_PROP;
		return 1;
	}
	if (str_eq_ci_vk(str, "panvk"))
	{
		*outKind = VK_PRESET_PANVK;
		return 1;
	}
	if (str_eq_ci_vk(str, "mali") || str_eq_ci_vk(str, "arm") || str_eq_ci_vk(str, "immortalis") || str_eq_ci_vk(str, "dimensity"))
	{
		*outKind = VK_PRESET_ARM_PROP;
		return 1;
	}
	if (str_eq_ci_vk(str, "powervr") || str_eq_ci_vk(str, "img"))
	{
		*outKind = VK_PRESET_POWERVR;
		return 1;
	}
	if (str_eq_ci_vk(str, "xclipse") || str_eq_ci_vk(str, "samsung"))
	{
		*outKind = VK_PRESET_XCLIPSE;
		return 1;
	}
	if (str_eq_ci_vk(str, "maleoon") || str_eq_ci_vk(str, "huawei"))
	{
		*outKind = VK_PRESET_MALEOON;
		return 1;
	}
	if (str_eq_ci_vk(str, "software") || str_eq_ci_vk(str, "safe"))
	{
		*outKind = VK_PRESET_SOFTWARE;
		return 1;
	}
	if (str_eq_ci_vk(str, "generic"))
	{
		*outKind = VK_PRESET_GENERIC;
		return 1;
	}
	return 0;
}

void FNA3D_VulkanProfile_Resolve(
	const FNA3D_VulkanGPUInfo *info,
	FNA3D_ProfileEnvFn envFn,
	void *envUserdata,
	FNA3D_VulkanProfile *outProfile
) {
	VKPresetKind preset;
	int ov;
	int killUma, killSingleSubmit, killBatchInit, killPrerotate;

	if (outProfile == NULL)
	{
		return;
	}
	memset(outProfile, 0, sizeof(*outProfile));

	preset = select_auto_vk_preset(info);
	outProfile->source = FNA3D_PROFILE_SOURCE_AUTO;

	if (parse_vk_profile_override(get_env_vk(envFn, envUserdata, "FNA3D_GPU_PROFILE"), &preset))
	{
		outProfile->source = FNA3D_PROFILE_SOURCE_PROFILE_OVERRIDE;
	}

	apply_vk_preset(preset, outProfile);

	/* Explicit per-knob A/B overrides */
	ov = parse_env_tribool_vk(get_env_vk(envFn, envUserdata, "FNA3D_VK_UMA_BUFFERS"));
	if (ov != -1)
	{
		outProfile->allowUmaDirectUpload = (uint8_t) ov;
		outProfile->source = FNA3D_PROFILE_SOURCE_ENV_OVERRIDE;
	}

	ov = parse_env_tribool_vk(get_env_vk(envFn, envUserdata, "FNA3D_VK_COLOR_DONT_CARE"));
	if (ov != -1)
	{
		/* Guard Adreno 8xx proprietary even if someone toggles color dont-care generically,
		 * unless they also forced a non-Adreno8 profile override. */
		if (ov == 1 && preset == VK_PRESET_QUALCOMM_ADRENO8_PROP)
		{
			outProfile->allowColorDontCareLoadOp = 0;
		}
		else
		{
			outProfile->allowColorDontCareLoadOp = (uint8_t) ov;
			outProfile->source = FNA3D_PROFILE_SOURCE_ENV_OVERRIDE;
		}
	}

	ov = parse_env_tribool_vk(get_env_vk(envFn, envUserdata, "FNA3D_VK_SINGLE_SUBMIT"));
	if (ov != -1)
	{
		outProfile->allowSingleSubmit = (uint8_t) ov;
		outProfile->source = FNA3D_PROFILE_SOURCE_ENV_OVERRIDE;
	}

	ov = parse_env_tribool_vk(get_env_vk(envFn, envUserdata, "FNA3D_VK_BATCH_INIT_BARRIERS"));
	if (ov != -1)
	{
		outProfile->allowBatchInitBarriers = (uint8_t) ov;
		outProfile->source = FNA3D_PROFILE_SOURCE_ENV_OVERRIDE;
	}

	ov = parse_env_tribool_vk(get_env_vk(envFn, envUserdata, "FNA3D_VK_PREROTATE"));
	if (ov != -1)
	{
		outProfile->allowPrerotate = (uint8_t) ov;
		outProfile->source = FNA3D_PROFILE_SOURCE_ENV_OVERRIDE;
	}

	/* Existing launcher Compatible Mode (=0) kill switches ALWAYS win. */
	killUma = parse_env_tribool_vk(get_env_vk(envFn, envUserdata, "TML_VULKAN_UMA_BUFFERS"));
	killSingleSubmit = parse_env_tribool_vk(get_env_vk(envFn, envUserdata, "TML_VULKAN_SINGLE_SUBMIT"));
	killBatchInit = parse_env_tribool_vk(get_env_vk(envFn, envUserdata, "TML_VULKAN_BATCH_INIT_BARRIERS"));
	killPrerotate = parse_env_tribool_vk(get_env_vk(envFn, envUserdata, "TML_VULKAN_PREROTATE"));

	if (killUma == 0)
	{
		outProfile->allowUmaDirectUpload = 0;
		outProfile->source = FNA3D_PROFILE_SOURCE_COMPAT_KILLSWITCH;
	}
	if (killSingleSubmit == 0)
	{
		outProfile->allowSingleSubmit = 0;
		outProfile->source = FNA3D_PROFILE_SOURCE_COMPAT_KILLSWITCH;
	}
	if (killBatchInit == 0)
	{
		outProfile->allowBatchInitBarriers = 0;
		outProfile->source = FNA3D_PROFILE_SOURCE_COMPAT_KILLSWITCH;
	}
	if (killPrerotate == 0)
	{
		outProfile->allowPrerotate = 0;
		outProfile->source = FNA3D_PROFILE_SOURCE_COMPAT_KILLSWITCH;
	}

	/* Hardware capability gate: direct UMA upload requires coherent DEVICE_LOCAL+HOST_VISIBLE memory. */
	if (info != NULL && !info->hasUmaCoherentMemory)
	{
		outProfile->allowUmaDirectUpload = 0;
	}
}

void FNA3D_VulkanProfile_FormatLog(
	const FNA3D_VulkanGPUInfo *info,
	const FNA3D_VulkanProfile *profile,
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
		"FNA3D VulkanProfile: profile=%s vendor=%s arch=%s driver=%s vendorId=0x%04x driverId=%u umaHeap=%u umaDirect=%u colorDontCare=%u singleSubmit=%u batchInit=%u prerotate=%u source=%s",
		profile ? profile->profileName : "unknown",
		info ? FNA3D_GPUVendor_Name(info->vendor) : "Unknown",
		info ? FNA3D_GPUArch_Name(info->arch) : "Generic",
		info ? FNA3D_VulkanDriverClass_Name(info->driverClass) : "Unknown",
		info ? (unsigned) info->vendorID : 0u,
		info ? (unsigned) info->driverID : 0u,
		info ? (unsigned) info->hasUmaCoherentMemory : 0u,
		profile ? (unsigned) profile->allowUmaDirectUpload : 0u,
		profile ? (unsigned) profile->allowColorDontCareLoadOp : 0u,
		profile ? (unsigned) profile->allowSingleSubmit : 0u,
		profile ? (unsigned) profile->allowBatchInitBarriers : 0u,
		profile ? (unsigned) profile->allowPrerotate : 0u,
		profile ? FNA3D_ProfileSource_Name(profile->source) : "unknown"
	);
}
